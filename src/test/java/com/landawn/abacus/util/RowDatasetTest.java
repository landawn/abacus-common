package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.stream.Collector;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.landawn.abacus.util.Dataset.MissingPropertyPolicy;
import com.landawn.abacus.util.NoCachingNoUpdating.DisposableObjArray;
import com.landawn.abacus.util.Tuple.Tuple2;
import com.landawn.abacus.util.Tuple.Tuple3;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.function.BiFunction;
import com.landawn.abacus.util.function.Function;
import com.landawn.abacus.util.function.IntFunction;
import com.landawn.abacus.util.function.TriConsumer;
import com.landawn.abacus.util.function.TriFunction;
import com.landawn.abacus.util.stream.Stream;

public class RowDatasetTest extends RowDatasetTestSupport {

    private static Set<String> unorderedSelection() {
        // Sets need not give successive iterators the same order, even when their membership never changes.
        return new AbstractSet<>() {
            private boolean reversed;

            @Override
            public Iterator<String> iterator() {
                reversed = !reversed;
                return (reversed ? List.of("id", "name") : List.of("name", "id")).iterator();
            }

            @Override
            public int size() {
                return 2;
            }

            @Override
            public boolean contains(final Object name) {
                return "id".equals(name) || "name".equals(name);
            }
        };
    }

    @Test
    public void printedHeadersMatchValuesForUnorderedSelection() {
        final StringBuilder actual = new StringBuilder();
        final StringBuilder forward = new StringBuilder();
        final StringBuilder backward = new StringBuilder();
        dataset.println(0, dataset.size(), unorderedSelection(), "", actual);
        dataset.println(0, dataset.size(), List.of("id", "name"), "", forward);
        dataset.println(0, dataset.size(), List.of("name", "id"), "", backward);
        assertTrue(actual.compareTo(forward) == 0 || actual.compareTo(backward) == 0, actual::toString);
    }

    @ParameterizedTest
    @ValueSource(strings = { "copy", "slice", "paginate", "split", "splitToList", "groupBy", "groupByCollect", "groupByRows", "groupByColumns" })
    public void unorderedSelectionKeepsNamesPairedWithValues(final String operation) {
        final Set<String> selection = unorderedSelection();
        final Dataset result = switch (operation) {
            case "copy" -> dataset.copy(selection);
            case "slice" -> dataset.slice(selection);
            case "paginate" -> dataset.paginate(selection, dataset.size()).getPage(0);
            case "split" -> dataset.split(dataset.size(), selection).onlyOne().get();
            case "splitToList" -> dataset.splitToList(dataset.size(), selection).get(0);
            case "groupBy" -> dataset.groupBy(selection);
            case "groupByCollect" -> dataset.groupBy(selection, "age", "ages", Collectors.toList());
            case "groupByRows" -> dataset.groupBy(selection, List.of("age"), "ages", Object[].class);
            case "groupByColumns" -> dataset.groupBy(selection, List.of("age"), "ages", Collectors.toList());
            default -> throw new AssertionError(operation);
        };
        assertEquals(dataset.getColumn("id"), result.getColumn("id"));
        assertEquals(dataset.getColumn("name"), result.getColumn("name"));
    }

    @ParameterizedTest
    @ValueSource(strings = { "intersectBy", "intersectAllBy", "semiJoin", "exceptBy", "exceptAllBy", "antiJoin", "unionBy" })
    public void unorderedCompositeKeyMatchesTheSameColumnsInBothDatasets(final String operation) {
        // The key columns are declared in different orders, so pairing them by position would also be wrong.
        final Dataset left = Dataset.rows(List.of("id", "name", "age"), new Object[][] { { 1, "a", 10 }, { 2, "b", 20 } });
        final Dataset right = Dataset.rows(List.of("name", "id"), new Object[][] { { "a", 1 }, { "c", 3 } });
        final java.util.function.Function<Collection<String>, Dataset> apply = keys -> switch (operation) {
            case "intersectBy" -> left.intersectBy(right, keys);
            case "intersectAllBy" -> left.intersectAllBy(right, keys);
            case "semiJoin" -> left.semiJoin(right, keys);
            case "exceptBy" -> left.exceptBy(right, keys);
            case "exceptAllBy" -> left.exceptAllBy(right, keys);
            case "antiJoin" -> left.antiJoin(right, keys);
            default -> left.unionBy(right, keys);
        };

        final Dataset expected = apply.apply(List.of("id", "name"));
        final Dataset actual = apply.apply(unorderedSelection());

        assertEquals(operation.equals("unionBy") ? 3 : 1, expected.size());
        assertEquals(expected.columnNames(), actual.columnNames());
        for (final String columnName : expected.columnNames()) {
            assertEquals(expected.getColumn(columnName), actual.getColumn(columnName), columnName);
        }
    }

    @Test
    public void testAbsolute() {
        Dataset ds = dataset.moveToRow(3);
        assertNotNull(ds);
        assertEquals(3, ds.currentRowIndex());
        assertEquals("Diana", ds.get("name"));
    }

    @Test
    public void testAbsoluteInvalid() {
        assertThrows(IndexOutOfBoundsException.class, () -> {
            dataset.moveToRow(10);
        });
        assertThrows(IndexOutOfBoundsException.class, () -> {
            dataset.moveToRow(-1);
        });
    }

    @Test
    public void testAppend() {
        RowDataset ds1 = new RowDataset(columnNames, copyColumnList());
        RowDataset ds2 = new RowDataset(columnNames, copyColumnList());
        int originalSize = ds1.size();
        ds1.append(ds2);
        assertEquals(originalSize * 2, ds1.size());
    }

    @Test
    public void testColumnCount() {
        final RowDataset dataset = createThreeRowScoreDataset();
        Assertions.assertEquals(4, dataset.columnCount());
    }

    @Test
    public void testColumnMap() {
        Map<String, ImmutableList<Object>> colMap = dataset.columnMap();
        assertNotNull(colMap);
        assertEquals(4, colMap.size());
        assertTrue(colMap.containsKey("id"));
        assertEquals(5, colMap.get("id").size());
    }

    @Test
    public void testColumnNameList() {
        ImmutableList<String> names = dataset.columnNames();
        assertNotNull(names);
        assertEquals(4, names.size());
        assertEquals("id", names.get(0));
        assertEquals("name", names.get(1));
        assertEquals("age", names.get(2));
        assertEquals("salary", names.get(3));
    }

    @Test
    public void testColumnNamesImmutable() {
        ImmutableList<String> names = dataset.columnNames();
        assertNotNull(names);
        assertEquals(4, names.size());
        assertEquals("id", names.get(0));
    }

    @Test
    public void testColumns() {
        Stream<ImmutableList<Object>> columnStream = dataset.columns();
        assertNotNull(columnStream);
        assertEquals(4, columnStream.count());
    }

    // combineColumns

