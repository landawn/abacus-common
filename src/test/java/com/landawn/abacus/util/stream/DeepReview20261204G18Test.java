package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.UncheckedInterruptedException;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.MutableBoolean;

/**
 * Deep review 2026-12-04, group G18 (StreamBase).
 */
public class DeepReview20261204G18Test extends TestBase {

    private static void assertClosedStream(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s) {
        final IllegalStateException e = assertThrows(IllegalStateException.class, s::sequential);
        assertEquals("This stream is already closed.", e.getMessage());
        assertThrows(IllegalStateException.class, () -> s.onClose(() -> {
        }));
    }

    // ---- close() of a stream on which nothing was ever registered (one-CAS path) ----

    @Test
    public void testClose_streamWithoutHandlersIsClosedOnceAndStaysClosed() {
        final Stream<Integer> s = Stream.of(1, 2, 3);
        s.close();
        assertTrue(((StreamBase<?, ?, ?, ?, ?, ?, ?, ?>) s).isClosed());
        assertClosedStream(s);

        s.close(); // idempotent
        assertClosedStream(s);

        final IntStream is = IntStream.of(1, 2, 3);
        is.close();
        is.close();
        assertClosedStream(is);
    }

    @Test
    public void testClose_parallelStreamWithoutHandlersAndWithoutView() {
        final Stream<Integer> p = Stream.of(1, 2, 3).parallel(2);
        // parallel(..) derives a stream that holds a handler for its parent, so build one with no handler at all too.
        final Stream<Integer> bare = new ParallelArrayStream<>(new Integer[] { 1, 2, 3 }, 0, 3, false, null, 2, BaseStream.SplitStrategy.ITERATOR,
                StreamBase.DEFAULT_ASYNC_EXECUTOR, false, null);

        p.close();
        bare.close();
        assertClosedStream(p);
        assertClosedStream(bare);
    }

    @Test
    public void testClose_parallelStreamClosesItsCachedSequentialView() {
        final AtomicInteger viewClosed = new AtomicInteger();
        final Stream<Integer> bare = new ParallelArrayStream<>(new Integer[] { 1, 2, 3 }, 0, 3, false, null, 2, BaseStream.SplitStrategy.ITERATOR,
                StreamBase.DEFAULT_ASYNC_EXECUTOR, false, null);
        final Stream<Integer> view = bare.sequential();
        view.onClose(viewClosed::incrementAndGet);

        bare.close();

        assertEquals(1, viewClosed.get());
        assertClosedStream(view);
        assertClosedStream(bare);
    }

    @Test
    public void testClose_concurrentClosesOfStreamsWithoutHandlers() throws Exception {
        final int threadNum = 4;
        final List<Stream<Integer>> streams = new ArrayList<>();

        for (int i = 0; i < 1000; i++) {
            streams.add(Stream.of(i));
        }

        final CountDownLatch start = new CountDownLatch(1);
        final AtomicReference<Throwable> failure = new AtomicReference<>();
        final List<Thread> threads = new ArrayList<>();

        for (int t = 0; t < threadNum; t++) {
            final Thread thread = new Thread(() -> {
                try {
                    start.await();

                    for (final Stream<Integer> s : streams) {
                        s.close();
                    }
                } catch (final Throwable e) {
                    failure.compareAndSet(null, e);
                }
            });

            threads.add(thread);
            thread.start();
        }

        start.countDown();

        for (final Thread thread : threads) {
            thread.join(30_000);
            assertFalse(thread.isAlive());
        }

        assertEquals(null, failure.get());

        for (final Stream<Integer> s : streams) {
            assertTrue(((StreamBase<?, ?, ?, ?, ?, ?, ?, ?>) s).isClosed());
        }
    }

    @Test
    public void testClose_handlerRegisteredLaterStillRuns() {
        final AtomicInteger closed = new AtomicInteger();
        final Stream<Integer> s = Stream.of(1, 2, 3);
        assertSame(s, s.onClose(closed::incrementAndGet));

        s.close();
        s.close();

        assertEquals(1, closed.get());
        assertClosedStream(s);
    }

    @Test
    public void testFlatMap_childStreamsWithoutHandlersAreClosed() {
        final List<Stream<Integer>> children = new ArrayList<>();

        final List<Integer> result = Stream.of(1, 2, 3).flatMap(i -> {
            final Stream<Integer> child = Stream.of(i, i * 10);
            children.add(child);
            return child;
        }).toList();

        assertEquals(List.of(1, 10, 2, 20, 3, 30), result);
        assertEquals(3, children.size());

        for (final Stream<Integer> child : children) {
            assertClosedStream(child);
        }

        final List<IntStream> intChildren = new ArrayList<>();
        assertEquals(66, IntStream.of(1, 2, 3).flatMap(i -> {
            final IntStream child = IntStream.of(i, i * 10);
            intChildren.add(child);
            return child;
        }).sum());

        for (final IntStream child : intChildren) {
            assertClosedStream(child);
        }
    }

