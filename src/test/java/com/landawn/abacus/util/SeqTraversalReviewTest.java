package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.UndeclaredThrowableException;
import java.util.AbstractCollection;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.RandomAccess;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.TooManyElementsException;
import com.landawn.abacus.util.stream.Stream;

class SeqTraversalReviewTest extends TestBase {

    @Test
    void bufferedDiscardsNeverProbeTheNextRunOrOpenAFactory() {
        final AtomicInteger openings = new AtomicInteger();
        final ObjIterator<Integer> lazy = ObjIterator.defer(() -> {
            openings.incrementAndGet();
            return List.of(42).iterator();
        });
        assertEquals(0, InternalUtil.skipBuffered(lazy, Long.MAX_VALUE));
        assertEquals(0, openings.get());
        assertEquals(42, lazy.next());

        final Multiset<Integer> counts = new Multiset<>(LinkedHashMap.class);
        counts.add(1, 9);
        counts.add(2, 4);
        final ObjIterator<Integer> input = ImmutableCollection.wrap(counts).iterator();
        assertEquals(0, InternalUtil.skipBuffered(input, 5));
        assertTrue(input.hasNext());
        assertEquals(0, InternalUtil.skipBuffered(input, -1));
        assertEquals(3, InternalUtil.skipBuffered(input, 3));
        assertEquals(1, input.next());
        assertEquals(5, InternalUtil.skipBuffered(input, Long.MAX_VALUE));
        assertEquals(0, InternalUtil.skipBuffered(input, 1));
        assertEquals(2, input.next());
        assertEquals(3, InternalUtil.skipBuffered(input, Long.MAX_VALUE));
        assertFalse(input.hasNext());

        final ObjIterator<Integer> expanded = Iterators.repeatElements(List.of(1, 2), 8);
        assertEquals(1, expanded.next());
        assertEquals(7, InternalUtil.skipBuffered(expanded, 10));
        assertEquals(2, expanded.next());
        assertEquals(7, expanded.count());
        assertEquals(0, InternalUtil.skipBuffered(null, 5));
    }

    @Test
    void skippingNullsChecksTheLiveRunAfterAReadThroughAnotherView() throws Exception {
        final Multiset<Integer> counts = new Multiset<>(LinkedHashMap.class);
        counts.add(1, 2);
        counts.add(null, 4);
        counts.add(3, 5);
        final ObjIterator<Integer> input = ImmutableCollection.wrap(counts).iterator();
        try (Seq<Integer, Exception> seq = Seq.of(input).skipNulls()) {
            final Throwables.Iterator<Integer, Exception> filtered = seq.iteratorEx();
            assertTrue(filtered.hasNext());
            assertEquals(1, input.next());
            assertNull(input.next()); // the buffered 1 is followed by a run of nulls
            assertEquals(0, filtered.skipBuffered(-1));
            assertEquals(1, filtered.skipBuffered(Long.MAX_VALUE));
            assertNull(input.next());
            assertTrue(filtered.hasNext());
            assertEquals(3, input.next());
            assertEquals(3, filtered.skipBuffered(3));
            assertEquals(3, filtered.next());
            assertFalse(filtered.hasNext());
        }

        final ObjIterator<Integer> repeated = Iterators.repeat(4, 8);
        assertEquals(5, Seq.of(ObjIterator.of(repeated.limit(5))).skipNulls().limit(7).count());
        assertEquals(3, repeated.count());
    }

    @Test
    void skippingNullsAndDistinctCanConsumeVeryLongRuns() throws Exception {
        final long n = Long.MAX_VALUE;
        assertEquals(0, Seq.repeat(null, n).skipNulls().count());
        assertEquals(n, Seq.of(Iterators.repeat(4, n).skipNulls().skipNulls()).count());
        assertEquals(n, Seq.of(Iterators.repeat(4, n).skipNulls().skipNulls()).skipNulls().count());
        assertEquals(n, Seq.repeat("a", n).skipNulls().count());
        assertEquals(1, Seq.repeat(null, n).distinct().count());
        assertEquals(1, Seq.of(Iterators.repeat(3, n)).skipNulls().skip(n - 1).count());

        final List<Integer> values = Arrays.asList(null, 1, 2);
        assertEquals(n, Seq.of(Iterators.repeatElements(values, n)).skipNulls().skip(n).count());
        assertEquals(2, Seq.of(Iterators.repeatElements(values, n)).skipNulls().skip(n).first().get());
        assertEquals(n, Seq.of(Iterators.repeatElements(values, n)).skipNulls().limit(n).count());
        assertThrows(ArithmeticException.class, () -> Seq.of(Iterators.repeatElements(values, n)).skipNulls().count());

        final Multiset<Integer> counts = new Multiset<>(LinkedHashMap.class);
        counts.add(null, Integer.MAX_VALUE);
        counts.add(1, Integer.MAX_VALUE);
        counts.add(2, 4);
        assertEquals(values, Seq.of(counts).distinct().toList());
        assertEquals(2, Seq.of(ImmutableCollection.wrap(counts)).skipNulls().skip(Integer.MAX_VALUE).first().get());
        assertEquals(Integer.MAX_VALUE + 4L, Seq.of(counts).skipNulls().count());
    }

    @Test
    void repeatedNullFiltersKeepIndependentlyBufferedValuesInEncounterOrder() {
        final var values = Seq.<RuntimeException> range(0, 8).rotated(2);
        final var source = values.iteratorEx();
        final var first = values.skipNulls();
        final var second = first.skipNulls();
        try (var third = second.skipNulls()) {
            final var it = third.iteratorEx();
            assertTrue(it.hasNext()); // 6
            assertTrue(second.iteratorEx().hasNext()); // 7
            assertTrue(first.iteratorEx().hasNext()); // 0
            assertEquals(1, source.next());
            assertEquals(0, it.skipBuffered(-1));
            assertEquals(2, it.skipBuffered(2));
            assertEquals(0, it.next());
            assertEquals(List.of(2, 3, 4, 5), third.toList());
        }
    }

    private static void checkFilteredBatch() {
        try (var filtered = Seq.<RuntimeException> range(1, 9).skipNulls().skipNulls()) {
            final var it = filtered.iteratorEx();
            assertTrue(it.hasNext());
            assertEquals(4, it.skipBuffered(4));
            assertEquals(5, it.next());
        }
    }

    @Test
    void repeatedNullFiltersCanSkipLargeRunsAndRejectImpossibleStorage() throws Exception {
        checkFilteredBatch();
        final int max = Integer.MAX_VALUE;
        final long n = Long.MAX_VALUE;
        assertEquals(List.of(), Seq.repeat(null, n).skipNulls().skipNulls().toList());
        assertEquals(n, Seq.repeat(7, n).rotated(3).skipNulls().skipNulls().count());
        assertEquals(1L << 32, Seq.rangeClosed(Integer.MIN_VALUE, max).skipNulls().skipNulls().count());
        final ObjIterator<Integer> input = Iterators.repeatElements(Arrays.asList(9, null), n).limit(n);
        assertEquals(n, Seq.of(input).skipNulls().skipNulls().count());
        assertFalse(input.hasNext());

        assertThrows(IllegalStateException.class, () -> Seq.repeat(7, n).skipNulls().toList());
        assertThrows(IllegalStateException.class, () -> Seq.rangeClosed(Integer.MIN_VALUE, max).rotated(1).skipNulls().skipNulls().toArray());
        assertThrows(IllegalStateException.class, () -> Seq.repeat(7, n).skipNulls().limit(max).toCollection(ArrayList::new));
        assertThrows(IllegalStateException.class, () -> Seq.repeat(7, n).skipNulls().skipNulls().toCollection(CopyOnWriteArrayList::new));
        assertEquals(max, Seq.repeat(7, max).skipNulls().skipNulls().toImmutableList().size());
        assertEquals(1, Seq.repeat(7, n).skipNulls().skipNulls().distinct().count());
        assertEquals(1, Seq.repeat(7, n).skipNulls().skipNulls().toSet().size());
    }

    @Test
    void filteringAnEntireBorrowedRunPreservesIdentityAndOverflowPosition() throws Exception {
        final Object token = new Object();
        final var copies = NTestSupport.guardedRun(token, 25);
        final var list = Seq.of(copies).skipNulls().skipNulls().toList();
        assertEquals(25, list.size());
        assertSame(token, list.getLast());
        assertFalse(copies.hasNext());

        final var slice = NTestSupport.guardedRun(4, 25);
        assertEquals(Collections.nCopies(7, 4), Seq.of(slice.limit(7)).skipNulls().skipNulls().toCollection(ArrayList::new));
        assertEquals(18, slice.fixedBatchSize());

        final var overflow = NTestSupport.guardedRun(8, Integer.MAX_VALUE + 4L);
        final Multiset<Integer> result = new Multiset<>();
        assertThrows(IllegalArgumentException.class, () -> Seq.of(overflow).skipNulls().skipNulls().toMultiset(() -> result));
        assertEquals(Integer.MAX_VALUE, result.count(8));
        assertEquals(3, overflow.fixedBatchSize());
    }

    @Test
    void deeplyFilteredBorrowedInputsRespectReentryAndCloseDuringAProbe() {
        Seq<Integer, RuntimeException> complete = Seq.repeat(8, Long.MAX_VALUE);
        for (int i = 0; i < 10_000; i++) {
            complete = complete.skipNulls();
        }
        checkFilteredBatch();
        assertEquals(Long.MAX_VALUE, complete.count());

        final AtomicReference<Seq<Integer, RuntimeException>> owner = new AtomicReference<>();
        final ObjIterator<Integer> input = ObjIterator.defer(() -> {
            assertThrows(IllegalStateException.class, owner.get().iteratorEx()::hasNext);
            owner.get().close();
            return Iterators.repeat(7, 3);
        });
        try (var original = Seq.<Integer, RuntimeException> of(input).skipNulls()) {
            final var borrowed = original.iteratorEx();
            Seq<Integer, RuntimeException> chain = Seq.of(borrowed);
            for (int i = 0; i < 10_000; i++) {
                chain = chain.skipNulls();
            }
            owner.set(chain);
            assertFalse(chain.iteratorEx().hasNext());
            assertFalse(borrowed.hasNext()); // Seq.of(Throwables.Iterator) closed the supplied cursor.
            assertEquals(3, input.count()); // The wrapped ordinary Iterator is still owned by its caller.
        }
    }

    @Test
    void distinctStillCallsUserCodeForEveryOccurrence() throws Exception {
        final AtomicInteger calls = new AtomicInteger();
        final Object value = new Object() {
            @Override
            public int hashCode() {
                calls.incrementAndGet();
                return 1;
            }
        };
        assertEquals(1, Seq.repeat(value, 9).distinct().count());
        assertEquals(9, calls.get());
        assertEquals(9, Seq.repeat(1, 9).distinctBy(x -> calls.incrementAndGet()).count());
        assertEquals(18, calls.get());
    }

    @Test
    void flattenedArraysAndCollectionsDiscardOnlyAnOpenGroup() throws Exception {
        final List<Integer> mapped = new ArrayList<>();
        try (Seq<Integer, Exception> seq = Seq.of(1, 2).flatMapArray(i -> {
            mapped.add(i);
            return new Integer[] { i, i + 10, i + 20 };
        })) {
            final Throwables.Iterator<Integer, Exception> it = seq.iteratorEx();
            assertEquals(0, it.skipBuffered(1));
            assertTrue(it.hasNext());
            assertEquals(0, it.skipBuffered(-1));
            assertEquals(2, it.skipBuffered(2));
            assertEquals(21, it.next());
            assertEquals(0, it.skipBuffered(1));
            assertEquals(List.of(1), mapped);
            it.advance(1);
            assertEquals(2, it.skipBuffered(8));
            assertEquals(0, it.count());
        }

        mapped.clear();
        try (Seq<Integer, Exception> seq = Seq.of(1, 2, 3).flatmap(i -> {
            mapped.add(i);
            return i == 2 ? null : Collections.nCopies(8, i);
        })) {
            final Throwables.Iterator<Integer, Exception> it = seq.iteratorEx();
            assertEquals(0, it.skipBuffered(1));
            assertTrue(it.hasNext());
            assertEquals(8, it.skipBuffered(12));
            assertEquals(List.of(1), mapped);
            it.advance(6);
            assertEquals(List.of(3, 3), it.toList());
            assertEquals(List.of(1, 2, 3), mapped);
        }
    }

    @Test
    void compactFlatMapAndMergePreserveGroupOrderAndCloseBoundaries() throws Exception {
        final int n = Integer.MAX_VALUE;
        final Multiset<Integer> counts = new Multiset<>(LinkedHashMap.class);
        counts.add(null, n);
        counts.add(1, n);
        assertEquals(4L * n, Seq.of(1, 2).flatmap(i -> counts).count());
        assertEquals(2, Seq.of(1, 2).flatmap(i -> ImmutableCollection.wrap(Collections.nCopies(n, i))).skip(n).first().get());

        final List<Integer> closed = new ArrayList<>();
        try (Seq<Integer, Exception> seq = Seq.of(1, 2).flatMap(i -> Seq.of(counts).onClose(() -> closed.add(i)))) {
            final Throwables.Iterator<Integer, Exception> it = seq.iteratorEx();
            assertTrue(it.hasNext());
            assertEquals(n, it.skipBuffered(2L * n));
            it.advance(n);
            assertTrue(closed.isEmpty());
            assertEquals(2L * n, it.count());
            assertEquals(List.of(1, 2), closed);
        }
        assertEquals(List.of(1, 2), closed);
        assertEquals(Long.MAX_VALUE, Seq.of(1, 2).flatMap(i -> Seq.repeat(i, Long.MAX_VALUE)).skip(Long.MAX_VALUE).count());

        try (Seq<Integer, Exception> seq = Seq.merge(Seq.just(1), Seq.repeat(2, Long.MAX_VALUE), (a, b) -> MergeResult.TAKE_FIRST)) {
            final Throwables.Iterator<Integer, Exception> it = seq.iteratorEx();
            it.advance(Long.MAX_VALUE);
            assertEquals(2, it.next());
            assertFalse(it.hasNext());
        }
    }

    @Test
    void compactSequenceInputsKeepTheirBoundsAndOccurrenceOrder() throws Exception {
        final int size = Integer.MAX_VALUE;
        final List<String> copies = Collections.nCopies(size, "a");
        final ImmutableCollection<String> wrapped = ImmutableCollection.wrap(copies);
        assertSame(copies, InternalUtil.copiesList(wrapped));
        assertSame(copies, InternalUtil.copiesList(copies));
        assertNull(InternalUtil.copiesList(List.of("a", "a")));
        assertNull(InternalUtil.copiesList(null));

        assertThrows(IllegalStateException.class, () -> Seq.of(wrapped).toList());
        assertThrows(IllegalStateException.class, () -> Seq.<String, RuntimeException> empty().appendIfEmpty(wrapped).toArray());
        assertEquals(size, Seq.<String, RuntimeException> empty().appendIfEmpty(copies).count());
        assertEquals("b", Seq.concat(Seq.repeat("a", Long.MAX_VALUE), Seq.just("b")).skip(Long.MAX_VALUE).first().get());

        final Multiset<String> counts = new Multiset<>(LinkedHashMap.class);
        counts.add("a", size);
        counts.add(null, size);
        counts.add("b", 3);
        final long total = 2L * size + 3;
        assertEquals(total, Seq.of(counts).count());
        assertEquals(total, Seq.of(ImmutableCollection.wrap(counts)).count());
        assertEquals(total, Seq.<String, Exception> empty().appendIfEmpty(counts).count());
        assertEquals(total + 1, Seq.concat(Seq.of(counts), Seq.just("c")).count());
        assertEquals(size + 2L, Seq.<String, Exception> defer(() -> Seq.of(counts)).limit(size + 2L).count());
        assertEquals(List.of("b", "b", "b"), Seq.of(counts.iterator()).skip(2L * size).toList());
        assertEquals("b", Seq.of(ImmutableCollection.wrap(counts)).skip(2L * size).first().get());
        assertEquals("b", Seq.<String, Exception> defer(() -> Seq.of(counts)).skip(2L * size).first().get());
    }

