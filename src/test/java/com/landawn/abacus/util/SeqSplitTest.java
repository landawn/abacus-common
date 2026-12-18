package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.landawn.abacus.exception.TooManyElementsException;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.stream.Collectors;

public class SeqSplitTest extends SeqTestSupport {

    // split

    @Test
    public void testSplit() throws Exception {
        List<List<Integer>> chunks = Seq.of(1, 2, 3, 4, 5, 6, 7).split(3).toList();
        assertEquals(Arrays.asList(Arrays.asList(1, 2, 3), Arrays.asList(4, 5, 6), Arrays.asList(7)), chunks);
        assertTrue(Seq.<Integer, Exception> empty().split(3).toList().isEmpty());
        assertEquals(Arrays.asList(Arrays.asList(1, 2)), Seq.of(1, 2).split(5).toList());
        assertEquals(Arrays.asList("1-2-3", "4-5-6", "7"),
                Seq.of(1, 2, 3, 4, 5, 6, 7).split(3, Collectors.mapping(String::valueOf, Collectors.joining("-"))).toList());
        assertEquals(new HashSet<>(Arrays.asList("a", "b")), Seq.of("a", "b", "c", "d", "e").split(2, IntFunctions.ofSet()).toList().get(0));
        assertEquals(Arrays.asList("1,2", "3,4", "5,6"), Seq.of(1, 2, 3, 4, 5, 6).split(2, Collectors.joining(",")).toList());
        assertEquals(Arrays.asList(Arrays.asList("d", "e")), Seq.of("a", "b", "c", "d", "e").split(3).skip(1).toList());
    }

    @Test
    public void testSplit_CharSequence() throws Exception {
        assertEquals(Arrays.asList("a", "b", "c"), Seq.split("a,b,c", ',').toList());
        assertEquals(Collections.singletonList(""), Seq.split("", ',').toList());
        assertEquals(Arrays.asList("a", "b", "c"), Seq.split("a::b::c", "::").toList());
        assertEquals(Arrays.asList("a", "b", "c"), Seq.split("a1b2c", Pattern.compile("\\d")).toList());
        assertEquals(Arrays.asList("a", "b", "c", "d"), Seq.split("a123b456c789d", Pattern.compile("\\d+")).toList());
        assertEquals(Arrays.asList("a", "b", "c", "d"), Seq.split("a.b.c.d", Pattern.compile("\\.")).toList());
    }

    @Test
    public void testSplit_Predicate() throws Exception {
        List<List<Integer>> chunks = Seq.of(1, 2, 3, 0, 4, 5, 0, 6).split(x -> x == 0).toList();
        assertEquals(Arrays.asList(Arrays.asList(1, 2, 3), Arrays.asList(0), Arrays.asList(4, 5), Arrays.asList(0), Arrays.asList(6)), chunks);
        assertEquals(Arrays.asList("3", "21", "11", "20"),
                Seq.of(1, 2, 10, 11, 5, 6, 20).split(x -> x < 10, Collectors.summingInt(x -> x)).map(String::valueOf).toList());
        assertEquals(new HashSet<>(Arrays.asList("a")), Seq.of("a", "ab", "abc", "d", "de").split(s -> s.length() > 1, Suppliers.ofSet()).toList().get(0));
        assertEquals(Arrays.asList("1,3,5", "2,4,6", "7,9"), Seq.of(1, 3, 5, 2, 4, 6, 7, 9).split(n -> n % 2 == 0, Collectors.joining(",")).toList());
        List<Optional<Integer>> maxValues = Seq.of(1, 3, 2, 8, 6, 4, 5, 7).split(n -> n > 4, Collectors.max()).toList();
        assertEquals(3, maxValues.get(0).get().intValue());
        assertEquals(8, maxValues.get(1).get().intValue());
    }

    // splitAt

    @Test
    void recursiveReadsCannotStealTheFirstPartOrItsBoundary() {
        for (final boolean positional : List.of(true, false)) {
            for (final String operation : List.of("read", "advance", "count")) {
                final AtomicInteger checked = new AtomicInteger();
                final AtomicReference<Throwables.Iterator<?, RuntimeException>> owner = new AtomicReference<>();
                final Seq<Integer, RuntimeException> source = Seq.<Integer, RuntimeException> of(1, 2, 3, 4).onEach(value -> {
                    if (value == 1) {
                        assertNestedReadRejected(owner.get());
                        checked.incrementAndGet();
                    }
                });
                try (var split = positional ? source.splitAt(2) : source.splitAt(value -> {
                    if (value == 2) {
                        assertNestedReadRejected(owner.get());
                        checked.incrementAndGet();
                    }
                    return value == 3;
                })) {
                    final var parts = split.iteratorEx();
                    owner.set(parts);
                    if ("count".equals(operation)) {
                        assertEquals(2, parts.count());
                    } else {
                        if ("advance".equals(operation)) {
                            parts.advance(1);
                        } else {
                            assertEquals(List.of(1, 2), parts.next().toList());
                        }
                        assertEquals(List.of(3, 4), parts.next().toList());
                    }
                    assertEquals(positional || "count".equals(operation) ? 1 : 2, checked.get());
                    assertEquals(0, parts.count());
                }
            }
        }
    }

    @Test
    void aPendingBoundaryCannotBeReadRecursivelyDuringATailCountOrSkip() {
        for (final boolean count : List.of(true, false)) {
            final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> owner = new AtomicReference<>();
            final Seq<Integer, RuntimeException> source = Seq.<Integer, RuntimeException> of(1, 2, 3, 4).onEach(value -> {
                if (value == 3) {
                    assertNestedReadRejected(owner.get());
                }
            });
            try (var split = source.splitAt(value -> value == 2)) {
                final var parts = split.iteratorEx();
                assertEquals(List.of(1), parts.next().toList());
                try (var tail = parts.next()) {
                    final var iter = tail.iteratorEx();
                    owner.set(iter);
                    if (count) {
                        assertEquals(3, iter.count());
                    } else {
                        iter.advance(2);
                        assertEquals(List.of(4), iter.toList());
                    }
                }
            }
        }
    }

    private static void assertNestedReadRejected(final Throwables.Iterator<?, RuntimeException> iter) {
        assertThrows(IllegalStateException.class, iter::hasNext);
        assertThrows(IllegalStateException.class, iter::next);
        assertThrows(IllegalStateException.class, iter::count);
        assertThrows(IllegalStateException.class, () -> iter.advance(1));
    }

    @Test
    void retryingAPartialPrefixSkipStopsAtTheOriginalBoundary() {
        for (final boolean retrySkip : List.of(true, false)) {
            final java.util.Iterator<Integer> input = new java.util.Iterator<>() {
                private int next = 1;
                private boolean failed;

                @Override
                public boolean hasNext() {
                    return next <= 4;
                }

                @Override
                public Integer next() {
                    if (next == 2 && !failed) {
                        failed = true;
                        throw new IllegalArgumentException();
                    }
                    return next++;
                }
            };
            try (var seq = Seq.<Integer, RuntimeException> of(input).splitAt(3)) {
                final var parts = seq.iteratorEx();
                assertThrows(IllegalArgumentException.class, () -> parts.advance(1));
                if (retrySkip) {
                    parts.advance(1);
                } else {
                    assertEquals(List.of(2, 3), parts.next().toList());
                }
                assertEquals(List.of(4), parts.next().toList());
            }
        }
    }

    private static final class InterruptedSource implements java.util.Iterator<Integer> {
        private final int failAt;
        private final boolean failOnProbe;
        private int next = 1;
        private boolean failed;

        InterruptedSource(final int failAt, final boolean failOnProbe) {
            this.failAt = failAt;
            this.failOnProbe = failOnProbe;
        }

        private void failOnce(final boolean probe) {
            if (!failed && probe == failOnProbe && next == failAt) {
                failed = true;
                throw new IllegalArgumentException();
            }
        }

