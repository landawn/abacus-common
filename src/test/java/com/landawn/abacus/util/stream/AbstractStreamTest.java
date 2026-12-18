package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BinaryOperator;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.landawn.abacus.util.Duration;
import com.landawn.abacus.util.Joiner;
import com.landawn.abacus.util.MutableBoolean;
import com.landawn.abacus.util.ObjIterator;
import com.landawn.abacus.util.Pair;

/** AbstractStream general contracts. */
public class AbstractStreamTest extends AbstractStreamTestSupport {

    @Test
    public void testToDatasetChecksEmptyColumnNamesOnce() {
        @SuppressWarnings("unchecked")
        final List<String> columns = mock(List.class);
        when(columns.isEmpty()).thenReturn(true);
        final Runnable onClose = mock(Runnable.class);

        assertThrows(IllegalArgumentException.class, () -> Stream.of(1).onClose(onClose).toDataset(columns));
        verify(columns).isEmpty();
        verify(onClose).run();
    }

    @Test
    public void containsNoneDelegatesValidationAndCloseOnce() {
        @SuppressWarnings("unchecked")
        final List<Integer> candidates = mock(List.class);
        when(candidates.size()).thenReturn(1);
        when(candidates.get(0)).thenReturn(2);
        final Runnable onClose = mock(Runnable.class);

        assertFalse(Stream.of(1, 2).onClose(onClose).containsNone(candidates));
        verify(candidates).isEmpty();
        verify(onClose).run();
        assertTrue(Stream.of(1, 2).onClose(onClose).containsNone());
        verify(onClose, times(2)).run();
    }

    @Test
    public void testHasDuplicates() {
        stream = createStream(1, 2, 3, 2, 4);
        assertTrue(stream.containsDuplicates());

        stream = createStream(1, 2, 3, 4, 5);
        assertFalse(stream.containsDuplicates());
    }

    // iterator

    @Test
    public void test_iterator() {
        Iterator<Integer> it = Stream.of(1, 2, 3).iterator();
        assertTrue(it.hasNext());
        assertEquals(1, it.next());
        assertTrue(it.hasNext());
        assertEquals(2, it.next());
        assertTrue(it.hasNext());
        assertEquals(3, it.next());
        assertFalse(it.hasNext());
    }

    @Test
    public void testIterator() {
        List<Integer> input = Arrays.asList(1, 2, 3, 4, 5);
        Stream<Integer> stream = createStream(input);

        ObjIterator<Integer> iter = stream.iterator();
        List<Integer> result = new ArrayList<>();
        while (iter.hasNext()) {
            result.add(iter.next());
        }

        assertEquals(input, result);
    }

    @Test
    public void testIterator_HasNextAndNext() {
        Stream<Integer> s = Stream.of(10, 20, 30);
        java.util.Iterator<Integer> iter = s.iterator();
        assertTrue(iter.hasNext());
        assertEquals(10, iter.next().intValue());
        assertTrue(iter.hasNext());
        assertEquals(20, iter.next().intValue());
        assertEquals(30, iter.next().intValue());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testIterator_method() {
        stream = createStream(1, 2, 3);
        ObjIterator<Integer> iter = stream.iterator();
        assertTrue(iter.hasNext());
        assertEquals(1, iter.next().intValue());
        assertTrue(iter.hasNext());
        assertEquals(2, iter.next().intValue());
        assertTrue(iter.hasNext());
        assertEquals(3, iter.next().intValue());
        assertFalse(iter.hasNext());
    }

    // orderedPermutations

    @Test
    public void test_orderedPermutations() {
        List<List<Integer>> result = Stream.of(1, 3, 2).orderedPermutations().toList();
        List<List<Integer>> expected = List.of(List.of(1, 2, 3), List.of(1, 3, 2), List.of(2, 1, 3), List.of(2, 3, 1), List.of(3, 1, 2), List.of(3, 2, 1));
        assertEquals(expected, result);
    }

    @Test
    public void testOrderedPermutations() {
        stream = createStream(1, 2, 3);
        Stream<List<Integer>> result = stream.orderedPermutations();
        List<List<Integer>> lists = result.toList();
        assertEquals(6, lists.size());
    }

    @Test
    public void testOrderedPermutations_withComparator() {
        stream = createStream(3, 1, 2);
        List<List<Integer>> result = stream.orderedPermutations(Comparator.naturalOrder()).toList();
        assertTrue(result.size() > 0);
        assertEquals(Arrays.asList(1, 2, 3), result.get(0));
    }

    @Test
    public void testOrderedPermutationsWithComparator() {
        stream = createStream(3, 2, 1);
        Stream<List<Integer>> result = stream.orderedPermutations(Comparator.naturalOrder());
        List<List<Integer>> lists = result.toList();
        assertEquals(6, lists.size());
    }

    @Test
    public void test_pairWith() {
        List<Pair<Integer, String>> result = Stream.of(1, 2, 3).pairWith(String::valueOf).toList();
        assertEquals(Arrays.asList(Pair.of(1, "1"), Pair.of(2, "2"), Pair.of(3, "3")), result);
    }

    @Test
    public void testPairWith() {
        stream = createStream(1, 2, 3);
        Stream<Pair<Integer, String>> paired = stream.pairWith(i -> "val" + i);
        List<Pair<Integer, String>> result = paired.toList();
        assertEquals(3, result.size());
        assertEquals(Pair.of(1, "val1"), result.get(0));
    }

    @TempDir
    Path tempDir;

    public static class Row {
        private int id;
        private String name;

        public Row() {
        }

        public Row(final int id, final String name) {
            this.id = id;
            this.name = name;
        }

        public int getId() {
            return id;
        }

        public void setId(final int id) {
            this.id = id;
        }

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }
    }

    private static <T> ObjIteratorEx<T> iterEx(final Stream<T> s) {
        return (ObjIteratorEx<T>) s.iterator();
    }

