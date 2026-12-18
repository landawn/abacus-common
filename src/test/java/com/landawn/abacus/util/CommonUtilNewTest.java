package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractCollection;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.annotation.AccessFieldByMethod;

public class CommonUtilNewTest extends CommonUtilTestSupport {

    @Test
    public void datasetRowsUseCollectionShapeEvenWhenTheHandlerSerializesCounts() {
        final Multiset<String> names = new Multiset<>(LinkedHashMap.class);
        names.add("a", 2);
        names.add(null);

        final Map<String, Object> first = new LinkedHashMap<>();
        first.put("z", 1);
        first.put("a", 2);
        first.put("m", 3);
        final Dataset rows = N.newDataset(List.of(first, names, new int[] { 4, 5, 6 }, Map.of("z", 7, "m", 9)));
        assertEquals(List.of("z", "a", "m"), rows.columnNames());
        assertEquals(List.of(1, "a", 4, 7), rows.getColumn("z"));
        assertEquals(Arrays.asList(2, "a", 5, null), rows.getColumn("a"));
        assertEquals(Arrays.asList(3, null, 6, 9), rows.getColumn("m"));

        final List<String> single = List.of("value");
        assertEquals(List.of(7), N.newDataset(single, List.of(Multiset.of(7))).getColumn("value"));
        assertSame(names, N.newDataset("value", List.of(names)).get(0, 0));
        assertThrows(IllegalArgumentException.class, () -> N.newDataset(single, List.of(new Multiset<>())));
        assertThrows(IllegalArgumentException.class, () -> N.newDataset(single, List.of(names)));
        names.add("oversized", Integer.MAX_VALUE);
        assertThrows(IllegalArgumentException.class, () -> N.newDataset(single, List.of(names)));
    }

    @Test
    public void linkedAndSortedMultimapsUseTheirFactoryOrderingAndValidateBeforeReading() {
        final Map<String, Integer> first = new LinkedHashMap<>();
        first.put("z", 1);
        first.put("a", 2);
        assertEquals(List.of("z", "a"), List.copyOf(N.newLinkedListMultimap(first).keySet()));
        assertEquals(List.of("z", "a"), List.copyOf(N.newLinkedSetMultimap(first).keySet()));
        assertEquals(List.of("a", "z"), List.copyOf(N.newSortedListMultimap(first).keySet()));
        assertEquals(List.of("a", "z"), List.copyOf(N.newSortedSetMultimap(first).keySet()));
        assertThrows(IllegalArgumentException.class, () -> N.newListMultimap(-1));
        assertThrows(IllegalArgumentException.class, () -> N.newSetMultimap(-1));
        assertThrows(IllegalArgumentException.class, () -> N.newListMultimap(List.of(), null));
        assertThrows(IllegalArgumentException.class, () -> N.newSetMultimap(List.of(), null));
        assertThrows(IllegalArgumentException.class, () -> N.newListMultimap(List.of("a"), String::length, null));
        assertThrows(IllegalArgumentException.class, () -> N.newSetMultimap(List.of("a"), String::length, null));
        assertThrows(IllegalArgumentException.class, () -> N.newMultiset(BiMap::new));
    }

