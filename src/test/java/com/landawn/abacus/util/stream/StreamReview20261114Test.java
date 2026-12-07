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

import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collector;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.AsyncExecutor;
import com.landawn.abacus.util.BiMap;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.ContinuableFuture;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.ListMultimap;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.Suppliers;
import com.landawn.abacus.util.u.Optional;

/**
 * Unit tests for stream package review fixes (2026-11-14).
 */
@Tag("unit")
@SuppressWarnings("deprecation")
class StreamReview20261114Test extends TestBase {

    // =========================================================================
    // Wave 1: ObjIteratorEx & Primitive *IteratorEx
    // =========================================================================

    @Test
    void testObjIteratorExSliceToArrayNullThrowsNpe() {
        final ObjIteratorEx<String> sliceIter = ObjIteratorEx.of(new String[] { "a", "b", "c" }, 0, 2);
        assertThrows(NullPointerException.class, () -> sliceIter.toArray((String[]) null));
        // Cursor must not have advanced on null check failure
        assertEquals(Arrays.asList("a", "b"), sliceIter.toList());
        assertFalse(sliceIter.hasNext());

        final ObjIteratorEx<String> emptyIter = ObjIteratorEx.empty();
        assertThrows(NullPointerException.class, () -> emptyIter.toArray((String[]) null));
        final String[] target = new String[] { "keep?" };
        assertSame(target, emptyIter.toArray(target));
        assertNull(target[0]);
        assertSame(0, emptyIter.toArray().length);
        final List<String> emptyList = emptyIter.toList();
        assertTrue(emptyList.isEmpty());
        emptyList.add("mutable");
        assertEquals(1, emptyList.size());
    }

    @Test
    void testPrimitiveIteratorExFromUpcastPrimitiveIteratorAvoidsBoxingAndNullAdvanceCountWorks() {
        final AtomicInteger unboxedNextCalls = new AtomicInteger();
        final Iterator<Integer> upcastIntIter = new IntIterator() {
            private int cur = 0;

            @Override
            public boolean hasNext() {
                return cur < 3;
            }

            @Override
            public int nextInt() {
                unboxedNextCalls.incrementAndGet();
                return ++cur;
            }

            @Override
            public Integer next() {
                throw new AssertionError("Should not box via Iterator.next()");
            }
        };

        final IntIteratorEx intEx = IntIteratorEx.from(upcastIntIter);
        assertArrayEquals(new int[] { 1, 2, 3 }, intEx.toArray());
        assertEquals(3, unboxedNextCalls.get());

        // Plain Iterator<Boxed> containing nulls: advance(n) and count() must not unbox null and NPE
        final ByteIteratorEx byteNulls = ByteIteratorEx.from(Arrays.asList((Byte) null, (byte) 7, (Byte) null).iterator());
        byteNulls.advance(1);
        assertEquals((byte) 7, byteNulls.nextByte());
        assertEquals(1L, byteNulls.count());

        final CharIteratorEx charNulls = CharIteratorEx.from(Arrays.asList((Character) null, 'x', (Character) null).iterator());
        charNulls.advance(1);
        assertEquals('x', charNulls.nextChar());
        assertEquals(1L, charNulls.count());

        final ShortIteratorEx shortNulls = ShortIteratorEx.from(Arrays.asList((Short) null, (short) 9, (Short) null).iterator());
        shortNulls.advance(1);
        assertEquals((short) 9, shortNulls.nextShort());
        assertEquals(1L, shortNulls.count());

        final IntIteratorEx intNulls = IntIteratorEx.from(Arrays.asList((Integer) null, 42, (Integer) null).iterator());
        intNulls.advance(1);
        assertEquals(42, intNulls.nextInt());
        assertEquals(1L, intNulls.count());

        final LongIteratorEx longNulls = LongIteratorEx.from(Arrays.asList((Long) null, 99L, (Long) null).iterator());
        longNulls.advance(1);
        assertEquals(99L, longNulls.nextLong());
        assertEquals(1L, longNulls.count());

        final FloatIteratorEx floatNulls = FloatIteratorEx.from(Arrays.asList((Float) null, 1.5f, (Float) null).iterator());
        floatNulls.advance(1);
        assertEquals(1.5f, floatNulls.nextFloat());
        assertEquals(1L, floatNulls.count());

        final DoubleIteratorEx doubleNulls = DoubleIteratorEx.from(Arrays.asList((Double) null, 2.5d, (Double) null).iterator());
        doubleNulls.advance(1);
        assertEquals(2.5d, doubleNulls.nextDouble());
        assertEquals(1L, doubleNulls.count());

        // Also check the remaining 6 upcast primitive iterators hit primitive branch without boxing
        assertEquals((byte) 3, ByteIteratorEx.from((Iterator<Byte>) ByteIterator.of((byte) 3)).nextByte());
        assertEquals('z', CharIteratorEx.from((Iterator<Character>) CharIterator.of('z')).nextChar());
        assertEquals((short) 4, ShortIteratorEx.from((Iterator<Short>) ShortIterator.of((short) 4)).nextShort());
        assertEquals(5L, LongIteratorEx.from((Iterator<Long>) LongIterator.of(5L)).nextLong());
        assertEquals(6.0f, FloatIteratorEx.from((Iterator<Float>) FloatIterator.of(6.0f)).nextFloat());
        assertEquals(7.0d, DoubleIteratorEx.from((Iterator<Double>) DoubleIterator.of(7.0d)).nextDouble());
    }

    // =========================================================================
    // Wave 1: SpinedBuffer
    // =========================================================================

    @Test
    void testSpinedBufferUnsupportedMutationsWhenEmptyAndOverflowGuard() throws Exception {
        final SpinedBuffer<String> emptyBuf = new SpinedBuffer<>();
        assertThrows(UnsupportedOperationException.class, emptyBuf::clear);
        assertThrows(UnsupportedOperationException.class, () -> emptyBuf.retainAll(Collections.emptyList()));
        assertThrows(UnsupportedOperationException.class, () -> emptyBuf.removeIf(s -> true));

        // Verify Integer.MAX_VALUE size overflow guard across object and primitive SpinedBuffers
        final Field objSize = SpinedBuffer.class.getDeclaredField("size");
        objSize.setAccessible(true);
        objSize.setInt(emptyBuf, Integer.MAX_VALUE);
        assertThrows(OutOfMemoryError.class, () -> emptyBuf.add("overflow"));

        final SpinedBuffer.OfInt intBuf = new SpinedBuffer.OfInt();
        final Field intSize = SpinedBuffer.OfInt.class.getDeclaredField("size");
        intSize.setAccessible(true);
        intSize.setInt(intBuf, Integer.MAX_VALUE);
        assertThrows(OutOfMemoryError.class, () -> intBuf.add(1));

        final SpinedBuffer.OfLong longBuf = new SpinedBuffer.OfLong();
        final Field longSize = SpinedBuffer.OfLong.class.getDeclaredField("size");
        longSize.setAccessible(true);
        longSize.setInt(longBuf, Integer.MAX_VALUE);
        assertThrows(OutOfMemoryError.class, () -> longBuf.add(1L));

        final SpinedBuffer.OfDouble doubleBuf = new SpinedBuffer.OfDouble();
        final Field doubleSize = SpinedBuffer.OfDouble.class.getDeclaredField("size");
        doubleSize.setAccessible(true);
        doubleSize.setInt(doubleBuf, Integer.MAX_VALUE);
        assertThrows(OutOfMemoryError.class, () -> doubleBuf.add(1.0d));
    }

    // =========================================================================
    // Wave 1: ParallelPrimitiveBuffer
    // =========================================================================

    @Test
    void testParallelPrimitiveBufferEmptyFastPathAndWorkerInterruptDoesNotInterruptConsumer() {
        assertEquals(0L, ParallelPrimitiveBuffer.concatInt(Collections.emptyList(), false, StreamBase.DEFAULT_ASYNC_EXECUTOR).count());
        assertEquals(0L, ParallelPrimitiveBuffer.concatLong(Collections.emptyList(), false, StreamBase.DEFAULT_ASYNC_EXECUTOR).count());
        assertEquals(0L, ParallelPrimitiveBuffer.concatDouble(Collections.emptyList(), false, StreamBase.DEFAULT_ASYNC_EXECUTOR).count());

        // Worker throwing InterruptedException (simulated via sneaky throw or self-interrupt + sleep) must NOT set consumer interrupt status
        final IntIterator interruptingWorkerSource = new IntIterator() {
            @Override
            public boolean hasNext() {
                Thread.currentThread().interrupt();
                try {
                    Thread.sleep(10);
                } catch (final InterruptedException e) {
                    sneakyThrow(e);
                }
                return false;
            }

            @Override
            public int nextInt() {
                return 0;
            }
        };

        Thread.interrupted(); // clear any preexisting interrupt status
        try (IntStream s = ParallelPrimitiveBuffer.concatInt(Collections.singletonList(interruptingWorkerSource), false, StreamBase.DEFAULT_ASYNC_EXECUTOR)) {
            final IntIterator ring = s.iterator();
            final RuntimeException thrown = assertThrows(RuntimeException.class, ring::hasNext);
            assertFalse(Thread.currentThread().isInterrupted(), "Worker InterruptedException must not set consumer interrupt flag");
            assertTrue(thrown.getCause() instanceof ExecutionException || thrown.getCause() instanceof InterruptedException);
        }
    }

    @Test
    void testParallelPrimitiveBufferPartialStartFailureDiscardsPartialItemsAndDoesNotRethrow() {
        final AtomicInteger submissions = new AtomicInteger();
        final AsyncExecutor failingSecondSubmit = new AsyncExecutor(command -> {
            if (submissions.incrementAndGet() == 1) {
                command.run();
            } else {
                throw new RejectedExecutionException("boom on second worker");
            }
        });

        try (IntStream s = ParallelPrimitiveBuffer.concatInt(Arrays.asList(IntIterator.of(1, 2), IntIterator.of(3, 4)), false, failingSecondSubmit)) {
            final IntIterator ring = s.iterator();
            assertThrows(RejectedExecutionException.class, ring::hasNext);
            // Subsequent hasNext() must report clean exhaustion instead of leaking partial items from worker 1
            assertFalse(ring.hasNext());
        }
    }

