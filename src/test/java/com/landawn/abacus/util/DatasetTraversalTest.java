package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractList;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.RandomAccess;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Predicate;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.annotation.Column;
import com.landawn.abacus.annotation.Id;
import com.landawn.abacus.util.RowDatasetTestSupport.TestBean;
import com.landawn.abacus.util.function.IntFunction;
import com.landawn.abacus.util.stream.ObjIteratorEx;
import com.landawn.abacus.util.stream.Stream;

@Tag("unit")
class DatasetTraversalTest {
    private static Dataset data() {
        return Dataset.rows(List.of("id", "name", "age"), new Object[][] { { 1, "A", 20 }, { 2, "B", 21 }, { 3, "C", 22 } });
    }

    private static RowDataset linkedColumns() {
        final List<List<Object>> columns = new LinkedList<>();
        columns.add(new LinkedList<>(List.of(1, 2, 1)));
        columns.add(new LinkedList<>(List.of("a", "b", "c")));
        columns.add(new LinkedList<>(List.of(3, 4, 5)));
        return RowDataset.fromOwnedColumns(new LinkedList<>(List.of("id", "tag", "value")), columns);
    }

    @Test
    void columnNameViewsMatchTheStorageAndKeepTheirMutationChecks() {
        for (final Dataset source : List.of(linkedColumns(), data())) {
            final List<String> names = source.columnNames();
            final List<String> tail = names.subList(1, 3);
            assertEquals(source.getRow(0) instanceof RandomAccess, names instanceof RandomAccess);
            assertEquals(names instanceof RandomAccess, tail instanceof RandomAccess);
            assertArrayEquals(new int[] { 0, 1, 2 }, source.getColumnIndexes(names));
            assertArrayEquals(new int[] { 1, 2 }, source.getColumnIndexes(tail));

            final var it = tail.listIterator();
            assertEquals(names.get(1), it.next());
            assertThrows(UnsupportedOperationException.class, it::remove);
            assertThrows(UnsupportedOperationException.class, () -> it.set("x"));
            assertThrows(UnsupportedOperationException.class, () -> it.add("x"));
            source.removeColumn(names.getFirst());
            assertThrows(ConcurrentModificationException.class, it::next);
        }
    }

    @Test
    void rowRangesKeepColumnIdentityAcrossReorderingAndReplacement() {
        for (final Dataset source : List.of(linkedColumns(), data())) {
            final List<Object> first = source.getRow(0).subList(0, 2);
            final List<Object> second = source.getRow(1).subList(0, 2);
            final List<Object> last = source.getRow(2).subList(1, 3);
            final List<Object> inner = first.subList(1, 2);
            final String middle = source.getColumnName(1);
            final String right = source.getColumnName(2);
            source.set(0, 1, "changed");
            assertEquals("changed", first.get(1));
            assertEquals("changed", inner.getFirst());
            assertEquals(2, second.getFirst());

            source.swapColumns(middle, right);
            assertThrows(ConcurrentModificationException.class, () -> first.get(1));
            assertThrows(ConcurrentModificationException.class, () -> second.subList(1, 2));
            assertThrows(ConcurrentModificationException.class, inner::getFirst);
            assertThrows(ConcurrentModificationException.class, last::getLast);
            assertEquals(List.of(1), first.subList(0, 1));

            final List<Object> fresh = source.getRow(0).subList(0, 2);
            assertEquals(source.get(0, 1), fresh.get(1));
            source.removeColumn(right);
            source.addColumn(1, right, List.of(7, 8, 9));
            assertThrows(ConcurrentModificationException.class, () -> fresh.subList(1, 2));
            assertEquals(List.of(1, 7), source.getRow(0).subList(0, 2));
        }
    }

    @Test
    void frozenRowRangesRetainSliceValidityThroughNestedViews() {
        final Dataset source = linkedColumns();
        final Dataset view = source.slice(0, 2);
        final List<Object> sub = view.getRow(1).subList(1, 3);
        final List<Object> single = sub.subList(0, 1);
        final List<Object> empty = sub.subList(1, 1);
        source.set(1, 1, "changed");
        assertEquals(List.of("changed", 4), sub);
        assertEquals(List.of("changed"), single);
        source.removeRow(0);
        assertThrows(ConcurrentModificationException.class, single::getFirst);
        assertThrows(ConcurrentModificationException.class, empty::isEmpty);
        assertThrows(ConcurrentModificationException.class, () -> sub.subList(0, 1));
    }

