package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.AbstractCollection;
import java.util.AbstractList;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.IntFunction;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.landawn.abacus.TestBase;

class DatasetColumnNameTest extends TestBase {
    private static Dataset dataset() {
        return Dataset.rows(List.of("Key", "value"), new Object[][] { { "A", 1 }, { "A", 2 } });
    }

    public record ProjectedRow(String id, int value) {
    }

    public record Link(Integer id, Link n, String label) {
    }

    @Test
    void deepBeanColumnsFinishChildrenBeforeContinuingWithTheirParents() {
        final int depth = 2500;
        final String path = "n.".repeat(depth);
        final Dataset rows = Dataset.rows(List.of("id", path + "id", "n.label", "label"),
                new Object[][] { { 1, "17", "first child", "first root" }, { 1, "23", "last child", "last root" } });

        final List<Link> merged = rows.toMergedEntities("id", Link.class);
        assertEquals(1, merged.size());
        assertPath(merged.getFirst(), depth, 23, "last");
        assertPath(rows.getRow(0, Link.class), depth, 17, "first");
        assertPath(rows.toList(Link.class).getLast(), depth, 23, "last");
        assertPath(rows.toMap("id", rows.columnNames(), Link.class).get(1), depth, 23, "last");
    }

    private static void assertPath(final Link root, final int depth, final int value, final String label) {
        assertEquals(label + " root", root.label());
        assertEquals(label + " child", root.n().label());
        Link current = root;
        for (int i = 0; i < depth; i++) {
            current = current.n();
        }
        assertEquals(value, current.id());
    }

    @Test
    void positionalArraysDoNotRequireTypeOrParserDiscovery() throws Exception {
        final URL[] classes = { RowDataset.class.getProtectionDomain().getCodeSource().getLocation(),
                N.class.getProtectionDomain().getCodeSource().getLocation() };
        try (var loader = new URLClassLoader(classes, ClassLoader.getPlatformClassLoader()) {
            boolean loaded(final String name) {
                return findLoadedClass("com.landawn.abacus." + name) != null;
            }
        }) {
            final Class<?> type = loader.loadClass(Dataset.class.getName());
            final Object data = type.getMethod("rows", Collection.class, Object[][].class).invoke(null, List.of("id"), new Object[][] { { 1 } });
            type.getMethod("addRow", Object.class).invoke(data, (Object) new String[] { "two" });
            type.getMethod("addRows", Collection.class).invoke(data, List.of(new Integer[] { 3 }, new Object[] { 4 }));
            assertEquals(4, type.getMethod("size").invoke(data));
            assertEquals(0, type.getMethod("getColumnIndex", String.class).invoke(data, "id"));
            type.getMethod("firstRow").invoke(data);
            type.getMethod("lastRow").invoke(data);
            assertArrayEquals(new String[] { "two" }, (String[]) type.getMethod("getRow", int.class, Class.class).invoke(data, 1, String[].class));
            final List<?> arrays = (List<?>) type.getMethod("toList", IntFunction.class).invoke(data, (IntFunction<Object[]>) Object[]::new);
            assertArrayEquals(new Object[] { 3 }, (Object[]) arrays.get(2));
            final Map<?, ?> byId = (Map<?, ?>) type.getMethod("toMap", String.class, Collection.class, Class.class)
                    .invoke(data, "id", List.of("id"), Object[].class);
            assertArrayEquals(new Object[] { 4 }, (Object[]) byId.get(4));
            assertFalse(loader.loaded("parser.JsonParserImpl"));
            assertFalse(loader.loaded("parser.XmlParserImpl"));
            assertFalse(loader.loaded("type.TypeFactory"));
        }
    }

