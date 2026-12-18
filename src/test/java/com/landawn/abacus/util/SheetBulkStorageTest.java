package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class SheetBulkStorageTest {
    @Test
    void movesKeepTheKeyIndexesAndAllStoredColumnsInSync() {
        final List<Integer> keys = new ArrayList<>(IntStream.range(0, 4096).boxed().toList());
        final Sheet<Integer, String, Integer> table = new Sheet<>(keys, List.of("a", "empty", "b"));
        table.setColumn("a", keys);
        table.setColumn("b", keys.reversed());
        final List<Integer> live = table.columnValues("a");
        final List<Integer> first = table.rowValues(0);

        // The first pair uses the local position list. A long move then materializes the full position index.
        for (final int[] move : new int[][] { { 0, 48 }, { 48, 0 }, { 1, 4094 }, { 4, 80 }, { 70, 2 }, { 4095, 3980 }, { 4032, 4090 } }) {
            final Integer key = keys.remove(move[0]);
            keys.add(move[1], key);
            table.moveRow(key, move[1]);
            assertEquals(keys, live);
            assertEquals(keys, new ArrayList<>(table.rowKeySet()));
            assertEquals(Arrays.asList(0, null, 4095), first);
            for (int i = 0; i < keys.size(); i++) {
                assertEquals(4095 - keys.get(i), table.getAt(i, 2));
                assertEquals(keys.get(i), table.get(keys.get(i), "a"));
                assertNull(table.getAt(i, 1));
            }
        }
    }

    @Test
    void insertionsAndRemovalsUseTheSamePositionsBeforeAndAfterALongMove() {
        final List<Integer> keys = new ArrayList<>(IntStream.range(0, 512).boxed().toList());
        final Sheet<Integer, Integer, Integer> rows = new Sheet<>(keys, List.of(0));
        final Sheet<Integer, Integer, Integer> columns = new Sheet<>(List.of(0), keys);
        rows.setColumn(0, keys);
        columns.setRow(0, keys);
        for (final int index : new int[] { 500, 510, 15, 128, 0, 509 }) {
            final int added = index + 1000;
            keys.add(index, added);
            rows.addRow(index, added, List.of(added));
            columns.addColumn(index, added, List.of(added));
            assertEquals(keys, rows.columnValues(0));
            assertEquals(keys, columns.rowValues(0));
            final int destination = index > 400 ? index - 3 : keys.size() - 1;
            keys.add(destination, keys.remove(index));
            rows.moveRow(added, destination);
            columns.moveColumn(added, destination);
            assertEquals(keys, rows.columnValues(0));
            assertEquals(keys, columns.rowValues(0));
            final Integer removed = keys.remove(index);
            rows.removeRow(removed);
            columns.removeColumn(removed);
            assertEquals(keys, new ArrayList<>(rows.rowKeySet()));
            assertEquals(keys, new ArrayList<>(columns.columnKeySet()));
            for (final Integer key : keys) {
                assertEquals(key, rows.get(key, 0));
                assertEquals(key, columns.get(0, key));
            }
        }
    }

    @Test
    void columnArraysAndListsAreIndependentOfTheSourceAndTheReusableBuffer() {
        final Integer[] first = IntStream.range(0, 512).boxed().toArray(Integer[]::new);
        final Integer[] last = new Integer[first.length];
        last[last.length - 1] = -1;
        final List<Integer> rows = Arrays.asList(first.clone());
        final Sheet<Integer, String, Integer> table = Sheet.columns(rows, List.of("a", "b", "c"), new Integer[][] { first, new Integer[512], last });
        first[1] = -2;
        last[511] = -3;
        final List<Object[]> snapshots = table.columns((i, values) -> values.copy()).map(Pair::right).toList();

        assertArrayEquals(rows.toArray(), snapshots.get(0));
        assertArrayEquals(new Integer[512], snapshots.get(1));
        assertEquals(-1, snapshots.get(2)[511]);
        assertNull(snapshots.get(2)[1]);
        for (final List<Integer> blanks : List.of(Arrays.asList(new Integer[512]), new ArrayList<>(Collections.<Integer> nCopies(512, null)),
                new LinkedList<>(Collections.<Integer> nCopies(512, null)))) {
            table.setColumn("a", blanks);
            blanks.set(0, 42);
            assertNull(table.getAt(0, 0));
            table.setColumn("a", blanks);
            blanks.set(0, null);
            assertEquals(42, table.getAt(0, 0));
        }
        assertEquals(0, snapshots.get(0)[0]);
    }

    @Test
    void transposedEmptyColumnsHaveIndependentWritableStorage() {
        final Sheet<String, Integer, String> table = new Sheet<>(List.of("a", "b"), IntStream.range(0, 1024).boxed().toList());
        final Dataset result = table.toTransposedDataset();
        assertEquals(1024, result.size());
        result.set(1023, 1, "v");
        assertNull(result.get(1023, 0));
        assertEquals("v", result.get(1023, 1));
        assertNull(table.get("b", 1023));
    }

    @Test
    void allKeysPrintLikeAnExplicitSelectionBeforeAndAfterReordering() {
        final Sheet<Integer, String, Integer> table = new Sheet<>(List.of(1, 2, 3), List.of("a", "blank", "b"));
        assertSameDisplay(table);
        table.set(1, "a", 99);
        table.set(3, "b", 55);
        table.moveRow(1, 2);
        table.moveColumn("b", 0);
        assertSameDisplay(table);
        assertSameDisplay(new Sheet<>(List.of(1), List.of()));
        assertSameDisplay(new Sheet<>(List.of(), List.of("a")));
        assertSameDisplay(new Sheet<>(List.of(), List.of()));
    }

    private static void assertSameDisplay(final Sheet<Integer, String, Integer> table) {
        final StringBuilder expected = new StringBuilder();
        table.println(table.rowKeySet(), table.columnKeySet(), expected);
        final StringBuilder actual = new StringBuilder();
        table.println(actual);
        assertEquals(expected.toString(), actual.toString());
    }

    @Test
    void repeatedDisplayKeysUseTheSelectedPositionsOnlyForStoredValues() {
        final List<Integer> rows = List.of(2, 2, 1);
        final List<String> columns = List.of("b", "a", "b");
        final Sheet<Integer, String, String> table = new Sheet<>(List.of(1, 2), List.of("a", "b"));
        for (final boolean fill : List.of(false, true)) {
            if (fill) {
                table.set(1, "b", "first");
                table.set(2, "b", "second");
            }
            final StringBuilder actual = new StringBuilder();
            table.println(rows, columns, actual);
            final String row1 = fill ? "first" : "null";
            final String row2 = fill ? "second" : "null";
            final String grid = actual.toString().replaceAll("[+\\-\\s|]+", " ").trim();
            assertEquals("b a b 2 " + row2 + " null " + row2 + " 2 " + row2 + " null " + row2 + " 1 " + row1 + " null " + row1, grid);
        }
    }

    @Test
    void printChecksCustomKeysBeforeWritingAnyLabels() {
        class Key {
            boolean fail;

            @Override
            public int hashCode() {
                if (fail) {
                    throw new IllegalStateException();
                }
                return 1;
            }
        }

        final Key key = new Key();
        final Sheet<Key, Key, String> table = new Sheet<>(List.of(key), List.of(key));
        key.fail = true;
        final StringBuilder output = new StringBuilder();
        assertThrows(IllegalStateException.class, () -> table.println(output));
        assertEquals(0, output.length());
        assertThrows(IllegalStateException.class, () -> table.println(List.of(), table.columnKeySet(), output));
        assertEquals(0, output.length());
    }

    @Test
    void sparseSelectionDetectsADuplicateAtTheEndOfALargeAxis() {
        final Sheet<Integer, String, Integer> table = new Sheet<>(IntStream.range(0, 4096).boxed().toList(), List.of("a", "b"));
        final List<Integer> selection = new ArrayList<>(IntStream.range(4080, 4096).boxed().toList());
        table.set(4095, "a", 2);
        table.set(4095, "b", 1);
        table.sortColumnsByRowValues(selection, (a, b) -> Integer.compare((int) a[15], (int) b[15]));
        assertEquals(List.of("b", "a"), new ArrayList<>(table.columnKeySet()));
        selection.add(4095);
        assertThrows(IllegalArgumentException.class, () -> table.sortColumnsByRowValues(selection, (a, b) -> 0));
    }
}
