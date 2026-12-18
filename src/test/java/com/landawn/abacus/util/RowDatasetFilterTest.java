package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.NoCachingNoUpdating.DisposableObjArray;
import com.landawn.abacus.util.function.BiPredicate;
import com.landawn.abacus.util.function.Predicate;
import com.landawn.abacus.util.function.TriPredicate;

public class RowDatasetFilterTest extends RowDatasetTestSupport {

    @Test
    public void rowSetOperationsDistinguishSingleArrayIdentityFromTupleContent() {
        final int[] shared = { 1 };
        final Dataset left = Dataset.rows(List.of("id", "k", "part"), new Object[][] { { 0, new int[] { 1 }, null }, { 1, shared, null }, { 2, shared, null },
                { 3, null, 2 }, { 4, null, 2 }, { 5, new int[] { 9 }, null }, { 6, new int[] { 9 }, null } });
        final Dataset right = Dataset.rows(List.of("part", "k", "value"),
                new Object[][] { { null, shared, "x" }, { 2, null, "y" }, { null, new int[] { 1 }, "z" }, { 3, null, "w" } });

        final List<String> single = List.of("k");
        assertEquals(List.of(1, 3), left.intersectBy(right, single).getColumn("id"));
        assertEquals(List.of(0, 5, 6), left.exceptBy(right, single).getColumn("id"));
        assertEquals(List.of(1, 3, 4), left.intersectAllBy(right, single).getColumn("id"));
        assertEquals(List.of(0, 2, 5, 6), left.exceptAllBy(right, single).getColumn("id"));

        final List<String> pair = List.of("part", "k");
        assertEquals(List.of(0, 3), left.intersectBy(right, pair).getColumn("id"));
        assertEquals(List.of(5), left.exceptBy(right, pair).getColumn("id"));
        assertEquals(List.of(0, 1, 3), left.intersectAllBy(right, pair).getColumn("id"));
        assertEquals(List.of(2, 4, 5, 6), left.exceptAllBy(right, pair).getColumn("id"));
        assertEquals(List.of(0, 1, 2, 3, 4), left.semiJoin(right, pair).getColumn("id"));
        assertEquals(List.of(5, 6), left.antiJoin(right, pair).getColumn("id"));

        final Dataset union = left.unionBy(right, pair);
        assertEquals(List.of("id", "k", "part", "value"), union.columnNames());
        assertEquals(Arrays.asList(0, 3, 5, null), union.getColumn("id"));
        assertEquals(Arrays.asList(null, 2, null, 3), union.getColumn("part"));
        assertEquals(Arrays.asList(null, null, null, "w"), union.getColumn("value"));
    }

    @Test
    public void topByMatchesAStableSortForEveryLimit() {
        final List<Integer> scores = Arrays.asList(null, 1, 4, 3, 4, 9, -2, 8, null, 9, 4, 8, 10, 7, null);
        final List<Integer> ids = java.util.stream.IntStream.range(0, scores.size()).boxed().toList();
        final Dataset rows = Dataset.columns(List.of("id", "score"), List.of(ids, scores));
        final List<Integer> ranking = ids.stream().sorted(Comparator.comparing(scores::get, Comparator.nullsLast(Comparator.reverseOrder()))).toList();

        for (int n = 1; n <= ids.size(); n++) {
            final List<Integer> expected = ranking.stream().limit(n).sorted().toList();
            assertEquals(expected, rows.topBy("score", n).getColumn("id"));
            assertEquals(expected, rows.topBy(List.of("score"), n).getColumn("id"));
            assertEquals(expected, rows.topBy(List.of("score"), n, row -> (Integer) row.get(0)).getColumn("id"));
        }

        assertEquals(ids, rows.getColumn("id"));
    }