    @Test
    void exportColumnSelectionsAreResolvedOnceForEveryDestination(@TempDir final Path dir) throws Exception {
        final Dataset data = dataset();
        final List<String> names = List.of("value", "Key");

        for (final String format : List.of("json", "xml", "csv")) {
            final String expected = switch (format) {
                case "json" -> data.toJson(0, 2, names);
                case "xml" -> data.toXml(0, 2, names, "item");
                default -> data.toCsv(0, 2, names);
            };
            final java.io.StringWriter text = new java.io.StringWriter();
            final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            final File file = dir.resolve("selection." + format).toFile();

            switch (format) {
                case "json" -> {
                    assertEquals(expected, data.toJson(0, 2, readOnce(names)));
                    data.toJson(0, 2, readOnce(names), text);
                    data.toJson(0, 2, readOnce(names), bytes);
                    data.toJson(0, 2, readOnce(names), file);
                }
                case "xml" -> {
                    assertEquals(expected, data.toXml(0, 2, readOnce(names), "item"));
                    data.toXml(0, 2, readOnce(names), "item", text);
                    data.toXml(0, 2, readOnce(names), "item", bytes);
                    data.toXml(0, 2, readOnce(names), "item", file);
                }
                default -> {
                    assertEquals(expected, data.toCsv(0, 2, readOnce(names)));
                    data.toCsv(0, 2, readOnce(names), text);
                    data.toCsv(0, 2, readOnce(names), bytes);
                    data.toCsv(0, 2, readOnce(names), file);
                }
            }

            assertEquals(expected, text.toString(), format);
            assertEquals(expected, bytes.toString(StandardCharsets.UTF_8), format);
            assertEquals(expected, Files.readString(file.toPath()), format);
        }
    }

    @Test
    void aggregateRowsUseTheResolvedKeyAndValueColumns() {
        final Dataset data = dataset();
        final List<String> keys = List.of("Key");
        final List<String> values = List.of("value", "Key");
        final List<List<List<?>>> expected = List.of(List.of(List.of(1, "A"), List.of(2, "A")));

        assertEquals(expected, data.groupBy("Key", readOnce(values), "items", List.class).getColumn("items"));
        assertEquals(expected, data.groupBy(readOnce(keys), readOnce(values), "items", List.class).getColumn("items"));
        assertEquals(expected, data.groupBy(readOnce(keys), Fn.identity(), readOnce(values), "items", List.class).getColumn("items"));
        assertEquals(expected, data.groupBy(readOnce(keys), key -> key.get(0), readOnce(values), "items", List.class).getColumn("items"));
        assertEquals(List.of(2L), data.groupBy(readOnce(keys), "value", "n", Collectors.counting()).getColumn("n"));
        assertEquals(List.of(2L), data.groupBy(readOnce(keys), readOnce(values), "n", Collectors.counting()).getColumn("n"));

        for (final Dataset grouped : List.of(data.groupBy(readOnce(values), readOnce(values), "items", List.class),
                data.groupBy(readOnce(values), Fn.identity(), readOnce(values), "items", List.class),
                data.groupBy(readOnce(values), row -> row, readOnce(values), "items", List.class))) {
            assertEquals(List.of("value", "Key", "items"), grouped.columnNames());
            assertEquals(List.of(List.of(List.of(1, "A")), List.of(List.of(2, "A"))), grouped.getColumn("items"));
        }
        assertThrows(IllegalArgumentException.class, () -> data.groupBy(readOnce(keys), "value", "Key", Collectors.counting()));
    }

    @Test
    void rollupAndCubeDeriveEveryLevelFromTheValidatedKeyOrder() {
        final Dataset data = Dataset.rows(List.of("count", "count_2", "value"), new Object[][] { { "A", 1, 2 }, { "A", 2, 3 } });
        final List<String> keys = List.of("count", "count_2");
        for (final List<Dataset> levels : List.of(data.rollup(readOnce(keys)).toList(), data.cube(readOnce(keys)).toList(),
                data.rollup(readOnce(keys), row -> row).toList(), data.cube(readOnce(keys), row -> row).toList())) {
            assertEquals(List.of("count", "count_2", "count_3"), levels.getFirst().columnNames());
            assertEquals(List.of(1, 1), levels.getFirst().getColumn("count_3"));
            assertEquals(List.of("count", "count_3"), levels.get(1).columnNames());
            assertEquals(List.of(2), levels.getLast().getColumn("count_3"));
        }

        final List<String> values = List.of("value");
        for (final List<Dataset> levels : List.of(data.rollup(readOnce(keys), "value", "n", Collectors.counting()).toList(),
                data.cube(readOnce(keys), "value", "n", Collectors.counting()).toList(),
                data.rollup(readOnce(keys), values, "n", Collectors.counting()).toList(),
                data.cube(readOnce(keys), values, "n", Collectors.counting()).toList())) {
            assertEquals(List.of("count", "count_2", "n"), levels.getFirst().columnNames());
            assertEquals(List.of(2L), levels.getLast().getColumn("n"));
        }

        assertEquals(List.of(List.of(List.of(2), List.of(3))), data.rollup(readOnce(keys), values, "items", List.class).toList().getLast().getColumn("items"));
        assertEquals(List.of(List.of(List.of(2), List.of(3))), data.cube(readOnce(keys), values, "items", List.class).toList().getLast().getColumn("items"));
    }

