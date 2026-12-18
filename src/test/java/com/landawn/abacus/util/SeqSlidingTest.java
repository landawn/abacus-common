package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntFunction;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.landawn.abacus.util.stream.Collectors;

public class SeqSlidingTest extends SeqTestSupport {

    @ParameterizedTest
    @ValueSource(strings = { "pair", "triple", "complete-pair", "complete-triple", "singleton", "chunk", "chunk-collector", "group", "window",
            "window-collector", "step" })
    void sourceCallbacksCannotConsumeAnUnfinishedWindow(final String mode) {
        final class Input extends Throwables.Iterator<Integer, RuntimeException> {
            private Throwables.Iterator<?, RuntimeException> owner;
            private int next;
            private boolean checkedProbe;
            private boolean checkedRead;

            @Override
            public boolean hasNext() {
                if (!checkedProbe) {
                    checkedProbe = true;
                    assertThrows(IllegalStateException.class, owner::hasNext);
                }
                return next < 6;
            }

            @Override
            public Integer next() {
                final int value = next++;
                if (!checkedRead) {
                    checkedRead = true;
                    assertThrows(IllegalStateException.class, owner::next);
                    assertThrows(IllegalStateException.class, owner::count);
                    assertThrows(IllegalStateException.class, () -> owner.advance(1));
                }
                return value;
            }
        }
        final Input input = new Input();
        final Seq<Integer, RuntimeException> source = Seq.of(input);
        try (Seq<?, RuntimeException> seq = switch (mode) {
            case "pair", "complete-pair" -> source.slidingMap(1, mode.startsWith("complete"), (a, b) -> List.of(a, b));
            case "triple", "complete-triple" -> source.slidingMap(1, mode.startsWith("complete"), (a, b, c) -> List.of(a, b, c));
            case "singleton" -> source.split(1);
            case "chunk" -> source.split(2);
            case "chunk-collector" -> source.split(2, Collectors.toList());
            case "group" -> source.split(x -> x < 3);
            case "window" -> source.sliding(2, 1);
            case "window-collector" -> source.sliding(2, 1, Collectors.toList());
            case "step" -> source.step(2);
            default -> throw new AssertionError(mode);
        }) {
            input.owner = seq.iteratorEx();
            final List<?> expected = switch (mode) {
                case "triple", "complete-triple" -> List.of(List.of(0, 1, 2), List.of(1, 2, 3), List.of(2, 3, 4), List.of(3, 4, 5));
                case "singleton" -> List.of(List.of(0), List.of(1), List.of(2), List.of(3), List.of(4), List.of(5));
                case "chunk", "chunk-collector" -> List.of(List.of(0, 1), List.of(2, 3), List.of(4, 5));
                case "group" -> List.of(List.of(0, 1, 2), List.of(3, 4, 5));
                case "step" -> List.of(0, 2, 4);
                default -> List.of(List.of(0, 1), List.of(1, 2), List.of(2, 3), List.of(3, 4), List.of(4, 5));
            };
            assertEquals(expected, input.owner.toList());
            assertTrue(input.checkedProbe && input.checkedRead);
        }
    }

    @Test
    void singletonChunksProbeOncePerDirectReadAndKeepIndependentLists() {
        final class Input extends Throwables.Iterator<Integer, RuntimeException> {
            int probes;
            int reads;

            @Override
            public boolean hasNext() {
                probes++;
                return reads < 2;
            }

            @Override
            public Integer next() {
                return reads++ == 0 ? null : 2;
            }
        }
        final Input input = new Input();
        try (Seq<List<Integer>, RuntimeException> seq = Seq.of(input).split(1)) {
            final var chunks = seq.iteratorEx();
            final List<Integer> first = chunks.next();
            assertEquals(Collections.singletonList(null), first);
            assertEquals(1, input.probes);
            final List<Integer> second = chunks.next();
            assertEquals(2, input.probes);
            first.add(3);
            assertEquals(List.of(2), second);
            assertFalse(chunks.hasNext());
            assertThrows(NoSuchElementException.class, chunks::next);
            assertEquals(3, input.probes);
            assertEquals(2, input.reads);
        }
    }

