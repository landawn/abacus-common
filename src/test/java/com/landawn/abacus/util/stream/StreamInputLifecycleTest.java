package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Supplier;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import com.landawn.abacus.exception.UncheckedIOException;

@Tag("unit")
class StreamInputLifecycleTest {
    @Test
    void arrayCyclesDetachAtTheFinalReadAndBoxedViewsAtTheirFinalSizeCheck() throws Exception {
        for (final var cursor : List.<IteratorEx<?>> of(Stream.of("a", "b").cycled(2).iteratorEx(), ByteStream.of((byte) 1, (byte) 2).cycled(2).iteratorEx(),
                CharStream.of('a', 'b').cycled(2).iteratorEx(), ShortStream.of((short) 1, (short) 2).cycled(2).iteratorEx(),
                IntStream.of(1, 2).cycled(2).iteratorEx(), LongStream.of(1, 2).cycled(2).iteratorEx(), FloatStream.of(1, 2).cycled(2).iteratorEx(),
                DoubleStream.of(1, 2).cycled(2).iteratorEx())) {
            cursor.advance(2);
            cursor.next();
            cursor.next();
            assertDetached(cursor, 3);
            assertThrows(NoSuchElementException.class, cursor::next);
        }

        for (final var stream : List.of(ByteStream.of((byte) 1, (byte) 2).boxed(), CharStream.of('a', 'b').boxed(),
                ShortStream.of((short) 1, (short) 2).boxed(), IntStream.of(1, 2).boxed(), LongStream.of(1, 2).boxed(), FloatStream.of(1, 2).boxed(),
                DoubleStream.of(1, 2).boxed())) {
            try (stream) {
                final ObjIteratorEx<?> values = stream.iteratorEx();
                // The boxed iterator commits a bulk read only after the target accepts every value.
                assertThrows(ArrayStoreException.class, () -> values.toArray(new String[0]));
                assertEquals(2, values.remainingForCount());
                values.next();
                assertEquals(1, values.remainingForCount());
                values.next();
                assertEquals(0, values.remainingForCount());
                assertDetached(values, 3);
                assertFalse(values.hasNext());
                final Object[] empty = { "replace", "keep" };
                assertSame(empty, values.toArray(empty));
                assertArrayEquals(new Object[] { null, "keep" }, empty);
            }
        }
    }

    @Test
    void mappedPrimitiveArraysUseTheNumberOfValuesActuallyWritten() {
        for (final var factory : List.<Function<IntFunction<Integer>, Stream<Integer>>> of(
                fn -> ByteStream.of(new byte[] { 1, 2, 3, 4, 5 }).mapToObj(v -> fn.apply(v)),
                fn -> CharStream.of(new char[] { 1, 2, 3, 4, 5 }).mapToObj(v -> fn.apply(v)),
                fn -> ShortStream.of(new short[] { 1, 2, 3, 4, 5 }).mapToObj(v -> fn.apply(v)), fn -> IntStream.of(1, 2, 3, 4, 5).mapToObj(fn::apply),
                fn -> LongStream.of(1, 2, 3, 4, 5).mapToObj(v -> fn.apply((int) v)), fn -> FloatStream.of(1, 2, 3, 4, 5).mapToObj(v -> fn.apply((int) v)),
                fn -> DoubleStream.of(1, 2, 3, 4, 5).mapToObj(v -> fn.apply((int) v)))) {
            for (final int size : new int[] { 1, 3, 4, 7 }) {
                final AtomicReference<ObjIteratorEx<Integer>> cursor = new AtomicReference<>();
                try (Stream<Integer> mapped = factory.apply(v -> {
                    if (v == 1) {
                        // The initial length is five, but these two values never reach the outer copy.
                        cursor.get().advance(2);
                    }
                    return v == 4 ? null : v * 10;
                })) {
                    cursor.set(mapped.iteratorEx());
                    final Number[] target = new Number[size];
                    Arrays.fill(target, -1);
                    final Number[] result = cursor.get().toArray(target);

                    if (size < 3) {
                        assertEquals(Number[].class, result.getClass());
                        assertArrayEquals(new Number[] { 10, null, 50 }, result);
                        assertArrayEquals(new Number[] { -1 }, target);
                    } else {
                        assertSame(target, result);
                        final Number[] expected = { 10, null, 50, null, -1, -1, -1 };
                        assertArrayEquals(Arrays.copyOf(expected, size), result);
                    }
                    assertFalse(cursor.get().hasNext());
                }
            }

            final IllegalArgumentException failure = new IllegalArgumentException();
            try (Stream<Integer> mapped = factory.apply(v -> {
                if (v == 3) {
                    throw failure;
                }
                return v;
            })) {
                final ObjIteratorEx<Integer> cursor = mapped.iteratorEx();
                final Integer[] target = { -1, -1, -1, -1, -1 };
                assertSame(failure, assertThrows(IllegalArgumentException.class, () -> cursor.toArray(target)));
                assertArrayEquals(new Integer[] { 1, 2, -1, -1, -1 }, target);
                assertArrayEquals(new Integer[] { 4, 5 }, cursor.toArray(new Integer[0]));
            }
        }
    }

    @Test
    void steppedAndWidenedArrayCursorsReportTheRemainingSlice() {
        for (final var values : List.<IteratorEx<?>> of(ByteStream.of(new byte[] { 1, 2, 3 }).asIntStream().iteratorEx(),
                CharStream.of('a', 'b', 'c').asIntStream().iteratorEx(), ShortStream.of(new short[] { 1, 2, 3 }).asIntStream().iteratorEx(),
                IntStream.of(1, 2, 3).asLongStream().iteratorEx(), IntStream.of(1, 2, 3).asFloatStream().iteratorEx(),
                IntStream.of(1, 2, 3).asDoubleStream().iteratorEx(), LongStream.of(1, 2, 3).asFloatStream().iteratorEx(),
                LongStream.of(1, 2, 3).asDoubleStream().iteratorEx(), FloatStream.of(1, 2, 3).asDoubleStream().iteratorEx(),
                IntStream.of(new int[] { -1, 1, 2, 3, 4, 5, -1 }, 1, 6).step(2).iteratorEx())) {
            assertEquals(3, ObjIteratorEx.wrappedSize(values));
            values.next();
            assertEquals(2, ObjIteratorEx.wrappedSize(values));
            values.advance(1);
            assertEquals(1, values.count());
            assertEquals(0, ObjIteratorEx.wrappedSize(values));
        }
    }

