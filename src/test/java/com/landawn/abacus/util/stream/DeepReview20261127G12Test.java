package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.AsyncExecutor;

/**
 * Deep review 2026-11-27, group G12: {@code AbstractStream} from {@code toArrayWithoutClosing()} to the end of the file
 * (materializing intermediate operations, cycled, buffered, onEachSave/persist*, the joins, joinByRange).
 */
@SuppressWarnings({ "rawtypes", "unchecked" })
public class DeepReview20261127G12Test extends TestBase {

    private static Integer[] zeroTo(final int n) {
        final Integer[] a = new Integer[n];

        for (int i = 0; i < n; i++) {
            a[i] = i;
        }

        return a;
    }

    private static List<Integer> zeroToList(final int n) {
        return new ArrayList<>(Arrays.asList(zeroTo(n)));
    }

    private static Stream<Integer> parallelOf(final Stream<Integer> sequential, final AsyncExecutor asyncExecutor) {
        return (Stream<Integer>) ((StreamBase) sequential).parallel(3, BaseStream.SplitStrategy.ITERATOR, asyncExecutor, true);
    }

    private static void assertSameParallelSettings(final Stream<?> source, final Stream<?> result, final String what) {
        final StreamBase s = (StreamBase) source;
        final StreamBase r = (StreamBase) result;

        assertTrue(result.isParallel(), what);
        assertEquals(s.maxThreadNum(), r.maxThreadNum(), what);
        assertEquals(s.splitStrategy(), r.splitStrategy(), what);
        assertSame(s.asyncExecutor(), r.asyncExecutor(), what);
        assertEquals(s.cancelUncompletedThreads(), r.cancelUncompletedThreads(), what);
    }

    // ---- buffered(..) keeps a parallel stream parallel ----

    // A parallel iterator-backed stream's buffered(n) and every buffered(queue) returned a sequential stream, while a
    // parallel array-backed stream's buffered(n) (ArrayStream.buffered(int)) stayed parallel with its settings.
    @Test
    public void testBufferedKeepsParallelSettings() {
        final ExecutorService executor = Executors.newFixedThreadPool(3);

        try {
            final AsyncExecutor asyncExecutor = ((StreamBase) Stream.of(1).parallel(3, executor)).asyncExecutor();

            {
                final Stream<Integer> src = parallelOf(Stream.of(zeroToList(50).iterator()), asyncExecutor);
                final Stream<Integer> buffered = src.buffered(8);
                assertSameParallelSettings(src, buffered, "iterator-backed buffered(int)");
                assertEquals(zeroToList(50), buffered.map(x -> x).sorted().toList());
            }

            {
                final Stream<Integer> src = parallelOf(Stream.of(zeroToList(50).iterator()), asyncExecutor);
                final Stream<Integer> buffered = src.buffered();
                assertSameParallelSettings(src, buffered, "iterator-backed buffered()");
                assertEquals(zeroToList(50), buffered.sorted().toList());
            }

            {
                final Stream<Integer> src = parallelOf(Stream.of(zeroTo(50)), asyncExecutor);
                final Stream<Integer> buffered = src.buffered(new ArrayBlockingQueue<>(8));
                assertSameParallelSettings(src, buffered, "array-backed buffered(queue)");
                assertEquals(zeroToList(50), buffered.sorted().toList());
            }

            {
                final Stream<Integer> src = parallelOf(Stream.of(zeroToList(50).iterator()), asyncExecutor);
                final Stream<Integer> buffered = src.buffered(new ArrayBlockingQueue<>(8));
                assertSameParallelSettings(src, buffered, "iterator-backed buffered(queue)");
                assertEquals(zeroToList(50), buffered.sorted().toList());
            }

            {
                // Reference: unchanged, already parallel before.
                final Stream<Integer> src = parallelOf(Stream.of(zeroTo(50)), asyncExecutor);
                final Stream<Integer> buffered = src.buffered(8);
                assertSameParallelSettings(src, buffered, "array-backed buffered(int)");
                assertEquals(zeroToList(50), buffered.sorted().toList());
            }
        } finally {
            executor.shutdown();
        }
    }