        @Override
        public boolean hasNext() {
            failOnce(true);
            return next <= 9;
        }

        @Override
        public Integer next() {
            failOnce(false);
            if (next > 9) {
                throw new NoSuchElementException();
            }
            return next++;
        }
    }

    private static Seq<Integer, RuntimeException> adaptForSplit(final InterruptedSource reader, final String stage) {
        final Seq<Integer, RuntimeException> source = Seq.of(reader);
        return switch (stage) {
            case "limit" -> source.limit(9);
            case "skip" -> source.skip(1);
            case "skipLast" -> source.skipLast(1);
            case "mapFirst" -> source.mapFirst(value -> value);
            case "fallback" -> source.appendIfEmpty(0);
            case "cycle" -> source.cycled(2);
            case "unbounded" -> source.cycled().limit(9);
            case "tail" -> source.splitAt(value -> true).skip(1).first().get();
            case "defer" -> Seq.defer(() -> source);
            case "deferredIterator" -> Seq.of(Throwables.Iterator.defer(source::iteratorEx));
            default -> throw new AssertionError(stage);
        };
    }

    @ParameterizedTest
    @ValueSource(strings = { "limit", "skip", "skipLast", "mapFirst", "fallback", "cycle", "unbounded", "tail", "defer", "deferredIterator" })
    void aRetriedPrefixSkipCountsReadsThroughAdapters(final String stage) {
        final List<Integer> expected = adaptForSplit(new InterruptedSource(-1, false), stage).toList();
        for (final boolean retrySkip : List.of(true, false)) {
            for (final boolean failOnProbe : List.of(true, false)) {
                try (var split = adaptForSplit(new InterruptedSource(3, failOnProbe), stage).splitAt(4)) {
                    final var parts = split.iteratorEx();
                    assertThrows(IllegalArgumentException.class, () -> parts.advance(1));
                    if (retrySkip) {
                        parts.advance(1);
                    } else {
                        parts.next().close();
                    }
                    assertEquals(expected.subList(4, expected.size()), parts.next().toList());
                }
            }
        }
    }

    @Test
    void aSplitWalkResumesAnInterruptedStrideAndOverlapWithoutCallingSkippedCollectors() {
        for (final int increment : List.of(1, 2, 3, 4)) {
            for (final int failedValue : List.of(2, Math.max(3, increment) + 1)) {
                final List<Integer> calls = new ArrayList<>();
                final Seq<Integer, RuntimeException> source = Seq.of(new InterruptedSource(failedValue, true));
                final Seq<List<Integer>, RuntimeException> windows = source.sliding(3, increment, Collectors.mapping(value -> {
                    calls.add(value);
                    return value;
                }, Collectors.toList()));
                try (var split = windows.splitAt(2)) {
                    final var parts = split.iteratorEx();
                    assertThrows(IllegalArgumentException.class, () -> parts.advance(1));
                    parts.advance(1);
                    assertTrue(calls.isEmpty());
                    assertEquals(Seq.<RuntimeException> rangeClosed(1, 9).sliding(3, increment).skip(2).toList(), parts.next().toList());
                }
            }
        }
    }

    @Test
    void aSplitWalkFollowsDeepSuppliersButKeepsCustomBulkSkips() {
        final AtomicInteger opens = new AtomicInteger();
        final List<Long> advances = new ArrayList<>();
        final Throwables.Iterator<Integer, RuntimeException> input = new Throwables.Iterator<>() {
            @Override
            public boolean hasNext() {
                return advances.isEmpty();
            }

            @Override
            public Integer next() {
                throw new AssertionError("A delegated bulk skip should reach advance");
            }

            @Override
            public void advance(final long n) {
                advances.add(n);
            }
        };
        Seq<Integer, RuntimeException> source = Seq.of(Throwables.Iterator.defer(() -> {
            opens.incrementAndGet();
            return input;
        }));
        for (int i = 0; i < 10_000; i++) {
            final var previous = source;
            source = Seq.defer(() -> previous);
        }
        try (var split = source.splitAt(Integer.MAX_VALUE)) {
            final var parts = split.iteratorEx();
            parts.advance(0);
            assertEquals(0, opens.get());
            parts.advance(1);
            assertEquals(1, opens.get());
            assertEquals(List.of((long) Integer.MAX_VALUE), advances);
            assertTrue(parts.next().toList().isEmpty());
        }
    }

    @Test
    void aSplitWalkRejectsCyclesAcrossDifferentLazyAdapters() {
        final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> link = new AtomicReference<>();
        final Seq<Integer, RuntimeException> source = Seq.defer(() -> Seq.of(Throwables.Iterator.defer(link::get)));
        link.set(source.iteratorEx());
        try (var split = source.splitAt(1)) {
            final var parts = split.iteratorEx();
            assertThrows(IllegalStateException.class, () -> parts.advance(1));
        }
    }

    @Test
    void aFailedSkipAfterAFailedPredicateKeepsTheStoredPrefix() {
        final AtomicInteger attempts = new AtomicInteger();
        try (var seq = Seq.<Integer, RuntimeException> of(1, 2, 3, 4).splitAt(value -> {
            if (value == 3 && attempts.incrementAndGet() < 3) {
                throw new IllegalArgumentException();
            }
            return value == 3;
        })) {
            final var parts = seq.iteratorEx();
            assertThrows(IllegalArgumentException.class, parts::next);
            assertThrows(IllegalArgumentException.class, () -> parts.advance(1));
            assertEquals(List.of(1, 2), parts.next().toList());
            assertEquals(List.of(3, 4), parts.next().toList());
        }
    }

    @Test
    void countingTwoPartsDoesNotRequireTheInputLengthToFitInALong() {
        final long max = Long.MAX_VALUE;
        for (final boolean positional : List.of(true, false)) {
            final AtomicInteger reads = new AtomicInteger();
            final AtomicInteger closes = new AtomicInteger();
            final Seq<Integer, RuntimeException> cycle = Seq.<Integer, RuntimeException> of(1, 2)
                    .onEach(value -> reads.incrementAndGet())
                    .cycled(max)
                    .onClose(closes::incrementAndGet);
            assertEquals(2, (positional ? cycle.splitAt(1) : cycle.splitAt(value -> value == 2)).count());
            assertEquals(2, reads.get());
            assertEquals(1, closes.get());

            final Seq<Integer, RuntimeException> runs = Seq.of(Iterators.repeatElements(List.of(1, 2), max));
            assertEquals(2, (positional ? runs.splitAt(1) : runs.splitAt(value -> true)).count());

            final Seq<Integer, RuntimeException> concatenated = Seq.concat(Seq.repeat(1, max), Seq.repeat(2, max));
            assertEquals(1, (positional ? concatenated.splitAt(1) : concatenated.splitAt(value -> true)).skip(1).count());
        }
    }

    @Test
    void closingAnOuterCountStopsAnElementByElementDrain() {
        for (final boolean positional : List.of(true, false)) {
            final AtomicReference<Seq<Seq<Integer, RuntimeException>, RuntimeException>> owner = new AtomicReference<>();
            final AtomicInteger reads = new AtomicInteger();
            final Seq<Integer, RuntimeException> source = Seq.<RuntimeException> range(0, 5_000).onEach(value -> {
                if (reads.incrementAndGet() == 1) {
                    owner.get().close();
                }
            });
            final var split = positional ? source.splitAt(2) : source.splitAt(value -> false);
            owner.set(split);
            split.count();
            assertTrue(reads.get() > 0 && reads.get() <= 1_024);
        }
    }

