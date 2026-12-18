package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.AbstractCollection;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.NoCachingNoUpdating.DisposableObjArray;
import com.landawn.abacus.util.function.IntObjFunction;
import com.landawn.abacus.util.stream.ObjIteratorEx;

@Tag("unit")
class SheetStorageTest {
    private static Sheet<Integer, Integer, Integer> sparse() {
        final Sheet<Integer, Integer, Integer> sheet = new Sheet<>(List.of(3, 1, 2), List.of(6, 4, 5));
        sheet.set(1, 4, 10);
        sheet.set(2, 4, 20);
        return sheet;
    }

    // Inspect the representation to catch accidental dense allocation on small, safe test fixtures.
    private static long allocatedColumns(final Sheet<?, ?, ?> sheet) throws ReflectiveOperationException {
        final Field field = Sheet.class.getDeclaredField("_columnList");
        field.setAccessible(true);
        final List<?> columns = (List<?>) field.get(sheet);
        if (columns == null) {
            return 0;
        }
        assertEquals(sheet.columnCount(), columns.size());
        return columns.stream().filter(Objects::nonNull).count();
    }

    @Test
    void wrappedRepeatRunsCanFillAndClearEitherAxis() throws Exception {
        final List<Integer> keys = List.of(0, 1, 2);
        final Collection<Integer> blanks = ImmutableCollection.wrap(Collections.nCopies(3, null));
        final Collection<Integer> sevens = ImmutableCollection.wrap(Collections.nCopies(3, 7));
        final Sheet<Integer, Integer, Integer> sheet = Sheet.rows(keys, keys, List.of(blanks, sevens, blanks));
        assertEquals(3, sheet.nonNullValueCount());
        sheet.setRow(1, blanks);
        sheet.trimToSize();
        assertEquals(0, allocatedColumns(sheet));

        sheet.setRow(2, sevens);
        sheet.addRow(1, 3, sevens);
        sheet.setAt(1, 1, 42);
        assertEquals(List.of(7, 42, 7), sheet.rowValues(3));
        assertEquals(List.of(7, 7, 7), sheet.rowValues(2));
        sheet.removeRow(3);
        sheet.setColumn(2, blanks);
        sheet.setColumn(1, sevens);
        sheet.addColumn(0, 3, blanks);
        sheet.addColumn(2, 4, sevens);
        assertEquals(3, allocatedColumns(sheet));
        assertEquals(Arrays.asList(null, null, 7, 7, null), sheet.rowValues(0));
        assertEquals(Arrays.asList(null, 7, 7, 7, null), sheet.rowValues(2));
        assertEquals(0, allocatedColumns(Sheet.columns(keys, keys, Collections.nCopies(3, blanks))));
    }

    @Test
    void transposeAndSortSkipBlankSelectionsInPopulatedColumns() throws Exception {
        final List<Integer> keys = List.of(0, 1, 2, 3);
        final Sheet<Integer, Integer, Integer> sheet = new Sheet<>(keys, keys);
        sheet.setRow(0, List.of(1, 2, 3, 4));
        sheet.set(2, 3, 5);
        sheet.set(3, 1, 7);
        final Sheet<Integer, Integer, Integer> transposed = sheet.transposed();
        assertEquals(3, allocatedColumns(transposed));
        assertEquals(Arrays.asList(null, null, null, 5), transposed.columnValues(2));
        assertEquals(sheet, transposed.transposed());
        sheet.sortColumnsByRowValues(List.of(1), (a, b) -> {
            throw new AssertionError("No comparator calls for blank selections");
        });
        sheet.sortColumnsByRowValues(List.of(1, 3, 2), (a, b) -> {
            assertNull(a[0]);
            assertNull(b[0]);
            return Arrays.compare(a, b, Comparator.nullsLast((x, y) -> Integer.compare((Integer) x, (Integer) y)));
        });
        assertEquals(List.of(1, 3, 0, 2), new ArrayList<>(sheet.columnKeySet()));
        assertEquals(List.of(2, 4, 1, 3), sheet.rowValues(0));
    }

    private static final class FailingKey {
        private final IllegalStateException failure = new IllegalStateException("key unavailable");
        private boolean fail;

        @Override
        public int hashCode() {
            if (fail) {
                throw failure;
            }
            return 17;
        }

        @Override
        public boolean equals(final Object other) {
            return other instanceof FailingKey;
        }

        // Key validation succeeds. Publishing this key after the last cell has been
        // read then fails, so the test is independent of the map's initial capacity.
        List<Integer> values() {
            return new AbstractList<>() {
                @Override
                public Integer get(final int index) {
                    fail = index == 1;
                    return index + 7;
                }

                @Override
                public int size() {
                    return 2;
                }
            };
        }
    }