    @Test
    void emptyRightSidePreservesDuplicatesAndIndependentColumns() {
        final Dataset left = linkedColumns();
        final Dataset empty = left.copy(0, 0);
        assertEquals(List.of("a", "b"), left.exceptBy(empty, List.of("id")).getColumn("tag"));
        for (final Dataset result : List.of(left.exceptAll(empty), left.exceptAllBy(empty, List.of("id")), left.antiJoin(empty, List.of("id")))) {
            assertEquals(left, result);
            result.set(0, 1, "replaced");
            result.addRow(new Object[] { 9, "new", 0 });
            assertEquals(List.of("a", "b", "c"), left.getColumn("tag"));
        }

        left.merge(Dataset.rows(List.of("id"), new Object[][] { { 4 } }));
        assertEquals(Arrays.asList(4, null, null), left.getRow(3));
    }

    @Test
    void deepCopyPreservesCellAliasesInSequentialColumns() {
        org.junit.jupiter.api.Assumptions.assumeTrue(com.landawn.abacus.parser.ParserFactory.isKryoParserAvailable());
        final Dataset source = linkedColumns();
        final List<Integer> cell = new ArrayList<>(List.of(42));
        source.set(0, 1, cell);
        source.set(2, 2, cell);

        final Dataset copy = source.clone(false);
        final List<Integer> copied = copy.get(0, 1);
        assertNotSame(cell, copied);
        assertSame(copied, copy.get(2, 2));
        copied.add(9);
        copy.removeRow(0);
        assertEquals(List.of(42), cell);
        assertEquals(3, source.size());
        assertEquals(List.of(42, 9), copy.get(1, 2));
    }

    public record Store(@Id int id, List<Catalog> catalogs) {
    }

    @Test
    void anUnmergedChildKeepsItsOwnNestedCollection() {
        final Dataset rows = Dataset.rows(List.of("id", "catalogs.items.label"), new Object[][] { { 1, "A" }, { 1, "A" }, { 1, null }, { 2, "B" } });
        // A missing catalog ID makes each nonempty child row independent, even when its items match.
        final List<Store> stores = rows.toMergedEntities(Store.class);
        final Catalog one = new Catalog(0, List.of(new Item(null, "A")));
        assertEquals(List.of(new Store(1, List.of(one, one)), new Store(2, List.of(new Catalog(0, List.of(new Item(null, "B")))))), stores);
        assertNotSame(stores.get(0).catalogs().get(0).items(), stores.get(0).catalogs().get(1).items());
    }

    @Test
    void bulkReadsPopulateEachBeanBeforeCallingTheNextSupplier() {
        for (int mode = 0; mode < 4; mode++) {
            final Dataset source = data();
            final List<TestBean> supplied = new ArrayList<>();
            final IntFunction<TestBean> supplier = width -> {
                assertEquals(3, width);
                if (!supplied.isEmpty()) {
                    // A later supplier may overwrite a cell of an already populated row.
                    final int previous = supplied.size() - 1;
                    assertEquals(previous + 1, supplied.get(previous).id);
                    source.set(previous, 0, -1);
                }
                final TestBean bean = new TestBean();
                supplied.add(bean);
                return bean;
            };
            final List<TestBean> result;
            if (mode == 0) {
                result = source.toList(supplier);
            } else {
                final Stream<TestBean> rows = source.stream(supplier);
                assertEquals(1, supplied.size());
                if (mode == 1) {
                    result = new ArrayList<>();
                    rows.forEach(result::add);
                } else if (mode == 2) {
                    result = rows.toList();
                } else {
                    result = Arrays.asList(rows.toArray(TestBean[]::new));
                }
            }
            assertEquals(List.of(1, 2, 3), result.stream().map(r -> r.id).toList());
            assertEquals(supplied, result);
            assertEquals(List.of(-1, -1, 3), source.getColumn("id"));
        }
    }

    @Test
    void failedBulkConversionStopsBeforeCallingAnyLaterSupplier() {
        final Dataset source = data();
        source.set(0, 0, "not an integer");
        final AtomicInteger calls = new AtomicInteger();
        final Stream<TestBean> rows = source.stream(width -> {
            calls.incrementAndGet();
            return new TestBean();
        });
        assertThrows(RuntimeException.class, rows::toList);
        assertEquals(1, calls.get());
    }

    @Test
    void skippingKeepsObservableCallbacksAndConsumesThePrimedRowOnlyOnce() {
        final Dataset source = data();
        final List<Integer> indexes = new ArrayList<>();
        assertEquals(List.of(2), source.stream((i, row) -> {
            indexes.add(i);
            return i;
        }).skip(2).toList());
        assertEquals(List.of(0, 1, 2), indexes);

        final List<TestBean> beans = new ArrayList<>();
        final List<TestBean> last = source.stream(width -> {
            final TestBean bean = new TestBean();
            beans.add(bean);
            return bean;
        }).skip(2).toList();
        assertEquals(List.of(1, 2, 3), beans.stream().map(b -> b.id).toList());
        assertEquals(List.of(beans.getLast()), last);
    }

