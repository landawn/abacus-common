package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.CharBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.ConcurrentModificationException;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.ShortIterator;

@Tag("unit")
@Timeout(30)
class PrimStreamWave6DFixTest {

    // -------------------------------------------------------------------------
    // #52: FallbackIterator forwards remainingForCount, coversPrefixForCount,
    //      and tryCountCycle across all 7 primitive streams
    // -------------------------------------------------------------------------

    @Test
    void testFallbackIteratorCountPrefixAndCycleShortcutsAcrossAll7Primitives() {
        // 1) Empty fallback to huge repeat: remainingForCount(), limit().count(), skip().count(),
        //    and fail-fast IllegalStateException on oversized cycled(2).toArray()/toPrimList()
        checkFallbackHugeRepeat(ByteStream.of(ByteIterator.empty()).defaultIfEmpty(() -> ByteStream.repeat((byte) 1, Long.MAX_VALUE)),
                ByteStream.of(ByteIterator.empty()).appendIfEmpty(() -> ByteStream.repeat((byte) 1, Long.MAX_VALUE)),
                ByteStream.of(ByteIterator.empty()).appendIfEmpty(() -> ByteStream.repeat((byte) 1, Long.MAX_VALUE)),
                ByteStream.of(ByteIterator.empty()).appendIfEmpty(() -> ByteStream.repeat((byte) 1, Long.MAX_VALUE)),
                () -> ByteStream.of(ByteIterator.empty()).appendIfEmpty(() -> ByteStream.repeat((byte) 1, Long.MAX_VALUE)).cycled(2).toByteList());

        checkFallbackHugeRepeat(CharStream.of(CharIterator.empty()).defaultIfEmpty(() -> CharStream.repeat('a', Long.MAX_VALUE)),
                CharStream.of(CharIterator.empty()).appendIfEmpty(() -> CharStream.repeat('a', Long.MAX_VALUE)),
                CharStream.of(CharIterator.empty()).appendIfEmpty(() -> CharStream.repeat('a', Long.MAX_VALUE)),
                CharStream.of(CharIterator.empty()).appendIfEmpty(() -> CharStream.repeat('a', Long.MAX_VALUE)),
                () -> CharStream.of(CharIterator.empty()).appendIfEmpty(() -> CharStream.repeat('a', Long.MAX_VALUE)).cycled(2).toCharList());

        checkFallbackHugeRepeat(ShortStream.of(ShortIterator.empty()).defaultIfEmpty(() -> ShortStream.repeat((short) 1, Long.MAX_VALUE)),
                ShortStream.of(ShortIterator.empty()).appendIfEmpty(() -> ShortStream.repeat((short) 1, Long.MAX_VALUE)),
                ShortStream.of(ShortIterator.empty()).appendIfEmpty(() -> ShortStream.repeat((short) 1, Long.MAX_VALUE)),
                ShortStream.of(ShortIterator.empty()).appendIfEmpty(() -> ShortStream.repeat((short) 1, Long.MAX_VALUE)),
                () -> ShortStream.of(ShortIterator.empty()).appendIfEmpty(() -> ShortStream.repeat((short) 1, Long.MAX_VALUE)).cycled(2).toShortList());

        checkFallbackHugeRepeat(IntStream.of(IntIterator.empty()).defaultIfEmpty(() -> IntStream.repeat(1, Long.MAX_VALUE)),
                IntStream.of(IntIterator.empty()).appendIfEmpty(() -> IntStream.repeat(1, Long.MAX_VALUE)),
                IntStream.of(IntIterator.empty()).appendIfEmpty(() -> IntStream.repeat(1, Long.MAX_VALUE)),
                IntStream.of(IntIterator.empty()).appendIfEmpty(() -> IntStream.repeat(1, Long.MAX_VALUE)),
                () -> IntStream.of(IntIterator.empty()).appendIfEmpty(() -> IntStream.repeat(1, Long.MAX_VALUE)).cycled(2).toIntList());

        checkFallbackHugeRepeat(LongStream.of(LongIterator.empty()).defaultIfEmpty(() -> LongStream.repeat(1L, Long.MAX_VALUE)),
                LongStream.of(LongIterator.empty()).appendIfEmpty(() -> LongStream.repeat(1L, Long.MAX_VALUE)),
                LongStream.of(LongIterator.empty()).appendIfEmpty(() -> LongStream.repeat(1L, Long.MAX_VALUE)),
                LongStream.of(LongIterator.empty()).appendIfEmpty(() -> LongStream.repeat(1L, Long.MAX_VALUE)),
                () -> LongStream.of(LongIterator.empty()).appendIfEmpty(() -> LongStream.repeat(1L, Long.MAX_VALUE)).cycled(2).toLongList());

        checkFallbackHugeRepeat(FloatStream.of(FloatIterator.empty()).defaultIfEmpty(() -> FloatStream.repeat(1f, Long.MAX_VALUE)),
                FloatStream.of(FloatIterator.empty()).appendIfEmpty(() -> FloatStream.repeat(1f, Long.MAX_VALUE)),
                FloatStream.of(FloatIterator.empty()).appendIfEmpty(() -> FloatStream.repeat(1f, Long.MAX_VALUE)),
                FloatStream.of(FloatIterator.empty()).appendIfEmpty(() -> FloatStream.repeat(1f, Long.MAX_VALUE)),
                () -> FloatStream.of(FloatIterator.empty()).appendIfEmpty(() -> FloatStream.repeat(1f, Long.MAX_VALUE)).cycled(2).toFloatList());

        checkFallbackHugeRepeat(DoubleStream.of(DoubleIterator.empty()).defaultIfEmpty(() -> DoubleStream.repeat(1d, Long.MAX_VALUE)),
                DoubleStream.of(DoubleIterator.empty()).appendIfEmpty(() -> DoubleStream.repeat(1d, Long.MAX_VALUE)),
                DoubleStream.of(DoubleIterator.empty()).appendIfEmpty(() -> DoubleStream.repeat(1d, Long.MAX_VALUE)),
                DoubleStream.of(DoubleIterator.empty()).appendIfEmpty(() -> DoubleStream.repeat(1d, Long.MAX_VALUE)),
                () -> DoubleStream.of(DoubleIterator.empty()).appendIfEmpty(() -> DoubleStream.repeat(1d, Long.MAX_VALUE)).cycled(2).toDoubleList());

        // 2) Fallback wrapping a huge finite cycle whose un-subtracted product exceeds Long.MAX_VALUE:
        //    skip().count() delegates through FallbackIterator.tryCountCycle() without overflowing or materializing.
        final long halfPlus = Long.MAX_VALUE / 2 + 10L; // 2 * halfPlus == Long.MAX_VALUE + 19
        assertEquals(Long.MAX_VALUE - 81L, IntStream.of(new NoReadDirectIntIterator(halfPlus)).cycled(2).appendIfEmpty(9).skip(100).count());
        assertEquals(Long.MAX_VALUE,
                ByteStream.of(ByteIterator.of((byte) 1, (byte) 2)).cycled(Long.MAX_VALUE).appendIfEmpty((byte) 9).skip(Long.MAX_VALUE).count());
        assertEquals(Long.MAX_VALUE, CharStream.of(CharIterator.of('a', 'b')).cycled(Long.MAX_VALUE).appendIfEmpty('z').skip(Long.MAX_VALUE).count());
        assertEquals(Long.MAX_VALUE,
                ShortStream.of(ShortIterator.of((short) 1, (short) 2)).cycled(Long.MAX_VALUE).appendIfEmpty((short) 9).skip(Long.MAX_VALUE).count());
        assertEquals(Long.MAX_VALUE, IntStream.of(IntIterator.of(1, 2)).cycled(Long.MAX_VALUE).appendIfEmpty(9).skip(Long.MAX_VALUE).count());
        assertEquals(Long.MAX_VALUE, LongStream.of(LongIterator.of(1L, 2L)).cycled(Long.MAX_VALUE).appendIfEmpty(9L).skip(Long.MAX_VALUE).count());
        assertEquals(Long.MAX_VALUE, FloatStream.of(FloatIterator.of(1f, 2f)).cycled(Long.MAX_VALUE).appendIfEmpty(9f).skip(Long.MAX_VALUE).count());
        assertEquals(Long.MAX_VALUE, DoubleStream.of(DoubleIterator.of(1d, 2d)).cycled(Long.MAX_VALUE).appendIfEmpty(9d).skip(Long.MAX_VALUE).count());

        // 3) coversPrefixForCount() and closed/stopped fallback behavior across all 7 primitive types
        checkFallbackPrefixAndClose(ByteStream.repeat((byte) 1, 100).appendIfEmpty((byte) 2));
        checkFallbackPrefixAndClose(CharStream.repeat('a', 100).appendIfEmpty('b'));
        checkFallbackPrefixAndClose(ShortStream.repeat((short) 1, 100).appendIfEmpty((short) 2));
        checkFallbackPrefixAndClose(IntStream.repeat(1, 100).appendIfEmpty(2));
        checkFallbackPrefixAndClose(LongStream.repeat(1L, 100).appendIfEmpty(2L));
        checkFallbackPrefixAndClose(FloatStream.repeat(1f, 100).appendIfEmpty(2f));
        checkFallbackPrefixAndClose(DoubleStream.repeat(1d, 100).appendIfEmpty(2d));
    }

    @SuppressWarnings("deprecation")
    private static void checkFallbackHugeRepeat(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> forSize, final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> forLimit,
            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> forSkip, final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> forArray, final Runnable forPrimList) {
        try (forSize) {
            final IteratorEx<?> iter = (IteratorEx<?>) forSize.iterator();
            assertEquals(Long.MAX_VALUE, ObjIteratorEx.wrappedSize(iter));
        }
        try (forLimit) {
            assertEquals(10L, forLimit.limit(10).count());
        }
        try (forSkip) {
            assertEquals(5L, forSkip.skip(Long.MAX_VALUE - 5).count());
        }
        try (var cycledArr = forArray.cycled(2)) {
            assertThrows(IllegalStateException.class, cycledArr::toArray);
        }
        assertThrows(IllegalStateException.class, forPrimList::run);
    }

    @SuppressWarnings("deprecation")
    private static void checkFallbackPrefixAndClose(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> stream) {
        final IteratorEx<?> iter = (IteratorEx<?>) stream.iterator();
        assertEquals(100L, ObjIteratorEx.wrappedSize(iter));
        assertTrue(ObjIteratorEx.wrappedCoversPrefix(iter, 0));
        assertTrue(ObjIteratorEx.wrappedCoversPrefix(iter, 100));
        assertFalse(ObjIteratorEx.wrappedCoversPrefix(iter, 101));

        stream.close();
        assertEquals(0L, ObjIteratorEx.wrappedSize(iter));
        assertTrue(ObjIteratorEx.wrappedCoversPrefix(iter, 0));
        assertFalse(ObjIteratorEx.wrappedCoversPrefix(iter, 1));
        assertEquals(0L, ObjIteratorEx.tryCountCycle(iter, 0, 10, true));
    }

    // -------------------------------------------------------------------------
    // #53: Unbounded & bounded CycleIterator.tryCountCycle preserves fresh
    //      retained cursors on limited counts across all 7 primitive streams
    // -------------------------------------------------------------------------

    @Test
    void retainedPrimitiveFallbackBoundsKeepTheirSuffix() {
        checkRetainedFallback(() -> ByteStream.repeat((byte) 2, 10).cycled(1_000).appendIfEmpty((byte) 9), it -> ByteStream.of((ByteIterator) it), (byte) 2);
        checkRetainedFallback(() -> CharStream.repeat((char) 2, 10).cycled(1_000).appendIfEmpty((char) 9), it -> CharStream.of((CharIterator) it), (char) 2);
        checkRetainedFallback(() -> ShortStream.repeat((short) 2, 10).cycled(1_000).appendIfEmpty((short) 9), it -> ShortStream.of((ShortIterator) it),
                (short) 2);
        checkRetainedFallback(() -> IntStream.range(0, 10).cycled(1_000).appendIfEmpty((int) 9), it -> IntStream.of((IntIterator) it), (int) 2);
        checkRetainedFallback(() -> LongStream.repeat((long) 2, 10).cycled(1_000).appendIfEmpty((long) 9), it -> LongStream.of((LongIterator) it), (long) 2);
        checkRetainedFallback(() -> FloatStream.repeat((float) 2, 10).cycled(1_000).appendIfEmpty((float) 9), it -> FloatStream.of((FloatIterator) it),
                (float) 2);
        checkRetainedFallback(() -> DoubleStream.repeat((double) 2, 10).cycled(1_000).appendIfEmpty((double) 9), it -> DoubleStream.of((DoubleIterator) it),
                (double) 2);
    }

    @SuppressWarnings("deprecation")
    private static <S extends BaseStream<?, ?, ?, ?, ?, ?, ?, S>> void checkRetainedFallback(final Supplier<S> source,
            final Function<java.util.Iterator<?>, S> rewrap, final Object expected) {
        for (final boolean limited : new boolean[] { false, true }) {
            try (S stream = limited ? source.get().skip(2).limit(1_504) : source.get().skip(2)) {
                final var retained = stream.iterator();
                assertEquals(1_500, rewrap.apply(retained).limit(1_500).count());
                assertTrue(retained.hasNext());
                assertEquals(expected, retained.next());
                // The skip is spent exactly once and the retained limit has three positions left.
                assertEquals(limited ? 3 : 8_497, rewrap.apply(retained).count());
                assertFalse(retained.hasNext());
            }
        }
    }