    @Test
    void aRejectedRowKeyCannotLeaveUnindexedCells() throws Exception {
        for (final boolean append : new boolean[] { true, false }) {
            final Sheet<Object, String, Integer> sheet = new Sheet<>(List.of("first", "last"), List.of("a", "b"));
            sheet.set("last", "a", 4);
            final List<Integer> values = sheet.columnValues("a");
            final Iterator<Object> keys = sheet.rowKeySet().iterator();
            final FailingKey rejected = new FailingKey();

            assertSame(rejected.failure, assertThrows(IllegalStateException.class, () -> {
                if (append) {
                    sheet.addRow(rejected, rejected.values());
                } else {
                    sheet.addRow(1, rejected, rejected.values());
                }
            }));

            assertEquals(2, sheet.rowCount());
            assertEquals(1, sheet.nonNullValueCount());
            assertEquals(1, allocatedColumns(sheet));
            assertEquals(Arrays.asList(null, 4), values);
            assertEquals("first", keys.next());
            assertEquals("last", keys.next());
            sheet.addRow(1, "middle", List.of(1, 2));
            assertEquals(Arrays.asList(null, 1, 4), values);
            assertEquals(List.of(1, 2), sheet.rowValues("middle"));
        }
    }

    @Test
    void aRejectedColumnKeyCannotChangeTheOrderOrInvalidateViews() throws Exception {
        for (final int position : new int[] { 0, 1, 2 }) {
            final Sheet<String, Object, Integer> sheet = new Sheet<>(List.of("a", "b"), List.of("first", "last"));
            sheet.set("a", "last", 9);
            final Iterator<Object> keys = sheet.columnKeySet().iterator();
            final FailingKey rejected = new FailingKey();

            assertSame(rejected.failure, assertThrows(IllegalStateException.class, () -> sheet.addColumn(position, rejected, rejected.values())));
            assertEquals(2, sheet.columnCount());
            assertEquals(1, allocatedColumns(sheet));
            assertEquals("first", keys.next());
            assertEquals("last", keys.next());
            sheet.addColumn(position, "ok", List.of(1, 2));
            assertEquals(9, sheet.get("a", "last"));
            assertEquals(List.of(1, 2), sheet.columnValues("ok"));
        }
    }

    @Test
    void anUnreadableRowDoesNotLeaveBlankColumnsAllocated() throws Exception {
        final IllegalStateException failure = new IllegalStateException("cell unavailable");
        final List<Integer> broken = new AbstractList<>() {
            @Override
            public Integer get(final int index) {
                if (index == 2) {
                    throw failure;
                }
                return index;
            }

            @Override
            public int size() {
                return 3;
            }
        };

        for (final boolean blank : new boolean[] { true, false }) {
            final Sheet<Integer, Integer, Integer> sheet = sparse();
            if (blank) {
                sheet.clear();
            }
            final long stored = allocatedColumns(sheet);
            final Sheet<Integer, Integer, Integer> original = sheet.copy();
            assertSame(failure, assertThrows(IllegalStateException.class, () -> sheet.addRow(7, broken)));
            assertEquals(original, sheet);
            assertEquals(stored, allocatedColumns(sheet));
        }
    }

    @Test
    void largeShiftsAndSortsPreserveTheAssociationOfKeysAndValues() {
        final FailingKey existing = new FailingKey();
        final Sheet<Object, Object, Integer> sheet = Sheet.rows(List.of("a", existing, "c"), List.of("x", existing, "z"),
                new Integer[][] { { 3, 1, 2 }, { 6, 4, 5 }, { 9, 7, 8 } });
        existing.fail = true;
        sheet.addRow(1, "b", List.of(12, 10, 11));
        sheet.addColumn(1, "y", List.of(13, 14, 15, 16));
        sheet.removeRow("b");
        sheet.removeColumn("y");
        sheet.moveRow("a", 2);
        sheet.moveColumn("x", 2);
        sheet.sortRowsByColumnValues("x", Integer::compareTo);
        sheet.sortColumnsByRowValues("a", Comparator.reverseOrder());
        existing.fail = false;

        assertEquals(List.of("a", existing, "c"), new ArrayList<>(sheet.rowKeySet()));
        assertEquals(List.of("x", "z", existing), new ArrayList<>(sheet.columnKeySet()));
        assertEquals(4, sheet.getAt(1, 2));
        assertEquals(4, sheet.get(existing, existing));
        assertEquals(List.of(6, 5, 4), sheet.rowValues(existing));
        assertEquals(List.of(1, 4, 7), sheet.columnValues(existing));
    }

