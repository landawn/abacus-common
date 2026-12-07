package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

// Review fixes 2026-11-26: parallel object streams on an executor that runs tasks on the calling thread (Runnable::run,
// CallerRunsPolicy on a saturated pool) no longer hang. Every parallel object stage buffers through Stream.buffered(List,
// ...): a worker run inline filled the bounded queue on the consumer's own thread and then waited forever. Such a worker
// now hands its share to the consumer, which reads it one element at a time whenever the queue is empty (as
// ParallelPrimitiveBuffer.PrimitiveRing does for the primitive streams). All of these hung on r148.
public class ReviewFixes20261126InlineExecutorTest extends TestBase {

    private static final int N = 250; // more than the bounded buffer holds
    private static final Executor INLINE = Runnable::run;

    private static Integer[] data() {
        final Integer[] a = new Integer[N];

        for (int i = 0; i < N; i++) {
            a[i] = i;
        }

        return a;
    }

    private static List<Integer> range(final int from, final int to, final int factor) {
        final List<Integer> list = new ArrayList<>();

        for (int i = from; i < to; i++) {
            list.add(i * factor);
        }

        return list;
    }

    private static List<Integer> sorted(final List<Integer> list) {
        final List<Integer> copy = new ArrayList<>(list);
        Collections.sort(copy);
        return copy;
    }

    private static <T> T within20s(final Supplier<T> action) {
        return assertTimeoutPreemptively(Duration.ofSeconds(20), action::get);
    }

    private static Stream<Integer> arraySource() {
        return Stream.of(data());
    }

    private static Stream<Integer> iteratorSource() {
        return Stream.of(java.util.Arrays.asList(data()).iterator());
    }

    private static Stream<Integer> iteratorSource(final int n) {
        return Stream.of(range(0, n, 1).iterator());
    }

    // map / filter / flatMap on array- and iterator-backed parallel streams with an inline executor.
    @Test
    public void testMapFilterFlatMapWithInlineExecutor() {
        for (final Supplier<Stream<Integer>> source : List.<Supplier<Stream<Integer>>> of(ReviewFixes20261126InlineExecutorTest::arraySource,
                ReviewFixes20261126InlineExecutorTest::iteratorSource)) {
            assertEquals(range(0, N, 2), sorted(within20s(() -> source.get().parallel(2, INLINE).map(x -> x * 2).toList())));
            assertEquals(range(0, N / 2, 2), sorted(within20s(() -> source.get().parallel(2, INLINE).filter(x -> x % 2 == 0).toList())));
            assertEquals(2L * N, (long) within20s(() -> source.get().parallel(2, INLINE).flatMap(x -> Stream.of(x, x)).count()));
        }
    }

    // All zipWith overloads (2/3 sources, with and without padding) with an inline executor; Stream.parallelZip runs them.
    @Test
    public void testZipWithAllOverloadsWithInlineExecutor() {
        for (final Supplier<Stream<Integer>> source : List.<Supplier<Stream<Integer>>> of(ReviewFixes20261126InlineExecutorTest::arraySource,
                ReviewFixes20261126InlineExecutorTest::iteratorSource)) {
            assertEquals(range(0, N, 2), sorted(within20s(() -> source.get().parallel(2, INLINE).zipWith(iteratorSource(), Integer::sum).toList())));
            assertEquals(range(0, N, 3),
                    sorted(within20s(() -> source.get().parallel(2, INLINE).zipWith(iteratorSource(), iteratorSource(), (a, b, c) -> a + b + c).toList())));
            assertEquals(range(0, N, 1),
                    sorted(within20s(() -> source.get().parallel(2, INLINE).zipWith(Stream.<Integer> empty(), 0, 0, Integer::sum).toList())));
            assertEquals(range(0, N, 1),
                    sorted(within20s(() -> source.get()
                            .parallel(2, INLINE)
                            .zipWith(Stream.<Integer> empty(), Stream.<Integer> empty(), 0, 0, 0, (a, b, c) -> a + b + c)
                            .toList())));
        }
    }