    @Test
    void freshPrimitiveCycleCountsDoNotBufferAndObserveClose() throws Exception {
        checkFreshCycle(next -> ByteStream.generate(() -> (byte) next.getAsInt()));
        checkFreshCycle(next -> CharStream.generate(() -> (char) next.getAsInt()));
        checkFreshCycle(next -> ShortStream.generate(() -> (short) next.getAsInt()));
        checkFreshCycle(next -> IntStream.generate(() -> next.getAsInt()));
        checkFreshCycle(next -> LongStream.generate(() -> next.getAsInt()));
        checkFreshCycle(next -> FloatStream.generate(() -> next.getAsInt()));
        checkFreshCycle(next -> DoubleStream.generate(() -> next.getAsInt()));
    }

    private static <S extends BaseStream<?, ?, ?, ?, ?, ?, ?, S>> void checkFreshCycle(final Function<IntSupplier, S> factory) throws Exception {
        for (final boolean bounded : new boolean[] { false, true }) {
            final int[] reads = { 0 };
            final S source = factory.apply(() -> ++reads[0]);
            final S cycle = bounded ? source.cycled(2) : source.cycled();
            final Object cursor = cycleCursor(cycle);
            final Field cache = cursor.getClass().getDeclaredField("list");
            cache.setAccessible(true);
            assertEquals(100_000, cycle.skip(3).limit(100_000).count());
            assertEquals(100_003, reads[0]);
            assertTrue(cache.get(cursor) == null, "A fresh terminal count must not allocate a cycle cache");

            reads[0] = 0;
            final AtomicReference<S> current = new AtomicReference<>();
            final S closing = factory.apply(() -> {
                if (++reads[0] == 3) {
                    current.get().close();
                }
                return 1;
            });
            final S limited = (bounded ? closing.cycled(2) : closing.cycled()).limit(100_000);
            current.set(limited);
            assertEquals(0, limited.count());
            assertTrue(reads[0] >= 3 && reads[0] <= StreamBase.SCAN_CLOSED_CHECK_INTERVAL);
        }
    }

    // Inspect the backing cursor without calling iterator(), which would require replay.
    private static Object cycleCursor(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> cycle) throws ReflectiveOperationException {
        final Field elements = cycle.getClass().getDeclaredField("elements");
        elements.setAccessible(true);
        return elements.get(cycle);
    }

    @Test
    void nestedCyclesFlatMapAndConcatPreservePrimitiveCursorOwnership() throws Exception {
        checkCycleOwnership(() -> ByteStream.of(ByteIterator.of((byte) 1, (byte) 2)), child -> ByteStream.of((byte) 0).flatMap(x -> child), ByteStream::concat);
        checkCycleOwnership(() -> CharStream.of(CharIterator.of('a', 'b')), child -> CharStream.of('x').flatMap(x -> child), CharStream::concat);
        checkCycleOwnership(() -> ShortStream.of(ShortIterator.of((short) 1, (short) 2)), child -> ShortStream.of((short) 0).flatMap(x -> child),
                ShortStream::concat);
        checkCycleOwnership(() -> IntStream.of(IntIterator.of(1, 2)), child -> IntStream.of(0).flatMap(x -> child), IntStream::concat);
        checkCycleOwnership(() -> LongStream.of(LongIterator.of(1L, 2L)), child -> LongStream.of(0L).flatMap(x -> child), LongStream::concat);
        checkCycleOwnership(() -> FloatStream.of(FloatIterator.of(1f, 2f)), child -> FloatStream.of(0f).flatMap(x -> child), FloatStream::concat);
        checkCycleOwnership(() -> DoubleStream.of(DoubleIterator.of(1d, 2d)), child -> DoubleStream.of(0d).flatMap(x -> child), DoubleStream::concat);
    }

    private static <S extends BaseStream<?, ?, ?, ?, ?, ?, ?, S>> void checkCycleOwnership(final Supplier<S> source, final Function<S, S> flatMap,
            final BinaryOperator<S> concat) throws ReflectiveOperationException {
        final List<?> period = source.get().toList();
        for (final Function<S, S> operator : List.<Function<S, S>> of(s -> s.cycled(), s -> s.cycled(2), flatMap, s -> concat.apply(s, source.get()))) {
            // Fresh counts and first-round reads acquire the inner cursor separately.
            for (final boolean count : new boolean[] { false, true }) {
                try (S inner = source.get().cycled(2);
                     S outer = operator.apply(inner).limit(1)) {
                    if (count) {
                        assertEquals(1, outer.count());
                    } else {
                        assertEquals(period.subList(0, 1), outer.toList());
                    }
                    assertCycleOwnership(inner, false);
                }
            }

            checkExposedCycle(source, operator, period);

            // A lazy operator must still reject an input closed before its first read.
            try (S inner = source.get().cycled(2);
                 S outer = operator.apply(inner).limit(1)) {
                inner.close();
                assertThrows(IllegalStateException.class, outer::count);
            }
        }
    }

    @Test
    void zipAndMergePreservePrimitiveCursorOwnership() throws Exception {
        checkZipAndMergeOwnership(() -> ByteStream.of(ByteIterator.of((byte) 1, (byte) 2)), () -> ByteStream.of((byte) 1, (byte) 2),
                (a, b) -> a.zipWith(b, (x, y) -> x), (a, b) -> a.mergeWith(b, (x, y) -> MergeResult.TAKE_FIRST));
        checkZipAndMergeOwnership(() -> CharStream.of(CharIterator.of('a', 'b')), () -> CharStream.of('a', 'b'), (a, b) -> a.zipWith(b, (x, y) -> x),
                (a, b) -> a.mergeWith(b, (x, y) -> MergeResult.TAKE_FIRST));
        checkZipAndMergeOwnership(() -> ShortStream.of(ShortIterator.of((short) 1, (short) 2)), () -> ShortStream.of((short) 1, (short) 2),
                (a, b) -> a.zipWith(b, (x, y) -> x), (a, b) -> a.mergeWith(b, (x, y) -> MergeResult.TAKE_FIRST));
        checkZipAndMergeOwnership(() -> IntStream.of(IntIterator.of(1, 2)), () -> IntStream.of(1, 2), (a, b) -> a.zipWith(b, (x, y) -> x),
                (a, b) -> a.mergeWith(b, (x, y) -> MergeResult.TAKE_FIRST));
        checkZipAndMergeOwnership(() -> LongStream.of(LongIterator.of(1L, 2L)), () -> LongStream.of(1L, 2L), (a, b) -> a.zipWith(b, (x, y) -> x),
                (a, b) -> a.mergeWith(b, (x, y) -> MergeResult.TAKE_FIRST));
        checkZipAndMergeOwnership(() -> FloatStream.of(FloatIterator.of(1f, 2f)), () -> FloatStream.of(1f, 2f), (a, b) -> a.zipWith(b, (x, y) -> x),
                (a, b) -> a.mergeWith(b, (x, y) -> MergeResult.TAKE_FIRST));
        checkZipAndMergeOwnership(() -> DoubleStream.of(DoubleIterator.of(1d, 2d)), () -> DoubleStream.of(1d, 2d), (a, b) -> a.zipWith(b, (x, y) -> x),
                (a, b) -> a.mergeWith(b, (x, y) -> MergeResult.TAKE_FIRST));
    }

    private static <S extends BaseStream<?, ?, ?, ?, ?, ?, ?, S>> void checkZipAndMergeOwnership(final Supplier<S> source, final Supplier<S> array,
            final BinaryOperator<S> zip, final BinaryOperator<S> merge) throws ReflectiveOperationException {
        final List<?> period = source.get().toList();
        for (final BinaryOperator<S> operator : List.of(zip, merge)) {
            try (S left = source.get().cycled(2);
                 S right = source.get().cycled(2);
                 S result = operator.apply(left, right)) {
                assertEquals(period.subList(0, 1), result.limit(1).toList());
                assertCycleOwnership(left, false);
                assertCycleOwnership(right, false);
            }
            checkExposedCycle(source, cycle -> operator.apply(cycle, array.get()), period);
        }

        // Both parallel implementations open their inputs directly. Workers can read ahead.
        try (S left = source.get().cycled(2);
             S right = source.get().cycled(2);
             S result = zip.apply(left.parallel(2), right)) {
            assertEquals(4, result.count());
            assertCycleOwnership(left, false);
            assertCycleOwnership(right, false);
        }
        try (S right = source.get().cycled(2);
             S result = zip.apply(array.get().parallel(2), right)) {
            assertEquals(2, result.count());
            assertCycleOwnership(right, false);
        }
    }

    @Test
    void parallelZipKeepsPaddedAndThirdInputsPrivate() throws ReflectiveOperationException {
        final List<BinaryOperator<IntStream>> operators = List.of((a, b) -> a.zipWith(b, 0, 0, (x, y) -> y),
                (a, c) -> a.zipWith(IntStream.of(1, 2, 3, 4), c, (x, y, z) -> z), (a, c) -> a.zipWith(IntStream.of(1), c, 0, 0, 0, (x, y, z) -> z));
        for (final BinaryOperator<IntStream> zip : operators) {
            for (final boolean array : new boolean[] { false, true }) {
                try (IntStream first = array ? IntStream.of(1, 2, 3, 4) : IntStream.of(IntIterator.of(1, 2, 3, 4));
                     IntStream cycle = IntStream.of(IntIterator.of(5, 6)).cycled(2);
                     IntStream result = zip.apply(first.parallel(2), cycle)) {
                    assertEquals(List.of(5, 5, 6, 6), result.toList().stream().sorted().toList());
                    assertCycleOwnership(cycle, false);
                }
            }
        }
    }

    @SuppressWarnings("deprecation")
    private static <S extends BaseStream<?, ?, ?, ?, ?, ?, ?, S>> void checkExposedCycle(final Supplier<S> source, final Function<S, S> operator,
            final List<?> period) throws ReflectiveOperationException {
        try (S inner = source.get().cycled(2)) {
            final var exposed = inner.iterator();
            assertEquals(1, operator.apply(inner).limit(1).count());
            assertCycleOwnership(inner, true);
            assertEquals(period.get(1), exposed.next());
            assertEquals(period.get(0), exposed.next());
            assertEquals(period.get(1), exposed.next());
            assertFalse(exposed.hasNext());
        }
    }

    private static void assertCycleOwnership(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> cycle, final boolean exposed) throws ReflectiveOperationException {
        final Object cursor = cycleCursor(cycle);
        final Field retained = cursor.getClass().getSuperclass().getDeclaredField("retained");
        retained.setAccessible(true);
        assertEquals(exposed, retained.getBoolean(cursor), "cycle cursor retention");
        final Field shared = StreamBase.class.getDeclaredField("iteratorShared");
        shared.setAccessible(true);
        assertEquals(exposed, shared.getBoolean(cycle), "stream iterator sharing");
    }

    @Test
    void largeFreshIntCycleCount() {
        assertEquals(20_000_000L, IntStream.generate(() -> 1).cycled().limit(20_000_000).count());
        assertEquals(20_000_000L, IntStream.generate(() -> 1).cycled(2).limit(20_000_000).count());
        assertEquals(20_000_000L, IntStream.generate(() -> 1).cycled().boxed().limit(20_000_000).count());
    }

    @Test
    void privatePrimitiveCycleAdaptersDoNotBuffer() throws Exception {
        checkPrivateAdapters(next -> ByteStream.generate(() -> (byte) next.getAsInt()), ByteStream::boxed);
        checkPrivateAdapters(next -> CharStream.generate(() -> (char) next.getAsInt()), CharStream::boxed);
        checkPrivateAdapters(next -> ShortStream.generate(() -> (short) next.getAsInt()), ShortStream::boxed);
        checkPrivateAdapters(next -> IntStream.generate(() -> next.getAsInt()), IntStream::boxed);
        checkPrivateAdapters(next -> LongStream.generate(() -> next.getAsInt()), LongStream::boxed);
        checkPrivateAdapters(next -> FloatStream.generate(() -> next.getAsInt()), FloatStream::boxed);
        checkPrivateAdapters(next -> DoubleStream.generate(() -> next.getAsInt()), DoubleStream::boxed);
    }

    private static <S extends BaseStream<?, ?, ?, ?, ?, ?, ?, S>> void checkPrivateAdapters(final Function<IntSupplier, S> factory,
            final Function<S, Stream<?>> box) throws Exception {
        for (final boolean bounded : new boolean[] { false, true }) {
            for (int mode = 0; mode < 4; mode++) {
                final int[] reads = { 0 };
                final S source = factory.apply(() -> ++reads[0]);
                final S cycle = bounded ? source.cycled(2) : source.cycled();
                final Object cursor = cycleCursor(cycle);
                final Field cache = cursor.getClass().getDeclaredField("list");
                cache.setAccessible(true);
                final Stream<?> view = switch (mode) {
                    case 0 -> cycle.indexed();
                    case 1 -> box.apply(cycle.skip(3));
                    case 2 -> box.apply(cycle.limit(120_000));
                    default -> cycle.skip(3).limit(120_000).indexed();
                };
                assertEquals(100_000, view.limit(100_000).count());
                assertEquals(mode == 1 || mode == 3 ? 100_003 : 100_000, reads[0]);
                assertTrue(cache.get(cursor) == null, "A private adapter must not force replay");
            }
        }
    }

    @Test
    void exposedPrimitiveAdaptersPreserveCyclePositions() {
        for (final boolean bounded : new boolean[] { false, true }) {
            final IntStream first = IntStream.generate(new AtomicInteger()::incrementAndGet);
            final Stream<Integer> boxed = (bounded ? first.cycled(2) : first.cycled()).skip(2).limit(2_000).boxed();
            final var held = boxed.iteratorEx();
            assertEquals(1_500, boxed.limit(1_500).count());
            assertEquals(1_503, held.next());
            assertEquals(499, held.count());

            final IntStream second = IntStream.generate(new AtomicInteger()::incrementAndGet);
            final var indexed = (bounded ? second.cycled(2) : second.cycled()).skip(2).indexed();
            final var indexedCursor = indexed.iteratorEx();
            assertEquals(1_500, indexed.limit(1_500).count());
            assertEquals(1_500, indexedCursor.next().index());
            assertEquals(1_504, indexedCursor.next().value());
        }
    }