    @Test
    void sparsePairAndTripleTraversalPreservesRunBoundaries() throws Exception {
        final Multiset<Integer> values = new Multiset<>(LinkedHashMap.class);
        values.add(1, 4);
        values.add(2, Integer.MAX_VALUE - 4);
        values.add(3, 2);
        final List<String> windows = new ArrayList<>();
        Seq.of(values).forEachPair(Integer.MAX_VALUE, (a, b) -> windows.add(a + ":" + b));
        Seq.of(ImmutableCollection.wrap(values).iterator()).forEachTriple(Integer.MAX_VALUE, (a, b, c) -> windows.add(a + ":" + b + ":" + c));
        Seq.of(Iterators.repeat(4, Integer.MAX_VALUE)).forEachPair(Integer.MAX_VALUE, (a, b) -> windows.add(a + ":" + b));
        assertEquals(List.of("1:1", "3:3", "1:1:1", "3:3:null", "4:4"), windows);
    }

    @Test
    void sparseTraversalStopsAtTheFirstEndProbeOfAWrappedIterator() throws Exception {
        final Iterator<Integer> input = new Iterator<>() {
            private int index;
            private boolean ended;

            @Override
            public boolean hasNext() {
                assertFalse(ended);
                ended = index >= 3;
                return !ended;
            }

            @Override
            public Integer next() {
                return ++index;
            }
        };

        final List<Integer> seen = new ArrayList<>();
        Seq.of(ObjIterator.of(input)).forEachPair(6, (a, b) -> {
            seen.add(a);
            seen.add(b);
        });
        assertEquals(List.of(1, 2), seen);
    }

    @Test
    void borrowedCursorsKeepAliasesAndApplyCountBoundsBeforeOverflow() throws Exception {
        final ObjIterator<Integer> borrowed = Iterators.repeat(7, Long.MAX_VALUE);
        assertEquals(Long.MAX_VALUE - 2, Seq.of(borrowed).limit(Long.MAX_VALUE - 2).count());
        assertEquals(2, borrowed.count());

        assertEquals(Long.MAX_VALUE, Seq.of(Iterators.repeatElements(List.of(1, 2), Long.MAX_VALUE)).skip(Long.MAX_VALUE).count());
        assertEquals(3, Seq.of(Iterators.repeatElements(List.of(1, 2), Long.MAX_VALUE)).takeLast(3).count());
        assertThrows(ArithmeticException.class, () -> Seq.of(Iterators.repeatElements(List.of(1, 2), Long.MAX_VALUE)).count());

        final AtomicInteger reads = new AtomicInteger();
        final ObjIterator<Integer> source = new ObjIterator<>() {
            @Override
            public boolean hasNext() {
                return reads.get() < 4;
            }

            @Override
            public Integer next() {
                return reads.incrementAndGet();
            }

            @Override
            public long count() {
                throw new AssertionError("A custom count can bypass element callbacks");
            }
        };
        assertEquals(3, Seq.of(ObjIterator.of(source)).skip(1).count());
        assertEquals(4, reads.get());
    }

