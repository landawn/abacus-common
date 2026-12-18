package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.ObjIterator;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.u.OptionalByte;
import com.landawn.abacus.util.u.OptionalChar;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalFloat;
import com.landawn.abacus.util.u.OptionalInt;
import com.landawn.abacus.util.u.OptionalLong;
import com.landawn.abacus.util.u.OptionalShort;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

public class ParallelStreamWave6EFixTest extends TestBase {

    private static void awaitLatch(final CountDownLatch latch) {
        try {
            assertTrue(latch.await(5, TimeUnit.SECONDS), "Timed out waiting on latch");
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    private static void awaitBlocked(final Thread thread) {
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (thread.getState() != Thread.State.BLOCKED && System.nanoTime() < deadline) {
            Thread.yield();
        }
        assertEquals(Thread.State.BLOCKED, thread.getState(), "Expected sibling worker to be BLOCKED on synchronized(elements)");
    }

    /**
     * Coordinates a deterministic monitor-release race on {@code synchronized (elements)}:
     * worker 0 enters the source read, releases worker 1 so worker 1 blocks on the {@code elements}
     * monitor, and then throws {@code failure}. Sibling worker 1 must see the stop flag before
     * calling {@code elements.hasNext()} or {@code elements.next*()} again.
     */
    private static final class SourceReadFailureRace implements Executor, AutoCloseable {
        final RuntimeException failure = new IllegalStateException("source read failure");
        final AtomicInteger hasNextCalls = new AtomicInteger();
        final AtomicInteger nextCalls = new AtomicInteger();
        private final boolean throwInNext;
        private final ExecutorService pool = Executors.newFixedThreadPool(2);
        private final AtomicInteger submissions = new AtomicInteger();
        private final CountDownLatch worker0HoldingMonitor = new CountDownLatch(1);
        private final CountDownLatch worker1Running = new CountDownLatch(1);
        private final AtomicReference<Thread> worker1Thread = new AtomicReference<>();

        SourceReadFailureRace(final boolean throwInNext) {
            this.throwInNext = throwInNext;
        }

        @Override
        public void execute(final Runnable command) {
            final int id = submissions.getAndIncrement();
            pool.execute(() -> {
                if (id == 1) {
                    worker1Thread.set(Thread.currentThread());
                    awaitLatch(worker0HoldingMonitor);
                    worker1Running.countDown();
                }
                command.run();
            });
        }

        boolean onHasNext() {
            if (hasNextCalls.incrementAndGet() == 1) {
                if (!throwInNext) {
                    triggerRaceAndThrow();
                }
                return true;
            }
            return false;
        }

        void onNext() {
            nextCalls.incrementAndGet();
            if (throwInNext) {
                triggerRaceAndThrow();
            }
        }

        private void triggerRaceAndThrow() {
            worker0HoldingMonitor.countDown();
            awaitLatch(worker1Running);
            awaitBlocked(worker1Thread.get());
            throw failure;
        }

        void verify(final Runnable terminal) throws InterruptedException {
            assertSame(failure, assertThrows(IllegalStateException.class, terminal::run));
            pool.shutdown();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "Workers did not terminate");
            assertEquals(1, hasNextCalls.get(), "Sibling worker polled hasNext() after source read threw");
            assertEquals(throwInNext ? 1 : 0, nextCalls.get(), "Sibling worker polled next() after source read threw");
        }

        @Override
        public void close() {
            worker0HoldingMonitor.countDown();
            worker1Running.countDown();
            pool.shutdownNow();
        }
    }

    // ==================== #67: Source read exception inside synchronized(elements) across ALL 8 ParallelIterator*Stream classes ====================

    @Test
    @Timeout(30)
    public void testSourceReadExceptionStopsSiblingWorkerAcrossAllEightParallelIteratorStreamClasses() throws Exception {
        for (final boolean throwInNext : new boolean[] { false, true }) {
            // 1. ParallelIteratorStream: flatMap + flatMapToInt (flatMapWorkers) + flatmap + flatMapArray
            try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                final Iterator<Integer> src = new ObjIterator<>() {
                    @Override
                    public boolean hasNext() {
                        return race.onHasNext();
                    }

                    @Override
                    public Integer next() {
                        race.onNext();
                        return 1;
                    }
                };
                race.verify(() -> Stream.of(src).parallel(2, race).flatMap(v -> Stream.of(v)).toList());
            }

            try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                final Iterator<Integer> src = new ObjIterator<>() {
                    @Override
                    public boolean hasNext() {
                        return race.onHasNext();
                    }

                    @Override
                    public Integer next() {
                        race.onNext();
                        return 1;
                    }
                };
                race.verify(() -> Stream.of(src).parallel(2, race).flatMapToInt(v -> IntStream.of(v)).toArray());
            }

            try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                final Iterator<Integer> src = new ObjIterator<>() {
                    @Override
                    public boolean hasNext() {
                        return race.onHasNext();
                    }

                    @Override
                    public Integer next() {
                        race.onNext();
                        return 1;
                    }
                };
                race.verify(() -> Stream.of(src).parallel(2, race).flatmap(v -> List.of(v)).toList());
            }

