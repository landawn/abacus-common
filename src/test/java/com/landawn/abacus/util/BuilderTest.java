package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.ConcurrentModificationException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.Builder.BooleanListBuilder;
import com.landawn.abacus.util.Builder.ByteListBuilder;
import com.landawn.abacus.util.Builder.CharListBuilder;
import com.landawn.abacus.util.Builder.CollectionBuilder;
import com.landawn.abacus.util.Builder.DatasetBuilder;
import com.landawn.abacus.util.Builder.DoubleListBuilder;
import com.landawn.abacus.util.Builder.FloatListBuilder;
import com.landawn.abacus.util.Builder.IntListBuilder;
import com.landawn.abacus.util.Builder.ListBuilder;
import com.landawn.abacus.util.Builder.LongListBuilder;
import com.landawn.abacus.util.Builder.MapBuilder;
import com.landawn.abacus.util.Builder.MultimapBuilder;
import com.landawn.abacus.util.Builder.MultisetBuilder;
import com.landawn.abacus.util.Builder.ShortListBuilder;
import com.landawn.abacus.util.NoCachingNoUpdating.DisposableObjArray;
import com.landawn.abacus.util.function.IntBiObjFunction;
import com.landawn.abacus.util.function.IntBiObjPredicate;
import com.landawn.abacus.util.function.TriFunction;

public class BuilderTest extends BuilderTestSupport {

    @Test
    public void testMapBuilderPreservesValueInstalledDuringSupplier() {
        final Map<String, Integer> map = new HashMap<>();
        Builder.of(map).putIfAbsentBySupplier("key", () -> {
            map.put("key", 1);
            return 2;
        });
        assertEquals(Map.of("key", 1), map);
    }

    @Test
    public void testMapBuilderSelfCopyPreservesAccessOrder() {
        final Map<String, Integer> map = new LinkedHashMap<>(4, 0.75f, true);
        final var builder = Builder.of(map).put("first", 1).put("second", 2);
        assertSame(builder, builder.putAll(map));
        assertEquals(List.of("first", "second"), List.copyOf(map.keySet()));
    }

    @Test
    public void testAcceptApplyStream() {
        List<String> list = new ArrayList<>();
        Builder<List<String>> builder = Builder.of(list);
        assertSame(builder, builder.accept(l -> l.add("test")));
        assertEquals(List.of("test"), builder.val());
        Builder.of(list).accept(l -> l.add("a")).accept(l -> l.add("b"));
        assertTrue(list.contains("a"));
        assertEquals(4, Builder.of("test").apply(String::length));
        assertNull(Builder.of("test").apply(s -> null));
        assertEquals(1, Builder.of("test").stream().count());
        assertEquals("hello", Builder.of("hello").stream().findFirst().orElse(null));
    }

    @Test
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public void testDatasetBuilderAddColumnNullTupleFromColumnNamesThrowsIae() {
        final Dataset ds = Dataset.rows(Arrays.asList("a", "b", "c"), new Object[][] { { 1, 2, 3 } });
        final BiFunction biFunc = (x, y) -> x;
        final TriFunction triFunc = (x, y, z) -> x;

        assertThrows(IllegalArgumentException.class, () -> Builder.of(ds).addColumn("x", (Tuple.Tuple2<String, String>) null, biFunc));
        assertThrows(IllegalArgumentException.class, () -> Builder.of(ds).addColumn(0, "x", (Tuple.Tuple2<String, String>) null, biFunc));
        assertThrows(IllegalArgumentException.class, () -> Builder.of(ds).addColumn("x", (Tuple.Tuple3<String, String, String>) null, triFunc));
        assertThrows(IllegalArgumentException.class, () -> Builder.of(ds).addColumn(0, "x", (Tuple.Tuple3<String, String, String>) null, triFunc));
    }

