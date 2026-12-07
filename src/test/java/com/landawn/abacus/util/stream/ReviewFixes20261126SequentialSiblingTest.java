package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.PrimitiveIterator;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collector;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.ShortIterator;

/**
 * Ports of the Int-only regression tests {@code ArrayIntStreamTest.testWave7Fixes_distinctOnEachDropWhileAppendIfEmptyCycledAndGroupToNullContainer},
 * {@code IteratorIntStreamTest.testWave7Fixes_dropWhileNoPrefetchFlatMapArrayCloseDistinctCloseIfEmptyLatchAndGroupTo},
 * {@code AbstractIntStreamTest.testWave6DelayRotatedMapMultiFlatMapArrayAndSetOps} and
 * {@code IntIteratorExTest.testWave7Fixes_fromPrimitiveIteratorCustomIteratorExAndArrayRelease} to the sequential Long, Float,
 * Double, Short, Char and Byte streams and iterators, so the fixes applied to all primitive types stay pinned for each one.
 */
public class ReviewFixes20261126SequentialSiblingTest extends TestBase {

    private static final Duration TIMEOUT = Duration.ofSeconds(20);

    // ---------------------------------------------------------------------------------------------------------------
    // Array{Type}Stream (port of ArrayIntStreamTest wave-7 fixes)
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testArrayLongStreamDistinctKeepsZeroMinAndMaxValues() throws Exception {
        // primitive distinct set handles 0, MIN_VALUE, MAX_VALUE and duplicates
        assertArrayEquals(new long[] { 0, Long.MIN_VALUE, Long.MAX_VALUE, 1, -1 },
                LongStream.of(0, 0, Long.MIN_VALUE, Long.MAX_VALUE, 0, 1, -1, Long.MIN_VALUE, 1).distinct().toArray());
    }

    @Test
    public void testArrayFloatStreamDistinctKeepsSignedZerosAndCollapsesNaNs() throws Exception {
        // float distinct preserves -0.0f vs +0.0f, collapses distinct NaN bit patterns and keeps the extreme values
        final float[] distinct = FloatStream.of(0.0f, -0.0f, 0.0f, Float.NaN, Float.intBitsToFloat(0x7fc00001), -0.0f).distinct().toArray();
        assertEquals(3, distinct.length);
        assertEquals(0, Float.floatToRawIntBits(distinct[0]));
        assertEquals(Float.floatToRawIntBits(-0.0f), Float.floatToRawIntBits(distinct[1]));
        assertTrue(Float.isNaN(distinct[2]));

        assertArrayEquals(new float[] { Float.MAX_VALUE, -Float.MAX_VALUE, Float.NEGATIVE_INFINITY, Float.MIN_VALUE },
                FloatStream.of(Float.MAX_VALUE, -Float.MAX_VALUE, Float.MAX_VALUE, Float.NEGATIVE_INFINITY, Float.MIN_VALUE, Float.NEGATIVE_INFINITY)
                        .distinct()
                        .toArray());
    }

    @Test
    public void testArrayDoubleStreamDistinctKeepsExtremeValues() throws Exception {
        // primitive distinct set handles 0, the extreme values and duplicates (signed zeros / NaNs are pinned by ArrayIntStreamTest)
        assertArrayEquals(new double[] { 0, -Double.MAX_VALUE, Double.MAX_VALUE, Double.MIN_VALUE, Double.POSITIVE_INFINITY },
                DoubleStream.of(0, 0, -Double.MAX_VALUE, Double.MAX_VALUE, 0, Double.MIN_VALUE, Double.POSITIVE_INFINITY, -Double.MAX_VALUE, Double.MIN_VALUE)
                        .distinct()
                        .toArray());
    }

    @Test
    public void testArrayShortStreamDistinctKeepsZeroMinAndMaxValues() throws Exception {
        // primitive distinct set handles 0, MIN_VALUE, MAX_VALUE and duplicates
        assertArrayEquals(new short[] { 0, Short.MIN_VALUE, Short.MAX_VALUE, 1, -1 },
                ShortStream.of((short) 0, (short) 0, Short.MIN_VALUE, Short.MAX_VALUE, (short) 0, (short) 1, (short) -1, Short.MIN_VALUE, (short) 1)
                        .distinct()
                        .toArray());
    }

    @Test
    public void testArrayCharStreamDistinctKeepsMinAndMaxValues() throws Exception {
        // primitive distinct set handles MIN_VALUE ('\0'), MAX_VALUE and duplicates
        assertArrayEquals(new char[] { Character.MIN_VALUE, Character.MAX_VALUE, 'a', 'b' },
                CharStream.of(Character.MIN_VALUE, Character.MIN_VALUE, Character.MAX_VALUE, 'a', Character.MIN_VALUE, Character.MAX_VALUE, 'a', 'b')
                        .distinct()
                        .toArray());
    }

    @Test
    public void testArrayByteStreamDistinctKeepsZeroMinAndMaxValues() throws Exception {
        // primitive distinct set handles 0, MIN_VALUE, MAX_VALUE and duplicates
        assertArrayEquals(new byte[] { 0, Byte.MIN_VALUE, Byte.MAX_VALUE, 1, -1 },
                ByteStream.of((byte) 0, (byte) 0, Byte.MIN_VALUE, Byte.MAX_VALUE, (byte) 0, (byte) 1, (byte) -1, Byte.MIN_VALUE, (byte) 1)
                        .distinct()
                        .toArray());
    }