    @Test
    public void testCombineColumnsNullNewColumnTypeNamesNewColumnTypeParameter() {
        final Dataset ds = Dataset.rows(Arrays.asList("a", "b", "c"), new Object[][] { { 1, "x", 2 } });

        final IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> ds.combineColumns(Arrays.asList("a", "b"), "ab", (Class<?>) null));
        assertTrue(e.getMessage().contains("'newColumnType'"), e.getMessage());
        assertEquals(Arrays.asList("a", "b", "c"), ds.columnNames());
    }

    @Test
    public void testCombineColumnsWithBiFunction() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        ds.combineColumns(Tuple.of("name", "age"), "combined", (String name, Integer age) -> name + ":" + age);
        assertTrue(ds.containsColumn("combined"));
        assertFalse(ds.containsColumn("name"));
    }

    @Test
    public void testCombineColumnsWithClass() {
        final RowDataset dataset = createThreeRowScoreDataset();
        dataset.combineColumns(Arrays.asList("name", "age"), "nameAge", a -> a.join(""));
        Assertions.assertEquals(3, dataset.columnCount());
        Assertions.assertTrue(dataset.containsColumn("nameAge"));
        Assertions.assertFalse(dataset.containsColumn("name"));
        Assertions.assertFalse(dataset.containsColumn("age"));
    }

    @Test
    public void testCombineColumnsWithFunction() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        ds.combineColumns(Arrays.asList("name", "age"), "info", row -> row.get(0) + " is " + row.get(1));
        assertTrue(ds.containsColumn("info"));
        assertEquals("Alice is 25", ds.get(0, ds.getColumnIndex("info")));
    }

    @Test
    public void testCombineColumnsWithTuple2() {
        final RowDataset dataset = createThreeRowScoreDataset();
        dataset.combineColumns(new Tuple2<>("name", "age"), "combined", (BiFunction<String, Integer, String>) (name, age) -> name + "_" + age);
        Assertions.assertEquals(3, dataset.columnCount());
        Assertions.assertEquals("John_25", dataset.get(0, dataset.getColumnIndex("combined")));
    }

    @Test
    public void testCombineColumnsWithTuple3() {
        final RowDataset dataset = createThreeRowScoreDataset();
        dataset.combineColumns(new Tuple3<>("id", "name", "age"), "combined",
                (TriFunction<Integer, String, Integer, String>) (id, name, age) -> id + ":" + name + ":" + age);
        Assertions.assertEquals(2, dataset.columnCount());
        Assertions.assertEquals("1:John:25", dataset.get(0, dataset.getColumnIndex("combined")));
    }

    @Test
    public void testComplexJoinScenario() {
        List<String> columnNames1 = CommonUtil.toList("id", "value");
        List<List<Object>> columns1 = new ArrayList<>();
        columns1.add(CommonUtil.toList(1, null, 3));
        columns1.add(CommonUtil.toList("A", "B", "C"));
        Dataset dsWithNull1 = new RowDataset(columnNames1, columns1);

        List<String> columnNames2 = CommonUtil.toList("id", "score");
        List<List<Object>> columns2 = new ArrayList<>();
        columns2.add(CommonUtil.toList((Object) null, 2, 3));
        columns2.add(CommonUtil.toList(10, 20, 30));
        Dataset dsWithNull2 = new RowDataset(columnNames2, columns2);

        Dataset result = dsWithNull1.rightJoin(dsWithNull2, "id", "id");
        assertNotNull(result);
        assertEquals(3, result.size());
    }

    @Test
    public void testComplexJoinScenarios() {
        final RowDataset dataset = createFiveRowCityDataset();
        Map<String, String> onColumns = new HashMap<>();
        onColumns.put("city", "city");

        Dataset selfJoined = dataset.innerJoin(dataset, onColumns);
        assertNotNull(selfJoined);
        assertTrue(selfJoined.size() > 0);

        List<String> rightColumns = CommonUtil.toList("city", "data");
        List<List<Object>> rightValues = new ArrayList<>();
        rightValues.add(CommonUtil.toList("Paris", "London"));
        rightValues.add(CommonUtil.toList("data1", "data2"));

        RowDataset noMatchRight = new RowDataset(rightColumns, rightValues);
        Dataset noMatchJoined = dataset.innerJoin(noMatchRight, "city", "city");
        assertEquals(0, noMatchJoined.size());

        Dataset leftJoinNoMatch = dataset.leftJoin(noMatchRight, "city", "city");
        assertEquals(5, leftJoinNoMatch.size());
    }

    @Test
    public void testConstructorBasic() {
        RowDataset ds = new RowDataset(columnNames, columnList);
        assertNotNull(ds);
        assertEquals(5, ds.size());
        assertEquals(4, ds.columnCount());
    }

    @Test
    public void testConstructorWithColumnNamesAndColumns() {
        final List<String> columnNames = Arrays.asList("id", "name", "age", "score");
        final List<List<Object>> columns = createThreeRowScoreColumns();
        RowDataset ds = new RowDataset(columnNames, columns);
        Assertions.assertNotNull(ds);
        Assertions.assertEquals(4, ds.columnCount());
        Assertions.assertEquals(3, ds.size());
    }

    @Test
    public void testConstructorWithDuplicateColumnNames() {
        List<String> dupNames = Arrays.asList("id", "name", "id");
        List<List<Object>> cols = Arrays.asList(Arrays.asList(1, 2), Arrays.asList("A", "B"), Arrays.asList(10, 20));
        assertThrows(IllegalArgumentException.class, () -> {
            new RowDataset(dupNames, cols);
        });
    }

    @Test
    public void testConstructorWithEmptyColumnName() {
        List<String> badNames = Arrays.asList("id", "", "age");
        List<List<Object>> cols = Arrays.asList(Arrays.asList(1, 2), Arrays.asList("A", "B"), Arrays.asList(10, 20));
        assertThrows(IllegalArgumentException.class, () -> {
            new RowDataset(badNames, cols);
        });
    }

    @Test
    public void testConstructorWithInconsistentColumnSizes() {
        List<List<Object>> badColumns = new ArrayList<>();
        badColumns.add(Arrays.asList(1, 2));
        badColumns.add(Arrays.asList("John", "Jane", "Bob"));

        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            new RowDataset(Arrays.asList("id", "name"), badColumns);
        });
    }

    @Test
    public void testConstructorWithMismatchedColumnSizes() {
        List<List<Object>> badCols = new ArrayList<>();
        badCols.add(new ArrayList<>(Arrays.asList(1, 2, 3)));
        badCols.add(new ArrayList<>(Arrays.asList("A", "B")));
        badCols.add(new ArrayList<>(Arrays.asList(10, 20, 30)));

        assertThrows(IllegalArgumentException.class, () -> {
            new RowDataset(columnNames, badCols);
        });
    }

    @Test
    public void testConstructorWithMismatchedSizes() {
        final List<List<Object>> columns = createThreeRowScoreColumns();
        List<String> shortColumnNames = Arrays.asList("id", "name");
        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            new RowDataset(shortColumnNames, columns);
        });
    }

    @Test
    public void testConstructorWithNullColumnList() {
        assertThrows(Exception.class, () -> {
            new RowDataset(columnNames, null);
        });
    }

    @Test
    public void testConstructorWithNullColumnNames() {
        assertThrows(Exception.class, () -> {
            new RowDataset(null, columnList);
        });
    }

    @Test
    public void testConstructorWithNullColumns() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            new RowDataset(columnNames, null);
        });
    }

    @Test
    public void testConstructorWithNullProperties() {
        RowDataset ds = new RowDataset(columnNames, columnList, null);
        assertNotNull(ds);
        assertNotNull(ds.getProperties());
        assertTrue(ds.getProperties().isEmpty());
    }

    @Test
    public void testConstructorWithProperties() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("source", "test");
        props.put("version", 1);
        RowDataset ds = new RowDataset(columnNames, columnList, props);
        assertNotNull(ds);
        assertEquals("test", ds.getProperties().get("source"));
        assertEquals(1, ds.getProperties().get("version"));
    }

    @Test
    public void testConstructorWithSingleRow() {
        List<List<Object>> singleRow = new ArrayList<>();
        singleRow.add(new ArrayList<>(Arrays.asList(1)));
        singleRow.add(new ArrayList<>(Arrays.asList("Alice")));
        singleRow.add(new ArrayList<>(Arrays.asList(25)));
        singleRow.add(new ArrayList<>(Arrays.asList(50000.0)));

        RowDataset ds = new RowDataset(columnNames, singleRow);
        assertEquals(1, ds.size());
        assertEquals(4, ds.columnCount());
    }

    @Test
    public void testContainsAllColumns() {
        assertTrue(dataset.containsAllColumns(Arrays.asList("id", "name")));
        assertTrue(dataset.containsAllColumns(Arrays.asList()));
        assertFalse(dataset.containsAllColumns(Arrays.asList("id", "nonexistent")));
    }

    @Test
    public void testContainsColumn() {
        assertTrue(dataset.containsColumn("id"));
        assertTrue(dataset.containsColumn("name"));
        assertFalse(dataset.containsColumn("nonexistent"));
        assertFalse(dataset.containsColumn("ID"));
    }

    @Test
    public void testConvertColumn() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        ds.convertColumn("id", String.class);
        assertEquals("1", ds.get(0, 0));
    }

    @Test
    public void testConvertColumns() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        Map<String, Class<?>> typeMap = new HashMap<>();
        typeMap.put("id", String.class);
        typeMap.put("age", String.class);
        ds.convertColumns(typeMap);
        assertEquals("1", ds.get(0, 0));
        assertEquals("25", ds.get(0, 2));
    }

    @Test
    public void testConvertColumns_EmptyMap_ReturnsEarly() {
        RowDataset ds = new RowDataset(new ArrayList<>(Arrays.asList("id")), new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList(1, 2)))));
        assertDoesNotThrow(() -> ds.convertColumns(new HashMap<>()));
        assertEquals(1, (int) ds.get(0, 0));
    }

    @Test
    public void testCopyColumn() {
        List<Object> names = dataset.copyColumn("name");
        assertNotNull(names);
        assertEquals(5, names.size());
        names.set(0, "Modified");
        assertEquals("Modified", names.get(0));
        assertEquals("Alice", dataset.get(0, 1));
    }

    // cube

    @Test
    public void testCube() {
        final RowDataset dataset = createFiveRowCityDataset();
        List<Dataset> cubes = dataset.cube(CommonUtil.toList("city", "name")).toList();

        assertNotNull(cubes);
        assertTrue(cubes.size() > 0);
    }

    @Test
    public void testCubeWithArrayCollector() {
        final RowDataset dataset = createFiveRowCityDataset();
        Collector<Object[], ?, Long> countCollector = Collectors.counting();
        List<Dataset> cubes = dataset.cube(CommonUtil.toList("city"), CommonUtil.toList("name"), "count", countCollector).toList();

        assertNotNull(cubes);
        assertTrue(cubes.size() > 0);
    }

    @Test
    public void testCubeWithCollector() {
        final RowDataset dataset = createFiveRowCityDataset();
        Collector<Object, ?, Long> countCollector = Collectors.counting();
        List<Dataset> cubes = dataset.cube(CommonUtil.toList("city"), "name", "count", countCollector).toList();

        assertNotNull(cubes);
        assertTrue(cubes.size() > 0);
    }

    @Test
    public void testCubeWithKeyExtractor() {
        final RowDataset dataset = createFiveRowCityDataset();
        Function<DisposableObjArray, String> keyExtractor = arr -> arr.get(0).toString();
        List<Dataset> cubes = dataset.cube(CommonUtil.toList("city"), keyExtractor).toList();

        assertNotNull(cubes);
        assertTrue(cubes.size() > 0);
    }

    @Test
    public void testCubeWithKeyExtractorAndCollector() {
        final RowDataset dataset = createFiveRowCityDataset();
        Function<DisposableObjArray, String> keyExtractor = arr -> arr.get(0).toString();
        Collector<Object, ?, Long> countCollector = Collectors.counting();
        List<Dataset> cubes = dataset.cube(CommonUtil.toList("city"), keyExtractor, "name", "count", countCollector).toList();

        assertNotNull(cubes);
        assertTrue(cubes.size() > 0);
    }

    @Test
    public void testCubeWithKeyExtractorAndRowType() {
        final RowDataset dataset = createFiveRowCityDataset();
        Function<DisposableObjArray, String> keyExtractor = arr -> arr.join(", ");
        List<Dataset> cubes = dataset.cube(CommonUtil.toList("city"), keyExtractor, CommonUtil.toList("name"), "names", List.class).toList();

        cubes.forEach(Dataset::println);

        assertNotNull(cubes);
        assertEquals(2, cubes.size());

        cubes = dataset.cube(CommonUtil.toList("city", "age"), keyExtractor, CommonUtil.toList("name"), "names", List.class).toList();

        cubes.forEach(Dataset::println);

        assertNotNull(cubes);
        assertEquals(4, cubes.size());

        dataset.groupBy(CommonUtil.toList("city", "age"), keyExtractor, CommonUtil.toList("name"), "names", List.class);
    }

    @Test
    public void testCurrentRowIndex() {
        assertEquals(0, dataset.currentRowIndex());
    }

    // difference

    @Test
    public void testDifference() {
        final RowDataset dataset = createFourRowCityDataset();
        List<String> otherColumnNames = Arrays.asList("id", "name", "age", "city");
        List<List<Object>> otherColumnList = new ArrayList<>();
        otherColumnList.add(Arrays.asList(2, 3, 5, 6));
        otherColumnList.add(Arrays.asList("Jane", "Bob", "Eve", "Frank"));
        otherColumnList.add(Arrays.asList(30, 35, 40, 45));
        otherColumnList.add(Arrays.asList("LA", "Chicago", "Miami", "Seattle"));

        RowDataset otherDataset = new RowDataset(otherColumnNames, otherColumnList);

        Dataset difference = N.difference(dataset, otherDataset);

        Assertions.assertEquals(2, difference.size());
    }

    @Test
    public void testDifferenceWithKeyColumns() {
        final RowDataset dataset = createFourRowCityDataset();
        List<String> otherColumnNames = Arrays.asList("id", "name", "age", "city");
        List<List<Object>> otherColumnList = new ArrayList<>();
        otherColumnList.add(Arrays.asList(1, 2));
        otherColumnList.add(Arrays.asList("Different", "Different"));
        otherColumnList.add(Arrays.asList(30, 35));
        otherColumnList.add(Arrays.asList("LA", "Chicago"));

        RowDataset otherDataset = new RowDataset(otherColumnNames, otherColumnList);

        Collection<String> keyColumns = Arrays.asList("id");
        Dataset difference = N.difference(dataset, otherDataset, keyColumns);

        Assertions.assertEquals(2, difference.size());
    }

    @Test
    public void testDifferenceWithRequireSameColumns() {
        final RowDataset dataset = createFourRowCityDataset();
        List<String> otherColumnNames = Arrays.asList("id", "name", "age", "city");
        List<List<Object>> otherColumnList = new ArrayList<>();
        otherColumnList.add(Arrays.asList(3, 4));
        otherColumnList.add(Arrays.asList("Bob", "Alice"));
        otherColumnList.add(Arrays.asList(35, 28));
        otherColumnList.add(Arrays.asList("Chicago", "Boston"));

        RowDataset otherDataset = new RowDataset(otherColumnNames, otherColumnList);

        Dataset difference = N.difference(dataset, otherDataset, true);

        Assertions.assertEquals(3, difference.size());
    }

    // divideColumn

    @Test
    public void testDivideColumn_clearsReusableOutputBufferBetweenRows() {
        // Pre-fix: a shared Object[] was reused without clearing, so slots not written on a later
        // row leaked values from the previous row.
        List<String> names = CommonUtil.toList("raw");
        List<List<Object>> cols = new ArrayList<>();
        cols.add(new ArrayList<>(CommonUtil.toList("a-b", "x")));
        RowDataset ds = new RowDataset(names, cols);
        ds.divideColumn("raw", Arrays.asList("left", "right"), (String val, Object[] output) -> {
            if (val.contains("-")) {
                String[] parts = val.split("-", 2);
                output[0] = parts[0];
                output[1] = parts[1];
            } else {
                output[0] = val; // deliberately leave output[1] unset
            }
        });
        assertEquals("a", ds.get(0, 0));
        assertEquals("b", ds.get(0, 1));
        assertEquals("x", ds.get(1, 0));
        assertNull(ds.get(1, 1), "unwritten output slot must not retain previous row value");
    }

    @Test
    public void testDivideColumn_WithBiConsumer_Advanced() {
        RowDataset ds = new RowDataset(new ArrayList<>(Arrays.asList("coords", "label")),
                new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList("1,2", "3,4")), new ArrayList<>(Arrays.asList("A", "B")))));

        ds.divideColumn("coords", Arrays.asList("x", "y"), (BiConsumer<Object, Object[]>) (val, output) -> {
            String[] parts = ((String) val).split(",");
            output[0] = Integer.parseInt(parts[0]);
            output[1] = Integer.parseInt(parts[1]);
        });

        assertTrue(ds.containsColumn("x"));
        assertTrue(ds.containsColumn("y"));
        assertFalse(ds.containsColumn("coords"));
        assertEquals(1, (Integer) ds.get(0, ds.getColumnIndex("x")));
        assertEquals(2, (Integer) ds.get(0, ds.getColumnIndex("y")));
    }

    @Test
    public void testDivideColumn_WithBiConsumer_EmptyNewColumnNames_ThrowsIllegalArgument() {
        RowDataset ds = new RowDataset(new ArrayList<>(Arrays.asList("id", "val")),
                new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList(1)), new ArrayList<>(Arrays.asList("abc")))));
        assertThrows(IllegalArgumentException.class, () -> ds.divideColumn("val", new ArrayList<>(), (BiConsumer<Object, Object[]>) (v, arr) -> {
        }));
    }

    @Test
    public void testDivideColumn_WithBiConsumer_OverlappingNames_ThrowsIllegalArgument() {
        RowDataset ds = new RowDataset(new ArrayList<>(Arrays.asList("id", "val")),
                new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList(1)), new ArrayList<>(Arrays.asList("abc")))));
        assertThrows(IllegalArgumentException.class, () -> ds.divideColumn("val", Arrays.asList("id", "x"), (BiConsumer<Object, Object[]>) (v, arr) -> {
            arr[0] = "a";
            arr[1] = "b";
        }));
    }

    @Test
    public void testDivideColumn_WithFunction() {
        RowDataset ds = new RowDataset(new ArrayList<>(Arrays.asList("fullname", "age")),
                new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList("John Doe", "Jane Smith")), new ArrayList<>(Arrays.asList(30, 25)))));

        ds.divideColumn("fullname", Arrays.asList("first", "last"), (Function<Object, ? extends List<?>>) val -> Arrays.asList(((String) val).split(" ")));

        assertTrue(ds.containsColumn("first"));
        assertTrue(ds.containsColumn("last"));
        assertFalse(ds.containsColumn("fullname"));
        assertEquals("John", ds.get(0, ds.getColumnIndex("first")));
        assertEquals("Doe", ds.get(0, ds.getColumnIndex("last")));
    }

    @Test
    public void testDivideColumn_WithFunction_EmptyNewColumnNames_ThrowsIllegalArgument() {
        RowDataset ds = new RowDataset(new ArrayList<>(Arrays.asList("id", "val")),
                new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList(1)), new ArrayList<>(Arrays.asList("a,b")))));
        assertThrows(IllegalArgumentException.class,
                () -> ds.divideColumn("val", new ArrayList<>(), (Function<Object, ? extends List<?>>) v -> Arrays.asList(((String) v).split(","))));
    }

    @Test
    public void testDivideColumn_WithFunction_OverlappingNames_ThrowsIllegalArgument() {
        RowDataset ds = new RowDataset(new ArrayList<>(Arrays.asList("id", "val")),
                new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList(1)), new ArrayList<>(Arrays.asList("a,b")))));
        // "id" already exists in dataset
        assertThrows(IllegalArgumentException.class,
                () -> ds.divideColumn("val", Arrays.asList("id", "x"), (Function<Object, ? extends List<?>>) v -> Arrays.asList("a", "b")));
    }

    @Test
    public void testDivideColumn_WithFunction_WrongCountFromFunc_ThrowsIllegalArgument() {
        RowDataset ds = new RowDataset(new ArrayList<>(Arrays.asList("id", "val")),
                new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList(1)), new ArrayList<>(Arrays.asList("a,b")))));
        // func returns 1 element but expects 2 new columns
        assertThrows(IllegalArgumentException.class,
                () -> ds.divideColumn("val", Arrays.asList("x", "y"), (Function<Object, ? extends List<?>>) v -> Arrays.asList("onlyone")));
    }

    @Test
    public void testDivideColumnWithBiConsumer() {
        List<String> names = CommonUtil.toList("fullName");
        List<List<Object>> cols = new ArrayList<>();
        cols.add(new ArrayList<>(CommonUtil.toList("John Doe", "Jane Smith")));
        RowDataset ds = new RowDataset(names, cols);
        ds.divideColumn("fullName", Arrays.asList("firstName", "lastName"), (String fullName, Object[] output) -> {
            String[] parts = fullName.split(" ");
            output[0] = parts[0];
            output[1] = parts[1];
        });
        assertEquals("John", ds.get(0, 0));
        assertEquals("Doe", ds.get(0, 1));
    }

    @Test
    public void testDivideColumnWithFunction() {
        List<String> names = CommonUtil.toList("fullName");
        List<List<Object>> cols = new ArrayList<>();
        cols.add(new ArrayList<>(CommonUtil.toList("John Doe", "Jane Smith")));
        RowDataset ds = new RowDataset(names, cols);
        ds.divideColumn("fullName", CommonUtil.toList("firstName", "lastName"), (String fullName) -> CommonUtil.toList(fullName.split(" ")));
        assertTrue(ds.containsColumn("firstName"));
        assertTrue(ds.containsColumn("lastName"));
        assertFalse(ds.containsColumn("fullName"));
        assertEquals("John", ds.get(0, 0));
        assertEquals("Doe", ds.get(0, 1));
    }

    @Test
    public void testDivideColumnWithTuple2() {
        final RowDataset dataset = createThreeRowScoreDataset();
        dataset.addColumn("pair", Arrays.asList("X|Y", "A|B", "M|N"));
        dataset.divideColumn("pair", new Tuple2<>("first", "second"), (BiConsumer<String, Pair<Object, Object>>) (val, output) -> {
            String[] parts = val.split("\\|");
            output.setLeft(parts[0]);
            output.setRight(parts[1]);
        });

        Assertions.assertEquals("X", dataset.get(0, dataset.getColumnIndex("first")));
        Assertions.assertEquals("Y", dataset.get(0, dataset.getColumnIndex("second")));
    }

    @Test
    public void testDivideColumnWithTuple2BiConsumer() {
        RowDataset ds = new RowDataset(new ArrayList<>(Arrays.asList("full", "extra")),
                new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList("John-Doe", "Jane-Smith")), new ArrayList<>(Arrays.asList(1, 2)))));

        ds.divideColumn("full", Tuple.of("first", "last"), (BiConsumer<Object, com.landawn.abacus.util.Pair<Object, Object>>) (val, output) -> {
            String[] parts = ((String) val).split("-");
            output.set(parts[0], parts[1]);
        });

        assertTrue(ds.columnNames().contains("first"));
        assertTrue(ds.columnNames().contains("last"));
        assertEquals("John", ds.get(0, ds.getColumnIndex("first")));
        assertEquals("Doe", ds.get(0, ds.getColumnIndex("last")));
    }

    @Test
    public void testDivideColumnWithTuple3() {
        final RowDataset dataset = createThreeRowScoreDataset();
        dataset.addColumn("triple", Arrays.asList("A-B-C", "X-Y-Z", "1-2-3"));
        dataset.divideColumn("triple", new Tuple3<>("p1", "p2", "p3"), (BiConsumer<String, Triple<Object, Object, Object>>) (val, output) -> {
            String[] parts = val.split("-");
            output.setLeft(parts[0]);
            output.setMiddle(parts[1]);
            output.setRight(parts[2]);
        });

        Assertions.assertEquals("A", dataset.get(0, dataset.getColumnIndex("p1")));
        Assertions.assertEquals("B", dataset.get(0, dataset.getColumnIndex("p2")));
        Assertions.assertEquals("C", dataset.get(0, dataset.getColumnIndex("p3")));
    }

    @Test
    public void testDivideColumnWithTuple3BiConsumer() {
        RowDataset ds = new RowDataset(new ArrayList<>(Arrays.asList("date", "extra")),
                new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList("2024-01-15", "2024-06-20")), new ArrayList<>(Arrays.asList(1, 2)))));

        ds.divideColumn("date", Tuple.of("year", "month", "day"), (BiConsumer<Object, Triple<Object, Object, Object>>) (val, output) -> {
            String[] parts = ((String) val).split("-");
            output.set(parts[0], parts[1], parts[2]);
        });

        assertTrue(ds.columnNames().contains("year"));
        assertTrue(ds.columnNames().contains("month"));
        assertTrue(ds.columnNames().contains("day"));
    }

    @Test
    public void testEmptyFilterUsesDefaultMissingPropertyPolicy() {
        final Dataset empty = Dataset.empty().copy();
        empty.setProperties(Map.of("source", "empty"));
        final Dataset strict = empty.withMissingPropertyPolicy(Dataset.MissingPropertyPolicy.ERROR);
        final Dataset filtered = strict.filter(row -> {
            throw new AssertionError("An empty dataset must not invoke its filter");
        });

        assertEquals(Map.of("source", "empty"), filtered.getProperties());
        assertEquals(0, filtered.columnCount());
        filtered.addColumn("unknown", List.of(1));
        assertEquals(1, filtered.toList(OnlyIdBean20260906.class).size());

        final Dataset copied = strict.copy();
        copied.addColumn("unknown", List.of(1));
        assertThrows(IllegalArgumentException.class, () -> copied.toList(OnlyIdBean20260906.class));
    }

    @Test
    public void testEmptyDatasetOperations() {
        Dataset result1 = emptyDs.rightJoin(ds1, "col1", "id");
        assertEquals(ds1.size(), result1.size());

        Dataset result2 = emptyDs.fullJoin(ds1, "col1", "id");
        assertEquals(ds1.size(), result2.size());

        assertThrows(IllegalArgumentException.class, () -> emptyDs.union(ds1));
        assertThrows(IllegalArgumentException.class, () -> emptyDs.intersect(ds1));

        Dataset emptyDataset = CommonUtil.newEmptyDataset(ds1.columnNames());
        Dataset result3 = emptyDataset.union(ds1);
        assertTrue(result3.size() >= 0);
        Dataset result4 = emptyDataset.intersect(ds1);
        assertEquals(0, result4.size());
    }

    // firstRow

    @Test
    public void testFirstRow() {
        Optional<Object[]> firstRow = dataset.firstRow();
        assertTrue(firstRow.isPresent());
        assertEquals(1, firstRow.get()[0]);
    }

    @Test
    public void testFirstRowAsClass() {
        final RowDataset dataset = createThreeRowScoreDataset();
        Optional<TestBean> firstRow = dataset.firstRow(TestBean.class);
        Assertions.assertTrue(firstRow.isPresent());
        Assertions.assertEquals("John", firstRow.get().name);
    }

    @Test
    public void testFirstRowEmpty() {
        Optional<Object[]> firstRow = emptyDataset.firstRow();
        assertFalse(firstRow.isPresent());
    }

    @Test
    public void testFirstRowWithColumns() {
        final RowDataset dataset = createThreeRowScoreDataset();
        Optional<TestBean> firstRow = dataset.firstRow(Arrays.asList("name", "age"), TestBean.class);
        Assertions.assertTrue(firstRow.isPresent());
        Assertions.assertEquals("John", firstRow.get().name);
        Assertions.assertEquals(25, firstRow.get().age);
    }

    @Test
    public void testFirstRowWithColumnsAndSupplier() {
        final RowDataset ds = createThreeRowScoreDataset();
        Optional<Map<String, Object>> row = ds.firstRow(Arrays.asList("name", "age"), (IntFunction<Map<String, Object>>) size -> new HashMap<>());
        assertTrue(row.isPresent());
        assertEquals("John", row.get().get("name"));
    }

    @Test
    public void testFirstRowWithSupplier() {
        final RowDataset dataset = createThreeRowScoreDataset();
        Optional<List<Object>> firstRow = dataset.firstRow((IntFunction<List<Object>>) ArrayList::new);
        Assertions.assertTrue(firstRow.isPresent());
        Assertions.assertEquals(4, firstRow.get().size());
    }

    @Test
    public void testFlatMapMultipleColumns() {
        final RowDataset dataset = createFiveRowCityDataset();
        Function<DisposableObjArray, Collection<String>> mapper = arr -> CommonUtil.toList(arr.get(0).toString(), arr.get(1).toString());
        Dataset flatMapped = dataset.flatMapColumns(CommonUtil.toList("name", "city"), "values", CommonUtil.toList("id"), mapper);

        assertNotNull(flatMapped);
        assertEquals(10, flatMapped.size());
        assertTrue(flatMapped.containsColumn("values"));
        assertTrue(flatMapped.containsColumn("id"));
    }

    @Test
    public void testFlatMapSingleColumn() {
        final RowDataset dataset = createFiveRowCityDataset();
        Function<Object, Collection<String>> mapper = name -> CommonUtil.toList(((String) name).toLowerCase(), ((String) name).toUpperCase());
        Dataset flatMapped = dataset.flatMapColumn("name", "variations", "id", mapper);

        assertNotNull(flatMapped);
        assertEquals(10, flatMapped.size());
        assertTrue(flatMapped.containsColumn("variations"));
        assertTrue(flatMapped.containsColumn("id"));
    }

    @Test
    public void testFlatMapSingleColumnWithMultipleCopying() {
        final RowDataset dataset = createFiveRowCityDataset();
        Function<Object, Collection<Integer>> mapper = age -> CommonUtil.toList((Integer) age, (Integer) age + 10);
        Dataset flatMapped = dataset.flatMapColumn("age", "ages", CommonUtil.toList("id", "name"), mapper);

        assertNotNull(flatMapped);
        assertEquals(10, flatMapped.size());
        assertTrue(flatMapped.containsColumn("ages"));
        assertTrue(flatMapped.containsColumn("id"));
        assertTrue(flatMapped.containsColumn("name"));
    }

    @Test
    public void testFlatMapTuple2() {
        final RowDataset dataset = createFiveRowCityDataset();
        BiFunction<Object, Object, Collection<String>> mapper = (name, age) -> CommonUtil.toList(name + "-young", name + "-old");
        Dataset flatMapped = dataset.flatMapColumns(Tuple.of("name", "age"), "status", CommonUtil.toList("id"), mapper);

        assertNotNull(flatMapped);
        assertEquals(10, flatMapped.size());
        assertTrue(flatMapped.containsColumn("status"));
        assertTrue(flatMapped.containsColumn("id"));
    }

    @Test
    public void testFlatMapTuple3() {
        final RowDataset dataset = createFiveRowCityDataset();
        TriFunction<Object, Object, Object, Collection<String>> mapper = (id, name, age) -> CommonUtil.toList("ID" + id, "NAME" + name, "AGE" + age);
        Dataset flatMapped = dataset.flatMapColumns(Tuple.of("id", "name", "age"), "tags", CommonUtil.toList("city"), mapper);

        assertNotNull(flatMapped);
        assertEquals(15, flatMapped.size());
        assertTrue(flatMapped.containsColumn("tags"));
        assertTrue(flatMapped.containsColumn("city"));
    }

    // forEach

    @Test
    public void testForEach() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        final int[] count = { 0 };
        ds.forEach(row -> {
            assertNotNull(row);
            assertEquals(4, row.length());
            count[0]++;
        });
        assertEquals(5, count[0]);
    }

    @Test
    public void testForEach_WithTuple2_RangeAndFromIndex() {
        List<String> names = new ArrayList<>();
        dataset.forEach(1, 3, Tuple.of("id", "name"), (id, name) -> names.add(name.toString()));

        assertEquals(2, names.size());
        assertEquals("Bob", names.get(0));
        assertEquals("Charlie", names.get(1));
    }

    @Test
    public void testForEach_WithTuple3_RangeAndFromIndex() {
        List<String> results = new ArrayList<>();
        dataset.forEach(0, 2, Tuple.of("id", "name", "age"), (id, name, age) -> results.add(id + ":" + name));

        assertEquals(2, results.size());
        assertEquals("1:Alice", results.get(0));
    }

    @Test
    public void testForEachReverseOrder() {
        final RowDataset ds = createThreeRowScoreDataset();
        List<String> results = new ArrayList<>();
        ds.forEach(2, -1, (DisposableObjArray arr) -> {
            results.add(arr.get(1).toString());
        });

        assertEquals(3, results.size());
        assertEquals("Bob", results.get(0));
        assertEquals("Jane", results.get(1));
        assertEquals("John", results.get(2));
    }

    @Test
    public void testForEachWithColumnNames() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        final int[] count = { 0 };
        ds.forEach(Arrays.asList("id", "name"), row -> {
            assertNotNull(row);
            assertEquals(2, row.length());
            count[0]++;
        });
        assertEquals(5, count[0]);
    }

    @Test
    public void testForEachWithColumns() {
        final RowDataset dataset = createThreeRowScoreDataset();
        List<String> results = new ArrayList<>();
        dataset.forEach(Arrays.asList("name", "age"), (DisposableObjArray arr) -> {
            results.add(arr.get(0) + "-" + arr.get(1));
        });

        Assertions.assertEquals(3, results.size());
        Assertions.assertEquals("John-25", results.get(0));
    }

    @Test
    public void testForEachWithRange() {
        final RowDataset dataset = createThreeRowScoreDataset();
        List<String> results = new ArrayList<>();
        dataset.forEach(1, 3, (DisposableObjArray arr) -> {
            results.add(arr.get(1).toString());
        });

        Assertions.assertEquals(2, results.size());
        Assertions.assertEquals("Jane", results.get(0));
        Assertions.assertEquals("Bob", results.get(1));
    }

    @Test
    public void testForEachWithRangeAndColumns() {
        final RowDataset ds = createThreeRowScoreDataset();
        List<String> results = new ArrayList<>();
        ds.forEach(0, 2, Arrays.asList("name", "age"), (DisposableObjArray arr) -> {
            results.add(arr.get(0) + "-" + arr.get(1));
        });

        assertEquals(2, results.size());
        assertEquals("John-25", results.get(0));
        assertEquals("Jane-30", results.get(1));
    }

    @Test
    public void testForEachWithRangeAndTuple2() {
        final RowDataset ds = createThreeRowScoreDataset();
        List<String> results = new ArrayList<>();
        ds.forEach(1, 3, Tuple.of("name", "age"), (Throwables.BiConsumer<String, Integer, RuntimeException>) (name, age) -> results.add(name + ":" + age));

        assertEquals(2, results.size());
        assertEquals("Jane:30", results.get(0));
        assertEquals("Bob:35", results.get(1));
    }

    @Test
    public void testForEachWithRangeAndTuple3() {
        final RowDataset ds = createThreeRowScoreDataset();
        List<String> results = new ArrayList<>();
        ds.forEach(0, 2, new Tuple3<>("id", "name", "age"),
                (Throwables.TriConsumer<Integer, String, Integer, RuntimeException>) (id, name, age) -> results.add(id + ":" + name + ":" + age));

        assertEquals(2, results.size());
        assertEquals("1:John:25", results.get(0));
        assertEquals("2:Jane:30", results.get(1));
    }

    @Test
    public void testForEachWithTuple2() {
        final RowDataset dataset = createThreeRowScoreDataset();
        List<String> results = new ArrayList<>();
        dataset.forEach(Tuple.of("name", "age"), (name, age) -> results.add(name + " is " + age));

        Assertions.assertEquals(3, results.size());
        Assertions.assertEquals("John is 25", results.get(0));
    }

    @Test
    public void testForEachWithTuple3() {
        final RowDataset dataset = createThreeRowScoreDataset();
        List<String> results = new ArrayList<>();
        dataset.forEach(new Tuple3<>("id", "name", "age"), (TriConsumer<Integer, String, Integer>) (id, name, age) -> results.add(id + ":" + name + ":" + age));

        Assertions.assertEquals(3, results.size());
        Assertions.assertEquals("1:John:25", results.get(0));
    }

    @Test
    public void testFullJoinWithSingleColumnName() {
        Dataset result = ds1.fullJoin(ds2, "id", "id");

        assertNotNull(result);
        assertEquals(4, result.size());

        assertTrue(result.containsColumn("id"));
        assertTrue(result.containsColumn("name"));
        assertTrue(result.containsColumn("age"));
        assertTrue(result.containsColumn("city"));
        assertTrue(result.containsColumn("salary"));

        assertEquals(1, (Integer) result.moveToRow(0).get("id"));
        assertEquals("Alice", result.moveToRow(0).get("name"));
        assertEquals(25, (Integer) result.moveToRow(0).get("age"));
        assertNull(result.moveToRow(0).get("city"));
        assertNull(result.moveToRow(0).get("salary"));
    }

    // G066-01: multi-key groupBy/distinctBy keep their groups (duplicates and null keys) with plain key arrays.
    @Test
    public void testGroupBy_multiKeyIdentityPaths_pinned() {
        final Dataset ds = perfG066Left();
        final List<String> keys = Arrays.asList("k1", "k2");

        final Dataset keysOnly = ds.groupBy(keys);
        assertEquals(Arrays.asList("a", "a", "b", null), keysOnly.copyColumn("k1"));
        assertEquals(Arrays.asList(1, 2, 1, null), keysOnly.copyColumn("k2"));

        final Dataset collected = ds.groupBy(keys, "v", "vs", Collectors.toList());
        assertEquals(Arrays.asList("a", "a", "b", null), collected.copyColumn("k1"));
        assertEquals(Arrays.asList(Arrays.asList("x", "w"), Arrays.asList("y"), Arrays.asList("z"), Arrays.asList("n", "m")), collected.copyColumn("vs"));

        final Dataset mapped = ds.groupBy(keys, Arrays.asList("id", "v"), "rows", (Function<DisposableObjArray, String>) a -> a.get(0) + ":" + a.get(1),
                Collectors.toList());
        assertEquals(Arrays.asList(Arrays.asList("1:x", "4:w"), Arrays.asList("2:y"), Arrays.asList("3:z"), Arrays.asList("5:n", "6:m")),
                mapped.copyColumn("rows"));

        final Dataset typed = ds.groupBy(keys, Arrays.asList("id", "v"), "rows", List.class);
        assertEquals(Arrays.asList(Arrays.asList(Arrays.asList(1, "x"), Arrays.asList(4, "w")), Arrays.asList(Arrays.asList(2, "y")),
                Arrays.asList(Arrays.asList(3, "z")), Arrays.asList(Arrays.asList(5, "n"), Arrays.asList(6, "m"))), typed.copyColumn("rows"));

        assertEquals(Arrays.asList(1, 2, 3, 5), ds.distinctBy(keys).copyColumn("id"));

        final Dataset union = ds.unionBy(perfG066Right(), keys);
        assertEquals(Arrays.asList("id", "k1", "k2", "v", "r"), union.columnNames());
        assertEquals(Arrays.asList(1, 2, 3, 5, null), union.copyColumn("id"));
        assertEquals(Arrays.asList("a", "a", "b", null, "c"), union.copyColumn("k1"));
        assertEquals(Arrays.asList(null, null, null, null, "R3"), union.copyColumn("r"));

        // The same results a second time: nothing was left in a shared pool that could leak between calls.
        assertEquals(keysOnly, ds.groupBy(keys));
        assertEquals(collected, ds.groupBy(keys, "v", "vs", Collectors.toList()));
    }

    @Test
    public void testMultipleGroupByScenarios() {
        final RowDataset dataset = createFiveRowCityDataset();

        Dataset countGrouped = dataset.groupBy("city", "name", "count", Collectors.counting());
        assertNotNull(countGrouped);

        Dataset listGrouped = dataset.groupBy("city", "age", "ages", Collectors.toList());
        assertNotNull(listGrouped);

        Dataset avgGrouped = dataset.groupBy("city", "age", "avgAge", Collectors.averagingInt(o -> (Integer) o));
        assertNotNull(avgGrouped);

        Collector<Object, ?, String> joiningCollector = Collectors.mapping(Object::toString, Collectors.joining(","));
        Dataset joinedGrouped = dataset.groupBy("city", "name", "names", joiningCollector);
        assertNotNull(joinedGrouped);
        assertTrue(joinedGrouped.containsColumn("names"));
    }

    // innerJoin

    @Test
    public void testInnerJoinGeneratesUniqueNamesForChainedColumnCollisions() {
        final RowDataset left = new RowDataset(new ArrayList<>(Arrays.asList("id", "id_2")),
                new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList(1)), new ArrayList<>(Arrays.asList("left")))));
        final RowDataset right = new RowDataset(new ArrayList<>(Arrays.asList("id", "id_2")),
                new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList(1)), new ArrayList<>(Arrays.asList("right")))));

        final Dataset joined = left.innerJoin(right, "id", "id");

        assertEquals(Arrays.asList("id", "id_2", "id_3", "id_2_2"), joined.columnNames());
        assertEquals(1, joined.size());
        assertEquals(1, (Integer) joined.get(0, joined.getColumnIndex("id_3")));
        assertEquals("right", joined.get(0, joined.getColumnIndex("id_2_2")));
    }

    @Test
    public void testInnerJoinMultipleColumns() {
        final RowDataset dataset = createFiveRowCityDataset();
        List<String> rightColumns = CommonUtil.toList("city", "age", "salary");
        List<List<Object>> rightValues = new ArrayList<>();
        rightValues.add(CommonUtil.toList("NYC", "LA", "NYC"));
        rightValues.add(CommonUtil.toList(25, 30, 35));
        rightValues.add(CommonUtil.toList(50000, 60000, 70000));

        RowDataset right = new RowDataset(rightColumns, rightValues);

        Map<String, String> onColumns = new HashMap<>();
        onColumns.put("city", "city");
        onColumns.put("age", "age");

        Dataset joined = dataset.innerJoin(right, onColumns);

        assertNotNull(joined);
        assertTrue(joined.containsColumn("salary"));
    }

    @Test
    public void testInnerJoinSingleColumn() {
        final RowDataset dataset = createFiveRowCityDataset();
        List<String> rightColumns = CommonUtil.toList("city", "country");
        List<List<Object>> rightValues = new ArrayList<>();
        rightValues.add(CommonUtil.toList("NYC", "LA", "Chicago"));
        rightValues.add(CommonUtil.toList("USA", "USA", "USA"));

        RowDataset right = new RowDataset(rightColumns, rightValues);

        Dataset joined = dataset.innerJoin(right, "city", "city");

        assertNotNull(joined);
        assertEquals(5, joined.size());
        assertTrue(joined.containsColumn("country"));
    }

    @Test
    public void testInnerJoinWithCollectionSupplier() {
        final RowDataset dataset = createFiveRowCityDataset();
        List<String> rightColumns = CommonUtil.toList("city", "tag");
        List<List<Object>> rightValues = new ArrayList<>();
        rightValues.add(CommonUtil.toList("NYC", "NYC", "LA"));
        rightValues.add(CommonUtil.toList("tag1", "tag2", "tag3"));

        RowDataset right = new RowDataset(rightColumns, rightValues);

        Map<String, String> onColumns = new HashMap<>();
        onColumns.put("city", "city");

        IntFunction<List<Object>> collSupplier = size -> new ArrayList<>(size);
        Dataset joined = dataset.innerJoin(right, onColumns, "tags", Object[].class, collSupplier);

        assertNotNull(joined);
        assertTrue(joined.containsColumn("tags"));
    }

    @Test
    public void testInnerJoinWithNewColumn() {
        final RowDataset dataset = createFiveRowCityDataset();
        List<String> rightColumns = CommonUtil.toList("city", "info");
        List<List<Object>> rightValues = new ArrayList<>();
        rightValues.add(CommonUtil.toList("NYC", "LA", "Chicago"));
        rightValues.add(CommonUtil.toList("Big Apple", "City of Angels", "Windy City"));

        RowDataset right = new RowDataset(rightColumns, rightValues);

        Map<String, String> onColumns = new HashMap<>();
        onColumns.put("city", "city");

        Dataset joined = dataset.innerJoin(right, onColumns, "cityInfo", Object[].class);

        assertNotNull(joined);
        assertTrue(joined.containsColumn("cityInfo"));
    }

    @Test
    public void testInPlaceUpdatesAllowCellWritesFromCallback() {
        final Dataset ds = Dataset.rows(Arrays.asList("a", "b"), new Object[][] { { 1, "x" }, { 2, "y" }, { 3, "z" } });

        // Writing a cell is not a structural modification, so the update still completes.
        ds.updateColumn("a", v -> {
            ds.set(0, 1, "touched");
            return ((Integer) v) + 1;
        });

        assertEquals(Arrays.asList(2, 3, 4), ds.copyColumn("a"));
        assertEquals("touched", ds.get(0, 1));
    }

    // intersection

    @Test
    public void testIntersection() {
        final RowDataset dataset = createFourRowCityDataset();
        List<String> otherColumnNames = Arrays.asList("id", "name", "age", "city");
        List<List<Object>> otherColumnList = new ArrayList<>();
        otherColumnList.add(Arrays.asList(2, 3, 5, 6));
        otherColumnList.add(Arrays.asList("Jane", "Bob", "Eve", "Frank"));
        otherColumnList.add(Arrays.asList(30, 35, 40, 45));
        otherColumnList.add(Arrays.asList("LA", "Chicago", "Miami", "Seattle"));

        RowDataset otherDataset = new RowDataset(otherColumnNames, otherColumnList);

        Dataset intersection = N.intersection(dataset, otherDataset);

        Assertions.assertEquals(2, intersection.size());
    }

    @Test
    public void testIntersectionWithKeyColumns() {
        final RowDataset dataset = createFourRowCityDataset();
        List<String> otherColumnNames = Arrays.asList("id", "name", "age", "city");
        List<List<Object>> otherColumnList = new ArrayList<>();
        otherColumnList.add(Arrays.asList(1, 2, 5, 6));
        otherColumnList.add(Arrays.asList("Different", "Different", "Eve", "Frank"));
        otherColumnList.add(Arrays.asList(30, 35, 40, 45));
        otherColumnList.add(Arrays.asList("LA", "Chicago", "Miami", "Seattle"));

        RowDataset otherDataset = new RowDataset(otherColumnNames, otherColumnList);

        Collection<String> keyColumns = Arrays.asList("id");
        Dataset intersection = N.intersection(dataset, otherDataset, keyColumns);

        Assertions.assertEquals(2, intersection.size());
    }

    @Test
    public void testIntersectionWithRequireSameColumns() {
        final RowDataset dataset = createFourRowCityDataset();
        List<String> otherColumnNames = Arrays.asList("id", "name", "age", "city");
        List<List<Object>> otherColumnList = new ArrayList<>();
        otherColumnList.add(Arrays.asList(2, 3));
        otherColumnList.add(Arrays.asList("Jane", "Bob"));
        otherColumnList.add(Arrays.asList(30, 35));
        otherColumnList.add(Arrays.asList("LA", "Chicago"));

        RowDataset otherDataset = new RowDataset(otherColumnNames, otherColumnList);

        Dataset intersection = N.intersection(dataset, otherDataset, true);

        Assertions.assertEquals(2, intersection.size());
    }

    @Test
    public void testInvalidColumnOperations() {
        assertThrows(IllegalArgumentException.class, () -> {
            ds1.rightJoin(ds2, "invalid_column", "id");
        });

        assertThrows(IllegalArgumentException.class, () -> {
            ds1.rightJoin(ds2, "id", "invalid_column");
        });

        Map<String, String> invalidMap = new HashMap<>();
        invalidMap.put("invalid_column", "id");

        assertThrows(IllegalArgumentException.class, () -> {
            ds1.rightJoin(ds2, invalidMap);
        });
    }

    // isNull

    @Test
    public void testIsNull() {
        final RowDataset dataset = createThreeRowScoreDataset();
        dataset.moveToRow(0);
        dataset.set(0, null);
        Assertions.assertTrue(dataset.isNull(0));
        Assertions.assertTrue(dataset.isNull("id"));
        Assertions.assertFalse(dataset.isNull(1));
        Assertions.assertFalse(dataset.isNull("name"));
    }

    @Test
    public void testIsNullByColumnIndex() {
        List<List<Object>> cols = copyColumnList();
        cols.get(1).set(0, null);
        RowDataset ds = new RowDataset(columnNames, cols);
        ds.moveToRow(0);
        assertTrue(ds.isNull(1));
        ds.moveToRow(1);
        assertFalse(ds.isNull(1));
    }

    @Test
    public void testIsNullByColumnName() {
        List<List<Object>> cols = copyColumnList();
        cols.get(1).set(0, null);
        RowDataset ds = new RowDataset(columnNames, cols);
        ds.moveToRow(0);
        assertTrue(ds.isNull("name"));
        ds.moveToRow(1);
        assertFalse(ds.isNull("name"));
    }

    @Test
    public void testIsNullByRowAndColumn() {
        List<List<Object>> cols = copyColumnList();
        cols.get(1).set(0, null);
        RowDataset ds = new RowDataset(columnNames, cols);
        assertTrue(ds.isNull(0, 1));
        assertFalse(ds.isNull(1, 1));
    }

    @Test
    public void testIsNullWithRowAndColumn() {
        final RowDataset dataset = createThreeRowScoreDataset();
        dataset.set(0, 0, null);
        Assertions.assertTrue(dataset.isNull(0, 0));
        Assertions.assertFalse(dataset.isNull(0, 1));
    }

    // iterator

    @Test
    public void testBiIterator() {
        final RowDataset dataset = createThreeRowScoreDataset();
        BiIterator<String, Integer> iter = dataset.iterator("name", "age");
        Assertions.assertTrue(iter.hasNext());

        Pair<String, Integer> pair = iter.next();
        Assertions.assertEquals("John", pair.left());
        Assertions.assertEquals(25, pair.right());
    }

    @Test
    public void testBiIteratorNoRange() {
        final RowDataset ds = createThreeRowScoreDataset();
        BiIterator<Integer, String> iter = ds.iterator("id", "name");
        List<String> results = new ArrayList<>();
        iter.forEachRemaining((id, name) -> results.add(id + ":" + name));
        assertEquals(3, results.size());
        assertEquals("1:John", results.get(0));
    }

    @Test
    public void testBiIteratorWithRange() {
        final RowDataset dataset = createThreeRowScoreDataset();
        BiIterator<String, Integer> iter = dataset.iterator(1, 3, "name", "age");
        Assertions.assertTrue(iter.hasNext());

        Pair<String, Integer> pair = iter.next();
        Assertions.assertEquals("Jane", pair.left());
        Assertions.assertEquals(30, pair.right());
    }

    @Test
    public void testIterator() {
        BiIterator<Integer, String> iter = dataset.iterator("id", "name");
        assertNotNull(iter);
        assertTrue(iter.hasNext());
        Pair<Integer, String> first = iter.next();
        assertEquals(1, first.left().intValue());
        assertEquals("Alice", first.right());
    }

    @Test
    public void testTriIterator() {
        TriIterator<Integer, String, Integer> iter = dataset.iterator("id", "name", "age");
        assertNotNull(iter);
        assertTrue(iter.hasNext());
        Triple<Integer, String, Integer> first = iter.next();
        assertEquals(1, first.left().intValue());
        assertEquals("Alice", first.middle());
        assertEquals(25, first.right().intValue());
    }

    @Test
    public void testTriIteratorNoRange() {
        final RowDataset ds = createThreeRowScoreDataset();
        TriIterator<Integer, String, Integer> iter = ds.iterator("id", "name", "age");
        List<String> results = new ArrayList<>();
        iter.forEachRemaining((id, name, age) -> results.add(id + ":" + name + ":" + age));
        assertEquals(3, results.size());
        assertEquals("1:John:25", results.get(0));
    }

    @Test
    public void testTriIteratorWithRange() {
        final RowDataset dataset = createThreeRowScoreDataset();
        TriIterator<Integer, String, Integer> iter = dataset.iterator(0, 2, "id", "name", "age");

        int count = 0;
        while (iter.hasNext()) {
            iter.next();
            count++;
        }
        Assertions.assertEquals(2, count);
    }

    // G066-01/G066-02: multi-key and single-key joins, with duplicate, null and unmatched keys on both sides.
    @Test
    public void testJoins_multiKeyAndRightColumnPaths_pinned() {
        final Dataset left = perfG066Left();
        final Dataset right = perfG066Right();
        final Map<String, String> on2 = perfG066On("k1", "k2");
        final Map<String, String> on1 = perfG066On("k1");

        final Dataset inner = left.innerJoin(right, on2);
        assertEquals(Arrays.asList("id", "k1", "k2", "v", "k1_2", "k2_2", "r"), inner.columnNames());
        assertEquals(Arrays.asList(1, 1, 4, 4, 5, 6), inner.copyColumn("id"));
        assertEquals(Arrays.asList("R1", "R2", "R1", "R2", "R4", "R4"), inner.copyColumn("r"));

        final Dataset leftJoined = left.leftJoin(right, on2);
        assertEquals(Arrays.asList(1, 1, 2, 3, 4, 4, 5, 6), leftJoined.copyColumn("id"));
        assertEquals(Arrays.asList("R1", "R2", null, null, "R1", "R2", "R4", "R4"), leftJoined.copyColumn("r"));

        final Dataset rightJoined = left.rightJoin(right, on2);
        assertEquals(Arrays.asList(1, 4, 1, 4, null, 5, 6), rightJoined.copyColumn("id"));
        assertEquals(Arrays.asList("R1", "R1", "R2", "R2", "R3", "R4", "R4"), rightJoined.copyColumn("r"));
        assertEquals(Arrays.asList("a", "a", "a", "a", "c", null, null), rightJoined.copyColumn("k1_2"));

        final Dataset rightJoined1 = left.rightJoin(right, on1);
        assertEquals(Arrays.asList(1, 2, 4, 1, 2, 4, null, 5, 6), rightJoined1.copyColumn("id"));
        assertEquals(Arrays.asList("R1", "R1", "R1", "R2", "R2", "R2", "R3", "R4", "R4"), rightJoined1.copyColumn("r"));
        assertEquals(Arrays.asList(1, 1, 1, 1, 1, 1, 9, null, null), rightJoined1.copyColumn("k2_2"));

        final Dataset full = left.fullJoin(right, on2);
        assertEquals(Arrays.asList(1, 1, 2, 3, 4, 4, 5, 6, null), full.copyColumn("id"));
        assertEquals(Arrays.asList("R1", "R2", null, null, "R1", "R2", "R4", "R4", "R3"), full.copyColumn("r"));
        assertEquals(Arrays.asList(1, 1, null, null, 1, 1, null, null, 9), full.copyColumn("k2_2"));

        final Dataset full1 = left.fullJoin(right, on1);
        assertEquals(Arrays.asList(1, 1, 2, 2, 3, 4, 4, 5, 6, null), full1.copyColumn("id"));
        assertEquals(Arrays.asList("R1", "R2", "R1", "R2", null, "R1", "R2", "R4", "R4", "R3"), full1.copyColumn("r"));

        // Self join through the resolved right-hand columns.
        final Dataset selfFull = left.fullJoin(left, perfG066On("id"));
        assertEquals(Arrays.asList(1, 2, 3, 4, 5, 6), selfFull.copyColumn("id_2"));
        assertEquals(left.copyColumn("v"), selfFull.copyColumn("v_2"));
    }

    // G066-01: multi-key joins that build a new row-typed column, with and without a collection per left row.
    @Test
    public void testJoins_multiKeyNewColumnPaths_pinned() {
        final Dataset left = perfG066Left();
        final Dataset right = perfG066Right();
        final Map<String, String> on2 = perfG066On("k1", "k2");
        final List<Object> r1 = Arrays.asList("a", 1, "R1");
        final List<Object> r2 = Arrays.asList("a", 1, "R2");
        final List<Object> r3 = Arrays.asList("c", 9, "R3");
        final List<Object> r4 = Arrays.asList(null, null, "R4");

        final Dataset inner = left.innerJoin(right, on2, "rr", List.class);
        assertEquals(Arrays.asList(1, 1, 4, 4, 5, 6), inner.copyColumn("id"));
        assertEquals(Arrays.asList(r1, r2, r1, r2, r4, r4), inner.copyColumn("rr"));

        final Dataset leftJoined = left.leftJoin(right, on2, "rr", List.class);
        assertEquals(Arrays.asList(1, 1, 2, 3, 4, 4, 5, 6), leftJoined.copyColumn("id"));
        assertEquals(Arrays.asList(r1, r2, null, null, r1, r2, r4, r4), leftJoined.copyColumn("rr"));

        final Dataset rightJoined = left.rightJoin(right, on2, "rr", List.class);
        assertEquals(Arrays.asList(1, 4, 1, 4, null, 5, 6), rightJoined.copyColumn("id"));
        assertEquals(Arrays.asList(r1, r1, r2, r2, r3, r4, r4), rightJoined.copyColumn("rr"));

        final Dataset full = left.fullJoin(right, on2, "rr", List.class);
        assertEquals(Arrays.asList(1, 1, 2, 3, 4, 4, 5, 6, null), full.copyColumn("id"));
        assertEquals(Arrays.asList(r1, r2, null, null, r1, r2, r4, r4, r3), full.copyColumn("rr"));

        final IntFunction<List<Object>> supplier = ArrayList::new;

        final Dataset innerColl = left.innerJoin(right, on2, "rr", List.class, supplier);
        assertEquals(Arrays.asList(1, 4, 5, 6), innerColl.copyColumn("id"));
        assertEquals(Arrays.asList(Arrays.asList(r1, r2), Arrays.asList(r1, r2), Arrays.asList(r4), Arrays.asList(r4)), innerColl.copyColumn("rr"));

        final Dataset leftColl = left.leftJoin(right, on2, "rr", List.class, supplier);
        assertEquals(Arrays.asList(1, 2, 3, 4, 5, 6), leftColl.copyColumn("id"));
        assertEquals(Arrays.asList(Arrays.asList(r1, r2), null, null, Arrays.asList(r1, r2), Arrays.asList(r4), Arrays.asList(r4)), leftColl.copyColumn("rr"));

        final Dataset rightColl = left.rightJoin(right, on2, "rr", List.class, supplier);
        assertEquals(Arrays.asList(1, 4, null, 5, 6), rightColl.copyColumn("id"));
        assertEquals(Arrays.asList(Arrays.asList(r1, r2), Arrays.asList(r1, r2), Arrays.asList(r3), Arrays.asList(r4), Arrays.asList(r4)),
                rightColl.copyColumn("rr"));

        final Dataset fullColl = left.fullJoin(right, on2, "rr", List.class, supplier);
        assertEquals(Arrays.asList(1, 2, 3, 4, 5, 6, null), fullColl.copyColumn("id"));
        assertEquals(Arrays.asList(Arrays.asList(r1, r2), null, null, Arrays.asList(r1, r2), Arrays.asList(r4), Arrays.asList(r4), Arrays.asList(r3)),
                fullColl.copyColumn("rr"));
    }

    @Test
    public void testJoinValidatesNewColumnArgumentsBeforeLookingForMatches() {
        final RowDataset rightWithoutMatches = new RowDataset(new ArrayList<>(Arrays.asList("id")),
                new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList(100)))));
        final Map<String, String> onColumns = CommonUtil.asMap("id", "id");

        assertThrows(IllegalArgumentException.class, () -> dataset.innerJoin(rightWithoutMatches, onColumns, "joined", String.class));
        assertThrows(IllegalArgumentException.class, () -> dataset.innerJoin(rightWithoutMatches, onColumns, "", Object[].class));
        assertThrows(IllegalArgumentException.class, () -> dataset.innerJoin(rightWithoutMatches, onColumns, "joined", null));
    }

    @Test
    public void testLargeDatasetOperations() {
        int size = 1000;
        List<String> columnNames = CommonUtil.toList("id", "value", "category");
        List<List<Object>> columnValues = new ArrayList<>();

        List<Object> ids = new ArrayList<>();
        List<Object> values = new ArrayList<>();
        List<Object> categories = new ArrayList<>();

        for (int i = 0; i < size; i++) {
            ids.add(i);
            values.add(i % 100);
            categories.add("CAT" + (i % 10));
        }

        columnValues.add(ids);
        columnValues.add(values);
        columnValues.add(categories);

        RowDataset largeDs = new RowDataset(columnNames, columnValues);

        largeDs.parallelSortBy("value");
        List<Object> sortedValues = largeDs.getColumn("value");
        for (int i = 1; i < sortedValues.size(); i++) {
            assertTrue(((Integer) sortedValues.get(i - 1)) <= ((Integer) sortedValues.get(i)));
        }

        Dataset grouped = largeDs.groupBy("category", "value", "sum", Collectors.summingInt(o -> (Integer) o));
        assertEquals(10, grouped.size());

        Dataset top = largeDs.topBy("value", 10);
        assertEquals(10, top.size());
    }

    // lastRow

    @Test
    public void testLastRow() {
        Optional<Object[]> lastRow = dataset.lastRow();
        assertTrue(lastRow.isPresent());
        assertEquals(5, lastRow.get()[0]);
    }

    @Test
    public void testLastRowAsClass() {
        final RowDataset dataset = createThreeRowScoreDataset();
        Optional<TestBean> lastRow = dataset.lastRow(TestBean.class);
        Assertions.assertTrue(lastRow.isPresent());
        Assertions.assertEquals("Bob", lastRow.get().name);
    }

    @Test
    public void testLastRowEmpty() {
        Optional<Object[]> lastRow = emptyDataset.lastRow();
        assertFalse(lastRow.isPresent());
    }

    @Test
    public void testLastRowWithColumns() {
        final RowDataset dataset = createThreeRowScoreDataset();
        Optional<TestBean> lastRow = dataset.lastRow(Arrays.asList("name", "age"), TestBean.class);
        Assertions.assertTrue(lastRow.isPresent());
        Assertions.assertEquals("Bob", lastRow.get().name);
        Assertions.assertEquals(35, lastRow.get().age);
    }

    @Test
    public void testLastRowWithColumnsAndSupplier() {
        final RowDataset ds = createThreeRowScoreDataset();
        Optional<Map<String, Object>> row = ds.lastRow(Arrays.asList("name", "age"), (IntFunction<Map<String, Object>>) size -> new HashMap<>());
        assertTrue(row.isPresent());
        assertEquals("Bob", row.get().get("name"));
    }

    @Test
    public void testLastRowWithSupplier() {
        final RowDataset dataset = createThreeRowScoreDataset();
        Optional<List<Object>> lastRow = dataset.lastRow((IntFunction<List<Object>>) ArrayList::new);
        Assertions.assertTrue(lastRow.isPresent());
        Assertions.assertEquals(4, lastRow.get().size());
    }

    // leftJoin

    @Test
    public void testLeftJoinMultipleColumns() {
        final RowDataset dataset = createFiveRowCityDataset();
        List<String> rightColumns = CommonUtil.toList("city", "age", "bonus");
        List<List<Object>> rightValues = new ArrayList<>();
        rightValues.add(CommonUtil.toList("NYC", "LA"));
        rightValues.add(CommonUtil.toList(25, 30));
        rightValues.add(CommonUtil.toList(1000, 2000));

        RowDataset right = new RowDataset(rightColumns, rightValues);

        Map<String, String> onColumns = new HashMap<>();
        onColumns.put("city", "city");
        onColumns.put("age", "age");

        Dataset joined = dataset.leftJoin(right, onColumns);

        assertNotNull(joined);
        assertEquals(5, joined.size());
    }

    @Test
    public void testLeftJoinSingleColumn() {
        final RowDataset dataset = createFiveRowCityDataset();
        List<String> rightColumns = CommonUtil.toList("city", "country");
        List<List<Object>> rightValues = new ArrayList<>();
        rightValues.add(CommonUtil.toList("NYC", "LA"));
        rightValues.add(CommonUtil.toList("USA", "USA"));

        RowDataset right = new RowDataset(rightColumns, rightValues);

        Dataset joined = dataset.leftJoin(right, "city", "city");

        assertNotNull(joined);
        assertEquals(5, joined.size());
        assertTrue(joined.containsColumn("country"));
    }

    @Test
    public void testLeftJoinWithCollectionSupplier() {
        final RowDataset dataset = createFiveRowCityDataset();
        List<String> rightColumns = CommonUtil.toList("city", "feature");
        List<List<Object>> rightValues = new ArrayList<>();
        rightValues.add(CommonUtil.toList("NYC", "NYC", "LA"));
        rightValues.add(CommonUtil.toList("feature1", "feature2", "feature3"));

        RowDataset right = new RowDataset(rightColumns, rightValues);

        Map<String, String> onColumns = new HashMap<>();
        onColumns.put("city", "city");

        IntFunction<Set<Object>> collSupplier = size -> new HashSet<>(size);
        Dataset joined = dataset.leftJoin(right, onColumns, "features", Object[].class, collSupplier);

        assertNotNull(joined);
        assertEquals(5, joined.size());
        assertTrue(joined.containsColumn("features"));
    }

    @Test
    public void testLeftJoinWithNewColumn() {
        final RowDataset dataset = createFiveRowCityDataset();
        List<String> rightColumns = CommonUtil.toList("city", "population");
        List<List<Object>> rightValues = new ArrayList<>();
        rightValues.add(CommonUtil.toList("NYC", "LA"));
        rightValues.add(CommonUtil.toList(8000000, 4000000));

        RowDataset right = new RowDataset(rightColumns, rightValues);

        Map<String, String> onColumns = new HashMap<>();
        onColumns.put("city", "city");

        Dataset joined = dataset.leftJoin(right, onColumns, "cityData", Object[].class);

        assertNotNull(joined);
        assertEquals(5, joined.size());
        assertTrue(joined.containsColumn("cityData"));
    }

    @Test
    public void testLeftJoinWithSingleColumnName() {
        Dataset result = ds1.leftJoin(ds2, "id", "id");

        assertNotNull(result);
        assertEquals(3, result.size());
        assertTrue(result.containsColumn("id"));
        assertTrue(result.containsColumn("name"));
        assertTrue(result.containsColumn("age"));
        assertTrue(result.containsColumn("city"));
        assertTrue(result.containsColumn("salary"));

        assertEquals(1, (Integer) result.moveToRow(0).get("id"));
        assertEquals("Alice", result.moveToRow(0).get("name"));
        assertEquals(25, (Integer) result.moveToRow(0).get("age"));
        assertNull(result.moveToRow(0).get("city"));
        assertNull(result.moveToRow(0).get("salary"));

        assertEquals(2, (Integer) result.moveToRow(1).get("id"));
        assertEquals("Bob", result.moveToRow(1).get("name"));
        assertEquals(30, (Integer) result.moveToRow(1).get("age"));
        assertEquals("New York", result.moveToRow(1).get("city"));
        assertEquals(50000, (Integer) result.moveToRow(1).get("salary"));

        assertEquals(3, (Integer) result.moveToRow(2).get("id"));
        assertEquals("Charlie", result.moveToRow(2).get("name"));
        assertEquals(35, (Integer) result.moveToRow(2).get("age"));
        assertEquals("London", result.moveToRow(2).get("city"));
        assertEquals(60000, (Integer) result.moveToRow(2).get("salary"));
    }

    // merge

    @Test
    public void testMerge() {
        RowDataset ds1 = new RowDataset(columnNames, copyColumnList());
        RowDataset ds2 = new RowDataset(columnNames, copyColumnList());
        int originalSize = ds1.size();
        ds1.merge(ds2);
        assertEquals(originalSize * 2, ds1.size());
    }

    @Test
    public void testMergeMultipleDatasets() {
        Collection<Dataset> ds = CommonUtil.toList(ds1, ds2, emptyDs);
        Dataset result = CommonUtil.merge(ds);

        assertNotNull(result);
        assertEquals(ds1.size() + ds2.size() + emptyDs.size(), result.size());
    }

    @Test
    public void testMergeWithColumnNames() {
        Collection<String> columnNames = CommonUtil.toList("id", "city");
        Dataset result = ds1.copy();
        result.merge(ds2, columnNames);

        assertNotNull(result);
        assertEquals(ds1.size() + ds2.size(), result.size());
    }

    @Test
    public void testMergeWithDifferentColumns() {
        RowDataset ds1 = new RowDataset(columnNames, copyColumnList());
        List<String> otherNames = Arrays.asList("id", "name", "department");
        List<List<Object>> otherCols = new ArrayList<>();
        otherCols.add(new ArrayList<>(Arrays.asList(6, 7)));
        otherCols.add(new ArrayList<>(Arrays.asList("Frank", "Grace")));
        otherCols.add(new ArrayList<>(Arrays.asList("IT", "HR")));
        RowDataset ds2 = new RowDataset(otherNames, otherCols);

        ds1.merge(ds2, Arrays.asList("id", "name"));
        assertEquals(7, ds1.size());
        assertTrue(ds1.containsColumn("id"));
        assertTrue(ds1.containsColumn("name"));
    }

    @Test
    public void testMergeWithNullOrEmptySelectColumnNamesThrowsIllegalArgument() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        RowDataset other = new RowDataset(new ArrayList<>(Arrays.asList("id")), new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList(9)))));

        assertThrows(IllegalArgumentException.class, () -> ds.merge(other, (Collection<String>) null));
        assertThrows(IllegalArgumentException.class, () -> ds.merge(other, new ArrayList<>()));
        assertThrows(IllegalArgumentException.class, () -> ds.merge(other, 0, 1, null));
        assertThrows(IllegalArgumentException.class, () -> ds.merge(other, 0, 1, new ArrayList<>()));
    }

    @Test
    public void testMergeWithRange() {
        RowDataset target = new RowDataset(new ArrayList<>(Arrays.asList("id", "name")),
                new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList(1, 2)), new ArrayList<>(Arrays.asList("A", "B")))));
        RowDataset source = new RowDataset(new ArrayList<>(Arrays.asList("id", "name")),
                new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList(3, 4, 5)), new ArrayList<>(Arrays.asList("C", "D", "E")))));

        target.merge(source, 1, 3, Arrays.asList("id", "name"));
        assertEquals(4, target.size());
        assertEquals(4, (int) target.get(2, 0));
        assertEquals("E", target.get(3, 1));
    }

    @Test
    public void testMergeWithRangeAndNewColumns() {
        RowDataset target = new RowDataset(new ArrayList<>(Arrays.asList("id", "name")),
                new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList(1, 2)), new ArrayList<>(Arrays.asList("A", "B")))));
        RowDataset source = new RowDataset(new ArrayList<>(Arrays.asList("id", "city")),
                new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList(3, 4, 5)), new ArrayList<>(Arrays.asList("NYC", "LA", "SF")))));

        target.merge(source, 0, 2, Arrays.asList("id", "city"));
        assertEquals(4, target.size());
        assertTrue(target.containsColumn("city"));
        assertEquals("NYC", target.get(2, target.getColumnIndex("city")));
        assertNull(target.get(0, target.getColumnIndex("city")));
    }

    @Test
    public void testMergeWithSameColumnsRequired() {
        assertThrows(IllegalArgumentException.class, () -> {
            ds1.merge(ds2, true);
        });
    }

    @Test
    public void testMergeWithSelectColumnNamesNotInOtherThrowsIllegalArgument() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        RowDataset other = new RowDataset(new ArrayList<>(Arrays.asList("id", "city")),
                new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList(9)), new ArrayList<>(Arrays.asList("NYC")))));
        int sizeBefore = ds.size();
        int columnCountBefore = ds.columnCount();

        // "name" exists in this dataset but not in `other`: must throw instead of silently appending null-filled data.
        assertThrows(IllegalArgumentException.class, () -> ds.merge(other, Arrays.asList("id", "name")));
        // "country" exists in neither Dataset.
        assertThrows(IllegalArgumentException.class, () -> ds.merge(other, 0, 1, Arrays.asList("country")));

        // The failed merges must not have modified this dataset.
        assertEquals(sizeBefore, ds.size());
        assertEquals(columnCountBefore, ds.columnCount());
    }

    @Test
    public void testMergeWithZeroColumnOtherIsStillNoOp() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        RowDataset zeroColumns = new RowDataset(new ArrayList<>(), new ArrayList<>());
        int sizeBefore = ds.size();
        int columnCountBefore = ds.columnCount();

        ds.merge(zeroColumns);

        assertEquals(sizeBefore, ds.size());
        assertEquals(columnCountBefore, ds.columnCount());
    }

    @Test
    public void testMerge_MergesPropertiesFromOtherDataset() {
        Map<String, Object> leftProps = new LinkedHashMap<>();
        leftProps.put("source", "left");
        Map<String, Object> rightProps = new LinkedHashMap<>();
        rightProps.put("source", "right");
        rightProps.put("version", 2);

        RowDataset left = new RowDataset(new ArrayList<>(Arrays.asList("id")), new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList(1)))), leftProps);
        RowDataset right = new RowDataset(new ArrayList<>(Arrays.asList("id")), new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList(2)))), rightProps);

        left.append(right);

        assertEquals(2, left.size());
        assertEquals("right", left.getProperties().get("source"));
        assertEquals(2, left.getProperties().get("version"));
    }

    @Test
    public void testNullHandling() {
        List<String> columnNames = CommonUtil.toList("col1", "col2");
        List<List<Object>> columnValues = new ArrayList<>();
        columnValues.add(CommonUtil.toList("A", null, "B"));
        columnValues.add(CommonUtil.toList(1, 2, null));

        RowDataset ds = new RowDataset(columnNames, columnValues);

        String xml = ds.toXml();
        assertNotNull(xml);
        assertTrue(xml.contains("null"));

        String csv = ds.toCsv();
        assertNotNull(csv);

        Dataset filtered = ds.filter("col1", obj -> obj != null);
        assertEquals(2, filtered.size());

        Dataset grouped = ds.groupBy("col1", "col2", "values", Collectors.toList());
        assertNotNull(grouped);

        ds.sortBy("col1");
        assertEquals(3, ds.size());
    }

    @Test
    public void testParallelOperationsConsistency() {
        int size = 100;
        List<Object> values = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            values.add(i);
        }

        List<String> columnNames = CommonUtil.toList("value");
        List<List<Object>> columnValues = CommonUtil.toList(values);
        RowDataset largeDs = new RowDataset(columnNames, columnValues);

        Dataset seqCopy = largeDs.copy();
        Dataset parCopy = largeDs.copy();

        seqCopy.sortBy("value", Comparator.reverseOrder());
        parCopy.parallelSortBy("value", Comparator.reverseOrder());

        for (int i = 0; i < size; i++) {
            assertEquals((Object) seqCopy.moveToRow(i).get("value"), (Object) parCopy.moveToRow(i).get("value"));
        }
    }

    // pivot

    @Test
    public void testPivotWithMultipleAggregateColumns() {
        List<String> columnNames = CommonUtil.toList("row", "col", "val1", "val2");
        List<List<Object>> columnValues = new ArrayList<>();
        columnValues.add(CommonUtil.toList("A", "A", "B", "B"));
        columnValues.add(CommonUtil.toList("X", "Y", "X", "Y"));
        columnValues.add(CommonUtil.toList(1, 2, 3, 4));
        columnValues.add(CommonUtil.toList(5, 6, 7, 8));

        RowDataset ds = new RowDataset(columnNames, columnValues);
        Collector<Object[], ?, String> joiningCollector = Collectors.mapping(arr -> arr[0] + "-" + arr[1], Collectors.joining(","));

        Sheet<String, String, String> pivot = ds.pivot("row", "col", CommonUtil.toList("val1", "val2"), joiningCollector);

        assertNotNull(pivot);
        assertEquals(2, pivot.rowKeySet().size());
        assertEquals(2, pivot.columnKeySet().size());
    }

    @Test
    public void testPivotWithRowMapper() {
        List<String> columnNames = CommonUtil.toList("row", "col", "val1", "val2");
        List<List<Object>> columnValues = new ArrayList<>();
        columnValues.add(CommonUtil.toList("A", "A", "B", "B"));
        columnValues.add(CommonUtil.toList("X", "Y", "X", "Y"));
        columnValues.add(CommonUtil.toList(1, 2, 3, 4));
        columnValues.add(CommonUtil.toList(5, 6, 7, 8));

        RowDataset ds = new RowDataset(columnNames, columnValues);
        Function<DisposableObjArray, Integer> rowMapper = arr -> (Integer) arr.get(0) + (Integer) arr.get(1);
        Collector<Integer, ?, Integer> sumCollector = Collectors.summingInt(Integer::intValue);

        Sheet<String, String, Integer> pivot = ds.pivot("row", "col", CommonUtil.toList("val1", "val2"), rowMapper, sumCollector);

        assertNotNull(pivot);
        assertEquals(2, pivot.rowKeySet().size());
        assertEquals(2, pivot.columnKeySet().size());
    }

    @Test
    public void testPivotWithSingleAggregateColumn() {
        List<String> columnNames = CommonUtil.toList("row", "col", "value");
        List<List<Object>> columnValues = new ArrayList<>();
        columnValues.add(CommonUtil.toList("A", "A", "B", "B"));
        columnValues.add(CommonUtil.toList("X", "Y", "X", "Y"));
        columnValues.add(CommonUtil.toList(1, 2, 3, 4));

        RowDataset ds = new RowDataset(columnNames, columnValues);
        Collector<Object, ?, Integer> sumCollector = Collectors.summingInt(o -> (Integer) o);

        Sheet<String, String, Integer> pivot = ds.pivot("row", "col", "value", sumCollector);

        assertNotNull(pivot);
        assertEquals(2, pivot.rowKeySet().size());
        assertEquals(2, pivot.columnKeySet().size());
    }

    @Test
    public void testPrepend() {
        RowDataset ds1 = new RowDataset(columnNames, copyColumnList());
        RowDataset ds2 = new RowDataset(columnNames, copyColumnList());
        Object firstValue = ds1.get(0, 0);
        ds1.prepend(ds2);
        assertNotNull(ds1.get(ds2.size(), 0));
    }

    @Test
    public void testPrependAppendMergeWithNullOtherThrowsIllegalArgument() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());

        assertThrows(IllegalArgumentException.class, () -> ds.prepend(null));
        assertThrows(IllegalArgumentException.class, () -> ds.append(null));
        assertThrows(IllegalArgumentException.class, () -> ds.merge((Dataset) null));
        assertThrows(IllegalArgumentException.class, () -> ds.merge(null, false));
        assertThrows(IllegalArgumentException.class, () -> ds.merge(null, Arrays.asList("id")));
        assertThrows(IllegalArgumentException.class, () -> ds.merge(null, 0, 0, Arrays.asList("id")));
    }

    // G113-03: multi-key removeDuplicateRowsBy keeps the first row of each key (deep array equality, nulls, many keys).
    @Test
    public void testRemoveDuplicateRowsBy_multiKeyIdentityPath_pinned() {
        // int[] and BigInteger cells are not "simple" keys, so the Wrapper key-array path runs.
        final Dataset ds = Dataset.rows(Arrays.asList("id", "k1", "k2"),
                new Object[][] { { 1, new int[] { 1 }, java.math.BigInteger.ONE }, { 2, new int[] { 1 }, java.math.BigInteger.ONE },
                        { 3, new int[] { 1 }, java.math.BigInteger.TEN }, { 4, null, null }, { 5, new int[] { 2 }, java.math.BigInteger.ONE },
                        { 6, null, null }, { 7, new int[] { 1 }, java.math.BigInteger.TEN } });
        ds.removeDuplicateRowsBy(Arrays.asList("k1", "k2"));
        assertEquals(Arrays.asList(1, 3, 4, 5), ds.copyColumn("id"));

        // no duplicates: every row stays
        final Dataset distinct = Dataset.rows(Arrays.asList("id", "k1", "k2"),
                new Object[][] { { 1, java.math.BigInteger.ONE, "a" }, { 2, java.math.BigInteger.ONE, "b" }, { 3, java.math.BigInteger.TEN, "a" } });
        distinct.removeDuplicateRowsBy(Arrays.asList("k1", "k2"));
        assertEquals(Arrays.asList(1, 2, 3), distinct.copyColumn("id"));

        // more distinct keys than the object-array pool holds, each duplicated once
        final Object[][] rows = new Object[400][];

        for (int i = 0; i < rows.length; i++) {
            rows[i] = new Object[] { i, java.math.BigInteger.valueOf(i % 200), i % 200 };
        }

        final Dataset many = Dataset.rows(Arrays.asList("id", "k1", "k2"), rows);
        many.removeDuplicateRowsBy(Arrays.asList("k1", "k2"));
        assertEquals(200, many.size());
        assertEquals(0, (Integer) many.copyColumn("id").get(0));
        assertEquals(199, (Integer) many.copyColumn("id").get(199));

        // the same again on a fresh copy gives the same result
        final Dataset again = Dataset.rows(Arrays.asList("id", "k1", "k2"), rows);
        again.removeDuplicateRowsBy(Arrays.asList("k1", "k2"));
        assertEquals(many, again);

        // non-identity key extractor (scratch array handed to the callback) is unchanged
        final Dataset extracted = Dataset.rows(Arrays.asList("id", "k1", "k2"), new Object[][] { { 1, java.math.BigInteger.ONE, "a" },
                { 2, java.math.BigInteger.ONE, "A" }, { 3, java.math.BigInteger.TEN, "a" }, { 4, java.math.BigInteger.ONE, "b" } });
        extracted.removeDuplicateRowsBy(Arrays.asList("k1", "k2"), a -> a.get(0) + "|" + ((String) a.get(1)).toLowerCase());
        assertEquals(Arrays.asList(1, 3, 4), extracted.copyColumn("id"));
    }

    @Test
    public void testRenameAllColumnsWithFunction() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        ds.renameColumns(name -> "col_" + name);
        assertEquals("col_id", ds.getColumnName(0));
        assertEquals("col_name", ds.getColumnName(1));
        assertEquals("col_age", ds.getColumnName(2));
        assertEquals("col_salary", ds.getColumnName(3));
    }

    // renameColumn

    @Test
    public void testRenameColumn() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        ds.renameColumn("id", "identifier");
        assertEquals("identifier", ds.getColumnName(0));
        assertTrue(ds.containsColumn("identifier"));
        assertFalse(ds.containsColumn("id"));
    }

    @Test
    public void testRenameColumnNonExistent() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        assertThrows(IllegalArgumentException.class, () -> {
            ds.renameColumn("nonexistent", "newName");
        });
    }

    @Test
    public void testRenameColumnRejectsNullOrEmptyNewName() {
        final RowDataset dataset = createThreeRowScoreDataset();

        assertThrows(IllegalArgumentException.class, () -> dataset.renameColumn("id", null));
        assertThrows(IllegalArgumentException.class, () -> dataset.renameColumn("id", ""));
        assertEquals(Arrays.asList("id", "name", "age", "score"), dataset.columnNames());
    }

    @Test
    public void testRenameColumnsFrozen() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        ds.freeze();
        assertThrows(IllegalStateException.class, () -> {
            ds.renameColumn("id", "identifier");
        });
    }

    @Test
    public void testRenameColumnToExistingName() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        assertThrows(IllegalArgumentException.class, () -> {
            ds.renameColumn("id", "name");
        });
    }

    @Test
    public void testRenameColumnToSameName() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        ds.renameColumn("id", "id");
        assertEquals("id", ds.getColumnName(0));
    }

    @Test
    public void testRenameColumnWithExistingName() {
        final RowDataset dataset = createThreeRowScoreDataset();
        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            dataset.renameColumn("id", "name");
        });
    }

    @Test
    public void testRenameColumnWithInvalidName() {
        final RowDataset dataset = createThreeRowScoreDataset();
        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            dataset.renameColumn("invalid", "new_name");
        });
    }

    @Test
    public void testRenameColumnWithSameName() {
        final RowDataset dataset = createThreeRowScoreDataset();
        dataset.renameColumn("id", "id");
        Assertions.assertTrue(dataset.containsColumn("id"));
    }

    // renameColumns

    @Test
    public void testRenameColumns() {
        final RowDataset dataset = createThreeRowScoreDataset();
        Map<String, String> oldNewNames = new HashMap<>();
        oldNewNames.put("id", "user_id");
        oldNewNames.put("name", "user_name");

        dataset.renameColumns(oldNewNames);
        Assertions.assertTrue(dataset.containsColumn("user_id"));
        Assertions.assertTrue(dataset.containsColumn("user_name"));
        Assertions.assertFalse(dataset.containsColumn("id"));
        Assertions.assertFalse(dataset.containsColumn("name"));
    }

    @Test
    public void testRenameColumns_CollectionFunction_EmptySelection() {
        final RowDataset ds = new RowDataset(new ArrayList<>(Arrays.asList("id")), new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList(1, 2)))));

        // renameColumns(Collection, Function) is one of the strict column-selection methods, so an empty or
        // null selection is rejected rather than silently ignored - matching copy(), toList() and the set ops.
        assertThrows(IllegalArgumentException.class, () -> ds.renameColumns(new ArrayList<>(), s -> s + "_new"));
        assertThrows(IllegalArgumentException.class, () -> ds.renameColumns((Collection<String>) null, s -> s + "_new"));
        assertTrue(ds.containsColumn("id"));

        // ...but an empty selection is still the full (empty) column set on a Dataset that has no columns,
        // which is what keeps renameColumns(Function) working there.
        final RowDataset noColumns = new RowDataset(new ArrayList<>(), new ArrayList<>());
        assertDoesNotThrow(() -> noColumns.renameColumns(new ArrayList<>(), s -> s + "_new"));
        assertDoesNotThrow(() -> noColumns.renameColumns(s -> s + "_new"));
    }

    @Test
    public void testRenameColumns_Map_NewNameAlreadyExists_ThrowsIllegalArgument() {
        RowDataset ds = new RowDataset(new ArrayList<>(Arrays.asList("id", "name")),
                new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList(1)), new ArrayList<>(Arrays.asList("A")))));
        Map<String, String> renameMap = new LinkedHashMap<>();
        renameMap.put("id", "name"); // "name" already exists and it's a different column
        assertThrows(IllegalArgumentException.class, () -> ds.renameColumns(renameMap));
    }

    @Test
    public void testRenameColumnsValidatesAllNewNamesBeforeMutation() {
        final RowDataset dataset = createThreeRowScoreDataset();
        final Map<String, String> renameMap = new LinkedHashMap<>();
        renameMap.put("id", "identifier");
        renameMap.put("name", "");

        assertThrows(IllegalArgumentException.class, () -> dataset.renameColumns(renameMap));
        assertEquals(Arrays.asList("id", "name", "age", "score"), dataset.columnNames());
    }

    @Test
    public void testRenameColumnsWithDuplicateNewNames() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        Map<String, String> renameMap = new HashMap<>();
        renameMap.put("id", "sameName");
        renameMap.put("name", "sameName");
        assertThrows(IllegalArgumentException.class, () -> {
            ds.renameColumns(renameMap);
        });
    }

    @Test
    public void testRenameColumnsWithEmptyMap() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        ds.renameColumns(new HashMap<>());
        assertEquals("id", ds.getColumnName(0));
    }

    @Test
    public void testRenameColumnsWithFunction() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        ds.renameColumns(Arrays.asList("id", "name"), name -> name.toUpperCase());
        assertEquals("ID", ds.getColumnName(0));
        assertEquals("NAME", ds.getColumnName(1));
        assertEquals("age", ds.getColumnName(2));
    }

    @Test
    public void testRenameColumnsWithMap() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        Map<String, String> renameMap = new LinkedHashMap<>();
        renameMap.put("id", "identifier");
        renameMap.put("name", "fullName");
        ds.renameColumns(renameMap);
        assertEquals("identifier", ds.getColumnName(0));
        assertEquals("fullName", ds.getColumnName(1));
    }

    // replaceIf

    @Test
    public void testReplaceIf() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        ds.replaceIf(val -> val instanceof Integer && (Integer) val > 30, 999);
        assertEquals(25, (Integer) ds.get(0, 2));
        assertEquals(999, (Integer) ds.get(2, 2));
    }

    @Test
    public void testReplaceIfWithIntBiObjPredicate() {
        RowDataset ds = new RowDataset(new ArrayList<>(Arrays.asList("a", "b")),
                new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList(1, 2)), new ArrayList<>(Arrays.asList(3, 4)))));

        ds.replaceIf((com.landawn.abacus.util.function.IntBiObjPredicate<String, Object>) (rowIndex, columnName, value) -> {
            return value instanceof Integer && ((Integer) value) > 2;
        }, 99);

        assertEquals(1, (int) ds.get(0, 0));
        assertEquals(2, (int) ds.get(1, 0));
        assertEquals(99, (int) ds.get(0, 1));
        assertEquals(99, (int) ds.get(1, 1));
    }

    // rightJoin

    @Test
    public void testRightJoinWithCollectionSupplier() {
        Map<String, String> onColumnNames = new HashMap<>();
        onColumnNames.put("id", "id");

        List<String> columnNames = CommonUtil.toList("id", "value");
        List<List<Object>> columns = new ArrayList<>();
        columns.add(CommonUtil.toList(2, 2, 3));
        columns.add(CommonUtil.toList("X", "Y", "Z"));
        Dataset dsWithDuplicates = new RowDataset(columnNames, columns);

        Dataset result = ds1.rightJoin(dsWithDuplicates, onColumnNames, "values", List.class, ArrayList::new);

        assertNotNull(result);
        assertTrue(result.containsColumn("values"));
    }

    @Test
    public void testRightJoinWithEmptyRightDataset() {
        Dataset result = ds1.rightJoin(emptyDs, "id", "col1");

        assertNotNull(result);
        assertEquals(0, result.size());
    }

    @Test
    public void testRightJoinWithMap() {
        Map<String, String> onColumnNames = new HashMap<>();
        onColumnNames.put("id", "id");

        Dataset result = ds1.rightJoin(ds2, onColumnNames);

        assertNotNull(result);
        assertEquals(3, result.size());

        assertEquals(2, (Integer) result.moveToRow(0).get("id"));
        assertEquals("Bob", result.moveToRow(0).get("name"));
        assertEquals(30, (Integer) result.moveToRow(0).get("age"));
    }

    @Test
    public void testRightJoinWithMultipleColumns() {
        List<String> columnNames1 = CommonUtil.toList("id", "type", "value");
        List<List<Object>> columns1 = new ArrayList<>();
        columns1.add(CommonUtil.toList(1, 1, 2));
        columns1.add(CommonUtil.toList("A", "B", "A"));
        columns1.add(CommonUtil.toList(100, 200, 300));
        Dataset multiDs1 = new RowDataset(columnNames1, columns1);

        List<String> columnNames2 = CommonUtil.toList("id", "type", "score");
        List<List<Object>> columns2 = new ArrayList<>();
        columns2.add(CommonUtil.toList(1, 2, 3));
        columns2.add(CommonUtil.toList("A", "A", "B"));
        columns2.add(CommonUtil.toList(10, 20, 30));
        Dataset multiDs2 = new RowDataset(columnNames2, columns2);

        Map<String, String> onColumnNames = new HashMap<>();
        onColumnNames.put("id", "id");
        onColumnNames.put("type", "type");

        Dataset result = multiDs1.rightJoin(multiDs2, onColumnNames);

        assertNotNull(result);
        assertEquals(3, result.size());
    }

    @Test
    public void testRightJoinWithNewColumn() {
        Map<String, String> onColumnNames = new HashMap<>();
        onColumnNames.put("id", "id");

        Dataset result = ds1.rightJoin(ds2, onColumnNames, "rightData", Map.class);

        assertNotNull(result);
        assertEquals(3, result.size());
        assertTrue(result.containsColumn("rightData"));

        Map<String, Object> firstRightData = (Map<String, Object>) result.moveToRow(2).get("rightData");
        assertNotNull(firstRightData);
    }

    @Test
    public void testRightJoinWithSingleColumnName() {
        Dataset result = ds1.rightJoin(ds2, "id", "id");

        assertNotNull(result);
        assertEquals(3, result.size());
        assertTrue(result.containsColumn("id"));
        assertTrue(result.containsColumn("name"));
        assertTrue(result.containsColumn("age"));
        assertTrue(result.containsColumn("city"));
        assertTrue(result.containsColumn("salary"));

        assertEquals(2, (Integer) result.moveToRow(0).get("id"));
        assertEquals("Bob", result.moveToRow(0).get("name"));
        assertEquals(30, (Integer) result.moveToRow(0).get("age"));
        assertEquals("New York", result.moveToRow(0).get("city"));
        assertEquals(50000, (Integer) result.moveToRow(0).get("salary"));

        assertEquals(3, (Integer) result.moveToRow(1).get("id"));
        assertEquals("Charlie", result.moveToRow(1).get("name"));
        assertEquals(35, (Integer) result.moveToRow(1).get("age"));
        assertEquals("London", result.moveToRow(1).get("city"));
        assertEquals(60000, (Integer) result.moveToRow(1).get("salary"));

        assertNull(result.moveToRow(2).get("id"));
        assertNull(result.moveToRow(2).get("name"));
        assertNull(result.moveToRow(2).get("age"));
        assertEquals("Tokyo", result.moveToRow(2).get("city"));
        assertEquals(70000, (Integer) result.moveToRow(2).get("salary"));
    }

    // rollup

    @Test
    public void testRollup() {
        final RowDataset dataset = createFiveRowCityDataset();
        List<Dataset> rollups = dataset.rollup(CommonUtil.toList("city", "name")).toList();

        assertNotNull(rollups);
        assertTrue(rollups.size() > 0);
    }

    @Test
    public void testRollupWithArrayCollector() {
        final RowDataset dataset = createFiveRowCityDataset();
        Collector<Object[], ?, Long> countCollector = Collectors.counting();
        List<Dataset> rollups = dataset.rollup(CommonUtil.toList("city"), CommonUtil.toList("name", "age"), "count", countCollector).toList();

        assertNotNull(rollups);
        assertTrue(rollups.size() > 0);
        for (Dataset ds : rollups) {
            if (ds.columnCount() > 1) {
                assertTrue(ds.containsColumn("count"));
            }
        }
    }

    @Test
    public void testRollupWithCollector() {
        final RowDataset dataset = createFiveRowCityDataset();
        Collector<Object, ?, Long> countCollector = Collectors.counting();
        List<Dataset> rollups = dataset.rollup(CommonUtil.toList("city"), "name", "count", countCollector).toList();

        assertNotNull(rollups);
        assertTrue(rollups.size() > 0);
        for (Dataset ds : rollups) {
            assertTrue(ds.containsColumn("count"));
        }
    }

    @Test
    public void testRollupWithKeyExtractor() {
        final RowDataset dataset = createFiveRowCityDataset();
        Function<DisposableObjArray, String> keyExtractor = arr -> arr.get(0).toString();
        List<Dataset> rollups = dataset.rollup(CommonUtil.toList("city"), keyExtractor).toList();

        assertNotNull(rollups);
        assertTrue(rollups.size() > 0);
    }

    @Test
    public void testRollupWithKeyExtractorAndArrayCollector() {
        final RowDataset dataset = createFiveRowCityDataset();
        Function<DisposableObjArray, String> keyExtractor = arr -> arr.get(0).toString();
        Collector<Object[], ?, Long> countCollector = Collectors.counting();
        List<Dataset> rollups = dataset.rollup(CommonUtil.toList("city"), keyExtractor, CommonUtil.toList("name"), "count", countCollector).toList();

        assertNotNull(rollups);
        assertTrue(rollups.size() > 0);
    }

    @Test
    public void testRollupWithKeyExtractorAndCollector() {
        final RowDataset dataset = createFiveRowCityDataset();
        Function<DisposableObjArray, String> keyExtractor = arr -> arr.get(0).toString();
        Collector<Object, ?, Long> countCollector = Collectors.counting();
        List<Dataset> rollups = dataset.rollup(CommonUtil.toList("city"), keyExtractor, "name", "count", countCollector).toList();

        assertNotNull(rollups);
        assertTrue(rollups.size() > 0);
    }

    @Test
    public void testRollupWithKeyExtractorAndRowMapper() {
        final RowDataset dataset = createFiveRowCityDataset();
        Function<DisposableObjArray, String> keyExtractor = arr -> arr.get(0).toString();
        Function<DisposableObjArray, String> rowMapper = arr -> arr.get(0).toString();
        Collector<String, ?, List<String>> collector = Collectors.toList();
        List<Dataset> rollups = dataset.rollup(CommonUtil.toList("city"), keyExtractor, CommonUtil.toList("name"), "names", rowMapper, collector).toList();

        assertNotNull(rollups);
        assertTrue(rollups.size() > 0);
    }

    @Test
    public void testRollupWithKeyExtractorAndRowType() {
        final RowDataset dataset = createFiveRowCityDataset();
        Function<DisposableObjArray, String> keyExtractor = arr -> arr.get(0).toString();
        List<Dataset> rollups = dataset.rollup(CommonUtil.toList("city"), keyExtractor, CommonUtil.toList("name"), "names", List.class).toList();

        assertNotNull(rollups);
        assertTrue(rollups.size() > 0);
    }

    @Test
    public void testRollupWithRowMapper() {
        final RowDataset dataset = createFiveRowCityDataset();
        Function<DisposableObjArray, String> rowMapper = arr -> arr.get(0).toString();
        Collector<String, ?, List<String>> collector = Collectors.toList();
        List<Dataset> rollups = dataset.rollup(CommonUtil.toList("city"), CommonUtil.toList("name"), "names", rowMapper, collector).toList();

        assertNotNull(rollups);
        assertTrue(rollups.size() > 0);
        for (Dataset ds : rollups) {
            if (ds.columnCount() > 1) {
                assertTrue(ds.containsColumn("names"));
            }
        }
    }

    @Test
    public void testRollupWithRowType() {
        final RowDataset dataset = createFiveRowCityDataset();
        List<Dataset> rollups = dataset.rollup(CommonUtil.toList("city"), CommonUtil.toList("name"), "names", List.class).toList();

        assertNotNull(rollups);
        assertTrue(rollups.size() > 0);
        for (Dataset ds : rollups) {
            if (ds.columnCount() > 1) {
                assertTrue(ds.containsColumn("names"));
            }
        }
    }

    @Test
    public void testRowIndexValidation() {
        assertThrows(IndexOutOfBoundsException.class, () -> {
            dataset.toXml(-1, 3);
        });

        assertThrows(IndexOutOfBoundsException.class, () -> {
            dataset.toXml(2, 10);
        });

        assertThrows(IndexOutOfBoundsException.class, () -> {
            dataset.toCsv(5, 3, CommonUtil.toList("name"));
        });

        assertThrows(IndexOutOfBoundsException.class, () -> {
            dataset.filter(-1, 5, arr -> true);
        });

        assertThrows(IndexOutOfBoundsException.class, () -> {
            dataset.copy(0, 10);
        });
    }

    // set

    @Test
    public void testSet() {
        final RowDataset dataset = createThreeRowScoreDataset();
        dataset.set(0, 0, 100);
        Assertions.assertEquals(100, (Integer) dataset.get(0, 0));

        dataset.set(1, 1, "Updated");
        Assertions.assertEquals("Updated", dataset.get(1, 1));
    }

    @Test
    public void testSetByColumnIndex() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        ds.moveToRow(0);
        ds.set(1, "NewName");
        assertEquals("NewName", ds.get(0, 1));
    }

    @Test
    public void testSetByColumnName() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        ds.moveToRow(0);
        ds.set("name", "NewName");
        assertEquals("NewName", ds.get(0, 1));
    }

    @Test
    public void testSetByRowAndColumn() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        ds.set(0, 1, "NewName");
        assertEquals("NewName", ds.get(0, 1));
    }

    @Test
    public void testSetFrozen() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        ds.freeze();
        assertThrows(IllegalStateException.class, () -> {
            ds.set(0, 1, "NewName");
        });
    }

    @Test
    public void testSetNull() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        ds.set(0, 1, null);
        assertNull(ds.get(0, 1));
        assertTrue(ds.isNull(0, 1));
    }

    // sortBy

    // G066-01: writing cell values from a comparator stays allowed (not a structural modification).
    @Test
    public void testSortBy_comparatorWritingCellDoesNotThrow() {
        final Dataset ds = Dataset.rows(Arrays.asList("id", "name"), new Object[][] { { 2, "b" }, { 1, "a" } });

        ds.sortBy("id", (Comparator<Integer>) (a, b) -> {
            ds.set(0, 1, "w");
            return Integer.compare(a, b);
        });

        assertEquals(Arrays.asList(1, 2), ds.copyColumn("id"));
        assertEquals(Arrays.asList("a", "w"), ds.copyColumn("name"));
    }

    @Test
    public void testSpecialCharactersInData() {
        List<String> columnNames = CommonUtil.toList("text", "value");
        List<List<Object>> columnValues = new ArrayList<>();
        columnValues.add(CommonUtil.toList("Hello, World", "Test\"Quote", "Line\nBreak", "<tag>"));
        columnValues.add(CommonUtil.toList(1, 2, 3, 4));

        RowDataset specialDs = new RowDataset(columnNames, columnValues);

        String xml = specialDs.toXml();
        assertNotNull(xml);
        assertTrue(xml.contains("&lt;tag&gt;") || xml.contains("&lt;"));

        String csv = specialDs.toCsv();
        assertNotNull(csv);
        assertTrue(csv.contains("\"Hello, World\"") || csv.contains("Hello, World"));
    }

    @Test
    public void testSwapColumnPosition() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        ds.swapColumns("id", "salary");
        assertEquals("salary", ds.getColumnName(0));
        assertEquals("name", ds.getColumnName(1));
        assertEquals("age", ds.getColumnName(2));
        assertEquals("id", ds.getColumnName(3));
    }

    @Test
    public void testSwapColumnPositionFrozen() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        ds.freeze();
        assertThrows(IllegalStateException.class, () -> {
            ds.swapColumns("id", "name");
        });
    }

    @Test
    public void testSwapColumnPositionSame() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        ds.swapColumns("id", "id");
        assertEquals("id", ds.getColumnName(0));
    }

    @Test
    public void testSwapColumnPositionWithSameColumn() {
        final RowDataset dataset = createThreeRowScoreDataset();
        dataset.swapColumns("id", "id");
        List<String> names = dataset.columnNames();
        Assertions.assertEquals("id", names.get(0));
    }

    @Test
    public void testSwapRowPosition() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        Object firstValue = ds.get(0, 1);
        Object lastValue = ds.get(4, 1);
        ds.swapRows(0, 4);
        assertEquals(lastValue, ds.get(0, 1));
        assertEquals(firstValue, ds.get(4, 1));
    }

    @Test
    public void testSwapRowPositionSame() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        Object value = ds.get(0, 1);
        ds.swapRows(0, 0);
        assertEquals(value, ds.get(0, 1));
    }

    @Test
    public void testSwapRowPositionWithSameRow() {
        final RowDataset dataset = createThreeRowScoreDataset();
        Object row0Name = dataset.get(0, 1);
        dataset.swapRows(0, 0);
        Assertions.assertEquals(row0Name, dataset.get(0, 1));
    }

    // symmetricDifference

    @Test
    public void testSymmetricDifference() {
        final RowDataset dataset = createFourRowCityDataset();
        List<String> otherColumnNames = Arrays.asList("id", "name", "age", "city");
        List<List<Object>> otherColumnList = new ArrayList<>();
        otherColumnList.add(Arrays.asList(2, 3, 5, 6));
        otherColumnList.add(Arrays.asList("Jane", "Bob", "Eve", "Frank"));
        otherColumnList.add(Arrays.asList(30, 35, 40, 45));
        otherColumnList.add(Arrays.asList("LA", "Chicago", "Miami", "Seattle"));

        RowDataset otherDataset = new RowDataset(otherColumnNames, otherColumnList);

        Dataset symmetricDiff = N.symmetricDifference(dataset, otherDataset);

        Assertions.assertEquals(4, symmetricDiff.size());
    }

    @Test
    public void testSymmetricDifferenceWithKeyColumns() {
        final RowDataset dataset = createFourRowCityDataset();
        List<String> otherColumnNames = Arrays.asList("id", "name", "age", "city");
        List<List<Object>> otherColumnList = new ArrayList<>();
        otherColumnList.add(Arrays.asList(1, 5, 6));
        otherColumnList.add(Arrays.asList("Different", "Eve", "Frank"));
        otherColumnList.add(Arrays.asList(30, 40, 45));
        otherColumnList.add(Arrays.asList("LA", "Miami", "Seattle"));

        RowDataset otherDataset = new RowDataset(otherColumnNames, otherColumnList);

        Collection<String> keyColumns = Arrays.asList("id");
        Dataset symmetricDiff = N.symmetricDifference(dataset, otherDataset, keyColumns);

        Assertions.assertEquals(5, symmetricDiff.size());
    }

    @Test
    public void testSymmetricDifferenceWithKeyColumnsAndRequireSameColumns() {
        final RowDataset dataset = createFourRowCityDataset();
        List<String> otherColumnNames = Arrays.asList("id", "name", "age", "city");
        List<List<Object>> otherColumnList = new ArrayList<>();
        otherColumnList.add(Arrays.asList(2, 5));
        otherColumnList.add(Arrays.asList("Jane", "Eve"));
        otherColumnList.add(Arrays.asList(30, 40));
        otherColumnList.add(Arrays.asList("LA", "Miami"));

        RowDataset otherDataset = new RowDataset(otherColumnNames, otherColumnList);

        Collection<String> keyColumns = Arrays.asList("id");
        Dataset symmetricDiff = N.symmetricDifference(dataset, otherDataset, keyColumns, true);

        Assertions.assertEquals(4, symmetricDiff.size());
    }

    @Test
    public void testSymmetricDifferenceWithRequireSameColumns() {
        final RowDataset dataset = createFourRowCityDataset();
        List<String> otherColumnNames = Arrays.asList("id", "name", "age", "city");
        List<List<Object>> otherColumnList = new ArrayList<>();
        otherColumnList.add(Arrays.asList(3, 4, 5));
        otherColumnList.add(Arrays.asList("Bob", "Alice", "Eve"));
        otherColumnList.add(Arrays.asList(35, 28, 40));
        otherColumnList.add(Arrays.asList("Chicago", "Boston", "Miami"));

        RowDataset otherDataset = new RowDataset(otherColumnNames, otherColumnList);

        Dataset symmetricDiff = N.symmetricDifference(dataset, otherDataset, true);

        Assertions.assertEquals(5, symmetricDiff.size());
    }

    // G065-01: an empty column selection wrote "[]" without flushing the caller's Writer (the non-empty path flushes).
    @Test
    public void testToJson_emptySelectionFlushesWriter() {
        final Dataset ds = Dataset.rows(Arrays.asList("a", "b"), new Object[][] { { 1, "x" } });
        final java.io.StringWriter target = new java.io.StringWriter();
        final java.io.BufferedWriter writer = new java.io.BufferedWriter(target);

        ds.toJson(0, 1, Collections.<String> emptyList(), writer);

        assertEquals("[]", target.toString());
    }

    @Test
    public void testToJsonToXmlNullOutputNamesOutputParameter() {
        final Dataset ds = Dataset.rows(Arrays.asList("a"), new Object[][] { { 1 } });

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> ds.toJson((java.io.OutputStream) null));
        assertTrue(e.getMessage().contains("'output'"), e.getMessage());

        e = assertThrows(IllegalArgumentException.class, () -> ds.toJson((java.io.Writer) null));
        assertTrue(e.getMessage().contains("'output'"), e.getMessage());

        e = assertThrows(IllegalArgumentException.class, () -> ds.toXml((java.io.OutputStream) null));
        assertTrue(e.getMessage().contains("'output'"), e.getMessage());

        e = assertThrows(IllegalArgumentException.class, () -> ds.toXml((java.io.Writer) null));
        assertTrue(e.getMessage().contains("'output'"), e.getMessage());

        e = assertThrows(IllegalArgumentException.class, () -> ds.toXml("r", (java.io.Writer) null));
        assertTrue(e.getMessage().contains("'output'"), e.getMessage());

        // an empty column selection already named 'output'
        e = assertThrows(IllegalArgumentException.class, () -> ds.toJson(0, 1, new ArrayList<>(), (java.io.Writer) null));
        assertTrue(e.getMessage().contains("'output'"), e.getMessage());
    }

    // toList

    // G065-01: immutable (record) beans still go through the finishing pass.
    @Test
    public void testToListBean_immutableRecordsStillFinished() {
        final Dataset ds = new RowDataset(Arrays.asList("x", "label"),
                Arrays.asList(new ArrayList<>(Arrays.asList(1, 2, null)), new ArrayList<>(Arrays.asList("a", "b", null))));

        assertEquals(Arrays.asList(new G065Point(1, "a"), new G065Point(2, "b"), new G065Point(0, null)), ds.toList(G065Point.class));
        assertEquals(Arrays.asList(new G065Point(2, "b")), ds.toList(1, 2, G065Point.class));
    }

    // G065-01: toEntities skips the identity-finishing pass for mutable beans; pins values, fresh distinct instances and a mutable result.
    @Test
    public void testToListBean_mutableBeansDistinctAndMutableResult() {
        final Dataset ds = new RowDataset(Arrays.asList("id", "name", "age", "city"), Arrays.asList(new ArrayList<>(Arrays.asList(1, 2, 2)),
                new ArrayList<>(Arrays.asList("a", "b", "b")), new ArrayList<>(Arrays.asList(10, 20, 20)), new ArrayList<>(Arrays.asList("x", null, null))));

        final List<Person> persons = ds.toList(Person.class);

        assertEquals(3, persons.size());
        assertEquals(Arrays.asList(1, 2, 2), persons.stream().map(Person::getId).toList());
        assertEquals(Arrays.asList("a", "b", "b"), persons.stream().map(Person::getName).toList());
        assertEquals(Arrays.asList(10, 20, 20), persons.stream().map(Person::getAge).toList());
        assertEquals(Arrays.asList("x", null, null), persons.stream().map(Person::getCity).toList());
        Assertions.assertNotSame(persons.get(1), persons.get(2));
        Assertions.assertNotSame(persons.get(0), persons.get(1));

        persons.add(new Person());
        assertEquals(4, persons.size());

        final List<Person> sub = ds.toList(1, 2, Arrays.asList("id", "name"), Person.class);
        assertEquals(1, sub.size());
        assertEquals(2, sub.get(0).getId());
        assertEquals("b", sub.get(0).getName());
        assertNull(sub.get(0).getCity());

        assertTrue(ds.toList(1, 1, Person.class).isEmpty());
        assertEquals(2, ds.toEntities(0, 2, null, Person.class).size());
    }

    // G065-01: nested mutable beans (single child and child collection), with and without merging, keep their shape and identities.
    @Test
    public void testToListBean_nestedMutableBeansAndMergedEntities() {
        final Dataset ds = new RowDataset(Arrays.asList("id", "child.id", "child.name"), Arrays.asList(new ArrayList<>(Arrays.asList(1, 1, 2)),
                new ArrayList<>(Arrays.asList(10, 10, 20)), new ArrayList<>(Arrays.asList("c10", "c10", "c20"))));

        final List<G065Parent> parents = ds.toList(G065Parent.class);
        assertEquals(3, parents.size());
        assertEquals(Arrays.asList(10, 10, 20), parents.stream().map(it -> it.getChild().getId()).toList());
        assertEquals(Arrays.asList("c10", "c10", "c20"), parents.stream().map(it -> it.getChild().getName()).toList());
        Assertions.assertNotSame(parents.get(0), parents.get(1));
        Assertions.assertNotSame(parents.get(0).getChild(), parents.get(1).getChild());

        final Dataset rows = new RowDataset(Arrays.asList("id", "children.id", "children.name"), Arrays.asList(new ArrayList<>(Arrays.asList(1, 1, 1, 2)),
                new ArrayList<>(Arrays.asList(10, 20, 10, 10)), new ArrayList<>(Arrays.asList("a", "b", "a2", "c"))));

        final List<G065Parent> merged = rows.toMergedEntities("id", G065Parent.class);
        assertEquals(2, merged.size());
        assertEquals(1, merged.get(0).getId());
        assertEquals(Arrays.asList(10, 20), merged.get(0).getChildren().stream().map(G065Child::getId).toList());
        assertEquals("a2", merged.get(0).getChildren().get(0).getName());
        assertEquals(Arrays.asList(10), merged.get(1).getChildren().stream().map(G065Child::getId).toList());
        Assertions.assertNotSame(merged.get(0).getChildren().get(0), merged.get(1).getChildren().get(0));

        final List<G065Parent> unmerged = rows.toList(G065Parent.class);
        assertEquals(4, unmerged.size());
        assertEquals(Arrays.asList(1, 1, 1, 2), unmerged.stream().map(G065Parent::getId).toList());
        assertEquals(Arrays.asList(10, 20, 10, 10), unmerged.stream().map(it -> it.getChildren().get(0).getId()).toList());
        assertTrue(unmerged.stream().allMatch(it -> it.getChildren().size() == 1));
    }

    @Test
    public void testToListNullRowTypeNamesRowTypeParameter() {
        final Dataset ds = Dataset.rows(Arrays.asList("a", "b"), new Object[][] { { 1, "x" } });

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> ds.toList((Class<Object>) null));
        assertTrue(e.getMessage().contains("'rowType'"), e.getMessage());

        e = assertThrows(IllegalArgumentException.class, () -> ds.toList(0, 1, Arrays.asList("a"), (Class<Object>) null));
        assertTrue(e.getMessage().contains("'rowType'"), e.getMessage());

        // an empty Dataset rejects a null row type too
        final Dataset empty = Dataset.rows(Arrays.asList("a"), new Object[0][]);
        e = assertThrows(IllegalArgumentException.class, () -> empty.toList((Class<Object>) null));
        assertTrue(e.getMessage().contains("'rowType'"), e.getMessage());

        // the column selection is still validated first
        e = assertThrows(IllegalArgumentException.class, () -> ds.toList(0, 1, Arrays.asList("nope"), (Class<Object>) null));
        assertTrue(e.getMessage().contains("nope"), e.getMessage());
    }

    // toMergedEntities

    // G067-01: toMergedEntities read a nested collection back from a builder-based immutable bean's BUILDER through the bean's
    // property accessor -> ClassCastException (records and mutable beans were fine; toList on the same bean was fine).
    @Test
    public void testToMergedEntities_builderBeanWithNestedCollection() {
        final Dataset ds = Dataset.rows(Arrays.asList("id", "name", "children.id", "children.name"),
                new Object[][] { { 1, "p1", 10, "c10" }, { 1, "p1", 11, "c11" }, { 2, "p2", 20, "c20" }, { 1, "p1", 10, "c10" } });

        final List<G067BuilderParent> merged = ds.toMergedEntities(G067BuilderParent.class);

        assertEquals(2, merged.size());
        assertEquals(1, merged.get(0).getId());
        assertEquals("p1", merged.get(0).getName());
        assertEquals(Arrays.asList(10, 11), merged.get(0).getChildren().stream().map(G067Child::getId).toList());
        assertEquals(Arrays.asList("c10", "c11"), merged.get(0).getChildren().stream().map(G067Child::getName).toList());
        assertEquals(2, merged.get(1).getId());
        assertEquals(Arrays.asList(20), merged.get(1).getChildren().stream().map(G067Child::getId).toList());

        // toList is unchanged: one parent per row, each holding only its own row's child
        final List<G067BuilderParent> perRow = ds.toList(G067BuilderParent.class);
        assertEquals(4, perRow.size());
        assertEquals(Arrays.asList(11), perRow.get(1).getChildren().stream().map(G067Child::getId).toList());
    }

    // G120 verify of G067-01: a builder may copy (or append) the collection it is given, so the merged collection is handed to
    // each builder once, complete; setting it empty and filling it afterwards left such beans with empty lists.
    @Test
    public void testToMergedEntities_builderCopyingOrAppendingItsCollection() {
        final Dataset ds = Dataset.rows(Arrays.asList("id", "children.id", "children.name"),
                new Object[][] { { 1, 10, "c10" }, { 1, 11, "c11" }, { 2, 20, "c20" } });

        final List<G120VCopyingParent> copied = ds.toMergedEntities(G120VCopyingParent.class);
        assertEquals(2, copied.size());
        assertEquals(Arrays.asList(10, 11), copied.get(0).getChildren().stream().map(G067Child::getId).toList());
        assertEquals(Arrays.asList(20), copied.get(1).getChildren().stream().map(G067Child::getId).toList());

        final List<G120VAppendingParent> appended = ds.toMergedEntities(G120VAppendingParent.class);
        assertEquals(2, appended.size());
        assertEquals(Arrays.asList(10, 11), appended.get(0).getChildren().stream().map(G067Child::getId).toList());
        assertEquals(Arrays.asList(20), appended.get(1).getChildren().stream().map(G067Child::getId).toList());
    }

    // toMergedEntities of a record parent (Object[] intermediate, read back directly, not deferred like a builder) still merges
    // its nested collection.
    @Test
    public void testToMergedEntities_recordParentWithNestedCollection() {
        final Dataset ds = Dataset.rows(Arrays.asList("id", "children.id", "children.name"),
                new Object[][] { { 1, 10, "c10" }, { 1, 11, "c11" }, { 2, 20, "c20" }, { 1, 10, "c10" } });

        final List<G130RecordParent> merged = ds.toMergedEntities(G130RecordParent.class);

        assertEquals(2, merged.size());
        assertEquals(Arrays.asList(10, 11), merged.get(0).children().stream().map(G067Child::getId).toList());
        assertEquals(Arrays.asList(20), merged.get(1).children().stream().map(G067Child::getId).toList());
    }

    @Test
    public void testToMergedEntitiesNullIdPropNameNamesIdPropNameParameter() {
        final Dataset ds = Dataset.rows(Arrays.asList("id", "name"), new Object[][] { { 1, "x" } });

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> ds.toMergedEntities((String) null, RowDatasetTestSupport.Person.class));
        assertTrue(e.getMessage().contains("'idPropName'"), e.getMessage());

        e = assertThrows(IllegalArgumentException.class,
                () -> ds.toMergedEntities((String) null, Arrays.asList("id", "name"), RowDatasetTestSupport.Person.class));
        assertTrue(e.getMessage().contains("'idPropName'"), e.getMessage());

        e = assertThrows(IllegalArgumentException.class, () -> ds.toMergedEntities((String) null, new HashMap<>(), RowDatasetTestSupport.Person.class));
        assertTrue(e.getMessage().contains("'idPropName'"), e.getMessage());
    }

    // G065-01: an empty column selection wrote "<dataset></dataset>" without flushing the caller's Writer.
    @Test
    public void testToXml_emptySelectionFlushesWriter() {
        final Dataset ds = Dataset.rows(Arrays.asList("a", "b"), new Object[][] { { 1, "x" } });
        final java.io.StringWriter target = new java.io.StringWriter();
        final java.io.BufferedWriter writer = new java.io.BufferedWriter(target);

        ds.toXml(0, 1, Collections.<String> emptyList(), "row", writer);

        assertEquals("<dataset></dataset>", target.toString());
    }

    // updateAll

    @Test
    public void testUpdateAll() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        ds.updateAll((Object val) -> {
            if (val instanceof Integer) {
                return ((Integer) val) + 1;
            }
            return val;
        });
        assertEquals(2, (Integer) ds.get(0, 0));
        assertEquals(26, (Integer) ds.get(0, 2));
    }

    @Test
    public void testUpdateAllWithIntBiObjFunction() {
        RowDataset ds = new RowDataset(new ArrayList<>(Arrays.asList("a", "b")),
                new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList(1, 2)), new ArrayList<>(Arrays.asList(3, 4)))));

        ds.updateAll((com.landawn.abacus.util.function.IntBiObjFunction<String, Object, Object>) (rowIndex, columnName, value) -> {
            if (value instanceof Integer) {
                return ((Integer) value) * 10;
            }
            return value;
        });

        assertEquals(10, (int) ds.get(0, 0));
        assertEquals(20, (int) ds.get(1, 0));
        assertEquals(30, (int) ds.get(0, 1));
        assertEquals(40, (int) ds.get(1, 1));
    }

    // updateColumn

    @Test
    public void testUpdateColumn() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        ds.updateColumn("age", (Integer age) -> age + 1);
        assertEquals(26, (Integer) ds.get(0, 2));
        assertEquals(31, (Integer) ds.get(1, 2));
    }

    @Test
    public void testUpdateColumnWithNull() {
        List<List<Object>> cols = copyColumnList();
        cols.get(2).set(0, null);
        RowDataset ds = new RowDataset(columnNames, cols);
        ds.updateColumn("age", (Integer age) -> age == null ? 0 : age + 1);
        assertEquals(0, (Integer) ds.get(0, 2));
        assertEquals(31, (Integer) ds.get(1, 2));
    }

    // updateColumns

    @Test
    public void testUpdateColumns() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        ds.updateColumns(Arrays.asList("age", "salary"), (i, c, v) -> {
            if (c.equals("age")) {
                return ((Integer) v) + 1;
            } else {
                return ((Double) v) * 1.1;
            }
        });
        assertEquals(26, (Integer) ds.get(0, 2));
        assertEquals(55000.0, (Double) ds.get(0, 3), 1.0);
    }

    @Test
    public void testUpdateColumns_EmptyCollection_ReturnsEarly() {
        RowDataset ds = new RowDataset(new ArrayList<>(Arrays.asList("id")), new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList(1, 2)))));
        assertDoesNotThrow(() -> ds.updateColumns(new ArrayList<>(), (i, col, val) -> val));
        assertEquals(1, (int) ds.get(0, 0));
    }

    @Test
    public void testUpdateRow() {
        RowDataset ds = new RowDataset(columnNames, copyColumnList());
        ds.updateRow(0, (Object val) -> {
            if (val instanceof String) {
                return ((String) val).toUpperCase();
            }
            return val;
        });
        assertEquals("ALICE", ds.get(0, 1));
    }

    // updateRows

    @Test
    public void testUpdateRows() {
        final RowDataset dataset = createThreeRowScoreDataset();
        dataset.updateRows(new int[] { 0, 2 }, (i, c, v) -> v instanceof Integer ? (Integer) v * 2 : v);
        Assertions.assertEquals(2, (Integer) dataset.get(0, 0));
        Assertions.assertEquals(50, (Integer) dataset.get(0, 2));
        Assertions.assertEquals(2, (Integer) dataset.get(1, 0));
        Assertions.assertEquals(6, (Integer) dataset.get(2, 0));
        Assertions.assertEquals(70, (Integer) dataset.get(2, 2));
    }

    @Test
    public void testUpdateRows_2() {
        RowDataset ds = new RowDataset(new ArrayList<>(Arrays.asList("a", "b")),
                new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList(1, 2, 3)), new ArrayList<>(Arrays.asList(4, 5, 6)))));

        ds.updateRows(new int[] { 0, 2 }, (com.landawn.abacus.util.function.IntBiObjFunction<String, Object, Object>) (rowIndex, columnName, value) -> {
            if (value instanceof Integer) {
                return ((Integer) value) * 100;
            }
            return value;
        });

        assertEquals(100, (int) ds.get(0, 0));
        assertEquals(2, (int) ds.get(1, 0)); // row 1 untouched
        assertEquals(300, (int) ds.get(2, 0));
    }

    @Test
    public void testXmlAndCsvWithEmptyColumns() {
        Collection<String> emptyColumns = Collections.emptyList();

        String xml = dataset.toXml(0, 2, emptyColumns);
        assertNotNull(xml);
        assertTrue(xml.contains("<dataset>"));
        assertTrue(xml.contains("</dataset>"));

        String csv = dataset.toCsv(0, 2, emptyColumns);
        assertNotNull(csv);
        assertEquals("", csv.trim());
    }

    public static class G065Child {
        private int id;
        private String name;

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

    public static class G065Parent {
        private int id;
        private G065Child child;
        private List<G065Child> children;

        public int getId() {
            return id;
        }

        public void setId(final int id) {
            this.id = id;
        }

        public G065Child getChild() {
            return child;
        }

        public void setChild(final G065Child child) {
            this.child = child;
        }

        public List<G065Child> getChildren() {
            return children;
        }

        public void setChildren(final List<G065Child> children) {
            this.children = children;
        }
    }

    public record G065Point(int x, String label) {
    }

    private static Dataset perfG066Left() {
        return Dataset.rows(Arrays.asList("id", "k1", "k2", "v"), new Object[][] { { 1, "a", 1, "x" }, { 2, "a", 2, "y" }, { 3, "b", 1, "z" },
                { 4, "a", 1, "w" }, { 5, null, null, "n" }, { 6, null, null, "m" } });
    }

    private static Dataset perfG066Right() {
        return Dataset.rows(Arrays.asList("k1", "k2", "r"), new Object[][] { { "a", 1, "R1" }, { "a", 1, "R2" }, { "c", 9, "R3" }, { null, null, "R4" } });
    }

    private static Map<String, String> perfG066On(final String... names) {
        final Map<String, String> on = new LinkedHashMap<>();

        for (final String name : names) {
            on.put(name, name);
        }

        return on;
    }

    public static final class G067Child {
        @com.landawn.abacus.annotation.Id
        private int id;
        private String name;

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

    public static final class G067BuilderParent {
        @com.landawn.abacus.annotation.Id
        private final int id;
        private final String name;
        private final List<G067Child> children;

        private G067BuilderParent(final int id, final String name, final List<G067Child> children) {
            this.id = id;
            this.name = name;
            this.children = children;
        }

        public int getId() {
            return id;
        }

        public String getName() {
            return name;
        }

        public List<G067Child> getChildren() {
            return children;
        }

        public static Builder builder() {
            return new Builder();
        }

        public static final class Builder {
            private int id;
            private String name;
            private List<G067Child> children;

            public Builder id(final int id) {
                this.id = id;
                return this;
            }

            public Builder name(final String name) {
                this.name = name;
                return this;
            }

            public Builder children(final List<G067Child> children) {
                this.children = children;
                return this;
            }

            public G067BuilderParent build() {
                return new G067BuilderParent(id, name, children);
            }
        }
    }

    public static final class G120VCopyingParent {
        @com.landawn.abacus.annotation.Id
        private final int id;
        private final List<G067Child> children;

        private G120VCopyingParent(final int id, final List<G067Child> children) {
            this.id = id;
            this.children = children;
        }

        public int getId() {
            return id;
        }

        public List<G067Child> getChildren() {
            return children;
        }

        public static Builder builder() {
            return new Builder();
        }

        public static final class Builder {
            private int id;
            private List<G067Child> children = new ArrayList<>();

            public Builder id(final int id) {
                this.id = id;
                return this;
            }

            public Builder children(final List<G067Child> children) {
                this.children = new ArrayList<>(children);
                return this;
            }

            public G120VCopyingParent build() {
                return new G120VCopyingParent(id, children);
            }
        }
    }

    public static final class G120VAppendingParent {
        @com.landawn.abacus.annotation.Id
        private final int id;
        private final List<G067Child> children;

        private G120VAppendingParent(final int id, final List<G067Child> children) {
            this.id = id;
            this.children = children;
        }

        public int getId() {
            return id;
        }

        public List<G067Child> getChildren() {
            return children;
        }

        public static Builder builder() {
            return new Builder();
        }

        public static final class Builder {
            private int id;
            private final List<G067Child> children = new ArrayList<>();

            public Builder id(final int id) {
                this.id = id;
                return this;
            }

            public Builder children(final List<G067Child> children) {
                this.children.addAll(children);
                return this;
            }

            public G120VAppendingParent build() {
                return new G120VAppendingParent(id, children);
            }
        }
    }

    public record G130RecordParent(@com.landawn.abacus.annotation.Id int id, List<G067Child> children) {
    }

    // ---- bug review 2026-10-02 final G130 end ----

    // ---- deep review 2026-10-26 G071 begin ----

    public static class G071OnlyId {
        private int id;

        public int getId() {
            return id;
        }

        public void setId(final int id) {
            this.id = id;
        }
    }

    // G071-01: stream(.., beanClass).toArray() on an empty remainder must not fail where toList()/count() return no rows
    @Test
    public void testStreamBeanToArray_emptyRemainderUnderErrorPolicy() {
        final Dataset strict = Dataset.rows(Arrays.asList("id", "extra"), new Object[][] { { 1, "x" }, { 2, "y" } })
                .withMissingPropertyPolicy(Dataset.MissingPropertyPolicy.ERROR);

        assertEquals(0, strict.stream(1, 1, G071OnlyId.class).toList().size());
        assertEquals(0, strict.stream(1, 1, G071OnlyId.class).toArray().length);
        assertEquals(0, strict.stream(2, 2, G071OnlyId.class).toArray(G071OnlyId[]::new).length);
        // A remainder that has rows to convert still reports the unmapped column.
        assertThrows(IllegalArgumentException.class, () -> strict.stream(1, 2, G071OnlyId.class).toArray());
    }

    // ---- deep review 2026-10-26 G071 end ----

    // ---- deep review 2026-10-26 verify G124 begin ----

    // G071-01 (verify): the other paths that reach the same bulk shortcut on an empty remainder - intermediate ops that buffer
    // through it (sorted/reversed), skip past the end, the rowSupplier overload with a bean row and a slice - report no rows.
    @Test
    public void testStreamBeanToArray_emptyRemainderThroughBufferingOpsSupplierAndSlice() {
        final Dataset strict = Dataset.rows(Arrays.asList("id", "extra"), new Object[][] { { 1, "x" }, { 2, "y" } })
                .withMissingPropertyPolicy(Dataset.MissingPropertyPolicy.ERROR);

        assertEquals(0, strict.stream(1, 1, G071OnlyId.class).sorted(Comparator.comparingInt(G071OnlyId::getId)).toList().size());
        assertEquals(0, strict.stream(2, 2, G071OnlyId.class).reversed().toList().size());
        assertEquals(0, strict.stream(1, 1, G071OnlyId.class).skip(1).toArray().length);
        assertEquals(0, strict.stream(0, 0, columnCount -> new G071OnlyId()).toArray().length);
        assertEquals(0, strict.slice(1, 2).stream(1, 1, G071OnlyId.class).toArray().length);
    }

    // G071-01 (verify): unchanged neighbours - rows to convert still fail under ERROR (also through sorted), the default policy
    // still converts, and an empty remainder of non-bean rows is still empty.
    @Test
    public void testStreamBeanToArray_nonEmptyRemainderAndDefaultPolicyUnchanged() {
        final Dataset plain = Dataset.rows(Arrays.asList("id", "extra"), new Object[][] { { 1, "x" }, { 2, "y" } });
        final Dataset strict = plain.withMissingPropertyPolicy(Dataset.MissingPropertyPolicy.ERROR);

        assertThrows(IllegalArgumentException.class, () -> strict.stream(0, 1, G071OnlyId.class).sorted(Comparator.comparingInt(G071OnlyId::getId)).toList());
        assertThrows(IllegalArgumentException.class, () -> strict.stream(0, 2, G071OnlyId.class).toArray(G071OnlyId[]::new));

        final G071OnlyId[] converted = plain.stream(0, 2, G071OnlyId.class).toArray(G071OnlyId[]::new);
        assertEquals(2, converted.length);
        assertEquals(1, converted[0].getId());
        assertEquals(2, converted[1].getId());
        assertEquals(0, plain.stream(1, 1, G071OnlyId.class).toArray().length);
        assertEquals(0, strict.stream(2, 2, Object[].class).toArray().length);
        assertEquals(0, strict.stream(0, 2, G071OnlyId.class).limit(0).toArray().length);
    }

    // ---- deep review 2026-10-26 verify G124 end ----

    // ---- deep review 2026-11-02 G070 begin ----

    public static class G070Address {
        private String city;

        public String getCity() {
            return city;
        }

        public void setCity(final String city) {
            this.city = city;
        }
    }

    public static class G070Person {
        private int id;
        private String name;
        private G070Address address;

        public G070Person() {
        }

        G070Person(final int id, final String name, final String city) {
            this.id = id;
            this.name = name;

            if (city != null) {
                address = new G070Address();
                address.setCity(city);
            }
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

        public G070Address getAddress() {
            return address;
        }

        public void setAddress(final G070Address address) {
            this.address = address;
        }
    }

    public static class G070Other {
        private int id;
        private String name;
        private String extra;

        public G070Other() {
        }

        G070Other(final int id, final String name) {
            this.id = id;
            this.name = name;
            this.extra = "x" + id;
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

        public String getExtra() {
            return extra;
        }

        public void setExtra(final String extra) {
            this.extra = extra;
        }
    }

    static final List<String> G070_GETTER_CALLS = new ArrayList<>();

    @com.landawn.abacus.annotation.AccessFieldByMethod
    public static class G070Failing {
        private int id;
        private String name;

        public G070Failing() {
        }

        G070Failing(final int id, final String name) {
            this.id = id;
            this.name = name;
        }

        public int getId() {
            G070_GETTER_CALLS.add("id " + id);

            if (id < 0) {
                throw new IllegalStateException("bad id " + id);
            }

            return id;
        }

        public void setId(final int id) {
            this.id = id;
        }

        public String getName() {
            G070_GETTER_CALLS.add("name " + name);
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }
    }

    private static List<List<Object>> g070Rows(final Dataset dataset) {
        final List<List<Object>> result = new ArrayList<>();

        for (final Object[] row : dataset.toList()) {
            result.add(Arrays.asList(row));
        }

        return result;
    }

    // G070-01 (pin): addRows reuses the bean-row accessors resolved for the previous row of the same class. Rows of
    // different bean classes, nested columns (null link -> null), and array/map/collection rows interleaved with beans
    // must still land in the right columns.
    @Test
    public void testAddRows_beanRowAccessorsAcrossClassesAndRowKinds() {
        final Dataset nested = Dataset.rows(Arrays.asList("name", "id", "address.city"), new ArrayList<List<Object>>());
        final Map<String, Object> mapRow = new LinkedHashMap<>();
        mapRow.put("id", 7);
        mapRow.put("address.city", "cm");
        mapRow.put("name", "m");

        nested.addRows(Arrays.asList(new G070Person(1, "a", "c1"), new G070Person(2, "b", null), new Object[] { "x", 9, "cx" }, mapRow,
                Arrays.asList("l", 8, "cl"), new G070Person(3, null, "c3")));

        assertEquals(Arrays.asList(Arrays.asList("a", 1, "c1"), Arrays.asList("b", 2, null), Arrays.asList("x", 9, "cx"), Arrays.asList("m", 7, "cm"),
                Arrays.asList("l", 8, "cl"), Arrays.asList(null, 3, "c3")), g070Rows(nested));

        final Dataset flat = Dataset.rows(Arrays.asList("id", "name"), new ArrayList<List<Object>>());
        flat.addRow(new Object[] { 0, "first" });
        flat.addRows(1, Arrays.asList(new G070Person(1, "p1", null), new G070Other(2, "o2"), new G070Person(3, "p3", "c"), new G070Other(4, "o4"),
                new G070Other(5, "o5")));

        assertEquals(Arrays.asList(Arrays.asList(0, "first"), Arrays.asList(1, "p1"), Arrays.asList(2, "o2"), Arrays.asList(3, "p3"), Arrays.asList(4, "o4"),
                Arrays.asList(5, "o5")), g070Rows(flat));

        // Single-row and one-row-batch paths agree with the batch.
        final Dataset single = Dataset.rows(Arrays.asList("name", "id", "address.city"), new ArrayList<List<Object>>());
        single.addRow(new G070Person(1, "a", "c1"));
        single.addRows(Collections.singletonList(new G070Person(2, "b", null)));
        assertEquals(Arrays.asList(Arrays.asList("a", 1, "c1"), Arrays.asList("b", 2, null)), g070Rows(single));
    }

    // G070-01 (pin): a column that a later bean class lacks still fails the whole batch with the same message, and an
    // invalid nested chain is rejected; the dataset is left unchanged.
    @Test
    public void testAddRows_beanRowAccessorsMissingColumnInLaterClass() {
        final Dataset dataset = Dataset.rows(Arrays.asList("id", "extra"), new ArrayList<List<Object>>());
        dataset.addRow(new Object[] { 0, "e0" });

        final IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> dataset.addRows(Arrays.asList(new G070Other(1, "a"), new G070Other(2, "b"), new G070Person(3, "c", null))));
        assertTrue(e.getMessage().startsWith("Column (extra) is not found in bean"), e.getMessage());
        assertEquals(Arrays.asList(Arrays.asList(0, "e0")), g070Rows(dataset));

        final Dataset chain = Dataset.rows(Arrays.asList("id", "address.zip"), new ArrayList<List<Object>>());
        assertThrows(IllegalArgumentException.class, () -> chain.addRows(Arrays.asList(new G070Person(1, "a", "c"))));
        assertEquals(0, chain.size());
    }

    // G070-01 (pin): accessors are resolved lazily in column order, so a failing accessor-backed getter surfaces at the
    // same row and column, after the same getter calls, and the batch adds nothing.
    @Test
    public void testAddRows_beanRowAccessorsGetterFailureTiming() {
        final Dataset dataset = Dataset.rows(Arrays.asList("name", "id"), new ArrayList<List<Object>>());
        G070_GETTER_CALLS.clear();

        final IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> dataset.addRows(Arrays.asList(new G070Failing(1, "a"), new G070Failing(-2, "b"), new G070Failing(3, "c"))));
        assertEquals("bad id -2", e.getMessage());
        assertEquals(Arrays.asList("name a", "id 1", "name b", "id -2"), G070_GETTER_CALLS);
        assertEquals(0, dataset.size());

        G070_GETTER_CALLS.clear();
        dataset.addRows(Arrays.asList(new G070Failing(1, "a"), new G070Failing(2, "b")));
        assertEquals(Arrays.asList(Arrays.asList("a", 1), Arrays.asList("b", 2)), g070Rows(dataset));
    }

    // G070-01 (pin): the resolved accessors belong to one call; a later batch after the columns were moved or renamed
    // resolves them again.
    @Test
    public void testAddRows_beanRowAccessorsNotReusedAcrossCalls() {
        final Dataset dataset = Dataset.rows(Arrays.asList("id", "name"), new ArrayList<List<Object>>());
        dataset.addRows(Arrays.asList(new G070Person(1, "a", null), new G070Person(2, "b", null)));

        dataset.moveColumn("name", 0);
        dataset.addRows(Arrays.asList(new G070Person(3, "c", null), new G070Person(4, "d", null)));

        assertEquals(Arrays.asList(Arrays.asList("a", 1), Arrays.asList("b", 2), Arrays.asList("c", 3), Arrays.asList("d", 4)), g070Rows(dataset));

        dataset.renameColumn("name", "extra");
        assertThrows(IllegalArgumentException.class, () -> dataset.addRows(Arrays.asList(new G070Person(5, "e", null))));
        dataset.addRows(Arrays.asList(new G070Other(6, "f")));
        assertEquals(Arrays.asList("x6", 6), g070Rows(dataset).get(4));
    }

    // ---- deep review 2026-11-02 G070 end ----

    // The deep review 2026-11-02 G129 / 2026-11-03 P2 tests modified the Dataset from a bean getter, a map row or the
    // rows collection while addRow/addRows read it. That is unsupported and not checked since 2026-11-27.

    public static class Emp {
        private int id;
        private String firstName;

        public int getId() {
            return id;
        }

        public void setId(final int id) {
            this.id = id;
        }

        public String getFirstName() {
            return firstName;
        }

        public void setFirstName(final String firstName) {
            this.firstName = firstName;
        }
    }

    public static class Addr {
        private String city;
        private String zip;

        public String getCity() {
            return city;
        }

        public void setCity(final String city) {
            this.city = city;
        }

        public String getZip() {
            return zip;
        }

        public void setZip(final String zip) {
            this.zip = zip;
        }
    }

    public static class Holder {
        private int id;
        private Addr home;
        private Addr work;

        public int getId() {
            return id;
        }

        public void setId(final int id) {
            this.id = id;
        }

        public Addr getHome() {
            return home;
        }

        public void setHome(final Addr home) {
            this.home = home;
        }

        public Addr getWork() {
            return work;
        }

        public void setWork(final Addr work) {
            this.work = work;
        }
    }

    private static RowDataset ds3(final List<String> names, final Object[]... rows) {
        final List<List<Object>> columns = new ArrayList<>();
        for (int c = 0; c < names.size(); c++) {
            final List<Object> col = new ArrayList<>();
            for (final Object[] row : rows) {
                col.add(row[c]);
            }
            columns.add(col);
        }
        return new RowDataset(new ArrayList<>(names), columns);
    }

    private static RowDataset sample() {
        return ds3(Arrays.asList("id", "name", "age"), new Object[] { 1, "a", 10 }, new Object[] { 2, "b", 20 }, new Object[] { 3, "c", 30 });
    }

    private static RowDataset empty2(final String... names) {
        final List<List<Object>> columns = new ArrayList<>();
        for (int i = 0; i < names.length; i++) {
            columns.add(new ArrayList<>());
        }
        return new RowDataset(new ArrayList<>(Arrays.asList(names)), columns);
    }

    @Test
    public void testColumnNamesListIterator() {
        final RowDataset ds3 = sample();
        final ListIterator<String> iter = ds3.columnNames().listIterator();
        assertFalse(iter.hasPrevious());
        assertEquals(0, iter.nextIndex());
        assertEquals(-1, iter.previousIndex());
        assertEquals("id", iter.next());
        assertTrue(iter.hasPrevious());
        assertEquals(1, iter.nextIndex());
        assertEquals(0, iter.previousIndex());
        assertThrows(UnsupportedOperationException.class, () -> iter.remove());
        assertThrows(UnsupportedOperationException.class, () -> iter.set("x"));
        assertThrows(UnsupportedOperationException.class, () -> iter.add("x"));

        final List<String> seen = new ArrayList<>();
        ds3.columnNames().forEach(seen::add);
        assertEquals(Arrays.asList("id", "name", "age"), seen);
    }

    @Test
    public void testLastRowEmpty2() {
        final RowDataset ds3 = empty2("id", "name");
        assertFalse(ds3.lastRow(Arrays.asList("id"), n -> new Object[n]).isPresent());
    }

    @Test
    public void testForEachTuple3Reverse() throws Exception {
        final RowDataset ds3 = sample();
        final List<Object> seen = new ArrayList<>();
        ds3.forEach(2, -1, Tuple.of("id", "name", "age"), (a, b, c) -> seen.add(a));
        assertEquals(Arrays.asList(3, 2, 1), seen);
    }

    @Test
    public void testToListIdentityFilter() {
        final RowDataset ds3 = sample();
        final List<Object[]> list = ds3.toList(0, 2, Fn.alwaysTrue(), Fn.identity(), Object[].class);
        assertEquals(2, list.size());
        assertEquals(Arrays.asList(1, "a", 10), Arrays.asList(list.get(0)));
    }

    @Test
    public void testToStringWithProperties() {
        final Map<String, Object> props = new HashMap<>();
        props.put("k", "v");
        final RowDataset ds3 = new RowDataset(new ArrayList<>(Arrays.asList("id")), new ArrayList<>(Arrays.asList(new ArrayList<>(Arrays.asList(1)))), props);
        assertTrue(ds3.toString().contains("properties={k=v}"));
    }

    @Test
    public void testPaginatePageCount() {
        final RowDataset ds3 = sample();
        @SuppressWarnings("deprecation")
        final int pages = ds3.paginate(2).pageCount();
        assertEquals(2, pages);
    }

    @Test
    public void testTopByInvalidN() {
        final RowDataset ds3 = sample();
        assertThrows(IllegalArgumentException.class, () -> ds3.topBy("id", 0, (a, b) -> 0));
        assertThrows(IllegalArgumentException.class, () -> ds3.topBy(Arrays.asList("id"), 0, (Object[] a, Object[] b) -> 0));
        assertThrows(IllegalArgumentException.class,
                () -> ds3.topBy(Arrays.asList("id"), 0, (java.util.function.Function<NoCachingNoUpdating.DisposableObjArray, Comparable>) a -> 1));
    }

    @Test
    public void testSortOnEmpty() {
        final RowDataset ds3 = empty2("id", "name");
        ds3.sortBy("id", (a, b) -> 0);
        ds3.sortBy(Arrays.asList("id"), (Object[] a, Object[] b) -> 0);
        ds3.sortBy(Arrays.asList("id"), (java.util.function.Function<NoCachingNoUpdating.DisposableObjArray, Comparable>) a -> (Comparable) a.get(0));
        assertEquals(0, ds3.size());
    }

    @Test
    public void testParallelSortByKeyExtractor() {
        final RowDataset ds3 = ds3(Arrays.asList("id", "name"), new Object[] { 3, "c" }, new Object[] { 1, "a" }, new Object[] { 2, "b" });
        ds3.parallelSortBy(Arrays.asList("id"), (java.util.function.Function<NoCachingNoUpdating.DisposableObjArray, Comparable>) a -> (Comparable) a.get(0));
        assertEquals(Arrays.asList(1, 2, 3), ds3.getColumn("id"));
    }

    @Test
    public void testGroupByIdentityKeyExtractor() {
        final RowDataset ds3 = ds3(Arrays.asList("k", "k2", "v"), new Object[] { 1, "x", 10 }, new Object[] { 1, "x", 20 }, new Object[] { 2, "y", 30 });
        final Dataset g1 = ds3.groupBy(Arrays.asList("k"), Fn.identity(), Arrays.asList("v"), "vs", List.class);
        assertEquals(2, g1.size());
        final Dataset g2 = ds3.groupBy(Arrays.asList("k", "k2"), Fn.identity(), Arrays.asList("v"), "vs", List.class);
        assertEquals(2, g2.size());
        assertEquals(Arrays.asList("k", "k2", "vs"), new ArrayList<>(g2.columnNames()));
    }

    @Test
    public void testGroupByDuplicateResultName() {
        final RowDataset ds3 = sample();
        assertThrows(IllegalArgumentException.class,
                () -> ds3.groupBy("id", Fn.identity(), Arrays.asList("age"), "id", a -> a.get(0), com.landawn.abacus.util.stream.Collectors.toList()));
        assertThrows(IllegalArgumentException.class, () -> ds3.groupBy(Arrays.asList("id"), a -> a.get(0), Arrays.asList("age"), "id", a -> a.get(0),
                com.landawn.abacus.util.stream.Collectors.toList()));
    }

    @Test
    public void testGroupBySingleKeyExtractorOnEmpty() {
        final RowDataset ds3 = empty2("id", "name");
        final Dataset g = ds3.groupBy(Arrays.asList("id"), a -> a.get(0));
        assertEquals(0, g.size());
        assertEquals(Arrays.asList("id"), new ArrayList<>(g.columnNames()));
    }

    @Test
    public void testPivotResultNameClash() {
        final RowDataset ds3 = ds3(Arrays.asList("__pivot_result", "p", "v"), new Object[] { "r1", "c1", 1 }, new Object[] { "r1", "c2", 2 });
        final Sheet<Object, Object, Object> sheet = ds3.pivot("__pivot_result", "p", "v",
                com.landawn.abacus.util.stream.Collectors.summingInt(x -> (Integer) x));
        assertEquals(1, sheet.get("r1", "c1"));
        assertEquals(2, sheet.get("r1", "c2"));
    }

    @Test
    public void testFlatMapColumnsNoCopying() {
        final RowDataset ds3 = sample();
        final Dataset r1 = ds3.flatMapColumns(Tuple.of("id", "age"), "x", null, (a, b) -> Arrays.asList(a, b));
        assertEquals(Arrays.asList(1, 10, 2, 20, 3, 30), r1.getColumn("x"));

        final Dataset r2 = ds3.flatMapColumns(Arrays.asList("id", "age"), "x", null, a -> (Integer) a.get(0) == 2 ? null : Arrays.asList(a.get(1)));
        assertEquals(Arrays.asList(10, 30), r2.getColumn("x"));
    }

    @Test
    public void testJoinsWithEmptySides() {
        final RowDataset left = empty2("id", "name");
        final RowDataset right = ds3(Arrays.asList("rid", "rname"), new Object[] { 1, "x" }, new Object[] { 1, "y" });
        final Map<String, String> on1 = new LinkedHashMap<>();
        on1.put("id", "rid");
        final Map<String, String> on2 = new LinkedHashMap<>();
        on2.put("id", "rid");
        on2.put("name", "rname");

        assertEquals(0, left.innerJoin(right, on2).size());
        assertEquals(0, left.leftJoin(right, on1).size());
        assertEquals(0, left.innerJoin(right, on1, "nc", Object[].class).size());
        assertEquals(0, left.innerJoin(right, on2, "nc", Object[].class).size());
        assertEquals(0, left.innerJoin(right, on1, "nc", Object[].class, n -> new ArrayList<>()).size());
        assertEquals(0, left.innerJoin(right, on2, "nc", Object[].class, n -> new ArrayList<>()).size());

        final RowDataset emptyRight = empty2("rid", "rname");
        final RowDataset full = sample();
        final Map<String, String> onF1 = new LinkedHashMap<>();
        onF1.put("id", "rid");
        final Map<String, String> onF2 = new LinkedHashMap<>();
        onF2.put("id", "rid");
        onF2.put("name", "rname");
        assertEquals(0, full.rightJoin(emptyRight, onF1).size());
        assertEquals(0, full.rightJoin(emptyRight, onF1, "nc", Object[].class).size());
        assertEquals(0, full.rightJoin(emptyRight, onF2, "nc", Object[].class).size());
        assertEquals(0, full.rightJoin(emptyRight, onF1, "nc", Object[].class, n -> new ArrayList<>()).size());
        assertEquals(0, full.rightJoin(emptyRight, onF2, "nc", Object[].class, n -> new ArrayList<>()).size());
    }

    @Test
    public void testMultiKeyJoinDuplicateRightKeys() {
        final RowDataset left = ds3(Arrays.asList("id", "name"), new Object[] { 1, "x" });
        final RowDataset right = ds3(Arrays.asList("rid", "rname", "v"), new Object[] { 1, "x", "p" }, new Object[] { 1, "x", "q" });
        final Map<String, String> on2 = new LinkedHashMap<>();
        on2.put("id", "rid");
        on2.put("name", "rname");
        final Dataset r = left.innerJoin(right, on2);
        assertEquals(2, r.size());
        assertEquals(Arrays.asList("p", "q"), r.getColumn("v"));
    }

    @Test
    public void testCombineColumnsEmptyNames() {
        final RowDataset ds3 = sample();
        assertThrows(IllegalArgumentException.class, () -> ds3.combineColumns(new ArrayList<String>(), "x", Object[].class));
        assertThrows(IllegalArgumentException.class, () -> ds3.combineColumns(new ArrayList<String>(), "x", (NoCachingNoUpdating.DisposableObjArray a) -> 1));
    }

    @Test
    public void testToMergedEntitiesIdNameResolution() {
        final RowDataset ds3 = ds3(Arrays.asList("ID", "first_name"), new Object[] { 1, "a" }, new Object[] { 1, "a" }, new Object[] { 2, "b" });
        final List<Emp> l1 = ds3.toMergedEntities(Arrays.asList("id"), Arrays.asList("ID", "first_name"), null, Emp.class);
        assertEquals(2, l1.size());
        assertEquals(1, l1.get(0).getId());
        assertEquals("a", l1.get(0).getFirstName());

        final List<Emp> l2 = ds3.toMergedEntities(Arrays.asList("firstName"), Arrays.asList("ID", "first_name"), null, Emp.class);
        assertEquals(2, l2.size());
        assertEquals("b", l2.get(1).getFirstName());

        final RowDataset ds2 = ds3(Arrays.asList("id", "FIRSTNAME"), new Object[] { 1, "a" });
        final List<Emp> l3 = ds2.toMergedEntities(Arrays.asList("id", "firstName"), Arrays.asList("id", "FIRSTNAME"), null, Emp.class);
        assertEquals(1, l3.size());
    }

    @Test
    public void testStrictPolicyUnknownPrefixedProperty() {
        final RowDataset ds3 = ds3(Arrays.asList("id", "zzz.q"), new Object[] { 1, "a" });
        final Dataset strict = ds3.withMissingPropertyPolicy(MissingPropertyPolicy.ERROR);
        assertThrows(IllegalArgumentException.class, () -> strict.toList(Emp.class));
        assertThrows(IllegalArgumentException.class, () -> strict.getRow(0, Emp.class));

        final List<Emp> lenient = ds3.toList(Emp.class);
        assertEquals(1, lenient.get(0).getId());
        assertEquals(1, ds3.getRow(0, Emp.class).getId());
    }

    @Test
    public void testToXmlNonAsciiElementNameAndBeanValue() {
        final RowDataset ds3 = ds3(Arrays.asList("id"), new Object[] { 1 });
        final String xml = ds3.toXml("élément");
        assertTrue(xml.contains("<élément>"));

        final Emp e = new Emp();
        e.setId(7);
        e.setFirstName("z");
        final RowDataset beanDs = ds3(Arrays.asList("emp"), new Object[] { e });
        final String xml2 = beanDs.toXml();
        assertTrue(xml2.contains("7"));
        assertTrue(xml2.contains("z"));
    }

    @Test
    public void testGetRowInterleavedNestedColumns() {
        final RowDataset ds3 = ds3(Arrays.asList("home.city", "work.city", "home.zip"), new Object[] { "A", "B", "Z" });
        final Holder h = ds3.getRow(0, Holder.class);
        assertEquals("A", h.getHome().getCity());
        assertEquals("Z", h.getHome().getZip());
        assertEquals("B", h.getWork().getCity());
    }

    @Test
    public void testGetRowPrefixOnNonBeanProperty() {
        final RowDataset ds3 = ds3(Arrays.asList("id.x"), new Object[] { 1 });
        assertThrows(UnsupportedOperationException.class, () -> ds3.getRow(0, Holder.class));
    }

    @Test
    public void testIteratorsNextActionWhenExhausted() {
        final RowDataset ds3 = sample();
        final BiIterator<Object, Object> bi = ds3.iterator("id", "name");
        while (bi.hasNext()) {
            bi.next();
        }
        assertThrows(java.util.NoSuchElementException.class, () -> bi.next());
        assertThrows(java.util.NoSuchElementException.class, () -> bi.next((a, b) -> {
        }));

        final TriIterator<Object, Object, Object> tri = ds3.iterator("id", "name", "age");
        while (tri.hasNext()) {
            tri.next();
        }
        assertThrows(java.util.NoSuchElementException.class, () -> tri.next());
        assertThrows(java.util.NoSuchElementException.class, () -> tri.next((a, b, c) -> {
        }));
    }

    @Test
    public void testPaginateIteratorExhausted() {
        final RowDataset ds3 = sample();
        final java.util.Iterator<Dataset> it = ds3.paginate(2).iterator();
        assertEquals(2, it.next().size());
        assertEquals(1, it.next().size());
        assertFalse(it.hasNext());
        assertThrows(java.util.NoSuchElementException.class, () -> it.next());
    }

    @Test
    public void testGroupByIdentitySingleKeyOnEmpty() {
        final RowDataset ds3 = empty2("id", "name");
        final Dataset g = ds3.groupBy(Arrays.asList("id"), Fn.identity());
        assertEquals(0, g.size());
        assertEquals(Arrays.asList("id"), new ArrayList<>(g.columnNames()));
    }

    @Test
    public void testRightJoinMultiKeyEmptyRight() {
        final RowDataset emptyRight = empty2("rid", "rname");
        final Map<String, String> on2 = new LinkedHashMap<>();
        on2.put("id", "rid");
        on2.put("name", "rname");
        final Dataset r = sample().rightJoin(emptyRight, on2);
        assertEquals(0, r.size());
        assertEquals(5, r.columnCount());
    }

    @Test
    public void testRemoveColumnsByFilterNoColumns() {
        final RowDataset ds3 = new RowDataset(new ArrayList<>(), new ArrayList<>());
        ds3.removeColumns(name -> true);
        assertEquals(0, ds3.columnCount());
    }

    // ---- deep review 2026-11-15 begin ----

    public record ReviewImmutableRecord(int id, String name) {
    }

    public static final class RawXmlCell {
        static {
            com.landawn.abacus.type.TypeFactory.registerType(RawXmlCell.class, new com.landawn.abacus.type.AbstractType<RawXmlCell>("RawXmlCell") {
                @Override
                public Class<RawXmlCell> javaType() {
                    return RawXmlCell.class;
                }

                @Override
                public String stringOf(final RawXmlCell x) {
                    return x == null ? null : x.rawXml;
                }

                @Override
                public RawXmlCell valueOf(final String str) {
                    return str == null ? null : new RawXmlCell(str);
                }

                @Override
                public void serializeTo(final CharacterWriter writer, final RawXmlCell x, final com.landawn.abacus.parser.JsonXmlSerConfig<?> config)
                        throws java.io.IOException {
                    if (x == null) {
                        writer.write("null");
                    } else {
                        writer.write(x.rawXml);
                    }
                }
            });
        }

        private final String rawXml;

        public RawXmlCell(final String rawXml) {
            this.rawXml = rawXml;
        }
    }

    @Test
    void cloneLeavesImmutableEmptyPlaceholdersIndependentOfGrowingColumns() {
        org.junit.jupiter.api.Assumptions.assumeTrue(com.landawn.abacus.parser.ParserFactory.isKryoParserAvailable());

        for (final List<Object> empty : List.<List<Object>> of(Collections.emptyList(), List.of(), java.util.stream.Stream.empty().toList(),
                ImmutableList.empty())) {
            final RowDataset input = RowDataset.fromOwnedColumns(new ArrayList<>(List.of("a", "b")), new ArrayList<>(List.of(empty, empty)),
                    Map.of("tags", empty));
            final Dataset clone = input.clone(false);
            clone.addRow(new Object[] { 1, 2 });

            assertEquals(List.of(1), clone.getColumn(0));
            assertEquals(List.of(2), clone.getColumn(1));
            assertEquals(List.of(), clone.getProperties().get("tags"), empty.getClass().getName());
            assertEquals(0, input.size());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = { false, true })
    void clonePreservesSharedStorageWhenTheColumnIsVisitedBeforeItsOwner(final boolean cycle) {
        org.junit.jupiter.api.Assumptions.assumeTrue(com.landawn.abacus.parser.ParserFactory.isKryoParserAvailable());

        final List<Object> column = new ArrayList<>(List.of(1));
        final RowDataset inner = RowDataset.fromOwnedColumns(new ArrayList<>(List.of("x")), new ArrayList<>(List.of(column)), Map.of("link", column));
        if (cycle) {
            // Kryo is still copying the first list when it encounters the owner inside it.
            inner.set(0, 0, inner);
        }
        final Dataset outer = Dataset.rows(List.of("first", "owner", "last"), new Object[][] { { column, inner, column } });
        final Dataset clone = outer.clone(false);
        final List<?> first = clone.get(0, 0);
        final Dataset owner = clone.get(0, 1);
        assertNotSame(column, first);
        assertNotSame(inner, owner);
        assertSame(first, clone.get(0, 2));
        assertSame(first, owner.getProperties().get("link"));
        assertEquals(1, first.size());
        if (cycle) {
            assertSame(owner, first.get(0));
        }
        owner.set(0, 0, 42);
        owner.addRow(new Object[] { 43 });
        assertEquals(List.of(42, 43), first);
        assertEquals(1, inner.size());
    }

    @Test
    void cloneLinksAnOwnedMutableEmptyColumnToItsMetadata() {
        org.junit.jupiter.api.Assumptions.assumeTrue(com.landawn.abacus.parser.ParserFactory.isKryoParserAvailable());

        final List<Object> column = new ArrayList<>();
        final RowDataset input = RowDataset.fromOwnedColumns(new ArrayList<>(List.of("x")), new ArrayList<>(List.of(column)), Map.of("link", column));
        final Dataset clone = input.clone(false);
        clone.addRow(new Object[] { 5 });

        assertEquals(List.of(5), clone.getProperties().get("link"));
        assertTrue(column.isEmpty());
    }

    @Test
    public void testReview_cloneEmptyDatasetAndSharedEmptyListIsolation() {
        org.junit.jupiter.api.Assumptions.assumeTrue(com.landawn.abacus.parser.ParserFactory.isKryoParserAvailable());

        final Dataset emptySingleton = Dataset.empty();
        assertTrue(emptySingleton.isFrozen());
        assertEquals(0, emptySingleton.size());
        assertEquals(0, emptySingleton.columnCount());

        final Dataset clonedEmpty = emptySingleton.clone();
        assertNotNull(clonedEmpty);
        assertEquals(0, clonedEmpty.size());
        assertEquals(0, clonedEmpty.columnCount());

        final RowDataset ds = ds3(Arrays.asList("id", "payload"), new Object[] { 1, emptySingleton }, new Object[] { 2, Collections.emptyList() });
        final Dataset copy = ds.clone();
        assertEquals(2, copy.size());
        assertEquals(0, ((Dataset) copy.get(0, 1)).columnCount());
        assertEquals(Collections.emptyList(), copy.get(1, 1));
        assertThrows(UnsupportedOperationException.class, () -> Collections.emptyList().add("x"));
        assertEquals(0, emptySingleton.columnCount());
        assertEquals(0, emptySingleton.size());

        // The assertions above never reach the guarded branch (Dataset.empty() has no columns). A zero-row Dataset
        // whose columns ARE the shared Collections.EMPTY_LIST does: r141 registered that JVM-wide singleton in Kryo's
        // original-to-copy map, so every other Collections.emptyList() in the copied graph (a property value, a cell)
        // was redirected to the clone's last, mutable column.
        final List<List<Object>> emptyColumns = new ArrayList<>();
        emptyColumns.add(Collections.emptyList());
        emptyColumns.add(Collections.emptyList());
        final Map<String, Object> properties = new HashMap<>();
        properties.put("tags", Collections.emptyList());
        final RowDataset zeroRows = RowDataset.fromOwnedColumns(new ArrayList<>(Arrays.asList("a", "b")), emptyColumns, properties);

        final Dataset zeroRowsClone = zeroRows.clone();
        assertEquals(Arrays.asList("a", "b"), zeroRowsClone.columnNames());
        assertEquals(0, zeroRowsClone.size());
        assertSame(Collections.emptyList(), zeroRowsClone.getProperties().get("tags"));
        zeroRowsClone.addRow(new Object[] { 1, 2 });
        assertEquals(1, zeroRowsClone.size());
        assertEquals(Arrays.asList(1), zeroRowsClone.getColumn("a"));
        assertEquals(Arrays.asList(2), zeroRowsClone.getColumn("b"));
        assertEquals(Collections.emptyList(), zeroRowsClone.getProperties().get("tags"));
        assertEquals(0, zeroRows.size());

        // Same graph, nested: the empty-list cells must not become the nested clone's column.
        final RowDataset outer = ds3(Arrays.asList("id", "payload"), new Object[] { 1, zeroRows }, new Object[] { 2, Collections.emptyList() },
                new Object[] { 3, Collections.emptyList() });
        final Dataset outerClone = outer.clone();
        final Dataset nestedClone = (Dataset) outerClone.get(0, 1);
        assertSame(Collections.emptyList(), outerClone.get(1, 1));
        assertSame(Collections.emptyList(), outerClone.get(2, 1));
        nestedClone.addRow(new Object[] { 7, 8 });
        assertEquals(1, nestedClone.size());
        assertEquals(Collections.emptyList(), outerClone.get(1, 1));
        assertEquals(Collections.emptyList(), outerClone.get(2, 1));
        assertEquals(0, zeroRows.size());
    }

    @Test
    public void testReview_invalidatedSliceFailsFastAcrossRemainingAccessors() {
        final RowDataset parent = sample();
        final Dataset slice = parent.slice(0, 2, Arrays.asList("id", "name"));
        final List<Object> rowView = slice.getRow(0);
        final Dataset zeroColSlice = parent.slice(0, 0, Collections.emptyList());

        parent.addRow(new Object[] { 99, "z", 99 });

        assertThrows(java.util.ConcurrentModificationException.class, () -> slice.getColumn(0));
        assertThrows(java.util.ConcurrentModificationException.class, () -> slice.getColumn(99));
        assertThrows(java.util.ConcurrentModificationException.class, rowView::size);
        assertThrows(java.util.ConcurrentModificationException.class, () -> rowView.get(0));
        assertThrows(java.util.ConcurrentModificationException.class, () -> rowView.get(99));
        assertThrows(java.util.ConcurrentModificationException.class, zeroColSlice::columnMap);
        assertThrows(java.util.ConcurrentModificationException.class, zeroColSlice::hashCode);
        assertThrows(java.util.ConcurrentModificationException.class, zeroColSlice::toString);
        assertThrows(java.util.ConcurrentModificationException.class, () -> slice.toMergedEntities(Emp.class));
        assertThrows(java.util.ConcurrentModificationException.class, () -> slice.toMergedEntities("id", Emp.class));
        assertThrows(java.util.ConcurrentModificationException.class, () -> slice.toMergedEntities(Arrays.asList("id"), Emp.class));
        assertThrows(java.util.ConcurrentModificationException.class, () -> slice.rollup(Arrays.asList("id")));
        assertThrows(java.util.ConcurrentModificationException.class, () -> slice.cube(Arrays.asList("id")));
        assertThrows(java.util.ConcurrentModificationException.class, () -> zeroColSlice.rollup(null));
        assertThrows(java.util.ConcurrentModificationException.class, () -> zeroColSlice.cube(Collections.emptyList()));
        assertThrows(java.util.ConcurrentModificationException.class, () -> slice.distinctBy(Arrays.asList("id")));
    }

    @Test
    public void testReview_columnsStreamFailsFastOnInvalidatedSlice() throws Exception {
        // Only a slice invalidated by its parent is detected; a structural change of a plain Dataset while a
        // columns() stream is outstanding is unsupported and not checked since 2026-11-27.
        final RowDataset parent = sample();
        final Dataset zeroColSlice = parent.slice(0, 0, Collections.emptyList());
        final Stream<ImmutableList<Object>> sliceStream = zeroColSlice.columns();
        parent.removeRow(0);
        assertThrows(java.util.ConcurrentModificationException.class, sliceStream::toList);
    }

    @Test
    public void testReview_trailingDotColumnNamesInGetRowToListAndToMergedEntities() {
        final RowDataset ds = ds3(Arrays.asList("id", "home."), new Object[] { 1, "notAnAddr" });

        final Holder rowHolder = ds.getRow(0, Holder.class);
        assertEquals(1, rowHolder.getId());
        assertNull(rowHolder.getHome());

        final List<Holder> listHolders = ds.toList(Holder.class);
        assertEquals(1, listHolders.size());
        assertEquals(1, listHolders.get(0).getId());
        assertNull(listHolders.get(0).getHome());

        final List<Holder> entityHolders = ds.toEntities(null, Holder.class);
        assertEquals(1, entityHolders.size());
        assertEquals(1, entityHolders.get(0).getId());
        assertNull(entityHolders.get(0).getHome());

        final List<Holder> mergedHolders = ds.toMergedEntities("id", Holder.class);
        assertEquals(1, mergedHolders.size());
        assertEquals(1, mergedHolders.get(0).getId());
        assertNull(mergedHolders.get(0).getHome());

        final Dataset strict = ds.withMissingPropertyPolicy(MissingPropertyPolicy.ERROR);
        assertThrows(IllegalArgumentException.class, () -> strict.getRow(0, Holder.class));
        assertThrows(IllegalArgumentException.class, () -> strict.toList(Holder.class));
        assertThrows(IllegalArgumentException.class, () -> strict.toEntities(null, Holder.class));
        assertThrows(IllegalArgumentException.class, () -> strict.toMergedEntities("id", Holder.class));
    }

    @Test
    public void testReview_rowSupplierRejectsImmutableBeansValidatesUpFrontAndChecksIncompatibleRows() {
        final RowDataset ds = ds3(Arrays.asList("id", "firstName"), new Object[] { 1, "a" }, new Object[] { 2, "b" });

        assertThrows(UnsupportedOperationException.class, () -> ds.getRow(0, n -> new ReviewImmutableRecord(0, "")));
        assertThrows(UnsupportedOperationException.class, () -> ds.getRow(0, n -> G120VCopyingParent.builder().id(0).build()));
        assertThrows(UnsupportedOperationException.class, () -> ds.firstRow(n -> new ReviewImmutableRecord(0, "")));
        assertThrows(UnsupportedOperationException.class, () -> ds.lastRow(n -> new ReviewImmutableRecord(0, "")));
        assertThrows(UnsupportedOperationException.class, () -> ds.toList(0, 0, n -> new ReviewImmutableRecord(0, "")));
        assertThrows(UnsupportedOperationException.class, () -> ds.toList(0, 2, n -> new ReviewImmutableRecord(0, "")));
        assertThrows(UnsupportedOperationException.class, () -> ds.stream(0, 0, n -> new ReviewImmutableRecord(0, "")));
        assertThrows(UnsupportedOperationException.class, () -> ds.stream(n -> new ReviewImmutableRecord(0, "")));

        final boolean[] mapSupplierCalled = { false };
        assertThrows(UnsupportedOperationException.class, () -> ds.toMap("id", Arrays.asList("id", "firstName"), n -> new ReviewImmutableRecord(0, ""), len -> {
            mapSupplierCalled[0] = true;
            return new LinkedHashMap<>();
        }));
        assertFalse(mapSupplierCalled[0]);

        assertThrows(IllegalArgumentException.class, () -> ds.toMap("id", Arrays.asList("id", "firstName"), n -> "unsupported", len -> {
            mapSupplierCalled[0] = true;
            return new LinkedHashMap<>();
        }));
        assertFalse(mapSupplierCalled[0]);

        assertThrows(IllegalArgumentException.class, () -> ds.toMap("id", Arrays.asList("id", "firstName"), n -> new Object[1], len -> {
            mapSupplierCalled[0] = true;
            return new LinkedHashMap<>();
        }));
        assertFalse(mapSupplierCalled[0]);

        final boolean[] multimapSupplierCalled = { false };
        assertThrows(UnsupportedOperationException.class,
                () -> ds.toMultimap("id", Arrays.asList("id", "firstName"), n -> new ReviewImmutableRecord(0, ""), len -> {
                    multimapSupplierCalled[0] = true;
                    return CommonUtil.newListMultimap();
                }));
        assertFalse(multimapSupplierCalled[0]);

        assertThrows(IllegalArgumentException.class, () -> ds.toMultimap("id", Arrays.asList("id", "firstName"), n -> "unsupported", len -> {
            multimapSupplierCalled[0] = true;
            return CommonUtil.newListMultimap();
        }));
        assertFalse(multimapSupplierCalled[0]);

        assertThrows(IllegalArgumentException.class, () -> ds.toMultimap("id", Arrays.asList("id", "firstName"), n -> new Object[1], len -> {
            multimapSupplierCalled[0] = true;
            return CommonUtil.newListMultimap();
        }));
        assertFalse(multimapSupplierCalled[0]);

        assertThrows(IllegalArgumentException.class, () -> ds.stream(0, 0, n -> "unsupported"));

        final int[] listCalls = { 0 };
        final java.util.function.IntFunction<Object> mixedListSupplier = n -> listCalls[0]++ == 0 ? new Emp() : new Holder();
        assertThrows(ClassCastException.class, () -> ds.toList(0, 2, mixedListSupplier));

        final int[] mapCalls = { 0 };
        final java.util.function.IntFunction<Object> mixedMapSupplier = n -> mapCalls[0]++ == 0 ? new Emp() : new Holder();
        assertThrows(ClassCastException.class, () -> ds.toMap("id", Arrays.asList("id", "firstName"), mixedMapSupplier));

        final int[] multimapCalls = { 0 };
        final java.util.function.IntFunction<Object> mixedMultimapSupplier = n -> multimapCalls[0]++ == 0 ? new Emp() : new Holder();
        assertThrows(ClassCastException.class, () -> ds.toMultimap("id", Arrays.asList("id", "firstName"), mixedMultimapSupplier));

        final int[] streamCalls = { 0 };
        final java.util.function.IntFunction<Object> mixedStreamSupplier = n -> streamCalls[0]++ == 0 ? new Emp() : new Holder();
        assertThrows(ClassCastException.class, () -> ds.stream(mixedStreamSupplier).toList());
    }

    @Test
    public void testReview_callerCollectionMutationInCallbacks() {
        // Mutating the caller's input collection inside callbacks must not corrupt or fail the operation:
        final RowDataset dsCallerRename = sample();
        final List<String> renameSel = new ArrayList<>(Arrays.asList("id", "name"));
        dsCallerRename.renameColumns(renameSel, c -> {
            renameSel.clear();
            return c + "_r";
        });
        assertEquals(Arrays.asList("id_r", "name_r", "age"), new ArrayList<>(dsCallerRename.columnNames()));

        final RowDataset dsCallerUpdate = sample();
        final List<String> updateSel = new ArrayList<>(Arrays.asList("id", "age"));
        dsCallerUpdate.updateColumns(updateSel, (i, c, v) -> {
            updateSel.clear();
            return ((Integer) v) + 1;
        });
        assertEquals(Arrays.asList(2, 3, 4), dsCallerUpdate.getColumn("id"));
        assertEquals(Arrays.asList(11, 21, 31), dsCallerUpdate.getColumn("age"));

        final RowDataset dsCallerFlatMap = sample();
        final List<String> copyCols1 = new ArrayList<>(Arrays.asList("age"));
        final Dataset flat1 = dsCallerFlatMap.flatMapColumn("id", "x", copyCols1, v -> {
            copyCols1.clear();
            return Arrays.asList(v, v);
        });
        assertEquals(Arrays.asList("age", "x"), new ArrayList<>(flat1.columnNames()));
        assertEquals(6, flat1.size());

        final List<String> copyCols2 = new ArrayList<>(Arrays.asList("age"));
        final Dataset flat2 = dsCallerFlatMap.flatMapColumns(Arrays.asList("id", "name"), "x", copyCols2, a -> {
            copyCols2.clear();
            return Arrays.asList(a.get(0));
        });
        assertEquals(Arrays.asList("age", "x"), new ArrayList<>(flat2.columnNames()));
        assertEquals(3, flat2.size());
    }

    @Test
    public void testReview_tupleFilterMapFlatMapAndMultiKeyGroupByOverloads() {
        final RowDataset dsOk = sample();
        assertEquals(2, dsOk.filter(Tuple.of("id", "age"), (a, b) -> ((Integer) a) > 1).size());
        assertEquals(1, dsOk.filter(Tuple.of("id", "name", "age"), (a, b, c) -> "b".equals(b)).size());
        assertEquals(Arrays.asList(11, 22, 33),
                dsOk.mapColumns(Tuple.of("id", "age"), "x", Arrays.asList("name"), (a, b) -> (Integer) a + (Integer) b).getColumn("x"));
        assertEquals(6, dsOk.flatMapColumns(Tuple.of("id", "age"), "x", Arrays.asList("name"), (a, b) -> Arrays.asList(a, b)).size());
        assertEquals(3, dsOk.size());

        final List<String> keys = Arrays.asList("id", "name");
        final Dataset grouped = dsOk.groupBy(keys, v -> v.get(0), "age", "ages", Collectors.toList());
        assertEquals(Arrays.asList("id", "name", "ages"), new ArrayList<>(grouped.columnNames()));
        assertEquals(Arrays.asList(Arrays.asList(10), Arrays.asList(20), Arrays.asList(30)), grouped.getColumn("ages"));
        assertEquals(3, dsOk.size());
    }

    @Test
    public void testReview_xmlExportCrossNestedCdataAndCommentMarkers() {
        final RowDataset cdataWithCommentEnd = ds3(Arrays.asList("raw"), new Object[] { new RawXmlCell("<![CDATA[before --> &#0; after]]>") });
        final String xml1 = cdataWithCommentEnd.toXml();
        assertTrue(xml1.contains("<![CDATA[before --> &#0; after]]>"));

        final RowDataset commentWithCdataEnd = ds3(Arrays.asList("raw"), new Object[] { new RawXmlCell("<!-- before ]]> &#0; after -->") });
        final String xml2 = commentWithCdataEnd.toXml();
        assertTrue(xml2.contains("<!-- before ]]> &#0; after -->"));

        final RowDataset invalidAfterCdata = ds3(Arrays.asList("raw"), new Object[] { new RawXmlCell("<![CDATA[ok]]>&#0;") });
        assertThrows(IllegalArgumentException.class, invalidAfterCdata::toXml);

        final RowDataset invalidAfterComment = ds3(Arrays.asList("raw"), new Object[] { new RawXmlCell("<!-- ok -->&#0;") });
        assertThrows(IllegalArgumentException.class, invalidAfterComment::toXml);
    }

    @Test
    public void testReview_printlnAndExportWriterFailureDoesNotWritePrefixOrDoubleFlush() {
        final Object badCell = new Object() {
            @Override
            public String toString() {
                throw new IllegalStateException("cell toString failed");
            }
        };
        final RowDataset badPrintDs = ds3(Arrays.asList("col"), new Object[] { badCell });
        final java.io.StringWriter sw = new java.io.StringWriter();
        assertThrows(IllegalStateException.class, () -> badPrintDs.println(0, badPrintDs.size(), badPrintDs.columnNames(), "PREFIX:", sw));
        assertEquals("", sw.toString());

        final RowDataset okDs = sample();
        final java.util.function.Supplier<Tuple2<java.io.Writer, int[]>> failingWriterSupplier = () -> {
            final int[] attempts = { 0 };
            final java.io.Writer w = new java.io.Writer() {
                @Override
                public void write(final char[] cbuf, final int off, final int len) throws java.io.IOException {
                    attempts[0]++;
                    throw new java.io.IOException("writer failed");
                }

                @Override
                public void flush() throws java.io.IOException {
                    attempts[0]++;
                    throw new java.io.IOException("flush failed");
                }

                @Override
                public void close() {
                }
            };
            return Tuple.of(w, attempts);
        };

        final Tuple2<java.io.Writer, int[]> pw = failingWriterSupplier.get();
        assertThrows(com.landawn.abacus.exception.UncheckedIOException.class, () -> okDs.println(0, okDs.size(), okDs.columnNames(), "P:", pw._1));
        assertEquals(1, pw._2[0]);

        final Tuple2<java.io.Writer, int[]> jw = failingWriterSupplier.get();
        assertThrows(com.landawn.abacus.exception.UncheckedIOException.class, () -> okDs.toJson(jw._1));
        assertEquals(1, jw._2[0]);

        final Tuple2<java.io.Writer, int[]> xw = failingWriterSupplier.get();
        assertThrows(com.landawn.abacus.exception.UncheckedIOException.class, () -> okDs.toXml(xw._1));
        assertEquals(1, xw._2[0]);

        final Tuple2<java.io.Writer, int[]> cw = failingWriterSupplier.get();
        assertThrows(com.landawn.abacus.exception.UncheckedIOException.class, () -> okDs.toCsv(cw._1));
        assertEquals(1, cw._2[0]);

        final java.util.function.Supplier<Tuple2<java.io.OutputStream, int[]>> failingStreamSupplier = () -> {
            final int[] attempts = { 0 };
            final java.io.OutputStream os = new java.io.OutputStream() {
                @Override
                public void write(final int b) throws java.io.IOException {
                    attempts[0]++;
                    throw new java.io.IOException("stream failed");
                }

                @Override
                public void write(final byte[] b, final int off, final int len) throws java.io.IOException {
                    attempts[0]++;
                    throw new java.io.IOException("stream failed");
                }

                @Override
                public void flush() throws java.io.IOException {
                    attempts[0]++;
                    throw new java.io.IOException("stream flush failed");
                }
            };
            return Tuple.of(os, attempts);
        };

        final Tuple2<java.io.OutputStream, int[]> jos = failingStreamSupplier.get();
        assertThrows(com.landawn.abacus.exception.UncheckedIOException.class, () -> okDs.toJson(jos._1));
        assertEquals(1, jos._2[0]);

        final Tuple2<java.io.OutputStream, int[]> xos = failingStreamSupplier.get();
        assertThrows(com.landawn.abacus.exception.UncheckedIOException.class, () -> okDs.toXml(xos._1));
        assertEquals(1, xos._2[0]);
    }

    private record ReviewImmutableRow(String a, int b) {
    }

    @Test
    public void testReview_toListEmptyRangeValidatesRowSupplierObjectArrayCapacityUpFront() {
        final RowDataset ds = ds3(Arrays.asList("a", "b"), new Object[] { "x", 1 }, new Object[] { "y", 2 });
        assertThrows(IllegalArgumentException.class, () -> ds.toList(0, 0, n -> new Object[1]));
        assertThrows(IllegalArgumentException.class, () -> ds.toList(0, 0, Arrays.asList("a", "b"), n -> new Object[1]));
        assertTrue(ds.toList(0, 0, n -> new Object[2]).isEmpty());
        assertTrue(ds.toList(0, 0, n -> new Object[3]).isEmpty());

        final RowDataset emptyDs = new RowDataset(Arrays.asList("a", "b"), Arrays.<List<Object>> asList(new ArrayList<>(), new ArrayList<>()));
        assertThrows(IllegalArgumentException.class, () -> emptyDs.toList(n -> new Object[1]));
        assertTrue(emptyDs.toList(n -> new Object[2]).isEmpty());

        // Stream rowSupplier overloads also fail eagerly on unsupported types and immutable records even on empty ranges.
        assertThrows(IllegalArgumentException.class, () -> ds.stream(0, 0, n -> "unsupported"));
        assertThrows(UnsupportedOperationException.class, () -> ds.stream(0, 0, n -> new ReviewImmutableRow("x", 1)));

        // Rollup and cube fail fast with ConcurrentModificationException on invalidated slices.
        final Dataset slice = ds.slice(0, 1);
        ds.addRow(new Object[] { "z", 3 });
        assertThrows(java.util.ConcurrentModificationException.class, () -> slice.rollup(Arrays.asList("a")));
        assertThrows(java.util.ConcurrentModificationException.class, () -> slice.cube(Arrays.asList("a")));
    }

    @Test
    public void testConvertColumns_keySetEntrySetOrderMismatch() {
        // Map whose keySet() and entrySet() iterate in opposite orders must pair each column with its own target type.
        final RowDataset ds = ds3(Arrays.asList("a", "b"), new Object[] { "1", "2" }, new Object[] { "3", "4" });
        final Map<String, Class<?>> mismatchedOrderMap = new java.util.AbstractMap<>() {
            @Override
            public Set<String> keySet() {
                final java.util.LinkedHashSet<String> keys = new java.util.LinkedHashSet<>();
                keys.add("a");
                keys.add("b");
                return keys;
            }

            @Override
            public Set<Entry<String, Class<?>>> entrySet() {
                final java.util.LinkedHashSet<Entry<String, Class<?>>> entries = new java.util.LinkedHashSet<>();
                entries.add(new SimpleImmutableEntry<>("b", Integer.class));
                entries.add(new SimpleImmutableEntry<>("a", Long.class));
                return entries;
            }
        };

        ds.convertColumns(mismatchedOrderMap);
        assertEquals(Arrays.asList(1L, 3L), ds.getColumn("a"));
        assertEquals(Arrays.asList(2, 4), ds.getColumn("b"));
    }

    @Test
    public void testUpdateAndReplaceCallbacksFreezingDatasetThrowIllegalStateException() {
        final RowDataset ds1 = ds3(Arrays.asList("a"), new Object[] { 1 }, new Object[] { 2 });
        assertThrows(IllegalStateException.class, () -> ds1.updateColumn("a", x -> {
            ds1.freeze();
            return 99;
        }));
        assertTrue(ds1.isFrozen());
        assertEquals(Arrays.asList(1, 2), ds1.getColumn("a"));

        final RowDataset ds2 = ds3(Arrays.asList("a"), new Object[] { 1 }, new Object[] { 2 });
        assertThrows(IllegalStateException.class, () -> ds2.updateColumns(Arrays.asList("a"), (i, c, v) -> {
            ds2.freeze();
            return 99;
        }));
        assertTrue(ds2.isFrozen());
        assertEquals(Arrays.asList(1, 2), ds2.getColumn("a"));

        final RowDataset ds3a = ds3(Arrays.asList("a"), new Object[] { 1 }, new Object[] { 2 });
        assertThrows(IllegalStateException.class, () -> ds3a.updateAll(x -> {
            ds3a.freeze();
            return 99;
        }));
        assertTrue(ds3a.isFrozen());
        assertEquals(Arrays.asList(1, 2), ds3a.getColumn("a"));

        final RowDataset ds3b = ds3(Arrays.asList("a"), new Object[] { 1 }, new Object[] { 2 });
        assertThrows(IllegalStateException.class, () -> ds3b.updateAll((i, c, v) -> {
            ds3b.freeze();
            return 99;
        }));
        assertTrue(ds3b.isFrozen());
        assertEquals(Arrays.asList(1, 2), ds3b.getColumn("a"));

        final RowDataset ds4a = ds3(Arrays.asList("a"), new Object[] { 1 }, new Object[] { 2 });
        assertThrows(IllegalStateException.class, () -> ds4a.replaceIf(x -> {
            ds4a.freeze();
            return true;
        }, 99));
        assertTrue(ds4a.isFrozen());
        assertEquals(Arrays.asList(1, 2), ds4a.getColumn("a"));

        final RowDataset ds4b = ds3(Arrays.asList("a"), new Object[] { 1 }, new Object[] { 2 });
        assertThrows(IllegalStateException.class, () -> ds4b.replaceIf((i, c, v) -> {
            ds4b.freeze();
            return true;
        }, 99));
        assertTrue(ds4b.isFrozen());
        assertEquals(Arrays.asList(1, 2), ds4b.getColumn("a"));
    }

    @Test
    void exportValidatesTheSerializedTextOfBigNumberSubclasses() {
        final java.math.BigDecimal decimal = new java.math.BigDecimal(1) {
            @Override
            public String toString() {
                return "NaN";
            }
        };
        final java.math.BigInteger integer = new java.math.BigInteger("2") {
            @Override
            public String toString() {
                return "&#0;";
            }
        };

        // The number handler writes subclass text verbatim. Both formats must check it before publishing the cell.
        final Dataset json = Dataset.rows(List.of("amount"), new Object[][] { { java.math.BigDecimal.ONE }, { decimal } });
        final Dataset xml = Dataset.rows(List.of("amount"), new Object[][] { { java.math.BigInteger.TWO }, { integer } });
        assertEquals("Cannot export JSON: invalid value at row 1, column 'amount'", assertThrows(IllegalArgumentException.class, json::toJson).getMessage());
        assertEquals("Cannot export XML: invalid value at row 1, column 'amount'", assertThrows(IllegalArgumentException.class, xml::toXml).getMessage());
    }

    @Test
    public void testToXml_processingInstructionsAndStrictCharRefValidation() {
        // Character references are literal inside a processing instruction. A comment marker cannot extend it past "?>".
        final Dataset pi = ds3(List.of("c"), new Object[] { new RawXmlCell("<?note &#0;?>") });
        assertTrue(pi.toXml().contains("<?note &#0;?>"));
        final Dataset invalidAfterPi = ds3(List.of("c"), new Object[] { new RawXmlCell("<?note <!-- ?>&#0;") });
        assertThrows(IllegalArgumentException.class, invalidAfterPi::toXml);

        // XML 1.0 [66] permits ASCII digits only and no leading sign.
        for (final String malformed : new String[] { "&#x+41;", "&#+65;", "&#-65;", "&#\u0666\u0665;", "&#x\u0664\u0661;", "&#;", "&#x;", "&#x110000;" }) {
            final Dataset invalid = ds3(List.of("c"), new Object[] { new RawXmlCell(malformed) });
            assertThrows(IllegalArgumentException.class, invalid::toXml, malformed);
        }

        final String valid = "&#65;&#x41;&#x1F600;";
        assertTrue(ds3(List.of("c"), new Object[] { new RawXmlCell(valid) }).toXml().contains(valid));
    }

    // ---- deep review 2026-11-15 end ----

    // ---- 2026-11-24: freezing callbacks, groupBy modification checks, pooled export writers after a failure ----

    private static void assertUnchangedSample(final RowDataset ds) {
        assertTrue(ds.isFrozen());
        assertEquals(Arrays.asList("id", "name", "age"), ds.columnNames());
        assertEquals(Arrays.asList(1, 2, 3), ds.getColumn("id"));
        assertEquals(Arrays.asList("a", "b", "c"), ds.getColumn("name"));
        assertEquals(Arrays.asList(10, 20, 30), ds.getColumn("age"));
    }

    @Test
    public void testAddColumnCallbacksFreezingDatasetThrowIllegalStateException() {
        // The callback runs while the Dataset is still mutable; freezing it from inside the callback must stop the
        // operation with the frozen-state IllegalStateException before the new column is published.
        final RowDataset ds1 = sample();
        assertThrows(IllegalStateException.class, () -> ds1.addColumn("x", "id", v -> {
            ds1.freeze();
            return v;
        }));
        assertUnchangedSample(ds1);

        final RowDataset ds1p = sample();
        assertThrows(IllegalStateException.class, () -> ds1p.addColumn(0, "x", "id", v -> {
            ds1p.freeze();
            return v;
        }));
        assertUnchangedSample(ds1p);

        final RowDataset ds2 = sample();
        assertThrows(IllegalStateException.class, () -> ds2.addColumn("x", Arrays.asList("id", "age"), (DisposableObjArray row) -> {
            ds2.freeze();
            return row.get(0);
        }));
        assertUnchangedSample(ds2);

        final RowDataset ds2p = sample();
        assertThrows(IllegalStateException.class, () -> ds2p.addColumn(1, "x", Arrays.asList("id", "age"), (DisposableObjArray row) -> {
            ds2p.freeze();
            return row.get(0);
        }));
        assertUnchangedSample(ds2p);

        final RowDataset ds3 = sample();
        assertThrows(IllegalStateException.class, () -> ds3.addColumn("x", Tuple.of("id", "age"), (a, b) -> {
            ds3.freeze();
            return a;
        }));
        assertUnchangedSample(ds3);

        final RowDataset ds3p = sample();
        assertThrows(IllegalStateException.class, () -> ds3p.addColumn(2, "x", Tuple.of("id", "age"), (a, b) -> {
            ds3p.freeze();
            return a;
        }));
        assertUnchangedSample(ds3p);

        final RowDataset ds4 = sample();
        assertThrows(IllegalStateException.class, () -> ds4.addColumn("x", Tuple.of("id", "name", "age"), (a, b, c) -> {
            ds4.freeze();
            return a;
        }));
        assertUnchangedSample(ds4);

        final RowDataset ds4p = sample();
        assertThrows(IllegalStateException.class, () -> ds4p.addColumn(3, "x", Tuple.of("id", "name", "age"), (a, b, c) -> {
            ds4p.freeze();
            return a;
        }));
        assertUnchangedSample(ds4p);
    }

    @Test
    public void testDivideColumnCallbacksFreezingDatasetThrowIllegalStateException() {
        final RowDataset ds1 = sample();
        assertThrows(IllegalStateException.class, () -> ds1.divideColumn("name", Arrays.asList("n1", "n2"), v -> {
            ds1.freeze();
            return Arrays.asList(v, v);
        }));
        assertUnchangedSample(ds1);

        final RowDataset ds2 = sample();
        assertThrows(IllegalStateException.class, () -> ds2.divideColumn("name", Arrays.asList("n1", "n2"), (Object v, Object[] output) -> {
            ds2.freeze();
            output[0] = v;
            output[1] = v;
        }));
        assertUnchangedSample(ds2);

        final RowDataset ds3 = sample();
        assertThrows(IllegalStateException.class,
                () -> ds3.divideColumn("name", Tuple.of("n1", "n2"), (Object v, com.landawn.abacus.util.Pair<Object, Object> output) -> {
                    ds3.freeze();
                    output.set(v, v);
                }));
        assertUnchangedSample(ds3);

        final RowDataset ds4 = sample();
        assertThrows(IllegalStateException.class,
                () -> ds4.divideColumn("name", Tuple.of("n1", "n2", "n3"), (Object v, com.landawn.abacus.util.Triple<Object, Object, Object> output) -> {
                    ds4.freeze();
                    output.set(v, v, v);
                }));
        assertUnchangedSample(ds4);
    }

    @Test
    public void testRenameColumnsCallbackFreezingDatasetThrowsIllegalStateException() {
        final RowDataset ds1 = sample();
        assertThrows(IllegalStateException.class, () -> ds1.renameColumns(Arrays.asList("id", "age"), c -> {
            ds1.freeze();
            return c + "_new";
        }));
        assertUnchangedSample(ds1);

        final RowDataset ds2 = sample();
        assertThrows(IllegalStateException.class, () -> ds2.renameColumns(c -> {
            ds2.freeze();
            return c + "_new";
        }));
        assertUnchangedSample(ds2);
    }

    @Test
    public void testConvertColumnsFreezingDuringTheCallThrowsIllegalStateException() {
        // 1) The caller's map freezes the Dataset while its entries are being read.
        final RowDataset ds1 = sample();
        final Map<String, Class<?>> freezingMap = new LinkedHashMap<>() {
            private static final long serialVersionUID = 1L;

            @Override
            public Set<Map.Entry<String, Class<?>>> entrySet() {
                ds1.freeze();
                return super.entrySet();
            }
        };
        freezingMap.put("id", String.class);
        assertThrows(IllegalStateException.class, () -> ds1.convertColumns(freezingMap));
        assertUnchangedSample(ds1);

        // 2) A cell value freezes the Dataset while it is being converted (String conversion calls toString()).
        final RowDataset[] ref = new RowDataset[1];
        final Object freezingCell = new Object() {
            @Override
            public String toString() {
                ref[0].freeze();
                return "frozen";
            }
        };
        final RowDataset ds2 = ds3(Arrays.asList("a", "b"), new Object[] { freezingCell, 1 }, new Object[] { 2, 3 });
        ref[0] = ds2;
        final Map<String, Class<?>> targets = new LinkedHashMap<>();
        targets.put("a", String.class);
        targets.put("b", String.class);
        assertThrows(IllegalStateException.class, () -> ds2.convertColumns(targets));
        assertTrue(ds2.isFrozen());
        // Nothing is written back: every selected column keeps its original values.
        assertTrue(ds2.getColumn("a").get(0) == freezingCell);
        assertEquals(2, (Integer) ds2.getColumn("a").get(1));
        assertEquals(Arrays.asList(1, 3), ds2.getColumn("b"));
    }

    /** Returns one of the private writer pools of {@code Objectory}, for a test that must control its exact contents. */
    @SuppressWarnings("unchecked")
    private static java.util.Queue<Object> objectoryPool(final String fieldName) throws Exception {
        final java.lang.reflect.Field field = Objectory.class.getDeclaredField(fieldName);
        field.setAccessible(true);

        return (java.util.Queue<Object>) field.get(null);
    }

    /**
     * Runs {@code failingExport} on a drained pool, then checks that every writer it pooled was cleared and that the next
     * export, which borrows exactly those writers, produces {@code expected} - nothing of the failed export leaks into it.
     */
    private static void assertFailedExportPoolsAClearedWriter(final String poolName, final Class<? extends Throwable> expectedError,
            final org.junit.jupiter.api.function.Executable failingExport, final java.util.function.Supplier<String> nextExport, final String expected)
            throws Exception {
        final java.util.Queue<Object> pool = objectoryPool(poolName);
        final List<Object> saved = new ArrayList<>();

        for (Object pooled = pool.poll(); pooled != null; pooled = pool.poll()) {
            saved.add(pooled);
        }

        try {
            assertThrows(expectedError, failingExport, poolName);
            // JSON exports also borrow a scratch writer from the same pool, so one failed export can pool two writers.
            assertTrue(pool.size() >= 1, poolName + ": the failed export's writers are reset and pooled");
            final List<Object> failedWriters = new ArrayList<>(pool);

            for (final Object pooled : failedWriters) {
                final BufferedWriter failed = (BufferedWriter) pooled;
                assertEquals(0, failed.nextChar, poolName);
                assertEquals(0, failed.count, poolName);
                assertNull(failed._cbuf, poolName);
                assertNull(failed.value, poolName);
                assertNull(failed.out, poolName);
            }

            assertEquals(expected, nextExport.get(), poolName + ": the next borrower must start empty");
            // The next export borrowed (and returned) exactly the writers the failed export pooled.
            assertEquals(failedWriters.size(), pool.size(), poolName);
            assertTrue(failedWriters.stream().allMatch(w -> pool.stream().anyMatch(p -> p == w)), poolName);
        } finally {
            pool.clear();
            pool.addAll(saved);
        }
    }

    private static java.io.Writer exportTarget(final boolean failOnWrite, final StringBuilder accepted) {
        return new java.io.Writer() {
            @Override
            public void write(final char[] cbuf, final int off, final int len) throws java.io.IOException {
                if (failOnWrite) {
                    throw new java.io.IOException("write failed");
                }

                accepted.append(cbuf, off, len);
            }

            @Override
            public void flush() throws java.io.IOException {
                throw new java.io.IOException("flush failed");
            }

            @Override
            public void close() {
            }
        };
    }

    private static java.io.OutputStream failingExportStream() {
        return new java.io.OutputStream() {
            @Override
            public void write(final int b) throws java.io.IOException {
                throw new java.io.IOException("stream failed");
            }
        };
    }

    @Test
    public void testFailedExportToWriterOrStreamNeverHandsStaleContentToTheNextBorrower() throws Exception {
        final RowDataset ds = sample();
        final String csv = ds.toCsv();
        final String json = ds.toJson();
        final String xml = ds.toXml();
        final java.io.StringWriter printed = new java.io.StringWriter();
        ds.println(printed);
        final String table = printed.toString();

        final java.util.function.Function<java.util.function.Consumer<java.io.Writer>, java.util.function.Supplier<String>> toWriter = export -> () -> {
            final java.io.StringWriter sw = new java.io.StringWriter();
            export.accept(sw);
            return sw.toString();
        };
        final java.util.function.Function<java.util.function.Consumer<java.io.OutputStream>, java.util.function.Supplier<String>> toStream = export -> () -> {
            final java.io.ByteArrayOutputStream os = new java.io.ByteArrayOutputStream();
            export.accept(os);
            return os.toString(java.nio.charset.StandardCharsets.UTF_8);
        };
        final String csvPool = CsvUtil.isBackSlashEscapeCharForWrite() ? "backSlashBufferedCsvWriterPool" : "bufferedCsvWriterPool";
        final Class<com.landawn.abacus.exception.UncheckedIOException> ioError = com.landawn.abacus.exception.UncheckedIOException.class;

        for (final boolean failOnWrite : new boolean[] { true, false }) {
            final StringBuilder accepted = new StringBuilder();

            assertFailedExportPoolsAClearedWriter(csvPool, ioError, () -> ds.toCsv(exportTarget(failOnWrite, accepted)), toWriter.apply(ds::toCsv), csv);
            assertFailedExportPoolsAClearedWriter("bufferedJsonWriterPool", ioError, () -> ds.toJson(exportTarget(failOnWrite, accepted)),
                    toWriter.apply(ds::toJson), json);
            assertFailedExportPoolsAClearedWriter("bufferedXmlWriterPool", ioError, () -> ds.toXml(exportTarget(failOnWrite, accepted)),
                    toWriter.apply(ds::toXml), xml);
            assertFailedExportPoolsAClearedWriter("bufferedWriterPool", ioError, () -> ds.println(exportTarget(failOnWrite, accepted)),
                    toWriter.apply(ds::println), table);
        }

        assertFailedExportPoolsAClearedWriter("bufferedJsonWriterPool", ioError, () -> ds.toJson(failingExportStream()), toStream.apply(ds::toJson), json);
        assertFailedExportPoolsAClearedWriter("bufferedXmlWriterPool", ioError, () -> ds.toXml(failingExportStream()), toStream.apply(ds::toXml), xml);
    }

    @Test
    public void testFailedExportToStringNeverHandsStaleContentToTheNextBorrower() throws Exception {
        // The String overloads write into an internal-buffer writer; a value rejected half-way leaves the rows before it
        // in that buffer, and the writer is recycled in the finally block.
        final RowDataset ok = sample();
        final RowDataset badJson = ds3(Arrays.asList("id", "d"), new Object[] { 1, 1.5d }, new Object[] { 2, Double.NaN });
        final RowDataset badXml = ds3(Arrays.asList("id", "s"), new Object[] { 1, "fine" }, new Object[] { 2, "bad\u0001" });

        assertFailedExportPoolsAClearedWriter("bufferedJsonWriterPool", IllegalArgumentException.class, badJson::toJson, ok::toJson, ok.toJson());
        assertFailedExportPoolsAClearedWriter("bufferedXmlWriterPool", IllegalArgumentException.class, badXml::toXml, ok::toXml, ok.toXml());
    }

    private static RowDataset unsortedWithDuplicates() {
        return ds3(Arrays.asList("id", "name"), new Object[] { 3, "c" }, new Object[] { 1, "a" }, new Object[] { 1, "a" }, new Object[] { 2, "b" });
    }

    private static void assertFrozenAndUnchanged(final RowDataset ds) {
        assertTrue(ds.isFrozen());
        assertEquals(Arrays.asList("id", "name"), ds.columnNames());
        assertEquals(Arrays.asList(3, 1, 1, 2), ds.getColumn("id"));
        assertEquals(Arrays.asList("c", "a", "a", "b"), ds.getColumn("name"));
    }

    @Test
    public void testUpdateRowCallbackFreezingDatasetThrowsIllegalStateException() {
        final RowDataset ds = unsortedWithDuplicates();
        assertThrows(IllegalStateException.class, () -> ds.updateRow(0, v -> {
            ds.freeze();
            return v + "!";
        }));
        assertFrozenAndUnchanged(ds);
    }

    @Test
    public void testUpdateRowsCallbackFreezingDatasetThrowsIllegalStateException() {
        final RowDataset ds = unsortedWithDuplicates();
        assertThrows(IllegalStateException.class, () -> ds.updateRows(new int[] { 0, 1 }, (i, c, v) -> {
            ds.freeze();
            return v + "!";
        }));
        assertFrozenAndUnchanged(ds);
    }

    @Test
    public void testRemoveDuplicateRowsByKeyExtractorFreezingDatasetThrowsIllegalStateException() {
        final RowDataset ds = unsortedWithDuplicates();
        assertThrows(IllegalStateException.class, () -> ds.removeDuplicateRowsBy("id", v -> {
            ds.freeze();
            return v;
        }));
        assertFrozenAndUnchanged(ds);
    }

    @Test
    public void testRemoveDuplicateRowsByColumnsKeyExtractorFreezingDatasetThrowsIllegalStateException() {
        final RowDataset ds = unsortedWithDuplicates();
        assertThrows(IllegalStateException.class, () -> ds.removeDuplicateRowsBy(Arrays.asList("id", "name"), (DisposableObjArray row) -> {
            ds.freeze();
            return row.get(0);
        }));
        assertFrozenAndUnchanged(ds);
    }

    @Test
    public void testSortByComparatorFreezingDatasetThrowsIllegalStateException() {
        final RowDataset ds1 = unsortedWithDuplicates();
        assertThrows(IllegalStateException.class, () -> ds1.sortBy("id", (Integer a, Integer b) -> {
            ds1.freeze();
            return a.compareTo(b);
        }));
        assertFrozenAndUnchanged(ds1);

        final RowDataset ds2 = unsortedWithDuplicates();
        assertThrows(IllegalStateException.class, () -> ds2.sortBy(Arrays.asList("id", "name"), (Object[] a, Object[] b) -> {
            ds2.freeze();
            return ((Integer) a[0]).compareTo((Integer) b[0]);
        }));
        assertFrozenAndUnchanged(ds2);
    }

    @Test
    public void testSortByKeyExtractorFreezingDatasetThrowsIllegalStateException() {
        final RowDataset ds = unsortedWithDuplicates();
        assertThrows(IllegalStateException.class, () -> ds.sortBy(Arrays.asList("id", "name"), (DisposableObjArray row) -> {
            ds.freeze();
            return (Integer) row.get(0);
        }));
        assertFrozenAndUnchanged(ds);
    }

    // N.parallelSort falls back to a sequential sort for 2,000 or fewer elements, so these tests use more rows.
    private static final int PARALLEL_SORT_ROW_COUNT = 2500;

    // ids PARALLEL_SORT_ROW_COUNT..1 (descending, so every sort has to move rows), names "n" + id.
    private static RowDataset descendingIdsForParallelSort() {
        final List<Object> ids = new ArrayList<>(PARALLEL_SORT_ROW_COUNT);
        final List<Object> names = new ArrayList<>(PARALLEL_SORT_ROW_COUNT);

        for (int id = PARALLEL_SORT_ROW_COUNT; id >= 1; id--) {
            ids.add(id);
            names.add("n" + id);
        }

        final List<List<Object>> columns = new ArrayList<>();
        columns.add(ids);
        columns.add(names);

        return new RowDataset(new ArrayList<>(Arrays.asList("id", "name")), columns);
    }

    private static void assertFrozenAndStillDescending(final RowDataset ds) {
        assertTrue(ds.isFrozen());
        assertEquals(PARALLEL_SORT_ROW_COUNT, ds.size());
        assertEquals((Object) PARALLEL_SORT_ROW_COUNT, ds.get(0, 0));
        assertEquals("n" + PARALLEL_SORT_ROW_COUNT, ds.get(0, 1));
        assertEquals((Object) (PARALLEL_SORT_ROW_COUNT / 2), ds.get(PARALLEL_SORT_ROW_COUNT / 2, 0));
        assertEquals((Object) 1, ds.get(PARALLEL_SORT_ROW_COUNT - 1, 0));
        assertEquals("n1", ds.get(PARALLEL_SORT_ROW_COUNT - 1, 1));
    }

    // A sort key whose compareTo() freezes the Dataset: it runs inside the (parallel) sort itself.
    private static final class FreezingComparableKey implements Comparable<FreezingComparableKey> {
        private final int value;
        private final RowDataset toFreeze;

        FreezingComparableKey(final int value, final RowDataset toFreeze) {
            this.value = value;
            this.toFreeze = toFreeze;
        }

        @Override
        public int compareTo(final FreezingComparableKey other) {
            toFreeze.freeze();
            return Integer.compare(value, other.value);
        }
    }

    @Test
    public void testParallelSortByComparatorFreezingDatasetThrowsIllegalStateException() {
        final RowDataset ds1 = descendingIdsForParallelSort();
        assertThrows(IllegalStateException.class, () -> ds1.parallelSortBy("id", (Integer a, Integer b) -> {
            ds1.freeze();
            return a.compareTo(b);
        }));
        assertFrozenAndStillDescending(ds1);

        final RowDataset ds2 = descendingIdsForParallelSort();
        assertThrows(IllegalStateException.class, () -> ds2.parallelSortBy(Arrays.asList("id", "name"), (Object[] a, Object[] b) -> {
            ds2.freeze();
            return ((Integer) a[0]).compareTo((Integer) b[0]);
        }));
        assertFrozenAndStillDescending(ds2);
    }

    @Test
    public void testParallelSortByKeyExtractorFreezingDatasetThrowsIllegalStateException() {
        // The keyExtractor itself freezes: detected while the keys are extracted, before the sort.
        final RowDataset ds = descendingIdsForParallelSort();
        assertThrows(IllegalStateException.class, () -> ds.parallelSortBy(Arrays.asList("id", "name"), (DisposableObjArray row) -> {
            ds.freeze();
            return (Integer) row.get(0);
        }));
        assertFrozenAndStillDescending(ds);

        // The extracted key's compareTo() freezes: that happens inside the parallel sort.
        final RowDataset ds2 = descendingIdsForParallelSort();
        assertThrows(IllegalStateException.class,
                () -> ds2.parallelSortBy(Arrays.asList("id", "name"), (DisposableObjArray row) -> new FreezingComparableKey((Integer) row.get(0), ds2)));
        assertFrozenAndStillDescending(ds2);
    }

    // A de-duplication key whose hashCode() runs an action (freeze / structural modification) on the owning Dataset.
    private static final class HashCallbackKey {
        private final int value;
        private final Runnable onHashCode;

        HashCallbackKey(final int value, final Runnable onHashCode) {
            this.value = value;
            this.onHashCode = onHashCode;
        }

        @Override
        public int hashCode() {
            if (onHashCode != null) {
                onHashCode.run();
            }

            return value;
        }

        @Override
        public boolean equals(final Object obj) {
            return obj instanceof HashCallbackKey && ((HashCallbackKey) obj).value == value;
        }
    }

    // Same rows as unsortedWithDuplicates(), but the id cells are keys; only the LAST row's hashCode() runs the action.
    private static RowDataset keyCellsWithDuplicates(final java.util.function.Consumer<RowDataset> lastRowHashCodeAction) {
        final RowDataset[] ref = new RowDataset[1];
        final Runnable action = () -> lastRowHashCodeAction.accept(ref[0]);
        ref[0] = ds3(Arrays.asList("id", "name"), new Object[] { new HashCallbackKey(3, null), "c" }, new Object[] { new HashCallbackKey(1, null), "a" },
                new Object[] { new HashCallbackKey(1, null), "a" }, new Object[] { new HashCallbackKey(2, action), "b" });
        return ref[0];
    }

    private static void assertKeyCellsUnchanged(final RowDataset ds, final int expectedSize) {
        assertEquals(expectedSize, ds.size());
        assertEquals(Arrays.asList("c", "a", "a", "b"), ds.getColumn("name").subList(0, 4));

        for (int i = 0; i < 4; i++) {
            assertEquals(new int[] { 3, 1, 1, 2 }[i], ((HashCallbackKey) ds.get(i, 0)).value);
        }
    }

    @Test
    public void testRemoveDuplicateRowsByKeyHashCodeFreezingDatasetOnLastRowThrowsIllegalStateException() {
        // (String, Function): only the key extracted from the last row (id 2) freezes, from its hashCode().
        final RowDataset ds1 = unsortedWithDuplicates();
        assertThrows(IllegalStateException.class,
                () -> ds1.removeDuplicateRowsBy("id", v -> new HashCallbackKey((Integer) v, (Integer) v == 2 ? ds1::freeze : null)));
        assertFrozenAndUnchanged(ds1);

        // (Collection, Function)
        final RowDataset ds2 = unsortedWithDuplicates();
        assertThrows(IllegalStateException.class, () -> ds2.removeDuplicateRowsBy(Arrays.asList("id", "name"),
                (DisposableObjArray row) -> new HashCallbackKey((Integer) row.get(0), (Integer) row.get(0) == 2 ? ds2::freeze : null)));
        assertFrozenAndUnchanged(ds2);

        // (String): the last row's key cell freezes from its hashCode().
        final RowDataset ds3 = keyCellsWithDuplicates(RowDataset::freeze);
        assertThrows(IllegalStateException.class, () -> ds3.removeDuplicateRowsBy("id"));
        assertTrue(ds3.isFrozen());
        assertKeyCellsUnchanged(ds3, 4);

        // (Collection)
        final RowDataset ds4 = keyCellsWithDuplicates(RowDataset::freeze);
        assertThrows(IllegalStateException.class, () -> ds4.removeDuplicateRowsBy(Arrays.asList("id", "name")));
        assertTrue(ds4.isFrozen());
        assertKeyCellsUnchanged(ds4, 4);
    }

    @Test
    public void testDistinctByWithCustomKeyHashCode() {
        // A key callback that leaves the Dataset alone is unaffected.
        final RowDataset ds5 = keyCellsWithDuplicates(ds -> {
        });
        assertEquals(3, ds5.distinctBy("id").size());
        assertEquals(3, ds5.distinctBy(Arrays.asList("id", "name")).size());
    }

    public static class NamedRow {
        private int id;
        private String name;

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

    // "name." = a NON-bean property plus a trailing separator. r141 threw UnsupportedOperationException ("Property: name
    // in class: ... is not a bean type") under both missing-property policies.
    @Test
    public void testTrailingDotColumnNameWithNonBeanPrefixIsAnUnmatchedProperty() {
        final RowDataset ds = ds3(Arrays.asList("id", "name."), new Object[] { 1, "x" });

        final NamedRow row = ds.getRow(0, NamedRow.class);
        assertEquals(1, row.getId());
        assertNull(row.getName());

        final List<NamedRow> list = ds.toList(NamedRow.class);
        assertEquals(1, list.size());
        assertEquals(1, list.get(0).getId());
        assertNull(list.get(0).getName());

        final List<NamedRow> entities = ds.toEntities(null, NamedRow.class);
        assertEquals(1, entities.size());
        assertEquals(1, entities.get(0).getId());
        assertNull(entities.get(0).getName());

        final List<NamedRow> merged = ds.toMergedEntities("id", NamedRow.class);
        assertEquals(1, merged.size());
        assertEquals(1, merged.get(0).getId());
        assertNull(merged.get(0).getName());

        final Dataset strict = ds.withMissingPropertyPolicy(MissingPropertyPolicy.ERROR);
        final String expected = "Property name. is not found in class";
        assertTrue(assertThrows(IllegalArgumentException.class, () -> strict.getRow(0, NamedRow.class)).getMessage().contains(expected));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> strict.toList(NamedRow.class)).getMessage().contains(expected));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> strict.toEntities(null, NamedRow.class)).getMessage().contains(expected));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> strict.toMergedEntities("id", NamedRow.class)).getMessage().contains(expected));
    }

    public record ValidatedChildItem(@com.landawn.abacus.annotation.Id long itemId, String sku) {
        public ValidatedChildItem {
            java.util.Objects.requireNonNull(sku, "sku must not be null");
        }
    }

    public record ValidatedParentOrder(@com.landawn.abacus.annotation.Id long orderId, List<ValidatedChildItem> items) {
    }

    @Test
    public void testWave9Regression_reversedColumnNamesImmutableRowsMergedEntitiesPropertiesAndDeadSlice() {
        // columnNames().reversed() must not trigger the isColumnNameList identity fast path.
        final Dataset ds = Dataset.rows(List.of("a", "b", "c"), new Object[][] { { 1, 2, 3 } });
        final List<String> revCols = ds.columnNames().reversed();
        final Dataset copiedRev = ds.copy(revCols);
        assertEquals(List.of("c", "b", "a"), copiedRev.columnNames());
        assertEquals(3, (int) copiedRev.get(0, 0));
        assertEquals(1, (int) copiedRev.get(0, 2));

        // Immutable* row types must return wrapped Immutable* instances, and EnumMap/AbstractQueue must be rejected.
        final ImmutableList<?> rowList = ds.getRow(0, ImmutableList.class);
        assertEquals(List.of(1, 2, 3), rowList);
        final ImmutableMap<?, ?> rowMap = ds.getRow(0, ImmutableMap.class);
        assertEquals(Map.of("a", 1, "b", 2, "c", 3), rowMap);
        assertThrows(IllegalArgumentException.class, () -> ds.getRow(0, java.util.AbstractQueue.class));
        assertThrows(IllegalArgumentException.class, () -> ds.getRow(0, java.util.EnumMap.class));

        // toMergedEntities must skip all-null nested LEFT-JOIN rows and merge snake_case nested ID columns.
        final Dataset joined = Dataset.rows(List.of("order_id", "items.item_id", "items.sku"),
                new Object[][] { { 1L, null, null }, { 2L, 10L, "SKU-10" }, { 2L, 10L, "SKU-10" }, { 2L, 11L, "SKU-11" } });
        final List<ValidatedParentOrder> orders = joined.toMergedEntities(ValidatedParentOrder.class);
        assertEquals(2, orders.size());
        assertTrue(orders.get(0).items() == null || orders.get(0).items().isEmpty());
        assertEquals(2, orders.get(1).items().size());

        // merge() must preserve a TreeMap(CASE_INSENSITIVE_ORDER) properties comparator.
        final Map<String, Object> ciProps = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        ciProps.put("Key", "Val");
        final Dataset emptyTarget = Dataset.rows(List.of("a"), new Object[][] {});
        final Dataset sourceWithProps = new RowDataset(List.of("a"), List.of(new ArrayList<>(List.of(1))), ciProps);
        emptyTarget.merge(sourceWithProps, List.of("a"));
        assertEquals("Val", emptyTarget.getProperties().get("key"));

        // stream() iterator toArray(null) must throw NPE before draining rows.
        final var iter = ds.stream(n -> new HashMap<String, Object>()).iterator();
        assertThrows(NullPointerException.class, () -> iter.toArray((Map[]) null));
        assertTrue(iter.hasNext());

        // cartesianProduct on an invalidated slice with overlapping column names must throw CME.
        final Dataset parent = Dataset.rows(List.of("a"), new Object[][] { { 1 }, { 2 } });
        final Dataset slice = parent.slice(0, 1);
        parent.addRow(new Object[] { 3 });
        assertThrows(java.util.ConcurrentModificationException.class, () -> slice.cartesianProduct(Dataset.rows(List.of("a"), new Object[][] { { 9 } })));
    }

    @com.landawn.abacus.annotation.AccessFieldByMethod
    public static class RowMutatingBean {
        private final Runnable onRead;
        private int id;

        public RowMutatingBean(final Runnable onRead) {
            this.onRead = onRead;
        }

        public int getId() {
            onRead.run();
            return 99;
        }

        public void setId(final int id) {
            this.id = id;
        }
    }

    public static class PrefixMappedRowBean {
        private PrefixMappedRowBean child;
        private String k2;

        public PrefixMappedRowBean getChild() {
            return child;
        }

        public void setChild(final PrefixMappedRowBean child) {
            this.child = child;
        }

        public String getK2() {
            return k2;
        }

        public void setK2(final String k2) {
            this.k2 = k2;
        }
    }

    @Test
    public void testZeroColumnAddColumnInvalidatesSliceAddRowGuardsImmutableRowTypesRightJoinAndPaginate() {
        // 1. 0-column addColumn / addColumns bumps rowVersion so existing empty slices fail with CME
        final Dataset zero1 = N.newEmptyDataset();
        final Dataset slice1 = zero1.slice(0, 0);
        zero1.addColumn("c1", List.of(10, 20));
        assertThrows(java.util.ConcurrentModificationException.class, slice1::size);

        final Dataset zero2 = N.newEmptyDataset();
        final Dataset slice2 = zero2.slice(0, 0);
        zero2.addColumns(List.of("c1"), List.of(List.of(10, 20)));
        assertThrows(java.util.ConcurrentModificationException.class, slice2::size);

        // 2. addRow / addRows: a mid-read freeze() still fails with IllegalStateException
        final Dataset freezeGuardDs = Dataset.rows(List.of("id"), new Object[][] { { 1 } });
        assertThrows(IllegalStateException.class, () -> freezeGuardDs.addRow(new RowMutatingBean(freezeGuardDs::freeze)));
        assertEquals(1, freezeGuardDs.size());

        final Dataset freezeGuardBatch = Dataset.rows(List.of("id"), new Object[][] { { 1 } });
        assertThrows(IllegalStateException.class, () -> freezeGuardBatch.addRows(List.of(new RowMutatingBean(freezeGuardBatch::freeze))));
        assertEquals(1, freezeGuardBatch.size());

        // 3. Immutable* row materialization & stream(ImmutableList.class) & case-insensitive prefixAndFieldNameMap
        final Dataset twoCol = Dataset.rows(List.of("k1", "k2"), new Object[][] { { "a", "b" }, { "c", "d" } });
        org.junit.jupiter.api.Assertions.assertInstanceOf(ImmutableSet.class, twoCol.getRow(0, ImmutableSet.class));
        org.junit.jupiter.api.Assertions.assertInstanceOf(ImmutableSortedSet.class, twoCol.getRow(0, ImmutableSortedSet.class));
        org.junit.jupiter.api.Assertions.assertInstanceOf(ImmutableNavigableSet.class, twoCol.getRow(0, ImmutableNavigableSet.class));
        org.junit.jupiter.api.Assertions.assertInstanceOf(ImmutableSortedMap.class, twoCol.getRow(0, ImmutableSortedMap.class));
        org.junit.jupiter.api.Assertions.assertInstanceOf(ImmutableNavigableMap.class, twoCol.getRow(0, ImmutableNavigableMap.class));
        org.junit.jupiter.api.Assertions.assertInstanceOf(ImmutableBiMap.class, twoCol.getRow(0, ImmutableBiMap.class));
        assertThrows(IllegalArgumentException.class, () -> twoCol.getRow(0, java.util.EnumSet.class));

        final List<ImmutableList> streamedImm = twoCol.stream(ImmutableList.class).toList();
        assertEquals(2, streamedImm.size());
        assertEquals(List.of("a", "b"), streamedImm.get(0));
        final ImmutableList[] streamedArr = twoCol.stream(ImmutableList.class).toArray(ImmutableList[]::new);
        assertEquals(2, streamedArr.length);

        final Dataset prefixedDs = Dataset.rows(List.of("addr.k2"), new Object[][] { { "a" }, { "b" } });
        final Map<String, String> ciPrefixMap = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        ciPrefixMap.put("ADDR", "child");
        final List<PrefixMappedRowBean> mappedStreamRows = prefixedDs.stream(List.of("addr.k2"), ciPrefixMap, PrefixMappedRowBean.class).toList();
        assertNotNull(mappedStreamRows.get(0).getChild());
        assertEquals("a", mappedStreamRows.get(0).getChild().getK2());

        // 4. Multi-key rightJoin when left dataset is empty (0 rows)
        final Dataset emptyLeft = Dataset.rows(List.of("id1", "id2", "lval"), new Object[][] {});
        final Dataset right = Dataset.rows(List.of("r1", "r2", "rval"), new Object[][] { { 1, 10, "x" }, { 2, 20, "y" } });
        final Map<String, String> joinKeys = new java.util.LinkedHashMap<>();
        joinKeys.put("id1", "r1");
        joinKeys.put("id2", "r2");
        final Dataset joinedFlat = emptyLeft.rightJoin(right, joinKeys);
        assertEquals(2, joinedFlat.size());
        assertNull(joinedFlat.get(0, 0));
        assertEquals("x", joinedFlat.get(0, 5));

        final Dataset joinedNested = emptyLeft.rightJoin(right, joinKeys, "rightRow", Map.class);
        assertEquals(2, joinedNested.size());
        assertEquals("y", ((Map<?, ?>) joinedNested.get(1, 3)).get("rval"));

        final Dataset joinedCollected = emptyLeft.rightJoin(right, joinKeys, "rightRows", Map.class, ArrayList::new);
        assertEquals(2, joinedCollected.size());
        assertEquals(1, ((List<?>) joinedCollected.get(0, 3)).size());

        // 5. PaginatedDataset.iterator() advance(n) and count()
        final Dataset pagesSrc = Dataset.rows(List.of("v"), new Object[][] { { 1 }, { 2 }, { 3 }, { 4 }, { 5 } });
        assertEquals(2L, pagesSrc.paginate(2).stream().skip(1).count());
        assertEquals(3L, pagesSrc.paginate(2).stream().count());
    }

    @Test
    public void testDivideColumnStreamPrefixMapLookupEmptyToMapSchemaValidationAndSliceRandomAccess() {
        // 1. divideColumn replaces the source column with the new columns in place
        final Dataset dsDivFn = Dataset.rows(List.of("id", "full"), new Object[][] { { 1, "a_b" } });
        dsDivFn.divideColumn("full", List.of("c1", "c2"), (final String v) -> List.of(v.split("_")));
        assertEquals(List.of("id", "c1", "c2"), dsDivFn.columnNames());
        assertEquals("a", dsDivFn.get(0, 1));
        assertEquals("b", dsDivFn.get(0, 2));

        final Dataset dsDivBi = Dataset.rows(List.of("full", "id"), new Object[][] { { "x_y", 1 } });
        dsDivBi.divideColumn("full", List.of("p1", "p2"), (final String v, final Object[] out) -> {
            final String[] parts = v.split("_");
            out[0] = parts[0];
            out[1] = parts[1];
        });
        assertEquals(List.of("p1", "p2", "id"), dsDivBi.columnNames());
        assertEquals("x", dsDivBi.get(0, 0));
        assertEquals("y", dsDivBi.get(0, 1));

        // 2. stream(columnNames, prefixAndFieldNameMap, beanClass) uses the caller's map as given (it is not copied into a
        //    HashMap/TreeMap), so a map with its own key matching resolves prefixes exactly like toEntities does.
        final Dataset streamSrc = Dataset.rows(List.of("ADDR.k2", "k2"), new Object[][] { { "valA", "valB" } });
        final Map<String, String> caseInsensitivePrefixMap = new HashMap<>() {
            @Override
            public String get(final Object key) {
                return super.get(key instanceof String str ? str.toLowerCase(java.util.Locale.ROOT) : key);
            }

            @Override
            public boolean containsKey(final Object key) {
                return super.containsKey(key instanceof String str ? str.toLowerCase(java.util.Locale.ROOT) : key);
            }
        };
        caseInsensitivePrefixMap.put("addr", "child");

        final List<PrefixMappedRowBean> streamed = streamSrc.stream(streamSrc.columnNames(), caseInsensitivePrefixMap, PrefixMappedRowBean.class).toList();
        final List<PrefixMappedRowBean> entities = streamSrc.toEntities(caseInsensitivePrefixMap, PrefixMappedRowBean.class);
        assertEquals(1, streamed.size());
        assertEquals("valB", streamed.get(0).getK2());
        assertNotNull(streamed.get(0).getChild());
        assertEquals("valA", streamed.get(0).getChild().getK2());
        assertEquals(entities.get(0).getChild().getK2(), streamed.get(0).getChild().getK2());

        // 3. Empty-dataset toMap / toMultimap compile BeanRowPlan and reject non-bean nested parents
        final Dataset emptyBadNested = Dataset.rows(List.of("id", "k2.nested"), new Object[0][0]);
        assertThrows(UnsupportedOperationException.class, () -> emptyBadNested.toMap("id", List.of("k2.nested"), PrefixMappedRowBean.class));
        assertThrows(UnsupportedOperationException.class, () -> emptyBadNested.toMultimap("id", List.of("k2.nested"), PrefixMappedRowBean.class));

        // 4. getRow(int) and SliceColumn preserve RandomAccess, SliceColumn.toArray(T[]) works and checks validity,
        //    and ImmutableList.copyOf(getRow(i)) copies rather than aliasing the live row view
        final Dataset raDs = Dataset.rows(List.of("c1", "c2"), new Object[][] { { "r0c1", "r0c2" }, { "r1c1", "r1c2" }, { "r2c1", "r2c2" } });
        final List<Object> rowView = raDs.getRow(0);
        Assertions.assertInstanceOf(java.util.RandomAccess.class, rowView);
        final ImmutableList<Object> rowCopy = ImmutableList.copyOf(rowView);
        raDs.set(0, 0, "updated");
        assertEquals("updated", rowView.get(0));
        assertEquals("r0c1", rowCopy.get(0));

        final Dataset raSlice = raDs.slice(1, 3);
        final ImmutableList<Object> sliceColView = raSlice.getColumn(0);
        Assertions.assertInstanceOf(java.util.RandomAccess.class, sliceColView);
        Assertions.assertArrayEquals(new String[] { "r1c1", "r2c1" }, sliceColView.toArray(new String[0]));
        Assertions.assertArrayEquals(new String[] { "r1c1", "r2c1" }, raSlice.<String> stream("c1").toArray(String[]::new));

        raDs.removeRow(0);
        assertThrows(java.util.ConcurrentModificationException.class, () -> sliceColView.toArray(new Object[0]));
    }

    @Test
    public void testDeepReview20261206RowDatasetFixes() {
        // 1. S37-01: columnNames().subList(...) fail-fast on removeColumn during iteration / stream / forEach
        final Dataset dsCol = Dataset.rows(List.of("a", "b", "c"), new Object[][] { { 1, 2, 3 } });
        Assertions.assertArrayEquals(new int[] { 0, 1 }, dsCol.getColumnIndexes(dsCol.columnNames().subList(0, 2)));
        assertThrows(java.util.ConcurrentModificationException.class, () -> {
            for (final String col : dsCol.columnNames().subList(0, 2)) {
                if ("b".equals(col)) {
                    dsCol.removeColumn("b");
                }
            }
        });

        final Dataset dsColStream = Dataset.rows(List.of("a", "b", "c"), new Object[][] { { 1, 2, 3 } });
        final List<String> visitedStream = new ArrayList<>();
        assertThrows(java.util.ConcurrentModificationException.class, () -> dsColStream.columnNames().subList(0, 2).stream().forEach(col -> {
            visitedStream.add(col);
            dsColStream.removeColumn("a");
        }));
        assertEquals(List.of("a"), visitedStream);

        final Dataset dsColForEach = Dataset.rows(List.of("a", "b", "c"), new Object[][] { { 1, 2, 3 } });
        final List<String> visitedForEach = new ArrayList<>();
        assertThrows(java.util.ConcurrentModificationException.class, () -> dsColForEach.columnNames().subList(0, 2).forEach(col -> {
            visitedForEach.add(col);
            dsColForEach.removeColumn("a");
        }));
        assertEquals(List.of("a"), visitedForEach);

        // 2. S37-02: SliceColumn.subList(...) flattens slices, uses bulk toArray, and invalidates on parent row mutation
        final Dataset sliceParent = Dataset.rows(List.of("c1", "c2"), new Object[][] { { "a", 1 }, { "b", 2 }, { "c", 3 } });
        final Dataset slice = sliceParent.slice(0, 2);
        final ImmutableList<Object> colSub = slice.getColumn(0).subList(0, 1);
        final ImmutableList<Object> colEmptySub = slice.getColumn(0).subList(1, 1);
        assertEquals(List.of("b"), slice.getColumn(0).subList(0, 2).subList(1, 2));

        final Dataset mergeDest = Dataset.rows(List.of("c1", "c2"), new Object[0][0]);
        mergeDest.merge(slice, 0, slice.size(), slice.columnNames());
        assertEquals(2, mergeDest.size());
        assertEquals(List.of("a", "b"), mergeDest.getColumn(0));

        sliceParent.addRow(new Object[] { "d", 4 });
        assertThrows(java.util.ConcurrentModificationException.class, colSub::size);
        assertThrows(java.util.ConcurrentModificationException.class, colSub::isEmpty);
        assertThrows(java.util.ConcurrentModificationException.class, colEmptySub::size);
        assertThrows(java.util.ConcurrentModificationException.class, colEmptySub::toArray);
        assertThrows(java.util.ConcurrentModificationException.class, () -> colEmptySub.iterator().hasNext());

        // 3. S37-03: RowListView.subList(...) detects slice invalidation and column schema changes while reflecting row reordering
        final Dataset rowSliceParent = Dataset.rows(List.of("c1", "c2", "c3"), new Object[][] { { "x", "y", "z" }, { "a", "b", "c" } });
        final Dataset rowSlice = rowSliceParent.slice(0, 1);
        final ImmutableList<Object> sliceRowSub = rowSlice.getRow(0).subList(0, 2);
        final ImmutableList<Object> sliceRowEmptySub = rowSlice.getRow(0).subList(1, 1);

        final ImmutableList<Object> liveRowPrefix = rowSliceParent.getRow(0).subList(0, 2);
        rowSliceParent.sortBy("c1");
        assertEquals(List.of("a", "b"), liveRowPrefix);

        assertThrows(java.util.ConcurrentModificationException.class, sliceRowSub::size);
        assertThrows(java.util.ConcurrentModificationException.class, sliceRowSub::isEmpty);
        assertThrows(java.util.ConcurrentModificationException.class, sliceRowEmptySub::size);
        assertThrows(java.util.ConcurrentModificationException.class, sliceRowEmptySub::toArray);

        final ImmutableList<Object> fullRowSub = rowSliceParent.getRow(0).subList(0, 3);
        rowSliceParent.removeColumn("c3");
        assertThrows(java.util.ConcurrentModificationException.class, fullRowSub::size);
        assertThrows(java.util.ConcurrentModificationException.class, fullRowSub::toArray);

        // 4. S38-01: Empty-dataset multi-key groupBy / rollup / cube validate rowType consistently with 1-key groupBy
        final Dataset emptyStrict = Dataset.rows(List.of("k1", "k2", "id", "extra"), new Object[0][0]).withMissingPropertyPolicy(MissingPropertyPolicy.ERROR);
        assertThrows(IllegalArgumentException.class, () -> emptyStrict.groupBy(List.of("k1", "k2"), List.of("id", "extra"), "agg", OnlyIdBean20260906.class));
        assertThrows(IllegalArgumentException.class,
                () -> emptyStrict.groupBy(List.of("k1"), r -> r.get(0), List.of("id", "extra"), "agg", OnlyIdBean20260906.class));
        assertThrows(IllegalArgumentException.class,
                () -> emptyStrict.rollup(List.of("k1", "k2"), List.of("id", "extra"), "agg", OnlyIdBean20260906.class).toList());
        assertThrows(IllegalArgumentException.class,
                () -> emptyStrict.cube(List.of("k1", "k2"), List.of("id", "extra"), "agg", OnlyIdBean20260906.class).toList());

        final Dataset emptyNested = Dataset.rows(List.of("k1", "k2", "k2.nested"), new Object[0][0]);
        assertThrows(UnsupportedOperationException.class,
                () -> emptyNested.groupBy(List.of("k1", "k2"), List.of("k2.nested"), "agg", PrefixMappedRowBean.class));
        assertThrows(UnsupportedOperationException.class,
                () -> emptyNested.groupBy(List.of("k1"), r -> r.get(0), List.of("k2.nested"), "agg", PrefixMappedRowBean.class));

        // 5. S38-02: innerJoin / leftJoin / rightJoin fail fast on invalidated slice even when the other side is empty
        final Dataset joinParent = Dataset.rows(List.of("k1", "k2", "v"), new Object[][] { { 1, 2, "x" } });
        final Dataset invalidSlice = joinParent.slice(0, 1);
        joinParent.addRow(new Object[] { 3, 4, "y" });
        final Dataset emptyJoin = Dataset.rows(List.of("k1", "k2", "rv"), new Object[0][0]);
        final Map<String, String> oneKey = Map.of("k1", "k1");
        final Map<String, String> twoKeys = Map.of("k1", "k1", "k2", "k2");

        assertThrows(java.util.ConcurrentModificationException.class, () -> emptyJoin.innerJoin(invalidSlice, oneKey));
        assertThrows(java.util.ConcurrentModificationException.class, () -> emptyJoin.innerJoin(invalidSlice, twoKeys));
        assertThrows(java.util.ConcurrentModificationException.class, () -> emptyJoin.innerJoin(invalidSlice, oneKey, "m", Map.class));
        assertThrows(java.util.ConcurrentModificationException.class, () -> emptyJoin.innerJoin(invalidSlice, twoKeys, "m", Map.class));
        assertThrows(java.util.ConcurrentModificationException.class, () -> emptyJoin.innerJoin(invalidSlice, oneKey, "m", Map.class, ArrayList::new));
        assertThrows(java.util.ConcurrentModificationException.class, () -> emptyJoin.innerJoin(invalidSlice, twoKeys, "m", Map.class, ArrayList::new));

        assertThrows(java.util.ConcurrentModificationException.class, () -> emptyJoin.leftJoin(invalidSlice, oneKey));
        assertThrows(java.util.ConcurrentModificationException.class, () -> emptyJoin.leftJoin(invalidSlice, twoKeys));
        assertThrows(java.util.ConcurrentModificationException.class, () -> emptyJoin.leftJoin(invalidSlice, oneKey, "m", Map.class));
        assertThrows(java.util.ConcurrentModificationException.class, () -> emptyJoin.leftJoin(invalidSlice, twoKeys, "m", Map.class));
        assertThrows(java.util.ConcurrentModificationException.class, () -> emptyJoin.leftJoin(invalidSlice, oneKey, "m", Map.class, ArrayList::new));
        assertThrows(java.util.ConcurrentModificationException.class, () -> emptyJoin.leftJoin(invalidSlice, twoKeys, "m", Map.class, ArrayList::new));

        assertThrows(java.util.ConcurrentModificationException.class, () -> invalidSlice.rightJoin(emptyJoin, oneKey));
        assertThrows(java.util.ConcurrentModificationException.class, () -> invalidSlice.rightJoin(emptyJoin, twoKeys));
        assertThrows(java.util.ConcurrentModificationException.class, () -> invalidSlice.rightJoin(emptyJoin, oneKey, "m", Map.class));
        assertThrows(java.util.ConcurrentModificationException.class, () -> invalidSlice.rightJoin(emptyJoin, twoKeys, "m", Map.class));
        assertThrows(java.util.ConcurrentModificationException.class, () -> invalidSlice.rightJoin(emptyJoin, oneKey, "m", Map.class, ArrayList::new));
        assertThrows(java.util.ConcurrentModificationException.class, () -> invalidSlice.rightJoin(emptyJoin, twoKeys, "m", Map.class, ArrayList::new));

        // 6. S39-04: Row.set(String, Object) checks frozen state before unknown-column validation (after slice validity)
        final Dataset frozenRowDs = Dataset.rows(List.of("c1"), new Object[][] { { 1 } });
        final Dataset validSliceRowDs = frozenRowDs.slice(0, 1);
        final Dataset.Row validSliceRow = validSliceRowDs.row(0);
        assertThrows(IllegalStateException.class, () -> validSliceRow.set("nonexistent", "x"));

        frozenRowDs.addRow(new Object[] { 2 });
        assertThrows(java.util.ConcurrentModificationException.class, () -> validSliceRow.set("nonexistent", "x"));

        frozenRowDs.freeze();
        assertThrows(IllegalStateException.class, () -> frozenRowDs.row(0).set("nonexistent", "x"));
    }
}