    @Test
    void resolveMergedIdsBeforeAllocatingOrRereadingLazyColumns() {
        final Dataset data = Dataset.rows(List.of("id", "value"), new Object[][] { { "a", 1 }, { "a", 2 }, { "b", 3 } });

        final List<ProjectedRow> expected = List.of(new ProjectedRow("a", 2), new ProjectedRow("b", 3));
        assertEquals(expected, data.toMergedEntities(readOnce(List.of("id")), data.columnNames(), ProjectedRow.class));
        assertEquals(expected, data.toMergedEntities(readOnce(List.of("ID")), data.columnNames(), ProjectedRow.class));
        assertEquals(3, data.toMergedEntities(readOnce(List.of("id", "value")), data.columnNames(), ProjectedRow.class).size());
        assertThrows(IllegalArgumentException.class, () -> data.toMergedEntities(readOnce(List.of("id", "ID")), data.columnNames(), ProjectedRow.class));
        assertThrows(IllegalArgumentException.class, () -> data.toMergedEntities(readOnce(List.of("missing")), data.columnNames(), ProjectedRow.class));
        assertThrows(IllegalArgumentException.class,
                () -> data.toMergedEntities(java.util.Collections.singletonList(null), data.columnNames(), ProjectedRow.class));
    }

    @Test
    void rejectUnrepresentableIdSelectionsBeforeLookup() {
        final Dataset data = Dataset.rows(List.of("id", "value"), new Object[][] { { "a", 1 } });
        final List<String> oversized = repeated(Integer.MAX_VALUE, "missing");
        assertThrows(IllegalArgumentException.class, () -> data.toMergedEntities(oversized, data.columnNames(), ProjectedRow.class));
    }

    @Test
    void keyBasedOperationsUseTheFirstResolvedSelection() {
        final Dataset data = dataset();
        final Dataset right = Dataset.rows(List.of("value", "Key"), new Object[][] { { 2, "A" }, { 3, "B" } });
        final List<String> keys = List.of("Key", "value");

        assertEquals(List.of(1, 2, 3), data.unionBy(right, readOnce(keys)).getColumn("value"));
        assertEquals(List.of(2), data.intersectBy(right, readOnce(keys)).getColumn("value"));
        assertEquals(List.of(2), data.intersectAllBy(right, readOnce(keys)).getColumn("value"));
        assertEquals(List.of(1), data.exceptBy(right, readOnce(keys)).getColumn("value"));
        assertEquals(List.of(1), data.exceptAllBy(right, readOnce(keys)).getColumn("value"));
        assertEquals(List.of(2), data.semiJoin(right, readOnce(keys)).getColumn("value"));
        assertEquals(List.of(1), data.antiJoin(right, readOnce(keys)).getColumn("value"));
        assertEquals(List.of(1), data.distinctBy(readOnce(List.of("Key"))).getColumn("value"));
    }

    @Test
    void projectedColumnNamesAndDiagnosticsUseResolvedPositions() {
        final Dataset data = dataset();
        final List<String> names = List.of("value", "Key");
        assertEquals(names, data.copy(readOnce(names)).columnNames());
        assertEquals(names, data.slice(0, 1, readOnce(names)).columnNames());
        assertEquals(names, data.paginate(readOnce(names), 1).getPage(1).columnNames());

        final List<String> duplicates = List.of("Key", "Key", "value");
        final String expected = "Duplicated column names in the selection: [Key, Key, value] (Key is listed more than once)";
        assertEquals(expected, assertThrows(IllegalArgumentException.class, () -> data.copy(readOnce(duplicates))).getMessage());
        assertEquals(expected, assertThrows(IllegalArgumentException.class, () -> data.merge(data, readOnce(duplicates))).getMessage());
        assertEquals(List.of(1, 2), data.getColumn("value"));
    }