    @Test
    public void testDatasetBuilderCombineColumnsNullNewColumnClassThrowsIae() {
        final Dataset ds = Dataset.rows(Arrays.asList("a", "b", "c"), new Object[][] { { 1, 2, 3 } });
        final Dataset noRows = Dataset.rows(Arrays.asList("a", "b", "c"), new Object[0][]);

        assertThrows(IllegalArgumentException.class, () -> Builder.of(ds).combineColumns(Arrays.asList("a", "b"), "x", (Class<?>) null));
        assertThrows(IllegalArgumentException.class, () -> Builder.of(noRows).combineColumns(Arrays.asList("a", "b"), "x", (Class<?>) null));
    }

    @Test
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public void testDatasetBuilderCombineColumnsNullTupleColumnNamesThrowsIae() {
        final Dataset ds = Dataset.rows(Arrays.asList("a", "b", "c"), new Object[][] { { 1, 2, 3 } });
        final BiFunction biFunc = (x, y) -> x;
        final TriFunction triFunc = (x, y, z) -> x;

        assertThrows(IllegalArgumentException.class, () -> Builder.of(ds).combineColumns((Tuple.Tuple2<String, String>) null, "x", biFunc));
        assertThrows(IllegalArgumentException.class, () -> Builder.of(ds).combineColumns((Tuple.Tuple3<String, String, String>) null, "x", triFunc));
    }

    @Test
    public void testDatasetBuilderDivideColumnNullTupleNewColumnNamesThrowsIae() {
        final Dataset ds = Dataset.rows(Arrays.asList("a", "b"), new Object[][] { { 1, 2 } });
        final BiConsumer<Object, Pair<Object, Object>> pairOutput = (v, p) -> {
        };
        final BiConsumer<Object, Triple<Object, Object, Object>> tripleOutput = (v, t) -> {
        };

        assertThrows(IllegalArgumentException.class, () -> Builder.of(ds).divideColumn("a", (Tuple.Tuple2<String, String>) null, pairOutput));
        assertThrows(IllegalArgumentException.class, () -> Builder.of(ds).divideColumn("a", (Tuple.Tuple3<String, String, String>) null, tripleOutput));
    }

    @Test
    public void testListAndMapBuilders() {
        List<String> list = new ArrayList<>();
        ListBuilder<String, List<String>> listBuilder = Builder.of(list);
        listBuilder.add("first").addAll(Arrays.asList("second", "third")).add(1, "inserted").remove("third").accept(l -> l.add("fourth"));
        Collections.reverse(list);
        assertEquals(Arrays.asList("fourth", "second", "inserted", "first"), list);
        assertSame(listBuilder, listBuilder.addAll((Collection<String>) null).removeAll((Collection<?>) null));
        assertEquals(Arrays.asList("fourth", "second", "inserted", "first"), list);

        CollectionBuilder<String, LinkedHashSet<String>> collectionBuilder = Builder.of(new LinkedHashSet<>(List.of("apple", "banana")));
        assertSame(collectionBuilder, collectionBuilder.addAll((Collection<String>) null).removeAll((Collection<?>) null));
        assertEquals(new LinkedHashSet<>(List.of("apple", "banana")), collectionBuilder.val());

        Map<String, Integer> map = Builder.of(new HashMap<String, Integer>()).put("ab", 1).put("abc", 1).val();
        assertEquals(1, map.get("ab"));
        assertEquals(List.of(), Builder.of(new ArrayList<Long>()).val());
        assertEquals(2, Builder.of(new Multiset<String>()).add("abc").add("123").val().size());
        assertEquals(1, Builder.of(CommonUtil.newListMultimap()).put("abc", 123).val().size());
    }

