package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.MutableBoolean;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Deep review 2026-11-30, group G16 ({@link ParallelArrayStream}).
 *
 * <ul>
 * <li>G16-1: {@code forEachUntil} on an empty or single-element parallel array stream started {@code maxThreadNum}
 * workers and ran the action on a worker thread (every other operation handles that range on the calling thread).</li>
 * <li>G16-2: {@code min}/{@code max} run their reduction through {@code reduce(..)} instead of a reducing collector;
 * the results must stay those of the sequential stream.</li>
 * </ul>
 */
public class DeepReview20261130G16Test extends TestBase {

    private static final SplitStrategy[] SPLITS = { SplitStrategy.ARRAY, SplitStrategy.ITERATOR };

    private static final ExecutorService POOL = Executors.newCachedThreadPool(r -> {
        final Thread t = new Thread(r, "DeepReview20261130G16Test-worker");
        t.setDaemon(true);
        return t;
    });

    @AfterAll
    public static void shutdownPool() {
        POOL.shutdownNow();
    }

    /** An executor that counts the tasks submitted to it and runs them on the shared daemon pool. */
    private static final class CountingExecutor implements Executor {
        final AtomicInteger tasks = new AtomicInteger();

        @Override
        public void execute(final Runnable command) {
            tasks.incrementAndGet();
            POOL.execute(command);
        }
    }

    private static Integer[] data(final int n) {
        final Integer[] a = new Integer[n];

        for (int i = 0; i < n; i++) {
            a[i] = i;
        }

        return a;
    }

    // ------------------------------------------------------------------------------------------------------------
    // G16-1 forEachUntil
    // ------------------------------------------------------------------------------------------------------------

    @Test
    public void testForEachUntil_emptyOrSingleElement_runsOnCallerWithoutWorkers() {
        for (final SplitStrategy split : SPLITS) {
            for (int len = 0; len <= 1; len++) {
                final CountingExecutor executor = new CountingExecutor();
                final AtomicInteger closed = new AtomicInteger();
                final Set<Thread> threads = ConcurrentHashMap.newKeySet();
                final List<Integer> seen = Collections.synchronizedList(new ArrayList<>());

                Stream.of(data(len))
                        .onClose(closed::incrementAndGet)
                        .parallel(new ParallelSettings(16, split, executor))
                        .forEachUntil(MutableBoolean.of(false), e -> {
                            threads.add(Thread.currentThread());
                            seen.add(e);
                        });

                final String msg = split + ", " + len + " element(s)";
                assertEquals(0, executor.tasks.get(), "no worker may be started for " + msg);
                assertEquals(len == 0 ? Collections.emptyList() : Collections.singletonList(0), seen, msg);
                assertEquals(len, threads.size(), msg);

                if (len == 1) {
                    assertSame(Thread.currentThread(), threads.iterator().next(), "the action must run on the calling thread for " + msg);
                }

                assertEquals(1, closed.get(), "the stream must be closed exactly once for " + msg);
            }
        }
    }

    @Test
    public void testForEachUntil_singleElement_actionFailureIsRethrownAndStreamClosed() {
        for (final SplitStrategy split : SPLITS) {
            final AtomicInteger closed = new AtomicInteger();
            final IOException failure = new IOException("boom");
            final Stream<Integer> stream = Stream.of(data(1)).onClose(closed::incrementAndGet).parallel(new ParallelSettings(8, split, null));

            final IOException thrown = assertThrows(IOException.class, () -> stream.forEachUntil(MutableBoolean.of(false), e -> {
                throw failure;
            }));

            assertSame(failure, thrown, split.toString());
            assertEquals(1, closed.get(), split.toString());
            assertThrows(IllegalStateException.class, stream::count);
        }
    }

    @Test
    public void testForEachUntil_singleThread_stopsExactlyAtTheFlag() {
        for (final SplitStrategy split : SPLITS) {
            final CountingExecutor executor = new CountingExecutor();
            final AtomicInteger closed = new AtomicInteger();
            final MutableBoolean flag = MutableBoolean.of(false);
            final List<Integer> seen = new ArrayList<>();

            Stream.of(data(20)).onClose(closed::incrementAndGet).parallel(new ParallelSettings(1, split, executor)).forEachUntil(flag, e -> {
                seen.add(e);

                if (e == 4) {
                    flag.setTrue();
                }
            });

            assertEquals(List.of(0, 1, 2, 3, 4), seen, split.toString());
            assertEquals(0, executor.tasks.get(), split.toString());
            assertEquals(1, closed.get(), split.toString());
        }
    }