    @Test
    void singletonWindowsStillHonorGapsFactoriesAndCollectors() {
        assertEquals(List.of(List.of(1), List.of(4)), Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5).sliding(1, 3).toList());
        final List<LinkedList<Integer>> chunks = Seq.<Integer, RuntimeException> of(1, 2).split(1, size -> new LinkedList<Integer>()).toList();
        assertEquals(List.of(List.of(1), List.of(2)), chunks);
        assertEquals(LinkedList.class, chunks.getFirst().getClass());
        assertEquals(List.of(1L, 1L), Seq.<Integer, RuntimeException> of(1, 2).split(1, Collectors.counting()).toList());
    }

    @Test
    void closingDuringTheSingletonProbePreventsTheRead() {
        final AtomicReference<Seq<List<Integer>, RuntimeException>> owner = new AtomicReference<>();
        final Throwables.Iterator<Integer, RuntimeException> input = new Throwables.Iterator<>() {
            @Override
            public boolean hasNext() {
                owner.get().close();
                return true;
            }

            @Override
            public Integer next() {
                throw new AssertionError("closed during probe");
            }
        };
        try (Seq<List<Integer>, RuntimeException> seq = Seq.of(input).split(1)) {
            owner.set(seq);
            final var chunks = seq.iteratorEx();
            assertThrows(NoSuchElementException.class, chunks::next);
            assertFalse(chunks.hasNext());
        }
    }

    @Test
    void windowBuffersStayPrivateUntilDeliveryAndReleasePartialValuesOnFailure() throws Exception {
        for (final boolean chunk : List.of(true, false)) {
            final AtomicReference<Throwables.Iterator<ArrayList<Integer>, Exception>> owner = new AtomicReference<>();
            final IntFunction<ArrayList<Integer>> factory = size -> {
                assertThrows(IllegalStateException.class, owner.get()::next);
                return new ArrayList<>(size);
            };
            final Seq<Integer, Exception> source = Seq.of(1, 2, 3, 4, 5, 6).onEach(value -> {
                if (value == 2) {
                    throw new IllegalArgumentException();
                }
            });
            try (Seq<ArrayList<Integer>, Exception> seq = chunk ? source.split(2, factory) : source.sliding(2, 1, factory)) {
                final Throwables.Iterator<ArrayList<Integer>, Exception> iter = seq.iteratorEx();
                owner.set(iter);
                assertThrows(IllegalArgumentException.class, iter::next);
                final var field = iter.getClass().getDeclaredField("reusableBuffer");
                field.setAccessible(true);
                assertTrue(((List<?>) field.get(iter)).isEmpty());
                assertEquals(List.of(3, 4), iter.next());
                assertEquals(chunk ? List.of(5, 6) : List.of(4, 5), iter.next());
            }
        }
    }

    @Test
    void aFinishedMapperOrCollectorCanRequestTheNextGroup() {
        final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> owner = new AtomicReference<>();
        try (Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> of(1, 2, 3).slidingMap((a, b) -> {
            if (a == 1) {
                assertEquals(5, owner.get().next());
            }
            return a + b;
        })) {
            owner.set(seq.iteratorEx());
            assertEquals(3, owner.get().next());
            assertFalse(owner.get().hasNext());
        }

        for (final String mode : List.of("chunk", "window", "group")) {
            final java.util.stream.Collector<Integer, ?, Integer> collector = java.util.stream.Collectors
                    .collectingAndThen(java.util.stream.Collectors.summingInt(Integer::intValue), sum -> {
                        if (sum == 3) {
                            assertEquals(7, owner.get().next());
                        }
                        return sum;
                    });
            final Seq<Integer, RuntimeException> input = Seq.of(1, 2, 3, 4);
            try (Seq<Integer, RuntimeException> seq = switch (mode) {
                case "chunk" -> input.split(2, collector);
                case "window" -> input.sliding(2, 2, collector);
                default -> input.split(value -> value < 3, collector);
            }) {
                owner.set(seq.iteratorEx());
                assertEquals(3, owner.get().next());
                assertFalse(owner.get().hasNext());
            }
        }
    }

    @Test
    void longWindowGapsCrossCompactRunsWithoutReadingPastTheNextWindow() throws Exception {
        final int n = Integer.MAX_VALUE;
        final Multiset<Integer> counts = new Multiset<>(LinkedHashMap.class);
        counts.add(1, n);
        counts.add(2, n);
        counts.add(3, 2);
        assertEquals(List.of("1:1", "2:2", "3:3"), Seq.of(counts).slidingMap(n, (a, b) -> a + ":" + b).toList());
        assertEquals(List.of("1:1:1", "2:2:2", "3:3:null"), Seq.of(counts).slidingMap(n, (a, b, c) -> a + ":" + b + ":" + c).toList());
        assertEquals(List.of(List.of(1, 1), List.of(2, 2), List.of(3, 3)), Seq.of(counts).sliding(2, n).toList());
        assertEquals(List.of(2L, 2L, 2L), Seq.of(counts).sliding(2, n, Collectors.counting()).toList());

        final long width = Long.MAX_VALUE;
        final List<Integer> values = List.of(1, 2, 3);
        assertEquals(values, Seq.of(Iterators.repeatElements(values, width)).step(width).toList());
        try (Seq<List<Integer>, Exception> seq = Seq.of(Iterators.repeatElements(values, width)).sliding(3, 2)) {
            final Throwables.Iterator<List<Integer>, Exception> it = seq.iteratorEx();
            it.advance(width);
            assertEquals(List.of(3, 3, 3), it.next());
        }
        try (Seq<List<Integer>, Exception> seq = Seq.of(Iterators.repeatElements(values, width)).split(2)) {
            final Throwables.Iterator<List<Integer>, Exception> it = seq.iteratorEx();
            it.advance(width);
            assertEquals(List.of(3, 3), it.next());
        }
    }

    @Test
    void overlapGrowsAfterInterruptedReadsAndRetainsNullsAcrossWraparound() throws Exception {
        final List<Integer> values = new ArrayList<>();
        for (int i = 0; i < 180; i++) {
            values.add(i % 11 == 0 ? null : i);
        }
        final List<List<Integer>> expected = new ArrayList<>();
        for (int start = 0; start + 32 < values.size(); start += 5) {
            expected.add(values.subList(start, Math.min(values.size(), start + 37)));
        }
        assertEquals(expected, Seq.of(values).sliding(37, 5).toList());
        assertEquals(expected, Seq.of(values).sliding(37, 5, Collectors.toList()).toList());

        // Twenty-one reads fill the initial overlap. On retry its first five
        // slots rotate out before the resumed window grows the backing array.
        for (final boolean collect : List.of(true, false)) {
            final Seq<Integer, Exception> input = Seq.of(values).onEach(value -> {
                if (Integer.valueOf(21).equals(value)) {
                    throw new IllegalStateException();
                }
            });
            try (Seq<List<Integer>, Exception> stage = collect ? input.sliding(37, 5, Collectors.toList()) : input.sliding(37, 5)) {
                final Throwables.Iterator<List<Integer>, Exception> iter = stage.iteratorEx();
                assertThrows(IllegalStateException.class, iter::next);
                final List<Integer> remaining = new ArrayList<>(values.subList(5, 21));
                remaining.addAll(values.subList(22, values.size()));
                assertEquals(Seq.of(remaining).sliding(37, 5).toList(), iter.toList());
            }
        }
    }

    @Test
    void windowCountsRemainExactUntilTheLastGroupingStep() {
        final long max = Long.MAX_VALUE;
        final BigInteger full = BigInteger.valueOf(max);
        final BigInteger twice = full.shiftLeft(1);

        for (final long remaining : new long[] { -1, 0, 1, 2, 3, 4, max - 1, max }) {
            for (final long increment : new long[] { 1, 2, 3, max }) {
                final long expected = remaining <= 0 ? 0 : 1 + (remaining - 1) / increment;
                assertEquals(expected, InternalUtil.countSlidingWindows(remaining, increment, increment));
                assertEquals(BigInteger.valueOf(expected), InternalUtil.countSlidingWindows(BigInteger.valueOf(remaining), increment, increment));
            }
        }

        assertEquals(BigInteger.TWO, InternalUtil.countSlidingWindows(full.add(BigInteger.ONE), max, max));
        assertEquals(full, InternalUtil.countSlidingWindows(twice, 2, 2));
        assertEquals(full, InternalUtil.countSlidingWindows(twice, 3, 2));
        assertEquals(twice, InternalUtil.countSlidingWindows(twice, 1, 1));
    }

    private static Seq<Integer, RuntimeException> largeWindowSource(final String source) {
        final long max = Long.MAX_VALUE;
        return switch (source) {
            case "repeat" -> Seq.of(Iterators.repeatElements(List.of(1, 2), max));
            case "cycle" -> Seq.<Integer, RuntimeException> of(1, 2).cycled(max);
            case "concat" -> Seq.concat(Seq.repeat(1, max), Seq.repeat(2, max));
            case "flatMap" -> Seq.<Integer, RuntimeException> of(1, 2).flatMap(value -> Seq.repeat(value, max));
            case "skipNulls" -> Seq.of(Iterators.repeatElements(List.of(1, 2), max).skipNulls());
            default -> throw new AssertionError(source);
        };
    }

    @ParameterizedTest
    @ValueSource(strings = { "repeat", "cycle", "concat", "flatMap", "skipNulls" })
    void groupingCountsRawLengthsLargerThanLong(final String source) {
        final long max = Long.MAX_VALUE;
        assertEquals(max, largeWindowSource(source).split(2).count());
        assertEquals(max, largeWindowSource(source).sliding(3, 2, Collectors.counting()).count());
        assertEquals(max, largeWindowSource(source).step(2).count());
        assertEquals(max - 1, largeWindowSource(source).split(1).split(2, Collectors.counting()).skip(1).count());
        assertEquals(max, largeWindowSource(source).split(1).skip(max).count());
        assertEquals(0, largeWindowSource(source).step(2).skip(max).count());
        assertEquals(3, largeWindowSource(source).split(1).takeLast(3).count());

        try (Seq<List<Integer>, RuntimeException> seq = largeWindowSource(source).sliding(3, 2)) {
            final var iter = seq.iteratorEx();
            iter.next();
            assertEquals(max - 1, iter.count());
            assertFalse(iter.hasNext());
        }
    }

    @Test
    void aRealWindowCountOverflowLeavesTheFiniteCycleReadable() {
        try (Seq<List<Integer>, RuntimeException> seq = Seq.<Integer, RuntimeException> of(1, 2, 3).cycled(Long.MAX_VALUE).split(2)) {
            final var iter = seq.iteratorEx();
            assertThrows(ArithmeticException.class, iter::count);
            assertEquals(List.of(1, 2), iter.next());
        }
    }

    @Test
    void discardingWholeChunksAndStepsDoesNotReadTheNextPartialChunkOrGap() throws Exception {
        final Seq<Integer, RuntimeException> chunks = Seq.repeat(1, 17);
        final var chunkSource = chunks.iteratorEx();
        try (Seq<List<Integer>, RuntimeException> seq = chunks.split(4)) {
            final var iter = seq.iteratorEx();
            assertEquals(0, iter.skipBuffered(0));
            assertEquals(4, iter.skipBuffered(Long.MAX_VALUE));
            assertEquals(1, chunkSource.remainingForCount());
            assertEquals(List.of(1), iter.next());
        }

        final Seq<Integer, RuntimeException> steps = Seq.repeat(1, 17);
        final var stepSource = steps.iteratorEx();
        try (Seq<Integer, RuntimeException> seq = steps.step(4)) {
            final var iter = seq.iteratorEx();
            assertEquals(3, iter.skipBuffered(3));
            assertEquals(8, stepSource.remainingForCount());
            assertEquals(2, iter.skipBuffered(Long.MAX_VALUE));
            assertEquals(0, stepSource.remainingForCount());
        }

        final List<Integer> values = List.of(1, 2, 3);
        final long max = Long.MAX_VALUE;
        assertEquals(List.of(3, 3), Seq.of(Iterators.repeatElements(values, max)).split(2).skip(max).first().get());
        assertEquals(3, Seq.of(Iterators.repeatElements(values, max)).step(2).skip(max).first().get());
        assertTrue(Seq.of(Iterators.repeatElements(values, max)).step(3).skip(max).first().isEmpty());
    }

    @Test
    void discardingChunksStillCallsUserFactoriesAndRemembersCompletedChunksAfterFailures() throws Exception {
        final List<Integer> capacities = new ArrayList<>();
        final IntFunction<ArrayList<Integer>> supplier = capacity -> {
            capacities.add(capacity);
            return new ArrayList<>(capacity);
        };
        assertEquals(List.of(6, 7), Seq.range(0, 10).split(2, supplier).skip(3).first().get());
        assertEquals(4, capacities.size());

        final Seq<Integer, Exception> source = Seq.range(0, 10).onEach(value -> {
            if (value == 3) {
                throw new IllegalArgumentException();
            }
        });
        try (Seq<List<Integer>, Exception> seq = source.split(2).skip(2)) {
            final var iter = seq.iteratorEx();
            assertThrows(IllegalArgumentException.class, iter::hasNext);
            assertEquals(List.of(6, 7), iter.next());
        }
    }

    @Test
    public void testSliding() throws Exception {
        assertEquals(Arrays.asList(Arrays.asList(1, 2, 3), Arrays.asList(2, 3, 4), Arrays.asList(3, 4, 5)), Seq.of(1, 2, 3, 4, 5).sliding(3).toList());
        assertEquals(Arrays.asList(Arrays.asList(1, 2), Arrays.asList(3, 4), Arrays.asList(5, 6)), Seq.of(1, 2, 3, 4, 5, 6).sliding(2, 2).toList());
        assertEquals(Arrays.asList(Arrays.asList(1, 2), Arrays.asList(4, 5)), Seq.of(1, 2, 3, 4, 5, 6).sliding(2, 3).toList());
        assertEquals(Arrays.asList(Arrays.asList(1)), Seq.of(1).sliding(2, 1).toList());
        assertTrue(Seq.<Integer, Exception> empty().sliding(2).toList().isEmpty());
        assertEquals(Arrays.asList(Arrays.asList("c", "d"), Arrays.asList("d", "e")), Seq.of("a", "b", "c", "d", "e").sliding(2).skip(2).toList());
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1, 2, 3).sliding(0));
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1, 2, 3).sliding(2, 0));
        Seq<Integer, Exception> closed = Seq.of(1, 2, 3);
        closed.close();
        assertThrows(IllegalStateException.class, () -> closed.sliding(2, 1, IntFunctions.ofList()));
    }

    @Test
    public void testSliding_CollectionFactory() throws Exception {
        List<List<Integer>> windows = Seq.of(1, 2, 3, 4).sliding(2, 1, IntFunctions.ofList()).toList();
        assertEquals(Arrays.asList(Arrays.asList(1, 2), Arrays.asList(2, 3), Arrays.asList(3, 4)), windows);
        assertTrue(Seq.of(1, 2, 3, 4).sliding(2, 1, IntFunctions.ofLinkedList()).toList().get(0) instanceof LinkedList);
        assertEquals(new HashSet<>(Arrays.asList(1, 2)), Seq.of(1, 2, 3, 4).sliding(2, 1, HashSet::new).toList().get(0));
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1, 2, 3).sliding(2, 1, (java.util.function.IntFunction) null).toList());
    }

    @Test
    public void testSliding_Collector() throws Exception {
        assertEquals(Arrays.asList("1,2,3", "2,3,4", "3,4,5"),
                Seq.of(1, 2, 3, 4, 5).sliding(3, Collectors.mapping(String::valueOf, Collectors.joining(","))).toList());
        assertEquals(Arrays.asList(3L, 3L, 3L), Seq.of(1, 2, 3, 4, 5, 6, 7).sliding(3, 2, Collectors.counting()).toList());
        assertEquals(Arrays.asList(6, 12), Seq.of(1, 2, 3, 4, 5).sliding(3, 2, Collectors.summingInt(Integer::intValue)).toList());
        assertEquals(Arrays.asList("1,2", "4,5"), Seq.of(1, 2, 3, 4, 5, 6).map(String::valueOf).sliding(2, 3, Collectors.joining(",")).toList());
        assertEquals(Collections.singletonList("1"), Seq.of(1).map(String::valueOf).sliding(2, 1, Collectors.joining(",")).toList());
        assertTrue(Seq.<Integer, Exception> empty().sliding(2, Collectors.toList()).toList().isEmpty());
    }

    @Test
    public void testSliding_CountAfterPartialIteration() throws Exception {
        final Throwables.Iterator<List<Integer>, Exception> collectionWindows = Seq.<Integer, Exception> of(1, 2, 3, 4, 5, 6).sliding(2, 3).iteratorEx();
        assertEquals(Arrays.asList(1, 2), collectionWindows.next());
        assertEquals(1, collectionWindows.count());
        assertFalse(collectionWindows.hasNext());

        for (int sourceSize = 0; sourceSize <= 8; sourceSize++) {
            final List<Integer> source = new ArrayList<>();
            for (int i = 0; i < sourceSize; i++) {
                source.add(i);
            }
            for (int windowSize = 1; windowSize <= 4; windowSize++) {
                for (int increment = 1; increment <= 5; increment++) {
                    final List<List<Integer>> expected = Seq.<Integer, Exception> of(source).sliding(windowSize, increment).toList();
                    for (int consumed = 0; consumed <= expected.size(); consumed++) {
                        final Throwables.Iterator<List<Integer>, Exception> iter = Seq.<Integer, Exception> of(source)
                                .sliding(windowSize, increment)
                                .iteratorEx();
                        for (int i = 0; i < consumed; i++) {
                            assertEquals(expected.get(i), iter.next());
                        }
                        assertEquals(expected.size() - consumed, iter.count());
                        assertFalse(iter.hasNext());
                    }
                }
            }
        }
    }

    @Test
    public void testSlidingMap() throws Exception {
        assertEquals(Arrays.asList(3, 5, 7), Seq.of(1, 2, 3, 4).slidingMap((a, b) -> a + b).toList());
        assertEquals(Collections.singletonList("1null"),
                Seq.of(1).map(String::valueOf).slidingMap((a, b) -> (a == null ? "null" : a) + (b == null ? "null" : b)).toList());
        assertTrue(Seq.<Integer, Exception> empty().slidingMap((a, b) -> a + b).toList().isEmpty());
        assertEquals(Arrays.asList("12", "34", "5null"),
                Seq.of(1, 2, 3, 4, 5).map(String::valueOf).slidingMap(2, (a, b) -> (a == null ? "null" : a) + (b == null ? "null" : b)).toList());
        assertEquals(Arrays.asList("12", "34"),
                Seq.of(1, 2, 3, 4, 5).map(String::valueOf).slidingMap(2, true, (a, b) -> (a == null ? "null" : a) + (b == null ? "null" : b)).toList());
        assertEquals(Arrays.asList("cd", "de"), Seq.of("a", "b", "c", "d", "e").slidingMap((a, b) -> a + (b == null ? "" : b)).skip(2).toList());
    }

    @Test
    public void testSlidingMap_TriFunction() throws Exception {
        assertEquals(Arrays.asList(6, 9, 12), Seq.of(1, 2, 3, 4, 5).slidingMap((a, b, c) -> a + b + c).toList());
        assertEquals(Collections.singletonList("1nn"),
                Seq.of(1).slidingMap(2, (a, b, c) -> (a == null ? "n" : a) + "" + (b == null ? "n" : b) + "" + (c == null ? "n" : c)).toList());
        assertEquals(Arrays.asList("123", "345", "567"),
                Seq.of(1, 2, 3, 4, 5, 6, 7)
                        .slidingMap(2, (a, b, c) -> (a == null ? "n" : a) + "" + (b == null ? "n" : b) + "" + (c == null ? "n" : c))
                        .toList());
        assertEquals(Arrays.asList("123", "345"),
                Seq.of(1, 2, 3, 4, 5, 6)
                        .slidingMap(2, true, (a, b, c) -> (a == null ? "n" : a) + "" + (b == null ? "n" : b) + "" + (c == null ? "n" : c))
                        .toList());
        assertEquals(Arrays.asList(6, 15), Seq.of(1, 2, 3, 4, 5, 6, 7).slidingMap(3, true, (a, b, c) -> a + b + c).toList());
        assertTrue(Seq.of(1, 2).slidingMap(1, true, (a, b, c) -> a + b + c).toList().isEmpty());
    }
}
