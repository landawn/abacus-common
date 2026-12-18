package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class StreamSkipRangeBoundaryTest {
    private static final long TWO_TO_62 = 1L << 62;

    @Test
    void combinedOffsetCanExceedTheLargestSignedLong() {
        // MAX_VALUE % 3 == 1. The two discarded elements move the next position back to zero.
        assertEquals(List.of(0, 1, 2), Stream.of(0, 1, 2).cycled().skipRange(1, 3).skip(Long.MAX_VALUE).limit(3).toList());
        assertEquals(List.of(1, 2, 0), Stream.of(0, 1, 2).cycled().skipRange(0, 3).skip(Long.MAX_VALUE).limit(3).toList());
    }

    @Test
    void bulkAdvancePreservesTheEntireRangeAcrossSubsequentAdvances() {
        try (Stream<Integer> stream = Stream.of(0, 1, 2, 3, 4).cycled().skipRange(2, 5)) {
            final ObjIteratorEx<Integer> iter = stream.iteratorEx();
            assertEquals(0, iter.next());
            iter.advance(Long.MAX_VALUE);
            iter.advance(Long.MAX_VALUE);
            assertEquals(3, iter.next()); // (1 + MAX_VALUE + MAX_VALUE + 3) modulo 5
        }
    }

    @Test
    void exactlyExhaustedFiniteCycleDoesNotLeakAnElement() {
        try (Stream<Integer> stream = Stream.of(0, 1).cycled(TWO_TO_62).skipRange(1, 2)) {
            final ObjIteratorEx<Integer> iter = stream.iteratorEx();
            iter.advance(Long.MAX_VALUE);
            assertFalse(iter.hasNext());
        }
    }

    @Test
    void terminalCountChecksOverflowAfterDiscardingTheRangeAndPrefix() {
        assertEquals(Long.MAX_VALUE, Stream.of(0, 1).cycled(TWO_TO_62).skipRange(1, 2).count());
        assertEquals(Long.MAX_VALUE - 2, Stream.of(0, 1).cycled(Long.MAX_VALUE).skipRange(1, 3).skip(Long.MAX_VALUE).count());
        assertThrows(ArithmeticException.class, () -> Stream.of(0, 1).cycled(Long.MAX_VALUE).skipRange(1, 2).count());
    }

    @Test
    void nestedDropsApplyAllDeductionsBeforeCheckingOverflow() {
        assertEquals(Long.MAX_VALUE, Stream.of(0, 1).cycled(TWO_TO_62 + 1).skip(1).skipRange(1, 3).count());
        assertEquals(Long.MAX_VALUE, Stream.of(0, 1).cycled(TWO_TO_62 + 1).skipRange(0, 1).skipRange(4, 6).count());
        assertEquals(Long.MAX_VALUE, Stream.of(0, 1).cycled(TWO_TO_62 + 1).skipRange(1, 2).skip(1).skipRange(2, 3).count());
        assertThrows(ArithmeticException.class, () -> Stream.of(0, 1).cycled(TWO_TO_62 + 1).skip(1).skipRange(1, 2).count());
    }

    @Test
    void terminalCountUsesTheCachedFirstRoundForAnIteratorCycle() {
        assertEquals(Long.MAX_VALUE, Stream.of(List.of(0, 1).iterator()).cycled(TWO_TO_62).skipRange(1, 2).count());
        assertEquals(4, Stream.of(List.of(0, 1).iterator()).cycled(3).skipRange(4, 9).count());
        assertEquals(0, Stream.of(List.of().iterator()).cycled(Long.MAX_VALUE).skipRange(1, 2).count());
    }
}