    @Test
    public void testForEachUntil_flagAlreadySet_processesNothingAndCloses() {
        for (final SplitStrategy split : SPLITS) {
            for (final int len : new int[] { 0, 1, 2, 50 }) {
                final CountingExecutor executor = new CountingExecutor();
                final AtomicInteger closed = new AtomicInteger();
                final AtomicInteger calls = new AtomicInteger();

                Stream.of(data(len))
                        .onClose(closed::incrementAndGet)
                        .parallel(new ParallelSettings(4, split, executor))
                        .forEachUntil(MutableBoolean.of(true), e -> calls.incrementAndGet());

                assertEquals(0, calls.get(), split + ", " + len);
                assertEquals(0, executor.tasks.get(), split + ", " + len);
                assertEquals(1, closed.get(), split + ", " + len);
            }
        }
    }

    @Test
    public void testForEachUntil_parallel_processesEveryElementOnceWhileTheFlagStaysClear() {
        for (final SplitStrategy split : SPLITS) {
            for (final int len : new int[] { 2, 3, 7, 64, 1000 }) {
                for (final int threadNum : new int[] { 2, 3, 8 }) {
                    final AtomicInteger closed = new AtomicInteger();
                    final ConcurrentLinkedQueue<Integer> seen = new ConcurrentLinkedQueue<>();

                    Stream.of(data(len))
                            .onClose(closed::incrementAndGet)
                            .parallel(new ParallelSettings(threadNum, split, null))
                            .forEachUntil(MutableBoolean.of(false), seen::add);

                    final List<Integer> sorted = new ArrayList<>(seen);
                    Collections.sort(sorted);

                    assertEquals(List.of(data(len)), sorted, split + ", " + len + ", " + threadNum);
                    assertEquals(1, closed.get());
                }
            }
        }
    }