    @Test
    void aRecursiveReadCannotAdvanceTheIteratorOrOverwriteAnActiveRow() {
        final AtomicReference<ObjIteratorEx<String>> current = new AtomicReference<>();
        try (Stream<String> rows = data().stream((index, row) -> {
            final ObjIteratorEx<String> it = current.get();
            final String name = (String) row.get(1);
            if (index == 0) {
                assertTrue(it.hasNext());
                it.advance(0);
                assertThrows(IllegalStateException.class, it::next);
                assertThrows(IllegalStateException.class, it::count);
                assertThrows(IllegalStateException.class, () -> it.advance(1));
                assertThrows(IllegalStateException.class, it::toList);
                assertThrows(IllegalStateException.class, it::toArray);
                assertThrows(IllegalStateException.class, () -> it.toArray(new String[0]));
            } else if (index == 2) {
                assertFalse(it.hasNext());
                assertThrows(NoSuchElementException.class, it::next);
                assertEquals(0, it.count());
            }
            assertSame(name, row.get(1));
            return name;
        })) {
            current.set((ObjIteratorEx<String>) rows.iterator());
            assertArrayEquals(new String[] { "A", "B", "C" }, current.get().toArray());
        }
    }

    @Test
    void aSupplierThatRecursesDoesNotConsumeTheFollowingRow() {
        final AtomicReference<ObjIterator<Object[]>> current = new AtomicReference<>();
        final AtomicInteger calls = new AtomicInteger();
        try (Stream<Object[]> rows = data().stream(width -> calls.incrementAndGet() == 2 ? current.get().next() : new Object[width])) {
            final ObjIterator<Object[]> it = rows.iterator();
            current.set(it);
            assertThrows(IllegalStateException.class, it::toArray);
            assertEquals(2, calls.get());
            assertArrayEquals(new Object[] { 3, "C", 22 }, it.next());
            assertFalse(it.hasNext());
        }
    }

    @Test
    void aMapperFailureConsumesItsInputOnceInEveryRowProjection() throws ReflectiveOperationException {
        final Dataset source = data();
        final IllegalStateException failure = new IllegalStateException("first");
        final IntFunction<Integer> value = id -> {
            if (id == 1) {
                throw failure;
            }
            return id;
        };
        final List<Stream<Integer>> projections = List.of(source.stream((index, row) -> value.apply((int) row.get(0))),
                source.stream(Tuple.of("id", "age"), (Integer id, Integer age) -> value.apply(id)),
                source.stream(Tuple.of("id", "age", "name"), (Integer id, Integer age, String name) -> value.apply(id)));
        for (final Stream<Integer> projection : projections) {
            try (projection) {
                final ObjIteratorEx<Integer> iter = RowDatasetTestSupport.iteratorEx(projection);
                assertSame(failure, assertThrows(IllegalStateException.class, iter::next));
                assertEquals(List.of(2, 3), iter.toList());
                assertThrows(NoSuchElementException.class, iter::next);
            }
        }
    }

    @Test
    void bulkTraversalKeepsOnlyUnvisitedRowsAfterASupplierFailure() throws ReflectiveOperationException {
        final AtomicInteger calls = new AtomicInteger();
        final IllegalStateException failure = new IllegalStateException("second");
        try (Stream<TestBean> rows = data().stream(width -> {
            if (calls.incrementAndGet() == 2) {
                throw failure;
            }
            return new TestBean();
        })) {
            final ObjIteratorEx<TestBean> iter = RowDatasetTestSupport.iteratorEx(rows);
            assertSame(failure, assertThrows(IllegalStateException.class, iter::toList));
            assertEquals(2, calls.get());
            assertEquals(3, iter.next().id);
            assertFalse(iter.hasNext());
            assertEquals(3, calls.get());
        }
    }

    @Test
    void sliceInvalidationIsDetectedEvenAfterCountingOrSkipping() throws ReflectiveOperationException {
        final Dataset source = data();
        final Dataset slice = source.slice(0, 3);
        final List<Stream<?>> streams = List.of(slice.columns(), slice.split(2), slice.paginate(2).stream(), slice.stream("id"), slice.stream(List.class),
                slice.stream((i, row) -> i), slice.stream(Tuple.of("age", "id"), (a, b) -> a), slice.stream(Tuple.of("age", "id", "name"), (a, b, c) -> a));
        final List<ObjIteratorEx<?>> iterators = new ArrayList<>();
        for (final Stream<?> stream : streams) {
            final ObjIteratorEx<?> iter = RowDatasetTestSupport.iteratorEx(stream);
            assertTrue(iter.hasNext());
            iter.advance(Long.MAX_VALUE);
            assertEquals(0, iter.count());
            assertFalse(iter.hasNext());
            iterators.add(iter);
        }
        source.removeRow(0);
        for (final ObjIteratorEx<?> iter : iterators) {
            assertThrows(ConcurrentModificationException.class, iter::hasNext);
            assertThrows(ConcurrentModificationException.class, iter::count);
            assertThrows(ConcurrentModificationException.class, iter::toList);
            assertThrows(ConcurrentModificationException.class, iter::next);
            assertThrows(ConcurrentModificationException.class, () -> iter.advance(1));
        }
        streams.forEach(Stream::close);
    }