    // =========================================================================
    // Wave 1: BaseStream & StreamBase
    // =========================================================================

    @Test
    void testStreamWrappingConstructorClosesParentStreamAndDoesNotAliasCloseHandlers() {
        final AtomicInteger closedCount = new AtomicInteger();
        final Stream<Integer> parent = Stream.of(1, 2, 3).onClose(closedCount::incrementAndGet);
        final IteratorStream<Integer> wrapped = new IteratorStream<>(parent, false, null, null);

        wrapped.close();
        assertEquals(1, closedCount.get());
        assertTrue(parent.isClosed(), "Closing wrapper stream must close parent StreamBase instance");

        // Verify mergeCloseHandlers reuses LocalArrayDeque when the other side is empty, and allocates a fresh copy when both are non-empty
        final StreamBase.LocalArrayDeque<StreamBase.LocalRunnable> dequeA = new StreamBase.LocalArrayDeque<>();
        dequeA.add(StreamBase.LocalRunnable.wrap((Runnable) () -> {
        }));
        final Deque<StreamBase.LocalRunnable> reused = StreamBase.mergeCloseHandlers(dequeA, (Deque<StreamBase.LocalRunnable>) null);
        assertSame(dequeA, reused);

        final StreamBase.LocalArrayDeque<StreamBase.LocalRunnable> dequeB = new StreamBase.LocalArrayDeque<>();
        dequeB.add(StreamBase.LocalRunnable.wrap((Runnable) () -> {
        }));
        final Deque<StreamBase.LocalRunnable> merged = StreamBase.mergeCloseHandlers(dequeA, dequeB);
        assertNotNull(merged);
        Assertions.assertNotSame(dequeA, merged);
        Assertions.assertNotSame(dequeB, merged);
        assertEquals(1, dequeA.size());
        assertEquals(1, dequeB.size());
        assertEquals(2, merged.size());
    }

    @Test
    void testDefaultAsyncExecutorTaskCancelDoesNotThrowAndMaintainsActiveThreadNum() throws Exception {
        final Field activeField = StreamBase.class.getDeclaredField("ACTIVE_THREAD_NUM");
        activeField.setAccessible(true);
        final AtomicInteger active = (AtomicInteger) activeField.get(null);
        final int baseline = active.get();

        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch finish = new CountDownLatch(1);

        final ContinuableFuture<Void> f = StreamBase.DEFAULT_ASYNC_EXECUTOR.execute(() -> {
            started.countDown();
            finish.await(5, TimeUnit.SECONDS);
        });

        assertTrue(started.await(5, TimeUnit.SECONDS));
        assertDoesNotThrow(() -> f.cancel(true));
        finish.countDown();

        // Wait briefly for worker thread finally block to finish
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (active.get() > baseline && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        // The counter is JVM-global: tasks of earlier tests may still be finishing, so it can only be bounded from above.
        assertTrue(active.get() <= baseline, "cancelled task must release its slot: " + active.get() + " > " + baseline);
    }

    /**
     * sps(maxThreadNum, op) normalizes maxThreadNum (0 = default, oversized = capped) BEFORE the "already parallel with
     * the same thread count" shortcut, so a stream created by parallel(0) / parallel(10_000) and then sps(0) / sps(10_000)
     * hands {@code this} to the operation instead of re-parallelizing into a new stream (r144 compared the raw argument).
     */
    @Test
    void testSpsNormalizesThreadNumBeforeAlreadyParallelShortcut() {
        for (final int threadNum : new int[] { 0, 10_000 }) {
            final Stream<Integer> parallelSource = Stream.of(1, 2, 3, 4).parallel(threadNum);
            final AtomicReference<Object> seen = new AtomicReference<>();
            final List<Integer> res = parallelSource.sps(threadNum, s -> {
                seen.set(s);
                return s.map(x -> x * 2);
            }).toList();
            assertEquals(4, res.size());
            assertTrue(res.containsAll(Arrays.asList(2, 4, 6, 8)));
            assertSame(parallelSource, seen.get(), "sps(" + threadNum + ") on parallel(" + threadNum + ") must reuse the already-parallel stream");
        }
    }

    /**
     * LocalRunnable.wrap(Runnable) / wrap(AutoCloseable) must drop every reference to the wrapped handler once it has run,
     * so a closed stream's handler (and whatever it captures) can be collected while the wrapper is still reachable.
     * Checked deterministically on the wrapper's own fields (including compiler-generated captured-variable fields).
     */
    @Test
    void testLocalRunnableWrapReleasesHandlerAfterRun() {
        final AtomicBoolean ran = new AtomicBoolean();
        final Object payload = new byte[1024];
        final Runnable handler = () -> {
            assertNotNull(payload);
            ran.set(true);
        };
        final StreamBase.LocalRunnable wrapped = StreamBase.LocalRunnable.wrap(handler);
        assertTrue(wrapperReferences(wrapped, handler), "wrapper must hold the handler before it runs");
        wrapped.run();
        assertTrue(ran.get());
        assertFalse(wrapperReferences(wrapped, handler), "wrapper must release the handler (and what it captures) after run()");
        ran.set(false);
        wrapped.run(); // idempotent
        assertFalse(ran.get());

        final AtomicInteger closeCount = new AtomicInteger();
        final AutoCloseable closeable = closeCount::incrementAndGet;
        final StreamBase.LocalRunnable wrappedCloseable = StreamBase.LocalRunnable.wrap(closeable);
        assertTrue(wrapperReferences(wrappedCloseable, closeable), "wrapper must hold the closeable before it runs");
        wrappedCloseable.run();
        wrappedCloseable.run(); // idempotent
        assertEquals(1, closeCount.get());
        assertFalse(wrapperReferences(wrappedCloseable, closeable), "wrapper must release the closeable after run()");

        assertSame(StreamBase.EMPTY_CLOSE_HANDLER, StreamBase.LocalRunnable.wrap((AutoCloseable) null));
    }

    /**
     * Returns whether any declared field of {@code wrapper} (or the value held by an AtomicReference field) is {@code target}.
     */
    private static boolean wrapperReferences(final Object wrapper, final Object target) {
        try {
            for (final Field field : wrapper.getClass().getDeclaredFields()) {
                field.setAccessible(true);
                Object value = field.get(wrapper);

                if (value instanceof AtomicReference<?> ref) {
                    value = ref.get();
                }

                if (value == target) {
                    return true;
                }
            }

            return false;
        } catch (final IllegalAccessException e) {
            throw new AssertionError(e);
        }
    }

    // =========================================================================
    // Wave 2: AbstractStream & Stream
    // =========================================================================

    @Test
    void testAbstractStreamReversedRotatedRollupInitFailureDoesNotLeaveBrokenInitializedState() {
        for (final int mode : new int[] { 0, 1, 2 }) {
            final AtomicInteger calls = new AtomicInteger();
            final Iterator<Integer> flaky = new Iterator<>() {
                @Override
                public boolean hasNext() {
                    return calls.incrementAndGet() <= 2;
                }

                @Override
                public Integer next() {
                    if (calls.get() == 1) {
                        throw new IllegalStateException("boom");
                    }
                    return 42;
                }
            };

            final Stream<Integer> base = Stream.of(flaky);
            final Stream<?> derived = mode == 0 ? base.reversed() : (mode == 1 ? base.rotated(1) : base.rollup());
            final ObjIteratorEx<?> iter = derived.iteratorEx();
            assertThrows(IllegalStateException.class, iter::hasNext);
            // Subsequent call must NOT falsely treat initialized=true with null backing array (which threw NPE before fix);
            // instead init() re-enters cleanly and reports the terminated upstream stream via IllegalStateException.
            assertThrows(IllegalStateException.class, iter::hasNext);
        }
    }

    @Test
    void testAbstractStreamCombinationsWithRepetitionLifecycleAndMergeZipValidationClosesThis() {
        final AtomicBoolean combsClosed = new AtomicBoolean();
        final Stream<List<String>> combStream = Stream.of("a", "b").onClose(() -> combsClosed.set(true)).combinations(3, true);
        assertFalse(combsClosed.get(), "combinations(len, true) must not close source stream before traversal");
        final List<List<String>> combs = combStream.toList();
        assertEquals(8, combs.size());
        assertTrue(combsClosed.get());

        // The source must stay open while the returned stream is being traversed (r144 closed it inside the lazy init on the
        // first hasNext()), and close only when the returned stream closes - for array- and iterator-backed sources.
        for (final boolean iteratorBacked : new boolean[] { false, true }) {
            final AtomicBoolean sourceClosed = new AtomicBoolean();
            final Stream<String> source = iteratorBacked ? Stream.of(Arrays.asList("a", "b").iterator()) : Stream.of("a", "b");
            final Stream<List<String>> repeated = source.onClose(() -> sourceClosed.set(true)).combinations(3, true);
            final ObjIteratorEx<List<String>> iter = repeated.iteratorEx();
            assertTrue(iter.hasNext());
            assertEquals(Arrays.asList("a", "a", "a"), iter.next());
            assertFalse(sourceClosed.get(), "source closed during traversal (iteratorBacked=" + iteratorBacked + ")");
            int count = 1;
            while (iter.hasNext()) {
                iter.next();
                count++;
            }
            assertEquals(8, count);
            assertFalse(sourceClosed.get(), "source closed before the returned stream (iteratorBacked=" + iteratorBacked + ")");
            repeated.close();
            assertTrue(sourceClosed.get(), "closing the returned stream must close the source (iteratorBacked=" + iteratorBacked + ")");
        }

        final ObjIteratorEx<List<Integer>> hugeCombs = Stream.of(1, 2, 3).combinations(45, true).iteratorEx();
        assertThrows(IllegalArgumentException.class, hugeCombs::count);

        final AtomicBoolean closed1 = new AtomicBoolean();
        final Stream<Integer> s1 = Stream.of(1, 2).onClose(() -> closed1.set(true));
        assertThrows(IllegalArgumentException.class, () -> s1.mergeWith(Stream.of(3, 4), null));
        assertTrue(closed1.get(), "mergeWith must close 'this' when nextSelector is null");

        final AtomicBoolean closed2 = new AtomicBoolean();
        final Stream<Integer> s2 = Stream.of(1, 2).onClose(() -> closed2.set(true));
        assertThrows(IllegalArgumentException.class, () -> s2.zipWith(Stream.of(3, 4), null));
        assertTrue(closed2.get(), "zipWith must close 'this' when zipFunction is null");
    }

    @Test
    void testAbstractStreamMinAllNullElementsAndSplitAtPreservesParallel() {
        final List<String> mins = Stream.of(null, "b", null, "a").minAll(Comparator.nullsFirst(Comparator.naturalOrder()));
        assertEquals(Arrays.asList(null, null), mins);

        final List<Stream<Integer>> parts = Stream.of(1, 2, 3, 4).parallel(2).splitAt(2).toList();
        assertEquals(2, parts.size());
        assertTrue(parts.get(0).isParallel());
        assertTrue(parts.get(1).isParallel());
        assertEquals(Arrays.asList(1, 2), parts.get(0).sorted().toList());
        assertEquals(Arrays.asList(3, 4), parts.get(1).sorted().toList());
    }

    @Test
    void testStreamParallelZipExceptionStopsSiblingWorkersAndPaddedEmpty() {
        final List<String> paddedEmpty = Stream
                .parallelZip(Collections.<Integer> emptyIterator(), Collections.<String> emptyIterator(), 0, "?", (a, b) -> a + b, 3)
                .toList();
        assertTrue(paddedEmpty.isEmpty());

        final List<Integer> paddedMultiEmpty = Stream
                .parallelZipIterators(Arrays.asList(Collections.<Integer> emptyIterator(), Collections.<Integer> emptyIterator()), Arrays.asList(1, 2),
                        list -> list.get(0) + list.get(1), 2)
                .toList();
        assertTrue(paddedMultiEmpty.isEmpty());

        final AtomicInteger bReads = new AtomicInteger();
        final Iterator<Integer> throwingA = new Iterator<>() {
            private int count = 0;

            @Override
            public boolean hasNext() {
                if (++count == 2) {
                    throw new IllegalStateException("source A failed");
                }
                return count <= 5;
            }

            @Override
            public Integer next() {
                return count;
            }
        };
        final Iterator<Integer> trackingB = new Iterator<>() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public Integer next() {
                return bReads.incrementAndGet();
            }
        };

        assertThrows(RuntimeException.class, () -> Stream.parallelZip(throwingA, trackingB, Integer::sum, 4).toList());
        assertTrue(bReads.get() <= 1, "B must not be advanced for failed/subsequent tuples after A throws");
    }

