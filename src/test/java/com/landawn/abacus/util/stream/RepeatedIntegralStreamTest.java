package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigInteger;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class RepeatedIntegralStreamTest {

    @Test
    void directSumChecksTheExactIntProductAndPreservesLongWraparound() {
        assertEquals(0, IntStream.repeat(0, Long.MAX_VALUE).sum());
        assertEquals(Integer.MIN_VALUE, ByteStream.repeat((byte) -1, 1L << 31).sum());
        assertEquals(Integer.MAX_VALUE, CharStream.repeat((char) 1, Integer.MAX_VALUE).sum());
        assertEquals(-2_147_483_648, ShortStream.repeat(Short.MIN_VALUE, 65_536).sum());
        assertEquals(1L, LongStream.repeat(Long.MAX_VALUE, Long.MAX_VALUE).sum());

        assertThrows(ArithmeticException.class, () -> ByteStream.repeat((byte) -1, (1L << 31) + 1).sum());
        assertThrows(ArithmeticException.class, () -> CharStream.repeat((char) 1, 1L << 31).sum());
        assertThrows(ArithmeticException.class, () -> ShortStream.repeat(Short.MIN_VALUE, 65_537).sum());
        // The true total is -2^64. An unchecked multiplication followed by toIntExact would return zero.
        assertThrows(ArithmeticException.class, () -> IntStream.repeat(Integer.MIN_VALUE, 1L << 33).sum());
    }

    @Test
    void intFamilyMeansRoundTheExactSumBeforeDividing() {
        // Each example overflows long and differs by one ulp from simply returning the repeated value.
        final long n = 3_074_457_345_618_258_688L;
        final double expected = BigInteger.valueOf(3).multiply(BigInteger.valueOf(n)).doubleValue() / n;
        assertEquals(Math.nextDown(3.0), expected);
        assertEquals(expected, ByteStream.repeat((byte) 3, n).average().getAsDouble());
        assertEquals(expected, CharStream.repeat((char) 3, n).average().getAsDouble());
        assertEquals(-expected, ShortStream.repeat((short) -3, n).average().getAsDouble());
        assertEquals(-expected, IntStream.repeat(-3, n).average().getAsDouble());
    }

    @Test
    void longMeansRoundOnceRegardlessOfTotalSize() {
        final long value = (1L << 53) + 1;
        assertEquals((double) value, LongStream.repeat(value, 10).average().getAsDouble());
        assertEquals((double) value, LongStream.repeat(value, 1025).average().getAsDouble());
        assertEquals((double) -value, LongStream.repeat(-value, 1025).average().getAsDouble());
        assertEquals((double) Long.MIN_VALUE, LongStream.repeat(Long.MIN_VALUE, Long.MAX_VALUE).average().getAsDouble());
    }

    @Test
    void terminalsConsumeOnlyTheRemainingElements() {
        final IntStream ints = IntStream.repeat(7, 50);
        final IntIteratorEx iter = ints.iteratorEx();
        iter.advance(41);
        assertEquals(63, ints.sum());
        assertFalse(iter.hasNext());

        final LongStream longs = LongStream.repeat(17, 50);
        final LongIteratorEx exhausted = longs.iteratorEx();
        exhausted.advance(50);
        assertFalse(longs.average().isPresent());
    }

    @Test
    void closingAndUserCallbacksArePreserved() {
        final AtomicInteger closed = new AtomicInteger();
        final AtomicInteger visited = new AtomicInteger();

        assertEquals(33, IntStream.repeat(3, 11).peek(x -> visited.incrementAndGet()).onClose(closed::incrementAndGet).sum());
        assertEquals(11, visited.get());
        assertThrows(ArithmeticException.class, () -> IntStream.repeat(Integer.MAX_VALUE, Long.MAX_VALUE).onClose(closed::incrementAndGet).sum());
        assertEquals(2, closed.get());
    }
}