    @Test
    public void linkedListCopiesPreserveCompactRunsAndCheckTheWholeSizeFirst() {
        final Object first = new Object();
        final Object last = new Object();
        final Multiset<Object> counts = new Multiset<>(LinkedHashMap.class);
        counts.add(first, 2);
        counts.add(null, 3);
        counts.add(last);

        final LinkedList<Object> values = N.newLinkedList(ImmutableCollection.wrap(counts));
        assertEquals(Arrays.asList(first, first, null, null, null, last), values);
        values.removeFirst();
        assertEquals(2, counts.count(first));
        assertEquals(Arrays.asList(null, null, null), N.newLinkedList(Collections.nCopies(3, null)));
        assertEquals(List.of(first, first), N.newLinkedList(ImmutableList.wrap(Collections.nCopies(2, first)).reversed()));

        counts.add(new Object(), Integer.MAX_VALUE);
        assertThrows(IllegalStateException.class, () -> N.newLinkedList(counts));
        assertThrows(ArithmeticException.class, () -> N.newLinkedList(ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, first))));
    }

    @Test
    public void hashSetCopiesDoNotReserveTheEntireReportedSourceSize() {
        final List<Integer> values = List.of(2, 0, 2, 3, 0, 1);
        final Collection<Integer> source = new AbstractCollection<>() {
            @Override
            public Iterator<Integer> iterator() {
                return values.iterator();
            }

            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }
        };

        assertEquals(Set.copyOf(values), N.newHashSet(source));
        assertEquals(Set.copyOf(values), N.newConcurrentHashSet(source));
        assertEquals(List.of(2, 0, 3, 1), new ArrayList<>(N.newLinkedHashSet(source)));
        assertEquals(List.of(2, 0, 3, 1), new ArrayList<>(N.convert(source, new TypeReference<Set<Integer>>() {
        }.type())));
        assertEquals(2, N.convert(source, new TypeReference<Multiset<Integer>>() {
        }.type()).count(2));
    }

    @Test
    public void largeSetCopiesPreserveKeysAndConsumeTheSourceOnce() {
        final List<Integer> data = new ArrayList<>();

        for (int i = 0; i < 32_768; i++) {
            data.add(i % 10_001);
        }

        final Set<Integer> expected = new LinkedHashSet<>(data);
        final int[] calls = { 0 };
        final Collection<Integer> collection = new AbstractCollection<>() {
            @Override
            public Iterator<Integer> iterator() {
                calls[0]++;
                return data.iterator();
            }

            @Override
            public int size() {
                return data.size();
            }
        };

        assertEquals(expected, N.newHashSet(collection));
        assertEquals(expected, N.newConcurrentHashSet(collection));
        assertEquals(new ArrayList<>(expected), new ArrayList<>(N.newLinkedHashSet(collection)));
        assertEquals(new ArrayList<>(expected), new ArrayList<>(ImmutableSet.copyOf(collection)));
        assertEquals(4, calls[0]);
    }

    @Test
    public void testNewArray() {
        String[] arr = CommonUtil.newArray(String.class, 3);
        assertEquals(3, arr.length);
        assertNull(arr[0]);
        assertEquals(10, ((int[]) CommonUtil.newArray(int.class, 10)).length);
        assertEquals(0, ((Object[]) CommonUtil.newArray(Object.class, 0)).length);
        assertThrows(NegativeArraySizeException.class, () -> CommonUtil.newArray(int.class, -1));
        int[][] int2D = CommonUtil.newArray(int.class, 3, 4);
        assertEquals(3, int2D.length);
        assertEquals(4, int2D[0].length);
        String[][][] str3D = CommonUtil.newArray(String.class, 2, 3, 4);
        assertEquals(4, str3D[0][0].length);
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.newArray(null, 10));
        assertThrows(NegativeArraySizeException.class, () -> CommonUtil.newArray(int.class, 5, -1));
    }

    @Test
    public void testNewArray_sharedEmptyArrayAndRejectedComponentType() {
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.newArray(null, 5));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.newArray(Void.TYPE, 1));
        assertThrows(NegativeArraySizeException.class, () -> CommonUtil.newArray(String.class, -1));

        final String[] empty1 = CommonUtil.newArray(String.class, 0);
        final String[] empty2 = CommonUtil.newArray(String.class, 0);
        assertSame(empty1, empty2);
        assertEquals(0, empty1.length);

        final String[] fresh1 = CommonUtil.newArray(String.class, 1);
        final String[] fresh2 = CommonUtil.newArray(String.class, 1);
        assertNotSame(fresh1, fresh2);
    }

    @Test
    public void testNewArrayDeque() {
        ArrayDeque<String> deque = CommonUtil.newArrayDeque();
        assertTrue(deque.isEmpty());
        assertTrue(CommonUtil.newArrayDeque(100).isEmpty());
        ArrayDeque<String> copied = CommonUtil.newArrayDeque(Arrays.asList("a", "b", "c"));
        assertEquals("a", copied.getFirst());
        assertEquals("c", copied.getLast());
    }

    @Test
    public void testNewArrayList() {
        ArrayList<String> empty = CommonUtil.newArrayList();
        empty.add("test");
        assertEquals(1, empty.size());
        assertTrue(CommonUtil.newArrayList(100).isEmpty());
        ArrayList<String> copied = CommonUtil.newArrayList(Arrays.asList("a", "b", "c"));
        assertEquals(Arrays.asList("a", "b", "c"), copied);
        assertTrue(CommonUtil.newArrayList(new ArrayList<>()).isEmpty());
        assertTrue(CommonUtil.newArrayList(null).isEmpty());
    }

    @Test
    public void testNewBiMap() {
        assertTrue(CommonUtil.newBiMap().isEmpty());
        assertTrue(CommonUtil.newBiMap(100).isEmpty());
        assertTrue(CommonUtil.newBiMap(100, 0.75f).isEmpty());
        assertTrue(CommonUtil.newBiMap(LinkedHashMap.class, TreeMap.class).isEmpty());
        assertTrue(CommonUtil.newBiMap(() -> new LinkedHashMap<String, Integer>(), () -> new TreeMap<Integer, String>()).isEmpty());
    }

    @Test
    public void testNewCollection() {
        Collection<String> list = CommonUtil.newCollection(List.class);
        assertTrue(list.isEmpty());
        Collection<String> arrayList = CommonUtil.newCollection(ArrayList.class, 10);
        assertTrue(arrayList instanceof ArrayList);
        assertTrue(CommonUtil.<String> newCollection(Set.class) instanceof Set);
        assertTrue(CommonUtil.newCollection(Queue.class) instanceof Queue);
        assertTrue(CommonUtil.newCollection(LinkedList.class, 5) instanceof LinkedList);
        assertTrue(CommonUtil.newCollection(HashSet.class, 10).isEmpty());
    }

    @Test
    public void testNewConcurrentHashMap() {
        assertTrue(CommonUtil.newConcurrentHashMap() instanceof ConcurrentHashMap);
        assertTrue(CommonUtil.newConcurrentHashMap(100).isEmpty());
        Map<String, Integer> source = new HashMap<>();
        source.put("a", 1);
        source.put("b", 2);
        assertEquals(1, CommonUtil.newConcurrentHashMap(source).get("a").intValue());
    }

    @Test
    public void testNewConcurrentHashSet() {
        Set<String> set = CommonUtil.newConcurrentHashSet();
        set.add("test");
        assertEquals(1, set.size());
        assertTrue(CommonUtil.newConcurrentHashSet(100).isEmpty());
        assertEquals(3, CommonUtil.newConcurrentHashSet(Arrays.asList("a", "b", "c")).size());
    }

    // newDataset

    @Test
    public void testNewDataset() {
        Dataset ds = CommonUtil.newDataset(Arrays.asList("name"), Arrays.asList(new Object[] { "Alice" }));
        assertEquals(1, ds.size());
        Dataset rows = CommonUtil.newDataset(Arrays.asList("name", "age"), Arrays.asList(new Object[] { "John", 30 }, new Object[] { "Jane", 25 }));
        assertEquals(2, rows.size());
        Dataset fromArray = CommonUtil.newDataset(Arrays.asList("name", "age"), new Object[][] { { "John", 30 }, { "Jane", 25 } });
        assertEquals(2, fromArray.size());
        Map<String, Integer> kv = new LinkedHashMap<>();
        kv.put("John", 30);
        kv.put("Jane", 25);
        Dataset fromKv = CommonUtil.newDataset("Name", "Age", kv);
        assertEquals(Arrays.asList("Name", "Age"), fromKv.columnNames());
        Map<String, List<Object>> columns = new LinkedHashMap<>();
        columns.put("name", Arrays.asList("John", "Jane"));
        columns.put("age", Arrays.asList(30, 25));
        Dataset fromCols = CommonUtil.newDataset(columns);
        assertEquals(2, fromCols.size());
        Dataset single = CommonUtil.newDataset("Letter", Arrays.asList("A", "B", "C"));
        assertEquals(1, single.columnCount());
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("source", "beanRows");
        Dataset beanRows = CommonUtil.newDataset(Arrays.asList("name", "age", "missing"),
                Arrays.asList(new DatasetRowBean("Tom", 10), new DatasetRowBean("Jerry", 12)), props);
        assertEquals("beanRows", beanRows.getProperties().get("source"));
        Dataset emptyRows = CommonUtil.newDataset(Arrays.asList("id", "name"), new ArrayList<>(), props);
        assertEquals(0, emptyRows.size());
        List<Map<String, Object>> mapRows = new ArrayList<>();
        Map<String, Object> row1 = new HashMap<>();
        row1.put("name", "Alice");
        row1.put("age", 30);
        mapRows.add(row1);
        Dataset fromMapRows = CommonUtil.newDataset(Arrays.asList("name", "age"), mapRows, null);
        assertEquals(2, fromMapRows.columnCount());
        Dataset fromCollRows = CommonUtil.newDataset(Arrays.asList("x", "y"), Arrays.asList(Arrays.asList("a", 1), Arrays.asList("b", 2)), null);
        assertEquals(2, fromCollRows.size());
    }

    // G027-02: the same-class fast path still reports an unsupported row that follows bean rows
    @Test
    public void testNewDataset_beanRowsThenUnsupportedRowStillThrows() {
        List<Object> rows = Arrays.asList(new DatasetRowBean("Tom", 10), new DatasetRowBean("Ann", 11), "scalar");
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.newDataset(Arrays.asList("name", "age"), rows));
        Dataset single = CommonUtil.newDataset(Arrays.asList("name"), Arrays.asList(new DatasetRowBean("Tom", 10), new DatasetRowBean("Ann", 11)));
        assertEquals(Arrays.asList("Tom", "Ann"), single.getColumn("name"));
    }

    @Test
    public void testNewDataset_EdgeCase() {
        Dataset missing = CommonUtil.newDataset(Arrays.asList("name", "age", "missing"),
                Arrays.asList(new DatasetRowBean("Tom", 10), new DatasetRowBean("Jerry", 12)));
        assertNull(missing.get(0, missing.getColumnIndex("missing")));
        assertEquals("Tom", missing.get(0, missing.getColumnIndex("name")));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.newDataset(Arrays.asList("a", "b"), Arrays.asList((Object) new Object[] { 1, 2, 3 })));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.newDataset(Arrays.asList("a", "b"), Arrays.asList(Arrays.<Object> asList(1, 2, 3))));
        Dataset scalars = CommonUtil.newDataset(Arrays.asList("val"), Arrays.asList("x", "y", "z"));
        assertEquals("y", scalars.get(1, 0));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.newDataset(Arrays.asList("a", "b"), Arrays.asList((Object) "unsupportedScalar")));
        List<Object> withNullRow = new ArrayList<>();
        withNullRow.add(null);
        withNullRow.add(new Object[] { 1, 2 });
        Dataset nullRow = CommonUtil.newDataset(Arrays.asList("a", "b"), withNullRow);
        assertNull(nullRow.get(0, 0));
        assertEquals(1, (int) nullRow.get(1, 0));
        Dataset auto = CommonUtil.newDataset(Arrays.asList(new DatasetRowBean("Tom", 10), new DatasetRowBean("Jerry", 12)));
        assertTrue(auto.columnNames().contains("name"));
        List<Object> firstNull = new ArrayList<>();
        firstNull.add(null);
        firstNull.add("something");
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.newDataset(firstNull));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.newDataset(Arrays.asList((Object) "scalar")));
        Map<String, Integer> m = Collections.singletonMap("Alice", 95);
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.newDataset(null, "Score", m));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.newDataset("", "Score", m));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.newDataset("Name", null, m));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.newDataset("Name", "Name", m));
        Map<String, Integer> scores = new LinkedHashMap<>();
        scores.put("Alice", 95);
        scores.put("Bob", 87);
        Dataset kv = CommonUtil.newDataset("Name", "Score", scores);
        assertEquals("Alice", kv.get(0, kv.getColumnIndex("Name")));
        Map<String, List<Object>> ragged = new LinkedHashMap<>();
        ragged.put("Name", Arrays.<Object> asList("Alice", "Bob", "Charlie"));
        ragged.put("City", Arrays.<Object> asList("NYC", "LA"));
        Dataset padded = CommonUtil.newDataset(ragged);
        assertNull(padded.get(2, padded.getColumnIndex("City")));
        assertEquals("Charlie", padded.get(2, padded.getColumnIndex("Name")));
    }

    @Test
    public void datasetColumnsCopyCompactOccurrencesIntoIndependentStorage() {
        final Object first = new Object();
        final Object last = new Object();
        final Multiset<Object> values = new Multiset<>(LinkedHashMap.class);
        values.add(first, 256);
        values.add(null, 258);
        values.add(last, 1_535);

        final Map<String, Collection<?>> columns = new LinkedHashMap<>();
        columns.put("a", values);
        columns.put("b", values);
        columns.put("short", Collections.nCopies(2, last));
        final Dataset data = N.newDataset(columns);
        assertEquals(2_049, data.size());
        assertSame(first, data.get(255, 0));
        assertNull(data.get(256, 0));
        assertNull(data.get(513, 0));
        assertSame(last, data.get(514, 0));
        assertSame(last, data.get(2_048, 0));
        assertSame(last, data.get(1, 2));
        assertNull(data.get(2, 2));

        data.set(0, 0, last);
        assertSame(first, data.get(0, 1));
        assertSame(first, values.iterator().next());
        values.clear();
        assertSame(first, data.get(0, 1));

        // Keep the dimension error ahead of materialization.
        assertThrows(IllegalArgumentException.class, () -> N.newDataset("huge", Collections.nCopies(Integer.MAX_VALUE, first)));
    }

    @Test
    public void customDatasetColumnsKeepTheirSnapshotProtocol() {
        final List<String> calls = new ArrayList<>();
        final Collection<String> values = new AbstractCollection<>() {
            @Override
            public int size() {
                calls.add("size");
                return 2;
            }

            @Override
            public Object[] toArray() {
                calls.add("snapshot");
                return new Object[] { "a", "b" };
            }

            @Override
            public Iterator<String> iterator() {
                throw new AssertionError("Use the collection's own snapshot");
            }
        };
        assertEquals(List.of("a", "b"), N.newDataset("column", values).getColumn("column"));
        assertEquals(List.of("size", "snapshot"), calls);
    }

    @Test
    public void compactDatasetColumnsDoNotAllocateASecondOccurrenceArray() {
        final int n = 262_144;
        final Multiset<Integer> counts = new Multiset<>();
        counts.add(3, n);
        final List<Integer> copies = Collections.nCopies(n, 5);

        for (final Collection<Integer> column : List.<Collection<Integer>> of(copies, counts)) {
            // Warm both paths before comparing against one materialization on this VM.
            assertEquals(n, N.newArrayList(column).size());
            assertEquals(n, N.newDataset("column", column).size());

            if (java.lang.management.ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean counter
                    && counter.isThreadAllocatedMemorySupported() && counter.isThreadAllocatedMemoryEnabled() && !Thread.currentThread().isVirtual()) {
                final long start = counter.getCurrentThreadAllocatedBytes();
                final List<Integer> list = N.newArrayList(column);
                final long middle = counter.getCurrentThreadAllocatedBytes();
                final Dataset data = N.newDataset("column", column);
                final long end = counter.getCurrentThreadAllocatedBytes();
                final long overhead = (end - middle) - (middle - start);

                assertEquals(list.getLast(), data.get(n - 1, 0));
                // Even compressed references would need at least one extra MiB for a second array.
                assertTrue(overhead < 512 * 1024, "Additional bytes for one dataset column: " + overhead);
            }
        }
    }

    // G027-02: bean metadata is resolved once per run of same-class rows; mixed classes, maps, nulls and missing columns keep their values
    @Test
    public void testNewDataset_mixedBeanClassRowsKeepPerRowValues() {
        Map<String, Object> mapRow = new LinkedHashMap<>();
        mapRow.put("name", "Map");
        mapRow.put("score", 5);
        List<Object> rows = Arrays.asList(new DatasetRowBean("Tom", 10), new DatasetRowBean("Ann", 11), new G027AltRowBean("Bob", 7), mapRow, null,
                new DatasetRowBean("Zed", 12), new G027AltRowBean("Eve", 8), new G027AltRowBean("Kim", 9), new DatasetRowBean("Lou", 13));
        G027AltRowBean.nameReads = 0;
        Dataset ds = CommonUtil.newDataset(Arrays.asList("name", "age", "score", "missing"), rows);
        assertEquals(3, G027AltRowBean.nameReads);
        assertEquals(Arrays.asList("name", "age", "score", "missing"), ds.columnNames());
        assertEquals(9, ds.size());
        assertEquals(Arrays.asList("Tom", "Ann", "Bob", "Map", null, "Zed", "Eve", "Kim", "Lou"), ds.getColumn("name"));
        assertEquals(Arrays.asList(10, 11, null, null, null, 12, null, null, 13), ds.getColumn("age"));
        assertEquals(Arrays.asList(null, null, 7, 5, null, null, 8, 9, null), ds.getColumn("score"));
        assertEquals(Arrays.asList(null, null, null, null, null, null, null, null, null), ds.getColumn("missing"));
    }

    @Test
    public void testNewEmptyDataset() {
        Dataset empty = CommonUtil.newEmptyDataset();
        assertTrue(empty.isEmpty());
        assertEquals(0, empty.columnCount());
        List<String> cols = Arrays.asList("col1", "col2", "col3");
        Dataset named = CommonUtil.newEmptyDataset(cols);
        assertEquals(3, named.columnCount());
        assertEquals(cols, named.columnNames());
        Map<String, Object> props = new HashMap<>();
        props.put("key", "value");
        Dataset withProps = CommonUtil.newEmptyDataset(Arrays.asList("col1", "col2"), props);
        assertEquals("value", withProps.getProperties().get("key"));
    }

    @Test
    public void testNewEntry() {
        Map.Entry<String, Integer> entry = CommonUtil.newEntry("key", 100);
        assertEquals("key", entry.getKey());
        assertEquals(Integer.valueOf(100), entry.getValue());
        Map.Entry<String, Integer> immutable = CommonUtil.newImmutableEntry("key", 100);
        assertThrows(UnsupportedOperationException.class, () -> immutable.setValue(200));
    }

    @Test
    public void testNewHashMap() {
        Map<String, Integer> map = CommonUtil.newHashMap();
        map.put("a", 1);
        assertEquals(1, map.size());
        assertTrue(CommonUtil.newHashMap(100).isEmpty());
        Map<String, Integer> source = new HashMap<>();
        source.put("a", 1);
        source.put("b", 2);
        assertEquals(2, CommonUtil.newHashMap(source).size());
        Map<Character, String> extracted = CommonUtil.newHashMap(Arrays.asList("alice", "bob"), s -> s.charAt(0));
        assertEquals("alice", extracted.get('a'));
        assertTrue(CommonUtil.newHashMap(Collections.<String> emptyList(), s -> s).isEmpty());
    }

    @Test
    public void testNewHashSet() {
        Set<String> set = CommonUtil.newHashSet();
        set.add("test");
        assertEquals(1, set.size());
        assertTrue(CommonUtil.newHashSet(100).isEmpty());
        Set<String> copied = CommonUtil.newHashSet(Arrays.asList("a", "b", "c", "a"));
        assertEquals(3, copied.size());
        assertTrue(CommonUtil.newHashSet(null).isEmpty());
    }

    @Test
    public void testNewIdentityHashMap() {
        assertTrue(CommonUtil.newIdentityHashMap().isEmpty());
        assertTrue(CommonUtil.newIdentityHashMap(100).isEmpty());
        Map<String, Integer> source = new HashMap<>();
        source.put("a", 1);
        source.put("b", 2);
        assertEquals(2, CommonUtil.newIdentityHashMap(source).size());
        IdentityHashMap<String, Integer> typed = CommonUtil.newIdentityHashMap();
        assertNotNull(typed);
    }

    @Test
    public void testNewInstance() {
        assertEquals("", CommonUtil.newInstance(String.class));
        assertTrue(CommonUtil.newInstance(ArrayList.class).isEmpty());
        assertTrue(CommonUtil.newInstance(List.class).isEmpty());
        assertTrue(CommonUtil.newInstance(Map.class).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.newInstance(Number.class));
        assertNotNull(CommonUtil.newInstance(NewInstanceTopOuter.Mid.Leaf.class));
        assertNotNull(CommonUtil.newInstance(NewInstanceTopOuter.Mid.class));
    }

    @Test
    public void testNewLinkedHashMap() {
        Map<String, Integer> map = CommonUtil.newLinkedHashMap();
        assertTrue(map instanceof LinkedHashMap);
        assertTrue(CommonUtil.newLinkedHashMap(100) instanceof LinkedHashMap);
        Map<String, Integer> source = new LinkedHashMap<>();
        source.put("a", 1);
        source.put("b", 2);
        source.put("c", 3);
        Iterator<String> iter = CommonUtil.newLinkedHashMap(source).keySet().iterator();
        assertEquals("a", iter.next());
        assertEquals("b", iter.next());
        assertEquals("c", iter.next());
        assertEquals(2, CommonUtil.newLinkedHashMap(Arrays.asList("alice", "bob"), s -> s.charAt(0)).size());
        assertTrue(CommonUtil.newLinkedHashMap(Collections.<String> emptyList(), s -> s).isEmpty());
    }

    @Test
    public void testNewLinkedHashSet() {
        Set<String> set = CommonUtil.newLinkedHashSet();
        assertTrue(set instanceof LinkedHashSet);
        assertTrue(CommonUtil.newLinkedHashSet(100) instanceof LinkedHashSet);
        Set<String> copied = CommonUtil.newLinkedHashSet(Arrays.asList("a", "b", "c"));
        Iterator<String> iter = copied.iterator();
        assertEquals("a", iter.next());
        assertEquals("b", iter.next());
        assertEquals("c", iter.next());
    }

    @Test
    public void testNewLinkedList() {
        LinkedList<String> list = CommonUtil.newLinkedList();
        list.add("test");
        assertEquals(1, list.size());
        LinkedList<String> copied = CommonUtil.newLinkedList(Arrays.asList("a", "b", "c"));
        assertEquals("a", copied.getFirst());
        assertEquals("c", copied.getLast());
        assertTrue(CommonUtil.newLinkedList(null).isEmpty());
    }

    @Test
    public void testNewMap() {
        assertTrue(CommonUtil.newMap(Map.class).isEmpty());
        assertTrue(CommonUtil.newMap(HashMap.class) instanceof HashMap);
        assertTrue(CommonUtil.newMap(TreeMap.class) instanceof TreeMap);
        Map<String, Integer> sized = CommonUtil.newMap(HashMap.class, 10);
        sized.put("test", 1);
        assertEquals(1, sized.size());
        assertTrue(CommonUtil.newMap(LinkedHashMap.class, 10) instanceof LinkedHashMap);
    }

    @Test
    public void testNewMultimap() {
        assertTrue(CommonUtil.newMultimap(HashMap::new, ArrayList::new).isEmpty());
        assertTrue(CommonUtil.newListMultimap().isEmpty());
        assertTrue(CommonUtil.newListMultimap(100).isEmpty());
        assertTrue(CommonUtil.newListMultimap(LinkedHashMap.class).isEmpty());
        Map<String, Integer> source = new HashMap<>();
        source.put("a", 1);
        source.put("b", 2);
        assertEquals(2, CommonUtil.newListMultimap(source).totalValueCount());
        ListMultimap<Character, String> byFirst = CommonUtil.newListMultimap(Arrays.asList("apple", "banana", "avocado"), s -> s.charAt(0));
        assertEquals(2, byFirst.get('a').size());
        ListMultimap<Character, Integer> lengths = CommonUtil.newListMultimap(Arrays.asList("apple", "banana"), s -> s.charAt(0), String::length);
        assertEquals(5, (int) lengths.get('a').get(0));
        assertTrue(CommonUtil.newLinkedListMultimap().isEmpty());
        assertTrue(CommonUtil.newLinkedListMultimap(100).isEmpty());
        assertEquals(2, CommonUtil.newLinkedListMultimap(source).totalValueCount());
        assertTrue(CommonUtil.newSortedListMultimap().isEmpty());
        ListMultimap<String, Integer> sorted = CommonUtil.newSortedListMultimap(new HashMap<String, Integer>() {
            {
                put("b", 2);
                put("a", 1);
                put("c", 3);
            }
        });
        Iterator<String> keys = sorted.keySet().iterator();
        assertEquals("a", keys.next());
        assertEquals("b", keys.next());
        assertEquals("c", keys.next());
    }

    @Test
    public void testNewMultiset() {
        assertTrue(CommonUtil.newMultiset().isEmpty());
        assertTrue(CommonUtil.newMultiset(100).isEmpty());
        assertTrue(CommonUtil.newMultiset(LinkedHashMap.class).isEmpty());
        assertTrue(CommonUtil.newMultiset(() -> new TreeMap<String, MutableInt>()).isEmpty());
        Multiset<String> ms = CommonUtil.newMultiset(Arrays.asList("a", "b", "a", "c", "b", "a"));
        assertEquals(6, ms.size());
        assertEquals(3, ms.getCount("a"));
    }

    @Test
    public void testNewProxyInstance() {
        java.util.function.Function<String, String> func = s -> s.toUpperCase();
        Object proxy = CommonUtil.newProxyInstance(new Class<?>[] { java.util.function.Function.class }, (p, method, args) -> {
            if (method.getName().equals("apply")) {
                return func.apply((String) args[0]);
            }
            return null;
        });
        assertNotNull(proxy);
        assertNotNull(CommonUtil.newProxyInstance(Runnable.class, (p, method, args) -> null));
    }

    @Test
    public void testNewSetFromMap() {
        Map<String, Boolean> map = new HashMap<>();
        Set<String> set = CommonUtil.newSetFromMap(map);
        set.add("test");
        assertTrue(map.containsKey("test"));
    }

    @Test
    public void testNewSetMultimap() {
        assertTrue(CommonUtil.newSetMultimap().isEmpty());
        assertTrue(CommonUtil.newSetMultimap(100).isEmpty());
        assertTrue(CommonUtil.newSetMultimap(LinkedHashMap.class).isEmpty());
        Map<String, Integer> source = new LinkedHashMap<>();
        source.put("a", 1);
        source.put("b", 2);
        SetMultimap<String, Integer> fromMap = CommonUtil.newSetMultimap(source);
        assertTrue(fromMap.get("a").contains(1));
        SetMultimap<Character, String> byFirst = CommonUtil.newSetMultimap(Arrays.asList("apple", "avocado", "banana"), w -> w.charAt(0));
        assertEquals(2, byFirst.get('a').size());
        SetMultimap<Character, Integer> lengths = CommonUtil.newSetMultimap(Arrays.asList("apple", "avocado", "banana"), w -> w.charAt(0), String::length);
        assertTrue(lengths.get('a').contains(5));
        assertTrue(lengths.get('a').contains(7));
        assertTrue(CommonUtil.newLinkedSetMultimap().isEmpty());
        assertTrue(CommonUtil.newLinkedSetMultimap(100).isEmpty());
        assertEquals(2, CommonUtil.newLinkedSetMultimap(source).totalValueCount());
        assertTrue(CommonUtil.newSortedSetMultimap().isEmpty());
        SetMultimap<String, Integer> sorted = CommonUtil.newSortedSetMultimap(new HashMap<String, Integer>() {
            {
                put("b", 2);
                put("a", 1);
                put("c", 3);
            }
        });
        Iterator<String> keys = sorted.keySet().iterator();
        assertEquals("a", keys.next());
        assertEquals("b", keys.next());
        assertEquals("c", keys.next());
    }

    @Test
    public void testNewTreeMap() {
        TreeMap<String, Integer> map = CommonUtil.newTreeMap();
        map.put("b", 2);
        map.put("a", 1);
        map.put("c", 3);
        assertEquals("a", map.firstKey());
        TreeMap<String, Integer> reverse = CommonUtil.newTreeMap((Comparator<String>) (a, b) -> b.compareTo(a));
        reverse.put("a", 1);
        reverse.put("c", 3);
        assertEquals("c", reverse.firstKey());
        Map<String, Integer> source = new HashMap<>();
        source.put("b", 2);
        source.put("a", 1);
        assertEquals("a", CommonUtil.newTreeMap(source).firstKey());
        assertTrue(CommonUtil.newTreeMap((java.util.SortedMap<String, Integer>) null).isEmpty());
    }

    @Test
    public void testNewTreeSet() {
        TreeSet<String> set = CommonUtil.newTreeSet();
        set.add("b");
        set.add("a");
        set.add("c");
        assertEquals("a", set.first());
        TreeSet<String> reverse = CommonUtil.newTreeSet((a, b) -> b.compareTo(a));
        reverse.addAll(Arrays.asList("a", "b", "c"));
        assertEquals("c", reverse.first());
        TreeSet<String> copied = CommonUtil.newTreeSet(Arrays.asList("b", "a", "c"));
        assertEquals("a", copied.first());
        SortedSet<String> source = new TreeSet<>(Arrays.asList("b", "a", "c"));
        assertEquals("c", CommonUtil.newTreeSet(source).last());
        assertTrue(CommonUtil.newTreeSet((SortedSet<String>) null).isEmpty());
    }

    @Test
    public void testNewCollections_negativeExpectedSizeIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.newHashSet(-1));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.newLinkedHashSet(-1));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.newHashMap(-1));
        assertThrows(IllegalArgumentException.class, () -> CommonUtil.newLinkedHashMap(-1));

        assertEquals(0, CommonUtil.newHashSet(0).size());
        assertEquals(0, CommonUtil.newLinkedHashSet(0).size());
        assertEquals(0, CommonUtil.newHashMap(0).size());
        assertEquals(0, CommonUtil.newLinkedHashMap(0).size());
    }

    // Accessor-based on purpose: this fixture observes getter/setter calls, and properties are read and written
    // through their fields unless @AccessFieldByMethod says otherwise (in both the reflective and the ASM mode).
    @AccessFieldByMethod
    public static class G027AltRowBean {
        static int nameReads;
        private String name;
        private int score;

        public G027AltRowBean() {
        }

        G027AltRowBean(String name, int score) {
            this.name = name;
            this.score = score;
        }

        public String getName() {
            nameReads++;
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public int getScore() {
            return score;
        }

        public void setScore(int score) {
            this.score = score;
        }
    }

    // ---- perf review 2026-09-26 G027 end ----

}