    @Test
    void rejectOversizedResultsBeforeReadingBatchesOrCommittingMetadata() {
        final Dataset target = dataset();
        target.setProperties(Map.of("target", "initial"));
        final List<String> names = List.of("Key", "value");
        final List<Object> hugeColumn = repeated(N.MAX_ARRAY_SIZE, 1);
        final Dataset source = new RowDataset(names, List.of(hugeColumn, repeated(N.MAX_ARRAY_SIZE, 1)), Map.of("source", "incoming"), true);
        source.freeze();
        final Dataset view = target.slice(0, 2);
        final List<Object> rows = repeated(N.MAX_ARRAY_SIZE, new Object[] { "x", 3 });

        assertThrows(IllegalArgumentException.class, () -> target.addRows(rows));
        assertThrows(IllegalArgumentException.class, () -> target.addRows(1, rows));
        assertThrows(IllegalArgumentException.class, () -> target.append(source));
        assertThrows(IllegalArgumentException.class, () -> target.prepend(source));
        assertThrows(IllegalArgumentException.class, () -> target.merge(source));
        assertThrows(IllegalArgumentException.class, () -> target.merge(source, names));
        assertThrows(IllegalArgumentException.class, () -> target.unionAll(source));
        assertThrows(IllegalArgumentException.class, () -> source.unionAll(target, false));

        assertEquals(Map.of("target", "initial"), target.getProperties());
        assertEquals(names, target.columnNames());
        assertEquals(List.of(1, 2), view.getColumn("value"));

        // A small selection from the same source fits. Validate the selected length, not the whole source.
        target.merge(source, 0, 1, List.of("value"));
        assertEquals(List.of(1, 2, 1), target.getColumn("value"));
        assertEquals("incoming", target.getProperties().get("source"));
    }

    @Test
    void oversizedCartesianProductsThatFitAnIntStillCannotBeMaterialized() {
        final Dataset left = Dataset.rows(List.of("a"), new Object[][] { { 1 } });
        final Dataset right = new RowDataset(List.of("b"), List.of(repeated(Integer.MAX_VALUE, 1)), null, true);
        right.freeze();

        assertThrows(IllegalArgumentException.class, () -> left.cartesianProduct(right));
        assertThrows(IllegalArgumentException.class, () -> right.cartesianProduct(left));
        left.addRow(new Object[] { 2 });
        assertThrows(ArithmeticException.class, () -> left.cartesianProduct(right));
    }

    @Test
    void emptyRowBatchesKeepExistingColumnIteratorsUsableAndMergeProperties() {
        final Dataset data = dataset();
        final var values = data.getColumn("value").iterator();
        final Dataset other = N.newEmptyDataset(List.of("value", "Key"));
        other.setProperties(Map.of("extra", 42));

        data.prepend(other);
        assertEquals(Map.of("extra", 42), data.getProperties());
        data.append(other);
        assertEquals(1, values.next());
        data.merge(data, 0, 0, List.of("Key"));
        other.addColumn("new", List.of());
        other.setProperties(Map.of("extra", 43));
        data.merge(other);
        assertEquals(2, values.next());
        assertEquals(Map.of("extra", 43), data.getProperties());
        assertEquals(java.util.Collections.nCopies(2, null), data.getColumn("new"));
    }

    @Test
    void rejectMultipleRenamesForOneColumnWithoutChangingTheDataset() {
        final Dataset data = dataset();
        final Map<String, String> aliases = new java.util.IdentityHashMap<>();
        aliases.put(new String("Key"), "one");
        aliases.put(new String("Key"), "two");
        assertThrows(IllegalArgumentException.class, () -> data.renameColumns(aliases));
        assertEquals(List.of("Key", "value"), data.columnNames());

        assertThrows(IllegalArgumentException.class, () -> data.renameColumns(oversizedMap()));
    }

    @Test
    void removeRepeatedColumnsOnlyOnceWithoutExpandingTheSelection() {
        final Dataset data = dataset();
        final List<String> sameColumn = java.util.Collections.nCopies(Integer.MAX_VALUE, "Key");
        data.removeColumns(sameColumn);
        assertEquals(List.of("value"), data.columnNames());
        assertEquals(List.of(1, 2), data.getColumn(0));
    }