    @Test
    public void testForEachUntil_parallel_stopsAfterTheFlagIsSet() {
        for (final SplitStrategy split : SPLITS) {
            final int len = 200_000;
            final int threadNum = 4;
            final MutableBoolean flag = MutableBoolean.of(false);
            final AtomicInteger calls = new AtomicInteger();
            final AtomicInteger startedAfterFlag = new AtomicInteger();

            Stream.of(data(len)).parallel(new ParallelSettings(threadNum, split, null)).forEachUntil(flag, e -> {
                if (flag.isTrue()) {
                    startedAfterFlag.incrementAndGet();
                }

                if (calls.incrementAndGet() == 10) {
                    flag.setTrue();
                }
            });

            // Each worker checks the flag before every element: a worker can start at most one action after the flag
            // was set (it had checked the flag just before), and the worker that set the flag starts none.
            assertTrue(calls.get() >= 10, split + ": " + calls.get());
            assertTrue(startedAfterFlag.get() <= threadNum - 1, split + ": " + startedAfterFlag.get());
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // G16-2 min / max
    // ------------------------------------------------------------------------------------------------------------

    @Test
    public void testMinMax_sameAsSequential() {
        final Comparator<Integer> cmp = Comparator.naturalOrder();

        for (final SplitStrategy split : SPLITS) {
            for (final int len : new int[] { 0, 1, 2, 3, 5, 7, 64, 1001 }) {
                for (final int threadNum : new int[] { 1, 2, 3, 4, 8, 64 }) {
                    // a permutation of 0..len-1, so that min and max are unique and not at the ends
                    final Integer[] a = new Integer[len + 4];

                    for (int i = 0; i < len; i++) {
                        a[i + 2] = (int) ((i * 7919L + 13) % Math.max(1, len));
                    }

                    final Optional<Integer> expectedMin = Stream.of(a, 2, 2 + len).min(cmp);
                    final Optional<Integer> expectedMax = Stream.of(a, 2, 2 + len).max(cmp);
                    final AtomicInteger closed = new AtomicInteger();
                    final String msg = split + ", " + len + ", " + threadNum;

                    assertEquals(expectedMin,
                            Stream.of(a, 2, 2 + len).onClose(closed::incrementAndGet).parallel(new ParallelSettings(threadNum, split, null)).min(cmp), msg);
                    assertEquals(expectedMax,
                            Stream.of(a, 2, 2 + len).onClose(closed::incrementAndGet).parallel(new ParallelSettings(threadNum, split, null)).max(cmp), msg);
                    assertEquals(2, closed.get(), msg);

                    if (len > 0) {
                        assertEquals(0, expectedMin.get().intValue(), msg);
                        assertEquals(len - 1, expectedMax.get().intValue(), msg);
                    }
                }
            }
        }
    }

    @Test
    public void testMinMax_arraySplit_firstOfEquivalentElementsWins() {
        // With SplitStrategy.ARRAY the slices are reduced in order and combined in slice order: as in the sequential
        // stream, the first of several minimal (maximal) elements is the result.
        final Comparator<String> byLength = Comparator.comparingInt(String::length);
        final String[] a = { "bb1", "a1", "ccc1", "a2", "dd1", "ccc2", "a3", "ee1", "ccc3", "ff1", "a4" };

        for (final int threadNum : new int[] { 2, 3, 4, 8, 64 }) {
            assertEquals("a1", Stream.of(a).parallel(new ParallelSettings(threadNum, SplitStrategy.ARRAY, null)).min(byLength).get());
            assertEquals("ccc1", Stream.of(a).parallel(new ParallelSettings(threadNum, SplitStrategy.ARRAY, null)).max(byLength).get());
        }
    }

    @Test
    public void testMinMax_selectedNullElementIsNullPointerException() {
        final Integer[] a = { 3, null, 7, 1, null, 5 };

        for (final SplitStrategy split : SPLITS) {
            final AtomicInteger closed = new AtomicInteger();

            assertThrows(NullPointerException.class,
                    () -> Stream.of(a)
                            .onClose(closed::incrementAndGet)
                            .parallel(new ParallelSettings(3, split, null))
                            .min(Comparator.nullsFirst(Comparator.naturalOrder())));
            assertThrows(NullPointerException.class,
                    () -> Stream.of(a)
                            .onClose(closed::incrementAndGet)
                            .parallel(new ParallelSettings(3, split, null))
                            .max(Comparator.nullsLast(Comparator.naturalOrder())));
            assertEquals(2, closed.get(), split.toString());

            // a null that is not selected is fine
            assertEquals(1, Stream.of(a).parallel(new ParallelSettings(3, split, null)).min(Comparator.nullsLast(Comparator.naturalOrder())).get().intValue());
            assertEquals(7, Stream.of(a).parallel(new ParallelSettings(3, split, null)).max(Comparator.nullsFirst(Comparator.naturalOrder())).get().intValue());
        }
    }

    @Test
    public void testMinMax_comparatorFailureIsRethrownAndStreamClosed() {
        for (final SplitStrategy split : SPLITS) {
            for (final boolean min : new boolean[] { true, false }) {
                final AtomicInteger closed = new AtomicInteger();
                final Comparator<Integer> failing = (x, y) -> {
                    if (x == 13 || y == 13) {
                        throw new UnsupportedOperationException("boom");
                    }

                    return Integer.compare(x, y);
                };

                final Stream<Integer> stream = Stream.of(data(40)).onClose(closed::incrementAndGet).parallel(new ParallelSettings(4, split, null));
                final UnsupportedOperationException e = assertThrows(UnsupportedOperationException.class,
                        () -> (min ? stream.min(failing) : stream.max(failing)).isPresent());

                assertEquals("boom", e.getMessage());
                assertEquals(1, closed.get(), split + ", " + min);
            }
        }
    }

    @Test
    public void testMinMax_arraySplit_startsNoWorkerForAnEmptyTrailingSlice() {
        // 5 elements on 4 threads: the slices hold 2, 2 and 1 elements, the fourth one would be empty.
        for (final boolean min : new boolean[] { true, false }) {
            final CountingExecutor executor = new CountingExecutor();
            final Stream<Integer> stream = Stream.of(4, 2, 0, 3, 1).parallel(new ParallelSettings(4, SplitStrategy.ARRAY, executor));
            final Optional<Integer> result = min ? stream.min(Comparator.naturalOrder()) : stream.max(Comparator.naturalOrder());

            assertEquals(min ? 0 : 4, result.get().intValue());
            assertEquals(3, executor.tasks.get());
        }
    }

    @Test
    public void testMinMax_sortedShortcutIsUnchanged() {
        final Comparator<Integer> cmp = Comparator.naturalOrder();

        for (final SplitStrategy split : SPLITS) {
            final CountingExecutor executor = new CountingExecutor();
            final AsyncExecutor asyncExecutor = new AsyncExecutor(executor);

            // sorted(..) is lazy and would give an iterator-backed stream: build the sorted array stream directly.
            assertEquals(0, new ParallelArrayStream<>(data(100), 0, 100, true, cmp, 4, split, asyncExecutor, false, null).min(cmp).get().intValue());
            assertEquals(99, new ParallelArrayStream<>(data(100), 0, 100, true, cmp, 4, split, asyncExecutor, false, null).max(cmp).get().intValue());
            assertEquals(0, executor.tasks.get(), "a stream sorted by the same comparator needs no worker");
            assertFalse(Stream.of(data(0)).parallel(new ParallelSettings(4, split, executor)).min(cmp).isPresent());
            assertFalse(Stream.of(data(0)).parallel(new ParallelSettings(4, split, executor)).max(cmp).isPresent());
            assertEquals(0, executor.tasks.get());
        }
    }

    @Test
    public void testStreamsUnderTestAreParallelArrayStreams() {
        // The tests above build their streams through the public API: make sure that still gives the class under test.
        for (final SplitStrategy split : SPLITS) {
            for (final int len : new int[] { 0, 1, 5 }) {
                final Stream<Integer> full = Stream.of(data(len)).onClose(() -> {
                }).parallel(new ParallelSettings(4, split, null));
                final Stream<Integer> range = Stream.of(data(len + 4), 2, 2 + len).parallel(new ParallelSettings(4, split, null));

                assertTrue(full instanceof ParallelArrayStream, split + ", " + len);
                assertTrue(range instanceof ParallelArrayStream, split + ", " + len);
                full.close();
                range.close();
            }
        }
    }
}