    @Test
    public void testArrayLongStreamOnEachAdvancesPastFailingElement() throws Exception {
        // onEach advances past the element whose action failed
        final LongIterator iter = LongStream.of(10L, 20L, 30L).onEach(x -> {
            if (x == 10) {
                throw new IllegalStateException("boom");
            }
        }).iterator();
        assertThrows(IllegalStateException.class, iter::nextLong);
        assertEquals(20L, iter.nextLong());
        assertEquals(30L, iter.nextLong());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testArrayFloatStreamOnEachAdvancesPastFailingElement() throws Exception {
        // onEach advances past the element whose action failed
        final FloatIterator iter = FloatStream.of(10f, 20f, 30f).onEach(x -> {
            if (x == 10) {
                throw new IllegalStateException("boom");
            }
        }).iterator();
        assertThrows(IllegalStateException.class, iter::nextFloat);
        assertEquals(20f, iter.nextFloat());
        assertEquals(30f, iter.nextFloat());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testArrayDoubleStreamOnEachAdvancesPastFailingElement() throws Exception {
        // onEach advances past the element whose action failed
        final DoubleIterator iter = DoubleStream.of(10d, 20d, 30d).onEach(x -> {
            if (x == 10) {
                throw new IllegalStateException("boom");
            }
        }).iterator();
        assertThrows(IllegalStateException.class, iter::nextDouble);
        assertEquals(20d, iter.nextDouble());
        assertEquals(30d, iter.nextDouble());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testArrayShortStreamOnEachAdvancesPastFailingElement() throws Exception {
        // onEach advances past the element whose action failed
        final ShortIterator iter = ShortStream.of((short) 10, (short) 20, (short) 30).onEach(x -> {
            if (x == 10) {
                throw new IllegalStateException("boom");
            }
        }).iterator();
        assertThrows(IllegalStateException.class, iter::nextShort);
        assertEquals((short) 20, iter.nextShort());
        assertEquals((short) 30, iter.nextShort());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testArrayCharStreamOnEachAdvancesPastFailingElement() throws Exception {
        // onEach advances past the element whose action failed
        final CharIterator iter = CharStream.of((char) 10, (char) 20, (char) 30).onEach(x -> {
            if (x == 10) {
                throw new IllegalStateException("boom");
            }
        }).iterator();
        assertThrows(IllegalStateException.class, iter::nextChar);
        assertEquals((char) 20, iter.nextChar());
        assertEquals((char) 30, iter.nextChar());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testArrayByteStreamOnEachAdvancesPastFailingElement() throws Exception {
        // onEach advances past the element whose action failed
        final ByteIterator iter = ByteStream.of((byte) 10, (byte) 20, (byte) 30).onEach(x -> {
            if (x == 10) {
                throw new IllegalStateException("boom");
            }
        }).iterator();
        assertThrows(IllegalStateException.class, iter::nextByte);
        assertEquals((byte) 20, iter.nextByte());
        assertEquals((byte) 30, iter.nextByte());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testArrayLongStreamDropWhileCountToArrayAndToList() throws Exception {
        // dropWhile bulk count / toArray / toLongList
        assertEquals(3L, LongStream.of(1L, 2L, 3L, 4L, 5L).dropWhile(x -> x < 3).count());
        assertArrayEquals(new long[] { 3, 4, 5 }, LongStream.of(1L, 2L, 3L, 4L, 5L).dropWhile(x -> x < 3).toArray());
        assertArrayEquals(new long[] { 3, 4, 5 }, LongStream.of(1L, 2L, 3L, 4L, 5L).dropWhile(x -> x < 3).toLongList().toArray());
    }

    @Test
    public void testArrayFloatStreamDropWhileCountToArrayAndToList() throws Exception {
        // dropWhile bulk count / toArray / toFloatList
        assertEquals(3L, FloatStream.of(1f, 2f, 3f, 4f, 5f).dropWhile(x -> x < 3).count());
        assertArrayEquals(new float[] { 3, 4, 5 }, FloatStream.of(1f, 2f, 3f, 4f, 5f).dropWhile(x -> x < 3).toArray());
        assertArrayEquals(new float[] { 3, 4, 5 }, FloatStream.of(1f, 2f, 3f, 4f, 5f).dropWhile(x -> x < 3).toFloatList().toArray());
    }

    @Test
    public void testArrayDoubleStreamDropWhileCountToArrayAndToList() throws Exception {
        // dropWhile bulk count / toArray / toDoubleList
        assertEquals(3L, DoubleStream.of(1d, 2d, 3d, 4d, 5d).dropWhile(x -> x < 3).count());
        assertArrayEquals(new double[] { 3, 4, 5 }, DoubleStream.of(1d, 2d, 3d, 4d, 5d).dropWhile(x -> x < 3).toArray());
        assertArrayEquals(new double[] { 3, 4, 5 }, DoubleStream.of(1d, 2d, 3d, 4d, 5d).dropWhile(x -> x < 3).toDoubleList().toArray());
    }

    @Test
    public void testArrayShortStreamDropWhileCountToArrayAndToList() throws Exception {
        // dropWhile bulk count / toArray / toShortList
        assertEquals(3L, ShortStream.of((short) 1, (short) 2, (short) 3, (short) 4, (short) 5).dropWhile(x -> x < 3).count());
        assertArrayEquals(new short[] { 3, 4, 5 }, ShortStream.of((short) 1, (short) 2, (short) 3, (short) 4, (short) 5).dropWhile(x -> x < 3).toArray());
        assertArrayEquals(new short[] { 3, 4, 5 },
                ShortStream.of((short) 1, (short) 2, (short) 3, (short) 4, (short) 5).dropWhile(x -> x < 3).toShortList().toArray());
    }

    @Test
    public void testArrayCharStreamDropWhileCountToArrayAndToList() throws Exception {
        // dropWhile bulk count / toArray / toCharList
        assertEquals(3L, CharStream.of((char) 1, (char) 2, (char) 3, (char) 4, (char) 5).dropWhile(x -> x < 3).count());
        assertArrayEquals(new char[] { 3, 4, 5 }, CharStream.of((char) 1, (char) 2, (char) 3, (char) 4, (char) 5).dropWhile(x -> x < 3).toArray());
        assertArrayEquals(new char[] { 3, 4, 5 }, CharStream.of((char) 1, (char) 2, (char) 3, (char) 4, (char) 5).dropWhile(x -> x < 3).toCharList().toArray());
    }

    @Test
    public void testArrayByteStreamDropWhileCountToArrayAndToList() throws Exception {
        // dropWhile bulk count / toArray / toByteList
        assertEquals(3L, ByteStream.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5).dropWhile(x -> x < 3).count());
        assertArrayEquals(new byte[] { 3, 4, 5 }, ByteStream.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5).dropWhile(x -> x < 3).toArray());
        assertArrayEquals(new byte[] { 3, 4, 5 }, ByteStream.of((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5).dropWhile(x -> x < 3).toByteList().toArray());
    }

    @Test
    public void testArrayLongStreamAppendIfEmptySkipsCycledFallbackInConstantTime() throws Exception {
        // appendIfEmpty supports failure-atomic advance: O(1) skip over a huge cycled fallback
        assertTimeoutPreemptively(TIMEOUT, () -> assertArrayEquals(new long[] { 2 },
                LongStream.empty().appendIfEmpty(() -> LongStream.of(1L, 2L, 3L).cycled()).skip(1_000_000_000L).limit(1).toArray()));
    }

    @Test
    public void testArrayFloatStreamAppendIfEmptySkipsCycledFallbackInConstantTime() throws Exception {
        // appendIfEmpty supports failure-atomic advance: O(1) skip over a huge cycled fallback
        assertTimeoutPreemptively(TIMEOUT, () -> assertArrayEquals(new float[] { 2 },
                FloatStream.empty().appendIfEmpty(() -> FloatStream.of(1f, 2f, 3f).cycled()).skip(1_000_000_000L).limit(1).toArray()));
    }

    @Test
    public void testArrayDoubleStreamAppendIfEmptySkipsCycledFallbackInConstantTime() throws Exception {
        // appendIfEmpty supports failure-atomic advance: O(1) skip over a huge cycled fallback
        assertTimeoutPreemptively(TIMEOUT, () -> assertArrayEquals(new double[] { 2 },
                DoubleStream.empty().appendIfEmpty(() -> DoubleStream.of(1d, 2d, 3d).cycled()).skip(1_000_000_000L).limit(1).toArray()));
    }

    @Test
    public void testArrayShortStreamAppendIfEmptySkipsCycledFallbackInConstantTime() throws Exception {
        // appendIfEmpty supports failure-atomic advance: O(1) skip over a huge cycled fallback
        assertTimeoutPreemptively(TIMEOUT, () -> assertArrayEquals(new short[] { 2 },
                ShortStream.empty().appendIfEmpty(() -> ShortStream.of((short) 1, (short) 2, (short) 3).cycled()).skip(1_000_000_000L).limit(1).toArray()));
    }

    @Test
    public void testArrayCharStreamAppendIfEmptySkipsCycledFallbackInConstantTime() throws Exception {
        // appendIfEmpty supports failure-atomic advance: O(1) skip over a huge cycled fallback
        assertTimeoutPreemptively(TIMEOUT, () -> assertArrayEquals(new char[] { 2 },
                CharStream.empty().appendIfEmpty(() -> CharStream.of((char) 1, (char) 2, (char) 3).cycled()).skip(1_000_000_000L).limit(1).toArray()));
    }

    @Test
    public void testArrayByteStreamAppendIfEmptySkipsCycledFallbackInConstantTime() throws Exception {
        // appendIfEmpty supports failure-atomic advance: O(1) skip over a huge cycled fallback
        assertTimeoutPreemptively(TIMEOUT, () -> assertArrayEquals(new byte[] { 2 },
                ByteStream.empty().appendIfEmpty(() -> ByteStream.of((byte) 1, (byte) 2, (byte) 3).cycled()).skip(1_000_000_000L).limit(1).toArray()));
    }

    @Test
    public void testArrayLongStreamAppendIfEmptySelfReturnThrows() throws Exception {
        // appendIfEmpty supplier returning the stream itself throws IllegalStateException instead of StackOverflowError
        final LongStream[] selfRef = new LongStream[1];
        selfRef[0] = LongStream.empty().appendIfEmpty(() -> selfRef[0]);
        assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(IllegalStateException.class, () -> selfRef[0].count()));
    }

    @Test
    public void testArrayFloatStreamAppendIfEmptySelfReturnThrows() throws Exception {
        // appendIfEmpty supplier returning the stream itself throws IllegalStateException instead of StackOverflowError
        final FloatStream[] selfRef = new FloatStream[1];
        selfRef[0] = FloatStream.empty().appendIfEmpty(() -> selfRef[0]);
        assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(IllegalStateException.class, () -> selfRef[0].count()));
    }

    @Test
    public void testArrayDoubleStreamAppendIfEmptySelfReturnThrows() throws Exception {
        // appendIfEmpty supplier returning the stream itself throws IllegalStateException instead of StackOverflowError
        final DoubleStream[] selfRef = new DoubleStream[1];
        selfRef[0] = DoubleStream.empty().appendIfEmpty(() -> selfRef[0]);
        assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(IllegalStateException.class, () -> selfRef[0].count()));
    }

    @Test
    public void testArrayShortStreamAppendIfEmptySelfReturnThrows() throws Exception {
        // appendIfEmpty supplier returning the stream itself throws IllegalStateException instead of StackOverflowError
        final ShortStream[] selfRef = new ShortStream[1];
        selfRef[0] = ShortStream.empty().appendIfEmpty(() -> selfRef[0]);
        assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(IllegalStateException.class, () -> selfRef[0].count()));
    }

    @Test
    public void testArrayCharStreamAppendIfEmptySelfReturnThrows() throws Exception {
        // appendIfEmpty supplier returning the stream itself throws IllegalStateException instead of StackOverflowError
        final CharStream[] selfRef = new CharStream[1];
        selfRef[0] = CharStream.empty().appendIfEmpty(() -> selfRef[0]);
        assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(IllegalStateException.class, () -> selfRef[0].count()));
    }