    @Test
    void hugeViewsAllowCountingSkippingAndSmallSelections() {
        final int n = Integer.MAX_VALUE;
        // Fail quickly if skipping starts visiting the billions of discarded positions.
        final List<Object> virtual = new AbstractList<>() {
            private int queries;

            @Override
            public int size() {
                if (++queries > 1000) {
                    throw new AssertionError("traversed skipped pages");
                }
                return n;
            }

            @Override
            public Object get(final int index) {
                assertEquals(n - 1, index);
                return 7;
            }

            @Override
            public List<Object> subList(final int from, final int to) {
                assertEquals(n - 1, from);
                return super.subList(from, to);
            }

            @Override
            public Object[] toArray() {
                throw new AssertionError("attempted to materialize an oversized column");
            }
        };
        final Dataset huge = new RowDataset(List.of("v"), List.of(virtual), null, true);
        huge.freeze();
        assertEquals(n, huge.stream("v").count());
        assertEquals(n, huge.split(1).count());
        assertEquals(n, huge.paginate(1).totalPages());
        assertEquals(List.of(7), huge.stream("v").skip(n - 1L).toList());
        assertEquals(List.of(7), huge.copy(n - 1, n).getColumn("v"));
        assertEquals(List.of(7), huge.split(n - 1).skip(1).onlyOne().orElseThrow().getColumn("v"));
        assertEquals(List.of(7), huge.paginate(n - 1).getPage(1).getColumn("v"));

        assertEquals(List.of(7), huge.paginate(1).stream().skip(n - 1L).onlyOne().orElseThrow().getColumn("v"));
        assertEquals(List.of(7), huge.filter(n - 1, n, "v", x -> true, 1).getColumn("v"));
        assertThrows(IllegalArgumentException.class, () -> huge.topBy("v", n - 1));
        assertThrows(IllegalArgumentException.class, () -> huge.topBy(List.of("v"), n - 1));
        assertThrows(IllegalArgumentException.class, () -> huge.mapColumns(List.of("v"), "other", null, row -> row.get(0)));
        assertThrows(IllegalArgumentException.class, () -> huge.toMergedEntities("v", Account.class));
        final Dataset mutable = new RowDataset(List.of("v"), List.of(virtual), null, true);
        assertThrows(IllegalArgumentException.class, () -> mutable.addColumn("other", "v", value -> value));
        assertThrows(IllegalArgumentException.class, () -> mutable.combineColumns(List.of("v"), "other", List.class));
        assertThrows(IllegalArgumentException.class, () -> mutable.sortBy("v"));
        assertThrows(IllegalArgumentException.class, () -> huge.copyColumn("v"));
        assertThrows(IllegalArgumentException.class, () -> huge.slice(0, n).getColumn(0).toArray());
        assertThrows(IllegalArgumentException.class, () -> huge.splitToList(1));
        assertThrows(IllegalArgumentException.class, huge::copy);
        assertThrows(IllegalArgumentException.class, () -> huge.toList(List.class));
        assertThrows(IllegalArgumentException.class, () -> huge.stream("v").toArray());
        assertThrows(IllegalArgumentException.class, () -> huge.stream(Object[].class).toList());
    }

    @Test
    void partialBulkReadsRespectTargetArraysAndDoNotRepeatCallbacks() throws ReflectiveOperationException {
        final Dataset source = data();
        final List<Integer> visited = new ArrayList<>();
        try (Stream<String> rows = source.stream((index, row) -> {
            visited.add(index);
            return (String) row.get(1);
        })) {
            final ObjIteratorEx<String> it = RowDatasetTestSupport.iteratorEx(rows);
            it.advance(1);
            assertThrows(NullPointerException.class, () -> it.toArray(null));
            final String[] target = { "a", "b", "c", "d" };
            assertSame(target, it.toArray(target));
            assertArrayEquals(new String[] { "B", "C", null, "d" }, target);
            assertEquals(List.of(1, 2), visited);
            assertSame(target, it.toArray(target));
            assertNull(target[0]);
            assertFalse(it.hasNext());
        }
    }