    @Test
    void preserveTheResolvedColumnWhenAMethodTakesOneLazyName() {
        final Dataset data = dataset();
        data.moveColumns(readOnce(List.of("Key")), 1);
        assertEquals(List.of("value", "Key"), data.columnNames());
        data.removeDuplicateRowsBy(readOnce(List.of("Key")));
        assertEquals(1, data.size());
        assertEquals(List.of(1), data.getColumn("value"));
    }

    @Test
    void validateLazyRowsWithoutReservingFullStorageAndReadMergeKeysOnce() {
        final Dataset target = dataset();
        final var firstFailure = new IllegalStateException("first row");
        final List<Object> unreadable = new AbstractList<>() {
            @Override
            public int size() {
                return N.MAX_ARRAY_SIZE - 2;
            }

            @Override
            public Object get(final int index) {
                throw firstFailure;
            }
        };

        assertSame(firstFailure, assertThrows(IllegalStateException.class, () -> target.addRows(unreadable)));
        assertEquals(List.of(1, 2), target.getColumn("value"));
        final Dataset other = Dataset.rows(List.of("new", "extra", "value"), new Object[][] { { 3, 4, 5 } });
        target.merge(other, readOnce(List.of("extra", "value", "new")));
        assertEquals(List.of("Key", "value", "extra", "new"), target.columnNames());
        assertEquals(List.of(1, 2, 5), target.getColumn("value"));
        assertEquals(java.util.Arrays.asList(null, null, 4), target.getColumn("extra"));
    }

    @Test
    void compactColumnCountsPreserveValidationAndRemovalOrder() {
        final Dataset target = dataset();
        final Multiset<String> selected = N.newMultiset();
        selected.add("Key", Integer.MAX_VALUE);
        selected.add("missing", 2);
        assertFalse(target.containsAllColumns(selected));
        assertThrows(IllegalArgumentException.class, () -> target.removeColumns(selected));
        assertEquals(List.of("Key", "value"), target.columnNames());
        selected.remove("missing", 2);
        assertTrue(target.containsAllColumns(selected));
        target.removeColumns(selected);
        assertEquals(List.of("value"), target.columnNames());
    }

    @Test
    void rejectImpossibleFactoryDimensionsBeforeAttemptingCopies() {
        final List<String> names = repeated(Integer.MAX_VALUE, "column");
        final List<Object> column = repeated(Integer.MAX_VALUE, 1);
        assertThrows(IllegalArgumentException.class, () -> N.newEmptyDataset(names));
        assertThrows(IllegalArgumentException.class, () -> Dataset.rows(names, List.of()));
        assertThrows(IllegalArgumentException.class, () -> Dataset.rows(names, new Object[0][]));
        assertThrows(IllegalArgumentException.class, () -> Dataset.rows(names, List.of(List.of(1))));
        assertThrows(IllegalArgumentException.class, () -> Dataset.columns(names, List.of()));
        assertThrows(IllegalArgumentException.class, () -> Dataset.columns(names, new Object[0][]));
        assertThrows(IllegalArgumentException.class, () -> Dataset.columns(names, repeated(Integer.MAX_VALUE, List.of(1))));
        assertThrows(IllegalArgumentException.class, () -> Dataset.columns(List.of("x"), List.of(column)));
        assertThrows(IllegalArgumentException.class, () -> N.newDataset(Map.of("x", column)));
        assertThrows(IllegalArgumentException.class, () -> N.newDataset("x", column));
        assertThrows(IllegalArgumentException.class, () -> new RowDataset(names, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new RowDataset(List.of("x"), List.of(column)));
    }

    @Test
    void rejectOversizedKeyMapsBeforeTraversal() {
        final Dataset data = dataset();
        assertThrows(IllegalArgumentException.class, () -> data.convertColumns(oversizedMap()));
        assertThrows(IllegalArgumentException.class, () -> data.innerJoin(data, oversizedMap()));
    }

    private static <V> Map<String, V> oversizedMap() {
        return new AbstractMap<>() {
            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }

            @Override
            public Set<Entry<String, V>> entrySet() {
                throw new AssertionError("Traversing an oversized map");
            }
        };
    }