            try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                final Iterator<Integer> src = new ObjIterator<>() {
                    @Override
                    public boolean hasNext() {
                        return race.onHasNext();
                    }

                    @Override
                    public Integer next() {
                        race.onNext();
                        return 1;
                    }
                };
                race.verify(() -> Stream.of(src).parallel(2, race).flatMapArray(x -> new Integer[] { x }).toList());
            }

            // 2. ParallelIteratorByteStream: flatMap (flatMapWorkers) + flatMapToObj
            try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                final ByteIterator src = new ByteIterator() {
                    @Override
                    public boolean hasNext() {
                        return race.onHasNext();
                    }

                    @Override
                    public byte nextByte() {
                        race.onNext();
                        return 1;
                    }
                };
                race.verify(() -> ByteStream.of(src).parallel(2, race).flatMap(v -> ByteStream.of(v)).toArray());
            }

            try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                final ByteIterator src = new ByteIterator() {
                    @Override
                    public boolean hasNext() {
                        return race.onHasNext();
                    }

                    @Override
                    public byte nextByte() {
                        race.onNext();
                        return 1;
                    }
                };
                race.verify(() -> ByteStream.of(src).parallel(2, race).flatMapToObj(v -> Stream.of(v)).toList());
            }

            // 3. ParallelIteratorCharStream: flatMap (flatMapWorkers) + flatMapToObj
            try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                final CharIterator src = new CharIterator() {
                    @Override
                    public boolean hasNext() {
                        return race.onHasNext();
                    }

                    @Override
                    public char nextChar() {
                        race.onNext();
                        return 'a';
                    }
                };
                race.verify(() -> CharStream.of(src).parallel(2, race).flatMap(v -> CharStream.of(v)).toArray());
            }

            try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                final CharIterator src = new CharIterator() {
                    @Override
                    public boolean hasNext() {
                        return race.onHasNext();
                    }

                    @Override
                    public char nextChar() {
                        race.onNext();
                        return 'a';
                    }
                };
                race.verify(() -> CharStream.of(src).parallel(2, race).flatMapToObj(v -> Stream.of(v)).toList());
            }

            // 4. ParallelIteratorShortStream: flatMap (flatMapWorkers) + flatMapToObj
            try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                final ShortIterator src = new ShortIterator() {
                    @Override
                    public boolean hasNext() {
                        return race.onHasNext();
                    }

                    @Override
                    public short nextShort() {
                        race.onNext();
                        return 1;
                    }
                };
                race.verify(() -> ShortStream.of(src).parallel(2, race).flatMap(v -> ShortStream.of(v)).toArray());
            }

            try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                final ShortIterator src = new ShortIterator() {
                    @Override
                    public boolean hasNext() {
                        return race.onHasNext();
                    }

                    @Override
                    public short nextShort() {
                        race.onNext();
                        return 1;
                    }
                };
                race.verify(() -> ShortStream.of(src).parallel(2, race).flatMapToObj(v -> Stream.of(v)).toList());
            }

            // 5. ParallelIteratorIntStream: flatMap (flatMapWorkers) + flatMapToObj
            try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                final IntIterator src = new IntIterator() {
                    @Override
                    public boolean hasNext() {
                        return race.onHasNext();
                    }

                    @Override
                    public int nextInt() {
                        race.onNext();
                        return 1;
                    }
                };
                race.verify(() -> IntStream.of(src).parallel(2, race).flatMap(v -> IntStream.of(v)).toArray());
            }

            try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                final IntIterator src = new IntIterator() {
                    @Override
                    public boolean hasNext() {
                        return race.onHasNext();
                    }

                    @Override
                    public int nextInt() {
                        race.onNext();
                        return 1;
                    }
                };
                race.verify(() -> IntStream.of(src).parallel(2, race).flatMapToObj(v -> Stream.of(v)).toList());
            }

            // 6. ParallelIteratorLongStream: flatMap (flatMapWorkers) + flatMapToObj
            try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                final LongIterator src = new LongIterator() {
                    @Override
                    public boolean hasNext() {
                        return race.onHasNext();
                    }

                    @Override
                    public long nextLong() {
                        race.onNext();
                        return 1L;
                    }
                };
                race.verify(() -> LongStream.of(src).parallel(2, race).flatMap(v -> LongStream.of(v)).toArray());
            }

            try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                final LongIterator src = new LongIterator() {
                    @Override
                    public boolean hasNext() {
                        return race.onHasNext();
                    }

                    @Override
                    public long nextLong() {
                        race.onNext();
                        return 1L;
                    }
                };
                race.verify(() -> LongStream.of(src).parallel(2, race).flatMapToObj(v -> Stream.of(v)).toList());
            }

            // 7. ParallelIteratorFloatStream: flatMap (flatMapWorkers) + flatMapToObj
            try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                final FloatIterator src = new FloatIterator() {
                    @Override
                    public boolean hasNext() {
                        return race.onHasNext();
                    }

                    @Override
                    public float nextFloat() {
                        race.onNext();
                        return 1.0f;
                    }
                };
                race.verify(() -> FloatStream.of(src).parallel(2, race).flatMap(v -> FloatStream.of(v)).toArray());
            }

            try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                final FloatIterator src = new FloatIterator() {
                    @Override
                    public boolean hasNext() {
                        return race.onHasNext();
                    }

                    @Override
                    public float nextFloat() {
                        race.onNext();
                        return 1.0f;
                    }
                };
                race.verify(() -> FloatStream.of(src).parallel(2, race).flatMapToObj(v -> Stream.of(v)).toList());
            }

            // 8. ParallelIteratorDoubleStream: flatMap (flatMapWorkers) + flatMapToObj
            try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                final DoubleIterator src = new DoubleIterator() {
                    @Override
                    public boolean hasNext() {
                        return race.onHasNext();
                    }

                    @Override
                    public double nextDouble() {
                        race.onNext();
                        return 1.0d;
                    }
                };
                race.verify(() -> DoubleStream.of(src).parallel(2, race).flatMap(v -> DoubleStream.of(v)).toArray());
            }

            try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                final DoubleIterator src = new DoubleIterator() {
                    @Override
                    public boolean hasNext() {
                        return race.onHasNext();
                    }

                    @Override
                    public double nextDouble() {
                        race.onNext();
                        return 1.0d;
                    }
                };
                race.verify(() -> DoubleStream.of(src).parallel(2, race).flatMapToObj(v -> Stream.of(v)).toList());
            }
        }
    }

    // ==================== #68: FlatMapStage passes onGoing as sourceOnGoing to PrimitiveRing ====================

    @Test
    @Timeout(20)
    public void testFlatMapStageStopsWorkerOnMidSubmissionFailureWithoutStreamClose() throws Exception {
        final List<Function<IntStream, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>>> stages = List.of(s -> s.flatMapToChar(v -> null), s -> s.flatMapToByte(v -> null),
                s -> s.flatMapToShort(v -> null), s -> s.flatMap(v -> IntStream.empty()), s -> s.flatMapToLong(v -> null), s -> s.flatMapToFloat(v -> null),
                s -> s.flatMapToDouble(v -> null));

        for (final var stage : stages) {
            final ExecutorService pool = Executors.newSingleThreadExecutor();
            final CountDownLatch workerStarted = new CountDownLatch(1);
            final AtomicInteger submissions = new AtomicInteger();

            final Executor rejectSecond = command -> {
                if (submissions.getAndIncrement() == 0) {
                    pool.execute(command);
                    awaitLatch(workerStarted);
                } else {
                    throw new RejectedExecutionException("reject worker 1");
                }
            };

            final IntIterator infinite = new IntIterator() {
                @Override
                public boolean hasNext() {
                    workerStarted.countDown();
                    return true;
                }

                @Override
                public int nextInt() {
                    return 1;
                }
            };

            try {
                final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> mapped = stage.apply(IntStream.of(infinite).parallel(2, rejectSecond));
                // Abandon iterator() on failure without calling mapped.close().
                final Iterator<?> iter = mapped.iterator();
                assertThrows(RejectedExecutionException.class, iter::hasNext);

                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS),
                        "Worker loop kept spinning after mid-submission failure because sourceOnGoing was not wired");
            } finally {
                pool.shutdownNow();
            }
        }
    }

    @Test
    @Timeout(20)
    public void testFlatMapStageStopsWorkerOnConsumerInterruptWithoutStreamClose() throws Exception {
        final ExecutorService pool = Executors.newSingleThreadExecutor();
        final CountDownLatch workerInMapper = new CountDownLatch(1);

        final IntIterator infinite = new IntIterator() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public int nextInt() {
                return 1;
            }
        };

        try {
            final IntStream mapped = IntStream.of(infinite).parallel(2, pool::execute).flatMap(v -> {
                workerInMapper.countDown();
                return null;
            });

            // Consume via iterator() on a separate thread without calling mapped.close().
            final IntIterator iter = mapped.iterator();
            final CountDownLatch consumerStarted = new CountDownLatch(1);
            final AtomicReference<Throwable> consumerError = new AtomicReference<>();
            final AtomicBoolean consumerInterruptedFlag = new AtomicBoolean();
            final Thread consumer = Thread.ofPlatform().daemon(true).start(() -> {
                consumerStarted.countDown();
                try {
                    iter.hasNext();
                } catch (final Throwable t) {
                    consumerError.set(t);
                    consumerInterruptedFlag.set(Thread.interrupted());
                }
            });

            awaitLatch(consumerStarted);
            awaitLatch(workerInMapper);
            // Give consumer time to park in notEmpty.await() (interrupt also takes effect immediately if not parked yet).
            consumer.interrupt();
            consumer.join(5_000);
            assertFalse(consumer.isAlive(), "Consumer thread should exit after interrupt");
            assertNotNull(consumerError.get(), "Interrupted consumer should observe failure");
            assertTrue(consumerInterruptedFlag.get(), "Interrupt status should be preserved on consumer thread");

            pool.shutdown();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "Worker loop kept spinning after consumer interrupt without stream.close()");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @Timeout(20)
    public void testFlatMapStageCloseWithCancelUncompletedThreadsStopsOnGoingBeforeCancellingFutures() throws Exception {
        for (int round = 0; round < 3; round++) {
            final ExecutorService pool = Executors.newSingleThreadExecutor();
            final CountDownLatch inMapper = new CountDownLatch(1);
            final CountDownLatch neverReleased = new CountDownLatch(1);
            final AtomicBoolean interrupted = new AtomicBoolean();
            final AtomicInteger mapperCalls = new AtomicInteger();

            final IntIterator infinite = new IntIterator() {
                @Override
                public boolean hasNext() {
                    return true;
                }

                @Override
                public int nextInt() {
                    return 1;
                }
            };

            try {
                final IntStream source = new ParallelIteratorIntStream(infinite, false, 2, SplitStrategy.ITERATOR, new AsyncExecutor(pool), true, null);
                final IntStream mapped = source.flatMap(v -> {
                    mapperCalls.incrementAndGet();
                    inMapper.countDown();
                    try {
                        neverReleased.await(10, TimeUnit.SECONDS);
                    } catch (final InterruptedException e) {
                        interrupted.set(true);
                        Thread.currentThread().interrupt();
                    }
                    // Returning null forces advanceChild() to re-check stage.onGoing immediately upon wake-up.
                    return null;
                });

                final FutureTask<Boolean> reader = new FutureTask<>(mapped.iteratorEx()::hasNext);
                Thread.ofPlatform().daemon(true).start(reader);
                awaitLatch(inMapper);

                mapped.close();

                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "Cancelled flatMap worker should terminate");
                assertFalse(reader.get(5, TimeUnit.SECONDS));
                assertTrue(interrupted.get(), "close() with cancelUncompletedThreads=true should interrupt blocked worker");
                assertEquals(1, mapperCalls.get(), "Woken worker must see stage.onGoing == false before claiming another element");
            } finally {
                neverReleased.countDown();
                pool.shutdownNow();
            }
        }
    }

    // ==================== #69 & #408: PrimitiveRing.start() reentrancy guard after reentrant close + cancelUncompletedThreads futures detachment ====================

    @Test
    @Timeout(20)
    public void testPrimitiveRingReentrantCloseDuringStartEnforcesReentrancyGuardPreservesValuesAndDetachesFutures() throws Exception {
        for (final boolean cancelUncompletedThreads : new boolean[] { false, true }) {
            final ExecutorService workerPool = Executors.newSingleThreadExecutor();
            final CountDownLatch twoPublished = new CountDownLatch(1);
            final CountDownLatch worker0Release = new CountDownLatch(1);
            final AtomicReference<LongStream> streamRef = new AtomicReference<>();
            final AtomicReference<LongIteratorEx> cursorRef = new AtomicReference<>();
            final AtomicInteger submissions = new AtomicInteger();
            final AtomicBoolean recursiveHasNextRejected = new AtomicBoolean();
            final AtomicBoolean recursiveNextRejected = new AtomicBoolean();

            final LongIterator worker0 = new LongIterator() {
                private int idx = 0;
                private final long[] data = { 10L, 20L, 30L };

                @Override
                public boolean hasNext() {
                    if (idx == 2) {
                        // PrimitiveRing publishes data[0] and data[1] into values[] before probing hasNext() for idx == 2.
                        twoPublished.countDown();
                        try {
                            worker0Release.await(5, TimeUnit.SECONDS);
                        } catch (final InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                        return false;
                    }
                    return idx < data.length;
                }

                @Override
                public long nextLong() {
                    return data[idx++];
                }
            };

            final LongIterator worker1 = LongIterator.of(100L);

            final Executor customExecutor = task -> {
                final int id = submissions.getAndIncrement();
                if (id == 0) {
                    workerPool.execute(task);
                } else {
                    awaitLatch(twoPublished);
                    // Reentrant close during start() sets closed = true while preserving [10L, 20L] in values[].
                    streamRef.get().close();
                    // #69: Recursive traversal after reentrant close during start() must still throw IllegalStateException.
                    final IllegalStateException hasNextEx = assertThrows(IllegalStateException.class, cursorRef.get()::hasNext);
                    assertTrue(hasNextEx.getMessage().contains("Recursive traversal"));
                    recursiveHasNextRejected.set(true);

                    final IllegalStateException nextEx = assertThrows(IllegalStateException.class, cursorRef.get()::nextLong);
                    assertTrue(nextEx.getMessage().contains("Recursive traversal"));
                    recursiveNextRejected.set(true);
                }
            };

            try {
                final LongStream stream = ParallelPrimitiveBuffer.concatLong(List.of(worker0, worker1), cancelUncompletedThreads,
                        new AsyncExecutor(customExecutor));
                streamRef.set(stream);
                final LongIteratorEx cursor = stream.iteratorEx();
                cursorRef.set(cursor);

                // Both already-published values [10L, 20L] must be preserved without overwriting the first.
                final List<Long> drained = new ArrayList<>();
                while (cursor.hasNext()) {
                    drained.add(cursor.nextLong());
                }

                assertTrue(recursiveHasNextRejected.get());
                assertTrue(recursiveNextRejected.get());
                assertEquals(List.of(10L, 20L), drained);
                assertFalse(cursor.hasNext());

                // #408: Verify futures list was detached (empty) so closed ring cannot retain a late-appended future.
                final Object ring = extractPrimitiveRing(cursor);
                assertNotNull(ring, "Expected PrimitiveRing backing ringLongIterator");
                final Field futuresField = ring.getClass().getDeclaredField("futures");
                futuresField.setAccessible(true);
                final List<?> retainedFutures = (List<?>) futuresField.get(ring);
                assertNotNull(retainedFutures);
                assertTrue(retainedFutures.isEmpty(), "Closed PrimitiveRing must detach futures list on reentrant close during start()");
            } finally {
                worker0Release.countDown();
                workerPool.shutdownNow();
                assertTrue(workerPool.awaitTermination(5, TimeUnit.SECONDS));
            }
        }

        // Also verify uncaught recursive hasNext() after reentrant close propagates IllegalStateException out of outer hasNext().
        final AtomicReference<LongStream> streamRef = new AtomicReference<>();
        final AtomicReference<LongIteratorEx> cursorRef = new AtomicReference<>();
        final Executor uncaughtRecursiveAfterClose = task -> {
            streamRef.get().close();
            cursorRef.get().hasNext();
        };
        final LongStream stream = ParallelPrimitiveBuffer.concatLong(List.of(LongIterator.of(1L), LongIterator.of(2L)), true,
                new AsyncExecutor(uncaughtRecursiveAfterClose));
        streamRef.set(stream);
        final LongIteratorEx cursor = stream.iteratorEx();
        cursorRef.set(cursor);
        final IllegalStateException ex = assertThrows(IllegalStateException.class, cursor::hasNext);
        assertTrue(ex.getMessage().contains("Recursive traversal"));
        assertFalse(cursor.hasNext());
    }

    private static Object extractPrimitiveRing(final LongIteratorEx ringWrapper) throws IllegalAccessException {
        for (final Field field : ringWrapper.getClass().getDeclaredFields()) {
            field.setAccessible(true);
            final Object value = field.get(ringWrapper);
            if (value != null && "PrimitiveRing".equals(value.getClass().getSimpleName())) {
                return value;
            }
        }
        return null;
    }

    // ==================== #144 & #403: ParallelArrayStream.flatmap stop & cur-clearing behavior ====================

    @Test
    @Timeout(20)
    public void testParallelArrayStreamFlatmapStopsProbingCurAfterStopAndSkipsIteratorOnNonEmptyCollection() {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            // Case 1 (#403 & #144): mapper closes stream reentrantly and returns a non-empty collection -> neither isEmpty() nor iterator() called.
            final AtomicInteger isEmptyCalls = new AtomicInteger();
            final AtomicInteger iteratorCalls = new AtomicInteger();
            final AtomicReference<Stream<String>> mappedRef = new AtomicReference<>();

            final Collection<String> nonEmptyTracking = new AbstractList<>() {
                @Override
                public String get(final int index) {
                    return "v" + index;
                }

                @Override
                public int size() {
                    return 2;
                }

                @Override
                public boolean isEmpty() {
                    isEmptyCalls.incrementAndGet();
                    return false;
                }

                @Override
                public Iterator<String> iterator() {
                    iteratorCalls.incrementAndGet();
                    return List.of("a", "b").iterator();
                }
            };

            final Stream<String> s1 = Stream.of(1, 2, 3, 4).parallel(new ParallelSettings(2, strategy, Runnable::run)).flatmap(x -> {
                mappedRef.get().close();
                return nonEmptyTracking;
            });
            mappedRef.set(s1);
            assertEquals(List.of(), s1.toList());
            assertEquals(0, isEmptyCalls.get(), "c.isEmpty() should not be called when stopped is already true (" + strategy + ")");
            assertEquals(0, iteratorCalls.get(), "c.iterator() must not be called when stopped is true (" + strategy + ")");

            // Case 2 (#144): c.iterator() closes the stream on inline executor -> cur.hasNext() and cur.next() must never be called.
            final AtomicInteger curHasNextCalls = new AtomicInteger();
            final AtomicInteger curNextCalls = new AtomicInteger();
            final AtomicReference<Stream<String>> mappedRef2 = new AtomicReference<>();

            final Collection<String> closingOnIterator = new AbstractList<>() {
                @Override
                public String get(final int index) {
                    return "x";
                }

                @Override
                public int size() {
                    return 1;
                }

                @Override
                public Iterator<String> iterator() {
                    mappedRef2.get().close();
                    return new Iterator<>() {
                        @Override
                        public boolean hasNext() {
                            curHasNextCalls.incrementAndGet();
                            return true;
                        }

                        @Override
                        public String next() {
                            curNextCalls.incrementAndGet();
                            return "x";
                        }
                    };
                }
            };

            final Stream<String> s2 = Stream.of(1, 2, 3, 4).parallel(new ParallelSettings(2, strategy, Runnable::run)).flatmap(x -> closingOnIterator);
            mappedRef2.set(s2);
            assertEquals(List.of(), s2.toList());
            assertEquals(0, curHasNextCalls.get(), "cur.hasNext() must not be called after c.iterator() closed the stream (" + strategy + ")");
            assertEquals(0, curNextCalls.get(), "cur.next() must not be called after c.iterator() closed the stream (" + strategy + ")");

            // Case 3 (#144): cur.hasNext() closes the stream on inline executor -> cur.next() must never be called.
            final AtomicInteger curNextCalls3 = new AtomicInteger();
            final AtomicReference<Stream<String>> mappedRef3 = new AtomicReference<>();

            final Collection<String> closingOnHasNext = new AbstractList<>() {
                @Override
                public String get(final int index) {
                    return "y";
                }

                @Override
                public int size() {
                    return 1;
                }

                @Override
                public Iterator<String> iterator() {
                    return new Iterator<>() {
                        @Override
                        public boolean hasNext() {
                            mappedRef3.get().close();
                            return true;
                        }

                        @Override
                        public String next() {
                            curNextCalls3.incrementAndGet();
                            return "y";
                        }
                    };
                }
            };

            final Stream<String> s3 = Stream.of(1, 2, 3, 4).parallel(new ParallelSettings(2, strategy, Runnable::run)).flatmap(x -> closingOnHasNext);
            mappedRef3.set(s3);
            assertEquals(List.of(), s3.toList());
            assertEquals(0, curNextCalls3.get(), "cur.next() must not be called after cur.hasNext() closed the stream (" + strategy + ")");

            // Case 4 (#144): failure in cur.next() propagates and closes the stream cleanly.
            final RuntimeException nextFailure = new IllegalStateException("cur.next boom");
            final AtomicInteger closes4 = new AtomicInteger();
            final Collection<String> failingNext = new AbstractList<>() {
                @Override
                public String get(final int index) {
                    return "z";
                }

                @Override
                public int size() {
                    return 1;
                }

                @Override
                public Iterator<String> iterator() {
                    return new Iterator<>() {
                        @Override
                        public boolean hasNext() {
                            return true;
                        }

                        @Override
                        public String next() {
                            throw nextFailure;
                        }
                    };
                }
            };
            final Stream<String> s4 = Stream.of(1, 2, 3, 4)
                    .onClose(closes4::incrementAndGet)
                    .parallel(new ParallelSettings(2, strategy, Runnable::run))
                    .flatmap(x -> failingNext);
            assertSame(nextFailure, assertThrows(IllegalStateException.class, s4::toList));
            assertEquals(1, closes4.get());
        }
    }

    @Test
    @Timeout(20)
    public void testParallelArrayStreamFlatmapSkipsIteratorAfterSiblingFailure() throws Exception {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final ExecutorService pool = Executors.newFixedThreadPool(2);
            final CountDownLatch siblingInMapper = new CountDownLatch(1);
            final CountDownLatch failureRecorded = new CountDownLatch(1);
            final AtomicInteger iteratorCalls = new AtomicInteger();
            final RuntimeException boom = new IllegalStateException("sibling failed");

            final Collection<String> nonEmptyTracking = new AbstractList<>() {
                @Override
                public String get(final int index) {
                    return "v";
                }

                @Override
                public int size() {
                    return 1;
                }

                @Override
                public Iterator<String> iterator() {
                    iteratorCalls.incrementAndGet();
                    return List.of("v").iterator();
                }
            };

            final Executor wrapped = task -> pool.execute(() -> {
                try {
                    task.run();
                } finally {
                    // Unblock sibling after failing worker exits its mapper/catch and sets stopped = true.
                    failureRecorded.countDown();
                }
            });

            try {
                final Stream<String> stream = Stream.of(1, 2, 3, 4).parallel(new ParallelSettings(2, strategy, wrapped)).flatmap(x -> {
                    if (x == 1) {
                        awaitLatch(siblingInMapper);
                        throw boom;
                    }
                    siblingInMapper.countDown();
                    awaitLatch(failureRecorded);
                    return nonEmptyTracking;
                });
                assertSame(boom, assertThrows(IllegalStateException.class, stream::toList));
                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
                assertEquals(0, iteratorCalls.get(), "Sibling worker must not call c.iterator() after stop (" + strategy + ")");
            } finally {
                siblingInMapper.countDown();
                failureRecorded.countDown();
                pool.shutdownNow();
            }
        }
    }

    // ==================== #145: ParallelIteratorStream.FlatMapWorker (arraySource == true) stops before entering/reading late child ====================

    @Test
    @Timeout(20)
    public void testArrayBackedObjectFlatMapWorkerDoesNotReadOrOpenLateChildAfterSiblingFailure() throws Exception {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final ExecutorService pool = Executors.newFixedThreadPool(2);
            final CountDownLatch siblingInMapper = new CountDownLatch(1);
            final CountDownLatch failingClosing = new CountDownLatch(1);
            final CountDownLatch siblingDone = new CountDownLatch(1);
            final RuntimeException openFailure = new IllegalStateException("worker 0 open failed");
            final AtomicInteger lateIteratorRequests = new AtomicInteger();
            final AtomicInteger lateChildReads = new AtomicInteger();
            final AtomicInteger lateChildCloses = new AtomicInteger();

            final Executor tracking = command -> pool.execute(() -> {
                try {
                    command.run();
                } finally {
                    siblingDone.countDown();
                }
            });

            try {
                // ParallelArrayStream.flatMap uses FlatMapStage.mapArray (arraySource == true).
                final Stream<String> stream = Stream.of(1, 2, 3, 4).parallel(new ParallelSettings(2, strategy, tracking)).flatMap(x -> {
                    if (x == 1) {
                        return new IteratorStream<String>(ObjIteratorEx.empty()) {
                            @Override
                            ObjIteratorEx<String> iteratorEx() {
                                awaitLatch(siblingInMapper);
                                throw openFailure;
                            }

                            @Override
                            public void close() {
                                // stage.stopped is already set before mapped.close() runs in openChild().
                                failingClosing.countDown();
                                awaitLatch(siblingDone);
                            }
                        };
                    }
                    siblingInMapper.countDown();
                    awaitLatch(failingClosing);
                    return new IteratorStream<String>(ObjIteratorEx.of("late")) {
                        @Override
                        ObjIteratorEx<String> iteratorEx() {
                            lateIteratorRequests.incrementAndGet();
                            return ObjIteratorEx.of(new ObjIterator<>() {
                                private boolean used;

                                @Override
                                public boolean hasNext() {
                                    lateChildReads.incrementAndGet();
                                    return !used;
                                }

                                @Override
                                public String next() {
                                    used = true;
                                    return "late";
                                }
                            });
                        }

                        @Override
                        public void close() {
                            lateChildCloses.incrementAndGet();
                        }
                    };
                });

                assertSame(openFailure, assertThrows(IllegalStateException.class, stream::toList));
                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
                assertEquals(0, lateIteratorRequests.get(), "Late child iteratorEx() should not be requested after stage.stopped (" + strategy + ")");
                assertEquals(0, lateChildReads.get(), "Late child must not be read after sibling failure (" + strategy + ")");
                assertEquals(1, lateChildCloses.get(), "Late child must be closed immediately (" + strategy + ")");
            } finally {
                siblingInMapper.countDown();
                failingClosing.countDown();
                siblingDone.countDown();
                pool.shutdownNow();
            }
        }
    }

    // ==================== #146: ParallelPrimitiveBuffer.FlatMapWorker late child handling & sibling failure ====================

    @Test
    @Timeout(20)
    public void testPrimitiveFlatMapWorkerClosesLateChildAfterPipelineCloseWithoutRequestingIterator() throws Exception {
        for (int kind = 0; kind < 3; kind++) {
            final ExecutorService pool = Executors.newSingleThreadExecutor();
            final CountDownLatch inMapper = new CountDownLatch(1);
            final CountDownLatch releaseMapper = new CountDownLatch(1);
            final AtomicInteger iteratorRequests = new AtomicInteger();
            final AtomicInteger reads = new AtomicInteger();
            final AtomicInteger closes = new AtomicInteger();

            final IntStream input = kind == 2 ? IntStream.of(IntIteratorEx.of(1, 2, 3, 4)).parallel(2, pool::execute)
                    : IntStream.of(1, 2, 3, 4).parallel(new ParallelSettings(2, kind == 0 ? SplitStrategy.ARRAY : SplitStrategy.ITERATOR, pool::execute));

            try (IntStream mapped = input.flatMap(x -> {
                inMapper.countDown();
                awaitLatch(releaseMapper);
                return new IteratorIntStream(IntIteratorEx.EMPTY) {
                    @Override
                    IntIteratorEx iteratorEx() {
                        iteratorRequests.incrementAndGet();
                        return IntIteratorEx.of(new IntIterator() {
                            private boolean used;

                            @Override
                            public boolean hasNext() {
                                reads.incrementAndGet();
                                return !used;
                            }

                            @Override
                            public int nextInt() {
                                used = true;
                                return 99;
                            }
                        });
                    }

                    @Override
                    public void close() {
                        closes.incrementAndGet();
                    }
                };
            })) {
                final FutureTask<Boolean> reader = new FutureTask<>(mapped.iteratorEx()::hasNext);
                Thread.ofPlatform().daemon(true).start(reader);
                awaitLatch(inMapper);
                mapped.close();
                releaseMapper.countDown();
                assertFalse(reader.get(5, TimeUnit.SECONDS));
                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
                assertEquals(0, iteratorRequests.get(), "Late child iteratorEx() must not be called after pipeline close (kind=" + kind + ")");
                assertEquals(0, reads.get(), "Late child must not be read after pipeline close (kind=" + kind + ")");
                assertEquals(1, closes.get(), "Late child must still be closed (kind=" + kind + ")");
            } finally {
                releaseMapper.countDown();
                pool.shutdownNow();
            }
        }
    }

    @Test
    @Timeout(20)
    public void testArrayBackedPrimitiveFlatMapWorkerDoesNotReadOrLeakChildAfterSiblingFailure() throws Exception {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            // Subtest A: sibling fails while array worker is still inside mapNext().
            final ExecutorService pool = Executors.newFixedThreadPool(2);
            final CountDownLatch siblingInMapper = new CountDownLatch(1);
            final CountDownLatch failingClosing = new CountDownLatch(1);
            final CountDownLatch siblingDone = new CountDownLatch(1);
            final RuntimeException openFailure = new IllegalStateException("primitive open failed");
            final AtomicInteger lateIteratorRequests = new AtomicInteger();
            final AtomicInteger lateChildReads = new AtomicInteger();
            final AtomicInteger lateChildCloses = new AtomicInteger();

            final Executor tracking = command -> pool.execute(() -> {
                try {
                    command.run();
                } finally {
                    siblingDone.countDown();
                }
            });

            try {
                final IntStream stream = IntStream.of(1, 2, 3, 4).parallel(new ParallelSettings(2, strategy, tracking)).flatMap(x -> {
                    if (x == 1) {
                        return new IteratorIntStream(IntIteratorEx.EMPTY) {
                            @Override
                            IntIteratorEx iteratorEx() {
                                awaitLatch(siblingInMapper);
                                throw openFailure;
                            }

                            @Override
                            public void close() {
                                failingClosing.countDown();
                                awaitLatch(siblingDone);
                            }
                        };
                    }
                    siblingInMapper.countDown();
                    awaitLatch(failingClosing);
                    return new IteratorIntStream(IntIteratorEx.EMPTY) {
                        @Override
                        IntIteratorEx iteratorEx() {
                            lateIteratorRequests.incrementAndGet();
                            return IntIteratorEx.of(new IntIterator() {
                                private boolean used;

                                @Override
                                public boolean hasNext() {
                                    lateChildReads.incrementAndGet();
                                    return !used;
                                }

                                @Override
                                public int nextInt() {
                                    used = true;
                                    return 7;
                                }
                            });
                        }

                        @Override
                        public void close() {
                            lateChildCloses.incrementAndGet();
                        }
                    };
                });

                assertSame(openFailure, assertThrows(IllegalStateException.class, stream::toArray));
                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
                assertEquals(0, lateIteratorRequests.get(), "Late child iteratorEx() must not be requested after sibling failure (" + strategy + ")");
                assertEquals(0, lateChildReads.get(), "Late child must not be read after sibling failure (" + strategy + ")");
                assertEquals(1, lateChildCloses.get(), "Late child must be closed, not leaked (" + strategy + ")");
            } finally {
                siblingInMapper.countDown();
                failingClosing.countDown();
                siblingDone.countDown();
                pool.shutdownNow();
            }

            // Subtest B: sibling fails while array worker is already inside child.iteratorEx(), BEFORE advanceChild() reads it.
            final ExecutorService pool2 = Executors.newFixedThreadPool(2);
            final CountDownLatch siblingInOpen = new CountDownLatch(1);
            final CountDownLatch failingClosing2 = new CountDownLatch(1);
            final CountDownLatch siblingDone2 = new CountDownLatch(1);
            final RuntimeException openFailure2 = new IllegalStateException("primitive open failed 2");
            final AtomicInteger childReads2 = new AtomicInteger();
            final AtomicInteger childCloses2 = new AtomicInteger();

            final Executor tracking2 = command -> pool2.execute(() -> {
                try {
                    command.run();
                } finally {
                    siblingDone2.countDown();
                }
            });

            try {
                final IntStream stream2 = IntStream.of(1, 2, 3, 4).parallel(new ParallelSettings(2, strategy, tracking2)).flatMap(x -> {
                    if (x == 1) {
                        return new IteratorIntStream(IntIteratorEx.EMPTY) {
                            @Override
                            IntIteratorEx iteratorEx() {
                                awaitLatch(siblingInOpen);
                                throw openFailure2;
                            }

                            @Override
                            public void close() {
                                failingClosing2.countDown();
                                awaitLatch(siblingDone2);
                            }
                        };
                    }
                    return new IteratorIntStream(IntIteratorEx.EMPTY) {
                        @Override
                        IntIteratorEx iteratorEx() {
                            siblingInOpen.countDown();
                            awaitLatch(failingClosing2);
                            return IntIteratorEx.of(new IntIterator() {
                                private boolean used;

                                @Override
                                public boolean hasNext() {
                                    childReads2.incrementAndGet();
                                    return !used;
                                }

                                @Override
                                public int nextInt() {
                                    used = true;
                                    return 42;
                                }
                            });
                        }

                        @Override
                        public void close() {
                            childCloses2.incrementAndGet();
                        }
                    };
                });

                assertSame(openFailure2, assertThrows(IllegalStateException.class, stream2::toArray));
                pool2.shutdown();
                assertTrue(pool2.awaitTermination(5, TimeUnit.SECONDS));
                assertEquals(0, childReads2.get(), "Array worker must check stage.onGoing before reading newly adopted child (" + strategy + ")");
                assertEquals(1, childCloses2.get(), "Newly adopted child must be closed immediately when stage stopped (" + strategy + ")");
            } finally {
                siblingInOpen.countDown();
                failingClosing2.countDown();
                siblingDone2.countDown();
                pool2.shutdownNow();
            }
        }
    }

    // ==================== #195: ParallelArrayStream short-circuiting terminal submission loops ====================

    @Test
    @Timeout(15)
    public void testParallelArrayStreamShortCircuitTerminalsStopSubmittingAfterInlineDecision() {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            // anyMatch
            {
                final AtomicInteger submissions = new AtomicInteger();
                final AtomicInteger closes = new AtomicInteger();
                final Executor oneTask = oneInlineTaskExecutor(submissions);
                assertTrue(Stream.of(1, 2, 3, 4).onClose(closes::incrementAndGet).parallel(new ParallelSettings(4, strategy, oneTask)).anyMatch(x -> x == 1));
                assertEquals(1, submissions.get());
                assertEquals(1, closes.get());
            }

            // allMatch
            {
                final AtomicInteger submissions = new AtomicInteger();
                final AtomicInteger closes = new AtomicInteger();
                final Executor oneTask = oneInlineTaskExecutor(submissions);
                assertFalse(Stream.of(1, 2, 3, 4).onClose(closes::incrementAndGet).parallel(new ParallelSettings(4, strategy, oneTask)).allMatch(x -> x > 1));
                assertEquals(1, submissions.get());
                assertEquals(1, closes.get());
            }

            // noneMatch
            {
                final AtomicInteger submissions = new AtomicInteger();
                final AtomicInteger closes = new AtomicInteger();
                final Executor oneTask = oneInlineTaskExecutor(submissions);
                assertFalse(Stream.of(1, 2, 3, 4).onClose(closes::incrementAndGet).parallel(new ParallelSettings(4, strategy, oneTask)).noneMatch(x -> x == 1));
                assertEquals(1, submissions.get());
                assertEquals(1, closes.get());
            }

            // hasMatchCountBetween (exceeds atMost = 0 on first element)
            {
                final AtomicInteger submissions = new AtomicInteger();
                final AtomicInteger closes = new AtomicInteger();
                final Executor oneTask = oneInlineTaskExecutor(submissions);
                assertFalse(Stream.of(1, 2, 3, 4)
                        .onClose(closes::incrementAndGet)
                        .parallel(new ParallelSettings(4, strategy, oneTask))
                        .hasMatchCountBetween(0, 0, x -> x == 1));
                assertEquals(1, submissions.get());
                assertEquals(1, closes.get());
            }

            // findFirst (matches on index 0)
            {
                final AtomicInteger submissions = new AtomicInteger();
                final AtomicInteger closes = new AtomicInteger();
                final Executor oneTask = oneInlineTaskExecutor(submissions);
                assertEquals(Optional.of(1),
                        Stream.of(1, 2, 3, 4).onClose(closes::incrementAndGet).parallel(new ParallelSettings(4, strategy, oneTask)).findFirst(x -> x == 1));
                assertEquals(1, submissions.get());
                assertEquals(1, closes.get());
            }

            // findAny (matches on index 0)
            {
                final AtomicInteger submissions = new AtomicInteger();
                final AtomicInteger closes = new AtomicInteger();
                final Executor oneTask = oneInlineTaskExecutor(submissions);
                assertEquals(Optional.of(1),
                        Stream.of(1, 2, 3, 4).onClose(closes::incrementAndGet).parallel(new ParallelSettings(4, strategy, oneTask)).findAny(x -> x == 1));
                assertEquals(1, submissions.get());
                assertEquals(1, closes.get());
            }

            // findLast (matches on last index, which is examined by worker 0 in both ARRAY and ITERATOR)
            {
                final AtomicInteger submissions = new AtomicInteger();
                final AtomicInteger closes = new AtomicInteger();
                final Executor oneTask = oneInlineTaskExecutor(submissions);
                assertEquals(Optional.of(4),
                        Stream.of(1, 2, 3, 4).onClose(closes::incrementAndGet).parallel(new ParallelSettings(4, strategy, oneTask)).findLast(x -> x == 4));
                assertEquals(1, submissions.get());
                assertEquals(1, closes.get());
            }
        }
    }

    private static Executor oneInlineTaskExecutor(final AtomicInteger submissions) {
        return command -> {
            if (submissions.incrementAndGet() > 1) {
                throw new RejectedExecutionException("already decided");
            }
            command.run();
        };
    }

    // ==================== #196 & #407: ParallelIteratorStream Collection & Stream unpadded zipWith worker bounding + flatmap stopped guard ====================

    @Test
    @Timeout(15)
    public void testParallelIteratorStreamUnpaddedCollectionZipWithBoundsWorkers() {
        final AtomicInteger submissions = new AtomicInteger();
        final Executor inline = task -> {
            submissions.incrementAndGet();
            task.run();
        };

        // 2-way with null collection -> sequential (0 submissions), closes source, keeps maxThreadNum
        {
            submissions.set(0);
            final AtomicInteger closes = new AtomicInteger();
            final Stream<Integer> zipped = Stream.of(List.of(1, 2, 3).iterator())
                    .onClose(closes::incrementAndGet)
                    .parallel(16, inline)
                    .zipWith((Collection<Integer>) null, Integer::sum);
            assertEquals(16, zipped.maxThreadNum());
            assertEquals(List.of(), zipped.toList());
            assertEquals(0, submissions.get());
            assertEquals(1, closes.get());
        }

        // 2-way with empty collection -> 0 submissions
        {
            submissions.set(0);
            final AtomicInteger closes = new AtomicInteger();
            final Stream<Integer> zipped = Stream.of(List.of(1, 2, 3).iterator())
                    .onClose(closes::incrementAndGet)
                    .parallel(16, inline)
                    .zipWith(Collections.<Integer> emptyList(), Integer::sum);
            assertEquals(16, zipped.maxThreadNum());
            assertEquals(List.of(), zipped.toList());
            assertEquals(0, submissions.get());
            assertEquals(1, closes.get());
        }

        // 2-way with 1-element collection -> 0 submissions (threadNum == 1 sequential fallback)
        {
            submissions.set(0);
            final AtomicInteger closes = new AtomicInteger();
            final Stream<Integer> zipped = Stream.of(List.of(1, 2, 3).iterator())
                    .onClose(closes::incrementAndGet)
                    .parallel(16, inline)
                    .zipWith(List.of(10), Integer::sum);
            assertEquals(16, zipped.maxThreadNum());
            assertEquals(List.of(11), zipped.toList());
            assertEquals(0, submissions.get());
            assertEquals(1, closes.get());
        }

        // 2-way with 2-element collection -> <= 2 submissions
        {
            submissions.set(0);
            final Stream<Integer> zipped = Stream.of(List.of(1, 2, 3, 4).iterator()).parallel(16, inline).zipWith(List.of(10, 20), Integer::sum);
            assertEquals(16, zipped.maxThreadNum());
            assertEquals(List.of(11, 22), zipped.toList());
            assertTrue(submissions.get() <= 2, "Expected <= 2 worker submissions, got " + submissions.get());
        }

        // 3-way with (3-element, 2-element) collections -> <= 2 submissions
        {
            submissions.set(0);
            final Stream<Integer> zipped = Stream.of(List.of(1, 2, 3, 4).iterator())
                    .parallel(16, inline)
                    .zipWith(List.of(10, 20, 30), List.of(100, 200), (a, b, c) -> a + b + c);
            assertEquals(16, zipped.maxThreadNum());
            assertEquals(List.of(111, 222), zipped.toList());
            assertTrue(submissions.get() <= 2, "Expected <= 2 worker submissions, got " + submissions.get());
        }

        // 3-way with (3-element, empty / null / 1-element) collections -> 0 submissions
        for (final Collection<Integer> shortPartner : Arrays.<Collection<Integer>> asList(null, Collections.emptyList(), List.of(100))) {
            submissions.set(0);
            final AtomicInteger closes = new AtomicInteger();
            final Stream<Integer> zipped = Stream.of(List.of(1, 2, 3).iterator())
                    .onClose(closes::incrementAndGet)
                    .parallel(16, inline)
                    .zipWith(List.of(10, 20, 30), shortPartner, (a, b, c) -> a + b + c);
            assertEquals(16, zipped.maxThreadNum());
            final List<Integer> expected = shortPartner == null || shortPartner.isEmpty() ? List.of() : List.of(111);
            assertEquals(expected, zipped.toList());
            assertEquals(0, submissions.get());
            assertEquals(1, closes.get());
        }

        // Failing collection size() closes upstream stream
        {
            final AtomicInteger closes = new AtomicInteger();
            final RuntimeException sizeBoom = new IllegalStateException("size boom");
            final Collection<Integer> broken = new AbstractList<>() {
                @Override
                public Integer get(final int index) {
                    return 0;
                }

                @Override
                public int size() {
                    throw sizeBoom;
                }

                @Override
                public Iterator<Integer> iterator() {
                    return List.of(1).iterator();
                }
            };
            final Stream<Integer> src = Stream.of(List.of(1, 2).iterator()).onClose(closes::incrementAndGet).parallel(4, inline);
            assertSame(sizeBoom, assertThrows(IllegalStateException.class, () -> src.zipWith(broken, Integer::sum)));
            assertEquals(1, closes.get());
        }
    }

    @Test
    @Timeout(15)
    public void testParallelIteratorStreamThreeWayAndEmptyArrayZipWithBoundsAndFlatmapStoppedGuard() throws Exception {
        // #407 part 1: 3-way and empty-array Stream zipWith bounds on ParallelIteratorStream
        final AtomicInteger submissions = new AtomicInteger();
        final Executor inline = task -> {
            submissions.incrementAndGet();
            task.run();
        };

        {
            submissions.set(0);
            final AtomicInteger closes = new AtomicInteger();
            final Stream<Integer> zipped = Stream.of(List.of(1, 2, 3, 4).iterator())
                    .onClose(closes::incrementAndGet)
                    .parallel(16, inline)
                    .zipWith(Stream.of(10, 20, 30).onClose(closes::incrementAndGet), Stream.of(100, 200).onClose(closes::incrementAndGet),
                            (a, b, c) -> a + b + c);
            assertEquals(16, zipped.maxThreadNum());
            assertEquals(List.of(111, 222), zipped.toList());
            assertTrue(submissions.get() <= 2);
            assertEquals(3, closes.get());
        }

        {
            submissions.set(0);
            final AtomicInteger closes = new AtomicInteger();
            final Stream<Integer> zipped = Stream.of(List.of(1, 2, 3).iterator())
                    .onClose(closes::incrementAndGet)
                    .parallel(16, inline)
                    .zipWith(Stream.<Integer> empty().onClose(closes::incrementAndGet), Integer::sum);
            assertEquals(16, zipped.maxThreadNum());
            assertEquals(List.of(), zipped.toList());
            assertEquals(0, submissions.get());
            assertEquals(2, closes.get());
        }

        {
            submissions.set(0);
            final AtomicInteger closes = new AtomicInteger();
            final Stream<Integer> zipped = Stream.of(List.of(1, 2, 3).iterator())
                    .onClose(closes::incrementAndGet)
                    .parallel(16, inline)
                    .zipWith(Stream.of(10, 20).onClose(closes::incrementAndGet), Stream.<Integer> empty().onClose(closes::incrementAndGet),
                            (a, b, c) -> a + b + c);
            assertEquals(16, zipped.maxThreadNum());
            assertEquals(List.of(), zipped.toList());
            assertEquals(0, submissions.get());
            assertEquals(3, closes.get());
        }

        // #407 part 2: ParallelIteratorStream.flatmap stopped guard skips c.iterator() on non-empty collection
        final AtomicInteger isEmptyCalls = new AtomicInteger();
        final AtomicInteger iteratorCalls = new AtomicInteger();
        final AtomicReference<Stream<String>> mappedRef = new AtomicReference<>();
        final Collection<String> nonEmptyTracking = new AbstractList<>() {
            @Override
            public String get(final int index) {
                return "x";
            }

            @Override
            public int size() {
                return 2;
            }

            @Override
            public boolean isEmpty() {
                isEmptyCalls.incrementAndGet();
                return false;
            }

            @Override
            public Iterator<String> iterator() {
                iteratorCalls.incrementAndGet();
                return List.of("a", "b").iterator();
            }
        };

        final Stream<String> flatmapped = Stream.of(List.of(1, 2, 3).iterator()).parallel(2, Runnable::run).flatmap(x -> {
            mappedRef.get().close();
            return nonEmptyTracking;
        });
        mappedRef.set(flatmapped);
        assertEquals(List.of(), flatmapped.toList());
        assertEquals(0, isEmptyCalls.get());
        assertEquals(0, iteratorCalls.get());

        // Sibling failure case on ParallelIteratorStream.flatmap
        final ExecutorService pool = Executors.newFixedThreadPool(2);
        final CountDownLatch siblingInMapper = new CountDownLatch(1);
        final CountDownLatch siblingMayReturn = new CountDownLatch(1);
        final AtomicInteger siblingIteratorCalls = new AtomicInteger();
        final RuntimeException boom = new IllegalStateException("flatmap sibling boom");

        final Collection<String> siblingCollection = new AbstractList<>() {
            @Override
            public String get(final int index) {
                return "s";
            }

            @Override
            public int size() {
                return 1;
            }

            @Override
            public Iterator<String> iterator() {
                siblingIteratorCalls.incrementAndGet();
                return List.of("s").iterator();
            }
        };

        final Executor wrapped = command -> pool.execute(() -> {
            try {
                command.run();
            } finally {
                siblingMayReturn.countDown();
            }
        });

        try {
            final Stream<String> s = Stream.of(List.of(1, 2, 3).iterator()).parallel(2, wrapped).flatmap(x -> {
                if (x == 1) {
                    awaitLatch(siblingInMapper);
                    throw boom;
                }
                siblingInMapper.countDown();
                awaitLatch(siblingMayReturn);
                return siblingCollection;
            });
            assertSame(boom, assertThrows(IllegalStateException.class, s::toList));
            pool.shutdown();
            assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
            assertEquals(0, siblingIteratorCalls.get());
        } finally {
            siblingInMapper.countDown();
            siblingMayReturn.countDown();
            pool.shutdownNow();
        }
    }

    // ==================== #265: ParallelIteratorStream.flatMapArray discards mapped array when stopped ====================

    @Test
    @Timeout(15)
    public void testParallelIteratorStreamFlatMapArrayDiscardsArrayWhenStopped() {
        // Reentrant close during mapper.apply() returning a non-empty array -> emits nothing.
        final AtomicReference<Stream<String>> mappedRef = new AtomicReference<>();
        final Stream<String> stream = Stream.of(List.of(1, 2, 3).iterator()).parallel(2, Runnable::run).flatMapArray(x -> {
            mappedRef.get().close();
            return new String[] { "a", "b" };
        });
        mappedRef.set(stream);
        assertEquals(List.of(), stream.toList());

        // Close while a previously mapped array still has unconsumed elements (inline executor pulls lazily).
        final Stream<String> partial = Stream.of(List.of(1, 2).iterator()).parallel(2, Runnable::run).flatMapArray(x -> new String[] { "x" + x, "y" + x });
        final Iterator<String> iter = partial.iterator();
        assertTrue(iter.hasNext());
        final String first = iter.next();
        assertNotNull(first);
        partial.close();
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
    }

    // ==================== #222: ParallelIterator{Byte,Char,Short,Long,Float,Double}Stream.groupTo populated-map rejection ====================

    @Test
    @Timeout(15)
    public void testParallelIteratorPrimitiveStreamsGroupToRejectPopulatedMap() {
        final Map<String, Long> populatedSeed = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        populatedSeed.put("K", 7L);
        final Supplier<Map<String, Long>> populated = () -> populatedSeed;

        for (final boolean empty : new boolean[] { false, true }) {
            // Byte
            {
                final AtomicBoolean traversed = new AtomicBoolean();
                final AtomicInteger closes = new AtomicInteger();
                final ByteStream s = ByteStream.of(empty ? ByteIterator.empty() : ByteIterator.of((byte) 1, (byte) 2))
                        .onClose(closes::incrementAndGet)
                        .parallel(2);
                assertInstanceOf(ParallelIteratorByteStream.class, s);
                assertThrows(IllegalArgumentException.class, () -> s.groupTo(v -> {
                    traversed.set(true);
                    return "k";
                }, Collectors.counting(), populated));
                assertEquals(1, closes.get());
                assertThrows(IllegalStateException.class, s::count);
                assertFalse(traversed.get());
            }

            // Char
            {
                final AtomicBoolean traversed = new AtomicBoolean();
                final AtomicInteger closes = new AtomicInteger();
                final CharStream s = CharStream.of(empty ? CharIterator.empty() : CharIterator.of('a', 'b')).onClose(closes::incrementAndGet).parallel(2);
                assertInstanceOf(ParallelIteratorCharStream.class, s);
                assertThrows(IllegalArgumentException.class, () -> s.groupTo(v -> {
                    traversed.set(true);
                    return "k";
                }, Collectors.counting(), populated));
                assertEquals(1, closes.get());
                assertThrows(IllegalStateException.class, s::count);
                assertFalse(traversed.get());
            }

            // Short
            {
                final AtomicBoolean traversed = new AtomicBoolean();
                final AtomicInteger closes = new AtomicInteger();
                final ShortStream s = ShortStream.of(empty ? ShortIterator.empty() : ShortIterator.of((short) 1, (short) 2))
                        .onClose(closes::incrementAndGet)
                        .parallel(2);
                assertInstanceOf(ParallelIteratorShortStream.class, s);
                assertThrows(IllegalArgumentException.class, () -> s.groupTo(v -> {
                    traversed.set(true);
                    return "k";
                }, Collectors.counting(), populated));
                assertEquals(1, closes.get());
                assertThrows(IllegalStateException.class, s::count);
                assertFalse(traversed.get());
            }

            // Long
            {
                final AtomicBoolean traversed = new AtomicBoolean();
                final AtomicInteger closes = new AtomicInteger();
                final LongStream s = LongStream.of(empty ? LongIterator.empty() : LongIterator.of(1L, 2L)).onClose(closes::incrementAndGet).parallel(2);
                assertInstanceOf(ParallelIteratorLongStream.class, s);
                assertThrows(IllegalArgumentException.class, () -> s.groupTo(v -> {
                    traversed.set(true);
                    return "k";
                }, Collectors.counting(), populated));
                assertEquals(1, closes.get());
                assertThrows(IllegalStateException.class, s::count);
                assertFalse(traversed.get());
            }

            // Float
            {
                final AtomicBoolean traversed = new AtomicBoolean();
                final AtomicInteger closes = new AtomicInteger();
                final FloatStream s = FloatStream.of(empty ? FloatIterator.empty() : FloatIterator.of(1.0f, 2.0f)).onClose(closes::incrementAndGet).parallel(2);
                assertInstanceOf(ParallelIteratorFloatStream.class, s);
                assertThrows(IllegalArgumentException.class, () -> s.groupTo(v -> {
                    traversed.set(true);
                    return "k";
                }, Collectors.counting(), populated));
                assertEquals(1, closes.get());
                assertThrows(IllegalStateException.class, s::count);
                assertFalse(traversed.get());
            }

            // Double
            {
                final AtomicBoolean traversed = new AtomicBoolean();
                final AtomicInteger closes = new AtomicInteger();
                final DoubleStream s = DoubleStream.of(empty ? DoubleIterator.empty() : DoubleIterator.of(1.0d, 2.0d))
                        .onClose(closes::incrementAndGet)
                        .parallel(2);
                assertInstanceOf(ParallelIteratorDoubleStream.class, s);
                assertThrows(IllegalArgumentException.class, () -> s.groupTo(v -> {
                    traversed.set(true);
                    return "k";
                }, Collectors.counting(), populated));
                assertEquals(1, closes.get());
                assertThrows(IllegalStateException.class, s::count);
                assertFalse(traversed.get());
            }
        }

        assertEquals(Map.of("K", 7L), populatedSeed);
    }

    // ==================== #402: ParallelArrayByteStream.groupTo populated-map rejection (ARRAY and ITERATOR) ====================

    @Test
    @Timeout(15)
    public void testParallelArrayByteStreamGroupToRejectsPopulatedMapInBothSplitStrategies() {
        final Map<String, Long> populatedSeed = new LinkedHashMap<>(Map.of("k", 5L));
        final Supplier<Map<String, Long>> populated = () -> populatedSeed;

        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final AtomicBoolean traversed = new AtomicBoolean();
            final AtomicInteger closes = new AtomicInteger();
            final ByteStream s = ByteStream.of((byte) 1, (byte) 2, (byte) 3, (byte) 4)
                    .onClose(closes::incrementAndGet)
                    .parallel(new ParallelSettings(2, strategy, null));
            assertInstanceOf(ParallelArrayByteStream.class, s);
            assertThrows(IllegalArgumentException.class, () -> s.groupTo(v -> {
                traversed.set(true);
                return "k";
            }, Collectors.counting(), populated));
            assertEquals(1, closes.get());
            assertThrows(IllegalStateException.class, s::count);
            assertFalse(traversed.get());
        }

        assertEquals(Map.of("k", 5L), populatedSeed);
    }

    // ==================== #404: ParallelArrayStream.groupTo (ARRAY) & flatGroupTo (ARRAY & ITERATOR) populated-map rejection ====================

    @Test
    @Timeout(15)
    public void testParallelArrayStreamGroupToAndFlatGroupToRejectPopulatedMap() {
        final Supplier<Map<String, Long>> populatedCounts = () -> new LinkedHashMap<>(Map.of("k", 9L));
        final Supplier<Map<String, List<String>>> populatedLists = () -> new LinkedHashMap<>(Map.of("k", new ArrayList<>(List.of("seed"))));

        // groupTo under SplitStrategy.ARRAY (and ITERATOR)
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final AtomicBoolean traversed = new AtomicBoolean();
            final AtomicInteger closes = new AtomicInteger();
            final Stream<String> s = Stream.of("a", "b", "c", "d").onClose(closes::incrementAndGet).parallel(new ParallelSettings(2, strategy, null));
            assertInstanceOf(ParallelArrayStream.class, s);
            assertThrows(IllegalArgumentException.class, () -> s.groupTo(x -> {
                traversed.set(true);
                return x;
            }, Collectors.counting(), populatedCounts));
            assertEquals(1, closes.get());
            assertThrows(IllegalStateException.class, s::count);
            assertFalse(traversed.get());
        }

        // flatGroupTo under BOTH SplitStrategy.ARRAY and SplitStrategy.ITERATOR
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final AtomicBoolean traversed = new AtomicBoolean();
            final AtomicInteger closes = new AtomicInteger();
            final Stream<String> s = Stream.of("a", "b", "c", "d").onClose(closes::incrementAndGet).parallel(new ParallelSettings(2, strategy, null));
            assertInstanceOf(ParallelArrayStream.class, s);
            assertThrows(IllegalArgumentException.class, () -> s.flatGroupTo(x -> {
                traversed.set(true);
                return List.of(x);
            }, (k, v) -> v, Collectors.<String> toList(), populatedLists));
            assertEquals(1, closes.get());
            assertThrows(IllegalStateException.class, s::count);
            assertFalse(traversed.get());
        }
    }

    // ==================== #405: ParallelIterator{Byte,Char}Stream unpadded zipWith bounds & empty-array 0-worker fast path ====================

    @Test
    @Timeout(15)
    public void testParallelIteratorByteAndCharStreamUnpaddedZipWithBoundsAndEmptyFastPath() {
        final AtomicInteger submissions = new AtomicInteger();
        final Executor inline = task -> {
            submissions.incrementAndGet();
            task.run();
        };

        // ByteStream 2-way smaller array partner
        {
            submissions.set(0);
            final AtomicInteger closes = new AtomicInteger();
            final ByteStream zipped = ByteStream.of(ByteIterator.of((byte) 1, (byte) 2, (byte) 3, (byte) 4))
                    .onClose(closes::incrementAndGet)
                    .parallel(16, inline)
                    .zipWith(ByteStream.of((byte) 10, (byte) 20).onClose(closes::incrementAndGet), (a, b) -> (byte) (a + b));
            assertEquals(16, zipped.maxThreadNum());
            assertArrayEquals(new byte[] { 11, 22 }, zipped.toArray());
            assertTrue(submissions.get() <= 2);
            assertEquals(2, closes.get());
        }

        // ByteStream 3-way smaller array partner
        {
            submissions.set(0);
            final AtomicInteger closes = new AtomicInteger();
            final ByteStream zipped = ByteStream.of(ByteIterator.of((byte) 1, (byte) 2, (byte) 3))
                    .onClose(closes::incrementAndGet)
                    .parallel(16, inline)
                    .zipWith(ByteStream.of((byte) 10, (byte) 20, (byte) 30).onClose(closes::incrementAndGet),
                            ByteStream.of((byte) 100).onClose(closes::incrementAndGet), (a, b, c) -> (byte) (a + b + c));
            assertEquals(16, zipped.maxThreadNum());
            assertArrayEquals(new byte[] { 111 }, zipped.toArray());
            assertEquals(1, submissions.get());
            assertEquals(3, closes.get());
        }

        // ByteStream 2-way and 3-way empty array partner -> 0 submissions
        {
            submissions.set(0);
            final AtomicInteger closes = new AtomicInteger();
            final ByteStream zipped = ByteStream.of(ByteIterator.of((byte) 1, (byte) 2))
                    .onClose(closes::incrementAndGet)
                    .parallel(16, inline)
                    .zipWith(ByteStream.empty().onClose(closes::incrementAndGet), (a, b) -> (byte) (a + b));
            assertEquals(16, zipped.maxThreadNum());
            assertEquals(0, zipped.count());
            assertEquals(0, submissions.get());
            assertEquals(2, closes.get());
        }

        {
            submissions.set(0);
            final AtomicInteger closes = new AtomicInteger();
            final ByteStream zipped = ByteStream.of(ByteIterator.of((byte) 1, (byte) 2))
                    .onClose(closes::incrementAndGet)
                    .parallel(16, inline)
                    .zipWith(ByteStream.of((byte) 10, (byte) 20).onClose(closes::incrementAndGet), ByteStream.empty().onClose(closes::incrementAndGet),
                            (a, b, c) -> (byte) (a + b + c));
            assertEquals(16, zipped.maxThreadNum());
            assertEquals(0, zipped.count());
            assertEquals(0, submissions.get());
            assertEquals(3, closes.get());
        }

        // CharStream 2-way smaller array partner
        {
            submissions.set(0);
            final AtomicInteger closes = new AtomicInteger();
            final CharStream zipped = CharStream.of(CharIterator.of('a', 'b', 'c', 'd'))
                    .onClose(closes::incrementAndGet)
                    .parallel(16, inline)
                    .zipWith(CharStream.of('A', 'B').onClose(closes::incrementAndGet), (a, b) -> (char) (a + b - 'A'));
            assertEquals(16, zipped.maxThreadNum());
            assertArrayEquals(new char[] { 'a', 'c' }, zipped.toArray());
            assertTrue(submissions.get() <= 2);
            assertEquals(2, closes.get());
        }

        // CharStream 3-way smaller array partner
        {
            submissions.set(0);
            final AtomicInteger closes = new AtomicInteger();
            final CharStream zipped = CharStream.of(CharIterator.of('a', 'b', 'c'))
                    .onClose(closes::incrementAndGet)
                    .parallel(16, inline)
                    .zipWith(CharStream.of((char) 1, (char) 2, (char) 3).onClose(closes::incrementAndGet),
                            CharStream.of((char) 1).onClose(closes::incrementAndGet), (a, b, c) -> (char) (a + b + c));
            assertEquals(16, zipped.maxThreadNum());
            assertArrayEquals(new char[] { 'c' }, zipped.toArray());
            assertEquals(1, submissions.get());
            assertEquals(3, closes.get());
        }

        // CharStream 2-way and 3-way empty array partner -> 0 submissions
        {
            submissions.set(0);
            final AtomicInteger closes = new AtomicInteger();
            final CharStream zipped = CharStream.of(CharIterator.of('a', 'b'))
                    .onClose(closes::incrementAndGet)
                    .parallel(16, inline)
                    .zipWith(CharStream.empty().onClose(closes::incrementAndGet), (a, b) -> a);
            assertEquals(16, zipped.maxThreadNum());
            assertEquals(0, zipped.count());
            assertEquals(0, submissions.get());
            assertEquals(2, closes.get());
        }

        {
            submissions.set(0);
            final AtomicInteger closes = new AtomicInteger();
            final CharStream zipped = CharStream.of(CharIterator.of('a', 'b'))
                    .onClose(closes::incrementAndGet)
                    .parallel(16, inline)
                    .zipWith(CharStream.of('x', 'y').onClose(closes::incrementAndGet), CharStream.empty().onClose(closes::incrementAndGet), (a, b, c) -> a);
            assertEquals(16, zipped.maxThreadNum());
            assertEquals(0, zipped.count());
            assertEquals(0, submissions.get());
            assertEquals(3, closes.get());
        }
    }

    // ==================== #406: ParallelIteratorCharStream flatMap* rejecting sequential() cursor-alias views ====================

    @Test
    @Timeout(15)
    public void testParallelIteratorCharStreamFlatMapRejectsSequentialCursorAliasViews() {
        for (final int workers : new int[] { 1, 3 }) {
            // Input cursor alias: input.sequential()
            {
                final AtomicInteger closes = new AtomicInteger();
                final CharStream input = CharStream.of(CharIterator.of('a', 'b', 'c')).onClose(closes::incrementAndGet).parallel(workers, Runnable::run);
                assertInstanceOf(ParallelIteratorCharStream.class, input);
                final CharStream inputView = input.sequential();
                assertEquals("Cannot flatMap a stream into itself",
                        assertThrows(IllegalStateException.class, () -> input.flatMap(c -> inputView).toArray()).getMessage());
                assertEquals(1, closes.get());
            }

            // Output cursor alias on flatMap: result.sequential()
            {
                final AtomicInteger closes = new AtomicInteger();
                final AtomicReference<CharStream> resultView = new AtomicReference<>();
                final CharStream mapped = CharStream.of(CharIterator.of('a', 'b', 'c'))
                        .onClose(closes::incrementAndGet)
                        .parallel(workers, Runnable::run)
                        .flatMap(c -> resultView.get());
                resultView.set(mapped.sequential());
                assertEquals("Cannot flatMap a stream into itself", assertThrows(IllegalStateException.class, mapped::toArray).getMessage());
                assertEquals(1, closes.get());
            }

            // Output cursor alias on flatMapToInt: result.sequential()
            {
                final AtomicInteger closes = new AtomicInteger();
                final AtomicReference<IntStream> resultView = new AtomicReference<>();
                final IntStream mapped = CharStream.of(CharIterator.of('a', 'b', 'c'))
                        .onClose(closes::incrementAndGet)
                        .parallel(workers, Runnable::run)
                        .flatMapToInt(c -> resultView.get());
                resultView.set(mapped.sequential());
                assertEquals("Cannot flatMap a stream into itself", assertThrows(IllegalStateException.class, mapped::toArray).getMessage());
                assertEquals(1, closes.get());
            }

            // Output cursor alias on flatMapToObj: result.sequential()
            {
                final AtomicInteger closes = new AtomicInteger();
                final AtomicReference<Stream<Character>> resultView = new AtomicReference<>();
                final Stream<Character> mapped = CharStream.of(CharIterator.of('a', 'b', 'c'))
                        .onClose(closes::incrementAndGet)
                        .parallel(workers, Runnable::run)
                        .flatMapToObj(c -> resultView.get());
                resultView.set(mapped.sequential());
                assertEquals("Cannot flatMap a stream into itself", assertThrows(IllegalStateException.class, mapped::toList).getMessage());
                assertEquals(1, closes.get());
            }
        }
    }

    // ==================== S10 #1b: ParallelIteratorStream.FlatMapStage.fromWorkers wires stopped into Stream.parallelConcatIterators ====================

    @Test
    @Timeout(20)
    public void testObjectFlatMapStageFromWorkersStopsWorkerOnMidSubmissionFailureWithoutStreamClose() throws Exception {
        for (final boolean primitiveSource : new boolean[] { false, true }) {
            final ExecutorService pool = Executors.newSingleThreadExecutor();
            final CountDownLatch workerStarted = new CountDownLatch(1);
            final AtomicInteger submissions = new AtomicInteger();

            final Executor rejectSecond = command -> {
                if (submissions.getAndIncrement() == 0) {
                    pool.execute(command);
                    awaitLatch(workerStarted);
                } else {
                    throw new RejectedExecutionException("reject worker 1");
                }
            };

            try {
                final Stream<String> mapped;
                if (primitiveSource) {
                    final IntIterator infinite = new IntIterator() {
                        @Override
                        public boolean hasNext() {
                            workerStarted.countDown();
                            return true;
                        }

                        @Override
                        public int nextInt() {
                            return 1;
                        }
                    };
                    mapped = IntStream.of(infinite).parallel(2, rejectSecond).flatMapToObj(v -> null);
                } else {
                    final Iterator<Integer> infinite = new ObjIterator<>() {
                        @Override
                        public boolean hasNext() {
                            workerStarted.countDown();
                            return true;
                        }

                        @Override
                        public Integer next() {
                            return 1;
                        }
                    };
                    mapped = Stream.of(infinite).parallel(2, rejectSecond).flatMap(v -> null);
                }

                // Abandon iterator() on mid-submission failure without calling mapped.close().
                final Iterator<String> iter = mapped.iterator();
                assertThrows(RejectedExecutionException.class, iter::hasNext);

                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS),
                        "Worker loop kept spinning after mid-submission failure (primitiveSource=" + primitiveSource + ")");
            } finally {
                pool.shutdownNow();
            }
        }
    }

    @Test
    @Timeout(20)
    public void testObjectFlatMapStageFromWorkersStopsWorkerOnConsumerInterruptWithoutStreamClose() throws Exception {
        for (final boolean primitiveSource : new boolean[] { false, true }) {
            final ExecutorService pool = Executors.newSingleThreadExecutor();
            final CountDownLatch workerInMapper = new CountDownLatch(1);

            try {
                final Stream<String> mapped;
                if (primitiveSource) {
                    final IntIterator infinite = new IntIterator() {
                        @Override
                        public boolean hasNext() {
                            return true;
                        }

                        @Override
                        public int nextInt() {
                            return 1;
                        }
                    };
                    mapped = IntStream.of(infinite).parallel(2, pool::execute).flatMapToObj(v -> {
                        workerInMapper.countDown();
                        return null;
                    });
                } else {
                    final Iterator<Integer> infinite = new ObjIterator<>() {
                        @Override
                        public boolean hasNext() {
                            return true;
                        }

                        @Override
                        public Integer next() {
                            return 1;
                        }
                    };
                    mapped = Stream.of(infinite).parallel(2, pool::execute).flatMap(v -> {
                        workerInMapper.countDown();
                        return null;
                    });
                }

                // Consume via iterator() on a separate thread without calling mapped.close().
                final Iterator<String> iter = mapped.iterator();
                final CountDownLatch consumerStarted = new CountDownLatch(1);
                final AtomicReference<Throwable> consumerError = new AtomicReference<>();
                final AtomicBoolean consumerInterruptedFlag = new AtomicBoolean();
                final Thread consumer = Thread.ofPlatform().daemon(true).start(() -> {
                    consumerStarted.countDown();
                    try {
                        iter.hasNext();
                    } catch (final Throwable t) {
                        consumerError.set(t);
                        consumerInterruptedFlag.set(Thread.interrupted());
                    }
                });

                awaitLatch(consumerStarted);
                awaitLatch(workerInMapper);
                consumer.interrupt();
                consumer.join(5_000);
                assertFalse(consumer.isAlive(), "Consumer thread should exit after interrupt");
                assertNotNull(consumerError.get(), "Interrupted consumer should observe failure");
                assertTrue(consumerInterruptedFlag.get(), "Interrupt status should be preserved on consumer thread");

                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS),
                        "Worker loop kept spinning after consumer interrupt without stream.close() (primitiveSource=" + primitiveSource + ")");
            } finally {
                pool.shutdownNow();
            }
        }
    }

    @Test
    @Timeout(20)
    public void testObjectFlatMapStageFromWorkersCloseWithCancelUncompletedThreadsStopsWorkersFirst() throws Exception {
        for (final boolean primitiveSource : new boolean[] { false, true }) {
            for (int round = 0; round < 3; round++) {
                final ExecutorService pool = Executors.newSingleThreadExecutor();
                final CountDownLatch inMapper = new CountDownLatch(1);
                final CountDownLatch neverReleased = new CountDownLatch(1);
                final AtomicBoolean interrupted = new AtomicBoolean();
                final AtomicInteger mapperCalls = new AtomicInteger();

                try {
                    final Stream<String> mapped;
                    if (primitiveSource) {
                        final IntIterator infinite = new IntIterator() {
                            @Override
                            public boolean hasNext() {
                                return true;
                            }

                            @Override
                            public int nextInt() {
                                return 1;
                            }
                        };
                        final IntStream source = new ParallelIteratorIntStream(infinite, false, 2, SplitStrategy.ITERATOR, new AsyncExecutor(pool), true, null);
                        mapped = source.flatMapToObj(v -> {
                            mapperCalls.incrementAndGet();
                            inMapper.countDown();
                            try {
                                neverReleased.await(10, TimeUnit.SECONDS);
                            } catch (final InterruptedException e) {
                                interrupted.set(true);
                                Thread.currentThread().interrupt();
                            }
                            return null;
                        });
                    } else {
                        final Iterator<Integer> infinite = new ObjIterator<>() {
                            @Override
                            public boolean hasNext() {
                                return true;
                            }

                            @Override
                            public Integer next() {
                                return 1;
                            }
                        };
                        final Stream<Integer> source = new ParallelIteratorStream<>(infinite, false, null, 2, SplitStrategy.ITERATOR, new AsyncExecutor(pool),
                                true, null);
                        mapped = source.flatMap(v -> {
                            mapperCalls.incrementAndGet();
                            inMapper.countDown();
                            try {
                                neverReleased.await(10, TimeUnit.SECONDS);
                            } catch (final InterruptedException e) {
                                interrupted.set(true);
                                Thread.currentThread().interrupt();
                            }
                            return null;
                        });
                    }

                    final FutureTask<Boolean> reader = new FutureTask<>(mapped.iteratorEx()::hasNext);
                    Thread.ofPlatform().daemon(true).start(reader);
                    awaitLatch(inMapper);

                    mapped.close();

                    pool.shutdown();
                    assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS), "Cancelled flatMap worker should terminate");
                    assertFalse(reader.get(5, TimeUnit.SECONDS));
                    assertTrue(interrupted.get(), "close() with cancelUncompletedThreads=true should interrupt blocked worker");
                    assertEquals(1, mapperCalls.get(), "Woken worker must see stage.stopped == true before claiming another element");
                } finally {
                    neverReleased.countDown();
                    pool.shutdownNow();
                }
            }
        }
    }

    // ==================== S10 #6 item 1: ParallelArrayStream.flatMapArray reentrant close, mid-array close, sibling failure ====================

    @Test
    @Timeout(20)
    public void testParallelArrayStreamFlatMapArrayStoppedGuardsAndSiblingFailure() throws Exception {
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            // Case 1: Reentrant close during mapper.apply() returning a non-empty array -> emits nothing.
            {
                final AtomicReference<Stream<String>> mappedRef = new AtomicReference<>();
                final Stream<String> s = Stream.of(1, 2, 3, 4).parallel(new ParallelSettings(2, strategy, Runnable::run)).flatMapArray(x -> {
                    mappedRef.get().close();
                    return new String[] { "a", "b" };
                });
                mappedRef.set(s);
                assertEquals(List.of(), s.toList());
            }

            // Case 2: Close mid-array on inline executor -> remaining array elements are discarded.
            {
                final Stream<String> partial = Stream.of(1, 2, 3, 4)
                        .parallel(new ParallelSettings(2, strategy, Runnable::run))
                        .flatMapArray(x -> new String[] { "x" + x, "y" + x });
                final Iterator<String> iter = partial.iterator();
                assertTrue(iter.hasNext());
                assertNotNull(iter.next());
                partial.close();
                assertFalse(iter.hasNext());
                assertThrows(NoSuchElementException.class, iter::next);
            }

            // Case 3: Sibling failure while worker is in mapper -> late mapped array is discarded without emitting elements.
            {
                final ExecutorService pool = Executors.newFixedThreadPool(2);
                final CountDownLatch siblingInMapper = new CountDownLatch(1);
                final CountDownLatch failureRecorded = new CountDownLatch(1);
                final AtomicInteger siblingMapperCalls = new AtomicInteger();
                final RuntimeException boom = new IllegalStateException("flatMapArray sibling failed");

                final Executor wrapped = command -> pool.execute(() -> {
                    try {
                        command.run();
                    } finally {
                        failureRecorded.countDown();
                    }
                });

                try {
                    final Stream<String> stream = Stream.of(1, 2, 3, 4).parallel(new ParallelSettings(2, strategy, wrapped)).flatMapArray(x -> {
                        if (x == 1) {
                            awaitLatch(siblingInMapper);
                            throw boom;
                        }
                        siblingMapperCalls.incrementAndGet();
                        siblingInMapper.countDown();
                        awaitLatch(failureRecorded);
                        return new String[] { "late1", "late2" };
                    });
                    final List<String> seen = new ArrayList<>();
                    final Iterator<String> it = stream.iterator();
                    assertSame(boom, assertThrows(IllegalStateException.class, () -> {
                        while (it.hasNext()) {
                            seen.add(it.next());
                        }
                    }));
                    pool.shutdown();
                    assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
                    assertEquals(List.of(), seen, "Late mapped array must be discarded after sibling failure (" + strategy + ")");
                    assertEquals(1, siblingMapperCalls.get(), "Sibling must not map further elements after stop (" + strategy + ")");
                } finally {
                    siblingInMapper.countDown();
                    failureRecorded.countDown();
                    pool.shutdownNow();
                }
            }
        }
    }

    // ==================== S10 #3 & #6 item 2: #67 source-read failure race in filter (all 8) and primitive flatmap variants (all 7) ====================

    @Test
    @Timeout(30)
    public void testSourceReadExceptionInFilterStopsSiblingWorkerAcrossAllEightParallelIteratorStreamClasses() throws Exception {
        for (final boolean throwInNext : new boolean[] { false, true }) {
            // 1. ParallelIteratorStream.filter
            try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                final Iterator<Integer> src = new ObjIterator<>() {
                    @Override
                    public boolean hasNext() {
                        return race.onHasNext();
                    }

                    @Override
                    public Integer next() {
                        race.onNext();
                        return 1;
                    }
                };
                race.verify(() -> Stream.of(src).parallel(2, race).filter(v -> true).toList());
            }

            // 2. ParallelIteratorByteStream.filter
            try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                final ByteIterator src = new ByteIterator() {
                    @Override
                    public boolean hasNext() {
                        return race.onHasNext();
                    }

                    @Override
                    public byte nextByte() {
                        race.onNext();
                        return 1;
                    }
                };
                race.verify(() -> ByteStream.of(src).parallel(2, race).filter(v -> true).toArray());
            }

            // 3. ParallelIteratorCharStream.filter
            try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                final CharIterator src = new CharIterator() {
                    @Override
                    public boolean hasNext() {
                        return race.onHasNext();
                    }

                    @Override
                    public char nextChar() {
                        race.onNext();
                        return 'a';
                    }
                };
                race.verify(() -> CharStream.of(src).parallel(2, race).filter(v -> true).toArray());
            }

            // 4. ParallelIteratorShortStream.filter
            try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                final ShortIterator src = new ShortIterator() {
                    @Override
                    public boolean hasNext() {
                        return race.onHasNext();
                    }

                    @Override
                    public short nextShort() {
                        race.onNext();
                        return 1;
                    }
                };
                race.verify(() -> ShortStream.of(src).parallel(2, race).filter(v -> true).toArray());
            }

            // 5. ParallelIteratorIntStream.filter
            try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                final IntIterator src = new IntIterator() {
                    @Override
                    public boolean hasNext() {
                        return race.onHasNext();
                    }

                    @Override
                    public int nextInt() {
                        race.onNext();
                        return 1;
                    }
                };
                race.verify(() -> IntStream.of(src).parallel(2, race).filter(v -> true).toArray());
            }

            // 6. ParallelIteratorLongStream.filter
            try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                final LongIterator src = new LongIterator() {
                    @Override
                    public boolean hasNext() {
                        return race.onHasNext();
                    }

                    @Override
                    public long nextLong() {
                        race.onNext();
                        return 1L;
                    }
                };
                race.verify(() -> LongStream.of(src).parallel(2, race).filter(v -> true).toArray());
            }

            // 7. ParallelIteratorFloatStream.filter
            try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                final FloatIterator src = new FloatIterator() {
                    @Override
                    public boolean hasNext() {
                        return race.onHasNext();
                    }

                    @Override
                    public float nextFloat() {
                        race.onNext();
                        return 1f;
                    }
                };
                race.verify(() -> FloatStream.of(src).parallel(2, race).filter(v -> true).toArray());
            }

            // 8. ParallelIteratorDoubleStream.filter
            try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                final DoubleIterator src = new DoubleIterator() {
                    @Override
                    public boolean hasNext() {
                        return race.onHasNext();
                    }

                    @Override
                    public double nextDouble() {
                        race.onNext();
                        return 1d;
                    }
                };
                race.verify(() -> DoubleStream.of(src).parallel(2, race).filter(v -> true).toArray());
            }
        }
    }

    @Test
    @Timeout(30)
    public void testSourceReadExceptionInPrimitiveFlatmapVariantsStopsSiblingWorkerAcrossAllSevenPrimitives() throws Exception {
        for (final boolean throwInNext : new boolean[] { false, true }) {
            // Byte: flatmap, flatMapArray, flatMapArrayToObj, flatmapToObj
            for (int op = 0; op < 4; op++) {
                final int mode = op;
                try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                    final ByteIterator src = new ByteIterator() {
                        @Override
                        public boolean hasNext() {
                            return race.onHasNext();
                        }

                        @Override
                        public byte nextByte() {
                            race.onNext();
                            return 1;
                        }
                    };
                    final ByteStream s = ByteStream.of(src).parallel(2, race);
                    race.verify(switch (mode) {
                        case 0 -> () -> s.flatmap(v -> List.of(v)).toArray();
                        case 1 -> () -> s.flatMapArray(v -> new byte[] { v }).toArray();
                        case 2 -> () -> s.flatMapArrayToObj(v -> new Byte[] { v }).toList();
                        default -> () -> s.flatmapToObj(v -> List.of(v)).toList();
                    });
                }
            }

            // Char: flatmap, flatMapArray, flatMapArrayToObj, flatmapToObj
            for (int op = 0; op < 4; op++) {
                final int mode = op;
                try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                    final CharIterator src = new CharIterator() {
                        @Override
                        public boolean hasNext() {
                            return race.onHasNext();
                        }

                        @Override
                        public char nextChar() {
                            race.onNext();
                            return 'a';
                        }
                    };
                    final CharStream s = CharStream.of(src).parallel(2, race);
                    race.verify(switch (mode) {
                        case 0 -> () -> s.flatmap(v -> List.of(v)).toArray();
                        case 1 -> () -> s.flatMapArray(v -> new char[] { v }).toArray();
                        case 2 -> () -> s.flatMapArrayToObj(v -> new Character[] { v }).toList();
                        default -> () -> s.flatmapToObj(v -> List.of(v)).toList();
                    });
                }
            }

            // Short: flatmap, flatMapArray, flatMapArrayToObj, flatmapToObj
            for (int op = 0; op < 4; op++) {
                final int mode = op;
                try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                    final ShortIterator src = new ShortIterator() {
                        @Override
                        public boolean hasNext() {
                            return race.onHasNext();
                        }

                        @Override
                        public short nextShort() {
                            race.onNext();
                            return 1;
                        }
                    };
                    final ShortStream s = ShortStream.of(src).parallel(2, race);
                    race.verify(switch (mode) {
                        case 0 -> () -> s.flatmap(v -> List.of(v)).toArray();
                        case 1 -> () -> s.flatMapArray(v -> new short[] { v }).toArray();
                        case 2 -> () -> s.flatMapArrayToObj(v -> new Short[] { v }).toList();
                        default -> () -> s.flatmapToObj(v -> List.of(v)).toList();
                    });
                }
            }

            // Int: flatmap, flatMapArray, flatMapArrayToObj, flatmapToObj
            for (int op = 0; op < 4; op++) {
                final int mode = op;
                try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                    final IntIterator src = new IntIterator() {
                        @Override
                        public boolean hasNext() {
                            return race.onHasNext();
                        }

                        @Override
                        public int nextInt() {
                            race.onNext();
                            return 1;
                        }
                    };
                    final IntStream s = IntStream.of(src).parallel(2, race);
                    race.verify(switch (mode) {
                        case 0 -> () -> s.flatmap(v -> List.of(v)).toArray();
                        case 1 -> () -> s.flatMapArray(v -> new int[] { v }).toArray();
                        case 2 -> () -> s.flatMapArrayToObj(v -> new Integer[] { v }).toList();
                        default -> () -> s.flatmapToObj(v -> List.of(v)).toList();
                    });
                }
            }

            // Long: flatmap, flatMapArray, flatMapArrayToObj, flatmapToObj
            for (int op = 0; op < 4; op++) {
                final int mode = op;
                try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                    final LongIterator src = new LongIterator() {
                        @Override
                        public boolean hasNext() {
                            return race.onHasNext();
                        }

                        @Override
                        public long nextLong() {
                            race.onNext();
                            return 1L;
                        }
                    };
                    final LongStream s = LongStream.of(src).parallel(2, race);
                    race.verify(switch (mode) {
                        case 0 -> () -> s.flatmap(v -> List.of(v)).toArray();
                        case 1 -> () -> s.flatMapArray(v -> new long[] { v }).toArray();
                        case 2 -> () -> s.flatMapArrayToObj(v -> new Long[] { v }).toList();
                        default -> () -> s.flatmapToObj(v -> List.of(v)).toList();
                    });
                }
            }

            // Float: flatmap, flatMapArray, flatMapArrayToObj, flatmapToObj
            for (int op = 0; op < 4; op++) {
                final int mode = op;
                try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                    final FloatIterator src = new FloatIterator() {
                        @Override
                        public boolean hasNext() {
                            return race.onHasNext();
                        }

                        @Override
                        public float nextFloat() {
                            race.onNext();
                            return 1f;
                        }
                    };
                    final FloatStream s = FloatStream.of(src).parallel(2, race);
                    race.verify(switch (mode) {
                        case 0 -> () -> s.flatmap(v -> List.of(v)).toArray();
                        case 1 -> () -> s.flatMapArray(v -> new float[] { v }).toArray();
                        case 2 -> () -> s.flatMapArrayToObj(v -> new Float[] { v }).toList();
                        default -> () -> s.flatmapToObj(v -> List.of(v)).toList();
                    });
                }
            }

            // Double: flatmap, flatMapArray, flatMapArrayToObj, flatmapToObj
            for (int op = 0; op < 4; op++) {
                final int mode = op;
                try (SourceReadFailureRace race = new SourceReadFailureRace(throwInNext)) {
                    final DoubleIterator src = new DoubleIterator() {
                        @Override
                        public boolean hasNext() {
                            return race.onHasNext();
                        }

                        @Override
                        public double nextDouble() {
                            race.onNext();
                            return 1d;
                        }
                    };
                    final DoubleStream s = DoubleStream.of(src).parallel(2, race);
                    race.verify(switch (mode) {
                        case 0 -> () -> s.flatmap(v -> List.of(v)).toArray();
                        case 1 -> () -> s.flatMapArray(v -> new double[] { v }).toArray();
                        case 2 -> () -> s.flatMapArrayToObj(v -> new Double[] { v }).toList();
                        default -> () -> s.flatmapToObj(v -> List.of(v)).toList();
                    });
                }
            }
        }
    }

    // ==================== S10 #6 item 3: FlatMapWorker.openChild alias-after-stop and iteratorEx() == null ====================

    @Test
    @Timeout(20)
    public void testFlatMapWorkerOpenChildAliasAfterStopAndNullIteratorEx() throws Exception {
        // 1. ParallelIteratorStream.FlatMapWorker: alias-after-stop throws ISE and never closes alias (direct source & cursor view)
        for (final boolean useSequentialView : new boolean[] { false, true }) {
            final AtomicInteger sourceCloses = new AtomicInteger();
            final Stream<String> source = Stream.of(List.of("a", "b").iterator()).onClose(sourceCloses::incrementAndGet).parallel(2);
            final Stream<String> alias = useSequentialView ? source.sequential() : source;
            final ParallelIteratorStream.FlatMapStage<String> stage = new ParallelIteratorStream.FlatMapStage<>(source);
            final ParallelIteratorStream.FlatMapWorker<String> worker = new ParallelIteratorStream.FlatMapWorker<>(stage, false) {
                @Override
                Stream<? extends String> mapNext() {
                    stage.stopped.setTrue();
                    return alias;
                }
            };
            final IllegalStateException ex = assertThrows(IllegalStateException.class, worker::hasNext);
            assertEquals("Cannot flatMap a stream into itself", ex.getMessage());
            assertEquals(0, sourceCloses.get(), "FlatMapWorker.openChild must not close an alias even after stop");
            source.close();
            assertEquals(1, sourceCloses.get());
        }

        // 2. ParallelPrimitiveBuffer.FlatMapWorker: alias-after-stop throws ISE and never closes alias (direct source & cursor view)
        for (final boolean useSequentialView : new boolean[] { false, true }) {
            final AtomicInteger sourceCloses = new AtomicInteger();
            final IntStream source = IntStream.of(IntIterator.of(1, 2)).onClose(sourceCloses::incrementAndGet).parallel(2);
            final IntStream alias = useSequentialView ? source.sequential() : source;
            final ParallelPrimitiveBuffer.FlatMapStage<IntStream, IntIteratorEx> stage = ParallelPrimitiveBuffer.FlatMapStage.ofInt(source);
            final ParallelPrimitiveBuffer.FlatMapWorker<IntStream, IntIteratorEx> worker = new ParallelPrimitiveBuffer.FlatMapWorker<>(stage, false) {
                @Override
                IntStream mapNext() {
                    stage.onGoing.setFalse();
                    return alias;
                }
            };
            final IllegalStateException ex = assertThrows(IllegalStateException.class, worker::hasNext);
            assertEquals("Cannot flatMap a stream into itself", ex.getMessage());
            assertEquals(0, sourceCloses.get(), "Primitive FlatMapWorker.openChild must not close an alias even after stop");
            source.close();
            assertEquals(1, sourceCloses.get());
        }

        // 3. ParallelIteratorStream.FlatMapWorker: iteratorEx() == null closes child cleanly without NPE (iterator & array sources)
        for (final boolean arraySource : new boolean[] { false, true }) {
            final AtomicInteger nullChildCloses = new AtomicInteger();
            final Stream<Integer> input = arraySource ? Stream.of(1, 2).parallel(new ParallelSettings(2, SplitStrategy.ARRAY, Runnable::run))
                    : Stream.of(List.of(1, 2).iterator()).parallel(2, Runnable::run);
            final List<String> result = input.flatMap(x -> {
                if (x == 1) {
                    return new IteratorStream<String>(ObjIteratorEx.empty()) {
                        @Override
                        ObjIteratorEx<String> iteratorEx() {
                            return null;
                        }

                        @Override
                        public void close() {
                            nullChildCloses.incrementAndGet();
                        }
                    };
                }
                return Stream.of("ok");
            }).toList();
            assertEquals(List.of("ok"), result);
            assertEquals(1, nullChildCloses.get());
        }

        // 4. ParallelPrimitiveBuffer.FlatMapWorker: iteratorEx() == null closes child cleanly without NPE (iterator & array sources)
        for (final boolean arraySource : new boolean[] { false, true }) {
            final AtomicInteger nullChildCloses = new AtomicInteger();
            final IntStream input = arraySource ? IntStream.of(1, 2).parallel(new ParallelSettings(2, SplitStrategy.ARRAY, Runnable::run))
                    : IntStream.of(IntIterator.of(1, 2)).parallel(2, Runnable::run);
            final int[] result = input.flatMap(x -> {
                if (x == 1) {
                    return new IteratorIntStream(IntIteratorEx.EMPTY) {
                        @Override
                        IntIteratorEx iteratorEx() {
                            return null;
                        }

                        @Override
                        public void close() {
                            nullChildCloses.incrementAndGet();
                        }
                    };
                }
                return IntStream.of(42);
            }).toArray();
            assertArrayEquals(new int[] { 42 }, result);
            assertEquals(1, nullChildCloses.get());
        }
    }

    // ==================== S10 #6 item 4: ParallelIteratorStream.flatmap cur.hasNext() and c.iterator() reentrant close ====================

    @Test
    @Timeout(15)
    public void testParallelIteratorStreamFlatmapStopsOnCurHasNextAndIteratorReentrantClose() {
        // cur.hasNext() closes stream reentrantly -> cur.next() must never be called
        {
            final AtomicInteger curNextCalls = new AtomicInteger();
            final AtomicReference<Stream<String>> mappedRef = new AtomicReference<>();
            final Collection<String> closingOnHasNext = closingOnHasNextCollection("y", () -> mappedRef.get().close(), curNextCalls);
            final Stream<String> s = Stream.of(List.of(1, 2, 3, 4).iterator()).parallel(2, Runnable::run).flatmap(x -> closingOnHasNext);
            mappedRef.set(s);
            assertEquals(List.of(), s.toList());
            assertEquals(0, curNextCalls.get(), "cur.next() must not be called after cur.hasNext() closed the stream");
        }

        // c.iterator() closes stream reentrantly -> cur.hasNext() and cur.next() must never be called
        {
            final AtomicInteger curHasNextCalls = new AtomicInteger();
            final AtomicInteger curNextCalls = new AtomicInteger();
            final AtomicReference<Stream<String>> mappedRef = new AtomicReference<>();
            final Collection<String> closingOnIterator = new AbstractList<>() {
                @Override
                public String get(final int index) {
                    return "x";
                }

                @Override
                public int size() {
                    return 1;
                }

                @Override
                public Iterator<String> iterator() {
                    mappedRef.get().close();
                    return new Iterator<>() {
                        @Override
                        public boolean hasNext() {
                            curHasNextCalls.incrementAndGet();
                            return true;
                        }

                        @Override
                        public String next() {
                            curNextCalls.incrementAndGet();
                            return "x";
                        }
                    };
                }
            };
            final Stream<String> s = Stream.of(List.of(1, 2, 3, 4).iterator()).parallel(2, Runnable::run).flatmap(x -> closingOnIterator);
            mappedRef.set(s);
            assertEquals(List.of(), s.toList());
            assertEquals(0, curHasNextCalls.get());
            assertEquals(0, curNextCalls.get());
        }
    }

    // ==================== S10 #2 & #6 item 5: Primitive ParallelIterator*Stream & ParallelArray*Stream flatmap/flatMapArray stopped guards ====================

    private static <E> Collection<E> nonEmptyTrackingCollection(final E value, final AtomicInteger isEmptyCalls, final AtomicInteger iteratorCalls) {
        return new AbstractList<>() {
            @Override
            public E get(final int index) {
                return value;
            }

            @Override
            public int size() {
                return 2;
            }

            @Override
            public boolean isEmpty() {
                isEmptyCalls.incrementAndGet();
                return false;
            }

            @Override
            public Iterator<E> iterator() {
                iteratorCalls.incrementAndGet();
                return List.of(value, value).iterator();
            }
        };
    }

    private static <E> Collection<E> closingOnHasNextCollection(final E value, final Runnable onHasNext, final AtomicInteger curNextCalls) {
        return new AbstractList<>() {
            @Override
            public E get(final int index) {
                return value;
            }

            @Override
            public int size() {
                return 1;
            }

            @Override
            public Iterator<E> iterator() {
                return new Iterator<>() {
                    @Override
                    public boolean hasNext() {
                        onHasNext.run();
                        return true;
                    }

                    @Override
                    public E next() {
                        curNextCalls.incrementAndGet();
                        return value;
                    }
                };
            }
        };
    }

    @Test
    @Timeout(30)
    public void testPrimitiveParallelFlatmapAndFlatMapArrayStoppedGuardsAcrossAllSevenPrimitives() throws Exception {
        // Test all 3 execution modes: ParallelIterator (mode == 0), ParallelArray ARRAY (mode == 1), ParallelArray ITERATOR (mode == 2)
        for (int mode = 0; mode < 3; mode++) {
            final int m = mode;
            final SplitStrategy strategy = m == 1 ? SplitStrategy.ARRAY : SplitStrategy.ITERATOR;

            // --- Byte ---
            {
                final Supplier<ByteStream> factory = () -> m == 0
                        ? ByteStream.of(ByteIterator.of((byte) 1, (byte) 2, (byte) 3, (byte) 4)).parallel(2, Runnable::run)
                        : ByteStream.of((byte) 1, (byte) 2, (byte) 3, (byte) 4).parallel(new ParallelSettings(2, strategy, Runnable::run));

                // flatmap: mapper reentrant close + cur.hasNext() reentrant close
                final AtomicInteger isEmpty1 = new AtomicInteger();
                final AtomicInteger iter1 = new AtomicInteger();
                final AtomicReference<ByteStream> r1 = new AtomicReference<>();
                final Collection<Byte> c1 = nonEmptyTrackingCollection((byte) 7, isEmpty1, iter1);
                final ByteStream s1 = factory.get().flatmap(v -> {
                    r1.get().close();
                    return c1;
                });
                r1.set(s1);
                assertArrayEquals(new byte[0], s1.toArray());
                assertEquals(0, isEmpty1.get());
                assertEquals(0, iter1.get());

                final AtomicInteger next2 = new AtomicInteger();
                final AtomicReference<ByteStream> r2 = new AtomicReference<>();
                final Collection<Byte> c2 = closingOnHasNextCollection((byte) 7, () -> r2.get().close(), next2);
                final ByteStream s2 = factory.get().flatmap(v -> c2);
                r2.set(s2);
                assertArrayEquals(new byte[0], s2.toArray());
                assertEquals(0, next2.get());

                // flatMapArray: mapper reentrant close + mid-array close
                final AtomicReference<ByteStream> r3 = new AtomicReference<>();
                final ByteStream s3 = factory.get().flatMapArray(v -> {
                    r3.get().close();
                    return new byte[] { 1, 2 };
                });
                r3.set(s3);
                assertArrayEquals(new byte[0], s3.toArray());

                final ByteStream s4 = factory.get().flatMapArray(v -> new byte[] { v, (byte) (v + 10) });
                final ByteIterator it4 = s4.iterator();
                assertTrue(it4.hasNext());
                it4.nextByte();
                s4.close();
                assertFalse(it4.hasNext());
                assertThrows(NoSuchElementException.class, it4::nextByte);

                // flatmapToObj: mapper reentrant close + cur.hasNext() reentrant close
                final AtomicInteger isEmpty5 = new AtomicInteger();
                final AtomicInteger iter5 = new AtomicInteger();
                final AtomicReference<Stream<String>> r5 = new AtomicReference<>();
                final Collection<String> c5 = nonEmptyTrackingCollection("b", isEmpty5, iter5);
                final Stream<String> s5 = factory.get().flatmapToObj(v -> {
                    r5.get().close();
                    return c5;
                });
                r5.set(s5);
                assertEquals(List.of(), s5.toList());
                assertEquals(0, isEmpty5.get());
                assertEquals(0, iter5.get());

                final AtomicInteger next6 = new AtomicInteger();
                final AtomicReference<Stream<String>> r6 = new AtomicReference<>();
                final Collection<String> c6 = closingOnHasNextCollection("b", () -> r6.get().close(), next6);
                final Stream<String> s6 = factory.get().flatmapToObj(v -> c6);
                r6.set(s6);
                assertEquals(List.of(), s6.toList());
                assertEquals(0, next6.get());

                // flatMapArrayToObj: mapper reentrant close + mid-array close
                final AtomicReference<Stream<String>> r7 = new AtomicReference<>();
                final Stream<String> s7 = factory.get().flatMapArrayToObj(v -> {
                    r7.get().close();
                    return new String[] { "a", "b" };
                });
                r7.set(s7);
                assertEquals(List.of(), s7.toList());

                final Stream<String> s8 = factory.get().flatMapArrayToObj(v -> new String[] { "x" + v, "y" + v });
                final Iterator<String> it8 = s8.iterator();
                assertTrue(it8.hasNext());
                assertNotNull(it8.next());
                s8.close();
                assertFalse(it8.hasNext());
                assertThrows(NoSuchElementException.class, it8::next);
            }

            // --- Char ---
            {
                final Supplier<CharStream> factory = () -> m == 0 ? CharStream.of(CharIterator.of('a', 'b', 'c', 'd')).parallel(2, Runnable::run)
                        : CharStream.of('a', 'b', 'c', 'd').parallel(new ParallelSettings(2, strategy, Runnable::run));

                final AtomicInteger isEmpty1 = new AtomicInteger();
                final AtomicInteger iter1 = new AtomicInteger();
                final AtomicReference<CharStream> r1 = new AtomicReference<>();
                final Collection<Character> c1 = nonEmptyTrackingCollection('z', isEmpty1, iter1);
                final CharStream s1 = factory.get().flatmap(v -> {
                    r1.get().close();
                    return c1;
                });
                r1.set(s1);
                assertArrayEquals(new char[0], s1.toArray());
                assertEquals(0, isEmpty1.get());
                assertEquals(0, iter1.get());

                final AtomicInteger next2 = new AtomicInteger();
                final AtomicReference<CharStream> r2 = new AtomicReference<>();
                final Collection<Character> c2 = closingOnHasNextCollection('z', () -> r2.get().close(), next2);
                final CharStream s2 = factory.get().flatmap(v -> c2);
                r2.set(s2);
                assertArrayEquals(new char[0], s2.toArray());
                assertEquals(0, next2.get());

                final AtomicReference<CharStream> r3 = new AtomicReference<>();
                final CharStream s3 = factory.get().flatMapArray(v -> {
                    r3.get().close();
                    return new char[] { 'x', 'y' };
                });
                r3.set(s3);
                assertArrayEquals(new char[0], s3.toArray());

                final CharStream s4 = factory.get().flatMapArray(v -> new char[] { v, (char) (v + 1) });
                final CharIterator it4 = s4.iterator();
                assertTrue(it4.hasNext());
                it4.nextChar();
                s4.close();
                assertFalse(it4.hasNext());
                assertThrows(NoSuchElementException.class, it4::nextChar);

                final AtomicInteger isEmpty5 = new AtomicInteger();
                final AtomicInteger iter5 = new AtomicInteger();
                final AtomicReference<Stream<String>> r5 = new AtomicReference<>();
                final Collection<String> c5 = nonEmptyTrackingCollection("c", isEmpty5, iter5);
                final Stream<String> s5 = factory.get().flatmapToObj(v -> {
                    r5.get().close();
                    return c5;
                });
                r5.set(s5);
                assertEquals(List.of(), s5.toList());
                assertEquals(0, isEmpty5.get());
                assertEquals(0, iter5.get());

                final AtomicInteger next6 = new AtomicInteger();
                final AtomicReference<Stream<String>> r6 = new AtomicReference<>();
                final Collection<String> c6 = closingOnHasNextCollection("c", () -> r6.get().close(), next6);
                final Stream<String> s6 = factory.get().flatmapToObj(v -> c6);
                r6.set(s6);
                assertEquals(List.of(), s6.toList());
                assertEquals(0, next6.get());

                final AtomicReference<Stream<String>> r7 = new AtomicReference<>();
                final Stream<String> s7 = factory.get().flatMapArrayToObj(v -> {
                    r7.get().close();
                    return new String[] { "a", "b" };
                });
                r7.set(s7);
                assertEquals(List.of(), s7.toList());

                final Stream<String> s8 = factory.get().flatMapArrayToObj(v -> new String[] { "x" + v, "y" + v });
                final Iterator<String> it8 = s8.iterator();
                assertTrue(it8.hasNext());
                assertNotNull(it8.next());
                s8.close();
                assertFalse(it8.hasNext());
                assertThrows(NoSuchElementException.class, it8::next);
            }

            // --- Short ---
            {
                final Supplier<ShortStream> factory = () -> m == 0
                        ? ShortStream.of(ShortIterator.of((short) 1, (short) 2, (short) 3, (short) 4)).parallel(2, Runnable::run)
                        : ShortStream.of((short) 1, (short) 2, (short) 3, (short) 4).parallel(new ParallelSettings(2, strategy, Runnable::run));

                final AtomicInteger isEmpty1 = new AtomicInteger();
                final AtomicInteger iter1 = new AtomicInteger();
                final AtomicReference<ShortStream> r1 = new AtomicReference<>();
                final Collection<Short> c1 = nonEmptyTrackingCollection((short) 7, isEmpty1, iter1);
                final ShortStream s1 = factory.get().flatmap(v -> {
                    r1.get().close();
                    return c1;
                });
                r1.set(s1);
                assertArrayEquals(new short[0], s1.toArray());
                assertEquals(0, isEmpty1.get());
                assertEquals(0, iter1.get());

                final AtomicInteger next2 = new AtomicInteger();
                final AtomicReference<ShortStream> r2 = new AtomicReference<>();
                final Collection<Short> c2 = closingOnHasNextCollection((short) 7, () -> r2.get().close(), next2);
                final ShortStream s2 = factory.get().flatmap(v -> c2);
                r2.set(s2);
                assertArrayEquals(new short[0], s2.toArray());
                assertEquals(0, next2.get());

                final AtomicReference<ShortStream> r3 = new AtomicReference<>();
                final ShortStream s3 = factory.get().flatMapArray(v -> {
                    r3.get().close();
                    return new short[] { 1, 2 };
                });
                r3.set(s3);
                assertArrayEquals(new short[0], s3.toArray());

                final ShortStream s4 = factory.get().flatMapArray(v -> new short[] { v, (short) (v + 10) });
                final ShortIterator it4 = s4.iterator();
                assertTrue(it4.hasNext());
                it4.nextShort();
                s4.close();
                assertFalse(it4.hasNext());
                assertThrows(NoSuchElementException.class, it4::nextShort);

                final AtomicInteger isEmpty5 = new AtomicInteger();
                final AtomicInteger iter5 = new AtomicInteger();
                final AtomicReference<Stream<String>> r5 = new AtomicReference<>();
                final Collection<String> c5 = nonEmptyTrackingCollection("s", isEmpty5, iter5);
                final Stream<String> s5 = factory.get().flatmapToObj(v -> {
                    r5.get().close();
                    return c5;
                });
                r5.set(s5);
                assertEquals(List.of(), s5.toList());
                assertEquals(0, isEmpty5.get());
                assertEquals(0, iter5.get());

                final AtomicInteger next6 = new AtomicInteger();
                final AtomicReference<Stream<String>> r6 = new AtomicReference<>();
                final Collection<String> c6 = closingOnHasNextCollection("s", () -> r6.get().close(), next6);
                final Stream<String> s6 = factory.get().flatmapToObj(v -> c6);
                r6.set(s6);
                assertEquals(List.of(), s6.toList());
                assertEquals(0, next6.get());

                final AtomicReference<Stream<String>> r7 = new AtomicReference<>();
                final Stream<String> s7 = factory.get().flatMapArrayToObj(v -> {
                    r7.get().close();
                    return new String[] { "a", "b" };
                });
                r7.set(s7);
                assertEquals(List.of(), s7.toList());

                final Stream<String> s8 = factory.get().flatMapArrayToObj(v -> new String[] { "x" + v, "y" + v });
                final Iterator<String> it8 = s8.iterator();
                assertTrue(it8.hasNext());
                assertNotNull(it8.next());
                s8.close();
                assertFalse(it8.hasNext());
                assertThrows(NoSuchElementException.class, it8::next);
            }

            // --- Int ---
            {
                final Supplier<IntStream> factory = () -> m == 0 ? IntStream.of(IntIterator.of(1, 2, 3, 4)).parallel(2, Runnable::run)
                        : IntStream.of(1, 2, 3, 4).parallel(new ParallelSettings(2, strategy, Runnable::run));

                final AtomicInteger isEmpty1 = new AtomicInteger();
                final AtomicInteger iter1 = new AtomicInteger();
                final AtomicReference<IntStream> r1 = new AtomicReference<>();
                final Collection<Integer> c1 = nonEmptyTrackingCollection(7, isEmpty1, iter1);
                final IntStream s1 = factory.get().flatmap(v -> {
                    r1.get().close();
                    return c1;
                });
                r1.set(s1);
                assertArrayEquals(new int[0], s1.toArray());
                assertEquals(0, isEmpty1.get());
                assertEquals(0, iter1.get());

                final AtomicInteger next2 = new AtomicInteger();
                final AtomicReference<IntStream> r2 = new AtomicReference<>();
                final Collection<Integer> c2 = closingOnHasNextCollection(7, () -> r2.get().close(), next2);
                final IntStream s2 = factory.get().flatmap(v -> c2);
                r2.set(s2);
                assertArrayEquals(new int[0], s2.toArray());
                assertEquals(0, next2.get());

                final AtomicReference<IntStream> r3 = new AtomicReference<>();
                final IntStream s3 = factory.get().flatMapArray(v -> {
                    r3.get().close();
                    return new int[] { 1, 2 };
                });
                r3.set(s3);
                assertArrayEquals(new int[0], s3.toArray());

                final IntStream s4 = factory.get().flatMapArray(v -> new int[] { v, v + 10 });
                final IntIterator it4 = s4.iterator();
                assertTrue(it4.hasNext());
                it4.nextInt();
                s4.close();
                assertFalse(it4.hasNext());
                assertThrows(NoSuchElementException.class, it4::nextInt);

                final AtomicInteger isEmpty5 = new AtomicInteger();
                final AtomicInteger iter5 = new AtomicInteger();
                final AtomicReference<Stream<String>> r5 = new AtomicReference<>();
                final Collection<String> c5 = nonEmptyTrackingCollection("i", isEmpty5, iter5);
                final Stream<String> s5 = factory.get().flatmapToObj(v -> {
                    r5.get().close();
                    return c5;
                });
                r5.set(s5);
                assertEquals(List.of(), s5.toList());
                assertEquals(0, isEmpty5.get());
                assertEquals(0, iter5.get());

                final AtomicInteger next6 = new AtomicInteger();
                final AtomicReference<Stream<String>> r6 = new AtomicReference<>();
                final Collection<String> c6 = closingOnHasNextCollection("i", () -> r6.get().close(), next6);
                final Stream<String> s6 = factory.get().flatmapToObj(v -> c6);
                r6.set(s6);
                assertEquals(List.of(), s6.toList());
                assertEquals(0, next6.get());

                final AtomicReference<Stream<String>> r7 = new AtomicReference<>();
                final Stream<String> s7 = factory.get().flatMapArrayToObj(v -> {
                    r7.get().close();
                    return new String[] { "a", "b" };
                });
                r7.set(s7);
                assertEquals(List.of(), s7.toList());

                final Stream<String> s8 = factory.get().flatMapArrayToObj(v -> new String[] { "x" + v, "y" + v });
                final Iterator<String> it8 = s8.iterator();
                assertTrue(it8.hasNext());
                assertNotNull(it8.next());
                s8.close();
                assertFalse(it8.hasNext());
                assertThrows(NoSuchElementException.class, it8::next);
            }

            // --- Long ---
            {
                final Supplier<LongStream> factory = () -> m == 0 ? LongStream.of(LongIterator.of(1L, 2L, 3L, 4L)).parallel(2, Runnable::run)
                        : LongStream.of(1L, 2L, 3L, 4L).parallel(new ParallelSettings(2, strategy, Runnable::run));

                final AtomicInteger isEmpty1 = new AtomicInteger();
                final AtomicInteger iter1 = new AtomicInteger();
                final AtomicReference<LongStream> r1 = new AtomicReference<>();
                final Collection<Long> c1 = nonEmptyTrackingCollection(7L, isEmpty1, iter1);
                final LongStream s1 = factory.get().flatmap(v -> {
                    r1.get().close();
                    return c1;
                });
                r1.set(s1);
                assertArrayEquals(new long[0], s1.toArray());
                assertEquals(0, isEmpty1.get());
                assertEquals(0, iter1.get());

                final AtomicInteger next2 = new AtomicInteger();
                final AtomicReference<LongStream> r2 = new AtomicReference<>();
                final Collection<Long> c2 = closingOnHasNextCollection(7L, () -> r2.get().close(), next2);
                final LongStream s2 = factory.get().flatmap(v -> c2);
                r2.set(s2);
                assertArrayEquals(new long[0], s2.toArray());
                assertEquals(0, next2.get());

                final AtomicReference<LongStream> r3 = new AtomicReference<>();
                final LongStream s3 = factory.get().flatMapArray(v -> {
                    r3.get().close();
                    return new long[] { 1L, 2L };
                });
                r3.set(s3);
                assertArrayEquals(new long[0], s3.toArray());

                final LongStream s4 = factory.get().flatMapArray(v -> new long[] { v, v + 10L });
                final LongIterator it4 = s4.iterator();
                assertTrue(it4.hasNext());
                it4.nextLong();
                s4.close();
                assertFalse(it4.hasNext());
                assertThrows(NoSuchElementException.class, it4::nextLong);

                final AtomicInteger isEmpty5 = new AtomicInteger();
                final AtomicInteger iter5 = new AtomicInteger();
                final AtomicReference<Stream<String>> r5 = new AtomicReference<>();
                final Collection<String> c5 = nonEmptyTrackingCollection("l", isEmpty5, iter5);
                final Stream<String> s5 = factory.get().flatmapToObj(v -> {
                    r5.get().close();
                    return c5;
                });
                r5.set(s5);
                assertEquals(List.of(), s5.toList());
                assertEquals(0, isEmpty5.get());
                assertEquals(0, iter5.get());

                final AtomicInteger next6 = new AtomicInteger();
                final AtomicReference<Stream<String>> r6 = new AtomicReference<>();
                final Collection<String> c6 = closingOnHasNextCollection("l", () -> r6.get().close(), next6);
                final Stream<String> s6 = factory.get().flatmapToObj(v -> c6);
                r6.set(s6);
                assertEquals(List.of(), s6.toList());
                assertEquals(0, next6.get());

                final AtomicReference<Stream<String>> r7 = new AtomicReference<>();
                final Stream<String> s7 = factory.get().flatMapArrayToObj(v -> {
                    r7.get().close();
                    return new String[] { "a", "b" };
                });
                r7.set(s7);
                assertEquals(List.of(), s7.toList());

                final Stream<String> s8 = factory.get().flatMapArrayToObj(v -> new String[] { "x" + v, "y" + v });
                final Iterator<String> it8 = s8.iterator();
                assertTrue(it8.hasNext());
                assertNotNull(it8.next());
                s8.close();
                assertFalse(it8.hasNext());
                assertThrows(NoSuchElementException.class, it8::next);
            }

            // --- Float ---
            {
                final Supplier<FloatStream> factory = () -> m == 0 ? FloatStream.of(FloatIterator.of(1f, 2f, 3f, 4f)).parallel(2, Runnable::run)
                        : FloatStream.of(1f, 2f, 3f, 4f).parallel(new ParallelSettings(2, strategy, Runnable::run));

                final AtomicInteger isEmpty1 = new AtomicInteger();
                final AtomicInteger iter1 = new AtomicInteger();
                final AtomicReference<FloatStream> r1 = new AtomicReference<>();
                final Collection<Float> c1 = nonEmptyTrackingCollection(7f, isEmpty1, iter1);
                final FloatStream s1 = factory.get().flatmap(v -> {
                    r1.get().close();
                    return c1;
                });
                r1.set(s1);
                assertArrayEquals(new float[0], s1.toArray());
                assertEquals(0, isEmpty1.get());
                assertEquals(0, iter1.get());

                final AtomicInteger next2 = new AtomicInteger();
                final AtomicReference<FloatStream> r2 = new AtomicReference<>();
                final Collection<Float> c2 = closingOnHasNextCollection(7f, () -> r2.get().close(), next2);
                final FloatStream s2 = factory.get().flatmap(v -> c2);
                r2.set(s2);
                assertArrayEquals(new float[0], s2.toArray());
                assertEquals(0, next2.get());

                final AtomicReference<FloatStream> r3 = new AtomicReference<>();
                final FloatStream s3 = factory.get().flatMapArray(v -> {
                    r3.get().close();
                    return new float[] { 1f, 2f };
                });
                r3.set(s3);
                assertArrayEquals(new float[0], s3.toArray());

                final FloatStream s4 = factory.get().flatMapArray(v -> new float[] { v, v + 10f });
                final FloatIterator it4 = s4.iterator();
                assertTrue(it4.hasNext());
                it4.nextFloat();
                s4.close();
                assertFalse(it4.hasNext());
                assertThrows(NoSuchElementException.class, it4::nextFloat);

                final AtomicInteger isEmpty5 = new AtomicInteger();
                final AtomicInteger iter5 = new AtomicInteger();
                final AtomicReference<Stream<String>> r5 = new AtomicReference<>();
                final Collection<String> c5 = nonEmptyTrackingCollection("f", isEmpty5, iter5);
                final Stream<String> s5 = factory.get().flatmapToObj(v -> {
                    r5.get().close();
                    return c5;
                });
                r5.set(s5);
                assertEquals(List.of(), s5.toList());
                assertEquals(0, isEmpty5.get());
                assertEquals(0, iter5.get());

                final AtomicInteger next6 = new AtomicInteger();
                final AtomicReference<Stream<String>> r6 = new AtomicReference<>();
                final Collection<String> c6 = closingOnHasNextCollection("f", () -> r6.get().close(), next6);
                final Stream<String> s6 = factory.get().flatmapToObj(v -> c6);
                r6.set(s6);
                assertEquals(List.of(), s6.toList());
                assertEquals(0, next6.get());

                final AtomicReference<Stream<String>> r7 = new AtomicReference<>();
                final Stream<String> s7 = factory.get().flatMapArrayToObj(v -> {
                    r7.get().close();
                    return new String[] { "a", "b" };
                });
                r7.set(s7);
                assertEquals(List.of(), s7.toList());

                final Stream<String> s8 = factory.get().flatMapArrayToObj(v -> new String[] { "x" + v, "y" + v });
                final Iterator<String> it8 = s8.iterator();
                assertTrue(it8.hasNext());
                assertNotNull(it8.next());
                s8.close();
                assertFalse(it8.hasNext());
                assertThrows(NoSuchElementException.class, it8::next);
            }

            // --- Double ---
            {
                final Supplier<DoubleStream> factory = () -> m == 0 ? DoubleStream.of(DoubleIterator.of(1d, 2d, 3d, 4d)).parallel(2, Runnable::run)
                        : DoubleStream.of(1d, 2d, 3d, 4d).parallel(new ParallelSettings(2, strategy, Runnable::run));

                final AtomicInteger isEmpty1 = new AtomicInteger();
                final AtomicInteger iter1 = new AtomicInteger();
                final AtomicReference<DoubleStream> r1 = new AtomicReference<>();
                final Collection<Double> c1 = nonEmptyTrackingCollection(7d, isEmpty1, iter1);
                final DoubleStream s1 = factory.get().flatmap(v -> {
                    r1.get().close();
                    return c1;
                });
                r1.set(s1);
                assertArrayEquals(new double[0], s1.toArray());
                assertEquals(0, isEmpty1.get());
                assertEquals(0, iter1.get());

                final AtomicInteger next2 = new AtomicInteger();
                final AtomicReference<DoubleStream> r2 = new AtomicReference<>();
                final Collection<Double> c2 = closingOnHasNextCollection(7d, () -> r2.get().close(), next2);
                final DoubleStream s2 = factory.get().flatmap(v -> c2);
                r2.set(s2);
                assertArrayEquals(new double[0], s2.toArray());
                assertEquals(0, next2.get());

                final AtomicReference<DoubleStream> r3 = new AtomicReference<>();
                final DoubleStream s3 = factory.get().flatMapArray(v -> {
                    r3.get().close();
                    return new double[] { 1d, 2d };
                });
                r3.set(s3);
                assertArrayEquals(new double[0], s3.toArray());

                final DoubleStream s4 = factory.get().flatMapArray(v -> new double[] { v, v + 10d });
                final DoubleIterator it4 = s4.iterator();
                assertTrue(it4.hasNext());
                it4.nextDouble();
                s4.close();
                assertFalse(it4.hasNext());
                assertThrows(NoSuchElementException.class, it4::nextDouble);

                final AtomicInteger isEmpty5 = new AtomicInteger();
                final AtomicInteger iter5 = new AtomicInteger();
                final AtomicReference<Stream<String>> r5 = new AtomicReference<>();
                final Collection<String> c5 = nonEmptyTrackingCollection("d", isEmpty5, iter5);
                final Stream<String> s5 = factory.get().flatmapToObj(v -> {
                    r5.get().close();
                    return c5;
                });
                r5.set(s5);
                assertEquals(List.of(), s5.toList());
                assertEquals(0, isEmpty5.get());
                assertEquals(0, iter5.get());

                final AtomicInteger next6 = new AtomicInteger();
                final AtomicReference<Stream<String>> r6 = new AtomicReference<>();
                final Collection<String> c6 = closingOnHasNextCollection("d", () -> r6.get().close(), next6);
                final Stream<String> s6 = factory.get().flatmapToObj(v -> c6);
                r6.set(s6);
                assertEquals(List.of(), s6.toList());
                assertEquals(0, next6.get());

                final AtomicReference<Stream<String>> r7 = new AtomicReference<>();
                final Stream<String> s7 = factory.get().flatMapArrayToObj(v -> {
                    r7.get().close();
                    return new String[] { "a", "b" };
                });
                r7.set(s7);
                assertEquals(List.of(), s7.toList());

                final Stream<String> s8 = factory.get().flatMapArrayToObj(v -> new String[] { "x" + v, "y" + v });
                final Iterator<String> it8 = s8.iterator();
                assertTrue(it8.hasNext());
                assertNotNull(it8.next());
                s8.close();
                assertFalse(it8.hasNext());
                assertThrows(NoSuchElementException.class, it8::next);
            }
        }

        // Concurrent sibling-failure check on ParallelIteratorIntStream & ParallelArrayIntStream (ARRAY and ITERATOR)
        for (int mode = 0; mode < 3; mode++) {
            final int m = mode;
            final SplitStrategy strategy = m == 1 ? SplitStrategy.ARRAY : SplitStrategy.ITERATOR;
            final ExecutorService pool = Executors.newFixedThreadPool(2);
            final CountDownLatch siblingInMapper = new CountDownLatch(1);
            final CountDownLatch failureRecorded = new CountDownLatch(1);
            final AtomicInteger iteratorCalls = new AtomicInteger();
            final RuntimeException boom = new IllegalStateException("primitive flatmap sibling failed");
            final Collection<Integer> tracking = nonEmptyTrackingCollection(99, new AtomicInteger(), iteratorCalls);

            final Executor wrapped = command -> pool.execute(() -> {
                try {
                    command.run();
                } finally {
                    failureRecorded.countDown();
                }
            });

            try {
                final IntStream input = m == 0 ? IntStream.of(IntIterator.of(1, 2, 3, 4)).parallel(2, wrapped)
                        : IntStream.of(1, 2, 3, 4).parallel(new ParallelSettings(2, strategy, wrapped));
                final IntStream mapped = input.flatmap(x -> {
                    if (x == 1) {
                        awaitLatch(siblingInMapper);
                        throw boom;
                    }
                    siblingInMapper.countDown();
                    awaitLatch(failureRecorded);
                    return tracking;
                });
                assertSame(boom, assertThrows(IllegalStateException.class, mapped::toArray));
                pool.shutdown();
                assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
                assertEquals(0, iteratorCalls.get(), "Sibling worker must skip c.iterator() after stop (mode=" + m + ")");
            } finally {
                siblingInMapper.countDown();
                failureRecorded.countDown();
                pool.shutdownNow();
            }
        }
    }

    // ==================== S10 #4 & #6 item 5: Short-circuit submission loops across ParallelIteratorStream & all 14 primitive parallel streams ====================

    @Test
    @Timeout(20)
    public void testShortCircuitSubmissionLoopsAcrossParallelIteratorAndPrimitiveParallelStreams() {
        // 1. ParallelIteratorStream: anyMatch, allMatch, noneMatch, hasMatchCountBetween, findFirst, findAny
        {
            final AtomicInteger submissions = new AtomicInteger();
            final AtomicInteger closes = new AtomicInteger();
            assertTrue(Stream.of(List.of(1, 2, 3, 4).iterator())
                    .onClose(closes::incrementAndGet)
                    .parallel(4, oneInlineTaskExecutor(submissions))
                    .anyMatch(x -> x == 1));
            assertEquals(1, submissions.get());
            assertEquals(1, closes.get());

            submissions.set(0);
            closes.set(0);
            assertFalse(Stream.of(List.of(1, 2, 3, 4).iterator())
                    .onClose(closes::incrementAndGet)
                    .parallel(4, oneInlineTaskExecutor(submissions))
                    .allMatch(x -> x > 1));
            assertEquals(1, submissions.get());
            assertEquals(1, closes.get());

            submissions.set(0);
            closes.set(0);
            assertFalse(Stream.of(List.of(1, 2, 3, 4).iterator())
                    .onClose(closes::incrementAndGet)
                    .parallel(4, oneInlineTaskExecutor(submissions))
                    .noneMatch(x -> x == 1));
            assertEquals(1, submissions.get());
            assertEquals(1, closes.get());

            submissions.set(0);
            closes.set(0);
            assertFalse(Stream.of(List.of(1, 2, 3, 4).iterator())
                    .onClose(closes::incrementAndGet)
                    .parallel(4, oneInlineTaskExecutor(submissions))
                    .hasMatchCountBetween(0, 0, x -> x == 1));
            assertEquals(1, submissions.get());
            assertEquals(1, closes.get());

            submissions.set(0);
            closes.set(0);
            assertEquals(Optional.of(1),
                    Stream.of(List.of(1, 2, 3, 4).iterator())
                            .onClose(closes::incrementAndGet)
                            .parallel(4, oneInlineTaskExecutor(submissions))
                            .findFirst(x -> x == 1));
            assertEquals(1, submissions.get());
            assertEquals(1, closes.get());

            submissions.set(0);
            closes.set(0);
            assertEquals(Optional.of(1),
                    Stream.of(List.of(1, 2, 3, 4).iterator())
                            .onClose(closes::incrementAndGet)
                            .parallel(4, oneInlineTaskExecutor(submissions))
                            .findAny(x -> x == 1));
            assertEquals(1, submissions.get());
            assertEquals(1, closes.get());
        }

        // 2. All 7 ParallelArray{Byte..Double}Stream (both ARRAY and ITERATOR): anyMatch, allMatch, noneMatch, findFirst, findAny, findLast
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            // Byte
            {
                final AtomicInteger sub = new AtomicInteger();
                final AtomicInteger cls = new AtomicInteger();
                final Supplier<ByteStream> s = () -> {
                    sub.set(0);
                    cls.set(0);
                    return ByteStream.of((byte) 1, (byte) 2, (byte) 3, (byte) 4)
                            .onClose(cls::incrementAndGet)
                            .parallel(new ParallelSettings(4, strategy, oneInlineTaskExecutor(sub)));
                };
                assertTrue(s.get().anyMatch(x -> x == 1));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertFalse(s.get().allMatch(x -> x > 1));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertFalse(s.get().noneMatch(x -> x == 1));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertEquals(OptionalByte.of((byte) 1), s.get().findFirst(x -> x == 1));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertEquals(OptionalByte.of((byte) 1), s.get().findAny(x -> x == 1));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertEquals(OptionalByte.of((byte) 4), s.get().findLast(x -> x == 4));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
            }

            // Char
            {
                final AtomicInteger sub = new AtomicInteger();
                final AtomicInteger cls = new AtomicInteger();
                final Supplier<CharStream> s = () -> {
                    sub.set(0);
                    cls.set(0);
                    return CharStream.of('a', 'b', 'c', 'd')
                            .onClose(cls::incrementAndGet)
                            .parallel(new ParallelSettings(4, strategy, oneInlineTaskExecutor(sub)));
                };
                assertTrue(s.get().anyMatch(x -> x == 'a'));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertFalse(s.get().allMatch(x -> x > 'a'));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertFalse(s.get().noneMatch(x -> x == 'a'));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertEquals(OptionalChar.of('a'), s.get().findFirst(x -> x == 'a'));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertEquals(OptionalChar.of('a'), s.get().findAny(x -> x == 'a'));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertEquals(OptionalChar.of('d'), s.get().findLast(x -> x == 'd'));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
            }

            // Short
            {
                final AtomicInteger sub = new AtomicInteger();
                final AtomicInteger cls = new AtomicInteger();
                final Supplier<ShortStream> s = () -> {
                    sub.set(0);
                    cls.set(0);
                    return ShortStream.of((short) 1, (short) 2, (short) 3, (short) 4)
                            .onClose(cls::incrementAndGet)
                            .parallel(new ParallelSettings(4, strategy, oneInlineTaskExecutor(sub)));
                };
                assertTrue(s.get().anyMatch(x -> x == 1));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertFalse(s.get().allMatch(x -> x > 1));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertFalse(s.get().noneMatch(x -> x == 1));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertEquals(OptionalShort.of((short) 1), s.get().findFirst(x -> x == 1));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertEquals(OptionalShort.of((short) 1), s.get().findAny(x -> x == 1));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertEquals(OptionalShort.of((short) 4), s.get().findLast(x -> x == 4));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
            }

            // Int
            {
                final AtomicInteger sub = new AtomicInteger();
                final AtomicInteger cls = new AtomicInteger();
                final Supplier<IntStream> s = () -> {
                    sub.set(0);
                    cls.set(0);
                    return IntStream.of(1, 2, 3, 4).onClose(cls::incrementAndGet).parallel(new ParallelSettings(4, strategy, oneInlineTaskExecutor(sub)));
                };
                assertTrue(s.get().anyMatch(x -> x == 1));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertFalse(s.get().allMatch(x -> x > 1));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertFalse(s.get().noneMatch(x -> x == 1));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertEquals(OptionalInt.of(1), s.get().findFirst(x -> x == 1));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertEquals(OptionalInt.of(1), s.get().findAny(x -> x == 1));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertEquals(OptionalInt.of(4), s.get().findLast(x -> x == 4));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
            }

            // Long
            {
                final AtomicInteger sub = new AtomicInteger();
                final AtomicInteger cls = new AtomicInteger();
                final Supplier<LongStream> s = () -> {
                    sub.set(0);
                    cls.set(0);
                    return LongStream.of(1L, 2L, 3L, 4L).onClose(cls::incrementAndGet).parallel(new ParallelSettings(4, strategy, oneInlineTaskExecutor(sub)));
                };
                assertTrue(s.get().anyMatch(x -> x == 1L));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertFalse(s.get().allMatch(x -> x > 1L));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertFalse(s.get().noneMatch(x -> x == 1L));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertEquals(OptionalLong.of(1L), s.get().findFirst(x -> x == 1L));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertEquals(OptionalLong.of(1L), s.get().findAny(x -> x == 1L));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertEquals(OptionalLong.of(4L), s.get().findLast(x -> x == 4L));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
            }

            // Float
            {
                final AtomicInteger sub = new AtomicInteger();
                final AtomicInteger cls = new AtomicInteger();
                final Supplier<FloatStream> s = () -> {
                    sub.set(0);
                    cls.set(0);
                    return FloatStream.of(1f, 2f, 3f, 4f).onClose(cls::incrementAndGet).parallel(new ParallelSettings(4, strategy, oneInlineTaskExecutor(sub)));
                };
                assertTrue(s.get().anyMatch(x -> x == 1f));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertFalse(s.get().allMatch(x -> x > 1f));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertFalse(s.get().noneMatch(x -> x == 1f));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertEquals(OptionalFloat.of(1f), s.get().findFirst(x -> x == 1f));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertEquals(OptionalFloat.of(1f), s.get().findAny(x -> x == 1f));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertEquals(OptionalFloat.of(4f), s.get().findLast(x -> x == 4f));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
            }

            // Double
            {
                final AtomicInteger sub = new AtomicInteger();
                final AtomicInteger cls = new AtomicInteger();
                final Supplier<DoubleStream> s = () -> {
                    sub.set(0);
                    cls.set(0);
                    return DoubleStream.of(1d, 2d, 3d, 4d)
                            .onClose(cls::incrementAndGet)
                            .parallel(new ParallelSettings(4, strategy, oneInlineTaskExecutor(sub)));
                };
                assertTrue(s.get().anyMatch(x -> x == 1d));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertFalse(s.get().allMatch(x -> x > 1d));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertFalse(s.get().noneMatch(x -> x == 1d));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertEquals(OptionalDouble.of(1d), s.get().findFirst(x -> x == 1d));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertEquals(OptionalDouble.of(1d), s.get().findAny(x -> x == 1d));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
                assertEquals(OptionalDouble.of(4d), s.get().findLast(x -> x == 4d));
                assertEquals(1, sub.get());
                assertEquals(1, cls.get());
            }
        }

        // 3. All 7 ParallelIterator{Byte..Double}Stream: anyMatch, allMatch, noneMatch, findFirst, findAny
        {
            // Byte
            final AtomicInteger sub = new AtomicInteger();
            final AtomicInteger cls = new AtomicInteger();
            final Supplier<ByteStream> bs = () -> {
                sub.set(0);
                cls.set(0);
                return ByteStream.of(ByteIterator.of((byte) 1, (byte) 2, (byte) 3, (byte) 4))
                        .onClose(cls::incrementAndGet)
                        .parallel(4, oneInlineTaskExecutor(sub));
            };
            assertTrue(bs.get().anyMatch(x -> x == 1));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());
            assertFalse(bs.get().allMatch(x -> x > 1));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());
            assertFalse(bs.get().noneMatch(x -> x == 1));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());
            assertEquals(OptionalByte.of((byte) 1), bs.get().findFirst(x -> x == 1));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());
            assertEquals(OptionalByte.of((byte) 1), bs.get().findAny(x -> x == 1));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());

            // Char
            final Supplier<CharStream> cs = () -> {
                sub.set(0);
                cls.set(0);
                return CharStream.of(CharIterator.of('a', 'b', 'c', 'd')).onClose(cls::incrementAndGet).parallel(4, oneInlineTaskExecutor(sub));
            };
            assertTrue(cs.get().anyMatch(x -> x == 'a'));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());
            assertFalse(cs.get().allMatch(x -> x > 'a'));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());
            assertFalse(cs.get().noneMatch(x -> x == 'a'));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());
            assertEquals(OptionalChar.of('a'), cs.get().findFirst(x -> x == 'a'));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());
            assertEquals(OptionalChar.of('a'), cs.get().findAny(x -> x == 'a'));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());

            // Short
            final Supplier<ShortStream> ss = () -> {
                sub.set(0);
                cls.set(0);
                return ShortStream.of(ShortIterator.of((short) 1, (short) 2, (short) 3, (short) 4))
                        .onClose(cls::incrementAndGet)
                        .parallel(4, oneInlineTaskExecutor(sub));
            };
            assertTrue(ss.get().anyMatch(x -> x == 1));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());
            assertFalse(ss.get().allMatch(x -> x > 1));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());
            assertFalse(ss.get().noneMatch(x -> x == 1));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());
            assertEquals(OptionalShort.of((short) 1), ss.get().findFirst(x -> x == 1));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());
            assertEquals(OptionalShort.of((short) 1), ss.get().findAny(x -> x == 1));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());

            // Int
            final Supplier<IntStream> is = () -> {
                sub.set(0);
                cls.set(0);
                return IntStream.of(IntIterator.of(1, 2, 3, 4)).onClose(cls::incrementAndGet).parallel(4, oneInlineTaskExecutor(sub));
            };
            assertTrue(is.get().anyMatch(x -> x == 1));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());
            assertFalse(is.get().allMatch(x -> x > 1));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());
            assertFalse(is.get().noneMatch(x -> x == 1));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());
            assertEquals(OptionalInt.of(1), is.get().findFirst(x -> x == 1));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());
            assertEquals(OptionalInt.of(1), is.get().findAny(x -> x == 1));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());

            // Long
            final Supplier<LongStream> ls = () -> {
                sub.set(0);
                cls.set(0);
                return LongStream.of(LongIterator.of(1L, 2L, 3L, 4L)).onClose(cls::incrementAndGet).parallel(4, oneInlineTaskExecutor(sub));
            };
            assertTrue(ls.get().anyMatch(x -> x == 1L));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());
            assertFalse(ls.get().allMatch(x -> x > 1L));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());
            assertFalse(ls.get().noneMatch(x -> x == 1L));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());
            assertEquals(OptionalLong.of(1L), ls.get().findFirst(x -> x == 1L));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());
            assertEquals(OptionalLong.of(1L), ls.get().findAny(x -> x == 1L));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());

            // Float
            final Supplier<FloatStream> fs = () -> {
                sub.set(0);
                cls.set(0);
                return FloatStream.of(FloatIterator.of(1f, 2f, 3f, 4f)).onClose(cls::incrementAndGet).parallel(4, oneInlineTaskExecutor(sub));
            };
            assertTrue(fs.get().anyMatch(x -> x == 1f));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());
            assertFalse(fs.get().allMatch(x -> x > 1f));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());
            assertFalse(fs.get().noneMatch(x -> x == 1f));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());
            assertEquals(OptionalFloat.of(1f), fs.get().findFirst(x -> x == 1f));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());
            assertEquals(OptionalFloat.of(1f), fs.get().findAny(x -> x == 1f));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());

            // Double
            final Supplier<DoubleStream> ds = () -> {
                sub.set(0);
                cls.set(0);
                return DoubleStream.of(DoubleIterator.of(1d, 2d, 3d, 4d)).onClose(cls::incrementAndGet).parallel(4, oneInlineTaskExecutor(sub));
            };
            assertTrue(ds.get().anyMatch(x -> x == 1d));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());
            assertFalse(ds.get().allMatch(x -> x > 1d));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());
            assertFalse(ds.get().noneMatch(x -> x == 1d));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());
            assertEquals(OptionalDouble.of(1d), ds.get().findFirst(x -> x == 1d));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());
            assertEquals(OptionalDouble.of(1d), ds.get().findAny(x -> x == 1d));
            assertEquals(1, sub.get());
            assertEquals(1, cls.get());
        }
    }

    @Test
    @Timeout(20)
    public void testParallelFlatmapSkipsIteratorWhenCollectionIsEmptyClosesStream() {
        // 1. ParallelArrayStream.flatmap (both ARRAY and ITERATOR split strategies)
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final AtomicInteger isEmptyCalls = new AtomicInteger();
            final AtomicInteger iteratorCalls = new AtomicInteger();
            final AtomicReference<Stream<String>> mappedRef = new AtomicReference<>();

            final Collection<String> closeInIsEmpty = new AbstractList<>() {
                @Override
                public String get(final int index) {
                    return "v";
                }

                @Override
                public int size() {
                    return 1;
                }

                @Override
                public boolean isEmpty() {
                    isEmptyCalls.incrementAndGet();
                    mappedRef.get().close();
                    return false;
                }

                @Override
                public Iterator<String> iterator() {
                    iteratorCalls.incrementAndGet();
                    return List.of("v").iterator();
                }
            };

            final Stream<String> s = Stream.of(1, 2, 3, 4).parallel(new ParallelSettings(2, strategy, Runnable::run)).flatmap(x -> closeInIsEmpty);
            mappedRef.set(s);
            assertEquals(List.of(), s.toList());
            assertTrue(isEmptyCalls.get() >= 1);
            assertEquals(0, iteratorCalls.get(), "ParallelArrayStream.flatmap (" + strategy + ") must not call iterator() after isEmpty() closes stream");
        }

        // 2. ParallelIteratorStream.flatmap
        {
            final AtomicInteger isEmptyCalls = new AtomicInteger();
            final AtomicInteger iteratorCalls = new AtomicInteger();
            final AtomicReference<Stream<String>> mappedRef = new AtomicReference<>();

            final Collection<String> closeInIsEmpty = new AbstractList<>() {
                @Override
                public String get(final int index) {
                    return "v";
                }

                @Override
                public int size() {
                    return 1;
                }

                @Override
                public boolean isEmpty() {
                    isEmptyCalls.incrementAndGet();
                    mappedRef.get().close();
                    return false;
                }

                @Override
                public Iterator<String> iterator() {
                    iteratorCalls.incrementAndGet();
                    return List.of("v").iterator();
                }
            };

            final Stream<String> s = Stream.of(List.of(1, 2, 3, 4).iterator()).parallel(2, Runnable::run).flatmap(x -> closeInIsEmpty);
            mappedRef.set(s);
            assertEquals(List.of(), s.toList());
            assertTrue(isEmptyCalls.get() >= 1);
            assertEquals(0, iteratorCalls.get(), "ParallelIteratorStream.flatmap must not call iterator() after isEmpty() closes stream");
        }

        // 3. Primitive ParallelArrayIntStream (ARRAY & ITERATOR) and ParallelIteratorIntStream: both flatmap and flatmapToObj
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            // flatmap
            final AtomicInteger iterCalls1 = new AtomicInteger();
            final AtomicReference<IntStream> ref1 = new AtomicReference<>();
            final Collection<Integer> closeInIsEmptyInt = new AbstractList<>() {
                @Override
                public Integer get(final int index) {
                    return 1;
                }

                @Override
                public int size() {
                    return 1;
                }

                @Override
                public boolean isEmpty() {
                    ref1.get().close();
                    return false;
                }

                @Override
                public Iterator<Integer> iterator() {
                    iterCalls1.incrementAndGet();
                    return List.of(1).iterator();
                }
            };
            final IntStream ps1 = IntStream.of(1, 2, 3, 4).parallel(new ParallelSettings(2, strategy, Runnable::run)).flatmap(x -> closeInIsEmptyInt);
            ref1.set(ps1);
            assertArrayEquals(new int[0], ps1.toArray());
            assertEquals(0, iterCalls1.get(), "ParallelArrayIntStream.flatmap (" + strategy + ") must skip iterator() when isEmpty() closes stream");

            // flatmapToObj
            final AtomicInteger iterCalls2 = new AtomicInteger();
            final AtomicReference<Stream<String>> ref2 = new AtomicReference<>();
            final Collection<String> closeInIsEmptyStr = new AbstractList<>() {
                @Override
                public String get(final int index) {
                    return "a";
                }

                @Override
                public int size() {
                    return 1;
                }

                @Override
                public boolean isEmpty() {
                    ref2.get().close();
                    return false;
                }

                @Override
                public Iterator<String> iterator() {
                    iterCalls2.incrementAndGet();
                    return List.of("a").iterator();
                }
            };
            final Stream<String> ps2 = IntStream.of(1, 2, 3, 4).parallel(new ParallelSettings(2, strategy, Runnable::run)).flatmapToObj(x -> closeInIsEmptyStr);
            ref2.set(ps2);
            assertEquals(List.of(), ps2.toList());
            assertEquals(0, iterCalls2.get(), "ParallelArrayIntStream.flatmapToObj (" + strategy + ") must skip iterator() when isEmpty() closes stream");
        }

        // ParallelIteratorIntStream: flatmap and flatmapToObj
        {
            final AtomicInteger iterCalls1 = new AtomicInteger();
            final AtomicReference<IntStream> ref1 = new AtomicReference<>();
            final Collection<Integer> closeInIsEmptyInt = new AbstractList<>() {
                @Override
                public Integer get(final int index) {
                    return 1;
                }

                @Override
                public int size() {
                    return 1;
                }

                @Override
                public boolean isEmpty() {
                    ref1.get().close();
                    return false;
                }

                @Override
                public Iterator<Integer> iterator() {
                    iterCalls1.incrementAndGet();
                    return List.of(1).iterator();
                }
            };
            final IntStream pis1 = IntStream.of(IntIterator.of(1, 2, 3, 4)).parallel(2, Runnable::run).flatmap(x -> closeInIsEmptyInt);
            ref1.set(pis1);
            assertArrayEquals(new int[0], pis1.toArray());
            assertEquals(0, iterCalls1.get(), "ParallelIteratorIntStream.flatmap must skip iterator() when isEmpty() closes stream");

            final AtomicInteger iterCalls2 = new AtomicInteger();
            final AtomicReference<Stream<String>> ref2 = new AtomicReference<>();
            final Collection<String> closeInIsEmptyStr = new AbstractList<>() {
                @Override
                public String get(final int index) {
                    return "a";
                }

                @Override
                public int size() {
                    return 1;
                }

                @Override
                public boolean isEmpty() {
                    ref2.get().close();
                    return false;
                }

                @Override
                public Iterator<String> iterator() {
                    iterCalls2.incrementAndGet();
                    return List.of("a").iterator();
                }
            };
            final Stream<String> pis2 = IntStream.of(IntIterator.of(1, 2, 3, 4)).parallel(2, Runnable::run).flatmapToObj(x -> closeInIsEmptyStr);
            ref2.set(pis2);
            assertEquals(List.of(), pis2.toList());
            assertEquals(0, iterCalls2.get(), "ParallelIteratorIntStream.flatmapToObj must skip iterator() when isEmpty() closes stream");
        }
    }
}