    // Null elements produced on the inline path are kept (mapped to the internal NONE marker and back, as for a pool worker).
    @Test
    public void testNullElementsOnInlinePathAreKept() {
        final List<Integer> result = within20s(() -> arraySource().parallel(2, INLINE).map(x -> x % 2 == 0 ? null : x).toList());
        assertEquals(N, result.size());
        assertEquals(N / 2, result.stream().filter(x -> x == null).count());
    }

    // Several parallel stages in a row, all on the inline executor.
    @Test
    public void testMultiStagePipelineWithInlineExecutor() {
        final List<Integer> result = within20s(() -> iteratorSource().parallel(3, INLINE).map(x -> x + 1).filter(x -> x % 5 != 0).map(x -> x * 10).toList());
        final List<Integer> expected = new ArrayList<>();

        for (int i = 1; i <= N; i++) {
            if (i % 5 != 0) {
                expected.add(i * 10);
            }
        }

        assertEquals(expected, sorted(result));
    }

    // The consumer reads the inline share lazily, one element at a time: a short-circuiting terminal stops early.
    @Test
    public void testInlineShareIsReadLazily() {
        final AtomicInteger mapperCalls = new AtomicInteger();
        final List<Integer> firstThree = within20s(() -> iteratorSource().parallel(2, INLINE).map(x -> {
            mapperCalls.incrementAndGet();
            return x;
        }).limit(3).toList());

        assertEquals(List.of(0, 1, 2), firstThree);
        assertTrue(mapperCalls.get() <= 4, "inline share must not be read ahead, mapper calls: " + mapperCalls.get());
    }

    // A failure inside the inline share is thrown to the consumer instead of hanging or being lost.
    @Test
    public void testFailureOnInlinePathIsThrown() {
        final IllegalStateException ex = assertThrows(IllegalStateException.class, () -> within20s(() -> arraySource().parallel(2, INLINE).map(x -> {
            if (x == N - 1) { // after the inline worker would have filled the buffer
                throw new IllegalStateException("inline boom");
            }

            return x;
        }).toList()));

        assertEquals("inline boom", ex.getMessage());
    }

    // CallerRunsPolicy on a saturated pool: one worker on the pool thread, the others run on the caller.
    @Test
    public void testCallerRunsPolicyOnSaturatedPool() throws Exception {
        final ThreadPoolExecutor pool = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, new SynchronousQueue<>(),
                new ThreadPoolExecutor.CallerRunsPolicy());

        // More elements than the buffer of 4 workers holds, so a caller-run worker would block on it.
        final int n = 5000;

        try {
            for (int round = 0; round < 10; round++) {
                assertEquals(range(0, n, 2), sorted(within20s(() -> iteratorSource(n).parallel(4, pool).map(x -> x * 2).toList())));
                assertEquals(range(0, n, 2), sorted(within20s(() -> iteratorSource(n).parallel(4, pool).zipWith(iteratorSource(n), Integer::sum).toList())));
            }
        } finally {
            pool.shutdownNow();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
    }

    // Primitive parallel streams converting to objects (mapToObj) go through the same object buffer.
    @Test
    public void testPrimitiveMapToObjWithInlineExecutor() {
        final int[] ints = new int[N];

        for (int i = 0; i < N; i++) {
            ints[i] = i;
        }

        assertEquals(range(0, N, 1), sorted(within20s(() -> IntStream.of(ints).parallel(2, INLINE).mapToObj(Integer::valueOf).toList())));
        assertEquals(range(0, N, 1),
                sorted(within20s(() -> IntStream.of(com.landawn.abacus.util.IntIterator.of(ints)).parallel(2, INLINE).mapToObj(Integer::valueOf).toList())));
    }

    // With an ordinary pool nothing changes: results are complete and the pool threads are released.
    @Test
    public void testOrdinaryPoolUnchanged() throws Exception {
        final java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(4);

        try {
            for (int round = 0; round < 10; round++) {
                assertEquals(range(0, N, 2), sorted(within20s(() -> iteratorSource().parallel(4, pool).map(x -> x * 2).toList())));
                assertEquals(range(0, N, 3),
                        sorted(within20s(() -> arraySource().parallel(4, pool).zipWith(iteratorSource(), iteratorSource(), (a, b, c) -> a + b + c).toList())));
            }
        } finally {
            pool.shutdown();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
    }
}
