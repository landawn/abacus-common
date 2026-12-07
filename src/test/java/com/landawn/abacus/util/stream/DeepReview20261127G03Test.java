package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Duration;
import com.landawn.abacus.util.Fn;
import com.landawn.abacus.util.stream.Stream.WindowHandler;

/**
 * Deep review 2026-11-27, group G03: {@code Stream.java} lines 11879-17846 (persist*, toJdkStream/transformViaJdkStream,
 * sps*, sjps, filterE/mapE/flatMapE/flatmapE, crossJoin/innerJoin/fullJoin/leftJoin/rightJoin/groupJoin/joinByRange,
 * maxWait and the duration-based window overloads).
 */
public class DeepReview20261127G03Test extends TestBase {

    private static BaseStream.ParallelSettings settings(final ExecutorService exec) {
        return BaseStream.ParallelSettings.builder().maxThreadNum(3).splitStrategy(BaseStream.SplitStrategy.ARRAY).executor(exec).build();
    }

    private static void assertSameParallelSettings(final Stream<?> expected, final Stream<?> actual) {
        assertTrue(actual.isParallel());
        assertEquals(expected.maxThreadNum(), actual.maxThreadNum());
        assertEquals(expected.splitStrategy(), actual.splitStrategy());
        assertSame(expected.asyncExecutor(), actual.asyncExecutor());
        assertEquals(expected.cancelUncompletedThreads(), actual.cancelUncompletedThreads());
    }

    // G03-1: transformViaJdkStream(transfer[, false]) on a parallel stream moved the result to the shared default pool with the
    // default thread count (Stream.from(jdk) parallelizes with the DEFAULT settings); Int/Long/DoubleStream keep the settings.
    @Test
    public void testTransformViaJdkStreamKeepsTheParallelSettings() {
        final ExecutorService exec = Executors.newFixedThreadPool(3);

        try {
            final AtomicInteger closed = new AtomicInteger();
            final Stream<Integer> p0 = Stream.of(1, 2, 3, 4, 5, 6, 7, 8).parallel(settings(exec));
            // the cancel flag is only reachable through the internal 4-arg parallel(...)
            final Stream<Integer> src = p0.parallel(3, p0.splitStrategy(), p0.asyncExecutor(), true).onClose(closed::incrementAndGet);
            assertEquals(3, src.maxThreadNum());
            assertTrue(src.cancelUncompletedThreads());

            final Stream<Integer> r = src.transformViaJdkStream(s -> s.map(x -> x * 2));
            assertSameParallelSettings(src, r);
            assertEquals(Arrays.asList(2, 4, 6, 8, 10, 12, 14, 16), r.sorted().toList());
            assertEquals(1, closed.get());

            // the single-argument overload delegates to the same path
            final Stream<Integer> p1 = Stream.of(1, 2, 3, 4).parallel(settings(exec));
            final Stream<Integer> r1 = p1.transformViaJdkStream(s -> s.filter(x -> x % 2 == 0), false);
            assertSameParallelSettings(p1, r1);
            assertEquals(Arrays.asList(2, 4), r1.sorted().toList());
        } finally {
            exec.shutdownNow();
        }
    }

    @Test
    public void testTransformViaJdkStreamModesAreUnchanged() {
        final ExecutorService exec = Executors.newFixedThreadPool(3);

        try {
            // a JDK pipeline turned sequential stays sequential
            final Stream<Integer> r2 = Stream.of(1, 2, 3, 4).parallel(settings(exec)).transformViaJdkStream(s -> s.sequential().map(x -> x * 2));
            assertFalse(r2.isParallel());
            assertEquals(Arrays.asList(2, 4, 6, 8), r2.toList());

            // a sequential receiver whose JDK pipeline turns parallel gets the default settings (nothing to carry over)
            final Stream<Integer> r3 = Stream.of(1, 2, 3, 4).transformViaJdkStream(s -> s.parallel().map(x -> x * 2));
            assertTrue(r3.isParallel());
            assertEquals(StreamBase.DEFAULT_MAX_THREAD_NUM, r3.maxThreadNum());
            assertEquals(Arrays.asList(2, 4, 6, 8), r3.sorted().toList());

            // deferred: the outer stream starts sequential, the function runs on traversal
            final AtomicInteger calls = new AtomicInteger();
            final Stream<Integer> r4 = Stream.of(1, 2, 3, 4).parallel(settings(exec)).transformViaJdkStream(s -> {
                calls.incrementAndGet();
                return s.map(x -> x * 2);
            }, true);
            assertFalse(r4.isParallel());
            assertEquals(0, calls.get());
            assertEquals(Arrays.asList(2, 4, 6, 8), r4.sorted().toList());
            assertEquals(1, calls.get());

            // a failing transfer still closes the (parallel) receiver
            final AtomicInteger closed = new AtomicInteger();
            final Stream<Integer> src = Stream.of(1, 2, 3, 4).parallel(settings(exec)).onClose(closed::incrementAndGet);
            assertThrows(IllegalStateException.class, () -> src.transformViaJdkStream(s -> {
                throw new IllegalStateException("boom");
            }));
            assertEquals(1, closed.get());

            // deep review 2026-11-30 (round 12, D3): a null JDK result is a NullPointerException, the receiver closed first (it used to be
            // an empty stream that closed the receiver when it was closed)
            final AtomicInteger closed2 = new AtomicInteger();
            assertEquals("transfer returned null", assertThrows(NullPointerException.class,
                    () -> Stream.of(1, 2).parallel(settings(exec)).onClose(closed2::incrementAndGet).transformViaJdkStream(s -> null)).getMessage());
            assertEquals(1, closed2.get());
        } finally {
            exec.shutdownNow();
        }
    }

