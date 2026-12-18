package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.Spliterator;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.parser.KryoParser;
import com.landawn.abacus.parser.ParserFactory;

@Tag("unit")
class SheetAxisTest {
    @Test
    void keyIteratorsRemainUsableAfterTrimmingButDetectReordering() {
        final Sheet<String, String, Integer> sheet = new Sheet<>(List.of("r1", "r2"), List.of("a", "b"));
        final Iterator<String> beforeSwap = sheet.rowKeySet().iterator();
        final Iterator<String> beforeRename = sheet.columnKeySet().iterator();
        sheet.swapRows("r1", "r2");
        sheet.renameColumn("a", "x");
        assertThrows(ConcurrentModificationException.class, beforeSwap::next);
        assertThrows(ConcurrentModificationException.class, beforeRename::next);

        sheet.freeze();
        final Iterator<String> rows = sheet.rowKeySet().iterator();
        final Iterator<String> columns = sheet.columnKeySet().iterator();
        assertEquals("r2", rows.next());
        sheet.trimToSize();
        assertEquals("r1", rows.next());
        assertEquals("x", columns.next());
    }

    private static Collection<String> alternatingOrder(final String first, final String second) {
        return new AbstractCollection<>() {
            private boolean forward;

            @Override
            public Iterator<String> iterator() {
                forward = !forward;
                return (forward ? List.of(first, second) : List.of(second, first)).iterator();
            }

            @Override
            public int size() {
                return 2;
            }
        };
    }

    @Test
    void printPairsLabelsWithTheirValuesInOneTraversalOfEachSelection() {
        final Sheet<String, String, Integer> sheet = Sheet.rows(List.of("r1", "r2"), List.of("a", "b"), new Integer[][] { { 11, 12 }, { 21, 22 } });
        final StringBuilder expected = new StringBuilder();
        sheet.println(List.of("r2", "r1"), List.of("b", "a"), expected);
        final StringBuilder output = new StringBuilder();
        sheet.println(alternatingOrder("r2", "r1"), alternatingOrder("b", "a"), output);
        assertEquals(expected.toString(), output.toString());
    }

    @Test
    void hugeLazyKeySetIsValidatedBeforeAllocatingOrderAndIndexArrays() {
        final Set<String> invalid = new java.util.AbstractSet<>() {
            @Override
            public Iterator<String> iterator() {
                return java.util.stream.IntStream.range(0, Integer.MAX_VALUE).mapToObj(i -> i == 0 ? null : String.valueOf(i)).iterator();
            }

            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }
        };

