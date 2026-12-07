package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BinaryOperator;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Pair;

/**
 * Deep review 2026-11-30, group G13 (AbstractStream.java, base lines 4947-9893: toArray(IntFunction) ... iterator()).
 */
public class DeepReview20261130G13Test extends TestBase {

    private static <T> Stream<T> iteratorBacked(final List<T> list) {
        return Stream.of(list.iterator());
    }

    // G13-1: append/prepend(Collection) with nothing to add return the stream itself, as append/prepend(Optional.empty())
    // and the primitive streams' append/prepend(x...) do, so the sorted state survives (base: a new concatenated stream
    // that was no longer known to be sorted).
    @Test
    public void testAppendPrependOfEmptyCollectionReturnThisStreamAndKeepSortedState() {
        final List<Collection<Integer>> nothing = Arrays.asList(new ArrayList<>(), Collections.emptySet(), null);

        for (final Collection<Integer> c : nothing) {
            for (int variant = 0; variant < 2; variant++) {
                final Stream<Integer> source = variant == 0 ? Stream.of(3, 1, 2) : iteratorBacked(Arrays.asList(3, 1, 2));
                final Stream<Integer> sorted = source.sorted();
                assertTrue(sorted.isSorted());

                final Stream<Integer> appended = sorted.append(c);
                assertSame(sorted, appended);
                assertTrue(appended.isSorted());

                final Stream<Integer> prepended = appended.prepend(c);
                assertSame(sorted, prepended);
                assertTrue(prepended.isSorted());

                assertEquals(Arrays.asList(1, 2, 3), prepended.toList());
            }
        }
    }

    @Test
    public void testAppendPrependOfEmptyVarargsReturnThisStream() {
        final Stream<String> s = iteratorBacked(Arrays.asList("a", "b"));

        assertSame(s, s.append());
        assertSame(s, s.prepend());
        assertSame(s, s.append((String[]) null));
        assertSame(s, s.prepend((String[]) null));
        assertEquals(Arrays.asList("a", "b"), s.toList());
    }

    @Test
    public void testAppendPrependOfEmptyCollectionOnParallelStreamKeepsTheParallelStream() {
        final Stream<Integer> parallel = Stream.of(1, 2, 3).parallel(2);

        assertSame(parallel, parallel.append(new ArrayList<>()));
        assertSame(parallel, parallel.prepend(new ArrayList<>()));
        assertTrue(parallel.isParallel());
        assertEquals(6, parallel.mapToInt(Integer::intValue).sum());
    }

    @Test
    public void testAppendPrependOfNonEmptyCollectionStillConcatenate() {
        final AtomicInteger closed = new AtomicInteger();

        final Stream<Integer> sorted = Stream.of(1, 2, 3).sorted().onClose(closed::incrementAndGet);
        final Stream<Integer> appended = sorted.append(Arrays.asList(0));
        assertNotSame(sorted, appended);
        assertFalse(appended.isSorted());
        assertEquals(Arrays.asList(1, 2, 3, 0), appended.toList());
        assertEquals(1, closed.get());

        assertEquals(Arrays.asList(9, 1, 2), iteratorBacked(Arrays.asList(1, 2)).prepend(Arrays.asList(9)).toList());
        assertEquals(Arrays.asList(1, 2, null), Stream.of(1, 2).append(Collections.singletonList((Integer) null)).toList());
    }

    @Test
    public void testAppendPrependOfEmptyCollectionOnClosedStreamStillFail() {
        final Stream<Integer> s = Stream.of(1, 2);
        s.close();

        assertThrows(IllegalStateException.class, () -> s.append(new ArrayList<>()));
        assertThrows(IllegalStateException.class, () -> s.prepend(new ArrayList<>()));
    }

    // G13-3: persist(toLine, OutputStream) delegates to persist(null, null, toLine, OutputStream), as the File and Writer
    // overloads do (it was a copy of that overload). Results are unchanged.
    @Test
    public void testPersistToLineToOutputStream() throws Exception {
        final AtomicInteger closed = new AtomicInteger();
        final ByteArrayOutputStream os = new ByteArrayOutputStream();

        final long count = Stream.of("a", null, "c").onClose(closed::incrementAndGet).persist(s -> s == null ? null : s.toUpperCase(), os);

        assertEquals(3, count);
        assertEquals("A\nnull\nC\n", new String(os.toByteArray(), StandardCharsets.UTF_8));
        assertEquals(1, closed.get());

        final ByteArrayOutputStream empty = new ByteArrayOutputStream();
        assertEquals(0, Stream.<String> empty().persist(Function.identity(), empty));
        assertEquals(0, empty.size());

        // same output as the header/tail overload without header and tail
        final ByteArrayOutputStream os2 = new ByteArrayOutputStream();
        assertEquals(3, Stream.of("a", null, "c").persist(null, null, s -> s == null ? null : s.toUpperCase(), os2));
        assertArrayEquals(os.toByteArray(), os2.toByteArray());
    }

