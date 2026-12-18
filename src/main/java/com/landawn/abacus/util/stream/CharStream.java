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
import java.io.Reader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.CharBuffer;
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
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.CharList;
import com.landawn.abacus.util.CharSummaryStatistics;
import com.landawn.abacus.util.Fn.FC;
import com.landawn.abacus.util.IOUtil;
import com.landawn.abacus.util.IndexedChar;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.InternalUtil.ConcatSources;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.Percentage;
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
 * A stream of primitive {@code char} values representing UTF-16 code units.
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
 * <h2>Working with {@code char} values</h2>
 * <p><b>Unicode:</b> every operation works on single UTF-16 code units, never on code points. Because a supplementary
 * character (an emoji, a CJK Extension B ideograph, a mathematical letter, ...) is two surrogate elements,
 * {@code reversed()}, {@code sorted()}, {@code shuffled()} and {@code distinct()} can separate or swap its halves and
 * produce malformed UTF-16, {@code join(delimiter)} puts the delimiter between them, and {@code filter}/{@code map}
 * with {@code Character} methods that take a {@code char} (such as {@code Character::isLetter} or
 * {@code Character::toUpperCase}) see each surrogate alone, so a supplementary letter is dropped or left unchanged.
 * Use {@link IntStream#ofCodePoints(CharSequence)} to process text by code point.
 *
 * <p><b>Set operations:</b> {@code intersection(Collection)} and {@code difference(Collection)} accept any
 * {@code Collection<?>} and compare each element as a boxed {@code Character} using {@code equals}, so a collection of
 * another box type silently matches nothing: {@code CharStream.of('a').intersection(List.of(97))} (a {@code List<Integer>}) is empty.
 *
 * <h2>Usage examples</h2>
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
 * CharStream.of("Hello World".repeat(1000))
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
 * @see BaseStream
 * @see Stream
 * @see EntryStream
 * @see ByteStream
 * @see ShortStream
 * @see IntStream
 * @see LongStream
 * @see FloatStream
 * @see DoubleStream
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
     * Returns a stream of the elements that match {@code predicate}.
     *
     * <p>The predicate tests one UTF-16 code unit at a time. It tests the two halves of a
     * surrogate pair separately, so {@code Character::isLetter} rejects both halves of a
     * supplementary letter.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharStream.of('a', 'b', 'c', 'd', 'e')
     *       .filter(x -> x > 'c')
     *       .toCharList();   // returns ['d', 'e']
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
     * @see IntStream#ofCodePoints(CharSequence)
     */
    @ParallelSupported
    @IntermediateOp
    @Override
    public abstract CharStream filter(final CharPredicate predicate) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns the longest matching prefix of a sequential stream.
     * The first element for which {@code predicate} returns {@code false} is excluded.
     *
     * <p>In parallel, workers can test and emit matching elements beyond the first
     * nonmatching element. Use a sequential pipeline when the exact prefix matters.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharStream.of('a', 'b', 'c', 'd', 'e', 'b', 'a')
     *       .takeWhile(x -> x < 'd')
     *       .toArray();   // returns ['a', 'b', 'c']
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
    public abstract CharStream takeWhile(final CharPredicate predicate) throws IllegalStateException, IllegalArgumentException;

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
     * CharStream.of('a', 'b', 'c', 'd', 'e', 'b', 'a')
     *       .dropWhile(x -> x < 'd')
     *       .toArray();   // returns ['d', 'e', 'b', 'a']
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
    public abstract CharStream dropWhile(final CharPredicate predicate) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the {@code char} values produced by applying {@code mapper} to each element.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharStream.of('a', 'b', 'c')
     *       .map(c -> Character.toUpperCase(c))
     *       .toArray();   // ['A', 'B', 'C']
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * <p>The mapper sees one UTF-16 code unit at a time, so it cannot map a supplementary character as a whole (for
     * example {@code Character::toUpperCase} leaves both halves of a supplementary lowercase letter unchanged); see the
     * class documentation and {@link IntStream#ofCodePoints(CharSequence)}.
     *
     * @param mapper a stateless, non-interfering function to apply to each element
     * @return a stream of the mapped {@code char} values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see Stream#map(Function)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract CharStream map(CharUnaryOperator mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the {@code int} values produced by applying {@code mapper} to each element.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function to apply to each element
     * @return a stream of the mapped {@code int} values
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(CharUnaryOperator)
     * @see #mapToObj(CharFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract IntStream mapToInt(CharToIntFunction mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream of the elements produced by applying {@code mapper} to each element.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param <T> the element type of the new stream
     * @param mapper a stateless, non-interfering function to apply to each element
     * @return a stream of the mapped elements
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see #map(CharUnaryOperator)
     * @see #mapToInt(CharToIntFunction)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract <T> Stream<T> mapToObj(CharFunction<? extends T> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of {@code char} values. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to a stream
     * @return a stream of the {@code char} values from the mapped streams
     * @throws IllegalStateException if the stream is already closed. Also thrown lazily, by the traversal of the
     *         returned stream, when {@code mapper} returns this stream, the result itself, or a view sharing either iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}
     * @see Stream#flatMap(Function)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract CharStream flatMap(CharFunction<? extends CharStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting collections
     * into a single stream of {@code char} values. A {@code null} result contributes no elements.
     *
     * <p><b>Naming Convention:</b></p>
     * <p>This library uses specific naming for different {@code flatMap} variants:</p>
     * <ul>
     *   <li>{@link #flatMap(CharFunction) flatMap} (uppercase 'M') - transforms each element into a {@link CharStream}.</li>
     *   <li>{@link #flatmap(CharFunction) flatmap} (this method, lowercase 'm') - transforms each element into a {@link java.util.Collection Collection} of {@link Character}.</li>
     *   <li>{@link #flatMapArray(CharFunction) flatMapArray} - transforms each element into a {@code char[]}.</li>
     * </ul>
     *
     * <p><b>Null elements within a collection</b> returned by the mapper are <em>not</em> propagated as
     * exceptions. Each {@code null} {@link Character} entry is replaced with the primitive default value
     * {@code (char) 0} (a.k.a. {@code '\0'}) so that this operation never throws
     * {@link NullPointerException} when unboxing.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to a collection
     * @return a stream of the {@code char} values from the mapped collections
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
     * Applies {@code mapper} to each element and flattens the resulting arrays
     * into a single stream of {@code char} values. A {@code null} result contributes no elements.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to an array
     * @return a stream of the {@code char} values from the mapped arrays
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
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of {@code int} values. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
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
    public abstract IntStream flatMapToInt(CharFunction<? extends IntStream> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting streams
     * into a single stream of elements. A {@code null} result contributes no elements.
     * Each mapped stream is closed when exhausted or when the result is closed.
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
    public abstract <T> Stream<T> flatMapToObj(CharFunction<? extends Stream<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and flattens the resulting collections
     * into a single stream of elements. A {@code null} result contributes no elements.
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
    public abstract <T> Stream<T> flatmapToObj(CharFunction<? extends Collection<? extends T>> mapper) throws IllegalStateException, IllegalArgumentException; //NOSONAR

    /**
     * Applies {@code mapper} to each element and flattens the resulting arrays
     * into a single stream of elements. A {@code null} result contributes no elements.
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
    public abstract <T> Stream<T> flatMapArrayToObj(CharFunction<T[]> mapper) throws IllegalStateException, IllegalArgumentException;

    /**
     * Applies {@code mapper} to each element and returns a stream of the
     * values present in the resulting optionals. Empty optionals contribute no elements.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param mapper a stateless, non-interfering function that maps each element to a non-null optional
     * @return a stream of the values present in the mapped optionals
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
     * Maps each consecutive range to one result using its first and last elements.
     * The first element starts a range. For each candidate, {@code sameRange} compares
     * the first element of the current range with the candidate. A failed test starts
     * a new range at that candidate. For a one-element range, {@code mapper} receives
     * the same element twice.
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
    public abstract CharStream rangeMap(final CharBiPredicate sameRange, final CharBinaryOperator mapper)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Maps each consecutive range to one result using its first and last elements.
     * The first element starts a range. For each candidate, {@code sameRange} compares
     * the first element of the current range with the candidate. A failed test starts
     * a new range at that candidate. For a one-element range, {@code mapper} receives
     * the same element twice.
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
    public abstract <T> Stream<T> rangeMapToObj(final CharBiPredicate sameRange, final CharBiFunction<? extends T> mapper)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Groups consecutive elements into lists.
     * The predicate {@code collapsible} tests each pair of adjacent input elements.
     * A failed test starts a new group at the second element of the pair.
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
    public abstract Stream<CharList> collapse(final CharBiPredicate collapsible) throws IllegalStateException, IllegalArgumentException;

    /**
     * Groups consecutive elements and reduces each group to a single value.
     * The predicate {@code collapsible} tests each pair of adjacent input elements.
     * A failed test starts a new group at the second element of the pair.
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
    public abstract CharStream collapse(final CharBiPredicate collapsible, final CharBinaryOperator mergeFunction)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Groups consecutive elements and reduces each group to a single value.
     * For each candidate, {@code collapsible} tests the first and last elements of the
     * current group together with the candidate.
     * A failed test starts a new group at the candidate.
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
    public abstract CharStream collapse(final CharTriPredicate collapsible, final CharBinaryOperator mergeFunction)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns the running results of combining the elements in encounter order.
     * The first element becomes the first result without invoking {@code accumulator}.
     * An empty stream produces no results.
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
    public abstract CharStream scan(final CharBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns the running results of combining each element with the preceding result,
     * starting with {@code init}. The initial value is not emitted. An empty stream produces
     * no results.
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
    public abstract CharStream scan(final char init, final CharBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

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
    public abstract CharStream scan(final char init, final boolean initIncluded, final CharBinaryOperator accumulator)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream with the values in {@code a} before the elements of this stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharStream.of('c', 'd').prepend('a', 'b').toArray();   // returns ['a', 'b', 'c', 'd']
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
    public abstract CharStream prepend(final char... a) throws IllegalStateException;

    /**
     * Returns a stream with the values in {@code a} after the elements of this stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharStream.of('a', 'b').append('c', 'd').toArray();   // returns ['a', 'b', 'c', 'd']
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
    public abstract CharStream append(final char... a) throws IllegalStateException;

    /**
     * Returns a stream of the elements of this stream, or the values in {@code a} if this stream is empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharStream.empty().appendIfEmpty('x', 'y').toArray();  // returns ['x', 'y']
     * CharStream.of('a').appendIfEmpty('x', 'y').toArray();  // returns ['a']
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @param a the values to use if this stream is empty, or {@code null} for no values
     * @return a stream containing this stream's elements if it is non-empty, otherwise the specified elements; this stream itself if {@code a} is {@code null} or empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract CharStream appendIfEmpty(final char... a) throws IllegalStateException;

    /**
     * Collects the elements of this stream into a {@link CharList} without boxing.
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
     * @return a list containing the elements of this stream
     * @throws IllegalStateException if the stream is already closed or the result is known to contain more than
     *         {@code Integer.MAX_VALUE - 8} elements
     */
    @SequentialOnly
    @TerminalOp
    public abstract CharList toCharList() throws IllegalStateException;

    /**
     * Collects the elements into a map using {@code keyMapper} and {@code valueMapper}
     * to compute each key and value.
     * Duplicate keys cause an {@link IllegalStateException}.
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
     * @return a map of the resulting keys and values
     * @throws IllegalStateException if the stream is already closed or duplicate keys are encountered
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
     * Collects the elements into a map using {@code keyMapper} and {@code valueMapper}
     * to compute each key and value. The {@code mapFactory} creates the result map.
     * Duplicate keys cause an {@link IllegalStateException}.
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
    public abstract <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(Throwables.CharFunction<? extends K, E> keyMapper,
            Throwables.CharFunction<? extends V, E2> valueMapper, Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E, E2;

    /**
     * Collects the elements into a map using {@code keyMapper} and {@code valueMapper}
     * to compute each key and value.
     * For duplicate keys, {@code mergeFunction} combines the values.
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
     * @return a map of the resulting keys and values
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
     * Collects the elements into a map using {@code keyMapper} and {@code valueMapper}
     * to compute each key and value. The {@code mapFactory} creates the result map.
     * For duplicate keys, {@code mergeFunction} combines the values.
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
    public abstract <K, V, M extends Map<K, V>, E extends Exception, E2 extends Exception> M toMap(Throwables.CharFunction<? extends K, E> keyMapper,
            Throwables.CharFunction<? extends V, E2> valueMapper, BinaryOperator<V> mergeFunction, Supplier<? extends M> mapFactory)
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
     * @return a map from each key to the result of the downstream reduction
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
     * Groups the elements by the keys returned by {@code keyMapper}.
     * The {@code downstream} collector reduces each group to a single result. The {@code mapFactory} creates the result map.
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
     * <p>During reduction, the supplied map can temporarily hold intermediate values whose type differs
     * from the final result type. If the downstream collector changes the type, use a map that permits
     * those values. A runtime type check on values can otherwise cause a {@link ClassCastException}.</p>
     *
     * @param <K> the type of the keys
     * @param <D> the result type of the downstream reduction
     * @param <M> the type of the resulting Map
     * @param <E> the type of exception that the classification function may throw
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
     * @throws E if the classification function throws an exception
     * @see Collectors#groupingBy(Function, Collector, Supplier)
     */
    @ParallelSupported
    @TerminalOp
    public abstract <K, D, M extends Map<K, D>, E extends Exception> M groupTo(Throwables.CharFunction<? extends K, E> keyMapper,
            final Collector<? super Character, ?, D> downstream, final Supplier<? extends M> mapFactory)
            throws IllegalStateException, IllegalArgumentException, NullPointerException, E;

    /**
     * Combines the elements of this stream using {@code accumulator}.
     * The reduction starts with {@code identity}, which is also the result for an empty stream.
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
     * @return the reduced value, or {@code identity} if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#reduce(Object, BinaryOperator)
     */
    @ParallelSupported
    @TerminalOp
    public abstract char reduce(char identity, CharBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Combines the elements of this stream using {@code accumulator}.
     * The first element supplies the initial value. An empty stream produces an empty optional.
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
     * @return the reduced value, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code accumulator} is {@code null}
     * @see Stream#reduce(BinaryOperator)
     */
    @ParallelSupported
    @TerminalOp
    public abstract OptionalChar reduce(CharBinaryOperator accumulator) throws IllegalStateException, IllegalArgumentException;

    /**
     * Collects the elements into a mutable result container.
     * The {@code supplier} creates a fresh container and {@code accumulator} adds each element.
     * In parallel, workers can create separate containers. The {@code combiner} merges the
     * second container into the first. It must be associative and compatible with the accumulator.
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
    public abstract <R> R collect(Supplier<R> supplier, ObjCharConsumer<? super R> accumulator, BiConsumer<R, R> combiner)
            throws IllegalStateException, IllegalArgumentException, NullPointerException;

    /**
     * Collects the elements into a mutable result container.
     * The {@code supplier} creates a fresh container and {@code accumulator} adds each element.
     *
     * <p>Only call this method when the returned type {@code R} is one of these types:
     * {@code Collection/Map/StringBuilder/Multiset/Multimap/BooleanList/IntList/.../DoubleList}.
     * Otherwise, please call {@link #collect(Supplier, ObjCharConsumer, BiConsumer)}.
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
     * Applies {@code action} to each element.
     *
     * <p>Parallel workers can invoke the action concurrently and in any order.
     * The action must coordinate access to any shared mutable state.</p>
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
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on each element
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code action} is {@code null}
     * @throws E if the action throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> void forEach(final Throwables.CharConsumer<E> action) throws IllegalStateException, IllegalArgumentException, E;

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
     * @param <E> the type of exception the action may throw
     * @param action the action to perform on the index and value of each element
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
     * Returns whether at least one element matches {@code predicate}.
     * An empty stream returns {@code false} without invoking the predicate.
     *
     * <p>This terminal operation short-circuits on the first matching element.
     * Parallel workers may already be testing other elements when the result is known.</p>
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
     * @param <E> the type of exception the predicate may throw
     * @param predicate a stateless, non-interfering predicate to test each element
     * @return {@code true} if at least one element matches, otherwise {@code false}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> boolean anyMatch(final Throwables.CharPredicate<E> predicate)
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
     * @param <E> the type of exception the predicate may throw
     * @param predicate a stateless, non-interfering predicate to test each element
     * @return {@code true} if every element matches, otherwise {@code false}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> boolean allMatch(final Throwables.CharPredicate<E> predicate)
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
     * @param <E> the type of exception the predicate may throw
     * @param predicate a stateless, non-interfering predicate to test each element
     * @return {@code true} if no element matches, otherwise {@code false}
     * @throws IllegalStateException if the stream is already closed
     * @throws IllegalArgumentException if {@code predicate} is {@code null}
     * @throws E if the predicate throws an exception
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> boolean noneMatch(final Throwables.CharPredicate<E> predicate)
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
     * OptionalChar first = CharStream.of('a', 'b', 'c').findFirst();  // returns OptionalChar.of('a')
     * OptionalChar none = CharStream.empty().findFirst();             // returns OptionalChar.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential} (an alias of {@link #first()}); does not buffer elements in memory.
     *
     * @return the first element, or an empty optional if the stream is empty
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
     * Returns the first element, or an empty optional if the stream is empty.
     *
     * <p>This is an alias for {@link #first()}, even on a parallel stream. It reads the first
     * element of the current pipeline. For a parallel search that can return any match,
     * use {@code findAny(predicate)}.
     * Parallel stages upstream may already have reordered the elements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalChar any = CharStream.of('a', 'b', 'c').findAny();  // returns OptionalChar.of('a')
     * OptionalChar none = CharStream.empty().findAny();           // returns OptionalChar.empty()
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential} (an alias of {@link #first()}); does not buffer elements in memory.
     *
     * @return the first element, or an empty optional if the stream is empty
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
     * Returns the first matching element, or an empty optional if no element matches.
     *
     * <p>The first match is the one with the lowest index in the current pipeline.
     * Parallel workers may test later elements before the result is known. Use
     * {@code findAny(predicate)} when any match will do.
     * Parallel stages upstream may already have reordered the elements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalChar firstUpper = CharStream.of('a', 'B', 'c', 'D').findFirst(Character::isUpperCase);  // returns OptionalChar.of('B')
     * OptionalChar none = CharStream.of('a', 'b', 'c').findFirst(Character::isUpperCase);             // returns OptionalChar.empty()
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
     * @see #findAny(Throwables.CharPredicate)
     * @see #findLast(Throwables.CharPredicate)
     * @see #findFirst()
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> OptionalChar findFirst(final Throwables.CharPredicate<E> predicate)
            throws IllegalStateException, IllegalArgumentException, E;

    /**
     * Returns a matching element, or an empty optional if no element matches.
     *
     * <p>A sequential search returns the first match. A parallel search can return any
     * match, so repeated searches over the same source may give different results.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * OptionalChar anyUpper = CharStream.of('a', 'B', 'c', 'D').findAny(Character::isUpperCase);  // returns a matching element, e.g. OptionalChar.of('B')
     * OptionalChar none = CharStream.of('a', 'b', 'c').findAny(Character::isUpperCase);           // returns OptionalChar.empty()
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
     * @see #findFirst(Throwables.CharPredicate)
     * @see #findLast(Throwables.CharPredicate)
     * @see #findAny()
     */
    @ParallelSupported
    @TerminalOp
    public abstract <E extends Exception> OptionalChar findAny(final Throwables.CharPredicate<E> predicate)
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
     * OptionalChar lastUpper = CharStream.of('a', 'B', 'c', 'D').findLast(Character::isUpperCase);  // returns OptionalChar.of('D')
     * OptionalChar none = CharStream.of('a', 'b', 'c').findLast(Character::isUpperCase);            // returns OptionalChar.empty()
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
     * Returns the minimum element, or an empty optional if the stream is empty.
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
     * @return the minimum element, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalChar min() throws IllegalStateException;

    /**
     * Returns the maximum element, or an empty optional if the stream is empty.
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
     * @return the maximum element, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalChar max() throws IllegalStateException;

    /**
     * Returns the {@code k}th largest element, or an empty optional if the stream contains
     * fewer than {@code k} elements. The largest element has rank one.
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
    public abstract OptionalChar kthLargest(int k) throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns the sum of the UTF-16 code unit values as an {@code int}, or {@code 0} if the stream is empty.
     * The sum is accumulated in a {@code long} before conversion to {@code int}.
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
     * @return the sum of the UTF-16 code unit values, or zero if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @throws ArithmeticException if the sum is outside the {@code int} range
     * @see #average()
     * @see #summaryStatistics()
     */
    @SequentialOnly
    @TerminalOp
    public abstract int sum() throws IllegalStateException, ArithmeticException;

    /**
     * Returns the arithmetic mean of the UTF-16 code unit values, or an empty optional if the stream is empty.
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
     * @return the arithmetic mean of the UTF-16 code unit values, or an empty optional if the stream is empty
     * @throws IllegalStateException if the stream is already closed
     * @see #sum()
     * @see #summaryStatistics()
     */
    @SequentialOnly
    @TerminalOp
    public abstract OptionalDouble average() throws IllegalStateException;

    /**
     * Returns the count, sum, minimum, maximum, and average of the UTF-16 code unit values in this stream.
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
     * <p>For a direct {@link #repeat(char, long)} source, this operation computes the statistics
     * from the remaining values in constant time. After a reversal, rotation or sort,
     * each remaining arithmetic run contributes its endpoints and length. The running sum must fit in a signed {@code long}.</p>
     *
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return the summary statistics for the UTF-16 code unit values
     * @throws IllegalStateException if the stream is already closed
     * @throws ArithmeticException if the running count or sum exceeds the range of a {@code long}
     */
    @SequentialOnly
    @TerminalOp
    public abstract CharSummaryStatistics summaryStatistics() throws IllegalStateException;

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
     * <p><b>Operation characteristics:</b> {@link TerminalOp Terminal} operation; {@link ParallelSupported parallel-supported}; may buffer all elements in memory.
     *
     * @return a pair of summary statistics and an optional map from each {@link Percentage} to its value
     * @throws IllegalStateException if the stream is already closed
     * @throws ArithmeticException if the running count or sum exceeds the range of a {@code long}
     */
    @ParallelSupported
    @TerminalOp
    public abstract Pair<CharSummaryStatistics, Optional<Map<Percentage, Character>>> summaryStatisticsAndPercentiles() throws IllegalStateException;

    /**
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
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
     * @param nextSelector a function that chooses which of two pending elements to emit next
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
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param b the CharStream to be combined with the current CharStream. Must be {@code non-null}. Will be closed along with this CharStream.
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     * @see #zipWith(CharStream, char, char, CharBinaryOperator)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract CharStream zipWith(CharStream b, CharBinaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException;

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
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
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param b the second CharStream to be combined with the current CharStream. Will be closed along with this CharStream.
     * @param c the third CharStream to be combined with the current CharStream. Will be closed along with this CharStream.
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalStateException if this stream, {@code b}, or {@code c} is already closed
     * @throws IllegalArgumentException if {@code b}, {@code c}, or {@code zipFunction} is {@code null}
     * @see #zipWith(CharStream, CharStream, char, char, char, CharTernaryOperator)
     */
    @ParallelSupported
    @IntermediateOp
    public abstract CharStream zipWith(CharStream b, CharStream c, CharTernaryOperator zipFunction) throws IllegalStateException, IllegalArgumentException;

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Zip with default values when streams have different lengths
     * CharStream.of('a', 'b', 'c')
     *           .zipWith(CharStream.of('x'), '\0', '\0', (a, b) -> (char)(a + b))
     *           .toCharList();   // returns [(char)('a'+'x'), (char)('b'+'\0'), (char)('c'+'\0')]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param b the CharStream to be combined with the current CharStream. Will be closed along with this CharStream.
     * @param valueForNoneA the default value after this stream is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalStateException if this stream or {@code b} is already closed
     * @throws IllegalArgumentException if {@code b} or {@code zipFunction} is {@code null}
     */
    @ParallelSupported
    @IntermediateOp
    public abstract CharStream zipWith(CharStream b, char valueForNoneA, char valueForNoneB, CharBinaryOperator zipFunction)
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
     * // Zip three streams with default values for missing elements
     * CharStream.of('a', 'b', 'c')
     *           .zipWith(CharStream.of('x'), CharStream.of('1'),
     *                    '\0', '\0', '\0',
     *                    (a, b, c) -> (char)(a + b + c))
     *           .toCharList();   // returns [(char)('a'+'x'+'1'), (char)('b'+'\0'+'\0'), (char)('c'+'\0'+'\0')]
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily.
     * {@link ParallelSupported Parallel} workers may read ahead and buffer results in a bounded queue.
     *
     * @param b the second CharStream to be combined with the current CharStream. Will be closed along with this CharStream.
     * @param c the third CharStream to be combined with the current CharStream. Will be closed along with this CharStream.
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
    public abstract CharStream zipWith(CharStream b, CharStream c, char valueForNoneA, char valueForNoneB, char valueForNoneC, CharTernaryOperator zipFunction)
            throws IllegalStateException, IllegalArgumentException;

    /**
     * Returns a stream in which each {@code char} value is converted to {@code int}.
     * Each value represents a UTF-16 code unit. Surrogate pairs remain separate.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharStream.of('a', 'b', 'c').asIntStream().toArray();   // returns [97, 98, 99]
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
     * Returns a stream in which each {@code char} value is boxed as a {@link Character}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharStream.of('a', 'b', 'c').boxed().toList();   // returns ['a', 'b', 'c']
     * }</pre>
     *
     * <p><b>Operation characteristics:</b> {@link IntermediateOp Intermediate} operation, evaluated lazily; {@link SequentialOnly always sequential}; does not buffer elements in memory.
     *
     * @return a stream of the boxed values
     * @throws IllegalStateException if the stream is already closed
     */
    @SequentialOnly
    @IntermediateOp
    public abstract Stream<Character> boxed() throws IllegalStateException;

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
    public CharIterator iterator() throws IllegalStateException {
        assertNotClosed();

        warnIfCloseHandlers();

        return iteratorEx();
    }

    /**
     * @throws IllegalStateException if the stream is already closed.
     */
    abstract CharIteratorEx iteratorEx() throws IllegalStateException;

    // Internal traversal must not mark a private cycle as retained. Preserve acquisition
    // hooks on custom streams and leave any previously exposed cursor marked.
    final CharIteratorEx iteratorForPipeline() {
        if (getClass() == IteratorCharStream.class || this instanceof ParallelIteratorCharStream) {
            assertNotClosed();
            return ((IteratorCharStream) this).elements;
        }
        return iteratorEx();
    }

    /**
     * Returns an empty stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Use an empty stream as a default
     * String str = null;
     * CharStream chars = str == null ? CharStream.empty() : CharStream.of(str);
     *
     * // Use as initial value for stream concatenation
     * CharStream result = CharStream.empty();
     * for (String s : List.of("abc", "de")) {
     *     result = CharStream.concat(result, CharStream.of(s));
     * }
     *
     * // Terminal operations on empty stream
     * CharStream.empty().count();      // returns 0
     * CharStream.empty().findFirst();  // returns OptionalChar.empty()
     * CharStream.empty().toArray();    // returns empty char array
     * }</pre>
     *
     * @return an empty stream
     * @see #of(char...)
     * @see #ofNullable(Character)
     */
    public static CharStream empty() {
        return new ArrayCharStream(N.EMPTY_CHAR_ARRAY, true, null);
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
     * @param supplier the supplier of the input stream
     * @return a sequential stream that obtains its input on demand
     * @throws IllegalArgumentException if {@code supplier} is {@code null}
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
        final CharStream result = CharStream.of(iter).onClose(deferred.closeHandler(iter));

        deferred.setDeferredStream(result);

        return result;
    }

    /**
     * Returns a stream containing the unboxed value of {@code e}, or an empty stream if {@code e} is {@code null}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Handle potentially null Character
     * Character ch = null;
     * CharStream.ofNullable(ch)
     *     .forEach(System.out::print);  // prints nothing if ch is null
     *
     * // Use in stream operations
     * CharStream.ofNullable('a')
     *     .map(Character::toUpperCase)
     *     .findFirst()
     *     .ifPresent(System.out::println);
     *
     * // Chaining with other streams
     * CharStream.concat(
     *     CharStream.of("hello"),
     *     CharStream.ofNullable(' '),
     *     CharStream.of("world")
     * ).forEach(System.out::print);
     *
     * // Conditional processing
     * CharStream.ofNullable(ch)
     *     .filter(c -> c >= 'a' && c <= 'z')
     *     .count();  // returns 0 or 1
     * }</pre>
     *
     * @param e the element to include, or {@code null} for an empty stream
     * @return a stream containing zero or one element
     * @see #empty()
     * @see #of(char...)
     * @see java.util.Optional#ofNullable(Object)
     */
    public static CharStream ofNullable(final Character e) {
        return e == null ? empty() : of(e);
    }

    /**
     * Returns a stream over the array in index order.
     * A {@code null} or empty array produces an empty stream.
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
     * @param a the source array, which may be {@code null}
     * @return a stream of the values in the array
     * @see #of(char[], int, int)
     * @see #of(CharSequence)
     * @see #empty()
     */
    public static CharStream of(final char... a) {
        return N.isEmpty(a) ? empty() : new ArrayCharStream(a);
    }

    /**
     * Returns a stream over the specified array range, from {@code fromIndex} (inclusive)
     * to {@code toIndex} (exclusive). A {@code null} array has length zero.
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
     * @param a the source array, which may be {@code null}
     * @param fromIndex the inclusive start index
     * @param toIndex the exclusive end index
     * @return a stream of the values in the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex} exceeds the array length, or {@code fromIndex > toIndex}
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
        final int length = N.len(str);
        return length == 0 ? empty() : ofNonEmpty(str, 0, length);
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
        final int length = N.len(str);
        N.checkFromToIndex(fromIndex, toIndex, length);

        // Preserve the shared empty array returned by the iterator for an empty range in a nonempty String.
        return length == 0 ? empty() : ofNonEmpty(str, fromIndex, toIndex);
    }

    private static CharStream ofNonEmpty(final CharSequence str, final int fromIndex, final int toIndex) {
        if (!(str instanceof final String text)) {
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

        // Pass the string to the constructor so there is no captured final reference keeping it live after exhaustion.
        final class StringIterator extends CharIteratorEx {
            private String source;
            private int cursor = fromIndex;

            StringIterator(final String source) {
                this.source = fromIndex < toIndex ? source : null;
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

                final char result = source.charAt(cursor++);
                if (cursor == toIndex) {
                    source = null;
                }

                return result;
            }

            @Override
            long remainingForCount() {
                return toIndex - cursor;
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
                    if (cursor == toIndex) {
                        source = null;
                    }
                }
            }

            @Override
            public long count() {
                final long ret = toIndex - cursor; //NOSONAR
                cursor = toIndex; // count() consumes the remaining elements; the iterator must be exhausted afterwards
                source = null;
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
                source.getChars(cursor, toIndex, a, 0);
                cursor = toIndex;
                source = null;

                return CharList.of(a);
            }
        }

        return new IteratorCharStream(new StringIterator(text));
    }

    /**
     * Returns a stream over the array in index order.
     * A {@code null} or empty array produces an empty stream.
     * Each {@code null} element contributes {@code '\0'}.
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
     * @param a the source array, which may be {@code null}
     * @return a stream of the unboxed values in the array
     * @see #of(char...)
     * @see #of(Character[], int, int)
     * @see #of(Collection)
     */
    public static CharStream of(final Character[] a) {
        return N.isEmpty(a) ? empty() : Stream.of(a).mapToChar(FC.unbox());
    }

    /**
     * Returns a stream over the specified array range, from {@code fromIndex} (inclusive)
     * to {@code toIndex} (exclusive). A {@code null} array has length zero.
     * Each {@code null} element contributes {@code '\0'}.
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
     * @param a the source array, which may be {@code null}
     * @param fromIndex the inclusive start index
     * @param toIndex the exclusive end index
     * @return a stream of the unboxed values in the specified range
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex} exceeds the array length, or {@code fromIndex > toIndex}
     * @see #of(Character[])
     * @see #of(char[], int, int)
     */
    public static CharStream of(final Character[] a, final int fromIndex, final int toIndex) throws IndexOutOfBoundsException {
        return isEmptyRange(N.len(a), fromIndex, toIndex) ? empty() : Stream.of(a, fromIndex, toIndex).mapToChar(FC.unbox());
    }

    /**
     * Returns a stream over the collection in iteration order.
     * A {@code null} or empty collection produces an empty stream.
     * Each {@code null} element contributes {@code '\0'}.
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
     * @param c the source collection, which may be {@code null}
     * @return a stream of the unboxed values in the collection
     * @see #of(Character[])
     * @see #of(char...)
     * @see Stream#of(Collection)
     */
    public static CharStream of(final Collection<? extends Character> c) {
        if (N.isEmpty(c)) {
            return empty();
        }

        final List<?> copies = InternalUtil.copiesList(c);
        if (copies != null) {
            final Object value = copies.getFirst();
            if (value == null || value instanceof Character) {
                return repeat(value == null ? (char) 0 : (Character) value, copies.size());
            }
        }

        return Stream.of(ObjIteratorEx.ofCollectionIterator(c)).mapToChar(FC.unbox());
    }

    /**
     * Returns a stream over the remaining elements of {@code iterator}.
     * A {@code null} iterator produces an empty stream. Traversal advances the supplied
     * iterator, so do not use it independently while the stream is open. A short-circuiting
     * operation may leave elements unread. Closing the stream does not drain the iterator.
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
     *     public char nextChar() {
     *         if (!hasNext()) {
     *             throw new NoSuchElementException();
     *         }
     *         return (char) ('a' + count++);
     *     }
     * };
     * CharStream.of(customIter)
     *     .count();  // returns 3
     *
     * // Null iterator produces empty stream
     * CharStream.of((CharIterator) null)
     *     .findAny();  // returns OptionalChar.empty()
     * }</pre>
     *
     * @param iterator the source iterator, which may be {@code null}
     * @return a stream over the remaining elements
     * @see CharIterator
     * @see #of(char...)
     * @see #of(CharSequence)
     */
    public static CharStream of(final CharIterator iterator) {
        return iterator == null ? empty() : new IteratorCharStream(iterator);
    }

    // Known array and byte views can use CharBuffer.get(int, char[]) without invoking user code.
    // Treat unfamiliar read-only heap views as possible CharSequence wrappers.
    private static final class ReadOnlyCharViews {
        static final Class<?> CHARS = CharBuffer.allocate(0).asReadOnlyBuffer().getClass();
        static final Class<?> BIG_ENDIAN = ByteBuffer.allocate(0).asCharBuffer().asReadOnlyBuffer().getClass();
        static final Class<?> LITTLE_ENDIAN = ByteBuffer.allocate(0).order(ByteOrder.LITTLE_ENDIAN).asCharBuffer().asReadOnlyBuffer().getClass();

        private ReadOnlyCharViews() {
            // Class identity only.
        }

        static boolean mayCallCharAt(final CharBuffer buffer) {
            final Class<?> type = buffer.getClass();
            return type != CHARS && type != BIG_ENDIAN && type != LITTLE_ENDIAN;
        }
    }

    /**
     * Returns a stream over the remaining values of {@code buf}, from its current
     * position (inclusive) to its limit (exclusive). A {@code null} buffer produces an empty stream.
     *
     * <p>The window {@code [position, limit)} is fixed when this method is called. The elements are read from the
     * buffer when the stream is traversed (directly from its backing array when {@link CharBuffer#hasArray()} is
     * {@code true}, otherwise by absolute {@code get(int)} on a {@link CharBuffer#duplicate() duplicate} taken when this
     * method is called), so the stream is a live view of that window: a write to the buffer is seen by elements not
     * yet read. This method never changes the buffer's position or limit, and changing them afterwards (for example
     * with {@code limit(n)}, {@code flip()} or {@code clear()}) does not affect the stream, so the buffer remains
     * usable right away. For a buffer without an accessible backing array, exhaustion or stream closure
     * releases the stream's reference to the duplicate.
     * The buffer should not be modified concurrently during stream processing.
     *
     * <p>When the buffer wraps a custom {@link CharSequence}, an iterator read reserves its position
     * before calling {@link CharSequence#charAt(int)}. A failed read leaves that position available
     * for retry unless a nested call has already advanced or closed the iterator. Array and list
     * reads follow the same rule for each character, keeping any progress before a failure.</p>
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
     * @param buf the source buffer, which may be {@code null}
     * @return a stream over the remaining values in the buffer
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
        final BufferWindow<CharBuffer> window = new BufferWindow<>(buf.duplicate());

        return new IteratorCharStream(new CharIteratorEx() {
            @Override
            public boolean hasNext() {
                return window.remaining() > 0;
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                return read(window.current());
            }

            private char read(final CharBuffer current) {
                final int position = window.reservePosition();
                boolean success = false;
                try {
                    final char result = current.get(position);
                    success = true;
                    return result;
                } finally {
                    window.finishRead(position, success);
                }
            }

            @Override
            long remainingForCount() {
                // Only a read-only non-direct view outside the known array/byte views can wrap a user
                // CharSequence (whose charAt may observe reads or throw during a limited count).
                final CharBuffer current = window.view();
                return current != null && current.isReadOnly() && !current.isDirect() && ReadOnlyCharViews.mayCallCharAt(current) ? -1 : window.remaining();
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
            public char[] toArray() {
                final CharBuffer current = window.view();
                final int length = current == null ? 0 : current.limit() - window.position();
                if (length == 0) {
                    return N.EMPTY_CHAR_ARRAY;
                }

                final char[] result = new char[length];
                if (current.isReadOnly() && !current.isDirect() && ReadOnlyCharViews.mayCallCharAt(current)) {
                    // Bulk get() leaves the cursor at the start while charAt() can consume
                    // or close this same iterator. Reserve each position like nextChar().
                    int size = 0;
                    while (hasNext()) {
                        result[size++] = read(current);
                    }
                    return size == result.length ? result : Arrays.copyOf(result, size);
                }

                current.get(window.position(), result);
                window.run();
                return result;
            }

            @Override
            public CharList toList() {
                return CharList.of(toArray());
            }

            @Override
            public void closeResource() {
                window.run();
            }
        }, mergeCloseHandlers(window, null));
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
     * InputStream inputStream = new ByteArrayInputStream("Hello".getBytes(StandardCharsets.UTF_8));
     * try (Reader inputReader = new InputStreamReader(inputStream, StandardCharsets.UTF_8)) {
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
     * <p>Reading starts on demand. A short-circuiting operation can read ahead of the characters it returns.
     * Closing the stream discards unread buffered characters and detaches the reader, even if the caller owns it.
     * An I/O failure during traversal is reported as an {@link UncheckedIOException}.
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
     * <p>Reading starts on demand. A short-circuiting operation can read ahead of the characters it returns.
     * Closing the stream discards unread buffered characters and detaches the reader, even if the caller owns it.
     * An I/O failure during traversal is reported as an {@link UncheckedIOException}.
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

        final InputCursor<Reader, char[]> input = new InputCursor<>(reader, closeReaderWhenStreamIsClosed, char[]::new, Reader::read);

        return new IteratorCharStream(new CharIteratorEx() {
            @Override
            public boolean hasNext() throws UncheckedIOException {
                return input.nextBlock() != null;
            }

            @Override
            public char nextChar() throws UncheckedIOException, NoSuchElementException {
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
            public char[] toArray() throws UncheckedIOException {
                return input.readRemaining(N.EMPTY_CHAR_ARRAY);
            }

            @Override
            public CharList toList() throws UncheckedIOException {
                final char[] rest = toArray();
                return rest.length == 0 ? new CharList() : CharList.of(rest);
            }

            @Override
            public void closeResource() {
                input.run();
            }
        }, mergeCloseHandlers(input, null));
    }

    private static final Function<char[][], CharStream> flattMapper = CharStream::flatten;

    /**
     * Returns a stream of the array elements in row order.
     * A {@code null} array produces an empty stream. Null rows are treated as empty.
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
     * @param a the two-dimensional array to flatten
     * @return a stream of the flattened elements
     * @see #flatten(char[][], boolean)
     * @see #flatten(char[][], char, boolean)
     * @see #flatten(char[][][])
     */
    public static CharStream flatten(final char[][] a) {
        return concat(a);
    }

    /**
     * Returns a stream of the array elements in row order or column order.
     * Skips missing positions in shorter rows.
     * A {@code null} array produces an empty stream. Null rows are treated as empty.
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
     * <p>Horizontal traversal obtains each row when needed. Vertical traversal fixes the element count
     * at this call and binds a single row immediately. Keep row lengths stable during vertical traversal.
     * Shortening a row may cause a {@link java.util.ConcurrentModificationException}.
     * A direct vertical skip over a rectangular array takes constant time.
     *
     * @param a the two-dimensional array to flatten
     * @param vertically {@code true} to read column by column, {@code false} to read row by row
     * @return a stream of the flattened elements
     * @see #flatten(char[][])
     * @see #flatten(char[][], char, boolean)
     */
    public static CharStream flatten(final char[][] a, final boolean vertically) {
        if (!vertically) {
            return concat(a);
        } else if (N.isEmpty(a)) {
            return empty();
        } else if (a.length == 1) {
            return of(a[0]);
        }

        final VerticalCursor<char[]> cursor = new VerticalCursor<>(a);
        if (!cursor.hasNext()) {
            return empty();
        }

        return of(new CharIteratorEx() {
            @Override
            public boolean hasNext() {
                return cursor.hasNext();
            }

            @Override
            public char nextChar() {
                final char[] row = cursor.nextRow();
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
            public CharList toList() {
                if (!cursor.hasNext()) {
                    return new CharList();
                }

                final char[] result = new char[checkedArraySize(cursor.remaining)];
                for (int i = 0; i < result.length; i++) {
                    result[i] = nextChar();
                }
                cursor.count();
                return CharList.of(result);
            }
        });
    }

    /**
     * Returns a stream of the array elements in row order or column order.
     * Pads shorter rows to the length of the longest row using {@code valueForAlignment}.
     * A {@code null} array produces an empty stream. A {@code null} row receives only padding.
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
     * <p>The width is fixed at this call. A single row is bound immediately. A direct skip or count
     * after construction takes constant time in either traversal order.
     *
     * @param a the two-dimensional array to flatten
     * @param valueForAlignment the value to use for missing positions in shorter rows
     * @param vertically {@code true} to read column by column, {@code false} to read row by row
     * @return a stream of the flattened elements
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

        final PaddedCursor<char[]> cursor = new PaddedCursor<>(a, vertically);
        if (!cursor.hasNext()) {
            return empty();
        }

        return of(new CharIteratorEx() {
            @Override
            public boolean hasNext() {
                return cursor.hasNext();
            }

            @Override
            public char nextChar() {
                final char[] row = cursor.nextRow();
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
            public CharList toList() {
                if (!cursor.hasNext()) {
                    return new CharList();
                }

                final char[] result = new char[checkedArraySize(cursor.remaining)];
                if (!vertically) {
                    cursor.copyRows(result, valueForAlignment == 0 ? null : (from, to) -> Arrays.fill(result, from, to, valueForAlignment));
                } else {
                    for (int i = 0; i < result.length; i++) {
                        result[i] = nextChar();
                    }
                }
                cursor.count();
                return CharList.of(result);
            }
        });
    }

    /**
     * Returns a stream of the elements of the three-dimensional array in nested index order.
     * A {@code null} array produces an empty stream. Null subarrays at any level are treated as empty.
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
     * @param a the three-dimensional array to flatten
     * @return a stream of the flattened elements
     * @see #flatten(char[][])
     * @see #flatten(char[][], boolean)
     */
    public static CharStream flatten(final char[][][] a) {
        return N.isEmpty(a) ? empty() : Stream.of(a).flatMapToChar(flattMapper);
    }

    /**
     * Returns a sequential stream starting at {@code startInclusive} with a step of {@code 1}.
     * The stream stops before {@code endExclusive}.
     * The stream is empty if {@code startInclusive >= endExclusive}.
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
     * <p>This range is already sorted. Direct calls to {@link #sum()}, {@link #average()},
     * {@link #summaryStatistics()} and {@link #kthLargest(int)} take constant time.
     *
     * @param startInclusive the first value of a nonempty range
     * @param endExclusive the exclusive end of the range
     * @return a stream of values in the specified range
     * @see #range(char, char, int)
     * @see #rangeClosed(char, char)
     * @see IntStream#range(int, int)
     */
    public static CharStream range(final char startInclusive, final char endExclusive) {
        return range(startInclusive, endExclusive, 1);
    }

    /**
     * Returns a sequential stream starting at {@code startInclusive} with a step of {@code by}.
     * The stream stops before {@code endExclusive}.
     * A step pointing away from the end produces an empty stream.
     * Equal bounds produce an empty stream.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharStream.range('a', 'f', 2).toArray();   // returns ['a', 'c', 'e']
     * CharStream.range('z', 'u', -2).toArray();  // returns ['z', 'x', 'v']
     * CharStream.range('a', 'f', -1).toArray();  // returns [] (step direction does not match the range)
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
    public static CharStream range(final char startInclusive, final char endExclusive, final int by) throws IllegalArgumentException {
        if (by == 0) {
            throw new IllegalArgumentException("'by' cannot be zero");
        }

        if (endExclusive == startInclusive || (endExclusive > startInclusive) != (by > 0)) {
            return empty();
        }

        // Signed division handles Integer.MIN_VALUE without negating it.
        final int span = endExclusive - startInclusive;
        final int count = span / by + (span % by == 0 ? 0 : 1);
        return new IteratorCharStream(new RangeIterator(startInclusive, by, count), by > 0, null);
    }

    /**
     * Returns a sequential stream starting at {@code startInclusive} with a step of {@code 1}.
     * The stream includes {@code endInclusive} if a step lands on it.
     * The stream is empty if {@code startInclusive > endInclusive}.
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
     * <p>This range is already sorted. Direct calls to {@link #sum()}, {@link #average()},
     * {@link #summaryStatistics()} and {@link #kthLargest(int)} take constant time.
     *
     * @param startInclusive the first value of a nonempty range
     * @param endInclusive the inclusive end of the range
     * @return a stream of values in the specified range
     * @see #rangeClosed(char, char, int)
     * @see #range(char, char)
     * @see IntStream#rangeClosed(int, int)
     */
    public static CharStream rangeClosed(final char startInclusive, final char endInclusive) {
        return rangeClosed(startInclusive, endInclusive, 1);
    }

    /**
     * Returns a sequential stream starting at {@code startInclusive} with a step of {@code by}.
     * The stream includes {@code endInclusive} if a step lands on it.
     * A step pointing away from the end produces an empty stream.
     * Equal bounds produce one element.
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
     * <p>An ascending range is already sorted. Direct calls to {@link #sum()}, {@link #average()},
     * {@link #summaryStatistics()} and {@link #kthLargest(int)} take constant time in either direction.
     *
     * @param startInclusive the first value of a nonempty range
     * @param endInclusive the inclusive end of the range
     * @param by the nonzero step between successive values, positive for ascending ranges and negative for descending ranges
     * @return a stream of values in the specified range
     * @throws IllegalArgumentException if {@code by} is zero
     * @see #rangeClosed(char, char)
     * @see #range(char, char, int)
     */
    public static CharStream rangeClosed(final char startInclusive, final char endInclusive, final int by) throws IllegalArgumentException {
        if (by == 0) {
            throw new IllegalArgumentException("'by' cannot be zero");
        }

        if (endInclusive == startInclusive) {
            return new ArrayCharStream(new char[] { startInclusive }, true, null); // one element: trivially sorted
        } else if ((endInclusive > startInclusive) != (by > 0)) {
            return empty();
        }

        final int count = (endInclusive - startInclusive) / by + 1;
        return new IteratorCharStream(new RangeIterator(startInclusive, by, count), by > 0, null);
    }

    // Only the direct range cursor qualifies. An intermediate operation may need to
    // invoke a user callback for each value even when the endpoints are known.
    static final class RangeIterator extends CharIteratorEx implements PrimitiveSeries<Character> {
        private final int by;
        private int next;
        private int remaining;

        private RangeIterator(final int start, final int by, final int count) {
            next = start;
            this.by = by;
            remaining = count;
        }

        @Override
        public Character boxedAt(final long index) {
            return rawAt(index);
        }

        char rawAt(final long index) {
            return (char) (next + index * by);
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
        public char nextChar() throws NoSuchElementException {
            if (remaining == 0) {
                throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
            }

            final char value = (char) next;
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
            // Twice the series sum can exceed int even though the final sum always fits.
            final long size = count();
            return size * (2L * next + (size - 1) * by) / 2;
        }

        CharSummaryStatistics drainStatistics() {
            if (remaining == 0) {
                return new CharSummaryStatistics();
            }

            final int size = remaining;
            final char first = (char) next;
            final char last = (char) (next + (size - 1) * by);
            return new CharSummaryStatistics(size, by > 0 ? first : last, by > 0 ? last : first, drainSum());
        }

        @Override
        public char[] toArray() {
            final char[] result = new char[remaining];
            int value = next;
            for (int i = 0; i < result.length; i++, value += by) {
                result[i] = (char) value;
            }

            remaining = 0;
            return result;
        }

        @Override
        public CharList toList() {
            return remaining == 0 ? new CharList() : CharList.of(toArray());
        }
    }

    /**
     * Returns a stream containing {@code n} copies of {@code element}.
     * A count of zero produces an empty stream.
     *
     * <p>{@code n} may exceed {@code Integer.MAX_VALUE}: traversal, {@code skip}, {@code limit} and {@code count()} handle
     * that exactly, but {@code toArray()} and {@code toCharList()} throw {@link IllegalStateException} up front, without
     * allocating, when more than {@code Integer.MAX_VALUE - 8} (the maximum array size) elements remain.
     *
     * <p>On the returned sequential stream, {@link #sum()} and {@link #average()} take constant time, even for large counts.</p>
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
     * <p>On this source, {@code min()}, {@code max()}, {@code last()}, {@code kthLargest(k)}, {@code distinct()}, {@code toSet()}
     * and {@code toMultiset()} take constant time and space. If more than {@link Integer#MAX_VALUE} elements
     * remain, {@code toMultiset()} consumes the first excess element and throws {@link IllegalArgumentException}.</p>
     *
     * @param element the element to repeat
     * @param n the number of copies, which must be nonnegative
     * @return a stream containing {@code n} copies of {@code element}
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    public static CharStream repeat(final char element, final long n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return empty();
        } else if (n < 10) {
            return new ArrayCharStream(Array.repeat(element, (int) n), true, null);
        }

        class RepeatIterator extends CharIteratorEx implements RepeatedIntegral, RepeatedPrimitive<Character> {
            private long cnt = n;

            @Override
            RepeatedPrimitive<Character> repeatedSource() {
                return this;
            }

            @Override
            public Character boxedAt(final long index) {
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
            public char nextChar() throws NoSuchElementException {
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
        }

        return new IteratorCharStream(new RepeatIterator(), true, null);
    }

    /**
     * Returns an infinite stream of uniformly distributed pseudorandom {@code char} values
     * over the full range of the type. The source uses {@link java.util.concurrent.ThreadLocalRandom}.
     * The range includes surrogate code units, so the result may contain unpaired surrogates.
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
     * @return an infinite stream of pseudorandom {@code char} values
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
     * @param hasNext a supplier that determines whether to produce another element
     * @param next the supplier of successive elements
     * @return a stream of the generated elements
     * @throws IllegalArgumentException if {@code hasNext} or {@code next} is {@code null}.
     * @see Stream#iterate(BooleanSupplier, Supplier)
     */
    public static CharStream iterate(final BooleanSupplier hasNext, final CharSupplier next) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(next, cs.next);

        return of(CharIterator.generate(hasNext, next));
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
     * @param hasNext a supplier that determines whether to produce another element
     * @param f a function that computes the next candidate from the preceding value
     * @return a stream of the generated elements
     * @throws IllegalArgumentException if {@code hasNext} or {@code f} is {@code null}.
     * @see Stream#iterate(Object, BooleanSupplier, UnaryOperator)
     */
    public static CharStream iterate(final char init, final BooleanSupplier hasNext, final CharUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(f, cs.f);

        return of(CharIterator.generate(hasNext, new CharSupplier() {
            private char value = init;
            private boolean first = true;

            @Override
            public char getAsChar() {
                if (first) {
                    first = false;
                } else {
                    value = f.applyAsChar(value);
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
     * @param hasNext a predicate that tests each candidate before it is emitted
     * @param f a function that computes the next candidate from the preceding value
     * @return a stream of the generated elements
     * @throws IllegalArgumentException if {@code hasNext} or {@code f} is {@code null}.
     * @see Stream#iterate(Object, Predicate, UnaryOperator)
     */
    public static CharStream iterate(final char init, final CharPredicate hasNext, final CharUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(hasNext, cs.hasNext);
        N.checkArgNotNull(f, cs.f);

        final class ConditionalIterator extends CharIteratorEx {
            private CharPredicate condition;
            private CharUnaryOperator step;
            private char candidate;
            private byte state = UNTESTED;

            ConditionalIterator(final char seed, final CharPredicate condition, final CharUnaryOperator step) {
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
                        candidate = step.applyAsChar(candidate);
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
            public char nextChar() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                state = UNBUFFERED;
                return candidate;
            }
        }

        return new IteratorCharStream(new ConditionalIterator(init, hasNext, f));
    }

    /**
     * Returns an infinite stream starting with {@code init}. Each subsequent element is
     * the result of applying {@code f} to the preceding element.
     *
     * <p>Calling this iterator's {@code nextChar()} from {@code f} throws {@link IllegalStateException}.</p>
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
     * @param f a function that computes the next candidate from the preceding value
     * @return an infinite stream of the generated elements
     * @throws IllegalArgumentException if {@code f} is {@code null}
     * @see Stream#iterate(Object, UnaryOperator)
     */
    public static CharStream iterate(final char init, final CharUnaryOperator f) throws IllegalArgumentException {
        N.checkArgNotNull(f, cs.f);

        return new IteratorCharStream(new CharIteratorEx() {
            private char cur = init;
            // The seed is already available. Only later reads need a call to the step function.
            private byte state = BUFFERED;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public char nextChar() {
                if (state == UNBUFFERED) {
                    state = SELECTING;
                    try {
                        cur = f.applyAsChar(cur);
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
     * // Generate constant characters
     * CharStream.generate(() -> 'x')
     *     .limit(5)
     *     .forEach(System.out::print);   // prints xxxxx
     *
     * // Generate random characters using supplier
     * Random random = new Random();
     * CharStream.generate(() -> (char) ('a' + random.nextInt(26)))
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
     * @param s the supplier of successive elements
     * @return an infinite stream of the supplied elements
     * @throws IllegalArgumentException if {@code s} is {@code null}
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
     * Returns a stream that traverses the supplied arrays in order, one at a time.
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
     * @param a the arrays of chars to concatenate; a {@code null} array is treated as empty.
     *        The arrays are not copied. Each row is selected when traversal reaches it.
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

        // A constructor argument avoids retaining the caller's outer array in a synthetic
        // field. Once the last row is selected, only that row is needed.
        final class Rows extends CharIteratorEx {
            private char[][] rows;
            private char[] current;
            private int next;
            private int cursor;
            private int length;

            Rows(final char[][] rows) {
                this.rows = rows;
            }

            @Override
            public boolean hasNext() {
                return cursor < length || nextRow();
            }

            private boolean nextRow() {
                while (rows != null) {
                    final char[] row = rows[next++];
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
            public char nextChar() throws NoSuchElementException {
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
            public char[] toArray() {
                final long total = remainingCount();
                if (total > Integer.MAX_VALUE - 8) {
                    throw new IllegalStateException("Cannot create array larger than MAX_ARRAY_SIZE: " + total);
                }

                final char[] result = total == 0 ? N.EMPTY_CHAR_ARRAY : new char[(int) total];
                int pos = length - cursor;

                if (pos > 0) {
                    System.arraycopy(current, cursor, result, 0, pos);
                }

                if (rows != null) {
                    for (int i = next; i < rows.length; i++) {
                        final char[] row = rows[i];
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
            public CharList toList() {
                return CharList.of(toArray());
            }
        }

        return of(new Rows(a));
    }

    /**
     * Returns a stream that traverses the supplied iterators in order, one at a time.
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
     * Returns a stream that traverses the supplied streams in order, one at a time.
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
     * Returns a stream that traverses the supplied arrays in order, one at a time.
     * The arrays are processed in the order they appear in the list.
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

        final List<?> copies = InternalUtil.copiesList(c);
        if (copies != null) {
            final Object row = copies.getFirst();
            if (row == null) {
                return empty();
            }
            if (row instanceof char[] values) {
                if (values.length == 0) {
                    return empty();
                }

                return new IteratorCharStream(new ArrayCharStream.ArrayCycleIterator(values, 0, values.length, copies.size()));
            }
        }

        final ArrayChunks<char[]> chunks = new ArrayChunks<>(c, a -> a.length);

        return of(new CharIteratorEx() {
            @Override
            public boolean hasNext() {
                return chunks.hasNext();
            }

            @Override
            public char nextChar() throws NoSuchElementException {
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
            public CharList toList() {
                if (!chunks.hasNext()) {
                    return new CharList();
                }

                final int size = chunks.stableSize();
                if (size >= 0) {
                    final char[] result = new char[size];
                    int offset = chunks.current.length - chunks.cursor;
                    System.arraycopy(chunks.current, chunks.cursor, result, 0, offset);
                    chunks.discardRow();

                    for (char[] next = chunks.nextRow(); next != null; next = chunks.nextRow()) {
                        if (next.length == 1) {
                            result[offset++] = next[0];
                        } else {
                            System.arraycopy(next, 0, result, offset, next.length);
                            offset += next.length;
                        }
                    }

                    return CharList.of(result);
                }

                final CharList values = CharList.of(Arrays.copyOfRange(chunks.current, chunks.cursor, chunks.current.length));
                chunks.discardRow();

                for (char[] next = chunks.nextRow(); next != null; next = chunks.nextRow()) {
                    checkedArraySize((long) values.size() + next.length);
                    values.addAll(next);
                }

                return values;
            }
        });
    }

    /**
     * Returns a stream that traverses the supplied streams in order, one at a time.
     * The streams are processed in the order they appear in the collection.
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

        final ConcatSources<CharStream> sources = new ConcatSources<>(streams);
        final class ConcatIterator extends CharIteratorEx implements Concatenated {
            private ConcatCursor<CharStream, CharIteratorEx> owner;

            ConcatIterator(final ConcatSources<CharStream> inputs) {
                owner = new ConcatCursor<>(inputs, CharStream::iteratorForPipeline);
            }

            @Override
            public ConcatCursor<?, ?> cursor() {
                return owner;
            }

            @Override
            public boolean hasNext() {
                final ConcatCursor<CharStream, CharIteratorEx> state = owner;
                return state != null && state.hasNext();
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                final ConcatCursor<CharStream, CharIteratorEx> state = owner;
                if (state == null) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }
                return state.nextInput().input.nextChar();
            }

            @Override
            public long count() {
                final ConcatCursor<CharStream, CharIteratorEx> state = owner;
                long result = 0;
                while (state != null && state.hasNext()) {
                    final ConcatCursor<CharStream, CharIteratorEx> leaf = state.nextInput();
                    // A known size allows bulk counting without omitting any source callbacks.
                    if (leaf.input.remainingForCount() >= 0) {
                        result = Math.addExact(result, leaf.input.count());
                    } else {
                        leaf.input.nextChar();
                        result = Math.incrementExact(result);
                    }
                }
                return result;
            }

            @Override
            public CharList toList() {
                final ConcatCursor<CharStream, CharIteratorEx> state = owner;
                CharList result = null;
                while (state != null && state.hasNext()) {
                    final ConcatCursor<CharStream, CharIteratorEx> leaf = state.nextInput();

                    if (leaf.source instanceof ArrayCharStream) {
                        final char[] part = leaf.input.toArray();
                        if (result == null) {
                            result = CharList.of(part);
                        } else {
                            result.addAll(part);
                        }
                    } else {
                        if (result == null) {
                            result = new CharList();
                        }
                        result.add(leaf.input.nextChar());
                    }
                }
                return result == null ? new CharList() : result;
            }

            @Override
            public void closeResource() {
                // Detach the whole path. A buffered producer may still hold its local cursor.
                final ConcatCursor<CharStream, CharIteratorEx> state = owner;
                if (state != null) {
                    state.closed = true;
                    owner = null;
                }
            }
        }

        final ConcatIterator concatIter = new ConcatIterator(sources);
        return new IteratorCharStream(concatIter).onClose(concatIter::closeResource).onClose(newCloseHandler(sources));
    }

    /**
     * Returns a stream that traverses the supplied iterators in order, one at a time.
     * The iterators are processed in the order they appear in the collection.
     *
     * <p>The collection's membership and encounter order are snapshotted when this method is called, so later
     * changes to the collection are not seen by the returned stream. Snapshotting does not traverse the supplied
     * iterators or modify the supplied collection.
     * Each occurrence of a repeated iterator continues from the same cursor position.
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

        final BorrowedIterators<CharIterator> inputs = new BorrowedIterators<>(charIterators);
        return new IteratorCharStream(new CharIteratorEx() {
            @Override
            public boolean hasNext() {
                return inputs.hasNext();
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                return inputs.nextInput().nextChar();
            }
        });
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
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
     * @param zipFunction a function that combines the values at each position
     * @return a stream of combined values, or an empty stream if either input array is {@code null} or empty
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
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
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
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
     * @param zipFunction a function that combines the values at each position
     * @return a stream of combined values, or an empty stream if any input array is {@code null} or empty
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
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
     * Combines pairs of {@code char} values in iterator order using {@code zipFunction}.
     * Stops when an input cannot complete the next row. A {@code null} iterator is empty.
     *
     * <p>When the same iterator occurs more than once, its columns draw successive values. A call to
     * {@code hasNext()} may consume an incomplete final group from that iterator. Distinct iterators
     * must advance independently.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharIterator iter1 = CharIterator.of('a', 'b', 'c');
     * CharIterator iter2 = CharIterator.of('x', 'y', 'z');
     * CharStream.zip(iter1, iter2, (x, y) -> (char)(x + y - 'a'))
     *         .toArray();   // returns ['x', 'z', '|']
     * }</pre>
     *
     * <p>When iterating manually, if a later input throws, a retry keeps the values already read for that
     * pair. An exception from the zip function consumes the complete pair.
     * Once any input reports its end, the iterator stops probing all inputs.
     * Recursively probing or reading the result iterator from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first char iterator. Can be {@code null} (treated as empty)
     * @param b the second char iterator. Can be {@code null} (treated as empty)
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see Stream#zip(Iterator, Iterator, BiFunction)
     */
    public static CharStream zip(final CharIterator a, final CharIterator b, final CharBinaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        // Constructor arguments avoid retaining exhausted inputs in synthetic capture fields.
        class ZipIterator extends CharIteratorEx {
            private CharIterator iterA;
            private CharIterator iterB;
            private byte state;
            private byte filled;
            private char valueA;

            ZipIterator(final CharIterator iterA, final CharIterator iterB) {
                final ZipInputs<CharIterator> shared = ZipInputs.aliases(iterA, iterB, null, false, StreamBase::zipCharColumn);
                this.iterA = shared == null ? (iterA == null ? CharIterator.empty() : iterA) : shared.first();
                this.iterB = shared == null ? (iterB == null ? CharIterator.empty() : iterB) : shared.second();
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
            public char nextChar() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final char valueB;
                state = SELECTING;
                try {
                    if (filled == 0) {
                        valueA = iterA.nextChar();
                        filled = 1;
                    }

                    valueB = iterB.nextChar();
                } finally {
                    state = UNBUFFERED;
                }

                // Only input failures leave the tuple pending. A failing zip function consumes it.
                filled = 0;
                return zipFunction.applyAsChar(valueA, valueB);
            }
        }

        return new IteratorCharStream(new ZipIterator(a, b));
    }

    /**
     * Combines triples of {@code char} values in iterator order using {@code zipFunction}.
     * Stops when an input cannot complete the next row. A {@code null} iterator is empty.
     *
     * <p>When the same iterator occurs more than once, its columns draw successive values. A call to
     * {@code hasNext()} may consume an incomplete final group from that iterator. Distinct iterators
     * must advance independently.</p>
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
     * <p>When iterating manually, if a later input throws, a retry keeps the values already read for that
     * triple. An exception from the zip function consumes the complete triple.
     * Once any input reports its end, the iterator stops probing all inputs.
     * Recursively probing or reading the result iterator from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first char iterator. Can be {@code null} (treated as empty)
     * @param b the second char iterator. Can be {@code null} (treated as empty)
     * @param c the third char iterator. Can be {@code null} (treated as empty)
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     */
    public static CharStream zip(final CharIterator a, final CharIterator b, final CharIterator c, final CharTernaryOperator zipFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        // Constructor arguments avoid retaining exhausted inputs in synthetic capture fields.
        class ZipIterator extends CharIteratorEx {
            private CharIterator iterA;
            private CharIterator iterB;
            private CharIterator iterC;
            private byte state;
            private byte filled;
            private char valueA;
            private char valueB;

            ZipIterator(final CharIterator iterA, final CharIterator iterB, final CharIterator iterC) {
                final ZipInputs<CharIterator> shared = iterA == null || iterB == null || iterC == null ? null
                        : ZipInputs.aliases(iterA, iterB, iterC, false, StreamBase::zipCharColumn);
                this.iterA = shared == null ? (iterA == null ? CharIterator.empty() : iterA) : shared.first();
                this.iterB = shared == null ? (iterB == null ? CharIterator.empty() : iterB) : shared.second();
                this.iterC = shared == null ? (iterC == null ? CharIterator.empty() : iterC) : shared.third();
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
            public char nextChar() throws NoSuchElementException {
                if (state != BUFFERED && !hasNext()) {
                    throw new NoSuchElementException(ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final char valueC;
                state = SELECTING;
                try {
                    if (filled == 0) {
                        valueA = iterA.nextChar();
                        filled = 1;
                    }

                    if (filled == 1) {
                        valueB = iterB.nextChar();
                        filled = 2;
                    }

                    valueC = iterC.nextChar();
                } finally {
                    state = UNBUFFERED;
                }

                // Only input failures leave the tuple pending. A failing zip function consumes it.
                filled = 0;
                return zipFunction.applyAsChar(valueA, valueB, valueC);
            }
        }

        return new IteratorCharStream(new ZipIterator(a, b, c));
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
     * Closing the result closes the input streams.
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
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @throws IllegalStateException if {@code a} or {@code b} is already closed
     * @see Stream#zip(Stream, Stream, BiFunction)
     */
    public static CharStream zip(final CharStream a, final CharStream b, final CharBinaryOperator zipFunction)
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
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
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
     * Combines elements at corresponding positions using {@code zipFunction}.
     * The result ends as soon as any input is exhausted.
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
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @throws NullPointerException if {@code zipFunction} returns {@code null} (thrown lazily, when that element is reached).
     * @throws IllegalStateException if there are more than {@code Integer.MAX_VALUE - 8} columns or any stream in {@code streams} is already closed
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
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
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
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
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
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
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
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param valueForNoneC the default value after {@code c} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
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
     * Combines pairs of {@code char} values in iterator order using {@code zipFunction}.
     * Uses each column's default for missing values until all inputs end. A {@code null} iterator is empty.
     *
     * <p>Repeated columns draw successive values from the same iterator and share its first end signal.
     * Distinct iterators must advance independently.</p>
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
     * so no element is lost and the later pairs are not shifted. Once an input reports its end, it is detached
     * and not probed again while the remaining input drains. Recursively probing or reading the result iterator
     * from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first char iterator, may be {@code null} (treated as empty)
     * @param b the second char iterator, may be {@code null} (treated as empty)
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     * @see Stream#zip(Iterator, Iterator, Object, Object, BiFunction)
     */
    public static CharStream zip(final CharIterator a, final CharIterator b, final char valueForNoneA, final char valueForNoneB,
            final CharBinaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        // Constructor parameters avoid hidden captures that would retain each input after its field is cleared.
        class ZipIterator extends CharIteratorEx {
            private CharIterator iterA;
            private CharIterator iterB;
            private boolean reading;

            ZipIterator(final CharIterator iterA, final CharIterator iterB) {
                final ZipInputs<CharIterator> shared = ZipInputs.aliases(iterA, iterB, null, true, StreamBase::zipCharColumn);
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
            public char nextChar() throws NoSuchElementException {
                checkSelection(reading);
                final char nextA;
                final char nextB;

                // Only a successfully read input needs to be replayed after a later failure.
                reading = true;
                try {
                    nextA = hasA() ? iterA.nextChar() : valueForNoneA;

                    try {
                        nextB = hasB() ? iterB.nextChar() : valueForNoneB;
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

                return zipFunction.applyAsChar(nextA, nextB);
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
        }

        return new IteratorCharStream(new ZipIterator(a, b));
    }

    /**
     * Combines triples of {@code char} values in iterator order using {@code zipFunction}.
     * Uses each column's default for missing values until all inputs end. A {@code null} iterator is empty.
     *
     * <p>Repeated columns draw successive values from the same iterator and share its first end signal.
     * Distinct iterators must advance independently.</p>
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
     * on, so no element is lost and the later triples are not shifted. Once an input reports its end, it is detached
     * and not probed again while the remaining inputs drain. Recursively probing or reading the result iterator
     * from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first char iterator, may be {@code null} (treated as empty)
     * @param b the second char iterator, may be {@code null} (treated as empty)
     * @param c the third char iterator, may be {@code null} (treated as empty)
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param valueForNoneC the default value after {@code c} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
     */
    public static CharStream zip(final CharIterator a, final CharIterator b, final CharIterator c, final char valueForNoneA, final char valueForNoneB,
            final char valueForNoneC, final CharTernaryOperator zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        // Constructor parameters avoid hidden captures that would retain each input after its field is cleared.
        class ZipIterator extends CharIteratorEx {
            private CharIterator iterA;
            private CharIterator iterB;
            private CharIterator iterC;
            private boolean reading;

            ZipIterator(final CharIterator iterA, final CharIterator iterB, final CharIterator iterC) {
                final ZipInputs<CharIterator> shared = ZipInputs.aliases(iterA, iterB, iterC, true, StreamBase::zipCharColumn);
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
            public char nextChar() throws NoSuchElementException {
                checkSelection(reading);
                final char nextA;
                final char nextB;
                final char nextC;

                // Only a successfully read input needs to be replayed after a later failure.
                reading = true;
                try {
                    nextA = hasA() ? iterA.nextChar() : valueForNoneA;

                    try {
                        nextB = hasB() ? iterB.nextChar() : valueForNoneB;
                    } catch (final Throwable e) { // NOSONAR
                        if (iterA != null) {
                            pushBackA(nextA);
                        }
                        throw e;
                    }

                    try {
                        nextC = hasC() ? iterC.nextChar() : valueForNoneC;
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

                return zipFunction.applyAsChar(nextA, nextB, nextC);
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
        }

        return new IteratorCharStream(new ZipIterator(a, b, c));
    }

    /**
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
     * Closing the result closes the input streams.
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
     * so no element is lost and the later pairs are not shifted. Once an input reports its end, it is detached
     * and not probed again while the remaining input drains. Recursively probing or reading the result iterator
     * from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first char stream ({@code null} is treated as an empty stream)
     * @param b the second char stream ({@code null} is treated as an empty stream)
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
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
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
     * Closing the result closes the input streams.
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
     * on, so no element is lost and the later triples are not shifted. Once an input reports its end, it is detached
     * and not probed again while the remaining inputs drain. Recursively probing or reading the result iterator
     * from an input throws {@link IllegalStateException}.</p>
     *
     * @param a the first char stream ({@code null} is treated as an empty stream)
     * @param b the second char stream ({@code null} is treated as an empty stream)
     * @param c the third char stream ({@code null} is treated as an empty stream)
     * @param valueForNoneA the default value after {@code a} is exhausted
     * @param valueForNoneB the default value after {@code b} is exhausted
     * @param valueForNoneC the default value after {@code c} is exhausted
     * @param zipFunction a function that combines the values at each position
     * @return a stream of the combined values
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}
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
     * Combines elements at corresponding positions using {@code zipFunction}.
     * When an input is exhausted, its default value fills the remaining positions.
     * The result ends when all inputs are exhausted.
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
     * @throws IllegalStateException if there are more than {@code Integer.MAX_VALUE - 8} columns or any stream in {@code streams} is already closed
     *         (the streams that precede it in the collection are closed as well; the ones after it are left untouched)
     * @see Stream#zip(Collection, char[], CharNFunction)
     */
    public static CharStream zip(final Collection<? extends CharStream> streams, final char[] valuesForNone, final CharNFunction<Character> zipFunction)
            throws IllegalArgumentException, NullPointerException, IllegalStateException {
        //noinspection resource
        return Stream.zip(streams, valuesForNone, zipFunction).mapToChar(UNBOX_ZIP_RESULT);
    }

    /**
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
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
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a CharStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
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

            @Override
            public long count() {
                long result = 0;
                while (cursorA < lenA && cursorB < lenB) {
                    nextChar();
                    result++;
                }

                // No selector runs on the remaining suffix. Use the current cursors after any nested reads.
                result += lenA - cursorA;
                result += lenB - cursorB;
                cursorA = lenA;
                cursorB = lenB;
                return result;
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
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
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
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a CharStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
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
     * // Merge two CharIterators with sorted data
     * CharIterator iter1 = CharIterator.of('a', 'c', 'e');
     * CharIterator iter2 = CharIterator.of('b', 'd', 'f');
     * CharStream.merge(iter1, iter2, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
     *     .forEach(System.out::print);   // prints abcdef
     * }</pre>
     *
     * @param a the first CharIterator ({@code null} is treated as empty)
     * @param b the second CharIterator ({@code null} is treated as empty)
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a CharStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Iterator, Iterator, BiFunction)
     */
    public static CharStream merge(final CharIterator a, final CharIterator b, final CharBiFunction<MergeResult> nextSelector) throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        return new IteratorCharStream(new MergeIterator(a, b, nextSelector));
    }

    private static final class MergeIterator extends CharIteratorEx {
        private CharIterator iterA;
        private CharIterator iterB;
        private CharBiFunction<MergeResult> selector;
        private char nextA;
        private char nextB;
        private boolean hasNextA;
        private boolean hasNextB;
        private boolean reading;

        MergeIterator(final CharIterator iterA, final CharIterator iterB, final CharBiFunction<MergeResult> selector) {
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
        public char nextChar() throws NoSuchElementException {
            // Mark each head pending before probing the other input. A failed comparison
            // retries both heads, and a recursive read cannot take the selected one twice.
            checkSelection(reading);
            reading = true;
            try {
                if (!hasNextA && availableA()) {
                    nextA = iterA.nextChar();
                    hasNextA = true;
                }
                if (!hasNextB && availableB()) {
                    nextB = iterB.nextChar();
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
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a CharStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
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
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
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
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a CharStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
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
     * Merges the inputs by applying {@code nextSelector} to pairs of pending elements.
     * The selected element is emitted and the other remains available for the next
     * comparison. When one input ends, the remaining elements of the other are emitted.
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
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a CharStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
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
     * @param nextSelector a function that chooses which of two pending elements to emit next
     * @return a CharStream containing the merged elements
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}
     * @throws IllegalStateException if {@code streams} contains more than one stream and any of them is already closed
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see Stream#merge(Collection, BiFunction)
     */
    public static CharStream merge(final Collection<? extends CharStream> streams, final CharBiFunction<MergeResult> nextSelector)
            throws IllegalArgumentException, IllegalStateException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        final CharStream result = StreamBase.<CharStream> mergeBalanced(streams, (left, right) -> merge(left, right, nextSelector));
        return result == null ? empty() : result;
    }

    /**
     * Provides access to the static factories of {@link CharStream} through the name
     * {@code CharStreamEx}, for example {@code CharStreamEx.empty()}. This class declares
     * no additional operations. Its private constructor prevents external subclassing.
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