    @Test
    public void testPrimitiveListBuilders() {
        CharList chars = CharList.of('a');
        Builder.of(chars)
                .set(0, 'b')
                .add('c')
                .add(0, 'd')
                .addAll(CharList.of('e', 'f'))
                .addAll(1, CharList.of('x', 'y'))
                .remove('d')
                .removeAll(CharList.of('x', 'y'));
        assertEquals(CharList.of('b', 'c', 'e', 'f'), chars);

        ByteList bytes = ByteList.of((byte) 1);
        Builder.of(bytes)
                .set(0, (byte) 2)
                .add((byte) 3)
                .add(0, (byte) 4)
                .addAll(ByteList.of((byte) 5, (byte) 6))
                .remove((byte) 2)
                .removeAll(ByteList.of((byte) 5, (byte) 6));
        assertEquals(ByteList.of((byte) 4, (byte) 3), bytes);

        ShortList shorts = ShortList.of((short) 1);
        Builder.of(shorts)
                .set(0, (short) 2)
                .add((short) 3)
                .add(0, (short) 4)
                .addAll(ShortList.of((short) 5, (short) 6))
                .remove((short) 2)
                .removeAll(ShortList.of((short) 5, (short) 6));
        assertEquals(ShortList.of((short) 4, (short) 3), shorts);

        IntList ints = IntList.of(1);
        IntListBuilder intBuilder = Builder.of(ints);
        assertSame(intBuilder, intBuilder.set(0, 2));
        intBuilder.add(3).add(0, 4).addAll(IntList.of(5, 6)).remove(2).removeAll(IntList.of(5, 6));
        assertEquals(IntList.of(4, 3), ints);
        assertEquals(IntList.of(3, 5), Builder.of(IntList.of(1, 2, 3)).add(1).remove(2).add(5).removeAll(IntList.of(1)).val());

        LongList longs = LongList.of(1L);
        Builder.of(longs).set(0, 2L).add(3L).add(0, 4L).addAll(LongList.of(5L, 6L)).remove(2L).removeAll(LongList.of(5L, 6L));
        assertEquals(LongList.of(4L, 3L), longs);

        FloatList floats = FloatList.of(1.0f);
        Builder.of(floats).set(0, 2.0f).add(3.0f).add(0, 4.0f).addAll(FloatList.of(5.0f, 6.0f)).remove(2.0f).removeAll(FloatList.of(5.0f, 6.0f));
        assertEquals(FloatList.of(4.0f, 3.0f), floats);

        DoubleList doubles = DoubleList.of(1.0);
        Builder.of(doubles).set(0, 2.0).add(3.0).add(0, 4.0).addAll(DoubleList.of(5.0, 6.0)).remove(2.0).removeAll(DoubleList.of(5.0, 6.0));
        assertEquals(DoubleList.of(4.0, 3.0), doubles);
    }

    @Test
    public void testDatasetBuilderRenameColumnNullOrEmptyNewNameThrowsIae() {
        final Dataset ds = Dataset.rows(Arrays.asList("a", "b"), new Object[][] { { 1, 2 } });

        assertThrows(IllegalArgumentException.class, () -> Builder.of(ds).renameColumn("a", null));
        assertThrows(IllegalArgumentException.class, () -> Builder.of(ds).renameColumn("a", ""));
    }

    @Test
    public void testOfAndVal() {
        String value = "test";
        Builder<String> builder = Builder.of(value);
        assertEquals(value, builder.val());
        assertSame(value, builder.val());
        assertThrows(IllegalArgumentException.class, () -> Builder.of((Object) null));

        assertTrue(Builder.of(new ArrayList<String>()) instanceof ListBuilder);
        assertTrue(Builder.of(new LinkedList<String>()) instanceof ListBuilder);
        assertTrue(Builder.of(new HashSet<String>()) instanceof CollectionBuilder);
        assertTrue(Builder.of(new LinkedHashSet<String>()) instanceof CollectionBuilder);
        assertTrue(Builder.of(new HashMap<String, Integer>()) instanceof MapBuilder);
        assertTrue(Builder.of(new TreeMap<String, Integer>()) instanceof MapBuilder);
        assertTrue(Builder.of(new LinkedHashMap<String, Integer>()) instanceof MapBuilder);
        assertTrue(Builder.of(Multiset.of()) instanceof MultisetBuilder);
        assertTrue(Builder.of(CommonUtil.newListMultimap()) instanceof MultimapBuilder);
        assertTrue(Builder.of(CommonUtil.newSetMultimap()) instanceof MultimapBuilder);
        assertTrue(Builder.of(CommonUtil.newDataset(Arrays.asList("col1"), Arrays.asList(Arrays.asList(1)))) instanceof DatasetBuilder);
        assertTrue(Builder.of(Dataset.rows(Arrays.asList("a"), Arrays.asList(Arrays.asList(1)))) instanceof DatasetBuilder);
        assertTrue(Builder.of(BooleanList.of(true)) instanceof BooleanListBuilder);
        assertTrue(Builder.of(CharList.of('a')) instanceof CharListBuilder);
        assertTrue(Builder.of(ByteList.of((byte) 1)) instanceof ByteListBuilder);
        assertTrue(Builder.of(ShortList.of((short) 1)) instanceof ShortListBuilder);
        assertTrue(Builder.of(IntList.of(1)) instanceof IntListBuilder);
        assertTrue(Builder.of(LongList.of(1L)) instanceof LongListBuilder);
        assertTrue(Builder.of(FloatList.of(1f)) instanceof FloatListBuilder);
        assertTrue(Builder.of(DoubleList.of(1d)) instanceof DoubleListBuilder);

        StringBuilder sb = new StringBuilder("test");
        Builder<StringBuilder> generic = Builder.of(sb);
        assertSame(sb, generic.val());
        assertFalse(generic instanceof ListBuilder);
        assertFalse(generic instanceof MapBuilder);
        assertFalse(generic instanceof CollectionBuilder);
    }

