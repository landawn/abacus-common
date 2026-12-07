package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.StringWriter;
import java.lang.reflect.Field;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.Throwables;

/**
 * Fixes from the external review of the 2026-11-27 util.stream changes: close() no longer waits for a slow source when a
 * parallel stage is built on buffered(..), onEachSave(..) or a time-based window(..) (private locks); onEachSave write
 * callbacks that close the stream; StreamBase.executor().execute(null); parallelMerge closing every input when building
 * the final merge fails; array-backed parallel flatMap stop-flag parity; primitive array iterators releasing their array;
 * plus the parallelMerge worker-interrupt wrapping and the primitive ring setup-failure paths.
 */
public class DeepReview20261127ExtReviewTest extends TestBase {

    /** A source whose second element arrives only when {@code release} is counted down. */
    private static Iterator<Integer> slowSource(final CountDownLatch release) {
        return new Iterator<>() {
            private int i = 0;

            @Override
            public boolean hasNext() {
                if (i == 1) {
                    try {
                        release.await(20, TimeUnit.SECONDS);
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }

                return i < 2;
            }

            @Override
            public Integer next() {
                if (i >= 2) {
                    throw new NoSuchElementException();
                }

                return i++;
            }
        };
    }

    private static void sleep(final long millis) {
        try {
            Thread.sleep(millis);
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Takes the first element, lets the workers block on the slow source, and returns how long close() takes. */
    private static long closeMillisWhileWorkerWaits(final Function<Stream<Integer>, Stream<Integer>> stage) {
        final CountDownLatch release = new CountDownLatch(1);

        try {
            final Stream<Integer> s = stage.apply(Stream.of(slowSource(release)).parallel(2)).map(x -> x);
            final Iterator<Integer> it = s.iterator();
            assertEquals(Integer.valueOf(0), it.next());
            sleep(200);

            final long t0 = System.nanoTime();
            s.close();
            return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
        } finally {
            release.countDown();
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // #1/#2 (+ audit): close() must not wait for the source's next element.
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testCloseDoesNotWaitForSlowSourceBehindParallelBufferedOnEachSaveAndWindow() throws Exception {
        final File file = File.createTempFile("extreview", ".txt");
        file.deleteOnExit();

        assertTimeoutPreemptively(Duration.ofSeconds(60), () -> {
            final List<Function<Stream<Integer>, Stream<Integer>>> stages = new ArrayList<>();
            stages.add(s -> s.buffered(4));
            stages.add(s -> s.buffered(new java.util.concurrent.ArrayBlockingQueue<>(4)));
            stages.add(s -> s.onEachSave(String::valueOf, file));
            stages.add(s -> s.onEachSave(String::valueOf, new java.io.ByteArrayOutputStream()));
            stages.add(s -> s.onEachSave(String::valueOf, new StringWriter()));
            stages.add(s -> s.onEachSave((e, w) -> w.write(String.valueOf(e)), file));
            stages.add(s -> s.onEachSave((e, w) -> w.write(String.valueOf(e)), new StringWriter()));

            for (int i = 0; i < stages.size(); i++) {
                final long millis = closeMillisWhileWorkerWaits(stages.get(i));
                assertTrue(millis < 3000, "stage " + i + ": close() took " + millis + " ms");
            }

            final CountDownLatch release = new CountDownLatch(1);

            try {
                final Stream<List<Integer>> windows = Stream.of(slowSource(release))
                        .parallel(2)
                        .window(com.landawn.abacus.util.Duration.ofMillis(50))
                        .map(w -> w);
                final Iterator<List<Integer>> it = windows.iterator();
                assertEquals(Arrays.asList(0), it.next());
                sleep(200);
                final long t0 = System.nanoTime();
                windows.close();
                final long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
                assertTrue(millis < 3000, "window: close() took " + millis + " ms");
            } finally {
                release.countDown();
            }
        });
    }

    // ---------------------------------------------------------------------------------------------------------------
    // #4: a write callback that closes its own stream.
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testOnEachSaveWriteCallbackClosingTheStream() throws Exception {
        final File file = File.createTempFile("extreview", ".txt");
        file.deleteOnExit();

        for (final boolean toFile : new boolean[] { true, false }) {
            final StringWriter target = new StringWriter();
            final Stream<String>[] holder = new Stream[1];
            final Throwables.BiConsumer<String, java.io.Writer, java.io.IOException> write = (e, w) -> {
                w.write(e);
                holder[0].close();
            };
            final Stream<String> s = toFile ? Stream.of("a", "b").onEachSave(write, file) : Stream.of("a", "b").onEachSave(write, target);
            holder[0] = s;
            final Iterator<String> it = s.iterator();
            assertTrue(it.hasNext());
            // r160: NullPointerException from bw.write(..) on the released writer. The callback wrote the element before
            // closing the stream, so next() returns it; only the line separator is skipped.
            assertEquals("a", it.next(), "toFile=" + toFile);
            assertFalse(it.hasNext());
            assertEquals("a", toFile ? new String(java.nio.file.Files.readAllBytes(file.toPath()), java.nio.charset.StandardCharsets.UTF_8) : target.toString(),
                    "saved content, toFile=" + toFile);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // #3: java.util.concurrent.Executor contract.
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testExecutorRejectsNullCommandWithNullPointerException() throws Exception {
        assertThrows(NullPointerException.class, () -> StreamBase.executor().execute(null));

        final CountDownLatch ran = new CountDownLatch(1);
        StreamBase.executor().execute(ran::countDown);
        assertTrue(ran.await(10, TimeUnit.SECONDS));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // #6: parallelMerge closes every input when building the final lazy merge fails.
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testParallelMergeClosesEveryInputWhenTheFinalMergeFails() {
        final AtomicInteger[] closed = { new AtomicInteger(), new AtomicInteger(), new AtomicInteger(), new AtomicInteger() };
        final List<Stream<Integer>> inputs = new ArrayList<>();

        for (int i = 0; i < 4; i++) {
            final int k = i;
            inputs.add(Stream.of(i * 10, i * 10 + 1).onClose(closed[k]::incrementAndGet));
        }

        inputs.get(2).close(); // already closed: detected only during traversal
        closed[2].set(0);

        final Stream<Integer> merged = Stream.parallelMerge(inputs, MergeResult.minFirst(), 2);
        final Iterator<Integer> it = merged.iterator();
        assertThrows(IllegalStateException.class, it::hasNext);

        // every other input is closed although the caller only iterated (r160: the last input stayed open)
        assertEquals(1, closed[0].get());
        assertEquals(1, closed[1].get());
        assertEquals(1, closed[3].get());
        merged.close();
        assertEquals(1, closed[3].get());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // #7: array-backed parallel flatMap: a failing worker stops its siblings before it closes the failed mapped stream.
    // ---------------------------------------------------------------------------------------------------------------

    private static IntIterator failingIntIterator() {
        return new IntIterator() {
            @Override
            public boolean hasNext() {
                throw new IllegalStateException("boom");
            }

            @Override
            public int nextInt() {
                throw new NoSuchElementException();
            }
        };
    }

    @Test
    public void testParallelArrayFlatMapStopsSiblingsBeforeSlowCloseOfFailedMappedStream() {
        final AtomicInteger calls = new AtomicInteger();

        // worker 0 starts at element 0, whose mapped stream fails in hasNext() and then takes 1.5 s to close; the other
        // worker maps one element per millisecond.
        final IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> IntStream.of(IntStream.range(0, 20_000).toArray()).parallel(2).flatMap(x -> {
                    if (x == 0) {
                        return IntStream.of(failingIntIterator()).onClose(() -> sleep(1500));
                    }

                    calls.incrementAndGet();
                    sleep(1);
                    return IntStream.empty();
                }).toArray());

        assertEquals("boom", e.getMessage());
        assertTrue(calls.get() < 200, "sibling kept mapping during the slow close: " + calls.get());

        final AtomicInteger objCalls = new AtomicInteger();
        final Integer[] source = new Integer[20_000];
        Arrays.setAll(source, i -> i);

        assertThrows(IllegalStateException.class, () -> Stream.of(source).parallel(2).flatMap(x -> {
            if (x == 0) {
                return Stream.of(new Iterator<Integer>() {
                    @Override
                    public boolean hasNext() {
                        throw new IllegalStateException("boom");
                    }

                    @Override
                    public Integer next() {
                        throw new NoSuchElementException();
                    }
                }).onClose(() -> sleep(1500));
            }

            objCalls.incrementAndGet();
            sleep(1);
            return Stream.<Integer> empty();
        }).toList());

        assertTrue(objCalls.get() < 200, "sibling kept mapping during the slow close: " + objCalls.get());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // #8: primitive array iterators release their array also on an already exhausted toArray()/toList().
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testPrimitiveArrayIteratorReleasesArrayWhenExhausted() throws Exception {
        final IntIteratorEx a = IntIteratorEx.of(new int[] { 1, 2 }, 0, 2);
        a.nextInt();
        a.nextInt();
        assertArrayEquals(new int[0], a.toArray());
        assertNull(arrField(a).get(a));

        final IntIteratorEx b = IntIteratorEx.of(new int[] { 1 }, 0, 1);
        b.nextInt();
        assertEquals(new IntList(), b.toList());
        assertNull(arrField(b).get(b));

        final ByteIteratorEx c = ByteIteratorEx.of(new byte[] { 1 }, 0, 1);
        c.nextByte();
        assertEquals(0, c.toArray().length);
        assertNull(arrField(c).get(c));

        final DoubleIteratorEx d = DoubleIteratorEx.of(new double[] { 1 }, 0, 1);
        d.nextDouble();
        assertTrue(d.toList().isEmpty());
        assertNull(arrField(d).get(d));
    }

    private static Field arrField(final Object iterator) throws NoSuchFieldException {
        final Field f = iterator.getClass().getDeclaredField("arr");
        f.setAccessible(true);
        return f;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Older review leftovers (#8 of 2026-11-25): parallelMerge worker interrupt wrapping, primitive ring setup failure.
    // ---------------------------------------------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> RuntimeException sneakyThrow(final Throwable t) throws E {
        throw (E) t;
    }

    @Test
    public void testParallelMergeWrapsWorkerInterruptedException() {
        final List<Stream<Integer>> inputs = new ArrayList<>();
        inputs.add(Stream.of(new Iterator<Integer>() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public Integer next() {
                throw sneakyThrow(new InterruptedException("worker interrupted"));
            }
        }));

        for (int i = 1; i < 4; i++) {
            inputs.add(Stream.of(i, i + 10));
        }

        final Throwable thrown = assertThrows(Throwable.class, () -> Stream.parallelMerge(inputs, MergeResult.<Integer> minFirst(), 2).toList());

        Throwable cause = thrown;

        while (cause != null && !(cause instanceof InterruptedException)) {
            cause = cause.getCause();
        }

        assertNotNull(cause, "InterruptedException in the cause chain");
        assertFalse(thrown instanceof InterruptedException, "wrapped, not rethrown as is");
        // the worker's interrupt is not transferred to the consumer thread
        assertFalse(Thread.interrupted(), "consumer thread interrupted");
    }

    @Test
    public void testPrimitiveRingStartFailureLeavesAClosedEmptyRing() {
        assertTimeoutPreemptively(Duration.ofSeconds(30), () -> {
            final AsyncExecutor rejecting = new AsyncExecutor(command -> {
                throw new RejectedExecutionException("rejected for test");
            });

            final IntStream s = ParallelPrimitiveBuffer.concatInt(Arrays.asList(IntIterator.of(1, 2), IntIterator.of(3, 4)), false, rejecting);
            final IntIterator it = s.iterator();

            assertEquals("rejected for test", assertThrows(RejectedExecutionException.class, it::hasNext).getMessage());
            // closed and empty afterwards: no hang, no second failure
            assertFalse(it.hasNext());
            s.close();
        });
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Hardening: maxWait(..) followed by .parallel(..): close() must not wait while a worker holds the iterator (here in
    // a slow supplierForDefaultValue).
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testCloseDoesNotWaitForWorkerInsideParallelMaxWait() {
        assertTimeoutPreemptively(Duration.ofSeconds(60), () -> {
            final CountDownLatch release = new CountDownLatch(1);

            try {
                final Stream<Integer> s = Stream.of(slowSource(release)).maxWait(com.landawn.abacus.util.Duration.ofMillis(50), () -> {
                    sleep(3000);
                    return -1;
                }).parallel(2).map(x -> x);
                final Iterator<Integer> it = s.iterator();
                assertEquals(Integer.valueOf(0), it.next());
                sleep(300); // a worker is now inside the slow default-value supplier

                final long t0 = System.nanoTime();
                s.close();
                final long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
                assertTrue(millis < 1500, "close() took " + millis + " ms");
            } finally {
                release.countDown();
            }

            // the plain case: a worker waiting (in poll slices) for the slow source
            final CountDownLatch release2 = new CountDownLatch(1);

            try {
                final Stream<Integer> s = Stream.of(slowSource(release2)).maxWait(com.landawn.abacus.util.Duration.ofSeconds(5), -1).parallel(2).map(x -> x);
                final Iterator<Integer> it = s.iterator();
                assertEquals(Integer.valueOf(0), it.next());
                sleep(300);

                final long t0 = System.nanoTime();
                s.close();
                final long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
                assertTrue(millis < 1500, "close() took " + millis + " ms");
            } finally {
                release2.countDown();
            }
        });
    }
}
