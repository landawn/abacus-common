package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.ref.WeakReference;
import java.util.AbstractCollection;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.IntUnaryOperator;
import java.util.function.Supplier;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.ContinuableFuture;
import com.landawn.abacus.util.InternalUtil;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.ObjIterator;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;
import com.landawn.abacus.util.u.OptionalByte;
import com.landawn.abacus.util.u.OptionalChar;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalFloat;
import com.landawn.abacus.util.u.OptionalLong;
import com.landawn.abacus.util.u.OptionalShort;

/**
 * Coverage for the 2026-11-27 util.stream round (review gaps F3): SpinedBuffer iterators at every chunk boundary,
 * addSubscriber/takeWhileAddSubscriber after lost queue delivery, parallelConcat source closing (also with workers run
 * inline by the executor), and the parallel Byte/Char/Short/Long/Float/Double
 * stream variants of the takeWhile, map, dropWhile, reduce/find and zipWith changes (array-backed with both split
 * strategies, and iterator-backed). Also the follow-up fixes: deferred-stream close, a parallel close() waiting for an
 * in-flight close of its sequential view, ring workers run inline after a re-entrant close, self-joins through
 * sequential(), and the typed parallel zip workers of all 7 primitive types.
 */
public class StreamDeepReviewCoverageTest extends TestBase {

    private static final long[] ADVANCES = { -1, 0, 1, 2, 3, 4, 5, 7, 8, 9, 12, 16, 17, 28, 40, 41, Long.MAX_VALUE };

    private static int startAfter(final int size, final int consumed, final long n) {
        return (int) Math.min(size, consumed + Math.max(0L, Math.min(n, size)));
    }

    // ---------------------------------------------------------------- SpinedBuffer

    @Test
    public void testSpinedBufferIteratorsAdvanceCountAndToArrayAtEveryChunkBoundary() {
        for (int size = 0; size <= 40; size++) {
            final SpinedBuffer<Integer> objBuf = new SpinedBuffer<>(4);
            final SpinedBuffer.OfInt intBuf = new SpinedBuffer.OfInt(4);
            final SpinedBuffer.OfLong longBuf = new SpinedBuffer.OfLong(4);
            final SpinedBuffer.OfDouble doubleBuf = new SpinedBuffer.OfDouble(4);

            for (int i = 0; i < size; i++) {
                objBuf.accept(i);
                intBuf.accept(i);
                longBuf.accept(i);
                doubleBuf.accept(i);
            }

            for (int consumed = 0; consumed <= size; consumed++) {
                for (final long n : ADVANCES) {
                    final int start = startAfter(size, consumed, n);
                    final String what = "size=" + size + ", consumed=" + consumed + ", advance=" + n;
                    final int[] expected = java.util.stream.IntStream.range(start, size).toArray();

                    final ObjIteratorEx<Integer> objIt = objBuf.iterator();
                    final IntIteratorEx intIt = intBuf.iterator();
                    final LongIteratorEx longIt = longBuf.iterator();
                    final DoubleIteratorEx doubleIt = doubleBuf.iterator();

                    for (int k = 0; k < consumed; k++) {
                        assertEquals(k, objIt.next(), what);
                        assertEquals(k, intIt.nextInt(), what);
                        assertEquals(k, longIt.nextLong(), what);
                        assertEquals(k, doubleIt.nextDouble(), what);
                    }

                    objIt.advance(n);
                    intIt.advance(n);
                    longIt.advance(n);
                    doubleIt.advance(n);

                    if (n % 2 == 0) {
                        assertEquals(java.util.stream.IntStream.of(expected).boxed().toList(), objIt.toList(), what);
                        assertArrayEquals(expected, intIt.toArray(), what);
                        assertArrayEquals(java.util.stream.IntStream.of(expected).asLongStream().toArray(), longIt.toArray(), what);
                        assertArrayEquals(java.util.stream.IntStream.of(expected).asDoubleStream().toArray(), doubleIt.toArray(), what);
                    } else {
                        assertEquals(expected.length, objIt.count(), what);
                        assertEquals(expected.length, intIt.count(), what);
                        assertEquals(expected.length, longIt.count(), what);
                        assertEquals(expected.length, doubleIt.count(), what);
                    }

                    assertFalse(objIt.hasNext(), what);
                    assertFalse(intIt.hasNext(), what);
                    assertFalse(longIt.hasNext(), what);
                    assertFalse(doubleIt.hasNext(), what);
                }
            }

            // SpinedBuffer.toArray(T[]) with an undersized, exact and oversized array (single- and multi-chunk buffers)
            final Integer[] all = java.util.stream.IntStream.range(0, size).boxed().toArray(Integer[]::new);
            assertArrayEquals(all, objBuf.toArray());

            if (size > 0) {
                final Integer[] undersized = new Integer[size - 1];
                final Integer[] grown = objBuf.toArray(undersized);
                assertTrue(grown != undersized && grown.getClass() == Integer[].class);
                assertArrayEquals(all, grown);
            }

            final Integer[] exact = new Integer[size];
            assertSame(exact, objBuf.toArray(exact));
            assertArrayEquals(all, exact);

            final Integer[] oversized = new Integer[size + 2];
            Arrays.fill(oversized, -1);
            assertSame(oversized, objBuf.toArray(oversized));
            assertArrayEquals(all, Arrays.copyOf(oversized, size));
            assertNull(oversized[size]);
            assertEquals(-1, oversized[size + 1]);
        }
    }

    // ---------------------------------------------------------------- addSubscriber / parallelConcat

