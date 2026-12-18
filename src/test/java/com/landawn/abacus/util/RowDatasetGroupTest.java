package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.stream.Collector;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.NoCachingNoUpdating.DisposableObjArray;
import com.landawn.abacus.util.function.Function;

public class RowDatasetGroupTest extends RowDatasetTestSupport {

    // groupBy

    private static final Collector<String, List<String>, List<String>> IDENTITY_COLLECTOR = Collector.of(ArrayList::new, List::add, (left, right) -> {
        left.addAll(right);
        return left;
    }, values -> {
        throw new AssertionError("The accumulation list is already the result");
    }, Collector.Characteristics.IDENTITY_FINISH);

    @Test
    public void collectorSuppliersRunAfterHashingAndBeforeReadingValues() {
        final Dataset data = Dataset.rows(List.of("key", "sub", "value"), new Object[][] { { null, 1, "initial" } });
        final List<String> calls = new ArrayList<>();
        final Object key = new Object() {
            @Override
            public int hashCode() {
                data.set(0, 2, "hash");
                return 1;
            }
        };
        data.set(0, 0, key);
        final Collector<String, List<String>, List<String>> collector = Collector.of(() -> {
            calls.add("supplier");
            data.set(0, 2, "supplier");
            return new ArrayList<>();
        }, List::add, (a, b) -> a);

        final List<String> both = List.of("key", "sub");
        final List<List<String>> expected = List.of(List.of("supplier"));
        assertEquals(expected, data.groupBy("key", "value", "items", collector).getColumn("items"));
        assertEquals(expected, data.groupBy(both, "value", "items", collector).getColumn("items"));
        assertEquals(expected, data.groupBy(both, row -> key, List.of("value"), "items", row -> (String) row.get(0), collector).getColumn("items"));
        assertEquals(3, calls.size());

        final IllegalStateException failure = new IllegalStateException("key");
        data.set(0, 0, new Object() {
            @Override
            public int hashCode() {
                throw failure;
            }
        });
        Assertions.assertSame(failure, assertThrows(IllegalStateException.class, () -> data.groupBy("key", "value", "items", collector)));
        Assertions.assertSame(failure, assertThrows(IllegalStateException.class, () -> data.groupBy(both, "value", "items", collector)));
        assertEquals(3, calls.size());
    }

    @Test
    public void groupRowsValidatesTypesAndConvertsBeforeTheFirstExtractorCall() {
        final List<String> keys = List.of("key");
        final List<String> values = List.of("value");

        for (final Dataset data : List.of(Dataset.rows(List.of("key", "value"), new Object[0][]),
                Dataset.rows(List.of("key", "value"), new Object[][] { { 1, "x" } }))) {
            assertThrows(IllegalArgumentException.class, () -> data.groupBy("key", values, "items", (Class<?>) null));
            assertThrows(IllegalArgumentException.class, () -> data.groupBy(keys, values, "items", (Class<?>) null));
            assertThrows(IllegalArgumentException.class, () -> data.groupBy(keys, row -> row, values, "items", (Class<?>) null));
        }

        final Dataset invalid = Dataset.rows(List.of("key", "value"), new Object[][] { { 1, "ok" }, { 2, 3 } });
        assertThrows(ArrayStoreException.class, () -> invalid.groupBy(keys, row -> {
            throw new AssertionError("Expected the second row to fail conversion first");
        }, values, "items", String[].class));
    }

    @Test
    public void aNullAccumulatorStillRepresentsAnExistingGroup() {
        final Dataset data = Dataset.rows(List.of("k", "v"), new Object[][] { { 1, "a" }, { 2, "b" }, { 1, "c" } });
        final List<String> trace = new ArrayList<>();
        final Collector<String, Object, String> collector = Collector.of(() -> {
            trace.add("new");
            return null;
        }, (container, value) -> {
            Assertions.assertNull(container);
            trace.add(value);
        }, (left, right) -> left, container -> {
            Assertions.assertNull(container);
            trace.add("end");
            return "ok";
        });

        final Dataset groups = data.groupBy("k", "v", "out", collector);
        assertEquals(List.of(1, 2), groups.getColumn("k"));
        assertEquals(List.of("ok", "ok"), groups.getColumn("out"));
        assertEquals(List.of("new", "a", "new", "b", "c", "end", "end"), trace);
    }

