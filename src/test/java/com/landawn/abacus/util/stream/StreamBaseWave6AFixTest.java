package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Modifier;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.landawn.abacus.util.Indexed;
import com.landawn.abacus.util.IndexedInt;
import com.landawn.abacus.util.IndexedLong;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.ObjIterator;
import com.landawn.abacus.util.PermutationIterator;
import com.landawn.abacus.util.Splitter;

@Tag("unit")
@Timeout(30)
class StreamBaseWave6AFixTest {

    // -------------------------------------------------------------------------
    // #65: IndexedIterator.preservesCallbacksOnCount & inputForTailCount
    // -------------------------------------------------------------------------

    @Test
    void testIndexedSkipLastAndTakeLastStopOnClosingCallback() {
        // Finite stream with closing onEach callback + skipLast
        final AtomicReference<Stream<Indexed<Integer>>> activeSkip = new AtomicReference<>();
        final AtomicInteger skipReads = new AtomicInteger();
        try (Stream<Indexed<Integer>> result = Stream.of(List.of(1, 2, 3).iterator()).onEach(x -> {
            skipReads.incrementAndGet();
            activeSkip.get().close();
        }).indexed().skipLast(1)) {
            activeSkip.set(result);
            assertEquals(0, result.count());
            assertEquals(1, skipReads.get());
        }

        // Finite stream with closing onEach callback + takeLast
        final AtomicReference<Stream<Indexed<Integer>>> activeTake = new AtomicReference<>();
        final AtomicInteger takeReads = new AtomicInteger();
        try (Stream<Indexed<Integer>> result = Stream.of(List.of(1, 2, 3).iterator()).onEach(x -> {
            takeReads.incrementAndGet();
            activeTake.get().close();
        }).indexed().takeLast(2)) {
            activeTake.set(result);
            assertEquals(0, result.count());
            assertEquals(1, takeReads.get());
        }

        // Endless Stream.generate + indexed + skipLast must terminate immediately on close
        final AtomicReference<Stream<Indexed<Integer>>> genSkip = new AtomicReference<>();
        final AtomicInteger genSkipReads = new AtomicInteger();
        try (Stream<Indexed<Integer>> result = Stream.generate(() -> {
            genSkipReads.incrementAndGet();
            genSkip.get().close();
            return 1;
        }).indexed().skipLast(1)) {
            genSkip.set(result);
            assertEquals(0, result.count());
            assertEquals(1, genSkipReads.get());
        }

        // Endless Stream.generate + indexed + takeLast must terminate immediately on close
        final AtomicReference<Stream<Indexed<Integer>>> genTake = new AtomicReference<>();
        final AtomicInteger genTakeReads = new AtomicInteger();
        try (Stream<Indexed<Integer>> result = Stream.generate(() -> {
            genTakeReads.incrementAndGet();
            genTake.get().close();
            return 1;
        }).indexed().takeLast(2)) {
            genTake.set(result);
            assertEquals(0, result.count());
            assertEquals(1, genTakeReads.get());
        }

        // Endless primitive IntStream.generate + indexed + takeLast must terminate immediately on close
        final AtomicReference<Stream<IndexedInt>> primGenTake = new AtomicReference<>();
        final AtomicInteger primGenReads = new AtomicInteger();
        try (Stream<IndexedInt> result = IntStream.generate(() -> {
            primGenReads.incrementAndGet();
            primGenTake.get().close();
            return 7;
        }).indexed().takeLast(2)) {
            primGenTake.set(result);
            assertEquals(0, result.count());
            assertEquals(1, primGenReads.get());
        }

        // Primitive iterator stream with closing onEach + indexed + skipLast
        final AtomicReference<Stream<IndexedInt>> primSkip = new AtomicReference<>();
        final AtomicInteger primSkipReads = new AtomicInteger();
        try (Stream<IndexedInt> result = IntStream.of(IntIterator.of(1, 2, 3)).onEach(x -> {
            primSkipReads.incrementAndGet();
            primSkip.get().close();
        }).indexed().skipLast(1)) {
            primSkip.set(result);
            assertEquals(0, result.count());
            assertEquals(1, primSkipReads.get());
        }

        // Normal non-closing counts and known-size fast paths still work accurately
        assertEquals(2, Stream.of(List.of(1, 2, 3).iterator()).onEach(x -> {
        }).indexed().skipLast(1).count());
        assertEquals(2, Stream.of(List.of(1, 2, 3).iterator()).onEach(x -> {
        }).indexed().takeLast(2).count());
        assertEquals(90, LongStream.range(0, 100).indexed().skipLast(10).count());
        assertEquals(10, LongStream.range(0, 100).indexed().takeLast(10).count());

        final ObjIteratorEx<IndexedLong> knownIndexed = LongStream.range(0, 10).indexed().iteratorEx();
        assertTrue(knownIndexed.preservesCallbacksOnCount());
        assertNull(knownIndexed.inputForTailCount());
    }

    // -------------------------------------------------------------------------
    // #66: IndexedIterator.tryCountCyclePrefix advances index & tracks overflow
    // -------------------------------------------------------------------------

    @Test
    void testIndexedTryCountCyclePrefixAdvancesIndexAndTracksOverflow() {
        // PermutationIterator keeps unconsumed elements after prefix count
        try (Stream<Indexed<List<Integer>>> indexed = Stream.of(PermutationIterator.of(List.of(1, 2, 3, 4))).indexed()) {
            final ObjIteratorEx<Indexed<List<Integer>>> view = indexed.iteratorEx();
            assertEquals(5, Stream.of(view).limit(5).count());
            assertEquals(5L, view.next().longIndex());
            assertEquals(5, Stream.of(view).limit(5).count());
            assertEquals(11L, view.next().longIndex());
        }

        // Large finite primitive cycle entering CYCLE_REPLAY
        try (Stream<IndexedLong> indexed = LongStream.range(0, Integer.MAX_VALUE + 10L).cycled(3).indexed()) {
            final ObjIteratorEx<IndexedLong> view = indexed.iteratorEx();
            assertEquals(Integer.MAX_VALUE, Stream.of(view).limit(Integer.MAX_VALUE).count());
            assertEquals(Integer.MAX_VALUE, view.next().longIndex());
        }

        // Infinite object cycle
        try (Stream<Indexed<String>> indexed = Stream.repeat("x", 10).cycled().indexed()) {
            final ObjIteratorEx<Indexed<String>> view = indexed.iteratorEx();
            assertEquals(Integer.MAX_VALUE, Stream.of(view).limit(Integer.MAX_VALUE).count());
            assertEquals(Integer.MAX_VALUE, view.next().longIndex());
        }

        // Exact boundary crossing Long.MAX_VALUE sets negative overflow sentinel
        try (Stream<Indexed<String>> indexed = Stream.repeat("x", 10).cycled().indexed()) {
            final ObjIteratorEx<Indexed<String>> view = indexed.iteratorEx();
            assertEquals(1, Stream.of(view).skip(Long.MAX_VALUE).limit(1).count());
            assertThrows(ArithmeticException.class, view::next);
        }

        try (Stream<IndexedLong> indexed = LongStream.range(0, 5).cycled().indexed()) {
            final ObjIteratorEx<IndexedLong> view = indexed.iteratorEx();
            assertEquals(1, Stream.of(view).skip(Long.MAX_VALUE).limit(1).count());
            assertThrows(ArithmeticException.class, view::next);
        }
    }

