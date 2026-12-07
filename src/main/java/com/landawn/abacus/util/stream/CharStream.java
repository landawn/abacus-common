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
import java.io.Reader;
import java.nio.CharBuffer;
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
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.CharList;
import com.landawn.abacus.util.CharSummaryStatistics;
import com.landawn.abacus.util.ClassUtil;
import com.landawn.abacus.util.Fn;
import com.landawn.abacus.util.Fn.FC;
import com.landawn.abacus.util.IOUtil;
import com.landawn.abacus.util.IndexedChar;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.Percentage;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.cs;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.u.OptionalChar;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.function.CharBiFunction;
import com.landawn.abacus.util.function.CharBiPredicate;
import com.landawn.abacus.util.function.CharBinaryOperator;
import com.landawn.abacus.util.function.CharConsumer;
import com.landawn.abacus.util.function.CharFunction;
import com.landawn.abacus.util.function.CharNFunction;
import com.landawn.abacus.util.function.CharPredicate;
import com.landawn.abacus.util.function.CharSupplier;
import com.landawn.abacus.util.function.CharTernaryOperator;
import com.landawn.abacus.util.function.CharToIntFunction;
import com.landawn.abacus.util.function.CharTriPredicate;
import com.landawn.abacus.util.function.CharUnaryOperator;
import com.landawn.abacus.util.function.ObjCharConsumer;
import com.landawn.abacus.util.function.ToCharFunction;

/**
 * A specialized stream implementation for processing sequences of primitive {@code char} values
 * (Unicode code units in the range {@code 0} ({@code Character.MIN_VALUE}) to {@code 65535} ({@code Character.MAX_VALUE}))
 * with functional-style operations.
 * This abstract class extends {@link StreamBase} and provides comprehensive character-specific operations including
 * filtering, mapping, reduction, and collection operations optimized for char data types.
 *
 * <p>CharStream represents a sequence of primitive {@code char} elements — each element is a UTF-16 code unit
 * with an unsigned value in the range {@code 0} ({@code Character.MIN_VALUE}) to {@code 65535}
 * ({@code Character.MAX_VALUE}) — supporting sequential and parallel aggregate operations.
 * It provides a more efficient alternative to generic {@link Stream} when working specifically with character
 * values, avoiding boxing/unboxing overhead and offering character-specific utility methods for text processing.
 * Note that supplementary characters (code points above U+FFFF) are represented as surrogate pairs and require
 * two {@code char} elements in the stream.
 *
 * <p><b>Unicode:</b> every operation works on single UTF-16 code units, never on code points. Because a supplementary
 * character (an emoji, a CJK Extension B ideograph, a mathematical letter, ...) is two surrogate elements,
 * {@code reversed()}, {@code sorted()}, {@code shuffled()} and {@code distinct()} can separate or swap its halves and
 * produce malformed UTF-16, {@code join(delimiter)} puts the delimiter between them, and {@code filter}/{@code map}
 * with {@code Character} methods that take a {@code char} (such as {@code Character::isLetter} or
 * {@code Character::toUpperCase}) see each surrogate alone, so a supplementary letter is dropped or left unchanged.
 * Use {@link IntStream#ofCodePoints(CharSequence)} to process text by code point.
 *
 * <p><b>Parallel streams and order:</b> parallel stages such as {@code map}/{@code filter}/{@code flatMap}/{@code onEach}
 * emit results in completion order, so encounter order is <b>not</b> guaranteed after them. Parallel {@code collect} and
 * {@code reduce} need commutative functions, and the {@code mergeFunction} of {@code toMap} and the downstream collector of
 * {@code groupTo} receive the values of a key in an unspecified order. Sort the result or stay sequential when order matters.
 *
 * <p><b>Key Features:</b>
 * <ul>
 *   <li><b>Type Safety:</b> Strongly typed for character operations, preventing ClassCastException</li>
 *   <li><b>Performance:</b> Optimized for char primitives, avoiding boxing overhead</li>
 *   <li><b>Text Processing:</b> Specialized methods for string and character manipulation</li>
 *   <li><b>I/O Integration:</b> Direct support for file reading and character stream processing</li>
 *   <li><b>Parallel Support:</b> Efficient parallel processing capabilities for large character datasets</li>
 *   <li><b>Resource Management:</b> Automatic resource cleanup and proper stream lifecycle management</li>
 * </ul>
 *
 * <p><b>IMPORTANT - one thread, one pipeline:</b></p>
 * <ol>
 *   <li><b>A stream must not be used by more than one thread.</b> {@code CharStream} is not thread-safe: create it,
 *       call its operations and consume it on a single thread. A parallel {@code CharStream} ({@code parallel(..)})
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
 *   <li>Underlying sources and input collections or arrays passed to stream operations should not be modified during stream construction or traversal; otherwise, unexpected behavior or results may occur</li>
 *   <li>Use try-with-resources for streams created from I/O sources</li>
 * </ul>
 *
 * <p><b>Common Use Cases:</b>
 * <ul>
 *   <li><b>Text Processing:</b> Parsing, filtering, and transforming textual data</li>
 *   <li><b>File I/O:</b> Reading and processing text files character by character</li>
 *   <li><b>String Manipulation:</b> Advanced string operations using stream pipelines</li>
 *   <li><b>Character Analysis:</b> Statistical analysis of character frequencies and patterns</li>
 *   <li><b>Data Validation:</b> Validating character sequences and formats</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Basic character stream operations
 * CharStream.of("Hello World")
 *     .filter(c -> c != ' ')        // removes spaces
 *     .map(Character::toUpperCase)  // maps to uppercase
 *     .toArray();                   // ['H','E','L','L','O','W','O','R','L','D']
 *
 * // File processing with character streams
 * try (CharStream chars = CharStream.of(new File("text.txt"))) {
 *     chars.filter(Character::isLetter)  // keeps only letters
 *          .map(Character::toLowerCase)  // maps to lowercase
 *          .collect(StringBuilder::new, StringBuilder::append, StringBuilder::append)
 *          .toString();  // collects to string
 * }                      // closes automatically
 *
 * // Statistical operations on characters
 * CharSummaryStatistics stats = CharStream.of("Programming")
 *     .filter(Character::isLetter)  // keeps only letters
 *     .summaryStatistics();         // gets min, max, count statistics
 *
 * // Parallel processing for large text data
 * CharStream.of(largeTextContent)
 *     .parallel()                      // switches to parallel processing
 *     .filter(Character::isUpperCase)  // filters uppercase letters
 *     .mapToInt(c -> c)                // maps to int stream
 *     .average();                      // gets average Unicode code-unit value
 *
 * // Advanced text operations
 * String result = Stream.of("Hello", "World")
 *     .flatMapToChar(s -> CharStream.of(s))  // maps to individual chars
 *     .filter(c -> c != 'l')                 // removes 'l' characters
 *     .mapToObj(String::valueOf)             // maps each char to string
 *     .collect(Collectors.joining());        // collects back to string
 * }</pre>
 *
 * <p><b>Character-Specific Operations:</b>
 * <ul>
 *   <li>{@code filter(CharPredicate)} - Filter characters based on conditions</li>
 *   <li>{@code map(CharUnaryOperator)} - Transform characters</li>
 *   <li>{@code flatMap(CharFunction)} - Flatten mapped sub-streams into a single stream</li>
 *   <li>{@code asIntStream()} - Convert to IntStream for Unicode code-unit processing</li>
 *   <li>{@code boxed()} - Convert to Stream&lt;Character&gt;</li>
 * </ul>
 *
 * <p><b>Performance Considerations:</b>
 * <ul>
 *   <li>Use CharStream instead of {@code Stream<Character>} to avoid boxing overhead</li>
 *   <li>The benefit of parallel processing depends on input size, operation cost, and available processors; benchmark representative workloads</li>
 *   <li>Sequential processing is more efficient for small text and simple operations</li>
 *   <li>Most intermediate operations defer processing until traversal; consult each operation for eager evaluation or buffering</li>
 * </ul>
 *
 * <p><b>Set operations:</b> {@code intersection(Collection)} and {@code difference(Collection)} accept any
 * {@code Collection<?>} and compare each element as a boxed {@code Character} using {@code equals}, so a collection of
 * another box type silently matches nothing: {@code CharStream.of('a').intersection(List.of(97))} (a {@code List<Integer>}) is empty.
 *
 * @see StreamBase
 * @see IntStream
 * @see LongStream
 * @see DoubleStream
 * @see Stream
 * @see CharIterator
 * @see CharList
 * @see CharSummaryStatistics
 * @see Character
 * @see String
 *
 * @see <a href="https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/util/stream/package-summary.html">Java Stream API</a>
 * @see <a href="https://gee.cs.oswego.edu/dl/html/StreamParallelGuidance.html">When to use parallel streams</a>
 */
@LazyEvaluation
public abstract class CharStream extends StreamBase<Character, char[], CharPredicate, CharConsumer, OptionalChar, IndexedChar, CharIterator, CharStream> {

    // Unboxes the result of an N-ary zip function; a null result is a bug in the function, not a 0 value,
    // so it is rejected (house rule: a function returning null -> NullPointerException).
    private static final ToCharFunction<Character> UNBOX_ZIP_RESULT = r -> N.requireNonNull(r, "zipFunction returned null");

