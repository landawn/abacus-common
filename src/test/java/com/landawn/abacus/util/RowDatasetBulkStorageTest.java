package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class RowDatasetBulkStorageTest {
    @Test
    void movesPreserveNameIndexesAndColumnViewsAcrossTheIntegerCacheBoundary() {
        final int width = 256;
        final ArrayList<String> names = new ArrayList<>(IntStream.range(0, width).mapToObj(i -> "c" + i).toList());
        final Dataset table = N.newEmptyDataset(names);
        table.addRow(names.toArray());
        final List<String> live = table.columnNames();
        final var iterator = live.listIterator();
        assertEquals("c0", iterator.next());
        assertThrows(UnsupportedOperationException.class, iterator::remove);
        assertThrows(UnsupportedOperationException.class, () -> iterator.set("x"));
        assertThrows(UnsupportedOperationException.class, () -> iterator.add("x"));
        final List<String> retained = table.getColumn("c142");
        final int[] positions = IntStream.range(0, width).toArray();
        final Random random = new Random(145);

        for (int i = 0; i < 80; i++) {
            final int start = random.nextInt(width);
            final int to = (start + 1 + random.nextInt(width - 1)) % width;
            final Iterator<String> beforeMove = live.iterator();
            final String name = names.remove(start);
            names.add(to, name);
            if ((i & 1) == 0) {
                table.moveColumn(name, to);
            } else {
                table.moveColumns(List.of(name), to);
            }
            assertThrows(ConcurrentModificationException.class, beforeMove::next);
            assertEquals(names, live);
            assertArrayEquals(positions, table.getColumnIndexes(live));
            assertArrayEquals(positions, table.getColumnIndexes(names));
        }
        final List<String> group = List.of(names.get(150), names.get(90), names.get(140));
        table.moveColumns(group, 120);
        names.removeAll(group);
        names.addAll(120, group);
        assertEquals(names, live);
        assertEquals(names, table.getRow(0));
        assertArrayEquals(positions, table.getColumnIndexes(names));
        assertEquals(List.of("c142"), retained);
        final String[] dest = new String[width + 2];
        Arrays.fill(dest, "-");
        assertSame(dest, live.toArray(dest));
        assertNull(dest[width]);
        assertEquals("-", dest[width + 1]);
        assertArrayEquals(names.toArray(), live.toArray());
        assertArrayEquals(names.toArray(), live.toArray(new CharSequence[0]));
        final Integer[] incompatible = { 1, 2, 3 };
        assertThrows(ArrayStoreException.class, () -> live.toArray(incompatible));
        assertArrayEquals(new Integer[] { 1, 2, 3 }, incompatible);
        assertThrows(NullPointerException.class, () -> live.toArray((String[]) null));
    }

    @Test
    void appendingAndInsertingArrayBatchesTakeIndependentSnapshots() {
        final Dataset table = N.newEmptyDataset(List.of("a", "b", "c"));
        final Object[][] values = IntStream.range(0, 513).mapToObj(i -> new Object[] { i, null, -i }).toArray(Object[][]::new);
        table.addRows(Arrays.asList(values));
        final Dataset view = table.slice(0, 1);
        table.addRows(1, new ArrayList<>(Arrays.asList(values)));
        assertThrows(ConcurrentModificationException.class, view::size);
        Arrays.fill(values[1], 100);
        assertEquals(1026, table.size());
        for (int i = 0; i < 513; i++) {
            assertEquals(Arrays.asList(i, null, -i), table.getRow(i + 1));
            assertEquals(Arrays.asList(i, null, -i), table.getRow(i == 0 ? 0 : i + 513));
        }

        final Dataset before = table.copy();
        values[512] = new Object[] { 3 };
        assertThrows(IllegalArgumentException.class, () -> table.addRows(1, Arrays.asList(values)));
        assertEquals(before, table);
        table.addRows(List.of(new Integer[] { 0, 1, 2 }, new LinkedList<>(List.of(3, 4, 5)), List.of(6, 7, 8)));
        assertEquals(List.of(3, 4, 5), table.getRow(1027));
        assertEquals(List.of(6, 7, 8), table.getRow(1028));
    }

    @Test
    void duplicateAndUnorderedRemovalPositionsLeaveTheSuffixIntact() {
        final List<Integer> data = IntStream.range(0, 1024).boxed().toList();
        for (final int[] indexes : new int[][] { { 1 }, { 2, 3, 4, 5 }, { 2, 2, 7, 7, 13, 14 }, { 25, 5, 17, 5 }, { 1022, 1023 }, { 0, 1023, 10 } }) {
            final Dataset table = Dataset.columns(List.of("n", "other"), List.of(data, data.reversed()));
            final int[] original = indexes.clone();
            table.removeRowsAt(indexes);
            assertArrayEquals(original, indexes);
            final List<Integer> expected = new ArrayList<>(data);
            expected.removeAll(Arrays.stream(indexes).boxed().toList());
            assertEquals(expected, table.getColumn("n"));
            assertEquals(expected.stream().map(i -> 1023 - i).toList(), table.getColumn("other"));
        }
    }

    @Test
    void largeAppendsMapNamesAndSnapshotSelfAndParentSlices() {
        final int count = 8197;
        final List<Integer> data = IntStream.range(0, count).boxed().toList();
        final Dataset other = Dataset.columns(List.of("a", "b"), List.of(data, data.reversed()));
        final Dataset target = Dataset.rows(List.of("b", "a"), new Object[][] { { "first", "row" } });
        target.append(other);
        assertEquals(data.reversed(), target.getColumn("b").subList(1, count + 1));
        assertEquals(data, target.getColumn("a").subList(1, count + 1));
        other.set(1, 0, 500);
        assertEquals(1, target.<Integer> get(2, 1));

        final Dataset copy = target.copy();
        target.merge(copy, true);
        assertEquals(copy, target.copy(count + 1, target.size()));
        final Dataset slice = target.slice(1, count + 1);
        target.append(slice);
        assertThrows(ConcurrentModificationException.class, slice::size);
        assertEquals(copy.copy(1, count + 1), target.copy(2 * (count + 1), target.size()));
        final int size = target.size();
        target.append(target);
        assertEquals(target.copy(0, size), target.copy(size, 2 * size));
    }

    @Test
    void integerKeyOperationsMatchTheGeneralPathForSlicesAndMixedColumns() {
        final Random random = new Random(987);
        final List<String> key = List.of("key");
        final List<Integer> payload = IntStream.range(0, 4096).boxed().toList();
        for (final int range : new int[] { 1, 11, 241, 4000, Integer.MAX_VALUE }) {
            final List<Object> a = new ArrayList<>();
            final List<Object> b = new ArrayList<>();
            for (int i = 0; i < payload.size(); i++) {
                a.add(random.nextInt(range) - range / 2);
                b.add(i % 3 == 0 ? a.get(i) : random.nextInt(range) - range / 2);
            }
            a.set(0, Integer.MIN_VALUE);
            a.set(1, Integer.MAX_VALUE);
            a.set(2, Integer.MAX_VALUE);
            b.set(0, Integer.MAX_VALUE);
            for (final boolean mixed : List.of(false, true)) {
                if (mixed) {
                    a.set(150, null);
                    a.set(900, 30L);
                    b.set(4000, null);
                    b.set(700, "key");
                }
                final Dataset left = Dataset.columns(List.of("key", "payload"), List.of(a, payload));
                final Dataset right = Dataset.columns(List.of("payload", "key"), List.of(payload, b));
                final Dataset view = left.slice(0, left.size());
                assertEquals(view.groupBy(key), left.groupBy(key));
                assertEquals(view.distinctBy("key"), left.distinctBy("key"));
                assertSame(a.get(1), left.distinctBy("key").get(1, 0));
                assertEquals(view.intersectBy(right, key), left.intersectBy(right, key));
                assertEquals(view.exceptBy(right, key), left.exceptBy(right, key));
                assertEquals(view.intersectAllBy(right, key), left.intersectAllBy(right, key));
                assertEquals(view.exceptAllBy(right, key), left.exceptAllBy(right, key));
                assertEquals(view.semiJoin(right, key), left.semiJoin(right, key));
                assertEquals(view.antiJoin(right, key), left.antiJoin(right, key));
                assertEquals(view.intersectBy(view, key), left.intersectBy(left, key));
                final Dataset expected = view.distinctBy("key");
                left.removeDuplicateRowsBy("key");
                assertEquals(expected, left);
            }
        }
    }

    @Test
    void selectingDistinctKeysPreservesReferencesThroughGapsAndRepeatedTails() {
        final int size = 2048;
        final List<Integer> positions = IntStream.range(0, size).boxed().toList();
        final List<String> names = List.of("k", "pos");
        for (final int limit : new int[] { 1, 2, 32, 33, 34, 128, size }) {
            final List<Long> values = new ArrayList<>();
            for (int i = 0; i < size; i++) {
                values.add(i == 1 || i >= limit ? Long.MIN_VALUE : Long.MIN_VALUE + (i * 0x1_0000_0000L));
            }
            values.set(size - 1, Long.MAX_VALUE);

            final Dataset table = Dataset.columns(names, List.of(values, positions));
            final Dataset view = table.slice(0, size);
            final Dataset expected = view.distinctBy("k");
            final Dataset selected = table.distinctBy("k");
            assertEquals(expected, selected);
            assertEquals(view.groupBy(List.of("k")), table.groupBy(List.of("k")));
            assertSame(values.getFirst(), selected.get(0, 0));
            assertSame(values.getLast(), selected.get(selected.size() - 1, 0));
            assertSame(positions.getLast(), selected.get(selected.size() - 1, 1));
            selected.set(0, 1, -1);
            assertSame(positions.getFirst(), table.get(0, 1));
            table.removeDuplicateRowsBy("k");
            assertEquals(expected, table);
        }

        final Dataset same = Dataset.columns(names, List.of(Collections.nCopies(size, null), positions));
        assertEquals(List.of(0), same.distinctBy("k").getColumn("pos"));
        assertEquals(size, same.distinctBy(names).size());
        same.removeDuplicateRowsBy("k");
        assertEquals(1, same.size());
        assertNull(same.get(0, 0));
    }

    @Test
    void readingACustomHeaderCanChangeKeysDuringSelectionAndJoins() {
        for (int operation = 0; operation < 5; operation++) {
            final Runnable[] callback = new Runnable[1];
            final int read = operation == 0 || operation == 4 ? 1 : 5;
            final List<String> header = new ArrayList<>(List.of("k")) {
                private int calls;

                @Override
                public int size() {
                    if (callback[0] != null && ++calls == read) {
                        final Runnable action = callback[0];
                        callback[0] = null;
                        action.run();
                    }
                    return super.size();
                }
            };
            final List<List<Object>> columns = new ArrayList<>();
            columns.add(new ArrayList<>(IntStream.range(0, 64).boxed().toList()));
            final Dataset left = RowDataset.fromOwnedColumns(header, columns);
            left.getColumnIndex("k");
            final Dataset right = left.copy();
            // Distinct creates its output columns before selecting keys. The set operations
            // can also read the header when emitting a match. A singleton join knows its width.
            callback[0] = operation == 0 ? () -> left.set(0, 0, 1) : () -> left.set(1, 0, "changed");
            final Dataset result = switch (operation) {
                case 0 -> left.distinctBy("k");
                case 1 -> left.intersectBy(right, List.of("k"), true);
                case 2 -> left.intersectAllBy(right, List.of("k"), true);
                case 3 -> left.semiJoin(right, List.of("k"));
                default -> left.innerJoin(right, "k", "k");
            };
            callback[0] = null;
            assertEquals(operation < 3 ? 63 : 64, result.size());
            assertEquals(operation == 0 ? 1 : 0, (int) result.get(0, 0));
            assertEquals(operation == 3 ? "changed" : operation == 4 ? 1 : 2, (Object) result.get(1, 0));
        }
    }

    @Test
    void equalScalarKeysNeedNotBeTheSameObject() {
        final List<String> keys = IntStream.range(0, 1024).mapToObj(i -> new String("same")).toList();
        final List<Long> numbers = IntStream.range(0, 1024).mapToObj(i -> Long.valueOf(120_000L)).toList();
        final List<Double> nans = IntStream.range(0, 1024).mapToObj(i -> Double.longBitsToDouble(0x7ff8000000000001L + i)).toList();
        for (final List<?> input : List.of(keys, numbers, nans)) {
            final Dataset values = N.newDataset("k", input);
            final Dataset first = values.distinctBy("k");
            assertEquals(1, first.size());
            assertSame(input.getFirst(), first.get(0, 0));
            assertSame(input.getFirst(), values.groupBy(List.of("k")).get(0, 0));
            values.removeDuplicateRowsBy("k");
            assertEquals(1, values.size());
            assertSame(input.getFirst(), values.get(0, 0));
        }

        final List<Double> zeros = new ArrayList<>(Collections.nCopies(1024, 0d));
        zeros.set(1022, -0d);
        assertEquals(List.of(0d, -0d), N.newDataset("k", zeros).distinctBy("k").getColumn("k"));
    }

    @Test
    void monotoneIntegerKeysAndLateRepeatsPreserveFirstCells() {
        final List<Integer> ids = IntStream.range(0, 2048).boxed().toList();
        final List<Long> times = ids.stream().map(i -> 1_735_689_600_000_000_000L + i * 1_000_000_000L).toList();
        for (final List<?> input : List.of(ids, ids.reversed(), times, times.reversed())) {
            final Dataset values = Dataset.columns(List.of("k", "id"), List.of(input, ids));
            assertEquals(values, values.distinctBy("k"));
            final Dataset slice = values.slice(0, ids.size());
            values.removeDuplicateRowsBy("k");
            assertEquals(ids.size(), slice.size());
            assertSame(input.getLast(), values.groupBy(List.of("k")).get(ids.size() - 1, 0));

            values.set(ids.size() - 2, 0, input.get(1));
            final Dataset distinct = values.distinctBy("k");
            assertEquals(ids.size() - 1, distinct.size());
            assertEquals(1, (int) distinct.get(1, 1));
            assertSame(input.getLast(), distinct.get(ids.size() - 2, 0));
            values.removeDuplicateRowsBy("k");
            assertEquals(distinct, values);
        }
    }

    @Test
    void userHashingCanChangeCellsAfterAnEarlierRowWasCopied() {
        final List<Integer> positions = IntStream.range(0, 128).boxed().toList();
        final Dataset table = Dataset.columns(List.of("k", "pos"), List.of(positions, positions));
        table.set(127, 0, new Object() {
            @Override
            public int hashCode() {
                table.set(0, 1, -1);
                return -1;
            }
        });

        final Dataset selected = table.distinctBy("k");
        assertSame(positions.getFirst(), selected.get(0, 1));
        assertEquals(-1, (int) table.get(0, 1));
        assertEquals(128, selected.size());
    }

    @Test
    void joinGroupsCanStartWithARunAndContinueAfterGaps() {
        final List<Integer> ids = IntStream.range(0, 16).boxed().toList();
        final List<Integer> keys = List.of(1, 1, 1, 0, 0, 7, 0, 1, 2, 2, 2, 2, 7, 2, 1, 0);
        final Dataset left = N.newDataset("k", List.of(1, 0, 0, 3));
        final Dataset right = Dataset.columns(List.of("k", "id"), List.of(keys, ids));
        final List<Integer> expected = Arrays.asList(0, 1, 2, 7, 14, 3, 4, 6, 15, 3, 4, 6, 15, null, 5, 8, 9, 10, 11, 12, 13);
        assertEquals(expected, left.fullJoin(right, "k", "k").getColumn("id"));
        assertEquals(expected.subList(0, 14), right.rightJoin(left, "k", "k").getColumn("id"));
        final Dataset grouped = left.fullJoin(right, Map.of("k", "k"), "items", Object[].class, ArrayList::new);
        assertEquals(6, grouped.size());
        assertNull(grouped.get(3, 1));
        for (final int row : new int[] { 0, 1, 2, 4, 5 }) {
            final int key = row == 0 ? 1 : row < 3 ? 0 : row == 4 ? 7 : 2;
            final List<Object[]> items = grouped.get(row, 1);
            assertEquals(ids.stream().filter(id -> keys.get(id) == key).toList(), items.stream().map(item -> item[1]).toList());
        }
    }

    @Test
    void largeJoinGroupsKeepMatchOrderForConsecutiveAndInterleavedRows() {
        final int length = 16_394;
        final List<Integer> ids = IntStream.range(0, length).boxed().toList();
        final Dataset left = Dataset.rows(List.of("key", "label"), new Object[][] { { 1, "a" }, { 0, "b" }, { 2, "c" } });
        for (final boolean interleaved : List.of(false, true)) {
            final List<Integer> keys = ids.stream().map(id -> interleaved ? id % 2 : id / (length / 2)).toList();
            final Dataset right = Dataset.columns(List.of("key", "id"), List.of(keys, ids));
            final Dataset joined = left.leftJoin(right, "key", "key");
            assertEquals(length + 1, joined.size());
            assertEquals(List.of("key", "label", "key_2", "id"), joined.columnNames());
            assertEquals(Arrays.asList(2, "c", null, null), joined.getRow(length));
            for (int i = 0; i < length; i++) {
                final int key = i < length / 2 ? 1 : 0;
                final int offset = i % (length / 2);
                final int id = interleaved ? offset * 2 + key : offset + key * (length / 2);
                assertEquals(key, joined.<Integer> get(i, 0));
                assertEquals(key == 1 ? "a" : "b", joined.<String> get(i, 1));
                assertEquals(key, joined.<Integer> get(i, 2));
                assertEquals(id, joined.<Integer> get(i, 3));
            }
            assertEquals(joined, left.fullJoin(right, "key", "key"));
            assertEquals(joined.copy(0, length), left.innerJoin(right, "key", "key"));
            assertEquals(joined, left.leftJoin(right.slice(0, length), "key", "key"));
        }
    }

    @Test
    void expandingColumnsCopiesCompactRunsInOrderAndObservesCellsAtEachMapping() {
        final Dataset table = N.newDataset("id", List.of(0, 1, 2, 3, 4, 5));
        final Multiset<String> runs = new Multiset<>(LinkedHashMap.class);
        runs.add("first", 25_000);
        runs.add(null, 2);
        runs.add("last", 20_000);
        final List<String> buffer = new ArrayList<>();
        final Dataset expanded = table.flatMapColumn("id", "item", "id", (Integer id) -> {
            if (id > 0) {
                table.set(id - 1, 0, -1);
            }
            return switch (id) {
                case 0 -> null;
                case 1 -> Collections.nCopies(20_000, "repeated");
                case 2 -> runs;
                case 3, 4 -> {
                    buffer.clear();
                    buffer.add("item" + id);
                    yield buffer;
                }
                default -> List.of();
            };
        });
        buffer.clear();
        runs.clear();
        assertEquals(65_004, expanded.size());
        assertEquals(Collections.nCopies(20_000, 1), expanded.getColumn("id").subList(0, 20_000));
        assertEquals(Collections.nCopies(45_002, 2), expanded.getColumn("id").subList(20_000, 65_002));
        assertEquals(Collections.nCopies(20_000, "repeated"), expanded.getColumn("item").subList(0, 20_000));
        assertEquals(Collections.nCopies(25_000, "first"), expanded.getColumn("item").subList(20_000, 45_000));
        assertNull(expanded.get(45_000, 1));
        assertNull(expanded.get(45_001, 1));
        assertEquals(Collections.nCopies(20_000, "last"), expanded.getColumn("item").subList(45_002, 65_002));
        assertEquals(List.of(3, "item3"), expanded.getRow(65_002));
        assertEquals(List.of(4, "item4"), expanded.getRow(65_003));
    }

    @Test
    void expansionUsesTheActualCountOfResultsFromUserCollections() {
        final Dataset table = N.newDataset("id", List.of(1, 2));
        final Dataset result = table.flatMapColumn("id", "item", "id", (Integer id) -> new AbstractCollection<String>() {
            @Override
            public Iterator<String> iterator() {
                return List.of("A", "B").iterator();
            }

            @Override
            public int size() {
                return id == 1 ? 1 : 3;
            }
        });
        assertEquals(List.of(1, 1, 2, 2), result.getColumn("id"));
        assertEquals(List.of("A", "B", "A", "B"), result.getColumn("item"));
    }

    @Test
    void splittingLinkedRowsPreservesTheirOrderAndNullValues() {
        final Dataset table = N.newDataset("x", List.of(3, 7));
        final List<String> names = IntStream.range(0, 256).mapToObj(i -> "k" + i).toList();
        table.divideColumn("x", names, (Integer x) -> {
            final LinkedList<Integer> result = new LinkedList<>();
            for (int i = 0; i < names.size(); i++) {
                result.add(i == 17 ? null : x + i);
            }
            return result;
        });
        assertEquals(3, table.<Integer> get(0, 0));
        assertNull(table.get(1, 17));
        assertEquals(262, table.<Integer> get(1, 255));
    }
}