    public record Item(@Id @Column(name = "db_id") Integer key, String label) {
    }

    public record Catalog(@Id int id, List<Item> items) {
    }

    @Test
    void mergedIdsPreferAnExactNameThenAnExplicitMappingThenAnAlias() {
        final Dataset data = Dataset.rows(List.of("KEY", "db_id", "key", "label"), new Object[][] { { 4, 1, 1, "A" }, { 4, 2, 2, "B" }, { 4, 1, 3, "C" } });
        final List<String> selection = List.of("label");
        assertEquals(List.of(new Item(null, "A"), new Item(null, "B"), new Item(null, "C")), data.toMergedEntities(selection, Item.class));
        data.removeColumn("key");
        assertEquals(List.of(new Item(null, "C"), new Item(null, "B")), data.toMergedEntities(selection, Item.class));
        assertEquals(List.of(new Item(null, "C")), data.toMergedEntities("KEY", selection, Item.class));
        assertThrows(IllegalArgumentException.class, () -> data.toMergedEntities(List.of("key", "db_id"), selection, Item.class));
        data.removeColumn("KEY");
        assertEquals(List.of(new Item(1, "C"), new Item(2, "B")), data.toMergedEntities(Item.class));
        data.renameColumn("db_id", "KEY");
        assertEquals(List.of(new Item(null, "C"), new Item(null, "B")), data.toMergedEntities(selection, Item.class));
        data.renameColumn("KEY", "unknown");
        assertThrows(IllegalArgumentException.class, () -> data.toMergedEntities(selection, Item.class));
    }

    @Test
    void nestedKeysAreScopedToTheirParentAndMissingIdsStayUnmerged() {
        final Dataset data = Dataset.rows(List.of("id", "items.db_id", "items.label"),
                new Object[][] { { 1, 7, "A" }, { 2, 7, "B" }, { 1, 7, "C" }, { 1, 7, "C" } });
        assertEquals(List.of(new Catalog(1, List.of(new Item(7, "C"))), new Catalog(2, List.of(new Item(7, "B")))), data.toMergedEntities(Catalog.class));
        data.removeColumn("items.db_id");
        assertEquals(
                List.of(new Catalog(1, List.of(new Item(null, "A"), new Item(null, "C"), new Item(null, "C"))), new Catalog(2, List.of(new Item(null, "B")))),
                data.toMergedEntities(Catalog.class));
    }

    @Test
    void movingOverlappingBlocksPreservesOrderAndInvalidatesOldRowViews() {
        final Dataset data = data();
        final List<String> liveNames = data.columnNames();
        final var iterator = liveNames.iterator();
        final Dataset view = data.slice(0, 3);
        data.moveColumns(List.of("id", "name"), 1);
        assertEquals(List.of("age", "id", "name"), liveNames);
        assertThrows(ConcurrentModificationException.class, iterator::next);
        assertEquals(List.of(1, 2, 3), view.getColumn("id"));
        data.moveColumns(List.of("name", "age"), 0);
        assertEquals(List.of("name", "age", "id"), liveNames);
        assertEquals(List.of(20, 21, 22), data.getColumn("age"));

        data.moveRows(0, 2, 1);
        assertThrows(ConcurrentModificationException.class, view::size);
        assertEquals(List.of("C", "A", "B"), data.getColumn("name"));
        assertEquals(List.of(3, 1, 2), data.getColumn("id"));
        data.moveRows(1, 3, 0);
        assertEquals(List.of(1, 2, 3), data.getColumn("id"));
        assertEquals(List.of(20, 21, 22), data.getColumn("age"));
    }

    public record Detail(String name, int age) {
    }

    public record Account(int id, @Column(name = "detail.code") String code, Detail detail) {
    }

    @Test
    void anExplicitColumnMappingWinsOverANestedPrefixInEitherOrder() {
        final Dataset rows = Dataset.rows(List.of("id", "detail.name", "detail.code", "detail.age"),
                new Object[][] { { 1, "A", "first", 20 }, { 2, "B", "second", 21 }, { 3, "C", "third", 22 } });
        final List<Account> expected = List.of(new Account(1, "first", new Detail("A", 20)), new Account(2, "second", new Detail("B", 21)),
                new Account(3, "third", new Detail("C", 22)));
        for (final List<String> columns : List.of(List.of("detail.code", "detail.name", "detail.age", "id"), rows.columnNames())) {
            final Dataset selected = rows.copy(columns);
            for (final Dataset data : List.of(selected, selected.withMissingPropertyPolicy(Dataset.MissingPropertyPolicy.ERROR))) {
                final List<Account> ordinary = new ArrayList<>();
                for (int i = 0; i < data.size(); i++) {
                    ordinary.add(data.getRow(i, Account.class));
                }
                assertEquals(expected, ordinary);
                assertEquals(expected, data.toList(Account.class));
                assertEquals(expected, data.toMergedEntities("id", Account.class));
                assertEquals(expected, data.stream(Account.class).toList());
                assertEquals(expected, new ArrayList<>(data.toMap("id", columns, Account.class).values()));
                assertEquals(expected, data.innerJoin(data, Map.of("id", "id"), "row", Account.class).getColumn("row"));
            }
        }
    }