    @Test
    public void reviewFixes20260906_datasetBuilderPropagatesDelegateArgumentValidation() {
        assertThrows(IllegalArgumentException.class, () -> Builder.of(reviewFixes20260906Dataset()).renameColumn("nope", "x"));
        assertThrows(IllegalArgumentException.class, () -> Builder.of(reviewFixes20260906Dataset()).renameColumn("name", "age"));
        assertThrows(IllegalArgumentException.class, () -> Builder.of(reviewFixes20260906Dataset()).renameColumns(CommonUtil.asMap("nope", "x")));
        assertThrows(IllegalArgumentException.class, () -> Builder.of(reviewFixes20260906Dataset()).renameColumns(CommonUtil.asMap("name", "age")));
        assertThrows(IllegalArgumentException.class, () -> Builder.of(reviewFixes20260906Dataset()).addColumn("name", Arrays.asList(1, 2)));
        assertThrows(IllegalArgumentException.class, () -> Builder.of(reviewFixes20260906Dataset()).addColumn("x", Arrays.asList(1)));
        assertThrows(IllegalArgumentException.class, () -> Builder.of(reviewFixes20260906Dataset()).addColumn(0, "name", Arrays.asList(1, 2)));
        assertThrows(IndexOutOfBoundsException.class, () -> Builder.of(reviewFixes20260906Dataset()).addColumn(9, "x", Arrays.asList(1, 2)));
        assertThrows(IllegalArgumentException.class, () -> Builder.of(reviewFixes20260906Dataset()).removeColumn("nope"));
        assertThrows(IllegalArgumentException.class, () -> Builder.of(reviewFixes20260906Dataset()).removeColumns(Arrays.asList("nope")));
        assertThrows(IllegalArgumentException.class, () -> Builder.of(reviewFixes20260906Dataset()).convertColumn("nope", Integer.class));
        assertThrows(IllegalArgumentException.class, () -> Builder.of(reviewFixes20260906Dataset()).convertColumns(CommonUtil.asMap("nope", Integer.class)));

        final Dataset otherColumns = Dataset.rows(Arrays.asList("x", "y"), new Object[][] { { 1, 2 } });
        assertThrows(IllegalArgumentException.class, () -> Builder.of(reviewFixes20260906Dataset()).prepend(otherColumns));
        assertThrows(IllegalArgumentException.class, () -> Builder.of(reviewFixes20260906Dataset()).append(otherColumns));
        assertThrows(IllegalArgumentException.class, () -> Builder.of(reviewFixes20260906Dataset()).prepend(null));
        assertThrows(IllegalArgumentException.class, () -> Builder.of(reviewFixes20260906Dataset()).append(null));

        final Dataset frozen = reviewFixes20260906Dataset();
        frozen.freeze();
        assertThrows(IllegalStateException.class, () -> Builder.of(frozen).renameColumn("name", "n"));

        assertEquals(Arrays.asList("n", "age"), Builder.of(reviewFixes20260906Dataset()).renameColumn("name", "n").val().columnNames());
        assertEquals(Arrays.asList("name", "age", "x"), Builder.of(reviewFixes20260906Dataset()).addColumn("x", Arrays.asList(1, 2)).val().columnNames());
        assertEquals(Arrays.asList("name"), Builder.of(reviewFixes20260906Dataset()).removeColumn("age").val().columnNames());
    }