    @Test
    public void multiColumnTopByKeepsEncounterOrderAcrossTiesAndEvictions() {
        final Dataset data = Dataset.rows(List.of("id", "k", "v"),
                new Object[][] { { 1, 1, 2 }, { 2, 1, 3 }, { 3, 0, 9 }, { 4, 1, 2 }, { 5, 2, null }, { 6, 1, 3 }, { 7, 2, null }, { 8, 1, 3 } });
        final List<String> keys = List.of("k", "v");
        assertEquals(List.of(2, 5, 6, 7), data.topBy(keys, 4).getColumn("id"));
        assertEquals(List.of(2, 5, 7), data.topBy(keys, 3, Comparators.OBJECT_ARRAY_COMPARATOR).getColumn("id"));
        assertEquals(List.of(5), data.topBy(keys, 1).getColumn("id"));
    }

    @Test
    public void replacingHeapEntriesNeverRewritesComparatorKeys() {
        final List<Integer> scores = List.of(1, 2, 3, 4, 5);
        final Dataset rows = Dataset.columns(List.of("score"), List.of(scores));
        final List<Object[]> compared = new ArrayList<>();
        final Dataset top = rows.topBy(List.of("score"), 1, (a, b) -> {
            compared.add(a);
            compared.add(b);
            return Integer.compare((Integer) a[0], (Integer) b[0]);
        });

        assertEquals(List.of(5), top.getColumn("score"));
        assertEquals(scores, compared.stream().map(key -> (Integer) key[0]).distinct().sorted().toList());
    }

    @Test
    public void mappingAndExpansionCopyCompanionCellsAtTheirRespectiveTimes() {
        final Dataset rows = Dataset.rows(List.of("id", "name"), new Object[][] { { 1, "a" }, { 2, "b" }, { 3, "c" }, { 4, "d" } });
        final Dataset mapped = rows.mapColumn("id", "value", "name", id -> {
            if (id.equals(4)) {
                rows.set(0, 1, "changed");
            }
            return id;
        });

        assertEquals(List.of("changed", "b", "c", "d"), mapped.getColumn("name"));
        rows.set(0, 1, "a");
        final List<Object> buffer = new ArrayList<>();
        final Dataset expanded = rows.flatMapColumns(List.of("id", "name"), "value", List.of("name", "id"), row -> {
            buffer.clear();
            if (row.get(0).equals(2)) {
                return null;
            } else if (row.get(0).equals(3)) {
                return buffer;
            } else if (row.get(0).equals(4)) {
                rows.set(0, 1, "later");
            }
            buffer.add(row.get(0));
            buffer.add(row.get(1));
            return buffer;
        });
        buffer.clear();

        assertEquals(List.of("name", "id", "value"), expanded.columnNames());
        assertEquals(List.of("a", "a", "d", "d"), expanded.getColumn("name"));
        assertEquals(List.of(1, 1, 4, 4), expanded.getColumn("id"));
        assertEquals(List.of(1, "a", 4, "d"), expanded.getColumn("value"));
        assertEquals("changed", mapped.get(0, 0));
    }

    // filter

    @Test
    public void testFilter_MultiCols_EmptyDataset_ReturnsEmpty() {
        RowDataset ds = new RowDataset(new ArrayList<>(Arrays.asList("id", "name")), new ArrayList<>(Arrays.asList(new ArrayList<>(), new ArrayList<>())));
        Dataset result = ds.filter(Arrays.asList("id", "name"), (Predicate<DisposableObjArray>) arr -> true);
        assertNotNull(result);
        assertEquals(0, result.size());
    }

    @Test
    public void testFilter_SingleCol_EmptyDataset_ReturnsEmpty() {
        RowDataset ds = new RowDataset(new ArrayList<>(Arrays.asList("id")), new ArrayList<>(Arrays.asList(new ArrayList<>())));
        Dataset result = ds.filter("id", (Predicate<Integer>) v -> v > 0);
        assertNotNull(result);
        assertEquals(0, result.size());
    }

    @Test
    public void testFilter_Tuple2_EmptyDataset_ReturnsEmpty() {
        RowDataset ds = new RowDataset(new ArrayList<>(Arrays.asList("id", "name")), new ArrayList<>(Arrays.asList(new ArrayList<>(), new ArrayList<>())));
        Dataset result = ds.filter(Tuple.of("id", "name"), (BiPredicate<Integer, String>) (id, name) -> id > 0);
        assertNotNull(result);
        assertEquals(0, result.size());
    }