    @Test
    void theFirstPartTransfersItsListOrReleasesConsumedEntries() throws Exception {
        for (final boolean readFirst : List.of(true, false)) {
            final Object marker = new Object();
            try (var split = Seq.of(marker, null, 3).splitAt(2);
                 var head = split.iteratorEx().next()) {
                final var input = head.iteratorEx();
                final var storage = input.getClass().getSuperclass().getDeclaredField("array");
                storage.setAccessible(true);
                final List<?> values = (List<?>) storage.get(input);
                if (readFirst) {
                    assertSame(marker, input.next());
                    assertNull(values.get(0));
                    assertEquals(Collections.singletonList(null), input.toList());
                } else {
                    assertSame(values, input.toList());
                    assertEquals(Arrays.asList(marker, null), values);
                }
                assertNull(storage.get(input));
            }
        }
    }

    @Test
    void advancingTheFirstPartAfterClosingItsParentReleasesOnlySkippedReferences() throws Exception {
        for (final boolean positional : List.of(true, false)) {
            final Object marker = new Object();
            final Object[] source = { 1, marker, marker, 4, 5 };
            final var split = positional ? Seq.of(source).splitAt(4) : Seq.of(source).splitAt(value -> Integer.valueOf(5).equals(value));
            try (var head = split.first().get()) {
                final var input = head.iteratorEx();
                final var storage = input.getClass().getSuperclass().getDeclaredField("array");
                storage.setAccessible(true);
                final List<?> values = (List<?>) storage.get(input);
                assertEquals(1, input.next());
                input.advance(2);
                assertEquals(Arrays.asList(null, null, null, 4), values);
                assertEquals(List.of(4), input.toList());
                assertNull(storage.get(input));
                assertSame(marker, source[1]);
                assertSame(marker, source[2]);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = { "count", "close", "skipped", "both", "buffered", "delivered", "deliveredBuffered", "callback" })
    void aNestedPrefixKeepsItsPartsUntilDelivery(final String operation) {
        final AtomicInteger closes = new AtomicInteger();
        final var parts = Seq.<Integer, RuntimeException> of(1, 2, 3).onClose(closes::incrementAndGet).splitAt(1).reversed();
        if ("callback".equals(operation)) {
            final List<Seq<Integer, RuntimeException>> observed = new ArrayList<>();
            parts.splitAt(part -> {
                observed.add(part);
                return false;
            }).first().get().close();
            assertEquals(0, closes.get());
            assertEquals(List.of(2, 3), observed.get(0).toList());
            assertEquals(List.of(1), observed.get(1).toList());
        } else {
            final var outer = parts.splitAt(1);
            switch (operation) {
                case "count" -> assertEquals(1, outer.first().get().count());
                case "close" -> outer.first().get().close();
                case "skipped" -> assertTrue(outer.first().get().skip(1).toList().isEmpty());
                case "both" -> assertTrue(outer.reversed().join(",").contains(","));
                case "buffered" -> assertEquals(2, outer.buffered(1).count());
                case "delivered", "deliveredBuffered" -> {
                    final var prefix = ("delivered".equals(operation) ? outer : outer.buffered(1)).first().get();
                    assertEquals(0, closes.get());
                    final var tail = prefix.onlyOne().get();
                    assertEquals(0, closes.get());
                    assertEquals(List.of(2, 3), tail.toList());
                }
                default -> throw new AssertionError(operation);
            }
        }
        assertEquals(1, closes.get());
    }

    @Test
    void aPrivateNestedBufferClosesBothChildrenWhenCleanupFails() {
        final var first = new IllegalStateException("outer tail");
        final var second = new IllegalArgumentException("inner tail");
        final var parts = Seq.<Integer, RuntimeException> of(1, 2, 3).onClose(() -> {
            throw second;
        }).splitAt(1).reversed().onClose(() -> {
            throw first;
        });
        // Reversing the outer parts puts their live tail before the prefix
        // which itself owns the inner tail. Both are consumed privately.
        final var nested = parts.splitAt(1).reversed();
        assertSame(first, assertThrows(IllegalStateException.class, () -> nested.join(",")));
        assertArrayEquals(new Throwable[] { second }, first.getSuppressed());
        nested.close();
    }

    @ParameterizedTest
    @ValueSource(strings = { "retry", "skip", "close" })
    void aFailedBufferedEndProbeKeepsThePartlyReadPrefix(final String operation) {
        final AtomicInteger closes = new AtomicInteger();
        final IllegalStateException failure = new IllegalStateException("end of buffer");
        final var parts = Seq.<Integer, RuntimeException> of(1, 2, 3).onClose(closes::incrementAndGet).splitAt(1).skip(1).onClose(() -> {
            throw failure;
        }).buffered(1);

        Seq<Integer, RuntimeException> delivered = null;
        try (var outer = parts.splitAt(2)) {
            final var cursor = outer.iteratorEx();
            assertSame(failure, assertThrows(IllegalStateException.class, cursor::next));
            assertEquals(0, closes.get());
            if ("retry".equals(operation)) {
                delivered = cursor.next().onlyOne().get();
            } else if ("skip".equals(operation)) {
                cursor.advance(1);
                assertEquals(0, cursor.next().count());
            }
        }
        if (delivered != null) {
            assertEquals(0, closes.get());
            assertEquals(List.of(2, 3), delivered.toList());
        }
        assertEquals(1, closes.get());
    }

    @ParameterizedTest
    @ValueSource(strings = { "min", "max", "kth", "minBy", "maxBy", "top", "sorted", "percentiles", "nested", "buffered" })
    void closeFailureReclaimsAChildThatNeverReachedAComparatorOrCaller(final String operation) {
        final IllegalStateException outer = new IllegalStateException("outer close");
        final IllegalArgumentException inner = new IllegalArgumentException("unclaimed tail");
        final var parts = Seq.<Integer, RuntimeException> of(1, 2, 3).onClose(() -> {
            throw inner;
        }).splitAt(1).skip(1).onClose(() -> {
            throw outer;
        });

        final Comparator<Seq<Integer, RuntimeException>> order = (a, b) -> {
            throw new AssertionError("singleton compared");
        };
        final IllegalStateException failure = assertThrows(IllegalStateException.class, () -> {
            switch (operation) {
                case "min" -> parts.min(order);
                case "max" -> parts.max(order);
                case "kth" -> parts.kthLargest(1, order);
                case "minBy" -> parts.minBy(Object::hashCode);
                case "maxBy" -> parts.maxBy(Object::hashCode);
                case "top" -> parts.top(1, order).first();
                case "sorted" -> parts.sorted(order).toList();
                case "percentiles" -> parts.percentiles(order);
                case "nested" -> parts.splitAt(1).first();
                case "buffered" -> parts.buffered(1).splitAt(2).first();
                default -> throw new AssertionError(operation);
            }
        });
        assertSame(outer, failure);
        assertArrayEquals(new Throwable[] { inner }, failure.getSuppressed());
        parts.close();
    }

    @ParameterizedTest
    @ValueSource(strings = { "min", "max", "minBy", "maxBy", "kth", "top", "sorted", "sortBy", "percentiles", "throwing", "nested", "buffered" })
    void theComparatorKeepsBothChildrenEvenWhenItsResultIsDiscarded(final String operation) {
        final AtomicInteger closes = new AtomicInteger();
        final var parts = Seq.<Integer, RuntimeException> of(1, 2, 3).onClose(closes::incrementAndGet).splitAt(1);
        final List<Seq<Integer, RuntimeException>> compared = new ArrayList<>();
        final java.util.function.Function<Seq<Integer, RuntimeException>, Integer> key = child -> {
            compared.add(child);
            return compared.size();
        };
        final Comparator<Seq<Integer, RuntimeException>> order = (a, b) -> {
            compared.add(a);
            compared.add(b);
            if ("throwing".equals(operation)) {
                throw new IllegalStateException("compared");
            }
            return 0;
        };
        switch (operation) {
            case "min" -> assertSame(parts.min(order).get(), compared.get(1));
            case "max" -> assertSame(parts.max(order).get(), compared.get(1));
            case "minBy" -> assertSame(parts.minBy(key).get(), compared.get(0));
            case "maxBy" -> assertSame(parts.maxBy(key).get(), compared.get(1));
            case "kth" -> assertTrue(parts.kthLargest(3, order).isEmpty());
            case "top" -> assertEquals(1, parts.top(1, order).count());
            case "sorted" -> assertEquals(2, parts.sorted(order).count());
            case "sortBy" -> assertEquals(2, parts.sortedByInt(part -> {
                compared.add(part);
                return 0;
            }).buffered(1).reversed().count());
            case "percentiles" -> assertTrue(parts.percentiles(order).isPresent());
            case "throwing" -> assertThrows(IllegalStateException.class, () -> parts.top(1, order).count());
            case "nested" -> parts.sorted(order).splitAt(2).first().get().close();
            case "buffered" -> parts.sorted(order).takeLast(2).buffered(1).reversed().join(",");
            default -> throw new AssertionError(operation);
        }
        assertEquals(0, closes.get());
        assertEquals(2, compared.size());
        assertEquals(List.of(1), compared.get(1).toList());
        assertEquals(List.of(2, 3), compared.get(0).toList());
        assertEquals(1, closes.get());
    }

    @ParameterizedTest
    @ValueSource(strings = { "min", "max", "sort", "int", "long", "double", "reverse", "revInt", "revLong", "revDouble" })
    void aFailingKeyMapperTakesOnlyTheChildItReceived(final String operation) {
        final AtomicInteger closes = new AtomicInteger();
        final var split = Seq.<Integer, RuntimeException> of(1, 2, 3).onClose(closes::incrementAndGet).splitAt(1);
        // The reversed primitive comparators extract the right-hand key first.
        // Arrange for every variant to expose only the non-owning part.
        final var parts = switch (operation) {
            case "revInt", "revLong", "revDouble" -> split;
            default -> split.reversed();
        };
        final AtomicReference<Seq<Integer, RuntimeException>> exposed = new AtomicReference<>();
        final java.util.function.Function<Seq<Integer, RuntimeException>, Integer> key = part -> {
            exposed.set(part);
            throw new IllegalArgumentException("key");
        };
        assertThrows(IllegalArgumentException.class, () -> {
            switch (operation) {
                case "min" -> parts.minBy(key);
                case "max" -> parts.maxBy(key);
                case "sort" -> parts.sortedBy(key).count();
                case "int" -> parts.sortedByInt(key::apply).count();
                case "long" -> parts.sortedByLong(key::apply).count();
                case "double" -> parts.sortedByDouble(key::apply).count();
                case "reverse" -> parts.reverseSortedBy(key).count();
                case "revInt" -> parts.reverseSortedByInt(key::apply).count();
                case "revLong" -> parts.reverseSortedByLong(key::apply).count();
                case "revDouble" -> parts.reverseSortedByDouble(key::apply).count();
                default -> throw new AssertionError(operation);
            }
        });
        assertEquals(1, closes.get());
        assertEquals(List.of(1), exposed.get().toList());
    }

    @ParameterizedTest
    @ValueSource(strings = { "percentiles", "sorted", "reverseSorted", "top", "min", "max", "rank" })
    void failedNaturalOrderingPreservesTheUnclaimedTailCloseFailure(final String operation) {
        final var cleanup = new IllegalStateException("close unclaimed tail");
        final var parts = Seq.<Integer, RuntimeException> of(1, 2, 3).onClose(() -> {
            throw cleanup;
        }).splitAt(1);
        @SuppressWarnings({ "unchecked", "rawtypes" })
        final Comparator<Seq<Integer, RuntimeException>> nullsLast = (Comparator) Comparators.nullsLast();
        final var failure = assertThrows(ClassCastException.class, () -> {
            switch (operation) {
                case "percentiles" -> parts.percentiles();
                case "sorted" -> parts.sorted(nullsLast).toList();
                case "reverseSorted" -> parts.reverseSorted().toList();
                case "top" -> parts.top(2, nullsLast).count();
                case "min" -> parts.min(nullsLast);
                case "max" -> parts.max(nullsLast);
                case "rank" -> parts.kthLargest(1, nullsLast);
                default -> throw new AssertionError(operation);
            }
        });
        assertArrayEquals(new Throwable[] { cleanup }, failure.getSuppressed());
    }

    @Test
    void standardOrderingAndUnreachableRanksDoNotExposeAPart() {
        final AtomicInteger closes = new AtomicInteger();
        final var source = Seq.<Integer, RuntimeException> of(1, 2, 3).onClose(closes::incrementAndGet);
        @SuppressWarnings({ "rawtypes", "unchecked" })
        final Comparator<Seq<Integer, RuntimeException>> natural = (Comparator) Comparator.naturalOrder();
        assertThrows(ClassCastException.class, () -> source.splitAt(1).max(natural));
        assertEquals(1, closes.get());

        final var single = Seq.<Integer, RuntimeException> of(4, 5).onClose(closes::incrementAndGet).splitAt(1).skip(1);
        assertTrue(single.kthLargest(2, (a, b) -> 0).isEmpty());
        assertEquals(2, closes.get());
    }

    @ParameterizedTest
    @ValueSource(strings = { "first", "last", "only", "array", "typed", "list", "set", "multiset", "generator", "arrayStore" })
    void aFailedTerminalHandoffClosesTheUnclaimedTailAndSuppressesItsFailure(final String operation) {
        final AtomicInteger closes = new AtomicInteger();
        final IllegalArgumentException outer = new IllegalArgumentException("outer");
        final IllegalStateException inner = new IllegalStateException("inner");
        final Seq<Integer, RuntimeException> source = Seq.<Integer, RuntimeException> of(1, 2).onClose(() -> {
            closes.incrementAndGet();
            throw inner;
        });
        final var split = source.splitAt(value -> value == 2);
        final var parts = switch (operation) {
            case "first" -> split.reversed();
            case "only" -> split.skip(1);
            case "typed" -> split.takeLast(1);
            default -> split;
        };
        if (!"generator".equals(operation) && !"arrayStore".equals(operation)) {
            parts.onClose(() -> {
                throw outer;
            });
        }

        final RuntimeException failure = assertThrows(RuntimeException.class, () -> {
            switch (operation) {
                case "first" -> parts.first();
                case "last" -> parts.last();
                case "only" -> parts.onlyOne();
                case "array" -> parts.toArray();
                case "typed" -> parts.toArray(Seq[]::new);
                case "list" -> parts.toList();
                case "set" -> parts.toSet();
                case "multiset" -> parts.toMultiset();
                case "generator" -> parts.toArray(n -> {
                    throw outer;
                });
                case "arrayStore" -> parts.toArray(String[]::new);
                default -> throw new AssertionError(operation);
            }
        });
        if ("arrayStore".equals(operation)) {
            assertTrue(failure instanceof ArrayStoreException);
        } else {
            assertSame(outer, failure);
        }
        assertArrayEquals(new Throwable[] { inner }, failure.getSuppressed());
        parts.close();
        assertEquals(1, closes.get());
    }

    @ParameterizedTest
    @ValueSource(strings = { "join", "joinTo", "print", "any", "all", "none", "duplicates", "percentiles", "sorted", "reverseSorted", "dataset", "columns" })
    void formattingAndMembershipTestsKeepPrivateSplitPartsUnderTerminalOwnership(final String operation) {
        final AtomicInteger closes = new AtomicInteger();
        final var source = Seq.<Integer, RuntimeException> of(1, 2, 3).onClose(closes::incrementAndGet);
        try (var parts = source.splitAt(value -> value == 2).reversed().limit(2)) {
            switch (operation) {
                case "join" -> assertTrue(parts.join(",").contains(","));
                case "joinTo" -> assertTrue(parts.joinTo(Joiner.with("|")).toString().contains("|"));
                case "print" -> parts.println();
                case "any" -> assertFalse(parts.containsAny(Seq.empty(), Seq.empty()));
                case "all" -> assertFalse(parts.containsAll(List.of(Seq.empty(), Seq.empty())));
                case "none" -> assertTrue(parts.containsNone(Seq.empty()));
                case "duplicates" -> assertFalse(parts.containsDuplicates());
                case "percentiles" -> assertThrows(ClassCastException.class, parts::percentiles);
                case "sorted" -> assertThrows(ClassCastException.class, () -> parts.sorted().toArray());
                case "reverseSorted" -> assertThrows(ClassCastException.class, () -> parts.reverseSorted().first());
                case "dataset" -> assertThrows(IllegalArgumentException.class, parts::toDataset);
                case "columns" -> assertThrows(IllegalArgumentException.class, () -> parts.toDataset(List.of("a", "b")));
                default -> throw new AssertionError(operation);
            }
        }
        assertEquals(1, closes.get());
    }

    @Test
    void failingToAppendTheSecondPartPreservesTheAppendFailure() {
        final var closeFailure = new IllegalStateException("cleanup");
        final var source = Seq.<Integer, RuntimeException> of(1, 2).onClose(() -> {
            throw closeFailure;
        });
        final Joiner joiner = Joiner.with(",");
        joiner.close();
        final var parts = source.splitAt(1).skip(1);
        final var failure = assertThrows(IllegalStateException.class, () -> parts.joinTo(joiner));
        assertArrayEquals(new Throwable[] { closeFailure }, failure.getSuppressed());
    }

    @Test
    void partsReturnedInADatasetOrSeenByACallbackRemainOpen() {
        final AtomicInteger closes = new AtomicInteger();
        final var source = Seq.<Integer, RuntimeException> of(1, 2, 3).onClose(closes::incrementAndGet);
        final var dataset = source.splitAt(1).toDataset(List.of("part"));
        assertEquals(0, closes.get());
        for (final var part : dataset.<Seq<Integer, RuntimeException>> getColumn("part")) {
            part.close();
        }
        assertEquals(1, closes.get());

        final AtomicReference<Seq<Integer, RuntimeException>> seen = new AtomicReference<>();
        Seq.<Integer, RuntimeException> of(1, 2, 3).onClose(closes::incrementAndGet).splitAt(1).onEach(seen::set).join(",");
        assertEquals(1, closes.get());
        assertEquals(List.of(2, 3), seen.get().toList());
        assertEquals(2, closes.get());

        final var values = Seq.<Integer, RuntimeException> of(4, 5, 6).onClose(closes::incrementAndGet);
        final var compared = new HashSet<Seq<Integer, RuntimeException>>();
        values.splitAt(1).sorted((left, right) -> {
            compared.add(left);
            compared.add(right);
            return 0;
        }).join(",");
        assertEquals(2, closes.get());
        assertEquals(2, compared.size());
        final var rows = compared.stream().map(Seq::toList).toList();
        assertTrue(rows.contains(List.of(4)) && rows.contains(List.of(5, 6)));
        assertEquals(3, closes.get());
    }

    @Test
    void aFailedShuffleHasNoFutureRecipientEvenOnManualIteration() {
        final AtomicInteger closes = new AtomicInteger();
        final Seq<Integer, RuntimeException> source = Seq.<Integer, RuntimeException> of(1, 2).onClose(closes::incrementAndGet);
        try (var parts = source.splitAt(1).shuffled(new Random() {
            @Override
            public int nextInt(final int bound) {
                throw new IllegalArgumentException();
            }
        })) {
            final var iterator = parts.iteratorEx();
            assertThrows(IllegalArgumentException.class, iterator::hasNext);
            assertEquals(1, closes.get());
            assertThrows(IllegalStateException.class, iterator::hasNext);
        }
        assertEquals(1, closes.get());
    }

    @ParameterizedTest
    @ValueSource(strings = { "skip", "skipMore", "step", "limitSkip", "limitCount", "indexedCount", "skipLast", "skipAll", "takeLast", "takeLastSkip",
            "nestedTail", "nestedCount", "steppedTail", "steppedCount" })
    void discardedSplitTailsNeverTakeOwnershipAwayFromTheCaller(final String mode) {
        for (final boolean positional : List.of(true, false)) {
            final AtomicInteger closes = new AtomicInteger();
            final Seq<Integer, RuntimeException> source = Seq.<Integer, RuntimeException> of(1, 2, 3, 4).onClose(closes::incrementAndGet);
            try (var split = positional ? source.splitAt(2) : source.splitAt(value -> value == 3)) {
                switch (mode) {
                    case "skip" -> assertTrue(split.skip(2).toList().isEmpty());
                    case "skipMore" -> assertTrue(split.skip(3).first().isEmpty());
                    case "step" -> assertEquals(List.of(List.of(1, 2)), split.step(2).map(Seq::toList).toList());
                    case "limitSkip" -> assertTrue(split.limit(2).skip(2).toList().isEmpty());
                    case "limitCount" -> assertEquals(2, split.limit(2).count());
                    case "indexedCount" -> assertEquals(2, split.indexed().count());
                    case "skipLast" -> assertEquals(List.of(List.of(1, 2)), split.limit(2).skipLast(1).map(Seq::toList).toList());
                    case "skipAll" -> assertTrue(split.skipLast(2).toList().isEmpty());
                    case "takeLast" -> assertEquals(List.of(1, 2), split.takeLast(2).first().get().toList());
                    case "takeLastSkip" -> assertTrue(split.skip(1).takeLast(1).skip(1).toList().isEmpty());
                    case "nestedTail" -> assertTrue(split.takeLast(1).takeLast(1).skipLast(1).toList().isEmpty());
                    case "nestedCount" -> assertEquals(1, split.takeLast(2).takeLast(2).limit(2).sliding(2).count());
                    case "steppedTail", "steppedCount" -> {
                        final var iter = split.iteratorEx();
                        final var stepped = split.step(2);
                        iter.next().close();
                        if ("steppedTail".equals(mode)) {
                            assertTrue(stepped.skipLast(1).toList().isEmpty());
                        } else {
                            assertEquals(1, stepped.indexed().count());
                        }
                    }
                    default -> throw new AssertionError(mode);
                }
            }
            assertEquals(1, closes.get());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = { "reversed", "rotated", "shuffled", "last", "only", "onlyReversed", "takeLast", "skipLast", "nested", "failedArray" })
    void reorderedPartsCloseAnyDiscardedSecondPart(final String mode) {
        for (final boolean positional : List.of(false, true)) {
            final AtomicInteger closes = new AtomicInteger();
            final Seq<Integer, RuntimeException> source = Seq.<Integer, RuntimeException> of(1, 2, 3, 4).onClose(closes::incrementAndGet);
            try (var split = positional ? source.splitAt(2) : source.splitAt(value -> value == 3)) {
                switch (mode) {
                    case "reversed" -> assertEquals(List.of(1, 2), split.reversed().skip(1).first().get().toList());
                    case "rotated" -> assertTrue(split.rotated(1).skip(2).toList().isEmpty());
                    case "shuffled" -> assertEquals(2, split.shuffled(new Random(42)).count());
                    case "last" -> assertEquals(List.of(1, 2), split.reversed().limit(2).last().get().toList());
                    case "only" -> assertThrows(TooManyElementsException.class, split::onlyOne);
                    case "onlyReversed" -> assertThrows(TooManyElementsException.class, split.reversed()::onlyOne);
                    case "takeLast" -> assertEquals(List.of(1, 2), split.reversed().takeLast(1).first().get().toList());
                    case "skipLast" -> assertTrue(split.reversed().skipLast(1).skip(1).toList().isEmpty());
                    case "nested" -> assertTrue(split.rotated(1).skipLast(1).takeLast(1).limit(1).skip(1).toList().isEmpty());
                    case "failedArray" -> assertThrows(ArrayStoreException.class, () -> split.reversed().toArray(String[]::new));
                    default -> throw new AssertionError(mode);
                }
            }
            assertEquals(1, closes.get());
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void aReorderedSplitTransfersOnlyThePartsActuallyDelivered() {
        for (final String mode : List.of("first", "array", "manual", "nested", "peek")) {
            final AtomicInteger closes = new AtomicInteger();
            final Seq<Integer, RuntimeException> source = Seq.<Integer, RuntimeException> of(1, 2, 3, 4).onClose(closes::incrementAndGet);
            final Seq<Integer, RuntimeException> tail;
            try (var split = source.splitAt(2)) {
                switch (mode) {
                    case "first" -> tail = split.reversed().first().get();
                    case "array" -> tail = split.reversed().toArray(Seq[]::new)[0];
                    case "manual" -> {
                        try (var reversed = split.reversed()) {
                            final var it = reversed.iteratorEx();
                            tail = it.next();
                            it.advance(1);
                        }
                    }
                    case "nested" -> tail = split.rotated(1).skipLast(1).takeLast(1).onlyOne().get();
                    case "peek" -> {
                        final AtomicReference<Seq<Integer, RuntimeException>> exposed = new AtomicReference<>();
                        split.onEach(exposed::set).reversed().skip(1).count();
                        tail = exposed.get();
                    }
                    default -> throw new AssertionError(mode);
                }
            }
            assertEquals(0, closes.get());
            assertEquals(List.of(3, 4), tail.toList());
            assertEquals(1, closes.get());
        }
    }

    @Test
    void countingAfterTailAndSkipKeepsTheBulkCountOfBothSplitParts() {
        for (final int n : List.of(1, 2, 3)) {
            final List<Integer> reads = new ArrayList<>();
            final Seq<Integer, RuntimeException> source = Seq.<Integer, RuntimeException> of(1, 2, 3, 4).onEach(reads::add);
            final var split = source.splitAt(value -> {
                throw new AssertionError("A count of both parts does not need the boundary");
            });
            assertEquals(Math.min(2, n) - 1, split.takeLast(n).skip(1).count());
            assertEquals(List.of(1, 2, 3, 4), reads);
        }
    }

    @Test
    void skippedSplitPrefixesUseTheSourceAdvanceAndTheDeliveredTailRemainsOpen() {
        for (final String mode : List.of("skip", "takeLast", "skipLast")) {
            final AtomicInteger closes = new AtomicInteger();
            final Seq<Integer, RuntimeException> source = Seq.<Integer, RuntimeException> repeat(7, Integer.MAX_VALUE + 2L).onClose(closes::incrementAndGet);
            try (var split = source.splitAt(Integer.MAX_VALUE)) {
                if ("skipLast".equals(mode)) {
                    assertTrue(split.skipLast(2).toList().isEmpty());
                } else {
                    final var tail = ("skip".equals(mode) ? split.skip(1) : split.takeLast(1)).first().get();
                    assertEquals(0, closes.get());
                    assertEquals(List.of(7, 7), tail.toList());
                }
            }
            assertEquals(1, closes.get());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = { "count", "limit", "skip", "step", "manual", "pending", "last", "nested", "only" })
    void aBufferedSplitClosesPartsThatTheConsumerDidNotReceive(final String operation) throws InterruptedException {
        for (final boolean positional : List.of(false, true)) {
            final CountDownLatch closed = new CountDownLatch(1);
            final var source = Seq.<Integer, RuntimeException> of(1, 2, 3).onClose(closed::countDown);
            final var split = positional ? source.splitAt(1) : source.splitAt(value -> value == 2);
            try (var parts = split.buffered(1)) {
                switch (operation) {
                    case "count" -> assertEquals(2, parts.count());
                    case "limit" -> assertEquals(2, parts.limit(2).count());
                    case "skip" -> assertTrue(parts.skip(2).toList().isEmpty());
                    case "step" -> assertEquals(List.of(List.of(1)), parts.step(2).map(Seq::toList).toList());
                    case "manual" -> parts.iteratorEx().advance(2);
                    case "pending" -> {
                        final var iter = parts.iteratorEx();
                        iter.next().close();
                        assertTrue(iter.hasNext()); // the second part has been polled but not handed over
                    }
                    case "last" -> assertEquals(List.of(1), parts.reversed().buffered().last().get().toList());
                    case "nested" -> assertTrue(parts.skip(1).takeLast(1).buffered().skip(1).toList().isEmpty());
                    case "only" -> assertThrows(TooManyElementsException.class, parts::onlyOne);
                    default -> throw new AssertionError(operation);
                }
            }
            assertTrue(closed.await(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void aBufferedPartChangesOwnershipOnDeliveryIncludingThroughACallerQueue() throws InterruptedException {
        final AtomicInteger closes = new AtomicInteger();
        final var source = Seq.<Integer, RuntimeException> of(1, 2, 3).onClose(closes::incrementAndGet);
        final var tail = source.splitAt(1).buffered(1).skip(1).first().get();
        assertEquals(0, closes.get());
        assertEquals(List.of(2, 3), tail.toList());
        assertEquals(1, closes.get());

        final var queue = new ArrayBlockingQueue<Seq<Integer, RuntimeException>>(1);
        final var other = Seq.<Integer, RuntimeException> of(4, 5, 6).onClose(closes::incrementAndGet);
        final Seq<Integer, RuntimeException> queued;
        try (var parts = other.splitAt(1).buffered(queue)) {
            assertEquals(List.of(4), parts.iteratorEx().next().toList());
            queued = queue.poll(5, TimeUnit.SECONDS);
        }
        assertEquals(1, closes.get());
        assertNotNull(queued);
        assertEquals(List.of(5, 6), queued.toList());
        assertEquals(2, closes.get());
    }

    @Test
    void aBufferedSplitReportsAnUnclaimedTailFailureOnce() {
        final var failure = new IllegalStateException("tail cleanup");
        final var source = Seq.<Integer, RuntimeException> of(1, 2, 3).onClose(() -> {
            throw failure;
        });
        final var parts = source.splitAt(1).buffered();
        assertSame(failure, assertThrows(IllegalStateException.class, parts::count));
        parts.close();
    }

    @Test
    void discardedSequencesSeenByCallbacksOrProvidedByCallersStayUnderCallerControl() {
        final AtomicReference<Seq<Integer, RuntimeException>> exposed = new AtomicReference<>();
        final AtomicInteger closes = new AtomicInteger();
        final Seq<Integer, RuntimeException> source = Seq.<Integer, RuntimeException> of(1, 2).onClose(closes::incrementAndGet);
        assertEquals(1, source.splitAt(1).onEach(exposed::set).skipLast(1).toList().size());
        assertEquals(0, closes.get());
        assertEquals(List.of(2), exposed.get().toList());
        assertEquals(1, closes.get());

        final Seq<Integer, RuntimeException> borrowed = Seq.<Integer, RuntimeException> of(9).onClose(closes::incrementAndGet);
        assertTrue(Seq.<Seq<Integer, RuntimeException>, RuntimeException> of(borrowed).skipLast(1).toList().isEmpty());
        assertEquals(1, closes.get());
        assertEquals(List.of(9), borrowed.toList());
        assertEquals(2, closes.get());
    }

    @Test
    void closingABufferedUnreadSplitTailPropagatesItsCleanupFailureOnce() {
        final IllegalStateException closeFailure = new IllegalStateException("tail cleanup");
        final Seq<Integer, RuntimeException> source = Seq.<Integer, RuntimeException> of(1, 2).onClose(() -> {
            throw closeFailure;
        });
        final var result = source.splitAt(1).takeLast(2);
        assertTrue(result.iteratorEx().hasNext());
        assertSame(closeFailure, assertThrows(IllegalStateException.class, result::close));
        result.close();
    }

    @Test
    void aBulkSkipReachesTheLiveSourceAfterTheBoundary() {
        final long max = Long.MAX_VALUE;
        final Seq<Integer, RuntimeException> source = Seq.of(Iterators.repeatElements(List.of(1, 2), max));
        try (var tail = source.splitAt(value -> true).skip(1).first().get()) {
            final var iter = tail.iteratorEx();
            assertEquals(0, iter.skipBuffered(0));
            assertEquals(1, iter.skipBuffered(max));
            assertEquals(max - 1, iter.skipBuffered(max));
            assertEquals(2, iter.next());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = { "direct", "limit", "skip", "first", "last", "cycle", "deferred", "fallback", "priorTail", "skipLast", "takeLast", "step",
            "cappedStep", "windows", "skippedCycleStep", "tailOfCycleStep", "filteredTail" })
    void borrowedIteratorDrainsObserveCloseDuringSkipAndCount(final String stage) {
        for (final String operation : List.of("advance", "manualCount", "count", "skip")) {
            final AtomicReference<Seq<?, RuntimeException>> owner = new AtomicReference<>();
            final AtomicInteger reads = new AtomicInteger();
            final java.util.Iterator<Integer> input = new java.util.Iterator<>() {
                @Override
                public boolean hasNext() {
                    return reads.get() < 5_000;
                }

                @Override
                public Integer next() {
                    final int value = reads.incrementAndGet();
                    if (value == 4) {
                        owner.get().close();
                    }
                    return value;
                }
            };
            final Seq<Integer, RuntimeException> source = Seq.of(input);
            final Seq<?, RuntimeException> wrapped = switch (stage) {
                case "direct" -> source;
                case "limit" -> source.limit(5_000);
                case "skip" -> source.skip(1);
                case "first" -> source.mapFirst(value -> value);
                case "last" -> source.mapLast(value -> value);
                case "cycle" -> source.cycled(2);
                case "deferred" -> Seq.defer(() -> source);
                case "fallback" -> source.appendIfEmpty(5);
                case "priorTail" -> source.splitAt(value -> true).skip(1).first().get();
                case "skipLast" -> source.skipLast(1);
                case "takeLast" -> source.takeLast(5_000);
                case "step" -> source.step(2);
                case "cappedStep" -> source.skip(1).step(512).limit(5_000);
                case "skippedCycleStep" -> source.cycled(3).step(2).skip(1);
                case "tailOfCycleStep" -> source.cycled(3).step(2).skip(1).takeLast(3);
                case "filteredTail" -> source.filter(value -> true).takeLast(8_192);
                case "windows" -> source.sliding(3, 2);
                default -> throw new AssertionError(stage);
            };
            try (var split = wrapped.splitAt(2)) {
                owner.set(split);
                switch (operation) {
                    case "advance" -> split.iteratorEx().advance(2);
                    case "manualCount" -> split.iteratorEx().count();
                    case "count" -> split.count();
                    case "skip" -> split.skip(2).toList();
                    default -> throw new AssertionError(operation);
                }
                assertTrue(reads.get() >= 4 && reads.get() <= 1_028, operation + " used " + reads.get() + " reads");
            }
        }
    }

    @Test
    void aNestedSplitDoesNotExposeThePendingBoundaryDuringAFailedBulkDrain() {
        for (final boolean count : List.of(true, false)) {
            final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> owner = new AtomicReference<>();
            final Seq<Integer, RuntimeException> source = Seq.<Integer, RuntimeException> of(1, 2, 3, 4).onEach(value -> {
                if (value == 3) {
                    assertNestedReadRejected(owner.get());
                    throw new IllegalArgumentException();
                }
            });
            try (var tail = source.splitAt(value -> value == 2).skip(1).first().get();
                 var split = tail.splitAt(1)) {
                owner.set(tail.iteratorEx());
                final var parts = split.iteratorEx();
                if (count) {
                    assertThrows(IllegalArgumentException.class, parts::count);
                } else {
                    assertThrows(IllegalArgumentException.class, () -> parts.advance(2));
                }
                assertEquals(List.of(2), parts.next().toList());
                assertEquals(List.of(4), parts.next().toList());
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = { "direct", "limit", "step", "skip", "first", "deferred", "tail", "last", "firstLast", "deferredLast", "windows" })
    void drainingSplitPartsHandlesOversizedPeriodsWithoutCachingThem(final String stage) {
        for (final String operation : List.of("advance", "manualCount", "count", "skip")) {
            final AtomicInteger closes = new AtomicInteger();
            final List<Integer> observed = new ArrayList<>();
            final Seq<Integer, RuntimeException> cycle = Seq.<RuntimeException> rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE)
                    .cycled(Long.MAX_VALUE)
                    .onClose(closes::incrementAndGet);
            final Seq<?, RuntimeException> input = switch (stage) {
                case "direct" -> cycle;
                case "limit" -> cycle.limit(Long.MAX_VALUE);
                case "step" -> cycle.step(2);
                case "skip" -> cycle.skip(1);
                case "first" -> cycle.onFirst(observed::add);
                case "deferred" -> Seq.defer(() -> cycle);
                case "tail" -> cycle.splitAt(value -> true).skip(1).first().get();
                case "last" -> cycle.onLast(observed::add);
                case "firstLast" -> cycle.onFirst(observed::add).onLast(observed::add);
                case "deferredLast" -> Seq.<Integer, RuntimeException> defer(() -> cycle).onLast(observed::add);
                case "windows" -> cycle.sliding(3, 2, Collectors.mapping(value -> {
                    throw new AssertionError("Discarded windows must not invoke the collector");
                }, Collectors.toList()));
                default -> throw new AssertionError(stage);
            };
            try (var split = input.splitAt(3)) {
                switch (operation) {
                    case "advance" -> split.iteratorEx().advance(2);
                    case "manualCount" -> assertEquals(2, split.iteratorEx().count());
                    case "count" -> assertEquals(2, split.count());
                    case "skip" -> assertTrue(split.skip(2).toList().isEmpty());
                    default -> throw new AssertionError(operation);
                }
            }
            assertEquals(1, closes.get());
            if ("firstLast".equals(stage)) {
                assertEquals(List.of(Integer.MIN_VALUE, Integer.MAX_VALUE), observed);
            } else if ("last".equals(stage) || "deferredLast".equals(stage)) {
                assertEquals(List.of(Integer.MAX_VALUE), observed);
            } else if ("first".equals(stage)) {
                assertEquals(List.of(Integer.MIN_VALUE), observed);
            }
        }
    }

    @Test
    void drainingALastElementSplitKeepsTheRealLastValueAfterAPartialCycle() {
        for (final boolean callback : List.of(false, true)) {
            final List<Integer> seen = new ArrayList<>();
            final List<Integer> visited = new ArrayList<>();
            final var source = Seq.<Integer, RuntimeException> of(7, 1, null);
            final var cycle = (callback ? source.onEach(visited::add) : source).cycled(4);
            assertEquals(7, cycle.iteratorEx().next());
            assertEquals(2, cycle.onLast(seen::add).splitAt(0).count());
            assertEquals(Collections.singletonList(null), seen);
            assertEquals(callback ? Arrays.asList(7, 1, null) : List.of(), visited);
        }
    }

    @Test
    void countingASplitKeepsTheBulkCountOfAnUnmaterializedTailOrWindow() {
        for (final String stage : List.of("takeLast", "skipLast", "window", "step")) {
            final AtomicInteger counts = new AtomicInteger();
            final Seq<Integer, RuntimeException> source = Seq.of(new Throwables.Iterator<>() {
                @Override
                public boolean hasNext() {
                    return counts.get() == 0;
                }

                @Override
                public Integer next() {
                    throw new AssertionError("The split count must not materialize any part");
                }

                @Override
                public long count() {
                    counts.incrementAndGet();
                    return Long.MAX_VALUE;
                }
            });
            final Seq<?, RuntimeException> wrapped = switch (stage) {
                case "takeLast" -> source.takeLast(Integer.MAX_VALUE);
                case "skipLast" -> source.skipLast(Integer.MAX_VALUE);
                case "window" -> source.sliding(Integer.MAX_VALUE, 2);
                case "step" -> source.step(2);
                default -> throw new AssertionError(stage);
            };
            assertEquals(2, wrapped.splitAt(5).count());
            assertEquals(1, counts.get());
        }
    }

    @Test
    public void testSplitAt() throws Exception {
        List<Seq<Integer, Exception>> split = Seq.of(1, 2, 3, 4, 5).splitAt(3).toList();
        assertEquals(Arrays.asList(1, 2, 3), split.get(0).toList());
        assertEquals(Arrays.asList(4, 5), split.get(1).toList());
        assertTrue(Seq.of(1, 2, 3).splitAt(0).toList().get(0).toList().isEmpty());
        assertTrue(Seq.of(1, 2).splitAt(5).toList().get(1).toList().isEmpty());
        assertTrue(Seq.<Integer, Exception> empty().splitAt(2).toList().get(0).toList().isEmpty());

        List<Seq<Integer, Exception>> byPred = Seq.of(1, 2, 3, 4, 5).splitAt(n -> n > 3).toList();
        assertEquals(Arrays.asList(1, 2, 3), byPred.get(0).toList());
        assertEquals(Arrays.asList(4, 5), byPred.get(1).toList());
        assertTrue(Seq.of(5, 1, 2, 3).splitAt(n -> n > 3).toList().get(0).toList().isEmpty());

        Seq<String, RuntimeException>[] parts = Seq.<String, RuntimeException> of("a", "b", "c", "d", "e").splitAt(3).toArray(Seq[]::new);
        assertArrayEquals(new String[] { "a", "b", "c" }, parts[0].toArray(String[]::new));
        assertArrayEquals(new String[] { "d", "e" }, parts[1].toArray(String[]::new));
    }

    @Test
    public void testSplitAt_FileLifetimeAndBufferedPredicateBoundary() throws Exception {
        final File file = tempDir.resolve("splitAt-lifetime.txt").toFile();
        for (final List<String> input : Arrays.asList(Collections.<String> emptyList(), Arrays.asList("", "\u00e9", "\ud83d\ude42", "last"))) {
            IOUtil.writeLines(input, file);
            for (final int position : new int[] { 0, 2, 6 }) {
                final List<Seq<String, IOException>> parts = Seq.ofLines(file).splitAt(position).toList();
                assertEquals(input.subList(0, Math.min(position, input.size())), parts.get(0).toList());
                // Deep review 2026-11-30, round 20: the pulled second part owns the file (as in Stream.splitAt), so it
                // is still readable after toList() closed the outer sequence (it was empty before).
                assertEquals(input.subList(Math.min(position, input.size()), input.size()), parts.get(1).toList());

                final List<String> inPlace = new ArrayList<>();
                Seq.ofLines(file).splitAt(position).forEach(part -> inPlace.addAll(part.toList()));
                assertEquals(input, inPlace);
            }

            final List<Seq<String, IOException>> parts = Seq.ofLines(file).splitAt("\u00e9"::equals).toList();
            assertEquals(input.isEmpty() ? Collections.emptyList() : Collections.singletonList(""), parts.get(0).toList());
            // Round 20: the second part starts with the matching boundary and owns the rest of the file (before, the
            // close of the outer sequence had exhausted the file iterator, so only the boundary was left).
            assertEquals(input.isEmpty() ? Collections.emptyList() : input.subList(1, input.size()), parts.get(1).toList());
            final List<String> inPlace = new ArrayList<>();
            Seq.ofLines(file).splitAt("\u00e9"::equals).forEach(part -> inPlace.addAll(part.toList()));
            assertEquals(input, inPlace);
        }
    }

    @Test
    public void testSplitAt_LiveViewAndExhaustedOuter() throws Exception {
        final File f = tempDir.resolve("splitAt-live-view.txt").toFile();
        IOUtil.writeLines(CommonUtil.asList("l1", "l2", "l3", "l4", "l5"), f);
        final List<Seq<String, IOException>> parts = Seq.ofLines(f).splitAt(2).toList();
        assertEquals(CommonUtil.asList("l1", "l2"), parts.get(0).toList());
        // Round 20: the pulled second part owns the file, as in Stream.splitAt (it was empty before).
        assertEquals(CommonUtil.asList("l3", "l4", "l5"), parts.get(1).toList());
        final List<List<String>> collected = new ArrayList<>();
        Seq.ofLines(f).splitAt(2).forEach(part -> collected.add(part.toList()));
        assertEquals(CommonUtil.asList(CommonUtil.asList("l1", "l2"), CommonUtil.asList("l3", "l4", "l5")), collected);

        for (final List<Integer> input : Arrays.asList(Collections.<Integer> emptyList(), Arrays.asList(1, 2, 3, 4))) {
            for (final int position : new int[] { 0, 2, 6 }) {
                try (Seq<Integer, RuntimeException> source = Seq.of(input);
                     Seq<Seq<Integer, RuntimeException>, RuntimeException> split = source.splitAt(position)) {
                    final Throwables.Iterator<Seq<Integer, RuntimeException>, RuntimeException> outer = split.iteratorEx();
                    try (Seq<Integer, RuntimeException> first = outer.next();
                         Seq<Integer, RuntimeException> second = outer.next()) {
                        assertEquals(0, outer.count());
                        assertThrows(NoSuchElementException.class, outer::next);
                        final int splitIndex = Math.min(position, input.size());
                        assertEquals(input.subList(0, splitIndex), first.toList());
                        assertEquals(input.subList(splitIndex, input.size()), second.toList());
                    }
                }
            }
        }
    }

    @Test
    public void testSplitByChunkCount() throws Exception {
        assertEquals(Arrays.asList(Pair.of(0, 3), Pair.of(3, 5), Pair.of(5, 7)), Seq.splitByChunkCount(7, 3, Pair::of).toList());
        assertEquals(Arrays.asList(Pair.of(0, 2), Pair.of(2, 4), Pair.of(4, 7)), Seq.splitByChunkCount(7, 3, true, Pair::of).toList());
        assertEquals(Arrays.asList(Pair.of(0, 1), Pair.of(1, 2)), Seq.splitByChunkCount(2, 5, Pair::of).toList());
        assertTrue(Seq.splitByChunkCount(0, 3, Pair::of).toList().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> Seq.splitByChunkCount(-1, 3, Pair::of));
        assertThrows(IllegalArgumentException.class, () -> Seq.splitByChunkCount(5, 0, Pair::of));
        assertEquals(Arrays.asList("0-2", "2-4", "4-6"), Seq.splitByChunkCount(6, 3, true, (from, to) -> from + "-" + to).toList());
        assertEquals("0-3", Seq.splitByChunkCount(7, 3, false, (from, to) -> from + "-" + to).toList().get(0));
    }

    @Test
    public void testSplitToLines() throws Exception {
        assertEquals(Arrays.asList("line1", "line2", "line3"), Seq.splitToLines("line1\nline2\r\nline3").toList());
        assertEquals(Arrays.asList("line1", "line2"), Seq.splitToLines("  line1  \n\n  line2  \n", true, true).toList());
        assertEquals(Arrays.asList("line1", "", "line2", "", "line3"), Seq.splitToLines("  line1  \n\n  line2  \n  \n  line3  ", true, false).toList());
        assertEquals(Arrays.asList("  line1  ", "  line2  ", "  ", "  line3  "),
                Seq.splitToLines("  line1  \n\n  line2  \n  \n  line3  ", false, true).toList());
        assertEquals(Arrays.asList("line1", "", "line2", ""), Seq.splitToLines("line1\n\nline2\n", false, false).toList());
    }

}