    @Test
    public void grandTotalDoesNotExtractAKeyOrFinishAnIdentityCollector() {
        final Dataset data = Dataset.rows(List.of("k", "v"), new Object[][] { { 1, "x" }, { 2, "y" }, { 1, "z" } });
        final List<Object> calls = new ArrayList<>();
        final Function<DisposableObjArray, Object> extract = row -> {
            calls.add(row.get(0));
            return row;
        };

        for (final var levels : List.of(data.rollup(List.of("k"), extract, "v", "items", IDENTITY_COLLECTOR),
                data.cube(List.of("k"), extract, "v", "items", IDENTITY_COLLECTOR))) {
            calls.clear();
            final List<Dataset> results = levels.toList();
            assertEquals(List.of(1, 2, 1), calls);
            assertEquals(List.of(List.of("x", "z"), List.of("y")), results.getFirst().getColumn("items"));
            assertEquals(List.of(List.of("x", "y", "z")), results.getLast().getColumn("items"));
        }
    }

    @Test
    public void rawArrayKeysUseIdentityAloneAndContentInsideATuple() {
        final int[] a = { 42 };
        final int[] b = { 42 };
        final Dataset data = Dataset.rows(List.of("id", "k", "v"), new Object[][] { { a, 1, "a" }, { b, 1, "b" }, { a, 1, "c" } });
        final List<String> both = List.of("id", "k");
        final List<String> one = List.of("id");
        final Function<DisposableObjArray, Object> backingArray = DisposableObjArray::values;
        final Collector<String, ?, List<String>> values = Collectors.toList();

        for (final Dataset groups : List.of(data.groupBy("id", "v", "out", values), data.groupBy(one, "v", "out", values),
                data.groupBy(one, backingArray, "v", "out", values), data.groupBy(both, row -> row.get(0), "v", "out", values))) {
            assertEquals(List.of(List.of("a", "c"), List.of("b")), groups.getColumn("out"));
            Assertions.assertSame(a, groups.get(0, 0));
            Assertions.assertSame(b, groups.get(1, 0));
        }

        for (final Dataset groups : List.of(data.groupBy(both, "v", "out", values), data.groupBy(both, row -> row, "v", "out", values),
                data.groupBy(both, backingArray, "v", "out", values))) {
            assertEquals(List.of(List.of("a", "b", "c")), groups.getColumn("out"));
            Assertions.assertSame(a, groups.get(0, 0));
        }
    }

    @Test
    public void identityFinishSkipsTheFinisherForSimpleAndCompoundKeys() {
        final Dataset rows = Dataset.rows(List.of("k", "g", "v"), new Object[][] { { 1, "a", "x" }, { 1, "a", "y" }, { 1, "b", "z" } });
        final Function<DisposableObjArray, String> mapper = row -> (String) row.get(0);
        final List<List<String>> simple = List.of(List.of("x", "y", "z"));
        final List<List<String>> compound = List.of(List.of("x", "y"), List.of("z"));

        assertEquals(simple, rows.groupBy("k", "v", "out", IDENTITY_COLLECTOR).getColumn("out"));
        assertEquals(simple, rows.groupBy("k", List.of("v"), "out", mapper, IDENTITY_COLLECTOR).getColumn("out"));
        assertEquals(compound, rows.groupBy(List.of("k", "g"), "v", "out", IDENTITY_COLLECTOR).getColumn("out"));
        assertEquals(compound, rows.groupBy(List.of("k", "g"), List.of("v"), "out", mapper, IDENTITY_COLLECTOR).getColumn("out"));
    }