    @Test
    public void testFilter_Tuple3_EmptyDataset_ReturnsEmpty() {
        RowDataset ds = new RowDataset(new ArrayList<>(Arrays.asList("id", "name", "age")),
                new ArrayList<>(Arrays.asList(new ArrayList<>(), new ArrayList<>(), new ArrayList<>())));
        Dataset result = ds.filter(Tuple.of("id", "name", "age"), (TriPredicate<Integer, String, Integer>) (id, name, age) -> id > 0);
        assertNotNull(result);
        assertEquals(0, result.size());
    }

    @Test
    public void testFilterByColumn() {
        final RowDataset dataset = createFiveRowCityDataset();
        Predicate<Object> filter = age -> ((Integer) age) >= 30;
        Dataset filtered = dataset.filter("age", filter);

        assertNotNull(filtered);
        assertEquals(3, filtered.size());
    }

    @Test
    public void testFilterByColumnWithMax() {
        final RowDataset dataset = createFiveRowCityDataset();
        Predicate<Object> filter = name -> ((String) name).startsWith("J");
        Dataset filtered = dataset.filter("name", filter, 1);

        assertNotNull(filtered);
        assertEquals(1, filtered.size());
    }

    @Test
    public void testFilterByColumnWithRowRange() {
        final RowDataset dataset = createFiveRowCityDataset();
        Predicate<Object> filter = city -> "NYC".equals(city);
        Dataset filtered = dataset.filter(0, 5, "city", filter);

        assertNotNull(filtered);
        assertEquals(2, filtered.size());
    }

    @Test
    public void testFilterByColumnWithRowRangeAndMax() {
        final RowDataset dataset = createFiveRowCityDataset();
        Predicate<Object> filter = city -> city != null;
        Dataset filtered = dataset.filter(1, 4, "city", filter, 2);

        assertNotNull(filtered);
        assertEquals(2, filtered.size());
    }

    @Test
    public void testFilterByMultipleColumns() {
        final RowDataset dataset = createFiveRowCityDataset();
        Predicate<DisposableObjArray> filter = arr -> "NYC".equals(arr.get(0)) && ((Integer) arr.get(1)) > 30;
        Dataset filtered = dataset.filter(CommonUtil.toList("city", "age"), filter);

        assertNotNull(filtered);
        assertEquals(1, filtered.size());
    }

    @Test
    public void testFilterByMultipleColumnsWithMax() {
        final RowDataset dataset = createFiveRowCityDataset();
        Predicate<DisposableObjArray> filter = arr -> arr.get(0) != null;
        Dataset filtered = dataset.filter(CommonUtil.toList("name", "city"), filter, 3);

        assertNotNull(filtered);
        assertEquals(3, filtered.size());
    }

    @Test
    public void testFilterByMultipleColumnsWithRowRange() {
        final RowDataset dataset = createFiveRowCityDataset();
        Predicate<DisposableObjArray> filter = arr -> true;
        Dataset filtered = dataset.filter(1, 3, CommonUtil.toList("name", "age"), filter);

        assertNotNull(filtered);
        assertEquals(2, filtered.size());
    }

    @Test
    public void testFilterByMultipleColumnsWithRowRangeAndMax() {
        final RowDataset dataset = createFiveRowCityDataset();
        Predicate<DisposableObjArray> filter = arr -> true;
        Dataset filtered = dataset.filter(0, 5, CommonUtil.toList("id", "name"), filter, 4);

        assertNotNull(filtered);
        assertEquals(4, filtered.size());
    }

    @Test
    public void testFilterByTuple2() {
        final RowDataset dataset = createFiveRowCityDataset();
        BiPredicate<Object, Object> filter = (name, age) -> ((Integer) age) > 30;
        Dataset filtered = dataset.filter(Tuple.of("name", "age"), filter);

        assertNotNull(filtered);
        assertEquals(2, filtered.size());
    }