    @Test
    void closeDiscardsReadAheadAndReleasesBorrowedAndOwnedSources() throws Exception {
        for (final boolean owned : new boolean[] { false, true }) {
            for (final int consumed : new int[] { 0, 1, 3 }) {
                final AtomicInteger closed = new AtomicInteger();
                final var input = new ByteArrayInputStream(new byte[] { 1, 2, 3 }) {
                    @Override
                    public void close() {
                        closed.incrementAndGet();
                    }
                };
                final var reader = new StringReader("abc") {
                    @Override
                    public void close() {
                        closed.incrementAndGet();
                        super.close();
                    }
                };
                final ByteStream bytes = ByteStream.of(input, owned);
                final CharStream chars = CharStream.of(reader, owned);
                final var byteIter = bytes.iteratorEx();
                final var charIter = chars.iteratorEx();
                byteIter.advance(consumed);
                charIter.advance(consumed);
                if (consumed == 3) {
                    assertFalse(byteIter.hasNext());
                    assertFalse(charIter.hasNext());
                    if (!owned) {
                        assertDetached(byteIter, 3);
                        assertDetached(charIter, 3);
                    }
                }
                assertEquals(0, closed.get());
                bytes.close();
                chars.close();
                assertFalse(byteIter.hasNext());
                assertFalse(charIter.hasNext());
                assertThrows(NoSuchElementException.class, byteIter::nextByte);
                assertThrows(NoSuchElementException.class, charIter::nextChar);
                assertEquals(0, byteIter.count());
                assertEquals(0, charIter.count());
                assertArrayEquals(new byte[0], byteIter.toArray());
                assertArrayEquals(new char[0], charIter.toArray());
                assertDetached(byteIter, 3);
                assertDetached(charIter, 3);
                bytes.close();
                chars.close();
                assertEquals(owned ? 2 : 0, closed.get());
                if (!owned) {
                    assertEquals(consumed == 0 ? 1 : -1, input.read());
                    assertEquals(consumed == 0 ? 'a' : -1, reader.read());
                }
            }
        }
    }