    @Test
    public void emptyGrandTotalsUseTheIdentityCollectorsEmptyContainer() {
        final Dataset empty = Dataset.rows(List.of("k", "v"), new Object[0][]);
        for (final List<Dataset> levels : List.of(empty.rollup(List.of("k"), "v", "out", IDENTITY_COLLECTOR).toList(),
                empty.cube(List.of("k"), "v", "out", IDENTITY_COLLECTOR).toList())) {
            assertEquals(2, levels.size());
            final Dataset total = levels.stream().filter(level -> level.columnCount() == 1).findFirst().orElseThrow();
            assertEquals(List.of(List.of()), total.getColumn("out"));
        }
    }

    @Test
    public void grandTotalOnlyTreatsMissingFinisherResultsAsNull() {
        final Dataset empty = Dataset.rows(List.of("k", "v"), new Object[0][]);
        final NoSuchElementException failure = new NoSuchElementException("out of containers");
        final Collector<Object, List<Object>, List<Object>> broken = Collector.of(() -> {
            throw failure;
        }, List::add, (left, right) -> left);

        Assertions.assertSame(failure, assertThrows(NoSuchElementException.class, () -> empty.rollup(List.of("k"), "v", "out", broken).toList()));
        Assertions.assertSame(failure, assertThrows(NoSuchElementException.class, () -> empty.cube(List.of("k"), "v", "out", broken).toList()));

        final Collector<Object, ?, Object> first = Collectors.collectingAndThen(Collectors.toList(), List::getFirst);
        for (final List<Dataset> levels : List.of(empty.rollup(List.of("k"), "v", "out", first).toList(),
                empty.cube(List.of("k"), "v", "out", first).toList())) {
            final Dataset total = levels.stream().filter(level -> level.columnCount() == 1).findFirst().orElseThrow();
            Assertions.assertNull(total.get(0, 0));
        }
    }

    @Test
    public void nonIdentityCollectorMayFinishToNull() {
        final Dataset rows = Dataset.rows(List.of("k", "v"), new Object[][] { { 1, "x" }, { 2, "y" } });
        final Collector<Object, ?, Object> nulls = Collectors.collectingAndThen(Collectors.toList(), ignored -> null);
        assertEquals(Arrays.asList(null, null), rows.groupBy("k", "v", "out", nulls).getColumn("out"));
    }

    @Test
    public void pivotUsesTheFirstEqualAxisKeyAndPreservesEncounterOrder() {
        final String row = new String("r");
        final String column = new String("c");
        final Dataset rows = Dataset.rows(List.of("row", "col", "val"),
                new Object[][] { { row, column, "x" }, { "s", new String("c"), "y" }, { new String("r"), "d", "z" }, { "r", "c", "w" } });

        final Sheet<String, String, List<String>> sheet = rows.pivot("row", "col", "val", IDENTITY_COLLECTOR);

        assertEquals(List.of("r", "s"), List.copyOf(sheet.rowKeySet()));
        assertEquals(List.of("c", "d"), List.copyOf(sheet.columnKeySet()));
        Assertions.assertSame(row, sheet.rowKeySet().iterator().next());
        Assertions.assertSame(column, sheet.columnKeySet().iterator().next());
        assertEquals(List.of("x", "w"), sheet.get("r", "c"));
        assertEquals(List.of("z"), sheet.get("r", "d"));
        assertEquals(List.of("y"), sheet.get("s", "c"));
        Assertions.assertNull(sheet.get("s", "d"));
    }

    @Test
    public void rollupKeepsKeyOrderAndReadsCellValuesAsEachLevelIsRequested() {
        final Dataset rows = Dataset.rows(List.of("a", "b", "amount"), new Object[][] { { "X", 1, 3 }, { "Y", 1, 5 } });
        final Collection<String> keys = new java.util.LinkedHashSet<>(List.of("b", "a"));

        try (var stream = rows.rollup(keys, "amount", "total", Collectors.summingInt(value -> (Integer) value))) {
            final var levels = stream.iterator();
            final Dataset full = levels.next();
            assertEquals(List.of("b", "a", "total"), full.columnNames());
            assertEquals(List.of(3, 5), full.getColumn("total"));

            rows.set(0, 2, 7);
            final Dataset byB = levels.next();
            assertEquals(List.of("b", "total"), byB.columnNames());
            assertEquals(List.of(12), byB.getColumn("total"));

            rows.set(1, 2, 9);
            final Dataset total = levels.next();
            assertEquals(List.of("total"), total.columnNames());
            assertEquals(List.of(16), total.getColumn("total"));
            Assertions.assertFalse(levels.hasNext());
            assertEquals(List.of(3, 5), full.getColumn("total"));
        }
    }