    @Test
    public void testPersistToLineToOutputStreamFailures() {
        final AtomicInteger closed = new AtomicInteger();
        final ByteArrayOutputStream os = new ByteArrayOutputStream();
        final IllegalStateException closeFailure = new IllegalStateException("close failed");
        final UnsupportedOperationException toLineFailure = new UnsupportedOperationException("toLine failed");

        // The lines written before the failure still reach the target; the mapper's failure stays primary.
        final UnsupportedOperationException thrown = assertThrows(UnsupportedOperationException.class, () -> Stream.of("a", "b", "c").onClose(() -> {
            closed.incrementAndGet();
            throw closeFailure;
        }).persist(s -> {
            if (s.equals("b")) {
                throw toLineFailure;
            }
            return s;
        }, os));

        assertSame(toLineFailure, thrown);
        assertArrayEquals(new Throwable[] { closeFailure }, thrown.getSuppressed());
        assertEquals("a\n", new String(os.toByteArray(), StandardCharsets.UTF_8));
        assertEquals(1, closed.get());

        assertThrows(IllegalArgumentException.class,
                () -> Stream.of("a").onClose(closed::incrementAndGet).persist((Function<String, String>) null, new ByteArrayOutputStream()));
        assertEquals(2, closed.get());

        assertThrows(IllegalArgumentException.class, () -> Stream.of("a").onClose(closed::incrementAndGet).persist(Function.identity(), (OutputStream) null));
        assertEquals(3, closed.get());
    }

    // G13-2: the lazily built right-side index of every groupJoin overload is created exactly once, on a sequential and on
    // a parallel left stream (the five duplicated sequential/parallel init branches were folded into one).
    @Test
    public void testGroupJoinBuildsItsRightSideIndexOnceSequentialAndParallel() {
        final List<Integer> right = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            right.add(i);
        }