    // After an element could not be offered to a subscriber that fell behind, the subscriber gets the one-time
    // IllegalStateException and then no further elements: it does not read the rest of the source directly after the main
    // stream has finished early (r156 did, skipping the lost elements).
    @Test
    public void testAddSubscriberStopsAfterLostQueueDelivery() throws Exception {
        final ExecutorService executor = Executors.newSingleThreadExecutor();

        try {
            final List<Integer> beforeSignal = Collections.synchronizedList(new ArrayList<>());
            final List<Integer> afterSignal = Collections.synchronizedList(new ArrayList<>());
            final AtomicReference<Throwable> signal = new AtomicReference<>();

            final List<Integer> main = Stream.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10).addSubscriber(s -> {
                Thread.sleep(300); // fall behind: the second element cannot be offered within 1 ms
                final Iterator<Integer> it = s.iterator();

                try {
                    while (it.hasNext()) {
                        beforeSignal.add(it.next());
                    }
                } catch (final IllegalStateException e) {
                    signal.set(e);
                }

                while (it.hasNext()) {
                    afterSignal.add(it.next());
                }
            }, 1, 1, executor).limit(3).toList();

            assertEquals(Arrays.asList(1, 2, 3), main);
            assertNotNull(signal.get());
            assertTrue(signal.get().getMessage().startsWith("Failed to add element to the queue"), signal.get().getMessage());
            // The signal comes first; afterwards the subscriber gets the element that was queued before the failure (1) and
            // nothing else - r156 went on with 4..10 from the source, which the main stream (limit(3)) never consumed.
            assertEquals(Collections.emptyList(), beforeSignal);
            assertEquals(Collections.singletonList(1), afterSignal);
        } finally {
            executor.shutdownNow();
        }
    }

    // takeWhileAddSubscriber: when the first element that fails the predicate cannot be handed to the subscriber (here the
    // offer is interrupted), the subscriber gets the one-time IllegalStateException and then no further elements (r156: it
    // went on reading the rest of the source directly, after the lost element).
    @Test
    public void testTakeWhileAddSubscriberStopsAfterLostQueueDelivery() throws Exception {
        final ExecutorService executor = Executors.newSingleThreadExecutor();

        try {
            final List<Integer> beforeSignal = Collections.synchronizedList(new ArrayList<>());
            final List<Integer> afterSignal = Collections.synchronizedList(new ArrayList<>());
            final AtomicReference<Throwable> signal = new AtomicReference<>();
            final AtomicReference<List<Integer>> mainResult = new AtomicReference<>();
            final CountDownLatch subscriberDone = new CountDownLatch(1);

            final Thread mainThread = new Thread(() -> {
                try {
                    mainResult.set(Stream.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10).takeWhileAddSubscriber(x -> {
                        if (x >= 3) {
                            Thread.currentThread().interrupt(); // makes the offer of 3 to the subscriber queue fail
                            return false;
                        }

                        return true;
                    }, s -> {
                        try {
                            final Iterator<Integer> it = s.iterator();

                            try {
                                while (it.hasNext()) {
                                    beforeSignal.add(it.next());
                                }
                            } catch (final IllegalStateException e) {
                                signal.set(e);
                            }

                            while (it.hasNext()) {
                                afterSignal.add(it.next());
                            }
                        } finally {
                            subscriberDone.countDown();
                        }
                    }, executor).toList());
                } catch (final RuntimeException e) {
                    // closing the main stream waits for the subscriber, which the pending interrupt cuts short
                } finally {
                    Thread.interrupted();
                }
            });

            mainThread.start();
            mainThread.join(TimeUnit.SECONDS.toMillis(10));
            assertTrue(subscriberDone.await(10, TimeUnit.SECONDS));

            assertNotNull(signal.get());
            assertTrue(signal.get().getMessage().startsWith("Failed to add element to the queue"), signal.get().getMessage());
            assertEquals(Collections.emptyList(), beforeSignal);
            assertEquals(Collections.emptyList(), afterSignal);
            assertTrue(mainResult.get() == null || mainResult.get().equals(Arrays.asList(1, 2)), String.valueOf(mainResult.get()));
        } finally {
            executor.shutdownNow();
        }
    }

    // parallelConcat on an executor that runs its workers on the calling thread (here Runnable::run): the consumer reads the
    // sources itself for those inline workers, so every element is delivered, and closing part-way stops it.
    @Test
    public void testParallelConcatOnInlineExecutorDeliversEveryElementAndStopsOnClose() {
        final AsyncExecutor inline = new AsyncExecutor(Runnable::run);
        final List<Iterator<Integer>> sources = Arrays.asList(java.util.stream.IntStream.range(0, 50).boxed().iterator(),
                java.util.stream.IntStream.range(100, 150).boxed().iterator());
        final List<Integer> all = new ArrayList<>(Stream.parallelConcatIterators(sources, 2, false, inline).toList());
        Collections.sort(all);
        assertEquals(java.util.stream.IntStream.concat(java.util.stream.IntStream.range(0, 50), java.util.stream.IntStream.range(100, 150)).boxed().toList(),
                all);

        final Stream<Integer> partly = Stream.parallelConcatIterators(Arrays.asList(java.util.stream.IntStream.range(0, 50).boxed().iterator()), 2, false,
                inline);
        final Iterator<Integer> it = partly.iterator();
        assertEquals(0, it.next());
        partly.close();
        assertFalse(it.hasNext());
    }

    // Closing a buffered stream whose workers ran inline releases the source the consumer was reading for them (review
    // 2026-11-27: BufferedIterator.closeResource() now finishes the inline workers; r156 kept the source reachable).
    @Test
    @Tag("slow-test")
    public void testParallelConcatOnInlineExecutorReleasesTheSourceOnClose() {
        final WeakReference<Iterator<Integer>>[] sourceRef = newSourceRef();
        final Stream<Integer> partly = inlineConcatOverPrivateSource(sourceRef);
        final Iterator<Integer> it = partly.iterator();
        assertEquals(0, it.next());
        partly.close();

        assertTrue(awaitCleared(sourceRef[0]), "the source read for the inline workers is still reachable after close()");
        assertFalse(it.hasNext());
    }

    @SuppressWarnings("unchecked")
    private static WeakReference<Iterator<Integer>>[] newSourceRef() {
        return new WeakReference[1];
    }

    // Built in a separate frame so that only the returned stream references the source iterator.
    private static Stream<Integer> inlineConcatOverPrivateSource(final WeakReference<Iterator<Integer>>[] sourceRef) {
        final Iterator<Integer> source = java.util.stream.IntStream.range(0, 50).boxed().iterator();
        sourceRef[0] = new WeakReference<>(source);
        return Stream.parallelConcatIterators(new ArrayList<>(Collections.singletonList(source)), 2, false, new AsyncExecutor(Runnable::run));
    }

    private static boolean awaitCleared(final WeakReference<?> ref) {
        for (int i = 0; i < 50 && ref.get() != null; i++) {
            System.gc();

            try {
                Thread.sleep(10);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }

        return ref.get() == null;
    }

    // Every source of parallelConcat is closed exactly once, whether the result is drained or closed part-way.
    @Test
    public void testParallelConcatClosesEachSourceExactlyOnce() {
        for (int rep = 0; rep < 20; rep++) {
            final AtomicInteger[] closed = { new AtomicInteger(), new AtomicInteger(), new AtomicInteger() };
            final List<Stream<Integer>> sources = new ArrayList<>();

            for (int i = 0; i < closed.length; i++) {
                final int base = i * 100;
                sources.add(Stream.of(java.util.stream.IntStream.range(base, base + 50).boxed().iterator()).onClose(closed[i]::incrementAndGet));
            }

            final Stream<Integer> concatenated = Stream.parallelConcat(sources, 2);

            if (rep % 2 == 0) {
                assertEquals(150, concatenated.toList().size());
            } else {
                final Iterator<Integer> it = concatenated.iterator();
                it.next();
                concatenated.close();
            }

            concatenated.close();

            for (final AtomicInteger c : closed) {
                assertEquals(1, c.get(), "rep=" + rep);
            }
        }
    }

    // ---------------------------------------------------------------- default pool futures

    // InternalUtil.newContinuableFuture: rejects null arguments and runs continuations on the executor it was given.
    @Test
    public void testInternalUtilNewContinuableFutureRunsContinuationsOnTheGivenExecutor() throws Exception {
        final ExecutorService continuationExecutor = Executors.newSingleThreadExecutor(r -> new Thread(r, "continuation-executor"));

        try {
            final java.util.concurrent.FutureTask<Integer> done = new java.util.concurrent.FutureTask<>(() -> 41);
            done.run();

            assertThrows(IllegalArgumentException.class, () -> InternalUtil.newContinuableFuture(null, continuationExecutor));
            assertThrows(IllegalArgumentException.class, () -> InternalUtil.newContinuableFuture(done, null));

            final ContinuableFuture<Integer> future = InternalUtil.newContinuableFuture(done, continuationExecutor);
            assertEquals(41, future.get());
            assertEquals("continuation-executor", future.thenCallAsync(v -> Thread.currentThread().getName()).get(5, TimeUnit.SECONDS));
            assertEquals(42, future.thenCallAsync(v -> v + 1).get(5, TimeUnit.SECONDS));
        } finally {
            continuationExecutor.shutdownNow();
        }
    }

    // A default-pool task cancelled while still queued releases its slot in the active-thread count exactly once: at the
    // cancel, not again when the pool later dequeues and skips it, and not again on a second cancel.
    @Test
    public void testDefaultPoolTaskCancelledWhileQueuedReleasesItsReservationOnce() throws Exception {
        final java.lang.reflect.Field activeField = StreamBase.class.getDeclaredField("ACTIVE_THREAD_NUM");
        activeField.setAccessible(true);
        final AtomicInteger active = (AtomicInteger) activeField.get(null);

        final long settleDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (active.get() > 0 && System.nanoTime() < settleDeadline) {
            Thread.sleep(10);
        }
        assertEquals(0, active.get(), "earlier default-pool tasks did not finish");

        final Class<?> trackedClass = Class.forName(StreamBase.class.getName() + "$TrackedDefaultFuture");
        final java.lang.reflect.Constructor<?> ctor = trackedClass.getDeclaredConstructor(java.util.concurrent.FutureTask.class);
        ctor.setAccessible(true);

        final AtomicBoolean ran = new AtomicBoolean();
        active.incrementAndGet(); // the reservation the submitting code takes
        final Object tracked = ctor.newInstance(new java.util.concurrent.FutureTask<>(() -> {
            ran.set(true);
            return 1;
        }));

        assertTrue(((java.util.concurrent.Future<?>) tracked).cancel(false));
        assertEquals(0, active.get());

        ((Runnable) tracked).run(); // the pool dequeues the cancelled task later
        assertFalse(ran.get());
        assertEquals(0, active.get());

        assertFalse(((java.util.concurrent.Future<?>) tracked).cancel(false));
        assertEquals(0, active.get());
    }

    // ---------------------------------------------------------------- sibling parity (review 2026-11-27, B9-B15)

    // B9: Int/Long/DoubleStream.transformViaJdkStream(transfer, true) and EntryStream.transformViaStream(transfer, true):
    // closing the result before it is traversed closes this stream without calling transfer, also when this stream was
    // closed first (r156: called transfer, which then threw IllegalStateException); traversal still applies it.
    @Test
    public void testDeferredJdkTransformsDoNotRunTransferOnCloseBeforeTraversal() {
        final AtomicBoolean transferred = new AtomicBoolean();
        final AtomicInteger upstreamClosed = new AtomicInteger();

        final IntStream ints = IntStream.of(1, 2, 3).onClose(upstreamClosed::incrementAndGet);
        final IntStream intResult = ints.transformViaJdkStream(js -> {
            transferred.set(true);
            return js.map(x -> x * 2);
        }, true);
        ints.close();
        intResult.close();

        final LongStream longs = LongStream.of(1L).onClose(upstreamClosed::incrementAndGet);
        final LongStream longResult = longs.transformViaJdkStream(js -> {
            transferred.set(true);
            return js;
        }, true);
        longResult.close();

        final DoubleStream doubles = DoubleStream.of(1d).onClose(upstreamClosed::incrementAndGet);
        final DoubleStream doubleResult = doubles.transformViaJdkStream(js -> {
            transferred.set(true);
            return js;
        }, true);
        doubleResult.close();

        final EntryStream<String, Integer> entries = EntryStream.of(Collections.singletonMap("k", 1)).onClose(upstreamClosed::incrementAndGet);
        final EntryStream<String, Integer> entryResult = entries.transformViaStream(es -> {
            transferred.set(true);
            return es;
        }, true);
        entryResult.close();

        assertFalse(transferred.get());
        assertEquals(4, upstreamClosed.get());

        assertArrayEquals(new int[] { 3, 6 }, IntStream.of(1, 2).transformViaJdkStream(js -> js.map(x -> x * 3), true).toArray());
        assertArrayEquals(new long[] { 2L }, LongStream.of(1L).transformViaJdkStream(js -> js.map(x -> x * 2), true).toArray());
        assertArrayEquals(new double[] { 0.5 }, DoubleStream.of(1d).transformViaJdkStream(js -> js.map(x -> x / 2), true).toArray());
        assertEquals(Collections.singletonList(new java.util.AbstractMap.SimpleImmutableEntry<>("k", 2)),
                EntryStream.of(Collections.singletonMap("k", 2)).transformViaStream(es -> es, true).toList());

        // EntryStream keeps the JDBC row gates of this stream (r156 closed it through a raw this::close)
        final StreamBase.JdbcRowClose row = new StreamBase.JdbcRowClose(() -> {
        });
        final EntryStream<String, Integer> withRow = EntryStream.of(Stream.of(new java.util.AbstractMap.SimpleImmutableEntry<>("a", 1)).onClose(row));
        final EntryStream<String, Integer> transformed = withRow.transformViaStream(es -> es, true);
        assertNotNull(transformed.jdbcRows());
        transformed.close();
    }

    // B10: the array-backed flatmap / flatmapToObj / appendIfEmpty stages stop an iterator obtained before close() (the r153
    // I4d rule, as the iterator-backed stages); r156 kept mapping and emitting after close().
    @Test
    public void testArrayFlatmapAndAppendIfEmptyStopAfterClose() {
        final IntStream flat = IntStream.of(new int[] { 1, 2 }).flatmap(x -> Arrays.asList(x, x, x));
        final com.landawn.abacus.util.IntIterator flatIt = flat.iterator();
        assertEquals(1, flatIt.nextInt());
        flat.close();
        assertFalse(flatIt.hasNext());

        final Stream<Integer> flatObj = IntStream.of(new int[] { 1, 2 }).flatmapToObj(x -> Arrays.asList(x, x, x));
        final Iterator<Integer> flatObjIt = flatObj.iterator();
        assertEquals(1, flatObjIt.next());
        flatObj.close();
        assertFalse(flatObjIt.hasNext());

        final IntStream appended = IntStream.of(new int[0]).appendIfEmpty(() -> IntStream.of(1, 2, 3));
        final com.landawn.abacus.util.IntIterator appendedIt = appended.iterator();
        assertEquals(1, appendedIt.nextInt());
        appended.close();
        assertFalse(appendedIt.hasNext());

        // the mapper closing the stream stops it too, and the other types share the same code
        final AtomicReference<ByteStream> self = new AtomicReference<>();
        final ByteStream closesItself = ByteStream.of(new byte[] { 1, 2 }).flatmap(x -> {
            self.get().close();
            return Arrays.asList(x, x);
        });
        self.set(closesItself);
        assertFalse(closesItself.iterator().hasNext());

        assertArrayEquals(new int[] { 1, 1, 2, 2 }, IntStream.of(new int[] { 1, 2 }).flatmap(x -> Arrays.asList(x, x)).toArray());
        assertArrayEquals(new double[] { 1d, 1d }, DoubleStream.of(new double[] { 1d }).flatmap(x -> Arrays.asList(x, x)).toArray());
        assertEquals(Arrays.asList("a1", "a1"), CharStream.of(new char[] { '1' }).flatmapToObj(c -> Arrays.asList("a" + c, "a" + c)).toList());
        assertArrayEquals(new long[] { 5L }, LongStream.of(new long[0]).appendIfEmpty(() -> LongStream.of(5L)).toArray());
    }

    // B11: flatMapArrayToObj on a parallel primitive stream that runs sequentially (here: one element) reads the arrays in
    // place and stops after close(), as flatMapArray does (r156: one stream per element, finished the current array).
    @Test
    public void testParallelFlatMapArrayToObjSequentialPathStopsAfterClose() {
        final Stream<String> s = IntStream.of(new int[] { 1 }).parallel(2).flatMapArrayToObj(x -> new String[] { "a" + x, "b" + x, "c" + x });
        assertTrue(s.isParallel());
        final Iterator<String> it = s.iterator();
        assertEquals("a1", it.next());
        s.close();
        assertFalse(it.hasNext());

        final Stream<Long> iterSource = LongStream.of(com.landawn.abacus.util.LongIterator.of(7L)).parallel(1).flatMapArrayToObj(x -> new Long[] { x, x });
        assertEquals(Arrays.asList(7L, 7L), iterSource.toList());

        final List<Integer> multi = new ArrayList<>(IntStream.of(new int[] { 1, 2, 3 }).parallel(2).flatMapArrayToObj(x -> new Integer[] { x, -x }).toList());
        Collections.sort(multi);
        assertEquals(Arrays.asList(-3, -2, -1, 1, 2, 3), multi);
    }

    // B12: the object ParallelIteratorStream.dropWhile does not hold the source iterator's monitor while the predicate runs
    // (r156 held it); the dropped prefix is unchanged.
    @Test
    public void testParallelObjectDropWhilePredicateRunsOutsideTheSourceMonitor() throws Exception {
        final ObjIteratorEx<Integer> source = new ObjIteratorEx<>() {
            private int i = 0;

            @Override
            public boolean hasNext() {
                return i < 6;
            }

            @Override
            public Integer next() {
                return ++i;
            }
        };
        final CountDownLatch inPredicate = new CountDownLatch(1);
        final CountDownLatch acquired = new CountDownLatch(1);
        final ExecutorService verifier = Executors.newSingleThreadExecutor();

        try {
            final java.util.concurrent.Future<?> lockCheck = verifier.submit(() -> {
                if (inPredicate.await(5, TimeUnit.SECONDS)) {
                    synchronized (source) {
                        acquired.countDown();
                    }
                }

                return null;
            });

            final AtomicBoolean monitorFree = new AtomicBoolean();
            final List<Integer> kept = Stream.of(source).parallel(2).dropWhile(x -> {
                if (x == 1) {
                    inPredicate.countDown();

                    try {
                        monitorFree.set(acquired.await(5, TimeUnit.SECONDS));
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }

                return x <= 2;
            }).sorted().toList();

            lockCheck.get(5, TimeUnit.SECONDS);
            assertTrue(monitorFree.get());
            assertEquals(Arrays.asList(3, 4, 5, 6), kept);
        } finally {
            verifier.shutdownNow();
        }

        for (int rep = 0; rep < 5; rep++) {
            assertEquals(java.util.stream.IntStream.range(500, 1000).boxed().toList(),
                    Stream.of(java.util.stream.IntStream.range(0, 1000).boxed().iterator()).parallel(4).dropWhile(x -> x < 500).sorted().toList());
        }
    }

    // B13: ParallelArrayStream.mapFirstOrElse runs as one lazy parallel stage: the first element is mapped by mapperForFirst
    // exactly once, also on a one-thread executor, and nothing is mapped before the terminal operation.
    @Test
    public void testParallelArrayMapFirstOrElseIsOneLazyStage() throws Exception {
        final Integer[] values = new Integer[3000];
        for (int i = 0; i < values.length; i++) {
            values[i] = i;
        }

        final ExecutorService one = Executors.newFixedThreadPool(1);

        try {
            final AtomicInteger mapped = new AtomicInteger();
            final Stream<String> result = Stream.of(values).parallel(2, one).mapFirstOrElse(x -> {
                mapped.incrementAndGet();
                return "F" + x;
            }, x -> {
                mapped.incrementAndGet();
                return "E" + x;
            });
            assertEquals(0, mapped.get());

            final List<String> all = result.toList();
            assertEquals(3000, all.size());
            assertEquals(1, all.stream().filter(x -> x.startsWith("F")).count());
            assertTrue(all.contains("F0"));
            assertEquals(3000, mapped.get());
        } finally {
            one.shutdownNow();
        }
    }

    // B14: takeWhileAddSubscriber / filterWhileAddSubscriber / dropWhileAddSubscriber with an executor that rejects the
    // subscriber task: the rejection reaches the caller and the main stream still closes cleanly (regression check: r156
    // behaves the same).
    @Test
    public void testTakeFilterAndDropWhileAddSubscriberWithRejectingExecutor() {
        final java.util.concurrent.Executor rejecting = command -> {
            throw new java.util.concurrent.RejectedExecutionException("rejected");
        };

        final Stream<Integer> filtered = Stream.of(1, 2, 3).filterWhileAddSubscriber(x -> x > 1, sub -> sub.forEach(x -> {
        }), 1, 1, rejecting);
        assertThrows(java.util.concurrent.RejectedExecutionException.class, filtered::toList);
        filtered.close();

        final Stream<Integer> dropped = Stream.of(1, 2, 3).dropWhileAddSubscriber(x -> x < 2, sub -> sub.forEach(x -> {
        }), 1, 1, rejecting);
        assertThrows(java.util.concurrent.RejectedExecutionException.class, dropped::toList);
        dropped.close();

        // takeWhile: rejected when the take ends (the first non-matching element) ...
        final Stream<Integer> taken = Stream.of(1, 2, 3).takeWhileAddSubscriber(x -> x < 2, sub -> sub.forEach(x -> {
        }), rejecting);
        assertThrows(java.util.concurrent.RejectedExecutionException.class, taken::toList);
        taken.close();

        // ... or by close() when every element matches, also after a short-circuiting terminal operation.
        assertThrows(java.util.concurrent.RejectedExecutionException.class, () -> Stream.of(1, 2, 3).takeWhileAddSubscriber(x -> true, sub -> sub.forEach(x -> {
        }), rejecting).toList());
        assertThrows(java.util.concurrent.RejectedExecutionException.class,
                () -> Stream.of(1, 2, 3).takeWhileAddSubscriber(x -> x < 2, sub -> sub.forEach(x -> {
                }), rejecting).first());

        // A caller that handles the rejection itself can keep using the iterator and close the stream cleanly.
        final Stream<Integer> held = Stream.of(1, 2, 3).takeWhileAddSubscriber(x -> x < 2, sub -> sub.forEach(x -> {
        }), rejecting);
        final Iterator<Integer> it = held.iterator();
        assertEquals(1, it.next());
        assertThrows(java.util.concurrent.RejectedExecutionException.class, it::hasNext);
        assertFalse(it.hasNext());
        held.close();
        held.close();
    }

    // B15: the object parallel map / mapLastOrElse / mapTo* / onEach and ParallelArrayStream.slidingMap stop their workers
    // after a callback failure (the failure is the one thrown) and give unchanged results otherwise.
    @Test
    public void testParallelObjectStageFailuresAndResults() {
        final RuntimeException boom = new RuntimeException("boom");
        final List<Integer> source = java.util.stream.IntStream.range(0, 200).boxed().toList();

        assertSame(boom, assertThrows(RuntimeException.class, () -> Stream.of(source.iterator()).parallel(4).map(x -> {
            if (x == 50) {
                throw boom;
            }
            return x;
        }).toList()));
        assertSame(boom, assertThrows(RuntimeException.class, () -> Stream.of(source.iterator()).parallel(4).mapToInt(x -> {
            if (x == 50) {
                throw boom;
            }
            return x;
        }).toArray()));
        assertSame(boom, assertThrows(RuntimeException.class, () -> Stream.of(source.iterator()).parallel(4).onEach(x -> {
            if (x == 50) {
                throw boom;
            }
        }).toList()));
        assertSame(boom, assertThrows(RuntimeException.class, () -> Stream.of(source.toArray(new Integer[0])).parallel(4).slidingMap(1, true, (a, b) -> {
            if (a == 50) {
                throw boom;
            }
            return a + b;
        }).toList()));

        final List<String> lastOrElse = new ArrayList<>(Stream.of(source.iterator()).parallel(4).mapLastOrElse(x -> "L" + x, x -> "E" + x).toList());
        assertEquals(200, lastOrElse.size());
        assertEquals(1, lastOrElse.stream().filter(x -> x.startsWith("L")).count());
        assertTrue(lastOrElse.contains("L199"));
        assertEquals(19900L, Stream.of(source.iterator()).parallel(4).mapToLong(x -> x).sum());
        assertEquals(199, Stream.of(source.toArray(new Integer[0])).parallel(4).slidingMap(1, true, (a, b) -> a + b).count());
        assertEquals(198, Stream.of(source.toArray(new Integer[0])).parallel(4).slidingMap(1, true, (a, b, c) -> a + b + c).count());
    }

    // ---------------------------------------------------------------- remaining review gaps (2026-11-27)

    // splitAt(Predicate) on an iterator stream with an empty tail: the source's close handlers stay with the outer stream
    // (closing the empty tail runs nothing; closing the outer stream runs them once).
    @Test
    public void testSplitAtPredicateEmptyTailKeepsHandlersOnTheOuterStream() {
        final AtomicInteger sourceClosed = new AtomicInteger();
        final Stream<Stream<Integer>> parts = Stream.of(Arrays.asList(1, 2, 3).iterator()).onClose(sourceClosed::incrementAndGet).splitAt(x -> x > 5);
        final Iterator<Stream<Integer>> it = parts.iterator();
        assertEquals(Arrays.asList(1, 2, 3), it.next().toList());
        final Stream<Integer> tail = it.next();
        assertEquals(0, tail.count());
        assertEquals(0, sourceClosed.get());
        parts.close();
        assertEquals(1, sourceClosed.get());
    }

    // merge(Collection): when the collection's iterator fails after the first stream was taken, that stream is closed.
    @Test
    public void testMergeCollectionClosesTheTakenStreamWhenTheIteratorFails() {
        final AtomicInteger firstClosed = new AtomicInteger();
        final Stream<Integer> first = Stream.of(1, 3).onClose(firstClosed::incrementAndGet);
        final RuntimeException boom = new RuntimeException("second next() failed");
        final java.util.Collection<Stream<Integer>> sources = new java.util.AbstractCollection<>() {
            @Override
            public Iterator<Stream<Integer>> iterator() {
                return new Iterator<>() {
                    private int calls = 0;

                    @Override
                    public boolean hasNext() {
                        return calls < 2;
                    }

                    @Override
                    public Stream<Integer> next() {
                        if (calls++ == 0) {
                            return first;
                        }

                        throw boom;
                    }
                };
            }

            @Override
            public int size() {
                return 2;
            }
        };

        assertSame(boom, assertThrows(RuntimeException.class, () -> Stream.merge(sources,
                (a, b) -> a <= b ? com.landawn.abacus.util.MergeResult.TAKE_FIRST : com.landawn.abacus.util.MergeResult.TAKE_SECOND)));
        assertEquals(1, firstClosed.get());
    }

    // Collectors: the empty-input exception message, a mapFactory that returns null, and distinctBy* with null elements.
    @Test
    public void testCollectorsMessagesNullMapFactoryAndDistinctByNullElements() {
        final java.util.NoSuchElementException noSuch = assertThrows(java.util.NoSuchElementException.class,
                () -> Stream.<Integer> empty().collect(Collectors.minOrElseThrow(java.util.Comparator.<Integer> naturalOrder())));
        assertEquals("Target object/value does not exist or is not found", noSuch.getMessage());

        final NullPointerException npe = assertThrows(NullPointerException.class,
                () -> Stream.of(1).collect(Collectors.groupingBy(x -> x, Collectors.toList(), () -> (java.util.Map<Integer, List<Integer>>) null)));
        assertEquals("mapFactory returned null", npe.getMessage());

        assertEquals(Collections.singletonList(null), Stream.of(null, "x").collect(Collectors.distinctByToList(e -> "k")));
        assertEquals(Arrays.asList(null, "x"), Stream.of(null, "x", null).collect(Collectors.distinctByToCollection(e -> e, ArrayList::new)));
    }

    // Array-backed top(n): the n largest elements, and an iterator obtained before close() stops after close().
    @Test
    public void testArrayTopResultsAndStopAfterClose() {
        assertArrayEquals(new short[] { 3, 4, 5 }, ShortStream.of(new short[] { 5, 1, 4, 2, 3 }).top(3).sorted().toArray());
        assertArrayEquals(new int[] { 3, 4, 5 }, IntStream.of(new int[] { 5, 1, 4, 2, 3 }).top(3).sorted().toArray());
        assertArrayEquals(new long[] { 3, 4, 5 }, LongStream.of(new long[] { 5, 1, 4, 2, 3 }).top(3).sorted().toArray());
        assertArrayEquals(new float[] { 3, 4, 5 }, FloatStream.of(new float[] { 5, 1, 4, 2, 3 }).top(3).sorted().toArray());
        assertArrayEquals(new double[] { 3, 4, 5 }, DoubleStream.of(new double[] { 5, 1, 4, 2, 3 }).top(3).sorted().toArray());

        final IntStream top = IntStream.of(new int[] { 5, 1, 4, 2, 3 }).top(3);
        final com.landawn.abacus.util.IntIterator it = top.iterator();
        it.nextInt();
        top.close();
        assertFalse(it.hasNext());

        final DoubleStream topD = DoubleStream.of(new double[] { 5, 1, 4, 2, 3 }).top(3);
        final com.landawn.abacus.util.DoubleIterator itD = topD.iterator();
        itD.nextDouble();
        topD.close();
        assertFalse(itD.hasNext());
    }

    // SpinedBuffer's object iterator: toArray(A[]) after a partial read with an undersized, oversized and too narrow array.
    @Test
    public void testSpinedBufferObjectIteratorToArrayVariants() {
        final SpinedBuffer<Integer> buf = new SpinedBuffer<>(4);
        for (int i = 0; i < 10; i++) {
            buf.accept(i);
        }

        final Integer[] rest = { 3, 4, 5, 6, 7, 8, 9 };

        final ObjIteratorEx<Integer> undersized = buf.iterator();
        undersized.advance(3);
        final Integer[] small = new Integer[2];
        final Integer[] grown = undersized.toArray(small);
        assertTrue(grown != small);
        assertArrayEquals(rest, grown);

        final ObjIteratorEx<Integer> oversized = buf.iterator();
        oversized.advance(3);
        final Integer[] big = new Integer[10];
        Arrays.fill(big, -1);
        assertSame(big, oversized.toArray(big));
        assertArrayEquals(rest, Arrays.copyOf(big, 7));
        assertNull(big[7]);
        assertEquals(-1, big[8]);

        final ObjIteratorEx<Integer> exhausted = buf.iterator();
        exhausted.advance(Long.MAX_VALUE);
        final Integer[] one = { -1 };
        assertSame(one, exhausted.toArray(one));
        assertNull(one[0]);

        final ObjIteratorEx<Integer> wrongType = buf.iterator();
        assertThrows(ArrayStoreException.class, () -> wrongType.toArray(new String[0]));
    }

    // The deferred primitive iterators close an iterator their supplier still returned after it caught the recursion
    // failure (the Int variant is covered in StreamDeepReviewCoreAndCollectorsTest).
    @Test
    public void testPrimitiveDeferExClosesRejectedIteratorForEveryType() {
        final AtomicInteger closed = new AtomicInteger();

        final AtomicReference<ByteIteratorEx> b = new AtomicReference<>();
        final ByteIteratorEx byteIt = ByteIteratorEx.deferEx(() -> {
            swallow(() -> b.get().hasNext());
            return new ByteIteratorEx() {
                @Override
                public boolean hasNext() {
                    return true;
                }

                @Override
                public byte nextByte() {
                    return 1;
                }

                @Override
                public void closeResource() {
                    closed.incrementAndGet();
                }
            };
        });
        b.set(byteIt);
        assertThrows(IllegalStateException.class, byteIt::hasNext);

        final AtomicReference<CharIteratorEx> c = new AtomicReference<>();
        final CharIteratorEx charIt = CharIteratorEx.deferEx(() -> {
            swallow(() -> c.get().hasNext());
            return new CharIteratorEx() {
                @Override
                public boolean hasNext() {
                    return true;
                }

                @Override
                public char nextChar() {
                    return 'c';
                }

                @Override
                public void closeResource() {
                    closed.incrementAndGet();
                }
            };
        });
        c.set(charIt);
        assertThrows(IllegalStateException.class, charIt::hasNext);

        final AtomicReference<ShortIteratorEx> sh = new AtomicReference<>();
        final ShortIteratorEx shortIt = ShortIteratorEx.deferEx(() -> {
            swallow(() -> sh.get().hasNext());
            return new ShortIteratorEx() {
                @Override
                public boolean hasNext() {
                    return true;
                }

                @Override
                public short nextShort() {
                    return 1;
                }

                @Override
                public void closeResource() {
                    closed.incrementAndGet();
                }
            };
        });
        sh.set(shortIt);
        assertThrows(IllegalStateException.class, shortIt::hasNext);

        final AtomicReference<LongIteratorEx> l = new AtomicReference<>();
        final LongIteratorEx longIt = LongIteratorEx.deferEx(() -> {
            swallow(() -> l.get().hasNext());
            return new LongIteratorEx() {
                @Override
                public boolean hasNext() {
                    return true;
                }

                @Override
                public long nextLong() {
                    return 1L;
                }

                @Override
                public void closeResource() {
                    closed.incrementAndGet();
                }
            };
        });
        l.set(longIt);
        assertThrows(IllegalStateException.class, longIt::hasNext);

        final AtomicReference<FloatIteratorEx> f = new AtomicReference<>();
        final FloatIteratorEx floatIt = FloatIteratorEx.deferEx(() -> {
            swallow(() -> f.get().hasNext());
            return new FloatIteratorEx() {
                @Override
                public boolean hasNext() {
                    return true;
                }

                @Override
                public float nextFloat() {
                    return 1f;
                }

                @Override
                public void closeResource() {
                    closed.incrementAndGet();
                }
            };
        });
        f.set(floatIt);
        assertThrows(IllegalStateException.class, floatIt::hasNext);

        final AtomicReference<DoubleIteratorEx> d = new AtomicReference<>();
        final DoubleIteratorEx doubleIt = DoubleIteratorEx.deferEx(() -> {
            swallow(() -> d.get().hasNext());
            return new DoubleIteratorEx() {
                @Override
                public boolean hasNext() {
                    return true;
                }

                @Override
                public double nextDouble() {
                    return 1d;
                }

                @Override
                public void closeResource() {
                    closed.incrementAndGet();
                }
            };
        });
        d.set(doubleIt);
        assertThrows(IllegalStateException.class, doubleIt::hasNext);

        assertEquals(6, closed.get());
    }

    private static void swallow(final Runnable recursiveAccess) {
        try {
            recursiveAccess.run();
        } catch (final IllegalStateException ignored) {
            // the supplier catches the recursion failure and still returns an iterator
        }
    }

    // defer: a recursion failure the supplier caught stays the thrown failure when the supplier then throws something else,
    // and the later failure is kept as suppressed (r156 dropped it).
    @Test
    public void testDeferKeepsTheCaughtRecursionFailurePrimary() {
        final RuntimeException later = new RuntimeException("later failure");
        final AtomicReference<Stream<Integer>> self = new AtomicReference<>();
        final Stream<Integer> deferred = Stream.defer(() -> {
            try {
                self.get().count();
            } catch (final IllegalStateException ignored) {
                // swallowed recursion failure
            }

            throw later;
        });
        self.set(deferred);

        final IllegalStateException first = assertThrows(IllegalStateException.class, deferred::count);
        assertTrue(suppressedAnywhere(first, later), "the later failure is lost");
    }

    private static boolean suppressedAnywhere(final Throwable root, final Throwable wanted) {
        for (final Throwable s : root.getSuppressed()) {
            if (s == wanted || suppressedAnywhere(s, wanted)) {
                return true;
            }
        }

        return false;
    }

    // Parallel object streams: an invalid zipWith / mergeWith argument leaves the partner open, and findLast in ARRAY
    // split mode returns the last match.
    @Test
    public void testParallelObjectPartnerArgumentsAndArrayFindLast() {
        final AtomicBoolean partnerClosed = new AtomicBoolean();
        final Stream<Integer> partner = Stream.of(9).onClose(() -> partnerClosed.set(true));
        assertThrows(IllegalArgumentException.class,
                () -> Stream.of(1, 2).parallel(2).zipWith(partner, (java.util.function.BiFunction<Integer, Integer, Integer>) null));
        assertThrows(IllegalArgumentException.class, () -> Stream.of(Arrays.asList(1, 2).iterator()).parallel(2).mergeWith(partner, null));
        assertFalse(partnerClosed.get());
        assertEquals(Collections.singletonList(9), partner.toList());

        final Integer[] values = java.util.stream.IntStream.range(0, 200).boxed().toArray(Integer[]::new);
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final ParallelSettings ps = ParallelSettings.builder().maxThreadNum(4).splitStrategy(strategy).build();
            assertEquals(Integer.valueOf(59), Stream.of(values).parallel(ps).findLast(x -> x < 60).orElseThrow());
            assertEquals(Integer.valueOf(60), Stream.of(values).parallel(ps).findFirst(x -> x >= 60).orElseThrow());
        }
    }

    // ---------------------------------------------------------------- parallel primitive variants

    private static final RuntimeException BOOM = new RuntimeException("boom");

    private static List<ParallelSettings> arraySettings() {
        return Arrays.asList(ParallelSettings.builder().maxThreadNum(4).splitStrategy(SplitStrategy.ARRAY).build(),
                ParallelSettings.builder().maxThreadNum(4).splitStrategy(SplitStrategy.ITERATOR).build());
    }

    @Test
    public void testParallelByteStreamVariants() {
        final byte[] values = new byte[100];
        for (int i = 0; i < values.length; i++) {
            values[i] = (byte) i;
        }

        final List<Supplier<ByteStream>> sources = new ArrayList<>();
        for (final ParallelSettings ps : arraySettings()) {
            sources.add(() -> ByteStream.of(values).parallel(ps));
        }
        sources.add(() -> ByteStream.of(ByteIterator.of(values)).parallel(4));

        for (final Supplier<ByteStream> src : sources) {
            assertSame(BOOM, assertThrows(RuntimeException.class, () -> src.get().takeWhile(x -> {
                if (x == 0) {
                    throw BOOM;
                }
                return true;
            }).toArray()));
            assertSame(BOOM, assertThrows(RuntimeException.class, () -> src.get().map(x -> {
                if (x == 50) {
                    throw BOOM;
                }
                return x;
            }).toArray()));

            assertArrayEquals(Arrays.copyOfRange(values, 50, 100), src.get().dropWhile(x -> x < 50).sorted().toArray());
            assertArrayEquals(values, src.get().sorted().toArray());
            assertEquals((byte) 99, src.get().reduce((byte) 0, (a, b) -> a > b ? a : b));
            assertEquals(OptionalByte.of((byte) 99), src.get().reduce((a, b) -> a > b ? a : b));
            assertEquals(OptionalByte.of((byte) 40), src.get().findFirst(x -> x >= 40));
            assertEquals(OptionalByte.of((byte) 60), src.get().findLast(x -> x <= 60));
            assertTrue(src.get().findAny(x -> x == 7).isPresent());

            final AtomicBoolean partnerClosed = new AtomicBoolean();
            final ByteStream partner = ByteStream.of((byte) 1).onClose(() -> partnerClosed.set(true));
            assertThrows(IllegalArgumentException.class, () -> src.get().zipWith(partner, null));
            assertFalse(partnerClosed.get());
            assertArrayEquals(new byte[] { 1 }, partner.toArray());
        }
    }

    @Test
    public void testParallelCharStreamVariants() {
        final char[] values = new char[200];
        for (int i = 0; i < values.length; i++) {
            values[i] = (char) (1000 + i);
        }

        final List<Supplier<CharStream>> sources = new ArrayList<>();
        for (final ParallelSettings ps : arraySettings()) {
            sources.add(() -> CharStream.of(values).parallel(ps));
        }
        sources.add(() -> CharStream.of(CharIterator.of(values)).parallel(4));

        for (final Supplier<CharStream> src : sources) {
            assertSame(BOOM, assertThrows(RuntimeException.class, () -> src.get().takeWhile(x -> {
                if (x == 1000) {
                    throw BOOM;
                }
                return true;
            }).toArray()));
            assertSame(BOOM, assertThrows(RuntimeException.class, () -> src.get().map(x -> {
                if (x == 1100) {
                    throw BOOM;
                }
                return x;
            }).toArray()));

            assertArrayEquals(Arrays.copyOfRange(values, 100, 200), src.get().dropWhile(x -> x < 1100).sorted().toArray());
            assertArrayEquals(values, src.get().sorted().toArray());
            assertEquals((char) 1199, src.get().reduce((char) 0, (a, b) -> a > b ? a : b));
            assertEquals(OptionalChar.of((char) 1199), src.get().reduce((a, b) -> a > b ? a : b));
            assertEquals(OptionalChar.of((char) 1040), src.get().findFirst(x -> x >= 1040));
            assertEquals(OptionalChar.of((char) 1160), src.get().findLast(x -> x <= 1160));
            assertTrue(src.get().findAny(x -> x == 1007).isPresent());

            final AtomicBoolean partnerClosed = new AtomicBoolean();
            final CharStream partner = CharStream.of('x').onClose(() -> partnerClosed.set(true));
            assertThrows(IllegalArgumentException.class, () -> src.get().zipWith(partner, null));
            assertFalse(partnerClosed.get());
            assertArrayEquals(new char[] { 'x' }, partner.toArray());
        }
    }

    @Test
    public void testParallelShortStreamVariants() {
        final short[] values = new short[200];
        for (int i = 0; i < values.length; i++) {
            values[i] = (short) i;
        }

        final List<Supplier<ShortStream>> sources = new ArrayList<>();
        for (final ParallelSettings ps : arraySettings()) {
            sources.add(() -> ShortStream.of(values).parallel(ps));
        }
        sources.add(() -> ShortStream.of(ShortIterator.of(values)).parallel(4));

        for (final Supplier<ShortStream> src : sources) {
            assertSame(BOOM, assertThrows(RuntimeException.class, () -> src.get().takeWhile(x -> {
                if (x == 0) {
                    throw BOOM;
                }
                return true;
            }).toArray()));
            assertSame(BOOM, assertThrows(RuntimeException.class, () -> src.get().map(x -> {
                if (x == 100) {
                    throw BOOM;
                }
                return x;
            }).toArray()));

            assertArrayEquals(Arrays.copyOfRange(values, 100, 200), src.get().dropWhile(x -> x < 100).sorted().toArray());
            assertArrayEquals(values, src.get().sorted().toArray());
            assertEquals((short) 199, src.get().reduce((short) 0, (a, b) -> a > b ? a : b));
            assertEquals(OptionalShort.of((short) 199), src.get().reduce((a, b) -> a > b ? a : b));
            assertEquals(OptionalShort.of((short) 40), src.get().findFirst(x -> x >= 40));
            assertEquals(OptionalShort.of((short) 160), src.get().findLast(x -> x <= 160));
            assertTrue(src.get().findAny(x -> x == 7).isPresent());

            final AtomicBoolean partnerClosed = new AtomicBoolean();
            final ShortStream partner = ShortStream.of((short) 1).onClose(() -> partnerClosed.set(true));
            assertThrows(IllegalArgumentException.class, () -> src.get().zipWith(partner, null));
            assertFalse(partnerClosed.get());
            assertArrayEquals(new short[] { 1 }, partner.toArray());
        }
    }

    @Test
    public void testParallelLongStreamVariants() {
        final long[] values = java.util.stream.LongStream.range(0, 200).toArray();

        final List<Supplier<LongStream>> sources = new ArrayList<>();
        for (final ParallelSettings ps : arraySettings()) {
            sources.add(() -> LongStream.of(values).parallel(ps));
        }
        sources.add(() -> LongStream.of(LongIterator.of(values)).parallel(4));

        for (final Supplier<LongStream> src : sources) {
            assertSame(BOOM, assertThrows(RuntimeException.class, () -> src.get().takeWhile(x -> {
                if (x == 0) {
                    throw BOOM;
                }
                return true;
            }).toArray()));
            assertSame(BOOM, assertThrows(RuntimeException.class, () -> src.get().map(x -> {
                if (x == 100) {
                    throw BOOM;
                }
                return x;
            }).toArray()));

            assertArrayEquals(Arrays.copyOfRange(values, 100, 200), src.get().dropWhile(x -> x < 100).sorted().toArray());
            assertArrayEquals(values, src.get().sorted().toArray());
            assertEquals(19900L, src.get().reduce(0L, Long::sum));
            assertEquals(OptionalLong.of(19900L), src.get().reduce(Long::sum));
            assertEquals(OptionalLong.of(40L), src.get().findFirst(x -> x >= 40));
            assertEquals(OptionalLong.of(160L), src.get().findLast(x -> x <= 160));
            assertTrue(src.get().findAny(x -> x == 7).isPresent());

            final AtomicBoolean partnerClosed = new AtomicBoolean();
            final LongStream partner = LongStream.of(1L).onClose(() -> partnerClosed.set(true));
            assertThrows(IllegalArgumentException.class, () -> src.get().zipWith(partner, null));
            assertFalse(partnerClosed.get());
            assertArrayEquals(new long[] { 1L }, partner.toArray());
        }
    }

    @Test
    public void testParallelFloatStreamVariants() {
        final float[] values = new float[200];
        for (int i = 0; i < values.length; i++) {
            values[i] = i;
        }

        final List<Supplier<FloatStream>> sources = new ArrayList<>();
        for (final ParallelSettings ps : arraySettings()) {
            sources.add(() -> FloatStream.of(values).parallel(ps));
        }
        sources.add(() -> FloatStream.of(FloatIterator.of(values)).parallel(4));

        for (final Supplier<FloatStream> src : sources) {
            assertSame(BOOM, assertThrows(RuntimeException.class, () -> src.get().takeWhile(x -> {
                if (x == 0f) {
                    throw BOOM;
                }
                return true;
            }).toArray()));
            assertSame(BOOM, assertThrows(RuntimeException.class, () -> src.get().map(x -> {
                if (x == 100f) {
                    throw BOOM;
                }
                return x;
            }).toArray()));

            assertArrayEquals(Arrays.copyOfRange(values, 100, 200), src.get().dropWhile(x -> x < 100f).sorted().toArray());
            assertArrayEquals(values, src.get().sorted().toArray());
            assertEquals(199f, src.get().reduce(0f, (a, b) -> Math.max(a, b)));
            assertEquals(OptionalFloat.of(199f), src.get().reduce((a, b) -> Math.max(a, b)));
            assertEquals(OptionalFloat.of(40f), src.get().findFirst(x -> x >= 40f));
            assertEquals(OptionalFloat.of(160f), src.get().findLast(x -> x <= 160f));
            assertTrue(src.get().findAny(x -> x == 7f).isPresent());

            final AtomicBoolean partnerClosed = new AtomicBoolean();
            final FloatStream partner = FloatStream.of(1f).onClose(() -> partnerClosed.set(true));
            assertThrows(IllegalArgumentException.class, () -> src.get().zipWith(partner, null));
            assertFalse(partnerClosed.get());
            assertArrayEquals(new float[] { 1f }, partner.toArray());
        }
    }

    @Test
    public void testParallelDoubleStreamVariants() {
        final double[] values = java.util.stream.IntStream.range(0, 200).asDoubleStream().toArray();

        final List<Supplier<DoubleStream>> sources = new ArrayList<>();
        for (final ParallelSettings ps : arraySettings()) {
            sources.add(() -> DoubleStream.of(values).parallel(ps));
        }
        sources.add(() -> DoubleStream.of(DoubleIterator.of(values)).parallel(4));

        for (final Supplier<DoubleStream> src : sources) {
            assertSame(BOOM, assertThrows(RuntimeException.class, () -> src.get().takeWhile(x -> {
                if (x == 0d) {
                    throw BOOM;
                }
                return true;
            }).toArray()));
            assertSame(BOOM, assertThrows(RuntimeException.class, () -> src.get().map(x -> {
                if (x == 100d) {
                    throw BOOM;
                }
                return x;
            }).toArray()));

            assertArrayEquals(Arrays.copyOfRange(values, 100, 200), src.get().dropWhile(x -> x < 100d).sorted().toArray());
            assertArrayEquals(values, src.get().sorted().toArray());
            assertEquals(199d, src.get().reduce(0d, (a, b) -> Math.max(a, b)));
            assertEquals(OptionalDouble.of(199d), src.get().reduce((a, b) -> Math.max(a, b)));
            assertEquals(OptionalDouble.of(40d), src.get().findFirst(x -> x >= 40d));
            assertEquals(OptionalDouble.of(160d), src.get().findLast(x -> x <= 160d));
            assertTrue(src.get().findAny(x -> x == 7d).isPresent());

            final AtomicBoolean partnerClosed = new AtomicBoolean();
            final DoubleStream partner = DoubleStream.of(1d).onClose(() -> partnerClosed.set(true));
            assertThrows(IllegalArgumentException.class, () -> src.get().zipWith(partner, null));
            assertFalse(partnerClosed.get());
            assertArrayEquals(new double[] { 1d }, partner.toArray());
        }
    }

    // ---------------------------------------------------------------- A1.1, A6, A8.1, G06-04 (review 2026-11-27)

    // A1.1: the lock-free read of a deferred stream's supplied stream. A supplier's null result is an empty stream on every
    // call (the fast path takes the null only while the state is still SUCCEEDED), and an iterator obtained before
    // close() fails after it for a null and a non-null result alike. (The cross-thread race itself - a reader seeing the
    // cleared reference of a concurrent close() as an empty stream - cannot be forced from a test.)
    @Test
    public void testDeferredNullSupplierResultAndCloseBeforeTraversal() {
        final Stream<Integer> empty = Stream.defer(() -> null);
        final Iterator<Integer> emptyIt = empty.iterator();
        assertFalse(emptyIt.hasNext());
        assertFalse(emptyIt.hasNext());
        assertEquals(0, Stream.<Integer> defer(() -> null).count());

        for (final Supplier<Stream<Integer>> supplier : Arrays.<Supplier<Stream<Integer>>> asList(() -> null, () -> Stream.of(1, 2))) {
            final Stream<Integer> d = Stream.defer(supplier);
            final Iterator<Integer> it = d.iterator();
            d.close();
            // deep review 2026-11-30 (round 5, S-12): reversed - an iterator obtained before close() reports no elements
            // after it, as Seq.defer's does (it failed with IllegalStateException), for a null and a non-null result alike.
            assertFalse(it.hasNext());
        }
    }

    // A8.1: an executor that closes the stream before it runs a ring worker inline (re-entering closeResource() while the
    // ring starts): the closed ring reports exhaustion, and its source is not handed to the consumer.
    @Test
    public void testPrimitiveRingInlineWorkerAfterReentrantCloseReportsExhaustion() {
        final AtomicInteger mapped = new AtomicInteger();
        final IntIterator it = inlineRingClosedByItsExecutor(new WeakReference[1], mapped);
        assertFalse(it.hasNext());
        assertFalse(it.hasNext());
        assertEquals(0, mapped.get());
    }

    // A8.1: ... and the ring keeps no reference to that worker's source (r157 left it in the closed ring's inline queue).
    @Test
    @Tag("slow-test")
    public void testPrimitiveRingInlineWorkerAfterReentrantCloseReleasesItsSource() {
        final WeakReference<Object>[] mapperRef = new WeakReference[1];
        final IntIterator it = inlineRingClosedByItsExecutor(mapperRef, new AtomicInteger());
        assertFalse(it.hasNext());

        assertTrue(awaitCleared(mapperRef[0]), "the closed ring still references the inline worker's source");
        assertFalse(it.hasNext());
    }

    // Built in a separate frame so that only the ring's workers reference the mapper (an anonymous class instance, not
    // a cached non-capturing lambda).
    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static IntIterator inlineRingClosedByItsExecutor(final WeakReference[] mapperRef, final AtomicInteger mapped) {
        final AtomicReference<IntStream> toClose = new AtomicReference<>();
        final Executor closingInline = task -> {
            final IntStream s = toClose.getAndSet(null);

            if (s != null) {
                s.close();
            }

            task.run();
        };

        final IntUnaryOperator mapper = new IntUnaryOperator() {
            @Override
            public int applyAsInt(final int x) {
                mapped.incrementAndGet();
                return x + 1;
            }
        };
        mapperRef[0] = new WeakReference<>(mapper);

        final int[] values = new int[100];
        final IntStream result = IntStream.of(values).parallel(2, closingInline).map(mapper);
        toClose.set(result);
        return result.iterator();
    }

    // G06-04: a parallel stream joined with the view its sequential() returned, either way round, is a self-join: r156
    // gave an empty or partial result for an iterator source (both sides drained one iterator), and closed the shared
    // handlers early for an array source.
    @Test
    public void testJoiningAParallelStreamWithItsSequentialViewIsASelfJoin() {
        final List<Supplier<Stream<Integer>>> sources = Arrays.asList(() -> Stream.of(1, 2, 3, 4, 5, 6).parallel(2),
                () -> Stream.of(Arrays.asList(1, 2, 3, 4, 5, 6).iterator()).parallel(2));

        for (final Supplier<Stream<Integer>> source : sources) {
            final Stream<Integer> p1 = source.get();
            assertEquals("Cannot join a stream with itself",
                    assertThrows(IllegalArgumentException.class, () -> p1.innerJoin(p1.sequential(), x -> x, y -> y, (x, y) -> x + y)).getMessage());

            final Stream<Integer> p2 = source.get();
            final Stream<Integer> view2 = p2.sequential();
            assertThrows(IllegalArgumentException.class, () -> view2.leftJoin(p2, x -> x, y -> y, (x, y) -> x));

            final Stream<Integer> p3 = source.get();
            assertThrows(IllegalArgumentException.class, () -> p3.crossJoin(p3.sequential(), (x, y) -> x + y));

            // A join with a different stream over the same values is still fine.
            assertEquals(6, source.get().innerJoin(source.get().sequential(), x -> x, y -> y, (x, y) -> x + y).count());
        }

        // A sequential stream's sequential() is the stream itself: rejected as before.
        final Stream<Integer> seq = Stream.of(1, 2);
        assertThrows(IllegalArgumentException.class, () -> seq.innerJoin(seq.sequential(), x -> x, y -> y, (x, y) -> x));
    }

    // D4: the typed zip workers of ByteStream.zipWith (array-backed with both split strategies, and iterator-backed) give the
    // sequential results for the plain, ternary and padded variants, and a zip function failure is the one thrown.
    @Test
    public void testParallelByteZipWithVariants() {
        final byte[] a = new byte[100];
        for (int i = 0; i < a.length; i++) {
            a[i] = (byte) (i + 0);
        }
        final byte[] b = new byte[80];
        for (int i = 0; i < b.length; i++) {
            b[i] = (byte) (i + 1);
        }
        final byte[] c = new byte[60];
        for (int i = 0; i < c.length; i++) {
            c[i] = (byte) (i + 2);
        }
        final byte nA = (byte) (-1), nB = (byte) (-2), nC = (byte) (-3);

        final List<Supplier<ByteStream>> sources = new ArrayList<>();
        for (final ParallelSettings ps : arraySettings()) {
            sources.add(() -> ByteStream.of(a).parallel(ps));
        }
        sources.add(() -> ByteStream.of(ByteIterator.of(a)).parallel(4));

        for (final Supplier<ByteStream> src : sources) {
            assertArrayEquals(ByteStream.zip(a, b, (x, y) -> (byte) (x + y)).sorted().toArray(),
                    src.get().zipWith(ByteStream.of(b), (x, y) -> (byte) (x + y)).sorted().toArray());
            assertArrayEquals(ByteStream.zip(a, b, c, (x, y, z) -> (byte) (x + y * 2 + z)).sorted().toArray(),
                    src.get().zipWith(ByteStream.of(b), ByteStream.of(c), (x, y, z) -> (byte) (x + y * 2 + z)).sorted().toArray());
            assertArrayEquals(ByteStream.zip(a, b, nA, nB, (x, y) -> (byte) (x * 3 + y)).sorted().toArray(),
                    src.get().zipWith(ByteStream.of(b), nA, nB, (x, y) -> (byte) (x * 3 + y)).sorted().toArray());
            assertArrayEquals(ByteStream.zip(c, b, nA, nB, (x, y) -> (byte) (x * 3 + y)).sorted().toArray(),
                    ByteStream.of(ByteIterator.of(c)).parallel(4).zipWith(ByteStream.of(b), nA, nB, (x, y) -> (byte) (x * 3 + y)).sorted().toArray());
            assertArrayEquals(ByteStream.zip(a, b, c, nA, nB, nC, (x, y, z) -> (byte) (x + y * 2 + z * 4)).sorted().toArray(),
                    src.get().zipWith(ByteStream.of(b), ByteStream.of(c), nA, nB, nC, (x, y, z) -> (byte) (x + y * 2 + z * 4)).sorted().toArray());
            assertSame(BOOM, assertThrows(RuntimeException.class, () -> src.get().zipWith(ByteStream.of(b), (x, y) -> {
                if (x == 30) {
                    throw BOOM;
                }
                return x;
            }).toArray()));
        }
    }

    // D4: the typed zip workers of CharStream.zipWith (array-backed with both split strategies, and iterator-backed) give the
    // sequential results for the plain, ternary and padded variants, and a zip function failure is the one thrown.
    @Test
    public void testParallelCharZipWithVariants() {
        final char[] a = new char[100];
        for (int i = 0; i < a.length; i++) {
            a[i] = (char) (i + 0);
        }
        final char[] b = new char[80];
        for (int i = 0; i < b.length; i++) {
            b[i] = (char) (i + 1);
        }
        final char[] c = new char[60];
        for (int i = 0; i < c.length; i++) {
            c[i] = (char) (i + 2);
        }
        final char nA = (char) 1000, nB = (char) 2000, nC = (char) 3000;

        final List<Supplier<CharStream>> sources = new ArrayList<>();
        for (final ParallelSettings ps : arraySettings()) {
            sources.add(() -> CharStream.of(a).parallel(ps));
        }
        sources.add(() -> CharStream.of(CharIterator.of(a)).parallel(4));

        for (final Supplier<CharStream> src : sources) {
            assertArrayEquals(CharStream.zip(a, b, (x, y) -> (char) (x + y)).sorted().toArray(),
                    src.get().zipWith(CharStream.of(b), (x, y) -> (char) (x + y)).sorted().toArray());
            assertArrayEquals(CharStream.zip(a, b, c, (x, y, z) -> (char) (x + y * 2 + z)).sorted().toArray(),
                    src.get().zipWith(CharStream.of(b), CharStream.of(c), (x, y, z) -> (char) (x + y * 2 + z)).sorted().toArray());
            assertArrayEquals(CharStream.zip(a, b, nA, nB, (x, y) -> (char) (x * 3 + y)).sorted().toArray(),
                    src.get().zipWith(CharStream.of(b), nA, nB, (x, y) -> (char) (x * 3 + y)).sorted().toArray());
            assertArrayEquals(CharStream.zip(c, b, nA, nB, (x, y) -> (char) (x * 3 + y)).sorted().toArray(),
                    CharStream.of(CharIterator.of(c)).parallel(4).zipWith(CharStream.of(b), nA, nB, (x, y) -> (char) (x * 3 + y)).sorted().toArray());
            assertArrayEquals(CharStream.zip(a, b, c, nA, nB, nC, (x, y, z) -> (char) (x + y * 2 + z * 4)).sorted().toArray(),
                    src.get().zipWith(CharStream.of(b), CharStream.of(c), nA, nB, nC, (x, y, z) -> (char) (x + y * 2 + z * 4)).sorted().toArray());
            assertSame(BOOM, assertThrows(RuntimeException.class, () -> src.get().zipWith(CharStream.of(b), (x, y) -> {
                if (x == 30) {
                    throw BOOM;
                }
                return x;
            }).toArray()));
        }
    }

    // D4: the typed zip workers of ShortStream.zipWith (array-backed with both split strategies, and iterator-backed) give the
    // sequential results for the plain, ternary and padded variants, and a zip function failure is the one thrown.
    @Test
    public void testParallelShortZipWithVariants() {
        final short[] a = new short[100];
        for (int i = 0; i < a.length; i++) {
            a[i] = (short) (i + 0);
        }
        final short[] b = new short[80];
        for (int i = 0; i < b.length; i++) {
            b[i] = (short) (i + 1);
        }
        final short[] c = new short[60];
        for (int i = 0; i < c.length; i++) {
            c[i] = (short) (i + 2);
        }
        final short nA = (short) (-1), nB = (short) (-2), nC = (short) (-3);

        final List<Supplier<ShortStream>> sources = new ArrayList<>();
        for (final ParallelSettings ps : arraySettings()) {
            sources.add(() -> ShortStream.of(a).parallel(ps));
        }
        sources.add(() -> ShortStream.of(ShortIterator.of(a)).parallel(4));

        for (final Supplier<ShortStream> src : sources) {
            assertArrayEquals(ShortStream.zip(a, b, (x, y) -> (short) (x + y)).sorted().toArray(),
                    src.get().zipWith(ShortStream.of(b), (x, y) -> (short) (x + y)).sorted().toArray());
            assertArrayEquals(ShortStream.zip(a, b, c, (x, y, z) -> (short) (x + y * 2 + z)).sorted().toArray(),
                    src.get().zipWith(ShortStream.of(b), ShortStream.of(c), (x, y, z) -> (short) (x + y * 2 + z)).sorted().toArray());
            assertArrayEquals(ShortStream.zip(a, b, nA, nB, (x, y) -> (short) (x * 3 + y)).sorted().toArray(),
                    src.get().zipWith(ShortStream.of(b), nA, nB, (x, y) -> (short) (x * 3 + y)).sorted().toArray());
            assertArrayEquals(ShortStream.zip(c, b, nA, nB, (x, y) -> (short) (x * 3 + y)).sorted().toArray(),
                    ShortStream.of(ShortIterator.of(c)).parallel(4).zipWith(ShortStream.of(b), nA, nB, (x, y) -> (short) (x * 3 + y)).sorted().toArray());
            assertArrayEquals(ShortStream.zip(a, b, c, nA, nB, nC, (x, y, z) -> (short) (x + y * 2 + z * 4)).sorted().toArray(),
                    src.get().zipWith(ShortStream.of(b), ShortStream.of(c), nA, nB, nC, (x, y, z) -> (short) (x + y * 2 + z * 4)).sorted().toArray());
            assertSame(BOOM, assertThrows(RuntimeException.class, () -> src.get().zipWith(ShortStream.of(b), (x, y) -> {
                if (x == 30) {
                    throw BOOM;
                }
                return x;
            }).toArray()));
        }
    }

    // D4: the typed zip workers of IntStream.zipWith (array-backed with both split strategies, and iterator-backed) give the
    // sequential results for the plain, ternary and padded variants, and a zip function failure is the one thrown.
    @Test
    public void testParallelIntZipWithVariants() {
        final int[] a = new int[100];
        for (int i = 0; i < a.length; i++) {
            a[i] = (i + 0);
        }
        final int[] b = new int[80];
        for (int i = 0; i < b.length; i++) {
            b[i] = (i + 1);
        }
        final int[] c = new int[60];
        for (int i = 0; i < c.length; i++) {
            c[i] = (i + 2);
        }
        final int nA = (-1), nB = (-2), nC = (-3);

        final List<Supplier<IntStream>> sources = new ArrayList<>();
        for (final ParallelSettings ps : arraySettings()) {
            sources.add(() -> IntStream.of(a).parallel(ps));
        }
        sources.add(() -> IntStream.of(IntIterator.of(a)).parallel(4));

        for (final Supplier<IntStream> src : sources) {
            assertArrayEquals(IntStream.zip(a, b, (x, y) -> (x + y)).sorted().toArray(),
                    src.get().zipWith(IntStream.of(b), (x, y) -> (x + y)).sorted().toArray());
            assertArrayEquals(IntStream.zip(a, b, c, (x, y, z) -> (x + y * 2 + z)).sorted().toArray(),
                    src.get().zipWith(IntStream.of(b), IntStream.of(c), (x, y, z) -> (x + y * 2 + z)).sorted().toArray());
            assertArrayEquals(IntStream.zip(a, b, nA, nB, (x, y) -> (x * 3 + y)).sorted().toArray(),
                    src.get().zipWith(IntStream.of(b), nA, nB, (x, y) -> (x * 3 + y)).sorted().toArray());
            assertArrayEquals(IntStream.zip(c, b, nA, nB, (x, y) -> (x * 3 + y)).sorted().toArray(),
                    IntStream.of(IntIterator.of(c)).parallel(4).zipWith(IntStream.of(b), nA, nB, (x, y) -> (x * 3 + y)).sorted().toArray());
            assertArrayEquals(IntStream.zip(a, b, c, nA, nB, nC, (x, y, z) -> (x + y * 2 + z * 4)).sorted().toArray(),
                    src.get().zipWith(IntStream.of(b), IntStream.of(c), nA, nB, nC, (x, y, z) -> (x + y * 2 + z * 4)).sorted().toArray());
            assertSame(BOOM, assertThrows(RuntimeException.class, () -> src.get().zipWith(IntStream.of(b), (x, y) -> {
                if (x == 30) {
                    throw BOOM;
                }
                return x;
            }).toArray()));
        }
    }

    // D4: the typed zip workers of LongStream.zipWith (array-backed with both split strategies, and iterator-backed) give the
    // sequential results for the plain, ternary and padded variants, and a zip function failure is the one thrown.
    @Test
    public void testParallelLongZipWithVariants() {
        final long[] a = new long[100];
        for (int i = 0; i < a.length; i++) {
            a[i] = (i + 0);
        }
        final long[] b = new long[80];
        for (int i = 0; i < b.length; i++) {
            b[i] = (i + 1);
        }
        final long[] c = new long[60];
        for (int i = 0; i < c.length; i++) {
            c[i] = (i + 2);
        }
        final long nA = (-1), nB = (-2), nC = (-3);

        final List<Supplier<LongStream>> sources = new ArrayList<>();
        for (final ParallelSettings ps : arraySettings()) {
            sources.add(() -> LongStream.of(a).parallel(ps));
        }
        sources.add(() -> LongStream.of(LongIterator.of(a)).parallel(4));

        for (final Supplier<LongStream> src : sources) {
            assertArrayEquals(LongStream.zip(a, b, (x, y) -> (x + y)).sorted().toArray(),
                    src.get().zipWith(LongStream.of(b), (x, y) -> (x + y)).sorted().toArray());
            assertArrayEquals(LongStream.zip(a, b, c, (x, y, z) -> (x + y * 2 + z)).sorted().toArray(),
                    src.get().zipWith(LongStream.of(b), LongStream.of(c), (x, y, z) -> (x + y * 2 + z)).sorted().toArray());
            assertArrayEquals(LongStream.zip(a, b, nA, nB, (x, y) -> (x * 3 + y)).sorted().toArray(),
                    src.get().zipWith(LongStream.of(b), nA, nB, (x, y) -> (x * 3 + y)).sorted().toArray());
            assertArrayEquals(LongStream.zip(c, b, nA, nB, (x, y) -> (x * 3 + y)).sorted().toArray(),
                    LongStream.of(LongIterator.of(c)).parallel(4).zipWith(LongStream.of(b), nA, nB, (x, y) -> (x * 3 + y)).sorted().toArray());
            assertArrayEquals(LongStream.zip(a, b, c, nA, nB, nC, (x, y, z) -> (x + y * 2 + z * 4)).sorted().toArray(),
                    src.get().zipWith(LongStream.of(b), LongStream.of(c), nA, nB, nC, (x, y, z) -> (x + y * 2 + z * 4)).sorted().toArray());
            assertSame(BOOM, assertThrows(RuntimeException.class, () -> src.get().zipWith(LongStream.of(b), (x, y) -> {
                if (x == 30L) {
                    throw BOOM;
                }
                return x;
            }).toArray()));
        }
    }

    // D4: the typed zip workers of FloatStream.zipWith (array-backed with both split strategies, and iterator-backed) give the
    // sequential results for the plain, ternary and padded variants, and a zip function failure is the one thrown.
    @Test
    public void testParallelFloatZipWithVariants() {
        final float[] a = new float[100];
        for (int i = 0; i < a.length; i++) {
            a[i] = (i + 0);
        }
        final float[] b = new float[80];
        for (int i = 0; i < b.length; i++) {
            b[i] = (i + 1);
        }
        final float[] c = new float[60];
        for (int i = 0; i < c.length; i++) {
            c[i] = (i + 2);
        }
        final float nA = (-1), nB = (-2), nC = (-3);

        final List<Supplier<FloatStream>> sources = new ArrayList<>();
        for (final ParallelSettings ps : arraySettings()) {
            sources.add(() -> FloatStream.of(a).parallel(ps));
        }
        sources.add(() -> FloatStream.of(FloatIterator.of(a)).parallel(4));

        for (final Supplier<FloatStream> src : sources) {
            assertArrayEquals(FloatStream.zip(a, b, (x, y) -> (x + y)).sorted().toArray(),
                    src.get().zipWith(FloatStream.of(b), (x, y) -> (x + y)).sorted().toArray());
            assertArrayEquals(FloatStream.zip(a, b, c, (x, y, z) -> (x + y * 2 + z)).sorted().toArray(),
                    src.get().zipWith(FloatStream.of(b), FloatStream.of(c), (x, y, z) -> (x + y * 2 + z)).sorted().toArray());
            assertArrayEquals(FloatStream.zip(a, b, nA, nB, (x, y) -> (x * 3 + y)).sorted().toArray(),
                    src.get().zipWith(FloatStream.of(b), nA, nB, (x, y) -> (x * 3 + y)).sorted().toArray());
            assertArrayEquals(FloatStream.zip(c, b, nA, nB, (x, y) -> (x * 3 + y)).sorted().toArray(),
                    FloatStream.of(FloatIterator.of(c)).parallel(4).zipWith(FloatStream.of(b), nA, nB, (x, y) -> (x * 3 + y)).sorted().toArray());
            assertArrayEquals(FloatStream.zip(a, b, c, nA, nB, nC, (x, y, z) -> (x + y * 2 + z * 4)).sorted().toArray(),
                    src.get().zipWith(FloatStream.of(b), FloatStream.of(c), nA, nB, nC, (x, y, z) -> (x + y * 2 + z * 4)).sorted().toArray());
            assertSame(BOOM, assertThrows(RuntimeException.class, () -> src.get().zipWith(FloatStream.of(b), (x, y) -> {
                if (x == 30f) {
                    throw BOOM;
                }
                return x;
            }).toArray()));
        }
    }

    // D4: the typed zip workers of DoubleStream.zipWith (array-backed with both split strategies, and iterator-backed) give the
    // sequential results for the plain, ternary and padded variants, and a zip function failure is the one thrown.
    @Test
    public void testParallelDoubleZipWithVariants() {
        final double[] a = new double[100];
        for (int i = 0; i < a.length; i++) {
            a[i] = (i + 0);
        }
        final double[] b = new double[80];
        for (int i = 0; i < b.length; i++) {
            b[i] = (i + 1);
        }
        final double[] c = new double[60];
        for (int i = 0; i < c.length; i++) {
            c[i] = (i + 2);
        }
        final double nA = (-1), nB = (-2), nC = (-3);

        final List<Supplier<DoubleStream>> sources = new ArrayList<>();
        for (final ParallelSettings ps : arraySettings()) {
            sources.add(() -> DoubleStream.of(a).parallel(ps));
        }
        sources.add(() -> DoubleStream.of(DoubleIterator.of(a)).parallel(4));

        for (final Supplier<DoubleStream> src : sources) {
            assertArrayEquals(DoubleStream.zip(a, b, (x, y) -> (x + y)).sorted().toArray(),
                    src.get().zipWith(DoubleStream.of(b), (x, y) -> (x + y)).sorted().toArray());
            assertArrayEquals(DoubleStream.zip(a, b, c, (x, y, z) -> (x + y * 2 + z)).sorted().toArray(),
                    src.get().zipWith(DoubleStream.of(b), DoubleStream.of(c), (x, y, z) -> (x + y * 2 + z)).sorted().toArray());
            assertArrayEquals(DoubleStream.zip(a, b, nA, nB, (x, y) -> (x * 3 + y)).sorted().toArray(),
                    src.get().zipWith(DoubleStream.of(b), nA, nB, (x, y) -> (x * 3 + y)).sorted().toArray());
            assertArrayEquals(DoubleStream.zip(c, b, nA, nB, (x, y) -> (x * 3 + y)).sorted().toArray(),
                    DoubleStream.of(DoubleIterator.of(c)).parallel(4).zipWith(DoubleStream.of(b), nA, nB, (x, y) -> (x * 3 + y)).sorted().toArray());
            assertArrayEquals(DoubleStream.zip(a, b, c, nA, nB, nC, (x, y, z) -> (x + y * 2 + z * 4)).sorted().toArray(),
                    src.get().zipWith(DoubleStream.of(b), DoubleStream.of(c), nA, nB, nC, (x, y, z) -> (x + y * 2 + z * 4)).sorted().toArray());
            assertSame(BOOM, assertThrows(RuntimeException.class, () -> src.get().zipWith(DoubleStream.of(b), (x, y) -> {
                if (x == 30d) {
                    throw BOOM;
                }
                return x;
            }).toArray()));
        }
    }

    // ---------------------------------------------------------------- ObjIteratorEx.of(Collection), completeAndCollectResult

    // A5.2: an empty or null collection gives the shared empty iterator; the collection's iterator is not even created.
    @Test
    public void testObjIteratorExOfEmptyCollectionIsTheEmptyIterator() {
        assertSame(ObjIteratorEx.empty(), ObjIteratorEx.of((Collection<Integer>) null));
        assertSame(ObjIteratorEx.empty(), ObjIteratorEx.of(new ArrayList<Integer>()));
        assertSame(ObjIteratorEx.empty(), ObjIteratorEx.of(new ArrayDeque<Integer>()));
        assertSame(ObjIteratorEx.empty(), ObjIteratorEx.of(Collections.<Integer> emptyList()));

        final AtomicInteger iteratorCalls = new AtomicInteger();
        final Collection<Integer> empty = new AbstractCollection<>() {
            @Override
            public Iterator<Integer> iterator() {
                iteratorCalls.incrementAndGet();
                return Collections.emptyIterator();
            }

            @Override
            public int size() {
                return 0;
            }
        };
        assertSame(ObjIteratorEx.empty(), ObjIteratorEx.of(empty));
        assertEquals(0, iteratorCalls.get());
    }

    // CollectionBufferedIterator over a plain java.util iterator: advance within and past the end, count, toArray,
    // toArray(A[]) and toList after a partial read, and the exhausted state.
    @Test
    public void testCollectionBufferedIteratorOverAPlainIterator() {
        final List<Integer> ten = java.util.stream.IntStream.range(0, 10).boxed().toList();
        final Supplier<Collection<Integer>> plain = () -> new ArrayDeque<>(ten);

        ObjIteratorEx<Integer> it = ObjIteratorEx.of(plain.get());
        it.advance(0);
        it.advance(-1);
        assertEquals(0, it.next());
        it.advance(3);
        assertEquals(4, it.next());
        assertEquals(5, it.count());
        assertFalse(it.hasNext());
        assertEquals(0, it.count());
        assertThrows(NoSuchElementException.class, it::next);

        it = ObjIteratorEx.of(plain.get());
        it.advance(100);
        assertFalse(it.hasNext());
        assertArrayEquals(new Object[0], it.toArray());
        assertEquals(new ArrayList<>(), it.toList());

        it = ObjIteratorEx.of(plain.get());
        it.next();
        it.next();
        assertArrayEquals(ten.subList(2, 10).toArray(), it.toArray());
        assertArrayEquals(new Object[0], it.toArray());

        it = ObjIteratorEx.of(plain.get());
        it.advance(7);
        final Integer[] larger = { -1, -1, -1, -1, -1 };
        assertSame(larger, it.toArray(larger));
        assertArrayEquals(new Integer[] { 7, 8, 9, null, -1 }, larger);
        final Integer[] afterEnd = { 42 };
        assertSame(afterEnd, it.toArray(afterEnd));
        assertNull(afterEnd[0]);

        it = ObjIteratorEx.of(plain.get());
        it.advance(2);
        assertArrayEquals(ten.subList(2, 10).toArray(new Integer[0]), it.toArray(new Integer[0]));

        it = ObjIteratorEx.of(plain.get());
        it.advance(8);
        assertEquals(Arrays.asList(8, 9), it.toList());
        assertEquals(new ArrayList<>(), it.toList());

        // An ArrayList (exact size hint) drained in one call.
        assertEquals(ten, ObjIteratorEx.of(new ArrayList<>(ten)).toList());
        assertArrayEquals(ten.toArray(), ObjIteratorEx.of(new ArrayList<>(ten)).toArray());
        assertEquals(10, ObjIteratorEx.of(new ArrayList<>(ten)).count());
    }

    // CollectionBufferedIterator over an ObjIterator and over a resource-holding IteratorEx: their own count/toArray/
    // advance are used, and the resource is closed once, also after it was exhausted.
    @Test
    public void testCollectionBufferedIteratorOverObjIteratorAndIteratorEx() {
        final List<Integer> ten = java.util.stream.IntStream.range(0, 10).boxed().toList();
        final Collection<Integer> objIteratorBacked = new AbstractCollection<>() {
            @Override
            public Iterator<Integer> iterator() {
                return ObjIterator.of(ten.toArray(new Integer[0]));
            }

            @Override
            public int size() {
                return ten.size();
            }
        };

        ObjIteratorEx<Integer> it = ObjIteratorEx.of(objIteratorBacked);
        it.next();
        assertEquals(9, it.count());
        it = ObjIteratorEx.of(objIteratorBacked);
        it.next();
        assertArrayEquals(ten.subList(1, 10).toArray(), it.toArray());
        it = ObjIteratorEx.of(objIteratorBacked);
        assertArrayEquals(ten.toArray(new Integer[0]), it.toArray(new Integer[0]));
        assertEquals(ten, ObjIteratorEx.of(objIteratorBacked).toList());

        final AtomicInteger closed = new AtomicInteger();
        final Collection<Integer> resourceBacked = new AbstractCollection<>() {
            @Override
            public Iterator<Integer> iterator() {
                final Iterator<Integer> delegate = ten.iterator();

                return new ObjIteratorEx<>() {
                    @Override
                    public boolean hasNext() {
                        return delegate.hasNext();
                    }

                    @Override
                    public Integer next() {
                        return delegate.next();
                    }

                    @Override
                    public void closeResource() {
                        closed.incrementAndGet();
                    }
                };
            }

            @Override
            public int size() {
                return ten.size();
            }
        };

        it = ObjIteratorEx.of(resourceBacked);
        it.advance(4);
        assertEquals(4, it.next());
        assertEquals(5, it.count());
        assertFalse(it.hasNext());
        it.closeResource();
        it.closeResource();
        assertEquals(1, closed.get());
    }

    // completeAndCollectResult without any worker result (an empty worker list: the parallel collect workers always
    // return a container, so this branch is internal). The supplier runs before the stream is closed, its failure is the
    // one thrown with a close failure suppressed, and a null container is a NullPointerException (r156: the supplier ran
    // after the close, and a close failure was thrown without calling it).
    @Test
    public void testCompleteAndCollectResultWithoutWorkerResults() {
        final List<String> events = new ArrayList<>();
        final List<Integer> result = StreamBase.<List<Integer>> completeAndCollectResult(new ArrayList<>(), new Holder<>(), () -> {
            events.add("supplier");
            return new ArrayList<>();
        }, List::addAll, Stream.of(1).onClose(() -> events.add("close")), null, null);
        assertEquals(new ArrayList<>(), result);
        assertEquals(Arrays.asList("supplier", "close"), events);

        final RuntimeException supplierBoom = new RuntimeException("supplier boom");
        final RuntimeException closeBoom = new RuntimeException("close boom");
        final RuntimeException thrown = assertThrows(RuntimeException.class,
                () -> StreamBase.<List<Integer>> completeAndCollectResult(new ArrayList<>(), new Holder<>(), () -> {
                    throw supplierBoom;
                }, List::addAll, Stream.of(1).onClose(() -> {
                    throw closeBoom;
                }), null, null));
        assertSame(supplierBoom, thrown);
        assertArrayEquals(new Throwable[] { closeBoom }, thrown.getSuppressed());

        final AtomicBoolean closed = new AtomicBoolean();
        assertThrows(NullPointerException.class, () -> StreamBase.<List<Integer>> completeAndCollectResult(new ArrayList<>(), new Holder<>(), () -> null,
                List::addAll, Stream.of(1).onClose(() -> closed.set(true)), null, null));
        assertTrue(closed.get());
    }

    // ---------------------------------------------------------------- defer failures, replaceAll keys, ring fatal error

    // #1 (review 2026-11-27): a supplier that catches the recursive-access IllegalStateException and then fails otherwise.
    // Whether its recursive read closes the stream (count()) or not (iterator().hasNext()), the recursion failure is thrown
    // with the later failure suppressed on it, and a fatal error is thrown itself, with the recursion failure suppressed
    // on it. r156 and r157 dropped the later failure after a non-closing read and swallowed a fatal one in every case.
    @Test
    public void testDeferredStreamKeepsTheFailureAfterACaughtRecursiveRead() {
        for (final boolean fatal : new boolean[] { false, true }) {
            for (final boolean closingRead : new boolean[] { false, true }) {
                final Throwable later = fatal ? new StackOverflowError("fatal later") : new RuntimeException("later");
                final AtomicReference<Stream<Integer>> self = new AtomicReference<>();
                final Stream<Integer> deferred = Stream.defer(() -> {
                    try {
                        if (closingRead) {
                            self.get().count();
                        } else {
                            self.get().iterator().hasNext();
                        }
                    } catch (final IllegalStateException e) {
                        // caught by the supplier
                    }

                    throw rethrow(later);
                });
                self.set(deferred);
                assertLaterFailureKept(later, assertThrows(Throwable.class, deferred::count));
            }

            final Throwable later = fatal ? new StackOverflowError("fatal later") : new RuntimeException("later");
            final AtomicReference<IntStream> self = new AtomicReference<>();
            final IntStream deferred = IntStream.defer(() -> {
                try {
                    self.get().iterator().hasNext();
                } catch (final IllegalStateException e) {
                    // caught by the supplier
                }

                throw rethrow(later);
            });
            self.set(deferred);
            assertLaterFailureKept(later, assertThrows(Throwable.class, deferred::count));
        }
    }

    // #1: the same for the deferred iterators themselves (util.stream and util); the kept failure is the one cached and
    // rethrown by every later call.
    @Test
    @SuppressWarnings("unchecked")
    public void testDeferredIteratorsKeepTheFailureAfterACaughtRecursiveRead() {
        for (final boolean fatal : new boolean[] { false, true }) {
            final List<Supplier<Iterator<?>>> factories = new ArrayList<>();
            final Throwable[] laters = new Throwable[4];

            for (int i = 0; i < laters.length; i++) {
                laters[i] = fatal ? new StackOverflowError("fatal later " + i) : new RuntimeException("later " + i);
            }

            final ObjIteratorEx<Integer>[] objEx = new ObjIteratorEx[1];
            objEx[0] = ObjIteratorEx.defer(() -> {
                readRecursively(objEx[0]);
                throw rethrow(laters[0]);
            });

            final IntIteratorEx[] intEx = new IntIteratorEx[1];
            intEx[0] = IntIteratorEx.deferEx(() -> {
                readRecursively(intEx[0]);
                throw rethrow(laters[1]);
            });

            final ObjIterator<Integer>[] obj = new ObjIterator[1];
            obj[0] = ObjIterator.defer(() -> {
                readRecursively(obj[0]);
                throw rethrow(laters[2]);
            });

            final IntIterator[] ints = new IntIterator[1];
            ints[0] = IntIterator.defer(() -> {
                readRecursively(ints[0]);
                throw rethrow(laters[3]);
            });

            final Iterator<?>[] iterators = { objEx[0], intEx[0], obj[0], ints[0] };

            for (int i = 0; i < iterators.length; i++) {
                final Iterator<?> it = iterators[i];
                final Throwable first = assertThrows(Throwable.class, it::hasNext);
                assertLaterFailureKept(laters[i], first);
                assertSame(first, assertThrows(Throwable.class, it::hasNext), "the kept failure is the cached one");
            }
        }
    }

    private static void readRecursively(final Iterator<?> self) {
        try {
            self.hasNext();
        } catch (final IllegalStateException e) {
            // caught by the supplier
        }
    }

    private static RuntimeException rethrow(final Throwable t) {
        if (t instanceof Error error) {
            throw error;
        }

        throw (RuntimeException) t;
    }

    private static void assertLaterFailureKept(final Throwable later, final Throwable thrown) {
        if (later instanceof Error) {
            assertSame(later, thrown, "a fatal error must not be swallowed");
            assertTrue(Arrays.stream(thrown.getSuppressed()).anyMatch(IllegalStateException.class::isInstance), "the recursion failure is kept as suppressed");
        } else {
            assertTrue(thrown instanceof IllegalStateException, () -> "thrown: " + thrown);
            assertTrue(suppressedAnywhere(thrown, later), "the later failure is lost");
        }
    }

    // A4: replaceAll's put fallback writes the first computed value back to the same key instance. The map below holds
    // two distinct keys that are equal(), rejects Entry.setValue, and its replaceAll visits the entries in reverse order,
    // so the first computed key is the second entry: matching by equals() gave its value to the first key and applied
    // the function to the second key twice.
    @Test
    public void testReplaceAllFallbackKeepsTheFirstValueOnTheSameKeyInstance() {
        final String k1 = new String("k");
        final String k2 = new String("k");
        final ReverseIdentityMap map = new ReverseIdentityMap();
        map.put(k1, 1);
        map.put(k2, 2);
        final List<String> calledFor = new ArrayList<>();

        Collectors.replaceAll(map, (k, v) -> {
            calledFor.add(k == k1 ? "k1" : "k2");
            return v * 10;
        });

        assertEquals(Arrays.asList("k2", "k1"), calledFor);
        assertEquals(10, map.values.get(0));
        assertEquals(20, map.values.get(1));
    }

    // An identity-keyed map (insertion order) whose entries reject setValue and whose replaceAll runs in reverse order.
    private static final class ReverseIdentityMap extends AbstractMap<String, Integer> {
        final List<String> keys = new ArrayList<>();
        final List<Integer> values = new ArrayList<>();

        @Override
        public Integer put(final String key, final Integer value) {
            for (int i = 0; i < keys.size(); i++) {
                if (keys.get(i) == key) {
                    return values.set(i, value);
                }
            }

            keys.add(key);
            values.add(value);
            return null;
        }

        @Override
        public Set<Map.Entry<String, Integer>> entrySet() {
            return new AbstractSet<>() {
                @Override
                public Iterator<Map.Entry<String, Integer>> iterator() {
                    final List<Map.Entry<String, Integer>> entries = new ArrayList<>();

                    for (int i = 0; i < keys.size(); i++) {
                        entries.add(new AbstractMap.SimpleImmutableEntry<>(keys.get(i), values.get(i)));
                    }

                    return entries.iterator();
                }

                @Override
                public int size() {
                    return keys.size();
                }
            };
        }

        @Override
        public void replaceAll(final BiFunction<? super String, ? super Integer, ? extends Integer> function) {
            for (int i = keys.size() - 1; i >= 0; i--) {
                final Map.Entry<String, Integer> entry = new AbstractMap.SimpleImmutableEntry<>(keys.get(i), values.get(i));
                entry.setValue(function.apply(entry.getKey(), entry.getValue())); // throws UnsupportedOperationException
            }
        }
    }

    // A8.2: a ring worker fails (on its own thread) before submitting the next worker fails with a fatal error: the fatal
    // error is thrown, with the worker failure suppressed on it (the first-failure-wins rule never buries a fatal error).
    @Test
    public void testPrimitiveRingStartThrowsAFatalSubmissionErrorOverAnEarlierWorkerFailure() {
        final RuntimeException workerFailure = new RuntimeException("worker failure");
        final InternalError fatal = new InternalError("fatal submission failure");
        final AtomicInteger submissions = new AtomicInteger();
        final Executor failingSecondSubmission = task -> {
            if (submissions.getAndIncrement() > 0) {
                throw fatal;
            }

            final Thread worker = new Thread(task);
            worker.start();

            try {
                worker.join(10_000);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };

        final IntStream mapped = IntStream.of(new int[100]).parallel(2, failingSecondSubmission).map(x -> {
            throw workerFailure;
        });

        final Throwable thrown = assertThrows(Throwable.class, mapped::toArray);
        assertSame(fatal, thrown);
        assertTrue(Arrays.asList(thrown.getSuppressed()).contains(workerFailure), () -> "suppressed: " + Arrays.toString(thrown.getSuppressed()));
    }
}