    @Test
    void testStreamMergeArraysAndCollectionSnapshot() {
        final Integer[] a = { 1, 3, 5 };
        final Integer[] b = { 2, 4, 6 };
        final Integer[] c = { 0, 7 };
        assertEquals(Arrays.asList(0, 1, 2, 3, 4, 5, 6, 7),
                Stream.merge(a, b, c, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND).toList());

        final List<Iterator<Integer>> iters = new ArrayList<>(
                Arrays.asList(Arrays.asList(1, 4).iterator(), Arrays.asList(2, 5).iterator(), Arrays.asList(3, 6).iterator()));
        final Stream<Integer> merged = Stream.mergeIterators(iters, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND);
        iters.clear();
        assertEquals(Arrays.asList(1, 2, 3, 4, 5, 6), merged.toList());
    }

    // =========================================================================
    // Wave 3: ArrayStream, IteratorStream, Parallel*Stream, EntryStream, Collectors
    // =========================================================================

    @Test
    void testArrayStreamNullConstructorCloseHandlersAndNullElementIfEmpty() {
        final AtomicBoolean closedOnNullArray = new AtomicBoolean(false);
        final Deque<StreamBase.LocalRunnable> handlers = new StreamBase.LocalArrayDeque<>(1);
        handlers.add(StreamBase.LocalRunnable.wrap((Runnable) () -> closedOnNullArray.set(true)));
        assertThrows(NullPointerException.class, () -> new ArrayStream<String>((String[]) null, false, null, handlers));
        assertTrue(closedOnNullArray.get(), "Close handlers must run when ArrayStream constructor rejects null array");

        try (ArrayStream<String> emptySliceNull = new ArrayStream<String>((String[]) null, 0, 0, false, null, null)) {
            assertEquals(0L, emptySliceNull.count());
        }

        // Single null element is NOT an empty stream: ifEmpty / appendIfEmpty must not fire
        final AtomicBoolean ifEmptyCalled = new AtomicBoolean(false);
        final List<String> singleNullResult = Stream.of(new String[] { null })
                .ifEmpty(() -> ifEmptyCalled.set(true))
                .appendIfEmpty(() -> Stream.of("fallback"))
                .toList();
        assertFalse(ifEmptyCalled.get());
        assertEquals(Collections.singletonList((String) null), singleNullResult);

        final AtomicBoolean splitOuterClosed = new AtomicBoolean(false);
        final List<List<Integer>> splitParts = Stream.of(1, 2, 3).onClose(() -> splitOuterClosed.set(true)).splitAt(0).map(Stream::toList).toList();
        assertTrue(splitOuterClosed.get());
        assertEquals(Arrays.asList(Collections.emptyList(), Arrays.asList(1, 2, 3)), splitParts);
    }

    @Test
    void testIteratorStreamConstructorCloseFailureAndAppendIfEmpty() {
        final AtomicBoolean handlerCalled = new AtomicBoolean(false);
        final Deque<StreamBase.LocalRunnable> handlers = new StreamBase.LocalArrayDeque<>(1);
        handlers.add(StreamBase.LocalRunnable.wrap((Runnable) () -> handlerCalled.set(true)));
        assertThrows(IllegalArgumentException.class, () -> new IteratorStream<String>((Iterator<String>) null, false, null, handlers));
        assertTrue(handlerCalled.get());

        final AtomicBoolean closedSrcHandler = new AtomicBoolean(false);
        final Deque<StreamBase.LocalRunnable> srcHandlers = new StreamBase.LocalArrayDeque<>(1);
        srcHandlers.add(StreamBase.LocalRunnable.wrap((Runnable) () -> closedSrcHandler.set(true)));
        final Stream<String> alreadyClosed = Stream.of("a");
        alreadyClosed.close();
        assertThrows(IllegalStateException.class, () -> new IteratorStream<String>(alreadyClosed, false, null, srcHandlers));
        assertTrue(closedSrcHandler.get(), "Additional close handlers must run when IteratorStream(closedStream) fails");

        final AtomicBoolean fallbackClosed = new AtomicBoolean(false);
        try (Stream<Integer> s = Stream.<Integer> empty().appendIfEmpty(() -> Stream.of(10, 20, 30).onClose(() -> fallbackClosed.set(true)))) {
            assertEquals(20, s.skip(1).first().orElseThrow());
        }
        assertTrue(fallbackClosed.get());
    }