    public record User(int id, Detail detail) {
    }

    @Test
    void typedJoinsReadEachMatchedRowAndKeepEveryNestedBeanIndependent() {
        final Dataset left = Dataset.rows(List.of("id"), new Object[][] { { 1 }, { 1 }, { 1 } });
        final Dataset right = Dataset.rows(List.of("id", "detail.name", "detail.age"), new Object[][] { { 1, "Alice", "42" } });
        final Map<String, String> on = Map.of("id", "id");
        final Dataset joined = left.innerJoin(right, on, "users", User.class, count -> {
            right.set(0, 2, Integer.parseInt(right.get(0, 2).toString()) + 1);
            return new ArrayList<>(count);
        });
        final User a = joined.<List<User>> get(0, 1).getFirst();
        final User b = joined.<List<User>> get(1, 1).getFirst();
        final User c = joined.<List<User>> get(2, 1).getFirst();
        assertEquals(new User(1, new Detail("Alice", 43)), a);
        assertEquals(new User(1, new Detail("Alice", 44)), b);
        assertEquals(new User(1, new Detail("Alice", 45)), c);
        assertNotSame(a.detail(), b.detail());
        assertNotSame(b.detail(), c.detail());

        final Dataset noMatch = Dataset.rows(List.of("id", "unknown"), new Object[][] { { 2, "unused" } })
                .withMissingPropertyPolicy(Dataset.MissingPropertyPolicy.ERROR);
        assertTrue(left.innerJoin(noMatch, on, "unused", User.class).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> left.fullJoin(noMatch, on, "unused", User.class));
    }

    private static <T> List<T> onRead(final List<T> values, final Runnable callback) {
        return new AbstractList<>() {
            @Override
            public T get(final int index) {
                callback.run();
                return values.get(index);
            }

            @Override
            public int size() {
                return values.size();
            }
        };
    }

    @Test
    void addColumnsResolvesEachSourceOnceAndCopiesRepeatedColumnsIndependently() {
        final List<Integer> values = new ArrayList<>(List.of(10, 20, 30));
        final List<List<Integer>> sources = Arrays.asList(null, values, List.of(), values);
        final List<String> names = List.of("none", "left", "empty", "right");
        final Dataset empty = Dataset.columns(List.of(), List.of());
        final Dataset existing = data();
        final AtomicInteger reads = new AtomicInteger();

        empty.addColumns(names, onRead(sources, reads::incrementAndGet));
        assertEquals(4, reads.get());
        reads.set(0);
        existing.addColumns(1, names, onRead(sources, reads::incrementAndGet));
        assertEquals(4, reads.get());

        values.clear();
        assertEquals(List.of("id", "none", "left", "empty", "right", "name", "age"), existing.columnNames());
        for (final Dataset table : List.of(empty, existing)) {
            assertEquals(3, table.size());
            assertEquals(Arrays.asList(null, null, null), table.getColumn("none"));
            assertEquals(Arrays.asList(null, null, null), table.getColumn("empty"));
            assertEquals(List.of(10, 20, 30), table.getColumn("left"));
            table.set(0, table.getColumnIndex("left"), 40);
            assertEquals(List.of(10, 20, 30), table.getColumn("right"));
        }
    }

    @Test
    void addColumnsChecksEverySizeBeforeReadingCellsOrChangingTheTable() {
        final Dataset table = Dataset.columns(List.of(), List.of());
        final AtomicInteger reads = new AtomicInteger();
        final List<Integer> first = onRead(List.of(1, 2), reads::incrementAndGet);
        assertThrows(IllegalArgumentException.class, () -> table.addColumns(List.of("a", "b", "c"), List.of(first, List.of(), List.of(3))));
        assertEquals(0, reads.get());
        assertTrue(table.columnNames().isEmpty());
        assertEquals(0, table.size());
    }

