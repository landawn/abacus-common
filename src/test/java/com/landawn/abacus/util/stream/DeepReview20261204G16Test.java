package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Deep review 2026-12-04, group G16 (ParallelArrayStream).
 */
public class DeepReview20261204G16Test extends TestBase {

    private static Stream<Integer> parallelArrayStream(final Integer[] a, final int fromIndex, final int toIndex, final int threadNum,
            final SplitStrategy splitStrategy) {
        return new ParallelArrayStream<>(a, fromIndex, toIndex, false, null, threadNum, splitStrategy, null, false, null);
    }

    // ------------------------------------------------------------------------------------------------------------
    // G16-1 takeWhile: the Javadoc now states that every element before the first non-matching one is returned
    // (the threads take the elements one at a time in ascending index order and test every element they took).
    // ------------------------------------------------------------------------------------------------------------

    @Test
    public void testTakeWhile_returnsTheWholeMatchingPrefixAndOnlyMatchingElements() {
        final int n = 2_000;
        final Integer[] a = new Integer[n + 4];

        for (int i = 0; i < a.length; i++) {
            a[i] = i;
        }

        for (final int stop : new int[] { 0, 1, 7, 500, 1_999, 5_000 }) {
            for (final int threadNum : new int[] { 2, 3, 8 }) {
                for (final SplitStrategy splitStrategy : SplitStrategy.values()) {
                    for (int round = 0; round < 3; round++) {
                        // the source range is [2, 2 + n): the first non-matching element is the one equal to 'stop'
                        final List<Integer> result = parallelArrayStream(a, 2, 2 + n, threadNum, splitStrategy).takeWhile(x -> x < stop || x > stop).toList();
                        final Set<Integer> resultSet = new HashSet<>(result);

                        assertEquals(result.size(), resultSet.size(), "no element is returned twice");
                        assertTrue(!resultSet.contains(stop), "the non-matching element is not returned");

                        final int firstNonMatching = stop >= 2 && stop < 2 + n ? stop : 2 + n;

                        for (int x = 2; x < firstNonMatching; x++) {
                            assertTrue(resultSet.contains(x), "prefix element " + x + " is missing (stop=" + stop + ", threads=" + threadNum + ")");
                        }

                        for (final Integer x : result) {
                            assertTrue(x >= 2 && x < 2 + n, "element outside the range: " + x);
                        }
                    }
                }
            }
        }
    }
}