    @Test
    public void testFilterByTuple2_NegativeMax_ThrowsIllegalArgumentException() {
        final RowDataset dataset = createFiveRowCityDataset();
        final BiPredicate<Object, Object> filter = (name, age) -> true;

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> dataset.filter(Tuple.of("name", "age"), filter, -1));
        assertTrue(ex.getMessage().contains("max"));

        ex = assertThrows(IllegalArgumentException.class, () -> dataset.filter(0, dataset.size(), Tuple.of("name", "age"), filter, -1));
        assertTrue(ex.getMessage().contains("max"));
    }

    @Test
    public void testFilterByTuple2WithMax() {
        final RowDataset dataset = createFiveRowCityDataset();
        BiPredicate<Object, Object> filter = (id, name) -> ((Integer) id) <= 3;
        Dataset filtered = dataset.filter(Tuple.of("id", "name"), filter, 2);

        assertNotNull(filtered);
        assertEquals(2, filtered.size());
    }

    @Test
    public void testFilterByTuple2WithRowRange() {
        final RowDataset dataset = createFiveRowCityDataset();
        BiPredicate<Object, Object> filter = (name, city) -> "LA".equals(city);
        Dataset filtered = dataset.filter(1, 5, Tuple.of("name", "city"), filter);

        assertNotNull(filtered);
        assertEquals(2, filtered.size());
    }

    @Test
    public void testFilterByTuple2WithRowRangeAndMax() {
        final RowDataset dataset = createFiveRowCityDataset();
        BiPredicate<Object, Object> filter = (id, age) -> true;
        Dataset filtered = dataset.filter(0, 5, Tuple.of("id", "age"), filter, 3);

        assertNotNull(filtered);
        assertEquals(3, filtered.size());
    }

    @Test
    public void testFilterByTuple3() {
        final RowDataset dataset = createFiveRowCityDataset();
        TriPredicate<Object, Object, Object> filter = (id, name, age) -> ((Integer) age) < 30;
        Dataset filtered = dataset.filter(Tuple.of("id", "name", "age"), filter);

        assertNotNull(filtered);
        assertEquals(2, filtered.size());
    }

    @Test
    public void testFilterByTuple3_NegativeMax_ThrowsIllegalArgumentException() {
        final RowDataset dataset = createFiveRowCityDataset();
        final TriPredicate<Object, Object, Object> filter = (name, age, city) -> true;

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> dataset.filter(Tuple.of("name", "age", "city"), filter, -1));
        assertTrue(ex.getMessage().contains("max"));

        ex = assertThrows(IllegalArgumentException.class, () -> dataset.filter(0, dataset.size(), Tuple.of("name", "age", "city"), filter, -1));
        assertTrue(ex.getMessage().contains("max"));
    }

    @Test
    public void testFilterByTuple3WithMax() {
        final RowDataset dataset = createFiveRowCityDataset();
        TriPredicate<Object, Object, Object> filter = (name, age, city) -> true;
        Dataset filtered = dataset.filter(Tuple.of("name", "age", "city"), filter, 2);

        assertNotNull(filtered);
        assertEquals(2, filtered.size());
    }

    @Test
    public void testFilterByTuple3WithRowRange() {
        final RowDataset dataset = createFiveRowCityDataset();
        TriPredicate<Object, Object, Object> filter = (id, name, age) -> ((Integer) id) > 2;
        Dataset filtered = dataset.filter(1, 5, Tuple.of("id", "name", "age"), filter);

        assertNotNull(filtered);
        assertEquals(3, filtered.size());
    }

    @Test
    public void testFilterByTuple3WithRowRangeAndMax() {
        final RowDataset dataset = createFiveRowCityDataset();
        TriPredicate<Object, Object, Object> filter = (id, age, city) -> true;
        Dataset filtered = dataset.filter(0, 4, Tuple.of("id", "age", "city"), filter, 3);

        assertNotNull(filtered);
        assertEquals(3, filtered.size());
    }

    @Test
    public void testFilterValidatesRowRangeBeforeColumnsAndCallback() {
        // All overloads follow signature order: row range, column selection, filter, then max.
        final RowDataset ds = createFiveRowCityDataset();
        final int badTo = ds.size() + 99;
        final Predicate<DisposableObjArray> any = row -> true;

        assertThrows(IndexOutOfBoundsException.class, () -> ds.filter(0, badTo, "nope", (Predicate<Object>) v -> true));
        assertThrows(IndexOutOfBoundsException.class, () -> ds.filter(0, badTo, Tuple.of("nope", "name"), (BiPredicate<Object, Object>) (a, b) -> true));

        assertThrows(IndexOutOfBoundsException.class, () -> ds.filter(0, badTo, Arrays.asList("nope"), any));
        assertThrows(IndexOutOfBoundsException.class, () -> ds.filter(0, badTo, Arrays.asList("nope"), any, 1));

        // The range also takes precedence over null and empty column selections.
        for (final Collection<String> noColumns : Arrays.<Collection<String>> asList(null, new ArrayList<>())) {
            assertThrows(IndexOutOfBoundsException.class, () -> ds.filter(0, badTo, noColumns, any));
            assertThrows(IndexOutOfBoundsException.class, () -> ds.filter(0, badTo, noColumns, any, 1));
            assertThrows(IllegalArgumentException.class, () -> ds.filter(0, ds.size(), noColumns, any));
        }

        // a valid column selection with a bad row range still reports the range
        assertThrows(IndexOutOfBoundsException.class, () -> ds.filter(0, badTo, Arrays.asList("name"), any));
        assertThrows(IndexOutOfBoundsException.class, () -> ds.filter(0, badTo, Arrays.asList("name"), any, 1));

        assertThrows(IndexOutOfBoundsException.class, () -> ds.filter(0, badTo, Arrays.asList("name"), (Predicate<DisposableObjArray>) null, 1));
        assertThrows(IndexOutOfBoundsException.class, () -> ds.filter(0, badTo, Arrays.asList("nope"), (Predicate<DisposableObjArray>) null, 1));

        // With a valid range, a valid selection reaches callback validation; an unknown column fails first.
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> ds.filter(0, ds.size(), Arrays.asList("name"), (Predicate<DisposableObjArray>) null, 1));
        assertTrue(ex.getMessage().contains("filter"), ex.getMessage());

        ex = assertThrows(IllegalArgumentException.class, () -> ds.filter(0, ds.size(), Arrays.asList("nope"), (Predicate<DisposableObjArray>) null, 1));
        assertTrue(ex.getMessage().contains("nope"), ex.getMessage());
    }

    @Test
    public void testFilterWithPredicate() {
        final RowDataset dataset = createFiveRowCityDataset();
        Predicate<DisposableObjArray> filter = arr -> ((Integer) arr.get(2)) > 30;
        Dataset filtered = dataset.filter(filter);

        assertNotNull(filtered);
        assertEquals(2, filtered.size());
    }

    @Test
    public void testFilterWithPredicateAndMax() {
        final RowDataset dataset = createFiveRowCityDataset();
        Predicate<DisposableObjArray> filter = arr -> ((Integer) arr.get(2)) > 25;
        Dataset filtered = dataset.filter(filter, 2);

        assertNotNull(filtered);
        assertEquals(2, filtered.size());
    }

    @Test
    public void testFilterWithRowRange() {
        final RowDataset dataset = createFiveRowCityDataset();
        Predicate<DisposableObjArray> filter = arr -> true;
        Dataset filtered = dataset.filter(1, 4, filter);

        assertNotNull(filtered);
        assertEquals(3, filtered.size());
    }

    @Test
    public void testFilterWithRowRangeAndMax() {
        final RowDataset dataset = createFiveRowCityDataset();
        Predicate<DisposableObjArray> filter = arr -> true;
        Dataset filtered = dataset.filter(0, 5, filter, 3);

        assertNotNull(filtered);
        assertEquals(3, filtered.size());
    }

}