    @Test
    void validateIncomingRowsBeforeCopyingOrChangingColumns() {
        final Dataset empty = N.newEmptyDataset();
        final List<Object> huge = repeated(Integer.MAX_VALUE, 1);
        assertThrows(IllegalArgumentException.class, () -> empty.addColumn("x", huge));
        assertThrows(IllegalArgumentException.class, () -> empty.addColumns(List.of("x", "y"), List.of(List.of(), huge)));
        assertEquals(0, empty.columnCount());
        assertEquals(0, empty.size());
    }

    @Test
    void rejectImpossibleLookupLengthWhileAllowingDuplicateNames() {
        final Dataset data = dataset();
        assertThrows(IllegalArgumentException.class, () -> data.getColumnIndexes(repeated(Integer.MAX_VALUE, "Key")));
        assertEquals(2_000, data.getColumnIndexes(java.util.Collections.nCopies(2_000, "Key")).length);
    }

    @Test
    void largeLookupsValidateNamesBeforeReservingTheWholeResult() {
        final Dataset data = dataset();
        final List<String> missing = Collections.nCopies(N.MAX_ARRAY_SIZE, "missing");
        assertThrows(IllegalArgumentException.class, () -> data.getColumnIndexes(missing));
        assertThrows(IllegalArgumentException.class, () -> data.getColumnIndexes(ImmutableCollection.wrap(missing)));
        final List<String> lazy = new AbstractList<>() {
            @Override
            public String get(final int index) {
                return index == 10 ? "missing" : "Key";
            }

            @Override
            public int size() {
                return N.MAX_ARRAY_SIZE;
            }
        };
        assertThrows(IllegalArgumentException.class, () -> data.getColumnIndexes(lazy));

        final int length = 130_001;
        final int[] expected = new int[length];
        java.util.Arrays.fill(expected, 1);
        assertArrayEquals(expected, data.getColumnIndexes(ImmutableCollection.wrap(Collections.nCopies(length, "value"))));
        final List<String> names = new ArrayList<>(Collections.nCopies(length, "value"));
        names.set(length - 1, "Key");
        expected[length - 1] = 0;
        assertArrayEquals(expected, data.getColumnIndexes(readOnce(names)));
    }

    @Test
    void mismatchedLookupSizesCannotSilentlySelectAnotherColumn() {
        final Dataset data = dataset();
        for (final int reported : new int[] { 1, 3 }) {
            final Collection<String> names = reporting(reported, List.of("value", "Key"));
            assertThrows(IllegalArgumentException.class, () -> data.getColumnIndexes(names));
            assertThrows(IllegalArgumentException.class, () -> data.removeColumns(names));
            assertThrows(IllegalArgumentException.class, () -> data.toMergedEntities(names, List.of("value"), ProjectedRow.class));
            assertEquals(List.of("Key", "value"), data.columnNames());
        }
    }

    @Test
    void joinChecksTheNumberOfMappingsBeforeMatchingRows() {
        final Dataset data = dataset();
        final Dataset right = Dataset.rows(List.of("id", "number"), new Object[][] { { "A", 2 } });
        for (final int reported : new int[] { 1, 3 }) {
            final Map<String, String> keys = new AbstractMap<>() {
                @Override
                public int size() {
                    return reported;
                }

                @Override
                public Set<Entry<String, String>> entrySet() {
                    return Map.of("Key", "id", "value", "number").entrySet();
                }
            };
            assertThrows(IllegalArgumentException.class, () -> data.leftJoin(right, keys));
        }
    }

    private static <T> Collection<T> reporting(final int size, final List<T> values) {
        return new AbstractCollection<>() {
            @Override
            public Iterator<T> iterator() {
                return values.iterator();
            }

            @Override
            public int size() {
                return size;
            }
        };
    }

    @Test
    void mismatchedRowWidthsAndBatchSizesLeaveExistingDataAndViewsIntact() {
        for (final int actual : new int[] { 1, 3 }) {
            final Dataset data = dataset();
            final Dataset view = data.slice(0, 2);
            final Collection<String> malformed = reporting(2, Collections.nCopies(actual, "X"));
            final List<Object> row = List.of("Y", 3);
            assertThrows(IllegalArgumentException.class, () -> data.addRow(malformed));
            assertThrows(IllegalArgumentException.class, () -> data.addRows(1, List.of(row, malformed)));
            assertThrows(IllegalArgumentException.class, () -> data.addRows(reporting(2, Collections.nCopies(actual, row))));
            assertEquals(List.of(1, 2), view.getColumn("value"));
            assertEquals(dataset(), data);
        }
    }