    @Test
    void testParallelStreamCloseVsSequentialNoDeadlockAndNoBackingArrayLock() throws Exception {
        final ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < 100; i++) {
                final Stream<Integer> p = Stream.of(1, 2, 3, 4, 5, 6, 7, 8).parallel(2);
                final Stream<Integer> seq = p.sequential();
                final CountDownLatch start = new CountDownLatch(1);
                final Future<?> f1 = pool.submit(() -> {
                    try {
                        start.await();
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    p.close();
                });
                final Future<?> f2 = pool.submit(() -> {
                    try {
                        start.await();
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    seq.close();
                });
                start.countDown();
                f1.get(5, TimeUnit.SECONDS);
                f2.get(5, TimeUnit.SECONDS);
            }

            // Verify ParallelArrayStream does not synchronize on the caller-supplied backing array
            final Integer[] sharedArray = { 1, 2, 3, 4, 5, 6, 7, 8 };
            synchronized (sharedArray) {
                final Future<Integer> sumFuture = pool.submit(() -> Stream.of(sharedArray).parallel(2).reduce(0, Integer::sum, Integer::sum));
                assertEquals(36, sumFuture.get(5, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void testParallelReduceNullCombinerValidationWhenCanBeSequential() {
        assertThrows(IllegalArgumentException.class, () -> Stream.of(1).parallel(1).reduce(0, Integer::sum, null));
        assertThrows(IllegalArgumentException.class, () -> Stream.of(Arrays.asList(1).iterator()).parallel(1).reduce(0, Integer::sum, null));
    }

    @Test
    void testEntryStreamZipMergeMapPartialAndGroupByNullFinisher() {
        // Padded EntryStream.zip with one null side fills defaults instead of returning empty
        final List<Map.Entry<String, Integer>> paddedNullKeys = EntryStream.zip((Iterable<String>) null, Arrays.asList(1, 2), "def", -1).toList();
        assertEquals(2, paddedNullKeys.size());
        assertEquals("def", paddedNullKeys.get(0).getKey());
        assertEquals(1, paddedNullKeys.get(0).getValue());

        // EntryStream.merge with empty/null map side
        assertEquals(2,
                EntryStream
                        .merge(Collections.singletonMap("a", 1), null, Collections.singletonMap("b", 2),
                                (e1, e2) -> e1.getKey().compareTo(e2.getKey()) <= 0 ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
                        .count());

        // Parallel & sequential mapKeyPartial / mapValuePartial
        final Map<String, Integer> src = new LinkedHashMap<>();
        src.put("a", 1);
        src.put("b", 2);
        src.put("c", 3);
        final Map<String, Integer> mappedParallel = EntryStream.of(src)
                .parallel(2)
                .mapKeyPartial((k, v) -> v >= 2 ? Optional.of(k.toUpperCase()) : Optional.empty())
                .mapValuePartial((k, v) -> v == 2 ? Optional.of(v * 10) : Optional.empty())
                .toMap();
        assertEquals(Collections.singletonMap("B", 20), mappedParallel);

        assertThrows(NullPointerException.class, () -> EntryStream.of("a", 1).mapKeyPartial(k -> null).toList());

        // Eager self-returning transform does not create a self-close cycle
        try (EntryStream<String, Integer> selfTransformed = EntryStream.of("k", 1).transform(s -> s)) {
            assertEquals(1, selfTransformed.count());
        }

        // groupBy with downstream finisher returning null produces {"a"=null} in HashMap, and throws NPE on ConcurrentHashMap;
        // duplicate keys where the first mapped value is null still throw IllegalStateException in toMap()
        final java.util.stream.Collector<Map.Entry<String, Integer>, ?, String> nullFinishingCollector = Collectors.collectingAndThen(Collectors.counting(),
                c -> null);
        assertEquals(Collections.singletonMap("a", (String) null), EntryStream.of("a", 1, "a", 2).groupBy(nullFinishingCollector).toMap());
        assertThrows(NullPointerException.class,
                () -> EntryStream.of("a", 1, "a", 2).groupBy(nullFinishingCollector, java.util.concurrent.ConcurrentHashMap::new).toMap());
        assertThrows(IllegalStateException.class, () -> EntryStream.of("a", (Integer) null, "a", 2).toMap());
    }

    @Test
    void testCollectorsJoiningBiMapMergeAndFlatMappingStreamClose() {
        // groupingBy + Collectors.joining works cleanly across multiple groups and parallel combine
        final Map<Integer, String> groupedJoined = Stream.of("aa", "bb", "c", "dd", "e")
                .parallel(2)
                .collect(Collectors.groupingBy(String::length, Collectors.joining(",", "[", "]")));
        assertEquals(2, groupedJoined.size());
        assertTrue(groupedJoined.get(1).length() == "[c,e]".length());

        // Collectors.toArray(Supplier) uses the supplier-provided destination array when large enough
        final String[] preallocated = new String[4];
        preallocated[3] = "sentinel";
        final String[] arrOut = Stream.of("x", "y").collect(Collectors.toArray(() -> preallocated));
        assertSame(preallocated, arrOut);
        assertEquals("x", arrOut[0]);
        assertEquals("y", arrOut[1]);
        assertNull(arrOut[2]);

        // summarizingBigInteger / summarizingBigDecimal reject null mapped value with clear NPE
        assertThrows(NullPointerException.class,
                () -> Stream.of("1", "bad").collect(Collectors.summarizingBigInteger(s -> "bad".equals(s) ? null : new BigInteger(s))));
        assertThrows(NullPointerException.class,
                () -> Stream.of("1.5", "bad").collect(Collectors.summarizingBigDecimal(s -> "bad".equals(s) ? null : new BigDecimal(s))));

        // Collectors.merge into BiMap rejects null mapped value consistently in both sequential and parallel modes
        assertThrows(IllegalArgumentException.class, () -> Stream.of("a").collect(Collectors.toMap(k -> k, k -> (String) null, (u, v) -> v, BiMap::new)));
        assertThrows(IllegalArgumentException.class,
                () -> Stream.of("a", "b").parallel(2).collect(Collectors.toMap(k -> k, k -> (String) null, (u, v) -> v, BiMap::new)));

        // flatMappingValueToMultimap & flatMappingKeyToMultimap close nested Streams on normal completion AND on failure
        final AtomicInteger closedNested = new AtomicInteger();
        final ListMultimap<String, Integer> mm = Stream.of("a", "b")
                .collect(Collectors.flatMappingValueToMultimap(s -> s, s -> Stream.of(1, 2).onClose(closedNested::incrementAndGet)));
        assertEquals(2, closedNested.get());
        assertEquals(Arrays.asList(1, 2), mm.get("a"));

        final AtomicBoolean nestedClosedOnError = new AtomicBoolean(false);
        assertThrows(IllegalStateException.class, () -> Stream.of("a").collect(Collectors.flatMappingKeyToMultimap(s -> Stream.of("k1", "k2").map(k -> {
            if ("k2".equals(k)) {
                throw new IllegalStateException("boom");
            }
            return k;
        }).onClose(() -> nestedClosedOnError.set(true)), s -> 1)));
        assertTrue(nestedClosedOnError.get(), "Nested stream must be closed when exception occurs during flatMappingKeyToMultimap");
    }

    @Test
    void testPrimitiveZipNextWithoutHasNextAndPaddedThreeIterators() {
        // Non-padded zip: calling next*() without prior hasNext() when B is exhausted must not consume A's next element
        final ByteIterator bA = ByteIterator.of((byte) 1, (byte) 2);
        final ByteIterator bZip = ByteStream.zip(bA, ByteIterator.empty(), (x, y) -> (byte) (x + y)).iterator();
        assertThrows(NoSuchElementException.class, bZip::nextByte);
        assertEquals((byte) 1, bA.nextByte());

        final CharIterator cA = CharIterator.of('a', 'b');
        final CharIterator cZip = CharStream.zip(cA, CharIterator.empty(), (x, y) -> x).iterator();
        assertThrows(NoSuchElementException.class, cZip::nextChar);
        assertEquals('a', cA.nextChar());

        final ShortIterator sA = ShortIterator.of((short) 10, (short) 20);
        final ShortIterator sZip = ShortStream.zip(sA, ShortIterator.empty(), (x, y) -> (short) (x + y)).iterator();
        assertThrows(NoSuchElementException.class, sZip::nextShort);
        assertEquals((short) 10, sA.nextShort());

        final IntIterator iA = IntIterator.of(10, 20);
        final IntIterator iZip = IntStream.zip(iA, IntIterator.of(1), IntIterator.empty(), (x, y, z) -> x + y + z).iterator();
        assertThrows(NoSuchElementException.class, iZip::nextInt);
        assertEquals(10, iA.nextInt());

        final LongIterator lA = LongIterator.of(100L, 200L);
        final LongIterator lZip = LongStream.zip(lA, LongIterator.empty(), Long::sum).iterator();
        assertThrows(NoSuchElementException.class, lZip::nextLong);
        assertEquals(100L, lA.nextLong());

        final FloatIterator fA = FloatIterator.of(1.5f, 2.5f);
        final FloatIterator fZip = FloatStream.zip(fA, FloatIterator.empty(), Float::sum).iterator();
        assertThrows(NoSuchElementException.class, fZip::nextFloat);
        assertEquals(1.5f, fA.nextFloat(), 0.0f);

        final DoubleIterator dA = DoubleIterator.of(1.5, 2.5);
        final DoubleIterator dZip = DoubleStream.zip(dA, DoubleIterator.of(1.0), DoubleIterator.empty(), (x, y, z) -> x + y + z).iterator();
        assertThrows(NoSuchElementException.class, dZip::nextDouble);
        assertEquals(1.5, dA.nextDouble(), 0.0);

        // Padded 3-iterator zip: direct next*() when all exhausted throws NoSuchElementException cleanly
        final DoubleIterator dPadded = DoubleStream
                .zip(DoubleIterator.of(1.0), DoubleIterator.empty(), DoubleIterator.of(10.0, 20.0), 0.0, 0.0, 0.0, (x, y, z) -> x + y + z)
                .iterator();
        assertEquals(11.0, dPadded.nextDouble(), 0.0);
        assertEquals(20.0, dPadded.nextDouble(), 0.0);
        assertThrows(NoSuchElementException.class, dPadded::nextDouble);
    }

    @Test
    void testPrimitiveArrayZipAndMergeReentrantCallbacks() {
        // Default-value array zip: a failing callback drops its pair, as every other zip (deep review 2026-12-04; the cursor used to
        // stay, and the pair was retried), and a re-entrant drain during toDoubleList() ends the bulk walk early
        final AtomicBoolean failOnce = new AtomicBoolean(true);
        final DoubleIterator zipIter = DoubleStream.zip(new double[] { 1.0, 2.0 }, new double[] { 10.0 }, 0.0, 5.0, (x, y) -> {
            if (failOnce.compareAndSet(true, false)) {
                throw new IllegalStateException("transient zip failure");
            }
            return x + y;
        }).iterator();
        assertThrows(IllegalStateException.class, zipIter::nextDouble);
        assertEquals(7.0, zipIter.nextDouble(), 0.0);
        assertFalse(zipIter.hasNext());

        final DoubleIterator[] zipBulkRef = new DoubleIterator[1];
        final AtomicBoolean drainedBulk = new AtomicBoolean(false);
        final DoubleStream zippedBulk = DoubleStream.zip(new double[] { 1.0, 2.0, 3.0 }, new double[] { 10.0 }, 0.0, 5.0, (x, y) -> {
            if (drainedBulk.compareAndSet(false, true)) {
                // the pair being computed has already been taken (deep review 2026-12-04): drain what is left
                while (zipBulkRef[0].hasNext()) {
                    zipBulkRef[0].nextDouble();
                }
            }
            return x + y;
        });
        zipBulkRef[0] = zippedBulk.iteratorEx();
        assertArrayEquals(new double[] { 11.0 }, ((DoubleIteratorEx) zipBulkRef[0]).toList().toArray(), 0.0);

        // 2-array merge: re-entrant drain inside nextSelector must not cause ArrayIndexOutOfBoundsException
        final IntIterator[] mergeIterRef = new IntIterator[1];
        final AtomicBoolean reenteredMerge = new AtomicBoolean(false);
        final IntStream merged = IntStream.merge(new int[] { 1 }, new int[] { 2 }, (x, y) -> {
            if (reenteredMerge.compareAndSet(false, true)) {
                while (mergeIterRef[0].hasNext()) {
                    mergeIterRef[0].nextInt();
                }
            }
            return x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND;
        });
        mergeIterRef[0] = merged.iterator();
        assertEquals(1, mergeIterRef[0].nextInt());
        assertFalse(mergeIterRef[0].hasNext());

        final DoubleIterator[] dMergeRef = new DoubleIterator[1];
        final AtomicBoolean reenteredDoubleMerge = new AtomicBoolean(false);
        final DoubleStream dMerged = DoubleStream.merge(new double[] { 1.0 }, new double[] { 2.0 }, (x, y) -> {
            if (reenteredDoubleMerge.compareAndSet(false, true)) {
                while (dMergeRef[0].hasNext()) {
                    dMergeRef[0].nextDouble();
                }
            }
            return x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND;
        });
        dMergeRef[0] = dMerged.iterator();
        assertEquals(1.0, dMergeRef[0].nextDouble(), 0.0);
        assertFalse(dMergeRef[0].hasNext());
    }

    @Test
    void testPrimitiveFromJdkParallelStreamSequentialExecution() {
        final Thread callerThread = Thread.currentThread();

        final Set<Thread> intThreads = ConcurrentHashMap.newKeySet();
        final int[] ints = IntStream.from(java.util.stream.IntStream.range(0, 64).parallel().peek(v -> intThreads.add(Thread.currentThread())))
                .sequential()
                .toArray();
        assertEquals(64, ints.length);
        assertEquals(Collections.singleton(callerThread), intThreads);

        final Set<Thread> longThreads = ConcurrentHashMap.newKeySet();
        final long longSum = LongStream.from(java.util.stream.LongStream.range(0, 64).parallel().peek(v -> longThreads.add(Thread.currentThread())))
                .sequential()
                .sum();
        assertEquals(63L * 64L / 2L, longSum);
        assertEquals(Collections.singleton(callerThread), longThreads);

        final Set<Thread> doubleThreads = ConcurrentHashMap.newKeySet();
        final double[] doubles = DoubleStream
                .from(java.util.stream.DoubleStream.iterate(1.0, d -> d + 1.0).limit(64).parallel().peek(v -> doubleThreads.add(Thread.currentThread())))
                .sequential()
                .toDoubleList()
                .toArray();
        assertEquals(64, doubles.length);
        assertEquals(Collections.singleton(callerThread), doubleThreads);
    }

    @Test
    void testPrimitiveConcatSnapshotFlattenAdvanceRepeatAndIoFactories() throws Exception {
        // concat(List<double[]>) iterates lazily over the list and supports skip + count + toList + toArray
        final List<double[]> chunks = new ArrayList<>();
        chunks.add(new double[] { 1.0, 2.0 });
        chunks.add(new double[] { 3.0, 4.0, 5.0 });
        assertArrayEquals(new double[] { 2.0, 3.0, 4.0, 5.0 }, DoubleStream.concat(chunks).skip(1).toArray(), 0.0);
        assertEquals(4L, DoubleStream.concat(chunks).skip(1).count());
        assertArrayEquals(new double[] { 2.0, 3.0, 4.0, 5.0 }, DoubleStream.concat(chunks).skip(1).toDoubleList().toArray(), 0.0);

        // concat(Collection<DoubleStream>) re-entrant close handler safety
        final DoubleIterator[] concatStreamIter = new DoubleIterator[1];
        final AtomicInteger s1CloseCount = new AtomicInteger();
        final DoubleStream s1 = DoubleStream.of(1.0).onClose(() -> {
            s1CloseCount.incrementAndGet();
            concatStreamIter[0].hasNext();
        });
        final DoubleStream s2 = DoubleStream.of(2.0, 3.0);
        final DoubleStream sConcat = DoubleStream.concat(Arrays.asList(s1, s2));
        concatStreamIter[0] = sConcat.iterator();
        assertEquals(1.0, concatStreamIter[0].nextDouble(), 0.0);
        assertEquals(2.0, concatStreamIter[0].nextDouble(), 0.0);
        assertEquals(3.0, concatStreamIter[0].nextDouble(), 0.0);
        assertFalse(concatStreamIter[0].hasNext());
        assertEquals(1, s1CloseCount.get());
        sConcat.close();

        // flatten count() and aligned flatten skip/advance()
        final double[][] jagged = { { 1.0, 2.0, 3.0 }, null, { 4.0 } };
        assertEquals(4L, DoubleStream.flatten(jagged, true).count());
        assertArrayEquals(new double[] { 2.0, 0.0, 0.0, 3.0, 0.0, 0.0 }, DoubleStream.flatten(jagged, 0.0, true).skip(3).toArray(), 0.0);
        assertArrayEquals(new double[] { 0.0, 0.0, 4.0, 0.0, 0.0 }, DoubleStream.flatten(jagged, 0.0, false).skip(4).toArray(), 0.0);

        // repeat sorted flag (true for finite, false for NaN) and toList() fast path
        assertTrue(DoubleStream.repeat(2.5, 15).isSorted());
        assertFalse(DoubleStream.repeat(Double.NaN, 15).isSorted());
        assertTrue(FloatStream.repeat(2.5f, 5).isSorted());
        assertFalse(FloatStream.repeat(Float.NaN, 5).isSorted());
        assertEquals(15, DoubleStream.repeat(2.5, 15).toDoubleList().size());

        // IntStream.ofIndices reads live source length lazily during traversal
        final StringBuilder sb = new StringBuilder("a");
        final IntStream idxStream = IntStream.ofIndices(sb, (s, from) -> s.indexOf("a", from));
        sb.append("ba");
        assertArrayEquals(new int[] { 0, 2 }, idxStream.toArray());

        // ByteStream.of(InputStream) & CharStream.of(Reader) bulk toArray / toList + closeWhenDone
        final AtomicBoolean inClosed = new AtomicBoolean(false);
        final ByteArrayInputStream bais = new ByteArrayInputStream(new byte[] { 10, 20, 30, 40 }) {
            @Override
            public void close() throws java.io.IOException {
                inClosed.set(true);
                super.close();
            }
        };
        assertArrayEquals(new byte[] { 10, 20, 30, 40 }, ByteStream.of(bais, true).toByteList().toArray());
        assertTrue(inClosed.get());

        final AtomicBoolean readerClosed = new AtomicBoolean(false);
        final StringReader reader = new StringReader("hello") {
            @Override
            public void close() {
                readerClosed.set(true);
                super.close();
            }
        };
        assertArrayEquals("hello".toCharArray(), CharStream.of(reader, true).toCharList().toArray());
        assertTrue(readerClosed.get());

        // Deprecated flattmap closes stream on null/non-null mapper before throwing UnsupportedOperationException
        final AtomicBoolean closedOnDeprecatedFlattmap = new AtomicBoolean(false);
        final IntStream deprecatedTarget = IntStream.of(1, 2).onClose(() -> closedOnDeprecatedFlattmap.set(true));
        assertThrows(UnsupportedOperationException.class, () -> deprecatedTarget.flattmap(null));
        assertTrue(closedOnDeprecatedFlattmap.get());
    }

    @Test
    void testWave5AbstractPrimitiveStreams() {
        // skipUntil null predicate validation across primitive streams
        assertThrows(IllegalArgumentException.class, () -> ByteStream.of((byte) 1).skipUntil(null));
        assertThrows(IllegalArgumentException.class, () -> CharStream.of('a').skipUntil(null));
        assertThrows(IllegalArgumentException.class, () -> ShortStream.of((short) 1).skipUntil(null));
        assertThrows(IllegalArgumentException.class, () -> IntStream.of(1).skipUntil(null));
        assertThrows(IllegalArgumentException.class, () -> LongStream.of(1L).skipUntil(null));
        assertThrows(IllegalArgumentException.class, () -> FloatStream.of(1.0f).skipUntil(null));
        assertThrows(IllegalArgumentException.class, () -> DoubleStream.of(1.0).skipUntil(null));

        // collapse(collapsible, merger): repeated hasNext() must not re-evaluate callbacks
        final AtomicInteger predCalls = new AtomicInteger();
        final AtomicInteger mergeCalls = new AtomicInteger();
        final IntIterator collapsed = IntStream.of(IntIterator.of(1, 2, 10, 11)).collapse((a, b) -> {
            predCalls.incrementAndGet();
            return b - a == 1;
        }, (a, b) -> {
            mergeCalls.incrementAndGet();
            return a + b;
        }).iterator();
        assertTrue(collapsed.hasNext());
        assertTrue(collapsed.hasNext());
        assertTrue(collapsed.hasNext());
        assertEquals(3, collapsed.nextInt());
        assertTrue(collapsed.hasNext());
        assertTrue(collapsed.hasNext());
        assertEquals(21, collapsed.nextInt());
        assertFalse(collapsed.hasNext());
        assertEquals(3, predCalls.get());
        assertEquals(2, mergeCalls.get());

        // scan overloads: direct next*() without prior hasNext()
        final IntIterator scanNoInit = IntStream.of(IntIterator.of(2, 3, 4)).scan(Integer::sum).iterator();
        assertEquals(2, scanNoInit.nextInt());
        assertEquals(5, scanNoInit.nextInt());
        assertEquals(9, scanNoInit.nextInt());
        assertThrows(NoSuchElementException.class, scanNoInit::nextInt);

        final LongIterator scanInitIncluded = LongStream.of(LongIterator.of(10L, 20L)).scan(5L, true, Long::sum).iterator();
        assertEquals(5L, scanInitIncluded.nextLong());
        assertEquals(15L, scanInitIncluded.nextLong());
        assertEquals(35L, scanInitIncluded.nextLong());
        assertThrows(NoSuchElementException.class, scanInitIncluded::nextLong);

        final DoubleIterator scanEmptyIncluded = DoubleStream.of(DoubleIterator.empty()).scan(7.5, true, Double::sum).iterator();
        assertEquals(7.5, scanEmptyIncluded.nextDouble(), 0.0);
        assertThrows(NoSuchElementException.class, scanEmptyIncluded::nextDouble);

        // step(1) preserves sorted flag on iterator-backed sorted stream
        assertTrue(IntStream.of(IntIterator.of(3, 1, 2)).sorted().step(1).isSorted());

        // intersection / difference with empty collection closes stream
        final AtomicBoolean interClosed = new AtomicBoolean(false);
        assertArrayEquals(new int[0], IntStream.of(1, 2, 3).onClose(() -> interClosed.set(true)).intersection(Collections.emptyList()).toArray());
        assertTrue(interClosed.get());

        final AtomicBoolean diffClosed = new AtomicBoolean(false);
        assertArrayEquals(new long[] { 1L, 2L }, LongStream.of(1L, 2L).onClose(() -> diffClosed.set(true)).difference(Collections.emptyList()).toArray());
        assertTrue(diffClosed.get());

        // percentiles closes stream on empty, normal, and NaN failure
        final AtomicBoolean pctEmptyClosed = new AtomicBoolean(false);
        assertFalse(DoubleStream.empty().onClose(() -> pctEmptyClosed.set(true)).percentiles().isPresent());
        assertTrue(pctEmptyClosed.get());

        final AtomicBoolean pctFailClosed = new AtomicBoolean(false);
        assertThrows(RuntimeException.class, () -> FloatStream.of(new FloatIterator() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public float nextFloat() {
                throw new RuntimeException("boom");
            }
        }).onClose(() -> pctFailClosed.set(true)).percentiles());
        assertTrue(pctFailClosed.get());

        // shuffled and sorted toList / toArray
        final int[] sortedArr = IntStream.of(5, 1, 4, 2, 3).shuffled(new Random(42)).sorted().toIntList().toArray();
        assertArrayEquals(new int[] { 1, 2, 3, 4, 5 }, sortedArr);
    }

    @Test
    void testWave5ArrayPrimitiveStreams() {
        // 3-arg constructor runs closeHandlers on null array; 5-arg range constructor normalizes null array to EMPTY_*_ARRAY
        final AtomicBoolean nullCtorClosed = new AtomicBoolean(false);
        final List<StreamBase.LocalRunnable> handlers = Collections.singletonList(StreamBase.LocalRunnable.wrap((Runnable) () -> nullCtorClosed.set(true)));
        assertThrows(NullPointerException.class, () -> new ArrayIntStream(null, true, handlers));
        assertTrue(nullCtorClosed.get());

        try (ArrayDoubleStream emptyNullRange = new ArrayDoubleStream(null, 0, 0, true, null)) {
            assertEquals(0L, emptyNullRange.toJdkStream().count());
        }

        // Zero-boxing topNatural (naturalOrder / primitive comparator) + Float/Double -0.0 and NaN ordering
        final int[] topInts = IntStream.of(7, 1, 9, 3, 5, 8, 2, 6, 4).top(3, Comparator.naturalOrder()).sorted().toArray();
        assertArrayEquals(new int[] { 7, 8, 9 }, topInts);

        final short[] topShorts = ShortStream.of((short) 10, (short) -5, (short) 30, (short) 20, (short) 15)
                .top(2, Comparator.naturalOrder())
                .sorted()
                .toArray();
        assertArrayEquals(new short[] { 20, 30 }, topShorts);

        final long[] topLongs = LongStream.of(100L, 5L, 50L, 200L, 150L).top(2).sorted().toArray();
        assertArrayEquals(new long[] { 150L, 200L }, topLongs);

        final float[] topFloats = FloatStream.of(-0.0f, -1.0f, +0.0f, Float.NaN, 2.0f).top(2).sorted().toArray();
        assertEquals(2.0f, topFloats[0], 0.0f);
        assertTrue(Float.isNaN(topFloats[1]));

        final double[] topDoubles = DoubleStream.of(-0.0, +0.0, -5.0).top(1, Comparator.naturalOrder()).toArray();
        assertEquals(Double.doubleToRawLongBits(+0.0), Double.doubleToRawLongBits(topDoubles[0]));

        // Sorted stream top() O(1) tail slice with Comparator.naturalOrder()
        assertArrayEquals(new int[] { 4, 5 }, IntStream.of(1, 2, 3, 4, 5).sorted().top(2, Comparator.naturalOrder()).toArray());

        // ArrayShortStream distinct() both small (< 256) and bitset (>= 256) paths
        final short[] largeShorts = new short[300];
        for (int i = 0; i < 300; i++) {
            largeShorts[i] = (short) (i % 150);
        }
        assertEquals(150, ShortStream.of(largeShorts).distinct().toArray().length);
        assertEquals(3, ShortStream.of((short) 3, (short) 1, (short) 3, (short) 2).distinct().toArray().length);

        // ArrayByteStream & ArrayCharStream distinct()
        assertArrayEquals(new byte[] { 3, 1, 2 }, ByteStream.of((byte) 3, (byte) 1, (byte) 3, (byte) 2).distinct().toArray());
        assertArrayEquals(new char[] { 'b', 'a', 'c' }, CharStream.of('b', 'a', 'b', 'c').distinct().toArray());

        // cycled() & cycled(rounds): O(1) skip/advance, count, and overflow detection
        assertArrayEquals(new int[] { 2, 3, 1, 2 }, IntStream.of(1, 2, 3).cycled().skip(1_000_000L).limit(4).toArray());
        assertArrayEquals(new long[] { 20L, 10L, 20L }, LongStream.of(10L, 20L).cycled(5).skip(7).toArray());
        assertEquals(6L, DoubleStream.of(1.0, 2.0, 3.0).cycled(3).skip(3).count());
        assertThrows(ArithmeticException.class, () -> IntStream.of(1, 2).cycled(Long.MAX_VALUE).count());
        assertEquals(0L, FloatStream.empty().cycled().count());

        // appendIfEmpty: closing stream before traversal must not invoke supplier; toIntList() delegates cleanly
        final AtomicBoolean fallbackSupplierCalled = new AtomicBoolean(false);
        final IntStream appended = IntStream.empty().appendIfEmpty(() -> {
            fallbackSupplierCalled.set(true);
            return IntStream.of(1, 2, 3);
        });
        appended.close();
        assertFalse(fallbackSupplierCalled.get());
        assertArrayEquals(new int[] { 7, 8 }, IntStream.empty().appendIfEmpty(() -> IntStream.of(7, 8)).toIntList().toArray());

        // groupTo: a downstream supplier that returns null is called again for every element of that key (r144 behaviour,
        // as with JDK groupingBy: a null container is never cached); IDENTITY_FINISH skips finisher
        final AtomicInteger nullContainerSupplierCalls = new AtomicInteger();
        final Collector<Integer, Object, String> nullableContainerCollector = Collector.of(() -> {
            nullContainerSupplierCalls.incrementAndGet();
            return null;
        }, (acc, v) -> {
            // no-op on null container
        }, (a, b) -> a, acc -> "done");
        final Map<Integer, String> groupedNull = IntStream.of(1, 1, 1).groupTo(x -> x, nullableContainerCollector);
        assertEquals("done", groupedNull.get(1));
        assertEquals(3, nullContainerSupplierCalls.get());

        final Collector<Double, List<Double>, List<Double>> identityFinishCollector = new Collector<>() {
            @Override
            public java.util.function.Supplier<List<Double>> supplier() {
                return ArrayList::new;
            }

            @Override
            public java.util.function.BiConsumer<List<Double>, Double> accumulator() {
                return List::add;
            }

            @Override
            public java.util.function.BinaryOperator<List<Double>> combiner() {
                return (a, b) -> {
                    a.addAll(b);
                    return a;
                };
            }

            @Override
            public java.util.function.Function<List<Double>, List<Double>> finisher() {
                throw new AssertionError("IDENTITY_FINISH collector must not invoke finisher()");
            }

            @Override
            public Set<Characteristics> characteristics() {
                return EnumSet.of(Characteristics.IDENTITY_FINISH);
            }
        };
        final Map<Integer, List<Double>> groupedIdentity = DoubleStream.of(1.5, 2.5).groupTo(d -> 1, identityFinishCollector);
        assertEquals(Arrays.asList(1.5, 2.5), groupedIdentity.get(1));

        // map / mapToObj / as*Stream / step / onEach toList() & toArray(null) NPE check
        assertEquals(Arrays.asList("1", "2"), IntStream.of(1, 2).mapToObj(String::valueOf).toList());
        try (Stream<String> mapped = IntStream.of(1, 2).mapToObj(String::valueOf)) {
            assertThrows(NullPointerException.class, () -> mapped.iteratorEx().toArray((String[]) null));
        }
        assertArrayEquals(new double[] { 1.0, 3.0 }, IntStream.of(1, 2, 3, 4).step(2).asDoubleStream().toDoubleList().toArray(), 0.0);
    }

    @Test
    void testWave6AIteratorPrimitiveStreams() {
        // Null-iterator constructor closes closeHandlers across all 7 Iterator*Stream classes
        final AtomicInteger closedCount = new AtomicInteger();
        final Runnable countClose = closedCount::incrementAndGet;
        assertThrows(IllegalArgumentException.class,
                () -> new IteratorByteStream((ByteIterator) null, Collections.singletonList(StreamBase.LocalRunnable.wrap(countClose))));
        assertThrows(IllegalArgumentException.class,
                () -> new IteratorCharStream((CharIterator) null, Collections.singletonList(StreamBase.LocalRunnable.wrap(countClose))));
        assertThrows(IllegalArgumentException.class,
                () -> new IteratorShortStream((ShortIterator) null, Collections.singletonList(StreamBase.LocalRunnable.wrap(countClose))));
        assertThrows(IllegalArgumentException.class,
                () -> new IteratorIntStream((IntIterator) null, Collections.singletonList(StreamBase.LocalRunnable.wrap(countClose))));
        assertThrows(IllegalArgumentException.class,
                () -> new IteratorLongStream((LongIterator) null, Collections.singletonList(StreamBase.LocalRunnable.wrap(countClose))));
        assertThrows(IllegalArgumentException.class,
                () -> new IteratorFloatStream((FloatIterator) null, Collections.singletonList(StreamBase.LocalRunnable.wrap(countClose))));
        assertThrows(IllegalArgumentException.class,
                () -> new IteratorDoubleStream((DoubleIterator) null, Collections.singletonList(StreamBase.LocalRunnable.wrap(countClose))));
        assertEquals(7, closedCount.get());

        // distinct() across all 7 primitive iterator streams (boolean[256], BitSet(65536), boolean[65536], Set incl. -0.0/+0.0/NaN)
        assertArrayEquals(new byte[] { Byte.MIN_VALUE, 0, Byte.MAX_VALUE },
                ByteStream.of(ByteIterator.of(Byte.MIN_VALUE, (byte) 0, Byte.MAX_VALUE, Byte.MIN_VALUE, (byte) 0)).distinct().toArray());
        assertArrayEquals(new char[] { 'z', 'a', '\uFFFF' }, CharStream.of(CharIterator.of('z', 'a', 'z', '\uFFFF', 'a')).distinct().toArray());
        assertArrayEquals(new short[] { Short.MIN_VALUE, 0, Short.MAX_VALUE },
                ShortStream.of(ShortIterator.of(Short.MIN_VALUE, (short) 0, Short.MAX_VALUE, Short.MIN_VALUE, (short) 0)).distinct().toArray());
        assertArrayEquals(new int[] { 4, 2, 1 }, IntStream.of(IntIterator.of(4, 2, 4, 1, 2)).distinct().toArray());
        assertArrayEquals(new long[] { 9L, 3L, 1L }, LongStream.of(LongIterator.of(9L, 3L, 9L, 1L)).distinct().toArray());

        final float[] distinctFloats = FloatStream.of(FloatIterator.of(-0.0f, +0.0f, -0.0f, Float.NaN, Float.NaN, 1.5f)).distinct().toArray();
        assertEquals(4, distinctFloats.length);
        assertEquals(Float.floatToRawIntBits(-0.0f), Float.floatToRawIntBits(distinctFloats[0]));
        assertEquals(Float.floatToRawIntBits(+0.0f), Float.floatToRawIntBits(distinctFloats[1]));
        assertTrue(Float.isNaN(distinctFloats[2]));
        assertEquals(1.5f, distinctFloats[3], 0.0f);

        final double[] distinctDoubles = DoubleStream.of(DoubleIterator.of(-0.0, +0.0, -0.0, Double.NaN, Double.NaN, 2.5)).distinct().toArray();
        assertEquals(4, distinctDoubles.length);
        assertEquals(Double.doubleToRawLongBits(-0.0), Double.doubleToRawLongBits(distinctDoubles[0]));
        assertEquals(Double.doubleToRawLongBits(+0.0), Double.doubleToRawLongBits(distinctDoubles[1]));
        assertTrue(Double.isNaN(distinctDoubles[2]));
        assertEquals(2.5, distinctDoubles[3], 0.0);

        // skip(n).to*List() and skip(n).toArray() preserve close lifecycle
        final AtomicBoolean skipClosed = new AtomicBoolean(false);
        assertArrayEquals(new int[] { 3, 4, 5 }, IntStream.of(IntIterator.of(1, 2, 3, 4, 5)).onClose(() -> skipClosed.set(true)).skip(2).toIntList().toArray());
        assertTrue(skipClosed.get());

        // top(n, Comparator.naturalOrder()) fast path on unsorted & sorted iterator streams
        assertArrayEquals(new int[] { 8, 9 }, IntStream.of(IntIterator.of(5, 9, 1, 8, 3)).top(2, Comparator.naturalOrder()).sorted().toArray());
        assertArrayEquals(new long[] { 40L, 50L },
                LongStream.of(LongIterator.of(10L, 20L, 30L, 40L, 50L)).sorted().top(2, Comparator.naturalOrder()).toArray());

        // kthLargest: histogram (Byte/Char/Short) and primitive min-heap (Int/Long/Float/Double incl. NaN & -0.0/+0.0)
        assertEquals((byte) 10, ByteStream.of(ByteIterator.of((byte) -5, (byte) 20, (byte) 10, (byte) 0)).kthLargest(2).orElseThrow());
        assertEquals('x', CharStream.of(CharIterator.of('a', 'z', 'x', 'm')).kthLargest(2).orElseThrow());
        assertEquals((short) 200, ShortStream.of(ShortIterator.of((short) -100, (short) 300, (short) 200, (short) 50)).kthLargest(2).orElseThrow());
        assertEquals(7, IntStream.of(IntIterator.of(3, 9, 1, 7, 5, 8)).kthLargest(3).orElseThrow());
        assertEquals(70L, LongStream.of(LongIterator.of(30L, 90L, 10L, 70L, 50L, 80L)).kthLargest(3).orElseThrow());
        assertTrue(Float.isNaN(FloatStream.of(FloatIterator.of(1.0f, Float.NaN, 5.0f)).kthLargest(1).orElseThrow()));
        assertEquals(Double.doubleToRawLongBits(+0.0),
                Double.doubleToRawLongBits(DoubleStream.of(DoubleIterator.of(-0.0, +0.0, -2.0)).kthLargest(1).orElseThrow()));

        // appendIfEmpty & ifEmpty toArray() / to*List(), plus a throwing supplier invoked only once:
        // the failure is cached and the same exception is rethrown on retry (never a silently empty stream)
        assertArrayEquals(new int[] { 11, 22 }, IntStream.of(IntIterator.empty()).appendIfEmpty(() -> IntStream.of(11, 22)).toIntList().toArray());
        final AtomicInteger ifEmptyActionRuns = new AtomicInteger();
        assertArrayEquals(new long[0], LongStream.of(LongIterator.empty()).ifEmpty(ifEmptyActionRuns::incrementAndGet).toLongList().toArray());
        assertEquals(1, ifEmptyActionRuns.get());

        final AtomicInteger throwingSupplierCalls = new AtomicInteger();
        final IntIterator throwingFallbackIter = IntStream.of(IntIterator.empty()).appendIfEmpty(() -> {
            throwingSupplierCalls.incrementAndGet();
            throw new IllegalStateException("supplier failed");
        }).iterator();
        final IllegalStateException firstFailure = assertThrows(IllegalStateException.class, throwingFallbackIter::hasNext);
        assertSame(firstFailure, assertThrows(IllegalStateException.class, throwingFallbackIter::hasNext));
        assertEquals(1, throwingSupplierCalls.get());
    }

    @Test
    @SuppressWarnings("deprecation")
    void testWave6BParallelArrayPrimitiveStreams() throws Exception {
        final ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            // Deadlock-free sequential() + close() and full close-handler propagation
            for (int i = 0; i < 50; i++) {
                final AtomicBoolean h1 = new AtomicBoolean(false);
                final AtomicBoolean h2 = new AtomicBoolean(false);
                final IntStream p = IntStream.of(1, 2, 3, 4, 5, 6, 7, 8).parallel(2).onClose(() -> h1.set(true));
                final IntStream seq = p.sequential().onClose(() -> h2.set(true));
                final CountDownLatch start = new CountDownLatch(1);
                final Future<?> f1 = pool.submit(() -> {
                    try {
                        start.await();
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    p.close();
                });
                final Future<?> f2 = pool.submit(() -> {
                    try {
                        start.await();
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    seq.close();
                });
                start.countDown();
                f1.get(5, TimeUnit.SECONDS);
                f2.get(5, TimeUnit.SECONDS);
                assertTrue(h1.get());
                assertTrue(h2.get());
            }

            // Caller holding synchronized(backingArray) during SplitStrategy.ITERATOR terminal ops must NOT deadlock
            final int[] sharedInts = { 1, 2, 3, 4, 5, 6, 7, 8 };
            final BaseStream.ParallelSettings iterSettings = new BaseStream.ParallelSettings(2, BaseStream.SplitStrategy.ITERATOR, null);
            synchronized (sharedInts) {
                final Future<Integer> reduceFuture = pool.submit(() -> IntStream.of(sharedInts).parallel(iterSettings).reduce(0, Integer::sum));
                assertEquals(36, reduceFuture.get(5, TimeUnit.SECONDS));

                final Future<Boolean> anyMatchFuture = pool.submit(() -> IntStream.of(sharedInts).parallel(iterSettings).anyMatch(x -> x == 7));
                assertTrue(anyMatchFuture.get(5, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }

        // SplitStrategy.ARRAY vs ITERATOR across filter, map, flatMap, flatMapArray
        final BaseStream.ParallelSettings arraySettings = new BaseStream.ParallelSettings(3, BaseStream.SplitStrategy.ARRAY, null);
        final BaseStream.ParallelSettings iterSettings = new BaseStream.ParallelSettings(3, BaseStream.SplitStrategy.ITERATOR, null);
        assertArrayEquals(new int[] { 4, 8, 12 },
                IntStream.of(1, 2, 3, 4, 5, 6).parallel(arraySettings).filter(x -> x % 2 == 0).map(x -> x * 2).sorted().toArray());
        assertArrayEquals(new int[] { 4, 8, 12 },
                IntStream.of(1, 2, 3, 4, 5, 6).parallel(iterSettings).filter(x -> x % 2 == 0).map(x -> x * 2).sorted().toArray());
        assertArrayEquals(new int[] { 1, 2, 3, 10, 20, 30 },
                IntStream.of(1, 2, 3).parallel(iterSettings).flatMap(x -> IntStream.of(x)).flatMapArray(x -> new int[] { x, x * 10 }).sorted().toArray());
        assertArrayEquals(new int[] { 1, 2, 3, 10, 20, 30 },
                IntStream.of(1, 2, 3).parallel(iterSettings).flatMapArray(x -> new int[] { x, x * 10 }).sorted().toArray());

        // takeWhile under parallel execution
        final int[] taken = IntStream.range(0, 50).parallel(4).takeWhile(x -> x < 10).sorted().toArray();
        for (final int v : taken) {
            assertTrue(v < 10);
        }

        // reduce(identity, op) and reduce(op) across empty, single-element, and multi-element parallel streams
        assertEquals(10, IntStream.empty().parallel(4).reduce(10, Integer::sum));
        assertEquals(15, IntStream.of(5).parallel(4).reduce(10, Integer::sum));
        assertEquals(21L, LongStream.of(3L, 7L).parallel(4).reduce(1L, (a, b) -> a * b));
        assertEquals(8.75, DoubleStream.of(2.5, 3.5).parallel(4).reduce(1.0, (a, b) -> a * b), 1e-9);
        assertEquals((byte) 17, ByteStream.of((byte) 7).parallel(4).reduce((byte) 10, (a, b) -> (byte) (a + b)));
        assertEquals((short) 19, ShortStream.of((short) 9).parallel(4).reduce((short) 10, (a, b) -> (short) (a + b)));
        assertEquals((char) 15, CharStream.of((char) 5).parallel(4).reduce((char) 10, (a, b) -> (char) (a + b)));
        assertEquals(14.0f, FloatStream.of(4.0f).parallel(4).reduce(10.0f, Float::sum), 1e-6f);
        assertEquals(21, IntStream.of(1, 2, 3, 4, 5, 6).parallel(4).reduce(Integer::sum).orElseThrow());

        // Direct primitive parallel toMap & groupTo: SplitStrategy.ARRAY encounter order, null-container collector, IDENTITY_FINISH
        final Map<Integer, List<Integer>> orderedGroups = IntStream.of(1, 2, 3, 4, 5, 6)
                .parallel(arraySettings)
                .groupTo(x -> x % 2, java.util.stream.Collectors.toList(), LinkedHashMap::new);
        assertEquals(Arrays.asList(1, 3, 5), orderedGroups.get(1));
        assertEquals(Arrays.asList(2, 4, 6), orderedGroups.get(0));

        final AtomicInteger nullContainerCalls = new AtomicInteger();
        final Collector<Long, Object, String> nullContainerCollector = Collector.of(() -> {
            nullContainerCalls.incrementAndGet();
            return null;
        }, (acc, v) -> {
            // no-op
        }, (a, b) -> a, acc -> "ok");
        final Map<Long, String> nullGrouped = LongStream.of(1L, 1L, 1L).parallel(iterSettings).groupTo(x -> x, nullContainerCollector);
        assertEquals("ok", nullGrouped.get(1L));

        final Map<Integer, Integer> mappedInts = IntStream.of(1, 2, 3, 2).parallel(3).toMap(x -> x, x -> x * 10, Integer::sum);
        assertEquals(40, mappedInts.get(2));

        // Padded zipWith when 'this' has 0 or 1 element in parallel mode
        assertArrayEquals(new int[] { 101, 102, 103 }, IntStream.empty().parallel(3).zipWith(IntStream.of(1, 2, 3), 100, 0, Integer::sum).sorted().toArray());
        assertArrayEquals(new int[] { 11, 102, 103 }, IntStream.of(10).parallel(3).zipWith(IntStream.of(1, 2, 3), 100, 0, Integer::sum).sorted().toArray());
    }

    @Test
    void testWave6CParallelIteratorPrimitiveStreams() throws Exception {
        // Null-iterator, negative-maxThreadNum, and already-closed-stream constructors close closeHandlers without leaking
        final AtomicInteger ctorClosed = new AtomicInteger();
        final Runnable onCtorClose = ctorClosed::incrementAndGet;
        final Deque<StreamBase.LocalRunnable> handlers1 = new StreamBase.LocalArrayDeque<>(1);
        handlers1.add(StreamBase.LocalRunnable.wrap(onCtorClose));
        assertThrows(IllegalArgumentException.class,
                () -> new ParallelIteratorIntStream((IntIterator) null, false, 2, BaseStream.SplitStrategy.ITERATOR, null, false, handlers1));
        assertEquals(1, ctorClosed.get());

        final Deque<StreamBase.LocalRunnable> handlers2 = new StreamBase.LocalArrayDeque<>(1);
        handlers2.add(StreamBase.LocalRunnable.wrap(onCtorClose));
        assertThrows(IllegalArgumentException.class,
                () -> new ParallelIteratorIntStream(IntIterator.of(1, 2), false, -1, BaseStream.SplitStrategy.ITERATOR, null, false, handlers2));
        assertEquals(2, ctorClosed.get());

        final IntStream closedSrc = IntStream.of(1, 2);
        closedSrc.close();
        final Deque<StreamBase.LocalRunnable> handlers3 = new StreamBase.LocalArrayDeque<>(1);
        handlers3.add(StreamBase.LocalRunnable.wrap(onCtorClose));
        assertThrows(IllegalStateException.class,
                () -> new ParallelIteratorIntStream(closedSrc, false, 2, BaseStream.SplitStrategy.ITERATOR, null, false, handlers3));
        assertEquals(3, ctorClosed.get());

        // sequential() + close() lifecycle: handlers added before and after sequential() both run, s is marked closed, no deadlock
        final AtomicBoolean beforeSeqHandler = new AtomicBoolean(false);
        final AtomicBoolean afterSeqHandler = new AtomicBoolean(false);
        final IntStream parIter = IntStream.of(IntIterator.of(1, 2, 3, 4)).parallel(2).onClose(() -> beforeSeqHandler.set(true));
        final IntStream seqIter = parIter.sequential().onClose(() -> afterSeqHandler.set(true));
        assertEquals(10, parIter.sum());
        assertTrue(beforeSeqHandler.get());
        assertTrue(afterSeqHandler.get());
        assertThrows(IllegalStateException.class, seqIter::count);

        final ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int i = 0; i < 50; i++) {
                final LongStream p = LongStream.of(LongIterator.of(1L, 2L, 3L, 4L)).parallel(2);
                final LongStream s = p.sequential();
                final CountDownLatch start = new CountDownLatch(1);
                final Future<?> f1 = pool.submit(() -> {
                    try {
                        start.await();
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    p.close();
                });
                final Future<?> f2 = pool.submit(() -> {
                    try {
                        start.await();
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    s.close();
                });
                start.countDown();
                f1.get(5, TimeUnit.SECONDS);
                f2.get(5, TimeUnit.SECONDS);
            }

            // Multi-stage ParallelIteratorLongStream pipeline must not deadlock on PrimitiveRing monitor
            final Future<long[]> multiStageLong = pool.submit(() -> LongStream.of(LongIterator.of(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L))
                    .parallel(4)
                    .map(x -> x * 2)
                    .filter(x -> x > 4)
                    .map(x -> x + 1)
                    .limit(3)
                    .toArray());
            assertEquals(3, multiStageLong.get(10, TimeUnit.SECONDS).length);
        } finally {
            pool.shutdownNow();
        }

        // takeWhile stops pulling once hasMore is false
        final int[] takenIter = IntStream.of(IntStream.range(0, 100).iterator()).parallel(4).takeWhile(x -> x < 8).toArray();
        for (final int v : takenIter) {
            assertTrue(v < 8);
        }

        // reduce(identity, op) across all 7 ParallelIterator*Stream types + 1-arg reduce exception propagation
        assertEquals((byte) 12, ByteStream.of(ByteIterator.of((byte) 5, (byte) 7)).parallel(4).reduce((byte) 0, (a, b) -> (byte) (a + b)));
        assertEquals((char) 13, CharStream.of(CharIterator.of((char) 6, (char) 7)).parallel(4).reduce((char) 0, (a, b) -> (char) (a + b)));
        assertEquals((short) 15, ShortStream.of(ShortIterator.of((short) 7, (short) 8)).parallel(4).reduce((short) 0, (a, b) -> (short) (a + b)));
        assertEquals(0, IntStream.of(IntIterator.empty()).parallel(4).reduce(0, Integer::sum));
        assertEquals(18, IntStream.of(IntIterator.of(8, 10)).parallel(4).reduce(0, Integer::sum));
        assertEquals(19L, LongStream.of(LongIterator.of(9L, 10L)).parallel(4).reduce(0L, Long::sum));
        assertEquals(8.0f, FloatStream.of(FloatIterator.of(3.5f, 4.5f)).parallel(4).reduce(0.0f, Float::sum), 1e-6f);
        assertEquals(10.0, DoubleStream.of(DoubleIterator.of(4.5, 5.5)).parallel(4).reduce(0.0, Double::sum), 1e-9);

        assertThrows(IllegalStateException.class, () -> IntStream.of(IntIterator.of(1, 2, 3, 4)).parallel(3).reduce((a, b) -> {
            throw new IllegalStateException("reduce op failure");
        }));

        // flatMap inner stream closed immediately when cur.nextInt() throws during iterator() consumption on ParallelIteratorIntStream
        final AtomicBoolean innerClosedOnThrow = new AtomicBoolean(false);
        final IntStream outerFlatMapped = IntStream.of(IntIterator.of(1)).parallel(2).flatMap(x -> IntStream.of(new IntIterator() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public int nextInt() {
                throw new IllegalStateException("inner boom");
            }
        }).onClose(() -> innerClosedOnThrow.set(true)));
        try {
            final IntIterator it = outerFlatMapped.iterator();
            assertThrows(IllegalStateException.class, () -> {
                if (it.hasNext()) {
                    it.nextInt();
                }
            });
            assertTrue(innerClosedOnThrow.get(), "Inner mapped stream must be closed immediately on iterator failure");
        } finally {
            outerFlatMapped.close();
        }

        final AtomicBoolean parInnerClosedOnThrow = new AtomicBoolean(false);
        assertThrows(IllegalStateException.class, () -> IntStream.of(IntIterator.of(1, 2)).parallel(2).flatMap(x -> IntStream.of(new IntIterator() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public int nextInt() {
                throw new IllegalStateException("parallel inner boom");
            }
        }).onClose(() -> parInnerClosedOnThrow.set(true))).toArray());
        assertTrue(parInnerClosedOnThrow.get());

        // Direct primitive parallel toMap & groupTo across Byte, Char, Short, Int, Long, Float, Double
        assertEquals(2, ByteStream.of(ByteIterator.of((byte) 1, (byte) 2, (byte) 1)).parallel(3).toMap(x -> x, x -> (int) x, Integer::sum).get((byte) 1));
        assertEquals(2L, CharStream.of(CharIterator.of('a', 'b', 'a')).parallel(3).groupTo(c -> c, java.util.stream.Collectors.counting()).get('a'));
        assertEquals(2L,
                ShortStream.of(ShortIterator.of((short) 3, (short) 4, (short) 3))
                        .parallel(3)
                        .groupTo(s -> s, java.util.stream.Collectors.counting())
                        .get((short) 3));
        assertEquals(60, IntStream.of(IntIterator.of(1, 2, 2, 3)).parallel(3).toMap(x -> x, x -> x * 15, Integer::sum).get(2));
        assertEquals(2L, LongStream.of(LongIterator.of(5L, 6L, 5L)).parallel(3).groupTo(l -> l, java.util.stream.Collectors.counting()).get(5L));
        assertEquals(2L, FloatStream.of(FloatIterator.of(1.5f, 2.5f, 1.5f)).parallel(3).groupTo(f -> f, java.util.stream.Collectors.counting()).get(1.5f));
        assertEquals(2L, DoubleStream.of(DoubleIterator.of(2.5, 3.5, 2.5)).parallel(3).groupTo(d -> d, java.util.stream.Collectors.counting()).get(2.5));

        final Collector<Integer, Object, String> nullContainerCollector = Collector.of(() -> null, (acc, v) -> {
            // no-op
        }, (a, b) -> a, acc -> "done");
        assertEquals("done", IntStream.of(IntIterator.of(7, 7, 7)).parallel(3).groupTo(x -> x, nullContainerCollector).get(7));

        // ParallelIteratorIntStream zipWith
        assertArrayEquals(new int[] { 11, 22, 33 },
                IntStream.of(IntIterator.of(1, 2, 3)).parallel(3).zipWith(IntStream.of(IntIterator.of(10, 20, 30)), Integer::sum).sorted().toArray());
    }

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> void sneakyThrow(final Throwable e) throws E {
        throw (E) e;
    }

    private static final class Assertions {
        static void assertNotSame(final Object a, final Object b) {
            org.junit.jupiter.api.Assertions.assertNotSame(a, b);
        }
    }
}
