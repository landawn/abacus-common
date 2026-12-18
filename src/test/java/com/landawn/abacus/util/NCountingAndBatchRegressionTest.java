package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class NCountingAndBatchRegressionTest {
    @Test
    void nullRunsRemainIndependentAcrossBlockAndTailBoundaries() {
        for (final int count : new int[] { 31, 32, 255, 256, 257, 287, 288, 511, 512, 2049 }) {
            final List<String> repeated = N.repeat((String) null, count);
            final List<String> expected = Collections.nCopies(count, null);
            assertEquals(expected, repeated);
            repeated.set(0, "first");
            repeated.set(count - 1, "last");
            final ArrayList<String> extended = new ArrayList<>(List.of("head"));
            N.fill(extended, 1, count + 1, null);
            assertEquals("head", extended.getFirst());
            assertEquals(expected, extended.subList(1, count + 1));
            assertEquals(expected, N.repeat((String) null, count));
        }

        final ArrayList<String> custom = new ArrayList<>() {
            @Override
            public boolean addAll(final java.util.Collection<? extends String> source) {
                throw new AssertionError("A custom target must never receive an internal block");
            }
        };
        N.appendReservedCopies(custom, null, 4096);
        assertEquals(Collections.nCopies(4096, null), custom);
    }

    @Test
    void frequencyAndKeyCountsKeepIntegersAcrossCacheAndRunBoundaries() {
        for (final int repeats : new int[] { 0, 1, 126, 127, 128, 129, 1024 }) {
            final List<String> input = new ArrayList<>();
            for (int i = 0; i < repeats; i++) {
                input.add("a");
                input.add(null);
                input.add(new String("b"));
            }
            input.addAll(Collections.nCopies(400, "a"));
            input.add("c");
            input.addAll(Collections.nCopies(7, "a"));
            final Map<String, Integer> expected = new HashMap<>();
            for (final String item : input) {
                expected.merge(item, 1, Integer::sum);
            }

            final String[] values = input.toArray(String[]::new);
            assertEquals(expected, N.frequencyMap(values));
            assertEquals(expected, N.countBy(input, value -> value));
            assertEquals(expected, N.countBy(input.iterator(), value -> value));
            final Map<String, Integer> supplied = new HashMap<>();
            assertSame(supplied, N.countBy(input, value -> {
                supplied.values().forEach(count -> assertEquals(Integer.class, count.getClass()));
                return value;
            }, () -> supplied));
            assertEquals(expected, supplied);
        }
    }

    @Test
    void keyExtractionFailureLeavesTheUnvisitedTailAvailable() {
        final Iterator<Integer> iterator = Collections.nCopies(150, 1).iterator();
        final int[] visited = { 0 };
        final IllegalStateException failure = new IllegalStateException();
        assertSame(failure, assertThrows(IllegalStateException.class, () -> N.countBy(iterator, value -> {
            if (++visited[0] == 132) {
                throw failure;
            }
            return value;
        })));
        assertEquals(18, N.count(iterator));
    }

    @Test
    void predicateReceivesEveryBooleanInRangeOnce() {
        final boolean[] values = { false, true, true, false, true, false };
        final List<Boolean> seen = new ArrayList<>();
        assertEquals(3, N.count(values, 1, 5, value -> {
            seen.add(value);
            return value;
        }));
        assertEquals(List.of(true, true, false, true), seen);
    }

    @Test
    void aMergeStillReadsAnUnreliableZeroSizeSourceAndChecksSupplierResults() {
        final AbstractCollection<Integer> left = new AbstractCollection<>() {
            @Override
            public Iterator<Integer> iterator() {
                return List.of(1, 3).iterator();
            }

            @Override
            public int size() {
                return 0;
            }
        };
        assertEquals(List.of(1, 2, 3, 4), N.merge(left, List.of(2, 4), (x, y) -> x < y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND));
        final List<Iterable<Integer>> pair = Arrays.asList(null, List.of(1));
        assertEquals("supplier returned null",
                assertThrows(NullPointerException.class, () -> N.merge(pair, (x, y) -> MergeResult.TAKE_FIRST, size -> (List<Integer>) null)).getMessage());
    }

    @Test
    void aBatchCallbackCanAdvanceTheSharedCursor() {
        final ObjIterator<Integer> source = ObjIterator.of(1, 2, 3, 4, 5, 6);
        final List<List<Integer>> batches = new ArrayList<>();
        N.runByBatch(source, 2, batch -> {
            batches.add(batch);
            if (batches.size() == 1) {
                assertEquals(3, source.next());
            }
        });
        assertEquals(List.of(List.of(1, 2), List.of(4, 5), List.of(6)), batches);
        assertEquals(List.of(List.of(1, 2)), N.callByBatch(ObjIterator.of(1, 2), Integer.MAX_VALUE, batch -> batch));
    }

    @Test
    void commandSnapshotsValidateEveryElementBeforeSubmitting() {
        final List<Callable<Integer>> commands = new ArrayList<>(Collections.nCopies(256, () -> 1));
        commands.set(255, null);
        final List<Runnable> submitted = new ArrayList<>();
        assertThrows(IllegalArgumentException.class, () -> N.callAsync(commands, submitted::add));
        assertEquals(List.of(), submitted);
    }
}