    @Test
    public void rollupCanReadOnlyTheMostDetailedLevelOfAWideDataset() {
        final List<String> keys = java.util.stream.IntStream.range(0, 2048).mapToObj(i -> "key" + i).toList();
        final Dataset wide = Dataset.rows(keys, new Object[][] { keys.toArray() });
        final Dataset full = wide.rollup(keys).first().get();

        assertEquals(keys.size() + 1, full.columnCount());
        assertEquals(keys, full.columnNames().subList(0, keys.size()));
        assertEquals(1, full.<Integer> get(0, keys.size()));
    }

    @Test
    public void testGroupBy() {
        List<String> groupColumnNames = Arrays.asList("department", "employee", "salary");
        List<List<Object>> groupColumnList = new ArrayList<>();
        groupColumnList.add(Arrays.asList("IT", "IT", "HR", "HR"));
        groupColumnList.add(Arrays.asList("John", "Jane", "Bob", "Alice"));
        groupColumnList.add(Arrays.asList(70000, 80000, 60000, 65000));

        RowDataset groupDataset = new RowDataset(groupColumnNames, groupColumnList);

        String keyColumn = "department";
        Collection<String> aggregateColumns = Arrays.asList("employee", "salary");
        String aggregateResultColumn = "employees";

        Dataset grouped = groupDataset.groupBy(keyColumn, Fn.identity(), aggregateColumns, aggregateResultColumn, List.class);

        Assertions.assertEquals(2, grouped.columnCount());
        Assertions.assertEquals(2, grouped.size());
        Assertions.assertTrue(grouped.containsColumn("department"));
        Assertions.assertTrue(grouped.containsColumn("employees"));
    }

