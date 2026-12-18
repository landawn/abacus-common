package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.AbstractList;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Random;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiPredicate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.util.Array;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.Duration;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.Fn;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.MutableBoolean;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.ObjIterator;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.PermutationIterator;
import com.landawn.abacus.util.Profiler;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.Throwables;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.function.BiFunction;
import com.landawn.abacus.util.function.Consumer;
import com.landawn.abacus.util.function.Function;
import com.landawn.abacus.util.function.Predicate;
import com.landawn.abacus.util.function.Supplier;
import com.landawn.abacus.util.function.ToIntFunction;
import com.landawn.abacus.util.stream.Stream.WindowHandler;

/** Stream general contracts. */
public class StreamTest extends StreamTestSupport {

    @Test
    public void delegatedAliasesCloseOnceAndPreserveValidationFailures() {
        final List<Consumer<Stream<Integer>>> invalidCalls = List.of(s -> s.countBy(null), s -> s.countByToEntry(null), s -> s.countByToEntry(x -> x, null),
                s -> s.distinct(null), s -> s.peek(null), s -> s.peekFirst(null), s -> s.peekLast(null), s -> s.toImmutableMap(null, x -> x),
                s -> s.toImmutableMap(x -> x, x -> x, null), s -> s.reduce(0, null));

        for (final Consumer<Stream<Integer>> call : invalidCalls) {
            for (final Stream<Integer> input : List.of(Stream.of(1, 2), Stream.range(1, 3), Stream.of(1, 2).parallel(2), Stream.range(1, 3).parallel(2))) {
                final IllegalStateException closeFailure = new IllegalStateException("close");
                final AtomicInteger closes = new AtomicInteger();
                final Stream<Integer> source = input.onClose(() -> {
                    closes.incrementAndGet();
                    throw closeFailure;
                });

                final IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, () -> call.accept(source));
                assertArrayEquals(new Throwable[] { closeFailure }, failure.getSuppressed());
                assertThrows(IllegalStateException.class, () -> call.accept(source));
                assertEquals(1, closes.get());
            }
        }
    }

    @Test
    public void nullSkippingFlatMapRetainsNullsFromTheLastMappingOnly() {
        final List<Integer> intermediate = new ArrayList<>();
        final List<Integer> result = Stream.of(null, 0, 1, 2).flatmapIfNotNull(n -> n == 0 ? null : Arrays.asList(null, n), n -> {
            intermediate.add(n);
            return n == 1 ? null : Arrays.asList(n, null);
        }).toList();

        assertEquals(List.of(1, 2), intermediate);
        assertEquals(Arrays.asList(2, null), result);
    }

    @Test
    public void defaultValueIsOneElementEvenWhenNullOrAnArray() {
        final String[] fallback = { "a", "b" };

        assertSame(fallback, Stream.<String[]> empty().defaultIfEmpty(fallback).first().get());
        assertEquals(Collections.singletonList(null), Stream.<String> of(Collections.emptyIterator()).defaultIfEmpty((String) null).toList());
        assertEquals(List.of("present"), Stream.just("present").defaultIfEmpty((String) null).toList());
    }

    @Test
    public void test_02() {
        N.println(0 - Long.MIN_VALUE);
        N.println(-1 - Long.MIN_VALUE);
        N.println(Long.MAX_VALUE);
        N.println(Long.MAX_VALUE * 1D + 10);
        N.println(Double.MAX_VALUE - Long.MAX_VALUE);
        assertFalse((double) Long.MAX_VALUE + 2 - Long.MAX_VALUE > 0);

        assertEquals(Integer.MAX_VALUE, ((int) (Integer.MAX_VALUE + 0.9999999999999999999D)));
        assertEquals(Long.MAX_VALUE, ((long) (Long.MAX_VALUE + 0.999999999999999D)));

        N.println(Integer.MAX_VALUE - Integer.MIN_VALUE);
        N.println(Integer.MAX_VALUE * 1L - Integer.MIN_VALUE);

        double d = 100;
        for (int i = 0; i < 100; i++) {
            N.println(d--);
        }

        N.println(Long.MAX_VALUE - Long.MIN_VALUE);
        N.println(Long.MAX_VALUE);
        N.println(Long.MIN_VALUE);
        assertEquals(Long.MAX_VALUE, (long) ((Long.MAX_VALUE * 1D - Long.MIN_VALUE) + Long.MIN_VALUE));
        N.println(String.format("%s", Long.MAX_VALUE * 1D - Long.MIN_VALUE));
        assertTrue(N.equals(new int[] { 1, 2, 3, 4, 5 }, IntStream.range(1, 6).toArray()));
        assertTrue(N.equals(new int[] { 1, 2, 3, 4, 5 }, IntStream.rangeClosed(1, 5).toArray()));
        assertTrue(N.equals(new int[] { 1, 3, 5 }, IntStream.range(1, 6, 2).toArray()));
        assertTrue(N.equals(new int[] { 1, 3, 5 }, IntStream.rangeClosed(1, 5, 2).toArray()));
        assertTrue(N.equals(new int[] { 1, 1, 1 }, IntStream.repeat(1, 3).toArray()));

        assertTrue(N.equals(Integer.MAX_VALUE, IntStream.range(0, Integer.MAX_VALUE).count()));
        assertTrue(N.equals(Integer.MAX_VALUE + 1L, IntStream.rangeClosed(0, Integer.MAX_VALUE).count()));
        assertTrue(N.equals(Integer.MAX_VALUE, IntStream.repeat(0, Integer.MAX_VALUE).count()));
    }

    @Test
    public void test_03() {
        assertEquals(Character.MAX_VALUE, CharStream.range(Character.MIN_VALUE, Character.MAX_VALUE).count());
        assertEquals(Character.MAX_VALUE + 1, CharStream.rangeClosed(Character.MIN_VALUE, Character.MAX_VALUE).count());

        assertEquals(Byte.MAX_VALUE * 2 + 1, ByteStream.range(Byte.MIN_VALUE, Byte.MAX_VALUE).count());
        assertEquals(Byte.MAX_VALUE * 2 + 2, ByteStream.rangeClosed(Byte.MIN_VALUE, Byte.MAX_VALUE).count());

        assertEquals(Short.MAX_VALUE * 2 + 1, ShortStream.range(Short.MIN_VALUE, Short.MAX_VALUE).count());
        assertEquals(Short.MAX_VALUE * 2 + 2, ShortStream.rangeClosed(Short.MIN_VALUE, Short.MAX_VALUE).count());

        assertEquals(Character.MAX_VALUE, Array.range(Character.MIN_VALUE, Character.MAX_VALUE).length);
        assertEquals(Character.MAX_VALUE + 1, Array.rangeClosed(Character.MIN_VALUE, Character.MAX_VALUE).length);

        assertEquals(Byte.MAX_VALUE * 2 + 1, Array.range(Byte.MIN_VALUE, Byte.MAX_VALUE).length);
        assertEquals(Byte.MAX_VALUE * 2 + 2, Array.rangeClosed(Byte.MIN_VALUE, Byte.MAX_VALUE).length);

        assertEquals(Short.MAX_VALUE * 2 + 1, Array.range(Short.MIN_VALUE, Short.MAX_VALUE).length);
        assertEquals(Short.MAX_VALUE * 2 + 2, Array.rangeClosed(Short.MIN_VALUE, Short.MAX_VALUE).length);
    }

    @Test
    public void test_04() {
        Iterator<List<String>> iter = PermutationIterator.of(N.toList("a"));
        while (iter.hasNext()) {
            N.println(iter.next());
        }

        N.println("=========================================================");

        iter = PermutationIterator.of(N.toList("a", "b"));
        while (iter.hasNext()) {
            N.println(iter.next());
        }

        N.println("=========================================================");

        iter = PermutationIterator.of(N.toList("a", "a"));
        while (iter.hasNext()) {
            N.println(iter.next());
        }

        N.println("=========================================================");

        iter = PermutationIterator.of(N.toList("a", "b", "c"));
        while (iter.hasNext()) {
            N.println(iter.next());
        }

        N.println("=========================================================");

        iter = PermutationIterator.of(N.toList("a", "b", "a"));
        while (iter.hasNext()) {
            N.println(iter.next());
        }

        N.println("=========================================================");

        iter = PermutationIterator.of(new ArrayList<String>());
        while (iter.hasNext()) {
            N.println(iter.next());
        }

        N.println("XXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXX");

        iter = PermutationIterator.ordered(N.toList("a"));
        while (iter.hasNext()) {
            N.println(iter.next());
        }

        N.println("=========================================================");

        iter = PermutationIterator.ordered(N.toList("a", "b"));
        while (iter.hasNext()) {
            N.println(iter.next());
        }

        N.println("=========================================================");

        iter = PermutationIterator.ordered(N.toList("a", "a"));
        while (iter.hasNext()) {
            N.println(iter.next());
        }

        N.println("=========================================================");

        iter = PermutationIterator.ordered(N.toList("a", "b", "c"));
        while (iter.hasNext()) {
            N.println(iter.next());
        }

        N.println("=========================================================");

        iter = PermutationIterator.ordered(N.toList("a", "b", "a"));
        while (iter.hasNext()) {
            N.println(iter.next());
        }

        N.println("=========================================================");

        iter = PermutationIterator.ordered(new ArrayList<String>());
        while (iter.hasNext()) {
            N.println(iter.next());
        }

        N.println("XXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXX");

        iter = PermutationIterator.of(N.toList("1", "2", "2", "1"));
        while (iter.hasNext()) {
            N.println(iter.next());
        }

        N.println("=========================================================");

        iter = PermutationIterator.ordered(N.toList("a", "b", "c"));
        while (iter.hasNext()) {
            N.println(iter.next());
        }

        N.println("=========================================================");

        iter = PermutationIterator.ordered(N.toList("1", "2", "2", "1"));
        while (iter.hasNext()) {
            N.println(iter.next());
        }

        N.println("=========================================================");

        iter = PermutationIterator.ordered(N.toList("a", "b", "a"));
        while (iter.hasNext()) {
            N.println(iter.next());
        }

        N.println("=========================================================");

        final Consumer<? super List<Character>> consumer = N::println;

        CharStream.rangeClosed('a', 'e').boxed().permutations().forEach(consumer);
        assertNotNull(consumer);
    }

    // append

    @Test
    public void testStreamCreatedAfterAppend() {
        assertEquals(5, Stream.of(1, 2, 3).append(4, 5).count());
        assertEquals(4, Stream.of(1, 2, 3).append(4, 5).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3).append(4, 5).toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4, 5 }, Stream.of(1, 2, 3).append(4, 5).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3).append(4, 5).toList());
        assertEquals(N.toList(2, 3, 4, 5), Stream.of(1, 2, 3).append(4, 5).skip(1).toList());
        assertEquals(5, Stream.of(1, 2, 3).map(e -> e).append(4, 5).count());
        assertEquals(4, Stream.of(1, 2, 3).map(e -> e).append(4, 5).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3).map(e -> e).append(4, 5).toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4, 5 }, Stream.of(1, 2, 3).map(e -> e).append(4, 5).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3).map(e -> e).append(4, 5).toList());
        assertEquals(N.toList(2, 3, 4, 5), Stream.of(1, 2, 3).map(e -> e).append(4, 5).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterAppendCollection() {
        assertEquals(5, Stream.of(1, 2, 3).append(Arrays.asList(4, 5)).count());
        assertEquals(4, Stream.of(1, 2, 3).append(Arrays.asList(4, 5)).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3).append(Arrays.asList(4, 5)).toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4, 5 }, Stream.of(1, 2, 3).append(Arrays.asList(4, 5)).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3).append(Arrays.asList(4, 5)).toList());
        assertEquals(N.toList(2, 3, 4, 5), Stream.of(1, 2, 3).append(Arrays.asList(4, 5)).skip(1).toList());
        assertEquals(5, Stream.of(1, 2, 3).map(e -> e).append(Arrays.asList(4, 5)).count());
        assertEquals(4, Stream.of(1, 2, 3).map(e -> e).append(Arrays.asList(4, 5)).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3).map(e -> e).append(Arrays.asList(4, 5)).toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4, 5 }, Stream.of(1, 2, 3).map(e -> e).append(Arrays.asList(4, 5)).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3).map(e -> e).append(Arrays.asList(4, 5)).toList());
        assertEquals(N.toList(2, 3, 4, 5), Stream.of(1, 2, 3).map(e -> e).append(Arrays.asList(4, 5)).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterAppendVarargs() {
        assertEquals(5, Stream.of(1, 2, 3).append(4, 5).count());
        assertEquals(3, Stream.of(1, 2, 3).append(4, 5).skip(2).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3).append(4, 5).toArray());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3).append(4, 5).skip(2).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3).append(4, 5).toList());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3).append(4, 5).skip(2).toList());
        assertEquals(5, Stream.of(1, 2, 3).map(e -> e).append(4, 5).count());
        assertEquals(3, Stream.of(1, 2, 3).map(e -> e).append(4, 5).skip(2).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3).map(e -> e).append(4, 5).toArray());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3).map(e -> e).append(4, 5).skip(2).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3).map(e -> e).append(4, 5).toList());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3).map(e -> e).append(4, 5).skip(2).toList());
    }

    // appendIfEmpty

    @Test
    public void testStreamCreatedAfterAppendIfEmpty() {
        assertEquals(3, Stream.<Integer> empty().appendIfEmpty(1, 2, 3).count());
        assertEquals(2, Stream.<Integer> empty().appendIfEmpty(1, 2, 3).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3 }, Stream.<Integer> empty().appendIfEmpty(1, 2, 3).toArray());
        assertArrayEquals(new Integer[] { 2, 3 }, Stream.<Integer> empty().appendIfEmpty(1, 2, 3).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3), Stream.<Integer> empty().appendIfEmpty(1, 2, 3).toList());
        assertEquals(N.toList(2, 3), Stream.<Integer> empty().appendIfEmpty(1, 2, 3).skip(1).toList());
        assertEquals(3, Stream.<Integer> empty().map(e -> e).appendIfEmpty(1, 2, 3).count());
        assertEquals(2, Stream.<Integer> empty().map(e -> e).appendIfEmpty(1, 2, 3).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3 }, Stream.<Integer> empty().map(e -> e).appendIfEmpty(1, 2, 3).toArray());
        assertArrayEquals(new Integer[] { 2, 3 }, Stream.<Integer> empty().map(e -> e).appendIfEmpty(1, 2, 3).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3), Stream.<Integer> empty().map(e -> e).appendIfEmpty(1, 2, 3).toList());
        assertEquals(N.toList(2, 3), Stream.<Integer> empty().map(e -> e).appendIfEmpty(1, 2, 3).skip(1).toList());

        assertEquals(2, Stream.of(4, 5).appendIfEmpty(1, 2, 3).count());
        assertEquals(1, Stream.of(4, 5).appendIfEmpty(1, 2, 3).skip(1).count());
        assertArrayEquals(new Integer[] { 4, 5 }, Stream.of(4, 5).appendIfEmpty(1, 2, 3).toArray());
        assertArrayEquals(new Integer[] { 5 }, Stream.of(4, 5).appendIfEmpty(1, 2, 3).skip(1).toArray());
        assertEquals(N.toList(4, 5), Stream.of(4, 5).appendIfEmpty(1, 2, 3).toList());
        assertEquals(N.toList(5), Stream.of(4, 5).appendIfEmpty(1, 2, 3).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterAppendIfEmptyCollection() {
        assertEquals(3, Stream.<Integer> empty().appendIfEmpty(Arrays.asList(1, 2, 3)).count());
        assertEquals(2, Stream.<Integer> empty().appendIfEmpty(Arrays.asList(1, 2, 3)).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3 }, Stream.<Integer> empty().appendIfEmpty(Arrays.asList(1, 2, 3)).toArray());
        assertArrayEquals(new Integer[] { 2, 3 }, Stream.<Integer> empty().appendIfEmpty(Arrays.asList(1, 2, 3)).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3), Stream.<Integer> empty().appendIfEmpty(Arrays.asList(1, 2, 3)).toList());
        assertEquals(N.toList(2, 3), Stream.<Integer> empty().appendIfEmpty(Arrays.asList(1, 2, 3)).skip(1).toList());
        assertEquals(3, Stream.<Integer> empty().map(e -> e).appendIfEmpty(Arrays.asList(1, 2, 3)).count());
        assertEquals(2, Stream.<Integer> empty().map(e -> e).appendIfEmpty(Arrays.asList(1, 2, 3)).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3 }, Stream.<Integer> empty().map(e -> e).appendIfEmpty(Arrays.asList(1, 2, 3)).toArray());
        assertArrayEquals(new Integer[] { 2, 3 }, Stream.<Integer> empty().map(e -> e).appendIfEmpty(Arrays.asList(1, 2, 3)).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3), Stream.<Integer> empty().map(e -> e).appendIfEmpty(Arrays.asList(1, 2, 3)).toList());
        assertEquals(N.toList(2, 3), Stream.<Integer> empty().map(e -> e).appendIfEmpty(Arrays.asList(1, 2, 3)).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterAppendIfEmptyVarargs() {
        assertEquals(3, Stream.of(1, 2, 3).appendIfEmpty(4, 5).count());
        assertEquals(2, Stream.of(1, 2, 3).appendIfEmpty(4, 5).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3 }, Stream.of(1, 2, 3).appendIfEmpty(4, 5).toArray());
        assertArrayEquals(new Integer[] { 2, 3 }, Stream.of(1, 2, 3).appendIfEmpty(4, 5).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3), Stream.of(1, 2, 3).appendIfEmpty(4, 5).toList());
        assertEquals(N.toList(2, 3), Stream.of(1, 2, 3).appendIfEmpty(4, 5).skip(1).toList());

        assertEquals(2, Stream.<Integer> empty().appendIfEmpty(4, 5).count());
        assertEquals(1, Stream.<Integer> empty().appendIfEmpty(4, 5).skip(1).count());
        assertArrayEquals(new Integer[] { 4, 5 }, Stream.<Integer> empty().appendIfEmpty(4, 5).toArray());
        assertArrayEquals(new Integer[] { 5 }, Stream.<Integer> empty().appendIfEmpty(4, 5).skip(1).toArray());
        assertEquals(N.toList(4, 5), Stream.<Integer> empty().appendIfEmpty(4, 5).toList());
        assertEquals(N.toList(5), Stream.<Integer> empty().appendIfEmpty(4, 5).skip(1).toList());
    }

    @Test
    public void test_ArrayDeque() {
        assertDoesNotThrow(() -> {
            final ArrayDeque<Integer> queue = new ArrayDeque<>(10);

            for (int i = 0; i < 16; i++) {
                if (queue.size() > 10) {
                    queue.removeFirst();
                }

                queue.add(i);
                N.println(queue);
            }
        });
    }

    // buffered

    @Test
    public void testStreamCreatedAfterBuffered() {
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).buffered().count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).buffered().skip(2).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).buffered().toArray());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).buffered().skip(2).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).buffered().toList());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).buffered().skip(2).toList());
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).buffered().count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).map(e -> e).buffered().skip(2).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).buffered().toArray());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).buffered().skip(2).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).buffered().toList());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).buffered().skip(2).toList());
    }

    @Test
    public void testStreamCreatedAfterBufferedWithQueue() {
        BlockingQueue<Integer> queue = new ArrayBlockingQueue<>(10);
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).buffered(queue).count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).buffered(queue).skip(2).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).buffered(queue).toArray());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).buffered(queue).skip(2).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).buffered(queue).toList());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).buffered(queue).skip(2).toList());
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).buffered(queue).count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).map(e -> e).buffered(queue).skip(2).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).buffered(queue).toArray());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).buffered(queue).skip(2).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).buffered(queue).toList());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).buffered(queue).skip(2).toList());
    }

    @Test
    public void testStreamCreatedAfterBufferedWithSize() {
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).buffered(10).count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).buffered(10).skip(2).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).buffered(10).toArray());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).buffered(10).skip(2).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).buffered(10).toList());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).buffered(10).skip(2).toList());
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).buffered(10).count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).map(e -> e).buffered(10).skip(2).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).buffered(10).toArray());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).buffered(10).skip(2).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).buffered(10).toList());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).buffered(10).skip(2).toList());
    }

    @Test
    public void testcallAsync() throws Exception {
        com.landawn.abacus.util.ContinuableFuture<Integer> future = Stream.of(1, 2, 3).callAsync(s -> s.reduce(0, Integer::sum));
        assertEquals(Integer.valueOf(6), future.get());
    }

    @Test
    public void testComplexNestedOperations() {
        List<String> result = createStream(Arrays.asList(1, 2, 3, 4, 5)).flatMap(n -> createStream(n, n * 10))
                .filter(n -> n % 2 == 0)
                .map(n -> "Value: " + n)
                .distinct()
                .sorted()
                .toList();

        assertEquals(Arrays.asList("Value: 10", "Value: 2", "Value: 20", "Value: 30", "Value: 4", "Value: 40", "Value: 50"), result);
    }

    @Test
    public void testComplexStreamOperations() {
        List<String> result = Stream.range(1, 10).filter(x -> x % 2 == 0).map(x -> "Number: " + x).toList();

        assertEquals(Arrays.asList("Number: 2", "Number: 4", "Number: 6", "Number: 8"), result);
    }

    @Test
    public void testComplexStreamPipeline() {
        List<String> result = Stream.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10).filter(n -> n % 2 == 0).map(n -> n * 2).sorted().limit(3).map(String::valueOf).toList();

        assertEquals(Arrays.asList("4", "8", "12"), result);
    }

    @Test
    public void testPerformance_LargeConcat() {
        List<Stream<Integer>> manyStreams = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            final int base = i * 10;
            manyStreams.add(Stream.range(base, base + 10));
        }

        long count = Stream.concat(manyStreams).count();
        assertEquals(1000, count);
    }

    @Test
    public void testStreamCreatedAfterCycled() {
        assertEquals(15, Stream.of(1, 2, 3).cycled().limit(15).count());
        assertEquals(14, Stream.of(1, 2, 3).cycled().limit(15).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 1, 2, 3, 1, 2, 3, 1 }, Stream.of(1, 2, 3).cycled().limit(10).toArray());
        assertArrayEquals(new Integer[] { 2, 3, 1, 2, 3, 1, 2, 3, 1 }, Stream.of(1, 2, 3).cycled().limit(10).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 1, 2, 3), Stream.of(1, 2, 3).cycled().limit(6).toList());
        assertEquals(N.toList(2, 3, 1, 2, 3), Stream.of(1, 2, 3).cycled().limit(6).skip(1).toList());
        assertEquals(15, Stream.of(1, 2, 3).map(e -> e).cycled().limit(15).count());
        assertEquals(14, Stream.of(1, 2, 3).map(e -> e).cycled().limit(15).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 1, 2, 3, 1, 2, 3, 1 }, Stream.of(1, 2, 3).map(e -> e).cycled().limit(10).toArray());
        assertArrayEquals(new Integer[] { 2, 3, 1, 2, 3, 1, 2, 3, 1 }, Stream.of(1, 2, 3).map(e -> e).cycled().limit(10).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 1, 2, 3), Stream.of(1, 2, 3).map(e -> e).cycled().limit(6).toList());
        assertEquals(N.toList(2, 3, 1, 2, 3), Stream.of(1, 2, 3).map(e -> e).cycled().limit(6).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterCycledWithRounds() {
        assertEquals(6, Stream.of(1, 2, 3).cycled(2).count());
        assertEquals(5, Stream.of(1, 2, 3).cycled(2).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 1, 2, 3 }, Stream.of(1, 2, 3).cycled(2).toArray());
        assertArrayEquals(new Integer[] { 2, 3, 1, 2, 3 }, Stream.of(1, 2, 3).cycled(2).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 1, 2, 3), Stream.of(1, 2, 3).cycled(2).toList());
        assertEquals(N.toList(2, 3, 1, 2, 3), Stream.of(1, 2, 3).cycled(2).skip(1).toList());
        assertEquals(6, Stream.of(1, 2, 3).map(e -> e).cycled(2).count());
        assertEquals(5, Stream.of(1, 2, 3).map(e -> e).cycled(2).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 1, 2, 3 }, Stream.of(1, 2, 3).map(e -> e).cycled(2).toArray());
        assertArrayEquals(new Integer[] { 2, 3, 1, 2, 3 }, Stream.of(1, 2, 3).map(e -> e).cycled(2).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 1, 2, 3), Stream.of(1, 2, 3).map(e -> e).cycled(2).toList());
        assertEquals(N.toList(2, 3, 1, 2, 3), Stream.of(1, 2, 3).map(e -> e).cycled(2).skip(1).toList());
    }

    @Test
    public void testDefaultIfEmpty() {
        List<Integer> result1 = Stream.<Integer> empty().defaultIfEmpty(() -> Stream.of(1, 2, 3)).toList();
        assertEquals(Arrays.asList(1, 2, 3), result1);

        List<Integer> result2 = Stream.of(1, 2).defaultIfEmpty(() -> Stream.of(3, 4)).toList();
        assertEquals(Arrays.asList(1, 2), result2);
    }

    @Test
    public void testStreamCreatedAfterDefaultIfEmpty() {
        assertEquals(1, Stream.<Integer> empty().defaultIfEmpty(99).count());
        assertEquals(0, Stream.<Integer> empty().defaultIfEmpty(99).skip(1).count());
        assertArrayEquals(new Integer[] { 99 }, Stream.<Integer> empty().defaultIfEmpty(99).toArray());
        assertArrayEquals(new Integer[] {}, Stream.<Integer> empty().defaultIfEmpty(99).skip(1).toArray());
        assertEquals(N.toList(99), Stream.<Integer> empty().defaultIfEmpty(99).toList());
        assertEquals(N.toList(), Stream.<Integer> empty().defaultIfEmpty(99).skip(1).toList());
        assertEquals(1, Stream.<Integer> empty().map(e -> e).defaultIfEmpty(99).count());
        assertEquals(0, Stream.<Integer> empty().map(e -> e).defaultIfEmpty(99).skip(1).count());
        assertArrayEquals(new Integer[] { 99 }, Stream.<Integer> empty().map(e -> e).defaultIfEmpty(99).toArray());
        assertArrayEquals(new Integer[] {}, Stream.<Integer> empty().map(e -> e).defaultIfEmpty(99).skip(1).toArray());
        assertEquals(N.toList(99), Stream.<Integer> empty().map(e -> e).defaultIfEmpty(99).toList());
        assertEquals(N.toList(), Stream.<Integer> empty().map(e -> e).defaultIfEmpty(99).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterDifference() {
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).difference(Arrays.asList(2, 3, 4)).count());
        assertEquals(1, Stream.of(1, 2, 3, 4, 5).difference(Arrays.asList(2, 3, 4)).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 5 }, Stream.of(1, 2, 3, 4, 5).difference(Arrays.asList(2, 3, 4)).toArray());
        assertArrayEquals(new Integer[] { 5 }, Stream.of(1, 2, 3, 4, 5).difference(Arrays.asList(2, 3, 4)).skip(1).toArray());
        assertEquals(N.toList(1, 5), Stream.of(1, 2, 3, 4, 5).difference(Arrays.asList(2, 3, 4)).toList());
        assertEquals(N.toList(5), Stream.of(1, 2, 3, 4, 5).difference(Arrays.asList(2, 3, 4)).skip(1).toList());
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).map(e -> e).difference(Arrays.asList(2, 3, 4)).count());
        assertEquals(1, Stream.of(1, 2, 3, 4, 5).map(e -> e).difference(Arrays.asList(2, 3, 4)).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).difference(Arrays.asList(2, 3, 4)).toArray());
        assertArrayEquals(new Integer[] { 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).difference(Arrays.asList(2, 3, 4)).skip(1).toArray());
        assertEquals(N.toList(1, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).difference(Arrays.asList(2, 3, 4)).toList());
        assertEquals(N.toList(5), Stream.of(1, 2, 3, 4, 5).map(e -> e).difference(Arrays.asList(2, 3, 4)).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterDistinct() {
        assertEquals(4, Stream.of(1, 2, 2, 3, 3, 4).distinct().count());
        assertEquals(3, Stream.of(1, 2, 2, 3, 3, 4).distinct().skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4 }, Stream.of(1, 2, 2, 3, 3, 4).distinct().toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4 }, Stream.of(1, 2, 2, 3, 3, 4).distinct().skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4), Stream.of(1, 2, 2, 3, 3, 4).distinct().toList());
        assertEquals(N.toList(2, 3, 4), Stream.of(1, 2, 2, 3, 3, 4).distinct().skip(1).toList());
        assertEquals(4, Stream.of(1, 2, 2, 3, 3, 4).map(e -> e).distinct().count());
        assertEquals(3, Stream.of(1, 2, 2, 3, 3, 4).map(e -> e).distinct().skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4 }, Stream.of(1, 2, 2, 3, 3, 4).map(e -> e).distinct().toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4 }, Stream.of(1, 2, 2, 3, 3, 4).map(e -> e).distinct().skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4), Stream.of(1, 2, 2, 3, 3, 4).map(e -> e).distinct().toList());
        assertEquals(N.toList(2, 3, 4), Stream.of(1, 2, 2, 3, 3, 4).map(e -> e).distinct().skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterDropWhile() {
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).dropWhile(i -> i < 3).count());
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).dropWhile(i -> i < 3).skip(1).count());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).dropWhile(i -> i < 3).toArray());
        assertArrayEquals(new Integer[] { 4, 5 }, Stream.of(1, 2, 3, 4, 5).dropWhile(i -> i < 3).skip(1).toArray());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).dropWhile(i -> i < 3).toList());
        assertEquals(N.toList(4, 5), Stream.of(1, 2, 3, 4, 5).dropWhile(i -> i < 3).skip(1).toList());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).map(e -> e).dropWhile(i -> i < 3).count());
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).map(e -> e).dropWhile(i -> i < 3).skip(1).count());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).dropWhile(i -> i < 3).toArray());
        assertArrayEquals(new Integer[] { 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).dropWhile(i -> i < 3).skip(1).toArray());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).dropWhile(i -> i < 3).toList());
        assertEquals(N.toList(4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).dropWhile(i -> i < 3).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterDropWhileWithAction() {
        List<Integer> dropped = new ArrayList<>();
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).dropWhile(i -> i < 3, dropped::add).count());
        dropped.clear();
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).dropWhile(i -> i < 3, dropped::add).skip(1).count());
        dropped.clear();
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).dropWhile(i -> i < 3, dropped::add).toArray());
        dropped.clear();
        assertArrayEquals(new Integer[] { 4, 5 }, Stream.of(1, 2, 3, 4, 5).dropWhile(i -> i < 3, dropped::add).skip(1).toArray());
        dropped.clear();
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).dropWhile(i -> i < 3, dropped::add).toList());
        dropped.clear();
        assertEquals(N.toList(4, 5), Stream.of(1, 2, 3, 4, 5).dropWhile(i -> i < 3, dropped::add).skip(1).toList());
        dropped.clear();
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).map(e -> e).dropWhile(i -> i < 3, dropped::add).count());
        dropped.clear();
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).map(e -> e).dropWhile(i -> i < 3, dropped::add).skip(1).count());
        dropped.clear();
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).dropWhile(i -> i < 3, dropped::add).toArray());
        dropped.clear();
        assertArrayEquals(new Integer[] { 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).dropWhile(i -> i < 3, dropped::add).skip(1).toArray());
        dropped.clear();
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).dropWhile(i -> i < 3, dropped::add).toList());
        dropped.clear();
        assertEquals(N.toList(4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).dropWhile(i -> i < 3, dropped::add).skip(1).toList());
    }

    @Test
    public void testExceptionPropagation() {
        Iterator<Integer> failingIterator = new Iterator<>() {
            private int count = 0;

            @Override
            public boolean hasNext() {
                if (count == 3) {
                    throw new RuntimeException("Iterator failed");
                }
                return count < 5;
            }

            @Override
            public Integer next() {
                return count++;
            }
        };

        Stream<Integer> stream = createStream(failingIterator);

        try {
            stream.toList();
            fail("Expected exception");
        } catch (RuntimeException e) {
            assertEquals("Iterator failed", e.getMessage());
        }
    }

    @Test
    public void testStreamCreatedAfterFilter() {
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).filter(i -> i > 2).count());
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).filter(i -> i > 2).skip(1).count());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).filter(i -> i > 2).toArray());
        assertArrayEquals(new Integer[] { 4, 5 }, Stream.of(1, 2, 3, 4, 5).filter(i -> i > 2).skip(1).toArray());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).filter(i -> i > 2).toList());
        assertEquals(N.toList(4, 5), Stream.of(1, 2, 3, 4, 5).filter(i -> i > 2).skip(1).toList());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).map(e -> e).filter(i -> i > 2).count());
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).map(e -> e).filter(i -> i > 2).skip(1).count());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).filter(i -> i > 2).toArray());
        assertArrayEquals(new Integer[] { 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).filter(i -> i > 2).skip(1).toArray());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).filter(i -> i > 2).toList());
        assertEquals(N.toList(4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).filter(i -> i > 2).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterFilterWithAction() {
        List<Integer> dropped = new ArrayList<>();
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).filter(i -> i > 2, dropped::add).count());
        dropped.clear();
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).filter(i -> i > 2, dropped::add).skip(1).count());
        dropped.clear();
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).filter(i -> i > 2, dropped::add).toArray());
        dropped.clear();
        assertArrayEquals(new Integer[] { 4, 5 }, Stream.of(1, 2, 3, 4, 5).filter(i -> i > 2, dropped::add).skip(1).toArray());
        dropped.clear();
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).filter(i -> i > 2, dropped::add).toList());
        dropped.clear();
        assertEquals(N.toList(4, 5), Stream.of(1, 2, 3, 4, 5).filter(i -> i > 2, dropped::add).skip(1).toList());
        dropped.clear();
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).map(e -> e).filter(i -> i > 2, dropped::add).count());
        dropped.clear();
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).map(e -> e).filter(i -> i > 2, dropped::add).skip(1).count());
        dropped.clear();
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).filter(i -> i > 2, dropped::add).toArray());
        dropped.clear();
        assertArrayEquals(new Integer[] { 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).filter(i -> i > 2, dropped::add).skip(1).toArray());
        dropped.clear();
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).filter(i -> i > 2, dropped::add).toList());
        dropped.clear();
        assertEquals(N.toList(4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).filter(i -> i > 2, dropped::add).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterFlatMap() {
        assertEquals(6, Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).flatMap(Stream::of).count());
        assertEquals(5, Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).flatMap(Stream::of).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5, 6 },
                Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).flatMap(Stream::of).toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4, 5, 6 },
                Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).flatMap(Stream::of).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5, 6), Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).flatMap(Stream::of).toList());
        assertEquals(N.toList(2, 3, 4, 5, 6), Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).flatMap(Stream::of).skip(1).toList());
        assertEquals(6, Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).map(e -> e).flatMap(Stream::of).count());
        assertEquals(5, Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).map(e -> e).flatMap(Stream::of).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5, 6 },
                Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).map(e -> e).flatMap(Stream::of).toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4, 5, 6 },
                Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).map(e -> e).flatMap(Stream::of).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5, 6),
                Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).map(e -> e).flatMap(Stream::of).toList());
        assertEquals(N.toList(2, 3, 4, 5, 6),
                Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).map(e -> e).flatMap(Stream::of).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterFlatmap() {
        assertEquals(6, Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).flatmap(Fn.identity()).count());
        assertEquals(5, Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).flatmap(Fn.identity()).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5, 6 },
                Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).flatmap(Fn.identity()).toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4, 5, 6 },
                Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).flatmap(Fn.identity()).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5, 6), Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).flatmap(Fn.identity()).toList());
        assertEquals(N.toList(2, 3, 4, 5, 6), Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).flatmap(Fn.identity()).skip(1).toList());
        assertEquals(6, Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).map(e -> e).flatmap(Fn.identity()).count());
        assertEquals(5, Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).map(e -> e).flatmap(Fn.identity()).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5, 6 },
                Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).map(e -> e).flatmap(Fn.identity()).toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4, 5, 6 },
                Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).map(e -> e).flatmap(Fn.identity()).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5, 6),
                Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).map(e -> e).flatmap(Fn.identity()).toList());
        assertEquals(N.toList(2, 3, 4, 5, 6),
                Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).map(e -> e).flatmap(Fn.identity()).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterFlatmapIfNotNull() {
        assertEquals(4, Stream.of(Arrays.asList(1, 2), null, Arrays.asList(3, 4)).flatmapIfNotNull(Fn.identity()).count());
        assertEquals(3, Stream.of(Arrays.asList(1, 2), null, Arrays.asList(3, 4)).flatmapIfNotNull(Fn.identity()).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4 }, Stream.of(Arrays.asList(1, 2), null, Arrays.asList(3, 4)).flatmapIfNotNull(Fn.identity()).toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4 },
                Stream.of(Arrays.asList(1, 2), null, Arrays.asList(3, 4)).flatmapIfNotNull(Fn.identity()).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4), Stream.of(Arrays.asList(1, 2), null, Arrays.asList(3, 4)).flatmapIfNotNull(Fn.identity()).toList());
        assertEquals(N.toList(2, 3, 4), Stream.of(Arrays.asList(1, 2), null, Arrays.asList(3, 4)).flatmapIfNotNull(Fn.identity()).skip(1).toList());
        assertEquals(4, Stream.of(Arrays.asList(1, 2), null, Arrays.asList(3, 4)).map(e -> e).flatmapIfNotNull(Fn.identity()).count());
        assertEquals(3, Stream.of(Arrays.asList(1, 2), null, Arrays.asList(3, 4)).map(e -> e).flatmapIfNotNull(Fn.identity()).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4 },
                Stream.of(Arrays.asList(1, 2), null, Arrays.asList(3, 4)).map(e -> e).flatmapIfNotNull(Fn.identity()).toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4 },
                Stream.of(Arrays.asList(1, 2), null, Arrays.asList(3, 4)).map(e -> e).flatmapIfNotNull(Fn.identity()).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4), Stream.of(Arrays.asList(1, 2), null, Arrays.asList(3, 4)).map(e -> e).flatmapIfNotNull(Fn.identity()).toList());
        assertEquals(N.toList(2, 3, 4), Stream.of(Arrays.asList(1, 2), null, Arrays.asList(3, 4)).map(e -> e).flatmapIfNotNull(Fn.identity()).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterFlatmapIfNotNull2() {
        assertEquals(8,
                Stream.of("a", null, "b").flatmapIfNotNull(s -> Arrays.asList(s, s + "1"), s -> Arrays.asList(s.toUpperCase(), s.toUpperCase() + "2")).count());
        assertEquals(7,
                Stream.of("a", null, "b")
                        .flatmapIfNotNull(s -> Arrays.asList(s, s + "1"), s -> Arrays.asList(s.toUpperCase(), s.toUpperCase() + "2"))
                        .skip(1)
                        .count());
        assertArrayEquals(new String[] { "A", "A2", "A1", "A12", "B", "B2", "B1", "B12" },
                Stream.of("a", null, "b")
                        .flatmapIfNotNull(s -> Arrays.asList(s, s + "1"), s -> Arrays.asList(s.toUpperCase(), s.toUpperCase() + "2"))
                        .toArray());
        assertArrayEquals(new String[] { "A2", "A1", "A12", "B", "B2", "B1", "B12" },
                Stream.of("a", null, "b")
                        .flatmapIfNotNull(s -> Arrays.asList(s, s + "1"), s -> Arrays.asList(s.toUpperCase(), s.toUpperCase() + "2"))
                        .skip(1)
                        .toArray());
        assertEquals(N.toList("A", "A2", "A1", "A12", "B", "B2", "B1", "B12"),
                Stream.of("a", null, "b")
                        .flatmapIfNotNull(s -> Arrays.asList(s, s + "1"), s -> Arrays.asList(s.toUpperCase(), s.toUpperCase() + "2"))
                        .toList());
        assertEquals(N.toList("A2", "A1", "A12", "B", "B2", "B1", "B12"),
                Stream.of("a", null, "b")
                        .flatmapIfNotNull(s -> Arrays.asList(s, s + "1"), s -> Arrays.asList(s.toUpperCase(), s.toUpperCase() + "2"))
                        .skip(1)
                        .toList());
        assertEquals(8,
                Stream.of("a", null, "b")
                        .map(e -> e)
                        .flatmapIfNotNull(s -> Arrays.asList(s, s + "1"), s -> Arrays.asList(s.toUpperCase(), s.toUpperCase() + "2"))
                        .count());
        assertEquals(7,
                Stream.of("a", null, "b")
                        .map(e -> e)
                        .flatmapIfNotNull(s -> Arrays.asList(s, s + "1"), s -> Arrays.asList(s.toUpperCase(), s.toUpperCase() + "2"))
                        .skip(1)
                        .count());
        assertArrayEquals(new String[] { "A", "A2", "A1", "A12", "B", "B2", "B1", "B12" },
                Stream.of("a", null, "b")
                        .map(e -> e)
                        .flatmapIfNotNull(s -> Arrays.asList(s, s + "1"), s -> Arrays.asList(s.toUpperCase(), s.toUpperCase() + "2"))
                        .toArray());
        assertArrayEquals(new String[] { "A2", "A1", "A12", "B", "B2", "B1", "B12" },
                Stream.of("a", null, "b")
                        .map(e -> e)
                        .flatmapIfNotNull(s -> Arrays.asList(s, s + "1"), s -> Arrays.asList(s.toUpperCase(), s.toUpperCase() + "2"))
                        .skip(1)
                        .toArray());
        assertEquals(N.toList("A", "A2", "A1", "A12", "B", "B2", "B1", "B12"),
                Stream.of("a", null, "b")
                        .map(e -> e)
                        .flatmapIfNotNull(s -> Arrays.asList(s, s + "1"), s -> Arrays.asList(s.toUpperCase(), s.toUpperCase() + "2"))
                        .toList());
        assertEquals(N.toList("A2", "A1", "A12", "B", "B2", "B1", "B12"),
                Stream.of("a", null, "b")
                        .map(e -> e)
                        .flatmapIfNotNull(s -> Arrays.asList(s, s + "1"), s -> Arrays.asList(s.toUpperCase(), s.toUpperCase() + "2"))
                        .skip(1)
                        .toList());
    }

    @Test
    public void testHasDuplicates() {
        assertTrue(Stream.of(1, 2, 2, 3).containsDuplicates());
        assertFalse(Stream.of(1, 2, 3).containsDuplicates());
        assertFalse(Stream.<Integer> empty().containsDuplicates());
    }

    // ifEmpty

    @Test
    public void testIfEmpty() {
        AtomicBoolean executed = new AtomicBoolean(false);
        Stream.empty().ifEmpty(() -> executed.set(true)).count();
        assertTrue(executed.get());
    }

    @Test
    public void testIfEmptyNonEmpty() {
        AtomicBoolean executed = new AtomicBoolean(false);
        Stream.of(1, 2, 3).ifEmpty(() -> executed.set(true)).count();
        assertFalse(executed.get());
    }

    @Test
    public void testStreamCreatedAfterIfEmpty() {
        AtomicBoolean flag = new AtomicBoolean(false);
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).ifEmpty(() -> flag.set(true)).count());
        assertFalse(flag.get());
        flag.set(false);
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).ifEmpty(() -> flag.set(true)).skip(1).count());
        assertFalse(flag.get());
        flag.set(false);
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).ifEmpty(() -> flag.set(true)).toArray());
        assertFalse(flag.get());
        flag.set(false);
        assertArrayEquals(new Integer[] { 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).ifEmpty(() -> flag.set(true)).skip(1).toArray());
        assertFalse(flag.get());
        flag.set(false);
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).ifEmpty(() -> flag.set(true)).toList());
        assertFalse(flag.get());
        flag.set(false);
        assertEquals(N.toList(2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).ifEmpty(() -> flag.set(true)).skip(1).toList());
        assertFalse(flag.get());
        flag.set(false);
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).ifEmpty(() -> flag.set(true)).count());
        assertFalse(flag.get());
        flag.set(false);
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).map(e -> e).ifEmpty(() -> flag.set(true)).skip(1).count());
        assertFalse(flag.get());
        flag.set(false);
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).ifEmpty(() -> flag.set(true)).toArray());
        assertFalse(flag.get());
        flag.set(false);
        assertArrayEquals(new Integer[] { 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).ifEmpty(() -> flag.set(true)).skip(1).toArray());
        assertFalse(flag.get());
        flag.set(false);
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).ifEmpty(() -> flag.set(true)).toList());
        assertFalse(flag.get());
        flag.set(false);
        assertEquals(N.toList(2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).ifEmpty(() -> flag.set(true)).skip(1).toList());
        assertFalse(flag.get());
    }

    @Test
    public void testIntegration_AllFactoryMethods() {

        assertEquals(0, Stream.empty().count());

        assertEquals(1, Stream.just("test").count());

        assertEquals(0, Stream.ofNullable(null).count());
        assertEquals(1, Stream.ofNullable("test").count());

        assertEquals(3, Stream.defer(() -> createStream(1, 2, 3)).count());

        assertEquals(3, createStream01(new Integer[] { 1, 2, 3 }).count());
        assertEquals(3, createStream(Arrays.asList(1, 2, 3)).count());
        assertEquals(3, createStream(Arrays.asList(1, 2, 3).iterator()).count());

        assertEquals(5, Stream.range(0, 5).count());
        assertEquals(6, Stream.rangeClosed(0, 5).count());

        assertEquals(10, Stream.repeat("X", 10).count());

        assertEquals(5, Stream.generate(() -> "Y").limit(5).count());

        assertEquals(5, Stream.iterate(1, x -> x + 1).limit(5).count());
    }

    @Test
    public void testStreamCreatedAfterIntersection() {
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).intersection(Arrays.asList(2, 3, 4, 6)).count());
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).intersection(Arrays.asList(2, 3, 4, 6)).skip(1).count());
        assertArrayEquals(new Integer[] { 2, 3, 4 }, Stream.of(1, 2, 3, 4, 5).intersection(Arrays.asList(2, 3, 4, 6)).toArray());
        assertArrayEquals(new Integer[] { 3, 4 }, Stream.of(1, 2, 3, 4, 5).intersection(Arrays.asList(2, 3, 4, 6)).skip(1).toArray());
        assertEquals(N.toList(2, 3, 4), Stream.of(1, 2, 3, 4, 5).intersection(Arrays.asList(2, 3, 4, 6)).toList());
        assertEquals(N.toList(3, 4), Stream.of(1, 2, 3, 4, 5).intersection(Arrays.asList(2, 3, 4, 6)).skip(1).toList());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).map(e -> e).intersection(Arrays.asList(2, 3, 4, 6)).count());
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).map(e -> e).intersection(Arrays.asList(2, 3, 4, 6)).skip(1).count());
        assertArrayEquals(new Integer[] { 2, 3, 4 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).intersection(Arrays.asList(2, 3, 4, 6)).toArray());
        assertArrayEquals(new Integer[] { 3, 4 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).intersection(Arrays.asList(2, 3, 4, 6)).skip(1).toArray());
        assertEquals(N.toList(2, 3, 4), Stream.of(1, 2, 3, 4, 5).map(e -> e).intersection(Arrays.asList(2, 3, 4, 6)).toList());
        assertEquals(N.toList(3, 4), Stream.of(1, 2, 3, 4, 5).map(e -> e).intersection(Arrays.asList(2, 3, 4, 6)).skip(1).toList());
    }

    @Test
    public void testIsParallel() {
        assertFalse(Stream.of(1, 2, 3).isParallel());
        assertTrue(Stream.of(1, 2, 3).parallel().isParallel());
    }

    @Test
    public void testBooleanSupplierIteratorsStayExhausted() {
        final AtomicInteger conditionCalls = new AtomicInteger();
        Iterator<Integer> iter = Stream.iterate(() -> conditionCalls.getAndIncrement() > 0, () -> 1).iterator();

        assertFalse(iter.hasNext());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(1, conditionCalls.get());

        conditionCalls.set(0);
        iter = Stream.iterate(1, () -> conditionCalls.getAndIncrement() > 0, value -> value + 1).iterator();

        assertFalse(iter.hasNext());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(1, conditionCalls.get());
    }

    // just

    @Test
    public void testJust() {
        Stream<String> stream = Stream.just("hello");
        assertEquals("hello", stream.first().get());
    }

    @Test
    public void testJust2() {
        Stream<String> stream = Stream.just("hello");
        assertEquals(Arrays.asList("hello"), stream.toList());
    }

    @Test
    public void testJust_NullElement() {
        Stream<String> stream = Stream.just(null);

        List<String> result = stream.toList();
        assertEquals(1, result.size());
        assertNull(result.get(0));
    }

    @Test
    public void testLargeDataHandling() {
        int size = 100000;

        long sum = Stream.range(0, size).mapToLong(i -> i).sum();

        long expectedSum = ((long) size * (size - 1)) / 2;
        assertEquals(expectedSum, sum);
    }

    @Test
    @Timeout(10)
    public void testLargeDataset_Performance() throws Exception {
        int size = 10000;
        List<Integer> data = new ArrayList<>();
        for (int i = 1; i <= size; i++) {
            data.add(i);
        }
        AtomicInteger mainCount = new AtomicInteger(0);
        AtomicInteger subscriberCount = new AtomicInteger(0);

        Stream.of(data.toArray(new Integer[0])).addSubscriber(s -> {
            s.forEach(x -> subscriberCount.incrementAndGet());
        }).forEach(x -> {
            mainCount.incrementAndGet();
            if (mainCount.get() == size) {
            }
        });
        assertEquals(size, mainCount.get());
        assertEquals(size, subscriberCount.get());
    }

    @Test
    public void test_lazyEvalation() throws Exception {
        final MutableBoolean moved = MutableBoolean.of(false);

        Stream<String> s = Stream.of("a", "b", "c", "d").peek(Fn.println()).peek(it -> {
            new RuntimeException("Testing lazy evaluation").printStackTrace();
            moved.setTrue();
        })
                .parallel()
                .map(it -> it + "111")
                .buffered()
                .shuffled()
                .sorted()
                .rotated(2)
                .filter(Fn.alwaysTrue())
                .flatMap(Stream::of)
                .takeWhile(Fn.alwaysTrue())
                .dropWhile(Fn.alwaysFalse())
                .sequential()
                .map(it -> it + "111")
                .buffered()
                .shuffled()
                .sorted()
                .rotated(2)
                .filter(Fn.alwaysTrue())
                .flatMap(Stream::of)
                .takeWhile(Fn.alwaysTrue())
                .dropWhile(Fn.alwaysFalse());

        assertFalse(moved.value());

        s = s.filter(Fn.notNull());

        assertFalse(moved.value());

        s = s.buffered();

        assertFalse(moved.value());

        final ObjIterator<String> iter = s.iterator();

        assertFalse(moved.value());

        s.forEach(Fn.println());

        assertTrue(moved.value());

        assertFalse(iter.hasNext());

        moved.setFalse();
        final List<ByteStream> list = new ArrayList<>();

        for (int i = 0; i < 10; i++) {
            list.add(ByteStream.range((byte) 0, (byte) i).peek(it -> moved.setTrue()).peek(N::println));
        }

        ByteStream bs = ByteStream.merge(list, (a, b) -> a < b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND);

        bs = bs.filter(it -> it < 10);

        assertFalse(moved.value());

        final ByteIterator byteIter = bs.iterator();

        bs.forEach(N::println);

        assertFalse(byteIter.hasNext());

        moved.setFalse();

        final IntStream is = Stream.range(0, 10_000)
                .peek(it -> moved.setTrue())
                .parallel(128)
                .map(it -> it - 0)
                .map(it -> it + 0)
                .flatMap(Stream::of)
                .map(it -> it + 1)
                .map(it -> it - 1)
                .filter(it -> it >= 0)
                .buffered(1024)
                .peek(it -> {
                    if (it % 37 == 0) {
                        N.sleep(3);
                    }
                })
                .map(it -> it - 0)
                .map(it -> it + 0)
                .flatMap(Stream::of)
                .map(it -> it + 1)
                .sequential()
                .map(it -> it - 1)
                .filter(it -> it >= 0)
                .buffered(1024)
                .reverseSorted()
                .peek(it -> {
                    if (it % 79 == 0) {
                        N.sleep(3);
                    }
                })
                .map(it -> it - 0)
                .map(it -> it + 0)
                .flatMap(Stream::of)
                .map(it -> it + 1)
                .map(it -> it - 1)
                .filter(it -> it >= 0)
                .buffered(1024)
                .peek(it -> {
                    if (it % 137 == 0) {
                        N.sleep(3);
                    }
                })
                .map(it -> it - 0)
                .parallel(64)
                .map(it -> it + 0)
                .flatMap(Stream::of)
                .map(it -> it + 1)
                .map(it -> it - 1)
                .filter(it -> it >= 0)
                .buffered(137)
                .peek(it -> {
                    if (it % 537 == 0) {
                        N.sleep(3);
                    }
                })
                .mapToInt(ToIntFunction.UNBOX);

        assertFalse(moved.value());

        final IntIterator ii = is.iterator();

        assertFalse(moved.value());

        assertEquals(IntStream.range(0, 10_000).sum(), is.sum());

        assertFalse(ii.hasNext());
    }

    @Test
    public void testStreamCreatedAfterLimit() {
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).limit(3).count());
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).limit(3).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3 }, Stream.of(1, 2, 3, 4, 5).limit(3).toArray());
        assertArrayEquals(new Integer[] { 2, 3 }, Stream.of(1, 2, 3, 4, 5).limit(3).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3), Stream.of(1, 2, 3, 4, 5).limit(3).toList());
        assertEquals(N.toList(2, 3), Stream.of(1, 2, 3, 4, 5).limit(3).skip(1).toList());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).map(e -> e).limit(3).count());
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).map(e -> e).limit(3).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).limit(3).toArray());
        assertArrayEquals(new Integer[] { 2, 3 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).limit(3).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3), Stream.of(1, 2, 3, 4, 5).map(e -> e).limit(3).toList());
        assertEquals(N.toList(2, 3), Stream.of(1, 2, 3, 4, 5).map(e -> e).limit(3).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterFlattmap() {
        assertEquals(6, Stream.of(new Integer[] { 1, 2 }, new Integer[] { 3, 4 }, new Integer[] { 5, 6 }).flatMapArray(Fn.identity()).count());
        assertEquals(5, Stream.of(new Integer[] { 1, 2 }, new Integer[] { 3, 4 }, new Integer[] { 5, 6 }).flatMapArray(Fn.identity()).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5, 6 },
                Stream.of(new Integer[] { 1, 2 }, new Integer[] { 3, 4 }, new Integer[] { 5, 6 }).flatMapArray(Fn.identity()).toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4, 5, 6 },
                Stream.of(new Integer[] { 1, 2 }, new Integer[] { 3, 4 }, new Integer[] { 5, 6 }).flatMapArray(Fn.identity()).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5, 6),
                Stream.of(new Integer[] { 1, 2 }, new Integer[] { 3, 4 }, new Integer[] { 5, 6 }).flatMapArray(Fn.identity()).toList());
        assertEquals(N.toList(2, 3, 4, 5, 6),
                Stream.of(new Integer[] { 1, 2 }, new Integer[] { 3, 4 }, new Integer[] { 5, 6 }).flatMapArray(Fn.identity()).skip(1).toList());
        assertEquals(6, Stream.of(new Integer[] { 1, 2 }, new Integer[] { 3, 4 }, new Integer[] { 5, 6 }).map(e -> e).flatMapArray(Fn.identity()).count());
        assertEquals(5,
                Stream.of(new Integer[] { 1, 2 }, new Integer[] { 3, 4 }, new Integer[] { 5, 6 }).map(e -> e).flatMapArray(Fn.identity()).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5, 6 },
                Stream.of(new Integer[] { 1, 2 }, new Integer[] { 3, 4 }, new Integer[] { 5, 6 }).map(e -> e).flatMapArray(Fn.identity()).toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4, 5, 6 },
                Stream.of(new Integer[] { 1, 2 }, new Integer[] { 3, 4 }, new Integer[] { 5, 6 }).map(e -> e).flatMapArray(Fn.identity()).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5, 6),
                Stream.of(new Integer[] { 1, 2 }, new Integer[] { 3, 4 }, new Integer[] { 5, 6 }).map(e -> e).flatMapArray(Fn.identity()).toList());
        assertEquals(N.toList(2, 3, 4, 5, 6),
                Stream.of(new Integer[] { 1, 2 }, new Integer[] { 3, 4 }, new Integer[] { 5, 6 }).map(e -> e).flatMapArray(Fn.identity()).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterMap() {
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(x -> x * 2).count());
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).map(x -> x * 2).skip(1).count());
        assertArrayEquals(new Integer[] { 2, 4, 6, 8, 10 }, Stream.of(1, 2, 3, 4, 5).map(x -> x * 2).toArray());
        assertArrayEquals(new Integer[] { 4, 6, 8, 10 }, Stream.of(1, 2, 3, 4, 5).map(x -> x * 2).skip(1).toArray());
        assertEquals(N.toList(2, 4, 6, 8, 10), Stream.of(1, 2, 3, 4, 5).map(x -> x * 2).toList());
        assertEquals(N.toList(4, 6, 8, 10), Stream.of(1, 2, 3, 4, 5).map(x -> x * 2).skip(1).toList());
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).map(x -> x * 2).count());
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).map(e -> e).map(x -> x * 2).skip(1).count());
        assertArrayEquals(new Integer[] { 2, 4, 6, 8, 10 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).map(x -> x * 2).toArray());
        assertArrayEquals(new Integer[] { 4, 6, 8, 10 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).map(x -> x * 2).skip(1).toArray());
        assertEquals(N.toList(2, 4, 6, 8, 10), Stream.of(1, 2, 3, 4, 5).map(e -> e).map(x -> x * 2).toList());
        assertEquals(N.toList(4, 6, 8, 10), Stream.of(1, 2, 3, 4, 5).map(e -> e).map(x -> x * 2).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterMapFirst() {
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).mapFirst(x -> x * 10).count());
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).mapFirst(x -> x * 10).skip(1).count());
        assertArrayEquals(new Integer[] { 10, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).mapFirst(x -> x * 10).toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).mapFirst(x -> x * 10).skip(1).toArray());
        assertEquals(N.toList(10, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).mapFirst(x -> x * 10).toList());
        assertEquals(N.toList(2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).mapFirst(x -> x * 10).skip(1).toList());
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).mapFirst(x -> x * 10).count());
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).map(e -> e).mapFirst(x -> x * 10).skip(1).count());
        assertArrayEquals(new Integer[] { 10, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).mapFirst(x -> x * 10).toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).mapFirst(x -> x * 10).skip(1).toArray());
        assertEquals(N.toList(10, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).mapFirst(x -> x * 10).toList());
        assertEquals(N.toList(2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).mapFirst(x -> x * 10).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterMapFirstOrElse() {
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).mapFirstOrElse(x -> x * 10, x -> x * 2).count());
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).mapFirstOrElse(x -> x * 10, x -> x * 2).skip(1).count());
        assertArrayEquals(new Integer[] { 10, 4, 6, 8, 10 }, Stream.of(1, 2, 3, 4, 5).mapFirstOrElse(x -> x * 10, x -> x * 2).toArray());
        assertArrayEquals(new Integer[] { 4, 6, 8, 10 }, Stream.of(1, 2, 3, 4, 5).mapFirstOrElse(x -> x * 10, x -> x * 2).skip(1).toArray());
        assertEquals(N.toList(10, 4, 6, 8, 10), Stream.of(1, 2, 3, 4, 5).mapFirstOrElse(x -> x * 10, x -> x * 2).toList());
        assertEquals(N.toList(4, 6, 8, 10), Stream.of(1, 2, 3, 4, 5).mapFirstOrElse(x -> x * 10, x -> x * 2).skip(1).toList());
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).mapFirstOrElse(x -> x * 10, x -> x * 2).count());
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).map(e -> e).mapFirstOrElse(x -> x * 10, x -> x * 2).skip(1).count());
        assertArrayEquals(new Integer[] { 10, 4, 6, 8, 10 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).mapFirstOrElse(x -> x * 10, x -> x * 2).toArray());
        assertArrayEquals(new Integer[] { 4, 6, 8, 10 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).mapFirstOrElse(x -> x * 10, x -> x * 2).skip(1).toArray());
        assertEquals(N.toList(10, 4, 6, 8, 10), Stream.of(1, 2, 3, 4, 5).map(e -> e).mapFirstOrElse(x -> x * 10, x -> x * 2).toList());
        assertEquals(N.toList(4, 6, 8, 10), Stream.of(1, 2, 3, 4, 5).map(e -> e).mapFirstOrElse(x -> x * 10, x -> x * 2).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterMapIfNotNull() {
        assertEquals(3, Stream.of("a", null, "b", null, "c").mapIfNotNull(String::toUpperCase).count());
        assertEquals(2, Stream.of("a", null, "b", null, "c").mapIfNotNull(String::toUpperCase).skip(1).count());
        assertArrayEquals(new String[] { "A", "B", "C" }, Stream.of("a", null, "b", null, "c").mapIfNotNull(String::toUpperCase).toArray());
        assertArrayEquals(new String[] { "B", "C" }, Stream.of("a", null, "b", null, "c").mapIfNotNull(String::toUpperCase).skip(1).toArray());
        assertEquals(N.toList("A", "B", "C"), Stream.of("a", null, "b", null, "c").mapIfNotNull(String::toUpperCase).toList());
        assertEquals(N.toList("B", "C"), Stream.of("a", null, "b", null, "c").mapIfNotNull(String::toUpperCase).skip(1).toList());
        assertEquals(3, Stream.of("a", null, "b", null, "c").map(e -> e).mapIfNotNull(String::toUpperCase).count());
        assertEquals(2, Stream.of("a", null, "b", null, "c").map(e -> e).mapIfNotNull(String::toUpperCase).skip(1).count());
        assertArrayEquals(new String[] { "A", "B", "C" }, Stream.of("a", null, "b", null, "c").map(e -> e).mapIfNotNull(String::toUpperCase).toArray());
        assertArrayEquals(new String[] { "B", "C" }, Stream.of("a", null, "b", null, "c").map(e -> e).mapIfNotNull(String::toUpperCase).skip(1).toArray());
        assertEquals(N.toList("A", "B", "C"), Stream.of("a", null, "b", null, "c").map(e -> e).mapIfNotNull(String::toUpperCase).toList());
        assertEquals(N.toList("B", "C"), Stream.of("a", null, "b", null, "c").map(e -> e).mapIfNotNull(String::toUpperCase).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterMapLast() {
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).mapLast(x -> x * 10).count());
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).mapLast(x -> x * 10).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 50 }, Stream.of(1, 2, 3, 4, 5).mapLast(x -> x * 10).toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4, 50 }, Stream.of(1, 2, 3, 4, 5).mapLast(x -> x * 10).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 50), Stream.of(1, 2, 3, 4, 5).mapLast(x -> x * 10).toList());
        assertEquals(N.toList(2, 3, 4, 50), Stream.of(1, 2, 3, 4, 5).mapLast(x -> x * 10).skip(1).toList());
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).mapLast(x -> x * 10).count());
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).map(e -> e).mapLast(x -> x * 10).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 50 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).mapLast(x -> x * 10).toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4, 50 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).mapLast(x -> x * 10).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 50), Stream.of(1, 2, 3, 4, 5).map(e -> e).mapLast(x -> x * 10).toList());
        assertEquals(N.toList(2, 3, 4, 50), Stream.of(1, 2, 3, 4, 5).map(e -> e).mapLast(x -> x * 10).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterMapLastOrElse() {
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).mapLastOrElse(x -> x * 10, x -> x * 2).count());
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).mapLastOrElse(x -> x * 10, x -> x * 2).skip(1).count());
        assertArrayEquals(new Integer[] { 2, 4, 6, 8, 50 }, Stream.of(1, 2, 3, 4, 5).mapLastOrElse(x -> x * 10, x -> x * 2).toArray());
        assertArrayEquals(new Integer[] { 4, 6, 8, 50 }, Stream.of(1, 2, 3, 4, 5).mapLastOrElse(x -> x * 10, x -> x * 2).skip(1).toArray());
        assertEquals(N.toList(2, 4, 6, 8, 50), Stream.of(1, 2, 3, 4, 5).mapLastOrElse(x -> x * 10, x -> x * 2).toList());
        assertEquals(N.toList(4, 6, 8, 50), Stream.of(1, 2, 3, 4, 5).mapLastOrElse(x -> x * 10, x -> x * 2).skip(1).toList());
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).mapLastOrElse(x -> x * 10, x -> x * 2).count());
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).map(e -> e).mapLastOrElse(x -> x * 10, x -> x * 2).skip(1).count());
        assertArrayEquals(new Integer[] { 2, 4, 6, 8, 50 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).mapLastOrElse(x -> x * 10, x -> x * 2).toArray());
        assertArrayEquals(new Integer[] { 4, 6, 8, 50 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).mapLastOrElse(x -> x * 10, x -> x * 2).skip(1).toArray());
        assertEquals(N.toList(2, 4, 6, 8, 50), Stream.of(1, 2, 3, 4, 5).map(e -> e).mapLastOrElse(x -> x * 10, x -> x * 2).toList());
        assertEquals(N.toList(4, 6, 8, 50), Stream.of(1, 2, 3, 4, 5).map(e -> e).mapLastOrElse(x -> x * 10, x -> x * 2).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterMapMulti() {
        assertEquals(10, Stream.of(1, 2, 3, 4, 5).mapMulti((e, consumer) -> {
            consumer.accept(e);
            consumer.accept(e * 10);
        }).count());
        assertEquals(9, Stream.of(1, 2, 3, 4, 5).mapMulti((e, consumer) -> {
            consumer.accept(e);
            consumer.accept(e * 10);
        }).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 10, 2, 20, 3, 30, 4, 40, 5, 50 }, Stream.of(1, 2, 3, 4, 5).mapMulti((e, consumer) -> {
            consumer.accept(e);
            consumer.accept(e * 10);
        }).toArray());
        assertArrayEquals(new Integer[] { 10, 2, 20, 3, 30, 4, 40, 5, 50 }, Stream.of(1, 2, 3, 4, 5).mapMulti((e, consumer) -> {
            consumer.accept(e);
            consumer.accept(e * 10);
        }).skip(1).toArray());
        assertEquals(N.toList(1, 10, 2, 20, 3, 30, 4, 40, 5, 50), Stream.of(1, 2, 3, 4, 5).mapMulti((e, consumer) -> {
            consumer.accept(e);
            consumer.accept(e * 10);
        }).toList());
        assertEquals(N.toList(10, 2, 20, 3, 30, 4, 40, 5, 50), Stream.of(1, 2, 3, 4, 5).mapMulti((e, consumer) -> {
            consumer.accept(e);
            consumer.accept(e * 10);
        }).skip(1).toList());
        assertEquals(10, Stream.of(1, 2, 3, 4, 5).map(e -> e).mapMulti((e, consumer) -> {
            consumer.accept(e);
            consumer.accept(e * 10);
        }).count());
        assertEquals(9, Stream.of(1, 2, 3, 4, 5).map(e -> e).mapMulti((e, consumer) -> {
            consumer.accept(e);
            consumer.accept(e * 10);
        }).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 10, 2, 20, 3, 30, 4, 40, 5, 50 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).mapMulti((e, consumer) -> {
            consumer.accept(e);
            consumer.accept(e * 10);
        }).toArray());
        assertArrayEquals(new Integer[] { 10, 2, 20, 3, 30, 4, 40, 5, 50 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).mapMulti((e, consumer) -> {
            consumer.accept(e);
            consumer.accept(e * 10);
        }).skip(1).toArray());
        assertEquals(N.toList(1, 10, 2, 20, 3, 30, 4, 40, 5, 50), Stream.of(1, 2, 3, 4, 5).map(e -> e).mapMulti((e, consumer) -> {
            consumer.accept(e);
            consumer.accept(e * 10);
        }).toList());
        assertEquals(N.toList(10, 2, 20, 3, 30, 4, 40, 5, 50), Stream.of(1, 2, 3, 4, 5).map(e -> e).mapMulti((e, consumer) -> {
            consumer.accept(e);
            consumer.accept(e * 10);
        }).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterMapPartial() {
        assertEquals(3, Stream.of("1", "a", "2", "b", "3").mapPartial(s -> {
            try {
                return Optional.of(Integer.parseInt(s));
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        }).count());
        assertEquals(2, Stream.of("1", "a", "2", "b", "3").mapPartial(s -> {
            try {
                return Optional.of(Integer.parseInt(s));
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        }).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3 }, Stream.of("1", "a", "2", "b", "3").mapPartial(s -> {
            try {
                return Optional.of(Integer.parseInt(s));
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        }).toArray());
        assertArrayEquals(new Integer[] { 2, 3 }, Stream.of("1", "a", "2", "b", "3").mapPartial(s -> {
            try {
                return Optional.of(Integer.parseInt(s));
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        }).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3), Stream.of("1", "a", "2", "b", "3").mapPartial(s -> {
            try {
                return Optional.of(Integer.parseInt(s));
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        }).toList());
        assertEquals(N.toList(2, 3), Stream.of("1", "a", "2", "b", "3").mapPartial(s -> {
            try {
                return Optional.of(Integer.parseInt(s));
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        }).skip(1).toList());
        assertEquals(3, Stream.of("1", "a", "2", "b", "3").map(e -> e).mapPartial(s -> {
            try {
                return Optional.of(Integer.parseInt(s));
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        }).count());
        assertEquals(2, Stream.of("1", "a", "2", "b", "3").map(e -> e).mapPartial(s -> {
            try {
                return Optional.of(Integer.parseInt(s));
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        }).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3 }, Stream.of("1", "a", "2", "b", "3").map(e -> e).mapPartial(s -> {
            try {
                return Optional.of(Integer.parseInt(s));
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        }).toArray());
        assertArrayEquals(new Integer[] { 2, 3 }, Stream.of("1", "a", "2", "b", "3").map(e -> e).mapPartial(s -> {
            try {
                return Optional.of(Integer.parseInt(s));
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        }).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3), Stream.of("1", "a", "2", "b", "3").map(e -> e).mapPartial(s -> {
            try {
                return Optional.of(Integer.parseInt(s));
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        }).toList());
        assertEquals(N.toList(2, 3), Stream.of("1", "a", "2", "b", "3").map(e -> e).mapPartial(s -> {
            try {
                return Optional.of(Integer.parseInt(s));
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        }).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterMapPartialJdk() {
        assertEquals(3, Stream.of("1", "a", "2", "b", "3").mapPartialJdk(s -> {
            try {
                return java.util.Optional.of(Integer.parseInt(s));
            } catch (NumberFormatException e) {
                return java.util.Optional.empty();
            }
        }).count());
        assertEquals(2, Stream.of("1", "a", "2", "b", "3").mapPartialJdk(s -> {
            try {
                return java.util.Optional.of(Integer.parseInt(s));
            } catch (NumberFormatException e) {
                return java.util.Optional.empty();
            }
        }).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3 }, Stream.of("1", "a", "2", "b", "3").mapPartialJdk(s -> {
            try {
                return java.util.Optional.of(Integer.parseInt(s));
            } catch (NumberFormatException e) {
                return java.util.Optional.empty();
            }
        }).toArray());
        assertArrayEquals(new Integer[] { 2, 3 }, Stream.of("1", "a", "2", "b", "3").mapPartialJdk(s -> {
            try {
                return java.util.Optional.of(Integer.parseInt(s));
            } catch (NumberFormatException e) {
                return java.util.Optional.empty();
            }
        }).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3), Stream.of("1", "a", "2", "b", "3").mapPartialJdk(s -> {
            try {
                return java.util.Optional.of(Integer.parseInt(s));
            } catch (NumberFormatException e) {
                return java.util.Optional.empty();
            }
        }).toList());
        assertEquals(N.toList(2, 3), Stream.of("1", "a", "2", "b", "3").mapPartialJdk(s -> {
            try {
                return java.util.Optional.of(Integer.parseInt(s));
            } catch (NumberFormatException e) {
                return java.util.Optional.empty();
            }
        }).skip(1).toList());
        assertEquals(3, Stream.of("1", "a", "2", "b", "3").map(e -> e).mapPartialJdk(s -> {
            try {
                return java.util.Optional.of(Integer.parseInt(s));
            } catch (NumberFormatException e) {
                return java.util.Optional.empty();
            }
        }).count());
        assertEquals(2, Stream.of("1", "a", "2", "b", "3").map(e -> e).mapPartialJdk(s -> {
            try {
                return java.util.Optional.of(Integer.parseInt(s));
            } catch (NumberFormatException e) {
                return java.util.Optional.empty();
            }
        }).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3 }, Stream.of("1", "a", "2", "b", "3").map(e -> e).mapPartialJdk(s -> {
            try {
                return java.util.Optional.of(Integer.parseInt(s));
            } catch (NumberFormatException e) {
                return java.util.Optional.empty();
            }
        }).toArray());
        assertArrayEquals(new Integer[] { 2, 3 }, Stream.of("1", "a", "2", "b", "3").map(e -> e).mapPartialJdk(s -> {
            try {
                return java.util.Optional.of(Integer.parseInt(s));
            } catch (NumberFormatException e) {
                return java.util.Optional.empty();
            }
        }).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3), Stream.of("1", "a", "2", "b", "3").map(e -> e).mapPartialJdk(s -> {
            try {
                return java.util.Optional.of(Integer.parseInt(s));
            } catch (NumberFormatException e) {
                return java.util.Optional.empty();
            }
        }).toList());
        assertEquals(N.toList(2, 3), Stream.of("1", "a", "2", "b", "3").map(e -> e).mapPartialJdk(s -> {
            try {
                return java.util.Optional.of(Integer.parseInt(s));
            } catch (NumberFormatException e) {
                return java.util.Optional.empty();
            }
        }).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterMaxWaitWithDefaultValue() {
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).maxWait(Duration.ofMillis(100), 99).count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).maxWait(Duration.ofMillis(100), 99).skip(2).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).maxWait(Duration.ofMillis(100), 99).toArray());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).maxWait(Duration.ofMillis(100), 99).skip(2).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).maxWait(Duration.ofMillis(100), 99).toList());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).maxWait(Duration.ofMillis(100), 99).skip(2).toList());
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).maxWait(Duration.ofMillis(100), 99).count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).map(e -> e).maxWait(Duration.ofMillis(100), 99).skip(2).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).maxWait(Duration.ofMillis(100), 99).toArray());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).maxWait(Duration.ofMillis(100), 99).skip(2).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).maxWait(Duration.ofMillis(100), 99).toList());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).maxWait(Duration.ofMillis(100), 99).skip(2).toList());
    }

    @Test
    public void testStreamCreatedAfterMaxWaitWithSupplier() {
        Supplier<Integer> defaultSupplier = () -> 99;

        assertEquals(5, Stream.of(1, 2, 3, 4, 5).maxWait(Duration.ofMillis(100), defaultSupplier).count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).maxWait(Duration.ofMillis(100), defaultSupplier).skip(2).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).maxWait(Duration.ofMillis(100), defaultSupplier).toArray());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).maxWait(Duration.ofMillis(100), defaultSupplier).skip(2).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).maxWait(Duration.ofMillis(100), defaultSupplier).toList());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).maxWait(Duration.ofMillis(100), defaultSupplier).skip(2).toList());
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).maxWait(Duration.ofMillis(100), defaultSupplier).count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).map(e -> e).maxWait(Duration.ofMillis(100), defaultSupplier).skip(2).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).maxWait(Duration.ofMillis(100), defaultSupplier).toArray());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).maxWait(Duration.ofMillis(100), defaultSupplier).skip(2).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).maxWait(Duration.ofMillis(100), defaultSupplier).toList());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).maxWait(Duration.ofMillis(100), defaultSupplier).skip(2).toList());
    }

    @Test
    public void testMemoryEfficientOperations() {
        AtomicInteger generatedCount = new AtomicInteger(0);

        Stream<Integer> infiniteStream = Stream.generate(() -> generatedCount.incrementAndGet());

        List<Integer> result = infiniteStream.limit(5).toList();

        assertEquals(Arrays.asList(1, 2, 3, 4, 5), result);

        assertTrue(generatedCount.get() <= 10);
    }

    @Test
    public void testPrimitiveMergeNullSelectorThrowsOnConsumption() {
        assertThrows(IllegalArgumentException.class, () -> ByteStream.merge(new byte[] { 1 }, new byte[] { 2 }, null).count());
        assertThrows(IllegalArgumentException.class, () -> CharStream.merge(new char[] { 'a' }, new char[] { 'b' }, null).count());
        assertThrows(IllegalArgumentException.class, () -> ShortStream.merge(new short[] { 1 }, new short[] { 2 }, null).count());
        assertThrows(IllegalArgumentException.class, () -> IntStream.merge(new int[] { 1 }, new int[] { 2 }, null).count());
        assertThrows(IllegalArgumentException.class, () -> LongStream.merge(new long[] { 1 }, new long[] { 2 }, null).count());
        assertThrows(IllegalArgumentException.class, () -> FloatStream.merge(new float[] { 1 }, new float[] { 2 }, null).count());
        assertThrows(IllegalArgumentException.class, () -> DoubleStream.merge(new double[] { 1 }, new double[] { 2 }, null).count());

        assertThrows(IllegalArgumentException.class, () -> ByteStream.merge(ByteIterator.of((byte) 1), ByteIterator.of((byte) 2), null).count());
        assertThrows(IllegalArgumentException.class, () -> ByteStream.merge(ByteStream.of((byte) 1), ByteStream.of((byte) 2), null).count());
        assertThrows(IllegalArgumentException.class, () -> ByteStream.merge(N.asList(ByteStream.of((byte) 1), ByteStream.of((byte) 2)), null).count());
    }

    @Test
    public void testReferenceArrayMergeNullSelectorThrowsOnConsumption() {
        assertThrows(IllegalArgumentException.class, () -> Stream.merge(new Integer[] { 1 }, new Integer[] { 2 }, null).count());
        assertThrows(IllegalArgumentException.class, () -> Stream.merge(new Integer[] { 1 }, new Integer[] { 2 }, new Integer[] { 3 }, null).count());
    }

    @Test
    public void testStreamCreatedAfterMergeWithCollection() {
        List<Integer> collection = Arrays.asList(2, 4, 6);
        BiFunction<Integer, Integer, MergeResult> selector = (a, b) -> a < b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND;

        assertEquals(6, Stream.of(1, 3, 5).mergeWith(collection, selector).count());
        assertEquals(4, Stream.of(1, 3, 5).mergeWith(collection, selector).skip(2).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5, 6 }, Stream.of(1, 3, 5).mergeWith(collection, selector).toArray());
        assertArrayEquals(new Integer[] { 3, 4, 5, 6 }, Stream.of(1, 3, 5).mergeWith(collection, selector).skip(2).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5, 6), Stream.of(1, 3, 5).mergeWith(collection, selector).toList());
        assertEquals(N.toList(3, 4, 5, 6), Stream.of(1, 3, 5).mergeWith(collection, selector).skip(2).toList());
        assertEquals(6, Stream.of(1, 3, 5).map(e -> e).mergeWith(collection, selector).count());
        assertEquals(4, Stream.of(1, 3, 5).map(e -> e).mergeWith(collection, selector).skip(2).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5, 6 }, Stream.of(1, 3, 5).map(e -> e).mergeWith(collection, selector).toArray());
        assertArrayEquals(new Integer[] { 3, 4, 5, 6 }, Stream.of(1, 3, 5).map(e -> e).mergeWith(collection, selector).skip(2).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5, 6), Stream.of(1, 3, 5).map(e -> e).mergeWith(collection, selector).toList());
        assertEquals(N.toList(3, 4, 5, 6), Stream.of(1, 3, 5).map(e -> e).mergeWith(collection, selector).skip(2).toList());
    }

    @Test
    public void testStreamCreatedAfterMergeWithStream() {
        BiFunction<Integer, Integer, MergeResult> selector = (a, b) -> a < b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND;

        assertEquals(6, Stream.of(1, 3, 5).mergeWith(Stream.of(2, 4, 6), selector).count());
        assertEquals(4, Stream.of(1, 3, 5).mergeWith(Stream.of(2, 4, 6), selector).skip(2).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5, 6 }, Stream.of(1, 3, 5).mergeWith(Stream.of(2, 4, 6), selector).toArray());
        assertArrayEquals(new Integer[] { 3, 4, 5, 6 }, Stream.of(1, 3, 5).mergeWith(Stream.of(2, 4, 6), selector).skip(2).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5, 6), Stream.of(1, 3, 5).mergeWith(Stream.of(2, 4, 6), selector).toList());
        assertEquals(N.toList(3, 4, 5, 6), Stream.of(1, 3, 5).mergeWith(Stream.of(2, 4, 6), selector).skip(2).toList());
        assertEquals(6, Stream.of(1, 3, 5).map(e -> e).mergeWith(Stream.of(2, 4, 6), selector).count());
        assertEquals(4, Stream.of(1, 3, 5).map(e -> e).mergeWith(Stream.of(2, 4, 6), selector).skip(2).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5, 6 }, Stream.of(1, 3, 5).map(e -> e).mergeWith(Stream.of(2, 4, 6), selector).toArray());
        assertArrayEquals(new Integer[] { 3, 4, 5, 6 }, Stream.of(1, 3, 5).map(e -> e).mergeWith(Stream.of(2, 4, 6), selector).skip(2).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5, 6), Stream.of(1, 3, 5).map(e -> e).mergeWith(Stream.of(2, 4, 6), selector).toList());
        assertEquals(N.toList(3, 4, 5, 6), Stream.of(1, 3, 5).map(e -> e).mergeWith(Stream.of(2, 4, 6), selector).skip(2).toList());
    }

    @Test
    public void testNMatch() {
        assertTrue(Stream.of(2, 4, 6, 8).hasMatchCountBetween(2, 3, n -> n > 5));
        assertFalse(Stream.of(2, 4, 6, 8).hasMatchCountBetween(5, 10, n -> n > 5));
    }

    @Test
    @Timeout(10)
    public void testNullElementHandling_InFilters() throws Exception {
        Stream.of(1, null, 3, null, 5).filterWhileAddSubscriber(x -> x != null && x % 2 == 1, s -> {
            s.forEach(subscriberStreamResults::add);
        }).forEach(x -> {
            mainStreamResults.add(x);
        });

        assertEquals(Arrays.asList(1, 3, 5), mainStreamResults);
        assertEquals(Arrays.asList(null, null), subscriberStreamResults);
    }

    @Test
    public void testNullFunctionalArgumentsRejectedEagerly() {
        assertThrows(IllegalArgumentException.class, () -> Stream.of(1).filter((Predicate<Integer>) null));
        assertThrows(IllegalArgumentException.class, () -> Stream.of(1).filter(value -> true, (Consumer<Integer>) null));
        assertThrows(IllegalArgumentException.class, () -> Stream.defer(null));
    }

    @Test
    public void testNullHandling() {
        List<Integer> withNulls = Arrays.asList(1, null, 2, null, 3);

        List<Integer> result = Stream.of(withNulls).filter(n -> n != null).toList();
        assertEquals(Arrays.asList(1, 2, 3), result);
    }

    @Test
    public void testNullSafety() {
        List<String> withNulls = Arrays.asList("a", null, "b", null, "c");

        assertEquals(5, createStream(withNulls).count());

        List<String> nonNulls = createStream(withNulls).filter(Objects::nonNull).toList();
        assertEquals(Arrays.asList("a", "b", "c"), nonNulls);

        List<Integer> lengths = createStream(withNulls).map(s -> s == null ? -1 : s.length()).toList();
        assertEquals(Arrays.asList(1, -1, 1, -1, 1), lengths);
    }

    @Test
    public void testStreamCreatedAfterOnFirst() {
        List<Integer> firstElements = new ArrayList<>();
        Consumer<Integer> captureFirst = firstElements::add;

        assertEquals(5, Stream.of(1, 2, 3, 4, 5).onFirst(captureFirst).count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).onFirst(captureFirst).skip(2).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).onFirst(captureFirst).toArray());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).onFirst(captureFirst).skip(2).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).onFirst(captureFirst).toList());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).onFirst(captureFirst).skip(2).toList());
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).onFirst(captureFirst).count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).map(e -> e).onFirst(captureFirst).skip(2).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).onFirst(captureFirst).toArray());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).onFirst(captureFirst).skip(2).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).onFirst(captureFirst).toList());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).onFirst(captureFirst).skip(2).toList());
    }

    @Test
    public void testStreamCreatedAfterOnLast() {
        List<Integer> lastElements = new ArrayList<>();
        Consumer<Integer> captureLast = lastElements::add;

        assertEquals(5, Stream.of(1, 2, 3, 4, 5).onLast(captureLast).count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).onLast(captureLast).skip(2).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).onLast(captureLast).toArray());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).onLast(captureLast).skip(2).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).onLast(captureLast).toList());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).onLast(captureLast).skip(2).toList());
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).onLast(captureLast).count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).map(e -> e).onLast(captureLast).skip(2).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).onLast(captureLast).toArray());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).onLast(captureLast).skip(2).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).onLast(captureLast).toList());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).onLast(captureLast).skip(2).toList());
    }

    @Test
    public void testOrderedPermutations() {
        List<List<Integer>> result = Stream.of(1, 2, 3).orderedPermutations().toList();
        assertEquals(6, result.size());
    }

    // pairWith

    @Test
    public void testPairWith() {
        List<Pair<String, Integer>> result = Stream.of("a", "bb", "ccc").pairWith(String::length).toList();
        assertEquals(Pair.of("a", 1), result.get(0));
        assertEquals(Pair.of("bb", 2), result.get(1));
        assertEquals(Pair.of("ccc", 3), result.get(2));
    }

    @Test
    public void testPairWith_Empty() {
        List<Pair<String, Integer>> result = Stream.<String> empty().pairWith(String::length).toList();
        assertTrue(result.isEmpty());
    }

    @Test
    public void testStreamCreatedAfterPairWith() {
        assertEquals(3, Stream.of("a", "bb", "ccc").pairWith(String::length).count());
        assertEquals(2, Stream.of("a", "bb", "ccc").pairWith(String::length).skip(1).count());
        assertEquals(3, Stream.of("a", "bb", "ccc").pairWith(String::length).toArray().length);
        assertEquals(2, Stream.of("a", "bb", "ccc").pairWith(String::length).skip(1).toArray().length);
        assertEquals(3, Stream.of("a", "bb", "ccc").pairWith(String::length).toList().size());
        assertEquals(2, Stream.of("a", "bb", "ccc").pairWith(String::length).skip(1).toList().size());
        assertEquals(3, Stream.of("a", "bb", "ccc").map(e -> e).pairWith(String::length).count());
        assertEquals(2, Stream.of("a", "bb", "ccc").map(e -> e).pairWith(String::length).skip(1).count());
        assertEquals(3, Stream.of("a", "bb", "ccc").map(e -> e).pairWith(String::length).toArray().length);
        assertEquals(2, Stream.of("a", "bb", "ccc").map(e -> e).pairWith(String::length).skip(1).toArray().length);
        assertEquals(3, Stream.of("a", "bb", "ccc").map(e -> e).pairWith(String::length).toList().size());
        assertEquals(2, Stream.of("a", "bb", "ccc").map(e -> e).pairWith(String::length).skip(1).toList().size());
    }

    @Test
    public void testComplexScenarios_NestedParallelism() {
        List<Integer> result = Stream.range(0, 10)
                .parallel()
                .flatMap(i -> Stream.range(i * 10, (i + 1) * 10).parallel())
                .filter(n -> n % 3 == 0)
                .sorted()
                .toList();

        List<Integer> expected = new ArrayList<>();
        for (int i = 0; i < 100; i += 3) {
            expected.add(i);
        }
        assertEquals(expected, result);
    }

    @Test
    public void test_exception_parallel() {
        try {
            Stream.range(0, 10).forEach(e -> {
                throw new IOException("oooh");
            });
            fail("Should throw IOException");
        } catch (IOException e) {
        }

        try {
            Stream.range(0, 10).peek(e -> {
                throw new UncheckedIOException(new IOException("oooh"));
            }).forEach(Fn.println());
            fail("Should throw UncheckedIOException");
        } catch (UncheckedIOException e) {
        }

        try {
            Stream.range(0, 10).parallel().forEach(e -> {
                throw new IOException("oooh");
            });
            fail("Should throw IOException");
        } catch (IOException e) {
        }

        try {
            Stream.range(0, 10).parallel().peek(e -> {
                throw new UncheckedIOException(new IOException("oooh"));
            }).forEach(Fn.println());
            fail("Should throw UncheckedIOException");
        } catch (UncheckedIOException e) {
        }

    }

    @Test
    public void testStreamCreatedAfterPeek() {
        List<Integer> list = new ArrayList<>();
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).peek(list::add).count());
        list.clear();
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).peek(list::add).skip(1).count());
        list.clear();
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).peek(list::add).toArray());
        list.clear();
        assertArrayEquals(new Integer[] { 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).peek(list::add).skip(1).toArray());
        list.clear();
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).peek(list::add).toList());
        list.clear();
        assertEquals(N.toList(2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).peek(list::add).skip(1).toList());
        list.clear();
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).peek(list::add).count());
        list.clear();
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).map(e -> e).peek(list::add).skip(1).count());
        list.clear();
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).peek(list::add).toArray());
        list.clear();
        assertArrayEquals(new Integer[] { 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).peek(list::add).skip(1).toArray());
        list.clear();
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).peek(list::add).toList());
        list.clear();
        assertEquals(N.toList(2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).peek(list::add).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterPeekFirst() {
        List<Integer> firstElements = new ArrayList<>();
        Consumer<Integer> captureFirst = firstElements::add;

        assertEquals(5, Stream.of(1, 2, 3, 4, 5).peekFirst(captureFirst).count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).peekFirst(captureFirst).skip(2).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).peekFirst(captureFirst).toArray());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).peekFirst(captureFirst).skip(2).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).peekFirst(captureFirst).toList());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).peekFirst(captureFirst).skip(2).toList());
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).peekFirst(captureFirst).count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).map(e -> e).peekFirst(captureFirst).skip(2).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).peekFirst(captureFirst).toArray());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).peekFirst(captureFirst).skip(2).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).peekFirst(captureFirst).toList());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).peekFirst(captureFirst).skip(2).toList());
    }

    @Test
    public void testStreamCreatedAfterPeekIfWithBiPredicate() {
        List<Integer> elements = new ArrayList<>();
        BiPredicate<Integer, Long> isSecondElement = (e, count) -> count == 2L;
        Consumer<Integer> capture = elements::add;

        assertEquals(5, Stream.of(1, 2, 3, 4, 5).peekIf(isSecondElement, capture).count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).peekIf(isSecondElement, capture).skip(2).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).peekIf(isSecondElement, capture).toArray());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).peekIf(isSecondElement, capture).skip(2).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).peekIf(isSecondElement, capture).toList());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).peekIf(isSecondElement, capture).skip(2).toList());
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).peekIf(isSecondElement, capture).count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).map(e -> e).peekIf(isSecondElement, capture).skip(2).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).peekIf(isSecondElement, capture).toArray());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).peekIf(isSecondElement, capture).skip(2).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).peekIf(isSecondElement, capture).toList());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).peekIf(isSecondElement, capture).skip(2).toList());
    }

    @Test
    public void testStreamCreatedAfterPeekIfWithPredicate() {
        List<Integer> evenElements = new ArrayList<>();
        Predicate<Integer> isEven = i -> i % 2 == 0;
        Consumer<Integer> captureEven = evenElements::add;

        assertEquals(5, Stream.of(1, 2, 3, 4, 5).peekIf(isEven, captureEven).count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).peekIf(isEven, captureEven).skip(2).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).peekIf(isEven, captureEven).toArray());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).peekIf(isEven, captureEven).skip(2).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).peekIf(isEven, captureEven).toList());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).peekIf(isEven, captureEven).skip(2).toList());
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).peekIf(isEven, captureEven).count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).map(e -> e).peekIf(isEven, captureEven).skip(2).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).peekIf(isEven, captureEven).toArray());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).peekIf(isEven, captureEven).skip(2).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).peekIf(isEven, captureEven).toList());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).peekIf(isEven, captureEven).skip(2).toList());
    }

    @Test
    public void testStreamCreatedAfterPeekLast() {
        List<Integer> lastElements = new ArrayList<>();
        Consumer<Integer> captureLast = lastElements::add;

        assertEquals(5, Stream.of(1, 2, 3, 4, 5).peekLast(captureLast).count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).peekLast(captureLast).skip(2).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).peekLast(captureLast).toArray());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).peekLast(captureLast).skip(2).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).peekLast(captureLast).toList());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).peekLast(captureLast).skip(2).toList());
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).peekLast(captureLast).count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).map(e -> e).peekLast(captureLast).skip(2).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).peekLast(captureLast).toArray());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).peekLast(captureLast).skip(2).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).peekLast(captureLast).toList());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).peekLast(captureLast).skip(2).toList());
    }

    @Test
    public void test_perf() {
        final String[] strs = new String[10_000];
        N.fill(strs, Strings.uuid());

        final int m = 500;
        final Function<String, Long> mapper = str -> {
            long result = 0;
            for (int i = 0; i < m; i++) {
                result += N.sum(str.toCharArray()) + 1;
            }
            return result;
        };

        long tmp = 0;

        for (final String str : strs) {
            tmp += mapper.apply(str);
        }

        final long sum = tmp;

        Profiler.run(1, 1, 1, "For loop", () -> {
            long result = 0;

            for (final String str : strs) {
                result += mapper.apply(str);
            }

            assertEquals(sum, result);
        }).printResult();

        Profiler.run(1, 1, 1, "Abacus sequential", () -> assertEquals(sum, Stream.of(strs).map(mapper).mapToLong(t -> t).sum())).printResult();

        Profiler.run(1, 1, 1, "Abacus parallel", () -> assertEquals(sum, Stream.of(strs).parallel().map(mapper).mapToLong(t -> t).sum())).printResult();
    }

    // prepend

    @Test
    public void testStreamCreatedAfterPrepend() {
        assertEquals(5, Stream.of(3, 4, 5).prepend(1, 2).count());
        assertEquals(4, Stream.of(3, 4, 5).prepend(1, 2).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(3, 4, 5).prepend(1, 2).toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4, 5 }, Stream.of(3, 4, 5).prepend(1, 2).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(3, 4, 5).prepend(1, 2).toList());
        assertEquals(N.toList(2, 3, 4, 5), Stream.of(3, 4, 5).prepend(1, 2).skip(1).toList());
        assertEquals(5, Stream.of(3, 4, 5).map(e -> e).prepend(1, 2).count());
        assertEquals(4, Stream.of(3, 4, 5).map(e -> e).prepend(1, 2).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(3, 4, 5).map(e -> e).prepend(1, 2).toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4, 5 }, Stream.of(3, 4, 5).map(e -> e).prepend(1, 2).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(3, 4, 5).map(e -> e).prepend(1, 2).toList());
        assertEquals(N.toList(2, 3, 4, 5), Stream.of(3, 4, 5).map(e -> e).prepend(1, 2).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterPrependCollection() {
        assertEquals(5, Stream.of(3, 4, 5).prepend(Arrays.asList(1, 2)).count());
        assertEquals(4, Stream.of(3, 4, 5).prepend(Arrays.asList(1, 2)).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(3, 4, 5).prepend(Arrays.asList(1, 2)).toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4, 5 }, Stream.of(3, 4, 5).prepend(Arrays.asList(1, 2)).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(3, 4, 5).prepend(Arrays.asList(1, 2)).toList());
        assertEquals(N.toList(2, 3, 4, 5), Stream.of(3, 4, 5).prepend(Arrays.asList(1, 2)).skip(1).toList());
        assertEquals(5, Stream.of(3, 4, 5).map(e -> e).prepend(Arrays.asList(1, 2)).count());
        assertEquals(4, Stream.of(3, 4, 5).map(e -> e).prepend(Arrays.asList(1, 2)).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(3, 4, 5).map(e -> e).prepend(Arrays.asList(1, 2)).toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4, 5 }, Stream.of(3, 4, 5).map(e -> e).prepend(Arrays.asList(1, 2)).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(3, 4, 5).map(e -> e).prepend(Arrays.asList(1, 2)).toList());
        assertEquals(N.toList(2, 3, 4, 5), Stream.of(3, 4, 5).map(e -> e).prepend(Arrays.asList(1, 2)).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterPrependVarargs() {
        assertEquals(5, Stream.of(3, 4, 5).prepend(1, 2).count());
        assertEquals(3, Stream.of(3, 4, 5).prepend(1, 2).skip(2).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(3, 4, 5).prepend(1, 2).toArray());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(3, 4, 5).prepend(1, 2).skip(2).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(3, 4, 5).prepend(1, 2).toList());
        assertEquals(N.toList(3, 4, 5), Stream.of(3, 4, 5).prepend(1, 2).skip(2).toList());
        assertEquals(5, Stream.of(3, 4, 5).map(e -> e).prepend(1, 2).count());
        assertEquals(3, Stream.of(3, 4, 5).map(e -> e).prepend(1, 2).skip(2).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(3, 4, 5).map(e -> e).prepend(1, 2).toArray());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(3, 4, 5).map(e -> e).prepend(1, 2).skip(2).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(3, 4, 5).map(e -> e).prepend(1, 2).toList());
        assertEquals(N.toList(3, 4, 5), Stream.of(3, 4, 5).map(e -> e).prepend(1, 2).skip(2).toList());
    }

    @Test
    public void testPrintln() {
        assertDoesNotThrow(() -> {
            Stream.of(1, 2, 3).println();

            Stream.range(0, 1000).println();

            Stream.range(0, 1001).println();
        });
    }

    @Test
    public void testStreamCreatedAfterRangeMap() {
        assertEquals(3, Stream.of(1, 2, 5, 6, 10).rangeMap((first, next) -> Math.abs(first - next) <= 1, (first, last) -> first + "-" + last).count());
        assertEquals(2, Stream.of(1, 2, 5, 6, 10).rangeMap((first, next) -> Math.abs(first - next) <= 1, (first, last) -> first + "-" + last).skip(1).count());
        assertArrayEquals(new String[] { "1-2", "5-6", "10-10" },
                Stream.of(1, 2, 5, 6, 10).rangeMap((first, next) -> Math.abs(first - next) <= 1, (first, last) -> first + "-" + last).toArray());
        assertArrayEquals(new String[] { "5-6", "10-10" },
                Stream.of(1, 2, 5, 6, 10).rangeMap((first, next) -> Math.abs(first - next) <= 1, (first, last) -> first + "-" + last).skip(1).toArray());
        assertEquals(N.toList("1-2", "5-6", "10-10"),
                Stream.of(1, 2, 5, 6, 10).rangeMap((first, next) -> Math.abs(first - next) <= 1, (first, last) -> first + "-" + last).toList());
        assertEquals(N.toList("5-6", "10-10"),
                Stream.of(1, 2, 5, 6, 10).rangeMap((first, next) -> Math.abs(first - next) <= 1, (first, last) -> first + "-" + last).skip(1).toList());
        assertEquals(3,
                Stream.of(1, 2, 5, 6, 10).map(e -> e).rangeMap((first, next) -> Math.abs(first - next) <= 1, (first, last) -> first + "-" + last).count());
        assertEquals(2,
                Stream.of(1, 2, 5, 6, 10)
                        .map(e -> e)
                        .rangeMap((first, next) -> Math.abs(first - next) <= 1, (first, last) -> first + "-" + last)
                        .skip(1)
                        .count());
        assertArrayEquals(new String[] { "1-2", "5-6", "10-10" },
                Stream.of(1, 2, 5, 6, 10).map(e -> e).rangeMap((first, next) -> Math.abs(first - next) <= 1, (first, last) -> first + "-" + last).toArray());
        assertArrayEquals(new String[] { "5-6", "10-10" },
                Stream.of(1, 2, 5, 6, 10)
                        .map(e -> e)
                        .rangeMap((first, next) -> Math.abs(first - next) <= 1, (first, last) -> first + "-" + last)
                        .skip(1)
                        .toArray());
        assertEquals(N.toList("1-2", "5-6", "10-10"),
                Stream.of(1, 2, 5, 6, 10).map(e -> e).rangeMap((first, next) -> Math.abs(first - next) <= 1, (first, last) -> first + "-" + last).toList());
        assertEquals(N.toList("5-6", "10-10"),
                Stream.of(1, 2, 5, 6, 10)
                        .map(e -> e)
                        .rangeMap((first, next) -> Math.abs(first - next) <= 1, (first, last) -> first + "-" + last)
                        .skip(1)
                        .toList());
    }

    @Test
    public void testEdgeCases_VeryLargeRepeat() {
        long veryLarge = Long.MAX_VALUE / 2;

        Stream<String> repeated = Stream.repeat("X", veryLarge);

        List<String> first10 = repeated.limit(10).toList();
        assertEquals(10, first10.size());
        assertTrue(first10.stream().allMatch("X"::equals));
    }

    @Test
    public void testStreamCreatedAfterReversed() {
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).reversed().count());
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).reversed().skip(1).count());
        assertArrayEquals(new Integer[] { 5, 4, 3, 2, 1 }, Stream.of(1, 2, 3, 4, 5).reversed().toArray());
        assertArrayEquals(new Integer[] { 4, 3, 2, 1 }, Stream.of(1, 2, 3, 4, 5).reversed().skip(1).toArray());
        assertEquals(N.toList(5, 4, 3, 2, 1), Stream.of(1, 2, 3, 4, 5).reversed().toList());
        assertEquals(N.toList(4, 3, 2, 1), Stream.of(1, 2, 3, 4, 5).reversed().skip(1).toList());
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).reversed().count());
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).map(e -> e).reversed().skip(1).count());
        assertArrayEquals(new Integer[] { 5, 4, 3, 2, 1 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).reversed().toArray());
        assertArrayEquals(new Integer[] { 4, 3, 2, 1 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).reversed().skip(1).toArray());
        assertEquals(N.toList(5, 4, 3, 2, 1), Stream.of(1, 2, 3, 4, 5).map(e -> e).reversed().toList());
        assertEquals(N.toList(4, 3, 2, 1), Stream.of(1, 2, 3, 4, 5).map(e -> e).reversed().skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterReverseSorted() {
        assertEquals(5, Stream.of(3, 1, 4, 2, 5).reverseSorted().count());
        assertEquals(4, Stream.of(3, 1, 4, 2, 5).reverseSorted().skip(1).count());
        assertArrayEquals(new Integer[] { 5, 4, 3, 2, 1 }, Stream.of(3, 1, 4, 2, 5).reverseSorted().toArray());
        assertArrayEquals(new Integer[] { 4, 3, 2, 1 }, Stream.of(3, 1, 4, 2, 5).reverseSorted().skip(1).toArray());
        assertEquals(N.toList(5, 4, 3, 2, 1), Stream.of(3, 1, 4, 2, 5).reverseSorted().toList());
        assertEquals(N.toList(4, 3, 2, 1), Stream.of(3, 1, 4, 2, 5).reverseSorted().skip(1).toList());
        assertEquals(5, Stream.of(3, 1, 4, 2, 5).map(e -> e).reverseSorted().count());
        assertEquals(4, Stream.of(3, 1, 4, 2, 5).map(e -> e).reverseSorted().skip(1).count());
        assertArrayEquals(new Integer[] { 5, 4, 3, 2, 1 }, Stream.of(3, 1, 4, 2, 5).map(e -> e).reverseSorted().toArray());
        assertArrayEquals(new Integer[] { 4, 3, 2, 1 }, Stream.of(3, 1, 4, 2, 5).map(e -> e).reverseSorted().skip(1).toArray());
        assertEquals(N.toList(5, 4, 3, 2, 1), Stream.of(3, 1, 4, 2, 5).map(e -> e).reverseSorted().toList());
        assertEquals(N.toList(4, 3, 2, 1), Stream.of(3, 1, 4, 2, 5).map(e -> e).reverseSorted().skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterReverseSortedByComparator() {
        assertEquals(5, Stream.of(3, 1, 4, 2, 5).reverseSorted(Comparator.naturalOrder()).count());
        assertEquals(4, Stream.of(3, 1, 4, 2, 5).reverseSorted(Comparator.naturalOrder()).skip(1).count());
        assertArrayEquals(new Integer[] { 5, 4, 3, 2, 1 }, Stream.of(3, 1, 4, 2, 5).reverseSorted(Comparator.naturalOrder()).toArray());
        assertArrayEquals(new Integer[] { 4, 3, 2, 1 }, Stream.of(3, 1, 4, 2, 5).reverseSorted(Comparator.naturalOrder()).skip(1).toArray());
        assertEquals(N.toList(5, 4, 3, 2, 1), Stream.of(3, 1, 4, 2, 5).reverseSorted(Comparator.naturalOrder()).toList());
        assertEquals(N.toList(4, 3, 2, 1), Stream.of(3, 1, 4, 2, 5).reverseSorted(Comparator.naturalOrder()).skip(1).toList());
        assertEquals(5, Stream.of(3, 1, 4, 2, 5).map(e -> e).reverseSorted(Comparator.naturalOrder()).count());
        assertEquals(4, Stream.of(3, 1, 4, 2, 5).map(e -> e).reverseSorted(Comparator.naturalOrder()).skip(1).count());
        assertArrayEquals(new Integer[] { 5, 4, 3, 2, 1 }, Stream.of(3, 1, 4, 2, 5).map(e -> e).reverseSorted(Comparator.naturalOrder()).toArray());
        assertArrayEquals(new Integer[] { 4, 3, 2, 1 }, Stream.of(3, 1, 4, 2, 5).map(e -> e).reverseSorted(Comparator.naturalOrder()).skip(1).toArray());
        assertEquals(N.toList(5, 4, 3, 2, 1), Stream.of(3, 1, 4, 2, 5).map(e -> e).reverseSorted(Comparator.naturalOrder()).toList());
        assertEquals(N.toList(4, 3, 2, 1), Stream.of(3, 1, 4, 2, 5).map(e -> e).reverseSorted(Comparator.naturalOrder()).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterReverseSortedBy() {
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).reverseSortedBy(i -> i).count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).reverseSortedBy(i -> i).skip(2).count());
        assertArrayEquals(new Integer[] { 5, 4, 3, 2, 1 }, Stream.of(1, 2, 3, 4, 5).reverseSortedBy(i -> i).toArray());
        assertArrayEquals(new Integer[] { 3, 2, 1 }, Stream.of(1, 2, 3, 4, 5).reverseSortedBy(i -> i).skip(2).toArray());
        assertEquals(N.toList(5, 4, 3, 2, 1), Stream.of(1, 2, 3, 4, 5).reverseSortedBy(i -> i).toList());
        assertEquals(N.toList(3, 2, 1), Stream.of(1, 2, 3, 4, 5).reverseSortedBy(i -> i).skip(2).toList());
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).reverseSortedBy(i -> i).count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).map(e -> e).reverseSortedBy(i -> i).skip(2).count());
        assertArrayEquals(new Integer[] { 5, 4, 3, 2, 1 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).reverseSortedBy(i -> i).toArray());
        assertArrayEquals(new Integer[] { 3, 2, 1 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).reverseSortedBy(i -> i).skip(2).toArray());
        assertEquals(N.toList(5, 4, 3, 2, 1), Stream.of(1, 2, 3, 4, 5).map(e -> e).reverseSortedBy(i -> i).toList());
        assertEquals(N.toList(3, 2, 1), Stream.of(1, 2, 3, 4, 5).map(e -> e).reverseSortedBy(i -> i).skip(2).toList());
    }

    @Test
    public void testStreamCreatedAfterReverseSortedByDouble() {
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).reverseSortedByDouble(i -> i.doubleValue()).count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).reverseSortedByDouble(i -> i.doubleValue()).skip(2).count());
        assertArrayEquals(new Integer[] { 5, 4, 3, 2, 1 }, Stream.of(1, 2, 3, 4, 5).reverseSortedByDouble(i -> i.doubleValue()).toArray());
        assertArrayEquals(new Integer[] { 3, 2, 1 }, Stream.of(1, 2, 3, 4, 5).reverseSortedByDouble(i -> i.doubleValue()).skip(2).toArray());
        assertEquals(N.toList(5, 4, 3, 2, 1), Stream.of(1, 2, 3, 4, 5).reverseSortedByDouble(i -> i.doubleValue()).toList());
        assertEquals(N.toList(3, 2, 1), Stream.of(1, 2, 3, 4, 5).reverseSortedByDouble(i -> i.doubleValue()).skip(2).toList());
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).reverseSortedByDouble(i -> i.doubleValue()).count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).map(e -> e).reverseSortedByDouble(i -> i.doubleValue()).skip(2).count());
        assertArrayEquals(new Integer[] { 5, 4, 3, 2, 1 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).reverseSortedByDouble(i -> i.doubleValue()).toArray());
        assertArrayEquals(new Integer[] { 3, 2, 1 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).reverseSortedByDouble(i -> i.doubleValue()).skip(2).toArray());
        assertEquals(N.toList(5, 4, 3, 2, 1), Stream.of(1, 2, 3, 4, 5).map(e -> e).reverseSortedByDouble(i -> i.doubleValue()).toList());
        assertEquals(N.toList(3, 2, 1), Stream.of(1, 2, 3, 4, 5).map(e -> e).reverseSortedByDouble(i -> i.doubleValue()).skip(2).toList());
    }

    @Test
    public void testStreamCreatedAfterReverseSortedByInt() {
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).reverseSortedByInt(i -> i.intValue()).count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).reverseSortedByInt(i -> i.intValue()).skip(2).count());
        assertArrayEquals(new Integer[] { 5, 4, 3, 2, 1 }, Stream.of(1, 2, 3, 4, 5).reverseSortedByInt(i -> i.intValue()).toArray());
        assertArrayEquals(new Integer[] { 3, 2, 1 }, Stream.of(1, 2, 3, 4, 5).reverseSortedByInt(i -> i.intValue()).skip(2).toArray());
        assertEquals(N.toList(5, 4, 3, 2, 1), Stream.of(1, 2, 3, 4, 5).reverseSortedByInt(i -> i.intValue()).toList());
        assertEquals(N.toList(3, 2, 1), Stream.of(1, 2, 3, 4, 5).reverseSortedByInt(i -> i.intValue()).skip(2).toList());
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).reverseSortedByInt(i -> i.intValue()).count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).map(e -> e).reverseSortedByInt(i -> i.intValue()).skip(2).count());
        assertArrayEquals(new Integer[] { 5, 4, 3, 2, 1 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).reverseSortedByInt(i -> i.intValue()).toArray());
        assertArrayEquals(new Integer[] { 3, 2, 1 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).reverseSortedByInt(i -> i.intValue()).skip(2).toArray());
        assertEquals(N.toList(5, 4, 3, 2, 1), Stream.of(1, 2, 3, 4, 5).map(e -> e).reverseSortedByInt(i -> i.intValue()).toList());
        assertEquals(N.toList(3, 2, 1), Stream.of(1, 2, 3, 4, 5).map(e -> e).reverseSortedByInt(i -> i.intValue()).skip(2).toList());
    }

    @Test
    public void testStreamCreatedAfterReverseSortedByLong() {
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).reverseSortedByLong(i -> i.longValue()).count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).reverseSortedByLong(i -> i.longValue()).skip(2).count());
        assertArrayEquals(new Integer[] { 5, 4, 3, 2, 1 }, Stream.of(1, 2, 3, 4, 5).reverseSortedByLong(i -> i.longValue()).toArray());
        assertArrayEquals(new Integer[] { 3, 2, 1 }, Stream.of(1, 2, 3, 4, 5).reverseSortedByLong(i -> i.longValue()).skip(2).toArray());
        assertEquals(N.toList(5, 4, 3, 2, 1), Stream.of(1, 2, 3, 4, 5).reverseSortedByLong(i -> i.longValue()).toList());
        assertEquals(N.toList(3, 2, 1), Stream.of(1, 2, 3, 4, 5).reverseSortedByLong(i -> i.longValue()).skip(2).toList());
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).reverseSortedByLong(i -> i.longValue()).count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).map(e -> e).reverseSortedByLong(i -> i.longValue()).skip(2).count());
        assertArrayEquals(new Integer[] { 5, 4, 3, 2, 1 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).reverseSortedByLong(i -> i.longValue()).toArray());
        assertArrayEquals(new Integer[] { 3, 2, 1 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).reverseSortedByLong(i -> i.longValue()).skip(2).toArray());
        assertEquals(N.toList(5, 4, 3, 2, 1), Stream.of(1, 2, 3, 4, 5).map(e -> e).reverseSortedByLong(i -> i.longValue()).toList());
        assertEquals(N.toList(3, 2, 1), Stream.of(1, 2, 3, 4, 5).map(e -> e).reverseSortedByLong(i -> i.longValue()).skip(2).toList());
    }

    @Test
    public void testStreamCreatedAfterRotated() {
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).rotated(2).count());
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).rotated(2).skip(1).count());
        assertArrayEquals(new Integer[] { 4, 5, 1, 2, 3 }, Stream.of(1, 2, 3, 4, 5).rotated(2).toArray());
        assertArrayEquals(new Integer[] { 5, 1, 2, 3 }, Stream.of(1, 2, 3, 4, 5).rotated(2).skip(1).toArray());
        assertEquals(N.toList(4, 5, 1, 2, 3), Stream.of(1, 2, 3, 4, 5).rotated(2).toList());
        assertEquals(N.toList(5, 1, 2, 3), Stream.of(1, 2, 3, 4, 5).rotated(2).skip(1).toList());
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).rotated(2).count());
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).map(e -> e).rotated(2).skip(1).count());
        assertArrayEquals(new Integer[] { 4, 5, 1, 2, 3 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).rotated(2).toArray());
        assertArrayEquals(new Integer[] { 5, 1, 2, 3 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).rotated(2).skip(1).toArray());
        assertEquals(N.toList(4, 5, 1, 2, 3), Stream.of(1, 2, 3, 4, 5).map(e -> e).rotated(2).toList());
        assertEquals(N.toList(5, 1, 2, 3), Stream.of(1, 2, 3, 4, 5).map(e -> e).rotated(2).skip(1).toList());
    }

    @Test
    public void testrunAsync() throws Exception {
        AtomicInteger result = new AtomicInteger(0);
        com.landawn.abacus.util.ContinuableFuture<Void> future = Stream.of(1, 2, 3).runAsync(s -> s.forEach(result::addAndGet));
        future.get();
        assertEquals(6, result.get());
    }

    @Test
    public void testStreamCreatedAfterSelect() {
        assertEquals(3, Stream.<Object> of("a", 1, "b", 2, "c").select(String.class).count());
        assertEquals(2, Stream.<Object> of("a", 1, "b", 2, "c").select(String.class).skip(1).count());
        assertArrayEquals(new String[] { "a", "b", "c" }, Stream.<Object> of("a", 1, "b", 2, "c").select(String.class).toArray());
        assertArrayEquals(new String[] { "b", "c" }, Stream.<Object> of("a", 1, "b", 2, "c").select(String.class).skip(1).toArray());
        assertEquals(N.toList("a", "b", "c"), Stream.<Object> of("a", 1, "b", 2, "c").select(String.class).toList());
        assertEquals(N.toList("b", "c"), Stream.<Object> of("a", 1, "b", 2, "c").select(String.class).skip(1).toList());
        assertEquals(3, Stream.<Object> of("a", 1, "b", 2, "c").map(e -> e).select(String.class).count());
        assertEquals(2, Stream.<Object> of("a", 1, "b", 2, "c").map(e -> e).select(String.class).skip(1).count());
        assertArrayEquals(new String[] { "a", "b", "c" }, Stream.<Object> of("a", 1, "b", 2, "c").map(e -> e).select(String.class).toArray());
        assertArrayEquals(new String[] { "b", "c" }, Stream.<Object> of("a", 1, "b", 2, "c").map(e -> e).select(String.class).skip(1).toArray());
        assertEquals(N.toList("a", "b", "c"), Stream.<Object> of("a", 1, "b", 2, "c").map(e -> e).select(String.class).toList());
        assertEquals(N.toList("b", "c"), Stream.<Object> of("a", 1, "b", 2, "c").map(e -> e).select(String.class).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterShuffled() {
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).shuffled().count());
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).shuffled().skip(1).count());
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).shuffled().toArray().length);
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).shuffled().skip(1).toArray().length);
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).shuffled().toList().size());
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).shuffled().skip(1).toList().size());
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).shuffled().count());
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).map(e -> e).shuffled().skip(1).count());
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).shuffled().toArray().length);
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).map(e -> e).shuffled().skip(1).toArray().length);
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).shuffled().toList().size());
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).map(e -> e).shuffled().skip(1).toList().size());
    }

    @Test
    public void testStreamCreatedAfterShuffledWithRandom() {
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).shuffled(new Random(42)).count());
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).shuffled(new Random(42)).skip(1).count());
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).shuffled(new Random(42)).toArray().length);
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).shuffled(new Random(42)).skip(1).toArray().length);
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).shuffled(new Random(42)).toList().size());
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).shuffled(new Random(42)).skip(1).toList().size());
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).shuffled(new Random(42)).count());
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).map(e -> e).shuffled(new Random(42)).skip(1).count());
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).shuffled(new Random(42)).toArray().length);
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).map(e -> e).shuffled(new Random(42)).skip(1).toArray().length);
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).shuffled(new Random(42)).toList().size());
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).map(e -> e).shuffled(new Random(42)).skip(1).toList().size());
    }

    @Test
    public void testSingleElementStream() {
        Stream<Integer> single = Stream.of(42);

        assertEquals(1, single.count());
        assertEquals(Integer.valueOf(42), Stream.of(42).first().get());
        assertEquals(Integer.valueOf(42), Stream.of(42).last().get());
        assertEquals(Integer.valueOf(42), Stream.of(42).onlyOne().get());
    }

    @Test
    public void test_sjps() {
        {
            Stream<String> strings = createStream01("a", "bb", "ccc", "dd", "e");
            List<String> result = strings.sjps(s -> s.filter(it -> it.length() <= 1)).toList();
            assertHaveSameElements(Arrays.asList("a", "e"), result);
        }
        {
            Stream<String> strings = createStream01("a", "bb", "ccc", "dd", "e");
            List<String> result = strings.parallel().sjps(s -> s.filter(it -> it.length() <= 1)).toList();
            assertHaveSameElements(Arrays.asList("a", "e"), result);
        }
    }

    @Test
    public void testStreamCreatedAfterSkip() {
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).skip(2).count());
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).skip(2).skip(1).count());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).skip(2).toArray());
        assertArrayEquals(new Integer[] { 4, 5 }, Stream.of(1, 2, 3, 4, 5).skip(2).skip(1).toArray());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).skip(2).toList());
        assertEquals(N.toList(4, 5), Stream.of(1, 2, 3, 4, 5).skip(2).skip(1).toList());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).map(e -> e).skip(2).count());
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).map(e -> e).skip(2).skip(1).count());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).skip(2).toArray());
        assertArrayEquals(new Integer[] { 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).skip(2).skip(1).toArray());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).skip(2).toList());
        assertEquals(N.toList(4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).skip(2).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterSkipWithAction() {
        List<Integer> skipped = new ArrayList<>();
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).skip(2, skipped::add).count());
        skipped.clear();
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).skip(2, skipped::add).skip(1).count());
        skipped.clear();
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).skip(2, skipped::add).toArray());
        skipped.clear();
        assertArrayEquals(new Integer[] { 4, 5 }, Stream.of(1, 2, 3, 4, 5).skip(2, skipped::add).skip(1).toArray());
        skipped.clear();
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).skip(2, skipped::add).toList());
        skipped.clear();
        assertEquals(N.toList(4, 5), Stream.of(1, 2, 3, 4, 5).skip(2, skipped::add).skip(1).toList());
        skipped.clear();
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).map(e -> e).skip(2, skipped::add).count());
        skipped.clear();
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).map(e -> e).skip(2, skipped::add).skip(1).count());
        skipped.clear();
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).skip(2, skipped::add).toArray());
        skipped.clear();
        assertArrayEquals(new Integer[] { 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).skip(2, skipped::add).skip(1).toArray());
        skipped.clear();
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).skip(2, skipped::add).toList());
        skipped.clear();
        assertEquals(N.toList(4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).skip(2, skipped::add).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterSkipLast() {
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).skipLast(2).count());
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).skipLast(2).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3 }, Stream.of(1, 2, 3, 4, 5).skipLast(2).toArray());
        assertArrayEquals(new Integer[] { 2, 3 }, Stream.of(1, 2, 3, 4, 5).skipLast(2).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3), Stream.of(1, 2, 3, 4, 5).skipLast(2).toList());
        assertEquals(N.toList(2, 3), Stream.of(1, 2, 3, 4, 5).skipLast(2).skip(1).toList());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).map(e -> e).skipLast(2).count());
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).map(e -> e).skipLast(2).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).skipLast(2).toArray());
        assertArrayEquals(new Integer[] { 2, 3 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).skipLast(2).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3), Stream.of(1, 2, 3, 4, 5).map(e -> e).skipLast(2).toList());
        assertEquals(N.toList(2, 3), Stream.of(1, 2, 3, 4, 5).map(e -> e).skipLast(2).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterSkipNulls() {
        assertEquals(3, Stream.of(1, null, 2, null, 3).skipNulls().count());
        assertEquals(2, Stream.of(1, null, 2, null, 3).skipNulls().skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3 }, Stream.of(1, null, 2, null, 3).skipNulls().toArray());
        assertArrayEquals(new Integer[] { 2, 3 }, Stream.of(1, null, 2, null, 3).skipNulls().skip(1).toArray());
        assertEquals(N.toList(1, 2, 3), Stream.of(1, null, 2, null, 3).skipNulls().toList());
        assertEquals(N.toList(2, 3), Stream.of(1, null, 2, null, 3).skipNulls().skip(1).toList());
        assertEquals(3, Stream.of(1, null, 2, null, 3).map(e -> e).skipNulls().count());
        assertEquals(2, Stream.of(1, null, 2, null, 3).map(e -> e).skipNulls().skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3 }, Stream.of(1, null, 2, null, 3).map(e -> e).skipNulls().toArray());
        assertArrayEquals(new Integer[] { 2, 3 }, Stream.of(1, null, 2, null, 3).map(e -> e).skipNulls().skip(1).toArray());
        assertEquals(N.toList(1, 2, 3), Stream.of(1, null, 2, null, 3).map(e -> e).skipNulls().toList());
        assertEquals(N.toList(2, 3), Stream.of(1, null, 2, null, 3).map(e -> e).skipNulls().skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterSkipRange() {
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).skipRange(1, 3).count());
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).skipRange(1, 3).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 4, 5 }, Stream.of(1, 2, 3, 4, 5).skipRange(1, 3).toArray());
        assertArrayEquals(new Integer[] { 4, 5 }, Stream.of(1, 2, 3, 4, 5).skipRange(1, 3).skip(1).toArray());
        assertEquals(N.toList(1, 4, 5), Stream.of(1, 2, 3, 4, 5).skipRange(1, 3).toList());
        assertEquals(N.toList(4, 5), Stream.of(1, 2, 3, 4, 5).skipRange(1, 3).skip(1).toList());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).map(e -> e).skipRange(1, 3).count());
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).map(e -> e).skipRange(1, 3).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).skipRange(1, 3).toArray());
        assertArrayEquals(new Integer[] { 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).skipRange(1, 3).skip(1).toArray());
        assertEquals(N.toList(1, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).skipRange(1, 3).toList());
        assertEquals(N.toList(4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).skipRange(1, 3).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterSkipUntil() {
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).skipUntil(i -> i >= 3).count());
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).skipUntil(i -> i >= 3).skip(1).count());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).skipUntil(i -> i >= 3).toArray());
        assertArrayEquals(new Integer[] { 4, 5 }, Stream.of(1, 2, 3, 4, 5).skipUntil(i -> i >= 3).skip(1).toArray());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).skipUntil(i -> i >= 3).toList());
        assertEquals(N.toList(4, 5), Stream.of(1, 2, 3, 4, 5).skipUntil(i -> i >= 3).skip(1).toList());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).map(e -> e).skipUntil(i -> i >= 3).count());
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).map(e -> e).skipUntil(i -> i >= 3).skip(1).count());
        assertArrayEquals(new Integer[] { 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).skipUntil(i -> i >= 3).toArray());
        assertArrayEquals(new Integer[] { 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).skipUntil(i -> i >= 3).skip(1).toArray());
        assertEquals(N.toList(3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).skipUntil(i -> i >= 3).toList());
        assertEquals(N.toList(4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).skipUntil(i -> i >= 3).skip(1).toList());
    }

    // slidingMap

    @Test
    public void testStreamCreatedAfterSlidingMap() {
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).slidingMap((a, b) -> (a == null ? 0 : a) + (b == null ? 0 : b)).count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).slidingMap((a, b) -> (a == null ? 0 : a) + (b == null ? 0 : b)).skip(1).count());
        assertArrayEquals(new Integer[] { 3, 5, 7, 9 }, Stream.of(1, 2, 3, 4, 5).slidingMap((a, b) -> (a == null ? 0 : a) + (b == null ? 0 : b)).toArray());
        assertArrayEquals(new Integer[] { 5, 7, 9 },
                Stream.of(1, 2, 3, 4, 5).slidingMap((a, b) -> (a == null ? 0 : a) + (b == null ? 0 : b)).skip(1).toArray());
        assertEquals(N.toList(3, 5, 7, 9), Stream.of(1, 2, 3, 4, 5).slidingMap((a, b) -> (a == null ? 0 : a) + (b == null ? 0 : b)).toList());
        assertEquals(N.toList(5, 7, 9), Stream.of(1, 2, 3, 4, 5).slidingMap((a, b) -> (a == null ? 0 : a) + (b == null ? 0 : b)).skip(1).toList());
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).map(e -> e).slidingMap((a, b) -> (a == null ? 0 : a) + (b == null ? 0 : b)).count());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).map(e -> e).slidingMap((a, b) -> (a == null ? 0 : a) + (b == null ? 0 : b)).skip(1).count());
        assertArrayEquals(new Integer[] { 3, 5, 7, 9 },
                Stream.of(1, 2, 3, 4, 5).map(e -> e).slidingMap((a, b) -> (a == null ? 0 : a) + (b == null ? 0 : b)).toArray());
        assertArrayEquals(new Integer[] { 5, 7, 9 },
                Stream.of(1, 2, 3, 4, 5).map(e -> e).slidingMap((a, b) -> (a == null ? 0 : a) + (b == null ? 0 : b)).skip(1).toArray());
        assertEquals(N.toList(3, 5, 7, 9), Stream.of(1, 2, 3, 4, 5).map(e -> e).slidingMap((a, b) -> (a == null ? 0 : a) + (b == null ? 0 : b)).toList());
        assertEquals(N.toList(5, 7, 9), Stream.of(1, 2, 3, 4, 5).map(e -> e).slidingMap((a, b) -> (a == null ? 0 : a) + (b == null ? 0 : b)).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterSlidingMapTri() {
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).slidingMap((a, b, c) -> (a == null ? 0 : a) + (b == null ? 0 : b) + (c == null ? 0 : c)).count());
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).slidingMap((a, b, c) -> (a == null ? 0 : a) + (b == null ? 0 : b) + (c == null ? 0 : c)).skip(1).count());
        assertArrayEquals(new Integer[] { 6, 9, 12 },
                Stream.of(1, 2, 3, 4, 5).slidingMap((a, b, c) -> (a == null ? 0 : a) + (b == null ? 0 : b) + (c == null ? 0 : c)).toArray());
        assertArrayEquals(new Integer[] { 9, 12 },
                Stream.of(1, 2, 3, 4, 5).slidingMap((a, b, c) -> (a == null ? 0 : a) + (b == null ? 0 : b) + (c == null ? 0 : c)).skip(1).toArray());
        assertEquals(N.toList(6, 9, 12),
                Stream.of(1, 2, 3, 4, 5).slidingMap((a, b, c) -> (a == null ? 0 : a) + (b == null ? 0 : b) + (c == null ? 0 : c)).toList());
        assertEquals(N.toList(9, 12),
                Stream.of(1, 2, 3, 4, 5).slidingMap((a, b, c) -> (a == null ? 0 : a) + (b == null ? 0 : b) + (c == null ? 0 : c)).skip(1).toList());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).map(e -> e).slidingMap((a, b, c) -> (a == null ? 0 : a) + (b == null ? 0 : b) + (c == null ? 0 : c)).count());
        assertEquals(2,
                Stream.of(1, 2, 3, 4, 5).map(e -> e).slidingMap((a, b, c) -> (a == null ? 0 : a) + (b == null ? 0 : b) + (c == null ? 0 : c)).skip(1).count());
        assertArrayEquals(new Integer[] { 6, 9, 12 },
                Stream.of(1, 2, 3, 4, 5).map(e -> e).slidingMap((a, b, c) -> (a == null ? 0 : a) + (b == null ? 0 : b) + (c == null ? 0 : c)).toArray());
        assertArrayEquals(new Integer[] { 9, 12 },
                Stream.of(1, 2, 3, 4, 5)
                        .map(e -> e)
                        .slidingMap((a, b, c) -> (a == null ? 0 : a) + (b == null ? 0 : b) + (c == null ? 0 : c))
                        .skip(1)
                        .toArray());
        assertEquals(N.toList(6, 9, 12),
                Stream.of(1, 2, 3, 4, 5).map(e -> e).slidingMap((a, b, c) -> (a == null ? 0 : a) + (b == null ? 0 : b) + (c == null ? 0 : c)).toList());
        assertEquals(N.toList(9, 12),
                Stream.of(1, 2, 3, 4, 5).map(e -> e).slidingMap((a, b, c) -> (a == null ? 0 : a) + (b == null ? 0 : b) + (c == null ? 0 : c)).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterSlidingMapTriWithIncrement() {
        assertEquals(2, Stream.of(1, 2, 3, 4, 5, 6).slidingMap(3, (a, b, c) -> (a == null ? 0 : a) + (b == null ? 0 : b) + (c == null ? 0 : c)).count());
        assertEquals(1,
                Stream.of(1, 2, 3, 4, 5, 6).slidingMap(3, (a, b, c) -> (a == null ? 0 : a) + (b == null ? 0 : b) + (c == null ? 0 : c)).skip(1).count());
        assertArrayEquals(new Integer[] { 6, 15 },
                Stream.of(1, 2, 3, 4, 5, 6).slidingMap(3, (a, b, c) -> (a == null ? 0 : a) + (b == null ? 0 : b) + (c == null ? 0 : c)).toArray());
        assertArrayEquals(new Integer[] { 15 },
                Stream.of(1, 2, 3, 4, 5, 6).slidingMap(3, (a, b, c) -> (a == null ? 0 : a) + (b == null ? 0 : b) + (c == null ? 0 : c)).skip(1).toArray());
        assertEquals(N.toList(6, 15),
                Stream.of(1, 2, 3, 4, 5, 6).slidingMap(3, (a, b, c) -> (a == null ? 0 : a) + (b == null ? 0 : b) + (c == null ? 0 : c)).toList());
        assertEquals(N.toList(15),
                Stream.of(1, 2, 3, 4, 5, 6).slidingMap(3, (a, b, c) -> (a == null ? 0 : a) + (b == null ? 0 : b) + (c == null ? 0 : c)).skip(1).toList());
        assertEquals(2,
                Stream.of(1, 2, 3, 4, 5, 6).map(e -> e).slidingMap(3, (a, b, c) -> (a == null ? 0 : a) + (b == null ? 0 : b) + (c == null ? 0 : c)).count());
        assertEquals(1,
                Stream.of(1, 2, 3, 4, 5, 6)
                        .map(e -> e)
                        .slidingMap(3, (a, b, c) -> (a == null ? 0 : a) + (b == null ? 0 : b) + (c == null ? 0 : c))
                        .skip(1)
                        .count());
        assertArrayEquals(new Integer[] { 6, 15 },
                Stream.of(1, 2, 3, 4, 5, 6).map(e -> e).slidingMap(3, (a, b, c) -> (a == null ? 0 : a) + (b == null ? 0 : b) + (c == null ? 0 : c)).toArray());
        assertArrayEquals(new Integer[] { 15 },
                Stream.of(1, 2, 3, 4, 5, 6)
                        .map(e -> e)
                        .slidingMap(3, (a, b, c) -> (a == null ? 0 : a) + (b == null ? 0 : b) + (c == null ? 0 : c))
                        .skip(1)
                        .toArray());
        assertEquals(N.toList(6, 15),
                Stream.of(1, 2, 3, 4, 5, 6).map(e -> e).slidingMap(3, (a, b, c) -> (a == null ? 0 : a) + (b == null ? 0 : b) + (c == null ? 0 : c)).toList());
        assertEquals(N.toList(15),
                Stream.of(1, 2, 3, 4, 5, 6)
                        .map(e -> e)
                        .slidingMap(3, (a, b, c) -> (a == null ? 0 : a) + (b == null ? 0 : b) + (c == null ? 0 : c))
                        .skip(1)
                        .toList());
    }

    @Test
    public void testStreamCreatedAfterSlidingMapTriWithIncrementAndIgnore() {
        assertEquals(2, Stream.of(1, 2, 3, 4, 5, 6).slidingMap(3, true, (a, b, c) -> a + b + c).count());
        assertEquals(1, Stream.of(1, 2, 3, 4, 5, 6).slidingMap(3, true, (a, b, c) -> a + b + c).skip(1).count());
        assertArrayEquals(new Integer[] { 6, 15 }, Stream.of(1, 2, 3, 4, 5, 6).slidingMap(3, true, (a, b, c) -> a + b + c).toArray());
        assertArrayEquals(new Integer[] { 15 }, Stream.of(1, 2, 3, 4, 5, 6).slidingMap(3, true, (a, b, c) -> a + b + c).skip(1).toArray());
        assertEquals(N.toList(6, 15), Stream.of(1, 2, 3, 4, 5, 6).slidingMap(3, true, (a, b, c) -> a + b + c).toList());
        assertEquals(N.toList(15), Stream.of(1, 2, 3, 4, 5, 6).slidingMap(3, true, (a, b, c) -> a + b + c).skip(1).toList());
        assertEquals(2, Stream.of(1, 2, 3, 4, 5, 6).map(e -> e).slidingMap(3, true, (a, b, c) -> a + b + c).count());
        assertEquals(1, Stream.of(1, 2, 3, 4, 5, 6).map(e -> e).slidingMap(3, true, (a, b, c) -> a + b + c).skip(1).count());
        assertArrayEquals(new Integer[] { 6, 15 }, Stream.of(1, 2, 3, 4, 5, 6).map(e -> e).slidingMap(3, true, (a, b, c) -> a + b + c).toArray());
        assertArrayEquals(new Integer[] { 15 }, Stream.of(1, 2, 3, 4, 5, 6).map(e -> e).slidingMap(3, true, (a, b, c) -> a + b + c).skip(1).toArray());
        assertEquals(N.toList(6, 15), Stream.of(1, 2, 3, 4, 5, 6).map(e -> e).slidingMap(3, true, (a, b, c) -> a + b + c).toList());
        assertEquals(N.toList(15), Stream.of(1, 2, 3, 4, 5, 6).map(e -> e).slidingMap(3, true, (a, b, c) -> a + b + c).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterSlidingMapWithIncrement() {
        assertEquals(3, Stream.of(1, 2, 3, 4, 5, 6).slidingMap(2, (a, b) -> (a == null ? 0 : a) + (b == null ? 0 : b)).count());
        assertEquals(2, Stream.of(1, 2, 3, 4, 5, 6).slidingMap(2, (a, b) -> (a == null ? 0 : a) + (b == null ? 0 : b)).skip(1).count());
        assertArrayEquals(new Integer[] { 3, 7, 11 }, Stream.of(1, 2, 3, 4, 5, 6).slidingMap(2, (a, b) -> (a == null ? 0 : a) + (b == null ? 0 : b)).toArray());
        assertArrayEquals(new Integer[] { 7, 11 },
                Stream.of(1, 2, 3, 4, 5, 6).slidingMap(2, (a, b) -> (a == null ? 0 : a) + (b == null ? 0 : b)).skip(1).toArray());
        assertEquals(N.toList(3, 7, 11), Stream.of(1, 2, 3, 4, 5, 6).slidingMap(2, (a, b) -> (a == null ? 0 : a) + (b == null ? 0 : b)).toList());
        assertEquals(N.toList(7, 11), Stream.of(1, 2, 3, 4, 5, 6).slidingMap(2, (a, b) -> (a == null ? 0 : a) + (b == null ? 0 : b)).skip(1).toList());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5, 6).map(e -> e).slidingMap(2, (a, b) -> (a == null ? 0 : a) + (b == null ? 0 : b)).count());
        assertEquals(2, Stream.of(1, 2, 3, 4, 5, 6).map(e -> e).slidingMap(2, (a, b) -> (a == null ? 0 : a) + (b == null ? 0 : b)).skip(1).count());
        assertArrayEquals(new Integer[] { 3, 7, 11 },
                Stream.of(1, 2, 3, 4, 5, 6).map(e -> e).slidingMap(2, (a, b) -> (a == null ? 0 : a) + (b == null ? 0 : b)).toArray());
        assertArrayEquals(new Integer[] { 7, 11 },
                Stream.of(1, 2, 3, 4, 5, 6).map(e -> e).slidingMap(2, (a, b) -> (a == null ? 0 : a) + (b == null ? 0 : b)).skip(1).toArray());
        assertEquals(N.toList(3, 7, 11), Stream.of(1, 2, 3, 4, 5, 6).map(e -> e).slidingMap(2, (a, b) -> (a == null ? 0 : a) + (b == null ? 0 : b)).toList());
        assertEquals(N.toList(7, 11),
                Stream.of(1, 2, 3, 4, 5, 6).map(e -> e).slidingMap(2, (a, b) -> (a == null ? 0 : a) + (b == null ? 0 : b)).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterSlidingMapWithIncrementAndIgnore() {
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).slidingMap(2, true, (a, b) -> a + b).count());
        assertEquals(1, Stream.of(1, 2, 3, 4, 5).slidingMap(2, true, (a, b) -> a + b).skip(1).count());
        assertArrayEquals(new Integer[] { 3, 7 }, Stream.of(1, 2, 3, 4, 5).slidingMap(2, true, (a, b) -> a + b).toArray());
        assertArrayEquals(new Integer[] { 7 }, Stream.of(1, 2, 3, 4, 5).slidingMap(2, true, (a, b) -> a + b).skip(1).toArray());
        assertEquals(N.toList(3, 7), Stream.of(1, 2, 3, 4, 5).slidingMap(2, true, (a, b) -> a + b).toList());
        assertEquals(N.toList(7), Stream.of(1, 2, 3, 4, 5).slidingMap(2, true, (a, b) -> a + b).skip(1).toList());
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).map(e -> e).slidingMap(2, true, (a, b) -> a + b).count());
        assertEquals(1, Stream.of(1, 2, 3, 4, 5).map(e -> e).slidingMap(2, true, (a, b) -> a + b).skip(1).count());
        assertArrayEquals(new Integer[] { 3, 7 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).slidingMap(2, true, (a, b) -> a + b).toArray());
        assertArrayEquals(new Integer[] { 7 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).slidingMap(2, true, (a, b) -> a + b).skip(1).toArray());
        assertEquals(N.toList(3, 7), Stream.of(1, 2, 3, 4, 5).map(e -> e).slidingMap(2, true, (a, b) -> a + b).toList());
        assertEquals(N.toList(7), Stream.of(1, 2, 3, 4, 5).map(e -> e).slidingMap(2, true, (a, b) -> a + b).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterSorted() {
        assertEquals(5, Stream.of(5, 3, 1, 4, 2).sorted().count());
        assertEquals(4, Stream.of(5, 3, 1, 4, 2).sorted().skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(5, 3, 1, 4, 2).sorted().toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4, 5 }, Stream.of(5, 3, 1, 4, 2).sorted().skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(5, 3, 1, 4, 2).sorted().toList());
        assertEquals(N.toList(2, 3, 4, 5), Stream.of(5, 3, 1, 4, 2).sorted().skip(1).toList());
        assertEquals(5, Stream.of(5, 3, 1, 4, 2).map(e -> e).sorted().count());
        assertEquals(4, Stream.of(5, 3, 1, 4, 2).map(e -> e).sorted().skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(5, 3, 1, 4, 2).map(e -> e).sorted().toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4, 5 }, Stream.of(5, 3, 1, 4, 2).map(e -> e).sorted().skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(5, 3, 1, 4, 2).map(e -> e).sorted().toList());
        assertEquals(N.toList(2, 3, 4, 5), Stream.of(5, 3, 1, 4, 2).map(e -> e).sorted().skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterSortedByComparator() {
        assertEquals(5, Stream.of(5, 3, 1, 4, 2).sorted(Comparator.naturalOrder()).count());
        assertEquals(4, Stream.of(5, 3, 1, 4, 2).sorted(Comparator.naturalOrder()).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(5, 3, 1, 4, 2).sorted(Comparator.naturalOrder()).toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4, 5 }, Stream.of(5, 3, 1, 4, 2).sorted(Comparator.naturalOrder()).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(5, 3, 1, 4, 2).sorted(Comparator.naturalOrder()).toList());
        assertEquals(N.toList(2, 3, 4, 5), Stream.of(5, 3, 1, 4, 2).sorted(Comparator.naturalOrder()).skip(1).toList());
        assertEquals(5, Stream.of(5, 3, 1, 4, 2).map(e -> e).sorted(Comparator.naturalOrder()).count());
        assertEquals(4, Stream.of(5, 3, 1, 4, 2).map(e -> e).sorted(Comparator.naturalOrder()).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(5, 3, 1, 4, 2).map(e -> e).sorted(Comparator.naturalOrder()).toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4, 5 }, Stream.of(5, 3, 1, 4, 2).map(e -> e).sorted(Comparator.naturalOrder()).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(5, 3, 1, 4, 2).map(e -> e).sorted(Comparator.naturalOrder()).toList());
        assertEquals(N.toList(2, 3, 4, 5), Stream.of(5, 3, 1, 4, 2).map(e -> e).sorted(Comparator.naturalOrder()).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterSortedBy() {
        assertEquals(3, Stream.of("bb", "a", "ccc").sortedBy(String::length).count());
        assertEquals(2, Stream.of("bb", "a", "ccc").sortedBy(String::length).skip(1).count());
        assertArrayEquals(new String[] { "a", "bb", "ccc" }, Stream.of("bb", "a", "ccc").sortedBy(String::length).toArray());
        assertArrayEquals(new String[] { "bb", "ccc" }, Stream.of("bb", "a", "ccc").sortedBy(String::length).skip(1).toArray());
        assertEquals(N.toList("a", "bb", "ccc"), Stream.of("bb", "a", "ccc").sortedBy(String::length).toList());
        assertEquals(N.toList("bb", "ccc"), Stream.of("bb", "a", "ccc").sortedBy(String::length).skip(1).toList());
        assertEquals(3, Stream.of("bb", "a", "ccc").map(e -> e).sortedBy(String::length).count());
        assertEquals(2, Stream.of("bb", "a", "ccc").map(e -> e).sortedBy(String::length).skip(1).count());
        assertArrayEquals(new String[] { "a", "bb", "ccc" }, Stream.of("bb", "a", "ccc").map(e -> e).sortedBy(String::length).toArray());
        assertArrayEquals(new String[] { "bb", "ccc" }, Stream.of("bb", "a", "ccc").map(e -> e).sortedBy(String::length).skip(1).toArray());
        assertEquals(N.toList("a", "bb", "ccc"), Stream.of("bb", "a", "ccc").map(e -> e).sortedBy(String::length).toList());
        assertEquals(N.toList("bb", "ccc"), Stream.of("bb", "a", "ccc").map(e -> e).sortedBy(String::length).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterSortedByDouble() {
        assertEquals(3, Stream.of("bb", "a", "ccc").sortedByDouble(s -> (double) s.length()).count());
        assertEquals(2, Stream.of("bb", "a", "ccc").sortedByDouble(s -> (double) s.length()).skip(1).count());
        assertArrayEquals(new String[] { "a", "bb", "ccc" }, Stream.of("bb", "a", "ccc").sortedByDouble(s -> (double) s.length()).toArray());
        assertArrayEquals(new String[] { "bb", "ccc" }, Stream.of("bb", "a", "ccc").sortedByDouble(s -> (double) s.length()).skip(1).toArray());
        assertEquals(N.toList("a", "bb", "ccc"), Stream.of("bb", "a", "ccc").sortedByDouble(s -> (double) s.length()).toList());
        assertEquals(N.toList("bb", "ccc"), Stream.of("bb", "a", "ccc").sortedByDouble(s -> (double) s.length()).skip(1).toList());
        assertEquals(3, Stream.of("bb", "a", "ccc").map(e -> e).sortedByDouble(s -> (double) s.length()).count());
        assertEquals(2, Stream.of("bb", "a", "ccc").map(e -> e).sortedByDouble(s -> (double) s.length()).skip(1).count());
        assertArrayEquals(new String[] { "a", "bb", "ccc" }, Stream.of("bb", "a", "ccc").map(e -> e).sortedByDouble(s -> (double) s.length()).toArray());
        assertArrayEquals(new String[] { "bb", "ccc" }, Stream.of("bb", "a", "ccc").map(e -> e).sortedByDouble(s -> (double) s.length()).skip(1).toArray());
        assertEquals(N.toList("a", "bb", "ccc"), Stream.of("bb", "a", "ccc").map(e -> e).sortedByDouble(s -> (double) s.length()).toList());
        assertEquals(N.toList("bb", "ccc"), Stream.of("bb", "a", "ccc").map(e -> e).sortedByDouble(s -> (double) s.length()).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterSortedByInt() {
        assertEquals(3, Stream.of("bb", "a", "ccc").sortedByInt(String::length).count());
        assertEquals(2, Stream.of("bb", "a", "ccc").sortedByInt(String::length).skip(1).count());
        assertArrayEquals(new String[] { "a", "bb", "ccc" }, Stream.of("bb", "a", "ccc").sortedByInt(String::length).toArray());
        assertArrayEquals(new String[] { "bb", "ccc" }, Stream.of("bb", "a", "ccc").sortedByInt(String::length).skip(1).toArray());
        assertEquals(N.toList("a", "bb", "ccc"), Stream.of("bb", "a", "ccc").sortedByInt(String::length).toList());
        assertEquals(N.toList("bb", "ccc"), Stream.of("bb", "a", "ccc").sortedByInt(String::length).skip(1).toList());
        assertEquals(3, Stream.of("bb", "a", "ccc").map(e -> e).sortedByInt(String::length).count());
        assertEquals(2, Stream.of("bb", "a", "ccc").map(e -> e).sortedByInt(String::length).skip(1).count());
        assertArrayEquals(new String[] { "a", "bb", "ccc" }, Stream.of("bb", "a", "ccc").map(e -> e).sortedByInt(String::length).toArray());
        assertArrayEquals(new String[] { "bb", "ccc" }, Stream.of("bb", "a", "ccc").map(e -> e).sortedByInt(String::length).skip(1).toArray());
        assertEquals(N.toList("a", "bb", "ccc"), Stream.of("bb", "a", "ccc").map(e -> e).sortedByInt(String::length).toList());
        assertEquals(N.toList("bb", "ccc"), Stream.of("bb", "a", "ccc").map(e -> e).sortedByInt(String::length).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterSortedByLong() {
        assertEquals(3, Stream.of("bb", "a", "ccc").sortedByLong(s -> (long) s.length()).count());
        assertEquals(2, Stream.of("bb", "a", "ccc").sortedByLong(s -> (long) s.length()).skip(1).count());
        assertArrayEquals(new String[] { "a", "bb", "ccc" }, Stream.of("bb", "a", "ccc").sortedByLong(s -> (long) s.length()).toArray());
        assertArrayEquals(new String[] { "bb", "ccc" }, Stream.of("bb", "a", "ccc").sortedByLong(s -> (long) s.length()).skip(1).toArray());
        assertEquals(N.toList("a", "bb", "ccc"), Stream.of("bb", "a", "ccc").sortedByLong(s -> (long) s.length()).toList());
        assertEquals(N.toList("bb", "ccc"), Stream.of("bb", "a", "ccc").sortedByLong(s -> (long) s.length()).skip(1).toList());
        assertEquals(3, Stream.of("bb", "a", "ccc").map(e -> e).sortedByLong(s -> (long) s.length()).count());
        assertEquals(2, Stream.of("bb", "a", "ccc").map(e -> e).sortedByLong(s -> (long) s.length()).skip(1).count());
        assertArrayEquals(new String[] { "a", "bb", "ccc" }, Stream.of("bb", "a", "ccc").map(e -> e).sortedByLong(s -> (long) s.length()).toArray());
        assertArrayEquals(new String[] { "bb", "ccc" }, Stream.of("bb", "a", "ccc").map(e -> e).sortedByLong(s -> (long) s.length()).skip(1).toArray());
        assertEquals(N.toList("a", "bb", "ccc"), Stream.of("bb", "a", "ccc").map(e -> e).sortedByLong(s -> (long) s.length()).toList());
        assertEquals(N.toList("bb", "ccc"), Stream.of("bb", "a", "ccc").map(e -> e).sortedByLong(s -> (long) s.length()).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterStep() {
        assertEquals(3, Stream.of(1, 2, 3, 4, 5, 6).step(2).count());
        assertEquals(2, Stream.of(1, 2, 3, 4, 5, 6).step(2).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 3, 5 }, Stream.of(1, 2, 3, 4, 5, 6).step(2).toArray());
        assertArrayEquals(new Integer[] { 3, 5 }, Stream.of(1, 2, 3, 4, 5, 6).step(2).skip(1).toArray());
        assertEquals(N.toList(1, 3, 5), Stream.of(1, 2, 3, 4, 5, 6).step(2).toList());
        assertEquals(N.toList(3, 5), Stream.of(1, 2, 3, 4, 5, 6).step(2).skip(1).toList());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5, 6).map(e -> e).step(2).count());
        assertEquals(2, Stream.of(1, 2, 3, 4, 5, 6).map(e -> e).step(2).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 3, 5 }, Stream.of(1, 2, 3, 4, 5, 6).map(e -> e).step(2).toArray());
        assertArrayEquals(new Integer[] { 3, 5 }, Stream.of(1, 2, 3, 4, 5, 6).map(e -> e).step(2).skip(1).toArray());
        assertEquals(N.toList(1, 3, 5), Stream.of(1, 2, 3, 4, 5, 6).map(e -> e).step(2).toList());
        assertEquals(N.toList(3, 5), Stream.of(1, 2, 3, 4, 5, 6).map(e -> e).step(2).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterFlattMap() {
        assertEquals(6, Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).flattMap(l -> l.stream()).count());
        assertEquals(5, Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).flattMap(l -> l.stream()).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5, 6 },
                Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).flattMap(l -> l.stream()).toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4, 5, 6 },
                Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).flattMap(l -> l.stream()).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5, 6), Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).flattMap(l -> l.stream()).toList());
        assertEquals(N.toList(2, 3, 4, 5, 6),
                Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).flattMap(l -> l.stream()).skip(1).toList());
        assertEquals(6, Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).map(e -> e).flattMap(l -> l.stream()).count());
        assertEquals(5, Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).map(e -> e).flattMap(l -> l.stream()).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5, 6 },
                Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).map(e -> e).flattMap(l -> l.stream()).toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4, 5, 6 },
                Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).map(e -> e).flattMap(l -> l.stream()).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5, 6),
                Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).map(e -> e).flattMap(l -> l.stream()).toList());
        assertEquals(N.toList(2, 3, 4, 5, 6),
                Stream.of(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)).map(e -> e).flattMap(l -> l.stream()).skip(1).toList());
    }

    @Test
    public void testStreamArgJoinsWithEmptyLeftKeepRightRows() {
        // regression: the right-side rows were only materialized inside the flatMap mapper, which
        // never runs for an empty left stream, so full/right joins silently returned []
        final List<Pair<Integer, Integer>> full = Stream.<Integer> empty()
                .fullJoin(Stream.of(10, 20), Fn.identity(), Fn.identity(), (t, u) -> Pair.of(t, u))
                .toList();
        assertEquals(N.asList(Pair.of((Integer) null, 10), Pair.of((Integer) null, 20)), full);

        final List<Pair<Integer, Integer>> rightJoined = Stream.<Integer> empty()
                .rightJoin(Stream.of(10, 20), Fn.identity(), Fn.identity(), (t, u) -> Pair.of(t, u))
                .toList();
        assertEquals(N.asList(Pair.of((Integer) null, 10), Pair.of((Integer) null, 20)), rightJoined);
    }

    @Test
    public void testStreamCreatedAfterOnEach() {
        List<Integer> list = new ArrayList<>();
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).peek(list::add).count());
        list.clear();
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).peek(list::add).skip(1).count());
        list.clear();
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).peek(list::add).toArray());
        list.clear();
        assertArrayEquals(new Integer[] { 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).peek(list::add).skip(1).toArray());
        list.clear();
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).peek(list::add).toList());
        list.clear();
        assertEquals(N.toList(2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).peek(list::add).skip(1).toList());
    }

    @Test
    public void testStreamEx_AbstractClass() {
        try {
            Class<?> streamExClass = Stream.StreamEx.class;
            assertTrue(java.lang.reflect.Modifier.isAbstract(streamExClass.getModifiers()));

            assertEquals(Stream.class, streamExClass.getSuperclass());

            assertEquals(0, streamExClass.getConstructors().length);
        } catch (Exception e) {
            fail("Failed to verify StreamEx class structure: " + e.getMessage());
        }
    }

    @Test
    public void testStreamEx_Inheritance() {
        assertTrue(Stream.StreamEx.class.getSuperclass().equals(Stream.class));
    }

    @Test
    @Timeout(10)
    public void testStreamState_SortingAndComparator() throws Exception {
        Stream.of(3, 1, 4, 1, 5).sorted().addSubscriber(s -> {
            s.forEach(subscriberStreamResults::add);
        }).forEach(x -> {
            mainStreamResults.add(x);
        });

        assertEquals(Arrays.asList(1, 1, 3, 4, 5), mainStreamResults);
        assertEquals(Arrays.asList(1, 1, 3, 4, 5), subscriberStreamResults);
    }

    @Test
    public void testStreamWithNullHandling() {
        List<String> input = Arrays.asList("a", null, "b", null, "c");

        List<String> result = createStream(input).filter(Objects::nonNull).map(String::toUpperCase).toList();

        assertEquals(Arrays.asList("A", "B", "C"), result);
    }

    @Test
    public void testStreamCreatedAfterSymmetricDifference() {
        assertEquals(4, Stream.of(1, 2, 3).symmetricDifference(Arrays.asList(3, 4, 5)).count());
        assertEquals(3, Stream.of(1, 2, 3).symmetricDifference(Arrays.asList(3, 4, 5)).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 4, 5 }, Stream.of(1, 2, 3).symmetricDifference(Arrays.asList(3, 4, 5)).toArray());
        assertArrayEquals(new Integer[] { 2, 4, 5 }, Stream.of(1, 2, 3).symmetricDifference(Arrays.asList(3, 4, 5)).skip(1).toArray());
        assertEquals(N.toList(1, 2, 4, 5), Stream.of(1, 2, 3).symmetricDifference(Arrays.asList(3, 4, 5)).toList());
        assertEquals(N.toList(2, 4, 5), Stream.of(1, 2, 3).symmetricDifference(Arrays.asList(3, 4, 5)).skip(1).toList());
        assertEquals(4, Stream.of(1, 2, 3).map(e -> e).symmetricDifference(Arrays.asList(3, 4, 5)).count());
        assertEquals(3, Stream.of(1, 2, 3).map(e -> e).symmetricDifference(Arrays.asList(3, 4, 5)).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 4, 5 }, Stream.of(1, 2, 3).map(e -> e).symmetricDifference(Arrays.asList(3, 4, 5)).toArray());
        assertArrayEquals(new Integer[] { 2, 4, 5 }, Stream.of(1, 2, 3).map(e -> e).symmetricDifference(Arrays.asList(3, 4, 5)).skip(1).toArray());
        assertEquals(N.toList(1, 2, 4, 5), Stream.of(1, 2, 3).map(e -> e).symmetricDifference(Arrays.asList(3, 4, 5)).toList());
        assertEquals(N.toList(2, 4, 5), Stream.of(1, 2, 3).map(e -> e).symmetricDifference(Arrays.asList(3, 4, 5)).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterTakeLast() {
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).takeLast(2).count());
        assertEquals(1, Stream.of(1, 2, 3, 4, 5).takeLast(2).skip(1).count());
        assertArrayEquals(new Integer[] { 4, 5 }, Stream.of(1, 2, 3, 4, 5).takeLast(2).toArray());
        assertArrayEquals(new Integer[] { 5 }, Stream.of(1, 2, 3, 4, 5).takeLast(2).skip(1).toArray());
        assertEquals(N.toList(4, 5), Stream.of(1, 2, 3, 4, 5).takeLast(2).toList());
        assertEquals(N.toList(5), Stream.of(1, 2, 3, 4, 5).takeLast(2).skip(1).toList());
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).map(e -> e).takeLast(2).count());
        assertEquals(1, Stream.of(1, 2, 3, 4, 5).map(e -> e).takeLast(2).skip(1).count());
        assertArrayEquals(new Integer[] { 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).takeLast(2).toArray());
        assertArrayEquals(new Integer[] { 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).takeLast(2).skip(1).toArray());
        assertEquals(N.toList(4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).takeLast(2).toList());
        assertEquals(N.toList(5), Stream.of(1, 2, 3, 4, 5).map(e -> e).takeLast(2).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterTakeWhile() {
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).takeWhile(i -> i < 3).count());
        assertEquals(1, Stream.of(1, 2, 3, 4, 5).takeWhile(i -> i < 3).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2 }, Stream.of(1, 2, 3, 4, 5).takeWhile(i -> i < 3).toArray());
        assertArrayEquals(new Integer[] { 2 }, Stream.of(1, 2, 3, 4, 5).takeWhile(i -> i < 3).skip(1).toArray());
        assertEquals(N.toList(1, 2), Stream.of(1, 2, 3, 4, 5).takeWhile(i -> i < 3).toList());
        assertEquals(N.toList(2), Stream.of(1, 2, 3, 4, 5).takeWhile(i -> i < 3).skip(1).toList());
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).map(e -> e).takeWhile(i -> i < 3).count());
        assertEquals(1, Stream.of(1, 2, 3, 4, 5).map(e -> e).takeWhile(i -> i < 3).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).takeWhile(i -> i < 3).toArray());
        assertArrayEquals(new Integer[] { 2 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).takeWhile(i -> i < 3).skip(1).toArray());
        assertEquals(N.toList(1, 2), Stream.of(1, 2, 3, 4, 5).map(e -> e).takeWhile(i -> i < 3).toList());
        assertEquals(N.toList(2), Stream.of(1, 2, 3, 4, 5).map(e -> e).takeWhile(i -> i < 3).skip(1).toList());
    }

    @Test
    public void testThreadSafety() throws InterruptedException {
        BlockingQueue<Integer> queue = new ArrayBlockingQueue<>(1000);

        Thread producer = new Thread(() -> {
            for (int i = 0; i < 100; i++) {
                try {
                    queue.put(i);
                    Thread.sleep(1);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        });

        producer.start();

        List<Integer> consumed = Stream.observe(queue, Duration.ofMillis(500)).filter(n -> n % 2 == 0).toList();

        producer.join();

        assertTrue(consumed.size() > 0);
        assertTrue(consumed.stream().allMatch(n -> n % 2 == 0));
    }

    // throwIfEmpty

    @Test
    public void testStreamCreatedAfterThrowIfEmpty() {
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).throwIfEmpty().count());
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).throwIfEmpty().skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).throwIfEmpty().toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).throwIfEmpty().skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).throwIfEmpty().toList());
        assertEquals(N.toList(2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).throwIfEmpty().skip(1).toList());
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).throwIfEmpty().count());
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).map(e -> e).throwIfEmpty().skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).throwIfEmpty().toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).throwIfEmpty().skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).throwIfEmpty().toList());
        assertEquals(N.toList(2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).throwIfEmpty().skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterThrowIfEmptyWithSupplier() {
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).throwIfEmpty(() -> new RuntimeException("Empty!")).count());
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).throwIfEmpty(() -> new RuntimeException("Empty!")).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).throwIfEmpty(() -> new RuntimeException("Empty!")).toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).throwIfEmpty(() -> new RuntimeException("Empty!")).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).throwIfEmpty(() -> new RuntimeException("Empty!")).toList());
        assertEquals(N.toList(2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).throwIfEmpty(() -> new RuntimeException("Empty!")).skip(1).toList());
        assertEquals(5, Stream.of(1, 2, 3, 4, 5).map(e -> e).throwIfEmpty(() -> new RuntimeException("Empty!")).count());
        assertEquals(4, Stream.of(1, 2, 3, 4, 5).map(e -> e).throwIfEmpty(() -> new RuntimeException("Empty!")).skip(1).count());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, Stream.of(1, 2, 3, 4, 5).map(e -> e).throwIfEmpty(() -> new RuntimeException("Empty!")).toArray());
        assertArrayEquals(new Integer[] { 2, 3, 4, 5 },
                Stream.of(1, 2, 3, 4, 5).map(e -> e).throwIfEmpty(() -> new RuntimeException("Empty!")).skip(1).toArray());
        assertEquals(N.toList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).throwIfEmpty(() -> new RuntimeException("Empty!")).toList());
        assertEquals(N.toList(2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).map(e -> e).throwIfEmpty(() -> new RuntimeException("Empty!")).skip(1).toList());
    }

    @Test
    public void testThrowIfEmpty() {
        assertThrows(NoSuchElementException.class, () -> Stream.empty().throwIfEmpty().count());
    }

    @Test
    public void testThrowIfEmptyNonEmpty() {
        assertEquals(3, Stream.of(1, 2, 3).throwIfEmpty().count());
    }

    @Test
    public void testThrowIfEmptyWithSupplier() {
        assertThrows(IllegalStateException.class, () -> Stream.empty().throwIfEmpty(IllegalStateException::new).count());
    }

    @Test
    public void test_advance_toArray() {
        {
            boolean[] a = new boolean[] { true, false, true, false, true };
            assertArrayEquals(Array.box(a), Stream.of(a).toArray());
            Boolean[] ret = Stream.of(a).step(2).toArray(Boolean[]::new);
            assertArrayEquals(new Boolean[] { true, true, true }, ret);
        }
        {
            char[] a = new char[] { 'a', 'b', 'c', 'd', 'e' };
            assertArrayEquals(Array.box(a), Stream.of(a).toArray());
            Character[] ret = Stream.of(a).step(2).toArray(Character[]::new);
            assertArrayEquals(new Character[] { 'a', 'c', 'e' }, ret);
        }
        {
            byte[] a = new byte[] { 1, 2, 3, 4, 5 };
            assertArrayEquals(Array.box(a), Stream.of(a).toArray());
            Byte[] ret = Stream.of(a).step(2).toArray(Byte[]::new);
            assertArrayEquals(new Byte[] { 1, 3, 5 }, ret);
        }
        {
            short[] a = new short[] { 1, 2, 3, 4, 5 };
            assertArrayEquals(Array.box(a), Stream.of(a).toArray());
            Short[] ret = Stream.of(a).step(2).toArray(Short[]::new);
            assertArrayEquals(new Short[] { 1, 3, 5 }, ret);
        }
        {
            int[] a = new int[] { 1, 2, 3, 4, 5 };
            assertArrayEquals(Array.box(a), Stream.of(a).toArray());
            Integer[] ret = Stream.of(a).step(2).toArray(Integer[]::new);
            assertArrayEquals(new Integer[] { 1, 3, 5 }, ret);
        }
        {
            long[] a = new long[] { 1, 2, 3, 4, 5 };
            assertArrayEquals(Array.box(a), Stream.of(a).toArray());
            Long[] ret = Stream.of(a).step(2).toArray(Long[]::new);
            assertArrayEquals(new Long[] { 1l, 3l, 5l }, ret);
        }
        {
            float[] a = new float[] { 1, 2, 3, 4, 5 };
            assertArrayEquals(Array.box(a), Stream.of(a).toArray());
            Float[] ret = Stream.of(a).step(2).toArray(Float[]::new);
            assertArrayEquals(new Float[] { 1f, 3f, 5f }, ret);
        }
        {
            double[] a = new double[] { 1, 2, 3, 4, 5 };
            assertArrayEquals(Array.box(a), Stream.of(a).toArray());
            Double[] ret = Stream.of(a).step(2).toArray(Double[]::new);
            assertArrayEquals(new Double[] { 1d, 3d, 5d }, ret);
        }
        {
            String[] a = new String[] { "1", "2", "3", "4", "5" };
            assertArrayEquals(a, Stream.of(a).toArray());
            String[] ret = Stream.of(a).step(2).toArray(String[]::new);
            assertArrayEquals(new String[] { "1", "3", "5" }, ret);
        }
    }

    @Test
    public void testFastPathToArrayNullTerminatesOversizedArray() {
        final Boolean[] booleans = { null, null, Boolean.TRUE };
        assertSame(booleans, Stream.of(new boolean[] { true, false }).iteratorEx().toArray(booleans));
        assertArrayEquals(new Boolean[] { Boolean.TRUE, Boolean.FALSE, null }, booleans);

        final Byte[] bytes = { null, null, (byte) 9 };
        assertSame(bytes, Stream.of(new byte[] { 1, 2 }).iteratorEx().toArray(bytes));
        assertArrayEquals(new Byte[] { (byte) 1, (byte) 2, null }, bytes);

        final String[] repeated = { null, null, "stale" };
        assertSame(repeated, Stream.repeat("x", 2).iteratorEx().toArray(repeated));
        assertArrayEquals(new String[] { "x", "x", null }, repeated);
    }

    @Test
    public void testStreamCreatedAfterTop() {
        assertEquals(3, Stream.of(5, 3, 1, 4, 2).top(3).count());
        assertEquals(2, Stream.of(5, 3, 1, 4, 2).top(3).skip(1).count());
        assertArrayEquals(new Integer[] { 3, 5, 4 }, Stream.of(5, 3, 1, 4, 2).top(3).toArray());
        assertArrayEquals(new Integer[] { 5, 4 }, Stream.of(5, 3, 1, 4, 2).top(3).skip(1).toArray());
        assertEquals(N.toList(3, 5, 4), Stream.of(5, 3, 1, 4, 2).top(3).toList());
        assertEquals(N.toList(5, 4), Stream.of(5, 3, 1, 4, 2).top(3).skip(1).toList());
        assertEquals(3, Stream.of(5, 3, 1, 4, 2).map(e -> e).top(3).count());
        assertEquals(2, Stream.of(5, 3, 1, 4, 2).map(e -> e).top(3).skip(1).count());
        assertArrayEquals(new Integer[] { 3, 5, 4 }, Stream.of(5, 3, 1, 4, 2).map(e -> e).top(3).toArray());
        assertArrayEquals(new Integer[] { 5, 4 }, Stream.of(5, 3, 1, 4, 2).map(e -> e).top(3).skip(1).toArray());
        assertEquals(N.toList(3, 5, 4), Stream.of(5, 3, 1, 4, 2).map(e -> e).top(3).toList());
        assertEquals(N.toList(5, 4), Stream.of(5, 3, 1, 4, 2).map(e -> e).top(3).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterTopWithComparator() {
        assertEquals(3, Stream.of(5, 3, 1, 4, 2).top(3, Comparator.naturalOrder()).count());
        assertEquals(2, Stream.of(5, 3, 1, 4, 2).top(3, Comparator.naturalOrder()).skip(1).count());
        assertArrayEquals(new Integer[] { 3, 5, 4 }, Stream.of(5, 3, 1, 4, 2).top(3, Comparator.naturalOrder()).toArray());
        assertArrayEquals(new Integer[] { 5, 4 }, Stream.of(5, 3, 1, 4, 2).top(3, Comparator.naturalOrder()).skip(1).toArray());
        assertEquals(N.toList(3, 5, 4), Stream.of(5, 3, 1, 4, 2).top(3, Comparator.naturalOrder()).toList());
        assertEquals(N.toList(5, 4), Stream.of(5, 3, 1, 4, 2).top(3, Comparator.naturalOrder()).skip(1).toList());
        assertEquals(3, Stream.of(5, 3, 1, 4, 2).map(e -> e).top(3, Comparator.naturalOrder()).count());
        assertEquals(2, Stream.of(5, 3, 1, 4, 2).map(e -> e).top(3, Comparator.naturalOrder()).skip(1).count());
        assertArrayEquals(new Integer[] { 3, 5, 4 }, Stream.of(5, 3, 1, 4, 2).map(e -> e).top(3, Comparator.naturalOrder()).toArray());
        assertArrayEquals(new Integer[] { 5, 4 }, Stream.of(5, 3, 1, 4, 2).map(e -> e).top(3, Comparator.naturalOrder()).skip(1).toArray());
        assertEquals(N.toList(3, 5, 4), Stream.of(5, 3, 1, 4, 2).map(e -> e).top(3, Comparator.naturalOrder()).toList());
        assertEquals(N.toList(5, 4), Stream.of(5, 3, 1, 4, 2).map(e -> e).top(3, Comparator.naturalOrder()).skip(1).toList());
    }

    @Test
    public void testTimeBasedSlidingWindow_noDuplicatesAcrossOverlappingWindows() {
        // regression: next()'s pull loop queued an element belonging to a future window AND kept it as
        // timedNext, so overlapping windows accumulated it twice and re-queued a second copy
        final long t0 = System.currentTimeMillis();
        final Long a = t0 + 60_000; // 1 min after the first window start
        final Long x = t0 + 720_000; // 12 min: belongs to the windows starting at 5 and 10 min
        final WindowHandler<Long, List<Long>> handler = WindowHandler.of(Long::longValue);

        final List<List<Long>> windows = Stream.of(a, x).window(Duration.ofMinutes(10), Duration.ofMinutes(5), () -> t0, handler, Collectors.toList()).toList();

        assertEquals(N.asList(N.asList(a), N.asList(x), N.asList(x)), windows);
    }

    @Test
    public void testPrimitiveCollectionZipWithDefaultsTreatsNullStreamAsEmpty() {
        assertEquals(Collections.singletonList((byte) 3),
                Stream.zip(Arrays.asList(ByteStream.of((byte) 1), null), new byte[] { 0, 2 }, values -> (byte) (values[0] + values[1])).toList());
    }

    @Test
    public void testStreamCreatedAfterZipWithCollection() {
        List<String> collection = Arrays.asList("a", "b", "c");
        BiFunction<Integer, String, String> zipFunc = (i, s) -> i + s;

        assertEquals(3, Stream.of(1, 2, 3, 4, 5).zipWith(collection, zipFunc).count());
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).zipWith(collection, zipFunc).skip(1).count());
        assertArrayEquals(new String[] { "1a", "2b", "3c" }, Stream.of(1, 2, 3, 4, 5).zipWith(collection, zipFunc).toArray());
        assertArrayEquals(new String[] { "2b", "3c" }, Stream.of(1, 2, 3, 4, 5).zipWith(collection, zipFunc).skip(1).toArray());
        assertEquals(N.toList("1a", "2b", "3c"), Stream.of(1, 2, 3, 4, 5).zipWith(collection, zipFunc).toList());
        assertEquals(N.toList("2b", "3c"), Stream.of(1, 2, 3, 4, 5).zipWith(collection, zipFunc).skip(1).toList());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).map(e -> e).zipWith(collection, zipFunc).count());
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).map(e -> e).zipWith(collection, zipFunc).skip(1).count());
        assertArrayEquals(new String[] { "1a", "2b", "3c" }, Stream.of(1, 2, 3, 4, 5).map(e -> e).zipWith(collection, zipFunc).toArray());
        assertArrayEquals(new String[] { "2b", "3c" }, Stream.of(1, 2, 3, 4, 5).map(e -> e).zipWith(collection, zipFunc).skip(1).toArray());
        assertEquals(N.toList("1a", "2b", "3c"), Stream.of(1, 2, 3, 4, 5).map(e -> e).zipWith(collection, zipFunc).toList());
        assertEquals(N.toList("2b", "3c"), Stream.of(1, 2, 3, 4, 5).map(e -> e).zipWith(collection, zipFunc).skip(1).toList());
    }

    @Test
    public void testStreamCreatedAfterZipWithStream() {
        BiFunction<Integer, String, String> zipFunc = (i, s) -> i + s;

        assertEquals(3, Stream.of(1, 2, 3, 4, 5).zipWith(Stream.of("a", "b", "c"), zipFunc).count());
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).zipWith(Stream.of("a", "b", "c"), zipFunc).skip(1).count());
        assertArrayEquals(new String[] { "1a", "2b", "3c" }, Stream.of(1, 2, 3, 4, 5).zipWith(Stream.of("a", "b", "c"), zipFunc).toArray());
        assertArrayEquals(new String[] { "2b", "3c" }, Stream.of(1, 2, 3, 4, 5).zipWith(Stream.of("a", "b", "c"), zipFunc).skip(1).toArray());
        assertEquals(N.toList("1a", "2b", "3c"), Stream.of(1, 2, 3, 4, 5).zipWith(Stream.of("a", "b", "c"), zipFunc).toList());
        assertEquals(N.toList("2b", "3c"), Stream.of(1, 2, 3, 4, 5).zipWith(Stream.of("a", "b", "c"), zipFunc).skip(1).toList());
        assertEquals(3, Stream.of(1, 2, 3, 4, 5).map(e -> e).zipWith(Stream.of("a", "b", "c"), zipFunc).count());
        assertEquals(2, Stream.of(1, 2, 3, 4, 5).map(e -> e).zipWith(Stream.of("a", "b", "c"), zipFunc).skip(1).count());
        assertArrayEquals(new String[] { "1a", "2b", "3c" }, Stream.of(1, 2, 3, 4, 5).map(e -> e).zipWith(Stream.of("a", "b", "c"), zipFunc).toArray());
        assertArrayEquals(new String[] { "2b", "3c" }, Stream.of(1, 2, 3, 4, 5).map(e -> e).zipWith(Stream.of("a", "b", "c"), zipFunc).skip(1).toArray());
        assertEquals(N.toList("1a", "2b", "3c"), Stream.of(1, 2, 3, 4, 5).map(e -> e).zipWith(Stream.of("a", "b", "c"), zipFunc).toList());
        assertEquals(N.toList("2b", "3c"), Stream.of(1, 2, 3, 4, 5).map(e -> e).zipWith(Stream.of("a", "b", "c"), zipFunc).skip(1).toList());
    }

    // ---- deep review 2026-10-16 G139 begin ----
    // G139-01: containsAny(Collection) may probe a caller's plain HashSet/LinkedHashSet directly; it must not modify it
    // and must answer exactly as with a private copy.
    @Test
    public void testContainsAny_callerHashSetNotModifiedAndSameAnswer() {
        final java.util.Set<String> hashSet = new java.util.HashSet<>(Arrays.asList("b", null, "q"));
        final java.util.Set<String> linkedHashSet = new java.util.LinkedHashSet<>(Arrays.asList("q", "b", null));

        assertTrue(Stream.of("a", null, "x").containsAny(hashSet));
        assertTrue(Stream.of("a", null, "x").containsAny(linkedHashSet));
        assertTrue(Stream.of("a", "q").containsAny(hashSet));
        assertFalse(Stream.of("a", "x").containsAny(hashSet));
        assertFalse(Stream.of("a", "x").containsAny(linkedHashSet));
        assertFalse(Stream.<String> empty().containsAny(hashSet));
        assertTrue(Stream.of("a", "x").containsNone(hashSet));
        assertFalse(Stream.of("a", "b").containsNone(linkedHashSet));

        assertEquals(new java.util.HashSet<>(Arrays.asList("b", null, "q")), hashSet);
        assertEquals(Arrays.asList("q", "b", null), new ArrayList<>(linkedHashSet));

        // the same answers through the containsAll consuming path, which works on a private copy
        assertTrue(Stream.of("q", null, "b", "z").containsAll(hashSet));
        assertFalse(Stream.of("q", "b").containsAll(linkedHashSet));
        assertEquals(3, hashSet.size());
        assertEquals(3, linkedHashSet.size());
    }

    // G139-01: a null stream element must not reach a null-hostile or non-equals argument set: those are copied.
    @Test
    public void testContainsAny_nullElementWithHashSetTreeSetAndSetOf() {
        assertTrue(Stream.of("x", null, "a").containsAny(new java.util.HashSet<>(Arrays.asList("a", "b"))));
        assertTrue(Stream.of("x", null, "a").containsAny(new java.util.TreeSet<>(Arrays.asList("a", "b"))));
        assertTrue(Stream.of("x", null, "a").containsAny(java.util.Set.of("a", "b")));
        assertTrue(Stream.of("x", null, "a").containsAny(java.util.Collections.unmodifiableSet(new java.util.HashSet<>(Arrays.asList("a", "b")))));
        assertFalse(Stream.of(null, "z").containsAny(new java.util.TreeSet<>(Arrays.asList("a", "b"))));
        assertFalse(Stream.of(null, "z").containsAny(java.util.Set.of("a", "b")));
        assertTrue(Stream.of(null, "z").containsNone(java.util.Set.of("a", "b")));

        // a comparator-based or identity set is copied into an equals/hashCode set, so its own rule is not used
        final java.util.TreeSet<String> caseInsensitive = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        caseInsensitive.addAll(Arrays.asList("a", "b"));
        assertFalse(Stream.of("A", null).containsAny(caseInsensitive));

        final java.util.Set<String> identitySet = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        identitySet.addAll(Arrays.asList("a", "b"));
        assertTrue(Stream.of(new String("a"), null).containsAny(identitySet));
    }

    // G139-02: containsAll(T...) builds its set once; duplicates (also duplicates collapsing to one value) and nulls.
    @Test
    public void testContainsAll_varargsDuplicatesAndNulls() {
        assertTrue(Stream.of("a", null, "b").containsAll("a", "a", "a"));
        assertTrue(Stream.of("a", null, "b").containsAll((String) null, null, null));
        assertTrue(Stream.of("a", null, "b").containsAll("a", null, "b", "a"));
        assertTrue(Stream.of("b", "a", "b", null).containsAll("b", "a", "b"));
        assertFalse(Stream.of("a", "b").containsAll("a", "a", null));
        assertFalse(Stream.of("a", null, "b").containsAll("a", "c", "a"));
        assertFalse(Stream.of("b").containsAll("a", "a", "a"));
        assertFalse(Stream.<String> empty().containsAll("a", "a", "a"));
        assertTrue(Stream.of("a", "b", "c", "d", "e").containsAll("e", "d", "c", "b", "a"));
        assertTrue(Stream.of("a", "b", "c").parallel().containsAll("c", "a", "c", "b"));
        assertFalse(Stream.of("a", "b", "c").parallel().containsAll("c", "a", "x"));

        // arrays are matched by identity, also when duplicates collapse the request to one element
        final int[] first = { 1 };
        final int[] sameContent = { 1 };
        assertTrue(Stream.of(first, sameContent).containsAll(first, first, first));
        assertFalse(Stream.of(java.util.Collections.singletonList(sameContent)).containsAll(first, first, first));
        assertFalse(Stream.of(Arrays.asList(sameContent, new int[] { 2 })).containsAll(first, first, sameContent));
    }

    // G139-01/02: parallel streams, close handlers and already-closed streams behave as before.
    @Test
    public void testContainsAny_parallelStreamWithHashSet() {
        final List<Integer> values = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            values.add(i);
        }

        final java.util.Set<Integer> wanted = new java.util.HashSet<>(Arrays.asList(-1, 500, null));
        final java.util.Set<Integer> missing = new java.util.LinkedHashSet<>(Arrays.asList(-1, -2, null));
        final AtomicInteger closeCount = new AtomicInteger();

        assertTrue(Stream.of(values).onClose(closeCount::incrementAndGet).parallel().containsAny(wanted));
        assertFalse(Stream.of(values).onClose(closeCount::incrementAndGet).parallel(4).containsAny(missing));
        assertTrue(Stream.of(values).onClose(closeCount::incrementAndGet).parallel().containsNone(missing));
        assertTrue(Stream.of(values.iterator()).onClose(closeCount::incrementAndGet).parallel().containsAll(999, 0, 999));
        assertEquals(4, closeCount.get());
        assertEquals(new java.util.HashSet<>(Arrays.asList(-1, 500, null)), wanted);
        assertEquals(Arrays.asList(-1, -2, null), new ArrayList<>(missing));

        final Stream<Integer> closed = Stream.of(values);
        closed.close();
        assertThrows(IllegalStateException.class, () -> closed.containsAny(wanted));
        final Stream<Integer> closed2 = Stream.of(values);
        closed2.close();
        assertThrows(IllegalStateException.class, () -> closed2.containsAll(1, 2, 3));
    }
    // ---- deep review 2026-10-16 G139 end ----

    // ---- deep review 2026-10-16 G155 begin ----
    // G155-T4: containsAny/containsNone(Collection) reusing a caller's HashSet/LinkedHashSet keep matching arrays by
    // IDENTITY (Object.equals), sequential and parallel, exactly as the former private HashSet copy did
    @Test
    public void testContainsAny_reusedHashSetMatchesArraysByIdentity() {
        final int[] first = { 1 };
        final int[] sameContent = { 1 };
        final int[] other = { 2 };
        final java.util.Set<int[]> hashSet = new java.util.HashSet<>(Arrays.asList(first, other));
        final java.util.Set<int[]> linkedHashSet = new java.util.LinkedHashSet<>(Arrays.asList(other, first, null));

        assertFalse(Stream.of(sameContent, new int[] { 2 }).containsAny(hashSet));
        assertTrue(Stream.of(sameContent, first).containsAny(hashSet));
        assertFalse(Stream.of(sameContent, new int[] { 2 }).containsAny(linkedHashSet));
        assertTrue(Stream.of(sameContent, null).containsAny(linkedHashSet));
        assertTrue(Stream.of(sameContent, new int[] { 2 }).containsNone(linkedHashSet));
        assertFalse(Stream.of(sameContent, new int[] { 2 }).parallel(2).containsAny(hashSet));
        assertTrue(Stream.of(sameContent, new int[] { 2 }, first).parallel(2).containsAny(hashSet));
        assertFalse(Stream.of(sameContent, first).containsAll(hashSet));
        assertTrue(Stream.of(other, sameContent, first).containsAll(hashSet));
        assertEquals(2, hashSet.size());
        assertEquals(Arrays.asList(other, first, null), new ArrayList<>(linkedHashSet));
    }
    // ---- deep review 2026-10-16 G155 end ----

    private static final java.util.function.BiFunction<Integer, Integer, MergeResult> MIN_FIRST = (a, b) -> a <= b ? MergeResult.TAKE_FIRST
            : MergeResult.TAKE_SECOND;

    private static <T> void drainThenExpectNoSuchElement(final Stream<T> s, final int expectedCount) {
        final ObjIteratorEx<T> iter = s.iteratorEx();
        int cnt = 0;

        while (iter.hasNext()) {
            iter.next();
            cnt++;
        }

        assertEquals(expectedCount, cnt);
        assertThrows(NoSuchElementException.class, iter::next);
        s.close();
    }

    // ------------------------------------------------------------------ of(...) empties

    @Test
    public void testOfNullIteratorIsEmpty() {
        assertEquals(0, Stream.of((Iterator<String>) null).count());
    }

    @Test
    public void testOfIteratorRange() {
        assertEquals(0, Stream.<String> of((Iterator<String>) null, 0, 0).count());
        assertThrows(IllegalArgumentException.class, () -> Stream.of(Arrays.asList(1, 2).iterator(), -1, 1));
        assertThrows(IllegalArgumentException.class, () -> Stream.of(Arrays.asList(1, 2).iterator(), 2, 1));
        assertEquals(Arrays.asList(2, 3), Stream.of(Arrays.asList(1, 2, 3, 4).iterator(), 1, 3).toList());
    }

    @Test
    public void testOfEmptyPrimitiveArrayRanges() {
        assertEquals(0, Stream.of(new char[0], 0, 0).count());
        assertEquals(0, Stream.of(new byte[0], 0, 0).count());
        assertEquals(0, Stream.of(new short[0], 0, 0).count());
        assertEquals(0, Stream.of(new int[0], 0, 0).count());
        assertEquals(0, Stream.of(new long[0], 0, 0).count());
        assertEquals(0, Stream.of(new float[0], 0, 0).count());
        assertEquals(0, Stream.of(new double[0], 0, 0).count());
        assertEquals(0, Stream.of((char[]) null, 0, 0).count());
        assertEquals(0, Stream.of((double[]) null, 0, 0).count());
    }

    // ------------------------------------------------------------------ exhausted iterators

    @Test
    public void testSplitByChunkCountExhausted() {
        drainThenExpectNoSuchElement(Stream.splitByChunkCount(7, 3, true, (from, to) -> to - from), 3);
        drainThenExpectNoSuchElement(Stream.splitByChunkCount(7, 3, false, (from, to) -> to - from), 3);
        assertEquals(Arrays.asList(2, 2, 3), Stream.splitByChunkCount(7, 3, true, (from, to) -> to - from).toList());
        assertEquals(Arrays.asList(3, 2, 2), Stream.splitByChunkCount(7, 3, false, (from, to) -> to - from).toList());
    }

    @Test
    public void testFlattenAlignment() {
        final String[][] a = { { "a", "b" }, { "c" } };
        assertEquals(Arrays.asList("a", "c", "b", "x"), Stream.flatten(a, "x", true).toList());
        assertEquals(Arrays.asList("a", "b", "c", "x"), Stream.flatten(a, "x", false).toList());
        drainThenExpectNoSuchElement(Stream.flatten(a, "x", true), 4);
        drainThenExpectNoSuchElement(Stream.flatten(a, "x", false), 4);

        final String[][] allEmpty = { {}, {} };
        assertEquals(0, Stream.flatten(allEmpty, "x", true).count());
    }

    @Test
    public void testIterateExhausted() {
        drainThenExpectNoSuchElement(Stream.iterate(1, x -> x < 4, x -> x + 1), 3);
    }

    @Test
    public void testConcatEmptyAndExhausted() {
        assertEquals(0, Stream.concat(new Stream[0]).count());
        assertEquals(0, Stream.concatIterators(Collections.<Iterator<String>> emptyList()).count());

        final List<Iterator<Integer>> iters = new ArrayList<>();
        iters.add(Arrays.asList(1, 2).iterator());
        iters.add(Arrays.asList(3).iterator());
        drainThenExpectNoSuchElement(Stream.concatIterators(iters), 3);
    }

    @Test
    public void testRepeatIteratorEdges() {
        final ObjIteratorEx<String> iter = Stream.repeat("a", 3).iteratorEx();
        iter.advance(0);
        iter.advance(-1);
        assertEquals(3, iter.count());

        final ObjIteratorEx<String> it2 = Stream.repeat("a", 2).iteratorEx();
        it2.next();
        it2.next();
        assertThrows(NoSuchElementException.class, it2::next);

        final ObjIteratorEx<String> huge = Stream.repeat("a", Long.MAX_VALUE).iteratorEx();
        assertThrows(IllegalStateException.class, () -> huge.toArray(new String[0]));
    }

    @Test
    public void testOfReversedExhausted() {
        drainThenExpectNoSuchElement(Stream.ofReversed(Arrays.asList(1, 2, 3)), 3);
        assertEquals(Arrays.asList(3, 2, 1), Stream.ofReversed(new ArrayList<>(Arrays.asList(1, 2, 3))).toList());
    }

    @Test
    public void testFromJdkStreamToArrayAfterExhaustion() {
        final ObjIteratorEx<String> iter = Stream.from(java.util.stream.Stream.of("a", "b")).iteratorEx();
        assertArrayEquals(new String[] { "a", "b" }, iter.toArray(new String[0]));

        final String[] target = { "z", "z" };
        final String[] result = iter.toArray(target);
        assertEquals(0, result.length == target.length ? 0 : result.length);
        assertNull(result[0]);
    }

    // ------------------------------------------------------------------ files

    @Test
    public void testListFiles(@TempDir final Path dir) throws IOException {
        final File root = dir.toFile();
        final File sub = new File(root, "sub");
        assertTrue(sub.mkdir());
        Files.write(new File(root, "a.txt").toPath(), new byte[] { 1 });
        Files.write(new File(sub, "b.txt").toPath(), new byte[] { 2 });

        assertEquals(0, Stream.listFiles(new File(root, "missing"), true).count());
        assertEquals(3, Stream.listFiles(root, true, false).count());
        assertEquals(2, Stream.listFiles(root, true, true).count());
        assertEquals(2, Stream.listFiles(root, false, false).count());
        drainThenExpectNoSuchElement(Stream.listFiles(root, true), 3);
    }

    // ------------------------------------------------------------------ parallel concat

    @Test
    public void testParallelConcatEmptyAndDefault() {
        assertEquals(0, Stream.parallelConcat(Collections.<Stream<String>> emptyList(), 2, 4).count());
        assertEquals(0, Stream.parallelConcatIterators(Collections.<Iterator<String>> emptyList(), 2, 4).count());
        assertEquals(0, Stream.parallelConcatIterators(Collections.<Iterator<String>> emptyList(), 2, false, null).count());
        assertEquals(0, Stream.parallelConcatIterators(Collections.<Iterator<String>> emptyList(), 2, 4, false, null).count());

        final List<Stream<Integer>> streams = Arrays.asList(Stream.of(1, 2), Stream.of(3));
        assertEquals(Arrays.asList(1, 2, 3), Stream.parallelConcat(streams).sorted().toList());
    }

    // ------------------------------------------------------------------ primitive zips

    @Test
    public void testPrimitiveZipEmptyAndMismatch() {
        assertEquals(0, Stream.zip(Collections.<CharStream> emptyList(), (char... a) -> a.length).count());
        assertEquals(0, Stream.zip(Collections.<ByteStream> emptyList(), (byte... a) -> a.length).count());
        assertEquals(0, Stream.zip(Collections.<ShortStream> emptyList(), (short... a) -> a.length).count());
        assertEquals(0, Stream.zip(Collections.<IntStream> emptyList(), (int... a) -> a.length).count());
        assertEquals(0, Stream.zip(Collections.<LongStream> emptyList(), (long... a) -> a.length).count());
        assertEquals(0, Stream.zip(Collections.<FloatStream> emptyList(), (float... a) -> a.length).count());
        assertEquals(0, Stream.zip(Collections.<DoubleStream> emptyList(), (double... a) -> a.length).count());

        assertEquals(0, Stream.zip(Collections.<CharStream> emptyList(), new char[0], (char... a) -> a.length).count());
        assertEquals(0, Stream.zip(Collections.<ByteStream> emptyList(), new byte[0], (byte... a) -> a.length).count());
        assertEquals(0, Stream.zip(Collections.<ShortStream> emptyList(), new short[0], (short... a) -> a.length).count());
        assertEquals(0, Stream.zip(Collections.<IntStream> emptyList(), new int[0], (int... a) -> a.length).count());
        assertEquals(0, Stream.zip(Collections.<LongStream> emptyList(), new long[0], (long... a) -> a.length).count());
        assertEquals(0, Stream.zip(Collections.<FloatStream> emptyList(), new float[0], (float... a) -> a.length).count());
        assertEquals(0, Stream.zip(Collections.<DoubleStream> emptyList(), new double[0], (double... a) -> a.length).count());

        assertThrows(IllegalArgumentException.class, () -> Stream.zip(Arrays.asList(CharStream.of('a')), new char[0], (char... a) -> a.length));
        assertThrows(IllegalArgumentException.class, () -> Stream.zip(Arrays.asList(ByteStream.of((byte) 1)), new byte[0], (byte... a) -> a.length));
        assertThrows(IllegalArgumentException.class, () -> Stream.zip(Arrays.asList(ShortStream.of((short) 1)), new short[0], (short... a) -> a.length));
        assertThrows(IllegalArgumentException.class, () -> Stream.zip(Arrays.asList(IntStream.of(1)), new int[0], (int... a) -> a.length));
        assertThrows(IllegalArgumentException.class, () -> Stream.zip(Arrays.asList(LongStream.of(1L)), new long[0], (long... a) -> a.length));
        assertThrows(IllegalArgumentException.class, () -> Stream.zip(Arrays.asList(FloatStream.of(1f)), new float[0], (float... a) -> a.length));
        assertThrows(IllegalArgumentException.class, () -> Stream.zip(Arrays.asList(DoubleStream.of(1d)), new double[0], (double... a) -> a.length));
    }

    @Test
    public void testPrimitiveZipWithDefaultsExhausted() {
        drainThenExpectNoSuchElement(
                Stream.zip(Arrays.asList(CharStream.of('a', 'b'), CharStream.of('c')), new char[] { 'x', 'y' }, (char... a) -> new String(a)), 2);
        drainThenExpectNoSuchElement(
                Stream.zip(Arrays.asList(ByteStream.of((byte) 1, (byte) 2), ByteStream.of((byte) 3)), new byte[] { 0, 9 }, (byte... a) -> a[0] + a[1]), 2);
        drainThenExpectNoSuchElement(
                Stream.zip(Arrays.asList(ShortStream.of((short) 1, (short) 2), ShortStream.of((short) 3)), new short[] { 0, 9 }, (short... a) -> a[0] + a[1]),
                2);
        drainThenExpectNoSuchElement(Stream.zip(Arrays.asList(LongStream.of(1L, 2L), LongStream.of(3L)), new long[] { 0, 9 }, (long... a) -> a[0] + a[1]), 2);
        drainThenExpectNoSuchElement(Stream.zip(Arrays.asList(FloatStream.of(1f, 2f), FloatStream.of(3f)), new float[] { 0, 9 }, (float... a) -> a[0] + a[1]),
                2);
        drainThenExpectNoSuchElement(
                Stream.zip(Arrays.asList(DoubleStream.of(1d, 2d), DoubleStream.of(3d)), new double[] { 0, 9 }, (double... a) -> a[0] + a[1]), 2);

        assertEquals(Arrays.asList("ac", "by"),
                Stream.zip(Arrays.asList(CharStream.of('a', 'b'), CharStream.of('c')), new char[] { 'x', 'y' }, (char... a) -> new String(a)).toList());
        assertEquals(Arrays.asList(4L, 11L),
                Stream.zip(Arrays.asList(LongStream.of(1L, 2L), LongStream.of(3L)), new long[] { 0, 9 }, (long... a) -> a[0] + a[1]).toList());
    }

    @Test
    public void testZipIteratorsWithDefaultsExhausted() {
        final List<Iterator<Integer>> iters = new ArrayList<>();
        iters.add(Arrays.asList(1, 2).iterator());
        iters.add(Arrays.asList(10).iterator());
        final java.util.function.Function<List<Integer>, Integer> sum = l -> l.get(0) + l.get(1);
        drainThenExpectNoSuchElement(Stream.zipIterators(iters, Arrays.asList(0, 100), sum), 2);

        final List<Iterator<Integer>> iters2 = new ArrayList<>();
        iters2.add(Arrays.asList(1, 2).iterator());
        iters2.add(Arrays.asList(10).iterator());
        assertEquals(Arrays.asList(11, 102), Stream.zipIterators(iters2, Arrays.asList(0, 100), sum).toList());
    }

    @Test
    public void testParallelZipIteratorsSingleThread() {
        final List<Iterator<Integer>> iters = new ArrayList<>();
        iters.add(Arrays.asList(1, 2).iterator());
        iters.add(Arrays.asList(10, 20).iterator());
        assertEquals(Arrays.asList(11, 22), Stream.parallelZipIterators(iters, (List<Integer> l) -> l.get(0) + l.get(1), 1).toList());
    }

    // ------------------------------------------------------------------ merge

    @Test
    public void testMergeArraysEmptySides() {
        assertEquals(Arrays.asList(1, 2), Stream.merge(new Integer[0], new Integer[] { 1, 2 }, MIN_FIRST).toList());
        assertEquals(Arrays.asList(1, 2), Stream.merge(new Integer[] { 1, 2 }, new Integer[0], MIN_FIRST).toList());
        drainThenExpectNoSuchElement(Stream.merge(new Integer[] { 1, 3 }, new Integer[] { 2 }, MIN_FIRST), 3);
        drainThenExpectNoSuchElement(Stream.merge(Arrays.asList(1, 3).iterator(), Arrays.asList(2).iterator(), MIN_FIRST), 3);
    }

    @Test
    public void testParallelMergeManySources() {
        for (int n = 4; n <= 7; n++) {
            final List<Stream<Integer>> streams = new ArrayList<>();
            final List<Iterator<Integer>> iters = new ArrayList<>();
            final List<Integer> expected = new ArrayList<>();

            for (int i = 0; i < n; i++) {
                streams.add(Stream.of(i, i + 10));
                iters.add(Arrays.asList(i, i + 10).iterator());
                expected.add(i);
                expected.add(i + 10);
            }

            Collections.sort(expected);

            assertEquals(expected, Stream.parallelMerge(streams, MIN_FIRST, 2).toList());
            assertEquals(expected, Stream.parallelMergeIterators(iters, MIN_FIRST, 2).toList());
        }
    }

    @Test
    public void testParallelMergeIteratorsSingleThread() {
        final List<Iterator<Integer>> iters = new ArrayList<>();
        iters.add(Arrays.asList(1, 4).iterator());
        iters.add(Arrays.asList(2, 3).iterator());
        assertEquals(Arrays.asList(1, 2, 3, 4), Stream.parallelMergeIterators(iters, MIN_FIRST, 1).toList());
    }

    // ------------------------------------------------------------------ window

    @Test
    public void testWindowHandlerDefaults() {
        final WindowHandler<String, List<String>> handler = new WindowHandler<>() {
        };

        assertEquals(WindowHandler.DEFAULT_CACHE_SIZE_LATE_DATA, handler.cacheSizeForLateData());
        assertFalse(handler.delayForLateData());
        assertNull(handler.timeExtractor());
        assertNull(handler.timeWrapper());
        assertNull(handler.onLateDataAction());

        final List<String> late = new ArrayList<>();
        final WindowHandler<String, List<String>> lateHandler = WindowHandler.of((String e, List<String> r) -> late.add(e));
        assertEquals(WindowHandler.DEFAULT_CACHE_SIZE_LATE_DATA, lateHandler.cacheSizeForLateData());
        lateHandler.onLateDataAction().accept(0, 1, 2, "x", null);
        assertEquals(Arrays.asList("x"), late);
        assertThrows(IllegalArgumentException.class, () -> WindowHandler.of((java.util.function.BiConsumer<String, List<String>>) null));
    }

    @Test
    public void testWindowIteratorsNextAfterExhaustion() {
        drainThenExpectNoSuchElement(Stream.of(1, 2, 3).window(Duration.ofSeconds(60), 2), 2);
        drainThenExpectNoSuchElement(Stream.of(Arrays.asList(1, 2, 3).iterator()).window(Duration.ofSeconds(60), 2), 2);
        drainThenExpectNoSuchElement(Stream.of(1, 2, 3).window(Duration.ofSeconds(60), Duration.ofSeconds(60)), 1);
        drainThenExpectNoSuchElement(Stream.of(Arrays.asList(1, 2, 3).iterator()).window(Duration.ofSeconds(60), Duration.ofSeconds(60)), 1);
    }

    @Test
    public void testWindowHasNextAfterClose() {
        final Stream<List<Integer>> s = Stream.of(Arrays.asList(1, 2, 3).iterator()).window(Duration.ofSeconds(60), 2);
        final ObjIteratorEx<List<Integer>> iter = s.iteratorEx();
        s.close();
        assertFalse(iter.hasNext());

        final Stream<List<Integer>> s2 = Stream.of(1, 2, 3).window(Duration.ofSeconds(60), 2);
        final ObjIteratorEx<List<Integer>> iter2 = s2.iteratorEx();
        s2.close();
        assertFalse(iter2.hasNext());
    }

    @Test
    public void testIntZipWithDefaultsExhausted() {
        drainThenExpectNoSuchElement(Stream.zip(Arrays.asList(IntStream.of(1, 2), IntStream.of(3)), new int[] { 0, 9 }, (int... a) -> a[0] + a[1]), 2);
        assertEquals(Arrays.asList(4, 11),
                Stream.zip(Arrays.asList(IntStream.of(1, 2), IntStream.of(3)), new int[] { 0, 9 }, (int... a) -> a[0] + a[1]).toList());
    }

    // ------------------------------------------------------------------ splitter windows

    @Test
    public void testSplitterWindowsNextAfterExhaustion() {
        drainThenExpectNoSuchElement(Stream.of(1, 2, 3).window((first, last, next, cnt) -> cnt < 2), 2);
        assertEquals(Arrays.asList(Arrays.asList(1, 2), Arrays.asList(3)), Stream.of(1, 2, 3).window((first, last, next, cnt) -> cnt < 2).toList());

        drainThenExpectNoSuchElement(Stream.of(Arrays.asList(1, 2, 3).iterator()).window((first, last, cnt) -> 1000L, (first, last, next, cnt) -> cnt < 2), 2);
    }

    @Test
    public void testDelayedLateDataWindowNextAfterExhaustion() {
        final WindowHandler<Long, List<Long>> handler = WindowHandler.<Long, List<Long>> builder().timeExtractor(Long::longValue).onLateData((e, r) -> {
        }).delayForLateData(true).cacheSizeForLateData(2).build();

        final Stream<List<Long>> s = Stream.of(1L, 2L, 15L, 3L, 25L)
                .window(Duration.ofMillis(10), Duration.ofMillis(10), () -> 0L, handler, java.util.stream.Collectors.toList());
        final ObjIteratorEx<List<Long>> iter = s.iteratorEx();
        final List<List<Long>> result = new ArrayList<>();

        while (iter.hasNext()) {
            result.add(iter.next());
        }

        assertThrows(NoSuchElementException.class, iter::next);
        s.close();
        assertEquals(3, result.size());
        assertEquals(Arrays.asList(1L, 2L), result.get(0));
    }

    // ------------------------------------------------------------------ maxWait

    private static Iterator<String> latchedSource(final java.util.concurrent.CountDownLatch latch) {
        return new Iterator<>() {
            private int idx = 0;

            @Override
            public boolean hasNext() {
                if (idx == 1) {
                    try {
                        latch.await(5, java.util.concurrent.TimeUnit.SECONDS);
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }

                return idx < 2;
            }

            @Override
            public String next() {
                return idx++ == 0 ? "a" : "b";
            }
        };
    }

    @Test
    public void testMaxWaitInsertsDefaultWhileSourceIsSlow() {
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);

        try (Stream<String> s = Stream.of(latchedSource(latch)).maxWait(Duration.ofMillis(10), "D")) {
            final ObjIteratorEx<String> iter = s.iteratorEx();
            final List<String> result = new ArrayList<>();

            while (iter.hasNext()) {
                final String e = iter.next();
                result.add(e);

                if ("D".equals(e)) {
                    latch.countDown();
                }
            }

            assertThrows(NoSuchElementException.class, iter::next);
            assertTrue(result.contains("D"));
            result.removeIf("D"::equals);
            assertEquals(Arrays.asList("a", "b"), result);
        } finally {
            latch.countDown();
        }
    }

    @Test
    public void testMaxWaitSupplierReturningNull() {
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);

        try (Stream<String> s = Stream.of(latchedSource(latch)).maxWait(Duration.ofMillis(10), () -> null)) {
            final ObjIteratorEx<String> iter = s.iteratorEx();
            final List<String> result = new ArrayList<>();

            while (iter.hasNext()) {
                final String e = iter.next();
                result.add(e);

                if (e == null) {
                    latch.countDown();
                }
            }

            assertThrows(NoSuchElementException.class, iter::next);
            assertTrue(result.contains(null));
            result.removeIf(java.util.Objects::isNull);
            assertEquals(Arrays.asList("a", "b"), result);
        } finally {
            latch.countDown();
        }
    }

    // ------------------------------------------------------------------ buffered / parallel concat iterators

    @Test
    public void testBufferedIteratorLifecycle() {
        final ObjIteratorEx.BufferedIterator<Integer> iter = Stream.buffered(Arrays.asList(1, null, 3).iterator());
        assertEquals(1, iter.next());
        assertNull(iter.next());
        assertEquals(3, iter.next());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        iter.closeResource();
        iter.closeResource();

        final ObjIteratorEx.BufferedIterator<Integer> closed = Stream.buffered(Arrays.asList(1, 2).iterator());
        closed.closeResource();
        assertFalse(closed.hasNext());
        assertThrows(NoSuchElementException.class, closed::next);
    }

    @Test
    public void testBufferedIteratorPropagatesSourceFailure() {
        final Iterator<Integer> failing = new Iterator<>() {
            private int idx = 0;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public Integer next() {
                if (idx++ == 0) {
                    return 7;
                }

                throw new IllegalStateException("boom");
            }
        };

        final ObjIteratorEx.BufferedIterator<Integer> iter = Stream.buffered(failing);
        assertEquals(7, iter.next());
        final RuntimeException ex = assertThrows(RuntimeException.class, () -> {
            while (iter.hasNext()) {
                iter.next();
            }
        });
        assertTrue(ex instanceof IllegalStateException || ex.getCause() instanceof IllegalStateException, String.valueOf(ex));
        iter.closeResource();
    }

    private static Iterator<Integer> ones() {
        return new Iterator<>() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public Integer next() {
                return 1;
            }
        };
    }

    @Test
    public void testParallelConcatIteratorsCancelOnClose() {
        final Stream<Integer> s = Stream.parallelConcatIterators(Arrays.asList(ones(), ones()), 2, 1, true, null);
        final ObjIteratorEx<Integer> iter = s.iteratorEx();
        assertEquals(1, iter.next());
        assertEquals(1, iter.next());
        s.close();
    }

    @Test
    public void testParallelConcatSourceFailure() {
        final Stream<Integer> bad = Stream.of(1, 2).map(x -> {
            if (x == 2) {
                throw new IllegalArgumentException("bad");
            }
            return x;
        });

        assertThrows(RuntimeException.class, () -> Stream.parallelConcat(Arrays.asList(Stream.of(5), bad), 2, 4).toList());
    }

    @Test
    public void testParallelMergeIteratorsFailure() {
        final List<Iterator<Integer>> iters = new ArrayList<>();

        for (int i = 0; i < 5; i++) {
            iters.add(Arrays.asList(i, i + 10).iterator());
        }

        iters.add(0, new Iterator<Integer>() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public Integer next() {
                throw new IllegalStateException("bad");
            }
        });

        assertThrows(RuntimeException.class, () -> Stream.parallelMergeIterators(iters, MIN_FIRST, 2).toList());
    }

    // ------------------------------------------------------------------ subscribers

    @Test
    public void testSubscriberStreamNextAfterExhaustion() {
        final List<Integer> seen = Collections.synchronizedList(new ArrayList<>());
        final List<Boolean> threw = Collections.synchronizedList(new ArrayList<>());
        final Throwables.Consumer<Stream<Integer>, Exception> consumer = sub -> {
            final ObjIterator<Integer> it = sub.iterator();

            while (it.hasNext()) {
                seen.add(it.next());
            }

            try {
                it.next();
                threw.add(false);
            } catch (final NoSuchElementException e) {
                threw.add(true);
            }
        };

        assertEquals(Arrays.asList(1, 2, 3), Stream.of(1, 2, 3).addSubscriber(consumer).toList());
        assertEquals(Arrays.asList(1, 2, 3), seen);
        assertEquals(Arrays.asList(true), threw);

        seen.clear();
        threw.clear();
        assertEquals(Arrays.asList(2), Stream.of(1, 2, 3).filterWhileAddSubscriber(x -> x == 2, consumer).toList());
        assertEquals(Arrays.asList(1, 3), seen);
        assertEquals(Arrays.asList(true), threw);

        seen.clear();
        threw.clear();
        assertEquals(Arrays.asList(1, 2), Stream.of(1, 2, 3).takeWhileAddSubscriber(x -> x < 3, consumer).toList());
        assertEquals(Arrays.asList(3), seen);
        assertEquals(Arrays.asList(true), threw);

        seen.clear();
        threw.clear();
        assertEquals(Arrays.asList(3), Stream.of(1, 2, 3).dropWhileAddSubscriber(x -> x < 3, consumer).toList());
        assertEquals(Arrays.asList(1, 2), seen);
        assertEquals(Arrays.asList(true), threw);
    }

    @Test
    public void testSubscriberMainStreamHasNextFailure() {
        final Iterator<Integer> failing = new Iterator<>() {
            private int idx = 0;

            @Override
            public boolean hasNext() {
                if (idx >= 1) {
                    throw new IllegalStateException("main failed");
                }

                return true;
            }

            @Override
            public Integer next() {
                return idx++;
            }
        };

        final RuntimeException ex = assertThrows(RuntimeException.class, () -> Stream.of(failing).addSubscriber(sub -> sub.count()).toList());
        assertTrue(ex instanceof IllegalStateException, String.valueOf(ex));
    }

    @Test
    public void testObserveNextAfterExhaustion() {
        final java.util.concurrent.BlockingQueue<String> q1 = new java.util.concurrent.LinkedBlockingQueue<>(Arrays.asList("a", "b"));
        drainThenExpectNoSuchElement(Stream.observe(q1, Duration.ofMillis(20)), 2);

        final java.util.concurrent.BlockingQueue<String> q2 = new java.util.concurrent.LinkedBlockingQueue<>(Arrays.asList("a", "b", "c"));
        drainThenExpectNoSuchElement(Stream.observe(q2, () -> false, 10), 3);
    }

    @Test
    @SuppressWarnings("unchecked")
    public void testConcatCollectionReentrantCloseHandlerWithThreeStreams() {
        // 3 non-empty streams where s1's close handler re-enters hasNext() must not drop s2 or close s1 twice
        final Iterator<String>[] concatIter = new Iterator[1];
        final AtomicInteger s1CloseCount = new AtomicInteger();
        final Stream<String> s1 = Stream.of("a").onClose(() -> {
            s1CloseCount.incrementAndGet();
            concatIter[0].hasNext();
        });
        final Stream<String> s2 = Stream.of("b", "c");
        final Stream<String> s3 = Stream.of("d");

        try (Stream<String> concatenated = Stream.concat(Arrays.asList(s1, s2, s3))) {
            concatIter[0] = concatenated.iterator();
            assertEquals("a", concatIter[0].next());
            assertEquals("b", concatIter[0].next());
            assertEquals("c", concatIter[0].next());
            assertEquals("d", concatIter[0].next());
            assertFalse(concatIter[0].hasNext());
            assertEquals(1, s1CloseCount.get());
        }

        // 3 streams with empty middle stream [s1, empty, s3] and re-entrant close handler
        final Iterator<String>[] concatIter2 = new Iterator[1];
        final AtomicInteger s1CloseCount2 = new AtomicInteger();
        final Stream<String> a1 = Stream.of("x").onClose(() -> {
            s1CloseCount2.incrementAndGet();
            concatIter2[0].hasNext();
        });
        final Stream<String> a2 = Stream.empty();
        final Stream<String> a3 = Stream.of("y");

        try (Stream<String> concatenated2 = Stream.concat(Arrays.asList(a1, a2, a3))) {
            concatIter2[0] = concatenated2.iterator();
            assertEquals("x", concatIter2[0].next());
            assertEquals("y", concatIter2[0].next());
            assertFalse(concatIter2[0].hasNext());
            assertEquals(1, s1CloseCount2.get());
        }
    }

    @Test
    @Timeout(10)
    public void testMaxWaitPromptTerminationAndInterruptRestoration() {
        // Prompt completion with long timeout (must not wait out the 10-second duration)
        final long start1 = System.nanoTime();
        assertEquals(Arrays.asList("a", "b"), Stream.of("a", "b").maxWait(Duration.ofSeconds(10), "def").toList());
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start1) < 3000L);

        final long start2 = System.nanoTime();
        assertEquals(Arrays.asList("a", "b"), Stream.of("a", "b").maxWait(Duration.ofSeconds(10), () -> "def").toList());
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start2) < 3000L);

        // Prompt upstream failure propagation with long timeout for both overloads
        final java.util.function.Supplier<Iterator<String>> failingIterSupplier = () -> new Iterator<>() {
            private int idx = 0;

            @Override
            public boolean hasNext() {
                if (idx == 0) {
                    return true;
                }
                throw new IllegalStateException("upstream maxWait boom");
            }

            @Override
            public String next() {
                idx++;
                return "a";
            }
        };

        final long start3 = System.nanoTime();
        final IllegalStateException ex1 = assertThrows(IllegalStateException.class,
                () -> Stream.of(failingIterSupplier.get()).maxWait(Duration.ofSeconds(10), "def").toList());
        assertEquals("upstream maxWait boom", ex1.getMessage());
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start3) < 3000L);

        final long start4 = System.nanoTime();
        final IllegalStateException ex2 = assertThrows(IllegalStateException.class,
                () -> Stream.of(failingIterSupplier.get()).maxWait(Duration.ofSeconds(10), () -> "def").toList());
        assertEquals("upstream maxWait boom", ex2.getMessage());
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start4) < 3000L);

        // Interrupt flag restoration for both overloads
        for (final boolean useSupplier : new boolean[] { false, true }) {
            final CountDownLatch releaseSource = new CountDownLatch(1);
            final Iterator<String> blockingSource = new Iterator<>() {
                @Override
                public boolean hasNext() {
                    try {
                        releaseSource.await(5, TimeUnit.SECONDS);
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return false;
                }

                @Override
                public String next() {
                    throw new NoSuchElementException();
                }
            };

            final Stream<String> s = useSupplier ? Stream.of(blockingSource).maxWait(Duration.ofSeconds(5), () -> "def")
                    : Stream.of(blockingSource).maxWait(Duration.ofSeconds(5), "def");
            try {
                final Iterator<String> it = s.iterator();
                Thread.currentThread().interrupt();
                final RuntimeException thrown = assertThrows(RuntimeException.class, it::hasNext);
                assertTrue(thrown.getCause() instanceof InterruptedException);
                assertTrue(Thread.currentThread().isInterrupted(), "interrupt flag must be restored");
            } finally {
                Thread.interrupted(); // clear interrupt status
                releaseSource.countDown();
                s.close();
            }
        }
    }

    @Test
    @Timeout(10)
    public void testBufferedWindowWorkerFailurePropagationAndDeadlineUnderflow() {
        final java.util.function.Supplier<Iterator<Integer>> midWindowFailingIter = () -> new Iterator<>() {
            private int idx = 0;

            @Override
            public boolean hasNext() {
                if (idx == 0) {
                    return true;
                }
                try {
                    Thread.sleep(30);
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                throw new IllegalStateException("window worker boom");
            }

            @Override
            public Integer next() {
                idx++;
                return 1;
            }
        };

        // Buffered window(Duration): calling next() on the first window must propagate the mid-window failure
        try (Stream<List<Integer>> w1 = Stream.of(midWindowFailingIter.get()).window(Duration.ofSeconds(2))) {
            final IllegalStateException ex = assertThrows(IllegalStateException.class, () -> w1.iterator().next());
            assertEquals("window worker boom", ex.getMessage());
        }

        // Buffered window(Duration, int): calling next() on the first window must propagate the mid-window failure
        try (Stream<List<Integer>> w2 = Stream.of(midWindowFailingIter.get()).window(Duration.ofSeconds(2), 10)) {
            final IllegalStateException ex = assertThrows(IllegalStateException.class, () -> w2.iterator().next());
            assertEquals("window worker boom", ex.getMessage());
        }

        // Buffered window(ToLongTriFunction, QuadPredicate): mid-window failure propagation
        try (Stream<List<Integer>> w3 = Stream.of(midWindowFailingIter.get()).window((first, last, cnt) -> 2000L, (first, last, next, cnt) -> true)) {
            final IllegalStateException ex = assertThrows(IllegalStateException.class, () -> w3.iterator().next());
            assertEquals("window worker boom", ex.getMessage());
        }

        // deadlineForNext underflow guard: negative and Long.MIN_VALUE waits must not underflow or hang
        for (final long waitMs : new long[] { Long.MIN_VALUE, -100L, 0L }) {
            final List<List<Integer>> windows = Stream.of(Arrays.asList(1, 2, 3).iterator())
                    .window((first, last, cnt) -> waitMs, (first, last, next, cnt) -> true)
                    .toList();
            final List<Integer> flattened = new ArrayList<>();
            for (final List<Integer> win : windows) {
                flattened.addAll(win);
            }
            assertEquals(Arrays.asList(1, 2, 3), flattened);
        }
    }

    @Test
    @Timeout(10)
    public void testObserveNegativeZeroUnboundedAndInterrupted() throws Exception {
        // Negative duration returns empty stream without consuming from queue
        final BlockingQueue<String> negQueue = new LinkedBlockingQueue<>(Arrays.asList("a", "b"));
        assertEquals(Collections.emptyList(), Stream.observe(negQueue, Duration.ofMillis(-1)).toList());
        assertEquals(2, negQueue.size());

        // Zero duration polls only while less than 1 ms has passed since the factory call, so a pause (class loading,
        // GC) can end it before or between the polls: assert only an in-order prefix, never the full drain.
        final BlockingQueue<String> zeroQueue = new LinkedBlockingQueue<>(Arrays.asList("a", "b"));
        final List<String> zeroDrained = Stream.observe(zeroQueue, Duration.ZERO).toList();
        assertTrue(zeroDrained.size() <= 2 && zeroDrained.equals(Arrays.asList("a", "b").subList(0, zeroDrained.size())), zeroDrained::toString);
        assertEquals(2 - zeroDrained.size(), zeroQueue.size());
        assertEquals(Collections.emptyList(), Stream.observe(new LinkedBlockingQueue<>(), Duration.ZERO).toList());

        // A positive duration drains the immediately available elements deterministically
        final BlockingQueue<String> shortQueue = new LinkedBlockingQueue<>(Arrays.asList("a", "b"));
        assertEquals(Arrays.asList("a", "b"), Stream.observe(shortQueue, Duration.ofMillis(200)).toList());

        // Unbounded duration (durationMillis >= Long.MAX_VALUE / 1_000_000L) blocks via queue.take() until offered
        final BlockingQueue<String> unboundedQueue = new LinkedBlockingQueue<>();
        unboundedQueue.add("first");
        final Thread producer = new Thread(() -> {
            try {
                Thread.sleep(30);
                unboundedQueue.put("second");
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        producer.start();
        try {
            assertEquals(Arrays.asList("first", "second"), Stream.observe(unboundedQueue, Duration.ofMillis(Long.MAX_VALUE)).limit(2).toList());
        } finally {
            producer.join(2000);
        }

        // Interrupted bounded and unbounded observe restore the thread interrupt flag
        for (final Duration d : new Duration[] { Duration.ofSeconds(5), Duration.ofMillis(Long.MAX_VALUE) }) {
            final BlockingQueue<String> emptyQueue = new LinkedBlockingQueue<>();
            final Iterator<String> iter = Stream.observe(emptyQueue, d).iterator();
            try {
                Thread.currentThread().interrupt();
                final RuntimeException thrown = assertThrows(RuntimeException.class, iter::hasNext);
                assertTrue(thrown.getCause() instanceof InterruptedException);
                assertTrue(Thread.currentThread().isInterrupted(), "interrupt flag must be restored");
            } finally {
                Thread.interrupted();
            }
        }
    }

    @Test
    public void testStreamFactoriesFromFlattenOfReversedZipAndOfLines() {
        // (1) Stream.from(java.util.stream.Stream): parallel-to-sequential execution and toArray((A[]) null) NPE check
        final Stream<Integer> fromParallel = Stream.from(Arrays.asList(1, 2, 3, 4, 5).parallelStream());
        assertTrue(fromParallel.isParallel());
        assertEquals(Arrays.asList(3, 4, 5), fromParallel.sequential().skip(2).toList());

        assertThrows(NullPointerException.class, () -> Stream.from(java.util.stream.Stream.of("a", "b")).iteratorEx().toArray((String[]) null));
        final String[] oversizedFrom = { "x", "y", "z", "keep" };
        final String[] fromRes = Stream.from(java.util.stream.Stream.of("a", "b")).iteratorEx().toArray(oversizedFrom);
        assertSame(oversizedFrom, fromRes);
        assertArrayEquals(new String[] { "a", "b", null, "keep" }, fromRes);
        final ObjIteratorEx<String> fromIter = Stream.from(java.util.stream.Stream.of("a", "b", "c")).iteratorEx();
        fromIter.advance(1);
        assertEquals(2L, fromIter.count());
        assertEquals(0L, fromIter.count());

        // (2) Stream.flatten(T[][], T, boolean): O(1) advance/skip, count(), and post-exhaustion cnt safety
        final String[][] jagged = { { "a", "b", "c" }, null, { "d" } };
        assertEquals(Arrays.asList("d", "b", "x", "x", "c", "x", "x"), Stream.flatten(jagged, "x", true).skip(2).toList());
        assertEquals(7L, Stream.flatten(jagged, "x", true).skip(2).count());
        assertEquals(0L, Stream.flatten(jagged, "x", true).skip(100).count());

        assertEquals(Arrays.asList("c", "x", "x", "x", "d", "x", "x"), Stream.flatten(jagged, "x", false).skip(2).toList());
        assertEquals(7L, Stream.flatten(jagged, "x", false).skip(2).count());
        assertEquals(0L, Stream.flatten(jagged, "x", false).skip(100).count());

        for (final boolean vertical : new boolean[] { true, false }) {
            final ObjIteratorEx<String> flatIter = Stream.flatten(new String[][] { { "a" } }, "x", vertical).iteratorEx();
            assertEquals("a", flatIter.next());
            assertThrows(NoSuchElementException.class, flatIter::next);
            assertEquals(0L, flatIter.count());
        }

        // (3) Stream.zip for CharIterator / ByteIterator: direct next() without hasNext() and padded exhaustion
        final CharIterator cA = CharIterator.of('a', 'b');
        final Iterator<String> cZip2 = Stream.zip(cA, CharIterator.empty(), (char x, char y) -> "" + x + y).iterator();
        assertThrows(NoSuchElementException.class, cZip2::next);
        assertTrue(cA.hasNext());
        assertEquals('a', cA.nextChar());

        final CharIterator cA3 = CharIterator.of('a', 'b');
        final CharIterator cB3 = CharIterator.of('x', 'y');
        final Iterator<String> cZip3 = Stream.zip(cA3, cB3, CharIterator.empty(), (char x, char y, char z) -> "" + x + y + z).iterator();
        assertThrows(NoSuchElementException.class, cZip3::next);
        assertEquals('a', cA3.nextChar());
        assertEquals('x', cB3.nextChar());

        final Iterator<String> cPadded2 = Stream.zip(CharIterator.of('a'), CharIterator.empty(), '0', '1', (char x, char y) -> "" + x + y).iterator();
        assertEquals("a1", cPadded2.next());
        assertThrows(NoSuchElementException.class, cPadded2::next);

        final Iterator<String> cPadded3 = Stream
                .zip(CharIterator.of('a'), CharIterator.empty(), CharIterator.empty(), '0', '1', '2', (char x, char y, char z) -> "" + x + y + z)
                .iterator();
        assertEquals("a12", cPadded3.next());
        assertThrows(NoSuchElementException.class, cPadded3::next);

        final ByteIterator bA = ByteIterator.of((byte) 1, (byte) 2);
        final Iterator<Integer> bZip2 = Stream.zip(bA, ByteIterator.empty(), (byte x, byte y) -> x + y).iterator();
        assertThrows(NoSuchElementException.class, bZip2::next);
        assertTrue(bA.hasNext());
        assertEquals((byte) 1, bA.nextByte());

        final ByteIterator bA3 = ByteIterator.of((byte) 1, (byte) 2);
        final ByteIterator bB3 = ByteIterator.of((byte) 10, (byte) 20);
        final Iterator<Integer> bZip3 = Stream.zip(bA3, bB3, ByteIterator.empty(), (byte x, byte y, byte z) -> x + y + z).iterator();
        assertThrows(NoSuchElementException.class, bZip3::next);
        assertEquals((byte) 1, bA3.nextByte());
        assertEquals((byte) 10, bB3.nextByte());

        final Iterator<Integer> bPadded2 = Stream.zip(ByteIterator.of((byte) 1), ByteIterator.empty(), (byte) 0, (byte) 5, (byte x, byte y) -> x + y)
                .iterator();
        assertEquals(6, bPadded2.next());
        assertThrows(NoSuchElementException.class, bPadded2::next);

        final Iterator<Integer> bPadded3 = Stream
                .zip(ByteIterator.of((byte) 1), ByteIterator.empty(), ByteIterator.empty(), (byte) 0, (byte) 5, (byte) 7, (byte x, byte y, byte z) -> x + y + z)
                .iterator();
        assertEquals(13, bPadded3.next());
        assertThrows(NoSuchElementException.class, bPadded3::next);

        // (4) Stream.ofReversed(T[]): advance(long), count(), toArray(), and toArray(A[])
        final String[] revArr = { "a", "b", "c", "d" };
        assertEquals(Arrays.asList("c", "b", "a"), Stream.ofReversed(revArr).skip(1).toList());
        assertEquals(3L, Stream.ofReversed(revArr).skip(1).count());
        assertEquals(0L, Stream.ofReversed(revArr).skip(10).count());

        final ObjIteratorEx<String> revIter = Stream.ofReversed(revArr).iteratorEx();
        revIter.advance(1);
        assertArrayEquals(new Object[] { "c", "b", "a" }, revIter.toArray());
        assertEquals(0L, revIter.count());

        assertThrows(NullPointerException.class, () -> Stream.ofReversed(revArr).iteratorEx().toArray((String[]) null));
        final String[] oversizedRev = { "x", "y", "z", "keep" };
        final String[] revRes = Stream.ofReversed(new String[] { "a", "b" }).iteratorEx().toArray(oversizedRev);
        assertSame(oversizedRev, revRes);
        assertArrayEquals(new String[] { "b", "a", null, "keep" }, revRes);
        assertArrayEquals(new String[] { "b", "a" }, Stream.ofReversed(new String[] { "a", "b" }).iteratorEx().toArray(new String[1]));

        // (5) Stream.ofLines(Reader, false) leaves caller-owned Reader open on IOException
        final AtomicBoolean callerReaderClosed = new AtomicBoolean(false);
        final Reader failingCallerReader = new Reader() {
            @Override
            public int read(final char[] cbuf, final int off, final int len) throws IOException {
                throw new IOException("read boom");
            }

            @Override
            public void close() {
                callerReaderClosed.set(true);
            }
        };
        assertThrows(UncheckedIOException.class, () -> Stream.ofLines(failingCallerReader, false).toList());
        assertFalse(callerReaderClosed.get(), "caller-owned Reader must stay open on IOException when closeReader=false");

        final AtomicBoolean ownedReaderClosed = new AtomicBoolean(false);
        final Reader failingOwnedReader = new Reader() {
            @Override
            public int read(final char[] cbuf, final int off, final int len) throws IOException {
                throw new IOException("read boom 2");
            }

            @Override
            public void close() {
                ownedReaderClosed.set(true);
            }
        };
        assertThrows(UncheckedIOException.class, () -> Stream.ofLines(failingOwnedReader, true).toList());
        assertTrue(ownedReaderClosed.get());
    }

    @Test
    public void testZipIteratorsSnapshotsValuesForNoneOnceBeforeSizeCheck() {
        final AtomicInteger sizeCalls = new AtomicInteger();
        final AtomicInteger toArrayCalls = new AtomicInteger();
        final List<Integer> defaults = new AbstractList<>() {
            private final List<Integer> backing = new ArrayList<>(Arrays.asList(100, 200));

            @Override
            public Integer get(final int index) {
                return backing.get(index);
            }

            @Override
            public int size() {
                sizeCalls.incrementAndGet();
                return backing.size();
            }

            @Override
            public Object[] toArray() {
                toArrayCalls.incrementAndGet();
                return backing.toArray();
            }

            @Override
            public void clear() {
                backing.clear();
            }
        };

        final Stream<List<Integer>> zipped = Stream.zipIterators(Arrays.asList(Arrays.asList(1, 2).iterator(), Arrays.asList(10).iterator()), defaults,
                ArrayList<Integer>::new);
        assertEquals(1, toArrayCalls.get());
        assertEquals(0, sizeCalls.get(), "zipIterators must snapshot valuesForNone once via toArray() instead of separate size() + toArray()");

        // Mutating valuesForNone after stream construction must not affect the snapshotted defaults
        defaults.clear();
        assertEquals(Arrays.asList(Arrays.asList(1, 10), Arrays.asList(2, 200)), zipped.toList());

        // Mismatched snapshot length throws IllegalArgumentException
        assertThrows(IllegalArgumentException.class, () -> Stream.zipIterators(Arrays.asList(Arrays.asList(1).iterator(), Arrays.asList(2).iterator()),
                Collections.singletonList(0), ArrayList<Integer>::new));
    }

    @Test
    public void testZipAndZipIteratorsDirectNextWithoutHasNext() {
        // Object 2-iterator zip: direct next() does not advance first iterator when second is empty
        final Iterator<String> objA2 = Arrays.asList("a", "b").iterator();
        final Iterator<String> objZip2 = Stream.zip(objA2, Collections.<String> emptyIterator(), (a, b) -> a + b).iterator();
        assertThrows(NoSuchElementException.class, objZip2::next);
        assertTrue(objA2.hasNext());
        assertEquals("a", objA2.next());

        // Object 3-iterator zip: direct next() does not advance earlier iterators when third is empty
        final Iterator<String> objA3 = Arrays.asList("a", "b").iterator();
        final Iterator<String> objB3 = Arrays.asList("x", "y").iterator();
        final Iterator<String> objZip3 = Stream.zip(objA3, objB3, Collections.<String> emptyIterator(), (a, b, c) -> a + b + c).iterator();
        assertThrows(NoSuchElementException.class, objZip3::next);
        assertEquals("a", objA3.next());
        assertEquals("x", objB3.next());

        // Object padded 2- and 3-iterator zip throw NoSuchElementException after exhaustion
        final Iterator<String> objPad2 = Stream.zip(Arrays.asList("a").iterator(), Collections.<String> emptyIterator(), "0", "1", (a, b) -> a + b).iterator();
        assertEquals("a1", objPad2.next());
        assertThrows(NoSuchElementException.class, objPad2::next);

        final Iterator<String> objPad3 = Stream
                .zip(Arrays.asList("a").iterator(), Collections.<String> emptyIterator(), Collections.<String> emptyIterator(), "0", "1", "2",
                        (a, b, c) -> a + b + c)
                .iterator();
        assertEquals("a12", objPad3.next());
        assertThrows(NoSuchElementException.class, objPad3::next);

        // zipIterators(Collection, Function): direct next() leaves earlier iterators unconsumed
        final Iterator<Integer> ziA = Arrays.asList(1, 2).iterator();
        final Iterator<ArrayList<Integer>> zi = Stream.zipIterators(Arrays.asList(ziA, Collections.<Integer> emptyIterator()), ArrayList<Integer>::new)
                .iterator();
        assertThrows(NoSuchElementException.class, zi::next);
        assertEquals(1, ziA.next());

        // zipIterators(Collection, List, Function): direct next() throws NoSuchElementException after exhaustion
        final Iterator<ArrayList<Integer>> ziPad = Stream
                .zipIterators(Arrays.asList(Arrays.asList(1).iterator(), Collections.<Integer> emptyIterator()), Arrays.asList(0, 9), ArrayList<Integer>::new)
                .iterator();
        assertEquals(Arrays.asList(1, 9), ziPad.next());
        assertThrows(NoSuchElementException.class, ziPad::next);

        // Primitive iterator overloads on Stream.zip (Short, Int, Long, Float, Double)
        final ShortIterator shA = ShortIterator.of((short) 1, (short) 2);
        assertThrows(NoSuchElementException.class, () -> Stream.zip(shA, ShortIterator.empty(), (short a, short b) -> a + b).iterator().next());
        assertEquals((short) 1, shA.nextShort());

        final IntIterator intA = IntIterator.of(1, 2);
        assertThrows(NoSuchElementException.class, () -> Stream.zip(intA, IntIterator.empty(), (int a, int b) -> a + b).iterator().next());
        assertEquals(1, intA.nextInt());

        final LongIterator lngA = LongIterator.of(1L, 2L);
        assertThrows(NoSuchElementException.class, () -> Stream.zip(lngA, LongIterator.empty(), (long a, long b) -> a + b).iterator().next());
        assertEquals(1L, lngA.nextLong());

        final FloatIterator fltA = FloatIterator.of(1.0f, 2.0f);
        assertThrows(NoSuchElementException.class, () -> Stream.zip(fltA, FloatIterator.empty(), (float a, float b) -> a + b).iterator().next());
        assertEquals(1.0f, fltA.nextFloat());

        final DoubleIterator dblA = DoubleIterator.of(1.0, 2.0);
        assertThrows(NoSuchElementException.class, () -> Stream.zip(dblA, DoubleIterator.empty(), (double a, double b) -> a + b).iterator().next());
        assertEquals(1.0, dblA.nextDouble());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void testMergeArraysReentrantAndThrowingNextSelector() {
        // Re-entrant nextSelector draining the iterator must not throw ArrayIndexOutOfBoundsException
        final Iterator<String>[] iterRef = new Iterator[1];
        final AtomicBoolean reentered = new AtomicBoolean(false);
        final List<String> reentrantDrained = new ArrayList<>();
        final Stream<String> merged = Stream.merge(new String[] { "a1", "a2" }, new String[] { "b1", "b2" }, (a, b) -> {
            if (reentered.compareAndSet(false, true)) {
                while (iterRef[0].hasNext()) {
                    reentrantDrained.add(iterRef[0].next());
                }
            }
            return MergeResult.TAKE_FIRST;
        });

        iterRef[0] = merged.iterator();
        assertEquals("a1", iterRef[0].next());
        assertFalse(iterRef[0].hasNext());
        assertEquals(4, reentrantDrained.size());

        // Throwing nextSelector must preserve both cursors so subsequent calls do not lose elements
        final AtomicBoolean shouldThrow = new AtomicBoolean(true);
        final Iterator<String> iter = Stream.merge(new String[] { "a1", "a2" }, new String[] { "b1", "b2" }, (a, b) -> {
            if (shouldThrow.compareAndSet(true, false)) {
                throw new IllegalStateException("selector boom");
            }
            return a.compareTo(b) <= 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND;
        }).iterator();

        final IllegalStateException ex = assertThrows(IllegalStateException.class, iter::next);
        assertEquals("selector boom", ex.getMessage());

        final List<String> remaining = new ArrayList<>();
        while (iter.hasNext()) {
            remaining.add(iter.next());
        }
        assertEquals(Arrays.asList("a1", "a2", "b1", "b2"), remaining);
    }

    @Test
    @Timeout(10)
    public void testParallelZipPropagatesCancelUncompletedThreadsOnEarlyClose() throws Exception {
        // Iterator overload with cancelUncompletedThreads = true
        {
            final CountDownLatch workerBlocked = new CountDownLatch(1);
            final CountDownLatch workerInterrupted = new CountDownLatch(1);

            final Stream<Integer> s = Stream.parallelZip(Arrays.asList(1, 2, 3, 4).iterator(), Arrays.asList(10, 20, 30, 40).iterator(), (a, b) -> {
                if (a == 1) {
                    return a + b;
                }
                workerBlocked.countDown();
                try {
                    Thread.sleep(10_000);
                } catch (final InterruptedException e) {
                    workerInterrupted.countDown();
                    Thread.currentThread().interrupt();
                }
                return a + b;
            }, 2, true, StreamBase.DEFAULT_ASYNC_EXECUTOR);

            try {
                final Iterator<Integer> it = s.iterator();
                assertEquals(11, it.next());
                assertTrue(workerBlocked.await(5, TimeUnit.SECONDS));
            } finally {
                s.close();
            }

            assertTrue(workerInterrupted.await(5, TimeUnit.SECONDS), "early close must interrupt blocked parallelZip worker");
        }

        // Stream overload with cancelUncompletedThreads = true also cancels workers and closes source streams
        {
            final CountDownLatch workerBlocked = new CountDownLatch(1);
            final CountDownLatch workerInterrupted = new CountDownLatch(1);
            final AtomicBoolean srcAClosed = new AtomicBoolean(false);
            final AtomicBoolean srcBClosed = new AtomicBoolean(false);

            final Stream<Integer> s = Stream.parallelZip(Stream.of(1, 2, 3, 4).onClose(() -> srcAClosed.set(true)),
                    Stream.of(10, 20, 30, 40).onClose(() -> srcBClosed.set(true)), (a, b) -> {
                        if (a == 1) {
                            return a + b;
                        }
                        workerBlocked.countDown();
                        try {
                            Thread.sleep(10_000);
                        } catch (final InterruptedException e) {
                            workerInterrupted.countDown();
                            Thread.currentThread().interrupt();
                        }
                        return a + b;
                    }, 2, true, StreamBase.DEFAULT_ASYNC_EXECUTOR);

            try {
                final Iterator<Integer> it = s.iterator();
                assertEquals(11, it.next());
                assertTrue(workerBlocked.await(5, TimeUnit.SECONDS));
            } finally {
                s.close();
            }

            assertTrue(workerInterrupted.await(5, TimeUnit.SECONDS), "early close must interrupt blocked parallelZip(Stream, Stream) worker");
            assertTrue(srcAClosed.get());
            assertTrue(srcBClosed.get());
        }
    }

    @Test
    public void testWave6AwaitSubscriberWindowFactoriesZipParallelConcatAndMerge() {
        // awaitSubscriber rethrows Error directly (not wrapped in RuntimeException)
        final AssertionError subscriberErr = new AssertionError("subscriber error");
        final AssertionError caughtErr = assertThrows(AssertionError.class, () -> {
            try (Stream<Integer> s = Stream.of(1, 2).addSubscriber(sub -> {
                sub.count();
                throw subscriberErr;
            }, 16, 5_000L, r -> new Thread(r).start())) {
                assertEquals(Arrays.asList(1, 2), s.toList());
            }
        });
        assertSame(subscriberErr, caughtErr);

        // window init() failure (startTimeSupplier throws on first call) does not corrupt retry; overflow fails cleanly
        final AtomicInteger startCalls = new AtomicInteger(0);
        try (Stream<List<Integer>> w = Stream.of(1, 2).window(Duration.ofMillis(20), () -> {
            if (startCalls.getAndIncrement() == 0) {
                throw new IllegalStateException("startTime boom");
            }
            return System.currentTimeMillis();
        }, ArrayList::new)) {
            final Iterator<List<Integer>> it = w.iterator();
            assertThrows(IllegalStateException.class, it::hasNext);
            final List<Integer> collected = new ArrayList<>();
            while (it.hasNext()) {
                collected.addAll(it.next());
            }
            assertEquals(Arrays.asList(1, 2), collected);
        }

        try (Stream<List<Integer>> overflowWindow = Stream.of(1).window(Duration.ofMillis(10), () -> Long.MAX_VALUE, ArrayList::new)) {
            assertThrows(ArithmeticException.class, overflowWindow::toList);
        }

        // of(Collection, i, i) returns empty; primitive-array of(), ofReversed(), repeat() toList()
        assertTrue(Stream.of(Arrays.asList(1, 2, 3), 1, 1).toList().isEmpty());
        assertEquals(Arrays.asList(true, false), Stream.of(new boolean[] { false, true, false, true }, 1, 3).toList());
        assertEquals(Arrays.asList('b', 'c'), Stream.of(new char[] { 'a', 'b', 'c', 'd' }, 1, 3).toList());
        assertEquals(Arrays.asList((byte) 2, (byte) 3), Stream.of(new byte[] { 1, 2, 3, 4 }, 1, 3).toList());
        assertEquals(Arrays.asList((short) 2, (short) 3), Stream.of(new short[] { 1, 2, 3, 4 }, 1, 3).toList());
        assertEquals(Arrays.asList(2, 3), Stream.of(new int[] { 1, 2, 3, 4 }, 1, 3).toList());
        assertEquals(Arrays.asList(2L, 3L), Stream.of(new long[] { 1L, 2L, 3L, 4L }, 1, 3).toList());
        assertEquals(Arrays.asList(2.0f, 3.0f), Stream.of(new float[] { 1.0f, 2.0f, 3.0f, 4.0f }, 1, 3).toList());
        assertEquals(Arrays.asList(2.0, 3.0), Stream.of(new double[] { 1.0, 2.0, 3.0, 4.0 }, 1, 3).toList());
        assertEquals(Arrays.asList("c", "b", "a"), Stream.ofReversed(new String[] { "a", "b", "c" }).toList());
        assertEquals(Arrays.asList("x", "x", "x"), Stream.repeat("x", 3).toList());

        // zipIterables & parallelZip validate arguments BEFORE invoking iterable.iterator()
        final AtomicBoolean iterCalled = new AtomicBoolean(false);
        final Iterable<Integer> spyingIterable = () -> {
            iterCalled.set(true);
            return Arrays.asList(1, 2).iterator();
        };
        assertThrows(IllegalArgumentException.class, () -> Stream.zipIterables(Arrays.asList(spyingIterable, spyingIterable), Arrays.asList(0), list -> list));
        assertFalse(iterCalled.get());
        assertThrows(IllegalArgumentException.class, () -> Stream.parallelZip(spyingIterable, spyingIterable, Integer::sum, 0));
        assertFalse(iterCalled.get());

        // parallelConcat early close propagates input stream close failures
        final IllegalStateException concatCloseErr = new IllegalStateException("concat close boom");
        final Stream<Integer> concatStream = Stream.parallelConcat(Arrays.asList(Stream.repeat(1, 100_000).onClose(() -> {
            throw concatCloseErr;
        }), Stream.repeat(2, 100_000)), 2);
        final Iterator<Integer> concatIt = concatStream.iterator();
        assertTrue(concatIt.hasNext());
        concatIt.next();
        assertSame(concatCloseErr, assertThrows(IllegalStateException.class, concatStream::close));

        // parallelMerge & parallelMergeIterators with >3 sources preserve total order and tie stability
        final List<List<Pair<Integer, String>>> runs = Arrays.asList(Arrays.asList(Pair.of(1, "s0"), Pair.of(5, "s0")),
                Arrays.asList(Pair.of(1, "s1"), Pair.of(4, "s1")), Arrays.asList(Pair.of(2, "s2"), Pair.of(5, "s2")),
                Arrays.asList(Pair.of(1, "s3"), Pair.of(3, "s3")), Arrays.asList(Pair.of(2, "s4"), Pair.of(6, "s4")));
        final List<Pair<Integer, String>> expectedMerged = Arrays.asList(Pair.of(1, "s0"), Pair.of(1, "s1"), Pair.of(1, "s3"), Pair.of(2, "s2"),
                Pair.of(2, "s4"), Pair.of(3, "s3"), Pair.of(4, "s1"), Pair.of(5, "s0"), Pair.of(5, "s2"), Pair.of(6, "s4"));

        final List<Pair<Integer, String>> mergedIterators = Stream
                .parallelMergeIterators(Stream.of(runs).map(List::iterator).toList(),
                        (a, b) -> a.left() <= b.left() ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND, 3)
                .toList();
        assertEquals(expectedMerged, mergedIterators);

        final List<Pair<Integer, String>> mergedStreams = Stream
                .parallelMerge(Stream.of(runs).map(Stream::of).toList(), (a, b) -> a.left() <= b.left() ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND, 3)
                .toList();
        assertEquals(expectedMerged, mergedStreams);
    }

    @Test
    public void testWindowHandlerValidationOrderSingleEvalAndCloseOnFailure() {
        final RuntimeException cacheBoom = new IllegalStateException("cache boom");
        final WindowHandler<Integer, List<Integer>> throwingCacheHandler = new WindowHandler<>() {
            @Override
            public int cacheSizeForLateData() {
                throw cacheBoom;
            }
        };

        final AtomicBoolean closedSliding = new AtomicBoolean(false);
        assertSame(cacheBoom,
                assertThrows(IllegalStateException.class,
                        () -> Stream.of(1)
                                .onClose(() -> closedSliding.set(true))
                                .window(Duration.ofMillis(10), Duration.ofMillis(5), () -> 0L, throwingCacheHandler, Collectors.toList())));
        assertTrue(closedSliding.get());

        final AtomicBoolean closedBounded = new AtomicBoolean(false);
        assertSame(cacheBoom,
                assertThrows(IllegalStateException.class,
                        () -> Stream.of(1)
                                .onClose(() -> closedBounded.set(true))
                                .window(Duration.ofMillis(10), 5, () -> 0L, throwingCacheHandler, Collectors.toList())));
        assertTrue(closedBounded.get());

        final RuntimeException extractorBoom = new IllegalStateException("extractor boom");
        final WindowHandler<Integer, List<Integer>> throwingExtractorHandler = new WindowHandler<>() {
            @Override
            public java.util.function.ToLongFunction<Integer> timeExtractor() {
                throw extractorBoom;
            }
        };

        final AtomicBoolean closedExtractor = new AtomicBoolean(false);
        assertSame(extractorBoom,
                assertThrows(IllegalStateException.class,
                        () -> Stream.of(1)
                                .onClose(() -> closedExtractor.set(true))
                                .window(Duration.ofMillis(10), Duration.ofMillis(5), () -> 0L, throwingExtractorHandler, Collectors.toList())));
        assertTrue(closedExtractor.get());

        // Package-private window(..., async) validates windowHandler.cacheSizeForLateData() before startTimeSupplier/collector
        final AtomicBoolean handlerQueried = new AtomicBoolean(false);
        final WindowHandler<Integer, List<Integer>> spyNegativeCacheHandler = new WindowHandler<>() {
            @Override
            public int cacheSizeForLateData() {
                handlerQueried.set(true);
                return 0;
            }
        };
        assertThrows(IllegalArgumentException.class,
                () -> Stream.of(1).window(Duration.ofMillis(10), Duration.ofMillis(5), null, spyNegativeCacheHandler, Collectors.toList(), false));
        assertTrue(handlerQueried.get());
        handlerQueried.set(false);
        assertThrows(IllegalArgumentException.class,
                () -> Stream.of(1).window(Duration.ofMillis(10), 5, null, spyNegativeCacheHandler, Collectors.toList(), false));
        assertTrue(handlerQueried.get());

        // Each WindowHandler accessor is evaluated at most once per window(...) setup
        final AtomicInteger cacheCalls = new AtomicInteger();
        final AtomicInteger lateActionCalls = new AtomicInteger();
        final AtomicInteger extractorCalls = new AtomicInteger();
        final AtomicInteger delayCalls = new AtomicInteger();
        final AtomicInteger wrapperCalls = new AtomicInteger();

        final WindowHandler<Long, List<Long>> countingHandler = new WindowHandler<>() {
            @Override
            public int cacheSizeForLateData() {
                cacheCalls.incrementAndGet();
                return 2;
            }

            @Override
            public OnLateDataAction<Long, List<Long>> onLateDataAction() {
                lateActionCalls.incrementAndGet();
                return (start, end, eventTime, element, container) -> container.add(element);
            }

            @Override
            public java.util.function.ToLongFunction<Long> timeExtractor() {
                extractorCalls.incrementAndGet();
                return Long::longValue;
            }

            @Override
            public boolean delayForLateData() {
                delayCalls.incrementAndGet();
                return false;
            }

            @Override
            public com.landawn.abacus.util.function.ObjLongFunction<Long, com.landawn.abacus.util.Timed<Long>> timeWrapper() {
                wrapperCalls.incrementAndGet();
                return com.landawn.abacus.util.Timed::of;
            }
        };

        final List<List<Long>> windows = Stream.of(100L, 105L, 125L)
                .window(Duration.ofMillis(20), Duration.ofMillis(20), () -> 100L, countingHandler, Collectors.toList(), false)
                .toList();
        assertEquals(Arrays.asList(Arrays.asList(100L, 105L), Collections.singletonList(125L)), windows);
        assertEquals(1, cacheCalls.get());
        assertEquals(1, lateActionCalls.get());
        assertEquals(1, extractorCalls.get());
        assertEquals(1, delayCalls.get());
        assertEquals(1, wrapperCalls.get());
    }

    @Test
    @Timeout(value = 10, unit = TimeUnit.SECONDS)
    public void testDropWhileAndTakeWhileAddSubscriberCompletionAndCloseRace() {
        // Full-stream drop completes subscriber without waiting for main stream close()
        final java.util.concurrent.CompletableFuture<List<Integer>> dropped = new java.util.concurrent.CompletableFuture<>();
        final List<List<Integer>> appended = Stream.of(1, 2, 3)
                .dropWhileAddSubscriber(x -> true, sub -> dropped.complete(sub.toList()))
                .map(Collections::singletonList)
                .append(Stream.defer(() -> Stream.just(dropped.join())))
                .toList();
        assertEquals(Collections.singletonList(Arrays.asList(1, 2, 3)), appended);

        // Early main stream close lets subscriber drain dropped prefix and marks drop completed on exhaustion
        final AtomicInteger exhaustedHasNextCalls = new AtomicInteger();
        final Iterator<Integer> rawIter = new Iterator<>() {
            private int idx = 0;

            @Override
            public boolean hasNext() {
                if (idx < 2) {
                    return true;
                }
                exhaustedHasNextCalls.incrementAndGet();
                return false;
            }

            @Override
            public Integer next() {
                if (idx >= 2) {
                    throw new NoSuchElementException();
                }
                return ++idx;
            }
        };
        final List<Integer> subCollected = Collections.synchronizedList(new ArrayList<>());
        assertTrue(Stream.of(rawIter).dropWhileAddSubscriber(x -> true, sub -> {
            final Iterator<Integer> subIt = sub.iterator();
            while (subIt.hasNext()) {
                subCollected.add(subIt.next());
            }
            assertFalse(subIt.hasNext());
        }).limit(0).toList().isEmpty());
        assertEquals(Arrays.asList(1, 2), subCollected);
        assertEquals(1, exhaustedHasNextCalls.get());

        // takeWhileAddSubscriber when all elements match predicate records take completion on exhaustion
        final List<Integer> takenRemains = Collections.synchronizedList(new ArrayList<>());
        final List<Integer> takenMain = Stream.of(10, 20, 30).takeWhileAddSubscriber(x -> true, sub -> takenRemains.addAll(sub.toList())).toList();
        assertEquals(Arrays.asList(10, 20, 30), takenMain);
        assertTrue(takenRemains.isEmpty());

        // Review 2026-11-28: once the main stream saw the source exhausted, neither it nor the subscriber asks the source
        // hasNext() again (the upstream-exhausted latch), and the subscriber's own iterator reports no element.
        final AtomicInteger takeExhaustedHasNextCalls = new AtomicInteger();
        final Iterator<Integer> takeRawIter = new Iterator<>() {
            private int idx = 0;

            @Override
            public boolean hasNext() {
                if (idx < 3) {
                    return true;
                }
                takeExhaustedHasNextCalls.incrementAndGet();
                return false;
            }

            @Override
            public Integer next() {
                if (idx >= 3) {
                    throw new NoSuchElementException();
                }
                return ++idx;
            }
        };
        final List<Integer> takeSubCollected = Collections.synchronizedList(new ArrayList<>());
        final AtomicInteger subscriberRuns = new AtomicInteger();
        assertEquals(Arrays.asList(1, 2, 3), Stream.of(takeRawIter).takeWhileAddSubscriber(x -> true, sub -> {
            subscriberRuns.incrementAndGet();
            final Iterator<Integer> subIt = sub.iterator();
            while (subIt.hasNext()) {
                takeSubCollected.add(subIt.next());
            }
            assertFalse(subIt.hasNext());
        }).toList());
        assertEquals(1, subscriberRuns.get());
        assertTrue(takeSubCollected.isEmpty());
        assertEquals(1, takeExhaustedHasNextCalls.get(), "the exhausted source is asked hasNext() exactly once");

        // Concurrent completion of main stream and short-circuiting subscriber never raises spurious failure
        for (int i = 0; i < 40; i++) {
            assertEquals(Arrays.asList(1, 2, 3, 4, 5), Stream.of(1, 2, 3, 4, 5).addSubscriber(s -> s.limit(1).toList()).toList());
        }
    }

    @Test
    @Timeout(value = 10, unit = TimeUnit.SECONDS)
    public void testCallAsyncAndRunAsyncBindCustomExecutorBeforeSubmission() throws Exception {
        final AtomicInteger execCount = new AtomicInteger();
        final java.util.concurrent.Executor directTrackingExecutor = command -> {
            execCount.incrementAndGet();
            command.run();
        };

        final AtomicBoolean closed1 = new AtomicBoolean(false);
        final Integer size = Stream.of(1, 2, 3)
                .onClose(() -> closed1.set(true))
                .callAsync(Stream::toList, directTrackingExecutor)
                .thenCallAsync((final List<Integer> list) -> list.size())
                .get();
        assertEquals(3, size);
        assertTrue(closed1.get());
        assertEquals(2, execCount.get());

        final java.util.concurrent.RejectedExecutionException rejected = new java.util.concurrent.RejectedExecutionException("rejected");
        final AtomicInteger closeCount = new AtomicInteger();
        assertSame(rejected, assertThrows(java.util.concurrent.RejectedExecutionException.class,
                () -> Stream.of(1, 2).onClose(closeCount::incrementAndGet).runAsync(Stream::count, command -> {
                    throw rejected;
                })));
        assertEquals(1, closeCount.get());
    }
}