    @Test
    void boxedPrimitiveCyclePreservesAnExposedCursor() {
        for (final boolean bounded : new boolean[] { false, true }) {
            final IntStream source = IntStream.of(IntIterator.of(1, 2, 3));
            final Stream<Integer> boxed = (bounded ? source.cycled(3) : source.cycled()).boxed();
            final var retained = boxed.iteratorEx();
            assertEquals(4, boxed.limit(4).count());
            assertEquals(2, retained.next());
            assertEquals(3, retained.next());
            assertEquals(1, retained.next());
        }
    }

    @Test
    void testRetainedCycleCursorSurvivesLimitedCountAcrossAll7Primitives() {
        // Test all 7 primitive families for BOTH unbounded cycled() and bounded cycled(3)
        // using both sub-stream wrapping PrimStream.of(retained).limit(k).count() and direct cycle.limit(k).count().

        // Byte
        checkRetainedByteCycle(false);
        checkRetainedByteCycle(true);

        // Char
        checkRetainedCharCycle(false);
        checkRetainedCharCycle(true);

        // Short
        checkRetainedShortCycle(false);
        checkRetainedShortCycle(true);

        // Int
        checkRetainedIntCycle(false);
        checkRetainedIntCycle(true);

        // Long
        checkRetainedLongCycle(false);
        checkRetainedLongCycle(true);

        // Float
        checkRetainedFloatCycle(false);
        checkRetainedFloatCycle(true);

        // Double
        checkRetainedDoubleCycle(false);
        checkRetainedDoubleCycle(true);
    }

    private static void checkRetainedByteCycle(final boolean bounded) {
        // Partial first-round limited count via sub-stream wrapping retained cursor
        try (ByteStream cycle = bounded ? ByteStream.of(ByteIterator.of((byte) 1, (byte) 2, (byte) 3)).cycled(3)
                : ByteStream.of(ByteIterator.of((byte) 1, (byte) 2, (byte) 3)).cycled()) {
            final ByteIteratorEx retained = cycle.iteratorEx();
            assertEquals(2L, ByteStream.of(retained).limit(2).count());
            assertTrue(retained.hasNext());
            assertEquals((byte) 3, retained.nextByte());
            assertEquals((byte) 1, retained.nextByte());
            if (bounded) {
                assertArrayEquals(new byte[] { 2, 3, 1, 2, 3 }, retained.toArray());
                assertFalse(retained.hasNext());
            } else {
                assertEquals((byte) 2, retained.nextByte());
                assertEquals((byte) 3, retained.nextByte());
                assertTrue(retained.hasNext());
            }
        }

        // Cross-round limited count + skip on fresh retained cursor
        try (ByteStream cycle = bounded ? ByteStream.of(ByteIterator.of((byte) 1, (byte) 2, (byte) 3)).cycled(3)
                : ByteStream.of(ByteIterator.of((byte) 1, (byte) 2, (byte) 3)).cycled()) {
            final ByteIteratorEx retained = cycle.iteratorEx();
            assertEquals(4L, ByteStream.of(retained).skip(1).limit(4).count());
            assertEquals((byte) 3, retained.nextByte());
            if (bounded) {
                assertArrayEquals(new byte[] { 1, 2, 3 }, retained.toArray());
                assertFalse(retained.hasNext());
            } else {
                assertEquals((byte) 1, retained.nextByte());
            }
        }

        // Known-size DirectSelection source (repeat) with small limited count
        try (ByteStream cycle = bounded ? ByteStream.repeat((byte) 7, 12).cycled(2) : ByteStream.repeat((byte) 7, 12).cycled()) {
            final ByteIteratorEx retained = cycle.iteratorEx();
            assertEquals(4L, ByteStream.of(retained).limit(4).count());
            assertTrue(retained.hasNext());
            assertEquals((byte) 7, retained.nextByte());
            if (bounded) {
                assertEquals(19L, retained.count());
                assertFalse(retained.hasNext());
            }
        }

        // Bounded full consumption exhausts retained cursor cleanly
        if (bounded) {
            try (ByteStream cycle = ByteStream.of(ByteIterator.of((byte) 1, (byte) 2, (byte) 3)).cycled(3)) {
                final ByteIteratorEx retained = cycle.iteratorEx();
                assertEquals(9L, ByteStream.of(retained).limit(20).count());
                assertFalse(retained.hasNext());
            }
        }
    }

    private static void checkRetainedCharCycle(final boolean bounded) {
        try (CharStream cycle = bounded ? CharStream.of(CharIterator.of('a', 'b', 'c')).cycled(3) : CharStream.of(CharIterator.of('a', 'b', 'c')).cycled()) {
            final CharIteratorEx retained = cycle.iteratorEx();
            assertEquals(2L, CharStream.of(retained).limit(2).count());
            assertTrue(retained.hasNext());
            assertEquals('c', retained.nextChar());
            assertEquals('a', retained.nextChar());
            if (bounded) {
                assertArrayEquals(new char[] { 'b', 'c', 'a', 'b', 'c' }, retained.toArray());
                assertFalse(retained.hasNext());
            } else {
                assertEquals('b', retained.nextChar());
                assertTrue(retained.hasNext());
            }
        }

        try (CharStream cycle = bounded ? CharStream.repeat('x', 10).cycled(2) : CharStream.repeat('x', 10).cycled()) {
            final CharIteratorEx retained = cycle.iteratorEx();
            assertEquals(3L, cycle.limit(3).count());
            assertTrue(retained.hasNext());
            assertEquals('x', retained.nextChar());
            if (bounded) {
                assertEquals(16L, retained.count());
            }
        }
    }

    private static void checkRetainedShortCycle(final boolean bounded) {
        try (ShortStream cycle = bounded ? ShortStream.of(ShortIterator.of((short) 1, (short) 2, (short) 3)).cycled(3)
                : ShortStream.of(ShortIterator.of((short) 1, (short) 2, (short) 3)).cycled()) {
            final ShortIteratorEx retained = cycle.iteratorEx();
            assertEquals(5L, ShortStream.of(retained).limit(5).count());
            assertTrue(retained.hasNext());
            assertEquals((short) 3, retained.nextShort());
            if (bounded) {
                assertArrayEquals(new short[] { 1, 2, 3 }, retained.toArray());
                assertFalse(retained.hasNext());
            } else {
                assertEquals((short) 1, retained.nextShort());
            }
        }

        try (ShortStream cycle = bounded ? ShortStream.repeat((short) 9, 10).cycled(2) : ShortStream.repeat((short) 9, 10).cycled()) {
            final ShortIteratorEx retained = cycle.iteratorEx();
            assertEquals(4L, ShortStream.of(retained).limit(4).count());
            assertEquals((short) 9, retained.nextShort());
            if (bounded) {
                assertEquals(15L, retained.count());
            }
        }
    }

    private static void checkRetainedIntCycle(final boolean bounded) {
        try (IntStream cycle = bounded ? IntStream.of(IntIterator.of(10, 20, 30)).cycled(3) : IntStream.of(IntIterator.of(10, 20, 30)).cycled()) {
            final IntIteratorEx retained = cycle.iteratorEx();
            assertEquals(2L, IntStream.of(retained).limit(2).count());
            assertEquals(30, retained.nextInt());
            if (bounded) {
                assertArrayEquals(new int[] { 10, 20, 30, 10, 20, 30 }, retained.toArray());
                assertFalse(retained.hasNext());
            } else {
                assertEquals(10, retained.nextInt());
                assertTrue(retained.hasNext());
            }
        }

        try (IntStream cycle = bounded ? IntStream.range(0, 12).cycled(2) : IntStream.range(0, 12).cycled()) {
            final IntIteratorEx retained = cycle.iteratorEx();
            assertEquals(4L, IntStream.of(retained).limit(4).count());
            assertEquals(4, retained.nextInt());
            if (bounded) {
                assertEquals(19L, retained.count());
            }
        }

        // limit(0) leaves fresh cursor completely intact
        try (IntStream cycle = bounded ? IntStream.range(0, 5).cycled(2) : IntStream.range(0, 5).cycled()) {
            final IntIteratorEx retained = cycle.iteratorEx();
            assertEquals(0L, IntStream.of(retained).limit(0).count());
            assertEquals(0, retained.nextInt());
        }

        // Empty source cycled returns 0 and stays empty
        try (IntStream cycle = bounded ? IntStream.of(IntIterator.empty()).cycled(3) : IntStream.of(IntIterator.empty()).cycled()) {
            final IntIteratorEx retained = cycle.iteratorEx();
            assertEquals(0L, IntStream.of(retained).limit(5).count());
            assertFalse(retained.hasNext());
        }
    }

    private static void checkRetainedLongCycle(final boolean bounded) {
        try (LongStream cycle = bounded ? LongStream.of(LongIterator.of(1L, 2L, 3L)).cycled(3) : LongStream.of(LongIterator.of(1L, 2L, 3L)).cycled()) {
            final LongIteratorEx retained = cycle.iteratorEx();
            assertEquals(2L, LongStream.of(retained).limit(2).count());
            assertEquals(3L, retained.nextLong());
            if (bounded) {
                assertArrayEquals(new long[] { 1L, 2L, 3L, 1L, 2L, 3L }, retained.toArray());
                assertFalse(retained.hasNext());
            } else {
                assertEquals(1L, retained.nextLong());
            }
        }

        // Huge LongStream.range period: small limit and medium skip+limit both preserve exact retained cursor position
        final long huge = Integer.MAX_VALUE + 23L;
        try (LongStream cycle = bounded ? LongStream.range(0, huge).cycled(3) : LongStream.range(0, huge).cycled()) {
            final LongIteratorEx retained = cycle.iteratorEx();
            assertEquals(5L, LongStream.of(retained).limit(5).count());
            assertEquals(5L, retained.nextLong());
        }
        try (LongStream cycle = bounded ? LongStream.range(0, huge).cycled(3) : LongStream.range(0, huge).cycled()) {
            final LongIteratorEx retained = cycle.iteratorEx();
            assertEquals(5L, LongStream.of(retained).skip(10_000).limit(5).count());
            assertEquals(10_005L, retained.nextLong());
        }
    }

    private static void checkRetainedFloatCycle(final boolean bounded) {
        try (FloatStream cycle = bounded ? FloatStream.of(FloatIterator.of(1f, 2f, 3f)).cycled(3) : FloatStream.of(FloatIterator.of(1f, 2f, 3f)).cycled()) {
            final FloatIteratorEx retained = cycle.iteratorEx();
            assertEquals(2L, FloatStream.of(retained).limit(2).count());
            assertEquals(3f, retained.nextFloat());
            if (bounded) {
                assertArrayEquals(new float[] { 1f, 2f, 3f, 1f, 2f, 3f }, retained.toArray());
                assertFalse(retained.hasNext());
            } else {
                assertEquals(1f, retained.nextFloat());
            }
        }

        try (FloatStream cycle = bounded ? FloatStream.repeat(2.5f, 10).cycled(2) : FloatStream.repeat(2.5f, 10).cycled()) {
            final FloatIteratorEx retained = cycle.iteratorEx();
            assertEquals(4L, FloatStream.of(retained).limit(4).count());
            assertEquals(2.5f, retained.nextFloat());
            if (bounded) {
                assertEquals(15L, retained.count());
            }
        }
    }

    private static void checkRetainedDoubleCycle(final boolean bounded) {
        try (DoubleStream cycle = bounded ? DoubleStream.of(DoubleIterator.of(1d, 2d, 3d)).cycled(3)
                : DoubleStream.of(DoubleIterator.of(1d, 2d, 3d)).cycled()) {
            final DoubleIteratorEx retained = cycle.iteratorEx();
            assertEquals(2L, DoubleStream.of(retained).limit(2).count());
            assertEquals(3d, retained.nextDouble());
            if (bounded) {
                assertArrayEquals(new double[] { 1d, 2d, 3d, 1d, 2d, 3d }, retained.toArray());
                assertFalse(retained.hasNext());
            } else {
                assertEquals(1d, retained.nextDouble());
            }
        }

        try (DoubleStream cycle = bounded ? DoubleStream.repeat(3.5d, 10).cycled(2) : DoubleStream.repeat(3.5d, 10).cycled()) {
            final DoubleIteratorEx retained = cycle.iteratorEx();
            assertEquals(4L, DoubleStream.of(retained).limit(4).count());
            assertEquals(3.5d, retained.nextDouble());
            if (bounded) {
                assertEquals(15L, retained.count());
            }
        }
    }

    // -------------------------------------------------------------------------
    // #84: IntersectionIterator & DifferenceIterator SELECTING reentrancy guard
    //      across all 7 primitive streams
    // -------------------------------------------------------------------------