    // Correctness of the duration-based sliding-window path touched by G03-2 (overlap queue iterator now a local).
    @Test
    public void testEventTimeSlidingWindows() {
        final WindowHandler<Long, List<Long>> handler = WindowHandler.<Long, List<Long>> builder().timeExtractor(x -> x).build();

        final List<List<Long>> expected = Arrays.asList(Arrays.asList(0L, 1L, 2L, 3L), Arrays.asList(2L, 3L, 4L, 5L), Arrays.asList(4L, 5L, 6L, 7L),
                Arrays.asList(6L, 7L, 8L, 9L), Arrays.asList(8L, 9L));

        // array-backed source: read directly
        assertEquals(expected,
                Stream.of(0L, 1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L)
                        .window(Duration.ofMillis(4), Duration.ofMillis(2), () -> 0L, handler, Collectors.toList())
                        .toList());

        // iterator-backed source: read through the background buffer
        assertEquals(expected,
                Stream.of(Arrays.asList(0L, 1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L).iterator())
                        .window(Duration.ofMillis(4), Duration.ofMillis(2), () -> 0L, handler, Collectors.toList())
                        .toList());

        // gaps between windows (increment > duration): elements in a gap belong to no window
        assertEquals(Arrays.asList(Arrays.asList(0L, 1L), Arrays.asList(3L, 4L), Arrays.asList(6L, 7L), Arrays.asList(9L)),
                Stream.of(0L, 1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L)
                        .window(Duration.ofMillis(2), Duration.ofMillis(3), () -> 0L, handler, Collectors.toList())
                        .toList());

        // a sliding window repeats each overlapped element; repeated runs give the same windows (no state kept between streams)
        final List<Long> counts = Stream.of(0L, 1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L)
                .window(Duration.ofMillis(6), Duration.ofMillis(2), () -> 0L, WindowHandler.<Long, Long> builder().timeExtractor(x -> x).build(),
                        Collectors.counting())
                .toList();
        assertEquals(Arrays.asList(6L, 6L, 6L, 4L, 2L), counts);
    }

    @Test
    public void testMaxWaitBasics() {
        // array-backed sources are read directly: no default values, nulls kept
        assertEquals(Arrays.asList(1, null, 3), Stream.of(1, null, 3).maxWait(Duration.ofSeconds(1), 0).toList());

        // iterator-backed: nulls kept, reading to the end closes the upstream
        final AtomicInteger closed = new AtomicInteger();
        final Stream<Integer> s = Stream.of(Arrays.asList(1, null, 3).iterator()).onClose(closed::incrementAndGet).maxWait(Duration.ofSeconds(5), -1);
        final Iterator<Integer> it = s.iterator();
        final List<Integer> seen = new ArrayList<>();

        while (it.hasNext()) {
            seen.add(it.next());
        }

        assertEquals(Arrays.asList(1, null, 3), seen);
        assertEquals(1, closed.get());
        s.close();
        assertEquals(1, closed.get());

        // an upstream failure is reported once, after the elements read before it
        final Iterator<Integer> failing = new Iterator<>() {
            private int i = 0;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public Integer next() {
                if (i++ == 2) {
                    throw new IllegalStateException("boom");
                }

                return i;
            }
        };

        final List<Integer> seen2 = new ArrayList<>();
        final AtomicInteger closed2 = new AtomicInteger();
        final IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> Stream.of(failing).onClose(closed2::incrementAndGet).maxWait(Duration.ofSeconds(5), -1).forEach(seen2::add));
        assertEquals("boom", e.getMessage());
        assertEquals(Arrays.asList(1, 2), seen2);
        assertEquals(1, closed2.get());
    }

    @Test
    public void testSpsChunkedAndJoinsWithNullKeys() {
        // sps(maxThreadNum, chunkSize, op): a null stream returned for a chunk is empty
        assertEquals(Arrays.asList(1, 3), Stream.of(1, 2, 3).sps(2, 1, chunk -> chunk.get(0) == 2 ? null : Stream.of(chunk)).sorted().toList());
        assertEquals(Arrays.asList(1, 3, 5, 7), Stream.of(1, 2, 3, 4, 5, 6, 7).parallel(3).spsFilter(3, 2, x -> x % 2 == 1).sorted().toList());

        // keys use ordinary map equality: null keys match each other, for the Collection and the Stream overloads alike
        final List<String> left = Arrays.asList("a", null, "b");
        final List<String> right = Arrays.asList(null, "a", "c");

        assertEquals("[(a, a), (null, null)]", Stream.of(left).innerJoin(Stream.of(right), Fn.identity(), Fn.identity(), Fn.pair()).toList().toString());
        assertEquals("[(a, a), (null, null), (b, null), (null, c)]",
                Stream.of(left).fullJoin(Stream.of(right), Fn.identity(), Fn.identity(), Fn.pair()).toList().toString());
        assertEquals("[(a, [a]), (null, [null]), (b, [])]",
                Stream.of(left).groupJoin(Stream.of(right), Fn.<String> identity(), Fn.<String> identity(), Fn.pair()).toList().toString());
    }
}