    @Test
    void arrayRowsRemainPositionalWhenTheirComponentTypesChange() {
        final int[] ints = { 1, 2 };
        final String[] strings = { "b", "c" };
        final Dataset data = N.newDataset(List.of("a", "b"), List.of(ints, strings, new double[] { 4, 5 }, new Character[] { 'd', 'e' }));
        ints[0] = 10;
        strings[1] = "changed";
        assertEquals(List.of(1, "b", 4d, 'd'), data.getColumn(0));
        assertEquals(List.of(2, "c", 5d, 'e'), data.getColumn(1));
        assertThrows(IllegalArgumentException.class, () -> data.addRow(ints));
        assertThrows(IllegalArgumentException.class, () -> N.newDataset(data.columnNames(), List.of(ints, new int[] { 42 })));
    }

    @Test
    void repeatedArrayRowsInsertIndependentPositionsAndInvalidateOldSlices() {
        for (int position = 0; position <= 2; position++) {
            final Dataset data = dataset();
            final Dataset before = data.slice(0, 1);
            final Object[] values = { "B", null };
            final Collection<Object[]> repeated = ImmutableCollection.wrap(Collections.nCopies(3, values));
            data.addRows(position, repeated);
            values[0] = "changed";
            assertThrows(java.util.ConcurrentModificationException.class, before::size);
            final List<String> keys = new ArrayList<>(List.of("A", "A"));
            keys.addAll(position, List.of("B", "B", "B"));
            assertEquals(keys, data.getColumn("Key"));

            final List<Integer> numbers = new ArrayList<>(List.of(1, 2));
            numbers.addAll(position, java.util.Arrays.asList(null, 9, null));
            data.set(position + 1, 1, 9);
            assertEquals(numbers, data.getColumn("value"));
            assertThrows(IllegalArgumentException.class, () -> data.addRows(Collections.nCopies(3, new Object[] { "missing" })));
            assertEquals(numbers, data.getColumn("value"));
        }
    }

    @Test
    void repeatedCollectionRowsStillReadEveryOccurrence() {
        final Dataset data = dataset();
        final var lazy = new AbstractList<Object>() {
            private int next = 3;

            @Override
            public Object get(final int index) {
                return index == 0 ? "B" : next++;
            }

            @Override
            public int size() {
                return 2;
            }
        };
        data.addRows(Collections.nCopies(2_050, lazy));
        assertEquals(2_052, data.size());
        assertEquals(2_052, data.getColumn("value").getLast());
    }

    @Test
    void checkCumulativeFlatMapSizeBeforeCopyingTheNextBatch() {
        final Dataset data = dataset();
        final List<Object> huge = repeated(N.MAX_ARRAY_SIZE, 1);
        assertThrows(IllegalArgumentException.class, () -> data.flatMapColumn("value", "item", "Key", v -> v.equals(1) ? List.of("a") : huge));
        assertEquals(List.of(1, 2), data.getColumn("value"));
    }

    @Test
    void validateLargeLazySchemasAsTheyAreCopied() {
        final var duplicates = repeated(N.MAX_ARRAY_SIZE, "duplicate");
        assertThrows(IllegalArgumentException.class, () -> N.newEmptyDataset(duplicates));
        assertThrows(IllegalArgumentException.class, () -> Dataset.rows(duplicates, List.of(List.of(1))));
        assertThrows(IllegalArgumentException.class, () -> Dataset.columns(duplicates, repeated(N.MAX_ARRAY_SIZE, List.of(1))));

        final List<String> names = java.util.stream.IntStream.range(0, 1100).mapToObj(i -> "name" + i).toList();
        assertEquals(names, N.newEmptyDataset(readOnce(names)).columnNames());
    }

    private static <T> List<T> repeated(final int count, final T value) {
        return new AbstractList<>() {
            @Override
            public int size() {
                return count;
            }

            @Override
            public T get(final int index) {
                if (index > 1) {
                    throw new AssertionError("The second value is already a duplicate");
                }
                return value;
            }

            @Override
            public Object[] toArray() {
                throw new AssertionError("Copying an invalid collection");
            }
        };
    }