    @Test
    void testIntersectionAndDifferenceRejectReentrantCallbacksAcrossAll7Primitives() {
        for (final boolean intersection : new boolean[] { true, false }) {
            checkSetOpReentrancy(intersection, reenter -> ByteStream.of(new ByteIterator() {
                private final byte[] vals = { 1, 2, 3 };
                private int i;
                private boolean fired;

                @Override
                public boolean hasNext() {
                    if (i == 1 && !fired) {
                        fired = true;
                        reenter.run();
                    }
                    return i < vals.length;
                }

                @Override
                public byte nextByte() {
                    return vals[i++];
                }
            }), List.of((byte) 2), intersection ? List.of((byte) 2) : List.of((byte) 1, (byte) 3));

            checkSetOpReentrancy(intersection, reenter -> CharStream.of(new CharIterator() {
                private final char[] vals = { 'a', 'b', 'c' };
                private int i;
                private boolean fired;

                @Override
                public boolean hasNext() {
                    if (i == 1 && !fired) {
                        fired = true;
                        reenter.run();
                    }
                    return i < vals.length;
                }

                @Override
                public char nextChar() {
                    return vals[i++];
                }
            }), List.of('b'), intersection ? List.of('b') : List.of('a', 'c'));

            checkSetOpReentrancy(intersection, reenter -> ShortStream.of(new ShortIterator() {
                private final short[] vals = { 1, 2, 3 };
                private int i;
                private boolean fired;

                @Override
                public boolean hasNext() {
                    if (i == 1 && !fired) {
                        fired = true;
                        reenter.run();
                    }
                    return i < vals.length;
                }

                @Override
                public short nextShort() {
                    return vals[i++];
                }
            }), List.of((short) 2), intersection ? List.of((short) 2) : List.of((short) 1, (short) 3));

            checkSetOpReentrancy(intersection, reenter -> IntStream.of(new IntIterator() {
                private final int[] vals = { 1, 2, 3 };
                private int i;
                private boolean fired;

                @Override
                public boolean hasNext() {
                    if (i == 1 && !fired) {
                        fired = true;
                        reenter.run();
                    }
                    return i < vals.length;
                }

                @Override
                public int nextInt() {
                    return vals[i++];
                }
            }), List.of(2), intersection ? List.of(2) : List.of(1, 3));

            checkSetOpReentrancy(intersection, reenter -> LongStream.of(new LongIterator() {
                private final long[] vals = { 1L, 2L, 3L };
                private int i;
                private boolean fired;

                @Override
                public boolean hasNext() {
                    if (i == 1 && !fired) {
                        fired = true;
                        reenter.run();
                    }
                    return i < vals.length;
                }

                @Override
                public long nextLong() {
                    return vals[i++];
                }
            }), List.of(2L), intersection ? List.of(2L) : List.of(1L, 3L));

            checkSetOpReentrancy(intersection, reenter -> FloatStream.of(new FloatIterator() {
                private final float[] vals = { 1f, 2f, 3f };
                private int i;
                private boolean fired;

                @Override
                public boolean hasNext() {
                    if (i == 1 && !fired) {
                        fired = true;
                        reenter.run();
                    }
                    return i < vals.length;
                }

                @Override
                public float nextFloat() {
                    return vals[i++];
                }
            }), List.of(2f), intersection ? List.of(2f) : List.of(1f, 3f));

            checkSetOpReentrancy(intersection, reenter -> DoubleStream.of(new DoubleIterator() {
                private final double[] vals = { 1d, 2d, 3d };
                private int i;
                private boolean fired;

                @Override
                public boolean hasNext() {
                    if (i == 1 && !fired) {
                        fired = true;
                        reenter.run();
                    }
                    return i < vals.length;
                }

                @Override
                public double nextDouble() {
                    return vals[i++];
                }
            }), List.of(2d), intersection ? List.of(2d) : List.of(1d, 3d));
        }

        // Also test reentrancy during drainIntersection (remaining == 0)
        final AtomicReference<IntIteratorEx> active = new AtomicReference<>();
        final AtomicInteger reentries = new AtomicInteger();
        final IntIterator source = new IntIterator() {
            private final int[] vals = { 2, 99 };
            private int i;

            @Override
            public boolean hasNext() {
                if (i == 1 && reentries.get() == 0) {
                    reentries.incrementAndGet();
                    assertThrows(IllegalStateException.class, active.get()::hasNext);
                    assertThrows(IllegalStateException.class, active.get()::nextInt);
                }
                return i < vals.length;
            }

            @Override
            public int nextInt() {
                return vals[i++];
            }
        };
        try (IntStream s = IntStream.of(source).intersection(List.of(2))) {
            final IntIteratorEx it = s.iteratorEx();
            active.set(it);
            assertEquals(2, it.nextInt());
            assertFalse(it.hasNext());
            assertEquals(1, reentries.get());
        }
    }

    @SuppressWarnings("deprecation")
    private static void checkSetOpReentrancy(final boolean intersection,
            final java.util.function.Function<Runnable, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> factory, final List<?> rhs, final List<?> expected) {
        final AtomicReference<IteratorEx<?>> cursor = new AtomicReference<>();
        final AtomicInteger calls = new AtomicInteger();
        final var src = factory.apply(() -> {
            calls.incrementAndGet();
            assertThrows(IllegalStateException.class, cursor.get()::hasNext);
            assertThrows(IllegalStateException.class, cursor.get()::next);
        });
        try (var stream = intersection ? src.intersection(rhs) : src.difference(rhs)) {
            final IteratorEx<?> it = (IteratorEx<?>) stream.iterator();
            cursor.set(it);
            final List<Object> actual = new ArrayList<>();
            while (it.hasNext()) {
                actual.add(it.next());
            }
            assertEquals(expected, actual);
            assertEquals(1, calls.get());
            assertFalse(it.hasNext());
            assertThrows(NoSuchElementException.class, it::next);
        }
    }

    // -------------------------------------------------------------------------
    // #85: reverseSortedIterator.init() loading/checkSelection reentrancy guard
    //      across all 7 primitive streams
    // -------------------------------------------------------------------------

    @Test
    void testReverseSortedRejectsReentrantSourceCallbacksAcrossAll7Primitives() {
        checkReverseSortedReentrancy(reenter -> ByteStream.of(new ByteIterator() {
            private final byte[] vals = { 2, 1, 3 };
            private int i;
            private boolean fired;

            @Override
            public boolean hasNext() {
                return i < vals.length;
            }

            @Override
            public byte nextByte() {
                if (i == 1 && !fired) {
                    fired = true;
                    reenter.run();
                }
                return vals[i++];
            }
        }), List.of((byte) 3, (byte) 2, (byte) 1));

        checkReverseSortedReentrancy(reenter -> CharStream.of(new CharIterator() {
            private final char[] vals = { 'b', 'a', 'c' };
            private int i;
            private boolean fired;

            @Override
            public boolean hasNext() {
                return i < vals.length;
            }

            @Override
            public char nextChar() {
                if (i == 1 && !fired) {
                    fired = true;
                    reenter.run();
                }
                return vals[i++];
            }
        }), List.of('c', 'b', 'a'));

        checkReverseSortedReentrancy(reenter -> ShortStream.of(new ShortIterator() {
            private final short[] vals = { 2, 1, 3 };
            private int i;
            private boolean fired;

            @Override
            public boolean hasNext() {
                return i < vals.length;
            }

            @Override
            public short nextShort() {
                if (i == 1 && !fired) {
                    fired = true;
                    reenter.run();
                }
                return vals[i++];
            }
        }), List.of((short) 3, (short) 2, (short) 1));

        checkReverseSortedReentrancy(reenter -> IntStream.of(new IntIterator() {
            private final int[] vals = { 2, 1, 3 };
            private int i;
            private boolean fired;

            @Override
            public boolean hasNext() {
                return i < vals.length;
            }

            @Override
            public int nextInt() {
                if (i == 1 && !fired) {
                    fired = true;
                    reenter.run();
                }
                return vals[i++];
            }
        }), List.of(3, 2, 1));

        checkReverseSortedReentrancy(reenter -> LongStream.of(new LongIterator() {
            private final long[] vals = { 2L, 1L, 3L };
            private int i;
            private boolean fired;

            @Override
            public boolean hasNext() {
                return i < vals.length;
            }

            @Override
            public long nextLong() {
                if (i == 1 && !fired) {
                    fired = true;
                    reenter.run();
                }
                return vals[i++];
            }
        }), List.of(3L, 2L, 1L));

        checkReverseSortedReentrancy(reenter -> FloatStream.of(new FloatIterator() {
            private final float[] vals = { 2f, 1f, 3f };
            private int i;
            private boolean fired;

            @Override
            public boolean hasNext() {
                return i < vals.length;
            }

            @Override
            public float nextFloat() {
                if (i == 1 && !fired) {
                    fired = true;
                    reenter.run();
                }
                return vals[i++];
            }
        }), List.of(3f, 2f, 1f));

        checkReverseSortedReentrancy(reenter -> DoubleStream.of(new DoubleIterator() {
            private final double[] vals = { 2d, 1d, 3d };
            private int i;
            private boolean fired;

            @Override
            public boolean hasNext() {
                return i < vals.length;
            }

            @Override
            public double nextDouble() {
                if (i == 1 && !fired) {
                    fired = true;
                    reenter.run();
                }
                return vals[i++];
            }
        }), List.of(3d, 2d, 1d));
    }

    @SuppressWarnings("deprecation")
    private static void checkReverseSortedReentrancy(final java.util.function.Function<Runnable, BaseStream<?, ?, ?, ?, ?, ?, ?, ?>> factory,
            final List<?> expected) {
        final AtomicReference<IteratorEx<?>> cursor = new AtomicReference<>();
        final AtomicInteger calls = new AtomicInteger();
        try (var stream = factory.apply(() -> {
            calls.incrementAndGet();
            assertThrows(IllegalStateException.class, cursor.get()::hasNext);
            assertThrows(IllegalStateException.class, cursor.get()::next);
            assertThrows(IllegalStateException.class, cursor.get()::count);
            assertThrows(IllegalStateException.class, () -> cursor.get().advance(1));
        }).reverseSorted()) {
            final IteratorEx<?> it = (IteratorEx<?>) stream.iterator();
            cursor.set(it);
            final List<Object> actual = new ArrayList<>();
            while (it.hasNext()) {
                actual.add(it.next());
            }
            assertEquals(expected, actual);
            assertEquals(1, calls.get());
            assertFalse(it.hasNext());
        }
    }

    // -------------------------------------------------------------------------
    // #137 & #237: flatMapArrayToObj count() long accumulation / overflow safety,
    //              volatile closed flag for empty and non-empty mappings across all 7
    // -------------------------------------------------------------------------