    @Test
    public void testMapBuilderRemoveAllLiveKeySetAndCollection() {
        final MapBuilder<String, Integer, Map<String, Integer>> liveBuilder = Builder.of(new LinkedHashMap<>());
        liveBuilder.put("a", 1).put("b", 2).put("c", 3);
        assertSame(liveBuilder, liveBuilder.removeAll(liveBuilder.val().keySet()));
        assertTrue(liveBuilder.val().isEmpty());

        final MapBuilder<String, Integer, Map<String, Integer>> mapBuilder = Builder.of(new LinkedHashMap<>());
        mapBuilder.put("a", 1).put("b", 2).put("c", 3).put("d", 4);
        mapBuilder.removeAll(Set.of("a", "c")).removeAll(Arrays.asList("d", "d", "missing")).removeAll(Collections.emptyList()).removeAll(null);
        assertEquals(Map.of("b", 2), mapBuilder.val());
    }

    @Test
    public void testDatasetBuilderFrozenDatasetPrecedenceOverNullCallbacks() {
        final Dataset frozen = Dataset.rows(Arrays.asList("a", "b", "c"), new Object[][] { { 1, 2, 3 } });
        frozen.freeze();

        for (final Dataset target : Arrays.asList(frozen, Dataset.empty())) {
            final DatasetBuilder db = Builder.of(target);
            assertThrows(IllegalStateException.class, () -> db.renameColumns(List.of("a"), (Function<String, String>) null));
            assertThrows(IllegalStateException.class, () -> db.renameColumns((Function<String, String>) null));
            assertThrows(IllegalStateException.class, () -> db.addColumn("x", "a", (Function<Object, Object>) null));
            assertThrows(IllegalStateException.class, () -> db.addColumn(0, "x", "a", (Function<Object, Object>) null));
            assertThrows(IllegalStateException.class, () -> db.addColumn("x", List.of("a"), (Function<DisposableObjArray, Object>) null));
            assertThrows(IllegalStateException.class, () -> db.addColumn(0, "x", List.of("a"), (Function<DisposableObjArray, Object>) null));
            assertThrows(IllegalStateException.class, () -> db.addColumn("x", Tuple.of("a", "b"), (BiFunction<Object, Object, Object>) null));
            assertThrows(IllegalStateException.class, () -> db.addColumn(0, "x", Tuple.of("a", "b"), (BiFunction<Object, Object, Object>) null));
            assertThrows(IllegalStateException.class, () -> db.addColumn("x", Tuple.of("a", "b", "c"), (TriFunction<Object, Object, Object, Object>) null));
            assertThrows(IllegalStateException.class, () -> db.addColumn(0, "x", Tuple.of("a", "b", "c"), (TriFunction<Object, Object, Object, Object>) null));
            assertThrows(IllegalStateException.class, () -> db.removeColumns((Predicate<String>) null));
            assertThrows(IllegalStateException.class, () -> db.updateColumn("a", (Function<Object, Object>) null));
            assertThrows(IllegalStateException.class, () -> db.updateColumns(List.of("a"), (IntBiObjFunction<String, Object, Object>) null));
            assertThrows(IllegalStateException.class, () -> db.combineColumns(List.of("a", "b"), "x", (Function<DisposableObjArray, Object>) null));
            assertThrows(IllegalStateException.class, () -> db.combineColumns(Tuple.of("a", "b"), "x", (BiFunction<Object, Object, Object>) null));
            assertThrows(IllegalStateException.class,
                    () -> db.combineColumns(Tuple.of("a", "b", "c"), "x", (TriFunction<Object, Object, Object, Object>) null));
            assertThrows(IllegalStateException.class, () -> db.divideColumn("a", List.of("x", "y"), (Function<Object, List<Object>>) null));
            assertThrows(IllegalStateException.class, () -> db.divideColumn("a", List.of("x", "y"), (BiConsumer<Object, Object[]>) null));
            assertThrows(IllegalStateException.class, () -> db.divideColumn("a", Tuple.of("x", "y"), (BiConsumer<Object, Pair<Object, Object>>) null));
            assertThrows(IllegalStateException.class,
                    () -> db.divideColumn("a", Tuple.of("x", "y", "z"), (BiConsumer<Object, Triple<Object, Object, Object>>) null));
            assertThrows(IllegalStateException.class, () -> db.updateAll((Function<Object, Object>) null));
            assertThrows(IllegalStateException.class, () -> db.updateAll((IntBiObjFunction<String, Object, Object>) null));
            assertThrows(IllegalStateException.class, () -> db.replaceIf((Predicate<Object>) null, "N/A"));
            assertThrows(IllegalStateException.class, () -> db.replaceIf((IntBiObjPredicate<String, Object>) null, "N/A"));
        }
    }

