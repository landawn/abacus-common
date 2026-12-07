package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.MergeResult;

/**
 * Deep review 2026-11-27, group G06: {@code Stream.java} from the long/float/double {@code zip} factories to the end of the
 * file (object zips, parallel zips, merges, parallel merges, {@code WindowHandler}).
 */
public class DeepReview20261127G06Test extends TestBase {

    private static final class Boom extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Boom(final String message) {
            super(message);
        }
    }

    private static MergeResult minFirst(final Integer a, final Integer b) {
        return a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND;
    }

    private static <T extends Comparable<? super T>> List<T> sorted(final List<T> list) {
        final List<T> copy = new ArrayList<>(list);
        Collections.sort(copy);
        return copy;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // merge(T[], T[], nextSelector): toList()/toArray() presized from the remaining length
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testMergeArrays_toListAndToArray() {
        final Integer[] a = { 1, 3, 5, 7 };
        final Integer[] b = { 2, 4, 6 };

        assertEquals(Arrays.asList(1, 2, 3, 4, 5, 6, 7), Stream.merge(a, b, DeepReview20261127G06Test::minFirst).toList());
        assertArrayEquals(new Object[] { 1, 2, 3, 4, 5, 6, 7 }, Stream.merge(a, b, DeepReview20261127G06Test::minFirst).toArray());
        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5, 6, 7 }, Stream.merge(a, b, DeepReview20261127G06Test::minFirst).toArray(Integer[]::new));
        assertEquals(7, Stream.merge(a, b, DeepReview20261127G06Test::minFirst).count());

        // the arrays are not changed
        assertArrayEquals(new Integer[] { 1, 3, 5, 7 }, a);
        assertArrayEquals(new Integer[] { 2, 4, 6 }, b);

        // b exhausted first, then a's tail; and a exhausted first, then b's tail
        assertEquals(Arrays.asList(1, 2, 3, 10, 11),
                Stream.merge(new Integer[] { 1, 3, 10, 11 }, new Integer[] { 2 }, DeepReview20261127G06Test::minFirst).toList());
        assertEquals(Arrays.asList(1, 2, 3, 10, 11),
                Stream.merge(new Integer[] { 2 }, new Integer[] { 1, 3, 10, 11 }, DeepReview20261127G06Test::minFirst).toList());

        // empty / null inputs take the of(..) shortcut
        assertEquals(Arrays.asList(2, 4), Stream.merge(new Integer[0], new Integer[] { 2, 4 }, DeepReview20261127G06Test::minFirst).toList());
        assertEquals(Arrays.asList(1, 3), Stream.merge(new Integer[] { 1, 3 }, null, DeepReview20261127G06Test::minFirst).toList());
        assertEquals(0, Stream.merge((Integer[]) null, (Integer[]) null, DeepReview20261127G06Test::minFirst).toList().size());
    }

    @Test
    public void testMergeArrays_toListAfterPartialConsumptionAndNullElements() {
        final String[] a = { null, "b", "d" };
        final String[] b = { "a", "c", null };
        // a null head of a is taken first; otherwise natural order, and a null head of b wins
        final Stream<String> merged = Stream.merge(a, b,
                (x, y) -> x == null || (y != null && x.compareTo(y) <= 0) ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND);
        final ObjIteratorEx<String> iter = merged.iteratorEx();

        assertEquals(null, iter.next());
        assertEquals("a", iter.next());

        final List<String> rest = iter.toList();
        // "d" vs null: the selector takes the second (null) first
        assertEquals(Arrays.asList("b", "c", null, "d"), rest);
        assertFalse(iter.hasNext());
        assertEquals(0, iter.toList().size());
        assertThrows(NoSuchElementException.class, iter::next);

        // the returned list is a mutable list
        rest.add("e");
        assertEquals(5, rest.size());
    }

    @Test
    public void testMergeArrays_selectorConsumingTheIteratorReentrantlyEndsEarly() {
        final Integer[] a = { 1, 3, 5 };
        final Integer[] b = { 2, 4, 6 };
        final List<Iterator<Integer>> holder = new ArrayList<>(1);
        final AtomicInteger calls = new AtomicInteger();

        final Stream<Integer> merged = Stream.merge(a, b, (x, y) -> {
            if (calls.incrementAndGet() == 2) {
                final Iterator<Integer> it = holder.get(0);
                while (it.hasNext()) {
                    it.next();
                }
            }
            return x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND;
        });

        final ObjIteratorEx<Integer> iter = merged.iteratorEx();
        holder.add(iter);

        // no exception and no element beyond the arrays; how many elements remain is up to the re-entrant drain
        final List<Integer> list = iter.toList();
        assertTrue(list.size() <= 6, list.toString());
        assertFalse(iter.hasNext());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // parallelMerge(..)/parallelMergeIterables(..)/parallelMergeIterators(..): maxThreadNum validated like the other
    // parallel factories (checkArgPositive)
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testParallelMerge_nonPositiveMaxThreadNumMessage() {
        final List<Stream<Integer>> streams = Arrays.asList(Stream.of(1), Stream.of(2));

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> Stream.parallelMerge(streams, DeepReview20261127G06Test::minFirst, 0));
        assertEquals("'maxThreadNum' cannot be zero or negative: 0", e.getMessage());

        e = assertThrows(IllegalArgumentException.class,
                () -> Stream.parallelMergeIterables(Arrays.asList(Arrays.asList(1), Arrays.asList(2)), DeepReview20261127G06Test::minFirst, -1));
        assertEquals("'maxThreadNum' cannot be zero or negative: -1", e.getMessage());

        e = assertThrows(IllegalArgumentException.class,
                () -> Stream.parallelMergeIterators(Arrays.asList(Arrays.asList(1).iterator()), DeepReview20261127G06Test::minFirst, 0));
        assertEquals("'maxThreadNum' cannot be zero or negative: 0", e.getMessage());

        // argument validation leaves the inputs open
        assertEquals(Arrays.asList(1, 2), Stream.merge(streams, DeepReview20261127G06Test::minFirst).toList());
    }

    @Test
    public void testParallelMerge_closedInputWithManySourcesFailsOnTraversalAndClosesAll() {
        final AtomicInteger closed = new AtomicInteger();
        final List<Stream<Integer>> streams = new ArrayList<>();

        for (int i = 0; i < 6; i++) {
            streams.add(Stream.of(i, i + 10).onClose(closed::incrementAndGet));
        }

        final Stream<Integer> alreadyClosed = Stream.of(99);
        alreadyClosed.close();
        streams.set(4, alreadyClosed);

        // detected only when the result is traversed (documented)
        final Stream<Integer> result = Stream.parallelMerge(streams, DeepReview20261127G06Test::minFirst, 4);
        assertEquals(0, closed.get());

        assertThrows(IllegalStateException.class, result::toList);
        assertEquals(5, closed.get());
    }

    @Test
    public void testParallelMerge_manySourcesKeepsTiesInSourceOrder() {
        final List<Stream<int[]>> streams = new ArrayList<>();
        final List<Iterator<int[]>> iterators = new ArrayList<>();
        final List<List<int[]>> iterables = new ArrayList<>();

        for (int s = 0; s < 9; s++) {
            final List<int[]> list = new ArrayList<>();
            for (int k = 0; k < 4; k++) {
                list.add(new int[] { k, s });
            }
            streams.add(Stream.of(list));
            iterators.add(list.iterator());
            iterables.add(list);
        }

        final java.util.function.BiFunction<int[], int[], MergeResult> byKey = (x, y) -> x[0] <= y[0] ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND;
        final List<String> expected = new ArrayList<>();
        for (int k = 0; k < 4; k++) {
            for (int s = 0; s < 9; s++) {
                expected.add(k + ":" + s);
            }
        }

        assertEquals(expected, Stream.parallelMerge(streams, byKey, 3).map(e -> e[0] + ":" + e[1]).toList());
        assertEquals(expected, Stream.parallelMergeIterators(iterators, byKey, 3).map(e -> e[0] + ":" + e[1]).toList());
        assertEquals(expected, Stream.parallelMergeIterables(iterables, byKey, 3).map(e -> e[0] + ":" + e[1]).toList());
        assertEquals(expected, Stream.mergeIterables(iterables, byKey).map(e -> e[0] + ":" + e[1]).toList());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // parallelZip(..) / parallelZipIterators(..): the per-call worker stream is returned as is (no extra wrapper stream);
    // results, failures and closing are unchanged
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    @Timeout(60)
    public void testParallelZip_allVariantsWithSeveralWorkers() {
        final List<Integer> a = new ArrayList<>();
        final List<Integer> b = new ArrayList<>();
        final List<Integer> c = new ArrayList<>();

        for (int i = 0; i < 500; i++) {
            a.add(i);
            b.add(i * 1000);
            if (i < 300) {
                c.add(i * 1000_000);
            }
        }

        final List<Integer> expected2 = new ArrayList<>();
        final List<Integer> expected3 = new ArrayList<>();
        final List<Integer> expected3Padded = new ArrayList<>();
        for (int i = 0; i < 500; i++) {
            expected2.add(i + i * 1000);
            if (i < 300) {
                expected3.add(i + i * 1000 + i * 1000_000);
            }
            expected3Padded.add(i + i * 1000 + (i < 300 ? i * 1000_000 : -1));
        }

        assertEquals(expected2, sorted(Stream.parallelZip(a.iterator(), b.iterator(), (x, y) -> x + y, 4).toList()));
        assertEquals(expected2, sorted(Stream.parallelZip(Stream.of(a), Stream.of(b), (x, y) -> x + y, 4).toList()));
        assertEquals(expected3, sorted(Stream.parallelZip(a.iterator(), b.iterator(), c.iterator(), (x, y, z) -> x + y + z, 4).toList()));
        assertEquals(expected3, sorted(Stream.parallelZip(a, b, c, (x, y, z) -> x + y + z, 4).toList()));
        assertEquals(expected2, sorted(Stream.parallelZip(a.iterator(), b.iterator(), 0, 0, (x, y) -> x + y, 4).toList()));
        assertEquals(sorted(expected3Padded),
                sorted(Stream.parallelZip(a.iterator(), b.iterator(), c.iterator(), 0, 0, -1, (x, y, z) -> x + y + z, 4).toList()));
        assertEquals(sorted(expected3Padded),
                sorted(Stream.parallelZip(Stream.of(a), Stream.of(b), Stream.of(c), 0, 0, -1, (x, y, z) -> x + y + z, 4).toList()));

        assertEquals(expected3,
                sorted(Stream
                        .parallelZipIterators(Arrays.asList(a.iterator(), b.iterator(), c.iterator()),
                                (final List<Integer> l) -> l.get(0) + l.get(1) + l.get(2), 4)
                        .toList()));
        assertEquals(sorted(expected3Padded),
                sorted(Stream
                        .parallelZipIterators(Arrays.asList(a.iterator(), b.iterator(), c.iterator()), Arrays.asList(0, 0, -1),
                                (final List<Integer> l) -> l.get(0) + l.get(1) + l.get(2), 4)
                        .toList()));
        assertEquals(sorted(expected3Padded),
                sorted(Stream
                        .parallelZip(Arrays.asList(Stream.of(a), Stream.of(b), Stream.of(c)), Arrays.asList(0, 0, -1),
                                (final List<Integer> l) -> l.get(0) + l.get(1) + l.get(2), 4)
                        .toList()));
    }

    @Test
    @Timeout(60)
    public void testParallelZip_sourceAndZipFunctionFailuresPropagate() {
        final Iterator<Integer> failing = new Iterator<>() {
            private int i = 0;

            @Override
            public boolean hasNext() {
                if (i == 3) {
                    throw new Boom("source");
                }

                return true;
            }

            @Override
            public Integer next() {
                return i++;
            }
        };

        final Boom e1 = assertThrows(Boom.class, () -> Stream.parallelZip(failing, Arrays.asList(1, 2, 3, 4, 5).iterator(), (x, y) -> x + y, 3).toList());
        assertEquals("source", e1.getMessage());

        final Boom e2 = assertThrows(Boom.class,
                () -> Stream.parallelZipIterators(Arrays.asList(Arrays.asList(1, 2, 3).iterator(), Arrays.asList(1, 2, 3).iterator()), l -> {
                    if (l.get(0) == 2) {
                        throw new Boom("zipFunction");
                    }

                    return l;
                }, 2).toList());
        assertEquals("zipFunction", e2.getMessage());
    }

    @Test
    @Timeout(60)
    public void testParallelZip_closeClosesTheInputsAndStaysLazy() {
        final AtomicInteger closedA = new AtomicInteger();
        final AtomicInteger closedB = new AtomicInteger();
        final AtomicInteger zipped = new AtomicInteger();

        final Stream<Integer> result = Stream.parallelZip(Stream.of(1, 2, 3, 4).onClose(closedA::incrementAndGet),
                Stream.of(10, 20, 30, 40).onClose(closedB::incrementAndGet), (x, y) -> {
                    zipped.incrementAndGet();
                    return x + y;
                }, 3);

        // nothing is zipped before the result is traversed
        assertEquals(0, zipped.get());
        assertEquals(Arrays.asList(11, 22, 33, 44), sorted(result.toList()));
        assertEquals(1, closedA.get());
        assertEquals(1, closedB.get());

        // closing an untraversed result closes the inputs and never runs the zip function
        final AtomicInteger closedC = new AtomicInteger();
        final AtomicInteger closedD = new AtomicInteger();
        final Stream<Integer> untraversed = Stream
                .parallelZip(Stream.of(1, 2).onClose(closedC::incrementAndGet), Stream.of(3, 4).onClose(closedD::incrementAndGet), "-", "-", (x, y) -> {
                    zipped.incrementAndGet();
                    return x + "" + y;
                }, 2)
                .map(s -> s.length());
        untraversed.close();
        assertEquals(1, closedC.get());
        assertEquals(1, closedD.get());
        assertEquals(4, zipped.get());

        // early termination of a long zip
        final List<Integer> many = new ArrayList<>();
        for (int i = 0; i < 10_000; i++) {
            many.add(i);
        }
        assertEquals(5, Stream.parallelZip(many.iterator(), many.iterator(), (x, y) -> x + y, 4).limit(5).toList().size());
    }

    @Test
    public void testParallelZip_singleThreadKeepsOrder() {
        assertEquals(Arrays.asList(11, 22, 33),
                Stream.parallelZip(Arrays.asList(1, 2, 3).iterator(), Arrays.asList(10, 20, 30, 40).iterator(), (x, y) -> x + y, 1).toList());
        assertEquals(Arrays.asList("x1", "y2", "z0"),
                Stream.parallelZip(Arrays.asList("x", "y", "z").iterator(), Arrays.asList(1, 2).iterator(), "?", 0, (s, i) -> s + i, 1).toList());
        assertEquals(Arrays.asList(Arrays.asList(1, 4), Arrays.asList(2, 5)),
                Stream.parallelZipIterators(Arrays.asList(Arrays.asList(1, 2).iterator(), Arrays.asList(4, 5, 6).iterator()), l -> l, 1).toList());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // null handling now documented on the object zip/merge families
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testObjectZipAndMerge_nullSourcesAreEmpty() {
        assertEquals(0, Stream.zip((String[]) null, new Integer[] { 1 }, (s, i) -> s + i).count());
        assertEquals(Arrays.asList("x1", "x2"), Stream.zip((String[]) null, new Integer[] { 1, 2 }, "x", 0, (s, i) -> s + i).toList());
        assertEquals(0, Stream.zip((Iterable<String>) null, Arrays.asList(1), (s, i) -> s + i).count());
        assertEquals(Arrays.asList("a0", "b0"), Stream.zip(Arrays.asList("a", "b"), (Iterable<Integer>) null, "x", 0, (s, i) -> s + i).toList());
        assertEquals(0, Stream.zip((Iterator<String>) null, Arrays.asList(1).iterator(), (s, i) -> s + i).count());
        assertEquals(0, Stream.zip((Stream<String>) null, Stream.of(1), Stream.of(2), (s, i, j) -> s + i + j).count());
        assertEquals(Arrays.asList("-12"), Stream.zip((Stream<String>) null, Stream.of(1), Stream.of(2), "-", 0, 0, (s, i, j) -> s + i + j).toList());

        assertEquals(0, Stream.zip(Arrays.asList(Stream.of(1), null), (final List<Integer> l) -> l).count());
        assertEquals(Arrays.asList(Arrays.asList(1, 9)),
                Stream.zip(Arrays.asList(Stream.of(1), null), Arrays.asList(0, 9), (final List<Integer> l) -> l).toList());
        assertEquals(0, Stream.zipIterables(Arrays.asList(Arrays.asList(1, 2), null), l -> l).count());
        assertEquals(0, Stream.zipIterables(null, l -> l).count());
        assertEquals(Arrays.asList(Arrays.asList(1, "x"), Arrays.asList(2, "x")),
                Stream.zipIterables(Arrays.<List<?>> asList(Arrays.asList(1, 2), null), Arrays.asList(0, "x"), l -> l).toList());
        assertEquals(0, Stream.parallelZipIterables(Arrays.asList(Arrays.asList(1, 2), null), l -> l, 2).count());
        assertEquals(0, Stream.parallelZip(Arrays.asList(Stream.of(1), null), (final List<Integer> l) -> l, 2).count());

        assertEquals(Arrays.asList(0, 1, 2, 3), Stream
                .mergeIterators(Arrays.asList(null, Arrays.asList(1, 2).iterator(), null, Arrays.asList(0, 3).iterator()), DeepReview20261127G06Test::minFirst)
                .toList());
        assertEquals(
                Arrays.asList(0, 1, 2, 3), Stream
                        .parallelMergeIterators(Arrays.asList(null, Arrays.asList(1, 2).iterator(), null, Arrays.asList(0, 3).iterator(), null),
                                DeepReview20261127G06Test::minFirst, 3)
                        .toList());
        assertEquals(Arrays.asList(0, 1, 2, 3),
                Stream.mergeIterables(Arrays.asList(null, Arrays.asList(1, 2), Arrays.asList(0, 3)), DeepReview20261127G06Test::minFirst).toList());
        assertEquals(Arrays.asList(0, 1, 2, 3),
                Stream.parallelMergeIterables(Arrays.asList(null, Arrays.asList(1, 2), null, Arrays.asList(0, 3), null), DeepReview20261127G06Test::minFirst, 2)
                        .toList());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Javadoc examples of the owned range (they compile and give the documented output)
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testJavadocExamples_primitiveZips() {
        assertEquals(Arrays.asList("1+10", "2+20"), Stream.zip(LongStream.of(1L, 2L, 3L), LongStream.of(10L, 20L), (a, b) -> a + "+" + b).toList());
        assertEquals(Arrays.asList("1+10+100", "2+20+200"),
                Stream.zip(LongStream.of(1L, 2L, 3L), LongStream.of(10L, 20L), LongStream.of(100L, 200L, 300L), (a, b, c) -> a + "+" + b + "+" + c).toList());
        assertEquals(Arrays.asList("[1, 10, 100]", "[2, 20, 200]"),
                Stream.zip(Arrays.asList(LongStream.of(1L, 2L, 3L), LongStream.of(10L, 20L), LongStream.of(100L, 200L, 300L)), args -> Arrays.toString(args))
                        .toList());
        assertEquals(Arrays.asList(5L, 7L, 3L), Stream.zip(new long[] { 1L, 2L, 3L }, new long[] { 4L, 5L }, 0L, 0L, (x, y) -> x + y).toList());
        assertEquals(Arrays.asList(10L, 6L, 5L),
                Stream.zip(new long[] { 1L, 2L }, new long[] { 3L, 4L, 5L }, new long[] { 6L }, 0L, 0L, 0L, (x, y, z) -> x + y + z).toList());
        assertEquals(
                Arrays.asList(10L, 6L, 5L), Stream
                        .zip(Arrays.asList(LongStream.of(1L, 2L), LongStream.of(3L, 4L, 5L), LongStream.of(6L)), new long[] { 0L, 0L, 0L },
                                args -> args[0] + args[1] + args[2])
                        .toList());

        assertEquals(
                Arrays.asList(5.0f, 7.0f), Stream
                        .zip(com.landawn.abacus.util.FloatIterator.of(1.0f, 2.0f, 3.0f), com.landawn.abacus.util.FloatIterator.of(4.0f, 5.0f),
                                (float x, float y) -> x + y)
                        .toList());
        assertEquals(
                Arrays.asList(10.0f, 6.0f, 5.0f), Stream
                        .zip(com.landawn.abacus.util.FloatIterator.of(1.0f, 2.0f), com.landawn.abacus.util.FloatIterator.of(3.0f, 4.0f, 5.0f),
                                com.landawn.abacus.util.FloatIterator.of(6.0f), 0.0f, 0.0f, 0.0f, (x, y, z) -> x + y + z)
                        .toList());
        assertEquals(
                Arrays.asList(10.0f, 13.0f), Stream
                        .zip(Arrays.asList(FloatStream.of(1.0f, 2.0f), FloatStream.of(3.0f, 4.0f, 5.0f), FloatStream.of(6.0f, 7.0f)),
                                args -> args[0] + args[1] + args[2])
                        .toList());

        assertEquals(Arrays.asList("1.0,4.0,6.0", "2.0,5.0,0.0", "3.0,0.0,0.0"),
                Stream.zip(new double[] { 1.0, 2.0, 3.0 }, new double[] { 4.0, 5.0 }, new double[] { 6.0 }, 0.0, 0.0, 0.0, (x, y, z) -> x + "," + y + "," + z)
                        .toList());
        assertEquals(Arrays.asList(5.0, 7.0, 3.0), Stream
                .zip(com.landawn.abacus.util.DoubleIterator.of(1.0, 2.0, 3.0), com.landawn.abacus.util.DoubleIterator.of(4.0, 5.0), 0.0, 0.0, (x, y) -> x + y)
                .toList());
        assertEquals(Arrays.asList("1.0+4.0", "2.0+5.0", "3.0+0.0"),
                Stream.zip(DoubleStream.of(1.0, 2.0, 3.0), DoubleStream.of(4.0, 5.0), 0.0, 0.0, (x, y) -> x + "+" + y).toList());
        assertEquals(Arrays.asList(18.0, 0.0, 0.0),
                Stream.zip(DoubleStream.of(1.0, 2.0), DoubleStream.of(3.0, 4.0, 5.0), DoubleStream.of(6.0), 0.0, 0.0, 0.0, (x, y, z) -> x * y * z).toList());
        assertEquals(
                Arrays.asList(10.0, 6.0, 5.0), Stream
                        .zip(Arrays.asList(DoubleStream.of(1.0, 2.0), DoubleStream.of(3.0, 4.0, 5.0), DoubleStream.of(6.0)), new double[] { 0.0, 0.0, 0.0 },
                                args -> java.util.Arrays.stream(args).sum())
                        .toList());
    }

    @Test
    public void testJavadocExamples_objectZipsAndMerges() {
        assertEquals(Arrays.asList("Alice: 95", "Bob: 87", "Unknown: 92"),
                Stream.zip(new String[] { "Alice", "Bob" }, new Integer[] { 95, 87, 92 }, "Unknown", 0, (name, score) -> name + ": " + score).toList());
        assertEquals(
                Arrays.asList("New York, USA (pop: 8000000)", "London, UK (pop: 0)", "Unknown, France (pop: 0)"), Stream
                        .zip(new String[] { "New York", "London" }, new String[] { "USA", "UK", "France" }, new Integer[] { 8000000 }, "Unknown", "Unknown", 0,
                                (city, country, pop) -> city + ", " + country + " (pop: " + pop + ")")
                        .toList());
        assertEquals(Arrays.asList("1a1.0", "2b0.0", "0c0.0"),
                Stream.zip(Stream.of(1, 2), Stream.of("a", "b", "c"), Stream.of(1.0), 0, "x", 0.0, (x, y, z) -> x + y + z).toList());
        assertEquals(
                Arrays.asList(111, 22, 30), Stream
                        .zip(Arrays.asList(Stream.of(1, 2), Stream.of(10, 20, 30), Stream.of(100)), Arrays.asList(0, 0, 0),
                                (final List<Integer> list) -> list.stream().mapToInt(i -> i).sum())
                        .toList());
        assertEquals(
                Arrays.asList("a1x", "b2-", "-3-"), Stream
                        .zipIterables(Arrays.asList(Arrays.asList("a", "b"), Arrays.asList("1", "2", "3"), Arrays.asList("x")), Arrays.asList("-", "-", "-"),
                                list -> String.join("", list))
                        .toList());
        assertEquals(
                Arrays.asList("First = 1st", "Second = 2nd"), Stream
                        .zipIterators(Arrays.asList(Arrays.asList("First", "Second").iterator(), Arrays.asList("1st", "2nd", "3rd").iterator()),
                                list -> list.get(0) + " = " + list.get(1))
                        .toList());

        assertEquals(Arrays.asList(30, 111, 220),
                sorted(Stream
                        .parallelZip(Arrays.asList(Stream.of(1), Stream.of(10, 20, 30), Stream.of(100, 200)), Arrays.asList(0, 0, 0),
                                (final List<Integer> list) -> list.stream().mapToInt(i -> i).sum(), 3)
                        .toList()));
        assertEquals(Arrays.asList("?2y", "?3!", "a1x"),
                sorted(Stream
                        .parallelZipIterables(Arrays.asList(Arrays.asList("a"), Arrays.asList("1", "2", "3"), Arrays.asList("x", "y")),
                                Arrays.asList("?", "0", "!"), list -> String.join("", list), 2)
                        .toList()));
        assertEquals(Arrays.asList(3, 111, 202),
                sorted(Stream
                        .parallelZip(Arrays.asList(1, 2, 3).iterator(), Arrays.asList(10).iterator(), Arrays.asList(100, 200).iterator(), 0, 0, 0,
                                (a, b, c) -> a + b + c, 3)
                        .toList()));

        assertEquals(
                Arrays.asList(1, 2, 3, 4, 5, 6), Stream
                        .merge(new Integer[] { 1, 4 }, new Integer[] { 2, 5 }, new Integer[] { 3, 6 },
                                (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
                        .toList());
        assertEquals(
                Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8, 9), Stream
                        .parallelMerge(Arrays.asList(Stream.of(1, 4, 7), Stream.of(2, 5, 8), Stream.of(3, 6, 9)),
                                (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND, 4)
                        .toList());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // WindowHandler factories and builder
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testWindowHandler_factoriesAndBuilder() {
        final Stream.WindowHandler<String, List<String>> byLength = Stream.WindowHandler.of(String::length);
        assertEquals(Stream.WindowHandler.DEFAULT_CACHE_SIZE_LATE_DATA, byLength.cacheSizeForLateData());
        assertFalse(byLength.delayForLateData());
        assertEquals(3L, byLength.timeExtractor().applyAsLong("abc"));
        assertEquals(null, byLength.timeWrapper());
        assertEquals(null, byLength.onLateDataAction());

        final List<String> late = new ArrayList<>();
        final Stream.WindowHandler<String, List<String>> full = Stream.WindowHandler.of(3, true, String::length,
                (e, container) -> late.add(e + container.size()));
        assertEquals(3, full.cacheSizeForLateData());
        assertTrue(full.delayForLateData());
        assertEquals(null, full.timeWrapper());
        full.onLateDataAction().accept(0, 10, 5, "x", Arrays.asList("a", "b"));
        assertEquals(Arrays.asList("x2"), late);

        assertThrows(IllegalArgumentException.class, () -> Stream.WindowHandler.<String, List<String>> of(0, false, String::length, (e, container) -> {
        }));
        assertThrows(IllegalArgumentException.class, () -> Stream.WindowHandler.<String, List<String>> builder().cacheSizeForLateData(0));
        assertThrows(IllegalArgumentException.class, () -> Stream.WindowHandler.<String, List<String>> builder().timeWrapper(null));

        final Stream.WindowHandler.WindowHandlerBuilder<String, List<String>> builder = Stream.WindowHandler.<String, List<String>> builder()
                .cacheSizeForLateData(5)
                .timeExtractor(String::length);
        final Stream.WindowHandler<String, List<String>> built = builder.build();
        builder.cacheSizeForLateData(7).delayForLateData(true);

        // later builder changes do not reach the built handler
        assertEquals(5, built.cacheSizeForLateData());
        assertFalse(built.delayForLateData());
        assertEquals(7, builder.build().cacheSizeForLateData());
        assertSame(null, built.onLateDataAction());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // merge(Collection<Stream>) failure handling (pinned, unchanged)
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testMergeCollection_closedInputClosesOnlyThePrecedingStreams() {
        final AtomicInteger[] closed = new AtomicInteger[6];
        final List<Stream<Integer>> streams = new ArrayList<>();

        for (int i = 0; i < 6; i++) {
            final AtomicInteger counter = new AtomicInteger();
            closed[i] = counter;
            streams.add(Stream.of(i).onClose(counter::incrementAndGet));
        }

        streams.get(3).close();
        assertEquals(1, closed[3].get());

        assertThrows(IllegalStateException.class, () -> Stream.merge(streams, DeepReview20261127G06Test::minFirst));

        assertEquals(1, closed[0].get());
        assertEquals(1, closed[1].get());
        assertEquals(1, closed[2].get());
        assertEquals(1, closed[3].get());
        assertEquals(0, closed[4].get());
        assertEquals(0, closed[5].get());

        assertEquals(Arrays.asList(4, 5), Stream.merge(streams.subList(4, 6), DeepReview20261127G06Test::minFirst).toList());
    }

    @Test
    public void testParallelZipSupplierIsDeferred() {
        final AtomicInteger pulled = new AtomicInteger();
        final Iterator<Integer> counting = new Iterator<>() {
            private int i = 0;

            @Override
            public boolean hasNext() {
                return i < 3;
            }

            @Override
            public Integer next() {
                pulled.incrementAndGet();
                return i++;
            }
        };

        final Supplier<Stream<Integer>> zipped = () -> Stream.parallelZip(counting, Arrays.asList(1, 2, 3).iterator(), (x, y) -> x + y, 3);
        final Stream<Integer> s = zipped.get();
        assertEquals(0, pulled.get());
        assertEquals(Arrays.asList(1, 3, 5), sorted(s.toList()));
        assertEquals(3, pulled.get());
    }
}