    @Test
    void compactColumnsRemainIndependentAndGrowable() {
        final List<Object> repeated = Collections.nCopies(3, "x");
        final Multiset<String> counts = Multiset.of("y", "y", "y");
        final Dataset table = Dataset.columns(List.of("a", "b"), List.of(repeated, counts));
        table.addColumn("c", counts);
        table.addColumns(List.of("d", "e"), List.of(ImmutableList.wrap(repeated), counts));
        counts.clear();
        table.set(1, 1, "changed");
        table.addRow(new Object[] { 1, 2, 3, 4, 5 });
        assertEquals(List.of("x", "x", "x", 1), table.getColumn("a"));
        assertEquals(List.of("y", "changed", "y", 2), table.getColumn("b"));
        assertEquals(List.of("y", "y", "y", 3), table.getColumn("c"));
        assertEquals(List.of("x", "x", "x", 4), table.getColumn("d"));
        assertEquals(List.of("y", "y", "y", 5), table.getColumn("e"));

        final Dataset copy = new RowDataset(List.of("a", "b"), List.of(repeated, repeated));
        copy.set(1, 0, "changed");
        assertEquals(List.of("x", "changed", "x"), copy.getColumn("a"));
        assertEquals(repeated, copy.getColumn("b"));
    }

    @Test
    void bulkRowsDoNotExposeTheSnapshotToCustomColumnLists() {
        // An addAll implementation may freely modify the result of Collection.toArray().
        final List<Object> column = new ArrayList<>(List.of(0, 1, 2, 3)) {
            @Override
            public boolean addAll(final int index, final Collection<?> values) {
                Arrays.fill(values.toArray(), "changed");
                return super.addAll(index, values);
            }

            @Override
            public boolean addAll(final Collection<?> values) {
                Arrays.fill(values.toArray(), "changed");
                return super.addAll(values);
            }
        };
        final Dataset table = RowDataset.fromOwnedColumns(new ArrayList<>(List.of("a")), new ArrayList<>(List.of(column)));
        table.moveRows(0, 2, 2);
        assertEquals(List.of(2, 3, 0, 1), table.getColumn("a"));
        table.prepend(table.slice(1, 3));
        assertEquals(List.of(3, 0, 2, 3, 0, 1), table.getColumn("a"));
        table.append(table.slice(1, 4));
        assertEquals(List.of(3, 0, 2, 3, 0, 1, 0, 2, 3), table.getColumn("a"));
        table.merge(table.slice(1, 5), 1, 3, List.of("a"));
        assertEquals(List.of(3, 0, 2, 3, 0, 1, 0, 2, 3, 2, 3), table.getColumn("a"));
    }

    @Test
    void largePartialColumnsPreserveOrderAcrossBlockAndSliceBoundaries() {
        final List<Integer> values = new ArrayList<>();
        for (int i = 0; i < 25_000; i++) {
            values.add(i % 67 == 0 ? null : i);
        }
        final Dataset table = N.newDataset("v", values);
        final Dataset view = table.slice(3, 24_999).slice(4, 24_995);
        for (final int count : new int[] { 1, 4095, 4096, 4097, 8192, 16_387, 24_960 }) {
            final int from = 13;
            final int to = from + count;
            final List<Integer> expected = values.subList(from, to);
            assertEquals(expected, N.copyOfRange(values, from, to));
            assertEquals(expected, table.copy(from, to).getColumn("v"));
            final Dataset range = view.slice(from - 7, to - 7);
            final List<Integer> copy = range.copyColumn("v");
            assertEquals(expected, copy);
            assertEquals(expected, view.stream(from - 7, to - 7, "v").toList());
            copy.clear();
            assertEquals(expected, range.getColumn("v"));
        }
        table.removeRow(0);
        assertThrows(ConcurrentModificationException.class, () -> view.copyColumn("v"));
    }

    @Test
    void unionAlignsLargeSlicedColumnsByNameAndFillsMissingValues() {
        final List<Integer> values = new ArrayList<>();
        for (int i = 0; i < 6000; i++) {
            values.add(i);
        }
        final Dataset left = Dataset.columns(List.of("a", "b"), List.of(values, values.reversed()));
        final Dataset right = Dataset.columns(List.of("b", "c"), List.of(values, values));
        final Dataset result = left.slice(1, 5099).unionAll(right.slice(5, 3068), false);
        assertEquals(List.of("a", "b", "c"), result.columnNames());
        assertEquals(8161, result.size());
        assertEquals(values.subList(1, 5099), result.getColumn("a").subList(0, 5098));
        assertEquals(Collections.nCopies(3063, null), result.getColumn("a").subList(5098, 8161));
        assertEquals(values.reversed().subList(1, 5099), result.getColumn("b").subList(0, 5098));
        assertEquals(values.subList(5, 3068), result.getColumn("b").subList(5098, 8161));
        assertEquals(Collections.nCopies(5098, null), result.getColumn("c").subList(0, 5098));
        assertEquals(values.subList(5, 3068), result.getColumn("c").subList(5098, 8161));
        right.set(5, 1, -1);
        assertEquals(5, result.<Integer> get(5098, 2));
        result.set(0, 0, -1);
        assertEquals(1, left.<Integer> get(1, 0));
    }