    @Test
    void testFlatMapArrayToObjCountAndConcurrentCloseAcrossAll7Primitives() throws Exception {
        final String[] chunk = new String[100_000];
        Arrays.fill(chunk, "x");

        // Verify > Integer.MAX_VALUE / 100 accurate long accumulation and partial-read count across all 7
        assertEquals(300_000_000L, ByteStream.repeat((byte) 1, 3_000).flatMapArrayToObj(v -> chunk).count());
        assertEquals(300_000_000L, CharStream.repeat('a', 3_000).flatMapArrayToObj(v -> chunk).count());
        assertEquals(300_000_000L, ShortStream.repeat((short) 1, 3_000).flatMapArrayToObj(v -> chunk).count());
        assertEquals(300_000_000L, IntStream.repeat(1, 3_000).flatMapArrayToObj(v -> chunk).count());
        assertEquals(300_000_000L, LongStream.repeat(1L, 3_000).flatMapArrayToObj(v -> chunk).count());
        assertEquals(300_000_000L, FloatStream.repeat(1f, 3_000).flatMapArrayToObj(v -> chunk).count());
        assertEquals(300_000_000L, DoubleStream.repeat(1d, 3_000).flatMapArrayToObj(v -> chunk).count());

        // Verify volatile `closed` across all 7 primitive families so cross-thread close() stops non-empty loops promptly
        final List<Stream<String>> pipelines = List.of(ByteStream.of((byte) 1).flatMapArrayToObj(v -> new String[] { "a", "b" }),
                CharStream.of('a').flatMapArrayToObj(v -> new String[] { "a", "b" }),
                ShortStream.of((short) 1).flatMapArrayToObj(v -> new String[] { "a", "b" }), IntStream.of(1).flatMapArrayToObj(v -> new String[] { "a", "b" }),
                LongStream.of(1L).flatMapArrayToObj(v -> new String[] { "a", "b" }), FloatStream.of(1f).flatMapArrayToObj(v -> new String[] { "a", "b" }),
                DoubleStream.of(1d).flatMapArrayToObj(v -> new String[] { "a", "b" }));

        for (final Stream<String> s : pipelines) {
            try (s) {
                final ObjIteratorEx<String> it = s.iteratorEx();
                final Field closedField = it.getClass().getDeclaredField("closed");
                assertTrue(Modifier.isVolatile(closedField.getModifiers()), () -> "closed must be volatile on " + it.getClass());

                // Partial read then count() returns exact remaining count
                assertEquals("a", it.next());
                assertEquals(1L, it.count());
                assertFalse(it.hasNext());
            }
        }

        // Cross-thread close() stops both empty-array and non-empty-array count() loops across all 7 primitive families
        final ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            final CountDownLatch emptyStarted = new CountDownLatch(1);
            final AtomicInteger emptyCalls = new AtomicInteger();
            final String[] empty = new String[0];
            final Stream<String> endlessEmpty = IntStream.repeat(1, Long.MAX_VALUE).flatMapArrayToObj(v -> {
                if (emptyCalls.incrementAndGet() == StreamBase.SCAN_CLOSED_CHECK_INTERVAL) {
                    emptyStarted.countDown();
                }
                return empty;
            });
            final Future<Long> emptyResult = executor.submit(endlessEmpty::count);
            assertTrue(emptyStarted.await(10, TimeUnit.SECONDS));
            endlessEmpty.close();
            assertEquals(0L, emptyResult.get(10, TimeUnit.SECONDS));

            // Non-empty mapped arrays across all 7 primitive families over an effectively unbounded source:
            // closing from another thread must stop count() promptly well below the source length.
            final String[] single = new String[] { "a" };
            final long huge = 500_000_000L;
            final List<java.util.function.Function<Runnable, Stream<String>>> factories = List
                    .of(onTick -> ByteStream.repeat((byte) 1, huge).flatMapArrayToObj(v -> {
                        onTick.run();
                        return single;
                    }), onTick -> CharStream.repeat('a', huge).flatMapArrayToObj(v -> {
                        onTick.run();
                        return single;
                    }), onTick -> ShortStream.repeat((short) 1, huge).flatMapArrayToObj(v -> {
                        onTick.run();
                        return single;
                    }), onTick -> IntStream.repeat(1, huge).flatMapArrayToObj(v -> {
                        onTick.run();
                        return single;
                    }), onTick -> LongStream.repeat(1L, huge).flatMapArrayToObj(v -> {
                        onTick.run();
                        return single;
                    }), onTick -> FloatStream.repeat(1f, huge).flatMapArrayToObj(v -> {
                        onTick.run();
                        return single;
                    }), onTick -> DoubleStream.repeat(1d, huge).flatMapArrayToObj(v -> {
                        onTick.run();
                        return single;
                    }));

            for (final var factory : factories) {
                final CountDownLatch started = new CountDownLatch(1);
                final AtomicInteger calls = new AtomicInteger();
                final Stream<String> stream = factory.apply(() -> {
                    if (calls.incrementAndGet() == 64) {
                        started.countDown();
                    }
                });
                final Future<Long> countFuture = executor.submit(stream::count);
                assertTrue(started.await(10, TimeUnit.SECONDS));
                stream.close();
                final long counted = countFuture.get(10, TimeUnit.SECONDS);
                assertTrue(counted < huge, "Cross-thread close() must stop non-empty flatMapArrayToObj().count() before exhausting source, got " + counted);
            }
        } finally {
            executor.shutdownNow();
        }
    }

    // -------------------------------------------------------------------------
    // #140: concatIterators invalidates stale hasNext() after reentrant
    //       consumption or duplicate iterator slot across all 7 primitives
    // -------------------------------------------------------------------------

    @Test
    void testConcatIteratorsRevalidatesAfterReentrantReadAndDuplicateSlotAcrossAll7Primitives() {
        // Case A: Reentrant consumption of the SAME iterator during input.hasNext()
        checkByteConcatReentrant(false);
        checkByteConcatReentrant(true);
        checkCharConcatReentrant(false);
        checkCharConcatReentrant(true);
        checkShortConcatReentrant(false);
        checkShortConcatReentrant(true);
        checkIntConcatReentrant(false);
        checkIntConcatReentrant(true);
        checkLongConcatReentrant(false);
        checkLongConcatReentrant(true);
        checkFloatConcatReentrant(false);
        checkFloatConcatReentrant(true);
        checkDoubleConcatReentrant(false);
        checkDoubleConcatReentrant(true);
    }

    private static void checkByteConcatReentrant(final boolean duplicateSlot) {
        final AtomicReference<ByteIteratorEx> concatRef = new AtomicReference<>();
        final ByteIterator first = new ByteIterator() {
            private boolean hasVal = true;
            private boolean reentered;

            @Override
            public boolean hasNext() {
                if (!reentered) {
                    reentered = true;
                    assertEquals((byte) 10, concatRef.get().nextByte());
                    return true; // Stale! The inner nextByte() drained this iterator.
                }
                return hasVal;
            }

            @Override
            public byte nextByte() {
                if (!hasVal) {
                    throw new NoSuchElementException();
                }
                hasVal = false;
                return 10;
            }
        };
        final List<ByteIterator> list = duplicateSlot ? List.of(first, first, ByteIterator.of((byte) 20)) : List.of(first, ByteIterator.of((byte) 20));
        try (ByteStream s = ByteStream.concatIterators(list)) {
            final ByteIteratorEx it = s.iteratorEx();
            concatRef.set(it);
            assertTrue(it.hasNext());
            assertEquals((byte) 20, it.nextByte());
            assertFalse(it.hasNext());
        }
    }

    private static void checkCharConcatReentrant(final boolean duplicateSlot) {
        final AtomicReference<CharIteratorEx> concatRef = new AtomicReference<>();
        final CharIterator first = new CharIterator() {
            private boolean hasVal = true;
            private boolean reentered;

            @Override
            public boolean hasNext() {
                if (!reentered) {
                    reentered = true;
                    assertEquals('a', concatRef.get().nextChar());
                    return true;
                }
                return hasVal;
            }

            @Override
            public char nextChar() {
                if (!hasVal) {
                    throw new NoSuchElementException();
                }
                hasVal = false;
                return 'a';
            }
        };
        final List<CharIterator> list = duplicateSlot ? List.of(first, first, CharIterator.of('b')) : List.of(first, CharIterator.of('b'));
        try (CharStream s = CharStream.concatIterators(list)) {
            final CharIteratorEx it = s.iteratorEx();
            concatRef.set(it);
            assertTrue(it.hasNext());
            assertEquals('b', it.nextChar());
            assertFalse(it.hasNext());
        }
    }

    private static void checkShortConcatReentrant(final boolean duplicateSlot) {
        final AtomicReference<ShortIteratorEx> concatRef = new AtomicReference<>();
        final ShortIterator first = new ShortIterator() {
            private boolean hasVal = true;
            private boolean reentered;

            @Override
            public boolean hasNext() {
                if (!reentered) {
                    reentered = true;
                    assertEquals((short) 10, concatRef.get().nextShort());
                    return true;
                }
                return hasVal;
            }

            @Override
            public short nextShort() {
                if (!hasVal) {
                    throw new NoSuchElementException();
                }
                hasVal = false;
                return 10;
            }
        };
        final List<ShortIterator> list = duplicateSlot ? List.of(first, first, ShortIterator.of((short) 20)) : List.of(first, ShortIterator.of((short) 20));
        try (ShortStream s = ShortStream.concatIterators(list)) {
            final ShortIteratorEx it = s.iteratorEx();
            concatRef.set(it);
            assertTrue(it.hasNext());
            assertEquals((short) 20, it.nextShort());
            assertFalse(it.hasNext());
        }
    }

    private static void checkIntConcatReentrant(final boolean duplicateSlot) {
        final AtomicReference<IntIteratorEx> concatRef = new AtomicReference<>();
        final IntIterator first = new IntIterator() {
            private boolean hasVal = true;
            private boolean reentered;

            @Override
            public boolean hasNext() {
                if (!reentered) {
                    reentered = true;
                    assertEquals(10, concatRef.get().nextInt());
                    return true;
                }
                return hasVal;
            }

            @Override
            public int nextInt() {
                if (!hasVal) {
                    throw new NoSuchElementException();
                }
                hasVal = false;
                return 10;
            }
        };
        final List<IntIterator> list = duplicateSlot ? List.of(first, first, IntIterator.of(20)) : List.of(first, IntIterator.of(20));
        try (IntStream s = IntStream.concatIterators(list)) {
            final IntIteratorEx it = s.iteratorEx();
            concatRef.set(it);
            assertTrue(it.hasNext());
            assertEquals(20, it.nextInt());
            assertFalse(it.hasNext());
        }
    }

    private static void checkLongConcatReentrant(final boolean duplicateSlot) {
        final AtomicReference<LongIteratorEx> concatRef = new AtomicReference<>();
        final LongIterator first = new LongIterator() {
            private boolean hasVal = true;
            private boolean reentered;

            @Override
            public boolean hasNext() {
                if (!reentered) {
                    reentered = true;
                    assertEquals(10L, concatRef.get().nextLong());
                    return true;
                }
                return hasVal;
            }

            @Override
            public long nextLong() {
                if (!hasVal) {
                    throw new NoSuchElementException();
                }
                hasVal = false;
                return 10L;
            }
        };
        final List<LongIterator> list = duplicateSlot ? List.of(first, first, LongIterator.of(20L)) : List.of(first, LongIterator.of(20L));
        try (LongStream s = LongStream.concatIterators(list)) {
            final LongIteratorEx it = s.iteratorEx();
            concatRef.set(it);
            assertTrue(it.hasNext());
            assertEquals(20L, it.nextLong());
            assertFalse(it.hasNext());
        }
    }

    private static void checkFloatConcatReentrant(final boolean duplicateSlot) {
        final AtomicReference<FloatIteratorEx> concatRef = new AtomicReference<>();
        final FloatIterator first = new FloatIterator() {
            private boolean hasVal = true;
            private boolean reentered;

            @Override
            public boolean hasNext() {
                if (!reentered) {
                    reentered = true;
                    assertEquals(10f, concatRef.get().nextFloat());
                    return true;
                }
                return hasVal;
            }

            @Override
            public float nextFloat() {
                if (!hasVal) {
                    throw new NoSuchElementException();
                }
                hasVal = false;
                return 10f;
            }
        };
        final List<FloatIterator> list = duplicateSlot ? List.of(first, first, FloatIterator.of(20f)) : List.of(first, FloatIterator.of(20f));
        try (FloatStream s = FloatStream.concatIterators(list)) {
            final FloatIteratorEx it = s.iteratorEx();
            concatRef.set(it);
            assertTrue(it.hasNext());
            assertEquals(20f, it.nextFloat());
            assertFalse(it.hasNext());
        }
    }

    private static void checkDoubleConcatReentrant(final boolean duplicateSlot) {
        final AtomicReference<DoubleIteratorEx> concatRef = new AtomicReference<>();
        final DoubleIterator first = new DoubleIterator() {
            private boolean hasVal = true;
            private boolean reentered;

            @Override
            public boolean hasNext() {
                if (!reentered) {
                    reentered = true;
                    assertEquals(10d, concatRef.get().nextDouble());
                    return true;
                }
                return hasVal;
            }

            @Override
            public double nextDouble() {
                if (!hasVal) {
                    throw new NoSuchElementException();
                }
                hasVal = false;
                return 10d;
            }
        };
        final List<DoubleIterator> list = duplicateSlot ? List.of(first, first, DoubleIterator.of(20d)) : List.of(first, DoubleIterator.of(20d));
        try (DoubleStream s = DoubleStream.concatIterators(list)) {
            final DoubleIteratorEx it = s.iteratorEx();
            concatRef.set(it);
            assertTrue(it.hasNext());
            assertEquals(20d, it.nextDouble());
            assertFalse(it.hasNext());
        }
    }

    // -------------------------------------------------------------------------
    // #161: CycleIterator.coversPrefixForCount answers O(1) without materializing
    //       first round for known-size DirectSelection <= Integer.MAX_VALUE - 8
    // -------------------------------------------------------------------------

    @Test
    void testCycleCoversPrefixForCountAvoidsMaterializationAcrossAll7Primitives() {
        final long size = 100_000_000L; // Large, but <= Integer.MAX_VALUE - 8

        checkNoMaterializationCoversPrefix(ByteStream.of(new NoReadDirectByteIterator(size)).cycled(2), size);
        checkNoMaterializationCoversPrefix(CharStream.of(new NoReadDirectCharIterator(size)).cycled(2), size);
        checkNoMaterializationCoversPrefix(ShortStream.of(new NoReadDirectShortIterator(size)).cycled(2), size);
        checkNoMaterializationCoversPrefix(IntStream.of(new NoReadDirectIntIterator(size)).cycled(2), size);
        checkNoMaterializationCoversPrefix(LongStream.of(new NoReadDirectLongIterator(size)).cycled(2), size);
        checkNoMaterializationCoversPrefix(FloatStream.of(new NoReadDirectFloatIterator(size)).cycled(2), size);
        checkNoMaterializationCoversPrefix(DoubleStream.of(new NoReadDirectDoubleIterator(size)).cycled(2), size);

        // End-to-end skipRange / skipLast count over large DirectSelection cycles (<= Integer.MAX_VALUE - 8)
        assertEquals(19_999_990L, IntStream.range(0, 10_000_000).cycled(2).boxed().skipRange(5, 15).count());
        assertEquals(19_999_990L, ByteStream.repeat((byte) 1, 10_000_000).cycled(2).boxed().skipLast(10).count());
    }

    @SuppressWarnings("deprecation")
    private static void checkNoMaterializationCoversPrefix(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> cycled, final long periodSize) {
        try (cycled) {
            final IteratorEx<?> it = (IteratorEx<?>) cycled.iterator();
            assertTrue(ObjIteratorEx.wrappedCoversPrefix(it, 0));
            assertTrue(ObjIteratorEx.wrappedCoversPrefix(it, 10));
            assertTrue(ObjIteratorEx.wrappedCoversPrefix(it, periodSize * 2));
            assertFalse(ObjIteratorEx.wrappedCoversPrefix(it, periodSize * 2 + 1));
        }
    }

    private static final class NoReadDirectByteIterator extends ByteIteratorEx implements StreamBase.DirectSelection {
        private final long remaining;

        NoReadDirectByteIterator(final long remaining) {
            this.remaining = remaining;
        }

        @Override
        public boolean hasNext() {
            return remaining > 0;
        }

        @Override
        public byte nextByte() {
            throw new AssertionError("coversPrefixForCount must not materialize first round");
        }

        @Override
        long remainingForCount() {
            return remaining;
        }

        @Override
        public void retainRank(final int rank, final boolean fromEnd) {
            throw new AssertionError();
        }
    }

    private static final class NoReadDirectCharIterator extends CharIteratorEx implements StreamBase.DirectSelection {
        private final long remaining;

        NoReadDirectCharIterator(final long remaining) {
            this.remaining = remaining;
        }

        @Override
        public boolean hasNext() {
            return remaining > 0;
        }

        @Override
        public char nextChar() {
            throw new AssertionError("coversPrefixForCount must not materialize first round");
        }

        @Override
        long remainingForCount() {
            return remaining;
        }

        @Override
        public void retainRank(final int rank, final boolean fromEnd) {
            throw new AssertionError();
        }
    }

    private static final class NoReadDirectShortIterator extends ShortIteratorEx implements StreamBase.DirectSelection {
        private final long remaining;

        NoReadDirectShortIterator(final long remaining) {
            this.remaining = remaining;
        }

        @Override
        public boolean hasNext() {
            return remaining > 0;
        }

        @Override
        public short nextShort() {
            throw new AssertionError("coversPrefixForCount must not materialize first round");
        }

        @Override
        long remainingForCount() {
            return remaining;
        }

        @Override
        public void retainRank(final int rank, final boolean fromEnd) {
            throw new AssertionError();
        }
    }

    private static final class NoReadDirectIntIterator extends IntIteratorEx implements StreamBase.DirectSelection {
        private long remaining;

        NoReadDirectIntIterator(final long remaining) {
            this.remaining = remaining;
        }

        @Override
        public boolean hasNext() {
            return remaining > 0;
        }

        @Override
        public int nextInt() {
            throw new AssertionError("must not materialize first round");
        }

        @Override
        long remainingForCount() {
            return remaining;
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            return true;
        }

        @Override
        public void advance(final long n) {
            if (n > 0) {
                remaining = n >= remaining ? 0 : remaining - n;
            }
        }

        @Override
        public void retainRank(final int rank, final boolean fromEnd) {
            throw new AssertionError();
        }
    }

    private static final class NoReadDirectLongIterator extends LongIteratorEx implements StreamBase.DirectSelection {
        private final long remaining;

        NoReadDirectLongIterator(final long remaining) {
            this.remaining = remaining;
        }

        @Override
        public boolean hasNext() {
            return remaining > 0;
        }

        @Override
        public long nextLong() {
            throw new AssertionError("coversPrefixForCount must not materialize first round");
        }

        @Override
        long remainingForCount() {
            return remaining;
        }

        @Override
        public void retainRank(final int rank, final boolean fromEnd) {
            throw new AssertionError();
        }
    }

    private static final class NoReadDirectFloatIterator extends FloatIteratorEx implements StreamBase.DirectSelection {
        private final long remaining;

        NoReadDirectFloatIterator(final long remaining) {
            this.remaining = remaining;
        }

        @Override
        public boolean hasNext() {
            return remaining > 0;
        }

        @Override
        public float nextFloat() {
            throw new AssertionError("coversPrefixForCount must not materialize first round");
        }

        @Override
        long remainingForCount() {
            return remaining;
        }

        @Override
        public void retainRank(final int rank, final boolean fromEnd) {
            throw new AssertionError();
        }
    }

    private static final class NoReadDirectDoubleIterator extends DoubleIteratorEx implements StreamBase.DirectSelection {
        private final long remaining;

        NoReadDirectDoubleIterator(final long remaining) {
            this.remaining = remaining;
        }

        @Override
        public boolean hasNext() {
            return remaining > 0;
        }

        @Override
        public double nextDouble() {
            throw new AssertionError("coversPrefixForCount must not materialize first round");
        }

        @Override
        long remainingForCount() {
            return remaining;
        }

        @Override
        public void retainRank(final int rank, final boolean fromEnd) {
            throw new AssertionError();
        }
    }

    // -------------------------------------------------------------------------
    // #162: Primitive Stream.Rows exposes remainingForCount() across all 7
    // -------------------------------------------------------------------------

    @Test
    void testRowsRemainingForCountAndFailFastOversizedCycleAcrossAll7Primitives() {
        checkRows(ByteStream.concat(new byte[] { 1, 2 }, null, new byte[0], new byte[] { 3, 4, 5 }), ByteStream.concat(new byte[1024], new byte[1024]));
        checkRows(CharStream.concat(new char[] { 'a', 'b' }, null, new char[0], new char[] { 'c', 'd', 'e' }),
                CharStream.concat(new char[1024], new char[1024]));
        checkRows(ShortStream.concat(new short[] { 1, 2 }, null, new short[0], new short[] { 3, 4, 5 }), ShortStream.concat(new short[1024], new short[1024]));
        checkRows(IntStream.concat(new int[] { 1, 2 }, null, new int[0], new int[] { 3, 4, 5 }), IntStream.concat(new int[1024], new int[1024]));
        checkRows(LongStream.concat(new long[] { 1, 2 }, null, new long[0], new long[] { 3, 4, 5 }), LongStream.concat(new long[1024], new long[1024]));
        checkRows(FloatStream.concat(new float[] { 1, 2 }, null, new float[0], new float[] { 3, 4, 5 }), FloatStream.concat(new float[1024], new float[1024]));
        checkRows(DoubleStream.concat(new double[] { 1, 2 }, null, new double[0], new double[] { 3, 4, 5 }),
                DoubleStream.concat(new double[1024], new double[1024]));

        // limit/skip.count() on concat(prim[]...)
        assertEquals(3L, ByteStream.concat(new byte[] { 1, 2 }, new byte[] { 3, 4, 5 }).skip(1).limit(3).count());
        assertEquals(3L, CharStream.concat(new char[] { 'a', 'b' }, new char[] { 'c', 'd', 'e' }).skip(1).limit(3).count());
        assertEquals(3L, ShortStream.concat(new short[] { 1, 2 }, new short[] { 3, 4, 5 }).skip(1).limit(3).count());
        assertEquals(3L, IntStream.concat(new int[] { 1, 2 }, new int[] { 3, 4, 5 }).skip(1).limit(3).count());
        assertEquals(3L, LongStream.concat(new long[] { 1, 2 }, new long[] { 3, 4, 5 }).skip(1).limit(3).count());
        assertEquals(3L, FloatStream.concat(new float[] { 1, 2 }, new float[] { 3, 4, 5 }).skip(1).limit(3).count());
        assertEquals(3L, DoubleStream.concat(new double[] { 1, 2 }, new double[] { 3, 4, 5 }).skip(1).limit(3).count());
    }

    @SuppressWarnings("deprecation")
    private static void checkRows(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> fiveElements, final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> twoKElements) {
        try (fiveElements) {
            final IteratorEx<?> it = (IteratorEx<?>) fiveElements.iterator();
            assertEquals(5L, ObjIteratorEx.wrappedSize(it));
            it.next();
            assertEquals(4L, ObjIteratorEx.wrappedSize(it));
            it.advance(2);
            assertEquals(2L, ObjIteratorEx.wrappedSize(it));
            assertEquals(2L, it.count());
            assertEquals(0L, ObjIteratorEx.wrappedSize(it));
        }
        try (var oversized = twoKElements.cycled(2_000_000L)) {
            assertThrows(IllegalStateException.class, oversized::toArray);
        }
    }

    // -------------------------------------------------------------------------
    // #163: CharStream.of(CharBuffer).remainingForCount() for safe non-direct
    //       heap CharBuffers vs CharSequence wrappers
    // -------------------------------------------------------------------------

    @Test
    void testCharBufferRemainingForCountForSafeHeapViewsAndCharSequenceWrappers() {
        final CharBuffer roAlloc = CharBuffer.allocate(20).position(3).limit(15).asReadOnlyBuffer();
        try (CharStream s = CharStream.of(roAlloc)) {
            final CharIteratorEx it = s.iteratorEx();
            assertEquals(12L, it.remainingForCount());
            assertEquals(5L, CharStream.of(it).limit(5).count());
            assertEquals(7L, it.remainingForCount());
        }

        final CharBuffer roWrappedArray = CharBuffer.wrap(new char[20]).position(2).limit(14).asReadOnlyBuffer();
        try (CharStream s = CharStream.of(roWrappedArray)) {
            assertEquals(12L, s.iteratorEx().remainingForCount());
        }

        final CharBuffer beByteView = ByteBuffer.allocate(40).order(ByteOrder.BIG_ENDIAN).asCharBuffer().position(1).limit(11);
        try (CharStream s = CharStream.of(beByteView)) {
            assertEquals(10L, s.iteratorEx().remainingForCount());
        }

        final CharBuffer leByteView = ByteBuffer.allocate(40).order(ByteOrder.LITTLE_ENDIAN).asCharBuffer().position(1).limit(11);
        try (CharStream s = CharStream.of(leByteView)) {
            assertEquals(10L, s.iteratorEx().remainingForCount());
        }

        final CharBuffer beRoView = ByteBuffer.allocate(40).order(ByteOrder.BIG_ENDIAN).asCharBuffer().asReadOnlyBuffer().position(2).limit(9);
        try (CharStream s = CharStream.of(beRoView)) {
            assertEquals(7L, s.iteratorEx().remainingForCount());
        }

        final CharBuffer leRoView = ByteBuffer.allocate(40).order(ByteOrder.LITTLE_ENDIAN).asCharBuffer().asReadOnlyBuffer().position(2).limit(9);
        try (CharStream s = CharStream.of(leRoView)) {
            assertEquals(7L, s.iteratorEx().remainingForCount());
        }

        final CharBuffer directView = ByteBuffer.allocateDirect(40).asCharBuffer().position(1).limit(8);
        try (CharStream s = CharStream.of(directView)) {
            assertEquals(7L, s.iteratorEx().remainingForCount());
        }

        // StringCharBuffer / custom CharSequence must still report -1 to preserve charAt() callbacks/failures
        try (CharStream s = CharStream.of(CharBuffer.wrap("abcdef"))) {
            assertEquals(-1L, s.iteratorEx().remainingForCount());
        }

        final IllegalStateException boom = new IllegalStateException("charAt failure");
        final AtomicInteger charAtCalls = new AtomicInteger();
        final CharSequence custom = new CharSequence() {
            @Override
            public int length() {
                return 4;
            }

            @Override
            public char charAt(final int index) {
                charAtCalls.incrementAndGet();
                throw boom;
            }

            @Override
            public CharSequence subSequence(final int start, final int end) {
                return this;
            }
        };
        try (CharStream s = CharStream.of(CharBuffer.wrap(custom))) {
            assertEquals(-1L, s.iteratorEx().remainingForCount());
            assertSame(boom, assertThrows(IllegalStateException.class, () -> s.limit(1).count()));
            assertEquals(1, charAtCalls.get());
        }
    }

    // -------------------------------------------------------------------------
    // #203: toCollection(Supplier) validation on Array{Byte,Char,Float,Double}
    //       and Iterator{Byte,Char,Double}Stream
    // -------------------------------------------------------------------------

    @Test
    void testToCollectionDestinationValidationOnAll7DocumentedSubclasses() {
        // Non-empty destination throws IllegalArgumentException on all 4 Array*Stream and 3 Iterator*Stream subclasses
        assertThrows(IllegalArgumentException.class, () -> ByteStream.of((byte) 1).toCollection(() -> new ArrayList<>(List.of((byte) 0))));
        assertThrows(IllegalArgumentException.class, () -> CharStream.of('a').toCollection(() -> new ArrayList<>(List.of('0'))));
        assertThrows(IllegalArgumentException.class, () -> FloatStream.of(1f).toCollection(() -> new ArrayList<>(List.of(0f))));
        assertThrows(IllegalArgumentException.class, () -> DoubleStream.of(1d).toCollection(() -> new ArrayList<>(List.of(0d))));
        assertThrows(IllegalArgumentException.class, () -> ByteStream.of(ByteIterator.of((byte) 1)).toCollection(() -> new ArrayList<>(List.of((byte) 0))));
        assertThrows(IllegalArgumentException.class, () -> CharStream.of(CharIterator.of('a')).toCollection(() -> new ArrayList<>(List.of('0'))));
        assertThrows(IllegalArgumentException.class, () -> DoubleStream.of(DoubleIterator.of(1d)).toCollection(() -> new ArrayList<>(List.of(0d))));

        // Oversized DirectSelection into plain ArrayList throws IllegalStateException on Iterator{Byte,Char,Double}Stream
        assertThrows(IllegalStateException.class, () -> ByteStream.repeat((byte) 1, Integer.MAX_VALUE).toCollection(ArrayList::new));
        assertThrows(IllegalStateException.class, () -> CharStream.repeat('a', Integer.MAX_VALUE).toCollection(ArrayList::new));
        assertThrows(IllegalStateException.class, () -> DoubleStream.repeat(1d, Integer.MAX_VALUE).toCollection(ArrayList::new));
    }

    // -------------------------------------------------------------------------
    // #221 & #326: CharStream.zip(CharIterator, ...) all 4 overloads:
    //              retry, zipFunction consumption, exhaustion latching,
    //              detachment, and recursive-read IllegalStateException
    // -------------------------------------------------------------------------

    private static CharIterator failFirstCharRead(final char... values) {
        return new CharIterator() {
            private int index;
            private boolean fail = true;

            @Override
            public boolean hasNext() {
                return index < values.length;
            }

            @Override
            public char nextChar() {
                if (fail) {
                    fail = false;
                    throw new IllegalStateException("transient char read");
                }
                return values[index++];
            }
        };
    }

    @Test
    void testCharStreamZipNonPaddedRetryConsumptionLatchingDetachmentAndReentrancy() throws Exception {
        // 1) Partial-tuple retention on later-input failure (2-arg & 3-arg)
        try (CharStream pairs = CharStream.zip(CharIterator.of('a', 'b'), failFirstCharRead('1', '2'), (a, b) -> (char) (a + (b - '0')))) {
            final CharIteratorEx it = pairs.iteratorEx();
            assertThrows(IllegalStateException.class, it::nextChar);
            assertTrue(it.hasNext());
            assertArrayEquals(new char[] { 'b', 'd' }, it.toArray());
        }

        try (CharStream triples = CharStream.zip(CharIterator.of('a', 'b'), failFirstCharRead('1', '2'), failFirstCharRead('1', '2'),
                (a, b, c) -> (char) (a + (b - '0') + (c - '0')))) {
            final CharIteratorEx it = triples.iteratorEx();
            assertThrows(IllegalStateException.class, it::nextChar);
            assertThrows(IllegalStateException.class, it::nextChar);
            assertArrayEquals(new char[] { 'c', 'f' }, it.toArray());
        }

        // 2) zipFunction failure consumes the complete tuple (2-arg & 3-arg)
        try (CharStream pairs = CharStream.zip(CharIterator.of('a', 'b'), CharIterator.of('x', 'y'), (a, b) -> {
            if (a == 'a') {
                throw new IllegalStateException("zip fail");
            }
            return b;
        })) {
            final CharIteratorEx it = pairs.iteratorEx();
            assertThrows(IllegalStateException.class, it::nextChar);
            assertEquals('y', it.nextChar());
            assertFalse(it.hasNext());
        }

        try (CharStream triples = CharStream.zip(CharIterator.of('a', 'b'), CharIterator.of('x', 'y'), CharIterator.of('1', '2'), (a, b, c) -> {
            if (a == 'a') {
                throw new IllegalStateException("zip fail 3");
            }
            return c;
        })) {
            final CharIteratorEx it = triples.iteratorEx();
            assertThrows(IllegalStateException.class, it::nextChar);
            assertEquals('2', it.nextChar());
            assertFalse(it.hasNext());
        }

        // 3) Exhaustion latching (stops probing all inputs) + input detachment (iterA/iterB/iterC == null)
        for (final boolean triple : new boolean[] { false, true }) {
            final AtomicInteger probes = new AtomicInteger();
            final CharIterator empty = new CharIterator() {
                @Override
                public boolean hasNext() {
                    probes.incrementAndGet();
                    return false;
                }

                @Override
                public char nextChar() {
                    throw new AssertionError();
                }
            };
            try (CharStream s = triple ? CharStream.zip(CharIterator.of('a'), CharIterator.of('b'), empty, (a, b, c) -> a)
                    : CharStream.zip(CharIterator.of('a'), empty, (a, b) -> a)) {
                final CharIteratorEx it = s.iteratorEx();
                assertFalse(it.hasNext());
                assertFalse(it.hasNext());
                assertThrows(NoSuchElementException.class, it::nextChar);
                assertEquals(1, probes.get());
                assertFieldNull(it, "iterA");
                assertFieldNull(it, "iterB");
                if (triple) {
                    assertFieldNull(it, "iterC");
                }
            }
        }

        // 4) Recursive-read IllegalStateException (2-arg & 3-arg, during hasNext() and nextChar())
        for (final boolean triple : new boolean[] { false, true }) {
            for (final boolean inNext : new boolean[] { false, true }) {
                final AtomicReference<CharIteratorEx> zipRef = new AtomicReference<>();
                final CharIterator reentrant = new CharIterator() {
                    private int i;
                    private boolean fired;

                    @Override
                    public boolean hasNext() {
                        if (!inNext && !fired) {
                            fired = true;
                            assertThrows(IllegalStateException.class, zipRef.get()::hasNext);
                            assertThrows(IllegalStateException.class, zipRef.get()::nextChar);
                        }
                        return i < 2;
                    }

                    @Override
                    public char nextChar() {
                        if (inNext && !fired) {
                            fired = true;
                            assertThrows(IllegalStateException.class, zipRef.get()::hasNext);
                            assertThrows(IllegalStateException.class, zipRef.get()::nextChar);
                        }
                        return (char) ('a' + i++);
                    }
                };
                try (CharStream s = triple ? CharStream.zip(CharIterator.of('x', 'y'), reentrant, CharIterator.of('1', '2'), (a, b, c) -> b)
                        : CharStream.zip(reentrant, CharIterator.of('x', 'y'), (a, b) -> a)) {
                    final CharIteratorEx it = s.iteratorEx();
                    zipRef.set(it);
                    assertArrayEquals(new char[] { 'a', 'b' }, it.toArray());
                }
            }
        }

        // 5) Null inputs treated as empty
        assertArrayEquals(new char[0], CharStream.zip((CharIterator) null, CharIterator.of('a'), (a, b) -> a).toArray());
        assertArrayEquals(new char[0], CharStream.zip(CharIterator.of('a'), (CharIterator) null, CharIterator.of('b'), (a, b, c) -> a).toArray());
    }

    @Test
    void testCharStreamZipPaddedLatchingDetachmentRetryAndReentrancy() throws Exception {
        // 1) Exhaustion latching & immediate detachment of finished input while remaining input(s) drain (2-arg & 3-arg)
        for (final boolean triple : new boolean[] { false, true }) {
            final AtomicInteger probesA = new AtomicInteger();
            final CharIterator shortA = new CharIterator() {
                private int i;

                @Override
                public boolean hasNext() {
                    probesA.incrementAndGet();
                    return i < 1;
                }

                @Override
                public char nextChar() {
                    i++;
                    return 'A';
                }
            };
            try (CharStream s = triple ? CharStream.zip(shortA, CharIterator.of('1', '2', '3'), CharIterator.of('x', 'y'), '_', '_', '_', (a, b, c) -> a)
                    : CharStream.zip(shortA, CharIterator.of('1', '2', '3'), '_', '_', (a, b) -> a)) {
                final CharIteratorEx it = s.iteratorEx();
                assertEquals('A', it.nextChar());
                assertEquals('_', it.nextChar());
                // After second row, shortA reported false once and must be detached and never probed again
                assertFieldNull(it, "iterA");
                assertEquals('_', it.nextChar());
                assertFalse(it.hasNext());
                assertFalse(it.hasNext());
                assertThrows(NoSuchElementException.class, it::nextChar);
                assertEquals(2, probesA.get()); // 1 true (row 1) + 1 false (row 2), never probed on row 3 or after
                assertFieldNull(it, "iterB");
                if (triple) {
                    assertFieldNull(it, "iterC");
                }
            }
        }

        // 2) Partial-tuple retention on later-input failure (padded 2-arg & 3-arg)
        try (CharStream pairs = CharStream.zip(CharIterator.of('a'), failFirstCharRead('1', '2'), '_', '_', (a, b) -> (char) (a + b))) {
            final CharIteratorEx it = pairs.iteratorEx();
            assertThrows(IllegalStateException.class, it::nextChar);
            assertArrayEquals(new char[] { (char) ('a' + '1'), (char) ('_' + '2') }, it.toArray());
        }

        try (CharStream triples = CharStream.zip(CharIterator.of('a'), CharIterator.of('x'), failFirstCharRead('1', '2'), '_', '_', '_',
                (a, b, c) -> (char) (a + b + c))) {
            final CharIteratorEx it = triples.iteratorEx();
            assertThrows(IllegalStateException.class, it::nextChar);
            assertArrayEquals(new char[] { (char) ('a' + 'x' + '1'), (char) ('_' + '_' + '2') }, it.toArray());
        }

        // 3) Recursive-read IllegalStateException (padded 2-arg & 3-arg, during hasNext() and nextChar())
        for (final boolean triple : new boolean[] { false, true }) {
            for (final boolean inNext : new boolean[] { false, true }) {
                final AtomicReference<CharIteratorEx> zipRef = new AtomicReference<>();
                final CharIterator reentrant = new CharIterator() {
                    private int i;
                    private boolean fired;

                    @Override
                    public boolean hasNext() {
                        if (!inNext && !fired) {
                            fired = true;
                            assertThrows(IllegalStateException.class, zipRef.get()::hasNext);
                            assertThrows(IllegalStateException.class, zipRef.get()::nextChar);
                        }
                        return i < 2;
                    }

                    @Override
                    public char nextChar() {
                        if (inNext && !fired) {
                            fired = true;
                            assertThrows(IllegalStateException.class, zipRef.get()::hasNext);
                            assertThrows(IllegalStateException.class, zipRef.get()::nextChar);
                        }
                        return (char) ('a' + i++);
                    }
                };
                try (CharStream s = triple ? CharStream.zip(CharIterator.of('x'), reentrant, CharIterator.of('1'), '_', '_', '_', (a, b, c) -> b)
                        : CharStream.zip(reentrant, CharIterator.of('x'), '_', '_', (a, b) -> a)) {
                    final CharIteratorEx it = s.iteratorEx();
                    zipRef.set(it);
                    assertArrayEquals(new char[] { 'a', 'b' }, it.toArray());
                }
            }
        }
    }

    private static void assertFieldNull(final Object target, final String fieldName) throws ReflectiveOperationException {
        final Field field = target.getClass().getDeclaredField(fieldName);
        field.setAccessible(true);
        assertNull(field.get(target), () -> fieldName + " should be detached");
    }

    // -------------------------------------------------------------------------
    // #327 & #350: CharStream.flatMapToInt / flatMapToObj shared-iterator view
    //              rejection, and IteratorCharStream.distinct() cross-thread close
    // -------------------------------------------------------------------------

    @Test
    void testCharStreamFlatMapToIntAndObjRejectViewsSharingResultIterator() {
        final AtomicReference<IntStream> intResult = new AtomicReference<>();
        intResult.set(CharStream.of(CharIterator.of('a')).flatMapToInt(c -> IntStream.of(intResult.get().iteratorEx())));
        assertThrows(IllegalStateException.class, () -> intResult.get().toArray());

        final AtomicReference<Stream<String>> objResult = new AtomicReference<>();
        objResult.set(CharStream.of(CharIterator.of('a')).flatMapToObj(c -> Stream.of(objResult.get().iteratorEx())));
        assertThrows(IllegalStateException.class, () -> objResult.get().toList());
    }

    @Test
    void testIteratorCharStreamDistinctStopsOnCrossThreadClose() throws Exception {
        final ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            for (final boolean sorted : new boolean[] { true, false }) {
                final CountDownLatch entered = new CountDownLatch(1);
                final AtomicInteger reads = new AtomicInteger();
                final CharIterator infiniteDuplicates = new CharIterator() {
                    @Override
                    public boolean hasNext() {
                        return true;
                    }

                    @Override
                    public char nextChar() {
                        if (reads.incrementAndGet() == StreamBase.SCAN_CLOSED_CHECK_INTERVAL) {
                            entered.countDown();
                        }
                        return 'z';
                    }
                };
                final CharStream base = new IteratorCharStream(infiniteDuplicates, sorted, null);
                final CharStream distinct = base.distinct();
                final CharIteratorEx it = distinct.iteratorEx();
                // Emit the first 'z', then scan duplicates on the background thread
                assertEquals('z', it.nextChar());
                final Future<Boolean> hasMore = executor.submit(it::hasNext);
                assertTrue(entered.await(10, TimeUnit.SECONDS));
                distinct.close();
                assertFalse(hasMore.get(10, TimeUnit.SECONDS));
            }
        } finally {
            executor.shutdownNow();
        }
    }

    // -------------------------------------------------------------------------
    // #397: Vertical flatten ConcurrentModificationException guards on
    //       ByteStream, CharStream, and all 5 primitive siblings
    // -------------------------------------------------------------------------

    @Test
    void testVerticalFlattenDenseAndJaggedPostCol0NullingThrowCmeAcrossAll7Primitives() {
        // Byte: dense shortening + jagged post-col-0 nulling + jagged post-col-0 shortening
        final byte[][] byteDense = { { 1, 2 }, { 3 } };
        final ByteStream byteDenseStream = ByteStream.flatten(byteDense, true);
        byteDense[0] = new byte[] { 1 };
        assertThrows(ConcurrentModificationException.class, byteDenseStream::toArray);

        final byte[][] byteJaggedNull = new byte[32][];
        byteJaggedNull[0] = new byte[] { 1, 2, 3 };
        byteJaggedNull[1] = new byte[] { 4 };
        try (ByteStream s = ByteStream.flatten(byteJaggedNull, true)) {
            final ByteIteratorEx it = s.iteratorEx();
            assertEquals((byte) 1, it.nextByte());
            assertEquals((byte) 4, it.nextByte());
            byteJaggedNull[0] = null; // post-col-0 nulling must throw CME, not NPE
            assertThrows(ConcurrentModificationException.class, it::nextByte);
        }

        final byte[][] byteJaggedShort = new byte[32][];
        byteJaggedShort[0] = new byte[] { 1, 2, 3 };
        byteJaggedShort[1] = new byte[] { 4 };
        try (ByteStream s = ByteStream.flatten(byteJaggedShort, true)) {
            final ByteIteratorEx it = s.iteratorEx();
            assertEquals((byte) 1, it.nextByte());
            assertEquals((byte) 4, it.nextByte());
            byteJaggedShort[0] = new byte[] { 1 };
            assertThrows(ConcurrentModificationException.class, it::nextByte);
        }

        // Char: dense shortening + jagged post-col-0 nulling + jagged post-col-0 shortening
        final char[][] charDense = { { 'a', 'b' }, { 'c' } };
        final CharStream charDenseStream = CharStream.flatten(charDense, true);
        charDense[0] = new char[] { 'a' };
        assertThrows(ConcurrentModificationException.class, charDenseStream::toArray);

        final char[][] charJaggedNull = new char[32][];
        charJaggedNull[0] = new char[] { 'a', 'b', 'c' };
        charJaggedNull[1] = new char[] { 'd' };
        try (CharStream s = CharStream.flatten(charJaggedNull, true)) {
            final CharIteratorEx it = s.iteratorEx();
            assertEquals('a', it.nextChar());
            assertEquals('d', it.nextChar());
            charJaggedNull[0] = null; // post-col-0 nulling must throw CME, not NPE
            assertThrows(ConcurrentModificationException.class, it::nextChar);
        }

        final char[][] charJaggedShort = new char[32][];
        charJaggedShort[0] = new char[] { 'a', 'b', 'c' };
        charJaggedShort[1] = new char[] { 'd' };
        try (CharStream s = CharStream.flatten(charJaggedShort, true)) {
            final CharIteratorEx it = s.iteratorEx();
            assertEquals('a', it.nextChar());
            assertEquals('d', it.nextChar());
            charJaggedShort[0] = new char[] { 'a' };
            assertThrows(ConcurrentModificationException.class, it::nextChar);
        }

        // Short: dense + jagged post-col-0 nulling
        final short[][] shortDense = { { 1, 2 }, { 3 } };
        final ShortStream shortDenseStream = ShortStream.flatten(shortDense, true);
        shortDense[0] = new short[] { 1 };
        assertThrows(ConcurrentModificationException.class, shortDenseStream::toArray);

        final short[][] shortJagged = new short[32][];
        shortJagged[0] = new short[] { 1, 2, 3 };
        shortJagged[1] = new short[] { 4 };
        try (ShortStream s = ShortStream.flatten(shortJagged, true)) {
            final ShortIteratorEx it = s.iteratorEx();
            assertEquals((short) 1, it.nextShort());
            assertEquals((short) 4, it.nextShort());
            shortJagged[0] = null;
            assertThrows(ConcurrentModificationException.class, it::nextShort);
        }

        // Int: jagged post-col-0 nulling
        final int[][] intJagged = new int[32][];
        intJagged[0] = new int[] { 1, 2, 3 };
        intJagged[1] = new int[] { 4 };
        try (IntStream s = IntStream.flatten(intJagged, true)) {
            final IntIteratorEx it = s.iteratorEx();
            assertEquals(1, it.nextInt());
            assertEquals(4, it.nextInt());
            intJagged[0] = null;
            assertThrows(ConcurrentModificationException.class, it::nextInt);
        }

        // Long: dense + jagged post-col-0 nulling
        final long[][] longDense = { { 1L, 2L }, { 3L } };
        final LongStream longDenseStream = LongStream.flatten(longDense, true);
        longDense[0] = new long[] { 1L };
        assertThrows(ConcurrentModificationException.class, longDenseStream::toArray);

        final long[][] longJagged = new long[32][];
        longJagged[0] = new long[] { 1L, 2L, 3L };
        longJagged[1] = new long[] { 4L };
        try (LongStream s = LongStream.flatten(longJagged, true)) {
            final LongIteratorEx it = s.iteratorEx();
            assertEquals(1L, it.nextLong());
            assertEquals(4L, it.nextLong());
            longJagged[0] = null;
            assertThrows(ConcurrentModificationException.class, it::nextLong);
        }

        // Float: dense + jagged post-col-0 nulling
        final float[][] floatDense = { { 1f, 2f }, { 3f } };
        final FloatStream floatDenseStream = FloatStream.flatten(floatDense, true);
        floatDense[0] = new float[] { 1f };
        assertThrows(ConcurrentModificationException.class, floatDenseStream::toArray);

        final float[][] floatJagged = new float[32][];
        floatJagged[0] = new float[] { 1f, 2f, 3f };
        floatJagged[1] = new float[] { 4f };
        try (FloatStream s = FloatStream.flatten(floatJagged, true)) {
            final FloatIteratorEx it = s.iteratorEx();
            assertEquals(1f, it.nextFloat());
            assertEquals(4f, it.nextFloat());
            floatJagged[0] = null;
            assertThrows(ConcurrentModificationException.class, it::nextFloat);
        }

        // Double: dense + jagged post-col-0 nulling
        final double[][] doubleDense = { { 1d, 2d }, { 3d } };
        final DoubleStream doubleDenseStream = DoubleStream.flatten(doubleDense, true);
        doubleDense[0] = new double[] { 1d };
        assertThrows(ConcurrentModificationException.class, doubleDenseStream::toArray);

        final double[][] doubleJagged = new double[32][];
        doubleJagged[0] = new double[] { 1d, 2d, 3d };
        doubleJagged[1] = new double[] { 4d };
        try (DoubleStream s = DoubleStream.flatten(doubleJagged, true)) {
            final DoubleIteratorEx it = s.iteratorEx();
            assertEquals(1d, it.nextDouble());
            assertEquals(4d, it.nextDouble());
            doubleJagged[0] = null;
            assertThrows(ConcurrentModificationException.class, it::nextDouble);
        }
    }

    // -------------------------------------------------------------------------
    // #401: IteratorByteStream.ifEmpty reentrant upstream probe runs action once
    // -------------------------------------------------------------------------

    @Test
    void testIteratorByteStreamIfEmptyRunsOnceOnReentrantUpstreamProbe() {
        final AtomicReference<ByteIteratorEx> ref = new AtomicReference<>();
        final AtomicInteger calls = new AtomicInteger();
        try (ByteStream stream = ByteStream.of(new ByteIterator() {
            private boolean reentered;

            @Override
            public boolean hasNext() {
                if (!reentered) {
                    reentered = true;
                    assertFalse(ref.get().hasNext());
                }
                return false;
            }

            @Override
            public byte nextByte() {
                throw new NoSuchElementException();
            }
        }).ifEmpty(calls::incrementAndGet)) {
            final ByteIteratorEx it = stream.iteratorEx();
            ref.set(it);
            assertFalse(it.hasNext());
            assertFalse(it.hasNext());
            assertThrows(NoSuchElementException.class, it::nextByte);
            assertEquals(1, calls.get());
        }

        // Reentrant count() during upstream probe also runs action only once
        final AtomicReference<ByteIteratorEx> countRef = new AtomicReference<>();
        final AtomicInteger countCalls = new AtomicInteger();
        try (ByteStream stream = ByteStream.of(new ByteIterator() {
            private boolean reentered;

            @Override
            public boolean hasNext() {
                if (!reentered) {
                    reentered = true;
                    assertEquals(0L, countRef.get().count());
                }
                return false;
            }

            @Override
            public byte nextByte() {
                throw new NoSuchElementException();
            }
        }).ifEmpty(countCalls::incrementAndGet)) {
            final ByteIteratorEx it = stream.iteratorEx();
            countRef.set(it);
            assertEquals(0L, it.count());
            assertEquals(1, countCalls.get());
        }

        // Non-empty upstream with reentrant probe does not run action
        final AtomicReference<ByteIteratorEx> nonEmptyRef = new AtomicReference<>();
        final AtomicInteger nonEmptyCalls = new AtomicInteger();
        try (ByteStream stream = ByteStream.of(new ByteIterator() {
            private boolean hasVal = true;
            private boolean reentered;

            @Override
            public boolean hasNext() {
                if (!reentered) {
                    reentered = true;
                    assertTrue(nonEmptyRef.get().hasNext());
                }
                return hasVal;
            }

            @Override
            public byte nextByte() {
                if (!hasVal) {
                    throw new NoSuchElementException();
                }
                hasVal = false;
                return 42;
            }
        }).ifEmpty(nonEmptyCalls::incrementAndGet)) {
            final ByteIteratorEx it = stream.iteratorEx();
            nonEmptyRef.set(it);
            assertEquals((byte) 42, it.nextByte());
            assertFalse(it.hasNext());
            assertEquals(0, nonEmptyCalls.get());
        }
    }

    // -------------------------------------------------------------------------
    // S9 #1: Nested cycles over infinite sources (known == UNBOUNDED_SIZE)
    //        do not OOM on huge limit/skip and preserve retained cursors on small limits
    // -------------------------------------------------------------------------

    @Test
    void testNestedInfiniteCyclesCountAndRetainedCursorAcrossAll7Primitives() {
        // 1. Huge limit(Long.MAX_VALUE) on nested unbounded & bounded cycles across all 7 primitive types
        assertEquals(Long.MAX_VALUE, ByteStream.of((byte) 1, (byte) 2).cycled().cycled().limit(Long.MAX_VALUE).count());
        assertEquals(Long.MAX_VALUE, ByteStream.of((byte) 1, (byte) 2).cycled().cycled(2).limit(Long.MAX_VALUE).count());

        assertEquals(Long.MAX_VALUE, CharStream.of('a', 'b').cycled().cycled().limit(Long.MAX_VALUE).count());
        assertEquals(Long.MAX_VALUE, CharStream.of('a', 'b').cycled().cycled(2).limit(Long.MAX_VALUE).count());

        assertEquals(Long.MAX_VALUE, ShortStream.of((short) 1, (short) 2).cycled().cycled().limit(Long.MAX_VALUE).count());
        assertEquals(Long.MAX_VALUE, ShortStream.of((short) 1, (short) 2).cycled().cycled(2).limit(Long.MAX_VALUE).count());

        assertEquals(Long.MAX_VALUE, IntStream.of(1, 2).cycled().cycled().limit(Long.MAX_VALUE).count());
        assertEquals(Long.MAX_VALUE, IntStream.of(1, 2).cycled().cycled(2).limit(Long.MAX_VALUE).count());

        assertEquals(Long.MAX_VALUE, LongStream.of(1L, 2L).cycled().cycled().limit(Long.MAX_VALUE).count());
        assertEquals(Long.MAX_VALUE, LongStream.of(1L, 2L).cycled().cycled(2).limit(Long.MAX_VALUE).count());

        assertEquals(Long.MAX_VALUE, FloatStream.of(1f, 2f).cycled().cycled().limit(Long.MAX_VALUE).count());
        assertEquals(Long.MAX_VALUE, FloatStream.of(1f, 2f).cycled().cycled(2).limit(Long.MAX_VALUE).count());

        assertEquals(Long.MAX_VALUE, DoubleStream.of(1d, 2d).cycled().cycled().limit(Long.MAX_VALUE).count());
        assertEquals(Long.MAX_VALUE, DoubleStream.of(1d, 2d).cycled().cycled(2).limit(Long.MAX_VALUE).count());

        // 2. Huge skip(Long.MAX_VALUE).limit(5) on nested unbounded & bounded cycles across all 7 primitive types
        assertEquals(5L, ByteStream.of((byte) 1, (byte) 2).cycled().cycled().skip(Long.MAX_VALUE).limit(5).count());
        assertEquals(5L, ByteStream.of((byte) 1, (byte) 2).cycled().cycled(2).skip(Long.MAX_VALUE).limit(5).count());

        assertEquals(5L, CharStream.of('a', 'b').cycled().cycled().skip(Long.MAX_VALUE).limit(5).count());
        assertEquals(5L, CharStream.of('a', 'b').cycled().cycled(2).skip(Long.MAX_VALUE).limit(5).count());

        assertEquals(5L, ShortStream.of((short) 1, (short) 2).cycled().cycled().skip(Long.MAX_VALUE).limit(5).count());
        assertEquals(5L, ShortStream.of((short) 1, (short) 2).cycled().cycled(2).skip(Long.MAX_VALUE).limit(5).count());

        assertEquals(5L, IntStream.of(1, 2).cycled().cycled().skip(Long.MAX_VALUE).limit(5).count());
        assertEquals(5L, IntStream.of(1, 2).cycled().cycled(2).skip(Long.MAX_VALUE).limit(5).count());

        assertEquals(5L, LongStream.of(1L, 2L).cycled().cycled().skip(Long.MAX_VALUE).limit(5).count());
        assertEquals(5L, LongStream.of(1L, 2L).cycled().cycled(2).skip(Long.MAX_VALUE).limit(5).count());

        assertEquals(5L, FloatStream.of(1f, 2f).cycled().cycled().skip(Long.MAX_VALUE).limit(5).count());
        assertEquals(5L, FloatStream.of(1f, 2f).cycled().cycled(2).skip(Long.MAX_VALUE).limit(5).count());

        assertEquals(5L, DoubleStream.of(1d, 2d).cycled().cycled().skip(Long.MAX_VALUE).limit(5).count());
        assertEquals(5L, DoubleStream.of(1d, 2d).cycled().cycled(2).skip(Long.MAX_VALUE).limit(5).count());

        // 3. Small-limit retained-cursor checks on nested unbounded & bounded cycles across all 7 primitive types
        for (final boolean bounded : new boolean[] { false, true }) {
            try (ByteStream cycle = bounded ? ByteStream.of((byte) 1, (byte) 2).cycled().cycled(2) : ByteStream.of((byte) 1, (byte) 2).cycled().cycled()) {
                final ByteIteratorEx retained = cycle.iteratorEx();
                assertEquals(5L, ByteStream.of(retained).limit(5).count());
                assertTrue(retained.hasNext());
                assertEquals((byte) 2, retained.nextByte());
                assertEquals((byte) 1, retained.nextByte());
            }

            try (CharStream cycle = bounded ? CharStream.of('a', 'b').cycled().cycled(2) : CharStream.of('a', 'b').cycled().cycled()) {
                final CharIteratorEx retained = cycle.iteratorEx();
                assertEquals(5L, CharStream.of(retained).limit(5).count());
                assertTrue(retained.hasNext());
                assertEquals('b', retained.nextChar());
                assertEquals('a', retained.nextChar());
            }

            try (ShortStream cycle = bounded ? ShortStream.of((short) 1, (short) 2).cycled().cycled(2)
                    : ShortStream.of((short) 1, (short) 2).cycled().cycled()) {
                final ShortIteratorEx retained = cycle.iteratorEx();
                assertEquals(5L, ShortStream.of(retained).limit(5).count());
                assertTrue(retained.hasNext());
                assertEquals((short) 2, retained.nextShort());
                assertEquals((short) 1, retained.nextShort());
            }

            try (IntStream cycle = bounded ? IntStream.of(1, 2).cycled().cycled(2) : IntStream.of(1, 2).cycled().cycled()) {
                final IntIteratorEx retained = cycle.iteratorEx();
                assertEquals(5L, IntStream.of(retained).limit(5).count());
                assertTrue(retained.hasNext());
                assertEquals(2, retained.nextInt());
                assertEquals(1, retained.nextInt());
            }

            try (LongStream cycle = bounded ? LongStream.of(1L, 2L).cycled().cycled(2) : LongStream.of(1L, 2L).cycled().cycled()) {
                final LongIteratorEx retained = cycle.iteratorEx();
                assertEquals(5L, LongStream.of(retained).limit(5).count());
                assertTrue(retained.hasNext());
                assertEquals(2L, retained.nextLong());
                assertEquals(1L, retained.nextLong());
            }

            try (FloatStream cycle = bounded ? FloatStream.of(1f, 2f).cycled().cycled(2) : FloatStream.of(1f, 2f).cycled().cycled()) {
                final FloatIteratorEx retained = cycle.iteratorEx();
                assertEquals(5L, FloatStream.of(retained).limit(5).count());
                assertTrue(retained.hasNext());
                assertEquals(2f, retained.nextFloat());
                assertEquals(1f, retained.nextFloat());
            }

            try (DoubleStream cycle = bounded ? DoubleStream.of(1d, 2d).cycled().cycled(2) : DoubleStream.of(1d, 2d).cycled().cycled()) {
                final DoubleIteratorEx retained = cycle.iteratorEx();
                assertEquals(5L, DoubleStream.of(retained).limit(5).count());
                assertTrue(retained.hasNext());
                assertEquals(2d, retained.nextDouble());
                assertEquals(1d, retained.nextDouble());
            }
        }
    }
}