    // The sequential path is unchanged: sequential result, sorted flag kept, the source and the buffer are closed once,
    // in order (buffer first), and the source is released as soon as the buffered stream is read to its end.
    @Test
    public void testBufferedSequentialUnchanged() {
        final List<String> events = Collections.synchronizedList(new ArrayList<>());

        final Stream<Integer> src = Stream.of(Arrays.asList(3, 1, 2).iterator()).sorted().onClose(() -> events.add("source"));
        final Stream<Integer> buffered = src.buffered(2);

        assertFalse(buffered.isParallel());
        assertTrue(((StreamBase) buffered).isSorted());

        final Iterator<Integer> iter = buffered.iterator();
        final List<Integer> read = new ArrayList<>();

        while (iter.hasNext()) {
            read.add(iter.next());
        }

        assertEquals(Arrays.asList(1, 2, 3), read);
        // Released on exhaustion, before the buffered stream itself is closed.
        assertEquals(Arrays.asList("source"), events);
        assertThrows(NoSuchElementException.class, iter::next);

        buffered.close();
        assertEquals(Arrays.asList("source"), events);
    }

    // Closing a buffered parallel stream before it is read closes the source once.
    @Test
    public void testBufferedParallelCloseBeforeTraversalClosesSourceOnce() {
        final AtomicInteger closes = new AtomicInteger();
        final Stream<Integer> buffered = Stream.of(zeroToList(10).iterator()).onClose(closes::incrementAndGet).parallel(2).buffered(4);

        assertTrue(buffered.isParallel());
        buffered.close();
        assertEquals(1, closes.get());

        final AtomicInteger closes2 = new AtomicInteger();
        assertEquals(45, Stream.of(zeroToList(10).iterator()).onClose(closes2::incrementAndGet).parallel(2).buffered(4).mapToInt(x -> x).sum());
        assertEquals(1, closes2.get());
    }

    // ---- cycled(rounds) ----

    // rounds >= 2 is never sorted, so a later sorted() really sorts (the dead "rounds <= 1" sortedness terms were removed).
    @Test
    public void testCycledRoundsIsNotSorted() {
        final Stream<Integer> cycled = Stream.of(Arrays.asList(3, 1, 2).iterator()).sorted().cycled(2);

        assertFalse(((StreamBase) cycled).isSorted());
        assertEquals(Arrays.asList(1, 1, 2, 2, 3, 3), cycled.sorted().toList());

        assertEquals(Arrays.asList(1, 2, 3), Stream.of(Arrays.asList(3, 1, 2).iterator()).sorted().cycled(1).toList());
        assertEquals(Collections.emptyList(), Stream.of(Arrays.asList(3, 1, 2).iterator()).cycled(0).toList());
        assertEquals(Collections.emptyList(), Stream.of(new ArrayList<Integer>().iterator()).cycled(5).toList());
        assertEquals(Arrays.asList(7, 7, 7), Stream.of(Arrays.asList(7).iterator()).cycled(3).toList());
    }

    // ---- permutations() through toArrayWithoutClosing() ----

    @Test
    public void testPermutationsKeepsHandlersUntilResultIsClosed() {
        final AtomicInteger closes = new AtomicInteger();
        final Stream<List<Integer>> perms = Stream.of(Arrays.asList(1, 2, 3).iterator()).onClose(closes::incrementAndGet).permutations();

        assertEquals(0, closes.get());
        assertEquals(6, perms.toList().size());
        assertEquals(1, closes.get());

        // Array-backed and parallel sources: the same permutations, in the same order.
        assertEquals(Stream.of(Arrays.asList(1, 2, 3).iterator()).permutations().toList(), Stream.of(1, 2, 3).permutations().toList());
        assertEquals(Stream.of(1, 2, 3).permutations().toList(), Stream.of(1, 2, 3).parallel(2).permutations().sequential().toList());
        assertEquals(Arrays.asList(Collections.emptyList()), Stream.empty().permutations().toList());
    }

    // A failure while materializing the source closes this stream (failure wins over a failing close handler).
    @Test
    public void testPermutationsSourceFailureClosesStream() {
        final AtomicInteger closes = new AtomicInteger();
        final Iterator<Integer> failing = new Iterator<>() {
            private int i = 0;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public Integer next() {
                if (i++ == 2) {
                    throw new IllegalStateException("source failed");
                }

                return i;
            }
        };

        final Stream<Integer> s = Stream.of(failing).onClose(() -> {
            closes.incrementAndGet();
            throw new RuntimeException("close failed");
        });

        final IllegalStateException e = assertThrows(IllegalStateException.class, s::permutations);
        assertEquals("source failed", e.getMessage());
        assertEquals(1, e.getSuppressed().length);
        assertEquals("close failed", e.getSuppressed()[0].getMessage());
        assertEquals(1, closes.get());
        assertTrue(s.isClosed());
    }

