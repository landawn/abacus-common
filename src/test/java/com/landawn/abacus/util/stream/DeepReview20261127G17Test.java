package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.RejectedExecutionHandler;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.Multiset;

/**
 * Deep review 2026-11-27, group G17: {@link StreamBase}.
 */
@SuppressWarnings({ "rawtypes", "unchecked" })
public class DeepReview20261127G17Test extends TestBase {

    private static AtomicInteger activeThreadNum() throws Exception {
        final Field field = StreamBase.class.getDeclaredField("ACTIVE_THREAD_NUM");
        field.setAccessible(true);
        return (AtomicInteger) field.get(null);
    }

    private static void awaitAtMost(final AtomicInteger counter, final int max) throws InterruptedException {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);

        while (counter.get() > max && System.nanoTime() < deadline) {
            Thread.sleep(2);
        }
    }

    // G17-1: work handed to the shared pool through StreamBase.executor() (the default executor of Stream.addSubscriber)
    // is counted in ACTIVE_THREAD_NUM while it is running, and released afterwards.
    @Test
    public void testExecutorTasksAreCountedAsActiveThreads() throws Exception {
        final AtomicInteger active = activeThreadNum();
        final int baseline = active.get();
        final int taskNum = 5;
        final CountDownLatch started = new CountDownLatch(taskNum);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicBoolean pooled = new AtomicBoolean(true);
        final Executor executor = StreamBase.executor();

        for (int i = 0; i < taskNum; i++) {
            executor.execute(() -> {
                if (!Thread.currentThread().getName().startsWith("abacus-stream-")) {
                    pooled.set(false);
                }

                started.countDown();

                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        }

        try {
            assertTrue(started.await(30, TimeUnit.SECONDS), "the tasks never started");
            // Absolute bound: tasks of other tests can only lower the counter meanwhile, never raise it past ours.
            assertTrue(active.get() >= taskNum, "running executor() tasks must be counted: " + active.get());
            assertTrue(pooled.get(), "executor() must run its tasks on the shared stream pool");
        } finally {
            release.countDown();
        }

        awaitAtMost(active, baseline);
        assertTrue(active.get() <= baseline, "finished executor() tasks must release their slot: " + active.get() + " > " + baseline);
    }

    // G17-1: a subscriber run on the default executor still sees every element.
    @Test
    public void testAddSubscriberWithDefaultExecutorStillWorks() throws Exception {
        final AtomicInteger active = activeThreadNum();
        final int baseline = active.get();
        final Holder<List<Integer>> subscriberResult = new Holder<>();

        final List<Integer> main = Stream.of(1, 2, 3, 4, 5).addSubscriber(s -> subscriberResult.setValue(s.toList())).toList();

        assertEquals(List.of(1, 2, 3, 4, 5), main);
        assertEquals(List.of(1, 2, 3, 4, 5), subscriberResult.value());

        awaitAtMost(active, baseline);
        assertTrue(active.get() <= baseline, "the subscriber task must release its slot: " + active.get() + " > " + baseline);
    }

    // G17-2: a rejection by the shared pool after it has been shut down (JVM shutdown hook) says so.
    @Test
    public void testSharedPoolRejectionAfterShutdownExplainsShutdown() throws Exception {
        final Field field = StreamBase.class.getDeclaredField("DEFAULT_THREAD_POOL_EXECUTOR");
        field.setAccessible(true);
        final RejectedExecutionHandler handler = ((ThreadPoolExecutor) field.get(null)).getRejectedExecutionHandler();

        final ThreadPoolExecutor shutDownPool = new ThreadPoolExecutor(1, 1, 1, TimeUnit.SECONDS, new LinkedBlockingQueue<>());
        shutDownPool.shutdown();

        final RejectedExecutionException afterShutdown = assertThrows(RejectedExecutionException.class, () -> handler.rejectedExecution(() -> {
        }, shutDownPool));
        assertTrue(afterShutdown.getMessage().contains("shut down"), afterShutdown.getMessage());

        final ThreadPoolExecutor runningPool = new ThreadPoolExecutor(1, 1, 1, TimeUnit.SECONDS, new LinkedBlockingQueue<>());

        try {
            final RejectedExecutionException unexpected = assertThrows(RejectedExecutionException.class, () -> handler.rejectedExecution(() -> {
            }, runningPool));
            assertFalse(unexpected.getMessage().contains("shut down"), unexpected.getMessage());
        } finally {
            runningPool.shutdown();
        }
    }

    // G17-3 (dead branch removed): the default combiner still merges Multisets by count.
    @Test
    public void testCollectingCombinerMergesMultisetCounts() {
        final Multiset<String> a = Multiset.of("a", "a", "b");
        final Multiset<String> b = Multiset.of("a", "c", "c");

        StreamBase.collectingCombiner.accept(a, b);

        assertEquals(3, a.getCount("a"));
        assertEquals(1, a.getCount("b"));
        assertEquals(2, a.getCount("c"));
        assertEquals(6, a.size());

        final List<String> list = new ArrayList<>(List.of("x"));
        StreamBase.collectingCombiner.accept(list, List.of("y", "z"));
        assertEquals(List.of("x", "y", "z"), list);

        assertThrows(IllegalArgumentException.class, () -> StreamBase.collectingCombiner.accept(new Object(), new Object()));
    }

    // G17-4: checkFromIndexSize reports a negative size as IllegalArgumentException (now declared) and closes the stream.
    @Test
    public void testCheckFromIndexSizeNegativeSizeClosesStream() {
        final AtomicInteger closed = new AtomicInteger();
        final StreamBase s = (StreamBase) Stream.of(1, 2, 3).onClose(closed::incrementAndGet);

        assertThrows(IllegalArgumentException.class, () -> s.checkFromIndexSize(0, -1, 3));
        assertEquals(1, closed.get());
        assertTrue(s.isClosed());

        final AtomicInteger closed2 = new AtomicInteger();
        final StreamBase s2 = (StreamBase) Stream.of(1, 2, 3).onClose(closed2::incrementAndGet);

        assertThrows(IndexOutOfBoundsException.class, () -> s2.checkFromIndexSize(2, 2, 3));
        assertEquals(1, closed2.get());

        final StreamBase s3 = (StreamBase) Stream.of(1, 2, 3);
        s3.checkFromIndexSize(1, 2, 3);
        assertFalse(s3.isClosed());
        s3.close();
    }
}