    @ParameterizedTest
    @CsvSource({ "false,false,false", "false,true,false", "true,false,false", "true,true,false", "false,true,true", "true,true,true" })
    void concatDiscardsAProbeAfterANestedReadFromTheSameInput(final boolean warm, final boolean nested, final boolean deferred) {
        final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> owner = new AtomicReference<>();
        final Throwables.Iterator<Integer, RuntimeException> input = new Throwables.Iterator<>() {
            private final Iterator<Integer> values = warm ? List.of(0, 1).iterator() : List.of(1).iterator();
            private boolean first = warm;
            private boolean reentered;

            @Override
            public boolean hasNext() {
                final boolean present = values.hasNext();
                if (!first && !reentered) {
                    reentered = true;
                    // Consume the final element without advancing to the sibling.
                    assertEquals(1, owner.get().next());
                }
                return present;
            }

            @Override
            public Integer next() {
                first = false;
                return values.next();
            }
        };
        final Seq<Integer, RuntimeException> selected = nested ? Seq.concat(Seq.empty(), Seq.of(input)) : Seq.of(input);
        final Seq<Integer, RuntimeException> source = deferred ? Seq.<Integer, RuntimeException> defer(() -> selected).map(x -> x) : selected;
        try (Seq<Integer, RuntimeException> result = Seq.concat(source, Seq.just(2))) {
            final var cursor = result.iteratorEx();
            owner.set(cursor);
            if (warm) {
                assertEquals(0, cursor.next());
            }
            assertTrue(cursor.hasNext());
            assertEquals(2, cursor.next());
            assertFalse(cursor.hasNext());
        }
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 1, 2, 3 })
    void mixedLazyTransformsKeepTheReadAndRetryOrder(final int mode) throws IOException {
        final int depth = 3_000;
        final AtomicInteger closed = new AtomicInteger();
        final IOException failure = new IOException("second value");
        Seq<Integer, IOException> chain = Seq.<Integer, IOException> of(1, 2, 3, 4).onClose(closed::incrementAndGet).onEach(value -> {
            if (value == 2) {
                throw failure;
            }
        });
        for (int i = 0; i < depth; i++) {
            final Seq<Integer, IOException> previous = chain;
            chain = switch (mode) {
                case 0 -> Seq.defer(() -> previous.map(x -> x + 1));
                case 1 -> previous.map(x -> x + 1).defaultIfEmpty(-1);
                case 2 -> previous.appendIfEmpty(List.of(-1)).filter(x -> x > 0).mapPartial(x -> u.Optional.of(x + 1));
                default -> Seq.defer(() -> Seq.concat(Seq.empty(), previous.map(x -> x + 1)));
            };
        }
        try (var result = chain) {
            final var cursor = result.iteratorEx();
            assertEquals(depth + 1, cursor.next());
            assertSame(failure, assertThrows(IOException.class, cursor::next));
            assertTrue(cursor.hasNext());
            assertEquals(List.of(depth + 3, depth + 4), cursor.toList());
        }
        assertEquals(1, closed.get());
    }

    @Test
    void nestedDeferredConcatsDiscardOnlyBufferedValues() {
        Seq<Integer, RuntimeException> chain = Seq.repeat(7, Long.MAX_VALUE);
        for (int i = 0; i < 5_000; i++) {
            final Seq<Integer, RuntimeException> previous = chain;
            chain = Seq.defer(() -> Seq.concat(Seq.empty(), previous));
        }
        try (var result = chain) {
            final var cursor = result.iteratorEx();
            assertEquals(0, cursor.skipBuffered(4));
            assertTrue(cursor.hasNext());
            assertEquals(4, cursor.skipBuffered(4));
            assertEquals(7, cursor.next());
            assertEquals(Long.MAX_VALUE - 5, cursor.count());
            assertFalse(cursor.hasNext());
        }
        try (var prefix = Seq.<Integer, RuntimeException> repeat(4, 3).limit(1)) {
            assertEquals(0, prefix.iteratorEx().skipBuffered(-1));
            assertEquals(1, prefix.count());
        }
    }

    @Test
    void closingAnAliasDuringARepeatedFallbackProbeDiscardsTheStaleAnswer() {
        final AtomicInteger probes = new AtomicInteger();
        final AtomicReference<Seq<Integer, RuntimeException>> inner = new AtomicReference<>();
        final Iterator<Integer> input = new Iterator<>() {
            @Override
            public boolean hasNext() {
                if (probes.incrementAndGet() == 3) {
                    inner.get().close();
                }
                return true;
            }

            @Override
            public Integer next() {
                throw new AssertionError("closed input");
            }
        };
        Seq<Integer, RuntimeException> chain = Seq.defer(() -> Seq.of(input));
        inner.set(chain);
        for (int i = 0; i < 128; i++) {
            chain = chain.map(x -> x).defaultIfEmpty(i);
        }
        assertEquals(List.of(2), chain.toList());
        assertEquals(3, probes.get());
    }

    @Test
    void aDeferredCycleThroughMapsIsRememberedBetweenReads() {
        final AtomicReference<Seq<Integer, RuntimeException>> child = new AtomicReference<>();
        try (Seq<Integer, RuntimeException> owner = Seq.defer(child::get)) {
            child.set(owner.map(x -> x + 1).onEach(x -> {
                throw new AssertionError("cycle reached a mapper");
            }));
            final var cursor = owner.iteratorEx();
            final var failure = assertThrows(IllegalStateException.class, cursor::next);
            assertSame(failure, assertThrows(IllegalStateException.class, cursor::hasNext));
        }
    }

    @Test
    void concatKeepsRepeatedSequencesCompactAndRejectsEachReuse() {
        final AtomicInteger closes = new AtomicInteger();
        final Seq<Integer, RuntimeException> first = Seq.<Integer, RuntimeException> just(1).onClose(closes::incrementAndGet);
        final Seq<Integer, RuntimeException> second = Seq.<Integer, RuntimeException> just(2).onClose(closes::incrementAndGet);
        final Multiset<Seq<Integer, RuntimeException>> inputs = new Multiset<>(LinkedHashMap.class);
        inputs.add(null, Integer.MAX_VALUE);
        inputs.add(first, 3);
        inputs.add(second);
        try (Seq<Integer, RuntimeException> result = Seq.concat(ImmutableCollection.wrap(inputs))) {
            inputs.clear();
            final var cursor = result.iteratorEx();
            assertEquals(1, cursor.next());
            assertThrows(IllegalStateException.class, cursor::hasNext);
            assertThrows(IllegalStateException.class, cursor::hasNext);
            assertEquals(1, closes.get());
            assertEquals(2, cursor.next());
            assertFalse(cursor.hasNext());
        }
        assertEquals(2, closes.get());

        final Seq<Integer, RuntimeException> repeated = Seq.<Integer, RuntimeException> just(3).onClose(closes::incrementAndGet);
        assertThrows(IllegalStateException.class, () -> Seq.concat(Collections.nCopies(Integer.MAX_VALUE, repeated)).count());
        assertEquals(3, closes.get());
        assertEquals(0, Seq.<Integer, RuntimeException> concat(Collections.nCopies(Integer.MAX_VALUE, null)).count());
    }

    @Test
    void nestedConcatOnlyClosesTheChildItFinished() throws Exception {
        for (final boolean exhaustMiddle : new boolean[] { false, true }) {
            final List<Integer> closed = new ArrayList<>();
            final Seq<Integer, Exception> first = Seq.concat(Seq.of(1).onClose(() -> closed.add(1)), Seq.of(2).onClose(() -> closed.add(2)));
            final Seq<Integer, Exception> middle = Seq.concat(first, Seq.of(3, 4).onClose(() -> closed.add(3)));

            // Exercise the shared internal cursor, without creating two public pipelines.
            final var shared = middle.iteratorEx();
            try (Seq<Integer, Exception> outer = Seq.concat(middle, Seq.of(5, 6).onClose(() -> closed.add(4)))) {
                final var cursor = outer.iteratorEx();
                assertEquals(1, cursor.next());
                assertEquals(2, shared.next());
                assertEquals(3, shared.next());
                if (exhaustMiddle) {
                    assertEquals(4, shared.next());
                    assertFalse(shared.hasNext());
                }
                assertEquals(exhaustMiddle ? List.of(5, 6) : List.of(4, 5, 6), cursor.toList());
            }
            assertEquals(List.of(1, 2, 3, 4), closed);
        }
    }

    @Test
    void closingAnActiveNestedInputLeavesOuterSiblingsAvailable() throws Exception {
        final Seq<Integer, Exception> first = Seq.concat(Seq.of(1), Seq.of(2));
        final Seq<Integer, Exception> middle = Seq.concat(first, Seq.of(3, 4));
        try (Seq<Integer, Exception> outer = Seq.concat(middle, Seq.of(5, 6))) {
            final var cursor = outer.iteratorEx();
            assertEquals(1, cursor.next());
            first.close();
            assertEquals(3, cursor.next());
            middle.close();
            assertEquals(List.of(5, 6), cursor.toList());
        }
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 64, 65, 5_000 })
    void mapAndOnEachKeepDirectReadsAndAllowNestedReads(final int depth) throws IOException {
        final AtomicInteger reads = new AtomicInteger();
        final AtomicInteger visits = new AtomicInteger();
        final AtomicReference<Throwables.Iterator<Integer, IOException>> cursor = new AtomicReference<>();
        final IOException failure = new IOException("third input");
        Seq<Integer, IOException> chain = Seq.of(new Throwables.Iterator<>() {
            @Override
            public boolean hasNext() {
                throw new AssertionError("direct next must not probe the source");
            }

            @Override
            public Integer next() {
                return reads.incrementAndGet();
            }
        });

        for (int i = 0; i < depth; i++) {
            chain = chain.map(value -> value + 1).onEach(value -> visits.incrementAndGet());
        }
        try (var result = chain.map(value -> {
            if (value == depth + 1) {
                assertEquals(depth + 2, cursor.get().next());
            } else if (value == depth + 3) {
                throw failure;
            }
            return value;
        })) {
            final var it = result.iteratorEx();
            cursor.set(it);
            assertEquals(depth + 1, it.next());
            assertSame(failure, assertThrows(IOException.class, it::next));
            assertEquals(depth + 4, it.next());
        }
        assertEquals(4, reads.get());
        assertEquals(4 * depth, visits.get());
    }

    @Test
    void mixedSelectionsProcessNullsAndStopAtTheFirstRejectedTake() throws IOException {
        final AtomicInteger seen = new AtomicInteger();
        final AtomicInteger drops = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();
        Seq<Integer, IOException> chain = Seq.<Integer, IOException> of(null, 0, 1, 2, 3, 4, 5, 6)
                .onEach(n -> seen.incrementAndGet())
                .onClose(closes::incrementAndGet);
        for (int i = 0; i < 2_000; i++) {
            chain = chain.filter(value -> true)
                    .skipNulls()
                    .dropWhile(value -> value == 0, value -> drops.incrementAndGet())
                    .takeWhile(value -> value < 5)
                    .mapPartial(value -> value % 2 == 0 ? u.Optional.empty() : u.Optional.of(value))
                    .map(value -> value);
        }

        try (var result = chain) {
            final var it = result.iteratorEx();
            assertTrue(it.hasNext());
            assertTrue(it.hasNext());
            assertEquals(3, seen.get());
            assertEquals(1, it.next());
            assertEquals(List.of(3), it.toList());
            assertFalse(it.hasNext());
        }
        assertEquals(1, drops.get());
        assertEquals(7, seen.get());
        assertEquals(1, closes.get());
    }

    @ParameterizedTest
    @ValueSource(ints = { 1, 64, 65, 512 })
    void aFailedSelectionReleasesEveryActiveStageForRetry(final int depth) throws IOException {
        final IOException failure = new IOException("candidate");
        final List<Integer> visits = new ArrayList<>();
        final AtomicReference<Throwables.Iterator<Integer, IOException>> cursor = new AtomicReference<>();
        Seq<Integer, IOException> chain = Seq.of(1, 2, 3, 4);
        for (int i = 0; i < depth; i++) {
            chain = chain.skipUntil(value -> true).map(value -> value);
        }

        chain = chain.filter(value -> {
            visits.add(value);
            assertThrows(IllegalStateException.class, cursor.get()::hasNext);
            if (value == 1) {
                throw failure;
            }
            return value != 2;
        });
        for (int i = 0; i < depth; i++) {
            chain = chain.mapPartialToInt(u.OptionalInt::of);
        }

        try (var result = chain) {
            final var it = result.iteratorEx();
            cursor.set(it);
            assertSame(failure, assertThrows(IOException.class, it::hasNext));
            it.advance(1);
            assertEquals(4, it.next());
            assertFalse(it.hasNext());
        }
        assertEquals(List.of(1, 2, 3, 4), visits);
    }

    @Test
    void closingFromAMiddleSelectionSuppressesTheCandidateAndReleasesTheInput() {
        final AtomicInteger reads = new AtomicInteger();
        final AtomicReference<Seq<Integer, RuntimeException>> owner = new AtomicReference<>();
        Seq<Integer, RuntimeException> chain = Seq.<Integer, RuntimeException> of(1, 2).onEach(value -> reads.incrementAndGet());
        for (int i = 0; i < 256; i++) {
            chain = chain.takeWhile(value -> true);
        }
        chain = chain.mapPartial(value -> {
            owner.get().close();
            return u.Optional.of(value);
        });
        for (int i = 0; i < 256; i++) {
            chain = chain.filter(value -> true);
        }
        try (var result = chain) {
            owner.set(result);
            final var it = result.iteratorEx();
            assertFalse(it.hasNext());
            assertThrows(NoSuchElementException.class, it::next);
        }
        assertEquals(1, reads.get());
    }

    @Test
    void emptyTransformsStillValidateCallbacksAndCloseTheirOwners() {
        final AtomicInteger closed = new AtomicInteger();
        final Seq<Integer, RuntimeException> input = Seq.<Integer, RuntimeException> empty().onClose(closed::incrementAndGet);
        assertThrows(IllegalArgumentException.class, () -> Seq.empty().map(null));
        assertThrows(IllegalArgumentException.class, () -> Seq.empty().filter(null));
        assertThrows(IllegalArgumentException.class, () -> Seq.empty().mapPartial(null));
        assertThrows(IllegalArgumentException.class, () -> Seq.empty().onEach(null));
        assertEquals(0, input.map(value -> value).onEach(value -> {
            throw new AssertionError();
        }).filter(value -> true).mapPartial(u.Optional::of).count());
        assertEquals(1, closed.get());
        assertThrows(IllegalStateException.class, input::count);
    }

    @ParameterizedTest
    @ValueSource(ints = { 0, 1, 2, 3, 4 })
    void lazyFallbackChainsReadAndReleaseEachInputOnce(final int mode) {
        final int depth = 4096;
        final AtomicInteger opened = new AtomicInteger();
        final AtomicInteger closed = new AtomicInteger();
        Seq<Integer, RuntimeException> current = Seq.<Integer, RuntimeException> of(1, 2, 3).onClose(closed::incrementAndGet);
        for (int i = 0; i < depth; i++) {
            final Seq<Integer, RuntimeException> prior = current;
            current = switch (mode == 4 ? i % 4 : mode) {
                case 0 -> Seq.<Integer, RuntimeException> empty().appendIfEmpty(() -> {
                    opened.incrementAndGet();
                    return prior;
                });
                case 1 -> prior.defaultIfEmpty(0);
                case 2 -> prior.ifEmpty(() -> {
                    throw new AssertionError("unexpected fallback");
                });
                default -> Seq.defer(() -> prior);
            };
        }

        assertEquals(0, opened.get());
        final var it = current.iteratorEx();
        try (Seq<Integer, RuntimeException> result = current) {
            assertTrue(it.hasNext());
            assertEquals(1, it.next());
            it.advance(1);
            assertArrayEquals(new Integer[] { 3 }, it.toArray(new Integer[0]));
            assertFalse(it.hasNext());
            assertEquals(0, closed.get());
        }
        assertEquals(mode == 0 ? depth : mode == 4 ? depth / 4 : 0, opened.get());
        assertEquals(1, closed.get());
        assertFalse(it.hasNext());
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void fallbackCyclesAreRememberedIncludingMixedDeferrals(final boolean mixed) {
        final AtomicReference<Seq<Integer, RuntimeException>> left = new AtomicReference<>();
        final AtomicInteger closes = new AtomicInteger();
        final Seq<Integer, RuntimeException> right = mixed ? Seq.defer(left::get) : Seq.<Integer, RuntimeException> empty().defaultIfEmpty(left::get);
        left.set(Seq.<Integer, RuntimeException> empty().appendIfEmpty(() -> right.onClose(closes::incrementAndGet)));
        final var cursor = left.get().iteratorEx();

        try (Seq<Integer, RuntimeException> sequence = left.get()) {
            final var error = assertThrows(IllegalStateException.class, cursor::hasNext);
            assertSame(error, assertThrows(IllegalStateException.class, cursor::next));
            assertSame(error, assertThrows(IllegalStateException.class, () -> right.iteratorEx().count()));
        }
        assertEquals(1, closes.get());
        assertFalse(cursor.hasNext());
    }

    @Test
    void retainingAFallbackChainMarksItsSourceOnlyOncePerSelection() {
        final AtomicInteger marks = new AtomicInteger();
        final Throwables.Iterator<Integer, RuntimeException> source = new Throwables.Iterator<>() {
            private final Iterator<Integer> input = List.of(1, 2).iterator();

            @Override
            Throwables.Iterator<?, ?> markSharedAndNext() {
                marks.incrementAndGet();
                return null;
            }

            @Override
            public boolean hasNext() {
                return input.hasNext();
            }

            @Override
            public Integer next() {
                return input.next();
            }
        };

        Seq<Integer, RuntimeException> chain = Seq.of(source);
        for (int i = 0; i < 1_000; i++) {
            chain = chain.defaultIfEmpty(7);
        }
        try (Seq<Integer, RuntimeException> result = chain) {
            final var first = result.iteratorEx();
            assertEquals(1, first.next());
            assertEquals(2, result.iteratorEx().next());
            assertFalse(first.hasNext());
            assertTrue(marks.get() > 0 && marks.get() <= 2);
        }
    }

    @Test
    void lineModesKeepIndependentOptionsAcrossInterleavedReads() throws Exception {
        final String text = " a \n\t\n\n b ";
        try (var all = Seq.splitToLines(text);
             var nonEmpty = Seq.splitToLines(text, false, true);
             var stripped = Seq.splitToLines(text, true, false);
             var nonBlank = Seq.splitToLines(text, true, true)) {
            assertEquals(List.of("a", "b"), nonBlank.toList());
            assertEquals(List.of(" a ", "\t", " b "), nonEmpty.toList());
            assertEquals(List.of("a", "", "", "b"), stripped.toList());
            assertEquals(List.of(" a ", "\t", "", " b "), all.toList());
        }
    }

    @Test
    void nestedFallbackProbesRetryOnlyTheUndecidedStage() {
        final AtomicInteger probes = new AtomicInteger();
        final IllegalStateException transientFailure = new IllegalStateException();
        final Iterator<Integer> input = new Iterator<>() {
            private boolean available = true;

            @Override
            public boolean hasNext() {
                if (probes.incrementAndGet() == 3) {
                    throw transientFailure;
                }
                return available;
            }

            @Override
            public Integer next() {
                if (!available) {
                    throw new NoSuchElementException();
                }
                available = false;
                return 1;
            }
        };

        try (Seq<Integer, RuntimeException> result = Seq.<Integer, RuntimeException> of(input)
                .defaultIfEmpty(2)
                .defaultIfEmpty(3)
                .defaultIfEmpty(4)
                .defaultIfEmpty(5)) {
            final var it = result.iteratorEx();
            assertSame(transientFailure, assertThrows(IllegalStateException.class, it::hasNext));
            assertTrue(it.hasNext());
            assertEquals(6, probes.get());
            assertEquals(1, it.next());
            assertFalse(it.hasNext());
        }
    }

    @Test
    void lazyFallbackCountsAZeroCostPrefixBeforeCheckingCycleOverflow() {
        final AtomicInteger opens = new AtomicInteger();
        final var result = Seq.<Integer, RuntimeException> empty().defaultIfEmpty(() -> {
            opens.incrementAndGet();
            return Seq.<Integer, RuntimeException> repeat(7, Long.MAX_VALUE).cycled(2);
        });
        assertEquals(Long.MAX_VALUE, result.skip(Long.MAX_VALUE).count());
        assertEquals(1, opens.get());
    }

    @Test
    void fallbackKeepsTheRecursiveChoiceButFinishesAnAlreadyStartedProbe() {
        final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> cursor = new AtomicReference<>();
        final AtomicInteger probes = new AtomicInteger();
        final Iterator<Integer> late = new Iterator<>() {
            @Override
            public boolean hasNext() {
                probes.incrementAndGet();
                return true;
            }

            @Override
            public Integer next() {
                throw new AssertionError("must not replace the recursive choice");
            }
        };

        try (Seq<Integer, RuntimeException> result = Seq.<Integer, RuntimeException> empty().appendIfEmpty(() -> {
            // This supplier's temporary empty result selects the outer fallback.
            assertEquals(30, cursor.get().next());
            return Seq.of(late);
        }).appendIfEmpty(List.of(30, 31))) {
            cursor.set(result.iteratorEx());
            assertEquals(List.of(31), cursor.get().toList());
            assertEquals(1, probes.get());
        }
    }

    @Test
    void fallbackProbeDetectsACycleThroughItsPrimarySource() {
        final AtomicReference<Seq<Integer, RuntimeException>> tail = new AtomicReference<>();
        final Seq<Integer, RuntimeException> source = Seq.defer(tail::get);
        try (Seq<Integer, RuntimeException> result = source.defaultIfEmpty(1).defaultIfEmpty(2)) {
            tail.set(result);
            final var failure = assertThrows(IllegalStateException.class, result.iteratorEx()::next);
            assertSame(failure, assertThrows(IllegalStateException.class, source.iteratorEx()::count));
        }
    }

    @Test
    void closingAFallbackIteratorDoesNotStealOwnershipOfItsSequence() {
        final RuntimeException primary = new IllegalArgumentException();
        final RuntimeException secondary = new IllegalStateException();
        final List<String> order = new ArrayList<>();
        final Seq<Integer, RuntimeException> leaf = Seq.<Integer, RuntimeException> of(1).onClose(() -> {
            order.add("leaf");
            throw primary;
        });
        final Seq<Integer, RuntimeException> parent = Seq.<Integer, RuntimeException> empty().onClose(() -> {
            order.add("parent");
            throw secondary;
        }).defaultIfEmpty(() -> leaf);
        final Seq<Integer, RuntimeException> chain = Seq.<Integer, RuntimeException> empty().appendIfEmpty(() -> parent);
        final var it = chain.iteratorEx();
        assertTrue(it.hasNext());
        it.closeResource();
        assertFalse(it.hasNext());
        assertTrue(order.isEmpty());
        assertSame(primary, assertThrows(IllegalArgumentException.class, chain::close));
        assertArrayEquals(new Throwable[] { secondary }, primary.getSuppressed());
        chain.close();
        assertEquals(List.of("leaf", "parent"), order);
    }

    @ParameterizedTest
    @CsvSource({ "false, advance", "false, count", "false, skipCount", "true, advance", "true, count", "true, skipCount" })
    void anActiveStreamBridgeStopsIfTheDelegateClosesDuringAProbe(final boolean deferred, final String operation) {
        final AtomicReference<Seq<Integer, RuntimeException>> owner = new AtomicReference<>();
        final AtomicInteger reads = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();
        final AtomicInteger sourceCloses = new AtomicInteger();
        final Iterator<Integer> source = new Iterator<>() {
            @Override
            public boolean hasNext() {
                if (reads.get() == 2) {
                    owner.get().close();
                }
                return reads.get() < 4;
            }

            @Override
            public Integer next() {
                assertEquals(0, closes.get(), "read from the mapped stream after close");
                return reads.incrementAndGet();
            }
        };

        final Seq<Integer, RuntimeException> input = Seq.<Integer, RuntimeException> just(0).onClose(sourceCloses::incrementAndGet);
        try (Seq<Integer, RuntimeException> result = input.transformViaStream(unused -> Stream.of(source).onClose(closes::incrementAndGet), deferred)) {
            owner.set(result);
            final var cursor = result.iteratorEx();
            assertTrue(cursor.hasNext()); // Start the delegate before asking for a bulk operation.
            switch (operation) {
                case "advance" -> cursor.advance(4);
                case "count" -> assertEquals(2, result.count());
                case "skipCount" -> assertEquals(1, result.skip(1).count());
                default -> throw new AssertionError(operation);
            }
            assertFalse(cursor.hasNext());
        }
        assertEquals(2, reads.get());
        assertEquals(1, closes.get());
        assertEquals(1, sourceCloses.get());
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void indexedRechecksOverflowAfterAReentrantReadOrSkip(final boolean skip) {
        final AtomicReference<Throwables.Iterator<Indexed<Integer>, RuntimeException>> cursor = new AtomicReference<>();
        final Throwables.Iterator<Integer, RuntimeException> source = new Throwables.Iterator<>() {
            private boolean primed;
            private int reads;

            @Override
            boolean supportsFailureAtomicAdvance() {
                return !primed;
            }

            @Override
            public void advance(final long n) {
                assertEquals(Long.MAX_VALUE, n);
                primed = true;
            }

            @Override
            public boolean hasNext() {
                return reads < 3;
            }

            @Override
            public Integer next() {
                assertTrue(primed);
                if (reads++ == 0) {
                    if (skip) {
                        cursor.get().advance(1);
                    } else {
                        assertEquals(Long.MAX_VALUE, cursor.get().next().longIndex());
                    }
                }
                return reads;
            }
        };

        try (var seq = Seq.of(source).indexed()) {
            final var it = seq.iteratorEx();
            cursor.set(it);
            it.advance(Long.MAX_VALUE);
            assertThrows(ArithmeticException.class, it::next);
            assertThrows(ArithmeticException.class, it::next);
        }
    }

    @Test
    void mapMultiExposesOnlySuccessfulExpansions() throws IOException {
        final AtomicReference<Throwables.Iterator<Integer, IOException>> output = new AtomicReference<>();
        final IOException failure = new IOException("uncommitted");
        final Iterator<Integer> source = new Iterator<>() {
            private int index;
            private boolean probing;
            private boolean advancing;

            @Override
            public boolean hasNext() {
                if (!probing) {
                    probing = true;
                    assertThrows(IllegalStateException.class, output.get()::hasNext);
                }
                return index < 2;
            }

            @Override
            public Integer next() {
                if (!advancing) {
                    advancing = true;
                    assertThrows(IllegalStateException.class, output.get()::next);
                }
                return ++index;
            }
        };

        try (Seq<Integer, IOException> mapped = Seq.<Integer, IOException> of(source).mapMulti((value, emit) -> {
            emit.accept(value);
            assertThrows(IllegalStateException.class, output.get()::hasNext);
            assertThrows(IllegalStateException.class, output.get()::next);
            if (value == 1) {
                throw failure;
            }
            emit.accept(-value);
        })) {
            final var it = mapped.iteratorEx();
            output.set(it);
            assertSame(failure, assertThrows(IOException.class, it::next));
            assertEquals(List.of(2, -2), it.toList());
        }
    }

    @Test
    void mapMultiCloseTakesPriorityDuringEmission() {
        final AtomicReference<Seq<Integer, RuntimeException>> mapped = new AtomicReference<>();
        final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> output = new AtomicReference<>();
        mapped.set(Seq.<Integer, RuntimeException> of(1, 2).mapMulti((value, emit) -> {
            emit.accept(value);
            mapped.get().close();
            assertFalse(output.get().hasNext());
            assertThrows(NoSuchElementException.class, output.get()::next);
        }));
        output.set(mapped.get().iteratorEx());
        assertFalse(output.get().hasNext());
        assertThrows(NoSuchElementException.class, output.get()::next);
    }

    @ParameterizedTest
    @ValueSource(booleans = { true, false })
    void firstCycleCannotBeFrozenDuringTheLastCallback(final boolean infinite) {
        final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> active = new AtomicReference<>();
        final AtomicInteger calls = new AtomicInteger();
        final Seq<Integer, RuntimeException> source = Seq.<Integer, RuntimeException> of(1, 2, 3).onEach(value -> {
            calls.incrementAndGet();
            if (value == 3) {
                final Throwables.Iterator<Integer, RuntimeException> cursor = active.get();
                assertThrows(IllegalStateException.class, cursor::hasNext);
                assertThrows(IllegalStateException.class, cursor::next);
                assertThrows(IllegalStateException.class, () -> cursor.advance(1));
                if (!infinite) {
                    assertThrows(IllegalStateException.class, cursor::count);
                    assertThrows(IllegalStateException.class, cursor::toArray);
                }
            }
        });

        try (Seq<Integer, RuntimeException> cycle = infinite ? source.cycled() : source.cycled(2)) {
            final Throwables.Iterator<Integer, RuntimeException> cursor = cycle.iteratorEx();
            active.set(cursor);
            assertEquals(1, cursor.next());
            cursor.advance(2);
            assertEquals(1, cursor.next());
            assertEquals(2, cursor.next());
            assertEquals(3, cursor.next());
            assertEquals(infinite, cursor.hasNext());
            assertEquals(3, calls.get());
        }
    }

    @Test
    void failedRecursiveCycleDrainLeavesTheUnconsumedSuffixRetryable() {
        final class Source implements Iterator<Integer> {
            private Throwables.Iterator<Integer, RuntimeException> active;
            private int index;
            private boolean attempted;

            @Override
            public boolean hasNext() {
                if (index == 3 && !attempted) {
                    attempted = true;
                    active.next();
                }

                return index < 4;
            }

            @Override
            public Integer next() {
                return ++index;
            }
        }

        final Source source = new Source();
        try (Seq<Integer, RuntimeException> cycle = Seq.<Integer, RuntimeException> of(source).cycled(2)) {
            final Throwables.Iterator<Integer, RuntimeException> cursor = cycle.iteratorEx();
            source.active = cursor;
            assertEquals(1, cursor.next());
            assertThrows(IllegalStateException.class, cursor::count);
            assertEquals(3, source.index);
            assertEquals(List.of(2, 3, 4, 1, 2, 3, 4), cursor.toList());
            assertFalse(cursor.hasNext());
        }
    }

    @Test
    void partialCycleRejectsAnOversizedArrayBeforeReadingTheRest() {
        final class Source extends Throwables.Iterator<Integer, RuntimeException> {
            private Throwables.Iterator<Integer, RuntimeException> active;
            private int index;

            @Override
            public boolean hasNext() {
                return index < Integer.MAX_VALUE;
            }

            @Override
            public Integer next() {
                if (index >= 2) {
                    throw new AssertionError("The size check should precede any further source read");
                }

                return ++index;
            }

            @Override
            long remainingForCount() {
                assertThrows(IllegalStateException.class, active::hasNext);
                return Integer.MAX_VALUE - index;
            }
        }

        final Source source = new Source();
        try (Seq<Integer, RuntimeException> cycle = Seq.of(source).cycled(2)) {
            final Throwables.Iterator<Integer, RuntimeException> cursor = cycle.iteratorEx();
            source.active = cursor;
            assertEquals(1, cursor.next());
            assertThrows(IllegalStateException.class, cursor::toArray);
            assertThrows(IllegalStateException.class, () -> cursor.toArray(new Integer[0]));
            assertThrows(IllegalStateException.class, cursor::toList);
            assertEquals(1, source.index);
            assertEquals(2, cursor.next());
        }
    }

    // This stand-in for a very long repeat permits only its first callback. A failed
    // shortcut must stop immediately, before a regression can materialize the input.
    private static final class CycleInput<E extends Exception> extends Throwables.Iterator<Integer, E> {
        private long remaining;
        private long excess;
        private int reads;
        private int closes;

        CycleInput(final long length) {
            remaining = length;
        }

        @Override
        public boolean hasNext() {
            return remaining > 0;
        }

        @Override
        public Integer next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            if (++reads > 1) {
                throw new AssertionError("An exact count should advance the suffix in bulk");
            }
            advance(1);
            return 1;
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
        boolean countFitsInLong() {
            return excess == 0;
        }

        @Override
        public void advance(final long n) {
            // A period may initially exceed the largest reported size.
            final long consumed = Math.min(excess, n);
            excess -= consumed;
            remaining -= Math.min(n - consumed, remaining);
        }

        @Override
        protected void closeResourceInternal() {
            closes++;
        }
    }

    @Test
    void countingAnOpenedCycleCanConsumeAnExactRemainderWithoutCachingIt() {
        final AtomicInteger calls = new AtomicInteger();
        final var source = new CycleInput<RuntimeException>(Integer.MAX_VALUE);
        assertEquals(2L * Integer.MAX_VALUE, Seq.of(source).cycled(2).onFirst(x -> calls.incrementAndGet()).count());
        assertEquals(1, calls.get());
        assertFalse(source.hasNext());

        final var skipped = new CycleInput<RuntimeException>(Integer.MAX_VALUE);
        assertEquals(2L * Integer.MAX_VALUE - 3, Seq.of(skipped).cycled(2).mapFirst(x -> calls.incrementAndGet()).skip(3).count());
        assertEquals(2, calls.get());
        assertFalse(skipped.hasNext());
    }

    @Test
    void aWideSkipIsDeductedBeforeCheckingOverflowAndRespectsLongLimits() {
        final long max = Long.MAX_VALUE;
        for (final long rounds : new long[] { 2, 3, 4 }) {
            final var input = new CycleInput<RuntimeException>(max);
            final var result = Seq.of(input).cycled(rounds).skip(max).skip(max);
            if (rounds == 4) {
                assertThrows(ArithmeticException.class, result::count);
                assertEquals(max, input.remaining);
            } else {
                assertEquals(rounds == 2 ? 0 : max, result.count());
                assertEquals(0, input.remaining);
            }
            assertEquals(0, input.reads);
            assertEquals(1, input.closes);
        }

        final var saturated = new CycleInput<RuntimeException>(max);
        saturated.excess = 7;
        assertEquals(14, Seq.of(saturated).cycled(2).skip(max).skip(max).count());
        assertEquals(0, saturated.remaining);
        assertEquals(0, saturated.reads);

        final var bounded = new CycleInput<RuntimeException>(max);
        assertEquals(max, Seq.of(bounded).cycled(4).skip(max).skip(max).limit(max).count());
        assertEquals(0, bounded.remaining);
        final var tail = new CycleInput<RuntimeException>(max);
        assertEquals(7, Seq.of(tail).cycled(3).skip(max).skip(max).takeLast(7).count());
        assertEquals(0, tail.remaining);
    }

    @Test
    void aWideWindowHonorsFirstCallbacksAndStopsAtTheRequestedInputPosition() {
        final long max = Long.MAX_VALUE;
        final AtomicInteger calls = new AtomicInteger();
        final var input = new CycleInput<RuntimeException>(max);
        final var cycle = Seq.of(input).mapFirst(x -> x + 1).cycled(3);
        final var delayed = Seq.<Integer, RuntimeException> defer(() -> cycle.onFirst(value -> {
            assertEquals(2, value);
            calls.incrementAndGet();
        }));

        assertEquals(5, delayed.skipLast(7).skip(Integer.MAX_VALUE).limit(5).count());
        assertEquals(max - Integer.MAX_VALUE - 7 - 5, input.remaining);
        assertEquals(1, calls.get());
        assertEquals(1, input.reads);
        assertEquals(1, input.closes);

        final var inside = new CycleInput<RuntimeException>(max);
        assertEquals(11, Seq.of(inside).onFirst(x -> calls.incrementAndGet()).cycled(3).skip(max).skip(max).limit(11).count());
        assertEquals(2, calls.get());
        assertEquals(0, inside.remaining);

        final var unused = new CycleInput<RuntimeException>(max);
        assertEquals(0, Seq.of(unused).cycled(2).onFirst(x -> calls.incrementAndGet()).skip(max).skip(max).limit(0).count());
        assertEquals(2, calls.get());
        assertEquals(0, unused.reads);
        assertEquals(1, unused.closes);
    }

    @Test
    void aWideWindowStopsWhenItsFirstCallbackClosesOrThrows() throws IOException {
        final long max = Long.MAX_VALUE;
        final var input = new CycleInput<IOException>(max);
        final AtomicReference<Seq<Integer, IOException>> owner = new AtomicReference<>();
        owner.set(Seq.of(input).cycled(3).onFirst(x -> owner.get().close()).skip(max).skip(max).limit(5));
        assertEquals(0, owner.get().count());
        assertEquals(max - 1, input.remaining);
        assertEquals(1, input.closes);

        final var failing = new CycleInput<IOException>(max);
        final IOException failure = new IOException("inside the cycle");
        final var result = Seq.of(failing).onFirst(x -> {
            throw failure;
        }).cycled(3).skip(max).skip(max);
        assertSame(failure, assertThrows(IOException.class, result::count));
        assertEquals(max - 1, failing.remaining);
        assertEquals(1, failing.closes);
    }

    @Test
    void aFirstCallbackCanRetainTheCycleBeforeCountingAShortPrefix() {
        for (final var range : List.of(Seq.<RuntimeException> range(0, 2048), Seq.<RuntimeException> rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE))) {
            final var input = range.iteratorEx();
            final long before = input.remainingForCount();
            final var cycle = range.cycled(2);
            final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> alias = new AtomicReference<>();
            assertEquals(1_025, cycle.onFirst(x -> alias.set(cycle.iteratorEx())).skip(1).limit(1_025).count());
            assertEquals(before - 1_026, input.remainingForCount());
            assertEquals((before == 2048 ? 0 : Integer.MIN_VALUE) + 1_026, alias.get().next());
        }
    }

    @Test
    void countingAPrefixHonorsCloseDuringTheFirstRead() {
        final var range = Seq.<RuntimeException> range(0, 2048);
        final var input = range.iteratorEx();
        final var deferred = Seq.<Integer, RuntimeException> defer(() -> range.cycled(2));
        assertEquals(0, deferred.onFirst(value -> deferred.close()).skip(1).limit(1_025).count());
        assertEquals(2047, input.remainingForCount());

        final var second = Seq.<RuntimeException> range(0, 2048);
        final var raw = second.iteratorEx();
        final AtomicReference<Seq<Integer, RuntimeException>> owner = new AtomicReference<>();
        owner.set(second.cycled(2).onFirst(value -> owner.get().close()).limit(1_025));
        assertEquals(1, owner.get().count());
        assertEquals(2047, raw.remainingForCount());

        final var third = Seq.<RuntimeException> range(0, 32);
        final var rest = third.iteratorEx();
        owner.set(third.cycled(2).mapFirst(value -> {
            owner.get().close();
            return value;
        }).skip(2).limit(1));
        assertEquals(0, owner.get().count());
        assertEquals(31, rest.remainingForCount());
    }

    @Test
    void aLaterCallbackCanKeepTheReplayAndRetryAfterAFailedRead() {
        for (final boolean fail : List.of(false, true)) {
            final AtomicReference<Seq<Integer, RuntimeException>> owner = new AtomicReference<>();
            final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> alias = new AtomicReference<>();
            final IllegalArgumentException failure = new IllegalArgumentException("later callback");
            final var source = Seq.<RuntimeException> range(0, 32).onEach(value -> {
                if (value == 4) {
                    alias.set(owner.get().iteratorEx());
                    if (fail) {
                        throw failure;
                    }
                }
            });
            final var cycle = source.cycled(5);
            owner.set(cycle);
            final var count = cycle.onFirst(value -> assertEquals(0, value)).skip(1).limit(100);
            if (fail) {
                assertSame(failure, assertThrows(IllegalArgumentException.class, count::count));
                assertEquals(5, alias.get().next());
                assertEquals(31L * 5 - 5, alias.get().count());
            } else {
                assertEquals(100, count.count());
                assertEquals(5, alias.get().next());
                assertEquals(32L * 5 - 102, alias.get().count());
            }
        }
    }

    @Test
    void aRetainedCycleCanStillReplayTheRemainderOfABoundedCount() {
        final var small = Seq.<Integer, RuntimeException> repeat(7, 12).cycled(2);
        final var first = small.iteratorEx();
        assertEquals(4, small.onFirst(value -> assertEquals(7, value)).limit(4).count());
        assertEquals(7, first.next());
        assertEquals(19, first.count());

        final long max = Long.MAX_VALUE;
        final var large = Seq.<Integer, RuntimeException> of(0, 1, 2).cycled(max);
        final var next = large.iteratorEx();
        assertEquals(3, large.onFirst(value -> assertEquals(0, value)).skip(max).skip(max).limit(3).count());
        assertEquals(2, next.next());
        assertEquals(max - 4, next.count());
    }

    @Test
    void aCountAfterAnExactTailOnlyAdvancesTheRequiredInput() throws Exception {
        final int width = Integer.MAX_VALUE;
        final long length = Long.MAX_VALUE;
        // Check the count hook directly before the large pipeline, so losing the
        // shortcut fails here instead of trying to construct a two-billion-value deque.
        final var source = Seq.<Integer, RuntimeException> repeat(7, length);
        final var before = source.iteratorEx();
        try (var skipped = source.skipLast(width)) {
            assertEquals(3, skipped.iteratorEx().tryCountCyclePrefix(4, 3));
            assertEquals(length - width - 7, before.remainingForCount());
        }

        final var repeated = Seq.<Integer, RuntimeException> repeat(7, length);
        final var tail = repeated.iteratorEx();
        try (var taken = repeated.takeLast(width)) {
            assertEquals(3, taken.iteratorEx().tryCountCyclePrefix(4, 3));
            assertFalse(tail.hasNext());
            assertThrows(IllegalStateException.class, repeated::count);
        }

        assertEquals(3, Seq.repeat("x", length).skipLast(width).skip(4).limit(3).count());
        assertEquals(3, Seq.repeat("x", length).takeLast(width).skip(4).limit(3).count());
        assertEquals(0, Seq.repeat("x", length).skipLast(width).skip(length).skip(length).limit(3).count());
        assertEquals(0, Seq.repeat("x", length).takeLast(width).skip(length).skip(length).limit(3).count());
    }

    @Test
    void anExactTailAccountsForBufferedValuesAndPreservesAliases() throws Exception {
        final var source = Seq.<RuntimeException> range(0, 12);
        final var raw = source.iteratorEx();
        final var skipped = source.skipLast(3);
        assertEquals(0, skipped.iteratorEx().next());
        assertEquals(3, skipped.skip(2).limit(3).count());
        assertEquals(3, raw.remainingForCount());
        assertEquals(9, raw.next());

        final Integer[] values = { 1, null, 3, 4, 5 };
        assertEquals(1, Seq.of(values).skipLast(2).skip(2).limit(20).count());
        assertEquals(2, Seq.ofReversed(values).takeLast(3).skip(1).limit(20).count());
        assertEquals(List.of(4, 5), Seq.of(values).takeLast(2).toList());
        assertEquals(List.of(6, 4, 2), Seq.range(100, 0, -2).takeLast(3).toList());
        assertEquals(List.of(7, 7), Seq.repeat(7, 50_000).takeLast(2).toList());
    }

    @Test
    void aRepeatedTailUsesTheOriginalValueAndConsumesOnlyItsLookahead() throws Exception {
        final Object item = new Object();
        final int width = 65_536;
        final var source = Seq.<Object, RuntimeException> repeat(item, width + 9);
        final var cursor = source.iteratorEx();

        try (var shorter = source.skipLast(width)) {
            final var it = shorter.iteratorEx();
            assertThrows(IllegalArgumentException.class, () -> cursor.forEachRemaining(null));
            assertEquals(width + 9, cursor.remainingForCount());
            assertTrue(it.hasNext());
            assertEquals(9, cursor.remainingForCount());
            assertSame(item, it.next());
            assertSame(item, cursor.next());
            assertEquals(7, shorter.limit(10).count());
            assertFalse(it.hasNext());
        }

        final var repeated = Seq.<Object, RuntimeException> repeat(item, width + 9);
        final var raw = repeated.iteratorEx();
        final AtomicReference<Throwables.Iterator<Object, RuntimeException>> suffix = new AtomicReference<>();
        repeated.onClose(() -> {
            assertFalse(raw.hasNext());
            assertSame(item, suffix.get().next());
        });
        try (var tail = repeated.takeLast(width)) {
            suffix.set(tail.iteratorEx());
            assertTrue(suffix.get().hasNext());
            assertSame(item, suffix.get().next());
            assertEquals(width - 2, tail.count());
            assertFalse(suffix.get().hasNext());
        }

        assertSame(item, Seq.repeat(item, width * 2L + 1).skipLast(width).skip(width).first().get());
        assertSame(item, Seq.repeat(item, width * 2L).takeLast(width).skip(width - 1).first().get());
        assertEquals(java.util.Collections.nCopies(3, null), Seq.repeat(null, 7).skipLast(4).toList());
        assertEquals(java.util.Collections.nCopies(4, null), Seq.repeat(null, 7).takeLast(4).toList());
    }

    @Test
    void aRangeLookaheadSurvivesGapsLeftByAReusedSourceIterator() {
        final var input = Seq.<RuntimeException> range(0, 17);
        final var raw = input.iteratorEx();
        raw.advance(1);
        try (var skipped = input.skipLast(4)) {
            final var cursor = skipped.iteratorEx();
            assertTrue(cursor.hasNext());
            assertEquals(12, raw.remainingForCount());
            raw.advance(2); // 1, 2, 3, 4 remain buffered, 5 and 6 never enter the window
            assertEquals(1, cursor.next());
            assertEquals(8, raw.next());
            cursor.advance(2);
            assertEquals(4, cursor.next());
            assertEquals(7, cursor.next());
            assertEquals(13, raw.next());
            assertEquals(List.of(9, 10, 11), cursor.toList());
            assertFalse(raw.hasNext());
        }

        // Check the arithmetic path on a small window before using the maximum width.
        try (var shortRange = Seq.<RuntimeException> range(0, 10).skipLast(3)) {
            final var cursor = shortRange.iteratorEx();
            assertTrue(cursor.supportsFailureAtomicAdvance());
            assertTrue(cursor.hasNext());
            assertEquals(2, cursor.skipBuffered(2));
            assertEquals(2, cursor.next());
        }
        final int min = Integer.MIN_VALUE;
        final int max = Integer.MAX_VALUE;
        assertEquals(min, Seq.<RuntimeException> rangeClosed(min, max).skipLast(max).first().get());
        assertEquals(0, Seq.<RuntimeException> rangeClosed(min, max).skipLast(max).skip(1L << 31).first().get());
        assertEquals(-1, Seq.<RuntimeException> rangeClosed(max, min, -1).skipLast(max).skip(1L << 31).first().get());
        assertTrue(Seq.<RuntimeException> range(0, max).skipLast(max).toList().isEmpty());
    }

    private static void checkReorderedTailPositions() {
        // Verify that a small lookahead can be skipped without a queue
        // before testing the same path with a width of Integer.MAX_VALUE.
        try (var prefix = Seq.<RuntimeException> range(0, 20).rotated(3).skipLast(4)) {
            final var cursor = prefix.iteratorEx();
            assertTrue(cursor.hasNext());
            assertEquals(2, cursor.skipBuffered(2));
            assertEquals(19, cursor.next());
        }
        for (final boolean largest : new boolean[] { false, true }) {
            final var source = Seq.<RuntimeException> range(0, 20).rotated(3);
            try (var tail = largest ? source.top(6) : source.takeLast(6)) {
                final var cursor = tail.iteratorEx();
                assertTrue(cursor.hasNext());
                assertEquals(2, cursor.skipBuffered(2));
                final var values = cursor.toList();
                if (largest) {
                    assertEquals(4, values.size());
                    assertTrue(values.stream().allMatch(value -> value >= 14));
                } else {
                    assertEquals(List.of(13, 14, 15, 16), values);
                }
            }
        }
    }

    @Test
    void reorderedTailsReservePositionsAcrossTheFullIntegerDomain() {
        checkReorderedTailPositions();
        final int min = Integer.MIN_VALUE;
        final int max = Integer.MAX_VALUE;
        assertEquals(max, Seq.<RuntimeException> rangeClosed(min, max).rotated(1).skipLast(max).first().get());
        assertEquals(-1, Seq.<RuntimeException> rangeClosed(min, max).rotated(1).skipLast(max).skip(1L << 31).first().get());
        assertEquals(0, Seq.<RuntimeException> rangeClosed(min, max).rotated(1).takeLast(max).first().get());
        assertEquals(-2, Seq.<RuntimeException> rangeClosed(min, max).reversed().takeLast(max).first().get());
        assertEquals(List.of(max - 1, max), Seq.<RuntimeException> rangeClosed(min, max).rotated(1).top(2).sorted().toList());
        assertEquals(max, Seq.<RuntimeException> rangeClosed(min, max).rotated(8).top(max).count());
        assertEquals(7, Seq.<Integer, RuntimeException> repeat(7, Long.MAX_VALUE).rotated(-2).skipLast(max).skip(Long.MAX_VALUE - max - 1).first().get());
        assertEquals(7, Seq.<Integer, RuntimeException> repeat(7, Long.MAX_VALUE).reversed().takeLast(max).skip(max - 1).first().get());
    }

    @Test
    void reorderedTailTracksSourceGapsAndClosesBeforeReturningItsArray() {
        final var rotated = Seq.<RuntimeException> range(0, 12).rotated(4);
        final var raw = rotated.iteratorEx();
        try (var shortened = rotated.skipLast(3)) {
            final var cursor = shortened.iteratorEx();
            assertTrue(cursor.hasNext());
            assertEquals(11, raw.next());
            assertEquals(8, cursor.next());
            assertEquals(1, raw.next());
            assertEquals(List.of(9, 10, 0, 2, 3, 4), cursor.toList());
        }

        final var ranked = Seq.<RuntimeException> range(0, 10).rotated(3);
        assertEquals(7, ranked.iteratorEx().next());
        assertEquals(List.of(0, 1, 2, 3), ranked.top(4, Comparator.reverseOrder()).sorted().toList());

        final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> cursor = new AtomicReference<>();
        final var order = Seq.<RuntimeException> range(0, 12).reversed().onClose(() -> assertEquals(3, cursor.get().next()));
        final var tail = order.takeLast(4);
        cursor.set(tail.iteratorEx());
        assertArrayEquals(new Integer[] { 2, 1, 0 }, tail.toArray(length -> {
            assertFalse(cursor.get().hasNext());
            return new Integer[length];
        }));
    }

    @Test
    void aReorderedTailRetainsAPublishedWindowAfterFailureToClose() {
        final var failure = new IllegalStateException("close");
        final var order = Seq.<RuntimeException> range(0, 12).rotated(-1).onClose(() -> {
            throw failure;
        });
        try (var suffix = order.takeLast(3)) {
            final var it = suffix.iteratorEx();
            assertSame(failure, assertThrows(IllegalStateException.class, it::hasNext));
            assertEquals(List.of(10, 11, 0), it.toList());
        }

        final AtomicReference<Seq<Integer, RuntimeException>> active = new AtomicReference<>();
        final var closing = Seq.<RuntimeException> range(0, 8).onClose(() -> active.get().close()).reversed().takeLast(3);
        active.set(closing);
        assertTrue(closing.toList().isEmpty());
    }

    @Test
    void reorderedStepsRetainTheirGapAndRejectImpossibleStorageBeforeAllocation() {
        checkReorderedTailPositions();
        final var order = Seq.<RuntimeException> range(0, 12).rotated(2).step(3);
        assertEquals(10, order.iteratorEx().next());
        assertEquals(List.of(1, 4, 7), order.toList());

        final int min = Integer.MIN_VALUE;
        final int max = Integer.MAX_VALUE;
        assertThrows(IllegalStateException.class, () -> Seq.rangeClosed(min, max).rotated(1).step(2).toList());
        assertThrows(IllegalStateException.class, () -> Seq.repeat(7, Long.MAX_VALUE).reversed().step(3).limit(max).toCollection(ArrayList::new));
        assertThrows(IllegalStateException.class, () -> Seq.rangeClosed(min, max).rotated(1).skipLast(max).toList());
        assertThrows(IllegalStateException.class, () -> Seq.rangeClosed(min, max).rotated(1).takeLast(max).toArray());
        assertThrows(IllegalStateException.class, () -> Seq.rangeClosed(min, max).reversed().top(max).toArray(Integer[]::new));
        assertThrows(IllegalStateException.class, () -> Seq.rangeClosed(min, max).reversed().intersperse(9).limit(max).toCollection(ArrayList::new));
    }

    @Test
    void skippingNullsRecognizesReorderedRunsAndRetainsLookahead() throws Exception {
        final var order = Seq.<RuntimeException> range(0, 7).rotated(2);
        final var alias = order.iteratorEx();
        try (var filtered = order.skipNulls()) {
            final var it = filtered.iteratorEx();
            assertTrue(it.hasNext());
            assertEquals(6, alias.next());
            assertEquals(5, it.next());
            assertEquals(5, it.skipBuffered(Long.MAX_VALUE));
            assertFalse(it.hasNext());
        }
        assertEquals(1L << 32, Seq.rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).reversed().skipNulls().count());
        assertEquals(Long.MAX_VALUE, Seq.repeat(7, Long.MAX_VALUE).rotated(1).skipNulls().count());
        assertEquals(0, Seq.repeat(null, Long.MAX_VALUE).reversed().skipNulls().count());
    }

    private static void checkCompactRangeTail() {
        // Probe a small window before using billion-element inputs. A regression
        // should fail this assertion before any large buffer could be allocated.
        try (var tail = Seq.<RuntimeException> range(0, 20).takeLast(6)) {
            final var cursor = tail.iteratorEx();
            assertTrue(cursor.supportsFailureAtomicAdvance());
            assertTrue(cursor.hasNext());
            assertEquals(2, cursor.skipBuffered(2));
            assertEquals(16, cursor.next());
        }
    }

    @Test
    void aRangeTailKeepsTheOriginalStrideAndPositionAcrossTheFullIntDomain() {
        checkCompactRangeTail();
        final int min = Integer.MIN_VALUE;
        final int max = Integer.MAX_VALUE;
        assertEquals(1, Seq.<RuntimeException> rangeClosed(min, max).takeLast(max).first().get());
        assertEquals(-2, Seq.<RuntimeException> rangeClosed(max, min, -1).takeLast(max).first().get());
        assertEquals(List.of(max, -1), Seq.<RuntimeException> rangeClosed(max, min, min).takeLast(max).toList());
        assertEquals(List.of(min, -1, max - 1), Seq.<RuntimeException> rangeClosed(min, max, max).takeLast(max).toList());

        final var seq = Seq.<RuntimeException> rangeClosed(min, max);
        final var source = seq.iteratorEx();
        assertThrows(IllegalArgumentException.class, () -> source.forEachRemaining(null));
        source.advance((1L << 32) - 3);
        try (var tail = seq.takeLast(max)) {
            final var cursor = tail.iteratorEx();
            cursor.advance(0);
            assertTrue(source.hasNext());
            cursor.advance(1);
            assertFalse(source.hasNext());
            assertArrayEquals(new Integer[] { max - 1, max }, tail.toArray(Integer[]::new));
        }
    }

    @Test
    void aRangeTailPublishesBeforeCloseAndDrainsBeforeTheArrayGenerator() {
        checkCompactRangeTail();
        final int max = Integer.MAX_VALUE;
        final var seq = Seq.<RuntimeException> rangeClosed(Integer.MIN_VALUE, max);
        final var source = seq.iteratorEx();
        final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> active = new AtomicReference<>();
        seq.onClose(() -> {
            assertFalse(source.hasNext());
            final var loaded = active.get();
            assertEquals(1, loaded.next());
            loaded.advance(max - 4L);
        });
        final var tail = seq.takeLast(max);
        active.set(tail.iteratorEx());
        assertEquals(List.of(max - 2, max - 1, max), tail.limit(Long.MAX_VALUE).toCollection(ArrayList::new));

        final Integer[] destination = { 0, 0, 0, 17 };
        assertSame(destination, Seq.<RuntimeException> range(3, 20, 3).takeLast(3).toArray(length -> destination));
        assertArrayEquals(new Integer[] { 12, 15, 18, 17 }, destination);
        assertThrows(ArrayStoreException.class, () -> Seq.range(0, 5).takeLast(2).toArray(String[]::new));

        final var failure = new IllegalStateException("array generator");
        final var failing = Seq.<RuntimeException> rangeClosed(19, -30, -2).takeLast(4);
        final var cursor = failing.iteratorEx();
        assertSame(failure, assertThrows(IllegalStateException.class, () -> failing.toArray(length -> {
            assertEquals(4, length);
            assertFalse(cursor.hasNext());
            throw failure;
        })));

        final var input = Seq.<RuntimeException> range(10, 16).onClose(() -> {
            throw failure;
        });
        try (var suffix = input.takeLast(2)) {
            final var it = suffix.iteratorEx();
            assertFalse(it.supportsFailureAtomicAdvance());
            assertSame(failure, assertThrows(IllegalStateException.class, it::hasNext));
            assertTrue(it.supportsFailureAtomicAdvance());
            assertEquals(List.of(14, 15), it.toList());
        }
    }

    @Test
    void oversizedRangeAndRepeatTailsRejectListStorageBeforeExpansion() {
        checkCompactRangeTail();
        final int max = Integer.MAX_VALUE;
        final AtomicInteger generated = new AtomicInteger();
        assertThrows(IllegalStateException.class, () -> Seq.rangeClosed(-max, max).takeLast(max).toArray(size -> {
            generated.incrementAndGet();
            return new Integer[size];
        }));
        assertEquals(0, generated.get());
        assertThrows(IllegalStateException.class, () -> Seq.repeat(null, Long.MAX_VALUE).takeLast(max).toArray());
        assertThrows(IllegalStateException.class, () -> Seq.rangeClosed(0, max).takeLast(max).limit(max).toList());
        assertThrows(IllegalStateException.class, () -> Seq.repeat(null, Long.MAX_VALUE).takeLast(max).toCollection(ArrayList::new));
        assertThrows(IllegalStateException.class, () -> Seq.rangeClosed(-max, max).skipLast(2).toList());
        assertThrows(IllegalStateException.class, () -> Seq.repeat(null, Long.MAX_VALUE).skipLast(2).limit(max).toCollection(ArrayList::new));
        assertEquals(List.of(1, 2, 3), Seq.<RuntimeException> rangeClosed(-max, max).takeLast(max).limit(3).toList());
    }

    @Test
    void callbacksAndCloseHandlersStillSeeTheOriginalTail() throws Exception {
        final List<Integer> seen = new ArrayList<>();
        assertEquals(2, Seq.range(0, 10).onEach(seen::add).skipLast(3).limit(2).count());
        assertEquals(List.of(0, 1, 2, 3, 4), seen);
        seen.clear();
        assertEquals(2, Seq.range(0, 10).onEach(seen::add).takeLast(3).limit(2).count());
        assertEquals(List.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9), seen);

        final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> active = new AtomicReference<>();
        final var closing = Seq.<RuntimeException> range(0, 9).onClose(() -> assertEquals(6, active.get().next()));
        final var suffix = closing.takeLast(3);
        active.set(suffix.iteratorEx());
        assertEquals(2, suffix.limit(3).count());
    }

    @Test
    void anOversizedPeriodDoesNotForceAnImpossibleReplayAllocation() {
        final long cut = N.MAX_ARRAY_SIZE;
        final var oversized = new CycleInput<RuntimeException>(cut + 1);
        final var cycle = Seq.of(oversized).cycled(3);
        final var retained = cycle.iteratorEx();
        assertEquals(1, cycle.onFirst(x -> assertEquals(1, x)).skip(cut).limit(1).count());
        assertEquals(0, oversized.remaining);
        assertFalse(retained.hasNext());

        // A representable period needs no copy either if this count exhausts the last round.
        final var exact = new CycleInput<RuntimeException>(cut);
        final var entire = Seq.of(exact).cycled(2);
        final var cursor = entire.iteratorEx();
        assertEquals(cut, entire.onFirst(x -> assertEquals(1, x)).skip(cut).limit(cut).count());
        assertFalse(cursor.hasNext());
    }

    @Test
    void failedCycleCountLeavesAnExactRemainderAvailableForAShorterCount() {
        try (Seq<Integer, RuntimeException> cycle = Seq.<Integer, RuntimeException> repeat(5, 12).cycled(Long.MAX_VALUE)) {
            final Throwables.Iterator<Integer, RuntimeException> cursor = cycle.iteratorEx();
            assertEquals(5, cursor.next());
            assertThrows(ArithmeticException.class, cursor::count);
            assertEquals(5, cursor.next());
            assertEquals(4, cycle.takeLast(4).count());
        }

        try (Seq<Integer, RuntimeException> cycle = Seq.<Integer, RuntimeException> repeat(5, 12).cycled(2)) {
            assertEquals(5, cycle.iteratorEx().next());
            assertEquals(0, cycle.skip(Long.MAX_VALUE).count());
        }
    }

    @Test
    void failedCycleAdvanceDoesNotCommitTheCountOrLoseTheCachedPrefix() {
        final IllegalStateException failed = new IllegalStateException();
        final class Source extends Throwables.Iterator<Integer, RuntimeException> {
            private int index;
            private boolean first = true;

            @Override
            public boolean hasNext() {
                return index < 4;
            }

            @Override
            public Integer next() {
                return ++index;
            }

            @Override
            long remainingForCount() {
                return 4 - index;
            }

            @Override
            boolean supportsFailureAtomicAdvance() {
                return true;
            }

            @Override
            public void advance(final long n) {
                if (first) {
                    first = false;
                    throw failed;
                }
                index += (int) Math.min(n, 4 - index);
            }
        }

        final Source source = new Source();
        try (Seq<Integer, RuntimeException> cycle = Seq.of(source).cycled(2)) {
            final Throwables.Iterator<Integer, RuntimeException> cursor = cycle.iteratorEx();
            assertEquals(1, cursor.next());
            assertSame(failed, assertThrows(IllegalStateException.class, cursor::count));
            assertEquals(1, source.index);
            assertEquals(List.of(2, 3, 4, 1, 2, 3, 4), cursor.toList());
            assertFalse(source.hasNext());
        }
    }

    @Test
    void partialCycleArithmeticSubtractsTheSkipBeforeCheckingTheResult() {
        final long max = Long.MAX_VALUE;
        assertEquals(max - 1, InternalUtil.countPartialCycle(2, max - 1, 1, 1, max, max));
        assertEquals(max, InternalUtil.countPartialCycle(2, max - 1, 2, 2, max, max));
        assertEquals(5, InternalUtil.countPartialCycle(2, max, 2, 1, max, 5));
        assertEquals(0, InternalUtil.countPartialCycle(2, 0, 1, 1, max, max));
        assertThrows(ArithmeticException.class, () -> InternalUtil.countPartialCycle(2, max, 1, 1, max, max));
    }

    @Test
    void kthLargestRetainsTheSameCandidateAndComparisonOrderAsTop() {
        record Item(int rank, int id) {
        }

        final List<Item> items = new ArrayList<>();
        for (int i = 0; i < 80; i++) {
            items.add(i % 7 == 0 ? null : new Item((i * 37) % 13, i));
        }
        final List<Item> trace = new ArrayList<>();
        final Comparator<Item> order = Comparator.nullsLast(Comparator.comparingInt(Item::rank));
        final Comparator<Item> comparator = (a, b) -> {
            trace.add(a);
            trace.add(b);
            return order.compare(a, b);
        };

        for (final int k : new int[] { 1, 5, 13, 32, 80, Integer.MAX_VALUE }) {
            trace.clear();
            final List<Item> top = Seq.<Item, RuntimeException> of(items.iterator()).top(k, comparator).toList();
            final List<Item> expected = new ArrayList<>(trace);
            trace.clear();

            final AtomicInteger closes = new AtomicInteger();
            final u.Nullable<Item> result = Seq.<Item, RuntimeException> of(items.iterator()).onClose(closes::incrementAndGet).kthLargest(k, comparator);
            assertEquals(1, closes.get());
            assertEquals(expected, trace);
            if (top.size() < k) {
                assertTrue(result.isEmpty());
            } else {
                assertSame(top.get(0), result.get());
            }
        }
    }

    @Test
    void kthLargestKeepsTheComparisonFailureWhenClosingAlsoFails() {
        final IllegalArgumentException comparison = new IllegalArgumentException();
        final IllegalStateException closing = new IllegalStateException();
        final Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5).onClose(() -> {
            throw closing;
        });
        final AtomicInteger calls = new AtomicInteger();
        assertSame(comparison, assertThrows(IllegalArgumentException.class, () -> seq.kthLargest(3, (a, b) -> {
            if (calls.incrementAndGet() == 4) {
                throw comparison;
            }
            return Integer.compare(a, b);
        })));
        assertEquals(4, calls.get());
        assertArrayEquals(new Throwable[] { closing }, comparison.getSuppressed());
    }

    @SuppressWarnings("deprecation")
    @ParameterizedTest
    @ValueSource(strings = { "skipLast", "takeLast", "top", "sortedTop", "reversed", "rotated", "sorted", "shuffled" })
    void aBufferCannotBeLoadedTwiceFromItsSourceCallbacks(final String operation) {
        final List<Integer> input = List.of(4, 2, 6, 3, 1, 5);
        final AtomicReference<Iterator<Integer>> result = new AtomicReference<>();
        final AtomicInteger closes = new AtomicInteger();
        final Iterator<Integer> source = new Iterator<>() {
            private int position;
            private boolean checkedProbe;
            private boolean checkedRead;

            @Override
            public boolean hasNext() {
                if (!checkedProbe) {
                    checkedProbe = true;
                    assertThrows(IllegalStateException.class, result.get()::hasNext);
                }
                return position < input.size();
            }

            @Override
            public Integer next() {
                if (position == 3 && !checkedRead) {
                    checkedRead = true;
                    assertThrows(IllegalStateException.class, result.get()::next);
                }
                return input.get(position++);
            }
        };

        final Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> of(source).onClose(closes::incrementAndGet);
        final Seq<Integer, RuntimeException> stage = switch (operation) {
            case "skipLast" -> seq.skipLast(2);
            case "takeLast" -> seq.takeLast(2);
            case "top" -> seq.top(2);
            case "sortedTop" -> seq.sorted().top(2, Comparators.naturalOrder());
            case "reversed" -> seq.reversed();
            case "rotated" -> seq.rotated(2);
            case "sorted" -> seq.sorted();
            case "shuffled" -> seq.shuffled(new Random(1729));
            default -> throw new AssertionError(operation);
        };
        final List<Integer> actual = new ArrayList<>();
        try (Stream<Integer> stream = stage.stream()) {
            result.set(stream.iterator());
            result.get().forEachRemaining(actual::add);
            assertFalse(result.get().hasNext());
        }

        final List<Integer> expected = new ArrayList<>(input);
        switch (operation) {
            case "skipLast" -> expected.subList(4, 6).clear();
            case "takeLast" -> expected.subList(0, 4).clear();
            case "top", "sortedTop" -> {
                expected.sort(null);
                expected.subList(0, 4).clear();
                if (operation.equals("top")) {
                    actual.sort(null);
                }
            }
            case "reversed" -> Collections.reverse(expected);
            case "rotated" -> Collections.rotate(expected, 2);
            case "sorted" -> expected.sort(null);
            case "shuffled" -> Collections.shuffle(expected, new Random(1729));
            default -> throw new AssertionError(operation);
        }
        assertEquals(expected, actual);
        assertEquals(1, closes.get());
    }

    private static <E extends Exception> Seq<Integer, E> bufferedTail(final Throwables.Iterator<Integer, E> source, final String operation) {
        final Comparator<Integer> cmp = Comparator.naturalOrder();
        return switch (operation) {
            case "skipLast" -> Seq.of(source).skipLast(2);
            case "takeLast" -> Seq.of(source).takeLast(2);
            case "top" -> Seq.of(source).top(2);
            case "sortedTop" -> new Seq<>(source, true, cmp, null).top(2, cmp);
            default -> throw new AssertionError(operation);
        };
    }

    @ParameterizedTest
    @ValueSource(strings = { "skipLast", "takeLast", "top", "sortedTop" })
    void rejectedCountDuringASourceProbeLeavesThePartialWindowForRetry(final String operation) throws IOException {
        final AtomicReference<Throwables.Iterator<Integer, IOException>> result = new AtomicReference<>();
        final Throwables.Iterator<Integer, IOException> source = new Throwables.Iterator<>() {
            private int position;
            private boolean attempted;

            @Override
            public boolean hasNext() throws IOException {
                if (position == 1 && !attempted) {
                    attempted = true;
                    result.get().count();
                }
                return position < 3;
            }

            @Override
            public Integer next() {
                return ++position;
            }
        };

        try (Seq<Integer, IOException> stage = bufferedTail(source, operation)) {
            final Throwables.Iterator<Integer, IOException> cursor = stage.iteratorEx();
            result.set(cursor);
            assertThrows(IllegalStateException.class, cursor::hasNext);
            final List<Integer> remaining = cursor.toList();
            if (operation.equals("top")) {
                remaining.sort(null);
            }
            assertEquals(operation.equals("skipLast") ? List.of(1) : List.of(2, 3), remaining);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = { "skipLast", "takeLast", "top", "sortedTop" })
    void aCloseDuringTheFirstBufferProbeStopsBeforeNext(final String operation) {
        final AtomicReference<Seq<Integer, RuntimeException>> result = new AtomicReference<>();
        final Throwables.Iterator<Integer, RuntimeException> source = new Throwables.Iterator<>() {
            @Override
            public boolean hasNext() {
                result.get().close();
                return true;
            }

            @Override
            public Integer next() {
                throw new AssertionError("Read after close");
            }
        };

        try (Seq<Integer, RuntimeException> stage = bufferedTail(source, operation)) {
            result.set(stage);
            assertFalse(stage.iteratorEx().hasNext());
        }
    }

    @Test
    void topComparatorCannotDrainUnfinishedCandidates() {
        final AtomicReference<Throwables.Iterator<Integer, RuntimeException>> result = new AtomicReference<>();
        final Comparator<Integer> comparator = (a, b) -> {
            assertThrows(IllegalStateException.class, result.get()::toArray);
            return Integer.compare(a, b);
        };
        try (Seq<Integer, RuntimeException> stage = Seq.<Integer, RuntimeException> of(5, 2, 6, 4, 3, 7).top(3, comparator)) {
            result.set(stage.iteratorEx());
            final List<Integer> selected = result.get().toList();
            selected.sort(null);
            assertEquals(List.of(5, 6, 7), selected);
        }
    }

    @Test
    void aFailedTopComparisonDiscardsOnlyTheValueBeingAdded() {
        final List<Integer> values = List.of(1, 5, 2, 7, 3, 4, 8, 6, 12, 9, 10, 11);
        final AtomicInteger calls = new AtomicInteger();
        Seq.<Integer, RuntimeException> of(values).top(5, (a, b) -> {
            calls.incrementAndGet();
            return Integer.compare(a, b);
        }).toList();
        final IllegalArgumentException failure = new IllegalArgumentException();

        // Visit every comparison, including those moving the old last value and inserting a replacement.
        for (int i = 1; i <= calls.get(); i++) {
            final AtomicInteger untilFailure = new AtomicInteger(i);
            final AtomicInteger delivered = new AtomicInteger();
            final Comparator<Integer> cmp = (a, b) -> {
                if (untilFailure.decrementAndGet() == 0) {
                    throw failure;
                }
                return Integer.compare(a, b);
            };
            try (Seq<Integer, RuntimeException> stage = Seq.<Integer, RuntimeException> of(values).onEach(delivered::set).top(5, cmp)) {
                final Throwables.Iterator<Integer, RuntimeException> cursor = stage.iteratorEx();
                assertSame(failure, assertThrows(IllegalArgumentException.class, cursor::hasNext));
                final List<Integer> expected = new ArrayList<>(values);
                expected.remove(Integer.valueOf(delivered.get()));
                expected.sort(null);
                final List<Integer> actual = cursor.toList();
                actual.sort(null);
                assertEquals(expected.subList(expected.size() - 5, expected.size()), actual, "comparison " + i);
            }
        }
    }

    @Test
    void closingTopDuringAComparisonStopsBeforeTheNextComparison() {
        final AtomicReference<Seq<Integer, RuntimeException>> result = new AtomicReference<>();
        final AtomicInteger calls = new AtomicInteger();
        final Comparator<Integer> cmp = (a, b) -> {
            if (calls.incrementAndGet() == 5) {
                result.get().close(); // The new candidate is larger than the root.
            }
            return Integer.compare(a, b);
        };
        try (Seq<Integer, RuntimeException> stage = Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5, 6, 7).top(5, cmp)) {
            result.set(stage);
            assertFalse(stage.iteratorEx().hasNext());
            assertEquals(5, calls.get());
        }
    }

    @Test
    @Timeout(30)
    void symmetricDifferenceCanCountAndSliceCompactRightRuns() {
        final int run = Integer.MAX_VALUE;
        final List<Integer> copies = Collections.nCopies(run, 3);
        final Multiset<Integer> multi = new Multiset<>(LinkedHashMap.class);
        multi.add(3, run);
        multi.add(4, run);
        multi.add(5);

        for (final Collection<Integer> right : List.of(copies, multi)) {
            // 9 remains from the left. Each matched key removes one occurrence from the right.
            final long size = right == copies ? run + 1L : 2L * run;
            assertEquals(size, Seq.<Integer, RuntimeException> of(9, 3, 4).symmetricDifference(right).count());
            assertEquals(size, Stream.of(9, 3, 4).symmetricDifference(right).count());
            assertEquals(3, Seq.<Integer, RuntimeException> of(9, 3, 4).symmetricDifference(right).skip(run - 1).first().get());
            assertEquals(3, Stream.of(9, 3, 4).symmetricDifference(right).skip(run - 1).first().get());
            assertEquals(run, Seq.<Integer, RuntimeException> of(9, 3, 4).symmetricDifference(right).limit(run).count());
            assertEquals(run, Stream.of(9, 3, 4).symmetricDifference(right).limit(run).count());
        }

        assertEquals(4, Seq.<Integer, RuntimeException> of(9, 3, 4).symmetricDifference(multi).limit(run + 1L).skip(run).first().get());
        assertEquals(4, Stream.of(9, 3, 4).symmetricDifference(multi).limit(run + 1L).skip(run).first().get());
        assertEquals(run, Seq.<Integer, RuntimeException> of(9, 3, 4).symmetricDifference(multi).skip(run).limit(run + 1L).count());
        assertEquals(run, Stream.of(9, 3, 4).symmetricDifference(multi).skip(run).limit(run + 1L).count());
    }

    @Test
    void symmetricDifferenceBuffersOnlyOneCapturedRunAtATime() {
        final String first = new String("key");
        final String second = new String("key");
        final Multiset<String> right = new Multiset<>(IdentityHashMap.class);
        right.add(first, 4);
        right.add(second, 4);
        final String initial = right.iterator().next();
        final String last = initial == first ? second : first;

        try (Seq<String, RuntimeException> seq = Seq.<String, RuntimeException> of("key").symmetricDifference(right)) {
            final Throwables.Iterator<String, RuntimeException> cursor = seq.iteratorEx();
            assertEquals(0, cursor.skipBuffered(1));
            assertTrue(cursor.hasNext());
            assertEquals(0, cursor.skipBuffered(-1));
            assertSame(initial, cursor.next());
            assertEquals(3, cursor.skipBuffered(Long.MAX_VALUE));
            assertEquals(0, cursor.skipBuffered(Long.MAX_VALUE));
            assertSame(last, cursor.next());
            assertEquals(2, cursor.count());
            assertFalse(cursor.hasNext());
        }

        final List<String> list = Stream.of("key").symmetricDifference(right).toList();
        assertEquals(7, list.size());
        for (int i = 0; i < list.size(); i++) {
            assertSame(i < 4 ? initial : last, list.get(i));
        }

        final Multiset<String> sorted = new Multiset<>(() -> new TreeMap<>(String.CASE_INSENSITIVE_ORDER));
        sorted.add("key", 2);
        sorted.add("KEY");
        final List<String> expected = List.of("KEY", "key", "key", "key");
        assertEquals(expected, Seq.<String, RuntimeException> of("KEY").symmetricDifference(sorted).toList());
        assertEquals(expected, Stream.of("KEY").symmetricDifference(sorted).toList());
    }

    @Test
    void symmetricDifferencePreservesCustomProbesAndStopsAtTheRequestedPrefix() {
        final AtomicInteger lookups = new AtomicInteger();
        final Object key = new Object() {
            @Override
            public int hashCode() {
                lookups.incrementAndGet();
                return 42;
            }
        };
        final Multiset<Object> multi = new Multiset<>(LinkedHashMap.class);
        multi.add(7, 4_096);
        multi.add(key, 4_096);

        try (Seq<Object, RuntimeException> seq = Seq.<Object, RuntimeException> of(7).symmetricDifference(multi)) {
            lookups.set(0);
            assertEquals(4_095, seq.limit(4_095).count());
            assertEquals(0, lookups.get());
        }
        try (Stream<Object> stream = Stream.<Object> of(7).symmetricDifference(multi)) {
            lookups.set(0);
            assertEquals(7, stream.skip(4_094).first().get());
            assertEquals(0, lookups.get());
        }

        for (final Collection<Object> right : List.of(Collections.nCopies(4_096, key), multi)) {
            final long prefix = right == multi ? 4_095 : 1;
            try (Seq<Object, RuntimeException> seq = Seq.<Object, RuntimeException> of(7).symmetricDifference(right)) {
                lookups.set(0);
                assertEquals(prefix + 2_048, seq.limit(prefix + 2_048).count());
                assertEquals(2_048, lookups.get());
            }
            try (Stream<Object> stream = Stream.<Object> of(7).symmetricDifference(right)) {
                lookups.set(0);
                assertSame(key, stream.skip(prefix + 2_047).first().get());
                assertEquals(2_048, lookups.get());
            }
        }
    }

    @Test
    void symmetricDifferenceDoesNotBatchAnExternallyOwnedIteratorOrCustomCountMap() {
        final List<Integer> values = Collections.nCopies(12, 1);
        final ObjIterator<Integer> shared = Iterators.repeat(1, 12);
        final Collection<Integer> right = new AbstractCollection<>() {
            @Override
            public Iterator<Integer> iterator() {
                return shared;
            }

            @Override
            public int size() {
                return 12;
            }
        };
        final var source = new InternalUtil.SymmetricDifferenceIterator<>(Throwables.Iterator.<Integer, RuntimeException> empty(), right,
                new Multiset<>(values), () -> false);
        assertTrue(source.hasNext());
        assertEquals(1, source.skipBuffered(12));
        assertEquals(11, shared.count());

        final AtomicInteger comparisons = new AtomicInteger();
        final Multiset<Integer> counts = new Multiset<>(() -> new TreeMap<>((Integer a, Integer b) -> {
            comparisons.incrementAndGet();
            return Integer.compare(a, b);
        }));
        counts.add(1, 12);
        final var custom = new InternalUtil.SymmetricDifferenceIterator<>(Throwables.Iterator.<Integer, RuntimeException> empty(), values, counts, () -> false);
        comparisons.set(0);
        assertTrue(custom.hasNext());
        assertEquals(1, custom.skipBuffered(12));
        assertEquals(1, comparisons.get());
        assertEquals(11, custom.count());
        assertTrue(comparisons.get() >= 12);
    }

    @Test
    void symmetricDifferenceCanRetryCountingAfterAReentrantFrequencyFailure() {
        final AtomicReference<Throwables.Iterator<Object, RuntimeException>> owner = new AtomicReference<>();
        final IllegalArgumentException failure = new IllegalArgumentException();
        final AtomicInteger attempts = new AtomicInteger();
        final Object key = new Object() {
            @Override
            public int hashCode() {
                if (owner.get() != null) {
                    assertThrows(IllegalStateException.class, owner.get()::count);
                    if (attempts.getAndIncrement() == 0) {
                        throw failure;
                    }
                }
                return 42;
            }
        };
        final Multiset<Object> right = new Multiset<>(LinkedHashMap.class);
        right.add(1, 5);
        right.add(key, 3);
        right.add(null, 4);

        try (Seq<Object, RuntimeException> seq = Seq.<Object, RuntimeException> of(1).symmetricDifference(right)) {
            final Throwables.Iterator<Object, RuntimeException> cursor = seq.iteratorEx();
            owner.set(cursor);
            assertTrue(cursor.hasNext());
            assertSame(failure, assertThrows(IllegalArgumentException.class, cursor::count));
            // The source delivered the failed key. Two copies and four nulls remain.
            assertEquals(6, cursor.count());
            assertEquals(3, attempts.get());
            assertFalse(cursor.hasNext());
        }
    }

    @Test
    void deferredIteratorCannotReadAnInitializedSourceAfterClose() throws Exception {
        final Seq<Integer, Exception> seq = Seq.defer(() -> Seq.of(1, 2));
        final Throwables.Iterator<Integer, Exception> it = seq.iteratorEx();
        assertTrue(it.hasNext());
        seq.close();
        assertThrows(NoSuchElementException.class, it::next);
        assertFalse(it.hasNext());
    }

    private static Seq<Integer, RuntimeException> deferredLayers(Seq<Integer, RuntimeException> source, final int count) {
        for (int i = 0; i < count; i++) {
            final Seq<Integer, RuntimeException> previous = source;
            source = Seq.defer(() -> previous);
        }
        return source;
    }

    @ParameterizedTest
    @ValueSource(strings = { "cursor", "count", "array", "list", "skip" })
    void deepDeferralsKeepBulkTraversalAndReleaseAllOwners(final String operation) {
        final AtomicInteger closes = new AtomicInteger();
        final Seq<Integer, RuntimeException> leaf = Seq.<Integer, RuntimeException> of(1, 2, 3).onClose(closes::incrementAndGet);
        final Seq<Integer, RuntimeException> middle = deferredLayers(leaf, 8_192);
        try (Seq<Integer, RuntimeException> outer = deferredLayers(middle, 8_192)) {
            final Throwables.Iterator<Integer, RuntimeException> it = outer.iteratorEx();
            switch (operation) {
                case "cursor" -> {
                    assertTrue(it.hasNext());
                    assertEquals(1, middle.iteratorEx().next());
                    assertEquals(2, it.remainingForCount());
                    assertTrue(it.supportsFailureAtomicAdvance());
                    it.advance(1);
                    assertEquals(3, it.next());
                    assertFalse(it.hasNext());
                    assertEquals(0, closes.get());
                }
                case "count" -> assertEquals(3, outer.count());
                case "array" -> assertArrayEquals(new Integer[] { 1, 2, 3, null }, it.toArray(new Integer[4]));
                case "list" -> assertEquals(List.of(1, 2, 3), it.toList());
                case "skip" -> assertEquals(1, outer.skip(1).limit(1).count());
                default -> throw new AssertionError(operation);
            }
        }
        assertEquals(1, closes.get());
        assertThrows(IllegalStateException.class, middle::count);
        assertThrows(IllegalStateException.class, leaf::count);
    }

    @Test
    void deferredCycleMemoizesOneFailureAndClosesEachSequenceInOrder() {
        final AtomicInteger opens = new AtomicInteger();
        final List<String> closed = new ArrayList<>();
        final AtomicReference<Seq<Integer, RuntimeException>> left = new AtomicReference<>();
        final AtomicReference<Seq<Integer, RuntimeException>> right = new AtomicReference<>();
        left.set(Seq.<Integer, RuntimeException> defer(() -> {
            opens.incrementAndGet();
            return right.get();
        }).onClose(() -> closed.add("left")));
        right.set(Seq.<Integer, RuntimeException> defer(() -> {
            opens.incrementAndGet();
            return left.get();
        }).onClose(() -> closed.add("right")));

        final Throwables.Iterator<Integer, RuntimeException> it = left.get().iteratorEx();
        final IllegalStateException failure = assertThrows(IllegalStateException.class, it::hasNext);
        assertSame(failure, assertThrows(IllegalStateException.class, it::next));
        assertSame(failure, assertThrows(IllegalStateException.class, right.get().iteratorEx()::count));
        assertEquals(2, opens.get());
        assertTrue(closed.isEmpty());
        left.get().close();
        right.get().close();
        assertEquals(List.of("right", "left"), closed);
        assertFalse(it.hasNext());
    }

    @Test
    void recursiveAccessDuringDeferredInitializationStillSeesAnEmptySequence() {
        final AtomicReference<Seq<Integer, RuntimeException>> outer = new AtomicReference<>();
        final AtomicInteger calls = new AtomicInteger();
        final Seq<Integer, RuntimeException> inner = Seq.defer(() -> {
            calls.incrementAndGet();
            final Throwables.Iterator<Integer, RuntimeException> it = outer.get().iteratorEx();
            assertFalse(it.hasNext());
            assertEquals(0, it.count());
            assertThrows(NoSuchElementException.class, it::next);
            return Seq.just(7);
        });
        outer.set(deferredLayers(inner, 120));
        assertEquals(List.of(7), outer.get().toList());
        assertEquals(1, calls.get());
    }

    @Test
    void deepDeferredClosePreservesFailureIdentityAndSuppressionOrder() {
        final IllegalStateException primary = new IllegalStateException("first");
        final IllegalArgumentException second = new IllegalArgumentException("second");
        final AssertionError last = new AssertionError("last");
        final Seq<Integer, RuntimeException> source = Seq.<Integer, RuntimeException> just(7).onClose(() -> {
            throw primary;
        }).onClose(() -> {
            throw second;
        });
        final Seq<Integer, RuntimeException> repeated = deferredLayers(source, 4_096).onClose(() -> {
            assertArrayEquals(new Throwable[] { second }, primary.getSuppressed());
            throw primary;
        });
        final Seq<Integer, RuntimeException> outer = deferredLayers(repeated, 4_096).onClose(() -> {
            throw last;
        });
        assertEquals(7, outer.iteratorEx().next());
        assertSame(primary, assertThrows(IllegalStateException.class, outer::close));
        assertArrayEquals(new Throwable[] { second, last }, primary.getSuppressed());
        outer.close();
        assertThrows(IllegalStateException.class, repeated::count);
    }

    @Test
    void closingAMiddleDeferredSequenceInvalidatesTheCurrentProbe() {
        final AtomicReference<Seq<Integer, RuntimeException>> middle = new AtomicReference<>();
        final Throwables.Iterator<Integer, RuntimeException> source = new Throwables.Iterator<>() {
            @Override
            public boolean hasNext() {
                middle.get().close();
                return true;
            }

            @Override
            public Integer next() {
                throw new AssertionError("Read after closing");
            }
        };
        middle.set(deferredLayers(Seq.of(source), 120));
        try (Seq<Integer, RuntimeException> outer = deferredLayers(middle.get(), 120)) {
            assertFalse(outer.iteratorEx().hasNext());
            assertThrows(NoSuchElementException.class, outer.iteratorEx()::next);
        }
    }

    @Test
    void lateChildCloseFailuresReachTheSupplierThreadOnlyOnce() {
        for (final boolean fallback : List.of(false, true)) {
            final AtomicReference<Seq<Integer, RuntimeException>> parent = new AtomicReference<>();
            final AtomicInteger closes = new AtomicInteger();
            final var failure = new IllegalArgumentException("late child close");
            final java.util.function.Supplier<Seq<Integer, RuntimeException>> supplier = () -> {
                parent.get().close();
                return Seq.<Integer, RuntimeException> just(1).onClose(() -> {
                    closes.incrementAndGet();
                    throw failure;
                });
            };
            parent.set(fallback ? Seq.<Integer, RuntimeException> empty().appendIfEmpty(supplier::get) : Seq.defer(supplier::get));
            final var cursor = parent.get().iteratorEx();
            assertSame(failure, assertThrows(IllegalArgumentException.class, cursor::hasNext));
            assertFalse(cursor.hasNext());
            parent.get().close();
            assertEquals(1, closes.get());
        }
    }

    @Test
    @Timeout(20)
    void closingADeferredChainDuringAcquisitionClosesTheLateChildOnlyOnce() throws InterruptedException {
        final CountDownLatch opening = new CountDownLatch(1);
        final CountDownLatch resume = new CountDownLatch(1);
        final AtomicInteger closes = new AtomicInteger();
        final AtomicReference<Throwable> failure = new AtomicReference<>();
        final Seq<Integer, RuntimeException> inner = Seq.defer(() -> {
            opening.countDown();
            try {
                assertTrue(resume.await(10, TimeUnit.SECONDS));
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
            return Seq.<Integer, RuntimeException> just(7).onClose(closes::incrementAndGet);
        });
        final Seq<Integer, RuntimeException> outer = deferredLayers(inner, 120);
        final Thread reader = Thread.startVirtualThread(() -> {
            try {
                assertFalse(outer.iteratorEx().hasNext());
            } catch (final Throwable e) {
                failure.set(e);
            }
        });
        try {
            assertTrue(opening.await(5, TimeUnit.SECONDS));
            outer.close();
            assertEquals(0, closes.get());
        } finally {
            resume.countDown();
            reader.join(5_000);
        }
        assertFalse(reader.isAlive());
        if (failure.get() != null) {
            throw new AssertionError(failure.get());
        }
        outer.close();
        assertEquals(1, closes.get());
    }

    @ParameterizedTest
    @CsvSource({ "false, false", "true, false", "false, true", "true, true" })
    @Timeout(20)
    void nestedStreamCloseAddingTheSameSuppressionUpdatesTheOuterSequence(final boolean otherThread, final boolean wrapped) {
        final IllegalStateException primary = new IllegalStateException("first");
        final RuntimeException earlier = new RuntimeException("earlier");
        final RuntimeException next = new RuntimeException("next");
        primary.addSuppressed(earlier);
        primary.addSuppressed(next);
        final IllegalArgumentException second = new IllegalArgumentException("second");
        final AssertionError last = new AssertionError("last");
        final Runnable lastHandler = () -> {
            throw last;
        };
        final Stream<Integer> inner = Stream.of(1).onClose(() -> {
            throw wrapped ? new UndeclaredThrowableException(primary) : primary;
        }).onClose(lastHandler);
        final Seq<Integer, RuntimeException> outer = Seq.<Integer, RuntimeException> just(2).onClose(() -> {
            throw primary;
        }).onClose(() -> {
            throw second;
        }).onClose(() -> {
            assertArrayEquals(new Throwable[] { earlier, next, second }, primary.getSuppressed());
            if (otherThread) {
                final FutureTask<Void> task = new FutureTask<>(inner::close, null);
                Thread.startVirtualThread(task);
                assertSame(primary, assertThrows(ExecutionException.class, () -> task.get(5, TimeUnit.SECONDS)).getCause());
            } else {
                assertSame(primary, assertThrows(IllegalStateException.class, inner::close));
            }
            assertArrayEquals(new Throwable[] { earlier, next, second, last }, primary.getSuppressed());
        }).onClose(lastHandler);
        assertSame(primary, assertThrows(IllegalStateException.class, outer::close));
        assertArrayEquals(new Throwable[] { earlier, next, second, last }, primary.getSuppressed());
    }

    @Test
    void directCleanupAttachedInsideAHandlerIsNotSuppressedAgain() {
        final RuntimeException primary = new RuntimeException("first");
        final RuntimeException earlier = new RuntimeException("earlier");
        final RuntimeException next = new RuntimeException("next");
        final AssertionError last = new AssertionError("cleanup");
        primary.addSuppressed(earlier);
        primary.addSuppressed(next);

        final Seq<Integer, RuntimeException> source = Seq.<Integer, RuntimeException> just(2).onClose(() -> {
            throw primary;
        }).onClose(() -> {
            throw next;
        }).onClose(() -> {
            assertTrue(ExceptionUtil.suppressOnce(primary, last));
            throw last;
        });
        assertSame(primary, assertThrows(RuntimeException.class, source::close));
        assertArrayEquals(new Throwable[] { earlier, next, last }, primary.getSuppressed());
    }

    @Test
    void arrayCursorsShareSkipAndDrainSemantics() throws Exception {
        final int[] input = { 1, 2, 3 };
        final Seq<Integer, Exception> seq = Seq.of(input);
        final Throwables.Iterator<Integer, Exception> it = seq.iteratorEx();
        it.advance(1);
        input[1] = 7;
        assertEquals(7, it.next());
        assertArrayEquals(new Object[] { 3 }, it.toArray());
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::next);
        seq.close();
        assertEquals(List.of(7, 1), Seq.ofReversed(new Integer[] { 1, 7, 3 }).skip(1).toList());
        assertEquals(0, Seq.of(input).skip(Long.MAX_VALUE).count());
    }

    @Test
    void chunkSkipsCrossSizeBoundariesWithoutCallingMapper() throws Exception {
        assertEquals(List.of(1, 2, 2), Seq.splitByChunkCount(7, 5, true, (a, b) -> b - a).skip(2).toList());
        assertEquals(List.of(2, 1, 1, 1), Seq.splitByChunkCount(7, 5, false, (a, b) -> b - a).skip(1).toList());
        assertEquals(List.of(1, 1), Seq.splitByChunkCount(2, Integer.MAX_VALUE, false, (a, b) -> b - a).toList());
        assertEquals(List.of(Integer.MAX_VALUE), Seq.splitByChunkCount(Integer.MAX_VALUE, 1, true, (a, b) -> b).toList());
    }

    @Test
    void repositionableReverseCursorsCheckStorageBeforeAllocation() throws Exception {
        class VirtualList extends AbstractList<Integer> implements RandomAccess {
            @Override
            public Integer get(final int index) {
                return index;
            }

            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }
        }

        final List<Integer> input = new VirtualList();
        assertTrue(InternalUtil.canRepositionListIterator(input));
        assertEquals(Integer.MAX_VALUE, Seq.ofReversed(input).count());
        assertEquals(List.of(1, 0), Seq.ofReversed(input).skip(Integer.MAX_VALUE - 2).toList());
        assertThrows(IllegalStateException.class, () -> Seq.ofReversed(input).toList());
        assertThrows(IllegalStateException.class, () -> Seq.ofReversed(input).toArray());
        assertThrows(IllegalStateException.class, () -> Seq.ofReversed(input).toArray(Integer[]::new));
    }

    @Test
    void repositioningKeepsSnapshotAndOpaqueSublistCursors() throws Exception {
        final List<Integer> values = List.of(1, 2, 3);
        final List<Integer> snapshot = new CopyOnWriteArrayList<>(values);
        assertTrue(InternalUtil.isJdkImmutableList(values));
        assertTrue(InternalUtil.isJdkImmutableList(values.subList(1, 3)));
        assertTrue(InternalUtil.canRepositionListIterator(values));
        assertTrue(InternalUtil.canRepositionListIterator(new ArrayList<>(values).subList(1, 3)));
        assertFalse(InternalUtil.isJdkImmutableList(snapshot));
        assertFalse(InternalUtil.isJdkImmutableList(null));
        assertFalse(InternalUtil.canRepositionListIterator(null));
        assertFalse(InternalUtil.canRepositionListIterator(snapshot));
        assertFalse(InternalUtil.canRepositionListIterator(Collections.unmodifiableList(snapshot)));
        assertFalse(InternalUtil.canRepositionListIterator(Arrays.asList(1, 2, 3).subList(1, 3)));
        final Seq<Integer, Exception> reversed = Seq.ofReversed(snapshot);
        snapshot.clear();
        assertEquals(List.of(1), reversed.skip(2).toList());
    }

    @Test
    void repeatedFailedReverseJumpsKeepOneRestoration() throws Exception {
        class RepositionFailure extends AbstractList<Integer> implements RandomAccess {
            boolean failed;
            final IllegalStateException failure = new IllegalStateException("Cannot reposition");

            @Override
            public Integer get(final int index) {
                return index;
            }

            @Override
            public int size() {
                if (failed) {
                    throw failure;
                }

                return 3;
            }
        }

        final RepositionFailure input = new RepositionFailure();
        try (Seq<Integer, Exception> seq = Seq.ofReversed(input)) {
            final Throwables.Iterator<Integer, Exception> it = seq.iteratorEx();
            input.failed = true;

            for (int i = 0; i < 20_000; i++) {
                assertThrows(IllegalStateException.class, () -> it.advance(2));
            }

            input.failed = false;
            assertEquals(List.of(2, 1, 0), it.toList());
        }
    }

    private static <T> Iterator<T> endOnce(final List<T> values) {
        return new Iterator<>() {
            final Iterator<T> input = values.iterator();
            boolean exhausted;

            @Override
            public boolean hasNext() {
                assertFalse(exhausted, "Unexpected probe after exhaustion");
                exhausted = !input.hasNext();
                return !exhausted;
            }

            @Override
            public T next() {
                return input.next();
            }
        };
    }

    private static <T> void assertExhaustedAfter(final List<T> expected, final Seq<T, Exception> seq) throws Exception {
        try (seq) {
            final Throwables.Iterator<T, Exception> it = seq.iteratorEx();
            for (final T value : expected) {
                assertTrue(it.hasNext());
                assertEquals(value, it.next());
            }

            assertFalse(it.hasNext());
            assertFalse(it.hasNext());
            it.advance(1);
            assertEquals(0, it.count());
            assertThrows(NoSuchElementException.class, it::next);
        }
    }

    @Test
    void fullChunksAndWindowsRememberEndAtAnExactBoundary() throws Exception {
        final List<Integer> input = List.of(1, 2, 3, 4);
        final List<List<Integer>> chunks = List.of(List.of(1, 2), List.of(3, 4));
        assertExhaustedAfter(chunks, Seq.of(endOnce(input)).split(2));
        assertExhaustedAfter(List.of(2L, 2L), Seq.of(endOnce(input)).split(2, Collectors.counting()));
        assertExhaustedAfter(chunks, Seq.of(endOnce(input)).sliding(2, 2));
        assertExhaustedAfter(List.of(3L, 3L), Seq.of(endOnce(input)).sliding(3, 1, Collectors.counting()));
        assertExhaustedAfter(List.of(List.of(1, 2)), Seq.of(endOnce(input)).sliding(2, 4));
    }

    @Test
    void skippingAndSteppingRememberEndOutsideTheSkippedRegion() throws Exception {
        final List<Integer> input = List.of(1, 2, 3, 4);
        assertExhaustedAfter(List.of(), Seq.of(endOnce(input)).skipLast(5));
        assertExhaustedAfter(List.of(1, 2), Seq.of(endOnce(input)).skipLast(2));
        assertExhaustedAfter(List.of(1, 3), Seq.of(endOnce(input)).step(2));
        assertExhaustedAfter(List.of(3, 4), Seq.of(endOnce(input)).skip(2));
    }

    @Test
    void drainingSkippedIteratorRemembersEnd() throws Exception {
        final List<Integer> input = List.of(1, 2, 3);
        try (Seq<Integer, Exception> seq = Seq.of(endOnce(input)).skip(1)) {
            final Throwables.Iterator<Integer, Exception> it = seq.iteratorEx();
            assertArrayEquals(new Object[] { 2, 3 }, it.toArray());
            assertFalse(it.hasNext());
        }
        try (Seq<Integer, Exception> seq = Seq.of(endOnce(input)).skip(1)) {
            final Throwables.Iterator<Integer, Exception> it = seq.iteratorEx();
            assertEquals(List.of(2, 3), it.toList());
            assertFalse(it.hasNext());
        }
        try (Seq<Integer, Exception> seq = Seq.of(endOnce(input)).skip(1)) {
            final Throwables.Iterator<Integer, Exception> it = seq.iteratorEx();
            assertEquals(2, it.count());
            assertFalse(it.hasNext());
        }
    }

    @Test
    void predicateStagesRememberEndAfterAcceptingOrRejectingTheLastValue() throws Exception {
        final List<Integer> input = List.of(1, 2, 3);
        assertExhaustedAfter(List.of(2), Seq.of(endOnce(input)).filter(x -> x == 2));
        assertExhaustedAfter(input, Seq.of(endOnce(input)).filter(x -> true));
        assertExhaustedAfter(input, Seq.of(endOnce(input)).takeWhile(x -> true));
        assertExhaustedAfter(List.of(), Seq.of(endOnce(input)).dropWhile(x -> true));
        assertExhaustedAfter(List.of(3), Seq.of(endOnce(input)).dropWhile(x -> x < 3));
    }

    @Test
    void paddedZipStopsProbingEachExhaustedSource() throws Exception {
        assertEquals(List.of(11, 20, 30), Seq.zip(endOnce(List.of(1)), endOnce(List.of(10, 20, 30)), 0, 0, Integer::sum).toList());
        assertEquals(List.of(111, 120, 130),
                Seq.zip(Seq.of(endOnce(List.of(1))), Seq.of(endOnce(List.of(10, 20, 30))), Seq.of(endOnce(List.of(100))), 0, 0, 100, (a, b, c) -> a + b + c)
                        .toList());
    }

    @Test
    void reentrantEmptyChecksKeepTheFirstDecision() throws Exception {
        final AtomicReference<Throwables.Iterator<Integer, Exception>> cursor = new AtomicReference<>();
        final AtomicInteger calls = new AtomicInteger();

        try (Seq<Integer, Exception> seq = Seq.<Integer, Exception> empty()
                .ifEmpty(() -> assertFalse(cursor.get().hasNext()))
                .ifEmpty(calls::incrementAndGet)) {
            cursor.set(seq.iteratorEx());
            assertFalse(cursor.get().hasNext());
            assertEquals(1, calls.get());
        }

        try (Seq<Integer, Exception> seq = Seq.<Integer, Exception> empty().ifEmpty(() -> assertEquals(1, cursor.get().next())).appendIfEmpty(List.of(1, 2))) {
            cursor.set(seq.iteratorEx());
            assertEquals(List.of(2), cursor.get().toList());
        }
    }

    @Test
    void closeDuringFallbackSelectionStopsIteration() throws Exception {
        final AtomicReference<Seq<Integer, Exception>> ref = new AtomicReference<>();
        final AbstractCollection<Integer> collection = new AbstractCollection<>() {
            @Override
            public int size() {
                return 1;
            }

            @Override
            public Iterator<Integer> iterator() {
                ref.get().close();
                return List.of(42).iterator();
            }
        };
        ref.set(Seq.<Integer, Exception> empty().appendIfEmpty(collection));
        final Throwables.Iterator<Integer, Exception> it = ref.get().iteratorEx();
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::next);
    }

    @Test
    void distinctByStopsBeforeHashingIfMapperClosesThePipeline() throws Exception {
        final AtomicReference<Seq<Integer, Exception>> ref = new AtomicReference<>();
        ref.set(Seq.<Integer, Exception> of(1).distinctBy(x -> {
            ref.get().close();
            return new Object() {
                @Override
                public int hashCode() {
                    throw new AssertionError("Hashed after close");
                }
            };
        }));
        assertFalse(ref.get().iteratorEx().hasNext());
        assertEquals(List.of(3), Seq.of(1, 2).distinctBy(x -> null, Integer::sum).toList());
    }

    @Test
    void partialMappingLatchesEndAndLastMappingPassesOtherElementsThrough() throws Exception {
        try (Seq<Integer, Exception> seq = Seq.<Integer, Exception> of(endOnce(List.of(1))).mapPartialToInt(x -> u.OptionalInt.empty())) {
            final Throwables.Iterator<Integer, Exception> iterator = seq.iteratorEx();
            assertFalse(iterator.hasNext());
            assertFalse(iterator.hasNext());
            assertThrows(NoSuchElementException.class, iterator::next);
        }
        assertEquals(List.of(1, 4), Seq.of(1, 2).mapLast(x -> x * 2).toList());
    }

    @Test
    void groupsAndSplitTailsDoNotReopenExhaustedSources() throws Exception {
        assertEquals(List.of(List.of(1), List.of(2, 4)), Seq.of(endOnce(List.of(1, 2, 4))).split(x -> x % 2 == 0).toList());
        assertEquals(List.of(1L, 2L), Seq.of(endOnce(List.of(1, 2, 4))).split(x -> x % 2 == 0, java.util.stream.Collectors.counting()).toList());
        final AtomicInteger closes = new AtomicInteger();
        final List<Seq<Integer, Exception>> result = Seq.<Integer, Exception> of(endOnce(List.of(1))).onClose(closes::incrementAndGet).splitAt(3).toList();
        assertEquals(0, closes.get());
        assertEquals(List.of(1), result.get(0).toList());
        assertEquals(List.of(), result.get(1).toList());
        assertEquals(1, closes.get());
        assertEquals(1, Seq.of(endOnce(List.of(1))).splitAt(x -> false).skip(1).count());
    }

    @Test
    void cyclicAdvanceStopsAfterTheFirstEndAndTypedDrainTerminatesOnlyOnce() throws Exception {
        try (Seq<Integer, Exception> seq = Seq.<Integer, Exception> of(endOnce(List.of(1, 2))).cycled(3)) {
            final Throwables.Iterator<Integer, Exception> it = seq.iteratorEx();
            it.advance(3);
            final Integer[] out = { 9, 9, 9, 9, 9 };
            assertSame(out, it.toArray(out));
            assertArrayEquals(new Integer[] { 2, 1, 2, null, 9 }, out);
        }
        try (Seq<Integer, Exception> seq = Seq.<Integer, Exception> of(1, 2).cycled(2)) {
            assertArrayEquals(new Integer[] { 1, 2, 1, 2 }, seq.iteratorEx().toArray(new Integer[1]));
        }
    }

    @Test
    void bufferedSetupFailureClosesSource() {
        final AtomicInteger closes = new AtomicInteger();
        final Seq<Integer, Exception> seq = Seq.<Integer, Exception> of(1).onClose(closes::incrementAndGet);
        final LinkedBlockingQueue<Integer> queue = new LinkedBlockingQueue<>() {
            @Override
            public boolean isEmpty() {
                throw new IllegalStateException("Queue inspection failed");
            }
        };
        assertThrows(IllegalStateException.class, () -> seq.buffered(queue));
        assertEquals(1, closes.get());
    }

    @Test
    void repeatedFailedBulkDrainsKeepOneFirstRoundBuffer() throws Exception {
        final Iterator<Integer> input = new Iterator<>() {
            final IllegalStateException failure = new IllegalStateException();
            int failures = 20_000;
            int index;

            @Override
            public boolean hasNext() {
                if (index == 2 && failures-- > 0) {
                    throw failure;
                }
                return index < 3;
            }

            @Override
            public Integer next() {
                return ++index;
            }
        };
        try (Seq<Integer, Exception> seq = Seq.<Integer, Exception> of(input).cycled(2)) {
            final Throwables.Iterator<Integer, Exception> it = seq.iteratorEx();
            for (int i = 0; i < 20_000; i++) {
                assertThrows(IllegalStateException.class, it::count);
            }
            it.advance(1);
            assertEquals(2, it.next());
            assertEquals(List.of(3, 1, 2, 3), it.toList());
        }
    }

    @Test
    void userFormattingCannotHideCardinalityOrDuplicateKeyFailures() {
        final Object value = new Object() {
            @Override
            public String toString() {
                throw new AssertionError("No rendering");
            }
        };
        assertThrows(TooManyElementsException.class, () -> Seq.of(value, value).onlyOne());
        final IllegalStateException duplicate = assertThrows(IllegalStateException.class, () -> Seq.of(value, value).toMap(x -> x, x -> x));
        assertTrue(duplicate.getMessage().startsWith("Duplicate key "));
    }

    @Test
    void repeatedHandlerFailuresAreSuppressedOnce() {
        final RuntimeException first = new IllegalStateException();
        final RuntimeException second = new IllegalStateException();
        final Seq<Integer, Exception> seq = Seq.<Integer, Exception> of(1).onClose(() -> {
            throw first;
        }).onClose(() -> {
            throw second;
        }).onClose(() -> {
            throw second;
        });
        assertSame(first, assertThrows(IllegalStateException.class, seq::close));
        assertArrayEquals(new Throwable[] { second }, first.getSuppressed());
    }

    @Test
    void executorCannotRunARejectedActionLater() {
        final AtomicReference<Runnable> task = new AtomicReference<>();
        final AtomicInteger calls = new AtomicInteger();
        final AtomicInteger closes = new AtomicInteger();
        final Seq<Integer, Exception> source = Seq.<Integer, Exception> of(1).onClose(closes::incrementAndGet);
        assertThrows(RejectedExecutionException.class, () -> source.runAsync(seq -> calls.incrementAndGet(), command -> {
            task.set(command);
            throw new RejectedExecutionException();
        }));
        task.get().run();
        assertEquals(0, calls.get());
        assertEquals(1, closes.get());
    }
}