    @Test
    public void testArrayByteStreamAppendIfEmptySelfReturnThrows() throws Exception {
        // appendIfEmpty supplier returning the stream itself throws IllegalStateException instead of StackOverflowError
        final ByteStream[] selfRef = new ByteStream[1];
        selfRef[0] = ByteStream.empty().appendIfEmpty(() -> selfRef[0]);
        assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(IllegalStateException.class, () -> selfRef[0].count()));
    }

    @Test
    public void testArrayLongStreamAppendIfEmptyThrowingCloseHandlerOnRejectedStreamLeavesIteratorEmpty() throws Exception {
        // appendIfEmpty closes the supplied stream when the outer stream was closed by the supplier; the iterator then stays empty
        final LongStream[] outerRef = new LongStream[1];
        outerRef[0] = LongStream.empty().appendIfEmpty(() -> {
            outerRef[0].close();
            return LongStream.of(7L, 8L).onClose(() -> {
                throw new RuntimeException("close boom");
            });
        });
        final LongIterator rejectedIt = outerRef[0].iteratorEx();
        assertThrows(RuntimeException.class, rejectedIt::hasNext);
        assertFalse(rejectedIt.hasNext());
    }

    @Test
    public void testArrayFloatStreamAppendIfEmptyThrowingCloseHandlerOnRejectedStreamLeavesIteratorEmpty() throws Exception {
        // appendIfEmpty closes the supplied stream when the outer stream was closed by the supplier; the iterator then stays empty
        final FloatStream[] outerRef = new FloatStream[1];
        outerRef[0] = FloatStream.empty().appendIfEmpty(() -> {
            outerRef[0].close();
            return FloatStream.of(7f, 8f).onClose(() -> {
                throw new RuntimeException("close boom");
            });
        });
        final FloatIterator rejectedIt = outerRef[0].iteratorEx();
        assertThrows(RuntimeException.class, rejectedIt::hasNext);
        assertFalse(rejectedIt.hasNext());
    }

    @Test
    public void testArrayDoubleStreamAppendIfEmptyThrowingCloseHandlerOnRejectedStreamLeavesIteratorEmpty() throws Exception {
        // appendIfEmpty closes the supplied stream when the outer stream was closed by the supplier; the iterator then stays empty
        final DoubleStream[] outerRef = new DoubleStream[1];
        outerRef[0] = DoubleStream.empty().appendIfEmpty(() -> {
            outerRef[0].close();
            return DoubleStream.of(7d, 8d).onClose(() -> {
                throw new RuntimeException("close boom");
            });
        });
        final DoubleIterator rejectedIt = outerRef[0].iteratorEx();
        assertThrows(RuntimeException.class, rejectedIt::hasNext);
        assertFalse(rejectedIt.hasNext());
    }

    @Test
    public void testArrayShortStreamAppendIfEmptyThrowingCloseHandlerOnRejectedStreamLeavesIteratorEmpty() throws Exception {
        // appendIfEmpty closes the supplied stream when the outer stream was closed by the supplier; the iterator then stays empty
        final ShortStream[] outerRef = new ShortStream[1];
        outerRef[0] = ShortStream.empty().appendIfEmpty(() -> {
            outerRef[0].close();
            return ShortStream.of((short) 7, (short) 8).onClose(() -> {
                throw new RuntimeException("close boom");
            });
        });
        final ShortIterator rejectedIt = outerRef[0].iteratorEx();
        assertThrows(RuntimeException.class, rejectedIt::hasNext);
        assertFalse(rejectedIt.hasNext());
    }

    @Test
    public void testArrayCharStreamAppendIfEmptyThrowingCloseHandlerOnRejectedStreamLeavesIteratorEmpty() throws Exception {
        // appendIfEmpty closes the supplied stream when the outer stream was closed by the supplier; the iterator then stays empty
        final CharStream[] outerRef = new CharStream[1];
        outerRef[0] = CharStream.empty().appendIfEmpty(() -> {
            outerRef[0].close();
            return CharStream.of((char) 7, (char) 8).onClose(() -> {
                throw new RuntimeException("close boom");
            });
        });
        final CharIterator rejectedIt = outerRef[0].iteratorEx();
        assertThrows(RuntimeException.class, rejectedIt::hasNext);
        assertFalse(rejectedIt.hasNext());
    }

    @Test
    public void testArrayByteStreamAppendIfEmptyThrowingCloseHandlerOnRejectedStreamLeavesIteratorEmpty() throws Exception {
        // appendIfEmpty closes the supplied stream when the outer stream was closed by the supplier; the iterator then stays empty
        final ByteStream[] outerRef = new ByteStream[1];
        outerRef[0] = ByteStream.empty().appendIfEmpty(() -> {
            outerRef[0].close();
            return ByteStream.of((byte) 7, (byte) 8).onClose(() -> {
                throw new RuntimeException("close boom");
            });
        });
        final ByteIterator rejectedIt = outerRef[0].iteratorEx();
        assertThrows(RuntimeException.class, rejectedIt::hasNext);
        assertFalse(rejectedIt.hasNext());
    }

    @Test
    public void testArrayLongStreamCycledRoundsToArrayAndToListAfterSkip() throws Exception {
        // cycled(rounds) bulk toArray / toLongList, including after a partial skip
        assertArrayEquals(new long[] { 1, 2, 1, 2, 1, 2 }, LongStream.of(1L, 2L).cycled(3).toArray());
        assertArrayEquals(new long[] { 2, 1, 2, 1, 2 }, LongStream.of(1L, 2L).cycled(3).skip(1).toLongList().toArray());
    }

    @Test
    public void testArrayFloatStreamCycledRoundsToArrayAndToListAfterSkip() throws Exception {
        // cycled(rounds) bulk toArray / toFloatList, including after a partial skip
        assertArrayEquals(new float[] { 1, 2, 1, 2, 1, 2 }, FloatStream.of(1f, 2f).cycled(3).toArray());
        assertArrayEquals(new float[] { 2, 1, 2, 1, 2 }, FloatStream.of(1f, 2f).cycled(3).skip(1).toFloatList().toArray());
    }

    @Test
    public void testArrayDoubleStreamCycledRoundsToArrayAndToListAfterSkip() throws Exception {
        // cycled(rounds) bulk toArray / toDoubleList, including after a partial skip
        assertArrayEquals(new double[] { 1, 2, 1, 2, 1, 2 }, DoubleStream.of(1d, 2d).cycled(3).toArray());
        assertArrayEquals(new double[] { 2, 1, 2, 1, 2 }, DoubleStream.of(1d, 2d).cycled(3).skip(1).toDoubleList().toArray());
    }

    @Test
    public void testArrayShortStreamCycledRoundsToArrayAndToListAfterSkip() throws Exception {
        // cycled(rounds) bulk toArray / toShortList, including after a partial skip
        assertArrayEquals(new short[] { 1, 2, 1, 2, 1, 2 }, ShortStream.of((short) 1, (short) 2).cycled(3).toArray());
        assertArrayEquals(new short[] { 2, 1, 2, 1, 2 }, ShortStream.of((short) 1, (short) 2).cycled(3).skip(1).toShortList().toArray());
    }

    @Test
    public void testArrayCharStreamCycledRoundsToArrayAndToListAfterSkip() throws Exception {
        // cycled(rounds) bulk toArray / toCharList, including after a partial skip
        assertArrayEquals(new char[] { 1, 2, 1, 2, 1, 2 }, CharStream.of((char) 1, (char) 2).cycled(3).toArray());
        assertArrayEquals(new char[] { 2, 1, 2, 1, 2 }, CharStream.of((char) 1, (char) 2).cycled(3).skip(1).toCharList().toArray());
    }

    @Test
    public void testArrayByteStreamCycledRoundsToArrayAndToListAfterSkip() throws Exception {
        // cycled(rounds) bulk toArray / toByteList, including after a partial skip
        assertArrayEquals(new byte[] { 1, 2, 1, 2, 1, 2 }, ByteStream.of((byte) 1, (byte) 2).cycled(3).toArray());
        assertArrayEquals(new byte[] { 2, 1, 2, 1, 2 }, ByteStream.of((byte) 1, (byte) 2).cycled(3).skip(1).toByteList().toArray());
    }

    @Test
    public void testArrayLongStreamGroupToNullContainerSupplierIsCalledPerElement() throws Exception {
        // groupTo with a null-returning collector supplier requests a container per element (matching JDK groupingBy)
        final AtomicInteger supplierCalls = new AtomicInteger();
        final Map<String, String> grouped = LongStream.of(1L, 2L, 3L, 4L).groupTo(v -> "k", Collector.of(() -> {
            supplierCalls.incrementAndGet();
            return null;
        }, (a, v) -> {
        }, (a, b) -> a, a -> "done"), HashMap::new);
        assertEquals(4, supplierCalls.get());
        assertEquals("done", grouped.get("k"));
    }

    @Test
    public void testArrayFloatStreamGroupToNullContainerSupplierIsCalledPerElement() throws Exception {
        // groupTo with a null-returning collector supplier requests a container per element (matching JDK groupingBy)
        final AtomicInteger supplierCalls = new AtomicInteger();
        final Map<String, String> grouped = FloatStream.of(1f, 2f, 3f, 4f).groupTo(v -> "k", Collector.of(() -> {
            supplierCalls.incrementAndGet();
            return null;
        }, (a, v) -> {
        }, (a, b) -> a, a -> "done"), HashMap::new);
        assertEquals(4, supplierCalls.get());
        assertEquals("done", grouped.get("k"));
    }

    @Test
    public void testArrayDoubleStreamGroupToNullContainerSupplierIsCalledPerElement() throws Exception {
        // groupTo with a null-returning collector supplier requests a container per element (matching JDK groupingBy)
        final AtomicInteger supplierCalls = new AtomicInteger();
        final Map<String, String> grouped = DoubleStream.of(1d, 2d, 3d, 4d).groupTo(v -> "k", Collector.of(() -> {
            supplierCalls.incrementAndGet();
            return null;
        }, (a, v) -> {
        }, (a, b) -> a, a -> "done"), HashMap::new);
        assertEquals(4, supplierCalls.get());
        assertEquals("done", grouped.get("k"));
    }

    @Test
    public void testArrayShortStreamGroupToNullContainerSupplierIsCalledPerElement() throws Exception {
        // groupTo with a null-returning collector supplier requests a container per element (matching JDK groupingBy)
        final AtomicInteger supplierCalls = new AtomicInteger();
        final Map<String, String> grouped = ShortStream.of((short) 1, (short) 2, (short) 3, (short) 4).groupTo(v -> "k", Collector.of(() -> {
            supplierCalls.incrementAndGet();
            return null;
        }, (a, v) -> {
        }, (a, b) -> a, a -> "done"), HashMap::new);
        assertEquals(4, supplierCalls.get());
        assertEquals("done", grouped.get("k"));
    }

    @Test
    public void testArrayCharStreamGroupToNullContainerSupplierIsCalledPerElement() throws Exception {
        // groupTo with a null-returning collector supplier requests a container per element (matching JDK groupingBy)
        final AtomicInteger supplierCalls = new AtomicInteger();
        final Map<String, String> grouped = CharStream.of((char) 1, (char) 2, (char) 3, (char) 4).groupTo(v -> "k", Collector.of(() -> {
            supplierCalls.incrementAndGet();
            return null;
        }, (a, v) -> {
        }, (a, b) -> a, a -> "done"), HashMap::new);
        assertEquals(4, supplierCalls.get());
        assertEquals("done", grouped.get("k"));
    }

    @Test
    public void testArrayByteStreamGroupToNullContainerSupplierIsCalledPerElement() throws Exception {
        // groupTo with a null-returning collector supplier requests a container per element (matching JDK groupingBy)
        final AtomicInteger supplierCalls = new AtomicInteger();
        final Map<String, String> grouped = ByteStream.of((byte) 1, (byte) 2, (byte) 3, (byte) 4).groupTo(v -> "k", Collector.of(() -> {
            supplierCalls.incrementAndGet();
            return null;
        }, (a, v) -> {
        }, (a, b) -> a, a -> "done"), HashMap::new);
        assertEquals(4, supplierCalls.get());
        assertEquals("done", grouped.get("k"));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Iterator{Type}Stream (port of IteratorIntStreamTest wave-7 fixes)
    // ---------------------------------------------------------------------------------------------------------------

    private static LongStream iterLongStream(final long... a) {
        final LongStream s = LongStream.of(LongStream.of(a).iterator());
        assertTrue(s instanceof IteratorLongStream);
        return s;
    }

    private static FloatStream iterFloatStream(final float... a) {
        final FloatStream s = FloatStream.of(FloatStream.of(a).iterator());
        assertTrue(s instanceof IteratorFloatStream);
        return s;
    }

    private static DoubleStream iterDoubleStream(final double... a) {
        final DoubleStream s = DoubleStream.of(DoubleStream.of(a).iterator());
        assertTrue(s instanceof IteratorDoubleStream);
        return s;
    }

    private static ShortStream iterShortStream(final short... a) {
        final ShortStream s = ShortStream.of(ShortStream.of(a).iterator());
        assertTrue(s instanceof IteratorShortStream);
        return s;
    }

    private static CharStream iterCharStream(final char... a) {
        final CharStream s = CharStream.of(CharStream.of(a).iterator());
        assertTrue(s instanceof IteratorCharStream);
        return s;
    }

    private static ByteStream iterByteStream(final byte... a) {
        final ByteStream s = ByteStream.of(ByteStream.of(a).iterator());
        assertTrue(s instanceof IteratorByteStream);
        return s;
    }

    @Test
    public void testIteratorLongStreamDropWhileDoesNotPrefetchAfterDropPhase() throws Exception {
        // dropWhile must not pull the next upstream element inside hasNext() once the drop phase completed
        final LongStream a = iterLongStream(1L, 2L, 3L).map(x -> {
            if (x == 3) {
                throw new IllegalStateException("should not pull 3");
            }
            return x;
        }).dropWhile(x -> x == 1);
        assertArrayEquals(new long[] { 20 }, LongStream.zip(a, LongStream.of(10L), (x, y) -> x * y).toArray());
    }

    @Test
    public void testIteratorFloatStreamDropWhileDoesNotPrefetchAfterDropPhase() throws Exception {
        // dropWhile must not pull the next upstream element inside hasNext() once the drop phase completed
        final FloatStream a = iterFloatStream(1f, 2f, 3f).map(x -> {
            if (x == 3) {
                throw new IllegalStateException("should not pull 3");
            }
            return x;
        }).dropWhile(x -> x == 1);
        assertArrayEquals(new float[] { 20 }, FloatStream.zip(a, FloatStream.of(10f), (x, y) -> x * y).toArray());
    }

    @Test
    public void testIteratorDoubleStreamDropWhileDoesNotPrefetchAfterDropPhase() throws Exception {
        // dropWhile must not pull the next upstream element inside hasNext() once the drop phase completed
        final DoubleStream a = iterDoubleStream(1d, 2d, 3d).map(x -> {
            if (x == 3) {
                throw new IllegalStateException("should not pull 3");
            }
            return x;
        }).dropWhile(x -> x == 1);
        assertArrayEquals(new double[] { 20 }, DoubleStream.zip(a, DoubleStream.of(10d), (x, y) -> x * y).toArray());
    }

    @Test
    public void testIteratorShortStreamDropWhileDoesNotPrefetchAfterDropPhase() throws Exception {
        // dropWhile must not pull the next upstream element inside hasNext() once the drop phase completed
        final ShortStream a = iterShortStream((short) 1, (short) 2, (short) 3).map(x -> {
            if (x == 3) {
                throw new IllegalStateException("should not pull 3");
            }
            return x;
        }).dropWhile(x -> x == 1);
        assertArrayEquals(new short[] { 20 }, ShortStream.zip(a, ShortStream.of((short) 10), (x, y) -> (short) (x * y)).toArray());
    }

    @Test
    public void testIteratorCharStreamDropWhileDoesNotPrefetchAfterDropPhase() throws Exception {
        // dropWhile must not pull the next upstream element inside hasNext() once the drop phase completed
        final CharStream a = iterCharStream((char) 1, (char) 2, (char) 3).map(x -> {
            if (x == 3) {
                throw new IllegalStateException("should not pull 3");
            }
            return x;
        }).dropWhile(x -> x == 1);
        assertArrayEquals(new char[] { 20 }, CharStream.zip(a, CharStream.of((char) 10), (x, y) -> (char) (x * y)).toArray());
    }

    @Test
    public void testIteratorByteStreamDropWhileDoesNotPrefetchAfterDropPhase() throws Exception {
        // dropWhile must not pull the next upstream element inside hasNext() once the drop phase completed
        final ByteStream a = iterByteStream((byte) 1, (byte) 2, (byte) 3).map(x -> {
            if (x == 3) {
                throw new IllegalStateException("should not pull 3");
            }
            return x;
        }).dropWhile(x -> x == 1);
        assertArrayEquals(new byte[] { 20 }, ByteStream.zip(a, ByteStream.of((byte) 10), (x, y) -> (byte) (x * y)).toArray());
    }

    @Test
    public void testIteratorLongStreamFlatMapArrayRechecksClosedAfterMapperClosesStream() throws Exception {
        // flatMapArray re-checks closed after mapper.apply() closed the stream
        final LongStream[] ref = new LongStream[1];
        ref[0] = iterLongStream(1L, 2L).flatMapArray(x -> {
            ref[0].close();
            return new long[] { x };
        });
        assertTimeoutPreemptively(TIMEOUT, () -> assertArrayEquals(new long[0], ref[0].toArray()));
    }

    @Test
    public void testIteratorFloatStreamFlatMapArrayRechecksClosedAfterMapperClosesStream() throws Exception {
        // flatMapArray re-checks closed after mapper.apply() closed the stream
        final FloatStream[] ref = new FloatStream[1];
        ref[0] = iterFloatStream(1f, 2f).flatMapArray(x -> {
            ref[0].close();
            return new float[] { x };
        });
        assertTimeoutPreemptively(TIMEOUT, () -> assertArrayEquals(new float[0], ref[0].toArray()));
    }

    @Test
    public void testIteratorDoubleStreamFlatMapArrayRechecksClosedAfterMapperClosesStream() throws Exception {
        // flatMapArray re-checks closed after mapper.apply() closed the stream
        final DoubleStream[] ref = new DoubleStream[1];
        ref[0] = iterDoubleStream(1d, 2d).flatMapArray(x -> {
            ref[0].close();
            return new double[] { x };
        });
        assertTimeoutPreemptively(TIMEOUT, () -> assertArrayEquals(new double[0], ref[0].toArray()));
    }

    @Test
    public void testIteratorShortStreamFlatMapArrayRechecksClosedAfterMapperClosesStream() throws Exception {
        // flatMapArray re-checks closed after mapper.apply() closed the stream
        final ShortStream[] ref = new ShortStream[1];
        ref[0] = iterShortStream((short) 1, (short) 2).flatMapArray(x -> {
            ref[0].close();
            return new short[] { x };
        });
        assertTimeoutPreemptively(TIMEOUT, () -> assertArrayEquals(new short[0], ref[0].toArray()));
    }

    @Test
    public void testIteratorCharStreamFlatMapArrayRechecksClosedAfterMapperClosesStream() throws Exception {
        // flatMapArray re-checks closed after mapper.apply() closed the stream
        final CharStream[] ref = new CharStream[1];
        ref[0] = iterCharStream((char) 1, (char) 2).flatMapArray(x -> {
            ref[0].close();
            return new char[] { x };
        });
        assertTimeoutPreemptively(TIMEOUT, () -> assertArrayEquals(new char[0], ref[0].toArray()));
    }

    @Test
    public void testIteratorByteStreamFlatMapArrayRechecksClosedAfterMapperClosesStream() throws Exception {
        // flatMapArray re-checks closed after mapper.apply() closed the stream
        final ByteStream[] ref = new ByteStream[1];
        ref[0] = iterByteStream((byte) 1, (byte) 2).flatMapArray(x -> {
            ref[0].close();
            return new byte[] { x };
        });
        assertTimeoutPreemptively(TIMEOUT, () -> assertArrayEquals(new byte[0], ref[0].toArray()));
    }

    @Test
    public void testIteratorLongStreamDistinctDoesNotEmitPrefetchedElementAfterClose() throws Exception {
        // distinct() does not emit an element prefetched by hasNext() after close()
        try (LongStream s = iterLongStream(1L, 2L, 3L).distinct()) {
            final LongIteratorEx iter = s.iteratorEx();
            assertTrue(iter.hasNext());
            s.close();
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextLong);
        }
    }

    @Test
    public void testIteratorFloatStreamDistinctDoesNotEmitPrefetchedElementAfterClose() throws Exception {
        // distinct() does not emit an element prefetched by hasNext() after close()
        try (FloatStream s = iterFloatStream(1f, 2f, 3f).distinct()) {
            final FloatIteratorEx iter = s.iteratorEx();
            assertTrue(iter.hasNext());
            s.close();
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextFloat);
        }
    }

    @Test
    public void testIteratorDoubleStreamDistinctDoesNotEmitPrefetchedElementAfterClose() throws Exception {
        // distinct() does not emit an element prefetched by hasNext() after close()
        try (DoubleStream s = iterDoubleStream(1d, 2d, 3d).distinct()) {
            final DoubleIteratorEx iter = s.iteratorEx();
            assertTrue(iter.hasNext());
            s.close();
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextDouble);
        }
    }

    @Test
    public void testIteratorShortStreamDistinctDoesNotEmitPrefetchedElementAfterClose() throws Exception {
        // distinct() does not emit an element prefetched by hasNext() after close()
        try (ShortStream s = iterShortStream((short) 1, (short) 2, (short) 3).distinct()) {
            final ShortIteratorEx iter = s.iteratorEx();
            assertTrue(iter.hasNext());
            s.close();
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextShort);
        }
    }

    @Test
    public void testIteratorCharStreamDistinctDoesNotEmitPrefetchedElementAfterClose() throws Exception {
        // distinct() does not emit an element prefetched by hasNext() after close()
        try (CharStream s = iterCharStream((char) 1, (char) 2, (char) 3).distinct()) {
            final CharIteratorEx iter = s.iteratorEx();
            assertTrue(iter.hasNext());
            s.close();
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextChar);
        }
    }

    @Test
    public void testIteratorByteStreamDistinctDoesNotEmitPrefetchedElementAfterClose() throws Exception {
        // distinct() does not emit an element prefetched by hasNext() after close()
        try (ByteStream s = iterByteStream((byte) 1, (byte) 2, (byte) 3).distinct()) {
            final ByteIteratorEx iter = s.iteratorEx();
            assertTrue(iter.hasNext());
            s.close();
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextByte);
        }
    }

    @Test
    public void testIteratorLongStreamIfEmptyLatchesEmptyState() throws Exception {
        // ifEmpty latches the empty state so a re-pollable source is not polled again after the action ran
        final ArrayDeque<Long> q = new ArrayDeque<>();
        final LongIterator mutableIter = new LongIterator() {
            @Override
            public boolean hasNext() {
                return !q.isEmpty();
            }

            @Override
            public long nextLong() {
                return q.poll();
            }
        };
        final LongStream latched = LongStream.of(mutableIter).ifEmpty(() -> q.add(99L));
        assertArrayEquals(new long[0], latched.toArray());
        assertEquals(1, q.size());
    }

    @Test
    public void testIteratorFloatStreamIfEmptyLatchesEmptyState() throws Exception {
        // ifEmpty latches the empty state so a re-pollable source is not polled again after the action ran
        final ArrayDeque<Float> q = new ArrayDeque<>();
        final FloatIterator mutableIter = new FloatIterator() {
            @Override
            public boolean hasNext() {
                return !q.isEmpty();
            }

            @Override
            public float nextFloat() {
                return q.poll();
            }
        };
        final FloatStream latched = FloatStream.of(mutableIter).ifEmpty(() -> q.add(99f));
        assertArrayEquals(new float[0], latched.toArray());
        assertEquals(1, q.size());
    }

    @Test
    public void testIteratorDoubleStreamIfEmptyLatchesEmptyState() throws Exception {
        // ifEmpty latches the empty state so a re-pollable source is not polled again after the action ran
        final ArrayDeque<Double> q = new ArrayDeque<>();
        final DoubleIterator mutableIter = new DoubleIterator() {
            @Override
            public boolean hasNext() {
                return !q.isEmpty();
            }

            @Override
            public double nextDouble() {
                return q.poll();
            }
        };
        final DoubleStream latched = DoubleStream.of(mutableIter).ifEmpty(() -> q.add(99d));
        assertArrayEquals(new double[0], latched.toArray());
        assertEquals(1, q.size());
    }

    @Test
    public void testIteratorShortStreamIfEmptyLatchesEmptyState() throws Exception {
        // ifEmpty latches the empty state so a re-pollable source is not polled again after the action ran
        final ArrayDeque<Short> q = new ArrayDeque<>();
        final ShortIterator mutableIter = new ShortIterator() {
            @Override
            public boolean hasNext() {
                return !q.isEmpty();
            }

            @Override
            public short nextShort() {
                return q.poll();
            }
        };
        final ShortStream latched = ShortStream.of(mutableIter).ifEmpty(() -> q.add((short) 99));
        assertArrayEquals(new short[0], latched.toArray());
        assertEquals(1, q.size());
    }

    @Test
    public void testIteratorCharStreamIfEmptyLatchesEmptyState() throws Exception {
        // ifEmpty latches the empty state so a re-pollable source is not polled again after the action ran
        final ArrayDeque<Character> q = new ArrayDeque<>();
        final CharIterator mutableIter = new CharIterator() {
            @Override
            public boolean hasNext() {
                return !q.isEmpty();
            }

            @Override
            public char nextChar() {
                return q.poll();
            }
        };
        final CharStream latched = CharStream.of(mutableIter).ifEmpty(() -> q.add((char) 99));
        assertArrayEquals(new char[0], latched.toArray());
        assertEquals(1, q.size());
    }

    @Test
    public void testIteratorByteStreamIfEmptyLatchesEmptyState() throws Exception {
        // ifEmpty latches the empty state so a re-pollable source is not polled again after the action ran
        final ArrayDeque<Byte> q = new ArrayDeque<>();
        final ByteIterator mutableIter = new ByteIterator() {
            @Override
            public boolean hasNext() {
                return !q.isEmpty();
            }

            @Override
            public byte nextByte() {
                return q.poll();
            }
        };
        final ByteStream latched = ByteStream.of(mutableIter).ifEmpty(() -> q.add((byte) 99));
        assertArrayEquals(new byte[0], latched.toArray());
        assertEquals(1, q.size());
    }

    @Test
    public void testIteratorLongStreamAppendIfEmptySelfReturnThrows() throws Exception {
        // appendIfEmpty supplier returning the stream itself throws IllegalStateException instead of StackOverflowError
        final LongStream[] selfRef = new LongStream[1];
        selfRef[0] = iterLongStream().appendIfEmpty(() -> selfRef[0]);
        assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(IllegalStateException.class, () -> selfRef[0].toArray()));
    }

    @Test
    public void testIteratorFloatStreamAppendIfEmptySelfReturnThrows() throws Exception {
        // appendIfEmpty supplier returning the stream itself throws IllegalStateException instead of StackOverflowError
        final FloatStream[] selfRef = new FloatStream[1];
        selfRef[0] = iterFloatStream().appendIfEmpty(() -> selfRef[0]);
        assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(IllegalStateException.class, () -> selfRef[0].toArray()));
    }

    @Test
    public void testIteratorDoubleStreamAppendIfEmptySelfReturnThrows() throws Exception {
        // appendIfEmpty supplier returning the stream itself throws IllegalStateException instead of StackOverflowError
        final DoubleStream[] selfRef = new DoubleStream[1];
        selfRef[0] = iterDoubleStream().appendIfEmpty(() -> selfRef[0]);
        assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(IllegalStateException.class, () -> selfRef[0].toArray()));
    }

    @Test
    public void testIteratorShortStreamAppendIfEmptySelfReturnThrows() throws Exception {
        // appendIfEmpty supplier returning the stream itself throws IllegalStateException instead of StackOverflowError
        final ShortStream[] selfRef = new ShortStream[1];
        selfRef[0] = iterShortStream().appendIfEmpty(() -> selfRef[0]);
        assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(IllegalStateException.class, () -> selfRef[0].toArray()));
    }

    @Test
    public void testIteratorCharStreamAppendIfEmptySelfReturnThrows() throws Exception {
        // appendIfEmpty supplier returning the stream itself throws IllegalStateException instead of StackOverflowError
        final CharStream[] selfRef = new CharStream[1];
        selfRef[0] = iterCharStream().appendIfEmpty(() -> selfRef[0]);
        assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(IllegalStateException.class, () -> selfRef[0].toArray()));
    }

    @Test
    public void testIteratorByteStreamAppendIfEmptySelfReturnThrows() throws Exception {
        // appendIfEmpty supplier returning the stream itself throws IllegalStateException instead of StackOverflowError
        final ByteStream[] selfRef = new ByteStream[1];
        selfRef[0] = iterByteStream().appendIfEmpty(() -> selfRef[0]);
        assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(IllegalStateException.class, () -> selfRef[0].toArray()));
    }

    @Test
    public void testIteratorLongStreamGroupToResolvesFinisherBeforeTraversal() throws Exception {
        // groupTo resolves downstream.finisher() before traversing any element
        final AtomicInteger keyMapperCalls = new AtomicInteger();
        assertThrows(IllegalStateException.class, () -> iterLongStream(1L, 2L, 3L).groupTo(v -> {
            keyMapperCalls.incrementAndGet();
            return v;
        }, new Collector<Long, Object, Object>() {
            @Override
            public Supplier<Object> supplier() {
                return Object::new;
            }

            @Override
            public BiConsumer<Object, Long> accumulator() {
                return (c, v) -> {
                };
            }

            @Override
            public BinaryOperator<Object> combiner() {
                return (c1, c2) -> c1;
            }

            @Override
            public Function<Object, Object> finisher() {
                throw new IllegalStateException("finisher failed");
            }

            @Override
            public Set<Characteristics> characteristics() {
                return Collections.emptySet();
            }
        }, HashMap::new));
        assertEquals(0, keyMapperCalls.get());
    }

    @Test
    public void testIteratorFloatStreamGroupToResolvesFinisherBeforeTraversal() throws Exception {
        // groupTo resolves downstream.finisher() before traversing any element
        final AtomicInteger keyMapperCalls = new AtomicInteger();
        assertThrows(IllegalStateException.class, () -> iterFloatStream(1f, 2f, 3f).groupTo(v -> {
            keyMapperCalls.incrementAndGet();
            return v;
        }, new Collector<Float, Object, Object>() {
            @Override
            public Supplier<Object> supplier() {
                return Object::new;
            }

            @Override
            public BiConsumer<Object, Float> accumulator() {
                return (c, v) -> {
                };
            }

            @Override
            public BinaryOperator<Object> combiner() {
                return (c1, c2) -> c1;
            }

            @Override
            public Function<Object, Object> finisher() {
                throw new IllegalStateException("finisher failed");
            }

            @Override
            public Set<Characteristics> characteristics() {
                return Collections.emptySet();
            }
        }, HashMap::new));
        assertEquals(0, keyMapperCalls.get());
    }

    @Test
    public void testIteratorDoubleStreamGroupToResolvesFinisherBeforeTraversal() throws Exception {
        // groupTo resolves downstream.finisher() before traversing any element
        final AtomicInteger keyMapperCalls = new AtomicInteger();
        assertThrows(IllegalStateException.class, () -> iterDoubleStream(1d, 2d, 3d).groupTo(v -> {
            keyMapperCalls.incrementAndGet();
            return v;
        }, new Collector<Double, Object, Object>() {
            @Override
            public Supplier<Object> supplier() {
                return Object::new;
            }

            @Override
            public BiConsumer<Object, Double> accumulator() {
                return (c, v) -> {
                };
            }

            @Override
            public BinaryOperator<Object> combiner() {
                return (c1, c2) -> c1;
            }

            @Override
            public Function<Object, Object> finisher() {
                throw new IllegalStateException("finisher failed");
            }

            @Override
            public Set<Characteristics> characteristics() {
                return Collections.emptySet();
            }
        }, HashMap::new));
        assertEquals(0, keyMapperCalls.get());
    }

    @Test
    public void testIteratorShortStreamGroupToResolvesFinisherBeforeTraversal() throws Exception {
        // groupTo resolves downstream.finisher() before traversing any element
        final AtomicInteger keyMapperCalls = new AtomicInteger();
        assertThrows(IllegalStateException.class, () -> iterShortStream((short) 1, (short) 2, (short) 3).groupTo(v -> {
            keyMapperCalls.incrementAndGet();
            return v;
        }, new Collector<Short, Object, Object>() {
            @Override
            public Supplier<Object> supplier() {
                return Object::new;
            }

            @Override
            public BiConsumer<Object, Short> accumulator() {
                return (c, v) -> {
                };
            }

            @Override
            public BinaryOperator<Object> combiner() {
                return (c1, c2) -> c1;
            }

            @Override
            public Function<Object, Object> finisher() {
                throw new IllegalStateException("finisher failed");
            }

            @Override
            public Set<Characteristics> characteristics() {
                return Collections.emptySet();
            }
        }, HashMap::new));
        assertEquals(0, keyMapperCalls.get());
    }

    @Test
    public void testIteratorCharStreamGroupToResolvesFinisherBeforeTraversal() throws Exception {
        // groupTo resolves downstream.finisher() before traversing any element
        final AtomicInteger keyMapperCalls = new AtomicInteger();
        assertThrows(IllegalStateException.class, () -> iterCharStream((char) 1, (char) 2, (char) 3).groupTo(v -> {
            keyMapperCalls.incrementAndGet();
            return v;
        }, new Collector<Character, Object, Object>() {
            @Override
            public Supplier<Object> supplier() {
                return Object::new;
            }

            @Override
            public BiConsumer<Object, Character> accumulator() {
                return (c, v) -> {
                };
            }

            @Override
            public BinaryOperator<Object> combiner() {
                return (c1, c2) -> c1;
            }

            @Override
            public Function<Object, Object> finisher() {
                throw new IllegalStateException("finisher failed");
            }

            @Override
            public Set<Characteristics> characteristics() {
                return Collections.emptySet();
            }
        }, HashMap::new));
        assertEquals(0, keyMapperCalls.get());
    }

    @Test
    public void testIteratorByteStreamGroupToResolvesFinisherBeforeTraversal() throws Exception {
        // groupTo resolves downstream.finisher() before traversing any element
        final AtomicInteger keyMapperCalls = new AtomicInteger();
        assertThrows(IllegalStateException.class, () -> iterByteStream((byte) 1, (byte) 2, (byte) 3).groupTo(v -> {
            keyMapperCalls.incrementAndGet();
            return v;
        }, new Collector<Byte, Object, Object>() {
            @Override
            public Supplier<Object> supplier() {
                return Object::new;
            }

            @Override
            public BiConsumer<Object, Byte> accumulator() {
                return (c, v) -> {
                };
            }

            @Override
            public BinaryOperator<Object> combiner() {
                return (c1, c2) -> c1;
            }

            @Override
            public Function<Object, Object> finisher() {
                throw new IllegalStateException("finisher failed");
            }

            @Override
            public Set<Characteristics> characteristics() {
                return Collections.emptySet();
            }
        }, HashMap::new));
        assertEquals(0, keyMapperCalls.get());
    }

    @Test
    public void testIteratorLongStreamKthLargestOneOnSortedStream() throws Exception {
        // kthLargest(1) on a sorted iterator stream returns the last element
        assertEquals(9L, new IteratorLongStream(LongIterator.of(1L, 4L, 9L), true, null).kthLargest(1).get());
        assertEquals(4L, new IteratorLongStream(LongIterator.of(1L, 4L, 9L), true, null).kthLargest(2).get());
    }

    @Test
    public void testIteratorFloatStreamKthLargestOneOnSortedStream() throws Exception {
        // kthLargest(1) on a sorted iterator stream returns the last element
        assertEquals(9f, new IteratorFloatStream(FloatIterator.of(1f, 4f, 9f), true, null).kthLargest(1).get());
        assertEquals(4f, new IteratorFloatStream(FloatIterator.of(1f, 4f, 9f), true, null).kthLargest(2).get());
    }

    @Test
    public void testIteratorDoubleStreamKthLargestOneOnSortedStream() throws Exception {
        // kthLargest(1) on a sorted iterator stream returns the last element
        assertEquals(9d, new IteratorDoubleStream(DoubleIterator.of(1d, 4d, 9d), true, null).kthLargest(1).get());
        assertEquals(4d, new IteratorDoubleStream(DoubleIterator.of(1d, 4d, 9d), true, null).kthLargest(2).get());
    }

    @Test
    public void testIteratorShortStreamKthLargestOneOnSortedStream() throws Exception {
        // kthLargest(1) on a sorted iterator stream returns the last element
        assertEquals((short) 9, new IteratorShortStream(ShortIterator.of((short) 1, (short) 4, (short) 9), true, null).kthLargest(1).get());
        assertEquals((short) 4, new IteratorShortStream(ShortIterator.of((short) 1, (short) 4, (short) 9), true, null).kthLargest(2).get());
    }

    @Test
    public void testIteratorCharStreamKthLargestOneOnSortedStream() throws Exception {
        // kthLargest(1) on a sorted iterator stream returns the last element
        assertEquals((char) 9, new IteratorCharStream(CharIterator.of((char) 1, (char) 4, (char) 9), true, null).kthLargest(1).get());
        assertEquals((char) 4, new IteratorCharStream(CharIterator.of((char) 1, (char) 4, (char) 9), true, null).kthLargest(2).get());
    }

    @Test
    public void testIteratorByteStreamKthLargestOneOnSortedStream() throws Exception {
        // kthLargest(1) on a sorted iterator stream returns the last element
        assertEquals((byte) 9, new IteratorByteStream(ByteIterator.of((byte) 1, (byte) 4, (byte) 9), true, null).kthLargest(1).get());
        assertEquals((byte) 4, new IteratorByteStream(ByteIterator.of((byte) 1, (byte) 4, (byte) 9), true, null).kthLargest(2).get());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Abstract{Type}Stream (port of AbstractIntStreamTest wave-6 fixes)
    // ---------------------------------------------------------------------------------------------------------------

    private static LongStream createLongStream(final long... a) {
        return LongStream.of(a).map(e -> e);
    }

    private static FloatStream createFloatStream(final float... a) {
        return FloatStream.of(a).map(e -> e);
    }

    private static DoubleStream createDoubleStream(final double... a) {
        return DoubleStream.of(a).map(e -> e);
    }

    private static ShortStream createShortStream(final short... a) {
        return ShortStream.of(a).map(e -> e);
    }

    private static CharStream createCharStream(final char... a) {
        return CharStream.of(a).map(e -> e);
    }

    private static ByteStream createByteStream(final byte... a) {
        return ByteStream.of(a).map(e -> e);
    }

    @Test
    public void testAbstractLongStreamDelayZeroAndRotatedZeroReturnSameStream() throws Exception {
        // delay(Duration.ZERO) and rotated(0) return this stream instead of wrapping it
        final LongStream base = createLongStream(1L, 2L, 3L);
        assertSame(base, base.delay(Duration.ZERO));
        assertSame(base, base.rotated(0));
        assertArrayEquals(new long[] { 1, 2, 3 }, base.toArray());
    }

    @Test
    public void testAbstractFloatStreamDelayZeroAndRotatedZeroReturnSameStream() throws Exception {
        // delay(Duration.ZERO) and rotated(0) return this stream instead of wrapping it
        final FloatStream base = createFloatStream(1f, 2f, 3f);
        assertSame(base, base.delay(Duration.ZERO));
        assertSame(base, base.rotated(0));
        assertArrayEquals(new float[] { 1, 2, 3 }, base.toArray());
    }

    @Test
    public void testAbstractDoubleStreamDelayZeroAndRotatedZeroReturnSameStream() throws Exception {
        // delay(Duration.ZERO) and rotated(0) return this stream instead of wrapping it
        final DoubleStream base = createDoubleStream(1d, 2d, 3d);
        assertSame(base, base.delay(Duration.ZERO));
        assertSame(base, base.rotated(0));
        assertArrayEquals(new double[] { 1, 2, 3 }, base.toArray());
    }

    @Test
    public void testAbstractShortStreamDelayZeroAndRotatedZeroReturnSameStream() throws Exception {
        // delay(Duration.ZERO) and rotated(0) return this stream instead of wrapping it
        final ShortStream base = createShortStream((short) 1, (short) 2, (short) 3);
        assertSame(base, base.delay(Duration.ZERO));
        assertSame(base, base.rotated(0));
        assertArrayEquals(new short[] { 1, 2, 3 }, base.toArray());
    }

    @Test
    public void testAbstractCharStreamDelayZeroAndRotatedZeroReturnSameStream() throws Exception {
        // delay(Duration.ZERO) and rotated(0) return this stream instead of wrapping it
        final CharStream base = createCharStream((char) 1, (char) 2, (char) 3);
        assertSame(base, base.delay(Duration.ZERO));
        assertSame(base, base.rotated(0));
        assertArrayEquals(new char[] { 1, 2, 3 }, base.toArray());
    }

    @Test
    public void testAbstractByteStreamDelayZeroAndRotatedZeroReturnSameStream() throws Exception {
        // delay(Duration.ZERO) and rotated(0) return this stream instead of wrapping it
        final ByteStream base = createByteStream((byte) 1, (byte) 2, (byte) 3);
        assertSame(base, base.delay(Duration.ZERO));
        assertSame(base, base.rotated(0));
        assertArrayEquals(new byte[] { 1, 2, 3 }, base.toArray());
    }

    @Test
    public void testAbstractLongStreamMapMultiBufferedLimitReturnsFirstElement() throws Exception {
        // mapMulti + buffered + limit(1) returns exactly the first mapped element
        assertTimeoutPreemptively(TIMEOUT, () -> {
            for (int i = 0; i < 40; i++) {
                final List<Long> first = createLongStream(1L, 2L, 3L, 4L).mapMulti((v, c) -> {
                    c.accept(v);
                    c.accept(v * 10);
                }).boxed().buffered(2).limit(1).toList();
                assertEquals(Arrays.asList(1L), first);
            }
        });
    }

    @Test
    public void testAbstractDoubleStreamMapMultiBufferedLimitReturnsFirstElement() throws Exception {
        // mapMulti + buffered + limit(1) returns exactly the first mapped element
        assertTimeoutPreemptively(TIMEOUT, () -> {
            for (int i = 0; i < 40; i++) {
                final List<Double> first = createDoubleStream(1d, 2d, 3d, 4d).mapMulti((v, c) -> {
                    c.accept(v);
                    c.accept(v * 10);
                }).boxed().buffered(2).limit(1).toList();
                assertEquals(Arrays.asList(1d), first);
            }
        });
    }

    @Test
    public void testAbstractLongStreamFlatMapArrayIteratorStopsAfterClose() throws Exception {
        // flatMapArray iterator reports no more elements once the stream was closed mid-array
        try (LongStream s = createLongStream(1L, 2L).flatMapArray(v -> new long[] { v, v * 10 })) {
            final LongIteratorEx iter = s.iteratorEx();
            assertEquals(1L, iter.nextLong());
            s.close();
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextLong);
        }
    }

    @Test
    public void testAbstractFloatStreamFlatMapArrayIteratorStopsAfterClose() throws Exception {
        // flatMapArray iterator reports no more elements once the stream was closed mid-array
        try (FloatStream s = createFloatStream(1f, 2f).flatMapArray(v -> new float[] { v, v * 10 })) {
            final FloatIteratorEx iter = s.iteratorEx();
            assertEquals(1f, iter.nextFloat());
            s.close();
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextFloat);
        }
    }

    @Test
    public void testAbstractDoubleStreamFlatMapArrayIteratorStopsAfterClose() throws Exception {
        // flatMapArray iterator reports no more elements once the stream was closed mid-array
        try (DoubleStream s = createDoubleStream(1d, 2d).flatMapArray(v -> new double[] { v, v * 10 })) {
            final DoubleIteratorEx iter = s.iteratorEx();
            assertEquals(1d, iter.nextDouble());
            s.close();
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextDouble);
        }
    }

    @Test
    public void testAbstractShortStreamFlatMapArrayIteratorStopsAfterClose() throws Exception {
        // flatMapArray iterator reports no more elements once the stream was closed mid-array
        try (ShortStream s = createShortStream((short) 1, (short) 2).flatMapArray(v -> new short[] { v, (short) (v * 10) })) {
            final ShortIteratorEx iter = s.iteratorEx();
            assertEquals((short) 1, iter.nextShort());
            s.close();
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextShort);
        }
    }

    @Test
    public void testAbstractCharStreamFlatMapArrayIteratorStopsAfterClose() throws Exception {
        // flatMapArray iterator reports no more elements once the stream was closed mid-array
        try (CharStream s = createCharStream((char) 1, (char) 2).flatMapArray(v -> new char[] { v, (char) (v * 10) })) {
            final CharIteratorEx iter = s.iteratorEx();
            assertEquals((char) 1, iter.nextChar());
            s.close();
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextChar);
        }
    }

    @Test
    public void testAbstractByteStreamFlatMapArrayIteratorStopsAfterClose() throws Exception {
        // flatMapArray iterator reports no more elements once the stream was closed mid-array
        try (ByteStream s = createByteStream((byte) 1, (byte) 2).flatMapArray(v -> new byte[] { v, (byte) (v * 10) })) {
            final ByteIteratorEx iter = s.iteratorEx();
            assertEquals((byte) 1, iter.nextByte());
            s.close();
            assertFalse(iter.hasNext());
            assertThrows(NoSuchElementException.class, iter::nextByte);
        }
    }

    @Test
    public void testAbstractLongStreamSymmetricDifferenceClosesParentWithStream() throws Exception {
        // symmetricDifference keeps the parent open until the result is closed and unboxes unmatched null via UNBOX
        final List<Long> right = Arrays.asList(2L, null, 4L);
        final AtomicBoolean parentClosed = new AtomicBoolean(false);
        try (LongStream sym = createLongStream(1L, 2L, 0L).onClose(() -> parentClosed.set(true)).symmetricDifference(right)) {
            final LongIteratorEx iter = sym.iteratorEx();
            assertEquals(1L, iter.nextLong());
            assertEquals(0L, iter.nextLong());
            assertFalse(parentClosed.get());
            assertEquals(0L, iter.nextLong());
            assertEquals(4L, iter.nextLong());
            assertFalse(iter.hasNext());
        }
        assertTrue(parentClosed.get());
    }

    @Test
    public void testAbstractFloatStreamSymmetricDifferenceClosesParentWithStream() throws Exception {
        // symmetricDifference keeps the parent open until the result is closed and unboxes unmatched null via UNBOX
        final List<Float> right = Arrays.asList(2f, null, 4f);
        final AtomicBoolean parentClosed = new AtomicBoolean(false);
        try (FloatStream sym = createFloatStream(1f, 2f, 0f).onClose(() -> parentClosed.set(true)).symmetricDifference(right)) {
            final FloatIteratorEx iter = sym.iteratorEx();
            assertEquals(1f, iter.nextFloat());
            assertEquals(0f, iter.nextFloat());
            assertFalse(parentClosed.get());
            assertEquals(0f, iter.nextFloat());
            assertEquals(4f, iter.nextFloat());
            assertFalse(iter.hasNext());
        }
        assertTrue(parentClosed.get());
    }

    @Test
    public void testAbstractDoubleStreamSymmetricDifferenceClosesParentWithStream() throws Exception {
        // symmetricDifference keeps the parent open until the result is closed and unboxes unmatched null via UNBOX
        final List<Double> right = Arrays.asList(2d, null, 4d);
        final AtomicBoolean parentClosed = new AtomicBoolean(false);
        try (DoubleStream sym = createDoubleStream(1d, 2d, 0d).onClose(() -> parentClosed.set(true)).symmetricDifference(right)) {
            final DoubleIteratorEx iter = sym.iteratorEx();
            assertEquals(1d, iter.nextDouble());
            assertEquals(0d, iter.nextDouble());
            assertFalse(parentClosed.get());
            assertEquals(0d, iter.nextDouble());
            assertEquals(4d, iter.nextDouble());
            assertFalse(iter.hasNext());
        }
        assertTrue(parentClosed.get());
    }

    @Test
    public void testAbstractShortStreamSymmetricDifferenceClosesParentWithStream() throws Exception {
        // symmetricDifference keeps the parent open until the result is closed and unboxes unmatched null via UNBOX
        final List<Short> right = Arrays.asList((short) 2, null, (short) 4);
        final AtomicBoolean parentClosed = new AtomicBoolean(false);
        try (ShortStream sym = createShortStream((short) 1, (short) 2, (short) 0).onClose(() -> parentClosed.set(true)).symmetricDifference(right)) {
            final ShortIteratorEx iter = sym.iteratorEx();
            assertEquals((short) 1, iter.nextShort());
            assertEquals((short) 0, iter.nextShort());
            assertFalse(parentClosed.get());
            assertEquals((short) 0, iter.nextShort());
            assertEquals((short) 4, iter.nextShort());
            assertFalse(iter.hasNext());
        }
        assertTrue(parentClosed.get());
    }

    @Test
    public void testAbstractCharStreamSymmetricDifferenceClosesParentWithStream() throws Exception {
        // symmetricDifference keeps the parent open until the result is closed and unboxes unmatched null via UNBOX
        final List<Character> right = Arrays.asList((char) 2, null, (char) 4);
        final AtomicBoolean parentClosed = new AtomicBoolean(false);
        try (CharStream sym = createCharStream((char) 1, (char) 2, (char) 0).onClose(() -> parentClosed.set(true)).symmetricDifference(right)) {
            final CharIteratorEx iter = sym.iteratorEx();
            assertEquals((char) 1, iter.nextChar());
            assertEquals((char) 0, iter.nextChar());
            assertFalse(parentClosed.get());
            assertEquals((char) 0, iter.nextChar());
            assertEquals((char) 4, iter.nextChar());
            assertFalse(iter.hasNext());
        }
        assertTrue(parentClosed.get());
    }

    @Test
    public void testAbstractByteStreamSymmetricDifferenceClosesParentWithStream() throws Exception {
        // symmetricDifference keeps the parent open until the result is closed and unboxes unmatched null via UNBOX
        final List<Byte> right = Arrays.asList((byte) 2, null, (byte) 4);
        final AtomicBoolean parentClosed = new AtomicBoolean(false);
        try (ByteStream sym = createByteStream((byte) 1, (byte) 2, (byte) 0).onClose(() -> parentClosed.set(true)).symmetricDifference(right)) {
            final ByteIteratorEx iter = sym.iteratorEx();
            assertEquals((byte) 1, iter.nextByte());
            assertEquals((byte) 0, iter.nextByte());
            assertFalse(parentClosed.get());
            assertEquals((byte) 0, iter.nextByte());
            assertEquals((byte) 4, iter.nextByte());
            assertFalse(iter.hasNext());
        }
        assertTrue(parentClosed.get());
    }

    @Test
    public void testAbstractLongStreamReverseSortedIteratorToArray() throws Exception {
        // reverseSorted toArray and iterator toArray after a partial read
        assertArrayEquals(new long[] { 3, 2, 1 }, createLongStream(2L, 1L, 3L).reverseSorted().toArray());
        try (LongStream s = createLongStream(2L, 1L, 3L).reverseSorted()) {
            final LongIteratorEx iter = s.iteratorEx();
            assertEquals(3L, iter.nextLong());
            assertArrayEquals(new long[] { 2, 1 }, iter.toArray());
        }
    }

    @Test
    public void testAbstractFloatStreamReverseSortedIteratorToArray() throws Exception {
        // reverseSorted toArray and iterator toArray after a partial read
        assertArrayEquals(new float[] { 3, 2, 1 }, createFloatStream(2f, 1f, 3f).reverseSorted().toArray());
        try (FloatStream s = createFloatStream(2f, 1f, 3f).reverseSorted()) {
            final FloatIteratorEx iter = s.iteratorEx();
            assertEquals(3f, iter.nextFloat());
            assertArrayEquals(new float[] { 2, 1 }, iter.toArray());
        }
    }

    @Test
    public void testAbstractDoubleStreamReverseSortedIteratorToArray() throws Exception {
        // reverseSorted toArray and iterator toArray after a partial read
        assertArrayEquals(new double[] { 3, 2, 1 }, createDoubleStream(2d, 1d, 3d).reverseSorted().toArray());
        try (DoubleStream s = createDoubleStream(2d, 1d, 3d).reverseSorted()) {
            final DoubleIteratorEx iter = s.iteratorEx();
            assertEquals(3d, iter.nextDouble());
            assertArrayEquals(new double[] { 2, 1 }, iter.toArray());
        }
    }

    @Test
    public void testAbstractShortStreamReverseSortedIteratorToArray() throws Exception {
        // reverseSorted toArray and iterator toArray after a partial read
        assertArrayEquals(new short[] { 3, 2, 1 }, createShortStream((short) 2, (short) 1, (short) 3).reverseSorted().toArray());
        try (ShortStream s = createShortStream((short) 2, (short) 1, (short) 3).reverseSorted()) {
            final ShortIteratorEx iter = s.iteratorEx();
            assertEquals((short) 3, iter.nextShort());
            assertArrayEquals(new short[] { 2, 1 }, iter.toArray());
        }
    }

    @Test
    public void testAbstractCharStreamReverseSortedIteratorToArray() throws Exception {
        // reverseSorted toArray and iterator toArray after a partial read
        assertArrayEquals(new char[] { 3, 2, 1 }, createCharStream((char) 2, (char) 1, (char) 3).reverseSorted().toArray());
        try (CharStream s = createCharStream((char) 2, (char) 1, (char) 3).reverseSorted()) {
            final CharIteratorEx iter = s.iteratorEx();
            assertEquals((char) 3, iter.nextChar());
            assertArrayEquals(new char[] { 2, 1 }, iter.toArray());
        }
    }

    @Test
    public void testAbstractByteStreamReverseSortedIteratorToArray() throws Exception {
        // reverseSorted toArray and iterator toArray after a partial read
        assertArrayEquals(new byte[] { 3, 2, 1 }, createByteStream((byte) 2, (byte) 1, (byte) 3).reverseSorted().toArray());
        try (ByteStream s = createByteStream((byte) 2, (byte) 1, (byte) 3).reverseSorted()) {
            final ByteIteratorEx iter = s.iteratorEx();
            assertEquals((byte) 3, iter.nextByte());
            assertArrayEquals(new byte[] { 2, 1 }, iter.toArray());
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // {Type}IteratorEx (port of IntIteratorExTest wave-7 fixes)
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testLongIteratorExFromPrimitiveIteratorOfLongAdvancesAndCounts() throws Exception {
        // from(PrimitiveIterator.OfLong) takes the unboxed fast path; advance / next / count stay correct
        final PrimitiveIterator.OfLong ofLong = java.util.stream.LongStream.range(10, 15).iterator();
        final LongIteratorEx wrapped = LongIteratorEx.from(ofLong);
        wrapped.advance(2);
        assertEquals(12L, wrapped.nextLong());
        assertEquals(2L, wrapped.count());
        assertFalse(wrapped.hasNext());
    }

    @Test
    public void testDoubleIteratorExFromPrimitiveIteratorOfDoubleAdvancesAndCounts() throws Exception {
        // from(PrimitiveIterator.OfDouble) takes the unboxed fast path; advance / next / count stay correct
        final PrimitiveIterator.OfDouble ofDouble = java.util.stream.DoubleStream.of(10, 11, 12, 13, 14).iterator();
        final DoubleIteratorEx wrapped = DoubleIteratorEx.from(ofDouble);
        wrapped.advance(2);
        assertEquals(12d, wrapped.nextDouble());
        assertEquals(2L, wrapped.count());
        assertFalse(wrapped.hasNext());
    }

    @Test
    public void testLongIteratorExFromCustomIteratorExDelegatesAdvanceAndCount() throws Exception {
        // from(IteratorEx<Long>) delegates advance() and count() to the custom IteratorEx
        final int[] advanceCalls = { 0 };
        final int[] countCalls = { 0 };
        final IteratorEx<Long> custom = new IteratorEx<>() {
            private int cur = 0;

            @Override
            public boolean hasNext() {
                return cur < 6;
            }

            @Override
            public Long next() {
                return (long) cur++;
            }

            @Override
            public void advance(final long n) {
                advanceCalls[0]++;
                cur = (int) Math.min(6, cur + Math.max(0, n));
            }

            @Override
            public long count() {
                countCalls[0]++;
                final int r = 6 - cur;
                cur = 6;
                return r;
            }
        };
        final LongIteratorEx fromCustom = LongIteratorEx.from(custom);
        fromCustom.advance(2);
        assertEquals(1, advanceCalls[0]);
        assertEquals(4L, fromCustom.count());
        assertEquals(1, countCalls[0]);
    }

    @Test
    public void testFloatIteratorExFromCustomIteratorExDelegatesAdvanceAndCount() throws Exception {
        // from(IteratorEx<Float>) delegates advance() and count() to the custom IteratorEx
        final int[] advanceCalls = { 0 };
        final int[] countCalls = { 0 };
        final IteratorEx<Float> custom = new IteratorEx<>() {
            private int cur = 0;

            @Override
            public boolean hasNext() {
                return cur < 6;
            }

            @Override
            public Float next() {
                return (float) cur++;
            }

            @Override
            public void advance(final long n) {
                advanceCalls[0]++;
                cur = (int) Math.min(6, cur + Math.max(0, n));
            }

            @Override
            public long count() {
                countCalls[0]++;
                final int r = 6 - cur;
                cur = 6;
                return r;
            }
        };
        final FloatIteratorEx fromCustom = FloatIteratorEx.from(custom);
        fromCustom.advance(2);
        assertEquals(1, advanceCalls[0]);
        assertEquals(4L, fromCustom.count());
        assertEquals(1, countCalls[0]);
    }

    @Test
    public void testDoubleIteratorExFromCustomIteratorExDelegatesAdvanceAndCount() throws Exception {
        // from(IteratorEx<Double>) delegates advance() and count() to the custom IteratorEx
        final int[] advanceCalls = { 0 };
        final int[] countCalls = { 0 };
        final IteratorEx<Double> custom = new IteratorEx<>() {
            private int cur = 0;

            @Override
            public boolean hasNext() {
                return cur < 6;
            }

            @Override
            public Double next() {
                return (double) cur++;
            }

            @Override
            public void advance(final long n) {
                advanceCalls[0]++;
                cur = (int) Math.min(6, cur + Math.max(0, n));
            }

            @Override
            public long count() {
                countCalls[0]++;
                final int r = 6 - cur;
                cur = 6;
                return r;
            }
        };
        final DoubleIteratorEx fromCustom = DoubleIteratorEx.from(custom);
        fromCustom.advance(2);
        assertEquals(1, advanceCalls[0]);
        assertEquals(4L, fromCustom.count());
        assertEquals(1, countCalls[0]);
    }

    @Test
    public void testShortIteratorExFromCustomIteratorExDelegatesAdvanceAndCount() throws Exception {
        // from(IteratorEx<Short>) delegates advance() and count() to the custom IteratorEx
        final int[] advanceCalls = { 0 };
        final int[] countCalls = { 0 };
        final IteratorEx<Short> custom = new IteratorEx<>() {
            private int cur = 0;

            @Override
            public boolean hasNext() {
                return cur < 6;
            }

            @Override
            public Short next() {
                return (short) cur++;
            }

            @Override
            public void advance(final long n) {
                advanceCalls[0]++;
                cur = (int) Math.min(6, cur + Math.max(0, n));
            }

            @Override
            public long count() {
                countCalls[0]++;
                final int r = 6 - cur;
                cur = 6;
                return r;
            }
        };
        final ShortIteratorEx fromCustom = ShortIteratorEx.from(custom);
        fromCustom.advance(2);
        assertEquals(1, advanceCalls[0]);
        assertEquals(4L, fromCustom.count());
        assertEquals(1, countCalls[0]);
    }

    @Test
    public void testCharIteratorExFromCustomIteratorExDelegatesAdvanceAndCount() throws Exception {
        // from(IteratorEx<Character>) delegates advance() and count() to the custom IteratorEx
        final int[] advanceCalls = { 0 };
        final int[] countCalls = { 0 };
        final IteratorEx<Character> custom = new IteratorEx<>() {
            private int cur = 0;

            @Override
            public boolean hasNext() {
                return cur < 6;
            }

            @Override
            public Character next() {
                return (char) cur++;
            }

            @Override
            public void advance(final long n) {
                advanceCalls[0]++;
                cur = (int) Math.min(6, cur + Math.max(0, n));
            }

            @Override
            public long count() {
                countCalls[0]++;
                final int r = 6 - cur;
                cur = 6;
                return r;
            }
        };
        final CharIteratorEx fromCustom = CharIteratorEx.from(custom);
        fromCustom.advance(2);
        assertEquals(1, advanceCalls[0]);
        assertEquals(4L, fromCustom.count());
        assertEquals(1, countCalls[0]);
    }

    @Test
    public void testByteIteratorExFromCustomIteratorExDelegatesAdvanceAndCount() throws Exception {
        // from(IteratorEx<Byte>) delegates advance() and count() to the custom IteratorEx
        final int[] advanceCalls = { 0 };
        final int[] countCalls = { 0 };
        final IteratorEx<Byte> custom = new IteratorEx<>() {
            private int cur = 0;

            @Override
            public boolean hasNext() {
                return cur < 6;
            }

            @Override
            public Byte next() {
                return (byte) cur++;
            }

            @Override
            public void advance(final long n) {
                advanceCalls[0]++;
                cur = (int) Math.min(6, cur + Math.max(0, n));
            }

            @Override
            public long count() {
                countCalls[0]++;
                final int r = 6 - cur;
                cur = 6;
                return r;
            }
        };
        final ByteIteratorEx fromCustom = ByteIteratorEx.from(custom);
        fromCustom.advance(2);
        assertEquals(1, advanceCalls[0]);
        assertEquals(4L, fromCustom.count());
        assertEquals(1, countCalls[0]);
    }

    @Test
    public void testLongIteratorExOfArrayRangeReleasesArrayOnExhaustion() throws Exception {
        // of(long[], int, int) releases the backing array once exhausted
        final LongIteratorEx iter = LongIteratorEx.of(new long[] { 1, 2, 3, 4 }, 1, 3);
        assertArrayEquals(new long[] { 2, 3 }, iter.toArray());
        assertArrayEquals(new long[0], iter.toArray());
        assertTrue(iter.toList().isEmpty());
        final Field arrField = iter.getClass().getDeclaredField("arr");
        arrField.setAccessible(true);
        assertNull(arrField.get(iter));
    }

    @Test
    public void testFloatIteratorExOfArrayRangeReleasesArrayOnExhaustion() throws Exception {
        // of(float[], int, int) releases the backing array once exhausted
        final FloatIteratorEx iter = FloatIteratorEx.of(new float[] { 1, 2, 3, 4 }, 1, 3);
        assertArrayEquals(new float[] { 2, 3 }, iter.toArray());
        assertArrayEquals(new float[0], iter.toArray());
        assertTrue(iter.toList().isEmpty());
        final Field arrField = iter.getClass().getDeclaredField("arr");
        arrField.setAccessible(true);
        assertNull(arrField.get(iter));
    }

    @Test
    public void testDoubleIteratorExOfArrayRangeReleasesArrayOnExhaustion() throws Exception {
        // of(double[], int, int) releases the backing array once exhausted
        final DoubleIteratorEx iter = DoubleIteratorEx.of(new double[] { 1, 2, 3, 4 }, 1, 3);
        assertArrayEquals(new double[] { 2, 3 }, iter.toArray());
        assertArrayEquals(new double[0], iter.toArray());
        assertTrue(iter.toList().isEmpty());
        final Field arrField = iter.getClass().getDeclaredField("arr");
        arrField.setAccessible(true);
        assertNull(arrField.get(iter));
    }

    @Test
    public void testShortIteratorExOfArrayRangeReleasesArrayOnExhaustion() throws Exception {
        // of(short[], int, int) releases the backing array once exhausted
        final ShortIteratorEx iter = ShortIteratorEx.of(new short[] { 1, 2, 3, 4 }, 1, 3);
        assertArrayEquals(new short[] { 2, 3 }, iter.toArray());
        assertArrayEquals(new short[0], iter.toArray());
        assertTrue(iter.toList().isEmpty());
        final Field arrField = iter.getClass().getDeclaredField("arr");
        arrField.setAccessible(true);
        assertNull(arrField.get(iter));
    }

    @Test
    public void testCharIteratorExOfArrayRangeReleasesArrayOnExhaustion() throws Exception {
        // of(char[], int, int) releases the backing array once exhausted
        final CharIteratorEx iter = CharIteratorEx.of(new char[] { 1, 2, 3, 4 }, 1, 3);
        assertArrayEquals(new char[] { 2, 3 }, iter.toArray());
        assertArrayEquals(new char[0], iter.toArray());
        assertTrue(iter.toList().isEmpty());
        final Field arrField = iter.getClass().getDeclaredField("arr");
        arrField.setAccessible(true);
        assertNull(arrField.get(iter));
    }

    @Test
    public void testByteIteratorExOfArrayRangeReleasesArrayOnExhaustion() throws Exception {
        // of(byte[], int, int) releases the backing array once exhausted
        final ByteIteratorEx iter = ByteIteratorEx.of(new byte[] { 1, 2, 3, 4 }, 1, 3);
        assertArrayEquals(new byte[] { 2, 3 }, iter.toArray());
        assertArrayEquals(new byte[0], iter.toArray());
        assertTrue(iter.toList().isEmpty());
        final Field arrField = iter.getClass().getDeclaredField("arr");
        arrField.setAccessible(true);
        assertNull(arrField.get(iter));
    }
}