    @Test
    public void testDatasetBuilderIndexOutOfBoundsPrecedenceOverNullCallbacks() {
        final Dataset ds = Dataset.rows(Arrays.asList("a", "b", "c"), new Object[][] { { 1, 2, 3 } });
        final DatasetBuilder db = Builder.of(ds);

        for (final int invalidIndex : new int[] { -1, 4 }) {
            assertThrows(IndexOutOfBoundsException.class, () -> db.addColumn(invalidIndex, "x", "a", (Function<Object, Object>) null));
            assertThrows(IndexOutOfBoundsException.class, () -> db.addColumn(invalidIndex, "x", List.of("a"), (Function<DisposableObjArray, Object>) null));
            assertThrows(IndexOutOfBoundsException.class, () -> db.addColumn(invalidIndex, "x", Tuple.of("a", "b"), (BiFunction<Object, Object, Object>) null));
            assertThrows(IndexOutOfBoundsException.class,
                    () -> db.addColumn(invalidIndex, "x", Tuple.of("a", "b", "c"), (TriFunction<Object, Object, Object, Object>) null));
        }

        final Dataset emptyRows = Dataset.rows(Arrays.asList("a", "b", "c"), new Object[0][]);
        for (final Dataset mutable : Arrays.asList(ds, emptyRows)) {
            final DatasetBuilder mdb = Builder.of(mutable);
            assertThrows(IllegalArgumentException.class, () -> mdb.renameColumns(List.of("a"), (Function<String, String>) null));
            assertThrows(IllegalArgumentException.class, () -> mdb.renameColumns((Function<String, String>) null));
            assertThrows(IllegalArgumentException.class, () -> mdb.addColumn("x", "a", (Function<Object, Object>) null));
            assertThrows(IllegalArgumentException.class, () -> mdb.addColumn(0, "x", "a", (Function<Object, Object>) null));
            assertThrows(IllegalArgumentException.class, () -> mdb.addColumn("x", List.of("a"), (Function<DisposableObjArray, Object>) null));
            assertThrows(IllegalArgumentException.class, () -> mdb.addColumn(0, "x", List.of("a"), (Function<DisposableObjArray, Object>) null));
            assertThrows(IllegalArgumentException.class, () -> mdb.addColumn("x", Tuple.of("a", "b"), (BiFunction<Object, Object, Object>) null));
            assertThrows(IllegalArgumentException.class, () -> mdb.addColumn(0, "x", Tuple.of("a", "b"), (BiFunction<Object, Object, Object>) null));
            assertThrows(IllegalArgumentException.class, () -> mdb.addColumn("x", Tuple.of("a", "b", "c"), (TriFunction<Object, Object, Object, Object>) null));
            assertThrows(IllegalArgumentException.class,
                    () -> mdb.addColumn(0, "x", Tuple.of("a", "b", "c"), (TriFunction<Object, Object, Object, Object>) null));
            assertThrows(IllegalArgumentException.class, () -> mdb.removeColumns((Predicate<String>) null));
            assertThrows(IllegalArgumentException.class, () -> mdb.updateColumn("a", (Function<Object, Object>) null));
            assertThrows(IllegalArgumentException.class, () -> mdb.updateColumns(List.of("a"), (IntBiObjFunction<String, Object, Object>) null));
            assertThrows(IllegalArgumentException.class, () -> mdb.combineColumns(List.of("a", "b"), "x", (Function<DisposableObjArray, Object>) null));
            assertThrows(IllegalArgumentException.class, () -> mdb.combineColumns(Tuple.of("a", "b"), "x", (BiFunction<Object, Object, Object>) null));
            assertThrows(IllegalArgumentException.class,
                    () -> mdb.combineColumns(Tuple.of("a", "b", "c"), "x", (TriFunction<Object, Object, Object, Object>) null));
            assertThrows(IllegalArgumentException.class, () -> mdb.divideColumn("a", List.of("x", "y"), (Function<Object, List<Object>>) null));
            assertThrows(IllegalArgumentException.class, () -> mdb.divideColumn("a", List.of("x", "y"), (BiConsumer<Object, Object[]>) null));
            assertThrows(IllegalArgumentException.class, () -> mdb.divideColumn("a", Tuple.of("x", "y"), (BiConsumer<Object, Pair<Object, Object>>) null));
            assertThrows(IllegalArgumentException.class,
                    () -> mdb.divideColumn("a", Tuple.of("x", "y", "z"), (BiConsumer<Object, Triple<Object, Object, Object>>) null));
            assertThrows(IllegalArgumentException.class, () -> mdb.updateAll((Function<Object, Object>) null));
            assertThrows(IllegalArgumentException.class, () -> mdb.updateAll((IntBiObjFunction<String, Object, Object>) null));
            assertThrows(IllegalArgumentException.class, () -> mdb.replaceIf((Predicate<Object>) null, "N/A"));
            assertThrows(IllegalArgumentException.class, () -> mdb.replaceIf((IntBiObjPredicate<String, Object>) null, "N/A"));
        }
    }