    // ---- a sneaky checked exception from a callback of a parallel / buffered intermediate stage ----

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> RuntimeException sneakyThrow(final Throwable t) throws E {
        throw (E) t;
    }

    private static Integer failAt50(final Integer x, final Throwable failure) {
        if (x == 50) {
            throw sneakyThrow(failure);
        }

        return x;
    }

    private static Integer[] hundred() {
        final Integer[] a = new Integer[100];

        for (int i = 0; i < a.length; i++) {
            a[i] = i;
        }

        return a;
    }

    @Test
    public void testParallelIntermediateStage_sneakyCheckedExceptionIsRethrownAsItIs() {
        final IOException failure = new IOException("io");
        final Integer[] a = hundred();

        assertSame(failure, assertThrows(IOException.class, () -> Stream.of(a).parallel(4).map(x -> failAt50(x, failure)).toList()));
        assertSame(failure,
                assertThrows(IOException.class, () -> Stream.of(Arrays.asList(a).iterator()).parallel(4).filter(x -> failAt50(x, failure) >= 0).toList()));
        assertSame(failure, assertThrows(IOException.class, () -> Stream.of(a).map(x -> failAt50(x, failure)).buffered(8).toList()));
        assertSame(failure, assertThrows(IOException.class, () -> IntStream.range(0, 100).parallel(4).map(x -> failAt50(x, failure)).toArray()));
        assertSame(failure, assertThrows(IOException.class, () -> Stream.of(a).parallel(4).mapToInt(x -> failAt50(x, failure)).toArray()));

        // As the sequential stage and the parallel terminal operations do.
        assertSame(failure, assertThrows(IOException.class, () -> Stream.of(a).map(x -> failAt50(x, failure)).toList()));
        assertSame(failure, assertThrows(IOException.class, () -> Stream.of(a).parallel(4).forEach(x -> failAt50(x, failure))));
    }

    @Test
    public void testParallelIntermediateStage_uncheckedFailuresUnchanged() {
        final Integer[] a = hundred();
        final IllegalStateException ise = new IllegalStateException("ise");
        final AssertionError error = new AssertionError("ae");

        assertSame(ise, assertThrows(IllegalStateException.class, () -> Stream.of(a).parallel(4).map(x -> failAt50(x, ise)).toList()));
        assertSame(error, assertThrows(AssertionError.class, () -> Stream.of(a).parallel(4).map(x -> failAt50(x, error)).toList()));
    }

    @Test
    public void testSetStopFlagAndThrowException_shapes() {
        final MutableBoolean onGoing = MutableBoolean.of(true);
        final Holder<Throwable> holder = Holder.of(null);

        final IOException io = new IOException("io");
        holder.setValue(io);
        assertSame(io, assertThrows(IOException.class, () -> StreamBase.setStopFlagAndThrowException(holder, onGoing)));
        assertFalse(onGoing.value());
        assertEquals(null, holder.value());

        final IllegalArgumentException iae = new IllegalArgumentException("iae");
        holder.setValue(iae);
        assertSame(iae, assertThrows(IllegalArgumentException.class, () -> StreamBase.setStopFlagAndThrowException(holder, onGoing)));

        // A worker's interrupt, recorded wrapped: converted, and this thread is not interrupted.
        holder.setValue(new ExecutionException(new InterruptedException("worker interrupted")));
        assertThrows(UncheckedInterruptedException.class, () -> StreamBase.setStopFlagAndThrowException(holder, onGoing));
        assertFalse(Thread.currentThread().isInterrupted());

        // The reader's own interrupt: converted, and the interrupt status is restored.
        holder.setValue(new InterruptedException("interrupted"));
        try {
            assertThrows(UncheckedInterruptedException.class, () -> StreamBase.setStopFlagAndThrowException(holder, onGoing));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted(); // clear it for the next tests
        }
    }

    @Test
    public void testClose_derivedStreamOfHandlerlessSourceClosesTheSource() {
        final Stream<Integer> source = Stream.of(1, 2, 3);
        final Stream<Integer> mapped = source.map(i -> i + 1);

        assertEquals(List.of(2, 3, 4), mapped.toList());

        assertClosedStream(mapped);
        assertClosedStream(source);
    }
}