    @Test
    public void testGroupBy_MultiColumnKeys() {
        RowDataset groupDataset = new RowDataset(new ArrayList<>(Arrays.asList("dept", "role", "name")),
                new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList("eng", "eng", "hr", "eng")),
                        new ArrayList<>(Arrays.asList("dev", "dev", "mgr", "qa")), new ArrayList<>(Arrays.asList("Alice", "Bob", "Carol", "Dave")))));

        Dataset result = groupDataset.groupBy(Arrays.asList("dept", "role"));
        assertNotNull(result);
        // unique (eng,dev), (hr,mgr), (eng,qa) = 3
        assertEquals(3, result.size());
    }

    @Test
    public void testGroupBy_MultiColumnKeys_WithAggregateColumnClass() {
        RowDataset groupDataset = new RowDataset(new ArrayList<>(Arrays.asList("dept", "role", "salary")),
                new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList("eng", "eng", "hr")), new ArrayList<>(Arrays.asList("dev", "dev", "mgr")),
                        new ArrayList<>(Arrays.asList(100, 200, 150)))));

        Dataset result = groupDataset.groupBy(Arrays.asList("dept", "role"), Arrays.asList("salary"), "total_salary", Object[].class);
        assertNotNull(result);
        assertEquals(2, result.size());
    }

    @Test
    public void testGroupBy_MultiColumnKeys_WithKeyExtractorAndRowType() {
        RowDataset ds = new RowDataset(new ArrayList<>(Arrays.asList("dept", "role", "name", "salary")),
                new ArrayList<>(
                        Arrays.asList(new ArrayList<>(Arrays.asList("Eng", "Eng", "HR", "Eng")), new ArrayList<>(Arrays.asList("Dev", "Dev", "Mgr", "Dev")),
                                new ArrayList<>(Arrays.asList("Alice", "Bob", "Charlie", "Diana")), new ArrayList<>(Arrays.asList(100, 200, 150, 180)))));

        // groupBy with keyExtractor (non-identity)
        Dataset result = ds.groupBy(Arrays.asList("dept", "role"),
                (com.landawn.abacus.util.NoCachingNoUpdating.DisposableObjArray arr) -> arr.get(0) + ":" + arr.get(1), Arrays.asList("name", "salary"),
                "aggregated", Object[].class);

        assertNotNull(result);
        assertTrue(result.size() > 0);
    }

    @Test
    public void testGroupBy_MultiKeys_WithIdentityExtractor_EmptyDataset_ReturnsEmpty() {
        RowDataset ds = new RowDataset(new ArrayList<>(Arrays.asList("id", "name")), new ArrayList<>(Arrays.asList(new ArrayList<>(), new ArrayList<>())));
        Dataset result = ds.groupBy(Arrays.asList("id", "name"), Fn.identity());
        assertNotNull(result);
        assertEquals(0, result.size());
    }

    @Test
    public void testGroupBy_MultiKeys_WithKeyExtractor_AndCollector_EmptyDataset_ReturnsEmpty() {
        // Need 2+ key columns so it hits the multi-key code path (L4692) rather than delegating to single-key
        RowDataset ds = new RowDataset(new ArrayList<>(Arrays.asList("id", "name", "val")),
                new ArrayList<>(Arrays.asList(new ArrayList<>(), new ArrayList<>(), new ArrayList<>())));
        Dataset result = ds.groupBy(Arrays.asList("id", "name"), Fn.identity(), "val", "count", Collectors.counting());
        assertNotNull(result);
        assertEquals(0, result.size());
    }

    @Test
    public void testGroupBy_WithCollector_DuplicatePropertyName_ThrowsIllegalArgument() {
        assertThrows(IllegalArgumentException.class, () -> dataset.groupBy("id", "val", "id", Collectors.counting()));
    }

    @Test
    public void testGroupBy_WithCollector_EmptyDataset_ReturnsEmpty() {
        RowDataset ds = new RowDataset(new ArrayList<>(Arrays.asList("id", "val")), new ArrayList<>(Arrays.asList(new ArrayList<>(), new ArrayList<>())));
        Dataset result = ds.groupBy("id", "val", "sum", Collectors.summingInt(o -> (Integer) o));
        assertNotNull(result);
        assertEquals(0, result.size());
    }

    @Test
    public void testGroupBy_WithNullCollector_ThrowsIllegalArgument() {
        assertThrows(IllegalArgumentException.class, () -> dataset.groupBy("name", "age", "totalAge", (Collector<?, ?, ?>) null));
        assertThrows(IllegalArgumentException.class, () -> dataset.groupBy("name", Fn.identity(), "age", "totalAge", (Collector<?, ?, ?>) null));
        assertThrows(IllegalArgumentException.class, () -> dataset.groupBy(Arrays.asList("name", "id"), "age", "totalAge", (Collector<?, ?, ?>) null));
        assertThrows(IllegalArgumentException.class,
                () -> dataset.groupBy(Arrays.asList("name", "id"), Fn.identity(), "age", "totalAge", (Collector<?, ?, ?>) null));
    }

    @Test
    public void testGroupBy_WithSingleKeyAndCollectionAggregateWithRowType() {
        RowDataset ds = createFiveRowCityDataset();

        Dataset result = ds.groupBy("city", Arrays.asList("id", "name"), "cityData", List.class);

        assertNotNull(result);
        assertTrue(result.size() > 0);
    }

    @Test
    public void testGroupByWithEmptyAggregateColumns() {
        String keyColumn = "city";
        Collection<String> aggregateColumns = new ArrayList<>();
        String aggregateResultColumn = "data";

        Assertions.assertThrows(IllegalArgumentException.class, () -> dataset.groupBy(keyColumn, null, aggregateColumns, aggregateResultColumn, List.class));
    }

    @Test
    public void testGroupByWithKeyExtractor() {
        final RowDataset dataset = createFourRowCityDataset();
        String keyColumn = "age";
        Function<Integer, String> keyExtractor = age -> age < 30 ? "Young" : "Adult";
        Collection<String> aggregateColumns = Arrays.asList("name", "city");
        String aggregateResultColumn = "people";

        Dataset grouped = dataset.groupBy(keyColumn, keyExtractor, aggregateColumns, aggregateResultColumn, Map.class);

        Assertions.assertEquals(2, grouped.columnCount());
        Assertions.assertEquals(2, grouped.size());
    }

    @Test
    public void testGroupByWithMultipleKeys() {
        final RowDataset dataset = createFiveRowCityDataset();
        Dataset grouped = dataset.groupBy(CommonUtil.toList("city"));

        assertNotNull(grouped);
        assertEquals(3, grouped.size());
        assertTrue(grouped.containsColumn("city"));
    }

    @Test
    public void testGroupByWithMultipleKeysAndArrayCollector() {
        final RowDataset dataset = createFiveRowCityDataset();
        Collector<Object[], ?, Long> countCollector = Collectors.counting();
        Dataset grouped = dataset.groupBy(CommonUtil.toList("city"), CommonUtil.toList("name", "age"), "count", countCollector);

        assertNotNull(grouped);
        assertEquals(3, grouped.size());
        assertTrue(grouped.containsColumn("city"));
        assertTrue(grouped.containsColumn("count"));
    }

    @Test
    public void testGroupByWithMultipleKeysAndCollector() {
        final RowDataset dataset = createFiveRowCityDataset();
        Collector<Object, ?, Long> countCollector = Collectors.counting();
        Dataset grouped = dataset.groupBy(CommonUtil.toList("city"), "name", "count", countCollector);

        assertNotNull(grouped);
        assertEquals(3, grouped.size());
        assertTrue(grouped.containsColumn("city"));
        assertTrue(grouped.containsColumn("count"));
    }

    @Test
    public void testGroupByWithMultipleKeysAndKeyExtractor() {
        final RowDataset dataset = createFiveRowCityDataset();
        Function<DisposableObjArray, String> keyExtractor = arr -> arr.get(0).toString();
        Dataset grouped = dataset.groupBy(CommonUtil.toList("city"), keyExtractor);

        assertNotNull(grouped);
        assertTrue(grouped.containsColumn("city"));
    }

    @Test
    public void testGroupByWithMultipleKeysAndRowMapper() {
        final RowDataset dataset = createFiveRowCityDataset();
        Function<DisposableObjArray, Integer> rowMapper = arr -> (Integer) arr.get(0);
        Collector<Integer, ?, Integer> sumCollector = Collectors.summingInt(Integer::intValue);
        Dataset grouped = dataset.groupBy(CommonUtil.toList("city"), CommonUtil.toList("age"), "totalAge", rowMapper, sumCollector);

        assertNotNull(grouped);
        assertEquals(3, grouped.size());
        assertTrue(grouped.containsColumn("city"));
        assertTrue(grouped.containsColumn("totalAge"));
    }

    @Test
    public void testGroupByWithMultipleKeysAndRowType() {
        List<String> columnNames = CommonUtil.toList("id", "name");
        List<List<Object>> columnValues = new ArrayList<>();
        columnValues.add(CommonUtil.toList(1, 2, 3, 4));
        columnValues.add(CommonUtil.toList("A", "B", "A", "B"));

        RowDataset ds = new RowDataset(columnNames, columnValues);
        Dataset grouped = ds.groupBy(CommonUtil.toList("name"), CommonUtil.toList("id"), "ids", List.class);

        assertNotNull(grouped);
        assertEquals(2, grouped.size());
        assertTrue(grouped.containsColumn("name"));
        assertTrue(grouped.containsColumn("ids"));
    }

    @Test
    public void testGroupByWithMultipleKeysKeyExtractorAndArrayCollector() {
        final RowDataset dataset = createFiveRowCityDataset();
        Function<DisposableObjArray, String> keyExtractor = arr -> arr.get(0).toString();
        Collector<Object[], ?, Long> countCollector = Collectors.counting();
        Dataset grouped = dataset.groupBy(CommonUtil.toList("city"), keyExtractor, CommonUtil.toList("name"), "count", countCollector);

        assertNotNull(grouped);
        assertTrue(grouped.containsColumn("city"));
        assertTrue(grouped.containsColumn("count"));
        assertEquals(3, grouped.size());
    }

    @Test
    public void testGroupByWithMultipleKeysKeyExtractorAndCollector() {
        final RowDataset dataset = createFiveRowCityDataset();
        Function<DisposableObjArray, String> keyExtractor = arr -> arr.get(0).toString();
        Collector<Object, ?, Long> countCollector = Collectors.counting();
        Dataset grouped = dataset.groupBy(CommonUtil.toList("city"), keyExtractor, "name", "count", countCollector);

        assertNotNull(grouped);
        assertTrue(grouped.containsColumn("city"));
        assertTrue(grouped.containsColumn("count"));
    }

    @Test
    public void testGroupByWithMultipleKeysKeyExtractorAndRowMapper() {
        final RowDataset dataset = createFiveRowCityDataset();
        Function<DisposableObjArray, String> keyExtractor = arr -> arr.get(0).toString();
        Function<DisposableObjArray, String> rowMapper = arr -> arr.get(0).toString();
        Collector<String, ?, List<String>> collector = Collectors.toList();
        Dataset grouped = dataset.groupBy(CommonUtil.toList("city"), keyExtractor, CommonUtil.toList("name"), "names", rowMapper, collector);

        assertNotNull(grouped);
        assertTrue(grouped.containsColumn("city"));
        assertTrue(grouped.containsColumn("names"));
    }

    @Test
    public void testGroupByWithMultipleKeysKeyExtractorAndRowType() {
        final RowDataset dataset = createFiveRowCityDataset();
        Function<DisposableObjArray, String> keyExtractor = arr -> arr.get(0).toString();
        Dataset grouped = dataset.groupBy(CommonUtil.toList("city"), keyExtractor, CommonUtil.toList("name"), "names", List.class);

        assertNotNull(grouped);
        assertTrue(grouped.containsColumn("city"));
        assertTrue(grouped.containsColumn("names"));
    }

    @Test
    public void testGroupByWithSingleKeyAndArrayCollector() {
        final RowDataset dataset = createFiveRowCityDataset();
        Collector<Object[], ?, List<Object[]>> collector = Collectors.toList();
        Dataset grouped = dataset.groupBy("city", CommonUtil.toList("name", "age"), "data", collector);

        assertNotNull(grouped);
        assertEquals(3, grouped.size());
        assertTrue(grouped.containsColumn("city"));
        assertTrue(grouped.containsColumn("data"));
    }

    @Test
    public void testGroupByWithSingleKeyAndCollector() {
        final RowDataset dataset = createFiveRowCityDataset();
        Collector<Object, ?, List<Object>> listCollector = Collectors.toList();
        Dataset grouped = dataset.groupBy("city", "name", "names", listCollector);

        assertNotNull(grouped);
        assertEquals(3, grouped.size());
        assertTrue(grouped.containsColumn("city"));
        assertTrue(grouped.containsColumn("names"));
    }

    @Test
    public void testGroupByWithSingleKeyAndRowMapper() {
        final RowDataset dataset = createFiveRowCityDataset();
        Function<DisposableObjArray, String> rowMapper = arr -> arr.get(0) + "-" + arr.get(1);
        Collector<String, ?, List<String>> collector = Collectors.toList();
        Dataset grouped = dataset.groupBy("city", CommonUtil.toList("name", "age"), "info", rowMapper, collector);

        assertNotNull(grouped);
        assertEquals(3, grouped.size());
        assertTrue(grouped.containsColumn("city"));
        assertTrue(grouped.containsColumn("info"));
    }

    @Test
    public void testGroupByWithSingleKeyAndRowType() {
        final RowDataset dataset = createFiveRowCityDataset();
        Dataset grouped = dataset.groupBy("city", CommonUtil.toList("name", "age"), "people", Object[].class);

        assertNotNull(grouped);
        assertEquals(3, grouped.size());
        assertTrue(grouped.containsColumn("city"));
        assertTrue(grouped.containsColumn("people"));
    }

}