    @Test
    void swapsShiftsAndSortsPreservePositionsAcrossIndexSizes() {
        final List<Integer> keys = IntStream.range(0, 257).boxed().toList();
        final Sheet<Integer, String, Integer> sheet = new Sheet<>(keys, List.of("id"));
        sheet.setColumn("id", keys);
        final List<Integer> expected = new ArrayList<>(keys);
        final List<Integer> values = sheet.columnValues("id");

        sheet.swapRows(1, 256);
        Collections.swap(expected, 1, 256);
        sheet.swapRows(127, 128);
        Collections.swap(expected, 127, 128);
        assertEquals(expected, values);

        sheet.sortByRowKey(Comparator.reverseOrder());
        expected.sort(Comparator.reverseOrder());
        sheet.moveRow(256, 128);
        expected.add(128, expected.remove(0));
        sheet.addRow(127, 300, List.of(300));
        expected.add(127, 300);
        sheet.removeRow(0);
        expected.remove(Integer.valueOf(0));
        sheet.trimToSize();
        sheet.addRow(301, List.of(301));
        expected.add(301);
        assertEquals(expected, values);
        assertEquals(expected, new ArrayList<>(sheet.rowKeySet()));
        for (final Integer key : expected) {
            assertEquals(key, sheet.get(key, "id"));
        }

        final Sheet<Integer, String, Integer> copy = sheet.copy();
        sheet.sortRowsByColumnValues("id", Integer::compareTo);
        expected.sort(Integer::compareTo);
        assertEquals(expected, values);
        assertNotEquals(copy, sheet);
        copy.sortByRowKey();
        assertEquals(copy, sheet);
        assertEquals(copy.hashCode(), sheet.hashCode());
    }

    @Test
    void aFailedLookupOfTheStoredKeyLeavesEqualAliasesAndOrderIntact() {
        final FailingKey original = new FailingKey();
        final FailingKey alias = new FailingKey();
        final Sheet<Object, Object, Integer> sheet = new Sheet<>(List.of(original, "b"), List.of("x", original));
        sheet.set(original, original, 9);
        final Iterator<Object> rows = sheet.rowKeySet().iterator();
        final Iterator<Object> columns = sheet.columnKeySet().iterator();

        // Lookup by the caller's equal key succeeds, but removing the original
        // from the index fails. Never publish a rename or removal first.
        original.fail = true;
        assertSame(original.failure, assertThrows(IllegalStateException.class, () -> sheet.renameRow(alias, "new")));
        assertSame(original.failure, assertThrows(IllegalStateException.class, () -> sheet.removeColumn(alias)));
        original.fail = false;
        assertEquals(9, sheet.get(alias, alias));
        assertSame(original, rows.next());
        assertEquals("x", columns.next());
        assertSame(original, columns.next());
        assertFalse(sheet.containsRow("new"));
    }

    private static <E> Collection<E> reportingTwo(final List<E> values) {
        return new AbstractCollection<>() {
            @Override
            public Iterator<E> iterator() {
                return values.iterator();
            }

            @Override
            public int size() {
                return 2;
            }
        };
    }

    @Test
    void aMismatchedIteratorDoesNotTruncateOrPadSheetRows() throws Exception {
        final List<Integer> keys = List.of(1, 2);
        for (final int count : new int[] { 1, 3 }) {
            final Sheet<Integer, Integer, Integer> sheet = new Sheet<>(keys, keys);
            final Collection<Integer> row = reportingTwo(Collections.nCopies(count, 7));
            assertThrows(IllegalArgumentException.class, () -> sheet.addRow(3, row));
            assertThrows(IllegalArgumentException.class, () -> sheet.addRow(1, 3, row));
            assertEquals(2, sheet.rowCount());
            assertEquals(0, allocatedColumns(sheet));
            assertThrows(IllegalArgumentException.class, () -> Sheet.rows(keys, keys, List.of(keys, row)));
            assertThrows(IllegalArgumentException.class, () -> Sheet.columns(keys, keys, List.of(keys, row)));

            final Collection<List<Integer>> lines = reportingTwo(Collections.nCopies(count, Collections.nCopies(2, (Integer) null)));
            assertThrows(IllegalArgumentException.class, () -> Sheet.rows(keys, keys, lines));
            assertThrows(IllegalArgumentException.class, () -> Sheet.columns(keys, keys, lines));
        }
    }