    @Test
    void copyingConstructorValidatesExactlyTheNamesAndColumnsItCopies() {
        final List<Object> source = new ArrayList<>(List.of(1, 2));
        final var result = new RowDataset(readOnce(List.of("x", "y")), readOnce(List.of(source, source)));
        result.set(1, 1, 3);
        source.clear();
        assertEquals(List.of("x", "y"), result.columnNames());
        assertEquals(List.of(1, 2), result.getColumn("x"));
        assertEquals(List.of(1, 3), result.getColumn("y"));
    }

    private static <T> List<T> readOnce(final List<T> values) {
        return new AbstractList<>() {
            private final boolean[] read = new boolean[values.size()];

            @Override
            public int size() {
                return values.size();
            }

            @Override
            public T get(final int index) {
                if (read[index]) {
                    throw new AssertionError("Re-evaluated lazy member " + index);
                }
                read[index] = true;
                return values.get(index);
            }
        };
    }

    @Test
    void divideRejectsEqualNamesEvenInAnIdentitySetBeforeInvokingTheMapper() {
        final Dataset data = dataset();
        final Set<String> names = new IdentityHashSet<>(List.of("x", new String("x")));
        assertEquals(2, names.size());

        assertThrows(IllegalArgumentException.class, () -> data.divideColumn("value", names, value -> {
            throw new AssertionError("Invalid names must be rejected before mapping");
        }));
        assertThrows(IllegalArgumentException.class, () -> data.divideColumn("value", names, (value, output) -> {
            throw new AssertionError("Invalid names must be rejected before mapping");
        }));
        assertEquals(List.of("Key", "value"), data.columnNames());
        assertEquals(List.of(1, 2), data.getColumn("value"));
    }

    @Test
    void rejectHugeRepeatedNamesWithoutCopyingOrFormattingTheList() {
        final Dataset data = dataset();
        final List<String> repeated = repeated(Integer.MAX_VALUE, "new");
        assertThrows(IllegalArgumentException.class, () -> data.divideColumn("value", repeated, value -> List.of(value)));
        assertThrows(IllegalArgumentException.class, () -> data.addColumns(repeated, List.of()));
        assertThrows(IllegalArgumentException.class, () -> data.mapColumn("value", "out", repeated, value -> value));
        assertThrows(IllegalArgumentException.class, () -> data.flatMapColumn("value", "out", repeated, value -> List.of(value)));
        assertEquals(List.of("Key", "value"), data.columnNames());
    }

    @Test
    void divideChecksExistingNamesByStringEquality() {
        final Dataset data = dataset();
        final Set<String> names = new IdentityHashSet<>(List.of(new String("Key")));
        assertThrows(IllegalArgumentException.class, () -> data.divideColumn("value", names, value -> List.of(value)));

        final Set<String> differentlyCased = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        differentlyCased.add("key");
        data.divideColumn("value", differentlyCased, (value, output) -> output[0] = value);
        assertEquals(List.of("Key", "key"), data.columnNames());
        assertEquals(List.of(1, 2), data.getColumn("key"));
    }

    @Test
    void aggregateNamesRemainCaseSensitiveRegardlessOfTheKeySetComparator() {
        final Dataset data = dataset();
        final Set<String> keys = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        keys.add("Key");
        final Dataset grouped = data.groupBy(keys, "value", "key", Collectors.counting());
        assertEquals(List.of("Key", "key"), grouped.columnNames());
        assertEquals(List.of(2L), grouped.getColumn("key"));
        assertEquals(2, data.rollup(keys, "value", "key", Collectors.counting()).count());
        assertEquals(2, data.cube(keys, "value", "key", Collectors.counting()).count());
    }

    @Test
    void rollupAndCubeDetectRealCollisionsBeforeReturningALazyStream() {
        final Dataset data = Dataset.rows(List.of("count", "count_2"), new Object[][] { { 1, 2 } });
        final Set<String> keys = new IdentityHashSet<>(List.of(new String("count"), new String("count_2")));
        assertThrows(IllegalArgumentException.class, () -> data.rollup(keys, "count", "count", Collectors.counting()));
        assertThrows(IllegalArgumentException.class, () -> data.cube(keys, "count", "count", Collectors.counting()));

        assertEquals(List.of(1), data.rollup(keys).first().get().getColumn("count_3"));
        assertEquals(List.of(1), data.cube(keys).first().get().getColumn("count_3"));
    }
}