    // ---- outer joins: the joined right elements are marked while the joined part is mapped ----

    // fullJoin/rightJoin mark the joined right elements inside the mapping of the joined part and emit the unmarked ones
    // in the tail, so a terminal that does not look at the elements (count, skip) must still run that mapping. Pins the
    // current behaviour against a future count()/advance() shortcut that would skip the mapper.
    @Test
    public void testOuterJoinTailsWithCountAndSkip() {
        final List<Integer> right = Arrays.asList(2, 3, 4);

        for (final boolean parallel : new boolean[] { false, true }) {
            final java.util.function.Supplier<Stream<Integer>> left = () -> parallel ? Stream.of(1, 2, 3).parallel(2)
                    : Stream.of(Arrays.asList(1, 2, 3).iterator());

            assertEquals(4, left.get().fullJoin(right, x -> x, x -> x).count());
            assertEquals(3, left.get().rightJoin(right, x -> x, x -> x).count());
            assertEquals(4, left.get().fullJoin(right, (a, b) -> a.equals(b)).count());
            assertEquals(3, left.get().rightJoin(right, (a, b) -> a.equals(b)).count());
            assertEquals(4, left.get().fullJoin(Stream.of(2, 3, 4), x -> x, x -> x, (a, b) -> a + ":" + b).count());
            assertEquals(3, left.get().rightJoin(Stream.of(2, 3, 4), x -> x, x -> x, (a, b) -> a + ":" + b).count());
        }

        assertEquals(Arrays.asList("null:4"),
                Stream.of(Arrays.asList(1, 2, 3).iterator()).fullJoin(right, x -> x, x -> x, (a, b) -> a + ":" + b).skip(3).toList());
        assertEquals(Arrays.asList("null:4"),
                Stream.of(Arrays.asList(1, 2, 3).iterator()).rightJoin(right, x -> x, x -> x, (a, b) -> a + ":" + b).skip(2).toList());
    }

    // ---- cartesianProduct(..) releases its axes once the product view is built ----

    @Test
    public void testCartesianProductResultAndRetryAfterTooLarge() {
        final AtomicInteger closes = new AtomicInteger();
        final Stream<List<Integer>> product = Stream.of(Arrays.asList(1, 2).iterator())
                .onClose(closes::incrementAndGet)
                .cartesianProduct(Arrays.asList(Arrays.asList(3, 4), Arrays.asList(5)));

        assertEquals(0, closes.get());
        assertEquals(Arrays.asList(Arrays.asList(1, 3, 5), Arrays.asList(1, 4, 5), Arrays.asList(2, 3, 5), Arrays.asList(2, 4, 5)), product.toList());
        assertEquals(1, closes.get());

        assertEquals(4, Stream.of(1, 2).cartesianProduct(Arrays.asList(Arrays.asList(3, 4))).count());
        assertEquals(Arrays.asList(Arrays.asList(2, 4)), Stream.of(1, 2).cartesianProduct(Arrays.asList(Arrays.asList(3, 4))).skip(3).toList());
        assertEquals(0, Stream.of(1, 2).cartesianProduct(Arrays.asList(Arrays.asList(3, 4), null)).count());

        // 2 * 2^31 tuples: building the product fails, and a retry fails the same way (the axes are kept until it succeeds).
        final List<Collection<? extends Integer>> axes = new ArrayList<>();

        for (int i = 0; i < 31; i++) {
            axes.add(Arrays.asList(0, 1));
        }

        final Stream<List<Integer>> tooLarge = Stream.of(Arrays.asList(1, 2).iterator()).cartesianProduct(axes);
        final Iterator<List<Integer>> iter = tooLarge.iterator();

        assertThrows(IllegalArgumentException.class, iter::hasNext);
        assertThrows(IllegalArgumentException.class, iter::hasNext);
        tooLarge.close();
    }
}