    private static void assertDetached(final Object value, final int depth) throws IllegalAccessException {
        for (final Field field : value.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) {
                continue;
            }
            field.setAccessible(true);
            final Object raw = field.get(value);
            final Object ref = raw instanceof AtomicReference<?> pointer ? pointer.get() : raw;
            assertFalse(ref instanceof Reader || ref instanceof InputStream || (ref != null && ref.getClass().isArray()), field::toString);
            assertFalse(ref instanceof java.util.stream.BaseStream<?, ?> || ref instanceof Iterator<?>, field::toString);
            if (ref != null && depth > 1 && ref.getClass().getPackageName().equals(StreamBase.class.getPackageName())) {
                assertDetached(ref, depth - 1);
            }
        }
    }

    @Test
    void boxedPrimitiveArraysReleaseTheirBackingStoreAfterBulkConsumption() throws Exception {
        final boolean[] booleans = { true, false, true, false };
        final byte[] bytes = { 0, Byte.MIN_VALUE, Byte.MAX_VALUE, 1 };
        final char[] chars = { 0, Character.MIN_VALUE, Character.MAX_VALUE, 1 };
        final short[] shorts = { 0, Short.MIN_VALUE, Short.MAX_VALUE, 1 };
        final int[] ints = { 0, Integer.MIN_VALUE, Integer.MAX_VALUE, 1 };
        final long[] longs = { 0, Long.MIN_VALUE, Long.MAX_VALUE, 1 };
        final float[] floats = { 0, -0f, Float.intBitsToFloat(0x7fc12345), 1 };
        final double[] doubles = { 0, -0d, Double.longBitsToDouble(0x7ff8_0000_0000_1234L), 1 };
        checkBoxedArray(booleans, () -> Stream.of(booleans, 1, 3));
        checkBoxedArray(bytes, () -> Stream.of(bytes, 1, 3));
        checkBoxedArray(chars, () -> Stream.of(chars, 1, 3));
        checkBoxedArray(shorts, () -> Stream.of(shorts, 1, 3));
        checkBoxedArray(ints, () -> Stream.of(ints, 1, 3));
        checkBoxedArray(longs, () -> Stream.of(longs, 1, 3));
        checkBoxedArray(floats, () -> Stream.of(floats, 1, 3));
        checkBoxedArray(doubles, () -> Stream.of(doubles, 1, 3));
        assertEquals(0x7fc12345, Float.floatToRawIntBits(Stream.of(floats, 1, 3).last().get()));
        assertEquals(0x7ff8_0000_0000_1234L, Double.doubleToRawLongBits(Stream.of(doubles, 1, 3).last().get()));
    }

    @Test
    void reversedArrayBulkReadsReleaseTheInputAndRespectPartialConsumption() throws Exception {
        final Integer[] values = { 5, 9 };
        checkArrayCursor(values, () -> Stream.ofReversed(values), 9, 5);

        try (Stream<Integer> stream = Stream.ofReversed(values)) {
            final ObjIteratorEx<Integer> cursor = stream.iteratorEx();
            assertEquals(2, cursor.remainingForCount());
            assertEquals(9, cursor.next());
            values[0] = 7;
            assertEquals(1, cursor.remainingForCount());
            assertEquals(7, stream.last().get());
            assertEquals(0, cursor.remainingForCount());
        }
        assertThrows(NullPointerException.class, () -> Stream.ofReversed(new Object[] { null, 1 }).last());
        assertEquals(List.of(1, 2, 3), Stream.ofReversed(new Integer[] { 4, 3, 2, 1 }).limit(3).toList());
    }

    private static void checkBoxedArray(final Object array, final Supplier<Stream<?>> source) throws IllegalAccessException {
        checkArrayCursor(array, source, Array.get(array, 1), Array.get(array, 2));
    }

    private static void checkArrayCursor(final Object array, final Supplier<Stream<?>> source, final Object first, final Object last)
            throws IllegalAccessException {
        for (int operation = 0; operation < 8; operation++) {
            try (Stream<?> stream = source.get()) {
                final ObjIteratorEx<?> iterator = stream.iteratorEx();
                switch (operation) {
                    case 0 -> assertEquals(List.of(first, last), stream.toList());
                    case 1 -> assertArrayEquals(new Object[] { first, last }, iterator.toArray());
                    case 2 -> {
                        assertEquals(first, iterator.next());
                        final Object[] target = { null, "clear", "keep" };
                        assertSame(target, iterator.toArray(target));
                        assertArrayEquals(new Object[] { last, null, "keep" }, target);
                    }
                    case 3 -> {
                        assertEquals(first, iterator.next());
                        assertEquals(last, iterator.next());
                        assertFalse(iterator.hasNext());
                        assertEquals(0, iterator.count());
                    }
                    case 4 -> {
                        iterator.advance(1);
                        assertEquals(1, iterator.count());
                    }
                    case 5 -> iterator.advance(Long.MAX_VALUE);
                    case 6 -> {
                        assertThrows(NullPointerException.class, () -> iterator.toArray((Object[]) null));
                        assertThrows(ArrayStoreException.class, () -> iterator.toArray(new String[0]));
                        assertEquals(last, iterator.next());
                        assertThrows(NoSuchElementException.class, iterator::next);
                    }
                    default -> assertEquals(last, stream.last().get());
                }
                for (Class<?> type = iterator.getClass(); type != Object.class; type = type.getSuperclass()) {
                    for (final Field field : type.getDeclaredFields()) {
                        if (!Modifier.isStatic(field.getModifiers()) && !field.getType().isPrimitive()) {
                            field.setAccessible(true);
                            assertFalse(field.get(iterator) == array, field::toString);
                        }
                    }
                }
                assertFalse(iterator.hasNext());
                assertEquals(0, iterator.count());
                assertThrows(NoSuchElementException.class, iterator::next);
            }
        }
    }

    @Test
    void boxedArrayIsLiveUntilReadAndTheGeneratorRunsAfterTheSnapshot() {
        final int[] values = { 1, 2, 3, 4 };
        final Stream<Integer> source = Stream.of(values, 1, 3);
        final ObjIteratorEx<Integer> cursor = source.iteratorEx();
        values[1] = 7;
        assertEquals(7, cursor.next());
        values[2] = 8;
        final Integer[] result = source.toArray(size -> {
            assertEquals(1, size);
            assertFalse(cursor.hasNext());
            values[2] = 9;
            return new Integer[0];
        });
        assertArrayEquals(new Integer[] { 8 }, result);
        assertEquals(9, values[2]);
    }

    @Test
    void concatenatedFloatingPointRowsAccumulateInEncounterOrder() throws Exception {
        final double[] sequence = { 1e20, 1, -1e20, Double.MAX_VALUE, Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE, 1e-20 };
        final double[][] rows = { { 42, 1e20 }, null, { 1, -1e20, Double.MAX_VALUE }, {}, { Double.MAX_VALUE, -Double.MAX_VALUE },
                { -Double.MAX_VALUE, 1e-20 } };
        final double expected = DoubleStream.of(sequence).sum();
        final var expectedMean = DoubleStream.of(sequence).average();
        final DoubleStream all = DoubleStream.concat(rows);
        final DoubleIteratorEx cursor = all.iteratorEx();
        assertEquals(42, cursor.nextDouble());
        assertEquals(expected, all.sum());
        assertFalse(cursor.hasNext());
        assertDetached(cursor, 3);
        final DoubleStream partial = DoubleStream.concat(rows);
        partial.iteratorEx().advance(1);
        assertEquals(expectedMean, partial.average());
        assertEquals(expected, DoubleStream.of(DoubleIteratorEx.of(sequence)).sum());
        assertEquals(expectedMean, DoubleStream.of(DoubleIteratorEx.of(sequence)).average());
        assertEquals(Double.POSITIVE_INFINITY, DoubleStream.concat(new double[] { Double.POSITIVE_INFINITY }, new double[] { 1 }).sum());
        assertTrue(Double.isNaN(DoubleStream.concat(new double[] { Double.NEGATIVE_INFINITY }, new double[] { Double.POSITIVE_INFINITY }).sum()));

        final float[] data = { Float.MAX_VALUE, 3, -Float.MAX_VALUE, 1e-20f };
        final float[][] floats = { { 0, Float.MAX_VALUE, 3 }, null, {}, { -Float.MAX_VALUE }, { 1e-20f } };
        final FloatStream selected = FloatStream.concat(floats);
        final FloatIteratorEx input = selected.iteratorEx();
        input.advance(1);
        assertEquals(FloatStream.of(data).average(), selected.average());
        assertFalse(input.hasNext());
        assertDetached(input, 3);
        assertEquals(FloatStream.of(data).sum(), FloatStream.concat(floats).sum());
        assertEquals(FloatStream.of(data).sum(), FloatStream.of(FloatIteratorEx.of(data)).sum());
        final AtomicInteger reads = new AtomicInteger();
        assertEquals(expected, DoubleStream.concat(rows).skip(1).onEach(x -> reads.incrementAndGet()).sum());
        assertEquals(sequence.length, reads.get());
    }

    @Test
    void sparseColumnReadsDetectRowsRemovedAfterTheColumnOpened() throws Exception {
        checkShortenedRow(new byte[32][], new byte[3], rows -> ByteStream.flatten(rows, true).iteratorEx());
        checkShortenedRow(new char[32][], new char[3], rows -> CharStream.flatten(rows, true).iteratorEx());
        checkShortenedRow(new short[32][], new short[3], rows -> ShortStream.flatten(rows, true).iteratorEx());
        checkShortenedRow(new int[32][], new int[3], rows -> IntStream.flatten(rows, true).iteratorEx());
        checkShortenedRow(new long[32][], new long[3], rows -> LongStream.flatten(rows, true).iteratorEx());
        checkShortenedRow(new float[32][], new float[3], rows -> FloatStream.flatten(rows, true).iteratorEx());
        checkShortenedRow(new double[32][], new double[3], rows -> DoubleStream.flatten(rows, true).iteratorEx());
        checkShortenedRow(new Integer[32][], new Integer[3], rows -> Stream.flatten(rows, true).iteratorEx());
    }

    private static <A> void checkShortenedRow(final A[] rows, final A row, final Function<A[], ? extends Iterator<?>> source) throws Exception {
        rows[4] = row;
        rows[30] = row;
        final Iterator<?> cursor = source.apply(rows);
        cursor.next();
        rows[30] = null;
        assertThrows(ConcurrentModificationException.class, cursor::next);
        assertFalse(cursor.hasNext());
        assertThrows(NoSuchElementException.class, cursor::next);
        assertDetached(cursor, 3);
    }

    @Test
    void columnSeeksRespectPartialTraversalAndLiveRowReplacement() throws Exception {
        for (final int rowCount : new int[] { 3, 64 }) {
            final int[][] rows = new int[rowCount][];
            rows[0] = new int[512];
            rows[1] = new int[128];
            rows[2] = new int[17];
            final IntIteratorEx cursor = IntStream.flatten(rows, true).iteratorEx();
            assertEquals(657, cursor.remainingForCount());
            assertEquals(0, cursor.nextInt());
            cursor.advance(416);
            rows[0] = new int[512];
            rows[0][272] = 42;
            assertEquals(240, cursor.remainingForCount());
            assertEquals(42, cursor.nextInt());
            assertEquals(239, cursor.count());
            assertDetached(cursor, 3);
        }
    }

    @Test
    void readingTheLastCellReleasesTheMatrixWithoutAnotherProbe() throws Exception {
        final Integer[][] rows = { { 1, 2 }, { 3 } };
        final ObjIteratorEx<Integer> dense = Stream.flatten(rows, true).iteratorEx();
        dense.advance(2);
        assertEquals(2, dense.next());
        assertDetached(dense, 3);
        assertTrue(dense.toList().isEmpty());
        assertThrows(NoSuchElementException.class, dense::next);

        for (final boolean vertical : new boolean[] { false, true }) {
            final ObjIteratorEx<Integer> padded = Stream.flatten(rows, 7, vertical).iteratorEx();
            padded.advance(3);
            assertEquals(7, padded.next());
            assertDetached(padded, 3);
            assertArrayEquals(new Object[0], padded.toArray());

            final IntIteratorEx primitive = IntStream.flatten(new int[][] { { 1, 2 }, { 3, 4 } }, 0, vertical).iteratorEx();
            primitive.advance(3);
            assertEquals(4, primitive.nextInt());
            assertDetached(primitive, 3);
            assertArrayEquals(new int[0], primitive.toArray());
        }
    }

    @Test
    void matrixBulkReadsReleaseRowsAndSnapshotBeforeWritingIntoASourceRow() throws Exception {
        final Integer[][] rows = { { 1, 2, 3 }, null, { 4, 5 } };
        for (final boolean vertical : new boolean[] { false, true }) {
            final ObjIteratorEx<Integer> values = Stream.flatten(rows, 0, vertical).iteratorEx();
            assertEquals(1, values.next());
            values.advance(2);
            assertArrayEquals(vertical ? new Object[] { 2, 0, 5, 3, 0, 0 } : new Object[] { 0, 0, 0, 4, 5, 0 }, values.toArray());
            assertDetached(values, 3);
            assertFalse(values.hasNext());
            assertEquals(0, values.count());
            assertThrows(NoSuchElementException.class, values::next);

            final IntIteratorEx padded = IntStream.flatten(new int[][] { { 1, 2, 3 }, null, { 4, 5 } }, -1, vertical).iteratorEx();
            padded.advance(7);
            assertArrayEquals(vertical ? new int[] { -1, -1 } : new int[] { 5, -1 }, padded.toArray());
            assertDetached(padded, 3);
        }

        final ObjIteratorEx<Integer> values = Stream.flatten(rows, true).iteratorEx();
        values.advance(2);
        assertSame(rows[0], values.toArray(rows[0]));
        assertArrayEquals(new Integer[] { 2, 5, 3 }, rows[0]);
        assertDetached(values, 3);
    }

    @Test
    void horizontalFlattenResolvesEvenASingleRowWhenTraversalStarts() {
        final Integer[][] rows = { { 1 } };
        final Stream<Integer> horizontal = Stream.flatten(rows, false);
        final Stream<Integer> defaultOrder = Stream.flatten(rows);
        final Stream<Integer> vertical = Stream.flatten(rows, true);
        final Stream<Integer> padded = Stream.flatten(rows, 0, false);
        rows[0] = new Integer[] { 2, 3 };
        assertEquals(List.of(2, 3), horizontal.toList());
        assertEquals(List.of(2, 3), defaultOrder.toList());
        assertEquals(List.of(1), vertical.toList());
        assertEquals(List.of(1), padded.toList());
    }

    @Test
    void concatenatedArraysAreReadOnDemandAndReleasedAtExhaustion() throws Exception {
        final int[][] rows = { { 1, 2 }, null, {}, { 3 } };
        final IntIteratorEx ints = IntStream.concat(rows).iteratorEx();
        rows[0] = new int[] { 4, 5 };
        assertTrue(ints.hasNext());
        rows[0] = null; // A selected row remains current, while later slots are still live.
        rows[3] = new int[] { 7 };
        assertEquals(4, ints.nextInt());
        ints.advance(1);
        assertEquals(7, ints.nextInt());
        assertFalse(ints.hasNext());
        assertDetached(ints, 3);
        assertThrows(NoSuchElementException.class, ints::nextInt);
        assertEquals(0, ints.count());
        assertArrayEquals(new int[0], ints.toArray());

        final byte[][] single = { { 1 } };
        final ByteIteratorEx bytes = ByteStream.concat(single).iteratorEx();
        single[0] = new byte[] { 2 };
        bytes.advance(1);
        assertDetached(bytes, 3);
        assertFalse(bytes.hasNext());

        final CharIteratorEx chars = CharStream.concat(new char[] { 'a' }, null, new char[0]).iteratorEx();
        assertEquals('a', chars.nextChar());
        assertFalse(chars.hasNext());
        assertDetached(chars, 3);

        final ShortIteratorEx shorts = ShortStream.concat(new short[][] { null, {}, null }).iteratorEx();
        assertArrayEquals(new short[0], shorts.toArray());
        assertDetached(shorts, 3);

        final LongIteratorEx longs = LongStream.concat(new long[] { 1, 2 }, null, new long[] { 3, 4 }).iteratorEx();
        assertEquals(1, longs.nextLong());
        assertEquals(3, longs.count());
        assertDetached(longs, 3);

        final FloatIteratorEx floats = FloatStream.concat(new float[] { -0f, 1 }, null, new float[] { 2 }).iteratorEx();
        assertEquals(-0f, floats.nextFloat());
        assertArrayEquals(new float[] { 1, 2 }, floats.toArray());
        assertDetached(floats, 3);

        final DoubleIteratorEx doubles = DoubleStream.concat(new double[] { 3, -0d }, new double[] { 5 }).iteratorEx();
        doubles.advance(1);
        assertArrayEquals(new double[] { -0d, 5 }, doubles.toList().toArray());
        assertDetached(doubles, 3);
    }

    @Test
    void oversizedConcatenationCanStillBeTraversedAfterArrayAllocationIsRejected() throws Exception {
        final byte[] row = new byte[1 << 16];
        row[0] = 3;
        row[1] = 7;
        final byte[][] rows = new byte[1 << 15][];
        java.util.Arrays.fill(rows, row);
        final ByteIteratorEx input = ByteStream.concat(rows).iteratorEx();
        assertEquals(3, input.nextByte());
        assertThrows(IllegalStateException.class, input::toArray);
        assertEquals(7, input.nextByte());
        assertEquals((1L << 31) - 2, input.count());
        assertDetached(input, 3);
    }

    @Test
    void jdkTransfersReleaseHandlersAddedToAnInputEvenForAnUnrelatedResult() {
        for (final boolean deferred : new boolean[] { false, true }) {
            final AtomicInteger source = new AtomicInteger();
            final AtomicInteger input = new AtomicInteger();
            final AtomicInteger output = new AtomicInteger();

            final Stream<String> objects = Stream.of("a").onClose(source::incrementAndGet).transformViaJdkStream(jdk -> {
                jdk.onClose(input::incrementAndGet);
                return java.util.stream.Stream.of("b").onClose(output::incrementAndGet);
            }, deferred);
            assertEquals(0, input.get());
            assertEquals(List.of("b"), objects.toList());
            objects.close();
            assertEquals(1, input.get());

            assertEquals(2, IntStream.of(1).onClose(source::incrementAndGet).transformViaJdkStream(jdk -> {
                jdk.onClose(input::incrementAndGet);
                return java.util.stream.IntStream.of(2).onClose(output::incrementAndGet);
            }, deferred).sum());
            assertEquals(3, LongStream.of(1).onClose(source::incrementAndGet).transformViaJdkStream(jdk -> {
                jdk.onClose(input::incrementAndGet);
                return java.util.stream.LongStream.of(3).onClose(output::incrementAndGet);
            }, deferred).sum());
            assertEquals(4.5, DoubleStream.of(1).onClose(source::incrementAndGet).transformViaJdkStream(jdk -> {
                jdk.onClose(input::incrementAndGet);
                return java.util.stream.DoubleStream.of(4.5).onClose(output::incrementAndGet);
            }, deferred).sum());
            assertEquals(4, source.get());
            assertEquals(4, input.get());
            assertEquals(4, output.get());
        }

        final AtomicInteger input = new AtomicInteger();
        assertEquals(List.of(9), Stream.of(1).sjps(jdk -> {
            assertTrue(jdk.isParallel());
            jdk.onClose(input::incrementAndGet);
            return java.util.stream.Stream.of(9);
        }).toList());
        assertEquals(1, input.get());
    }

    @Test
    void jdkTransferFailuresKeepThePrimaryAndCloseTheTemporaryInput() {
        for (final boolean deferred : new boolean[] { false, true }) {
            final RuntimeException primary = new IllegalStateException("transfer");
            final RuntimeException cleanup = new IllegalArgumentException("input");
            final Runnable failClose = () -> {
                throw cleanup;
            };
            final AtomicInteger source = new AtomicInteger();

            final var failure = assertThrows(IllegalStateException.class, () -> Stream.of("x").onClose(source::incrementAndGet).transformViaJdkStream(jdk -> {
                jdk.onClose(failClose);
                throw primary;
            }, deferred).count());
            assertSame(primary, failure);
            assertArrayEquals(new Throwable[] { cleanup }, failure.getSuppressed());

            final var missing = assertThrows(NullPointerException.class, () -> IntStream.of(1).onClose(source::incrementAndGet).transformViaJdkStream(jdk -> {
                jdk.onClose(failClose);
                return null;
            }, deferred).count());
            assertEquals("transfer returned null", missing.getMessage());
            assertArrayEquals(new Throwable[] { cleanup }, missing.getSuppressed());

            final var linked = LongStream.of(1, 2)
                    .onClose(source::incrementAndGet)
                    .transformViaJdkStream(jdk -> jdk.onClose(failClose).map(v -> v * 2), deferred);
            assertSame(cleanup, assertThrows(IllegalArgumentException.class, linked::sum));
            assertEquals(3, source.get());
        }
    }

    @Test
    void aDeferredJdkTransferCanCloseTheResultBeforePublication() {
        final AtomicInteger source = new AtomicInteger();
        final AtomicInteger input = new AtomicInteger();
        final AtomicInteger output = new AtomicInteger();
        final AtomicReference<DoubleStream> result = new AtomicReference<>();
        result.set(DoubleStream.of(1).onClose(source::incrementAndGet).transformViaJdkStream(jdk -> {
            jdk.onClose(input::incrementAndGet);
            result.get().close();
            return java.util.stream.DoubleStream.of(2).onClose(output::incrementAndGet);
        }, true));

        assertFalse(result.get().iteratorEx().hasNext());
        result.get().close();
        assertEquals(1, source.get());
        assertEquals(1, input.get());
        assertEquals(1, output.get());
    }

    @Test
    void jdkTransfersCloseTheOutputBeforeTheDiscardedInputWithoutSelfSuppression() {
        final IllegalStateException output = new IllegalStateException("output");
        final IllegalArgumentException input = new IllegalArgumentException("input");
        final Stream<Integer> result = Stream.of(1).sjps(jdk -> {
            jdk.onClose(() -> {
                throw input;
            });
            return java.util.stream.Stream.of(2).onClose(() -> {
                throw output;
            });
        });
        assertSame(output, assertThrows(IllegalStateException.class, result::close));
        assertArrayEquals(new Throwable[] { input }, output.getSuppressed());
        result.close();

        assertSame(input, assertThrows(IllegalArgumentException.class, () -> Stream.of(1).sjps(jdk -> {
            jdk.onClose(() -> {
                throw input;
            });
            throw input;
        })));
        assertEquals(0, input.getSuppressed().length);
    }

    @Test
    void derivedJdkResultsAndInactiveTransfersReleaseExactlyOnce() {
        final AtomicInteger released = new AtomicInteger();
        assertEquals(3, Stream.of(1, 2).transformViaJdkStream(jdk -> jdk.onClose(released::incrementAndGet).map(i -> i + 1)).last().get());
        assertEquals(1, released.get());
        assertEquals(4, IntStream.of(4).transformViaJdkStream(jdk -> jdk.onClose(released::incrementAndGet), true).sum());
        assertEquals(2, released.get());

        final AtomicInteger calls = new AtomicInteger();
        final Stream<Integer> unopened = Stream.of(1).onClose(released::incrementAndGet).transformViaJdkStream(jdk -> {
            calls.incrementAndGet();
            return jdk.onClose(released::incrementAndGet);
        }, true);
        unopened.close();
        assertEquals(3, released.get());
        assertEquals(0, calls.get());
    }

    @Test
    void jdkWrappingFailureClosesTheAcquiredInputExactlyOnce() {
        for (final String method : List.of("isParallel", "sequential")) {
            for (int path = 0; path < 5; path++) {
                final var failure = new IllegalStateException(method);
                final var cleanup = new IllegalStateException("close");
                final AtomicInteger closed = new AtomicInteger();
                final var source = jdkStream((proxy, m, args) -> {
                    if (m.getName().equals(method)) {
                        throw failure;
                    }
                    if ("close".equals(m.getName())) {
                        closed.incrementAndGet();
                        throw cleanup;
                    }
                    if ("isParallel".equals(m.getName())) {
                        return true;
                    }
                    throw new AssertionError(m);
                });
                final Executable attempt = switch (path) {
                    case 0 -> () -> Stream.from(source);
                    case 1 -> () -> Stream.of(1).flattMap(x -> source).count();
                    case 2 -> () -> Stream.of(1).transformViaJdkStream(x -> source);
                    case 3 -> () -> Stream.of(1).transformViaJdkStream(x -> source, true).count();
                    default -> () -> Stream.of(1).sjps(x -> source);
                };
                assertSame(failure, assertThrows(IllegalStateException.class, attempt));
                assertEquals(1, closed.get());
                assertArrayEquals(new Throwable[] { cleanup }, failure.getSuppressed());
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static java.util.stream.Stream<Integer> jdkStream(final java.lang.reflect.InvocationHandler handler) {
        return (java.util.stream.Stream<Integer>) Proxy.newProxyInstance(StreamInputLifecycleTest.class.getClassLoader(),
                new Class<?>[] { java.util.stream.Stream.class }, handler);
    }

    @Test
    void failedDeferredPrimitiveWrappingClosesEachSideExactlyOnce() {
        for (final Class<?> type : List.of(java.util.stream.IntStream.class, java.util.stream.LongStream.class, java.util.stream.DoubleStream.class)) {
            final var failure = new IllegalStateException("isParallel");
            final var cleanup = new IllegalStateException("close");
            final var closed = new AtomicInteger();
            final var original = new AtomicInteger();
            final var result = Proxy.newProxyInstance(StreamInputLifecycleTest.class.getClassLoader(), new Class<?>[] { type }, (proxy, method, args) -> {
                if ("isParallel".equals(method.getName())) {
                    throw failure;
                }
                if ("close".equals(method.getName())) {
                    closed.incrementAndGet();
                    throw cleanup;
                }
                throw new AssertionError(method);
            });
            final Executable attempt;
            if (type == java.util.stream.IntStream.class) {
                attempt = () -> IntStream.of(1)
                        .onClose(original::incrementAndGet)
                        .transformViaJdkStream(x -> (java.util.stream.IntStream) result, true)
                        .count();
            } else if (type == java.util.stream.LongStream.class) {
                attempt = () -> LongStream.of(1L)
                        .onClose(original::incrementAndGet)
                        .transformViaJdkStream(x -> (java.util.stream.LongStream) result, true)
                        .count();
            } else {
                attempt = () -> DoubleStream.of(1D)
                        .onClose(original::incrementAndGet)
                        .transformViaJdkStream(x -> (java.util.stream.DoubleStream) result, true)
                        .count();
            }
            assertSame(failure, assertThrows(IllegalStateException.class, attempt));
            assertEquals(1, original.get());
            assertEquals(1, closed.get());
            assertArrayEquals(new Throwable[] { cleanup }, failure.getSuppressed());
        }
    }

    @Test
    void jdkAdaptersReleaseBothThePipelineAndIteratorEvenAfterPartialTraversal() throws Exception {
        for (final boolean parallel : new boolean[] { false, true }) {
            for (final int consumed : new int[] { 0, 1, 3 }) {
                final AtomicInteger closed = new AtomicInteger();
                final var source = java.util.stream.Stream.of(1, 2, 3).onClose(closed::incrementAndGet);
                final var ints = java.util.stream.IntStream.of(1, 2, 3).onClose(closed::incrementAndGet);
                final var longs = java.util.stream.LongStream.of(1, 2, 3).onClose(closed::incrementAndGet);
                final var doubles = java.util.stream.DoubleStream.of(1, 2, 3).onClose(closed::incrementAndGet);
                final var objectStream = Stream.from(parallel ? source.parallel() : source);
                final var intStream = IntStream.from(parallel ? ints.parallel() : ints);
                final var longStream = LongStream.from(parallel ? longs.parallel() : longs);
                final var doubleStream = DoubleStream.from(parallel ? doubles.parallel() : doubles);
                final var cursors = List.of(objectStream.iteratorEx(), intStream.iteratorEx(), longStream.iteratorEx(), doubleStream.iteratorEx());
                for (final IteratorEx<?> cursor : cursors) {
                    for (int i = 0; i < consumed; i++) {
                        assertTrue(cursor.hasNext());
                        cursor.next();
                    }
                    if (consumed == 3) {
                        assertFalse(cursor.hasNext());
                    }
                }
                assertEquals(0, closed.get());
                for (final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> stream : List.of(objectStream, intStream, longStream, doubleStream)) {
                    assertEquals(parallel, stream.isParallel());
                    stream.close();
                    stream.close();
                }
                assertEquals(4, closed.get());
                for (final IteratorEx<?> cursor : cursors) {
                    assertDetached(cursor, 3);
                    assertFalse(cursor.hasNext());
                    assertThrows(NoSuchElementException.class, cursor::next);
                    assertEquals(0, cursor.count());
                }
            }
        }
    }

    @Test
    void deferredJdkSkipsRetainTheirDistancesAcrossOverflowAndFailure() {
        final var distances = new java.util.ArrayList<Long>();
        final var failure = new IllegalStateException("skip");
        final AtomicInteger closed = new AtomicInteger();
        final var source = jdkStream((proxy, method, args) -> switch (method.getName()) {
            case "isParallel" -> false;
            case "skip" -> {
                distances.add((Long) args[0]);
                if (distances.size() == 1) {
                    throw failure;
                }
                yield proxy;
            }
            case "close" -> closed.incrementAndGet();
            case "iterator" -> List.of(42).iterator();
            default -> throw new AssertionError(method);
        });
        try (var stream = Stream.from(source)) {
            final var cursor = stream.iteratorEx();
            cursor.advance(Long.MAX_VALUE - 1);
            cursor.advance(1);
            assertTrue(distances.isEmpty());
            assertSame(failure, assertThrows(IllegalStateException.class, () -> cursor.advance(2)));
            cursor.advance(2);
            assertEquals(42, cursor.next());
            assertFalse(cursor.hasNext());
            assertEquals(List.of(Long.MAX_VALUE, Long.MAX_VALUE, 2L), distances);
        }
        assertEquals(1, closed.get());
    }

    @Test
    void aJdkSkipCallbackCanCloseTheAdapterWithoutInstallingItsResult() throws Exception {
        final var owner = new AtomicReference<Stream<Integer>>();
        final var calls = new AtomicInteger();
        final var source = jdkStream((proxy, method, args) -> switch (method.getName()) {
            case "isParallel" -> false;
            case "skip" -> {
                owner.get().close();
                yield proxy;
            }
            case "close" -> calls.incrementAndGet();
            default -> throw new AssertionError(method);
        });
        try (var stream = Stream.from(source)) {
            owner.set(stream);
            final var cursor = stream.iteratorEx();
            cursor.advance(3);
            assertFalse(cursor.hasNext());
            assertDetached(cursor, 3);
        }
        assertEquals(1, calls.get());
    }

    @Test
    void closingTheJdkAdapterWhileObtainingItsIteratorDiscardsTheLateResult() throws Exception {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch released = new CountDownLatch(1);
        final var source = jdkStream((proxy, method, args) -> switch (method.getName()) {
            case "isParallel" -> false;
            case "iterator" -> {
                entered.countDown();
                assertTrue(released.await(10, TimeUnit.SECONDS));
                yield List.of(1).iterator();
            }
            case "close" -> {
                released.countDown();
                yield null;
            }
            default -> throw new AssertionError(method);
        });
        try (var stream = Stream.from(source)) {
            final var cursor = stream.iteratorEx();
            final var pending = CompletableFuture.supplyAsync(cursor::hasNext);
            try {
                assertTrue(entered.await(10, TimeUnit.SECONDS));
                stream.close();
                assertFalse(pending.get(10, TimeUnit.SECONDS));
                assertFalse(cursor.hasNext());
                assertDetached(cursor, 3);
            } finally {
                released.countDown();
            }
        }
    }

    @Test
    void callbackClosingTheStreamCannotInstallAReadAheadBlock() throws Exception {
        final AtomicReference<CharStream> owner = new AtomicReference<>();
        final AtomicInteger reads = new AtomicInteger();
        final var input = new StringReader("abc") {
            @Override
            public int read(final char[] destination) throws IOException {
                reads.incrementAndGet();
                final int result = super.read(destination);
                owner.get().close();
                return result;
            }
        };
        owner.set(CharStream.of(input, true));
        final var iter = owner.get().iteratorEx();
        assertFalse(iter.hasNext());
        assertArrayEquals(new char[0], iter.toArray());
        assertEquals(1, reads.get());
        assertDetached(iter, 3);
    }

    @Test
    void recursiveReadIsRejectedWithoutLosingThePendingBlock() {
        final AtomicReference<CharIteratorEx> iter = new AtomicReference<>();
        final AtomicInteger callbacks = new AtomicInteger();
        final var reader = new StringReader("abc") {
            @Override
            public int read(final char[] destination) throws IOException {
                if (callbacks.getAndIncrement() == 0) {
                    assertThrows(IllegalStateException.class, iter.get()::hasNext);
                }
                return super.read(destination);
            }
        };
        try (var chars = CharStream.of(reader, true)) {
            iter.set(chars.iteratorEx());
            assertArrayEquals(new char[] { 'a', 'b', 'c' }, iter.get().toArray());
            assertFalse(iter.get().hasNext());
            assertEquals(2, callbacks.get());
        }
    }

    @Test
    void concurrentCloseUnblocksTheReaderAndDropsItsLateResult() throws Exception {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger closed = new AtomicInteger();
        final var input = new ByteArrayInputStream(new byte[] { 3 }) {
            @Override
            public int read(final byte[] destination) throws IOException {
                entered.countDown();
                try {
                    assertTrue(release.await(10, TimeUnit.SECONDS));
                } catch (final InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IOException(ex);
                }
                return super.read(destination);
            }

            @Override
            public void close() {
                closed.incrementAndGet();
                release.countDown();
            }
        };
        try (var bytes = ByteStream.of(input, true)) {
            final var iter = bytes.iteratorEx();
            final var pending = CompletableFuture.supplyAsync(iter::hasNext);
            try {
                assertTrue(entered.await(10, TimeUnit.SECONDS));
                bytes.close();
                assertFalse(pending.get(10, TimeUnit.SECONDS));
            } finally {
                release.countDown();
            }
            assertEquals(1, closed.get());
            assertDetached(iter, 3);
        }
    }

    @Test
    void failedRefillResumesOnlyTheUnfinishedStepOrSplitPrefix() {
        final IOException failure = new IOException("refill");
        final Supplier<InputStream> input = () -> new ByteArrayInputStream(new byte[] { 0, 1, 2, 3, 4, 5, 6, 7, 8 }) {
            private int attempts;

            @Override
            public int read(final byte[] destination) throws IOException {
                if (++attempts == 2) {
                    throw failure;
                }
                return super.read(destination, 0, 2);
            }
        };
        try (var bytes = ByteStream.of(input.get(), true).step(4)) {
            final var iter = bytes.iteratorEx();
            assertEquals(0, iter.nextByte());
            assertSame(failure, assertThrows(UncheckedIOException.class, iter::nextByte).getCause());
            assertArrayEquals(new byte[] { 4, 8 }, iter.toArray());
            assertFalse(iter.hasNext());
        }

        try (var parts = ByteStream.of(input.get(), true).boxed().splitAt(4)) {
            final var iter = parts.iteratorEx();
            assertSame(failure, assertThrows(UncheckedIOException.class, () -> iter.advance(1)).getCause());
            iter.advance(1);
            assertArrayEquals(new Object[] { (byte) 4, (byte) 5, (byte) 6, (byte) 7, (byte) 8 }, iter.next().toArray());
        }

        final var reader = new StringReader("abcdefghi") {
            private int attempts;

            @Override
            public int read(final char[] destination) throws IOException {
                if (++attempts == 2 || attempts == 3) {
                    throw failure;
                }
                return super.read(destination, 0, 2);
            }
        };
        try (var chars = CharStream.of(reader, true).asIntStream().boxed().step(4)) {
            final var iter = chars.iteratorEx();
            assertEquals((int) 'a', iter.next());
            assertSame(failure, assertThrows(UncheckedIOException.class, iter::hasNext).getCause());
            assertSame(failure, assertThrows(UncheckedIOException.class, iter::hasNext).getCause());
            assertEquals(List.of((int) 'e', (int) 'i'), iter.toList());
        }
    }

    @Test
    void failedReadCanBeRetriedWithoutDiscardingTheFollowingBlock() {
        final IOException failure = new IOException("read");
        final AtomicInteger attempts = new AtomicInteger();
        final var input = new ByteArrayInputStream(new byte[] { 1, 2, 3 }) {
            @Override
            public int read(final byte[] destination) throws IOException {
                if (attempts.incrementAndGet() == 2) {
                    throw failure;
                }
                return super.read(destination, 0, 1);
            }
        };
        try (var bytes = ByteStream.of(input, false)) {
            final var iter = bytes.iteratorEx();
            assertEquals(1, iter.nextByte());
            assertSame(failure, assertThrows(UncheckedIOException.class, iter::hasNext).getCause());
            assertArrayEquals(new byte[] { 2, 3 }, iter.toArray());
            assertFalse(iter.hasNext());
            assertEquals(5, attempts.get());
        }
    }

    @Test
    void failedCloseDetachesBeforeCallbackAndRemainsIdempotent() throws Exception {
        final IOException failure = new IOException("close");
        final AtomicInteger attempts = new AtomicInteger();
        final var input = new ByteArrayInputStream(new byte[] { 1, 2 }) {
            @Override
            public void close() throws IOException {
                attempts.incrementAndGet();
                throw failure;
            }
        };
        final var bytes = ByteStream.of(input, true);
        final var iter = bytes.iteratorEx();
        assertEquals(1, iter.nextByte());
        assertSame(failure, assertThrows(UncheckedIOException.class, bytes::close).getCause());
        assertDetached(iter, 3);
        assertFalse(iter.hasNext());
        bytes.close();
        assertEquals(1, attempts.get());
    }
}