        assertThrows(IllegalArgumentException.class, () -> new Sheet<>(invalid, List.of("c")));
        assertThrows(IllegalArgumentException.class, () -> new Sheet<>(List.of("r"), invalid));
    }

    private static Collection<String> once(final String... keys) {
        return new AbstractCollection<>() {
            private boolean consumed;

            @Override
            public Iterator<String> iterator() {
                assertFalse(consumed, "repeated traversal of the same axis");
                consumed = true;
                return Arrays.asList(keys).iterator();
            }

            @Override
            public int size() {
                return keys.length;
            }
        };
    }

    @Test
    void copyingUsesOnlyTheValidatedKeysInTheirOriginalOrder() {
        final Sheet<String, String, Integer> sheet = Sheet.rows(List.of("r1", "r2"), List.of("a", "b"), new Integer[][] { { 11, 12 }, { 21, 22 } });
        final Sheet<String, String, Integer> copy = sheet.copy(once("r2", "r1"), once("b", "a"));
        assertEquals(List.of("r2", "r1"), new ArrayList<>(copy.rowKeySet()));
        assertEquals(List.of("b", "a"), new ArrayList<>(copy.columnKeySet()));
        assertEquals(22, copy.getAt(0, 0));
        assertEquals(11, copy.getAt(1, 1));
        assertThrows(IllegalArgumentException.class, () -> sheet.copy(once("r1", "r1"), once("a")));
        assertThrows(IllegalArgumentException.class, () -> sheet.copy(once("r1"), once("a", "a")));
    }

    @Test
    void selectedCopyKeepsTheStoredKeyObjects() {
        record Key(int id) {
        }

        final Key row = new Key(1);
        final Key column = new Key(2);
        final Sheet<Key, Key, Key> table = new Sheet<>(List.of(row), List.of(column));
        table.set(row, column, row);

        final Sheet<Key, Key, Key> selected = table.copy(List.of(new Key(1)), List.of(new Key(2)));
        assertSame(row, selected.rowKeySet().iterator().next());
        assertSame(column, selected.columnKeySet().iterator().next());
        assertSame(row, selected.get(row, column));
        assertSame(selected.getAt(0, 0), selected.rowMajorCells().first().get().rowKey());
    }

    @Test
    void missingKeyReportsUseTheOriginalTraversalAndOmitDuplicates() {
        final Sheet<String, String, Integer> sheet = new Sheet<>(List.of("r"), List.of("c"));
        final StringBuilder output = new StringBuilder();
        final String rows = "Row keys: [x, y] are not included";
        final String columns = "Column keys: [x, y] are not included";
        assertTrue(assertThrows(IllegalArgumentException.class, () -> sheet.copy(once("r", "r", "x", "r", "y", "x"), once("c"))).getMessage().startsWith(rows));
        assertTrue(
                assertThrows(IllegalArgumentException.class, () -> sheet.copy(once("r", "r"), once("c", "x", "c", "y", "x"))).getMessage().startsWith(columns));
        assertTrue(
                assertThrows(IllegalArgumentException.class, () -> sheet.println(once("r", "r", "x", "r", "y", "x"), once("c"), "prefix", output)).getMessage()
                        .startsWith(rows));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> sheet.println(once("r"), once("c", "x", "c", "y", "x"), "prefix", output)).getMessage()
                .startsWith(columns));
        assertTrue(output.isEmpty());
    }

    @Test
    void missingKeyInALargeDisplaySelectionFailsBeforeReservingSpaceForItsTail() {
        final Sheet<String, String, Integer> sheet = Sheet.rows(List.of("r"), List.of("c"), new Integer[][] { { 1 } });
        final List<String> missing = Collections.nCopies(N.MAX_ARRAY_SIZE - 1, "x");
        final StringBuilder output = new StringBuilder();
        assertThrows(IllegalArgumentException.class, () -> sheet.println(missing, List.of("c"), "prefix", output));
        assertThrows(IllegalArgumentException.class, () -> sheet.println(List.of("r"), missing, "prefix", output));
        assertTrue(output.isEmpty());
    }

    @Test
    void comparatorFailureLeavesDataAndPositionsIntact() {
        final Sheet<String, String, Integer> sheet = Sheet.rows(List.of("r2", "r3", "r1"), List.of("b", "c", "a"),
                new Integer[][] { { 22, 23, 21 }, { 32, 33, 31 }, { 12, 13, 11 } });
        final Sheet<String, String, Integer> original = sheet.copy();
        final IllegalStateException failure = new IllegalStateException("comparison");
        final AtomicInteger comparisons = new AtomicInteger();
        final Comparator<Integer> comparator = (left, right) -> {
            if (comparisons.incrementAndGet() > 1) {
                throw failure;
            }
            return left.compareTo(right);
        };

        assertSame(failure, assertThrows(IllegalStateException.class, () -> sheet.sortRowsByColumnValues("b", comparator)));
        assertEquals(original, sheet);
        comparisons.set(0);
        assertSame(failure, assertThrows(IllegalStateException.class, () -> sheet.sortColumnsByRowValues("r2", comparator)));
        assertEquals(original, sheet);
        assertEquals(32, sheet.get("r3", "b"));
    }

    @Test
    void repeatedKeysAreRejectedBeforeReservingSpaceForAllOccurrences() {
        final List<String> duplicates = Collections.nCopies(Integer.MAX_VALUE, "same");
        assertThrows(IllegalArgumentException.class, () -> new Sheet<>(duplicates, List.of("c")));
        assertThrows(IllegalArgumentException.class, () -> new Sheet<>(List.of("r"), duplicates));
    }

    @Test
    void printAllowsDuplicatesWithinTheDisplayCapacity() {
        final Sheet<String, String, Integer> sheet = new Sheet<>(List.of("same"), List.of("same"));
        final StringBuilder result = new StringBuilder();
        final List<String> oversized = Collections.nCopies(Integer.MAX_VALUE, "same");
        assertThrows(IllegalArgumentException.class, () -> sheet.println(oversized, sheet.columnKeySet(), result));
        assertThrows(IllegalArgumentException.class, () -> sheet.println(sheet.rowKeySet(), oversized, result));
        assertTrue(result.isEmpty());

        final List<String> repeated = List.of("same", "same");
        sheet.println(repeated, repeated, result);
        assertEquals(2, result.toString().lines().filter("| same | null | null |"::equals).count());
    }

    private static final class NestedSheets {
        private Sheet<String, Long, Object> untyped;
        private Sheet<String, Long, Sheet<Integer, String, Double>> typed;
        private Sheet<String, Long, String> following;
        private Sheet<String, Long, Sheet<String, Long, Integer>> sameKeys;
    }

    @Test
    void nestedSheetsUseTheirOwnKeyAndCellTypes() {
        final KryoParser parser = ParserFactory.createKryoParser();
        final NestedSheets holder = new NestedSheets();
        holder.untyped = new Sheet<>(List.of("outer"), List.of(1L, 2L, 3L));
        final Sheet<Integer, String, Double> child = Sheet.rows(List.of(7), List.of("x", "y"), new Double[][] { { 1.5, null } });
        child.freeze();
        holder.untyped.setAt(0, 0, child);
        holder.untyped.setAt(0, 1, Sheet.rows(List.of("same"), List.of(8L), new Integer[][] { { 9 } }));
        holder.untyped.setAt(0, 2, new Sheet<>(List.of(4), List.of(false)));
        holder.typed = new Sheet<>(List.of("outer"), List.of(2L));
        holder.typed.setAt(0, 0, child);
        // The axes match here. Only the cell type differs from the outer Sheet's final value type.
        holder.sameKeys = new Sheet<>(List.of("outer"), List.of(4L));
        holder.sameKeys.setAt(0, 0, Sheet.rows(List.of("inner"), List.of(5L), new Integer[][] { { 6 } }));
        holder.following = Sheet.rows(List.of("last"), List.of(3L), new String[][] { { "tail" } });
        checkNestedSheets(parser.decode(parser.encode(holder)));
        checkNestedSheets(parser.deserialize(parser.serialize(holder), null, NestedSheets.class));
    }

    private static void checkNestedSheets(final NestedSheets restored) {
        final Sheet<?, ?, ?> nested = (Sheet<?, ?, ?>) restored.untyped.get("outer", 1L);
        assertTrue(nested.isFrozen());
        assertEquals(Set.of(7), nested.rowKeySet());
        assertEquals(Set.of("x", "y"), nested.columnKeySet());
        assertEquals(1.5, nested.getAt(0, 0));
        assertNull(nested.getAt(0, 1));
        assertEquals(9, ((Sheet<?, ?, ?>) restored.untyped.get("outer", 2L)).getAt(0, 0));
        final Sheet<?, ?, ?> empty = (Sheet<?, ?, ?>) restored.untyped.get("outer", 3L);
        assertEquals(Set.of(false), empty.columnKeySet());
        assertNull(empty.getAt(0, 0));
        assertEquals(1.5, restored.typed.get("outer", 2L).get(7, "x"));
        assertEquals("tail", restored.following.get("last", 3L));
        assertEquals(6, restored.sameKeys.get("outer", 4L).get("inner", 5L));
    }

    // The two index maps were encoded separately, with their own copies of the keys.
    // Keep this fixture independent of the current Sheet fields to test both directions.
    private static final class LegacySheet<R, C, V> {
        private Set<R> _rowKeySet;
        private Set<C> _columnKeySet;
        private BiMap<R, Integer> _rowKeyIndexMap;
        private BiMap<C, Integer> _columnKeyIndexMap;
        private List<List<V>> _columnList;
        private boolean _isInitialized;
        private boolean _isFrozen;
    }

    @Test
    @SuppressWarnings("unchecked")
    void legacyKryoDataUsesTheKeysFromTheOrderedSets() {
        final KryoParser parser = ParserFactory.createKryoParser();
        final LegacySheet<int[], int[], Integer> legacy = new LegacySheet<>();
        final int[] row = { 7 };
        final int[] column = { 8 };
        legacy._rowKeySet = new LinkedHashSet<>(List.of(row));
        legacy._columnKeySet = new LinkedHashSet<>(List.of(column));
        legacy._rowKeyIndexMap = BiMap.of(row, 0);
        legacy._columnKeyIndexMap = BiMap.of(column, 0);
        legacy._columnList = new ArrayList<>(List.of(new ArrayList<>(List.of(42))));
        legacy._isInitialized = true;
        legacy._isFrozen = true;

        final Sheet<int[], int[], Integer> sheet = parser.deserialize(parser.serialize(legacy), null, Sheet.class);
        assertTrue(sheet.isFrozen());
        assertEquals(42, sheet.get(sheet.rowKeySet().iterator().next(), sheet.columnKeySet().iterator().next()));

        final LegacySheet<int[], int[], Integer> rewritten = parser.deserialize(parser.serialize(sheet), null, LegacySheet.class);
        assertTrue(rewritten._isInitialized);
        assertTrue(rewritten._isFrozen);
        assertEquals(7, rewritten._rowKeySet.iterator().next()[0]);
        assertEquals(8, rewritten._columnKeySet.iterator().next()[0]);
        assertEquals(legacy._columnList, rewritten._columnList);
        assertNull(rewritten._rowKeyIndexMap);
        assertNull(rewritten._columnKeyIndexMap);
    }

    @Test
    @SuppressWarnings("unchecked")
    void sparseSheetsRemainWritableByLegacyKryoReaders() {
        final KryoParser parser = ParserFactory.createKryoParser();
        final Sheet<Integer, Integer, String> source = new Sheet<>(List.of(1, 2), List.of(3, 4, 5));
        source.set(2, 4, "value");

        final LegacySheet<Integer, Integer, String> legacy = parser.deserialize(parser.serialize(source), null, LegacySheet.class);
        assertTrue(legacy._isInitialized);
        final List<String> empty = Collections.nCopies(2, null);
        assertEquals(List.of(empty, Arrays.asList(null, "value"), empty), legacy._columnList);
        legacy._columnList.get(0).set(1, "other");
        assertNull(legacy._columnList.get(2).get(1));

        final Sheet<Integer, Integer, String> restored = parser.deserialize(parser.serialize(legacy), null, Sheet.class);
        assertEquals("other", restored.get(2, 3));
        assertEquals("value", restored.get(2, 4));
        restored.addRow(6, List.of("a", "b", "c"));
        assertEquals(Arrays.asList(null, null, "c"), restored.columnValues(5));
    }

    @Test
    void tableClonesKeepSeparateGraphsAcrossConcurrentCopies() throws Exception {
        final Dataset data = Dataset.rows(List.of("self"), new Object[][] { { null } });
        final Sheet<Integer, Integer, Object> sheet = new Sheet<>(List.of(1), List.of(2, 3, 4));
        sheet.set(1, 2, data);
        sheet.set(1, 4, data);
        data.set(0, 0, sheet);
        sheet.freeze();
        data.freeze();

        try (var workers = java.util.concurrent.Executors.newFixedThreadPool(4)) {
            final var copies = new ArrayList<java.util.concurrent.Future<?>>();
            for (int i = 0; i < 16; i++) {
                copies.add(workers.submit(() -> {
                    final Dataset clonedData = data.clone(false);
                    final Sheet<?, ?, ?> nestedSheet = clonedData.get(0, 0);
                    assertNotSame(nestedSheet, sheet);
                    assertSame(clonedData, nestedSheet.getAt(0, 0));
                    assertSame(clonedData, nestedSheet.getAt(0, 2));
                    assertTrue(nestedSheet.isFrozen());
                    assertFalse(clonedData.isFrozen());

                    final Sheet<Integer, Integer, Object> clonedSheet = sheet.clone(false);
                    final Dataset nestedData = (Dataset) clonedSheet.get(1, 2);
                    assertNotSame(nestedData, data);
                    assertNotSame(nestedData, clonedData);
                    assertSame(clonedSheet, nestedData.get(0, 0));
                    assertSame(nestedData, clonedSheet.get(1, 4));
                    assertTrue(nestedData.isFrozen());
                    assertFalse(clonedSheet.isFrozen());
                    assertNull(clonedSheet.set(1, 3, "local"));
                }));
            }
            for (final var copy : copies) {
                copy.get();
            }
        }
        assertNull(sheet.get(1, 3));
    }

    @Test
    void clonePreservesTheGraphOfSharedKeysAndCells() {
        final int[] key = { 1 };
        final Sheet<int[], int[], Object> source = new Sheet<>(List.of(key), List.of(key, new int[] { 2 }));
        source.setAt(0, 0, key);
        source.setAt(0, 1, source);

        final Sheet<int[], int[], Object> copy = source.clone(true);
        final int[] clonedKey = copy.rowKeySet().iterator().next();
        assertNotSame(key, clonedKey);
        assertSame(clonedKey, copy.columnKeySet().iterator().next());
        assertSame(clonedKey, copy.get(clonedKey, clonedKey));
        assertSame(copy, copy.getAt(0, 1));
        assertTrue(copy.isFrozen());
        assertFalse(source.isFrozen());
    }

    @Test
    void decodedArrayKeysWorkForLookupAndReferToTheKeysReturnedByCells() {
        final KryoParser parser = ParserFactory.createKryoParser();
        final Sheet<int[], int[], Integer> sheet = Sheet.rows(List.of(new int[] { 1 }, new int[] { 1 }), List.of(new int[] { 2 }, new int[] { 2 }),
                new Integer[][] { { 1, 2 }, { 3, 4 } });

        final Sheet<int[], int[], Integer> decoded = parser.decode(parser.encode(sheet));
        final List<int[]> rows = new ArrayList<>(decoded.rowKeySet());
        final List<int[]> columns = new ArrayList<>(decoded.columnKeySet());
        for (int i = 0; i < 2; i++) {
            for (int j = 0; j < 2; j++) {
                assertEquals(i * 2 + j + 1, decoded.get(rows.get(i), columns.get(j)));
                final Sheet.Cell<int[], int[], Integer> cell = decoded.rowMajorCells().skip(i * 2 + j).first().get();
                assertSame(rows.get(i), cell.rowKey());
                assertSame(columns.get(j), cell.columnKey());
            }
        }

        decoded.swapRows(rows.get(0), rows.get(1));
        decoded.moveColumn(columns.get(1), 0);
        assertEquals(4, decoded.getAt(0, 0));
        assertEquals(1, decoded.get(rows.get(0), columns.get(0)));
        assertFalse(decoded.containsRow(new int[] { 1 }));
    }

    @Test
    void liveViewsKeepOrderAndSetSemanticsAfterReindexing() {
        final Sheet<String, String, Integer> sheet = Sheet.rows(List.of("r2", "r1", "r3"), List.of("b", "a"),
                new Integer[][] { { 12, 22 }, { 11, 21 }, { 13, 23 } });
        final ImmutableSet<String> rows = sheet.rowKeySet();
        final ImmutableSet<String> columns = sheet.columnKeySet();
        final ImmutableList<Integer> values = sheet.rowValues("r1");

        sheet.swapRows("r2", "r1");
        sheet.moveColumn("b", 1);
        sheet.addRow(1, "r4", List.of(24, 14));
        sheet.addColumn(1, "x", List.of(31, 34, 32, 33));
        sheet.renameColumn("a", "y");
        sheet.removeRow("r3");
        sheet.sortRowsByColumnValues("b", Comparator.reverseOrder());
        sheet.sortByColumnKey();

        assertEquals(List.of("r4", "r2", "r1"), new ArrayList<>(rows));
        assertEquals(List.of("b", "x", "y"), new ArrayList<>(columns));
        assertEquals(List.of(11, 31, 21), values);
        assertTrue(rows.spliterator().hasCharacteristics(Spliterator.ORDERED | Spliterator.DISTINCT));
        assertTrue(columns.spliterator().hasCharacteristics(Spliterator.ORDERED | Spliterator.DISTINCT));
        assertFalse(columns.contains("a"));
        assertTrue(rows.containsAll(Arrays.asList("r4", "r1")));
        final ObjIterator<String> iterator = rows.iterator();
        assertEquals("r4", iterator.next());
        assertThrows(UnsupportedOperationException.class, iterator::remove);
        assertEquals(34, sheet.get("r4", "x"));
    }

    @Test
    void swappingAndRenamingDoNotHashUnrelatedKeys() {
        final AtomicInteger visits = new AtomicInteger();
        final Object unrelated = new Object() {
            @Override
            public int hashCode() {
                visits.incrementAndGet();
                return 77;
            }
        };

        final Sheet<Object, Object, Integer> sheet = new Sheet<>(List.of("r1", unrelated, "r2"), List.of("a", unrelated, "b"));
        sheet.set("r2", "b", 1);
        visits.set(0);
        sheet.swapRows("r1", "r2");
        sheet.swapColumns("a", "b");
        sheet.renameRow("r2", "r3");
        sheet.renameColumn("b", "c");

        assertEquals(0, visits.get());
        assertEquals(1, sheet.getAt(0, 0));
        assertEquals(1, sheet.get("r3", "c"));
    }
}