        final List<Integer> left = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            left.add(i);
        }

        for (final boolean parallel : new boolean[] { false, true }) {
            for (int overload = 0; overload < 6; overload++) {
                final AtomicInteger rightKeyCalls = new AtomicInteger();
                final Function<Integer, Integer> leftKey = t -> t;
                final Function<Integer, Integer> rightKey = u -> {
                    rightKeyCalls.incrementAndGet();
                    return u % 100;
                };
                final BinaryOperator<Integer> merge = Integer::sum;

                final Stream<Integer> s = parallel ? Stream.of(left).parallel(4) : (overload % 2 == 0 ? Stream.of(left) : iteratorBacked(left));
                final Stream<Pair<Integer, Long>> joined;

                switch (overload) {
                    case 0:
                        joined = s.groupJoin(right, leftKey, rightKey).map(p -> Pair.of(p.left(), (long) p.right().size()));
                        break;
                    case 1:
                        joined = s.groupJoin(Stream.of(right), leftKey, rightKey, (final Integer t, final List<Integer> us) -> Pair.of(t, (long) us.size()));
                        break;
                    case 2:
                        joined = s.groupJoin(right, leftKey, rightKey, merge)
                                .map(p -> Pair.of(p.left(), p.right() == null ? 0L : 3L * p.left() + 300L == p.right() ? 3L : -1L));
                        break;
                    case 3:
                        joined = s.groupJoin(Stream.of(right), leftKey, rightKey, merge,
                                (final Integer t, final Integer sum) -> Pair.of(t, sum == null ? 0L : 3L * t + 300L == sum ? 3L : -1L));
                        break;
                    case 4:
                        joined = s.groupJoin(right, leftKey, rightKey, Collectors.counting());
                        break;
                    default:
                        joined = s.groupJoin(Stream.of(right), leftKey, rightKey, Collectors.counting(), (final Integer t, final Long cnt) -> Pair.of(t, cnt));
                        break;
                }

                final List<Pair<Integer, Long>> result = joined.sortedBy(Pair::left).toList();
                final String message = "overload " + overload + ", parallel=" + parallel;

                assertEquals(200, result.size(), message);

                for (int i = 0; i < 200; i++) {
                    assertEquals(i, result.get(i).left().intValue(), message);
                    assertEquals(i < 100 ? 3L : 0L, result.get(i).right().longValue(), message + ", left " + i);
                }

                assertEquals(300, rightKeyCalls.get(), message);
            }
        }
    }

    @Test
    public void testGroupJoinDoesNotReadTheRightSideWhenTheLeftStreamIsEmpty() {
        final AtomicInteger rightKeyCalls = new AtomicInteger();
        final AtomicInteger rightClosed = new AtomicInteger();
        final Function<Integer, Integer> rightKey = u -> {
            rightKeyCalls.incrementAndGet();
            return u;
        };

        assertEquals(0, Stream.<Integer> empty().groupJoin(Arrays.asList(1, 2), t -> t, rightKey, Collectors.counting()).count());
        assertEquals(0,
                Stream.<Integer> empty()
                        .groupJoin(Stream.of(1, 2).onClose(rightClosed::incrementAndGet), t -> t, rightKey,
                                (final Integer t, final List<Integer> us) -> us.size())
                        .count());

        assertEquals(0, rightKeyCalls.get());
        assertEquals(1, rightClosed.get());
    }

    // G13-7 (sibling hint S20, as AbstractIntStream G22): a bulk terminal of cycled(rounds) drains the rest of the first
    // round into the cache; when the source fails during that drain, the elements read but never handed out must still
    // be the next elements of the first round (base: they were counted as emitted and skipped in round one only).

    /** 0, 1, ..., n - 1; the first attempt to read the element {@code failAt} fails, the next one succeeds. */
    private static Iterator<Integer> failingOnce(final int n, final int failAt) {
        return new Iterator<>() {
            private int cursor = 0;
            private boolean failed = false;

            @Override
            public boolean hasNext() {
                return cursor < n;
            }

            @Override
            public Integer next() {
                if (cursor == failAt && !failed) {
                    failed = true;
                    throw new IllegalStateException("source failure at " + cursor);
                }

                return cursor++;
            }
        };
    }

    @Test
    public void testCycledRounds_toArrayRetryAfterFailedDrainKeepsFirstRound() {
        try (Stream<Integer> stream = Stream.of(failingOnce(5, 2)).cycled(3)) {
            final ObjIteratorEx<Integer> iter = stream.iteratorEx();

            assertThrows(IllegalStateException.class, iter::toArray);

            assertArrayEquals(new Object[] { 0, 1, 2, 3, 4, 0, 1, 2, 3, 4, 0, 1, 2, 3, 4 }, iter.toArray());
            assertFalse(iter.hasNext());
        }
    }

    @Test
    public void testCycledRounds_countRetryAfterFailedDrainAndPartialConsumption() {
        try (Stream<Integer> stream = Stream.of(failingOnce(5, 3)).cycled(3)) {
            final ObjIteratorEx<Integer> iter = stream.iteratorEx();

            assertEquals(0, iter.next().intValue());
            assertThrows(IllegalStateException.class, iter::count);

            // 1 of the 15 elements has been taken; the failed count() had read 1 and 2 without emitting them.
            assertEquals(14, iter.count());
            assertFalse(iter.hasNext());
        }
    }

    @Test
    public void testCycledRounds_elementWiseTraversalAfterFailedDrain() {
        try (Stream<Integer> stream = Stream.of(failingOnce(4, 2)).cycled(2)) {
            final ObjIteratorEx<Integer> iter = stream.iteratorEx();

            assertEquals(0, iter.next().intValue());
            assertThrows(IllegalStateException.class, iter::toList);

            // The element 1 was read by the failed toList(): it must still be the next element of the first round.
            final List<Integer> rest = new ArrayList<>();

            while (iter.hasNext()) {
                rest.add(iter.next());
            }

            assertEquals(Arrays.asList(1, 2, 3, 0, 1, 2, 3), rest);
        }
    }

    @Test
    public void testCycledRounds_advanceAndBulkAfterFailedDrain() {
        try (Stream<Integer> stream = Stream.of(failingOnce(4, 3)).cycled(3)) {
            final ObjIteratorEx<Integer> iter = stream.iteratorEx();

            assertThrows(IllegalStateException.class, iter::count);

            iter.advance(2);
            assertTrue(iter.hasNext());
            assertEquals(Arrays.asList(2, 3, 0, 1, 2, 3, 0, 1, 2, 3), iter.toList());
            assertFalse(iter.hasNext());
        }

        try (Stream<Integer> stream = Stream.of(failingOnce(4, 3)).cycled(3)) {
            final ObjIteratorEx<Integer> iter = stream.iteratorEx();

            assertThrows(IllegalStateException.class, () -> iter.toArray(new Integer[0]));
            assertArrayEquals(new Integer[] { 0, 1, 2, 3, 0, 1, 2, 3, 0, 1, 2, 3 }, iter.toArray(new Integer[0]));
        }
    }

    @Test
    public void testCycledRounds_twoFailedDrainsInARow() {
        final Iterator<Integer> source = new Iterator<>() {
            private int cursor = 0;
            private int failures = 0;

            @Override
            public boolean hasNext() {
                return cursor < 6;
            }

            @Override
            public Integer next() {
                // Fails once before the element 2 and once before the element 4.
                if ((cursor == 2 && failures == 0) || (cursor == 4 && failures == 1)) {
                    failures++;
                    throw new IllegalStateException("source failure at " + cursor);
                }

                return cursor++;
            }
        };

        try (Stream<Integer> stream = Stream.of(source).cycled(2)) {
            final ObjIteratorEx<Integer> iter = stream.iteratorEx();

            assertThrows(IllegalStateException.class, iter::toArray);
            assertThrows(IllegalStateException.class, iter::toArray);
            assertArrayEquals(new Object[] { 0, 1, 2, 3, 4, 5, 0, 1, 2, 3, 4, 5 }, iter.toArray());
        }
    }

    // G13-8 (as ArrayStream.cycled(rounds), G14): toArray(A[]) and toList() of the cycled(rounds) iterator build their
    // result once (base: a full Object[] first, then a second array or list of the same size). Results are unchanged.

    private static List<Integer> expectedCycle(final int len, final long rounds, final int skipped) {
        final List<Integer> expected = new ArrayList<>();

        for (long i = skipped; i < len * rounds; i++) {
            expected.add((int) (i % len));
        }

        return expected;
    }

    private static Stream<Integer> cycledOf(final int len, final long rounds) {
        final List<Integer> list = new ArrayList<>(len);

        for (int i = 0; i < len; i++) {
            list.add(i);
        }

        return Stream.of(list.iterator()).cycled(rounds);
    }

    @Test
    public void testCycledRounds_bulkTerminalsForManyShapes() {
        // round length x rounds: short rounds packed into blocks (with and without a rest), a round of exactly one block,
        // long rounds, one-element rounds
        final int[][] shapes = { { 1, 2 }, { 1, 5000 }, { 3, 2 }, { 3, 1000 }, { 7, 293 }, { 512, 2 }, { 512, 5 }, { 1024, 3 }, { 1025, 3 }, { 2000, 4 } };

        for (final int[] shape : shapes) {
            final int len = shape[0];
            final int rounds = shape[1];

            for (final int skipped : new int[] { 0, 1, len - 1, len, len + 1, len * rounds - 1, len * rounds, len * rounds + 5 }) {
                if (skipped < 0) {
                    continue;
                }

                final String message = len + " x " + rounds + ", skip " + skipped;
                final List<Integer> expected = expectedCycle(len, rounds, skipped);

                final List<Integer> list = cycledOf(len, rounds).skip(skipped).toList();
                assertEquals(expected, list, message);
                assertEquals(ArrayList.class, list.getClass(), message);
                list.add(-1); // a mutable list of its own

                final Object[] array = cycledOf(len, rounds).skip(skipped).toArray();
                assertEquals(Object[].class, array.getClass(), message);
                assertEquals(expected, Arrays.asList(array), message);

                final Integer[] typed = cycledOf(len, rounds).skip(skipped).toArray(Integer[]::new);
                assertEquals(expected, Arrays.asList(typed), message);

                assertEquals(expected.size(), cycledOf(len, rounds).skip(skipped).count(), message);

                // after some element-wise traversal
                final ObjIteratorEx<Integer> iter = cycledOf(len, rounds).iteratorEx();
                int taken = 0;

                while (taken < skipped && iter.hasNext()) {
                    assertEquals(taken % len, iter.next().intValue(), message);
                    taken++;
                }

                assertEquals(expected, iter.toList(), message);
                assertFalse(iter.hasNext(), message);
                assertEquals(0, iter.toList().size(), message);
                assertEquals(0, iter.toArray().length, message);
            }
        }
    }

    @Test
    public void testCycledRounds_toArrayIntoGivenArray() {
        // too short: a new array of the same component type and the exact length
        final Integer[] zero = new Integer[0];
        final Integer[] grown = cycledOf(3, 2).iteratorEx().toArray(zero);
        assertEquals(Integer[].class, grown.getClass());
        assertArrayEquals(new Integer[] { 0, 1, 2, 0, 1, 2 }, grown);

        final Object[] grownObjects = cycledOf(3, 2).iteratorEx().toArray(new Object[2]);
        assertEquals(Object[].class, grownObjects.getClass());
        assertArrayEquals(new Object[] { 0, 1, 2, 0, 1, 2 }, grownObjects);

        final Number[] numbers = cycledOf(2, 3).iteratorEx().toArray(new Number[1]);
        assertEquals(Number[].class, numbers.getClass());
        assertArrayEquals(new Number[] { 0, 1, 0, 1, 0, 1 }, numbers);

        // exact length: filled in place
        final Integer[] exact = new Integer[6];
        assertSame(exact, cycledOf(3, 2).iteratorEx().toArray(exact));
        assertArrayEquals(new Integer[] { 0, 1, 2, 0, 1, 2 }, exact);

        // longer: filled in place, a null after the last element (the iterator contract), the rest untouched
        final Integer[] longer = { 9, 9, 9, 9, 9, 9, 9, 9, 9 };
        assertSame(longer, cycledOf(3, 2).iteratorEx().toArray(longer));
        assertArrayEquals(new Integer[] { 0, 1, 2, 0, 1, 2, null, 9, 9 }, longer);

        // nothing left: the given array, with a null in front if it has room
        final Integer[] untouched = { 7, 7 };
        assertSame(untouched, Stream.of(new ArrayList<Integer>().iterator()).cycled(3).iteratorEx().toArray(untouched));
        assertArrayEquals(new Integer[] { null, 7 }, untouched);

        assertThrows(NullPointerException.class, () -> cycledOf(3, 2).iteratorEx().toArray((Integer[]) null));
        assertThrows(ArrayStoreException.class, () -> cycledOf(3, 2).iteratorEx().toArray(new String[0]));
        assertThrows(ArrayStoreException.class, () -> cycledOf(3, 2).toArray(String[]::new));

        // the terminal toArray(IntFunction) keeps the tail of a longer generated array
        final Integer[] generated = { 9, 9, 9, 9, 9, 9, 9, 9 };
        assertSame(generated, cycledOf(3, 2).toArray(n -> generated));
        assertArrayEquals(new Integer[] { 0, 1, 2, 0, 1, 2, 9, 9 }, generated);
    }

    @Test
    public void testCycledRounds_tooManyElementsKeepTheirMessages() {
        final String overLong = "Cannot create array larger than MAX_ARRAY_SIZE: the element count exceeds Long.MAX_VALUE";
        final String overArray = "Cannot create array larger than MAX_ARRAY_SIZE: 4294967296";

        assertEquals(overLong, assertThrows(IllegalStateException.class, () -> cycledOf(3, Long.MAX_VALUE).toArray()).getMessage());
        assertEquals(overLong, assertThrows(IllegalStateException.class, () -> cycledOf(3, Long.MAX_VALUE).toList()).getMessage());
        assertEquals(overLong, assertThrows(IllegalStateException.class, () -> cycledOf(3, Long.MAX_VALUE).toArray(Integer[]::new)).getMessage());
        assertEquals(overLong, assertThrows(IllegalStateException.class, () -> cycledOf(3, Long.MAX_VALUE).iteratorEx().toArray(new Integer[0])).getMessage());

        assertEquals(overArray, assertThrows(IllegalStateException.class, () -> cycledOf(2, 1L << 31).toArray()).getMessage());
        assertEquals(overArray, assertThrows(IllegalStateException.class, () -> cycledOf(2, 1L << 31).toList()).getMessage());
        assertEquals(overArray, assertThrows(IllegalStateException.class, () -> cycledOf(2, 1L << 31).toArray(Integer[]::new)).getMessage());
        assertEquals(overArray, assertThrows(IllegalStateException.class, () -> cycledOf(2, 1L << 31).iteratorEx().toArray(new Integer[0])).getMessage());

        // The size is checked before anything is consumed: the same iterator can still be counted and traversed.
        final ObjIteratorEx<Integer> iter = cycledOf(2, 1L << 31).iteratorEx();
        assertThrows(IllegalStateException.class, iter::toList);
        assertThrows(IllegalStateException.class, iter::toArray);
        assertEquals(0, iter.next().intValue());
        assertEquals((1L << 32) - 1, iter.count());
    }
}
