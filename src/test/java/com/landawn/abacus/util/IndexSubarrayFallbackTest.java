package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class IndexSubarrayFallbackTest {
    @Test
    void mismatchesInsideThePatternRespectBothSearchBounds() {
        final int[] source = new int[8192];
        final int[] pattern = new int[131];
        pattern[0] = 7;
        pattern[81] = 1;
        pattern[130] = 9;

        // A long common prefix exhausts the comparison budget. Neither outside element
        // belongs to the pattern slice [1, 130).
        assertEquals(-1, Index.ofSubArray(source, 0, pattern, 1, 129).orElse(-1));
        assertEquals(-1, Index.lastOfSubArray(source, Integer.MAX_VALUE, pattern, 1, 129).orElse(-1));
        source[20] = 1;
        source[source.length - 1] = 1;
        assertEquals(-1, Index.ofSubArray(source, 0, pattern, 1, 129).orElse(-1));
        assertEquals(-1, Index.lastOfSubArray(source, Integer.MAX_VALUE, pattern, 1, 129).orElse(-1));

        source[3080] = 1;
        source[5080] = 1;
        assertEquals(3000, Index.ofSubArray(source, 0, pattern, 1, 129).orElse(-1));
        assertEquals(5000, Index.ofSubArray(source, 3001, pattern, 1, 129).orElse(-1));
        assertEquals(5000, Index.lastOfSubArray(source, Integer.MAX_VALUE, pattern, 1, 129).orElse(-1));
        assertEquals(3000, Index.lastOfSubArray(source, 4999, pattern, 1, 129).orElse(-1));
    }

    @Test
    void aFailedCandidateAfterTheJumpDoesNotHideTheNextOne() {
        final float[] source = new float[8192];
        final float[] pattern = new float[97];
        pattern[64] = Float.NaN;
        pattern[70] = -0.0f;
        source[2000] = Float.NaN;
        source[4000] = Float.intBitsToFloat(0x7fc00123);
        source[4006] = -0.0f;
        source[6000] = Float.NaN;

        assertEquals(3936, Index.ofSubArray(source, pattern).orElse(-1));
        assertEquals(3936, Index.lastOfSubArray(source, pattern).orElse(-1));
        source[4006] = 0.0f;
        assertEquals(-1, Index.ofSubArray(source, pattern).orElse(-1));
        assertEquals(-1, Index.lastOfSubArray(source, pattern).orElse(-1));
    }
}