    // -------------------------------------------------------------------------
    // #71: StreamBase.tryCountFirstRound overflow pre-check is failure-atomic
    // -------------------------------------------------------------------------

    @Test
    void testTryCountFirstRoundOverflowIsFailureAtomic() {
        try (LongStream cycled = LongStream.rangeClosed(0, Long.MAX_VALUE).cycled(2)) {
            final LongIteratorEx it = cycled.iteratorEx();
            assertEquals(0L, it.nextLong());

            // Remaining is Long.MAX_VALUE, cached == 1, cursor == 1, skipped == 10, cap == Long.MAX_VALUE:
            // must throw ArithmeticException without draining the underlying range.
            assertThrows(ArithmeticException.class, () -> LongStream.of(it).skip(10).count());
            assertEquals(1L, it.nextLong());
            assertEquals(2L, it.nextLong());
        }

        try (LongStream cycled = LongStream.rangeClosed(0, Long.MAX_VALUE).cycled(2)) {
            final LongIteratorEx it = cycled.iteratorEx();
            assertEquals(0L, it.nextLong());

            assertThrows(ArithmeticException.class, () -> LongStream.of(it).skip(Long.MAX_VALUE).count());
            assertEquals(1L, it.nextLong());
        }

        // Saturated remaining (> Long.MAX_VALUE elements unread) also leaves first round intact on overflow
        try (LongStream cycled = LongStream.rangeClosed(-1, Long.MAX_VALUE).cycled(2)) {
            final LongIteratorEx it = cycled.iteratorEx();
            assertEquals(-1L, it.nextLong());

            assertThrows(ArithmeticException.class, () -> LongStream.of(it).skip(10).count());
            assertEquals(0L, it.nextLong());
            assertEquals(1L, it.nextLong());
        }
    }

    // -------------------------------------------------------------------------
    // #72: StreamBase.Fallback volatile Dekker handshake with concurrent stop()
    // -------------------------------------------------------------------------

    @Test
    void testFallbackDekkerFieldsAreVolatile() throws NoSuchFieldException {
        final Class<?> fallbackClass = StreamBase.Fallback.class;
        assertTrue(Modifier.isVolatile(fallbackClass.getDeclaredField("selected").getModifiers()));
        assertTrue(Modifier.isVolatile(fallbackClass.getDeclaredField("failure").getModifiers()));
        assertTrue(Modifier.isVolatile(fallbackClass.getDeclaredField("stopped").getModifiers()));
        assertTrue(Modifier.isVolatile(fallbackClass.getDeclaredField("source").getModifiers()));
        assertTrue(Modifier.isVolatile(fallbackClass.getDeclaredField("supplier").getModifiers()));
        assertTrue(Modifier.isVolatile(fallbackClass.getDeclaredField("collection").getModifiers()));
    }