    @Test
    public void testStaticCompareEqualsHashNullCallbackThrowsIae() {
        assertThrows(IllegalArgumentException.class, () -> Builder.compare("a", "b", (Comparator<String>) null));
        assertThrows(IllegalArgumentException.class, () -> Builder.equals("a", "b", (BiPredicate<String, String>) null));
        assertThrows(IllegalArgumentException.class, () -> Builder.hash("a", (ToIntFunction<String>) null));
    }

    @Test
    public void testMapBuilderRemoveAllHighCountMultiset() {
        final Map<String, Integer> map = new LinkedHashMap<>();
        map.put("a", 1);
        map.put("b", 2);
        final Multiset<String> keys = new Multiset<>();
        keys.add("a", 1_000_000_000);
        Builder.of(map).removeAll(keys);
        assertEquals(Map.of("b", 2), map);
    }

    @Test
    public void mapBuilderSnapshotsCompactKeysWithoutExpandingOccurrences() {
        final Map<String, Integer> map = new LinkedHashMap<>();
        final var builder = Builder.of(map).put("a", 1).put("b", 2).put(null, 3);

        assertSame(builder, builder.removeAll(Collections.nCopies(Integer.MAX_VALUE, "a")));
        builder.removeAll(ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, null)));
        assertEquals(Map.of("b", 2), map);

        final Multiset<String> keys = new Multiset<>();
        keys.add("b", Integer.MAX_VALUE);
        keys.add("absent");
        builder.removeAll(ImmutableCollection.wrap(keys));
        assertTrue(map.isEmpty());
    }

    @Test
    public void testDatasetBuilderMethodsDoNotDeclareConcurrentModificationException() {
        for (final Method method : DatasetBuilder.class.getDeclaredMethods()) {
            for (final Class<?> exceptionType : method.getExceptionTypes()) {
                assertFalse(ConcurrentModificationException.class.equals(exceptionType),
                        () -> method.toGenericString() + " should not declare ConcurrentModificationException");
            }
        }
    }

}