    private static Map<String, String> freezeOnRead(final Dataset table) {
        return new AbstractMap<>() {
            @Override
            public Set<Entry<String, String>> entrySet() {
                table.freeze();
                return Map.of("id", "key").entrySet();
            }
        };
    }

    @Test
    void combiningColumnsResolvesSelectionOnceBeforeInvokingCallbacks() {
        for (final boolean typed : List.of(true, false)) {
            final Dataset data = data();
            final AtomicInteger lookups = new AtomicInteger();
            final List<String> names = onRead(List.of("age", "id"), lookups::incrementAndGet);
            if (typed) {
                data.combineColumns(names, "values", List.class);
            } else {
                data.combineColumns(names, "values", row -> row.toList());
            }
            assertEquals(2, lookups.get());
            assertEquals(List.of("values", "name"), data.columnNames());
            assertEquals(List.of(List.of(20, 1), List.of(21, 2), List.of(22, 3)), data.getColumn("values"));
        }
    }

    @Test
    void readingInputBeforeAColumnChangeCanFreezeTheTable() {
        final List<Consumer<Dataset>> operations = List.of(d -> d.addColumn("other", onRead(List.of(10, 11, 12), d::freeze)),
                d -> d.addColumns(List.of("other"), List.of(onRead(List.of(10, 11, 12), d::freeze))), d -> d.removeColumns(onRead(List.of("age"), d::freeze)),
                d -> d.moveColumns(onRead(List.of("name", "age"), d::freeze), 0), d -> d.renameColumns(freezeOnRead(d)), d -> d.setProperties(freezeOnRead(d)));
        for (final Consumer<Dataset> operation : operations) {
            final Dataset data = data();
            final Dataset original = data.copy();
            assertThrows(IllegalStateException.class, () -> operation.accept(data));
            assertTrue(data.isFrozen());
            assertEquals(original, data);
            assertEquals(Map.of(), data.getProperties());
        }
    }

    @Test
    void filtersSnapshotMatchesAfterEachPredicateAndStopAtTheLimit() {
        for (int mode = 0; mode < 4; mode++) {
            final Dataset data = data();
            data.setProperties(Map.of("title", "Users"));
            final List<Integer> seen = new ArrayList<>();
            final Predicate<Integer> keep = id -> {
                seen.add(id);
                data.set(id - 1, 1, "matched" + id);
                if (id > 1) {
                    data.set(id - 2, 1, "changed");
                }
                return true;
            };
            final Dataset selected = switch (mode) {
                case 0 -> data.filter("id", keep, 2);
                case 1 -> data.filter(Tuple.of("id", "age"), (Integer id, Integer age) -> keep.test(id), 2);
                case 2 -> data.filter(Tuple.of("age", "name", "id"), (Integer age, String name, Integer id) -> keep.test(id), 2);
                default -> data.filter(List.of("name", "id"), row -> keep.test((int) row.get(1)), 2);
            };
            assertEquals(List.of(1, 2), seen);
            assertEquals(List.of("matched1", "matched2"), selected.getColumn("name"));
            assertEquals(List.of("changed", "matched2", "C"), data.getColumn("name"));
            assertEquals(data.getProperties(), selected.getProperties());
            assertEquals(List.of("id", "name", "age"), selected.columnNames());
            assertTrue(data.filter(row -> {
                throw new AssertionError("zero limit");
            }, 0).isEmpty());
        }
    }

    @Test
    void sliceValidityFollowsOnlyItsOriginalRowLayout() {
        final Dataset source = data();
        final Dataset original = source.slice(0, 3, List.of("age", "id"));
        final List<?> values = original.getColumn(0).subList(1, 3);
        final Dataset nested = original.slice(1, 3, List.of("age"));
        final Dataset empty = nested.slice(0, 0, List.of());
        source.set(1, 2, 200);
        source.removeColumn("name");
        assertEquals(List.of(200, 22), nested.getColumn(0));
        assertEquals(List.of(200, 22), values);
        assertTrue(empty.isEmpty());
        source.swapRows(1, 2);
        final Dataset current = source.slice(0, 2);
        assertThrows(ConcurrentModificationException.class, nested::size);
        assertThrows(ConcurrentModificationException.class, values::size);
        assertThrows(ConcurrentModificationException.class, empty::size);
        assertEquals(List.of(1, 3), current.getColumn(0));
        source.clear();
        assertThrows(ConcurrentModificationException.class, current::size);
    }
}