    private static List<Integer> range(final int n) {
        final List<Integer> list = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            list.add(i);
        }
        return list;
    }

    @Test
    public void testFlattMapToEntryNullMapperResult() {
        final Map<Integer, String> m = Stream.of(1, 2, 3).flattMapToEntry(i -> i == 2 ? null : EntryStream.of(i, "v" + i)).toMap();
        assertEquals(2, m.size());
        assertEquals("v1", m.get(1));
        assertEquals("v3", m.get(3));
    }

    @Test
    public void testMapMultiLargeExpansionThenSmall() {
        final List<Integer> result = Stream.of(20000, 1, 0, 2).<Integer> mapMulti((n, consumer) -> {
            for (int i = 0; i < n; i++) {
                consumer.accept(i);
            }
        }).toList();
        assertEquals(20000 + 1 + 2, result.size());
        assertEquals(19999, result.get(19999));
        assertEquals(0, result.get(20000));
        assertEquals(1, result.get(result.size() - 1));
    }

    @Test
    public void testMapMultiPrimitiveEmptyOutputs() {
        assertEquals(Arrays.asList(1, 3, 3, 3), Stream.of(1, 0, 0, 3).mapMultiToInt((n, c) -> {
            for (int i = 0; i < n; i++) {
                c.accept(n);
            }
        }).boxed().toList());
        assertEquals(Arrays.asList(2L, 2L), Stream.of(0, 2, 0).mapMultiToLong((n, c) -> {
            for (int i = 0; i < n; i++) {
                c.accept(n);
            }
        }).boxed().toList());
        assertEquals(Arrays.asList(1.0), Stream.of(0, 0, 1).mapMultiToDouble((n, c) -> {
            for (int i = 0; i < n; i++) {
                c.accept(n);
            }
        }).boxed().toList());
    }

    @Test
    public void testSplitAtPositionAdvance() {
        ObjIteratorEx<Stream<Integer>> it = iterEx(Stream.of(1, 2, 3).map(i -> i).splitAt(5));
        assertEquals(Arrays.asList(1, 2, 3), it.next().toList());
        it.advance(1);
        assertFalse(it.hasNext());

        it = iterEx(Stream.of(1, 2, 3).map(i -> i).splitAt(1));
        it.advance(1);
        assertTrue(it.hasNext());
        assertEquals(Arrays.asList(2, 3), it.next().toList());
    }

    @Test
    public void testSplitAtPredicateInnerAndAdvance() {
        ObjIteratorEx<Stream<Integer>> it = iterEx(Stream.of(1, 2, 3, 4).map(i -> i).splitAt(i -> i == 3));
        assertEquals(Arrays.asList(1, 2), it.next().toList());
        final ObjIteratorEx<Integer> second = iterEx(it.next());
        assertEquals(3, second.next());
        assertEquals(4, second.next());
        assertThrows(NoSuchElementException.class, second::next);

        it = iterEx(Stream.of(1, 2, 3).map(i -> i).splitAt(i -> i == 9));
        it.advance(1);
        assertTrue(it.hasNext());
        assertEquals(0, it.next().count());

        it = iterEx(Stream.of(1, 2, 3).map(i -> i).splitAt(i -> i == 2));
        it.advance(2);
        assertFalse(it.hasNext());

        it = iterEx(Stream.of(1, 2, 3).map(i -> i).splitAt(i -> i == 2));
        it.next();
        it.advance(1);
        assertFalse(it.hasNext());
    }

    @Test
    void statefulStagesRejectReadsInsideAnUnfinishedSourceCall() {
        for (final String stage : List.of("debounce", "intersperse", "scan", "seeded", "included")) {
            for (final boolean probe : new boolean[] { false, true }) {
                final AtomicReference<Iterator<Integer>> alias = new AtomicReference<>();
                final Stream<Integer> source = Stream.of(new Iterator<Integer>() {
                    private boolean checked;
                    private boolean exhausted;
                    private int value = 1;

                    private void checkReentry() {
                        if (!checked) {
                            checked = true;
                            assertThrows(IllegalStateException.class, alias.get()::hasNext);
                            assertThrows(IllegalStateException.class, alias.get()::next);
                        }
                    }

                    @Override
                    public boolean hasNext() {
                        assertFalse(exhausted, "source probed after its end in " + stage);
                        if (probe) {
                            checkReentry();
                        }
                        exhausted = value > 3;
                        return !exhausted;
                    }

                    @Override
                    public Integer next() {
                        assertFalse(exhausted, "source read after its end in " + stage);
                        if (!probe) {
                            checkReentry();
                        }
                        return value++;
                    }
                });

                final Stream<Integer> result = switch (stage) {
                    case "debounce" -> source.debounce(Duration.ofMillis(Long.MAX_VALUE));
                    case "intersperse" -> source.intersperse(0);
                    case "scan" -> source.scan(Integer::sum);
                    case "seeded" -> source.scan(10, Integer::sum);
                    case "included" -> source.scan(10, true, Integer::sum);
                    default -> throw new AssertionError(stage);
                };
                try (result) {
                    final ObjIteratorEx<Integer> it = result.iteratorEx();
                    alias.set(it);
                    final List<Integer> expected = switch (stage) {
                        case "debounce" -> List.of(3);
                        case "intersperse" -> List.of(1, 0, 2, 0, 3);
                        case "scan" -> List.of(1, 3, 6);
                        case "seeded" -> List.of(11, 13, 16);
                        case "included" -> List.of(10, 11, 13, 16);
                        default -> throw new AssertionError(stage);
                    };
                    assertEquals(expected, it.toList());
                    assertFalse(it.hasNext());
                    assertThrows(NoSuchElementException.class, it::next);
                }
            }
        }
    }

    @Test
    void aFailedScanAccumulatorLeavesTheLastCompletedPrefixAvailable() {
        for (int mode = 0; mode < 3; mode++) {
            final AtomicReference<Iterator<Integer>> alias = new AtomicReference<>();
            final BinaryOperator<Integer> sum = (prefix, value) -> {
                if (value == 2) {
                    assertThrows(IllegalStateException.class, alias.get()::hasNext);
                    assertThrows(IllegalStateException.class, alias.get()::next);
                    throw new IllegalArgumentException("reject two");
                }
                return prefix + value;
            };
            final Stream<Integer> input = Stream.of(1, 2, 3);
            try (Stream<Integer> result = mode == 0 ? input.scan(sum) : input.scan(10, mode == 2, sum)) {
                final Iterator<Integer> it = result.iteratorEx();
                alias.set(it);
                if (mode == 2) {
                    assertEquals(10, it.next());
                }
                assertEquals(mode == 0 ? 1 : 11, it.next());
                assertThrows(IllegalArgumentException.class, it::next);
                assertEquals(mode == 0 ? 4 : 14, it.next());
                assertFalse(it.hasNext());
            }
        }
    }

    @Test
    void aFailedReadPreservesTheBurstOrDelimiterPositionForRetry() {
        for (final boolean debounce : new boolean[] { false, true }) {
            final Stream<Integer> source = Stream.of(new Iterator<Integer>() {
                private int index;
                private boolean failed;

                @Override
                public boolean hasNext() {
                    return index < 3;
                }

                @Override
                public Integer next() {
                    if (index == 1 && !failed) {
                        failed = true;
                        throw new IllegalArgumentException("retry");
                    }
                    return ++index == 3 ? null : index;
                }
            });
            try (Stream<Integer> result = debounce ? source.debounce(Duration.ofMillis(Long.MAX_VALUE)) : source.intersperse(0)) {
                final ObjIteratorEx<Integer> it = result.iteratorEx();
                if (!debounce) {
                    assertEquals(1, it.next());
                    assertEquals(0, it.next());
                }
                assertThrows(IllegalArgumentException.class, it::next);
                assertEquals(debounce ? java.util.Collections.singletonList(null) : Arrays.asList(2, 0, null), it.toList());
                assertThrows(NoSuchElementException.class, it::next);
            }
        }
    }

    @Test
    public void testIntersperseNextExhausted() {
        final ObjIteratorEx<Integer> it = iterEx(Stream.of(1).map(i -> i).intersperse(0));
        assertEquals(1, it.next());
        assertThrows(NoSuchElementException.class, it::next);
    }

    @Test
    public void testForEachUntilParallel() {
        final List<Integer> seen = new ArrayList<>();
        Stream.of(1, 2, 3, 4, 5).parallel(2).forEachUntil((Integer t, MutableBoolean flag) -> {
            synchronized (seen) {
                seen.add(t);
            }
        });
        assertEquals(5, seen.size());
    }

    @Test
    public void testForEachUntilActionThrows() {
        assertThrows(IllegalStateException.class, () -> Stream.of(1, 2, 3).map(i -> i).forEachUntil(MutableBoolean.of(false), t -> {
            if (t == 2) {
                throw new IllegalStateException("boom");
            }
        }));
    }

    @Test
    public void testGroupByNextWithoutHasNext() {
        final ObjIteratorEx<Map.Entry<Integer, List<Integer>>> it = iterEx(
                Stream.of(1, 2, 3, 4).map(i -> i).groupBy(i -> i % 2, i -> i, Collectors.toList(), LinkedHashMap::new));
        final Map.Entry<Integer, List<Integer>> first = it.next();
        assertEquals(1, first.getKey());
        assertEquals(Arrays.asList(1, 3), first.getValue());
    }

    @Test
    public void testMinAllMaxAll() {
        assertEquals(Arrays.asList(1, 1), Stream.of(1, 1, 2).sorted().minAll(Comparator2()));
        assertEquals(Arrays.asList(1, 1), Stream.of(1, 1).sorted().minAll(Comparator2()));
        assertEquals(Arrays.asList(3, 3), Stream.of(Arrays.asList(3, 1, 3, 2).iterator()).parallel(2).maxAll(Comparator2()));
        assertTrue(Stream.<Integer> empty().map(i -> i).maxAll(Comparator2()).isEmpty());
        assertThrows(IllegalStateException.class, () -> Stream.of(1, 2).map(AbstractStreamTest::fail2).minAll(Comparator2()));
    }

    private static java.util.Comparator<Integer> Comparator2() {
        return java.util.Comparator.naturalOrder();
    }

    private static Integer fail2(final Integer i) {
        if (i == 2) {
            throw new IllegalStateException("fail at 2");
        }
        return i;
    }

    @Test
    public void testContainsFamily() {
        assertTrue(Stream.of(1, 2, 3).containsAll(2, 2));
        assertTrue(Stream.of(1, 2, 3).containsAll(new java.util.HashSet<>(Arrays.asList(3))));
        assertFalse(Stream.of(1, 2, 3).containsAny());
        assertTrue(Stream.of(1, 2, 3).containsAny(3, 3));
        assertTrue(Stream.of(1, 2, 3).containsAny(9, 3));
        assertFalse(Stream.of(1, 2, 3).containsAny(8, 9));
        assertTrue(Stream.of(1, 2, 3).containsNone());
        assertTrue(Stream.of(1, 2, 3).containsNone(new ArrayList<Integer>()));

        assertThrows(IllegalStateException.class, () -> Stream.of(1, 2).map(AbstractStreamTest::fail2).containsAll(5, 6, 7));
        assertThrows(IllegalStateException.class, () -> Stream.of(1, 2).map(AbstractStreamTest::fail2).containsAll(Arrays.asList(5, 6)));
        assertThrows(IllegalStateException.class, () -> Stream.of(1, 2).map(AbstractStreamTest::fail2).containsAny(5, 6, 7));
        assertThrows(IllegalStateException.class, () -> Stream.of(1, 2).map(AbstractStreamTest::fail2).containsAny(Arrays.asList(5, 6)));
        assertThrows(IllegalStateException.class, () -> Stream.of(1, 2).map(AbstractStreamTest::fail2).containsNone(5, 6, 7));
        assertThrows(IllegalStateException.class, () -> Stream.of(1, 2).map(AbstractStreamTest::fail2).containsNone(Arrays.asList(5, 6)));
    }

    @Test
    public void testDebounceAndSkipRangeNextExhausted() {
        final ObjIteratorEx<Integer> d = iterEx(Stream.<Integer> empty().map(i -> i).debounce(Duration.ofSeconds(10)));
        assertThrows(NoSuchElementException.class, d::next);

        final ObjIteratorEx<Integer> s = iterEx(Stream.of(1, 2, 3).map(i -> i).skipRange(0, 3));
        assertThrows(NoSuchElementException.class, s::next);
    }

    @Test
    public void testPercentilesFailureAndParallelSort() {
        assertThrows(IllegalStateException.class, () -> Stream.of(1, 2).map(AbstractStreamTest::fail2).percentiles(Comparator2()));
        final List<Integer> data = range(50);
        java.util.Collections.reverse(data);
        assertTrue(Stream.of(data).parallel(2).percentiles(Comparator2()).isPresent());
    }

    @Test
    public void testCombinationsNextAndAdvance() {
        final ObjIteratorEx<List<Integer>> it = iterEx(Stream.of(1, 2, 3).combinations(2));
        assertEquals(Arrays.asList(1, 2), it.next());
        assertEquals(Arrays.asList(1, 3), it.next());
        assertEquals(Arrays.asList(2, 3), it.next());
        assertThrows(NoSuchElementException.class, it::next);

        assertEquals(4, iterEx(Stream.of(1, 2).map(i -> i).combinations(2, true)).count());
        final ObjIteratorEx<List<Integer>> r0 = iterEx(Stream.of(1, 2).map(i -> i).combinations(2, true));
        assertEquals(Arrays.asList(1, 1), r0.next());

        final ObjIteratorEx<List<Integer>> r = iterEx(Stream.of(1, 2).map(i -> i).combinations(2, true));
        r.advance(0);
        r.advance(1);
        assertTrue(r.hasNext());
        r.advance(100);
        assertFalse(r.hasNext());
        assertThrows(NoSuchElementException.class, r::next);
    }

    @Test
    public void testCartesianProductNextAndAdvance() {
        final ObjIteratorEx<List<Integer>> it = iterEx(Stream.of(1, 2).map(i -> i).cartesianProduct(Arrays.asList(Arrays.asList(3, 4))));
        it.advance(0);
        it.advance(1);
        assertEquals(Arrays.asList(1, 4), it.next());
        it.advance(100);
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::next);
    }

    @Test
    public void testJoinToAndContainsDuplicatesFailure() {
        assertThrows(IllegalStateException.class, () -> Stream.of(1, 2).map(AbstractStreamTest::fail2).joinTo(Joiner.with(",")));
        assertThrows(IllegalStateException.class, () -> Stream.of(1, 2).map(AbstractStreamTest::fail2).containsDuplicates());
    }

    @Test
    public void testCycled() {
        final ObjIteratorEx<Integer> e = iterEx(Stream.<Integer> empty().map(i -> i).cycled());
        assertThrows(NoSuchElementException.class, e::next);

        assertEquals(0, Stream.of(1, 2).map(i -> i).cycled(0).count());
        assertEquals(Arrays.asList(1, 2), Stream.of(1, 2).map(i -> i).cycled(1).toList());

        final ObjIteratorEx<Integer> c = iterEx(Stream.of(1).map(i -> i).cycled(2));
        assertEquals(1, c.next());
        assertEquals(1, c.next());
        assertFalse(c.hasNext());
        assertFalse(c.hasNext());
    }

    @Test
    public void testRollupIteratorPaths() {
        ObjIteratorEx<List<Integer>> it = iterEx(Stream.of(1, 2).map(i -> i).rollup());
        assertEquals(Arrays.asList(), it.next());
        assertEquals(Arrays.asList(1), it.next());
        assertEquals(Arrays.asList(1, 2), it.next());
        assertThrows(NoSuchElementException.class, it::next);

        it = iterEx(Stream.of(1, 2).map(i -> i).rollup());
        assertEquals(3, it.count());

        it = iterEx(Stream.of(1, 2).map(i -> i).rollup());
        it.advance(0);
        it.advance(2);
        assertEquals(Arrays.asList(1, 2), it.next());
        it.advance(5);
        assertFalse(it.hasNext());
    }

    @Test
    public void testBufferedHugeBound() {
        assertEquals(Arrays.asList(1, 2, 3), Stream.of(1, 2, 3).buffered(Integer.MAX_VALUE).toList());
    }

    @Test
    public void testOnEachSaveFileNextWithoutHasNext() throws Exception {
        final File f1 = tempDir.resolve("a.txt").toFile();
        try (Stream<Integer> s = Stream.of(1, 2).onEachSave(String::valueOf, f1)) {
            final ObjIteratorEx<Integer> it = iterEx(s);
            assertEquals(1, it.next());
            assertEquals(2, it.next());
        }
        assertEquals("1\n2\n", new String(Files.readAllBytes(f1.toPath()), StandardCharsets.UTF_8));

        final File f2 = tempDir.resolve("b.txt").toFile();
        try (Stream<Integer> s = Stream.of(7).onEachSave((t, w) -> w.write("x" + t), f2)) {
            final ObjIteratorEx<Integer> it = iterEx(s);
            assertEquals(7, it.next());
        }
        assertTrue(new String(Files.readAllBytes(f2.toPath()), StandardCharsets.UTF_8).startsWith("x7"));
    }

    @Test
    public void testOnEachSaveJdbc() throws Exception {
        final PreparedStatement stmt = mock(PreparedStatement.class);
        when(stmt.executeBatch()).thenReturn(new int[0]);
        assertEquals(2, Stream.of(1, 2).onEachSave(stmt, 1, 0, (t, ps) -> ps.setInt(1, t)).count());
        verify(stmt, times(2)).execute();
        assertEquals(2, Stream.of(1, 2).onEachSave(stmt, 2, 1, (t, ps) -> ps.setInt(1, t)).count());
        verify(stmt, atLeastOnce()).executeBatch();

        final Connection conn = mock(Connection.class);
        final PreparedStatement stmt2 = mock(PreparedStatement.class);
        when(conn.prepareStatement(anyString())).thenReturn(stmt2);
        when(stmt2.executeBatch()).thenReturn(new int[0]);
        assertEquals(2, Stream.of(1, 2).onEachSave(conn, "insert", 2, 1, (t, ps) -> ps.setInt(1, t)).count());
        assertEquals(1, Stream.of(1).onEachSave(conn, "insert", 1, 0, (t, ps) -> ps.setInt(1, t)).count());
        verify(stmt2, times(1)).execute();

        final DataSource ds = mock(DataSource.class);
        final Connection conn3 = mock(Connection.class);
        final PreparedStatement stmt3 = mock(PreparedStatement.class);
        when(ds.getConnection()).thenReturn(conn3);
        when(conn3.prepareStatement(anyString())).thenReturn(stmt3);
        when(stmt3.executeBatch()).thenReturn(new int[0]);
        assertEquals(2, Stream.of(1, 2).onEachSave(ds, "insert", 2, 1, (t, ps) -> ps.setInt(1, t)).count());
        assertEquals(1, Stream.of(1).onEachSave(ds, "insert", 1, 0, (t, ps) -> ps.setInt(1, t)).count());
        verify(stmt3, times(1)).execute();
        // never traversed: the lazily prepared statement is not created
        Stream.of(1).onEachSave(ds, "insert", 1, 0, (t, ps) -> ps.setInt(1, t)).close();
    }

    @Test
    public void testPersistJdbcBatchInterval() throws Exception {
        final PreparedStatement stmt = mock(PreparedStatement.class);
        when(stmt.executeBatch()).thenReturn(new int[0]);
        assertEquals(2, Stream.of(1, 2).persist(stmt, 2, 1, (t, ps) -> ps.setInt(1, t)));
        assertEquals(2, Stream.of(1, 2).persist(stmt, 1, 0, (t, ps) -> ps.setInt(1, t)));
        verify(stmt, times(2)).execute();
    }

    @Test
    public void testPersistLargeBatchesFlush() throws Exception {
        final List<Integer> data = range(1000);

        StringWriter sw = new StringWriter();
        assertEquals(1000, Stream.of(data).persist("H", "T", String::valueOf, sw));
        assertTrue(sw.toString().startsWith("H"));
        assertTrue(sw.toString().contains("999"));

        sw = new StringWriter();
        assertEquals(1000, Stream.of(data).persist("H", "T", (t, w) -> w.write(String.valueOf(t)), sw));
        assertTrue(sw.toString().contains("999"));

        final File f = tempDir.resolve("p.txt").toFile();
        assertEquals(2, Stream.of(1, 2).persist((t, w) -> w.write("v" + t), f));
        assertTrue(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).contains("v2"));

        sw = new StringWriter();
        assertEquals(1000, Stream.of(data).persistToJson(sw));
        assertTrue(sw.toString().startsWith("["));
    }

    @Test
    public void testPersistToCsvLargeAndHeaders() throws Exception {
        final List<Row> beans = new ArrayList<>();
        final List<Map<String, Object>> maps = new ArrayList<>();
        final List<List<Object>> lists = new ArrayList<>();
        final List<Object[]> arrays = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            beans.add(new Row(i, "n" + i));
            final Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", i);
            maps.add(m);
            lists.add(Arrays.asList(i, "x"));
            arrays.add(new Object[] { i, "y" });
        }

        StringWriter sw = new StringWriter();
        assertEquals(1000, Stream.of(beans).persistToCsv(sw));
        assertTrue(sw.toString().contains("n999"));

        sw = new StringWriter();
        assertEquals(1000, Stream.of(maps).persistToCsv(sw));
        assertTrue(sw.toString().contains("999"));

        sw = new StringWriter();
        assertEquals(1000, Stream.of(lists).persistToCsv(Arrays.asList("a", "b"), sw));
        assertTrue(sw.toString().contains("999"));

        sw = new StringWriter();
        assertEquals(1000, Stream.of(arrays).persistToCsv(Arrays.asList("a", "b"), sw));
        assertTrue(sw.toString().contains("999"));

        sw = new StringWriter();
        assertEquals(0, Stream.<Object[]> empty().persistToCsv(Arrays.asList("a", "b"), sw));
        assertEquals("\"a\",\"b\"", sw.toString().trim());
    }

    @Test
    public void testPersistToCsvAndJsonFailures() {
        final ByteArrayOutputStream os = new ByteArrayOutputStream();
        assertThrows(IllegalArgumentException.class, () -> Stream.of(1, 2).persistToCsv(os));
        assertThrows(IllegalStateException.class, () -> Stream.of(1, 2).map(AbstractStreamTest::fail2).persistToJson(new StringWriter()));
    }

    @Test
    public void testParallelJoins() {
        final List<Integer> right = Arrays.asList(2, 3, 4);

        assertEquals(4, Stream.of(1, 2, 3).parallel(2).fullJoin(right, i -> i, i -> i, Pair::of).count());
        assertEquals(4, Stream.of(1, 2, 3).parallel(2).fullJoin(right, (a, b) -> a.equals(b), Pair::of).count());
        assertEquals(3, Stream.of(1, 2, 3).parallel(2).rightJoin(right, i -> i, i -> i, Pair::of).count());
        assertEquals(3, Stream.of(1, 2, 3).parallel(2).rightJoin(Stream.of(right), i -> i, i -> i, Pair::of).count());
        assertEquals(3, Stream.of(1, 2, 3).parallel(2).rightJoin(right, (a, b) -> a.equals(b), Pair::of).count());
    }

    @Test
    public void testParallelGroupJoins() {
        final List<Integer> right = Arrays.asList(2, 2, 3);

        List<Pair<Integer, Integer>> r = Stream.of(1, 2, 3)
                .parallel(2)
                .groupJoin(right, i -> i, i -> i, (a, b) -> a + b, Pair::of)
                .sorted(java.util.Comparator.comparing(Pair::left))
                .toList();
        assertEquals(Integer.valueOf(4), r.get(1).right());

        r = Stream.of(1, 2, 3)
                .parallel(2)
                .groupJoin(Stream.of(right), i -> i, i -> i, (a, b) -> a + b, Pair::of)
                .sorted(java.util.Comparator.comparing(Pair::left))
                .toList();
        assertEquals(Integer.valueOf(3), r.get(2).right());

        final List<Pair<Integer, Long>> c = Stream.of(1, 2, 3)
                .parallel(2)
                .groupJoin(right, i -> i, i -> i, Collectors.counting(), Pair::of)
                .sorted(java.util.Comparator.comparing(Pair::left))
                .toList();
        assertEquals(Long.valueOf(2), c.get(1).right());
    }

    @Test
    public void testJoinByRange() {
        final List<Pair<Integer, List<Integer>>> r = Stream.of(1, 2)
                .map(i -> i)
                .joinByRange(Arrays.<Integer> asList().iterator(), (a, b) -> true, Collectors.toList(), Pair::of)
                .toList();
        assertEquals(2, r.size());
        assertTrue(r.get(0).right().isEmpty());

        final List<Pair<Integer, List<Integer>>> p = Stream.of(1, 2)
                .parallel(2)
                .joinByRange(Arrays.asList(1, 1, 2).iterator(), (a, b) -> a.equals(b), Collectors.toList(), Pair::of)
                .sorted(java.util.Comparator.comparing(Pair::left))
                .toList();
        assertEquals(Arrays.asList(1, 1), p.get(0).right());

        final List<Pair<Integer, List<Integer>>> u = Stream.of(1, 2)
                .map(i -> i)
                .joinByRange(Arrays.<Integer> asList().iterator(), (a, b) -> true, Collectors.toList(), Pair::of,
                        iter -> Stream.<Pair<Integer, List<Integer>>> empty())
                .toList();
        assertEquals(2, u.size());

        final List<Object> q = Stream.of(1, 2)
                .parallel(2)
                .joinByRange(Arrays.asList(1, 5).iterator(), (a, b) -> a.equals(b), Collectors.toList(), (a, l) -> (Object) Pair.of(a, l),
                        iter -> Stream.of(iter).map(x -> (Object) ("u" + x)))
                .toList();
        assertTrue(q.contains("u5"));
        assertEquals(3, q.size());
    }

    private static final class FailingWriter extends java.io.Writer {
        @Override
        public void write(final char[] cbuf, final int off, final int len) throws java.io.IOException {
            throw new java.io.IOException("write failed");
        }

        @Override
        public void flush() throws java.io.IOException {
            throw new java.io.IOException("flush failed");
        }

        @Override
        public void close() {
        }
    }

    private static final class FailingOutputStream extends java.io.OutputStream {
        @Override
        public void write(final int b) throws java.io.IOException {
            throw new java.io.IOException("write failed");
        }

        @Override
        public void write(final byte[] b, final int off, final int len) throws java.io.IOException {
            throw new java.io.IOException("write failed");
        }
    }

    private static String longLine() {
        final StringBuilder sb = new StringBuilder(100000);
        for (int i = 0; i < 100000; i++) {
            sb.append('a');
        }
        return sb.toString();
    }

    @Test
    public void testOnEachSaveWriterFailures() {
        final String big = longLine();
        assertThrows(RuntimeException.class, () -> Stream.of(big).onEachSave(t -> t, new FailingWriter()).count());
        assertThrows(RuntimeException.class, () -> Stream.of("x").onEachSave(t -> t, new FailingWriter()).count());
        assertThrows(RuntimeException.class, () -> Stream.of(big).onEachSave((t, w) -> w.write(t), new FailingWriter()).count());
        assertThrows(RuntimeException.class, () -> Stream.of("x").onEachSave((t, w) -> w.write(t), new FailingWriter()).count());
        assertThrows(RuntimeException.class, () -> Stream.of(big).onEachSave(t -> t, new FailingOutputStream()).count());
        assertThrows(RuntimeException.class, () -> Stream.of("x").onEachSave(t -> t, new FailingOutputStream()).count());
    }

    @Test
    public void testOnEachSaveJdbcFailures() throws Exception {
        final java.sql.SQLException fail = new java.sql.SQLException("bad");

        final PreparedStatement stmt = mock(PreparedStatement.class);
        when(stmt.executeBatch()).thenThrow(fail);
        when(stmt.execute()).thenThrow(fail);
        assertThrows(RuntimeException.class, () -> Stream.of(1).onEachSave(stmt, 1, 0, (t, ps) -> ps.setInt(1, t)).count());
        assertThrows(RuntimeException.class, () -> Stream.of(1).onEachSave(stmt, 2, 0, (t, ps) -> ps.setInt(1, t)).count());

        final Connection conn = mock(Connection.class);
        when(conn.prepareStatement(anyString())).thenReturn(stmt);
        assertThrows(RuntimeException.class, () -> Stream.of(1).onEachSave(conn, "insert", 2, 0, (t, ps) -> ps.setInt(1, t)).count());

        final DataSource ds = mock(DataSource.class);
        final Connection conn3 = mock(Connection.class);
        when(ds.getConnection()).thenReturn(conn3);
        when(conn3.prepareStatement(anyString())).thenReturn(stmt);
        assertThrows(RuntimeException.class, () -> Stream.of(1).onEachSave(ds, "insert", 2, 0, (t, ps) -> ps.setInt(1, t)).count());
    }

    public static class ExtendedTestBean extends TestBean {
        private String extra;

        public ExtendedTestBean() {
        }

        public ExtendedTestBean(final String name, final int age, final String extra) {
            super(name, age);
            this.extra = extra;
        }

        public String getExtra() {
            return extra;
        }

        public void setExtra(final String extra) {
            this.extra = extra;
        }
    }

    @Test
    public void testCombinationsWithRepeatDefersCloseUntilReturnedStreamCloses() {
        final java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean();
        final Stream<String> source = Stream.of("a", "b").onClose(() -> closed.set(true));
        final Stream<List<String>> combs = source.combinations(2, true);

        assertFalse(closed.get());

        final ObjIterator<List<String>> iter = combs.iterator();
        assertTrue(iter.hasNext());
        // Source close handlers must NOT have run yet during lazy init() on first traversal.
        assertFalse(closed.get());
        assertEquals(Arrays.asList("a", "a"), iter.next());
        assertFalse(closed.get());

        combs.close();
        assertTrue(closed.get());

        // Parallel source keeps encounter order and closes on terminal completion.
        final java.util.concurrent.atomic.AtomicBoolean parallelClosed = new java.util.concurrent.atomic.AtomicBoolean();
        final List<List<String>> parallelCombs = Stream.of("x", "y").parallel(2).onClose(() -> parallelClosed.set(true)).combinations(2, true).toList();
        assertEquals(Arrays.asList(Arrays.asList("x", "x"), Arrays.asList("x", "y"), Arrays.asList("y", "x"), Arrays.asList("y", "y")), parallelCombs);
        assertTrue(parallelClosed.get());

        // Source failure during materialization closes source stream and preserves primary exception.
        final RuntimeException boom = new RuntimeException("source boom");
        final java.util.concurrent.atomic.AtomicBoolean failClosed = new java.util.concurrent.atomic.AtomicBoolean();
        final Stream<String> failing = Stream.of(new Iterator<String>() {
            @Override
            public boolean hasNext() {
                throw boom;
            }

            @Override
            public String next() {
                throw new NoSuchElementException();
            }
        }).onClose(() -> failClosed.set(true));
        final Stream<List<String>> failingCombs = failing.combinations(2, true);
        org.junit.jupiter.api.Assertions.assertSame(boom, assertThrows(RuntimeException.class, () -> failingCombs.iterator().hasNext()));
        assertTrue(failClosed.get());
    }

    @Test
    public void testCycledAndCycledRoundsRetryAfterClosedAndFinalRoundProtocol() throws Exception {
        // cycled(): if source is closed before first traversal, retries must keep throwing IllegalStateException (never NPE).
        final Stream<Integer> src1 = Stream.of(Arrays.asList(1, 2).iterator());
        final ObjIterator<Integer> cycledIter = src1.cycled().iterator();
        src1.close();
        assertThrows(IllegalStateException.class, cycledIter::hasNext);
        assertThrows(IllegalStateException.class, cycledIter::hasNext);
        assertThrows(IllegalStateException.class, cycledIter::next);

        // cycled(rounds): same retry safety when source is closed before first traversal.
        final Stream<Integer> src2 = Stream.of(Arrays.asList(1, 2).iterator());
        final ObjIterator<Integer> cycledRoundsIter = src2.cycled(3).iterator();
        src2.close();
        assertThrows(IllegalStateException.class, cycledRoundsIter::hasNext);
        assertThrows(IllegalStateException.class, cycledRoundsIter::hasNext);
        assertThrows(IllegalStateException.class, cycledRoundsIter::next);

        // cycled(rounds): the final element of the last round ends the iteration (without needing another hasNext()).
        final ObjIterator<String> iter = Stream.of(Arrays.asList("a", "b").iterator()).cycled(2).iterator();
        assertEquals("a", iter.next());
        assertEquals("b", iter.next());
        assertEquals("a", iter.next());
        assertEquals("b", iter.next());
        assertFalse(iter.hasNext());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);

        // Empty iterator-backed stream: every round is empty.
        final ObjIterator<String> emptyIter = Stream.of(java.util.Collections.<String> emptyIterator()).cycled(3).iterator();
        assertFalse(emptyIter.hasNext());
        assertFalse(emptyIter.hasNext());
        assertThrows(NoSuchElementException.class, emptyIter::next);
    }

    @Test
    public void testPersistToCsvNullHeaderOnBeanRowsThrowsIAE() throws Exception {
        final java.util.concurrent.atomic.AtomicBoolean closed1 = new java.util.concurrent.atomic.AtomicBoolean();
        final Stream<TestBean> s1 = Stream.of(new TestBean("alice", 30)).onClose(() -> closed1.set(true));
        assertThrows(IllegalArgumentException.class, () -> s1.persistToCsv(Arrays.asList("name", null), new StringWriter()));
        assertTrue(closed1.get());
        assertTrue(s1.isClosed());

        final java.util.concurrent.atomic.AtomicBoolean closed2 = new java.util.concurrent.atomic.AtomicBoolean();
        final Stream<TestBean> s2 = Stream.of(new TestBean("alice", 30)).onClose(() -> closed2.set(true));
        assertThrows(IllegalArgumentException.class, () -> s2.persistToCsv(java.util.Collections.singletonList((String) null), new StringWriter()));
        assertTrue(closed2.get());
        assertTrue(s2.isClosed());

        // Heterogeneous bean rows where a subsequent row class lacks a header property.
        final java.util.concurrent.atomic.AtomicBoolean closed3 = new java.util.concurrent.atomic.AtomicBoolean();
        final Stream<TestBean> s3 = Stream.of(new ExtendedTestBean("alice", 30, "vip"), new TestBean("bob", 25)).onClose(() -> closed3.set(true));
        assertThrows(IllegalArgumentException.class, () -> s3.persistToCsv(Arrays.asList("name", "extra"), new StringWriter()));
        assertTrue(closed3.get());
        assertTrue(s3.isClosed());

        // Direct guard verification on getCsvBeanRowPropInfos with a null header element.
        final java.lang.reflect.Method method = AbstractStream.class.getDeclaredMethod("getCsvBeanRowPropInfos", Class.class, List.class, Class.class,
                long.class);
        method.setAccessible(true);
        final java.lang.reflect.InvocationTargetException ite = assertThrows(java.lang.reflect.InvocationTargetException.class,
                () -> method.invoke(null, ExtendedTestBean.class, Arrays.asList("name", null), TestBean.class, 2L));
        assertTrue(ite.getCause() instanceof IllegalArgumentException);
    }

    @Test
    public void testFailingCollectionClosesThisStream() {
        final RuntimeException boom = new RuntimeException("collection boom");
        final java.util.Collection<Integer> failingCol = new java.util.AbstractCollection<>() {
            @Override
            public Iterator<Integer> iterator() {
                throw boom;
            }

            @Override
            public int size() {
                return 1;
            }
        };

        final java.util.concurrent.atomic.AtomicBoolean c1 = new java.util.concurrent.atomic.AtomicBoolean();
        final Stream<Integer> s1 = Stream.of(1, 2).onClose(() -> c1.set(true));
        org.junit.jupiter.api.Assertions.assertSame(boom,
                assertThrows(RuntimeException.class, () -> s1.mergeWith(failingCol, (a, b) -> com.landawn.abacus.util.MergeResult.TAKE_FIRST)));
        assertTrue(c1.get());
        assertTrue(s1.isClosed());

        final java.util.concurrent.atomic.AtomicBoolean c2 = new java.util.concurrent.atomic.AtomicBoolean();
        final Stream<Integer> s2 = Stream.of(1, 2).onClose(() -> c2.set(true));
        org.junit.jupiter.api.Assertions.assertSame(boom, assertThrows(RuntimeException.class, () -> s2.zipWith(failingCol, Integer::sum)));
        assertTrue(c2.get());
        assertTrue(s2.isClosed());

        final java.util.concurrent.atomic.AtomicBoolean c3 = new java.util.concurrent.atomic.AtomicBoolean();
        final Stream<Integer> s3 = Stream.of(1, 2).onClose(() -> c3.set(true));
        org.junit.jupiter.api.Assertions.assertSame(boom, assertThrows(RuntimeException.class, () -> s3.zipWith(failingCol, 0, 0, Integer::sum)));
        assertTrue(c3.get());
        assertTrue(s3.isClosed());

        final java.util.concurrent.atomic.AtomicBoolean c4 = new java.util.concurrent.atomic.AtomicBoolean();
        final Stream<Integer> s4 = Stream.of(1, 2).onClose(() -> c4.set(true));
        org.junit.jupiter.api.Assertions.assertSame(boom,
                assertThrows(RuntimeException.class, () -> s4.zipWith(Arrays.asList(3, 4), failingCol, (a, b, c) -> a + b + c)));
        assertTrue(c4.get());
        assertTrue(s4.isClosed());

        final java.util.concurrent.atomic.AtomicBoolean c5 = new java.util.concurrent.atomic.AtomicBoolean();
        final Stream<Integer> s5 = Stream.of(1, 2).onClose(() -> c5.set(true));
        org.junit.jupiter.api.Assertions.assertSame(boom,
                assertThrows(RuntimeException.class, () -> s5.zipWith(Arrays.asList(3, 4), failingCol, 0, 0, 0, (a, b, c) -> a + b + c)));
        assertTrue(c5.get());
        assertTrue(s5.isClosed());

        final java.util.concurrent.atomic.AtomicBoolean c6 = new java.util.concurrent.atomic.AtomicBoolean();
        final Stream<Integer> s6 = Stream.of(1, 2).onClose(() -> c6.set(true));
        org.junit.jupiter.api.Assertions.assertSame(boom, assertThrows(RuntimeException.class, () -> s6.intersection(failingCol)));
        assertTrue(c6.get());
        assertTrue(s6.isClosed());

        final java.util.concurrent.atomic.AtomicBoolean c7 = new java.util.concurrent.atomic.AtomicBoolean();
        final Stream<Integer> s7 = Stream.of(1, 2).onClose(() -> c7.set(true));
        org.junit.jupiter.api.Assertions.assertSame(boom, assertThrows(RuntimeException.class, () -> s7.intersection(x -> x, failingCol)));
        assertTrue(c7.get());
        assertTrue(s7.isClosed());

        final java.util.concurrent.atomic.AtomicBoolean c8 = new java.util.concurrent.atomic.AtomicBoolean();
        final Stream<Integer> s8 = Stream.of(1, 2).onClose(() -> c8.set(true));
        org.junit.jupiter.api.Assertions.assertSame(boom, assertThrows(RuntimeException.class, () -> s8.difference(failingCol)));
        assertTrue(c8.get());
        assertTrue(s8.isClosed());

        final java.util.concurrent.atomic.AtomicBoolean c9 = new java.util.concurrent.atomic.AtomicBoolean();
        final Stream<Integer> s9 = Stream.of(1, 2).onClose(() -> c9.set(true));
        org.junit.jupiter.api.Assertions.assertSame(boom, assertThrows(RuntimeException.class, () -> s9.difference(x -> x, failingCol)));
        assertTrue(c9.get());
        assertTrue(s9.isClosed());

        final java.util.concurrent.atomic.AtomicBoolean c10 = new java.util.concurrent.atomic.AtomicBoolean();
        final Stream<Integer> s10 = Stream.of(1, 2).onClose(() -> c10.set(true));
        org.junit.jupiter.api.Assertions.assertSame(boom, assertThrows(RuntimeException.class, () -> s10.symmetricDifference(failingCol)));
        assertTrue(c10.get());
        assertTrue(s10.isClosed());

        final java.util.Collection<java.util.Collection<Integer>> failingNested = new java.util.AbstractCollection<>() {
            @Override
            public Iterator<java.util.Collection<Integer>> iterator() {
                throw boom;
            }

            @Override
            public int size() {
                return 1;
            }
        };
        final java.util.concurrent.atomic.AtomicBoolean c11 = new java.util.concurrent.atomic.AtomicBoolean();
        final Stream<Integer> s11 = Stream.of(1, 2).onClose(() -> c11.set(true));
        org.junit.jupiter.api.Assertions.assertSame(boom, assertThrows(RuntimeException.class, () -> s11.cartesianProduct(failingNested)));
        assertTrue(c11.get());
        assertTrue(s11.isClosed());
    }

    @Test
    public void testGroupingAndGroupJoinNullableContainerAndIdentityFinish() {
        // Collector whose supplier returns a null container. As in r144 (and JDK groupingBy) a null container is never
        // cached, so the supplier is invoked again for every element of its key (and once per empty fallback).
        final java.util.concurrent.atomic.AtomicInteger nullSupplierCalls = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.stream.Collector<String, Object, String> nullableCollector = java.util.stream.Collector.of(() -> {
            nullSupplierCalls.incrementAndGet();
            return null;
        }, (acc, v) -> {
            org.junit.jupiter.api.Assertions.assertNull(acc);
        }, (a, b) -> a, acc -> "finished");

        // IDENTITY_FINISH collector whose finisher() must never be invoked.
        final java.util.stream.Collector<String, List<String>, List<String>> identityCollector = new java.util.stream.Collector<>() {
            @Override
            public java.util.function.Supplier<List<String>> supplier() {
                return ArrayList::new;
            }

            @Override
            public java.util.function.BiConsumer<List<String>, String> accumulator() {
                return List::add;
            }

            @Override
            public java.util.function.BinaryOperator<List<String>> combiner() {
                return (a, b) -> {
                    a.addAll(b);
                    return a;
                };
            }

            @Override
            public java.util.function.Function<List<String>, List<String>> finisher() {
                throw new AssertionError("IDENTITY_FINISH collector must not invoke finisher()");
            }

            @Override
            public java.util.Set<Characteristics> characteristics() {
                return java.util.EnumSet.of(Characteristics.IDENTITY_FINISH);
            }
        };

        // groupTo
        nullSupplierCalls.set(0);
        final Map<String, String> groupedNull = Stream.of("a1", "a2", "a3").groupTo(s -> s.substring(0, 1), s -> s, nullableCollector, java.util.HashMap::new);
        assertEquals("finished", groupedNull.get("a"));
        assertEquals(3, nullSupplierCalls.get());

        final Map<String, List<String>> groupedId = Stream.of("a1", "a2").groupTo(s -> s.substring(0, 1), s -> s, identityCollector, java.util.HashMap::new);
        assertEquals(Arrays.asList("a1", "a2"), groupedId.get("a"));

        // flatGroupTo
        nullSupplierCalls.set(0);
        final Map<String, String> flatNull = Stream.of("x", "y")
                .flatGroupTo(s -> Arrays.asList("k", "k"), (k, v) -> v, nullableCollector, java.util.HashMap::new);
        assertEquals("finished", flatNull.get("k"));
        assertEquals(4, nullSupplierCalls.get());

        final Map<String, List<String>> flatId = Stream.of("x", "y")
                .flatGroupTo(s -> Arrays.asList("k"), (k, v) -> v, identityCollector, java.util.HashMap::new);
        assertEquals(Arrays.asList("x", "y"), flatId.get("k"));

        // partitionTo (only TRUE partition populated, FALSE partition hits empty-container fallback)
        nullSupplierCalls.set(0);
        final Map<Boolean, String> partNull = Stream.of("a", "b").partitionTo(s -> true, nullableCollector);
        assertEquals("finished", partNull.get(Boolean.TRUE));
        assertEquals("finished", partNull.get(Boolean.FALSE));
        assertEquals(3, nullSupplierCalls.get());

        final Map<Boolean, List<String>> partId = Stream.of("a", "b").partitionTo(s -> true, identityCollector);
        assertEquals(Arrays.asList("a", "b"), partId.get(Boolean.TRUE));
        assertTrue(partId.get(Boolean.FALSE).isEmpty());

        // groupJoin(Collection, ...) - both matched (with null container) and unmatched keys
        nullSupplierCalls.set(0);
        final List<Pair<String, String>> joinColNull = Stream.of("a", "b")
                .groupJoin(Arrays.asList("a1", "a2"), k -> k, s -> s.substring(0, 1), nullableCollector, Pair::of)
                .toList();
        assertEquals(Arrays.asList(Pair.of("a", "finished"), Pair.of("b", "finished")), joinColNull);
        assertEquals(3, nullSupplierCalls.get());

        final List<Pair<String, List<String>>> joinColId = Stream.of("a", "b")
                .groupJoin(Arrays.asList("a1", "a2"), k -> k, s -> s.substring(0, 1), identityCollector, Pair::of)
                .toList();
        assertEquals(Arrays.asList(Pair.of("a", Arrays.asList("a1", "a2")), Pair.of("b", java.util.Collections.emptyList())), joinColId);

        // groupJoin(Stream, ...) - both matched and unmatched keys
        nullSupplierCalls.set(0);
        final List<Pair<String, String>> joinStreamNull = Stream.of("a", "b")
                .groupJoin(Stream.of("a1", "a2"), k -> k, s -> s.substring(0, 1), nullableCollector, Pair::of)
                .toList();
        assertEquals(Arrays.asList(Pair.of("a", "finished"), Pair.of("b", "finished")), joinStreamNull);
        assertEquals(3, nullSupplierCalls.get());

        final List<Pair<String, List<String>>> joinStreamId = Stream.of("a", "b")
                .groupJoin(Stream.of("a1", "a2"), k -> k, s -> s.substring(0, 1), identityCollector, Pair::of)
                .toList();
        assertEquals(Arrays.asList(Pair.of("a", Arrays.asList("a1", "a2")), Pair.of("b", java.util.Collections.emptyList())), joinStreamId);

        // groupRightSide direct verification (including null key support)
        nullSupplierCalls.set(0);
        final Map<String, String> rightNull = AbstractStream.groupRightSide(Arrays.asList("a1", "a2").iterator(), s -> null, nullableCollector);
        assertEquals("finished", rightNull.get(null));
        assertEquals(2, nullSupplierCalls.get());

        final Map<String, List<String>> rightId = AbstractStream.groupRightSide(Arrays.asList("a1", "a2").iterator(), s -> null, identityCollector);
        assertEquals(Arrays.asList("a1", "a2"), rightId.get(null));
    }

    @Test
    public void testWave6MapMultiCollapseGroupByCombinationsDatasetBufferedAndPersistence() throws Exception {
        // Lock-free mapMulti* close safety under buffered().limit(1) short-circuiting
        for (int i = 0; i < 25; i++) {
            assertEquals(Arrays.asList(1), Stream.of(1, 2, 3, 4).<Integer> mapMulti((v, c) -> {
                c.accept(v);
                c.accept(v * 10);
            }).buffered(2).limit(1).toList());
            assertEquals(Arrays.asList(1), Stream.of(1, 2, 3, 4).mapMultiToInt((v, c) -> {
                c.accept(v);
                c.accept(v * 10);
            }).boxed().buffered(2).limit(1).toList());
            assertEquals(Arrays.asList(1L), Stream.of(1L, 2L, 3L).mapMultiToLong((v, c) -> {
                c.accept(v);
                c.accept(v * 10L);
            }).boxed().buffered(2).limit(1).toList());
            assertEquals(Arrays.asList(1.0), Stream.of(1.0, 2.0, 3.0).mapMultiToDouble((v, c) -> {
                c.accept(v);
                c.accept(v * 10.0);
            }).boxed().buffered(2).limit(1).toList());
        }

        // collapse(collapsible, init, operator) replays first element if operator throws on group 1
        final java.util.concurrent.atomic.AtomicInteger collapseCalls = new java.util.concurrent.atomic.AtomicInteger(0);
        try (Stream<Integer> collapsed = Stream.of(1, 2, 3).collapse((a, b) -> true, 0, (acc, v) -> {
            if (collapseCalls.getAndIncrement() == 0) {
                throw new IllegalStateException("collapse boom");
            }
            return acc + v;
        })) {
            final Iterator<Integer> it = collapsed.iterator();
            assertThrows(IllegalStateException.class, it::next);
            assertEquals(Integer.valueOf(6), it.next());
            assertFalse(it.hasNext());
        }

        // groupBy(keyMapper, collector, mapFactory) does not set initialized=true when mapFactory throws (retry throws ISE, not NPE)
        final java.util.concurrent.atomic.AtomicInteger mapFactoryCalls = new java.util.concurrent.atomic.AtomicInteger(0);
        try (Stream<Map.Entry<String, List<String>>> grouped = Stream.of("a", "b")
                .groupBy(com.landawn.abacus.util.Fn.identity(), java.util.stream.Collectors.toList(), () -> {
                    if (mapFactoryCalls.getAndIncrement() == 0) {
                        throw new IllegalStateException("mapFactory boom");
                    }
                    return new LinkedHashMap<>();
                })) {
            final Iterator<Map.Entry<String, List<String>>> it = grouped.iterator();
            assertEquals("mapFactory boom", assertThrows(IllegalStateException.class, it::hasNext).getMessage());
            assertThrows(IllegalStateException.class, it::hasNext);
        }

        // combinations(0) returns a mutable empty list
        final List<List<Integer>> c0 = Stream.of(1, 2).combinations(0).toList();
        assertEquals(1, c0.size());
        assertTrue(c0.get(0).isEmpty());
        c0.get(0).add(99);
        assertEquals(Arrays.asList(99), c0.get(0));

        // toDataset validates columnNames up front and closes stream; preserves upstream failure over close failure
        final java.util.concurrent.atomic.AtomicBoolean dsClosed1 = new java.util.concurrent.atomic.AtomicBoolean(false);
        assertThrows(IllegalArgumentException.class,
                () -> Stream.of(Arrays.asList(1, 2)).onClose(() -> dsClosed1.set(true)).toDataset(java.util.Collections.emptyList()));
        assertTrue(dsClosed1.get());

        final IllegalStateException upstreamErr = new IllegalStateException("upstream boom");
        final IllegalArgumentException closeErr = new IllegalArgumentException("close boom");
        final IllegalStateException caught = assertThrows(IllegalStateException.class, () -> Stream.of(1).onClose(() -> {
            throw closeErr;
        }).map(x -> {
            throw upstreamErr;
        }).toDataset());
        org.junit.jupiter.api.Assertions.assertSame(upstreamErr, caught);
        assertEquals(1, caught.getSuppressed().length);
        org.junit.jupiter.api.Assertions.assertSame(closeErr, caught.getSuppressed()[0]);

        // buffered() preserves sortedness and comparator
        final Comparator<String> rev = Comparator.reverseOrder();
        try (Stream<String> sortedBuffered = Stream.of("a", "c", "b").sorted(rev).buffered(4)) {
            assertTrue(sortedBuffered.isSorted());
            org.junit.jupiter.api.Assertions.assertSame(rev, sortedBuffered.comparator());
            assertEquals(Arrays.asList("c", "b", "a"), sortedBuffered.toList());
        }

        // onEachSave / persist normalize null line to "null" for JDK BufferedWriter
        final StringWriter sw1 = new StringWriter();
        final java.io.BufferedWriter bw1 = new java.io.BufferedWriter(sw1);
        assertEquals(Arrays.asList("x"), Stream.of("x").onEachSave(s -> null, bw1).toList());
        bw1.flush();
        assertTrue(sw1.toString().startsWith("null"));

        final StringWriter sw2 = new StringWriter();
        final java.io.BufferedWriter bw2 = new java.io.BufferedWriter(sw2);
        assertEquals(1L, Stream.of("x").persist(s -> null, bw2));
        bw2.flush();
        assertTrue(sw2.toString().startsWith("null"));

        // JDBC onEachSave guards post-close calls and executes batch once
        final PreparedStatement ps = mock(PreparedStatement.class);
        try (Stream<String> jdbcStream = Stream.of("a", "b").onEachSave(ps, 10, 0L, (v, stmt) -> stmt.setString(1, v))) {
            assertEquals(Arrays.asList("a", "b"), jdbcStream.toList());
            jdbcStream.close();
        }
        verify(ps, times(1)).executeBatch();

        // persistToCsv validates first row size before writing CSV header
        final StringWriter csvSw1 = new StringWriter();
        assertThrows(IllegalArgumentException.class, () -> Stream.of(Arrays.asList(1, 2, 3)).persistToCsv(Arrays.asList("c1", "c2"), csvSw1));
        assertEquals("", csvSw1.toString());

        final StringWriter csvSw2 = new StringWriter();
        assertThrows(IllegalArgumentException.class, () -> Stream.of(new Object[][] { { 1, 2, 3 } }).persistToCsv(Arrays.asList("c1", "c2"), csvSw2));
        assertEquals("", csvSw2.toString());

        // persistToJson unwraps UncheckedIOException with IOException cause on structured elements
        final java.io.IOException ioBoom = new java.io.IOException("writer boom");
        final java.io.Writer failingWriter = new java.io.Writer() {
            @Override
            public void write(final char[] cbuf, final int off, final int len) throws java.io.IOException {
                throw ioBoom;
            }

            @Override
            public void flush() throws java.io.IOException {
                throw ioBoom;
            }

            @Override
            public void close() {
            }
        };
        final java.io.IOException thrownIo = assertThrows(java.io.IOException.class,
                () -> Stream.of(java.util.Collections.singletonMap("k", "a".repeat(16384))).persistToJson(failingWriter));
        org.junit.jupiter.api.Assertions.assertSame(ioBoom, thrownIo);
    }
}