    @Test
    void testFallbackConcurrentCloseDuringBufferedSelection() throws InterruptedException {
        for (int round = 0; round < 32; round++) {
            final CountDownLatch supplierEntered = new CountDownLatch(1);
            final CountDownLatch releaseSupplier = new CountDownLatch(1);
            final CountDownLatch childClosed = new CountDownLatch(1);
            final AtomicInteger childCloses = new AtomicInteger();

            final Stream<Integer> stream = Stream.<Integer> empty().appendIfEmpty(() -> {
                supplierEntered.countDown();
                try {
                    releaseSupplier.await(5, TimeUnit.SECONDS);
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return Stream.of(1, 2, 3, 4).onClose(() -> {
                    childCloses.incrementAndGet();
                    childClosed.countDown();
                });
            }).buffered(1);

            final ObjIteratorEx<Integer> iter = stream.iteratorEx();
            final Thread closer = new Thread(() -> {
                try {
                    supplierEntered.await(5, TimeUnit.SECONDS);
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                stream.close();
                releaseSupplier.countDown();
            });
            closer.start();

            try {
                while (iter.hasNext()) {
                    iter.next();
                }
            } finally {
                releaseSupplier.countDown();
                closer.join(5_000);
                stream.close();
            }

            assertFalse(closer.isAlive());
            assertTrue(childClosed.await(5, TimeUnit.SECONDS), "supplied child was not closed after concurrent close");
            assertEquals(1, childCloses.get());
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::next);
        }
    }

    // -------------------------------------------------------------------------
    // #73: Nested FlatMapped*Iterator across ALL 8 types (Obj + 7 primitives)
    // -------------------------------------------------------------------------

    @Test
    void flatMapRechecksPendingChildStoppedBetweenProbeAndRead() {
        for (final boolean nested : new boolean[] { false, true }) {
            for (final boolean probeAgain : new boolean[] { false, true }) {
                final AtomicInteger opened = new AtomicInteger();
                final Stream<Integer> source = Stream.of(1, 2);
                final Stream<String> flat = source.flatMap(x -> {
                    opened.incrementAndGet();
                    final Stream<String> child = Splitter.with(',').splitToStream("a,b");
                    return nested ? Stream.of(x).flatMap(y -> child) : child;
                });
                final ObjIteratorEx<String> cursor = flat.iteratorEx();
                assertTrue(cursor.hasNext());
                flat.close();
                if (probeAgain) {
                    assertFalse(cursor.hasNext());
                }
                assertThrows(NoSuchElementException.class, cursor::next);
                assertFalse(cursor.hasNext());
                assertEquals(1, opened.get());
            }
        }
    }

    @Test
    void primitiveFlatMapRechecksTheChildAfterClose() {
        assertPendingChildStopped(Stream.of(1).flatMapToByte(x -> tokens().mapToByte(t -> (byte) t.length())));
        assertPendingChildStopped(Stream.of(1).flatMapToChar(x -> tokens().mapToChar(t -> t.charAt(0))));
        assertPendingChildStopped(Stream.of(1).flatMapToShort(x -> tokens().mapToShort(t -> (short) t.length())));
        assertPendingChildStopped(Stream.of(1).flatMapToInt(x -> tokens().mapToInt(String::length)));
        assertPendingChildStopped(Stream.of(1).flatMapToLong(x -> tokens().mapToLong(String::length)));
        assertPendingChildStopped(Stream.of(1).flatMapToFloat(x -> tokens().mapToFloat(String::length)));
        assertPendingChildStopped(Stream.of(1).flatMapToDouble(x -> tokens().mapToDouble(String::length)));
    }

    private static Stream<String> tokens() {
        return Splitter.with(',').splitToStream("a,b");
    }

    @SuppressWarnings("deprecation")
    private static void assertPendingChildStopped(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> flat) {
        final var cursor = flat.iterator();
        assertTrue(cursor.hasNext());
        flat.close();
        assertFalse(cursor.hasNext());
        assertThrows(NoSuchElementException.class, cursor::next);
    }

    @Test
    void nestedFlatMapKeepsOnePendingElementAcrossCycleProbes() {
        assertCycleAfterClose(10, (bounded, close) -> Stream.of(1).flatMap(x -> {
            final Stream<Integer> child = Stream.of(2).flatMap(y -> Stream.of(10, 20).filter(v -> closeDuringProbe(close)));
            return bounded ? child.cycled(2) : child.cycled();
        }));
        assertCycleAfterClose((byte) 10, (bounded, close) -> ByteStream.of((byte) 1).flatMap(x -> {
            final ByteStream child = ByteStream.of((byte) 2).flatMap(y -> ByteStream.of((byte) 10, (byte) 20).filter(v -> closeDuringProbe(close)));
            return bounded ? child.cycled(2) : child.cycled();
        }));
        assertCycleAfterClose((char) 10, (bounded, close) -> CharStream.of((char) 1).flatMap(x -> {
            final CharStream child = CharStream.of((char) 2).flatMap(y -> CharStream.of((char) 10, (char) 20).filter(v -> closeDuringProbe(close)));
            return bounded ? child.cycled(2) : child.cycled();
        }));
        assertCycleAfterClose((short) 10, (bounded, close) -> ShortStream.of((short) 1).flatMap(x -> {
            final ShortStream child = ShortStream.of((short) 2).flatMap(y -> ShortStream.of((short) 10, (short) 20).filter(v -> closeDuringProbe(close)));
            return bounded ? child.cycled(2) : child.cycled();
        }));
        assertCycleAfterClose(10, (bounded, close) -> IntStream.of(1).flatMap(x -> {
            final IntStream child = IntStream.of(2).flatMap(y -> IntStream.of(10, 20).filter(v -> closeDuringProbe(close)));
            return bounded ? child.cycled(2) : child.cycled();
        }));
        assertCycleAfterClose(10L, (bounded, close) -> LongStream.of(1).flatMap(x -> {
            final LongStream child = LongStream.of(2).flatMap(y -> LongStream.of(10, 20).filter(v -> closeDuringProbe(close)));
            return bounded ? child.cycled(2) : child.cycled();
        }));
        assertCycleAfterClose(10f, (bounded, close) -> FloatStream.of(1).flatMap(x -> {
            final FloatStream child = FloatStream.of(2).flatMap(y -> FloatStream.of(10, 20).filter(v -> closeDuringProbe(close)));
            return bounded ? child.cycled(2) : child.cycled();
        }));
        assertCycleAfterClose(10d, (bounded, close) -> DoubleStream.of(1).flatMap(x -> {
            final DoubleStream child = DoubleStream.of(2).flatMap(y -> DoubleStream.of(10, 20).filter(v -> closeDuringProbe(close)));
            return bounded ? child.cycled(2) : child.cycled();
        }));
    }

    private static boolean closeDuringProbe(final Runnable close) {
        close.run();
        return true;
    }

    private static void assertCycleAfterClose(final Object expected, final BiFunction<Boolean, Runnable, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> create) {
        // Both cycle variants probe the first round again in next(). The second probe must
        // preserve the value already selected when the predicate closed the entire pipeline.
        for (final boolean bounded : new boolean[] { true, false }) {
            final AtomicReference<BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> current = new AtomicReference<>();
            final Runnable close = () -> current.get().close();
            try (var stream = create.apply(bounded, close)) {
                current.set(stream);
                assertEquals(1, stream.count());
            }
            try (var stream = create.apply(bounded, close)) {
                current.set(stream);
                assertEquals(List.of(expected), stream.toList());
            }
        }
    }

    @Test
    void flatMapStopsWhenCloseInvalidatesThePendingChild() {
        for (final boolean nested : new boolean[] { false, true }) {
            assertEquals(0, stoppingChild(nested).count());
            assertEquals(List.of(), stoppingChild(nested).toList());
        }
    }

    private static Stream<Integer> stoppingChild(final boolean nested) {
        final AtomicReference<Stream<Integer>> current = new AtomicReference<>();
        final AtomicInteger closes = new AtomicInteger();
        final Stream<Integer> child = Stream.of(new ObjIteratorEx<Integer>() {
            @Override
            public boolean hasNext() {
                if (closes.get() != 0) {
                    return false;
                }
                current.get().close();
                return true;
            }

            @Override
            public Integer next() {
                throw new AssertionError("The child was stopped by close()");
            }
        }).onClose(closes::incrementAndGet);
        final Stream<Integer> result = Stream.of(1).flatMap(x -> nested ? Stream.of(2).flatMap(y -> child) : child);
        current.set(result);
        return result;
    }

    @Test
    void sizeQueriesPreserveThePendingElementAfterASkip() {
        // Exercise deferred sources because resolving the size may itself initialize or skip input.
        assertPendingElement(Stream.defer(() -> Stream.of(1, 2)).skip(1), 2);
        assertPendingElement(ByteStream.defer(() -> ByteStream.of((byte) 1, (byte) 2)).skip(1), (byte) 2);
        assertPendingElement(CharStream.defer(() -> CharStream.of('a', 'b')).skip(1), 'b');
        assertPendingElement(ShortStream.defer(() -> ShortStream.of((short) 1, (short) 2)).skip(1), (short) 2);
        assertPendingElement(IntStream.defer(() -> IntStream.of(1, 2)).skip(1), 2);
        assertPendingElement(LongStream.defer(() -> LongStream.of(1L, 2L)).skip(1), 2L);
        assertPendingElement(FloatStream.defer(() -> FloatStream.of(1f, 2f)).skip(1), 2f);
        assertPendingElement(DoubleStream.defer(() -> DoubleStream.of(1d, 2d)).skip(1), 2d);
    }

    @SuppressWarnings("deprecation")
    private static <T> void assertPendingElement(final BaseStream<T, ?, ?, ?, ?, ?, ?, ?> stream, final T expected) {
        try (stream) {
            final var it = stream.iterator();
            assertTrue(it.hasNext());
            final long remaining = ObjIteratorEx.wrappedSize(it);
            assertEquals(remaining, ObjIteratorEx.wrappedSize(it));
            assertEquals(expected, it.next());
            assertFalse(it.hasNext());
        }
    }

    @Test
    void flatMapDoesNotReuseAPendingReadAfterFailedSizeProbe() {
        final IllegalStateException failure = new IllegalStateException("size probe failed");
        final ObjIteratorEx<Integer> child = new ObjIteratorEx<>() {
            private boolean available = true;

            @Override
            public boolean hasNext() {
                return available;
            }

            @Override
            long remainingForCount() {
                available = false;
                throw failure;
            }

            @Override
            public Integer next() {
                throw new AssertionError("The size probe invalidated the pending read");
            }
        };
        try (Stream<Integer> stream = Stream.of(1, 2).flatMap(x -> x == 1 ? Stream.of(child) : Stream.of(99))) {
            final ObjIteratorEx<Integer> it = stream.iteratorEx();
            assertSame(failure, assertThrows(IllegalStateException.class, it::count));
            assertEquals(99, it.next());
            assertFalse(it.hasNext());
        }
    }

    @Test
    void flatMapCountChecksCancellationDuringSizeProbeAndPropagatesReadFailures() {
        final AtomicReference<IntStream> current = new AtomicReference<>();
        final AtomicInteger closes = new AtomicInteger();
        final IntIteratorEx child = new IntIteratorEx() {
            @Override
            public boolean hasNext() {
                return closes.get() == 0;
            }

            @Override
            long remainingForCount() {
                current.get().close();
                return 2;
            }

            @Override
            public int nextInt() {
                throw new AssertionError("The child stopped during the size probe");
            }
        };
        try (IntStream stream = IntStream.of(1).flatMap(x -> IntStream.of(child).onClose(closes::incrementAndGet))) {
            current.set(stream);
            assertEquals(0, stream.count());
            assertEquals(1, closes.get());
        }

        final NoSuchElementException failure = new NoSuchElementException("read failure");
        final AtomicReference<Stream<Integer>> owner = new AtomicReference<>();
        try (Stream<Integer> stream = Stream.of(1).flatMap(x -> Stream.of(2).map(y -> {
            owner.get().close();
            throw failure;
        }))) {
            owner.set(stream);
            assertSame(failure, assertThrows(NoSuchElementException.class, stream::count));
        }
    }

    @Test
    void testNestedFlatMapCloseDuringProbeAndManualNextAllEightTypes() {
        // 1. Object Stream
        {
            final Stream<?>[] ref = new Stream<?>[1];
            final Stream<Integer> s = Stream.of(1).flatMap(x -> Stream.of(2).flatMap(y -> Stream.of(10, 20).filter(v -> {
                ref[0].close();
                return true;
            })));
            ref[0] = s;
            assertEquals(1, s.count());

            final Stream<?>[] listRef = new Stream<?>[1];
            final Stream<Integer> sList = Stream.of(1).flatMap(x -> Stream.of(2).flatMap(y -> Stream.of(10, 20).filter(v -> {
                listRef[0].close();
                return true;
            })));
            listRef[0] = sList;
            assertEquals(List.of(10), sList.toList());

            final Stream<Integer> manual = Stream.of(1).flatMap(x -> Stream.of(2).flatMap(y -> Stream.of(10, 20)));
            final ObjIteratorEx<Integer> it = manual.iteratorEx();
            assertTrue(it.hasNext());
            manual.close();
            assertEquals(10, it.next());
            assertFalse(it.hasNext());
            assertThrows(NoSuchElementException.class, it::next);

            // 3-level nested flatMap
            final Stream<?>[] deepRef = new Stream<?>[1];
            final Stream<Integer> deep = Stream.of(1).flatMap(a -> Stream.of(2).flatMap(b -> Stream.of(3).flatMap(c -> Stream.of(42, 43).filter(v -> {
                deepRef[0].close();
                return true;
            }))));
            deepRef[0] = deep;
            assertEquals(List.of(42), deep.toList());
        }

        // 2. ByteStream
        {
            final ByteStream[] ref = new ByteStream[1];
            final ByteStream s = ByteStream.of((byte) 1).flatMap(x -> ByteStream.of((byte) 2).flatMap(y -> ByteStream.of((byte) 10, (byte) 20).filter(v -> {
                ref[0].close();
                return true;
            })));
            ref[0] = s;
            assertEquals(1, s.count());

            final ByteStream[] arrRef = new ByteStream[1];
            final ByteStream sArr = ByteStream.of((byte) 1).flatMap(x -> ByteStream.of((byte) 2).flatMap(y -> ByteStream.of((byte) 10, (byte) 20).filter(v -> {
                arrRef[0].close();
                return true;
            })));
            arrRef[0] = sArr;
            assertArrayEquals(new byte[] { 10 }, sArr.toArray());

            final ByteStream manual = ByteStream.of((byte) 1).flatMap(x -> ByteStream.of((byte) 2).flatMap(y -> ByteStream.of((byte) 10, (byte) 20)));
            final ByteIteratorEx it = manual.iteratorEx();
            assertTrue(it.hasNext());
            manual.close();
            assertEquals((byte) 10, it.nextByte());
            assertFalse(it.hasNext());
            assertThrows(NoSuchElementException.class, it::nextByte);
        }

        // 3. CharStream
        {
            final CharStream[] ref = new CharStream[1];
            final CharStream s = CharStream.of('a').flatMap(x -> CharStream.of('b').flatMap(y -> CharStream.of('x', 'y').filter(v -> {
                ref[0].close();
                return true;
            })));
            ref[0] = s;
            assertEquals(1, s.count());

            final CharStream[] arrRef = new CharStream[1];
            final CharStream sArr = CharStream.of('a').flatMap(x -> CharStream.of('b').flatMap(y -> CharStream.of('x', 'y').filter(v -> {
                arrRef[0].close();
                return true;
            })));
            arrRef[0] = sArr;
            assertArrayEquals(new char[] { 'x' }, sArr.toArray());

            final CharStream manual = CharStream.of('a').flatMap(x -> CharStream.of('b').flatMap(y -> CharStream.of('x', 'y')));
            final CharIteratorEx it = manual.iteratorEx();
            assertTrue(it.hasNext());
            manual.close();
            assertEquals('x', it.nextChar());
            assertFalse(it.hasNext());
            assertThrows(NoSuchElementException.class, it::nextChar);
        }

        // 4. ShortStream
        {
            final ShortStream[] ref = new ShortStream[1];
            final ShortStream s = ShortStream.of((short) 1)
                    .flatMap(x -> ShortStream.of((short) 2).flatMap(y -> ShortStream.of((short) 10, (short) 20).filter(v -> {
                        ref[0].close();
                        return true;
                    })));
            ref[0] = s;
            assertEquals(1, s.count());

            final ShortStream[] arrRef = new ShortStream[1];
            final ShortStream sArr = ShortStream.of((short) 1)
                    .flatMap(x -> ShortStream.of((short) 2).flatMap(y -> ShortStream.of((short) 10, (short) 20).filter(v -> {
                        arrRef[0].close();
                        return true;
                    })));
            arrRef[0] = sArr;
            assertArrayEquals(new short[] { 10 }, sArr.toArray());

            final ShortStream manual = ShortStream.of((short) 1).flatMap(x -> ShortStream.of((short) 2).flatMap(y -> ShortStream.of((short) 10, (short) 20)));
            final ShortIteratorEx it = manual.iteratorEx();
            assertTrue(it.hasNext());
            manual.close();
            assertEquals((short) 10, it.nextShort());
            assertFalse(it.hasNext());
            assertThrows(NoSuchElementException.class, it::nextShort);
        }

        // 5. IntStream
        {
            final IntStream[] ref = new IntStream[1];
            final IntStream s = IntStream.of(1).flatMap(x -> IntStream.of(2).flatMap(y -> IntStream.of(10, 20).filter(v -> {
                ref[0].close();
                return true;
            })));
            ref[0] = s;
            assertEquals(1, s.count());

            final IntStream[] arrRef = new IntStream[1];
            final IntStream sArr = IntStream.of(1).flatMap(x -> IntStream.of(2).flatMap(y -> IntStream.of(10, 20).filter(v -> {
                arrRef[0].close();
                return true;
            })));
            arrRef[0] = sArr;
            assertArrayEquals(new int[] { 10 }, sArr.toArray());

            final IntStream manual = IntStream.of(1).flatMap(x -> IntStream.of(2).flatMap(y -> IntStream.of(10, 20)));
            final IntIteratorEx it = manual.iteratorEx();
            assertTrue(it.hasNext());
            manual.close();
            assertEquals(10, it.nextInt());
            assertFalse(it.hasNext());
            assertThrows(NoSuchElementException.class, it::nextInt);
        }

        // 6. LongStream
        {
            final LongStream[] ref = new LongStream[1];
            final LongStream s = LongStream.of(1L).flatMap(x -> LongStream.of(2L).flatMap(y -> LongStream.of(10L, 20L).filter(v -> {
                ref[0].close();
                return true;
            })));
            ref[0] = s;
            assertEquals(1, s.count());

            final LongStream[] arrRef = new LongStream[1];
            final LongStream sArr = LongStream.of(1L).flatMap(x -> LongStream.of(2L).flatMap(y -> LongStream.of(10L, 20L).filter(v -> {
                arrRef[0].close();
                return true;
            })));
            arrRef[0] = sArr;
            assertArrayEquals(new long[] { 10L }, sArr.toArray());

            final LongStream manual = LongStream.of(1L).flatMap(x -> LongStream.of(2L).flatMap(y -> LongStream.of(10L, 20L)));
            final LongIteratorEx it = manual.iteratorEx();
            assertTrue(it.hasNext());
            manual.close();
            assertEquals(10L, it.nextLong());
            assertFalse(it.hasNext());
            assertThrows(NoSuchElementException.class, it::nextLong);
        }

        // 7. FloatStream
        {
            final FloatStream[] ref = new FloatStream[1];
            final FloatStream s = FloatStream.of(1f).flatMap(x -> FloatStream.of(2f).flatMap(y -> FloatStream.of(10f, 20f).filter(v -> {
                ref[0].close();
                return true;
            })));
            ref[0] = s;
            assertEquals(1, s.count());

            final FloatStream[] arrRef = new FloatStream[1];
            final FloatStream sArr = FloatStream.of(1f).flatMap(x -> FloatStream.of(2f).flatMap(y -> FloatStream.of(10f, 20f).filter(v -> {
                arrRef[0].close();
                return true;
            })));
            arrRef[0] = sArr;
            assertArrayEquals(new float[] { 10f }, sArr.toArray());

            final FloatStream manual = FloatStream.of(1f).flatMap(x -> FloatStream.of(2f).flatMap(y -> FloatStream.of(10f, 20f)));
            final FloatIteratorEx it = manual.iteratorEx();
            assertTrue(it.hasNext());
            manual.close();
            assertEquals(10f, it.nextFloat());
            assertFalse(it.hasNext());
            assertThrows(NoSuchElementException.class, it::nextFloat);
        }

        // 8. DoubleStream
        {
            final DoubleStream[] ref = new DoubleStream[1];
            final DoubleStream s = DoubleStream.of(1d).flatMap(x -> DoubleStream.of(2d).flatMap(y -> DoubleStream.of(10d, 20d).filter(v -> {
                ref[0].close();
                return true;
            })));
            ref[0] = s;
            assertEquals(1, s.count());

            final DoubleStream[] arrRef = new DoubleStream[1];
            final DoubleStream sArr = DoubleStream.of(1d).flatMap(x -> DoubleStream.of(2d).flatMap(y -> DoubleStream.of(10d, 20d).filter(v -> {
                arrRef[0].close();
                return true;
            })));
            arrRef[0] = sArr;
            assertArrayEquals(new double[] { 10d }, sArr.toArray());

            final DoubleStream manual = DoubleStream.of(1d).flatMap(x -> DoubleStream.of(2d).flatMap(y -> DoubleStream.of(10d, 20d)));
            final DoubleIteratorEx it = manual.iteratorEx();
            assertTrue(it.hasNext());
            manual.close();
            assertEquals(10d, it.nextDouble());
            assertFalse(it.hasNext());
            assertThrows(NoSuchElementException.class, it::nextDouble);
        }
    }

    // -------------------------------------------------------------------------
    // #148: SourceCloseFrame.open Fallback branch stays iterative when closeHandlers == null
    // -------------------------------------------------------------------------

    @Test
    void testDeepFallbackParallelSourcesWithSequentialViewsCloseIteratively() {
        final int depth = 12_000;
        final AtomicInteger closes = new AtomicInteger();
        Stream<Integer> stream = Stream.just(1).onClose(closes::incrementAndGet);

        for (int i = 1; i < depth; i++) {
            final Stream<Integer> parallelParent = Stream.just(2).parallel(1);
            // Attach previous stage to the cached sequential view while parallelParent.closeHandlers remains null.
            stream.transform(ignored -> parallelParent.sequential().onClose(closes::incrementAndGet));
            final Stream<Integer> fallback = Stream.<Integer> empty().appendIfEmpty(() -> parallelParent);
            // Materialize adoption of parallelParent into the Fallback holder.
            assertTrue(fallback.iteratorEx().hasNext());
            stream = fallback;
        }

        assertEquals(0, closes.get());
        stream.close();
        assertEquals(depth, closes.get());
    }

    // -------------------------------------------------------------------------
    // #232: ObjIteratorEx.of(Iterator).advanceResumably guards n <= 0
    // -------------------------------------------------------------------------

    @Test
    void testObjIteratorExOfFixedSizeAdvanceResumablyIgnoresNonPositive() {
        final ObjIteratorEx<Integer> iter = ObjIteratorEx.of(ObjIterator.of(1, 2, 3));
        final long[] left = { 99L };

        iter.advanceResumably(0, left);
        iter.advanceResumably(-1, left);
        iter.advanceResumably(Long.MIN_VALUE, left);

        assertEquals(99L, left[0]);
        assertEquals(List.of(1, 2, 3), iter.toList());

        final ObjIteratorEx<List<Integer>> perms = ObjIteratorEx.of(PermutationIterator.of(List.of(1, 2)));
        perms.advanceResumably(-5, left);
        assertEquals(99L, left[0]);
        assertEquals(2, perms.count());
    }

    // -------------------------------------------------------------------------
    // #261: All 7 primitive *IteratorEx.EMPTY (and ObjIteratorEx.empty()) return 0 for remainingForCount()
    // -------------------------------------------------------------------------

    @Test
    void testEmptyIteratorExRemainingForCountIsZeroForAllTypes() {
        assertEquals(0L, ByteIteratorEx.EMPTY.remainingForCount());
        assertEquals(0L, ByteIteratorEx.empty().remainingForCount());
        assertTrue(ByteIteratorEx.EMPTY.coversPrefixForCount(0));
        assertFalse(ByteIteratorEx.EMPTY.coversPrefixForCount(1));

        assertEquals(0L, CharIteratorEx.EMPTY.remainingForCount());
        assertEquals(0L, CharIteratorEx.empty().remainingForCount());
        assertTrue(CharIteratorEx.EMPTY.coversPrefixForCount(0));
        assertFalse(CharIteratorEx.EMPTY.coversPrefixForCount(1));

        assertEquals(0L, ShortIteratorEx.EMPTY.remainingForCount());
        assertEquals(0L, ShortIteratorEx.empty().remainingForCount());
        assertTrue(ShortIteratorEx.EMPTY.coversPrefixForCount(0));
        assertFalse(ShortIteratorEx.EMPTY.coversPrefixForCount(1));

        assertEquals(0L, IntIteratorEx.EMPTY.remainingForCount());
        assertEquals(0L, IntIteratorEx.empty().remainingForCount());
        assertTrue(IntIteratorEx.EMPTY.coversPrefixForCount(0));
        assertFalse(IntIteratorEx.EMPTY.coversPrefixForCount(1));

        assertEquals(0L, LongIteratorEx.EMPTY.remainingForCount());
        assertEquals(0L, LongIteratorEx.empty().remainingForCount());
        assertTrue(LongIteratorEx.EMPTY.coversPrefixForCount(0));
        assertFalse(LongIteratorEx.EMPTY.coversPrefixForCount(1));

        assertEquals(0L, FloatIteratorEx.EMPTY.remainingForCount());
        assertEquals(0L, FloatIteratorEx.empty().remainingForCount());
        assertTrue(FloatIteratorEx.EMPTY.coversPrefixForCount(0));
        assertFalse(FloatIteratorEx.EMPTY.coversPrefixForCount(1));

        assertEquals(0L, DoubleIteratorEx.EMPTY.remainingForCount());
        assertEquals(0L, DoubleIteratorEx.empty().remainingForCount());
        assertTrue(DoubleIteratorEx.EMPTY.coversPrefixForCount(0));
        assertFalse(DoubleIteratorEx.EMPTY.coversPrefixForCount(1));

        assertEquals(0L, ObjIteratorEx.empty().remainingForCount());
        assertTrue(ObjIteratorEx.empty().coversPrefixForCount(0));
        assertFalse(ObjIteratorEx.empty().coversPrefixForCount(1));
    }

    // -------------------------------------------------------------------------
    // #262: Widened primitive iterator adapters forward closeResource() to source
    // -------------------------------------------------------------------------

    @Test
    void testWidenedPrimitiveIteratorsForwardCloseResourceToSource() {
        // 1. IntIteratorEx.Widened (Byte -> Int)
        final AtomicInteger byteClosed = new AtomicInteger();
        final ByteIteratorEx byteSource = new ByteIteratorEx() {
            private boolean has = true;

            @Override
            public boolean hasNext() {
                return has;
            }

            @Override
            public byte nextByte() {
                has = false;
                return 1;
            }

            @Override
            public void closeResource() {
                byteClosed.incrementAndGet();
            }
        };
        final IntIteratorEx widenedInt = ByteStream.of(byteSource).asIntStream().iteratorEx();
        assertInstanceOf(IntIteratorEx.Widened.class, widenedInt);
        widenedInt.closeResource();
        assertEquals(1, byteClosed.get());

        // 2. LongIteratorEx.Widened (Int -> Long)
        final AtomicInteger intClosedForLong = new AtomicInteger();
        final IntIteratorEx intSourceForLong = new IntIteratorEx() {
            private boolean has = true;

            @Override
            public boolean hasNext() {
                return has;
            }

            @Override
            public int nextInt() {
                has = false;
                return 2;
            }

            @Override
            public void closeResource() {
                intClosedForLong.incrementAndGet();
            }
        };
        final LongIteratorEx widenedLong = IntStream.of(intSourceForLong).asLongStream().iteratorEx();
        assertInstanceOf(LongIteratorEx.Widened.class, widenedLong);
        widenedLong.closeResource();
        assertEquals(1, intClosedForLong.get());

        // 3. FloatIteratorEx.Widened (Int -> Float)
        final AtomicInteger intClosedForFloat = new AtomicInteger();
        final IntIteratorEx intSourceForFloat = new IntIteratorEx() {
            private boolean has = true;

            @Override
            public boolean hasNext() {
                return has;
            }

            @Override
            public int nextInt() {
                has = false;
                return 3;
            }

            @Override
            public void closeResource() {
                intClosedForFloat.incrementAndGet();
            }
        };
        final FloatIteratorEx widenedFloat = IntStream.of(intSourceForFloat).asFloatStream().iteratorEx();
        assertInstanceOf(FloatIteratorEx.Widened.class, widenedFloat);
        widenedFloat.closeResource();
        assertEquals(1, intClosedForFloat.get());

        // 4. DoubleIteratorEx.Widened (Long -> Double and Float -> Double)
        final AtomicInteger longClosedForDouble = new AtomicInteger();
        final LongIteratorEx longSourceForDouble = new LongIteratorEx() {
            private boolean has = true;

            @Override
            public boolean hasNext() {
                return has;
            }

            @Override
            public long nextLong() {
                has = false;
                return 4L;
            }

            @Override
            public void closeResource() {
                longClosedForDouble.incrementAndGet();
            }
        };
        final DoubleIteratorEx widenedDoubleFromLong = LongStream.of(longSourceForDouble).asDoubleStream().iteratorEx();
        assertInstanceOf(DoubleIteratorEx.Widened.class, widenedDoubleFromLong);
        widenedDoubleFromLong.closeResource();
        assertEquals(1, longClosedForDouble.get());

        final AtomicInteger floatClosedForDouble = new AtomicInteger();
        final FloatIteratorEx floatSourceForDouble = new FloatIteratorEx() {
            private boolean has = true;

            @Override
            public boolean hasNext() {
                return has;
            }

            @Override
            public float nextFloat() {
                has = false;
                return 5f;
            }

            @Override
            public void closeResource() {
                floatClosedForDouble.incrementAndGet();
            }
        };
        final DoubleIteratorEx widenedDoubleFromFloat = FloatStream.of(floatSourceForDouble).asDoubleStream().iteratorEx();
        assertInstanceOf(DoubleIteratorEx.Widened.class, widenedDoubleFromFloat);
        widenedDoubleFromFloat.closeResource();
        assertEquals(1, floatClosedForDouble.get());
    }

    // -------------------------------------------------------------------------
    // #263: DeferredIterator.drain fails fast on oversized PartialCycle and PrimitiveSeries
    // -------------------------------------------------------------------------

    @Test
    void testDeferredIteratorDrainFailsFastOnOversizedPartialCycleAndPrimitiveSeries() {
        // Raw primitive PartialCycle
        assertThrows(IllegalStateException.class, () -> ObjIteratorEx.defer(() -> IntStream.of(1, 2, 3).cycled(Long.MAX_VALUE).iteratorEx()).toList());
        assertThrows(IllegalStateException.class, () -> ObjIteratorEx.defer(() -> IntStream.of(1, 2, 3).cycled(Long.MAX_VALUE).iteratorEx()).toArray());
        assertThrows(IllegalStateException.class,
                () -> ObjIteratorEx.defer(() -> IntStream.of(1, 2, 3).cycled(Long.MAX_VALUE).iteratorEx()).toArray(new Integer[0]));

        // Raw PrimitiveSeries (range and repeat)
        assertThrows(IllegalStateException.class, () -> ObjIteratorEx.defer(() -> LongStream.range(0, Integer.MAX_VALUE).iteratorEx()).toList());
        assertThrows(IllegalStateException.class, () -> ObjIteratorEx.defer(() -> LongStream.range(0, Integer.MAX_VALUE).iteratorEx()).toArray());
        assertThrows(IllegalStateException.class, () -> ObjIteratorEx.defer(() -> LongStream.range(0, Integer.MAX_VALUE).iteratorEx()).toArray(new Long[0]));
        assertThrows(IllegalStateException.class, () -> ObjIteratorEx.defer(() -> IntStream.repeat(1, Integer.MAX_VALUE).iteratorEx()).toList());

        // Small deferred primitive PartialCycle and PrimitiveSeries drain cleanly
        assertEquals(List.of(1, 2, 1, 2), ObjIteratorEx.defer(() -> IntStream.of(1, 2).cycled(2).iteratorEx()).toList());
        assertEquals(List.of(0L, 1L, 2L), ObjIteratorEx.defer(() -> LongStream.range(0, 3).iteratorEx()).toList());
    }

    // -------------------------------------------------------------------------
    // #264: IndexedIterator.toList() fails fast on oversized known-size inputs
    // -------------------------------------------------------------------------

    @Test
    void testIndexedIteratorFailsFastOnOversizedKnownSizeInputs() {
        assertThrows(IllegalStateException.class, () -> LongStream.range(0, Integer.MAX_VALUE).indexed().toList());
        assertThrows(IllegalStateException.class, () -> LongStream.range(0, Integer.MAX_VALUE).indexed().toArray());
        assertThrows(IllegalStateException.class, () -> LongStream.range(0, Integer.MAX_VALUE).indexed().toArray(IndexedLong[]::new));
        assertThrows(IllegalStateException.class, () -> LongStream.range(0, Integer.MAX_VALUE).indexed().toImmutableList());

        assertThrows(IllegalStateException.class, () -> Stream.repeat("x", Integer.MAX_VALUE).indexed().toList());
        assertThrows(IllegalStateException.class, () -> Stream.repeat("x", Integer.MAX_VALUE).indexed().toArray());
        assertThrows(IllegalStateException.class, () -> Stream.repeat("x", Integer.MAX_VALUE).indexed().iteratorEx().toArray(new Indexed[0]));

        assertThrows(IllegalStateException.class, () -> IntStream.of(1, 2, 3).cycled(Long.MAX_VALUE).indexed().toList());
        assertThrows(IllegalStateException.class, () -> IntStream.of(1, 2, 3).cycled(Long.MAX_VALUE).indexed().toArray());

        // Normal small indexed streams still materialize cleanly
        assertEquals(List.of(IndexedLong.of(0L, 0L), IndexedLong.of(1L, 1L)), LongStream.range(0, 2).indexed().toList());
        assertEquals(List.of(Indexed.of("x", 0L), Indexed.of("x", 1L)), Stream.repeat("x", 2).indexed().toList());
    }

    // -------------------------------------------------------------------------
    // #204, #260, #325: Documented contracts for defaultIfEmpty(Supplier) & oversized toImmutableList()
    // -------------------------------------------------------------------------

    @Test
    void testDefaultIfEmptyAndToImmutableListContracts() {
        final Stream<Integer> nonEmpty = Stream.of(1, 2);
        assertSame(nonEmpty, nonEmpty.defaultIfEmpty(() -> Stream.of(9)));
        assertEquals(List.of(1, 2), nonEmpty.toList());

        final AtomicReference<Stream<Integer>> self = new AtomicReference<>();
        final Stream<Integer> recursive = Stream.<Integer> empty().defaultIfEmpty(self::get);
        self.set(recursive);
        assertThrows(IllegalStateException.class, recursive::toList);

        assertThrows(IllegalStateException.class, () -> Stream.of(1, 2, 3).cycled(Long.MAX_VALUE).toImmutableList());
        assertThrows(IllegalStateException.class, () -> Stream.repeat("x", Integer.MAX_VALUE).toImmutableList());
    }

    // -------------------------------------------------------------------------
    // S8 #5: ObjIteratorEx.of(Iterator).toList() fails fast on all oversized known-size sources
    // -------------------------------------------------------------------------

    @Test
    void testObjIteratorExOfToListFailsFastOnAllOversizedKnownSizeSources() {
        // Widened primitive series and cycles
        assertThrows(IllegalStateException.class, () -> IntStream.range(0, Integer.MAX_VALUE).asLongStream().boxed().toList());
        assertThrows(IllegalStateException.class, () -> IntStream.range(0, Integer.MAX_VALUE).asLongStream().boxed().toArray());
        assertThrows(IllegalStateException.class, () -> IntStream.of(1, 2, 3).cycled(Long.MAX_VALUE).asLongStream().boxed().toList());
        assertThrows(IllegalStateException.class, () -> IntStream.of(1, 2, 3).cycled(Long.MAX_VALUE).asLongStream().boxed().toArray());

        // Skipped and limited boxed primitive ranges
        assertThrows(IllegalStateException.class, () -> IntStream.range(0, Integer.MAX_VALUE).skip(1).boxed().toList());
        assertThrows(IllegalStateException.class, () -> IntStream.range(0, Integer.MAX_VALUE).limit(Integer.MAX_VALUE).boxed().toList());

        // Normal small widened, skipped, and limited boxed streams still materialize cleanly
        assertEquals(List.of(0L, 1L, 2L), IntStream.range(0, 3).asLongStream().boxed().toList());
        assertEquals(List.of(1, 2), IntStream.range(0, 3).skip(1).boxed().toList());
        assertEquals(List.of(0, 1), IntStream.range(0, 5).limit(2).boxed().toList());
    }

    // -------------------------------------------------------------------------
    // S8 #6: FlatMapped*Iterator resets BUFFERED state when child.advance() exhausts and throws
    // -------------------------------------------------------------------------

    @Test
    void testFlatMappedIteratorResetsBufferedStateWhenAdvanceThrows() {
        // Object Stream (FlatMappedObjIterator): single child exhausts and throws in advance()
        final IllegalStateException objBoom = new IllegalStateException("obj advance boom");
        final ObjIteratorEx<Integer> singleObjChild = new ObjIteratorEx<>() {
            private int remaining = 2;

            @Override
            public boolean hasNext() {
                return remaining > 0;
            }

            @Override
            public Integer next() {
                if (remaining <= 0) {
                    throw new AssertionError("exhausted child.next() must not be called via stale BUFFERED state");
                }
                remaining--;
                return 10;
            }

            @Override
            long remainingForCount() {
                return remaining;
            }

            @Override
            public void advance(final long n) {
                remaining = 0;
                throw objBoom;
            }
        };
        try (Stream<Integer> flat = Stream.of(1).flatMap(ignored -> Stream.of(singleObjChild))) {
            final ObjIteratorEx<Integer> it = flat.iteratorEx();
            assertSame(objBoom, assertThrows(IllegalStateException.class, it::count));
            assertThrows(NoSuchElementException.class, it::next);
            assertFalse(it.hasNext());
        }

        // Object Stream: two children -> next() cleanly re-probes and advances to the second child
        final ObjIteratorEx<Integer> firstObjChild = new ObjIteratorEx<>() {
            private int remaining = 2;

            @Override
            public boolean hasNext() {
                return remaining > 0;
            }

            @Override
            public Integer next() {
                if (remaining <= 0) {
                    throw new AssertionError("exhausted child.next() must not be called via stale BUFFERED state");
                }
                remaining--;
                return 10;
            }

            @Override
            long remainingForCount() {
                return remaining;
            }

            @Override
            public void advance(final long n) {
                remaining = 0;
                throw objBoom;
            }
        };
        try (Stream<Integer> flat = Stream.of(1, 2).flatMap(k -> k == 1 ? Stream.of(firstObjChild) : Stream.of(99))) {
            final ObjIteratorEx<Integer> it = flat.iteratorEx();
            assertSame(objBoom, assertThrows(IllegalStateException.class, it::count));
            assertEquals(99, it.next());
            assertFalse(it.hasNext());
        }

        // Primitive IntStream (FlatMappedIntIterator): single child exhausts and throws in advance()
        final IllegalStateException intBoom = new IllegalStateException("int advance boom");
        final IntIteratorEx singleIntChild = new IntIteratorEx() {
            private int remaining = 2;

            @Override
            public boolean hasNext() {
                return remaining > 0;
            }

            @Override
            public int nextInt() {
                if (remaining <= 0) {
                    throw new AssertionError("exhausted child.nextInt() must not be called via stale BUFFERED state");
                }
                remaining--;
                return 10;
            }

            @Override
            long remainingForCount() {
                return remaining;
            }

            @Override
            public void advance(final long n) {
                remaining = 0;
                throw intBoom;
            }
        };
        try (IntStream flat = IntStream.of(1).flatMap(ignored -> IntStream.of(singleIntChild))) {
            final IntIteratorEx it = flat.iteratorEx();
            assertSame(intBoom, assertThrows(IllegalStateException.class, it::count));
            assertThrows(NoSuchElementException.class, it::nextInt);
            assertFalse(it.hasNext());
        }

        // Primitive IntStream: two children -> nextInt() cleanly re-probes and advances to the second child
        final IntIteratorEx firstIntChild = new IntIteratorEx() {
            private int remaining = 2;

            @Override
            public boolean hasNext() {
                return remaining > 0;
            }

            @Override
            public int nextInt() {
                if (remaining <= 0) {
                    throw new AssertionError("exhausted child.nextInt() must not be called via stale BUFFERED state");
                }
                remaining--;
                return 10;
            }

            @Override
            long remainingForCount() {
                return remaining;
            }

            @Override
            public void advance(final long n) {
                remaining = 0;
                throw intBoom;
            }
        };
        try (IntStream flat = IntStream.of(1, 2).flatMap(k -> k == 1 ? IntStream.of(firstIntChild) : IntStream.of(99))) {
            final IntIteratorEx it = flat.iteratorEx();
            assertSame(intBoom, assertThrows(IllegalStateException.class, it::count));
            assertEquals(99, it.nextInt());
            assertFalse(it.hasNext());
        }
    }
}