    @Test
    void aRejectedColumnLeavesAnUntouchedBlankSheetSparse() throws ReflectiveOperationException {
        final Sheet<String, Object, Integer> sheet = new Sheet<>(List.of("r", "s"), List.of("a", "b"));
        final FailingKey rejected = new FailingKey();
        assertSame(rejected.failure, assertThrows(IllegalStateException.class, () -> sheet.addColumn(rejected, rejected.values())));
        final Field field = Sheet.class.getDeclaredField("_columnList");
        field.setAccessible(true);
        assertNull(field.get(sheet));
        assertEquals(2, sheet.columnCount());

        sheet.addColumn(1, "new", List.of(1, 2));
        assertEquals(1, allocatedColumns(sheet));
        assertEquals(2, sheet.get("s", "new"));
    }

    @Test
    void aFailedLookupDuringAShortShiftPreservesValuesAndPositions() {
        final FailingKey original = new FailingKey();
        final List<Object> keys = List.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, original);
        final Sheet<Object, String, Integer> sheet = new Sheet<>(keys, List.of("x"));
        final List<Integer> values = IntStream.range(0, keys.size()).boxed().toList();
        sheet.setColumn("x", values);
        final Iterator<Object> iter = sheet.rowKeySet().iterator();

        original.fail = true;
        assertSame(original.failure, assertThrows(IllegalStateException.class, () -> sheet.addRow(10, 42, List.of(99))));
        assertSame(original.failure, assertThrows(IllegalStateException.class, () -> sheet.moveRow(9, 11)));
        assertSame(original.failure, assertThrows(IllegalStateException.class, () -> sheet.removeRow(10)));
        assertSame(original.failure, assertThrows(IllegalStateException.class, () -> sheet.swapRows(0, new FailingKey())));
        original.fail = false;
        assertEquals(0, iter.next());
        assertEquals(keys, new ArrayList<>(sheet.rowKeySet()));
        assertEquals(values, sheet.columnValues("x"));
        for (final Integer value : values) {
            assertEquals(value, sheet.get(keys.get(value), "x"));
        }
    }

    @Test
    void sortRejectsASelectionOfTheWrongLengthBeforeInvokingTheComparator() {
        final List<Integer> keys = List.of(1, 2, 3);
        final Sheet<Integer, Integer, Integer> sheet = new Sheet<>(keys, keys);
        sheet.set(1, 1, 42);
        final Comparator<Object[]> unexpected = (left, right) -> {
            throw new AssertionError("invalid selection reached comparator");
        };

        for (final List<Integer> values : List.of(List.of(1), keys)) {
            assertThrows(IllegalArgumentException.class, () -> sheet.sortRowsByColumnValues(reportingTwo(values), unexpected));
            assertThrows(IllegalArgumentException.class, () -> sheet.sortColumnsByRowValues(reportingTwo(values), unexpected));
        }
        assertEquals(42, sheet.get(1, 1));
    }

    @Test
    void allocateOnlyWrittenColumnsAndReleaseClearedCells() throws Exception {
        final Sheet<Integer, Integer, Integer> sheet = sparse();
        assertEquals(1, allocatedColumns(sheet));
        assertNull(sheet.setAt(2, 0, null));
        sheet.updateRow(3, old -> old);
        sheet.updateColumn(6, old -> old);
        sheet.replaceIf((r, c) -> c == 2, null);
        sheet.updateAll(old -> old);
        assertEquals(1, allocatedColumns(sheet));
        assertEquals(1, allocatedColumns(sheet.copy()));
        assertEquals(1, allocatedColumns(sheet.clone()));
        assertEquals(2, allocatedColumns(sheet.transposed()));
        assertEquals(0, allocatedColumns(sheet.copy(List.of(3), List.of(6, 4))));
        assertEquals(0, allocatedColumns(sheet.merge(sheet, (a, b) -> null)));
        sheet.setRow(3, Arrays.asList(1, null, null));
        assertEquals(2, allocatedColumns(sheet));
        sheet.remove(3, 6);
        sheet.trimToSize();
        assertEquals(1, allocatedColumns(sheet));
        sheet.setColumn(4, Collections.nCopies(3, null));
        assertEquals(0, allocatedColumns(sheet));
        sheet.set(3, 5, 1);
        sheet.clear();
        assertEquals(0, allocatedColumns(sheet));
        assertEquals(List.of(3, 1, 2), new ArrayList<>(sheet.rowKeySet()));
    }

    @Test
    void factoriesShareTheSameLogicalShapeIncludingEmptyColumns() throws Exception {
        final Sheet<Integer, Integer, Integer> s = sparse();
        final List<Integer> rows = new ArrayList<>(s.rowKeySet());
        final List<Integer> columns = new ArrayList<>(s.columnKeySet());
        final Integer[][] matrix = s.toArray(Integer.class);
        final Integer[][] byColumn = s.toTransposedArray(Integer.class);
        final List<List<Integer>> byRow = Arrays.stream(matrix).map(Arrays::asList).toList();
        final List<List<Integer>> byCol = Arrays.stream(byColumn).map(Arrays::asList).toList();
        for (final var copy : List.of(Sheet.rows(rows, columns, matrix), Sheet.rows(rows, columns, byRow), Sheet.columns(rows, columns, byColumn),
                Sheet.columns(rows, columns, byCol))) {
            assertEquals(s, copy);
            assertEquals(1, allocatedColumns(copy));
            assertArrayEquals(matrix, copy.toArray());
            assertArrayEquals(byColumn, copy.toTransposedArray());
            assertEquals(byRow.get(1), copy.toDataset().getRow(1));
            assertEquals(byCol.get(0), copy.toTransposedDataset().getRow(0));
            copy.set(2, 5, 42);
            assertNull(s.get(2, 5));
            assertNotEquals(s, copy);
        }
        final List<List<Integer>> empty = Collections.nCopies(3, Collections.nCopies(3, null));
        assertEquals(0, allocatedColumns(Sheet.rows(rows, columns, empty)));
        assertEquals(0, allocatedColumns(Sheet.columns(rows, columns, empty)));
        assertThrows(IllegalArgumentException.class, () -> Sheet.columns(rows, columns, new Integer[3][2]));
    }

    @Test
    void equalityAndHashIgnoreWhichEmptyColumnsHaveStorage() {
        final var a = sparse();
        final var b = sparse();
        b.set(2, 6, 4);
        b.remove(2, 6);
        assertEquals(a, b);
        assertEquals(b, a);
        assertEquals(a.hashCode(), b.hashCode());
        assertEquals(a.toString(), b.toString());
        final List<List<Integer>> values = List.of(a.columnValues(6), a.columnValues(4), a.columnValues(5));
        final int expected = 31 * (31 * (31 + List.of(3, 1, 2).hashCode()) + List.of(6, 4, 5).hashCode()) + values.hashCode();
        assertEquals(expected, a.hashCode());
        b.set(3, 5, 0);
        assertNotEquals(a, b);
        assertNotEquals(b, a);
        b.clear();
        a.updateAll(x -> null);
        assertEquals(a, b);
        assertEquals(b.hashCode(), a.hashCode());
        assertEquals(b.toString(), a.toString());
    }

    @Test
    void viewsTrackRemovedStorageAndFirstSubsequentWrite() {
        final var sheet = sparse();
        final var row = sheet.rowValues(1);
        final var column = sheet.columnValues(4);
        final var blank = sheet.columnValues(6);
        final Iterator<Sheet.Cell<Integer, Integer, Integer>> cells = sheet.columnCells(1, 2).first().get().iterator();
        assertNull(cells.next().value());
        assertEquals(0, row.indexOf(null));
        assertEquals(2, row.lastIndexOf(null));
        assertEquals(1, row.lastIndexOf(10));
        assertEquals(-1, row.lastIndexOf(100));
        assertEquals(0, blank.indexOf(null));
        assertEquals(2, blank.lastIndexOf(null));
        assertEquals(-1, blank.indexOf(1));
        assertEquals(-1, blank.lastIndexOf(1));

        sheet.clear();
        assertEquals(2, row.lastIndexOf(null));
        assertEquals(-1, row.lastIndexOf(10));
        assertTrue(column.contains(null));
        assertFalse(column.contains(10));
        final Integer[] out = { 7, 7, 7, 7, 7 };
        assertSame(out, column.toArray(out));
        assertArrayEquals(new Integer[] { null, null, null, null, 7 }, out);
        sheet.setColumn(4, Arrays.asList(null, 11, 12));
        assertEquals(11, cells.next().value());
        sheet.setColumn(4, null);
        assertNull(cells.next().value());
        sheet.set(2, 4, 99);
        assertArrayEquals(new Integer[] { null, null, 99 }, column.toArray(new Integer[0]));
        assertEquals(3, blank.toArray().length);
        sheet.removeColumn(6);
        assertThrows(IllegalArgumentException.class, blank::size);
        assertThrows(IllegalArgumentException.class, () -> blank.indexOf(null));
        assertThrows(IndexOutOfBoundsException.class, () -> blank.get(-1));
    }

    @Test
    void sortAndMoveKeepEmptyColumnsAligned() {
        final var sheet = sparse();
        sheet.sortColumnsByRowValues(1, Comparator.nullsLast(Comparator.naturalOrder()));
        assertEquals(List.of(4, 6, 5), new ArrayList<>(sheet.columnKeySet()));
        sheet.sortRowsByColumnValues(List.of(5, 4), Comparator.comparing(arr -> (Integer) arr[1], Comparator.nullsLast(Comparator.reverseOrder())));
        assertEquals(List.of(2, 1, 3), new ArrayList<>(sheet.rowKeySet()));
        sheet.moveRow(1, 2);
        sheet.swapRows(2, 3);
        sheet.moveColumn(6, 0);
        sheet.swapColumns(5, 4);
        assertEquals(Arrays.asList(null, 20, 10), sheet.columnValues(4));
        assertEquals(Arrays.asList(null, null, 20), sheet.rowValues(2));
        sheet.addRow(1, 0, Arrays.asList(1, null, 2));
        sheet.removeColumn(5);
        assertEquals(Arrays.asList(null, 1, null, null), sheet.columnValues(6));
        assertEquals(Arrays.asList(null, 2, 20, 10), sheet.columnValues(4));
        sheet.removeRow(0);
        sheet.trimToSize();
        assertEquals(2, sheet.nonNullValueCount());
    }

    @Test
    void sparseSelectionsKeepRequestedPositionsAndTiesAndLeaveDataIntactOnFailure() throws Exception {
        final List<Integer> keys = IntStream.range(0, 12).boxed().toList();
        final Sheet<Integer, Integer, Integer> sheet = new Sheet<>(keys, keys);
        for (int i = 0; i < keys.size(); i++) {
            sheet.set(i, 7, i % 3);
        }
        sheet.set(3, 4, 10);
        final var original = sheet.copy();
        final List<Integer> reversed = keys.reversed();
        final IllegalStateException failure = new IllegalStateException();
        assertSame(failure, assertThrows(IllegalStateException.class, () -> sheet.sortRowsByColumnValues(reversed, (a, b) -> {
            throw failure;
        })));
        assertEquals(original, sheet);
        final ArrayList<Integer> duplicates = new ArrayList<>(keys);
        duplicates.add(11);
        assertThrows(IllegalArgumentException.class, () -> sheet.sortRowsByColumnValues(duplicates, (a, b) -> 0));
        assertThrows(IllegalArgumentException.class, () -> sheet.sortColumnsByRowValues(duplicates, (a, b) -> 0));
        assertEquals(original, sheet);
        sheet.sortRowsByColumnValues(reversed, (a, b) -> {
            assertEquals(12, a.length);
            assertNull(a[11]);
            assertNull(b[0]);
            return Integer.compare((Integer) a[4], (Integer) b[4]);
        });
        assertEquals(List.of(0, 3, 6, 9, 1, 4, 7, 10, 2, 5, 8, 11), new ArrayList<>(sheet.rowKeySet()));
        assertEquals(10, sheet.getAt(1, 4));
        sheet.sortColumnsByRowValues(reversed, Comparator.comparing(a -> (Integer) a[8], Comparator.nullsLast(Comparator.reverseOrder())));
        assertEquals(List.of(4, 7, 0, 1, 2, 3, 5, 6, 8, 9, 10, 11), new ArrayList<>(sheet.columnKeySet()));
        assertEquals(10, sheet.getAt(1, 0));
        assertEquals(2, allocatedColumns(sheet));
        sheet.sortByRowKey(Comparator.reverseOrder());
        sheet.sortByColumnKey();
        assertEquals(10, sheet.getAt(8, 4));
        sheet.sortByRowKey();
        assertEquals(original, sheet);
    }

    @Test
    void copyingFormerlyPopulatedBlankCellsDoesNotExpandTheDestination() throws Exception {
        final var sheet = sparse();
        final Sheet<Integer, Integer, Integer> source = new Sheet<>(List.of(1, 2), List.of(6, 5));
        source.set(1, 6, 3);
        source.remove(1, 6);
        sheet.putAll(source);
        assertEquals(1, allocatedColumns(sheet));
        sheet.remove(1, 4);
        sheet.remove(2, 4);
        final var column = sheet.columnValues(4);
        sheet.freeze();
        sheet.trimToSize();
        assertEquals(0, allocatedColumns(sheet));
        assertEquals(Collections.nCopies(3, null), column);
    }

    @Test
    void longMovesShiftStoredCellsAndKeysTogether() {
        final List<Integer> keys = IntStream.range(0, 50).boxed().toList();
        final Sheet<Integer, Integer, Integer> sheet = new Sheet<>(keys, keys);
        sheet.set(3, 48, 9);
        sheet.set(33, 10, 7);
        sheet.moveRow(3, 47);
        sheet.moveColumn(48, 0);
        assertEquals(9, sheet.getAt(47, 0));
        assertEquals(7, sheet.getAt(32, 11));
        sheet.moveRow(3, 3);
        sheet.moveColumn(48, 48);
        assertArrayEquals(keys.toArray(Integer[]::new), sheet.rowKeySet().toArray(new Integer[0]));
        assertEquals(7, sheet.getAt(33, 10));
        assertEquals(9, sheet.getAt(3, 48));
        final Iterator<Integer> iterator = sheet.rowKeySet().iterator();
        iterator.forEachRemaining(ignored -> {
        });
        assertThrows(NoSuchElementException.class, iterator::next);
    }

    @Test
    void putAllClearsJustTheSelectedRowsInAnEmptySourceColumn() {
        final var target = sparse();
        final var source = new Sheet<Integer, Integer, Integer>(List.of(2, 3), List.of(4, 6));
        source.set(3, 6, 15);
        target.putAll(source);
        assertEquals(Arrays.asList(null, 10, null), target.columnValues(4));
        assertEquals(Arrays.asList(15, null, null), target.columnValues(6));
        source.clear();
        target.putAll(source);
        assertEquals(1, target.nonNullValueCount());
        assertEquals(10, target.get(1, 4));
        target.putAll(new Sheet<>(List.of(1, 2, 3), List.of(4)));
        assertEquals(0, target.nonNullValueCount());
        assertFalse(target.containsValueAt(1, 99, null));
        assertTrue(target.containsValueAt(1, 4, null));
        assertTrue(target.containsValue(null));
        assertFalse(target.containsValue(15));
    }

    @Test
    void nonNullActionsSeeLaterWritesAfterClearAndWholeColumnReplacement() {
        for (final boolean rowOrder : List.of(false, true)) {
            final var sheet = sparse();
            final List<Integer> seen = new ArrayList<>();
            final Throwables.TriConsumer<Integer, Integer, Integer, RuntimeException> visit = (r, c, value) -> {
                seen.add(value);
                if (value == 10) {
                    sheet.clear();
                    sheet.setColumn(4, Arrays.asList(null, null, 21));
                    sheet.set(2, 5, 22);
                }
            };
            if (rowOrder) {
                sheet.forEachNonNullRowMajor(visit);
            } else {
                sheet.forEachNonNullColumnMajor(visit);
            }
            assertEquals(List.of(10, 21, 22), seen);
        }
    }

    @Test
    void aSparseRowTraversalSeesNewlyAllocatedColumnsWithoutRevisitingEarlierOnes() {
        final List<Integer> keys = IntStream.range(0, 130).boxed().toList();
        final Sheet<Integer, Integer, Integer> sheet = new Sheet<>(List.of(0, 1, 2, 3), keys);
        sheet.set(0, 65, 1);
        sheet.set(1, 65, 10);
        final List<Integer> seen = new ArrayList<>();
        sheet.forEachNonNullRowMajor((row, column, value) -> {
            seen.add(value);
            switch (value) {
                case 1 -> {
                    sheet.set(0, 1, -1);
                    sheet.set(0, 129, 2);
                }
                case 2 -> sheet.setColumn(0, Arrays.asList(null, 3, null, null));
                case 3 -> {
                    sheet.clear();
                    sheet.putAll(Sheet.rows(List.of(1, 2), List.of(127), new Integer[][] { { 4 }, { 5 } }));
                }
                case 5 -> {
                    sheet.set(3, 96, 6);
                    sheet.set(3, 128, 7);
                }
                case 6 -> sheet.clear();
                default -> {
                }
            }
        });
        assertEquals(List.of(1, 2, 3, 4, 5, 6), seen);
        assertEquals(0, sheet.nonNullValueCount());
    }

    @Test
    void conditionalWritesRunForEveryPositionAndPreserveVisitedChangesOnFailure() {
        final var sheet = sparse();
        sheet.clear();
        final AtomicInteger calls = new AtomicInteger();
        sheet.replaceIf(value -> calls.getAndIncrement() % 3 == 1, 8);
        assertEquals(9, calls.get());
        assertEquals(List.of(8, 8, 8), sheet.rowValues(1));
        sheet.replaceIf((r, c, v) -> r == 1 && c != 4, null);
        final IllegalStateException failure = new IllegalStateException();
        assertSame(failure, assertThrows(IllegalStateException.class, () -> sheet.updateAll((row, column, value) -> {
            if (column == 4) {
                throw failure;
            }
            return row;
        })));
        assertEquals(List.of(3, 1, 2), sheet.columnValues(6));
        assertEquals(Arrays.asList(null, 8, null), sheet.columnValues(4));
        assertEquals(Collections.nCopies(3, null), sheet.columnValues(5));
    }

    @Test
    void nestedAndMappedStreamsReadEveryPositionAgainAfterClear() {
        final var sheet = sparse();
        final var rows = sheet.rows((i, values) -> values.get(1)).iterator();
        final var columns = sheet.columns((i, values) -> values.get(2)).iterator();
        final var values = sheet.columnStreams(1, 2).first().get().iterator();
        final var cells = sheet.rowCells(2, 3).first().get().iterator();
        assertNull(rows.next().right());
        assertEquals(10, rows.next().right());
        assertNull(columns.next().right());
        assertEquals(20, columns.next().right());
        assertNull(values.next());
        assertNull(cells.next().value());
        sheet.clear();
        assertNull(rows.next().right());
        assertNull(columns.next().right());
        assertNull(values.next());
        sheet.set(2, 4, 60);
        assertEquals(60, values.next());
        assertEquals(60, cells.next().value());
    }

    @Test
    void mapperSkipAndRetryRespectCallbackProgress() {
        final var sheet = sparse();
        final List<Integer> visited = new ArrayList<>();
        final var rows = sheet.rows((i, row) -> {
            visited.add(i);
            if (i == 1) {
                throw new IllegalStateException();
            }
            return row.get(1);
        }).iterator();
        assertNull(rows.next().right());
        assertThrows(IllegalStateException.class, rows::next);
        assertEquals(20, rows.next().right());
        assertEquals(List.of(0, 1, 2), visited);
        assertThrows(NoSuchElementException.class, rows::next);
        visited.clear();
        final var last = sheet.columns((i, column) -> {
            visited.add(i);
            return column.get(2);
        }).skip(2).first().get();
        assertEquals(5, last.left());
        assertNull(last.right());
        assertEquals(List.of(0, 1, 2), visited);
    }

    @Test
    void aMapperCannotReplaceItsActiveBufferByReadingTheNextPosition() {
        final var sheet = sparse();
        for (final boolean byRow : List.of(true, false)) {
            final AtomicReference<ObjIterator<?>> current = new AtomicReference<>();
            final IntObjFunction<DisposableObjArray, Integer> mapper = (i, values) -> {
                final int position = byRow ? 1 : 2;
                final Integer value = (Integer) values.get(position);
                if (i == 0) {
                    assertThrows(IllegalStateException.class, current.get()::next);
                    assertThrows(IllegalStateException.class, current.get()::count);
                    assertSame(value, values.get(position));
                } else if (i == 1) {
                    current.get().toList();
                }
                return value;
            };
            final var cursor = (byRow ? sheet.rows(mapper) : sheet.columns(mapper)).iterator();
            current.set(cursor);
            assertNull(cursor.next().right());
            assertThrows(IllegalStateException.class, cursor::toArray);
            assertEquals(byRow ? 20 : null, cursor.next().right());
            assertFalse(cursor.hasNext());
        }
    }

    @Test
    void largeCoordinatesRemainAddressableBeyondIntegerMaxValue() {
        final int size = 46_341;
        final long total = (long) size * size;
        final List<Integer> keys = IntStream.range(0, size).boxed().toList();
        final Sheet<Integer, Integer, Integer> sheet = new Sheet<>(keys, keys);
        assertEquals(total, sheet.columnMajorCells().count());
        assertEquals(total, sheet.rowMajorPoints().count());
        assertEquals(total, sheet.columnMajorStream().count());
        for (final var stream : List.of(sheet.rowMajorStream(), sheet.columnMajorStream())) {
            final ObjIteratorEx<Integer> cursor = (ObjIteratorEx<Integer>) stream.iterator();
            assertThrows(ArithmeticException.class, cursor::toList);
            assertThrows(ArithmeticException.class, cursor::toArray);
            cursor.advance(total - 1);
            assertNull(cursor.next());
            assertFalse(cursor.hasNext());
            assertEquals(0, cursor.count());
            assertThrows(NoSuchElementException.class, cursor::next);
        }
        final ObjIteratorEx<Sheet.Point> points = (ObjIteratorEx<Sheet.Point>) sheet.columnMajorPoints().iterator();
        points.advance(Integer.MAX_VALUE);
        assertEquals(Sheet.Point.of(Integer.MAX_VALUE % size, Integer.MAX_VALUE / size), points.next());
        points.advance(Long.MAX_VALUE);
        assertFalse(points.hasNext());
    }
}