    CharStream(final boolean sorted, final Collection<LocalRunnable> closeHandlers) {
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
     * CharStream.of('a', 'b', 'c', 'd', 'e')
     *       .filter(x -> x > 'c')
     *       .toCharList();   // returns ['d', 'e']
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * <p>The predicate sees one UTF-16 code unit at a time, so each half of a surrogate pair is tested on its own
     * (for example {@code Character::isLetter} rejects both halves of a supplementary letter); see the class documentation.
     *
     * @param predicate a non-interfering, stateless predicate that tests each element to determine if it should be included
     * @return a new stream consisting of the elements that match the given predicate
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @see Stream#filter(Predicate)
     * @see IntStream#ofCodePoints(CharSequence)
     */
    @ParallelSupported
    @IntermediateOp
    @Override
    public abstract CharStream filter(final CharPredicate predicate) throws IllegalStateException, IllegalArgumentException;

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
     * CharStream.of('a', 'b', 'c', 'd', 'e', 'b', 'a')
     *       .takeWhile(x -> x < 'd')
     *       .toArray();   // returns ['a', 'b', 'c']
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
    public abstract CharStream takeWhile(final CharPredicate predicate) throws IllegalStateException, IllegalArgumentException;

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
     * CharStream.of('a', 'b', 'c', 'd', 'e', 'b', 'a')
     *       .dropWhile(x -> x < 'd')
     *       .toArray();   // returns ['d', 'e', 'b', 'a']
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
    public abstract CharStream dropWhile(final CharPredicate predicate) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a CharStream consisting of the results of applying the given
     * function to the elements of this stream. This is an intermediate operation
     * that transforms each char element using the provided mapper function.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharStream.of('a', 'b', 'c')
     *       .map(c -> Character.toUpperCase(c))
     *       .toArray();   // ['A', 'B', 'C']
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * <p>The mapper sees one UTF-16 code unit at a time, so it cannot map a supplementary character as a whole (for
     * example {@code Character::toUpperCase} leaves both halves of a supplementary lowercase letter unchanged); see the
     * class documentation and {@link IntStream#ofCodePoints(CharSequence)}.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from char to char
     * @return a new CharStream consisting of the results of applying the mapper function to the elements of this stream
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see Stream#map(Function)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract CharStream map(CharUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns an IntStream consisting of the results of applying the
     * given function to the elements of this stream. This is an intermediate operation
     * that transforms each char element to an int value using the provided mapper function.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert characters to their Unicode code-unit values
     * CharStream.of('A', 'B', 'C')
     *       .mapToInt(c -> (int) c)
     *       .toArray();   // [65, 66, 67]
     *
     * // Convert digits to their numeric values
     * CharStream.of('1', '2', '3')
     *       .mapToInt(c -> c - '0')
     *       .toArray();   // [1, 2, 3]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from char to int
     * @return a new IntStream consisting of the results of applying the mapper function to each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(CharUnaryOperator)
     * @see #mapToObj(CharFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream mapToInt(CharToIntFunction mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns an object-valued Stream consisting of the results of
     * applying the given function to the elements of this stream.
     * This is an intermediate operation that transforms each char element to an object of type T
     * using the provided mapper function.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert characters to strings
     * CharStream.of('a', 'b', 'c')
     *       .mapToObj(String::valueOf)
     *       .toList();   // ["a", "b", "c"]
     *
     * // Create objects from characters
     * CharStream.of('A', 'B', 'C')
     *       .mapToObj(c -> "Letter: " + c)
     *       .toList();   // ["Letter: A", "Letter: B", "Letter: C"]
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function that transforms each element from char to T
     * @return a new Stream of objects resulting from applying the mapper function to each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(CharUnaryOperator)
     * @see #mapToInt(CharToIntFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> mapToObj(CharFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream consisting of the results of replacing each element of
     * this stream with the contents of a mapped stream produced by applying
     * the provided mapping function to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Expand each character to itself and its lowercase version
     * CharStream.of('A', 'B', 'C')
     *     .flatMap(c -> CharStream.of(c, Character.toLowerCase(c)))
     *     .forEach(System.out::print);   // prints AaBbCc
     *
     * // Duplicate each element
     * CharStream.of('x', 'y', 'z')
     *     .flatMap(c -> CharStream.of(c, c))
     *     .toCharList();   // returns ['x', 'x', 'y', 'y', 'z', 'z']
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
     *         returned stream, when {@code mapper} returns this stream or the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see Stream#flatMap(Function)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract CharStream flatMap(CharFunction<? extends CharStream> mapper) throws IllegalStateException, IllegalArgumentException;

    // public abstract CharStream flatmap(CharFunction<CharIterator> mapper);

    /**
     * Returns a stream consisting of the results of replacing each element of this stream with the contents
     * of a mapped {@link java.util.Collection Collection} produced by applying the provided mapping function to each element.
     *
     * <p><b>Naming Convention:</b></p>
     * <p>This library uses specific naming for different {@code flatMap} variants:</p>
     * <ul>
     *   <li>{@link #flatMap(CharFunction) flatMap} (uppercase 'M') - transforms each element into a {@link CharStream}.</li>
     *   <li>{@link #flatmap(CharFunction) flatmap} (this method, lowercase 'm') - transforms each element into a {@link java.util.Collection Collection} of {@link Character}.</li>
     *   <li>{@link #flatMapArray(CharFunction) flatMapArray} - transforms each element into a {@code char[]}.</li>
     * </ul>
     *
     * <p>Each element is transformed into a collection, and all resulting collections are flattened
     * into a single {@code CharStream}. If the mapper returns {@code null} or an empty collection
     * for a given element, that element contributes no values to the resulting stream.
     *
     * <p><b>Null elements within a collection</b> returned by the mapper are <em>not</em> propagated as
     * exceptions. Each {@code null} {@link Character} entry is replaced with the primitive default value
     * {@code (char) 0} (a.k.a. {@code '\0'}) so that this operation never throws
     * {@link NullPointerException} when unboxing.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharStream.of('a', 'b')
     *           .flatmap(c -> Arrays.asList(c, Character.toUpperCase(c)))
     *           .toArray();   // ['a', 'A', 'b', 'B']
     *
     * // null elements in a returned collection become (char) 0
     * CharStream.of('a')
     *           .flatmap(c -> Arrays.asList((Character) null, 'z'))
     *           .toArray();   // [(char) 0, 'z']
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from char to {@code Collection<Character>}
     * @return a new {@code CharStream} consisting of the flattened contents of the collections produced by the mapper
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMap(CharFunction)
     * @see #flatMapArray(CharFunction)
     * @see Stream#flatmap(java.util.function.Function)
     */
    // @ai-ignore flatmap/flatMap naming - intentional: flatMap maps to CharStream, flatmap maps to Collection<Character>, flatMapArray maps to char[]. Do not suggest renaming.
    @ParallelSupported
    @IntermediateOp
    public abstract CharStream flatmap(CharFunction<? extends Collection<Character>> mapper) throws IllegalStateException, IllegalArgumentException; //NOSONAR

    /**
     * Returns a stream consisting of the results of replacing each element of this stream with the contents
     * of the char array produced by applying the provided mapping function to each element.
     *
     * <p>This operation is stateless and can be parallelized if the stream supports parallel processing.
     * The mapper function should be non-interfering and stateless for correct behavior in parallel streams.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Expand each character to array of multiples
     * CharStream.of('a', 'b', 'c')
     *     .flatMapArray(c -> new char[] { c, Character.toUpperCase(c) })
     *     .toCharList();   // returns ['a', 'A', 'b', 'B', 'c', 'C']
     *
     * // Duplicate each digit
     * CharStream.of('1', '2', '3')
     *     .flatMapArray(c -> new char[] { c, c })
     *     .forEach(System.out::print);   // prints 112233
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * <p>A {@code null} mapped array is treated as empty.
     *
     * @param mapper a non-interfering, stateless function that transforms each element to a char array
     * @return a new {@code CharStream} consisting of the flattened contents of the arrays produced by the mapper
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #flatMap(CharFunction)
     * @see #flatMapToInt(CharFunction)
     * @see #flatMapToObj(CharFunction)
     */
    // @ai-ignore flatMapArray/flatMap naming - intentional: flatMap maps to CharStream, flatMapArray maps to char[]. Do not suggest renaming.
    @ParallelSupported
    @IntermediateOp
    public abstract CharStream flatMapArray(CharFunction<char[]> mapper) throws IllegalStateException, IllegalArgumentException; //NOSONAR

    /**
     * Returns an IntStream consisting of the results of replacing each element of
     * this stream with the contents of a mapped stream produced by applying
     * the provided mapping function to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert each char to its code-unit value and lowercase code-unit value
     * CharStream.of('A', 'B', 'C')
     *     .flatMapToInt(c -> IntStream.of((int) c, (int) Character.toLowerCase(c)))
     *     .toIntList();   // returns [65, 97, 66, 98, 67, 99]
     *
     * // Generate int sequences based on each character
     * CharStream.of('a', 'b')
     *     .flatMapToInt(c -> IntStream.range(0, c - 'a' + 1))
     *     .toIntList();   // returns [0, 0, 1]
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
     * @return a new {@link IntStream} consisting of the flattened contents of the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream flatMapToInt(CharFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns an object-valued Stream consisting of the results of replacing each element of
     * this stream with the contents of a mapped stream produced by applying
     * the provided mapping function to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert each char to uppercase and lowercase strings
     * CharStream.of('A', 'B', 'C')
     *     .flatMapToObj(c -> Stream.of(String.valueOf(c), String.valueOf(c).toLowerCase()))
     *     .toList();   // returns ["A", "a", "B", "b", "C", "c"]
     *
     * // Generate multiple objects from each character
     * CharStream.of('x', 'y')
     *     .flatMapToObj(c -> Stream.of("Char: " + c, "Code: " + (int) c))
     *     .toList();   // returns ["Char: x", "Code: 120", "Char: y", "Code: 121"]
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
     * @return a new object-valued {@link Stream} consisting of the flattened contents of the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns the returned stream itself.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> flatMapToObj(CharFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns an object-valued Stream consisting of the results of replacing each element of
     * this stream with the contents of a collection produced by applying
     * the provided mapping function to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert each char to collection of strings
     * CharStream.of('A', 'B', 'C')
     *     .flatmapToObj(c -> Arrays.asList(String.valueOf(c), String.valueOf(Character.toLowerCase(c))))
     *     .toList();   // returns ["A", "a", "B", "b", "C", "c"]
     *
     * // Use lists to generate multiple values
     * CharStream.of('x', 'y')
     *     .flatmapToObj(c -> Arrays.asList(c, Character.toUpperCase(c)))
     *     .toList();   // returns ['x', 'X', 'y', 'Y']
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * <p>A {@code null} mapped collection is treated as empty.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function that transforms each element to a Collection
     * @return a new object-valued {@link Stream} consisting of the flattened contents of the collections produced by the mapper
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> flatmapToObj(CharFunction<? extends Collection<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException; //NOSONAR

    /**
     * Returns an object-valued Stream consisting of the results of replacing each element of
     * this stream with the contents of an array produced by applying
     * the provided mapping function to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert each char to array of strings
     * CharStream.of('A', 'B', 'C')
     *     .flatMapArrayToObj(c -> new String[] { String.valueOf(c), String.valueOf(Character.toLowerCase(c)) })
     *     .toList();   // returns ["A", "a", "B", "b", "C", "c"]
     *
     * // Generate multiple objects from each character
     * CharStream.of('x', 'y')
     *     .flatMapArrayToObj(c -> new Character[] { c, Character.toUpperCase(c) })
     *     .toList();   // returns ['x', 'X', 'y', 'Y']
     * }</pre>
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * <p>A {@code null} mapped array is treated as empty.
     *
     * @param <T> the element type of the new stream
     * @param mapper a non-interfering, stateless function that transforms each element to an array
     * @return a new object-valued {@link Stream} consisting of the flattened contents of the arrays produced by the mapper
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     */
    @Beta
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> flatMapArrayToObj(CharFunction<T[]> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream consisting of the results of applying the given function to the elements of this stream,
     * and only including non-empty results. This is useful for operations that may produce optional values,
     * allowing you to filter out empty optionals in a single operation.
     *
     * <p>This is an intermediate operation.
     *
     * <p>Note: copied from StreamEx: <a href="https://github.com/amaembo/streamex">StreamEx</a> under Apache License 2.0 and may be modified.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Extract only digit characters
     * CharStream.of('a', 'b', '1', '2', 'c')
     *       .mapPartial(c -> Character.isDigit(c) ? OptionalChar.of(c) : OptionalChar.empty())
     *       .toArray();   // returns ['1', '2']
     *
     * // Convert uppercase letters only
     * CharStream.of('a', 'B', 'c', 'D', 'e')
     *       .mapPartial(c -> Character.isUpperCase(c) ? OptionalChar.of(Character.toLowerCase(c)) : OptionalChar.empty())
     *       .toArray();   // returns ['b', 'd']
     * }</pre>
     *
     * <p>The mapper must return an empty optional - never {@code null} - for an element that has no result; a {@code null}
     * return fails with a {@link NullPointerException} when the element is reached.
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param mapper a non-interfering, stateless function that transforms each element from char to OptionalChar
     * @return a new {@code CharStream} containing only the char values from non-empty {@code OptionalChar} results
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #filter(CharPredicate)
     * @see #map(CharUnaryOperator)
     */
    @Beta
    @ParallelSupported
    @IntermediateOp
    public abstract CharStream mapPartial(CharFunction<OptionalChar> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream consisting of the results of applying the given mapper function to the first and last element of the ranges in this stream,
     * where elements in a range are determined by the sameRange predicate.
     * The first argument tested by sameRange is the first element of the current range, and the second argument is the next element to check.
     * If {@code true} is returned, the next element belongs to the same range as the first element.
     *
     * <p>For example, if this stream contains elements ['a', 'b', 'c', 'j', 'k', 't', 'u'] and the sameRange predicate returns true
     * when the difference between elements is less than 2, the stream will map ranges ['a','b'], ['c','c'], ['j','k'], ['t','u'].
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Group consecutive characters and return first of each group
     * CharStream.of('a', 'b', 'c', 'x', 'y', 'z')
     *       .rangeMap((first, next) -> next - first <= 2, (first, last) -> first)
     *       .toCharList();   // returns ['a', 'x'] (first of ranges 'a'-'c' and 'x'-'z')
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
    public abstract CharStream rangeMap(final CharBiPredicate sameRange, final CharBinaryOperator mapper)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream consisting of the results of applying the given mapper function to the first and last element of the ranges in this stream,
     * where elements in a range are determined by the sameRange predicate.
     * The first argument tested by sameRange is the first element of the current range, and the second argument is the next element to check.
     * If {@code true} is returned, the next element belongs to the same range as the first element.
     *
     * <p>For example, if this stream contains elements ['a', 'b', 'c', 'j', 'k', 't', 'u'] and the sameRange predicate returns true
     * when the difference between elements is less than 2, the stream will map ranges ['a','b'], ['c','c'], ['j','k'], ['t','u'] to objects
     * using the mapper function.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Map character ranges to String representations
     * Stream<String> ranges = CharStream.of('a', 'b', 'c', 'j', 'k', 't', 'u')
     *     .rangeMapToObj(
     *         (first, next) -> next - first < 2,
     *         (first, last) -> first + "-" + last);
     * ranges.toList();   // returns ["a-b", "c-c", "j-k", "t-u"]
     *
     * // Map digit characters within distance 1 of each range start to String labels
     * Stream<String> digitRanges = CharStream.of('0', '1', '2', '5', '6', '9')
     *     .rangeMapToObj(
     *         (first, next) -> next - first <= 1,
     *         (first, last) -> first == last ? String.valueOf(first) : first + ".." + last);
     * digitRanges.toList();   // returns ["0..1", "2", "5..6", "9"]
     *
     * // Empty stream returns empty result
     * CharStream.empty()
     *     .rangeMapToObj((first, next) -> true, (first, last) -> "")
     *     .toList();   // returns []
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
    public abstract <T> Stream<T> rangeMapToObj(final CharBiPredicate sameRange, final CharBiFunction<? extends T> mapper)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Collapses consecutive elements in the stream into groups based on a predicate.
     * Elements for which the predicate returns {@code true} when applied to adjacent elements are grouped together into lists.
     *
     * <p>For example, if this stream contains elements ['a', 'b', 'e', 'f', 'g', 'j'] and the predicate
     * tests whether the difference between consecutive elements is less than 3,
     * the resulting stream will contain [['a', 'b'], ['e', 'f', 'g'], ['j']].
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Group consecutive characters with small gaps
     * Stream<CharList> groups = CharStream.of('a', 'b', 'e', 'f', 'g', 'j')
     *     .collapse((last, next) -> next - last < 3);
     * groups.map(CharList::toString).toList();   // returns ["[a, b]", "[e, f, g]", "[j]"]
     *
     * // Group identical adjacent characters
     * Stream<CharList> runs = CharStream.of('a', 'a', 'b', 'b', 'b', 'c')
     *     .collapse((last, next) -> next == last);
     * runs.map(CharList::toString).toList();   // returns ["[a, a]", "[b, b, b]", "[c]"]
     *
     * // Empty stream returns empty result
     * CharStream.empty()
     *     .collapse((last, next) -> true)
     *     .toList();   // returns []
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
    public abstract Stream<CharList> collapse(final CharBiPredicate collapsible) throws IllegalStateException, IllegalArgumentException;

    /**
     * Collapses consecutive elements in the stream by applying a merge function when elements are collapsible.
     * When adjacent elements satisfy the collapsible predicate, they are merged using the provided merge function.
     *
     * <p>For example, if this stream contains elements ['a', 'b', 'e', 'f', 'g', 'j'] and the predicate
     * tests whether the difference between consecutive elements is less than 3,
     * and the merge function returns the latter element, the resulting stream will contain ['b', 'g', 'j'].
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collapse consecutive characters, keeping the last of each group
     * CharStream.of('a', 'b', 'e', 'f', 'g', 'j')
     *     .collapse((last, next) -> next - last < 3, (a, b) -> b)
     *     .toArray();   // returns ['b', 'g', 'j']
     *
     * // Collapse consecutive characters, keeping the first of each group
     * CharStream.of('a', 'b', 'e', 'f', 'g', 'j')
     *     .collapse((last, next) -> next - last < 3, (a, b) -> a)
     *     .toArray();   // returns ['a', 'e', 'j']
     *
     * // Collapse identical adjacent characters by keeping the last
     * CharStream.of('a', 'a', 'b', 'b', 'b', 'c')
     *     .collapse((last, next) -> next == last, (a, b) -> b)
     *     .toArray();   // returns ['a', 'b', 'c']
     *
     * // Single-element stream
     * CharStream.of('x')
     *     .collapse((last, next) -> true, (a, b) -> b)
     *     .toArray();   // returns ['x']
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
    public abstract CharStream collapse(final CharBiPredicate collapsible, final CharBinaryOperator mergeFunction)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Collapses consecutive elements in the stream by applying a merge function when elements are collapsible.
     * When adjacent elements satisfy the collapsible predicate, they are merged using the provided merge function.
     * The collapsible predicate takes three elements: the first and last elements of the current group, and the next element in the stream.
     *
     * <p>For example, if this stream contains elements ['a', 'b', 'e', 'f', 'g', 'j'] and the predicate
     * tests whether the next element is within 2 of the first element of the current group,
     * and the merge function returns the latter element, the resulting stream will contain ['b', 'g', 'j'].
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collapse with tri-predicate considering first and last of group
     * CharStream.of('a', 'b', 'e', 'f', 'g', 'j')
     *     .collapse((first, last, next) -> next - first <= 2, (a, b) -> b)
     *     .toArray();   // returns ['b', 'g', 'j']
     *
     * // Collapse where third element must be within range of first element
     * CharStream.of('a', 'b', 'c', 'x', 'y', 'z')
     *     .collapse((first, last, next) -> next - first <= 2, (a, b) -> b)
     *     .toArray();   // returns ['c', 'z']
     *
     * // Empty stream returns empty result
     * CharStream.empty()
     *     .collapse((first, last, next) -> true, (a, b) -> b)
     *     .toArray();   // returns []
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
    public abstract CharStream collapse(final CharTriPredicate collapsible, final CharBinaryOperator mergeFunction)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Performs a scan (also known as prefix sum, cumulative sum, running total, or integral) operation on the elements of the stream.
     * The scan operation takes a binary operator (the accumulator) and applies it cumulatively on the stream elements,
     * successively combining each element in order from the start to produce a stream of accumulated results.
     *
     * <p>For example, given a stream of characters ['a', 'b', 'c'] and an accumulator that returns the greater character,
     * the output would be a stream of characters ['a', 'b', 'c'] (each element is the running maximum).
     *
     * <p>This is an intermediate operation.
     * This operation is sequential only, even when called on a parallel stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Running maximum of characters
     * CharStream.of('b', 'a', 'd', 'c')
     *     .scan((a, b) -> a > b ? a : b)
     *     .toArray();   // ['b', 'b', 'd', 'd']
     *
     * // Running sum of UTF-16 code-unit values (as char)
     * CharStream.of((char)1, (char)2, (char)3, (char)4)
     *     .scan((a, b) -> (char)(a + b))
     *     .toArray();   // [(char)1, (char)3, (char)6, (char)10]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * <p>The first successfully read source element initializes the result without invoking the accumulator.</p>
     *
     * @param accumulator a {@code CharBinaryOperator} that takes two parameters: the current accumulated value and the current stream element, and returns a new accumulated value.
     * @return a new {@code CharStream} consisting of the results of the scan operation on the elements of the original stream.
     *         Returns an empty stream if this stream is empty.
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#scan(BinaryOperator)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract CharStream scan(final CharBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Performs a scan (also known as prefix sum, cumulative sum, running total, or integral) operation on the elements of the stream.
     * The scan operation takes an initial value and a binary operator (the accumulator) and applies it cumulatively on the stream elements,
     * successively combining each element in order from the start to produce a stream of accumulated results.
     *
     * <p>For example, given a stream of code-unit values [(char)1, (char)2, (char)3, (char)4], an initial value of
     * {@code (char)10}, and an accumulator that performs addition, the output would be
     * [(char)11, (char)13, (char)16, (char)20].
     *
     * <p>This is an intermediate operation.
     * This operation is sequential only, even when called on a parallel stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Running maximum starting from a seed
     * CharStream.of('b', 'a', 'd', 'c')
     *     .scan('z', (a, b) -> a > b ? a : b)
     *     .toArray();   // ['z', 'z', 'z', 'z']
     *
     * // Sum of code-unit values with initial offset
     * CharStream.of((char)1, (char)2, (char)3)
     *     .scan((char)10, (a, b) -> (char)(a + b))
     *     .toArray();   // [(char)11, (char)13, (char)16]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @param init the initial value. It's only used once by the accumulator to calculate the first element in the returned stream.
     *        It will be ignored if this stream is empty and won't be the first element of the returned stream.
     * @param accumulator a {@code CharBinaryOperator} that takes two parameters: the current accumulated value and the current stream element, and returns a new accumulated value.
     * @return a new {@code CharStream} consisting of the results of the scan operation on the elements of the original stream.
     *         Returns an empty stream if this stream is empty.
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#scan(Object, BiFunction)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract CharStream scan(final char init, final CharBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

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
     * CharStream.of((char)1, (char)2, (char)3)
     *     .scan((char)10, true, (a, b) -> (char)(a + b))
     *     .toArray();   // [(char)10, (char)11, (char)13, (char)16]
     *
     * // Exclude the initial value from the result
     * CharStream.of((char)1, (char)2, (char)3)
     *     .scan((char)10, false, (a, b) -> (char)(a + b))
     *     .toArray();   // [(char)11, (char)13, (char)16]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @param init the initial accumulated value; also emitted first when {@code initIncluded} is {@code true}
     * @param initIncluded if {@code true}, the {@code init} value is included as the first element of the returned stream;
     *        if {@code false}, the scan starts from the first stream element combined with {@code init}, and {@code init} itself is not emitted.
     * @param accumulator a {@code CharBinaryOperator} that takes two parameters: the current accumulated value and the current stream element, and returns a new accumulated value.
     * @return a new {@code CharStream} consisting of the results of the scan operation on the elements of the original stream.
     *         If {@code initIncluded} is {@code true}, the stream always starts with {@code init} (even if this stream is empty).
     *         If {@code initIncluded} is {@code false}, an empty stream is returned when this stream is empty.
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#scan(Object, boolean, BiFunction)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract CharStream scan(final char init, final boolean initIncluded, final CharBinaryOperator accumulator)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream consisting of the specified elements followed by the elements of this stream.
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharStream.of('c', 'd').prepend('a', 'b').toArray();   // returns ['a', 'b', 'c', 'd']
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
    public abstract CharStream prepend(final char... a) throws IllegalStateException;

    /**
     * Returns a stream consisting of the elements of this stream with the specified elements appended.
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharStream.of('a', 'b').append('c', 'd').toArray();   // returns ['a', 'b', 'c', 'd']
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
    public abstract CharStream append(final char... a) throws IllegalStateException;

    /**
     * Returns a stream consisting of this stream's elements when it is non-empty, or the specified elements when it is empty.
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharStream.empty().appendIfEmpty('x', 'y').toArray();  // returns ['x', 'y']
     * CharStream.of('a').appendIfEmpty('x', 'y').toArray();  // returns ['a']
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @param a the elements to append if this stream is empty
     * @return a stream containing this stream's elements if it is non-empty, otherwise the specified elements; this stream itself if {@code a} is {@code null} or empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract CharStream appendIfEmpty(final char... a) throws IllegalStateException;

    /**
     * Returns a CharList containing all elements of this stream.
     *
     * <p>This is a terminal operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect characters from a string
     * CharList list1 = CharStream.of("Hello")
     *     .toCharList();
     * // Result: ['H', 'e', 'l', 'l', 'o']
     *
     * // Filter and collect
     * CharList list2 = CharStream.of("Hello World")
     *     .filter(Character::isUpperCase)
     *     .toCharList();
     * // Result: ['H', 'W']
     *
     * // Transform and collect
     * CharList list3 = CharStream.of("abc")
     *     .map(Character::toUpperCase)
     *     .toCharList();
     * // Result: ['A', 'B', 'C']
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; buffers all elements in memory.
     *
     * @return a CharList containing all elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract CharList toCharList() throws IllegalStateException;

    /**
     * Returns a Map whose keys and values are the result of applying the provided
     * mapping functions to the input elements.
     *
     * <p>If the mapped keys contain duplicates (according to {@link Object#equals(Object)}),
     * an {@code IllegalStateException} is thrown when the collection operation is performed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Map characters to their uppercase versions
     * Map<Character, Character> map1 = CharStream.of("abc")
     *     .toMap(c -> c, c -> Character.toUpperCase(c));
     * // Result: {'a'='A', 'b'='B', 'c'='C'}
     *
     * // Map digit characters to their numeric values
     * Map<Character, Integer> map2 = CharStream.of("123")
     *     .toMap(c -> c, c -> c - '0');
     * // Result: {'1'=1, '2'=2, '3'=3}
     *
     * // Throws IllegalStateException on duplicate keys
     * CharStream.of("aab")
     *     .toMap(c -> c, c -> Character.toUpperCase(c));   // throws on duplicate key 'a'
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; retains the accumulated result map; memory use depends on its keys and mapped values.
     *
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param <E> the type of exception that the key mapping function may throw
     * @param <E2> the type of exception that the value mapping function may throw
     * @param keyMapper a mapping function to produce keys
     * @param valueMapper a mapping function to produce values
     * @return a Map whose keys and values are the result of applying mapping functions to the input elements
     * @throws IllegalStateException if the stream is already closed, or if duplicate keys are encountered
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper} is {@code null}
     * @throws E if the key mapping function throws an exception
     * @throws E2 if the value mapping function throws an exception
     * @see Collectors#toMap(Function, Function)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, V, E extends Exception, E2 extends Exception> Map<K, V> toMap(Throwables.CharFunction<? extends K, E> keyMapper,
            Throwables.CharFunction<? extends V, E2> valueMapper) throws IllegalStateException, IllegalArgumentException, E, E2;

    /**
     * Returns a Map whose keys and values are the result of applying the provided
     * mapping functions to the input elements.
     *
     * <p>If the mapped keys contain duplicates (according to the result map's key-equivalence rules),
     * an {@code IllegalStateException} is thrown when the collection operation is performed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect into a LinkedHashMap to preserve insertion order
     * LinkedHashMap<Character, String> map1 = CharStream.of("abc")
     *     .toMap(c -> c, c -> "Value-" + c, () -> new LinkedHashMap<Character, String>());
     * // Result: {'a'="Value-a", 'b'="Value-b", 'c'="Value-c"} in insertion order
     *
     * // Collect into a TreeMap for sorted keys
     * TreeMap<Character, Integer> map2 = CharStream.of("cab")
     *     .toMap(c -> c, c -> (int) c, Suppliers.ofTreeMap());
     * // Result: {'a'=97, 'b'=98, 'c'=99} in natural order
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; retains the accumulated result map; memory use depends on its keys and mapped values.
     *
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param <M> the type of the resulting Map
     * @param <E> the type of exception that the key mapping function may throw
     * @param <E2> the type of exception that the value mapping function may throw
     * @param keyMapper a mapping function to produce keys
     * @param valueMapper a mapping function to produce values
     * @param mapFactory a supplier providing a new empty Map into which the results will be inserted
     * @return a Map whose keys and values are the result of applying mapping functions to the input elements
     * @throws IllegalStateException if the stream is already closed, or if duplicate keys are encountered
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, {@code mapFactory} is {@code null}
     * @throws NullPointerException if {@code mapFactory} returns {@code null}
     * @throws E if the key mapping function throws an exception
     * @throws E2 if the value mapping function throws an exception
     * @see Collectors#toMap(Function, Function, Supplier)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(Throwables.CharFunction<? extends K, E> keyMapper,
            Throwables.CharFunction<? extends V, E2> valueMapper, Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2;

    /**
     * Returns a Map whose keys and values are the result of applying the provided
     * mapping functions to the input elements.
     *
     * <p>If the mapped keys contain duplicates (according to {@link Object#equals(Object)}),
     * the value mapping function is applied to each equal element, and the results are merged
     * using the provided merging function.
     *
     * <p>On a parallel stream the values of a key reach {@code mergeFunction} in an unspecified order, so an
     * order-sensitive merge function (such as keeping the first value, as in the sequential examples below) can give a
     * different result.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Count character occurrences using merge function
     * Map<Character, Integer> map1 = CharStream.of("aabbcc")
     *     .toMap(c -> c, c -> 1, Integer::sum);
     * // Result: {'a'=2, 'b'=2, 'c'=2}
     *
     * // Keep first value on duplicate keys
     * Map<Character, String> map2 = CharStream.of("abac")
     *     .toMap(c -> c, c -> "First-" + c, (v1, v2) -> v1);
     * // Result: {'a'="First-a", 'b'="First-b", 'c'="First-c"}
     *
     * // Keep last value on duplicate keys
     * Map<Character, String> map3 = CharStream.of("abac")
     *     .toMap(c -> c, c -> "Last-" + c, (v1, v2) -> v2);
     * // Result: {'a'="Last-a", 'b'="Last-b", 'c'="Last-c"}
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; retains the accumulated result map; memory use depends on its keys and mapped values.
     *
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param <E> the type of exception that the key mapping function may throw
     * @param <E2> the type of exception that the value mapping function may throw
     * @param keyMapper a mapping function to produce keys
     * @param valueMapper a mapping function to produce values
     * @param mergeFunction a merge function, used to resolve collisions between values associated with the same key
     * @return a Map whose keys and values are the result of applying mapping functions to the input elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, {@code mergeFunction} is {@code null}
     * @throws E if the key mapping function throws an exception
     * @throws E2 if the value mapping function throws an exception
     * @see Collectors#toMap(Function, Function, BinaryOperator)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, V, E extends Exception, E2 extends Exception> Map<K, V> toMap(Throwables.CharFunction<? extends K, E> keyMapper,
            Throwables.CharFunction<? extends V, E2> valueMapper, BinaryOperator<V> mergeFunction)
            throws IllegalStateException, IllegalArgumentException, E, E2;

    /**
     * Returns a Map whose keys and values are the result of applying the provided
     * mapping functions to the input elements.
     *
     * <p>If the mapped keys contain duplicates (according to the result map's key-equivalence rules),
     * the value mapping function is applied to each equal element, and the results are merged
     * using the provided merging function. The Map is created by a provided supplier function.
     *
     * <p>On a parallel stream the values of a key reach {@code mergeFunction} in an unspecified order, so an
     * order-sensitive merge function (such as keeping the first value) can give a different result.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Count character occurrences in a LinkedHashMap
     * LinkedHashMap<Character, Integer> map1 = CharStream.of("aabbcc")
     *     .toMap(c -> c, c -> 1, Integer::sum, () -> new LinkedHashMap<Character, Integer>());
     * // Result: {'a'=2, 'b'=2, 'c'=2} in insertion order
     *
     * // Collect to TreeMap with merge function for sorted output
     * TreeMap<Character, String> map2 = CharStream.of("abacbd")
     *     .toMap(c -> c, c -> String.valueOf(c), (v1, v2) -> v1 + v2, Suppliers.ofTreeMap());
     * // Result: {'a'="aa", 'b'="bb", 'c'="c", 'd'="d"} in natural order
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; retains the accumulated result map; memory use depends on its keys and mapped values.
     *
     * @param <K> the output type of the key mapping function
     * @param <V> the output type of the value mapping function
     * @param <M> the type of the resulting Map
     * @param <E> the type of exception that the key mapping function may throw
     * @param <E2> the type of exception that the value mapping function may throw
     * @param keyMapper a mapping function to produce keys
     * @param valueMapper a mapping function to produce values
     * @param mergeFunction a merge function, used to resolve collisions between values associated with the same key
     * @param mapFactory a supplier providing a new empty Map into which the results will be inserted
     * @return a Map whose keys and values are the result of applying mapping functions to the input elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if any of {@code keyMapper}, {@code valueMapper}, {@code mergeFunction}, {@code mapFactory} is {@code null}
     * @throws NullPointerException if {@code mapFactory} returns {@code null}
     * @throws E if the key mapping function throws an exception
     * @throws E2 if the value mapping function throws an exception
     * @see Collectors#toMap(Function, Function, BinaryOperator, Supplier)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(Throwables.CharFunction<? extends K, E> keyMapper,
            Throwables.CharFunction<? extends V, E2> valueMapper, BinaryOperator<V> mergeFunction, Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2;

    /**
     * Groups the elements of this stream according to a classification function and
     * performs a reduction operation on the values associated with each key using
     * the specified downstream Collector.
     *
     * <p>On a parallel stream the downstream collector receives the elements of a key in an unspecified order, so an
     * order-sensitive downstream such as {@code toList()} holds a permutation of them.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Group characters by type (letter vs digit)
     * Map<String, List<Character>> map1 = CharStream.of("a1b2c3")
     *     .groupTo(c -> Character.isDigit(c) ? "digit" : "letter", Collectors.toList());
     * // Result: {"letter"=['a','b','c'], "digit"=['1','2','3']} (HashMap iteration order is unspecified)
     *
     * // Group and count characters by uppercase/lowercase
     * Map<String, Long> map2 = CharStream.of("AaBbCc")
     *     .groupTo(c -> Character.isUpperCase(c) ? "upper" : "lower", Collectors.counting());
     * // Result: {"upper"=3, "lower"=3}
     *
     * // Group characters by code-unit value range
     * Map<Integer, String> map3 = CharStream.of("abc123")
     *     .groupTo(c -> c / 10, Collectors.mapping(String::valueOf, Collectors.joining()));
     * // Result: {4="1", 5="23", 9="abc"}
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported};
     * maintains a downstream accumulation result for each key; additional buffering depends on the collector.
     *
     * @param <K> the type of the keys
     * @param <D> the result type of the downstream reduction
     * @param <E> the type of exception that the classification function may throw
     * @param keyMapper a classifier function mapping input elements to keys; {@code null} keys are permitted
     * @param downstream a Collector implementing the downstream reduction
     * @return a Map containing the results of the group-by operation
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code keyMapper} or {@code downstream} is {@code null}
     * @throws E if the classification function throws an exception
     * @see Collectors#groupingBy(Function, Collector)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, D, E extends Exception> Map<K, D> groupTo(Throwables.CharFunction<? extends K, E> keyMapper,
            final Collector<? super Character, ?, D> downstream) throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Groups the elements of this stream according to a classification function and
     * performs a reduction operation on the values associated with each key using
     * the specified downstream Collector. The Map produced by the Collector is created
     * with the supplied factory function.
     *
     * <p>On a parallel stream the downstream collector receives the elements of a key in an unspecified order, so an
     * order-sensitive downstream such as {@code toList()} holds a permutation of them.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Group into LinkedHashMap to preserve insertion order
     * LinkedHashMap<String, List<Character>> map1 = CharStream.of("a1b2c3")
     *     .groupTo(c -> Character.isDigit(c) ? "digit" : "letter",
     *              Collectors.toList(),
     *              () -> new LinkedHashMap<String, List<Character>>());
     * // Result: {"letter"=['a','b','c'], "digit"=['1','2','3']} in insertion order
     *
     * // Group into TreeMap for sorted keys
     * TreeMap<Character, Long> map2 = CharStream.of("aabbcc")
     *     .groupTo(c -> c, Collectors.counting(), Suppliers.ofTreeMap());
     * // Result: {'a'=2, 'b'=2, 'c'=2} in natural order
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported};
     * maintains a downstream accumulation result for each key; additional buffering depends on the collector.
     *
     * @param <K> the type of the keys
     * @param <D> the result type of the downstream reduction
     * @param <M> the type of the resulting Map
     * @param <E> the type of exception that the classification function may throw
     * @param keyMapper a classifier function mapping input elements to keys; a {@code null} key is allowed
     *        when the map created by {@code mapFactory} permits it
     * @param downstream a Collector implementing the downstream reduction
     * @param mapFactory a supplier providing a new empty Map into which the results will be inserted
     * @return a Map containing the results of the group-by operation
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code keyMapper}, {@code downstream}, or {@code mapFactory} is {@code null}
     * @throws NullPointerException if {@code mapFactory} returns {@code null}
     * @throws E if the classification function throws an exception
     * @see Collectors#groupingBy(Function, Collector, Supplier)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, D, M extends Map<K, D>, E extends Exception> M groupTo(Throwables.CharFunction<? extends K, E> keyMapper,
            final Collector<? super Character, ?, D> downstream, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E;

    /**
     * Performs a reduction on the elements of this stream, using the provided identity value and
     * an associative accumulation function, and returns the reduced value.
     *
     * <p>The {@code identity} value must be an identity for the {@code accumulator} function, meaning that for all
     * {@code c}, {@code accumulator.applyAsChar(identity, c) == c} (and {@code accumulator.applyAsChar(c, identity) == c}
     * for parallel streams), because parallel execution seeds each active worker with {@code identity} (and returns
     * {@code identity} when the stream is empty). The {@code accumulator} function must be associative (and commutative
     * on parallel streams).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find the maximum character
     * char max = CharStream.of("hello")
     *     .reduce(Character.MIN_VALUE, (a, b) -> a > b ? a : b);
     * // Result: 'o'
     *
     * // Find the minimum character
     * char min = CharStream.of("hello")
     *     .reduce(Character.MAX_VALUE, (a, b) -> a < b ? a : b);
     * // Result: 'e'
     *
     * // Sum code-unit values (with identity)
     * char sum = CharStream.of("abc")
     *     .reduce((char) 0, (a, b) -> (char) (a + b));
     * // Result: character with value 294 (97+98+99)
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
    public abstract char reduce(char identity, CharBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Performs a reduction on the elements of this stream, using an associative accumulation function,
     * and returns an OptionalChar describing the reduced value, if any.
     *
     * <p>This is a terminal operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find the maximum character (returns empty for empty stream)
     * OptionalChar max = CharStream.of("hello")
     *     .reduce((a, b) -> a > b ? a : b);
     * // Result: OptionalChar['o']
     *
     * // Find the minimum character
     * OptionalChar min = CharStream.of("world")
     *     .reduce((a, b) -> a < b ? a : b);
     * // Result: OptionalChar['d']
     *
     * // Empty stream returns empty Optional
     * OptionalChar empty = CharStream.empty()
     *     .reduce((a, b) -> a > b ? a : b);
     * // Result: OptionalChar.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param accumulator an associative, non-interfering, stateless function for combining two values
     * @return an OptionalChar describing the result of the reduction
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#reduce(BinaryOperator)
     */
    @ParallelSupported
    @TerminalOp
    public abstract OptionalChar reduce(CharBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Performs a mutable reduction operation on the elements of this stream using a
     * Collector-like pattern with supplier, accumulator, and combiner functions.
     *
     * <p>This is a terminal operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect characters into a StringBuilder
     * String result1 = CharStream.of("hello")
     *     .collect(StringBuilder::new,
     *              StringBuilder::append,
     *              StringBuilder::append)
     *     .toString();
     * // Result: "hello"
     *
     * // Collect into a custom container
     * List<Character> list = CharStream.of("abc")
     *     .collect(ArrayList::new,
     *              List::add,
     *              List::addAll);
     * // Result: ['a', 'b', 'c']
     *
     * // Collect uppercase letters into a set
     * Set<Character> set = CharStream.of("AaBbCc")
     *     .filter(Character::isUpperCase)
     *     .collect(HashSet::new,
     *              Set::add,
     *              Set::addAll);
     * // Result: {'A', 'B', 'C'}
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; memory use is determined by the supplied result container and accumulator.
     *
     * @param <R> the type of the mutable result container
     * @param supplier a function that creates a new mutable result container.
     *                 For a parallel execution, this function may be called multiple times
     *                 and must return a fresh value each time.
     * @param accumulator an associative, non-interfering, stateless function that must fold an element into a result container
     * @param combiner an associative, non-interfering, stateless function that accepts two result containers and merges their contents,
     *                 which must be compatible with the accumulator function. The combiner function must fold the elements
     *                 from the second result container into the first result container.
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
    public abstract <R> R collect(Supplier<R> supplier, ObjCharConsumer<? super R> accumulator, BiConsumer<R, R> combiner)
            throws IllegalStateException, IllegalArgumentException, NullPointerException;

    /**
     * Performs a mutable reduction operation on the elements of this stream using only
     * a supplier and an accumulator function. This is a simplified collect operation for
     * use when the result container type has a built-in combining operation.
     *
     * <p>Only call this method when the returned type {@code R} is one of these types:
     * {@code Collection/Map/StringBuilder/Multiset/Multimap/BooleanList/IntList/.../DoubleList}.
     * Otherwise, please call {@link #collect(Supplier, ObjCharConsumer, BiConsumer)}.
     *
     * <p>This is a terminal operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Collect into StringBuilder (has built-in combining)
     * String result1 = CharStream.of("world")
     *     .collect(StringBuilder::new, StringBuilder::append)
     *     .toString();
     * // Result: "world"
     *
     * // Collect into ArrayList
     * List<Character> list = CharStream.of("abc")
     *     .collect(ArrayList::new, List::add);
     * // Result: ['a', 'b', 'c']
     *
     * // Collect into CharList (optimized primitive list)
     * CharList charList = CharStream.of("xyz")
     *     .collect(CharList::new, CharList::add);
     * // Result: ['x', 'y', 'z']
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; memory use is determined by the supplied result container and accumulator.
     *
     * @param <R> the type of the mutable result container. Must be one of:
     *            {@code Collection/Map/StringBuilder/Multiset/Multimap/BooleanList/IntList/.../DoubleList}
     * @param supplier a function that creates a new mutable result container.
     *                 For a parallel execution, this function may be called multiple times
     *                 and must return a fresh value each time.
     * @param accumulator an associative, non-interfering, stateless function that must fold an element into a result container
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
     *         {@link #collect(Supplier, ObjCharConsumer, BiConsumer)} with an explicit combiner.
     * @see #collect(Supplier, ObjCharConsumer, BiConsumer)
     * @see Stream#collect(Supplier, BiConsumer)
     * @see Stream#collect(Supplier, BiConsumer, BiConsumer)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <R> R collect(Supplier<R> supplier, ObjCharConsumer<? super R> accumulator)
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
     * CharStream.of('a', 'b', 'c', 'd', 'e')
     *     .forEach(System.out::println);
     * // prints: a, b, c, d, e (each on a new line)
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
    public abstract <E extends Exception> void forEach(final Throwables.CharConsumer<E> action) throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Performs an action for each element of this stream, passing the element's index
     * (0-based position in the stream) as well as the element itself to the action.
     *
     * <p>This is a terminal operation that closes the stream after execution.
     *
     * <p>The behavior of this operation is explicitly nondeterministic for parallel streams.
     * For parallel stream pipelines, this operation does not guarantee to respect the encounter
     * order of the stream, as doing so would sacrifice the benefit of parallelism.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharStream.of('x', 'y', 'z')
     *     .forEachIndexed((index, value) ->
     *         System.out.println("Element at index " + index + ": " + value));
     * // prints:
     * // Element at index 0: x
     * // Element at index 1: y
     * // Element at index 2: z
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception that the action may throw
     * @param action a non-interfering action to perform on the elements, taking both index and element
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
    public abstract <E extends Exception> void forEachIndexed(Throwables.IntCharConsumer<E> action)
            throws IllegalStateException, IllegalArgumentException, ArithmeticException, E;

    /**
     * Returns whether any elements of this stream match the provided predicate.
     * May not evaluate the predicate on all elements if not necessary for
     * determining the result. If the stream is empty then {@code false} is returned
     * and the predicate is not evaluated.
     *
     * <p>This is a short-circuiting terminal operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Check if any character is uppercase
     * boolean hasUpper = CharStream.of("Hello World")
     *     .anyMatch(Character::isUpperCase);   // returns true
     *
     * // Check if any character is a digit
     * boolean hasDigit = CharStream.of("abc")
     *     .anyMatch(Character::isDigit);   // returns false
     *
     * // Empty stream returns false
     * boolean result = CharStream.empty()
     *     .anyMatch(c -> c == 'a');   // returns false
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate that tests each element
     * @return {@code true} if any elements of the stream match the provided predicate, otherwise {@code false}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> boolean anyMatch(final Throwables.CharPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns whether all elements of this stream match the provided predicate.
     * May not evaluate the predicate on all elements if not necessary for
     * determining the result. If the stream is empty then {@code true} is returned
     * and the predicate is not evaluated.
     *
     * <p>This is a short-circuiting terminal operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Check if all characters are lowercase
     * boolean allLower = CharStream.of("hello")
     *     .allMatch(Character::isLowerCase);   // returns true
     *
     * // Check if all characters are letters
     * boolean allLetters = CharStream.of("Hello123")
     *     .allMatch(Character::isLetter);   // returns false
     *
     * // Empty stream returns true
     * boolean result = CharStream.empty()
     *     .allMatch(c -> c == 'a');   // returns true
     *
     * // Validate all characters are within a range
     * boolean inRange = CharStream.of("abc")
     *     .allMatch(c -> c >= 'a' && c <= 'z');   // returns true
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate that tests each element
     * @return {@code true} if either all elements of the stream match the provided predicate or the stream is empty, otherwise {@code false}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> boolean allMatch(final Throwables.CharPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns whether no elements of this stream match the provided predicate.
     * May not evaluate the predicate on all elements if not necessary for
     * determining the result. If the stream is empty then {@code true} is returned
     * and the predicate is not evaluated.
     *
     * <p>This is a short-circuiting terminal operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Check that no characters are digits
     * boolean noDigits = CharStream.of("Hello")
     *     .noneMatch(Character::isDigit);   // returns true
     *
     * // Check that no characters are uppercase
     * boolean noUpper = CharStream.of("Hello World")
     *     .noneMatch(Character::isUpperCase);   // returns false (has 'H' and 'W')
     *
     * // Empty stream returns true
     * boolean result = CharStream.empty()
     *     .noneMatch(c -> c == 'a');   // returns true
     *
     * // Validate no special characters
     * boolean noSpecial = CharStream.of("abc123")
     *     .noneMatch(c -> !Character.isLetterOrDigit(c));   // returns true
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate that tests each element
     * @return {@code true} if either no elements of the stream match the provided predicate or the stream is empty, otherwise {@code false}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> boolean noneMatch(final Throwables.CharPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns the first element of this stream wrapped in an {@code OptionalChar}, or an empty
     * {@code OptionalChar} if this stream is empty. This is a short-circuiting terminal operation:
     * it stops at the first element without processing the rest of the stream, which is then closed.
     *
     * <p>This method is an alias of {@link #first()} even in parallel: it reads the first element
     * from the current pipeline iterator. Sequential streams preserve encounter order; parallel
     * intermediate operations may already have reordered the original source. The {@code findFirst} name is kept to align with
     * the standard {@link java.util.stream.Stream#findFirst()} API naming conventions.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalChar first = CharStream.of('a', 'b', 'c').findFirst();  // returns OptionalChar.of('a')
     * OptionalChar none = CharStream.empty().findFirst();             // returns OptionalChar.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential} (an alias of {@link #first()}); does not buffer elements in memory.
     *
     * @return an {@code OptionalChar} containing the first element of the stream, or an empty {@code OptionalChar} if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @see #first()
     * @see #findAny()
     * @see #findFirst(Throwables.CharPredicate)
     * @see #findAny(Throwables.CharPredicate)
     * @see #last()
     */
    @SequentialOnly
    @TerminalOp
    public OptionalChar findFirst() throws IllegalStateException {
        assertNotClosed();

        return first();
    }

    /**
     * Returns the first element of this stream wrapped in an {@code OptionalChar}, or an empty
     * {@code OptionalChar} if this stream is empty. This is a short-circuiting terminal operation:
     * it stops at the first element without processing the rest of the stream, which is then closed.
     *
     * <p>This method is an alias of {@link #first()} even in parallel: it reads the first element
     * from the current pipeline iterator. Sequential streams preserve encounter order; parallel
     * intermediate operations may already have reordered the original source. Use {@link #findAny(Throwables.CharPredicate)} for an
     * unordered parallel search. The {@code findAny} name is kept to align with the standard Stream API naming conventions.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalChar any = CharStream.of('a', 'b', 'c').findAny();  // returns OptionalChar.of('a')
     * OptionalChar none = CharStream.empty().findAny();           // returns OptionalChar.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential} (an alias of {@link #first()}); does not buffer elements in memory.
     *
     * @return an {@code OptionalChar} containing the first element of the stream, or an empty {@code OptionalChar} if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @see #first()
     * @see #findFirst()
     * @see #findFirst(Throwables.CharPredicate)
     * @see #findAny(Throwables.CharPredicate)
     * @see #last()
     */
    @SequentialOnly
    @TerminalOp
    public OptionalChar findAny() throws IllegalStateException {
        assertNotClosed();

        return first();
    }

    /**
     * Returns the first element of this stream that matches the given {@code predicate}, wrapped in an
     * {@code OptionalChar}, or an empty {@code OptionalChar} if no element matches. This is a
     * short-circuiting terminal operation: it stops at the first match, and the stream is then closed.
     *
     * <p>When several elements match, the one at the smallest encounter-order index in the current
     * pipeline wins. Parallel intermediate operations may already have reordered the original source.
     * If that ordering guarantee is not needed,
     * {@link #findAny(Throwables.CharPredicate)} may find a match faster in parallel.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalChar firstUpper = CharStream.of('a', 'B', 'c', 'D').findFirst(Character::isUpperCase);  // returns OptionalChar.of('B')
     * OptionalChar none = CharStream.of('a', 'b', 'c').findFirst(Character::isUpperCase);             // returns OptionalChar.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate to test each element of the stream
     * @return an {@code OptionalChar} containing the first element that matches the predicate, or an empty {@code OptionalChar} if no element matches
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     * @see #findAny(Throwables.CharPredicate)
     * @see #findLast(Throwables.CharPredicate)
     * @see #findFirst()
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> OptionalChar findFirst(final Throwables.CharPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns any element of this stream that matches the given {@code predicate}, wrapped in an
     * {@code OptionalChar}, or an empty {@code OptionalChar} if no element matches. This is a
     * short-circuiting terminal operation: it stops as soon as a match is found, and the stream is then closed.
     *
     * <p>In sequential streams this behaves exactly like {@link #findFirst(Throwables.CharPredicate)}. In parallel
     * streams there is no ordering guarantee: the matching element found first by any worker thread is
     * returned, so the result may differ between runs — which is what can make it faster than
     * {@link #findFirst(Throwables.CharPredicate)} in parallel. (Note the contrast with the no-arg {@link #findAny()},
     * which is an alias of {@link #first()}.)</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalChar anyUpper = CharStream.of('a', 'B', 'c', 'D').findAny(Character::isUpperCase);  // returns a matching element, e.g. OptionalChar.of('B')
     * OptionalChar none = CharStream.of('a', 'b', 'c').findAny(Character::isUpperCase);           // returns OptionalChar.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate to test each element of the stream
     * @return an {@code OptionalChar} containing a matching element, or an empty {@code OptionalChar} if no element matches
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     * @see #findFirst(Throwables.CharPredicate)
     * @see #findLast(Throwables.CharPredicate)
     * @see #findAny()
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> OptionalChar findAny(final Throwables.CharPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns the last element of this stream that matches the given {@code predicate}, wrapped in an
     * {@code OptionalChar}, or an empty {@code OptionalChar} if no element matches. This is a terminal
     * operation, and the stream is then closed.
     *
     * <p>Finding the last match generally requires traversing the source. Array-backed streams may
     * instead search backwards and stop at the first matching element. When several elements match,
     * the one at the largest encounter-order index in the current pipeline wins. Parallel
     * intermediate operations may already have reordered the original source.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalChar lastUpper = CharStream.of('a', 'B', 'c', 'D').findLast(Character::isUpperCase);  // returns OptionalChar.of('D')
     * OptionalChar none = CharStream.of('a', 'b', 'c').findLast(Character::isUpperCase);            // returns OptionalChar.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param <E> the type of exception that the predicate may throw
     * @param predicate a non-interfering, stateless predicate to test each element of the stream
     * @return an {@code OptionalChar} containing the last element that matches the predicate, or an empty {@code OptionalChar} if no element matches
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     * @see #findFirst(Throwables.CharPredicate)
     * @see #findAny(Throwables.CharPredicate)
     * @see #last()
     */
    @Beta
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> OptionalChar findLast(final Throwables.CharPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns an {@code OptionalChar} describing the minimum element of this
     * stream, or an empty optional if this stream is empty. This is a special
     * case of a reduction and is equivalent to:
     * <pre>{@code
     *     return reduce((a, b) -> a <= b ? a : b);
     * }</pre>
     *
     * <p>This is a terminal operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharStream.of('e', 'b', 'h', 'a', 'i').min();                     // returns OptionalChar['a']
     *
     * CharStream.empty().min();                                         // returns OptionalChar.empty()
     *
     * // Safe retrieval with default value
     * char minValue = CharStream.of('x', 'y', 'z').min().orElse('a');   // returns 'x'
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return an {@code OptionalChar} containing the minimum element of this
     *         stream, or an empty {@code OptionalChar} if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalChar min() throws IllegalStateException;

    /**
     * Returns an {@code OptionalChar} describing the maximum element of this
     * stream, or an empty optional if this stream is empty. This is a special
     * case of a reduction and is equivalent to:
     * <pre>{@code
     *     return reduce((a, b) -> a >= b ? a : b);
     * }</pre>
     *
     * <p>This is a terminal operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharStream.of('e', 'b', 'h', 'a', 'i').max();                     // returns OptionalChar['i']
     *
     * CharStream.empty().max();                                         // returns OptionalChar.empty()
     *
     * // Safe retrieval with default value
     * char maxValue = CharStream.of('x', 'y', 'z').max().orElse('a');   // returns 'z'
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return an {@code OptionalChar} containing the maximum element of this
     *         stream, or an empty {@code OptionalChar} if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalChar max() throws IllegalStateException;

    /**
     * Returns the k-th largest element in the stream.
     * If the stream contains fewer than k elements, an empty {@code OptionalChar} is returned.
     *
     * <p>This is a terminal operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Find the 2nd largest element
     * CharStream.of('j', 'z', 'p', 'b', 'x').kthLargest(2);   // returns OptionalChar['x']
     *
     * // Find the largest element (same as max)
     * CharStream.of('e', 'b', 'h', 'a').kthLargest(1);   // returns OptionalChar['h']
     *
     * // When k exceeds stream size
     * CharStream.of('a', 'b', 'c').kthLargest(5);   // returns OptionalChar.empty()
     * }</pre>
     *
     * <p><b>Note:</b> {@code CharStream} (like {@code ByteStream}) intentionally omits the {@code top(n)} /
     * {@code top(n, Comparator)} family that the other primitive streams ({@code ShortStream}, {@code IntStream},
     * {@code LongStream}, {@code FloatStream}, {@code DoubleStream}) provide — for the small
     * {@code char} domain the n largest elements are easily obtained otherwise: use {@code sorted()}
     * (ascending) and take the tail, or {@code boxed().top(n)} on the resulting {@code Stream<Character>}.
     * This is by design.
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; buffers up to {@code k} elements in memory,
     * except that an unsorted array-backed stream may sort a copy of all its elements, and an iterator-backed stream that is
     * unsorted (or sorted with {@code k > 262144}) and has {@code k > 512} counts the elements after the first 4096 in a fixed
     * 512 KB histogram.
     *
     * @param k the position of the element to find (1-based, so k=1 returns the largest element,
     *          k=2 returns the second-largest, etc.)
     * @return an {@code OptionalChar} containing the k-th largest element, or an empty {@code OptionalChar}
     *         if the stream contains fewer than k elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code k} is less than 1.
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalChar kthLargest(int k) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns the sum of the Unicode code-unit values of all elements in this stream as an {@code int}.
     * The values are accumulated in a {@code long} and then converted to {@code int}. For an empty
     * stream, {@code 0} is returned. This is a special case of a reduction.
     *
     * <p>This is a terminal operation.
     *
     * <p><b>Note:</b> if the total sum exceeds {@link Integer#MAX_VALUE}, an {@link ArithmeticException} is thrown
     * rather than silently overflowing. That happens at modest sizes: 32,769 elements of U+FFFF are enough,
     * and about 70,000 typical CJK characters. {@code summaryStatistics().getSum()} returns the same total as a
     * {@code long} and cannot overflow in practice.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Sum of Unicode code-unit values of 'A' (65), 'B' (66), 'C' (67), 'D' (68)
     * int total = CharStream.of('A', 'B', 'C', 'D').sum();       // returns 266
     *
     * CharStream.empty().sum();                                  // returns 0
     *
     * // Sum of code-unit values of '1' (49), '2' (50), '3' (51)
     * int digitSum = CharStream.of("123".toCharArray()).sum();   // returns 150
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return the sum of Unicode code-unit values of elements in this stream as an {@code int},
     *         or {@code 0} if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws ArithmeticException if the sum overflows an {@code int}
     * @see #average()
     * @see #summaryStatistics()
     */
    @SequentialOnly
    @TerminalOp
    public abstract int sum() throws IllegalStateException, ArithmeticException;

    /**
     * Returns an {@code OptionalDouble} describing the arithmetic mean of the Unicode code-unit values
     * of elements of this stream, or an empty optional if this stream is empty.
     *
     * <p>This is a terminal operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Average of 'A'(65), 'B'(66), 'C'(67), 'D'(68) = 266/4 = 66.5
     * CharStream.of('A', 'B', 'C', 'D').average();   // returns OptionalDouble[66.5]
     *
     * // Average of 'a'(97), 'b'(98), 'c'(99) = 294/3 = 98.0
     * CharStream.of('a', 'b', 'c').average();                            // returns OptionalDouble[98.0]
     *
     * CharStream.empty().average();                                      // returns OptionalDouble.empty()
     *
     * // Safe retrieval with default value
     * double avg = CharStream.of('x', 'y', 'z').average().orElse(0.0);   // returns 121.0
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return an {@code OptionalDouble} containing the arithmetic mean of the Unicode code-unit values,
     *         or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @see #sum()
     * @see #summaryStatistics()
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalDouble average() throws IllegalStateException;

    /**
     * Returns statistics about the elements of this stream, including count, sum,
     * min, max, and average.
     *
     * <p>This is a terminal operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharSummaryStatistics stats = CharStream.of('A', 'B', 'C', 'D', 'E').summaryStatistics();
     * System.out.println("Count: " + stats.getCount());      // 5
     * System.out.println("Sum: " + stats.getSum());          // 335
     * System.out.println("Min: " + stats.getMin());          // 'A'
     * System.out.println("Max: " + stats.getMax());          // 'E'
     * System.out.println("Average: " + stats.getAverage());  // 67.0
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return a CharSummaryStatistics describing various summary data about the
     *         elements of this stream
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract CharSummaryStatistics summaryStatistics() throws IllegalStateException;

    /**
     * Returns a pair consisting of CharSummaryStatistics for the elements of this stream,
     * and an Optional containing a map of percentiles if the stream is not empty.
     * To calculate the percentiles of the elements in the stream, all elements will be loaded into memory and sorted
     * (using parallel sort when this stream is parallel) if not already sorted.
     *
     * <p>This is a terminal operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Get both statistics and percentiles
     * Pair<CharSummaryStatistics, Optional<Map<Percentage, Character>>> result =
     *     CharStream.of("Hello World")
     *         .summaryStatisticsAndPercentiles();
     *
     * CharSummaryStatistics stats = result.left();
     * System.out.println("Count: " + stats.getCount());
     * System.out.println("Min: " + stats.getMin());
     * System.out.println("Max: " + stats.getMax());
     *
     * // Access percentile values
     * result.right().ifPresent(percentiles -> {
     *     Character median = percentiles.get(Percentage._50);
     *     Character p25 = percentiles.get(Percentage._25);
     *     Character p75 = percentiles.get(Percentage._75);
     *     System.out.println("Median (50th percentile): " + median);
     *     System.out.println("25th percentile: " + p25);
     *     System.out.println("75th percentile: " + p75);
     * });
     *
     * // Empty stream returns empty percentiles
     * Pair<CharSummaryStatistics, Optional<Map<Percentage, Character>>> emptyResult =
     *     CharStream.empty().summaryStatisticsAndPercentiles();
     * // emptyResult.right() is Optional.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; buffers all elements in memory.
     *
     * @return a Pair containing CharSummaryStatistics and an Optional map of percentile values.
     *         The map's keys are Percentage values and the values are the corresponding percentile values.
     *         The Optional is empty if the stream is empty.
     * @throws IllegalStateException if the stream is already closed
     */
    @ParallelSupported
    @TerminalOp
    public abstract Pair<CharSummaryStatistics, Optional<Map<Percentage, Character>>> summaryStatisticsAndPercentiles() throws IllegalStateException;

    /**
     * Merges this stream with another stream, selecting elements based on the provided selector function.
     * The selector function determines which stream's next element to choose when both streams have elements available.
     *
     * <p>This is an intermediate operation. The merge itself pulls elements sequentially, while preserving parallel mode if this stream is parallel.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharStream.of('a', 'c', 'e')
     *       .mergeWith(CharStream.of('b', 'd', 'f'), (a, b) -> a < b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *       .toArray();   // returns ['a', 'b', 'c', 'd', 'e', 'f']
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; merge step is sequential, while preserving parallel mode if this stream is parallel; does not buffer elements in memory.
     *
     * @param b the other stream to merge with ({@code null} is treated as an empty stream); closed when the returned stream is closed
     * @param nextSelector a function to determine which element should be selected as the next element.
     *                     Takes elements from both streams and returns {@code MergeResult.TAKE_FIRST} to select
     *                     the element from this stream, or {@code MergeResult.TAKE_SECOND} to select from stream b
     * @return a new stream containing elements merged from both streams
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     */
    @SequentialOnly
    @IntermediateOp
    public abstract CharStream mergeWith(final CharStream b, final CharBiFunction<MergeResult> nextSelector)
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
     * // Combine characters using max function
     * CharStream.of('a', 'b', 'c')
     *           .zipWith(CharStream.of('x', 'y', 'z', 'w'),
     *                    (a, b) -> a > b ? a : b)
     *           .toCharList();   // returns ['x', 'y', 'z'] (length of shorter stream)
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param b the CharStream to be combined with the current CharStream. Must be {@code non-null}. Will be closed along with this CharStream.
     * @param zipFunction a CharBinaryOperator that determines the combination of elements in the combined CharStream.
     * @return a new CharStream that is the result of combining the current CharStream with the given CharStream
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     * @see #zipWith(CharStream, char, char, CharBinaryOperator)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract CharStream zipWith(CharStream b, CharBinaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException;

    /**
     * Zips this stream with two other streams using the provided zip function.
     * This is an intermediate operation that combines elements from three streams.
     *
     * <p>The resulting stream will have the length of the shortest of the three streams.
     * If any stream is longer, its remaining elements are ignored.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Combine three streams selecting the maximum character
     * CharStream.of('a', 'b', 'c')
     *           .zipWith(CharStream.of('x', 'y'), CharStream.of('1', '2'),
     *                    (a, b, c) -> a > b ? (a > c ? a : c) : (b > c ? b : c))
     *           .toCharList();   // returns ['x', 'y'] (length of shortest stream)
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param b the second CharStream to be combined with the current CharStream. Will be closed along with this CharStream.
     * @param c the third CharStream to be combined with the current CharStream. Will be closed along with this CharStream.
     * @param zipFunction a CharTernaryOperator that determines the combination of elements in the combined CharStream.
     * @return a new CharStream that is the result of combining the current CharStream with the given CharStreams
     * @throws IllegalStateException if this stream, {@code b}, or {@code c} is already closed
     * @throws IllegalArgumentException if {@code b}, {@code c}, or {@code zipFunction} is {@code null}
     * @see #zipWith(CharStream, CharStream, char, char, char, CharTernaryOperator)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract CharStream zipWith(CharStream b, CharStream c, CharTernaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException;

    /**
     * Zips this stream with the given stream using the provided zip function, with default values for missing elements.
     * This is an intermediate operation that combines elements from two streams pairwise.
     *
     * <p>The resulting stream will have the length of the longer of the two streams.
     * Default values are used when one stream runs out of elements before the other.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Zip with default values when streams have different lengths
     * CharStream.of('a', 'b', 'c')
     *           .zipWith(CharStream.of('x'), '\0', '\0', (a, b) -> (char)(a + b))
     *           .toCharList();   // returns [(char)('a'+'x'), (char)('b'+'\0'), (char)('c'+'\0')]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param b the CharStream to be combined with the current CharStream. Will be closed along with this CharStream.
     * @param valueForNoneA the default value to use for the current CharStream when it runs out of elements
     * @param valueForNoneB the default value to use for the given CharStream when it runs out of elements
     * @param zipFunction a CharBinaryOperator that determines the combination of elements in the combined CharStream.
     * @return a new CharStream that is the result of combining the current CharStream with the given CharStream
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract CharStream zipWith(CharStream b, char valueForNoneA, char valueForNoneB, CharBinaryOperator zipFunction)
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
     * // Zip three streams with default values for missing elements
     * CharStream.of('a', 'b', 'c')
     *           .zipWith(CharStream.of('x'), CharStream.of('1'),
     *                    '\0', '\0', '\0',
     *                    (a, b, c) -> (char)(a + b + c))
     *           .toCharList();   // returns [(char)('a'+'x'+'1'), (char)('b'+'\0'+'\0'), (char)('c'+'\0'+'\0')]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link ParallelSupported parallel-supported}; does not buffer elements in memory.
     *
     * @param b the second CharStream to be combined with the current CharStream. Will be closed along with this CharStream.
     * @param c the third CharStream to be combined with the current CharStream. Will be closed along with this CharStream.
     * @param valueForNoneA the default value to use for the current CharStream when it runs out of elements
     * @param valueForNoneB the default value to use for the second CharStream when it runs out of elements
     * @param valueForNoneC the default value to use for the third CharStream when it runs out of elements
     * @param zipFunction a CharTernaryOperator that determines the combination of elements in the combined CharStream.
     * @return a new CharStream that is the result of combining the current CharStream with the given CharStreams
     * @throws IllegalStateException if this stream, {@code b}, or {@code c} is already closed
     * @throws IllegalArgumentException if {@code b}, {@code c}, or {@code zipFunction} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract CharStream zipWith(CharStream b, CharStream c, char valueForNoneA, char valueForNoneB, char valueForNoneC, CharTernaryOperator zipFunction)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Converts this CharStream to an IntStream.
     * Each char element is widened to an int value.
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharStream.of('a', 'b', 'c').asIntStream().toArray();   // returns [97, 98, 99]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return an IntStream consisting of the elements of this stream converted to int
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract IntStream asIntStream() throws IllegalStateException;

    /**
     * Returns a Stream consisting of the elements of this stream, each boxed to a Character.
     *
     * <p>This is an intermediate operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharStream.of('a', 'b', 'c').boxed().toList();   // returns ['a', 'b', 'c']
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return a Stream consisting of the elements of this stream, each boxed to a Character
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract Stream<Character> boxed() throws IllegalStateException;

    /**
     * Returns an iterator over the elements of this stream.
     *
     * <p><b>Warning:</b> this method does not close the stream. Close it once the iteration is done - with
     * try-with-resources, as below - or the resources behind it may leak; a warning is logged when the stream has
     * close handlers. Prefer an eager terminal operation such as {@link #toArray()} when lazy pulling is not needed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (CharStream stream = CharStream.of('a', 'b', 'c')) {
     *     CharIterator iter = stream.iterator();
     *
     *     while (iter.hasNext()) {
     *         char value = iter.nextChar();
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
    public CharIterator iterator() throws IllegalStateException {
        assertNotClosed();

        if (!isEmptyCloseHandlers(closeHandlers()) && logger.isWarnEnabled()) {
            logger.warn("Remember to close {} after iteration because it has close handlers", ClassUtil.getSimpleClassName(getClass()));
        }

        return iteratorEx();
    }

    /**
     * @throws IllegalStateException if the stream is already closed.
     */
    abstract CharIteratorEx iteratorEx() throws IllegalStateException;

    // private static final CharStream EMPTY_STREAM = new ArrayCharStream(N.EMPTY_CHAR_ARRAY, true, null);

    /**
     * Returns an empty sequential {@code CharStream} with no elements.
     *
     * <p>This is a factory method that creates an empty stream, which can be useful
     * as a starting point for stream operations or as a default return value. The returned stream
     * has no source elements. Each terminal operation defines its own empty-stream result and may invoke callbacks such as a collector finisher.
     *
     * <p>Each call to this method returns a new empty stream instance. Like all streams,
     * the returned stream can only be consumed once; call this method again to obtain a fresh empty stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Use an empty stream as a default
     * CharStream chars = str == null ? CharStream.empty() : CharStream.of(str);
     *
     * // Use as initial value for stream concatenation
     * CharStream result = CharStream.empty();
     * for (String s : strings) {
     *     result = CharStream.concat(result, CharStream.of(s));
     * }
     *
     * // Terminal operations on empty stream
     * CharStream.empty().count();      // returns 0
     * CharStream.empty().findFirst();  // returns OptionalChar.empty()
     * CharStream.empty().toArray();    // returns empty char array
     * }</pre>
     *
     * @return an empty sequential {@code CharStream}
     * @see #of(char...)
     * @see #ofNullable(Character)
     */
    public static CharStream empty() {
        return new ArrayCharStream(N.EMPTY_CHAR_ARRAY, true, null);
    }

    /**
     * Returns a CharStream that is lazily populated by an input supplier.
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
     * <p>The returned stream is sequential, also when the supplied stream is parallel: the stages already attached to the
     * supplied stream keep running in parallel, but operations added to the returned stream run sequentially unless
     * {@code parallel()} is called on it.
     *
     * <p><b>Implementation Note:</b> a supplier that returns the deferred stream itself fails with {@code IllegalStateException}
     * instead of {@code StackOverflowError}; a stream derived from the deferred stream (for example {@code self.map(f)}) is
     * not detected (see {@link Stream#defer(Supplier)}).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Defer expensive stream creation until needed
     * CharStream deferred = CharStream.defer(() -> {
     *     System.out.println("Stream created");
     *     return CharStream.of("expensive computation result");
     * });
     * // "Stream created" is not printed until the stream is consumed (closing it unused prints nothing)
     * deferred.forEach(System.out::print);   // prints "Stream created", then the result
     *
     * // Conditional stream creation
     * CharStream conditional = CharStream.defer(() ->
     *     System.currentTimeMillis() % 2 == 0
     *         ? CharStream.of("even")
     *         : CharStream.of("odd")
     * );
     * }</pre>
     *
     * @param supplier the supplier that provides the CharStream
     * @return a new CharStream supplied by the given supplier
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @see Stream#defer(Supplier)
     */
    public static CharStream defer(final Supplier<? extends CharStream> supplier) throws IllegalArgumentException {
        N.checkArgNotNull(supplier, cs.supplier);

        // deep review 2026-11-30 (round 6, primitive defer): as Stream.defer (round 5, S-11) - the close handler never
        // invokes the supplier. Closing an untraversed deferred stream (close(), or an ordinary limit(0).toArray()) used
        // to call the supplier only to close what it returned, and a failing supplier made close() throw.
        final DeferredSupplier<CharStream> deferred = deferredSupplier(supplier);

        final CharIteratorEx.DeferredIterator iter = CharIteratorEx.deferEx(() -> {
            final CharStream source = deferred.get(); // null also when the deferred stream is already closed

            return source == null ? CharIteratorEx.empty() : source.iteratorEx();
        });

        // deep review 2026-11-30 (round 6, primitive defer): as Stream.defer (round 5, S-12) - the handler also stops the
        // iterator, first, so that it is stopped even if closing the supplied stream fails. An iterator obtained before
        // close() went on delivering the elements of the closed supplied stream (or, first asked after the close, failed
        // with IllegalStateException); it now reports no further elements. Run-once: a derived stage reaches the handler
        // both through its inherited handlers and through the deferred stream's own close().
        final CharStream result = CharStream.of(iter).onClose(newCloseHandler((Runnable) () -> {
            iter.stop();
            deferred.closeSupplied();
        }));

        deferred.setDeferredStream(result);

        return result;
    }

    /**
     * Returns a sequential {@code CharStream} containing a single element if the specified value is {@code non-null},
     * otherwise returns an empty stream.
     *
     * <p>This method provides null-safe stream creation for single {@code Character} values. It's particularly
     * useful when working with {@code nullable} {@code Character} objects that need to be safely converted to a stream
     * without explicit {@code null} checks. If the input is {@code null}, an empty stream is returned instead of throwing
     * a {@code NullPointerException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Handle potentially null Character
     * Character ch = getOptionalCharacter();  // null may be returned
     * CharStream.ofNullable(ch)
     *     .forEach(System.out::print);  // prints nothing if ch is null
     *
     * // Use in stream operations
     * CharStream.ofNullable(nullableChar)
     *     .map(Character::toUpperCase)
     *     .findFirst()
     *     .ifPresent(System.out::println);
     *
     * // Chaining with other streams
     * CharStream.concat(
     *     CharStream.of("hello"),
     *     CharStream.ofNullable(separatorChar),
     *     CharStream.of("world")
     * ).forEach(System.out::print);
     *
     * // Conditional processing
     * CharStream.ofNullable(optionalChar)
     *     .filter(c -> c >= 'a' && c <= 'z')
     *     .count();  // returns 0 or 1
     * }</pre>
     *
     * @param e the {@code Character} element to include in the stream, may be null
     * @return a {@code CharStream} containing the unboxed char value if the element is {@code non-null},
     *         otherwise an empty {@code CharStream}
     * @see #empty()
     * @see #of(char...)
     * @see java.util.Optional#ofNullable(Object)
     */
    public static CharStream ofNullable(final Character e) {
        return e == null ? empty() : of(e);
    }

    /**
     * Returns a sequential {@code CharStream} whose elements are the specified char values.
     *
     * <p>This is a factory method that creates a stream from a varargs array of primitive char values.
     * The stream will contain all elements in the order they appear in the array. If the array is null
     * or empty, an empty stream is returned.
     *
     * <p>This method is optimized for primitive char values and avoids boxing overhead. It's the
     * most efficient way to create a {@code CharStream} from a known set of char values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create stream from explicit char values
     * CharStream.of('a', 'b', 'c')
     *     .forEach(System.out::print);  // prints abc
     *
     * // Use with array reference
     * char[] chars = {'H', 'e', 'l', 'l', 'o'};
     * CharStream.of(chars)
     *     .map(Character::toUpperCase)
     *     .toArray();  // returns ['H', 'E', 'L', 'L', 'O']
     *
     * // Create single element stream
     * CharStream.of('x')
     *     .count();  // returns 1
     *
     * // Empty array produces empty stream
     * CharStream.of(new char[0])
     *     .findAny();  // returns OptionalChar.empty()
     *
     * // Chaining operations
     * long vowelCount = CharStream.of('a', 'e', 'i', 'o', 'u', 'b', 'c', 'd')
     *     .filter(c -> "aeiou".indexOf(c) >= 0)
     *     .count();  // returns 5
     * }</pre>
     *
     * @param a the char elements of the new stream (varargs or array)
     * @return a new sequential {@code CharStream} containing the specified elements,
     *         or an empty stream if the array is {@code null} or empty
     * @see #of(char[], int, int)
     * @see #of(CharSequence)
     * @see #empty()
     */
    public static CharStream of(final char... a) {
        return N.isEmpty(a) ? empty() : new ArrayCharStream(a);
    }

    /**
     * Returns a sequential {@code CharStream} whose elements are the specified values from the given array
     * between {@code fromIndex} (inclusive) and {@code toIndex} (exclusive).
     *
     * <p>This factory method creates a stream from a sub-range of a char array, allowing you to process
     * only a portion of the array without creating a copy. The stream will contain elements from
     * {@code a[fromIndex]} up to but not including {@code a[toIndex]}.
     *
     * <p>If the array is {@code null} or empty and the indices are both zero (empty range), an empty stream is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Process a sub-range of an array
     * char[] chars = {'a', 'b', 'c', 'd', 'e', 'f'};
     * CharStream.of(chars, 2, 5)
     *     .forEach(System.out::print);  // prints cde
     *
     * // Skip first and last elements
     * char[] data = {'[', 'H', 'e', 'l', 'l', 'o', ']'};
     * String content = CharStream.of(data, 1, data.length - 1)
     *     .mapToObj(String::valueOf)
     *     .collect(Collectors.joining());  // "Hello"
     *
     * // Process middle section
     * char[] buffer = "0123456789".toCharArray();
     * CharStream.of(buffer, 3, 7)
     *     .toArray();  // returns ['3', '4', '5', '6']
     *
     * // Empty range
     * CharStream.of(chars, 2, 2)
     *     .count();  // returns 0
     * }</pre>
     *
     * @param a the array containing the elements
     * @param fromIndex the starting index (inclusive), must be non-negative
     * @param toIndex the ending index (exclusive), must be less than or equal to array length
     * @return a CharStream containing the specified range of elements
     * @throws IndexOutOfBoundsException if {@code fromIndex} is negative, {@code toIndex} is greater than
     *         the array length, or {@code fromIndex} is greater than {@code toIndex}
     * @see #of(char...)
     * @see #of(CharSequence, int, int)
     */
    public static CharStream of(final char[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        return isEmptyRange(N.len(a), fromIndex, toIndex) ? empty() : new ArrayCharStream(a, fromIndex, toIndex);
    }

    /**
     * Returns a sequential {@code CharStream} containing all characters from the specified {@code CharSequence}.
     *
     * <p>This factory method creates a stream from any {@code CharSequence} implementation, including
     * {@code String}, {@code StringBuilder}, {@code StringBuffer}, and {@code CharBuffer}. The stream
     * will contain characters in the order they appear in the sequence.
     *
     * <p>If the {@code CharSequence} is {@code null} or empty, an empty stream is returned.
     *
     * <p>The content is captured when this method is called: a {@code String} is immutable and is read in place, and
     * any other {@code CharSequence} is copied, so later changes to a mutable sequence (for example a
     * {@code StringBuilder}) are not reflected in the stream. The copy of a non-{@code String} sequence costs O(length)
     * time and memory when this method is called, even if the stream is short-circuited or never traversed. For a very
     * large or computed {@code CharSequence}, stream the indices instead:
     * {@code IntStream.range(0, cs.length()).mapToChar(cs::charAt)} reads lazily (the sequence must then not change
     * while that stream is in use).
     *
     * <p>Each element is one UTF-16 code unit, so a supplementary character (such as an emoji) appears as two
     * surrogate elements. Use {@link IntStream#ofCodePoints(CharSequence)} to process code points.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create stream from String
     * CharStream.of("Hello")
     *     .forEach(System.out::print);  // prints Hello
     *
     * // Process StringBuilder content
     * StringBuilder sb = new StringBuilder("Java");
     * CharStream.of(sb)
     *     .map(Character::toUpperCase)
     *     .forEach(System.out::print);  // prints JAVA
     *
     * // Count vowels in a string
     * long vowelCount = CharStream.of("Programming")
     *     .filter(c -> "aeiouAEIOU".indexOf(c) >= 0)
     *     .count();  // returns 3
     *
     * // Convert to uppercase and collect
     * String upper = CharStream.of("hello world")
     *     .map(Character::toUpperCase)
     *     .mapToObj(String::valueOf)
     *     .collect(Collectors.joining());  // "HELLO WORLD"
     *
     * // Works with StringBuffer
     * StringBuffer buffer = new StringBuffer("test");
     * CharStream.of(buffer)
     *     .toArray();  // returns ['t', 'e', 's', 't']
     * }</pre>
     *
     * @param str the {@code CharSequence} containing the characters; may be null
     * @return a new sequential {@code CharStream} containing all characters from the {@code CharSequence},
     *         or an empty stream if the sequence is {@code null} or empty
     * @see #of(CharSequence, int, int)
     * @see #of(char...)
     * @see IntStream#ofCodePoints(CharSequence)
     * @see CharSequence
     * @see String
     */
    public static CharStream of(final CharSequence str) {
        return Strings.isEmpty(str) ? empty() : of(str, 0, str.length());
    }

    /**
     * Returns a sequential {@code CharStream} containing characters from a subsequence of the specified
     * {@code CharSequence} between {@code fromIndex} (inclusive) and {@code toIndex} (exclusive).
     *
     * <p>This factory method creates a stream from a portion of a {@code CharSequence}. The stream will
     * contain characters from {@code str.charAt(fromIndex)} up to but not including {@code str.charAt(toIndex)}.
     *
     * <p>If the {@code CharSequence} is {@code null} or empty, only the range {@code [0, 0)} is valid and returns an empty stream.
     *
     * <p>The range is captured when this method is called: a {@code String} is immutable and is read in place, and
     * the range of any other {@code CharSequence} is copied, so later changes to a mutable sequence are not reflected
     * in the stream. That copy costs O({@code toIndex - fromIndex}) time and memory when this method is called, even if
     * the stream is short-circuited or never traversed; for a very large or computed {@code CharSequence}, use
     * {@code IntStream.range(fromIndex, toIndex).mapToChar(cs::charAt)}, which reads lazily (the sequence must then not
     * change while that stream is in use).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Extract substring as stream
     * CharStream.of("Hello World", 6, 11)
     *     .forEach(System.out::print);  // prints World
     *
     * // Process middle portion of a string
     * String text = "The quick brown fox";
     * CharStream.of(text, 4, 9)
     *     .toArray();  // returns ['q', 'u', 'i', 'c', 'k']
     *
     * // Skip prefix and suffix
     * String quoted = "\"Hello\"";
     * String unquoted = CharStream.of(quoted, 1, quoted.length() - 1)
     *     .mapToObj(String::valueOf)
     *     .collect(Collectors.joining());  // "Hello"
     *
     * // Process StringBuilder range
     * StringBuilder sb = new StringBuilder("abcdefgh");
     * CharStream.of(sb, 2, 6)
     *     .map(Character::toUpperCase)
     *     .forEach(System.out::print);  // prints CDEF
     *
     * // Empty range
     * CharStream.of("text", 2, 2)
     *     .count();  // returns 0
     * }</pre>
     *
     * @param str the {@code CharSequence} containing the characters; may be null
     * @param fromIndex the starting index (inclusive), must be non-negative
     * @param toIndex the ending index (exclusive), must be less than or equal to sequence length
     * @return a new sequential {@code CharStream} containing the specified range of characters
     * @throws IndexOutOfBoundsException if {@code fromIndex} is negative, {@code toIndex} is greater than
     *         the {@code CharSequence} length, or {@code fromIndex} is greater than {@code toIndex}
     * @see #of(CharSequence)
     * @see #of(char[], int, int)
     * @see CharSequence#charAt(int)
     */
    public static CharStream of(final CharSequence str, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        N.checkFromToIndex(fromIndex, toIndex, N.len(str));

        // Only an empty CharSequence short-circuits, as in r148: an empty range of a non-empty one goes through the
        // CharSequence stream, whose toArray() returns the shared empty array (pinned by CharStreamPerformanceMemoryTest G092).
        if (Strings.isEmpty(str)) {
            return empty();
        }

        if (!(str instanceof String)) {
            // Snapshot a mutable sequence (StringBuilder, StringBuffer, CharBuffer, ...) now: the range was validated
            // against the current length, so reading it lazily would ignore later growth and fail mid-pipeline with
            // an IndexOutOfBoundsException after it shrinks. A String is immutable and is read in place below.
            final char[] a = new char[toIndex - fromIndex];

            if (str instanceof StringBuilder) {
                ((StringBuilder) str).getChars(fromIndex, toIndex, a, 0);
            } else if (str instanceof StringBuffer) {
                ((StringBuffer) str).getChars(fromIndex, toIndex, a, 0);
            } else if (str instanceof final CharBuffer cb) {
                // Bulk copy (still a snapshot, not the live view of of(CharBuffer)); CharBuffer.charAt is relative to
                // the position, and a duplicate leaves the caller's position and limit untouched.
                final int pos = cb.position();
                cb.duplicate().limit(pos + toIndex).position(pos + fromIndex).get(a);
            } else {
                for (int i = fromIndex; i < toIndex; i++) {
                    a[i - fromIndex] = str.charAt(i);
                }
            }

            return new ArrayCharStream(a);
        }

        final CharIteratorEx iter = new CharIteratorEx() {
            private int cursor = fromIndex;

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return str.charAt(cursor++);
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                // The validated immutable String range can be skipped without invoking user code.
                return true;
            }

            @Override
            public void advance(final long n) {
                if (n > 0) {
                    cursor = n >= toIndex - cursor ? toIndex : cursor + (int) n;
                }
            }

            @Override
            public long count() {
                final long ret = toIndex - cursor; //NOSONAR
                cursor = toIndex; // count() consumes the remaining elements; the iterator must be exhausted afterwards
                return ret;
            }

            /*
             * toList() (which the inherited toArray() uses, and with it sorted(), reversed() and the other array-based
             * operations) copies the remaining range with one String.getChars call instead of adding one char at a time.
             * An empty remainder, and one too large for a CharList (keeps its OutOfMemoryError), take the inherited path.
             */
            @Override
            public CharList toList() {
                final int len = toIndex - cursor;

                if (len == 0 || len > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final char[] a = new char[len];
                ((String) str).getChars(cursor, toIndex, a, 0);
                cursor = toIndex;

                return CharList.of(a);
            }
        };

        return new IteratorCharStream(iter);
    }

    /**
     * Returns a sequential {@code CharStream} containing the unboxed char values from an array of
     * {@code Character} objects.
     *
     * <p>This factory method converts a {@code Character[]} to a {@code CharStream} by unboxing each
     * {@code Character} object to its primitive char value. The stream will contain all elements in
     * the order they appear in the array.
     *
     * <p><b>Important:</b> Null elements in the array are unboxed to {@code '\0'}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert Character array to CharStream
     * Character[] chars = {'a', 'b', 'c'};
     * CharStream.of(chars)
     *     .forEach(System.out::print);  // prints abc
     *
     * // Process boxed characters
     * Character[] letters = {'H', 'E', 'L', 'L', 'O'};
     * CharStream.of(letters)
     *     .map(Character::toLowerCase)
     *     .toArray();  // returns ['h', 'e', 'l', 'l', 'o']
     *
     * // Count specific characters
     * Character[] data = {'a', 'b', 'a', 'c', 'a'};
     * long count = CharStream.of(data)
     *     .filter(c -> c == 'a')
     *     .count();  // returns 3
     *
     * // Null elements are unboxed to '\0'
     * Character[] withNull = {'a', null, 'b'};
     * CharStream.of(withNull).toArray();  // returns ['a', '\0', 'b']
     * }</pre>
     *
     * @param a the array of {@code Character} objects; may be {@code null} or empty
     * @return a new sequential {@code CharStream} containing the unboxed char values,
     *         or an empty stream if the array is {@code null} or empty
     * @see #of(char...)
     * @see #of(Character[], int, int)
     * @see #of(Collection)
     */
    public static CharStream of(final Character[] a) {
        return N.isEmpty(a) ? empty() : Stream.of(a).mapToChar(FC.unbox());
    }

    /**
     * Returns a sequential {@code CharStream} containing the unboxed char values from a range of a
     * {@code Character} array between {@code fromIndex} (inclusive) and {@code toIndex} (exclusive).
     *
     * <p>This factory method converts a sub-range of a {@code Character[]} to a {@code CharStream}
     * by unboxing each {@code Character} object to its primitive char value. The stream will contain
     * elements from {@code a[fromIndex]} up to but not including {@code a[toIndex]}.
     *
     * <p><b>Important:</b> Null elements in the selected range are unboxed to {@code '\0'}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Process a sub-range of Character array
     * Character[] chars = {'a', 'b', 'c', 'd', 'e', 'f'};
     * CharStream.of(chars, 2, 5)
     *     .forEach(System.out::print);  // prints cde
     *
     * // Skip first and last elements
     * Character[] data = {'[', 'H', 'e', 'l', 'l', 'o', ']'};
     * CharStream.of(data, 1, data.length - 1)
     *     .toArray();  // returns ['H', 'e', 'l', 'l', 'o']
     *
     * // Process middle section
     * Character[] letters = {'A', 'B', 'C', 'D', 'E'};
     * CharStream.of(letters, 1, 4)
     *     .map(Character::toLowerCase)
     *     .toArray();  // returns ['b', 'c', 'd']
     *
     * // Empty range
     * CharStream.of(chars, 2, 2)
     *     .count();  // returns 0
     * }</pre>
     *
     * @param a the array of {@code Character} objects
     * @param fromIndex the starting index (inclusive), must be non-negative
     * @param toIndex the ending index (exclusive), must be less than or equal to array length
     * @return a new sequential {@code CharStream} containing the unboxed char values from the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex} is negative, {@code toIndex} is greater than
     *         the array length, or {@code fromIndex} is greater than {@code toIndex}
     * @see #of(Character[])
     * @see #of(char[], int, int)
     */
    public static CharStream of(final Character[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        return isEmptyRange(N.len(a), fromIndex, toIndex) ? empty() : Stream.of(a, fromIndex, toIndex).mapToChar(FC.unbox());
    }

    /**
     * Returns a sequential {@code CharStream} containing the unboxed char values from a {@code Collection}
     * of {@code Character} objects.
     *
     * <p>This factory method converts a {@code Collection<Character>} to a {@code CharStream} by
     * unboxing each {@code Character} object to its primitive char value. The stream will process
     * elements in the iteration order of the collection.
     *
     * <p><b>Important:</b> Null elements in the collection are unboxed to {@code '\0'}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert List<Character> to CharStream
     * List<Character> chars = Arrays.asList('h', 'e', 'l', 'l', 'o');
     * CharStream.of(chars)
     *     .forEach(System.out::print);  // prints hello
     *
     * // Process Set<Character>
     * Set<Character> uniqueChars = new HashSet<>(Arrays.asList('a', 'b', 'c', 'a'));
     * CharStream.of(uniqueChars)
     *     .sorted()
     *     .toArray();  // returns ['a', 'b', 'c']
     *
     * // Transform and collect
     * List<Character> lowercase = Arrays.asList('a', 'b', 'c');
     * char[] uppercase = CharStream.of(lowercase)
     *     .map(Character::toUpperCase)
     *     .toArray();  // returns ['A', 'B', 'C']
     *
     * // Count specific characters
     * Collection<Character> data = Arrays.asList('a', 'b', 'a', 'c', 'a');
     * long count = CharStream.of(data)
     *     .filter(c -> c == 'a')
     *     .count();  // returns 3
     *
     * // Empty collection
     * CharStream.of(Collections.emptyList())
     *     .findAny();  // returns OptionalChar.empty()
     * }</pre>
     *
     * @param c the {@code Collection} of {@code Character} objects; may be {@code null} or empty
     * @return a new sequential {@code CharStream} containing the unboxed char values,
     *         or an empty stream if the collection is {@code null} or empty
     * @see #of(Character[])
     * @see #of(char...)
     * @see Stream#of(Collection)
     */
    public static CharStream of(final Collection<? extends Character> c) {
        return N.isEmpty(c) ? empty() : Stream.of(c).mapToChar(FC.unbox());
    }

    /**
     * Returns a sequential {@code CharStream} containing the elements provided by the specified
     * {@code CharIterator}.
     *
     * <p>This factory method creates a stream from a {@code CharIterator}, which is a specialized
     * iterator for primitive char values. The stream will consume the iterator and produce elements
     * in the order they are returned by the iterator.
     *
     * <p>If the iterator is {@code null}, an empty stream is returned.
     *
     * <p><b>Note:</b> The iterator should not be used after being passed to this method, as the
     * stream will consume it during processing.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create stream from CharIterator
     * CharIterator iter = CharIterator.of('a', 'b', 'c');
     * CharStream.of(iter)
     *     .forEach(System.out::print);  // prints abc
     *
     * // Process iterator from char array
     * char[] chars = {'H', 'e', 'l', 'l', 'o'};
     * CharIterator charIter = CharIterator.of(chars);
     * CharStream.of(charIter)
     *     .map(Character::toUpperCase)
     *     .toArray();  // returns ['H', 'E', 'L', 'L', 'O']
     *
     * // Custom CharIterator implementation
     * CharIterator customIter = new CharIterator() {
     *     private int count = 0;
     *     public boolean hasNext() { return count < 3; }
     *     public char nextChar() { return (char)('a' + count++); }
     * };
     * CharStream.of(customIter)
     *     .count();  // returns 3
     *
     * // Null iterator produces empty stream
     * CharStream.of((CharIterator) null)
     *     .findAny();  // returns OptionalChar.empty()
     * }</pre>
     *
     * @param iterator the {@code CharIterator} providing the elements; may be null
     * @return a new sequential {@code CharStream} containing the elements from the iterator,
     *         or an empty stream if the iterator is null
     * @see CharIterator
     * @see #of(char...)
     * @see #of(CharSequence)
     */
    public static CharStream of(final CharIterator iterator) {
        return iterator == null ? empty() : new IteratorCharStream(iterator);
    }

    /**
     * Returns a sequential {@code CharStream} containing characters from the specified {@code CharBuffer}
     * from its current position to its limit.
     *
     * <p>This factory method creates a stream from a {@code CharBuffer}, reading characters from
     * the buffer's current position up to (but not including) its limit.
     *
     * <p>If the buffer is {@code null}, an empty stream is returned.
     *
     * <p>The window {@code [position, limit)} is fixed when this method is called. The elements are read from the
     * buffer when the stream is traversed (directly from its backing array when {@link CharBuffer#hasArray()} is
     * {@code true}, otherwise by absolute {@code get(int)} on a {@link CharBuffer#duplicate() duplicate} taken when this
     * method is called), so the stream is a live view of that window: a write to the buffer is seen by elements not
     * yet read. This method never changes the buffer's position or limit, and changing them afterwards (for example
     * with {@code limit(n)}, {@code flip()} or {@code clear()}) does not affect the stream, so the buffer remains
     * usable right away.
     * The buffer should not be modified concurrently during stream processing.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Create stream from CharBuffer
     * CharBuffer buffer = CharBuffer.wrap("Hello");
     * CharStream.of(buffer)
     *     .forEach(System.out::print);  // prints Hello
     *
     * // Process CharBuffer with position/limit
     * CharBuffer buf = CharBuffer.wrap("0123456789");
     * buf.position(3);
     * buf.limit(7);
     * CharStream.of(buf)
     *     .toArray();  // returns ['3', '4', '5', '6']
     *
     * // Transform buffer content
     * CharBuffer data = CharBuffer.allocate(5);
     * data.put("hello");
     * data.flip();  // switches to read mode
     * CharStream.of(data)
     *     .map(Character::toUpperCase)
     *     .forEach(System.out::print);  // prints HELLO
     *
     * // Count characters in buffer range
     * CharBuffer textBuf = CharBuffer.wrap("Programming");
     * textBuf.position(3).limit(8);
     * long count = CharStream.of(textBuf)
     *     .count();  // returns 5
     *
     * // Null buffer produces empty stream
     * CharStream.of((CharBuffer) null)
     *     .findAny();  // returns OptionalChar.empty()
     * }</pre>
     *
     * @param buf the {@code CharBuffer} to read from; may be null
     * @return a new sequential {@code CharStream} containing characters from the buffer's current
     *         position to its limit, or an empty stream if the buffer is null
     * @see CharBuffer
     * @see #of(char...)
     * @see #of(CharSequence)
     */
    public static CharStream of(final CharBuffer buf) {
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
            return IntStream.empty().mapToChar(i -> 0);
        }

        // Read through a duplicate taken now: it shares the content (so the stream stays a live view) but has its own
        // position and limit, so a later limit(n)/flip()/clear() on the caller's buffer cannot shrink the window under
        // the stream - get(int) checks the CURRENT limit and would throw mid-traversal. The array path above is immune.
        final CharBuffer view = buf.duplicate();

        // Keep one run-once no-op close handler (not EMPTY_CLOSE_HANDLER, which counts as none) so iterator()'s close
        // warning and onClose()/close() behaviour stay consistent with the original range().map*(view::get) shape.
        final Collection<LocalRunnable> closeHandlers = mergeCloseHandlers(() -> {
            // the internal range stream's close(): nothing to release
        }, null);

        // Local class avoids capturing view/buf in synthetic final fields so the buffer is released on exhaustion.
        final class BufferIterator extends CharIteratorEx {
            private CharBuffer buffer;
            private int cursor;
            private final int toIndex;

            BufferIterator(final CharBuffer buffer) {
                this.buffer = buffer;
                this.cursor = buffer.position();
                this.toIndex = buffer.limit();
            }

            @Override
            public boolean hasNext() {
                return cursor < toIndex;
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                if (cursor >= toIndex) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final char ret = buffer.get(cursor++);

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
            public char[] toArray() {
                if (cursor >= toIndex) {
                    return N.EMPTY_CHAR_ARRAY; // what the inherited toList().trimToSize().internalArray() returned
                }

                final char[] result = new char[toIndex - cursor];
                buffer.get(cursor, result);
                cursor = toIndex;
                buffer = null;
                return result;
            }

            @Override
            public CharList toList() {
                return CharList.of(toArray());
            }
        }

        return new IteratorCharStream(new BufferIterator(view), closeHandlers);
    }

    /**
     * Returns a sequential {@code CharStream} containing characters read from the specified {@code File}.
     *
     * <p>This factory method creates a stream that reads characters from a file using UTF-8
     * ({@code IOUtil.DEFAULT_CHARSET}), <i>not</i> the JVM platform default charset. The file is opened
     * when the stream is created and should be properly closed after use, preferably using a
     * try-with-resources statement.
     *
     * <p>The returned stream is automatically configured to close the underlying {@code Reader}
     * when the stream is closed, ensuring proper resource cleanup.
     *
     * <p><b>Important:</b> Always use try-with-resources or explicitly close the stream to prevent
     * resource leaks. The file reader will remain open until the stream is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Read and process file characters with automatic resource management
     * try (CharStream chars = CharStream.of(new File("data.txt"))) {
     *     chars.filter(Character::isLetter)
     *          .forEach(System.out::print);
     * }  // closes the file automatically
     *
     * // Count line-feed characters in a file
     * try (CharStream chars = CharStream.of(new File("document.txt"))) {
     *     long newlineCount = chars.filter(c -> c == '\n').count();
     *     System.out.println("Line feeds: " + newlineCount);
     * }
     *
     * // Extract all digits from a file
     * try (CharStream chars = CharStream.of(new File("numbers.txt"))) {
     *     char[] digits = chars.filter(Character::isDigit).toArray();
     * }
     *
     * // Convert file content to uppercase
     * try (CharStream chars = CharStream.of(new File("input.txt"))) {
     *     String result = chars.map(Character::toUpperCase)
     *                          .mapToObj(String::valueOf)
     *                          .collect(Collectors.joining());
     * }
     *
     * // Read first 100 characters from a large file
     * try (CharStream chars = CharStream.of(new File("largefile.txt"))) {
     *     char[] first100 = chars.limit(100).toArray();
     * }
     * }</pre>
     *
     * <p><b>Note:</b> By design this factory reads using UTF-8 ({@code IOUtil.DEFAULT_CHARSET}), which is
     * <i>not</i> the JVM platform-default charset. For explicit charset control, open the file yourself and
     * pass an {@code InputStreamReader} configured for the desired {@link java.nio.charset.Charset} to
     * {@link #of(Reader)}.
     *
     * <p>After the file is opened, reading is deferred until the returned stream is consumed. Consumption throws {@link UncheckedIOException} if reading from the file fails.</p>
     *
     * @param file the {@code File} to read from; must not be null
     * @return a new sequential {@code CharStream} containing the characters from the file
     * @throws IllegalArgumentException if {@code file} is {@code null} or a directory
     * @throws UncheckedIOException if the file cannot be opened for reading
     * @see #of(Reader)
     * @see #of(Reader, boolean)
     * @see java.io.Reader
     */
    public static CharStream of(final File file) throws IllegalArgumentException, UncheckedIOException {
        return of(IOUtil.newFileReader(file), true);
    }

    /**
     * Returns a sequential {@code CharStream} containing characters read from the specified {@code Reader}.
     *
     * <p>This factory method creates a stream that reads characters from a {@code Reader}. The reader
     * will <b>NOT</b> be automatically closed when the stream is closed or consumed. The caller is
     * responsible for managing the reader's lifecycle and closing it appropriately.
     *
     * <p>If you want the reader to be automatically closed when the stream is closed, use
     * {@link #of(Reader, boolean)} with {@code true} as the second parameter.
     *
     * <p>If the reader is {@code null}, an empty stream is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Read from a reader that will be managed separately
     * try (Reader reader = new StringReader("Hello World")) {
     *     CharStream.of(reader)
     *         .filter(Character::isLetter)
     *         .forEach(System.out::print);  // prints HelloWorld
     * }
     *
     * // Process characters from InputStreamReader
     * try (Reader inputReader = new InputStreamReader(inputStream)) {
     *     CharStream.of(inputReader)
     *         .map(Character::toLowerCase)
     *         .toArray();
     * }
     *
     * // Read from BufferedReader
     * try (BufferedReader bufferedReader = new BufferedReader(new FileReader("file.txt"))) {
     *     long charCount = CharStream.of(bufferedReader).count();
     * }
     *
     * // Null reader produces empty stream
     * CharStream.of((Reader) null)
     *     .findAny();  // returns OptionalChar.empty()
     * }</pre>
     *
     * <p>Reading is deferred until the returned stream is consumed. Reads are buffered, so a short-circuiting operation can advance the reader beyond the characters it emits; closing the stream discards unread buffered characters. Consumption throws {@link UncheckedIOException} if reading from {@code reader} fails.
     * A {@code read} call that returns {@code 0} (which only a non-conforming or non-blocking {@code Reader} does) is treated as the
     * end of the input, like {@code -1}.</p>
     *
     * @param reader the {@code Reader} to read from; may be null
     * @return a new sequential {@code CharStream} containing the characters from the reader,
     *         or an empty stream if the reader is null
     * @see #of(Reader, boolean)
     * @see #of(File)
     * @see java.io.Reader
     */
    public static CharStream of(final Reader reader) {
        return of(reader, false);
    }

    /**
     * Returns a sequential {@code CharStream} containing characters read from the specified {@code Reader},
     * with an option to automatically close the reader when the stream is closed.
     *
     * <p>This factory method creates a stream that reads characters from a {@code Reader}. If
     * {@code closeReaderWhenStreamIsClosed} is {@code true}, the reader will be automatically closed
     * when the stream's {@link #close()} method is called or when a terminal operation completes.
     * This is useful when you want the stream to manage the reader's lifecycle.
     *
     * <p>If {@code closeReaderWhenStreamIsClosed} is {@code false}, the reader will remain open
     * after the stream is closed, and the caller is responsible for closing it.
     *
     * <p>If the reader is {@code null}, an empty stream is returned.
     *
     * <p><b>Recommended:</b> When {@code closeReaderWhenStreamIsClosed} is {@code true}, use
     * try-with-resources to ensure proper resource cleanup even if exceptions occur.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Automatic reader cleanup with try-with-resources
     * try (Reader reader = new FileReader("data.txt");
     *      CharStream chars = CharStream.of(reader, true)) {
     *     chars.filter(Character::isDigit)
     *          .forEach(System.out::print);
     * }  // closes the reader automatically
     *
     * // Manual reader management
     * try (Reader reader = new StringReader("Hello")) {
     *     CharStream.of(reader, false).forEach(System.out::print);
     * } // the caller-owned reader is closed here
     *
     * // Read a prefix, then close the caller-owned reader
     * try (BufferedReader bufferedReader = new BufferedReader(new FileReader("file.txt"))) {
     *     CharStream.of(bufferedReader, false).limit(100).count();
     * }
     *
     * // Read from InputStreamReader with automatic cleanup
     * try (CharStream chars = CharStream.of(
     *         new InputStreamReader(new FileInputStream("input.txt")), true)) {
     *     char[] data = chars.limit(1000).toArray();
     * }  // closes the InputStreamReader automatically
     *
     * // Null reader produces empty stream
     * try (CharStream chars = CharStream.of(null, true)) {
     *     chars.findAny();  // returns OptionalChar.empty()
     * }
     * }</pre>
     *
     * <p>Reading is deferred until the returned stream is consumed. Reads are buffered, so a short-circuiting operation can advance the reader beyond the characters it emits; closing the stream discards unread buffered characters. Consumption throws {@link UncheckedIOException} if reading from {@code reader} fails.
     * A {@code read} call that returns {@code 0} (which only a non-conforming or non-blocking {@code Reader} does) is treated as the
     * end of the input, like {@code -1}.</p>
     *
     * @param reader the {@code Reader} to read from; may be null
     * @param closeReaderWhenStreamIsClosed if {@code true}, the reader will be automatically closed
     *        when the stream is closed; if {@code false}, the caller must close the reader manually
     * @return a new sequential {@code CharStream} containing the characters from the reader,
     *         or an empty stream if the reader is null
     * @see #of(Reader)
     * @see #of(File)
     * @see java.io.Reader
     */
    public static CharStream of(final Reader reader, final boolean closeReaderWhenStreamIsClosed) {
        if (reader == null) {
            return empty();
        }

        final CharIteratorEx iter = new CharIteratorEx() {
            private char[] buf = null;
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
                        buf = new char[8192];
                    }

                    try {
                        count = reader.read(buf);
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
            public char nextChar() throws UncheckedIOException, NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return buf[idx++];
            }

            /*
             * advance(), count() and toList() (which the inherited toArray() uses) consume the buffer a chunk at a time
             * instead of element by element. They go through hasNext(), so they issue exactly the same read(buf) calls, in
             * the same order, as iteration does. Short chunks, and any chunk that would push the list past the maximum array
             * size, are still added element by element (the size limit keeps the same OutOfMemoryError).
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
            public CharList toList() throws UncheckedIOException {
                final CharList result = new CharList();

                while (hasNext()) {
                    final int len = count - idx;

                    if (len < 16 || len > Integer.MAX_VALUE - 8 - result.size()) {
                        for (int i = idx; i < count; i++) {
                            result.add(buf[i]);
                        }
                    } else if (idx == 0) {
                        if (count == buf.length) {
                            result.addAll(buf);
                        } else {
                            result.addAll(CharList.of(buf, count));
                        }
                    } else {
                        result.addAll(N.copyOfRange(buf, idx, count));
                    }

                    idx = count;
                }

                return result;
            }
        };

        if (closeReaderWhenStreamIsClosed) {
            //noinspection resource
            return of(iter).onClose(Fn.close(reader));
        } else {
            return of(iter);
        }
    }

    private static final Function<char[][], CharStream> flattMapper = CharStream::flatten;

    /**
     * Returns a sequential {@code CharStream} containing all characters from a two-dimensional char array,
     * flattened in row-major order (left to right, top to bottom).
     *
     * <p>This factory method flattens a 2D char array into a single stream by concatenating rows
     * sequentially. Each row is processed completely before moving to the next row. Null or empty
     * rows are skipped automatically.
     *
     * <p>If the input array is {@code null} or empty, an empty stream is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Flatten a 2D char array
     * char[][] matrix = {
     *     {'a', 'b', 'c'},
     *     {'d', 'e', 'f'},
     *     {'g', 'h', 'i'}
     * };
     * CharStream.flatten(matrix)
     *     .forEach(System.out::print);  // prints abcdefghi
     *
     * // Handle arrays with different row lengths
     * char[][] jagged = {
     *     {'a', 'b'},
     *     {'c', 'd', 'e'},
     *     {'f'}
     * };
     * CharStream.flatten(jagged)
     *     .toArray();  // returns ['a', 'b', 'c', 'd', 'e', 'f']
     *
     * // Skip null rows
     * char[][] withNull = {
     *     {'a', 'b'},
     *     null,
     *     {'c', 'd'}
     * };
     * CharStream.flatten(withNull)
     *     .toArray();  // returns ['a', 'b', 'c', 'd']
     *
     * // Process and collect
     * char[][] data = {{'h', 'e'}, {'l', 'l'}, {'o'}};
     * String result = CharStream.flatten(data)
     *     .mapToObj(String::valueOf)
     *     .collect(Collectors.joining());  // "hello"
     *
     * // Empty array produces empty stream
     * CharStream.flatten(new char[0][])
     *     .count();  // returns 0
     * }</pre>
     *
     * @param a the two-dimensional char array to flatten; may be {@code null} or empty
     * @return a sequential {@code CharStream} containing all characters from the array in row-major order,
     *         or an empty stream if the array is {@code null} or empty
     * @see #flatten(char[][], boolean)
     * @see #flatten(char[][], char, boolean)
     * @see #flatten(char[][][])
     */
    public static CharStream flatten(final char[][] a) {
        if (N.isEmpty(a)) {
            return empty();
        }

        return concat(a);
    }

    /**
     * Returns a sequential {@code CharStream} containing all characters from a two-dimensional char array,
     * flattened either horizontally (row by row) or vertically (column by column).
     *
     * <p>This factory method flattens a 2D char array into a single stream, with the order determined
     * by the {@code vertically} parameter:
     * <ul>
     *   <li>If {@code vertically} is {@code false}: elements are read row by row, left to right,
     *       top to bottom (row-major order)</li>
     *   <li>If {@code vertically} is {@code true}: elements are read column by column, top to bottom,
     *       left to right (column-major order)</li>
     * </ul>
     *
     * <p>If the input array is {@code null} or empty, an empty stream is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[][] matrix = {
     *     {'a', 'b', 'c'},
     *     {'d', 'e', 'f'},
     *     {'g', 'h', 'i'}
     * };
     *
     * // Flatten horizontally (row by row)
     * CharStream.flatten(matrix, false)
     *     .forEach(System.out::print);  // prints abcdefghi
     *
     * // Flatten vertically (column by column)
     * CharStream.flatten(matrix, true)
     *     .forEach(System.out::print);  // prints adgbehcfi
     *
     * // Handle jagged arrays vertically (skips null/missing positions)
     * char[][] jagged = {
     *     {'a', 'b', 'c'},
     *     {'d', 'e'},
     *     {'f'}
     * };
     * CharStream.flatten(jagged, true)
     *     .toArray();  // returns ['a', 'd', 'f', 'b', 'e', 'c']
     *
     * // Single row - both directions produce same result
     * char[][] singleRow = {{'a', 'b', 'c'}};
     * CharStream.flatten(singleRow, true)
     *     .toArray();  // returns ['a', 'b', 'c']
     *
     * // Process vertically and collect
     * char[][] grid = {{'1', '2'}, {'3', '4'}};
     * String result = CharStream.flatten(grid, true)
     *     .mapToObj(String::valueOf)
     *     .collect(Collectors.joining(","));  // "1,3,2,4"
     * }</pre>
     *
     * @param a the two-dimensional char array to flatten; may be {@code null} or empty; {@code null} rows are skipped
     * @param vertically if {@code true}, flatten column by column (column-major order);
     *                   if {@code false}, flatten row by row (row-major order)
     * @return a sequential {@code CharStream} containing all characters from the array in the specified order,
     *         or an empty stream if the array is {@code null} or empty
     * @see #flatten(char[][])
     * @see #flatten(char[][], char, boolean)
     */
    public static CharStream flatten(final char[][] a, final boolean vertically) {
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

        for (final char[] e : a) {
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

        final CharIterator iter = new CharIteratorEx() {
            private int rowNum = 0;
            private int colNum = 0;
            private long cnt = 0;

            @Override
            public boolean hasNext() {
                return cnt < count;
            }

            @Override
            public char nextChar() throws NoSuchElementException {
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

            // The remaining size is known: fill an exactly sized list with the same nextChar() calls instead of growing
            // one element by element. The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public CharList toList() {
                final long remaining = count - cnt;

                if (remaining <= 0) {
                    return new CharList();
                }

                if (remaining > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + remaining);
                }

                final char[] result = new char[(int) remaining];

                for (int i = 0; i < result.length; i++) {
                    result[i] = nextChar();
                }

                return CharList.of(result);
            }
        };

        return of(iter);
    }

    /**
     * Column-major iterator over a jagged {@code char[][]} (rows of different lengths, or {@code null} rows) holding
     * {@code count > 0} elements in total. It keeps the indices (in row order) of the rows that have an element in the
     * current column. A row that is too short for one column is too short for every later one, so it is dropped once
     * instead of being rescanned for every column: O(count + rows) in total instead of O(rows * longest row).
     */
    private static CharIterator flattenJaggedVertically(final char[][] a, final long count, final int nonEmptyRows) {
        return new CharIteratorEx() {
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
            public char nextChar() throws NoSuchElementException {
                if (cnt >= count) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                cnt++;

                if (activeIndex == activeCount) {
                    nextColumn();
                }

                final char ret = a[activeRows[activeIndex++]][colNum];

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

            // The remaining size is known: fill an exactly sized list with the same nextChar() calls instead of growing
            // one element by element. The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public CharList toList() {
                final long remaining = count - cnt;

                if (remaining <= 0) {
                    return new CharList();
                }

                if (remaining > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + remaining);
                }

                final char[] result = new char[(int) remaining];

                for (int i = 0; i < result.length; i++) {
                    result[i] = nextChar();
                }

                return CharList.of(result);
            }
        };
    }

    /**
     * Returns a sequential {@code CharStream} containing all characters from a two-dimensional char array,
     * flattened either horizontally or vertically with alignment padding for jagged arrays.
     *
     * <p>This factory method flattens a 2D char array (which may have rows of different lengths) into
     * a single stream, filling missing positions with a padding character to ensure rectangular alignment.
     * The flattening order is determined by the {@code vertically} parameter:
     * <ul>
     *   <li>If {@code vertically} is {@code false}: flatten row by row, padding short rows to match
     *       the longest row length</li>
     *   <li>If {@code vertically} is {@code true}: flatten column by column, emitting one value per row
     *       and using padding where that row has no element at the current column</li>
     * </ul>
     *
     * <p>In either order, the resulting stream has {@code rows * maxRowLength} elements, where missing
     * positions are filled with {@code valueForAlignment}. A null row contributes only padding.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Flatten jagged array horizontally with padding
     * char[][] jagged = {
     *     {'a', 'b', 'c'},
     *     {'d', 'e'},
     *     {'f'}
     * };
     * CharStream.flatten(jagged, '-', false)
     *     .forEach(System.out::print);  // prints abcde-f--
     *
     * // Flatten vertically with padding
     * CharStream.flatten(jagged, '*', true)
     *     .forEach(System.out::print);  // prints adfbe*c**
     *
     * // Create aligned grid
     * char[][] data = {
     *     {'1', '2'},
     *     {'3'},
     *     {'4', '5', '6'}
     * };
     * char[] aligned = CharStream.flatten(data, '0', false)
     *     .toArray();  // returns ['1', '2', '0', '3', '0', '0', '4', '5', '6']
     *
     * // Pad with space for formatting
     * char[][] table = {
     *     {'A', 'B'},
     *     {'C'}
     * };
     * String formatted = CharStream.flatten(table, ' ', false)
     *     .mapToObj(String::valueOf)
     *     .collect(Collectors.joining());  // "ABC "
     *
     * // Process padded matrix vertically
     * char[][] matrix = {
     *     {'x', 'y'},
     *     {'z'}
     * };
     * CharStream.flatten(matrix, '_', true)
     *     .forEach(System.out::print);  // prints xzy_
     * }</pre>
     *
     * @param a the two-dimensional char array to flatten; may be {@code null} or empty
     * @param valueForAlignment the char value to use for padding when rows/columns have different lengths
     * @param vertically if {@code true}, flatten column by column with vertical padding;
     *                   if {@code false}, flatten row by row with horizontal padding
     * @return a sequential {@code CharStream} containing all characters from the array with padding,
     *         or an empty stream if the array is {@code null} or empty
     * @see #flatten(char[][])
     * @see #flatten(char[][], boolean)
     */
    public static CharStream flatten(final char[][] a, final char valueForAlignment, final boolean vertically) {
        if (N.isEmpty(a)) {
            return empty();
        } else if (a.length == 1) {
            // Sized from the rows at this call, like the vertical walk: a single row is taken here, as is.
            return of(a[0]);
        }

        long n = 0;
        int maxLen = 0;

        for (final char[] e : a) {
            n += N.len(e);
            maxLen = N.max(maxLen, N.len(e));
        }

        if (n == 0) {
            return empty();
        }

        final int rows = N.len(a);
        final int cols = maxLen;
        final long count = (long) rows * cols;
        CharIterator iter = null;

        if (vertically) {
            iter = new CharIteratorEx() {
                private int rowNum = 0;
                private int colNum = 0;
                private long cnt = 0;

                @Override
                public boolean hasNext() {
                    return cnt < count;
                }

                @Override
                public char nextChar() throws NoSuchElementException {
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

                // The remaining size is known: fill an exactly sized list with the same nextChar() calls instead of
                // growing one element by element. The inherited toArray() uses this, and its trimToSize() then copies nothing.
                @Override
                public CharList toList() {
                    final long remaining = count - cnt;

                    if (remaining <= 0) {
                        return new CharList();
                    }

                    if (remaining > Integer.MAX_VALUE - 8) {
                        throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + remaining);
                    }

                    final char[] result = new char[(int) remaining];

                    for (int i = 0; i < result.length; i++) {
                        result[i] = nextChar();
                    }

                    return CharList.of(result);
                }
            };

        } else {
            iter = new CharIteratorEx() {
                private int rowNum = 0;
                private int colNum = 0;
                private long cnt = 0;

                @Override
                public boolean hasNext() {
                    return cnt < count;
                }

                @Override
                public char nextChar() throws NoSuchElementException {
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
                public CharList toList() {
                    final long remaining = count - cnt;

                    if (remaining <= 0) {
                        return new CharList();
                    }

                    if (remaining > Integer.MAX_VALUE - 8) {
                        throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + remaining);
                    }

                    final char[] result = new char[(int) remaining];
                    final boolean fillPadding = valueForAlignment != 0;

                    if (colNum >= cols) {
                        colNum = 0;
                        rowNum++;
                    }

                    int pos = 0;
                    int r = rowNum;
                    int startCol = colNum;

                    while (r < rows) {
                        final char[] row = a[r++];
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

                    return CharList.of(result);
                }
            };
        }

        return of(iter);
    }

    /**
     * Returns a sequential {@code CharStream} containing all characters from a three-dimensional char array,
     * flattened in natural order (depth-first, then row-major order).
     *
     * <p>This factory method flattens a 3D char array into a single stream by processing dimensions
     * in order: first by the outermost dimension (depth), then by the middle dimension (rows), and
     * finally by the innermost dimension (columns). Null or empty sub-arrays are skipped automatically.
     *
     * <p>If the input array is {@code null} or empty, an empty stream is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Flatten a 3D char array
     * char[][][] cube = {
     *     {{'a', 'b'}, {'c', 'd'}},
     *     {{'e', 'f'}, {'g', 'h'}}
     * };
     * CharStream.flatten(cube)
     *     .forEach(System.out::print);  // prints abcdefgh
     *
     * // Handle irregular 3D arrays
     * char[][][] irregular = {
     *     {{'1', '2'}, {'3'}},
     *     {{'4'}},
     *     {{'5', '6'}, {'7', '8', '9'}}
     * };
     * CharStream.flatten(irregular)
     *     .toArray();  // returns ['1', '2', '3', '4', '5', '6', '7', '8', '9']
     *
     * // Skip null sub-arrays
     * char[][][] withNull = {
     *     {{'a', 'b'}, null},
     *     null,
     *     {{'c', 'd'}}
     * };
     * CharStream.flatten(withNull)
     *     .toArray();  // returns ['a', 'b', 'c', 'd']
     *
     * // Process and collect
     * char[][][] data = {
     *     {{'h', 'e'}, {'l', 'l'}},
     *     {{'o'}}
     * };
     * String result = CharStream.flatten(data)
     *     .mapToObj(String::valueOf)
     *     .collect(Collectors.joining());  // "hello"
     *
     * // Count total characters
     * char[][][] matrix = {
     *     {{'a', 'b', 'c'}, {'d', 'e', 'f'}},
     *     {{'g', 'h', 'i'}, {'j', 'k', 'l'}}
     * };
     * long count = CharStream.flatten(matrix).count();  // returns 12
     * }</pre>
     *
     * @param a the three-dimensional char array to flatten; may be {@code null} or empty
     * @return a sequential {@code CharStream} containing all characters from the array in natural order,
     *         or an empty stream if the array is {@code null} or empty
     * @see #flatten(char[][])
     * @see #flatten(char[][], boolean)
     */
    public static CharStream flatten(final char[][][] a) {
        return N.isEmpty(a) ? empty() : Stream.of(a).flatMapToChar(flattMapper);
    }

    /**
     * Returns a sequential ordered {@code CharStream} from {@code startInclusive} (inclusive) to
     * {@code endExclusive} (exclusive) by an incremental step of {@code 1}.
     *
     * <p>This factory method generates a sequential stream of characters starting from {@code startInclusive}
     * and incrementing by 1 until reaching (but not including) {@code endExclusive}. If {@code startInclusive}
     * is greater than or equal to {@code endExclusive}, an empty stream is returned.
     *
     * <p>The returned stream is ordered and sequential, making it suitable for generating character sequences,
     * iterating over character ranges, or processing alphabetic ranges.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate lowercase letters a-y (the end character is exclusive)
     * CharStream.range('a', 'z')
     *     .forEach(System.out::print);  // prints abcdefghijklmnopqrstuvwxy
     *
     * // Generate first 5 digits
     * CharStream.range('0', '5')
     *     .forEach(System.out::print);  // prints 01234
     *
     * // Create character array range
     * char[] chars = CharStream.range('A', 'F')
     *     .toArray();  // returns ['A', 'B', 'C', 'D', 'E']
     *
     * // Count characters in range
     * long count = CharStream.range('a', (char) ('z' + 1))
     *     .count();  // returns 26
     *
     * // Empty stream when start >= end
     * CharStream.range('z', 'a')
     *     .count();  // returns 0
     *
     * // Generate and transform
     * String uppercase = CharStream.range('a', 'f')
     *     .map(Character::toUpperCase)
     *     .mapToObj(String::valueOf)
     *     .collect(Collectors.joining());  // "ABCDE"
     *
     * // Use with ASCII values
     * CharStream.range((char) 65, (char) 70)
     *     .forEach(System.out::print);  // prints ABCDE
     * }</pre>
     *
     * <p>The returned stream is known to be sorted, so {@code sorted()} returns it as is and {@code distinct()},
     * {@code min()}, {@code max()} and {@code kthLargest(k)} use their streaming sorted paths (as for
     * {@link IntStream#range(int, int)}).
     *
     * @param startInclusive the starting character (inclusive)
     * @param endExclusive the ending character (exclusive)
     * @return a sequential ordered {@code CharStream} from {@code startInclusive} to {@code endExclusive},
     *         incrementing by 1, or an empty stream if {@code startInclusive >= endExclusive}
     * @see #range(char, char, int)
     * @see #rangeClosed(char, char)
     * @see IntStream#range(int, int)
     */
    public static CharStream range(final char startInclusive, final char endExclusive) {
        if (startInclusive >= endExclusive) {
            return empty();
        }

        // Flagged sorted (strictly ascending, distinct), like IntStream.range: sorted()/distinct()/min()/max()/kthLargest()
        // take their sorted fast paths.
        return new IteratorCharStream(new CharIteratorEx() {
            private char next = startInclusive;
            private int cnt = endExclusive - startInclusive;

            @Override
            public boolean hasNext() {
                return cnt > 0;
            }

            @Override
            public char nextChar() throws NoSuchElementException {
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
                next += (char) n;
            }

            @Override
            public long count() {
                final long ret = cnt;
                cnt = 0;
                return ret;
            }

            @Override
            public char[] toArray() {
                final char[] result = new char[cnt];

                for (int i = 0; i < cnt; i++) {
                    result[i] = next++;
                }

                cnt = 0;

                return result;
            }

            // toCharList() uses toList(): reuse the exact-size toArray() instead of growing a list one element at a time.
            // It leaves the iterator in the same state as element-wise iteration (cnt == 0, next past the last element).
            @Override
            public CharList toList() {
                return CharList.of(toArray());
            }
        }, true, null);
    }

    /**
     * Creates a CharStream of characters from startInclusive (inclusive) to endExclusive (exclusive) by the specified incremental step.
     * An empty stream is returned if {@code startInclusive} equals {@code endExclusive}, or if the direction of {@code by}
     * does not match the direction of the range (e.g., a positive step with {@code startInclusive} greater than {@code endExclusive}).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharStream.range('a', 'f', 2).toArray();   // returns ['a', 'c', 'e']
     * CharStream.range('z', 'u', -2).toArray();  // returns ['z', 'x', 'v']
     * CharStream.range('a', 'f', -1).toArray();  // returns [] (step direction does not match the range)
     * }</pre>
     *
     * <p>An ascending range ({@code by > 0}) is known to be sorted, so {@code sorted()} returns it as is;
     * see {@link #range(char, char)}.
     *
     * @param startInclusive the starting character (inclusive)
     * @param endExclusive the ending character (exclusive)
     * @param by the incremental step; must not be zero; can be negative for descending sequences
     * @return a CharStream of characters from startInclusive to endExclusive with the specified step,
     *         or an empty stream if the range is empty or the direction of {@code by} is inconsistent with it
     * @throws IllegalArgumentException if {@code by} is zero.
     */
    public static CharStream range(final char startInclusive, final char endExclusive, final int by) throws IllegalArgumentException {
        if (by == 0) {
            throw new IllegalArgumentException("'by' cannot be zero");
        }

        if (endExclusive == startInclusive || endExclusive > startInclusive != by > 0) {
            return empty();
        }

        // An ascending range (by > 0) is flagged sorted so the sorted fast paths apply; a descending one is not.
        // |by| is taken in long only for clarity: the int form already gave the same counts (|end - start| <= 65535).
        return new IteratorCharStream(new CharIteratorEx() {
            private char next = startInclusive;
            private int cnt = (int) ((Math.abs(endExclusive - startInclusive) - 1) / Math.abs((long) by)) + 1;

            @Override
            public boolean hasNext() {
                return cnt > 0;
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                if (cnt <= 0) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                cnt--;
                final char result = next;
                next += (char) by;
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
                next += (char) (n * by);
            }

            @Override
            public long count() {
                final long ret = cnt;
                cnt = 0;
                return ret;
            }

            @Override
            public char[] toArray() {
                final char[] result = new char[cnt];

                for (int i = 0; i < cnt; i++, next += (char) by) {
                    result[i] = next;
                }

                cnt = 0;

                return result;
            }

            // toCharList() uses toList(): reuse the exact-size toArray() instead of growing a list one element at a time.
            // It leaves the iterator in the same state as element-wise iteration (cnt == 0, next past the last element).
            @Override
            public CharList toList() {
                return CharList.of(toArray());
            }
        }, by > 0, null);
    }

    /**
     * Returns a sequential ordered {@code CharStream} from {@code startInclusive} (inclusive) to
     * {@code endInclusive} (inclusive) by an incremental step of {@code 1}.
     *
     * <p>This factory method generates a sequential stream of characters starting from {@code startInclusive}
     * and incrementing by 1 until reaching and including {@code endInclusive}. If {@code startInclusive}
     * is greater than {@code endInclusive}, an empty stream is returned. If they are equal, a stream
     * with a single element is returned.
     *
     * <p>The returned stream is ordered and sequential. This method is similar to {@link #range(char, char)}
     * but includes the end character, making it more intuitive for ranges where the endpoint should be included.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate lowercase letters a-z (inclusive)
     * CharStream.rangeClosed('a', 'z')
     *     .forEach(System.out::print);  // prints abcdefghijklmnopqrstuvwxyz
     *
     * // Generate digits 0-9 (inclusive)
     * CharStream.rangeClosed('0', '9')
     *     .forEach(System.out::print);  // prints 0123456789
     *
     * // Create character array from A to E
     * char[] chars = CharStream.rangeClosed('A', 'E')
     *     .toArray();  // returns ['A', 'B', 'C', 'D', 'E']
     *
     * // Single character stream when start == end
     * CharStream.rangeClosed('x', 'x')
     *     .count();  // returns 1
     *
     * // Empty stream when start > end
     * CharStream.rangeClosed('z', 'a')
     *     .count();  // returns 0
     *
     * // Generate vowels
     * String vowels = CharStream.rangeClosed('a', 'e')
     *     .filter(c -> "aeiou".indexOf(c) >= 0)
     *     .mapToObj(String::valueOf)
     *     .collect(Collectors.joining());  // "ae"
     *
     * // Count letters in range
     * long count = CharStream.rangeClosed('A', 'Z')
     *     .count();  // returns 26
     * }</pre>
     *
     * <p>The returned stream is known to be sorted, so {@code sorted()} returns it as is and {@code distinct()},
     * {@code min()}, {@code max()} and {@code kthLargest(k)} use their streaming sorted paths (as for
     * {@link IntStream#range(int, int)}).
     *
     * @param startInclusive the starting character (inclusive)
     * @param endInclusive the ending character (inclusive)
     * @return a sequential ordered {@code CharStream} from {@code startInclusive} to {@code endInclusive},
     *         incrementing by 1, or an empty stream if {@code startInclusive > endInclusive}
     * @see #rangeClosed(char, char, int)
     * @see #range(char, char)
     * @see IntStream#rangeClosed(int, int)
     */
    public static CharStream rangeClosed(final char startInclusive, final char endInclusive) {
        if (startInclusive > endInclusive) {
            return empty();
        } else if (startInclusive == endInclusive) {
            return new ArrayCharStream(new char[] { startInclusive }, true, null); // one element: trivially sorted
        }

        // Flagged sorted (strictly ascending, distinct), like IntStream.range: sorted()/distinct()/min()/max()/kthLargest()
        // take their sorted fast paths.
        return new IteratorCharStream(new CharIteratorEx() {
            private char next = startInclusive;
            private int cnt = endInclusive - startInclusive + 1;

            @Override
            public boolean hasNext() {
                return cnt > 0;
            }

            @Override
            public char nextChar() throws NoSuchElementException {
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
                next += (char) n;
            }

            @Override
            public long count() {
                final long ret = cnt;
                cnt = 0;
                return ret;
            }

            @Override
            public char[] toArray() {
                final char[] result = new char[cnt];

                for (int i = 0; i < cnt; i++) {
                    result[i] = next++;
                }

                cnt = 0;

                return result;
            }

            // toCharList() uses toList(): reuse the exact-size toArray() instead of growing a list one element at a time.
            // It leaves the iterator in the same state as element-wise iteration (cnt == 0, next past the last element).
            @Override
            public CharList toList() {
                return CharList.of(toArray());
            }
        }, true, null);
    }

    /**
     * Returns a sequential ordered {@code CharStream} from {@code startInclusive} (inclusive) to
     * {@code endInclusive} (inclusive) by the specified incremental step.
     *
     * <p>This factory method generates a sequential stream of characters starting from {@code startInclusive}
     * and incrementing by {@code by} until reaching or passing {@code endInclusive}. The last element will
     * be the largest value that does not exceed {@code endInclusive} when incrementing (or the smallest value
     * when decrementing with a negative step).
     *
     * <p>The {@code by} parameter can be positive (ascending) or negative (descending), but must not be zero.
     * If the direction of {@code by} is inconsistent with the relationship between {@code startInclusive} and
     * {@code endInclusive}, an empty stream is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate every other letter a, c, e, ...
     * CharStream.rangeClosed('a', 'j', 2)
     *     .forEach(System.out::print);  // prints acegi
     *
     * // Descending range with negative step
     * CharStream.rangeClosed('z', 'u', -2)
     *     .forEach(System.out::print);  // prints zxv
     *
     * // Generate every third digit
     * CharStream.rangeClosed('0', '9', 3)
     *     .toArray();  // returns ['0', '3', '6', '9']
     *
     * // Single element when start == end
     * CharStream.rangeClosed('x', 'x', 5)
     *     .count();  // returns 1
     *
     * // Empty stream with inconsistent direction
     * CharStream.rangeClosed('a', 'z', -1)
     *     .count();  // returns 0 (start < end but step is negative)
     *
     * // Reverse alphabet by 3s
     * CharStream.rangeClosed('z', 'a', -3)
     *     .mapToObj(String::valueOf)
     *     .collect(Collectors.joining());  // "zwtqnkheb" (z, w, t, q, n, k, h, e, b)
     *
     * // Step larger than range
     * CharStream.rangeClosed('a', 'c', 10)
     *     .toArray();  // returns ['a'] (only start is within range)
     * }</pre>
     *
     * <p>An ascending range ({@code by > 0}) is known to be sorted, so {@code sorted()} returns it as is;
     * see {@link #range(char, char)}.
     *
     * @param startInclusive the starting character (inclusive)
     * @param endInclusive the ending character (inclusive)
     * @param by the incremental step; must not be zero; can be negative for descending sequences
     * @return a sequential ordered {@code CharStream} from {@code startInclusive} to {@code endInclusive}
     *         with the specified step, or an empty stream if the direction is inconsistent
     * @throws IllegalArgumentException if {@code by} is zero.
     * @see #rangeClosed(char, char)
     * @see #range(char, char, int)
     */
    public static CharStream rangeClosed(final char startInclusive, final char endInclusive, final int by) throws IllegalArgumentException {
        if (by == 0) {
            throw new IllegalArgumentException("'by' cannot be zero");
        }

        if (endInclusive == startInclusive) {
            return new ArrayCharStream(new char[] { startInclusive }, true, null); // one element: trivially sorted
        } else if (endInclusive > startInclusive != by > 0) {
            return empty();
        }

        // An ascending range (by > 0) is flagged sorted so the sorted fast paths apply; a descending one is not.
        return new IteratorCharStream(new CharIteratorEx() {
            private char next = startInclusive;
            private int cnt = (int) (Math.abs(endInclusive - startInclusive) / Math.abs((long) by)) + 1;

            @Override
            public boolean hasNext() {
                return cnt > 0;
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                if (cnt <= 0) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                cnt--;
                final char result = next;
                next += (char) by;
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
                next += (char) (n * by);
            }

            @Override
            public long count() {
                final long ret = cnt;
                cnt = 0;
                return ret;
            }

            @Override
            public char[] toArray() {
                final char[] result = new char[cnt];

                for (int i = 0; i < cnt; i++, next += (char) by) {
                    result[i] = next;
                }

                cnt = 0;

                return result;
            }

            // toCharList() uses toList(): reuse the exact-size toArray() instead of growing a list one element at a time.
            // It leaves the iterator in the same state as element-wise iteration (cnt == 0, next past the last element).
            @Override
            public CharList toList() {
                return CharList.of(toArray());
            }
        }, by > 0, null);
    }

    /**
     * Creates a CharStream that repeats the specified element for the given number of times.
     *
     * <p>{@code n} may exceed {@code Integer.MAX_VALUE}: traversal, {@code skip}, {@code limit} and {@code count()} handle
     * that exactly, but {@code toArray()} and {@code toCharList()} throw {@link IllegalStateException} up front, without
     * allocating, when more than {@code Integer.MAX_VALUE - 8} (the maximum array size) elements remain.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Repeat a character 5 times
     * CharStream.repeat('a', 5)
     *     .forEach(System.out::print);   // prints aaaaa
     *
     * // Create a string of repeated characters
     * String stars = CharStream.repeat('*', 10)
     *     .mapToObj(String::valueOf)
     *     .collect(Collectors.joining());
     * // Result: "**********"
     *
     * // Empty stream for n=0
     * CharStream.repeat('x', 0)
     *     .count();   // 0
     * }</pre>
     *
     * @param element the character to repeat
     * @param n the number of times to repeat the element
     * @return a CharStream containing n copies of the specified element
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    public static CharStream repeat(final char element, final long n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return empty();
        } else if (n < 10) {
            return new ArrayCharStream(Array.repeat(element, (int) n), true, null);
        }

        return new IteratorCharStream(new CharIteratorEx() {
            private long cnt = n;

            @Override
            public boolean hasNext() {
                return cnt > 0;
            }

            @Override
            public char nextChar() throws NoSuchElementException {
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
            public char[] toArray() throws IllegalStateException {
                if (cnt == 0) {
                    return N.EMPTY_CHAR_ARRAY;
                }

                if (cnt > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + cnt);
                }

                final char[] result = new char[(int) cnt];

                if (element != 0) {
                    Arrays.fill(result, element);
                }

                cnt = 0;

                return result;
            }

            @Override
            public CharList toList() throws IllegalStateException {
                if (cnt <= 0) {
                    return new CharList();
                }

                return CharList.of(toArray());
            }
        }, true, null);
    }

    /**
     * Creates an infinite sequential unordered {@code CharStream} of random characters.
     * The characters are randomly and uniformly generated from the entire {@code char} range
     * (Unicode code units {@code 0} ({@code Character.MIN_VALUE}) to {@code 65535} ({@code Character.MAX_VALUE}),
     * inclusive). Note that this includes surrogate code units (U+D800 to U+DFFF), so the
     * generated stream may contain lone surrogates that do not form valid Unicode scalar values.
     * Use {@link #filter(CharPredicate)} to restrict the range if needed.
     *
     * <p><b>Source of randomness:</b> each value is drawn from
     * {@link java.util.concurrent.ThreadLocalRandom#current()} of the thread that pulls it, so the stream is fast
     * and does not contend across threads. The values are <b>not</b> cryptographically secure and cannot be
     * seeded; callers that need unpredictable values should use {@link java.security.SecureRandom} directly, and
     * callers that need a reproducible sequence can pass their own generator to {@link #generate(CharSupplier)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate 10 random characters
     * CharStream.random()
     *     .limit(10)
     *     .forEach(System.out::print);
     *
     * // Generate random printable ASCII letters (filtering the full range)
     * String randomLetters = CharStream.random()
     *     .filter(c -> c >= 'A' && c <= 'Z')
     *     .limit(20)
     *     .mapToObj(String::valueOf)
     *     .collect(Collectors.joining());
     * }</pre>
     *
     * @return an infinite {@code CharStream} of random {@code char} values uniformly distributed
     *         over the range {@code [0, Character.MAX_VALUE]}
     */
    public static CharStream random() {
        final int mod = Character.MAX_VALUE + 1;

        return generate(() -> (char) ThreadLocalRandom.current().nextInt(mod));
    }

    /**
     * Creates an infinite CharStream of random characters within the specified range.
     *
     * <p><b>Source of randomness:</b> each value is drawn from
     * {@link java.util.concurrent.ThreadLocalRandom#current()} of the thread that pulls it, so the stream is fast
     * and does not contend across threads. The values are <b>not</b> cryptographically secure and cannot be
     * seeded; callers that need unpredictable values should use {@link java.security.SecureRandom} directly, and
     * callers that need a reproducible sequence can pass their own generator to {@link #generate(CharSupplier)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate 10 random lowercase letters
     * CharStream.random('a', (char) ('z' + 1))
     *     .limit(10)
     *     .forEach(System.out::print);
     *
     * // Generate random digits
     * String randomDigits = CharStream.random('0', (char) ('9' + 1))
     *     .limit(5)
     *     .mapToObj(String::valueOf)
     *     .collect(Collectors.joining());
     * // Result: e.g., "47293"
     * }</pre>
     *
     * @param startInclusive the lower bound (inclusive) of the random character range
     * @param endExclusive the upper bound (exclusive) of the random character range
     * @return an infinite CharStream of random characters within the specified range
     * @throws IllegalArgumentException if {@code startInclusive} is greater than or equal to {@code endExclusive}.
     */
    public static CharStream random(final char startInclusive, final char endExclusive) throws IllegalArgumentException {
        if (startInclusive >= endExclusive) {
            throw new IllegalArgumentException("'startInclusive' (" + startInclusive + ") must be less than 'endExclusive' (" + endExclusive + ")");
        }

        final int mod = endExclusive - startInclusive;

        return generate(() -> (char) (ThreadLocalRandom.current().nextInt(mod) + startInclusive));
    }

    /**
     * Creates an infinite CharStream of random characters selected from the given candidates.
     *
     * <p><b>Source of randomness:</b> each value is drawn from
     * {@link java.util.concurrent.ThreadLocalRandom#current()} of the thread that pulls it, so the stream is fast
     * and does not contend across threads. The values are <b>not</b> cryptographically secure and cannot be
     * seeded; callers that need unpredictable values should use {@link java.security.SecureRandom} directly, and
     * callers that need a reproducible sequence can pass their own generator to {@link #generate(CharSupplier)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate random vowels
     * CharStream.random(new char[] {'a', 'e', 'i', 'o', 'u'})
     *     .limit(10)
     *     .forEach(System.out::print);
     * // Result: e.g., "aeiouaeiou"
     *
     * // Generate random symbols
     * String randomSymbols = CharStream.random(new char[] {'!', '@', '#', '$', '%'})
     *     .limit(8)
     *     .mapToObj(String::valueOf)
     *     .collect(Collectors.joining());
     * // Result: e.g., "!@#$%!@#"
     * }</pre>
     *
     * @param candidates the array of candidate characters to randomly select from
     * @return an infinite CharStream of random characters from the candidates array,
     *         or an empty stream if the candidates array is {@code null} or empty
     */
    public static CharStream random(final char[] candidates) {
        if (N.isEmpty(candidates)) {
            return empty();
        }

        final int n = candidates.length;

        return generate(() -> candidates[ThreadLocalRandom.current().nextInt(n)]);
    }

    /**
     * Creates a CharStream that iterates using the given hasNext and next suppliers.
     * The stream continues as long as hasNext returns {@code true}.
     * After the {@code hasNext} supplier first returns {@code false}, the stream remains exhausted
     * and that supplier is not invoked again.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Iterate with external state
     * AtomicInteger counter = new AtomicInteger(0);
     * CharStream.iterate(() -> counter.get() < 5,
     *                    () -> (char) ('a' + counter.getAndIncrement()))
     *     .forEach(System.out::print);   // prints abcde
     *
     * // Iterate from another primitive iterator
     * CharIterator source = CharIterator.of('a', 'b', 'c');
     * CharStream.iterate(source::hasNext, source::nextChar)
     *     .forEach(System.out::print);   // prints abc
     * }</pre>
     *
     * @param hasNext a BooleanSupplier that returns {@code true} if the iteration should continue
     * @param next a CharSupplier that provides the next char in the iteration
     * @return a CharStream of elements generated by the iteration
     * @throws IllegalArgumentException if {@code hasNext} or {@code next} is {@code null}.
     * @see Stream#iterate(BooleanSupplier, Supplier)
     */
    public static CharStream iterate(final BooleanSupplier hasNext, final CharSupplier next) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(next, cs.next);

        return new IteratorCharStream(new CharIteratorEx() {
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
            public char nextChar() throws NoSuchElementException {
                if (!hasNextVal && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNextVal = false;
                return next.getAsChar();
            }
        });
    }

    /**
     * Creates a CharStream that starts with an initial value and iterates by applying a function,
     * continuing as long as the hasNext supplier returns {@code true}.
     * After the {@code hasNext} supplier first returns {@code false}, the stream remains exhausted
     * and that supplier is not invoked again.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Iterate with limit on count
     * AtomicInteger count = new AtomicInteger(0);
     * CharStream.iterate('a', () -> count.getAndIncrement() < 5, c -> (char) (c + 1))
     *     .forEach(System.out::print);   // prints abcde
     *
     * // Iterate until a condition
     * CharStream.iterate('A', () -> Math.random() < 0.8, c -> (char) (c + 1))
     *     .limit(10)
     *     .forEach(System.out::print);   // prints varying output
     * }</pre>
     *
     * @param init the initial value
     * @param hasNext a BooleanSupplier that returns {@code true} if the iteration should continue
     * @param f a function to apply to the previous element to generate the next element
     * @return a CharStream of elements generated by the iteration
     * @throws IllegalArgumentException if {@code hasNext} or {@code f} is {@code null}.
     * @see Stream#iterate(Object, BooleanSupplier, UnaryOperator)
     */
    public static CharStream iterate(final char init, final BooleanSupplier hasNext, final CharUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(f, cs.f);

        return new IteratorCharStream(new CharIteratorEx() {
            private char cur = 0;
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
            public char nextChar() throws NoSuchElementException {
                if (!hasNextVal && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNextVal = false;

                if (isFirst) {
                    isFirst = false;
                    cur = init;
                } else {
                    cur = f.applyAsChar(cur);
                }

                return cur;
            }
        });
    }

    /**
     * Creates a CharStream that starts with an initial value and iterates by applying a function,
     * continuing as long as the hasNext predicate returns {@code true} for the current value.
     * After the {@code hasNext} predicate first returns {@code false}, the stream remains exhausted
     * and neither {@code hasNext} nor {@code f} is invoked again.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate lowercase letters a-z
     * CharStream.iterate('a', c -> c <= 'z', c -> (char) (c + 1))
     *     .forEach(System.out::print);   // prints abcdefghijklmnopqrstuvwxyz
     *
     * // Generate characters until a certain value
     * CharStream.iterate('A', c -> c < 'E', c -> (char) (c + 1))
     *     .forEach(System.out::print);   // prints ABCD
     *
     * // Generate sequence with custom step
     * CharStream.iterate('a', c -> c < 'f', c -> (char) (c + 2))
     *     .forEach(System.out::print);   // prints ace
     * }</pre>
     *
     * @param init the initial value
     * @param hasNext predicate to test if the iteration should continue. Tested with init for the first element,
     *                then with the result of applying f to the previous element for subsequent elements.
     * @param f a function to apply to the previous element to generate the next element
     * @return a CharStream of elements generated by the iteration
     * @throws IllegalArgumentException if {@code hasNext} or {@code f} is {@code null}.
     * @see Stream#iterate(Object, Predicate, UnaryOperator)
     */
    public static CharStream iterate(final char init, final CharPredicate hasNext, final CharUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(f, cs.f);

        return new IteratorCharStream(new CharIteratorEx() {
            private char cur = 0;
            private boolean isFirst = true;
            private boolean hasMore = true;
            private boolean hasNextVal = false;
            private char pending;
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
                            pending = f.applyAsChar(cur);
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
            public char nextChar() throws NoSuchElementException {
                if (!hasNextVal && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNextVal = false;
                return cur;
            }
        });
    }

    /**
     * Creates an infinite CharStream that starts with an initial value and generates
     * subsequent values by applying the given function to the previous value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate infinite sequence starting from 'a'
     * CharStream.iterate('a', c -> (char) (c + 1))
     *     .limit(5)
     *     .forEach(System.out::print);   // prints abcde
     *
     * // Generate sequence with custom step
     * CharStream.iterate('A', c -> (char) (c + 2))
     *     .limit(5)
     *     .forEach(System.out::print);   // prints ACEGI
     *
     * // Cycle through characters
     * CharStream.iterate('a', c -> c < 'z' ? (char) (c + 1) : 'a')
     *     .limit(30)
     *     .forEach(System.out::print);
     * }</pre>
     *
     * @param init the initial value
     * @param f a function to apply to the previous element to generate the next element
     * @return an infinite CharStream of elements generated by iterative application of f
     * @throws IllegalArgumentException if {@code f} is {@code null}.
     * @see Stream#iterate(Object, UnaryOperator)
     */
    public static CharStream iterate(final char init, final CharUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(f, cs.f);

        return new IteratorCharStream(new CharIteratorEx() {
            private char cur = 0;
            private boolean isFirst = true;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public char nextChar() {
                if (isFirst) {
                    isFirst = false;
                    cur = init;
                } else {
                    cur = f.applyAsChar(cur);
                }

                return cur;
            }
        });
    }

    /**
     * Creates an infinite CharStream where each element is generated by the provided CharSupplier.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Generate constant characters
     * CharStream.generate(() -> 'x')
     *     .limit(5)
     *     .forEach(System.out::print);   // prints xxxxx
     *
     * // Generate random characters using supplier
     * CharStream.generate(() -> (char) ('a' + new Random().nextInt(26)))
     *     .limit(10)
     *     .forEach(System.out::print);   // prints random lowercase letters
     *
     * // Generate characters from external state
     * AtomicInteger counter = new AtomicInteger(0);
     * CharStream.generate(() -> (char) ('A' + (counter.getAndIncrement() % 26)))
     *     .limit(30)
     *     .forEach(System.out::print);   // prints ABCDEFGHIJKLMNOPQRSTUVWXYZABCD
     * }</pre>
     *
     * @param s the CharSupplier that provides the elements of the stream
     * @return an infinite CharStream generated by the given supplier
     * @throws IllegalArgumentException if {@code s} is {@code null}.
     * @see Stream#generate(Supplier)
     */
    public static CharStream generate(final CharSupplier s) throws IllegalArgumentException {
        N.checkArgNotNull(s, cs.s);

        return new IteratorCharStream(new CharIteratorEx() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public char nextChar() {
                return s.getAsChar();
            }
        });
    }

    /**
     * Concatenates multiple char arrays into a single CharStream.
     * The arrays are processed in the order they appear in the input.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Concatenate multiple char arrays
     * CharStream.concat(new char[] {'a', 'b'}, new char[] {'c', 'd'})
     *     .forEach(System.out::print);   // prints abcd
     *
     * // Concatenate arrays of different lengths
     * CharStream.concat(new char[] {'x'}, new char[] {}, new char[] {'y', 'z'})
     *     .forEach(System.out::print);   // prints xyz
     * }</pre>
     *
     * @param a the arrays of chars to concatenate; a {@code null} array is treated as empty
     * @return a CharStream containing all the chars from the input arrays in order
     * @see Stream#concat(Object[][])
     */
    @SafeVarargs
    public static CharStream concat(final char[]... a) {
        // No of(a[0]) shortcut for a single row (review 2026-11-26): rows are read when they are traversed, as in
        // r148, so a row replaced in the outer array before traversal is the one returned.
        if (N.isEmpty(a)) {
            return empty();
        }

        return of(new CharIteratorEx() {
            private int rowIndex = 0;
            private char[] cur = null;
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
            public char nextChar() throws NoSuchElementException {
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
            public char[] toArray() {
                long total = cur == null ? 0 : cur.length - cursor;

                for (int i = rowIndex; i < a.length; i++) {
                    total += N.len(a[i]);
                }

                if (total == 0) {
                    cur = null;
                    cursor = 0;
                    rowIndex = a.length;
                    return N.EMPTY_CHAR_ARRAY;
                }

                if (total > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + total);
                }

                final char[] result = new char[(int) total];
                int pos = 0;

                if (cur != null && cursor < cur.length) {
                    final int len = cur.length - cursor;
                    System.arraycopy(cur, cursor, result, 0, len);
                    pos = len;
                }

                while (rowIndex < a.length) {
                    final char[] row = a[rowIndex++];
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
            public CharList toList() {
                return CharList.of(toArray());
            }
        });
    }

    /**
     * Concatenates multiple CharIterators into a single CharStream.
     * The iterators are processed in the order they appear in the input.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Concatenate CharIterators
     * CharIterator iter1 = CharIterator.of('a', 'b');
     * CharIterator iter2 = CharIterator.of('c', 'd');
     * CharStream.concat(iter1, iter2)
     *     .forEach(System.out::print);   // prints abcd
     * }</pre>
     *
     * @param a the CharIterators to concatenate; a {@code null} iterator is treated as empty
     * @return a CharStream containing all the chars from the input iterators in order
     * @see Stream#concat(Iterator[])
     */
    @SafeVarargs
    public static CharStream concat(final CharIterator... a) {
        if (N.isEmpty(a)) {
            return empty();
        }

        return concatIterators(Array.asList(a));
    }

    /**
     * Concatenates multiple CharStreams into a single CharStream.
     * The streams are processed in the order they appear in the input.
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
     * // Concatenate multiple CharStreams
     * CharStream.concat(CharStream.of("ab"), CharStream.of("cd"))
     *     .forEach(System.out::print);   // prints abcd
     *
     * // Concatenate with transformations
     * CharStream.concat(
     *     CharStream.of("hello").filter(Character::isLowerCase),
     *     CharStream.of("WORLD").filter(Character::isUpperCase)
     * ).forEach(System.out::print);   // prints helloWORLD
     * }</pre>
     *
     * @param a the CharStreams to concatenate; a {@code null} stream is treated as empty
     * @return a CharStream containing all the chars from the input streams in order
     * @see Stream#concat(Stream[])
     */
    @SafeVarargs
    public static CharStream concat(final CharStream... a) {
        if (N.isEmpty(a)) {
            return empty();
        }

        return concat(Array.asList(a));
    }

    /**
     * Concatenates a list of char arrays into a single CharStream.
     * The arrays are processed in the order they appear in the list.
     *
     * <p>The list is not copied: it is read, while the stream is traversed, through an iterator obtained when this
     * method is called. It must therefore not be structurally modified between this call and the end of the traversal
     * (a change in between may fail the traversal with {@code ConcurrentModificationException}, or be seen by it: an
     * {@code ArrayList} cleared before the traversal gives an empty stream).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Concatenate a list of char arrays
     * List<char[]> arrays = Arrays.asList(
     *     new char[] {'a', 'b'},
     *     new char[] {'c', 'd'},
     *     new char[] {'e', 'f'}
     * );
     * CharStream.concat(arrays)
     *     .forEach(System.out::print);   // prints abcdef
     * }</pre>
     *
     * @param c the list of char arrays to concatenate; a {@code null} array is treated as empty
     * @return a CharStream containing all the chars from the input arrays in order
     * @see #concat(char[]...)
     * @see #concat(Collection)
     */
    @Beta
    public static CharStream concat(final List<char[]> c) {
        if (N.isEmpty(c)) {
            return empty();
        }

        return of(new CharIteratorEx() {
            private final Iterator<char[]> iter = c.iterator();
            private char[] cur;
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
            public char nextChar() throws NoSuchElementException {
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
            public CharList toList() {
                CharList result = null;

                while (true) {
                    final int len = N.len(cur);

                    if (cursor < len) {
                        if (result == null && cursor > 0 && len - cursor >= 16 && len - cursor <= Integer.MAX_VALUE - 8) {
                            result = CharList.of(N.copyOfRange(cur, cursor, len));
                        } else {
                            if (result == null) {
                                result = new CharList();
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

                return result == null ? new CharList() : result;
            }
        });
    }

    /**
     * Concatenates a collection of CharStreams into a single CharStream.
     * The streams are processed in the order they appear in the collection.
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
     * // Concatenate a collection of streams
     * List<CharStream> streams = Arrays.asList(
     *     CharStream.of("ab"),
     *     CharStream.of("cd"),
     *     CharStream.of("ef")
     * );
     * CharStream.concat(streams)
     *     .forEach(System.out::print);   // prints abcdef
     * }</pre>
     *
     * @param streams the collection of CharStreams to concatenate; {@code null} elements are treated as empty streams
     * @return a CharStream containing all the chars from the input streams in order
     * @see Stream#concat(Collection)
     */
    public static CharStream concat(final Collection<? extends CharStream> streams) {
        if (N.isEmpty(streams)) {
            return empty();
        }

        final List<? extends CharStream> sources = new ArrayList<>(streams);

        // deep review 2026-11-30 G41: a named local class instead of an anonymous one, so that count()/toList() below can
        // recognize the iterator of a nested concat (a.append(b).append(c) is concat(concat(a, b), c)).
        final class ConcatIterator extends CharIteratorEx {
            private final ListIterator<? extends CharStream> iterators = sources.listIterator();
            private CharStream cur;
            private CharIterator iter;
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
                        final CharStream toClose = cur;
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
            public char nextChar() throws NoSuchElementException {
                if (closed || (!hasNextVal && !hasNext())) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNextVal = false;
                return iter.nextChar();
            }

            // deep review 2026-11-30 G41 (as IntStream.concat): count() and toList() (which the inherited toArray() uses) take
            // the rest of an array-backed input in one step - an O(1) count or one array copy - instead of one
            // hasNext()/nextChar() pair per element. Only two kinds of input are taken that way, because for them the
            // result is exactly the element-wise one: an array-backed stream, whose iterator runs no callback (so nothing
            // can close this stream in the middle of the step), and a nested concat without further stages, whose own
            // count()/toList() follow this same rule and which is closed, and so stopped, together with this stream.
            // Every other input is still read element by element, with the same hasNext()/nextChar() calls as the
            // inherited implementations: an input whose callback closes this stream still ends it with that element.
            private boolean isBulkInput() {
                return cur instanceof ArrayCharStream || iter instanceof ConcatIterator;
            }

            @Override
            public long count() {
                long result = 0;

                while (hasNext()) {
                    if (isBulkInput()) {
                        hasNextVal = false;
                        result += iter.count();
                    } else {
                        nextChar();
                        result++;
                    }
                }

                return result;
            }

            @Override
            public CharList toList() {
                CharList result = null;

                while (hasNext()) {
                    if (isBulkInput()) {
                        hasNextVal = false;
                        final char[] part = iter.toArray(); // a new array, never the array of the input

                        if (result == null) {
                            result = CharList.of(part);
                        } else {
                            result.addAll(part);
                        }
                    } else {
                        if (result == null) {
                            result = new CharList();
                        }

                        result.add(nextChar());
                    }
                }

                return result == null ? new CharList() : result;
            }

            @Override
            public void closeResource() {
                closed = true;
            }
        }

        final ConcatIterator concatIter = new ConcatIterator();

        return new IteratorCharStream(concatIter).onClose(concatIter::closeResource).onClose(newCloseHandler(sources));
    }

    /**
     * Concatenates a collection of CharIterators into a single CharStream.
     * The iterators are processed in the order they appear in the collection.
     *
     * <p>The collection's membership and encounter order are snapshotted when this method is called, so later
     * changes to the collection are not seen by the returned stream. Snapshotting does not traverse the supplied
     * iterators or modify the supplied collection.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Concatenate multiple CharIterators
     * CharIterator iter1 = CharIterator.of('a', 'b', 'c');
     * CharIterator iter2 = CharIterator.of('d', 'e', 'f');
     * CharIterator iter3 = CharIterator.of('g', 'h', 'i');
     *
     * CharStream.concatIterators(Arrays.asList(iter1, iter2, iter3))
     *     .forEach(System.out::print);   // prints abcdefghi
     *
     * // Concatenate iterators from different sources
     * List<CharIterator> iterators = new ArrayList<>();
     * iterators.add(CharIterator.of("Hello".toCharArray()));
     * iterators.add(CharIterator.of("World".toCharArray()));
     *
     * String result = CharStream.concatIterators(iterators)
     *     .mapToObj(String::valueOf)
     *     .collect(Collectors.joining());   // "HelloWorld"
     * }</pre>
     *
     * @param charIterators the collection of CharIterators to concatenate; a {@code null} iterator is treated as empty
     * @return a CharStream containing all the chars from the input iterators in order
     * @see Stream#concatIterators(Collection)
     */
    @Beta
    public static CharStream concatIterators(final Collection<? extends CharIterator> charIterators) {
        if (N.isEmpty(charIterators)) {
            return empty();
        }

        // Snapshot the collection now: it used to be iterated lazily, so a later change by the caller either
        // leaked into the stream or raised ConcurrentModificationException during traversal.
        final List<CharIterator> sources = new ArrayList<>(charIterators);

        if (sources.isEmpty()) {
            return empty();
        }

        return new IteratorCharStream(new CharIteratorEx() {
            private final ListIterator<CharIterator> iter = sources.listIterator();
            private CharIterator cur;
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
            public char nextChar() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;
                return cur.nextChar();
            }
        });
    }

    /**
     * Zips two char arrays into a single stream until one of them runs out of values.
     * This is a static factory method that combines elements from two char arrays element-by-element
     * using the provided zip function. The stream ends when the shorter array runs out of values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] a = {'a', 'b', 'c'};
     * char[] b = {'x', 'y', 'z'};
     * CharStream.zip(a, b, (x, y) -> (char)(x + y - 'a'))
     *         .toArray();   // returns ['x', 'z', '|']
     * }</pre>
     *
     * @param a the first char array ({@code null} is treated as empty)
     * @param b the second char array ({@code null} is treated as empty)
     * @param zipFunction the function to combine elements from both arrays.
     * @return a stream of combined values, or an empty stream if either input array is {@code null} or empty
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see Stream#zip(Object[], Object[], BiFunction)
     */
    public static CharStream zip(final char[] a, final char[] b, final CharBinaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (N.isEmpty(a) || N.isEmpty(b)) {
            return empty();
        }

        return new IteratorCharStream(new CharIteratorEx() {
            private final int len = N.min(N.len(a), N.len(b));
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int idx = cursor++;
                return zipFunction.applyAsChar(a[idx], b[idx]);
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextChar() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public CharList toList() {
                final int remaining = len - cursor;

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final char[] result = new char[remaining];

                for (int i = 0; i < remaining; i++) {
                    if (!hasNext()) {
                        return CharList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextChar();
                }

                return CharList.of(result);
            }
        });
    }

    /**
     * Zips three char arrays into a single stream until one of them runs out of values.
     * This is a static factory method that combines elements from three char arrays element-by-element
     * using the provided zip function. The stream ends when the shortest array runs out of values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] a = {'a', 'b', 'c'};
     * char[] b = {'x', 'y', 'z'};
     * char[] c = {'1', '2', '3'};
     * CharStream.zip(a, b, c, (x, y, z) -> (char)(x + y - 'a' + z - '1'))
     *         .toArray();   // returns array of combined characters
     * }</pre>
     *
     * @param a the first char array ({@code null} is treated as empty)
     * @param b the second char array ({@code null} is treated as empty)
     * @param c the third char array ({@code null} is treated as empty)
     * @param zipFunction the function to combine elements from all three arrays.
     * @return a stream of combined values, or an empty stream if any input array is {@code null} or empty
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     */
    public static CharStream zip(final char[] a, final char[] b, final char[] c, final CharTernaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (N.isEmpty(a) || N.isEmpty(b) || N.isEmpty(c)) {
            return empty();
        }

        return new IteratorCharStream(new CharIteratorEx() {
            private final int len = N.min(N.len(a), N.len(b), N.len(c));
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int idx = cursor++;
                return zipFunction.applyAsChar(a[idx], b[idx], c[idx]);
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextChar() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public CharList toList() {
                final int remaining = len - cursor;

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final char[] result = new char[remaining];

                for (int i = 0; i < remaining; i++) {
                    if (!hasNext()) {
                        return CharList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextChar();
                }

                return CharList.of(result);
            }
        });
    }

    /**
     * Zips two char iterators into a single stream until one of them runs out of values.
     * This is a static factory method that combines elements from two char iterators element-by-element
     * using the provided zip function. The stream ends when either iterator runs out of values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharIterator iter1 = CharIterator.of('a', 'b', 'c');
     * CharIterator iter2 = CharIterator.of('x', 'y', 'z');
     * CharStream.zip(iter1, iter2, (x, y) -> (char)(x + y - 'a'))
     *         .toArray();   // returns ['x', 'z', '|']
     * }</pre>
     *
     * @param a the first char iterator. Can be {@code null} (treated as empty)
     * @param b the second char iterator. Can be {@code null} (treated as empty)
     * @param zipFunction the function to combine elements from both iterators.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see Stream#zip(Iterator, Iterator, BiFunction)
     */
    public static CharStream zip(final CharIterator a, final CharIterator b, final CharBinaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return new IteratorCharStream(new CharIteratorEx() {
            private final CharIterator iterA = a == null ? CharIterator.empty() : a;
            private final CharIterator iterB = b == null ? CharIterator.empty() : b;
            // Cache the hasNext() result and guard nextChar() with it: without the guard, nextChar() on an exhausted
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
            public char nextChar() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;
                return zipFunction.applyAsChar(iterA.nextChar(), iterB.nextChar());
            }
        });
    }

    /**
     * Zips three char iterators into a single stream until one of them runs out of values.
     * This is a static factory method that combines elements from three char iterators element-by-element
     * using the provided zip function. The stream ends when any iterator runs out of values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharIterator iter1 = CharIterator.of('a', 'b', 'c');
     * CharIterator iter2 = CharIterator.of('x', 'y', 'z');
     * CharIterator iter3 = CharIterator.of('1', '2', '3');
     * CharStream.zip(iter1, iter2, iter3, (x, y, z) -> (char)(x + y - 'a' + z - '1'))
     *         .toArray();   // returns array of combined characters
     * }</pre>
     *
     * @param a the first char iterator. Can be {@code null} (treated as empty)
     * @param b the second char iterator. Can be {@code null} (treated as empty)
     * @param c the third char iterator. Can be {@code null} (treated as empty)
     * @param zipFunction the function to combine elements from all three iterators.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     */
    public static CharStream zip(final CharIterator a, final CharIterator b, final CharIterator c, final CharTernaryOperator zipFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return new IteratorCharStream(new CharIteratorEx() {
            private final CharIterator iterA = a == null ? CharIterator.empty() : a;
            private final CharIterator iterB = b == null ? CharIterator.empty() : b;
            private final CharIterator iterC = c == null ? CharIterator.empty() : c;
            // Cache the hasNext() result and guard nextChar() with it: without the guard, nextChar() on an exhausted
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
            public char nextChar() throws NoSuchElementException {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;
                return zipFunction.applyAsChar(iterA.nextChar(), iterB.nextChar(), iterC.nextChar());
            }
        });
    }

    /**
     * Zips two char streams into a single stream until one of them runs out of values.
     * This is a static factory method that combines elements from two char streams element-by-element
     * using the provided zip function. The stream ends when either stream runs out of values.
     * Input streams are closed when the returned stream is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharStream stream1 = CharStream.of('a', 'b', 'c');
     * CharStream stream2 = CharStream.of('x', 'y', 'z');
     * CharStream.zip(stream1, stream2, (x, y) -> (char)(x + y - 'a'))
     *         .toArray();   // returns ['x', 'z', '|']
     * }</pre>
     *
     * @param a the first char stream ({@code null} is treated as an empty stream)
     * @param b the second char stream ({@code null} is treated as an empty stream)
     * @param zipFunction the function to combine elements from both streams.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @throws IllegalStateException if {@code a} or {@code b} is already closed
     * @see Stream#zip(Stream, Stream, BiFunction)
     */
    public static CharStream zip(final CharStream a, final CharStream b, final CharBinaryOperator zipFunction)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return closingOpenedSources(a, b, () -> iterate(a), () -> iterate(b), (ia, ib) -> zip(ia, ib, zipFunction).onClose(newCloseHandler(a, b)));
    }

    /**
     * Zips three char streams into a single stream until one of them runs out of values.
     * This is a static factory method that combines elements from three char streams element-by-element
     * using the provided zip function. The stream ends when any stream runs out of values.
     * Input streams are closed when the returned stream is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharStream stream1 = CharStream.of('a', 'b', 'c');
     * CharStream stream2 = CharStream.of('x', 'y', 'z');
     * CharStream stream3 = CharStream.of('1', '2', '3');
     * CharStream.zip(stream1, stream2, stream3, (x, y, z) -> (char)(x + y - 'a' + z - '1'))
     *         .toArray();   // returns array of combined characters
     * }</pre>
     *
     * @param a the first char stream ({@code null} is treated as an empty stream)
     * @param b the second char stream ({@code null} is treated as an empty stream)
     * @param c the third char stream ({@code null} is treated as an empty stream)
     * @param zipFunction the function to combine elements from all three streams.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @throws IllegalStateException if {@code a}, {@code b}, or {@code c} is already closed
     *         (the streams that precede the closed one in the argument list are closed as well; the ones after it are left untouched)
     */
    public static CharStream zip(final CharStream a, final CharStream b, final CharStream c, final CharTernaryOperator zipFunction)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return closingOpenedSources(a, b, c, () -> iterate(a), () -> iterate(b), () -> iterate(c),
                (ia, ib, ic) -> zip(ia, ib, ic, zipFunction).onClose(newCloseHandler(Array.asList(a, b, c))));
    }

    /**
     * Zips multiple char streams into a single stream until any of them runs out of values.
     * This is a static factory method that combines elements from multiple char streams element-by-element
     * using the provided zip function. The stream ends when any stream runs out of values.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharStream stream1 = CharStream.of('a', 'b', 'c');
     * CharStream stream2 = CharStream.of('x', 'y', 'z');
     * CharStream.zip(Arrays.asList(stream1, stream2), chars -> (char)(chars[0] + chars[1] - 'a'))
     *         .toArray();   // returns ['x', 'z', '|']
     * }</pre>
     *
     * @param streams the collection of character streams to zip; its contents are snapshotted, and {@code null} streams are treated as empty
     * @param zipFunction the function to combine elements from all streams; it must not return {@code null}
     * @return a stream of combined values. Empty if the collection is {@code null} or empty
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @throws NullPointerException if {@code zipFunction} returns {@code null} (thrown lazily, when that element is reached).
     * @throws IllegalStateException if any stream in {@code streams} is already closed
     *         (the streams that precede it in the collection are closed as well; the ones after it are left untouched)
     * @see Stream#zip(Collection, CharNFunction)
     */
    public static CharStream zip(final Collection<? extends CharStream> streams, final CharNFunction<Character> zipFunction)
            throws IllegalArgumentException, NullPointerException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        //noinspection resource
        return Stream.zip(streams, zipFunction).mapToChar(UNBOX_ZIP_RESULT);
    }

    /**
     * Zips two char arrays into a single stream until all of them run out of values, padding shorter arrays with default values.
     * This is a static factory method that combines elements from two char arrays element-by-element
     * using the provided zip function. The stream ends when the longer array runs out of values.
     * When one array runs out of values, the provided default value is used for that array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] a = {'a', 'b'};
     * char[] b = {'x', 'y', 'z'};
     * CharStream.zip(a, b, '0', '0', (x, y) -> (char)(x + y - 'a'))
     *         .toArray();   // returns ['x', 'z', 'I']
     * }</pre>
     *
     * <p>A pair on which {@code zipFunction} throws is consumed: a retried {@code next()} returns the following pair.
     *
     * @param a the first char array ({@code null} is treated as empty)
     * @param b the second char array ({@code null} is treated as empty)
     * @param valueForNoneA the default value to use when the first array runs out of values
     * @param valueForNoneB the default value to use when the second array runs out of values
     * @param zipFunction the function to combine elements from both arrays.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see Stream#zip(Object[], Object[], Object, Object, BiFunction)
     */
    public static CharStream zip(final char[] a, final char[] b, final char valueForNoneA, final char valueForNoneB, final CharBinaryOperator zipFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (N.isEmpty(a) && N.isEmpty(b)) {
            return empty();
        }

        return new IteratorCharStream(new CharIteratorEx() {
            private final int aLen = N.len(a), bLen = N.len(b), len = N.max(aLen, bLen);
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // deep review 2026-12-04 coordinator (from G21): the cursor moves first, so a pair on which zipFunction
                // throws is dropped, as in every other zip of Stream and Seq (it used to be retried by the next call).
                final int idx = cursor++;

                return zipFunction.applyAsChar(idx < aLen ? a[idx] : valueForNoneA, idx < bLen ? b[idx] : valueForNoneB);
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextChar() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public CharList toList() {
                final int remaining = len - cursor;

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final char[] result = new char[remaining];

                for (int i = 0; i < remaining; i++) {
                    if (!hasNext()) {
                        return CharList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextChar();
                }

                return CharList.of(result);
            }
        });
    }

    /**
     * Zips three char arrays into a single stream until all of them run out of values, padding shorter arrays with default values.
     * This is a static factory method that combines elements from three char arrays element-by-element
     * using the provided zip function. The stream ends when the longest array runs out of values.
     * When an array runs out of values, the provided default value is used for that array.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] a = {'a', 'b'};
     * char[] b = {'x', 'y', 'z'};
     * char[] c = {'1', '2'};
     * CharStream.zip(a, b, c, '0', '0', '0', (x, y, z) -> (char)(x + y - 'a' + z - '1'))
     *         .toArray();   // returns array of combined characters
     * }</pre>
     *
     * <p>A triple on which {@code zipFunction} throws is consumed: a retried {@code next()} returns the following triple.
     *
     * @param a the first char array ({@code null} is treated as empty)
     * @param b the second char array ({@code null} is treated as empty)
     * @param c the third char array ({@code null} is treated as empty)
     * @param valueForNoneA the default value to use when the first array runs out of values
     * @param valueForNoneB the default value to use when the second array runs out of values
     * @param valueForNoneC the default value to use when the third array runs out of values
     * @param zipFunction the function to combine elements from all three arrays.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     */
    public static CharStream zip(final char[] a, final char[] b, final char[] c, final char valueForNoneA, final char valueForNoneB, final char valueForNoneC,
            final CharTernaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (N.isEmpty(a) && N.isEmpty(b) && N.isEmpty(c)) {
            return empty();
        }

        return new IteratorCharStream(new CharIteratorEx() {
            private final int aLen = N.len(a), bLen = N.len(b), cLen = N.len(c), len = N.max(aLen, bLen, cLen);
            private int cursor = 0;

            @Override
            public boolean hasNext() {
                return cursor < len;
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                if (cursor >= len) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                // deep review 2026-12-04 coordinator (from G21): the cursor moves first, so a triple on which zipFunction
                // throws is dropped, as in every other zip of Stream and Seq (it used to be retried by the next call).
                final int idx = cursor++;

                return zipFunction.applyAsChar(idx < aLen ? a[idx] : valueForNoneA, idx < bLen ? b[idx] : valueForNoneB, idx < cLen ? c[idx] : valueForNoneC);
            }

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextChar() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public CharList toList() {
                final int remaining = len - cursor;

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final char[] result = new char[remaining];

                for (int i = 0; i < remaining; i++) {
                    if (!hasNext()) {
                        return CharList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextChar();
                }

                return CharList.of(result);
            }
        });
    }

    /**
     * Zips two char iterators into a single stream until all of them run out of values, padding with default values.
     * This is a static factory method that combines elements from two char iterators element-by-element
     * using the provided zip function. The stream ends when both iterators run out of values.
     * When an iterator runs out of values, the provided default value is used for that iterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharIterator iter1 = CharIterator.of('a', 'b');
     * CharIterator iter2 = CharIterator.of('x', 'y', 'z');
     * CharStream.zip(iter1, iter2, '0', '0', (x, y) -> (char)(x + y - 'a'))
     *         .toArray();   // returns ['x', 'z', 'I']
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current pair are kept: the next call completes that pair from the failed input on,
     * so no element is lost and the later pairs are not shifted.</p>
     *
     * @param a the first char iterator, may be {@code null} (treated as empty)
     * @param b the second char iterator, may be {@code null} (treated as empty)
     * @param valueForNoneA the default value to use when the first iterator runs out of values
     * @param valueForNoneB the default value to use when the second iterator runs out of values
     * @param zipFunction the function to combine elements from both iterators.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see Stream#zip(Iterator, Iterator, Object, Object, BiFunction)
     */
    public static CharStream zip(final CharIterator a, final CharIterator b, final char valueForNoneA, final char valueForNoneB,
            final CharBinaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return new IteratorCharStream(new CharIteratorEx() {
            private CharIterator iterA = a == null ? CharIterator.empty() : a; // not final: see pushBackA
            private final CharIterator iterB = b == null ? CharIterator.empty() : b;

            @Override
            public boolean hasNext() {
                return iterA.hasNext() || iterB.hasNext();
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                // deep review 2026-11-30 (round 8, Z-1): the inputs are asked and read in the r169 order (iterA, then
                // iterB). If iterB fails after iterA was read, that element is pushed back in front of iterA
                // (pushBackA) and the exception is passed on: the next call reads it again, asks iterB again and so
                // completes the interrupted pair, so no element is lost and the later pairs are not shifted (the result
                // after a retry is that of Seq.zip). The normal path is the r169 code: a try/catch costs nothing until
                // something throws, whereas a per-tuple test of an "interrupted" field measured up to +20% per tuple in
                // the N-ary zip. An element whose next() failed counts as not read, and the number of hasNext() calls
                // is unchanged.
                if (iterA.hasNext()) {
                    final char nextA = iterA.nextChar();
                    final char nextB;

                    try {
                        nextB = iterB.hasNext() ? iterB.nextChar() : valueForNoneB;
                    } catch (final Throwable e) { // NOSONAR
                        pushBackA(nextA);
                        throw e;
                    }

                    return zipFunction.applyAsChar(nextA, nextB);
                } else if (iterB.hasNext()) {
                    return zipFunction.applyAsChar(valueForNoneA, iterB.nextChar());
                } else {
                    // All inputs exhausted: this branch used to delegate to the last iterator's nextChar(), so the
                    // outcome depended on that iterator instead of always being NoSuchElementException.
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }
            }

            // Puts the element read from iterA for a pair that a failure of iterB interrupted back in front of iterA:
            // the next call reads it again.
            private void pushBackA(final char element) {
                final CharIterator input = iterA;

                iterA = new CharIterator() {
                    @Override
                    public boolean hasNext() {
                        return true;
                    }

                    @Override
                    public char nextChar() {
                        iterA = input;
                        return element;
                    }
                };
            }
        });
    }

    /**
     * Zips three char iterators into a single stream until all of them run out of values, padding with default values.
     * This is a static factory method that combines elements from three char iterators element-by-element
     * using the provided zip function. The stream ends when all iterators run out of values.
     * When an iterator runs out of values, the provided default value is used for that iterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharIterator iter1 = CharIterator.of('a', 'b');
     * CharIterator iter2 = CharIterator.of('x', 'y', 'z');
     * CharIterator iter3 = CharIterator.of('1', '2');
     * CharStream.zip(iter1, iter2, iter3, '0', '0', '0', (x, y, z) -> (char)(x + y - 'a' + z - '1'))
     *         .toArray();   // returns array of combined characters
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current triple are kept: the next call completes that triple from the failed input
     * on, so no element is lost and the later triples are not shifted.</p>
     *
     * @param a the first char iterator, may be {@code null} (treated as empty)
     * @param b the second char iterator, may be {@code null} (treated as empty)
     * @param c the third char iterator, may be {@code null} (treated as empty)
     * @param valueForNoneA the default value to use when the first iterator runs out of values
     * @param valueForNoneB the default value to use when the second iterator runs out of values
     * @param valueForNoneC the default value to use when the third iterator runs out of values
     * @param zipFunction the function to combine elements from all three iterators.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     */
    public static CharStream zip(final CharIterator a, final CharIterator b, final CharIterator c, final char valueForNoneA, final char valueForNoneB,
            final char valueForNoneC, final CharTernaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return new IteratorCharStream(new CharIteratorEx() {
            private CharIterator iterA = a == null ? CharIterator.empty() : a; // not final: see pushBackA
            private CharIterator iterB = b == null ? CharIterator.empty() : b; // not final: see pushBackB
            private final CharIterator iterC = c == null ? CharIterator.empty() : c;

            @Override
            public boolean hasNext() {
                return iterA.hasNext() || iterB.hasNext() || iterC.hasNext();
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                // deep review 2026-11-30 (round 8, Z-1): the inputs are asked and read in the r169 order (iterA, iterB,
                // iterC). If a later input fails after earlier ones were read, their elements are pushed back in front
                // of their inputs (pushBackA, pushBackB) and the exception is passed on: the next call reads them
                // again, asks the failed input again and so completes the interrupted triple, so no element is lost and
                // the later triples are not shifted (the result after a retry is that of Seq.zip). The normal path is
                // the r169 code: a try/catch costs nothing until something throws, whereas a per-tuple test of an
                // "interrupted" field measured up to +20% per tuple in the N-ary zip. An element whose next() failed
                // counts as not read, and the number of hasNext() calls is unchanged.
                if (iterA.hasNext()) {
                    final char nextA = iterA.nextChar();
                    final char nextB;

                    try {
                        nextB = iterB.hasNext() ? iterB.nextChar() : valueForNoneB;
                    } catch (final Throwable e) { // NOSONAR
                        pushBackA(nextA);
                        throw e;
                    }

                    final char nextC;

                    try {
                        nextC = iterC.hasNext() ? iterC.nextChar() : valueForNoneC;
                    } catch (final Throwable e) { // NOSONAR
                        pushBackA(nextA);
                        pushBackB(nextB);
                        throw e;
                    }

                    return zipFunction.applyAsChar(nextA, nextB, nextC);
                } else if (iterB.hasNext()) {
                    final char nextB = iterB.nextChar();
                    final char nextC;

                    try {
                        nextC = iterC.hasNext() ? iterC.nextChar() : valueForNoneC;
                    } catch (final Throwable e) { // NOSONAR
                        pushBackB(nextB);
                        throw e;
                    }

                    return zipFunction.applyAsChar(valueForNoneA, nextB, nextC);
                } else if (iterC.hasNext()) {
                    return zipFunction.applyAsChar(valueForNoneA, valueForNoneB, iterC.nextChar());
                } else {
                    // All inputs exhausted: this branch used to delegate to the last iterator's nextChar(), so the
                    // outcome depended on that iterator instead of always being NoSuchElementException.
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }
            }

            // Puts the element read from iterA for a triple that a failure of iterB or iterC interrupted back in front of iterA:
            // the next call reads it again.
            private void pushBackA(final char element) {
                final CharIterator input = iterA;

                iterA = new CharIterator() {
                    @Override
                    public boolean hasNext() {
                        return true;
                    }

                    @Override
                    public char nextChar() {
                        iterA = input;
                        return element;
                    }
                };
            }

            // Puts the element read from iterB for a triple that a failure of iterC interrupted back in front of iterB:
            // the next call reads it again.
            private void pushBackB(final char element) {
                final CharIterator input = iterB;

                iterB = new CharIterator() {
                    @Override
                    public boolean hasNext() {
                        return true;
                    }

                    @Override
                    public char nextChar() {
                        iterB = input;
                        return element;
                    }
                };
            }
        });
    }

    /**
     * Zips two char streams into a single stream until all of them run out of values, padding with default values.
     * This is a static factory method that combines elements from two char streams element-by-element
     * using the provided zip function. The stream ends when both streams run out of values.
     * When a stream runs out of values, the provided default value is used for that stream.
     * Input streams are closed when the returned stream is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharStream stream1 = CharStream.of('a', 'b');
     * CharStream stream2 = CharStream.of('x', 'y', 'z');
     * CharStream.zip(stream1, stream2, '0', '0', (x, y) -> (char)(x + y - 'a'))
     *         .toArray();   // returns ['x', 'z', 'I']
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current pair are kept: the next call completes that pair from the failed input on,
     * so no element is lost and the later pairs are not shifted.</p>
     *
     * @param a the first char stream ({@code null} is treated as an empty stream)
     * @param b the second char stream ({@code null} is treated as an empty stream)
     * @param valueForNoneA the default value to use when the first stream runs out of values
     * @param valueForNoneB the default value to use when the second stream runs out of values
     * @param zipFunction the function to combine elements from both streams.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @throws IllegalStateException if {@code a} or {@code b} is already closed
     * @see Stream#zip(Stream, Stream, Object, Object, BiFunction)
     */
    public static CharStream zip(final CharStream a, final CharStream b, final char valueForNoneA, final char valueForNoneB,
            final CharBinaryOperator zipFunction) throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return closingOpenedSources(a, b, () -> iterate(a), () -> iterate(b),
                (ia, ib) -> zip(ia, ib, valueForNoneA, valueForNoneB, zipFunction).onClose(newCloseHandler(a, b)));
    }

    /**
     * Zips three char streams into a single stream until all of them run out of values, padding with default values.
     * This is a static factory method that combines elements from three char streams element-by-element
     * using the provided zip function. The stream ends when all streams run out of values.
     * When a stream runs out of values, the provided default value is used for that stream.
     * Input streams are closed when the returned stream is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharStream stream1 = CharStream.of('a', 'b');
     * CharStream stream2 = CharStream.of('x', 'y', 'z');
     * CharStream stream3 = CharStream.of('1', '2');
     * CharStream.zip(stream1, stream2, stream3, '0', '0', '0', (x, y, z) -> (char)(x + y - 'a' + z - '1'))
     *         .toArray();   // returns array of combined characters
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current triple are kept: the next call completes that triple from the failed input
     * on, so no element is lost and the later triples are not shifted.</p>
     *
     * @param a the first char stream ({@code null} is treated as an empty stream)
     * @param b the second char stream ({@code null} is treated as an empty stream)
     * @param c the third char stream ({@code null} is treated as an empty stream)
     * @param valueForNoneA the default value to use when the first stream runs out of values
     * @param valueForNoneB the default value to use when the second stream runs out of values
     * @param valueForNoneC the default value to use when the third stream runs out of values
     * @param zipFunction the function to combine elements from all three streams.
     * @return a stream of combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @throws IllegalStateException if {@code a}, {@code b}, or {@code c} is already closed
     *         (the streams that precede the closed one in the argument list are closed as well; the ones after it are left untouched)
     */
    public static CharStream zip(final CharStream a, final CharStream b, final CharStream c, final char valueForNoneA, final char valueForNoneB,
            final char valueForNoneC, final CharTernaryOperator zipFunction) throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return closingOpenedSources(a, b, c, () -> iterate(a), () -> iterate(b), () -> iterate(c),
                (ia, ib, ic) -> zip(ia, ib, ic, valueForNoneA, valueForNoneB, valueForNoneC, zipFunction).onClose(newCloseHandler(Array.asList(a, b, c))));
    }

    /**
     * Zips multiple char streams into a single stream until all of them run out of values, padding with default values.
     * This is a static factory method that combines elements from multiple char streams element-by-element
     * using the provided zip function. The stream ends when all streams run out of values.
     * When a stream runs out of values, the corresponding default value is used for that stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharStream stream1 = CharStream.of('a', 'b');
     * CharStream stream2 = CharStream.of('x', 'y', 'z');
     * char[] defaults = {'0', '0'};
     * CharStream.zip(Arrays.asList(stream1, stream2), defaults, chars -> (char)(chars[0] + chars[1] - 'a'))
     *         .toArray();   // returns ['x', 'z', 'I']
     * }</pre>
     *
     * <p>If an input fails (its {@code hasNext()} or {@code next()} throws), the exception is passed on and the
     * elements already read for the current tuple are kept: the next call completes that tuple from the failed input
     * on, so no element is lost and the later tuples are not shifted.</p>
     *
     * @param streams the collection of character streams to zip; its contents are snapshotted, and {@code null} streams are treated as empty
     * @param valuesForNone array of default values to use when the corresponding stream runs out of values, must have the same size as the streams collection.
     *        It is copied when this method is called; later changes to it are not seen
     * @param zipFunction the function to combine elements from all streams; it must not return {@code null}
     * @return a stream of combined values. Empty if the collection is {@code null} or empty
     * @throws IllegalArgumentException if the size of {@code valuesForNone} doesn't match the size of the streams
     *         collection, or if {@code zipFunction} is {@code null}.
     * @throws NullPointerException if {@code zipFunction} returns {@code null} (thrown lazily, when that element is reached).
     * @throws IllegalStateException if any stream in {@code streams} is already closed
     *         (the streams that precede it in the collection are closed as well; the ones after it are left untouched)
     * @see Stream#zip(Collection, char[], CharNFunction)
     */
    public static CharStream zip(final Collection<? extends CharStream> streams, final char[] valuesForNone, final CharNFunction<Character> zipFunction)
            throws IllegalArgumentException, NullPointerException, IllegalStateException {
        //noinspection resource
        return Stream.zip(streams, valuesForNone, zipFunction).mapToChar(UNBOX_ZIP_RESULT);
    }

    /**
     * Merges two char arrays into a single CharStream based on a selector function.
     * The selector determines which element to choose when both arrays have remaining elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge two sorted char arrays in ascending order
     * char[] a = {'a', 'c', 'e'};
     * char[] b = {'b', 'd', 'f'};
     * CharStream.merge(a, b, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .forEach(System.out::print);   // prints abcdef
     *
     * // Merge arrays with custom logic (always take from first array first)
     * CharStream.merge(a, b, (x, y) -> MergeResult.TAKE_FIRST)
     *     .forEach(System.out::print);   // prints acebdf
     * }</pre>
     *
     * @param a the first char array ({@code null} is treated as empty)
     * @param b the second char array ({@code null} is treated as empty)
     * @param nextSelector a function to determine which element should be selected next.
     *                     Returns MergeResult.TAKE_FIRST to select from the first array,
     *                     or MergeResult.TAKE_SECOND to select from the second array.
     * @return a CharStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Object[], Object[], BiFunction)
     */
    public static CharStream merge(final char[] a, final char[] b, final CharBiFunction<MergeResult> nextSelector) throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        if (N.isEmpty(a)) {
            return of(b);
        } else if (N.isEmpty(b)) {
            return of(a);
        }

        return new IteratorCharStream(new CharIteratorEx() {
            private final int lenA = a.length;
            private final int lenB = b.length;
            private int cursorA = 0;
            private int cursorB = 0;

            @Override
            public boolean hasNext() {
                return cursorA < lenA || cursorB < lenB;
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                if (cursorA < lenA) {
                    if (cursorB >= lenB) {
                        return a[cursorA++];
                    }

                    final char aVal = a[cursorA];
                    final char bVal = b[cursorB];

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

            // The remaining size is known: fill an exactly sized list with the same hasNext()/nextChar() calls instead of
            // growing one element by element (a callback that consumes this iterator re-entrantly still ends the walk early).
            // The inherited toArray() uses this, and its trimToSize() then copies nothing.
            @Override
            public CharList toList() {
                final long remaining = (long) (lenA - cursorA) + (lenB - cursorB);

                if (remaining <= 0 || remaining > Integer.MAX_VALUE - 8) {
                    return super.toList();
                }

                final char[] result = new char[(int) remaining];

                for (int i = 0; i < result.length; i++) {
                    if (!hasNext()) {
                        return CharList.of(result, i); // only after a callback consumed this iterator re-entrantly
                    }

                    result[i] = nextChar();
                }

                return CharList.of(result);
            }
        });
    }

    /**
     * Merges three char arrays into a single CharStream based on a selector function.
     * The selector determines which element to choose when multiple arrays have remaining elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge three sorted char arrays
     * char[] a = {'a', 'd', 'g'};
     * char[] b = {'b', 'e', 'h'};
     * char[] c = {'c', 'f', 'i'};
     * CharStream.merge(a, b, c, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .forEach(System.out::print);   // prints abcdefghi
     * }</pre>
     *
     * @param a the first char array ({@code null} is treated as empty)
     * @param b the second char array ({@code null} is treated as empty)
     * @param c the third char array ({@code null} is treated as empty)
     * @param nextSelector a function to determine which element should be selected next
     * @return a CharStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Object[], Object[], Object[], BiFunction)
     */
    public static CharStream merge(final char[] a, final char[] b, final char[] c, final CharBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        //noinspection resource
        return merge(merge(a, b, nextSelector).iteratorEx(), CharIteratorEx.of(c), nextSelector);
    }

    /**
     * Merges two CharIterators into a single CharStream based on a selector function.
     * The selector determines which element to choose when both iterators have remaining elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge two CharIterators with sorted data
     * CharIterator iter1 = CharIterator.of('a', 'c', 'e');
     * CharIterator iter2 = CharIterator.of('b', 'd', 'f');
     * CharStream.merge(iter1, iter2, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .forEach(System.out::print);   // prints abcdef
     * }</pre>
     *
     * @param a the first CharIterator ({@code null} is treated as empty)
     * @param b the second CharIterator ({@code null} is treated as empty)
     * @param nextSelector a function to determine which element should be selected next.
     *                     Returns MergeResult.TAKE_FIRST to select from the first iterator,
     *                     or MergeResult.TAKE_SECOND to select from the second iterator.
     * @return a CharStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Iterator, Iterator, BiFunction)
     */
    public static CharStream merge(final CharIterator a, final CharIterator b, final CharBiFunction<MergeResult> nextSelector) throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        // Local class avoids capturing a/b in synthetic final fields so exhausted subtrees can be collected and pruned in O(1).
        final class MergeIterator extends CharIteratorEx {
            private CharIterator iterA;
            private CharIterator iterB;
            private char nextA = 0;
            private char nextB = 0;
            private boolean hasNextA = false;
            private boolean hasNextB = false;

            MergeIterator(final CharIterator iterA, final CharIterator iterB) {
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
            public char nextChar() throws NoSuchElementException {
                // Peek both heads before calling the selector so a throwing selector retries the same values.
                if (!hasNextA && iterA != null) {
                    if (iterA.hasNext()) {
                        nextA = iterA.nextChar();
                        hasNextA = true;
                    } else {
                        iterA = null;
                    }
                }

                if (!hasNextB && iterB != null) {
                    if (iterB.hasNext()) {
                        nextB = iterB.nextChar();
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

        return new IteratorCharStream(new MergeIterator(a, b));
    }

    /**
     * Merges three CharIterators into a single CharStream based on a selector function.
     * The selector determines which element to choose when multiple iterators have remaining elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge three CharIterators with sorted data
     * CharIterator iter1 = CharIterator.of('a', 'd', 'g');
     * CharIterator iter2 = CharIterator.of('b', 'e', 'h');
     * CharIterator iter3 = CharIterator.of('c', 'f', 'i');
     * CharStream.merge(iter1, iter2, iter3, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .forEach(System.out::print);   // prints abcdefghi
     * }</pre>
     *
     * @param a the first CharIterator ({@code null} is treated as empty)
     * @param b the second CharIterator ({@code null} is treated as empty)
     * @param c the third CharIterator ({@code null} is treated as empty)
     * @param nextSelector a function to determine which element should be selected next
     * @return a CharStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Iterator, Iterator, Iterator, BiFunction)
     */
    public static CharStream merge(final CharIterator a, final CharIterator b, final CharIterator c, final CharBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        //noinspection resource
        return merge(merge(a, b, nextSelector).iteratorEx(), c, nextSelector);
    }

    /**
     * Merges two CharStreams into a single CharStream based on a selector function.
     * The selector determines which element to choose when both streams have remaining elements.
     * Input streams are closed when the returned stream is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge two sorted CharStreams
     * CharStream stream1 = CharStream.of("ace");
     * CharStream stream2 = CharStream.of("bdf");
     * CharStream.merge(stream1, stream2, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .forEach(System.out::print);   // prints abcdef
     *
     * // Merge with custom logic (always take from first stream first)
     * CharStream.merge(
     *     CharStream.of("135"),
     *     CharStream.of("246"),
     *     (x, y) -> MergeResult.TAKE_FIRST
     * ).forEach(System.out::print);   // prints 135246
     * }</pre>
     *
     * @param a the first CharStream ({@code null} is treated as an empty stream)
     * @param b the second CharStream ({@code null} is treated as an empty stream)
     * @param nextSelector a function to determine which element should be selected next.
     *                     Returns MergeResult.TAKE_FIRST to select from the first stream,
     *                     or MergeResult.TAKE_SECOND to select from the second stream.
     * @return a CharStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws IllegalStateException if {@code a} or {@code b} is already closed
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Stream, Stream, BiFunction)
     */
    public static CharStream merge(final CharStream a, final CharStream b, final CharBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        return closingOpenedSources(a, b, () -> iterate(a), () -> iterate(b), (ia, ib) -> merge(ia, ib, nextSelector).onClose(newCloseHandler(a, b)));
    }

    /**
     * Merges three CharStreams into a single CharStream based on a selector function.
     * The selector determines which element to choose when multiple streams have remaining elements.
     * Input streams are closed when the returned stream is closed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Merge three sorted CharStreams
     * CharStream stream1 = CharStream.of("adg");
     * CharStream stream2 = CharStream.of("beh");
     * CharStream stream3 = CharStream.of("cfi");
     * CharStream.merge(stream1, stream2, stream3,
     *     (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .forEach(System.out::print);   // prints abcdefghi
     * }</pre>
     *
     * @param a the first CharStream ({@code null} is treated as an empty stream)
     * @param b the second CharStream ({@code null} is treated as an empty stream)
     * @param c the third CharStream ({@code null} is treated as an empty stream)
     * @param nextSelector a function to determine which element should be selected next
     * @return a CharStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws IllegalStateException if {@code a}, {@code b}, or {@code c} is already closed
     *         (the streams that precede the closed one in the argument list are closed as well; the ones after it are left untouched)
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Stream, Stream, Stream, BiFunction)
     */
    public static CharStream merge(final CharStream a, final CharStream b, final CharStream c, final CharBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        return merge(merge(a, b, nextSelector), c, nextSelector);
    }

    /**
     * Merges a collection of CharStreams into a single CharStream based on a selector function.
     * The selector determines which element to choose when multiple streams have remaining elements.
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
     * // Merge multiple sorted CharStreams in ascending order
     * List<CharStream> streams = Arrays.asList(
     *     CharStream.of("adg"),
     *     CharStream.of("beh"),
     *     CharStream.of("cfi")
     * );
     * CharStream.merge(streams, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .forEach(System.out::print);   // prints abcdefghi
     *
     * // Merge with custom priority logic
     * List<CharStream> customStreams = Arrays.asList(
     *     CharStream.of("123"),
     *     CharStream.of("456"),
     *     CharStream.of("789")
     * );
     * CharStream.merge(customStreams, (x, y) -> x > y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .forEach(System.out::print);   // prints 789456123
     * }</pre>
     *
     * @param streams the collection of CharStreams to merge; a {@code null} collection and {@code null} elements are treated as empty
     * @param nextSelector a function to determine which element should be selected next.
     *                     Takes two elements from different streams and returns MergeResult.TAKE_FIRST
     *                     to select the first element, or MergeResult.TAKE_SECOND to select the second.
     * @return a CharStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws IllegalStateException if {@code streams} contains more than one stream and any of them is already closed
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Collection, BiFunction)
     */
    public static CharStream merge(final Collection<? extends CharStream> streams, final CharBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        if (N.isEmpty(streams)) {
            return empty();
        }

        // The pairs are taken straight from the collection's iterator - no up-front copy: the collection must not
        // change during this call.
        Iterator<? extends CharStream> iter = streams.iterator();
        int size = streams.size();

        if (size == 1) {
            final CharStream stream = iter.next();
            return stream == null ? empty() : stream;
        } else if (size == 2) {
            final CharStream a = iter.next();
            final CharStream b;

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
        final List<CharStream> created = new ArrayList<>(size - 1);

        try {
            while (size > 1) {
                final List<CharStream> nextLevel = new ArrayList<>((size + 1) / 2);

                for (int i = 0; i + 1 < size; i += 2) {
                    final CharStream a = iter.next();
                    final CharStream b;

                    try {
                        b = iter.next();
                    } catch (final RuntimeException | Error e) {
                        closeOpenedSource(a, e);
                        throw e;
                    }

                    final CharStream merged = merge(a, b, nextSelector);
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
     * Abstract extension of {@code CharStream}, reserved for internal use by the stream framework.
     *
     * <p>Its only constructor is private, so it cannot be subclassed outside {@code CharStream}; it currently has no
     * subclasses (the internal implementations extend {@code CharStream} through {@code AbstractCharStream}).
     */
    public abstract static class CharStreamEx extends CharStream {
        /**
         * Creates a new {@code CharStreamEx} with the specified sorted flag and close handlers.
         *
         * @param sorted whether the stream is sorted
         * @param closeHandlers collection of close handlers
         */
        private CharStreamEx(final boolean sorted, final Collection<LocalRunnable> closeHandlers) { //NOSONAR
            super(sorted, closeHandlers);
        }
    }
}
