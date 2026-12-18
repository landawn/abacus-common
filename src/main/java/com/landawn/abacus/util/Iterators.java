/*
 * Copyright (c) 2017, Haiyang Li.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.landawn.abacus.util;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.exception.UncheckedInterruptedException;
import com.landawn.abacus.logging.Logger;
import com.landawn.abacus.logging.LoggerFactory;
import com.landawn.abacus.util.u.Nullable;
import com.landawn.abacus.util.function.TriFunction;
import com.landawn.abacus.util.stream.IteratorEx;
import com.landawn.abacus.util.stream.ObjIteratorEx;
import com.landawn.abacus.util.stream.Stream;

import lombok.Builder;
import lombok.Value;
import lombok.experimental.Accessors;

/**
 * Adapters and terminal operations for single-use iterators. Most adapters pull elements on demand.
 * {@code elementAt}, {@code frequency}, {@code count}, {@code indexOf}, {@code equalsInOrder},
 * {@code advance} and {@code forEach} consume the input immediately.
 *
 * <pre>{@code
 * Iterator<String> words = Arrays.asList("hello", "world", "java").iterator();
 * ObjIterator<String> longWords = Iterators.filter(words, s -> s.length() > 4);
 * ObjIterator<Integer> lengths = Iterators.map(longWords, String::length);
 * List<Integer> result = lengths.toList();  // [5, 5]
 * }</pre>
 *
 * <p>Most {@link Iterable} overloads request an iterator immediately. Concatenation obtains each
 * source iterator in turn. Repetition and cycling may also probe the source for emptiness during
 * construction. Distinct operations can retain every distinct key, and cycling a single-use
 * source for multiple rounds caches its elements.</p>
 *
 * <p>Bulk reads through {@link #filter(Iterator, Predicate)}, {@link #distinctBy(Iterator, Function)}
 * and {@link #map(Iterator, Function)} advance the source before invoking each callback. If a
 * predicate, key extractor or mapper throws, the next read continues after that input.</p>
 *
 * <p>In filters, distinct iterators, {@code takeWhile}, {@code takeWhileInclusive}, {@code dropWhile}
 * and {@code skipUntil}, recursively reading the view while it decides whether to accept an element
 * throws {@link IllegalStateException}. A merge selector or comparator may check for buffered
 * elements with {@code hasNext()}, but attempting to take another element from that merge while
 * choosing between its heads throws {@code IllegalStateException}. Sources must not traverse
 * their own merge, repetition or cycle recursively. Downstream actions may read another element
 * once the current value has been committed.</p>
 *
 * <p>Directly nested concatenations share their input positions and are traversed iteratively.
 * Even a deeply nested chain can be read without a recursive call per level. A live iterator in the
 * final position can report more elements after an empty check. Traversal throws
 * {@link IllegalStateException} if a lazy source leads back to a concatenation already being visited.</p>
 *
 * <p>Use each returned iterator from one thread at a time. The {@code forEach} overloads accepting
 * {@link IterateOptions} coordinate concurrent processing internally. With multiple readers,
 * offsets and limits apply in delivery order, which may vary between runs. For a source bound to
 * the calling thread, leave both thread counts at zero. Callers retain responsibility for closing
 * underlying resources such as streams and readers.</p>
 *
 * <p>This class includes code adapted from Apache Commons Lang, Google Guava and other open source
 * projects under the Apache License 2.0.</p>
 *
 * @see com.landawn.abacus.util.Iterables
 * @see com.landawn.abacus.util.ObjIterator
 * @see com.landawn.abacus.util.N
 * @see com.landawn.abacus.util.stream.Stream
 * @see com.landawn.abacus.util.Enumerations
 * @see com.landawn.abacus.util.Array
 * @see com.landawn.abacus.util.Maps
 * @see com.landawn.abacus.util.Strings
 * @see com.landawn.abacus.util.Numbers
 * @see com.landawn.abacus.util.u.Nullable
 * @see java.util.Iterator
 * @see java.util.stream.Stream
 * @see java.lang.Iterable
 */
public final class Iterators {

    // LoggerFactory caches by name. Basic iterator operations do not need a logging backend.
    private static Logger logger() {
        return LoggerFactory.getLogger(Iterators.class);
    }

    /**
     * How long the parallel {@code forEach} waits for its workers to stop after the calling thread has been
     * interrupted, before it closes the source and rethrows. Bounded so that a consumer which ignores
     * interruption cannot pin the caller here indefinitely.
     */
    private static final long CANCELLATION_TIMEOUT_IN_MILLIS = 1000;

    private Iterators() {
        // Utility class.
    }

    /**
     * Retrieves the element at the specified position in the given iterator.
     * Consumes the requested element and all preceding elements, using {@link #advance(Iterator, long)}
     * to skip whole batches when supported. A selected {@code null} is present in the returned
     * {@code Nullable}. An index beyond the remaining elements exhausts the iterator and returns
     * {@code Nullable.empty()}.
     *
     * <p><b>Note:</b> this is the lenient counterpart of {@link N#getElement(Iterator, long) N.getElement}, which performs the same
     * positional access but throws {@code IndexOutOfBoundsException} when the index is out of bounds.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("A", "B", "C", "D").iterator();
     * Nullable<String> result = Iterators.elementAt(iter, 2);
     * // result.get() => "C"
     *
     * Iterator<Integer> iter2 = Arrays.asList(1, 2, 3).iterator();
     * Nullable<Integer> result2 = Iterators.elementAt(iter2, 10);
     * // result2.isPresent() => false
     * }</pre>
     *
     * @param <T> the type of elements in the iterator.
     * @param iterator the iterator from which to retrieve the element, or {@code null} to return {@code Nullable.empty()}.
     * @param index the position in the iterator of the element to be returned. Indexing starts from 0.
     * @return a {@code Nullable} containing the element at the specified position in the iterator, or {@code Nullable.empty()} if the index is out of bounds.
     * @throws IllegalArgumentException if {@code index} is negative.
     * @see N#getElement(Iterator, long) N.getElement(Iterator, long)
     */
    public static <T> Nullable<T> elementAt(final Iterator<? extends T> iterator, final long index) throws IllegalArgumentException {
        N.checkArgNotNegative(index, cs.index);

        if (iterator == null || advance(iterator, index) != index) {
            return Nullable.empty();
        }

        return iterator.hasNext() ? Nullable.of(iterator.next()) : Nullable.empty();
    }

    /**
     * Counts the occurrences of a specific value in the given iterator.
     *
     * <p><b>Note:</b> {@code frequency()} counts occurrences of a specific <b>value</b> using equality comparison,
     * while {@link #count(Iterator, Predicate)} counts elements matching a <b>predicate</b>.
     * Use {@code frequency()} when you know the exact value to search for;
     * use {@code count()} when you need a custom matching condition.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("A", "B", "A", "C", "A").iterator();
     * long count = Iterators.frequency(iter, "A");
     * // count => 3
     *
     * Iterator<Integer> iter2 = Arrays.asList(1, null, 2, null, 3).iterator();
     * long nullCount = Iterators.frequency(iter2, null);
     * // nullCount => 2
     * }</pre>
     *
     * <p><b>Comparison:</b> elements are compared with {@link java.util.Objects#equals(Object, Object)}, so array
     * elements are matched by <i>identity</i>, not by content:
     * {@code Iterators.frequency(ObjIterator.of(new int[][] { { 1, 2 } }), new int[] { 1, 2 })} returns {@code 0},
     * while passing the <i>same</i> {@code int[]} reference as both the element and {@code valueToFind} returns
     * {@code 1}. Use {@link N#deepEquals(Object, Object) N.deepEquals} through {@link #count(Iterator, Predicate)} when
     * array contents should match.</p>
     *
     * <p>For an unmodified repeated-value iterator, one comparison determines the count for the whole remaining run.</p>
     *
     * @param iterator the iterator to be searched, or {@code null} to return {@code 0}.
     * @param valueToFind the value to count occurrences of, or {@code null} to count {@code null} occurrences.
     * @return the number of occurrences of the value in the iterator, or {@code 0} if {@code iterator} is {@code null}.
     * @throws ArithmeticException if more than {@link Long#MAX_VALUE} values match.
     * @see N#frequency(Iterator, Object)
     * @see #count(Iterator, Predicate)
     */
    public static long frequency(final Iterator<?> iterator, final Object valueToFind) {
        if (iterator == null || !iterator.hasNext()) {
            return 0;
        }

        // hasNext() resolves pending offsets. Only callback-free cursors that repeat the same
        // reference and can advance exactly in one step advertise a repeated batch.
        if (iterator instanceof ImmutableIterator<?> source) {
            final long size = source.repeatedBatchSize();

            if (size > 1) {
                final Object first = iterator.next();
                final boolean match = valueToFind == null ? first == null : N.equals(first, valueToFind);
                // equals can consume another value, or rewind a bidirectional cursor.
                final long following = source.advanceBatch(Long.MAX_VALUE);
                return match ? following + 1 : 0;
            } else if (size < 0 && source.fixedBatchSize() < 0) {
                return frequencyOfRuns(source, valueToFind);
            }
        }

        long occurrences = 0;

        if (valueToFind == null) {
            do {
                if (iterator.next() == null) {
                    occurrences = Math.incrementExact(occurrences);
                }
            } while (iterator.hasNext());
        } else {
            do {
                final Object e = iterator.next();

                if (e == valueToFind || (e != null && e.equals(valueToFind))) {
                    occurrences = Math.incrementExact(occurrences);
                }
            } while (iterator.hasNext());
        }

        return occurrences;
    }

    // Probe only after hasNext() has resolved offsets and selected the active leaf.
    static long repeatedPrefixSize(final Iterator<?> iterator) {
        return iterator instanceof ImmutableIterator<?> cursor ? cursor.repeatedPrefixSize() : -1;
    }

    // Probe only after hasNext() has resolved lazy inputs. Ordinary mappings must
    // invoke the callback on every position. Short repetitions need no run metadata.
    static boolean hasTailBatches(final ImmutableIterator<?> input) {
        if (input instanceof ImmutableIterator.Forwarding view) {
            return view.input() instanceof ImmutableIterator<?>;
        }
        if (input instanceof RepeatedElementsIterator<?> repeated) {
            return repeated.copies > CommonUtil.MIN_TAIL_RUN || repeated.iter instanceof ImmutableIterator<?>;
        }
        return !(input instanceof MappedIterator<?, ?>);
    }

    // Probe a selected run directly unless a limit, concatenation or cycle can
    // change the part of this source that contributes to the suffix.
    static long tailPrefix(final ImmutableIterator<?> iterator, final int n, final int retained) {
        if (iterator instanceof ImmutableIterator.Forwarding || iterator instanceof ConcatIterator<?> || iterator instanceof TailCycle) {
            return prepareTail(iterator, n, retained);
        }
        return iterator instanceof RepeatedElementsIterator<?> repeat ? repeat.tailPrefix(n, -1) : iterator.repeatedPrefixSize();
    }

    // hasNext() selected the active input. Never inspect a later concatenation
    // input, which could share its cursor or invoke user code.
    private static long prepareTail(final ImmutableIterator<?> iterator, final int n, final int retained) {
        Iterator<?> input = iterator;
        long bound = -1;
        while (true) {
            if (input instanceof ImmutableIterator.Forwarding view) {
                if (view instanceof ImmutableIterator.Skip skip && skip.offset() != ImmutableIterator.Skip.READY) {
                    return -1;
                }

                if (view instanceof ImmutableIterator.Limit<?> limit) {
                    bound = bound < 0 ? limit.remaining() : Math.min(bound, limit.remaining());
                }
                input = view.input();
            } else if (input instanceof ConcatIterator<?> joined) {
                if (joined.nested != null && joined.nested.limits() != null) {
                    bound = joined.nested.limits().allowed(bound < 0 ? Long.MAX_VALUE : bound, null);
                }
                input = joined.selectedInput();
            } else {
                break;
            }
        }

        if (input instanceof TailCycle cycle && cycle.canAdvanceDirectly()) {
            // Advance through the outer view so every shared limit sees the skipped prefix.
            final long size = cycle.prepareTail(n, bound);
            final long length = bound < 0 ? size : Math.min(size, bound);
            if (n > N.MAX_ARRAY_SIZE && length > N.MAX_ARRAY_SIZE - retained) {
                N.checkedResultSize(Math.min(n, retained + Math.min(n, length)));
            }
            if (length > n) {
                final long skipped = advance(iterator, length - n);
                if (bound >= 0) {
                    bound -= skipped;
                }
            }
        }

        final long prefix = input instanceof RepeatedElementsIterator<?> repeat ? repeat.tailPrefix(n, bound) : repeatedPrefixSize(input);
        return bound < 0 ? prefix : Math.min(prefix, bound);
    }

    private static long comparisonBatch(final long prefix, final Object value, final Object target) {
        // An application-defined equals may move a shared cursor. A prefix can be
        // followed by unrelated values, so only reuse an effect-free comparison.
        return prefix > 1 && (target == null || value == target || N.isBuiltinScalar(value)) ? prefix : 1;
    }

    /**
     * Counts the number of elements in the given iterator.
     *
     * <p><b>Note:</b> {@code count()} counts elements (optionally matching a <b>predicate</b>),
     * while {@link #frequency(Iterator, Object)} counts occurrences of a specific <b>value</b> using equality comparison.
     * Use {@code count()} when counting all elements or when you need flexible matching logic;
     * use {@code frequency()} when you know the exact value to search for.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("A", "B", "C", "D").iterator();
     * long count = Iterators.count(iter);
     * // count => 4
     *
     * Iterator<Integer> emptyIter = Collections.emptyIterator();
     * long emptyCount = Iterators.count(emptyIter);
     * // emptyCount => 0
     * }</pre>
     *
     * @param iterator the iterator to be counted, or {@code null} to return {@code 0}.
     * @return the number of elements in the iterator, or {@code 0} if {@code iterator} is {@code null}.
     * @throws ArithmeticException if a bulk count in a repetition, cycle, concatenation or indexed iterator exceeds {@link Long#MAX_VALUE},
     *         or if an index would exceed that limit
     * @see N#count(Iterator)
     * @see #count(Iterator, Predicate)
     * @see #frequency(Iterator, Object)
     */
    public static long count(final Iterator<?> iterator) {
        if (iterator == null) {
            return 0;
        }

        if (iterator instanceof ImmutableIterator<?> immIter) {
            return immIter.count();
        }

        long res = 0;

        while (iterator.hasNext()) {
            iterator.next();
            res++;
        }

        return res;
    }

    // Object and primitive cursors share overflow, skip and count semantics. Only a delivered
    // result needs an Indexed value. The typed source lets primitive reads avoid boxing.
    abstract static class IndexedIterator<I extends ImmutableIterator<?>, R> extends ObjIterator.Batched<R> implements ImmutableIterator.Expansion {
        final I source;
        private long index;

        IndexedIterator(final I source, final long index) {
            this.source = source;
            this.index = index;
        }

        @Override
        public final boolean hasNext() {
            return source.hasNext();
        }

        @Override
        public final R next() {
            if (!canAssignIndex()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }
            return readIndexed();
        }

        abstract R readIndexed();

        // Assign only after the source read succeeds. A callback may consume the last
        // legal index during the read, so check again before committing the outer one.
        final long claimIndex() {
            if (index < 0) {
                throw new ArithmeticException("long overflow");
            }
            return index++; // A negative cursor means Long.MAX_VALUE has already been assigned.
        }

        private boolean canAssignIndex() {
            if (index >= 0) {
                return true;
            }
            if (source.hasNext()) {
                throw new ArithmeticException("long overflow");
            }
            return false;
        }

        private long availableIndices() {
            return index < 0 ? 0 : index == 0 ? Long.MAX_VALUE : Long.MAX_VALUE - index + 1;
        }

        @Override
        public final Iterator<?> sizeInput() {
            return source;
        }

        @Override
        public final long expandedSize(final long inputs) {
            // An invalid suffix must not hide an already oversized valid prefix.
            return Math.min(inputs, availableIndices());
        }

        @Override
        final long advanceBatch(final long limit) {
            if (limit <= 0 || !canAssignIndex()) {
                return 0;
            }

            // Commit one successful batch at a time. Failed reads leave the index available
            // for retry, and a reentrant read can reduce the allowance while we advance.
            final long advanced = Iterators.advanceBatch(source, Math.min(limit, availableIndices()));
            if (advanced > availableIndices()) {
                index = -1;
                throw new ArithmeticException("long overflow");
            }

            index += advanced;
            return advanced;
        }

        @Override
        public final long count() {
            return countFrom(0, -1);
        }

        @Override
        final long countFrom(final long subtotal, final long cap) {
            long total = subtotal;
            for (long advanced = advanceBatch(Long.MAX_VALUE); advanced > 0; advanced = advanceBatch(Long.MAX_VALUE)) {
                total = addCount(total, advanced, cap);
            }
            return total;
        }
    }

    /**
     * Counts the number of elements in the given iterator that match the provided predicate.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<Integer> iter = Arrays.asList(1, 2, 3, 4, 5, 6).iterator();
     * long evenCount = Iterators.count(iter, n -> n % 2 == 0);
     * // evenCount => 3
     *
     * Iterator<String> iter2 = Arrays.asList("apple", "apricot", "banana", "avocado").iterator();
     * long aCount = Iterators.count(iter2, s -> s.startsWith("a"));
     * // aCount => 3
     * }</pre>
     *
     * @param <T> the type of elements in the iterator.
     * @param iterator the iterator to be searched, or {@code null} to return {@code 0}.
     * @param predicate the predicate to apply to each element in the iterator.
     * @return the number of elements in the iterator that match the provided predicate, or {@code 0} if {@code iterator} is {@code null}.
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @see N#count(Iterator, Predicate)
     */
    public static <T> long count(final Iterator<? extends T> iterator, final Predicate<? super T> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        if (iterator == null) {
            return 0;
        }

        long res = 0;

        while (iterator.hasNext()) {
            if (predicate.test(iterator.next())) {
                res++;
            }
        }

        return res;
    }

    /**
     * Returns the index of the first occurrence of the specified value in the given iterator.
     * This method starts searching from the beginning of the iterator.
     *
     * <p><b>Note on return conventions:</b> this method returns a {@code long} with {@code -1} as the not-found sentinel
     * ({@code long} because an iterator may yield more than {@code Integer.MAX_VALUE} elements);
     * {@link Iterables#indexOf(Collection, Object)} returns an {@code OptionalInt} that is empty when not found;
     * {@link N#indexOf(Iterator, Object) N.indexOf} returns an {@code int} with the same {@code -1} sentinel.</p>
     *
     * <p><b>Comparison:</b> elements are compared with {@link java.util.Objects#equals(Object, Object)}, so array
     * elements are matched by <i>identity</i>, not by content.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("A", "B", "C", "B", "D").iterator();
     * long index = Iterators.indexOf(iter, "B");
     * // index => 1
     *
     * Iterator<String> iter2 = Arrays.asList("A", "B", "C").iterator();
     * long notFound = Iterators.indexOf(iter2, "Z");
     * // notFound => -1
     * }</pre>
     *
     * @param iterator the iterator to be searched, or {@code null} to return {@code -1}.
     * @param valueToFind the value to find in the iterator, or {@code null} to find {@code null} values.
     * @return the index of the first occurrence of the specified value in the iterator, or {@code -1} if the value is not found or {@code iterator} is {@code null}.
     * @throws ArithmeticException if the first matching index exceeds {@link Long#MAX_VALUE}.
     * @see Iterables#indexOf(Collection, Object)
     * @see N#indexOf(Iterator, Object) N.indexOf(Iterator, Object)
     */
    public static long indexOf(final Iterator<?> iterator, final Object valueToFind) {
        return indexOf(iterator, valueToFind, 0);
    }

    /**
     * Returns the index of the first occurrence of the specified value in the given iterator,
     * starting the search from the specified index.
     * The prefix is consumed with {@link #advance(Iterator, long)}, allowing built-in iterators to
     * skip values in batches. A match consumes the matching element and leaves any suffix unread.
     * If every remaining element is known to be the same reference, a miss
     * consumes that batch after a single comparison.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("A", "B", "C", "B", "D").iterator();
     * long index = Iterators.indexOf(iter, "B", 2);
     * // index => 3 (finds second occurrence of "B")
     *
     * Iterator<String> iter2 = Arrays.asList("A", "B", "C").iterator();
     * long notFound = Iterators.indexOf(iter2, "A", 1);
     * // notFound => -1 (skips first element)
     * }</pre>
     *
     * @param iterator the iterator to be searched, or {@code null} to return {@code -1}.
     * @param valueToFind the value to find in the iterator, or {@code null} to find {@code null} values.
     * @param fromIndex the index to start the search from; a negative value is treated as {@code 0}.
     * @return the index of the first occurrence of the specified value in the iterator, or {@code -1} if the value is not found or {@code iterator} is {@code null}.
     * @throws ArithmeticException if the first matching index exceeds {@link Long#MAX_VALUE}.
     * @see Iterables#indexOf(Collection, Object)
     * @see N#indexOf(Iterator, Object, int) N.indexOf(Iterator, Object, int)
     */
    public static long indexOf(final Iterator<?> iterator, final Object valueToFind, final long fromIndex) {
        long index = Math.max(fromIndex, 0);

        if (iterator == null || (index > 0 && advance(iterator, index) != index) || !iterator.hasNext()) {
            return N.INDEX_NOT_FOUND;
        }

        if (iterator instanceof ImmutableIterator<?> source && source.repeatedBatchSize() > 1) {
            final Object value = iterator.next();
            if (valueToFind == null ? value == null : N.equals(value, valueToFind)) {
                return index;
            }

            // A throwing equals must leave the suffix unread. If equals moved a
            // shared cursor, consume only the values that remain after the call.
            source.advanceBatch(Long.MAX_VALUE);
            return N.INDEX_NOT_FOUND;
        }

        if (iterator instanceof ImmutableIterator<?> source && source.fixedBatchSize() < 0) {
            return indexOfInRuns(source, valueToFind, index);
        }

        // After overflow, keep searching with a negative marker. A miss must still return -1.
        if (valueToFind == null) {
            do {
                if (iterator.next() == null) {
                    return matchingIndex(index);
                }

                if (index >= 0) {
                    index++;
                }
            } while (iterator.hasNext());
        } else {
            do {
                final Object e = iterator.next();

                if (e == valueToFind || (e != null && e.equals(valueToFind))) {
                    return matchingIndex(index);
                }

                if (index >= 0) {
                    index++;
                }
            } while (iterator.hasNext());
        }

        return N.INDEX_NOT_FOUND;
    }

    // Keep scalar/array scans free of per-element prefix and overflow probes.
    private static long frequencyOfRuns(final ImmutableIterator<?> iterator, final Object valueToFind) {
        long occurrences = 0;
        do {
            final long prefix = iterator.repeatedPrefixSize();
            final Object value = iterator.next();
            final boolean match = valueToFind == null ? value == null : N.equals(value, valueToFind);
            final long count = comparisonBatch(prefix, value, valueToFind);

            if (match) {
                if (count > Long.MAX_VALUE - occurrences) {
                    // Consume through the first match that cannot be counted, leaving any suffix readable.
                    advance(iterator, Long.MAX_VALUE - occurrences);
                    throw new ArithmeticException("Frequency exceeds Long.MAX_VALUE");
                }
                occurrences += count;
            }
            if (count > 1) {
                advance(iterator, count - 1);
            }
        } while (iterator.hasNext());

        return occurrences;
    }

    private static long indexOfInRuns(final ImmutableIterator<?> iterator, final Object valueToFind, long index) {
        do {
            final long prefix = iterator.repeatedPrefixSize();
            final Object value = iterator.next();
            if (valueToFind == null ? value == null : N.equals(value, valueToFind)) {
                return matchingIndex(index);
            }

            final long count = comparisonBatch(prefix, value, valueToFind);
            if (count > 1) {
                advance(iterator, count - 1);
            }
            if (index >= 0) {
                index += count;
            }
        } while (iterator.hasNext());

        return N.INDEX_NOT_FOUND;
    }

    private static long matchingIndex(final long index) {
        if (index < 0) {
            throw new ArithmeticException("Matching index exceeds Long.MAX_VALUE");
        }

        return index;
    }

    /**
     * Determines whether two iterators contain equal elements in the same order. More specifically,
     * this method returns {@code true} if {@code iterator1} and {@code iterator2} contain the same
     * number of elements and every element of {@code iterator1} is equal to the corresponding element
     * of {@code iterator2}.
     *
     * <p>Passing the same iterator twice returns {@code true} without advancing it. Otherwise the
     * comparison consumes matching pairs and the first mismatched pair, if any. When just one
     * iterator ends, the first unpaired element of the longer iterator remains unread.
     * Distinct iterators must support independent traversal. Reading a view that shares the
     * other iterator's position may exhaust the input during the comparison.</p>
     *
     * <p><b>Comparison:</b> corresponding elements are compared with
     * {@link java.util.Objects#equals(Object, Object)}, so array elements are compared by <i>identity</i>, not by
     * content: two iterators each yielding an equal-but-distinct {@code int[]} are <b>not</b> equal in order.</p>
     *
     * <p>Note: It's copied from Google Guava under Apache License 2.0 and may be modified.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter1 = Arrays.asList("A", "B", "C").iterator();
     * Iterator<String> iter2 = Arrays.asList("A", "B", "C").iterator();
     * boolean equal = Iterators.equalsInOrder(iter1, iter2);
     * // equal => true
     *
     * Iterator<Integer> iter3 = Arrays.asList(1, 2, 3).iterator();
     * Iterator<Integer> iter4 = Arrays.asList(1, 2, 4).iterator();
     * boolean notEqual = Iterators.equalsInOrder(iter3, iter4);
     * // notEqual => false
     * }</pre>
     *
     * @param iterator1 the first iterator to compare, or {@code null} which is treated as empty.
     * @param iterator2 the second iterator to compare, or {@code null} which is treated as empty.
     * @return {@code true} if the iterators contain equal elements in the same order, {@code false} otherwise. Two {@code null} or empty iterators are considered equal.
     */
    public static boolean equalsInOrder(final Iterator<?> iterator1, final Iterator<?> iterator2) {
        // Aliased inputs represent the same remaining sequence; advancing each would consume it twice.
        if (iterator1 == iterator2) {
            return true;
        }

        if (iterator1 == null) {
            return N.isEmpty(iterator2);
        } else if (iterator2 == null) {
            return !iterator1.hasNext();
        }

        return N.iteratorsEqual(iterator1, iterator2, false);
    }

    /**
     * Creates an iterator that returns the same element a specified number of times.
     * This method is useful for generating a sequence of identical elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> iter = Iterators.repeat("Hello", 3);
     * // Yields: "Hello", "Hello", "Hello"
     *
     * ObjIterator<Integer> numbers = Iterators.repeat(5, 0);
     * // numbers.hasNext() => false (empty iterator)
     * }</pre>
     *
     * @param <T> the type of the element to repeat.
     * @param e the element to repeat (can be {@code null}).
     * @param n the number of times to repeat the element. Must be non-negative.
     * @return an {@code ObjIterator} that returns the element {@code n} times, or an empty iterator if {@code n} is {@code 0}.
     * @throws IllegalArgumentException if {@code n} is negative.
     * @see #repeat(Object, long)
     * @see #cycle(Object...)
     */
    public static <T> ObjIterator<T> repeat(final T e, final int n) throws IllegalArgumentException {
        // Behaviourally identical to the long overload - kept as its own public method because it has its own
        // JVM descriptor (Object, int) that compiled callers are already bound to, but with no duplicated body.
        return repeat(e, (long) n);
    }

    /**
     * Creates an iterator that returns the same element a specified number of times (long version).
     * This method is similar to {@link #repeat(Object, int)} but supports a larger number of repetitions using {@code long}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> iter = Iterators.repeat("Hello", 1000000L);
     * // Yields "Hello" one million times
     *
     * ObjIterator<Integer> iter2 = Iterators.repeat(42, 5L);
     * // Yields: 42, 42, 42, 42, 42
     * }</pre>
     *
     * @param <T> the type of the element to repeat.
     * @param e the element to repeat (can be {@code null}).
     * @param n the number of times to repeat the element. Must be non-negative.
     * @return an {@code ObjIterator} that returns the element {@code n} times, or an empty iterator if {@code n} is {@code 0}.
     * @throws IllegalArgumentException if {@code n} is negative.
     * @see #repeat(Object, int)
     * @see #cycle(Object...)
     */
    public static <T> ObjIterator<T> repeat(final T e, final long n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0) {
            return ObjIterator.empty();
        }

        return new RepeatIterator<>(e, n);
    }

    private static final class RepeatIterator<T> extends RepeatedValueIterator<T> implements ImmutableIterator.IndependentRuns {
        private T value;
        private long remaining;

        RepeatIterator(final T value, final long remaining) {
            this.value = value;
            this.remaining = remaining;
        }

        @Override
        public ObjIterator<T> limit(final long count) {
            N.checkArgNotNegative(count, cs.count);
            return count == 0 ? ObjIterator.empty() : new LimitedRepeatIterator<>(this, count);
        }

        @Override
        long available() {
            return remaining;
        }

        @Override
        T element() {
            return value;
        }

        @Override
        void consume(final long count) {
            remaining -= count;

            if (remaining == 0) {
                value = null;
            }
        }

        // Keep independent callback loops for the root and its bounded view. A shared call site
        // becomes megamorphic under mixed traversal and prevents inlining the per-element work.
        @Override
        public void forEachRemaining(final Consumer<? super T> action) {
            N.requireNonNull(action, cs.action);
            final T repeated = value;

            while (remaining > 0) {
                consume(1);
                action.accept(repeated);
            }
        }

        @Override
        public <E extends Exception> void foreachRemaining(final Throwables.Consumer<? super T, E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);
            final T repeated = value;

            while (remaining > 0) {
                consume(1);
                action.accept(repeated);
            }
        }
    }

    private static final class LimitedRepeatIterator<T> extends RepeatedValueIterator<T> {
        private RepeatIterator<T> parent;
        private long remaining;

        LimitedRepeatIterator(final RepeatIterator<T> parent, final long count) {
            this.parent = parent;
            remaining = count;
        }

        @Override
        long available() {
            return parent == null ? 0 : Math.min(remaining, parent.remaining);
        }

        @Override
        T element() {
            return parent == null ? null : parent.value;
        }

        @Override
        void consume(final long count) {
            if (parent != null) {
                parent.consume(count);
                remaining -= count;

                if (remaining == 0 || parent.remaining == 0) {
                    parent = null;
                }
            }
        }

        @Override
        public void forEachRemaining(final Consumer<? super T> action) {
            N.requireNonNull(action, cs.action);
            final T repeated = element();

            while (parent != null && parent.remaining > 0) {
                consume(1);
                action.accept(repeated);
            }
        }

        @Override
        public <E extends Exception> void foreachRemaining(final Throwables.Consumer<? super T, E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);
            final T repeated = element();

            while (parent != null && parent.remaining > 0) {
                consume(1);
                action.accept(repeated);
            }
        }
    }

    // A limited view shares the single value with its parent. Both can fill an entire
    // destination directly, but only the view needs to track two independent cursors.
    private abstract static class RepeatedValueIterator<T> extends ObjIterator<T> {
        abstract long available();

        abstract T element();

        abstract void consume(long count);

        @Override
        public boolean hasNext() {
            return available() > 0;
        }

        @Override
        public T next() throws NoSuchElementException {
            if (!hasNext()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            final T result = element();
            consume(1);
            return result;
        }

        @Override
        boolean hasRepeatedValue() {
            return true;
        }

        @Override
        long skipBufferedNonNulls(final long limit) {
            return element() == null ? 0 : skipBuffered(limit);
        }

        @Override
        long fixedBatchSize() {
            return available();
        }

        @Override
        long advanceBatch(final long limit) {
            final long skipped = Math.min(limit, available());
            consume(skipped);
            return skipped;
        }

        @Override
        public long count() {
            return advanceBatch(Long.MAX_VALUE);
        }

        @Override
        public Object[] toArray() {
            return toArray(N.EMPTY_OBJECT_ARRAY);
        }

        @Override
        public <A> A[] toArray(final A[] output) throws NullPointerException, ArrayStoreException {
            N.requireNonNull(output, cs.a);
            final int size = N.checkedResultSize(available());
            final A[] result = output.length < size ? N.newArray(output.getClass().getComponentType(), size) : output;
            final T repeated = element();

            if (result == output || repeated != null) {
                Arrays.fill(result, 0, size, repeated);
            }

            if (result.length > size) {
                result[size] = null;
            }

            // Keep the iterator usable if allocation or the component type check fails.
            consume(size);
            return result;
        }

        @Override
        public List<T> toList() {
            final int size = N.checkedResultSize(available());
            final List<T> result = N.fillRepeatList(element(), size);
            consume(size);
            return result;
        }
    }

    /**
     * Repeats each element in the specified iterable {@code n} times.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("A", "B", "C");
     * ObjIterator<String> iter = Iterators.repeatElements(list, 2);
     * // Yields: "A", "A", "B", "B", "C", "C"
     *
     * List<Integer> numbers = Arrays.asList(1, 2);
     * ObjIterator<Integer> iter2 = Iterators.repeatElements(numbers, 3);
     * // Yields: 1, 1, 1, 2, 2, 2
     * }</pre>
     *
     * <p><b>Note:</b> when {@code n > 0}, a nonempty source other than a known immutable repeated list
     * is opened eagerly and probed for an element. A source backed by I/O may therefore perform reads before
     * the caller pulls anything. When {@code n == 0}, the source iterator is not obtained.
     * A completed {@code count()} releases the source and permanently exhausts the result.</p>
     *
     * <p>After any requested skip, {@code toList()} and {@code toArray()} check a known
     * remaining size against the supported array length before consuming a result.
     * An unknown source can be partially consumed before an oversized run is detected.
     * Use {@link ObjIterator#limit(long)} to copy just a prefix.</p>
     *
     * @param <T> the type of elements in the iterable.
     * @param c the iterable whose elements are to be repeated, or {@code null}/empty to return an empty iterator.
     * @param n the number of times each element is to be repeated. Must be non-negative.
     * @return an {@code ObjIterator} over the elements in the iterable, each repeated {@code n} times, or an empty iterator if {@code c} is {@code null}/empty or {@code n} is {@code 0}.
     * @throws IllegalArgumentException if {@code n} is negative.
     * @see #cycle(Object...)
     * @see #cycle(Iterable)
     * @see #repeatElementsToSize(Collection, long)
     * @see N#repeatElements(Collection, int) N.repeatElements(Collection, int)
     */
    public static <T> ObjIterator<T> repeatElements(final Iterable<? extends T> c, final long n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (n == 0 || N.isEmptyCollection(c)) {
            return ObjIterator.empty();
        }

        final Iterable<? extends T> source = N.occurrenceSource(c);
        if (source instanceof List<? extends T> copies && N.isCopiesList(copies)) {
            // For identical references, repeating each value and cycling the whole list
            // have the same order. The latter can skip a product larger than a long.
            return indexedCycle(copies, n);
        }

        final Iterator<? extends T> iter = source.iterator();

        if (!iter.hasNext()) {
            return ObjIterator.empty();
        }

        return new RepeatedElementsIterator<>(iter, n, source);
    }

    /**
     * Repeats each element in the specified Collection a calculated number of times until the specified total size is reached.
     * Elements are repeated in order, with some elements potentially repeated more times than others to reach exactly the target size.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("A", "B", "C");
     * ObjIterator<String> iter = Iterators.repeatElementsToSize(list, 7);
     * // Yields: "A", "A", "A", "B", "B", "C", "C"
     * // Each element repeated at least twice, with "A" repeated three times
     *
     * List<Integer> numbers = Arrays.asList(1, 2);
     * ObjIterator<Integer> iter2 = Iterators.repeatElementsToSize(numbers, 5);
     * // Yields: 1, 1, 1, 2, 2
     * }</pre>
     *
     * <p>Each occurrence receives the same number of copies, with one extra copy for each of the first
     * {@code size % sourceSize} occurrences. For a {@link Multiset}, including one behind
     * {@link ImmutableCollection#wrap(Collection)}, the divisor is the exact
     * {@link Multiset#sumOfOccurrences() occurrence count}, even above {@link Integer#MAX_VALUE}.</p>
     *
     * <p>Except for known immutable repeated lists, this method reads the source size immediately
     * and obtains its iterator on the first traversal. Changes before traversal are visible, but the
     * number of copies per position still follows the original size. A larger source is truncated to
     * {@code size}. A smaller one can produce fewer results, ending when it runs out of elements.
     * Changes during traversal follow the source iterator's modification policy. A completed
     * {@code count()} releases the source and permanently exhausts the result.</p>
     *
     * <p>After any requested skip, {@code toList()} and {@code toArray()} check a known
     * remaining size against the supported array length before consuming a result.
     * An unknown source can be partially consumed before an oversized run is detected.
     * Use {@link ObjIterator#limit(long)} to copy just a prefix.</p>
     *
     * @param <T> the type of elements in the collection.
     * @param c the collection whose elements are to be repeated. Must not be empty or {@code null} if {@code size > 0}.
     * @param size the total number of elements the resulting iterator should produce. Must be non-negative.
     * @return an {@code ObjIterator} that repeats each element until {@code size} elements have been produced.
     * @throws IllegalArgumentException if {@code size} is negative, or if {@code c} is empty or {@code null} when
     *         {@code size > 0}.
     * @see #repeatElements(Iterable, long)
     * @see #cycleToSize(Collection, long)
     * @see N#repeatElementsToSize(Collection, int) N.repeatElementsToSize(Collection, int)
     */
    public static <T> ObjIterator<T> repeatElementsToSize(final Collection<? extends T> c, final long size) throws IllegalArgumentException {
        N.checkArgNotNegative(size, cs.size);

        if (size == 0) {
            return ObjIterator.empty();
        }

        // Multiset.size() saturates at Integer.MAX_VALUE. Using that divisor would give extra
        // copies to early elements at the expense of later ones. Snapshot the exact size once.
        final Collection<? extends T> source = N.occurrenceSource(c);
        final long cSize = source instanceof Multiset<?> counts ? counts.sumOfOccurrences() : source == null ? 0 : source.size();
        N.checkArgument(cSize > 0, "Collection cannot be empty or null when size > 0");

        if (source instanceof List<? extends T> list && N.isCopiesList(list)) {
            return repeat(list.getFirst(), size);
        }

        return new RepeatedElementsIterator<>(source, size, cSize);
    }

    // A negative subtotal represents a prefix still to exclude. Carry it through the current
    // leaf only, since later inputs may share the same cursor or run application code.
    static long addToCount(final long subtotal, Iterator<?> iterator, final long cap) {
        if (iterator instanceof ObjIterator.CountView<?> view) {
            iterator = view.resolveCountInput();
        }

        final long counted = Math.max(0, subtotal);
        final long prefix = Math.min(0, subtotal);
        if (iterator instanceof ObjIterator.Batched<?> source) {
            return Math.addExact(counted, source.countFrom(prefix, cap < 0 ? -1 : cap - counted));
        } else if (subtotal >= 0 && cap < 0) {
            return Math.addExact(subtotal, count(iterator));
        } else if (iterator instanceof IteratorEx<?> stream) {
            final long advanced = ObjIteratorEx.tryAdvanceSeries(stream, -prefix);
            if (advanced >= 0) {
                if (advanced < -prefix) {
                    return subtotal + advanced;
                }
                if (cap < 0) {
                    return stream.count();
                }
                // Even the full unsigned long range needs at most three advances.
                final long first = ObjIteratorEx.tryAdvanceSeries(stream, Long.MAX_VALUE);
                if (first == Long.MAX_VALUE) {
                    while (ObjIteratorEx.tryAdvanceSeries(stream, Long.MAX_VALUE) == Long.MAX_VALUE) {
                        // Consume a possible final element too.
                    }
                }
                return addCount(subtotal + advanced, first, cap);
            }
        }

        return addCount(subtotal, count(iterator), cap);
    }

    private static long addCount(final long subtotal, final long extra, final long cap) {
        return cap >= 0 && subtotal >= cap - extra ? cap : Math.addExact(subtotal, extra);
    }

    // Exclude whole runs and the first partial run before multiplying. A representable
    // suffix can follow a prefix even when the full product would overflow a long.
    private static long addCopies(long subtotal, final long width, long copies, final long cap) {
        if (subtotal < 0) {
            final long skipped = -subtotal;
            final long whole = skipped / width;
            if (whole >= copies) {
                return subtotal + width * copies;
            }
            copies -= whole + 1;
            subtotal = width - skipped % width;
        }

        if (cap >= 0 && (subtotal >= cap || copies > (cap - subtotal) / width)) {
            return cap;
        }
        return Math.addExact(subtotal, Math.multiplyExact(width, copies));
    }

    // Materializing a prefix and counting it have different overflow rules.
    // Retain the unread partial round before multiplying the full ones, and
    // saturate the allocation hint so a later limit can still request a slice.
    private static long copySize(final long partial, final long width, final long rounds) {
        if (width == 0 || rounds == 0) {
            return partial;
        }

        return rounds < 0 || rounds > (Long.MAX_VALUE - partial) / width ? Long.MAX_VALUE : partial + width * rounds;
    }

    private static int knownInputSize(final Iterable<?> input) {
        if (input instanceof Collection<?> collection) {
            if (fixedCycleList(collection)) {
                return collection.size();
            }
            final int size = knownRoundSize(collection);
            if (size > 0) {
                return size;
            }
        }

        return -1;
    }

    private static final class RepeatedElementsIterator<T> extends ObjIterator.Batched<T> implements ImmutableIterator.Expansion, BatchInput {
        private final long copies;
        private final boolean multiset;
        private long extras;
        private long remaining;
        private Collection<? extends T> source;
        private Iterator<? extends T> iter;
        private T current;
        private long pending; // -1 during a source read, otherwise the copies left in the current run.
        private int unread; // Remaining source elements when the JDK iterator opened with a known size.

        RepeatedElementsIterator(final Iterator<? extends T> iter, final long copies, final Iterable<?> input) {
            this.iter = iter;
            this.copies = copies;
            multiset = input instanceof Multiset<?>;
            unread = knownInputSize(input);
            remaining = -1; // No total-size bound. The exact total can exceed Long.MAX_VALUE.
        }

        RepeatedElementsIterator(final Collection<? extends T> source, final long size, final long sourceSize) {
            this.source = source;
            multiset = source instanceof Multiset<?>;
            copies = size / sourceSize;
            extras = size % sourceSize;
            remaining = size;
            unread = -1;
        }

        private Iterator<? extends T> sourceIterator() {
            if (iter == null) {
                // The distribution is fixed at construction, but changes before traversal are visible.
                iter = source.iterator();
                unread = knownInputSize(source);
                source = null;
            }

            return iter;
        }

        @Override
        public boolean hasNext() {
            return ensureCurrent(false);
        }

        private boolean ensureCurrent(final boolean load) {
            return remaining != 0 && (pending > 0 || readFromSource(load));
        }

        private boolean readFromSource(final boolean load) {
            // A recursive source read could replace the run before its first copy is committed.
            checkSelection(pending < 0);
            pending = -1;
            try {
                if (!sourceIterator().hasNext()) {
                    return false;
                }

                if (load && multiset) {
                    loadOccurrences();
                } else if (load) {
                    current = iter.next();
                    if (unread > 0) {
                        unread--;
                    }
                    pending = copies;
                    if (extras > 0) {
                        pending++;
                        extras--;
                    }
                }
                return true;
            } finally {
                if (pending < 0) {
                    pending = 0;
                }
            }
        }

        private void loadOccurrences() {
            // Only group a Multiset cursor we opened ourselves. Its hasNext() already
            // captured this entry's count. An arbitrary iterable can share its cursor.
            final long available = Iterators.repeatedPrefixSize(iter);
            final long inputs = remaining < 0 ? Math.min(available, Long.MAX_VALUE / copies) : available;
            current = iter.next();
            if (inputs > 1) {
                Iterators.advance(iter, inputs - 1);
            }

            // A bounded distribution can cross from extra copies to ordinary copies
            // within the entry. A growing source can fill the target before the entry ends.
            final long extra = Math.min(extras, inputs);
            extras -= extra;
            pending = remaining < 0 ? copies * inputs : Math.min(remaining, copySize(extra, copies, inputs));
        }

        private void consumed(final long count) {
            if (remaining > 0) {
                remaining -= count;

                if (remaining == 0) {
                    current = null;
                    iter = null;
                }
            }
        }

        private void consumeCurrent(final long count) {
            pending -= count;

            if (pending == 0) {
                current = null;
            }

            consumed(count);
        }

        @Override
        public T next() throws NoSuchElementException {
            if (!ensureCurrent(true)) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            final T result = current;
            consumeCurrent(1);
            return result;
        }

        @Override
        public Iterator<?> sizeInput() {
            return unread < 0 && remaining != 0 && pending >= 0 ? iter : null;
        }

        @Override
        long sizeForCopy() {
            if (remaining == 0) {
                return 0;
            }
            // A limit can request the copy size before the first hasNext().
            // Leave a custom source unopened and use the current size only for JDK inputs.
            if (pending < 0) {
                return -1;
            }
            if (unread > 0 && !iter.hasNext()) {
                // A JDK cursor can report exhaustion after clear() without
                // throwing. An already loaded run is still available.
                return expandedSize(0);
            }
            final int count = source == null ? unread : knownInputSize(source);
            return count < 0 ? -1 : expandedSize(count);
        }

        @Override
        public long expandedSize(final long inputs) {
            // A live collection can shrink before its iterator opens. Count
            // extras only for inputs still present, then apply the total bound.
            final long total = copySize(pending + Math.min(extras, inputs), copies, inputs);
            return remaining < 0 ? total : Math.min(remaining, total);
        }

        @Override
        public boolean canAdvanceDirectly() {
            // The outer concatenation already probed this expansion. Its current input
            // can supply a whole batch even before the first copy has been loaded.
            return pending > 0 || pending == 0 && Iterators.repeatedPrefixSize(iter) > 0;
        }

        private long tailPrefix(final int n, final long bound) {
            if (pending != 0 || !(iter instanceof ImmutableIterator<?> input)) {
                return repeatedPrefixSize();
            }

            // hasNext() selected a known run of source values before loading the
            // first copy. Count that whole run, including any extra leading copies.
            final long inputs = input.repeatedPrefixSize();
            if (inputs <= 1) {
                return -1;
            }

            if (remaining < 0 && bound < 0) {
                // This unbounded expansion repeats every input equally. Drop excess
                // inputs before multiplying, since even a long cannot hold the product.
                final long keep = 1 + (n - 1) / copies;
                if (inputs > keep) {
                    N.checkedResultSize(n);
                    final long skipped = Iterators.advance(input, inputs - keep);
                    if (unread > 0) {
                        unread -= (int) skipped;
                    }
                    return expandedSize(inputs - skipped);
                }
            }

            return expandedSize(inputs);
        }

        @Override
        long repeatedPrefixSize() {
            // Loading the next source value can invoke arbitrary code. Advertise
            // only copies of a value already read, bounded by the overall size.
            if (pending <= 0) {
                return -1;
            }
            return remaining < 0 ? pending : Math.min(pending, remaining);
        }

        @Override
        long bufferedSize() {
            return pending > 0 ? repeatedPrefixSize() : 0;
        }

        @Override
        long skipBufferedNonNulls(final long limit) {
            return current == null ? 0 : skipBuffered(limit);
        }

        @Override
        long advanceBatch(final long limit) {
            if (remaining == 0) {
                return 0;
            }

            final long allowed = remaining < 0 ? limit : Math.min(limit, remaining);

            if (pending <= 0) {
                checkSelection(pending < 0);
                final long runSize = extras > 0 ? copies + 1 : copies;

                if (allowed >= runSize) {
                    // Only group runs of the same size. Dividing before multiplying also bounds the
                    // product when both the input and the number of copies are very large.
                    final long runs = extras > 0 ? Math.min(extras, allowed / runSize) : allowed / runSize;
                    final long skipped;
                    pending = -1;
                    try {
                        skipped = Iterators.advanceBatch(sourceIterator(), runs);
                    } finally {
                        pending = 0;
                    }

                    if (unread > 0) {
                        unread -= (int) skipped;
                    }
                    if (extras > 0) {
                        extras -= skipped;
                    }

                    final long advanced = skipped * runSize;
                    consumed(advanced);
                    return advanced;
                }

                if (!ensureCurrent(true)) {
                    return 0;
                }
            }

            final long advanced = Math.min(allowed, pending);
            consumeCurrent(advanced);
            return advanced;
        }

        @Override
        public long count() {
            return countFrom(0, -1);
        }

        @Override
        long countFrom(final long subtotal, final long cap) {
            if (remaining >= 0) {
                // The source can shrink before its lazy iterator is acquired. In that case advance
                // stops before the original bound, but a successful count is still terminal.
                final long actual = advance(this, remaining);
                remaining = 0;
                iter = null;
                return addCount(subtotal, actual, cap);
            }

            checkSelection(pending < 0);
            final long left = pending;
            current = null;
            final long runs;
            pending = -1;
            try {
                runs = copies == 1 ? addToCount(addCount(subtotal, left, cap), iter, cap) : addToCount(0, iter, cap < 0 ? -1 : Long.MAX_VALUE);
            } finally {
                pending = 0;
            }
            remaining = 0;
            iter = null;
            return copies == 1 ? runs : addCopies(subtotal + left, copies, runs, cap);
        }

        @Override
        public List<T> toList() {
            final long size = remainingForCopy();
            if (size < 0) {
                return super.toList();
            }

            // Check the complete result before loading the next run. A fail-fast
            // iterator can still reject the read, so allocate only after it succeeds.
            final int capacity = N.checkedResultSize(size);
            if (!ensureCurrent(true)) {
                return new ArrayList<>();
            }

            final ArrayList<T> result = new ArrayList<>(capacity);
            do {
                final int count = N.checkedResultSize(repeatedPrefixSize());
                N.appendReservedCopies(result, current, count);
                consumeCurrent(count);
            } while (ensureCurrent(true));
            return result;
        }

        @Override
        public void forEachRemaining(final Consumer<? super T> action) {
            N.requireNonNull(action, cs.action);

            while (ensureCurrent(true)) {
                final T value = current;
                consumeCurrent(1);
                action.accept(value);
            }
        }

        @Override
        public <E extends Exception> void foreachRemaining(final Throwables.Consumer<? super T, E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);

            while (ensureCurrent(true)) {
                final T value = current;
                consumeCurrent(1);
                action.accept(value);
            }
        }
    }

    /**
     * Returns an infinite iterator cycling over the provided elements.
     * However, if the provided elements are empty, an empty iterator will be returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ObjIterator<String> iter = Iterators.cycle("A", "B", "C");
     * // Yields: "A", "B", "C", "A", "B", "C", "A", "B", "C", ... (infinitely)
     *
     * ObjIterator<Integer> numbers = Iterators.cycle(1, 2);
     * // Yields: 1, 2, 1, 2, 1, 2, ... (infinitely)
     * }</pre>
     *
     * <p><b>Live view vs. snapshot:</b> unlike {@link #cycle(Iterable)} over a {@link Collection}, the varargs array
     * is <b>snapshotted</b> - it is copied when this method is called, so later writes to the caller's array are not
     * observed. The element references themselves are shared, so mutating an element object still is.</p>
     *
     * <p>Apply {@link ObjIterator#limit(long)} before counting or copying a nonempty cycle.
     * Its unbounded {@code count()}, {@code toList()} and {@code toArray()} operations throw
     * {@link ArithmeticException} without consuming the cycle.</p>
     *
     * @param <T> the type of elements in the array.
     * @param elements the array whose elements are to be cycled over.
     * @return an infinite iterator cycling over the elements of the array, or an empty iterator if {@code elements} is {@code null} or empty.
     * @see #repeat(Object, int)
     * @see #repeat(Object, long)
     */
    @SafeVarargs
    public static <T> ObjIterator<T> cycle(final T... elements) {
        if (N.isEmpty(elements)) {
            return ObjIterator.empty();
        }

        if (elements.length == 1) {
            final T element = elements[0];

            return new InfiniteArrayCycle<>() {
                @Override
                long repeatedPrefixSize() {
                    return Long.MAX_VALUE;
                }

                @Override
                long advanceBatch(final long limit) {
                    return limit;
                }

                @SuppressFBWarnings("IT_NO_SUCH_ELEMENT")
                @Override
                public T next() { // NOSONAR
                    return element;
                }
            };
        }

        final T[] a = elements.clone();
        final int len = a.length;

        return new InfiniteArrayCycle<>() {
            private int cursor;

            @Override
            long advanceBatch(final long limit) {
                cursor = (int) ((cursor + limit % len) % len);
                return limit;
            }

            @SuppressFBWarnings("IT_NO_SUCH_ELEMENT")
            @Override
            public T next() { // NOSONAR
                if (cursor >= len) {
                    cursor = 0;
                }

                return a[cursor++];
            }
        };
    }

    private interface TailCycle extends BatchInput {
        // May shorten complete rounds when there is no enclosing limit. Return
        // a lower bound for the remaining length, or -1 when it is unknown.
        long prepareTail(int n, long bound);
    }

    private abstract static class InfiniteArrayCycle<T> extends ObjIterator<T> implements TailCycle {
        @Override
        public final long prepareTail(final int n, final long bound) {
            return bound;
        }

        @Override
        public final boolean hasNext() {
            return true;
        }

        @Override
        final long sizeForCopy() {
            return Long.MAX_VALUE;
        }

        @Override
        public final long count() {
            throw new ArithmeticException("An infinite cycle has no finite count");
        }
    }

    /**
     * Returns an infinite iterator cycling over the elements of the provided iterable.
     * However, if the provided elements are empty, an empty iterator will be returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("A", "B", "C");
     * ObjIterator<String> iter = Iterators.cycle(list);
     * // Yields: "A", "B", "C", "A", "B", "C", ... (infinitely)
     *
     * Set<Integer> set = new LinkedHashSet<>(Arrays.asList(1, 2, 3));
     * ObjIterator<Integer> numbers = Iterators.cycle(set);
     * // Yields: 1, 2, 3, 1, 2, 3, ... (infinitely, in set iteration order)
     * }</pre>
     *
     * <p>A {@link Collection} is cycled in place with constant extra space. Each round uses a fresh
     * iterator, except for known fixed-size lists that can be read by index. A bulk skip or count can
     * bypass complete rounds of standard JDK collections whose traversal invokes no user callbacks.
     * Changes to the source are visible in later rounds as in {@link #cycleToSize(Collection, long)}.
     * Structural modification follows the collection's own iterator contract. A fail-fast
     * collection raises {@link java.util.ConcurrentModificationException}, while one whose iterator does not fail
     * fast simply picks up the change on the next round - and, if the source has been emptied, ends the cycle by
     * reporting {@code hasNext() == false} rather than looping forever. That end is final: refilling the source
     * afterwards does not restart the cycle. Any other {@code Iterable} cannot be assumed to
     * be re-iterable, so the first round is read through to the source and <b>snapshotted</b>: every element is
     * retained for the lifetime of the returned iterator and later changes to the source are not visible.
     * Do not call this on a non-{@code Collection} {@code Iterable} of unbounded size.</p>
     *
     * <p>The source is probed eagerly for emptiness. Limit an infinite cycle before calling
     * {@code count()}. Counting an unbounded sequence may never return or may throw
     * {@link ArithmeticException} when the iterator can determine that the count exceeds a {@code long}.</p>
     *
     * <p>Limit the cycle before copying it to a list or array. For a known nonempty
     * cycle with a fixed round size, an unbounded copy throws {@link ArithmeticException}
     * before allocating storage for the elements. A custom collection may change between rounds,
     * so its total size can remain unknown.</p>
     *
     * @param <T> the type of elements in the iterable.
     * @param iterable the iterable whose elements are to be cycled over, or {@code null} to return an empty iterator.
     * @return an infinite iterator cycling over the elements of the iterable, or an empty iterator if {@code iterable} is {@code null} or empty.
     * @see #cycle(Object...)
     * @see #cycle(Iterable, long)
     * @see #cycleToSize(Collection, long)
     * @see #repeatElements(Iterable, long)
     * @see N#cycle(Collection, int) N.cycle(Collection, int)
     */
    public static <T> ObjIterator<T> cycle(final Iterable<? extends T> iterable) {
        return cycleIterator(iterable, -1);
    }

    /**
     * Returns an iterator that cycles over the elements of the provided iterable for a specified number of rounds.
     * If the provided iterable is empty, an empty iterator will be returned.
     * If the number of rounds is zero, an empty iterator will be returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("A", "B", "C");
     * ObjIterator<String> iter = Iterators.cycle(list, 2);
     * // Yields: "A", "B", "C", "A", "B", "C"
     *
     * Set<Integer> set = new LinkedHashSet<>(Arrays.asList(1, 2));
     * ObjIterator<Integer> numbers = Iterators.cycle(set, 3);
     * // Yields: 1, 2, 1, 2, 1, 2
     * }</pre>
     *
     * <p>A {@link Collection} is cycled in place with constant extra space. Known fixed-size lists can be
     * read by index. Other collections use a fresh iterator per round. A bulk skip or count can bypass
     * complete rounds of standard JDK collections whose traversal invokes no user callbacks.
     * Structural modification follows the collection's own iterator contract. A fail-fast collection raises
     * {@link java.util.ConcurrentModificationException}, while one whose iterator does not fail fast picks up the
     * change on the next round - and, if the source has been emptied, ends the iteration early instead of walking
     * the remaining rounds. For a non-{@code Collection} source and more than one requested round, the first
     * round is read through to the source and <b>snapshotted</b>: every element is retained for later rounds,
     * which do not see source changes. A single requested round wraps the source iterator without caching.</p>
     *
     * <p>If a bulk traversal callback throws, the element passed to it has been consumed.
     * With an unchanged source, traversal resumes at the next element, including across round boundaries.</p>
     *
     * <p>When {@code rounds > 0}, the first iterator is obtained eagerly unless the list is read by index.
     * A collection is checked with {@link Collection#isEmpty()} and any other source with
     * {@link Iterator#hasNext()}. Zero rounds leave the source untouched.</p>
     *
     * <p>For a single-use source cycled more than once, {@code count()} discards the remaining first
     * pass without caching it. It exhausts the cycle even if the underlying source throws. A total
     * greater than {@link Long#MAX_VALUE} causes {@link ArithmeticException}.</p>
     *
     * <p>After any requested skip, {@code toList()} and {@code toArray()} check a known
     * remaining size against the supported array length before consuming a result.
     * An unknown source can be partially consumed before a size overflow is detected.
     * Use {@link ObjIterator#limit(long)} to copy just a prefix.</p>
     *
     * @param <T> the type of elements in the iterable.
     * @param iterable the iterable whose elements are to be cycled over, or {@code null} to return an empty iterator.
     * @param rounds the number of times to cycle over the iterable's elements. Must be non-negative.
     * @return an {@code ObjIterator} cycling over the elements of the iterable for the specified number of rounds, or an empty iterator if {@code iterable} is {@code null}/empty or {@code rounds} is {@code 0}.
     * @throws IllegalArgumentException if {@code rounds} is negative.
     * @see #cycle(Object...)
     * @see #cycle(Iterable)
     * @see #cycleToSize(Collection, long)
     * @see N#cycle(Collection, int) N.cycle(Collection, int)
     */
    public static <T> ObjIterator<T> cycle(final Iterable<? extends T> iterable, final long rounds) throws IllegalArgumentException {
        N.checkArgNotNegative(rounds, cs.rounds);

        return cycleIterator(iterable, rounds);
    }

    private static <T> ObjIterator<T> cycleIterator(final Iterable<? extends T> iterable, final long rounds) {
        if (rounds == 0 || N.isEmptyCollection(iterable)) {
            return ObjIterator.empty();
        }

        if (iterable instanceof Collection<? extends T> collection) {
            if (rounds == 1) {
                return ObjIterator.of(collection);
            }

            final Collection<? extends T> source = N.occurrenceSource(collection);
            if (fixedCycleList(source)) {
                return indexedCycle(source, rounds);
            }

            final Iterator<? extends T> first = collection.iterator();

            if (rounds < 0 && !first.hasNext()) {
                return ObjIterator.empty();
            }

            return new CollectionCycleIterator<>(collection, first, rounds);
        }

        final Iterator<? extends T> first = iterable.iterator();

        if (!first.hasNext()) {
            return ObjIterator.empty();
        } else if (rounds == 1) {
            return ObjIterator.of(first);
        }

        return new IndexedCycleIterator<>(first, new ArrayList<>(), rounds < 0 ? -1 : rounds - 1);
    }

    // Only lists with fixed size and known index semantics qualify. In particular, a live
    // ArrayList needs its iterator's modification checks and a copy-on-write list needs its snapshot.
    private static final Class<?> SINGLETON_LIST = Collections.singletonList(0).getClass();

    private static boolean fixedCycleList(final Collection<?> source) {
        final Class<?> cls = source.getClass();
        return N.isCopiesList(source) || cls == SINGLETON_LIST || (cls != ArrayList.class && InternalUtil.isIndexReadable(source));
    }

    // Match exact JDK classes only. A subclass, live view or concurrent collection may
    // perform additional work or observe a different snapshot on each iteration.
    private static int knownRoundSize(final Collection<?> source) {
        final Class<?> type = source.getClass();
        return type == ArrayList.class || type == LinkedList.class || type == ArrayDeque.class || N.isStandardEqualsSet(source) ? source.size() : 0;
    }

    private static long skippableRounds(final Collection<?> source, final int size, final long limit) {
        final long complete = size == 0 ? 0 : limit / size;
        // ArrayList can recreate an exhausted cursor directly. Otherwise leave one complete
        // round to the real iterator to preserve its response to changes after the skip.
        return complete > 0 && source.getClass() != ArrayList.class ? complete - 1 : complete;
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjIterator<T> indexedCycle(final Collection<? extends T> source, final long rounds) {
        // A null first iterator makes the list read-only. Arrays.asList still exposes later set() calls.
        return new IndexedCycleIterator<>(null, (List<T>) source, rounds);
    }

    private static final class CollectionCycleIterator<T> extends ObjIterator.Batched<T> implements TailCycle {
        private Collection<? extends T> source;
        private Iterator<? extends T> iter;
        private long rounds; // Additional rounds after the active iterator, or -1 for an infinite cycle.
        private boolean roundNonEmpty;
        private boolean reading;
        private boolean bulk;
        private int cursor; // Also the index to restore if a bulk action re-enters this cycle.

        CollectionCycleIterator(final Collection<? extends T> source, final Iterator<? extends T> first, final long rounds) {
            this.source = source;
            iter = first;
            this.rounds = rounds < 0 ? -1 : rounds - 1;
            roundNonEmpty = rounds < 0; // Only the infinite factory probes the initial iterator.
        }

        @Override
        public boolean canAdvanceDirectly() {
            return source != null && knownRoundSize(source) > 0;
        }

        private void finish() {
            source = null;
            iter = null;
            rounds = 0;
        }

        private boolean restart() {
            // An empty fresh iterator ends the cycle permanently, even if the source is refilled.
            if (!roundNonEmpty || rounds == 0) {
                finish();
                return false;
            }

            iter = source.iterator();
            cursor = 0;
            roundNonEmpty = false;

            if (rounds > 0) {
                rounds--;
            }

            return true;
        }

        @Override
        public boolean hasNext() {
            checkSelection(reading);
            reading = true;
            try {
                restoreBulkCursor();

                while (iter != null) {
                    if (iter.hasNext()) {
                        roundNonEmpty = true;
                        return true;
                    }

                    if (!restart()) {
                        break;
                    }
                }

                return false;
            } finally {
                reading = false;
            }
        }

        @Override
        public T next() throws NoSuchElementException {
            if (!hasNext()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return readCurrent();
        }

        private T readCurrent() {
            // hasNext() already checked for a recursive read.
            reading = true;
            try {
                final T result = iter.next();
                cursor++;
                return result;
            } finally {
                reading = false;
            }
        }

        @Override
        public long prepareTail(final int n, final long bound) {
            // A deque can grow after this round's iterator has opened. Only future
            // rounds are known to have the current width. Count one already-probed
            // element here and let normal reads account for the rest of the round.
            return rounds < 0 ? bound : copySize(1, knownRoundSize(source), rounds);
        }

        @Override
        long sizeForCopy() {
            if (source == null) {
                return 0;
            }

            // Only exact JDK types have the same width in each round. A custom
            // collection can supply a different iterator on every pass.
            final int size = knownRoundSize(source);
            return size == 0 || cursor > size ? -1 : copySize(size - cursor, size, rounds);
        }

        @Override
        long repeatedPrefixSize() {
            return Iterators.repeatedPrefixSize(iter);
        }

        @Override
        long advanceBatch(final long limit) {
            checkSelection(reading);
            reading = true;
            try {
                restoreBulkCursor();

                while (iter != null) {
                    final long advanced = Iterators.advanceBatch(iter, limit);

                    if (advanced > 0) {
                        cursor += (int) advanced;
                        roundNonEmpty = true;
                        // A probe by an enclosing concat would open the next round.
                        // Skip whole rounds here while the exhausted iterator still
                        // represents the exact boundary of this known collection.
                        if (advanced == limit || rounds == 0 || !canAdvanceDirectly() || iter.hasNext()) {
                            return advanced;
                        }
                    }

                    // Drain the active iterator first so it can detect any intervening modification.
                    if (roundNonEmpty && rounds != 0) {
                        final int size = knownRoundSize(source);
                        final long complete = skippableRounds(source, size, limit - advanced);

                        if (complete > 0) {
                            final long skipped = rounds < 0 ? complete : Math.min(rounds, complete);
                            // At an exact round boundary leave the exhausted cursor in place until
                            // the next probe, as a sequence of ordinary next() calls would.
                            if (rounds > 0) {
                                rounds -= skipped;
                            }

                            return advanced + skipped * size;
                        }
                    }

                    if (advanced > 0 || !restart()) {
                        return advanced;
                    }
                }

                return 0;
            } finally {
                reading = false;
            }
        }

        @Override
        long countFrom(final long subtotal, final long cap) {
            final long left = subtotal + advance(this, -subtotal);
            if (left < 0 || cap < 0 || rounds < 0) {
                return left < 0 ? left : count();
            }

            final long taken = advance(this, Long.MAX_VALUE);
            if (taken == Long.MAX_VALUE && hasNext()) {
                if (knownRoundSize(source) > 0) {
                    finish();
                } else {
                    // A custom collection can return a different cursor on every pass.
                    while (advance(this, Long.MAX_VALUE) == Long.MAX_VALUE) {
                        // Drain the remaining passes even after the reporting limit is reached.
                    }
                }
            }
            return Math.min(cap, taken);
        }

        @Override
        public long count() {
            final long result = advance(this, Long.MAX_VALUE);

            if (result == Long.MAX_VALUE && hasNext()) {
                finish();
                throw new ArithmeticException("Cycle count exceeds Long.MAX_VALUE");
            }

            return result;
        }

        private void restoreBulkCursor() {
            if (bulk) {
                final List<? extends T> list = (List<? extends T>) source;
                cursor = Math.min(cursor, list.size());
                iter = list.listIterator(cursor);
                bulk = false;
            }
        }

        @Override
        public void forEachRemaining(final Consumer<? super T> action) {
            N.requireNonNull(action, cs.action);

            if (source != null && source.getClass() == ArrayList.class) {
                restoreBulkCursor();
                final ArrayList<? extends T> list = (ArrayList<? extends T>) source;

                // Drain the active iterator before checking list.isEmpty() so ArrayList's
                // fail-fast check still throws ConcurrentModificationException after clear().
                while (iter != null && iter.hasNext()) {
                    roundNonEmpty = true;
                    action.accept(readCurrent());
                }

                if (!roundNonEmpty || rounds == 0) {
                    finish();
                    return;
                }

                // Avoid one iterator per full round. If the callback re-enters the cycle,
                // restoreBulkCursor switches to the real iterator at the next unread element.
                // Stop delivering from this bulk pass and let that iterator finish the job.
                final Consumer<T> accept = value -> {
                    if (bulk) {
                        cursor++;
                        action.accept(value);
                    }
                };

                while (!list.isEmpty()) {
                    if (rounds > 0) {
                        rounds--;
                    }

                    cursor = 0;
                    bulk = true;
                    try {
                        list.forEach(accept);
                    } catch (final Throwable failure) {
                        restoreBulkCursor();
                        throw failure;
                    }

                    if (!bulk) {
                        break;
                    }

                    bulk = false;
                    if (rounds == 0) {
                        finish();
                        return;
                    }
                }
            }

            while (hasNext()) {
                action.accept(readCurrent());
            }
        }

        @Override
        public <E extends Exception> void foreachRemaining(final Throwables.Consumer<? super T, E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);

            while (hasNext()) {
                action.accept(readCurrent());
            }
        }
    }

    // A single-use iterable needs a snapshot of its first pass. A fixed-size list can be
    // read directly. Both support skipping whole rounds without forming rounds * size.
    private static final class IndexedCycleIterator<T> extends ObjIterator.Batched<T> implements TailCycle, ImmutableIterator.Expansion {
        private Iterator<? extends T> source;
        private List<T> snapshot;
        private long rounds; // Indexed passes left, or -1 for an infinite cycle.
        private int cursor; // -1 only while obtaining the initial snapshot from the source.

        IndexedCycleIterator(final Iterator<? extends T> source, final List<T> snapshot, final long rounds) {
            this.source = source;
            this.snapshot = snapshot;
            this.rounds = rounds;
        }

        @Override
        public boolean canAdvanceDirectly() {
            return source == null;
        }

        @Override
        public boolean hasNext() {
            checkSelection(cursor < 0);
            if (source != null) {
                cursor = -1;
                try {
                    if (source.hasNext()) {
                        return true;
                    }

                    source = null;
                } finally {
                    cursor = 0;
                }
            }

            return !snapshot.isEmpty();
        }

        @Override
        public T next() throws NoSuchElementException {
            if (!hasNext()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return take();
        }

        private T take() {
            if (source != null) {
                cursor = -1;
                try {
                    final T value = source.next();
                    snapshot.add(value);
                    return value;
                } finally {
                    cursor = 0;
                }
            }

            final T value = snapshot.get(cursor++);

            if (cursor == snapshot.size()) {
                cursor = 0;

                if (rounds > 0 && --rounds == 0) {
                    snapshot = Collections.emptyList();
                }
            }

            return value;
        }

        @Override
        public long prepareTail(final int n, final long bound) {
            if (rounds < 0) {
                return bound;
            }

            // With no enclosing limit the final position is known even if multiplying
            // the period by the round count would overflow. Keep just the last n values.
            if (bound < 0 && sizeForCopy() > n) {
                N.checkedResultSize(n);
                final int period = snapshot.size();
                rounds = (n - 1) / period + 1;
                cursor = period - 1 - (n - 1) % period;
            }
            return sizeForCopy();
        }

        @Override
        long repeatedPrefixSize() {
            return source == null && (snapshot.size() == 1 || N.isCopiesList(snapshot)) ? sizeForCopy() : -1;
        }

        @Override
        long bufferedSize() {
            // A cached cycle can skip even a saturated prefix. Its full size need not fit in a long.
            return source == null ? sizeForCopy() : 0;
        }

        @Override
        long sizeForCopy() {
            if (source != null) {
                return -1;
            }

            final int size = snapshot.size();
            return size == 0 ? 0 : copySize(size - cursor, size, rounds - 1);
        }

        @Override
        public Iterator<?> sizeInput() {
            return cursor < 0 ? null : source;
        }

        @Override
        public long expandedSize(final long unread) {
            // The first pass is still filling the cache. Every later pass
            // includes both the cached values and the unread first-pass tail.
            final int size = snapshot.size();
            return unread > Long.MAX_VALUE - size ? Long.MAX_VALUE : copySize(unread, size + unread, rounds);
        }

        @Override
        long advanceBatch(final long limit) {
            if (!hasNext()) {
                return 0;
            }

            if (source != null) {
                take();
                return 1;
            }

            final int size = snapshot.size();
            final long offset = cursor + limit % size;
            final long complete = limit / size + offset / size;

            if (rounds > 0 && complete >= rounds) {
                // Exhaustion proves the distance fits in limit, even if rounds * size would overflow.
                final long left = (rounds - 1) * size + (size - cursor);
                snapshot = Collections.emptyList();
                rounds = 0;
                cursor = 0;
                return left;
            }

            cursor = (int) (offset % size);

            if (rounds > 0) {
                rounds -= complete;
            }

            return limit;
        }

        @Override
        public long count() {
            return countFrom(0, -1);
        }

        @Override
        long countFrom(final long subtotal, final long cap) {
            checkSelection(cursor < 0);
            final Iterator<? extends T> firstPass = source;
            final long cached = snapshot.size();
            final long copies = rounds;
            final int consumed = cursor;

            // Counting discards the remaining first pass instead of storing it. Detach first:
            // if the source fails, no later traversal can replay a partial snapshot. Hold
            // cursor = -1 across addToCount so a recursive traversal from firstPass is rejected.
            source = null;
            snapshot = Collections.emptyList();
            rounds = 0;
            cursor = -1;

            final long first;
            try {
                first = addToCount(0, firstPass, cap < 0 ? -1 : Long.MAX_VALUE);
            } finally {
                cursor = 0;
            }

            if (copies == 0 || (first == 0 && cached == 0)) {
                return addCount(subtotal, first, cap);
            } else if (copies < 0) {
                throw new ArithmeticException("An infinite cycle has no finite count");
            }

            // Subtract the consumed prefix before checking the total for overflow.
            final long firstRound = addCount(addCount(subtotal + first, cached - consumed, cap), first, cap);
            if (copies == 1) {
                return firstRound;
            }
            if (cap >= 0 && first > Long.MAX_VALUE - cached) {
                return cap;
            }
            return addCopies(firstRound, Math.addExact(cached, first), copies - 1, cap);
        }

        @Override
        public void forEachRemaining(final Consumer<? super T> action) {
            N.requireNonNull(action, cs.action);

            while (hasNext()) {
                action.accept(take());
            }
        }

        @Override
        public <E extends Exception> void foreachRemaining(final Throwables.Consumer<? super T, E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);

            while (hasNext()) {
                action.accept(take());
            }
        }
    }

    /**
     * Repeats the entire specified Collection cyclically until the specified total size is reached.
     * The collection is repeated as a whole, cycling through it multiple times if necessary.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("A", "B");
     * ObjIterator<String> iter = Iterators.cycleToSize(list, 5);
     * // Yields: "A", "B", "A", "B", "A"
     *
     * List<Integer> numbers = Arrays.asList(1, 2, 3);
     * ObjIterator<Integer> iter2 = Iterators.cycleToSize(numbers, 7);
     * // Yields: 1, 2, 3, 1, 2, 3, 1
     * }</pre>
     *
     * <p>The collection is cycled in place, using a fresh iterator per round or reading a known fixed-size
     * list by index. A bulk skip or count can bypass complete rounds of standard JDK collections
     * whose traversal invokes no user callbacks. The cycle observes changes to the source.
     * Structural modification follows the collection's own iterator contract. A fail-fast collection
     * raises {@link java.util.ConcurrentModificationException}. If the source is emptied and its iterator does not
     * fail fast, the next {@code next()} throws {@link NoSuchElementException} even though {@code hasNext()}
     * reported {@code true}, because the requested {@code size} can no longer be produced.</p>
     *
     * @param <T> the type of elements in the collection.
     * @param c the collection to be repeated. Must not be empty or {@code null} if {@code size > 0}.
     * @param size the total number of elements the resulting iterator should produce. Must be non-negative.
     * @return an {@code ObjIterator} that cycles through the collection until {@code size} elements have been produced.
     * @throws IllegalArgumentException if {@code size} is negative, or if {@code c} is empty or {@code null} when
     *         {@code size > 0}.
     * @see #cycle(Iterable)
     * @see #cycle(Iterable, long)
     * @see #repeatElementsToSize(Collection, long)
     * @see N#cycleToSize(Collection, int) N.cycleToSize(Collection, int)
     */
    public static <T> ObjIterator<T> cycleToSize(final Collection<? extends T> c, final long size) throws IllegalArgumentException {
        N.checkArgNotNegative(size, cs.size);
        N.checkArgument(size == 0 || N.notEmpty(c), "Collection cannot be empty or null when size > 0");

        if (size == 0) {
            return ObjIterator.empty();
        } else if (N.occurrenceSource(c) instanceof List<? extends T> copies && N.isCopiesList(copies)) {
            return repeat(copies.getFirst(), size);
        } else if (fixedCycleList(c)) {
            return new LimitedIterator<>(indexedCycle(c, -1), 0, size);
        }

        final class CycleToSizeIterator extends ObjIterator.Batched<T> implements TailCycle {
            private Collection<? extends T> source;
            private Iterator<? extends T> iter = null;
            private long cnt;
            private boolean reading;

            CycleToSizeIterator(final Collection<? extends T> source, final long size) {
                this.source = source;
                this.cnt = size;
            }

            @Override
            public boolean canAdvanceDirectly() {
                return source != null && knownRoundSize(source) > 0;
            }

            @Override
            public long prepareTail(final int n, final long bound) {
                return cnt;
            }

            @Override
            long sizeForCopy() {
                // A custom or now-empty collection may fail on the next read.
                // Do not reserve the requested array before that read succeeds.
                return cnt == 0 || canAdvanceDirectly() ? cnt : -1;
            }

            @Override
            public boolean hasNext() {
                return cnt > 0;
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if {@code size} elements have already been returned, or {@code c} has been
             *         emptied since {@code cycleToSize} was called.
             */
            @Override
            public T next() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                checkSelection(reading);
                reading = true;
                try {
                    if (iter == null || !iter.hasNext()) {
                        iter = source.iterator();

                        if (!iter.hasNext()) {
                            // The source was emptied after this iterator was created - nothing left to cycle.
                            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                        }
                    }

                    final T result = iter.next();
                    consumed(1);
                    return result;
                } finally {
                    reading = false;
                }
            }

            private void consumed(final long count) {
                cnt -= count;

                if (cnt == 0) {
                    iter = null;
                    source = null;
                }
            }

            @Override
            long advanceBatch(final long limit) {
                if (cnt == 0) {
                    return 0;
                }

                checkSelection(reading);
                reading = true;
                try {
                    final long allowed = Math.min(cnt, limit);
                    long advanced = iter == null ? 0 : Iterators.advanceBatch(iter, allowed);

                    if (advanced == 0) {
                        final int length = knownRoundSize(source);
                        advanced = skippableRounds(source, length, allowed) * length;
                        if (advanced > 0 && advanced < cnt && iter == null && source.getClass() == ArrayList.class) {
                            // Preserve the exhausted cursor's fail-fast checks between calls.
                            iter = ((List<? extends T>) source).listIterator(length);
                        }
                    }

                    if (advanced == 0) {
                        iter = source.iterator();
                        advanced = Iterators.advanceBatch(iter, allowed);

                        if (advanced == 0) {
                            throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                        }
                    }

                    consumed(advanced);
                    return advanced;
                } finally {
                    reading = false;
                }
            }

            @Override
            public long count() {
                return advance(this, cnt);
            }

            @Override
            public void forEachRemaining(final Consumer<? super T> action) {
                N.requireNonNull(action, cs.action);

                while (cnt > 0) {
                    action.accept(next());
                }
            }
        }

        return new CycleToSizeIterator(c, size);
    }

    // Keep the two end arrays in typed fields. Only the rows between them need a
    // private table. Trim both edges so the scan always finds a nonempty last row.
    private static <A> A[] snapshotRows(final A[] input, int from, int to) {
        while (from < to && rowLength(input[from]) == 0) {
            from++;
        }
        while (from < to && rowLength(input[to - 1]) == 0) {
            to--;
        }

        if (from == to) {
            return null;
        }

        // At most 32 KiB with compressed references. For larger tables count
        // the live rows first to avoid retaining a large block of empty slots.
        if (to - from <= 8192) {
            return Arrays.copyOfRange(input, from, to);
        }

        int size = 0;
        for (int i = from; i < to; i++) {
            if (rowLength(input[i]) > 0) {
                size++;
            }
        }

        final A[] rows = Arrays.copyOfRange(input, from, from + size);
        if (size < to - from) {
            int dest = 0;
            for (int i = from; i < to; i++) {
                if (rowLength(input[i]) > 0) {
                    rows[dest++] = input[i];
                }
            }
        }

        return rows;
    }

    private static int rowLength(final Object row) {
        return row == null ? 0 : java.lang.reflect.Array.getLength(row);
    }

    private static long remainingInRows(final Object[] rows, final int from) {
        long total = 0;
        if (rows != null) {
            for (int i = from; i < rows.length; i++) {
                total += rowLength(rows[i]);
            }
        }

        return total;
    }

    // A typed destination may reject a later element. The caller keeps its
    // position until all rows have been copied, allowing a retry with a wider type.
    private static void copyRows(final Object current, final int offset, final Object[] rows, final int from, final Object last, final Object result) {
        int dest = 0;
        if (current != null) {
            // A typed copy can overwrite unread values before a later row fails.
            // Only the current row can both hold the result and precede other input.
            if (current == result && last != null && result.getClass() != Object[].class) {
                final Class<?> componentType = result.getClass().getComponentType();
                if (rows != null) {
                    for (int i = from; i < rows.length; i++) {
                        checkRowType((Object[]) rows[i], componentType);
                    }
                }
                checkRowType((Object[]) last, componentType);
            }

            dest = rowLength(current) - offset;
            System.arraycopy(current, offset, result, 0, dest);
        }
        if (rows != null) {
            for (int i = from; i < rows.length; i++) {
                final Object row = rows[i];
                if (row != null) {
                    final int length = rowLength(row);
                    System.arraycopy(row, 0, result, dest, length);
                    dest += length;
                }
            }
        }

        if (last != null) {
            System.arraycopy(last, 0, result, dest, rowLength(last));
        }
    }

    private static void checkRowType(final Object[] row, final Class<?> componentType) {
        if (row != null && !componentType.isAssignableFrom(row.getClass().getComponentType())) {
            for (final Object value : row) {
                if (value != null && !componentType.isInstance(value)) {
                    throw new ArrayStoreException(value.getClass().getName());
                }
            }
        }
    }

    /**
     * Concatenates multiple boolean arrays into a single BooleanIterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean[] a1 = {true, false};
     * boolean[] a2 = {true};
     * BooleanIterator iter = Iterators.concat(a1, a2);
     * // iter.nextBoolean() => true
     * // iter.nextBoolean() => false
     * // iter.nextBoolean() => true
     * }</pre>
     *
     * @param a the arrays in encounter order. Null and empty arrays are ignored. Replacing an entry in the
     *          outer array has no effect. Changes inside an array are visible until those elements are read.
     * @return a lazy iterator over the supplied arrays, or an empty iterator if no array has elements
     */
    public static BooleanIterator concat(final boolean[]... a) {
        int first = 0;
        int end = N.len(a);
        while (first < end && N.isEmpty(a[first])) {
            first++;
        }
        while (end > first && N.isEmpty(a[end - 1])) {
            end--;
        }

        if (first == end) {
            return BooleanIterator.EMPTY;
        }

        if (first + 1 == end) {
            return BooleanIterator.of(a[first]);
        }

        final class Joined extends BooleanIterator implements BatchInput {
            private boolean[] current;
            private int offset;
            private int end;
            private boolean[][] rows;
            private int index;
            private boolean[] last;

            Joined(final boolean[] current, final boolean[][] rows, final boolean[] last) {
                this.current = current;
                end = current.length;
                this.rows = rows;
                this.last = last;
            }

            @Override
            public boolean hasNext() {
                return offset < end || nextRow();
            }

            @Override
            public boolean nextBoolean() throws NoSuchElementException {
                if (offset >= end && !nextRow()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final boolean[] array = current;
                final int i = offset++;
                if (offset == end) {
                    current = null;
                }
                return array[i];
            }

            private boolean nextRow() {
                offset = 0;
                if (rows != null) {
                    do {
                        current = rows[index];
                        rows[index++] = null;
                    } while (current == null || current.length == 0);

                    if (index == rows.length) {
                        rows = null;
                    }
                } else {
                    current = last;
                    last = null;
                }

                end = current == null ? 0 : current.length;
                return end > 0;
            }

            @Override
            long sizeForCopy() {
                return remainingInRows(rows, index) + (end - offset) + N.len(last);
            }

            private void clear() {
                current = null;
                offset = 0;
                end = 0;
                rows = null;
                last = null;
            }

            @Override
            long advanceBatch(final long limit) {
                if (offset >= end && !nextRow()) {
                    return 0;
                }

                final int count = (int) Math.min(limit, end - offset);
                offset += count;
                if (offset == end) {
                    current = null;
                }
                return count;
            }

            @Override
            public long count() {
                final long size = sizeForCopy();
                clear();
                return size;
            }

            @Override
            public boolean[] toArray() {
                final int size = N.checkedResultSize(sizeForCopy());
                final boolean[] result = size == 0 ? N.EMPTY_BOOLEAN_ARRAY : new boolean[size];
                copyRows(current, offset, rows, index, last, result);
                clear();
                return result;
            }

            @Override
            public BooleanList toList() {
                return BooleanList.of(toArray());
            }

            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.BooleanConsumer<E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);
                try {
                    while (offset < end || nextRow()) {
                        while (offset < end) {
                            action.accept(current[offset++]);
                        }
                    }
                } finally {
                    if (offset == end) {
                        current = null;
                    }
                }
            }
        }

        return new Joined(a[first], snapshotRows(a, first + 1, end - 1), a[end - 1]);
    }

    /**
     * Concatenates multiple char arrays into a single CharIterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] a1 = {'a', 'b'};
     * char[] a2 = {'c'};
     * CharIterator iter = Iterators.concat(a1, a2);
     * // iter.nextChar() => 'a'
     * // iter.nextChar() => 'b'
     * // iter.nextChar() => 'c'
     * }</pre>
     *
     * @param a the arrays in encounter order. Null and empty arrays are ignored. Replacing an entry in the
     *          outer array has no effect. Changes inside an array are visible until those elements are read.
     * @return a lazy iterator over the supplied arrays, or an empty iterator if no array has elements
     */
    public static CharIterator concat(final char[]... a) {
        int first = 0;
        int end = N.len(a);
        while (first < end && N.isEmpty(a[first])) {
            first++;
        }
        while (end > first && N.isEmpty(a[end - 1])) {
            end--;
        }

        if (first == end) {
            return CharIterator.EMPTY;
        }

        if (first + 1 == end) {
            return CharIterator.of(a[first]);
        }

        final class Joined extends CharIterator implements BatchInput {
            private char[] current;
            private int offset;
            private int end;
            private char[][] rows;
            private int index;
            private char[] last;

            Joined(final char[] current, final char[][] rows, final char[] last) {
                this.current = current;
                end = current.length;
                this.rows = rows;
                this.last = last;
            }

            @Override
            public boolean hasNext() {
                return offset < end || nextRow();
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                if (offset >= end && !nextRow()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final char[] array = current;
                final int i = offset++;
                if (offset == end) {
                    current = null;
                }
                return array[i];
            }

            private boolean nextRow() {
                offset = 0;
                if (rows != null) {
                    do {
                        current = rows[index];
                        rows[index++] = null;
                    } while (current == null || current.length == 0);

                    if (index == rows.length) {
                        rows = null;
                    }
                } else {
                    current = last;
                    last = null;
                }

                end = current == null ? 0 : current.length;
                return end > 0;
            }

            @Override
            long sizeForCopy() {
                return remainingInRows(rows, index) + (end - offset) + N.len(last);
            }

            private void clear() {
                current = null;
                offset = 0;
                end = 0;
                rows = null;
                last = null;
            }

            @Override
            long advanceBatch(final long limit) {
                if (offset >= end && !nextRow()) {
                    return 0;
                }

                final int count = (int) Math.min(limit, end - offset);
                offset += count;
                if (offset == end) {
                    current = null;
                }
                return count;
            }

            @Override
            public long count() {
                final long size = sizeForCopy();
                clear();
                return size;
            }

            @Override
            public char[] toArray() {
                final int size = N.checkedResultSize(sizeForCopy());
                final char[] result = size == 0 ? N.EMPTY_CHAR_ARRAY : new char[size];
                copyRows(current, offset, rows, index, last, result);
                clear();
                return result;
            }

            @Override
            public CharList toList() {
                return CharList.of(toArray());
            }

            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.CharConsumer<E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);
                try {
                    while (offset < end || nextRow()) {
                        while (offset < end) {
                            action.accept(current[offset++]);
                        }
                    }
                } finally {
                    if (offset == end) {
                        current = null;
                    }
                }
            }
        }

        return new Joined(a[first], snapshotRows(a, first + 1, end - 1), a[end - 1]);
    }

    /**
     * Concatenates multiple byte arrays into a single ByteIterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] a1 = {1, 2};
     * byte[] a2 = {3};
     * ByteIterator iter = Iterators.concat(a1, a2);
     * // iter.nextByte() => 1
     * // iter.nextByte() => 2
     * // iter.nextByte() => 3
     * }</pre>
     *
     * @param a the arrays in encounter order. Null and empty arrays are ignored. Replacing an entry in the
     *          outer array has no effect. Changes inside an array are visible until those elements are read.
     * @return a lazy iterator over the supplied arrays, or an empty iterator if no array has elements
     */
    public static ByteIterator concat(final byte[]... a) {
        int first = 0;
        int end = N.len(a);
        while (first < end && N.isEmpty(a[first])) {
            first++;
        }
        while (end > first && N.isEmpty(a[end - 1])) {
            end--;
        }

        if (first == end) {
            return ByteIterator.EMPTY;
        }

        if (first + 1 == end) {
            return ByteIterator.of(a[first]);
        }

        final class Joined extends ByteIterator implements BatchInput {
            private byte[] current;
            private int offset;
            private int end;
            private byte[][] rows;
            private int index;
            private byte[] last;

            Joined(final byte[] current, final byte[][] rows, final byte[] last) {
                this.current = current;
                end = current.length;
                this.rows = rows;
                this.last = last;
            }

            @Override
            public boolean hasNext() {
                return offset < end || nextRow();
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                if (offset >= end && !nextRow()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final byte[] array = current;
                final int i = offset++;
                if (offset == end) {
                    current = null;
                }
                return array[i];
            }

            private boolean nextRow() {
                offset = 0;
                if (rows != null) {
                    do {
                        current = rows[index];
                        rows[index++] = null;
                    } while (current == null || current.length == 0);

                    if (index == rows.length) {
                        rows = null;
                    }
                } else {
                    current = last;
                    last = null;
                }

                end = current == null ? 0 : current.length;
                return end > 0;
            }

            @Override
            long sizeForCopy() {
                return remainingInRows(rows, index) + (end - offset) + N.len(last);
            }

            private void clear() {
                current = null;
                offset = 0;
                end = 0;
                rows = null;
                last = null;
            }

            @Override
            long advanceBatch(final long limit) {
                if (offset >= end && !nextRow()) {
                    return 0;
                }

                final int count = (int) Math.min(limit, end - offset);
                offset += count;
                if (offset == end) {
                    current = null;
                }
                return count;
            }

            @Override
            public long count() {
                final long size = sizeForCopy();
                clear();
                return size;
            }

            @Override
            public byte[] toArray() {
                final int size = N.checkedResultSize(sizeForCopy());
                final byte[] result = size == 0 ? N.EMPTY_BYTE_ARRAY : new byte[size];
                copyRows(current, offset, rows, index, last, result);
                clear();
                return result;
            }

            @Override
            public ByteList toList() {
                return ByteList.of(toArray());
            }

            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.ByteConsumer<E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);
                try {
                    while (offset < end || nextRow()) {
                        while (offset < end) {
                            action.accept(current[offset++]);
                        }
                    }
                } finally {
                    if (offset == end) {
                        current = null;
                    }
                }
            }
        }

        return new Joined(a[first], snapshotRows(a, first + 1, end - 1), a[end - 1]);
    }

    /**
     * Concatenates multiple short arrays into a single ShortIterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] a1 = {10, 20};
     * short[] a2 = {30};
     * ShortIterator iter = Iterators.concat(a1, a2);
     * // iter.nextShort() => 10
     * // iter.nextShort() => 20
     * // iter.nextShort() => 30
     * }</pre>
     *
     * @param a the arrays in encounter order. Null and empty arrays are ignored. Replacing an entry in the
     *          outer array has no effect. Changes inside an array are visible until those elements are read.
     * @return a lazy iterator over the supplied arrays, or an empty iterator if no array has elements
     */
    public static ShortIterator concat(final short[]... a) {
        int first = 0;
        int end = N.len(a);
        while (first < end && N.isEmpty(a[first])) {
            first++;
        }
        while (end > first && N.isEmpty(a[end - 1])) {
            end--;
        }

        if (first == end) {
            return ShortIterator.EMPTY;
        }

        if (first + 1 == end) {
            return ShortIterator.of(a[first]);
        }

        final class Joined extends ShortIterator implements BatchInput {
            private short[] current;
            private int offset;
            private int end;
            private short[][] rows;
            private int index;
            private short[] last;

            Joined(final short[] current, final short[][] rows, final short[] last) {
                this.current = current;
                end = current.length;
                this.rows = rows;
                this.last = last;
            }

            @Override
            public boolean hasNext() {
                return offset < end || nextRow();
            }

            @Override
            public short nextShort() throws NoSuchElementException {
                if (offset >= end && !nextRow()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final short[] array = current;
                final int i = offset++;
                if (offset == end) {
                    current = null;
                }
                return array[i];
            }

            private boolean nextRow() {
                offset = 0;
                if (rows != null) {
                    do {
                        current = rows[index];
                        rows[index++] = null;
                    } while (current == null || current.length == 0);

                    if (index == rows.length) {
                        rows = null;
                    }
                } else {
                    current = last;
                    last = null;
                }

                end = current == null ? 0 : current.length;
                return end > 0;
            }

            @Override
            long sizeForCopy() {
                return remainingInRows(rows, index) + (end - offset) + N.len(last);
            }

            private void clear() {
                current = null;
                offset = 0;
                end = 0;
                rows = null;
                last = null;
            }

            @Override
            long advanceBatch(final long limit) {
                if (offset >= end && !nextRow()) {
                    return 0;
                }

                final int count = (int) Math.min(limit, end - offset);
                offset += count;
                if (offset == end) {
                    current = null;
                }
                return count;
            }

            @Override
            public long count() {
                final long size = sizeForCopy();
                clear();
                return size;
            }

            @Override
            public short[] toArray() {
                final int size = N.checkedResultSize(sizeForCopy());
                final short[] result = size == 0 ? N.EMPTY_SHORT_ARRAY : new short[size];
                copyRows(current, offset, rows, index, last, result);
                clear();
                return result;
            }

            @Override
            public ShortList toList() {
                return ShortList.of(toArray());
            }

            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.ShortConsumer<E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);
                try {
                    while (offset < end || nextRow()) {
                        while (offset < end) {
                            action.accept(current[offset++]);
                        }
                    }
                } finally {
                    if (offset == end) {
                        current = null;
                    }
                }
            }
        }

        return new Joined(a[first], snapshotRows(a, first + 1, end - 1), a[end - 1]);
    }

    /**
     * Concatenates multiple int arrays into a single IntIterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] a1 = {1, 2};
     * int[] a2 = {3, 4};
     * IntIterator iter = Iterators.concat(a1, a2);
     * // iter.nextInt() => 1
     * // iter.nextInt() => 2
     * // iter.nextInt() => 3
     * // iter.nextInt() => 4
     * }</pre>
     *
     * @param a the arrays in encounter order. Null and empty arrays are ignored. Replacing an entry in the
     *          outer array has no effect. Changes inside an array are visible until those elements are read.
     * @return a lazy iterator over the supplied arrays, or an empty iterator if no array has elements
     */
    public static IntIterator concat(final int[]... a) {
        int first = 0;
        int end = N.len(a);
        while (first < end && N.isEmpty(a[first])) {
            first++;
        }
        while (end > first && N.isEmpty(a[end - 1])) {
            end--;
        }

        if (first == end) {
            return IntIterator.EMPTY;
        }

        if (first + 1 == end) {
            return IntIterator.of(a[first]);
        }

        final class Joined extends IntIterator implements BatchInput {
            private int[] current;
            private int offset;
            private int end;
            private int[][] rows;
            private int index;
            private int[] last;

            Joined(final int[] current, final int[][] rows, final int[] last) {
                this.current = current;
                end = current.length;
                this.rows = rows;
                this.last = last;
            }

            @Override
            public boolean hasNext() {
                return offset < end || nextRow();
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (offset >= end && !nextRow()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final int[] array = current;
                final int i = offset++;
                if (offset == end) {
                    current = null;
                }
                return array[i];
            }

            private boolean nextRow() {
                offset = 0;
                if (rows != null) {
                    do {
                        current = rows[index];
                        rows[index++] = null;
                    } while (current == null || current.length == 0);

                    if (index == rows.length) {
                        rows = null;
                    }
                } else {
                    current = last;
                    last = null;
                }

                end = current == null ? 0 : current.length;
                return end > 0;
            }

            @Override
            long sizeForCopy() {
                return remainingInRows(rows, index) + (end - offset) + N.len(last);
            }

            private void clear() {
                current = null;
                offset = 0;
                end = 0;
                rows = null;
                last = null;
            }

            @Override
            long advanceBatch(final long limit) {
                if (offset >= end && !nextRow()) {
                    return 0;
                }

                final int count = (int) Math.min(limit, end - offset);
                offset += count;
                if (offset == end) {
                    current = null;
                }
                return count;
            }

            @Override
            public long count() {
                final long size = sizeForCopy();
                clear();
                return size;
            }

            @Override
            public int[] toArray() {
                final int size = N.checkedResultSize(sizeForCopy());
                final int[] result = size == 0 ? N.EMPTY_INT_ARRAY : new int[size];
                copyRows(current, offset, rows, index, last, result);
                clear();
                return result;
            }

            @Override
            public IntList toList() {
                return IntList.of(toArray());
            }

            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.IntConsumer<E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);
                try {
                    while (offset < end || nextRow()) {
                        while (offset < end) {
                            action.accept(current[offset++]);
                        }
                    }
                } finally {
                    if (offset == end) {
                        current = null;
                    }
                }
            }
        }

        return new Joined(a[first], snapshotRows(a, first + 1, end - 1), a[end - 1]);
    }

    /**
     * Concatenates multiple long arrays into a single LongIterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] a1 = {1L, 2L};
     * long[] a2 = {3L};
     * LongIterator iter = Iterators.concat(a1, a2);
     * // iter.nextLong() => 1L
     * // iter.nextLong() => 2L
     * // iter.nextLong() => 3L
     * }</pre>
     *
     * @param a the arrays in encounter order. Null and empty arrays are ignored. Replacing an entry in the
     *          outer array has no effect. Changes inside an array are visible until those elements are read.
     * @return a lazy iterator over the supplied arrays, or an empty iterator if no array has elements
     */
    public static LongIterator concat(final long[]... a) {
        int first = 0;
        int end = N.len(a);
        while (first < end && N.isEmpty(a[first])) {
            first++;
        }
        while (end > first && N.isEmpty(a[end - 1])) {
            end--;
        }

        if (first == end) {
            return LongIterator.EMPTY;
        }

        if (first + 1 == end) {
            return LongIterator.of(a[first]);
        }

        final class Joined extends LongIterator implements BatchInput {
            private long[] current;
            private int offset;
            private int end;
            private long[][] rows;
            private int index;
            private long[] last;

            Joined(final long[] current, final long[][] rows, final long[] last) {
                this.current = current;
                end = current.length;
                this.rows = rows;
                this.last = last;
            }

            @Override
            public boolean hasNext() {
                return offset < end || nextRow();
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                if (offset >= end && !nextRow()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final long[] array = current;
                final int i = offset++;
                if (offset == end) {
                    current = null;
                }
                return array[i];
            }

            private boolean nextRow() {
                offset = 0;
                if (rows != null) {
                    do {
                        current = rows[index];
                        rows[index++] = null;
                    } while (current == null || current.length == 0);

                    if (index == rows.length) {
                        rows = null;
                    }
                } else {
                    current = last;
                    last = null;
                }

                end = current == null ? 0 : current.length;
                return end > 0;
            }

            @Override
            long sizeForCopy() {
                return remainingInRows(rows, index) + (end - offset) + N.len(last);
            }

            private void clear() {
                current = null;
                offset = 0;
                end = 0;
                rows = null;
                last = null;
            }

            @Override
            long advanceBatch(final long limit) {
                if (offset >= end && !nextRow()) {
                    return 0;
                }

                final int count = (int) Math.min(limit, end - offset);
                offset += count;
                if (offset == end) {
                    current = null;
                }
                return count;
            }

            @Override
            public long count() {
                final long size = sizeForCopy();
                clear();
                return size;
            }

            @Override
            public long[] toArray() {
                final int size = N.checkedResultSize(sizeForCopy());
                final long[] result = size == 0 ? N.EMPTY_LONG_ARRAY : new long[size];
                copyRows(current, offset, rows, index, last, result);
                clear();
                return result;
            }

            @Override
            public LongList toList() {
                return LongList.of(toArray());
            }

            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.LongConsumer<E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);
                try {
                    while (offset < end || nextRow()) {
                        while (offset < end) {
                            action.accept(current[offset++]);
                        }
                    }
                } finally {
                    if (offset == end) {
                        current = null;
                    }
                }
            }
        }

        return new Joined(a[first], snapshotRows(a, first + 1, end - 1), a[end - 1]);
    }

    /**
     * Concatenates multiple float arrays into a single FloatIterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] a1 = {1.1f};
     * float[] a2 = {2.2f};
     * FloatIterator iter = Iterators.concat(a1, a2);
     * // iter.nextFloat() => 1.1f
     * // iter.nextFloat() => 2.2f
     * }</pre>
     *
     * @param a the arrays in encounter order. Null and empty arrays are ignored. Replacing an entry in the
     *          outer array has no effect. Changes inside an array are visible until those elements are read.
     * @return a lazy iterator over the supplied arrays, or an empty iterator if no array has elements
     */
    public static FloatIterator concat(final float[]... a) {
        int first = 0;
        int end = N.len(a);
        while (first < end && N.isEmpty(a[first])) {
            first++;
        }
        while (end > first && N.isEmpty(a[end - 1])) {
            end--;
        }

        if (first == end) {
            return FloatIterator.EMPTY;
        }

        if (first + 1 == end) {
            return FloatIterator.of(a[first]);
        }

        final class Joined extends FloatIterator implements BatchInput {
            private float[] current;
            private int offset;
            private int end;
            private float[][] rows;
            private int index;
            private float[] last;

            Joined(final float[] current, final float[][] rows, final float[] last) {
                this.current = current;
                end = current.length;
                this.rows = rows;
                this.last = last;
            }

            @Override
            public boolean hasNext() {
                return offset < end || nextRow();
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                if (offset >= end && !nextRow()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final float[] array = current;
                final int i = offset++;
                if (offset == end) {
                    current = null;
                }
                return array[i];
            }

            private boolean nextRow() {
                offset = 0;
                if (rows != null) {
                    do {
                        current = rows[index];
                        rows[index++] = null;
                    } while (current == null || current.length == 0);

                    if (index == rows.length) {
                        rows = null;
                    }
                } else {
                    current = last;
                    last = null;
                }

                end = current == null ? 0 : current.length;
                return end > 0;
            }

            @Override
            long sizeForCopy() {
                return remainingInRows(rows, index) + (end - offset) + N.len(last);
            }

            private void clear() {
                current = null;
                offset = 0;
                end = 0;
                rows = null;
                last = null;
            }

            @Override
            long advanceBatch(final long limit) {
                if (offset >= end && !nextRow()) {
                    return 0;
                }

                final int count = (int) Math.min(limit, end - offset);
                offset += count;
                if (offset == end) {
                    current = null;
                }
                return count;
            }

            @Override
            public long count() {
                final long size = sizeForCopy();
                clear();
                return size;
            }

            @Override
            public float[] toArray() {
                final int size = N.checkedResultSize(sizeForCopy());
                final float[] result = size == 0 ? N.EMPTY_FLOAT_ARRAY : new float[size];
                copyRows(current, offset, rows, index, last, result);
                clear();
                return result;
            }

            @Override
            public FloatList toList() {
                return FloatList.of(toArray());
            }

            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.FloatConsumer<E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);
                try {
                    while (offset < end || nextRow()) {
                        while (offset < end) {
                            action.accept(current[offset++]);
                        }
                    }
                } finally {
                    if (offset == end) {
                        current = null;
                    }
                }
            }
        }

        return new Joined(a[first], snapshotRows(a, first + 1, end - 1), a[end - 1]);
    }

    /**
     * Concatenates multiple double arrays into a single DoubleIterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] a1 = {1.1};
     * double[] a2 = {2.2, 3.3};
     * DoubleIterator iter = Iterators.concat(a1, a2);
     * // iter.nextDouble() => 1.1
     * // iter.nextDouble() => 2.2
     * // iter.nextDouble() => 3.3
     * }</pre>
     *
     * @param a the arrays in encounter order. Null and empty arrays are ignored. Replacing an entry in the
     *          outer array has no effect. Changes inside an array are visible until those elements are read.
     * @return a lazy iterator over the supplied arrays, or an empty iterator if no array has elements
     */
    public static DoubleIterator concat(final double[]... a) {
        int first = 0;
        int end = N.len(a);
        while (first < end && N.isEmpty(a[first])) {
            first++;
        }
        while (end > first && N.isEmpty(a[end - 1])) {
            end--;
        }

        if (first == end) {
            return DoubleIterator.EMPTY;
        }

        if (first + 1 == end) {
            return DoubleIterator.of(a[first]);
        }

        final class Joined extends DoubleIterator implements BatchInput {
            private double[] current;
            private int offset;
            private int end;
            private double[][] rows;
            private int index;
            private double[] last;

            Joined(final double[] current, final double[][] rows, final double[] last) {
                this.current = current;
                end = current.length;
                this.rows = rows;
                this.last = last;
            }

            @Override
            public boolean hasNext() {
                return offset < end || nextRow();
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                if (offset >= end && !nextRow()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final double[] array = current;
                final int i = offset++;
                if (offset == end) {
                    current = null;
                }
                return array[i];
            }

            private boolean nextRow() {
                offset = 0;
                if (rows != null) {
                    do {
                        current = rows[index];
                        rows[index++] = null;
                    } while (current == null || current.length == 0);

                    if (index == rows.length) {
                        rows = null;
                    }
                } else {
                    current = last;
                    last = null;
                }

                end = current == null ? 0 : current.length;
                return end > 0;
            }

            @Override
            long sizeForCopy() {
                return remainingInRows(rows, index) + (end - offset) + N.len(last);
            }

            private void clear() {
                current = null;
                offset = 0;
                end = 0;
                rows = null;
                last = null;
            }

            @Override
            long advanceBatch(final long limit) {
                if (offset >= end && !nextRow()) {
                    return 0;
                }

                final int count = (int) Math.min(limit, end - offset);
                offset += count;
                if (offset == end) {
                    current = null;
                }
                return count;
            }

            @Override
            public long count() {
                final long size = sizeForCopy();
                clear();
                return size;
            }

            @Override
            public double[] toArray() {
                final int size = N.checkedResultSize(sizeForCopy());
                final double[] result = size == 0 ? N.EMPTY_DOUBLE_ARRAY : new double[size];
                copyRows(current, offset, rows, index, last, result);
                clear();
                return result;
            }

            @Override
            public DoubleList toList() {
                return DoubleList.of(toArray());
            }

            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.DoubleConsumer<E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);
                try {
                    while (offset < end || nextRow()) {
                        while (offset < end) {
                            action.accept(current[offset++]);
                        }
                    }
                } finally {
                    if (offset == end) {
                        current = null;
                    }
                }
            }
        }

        return new Joined(a[first], snapshotRows(a, first + 1, end - 1), a[end - 1]);
    }

    // Only the library's own concat wrappers expose their cursor. A leaf may be an
    // ordinary Iterator, a specialized primitive or tuple iterator, or an Enumeration.
    interface Concatenated<I> {
        ConcatCursor<I> concatCursor();

        // Cycle detection must inspect only the currently selected slot.
        default I selectedInput() {
            return concatCursor().currentSource();
        }
    }

    // Keep each view on the active path because an intermediate limit may
    // also be consumed directly by the caller.
    private record ConcatLimit(ImmutableIterator.Limit<?> view, int depth, ConcatLimit previous) {
        // A read-only view may hide another limit or a concatenation. Factories
        // must only open when actually descending from the selected input.
        static Iterator<?> unwrap(Iterator<?> input, final boolean resolve) {
            while (input instanceof ImmutableIterator<?> iterator) {
                if (iterator instanceof ObjIterator.IteratorView<?> view) {
                    input = view.input();
                } else {
                    final ImmutableIterator.DeferredSource<?> deferred = iterator.deferredSource();
                    if (deferred == null) {
                        break;
                    }
                    input = resolve ? deferred.resolve(input) : deferred.peek();
                }
            }
            return input;
        }

        int exhaustedDepth(final ConcatLimit stop) {
            int exhausted = 0;
            for (ConcatLimit step = this; step != stop; step = step.previous) {
                if (step.view.remaining() == 0) {
                    exhausted = step.depth;
                }
            }
            return exhausted;
        }

        long allowed(long requested, final ConcatLimit stop) {
            for (ConcatLimit step = this; step != stop; step = step.previous) {
                requested = Math.min(requested, step.view.remaining());
            }
            return requested;
        }

        void adjust(final long count, final int reservations) {
            adjust(count, reservations, null);
        }

        void adjust(final long count, final int reservations, final ConcatLimit stop) {
            for (ConcatLimit step = this; step != stop; step = step.previous) {
                step.view.adjust(count, reservations);
            }
        }
    }

    // Only limits closer to the source than the pending offset participate in
    // a skip. An outer limit starts counting after its own prefix has been skipped.
    private record ConcatSkip(ImmutableIterator.Skip view, int depth, ConcatLimit outer, ConcatSkip previous) {
    }

    private static boolean nestedInput(final Object input) {
        if (input instanceof Concatenated<?>) {
            return true;
        }
        if (!(input instanceof ImmutableIterator.Forwarding) || !(input instanceof Iterator<?> iterator)) {
            return false;
        }

        Iterator<?> source = ConcatLimit.unwrap(iterator, false);
        while (source instanceof ImmutableIterator.Skip view) {
            if (source instanceof ImmutableIterator.Limit<?> limit && limit.remaining() == 0) {
                return false;
            }
            source = ConcatLimit.unwrap(view.input(), false);
            if (source == null) {
                return true; // An unopened factory may provide a nested concatenation.
            }
        }
        return source instanceof Concatenated<?>;
    }

    // Rows and cycles can advance a prefix without knowing the total
    // size. A bounded traversal must still preserve any user callbacks.
    interface BatchInput {
        default boolean canAdvanceDirectly() {
            return true;
        }
    }

    // Outside a resolved group or suffix, advancing may run a callback and must reserve only one position.
    interface ConditionalBatchInput extends BatchInput {
        @Override
        boolean canAdvanceDirectly();
    }

    // Unknown-size iterators with compact runs can supply a smaller snapshot for
    // a hash set. Keep ordinary cursors on the usual exact preallocation path.
    static boolean canSnapshotRuns(final Iterator<?> source) {
        final Iterator<?> input = readySource(source);
        return input instanceof ConcatIterator<?> || input instanceof ImmutableIterator.IndependentRuns;
    }

    // Inspect only the selected finite run. A cycle advertising Long.MAX_VALUE
    // can be infinite, and a user key can observe each call to hashCode().
    static boolean hasScalarRun(final Iterator<?> source) {
        Iterator<?> input = readySource(source);
        while (input instanceof ConcatIterator<?> joined) {
            input = readySource(joined.selectedInput());
        }
        return input instanceof RepeatedValueIterator<?> repeat ? N.isBuiltinScalar(repeat.element()) : Multiset.hasScalarRun(input);
    }

    private static Iterator<?> readySource(Iterator<?> source) {
        // Only look through resolved, transparent wrappers. A running offset
        // or an unopened supplier must retain control of the next read.
        while (source instanceof ImmutableIterator.Forwarding view) {
            if (view instanceof ImmutableIterator.Skip skip && skip.offset() != ImmutableIterator.Skip.READY) {
                return null;
            }
            source = view.input();
        }
        return source;
    }

    private static boolean canAdvanceBatch(final Iterator<?> input) {
        final Iterator<?> source = readySource(input);
        return source instanceof BatchInput batch && batch.canAdvanceDirectly()
                || source instanceof ImmutableIterator<?> cursor && (cursor.fixedBatchSize() >= 0 || cursor.repeatedPrefixSize() > 0)
                || source instanceof IteratorEx<?> series && ObjIteratorEx.tryAdvanceSeries(series, 0) >= 0;
    }

    // Only the outermost cursor owns the path and its bounds. Its inputs share
    // an invalidation flag but never a reference to the path or their parents.
    private static final class ConcatPath<I> {
        final ArrayList<ConcatCursor<? extends I>> nodes = new ArrayList<>(4);
        ConcatLimit limits;
        ConcatSkip skips;

        // Only callback-free containers report a known last input.
        boolean atLastSource(final ConcatCursor<I> root) {
            if (skips != null || !root.atLastSource()) {
                return false;
            }
            for (int i = nodes.size() - 1; i >= 0; i--) {
                if (!nodes.get(i).atLastSource()) {
                    return false;
                }
            }
            return true;
        }

        boolean hasActiveSkip() {
            for (ConcatSkip step = skips; step != null; step = step.previous) {
                if (step.view.offset() == ImmutableIterator.Skip.SKIPPING) {
                    return true;
                }
            }
            return false;
        }

        boolean trimExhausted() {
            // Do not unwind limits or drop skips while a pending skip is actively running:
            // advanceLeaf may have temporarily reserved a nested limit down to 0, and
            // seek() must reach hasPendingSkip() so the SKIPPING reentrancy guard fires
            // without mutating path or clobbering the active skip offset.
            if (limits == null || hasActiveSkip()) {
                return false;
            }
            final int depth = limits.exhaustedDepth(skips == null ? null : skips.outer);
            if (depth == 0) {
                return false;
            }

            // A read here or through an alias spent a quota. Only unwind to
            // that depth, retaining all enclosing views and their allowances.
            dropBounds(depth);
            while (nodes.size() >= depth) {
                nodes.removeLast().leave();
            }
            return true;
        }

        boolean dropBounds(final int depth) {
            if ((limits == null || limits.depth < depth) && (skips == null || skips.depth < depth)) {
                return false;
            }
            while (skips != null && skips.depth >= depth) {
                ImmutableIterator.checkSelection(skips.view.offset() == ImmutableIterator.Skip.SKIPPING);
                // Exhaustion during a skip satisfies its remaining offset. A
                // live final source may provide more data on a later traversal.
                skips.view.updateOffset(ImmutableIterator.Skip.READY);
                skips = skips.previous;
            }
            while (limits != null && limits.depth >= depth) {
                limits = limits.previous;
            }
            return true;
        }

        boolean hasPendingSkip() {
            while (skips != null && skips.view.offset() <= 0) {
                ImmutableIterator.checkSelection(skips.view.offset() == ImmutableIterator.Skip.SKIPPING);
                if (skips.view.offset() == 0) {
                    skips.view.updateOffset(ImmutableIterator.Skip.READY);
                }
                skips = skips.previous;
            }
            return skips != null;
        }
    }

    // Flat object and primitive iterators keep their direct traversal until they enter
    // another concat or become part of one. The cursor then owns the same remaining
    // inputs, so aliases and bulk traversal share a single position. Array-backed
    // joins clear each slot as it is selected, freeing references to earlier sources.
    abstract static class ConcatCursor<I> {
        I current;
        private boolean leaf;
        private ConcatPath<I> path;
        private Traversal traversal;

        // A callback in hasNext() can consume the last value through this same
        // concatenation without changing the active input. Only a read invalidates
        // a probe. A nested hasNext() on its own needs no retry.
        int readVersion;

        // All nodes on a cached path share this state, without holding references back to
        // their parents. Advancing an inner concat separately invalidates the outer path.
        private static final class Traversal {
            int reads;
            boolean valid = true;
            boolean ended;
            boolean selecting;
        }

        final void recordRead() {
            readVersion++;
            if (path != null) {
                traversal.reads++;
            }
        }

        // While attached, a child stores its version relative to the shared
        // read count. Restoring the current count on exit invalidates a probe
        // if the parent read a value, without walking every child on each read.
        private void attach(final Traversal parent) {
            detach();
            traversal = parent;
            readVersion -= parent.reads;
        }

        private void leave() {
            if (path == null) {
                readVersion += traversal.reads;
            }
            traversal = null;
        }

        final void resumeAt(final I input) {
            current = input;
            leaf = input != null && !nestedInput(input);
        }

        abstract boolean pollCurrent();

        // Leave current in place at the end. The final input can report more elements later.
        abstract boolean advanceSource();

        // Opening the next source can run user code. A read through an
        // intermediate iterator must not detach part of this path while
        // its source selection is still in progress.
        private boolean selectNextSource() {
            final Traversal active = traversal;
            if (active == null) {
                return advanceSource();
            }
            ImmutableIterator.checkSelection(active.selecting);
            active.selecting = true;
            try {
                return advanceSource();
            } finally {
                active.selecting = false;
            }
        }

        // After advanceSource() returns false, an iterator over a live
        // collection of inputs may still supply another source later.
        boolean hasFixedTail() {
            return true;
        }

        // Only inspect sources with a callback-free probe. This is a
        // hint for reusing a path, never a reason to detach a live tail.
        boolean atLastSource() {
            return false;
        }

        final boolean onLastInput() {
            return path == null ? atLastSource() : path.atLastSource(this);
        }

        final boolean permanentlyFinished() {
            return onLastInput() && finished(currentSource());
        }

        // A list iterator can move backwards even after its fixed forward
        // count reaches zero. Read-only wrappers do not prevent this through
        // another reference. A limit can only detach permanently outside a
        // reservation, including a tighter limit nested under another one.
        static boolean finished(Object input) {
            while (true) {
                if (input instanceof ListIterator<?>) {
                    return false;
                } else if (input instanceof ImmutableIterator.Limit<?> limit) {
                    input = limit.input();
                } else if (input instanceof ObjIterator.IteratorView<?> view) {
                    input = view.input();
                } else {
                    return input == null || input instanceof ImmutableIterator<?> fixed && fixed.fixedBatchSize() == 0;
                }
            }
        }

        @SuppressWarnings("unchecked")
        private void bypass(final ConcatCursor<?> child) {
            // A finished array or enumeration can never select a different input.
            // Keep polling its live tail directly, releasing the exhausted wrappers
            // and avoiding a fresh traversal stack on every subsequent EOF check.
            // The child's own inputs are also valid inputs of this parent.
            current = (I) child.current;
            leaf = child.leaf;
        }

        // Enumerations poll a direct leaf in their own specialized method.
        final I direct() {
            return leaf && traversal == null ? current : null;
        }

        final boolean advance() {
            return seek(true, leaf && traversal == null) != null;
        }

        final boolean hasNext() {
            // Once an input is selected, most probes need no stack maintenance.
            if (!resetInvalidPath()) {
                final ConcatCursor<? extends I> node = active();
                if (node.leaf && (path == null || path.skips == null)) {
                    final I input = node.current;
                    final int version = readVersion;
                    final Traversal before = traversal;
                    final boolean available = node.pollCurrent();
                    if (before != null && before.ended && traversal == null) {
                        return available && version == readVersion && retainsLeaf(node, input) && seek(false, false) != null;
                    }
                    if (version == readVersion && stillCurrent(node, input)) {
                        return available || seek(true, true) != null;
                    }
                }
            }
            return seek(true, false) != null;
        }

        private boolean stillCurrent(final ConcatCursor<? extends I> node, final I input) {
            return !resetInvalidPath() && node == active() && input == node.current;
        }

        // After a nested probe ends this traversal, verify that 'this' still leads to 'node'
        // (or 'input') rather than an exhausted sibling leaf bypassed into 'this.current'.
        private boolean retainsLeaf(final ConcatCursor<? extends I> node, final I input) {
            if (node.current != input) {
                return false;
            }
            if (leaf) {
                return current == input;
            }

            Object cursor = current;
            while (cursor != null) {
                if (cursor instanceof Concatenated<?> joined) {
                    final ConcatCursor<?> child = joined.concatCursor();
                    if (child == this) {
                        return false;
                    }
                    if (child == node) {
                        return true;
                    }
                    if (child.leaf) {
                        return child.current == input;
                    }
                    cursor = child.current;
                } else if (cursor instanceof ImmutableIterator.Forwarding view) {
                    if (view instanceof ImmutableIterator.Limit<?> limit && limit.remaining() == 0) {
                        return false;
                    }
                    cursor = view.input();
                } else {
                    return false;
                }
            }

            return false;
        }

        final I nextSource() throws NoSuchElementException {
            final I source = seek(true, false);
            if (source == null) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return source;
        }

        final I currentSource() {
            if (traversal == null) {
                return current;
            }

            return traversal.valid ? active().current : null;
        }

        final I selectedLeaf() {
            if (traversal == null) {
                return leaf ? current : null;
            }
            if (resetInvalidPath() || path.skips != null) {
                return null;
            }

            final ConcatCursor<? extends I> node = active();
            return node.leaf ? node.current : null;
        }

        // Bulk operations drain the current input themselves. Do not probe it a second
        // time before the drain, or poll it again when moving to the next source.
        final I firstBatch() {
            return seek(false, false);
        }

        final I nextBatch(final I drained) {
            // A callback may already have crossed an input boundary. In that case
            // continue at the new input instead of advancing past its unread suffix.
            return drained == currentSource() ? seek(true, true) : firstBatch();
        }

        private ConcatCursor<? extends I> active() {
            return path == null || path.nodes.isEmpty() ? this : path.nodes.getLast();
        }

        final ConcatLimit limits() {
            return path == null ? null : path.limits;
        }

        private void detach() {
            if (traversal != null) {
                ImmutableIterator.checkSelection(traversal.selecting);
                traversal.valid = false;
                leave();
                path = null;
            }
        }

        final boolean resetInvalidPath() {
            if (traversal != null && (path == null || !traversal.valid)) {
                // This cursor was a child of another traversal, or a child moved independently.
                detach();
                return true;
            }
            return path != null && path.trimExhausted();
        }

        // Return the nested cursor, this node if a deferred input resolved to
        // an ordinary leaf, or null if a shared allowance is already spent.
        private ConcatCursor<? extends I> descend(final ConcatCursor<? extends I> node) {
            final ConcatLimit outer = limits();
            final ConcatSkip pending = path == null ? null : path.skips;
            if (node.current instanceof Concatenated<?> direct) {
                return enter(direct, outer, pending);
            }

            Iterator<?> source = ConcatLimit.unwrap((Iterator<?>) node.current, true);
            ConcatLimit selectedLimits = outer;
            ConcatSkip selectedSkips = pending;
            final int depth = path == null ? 1 : path.nodes.size() + 1;

            // A generic limit can wrap primitive or tuple views. Each view
            // owns a separate allowance even when they share the same input.
            while (source instanceof ImmutableIterator.Skip bound) {
                ImmutableIterator.checkSelection(bound.offset() == ImmutableIterator.Skip.SKIPPING);
                if (bound instanceof ImmutableIterator.Limit<?> limit) {
                    if (limit.remaining() == 0) {
                        return null;
                    }
                    selectedLimits = new ConcatLimit(limit, depth, selectedLimits);
                }
                if (bound.offset() >= 0) {
                    selectedSkips = new ConcatSkip(bound, depth, selectedLimits, selectedSkips);
                }
                source = ConcatLimit.unwrap(bound.input(), true);
            }

            if (source instanceof Concatenated<?> nested) {
                return enter(nested, selectedLimits, selectedSkips);
            }
            node.leaf = true;
            return node;
        }

        private ConcatCursor<? extends I> enter(final Concatenated<?> nested, final ConcatLimit selectedLimits, final ConcatSkip selectedSkips) {
            // Each nested input has the same source type as its parent or a subtype.
            @SuppressWarnings("unchecked")
            final ConcatCursor<? extends I> child = (ConcatCursor<? extends I>) nested.concatCursor();
            if (child == this || traversal != null && traversal == child.traversal) {
                throw new IllegalStateException("A concatenation cannot contain itself");
            }

            if (path == null) {
                path = new ConcatPath<>();
                traversal = new Traversal();
            }
            child.attach(traversal);
            path.nodes.add(child);
            path.limits = selectedLimits;
            path.skips = selectedSkips;
            return child;
        }

        private ConcatCursor<? extends I> ascend() {
            final ConcatCursor<? extends I> child = path.nodes.removeLast();
            child.leave();
            final ConcatCursor<? extends I> parent = active();
            // A live final input must still obey its limit on refill.
            final boolean bounded = path.dropBounds(path.nodes.size() + 1);
            if ((!bounded || finished(child.current)) && child.hasFixedTail()) {
                parent.bypass(child);
            }
            return parent;
        }

        private boolean skipPending(final ConcatCursor<? extends I> node, final I input) {
            final ConcatSkip pending = path.skips;
            final int version = readVersion;
            long left = pending.view.offset();
            pending.view.updateOffset(ImmutableIterator.Skip.SKIPPING);
            try {
                final boolean available = node.pollCurrent();
                if (!stillCurrent(node, input) || readVersion != version) {
                    return true;
                }
                if (!available) {
                    return false;
                }

                final long advanced = advanceLeaf((Iterator<?>) input, left, pending.outer);
                left -= advanced;
                return advanced > 0;
            } finally {
                pending.view.updateOffset(left == 0 ? ImmutableIterator.Skip.READY : left);
            }
        }

        // A successful probe already selected the leaf. Only that leaf may be
        // consumed, since a later input can refer to the same cursor.
        final long advanceLeaf(final Iterator<?> source, final long limit, final ConcatLimit stop) {
            final boolean batch = canAdvanceBatch(source);
            final ConcatLimit reserved = limits();
            final long requested = batch ? limit : 1;
            final long allowed = reserved == null ? requested : reserved.allowed(requested, stop);
            if (allowed == 0) {
                return 0;
            }
            if (reserved != null) {
                reserved.adjust(allowed, 1, stop);
            }

            long advanced = 0;
            try {
                if (batch) {
                    advanced = Iterators.advanceBatch(source, allowed);
                } else {
                    IteratorCursor.consume(source);
                    advanced = 1;
                }
                if (advanced > 0) {
                    recordRead();
                }
                return advanced;
            } finally {
                if (reserved != null) {
                    reserved.adjust(advanced - allowed, -1, stop);
                }
            }
        }

        private I seek(boolean poll, boolean advance) {
            if (resetInvalidPath()) {
                advance = false;
            }

            ConcatCursor<? extends I> node = active();

            while (true) {
                if (!advance && node.current != null) {
                    if (!node.leaf) {
                        final ConcatCursor<? extends I> child = descend(node);
                        if (child == null) {
                            advance = true;
                        } else {
                            node = child;
                        }
                        continue;
                    }

                    final I input = node.current;
                    if (path != null && path.hasPendingSkip()) {
                        advance = !skipPending(node, input);
                        if (resetInvalidPath()) {
                            advance = false;
                        }
                        node = active();
                        continue;
                    }

                    if (!poll) {
                        return input;
                    }

                    final int version = readVersion;
                    final Traversal before = traversal;
                    final boolean available = node.pollCurrent();
                    // A nested read can change either the leaf or the path to it.
                    if (before != null && before.ended && traversal == null) {
                        return available && version == readVersion && retainsLeaf(node, input) ? seek(false, false) : null;
                    }
                    if (!stillCurrent(node, input) || version != readVersion) {
                        node = active();
                        continue;
                    }
                    if (available) {
                        return input;
                    }
                }

                // A live final source can refill. Keep its limits across failed probes.
                if (path != null && path.limits != null && !finished(node.current) && path.atLastSource(this)) {
                    return null;
                }

                poll = true;
                advance = false;

                while (!node.selectNextSource()) {
                    if (node == this) {
                        // A callback can complete the scan through a live collection
                        // of inputs. Reopening it during the same probe could repeat
                        // that callback forever. A later probe may find new data.
                        if (traversal != null) {
                            traversal.ended = true;
                        }
                        path = null;
                        traversal = null;
                        return null;
                    }

                    node = ascend();
                }

                node.leaf = node.current != null && !nestedInput(node.current);
                if (node == this && leaf) {
                    path = null;
                    traversal = null;
                }
            }
        }
    }

    private abstract static class IteratorCursor<I extends Iterator<?>> extends ConcatCursor<I> {
        @Override
        final boolean pollCurrent() {
            return current.hasNext();
        }

        // A user-supplied count() can consume an entire range in constant time.
        // Keep custom bulk implementations. Scalar defaults (including the
        // bridge on ObjIterator) must validate each probe before consuming it.
        private static final ClassValue<Boolean> SCALAR_COUNT = new ClassValue<>() {
            @Override
            protected Boolean computeValue(final Class<?> type) {
                try {
                    final Class<?> owner = type.getMethod("count").getDeclaringClass();
                    return owner == ImmutableIterator.class || owner == ObjIterator.class || owner == IntIterator.class || owner == LongIterator.class
                            || owner == CharIterator.class || owner == ShortIterator.class || owner == ByteIterator.class || owner == FloatIterator.class
                            || owner == DoubleIterator.class || owner == BooleanIterator.class || owner == BiIterator.class || owner == TriIterator.class;
                } catch (final NoSuchMethodException | LinkageError | SecurityException e) {
                    return false;
                }
            }
        };

        static boolean usesScalarCount(Iterator<?> input) {
            // Only inspect already-resolved links without side effects. Calling CountView.resolveCountInput()
            // here would execute a pending SkippedIterator skip, causing count() to re-poll an exhausted source.
            while (input instanceof ImmutableIterator<?> cursor) {
                if (cursor instanceof ImmutableIterator.Skip bound) {
                    if (bound.offset() != ImmutableIterator.Skip.READY) {
                        return false;
                    }
                    input = bound.input();
                } else if (cursor instanceof ImmutableIterator.ReadOnlyView view) {
                    input = view.input();
                } else if (cursor.deferredSource() != null) {
                    input = cursor.deferredSource().peek();
                } else {
                    return cursor instanceof MappedIterator<?, ?> || cursor instanceof SkipPrefixIterator<?> prefix && !prefix.canAdvanceDirectly()
                            || !(cursor instanceof ObjIterator.Batched<?> || cursor instanceof IteratorEx<?>) && cursor.fixedBatchSize() < 0
                                    && SCALAR_COUNT.get(cursor.getClass());
                }
            }
            return input != null && !InternalUtil.isPlainListIterator(input);
        }

        // A failed selection can leave this source on the scalar path. After a successful
        // probe the predicate is gone and a fixed suffix may be safe to advance in one batch.
        private static boolean canCountPrefixBatch(final Iterator<?> source) {
            return readySource(source) instanceof SkipPrefixIterator<?> prefix && prefix.canAdvanceDirectly();
        }

        final ConcatLimit reserve() {
            final ConcatLimit reserved = limits();
            if (reserved != null) {
                reserved.adjust(1, 1);
            }
            return reserved;
        }

        final void finish(final ConcatLimit reserved, final boolean delivered) {
            if (reserved != null) {
                reserved.adjust(delivered ? 0 : -1, -1);
            }
            if (delivered) {
                recordRead();
            }
        }

        final <R> R readLimited(final Function<I, R> read) {
            final ConcatLimit reserved = reserve();
            boolean delivered = false;
            try {
                final R result = read.apply(currentSource());
                delivered = true;
                return result;
            } finally {
                finish(reserved, delivered);
            }
        }

        final long count(final long initial) {
            return count(initial, -1);
        }

        final long count(final long initial, final long cap) {
            long total = initial;

            for (I source = firstBatch(); source != null; source = nextBatch(source)) {
                if (limits() != null || usesScalarCount(source)) {
                    boolean first = true;
                    while (pollBatch(source)) {
                        // The same leaf can be selected again through another view
                        // during the probe. Recheck its active limits before reading.
                        final boolean unbounded = limits() == null;
                        if (unbounded && (!first || !canCountPrefixBatch(source))) {
                            consume(source);
                            recordRead();
                            total = addCount(total, 1, cap);
                        } else {
                            // A scalar count stops just after reading the first overflowing element.
                            final long limit = unbounded && total > 0 && cap < 0 ? Long.MAX_VALUE - total + 1 : Long.MAX_VALUE;
                            final long step = advanceLeaf(source, limit, null);
                            if (step == 0) {
                                break;
                            }
                            total = addCount(total, step, cap);
                        }
                        first = false;
                    }
                } else {
                    final long before = total;
                    total = addToCount(total, source, cap);
                    if (total != before) {
                        recordRead();
                    }
                }
            }
            return total;
        }

        final boolean pollBatch(final I source) {
            // Stop at an input boundary, even if a callback crossed it.
            while (source == currentSource() && !resetInvalidPath()) {
                final int version = readVersion;
                if (!source.hasNext() || source != currentSource()) {
                    return false;
                }
                if (!resetInvalidPath() && readVersion == version) {
                    return true;
                }
            }
            return false;
        }

        private static void consume(final Iterator<?> source) {
            if (source instanceof BiIterator<?, ?> pairs) {
                pairs.next((a, b) -> {
                });
            } else if (source instanceof TriIterator<?, ?, ?> triples) {
                triples.next((a, b, c) -> {
                });
            } else if (source instanceof BooleanIterator values) {
                values.nextBoolean();
            } else if (source instanceof CharIterator values) {
                values.nextChar();
            } else if (source instanceof ByteIterator values) {
                values.nextByte();
            } else if (source instanceof ShortIterator values) {
                values.nextShort();
            } else if (source instanceof IntIterator values) {
                values.nextInt();
            } else if (source instanceof LongIterator values) {
                values.nextLong();
            } else if (source instanceof FloatIterator values) {
                values.nextFloat();
            } else if (source instanceof DoubleIterator values) {
                values.nextDouble();
            } else {
                source.next();
            }
        }
    }

    // Keep direct polling and counting specialized. Sharing the call sites
    // across all primitive types prevents inlining their leaf operations.
    private static boolean hasUndrainedSource(final Iterator<?> current, final Iterator<?> drained) {
        return current != null && current != drained;
    }

    // A primitive defer can hide another concat. Resolve only the selected
    // slot, after storing the wrapper. If opening it fails, a retry sees
    // the same memoized failure instead of silently skipping this input.
    @SuppressWarnings("unchecked")
    private static <I extends ImmutableIterator<?>> I selectedSource(final I input) {
        if (input != null) {
            final ImmutableIterator.DeferredSource<?> deferred = input.deferredSource();
            if (deferred != null) {
                // Each primitive factory returns the same primitive iterator family.
                return (I) deferred.resolve(input);
            }
        }
        return input;
    }

    private static final class ArrayCursor<I extends ImmutableIterator<?>> extends IteratorCursor<I> {
        private I[] sources;
        private int index;

        ArrayCursor(final I[] input) {
            // Never mutate or retain the caller's varargs array.
            sources = input.clone();
        }

        ArrayCursor(final I[] sources, final int index, final I input) {
            this.sources = sources;
            this.index = index;
            resumeAt(input);
        }

        @Override
        boolean advanceSource() {
            if (sources == null) {
                return false;
            }

            current = sources[index];
            sources[index++] = null;

            if (index == sources.length) {
                sources = null;
            }

            // A supplier may inspect this iterator before returning its source.
            resumeAt(current);
            current = selectedSource(current);
            return true;
        }

        @Override
        boolean atLastSource() {
            return sources == null;
        }

        // Unwrap an already-probed limit only for our array zips. User-defined
        // tuple iterators can invoke callbacks or throw before consuming a row.
        @SuppressWarnings("unchecked")
        I fixedTupleInput(final I input) {
            final Object leaf = input instanceof ImmutableIterator.Limit<?> limit ? limit.currentInput() : input;
            return leaf instanceof BiIterator.ArrayZip<?, ?> || leaf instanceof TriIterator.ArrayZip<?, ?, ?> ? (I) leaf : null;
        }

        boolean commitFixedTuple(final I leaf) {
            // After a successful probe, an array read cannot call user code
            // before delivery. Commit the position before the action or mapper.
            final I input = currentSource();
            boolean last = leaf.fixedBatchSize() == 1;
            if (input != leaf) {
                final ImmutableIterator.Limit<?> limit = (ImmutableIterator.Limit<?>) input;
                limit.adjustChain(1, 0);
                last = last || finished(limit);
            }
            recordRead();
            final ConcatLimit bounds = limits();
            if (bounds != null) {
                bounds.adjust(1, 0);
                if (resetInvalidPath()) {
                    // The last slot can still be reserved by another read.
                    // Only a detached input guarantees permanent exhaustion.
                    return currentSource() instanceof ImmutableIterator.Limit<?> limit && finished(limit);
                }
            }
            return last;
        }
    }

    // A mapped view shares its position with the underlying pair or triple
    // concatenation. Always validate a probe through the shared cursor. A fixed
    // leaf cannot run a callback during hasNext and has an exact remaining size.
    private abstract static class MappedConcat<I extends ImmutableIterator<?>, F, R> extends ObjIterator<R> {
        private final ArrayCursor<I> cursor;
        private F mapper;
        private I source;
        private ObjIterator<R> mapped;

        MappedConcat(final ArrayCursor<I> cursor, final F mapper) {
            this.cursor = cursor;
            this.mapper = mapper;
        }

        abstract R nextFixed(I input, F fn);

        abstract ObjIterator<R> mapInput(I input, F fn);

        abstract ObjIterator<R> mapLimited(F fn);

        final void consumed() {
            cursor.recordRead();
        }

        private boolean reuseFixedInput() {
            if (mapped != null || source == null || source.fixedBatchSize() == 0) {
                return false;
            }

            // An alias can select a different limit on the same zip. Recheck
            // the active path and that view's allowance on every operation.
            final I current = cursor.selectedLeaf();
            return current == source || current instanceof ImmutableIterator.Limit<?> limit && limit.input() == source
                    && limit.offset() == ImmutableIterator.Skip.READY && limit.remaining() > 0;
        }

        private boolean select() {
            if (!cursor.hasNext()) {
                source = null;
                mapped = null;
                if (cursor.permanentlyFinished()) {
                    mapper = null;
                }
                return false;
            }

            final I current = cursor.currentSource();
            final I fixed = cursor.fixedTupleInput(current);
            if (fixed != null) {
                // A null mapped view together with a selected source denotes
                // an array zip. Read through its cursor, even across aliases.
                source = fixed;
                mapped = null;
            } else {
                // A variable-size input under a limit must deliver through the
                // joined iterator so a failed source read restores its allowance.
                final I input = cursor.limits() == null ? current : null;
                if (input != source || mapped == null) {
                    mapped = input == null ? mapLimited(mapper) : mapInput(input, mapper);
                    source = input;
                }
            }
            return true;
        }

        @Override
        public final boolean hasNext() {
            return mapper != null && (reuseFixedInput() || select());
        }

        @Override
        public final R next() {
            // Only a direct array zip has no intervening limits or source
            // callbacks. The final row still needs to release the mapper.
            final I input = source;
            if (mapped == null && input != null && input == cursor.direct() && input.fixedBatchSize() > 1) {
                return nextFixed(input, mapper);
            }

            return nextChecked();
        }

        private R nextChecked() {
            if (!hasNext()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }
            if (mapped != null) {
                return mapped.next();
            }

            final I fixed = source;
            final F fn = mapper;
            if (cursor.commitFixedTuple(fixed)) {
                // Drop references before calling the mapper. It can throw or
                // advance another view of the same concatenation.
                source = null;
                if (cursor.onLastInput()) {
                    mapper = null;
                }
            }
            return nextFixed(fixed, fn);
        }
    }

    /**
     * Iterates over the inputs in order, sharing their positions and any limits.
     * Deferred inputs open only when traversal reaches them. Traversing a
     * deferred cycle throws {@link IllegalStateException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanIterator iter1 = BooleanIterator.of(true, false);
     * BooleanIterator iter2 = BooleanIterator.of(true);
     * BooleanIterator result = Iterators.concat(iter1, iter2);
     * // result.nextBoolean() => true
     * // result.nextBoolean() => false
     * // result.nextBoolean() => true
     * }</pre>
     *
     * @param a the inputs in traversal order. The array is copied and {@code null} entries are skipped.
     * @return the concatenation, or an empty iterator for a {@code null} or empty array
     */
    @SafeVarargs
    public static BooleanIterator concat(final BooleanIterator... a) {
        if (N.isEmpty(a)) {
            return BooleanIterator.EMPTY;
        }

        final class Joined extends BooleanIterator implements Concatenated<BooleanIterator> {
            private BooleanIterator[] sources;
            private int index;
            private BooleanIterator current;
            private ArrayCursor<BooleanIterator> nested;
            private int readVersion;

            Joined(final BooleanIterator[] sources) {
                this.sources = sources;
            }

            @Override
            public BooleanIterator selectedInput() {
                return current != null || nested == null ? current : nested.currentSource();
            }

            @Override
            public ConcatCursor<BooleanIterator> concatCursor() {
                if (nested == null) {
                    nested = new ArrayCursor<>(sources, index, current);
                    sources = null;
                    current = null;
                }

                return nested;
            }

            private boolean pollDirect() {
                for (BooleanIterator input = current; input != null; input = current) {
                    final int version = readVersion;
                    final boolean available = input.hasNext();
                    if (input == current && version == readVersion) {
                        return available;
                    }
                }
                return false;
            }

            @Override
            public boolean hasNext() {
                return pollDirect() || nextDirect() || (nested != null && nested.hasNext());
            }

            private boolean nextDirect() {
                while (sources != null) {
                    current = sources[index];
                    sources[index++] = null;

                    if (index == sources.length) {
                        sources = null;
                    }

                    current = selectedSource(current);
                    if (nestedInput(current)) {
                        concatCursor();
                        break;
                    }

                    if (pollDirect()) {
                        return true;
                    }
                }

                return false;
            }

            @Override
            public boolean nextBoolean() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return readCurrent();
            }

            private boolean readCurrent() {
                if (current != null) {
                    final boolean result = current.nextBoolean();
                    readVersion++;
                    return result;
                }
                final ConcatLimit reserved = nested.reserve();
                boolean delivered = false;
                try {
                    final boolean result = nested.currentSource().nextBoolean();
                    delivered = true;
                    return result;
                } finally {
                    nested.finish(reserved, delivered);
                }
            }

            @Override
            public long count() {
                long total = 0;
                BooleanIterator drained = null;

                while (hasUndrainedSource(current, drained) || nextDirect()) {
                    drained = current;
                    if (IteratorCursor.usesScalarCount(drained)) {
                        long count = 0;
                        while (current == drained) {
                            final int version = readVersion;
                            if (!drained.hasNext() || current != drained) {
                                break;
                            }
                            if (version == readVersion) {
                                drained.nextBoolean();
                                readVersion++;
                                count++;
                            }
                        }
                        total = Math.addExact(total, count);
                    } else {
                        final long count = drained.count();
                        if (count != 0) {
                            readVersion++;
                        }
                        total = Math.addExact(total, count);
                    }
                }

                return nested == null ? total : nested.count(total);
            }

            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.BooleanConsumer<E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);

                while (hasNext()) {
                    final BooleanIterator source = selectedInput();
                    if ((nested == null || nested.limits() == null) && source.fixedBatchSize() >= 0) {
                        source.foreachRemaining(action);
                    } else {
                        action.accept(readCurrent());
                    }
                }
            }
        }

        return new Joined(a.clone());
    }

    /**
     * Iterates over the inputs in order, sharing their positions and any limits.
     * Deferred inputs open only when traversal reaches them. Traversing a
     * deferred cycle throws {@link IllegalStateException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharIterator iter1 = CharIterator.of('a', 'b');
     * CharIterator iter2 = CharIterator.of('c');
     * CharIterator result = Iterators.concat(iter1, iter2);
     * // result.nextChar() => 'a'
     * // result.nextChar() => 'b'
     * // result.nextChar() => 'c'
     * }</pre>
     *
     * @param a the inputs in traversal order. The array is copied and {@code null} entries are skipped.
     * @return the concatenation, or an empty iterator for a {@code null} or empty array
     */
    @SafeVarargs
    public static CharIterator concat(final CharIterator... a) {
        if (N.isEmpty(a)) {
            return CharIterator.EMPTY;
        }

        final class Joined extends CharIterator implements Concatenated<CharIterator> {
            private CharIterator[] sources;
            private int index;
            private CharIterator current;
            private ArrayCursor<CharIterator> nested;
            private int readVersion;

            Joined(final CharIterator[] sources) {
                this.sources = sources;
            }

            @Override
            public CharIterator selectedInput() {
                return current != null || nested == null ? current : nested.currentSource();
            }

            @Override
            public ConcatCursor<CharIterator> concatCursor() {
                if (nested == null) {
                    nested = new ArrayCursor<>(sources, index, current);
                    sources = null;
                    current = null;
                }

                return nested;
            }

            private boolean pollDirect() {
                for (CharIterator input = current; input != null; input = current) {
                    final int version = readVersion;
                    final boolean available = input.hasNext();
                    if (input == current && version == readVersion) {
                        return available;
                    }
                }
                return false;
            }

            @Override
            public boolean hasNext() {
                return pollDirect() || nextDirect() || (nested != null && nested.hasNext());
            }

            private boolean nextDirect() {
                while (sources != null) {
                    current = sources[index];
                    sources[index++] = null;

                    if (index == sources.length) {
                        sources = null;
                    }

                    current = selectedSource(current);
                    if (nestedInput(current)) {
                        concatCursor();
                        break;
                    }

                    if (pollDirect()) {
                        return true;
                    }
                }

                return false;
            }

            @Override
            public char nextChar() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return readCurrent();
            }

            private char readCurrent() {
                if (current != null) {
                    final char result = current.nextChar();
                    readVersion++;
                    return result;
                }
                final ConcatLimit reserved = nested.reserve();
                boolean delivered = false;
                try {
                    final char result = nested.currentSource().nextChar();
                    delivered = true;
                    return result;
                } finally {
                    nested.finish(reserved, delivered);
                }
            }

            @Override
            public long count() {
                long total = 0;
                CharIterator drained = null;

                while (hasUndrainedSource(current, drained) || nextDirect()) {
                    drained = current;
                    if (IteratorCursor.usesScalarCount(drained)) {
                        long count = 0;
                        while (current == drained) {
                            final int version = readVersion;
                            if (!drained.hasNext() || current != drained) {
                                break;
                            }
                            if (version == readVersion) {
                                drained.nextChar();
                                readVersion++;
                                count++;
                            }
                        }
                        total = Math.addExact(total, count);
                    } else {
                        final long count = drained.count();
                        if (count != 0) {
                            readVersion++;
                        }
                        total = Math.addExact(total, count);
                    }
                }

                return nested == null ? total : nested.count(total);
            }

            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.CharConsumer<E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);

                while (hasNext()) {
                    final CharIterator source = selectedInput();
                    if ((nested == null || nested.limits() == null) && source.fixedBatchSize() >= 0) {
                        source.foreachRemaining(action);
                    } else {
                        action.accept(readCurrent());
                    }
                }
            }
        }

        return new Joined(a.clone());
    }

    /**
     * Iterates over the inputs in order, sharing their positions and any limits.
     * Deferred inputs open only when traversal reaches them. Traversing a
     * deferred cycle throws {@link IllegalStateException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteIterator iter1 = ByteIterator.of((byte) 1, (byte) 2);
     * ByteIterator iter2 = ByteIterator.of((byte) 3);
     * ByteIterator result = Iterators.concat(iter1, iter2);
     * // result.nextByte() => 1
     * // result.nextByte() => 2
     * // result.nextByte() => 3
     * }</pre>
     *
     * @param a the inputs in traversal order. The array is copied and {@code null} entries are skipped.
     * @return the concatenation, or an empty iterator for a {@code null} or empty array
     */
    @SafeVarargs
    public static ByteIterator concat(final ByteIterator... a) {
        if (N.isEmpty(a)) {
            return ByteIterator.EMPTY;
        }

        final class Joined extends ByteIterator implements Concatenated<ByteIterator> {
            private ByteIterator[] sources;
            private int index;
            private ByteIterator current;
            private ArrayCursor<ByteIterator> nested;
            private int readVersion;

            Joined(final ByteIterator[] sources) {
                this.sources = sources;
            }

            @Override
            public ByteIterator selectedInput() {
                return current != null || nested == null ? current : nested.currentSource();
            }

            @Override
            public ConcatCursor<ByteIterator> concatCursor() {
                if (nested == null) {
                    nested = new ArrayCursor<>(sources, index, current);
                    sources = null;
                    current = null;
                }

                return nested;
            }

            private boolean pollDirect() {
                for (ByteIterator input = current; input != null; input = current) {
                    final int version = readVersion;
                    final boolean available = input.hasNext();
                    if (input == current && version == readVersion) {
                        return available;
                    }
                }
                return false;
            }

            @Override
            public boolean hasNext() {
                return pollDirect() || nextDirect() || (nested != null && nested.hasNext());
            }

            private boolean nextDirect() {
                while (sources != null) {
                    current = sources[index];
                    sources[index++] = null;

                    if (index == sources.length) {
                        sources = null;
                    }

                    current = selectedSource(current);
                    if (nestedInput(current)) {
                        concatCursor();
                        break;
                    }

                    if (pollDirect()) {
                        return true;
                    }
                }

                return false;
            }

            @Override
            public byte nextByte() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return readCurrent();
            }

            private byte readCurrent() {
                if (current != null) {
                    final byte result = current.nextByte();
                    readVersion++;
                    return result;
                }
                final ConcatLimit reserved = nested.reserve();
                boolean delivered = false;
                try {
                    final byte result = nested.currentSource().nextByte();
                    delivered = true;
                    return result;
                } finally {
                    nested.finish(reserved, delivered);
                }
            }

            @Override
            public long count() {
                long total = 0;
                ByteIterator drained = null;

                while (hasUndrainedSource(current, drained) || nextDirect()) {
                    drained = current;
                    if (IteratorCursor.usesScalarCount(drained)) {
                        long count = 0;
                        while (current == drained) {
                            final int version = readVersion;
                            if (!drained.hasNext() || current != drained) {
                                break;
                            }
                            if (version == readVersion) {
                                drained.nextByte();
                                readVersion++;
                                count++;
                            }
                        }
                        total = Math.addExact(total, count);
                    } else {
                        final long count = drained.count();
                        if (count != 0) {
                            readVersion++;
                        }
                        total = Math.addExact(total, count);
                    }
                }

                return nested == null ? total : nested.count(total);
            }

            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.ByteConsumer<E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);

                while (hasNext()) {
                    final ByteIterator source = selectedInput();
                    if ((nested == null || nested.limits() == null) && source.fixedBatchSize() >= 0) {
                        source.foreachRemaining(action);
                    } else {
                        action.accept(readCurrent());
                    }
                }
            }
        }

        return new Joined(a.clone());
    }

    /**
     * Iterates over the inputs in order, sharing their positions and any limits.
     * Deferred inputs open only when traversal reaches them. Traversing a
     * deferred cycle throws {@link IllegalStateException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortIterator iter1 = ShortIterator.of((short) 1, (short) 2);
     * ShortIterator iter2 = ShortIterator.of((short) 3);
     * ShortIterator result = Iterators.concat(iter1, iter2);
     * // result.nextShort() => 1
     * // result.nextShort() => 2
     * // result.nextShort() => 3
     * }</pre>
     *
     * @param a the inputs in traversal order. The array is copied and {@code null} entries are skipped.
     * @return the concatenation, or an empty iterator for a {@code null} or empty array
     */
    @SafeVarargs
    public static ShortIterator concat(final ShortIterator... a) {
        if (N.isEmpty(a)) {
            return ShortIterator.EMPTY;
        }

        final class Joined extends ShortIterator implements Concatenated<ShortIterator> {
            private ShortIterator[] sources;
            private int index;
            private ShortIterator current;
            private ArrayCursor<ShortIterator> nested;
            private int readVersion;

            Joined(final ShortIterator[] sources) {
                this.sources = sources;
            }

            @Override
            public ShortIterator selectedInput() {
                return current != null || nested == null ? current : nested.currentSource();
            }

            @Override
            public ConcatCursor<ShortIterator> concatCursor() {
                if (nested == null) {
                    nested = new ArrayCursor<>(sources, index, current);
                    sources = null;
                    current = null;
                }

                return nested;
            }

            private boolean pollDirect() {
                for (ShortIterator input = current; input != null; input = current) {
                    final int version = readVersion;
                    final boolean available = input.hasNext();
                    if (input == current && version == readVersion) {
                        return available;
                    }
                }
                return false;
            }

            @Override
            public boolean hasNext() {
                return pollDirect() || nextDirect() || (nested != null && nested.hasNext());
            }

            private boolean nextDirect() {
                while (sources != null) {
                    current = sources[index];
                    sources[index++] = null;

                    if (index == sources.length) {
                        sources = null;
                    }

                    current = selectedSource(current);
                    if (nestedInput(current)) {
                        concatCursor();
                        break;
                    }

                    if (pollDirect()) {
                        return true;
                    }
                }

                return false;
            }

            @Override
            public short nextShort() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return readCurrent();
            }

            private short readCurrent() {
                if (current != null) {
                    final short result = current.nextShort();
                    readVersion++;
                    return result;
                }
                final ConcatLimit reserved = nested.reserve();
                boolean delivered = false;
                try {
                    final short result = nested.currentSource().nextShort();
                    delivered = true;
                    return result;
                } finally {
                    nested.finish(reserved, delivered);
                }
            }

            @Override
            public long count() {
                long total = 0;
                ShortIterator drained = null;

                while (hasUndrainedSource(current, drained) || nextDirect()) {
                    drained = current;
                    if (IteratorCursor.usesScalarCount(drained)) {
                        long count = 0;
                        while (current == drained) {
                            final int version = readVersion;
                            if (!drained.hasNext() || current != drained) {
                                break;
                            }
                            if (version == readVersion) {
                                drained.nextShort();
                                readVersion++;
                                count++;
                            }
                        }
                        total = Math.addExact(total, count);
                    } else {
                        final long count = drained.count();
                        if (count != 0) {
                            readVersion++;
                        }
                        total = Math.addExact(total, count);
                    }
                }

                return nested == null ? total : nested.count(total);
            }

            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.ShortConsumer<E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);

                while (hasNext()) {
                    final ShortIterator source = selectedInput();
                    if ((nested == null || nested.limits() == null) && source.fixedBatchSize() >= 0) {
                        source.foreachRemaining(action);
                    } else {
                        action.accept(readCurrent());
                    }
                }
            }
        }

        return new Joined(a.clone());
    }

    /**
     * Iterates over the inputs in order, sharing their positions and any limits.
     * Deferred inputs open only when traversal reaches them. Traversing a
     * deferred cycle throws {@link IllegalStateException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntIterator iter1 = IntIterator.of(1, 2);
     * IntIterator iter2 = IntIterator.of(3);
     * IntIterator result = Iterators.concat(iter1, iter2);
     * // result.nextInt() => 1
     * // result.nextInt() => 2
     * // result.nextInt() => 3
     * }</pre>
     *
     * @param a the inputs in traversal order. The array is copied and {@code null} entries are skipped.
     * @return the concatenation, or an empty iterator for a {@code null} or empty array
     */
    @SafeVarargs
    public static IntIterator concat(final IntIterator... a) {
        if (N.isEmpty(a)) {
            return IntIterator.EMPTY;
        }

        final class Joined extends IntIterator implements Concatenated<IntIterator> {
            private IntIterator[] sources;
            private int index;
            private IntIterator current;
            private ArrayCursor<IntIterator> nested;
            private int readVersion;

            Joined(final IntIterator[] sources) {
                this.sources = sources;
            }

            @Override
            public IntIterator selectedInput() {
                return current != null || nested == null ? current : nested.currentSource();
            }

            @Override
            public ConcatCursor<IntIterator> concatCursor() {
                if (nested == null) {
                    nested = new ArrayCursor<>(sources, index, current);
                    sources = null;
                    current = null;
                }

                return nested;
            }

            private boolean pollDirect() {
                for (IntIterator input = current; input != null; input = current) {
                    final int version = readVersion;
                    final boolean available = input.hasNext();
                    if (input == current && version == readVersion) {
                        return available;
                    }
                }
                return false;
            }

            @Override
            public boolean hasNext() {
                return pollDirect() || nextDirect() || (nested != null && nested.hasNext());
            }

            private boolean nextDirect() {
                while (sources != null) {
                    current = sources[index];
                    sources[index++] = null;

                    if (index == sources.length) {
                        sources = null;
                    }

                    current = selectedSource(current);
                    if (nestedInput(current)) {
                        concatCursor();
                        break;
                    }

                    if (pollDirect()) {
                        return true;
                    }
                }

                return false;
            }

            @Override
            public int nextInt() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return readCurrent();
            }

            private int readCurrent() {
                if (current != null) {
                    final int result = current.nextInt();
                    readVersion++;
                    return result;
                }
                final ConcatLimit reserved = nested.reserve();
                boolean delivered = false;
                try {
                    final int result = nested.currentSource().nextInt();
                    delivered = true;
                    return result;
                } finally {
                    nested.finish(reserved, delivered);
                }
            }

            @Override
            public long count() {
                long total = 0;
                IntIterator drained = null;

                while (hasUndrainedSource(current, drained) || nextDirect()) {
                    drained = current;
                    if (IteratorCursor.usesScalarCount(drained)) {
                        long count = 0;
                        while (current == drained) {
                            final int version = readVersion;
                            if (!drained.hasNext() || current != drained) {
                                break;
                            }
                            if (version == readVersion) {
                                drained.nextInt();
                                readVersion++;
                                count++;
                            }
                        }
                        total = Math.addExact(total, count);
                    } else {
                        final long count = drained.count();
                        if (count != 0) {
                            readVersion++;
                        }
                        total = Math.addExact(total, count);
                    }
                }

                return nested == null ? total : nested.count(total);
            }

            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.IntConsumer<E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);

                while (hasNext()) {
                    final IntIterator source = selectedInput();
                    if ((nested == null || nested.limits() == null) && source.fixedBatchSize() >= 0) {
                        source.foreachRemaining(action);
                    } else {
                        action.accept(readCurrent());
                    }
                }
            }
        }

        return new Joined(a.clone());
    }

    /**
     * Iterates over the inputs in order, sharing their positions and any limits.
     * Deferred inputs open only when traversal reaches them. Traversing a
     * deferred cycle throws {@link IllegalStateException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongIterator iter1 = LongIterator.of(1L, 2L);
     * LongIterator iter2 = LongIterator.of(3L);
     * LongIterator result = Iterators.concat(iter1, iter2);
     * // result.nextLong() => 1L
     * // result.nextLong() => 2L
     * // result.nextLong() => 3L
     * }</pre>
     *
     * @param a the inputs in traversal order. The array is copied and {@code null} entries are skipped.
     * @return the concatenation, or an empty iterator for a {@code null} or empty array
     */
    @SafeVarargs
    public static LongIterator concat(final LongIterator... a) {
        if (N.isEmpty(a)) {
            return LongIterator.EMPTY;
        }

        final class Joined extends LongIterator implements Concatenated<LongIterator> {
            private LongIterator[] sources;
            private int index;
            private LongIterator current;
            private ArrayCursor<LongIterator> nested;
            private int readVersion;

            Joined(final LongIterator[] sources) {
                this.sources = sources;
            }

            @Override
            public LongIterator selectedInput() {
                return current != null || nested == null ? current : nested.currentSource();
            }

            @Override
            public ConcatCursor<LongIterator> concatCursor() {
                if (nested == null) {
                    nested = new ArrayCursor<>(sources, index, current);
                    sources = null;
                    current = null;
                }

                return nested;
            }

            private boolean pollDirect() {
                for (LongIterator input = current; input != null; input = current) {
                    final int version = readVersion;
                    final boolean available = input.hasNext();
                    if (input == current && version == readVersion) {
                        return available;
                    }
                }
                return false;
            }

            @Override
            public boolean hasNext() {
                return pollDirect() || nextDirect() || (nested != null && nested.hasNext());
            }

            private boolean nextDirect() {
                while (sources != null) {
                    current = sources[index];
                    sources[index++] = null;

                    if (index == sources.length) {
                        sources = null;
                    }

                    current = selectedSource(current);
                    if (nestedInput(current)) {
                        concatCursor();
                        break;
                    }

                    if (pollDirect()) {
                        return true;
                    }
                }

                return false;
            }

            @Override
            public long nextLong() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return readCurrent();
            }

            private long readCurrent() {
                if (current != null) {
                    final long result = current.nextLong();
                    readVersion++;
                    return result;
                }
                final ConcatLimit reserved = nested.reserve();
                boolean delivered = false;
                try {
                    final long result = nested.currentSource().nextLong();
                    delivered = true;
                    return result;
                } finally {
                    nested.finish(reserved, delivered);
                }
            }

            @Override
            public long count() {
                long total = 0;
                LongIterator drained = null;

                while (hasUndrainedSource(current, drained) || nextDirect()) {
                    drained = current;
                    if (IteratorCursor.usesScalarCount(drained)) {
                        long count = 0;
                        while (current == drained) {
                            final int version = readVersion;
                            if (!drained.hasNext() || current != drained) {
                                break;
                            }
                            if (version == readVersion) {
                                drained.nextLong();
                                readVersion++;
                                count++;
                            }
                        }
                        total = Math.addExact(total, count);
                    } else {
                        final long count = drained.count();
                        if (count != 0) {
                            readVersion++;
                        }
                        total = Math.addExact(total, count);
                    }
                }

                return nested == null ? total : nested.count(total);
            }

            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.LongConsumer<E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);

                while (hasNext()) {
                    final LongIterator source = selectedInput();
                    if ((nested == null || nested.limits() == null) && source.fixedBatchSize() >= 0) {
                        source.foreachRemaining(action);
                    } else {
                        action.accept(readCurrent());
                    }
                }
            }
        }

        return new Joined(a.clone());
    }

    /**
     * Iterates over the inputs in order, sharing their positions and any limits.
     * Deferred inputs open only when traversal reaches them. Traversing a
     * deferred cycle throws {@link IllegalStateException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatIterator iter1 = FloatIterator.of(1.1f, 2.2f);
     * FloatIterator iter2 = FloatIterator.of(3.3f);
     * FloatIterator result = Iterators.concat(iter1, iter2);
     * // result.nextFloat() => 1.1f
     * // result.nextFloat() => 2.2f
     * // result.nextFloat() => 3.3f
     * }</pre>
     *
     * @param a the inputs in traversal order. The array is copied and {@code null} entries are skipped.
     * @return the concatenation, or an empty iterator for a {@code null} or empty array
     */
    @SafeVarargs
    public static FloatIterator concat(final FloatIterator... a) {
        if (N.isEmpty(a)) {
            return FloatIterator.EMPTY;
        }

        final class Joined extends FloatIterator implements Concatenated<FloatIterator> {
            private FloatIterator[] sources;
            private int index;
            private FloatIterator current;
            private ArrayCursor<FloatIterator> nested;
            private int readVersion;

            Joined(final FloatIterator[] sources) {
                this.sources = sources;
            }

            @Override
            public FloatIterator selectedInput() {
                return current != null || nested == null ? current : nested.currentSource();
            }

            @Override
            public ConcatCursor<FloatIterator> concatCursor() {
                if (nested == null) {
                    nested = new ArrayCursor<>(sources, index, current);
                    sources = null;
                    current = null;
                }

                return nested;
            }

            private boolean pollDirect() {
                for (FloatIterator input = current; input != null; input = current) {
                    final int version = readVersion;
                    final boolean available = input.hasNext();
                    if (input == current && version == readVersion) {
                        return available;
                    }
                }
                return false;
            }

            @Override
            public boolean hasNext() {
                return pollDirect() || nextDirect() || (nested != null && nested.hasNext());
            }

            private boolean nextDirect() {
                while (sources != null) {
                    current = sources[index];
                    sources[index++] = null;

                    if (index == sources.length) {
                        sources = null;
                    }

                    current = selectedSource(current);
                    if (nestedInput(current)) {
                        concatCursor();
                        break;
                    }

                    if (pollDirect()) {
                        return true;
                    }
                }

                return false;
            }

            @Override
            public float nextFloat() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return readCurrent();
            }

            private float readCurrent() {
                if (current != null) {
                    final float result = current.nextFloat();
                    readVersion++;
                    return result;
                }
                final ConcatLimit reserved = nested.reserve();
                boolean delivered = false;
                try {
                    final float result = nested.currentSource().nextFloat();
                    delivered = true;
                    return result;
                } finally {
                    nested.finish(reserved, delivered);
                }
            }

            @Override
            public long count() {
                long total = 0;
                FloatIterator drained = null;

                while (hasUndrainedSource(current, drained) || nextDirect()) {
                    drained = current;
                    if (IteratorCursor.usesScalarCount(drained)) {
                        long count = 0;
                        while (current == drained) {
                            final int version = readVersion;
                            if (!drained.hasNext() || current != drained) {
                                break;
                            }
                            if (version == readVersion) {
                                drained.nextFloat();
                                readVersion++;
                                count++;
                            }
                        }
                        total = Math.addExact(total, count);
                    } else {
                        final long count = drained.count();
                        if (count != 0) {
                            readVersion++;
                        }
                        total = Math.addExact(total, count);
                    }
                }

                return nested == null ? total : nested.count(total);
            }

            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.FloatConsumer<E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);

                while (hasNext()) {
                    final FloatIterator source = selectedInput();
                    if ((nested == null || nested.limits() == null) && source.fixedBatchSize() >= 0) {
                        source.foreachRemaining(action);
                    } else {
                        action.accept(readCurrent());
                    }
                }
            }
        }

        return new Joined(a.clone());
    }

    /**
     * Iterates over the inputs in order, sharing their positions and any limits.
     * Deferred inputs open only when traversal reaches them. Traversing a
     * deferred cycle throws {@link IllegalStateException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleIterator iter1 = DoubleIterator.of(1.1, 2.2);
     * DoubleIterator iter2 = DoubleIterator.of(3.3);
     * DoubleIterator result = Iterators.concat(iter1, iter2);
     * // result.nextDouble() => 1.1
     * // result.nextDouble() => 2.2
     * // result.nextDouble() => 3.3
     * }</pre>
     *
     * @param a the inputs in traversal order. The array is copied and {@code null} entries are skipped.
     * @return the concatenation, or an empty iterator for a {@code null} or empty array
     */
    @SafeVarargs
    public static DoubleIterator concat(final DoubleIterator... a) {
        if (N.isEmpty(a)) {
            return DoubleIterator.EMPTY;
        }

        final class Joined extends DoubleIterator implements Concatenated<DoubleIterator> {
            private DoubleIterator[] sources;
            private int index;
            private DoubleIterator current;
            private ArrayCursor<DoubleIterator> nested;
            private int readVersion;

            Joined(final DoubleIterator[] sources) {
                this.sources = sources;
            }

            @Override
            public DoubleIterator selectedInput() {
                return current != null || nested == null ? current : nested.currentSource();
            }

            @Override
            public ConcatCursor<DoubleIterator> concatCursor() {
                if (nested == null) {
                    nested = new ArrayCursor<>(sources, index, current);
                    sources = null;
                    current = null;
                }

                return nested;
            }

            private boolean pollDirect() {
                for (DoubleIterator input = current; input != null; input = current) {
                    final int version = readVersion;
                    final boolean available = input.hasNext();
                    if (input == current && version == readVersion) {
                        return available;
                    }
                }
                return false;
            }

            @Override
            public boolean hasNext() {
                return pollDirect() || nextDirect() || (nested != null && nested.hasNext());
            }

            private boolean nextDirect() {
                while (sources != null) {
                    current = sources[index];
                    sources[index++] = null;

                    if (index == sources.length) {
                        sources = null;
                    }

                    current = selectedSource(current);
                    if (nestedInput(current)) {
                        concatCursor();
                        break;
                    }

                    if (pollDirect()) {
                        return true;
                    }
                }

                return false;
            }

            @Override
            public double nextDouble() throws NoSuchElementException {
                if (!hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                return readCurrent();
            }

            private double readCurrent() {
                if (current != null) {
                    final double result = current.nextDouble();
                    readVersion++;
                    return result;
                }
                final ConcatLimit reserved = nested.reserve();
                boolean delivered = false;
                try {
                    final double result = nested.currentSource().nextDouble();
                    delivered = true;
                    return result;
                } finally {
                    nested.finish(reserved, delivered);
                }
            }

            @Override
            public long count() {
                long total = 0;
                DoubleIterator drained = null;

                while (hasUndrainedSource(current, drained) || nextDirect()) {
                    drained = current;
                    if (IteratorCursor.usesScalarCount(drained)) {
                        long count = 0;
                        while (current == drained) {
                            final int version = readVersion;
                            if (!drained.hasNext() || current != drained) {
                                break;
                            }
                            if (version == readVersion) {
                                drained.nextDouble();
                                readVersion++;
                                count++;
                            }
                        }
                        total = Math.addExact(total, count);
                    } else {
                        final long count = drained.count();
                        if (count != 0) {
                            readVersion++;
                        }
                        total = Math.addExact(total, count);
                    }
                }

                return nested == null ? total : nested.count(total);
            }

            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.DoubleConsumer<E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);

                while (hasNext()) {
                    final DoubleIterator source = selectedInput();
                    if ((nested == null || nested.limits() == null) && source.fixedBatchSize() >= 0) {
                        source.foreachRemaining(action);
                    } else {
                        action.accept(readCurrent());
                    }
                }
            }
        }

        return new Joined(a.clone());
    }

    /**
     * Concatenates multiple arrays into a single {@link ObjIterator}.
     * If a typed {@code toArray} call throws {@link ArrayStoreException}, the cursor stays
     * in place. A destination shared with an unread input is left intact so the copy can be retried.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] a1 = {"a", "b"};
     * String[] a2 = {"c"};
     * ObjIterator<String> iter = Iterators.concat(a1, a2);
     * // iter.next() => "a"
     * // iter.next() => "b"
     * // iter.next() => "c"
     * }</pre>
     *
     * @param <T> the type of elements in the arrays.
     * @param a the arrays in encounter order. Null and empty arrays are ignored. Replacing an entry in the
     *          outer array has no effect. Changes inside an array are visible until those elements are read.
     * @return a lazy iterator over the supplied arrays, or an empty iterator if no array has elements
     */
    @SafeVarargs
    public static <T> ObjIterator<T> concat(final T[]... a) {
        int first = 0;
        int end = N.len(a);
        while (first < end && N.isEmpty(a[first])) {
            first++;
        }
        while (end > first && N.isEmpty(a[end - 1])) {
            end--;
        }

        if (first == end) {
            return ObjIterator.empty();
        }

        if (first + 1 == end) {
            return ObjIterator.of(a[first]);
        }

        final class Joined extends ObjIterator<T> implements BatchInput {
            private T[] current;
            private int offset;
            private int end;
            private T[][] rows;
            private int index;
            private T[] last;

            Joined(final T[] current, final T[][] rows, final T[] last) {
                this.current = current;
                end = current.length;
                this.rows = rows;
                this.last = last;
            }

            @Override
            public boolean hasNext() {
                return offset < end || nextRow();
            }

            @Override
            public T next() throws NoSuchElementException {
                if (offset >= end && !nextRow()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final T[] array = current;
                final int i = offset++;
                if (offset == end) {
                    current = null;
                }
                return array[i];
            }

            private boolean nextRow() {
                offset = 0;
                if (rows != null) {
                    do {
                        current = rows[index];
                        rows[index++] = null;
                    } while (current == null || current.length == 0);

                    if (index == rows.length) {
                        rows = null;
                    }
                } else {
                    current = last;
                    last = null;
                }

                end = current == null ? 0 : current.length;
                return end > 0;
            }

            @Override
            long sizeForCopy() {
                return remainingInRows(rows, index) + (end - offset) + N.len(last);
            }

            private void clear() {
                current = null;
                offset = 0;
                end = 0;
                rows = null;
                last = null;
            }

            @Override
            long advanceBatch(final long limit) {
                if (offset >= end && !nextRow()) {
                    return 0;
                }

                final int count = (int) Math.min(limit, end - offset);
                offset += count;
                if (offset == end) {
                    current = null;
                }
                return count;
            }

            @Override
            public long count() {
                final long size = sizeForCopy();
                clear();
                return size;
            }

            @Override
            public Object[] toArray() {
                final int size = N.checkedResultSize(sizeForCopy());
                final Object[] result = size == 0 ? N.EMPTY_OBJECT_ARRAY : new Object[size];
                copyRows(current, offset, rows, index, last, result);
                clear();
                return result;
            }

            @Override
            public <A> A[] toArray(final A[] output) throws NullPointerException, ArrayStoreException {
                N.requireNonNull(output, cs.a);
                final int size = N.checkedResultSize(sizeForCopy());
                final A[] result = output.length < size ? N.newArray(output.getClass().getComponentType(), size) : output;
                copyRows(current, offset, rows, index, last, result);
                clear();
                if (result.length > size) {
                    result[size] = null;
                }
                return result;
            }

            @Override
            public List<T> toList() {
                final ArrayList<T> result = new ArrayList<>(N.checkedResultSize(sizeForCopy()));
                while (hasNext()) {
                    N.copyArrayElements(current, offset, end, result);
                    offset = end;
                }
                return result;
            }

            @Override
            public ImmutableList<T> toImmutableList() {
                return hasNext() ? ImmutableList.create(toList(), false, true) : ImmutableList.empty();
            }

            @Override
            public void forEachRemaining(final Consumer<? super T> action) {
                N.requireNonNull(action, cs.action);
                try {
                    while (offset < end || nextRow()) {
                        while (offset < end) {
                            action.accept(current[offset++]);
                        }
                    }
                } finally {
                    if (offset == end) {
                        current = null;
                    }
                }
            }

            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.Consumer<? super T, E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);
                try {
                    while (offset < end || nextRow()) {
                        while (offset < end) {
                            action.accept(current[offset++]);
                        }
                    }
                } finally {
                    if (offset == end) {
                        current = null;
                    }
                }
            }
        }

        return new Joined(a[first], snapshotRows(a, first + 1, end - 1), a[end - 1]);
    }

    /**
     * Iterates over the inputs in order, sharing their positions. Traversal is
     * iterative even when a nested concatenation is deferred or wrapped in a
     * skip or limit. Reading through an intermediate view advances its input
     * and uses that view's remaining allowance.
     *
     * <p>Each value is consumed before it is passed to a bulk callback. If the callback
     * throws, traversal can resume at the current input position. If an input's
     * {@code hasNext()} consumes a value through this concatenation, the outer probe
     * checks the updated position before returning.</p>
     *
     * <p>After the final input reports no more values, another call can still
     * succeed if that input becomes readable again, for example after calling
     * {@link java.util.ListIterator#previous()} on it. Any enclosing limit
     * still applies. Earlier inputs are never revisited.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter1 = Arrays.asList("a", "b").iterator();
     * Iterator<String> iter2 = Arrays.asList("c").iterator();
     * ObjIterator<String> result = Iterators.concat(iter1, iter2);
     * // result.next() => "a"
     * // result.next() => "b"
     * // result.next() => "c"
     * }</pre>
     *
     * @param <T> the element type
     * @param a the inputs in traversal order. The array is copied and {@code null} entries are skipped.
     * @return the concatenation, or an empty iterator for a {@code null} or empty array
     * @see N#concat(Iterator...)
     */
    @SafeVarargs
    public static <T> ObjIterator<T> concat(final Iterator<? extends T>... a) {
        if (N.isEmpty(a)) {
            return ObjIterator.empty();
        }

        return new ConcatArray<>(a.clone());
    }

    /**
     * Concatenates multiple Iterable objects into a single ObjIterator.
     * Bulk traversal consumes each element before passing it to the callback.
     * If the callback throws, traversal can resume from the current position of the input iterator.
     * A recursive read from the same concatenation while opening an input with
     * {@link Iterable#iterator()} throws {@link IllegalStateException}. If that factory
     * fails, the next read continues with the next input.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list1 = Arrays.asList("A", "B");
     * List<String> list2 = Arrays.asList("C", "D");
     * Set<String> set = new LinkedHashSet<>(Arrays.asList("E", "F"));
     * ObjIterator<String> iter = Iterators.concat(list1, list2, set);
     * // Yields: "A", "B", "C", "D", "E", "F"
     *
     * List<Integer> nums1 = Arrays.asList(1, 2);
     * List<Integer> nums2 = Arrays.asList(3, 4);
     * ObjIterator<Integer> numbers = Iterators.concat(nums1, nums2);
     * // Yields: 1, 2, 3, 4
     * }</pre>
     *
     * @param <T> the type of elements in the Iterable objects.
     * @param a the Iterable objects to be concatenated. {@code null} Iterable elements within {@code a} are treated as empty. The varargs array is copied, so replacing one of its elements afterwards has no effect on the returned iterator.
     * @return an ObjIterator that will lazily obtain and iterate over each provided Iterable in order, or an empty iterator if {@code a} is {@code null} or empty.
     * @see N#concat(Iterable...)
     */
    @SafeVarargs
    public static <T> ObjIterator<T> concat(final Iterable<? extends T>... a) {
        if (N.isEmpty(a)) {
            return ObjIterator.empty();
        }

        return concatOwnedIterables(a.clone(), a.length);
    }

    /**
     * Concatenates multiple Maps into a single ObjIterator of Map.Entry.
     * Bulk traversal consumes each entry before passing it to the callback.
     * If the callback throws, traversal can resume from the current position of the input iterator.
     * The entries retain each map's write-through behavior, so all maps must have the declared
     * key and value types. Copy entries into wider-typed entries when widening is needed.
     * A recursive read while opening an entry set's iterator throws {@link IllegalStateException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map1 = N.asMap("a", 1);
     * Map<String, Integer> map2 = N.asMap("b", 2);
     * ObjIterator<Map.Entry<String, Integer>> iter = Iterators.concat(map1, map2);
     * // Iterates over entries from map1 then map2
     * }</pre>
     *
     * @param <K> the type of keys in the Maps.
     * @param <V> the type of values in the Maps.
     * @param a the Maps to be concatenated. {@code null} Maps in the array are skipped; an empty one contributes
     *          nothing. Each map's entry set is iterated lazily, when the previous map has been exhausted, so a map
     *          modified before its own turn contributes its current entries rather than raising
     *          {@link java.util.ConcurrentModificationException}.
     * @return an ObjIterator of Map.Entry that will iterate over the entries of each provided Map in order, or an empty iterator if {@code a} is {@code null} or empty.
     */
    @SafeVarargs
    public static <K, V> ObjIterator<Map.Entry<K, V>> concat(final Map<K, V>... a) {
        if (N.isEmpty(a)) {
            return ObjIterator.empty();
        }

        @SuppressWarnings({ "unchecked" })
        final Iterable<Map.Entry<K, V>>[] sources = new Iterable[a.length];
        int length = 0;

        for (final Map<K, V> e : a) {
            if (e != null) {
                // Collect the entry *sets*, not their iterators: iterator() is called only when the previous
                // source runs out, matching concat(Iterable...). Grabbing every entrySet().iterator() up
                // front used to make a later put() on any of these maps throw ConcurrentModificationException on
                // the first next(), even for a map whose turn had not come yet.
                sources[length++] = e.entrySet();
            }
        }

        return concatOwnedIterables(sources, length);
    }

    /**
     * Concatenates multiple Iterators into a single ObjIterator.
     * Bulk traversal consumes each element before passing it to the callback.
     * If the callback throws, traversal can resume from the current position of the input iterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Iterator<String>> iterators = Arrays.asList(
     *     Arrays.asList("a", "b").iterator(),
     *     Arrays.asList("c").iterator()
     * );
     * ObjIterator<String> result = Iterators.concat(iterators);
     * // result.next() => "a"
     * // result.next() => "b"
     * // result.next() => "c"
     * }</pre>
     *
     * <p>The call obtains {@code c.iterator()} immediately and consumes the iterators
     * inside {@code c} lazily. Changes to {@code c} follow its iterator's contract
     * and can cause a {@link java.util.ConcurrentModificationException}.</p>
     *
     * <p>Reading recursively while the outer iterator selects an input throws
     * {@link IllegalStateException}. This also applies to intermediate
     * concatenations involved in that selection.</p>
     *
     * @param <T> the element type
     * @param c the sources in traversal order, with {@code null} iterators skipped
     * @return the concatenation, or an empty iterator for a {@code null} or empty collection
     * @see #concat(Iterator...)
     * @see #concatIterables(Collection)
     */
    public static <T> ObjIterator<T> concat(final Collection<? extends Iterator<? extends T>> c) {
        if (c == null) {
            return ObjIterator.empty();
        }

        // How many sources there are is decided by iterating c, never by Collection.isEmpty() - the same rule
        // merge(Collection, ..) follows. A collection whose isEmpty() disagrees with its iterator used to make
        // this method drop every source silently.
        return concatIteratorSources(c.iterator());
    }

    private static <T> ObjIterator<T> concatIteratorSources(final Iterator<? extends Iterator<? extends T>> iter) {
        if (!iter.hasNext()) {
            return ObjIterator.empty();
        }

        return new ConcatIterator<>() {
            @Override
            boolean select() {
                if (!iter.hasNext()) {
                    return false;
                }

                current = iter.next();
                return true;
            }

            @Override
            boolean atLastSource() {
                return InternalUtil.isPlainListIterator(iter) && !iter.hasNext();
            }
        };
    }

    /**
     * Concatenates multiple Iterable objects into a single ObjIterator.
     * Bulk traversal consumes each element before passing it to the callback.
     * If the callback throws, traversal can resume from the current position of the input iterator.
     * A recursive read from the same concatenation while selecting or opening an input
     * throws {@link IllegalStateException}. If the input's {@link Iterable#iterator()}
     * fails, the next read continues with the next input.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<List<String>> iterables = Arrays.asList(
     *     Arrays.asList("a", "b"),
     *     Arrays.asList("c")
     * );
     * ObjIterator<String> result = Iterators.concatIterables(iterables);
     * // result.next() => "a"
     * // result.next() => "b"
     * // result.next() => "c"
     * }</pre>
     *
     * <p>This call obtains {@code c.iterator()} immediately and opens each input
     * when traversal reaches it. For {@link Collections#nCopies(int, Object)} of a
     * known fixed-size list, traversal can read by index and skip complete copies.
     * Changes to {@code c} follow its iterator's contract and can cause a
     * {@link java.util.ConcurrentModificationException}.</p>
     *
     * @param <T> the element type
     * @param c the inputs in traversal order, with {@code null} iterables skipped
     * @return the concatenation, or an empty iterator for a {@code null} or empty collection
     * @see N#concat(Iterable...)
     * @see N#iterateEach(Collection)
     */
    public static <T> ObjIterator<T> concatIterables(final Collection<? extends Iterable<? extends T>> c) {
        if (c == null) {
            return ObjIterator.empty();
        }

        // See concat(Collection): the source count comes from the iterator, not from Collection.isEmpty().
        final Iterator<? extends Iterable<? extends T>> outer = c.iterator();

        if (!outer.hasNext()) {
            return ObjIterator.empty();
        }

        if (N.occurrenceSource(c) instanceof List<? extends Iterable<? extends T>> copies && N.isCopiesList(copies)) {
            final ObjIterator<T> repeated = repeatedList(copies.getFirst(), copies.size());
            if (repeated != null) {
                return repeated;
            }
        }

        return new ConcatIterator<>() {
            @Override
            boolean select() {
                if (!outer.hasNext()) {
                    return false;
                }

                current = concatInput(outer.next());
                return true;
            }

            @Override
            boolean atLastSource() {
                return InternalUtil.isPlainListIterator(outer) && !outer.hasNext();
            }
        };
    }

    // Only fixed, index-readable lists can reuse a cycle without losing callbacks or later set() calls.
    static <T> ObjIterator<T> repeatedList(final Iterable<? extends T> input, final int rounds) {
        final Iterable<? extends T> source = N.occurrenceSource(input);
        if (source == null || source == Collections.<T> emptyList()) {
            return ObjIterator.empty();
        }
        return source instanceof Collection<? extends T> list && fixedCycleList(list) ? indexedCycle(list, rounds) : null;
    }

    // Inspect an already selected input without probing it or opening another one.
    static Iterator<?> activeConcatInput(final Iterator<?> iterator) {
        return iterator instanceof Concatenated<?> nested ? (Iterator<?>) nested.selectedInput() : null;
    }

    // Selecting a leaf may invoke arbitrary hasNext() callbacks before advancing a whole
    // run on the next leaf. An enclosing limit must reserve the full request first.
    private abstract static class ConcatIterator<T> extends ObjIterator.Batched<T> implements Concatenated<Iterator<? extends T>> {
        Iterator<? extends T> current;
        IteratorCursor<Iterator<? extends T>> nested;
        private int readVersion;

        abstract boolean select();

        boolean atLastSource() {
            return this instanceof ConcatArray<?> array && array.sources == null
                    || this instanceof ConcatIterableArray<?> iterables && iterables.sources == null;
        }

        // A recursive read while iterator() or the outer source cursor is still
        // running would overwrite a partially consumed input when the call returns.
        private boolean selectSource() {
            checkSelection(current == this);
            final Iterator<? extends T> previous = nested == null ? current : nested.current;
            // No valid leaf can be its own parent. Mark only the unresolved
            // interval and restore the previous live tail on failure or EOF.
            current = this;
            if (nested != null) {
                // An enclosing traversal can also reach this cursor directly.
                // Hide the old leaf until selection completes, even if it refills.
                nested.resumeAt(this);
            }
            try {
                if (!select()) {
                    return false;
                }
                checkSelection(current == this);
                current = ObjIterator.inputForConcat(current, this);
                checkSelection(current == this);
                return true;
            } catch (final Throwable failure) {
                // Selection has already consumed the outer input when a deferred
                // factory fails. Keep it selected so a retry observes the same failure.
                if (current != this && nested != null) {
                    nested.resumeAt(current);
                    current = null;
                }
                throw failure;
            } finally {
                if (current == this) {
                    if (nested == null) {
                        current = previous;
                    } else {
                        nested.resumeAt(previous);
                        current = null;
                    }
                }
            }
        }

        @Override
        public Iterator<? extends T> selectedInput() {
            if (current == this) {
                return null;
            }
            return current != null || nested == null ? current : nested.currentSource();
        }

        private boolean pollDirect() {
            for (Iterator<? extends T> input = current; input != null; input = current) {
                final int version = readVersion;
                final boolean available = input.hasNext();
                if (input == current && version == readVersion) {
                    return available;
                }
            }
            return false;
        }

        @Override
        public ConcatCursor<Iterator<? extends T>> concatCursor() {
            checkSelection(current == this);
            if (nested == null) {
                // Upgrade lazily the first time this iterator is nested, even after
                // partial traversal. Its remaining inputs are still selected on demand.
                nested = new IteratorCursor<>() {
                    @Override
                    boolean advanceSource() {
                        if (!selectSource()) {
                            return false;
                        }

                        current = ConcatIterator.this.current;
                        ConcatIterator.this.current = null;
                        return true;
                    }

                    @Override
                    boolean hasFixedTail() {
                        return ConcatIterator.this instanceof ConcatArray<?> || ConcatIterator.this instanceof ConcatIterableArray<?>;
                    }

                    @Override
                    boolean atLastSource() {
                        return ConcatIterator.this.atLastSource();
                    }
                };

                nested.resumeAt(current);
                current = null;
            }

            return nested;
        }

        @Override
        public boolean hasNext() {
            checkSelection(current == this);
            return pollDirect() || nextDirect() || (nested != null && nested.hasNext());
        }

        private boolean nextDirect() {
            while (nested == null && selectSource()) {
                if (nestedInput(current)) {
                    concatCursor();
                    break;
                }

                if (pollDirect()) {
                    return true;
                }
            }

            return false;
        }

        @Override
        public T next() throws NoSuchElementException {
            if (!hasNext()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return readCurrent();
        }

        private T readCurrent() {
            if (nested != null && nested.limits() != null) {
                return nested.readLimited(Iterator::next);
            }
            final T result = (current != null ? current : nested.currentSource()).next();
            consumed();
            return result;
        }

        private void consumed() {
            if (nested == null) {
                readVersion++;
            } else {
                nested.recordRead();
            }
        }

        @Override
        long repeatedPrefixSize() {
            // hasNext() already selected the active leaf. Do not inspect a later input, which could
            // share this cursor. A skip or limit may have resolved to a repeated leaf on this probe.
            final Iterator<?> source = selectedInput();
            final long size = source instanceof ImmutableIterator<?> batch ? batch.repeatedPrefixSize() : -1;
            return size > 0 && nested != null && nested.limits() != null ? nested.limits().allowed(size, null) : size;
        }

        @Override
        long advanceBatch(final long limit) {
            if (!hasNext()) {
                return 0;
            }

            // Consume only the active leaf. Advancing a later input eagerly would change
            // the observable position of a partially shared concatenation.
            final Iterator<? extends T> source = current != null ? current : nested.currentSource();

            if (nested != null) {
                return nested.advanceLeaf(source, limit, null);
            }

            if (canAdvanceBatch(source)) {
                final long advanced = Iterators.advanceBatch(source, limit);
                if (advanced > 0) {
                    consumed();
                }
                return advanced;
            }

            readCurrent();
            return 1;
        }

        @Override
        public void forEachRemaining(final Consumer<? super T> action) {
            N.requireNonNull(action, cs.action);
            foreachRemaining(action::accept);
        }

        @Override
        public <E extends Exception> void foreachRemaining(final Throwables.Consumer<? super T, E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);

            drainSources(source -> {
                if ((nested == null || nested.limits() == null) && fixed(source)) {
                    drainEach(source, action);
                } else if ((nested == null || nested.limits() == null) && source instanceof ObjIterator<?>
                        && !(source instanceof MappedIterator<?, ?> || source instanceof ImmutableIterator.Skip) && CUSTOM_DRAIN.get(source.getClass())) {
                    drainEach(source, value -> {
                        consumed();
                        action.accept(value);
                    });
                } else {
                    while (pollBatch(source)) {
                        action.accept(readCurrent());
                    }
                }
            });
        }

        // A callback may have consumed this input through the same concatenation,
        // selected its successor, or moved the cursor into another concatenation.
        private boolean pollBatch(final Iterator<? extends T> source) {
            if (nested != null) {
                return nested.pollBatch(source);
            }
            while (current == source) {
                final int version = readVersion;
                if (!source.hasNext() || current != source) {
                    return false;
                }
                if (version == readVersion) {
                    return true;
                }
            }
            return false;
        }

        private static boolean fixed(final Iterator<?> source) {
            return source instanceof ImmutableIterator<?> cursor ? cursor.fixedBatchSize() >= 0 : InternalUtil.isPlainListIterator(source);
        }

        private static final ClassValue<Boolean> CUSTOM_DRAIN = new ClassValue<>() {
            @Override
            protected Boolean computeValue(final Class<?> type) {
                try {
                    return type.getMethod("foreachRemaining", Throwables.Consumer.class).getDeclaringClass() != ObjIterator.class;
                } catch (final NoSuchMethodException | LinkageError | SecurityException e) {
                    return true;
                }
            }
        };

        private <E extends Exception> void drainSources(final Throwables.Consumer<Iterator<? extends T>, E> drain) throws E {
            checkSelection(current == this);
            Iterator<? extends T> drained = null;
            while (hasUndrainedSource(current, drained) || nextDirect()) {
                drained = current;
                drain.accept(drained);
            }

            if (nested != null) {
                for (Iterator<? extends T> source = nested.firstBatch(); source != null; source = nested.nextBatch(source)) {
                    drain.accept(source);
                }
            }
        }

        @Override
        public List<T> toList() {
            final ArrayList<T> list = new ArrayList<>();
            drainSources(source -> {
                if ((nested == null || nested.limits() == null) && fixed(source)) {
                    N.appendRemaining(source, list);
                } else if (pollBatch(source)) {
                    if (source instanceof ImmutableIterator<?> iterator) {
                        long remaining = iterator.remainingForCopy();
                        if (remaining > 0) {
                            if (nested != null && nested.limits() != null) {
                                remaining = nested.limits().allowed(remaining, null);
                            }
                            final int capacity = N.checkedResultSize((long) list.size() + N.checkedResultSize(remaining));
                            // An enclosing limit must commit this read before reserving
                            // space. A stale collection can fail on its first next().
                            final T first = readCurrent();
                            list.ensureCapacity(capacity);
                            list.add(first);
                            if (!pollBatch(source)) {
                                return;
                            }
                        }
                    }
                    do {
                        if (nested != null && nested.limits() != null) {
                            if (repeatedPrefixSize() > 1) {
                                N.appendNextRun(this, list);
                            } else {
                                list.add(readCurrent());
                            }
                        } else {
                            N.appendNextRun(source, list);
                            consumed();
                        }
                    } while (pollBatch(source));
                }
            });
            return list;
        }

        private long countScalar(final Iterator<?> source) {
            // Keep this loop separate from foreachRemaining and toList. Together
            // their leaf types would prevent inlining ordinary collection iterators.
            long count = 0;
            try {
                while (current == source) {
                    final int version = readVersion;
                    if (!source.hasNext() || current != source) {
                        break;
                    }
                    if (version == readVersion) {
                        if (count == 0 && IteratorCursor.canCountPrefixBatch(source)) {
                            count = Iterators.count(source);
                            break;
                        }
                        source.next();
                        count++;
                    }
                }
                return count;
            } finally {
                if (count != 0) {
                    consumed();
                }
            }
        }

        @Override
        public long count() {
            return countFrom(0, -1);
        }

        @Override
        long countFrom(final long subtotal, final long cap) {
            checkSelection(current == this);
            long total = subtotal;
            Iterator<? extends T> drained = null;

            while (hasUndrainedSource(current, drained) || nextDirect()) {
                drained = current;
                if (IteratorCursor.usesScalarCount(drained)) {
                    total = addCount(total, countScalar(drained), cap);
                } else {
                    final long before = total;
                    total = addToCount(total, drained, cap);
                    if (total != before) {
                        readVersion++;
                    }
                }
            }

            return nested == null ? total : nested.count(total, cap);
        }
    }

    private static final class ConcatArray<T> extends ConcatIterator<T> {
        private Iterator<? extends T>[] sources;
        private int index;

        ConcatArray(final Iterator<? extends T>[] sources) {
            this.sources = sources;
        }

        @Override
        boolean select() {
            if (sources == null) {
                return false;
            }

            current = sources[index];
            sources[index++] = null;
            if (index == sources.length) {
                sources = null;
            }

            return true;
        }
    }

    // Repeated lists can be much larger than their physical representation. Preserve a bulk
    // cursor only for the exact immutable lists recognized by isCopiesList, never a custom iterator.
    private static <T> Iterator<? extends T> bulkSource(final Iterable<? extends T> source) {
        return source instanceof List<? extends T> list && N.isCopiesList(list) ? ObjIterator.of(list) : source.iterator();
    }

    private static <T> Iterator<? extends T> concatInput(final Iterable<? extends T> source) {
        if (source == null) {
            return null;
        }

        if (source instanceof List<? extends T> list && N.isCopiesList(list)) {
            return ObjIterator.of(list);
        }

        final Iterator<? extends T> iterator = source.iterator();
        // Keep nested concatenations visible to the cursor. Wrapping an arbitrary ObjIterator
        // preserves the Iterable overload's next-before-callback behavior during a bulk drain.
        return iterator instanceof ObjIterator<?> && !(iterator instanceof Concatenated<?>) ? ObjIterator.of(iterator) : iterator;
    }

    private static final class ConcatIterableArray<T> extends ConcatIterator<T> {
        private Iterable<? extends T>[] sources;
        private final int length;
        private int index;

        ConcatIterableArray(final Iterable<? extends T>[] sources, final int length) {
            this.sources = sources;
            this.length = length;
        }

        @Override
        boolean select() {
            if (index >= length) {
                return false;
            }

            final Iterable<? extends T> source = sources[index];
            sources[index++] = null;

            if (index == length) {
                sources = null;
            }

            current = concatInput(source);
            return true;
        }

        // Only pre-size untouched sources whose indexed reads and size cannot run user code.
        // In particular, a subclass may implement different iteration behavior.
        @Override
        public List<T> toList() {
            checkSelection(current == this);
            if (nested != null || current != null || index >= length) {
                return super.toList();
            }

            long total = 0;
            boolean compact = false;
            for (int i = index; i < length; i++) {
                final Iterable<? extends T> source = sources[i];

                if (source != null) {
                    if (!InternalUtil.isIndexReadable(source)) {
                        if (!(source instanceof List<?> list && N.isCopiesList(list))) {
                            return super.toList();
                        }
                        compact = true;
                    }

                    total += ((List<?>) source).size();
                }
            }

            if (compact && total > N.MAX_ARRAY_SIZE) {
                // Keep the usual cursor position and size diagnostic on an oversized run.
                return super.toList();
            }

            final ArrayList<T> result = new ArrayList<>(N.checkedResultSize(total));

            while (index < length) {
                final Iterable<? extends T> source = sources[index];
                sources[index++] = null;

                if (source instanceof List<? extends T> list) {
                    // Avoid a temporary array for short lists. For large lists the JDK's
                    // bulk array copies are faster than a sequence of indexed reads.
                    final int size = list.size();
                    if (compact && size > 1 && N.isCopiesList(list)) {
                        N.appendReservedCopies(result, list.getFirst(), size);
                    } else if (size >= N.MIN_SIZE_FOR_COPY_ALL) {
                        if (!N.tryAppendLargeRange(result, list, 0, size)) {
                            result.addAll(list);
                        }
                    } else {
                        for (int i = 0; i < size; i++) {
                            result.add(list.get(i));
                        }
                    }
                }
            }

            sources = null;
            return result;
        }
    }

    /**
     * Same traversal as {@link #concatIterables(Collection)}, over the first {@code length} slots of a private array
     * that the calling {@code concat} overload created and owns (never the caller's array or collection). Each slot
     * is cleared as soon as its {@code Iterable} is taken, before its {@code iterator()} is requested, so a source
     * that has been run through is no longer kept reachable by the returned iterator while later sources are traversed.
     *
     * @param <T> the type of elements.
     * @param sources the private snapshot; {@code null} slots are treated as empty.
     * @param length the number of slots in use.
     * @return the concatenating iterator, or an empty iterator if {@code length} is 0.
     */
    private static <T> ObjIterator<T> concatOwnedIterables(final Iterable<? extends T>[] sources, final int length) {
        if (length == 0) {
            return ObjIterator.empty();
        }

        return new ConcatIterableArray<>(sources, length);
    }

    // Use next() for ordinary iterators so the cursor advances before the callback. Delegating
    // to ArrayList.Itr.forEachRemaining can replay an entire prefix after a callback failure.
    @SuppressWarnings("unchecked")
    private static <T, E extends Exception> void drainEach(final Iterator<? extends T> iterator, final Throwables.Consumer<? super T, E> action) throws E {
        if (iterator instanceof ObjIterator<?>) {
            ((ObjIterator<T>) iterator).foreachRemaining(action);
        } else {
            while (iterator.hasNext()) {
                action.accept(iterator.next());
            }
        }
    }

    // ArrayList.forEach avoids allocating an iterator for each mapped list. Keep a single
    // cursor visible while dispatching so a callback can inspect or consume the next value.
    private static final class MappedListCursor<T> implements Iterator<T>, Consumer<T> {
        private final Consumer<? super T> action;
        private ArrayList<? extends T> list;
        private int visited;
        private int index;

        MappedListCursor(final Consumer<? super T> action) {
            this.action = action;
        }

        void start(final ArrayList<? extends T> list) {
            this.list = list;
            visited = 0;
            index = 0;
        }

        @Override
        public boolean hasNext() {
            return index < list.size();
        }

        @Override
        public T next() {
            if (!hasNext()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return list.get(index++);
        }

        @Override
        public void accept(final T value) {
            // A nested next() may have consumed this position already.
            if (++visited > index) {
                index++;
                action.accept(value);
            }
        }
    }

    /**
     * Concatenates the inputs in order. Any mapped view shares this iterator's position.
     * Each pair is consumed before invoking the mapper or a bulk callback. If that
     * function throws, the next read resumes after the consumed pair.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BiIterator<String, Integer> iter1 = BiIterator.of(N.asMap("a", 1));
     * BiIterator<String, Integer> iter2 = BiIterator.of(N.asMap("b", 2));
     * BiIterator<String, Integer> result = Iterators.concat(iter1, iter2);
     * // result.next() => (a, 1)
     * // result.next() => (b, 2)
     * }</pre>
     *
     * @param <A> the first component type
     * @param <B> the second component type
     * @param a the inputs in traversal order. The array is copied and {@code null} entries are skipped.
     * @return the concatenated pairs, or an empty iterator for a {@code null} or empty array
     */
    @SafeVarargs
    public static <A, B> BiIterator<A, B> concat(final BiIterator<A, B>... a) {
        if (N.isEmpty(a)) {
            return BiIterator.empty();
        }

        final ArrayCursor<BiIterator<A, B>> cursor = new ArrayCursor<>(a);

        final class Joined extends BiIterator<A, B> implements Concatenated<BiIterator<A, B>> {
            @Override
            public ConcatCursor<BiIterator<A, B>> concatCursor() {
                return cursor;
            }

            @Override
            public boolean hasNext() {
                return cursor.hasNext();
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if no next element is available from the source iteration.
             */
            @Override
            public Pair<A, B> next() throws NoSuchElementException {
                final BiIterator<A, B> input = cursor.nextSource();
                if (cursor.limits() != null) {
                    return cursor.readLimited(Iterator::next);
                }
                final Pair<A, B> result = input.next();
                cursor.recordRead();
                return result;
            }

            /**
             * {@inheritDoc}
             * @throws IllegalArgumentException if {@code action} is {@code null}.
             * @throws NoSuchElementException if no next element is available from the source iteration.
             * @throws E if {@code action} throws while consuming an element.
             */
            @Override
            protected <E extends Exception> void next(final Throwables.BiConsumer<? super A, ? super B, E> action)
                    throws IllegalArgumentException, NoSuchElementException, E {
                N.checkArgNotNull(action, cs.action);
                read(cursor.nextSource(), action);
            }

            private <E extends Exception> void read(final BiIterator<A, B> input, final Throwables.BiConsumer<? super A, ? super B, E> action) throws E {
                final BiIterator<A, B> fixed = cursor.fixedTupleInput(input);
                if (fixed != null) {
                    cursor.commitFixedTuple(fixed);
                    fixed.next(action);
                    return;
                }

                final ConcatLimit reserved = cursor.reserve();
                final long reservation = reserved == null ? 0 : reserved.view.offset();
                try {
                    input.next((left, right) -> {
                        cursor.finish(reserved, true);
                        action.accept(left, right);
                    });
                } finally {
                    // Only a failed source read still owns this reservation.
                    if (reserved != null && reserved.view.offset() == reservation) {
                        cursor.finish(reserved, false);
                    }
                }
            }

            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.BiConsumer<? super A, ? super B, E> action) throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);

                final Throwables.BiConsumer<A, B, E> deliver = (left, right) -> {
                    cursor.recordRead();
                    action.accept(left, right);
                };
                while (hasNext()) {
                    final BiIterator<A, B> input = cursor.currentSource();
                    if (cursor.limits() != null || input instanceof ImmutableIterator.Limit<?>) {
                        read(input, action);
                    } else if (input.fixedBatchSize() >= 0) {
                        input.foreachRemaining(action);
                    } else {
                        input.next(deliver);
                    }
                }
            }

            @Override
            public long count() {
                return cursor.count(0);
            }

            /**
             * {@inheritDoc}
             * @throws IllegalArgumentException if {@code mapper} is {@code null}.
             */
            @Override
            public <R> ObjIterator<R> map(final BiFunction<? super A, ? super B, ? extends R> mapper) throws IllegalArgumentException {
                N.checkArgNotNull(mapper, cs.mapper);

                return new MappedConcat<BiIterator<A, B>, BiFunction<? super A, ? super B, ? extends R>, R>(cursor, mapper) {
                    @Override
                    ObjIterator<R> mapLimited(final BiFunction<? super A, ? super B, ? extends R> fn) {
                        return Joined.super.map(fn);
                    }

                    @Override
                    R nextFixed(final BiIterator<A, B> input, final BiFunction<? super A, ? super B, ? extends R> fn) {
                        return ((BiIterator.ArrayZip<A, B>) input).nextMapped(fn);
                    }

                    @Override
                    ObjIterator<R> mapInput(final BiIterator<A, B> input, final BiFunction<? super A, ? super B, ? extends R> fn) {
                        return input.map((left, right) -> {
                            consumed();
                            return fn.apply(left, right);
                        });
                    }
                };
            }
        }

        return new Joined();
    }

    /**
     * Concatenates the inputs in order. Any mapped view shares this iterator's position.
     * Each triple is consumed before invoking the mapper or a bulk callback. If that
     * function throws, the next read resumes after the consumed triple.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * TriIterator<Integer, Integer, Integer> iter1 = TriIterator.generate(0, 1, (i, t) -> t.set(1, 2, 3));
     * TriIterator<Integer, Integer, Integer> iter2 = TriIterator.generate(0, 1, (i, t) -> t.set(4, 5, 6));
     * TriIterator<Integer, Integer, Integer> result = Iterators.concat(iter1, iter2);
     * // result.next() => (1, 2, 3)
     * // result.next() => (4, 5, 6)
     * }</pre>
     *
     * @param <A> the first component type
     * @param <B> the second component type
     * @param <C> the third component type
     * @param a the inputs in traversal order. The array is copied and {@code null} entries are skipped.
     * @return the concatenated triples, or an empty iterator for a {@code null} or empty array
     */
    @SafeVarargs
    public static <A, B, C> TriIterator<A, B, C> concat(final TriIterator<A, B, C>... a) {
        if (N.isEmpty(a)) {
            return TriIterator.empty();
        }

        final ArrayCursor<TriIterator<A, B, C>> cursor = new ArrayCursor<>(a);

        final class Joined extends TriIterator<A, B, C> implements Concatenated<TriIterator<A, B, C>> {
            @Override
            public ConcatCursor<TriIterator<A, B, C>> concatCursor() {
                return cursor;
            }

            @Override
            public boolean hasNext() {
                return cursor.hasNext();
            }

            /**
             * {@inheritDoc}
             * @throws NoSuchElementException if no next element is available from the source iteration.
             */
            @Override
            public Triple<A, B, C> next() throws NoSuchElementException {
                final TriIterator<A, B, C> input = cursor.nextSource();
                if (cursor.limits() != null) {
                    return cursor.readLimited(Iterator::next);
                }
                final Triple<A, B, C> result = input.next();
                cursor.recordRead();
                return result;
            }

            /**
             * {@inheritDoc}
             * @throws IllegalArgumentException if {@code action} is {@code null}.
             * @throws NoSuchElementException if no next element is available from the source iteration.
             * @throws E if {@code action} throws while consuming an element.
             */
            @Override
            protected <E extends Exception> void next(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action)
                    throws IllegalArgumentException, NoSuchElementException, E {
                N.checkArgNotNull(action, cs.action);
                read(cursor.nextSource(), action);
            }

            private <E extends Exception> void read(final TriIterator<A, B, C> input, final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action)
                    throws E {
                final TriIterator<A, B, C> fixed = cursor.fixedTupleInput(input);
                if (fixed != null) {
                    cursor.commitFixedTuple(fixed);
                    fixed.next(action);
                    return;
                }

                final ConcatLimit reserved = cursor.reserve();
                final long reservation = reserved == null ? 0 : reserved.view.offset();
                try {
                    input.next((left, middle, right) -> {
                        cursor.finish(reserved, true);
                        action.accept(left, middle, right);
                    });
                } finally {
                    // Only a failed source read still owns this reservation.
                    if (reserved != null && reserved.view.offset() == reservation) {
                        cursor.finish(reserved, false);
                    }
                }
            }

            @Override
            public <E extends Exception> void foreachRemaining(final Throwables.TriConsumer<? super A, ? super B, ? super C, E> action)
                    throws IllegalArgumentException, E {
                N.checkArgNotNull(action, cs.action);

                final Throwables.TriConsumer<A, B, C, E> deliver = (left, middle, right) -> {
                    cursor.recordRead();
                    action.accept(left, middle, right);
                };
                while (hasNext()) {
                    final TriIterator<A, B, C> input = cursor.currentSource();
                    if (cursor.limits() != null || input instanceof ImmutableIterator.Limit<?>) {
                        read(input, action);
                    } else if (input.fixedBatchSize() >= 0) {
                        input.foreachRemaining(action);
                    } else {
                        input.next(deliver);
                    }
                }
            }

            @Override
            public long count() {
                return cursor.count(0);
            }

            /**
             * {@inheritDoc}
             * @throws IllegalArgumentException if {@code mapper} is {@code null}.
             */
            @Override
            public <R> ObjIterator<R> map(final TriFunction<? super A, ? super B, ? super C, ? extends R> mapper) throws IllegalArgumentException {
                N.checkArgNotNull(mapper, cs.mapper);

                return new MappedConcat<TriIterator<A, B, C>, TriFunction<? super A, ? super B, ? super C, ? extends R>, R>(cursor, mapper) {
                    @Override
                    ObjIterator<R> mapLimited(final TriFunction<? super A, ? super B, ? super C, ? extends R> fn) {
                        return Joined.super.map(fn);
                    }

                    @Override
                    R nextFixed(final TriIterator<A, B, C> input, final TriFunction<? super A, ? super B, ? super C, ? extends R> fn) {
                        return ((TriIterator.ArrayZip<A, B, C>) input).nextMapped(fn);
                    }

                    @Override
                    ObjIterator<R> mapInput(final TriIterator<A, B, C> input, final TriFunction<? super A, ? super B, ? super C, ? extends R> fn) {
                        return input.map((left, middle, right) -> {
                            consumed();
                            return fn.apply(left, middle, right);
                        });
                    }
                };
            }
        }

        return new Joined();
    }

    /**
     * Merges two iterators into a single {@code ObjIterator}. The order of elements in the resulting iterator is determined by the provided {@code BiFunction}.
     *
     * <p>Each source iterator is released as soon as it reports exhaustion and is never polled again.
     * If the selector throws, the next read retries the same two elements.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<Integer> iter1 = Arrays.asList(1, 3, 5).iterator();
     * Iterator<Integer> iter2 = Arrays.asList(2, 4, 6).iterator();
     * ObjIterator<Integer> result = Iterators.merge(iter1, iter2,
     *     (a, b) -> a < b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND);
     * // result => [1, 2, 3, 4, 5, 6]
     * }</pre>
     *
     * @param <T> the type of elements in the iterators.
     * @param a the first iterator to be merged, or {@code null} which is treated as an empty iterator; must not be the same non-{@code null} {@code Iterator} instance as {@code b}.
     * @param b the second iterator to be merged, or {@code null} which is treated as an empty iterator; must not be the same non-{@code null} {@code Iterator} instance as {@code a}.
     * @param nextSelector a {@code BiFunction} that determines the order of elements in the resulting iterator.
     *                     The element from {@code a} (the first parameter) is selected if {@code MergeResult.TAKE_FIRST} is returned, otherwise the element from {@code b} (the second parameter) is selected.
     * @return an {@code ObjIterator} that will iterate over the elements of the provided iterators in the order determined by {@code nextSelector}.
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see #merge(Collection, BiFunction)
     * @see #mergeSorted(Iterator, Iterator, Comparator)
     * @see N#merge(Iterable, Iterable, BiFunction)
     */
    public static <T> ObjIterator<T> merge(final Iterator<? extends T> a, final Iterator<? extends T> b,
            final BiFunction<? super T, ? super T, MergeResult> nextSelector) throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        if (a == null && b == null) {
            return ObjIterator.empty();
        }

        return new MergingIterator<>(a, b) {
            @Override
            boolean takeFirst(final T left, final T right) {
                return N.requireNonNull(nextSelector.apply(left, right), "nextSelector returned null") == MergeResult.TAKE_FIRST;
            }
        };
    }

    // Reading the same merge from a source or selector can consume a pending head twice. Guard
    // each read separately so downstream actions can still advance the merge after delivery.
    private abstract static class MergeCursor<T> extends ObjIterator<T> {
        private boolean reading;
        boolean exhausted; // A null return value alone cannot distinguish exhaustion from null data.

        abstract boolean hasPendingHead();

        abstract boolean probe();

        abstract T pull();

        @Override
        public final boolean hasNext() {
            if (hasPendingHead()) {
                return true;
            }

            checkSelection(reading);
            reading = true;

            try {
                return !exhausted && probe();
            } finally {
                reading = false;
            }
        }

        private T readNext() {
            checkSelection(reading);
            reading = true;

            try {
                return exhausted ? null : pull();
            } finally {
                reading = false;
            }
        }

        @Override
        public final T next() throws NoSuchElementException {
            final T value = readNext();

            if (exhausted) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return value;
        }

        @Override
        public final void forEachRemaining(final Consumer<? super T> action) {
            N.requireNonNull(action, cs.action);

            while (true) {
                final T value = readNext();

                if (exhausted) {
                    return;
                }

                action.accept(value);
            }
        }

        @Override
        public final <E extends Exception> void foreachRemaining(final Throwables.Consumer<? super T, E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);

            while (true) {
                final T value = readNext();

                if (exhausted) {
                    return;
                }

                action.accept(value);
            }
        }
    }

    // Both merge variants must retry the same pending heads after a failed comparison. Keep the
    // state machine shared while letting sorted merges call the comparator directly.
    private abstract static class MergingIterator<T> extends MergeCursor<T> {
        private Iterator<? extends T> iterA;
        private Iterator<? extends T> iterB;
        private T nextA;
        private T nextB;
        private boolean hasNextA;
        private boolean hasNextB;

        MergingIterator(final Iterator<? extends T> a, final Iterator<? extends T> b) {
            iterA = a;
            iterB = b;
        }

        abstract boolean takeFirst(T left, T right);

        // Once a source reports exhaustion, release it and drain the other without probing it again.
        private boolean availableA() {
            if (iterA == null) {
                return false;
            }
            if (iterA.hasNext()) {
                return true;
            }

            iterA = null;
            return false;
        }

        private boolean availableB() {
            if (iterB == null) {
                return false;
            }
            if (iterB.hasNext()) {
                return true;
            }

            iterB = null;
            return false;
        }

        @Override
        boolean hasPendingHead() {
            return hasNextA || hasNextB;
        }

        @Override
        boolean probe() {
            return availableA() || availableB();
        }

        @Override
        T pull() {
            if (hasNextA) {
                if (!hasNextB) {
                    if (!availableB()) {
                        return takeA();
                    }

                    nextB = iterB.next();
                    hasNextB = true;
                }

                return selectPending();
            }

            if (hasNextB) {
                if (!availableA()) {
                    return takeB();
                }

                nextA = iterA.next();
                hasNextA = true;
                return selectPending();
            }

            if (availableA()) {
                return nextFromA();
            }

            if (availableB()) {
                return iterB.next();
            }

            exhausted = true;
            return null;
        }

        private T nextFromA() {
            if (availableB()) {
                // Record the first head before advancing the other source, which may throw.
                nextA = iterA.next();
                hasNextA = true;
                nextB = iterB.next();
                hasNextB = true;
                return selectPending();
            }

            return iterA.next();
        }

        private T selectPending() {
            return takeFirst(nextA, nextB) ? takeA() : takeB();
        }

        private T takeA() {
            hasNextA = false;
            final T result = nextA;
            nextA = null;
            return result;
        }

        private T takeB() {
            hasNextB = false;
            final T result = nextB;
            nextB = null;
            return result;
        }
    }

    /**
     * Merges multiple iterators into a single {@code ObjIterator}. The order of elements in the resulting iterator is determined by the provided {@code BiFunction}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Iterator<Integer>> iters = Arrays.asList(
     *     Arrays.asList(1, 3, 5).iterator(),
     *     Arrays.asList(2, 4, 6).iterator()
     * );
     * ObjIterator<Integer> merged = Iterators.merge(iters, (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND);
     * // Yields: 1, 2, 3, 4, 5, 6 (sorted merge)
     * }</pre>
     *
     * <p>For three or more sources, the result is the left fold of
     * {@link #merge(Iterator, Iterator, BiFunction)}. The selector compares the next element of the
     * merged prefix with the head of the next iterator. For example, merging {@code [1, 4]},
     * {@code [2, 5]} and {@code [3, 6]} with {@link MergeResult#minFirst(Comparator)} compares
     * {@code (1,2) (1,3) (4,2) (2,3) (4,5) (4,3) (4,6) (5,6)} in that order.</p>
     *
     * <p>The fold runs iteratively, using constant stack space and {@code O(k)} additional storage
     * for {@code k} sources. Producing {@code n} elements requires at most {@code O(n * k)} comparisons.</p>
     *
     * <p>This method collects the sources returned by the iterator of {@code c}, even when their
     * number differs from {@link Collection#size()}. It reads their elements only on demand.
     * When merging two or more iterators, it releases each source as soon as that source reports
     * exhaustion and never polls it again.</p>
     *
     * @param <T> the type of elements in the iterators.
     * @param c the collection of iterators to be merged, or {@code null}/empty which results in an empty iterator.
     *          {@code null} iterators within {@code c} are treated as empty. Each element must be a <i>distinct</i>
     *          iterator: every position of the fold advances its sources independently, so listing the same
     *          {@code Iterator} instance twice gives an unspecified result.
     * @param nextSelector a {@code BiFunction} that determines the order of elements in the resulting iterator.
     *                     The first parameter is selected if {@code MergeResult.TAKE_FIRST} is returned, otherwise the second parameter is selected.
     * @return an {@code ObjIterator} that will iterate over the elements of the provided iterators in the order determined by {@code nextSelector}, or an empty iterator if {@code c} is {@code null} or empty.
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @throws ArithmeticException if the number of iterators exceeds the maximum supported array length.
     * @see N#merge(Collection, BiFunction)
     */
    public static <T> ObjIterator<T> merge(final Collection<? extends Iterator<? extends T>> c,
            final BiFunction<? super T, ? super T, MergeResult> nextSelector) throws IllegalArgumentException {
        return prepareMerge(c, Iterators::nullToEmptyIterator, nextSelector);
    }

    private static <S, T> ObjIterator<T> prepareMerge(final Collection<? extends S> inputs,
            final Function<? super S, ? extends Iterator<? extends T>> toIterator, final BiFunction<? super T, ? super T, MergeResult> nextSelector) {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        if (inputs == null) {
            return ObjIterator.empty();
        }

        // Outer size() may disagree with its iterator. Dispatch from the iterator alone and avoid a
        // source list entirely for the common zero-, one- and two-source cases.
        final Iterator<? extends S> iter = inputs.iterator();

        if (!iter.hasNext()) {
            return ObjIterator.empty();
        }

        final Iterator<? extends T> first = toIterator.apply(iter.next());

        if (!iter.hasNext()) {
            return ObjIterator.of(first);
        }

        final Iterator<? extends T> second = toIterator.apply(iter.next());

        if (!iter.hasNext()) {
            return merge(first, second, nextSelector);
        }

        // Ordinary lists have a reliable size. Limit the reservation until every
        // source factory succeeds, and never ask an arbitrary collection for its size.
        final int initial = InternalUtil.isIndexReadable(inputs) || inputs.getClass() == LinkedList.class ? Math.max(3, Math.min(inputs.size(), 65_536)) : 4;
        @SuppressWarnings("unchecked")
        Iterator<? extends T>[] sources = new Iterator[initial];
        sources[0] = first;
        sources[1] = second;
        int count = 2;

        do {
            if (count == sources.length) {
                // Grow just this owned array. No intermediate list or second full copy is needed.
                final int capacity = (int) Math.min(2L * count, N.MAX_ARRAY_SIZE);

                if (capacity == count) {
                    throw new ArithmeticException("Too many sources to merge");
                }

                sources = Arrays.copyOf(sources, capacity);
            }

            sources[count++] = toIterator.apply(iter.next());
        } while (iter.hasNext());

        return mergeSources(sources, count, nextSelector);
    }

    private static <T> Iterator<? extends T> nullToEmptyIterator(final Iterator<? extends T> iterator) {
        return iterator == null ? ObjIterator.<T> empty() : iterator;
    }

    /**
     * Executes the left fold of the first {@code count} independent iterators in an owned array.
     * Node {@code k} merges the previous prefix with {@code sources[k + 1]}. Recording its pending
     * heads avoids recursive calls without changing the order of selector invocations.
     * The caller supplies a non-null selector and transfers ownership of the source array.
     */
    static <T> ObjIterator<T> mergeSources(final Iterator<? extends T>[] sources, final int count,
            final BiFunction<? super T, ? super T, MergeResult> nextSelector) {
        if (count == 0) {
            return ObjIterator.empty();
        } else if (count == 1) {
            return ObjIterator.of(sources[0]);
        } else if (count == 2) {
            return merge(sources[0], sources[1], nextSelector);
        }

        final class Fold extends MergeCursor<T> {
            private static final Iterator<?>[] NO_INPUTS = {};
            private Iterator<? extends T>[] inputs;
            private BiFunction<? super T, ? super T, MergeResult> selector;
            private Object[] nextA;
            private Object[] nextB;
            private boolean[] hasNextB;

            // A pending left head blocks reads from every lower node until it is selected. These
            // heads therefore form a stack. Resume at its top instead of rescanning all the nodes.
            private int[] previousA;
            private int pendingA = -1;
            private int firstRight;
            private int top;

            Fold(final Iterator<? extends T>[] inputs, final int nodes, final BiFunction<? super T, ? super T, MergeResult> selector) {
                this.inputs = inputs;
                this.selector = selector;
                nextA = new Object[nodes];
                nextB = new Object[nodes];
                hasNextB = new boolean[nodes];
                previousA = new int[nodes];
                top = nodes - 1;
            }

            @SuppressWarnings("unchecked")
            private void finish() {
                exhausted = true;
                // The shared empty arrays release all per-source storage at the last probe.
                inputs = (Iterator<? extends T>[]) NO_INPUTS;
                selector = null;
                nextA = N.EMPTY_OBJECT_ARRAY;
                nextB = N.EMPTY_OBJECT_ARRAY;
                hasNextB = N.EMPTY_BOOLEAN_ARRAY;
                previousA = N.EMPTY_INT_ARRAY;
            }

            private boolean available(final int index) {
                final Iterator<? extends T> source = inputs[index];

                if (source == null) {
                    return false;
                }
                if (source.hasNext()) {
                    return true;
                }

                // A drained right source with no pending right head now passes the prefix through.
                // Drop such nodes at the end so a long left tail costs no extra work per value.
                inputs[index] = null;

                while (top >= 0 && inputs[top + 1] == null) {
                    top--;
                }

                return false;
            }

            @Override
            boolean hasPendingHead() {
                return pendingA >= 0;
            }

            @Override
            boolean probe() {
                for (int j = top; j >= firstRight; j--) {
                    if (hasNextB[j] || available(j + 1)) {
                        return true;
                    }
                }

                if (available(0)) {
                    return true;
                }
                finish();
                return false;
            }

            @Override
            @SuppressWarnings("unchecked")
            T pull() {
                int j = pendingA;
                T value;

                if (j >= 0) {
                    value = produceFromPendingA(j);
                } else if (available(0)) {
                    j = 0;
                    value = produceFromLeafZero();
                } else {
                    j = firstRight;

                    while (j <= top && !hasNextB[j] && !available(j + 1)) {
                        j++;
                    }

                    firstRight = j;

                    if (j > top) {
                        finish();
                        return null;
                    }

                    if (hasNextB[j]) {
                        value = (T) nextB[j];
                        releaseB(j);
                    } else {
                        value = inputs[j + 1].next();
                    }
                }

                for (int k = j + 1; k <= top;) {
                    if (inputs[k + 1] != null) {
                        // Save the value from below before hasNext(), next() or the selector can fail.
                        pendA(k, value);
                        value = produceFromPendingA(k);
                        k++;
                    } else {
                        // An exhausted right source can never have another pending head.
                        // Reuse its vacant stack slot to jump across this gap on later reads.
                        int next = k;
                        do {
                            next = Math.max(next + 1, previousA[next]);
                        } while (next <= top && inputs[next + 1] == null);
                        previousA[k] = next;
                        k = next;
                    }
                }

                return value;
            }

            @SuppressWarnings("unchecked")
            private T produceFromPendingA(final int k) {
                if (!hasNextB[k]) {
                    if (!available(k + 1)) {
                        final T a = (T) nextA[k];
                        releaseA(k);
                        return a;
                    }

                    pendB(k, inputs[k + 1].next());
                }

                return select(k, (T) nextA[k], (T) nextB[k]);
            }

            @SuppressWarnings("unchecked")
            private T produceFromLeafZero() {
                // Match a two-source merge's lookahead before taking either head.
                if (!hasNextB[0] && !available(1)) {
                    return inputs[0].next();
                }

                final T a = inputs[0].next();
                pendA(0, a);

                if (!hasNextB[0]) {
                    pendB(0, inputs[1].next());
                }

                return select(0, a, (T) nextB[0]);
            }

            private T select(final int k, final T a, final T b) {
                // Leave both heads pending if the selector fails.
                if (N.requireNonNull(selector.apply(a, b), "nextSelector returned null") == MergeResult.TAKE_FIRST) {
                    releaseA(k);
                    return a;
                }

                releaseB(k);
                return b;
            }

            private void pendA(final int k, final T a) {
                nextA[k] = a;
                previousA[k] = pendingA;
                pendingA = k;
            }

            private void pendB(final int k, final T b) {
                nextB[k] = b;
                hasNextB[k] = true;
            }

            private void releaseA(final int k) {
                pendingA = previousA[k];
                nextA[k] = null;
            }

            private void releaseB(final int k) {
                hasNextB[k] = false;
                nextB[k] = null;
            }
        }

        return new Fold(sources, count - 1, nextSelector);
    }

    /**
     * Merges two {@code Iterable} objects into a single {@code ObjIterator}. The order of elements in the resulting iterator is determined by the provided {@code BiFunction}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> list1 = Arrays.asList(1, 3, 5);
     * List<Integer> list2 = Arrays.asList(2, 4, 6);
     * ObjIterator<Integer> merged = Iterators.merge(list1, list2, (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND);
     * // Yields: 1, 2, 3, 4, 5, 6 (sorted merge)
     * }</pre>
     *
     * @param <T> the type of elements in the {@code Iterable} objects.
     * @param a the first {@code Iterable} object to be merged, or {@code null} which is treated as empty.
     * @param b the second {@code Iterable} object to be merged, or {@code null} which is treated as empty.
     * @param nextSelector a {@code BiFunction} that determines the order of elements in the resulting iterator.
     *                     The element from {@code a} (the first parameter) is selected if {@code MergeResult.TAKE_FIRST} is returned, otherwise the element from {@code b} (the second parameter) is selected.
     * @return an {@code ObjIterator} that will iterate over the elements of the provided {@code Iterable} objects in the order determined by {@code nextSelector}.
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @see #merge(Iterator, Iterator, BiFunction)
     * @see #mergeIterables(Collection, BiFunction)
     */
    public static <T> ObjIterator<T> merge(final Iterable<? extends T> a, final Iterable<? extends T> b,
            final BiFunction<? super T, ? super T, MergeResult> nextSelector) throws IllegalArgumentException {
        N.checkArgNotNull(nextSelector, cs.nextSelector);

        final Iterator<? extends T> iterA = N.iterate(a);
        final Iterator<? extends T> iterB = N.iterate(b);

        return merge(iterA, iterB, nextSelector);

    }

    /**
     * Merges multiple {@code Iterable} objects into a single {@code ObjIterator}. The order of elements in the resulting iterator is determined by the provided {@code BiFunction}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<List<Integer>> lists = Arrays.asList(
     *     Arrays.asList(1, 4, 7),
     *     Arrays.asList(2, 5, 8),
     *     Arrays.asList(3, 6, 9)
     * );
     * ObjIterator<Integer> merged = Iterators.mergeIterables(lists, (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND);
     * // Yields: 1, 2, 3, 4, 5, 6, 7, 8, 9 (sorted merge)
     * }</pre>
     *
     * <p>This method obtains the source iterators immediately and reads their elements on demand.
     * It uses the sources actually returned by iterating {@code iterables}, even when their
     * number differs from {@link Collection#size()}. See {@link #merge(Collection, BiFunction)}
     * for the order of selector calls, storage requirements and handling of exhausted iterators.</p>
     *
     * @param <T> the type of elements in the {@code Iterable} objects.
     * @param iterables the collection of {@code Iterable} objects to be merged, or {@code null}/empty which results in an empty iterator.
     *                  {@code null} {@code Iterable}s within {@code iterables} are treated as empty.
     * @param nextSelector a {@code BiFunction} that determines the order of elements in the resulting iterator.
     *                     The first parameter is selected if {@code MergeResult.TAKE_FIRST} is returned, otherwise the second parameter is selected.
     * @return an {@code ObjIterator} that will iterate over the elements of the provided {@code Iterable} objects in the order determined by {@code nextSelector}, or an empty iterator if {@code iterables} is {@code null} or empty.
     * @throws IllegalArgumentException if {@code nextSelector} is {@code null}.
     * @throws NullPointerException if {@code nextSelector} returns {@code null} (thrown lazily, when the two elements are compared)
     * @throws ArithmeticException if the number of iterables exceeds the maximum supported array length.
     * @see #merge(Collection, BiFunction)
     */
    public static <T> ObjIterator<T> mergeIterables(final Collection<? extends Iterable<? extends T>> iterables,
            final BiFunction<? super T, ? super T, MergeResult> nextSelector) throws IllegalArgumentException {
        return prepareMerge(iterables, N::iterate, nextSelector);
    }

    /**
     * Merges two sorted Iterators into a single ObjIterator, which will iterate over the elements of each Iterator in a sorted order.
     * The elements in the Iterators should implement the {@code Comparable} interface.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<Integer> iter1 = Arrays.asList(1, 3, 5).iterator();
     * Iterator<Integer> iter2 = Arrays.asList(2, 4, 6).iterator();
     * ObjIterator<Integer> result = Iterators.mergeSorted(iter1, iter2);
     * // result => [1, 2, 3, 4, 5, 6]
     * }</pre>
     *
     * <p><b>{@code null} elements:</b> the natural ordering used here is {@link Comparators#naturalOrder()}, which is
     * null-friendly and sorts {@code null} <i>first</i>; it does not throw {@link NullPointerException} the way
     * {@link Comparator#naturalOrder()} would. Both inputs must therefore be sorted nulls-first as well. Pass an
     * explicit comparator to {@link #mergeSorted(Iterator, Iterator, Comparator)} for any other {@code null} policy.</p>
     *
     * <p>The inputs must advance independently. Use distinct iterators when reading the same collection twice.
     * When elements compare equal, the one from {@code sortedA} is returned first.</p>
     *
     * @param <T> the type of elements in the Iterators, which must be {@code Comparable} to one another.
     * @param sortedA the first Iterator to be merged, or {@code null} which is treated as empty. It should be in
     *        non-descending order, with {@code null}s first.
     * @param sortedB the second Iterator to be merged, or {@code null} which is treated as empty. It should be in
     *        non-descending order, with {@code null}s first.
     * @return an ObjIterator that will iterate over the elements of the provided Iterators in a sorted order.
     * @see #mergeSorted(Iterator, Iterator, Comparator)
     * @see Comparators#naturalOrder()
     */
    @SuppressWarnings("unchecked")
    public static <T extends Comparable<? super T>> ObjIterator<T> mergeSorted(final Iterator<? extends T> sortedA, final Iterator<? extends T> sortedB) {
        return mergeSorted(sortedA, sortedB, N.NATURAL_COMPARATOR);
    }

    /**
     * Merges two sorted iterators into a single {@code ObjIterator}, which will iterate over the elements of each iterator in a sorted order.
     * The order of elements in the resulting iterator is determined by the provided {@code Comparator}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<Integer> iter1 = Arrays.asList(5, 3, 1).iterator();
     * Iterator<Integer> iter2 = Arrays.asList(6, 4, 2).iterator();
     * ObjIterator<Integer> result = Iterators.mergeSorted(iter1, iter2, Comparator.reverseOrder());
     * // result => [6, 5, 4, 3, 2, 1]
     * }</pre>
     *
     * <p>The inputs must advance independently. Use distinct iterators when reading the same collection twice.
     * When elements compare equal, the one from {@code sortedA} is returned first.</p>
     *
     * @param <T> the type of elements in the iterators.
     * @param sortedA the first iterator to be merged, or {@code null} which is treated as empty. It should already be
     *        sorted according to {@code comparator}.
     * @param sortedB the second iterator to be merged, or {@code null} which is treated as empty. It should already be
     *        sorted according to {@code comparator}.
     * @param comparator the {@code Comparator} to determine the order of elements in the resulting iterator.
     * @return an {@code ObjIterator} that will iterate over the elements of the provided iterators in a sorted order.
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     */
    public static <T> ObjIterator<T> mergeSorted(final Iterator<? extends T> sortedA, final Iterator<? extends T> sortedB,
            final Comparator<? super T> comparator) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        if (sortedA == null && sortedB == null) {
            return ObjIterator.empty();
        }

        return new MergingIterator<>(sortedA, sortedB) {
            @Override
            boolean takeFirst(final T left, final T right) {
                return comparator.compare(left, right) <= 0;
            }
        };
    }

    /**
     * Merges two sorted Iterable objects into a single ObjIterator, which will iterate over the elements of each Iterable in a sorted order.
     * The elements in the Iterable objects should implement the {@code Comparable} interface.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> listA = Arrays.asList(1, 3, 5, 7);
     * List<Integer> listB = Arrays.asList(2, 4, 6, 8);
     * ObjIterator<Integer> merged = Iterators.mergeSorted(listA, listB);
     * // Iterates through: 1, 2, 3, 4, 5, 6, 7, 8
     * }</pre>
     *
     * <p><b>{@code null} elements:</b> the natural ordering used here is {@link Comparators#naturalOrder()}, which is
     * null-friendly and sorts {@code null} <i>first</i>; it does not throw {@link NullPointerException} the way
     * {@link Comparator#naturalOrder()} would. Both inputs must therefore be sorted nulls-first as well. Pass an
     * explicit comparator to {@link #mergeSorted(Iterable, Iterable, Comparator)} for any other {@code null} policy.</p>
     *
     * <p><b>Stable:</b> of two elements that compare equal, the one from {@code sortedA} is returned first.</p>
     *
     * @param <T> the type of elements in the Iterable objects, which must be {@code Comparable} to one another.
     * @param sortedA the first Iterable object to be merged, or {@code null} which is treated as empty. It should be
     *        in non-descending order, with {@code null}s first.
     * @param sortedB the second Iterable object to be merged, or {@code null} which is treated as empty. It should be
     *        in non-descending order, with {@code null}s first.
     * @return an ObjIterator that will iterate over the elements of the provided Iterable objects in a sorted order.
     * @see #mergeSorted(Iterable, Iterable, Comparator)
     * @see Comparators#naturalOrder()
     */
    @SuppressWarnings("unchecked")
    public static <T extends Comparable<? super T>> ObjIterator<T> mergeSorted(final Iterable<? extends T> sortedA, final Iterable<? extends T> sortedB) {
        return mergeSorted(sortedA, sortedB, N.NATURAL_COMPARATOR);
    }

    /**
     * Merges two sorted {@code Iterable} objects into a single {@code ObjIterator}, which will iterate over the elements of each {@code Iterable} in the order determined by the provided {@code Comparator}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> listA = Arrays.asList("apple", "cherry", "grape");
     * List<String> listB = Arrays.asList("banana", "date", "fig");
     * ObjIterator<String> merged = Iterators.mergeSorted(listA, listB, Comparator.naturalOrder());
     * // Iterates through: "apple", "banana", "cherry", "date", "fig", "grape"
     * }</pre>
     *
     * <p><b>Stable:</b> of two elements that compare equal, the one from {@code sortedA} is returned first.</p>
     *
     * @param <T> the type of elements in the {@code Iterable} objects.
     * @param sortedA the first {@code Iterable} object to be merged, or {@code null} which is treated as empty. It
     *        should already be sorted according to {@code comparator}.
     * @param sortedB the second {@code Iterable} object to be merged, or {@code null} which is treated as empty. It
     *        should already be sorted according to {@code comparator}.
     * @param comparator the {@code Comparator} to determine the order of elements in the resulting iterator.
     * @return an {@code ObjIterator} that will iterate over the elements of the provided {@code Iterable} objects in a sorted order.
     * @throws IllegalArgumentException if {@code comparator} is {@code null}.
     */
    public static <T> ObjIterator<T> mergeSorted(final Iterable<? extends T> sortedA, final Iterable<? extends T> sortedB,
            final Comparator<? super T> comparator) throws IllegalArgumentException {
        N.checkArgNotNull(comparator, cs.comparator);

        final Iterator<? extends T> iterA = N.iterate(sortedA);
        final Iterator<? extends T> iterB = N.iterate(sortedB);

        return mergeSorted(iterA, iterB, comparator);
    }

    // A zip can skip a whole batch only if all its live inputs can advance without
    // callbacks. Otherwise keep the scalar limit reservation and failure recovery.
    interface FixedZip {
        long advanceFixed(long limit);

        static <T> Iterator<T> input(final Iterable<T> values) {
            if (values == null) {
                return null;
            }
            // The JDK iterator of nCopies hides its run length.
            return values instanceof List<T> list && N.isCopiesList(list) ? ObjIterator.of(list) : values.iterator();
        }

        static long size(final Iterator<?> input) {
            return input == null ? 0 : input instanceof ImmutableIterator<?> cursor ? cursor.fixedBatchSize() : -1;
        }

        static <T> Iterator<T> advance(final Iterator<T> input, final long rows) {
            if (input == null) {
                return null;
            }
            final ImmutableIterator<?> cursor = (ImmutableIterator<?>) input;
            cursor.advanceBatch(rows);
            return cursor.fixedBatchSize() == 0 ? null : input;
        }
    }

    // The mapped view and its array zip share a cursor. Either may consume the last
    // tuple, so release the mapper on the last read or on observing exhaustion.
    abstract static class ArrayZipMapping<F, R> extends ObjIterator<R> {
        private F mapper;

        ArrayZipMapping(final F mapper) {
            this.mapper = mapper;
        }

        final boolean hasNext(final int cursor, final int length) {
            if (cursor < length) {
                return true;
            }
            mapper = null;
            return false;
        }

        // Array reads cannot call user code. Release the mapper before the final
        // callback so a throwing or recursive mapper cannot leave it attached.
        final F mapperForNext(final int cursor, final int length) {
            if (cursor < length - 1) {
                return mapper;
            }

            final F fn = mapper;
            mapper = null;

            if (cursor >= length) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return fn;
        }
    }

    /**
     * Zips two iterators into a single {@code ObjIterator}, which will iterate over the elements of each iterator in matching positions on the calling thread.
     * The resulting elements are determined by the provided {@code BiFunction}.
     *
     * <p>Once an input iterator's {@code hasNext()} returns {@code false}, that input is treated as exhausted and is not
     * queried again, as in {@code BiIterator.zip} and {@code TriIterator.zip}.</p>
     *
     * <p>The input iterators must advance independently. When using the same collection more than once,
     * obtain a separate iterator for each position.</p>
     *
     * <p>Inputs are read from left to right. If a read fails, a retry reuses the values already read for that
     * pair. Any movement of the failing input cannot be undone. A failure in {@code zipFunction} or a
     * downstream action consumes the completed pair.
     * A recursive probe or read of this zip from an input's {@code hasNext()} or {@code next()} throws
     * {@link IllegalStateException}. Mappers and downstream actions may read subsequent values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> a = Arrays.asList("a", "b").iterator();
     * Iterator<Integer> b = Arrays.asList(1, 2).iterator();
     * ObjIterator<String> result = Iterators.zip(a, b, (s, i) -> s + i);
     * // result.next() => "a1"
     * // result.next() => "b2"
     * }</pre>
     *
     * @param <A> the type of elements in the first iterator.
     * @param <B> the type of elements in the second iterator.
     * @param <R> the type of elements in the resulting {@code ObjIterator}.
     * @param a the first iterator to be zipped, or {@code null} which is treated as an empty iterator.
     * @param b the second iterator to be zipped, or {@code null} which is treated as an empty iterator.
     * @param zipFunction a {@code BiFunction} that takes an element from each iterator and returns a new element for the resulting {@code ObjIterator}.
     * @return an {@code ObjIterator} that will iterate over the elements created by {@code zipFunction}. The resulting iterator stops as soon as either input iterator is exhausted.
     * Calling {@code next()} after exhaustion throws {@link NoSuchElementException} without advancing either input iterator.
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see #zip(Iterator, Iterator, Object, Object, BiFunction)
     * @see N#zip(Iterable, Iterable, BiFunction)
     * @see Maps#zip(Iterable, Iterable)
     */
    public static <A, B, R> ObjIterator<R> zip(final Iterator<? extends A> a, final Iterator<? extends B> b,
            final BiFunction<? super A, ? super B, ? extends R> zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (a == null || b == null) {
            return ObjIterator.empty();
        }

        return BiIterator.<A, B> zip(a, b).map(zipFunction);
    }

    /**
     * Zips two {@code Iterable} objects into a single {@code ObjIterator}, which will iterate over the elements of each {@code Iterable} in matching positions on the calling thread.
     * The resulting elements are determined by the provided {@code BiFunction}.
     *
     * <p>The input iterators must advance independently. When using the same collection more than once,
     * obtain a separate iterator for each position.</p>
     *
     * <p>Inputs are read from left to right. If a read fails, a retry reuses the values already read for that
     * pair. Any movement of the failing input cannot be undone. A failure in {@code zipFunction} or a
     * downstream action consumes the completed pair.
     * A recursive probe or read of this zip from an input's {@code hasNext()} or {@code next()} throws
     * {@link IllegalStateException}. Mappers and downstream actions may read subsequent values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> a = Arrays.asList("a", "b");
     * List<Integer> b = Arrays.asList(1, 2);
     * ObjIterator<String> result = Iterators.zip(a, b, (s, i) -> s + i);
     * // result.next() => "a1"
     * // result.next() => "b2"
     * }</pre>
     *
     * @param <A> the type of elements in the first {@code Iterable}.
     * @param <B> the type of elements in the second {@code Iterable}.
     * @param <R> the type of elements in the resulting {@code ObjIterator}.
     * @param a the first {@code Iterable} to be zipped, or {@code null} which is treated as empty.
     * @param b the second {@code Iterable} to be zipped, or {@code null} which is treated as empty.
     * @param zipFunction a {@code BiFunction} that takes an element from each {@code Iterable} and returns a new element for the resulting {@code ObjIterator}.
     * @return an {@code ObjIterator} that will iterate over the elements created by {@code zipFunction}. The resulting iterator stops as soon as either input is exhausted.
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see #zip(Iterator, Iterator, BiFunction)
     * @see #zip(Iterable, Iterable, Object, Object, BiFunction)
     */
    public static <A, B, R> ObjIterator<R> zip(final Iterable<? extends A> a, final Iterable<? extends B> b,
            final BiFunction<? super A, ? super B, ? extends R> zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (a == null || b == null) {
            return ObjIterator.empty();
        }

        return zip(a.iterator(), b.iterator(), zipFunction);
    }

    /**
     * Zips three iterators into a single {@code ObjIterator}, which will iterate over the elements of each iterator in matching positions on the calling thread.
     * The resulting elements are determined by the provided {@code TriFunction}.
     *
     * <p>Once an input iterator's {@code hasNext()} returns {@code false}, that input is treated as exhausted and is not
     * queried again, as in {@code BiIterator.zip} and {@code TriIterator.zip}.</p>
     *
     * <p>The input iterators must advance independently. When using the same collection more than once,
     * obtain a separate iterator for each position.</p>
     *
     * <p>Inputs are read from left to right. If a read fails, a retry reuses the values already read for that
     * triple. Any movement of the failing input cannot be undone. A failure in {@code zipFunction} or a
     * downstream action consumes the completed triple.
     * A recursive probe or read of this zip from an input's {@code hasNext()} or {@code next()} throws
     * {@link IllegalStateException}. Mappers and downstream actions may read subsequent values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> a = Arrays.asList("a").iterator();
     * Iterator<Integer> b = Arrays.asList(1).iterator();
     * Iterator<Boolean> c = Arrays.asList(true).iterator();
     * ObjIterator<String> result = Iterators.zip(a, b, c, (s, i, bool) -> s + i + bool);
     * // result.next() => "a1true"
     * }</pre>
     *
     * @param <A> the type of elements in the first iterator.
     * @param <B> the type of elements in the second iterator.
     * @param <C> the type of elements in the third iterator.
     * @param <R> the type of elements in the resulting {@code ObjIterator}.
     * @param a the first iterator to be zipped, or {@code null} which is treated as an empty iterator.
     * @param b the second iterator to be zipped, or {@code null} which is treated as an empty iterator.
     * @param c the third iterator to be zipped, or {@code null} which is treated as an empty iterator.
     * @param zipFunction a {@code TriFunction} that takes an element from each iterator and returns a new element for the resulting {@code ObjIterator}.
     * @return an {@code ObjIterator} that will iterate over the elements created by {@code zipFunction}. The resulting iterator stops as soon as any input iterator is exhausted.
     * Calling {@code next()} after exhaustion throws {@link NoSuchElementException} without advancing any input iterator.
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see #zip(Iterator, Iterator, Iterator, Object, Object, Object, TriFunction)
     * @see N#zip(Iterable, Iterable, Iterable, TriFunction)
     */
    public static <A, B, C, R> ObjIterator<R> zip(final Iterator<? extends A> a, final Iterator<? extends B> b, final Iterator<? extends C> c,
            final TriFunction<? super A, ? super B, ? super C, ? extends R> zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (a == null || b == null || c == null) {
            return ObjIterator.empty();
        }

        return TriIterator.<A, B, C> zip(a, b, c).map(zipFunction);
    }

    /**
     * Zips three {@code Iterable} objects into a single {@code ObjIterator}, which will iterate over the elements of each {@code Iterable} in matching positions on the calling thread.
     * The resulting elements are determined by the provided {@code TriFunction}.
     *
     * <p>The input iterators must advance independently. When using the same collection more than once,
     * obtain a separate iterator for each position.</p>
     *
     * <p>Inputs are read from left to right. If a read fails, a retry reuses the values already read for that
     * triple. Any movement of the failing input cannot be undone. A failure in {@code zipFunction} or a
     * downstream action consumes the completed triple.
     * A recursive probe or read of this zip from an input's {@code hasNext()} or {@code next()} throws
     * {@link IllegalStateException}. Mappers and downstream actions may read subsequent values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> names = Arrays.asList("Alice", "Bob");
     * List<Integer> ages = Arrays.asList(30, 25);
     * List<String> cities = Arrays.asList("NYC", "LA");
     * ObjIterator<String> result = Iterators.zip(names, ages, cities, (name, age, city) -> name + "," + age + "," + city);
     * // result.next() => "Alice,30,NYC"
     * // result.next() => "Bob,25,LA"
     * }</pre>
     *
     * @param <A> the type of elements in the first {@code Iterable}.
     * @param <B> the type of elements in the second {@code Iterable}.
     * @param <C> the type of elements in the third {@code Iterable}.
     * @param <R> the type of elements in the resulting {@code ObjIterator}.
     * @param a the first {@code Iterable} to be zipped, or {@code null} which is treated as empty.
     * @param b the second {@code Iterable} to be zipped, or {@code null} which is treated as empty.
     * @param c the third {@code Iterable} to be zipped, or {@code null} which is treated as empty.
     * @param zipFunction a {@code TriFunction} that takes an element from each {@code Iterable} and returns a new element for the resulting {@code ObjIterator}.
     * @return an {@code ObjIterator} that will iterate over the elements created by {@code zipFunction}. The resulting iterator stops as soon as any input is exhausted.
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see #zip(Iterator, Iterator, Iterator, TriFunction)
     * @see #zip(Iterable, Iterable, Iterable, Object, Object, Object, TriFunction)
     */
    public static <A, B, C, R> ObjIterator<R> zip(final Iterable<? extends A> a, final Iterable<? extends B> b, final Iterable<? extends C> c,
            final TriFunction<? super A, ? super B, ? super C, ? extends R> zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (a == null || b == null || c == null) {
            return ObjIterator.empty();
        }

        return zip(a.iterator(), b.iterator(), c.iterator(), zipFunction);
    }

    /**
     * Zips two Iterators into a single ObjIterator, using default values when one iterator is exhausted.
     * This method can be used to combine two Iterators into one, which will iterate over the elements of each Iterator in matching positions on the calling thread.
     * When one iterator is exhausted, the provided default values are used.
     * The resulting elements are determined by the provided BiFunction {@code zipFunction}.
     *
     * <p>Once an input iterator's {@code hasNext()} returns {@code false}, that input is treated as exhausted and is not
     * queried again, as in {@code BiIterator.zip} and {@code TriIterator.zip}.</p>
     *
     * <p>Inputs are read from left to right. If a read fails, a retry reuses the values already read for that
     * pair. Any movement of the failing input cannot be undone. A failure in {@code zipFunction} or a
     * downstream action consumes the completed pair.
     * A recursive probe or read of this zip from an input's {@code hasNext()} or {@code next()} throws
     * {@link IllegalStateException}. Mappers and downstream actions may read subsequent values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> a = Arrays.asList("a").iterator();
     * Iterator<Integer> b = Arrays.asList(1, 2).iterator();
     * ObjIterator<String> result = Iterators.zip(a, b, "empty", 0, (s, i) -> s + i);
     * // result.next() => "a1"
     * // result.next() => "empty2"
     * }</pre>
     *
     * @param <A> the type of elements in the first Iterator.
     * @param <B> the type of elements in the second Iterator.
     * @param <R> the type of elements in the resulting ObjIterator.
     * @param a the first Iterator to be zipped, or {@code null} which is treated as an empty iterator.
     * @param b the second Iterator to be zipped, or {@code null} which is treated as an empty iterator.
     * @param valueForNoneA the default value to be used when the first Iterator is exhausted.
     * @param valueForNoneB the default value to be used when the second Iterator is exhausted.
     * @param zipFunction a BiFunction that takes an element from each Iterator and returns a new element for the resulting ObjIterator.
     * @return an ObjIterator that will iterate over the elements created by {@code zipFunction}. The resulting iterator continues until both input iterators are exhausted, substituting the corresponding default value for an exhausted iterator.
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see #zip(Iterator, Iterator, BiFunction)
     */
    public static <A, B, R> ObjIterator<R> zip(final Iterator<? extends A> a, final Iterator<? extends B> b, final A valueForNoneA, final B valueForNoneB,
            final BiFunction<? super A, ? super B, ? extends R> zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (a == null && b == null) {
            return ObjIterator.empty();
        }

        return BiIterator.<A, B> zip(a, b, valueForNoneA, valueForNoneB).map(zipFunction);
    }

    /**
     * Zips two Iterable objects into a single ObjIterator, using default values when one iterator is exhausted.
     * This method can be used to combine two Iterable objects into one, which will iterate over the elements of each Iterable in matching positions on the calling thread.
     * When one iterator is exhausted, the provided default values are used.
     * The resulting elements are determined by the provided BiFunction {@code zipFunction}.
     *
     * <p>Inputs are read from left to right. If a read fails, a retry reuses the values already read for that
     * pair. Any movement of the failing input cannot be undone. A failure in {@code zipFunction} or a
     * downstream action consumes the completed pair.
     * A recursive probe or read of this zip from an input's {@code hasNext()} or {@code next()} throws
     * {@link IllegalStateException}. Mappers and downstream actions may read subsequent values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> a = Arrays.asList("a");
     * List<Integer> b = Arrays.asList(1, 2);
     * ObjIterator<String> result = Iterators.zip(a, b, "empty", 0, (s, i) -> s + i);
     * // result.next() => "a1"
     * // result.next() => "empty2"
     * }</pre>
     *
     * @param <A> the type of elements in the first Iterable.
     * @param <B> the type of elements in the second Iterable.
     * @param <R> the type of elements in the resulting ObjIterator.
     * @param a the first Iterable to be zipped, or {@code null} which is treated as empty.
     * @param b the second Iterable to be zipped, or {@code null} which is treated as empty.
     * @param valueForNoneA the default value to be used when the first Iterable is exhausted.
     * @param valueForNoneB the default value to be used when the second Iterable is exhausted.
     * @param zipFunction a BiFunction that takes an element from each Iterable and returns a new element for the resulting ObjIterator.
     * @return an ObjIterator that will iterate over the elements created by {@code zipFunction}. The resulting iterator continues until both inputs are exhausted, substituting the corresponding default value for an exhausted input.
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see #zip(Iterable, Iterable, BiFunction)
     */
    public static <A, B, R> ObjIterator<R> zip(final Iterable<? extends A> a, final Iterable<? extends B> b, final A valueForNoneA, final B valueForNoneB,
            final BiFunction<? super A, ? super B, ? extends R> zipFunction) throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return zip(a == null ? null : a.iterator(), b == null ? null : b.iterator(), valueForNoneA, valueForNoneB, zipFunction);
    }

    /**
     * Zips three Iterators into a single ObjIterator, using default values when one iterator is exhausted.
     * This method can be used to combine three Iterators into one, which will iterate over the elements of each Iterator in matching positions on the calling thread.
     * When one iterator is exhausted, the provided default values are used.
     * The resulting elements are determined by the provided TriFunction {@code zipFunction}.
     *
     * <p>Once an input iterator's {@code hasNext()} returns {@code false}, that input is treated as exhausted and is not
     * queried again, as in {@code BiIterator.zip} and {@code TriIterator.zip}.</p>
     *
     * <p>Inputs are read from left to right. If a read fails, a retry reuses the values already read for that
     * triple. Any movement of the failing input cannot be undone. A failure in {@code zipFunction} or a
     * downstream action consumes the completed triple.
     * A recursive probe or read of this zip from an input's {@code hasNext()} or {@code next()} throws
     * {@link IllegalStateException}. Mappers and downstream actions may read subsequent values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> names = Arrays.asList("Alice").iterator();
     * Iterator<Integer> ages = Arrays.asList(30, 25).iterator();
     * Iterator<String> cities = Arrays.asList("NYC").iterator();
     * ObjIterator<String> result = Iterators.zip(names, ages, cities, "Unknown", 0, "N/A",
     *     (name, age, city) -> name + "," + age + "," + city);
     * // result.next() => "Alice,30,NYC"
     * // result.next() => "Unknown,25,N/A"
     * }</pre>
     *
     * @param <A> the type of elements in the first Iterator.
     * @param <B> the type of elements in the second Iterator.
     * @param <C> the type of elements in the third Iterator.
     * @param <R> the type of elements in the resulting ObjIterator.
     * @param a the first Iterator to be zipped, or {@code null} which is treated as an empty iterator.
     * @param b the second Iterator to be zipped, or {@code null} which is treated as an empty iterator.
     * @param c the third Iterator to be zipped, or {@code null} which is treated as an empty iterator.
     * @param valueForNoneA the default value to be used when the first Iterator is exhausted.
     * @param valueForNoneB the default value to be used when the second Iterator is exhausted.
     * @param valueForNoneC the default value to be used when the third Iterator is exhausted.
     * @param zipFunction a TriFunction that takes an element from each Iterator and returns a new element for the resulting ObjIterator.
     * @return an ObjIterator that will iterate over the elements created by {@code zipFunction}. The resulting iterator continues until all input iterators are exhausted, substituting the corresponding default value for an exhausted iterator.
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see #zip(Iterator, Iterator, Iterator, TriFunction)
     */
    public static <A, B, C, R> ObjIterator<R> zip(final Iterator<? extends A> a, final Iterator<? extends B> b, final Iterator<? extends C> c,
            final A valueForNoneA, final B valueForNoneB, final C valueForNoneC, final TriFunction<? super A, ? super B, ? super C, ? extends R> zipFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        if (a == null && b == null && c == null) {
            return ObjIterator.empty();
        }

        return TriIterator.<A, B, C> zip(a, b, c, valueForNoneA, valueForNoneB, valueForNoneC).map(zipFunction);
    }

    /**
     * Zips three Iterable objects into a single ObjIterator, using default values when one iterator is exhausted.
     * This method can be used to combine three Iterable objects into one, which will iterate over the elements of each Iterable in matching positions on the calling thread.
     * When one iterator is exhausted, the provided default values are used.
     * The resulting elements are determined by the provided TriFunction <i>zipFunction</i>.
     *
     * <p>Inputs are read from left to right. If a read fails, a retry reuses the values already read for that
     * triple. Any movement of the failing input cannot be undone. A failure in {@code zipFunction} or a
     * downstream action consumes the completed triple.
     * A recursive probe or read of this zip from an input's {@code hasNext()} or {@code next()} throws
     * {@link IllegalStateException}. Mappers and downstream actions may read subsequent values.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> names = Arrays.asList("Alice");
     * List<Integer> ages = Arrays.asList(30, 25);
     * List<String> cities = Arrays.asList("NYC");
     * ObjIterator<String> result = Iterators.zip(names, ages, cities, "Unknown", 0, "N/A",
     *     (name, age, city) -> name + "," + age + "," + city);
     * // result.next() => "Alice,30,NYC"
     * // result.next() => "Unknown,25,N/A"
     * }</pre>
     *
     * @param <A> the type of elements in the first Iterable.
     * @param <B> the type of elements in the second Iterable.
     * @param <C> the type of elements in the third Iterable.
     * @param <R> the type of elements in the resulting ObjIterator.
     * @param a the first Iterable to be zipped, or {@code null} which is treated as empty.
     * @param b the second Iterable to be zipped, or {@code null} which is treated as empty.
     * @param c the third Iterable to be zipped, or {@code null} which is treated as empty.
     * @param valueForNoneA the default value to be used when the first Iterable is exhausted.
     * @param valueForNoneB the default value to be used when the second Iterable is exhausted.
     * @param valueForNoneC the default value to be used when the third Iterable is exhausted.
     * @param zipFunction a TriFunction that takes an element from each Iterable and returns a new element for the resulting ObjIterator.
     * @return an ObjIterator that will iterate over the elements created by <i>zipFunction</i>. The resulting iterator continues until all inputs are exhausted, substituting the corresponding default value for an exhausted input.
     * @throws IllegalArgumentException if {@code zipFunction} is {@code null}.
     * @see #zip(Iterable, Iterable, Iterable, TriFunction)
     */
    public static <A, B, C, R> ObjIterator<R> zip(final Iterable<? extends A> a, final Iterable<? extends B> b, final Iterable<? extends C> c,
            final A valueForNoneA, final B valueForNoneB, final C valueForNoneC, final TriFunction<? super A, ? super B, ? super C, ? extends R> zipFunction)
            throws IllegalArgumentException {
        N.checkArgNotNull(zipFunction, cs.zipFunction);

        return zip(a == null ? null : a.iterator(), b == null ? null : b.iterator(), c == null ? null : c.iterator(), valueForNoneA, valueForNoneB,
                valueForNoneC, zipFunction);
    }

    /**
     * Unzips an Iterator into a BiIterator.
     * The transformation is determined by the provided BiConsumer <i>unzip</i>.
     *
     * <p><b>Note:</b> this method simply delegates to {@link BiIterator#unzip(Iterator, BiConsumer)}, which may be called directly instead.
     * Its three-way counterpart {@code unzip3} is deprecated in favor of {@link TriIterator#unzip(Iterator, BiConsumer)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("a:1", "b:2").iterator();
     * BiIterator<String, Integer> result = Iterators.unzip(iter, (s, pair) -> {
     *     String[] parts = s.split(":");
     *     pair.set(parts[0], Integer.parseInt(parts[1]));
     * });
     * // result.next() => (a, 1)
     * // result.next() => (b, 2)
     * }</pre>
     *
     * @param <T> the type of elements in the original Iterator.
     * @param <A> the type of the first element in the resulting BiIterator.
     * @param <B> the type of the second element in the resulting BiIterator.
     * @param iterator the original Iterator to be unzipped, or {@code null} to return an empty result.
     * @param unzip a callback that fills a reusable {@code Pair} whose components start as {@code null}
     *              on every call. The callback must not retain the holder.
     * @return a BiIterator that will iterate over the elements created by <i>unzip</i>, or an empty one if {@code iterator} is {@code null}.
     * @throws IllegalArgumentException if {@code unzip} is {@code null}.
     * @see BiIterator#unzip(Iterator, BiConsumer)
     * @see TriIterator#unzip(Iterator, BiConsumer)
     * @see N#unzip(Iterator, BiConsumer)
     */
    public static <T, A, B> BiIterator<A, B> unzip(final Iterator<? extends T> iterator, final BiConsumer<? super T, Pair<A, B>> unzip)
            throws IllegalArgumentException {
        N.checkArgNotNull(unzip, cs.unzip);

        return BiIterator.unzip(iterator, unzip);
    }

    /**
     * Unzips an Iterable into a BiIterator.
     * The transformation is determined by the provided BiConsumer <i>unzip</i>.
     *
     * <p><b>Note:</b> this method is equivalent to {@link BiIterator#unzip(Iterable, BiConsumer)}, which may be called directly instead.
     * Its three-way counterpart {@code unzip3} is deprecated in favor of {@link TriIterator#unzip(Iterable, BiConsumer)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("a:1", "b:2");
     * BiIterator<String, Integer> result = Iterators.unzip(list, (s, pair) -> {
     *     String[] parts = s.split(":");
     *     pair.set(parts[0], Integer.parseInt(parts[1]));
     * });
     * // result.next() => (a, 1)
     * // result.next() => (b, 2)
     * }</pre>
     *
     * @param <T> the type of elements in the original Iterable.
     * @param <A> the type of the first element in the resulting BiIterator.
     * @param <B> the type of the second element in the resulting BiIterator.
     * @param c the original Iterable to be unzipped, or {@code null} to return an empty result.
     * @param unzip a callback that fills a reusable {@code Pair} whose components start as {@code null}
     *              on every call. The callback must not retain the holder.
     * @return a BiIterator that will iterate over the elements created by <i>unzip</i>, or an empty one if {@code c} is {@code null}.
     * @throws IllegalArgumentException if {@code unzip} is {@code null}.
     * @see BiIterator#unzip(Iterable, BiConsumer)
     * @see TriIterator#unzip(Iterable, BiConsumer)
     * @see N#unzip(Iterable, BiConsumer)
     */
    public static <T, A, B> BiIterator<A, B> unzip(final Iterable<? extends T> c, final BiConsumer<? super T, Pair<A, B>> unzip)
            throws IllegalArgumentException {
        N.checkArgNotNull(unzip, cs.unzip);

        return BiIterator.unzip(c, unzip);
    }

    /**
     * Unzips an Iterator into a TriIterator.
     * The transformation is determined by the provided BiConsumer <i>unzip</i>.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("a:1:x", "b:2:y").iterator();
     * TriIterator<String, Integer, String> result = Iterators.unzip3(iter, (s, triple) -> {
     *     String[] parts = s.split(":");
     *     triple.set(parts[0], Integer.parseInt(parts[1]), parts[2]);
     * });
     * // Iterates through (a, 1, x), (b, 2, y)
     * }</pre>
     *
     * @param <T> the type of elements in the original Iterator.
     * @param <A> the type of the first element in the resulting TriIterator.
     * @param <B> the type of the second element in the resulting TriIterator.
     * @param <C> the type of the third element in the resulting TriIterator.
     * @param iterator the original Iterator to be unzipped, or {@code null} to return an empty result.
     * @param unzip a callback that fills a reusable {@code Triple} whose components start as {@code null}
     *              on every call. The callback must not retain the holder.
     * @return a TriIterator that will iterate over the elements created by <i>unzip</i>, or an empty one if {@code iterator} is {@code null}.
     * @throws IllegalArgumentException if {@code unzip} is {@code null}.
     * @deprecated replaced by {@link TriIterator#unzip(Iterator, BiConsumer)}
     * @see TriIterator#unzip(Iterator, BiConsumer)
     * @see TriIterator#unzipToLists(Supplier)
     * @see TriIterator#unzipToSets(Supplier)
     */
    @Deprecated
    public static <T, A, B, C> TriIterator<A, B, C> unzip3(final Iterator<? extends T> iterator, final BiConsumer<? super T, Triple<A, B, C>> unzip)
            throws IllegalArgumentException {
        N.checkArgNotNull(unzip, cs.unzip);

        return TriIterator.unzip(iterator, unzip);
    }

    /**
     * Unzips an Iterable into a TriIterator.
     * The transformation is determined by the provided BiConsumer <i>unzip</i>.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("a:1:x", "b:2:y");
     * TriIterator<String, Integer, String> result = Iterators.unzip3(list, (s, triple) -> {
     *     String[] parts = s.split(":");
     *     triple.set(parts[0], Integer.parseInt(parts[1]), parts[2]);
     * });
     * // result.next() => (a, 1, x)
     * // result.next() => (b, 2, y)
     * }</pre>
     *
     * @param <T> the type of elements in the original Iterable.
     * @param <A> the type of the first element in the resulting TriIterator.
     * @param <B> the type of the second element in the resulting {@code TriIterator}.
     * @param <C> the type of the third element in the resulting {@code TriIterator}.
     * @param c the original {@code Iterable} to be unzipped, or {@code null} to return an empty result.
     * @param unzip a callback that fills a reusable {@code Triple} whose components start as {@code null}
     *              on every call. The callback must not retain the holder.
     * @return a {@code TriIterator} that will iterate over the elements created by {@code unzip}, or an empty one if {@code c} is {@code null}.
     * @throws IllegalArgumentException if {@code unzip} is {@code null}.
     * @deprecated replaced by {@link TriIterator#unzip(Iterable, BiConsumer)}
     * @see TriIterator#unzip(Iterable, BiConsumer)
     * @see TriIterator#unzipToLists(Supplier)
     * @see TriIterator#unzipToSets(Supplier)
     */
    @Deprecated
    public static <T, A, B, C> TriIterator<A, B, C> unzip3(final Iterable<? extends T> c, final BiConsumer<? super T, Triple<A, B, C>> unzip)
            throws IllegalArgumentException {
        N.checkArgNotNull(unzip, cs.unzip);

        return TriIterator.unzip(c, unzip);
    }

    /**
     * Advances {@code iterator} by up to {@code numberToAdvance} elements, stopping at exhaustion.
     * Built-in iterators can advance over arrays or repeated values in batches. For other sources,
     * each step checks {@code hasNext()} and consumes one element with {@code next()}.
     *
     * <p><b>Note:</b> this is the eager form; {@link #skip(Iterator, long)} is the lazy equivalent that wraps
     * the iterator instead of consuming it immediately.</p>
     *
     * <p>Note: It's copied from Google Guava under Apache License 2.0 and may be modified.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<Integer> iter = Arrays.asList(1, 2, 3, 4, 5).iterator();
     * long advanced = Iterators.advance(iter, 3);
     * // advanced => 3
     * // iter.next() => 4 (iterator is now at position 3)
     *
     * Iterator<String> iter2 = Arrays.asList("A", "B").iterator();
     * long advanced2 = Iterators.advance(iter2, 10);
     * // advanced2 => 2 (only 2 elements were available)
     * // iter2.hasNext() => false
     * }</pre>
     *
     * @param iterator the iterator to be advanced, or {@code null} to return {@code 0}.
     * @param numberToAdvance the number of elements to advance the iterator.
     * @return the actual number of elements the iterator was advanced, or {@code 0} if {@code iterator} is {@code null}.
     * @throws IllegalArgumentException if {@code numberToAdvance} is negative.
     * @see #skip(Iterator, long)
     */
    public static long advance(final Iterator<?> iterator, final long numberToAdvance) throws IllegalArgumentException {
        N.checkArgNotNegative(numberToAdvance, cs.numberToAdvance);

        if (iterator == null) {
            return 0;
        }

        long advanced = 0;

        while (advanced < numberToAdvance) {
            final long step = advanceBatch(iterator, numberToAdvance - advanced);

            if (step == 0) {
                break;
            }

            advanced += step;
        }

        return advanced;
    }

    static long advanceBatch(final Iterator<?> iterator, final long limit) {
        if (iterator instanceof ImmutableIterator<?> batch) {
            if (iterator instanceof Concatenated<?> joined && !(iterator instanceof ConcatIterator<?>)
                    && joined.concatCursor() instanceof IteratorCursor<?> cursor) {
                return cursor.hasNext() ? cursor.advanceLeaf(cursor.currentSource(), limit, null) : 0;
            }
            return batch instanceof IteratorEx<?> ? advanceStreamBatch(batch, limit) : batch.advanceBatch(limit);
        }

        return advanceOne(iterator);
    }

    // Keep the stream helper off ordinary cursor paths, including during class initialization.
    private static long advanceStreamBatch(final ImmutableIterator<?> batch, final long limit) {
        final long advanced = ObjIteratorEx.tryAdvanceSeries((IteratorEx<?>) batch, limit);
        return advanced >= 0 ? advanced : batch.advanceBatch(limit);
    }

    private static long advanceOne(final Iterator<?> iterator) {
        if (!iterator.hasNext()) {
            return 0;
        }

        iterator.next();
        return 1;
    }

    /**
     * Skips the first {@code n} elements of the provided iterator and returns a new {@code ObjIterator} starting from the (n+1)th element.
     * If {@code n} is greater than the size of the iterator, an empty {@code ObjIterator} will be returned.
     *
     * <p>The skip is lazy and starts on the first traversal, including a bulk read. When the source
     * ends during the skip, that traversal returns an empty result without polling the source again.
     * A failed read leaves the unconsumed part of the skip pending for a retry.</p>
     *
     * <p><b>Note:</b> {@link #advance(Iterator, long)} is the eager equivalent; it consumes the iterator
     * immediately and returns the number of elements actually advanced.</p>
     *
     * <p>If the source calls back into this view while it is skipping elements, the recursive traversal
     * throws {@link IllegalStateException} to prevent skipping the same prefix twice.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<Integer> iter = Arrays.asList(1, 2, 3, 4, 5).iterator();
     * ObjIterator<Integer> result = Iterators.skip(iter, 2);
     * // Yields: 3, 4, 5 (skips first 2 elements)
     *
     * Iterator<String> iter2 = Arrays.asList("A", "B", "C").iterator();
     * ObjIterator<String> result2 = Iterators.skip(iter2, 10);
     * // result2.hasNext() => false (skipped all elements)
     * }</pre>
     *
     * @param <T> the type of elements in the original iterator.
     * @param iterator the original iterator to be skipped, or {@code null} to return an empty iterator.
     * @param n the number of elements to skip from the beginning of the iterator.
     * @return an {@code ObjIterator} that will iterate over the elements of the original iterator starting from the (n+1)th element, or an empty iterator if {@code iterator} is {@code null}.
     * @throws IllegalArgumentException if {@code n} is negative.
     * @see #advance(Iterator, long)
     */
    public static <T> ObjIterator<T> skip(final Iterator<? extends T> iterator, final long n) throws IllegalArgumentException {
        N.checkArgNotNegative(n, cs.n);

        if (iterator == null) {
            return ObjIterator.empty();
        } else if (n <= 0) {
            return ObjIterator.of(iterator);
        }

        return new SkippedIterator<>(iterator, n);
    }

    private static final class SkippedIterator<T> extends ObjIterator.CountView<T> implements ImmutableIterator.Skip {
        private Iterator<? extends T> iterator;
        private long offset;

        SkippedIterator(final Iterator<? extends T> iterator, final long offset) {
            // Keep any read-only IteratorView intact so Skip.afterOffset preserves the
            // view boundary and never leaks custom ObjIterator bulk overrides.
            this.iterator = iterator;
            this.offset = offset;
        }

        @Override
        public Iterator<? extends T> input() {
            return iterator;
        }

        @Override
        public long offset() {
            return offset;
        }

        @Override
        public void updateOffset(final long offset) {
            this.offset = offset;
            iterator = ImmutableIterator.Skip.afterOffset(iterator, offset);
        }

        @Override
        long advanceBatch(final long limit) {
            return skipRemaining() ? Iterators.advanceBatch(iterator, limit) : 0;
        }

        @Override
        public boolean hasNext() {
            return skipRemaining() && iterator.hasNext();
        }

        /**
         * {@inheritDoc}
         * @throws NoSuchElementException if no next element is available from the source iteration.
         */
        @Override
        public T next() throws NoSuchElementException {
            if (!hasNext()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return iterator.next();
        }

        @Override
        public void forEachRemaining(final Consumer<? super T> action) {
            N.requireNonNull(action, cs.action);

            if (skipRemaining()) {
                while (iterator.hasNext()) {
                    action.accept(iterator.next());
                }
            }
        }

        @Override
        public <E extends Exception> void foreachRemaining(final Throwables.Consumer<? super T, E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);

            if (skipRemaining()) {
                drainEach(iterator, action);
            }
        }

        @Override
        public Object[] toArray() {
            if (!skipRemaining()) {
                return N.EMPTY_OBJECT_ARRAY;
            }

            if (iterator instanceof ObjIterator<?> objIter) {
                return objIter.toArray();
            }

            return super.toArray();
        }

        @Override
        public <A> A[] toArray(final A[] a) throws NullPointerException, ArrayStoreException {
            N.requireNonNull(a, cs.a);

            if (!skipRemaining()) {
                return ObjIterator.empty().toArray(a);
            }

            if (iterator instanceof ObjIterator<?> objIter) {
                return objIter.toArray(a);
            }

            return super.toArray(a);
        }

        @SuppressWarnings("unchecked")
        @Override
        public List<T> toList() {
            if (!skipRemaining()) {
                return new ArrayList<>();
            }

            if (iterator instanceof ObjIterator<?> objIter) {
                return (List<T>) objIter.toList();
            }

            return N.toList(iterator);
        }

        @Override
        Iterator<?> countInput() {
            return skipRemaining() ? iterator : ObjIterator.empty();
        }

        @Override
        public <E extends Exception> void foreachIndexed(final Throwables.IntObjConsumer<? super T, E> action)
                throws IllegalArgumentException, IllegalStateException, E {
            N.checkArgNotNull(action, cs.action);

            if (skipRemaining()) {
                if (iterator instanceof ObjIterator<? extends T> objIter) {
                    objIter.foreachIndexed(action);
                } else {
                    super.foreachIndexed(action);
                }
            }
        }
    }

    /**
     * Returns an {@code ObjIterator} that is limited to the specified count of elements from the original iterator.
     *
     * <p>Each read reserves a position before calling the source. A bulk read may reserve an entire
     * batch. Unused positions become available again, including after a failed read. A delivered element
     * counts toward the limit even if a downstream action or mapper throws. Views derived from the
     * returned iterator share its remaining allowance.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<Integer> iter = Arrays.asList(1, 2, 3, 4, 5).iterator();
     * ObjIterator<Integer> result = Iterators.limit(iter, 3);
     * // Yields: 1, 2, 3 (limits to first 3 elements)
     *
     * Iterator<String> iter2 = Arrays.asList("A", "B").iterator();
     * ObjIterator<String> result2 = Iterators.limit(iter2, 10);
     * // Yields: "A", "B" (count exceeds available elements)
     * }</pre>
     *
     * @param <T> the type of elements in the original iterator.
     * @param iterator the original iterator to be limited, or {@code null} to return an empty iterator.
     * @param count the maximum number of elements to be iterated over from the original iterator.
     * @return an {@code ObjIterator} that will iterate over up to {@code count} elements of the original iterator, or an empty iterator if {@code iterator} is {@code null}.
     * @throws IllegalArgumentException if {@code count} is negative.
     */
    public static <T> ObjIterator<T> limit(final Iterator<? extends T> iterator, final long count) throws IllegalArgumentException {
        N.checkArgNotNegative(count, cs.count);

        if (iterator == null || count == 0) {
            return ObjIterator.empty();
        }

        // A cyclic source can outlive even a Long.MAX_VALUE limit.
        return new LimitedIterator<>(iterator, 0, count);
    }

    static final class LimitedIterator<T> extends ObjIterator.Batched<T> implements ImmutableIterator.Limit<Iterator<? extends T>> {
        private Iterator<? extends T> iter;
        private long offset;
        private long remaining;

        LimitedIterator(final Iterator<? extends T> iter, final long offset, final long remaining) {
            this.iter = iter;
            this.offset = offset == 0 ? ImmutableIterator.Skip.initialOffset(this.iter) : offset;
            this.remaining = remaining;
        }

        @Override
        public Iterator<? extends T> input() {
            return iter;
        }

        @Override
        public long offset() {
            return offset;
        }

        @Override
        public void updateOffset(final long offset) {
            this.offset = offset;
            iter = ImmutableIterator.Skip.afterOffset(iter, offset);
        }

        @Override
        public LimitedIterator<? extends T> parentLimit() {
            final Iterator<? extends T> source = iter instanceof ObjIterator.IteratorView<? extends T> view ? view.input() : iter;
            return source instanceof LimitedIterator<? extends T> parent ? parent : null;
        }

        @Override
        public long remaining() {
            return remaining;
        }

        @Override
        public void adjust(final long count, final int reservations) {
            offset -= reservations;
            remaining -= count;

            if (remaining == 0 && offset == READY) {
                iter = null;
            }
        }

        @Override
        long advanceBatch(final long limit) {
            return advanceLimited(limit);
        }

        @Override
        public long count() {
            return countLimited();
        }

        @Override
        public boolean hasNext() {
            return hasNextLimited();
        }

        @Override
        public T next() {
            return read(requireRead(false));
        }

        private T read(final Iterator<? extends T> source) {
            boolean delivered = false;
            try {
                final T result = source.next();
                delivered = true;
                return result;
            } finally {
                finishRead(delivered ? 1 : 0);
            }
        }

        @Override
        public void forEachRemaining(final Consumer<? super T> action) {
            N.requireNonNull(action, cs.action);

            Iterator<? extends T> source;

            while ((source = beginRead(true)) != null) {
                action.accept(read(source));
            }
        }

        @Override
        public <E extends Exception> void foreachRemaining(final Throwables.Consumer<? super T, E> action) throws E {
            N.checkArgNotNull(action, cs.action);

            Iterator<? extends T> source;

            while ((source = beginRead(true)) != null) {
                action.accept(read(source));
            }
        }

        @Override
        public List<T> toList() {
            // Check remaining == 0 and reserve up to 'remaining' slots while resolving any
            // deferred factory, consistent with countLimited().
            if (currentInput(remaining) == null) {
                return new ArrayList<>();
            }

            final long size = remainingForCopy();
            final ArrayList<T> list;
            if (size < 0) {
                list = new ArrayList<>();
            } else {
                // Check for an oversized result before charging this limit. Defer
                // the allocation until a possibly fail-fast first read succeeds.
                final int capacity = N.checkedResultSize(size);
                final Iterator<? extends T> first = beginRead(true);
                if (first == null) {
                    return new ArrayList<>();
                }

                final T value = read(first);
                list = new ArrayList<>(capacity);
                list.add(value);
            }
            Iterator<? extends T> source;

            while ((source = beginRead(true)) != null) {
                if (Iterators.repeatedPrefixSize(source) > 1) {
                    // The probe reserved one position. Return it before measuring
                    // the run through this view so every enclosing limit applies.
                    finishRead(0);
                    N.appendNextRun(this, list);
                } else {
                    list.add(read(source));
                }
            }

            return list;
        }
    }

    /**
     * Returns a new ObjIterator that starts from the specified offset and is limited to the specified count of elements from the original Iterator.
     * This method combines both {@link #skip(Iterator, long)} and {@link #limit(Iterator, long)} operations in a single call.
     * A zero {@code count} returns an empty iterator without inspecting or consuming the source,
     * regardless of {@code offset}.
     *
     * <p>The skip is lazy and starts on the first traversal, including a bulk read.</p>
     *
     * <p>If the source calls back into this view while it is skipping elements, the recursive traversal
     * throws {@link IllegalStateException} to prevent skipping the same prefix twice.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<Integer> iter = Arrays.asList(1, 2, 3, 4, 5).iterator();
     * ObjIterator<Integer> result = Iterators.skipAndLimit(iter, 1, 3);
     * // Yields: 2, 3, 4 (skips first element, then takes next 3)
     *
     * Iterator<String> iter2 = Arrays.asList("A", "B", "C", "D", "E", "F").iterator();
     * ObjIterator<String> result2 = Iterators.skipAndLimit(iter2, 2, 2);
     * // Yields: "C", "D"
     * }</pre>
     *
     * @param <T> the type of elements in the iterator.
     * @param iterator the iterator to be skipped and limited, or {@code null} to return an empty iterator.
     * @param offset the number of elements to skip from the beginning. Must be non-negative.
     * @param count the maximum number of elements to return after skipping. Must be non-negative.
     * @return an {@code ObjIterator} that will iterate over up to {@code count} elements starting from the (offset+1)th element, or an empty iterator if {@code iterator} is {@code null}.
     * @throws IllegalArgumentException if {@code offset} or {@code count} is negative.
     * @see #skip(Iterator, long)
     * @see #limit(Iterator, long)
     * @see #skipAndLimit(Iterable, long, long)
     */
    public static <T> ObjIterator<T> skipAndLimit(final Iterator<? extends T> iterator, final long offset, final long count) throws IllegalArgumentException {
        checkOffsetCount(offset, count);

        if (iterator == null || count == 0) {
            return ObjIterator.empty();
        }

        return new LimitedIterator<>(iterator, offset, count);
    }

    /**
     * Returns an {@code ObjIterator} that starts from the specified offset and is limited to the specified count of elements from the original {@code Iterable}.
     * For a non-null {@code iterable}, its iterator is obtained when this method is called;
     * a zero {@code count} does not traverse that iterator.
     *
     * <p>If the source calls back into this view while it is skipping elements, the recursive traversal
     * throws {@link IllegalStateException} to prevent skipping the same prefix twice.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> list = Arrays.asList(1, 2, 3, 4, 5, 6);
     * ObjIterator<Integer> result = Iterators.skipAndLimit(list, 2, 3);
     * // Yields: 3, 4, 5 (skips 2, takes next 3)
     *
     * List<String> words = Arrays.asList("A", "B", "C", "D");
     * ObjIterator<String> result2 = Iterators.skipAndLimit(words, 1, 2);
     * // Yields: "B", "C"
     * }</pre>
     *
     * @param <T> the type of elements in the original {@code Iterable}.
     * @param iterable the original {@code Iterable} to be skipped and limited, or {@code null} to return an empty iterator.
     * @param offset the number of elements to skip from the beginning of the {@code Iterable}.
     * @param count the maximum number of elements to be iterated over from the {@code Iterable} after skipping.
     * @return an {@code ObjIterator} that will iterate over up to {@code count} elements of the original {@code Iterable} starting from the (offset+1)th element.
     * @throws IllegalArgumentException if {@code offset} or {@code count} is negative.
     */
    public static <T> ObjIterator<T> skipAndLimit(final Iterable<? extends T> iterable, final long offset, final long count) throws IllegalArgumentException {
        checkOffsetCount(offset, count);

        if (iterable == null) {
            return ObjIterator.empty();
        }

        final Iterator<? extends T> source = bulkSource(iterable);
        return skipAndLimit(source, offset, count);
    }

    /**
     * Returns a new {@code ObjIterator} with {@code null} elements removed from the specified Iterable.
     * All {@code null} elements will be filtered out, returning only {@code non-null} elements.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("A", null, "B", null, "C");
     * ObjIterator<String> iter = Iterators.skipNulls(list);
     * // Yields: "A", "B", "C"
     *
     * List<Integer> numbers = Arrays.asList(1, null, 2, 3, null);
     * ObjIterator<Integer> iter2 = Iterators.skipNulls(numbers);
     * // Yields: 1, 2, 3
     * }</pre>
     *
     * @param <T> the type of elements in the iterable.
     * @param c the iterable whose {@code null} elements should be skipped, or {@code null} to return an empty iterator.
     * @return an {@code ObjIterator} that iterates over only the {@code non-null} elements, or an empty iterator if {@code c} is {@code null}.
     */
    public static <T> ObjIterator<T> skipNulls(final Iterable<? extends T> c) {
        if (c == null) {
            return ObjIterator.empty();
        }

        if (N.occurrenceSource(c) instanceof List<? extends T> list && N.isCopiesList(list)) {
            return list.isEmpty() || list.getFirst() == null ? ObjIterator.empty() : ObjIterator.of(list);
        }

        return skipNulls(c.iterator());
    }

    /**
     * Returns a new {@code ObjIterator} with {@code null} elements removed from the specified Iterator.
     * This view can poll its source again after an empty check. Use {@link ObjIterator#skipNulls()}
     * on an object iterator when exhaustion should be permanent.
     * Counting and advancing can process repeated source values in batches. Counting more than
     * {@link Long#MAX_VALUE} non-null values throws {@link ArithmeticException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("A", null, "B", null, "C").iterator();
     * ObjIterator<String> result = Iterators.skipNulls(iter);
     * // Yields: "A", "B", "C"
     *
     * Iterator<Integer> iter2 = Arrays.asList(1, null, 2, 3, null).iterator();
     * ObjIterator<Integer> result2 = Iterators.skipNulls(iter2);
     * // Yields: 1, 2, 3
     * }</pre>
     *
     * @param <T> the type of elements in the iterator.
     * @param iterator the iterator whose {@code null} elements should be skipped, or {@code null} to return an empty iterator.
     * @return an {@code ObjIterator} that iterates over only the {@code non-null} elements, or an empty iterator if {@code iterator} is {@code null}.
     */
    public static <T> ObjIterator<T> skipNulls(final Iterator<? extends T> iterator) {
        return iterator == null ? ObjIterator.empty() : new NonNullIterator<>(iterator, false);
    }

    // ObjIterator views latch exhaustion and release their inputs. The stand-alone Iterators
    // views can be polled again, so they must keep both the input and any keys already seen.
    private abstract static sealed class SelectingIterator<T> extends ObjIterator<T> implements ImmutableIterator.FilterStage {
        private final byte depth;
        private final boolean latch;
        private Iterator<? extends T> source;
        private T next;
        private boolean ready;
        private boolean selecting;

        SelectingIterator(final Iterator<? extends T> source, final boolean latch) {
            depth = FilterStage.depthAfter(source);
            this.source = source;
            this.latch = latch;
        }

        void release() {
            // skipNulls has no callback or set to release.
        }

        @Override
        public final boolean hasNext() {
            if (ready || source == null) {
                return ready;
            }
            if (depth > MAX_DIRECT_DEPTH) {
                return seekFiltered(this);
            }

            beginSelection();
            return select(false);
        }

        // Predicates and key extractors always run once per value. Plain array cursors
        // have a fixed size but provide no guarantee about adjacent values.
        private boolean inspectRuns(final Iterator<?> input) {
            if (this instanceof FilteredIterator<?> || this instanceof DistinctIterator<?> distinct && distinct.keyExtractor != null) {
                return false;
            }

            return input instanceof ImmutableIterator<?> cursor && (input instanceof Forwarding || cursor.fixedBatchSize() < 0 || cursor.hasRepeatedValue());
        }

        private boolean accepts(final T value, final long prefix) {
            if (this instanceof FilteredIterator<T> filter) {
                return filter.predicate.test(value);
            }
            if (this instanceof DistinctIterator<T> distinct ? distinct.addKey(value) : value != null) {
                return true;
            }

            // Only skip rejected nulls or duplicate built-in keys. A user predicate,
            // key extractor or hashCode can inspect or move a shared source cursor.
            if (prefix > 1 && N.isBuiltinScalar(value)) {
                Iterators.advance(source, prefix - 1);
            }

            return false;
        }

        @Override
        public final boolean select(final boolean single) {
            return select(single, 0) != 0;
        }

        // A positive limit is used only by skipNulls when counting or advancing. An
        // ordinary hasNext must buffer just one value, leaving a shared input in place.
        private long select(final boolean single, final long discardLimit) {
            try {
                final boolean runs = inspectRuns(source);
                while (single || source.hasNext()) {
                    final long prefix = runs ? Iterators.repeatedPrefixSize(source) : -1;
                    final T value = source.next();

                    if (accepts(value, prefix)) {
                        if (discardLimit > 0) {
                            return prefix > 1 && discardLimit > 1 ? 1 + Iterators.advance(source, Math.min(prefix, discardLimit) - 1) : 1;
                        }

                        next = value;
                        ready = true;
                        return 1;
                    }

                    if (single) {
                        return 0;
                    }
                }

                cancelSelection(true);
                return 0;
            } finally {
                selecting = false;
            }
        }

        // A shared source can move between hasNext and a bulk read. Only a source whose
        // entire remaining sequence repeats the same reference can extend this buffered value.
        final long bufferedRun() {
            if (!ready || !(source instanceof ImmutableIterator<?> input)) {
                return -1;
            }

            final long size = input.repeatedBatchSize();
            return size < 0 ? -1 : Math.min(size, Long.MAX_VALUE - 1) + 1;
        }

        final long advanceNonNulls(final long limit) {
            if (source == null || limit <= 0) {
                return 0;
            }
            if (ready) {
                final long prefix = limit > 1 ? bufferedRun() : -1;
                next();
                return prefix > 1 ? 1 + Iterators.advance(source, Math.min(prefix, limit) - 1) : 1;
            }

            beginSelection();
            return select(false, limit);
        }

        @Override
        public final byte depth() {
            return depth;
        }

        @Override
        public final Iterator<?> beginSelection() {
            if (ready) {
                return this;
            }

            checkSelection(selecting);
            selecting = true;
            return source;
        }

        @Override
        public final void cancelSelection(final boolean exhausted) {
            // A custom or rewindable source may revive and still needs its seen keys.
            if (exhausted && (latch || ConcatCursor.finished(source))) {
                source = null;
                release();
            }

            selecting = false;
        }

        @Override
        public final T next() throws NoSuchElementException {
            if (!ready && !hasNext()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            final T value = next;
            next = null;
            ready = false;
            return value;
        }

        @Override
        public final void forEachRemaining(final Consumer<? super T> action) {
            N.requireNonNull(action, cs.action);
            checkSelection(selecting);

            final Iterator<? extends T> input = source;
            final boolean runs = inspectRuns(input);
            selecting = true;
            try {
                // A downstream callback can buffer the next value or even exhaust this view.
                while (ready || source != null && input.hasNext()) {
                    final T value;
                    if (ready) {
                        value = next();
                    } else {
                        final long prefix = runs ? Iterators.repeatedPrefixSize(input) : -1;
                        value = input.next();
                        if (!accepts(value, prefix)) {
                            continue;
                        }
                    }

                    selecting = false;
                    action.accept(value);
                    selecting = true;
                }

                cancelSelection(true);
            } finally {
                selecting = false;
            }
        }
    }

    static final class FilteredIterator<T> extends SelectingIterator<T> {
        private Predicate<? super T> predicate;

        FilteredIterator(final Iterator<? extends T> source, final Predicate<? super T> predicate, final boolean latch) {
            super(source, latch);
            this.predicate = predicate;
        }

        @Override
        void release() {
            predicate = null;
        }
    }

    static final class NonNullIterator<T> extends SelectingIterator<T> implements BatchInput {
        NonNullIterator(final Iterator<? extends T> source, final boolean latch) {
            super(source, latch);
        }

        @Override
        long repeatedPrefixSize() {
            return bufferedRun();
        }

        @Override
        long skipBuffered(final long limit) {
            return skipBufferedNonNulls(limit);
        }

        @Override
        long skipBufferedNonNulls(final long limit) {
            return discardBuffered(this, limit);
        }

        // Each limit applies only to positions below it. A value already
        // buffered above a limit has consumed its quota on an earlier call.
        static long discardBuffered(final Iterator<?> input, long limit) {
            Iterator<?> cursor = input;
            Iterator<?> checkpoint = cursor;
            int depth = 0;
            long skipped = 0;
            while (skipped < limit) {
                if (cursor instanceof NonNullIterator<?>) {
                    final SelectingIterator<?> stage = (SelectingIterator<?>) cursor;
                    if (stage.selecting) {
                        break;
                    }
                    if (stage.ready) {
                        skipped++;
                    }
                    cursor = stage.source;
                } else if (cursor instanceof Forwarding view) {
                    if (view instanceof Skip skip && skip.offset() != Skip.READY) {
                        break;
                    }
                    if (view instanceof Limit<?> bound) {
                        limit = skipped + Math.min(limit - skipped, bound.remaining());
                    }
                    cursor = view.input(); // Never resolve a deferred source or a pending skip.
                } else {
                    if (cursor instanceof ImmutableIterator<?> source) {
                        skipped += source.skipBufferedNonNulls(limit - skipped);
                    }
                    break;
                }

                // A deferred factory can hand back one of its own views.
                if (cursor == checkpoint) {
                    return 0;
                }
                if (Integer.bitCount(++depth) == 1) {
                    checkpoint = cursor;
                }
            }

            // No callbacks run during either walk. Commit only the positions
            // the live cursor supplied, reading each link before it can detach.
            cursor = input;
            long remaining = skipped;
            while (remaining > 0) {
                if (cursor instanceof NonNullIterator<?>) {
                    final SelectingIterator<?> stage = (SelectingIterator<?>) cursor;
                    if (stage.ready) {
                        stage.next = null;
                        stage.ready = false;
                        remaining--;
                    }
                    cursor = stage.source;
                } else if (cursor instanceof Forwarding view) {
                    cursor = view.input();
                    if (view instanceof Limit<?> bound) {
                        bound.adjust(remaining, 0);
                    }
                } else {
                    break;
                }
            }
            return skipped;
        }

        @Override
        long advanceBatch(final long limit) {
            final long step = advanceNonNulls(limit);
            return step <= 0 || step == limit ? step : step + skipBufferedNonNulls(limit - step);
        }

        @Override
        public long count() {
            long total = 0;
            long step;
            while ((step = advanceBatch(Long.MAX_VALUE)) > 0) {
                total = Math.addExact(total, step);
            }
            return total;
        }
    }

    static final class DistinctIterator<T> extends SelectingIterator<T> {
        private Function<? super T, ?> keyExtractor;
        private Set<Object> seen;

        DistinctIterator(final Iterator<? extends T> source, final Function<? super T, ?> keyExtractor, final boolean latch) {
            super(source, latch);
            this.keyExtractor = keyExtractor;
        }

        private boolean addKey(final T value) {
            if (seen == null) {
                seen = new HashSet<>();
            }

            return seen.add(keyExtractor == null ? value : keyExtractor.apply(value));
        }

        @Override
        void release() {
            keyExtractor = null;
            seen = null;
        }
    }

    /**
     * Returns a new ObjIterator with distinct elements from the original Iterable.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("A", "B", "A", "C", "B", "D");
     * ObjIterator<String> distinct = Iterators.distinct(list);
     * // Yields: "A", "B", "C", "D"
     *
     * List<Integer> numbers = Arrays.asList(1, 2, 2, 3, 1, 4);
     * ObjIterator<Integer> distinct2 = Iterators.distinct(numbers);
     * // Yields: 1, 2, 3, 4
     * }</pre>
     *
     * <p><b>Memory:</b> a list from {@link Collections#nCopies(int, Object)} needs only its first element and ordinary
     * {@link HashSet} and {@link LinkedHashSet} instances already contain distinct elements.
     * After exhausting these sets, the returned iterator no longer retains their backing maps.
     * A {@link Multiset} contributes one candidate per positive count. Those candidates still
     * use ordinary equality even when the backing map uses identity or a comparator.
     * For other sources the iterator remembers each distinct element in a hash set for its lifetime.
     * Do not run this to completion over an unbounded source.</p>
     *
     * @param <T> the type of elements in the original Iterable.
     * @param c the original Iterable to be processed for distinct elements, or {@code null} to return an empty iterator.
     * @return a new ObjIterator that will iterate over the distinct elements of the original Iterable, or an empty iterator if {@code c} is {@code null}.
     */
    public static <T> ObjIterator<T> distinct(final Iterable<? extends T> c) {
        if (c == null) {
            return ObjIterator.empty();
        }

        final Iterable<? extends T> source = N.occurrenceSource(c);
        if (source instanceof List<? extends T> list && N.isCopiesList(list)) {
            return list.isEmpty() ? ObjIterator.empty() : ObjIterator.just(list.getFirst());
        } else if (source instanceof Multiset<? extends T> counts) {
            // Identity and comparator maps may contain different keys equal under Object.equals.
            return distinct(counts.distinctIterator());
        }

        // HashSet and LinkedHashSet already enforce Objects.equals/hashCode uniqueness, so skip building a duplicate HashSet.
        if (c instanceof Set<? extends T> set && (set.getClass() == HashSet.class || set.getClass() == LinkedHashSet.class)) {
            return new DistinctSetIterator<>(set);
        }

        return distinct(c.iterator());
    }

    // Exact JDK hash sets have an unshared key iterator and report the exact number of entries.
    private static final class DistinctSetIterator<T> extends ObjIterator<T> {
        private Iterator<? extends T> source;
        // A delegated traversal may fail or recursively consume elements. Then the JDK iterator
        // alone tracks the position, and remaining is negative for subsequent reads.
        private int remaining;

        DistinctSetIterator(final Set<? extends T> set) {
            remaining = set.size();
            source = remaining == 0 ? null : set.iterator();
        }

        @Override
        public boolean hasNext() {
            return source != null && source.hasNext();
        }

        @Override
        public T next() {
            if (!hasNext()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }
            final T value = source.next();
            if (remaining > 0) {
                remaining--;
            }
            if (remaining == 0 || (remaining < 0 && !source.hasNext())) {
                source = null;
            }
            return value;
        }

        @Override
        public long count() {
            if (source == null) {
                return 0;
            }
            if (remaining < 0) {
                return super.count();
            }
            // next() still checks for a structural change since iterator creation. Later reads
            // on this private JDK iterator cannot run callbacks or expose another position.
            source.next();
            final int count = remaining;
            remaining = 0;
            source = null;
            return count;
        }

        @Override
        public void forEachRemaining(final Consumer<? super T> action) {
            N.requireNonNull(action, cs.action);
            if (source != null) {
                remaining = -1;
                try {
                    source.forEachRemaining(action);
                } finally {
                    releaseIfExhausted();
                }
            }
        }

        @Override
        public <E extends Exception> void foreachRemaining(final Throwables.Consumer<? super T, E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);
            final Iterator<? extends T> iterator = source;
            if (iterator != null) {
                remaining = -1;
                try {
                    while (iterator.hasNext()) {
                        action.accept(iterator.next());
                    }
                } finally {
                    releaseIfExhausted();
                }
            }
        }

        private void releaseIfExhausted() {
            if (source != null && !source.hasNext()) {
                source = null;
            }
        }

        @Override
        public List<T> toList() {
            if (!hasNext()) {
                return new ArrayList<>();
            }
            final T first = source.next(); // Check for a structural change before allocating the result.
            final int size = remaining;
            remaining = -1;
            final List<T> result = size > 0 ? new ArrayList<>(size) : new ArrayList<>();
            result.add(first);
            source.forEachRemaining(result::add);
            source = null;
            return result;
        }
    }

    /**
     * Returns a new ObjIterator with distinct elements from the original Iterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("A", "B", "A", "C", "B", "D").iterator();
     * ObjIterator<String> distinct = Iterators.distinct(iter);
     * // Yields: "A", "B", "C", "D"
     *
     * Iterator<Integer> iter2 = Arrays.asList(1, 2, 2, 3, 1, 4).iterator();
     * ObjIterator<Integer> distinct2 = Iterators.distinct(iter2);
     * // Yields: 1, 2, 3, 4
     * }</pre>
     *
     * <p><b>Memory:</b> an internal {@link java.util.HashSet} retains distinct elements until the source is
     * known to be permanently exhausted. Memory grows with the number of distinct elements. Do not run this
     * to completion over an unbounded source.</p>
     *
     * @param <T> the type of elements in the original Iterator.
     * @param iterator the original Iterator to be processed for distinct elements, or {@code null} to return an empty iterator.
     * @return a new ObjIterator that will iterate over the distinct elements of the original Iterator, or an empty iterator if {@code iterator} is {@code null}.
     */
    public static <T> ObjIterator<T> distinct(final Iterator<? extends T> iterator) {
        return iterator == null ? ObjIterator.empty() : new DistinctIterator<>(iterator, null, false);
    }

    /**
     * Returns an {@code ObjIterator} with distinct elements from the original {@code Iterable} based on a key derived from each element.
     * The key for each element is determined by the provided {@code Function}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> words = Arrays.asList("apple", "apricot", "banana", "avocado");
     * ObjIterator<String> distinct = Iterators.distinctBy(words, s -> s.charAt(0));
     * // Yields: "apple", "banana" (distinct by first character)
     *
     * List<Person> people = Arrays.asList(
     *     new Person("Alice", 30),
     *     new Person("Bob", 25),
     *     new Person("Charlie", 30)
     * );
     * ObjIterator<Person> distinctByAge = Iterators.distinctBy(people, Person::getAge);
     * // Yields: Person("Alice", 30), Person("Bob", 25)
     * }</pre>
     *
     * <p><b>Memory:</b> an internal {@link java.util.HashSet} retains distinct keys until the source is known
     * to be permanently exhausted. Memory grows with the number of distinct keys. Do not run this to completion
     * over an unbounded source.</p>
     *
     * @param <T> the type of elements in the original {@code Iterable}.
     * @param c the original {@code Iterable} to be processed for distinct elements, or {@code null} to return an empty iterator.
     * @param keyExtractor a {@code Function} that takes an element from the {@code Iterable} and returns a key. Elements with the same key are considered duplicates.
     * @return an {@code ObjIterator} that will iterate over the distinct elements of the original {@code Iterable} based on the keys derived from {@code keyExtractor}.
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     */
    public static <T> ObjIterator<T> distinctBy(final Iterable<? extends T> c, final Function<? super T, ?> keyExtractor) throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);

        if (c == null) {
            return ObjIterator.empty();
        }

        return distinctBy(c.iterator(), keyExtractor);
    }

    /**
     * Returns an {@code ObjIterator} with distinct elements from the original iterator based on a key derived from each element.
     * The key for each element is determined by the provided {@code Function}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> words = Arrays.asList("apple", "apricot", "banana", "avocado").iterator();
     * ObjIterator<String> distinct = Iterators.distinctBy(words, s -> s.charAt(0));
     * // Yields: "apple", "banana" (distinct by first character)
     *
     * Iterator<String> names = Arrays.asList("Alice", "Bobby", "Bob", "Eve").iterator();
     * ObjIterator<String> distinctByLength = Iterators.distinctBy(names, String::length);
     * // Yields: "Alice", "Bob" (distinct by length)
     * }</pre>
     *
     * <p><b>Memory:</b> an internal {@link java.util.HashSet} retains distinct keys until the source is known
     * to be permanently exhausted. Memory grows with the number of distinct keys. Do not run this to completion
     * over an unbounded source.</p>
     *
     * @param <T> the type of elements in the original iterator.
     * @param iterator the original iterator to be processed for distinct elements, or {@code null} to return an empty iterator.
     * @param keyExtractor a {@code Function} that takes an element from the iterator and returns a key. Elements with the same key are considered duplicates.
     * @return an {@code ObjIterator} that will iterate over the distinct elements of the original iterator based on the keys derived from {@code keyExtractor}.
     * @throws IllegalArgumentException if {@code keyExtractor} is {@code null}.
     */
    public static <T> ObjIterator<T> distinctBy(final Iterator<? extends T> iterator, final Function<? super T, ?> keyExtractor)
            throws IllegalArgumentException {
        N.checkArgNotNull(keyExtractor, cs.keyExtractor);
        return iterator == null ? ObjIterator.empty() : new DistinctIterator<>(iterator, keyExtractor, false);
    }

    /**
     * Returns an {@code ObjIterator} that only includes elements from the original {@code Iterable} that satisfy the provided {@code Predicate}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> numbers = Arrays.asList(1, 2, 3, 4, 5, 6);
     * ObjIterator<Integer> evens = Iterators.filter(numbers, n -> n % 2 == 0);
     * // Yields: 2, 4, 6
     *
     * List<String> words = Arrays.asList("apple", "banana", "apricot", "cherry");
     * ObjIterator<String> aWords = Iterators.filter(words, s -> s.startsWith("a"));
     * // Yields: "apple", "apricot"
     * }</pre>
     *
     * @param <T> the type of elements in the original {@code Iterable}.
     * @param c the original {@code Iterable} to be filtered, or {@code null} to return an empty iterator.
     * @param predicate a {@code Predicate} that tests each element from the {@code Iterable}. Only elements that return {@code true} are included in the resulting {@code ObjIterator}.
     * @return an {@code ObjIterator} that will iterate over the elements of the original {@code Iterable} that satisfy the provided {@code Predicate}.
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @see N#filter(Iterable, Predicate)
     * @see Maps#filter(Map, java.util.function.BiPredicate)
     */
    public static <T> ObjIterator<T> filter(final Iterable<? extends T> c, final Predicate<? super T> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        if (c == null) {
            return ObjIterator.empty();
        }

        return filter(c.iterator(), predicate);
    }

    /**
     * Returns the elements of the original iterator that match the predicate.
     *
     * <p>The returned iterator may poll the source again after a temporary lack of elements.
     * Each filter keeps its own buffered result. Consecutive filters use bounded call stack
     * space. Reading this same filter recursively while it is selecting a value throws
     * {@link IllegalStateException} before advancing the source again.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<Integer> iter = Arrays.asList(1, 2, 3, 4, 5, 6).iterator();
     * ObjIterator<Integer> evens = Iterators.filter(iter, n -> n % 2 == 0);
     * // Yields: 2, 4, 6
     *
     * Iterator<String> words = Arrays.asList("hello", "world", "hi", "java").iterator();
     * ObjIterator<String> longWords = Iterators.filter(words, s -> s.length() > 3);
     * // Yields: "hello", "world", "java"
     * }</pre>
     *
     * @param <T> the type of elements in the original iterator.
     * @param iterator the original iterator to be filtered, or {@code null} to return an empty iterator.
     * @param predicate a {@code Predicate} that tests each element from the iterator. Only elements that return {@code true} are included in the resulting {@code ObjIterator}.
     * @return an {@code ObjIterator} that will iterate over the elements of the original iterator that satisfy the provided {@code Predicate}.
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @see N#filter(Iterator, Predicate)
     * @see Maps#filter(Map, java.util.function.BiPredicate)
     */
    public static <T> ObjIterator<T> filter(final Iterator<? extends T> iterator, final Predicate<? super T> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);
        return iterator == null ? ObjIterator.empty() : new FilteredIterator<>(iterator, predicate, false);
    }

    /**
     * Returns an {@code ObjIterator} that includes elements from the original {@code Iterable} as long as they satisfy the provided {@code Predicate}.
     * The iteration stops permanently on source exhaustion or when an element fails the predicate.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> numbers = Arrays.asList(1, 2, 3, 4, 5, 2, 1);
     * ObjIterator<Integer> result = Iterators.takeWhile(numbers, n -> n < 4);
     * // Yields: 1, 2, 3 (stops at 4)
     *
     * List<String> words = Arrays.asList("a", "ab", "abc", "b", "c");
     * ObjIterator<String> shortWords = Iterators.takeWhile(words, s -> s.startsWith("a"));
     * // Yields: "a", "ab", "abc" (stops at "b")
     * }</pre>
     *
     * <p><b>The stopping element is consumed and discarded:</b> the element that first fails {@code predicate} has
     * already been pulled from the source in order to test it, and it is not emitted, so it is lost to anyone who
     * keeps using the source afterwards. Use {@link #takeWhileInclusive(Iterable, Predicate)} to emit it instead.</p>
     *
     * @param <T> the type of elements in the original {@code Iterable}.
     * @param c the original {@code Iterable} to be processed, or {@code null} to return an empty iterator.
     * @param predicate a {@code Predicate} that tests each element from the {@code Iterable}. The iteration continues as long as the {@code Predicate} returns {@code true}.
     * @return an {@code ObjIterator} that will iterate over the elements of the original {@code Iterable} as long as they satisfy the provided {@code Predicate}.
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @see #takeWhileInclusive(Iterable, Predicate)
     */
    public static <T> ObjIterator<T> takeWhile(final Iterable<? extends T> c, final Predicate<? super T> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        if (c == null) {
            return ObjIterator.empty();
        }

        return takeWhile(c.iterator(), predicate);
    }

    /**
     * Returns an {@code ObjIterator} that includes elements from the original iterator as long as they satisfy the provided {@code Predicate}.
     * The iteration stops permanently on source exhaustion or when an element fails the predicate.
     *
     * <p><b>The stopping element is consumed and discarded:</b> the element that first fails {@code predicate} has
     * already been pulled from {@code iterator} in order to test it, and it is not emitted - so continuing to read
     * {@code iterator} afterwards resumes <i>after</i> that element. Use
     * {@link #takeWhileInclusive(Iterator, Predicate)} to emit it instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<Integer> iter = Arrays.asList(1, 2, 3, 4, 5, 2, 1).iterator();
     * ObjIterator<Integer> result = Iterators.takeWhile(iter, n -> n < 4);
     * // Yields: 1, 2, 3 (stops at 4)
     *
     * Iterator<String> words = Arrays.asList("short", "text", "verylongword", "a").iterator();
     * ObjIterator<String> shortWords = Iterators.takeWhile(words, s -> s.length() < 10);
     * // Yields: "short", "text" (stops at "verylongword")
     *
     * Iterator<Integer> src = Arrays.asList(1, 2, 3, 4, 5).iterator();
     * ObjIterator<Integer> taken = Iterators.takeWhile(src, n -> n < 3);
     * // taken yields 1, 2 - and 3 has been consumed from src, which now continues at 4
     * }</pre>
     *
     * @param <T> the type of elements in the original iterator.
     * @param iterator the original iterator to be processed, or {@code null} to return an empty iterator.
     * @param predicate a {@code Predicate} that tests each element from the iterator. The iteration continues as long as the {@code Predicate} returns {@code true}.
     * @return an {@code ObjIterator} that will iterate over the elements of the original iterator as long as they satisfy the provided {@code Predicate}.
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @see #takeWhileInclusive(Iterator, Predicate)
     */
    public static <T> ObjIterator<T> takeWhile(final Iterator<? extends T> iterator, final Predicate<? super T> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        return iterator == null ? ObjIterator.empty() : new TakeWhileIterator<>(iterator, predicate, false);
    }

    /**
     * Returns an {@code ObjIterator} that includes elements from the original {@code Iterable} as long as they satisfy the provided {@code Predicate}.
     * The iteration stops permanently on source exhaustion or after emitting the first element that fails the predicate.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> numbers = Arrays.asList(1, 2, 3, 4, 5, 2, 1);
     * ObjIterator<Integer> result = Iterators.takeWhileInclusive(numbers, n -> n < 4);
     * // Yields: 1, 2, 3, 4 (includes 4, then stops)
     *
     * List<String> words = Arrays.asList("a", "ab", "abc", "b", "c");
     * ObjIterator<String> result2 = Iterators.takeWhileInclusive(words, s -> s.startsWith("a"));
     * // Yields: "a", "ab", "abc", "b" (includes "b", then stops)
     * }</pre>
     *
     * @param <T> the type of elements in the original {@code Iterable}.
     * @param c the original {@code Iterable} to be processed, or {@code null} to return an empty iterator.
     * @param predicate a {@code Predicate} that tests each element from the {@code Iterable}. The iteration continues as long as the {@code Predicate} returns {@code true}, including the first element that returns {@code false}.
     * @return an {@code ObjIterator} that will iterate over the elements of the original {@code Iterable} as long as they satisfy the provided {@code Predicate}, including the first element that does not satisfy the {@code Predicate}.
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    public static <T> ObjIterator<T> takeWhileInclusive(final Iterable<? extends T> c, final Predicate<? super T> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        if (c == null) {
            return ObjIterator.empty();
        }

        return takeWhileInclusive(c.iterator(), predicate);
    }

    /**
     * Returns an {@code ObjIterator} that includes elements from the original iterator as long as they satisfy the provided {@code Predicate}.
     * The iteration stops permanently on source exhaustion or after emitting the first element that fails the predicate.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<Integer> iter = Arrays.asList(1, 2, 3, 4, 5, 2, 1).iterator();
     * ObjIterator<Integer> result = Iterators.takeWhileInclusive(iter, n -> n < 4);
     * // Yields: 1, 2, 3, 4 (includes 4, then stops)
     *
     * Iterator<String> words = Arrays.asList("cat", "car", "dog", "cap").iterator();
     * ObjIterator<String> result2 = Iterators.takeWhileInclusive(words, s -> s.startsWith("ca"));
     * // Yields: "cat", "car", "dog" (includes "dog", then stops)
     * }</pre>
     *
     * @param <T> the type of elements in the original iterator.
     * @param iterator the original iterator to be processed, or {@code null} to return an empty iterator.
     * @param predicate a {@code Predicate} that tests each element from the iterator. The iteration continues as long as the {@code Predicate} returns {@code true}, including the first element that returns {@code false}.
     * @return an {@code ObjIterator} that will iterate over the elements of the original iterator as long as they satisfy the provided {@code Predicate}, including the first element that does not satisfy the {@code Predicate}.
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     */
    public static <T> ObjIterator<T> takeWhileInclusive(final Iterator<? extends T> iterator, final Predicate<? super T> predicate)
            throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        return iterator == null ? ObjIterator.empty() : new TakeWhileIterator<>(iterator, predicate, true);
    }

    private static final class TakeWhileIterator<T> extends ObjIterator<T> {
        private final boolean inclusive;
        private Iterator<? extends T> iter;
        private Predicate<? super T> predicate;
        private T next;
        private byte state;

        TakeWhileIterator(final Iterator<? extends T> iter, final Predicate<? super T> predicate, final boolean inclusive) {
            this.iter = iter;
            this.predicate = predicate;
            this.inclusive = inclusive;
        }

        @Override
        public boolean hasNext() {
            if (state == BUFFERED) {
                return true;
            }

            if (iter == null) {
                return false;
            }

            checkSelection(state == SELECTING);
            state = SELECTING;
            try {
                if (iter.hasNext()) {
                    final T value = iter.next();
                    final boolean accepted = predicate.test(value);
                    if (!accepted) {
                        finish();
                    }
                    if (accepted || inclusive) {
                        next = value;
                        state = BUFFERED;
                        return true;
                    }
                } else {
                    finish();
                }

                state = UNBUFFERED;
                return false;
            } catch (final Throwable failure) {
                // A failed predicate consumes its candidate without buffering it.
                state = UNBUFFERED;
                throw failure;
            }
        }

        @Override
        public T next() throws NoSuchElementException {
            if (state != BUFFERED && !hasNext()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            final T value = next;
            next = null;
            state = UNBUFFERED;
            return value;
        }

        @Override
        public void forEachRemaining(final Consumer<? super T> action) {
            N.requireNonNull(action, cs.action);

            while (hasNext()) {
                action.accept(next());
            }
        }

        private void finish() {
            // A final inclusive value may still be buffered, but no future read needs the source.
            iter = null;
            predicate = null;
        }
    }

    /**
     * Returns an {@code ObjIterator} that skips elements from the original {@code Iterable} as long as they satisfy the provided {@code Predicate}.
     * The iteration begins when an element that does not satisfy the {@code Predicate} is encountered.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> numbers = Arrays.asList(1, 2, 3, 4, 5, 2, 1);
     * ObjIterator<Integer> result = Iterators.dropWhile(numbers, n -> n < 4);
     * // Yields: 4, 5, 2, 1 (drops 1, 2, 3, starts from 4)
     *
     * List<String> words = Arrays.asList("a", "ab", "abc", "b", "c");
     * ObjIterator<String> result2 = Iterators.dropWhile(words, s -> s.length() < 3);
     * // Yields: "abc", "b", "c" (drops "a", "ab", starts from "abc")
     * }</pre>
     *
     * <p>This is equivalent to {@code skipUntil(c, predicate.negate())}.</p>
     *
     * @param <T> the type of elements in the original {@code Iterable}.
     * @param c the original {@code Iterable} to be processed, or {@code null} to return an empty iterator.
     * @param predicate a {@code Predicate} that tests each element from the {@code Iterable}. The iteration skips elements as long as the {@code Predicate} returns {@code true}.
     * @return an {@code ObjIterator} that will iterate over the elements of the original {@code Iterable} starting from the first element that does not satisfy the provided {@code Predicate}.
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @see #skipUntil(Iterable, Predicate)
     */
    public static <T> ObjIterator<T> dropWhile(final Iterable<? extends T> c, final Predicate<? super T> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        if (c == null) {
            return ObjIterator.empty();
        }

        return dropWhile(bulkSource(c), predicate);
    }

    /**
     * Returns an {@code ObjIterator} that skips elements from the original iterator as long as they satisfy the provided {@code Predicate}.
     * The iteration begins when an element that does not satisfy the {@code Predicate} is encountered.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<Integer> iter = Arrays.asList(1, 2, 3, 4, 5, 2, 1).iterator();
     * ObjIterator<Integer> result = Iterators.dropWhile(iter, n -> n < 4);
     * // Yields: 4, 5, 2, 1 (drops 1, 2, 3, starts from 4)
     *
     * Iterator<String> words = Arrays.asList("short", "tiny", "verylongword", "a").iterator();
     * ObjIterator<String> result2 = Iterators.dropWhile(words, s -> s.length() < 10);
     * // Yields: "verylongword", "a" (drops "short", "tiny", starts from "verylongword")
     * }</pre>
     *
     * <p>Once the source iterator reports no more elements, the returned iterator stays exhausted: it does not query
     * the source again, so a source that later produces more elements is not resumed.</p>
     *
     * <p>This is equivalent to {@code skipUntil(iter, predicate.negate())}.</p>
     *
     * @param <T> the type of elements in the original iterator.
     * @param iterator the original iterator to be processed, or {@code null} to return an empty iterator.
     * @param predicate a {@code Predicate} that tests each element from the iterator. The iteration skips elements as long as the {@code Predicate} returns {@code true}.
     * @return an {@code ObjIterator} that will iterate over the elements of the original iterator starting from the first element that does not satisfy the provided {@code Predicate}.
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @see #skipUntil(Iterator, Predicate)
     */
    public static <T> ObjIterator<T> dropWhile(final Iterator<? extends T> iterator, final Predicate<? super T> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        return iterator == null ? ObjIterator.empty() : new SkipPrefixIterator<>(iterator, predicate, true);
    }

    /**
     * Skips elements in the provided {@code Iterable} until the provided {@code Predicate} returns {@code true}.
     * This method can be used to ignore elements in an {@code Iterable} until a certain condition is met.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> numbers = Arrays.asList(1, 2, 3, 4, 5, 2, 1);
     * ObjIterator<Integer> result = Iterators.skipUntil(numbers, n -> n >= 4);
     * // Yields: 4, 5, 2, 1 (skips until finding n >= 4)
     *
     * List<String> words = Arrays.asList("a", "ab", "abc", "abcd", "b");
     * ObjIterator<String> result2 = Iterators.skipUntil(words, s -> s.length() >= 4);
     * // Yields: "abcd", "b" (skips until finding length >= 4)
     * }</pre>
     *
     * <p>This is equivalent to {@code dropWhile(c, predicate.negate())}.</p>
     *
     * @param <T> the type of elements in the original {@code Iterable}.
     * @param c the original {@code Iterable} to be processed, or {@code null} to return an empty iterator.
     * @param predicate a {@code Predicate} that tests elements from the original {@code Iterable}.
     * @return an {@code ObjIterator} that will iterate over the remaining elements starting with the first element for which the {@code Predicate} returns {@code true} (that element is included).
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @see #dropWhile(Iterable, Predicate)
     */
    public static <T> ObjIterator<T> skipUntil(final Iterable<? extends T> c, final Predicate<? super T> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        if (c == null) {
            return ObjIterator.empty();
        }

        return skipUntil(bulkSource(c), predicate);
    }

    /**
     * Skips elements in the provided iterator until the provided {@code Predicate} returns {@code true}.
     * This method can be used to ignore elements in an iterator until a certain condition is met.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<Integer> iter = Arrays.asList(1, 2, 3, 4, 5, 2, 1).iterator();
     * ObjIterator<Integer> result = Iterators.skipUntil(iter, n -> n >= 4);
     * // Yields: 4, 5, 2, 1 (skips until finding n >= 4)
     *
     * Iterator<String> words = Arrays.asList("cat", "dog", "elephant", "ant").iterator();
     * ObjIterator<String> result2 = Iterators.skipUntil(words, s -> s.length() > 5);
     * // Yields: "elephant", "ant" (skips until finding length > 5)
     * }</pre>
     *
     * <p>Once the source iterator reports no more elements, the returned iterator stays exhausted: it does not query
     * the source again, so a source that later produces more elements is not resumed.</p>
     *
     * <p>This is equivalent to {@code dropWhile(iter, predicate.negate())}.</p>
     *
     * @param <T> the type of elements in the original iterator.
     * @param iterator the original iterator to be processed, or {@code null} to return an empty iterator.
     * @param predicate a {@code Predicate} that tests elements from the original iterator.
     * @return an {@code ObjIterator} that will iterate over the remaining elements starting with the first element for which the {@code Predicate} returns {@code true} (that element is included).
     * @throws IllegalArgumentException if {@code predicate} is {@code null}.
     * @see #dropWhile(Iterator, Predicate)
     */
    public static <T> ObjIterator<T> skipUntil(final Iterator<? extends T> iterator, final Predicate<? super T> predicate) throws IllegalArgumentException {
        N.checkArgNotNull(predicate, cs.predicate);

        return iterator == null ? ObjIterator.empty() : new SkipPrefixIterator<>(iterator, predicate, false);
    }

    private static final class SkipPrefixIterator<T> extends ObjIterator<T> implements ConditionalBatchInput {
        private final boolean skipMatches;
        private Iterator<? extends T> iter;
        private Predicate<? super T> predicate;
        private T next;
        private boolean ready;
        private boolean selecting;
        private int suffixVersion;

        SkipPrefixIterator(final Iterator<? extends T> iter, final Predicate<? super T> predicate, final boolean skipMatches) {
            this.iter = iter;
            this.predicate = predicate;
            this.skipMatches = skipMatches;
        }

        @Override
        public boolean hasNext() {
            if (ready) {
                return true;
            }

            if (iter == null) {
                return false;
            }

            // Clearing the predicate marks the end of the prefix. Once past it, hasNext()
            // only probes the source and never consumes an element.
            if (predicate == null) {
                while (iter != null) {
                    // The source can return availability captured before a callback
                    // consumed a value through this view. Recheck the new position.
                    final int before = suffixVersion;
                    final boolean available = iter.hasNext();
                    if (before == suffixVersion) {
                        if (available) {
                            return iter != null;
                        }
                        break;
                    }
                }
            } else {
                checkSelection(selecting);
                selecting = true;
                try {
                    while (iter.hasNext()) {
                        final T value = iter.next();
                        if (predicate.test(value) != skipMatches) {
                            next = value;
                            ready = true;
                            predicate = null;
                            return true;
                        }
                    }
                } finally {
                    selecting = false;
                }
            }

            iter = null;
            predicate = null;
            return false;
        }

        @Override
        public T next() throws NoSuchElementException {
            if (!ready && !hasNext()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            if (!ready) {
                return readSuffix();
            }

            final T value = next;
            next = null;
            ready = false;
            return value;
        }

        private T readSuffix() {
            final T value = iter.next();
            suffixVersion++;
            return value;
        }

        private long suffixSize() {
            if (predicate != null || !(iter instanceof ImmutableIterator<?> input)) {
                return -1;
            }

            // Resolved skips and limits can also advance a fixed repetition in one step.
            final long fixed = input.fixedBatchSize();
            return fixed >= 0 || !(input instanceof Forwarding) ? fixed : input.repeatedBatchSize();
        }

        @Override
        public boolean canAdvanceDirectly() {
            return suffixSize() >= 0;
        }

        @Override
        long repeatedPrefixSize() {
            // An alias can move the source after selection. Include the buffered head
            // only when every position of the source has the same reference.
            if (predicate != null || !(iter instanceof ImmutableIterator<?> input)) {
                return -1;
            }
            final long copies = input.repeatedBatchSize();
            return ready && copies >= 0 ? Math.min(copies, Long.MAX_VALUE - 1) + 1 : copies;
        }

        @Override
        long advanceBatch(final long limit) {
            // The predicate can consume the source through an alias or reenter a limit.
            if (limit <= 0 || !canAdvanceDirectly()) {
                return super.advanceBatch(limit);
            }

            final int buffered = ready ? 1 : 0;
            if (ready) {
                next();
                if (limit == 1) {
                    return 1;
                }
            }
            final long advanced = ((ImmutableIterator<?>) iter).advanceBatch(limit - buffered);
            if (advanced == 0) {
                iter = null;
            }
            return buffered + advanced;
        }

        @Override
        public long count() {
            if (predicate != null && !hasNext()) {
                return 0;
            }
            // A plain JDK list iterator cannot call back into the view. Drain the same
            // cursor directly to keep its position and fail-fast checks.
            if (!canAdvanceDirectly() && !InternalUtil.isPlainListIterator(iter)) {
                return super.count();
            }

            final int buffered = ready ? 1 : 0;
            if (ready) {
                next();
            }
            final long count = iter instanceof ImmutableIterator<?> input ? input.advanceBatch(Long.MAX_VALUE) : Iterators.count(iter);
            iter = null;
            return count + buffered;
        }

        @Override
        public void forEachRemaining(final Consumer<? super T> action) {
            N.requireNonNull(action, cs.action);
            foreachRemaining(action::accept);
        }

        @Override
        public <E extends Exception> void foreachRemaining(final Throwables.Consumer<? super T, E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);

            if (predicate != null && !hasNext()) {
                return;
            }

            if (ready) {
                action.accept(next());
            }

            while (hasNext()) {
                action.accept(readSuffix());
            }
        }

        @Override
        public List<T> toList() {
            if (predicate != null && !hasNext()) {
                return new ArrayList<>();
            }
            final long available = suffixSize();
            if (available >= 0) {
                final int suffix = N.checkedResultSize(available);
                final ArrayList<T> result = new ArrayList<>(N.checkedResultSize((long) suffix + (ready ? 1 : 0)));
                if (ready) {
                    result.add(next());
                }
                N.appendRemaining(iter, result);
                iter = null;
                return result;
            }

            final List<T> result = new ArrayList<>();
            foreachRemaining(result::add);
            return result;
        }
    }

    /**
     * Transforms the elements of the given {@code Iterable} using the provided {@code Function} and returns an {@code ObjIterator} with the transformed elements.
     *
     * <p>Successive mappings share one source cursor and apply their functions in order. If a function throws,
     * the input element has already been read and the later functions are skipped for that element.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("a", "b", "c");
     * ObjIterator<String> uppercase = Iterators.map(list, String::toUpperCase);
     * // Yields: "A", "B", "C"
     *
     * List<Integer> numbers = Arrays.asList(1, 2, 3, 4);
     * ObjIterator<Integer> doubled = Iterators.map(numbers, n -> n * 2);
     * // Yields: 2, 4, 6, 8
     * }</pre>
     *
     * @param <T> the type of elements in the original {@code Iterable}.
     * @param <U> the type of elements in the resulting {@code ObjIterator}.
     * @param c the original {@code Iterable} to be transformed, or {@code null} to return an empty iterator.
     * @param mapper a {@code Function} that takes an element from the {@code Iterable} and returns a transformed element for the resulting {@code ObjIterator}.
     * @return an {@code ObjIterator} that will iterate over the transformed elements of the original {@code Iterable}.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    public static <T, U> ObjIterator<U> map(final Iterable<? extends T> c, final Function<? super T, ? extends U> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        if (c == null) {
            return ObjIterator.empty();
        }

        return map(c.iterator(), mapper);
    }

    /**
     * Transforms the elements of the given iterator using the provided {@code Function} and returns an {@code ObjIterator} with the transformed elements.
     *
     * <p>Successive mappings share one source cursor and apply their functions in order. If a function throws,
     * the input element has already been read and the later functions are skipped for that element.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("a", "b").iterator();
     * ObjIterator<String> result = Iterators.map(iter, String::toUpperCase);
     * // result.next() => "A"
     * // result.next() => "B"
     * }</pre>
     *
     * @param <T> the type of elements in the original iterator.
     * @param <U> the type of elements in the resulting {@code ObjIterator}.
     * @param iterator the original iterator to be transformed, or {@code null} to return an empty iterator.
     * @param mapper a {@code Function} that takes an element from the iterator and returns a transformed element for the resulting {@code ObjIterator}.
     * @return an {@code ObjIterator} that will iterate over the transformed elements of the original iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    public static <T, U> ObjIterator<U> map(final Iterator<? extends T> iterator, final Function<? super T, ? extends U> mapper)
            throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        if (iterator == null) {
            return ObjIterator.empty();
        }

        return new MappedIterator<>(iterator, mapper);
    }

    private static final class MappedIterator<T, U> extends ObjIterator<U> {
        private final Iterator<? extends T> previous;
        private final Iterator<?> prefix;
        private final Function<? super T, ? extends U> mapper;

        MappedIterator(final Iterator<? extends T> previous, final Function<? super T, ? extends U> mapper) {
            this.previous = previous;
            this.mapper = mapper;

            // Each mapper starts a new block unless the two most recent blocks
            // have equal size. In that case combine them with this mapper into a
            // block of 3, 7, 15, ... stages. 'previous' always links to the immediate
            // input and 'prefix' skips the entire block. Earlier views stay usable.
            if (previous instanceof MappedIterator<?, ?> right && right.prefix instanceof MappedIterator<?, ?> left && sameHeight(left, right)) {
                prefix = left.prefix;
            } else {
                prefix = previous;
            }
        }

        private static boolean sameHeight(MappedIterator<?, ?> a, MappedIterator<?, ?> b) {
            // A leaf is its own block. Every non-leaf has two equal-height children.
            while (a.previous != a.prefix && b.previous != b.prefix) {
                a = (MappedIterator<?, ?>) a.previous;
                b = (MappedIterator<?, ?>) b.previous;
            }
            return a.previous == a.prefix && b.previous == b.prefix;
        }

        private Iterator<?> source() {
            Iterator<?> input = prefix;
            while (input instanceof MappedIterator<?, ?> earlier) {
                input = earlier.prefix;
            }
            return input;
        }

        @SuppressWarnings("unchecked")
        private U apply(final Object value) {
            // Each mapper receives the output type of its immediate predecessor.
            return mapper.apply((T) value);
        }

        private U applyBlock(final Object value) {
            if (previous != prefix) {
                final MappedIterator<?, ?> right = (MappedIterator<?, ?>) previous;
                final MappedIterator<?, ?> left = (MappedIterator<?, ?>) right.prefix;
                return apply(right.applyBlock(left.applyBlock(value)));
            }
            return apply(value);
        }

        // Both the number of blocks and the height of each block are logarithmic.
        private U transform(final Object value) {
            return applyBlock(prefix instanceof MappedIterator<?, ?> earlier ? earlier.transform(value) : value);
        }

        private static void requireNext(final Iterator<?> input) {
            if (!input.hasNext()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }
        }

        private U read(final Iterator<?> input) {
            if (previous == input) {
                return apply(input.next());
            }

            // The caller has already made the first probe. Preserve each further
            // stage's observable hasNext() before next(), but avoid retracing all
            // the intervening wrappers for every probe.
            final MappedIterator<?, ?> parent = (MappedIterator<?, ?>) previous;
            requireNext(input);
            if (parent.previous == input) {
                return apply(parent.apply(input.next()));
            }

            for (Iterator<?> iter = parent.previous; iter instanceof MappedIterator<?, ?> layer; iter = layer.previous) {
                requireNext(input);
            }
            return transform(input.next());
        }

        @Override
        public boolean hasNext() {
            return source().hasNext();
        }

        @Override
        public U next() throws NoSuchElementException {
            final Iterator<?> input = source();
            requireNext(input);
            return read(input);
        }

        @Override
        public void forEachRemaining(final Consumer<? super U> action) {
            N.requireNonNull(action, cs.action);
            final Iterator<?> input = source();
            while (input.hasNext()) {
                action.accept(read(input));
            }
        }

        @Override
        public <E extends Exception> void foreachRemaining(final Throwables.Consumer<? super U, E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);
            final Iterator<?> input = source();
            while (input.hasNext()) {
                action.accept(read(input));
            }
        }

        @Override
        public List<U> toList() {
            final Iterator<?> input = source();
            if (!input.hasNext()) {
                return new ArrayList<>();
            }

            // The mapper may fail or consume more input through an alias. Size only after
            // the first successful read, and bound the reservation even for a fixed run.
            final U first = read(input);
            final long rest = input instanceof ImmutableIterator<?> cursor ? cursor.fixedBatchSize() : -1;
            final List<U> list = rest < 0 ? new ArrayList<>() : new ArrayList<>(1 + (int) Math.min(rest, 65_535));
            list.add(first);
            while (input.hasNext()) {
                list.add(read(input));
            }
            return list;
        }

        @Override
        public long count() {
            final Iterator<?> input = source();
            long total = 0;
            while (input.hasNext()) {
                read(input);
                total++;
            }
            return total;
        }
    }

    /**
     * Transforms the elements of the given {@code Iterable} into {@code Iterable}s using the provided {@code Function} and flattens the result into an {@code ObjIterator}.
     *
     * <p>A recursive read of the result while selecting, probing or counting a mapped group throws
     * {@link IllegalStateException}. An input already passed to the mapper is consumed if mapping fails.
     * A mapped iterable returning a {@code null} iterator contributes no elements.</p>
     *
     * <p>Direct chains of {@code flatMap} and {@code flatmap} iterators are traversed iteratively,
     * including mapped groups whose iterator is itself a flat map. The underlying cursors remain live.</p>
     *
     * <p><b>Naming Convention:</b></p>
     * <p>This library uses specific naming for {@code flatMap} variants in {@code Iterators} and {@code N}:</p>
     * <ul>
     *   <li>{@link #flatMap(Iterable, Function) flatMap} (uppercase 'M') - transforms elements into an {@link java.lang.Iterable Iterable}.</li>
     *   <li>{@link #flatmap(Iterable, Function) flatmap} (lowercase 'm') - transforms elements into an array.</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("a,b", "c,d");
     * ObjIterator<String> result = Iterators.flatMap(list, s -> Arrays.asList(s.split(",")));
     * // Yields: "a", "b", "c", "d"
     *
     * List<List<Integer>> nested = Arrays.asList(Arrays.asList(1, 2), Arrays.asList(3, 4));
     * ObjIterator<Integer> flat = Iterators.flatMap(nested, x -> x);
     * // Yields: 1, 2, 3, 4
     * }</pre>
     *
     * @param <T> the type of elements in the original {@code Iterable}.
     * @param <U> the type of elements in the resulting {@code ObjIterator}.
     * @param c the original {@code Iterable} to be transformed, or {@code null} to return an empty iterator.
     * @param mapper a {@code Function} that takes an element from the {@code Iterable} and returns an {@code Iterable} of
     *               transformed elements; a {@code null} or empty result contributes nothing and is skipped.
     * @return an {@code ObjIterator} that will iterate over the transformed elements of the original {@code Iterable}.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    public static <T, U> ObjIterator<U> flatMap(final Iterable<? extends T> c, final Function<? super T, ? extends Iterable<? extends U>> mapper)
            throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        if (c == null) {
            return ObjIterator.empty();
        }

        return flatMap(c.iterator(), mapper);
    }

    /**
     * Transforms the elements of the given iterator into {@code Iterable}s using the provided {@code Function} and flattens the result into an {@code ObjIterator}.
     *
     * <p>A recursive read of the result while selecting, probing or counting a mapped group throws
     * {@link IllegalStateException}. An input already passed to the mapper is consumed if mapping fails.
     * A mapped iterable returning a {@code null} iterator contributes no elements.</p>
     *
     * <p>Direct chains of {@code flatMap} and {@code flatmap} iterators are traversed iteratively,
     * including mapped groups whose iterator is itself a flat map. The underlying cursors remain live.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("a,b", "c").iterator();
     * ObjIterator<String> result = Iterators.flatMap(iter, s -> Arrays.asList(s.split(",")));
     * // result.next() => "a"
     * // result.next() => "b"
     * // result.next() => "c"
     * }</pre>
     *
     * @param <T> the type of elements in the original iterator.
     * @param <U> the type of elements in the resulting {@code ObjIterator}.
     * @param iterator the original iterator to be transformed, or {@code null} to return an empty iterator.
     * @param mapper a {@code Function} that takes an element from the iterator and returns an {@code Iterable} of
     *               transformed elements; a {@code null} or empty result contributes nothing and is skipped.
     * @return an {@code ObjIterator} that will iterate over the transformed elements of the original iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    public static <T, U> ObjIterator<U> flatMap(final Iterator<? extends T> iterator, final Function<? super T, ? extends Iterable<? extends U>> mapper)
            throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        if (iterator == null) {
            return ObjIterator.empty();
        }

        return new FlatMappedIterator<>(iterator, mapper);
    }

    // A group is either a nonempty array or an iterator. A flatMap can itself
    // be the input of another stage, or a group returned by its mapper. Use
    // these stages as the probe stack in both cases, including mixed chains.
    private abstract static class FlatMapStage<T, U, G> extends ObjIterator<U> {
        final Iterator<? extends T> iterator;
        G cur;

        // Null while idle, this for a top-level read, or the requesting stage
        // during a nested probe. Detach on return, including on failure.
        FlatMapStage<?, ?, ?> caller;

        FlatMapStage(final Iterator<? extends T> iterator) {
            this.iterator = iterator;
        }

        abstract void openNext();

        final void beginSelection(final FlatMapStage<?, ?, ?> parent) {
            checkSelection(caller != null);
            caller = parent;
        }

        final FlatMapStage<?, ?, ?> resumeCaller() {
            final FlatMapStage<?, ?, ?> parent = caller;
            caller = null;
            return parent;
        }

        @Override
        public boolean hasNext() {
            beginSelection(this);
            try {
                // Once a plain group is active, subsequent probes need only
                // that iterator. Keep that common path outside the chain walk.
                if (cur instanceof Iterator<?> group && !(group instanceof FlatMapStage<?, ?, ?>)) {
                    if (group.hasNext()) {
                        return true;
                    }
                    cur = null;
                }

                return findGroup();
            } finally {
                caller = null;
            }
        }

        private boolean findGroup() {
            FlatMapStage<?, ?, ?> layer = this;
            try {
                seek: while (true) {
                    final boolean found;
                    while (true) {
                        if (layer.cur instanceof FlatMapStage<?, ?, ?> nested) {
                            nested.beginSelection(layer);
                            layer = nested;
                        } else if (layer.cur != null && (!(layer.cur instanceof Iterator<?> group) || group.hasNext())) {
                            found = true;
                            break;
                        } else {
                            // Clear an exhausted group before mapping again. Keep a
                            // newly opened group even if its first probe throws.
                            layer.cur = null;
                            if (layer.iterator instanceof FlatMapStage<?, ?, ?> input) {
                                input.beginSelection(layer);
                                layer = input;
                            } else if (layer.iterator.hasNext()) {
                                layer.openNext();
                            } else {
                                found = false;
                                break;
                            }
                        }
                    }

                    while (layer != this) {
                        layer = layer.resumeCaller();
                        // An active inner group already supplies the requested value.
                        // An outer input still needs mapping before we can return.
                        if (layer.cur != null) {
                            if (!found) {
                                layer.cur = null;
                                continue seek;
                            }
                        } else if (found) {
                            layer.openNext();
                            continue seek;
                        }
                    }
                    return found;
                }
            } finally {
                while (layer != this) {
                    layer = layer.resumeCaller();
                }
            }
        }
    }

    private static final class FlatMappedIterator<T, U> extends FlatMapStage<T, U, Iterator<? extends U>> implements ConditionalBatchInput {
        private final Function<? super T, ? extends Iterable<? extends U>> mapper;

        FlatMappedIterator(final Iterator<? extends T> iterator, final Function<? super T, ? extends Iterable<? extends U>> mapper) {
            super(iterator);
            this.mapper = mapper;
        }

        private Iterator<? extends U> open(final Iterable<? extends U> mapped) {
            final Iterator<? extends U> input = mapped == null ? null : bulkSource(mapped);
            checkSelection(input instanceof FlatMapStage<?, ?, ?> flat && flat.caller != null);
            return input;
        }

        @Override
        void openNext() {
            cur = open(mapper.apply(iterator.next()));
        }

        /**
         * {@inheritDoc}
         * @throws NoSuchElementException if no next element is available from the source iteration.
         */
        @Override
        public U next() throws NoSuchElementException {
            if (!hasNext()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            if (cur instanceof FlatMappedIterator<?, ?> nested) {
                // Inner groups have the same output type as their enclosing view.
                @SuppressWarnings("unchecked")
                final U value = (U) nestedSource(nested).next();
                return value;
            }
            return cur.next();
        }

        @Override
        long repeatedPrefixSize() {
            // Never open a group or probe the next mapper while sizing a run.
            return caller == null && cur instanceof ImmutableIterator<?> run ? run.repeatedBatchSize() : -1;
        }

        @Override
        public boolean canAdvanceDirectly() {
            return repeatedPrefixSize() > 0;
        }

        @Override
        long advanceBatch(final long limit) {
            return limit > 0 && canAdvanceDirectly() ? ((ImmutableIterator<?>) cur).advanceBatch(limit) : super.advanceBatch(limit);
        }

        private static Iterator<?> nestedSource(FlatMappedIterator<?, ?> first) {
            while (true) {
                // The preceding hasNext succeeded. Each successive next still owes
                // its own probe of that leaf. Mark this path once, then unlock one
                // view per probe so callbacks through aliases see the same state.
                FlatMappedIterator<?, ?> last = first;
                last.caller = last;
                while (last.cur instanceof FlatMappedIterator<?, ?> nested) {
                    last = nested;
                    last.caller = last;
                }

                try {
                    while (last.cur.hasNext()) {
                        if (first == last) {
                            return last.cur;
                        }
                        first.caller = null;
                        first = (FlatMappedIterator<?, ?>) first.cur;
                    }
                    last.cur = null;
                } finally {
                    for (FlatMappedIterator<?, ?> layer = first; layer != last; layer = (FlatMappedIterator<?, ?>) layer.cur) {
                        layer.caller = null;
                    }
                    last.caller = null;
                }

                // A source can become exhausted between probes. Resume at the
                // pending view, without re-probing its exhausted group.
                if (!first.hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }
                if (!(first.cur instanceof FlatMappedIterator<?, ?> nested)) {
                    return first.cur;
                }
                first = nested;
            }
        }

        @Override
        public void forEachRemaining(final Consumer<? super U> action) {
            N.requireNonNull(action, cs.action);
            drain(action, null);
        }

        private void drain(final Consumer<? super U> action, final ArrayList<U> result) {
            beginSelection(this);
            try {
                MappedListCursor<U> progress = null;
                while (cur != null || iterator.hasNext()) {
                    if (cur != null) {
                        // The first probe can resolve a deferred or bounded group. Check for
                        // a complete repetition just once, before draining the private result.
                        if (cur.hasNext()) {
                            if (result != null && cur instanceof ImmutableIterator<?> input && input.repeatedBatchSize() > 0) {
                                N.appendRemaining(cur, result);
                            } else {
                                do {
                                    caller = null;
                                    action.accept(cur.next());
                                    caller = this;
                                } while (cur != null && cur.hasNext());
                            }
                        }

                        cur = null;
                        continue;
                    }

                    final Iterable<? extends U> mapped = mapper.apply(iterator.next());
                    if (result != null && mapped instanceof List<? extends U> list && (InternalUtil.isIndexReadable(list) || N.isCopiesList(list))) {
                        // Only the private result and a callback-free group can omit the progress cursor.
                        final int size = list.size();
                        if (size > N.MAX_ARRAY_SIZE - result.size()) {
                            cur = open(mapped);
                            N.checkedResultSize((long) result.size() + size);
                        }
                        result.ensureCapacity(result.size() + size);
                        if (size > 1 && N.isCopiesList(list)) {
                            N.appendReservedCopies(result, list.getFirst(), size);
                        } else if (!N.tryAppendLargeRange(result, list, 0, size)) {
                            for (int i = 0; i < size; i++) {
                                result.add(list.get(i));
                            }
                        }
                    } else if (mapped != null && mapped.getClass() == ArrayList.class) {
                        final ArrayList<? extends U> list = (ArrayList<? extends U>) mapped;
                        if (progress == null) {
                            progress = new MappedListCursor<>(action);
                        }

                        progress.start(list);
                        cur = progress;
                        caller = null;
                        try {
                            list.forEach(progress);
                        } catch (final Throwable failure) {
                            // Keep any following group a callback has already opened. Otherwise
                            // save only the unread tail, without retaining the failed action.
                            if (cur == progress) {
                                cur = list.listIterator(Math.min(progress.index, list.size()));
                            }
                            throw failure;
                        }

                        caller = this;
                        if (cur == progress) {
                            cur = null;
                        }
                        progress.list = null;
                    } else if (mapped != null) {
                        cur = open(mapped);
                    }
                }
            } finally {
                caller = null;
            }
        }

        @Override
        public <E extends Exception> void foreachRemaining(final Throwables.Consumer<? super U, E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);

            while (hasNext()) {
                action.accept(cur.next());
            }
        }

        @Override
        public List<U> toList() {
            final ArrayList<U> list = new ArrayList<>();
            drain(list::add, list);
            return list;
        }

        @Override
        public long count() {
            // Reuse the probe links and a stack of subtotals only for nested
            // groups. Add each group as a unit so overflow consumes the same input.
            beginSelection(this);
            FlatMappedIterator<?, ?> layer = this;
            LongList totals = null;
            long total = 0;

            try {
                while (true) {
                    if (layer.cur instanceof FlatMappedIterator<?, ?> nested) {
                        if (totals == null) {
                            totals = new LongList(4);
                        }
                        totals.add(total);
                        nested.beginSelection(layer);
                        layer = nested;
                        total = 0;
                    } else if (layer.cur != null) {
                        final long count = Iterators.count(layer.cur);
                        layer.cur = null;
                        total = Math.addExact(total, count);
                    } else if (layer.iterator.hasNext()) {
                        total = Math.addExact(total, layer.openForCount());
                    } else if (layer == this) {
                        return total;
                    } else {
                        layer = (FlatMappedIterator<?, ?>) layer.resumeCaller();
                        layer.cur = null;
                        total = Math.addExact(totals.removeLast(), total);
                    }
                }
            } finally {
                while (layer != this) {
                    layer = (FlatMappedIterator<?, ?>) layer.resumeCaller();
                }
                caller = null;
            }
        }

        private long openForCount() {
            final Iterable<? extends U> mapped = mapper.apply(iterator.next());
            // A freshly mapped JDK collection has no partially read cursor or observable iteration hooks.
            final int size = knownInputSize(N.occurrenceSource(mapped));
            if (size >= 0) {
                return size;
            }
            cur = open(mapped);
            return 0;
        }
    }

    /**
     * Transforms the elements of the given {@code Iterable} into arrays using the provided {@code Function} and flattens the result into an {@code ObjIterator}.
     *
     * <p>A recursive read of the result while selecting the next array throws {@link IllegalStateException}.
     * An input already passed to the mapper is consumed if mapping fails.</p>
     *
     * <p>Direct chains of {@code flatmap} and {@code flatMap} iterators are traversed iteratively.
     * The mapped arrays are read directly, so changes to unread elements remain visible.</p>
     *
     * <p><b>Naming Convention:</b></p>
     * <p>This library uses specific naming for {@code flatMap} variants in {@code Iterators} and {@code N}:</p>
     * <ul>
     *   <li>{@link #flatMap(Iterable, Function) flatMap} (uppercase 'M') - transforms elements into an {@link java.lang.Iterable Iterable}.</li>
     *   <li>{@link #flatmap(Iterable, Function) flatmap} (lowercase 'm') - transforms elements into an array.</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("a,b", "c,d");
     * ObjIterator<String> result = Iterators.flatmap(list, s -> s.split(","));
     * // result.next() => "a"
     * // result.next() => "b"
     * // result.next() => "c"
     * // result.next() => "d"
     * }</pre>
     *
     * @param <T> the type of elements in the original {@code Iterable}.
     * @param <U> the type of elements in the resulting {@code ObjIterator}.
     * @param c the original {@code Iterable} to be transformed, or {@code null} to return an empty iterator.
     * @param mapper a {@code Function} that takes an element from the {@code Iterable} and returns an array of
     *               transformed elements; a {@code null} or empty result contributes nothing and is skipped.
     * @return an {@code ObjIterator} that will iterate over the transformed elements of the original {@code Iterable}.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    public static <T, U> ObjIterator<U> flatmap(final Iterable<? extends T> c, final Function<? super T, ? extends U[]> mapper)
            throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper); //NOSONAR

        if (c == null) {
            return ObjIterator.empty();
        }

        return flatmap(c.iterator(), mapper);
    }

    /**
     * Transforms the elements of the given iterator into arrays using the provided {@code Function} and flattens the result into an {@code ObjIterator}.
     *
     * <p>A recursive read of the result while selecting the next array throws {@link IllegalStateException}.
     * An input already passed to the mapper is consumed if mapping fails.</p>
     *
     * <p>Direct chains of {@code flatmap} and {@code flatMap} iterators are traversed iteratively.
     * The mapped arrays are read directly, so changes to unread elements remain visible.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("a,b", "c").iterator();
     * ObjIterator<String> result = Iterators.flatmap(iter, s -> s.split(","));
     * // result.next() => "a"
     * // result.next() => "b"
     * // result.next() => "c"
     * }</pre>
     *
     * @param <T> the type of elements in the original iterator.
     * @param <U> the type of elements in the resulting {@code ObjIterator}.
     * @param iterator the original iterator to be transformed, or {@code null} to return an empty iterator.
     * @param mapper a {@code Function} that takes an element from the iterator and returns an array of
     *               transformed elements; a {@code null} or empty result contributes nothing and is skipped.
     * @return an {@code ObjIterator} that will iterate over the transformed elements of the original iterator.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    public static <T, U> ObjIterator<U> flatmap(final Iterator<? extends T> iterator, final Function<? super T, ? extends U[]> mapper)
            throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper); //NOSONAR

        if (iterator == null) {
            return ObjIterator.empty();
        }

        return new ArrayFlatMap<>(iterator, mapper);
    }

    private static final class ArrayFlatMap<T, U> extends FlatMapStage<T, U, U[]> {
        private final Function<? super T, ? extends U[]> mapper;
        private int index;

        ArrayFlatMap(final Iterator<? extends T> iterator, final Function<? super T, ? extends U[]> mapper) {
            super(iterator);
            this.mapper = mapper;
        }

        @Override
        public boolean hasNext() {
            if (cur != null) {
                return true;
            }
            if (iterator instanceof FlatMapStage<?, ?, ?>) {
                return super.hasNext();
            }

            // Keep the common single-stage array path free of nested group checks.
            beginSelection(this);
            try {
                while (iterator.hasNext()) {
                    openNext();
                    if (cur != null) {
                        return true;
                    }
                }
                return false;
            } finally {
                caller = null;
            }
        }

        @Override
        void openNext() {
            final U[] group = mapper.apply(iterator.next());
            if (N.notEmpty(group)) {
                cur = group;
            }
        }

        @Override
        public U next() throws NoSuchElementException {
            if (cur == null && !hasNext()) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }
            return take();
        }

        private U take() {
            final U result = cur[index++];
            if (index == cur.length) {
                cur = null;
                index = 0;
            }
            return result;
        }

        @Override
        public void forEachRemaining(final Consumer<? super U> action) {
            N.requireNonNull(action, cs.action);
            while (cur != null || hasNext()) {
                action.accept(take());
            }
        }

        @Override
        public <E extends Exception> void foreachRemaining(final Throwables.Consumer<? super U, E> action) throws IllegalArgumentException, E {
            N.checkArgNotNull(action, cs.action);
            while (cur != null || hasNext()) {
                action.accept(take());
            }
        }

        @Override
        public List<U> toList() {
            final ArrayList<U> list = new ArrayList<>();
            while (cur != null || hasNext()) {
                // A prior read may have consumed part of the first group. Copy each remaining
                // group before asking the mapper for another, since it may reuse the array.
                N.copyArrayElements(cur, index, cur.length, list);
                cur = null;
                index = 0;
            }

            return list;
        }

        @Override
        public long count() {
            beginSelection(this);
            long total = N.len(cur) - index;
            cur = null;
            index = 0;
            try {
                while (iterator.hasNext()) {
                    total = Math.addExact(total, N.len(mapper.apply(iterator.next())));
                }
                return total;
            } finally {
                caller = null;
            }
        }
    }

    /**
     * Performs an action for each element of the given iterator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("a", "b").iterator();
     * List<String> list = new ArrayList<>();
     * Iterators.forEach(iter, list::add);
     * // list => ["a", "b"]
     * }</pre>
     *
     * @param <T> the type of elements in the original iterator.
     * @param <E> the type of exception that can be thrown by the {@code elementConsumer}.
     * @param iterator the original iterator to be processed; {@code null} is treated as empty
     * @param elementConsumer a {@code Consumer} that performs an action on each element in the iterator.
     * @throws IllegalArgumentException if {@code elementConsumer} is {@code null}.
     * @throws E if {@code elementConsumer} throws while processing a selected element.
     */
    public static <T, E extends Exception> void forEach(final Iterator<? extends T> iterator, final Throwables.Consumer<? super T, E> elementConsumer)
            throws IllegalArgumentException, E {
        N.checkArgNotNull(elementConsumer, cs.elementConsumer);

        forEach(iterator, elementConsumer, Fn.emptyAction());
    }

    /**
     * Performs an action for each element of the given iterator and executes a final action upon completion.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("a", "b", "c").iterator();
     * List<String> list = new ArrayList<>();
     * Iterators.forEach(iter, list::add, () -> System.out.println("Done: " + list.size()));
     * // Adds all elements to list, then prints "Done: 3"
     * }</pre>
     *
     * @param <T> the type of elements in the original iterator.
     * @param <E> the type of exception that can be thrown by the {@code elementConsumer}.
     * @param <E2> the type of exception that can be thrown by the {@code onComplete} action.
     * @param iterator the original iterator to be processed; {@code null} is treated as empty, and
     *        {@code onComplete} still runs.
     * @param elementConsumer a {@code Consumer} that performs an action on each element in the iterator.
     * @param onComplete a {@code Runnable} action to be executed after all elements in the iterator have been processed.
     * @throws IllegalArgumentException if any of {@code elementConsumer}, {@code onComplete} is {@code null}.
     * @throws E if {@code elementConsumer} throws while processing a selected element.
     * @throws E2 if {@code onComplete} throws after iteration completes successfully.
     */
    public static <T, E extends Exception, E2 extends Exception> void forEach(final Iterator<? extends T> iterator,
            final Throwables.Consumer<? super T, E> elementConsumer, final Throwables.Runnable<E2> onComplete) throws IllegalArgumentException, E, E2 {
        N.checkArgNotNull(elementConsumer, cs.elementConsumer);
        N.checkArgNotNull(onComplete, cs.onComplete);

        forEach(iterator, 0, Long.MAX_VALUE, elementConsumer, onComplete);
    }

    /**
     * Performs an action for each element of the given iterator, starting from a specified offset and up to a specified count.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<Integer> iter = Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8).iterator();
     * Iterators.forEach(iter, 2, 3, i -> System.out.println(i));
     * // prints: 3, 4, 5 (skips first 2, processes next 3)
     * }</pre>
     *
     * @param <T> the type of elements in the original iterator.
     * @param <E> the type of exception that can be thrown by the {@code elementConsumer}.
     * @param iterator the original iterator to be processed; {@code null} is treated as empty.
     * @param offset the starting point in the iterator from where elements will be processed. Must be non-negative.
     * @param count the maximum number of elements to be processed from the iterator. Must be non-negative. When
     *        {@code 0}, nothing is read from {@code iterator} - not even the {@code offset} elements.
     * @param elementConsumer a {@code Consumer} that performs an action on each element in the iterator.
     * @throws IllegalArgumentException if {@code offset} or {@code count} is negative, or if {@code elementConsumer}
     *         is {@code null}.
     * @throws E if {@code elementConsumer} throws while processing a selected element.
     */
    public static <T, E extends Exception> void forEach(final Iterator<? extends T> iterator, final long offset, final long count,
            final Throwables.Consumer<? super T, E> elementConsumer) throws IllegalArgumentException, E {
        checkOffsetCount(offset, count);
        N.checkArgNotNull(elementConsumer, cs.elementConsumer);

        forEach(iterator, offset, count, elementConsumer, Fn.emptyAction());
    }

    /**
     * Performs an action for each element of the given iterator, starting from a specified offset and up to a specified count.
     * After all elements have been processed, a final action is executed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("A", "B", "C", "D", "E").iterator();
     * AtomicInteger processed = new AtomicInteger();
     * Iterators.forEach(iter, 1, 3,
     *     s -> processed.incrementAndGet(),
     *     () -> System.out.println("Processed: " + processed.get())
     * );
     * // Processes "B", "C", "D", then prints "Processed: 3"
     * }</pre>
     *
     * @param <T> the type of elements in the original iterator.
     * @param <E> the type of exception that can be thrown by the {@code elementConsumer}.
     * @param <E2> the type of exception that can be thrown by the {@code onComplete} action.
     * @param iterator the original iterator to be processed; {@code null} is treated as empty, and
     *        {@code onComplete} still runs.
     * @param offset the starting point in the iterator from where elements will be processed. Must be non-negative.
     * @param count the maximum number of elements to be processed from the iterator. Must be non-negative. When
     *        {@code 0}, nothing is read from {@code iterator} - not even the {@code offset} elements - and only
     *        {@code onComplete} runs.
     * @param elementConsumer a {@code Consumer} that performs an action on each element in the iterator.
     * @param onComplete a {@code Runnable} action to be executed after all elements in the iterator have been processed.
     * @throws IllegalArgumentException if {@code offset} or {@code count} is negative, or if any of
     *         {@code elementConsumer}, {@code onComplete} is {@code null}.
     * @throws E if {@code elementConsumer} throws while processing a selected element.
     * @throws E2 if {@code onComplete} throws after iteration completes successfully.
     */
    public static <T, E extends Exception, E2 extends Exception> void forEach(final Iterator<? extends T> iterator, final long offset, final long count,
            final Throwables.Consumer<? super T, E> elementConsumer, final Throwables.Runnable<E2> onComplete) throws IllegalArgumentException, E, E2 {
        checkOffsetCount(offset, count);
        N.checkArgNotNull(elementConsumer, cs.elementConsumer);
        N.checkArgNotNull(onComplete, cs.onComplete);

        doForEach(iterator, offset, count, 0, 0, elementConsumer, onComplete);
    }

    /**
     * Performs an action for each selected element of the given iterator, using the slicing and processing
     * configuration carried by the supplied {@link IterateOptions}.
     *
     * <p>The iterator is consumed by this terminal operation. The effective input is first sliced by
     * {@code offset} and {@code count}, then each selected element is passed to {@code elementConsumer}.
     * A {@code count} of {@code 0} reads nothing from {@code iterator}, not even the {@code offset} elements, whatever
     * {@code processThreads} is.
     * The {@code readThreads} and {@code queueSize} options are ignored for this overload: a single iterator has
     * only one source and there is no reader hand-off to buffer. With {@code processThreads == 0}, the calling
     * thread reads it; otherwise the processing workers serialize calls to its {@code hasNext()} and {@code next()}.</p>
     *
     * <p>This is also the only way to configure {@code processThreads}: the positional overloads cover slicing
     * alone ({@link #forEach(Iterator, long, long, Throwables.Consumer)}), so each tuning knob is named on the
     * {@code options} object rather than identified by its position in a run of numbers.</p>
     *
     * <p>When {@code processThreads > 0}, this method creates a new dedicated thread pool for this call and shuts it down
     * before returning. Element processing may then happen concurrently and the order of {@code elementConsumer} calls is
     * not guaranteed. To process an iterator on the library's shared executor (or a caller-supplied {@code Executor}), use
     * {@link N#forEachInParallel(Iterator, Throwables.Consumer, int)} or its {@code Executor}-accepting overload instead.</p>
     *
     * <p><b>Exception propagation is the same in both processing modes.</b> A checked exception from
     * {@code elementConsumer} propagates as {@code E}, a {@code RuntimeException} is rethrown as-is and an
     * {@code Error} as {@code Error} - whether the consumer ran on the calling thread
     * ({@code processThreads == 0}) or on a worker ({@code processThreads > 0}). Changing {@code processThreads}
     * is a tuning decision and therefore never changes which {@code catch} clause matches. When more than one
     * worker fails, the first failure is thrown and the rest are attached to it with
     * {@link Throwable#addSuppressed(Throwable)}.</p>
     *
     * <p>The one exception to that symmetry is <i>cancellation</i>: if the calling thread is interrupted while it
     * waits for the workers, this method publishes the cancellation, interrupts them, waits up to one second for
     * them to stop and then throws {@link UncheckedInterruptedException}, retaining the interruption as its cause
     * and restoring the calling thread's interrupt status. The wait is bounded so that a consumer which
     * ignores interruption cannot pin the caller indefinitely.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<Integer> iter = Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8).iterator();
     * List<Integer> result = new ArrayList<>();
     * Iterators.forEach(iter, IterateOptions.builder().offset(2).count(3).build(), result::add);
     * // result => [3, 4, 5] (skips first 2, processes next 3)
     * }</pre>
     *
     * @param <T> the type of elements in the original iterator.
     * @param <E> the type of exception that can be thrown by the {@code elementConsumer}.
     * @param iterator the iterator to consume; {@code null} is treated as empty.
     * @param options the slicing and processing configuration; {@code null} is treated as the default
     *        {@link IterateOptions} (no slicing, caller-thread processing). The {@code readThreads} and
     *        {@code queueSize} values are ignored.
     * @param elementConsumer the action to perform for each selected element.
     * @throws IllegalArgumentException if {@code elementConsumer} is {@code null}. Negative settings are rejected
     *         earlier, by {@code IterateOptions.builder()...build()}.
     * @throws UncheckedInterruptedException if the calling thread is interrupted while it awaits the processing workers
     *         ({@code processThreads > 0}); its interrupt status is restored.
     * @throws E if {@code elementConsumer} throws while processing a selected element; worker-thread failures propagate unchanged.
     * @see #forEach(Iterator, IterateOptions, Throwables.Consumer, Throwables.Runnable)
     * @see IterateOptions
     */
    public static <T, E extends Exception> void forEach(final Iterator<? extends T> iterator, final IterateOptions options,
            final Throwables.Consumer<? super T, E> elementConsumer) throws IllegalArgumentException, UncheckedInterruptedException, E {
        N.checkArgNotNull(elementConsumer, cs.elementConsumer);

        forEach(iterator, options, elementConsumer, Fn.emptyAction());
    }

    /**
     * Performs an action for each selected element of the given iterator, using the slicing and processing
     * configuration carried by the supplied {@link IterateOptions}, then runs a completion action if processing succeeds.
     *
     * <p>The iterator is consumed by this terminal operation. The effective input is first sliced by
     * {@code offset} and {@code count}, then each selected element is passed to {@code elementConsumer}.
     * A {@code count} of {@code 0} reads nothing from {@code iterator}, not even the {@code offset} elements, whatever
     * {@code processThreads} is.
     * The {@code readThreads} and {@code queueSize} options are ignored for this overload: a single iterator has
     * only one source and there is no reader hand-off to buffer. With {@code processThreads == 0}, the calling
     * thread reads it; otherwise the processing workers serialize calls to its {@code hasNext()} and {@code next()}.</p>
     *
     * <p>{@code onComplete} is invoked at most once, after all selected elements have been processed successfully.
     * If {@code elementConsumer} throws, {@code onComplete} is not invoked.</p>
     *
     * <p>This is also the only way to configure {@code processThreads}: the positional overloads cover slicing
     * alone ({@link #forEach(Iterator, long, long, Throwables.Consumer, Throwables.Runnable)}), so each tuning knob is
     * named on the {@code options} object rather than identified by its position in a run of numbers.</p>
     *
     * <p>When {@code processThreads > 0}, this method creates a new dedicated thread pool for this call and shuts it down
     * before returning. Element processing may then happen concurrently and the order of {@code elementConsumer} calls is
     * not guaranteed. To process an iterator on the library's shared executor (or a caller-supplied {@code Executor}), use
     * {@link N#forEachInParallel(Iterator, Throwables.Consumer, int)} or its {@code Executor}-accepting overload instead.</p>
     *
     * <p><b>Exception propagation is the same in both processing modes.</b> Checked exceptions from
     * {@code elementConsumer} and {@code onComplete} propagate as {@code E} and {@code E2}, a
     * {@code RuntimeException} is rethrown as-is and an {@code Error} as {@code Error} - whether the consumer ran
     * on the calling thread ({@code processThreads == 0}) or on a worker ({@code processThreads > 0}). Changing
     * {@code processThreads} is a tuning decision and therefore never changes which {@code catch} clause matches.
     * When more than one worker fails, the first failure is thrown and the rest are attached to it with
     * {@link Throwable#addSuppressed(Throwable)}. {@code onComplete} always runs on the calling thread.</p>
     *
     * <p>The one exception to that symmetry is <i>cancellation</i>: if the calling thread is interrupted while it
     * waits for the workers, this method publishes the cancellation, interrupts them, waits up to one second for
     * them to stop and then throws {@link UncheckedInterruptedException}, retaining the interruption as its cause
     * and restoring the calling thread's interrupt status. The wait is bounded so that a consumer which
     * ignores interruption cannot pin the caller indefinitely.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<Integer> iter = IntStream.range(0, 100).iterator();
     * AtomicInteger sum = new AtomicInteger();
     * Iterators.forEach(iter, IterateOptions.builder().processThreads(4).build(),
     *     i -> sum.addAndGet(i),
     *     () -> System.out.println("Total: " + sum.get()));
     * }</pre>
     *
     * @param <T> the type of elements in the original iterator.
     * @param <E> the type of exception that can be thrown by the {@code elementConsumer}.
     * @param <E2> the type of exception that can be thrown by the {@code onComplete} action.
     * @param iterator the iterator to consume; {@code null} is treated as empty, and {@code onComplete} still runs.
     * @param options the slicing and processing configuration; {@code null} is treated as the default
     *        {@link IterateOptions} (no slicing, caller-thread processing). The {@code readThreads} and
     *        {@code queueSize} values are ignored.
     * @param elementConsumer the action to perform for each selected element.
     * @param onComplete the action invoked after all selected elements have been processed; must not be {@code null}.
     * @throws IllegalArgumentException if any of {@code elementConsumer}, {@code onComplete} is {@code null}.
     *         Negative settings are rejected earlier, by {@code IterateOptions.builder()...build()}.
     * @throws UncheckedInterruptedException if the calling thread is interrupted while it awaits the processing workers
     *         ({@code processThreads > 0}); its interrupt status is restored.
     * @throws E if {@code elementConsumer} throws while processing a selected element; worker-thread failures propagate unchanged.
     * @throws E2 if {@code onComplete} throws after iteration completes successfully.
     * @see #forEach(Iterator, IterateOptions, Throwables.Consumer)
     * @see IterateOptions
     */
    public static <T, E extends Exception, E2 extends Exception> void forEach(final Iterator<? extends T> iterator, final IterateOptions options,
            final Throwables.Consumer<? super T, E> elementConsumer, final Throwables.Runnable<E2> onComplete)
            throws IllegalArgumentException, UncheckedInterruptedException, E, E2 {
        N.checkArgNotNull(elementConsumer, cs.elementConsumer);
        N.checkArgNotNull(onComplete, cs.onComplete);

        final IterateOptions opts = options == null ? IterateOptions.DEFAULT : options;

        doForEach(iterator, opts.offset(), opts.count(), opts.processThreads(), opts.queueSize(), elementConsumer, onComplete);
    }

    /**
     * Performs an action for each element of the given collection of iterators.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Iterator<Integer>> iterators = Arrays.asList(
     *     Arrays.asList(1, 2).iterator(),
     *     Arrays.asList(3, 4).iterator()
     * );
     * List<Integer> result = new ArrayList<>();
     * Iterators.forEach(iterators, result::add);
     * // result => [1, 2, 3, 4]
     * }</pre>
     *
     * @param <T> the type of elements in the original iterators.
     * @param <E> the type of exception that can be thrown by the {@code elementConsumer}.
     * @param iterators the original collection of iterators to be processed; {@code null}/empty means no elements
     *        are processed, and a {@code null} element inside is skipped.
     * @param elementConsumer a {@code Consumer} that performs an action on each element in the iterators.
     * @throws IllegalArgumentException if {@code elementConsumer} is {@code null}.
     * @throws E if {@code elementConsumer} throws while processing a selected element.
     */
    public static <T, E extends Exception> void forEach(final Collection<? extends Iterator<? extends T>> iterators,
            final Throwables.Consumer<? super T, E> elementConsumer) throws IllegalArgumentException, E {
        N.checkArgNotNull(elementConsumer, cs.elementConsumer);

        forEach(iterators, elementConsumer, Fn.emptyAction());
    }

    /**
     * Performs an action for each element of the given collection of iterators.
     * After all elements have been processed, a final action is executed.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Iterator<String>> iterators = Arrays.asList(
     *     Arrays.asList("A", "B").iterator(),
     *     Arrays.asList("C", "D").iterator()
     * );
     * List<String> result = new ArrayList<>();
     * Iterators.forEach(iterators, result::add, () -> System.out.println("Total: " + result.size()));
     * // Adds all elements, then prints "Total: 4"
     * }</pre>
     *
     * @param <T> the type of elements in the original iterators.
     * @param <E> the type of exception that can be thrown by the {@code elementConsumer}.
     * @param <E2> the type of exception that can be thrown by the {@code onComplete} action.
     * @param iterators the original collection of iterators to be processed; {@code null}/empty means no elements
     *        are processed and {@code onComplete} still runs, and a {@code null} element inside is skipped.
     * @param elementConsumer a {@code Consumer} that performs an action on each element in the iterators.
     * @param onComplete a {@code Runnable} action to be executed after all elements in the iterators have been processed.
     * @throws IllegalArgumentException if any of {@code elementConsumer}, {@code onComplete} is {@code null}.
     * @throws E if {@code elementConsumer} throws while processing a selected element.
     * @throws E2 if {@code onComplete} throws after iteration completes successfully.
     */
    public static <T, E extends Exception, E2 extends Exception> void forEach(final Collection<? extends Iterator<? extends T>> iterators,
            final Throwables.Consumer<? super T, E> elementConsumer, final Throwables.Runnable<E2> onComplete) throws IllegalArgumentException, E, E2 {
        N.checkArgNotNull(elementConsumer, cs.elementConsumer);
        N.checkArgNotNull(onComplete, cs.onComplete);

        forEach(iterators, 0, Long.MAX_VALUE, elementConsumer, onComplete);
    }

    /**
     * Performs an action for each element of the given collection of iterators, starting from a specified offset and up to a specified count.
     *
     * <p>The two leading {@code long} arguments are {@code offset}/{@code count} (slicing). To configure reading or
     * processing threads as well, use the {@link IterateOptions} builder overload
     * {@link #forEach(Collection, IterateOptions, Throwables.Consumer)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Iterator<Integer>> iterators = Arrays.asList(
     *     Arrays.asList(1, 2, 3).iterator(),
     *     Arrays.asList(4, 5, 6).iterator()
     * );
     * List<Integer> result = new ArrayList<>();
     * Iterators.forEach(iterators, 2, 3, result::add);
     * // result => [3, 4, 5] (skips first 2 elements, processes next 3)
     * }</pre>
     *
     * @param <T> the type of elements in the original iterators.
     * @param <E> the type of exception that can be thrown by the {@code elementConsumer}.
     * @param iterators the original collection of iterators to be processed; {@code null}/empty means no elements
     *        are processed, and a {@code null} element inside is skipped.
     * @param offset the starting point in the iterators from where elements will be processed. Must be non-negative.
     * @param count the maximum number of elements to be processed from the iterators. Must be non-negative.
     * @param elementConsumer a {@code Consumer} that performs an action on each element in the iterators.
     * @throws IllegalArgumentException if {@code offset} or {@code count} is negative, or if {@code elementConsumer}
     *         is {@code null}.
     * @throws E if {@code elementConsumer} throws while processing a selected element.
     */
    public static <T, E extends Exception> void forEach(final Collection<? extends Iterator<? extends T>> iterators, final long offset, final long count,
            final Throwables.Consumer<? super T, E> elementConsumer) throws IllegalArgumentException, E {
        checkOffsetCount(offset, count);
        N.checkArgNotNull(elementConsumer, cs.elementConsumer);

        forEach(iterators, offset, count, elementConsumer, Fn.emptyAction());
    }

    /**
     * Performs an action for each element of the given collection of iterators, starting from a specified offset and up to a specified count.
     * After all elements have been processed, a final action is executed.
     *
     * <p>The two leading {@code long} arguments are {@code offset}/{@code count} (slicing). To configure reading or
     * processing threads as well, use the {@link IterateOptions} builder overload
     * {@link #forEach(Collection, IterateOptions, Throwables.Consumer, Throwables.Runnable)}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Iterator<String>> iterators = Arrays.asList(
     *     Arrays.asList("A", "B", "C").iterator(),
     *     Arrays.asList("D", "E", "F").iterator()
     * );
     * List<String> result = new ArrayList<>();
     * Iterators.forEach(iterators, 1, 3, result::add, () -> System.out.println("Done"));
     * // result => ["B", "C", "D"], then prints "Done"
     * }</pre>
     *
     * @param <T> the type of elements in the original iterators.
     * @param <E> the type of exception that can be thrown by the {@code elementConsumer}.
     * @param <E2> the type of exception that can be thrown by the {@code onComplete} action.
     * @param iterators the original collection of iterators to be processed; {@code null}/empty means no elements
     *        are processed and {@code onComplete} still runs, and a {@code null} element inside is skipped.
     * @param offset the starting point in the iterators from where elements will be processed. Must be non-negative.
     * @param count the maximum number of elements to be processed from the iterators. Must be non-negative.
     * @param elementConsumer a {@code Consumer} that performs an action on each element in the iterators.
     * @param onComplete a {@code Runnable} action to be executed after all elements in the iterators have been processed.
     * @throws IllegalArgumentException if {@code offset} or {@code count} is negative, or if any of
     *         {@code elementConsumer}, {@code onComplete} is {@code null}.
     * @throws E if {@code elementConsumer} throws while processing a selected element.
     * @throws E2 if {@code onComplete} throws after iteration completes successfully.
     */
    public static <T, E extends Exception, E2 extends Exception> void forEach(final Collection<? extends Iterator<? extends T>> iterators, final long offset,
            final long count, final Throwables.Consumer<? super T, E> elementConsumer, final Throwables.Runnable<E2> onComplete)
            throws IllegalArgumentException, E, E2 {
        checkOffsetCount(offset, count);
        N.checkArgNotNull(elementConsumer, cs.elementConsumer);
        N.checkArgNotNull(onComplete, cs.onComplete);

        doForEach(iterators, offset, count, 0, 0, 0, elementConsumer, onComplete);
    }

    /**
     * Performs an action for each selected element of the given collection of iterators, using the slicing,
     * reading and processing configuration carried by the supplied {@link IterateOptions}.
     *
     * <p>With {@code readThreads == 0}, sources are visited in encounter order and traversal stops
     * once the requested slice has been read. Concurrent readers may read ahead. A {@code null} or
     * empty collection has no elements to process. Null iterators are skipped in either mode.</p>
     *
     * <p>This is also the only way to configure {@code readThreads}/{@code processThreads}/{@code queueSize}: the
     * positional overloads cover slicing alone ({@link #forEach(Collection, long, long, Throwables.Consumer)}), so each
     * tuning knob is named on the {@code options} object rather than identified by its position in a run of numbers.</p>
     *
     * <p>When {@code readThreads > 0}, iterator reading may happen concurrently. When {@code processThreads > 0},
     * this method creates a new dedicated thread pool for this call and shuts it down before returning.
     * Element processing may then happen concurrently and the order of {@code elementConsumer} calls is not guaranteed.
     * To process a single iterator on the library's shared executor (or a caller-supplied {@code Executor}), use
     * {@link N#forEachInParallel(Iterator, Throwables.Consumer, int)} or its {@code Executor}-accepting overload instead.</p>
     *
     * <p><b>{@code offset}/{@code count} are not a stable selection once {@code readThreads > 0}.</b> They count
     * elements in the order the readers happen to deliver them, so with more than one iterator being read
     * concurrently a given offset selects a different subset from run to run - the count is honoured, the
     * <i>identity</i> of the selected elements is not. Slice with {@code readThreads == 0} whenever which
     * elements are selected matters.</p>
     *
     * <p><b>Exception propagation is the same in both processing modes.</b> A checked exception from
     * {@code elementConsumer} propagates as {@code E}, a {@code RuntimeException} is rethrown as-is and an
     * {@code Error} as {@code Error} - whether the consumer ran on the calling thread
     * ({@code processThreads == 0}) or on a worker ({@code processThreads > 0}). Changing {@code processThreads}
     * is a tuning decision and therefore never changes which {@code catch} clause matches. When more than one
     * worker fails, the first failure is thrown and the rest are attached to it with
     * {@link Throwable#addSuppressed(Throwable)}.</p>
     *
     * <p>The one exception to that symmetry is <i>cancellation</i>: if the calling thread is interrupted while it
     * waits for the workers, this method publishes the cancellation, interrupts them, waits up to one second for
     * them to stop and then throws {@link UncheckedInterruptedException}, retaining the interruption as its cause
     * and restoring the calling thread's interrupt status. The wait is bounded so that a consumer which
     * ignores interruption cannot pin the caller indefinitely.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Iterator<Integer>> iterators = Arrays.asList(
     *     IntStream.range(0, 1000).iterator(),
     *     IntStream.range(1000, 2000).iterator()
     * );
     * AtomicInteger sum = new AtomicInteger();
     * Iterators.forEach(iterators,
     *     IterateOptions.builder().offset(100).count(500).readThreads(2).processThreads(4).queueSize(50).build(),
     *     i -> sum.addAndGet(i));
     * // Skips first 100 elements, processes next 500 with 2 read threads and 4 process threads
     * }</pre>
     *
     * @param <T> the type of elements in the original iterators.
     * @param <E> the type of exception that can be thrown by the {@code elementConsumer}.
     * @param iterators the collection of iterators to consume; {@code null} or empty means no elements are processed.
     * @param options the slicing, reading and processing configuration; {@code null} is treated as the default
     *        {@link IterateOptions} (no slicing, caller-thread reading and processing).
     * @param elementConsumer the action to perform for each selected element.
     * @throws IllegalArgumentException if {@code elementConsumer} is {@code null}. Negative settings are rejected
     *         earlier, by {@code IterateOptions.builder()...build()}.
     * @throws UncheckedInterruptedException if an interruption propagates while the calling thread awaits asynchronously read elements or parallel processing; its interrupt status is restored.
     * @throws E if {@code elementConsumer} throws while processing a selected element; worker-thread failures propagate unchanged.
     * @see #forEach(Collection, IterateOptions, Throwables.Consumer, Throwables.Runnable)
     * @see IterateOptions
     */
    public static <T, E extends Exception> void forEach(final Collection<? extends Iterator<? extends T>> iterators, final IterateOptions options,
            final Throwables.Consumer<? super T, E> elementConsumer) throws IllegalArgumentException, UncheckedInterruptedException, E {
        N.checkArgNotNull(elementConsumer, cs.elementConsumer);

        forEach(iterators, options, elementConsumer, Fn.emptyAction());
    }

    /**
     * Performs an action for each selected element of the given collection of iterators, using the slicing,
     * reading and processing configuration carried by the supplied {@link IterateOptions}, then runs a completion
     * action if processing succeeds.
     *
     * <p>With {@code readThreads == 0}, sources are visited in encounter order and traversal stops
     * once the requested slice has been read. Concurrent readers may read ahead. A {@code null} or
     * empty collection still triggers {@code onComplete}. Null iterators are skipped in either mode.</p>
     *
     * <p>{@code onComplete} is invoked at most once, after all selected elements have been processed successfully.
     * If {@code elementConsumer} throws, {@code onComplete} is not invoked.</p>
     *
     * <p>This is also the only way to configure {@code readThreads}/{@code processThreads}/{@code queueSize}: the
     * positional overloads cover slicing alone ({@link #forEach(Collection, long, long, Throwables.Consumer, Throwables.Runnable)}),
     * so each tuning knob is named on the {@code options} object rather than identified by its position in a run of numbers.</p>
     *
     * <p>When {@code readThreads > 0}, iterator reading may happen concurrently. When {@code processThreads > 0},
     * this method creates a new dedicated thread pool for this call and shuts it down before returning.
     * Element processing may then happen concurrently and the order of {@code elementConsumer} calls is not guaranteed.
     * To process a single iterator on the library's shared executor (or a caller-supplied {@code Executor}), use
     * {@link N#forEachInParallel(Iterator, Throwables.Consumer, int)} or its {@code Executor}-accepting overload instead.</p>
     *
     * <p><b>{@code offset}/{@code count} are not a stable selection once {@code readThreads > 0}.</b> They count
     * elements in the order the readers happen to deliver them, so with more than one iterator being read
     * concurrently a given offset selects a different subset from run to run - the count is honoured, the
     * <i>identity</i> of the selected elements is not. Slice with {@code readThreads == 0} whenever which
     * elements are selected matters.</p>
     *
     * <p><b>Exception propagation is the same in both processing modes.</b> Checked exceptions from
     * {@code elementConsumer} and {@code onComplete} propagate as {@code E} and {@code E2}, a
     * {@code RuntimeException} is rethrown as-is and an {@code Error} as {@code Error} - whether the consumer ran
     * on the calling thread ({@code processThreads == 0}) or on a worker ({@code processThreads > 0}). Changing
     * {@code processThreads} is a tuning decision and therefore never changes which {@code catch} clause matches.
     * When more than one worker fails, the first failure is thrown and the rest are attached to it with
     * {@link Throwable#addSuppressed(Throwable)}. {@code onComplete} always runs on the calling thread.</p>
     *
     * <p>The one exception to that symmetry is <i>cancellation</i>: if the calling thread is interrupted while it
     * waits for the workers, this method publishes the cancellation, interrupts them, waits up to one second for
     * them to stop and then throws {@link UncheckedInterruptedException}, retaining the interruption as its cause
     * and restoring the calling thread's interrupt status. The wait is bounded so that a consumer which
     * ignores interruption cannot pin the caller indefinitely.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (java.util.stream.Stream<String> lines1 = Files.lines(Paths.get("file1.txt"));
     *         java.util.stream.Stream<String> lines2 = Files.lines(Paths.get("file2.txt"))) {
     *     List<Iterator<String>> iterators = Arrays.asList(lines1.iterator(), lines2.iterator());
     *     AtomicInteger lineCount = new AtomicInteger();
     *     Iterators.forEach(iterators,
     *         IterateOptions.builder().readThreads(2).processThreads(4).queueSize(100).build(),
     *         line -> lineCount.incrementAndGet(),
     *         () -> System.out.println("Total lines: " + lineCount.get()));
     * }
     * }</pre>
     *
     * @param <T> the type of elements in the original iterators.
     * @param <E> the type of exception that can be thrown by the {@code elementConsumer}.
     * @param <E2> the type of exception that can be thrown by the {@code onComplete} action.
     * @param iterators the collection of iterators to consume; {@code null} or empty means no elements are processed and {@code onComplete} still runs.
     * @param options the slicing, reading and processing configuration; {@code null} is treated as the default
     *        {@link IterateOptions} (no slicing, caller-thread reading and processing).
     * @param elementConsumer the action to perform for each selected element.
     * @param onComplete the action invoked after all selected elements have been processed; must not be {@code null}.
     * @throws IllegalArgumentException if any of {@code elementConsumer}, {@code onComplete} is {@code null}.
     *         Negative settings are rejected earlier, by {@code IterateOptions.builder()...build()}.
     * @throws UncheckedInterruptedException if an interruption propagates while the calling thread awaits asynchronously read elements or parallel processing; its interrupt status is restored.
     * @throws E if {@code elementConsumer} throws while processing a selected element; worker-thread failures propagate unchanged.
     * @throws E2 if {@code onComplete} throws after iteration completes successfully.
     * @see #forEach(Collection, IterateOptions, Throwables.Consumer)
     * @see IterateOptions
     */
    public static <T, E extends Exception, E2 extends Exception> void forEach(final Collection<? extends Iterator<? extends T>> iterators,
            final IterateOptions options, final Throwables.Consumer<? super T, E> elementConsumer, final Throwables.Runnable<E2> onComplete)
            throws IllegalArgumentException, UncheckedInterruptedException, E, E2 {
        N.checkArgNotNull(elementConsumer, cs.elementConsumer);
        N.checkArgNotNull(onComplete, cs.onComplete);

        final IterateOptions opts = options == null ? IterateOptions.DEFAULT : options;

        doForEach(iterators, opts.offset(), opts.count(), opts.readThreads(), opts.processThreads(), opts.queueSize(), elementConsumer, onComplete);
    }

    /**
     * Validates that the offset and count parameters are non-negative (long version).
     * This is a package-private utility method used internally for parameter validation.
     *
     * @param offset the offset value to check.
     * @param count the count value to check.
     * @throws IllegalArgumentException if {@code offset} or {@code count} is negative.
     */
    static void checkOffsetCount(final long offset, final long count) throws IllegalArgumentException {
        N.checkArgument(offset >= 0 && count >= 0, "'offset'=%s and 'count'=%s cannot be negative", offset, count);
    }

    /**
     * Records {@code e} as the failure of a parallel {@code forEach}, keeping the first failure as the primary one
     * and attaching every later failure to it with {@link Throwable#addSuppressed(Throwable)}.
     *
     * @param errorHolder where the primary failure is published; also the monitor that serialises the update.
     * @param e the failure to record.
     */
    private static void recordFailure(final AtomicReference<Throwable> errorHolder, final Throwable e) {
        synchronized (errorHolder) {
            final Throwable primary = errorHolder.get();

            if (primary == null) {
                errorHolder.set(e);
            } else if (primary != e) {
                // A consumer is allowed to throw a cached exception instance, and Throwable rejects
                // suppressing an exception onto itself.
                primary.addSuppressed(e);
            }
        }
    }

    /**
     * Returns the thread factory for a parallel {@code forEach} worker pool.
     *
     * <p>The threads are <b>daemon</b> threads: the caller may abandon them after
     * {@link #CANCELLATION_TIMEOUT_IN_MILLIS} when it is interrupted and a consumer ignores interruption, and
     * non-daemon threads would then keep the JVM alive indefinitely. They are also named, because the default
     * {@code Executors} names ({@code pool-7-thread-2}) cannot be attributed to a caller in a thread dump.</p>
     *
     * @param callId a discriminator that distinguishes concurrent {@code forEach} calls in a thread dump. Derived
     *        from an object created for the call rather than from a counter, so that this class keeps its
     *        documented "no mutable static fields" property.
     * @return a thread factory producing named daemon threads.
     */
    private static ThreadFactory newForEachThreadFactory(final int callId) {
        final String namePrefix = "Iterators-forEach-" + Integer.toHexString(callId) + "-";
        final AtomicInteger threadCount = new AtomicInteger();

        return r -> {
            final Thread t = new Thread(r, namePrefix + threadCount.incrementAndGet());
            t.setDaemon(true);
            return t;
        };
    }

    /**
     * Shared implementation for the single-iterator {@code forEach} overloads. Kept private so that the public
     * entry points do not have to route through one another.
     *
     * @param <T> the element type.
     * @param <E> the exception type the element consumer may throw.
     * @param <E2> the exception type the completion action may throw.
     * @param iterator the iterator to read from; {@code null} is treated as empty.
     * @param offset the number of elements to skip.
     * @param count the maximum number of elements to process after the offset; {@code 0} reads nothing from
     *        {@code iterator}, not even the offset elements.
     * @param processThreads the number of worker threads; 0 processes on the calling thread.
     * @param queueSize the size of the buffer between reading and processing; unused here, because a single
     *        iterator is read directly by the calling thread or by serialized processing workers.
     * @param elementConsumer the action to run for each selected element.
     * @param onComplete the action to run once every element has been processed.
     * @throws IllegalArgumentException if any numeric argument is negative, or either action is {@code null}.
     * @throws UncheckedInterruptedException if the calling thread is interrupted while it awaits the processing workers
     *         ({@code processThreads > 0}); its interrupt status is restored.
     * @throws E if {@code elementConsumer} throws while processing a selected element; worker-thread failures propagate unchanged.
     * @throws E2 if {@code onComplete} throws after iteration completes successfully.
     */
    private static <T, E extends Exception, E2 extends Exception> void doForEach(final Iterator<? extends T> iterator, final long offset, final long count,
            final int processThreads, final int queueSize, final Throwables.Consumer<? super T, E> elementConsumer, final Throwables.Runnable<E2> onComplete)
            throws IllegalArgumentException, UncheckedInterruptedException, E, E2 {
        N.checkArgument(offset >= 0 && count >= 0, "'offset'=%s and 'count'=%s cannot be negative", offset, count);
        N.checkArgument(processThreads >= 0 && queueSize >= 0, "'processThreads'=%s and 'queueSize'=%s cannot be negative", processThreads, queueSize);
        N.checkArgNotNull(elementConsumer, cs.elementConsumer);
        N.checkArgNotNull(onComplete, cs.onComplete);

        if (iterator == null || count == 0) {
            // Selecting nothing must neither consume the offset nor start a worker pool.
            onComplete.run();
            return;
        }

        if (processThreads == 0) {
            // Fast path for "walk this iterator on this thread", which is what every overload without
            // IterateOptions asks for. Delegating to doForEach(Collection, ..) would wrap the source in a
            // concat() view and a skipAndLimit() view - two extra virtual calls plus a few allocations per
            // call - to drive machinery that a single-threaded walk never uses.
            if (offset > 0 && advance(iterator, offset) < offset) {
                onComplete.run();
                return;
            }

            if (count == Long.MAX_VALUE) {
                drainEach(iterator, elementConsumer);
            } else {
                long remaining = count;

                while (remaining-- > 0 && iterator.hasNext()) {
                    elementConsumer.accept(iterator.next());
                }
            }

            onComplete.run();

            return;
        }

        final Logger logger = logger();
        final boolean debug = logger.isDebugEnabled();
        final long startTime = debug ? System.currentTimeMillis() : 0L;

        if (debug) {
            logger.debug("Start processing: sizeOfIterators=1, offset={}, count={}, readThreads=0, processThreads={}, queueSize={}", offset, count,
                    processThreads, queueSize);
        }

        try {
            runParallelForEach(skipAndLimit(iterator, offset, count), processThreads, elementConsumer, onComplete);
        } finally {
            if (debug) {
                logger.debug("Finished processing. Elapsed time: {} ms", System.currentTimeMillis() - startTime);
            }
        }
    }

    /**
     * Shared implementation for the collection-of-iterators {@code forEach} overloads. Kept private so that the
     * public entry points do not have to route through one another.
     *
     * @param <T> the element type.
     * @param <E> the exception type the element consumer may throw.
     * @param <E2> the exception type the completion action may throw.
     * @param iterators the iterators to read from; {@code null} or empty processes nothing. {@code null} elements
     *        are skipped.
     * @param offset the number of elements to skip across the combined sequence.
     * @param count the maximum number of elements to process after the offset.
     * @param readThreads the number of reader threads; 0 reads directly on the calling thread or processing workers.
     * @param processThreads the number of worker threads; 0 processes on the calling thread.
     * @param queueSize the size of the buffer between reading and processing; only consulted when
     *        {@code readThreads > 0}, and 0 lets the implementation pick a size.
     * @param elementConsumer the action to run for each selected element.
     * @param onComplete the action to run once every element has been processed.
     * @throws IllegalArgumentException if any numeric argument is negative, or either action is {@code null}.
     * @throws UncheckedInterruptedException if an interruption propagates while the calling thread awaits asynchronously read elements or parallel processing; its interrupt status is restored.
     * @throws E if {@code elementConsumer} throws while processing a selected element; worker-thread failures propagate unchanged.
     * @throws E2 if {@code onComplete} throws after iteration completes successfully.
     */
    private static <T, E extends Exception, E2 extends Exception> void doForEach(final Collection<? extends Iterator<? extends T>> iterators, final long offset,
            final long count, final int readThreads, final int processThreads, final int queueSize, final Throwables.Consumer<? super T, E> elementConsumer,
            final Throwables.Runnable<E2> onComplete) throws IllegalArgumentException, UncheckedInterruptedException, E, E2 {
        N.checkArgument(offset >= 0 && count >= 0, "'offset'=%s and 'count'=%s cannot be negative", offset, count);
        N.checkArgument(readThreads >= 0 && processThreads >= 0 && queueSize >= 0,
                "'readThreads'=%s, 'processThreads'=%s and 'queueSize'=%s cannot be negative", readThreads, processThreads, queueSize);
        N.checkArgNotNull(elementConsumer, cs.elementConsumer);
        N.checkArgNotNull(onComplete, cs.onComplete);

        if (iterators == null || count == 0) {
            onComplete.run();
            return;
        }

        if (readThreads == 0 && processThreads == 0) {
            // Sequential traversal needs no concatenation or slicing adapters.
            final Logger logger = logger();
            final boolean debug = logger.isDebugEnabled();
            final long startTime = debug ? System.currentTimeMillis() : 0L;

            if (debug) {
                logger.debug("Start processing: sizeOfIterators={}, offset={}, count={}, readThreads=0, processThreads=0, queueSize={}", iterators.size(),
                        offset, count, queueSize);
            }

            try {
                long toSkip = offset;
                long remaining = count;

                for (final Iterator<? extends T> cur : iterators) {
                    if (cur == null) {
                        continue;
                    }

                    if (toSkip > 0) {
                        toSkip -= advance(cur, toSkip);

                        if (toSkip > 0) {
                            continue;
                        }
                    }

                    if (remaining == Long.MAX_VALUE) {
                        drainEach(cur, elementConsumer);
                    } else {
                        while (remaining > 0 && cur.hasNext()) {
                            elementConsumer.accept(cur.next());
                            remaining--;
                        }

                        if (remaining == 0) {
                            break;
                        }
                    }
                }

                onComplete.run();
            } finally {
                if (debug) {
                    logger.debug("Finished processing. Elapsed time: {} ms", System.currentTimeMillis() - startTime);
                }
            }

            return;
        }

        if (readThreads == 0) {
            // Look ahead only to the first non-null source. The workers share this same cursor,
            // so a bounded slice never scans or reopens the collection to find unused sources.
            final ObjIterator<Iterator<? extends T>> sources = skipNulls(iterators.iterator());
            if (!sources.hasNext()) {
                onComplete.run();
                return;
            }

            doForEach(concatIteratorSources(sources), offset, count, processThreads, queueSize, elementConsumer, onComplete);
            return;
        }

        // Concurrent readers need the actual source count. A weakly consistent collection's
        // reported size may differ from the number of iterators it supplies.
        final List<Iterator<? extends T>> iters = new ArrayList<>();
        for (final Iterator<? extends T> source : iterators) {
            if (source != null) {
                iters.add(source);
            }
        }

        if (iters.isEmpty()) {
            onComplete.run();
            return;
        }

        final Logger logger = logger();
        final boolean debug = logger.isDebugEnabled();
        final long startTime = debug ? System.currentTimeMillis() : 0L;

        if (debug) {
            logger.debug("Start processing: sizeOfIterators={}, offset={}, count={}, readThreads={}, processThreads={}, queueSize={}", iters.size(), offset,
                    count, readThreads, processThreads, queueSize);
        }

        try (Stream<T> stream = queueSize == 0 ? Stream.parallelConcatIterators(iters, readThreads)
                : Stream.parallelConcatIterators(iters, readThreads, queueSize)) {
            // The stream is closed here, so callers of forEach should not receive a reminder to close it.
            final Iterator<? extends T> iteratorII = Stream.iteratorWithoutCloseWarning(stream.skip(offset).limit(count));

            if (processThreads == 0) {
                while (iteratorII.hasNext()) {
                    elementConsumer.accept(iteratorII.next());
                }

                onComplete.run();
            } else {
                runParallelForEach(iteratorII, processThreads, elementConsumer, onComplete);
            }
        } finally {
            if (debug) {
                logger.debug("Finished processing. Elapsed time: {} ms", System.currentTimeMillis() - startTime);
            }
        }
    }

    private static <T, E extends Exception, E2 extends Exception> void runParallelForEach(final Iterator<? extends T> iteratorII, final int processThreads,
            final Throwables.Consumer<? super T, E> elementConsumer, final Throwables.Runnable<E2> onComplete) throws UncheckedInterruptedException, E2 {
        final CountDownLatch countDownLatch = new CountDownLatch(processThreads);
        // Workers check cancellation without locking. recordFailure serializes updates to the primary failure.
        final AtomicReference<Throwable> errorHolder = new AtomicReference<>();
        final ExecutorService executorService = Executors.newFixedThreadPool(processThreads, newForEachThreadFactory(System.identityHashCode(errorHolder)));

        try {
            // If execute() fails part-way - a rejected task, or OutOfMemoryError while creating a native
            // thread for a very large processThreads - the latch was sized for processThreads and can
            // never reach zero, so countDownLatch.await() below would block forever. Join on the pool
            // instead: publishing the failure first makes any worker that did start stop at its next
            // element, and waiting for them before unwinding keeps the finally block from closing the
            // stream while a worker is still reading it.
            try {
                for (int i = 0; i < processThreads; i++) {
                    executorService.execute(() -> {
                        try {
                            while (errorHolder.get() == null) {
                                final T element;

                                synchronized (iteratorII) {
                                    if (errorHolder.get() != null) {
                                        break;
                                    }

                                    if (iteratorII.hasNext()) {
                                        element = iteratorII.next();
                                    } else {
                                        break;
                                    }
                                }

                                elementConsumer.accept(element);
                            }
                        } catch (final Throwable e) {
                            recordFailure(errorHolder, e);
                        } finally {
                            countDownLatch.countDown();
                        }
                    });
                }
            } catch (final Throwable e) {
                recordFailure(errorHolder, e);

                executorService.shutdown();

                try {
                    executorService.awaitTermination(CANCELLATION_TIMEOUT_IN_MILLIS, TimeUnit.MILLISECONDS);
                } catch (final InterruptedException e2) {
                    Thread.currentThread().interrupt();
                }

                throw ExceptionUtil.sneakyThrow(errorHolder.get());
            }

            try {
                countDownLatch.await();
            } catch (final InterruptedException e) {
                // Publish cancellation before interrupting the workers. This stops workers
                // that finish (or ignore) their current consumer invocation from taking
                // another element, while shutdownNow wakes interruptible consumers.
                synchronized (errorHolder) {
                    final Throwable priorFailure = errorHolder.get();
                    errorHolder.set(e);

                    if (priorFailure != null && priorFailure != e) {
                        e.addSuppressed(priorFailure);
                    }
                }

                executorService.shutdownNow();

                try {
                    // Give the workers a bounded moment to notice the cancellation: the finally block
                    // below closes the stream they read from, and a worker still inside
                    // iteratorII.next() would then be reading a closed source. Bounded, because a
                    // consumer that ignores interruption must not be able to pin the caller here.
                    executorService.awaitTermination(CANCELLATION_TIMEOUT_IN_MILLIS, TimeUnit.MILLISECONDS);
                } catch (final InterruptedException e2) { // NOSONAR - re-asserted below by toRuntimeException(e, true)
                    Thread.currentThread().interrupt();
                }

                throw ExceptionUtil.toRuntimeException(e, true);
            }

            final Throwable failure = errorHolder.get();

            if (failure != null) {
                // Rethrow the worker's exception unchanged, so that the declared `throws E` holds on this
                // path exactly as it does on the caller-thread path above. Wrapping it in a
                // RuntimeException used to make `catch (SomeCheckedException e)` - which the compiler
                // still demands, because E is inferred from the consumer - silently stop matching as soon
                // as a caller set processThreads > 0. Errors and RuntimeExceptions pass through unchanged
                // either way.
                throw ExceptionUtil.sneakyThrow(failure);
            }

            // Runs on the calling thread, so it can simply throw E2 - no capture-and-wrap needed.
            onComplete.run();
        } finally {
            executorService.shutdown();
        }
    }

    /**
     * Immutable options for the {@link Iterators#forEach(Iterator, IterateOptions, Throwables.Consumer)}
     * and {@link Iterators#forEach(Collection, IterateOptions, Throwables.Consumer)} overloads.
     *
     * <p>This is the required way to configure multi-threaded {@code forEach} calls, and the recommended way to
     * configure sliced ones. The positional overloads such as
     * {@link Iterators#forEach(Collection, long, long, Throwables.Consumer)} cover {@code offset}/{@code count} only;
     * the thread and queue settings live here, named rather than identified by position.</p>
     *
     * <p>{@code offset} and {@code count} slice the combined element stream before processing.
     * {@code readThreads} reads the supplied iterators concurrently; it applies only to the
     * collection-of-iterators overloads and is ignored by the single-iterator overloads.
     * {@code processThreads} controls concurrent calls to the element consumer. With no dedicated readers,
     * processing workers also serialize source reads; both thread counts must be zero to keep reads on the calling thread.
     * {@code queueSize} sizes the hand-off buffer between the reader threads and the consumer, so it has no
     * effect unless {@code readThreads > 0}; {@code 0} asks the implementation to choose a size.</p>
     *
     * <p><b>Thread budget:</b> {@code processThreads} maps one-to-one onto platform threads created for the call
     * (daemon threads, named {@code Iterators-forEach-*}) and shut down before it returns, so keep it in the order
     * of the available cores rather than the number of elements. {@code readThreads} is handed to
     * {@link com.landawn.abacus.util.stream.Stream#parallelConcatIterators(Collection, int)}, which reads on the
     * library's shared pool. Those pool threads are daemon threads, so they never hold the JVM open; they do stay
     * alive for their keep-alive time (180 s) after the call, ready for the next caller. If the shared pool is
     * saturated the read runs on a private pool instead, which this call shuts down before it returns.</p>
     *
     * <p>All values default to "no slicing, caller-thread reading and processing": {@code offset = 0},
     * {@code count = Long.MAX_VALUE}, {@code readThreads = 0}, {@code processThreads = 0} and {@code queueSize = 0}.
     * None of them may be negative - {@code IterateOptions.builder()...build()} rejects a negative value rather than
     * deferring the failure to the {@code forEach} call.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> first = Arrays.asList("a", "b", "c");
     * List<String> second = Arrays.asList("d", "e", "f");
     * List<Iterator<String>> iterators = Arrays.asList(first.iterator(), second.iterator());
     *
     * Iterators.forEach(iterators,
     *     Iterators.IterateOptions.builder().offset(1).count(4).readThreads(2).processThreads(4).queueSize(50).build(),
     *     item -> System.out.println(item));
     * }</pre>
     *
     * @see Iterators#forEach(Iterator, IterateOptions, Throwables.Consumer)
     * @see Iterators#forEach(Iterator, IterateOptions, Throwables.Consumer, Throwables.Runnable)
     * @see Iterators#forEach(Collection, IterateOptions, Throwables.Consumer)
     * @see Iterators#forEach(Collection, IterateOptions, Throwables.Consumer, Throwables.Runnable)
     */
    @Builder
    @Value
    @Accessors(fluent = true)
    public static final class IterateOptions {

        /**
         * The default configuration: no slicing, caller-thread reading and processing - that is,
         * {@code offset = 0}, {@code count = Long.MAX_VALUE} and {@code readThreads = processThreads = queueSize = 0}.
         *
         * <p>This is the instance a {@code forEach} overload uses when it is passed a {@code null} {@code options},
         * and it is equal to {@code IterateOptions.builder().build()}. Being immutable, it is safe to share.</p>
         */
        public static final IterateOptions DEFAULT = IterateOptions.builder().build();

        /**
         * The number of leading elements to skip before processing. Must be non-negative; defaults to {@code 0}.
         */
        @Builder.Default
        private long offset = 0;

        /**
         * The maximum number of elements to process after skipping {@code offset}. Must be non-negative; defaults to {@link Long#MAX_VALUE}.
         */
        @Builder.Default
        private long count = Long.MAX_VALUE;

        /**
         * The number of background threads used to read elements from a collection of iterators (ignored by single-iterator {@code forEach} overloads).
         * When {@code 0}, no dedicated reader threads are started: reads happen on the caller thread if {@code processThreads == 0},
         * or serialized across the processing workers if {@code processThreads > 0}. Must not be negative; defaults to {@code 0}.
         */
        @Builder.Default
        private int readThreads = 0;

        /**
         * The number of worker threads used to invoke the element consumer. {@code 0} processes on the caller thread; defaults to {@code 0}.
         */
        @Builder.Default
        private int processThreads = 0;

        /**
         * The capacity of the bounded hand-off queue between reader and consumer threads (only used by collection-of-iterators {@code forEach} overloads when {@code readThreads > 0}).
         * {@code 0} selects the default size; must not be negative; defaults to {@code 0}.
         */
        @Builder.Default
        private int queueSize = 0;

        /**
         * Creates a validated instance. Declared explicitly so that {@code IterateOptions.builder()...build()}, which
         * Lombok routes through this constructor, rejects a negative setting at the point where it was supplied
         * instead of at the eventual {@code forEach} call.
         *
         * @param offset the number of elements to skip; must not be negative.
         * @param count the maximum number of elements to process after the offset; must not be negative.
         * @param readThreads the number of reader threads; must not be negative.
         * @param processThreads the number of element-consumer threads; must not be negative.
         * @param queueSize the size of the reader/consumer hand-off buffer; must not be negative.
         * @throws IllegalArgumentException if any argument is negative.
         */
        IterateOptions(final long offset, final long count, final int readThreads, final int processThreads, final int queueSize)
                throws IllegalArgumentException {
            N.checkArgNotNegative(offset, cs.offset);
            N.checkArgNotNegative(count, cs.count);
            N.checkArgNotNegative(readThreads, cs.readThreads);
            N.checkArgNotNegative(processThreads, cs.processThreads);
            N.checkArgNotNegative(queueSize, cs.queueSize);

            this.offset = offset;
            this.count = count;
            this.readThreads = readThreads;
            this.processThreads = processThreads;
            this.queueSize = queueSize;
        }
    }
}
