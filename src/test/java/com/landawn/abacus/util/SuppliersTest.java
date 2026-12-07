package com.landawn.abacus.util;

import java.io.Serializable;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.NavigableSet;
import java.util.NoSuchElementException;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.RandomAccess;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ConcurrentNavigableMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.function.Supplier;

public class SuppliersTest extends TestBase {

    // --- of(Supplier) ---

    @Test
    public void testOfSupplier() {
        Supplier<String> original = () -> "hello";
        Supplier<String> result = Suppliers.of(original);
        Assertions.assertSame(original, result);
        Assertions.assertEquals("hello", result.get());
    }

    // --- of(A, Function) ---

    @Test
    public void testOfWithFunction() {
        String input = "Hello";
        Supplier<String> supplier = Suppliers.of(input, s -> s.toUpperCase());
        Assertions.assertEquals("HELLO", supplier.get());
        Assertions.assertEquals("HELLO", supplier.get());

        Supplier<Integer> lengthSupplier = Suppliers.of("test", String::length);
        Assertions.assertEquals(4, lengthSupplier.get());
    }

    @Test
    public void testOfWithFunction_NullInput() {
        Supplier<String> supplier = Suppliers.of(null, s -> "result");
        Assertions.assertEquals("result", supplier.get());
    }

    @Test
    public void testOfCollections() {
        List<String> list = Suppliers.<String> ofList().get();
        Assertions.assertNotNull(list);
        Assertions.assertTrue(list instanceof ArrayList);
        Assertions.assertTrue(list.isEmpty());

        LinkedList<Integer> linkedList = Suppliers.<Integer> ofLinkedList().get();
        Assertions.assertNotNull(linkedList);
        Assertions.assertTrue(linkedList.isEmpty());

        Set<String> set = Suppliers.<String> ofSet().get();
        Assertions.assertNotNull(set);
        Assertions.assertTrue(set instanceof HashSet);
        Assertions.assertTrue(set.isEmpty());

        Set<String> linkedHashSet = Suppliers.<String> ofLinkedHashSet().get();
        Assertions.assertNotNull(linkedHashSet);
        Assertions.assertTrue(linkedHashSet instanceof LinkedHashSet);

        TreeSet<String> treeSet = Suppliers.<String> ofTreeSet().get();
        Assertions.assertNotNull(treeSet);
        Assertions.assertTrue(treeSet.isEmpty());

        SortedSet<String> sortedSet = Suppliers.<String> ofSortedSet().get();
        Assertions.assertNotNull(sortedSet);
        Assertions.assertTrue(sortedSet instanceof TreeSet);

        NavigableSet<String> navigableSet = Suppliers.<String> ofNavigableSet().get();
        Assertions.assertNotNull(navigableSet);
        Assertions.assertTrue(navigableSet instanceof TreeSet);
    }

    @Test
    public void testOfQueuesAndDeques() {
        Queue<String> queue = Suppliers.<String> ofQueue().get();
        Assertions.assertNotNull(queue);
        Assertions.assertTrue(queue instanceof LinkedList);
        Assertions.assertTrue(queue.isEmpty());

        Deque<String> deque = Suppliers.<String> ofDeque().get();
        Assertions.assertNotNull(deque);
        Assertions.assertTrue(deque instanceof LinkedList);

        ArrayDeque<String> arrayDeque = Suppliers.<String> ofArrayDeque().get();
        Assertions.assertNotNull(arrayDeque);
        Assertions.assertTrue(arrayDeque.isEmpty());

        LinkedBlockingQueue<String> lbq = Suppliers.<String> ofLinkedBlockingQueue().get();
        Assertions.assertNotNull(lbq);
        Assertions.assertTrue(lbq.isEmpty());

        LinkedBlockingDeque<String> lbd = Suppliers.<String> ofLinkedBlockingDeque().get();
        Assertions.assertNotNull(lbd);
        Assertions.assertTrue(lbd.isEmpty());

        ConcurrentLinkedQueue<String> clq = Suppliers.<String> ofConcurrentLinkedQueue().get();
        Assertions.assertNotNull(clq);
        Assertions.assertTrue(clq.isEmpty());

        PriorityQueue<String> pq = Suppliers.<String> ofPriorityQueue().get();
        Assertions.assertNotNull(pq);
        Assertions.assertTrue(pq.isEmpty());
    }

    @Test
    public void testOfSpecialCollections() {
        BiMap<String, Integer> biMap = Suppliers.<String, Integer> ofBiMap().get();
        Assertions.assertNotNull(biMap);
        Assertions.assertTrue(biMap.isEmpty());

        Multiset<String> multiset = Suppliers.<String> ofMultiset().get();
        Assertions.assertNotNull(multiset);
        Assertions.assertTrue(multiset.isEmpty());

        Multiset<String> linkedMultiset = Suppliers.<String> ofMultiset(LinkedHashMap.class).get();
        Assertions.assertNotNull(linkedMultiset);
        Assertions.assertTrue(linkedMultiset.isEmpty());

        Multiset<String> customMultiset = Suppliers.<String> ofMultiset(TreeMap::new).get();
        Assertions.assertNotNull(customMultiset);
        Assertions.assertTrue(customMultiset.isEmpty());
    }

    @Test
    public void testOfMultimaps() {
        ListMultimap<String, Integer> listMultimap = Suppliers.<String, Integer> ofListMultimap().get();
        Assertions.assertNotNull(listMultimap);
        Assertions.assertTrue(listMultimap.isEmpty());

        SetMultimap<String, Integer> setMultimap = Suppliers.<String, Integer> ofSetMultimap().get();
        Assertions.assertNotNull(setMultimap);
        Assertions.assertTrue(setMultimap.isEmpty());

        ListMultimap<String, Integer> customListMultimap = Suppliers.<String, Integer> ofListMultimap(TreeMap.class).get();
        Assertions.assertNotNull(customListMultimap);

        SetMultimap<String, Integer> customSetMultimap = Suppliers.<String, Integer> ofSetMultimap(LinkedHashMap.class).get();
        Assertions.assertNotNull(customSetMultimap);

        ListMultimap<String, Integer> typedListMultimap = Suppliers.<String, Integer> ofListMultimap(HashMap.class, ArrayList.class).get();
        Assertions.assertNotNull(typedListMultimap);

        SetMultimap<String, Integer> typedSetMultimap = Suppliers.<String, Integer> ofSetMultimap(TreeMap.class, TreeSet.class).get();
        Assertions.assertNotNull(typedSetMultimap);

        ListMultimap<String, Integer> supplierListMultimap = Suppliers.<String, Integer> ofListMultimap(HashMap::new, ArrayList::new).get();
        Assertions.assertNotNull(supplierListMultimap);

        SetMultimap<String, Integer> supplierSetMultimap = Suppliers.<String, Integer> ofSetMultimap(LinkedHashMap::new, HashSet::new).get();
        Assertions.assertNotNull(supplierSetMultimap);

        Multimap<String, Integer, List<Integer>> generalMultimap = Suppliers.<String, Integer, List<Integer>> ofMultimap(TreeMap::new, ArrayList::new).get();
        Assertions.assertNotNull(generalMultimap);
    }

    @Test
    public void testOfMaps() {
        Map<String, Object> map = Suppliers.<String, Object> ofMap().get();
        Assertions.assertNotNull(map);
        Assertions.assertTrue(map instanceof HashMap);
        Assertions.assertTrue(map.isEmpty());

        Map<String, Object> linkedHashMap = Suppliers.<String, Object> ofLinkedHashMap().get();
        Assertions.assertNotNull(linkedHashMap);
        Assertions.assertTrue(linkedHashMap instanceof LinkedHashMap);

        IdentityHashMap<String, Object> identityHashMap = Suppliers.<String, Object> ofIdentityHashMap().get();
        Assertions.assertNotNull(identityHashMap);
        Assertions.assertTrue(identityHashMap.isEmpty());

        TreeMap<String, Object> treeMap = Suppliers.<String, Object> ofTreeMap().get();
        Assertions.assertNotNull(treeMap);
        Assertions.assertTrue(treeMap.isEmpty());

        SortedMap<String, Object> sortedMap = Suppliers.<String, Object> ofSortedMap().get();
        Assertions.assertNotNull(sortedMap);
        Assertions.assertTrue(sortedMap instanceof TreeMap);

        NavigableMap<String, Object> navigableMap = Suppliers.<String, Object> ofNavigableMap().get();
        Assertions.assertNotNull(navigableMap);
        Assertions.assertTrue(navigableMap instanceof TreeMap);

        ConcurrentMap<String, Object> concurrentMap = Suppliers.<String, Object> ofConcurrentMap().get();
        Assertions.assertNotNull(concurrentMap);
        Assertions.assertTrue(concurrentMap instanceof ConcurrentHashMap);

        ConcurrentHashMap<String, Object> concurrentHashMap = Suppliers.<String, Object> ofConcurrentHashMap().get();
        Assertions.assertNotNull(concurrentHashMap);
        Assertions.assertTrue(concurrentHashMap.isEmpty());

        ConcurrentNavigableMap<String, Object> concurrentNavigableMap = Suppliers.<String, Object> ofConcurrentNavigableMap().get();
        Assertions.assertNotNull(concurrentNavigableMap);
        Assertions.assertTrue(concurrentNavigableMap instanceof ConcurrentSkipListMap);

        Map<String, Object> concurrentMapFromType = Suppliers.<String, Object> ofMap(ConcurrentMap.class).get();
        Assertions.assertTrue(concurrentMapFromType instanceof ConcurrentHashMap);

        Map<String, Object> concurrentNavigableMapFromType = Suppliers.<String, Object> ofMap(ConcurrentNavigableMap.class).get();
        Assertions.assertTrue(concurrentNavigableMapFromType instanceof ConcurrentSkipListMap);

        Map<String, Object> concurrentSkipListMapFromType = Suppliers.<String, Object> ofMap(ConcurrentSkipListMap.class).get();
        Assertions.assertTrue(concurrentSkipListMapFromType instanceof ConcurrentSkipListMap);
    }

    @Test
    public void testOfSupplier_ReturnsSameInstance() {
        Supplier<String> original = () -> "hello";
        Supplier<String> result = Suppliers.of(original);
        Assertions.assertSame(original, result);
    }

    // --- ofInstance ---

    @Test
    public void testOfInstance() {
        String str = "constant";
        Supplier<String> strSupplier = Suppliers.ofInstance(str);
        Assertions.assertEquals("constant", strSupplier.get());
        Assertions.assertSame(str, strSupplier.get());

        Supplier<Object> nullSupplier = Suppliers.ofInstance(null);
        Assertions.assertNull(nullSupplier.get());
    }

    @Test
    public void testOfInstance_ReturnsSameInstance() {
        Object obj = new Object();
        Supplier<Object> supplier = Suppliers.ofInstance(obj);
        Assertions.assertSame(obj, supplier.get());
        Assertions.assertSame(supplier.get(), supplier.get());
    }

    @Test
    public void testOfInstance_Null() {
        Supplier<Object> supplier = Suppliers.ofInstance(null);
        Assertions.assertNull(supplier.get());
        Assertions.assertNull(supplier.get());
    }

    @Test
    public void testOfUuid_UniqueEachTime() {
        Supplier<String> uuidSupplier = Suppliers.ofUuid();
        java.util.Set<String> uuids = new java.util.HashSet<>();
        for (int i = 0; i < 100; i++) {
            uuids.add(uuidSupplier.get());
        }
        Assertions.assertEquals(100, uuids.size());
    }

    // --- ofUuid ---

    @Test
    public void testOfUUID() {
        Supplier<String> uuidSupplier = Suppliers.ofUuid();
        String uuid1 = uuidSupplier.get();
        String uuid2 = uuidSupplier.get();

        Assertions.assertNotNull(uuid1);
        Assertions.assertNotNull(uuid2);
        Assertions.assertNotEquals(uuid1, uuid2);
        Assertions.assertEquals(36, uuid1.length());
    }

    @Test
    public void testOfUuidWithoutHyphens_Format() {
        Supplier<String> guidSupplier = Suppliers.ofUuidWithoutHyphens();
        String guid = guidSupplier.get();
        Assertions.assertNotNull(guid);
        Assertions.assertEquals(32, guid.length());
        Assertions.assertFalse(guid.contains("-"));
        // All characters should be hex digits
        Assertions.assertTrue(guid.matches("[0-9a-f]+"));
    }

    @Test
    public void testOfEmptyCharArray() {
        Assertions.assertArrayEquals(new char[0], Suppliers.ofEmptyCharArray().get());
        Assertions.assertSame(Suppliers.ofEmptyCharArray().get(), Suppliers.ofEmptyCharArray().get());
    }

    @Test
    public void testOfEmptyByteArray() {
        Assertions.assertArrayEquals(new byte[0], Suppliers.ofEmptyByteArray().get());
        Assertions.assertSame(Suppliers.ofEmptyByteArray().get(), Suppliers.ofEmptyByteArray().get());
    }

    @Test
    public void testOfEmptyShortArray() {
        Assertions.assertArrayEquals(new short[0], Suppliers.ofEmptyShortArray().get());
        Assertions.assertSame(Suppliers.ofEmptyShortArray().get(), Suppliers.ofEmptyShortArray().get());
    }

    @Test
    public void testOfEmptyIntArray() {
        Assertions.assertArrayEquals(new int[0], Suppliers.ofEmptyIntArray().get());
        Assertions.assertSame(Suppliers.ofEmptyIntArray().get(), Suppliers.ofEmptyIntArray().get());
    }

    @Test
    public void testOfEmptyLongArray() {
        Assertions.assertArrayEquals(new long[0], Suppliers.ofEmptyLongArray().get());
        Assertions.assertSame(Suppliers.ofEmptyLongArray().get(), Suppliers.ofEmptyLongArray().get());
    }

    @Test
    public void testOfEmptyFloatArray() {
        Assertions.assertArrayEquals(new float[0], Suppliers.ofEmptyFloatArray().get(), 0.0f);
        Assertions.assertSame(Suppliers.ofEmptyFloatArray().get(), Suppliers.ofEmptyFloatArray().get());
    }

    @Test
    public void testOfEmptyDoubleArray() {
        Assertions.assertArrayEquals(new double[0], Suppliers.ofEmptyDoubleArray().get(), 0.0);
        Assertions.assertSame(Suppliers.ofEmptyDoubleArray().get(), Suppliers.ofEmptyDoubleArray().get());
    }

    @Test
    public void testOfEmptyStringArray() {
        Assertions.assertArrayEquals(new String[0], Suppliers.ofEmptyStringArray().get());
        Assertions.assertSame(Suppliers.ofEmptyStringArray().get(), Suppliers.ofEmptyStringArray().get());
    }

    // --- ofEmptyBooleanArray through ofEmptyObjectArray ---

    @Test
    public void testOfEmptyBooleanArray() {
        Assertions.assertArrayEquals(new boolean[0], Suppliers.ofEmptyBooleanArray().get());
        Assertions.assertSame(Suppliers.ofEmptyBooleanArray().get(), Suppliers.ofEmptyBooleanArray().get());
    }

    @Test
    public void testOfEmptyObjectArray() {
        Assertions.assertArrayEquals(new Object[0], Suppliers.ofEmptyObjectArray().get());
        Assertions.assertSame(Suppliers.ofEmptyObjectArray().get(), Suppliers.ofEmptyObjectArray().get());
    }

    // --- ofEmptyString ---

    @Test
    public void testOfEmptyString() {
        Supplier<String> emptyStringSupplier = Suppliers.ofEmptyString();
        Assertions.assertEquals("", emptyStringSupplier.get());
        Assertions.assertSame(emptyStringSupplier.get(), emptyStringSupplier.get());
    }

    @Test
    public void testOfCharList() {
        CharList charList = Suppliers.ofCharList().get();
        Assertions.assertNotNull(charList);
        Assertions.assertTrue(charList.isEmpty());
        Assertions.assertNotSame(Suppliers.ofCharList().get(), Suppliers.ofCharList().get());
    }

    @Test
    public void testOfByteList() {
        ByteList byteList = Suppliers.ofByteList().get();
        Assertions.assertNotNull(byteList);
        Assertions.assertTrue(byteList.isEmpty());
        Assertions.assertNotSame(Suppliers.ofByteList().get(), Suppliers.ofByteList().get());
    }

    @Test
    public void testOfShortList() {
        ShortList shortList = Suppliers.ofShortList().get();
        Assertions.assertNotNull(shortList);
        Assertions.assertTrue(shortList.isEmpty());
        Assertions.assertNotSame(Suppliers.ofShortList().get(), Suppliers.ofShortList().get());
    }

    @Test
    public void testOfIntList() {
        IntList intList = Suppliers.ofIntList().get();
        Assertions.assertNotNull(intList);
        Assertions.assertTrue(intList.isEmpty());
        Assertions.assertNotSame(Suppliers.ofIntList().get(), Suppliers.ofIntList().get());
    }

    @Test
    public void testOfLongList() {
        LongList longList = Suppliers.ofLongList().get();
        Assertions.assertNotNull(longList);
        Assertions.assertTrue(longList.isEmpty());
        Assertions.assertNotSame(Suppliers.ofLongList().get(), Suppliers.ofLongList().get());
    }

    @Test
    public void testOfFloatList() {
        FloatList floatList = Suppliers.ofFloatList().get();
        Assertions.assertNotNull(floatList);
        Assertions.assertTrue(floatList.isEmpty());
        Assertions.assertNotSame(Suppliers.ofFloatList().get(), Suppliers.ofFloatList().get());
    }

    // --- ofBooleanList through ofDoubleList ---

    @Test
    public void testOfBooleanList() {
        BooleanList boolList = Suppliers.ofBooleanList().get();
        Assertions.assertNotNull(boolList);
        Assertions.assertTrue(boolList.isEmpty());
        Assertions.assertNotSame(Suppliers.ofBooleanList().get(), Suppliers.ofBooleanList().get());
    }

    @Test
    public void testOfDoubleList() {
        DoubleList doubleList = Suppliers.ofDoubleList().get();
        Assertions.assertNotNull(doubleList);
        Assertions.assertTrue(doubleList.isEmpty());
        Assertions.assertNotSame(Suppliers.ofDoubleList().get(), Suppliers.ofDoubleList().get());
    }

    // --- ofList ---

    @Test
    public void testOfList() {
        List<String> list = Suppliers.<String> ofList().get();
        Assertions.assertNotNull(list);
        Assertions.assertTrue(list instanceof ArrayList);
        Assertions.assertTrue(list.isEmpty());
        Assertions.assertNotSame(Suppliers.ofList().get(), Suppliers.ofList().get());
    }

    // --- ofLinkedList ---

    @Test
    public void testOfLinkedList() {
        LinkedList<Integer> linkedList = Suppliers.<Integer> ofLinkedList().get();
        Assertions.assertNotNull(linkedList);
        Assertions.assertTrue(linkedList.isEmpty());
        Assertions.assertNotSame(Suppliers.ofLinkedList().get(), Suppliers.ofLinkedList().get());
    }

    // --- ofSet ---

    @Test
    public void testOfSet() {
        Set<String> set = Suppliers.<String> ofSet().get();
        Assertions.assertNotNull(set);
        Assertions.assertTrue(set instanceof HashSet);
        Assertions.assertTrue(set.isEmpty());
        Assertions.assertNotSame(Suppliers.ofSet().get(), Suppliers.ofSet().get());
    }

    // --- ofLinkedHashSet ---

    @Test
    public void testOfLinkedHashSet() {
        Set<String> linkedHashSet = Suppliers.<String> ofLinkedHashSet().get();
        Assertions.assertNotNull(linkedHashSet);
        Assertions.assertTrue(linkedHashSet instanceof LinkedHashSet);
        Assertions.assertTrue(linkedHashSet.isEmpty());
    }

    // --- ofSortedSet ---

    @Test
    public void testOfSortedSet() {
        SortedSet<String> sortedSet = Suppliers.<String> ofSortedSet().get();
        Assertions.assertNotNull(sortedSet);
        Assertions.assertTrue(sortedSet instanceof TreeSet);
        Assertions.assertTrue(sortedSet.isEmpty());
    }

    // --- ofNavigableSet ---

    @Test
    public void testOfNavigableSet() {
        NavigableSet<String> navigableSet = Suppliers.<String> ofNavigableSet().get();
        Assertions.assertNotNull(navigableSet);
        Assertions.assertTrue(navigableSet instanceof TreeSet);
        Assertions.assertTrue(navigableSet.isEmpty());
    }

    // --- ofTreeSet ---

    @Test
    public void testOfTreeSet() {
        TreeSet<String> treeSet = Suppliers.<String> ofTreeSet().get();
        Assertions.assertNotNull(treeSet);
        Assertions.assertTrue(treeSet.isEmpty());
    }

    // --- ofQueue ---

    @Test
    public void testOfQueue() {
        Queue<String> queue = Suppliers.<String> ofQueue().get();
        Assertions.assertNotNull(queue);
        Assertions.assertTrue(queue instanceof LinkedList);
        Assertions.assertTrue(queue.isEmpty());
    }

    // --- ofDeque ---

    @Test
    public void testOfDeque() {
        Deque<String> deque = Suppliers.<String> ofDeque().get();
        Assertions.assertNotNull(deque);
        Assertions.assertTrue(deque instanceof LinkedList);
        Assertions.assertTrue(deque.isEmpty());
    }

    // --- ofArrayDeque ---

    @Test
    public void testOfArrayDeque() {
        ArrayDeque<String> arrayDeque = Suppliers.<String> ofArrayDeque().get();
        Assertions.assertNotNull(arrayDeque);
        Assertions.assertTrue(arrayDeque.isEmpty());
    }

    // --- ofLinkedBlockingQueue ---

    @Test
    public void testOfLinkedBlockingQueue() {
        LinkedBlockingQueue<String> lbq = Suppliers.<String> ofLinkedBlockingQueue().get();
        Assertions.assertNotNull(lbq);
        Assertions.assertTrue(lbq.isEmpty());
    }

    // --- ofLinkedBlockingDeque ---

    @Test
    public void testOfLinkedBlockingDeque() {
        LinkedBlockingDeque<String> lbd = Suppliers.<String> ofLinkedBlockingDeque().get();
        Assertions.assertNotNull(lbd);
        Assertions.assertTrue(lbd.isEmpty());
    }

    // --- ofConcurrentLinkedQueue ---

    @Test
    public void testOfConcurrentLinkedQueue() {
        ConcurrentLinkedQueue<String> clq = Suppliers.<String> ofConcurrentLinkedQueue().get();
        Assertions.assertNotNull(clq);
        Assertions.assertTrue(clq.isEmpty());
    }

    // --- ofPriorityQueue ---

    @Test
    public void testOfPriorityQueue() {
        PriorityQueue<String> pq = Suppliers.<String> ofPriorityQueue().get();
        Assertions.assertNotNull(pq);
        Assertions.assertTrue(pq.isEmpty());
    }

    // --- ofMap(Class) ---

    @Test
    public void testOfMap() {
        Supplier<? extends Map<String, Object>> mapSupplier = Suppliers.ofMap(HashMap.class);
        Map<String, Object> map = mapSupplier.get();
        Assertions.assertTrue(map instanceof HashMap);

        Supplier<? extends Map<String, Object>> treeMapSupplier = Suppliers.ofMap(TreeMap.class);
        Map<String, Object> treeMap = treeMapSupplier.get();
        Assertions.assertTrue(treeMap instanceof TreeMap);

        Supplier<? extends Map<String, Object>> linkedMapSupplier = Suppliers.ofMap(LinkedHashMap.class);
        Map<String, Object> linkedMap = linkedMapSupplier.get();
        Assertions.assertTrue(linkedMap instanceof LinkedHashMap);

        Supplier<? extends Map<String, Object>> concurrentMapSupplier = Suppliers.ofMap(ConcurrentHashMap.class);
        Map<String, Object> concurrentMap = concurrentMapSupplier.get();
        Assertions.assertTrue(concurrentMap instanceof ConcurrentHashMap);

        Supplier<? extends Map<String, Object>> mapInterfaceSupplier = Suppliers.ofMap(Map.class);
        Map<String, Object> mapInterface = mapInterfaceSupplier.get();
        Assertions.assertTrue(mapInterface instanceof HashMap);

        Supplier<? extends Map<String, Object>> sortedMapSupplier = Suppliers.ofMap(SortedMap.class);
        Map<String, Object> sortedMap = sortedMapSupplier.get();
        Assertions.assertTrue(sortedMap instanceof TreeMap);

        Supplier<? extends Map<String, Object>> concurrentNavigableMapSupplier = Suppliers.ofMap(ConcurrentNavigableMap.class);
        Map<String, Object> concurrentNavigableMap = concurrentNavigableMapSupplier.get();
        Assertions.assertTrue(concurrentNavigableMap instanceof ConcurrentSkipListMap);

        Supplier<? extends Map<String, Object>> concurrentSkipListMapSupplier = Suppliers.ofMap(ConcurrentSkipListMap.class);
        Map<String, Object> concurrentSkipListMap = concurrentSkipListMapSupplier.get();
        Assertions.assertTrue(concurrentSkipListMap instanceof ConcurrentSkipListMap);
    }

    @Test
    public void testOfMap_ConcurrentMapInterface() {
        Supplier<? extends Map<String, Object>> supplier = Suppliers.ofMap(ConcurrentMap.class);
        Map<String, Object> result = supplier.get();
        Assertions.assertTrue(result instanceof ConcurrentHashMap);
    }

    @Test
    public void testOfMap_NavigableMap() {
        Supplier<? extends Map<String, Object>> supplier = Suppliers.ofMap(NavigableMap.class);
        Map<String, Object> result = supplier.get();
        Assertions.assertTrue(result instanceof TreeMap);
    }

    // --- Additional coverage tests for ofMap(Class) ---

    @Test
    public void testOfMap_AbstractMap() {
        Supplier<? extends Map<String, Object>> supplier = Suppliers.ofMap(java.util.AbstractMap.class);
        Map<String, Object> result = supplier.get();
        Assertions.assertTrue(result instanceof HashMap);
    }

    @Test
    public void testOfMap_ImmutableMap() {
        Supplier<? extends Map<String, Object>> supplier = Suppliers.ofMap(ImmutableMap.class);
        Map<String, Object> result = supplier.get();
        Assertions.assertTrue(result instanceof HashMap);
    }

    // --- ofMap ---

    @Test
    public void testOfMap_Default() {
        Map<String, Object> map = Suppliers.<String, Object> ofMap().get();
        Assertions.assertNotNull(map);
        Assertions.assertTrue(map instanceof HashMap);
        Assertions.assertTrue(map.isEmpty());
    }

    @Test
    public void testOfMap_IdentityHashMap() {
        Supplier<? extends Map<String, Object>> supplier = Suppliers.ofMap(IdentityHashMap.class);
        Map<String, Object> result = supplier.get();
        Assertions.assertTrue(result instanceof IdentityHashMap);
        Assertions.assertTrue(result.isEmpty());
    }

    @Test
    public void testOfMap_BiMap() {
        Supplier<? extends Map<String, Object>> supplier = Suppliers.ofMap(BiMap.class);
        Map<String, Object> result = supplier.get();
        Assertions.assertNotNull(result);
    }

    @Test
    public void testInvalidMapType() {

        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            Suppliers.ofMap((Class) String.class);
        });
    }

    // --- ofLinkedHashMap ---

    @Test
    public void testOfLinkedHashMap() {
        Map<String, Object> linkedHashMap = Suppliers.<String, Object> ofLinkedHashMap().get();
        Assertions.assertNotNull(linkedHashMap);
        Assertions.assertTrue(linkedHashMap instanceof LinkedHashMap);
        Assertions.assertTrue(linkedHashMap.isEmpty());
    }

    // --- ofIdentityHashMap ---

    @Test
    public void testOfIdentityHashMap() {
        IdentityHashMap<String, Object> identityHashMap = Suppliers.<String, Object> ofIdentityHashMap().get();
        Assertions.assertNotNull(identityHashMap);
        Assertions.assertTrue(identityHashMap.isEmpty());
    }

    // --- ofSortedMap ---

    @Test
    public void testOfSortedMap() {
        SortedMap<String, Object> sortedMap = Suppliers.<String, Object> ofSortedMap().get();
        Assertions.assertNotNull(sortedMap);
        Assertions.assertTrue(sortedMap instanceof TreeMap);
        Assertions.assertTrue(sortedMap.isEmpty());
    }

    // --- ofNavigableMap ---

    @Test
    public void testOfNavigableMap() {
        NavigableMap<String, Object> navigableMap = Suppliers.<String, Object> ofNavigableMap().get();
        Assertions.assertNotNull(navigableMap);
        Assertions.assertTrue(navigableMap instanceof TreeMap);
        Assertions.assertTrue(navigableMap.isEmpty());
    }

    // --- ofTreeMap ---

    @Test
    public void testOfTreeMap() {
        TreeMap<String, Object> treeMap = Suppliers.<String, Object> ofTreeMap().get();
        Assertions.assertNotNull(treeMap);
        Assertions.assertTrue(treeMap.isEmpty());
    }

    // --- ofConcurrentMap ---

    @Test
    public void testOfConcurrentMap() {
        ConcurrentMap<String, Object> concurrentMap = Suppliers.<String, Object> ofConcurrentMap().get();
        Assertions.assertNotNull(concurrentMap);
        Assertions.assertTrue(concurrentMap instanceof ConcurrentHashMap);
        Assertions.assertTrue(concurrentMap.isEmpty());
    }

    // --- ofConcurrentHashMap ---

    @Test
    public void testOfConcurrentHashMap() {
        ConcurrentHashMap<String, Object> concurrentHashMap = Suppliers.<String, Object> ofConcurrentHashMap().get();
        Assertions.assertNotNull(concurrentHashMap);
        Assertions.assertTrue(concurrentHashMap.isEmpty());
    }

    // --- ofConcurrentNavigableMap ---

    @Test
    public void testOfConcurrentNavigableMap() {
        ConcurrentNavigableMap<String, Object> concurrentNavigableMap = Suppliers.<String, Object> ofConcurrentNavigableMap().get();
        Assertions.assertNotNull(concurrentNavigableMap);
        Assertions.assertTrue(concurrentNavigableMap instanceof ConcurrentSkipListMap);
        Assertions.assertTrue(concurrentNavigableMap.isEmpty());
    }

    // --- ofConcurrentHashSet ---

    @Test
    public void testOfConcurrentHashSet() {
        Set<String> concurrentSet = Suppliers.<String> ofConcurrentHashSet().get();
        Assertions.assertNotNull(concurrentSet);
        Assertions.assertTrue(concurrentSet.isEmpty());

        concurrentSet.add("test");
        Assertions.assertTrue(concurrentSet.contains("test"));
    }

    // --- ofBiMap ---

    @Test
    public void testOfBiMap() {
        BiMap<String, Integer> biMap = Suppliers.<String, Integer> ofBiMap().get();
        Assertions.assertNotNull(biMap);
        Assertions.assertTrue(biMap.isEmpty());
    }

    // --- ofMultiset ---

    @Test
    public void testOfMultiset() {
        Multiset<String> multiset = Suppliers.<String> ofMultiset().get();
        Assertions.assertNotNull(multiset);
        Assertions.assertTrue(multiset.isEmpty());
    }

    @Test
    public void testOfMultiset_WithMapType() {
        Multiset<String> linkedMultiset = Suppliers.<String> ofMultiset(LinkedHashMap.class).get();
        Assertions.assertNotNull(linkedMultiset);
        Assertions.assertTrue(linkedMultiset.isEmpty());
    }

    @Test
    public void testOfMultiset_WithMapSupplier() {
        Multiset<String> customMultiset = Suppliers.<String> ofMultiset(TreeMap::new).get();
        Assertions.assertNotNull(customMultiset);
        Assertions.assertTrue(customMultiset.isEmpty());
    }

    // --- ofListMultimap ---

    @Test
    public void testOfListMultimap() {
        ListMultimap<String, Integer> listMultimap = Suppliers.<String, Integer> ofListMultimap().get();
        Assertions.assertNotNull(listMultimap);
        Assertions.assertTrue(listMultimap.isEmpty());
    }

    @Test
    public void testOfListMultimap_WithMapType() {
        ListMultimap<String, Integer> customListMultimap = Suppliers.<String, Integer> ofListMultimap(TreeMap.class).get();
        Assertions.assertNotNull(customListMultimap);
        Assertions.assertTrue(customListMultimap.isEmpty());
    }

    @Test
    public void testOfListMultimap_WithMapAndValueType() {
        ListMultimap<String, Integer> typedListMultimap = Suppliers.<String, Integer> ofListMultimap(HashMap.class, ArrayList.class).get();
        Assertions.assertNotNull(typedListMultimap);
        Assertions.assertTrue(typedListMultimap.isEmpty());
    }

    @Test
    public void testOfListMultimap_WithSuppliers() {
        ListMultimap<String, Integer> supplierListMultimap = Suppliers.<String, Integer> ofListMultimap(HashMap::new, ArrayList::new).get();
        Assertions.assertNotNull(supplierListMultimap);
        Assertions.assertTrue(supplierListMultimap.isEmpty());
    }

    // --- ofSetMultimap ---

    @Test
    public void testOfSetMultimap() {
        SetMultimap<String, Integer> setMultimap = Suppliers.<String, Integer> ofSetMultimap().get();
        Assertions.assertNotNull(setMultimap);
        Assertions.assertTrue(setMultimap.isEmpty());
    }

    @Test
    public void testOfSetMultimap_WithMapType() {
        SetMultimap<String, Integer> customSetMultimap = Suppliers.<String, Integer> ofSetMultimap(LinkedHashMap.class).get();
        Assertions.assertNotNull(customSetMultimap);
        Assertions.assertTrue(customSetMultimap.isEmpty());
    }

    @Test
    public void testOfSetMultimap_WithMapAndValueType() {
        SetMultimap<String, Integer> typedSetMultimap = Suppliers.<String, Integer> ofSetMultimap(TreeMap.class, TreeSet.class).get();
        Assertions.assertNotNull(typedSetMultimap);
        Assertions.assertTrue(typedSetMultimap.isEmpty());
    }

    @Test
    public void testOfSetMultimap_WithSuppliers() {
        SetMultimap<String, Integer> supplierSetMultimap = Suppliers.<String, Integer> ofSetMultimap(LinkedHashMap::new, HashSet::new).get();
        Assertions.assertNotNull(supplierSetMultimap);
        Assertions.assertTrue(supplierSetMultimap.isEmpty());
    }

    // --- ofMultimap ---

    @Test
    public void testOfMultimap() {
        Multimap<String, Integer, List<Integer>> generalMultimap = Suppliers.<String, Integer, List<Integer>> ofMultimap(TreeMap::new, ArrayList::new).get();
        Assertions.assertNotNull(generalMultimap);
        Assertions.assertTrue(generalMultimap.isEmpty());
    }

    // --- ofStringBuilder ---

    @Test
    public void testOfStringBuilder() {
        StringBuilder sb = Suppliers.ofStringBuilder().get();
        Assertions.assertNotNull(sb);
        Assertions.assertEquals(0, sb.length());

        StringBuilder sb2 = Suppliers.ofStringBuilder().get();
        Assertions.assertNotSame(sb, sb2);
    }

    @Test
    public void testOfStringBuilder_NewInstanceEachCall() {
        Supplier<StringBuilder> supplier = Suppliers.ofStringBuilder();
        StringBuilder sb1 = supplier.get();
        StringBuilder sb2 = supplier.get();
        Assertions.assertNotSame(sb1, sb2);
        Assertions.assertEquals(0, sb1.length());
        Assertions.assertEquals(0, sb2.length());
    }

    // --- ofCollection(Class) ---

    @Test
    public void testOfCollection() {
        Supplier<? extends Collection<String>> listSupplier = Suppliers.ofCollection(ArrayList.class);
        Collection<String> list = listSupplier.get();
        Assertions.assertTrue(list instanceof ArrayList);

        Supplier<? extends Collection<String>> setSupplier = Suppliers.ofCollection(HashSet.class);
        Collection<String> set = setSupplier.get();
        Assertions.assertTrue(set instanceof HashSet);

        Supplier<? extends Collection<String>> linkedListSupplier = Suppliers.ofCollection(LinkedList.class);
        Collection<String> linkedList = linkedListSupplier.get();
        Assertions.assertTrue(linkedList instanceof LinkedList);

        Supplier<? extends Collection<String>> treeSetSupplier = Suppliers.ofCollection(TreeSet.class);
        Collection<String> treeSet = treeSetSupplier.get();
        Assertions.assertTrue(treeSet instanceof TreeSet);

        Supplier<? extends Collection<String>> collectionSupplier = Suppliers.ofCollection(Collection.class);
        Collection<String> collection = collectionSupplier.get();
        Assertions.assertTrue(collection instanceof ArrayList);

        Supplier<? extends Collection<String>> listInterfaceSupplier = Suppliers.ofCollection(List.class);
        Collection<String> listInterface = listInterfaceSupplier.get();
        Assertions.assertTrue(listInterface instanceof ArrayList);

        Supplier<? extends Collection<String>> setInterfaceSupplier = Suppliers.ofCollection(Set.class);
        Collection<String> setInterface = setInterfaceSupplier.get();
        Assertions.assertTrue(setInterface instanceof HashSet);
    }

    @Test
    public void testOfCollection_LinkedHashSet() {
        Supplier<? extends Collection<String>> supplier = Suppliers.ofCollection(LinkedHashSet.class);
        Collection<String> result = supplier.get();
        Assertions.assertTrue(result instanceof LinkedHashSet);
    }

    @Test
    public void testOfCollection_SortedSet() {
        Supplier<? extends Collection<String>> supplier = Suppliers.ofCollection(SortedSet.class);
        Collection<String> result = supplier.get();
        Assertions.assertTrue(result instanceof TreeSet);
    }

    @Test
    public void testOfCollection_PriorityQueue() {
        Supplier<? extends Collection<String>> supplier = Suppliers.ofCollection(PriorityQueue.class);
        Collection<String> result = supplier.get();
        Assertions.assertTrue(result instanceof PriorityQueue);
    }

    @Test
    public void testOfCollection_ConcurrentLinkedQueue() {
        Supplier<? extends Collection<String>> supplier = Suppliers.ofCollection(ConcurrentLinkedQueue.class);
        Collection<String> result = supplier.get();
        Assertions.assertTrue(result instanceof ConcurrentLinkedQueue);
    }

    @Test
    public void testOfCollection_NavigableSet() {
        Supplier<? extends Collection<String>> supplier = Suppliers.ofCollection(NavigableSet.class);
        Collection<String> result = supplier.get();
        Assertions.assertTrue(result instanceof TreeSet);
    }

    @Test
    public void testOfCollection_LinkedBlockingQueue() {
        Supplier<? extends Collection<String>> supplier = Suppliers.ofCollection(LinkedBlockingQueue.class);
        Collection<String> result = supplier.get();
        Assertions.assertTrue(result instanceof LinkedBlockingQueue);
    }

    @Test
    public void testOfCollection_LinkedBlockingDeque() {
        Supplier<? extends Collection<String>> supplier = Suppliers.ofCollection(LinkedBlockingDeque.class);
        Collection<String> result = supplier.get();
        Assertions.assertTrue(result instanceof LinkedBlockingDeque);
    }

    @Test
    public void testOfCollection_ImmutableList() {
        Supplier<? extends Collection<String>> supplier = Suppliers.ofCollection(ImmutableList.class);
        Collection<String> result = supplier.get();
        Assertions.assertTrue(result instanceof java.util.ArrayList);
    }

    @Test
    public void testOfCollection_ImmutableSet() {
        Supplier<? extends Collection<String>> supplier = Suppliers.ofCollection(ImmutableSet.class);
        Collection<String> result = supplier.get();
        Assertions.assertTrue(result instanceof java.util.HashSet);
    }

    @Test
    public void testOfCollection_AbstractCollection() {
        Supplier<? extends Collection<String>> supplier = Suppliers.ofCollection(java.util.AbstractCollection.class);
        Collection<String> result = supplier.get();
        Assertions.assertTrue(result instanceof java.util.ArrayList);
    }

    @Test
    public void testOfCollection_AbstractList() {
        Supplier<? extends Collection<String>> supplier = Suppliers.ofCollection(java.util.AbstractList.class);
        Collection<String> result = supplier.get();
        Assertions.assertTrue(result instanceof java.util.ArrayList);
    }

    @Test
    public void testOfCollection_AbstractSet() {
        Supplier<? extends Collection<String>> supplier = Suppliers.ofCollection(java.util.AbstractSet.class);
        Collection<String> result = supplier.get();
        Assertions.assertTrue(result instanceof java.util.HashSet);
    }

    @Test
    public void testOfCollection_Queue() {
        Supplier<? extends Collection<String>> supplier = Suppliers.ofCollection(Queue.class);
        Collection<String> result = supplier.get();
        Assertions.assertNotNull(result);
    }

    @Test
    public void testOfCollection_Deque() {
        Supplier<? extends Collection<String>> supplier = Suppliers.ofCollection(Deque.class);
        Collection<String> result = supplier.get();
        Assertions.assertNotNull(result);
    }

    @Test
    public void testOfCollection_ArrayDeque() {
        Supplier<? extends Collection<String>> supplier = Suppliers.ofCollection(ArrayDeque.class);
        Collection<String> result = supplier.get();
        Assertions.assertTrue(result instanceof ArrayDeque);
        Assertions.assertTrue(result.isEmpty());
    }

    // --- Additional coverage tests for ofCollection(Class) ---

    @Test
    public void testOfCollection_BlockingQueue() {
        Supplier<? extends Collection<String>> supplier = Suppliers.ofCollection(java.util.concurrent.BlockingQueue.class);
        Collection<String> result = supplier.get();
        Assertions.assertNotNull(result);
    }

    @Test
    public void testOfCollection_BlockingDeque() {
        Supplier<? extends Collection<String>> supplier = Suppliers.ofCollection(java.util.concurrent.BlockingDeque.class);
        Collection<String> result = supplier.get();
        Assertions.assertNotNull(result);
    }

    // --- error cases ---

    @Test
    public void testInvalidCollectionType() {

        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            Suppliers.ofCollection((Class) String.class);
        });
    }

    @Test
    public void testDynamicSupplierFactoriesRejectNullTypeConsistently() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofCollection(null));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofMap(null));
    }

    // --- registerForCollection ---

    @Test
    public void testRegisterForCollection_BuiltinClass() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            Suppliers.registerForCollection(ArrayList.class, ArrayList::new);
        });
    }

    @Test
    public void testRegisterForCollection_NullArgs() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            Suppliers.registerForCollection(null, ArrayList::new);
        });
    }

    // --- Additional coverage tests for registerForCollection ---

    @Test
    public void testRegisterForCollection_NullClass() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.registerForCollection(null, ArrayList::new));
    }

    @Test
    public void testRegisterForCollection_NullSupplier() {
        final ClassLoader classLoader = getClass().getClassLoader();
        final Class<? extends Collection> targetType = (Class) Proxy.getProxyClass(classLoader, List.class, RandomAccess.class, Serializable.class);

        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.registerForCollection(targetType, null));
        Assertions.assertTrue(Suppliers.registerForCollection((Class) targetType, () -> (Collection) Proxy.newProxyInstance(classLoader,
                new Class<?>[] { List.class, RandomAccess.class, Serializable.class }, new MarkerInvocationHandler(101))));
        Assertions.assertTrue(targetType.isInstance(Suppliers.ofCollection(targetType).get()));
    }

    // --- registerForMap ---

    @Test
    public void testRegisterForMap_BuiltinClass() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            Suppliers.registerForMap(HashMap.class, HashMap::new);
        });
    }

    @Test
    public void testRegisterForMap_NullArgs() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            Suppliers.registerForMap(null, HashMap::new);
        });
    }

    // --- Additional coverage tests for registerForMap ---

    @Test
    public void testRegisterForMap_NullClass() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.registerForMap(null, HashMap::new));
    }

    @Test
    public void testRegisterForMap_NullSupplier() {
        final ClassLoader classLoader = getClass().getClassLoader();
        final Class<? extends Map> targetType = (Class) Proxy.getProxyClass(classLoader, Map.class, Cloneable.class, Serializable.class);

        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.registerForMap(targetType, null));
        Assertions.assertTrue(Suppliers.registerForMap((Class) targetType, () -> (Map) Proxy.newProxyInstance(classLoader,
                new Class<?>[] { Map.class, Cloneable.class, Serializable.class }, new MarkerInvocationHandler(102))));
        Assertions.assertTrue(targetType.isInstance(Suppliers.ofMap(targetType).get()));
    }

    @Test
    public void testUnsupportedImmutableOperations() {
        Assertions.assertThrows(UnsupportedOperationException.class, () -> {
            Suppliers.ofImmutableList();
        });

        Assertions.assertThrows(UnsupportedOperationException.class, () -> {
            Suppliers.ofImmutableSet();
        });

        Assertions.assertThrows(UnsupportedOperationException.class, () -> {
            Suppliers.ofImmutableMap();
        });
    }

    // --- ofImmutableList, ofImmutableSet, ofImmutableMap ---

    @Test
    public void testOfImmutableList() {
        Assertions.assertThrows(UnsupportedOperationException.class, () -> {
            Suppliers.ofImmutableList();
        });
    }

    @Test
    public void testOfImmutableSet() {
        Assertions.assertThrows(UnsupportedOperationException.class, () -> {
            Suppliers.ofImmutableSet();
        });
    }

    @Test
    public void testOfImmutableMap() {
        Assertions.assertThrows(UnsupportedOperationException.class, () -> {
            Suppliers.ofImmutableMap();
        });
    }

    // --- newException ---

    @Test
    public void testNewException() {
        Supplier<Exception> exceptionSupplier = Suppliers.newException();
        Exception ex1 = exceptionSupplier.get();
        Exception ex2 = exceptionSupplier.get();

        Assertions.assertNotNull(ex1);
        Assertions.assertNotNull(ex2);
        Assertions.assertNotSame(ex1, ex2);
    }

    @Test
    public void testNewException_ReturnsNewInstances() {
        Supplier<Exception> supplier = Suppliers.newException();
        Exception e1 = supplier.get();
        Exception e2 = supplier.get();
        Assertions.assertNotSame(e1, e2);
        Assertions.assertTrue(e1 instanceof Exception);
    }

    // --- newRuntimeException ---

    @Test
    public void testNewRuntimeException() {
        Supplier<RuntimeException> exceptionSupplier = Suppliers.newRuntimeException();
        RuntimeException ex1 = exceptionSupplier.get();
        RuntimeException ex2 = exceptionSupplier.get();

        Assertions.assertNotNull(ex1);
        Assertions.assertNotNull(ex2);
        Assertions.assertNotSame(ex1, ex2);
    }

    @Test
    public void testNewRuntimeException_ReturnsNewInstances() {
        Supplier<RuntimeException> supplier = Suppliers.newRuntimeException();
        RuntimeException e1 = supplier.get();
        RuntimeException e2 = supplier.get();
        Assertions.assertNotSame(e1, e2);
        Assertions.assertTrue(e1 instanceof RuntimeException);
    }

    // --- newNoSuchElementException ---

    @Test
    public void testNewNoSuchElementException() {
        Supplier<NoSuchElementException> exceptionSupplier = Suppliers.newNoSuchElementException();
        NoSuchElementException ex1 = exceptionSupplier.get();
        NoSuchElementException ex2 = exceptionSupplier.get();

        Assertions.assertNotNull(ex1);
        Assertions.assertNotNull(ex2);
        Assertions.assertNotSame(ex1, ex2);
    }

    @Test
    public void testNewNoSuchElementException_ReturnsNewInstances() {
        Supplier<NoSuchElementException> supplier = Suppliers.newNoSuchElementException();
        NoSuchElementException e1 = supplier.get();
        NoSuchElementException e2 = supplier.get();
        Assertions.assertNotSame(e1, e2);
        Assertions.assertTrue(e1 instanceof NoSuchElementException);
    }

    // --- regression tests for 2026-06-10 deep-review fixes ---

    @Test
    public void testOfCollectionConcurrentSkipListSetKeepsType() {
        // regression: the SortedSet branch caught ConcurrentSkipListSet and silently downgraded it
        // to a non-thread-safe TreeSet
        Assertions.assertEquals(java.util.concurrent.ConcurrentSkipListSet.class,
                Suppliers.ofCollection(java.util.concurrent.ConcurrentSkipListSet.class).get().getClass());
    }

    public static class CustomConcurrentSkipListSet<E> extends java.util.concurrent.ConcurrentSkipListSet<E> {
        private static final long serialVersionUID = 1L;
    }

    public static class CustomConcurrentSkipListMap<K, V> extends java.util.concurrent.ConcurrentSkipListMap<K, V> {
        private static final long serialVersionUID = 1L;
    }

    public static class CustomIdentityHashMap<K, V> extends IdentityHashMap<K, V> {
        private static final long serialVersionUID = 1L;
    }

    public static class CustomConcurrentHashMap<K, V> extends ConcurrentHashMap<K, V> {
        private static final long serialVersionUID = 1L;
    }

    @Test
    public void testCustomConcurrentSortedTypesPreserveRequestedRuntimeType() {
        // regression: a concrete sorted subclass was caught by the greedy SortedSet/SortedMap branch and
        // downgraded to TreeSet/TreeMap (losing the requested runtime type, and the thread-safety of these
        // concurrent skip-list subclasses) instead of being instantiated directly.
        final Collection<String> set = Suppliers.<String> ofCollection(CustomConcurrentSkipListSet.class).get();
        Assertions.assertTrue(set instanceof CustomConcurrentSkipListSet, set.getClass().getName());

        final Map<String, Integer> map = Suppliers.<String, Integer> ofMap(CustomConcurrentSkipListMap.class).get();
        Assertions.assertTrue(map instanceof CustomConcurrentSkipListMap, map.getClass().getName());
    }

    @Test
    public void testCustomIdentityAndConcurrentMapTypesPreserveRequestedRuntimeType() {
        final Map<String, Integer> identityMap = Suppliers.<String, Integer> ofMap(CustomIdentityHashMap.class).get();
        final Map<String, Integer> concurrentMap = Suppliers.<String, Integer> ofMap(CustomConcurrentHashMap.class).get();

        Assertions.assertTrue(identityMap instanceof CustomIdentityHashMap, identityMap.getClass().getName());
        Assertions.assertTrue(concurrentMap instanceof CustomConcurrentHashMap, concurrentMap.getClass().getName());

        identityMap.put("one", 1);
        concurrentMap.put("two", 2);
        Assertions.assertEquals(1, identityMap.get("one"));
        Assertions.assertEquals(2, concurrentMap.get("two"));
    }

    public static class ConstructorCountingList<E> extends ArrayList<E> {
        private static final long serialVersionUID = 1L;
        static final AtomicInteger constructorCalls = new AtomicInteger();

        public ConstructorCountingList() {
            constructorCalls.incrementAndGet();
        }
    }

    public static class ConstructorCountingMap<K, V> extends HashMap<K, V> {
        private static final long serialVersionUID = 1L;
        static final AtomicInteger constructorCalls = new AtomicInteger();

        public ConstructorCountingMap() {
            constructorCalls.incrementAndGet();
        }
    }

    public static class ThrowingList<E> extends ArrayList<E> {
        private static final long serialVersionUID = 1L;
        static final AtomicInteger constructorCalls = new AtomicInteger();

        public ThrowingList() {
            constructorCalls.incrementAndGet();
            throw new IllegalStateException("list constructor failure");
        }
    }

    public static class ThrowingMap<K, V> extends HashMap<K, V> {
        private static final long serialVersionUID = 1L;
        static final AtomicInteger constructorCalls = new AtomicInteger();

        public ThrowingMap() {
            constructorCalls.incrementAndGet();
            throw new IllegalStateException("map constructor failure");
        }
    }

    public static class NoDefaultConstructorList<E> extends ArrayList<E> {
        private static final long serialVersionUID = 1L;

        public NoDefaultConstructorList(final int ignored) {
            // no no-argument constructor
        }
    }

    public static class NoDefaultConstructorMap<K, V> extends HashMap<K, V> {
        private static final long serialVersionUID = 1L;

        public NoDefaultConstructorMap(final int ignored) {
            // no no-argument constructor
        }
    }

    private static final class MarkerInvocationHandler implements InvocationHandler {
        final int source;

        MarkerInvocationHandler(final int source) {
            this.source = source;
        }

        @Override
        public Object invoke(final Object proxy, final Method method, final Object[] args) {
            throw new UnsupportedOperationException(method.getName());
        }
    }

    public static class NotACollection {
        // used to exercise raw-call validation
    }

    public static class NotAMap {
        // used to exercise raw-call validation
    }

    @Test
    public void testFactoryArguments() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.of((Supplier<Object>) null));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.of("value", null));

        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofMultiset((Class<? extends Map>) null));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofMultiset((java.util.function.Supplier<? extends Map<Object, ?>>) null));

        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofListMultimap((Class<? extends Map>) null));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofListMultimap(HashMap.class, (Class<? extends List>) null));
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> Suppliers.ofListMultimap((java.util.function.Supplier<Map<Object, List<Object>>>) null, ArrayList::new));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofListMultimap(HashMap::new, (java.util.function.Supplier<List<Object>>) null));

        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofSetMultimap((Class<? extends Map>) null));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofSetMultimap(HashMap.class, (Class<? extends Set>) null));
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> Suppliers.ofSetMultimap((java.util.function.Supplier<Map<Object, Set<Object>>>) null, HashSet::new));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofSetMultimap(HashMap::new, (java.util.function.Supplier<Set<Object>>) null));

        Assertions.assertThrows(IllegalArgumentException.class,
                () -> Suppliers.ofMultimap((java.util.function.Supplier<Map<Object, Collection<Object>>>) null, ArrayList::new));
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> Suppliers.ofMultimap(HashMap::new, (java.util.function.Supplier<Collection<Object>>) null));

        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofListMultimap(HashMap.class, (Class) HashSet.class));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofSetMultimap(HashMap.class, (Class) ArrayList.class));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofMultiset((Class) String.class));
    }

    @Test
    public void testCustomBackingSuppliersRejectNullResults() {
        Assertions.assertThrows(NullPointerException.class, () -> Suppliers.<Object> ofMultiset(() -> null).get());
        Assertions.assertThrows(NullPointerException.class, () -> Suppliers.<String, Integer> ofListMultimap(() -> null, ArrayList::new).get());
        Assertions.assertThrows(NullPointerException.class, () -> Suppliers.<String, Integer> ofSetMultimap(() -> null, HashSet::new).get());
        Assertions.assertThrows(NullPointerException.class,
                () -> Suppliers.<String, Integer, Collection<Integer>> ofMultimap(() -> null, ArrayList::new).get());

        final ListMultimap<String, Integer> listMultimap = Suppliers.<String, Integer> ofListMultimap(HashMap::new, () -> null).get();
        final SetMultimap<String, Integer> setMultimap = Suppliers.<String, Integer> ofSetMultimap(HashMap::new, () -> null).get();
        final Multimap<String, Integer, Collection<Integer>> multimap = Suppliers.<String, Integer, Collection<Integer>> ofMultimap(HashMap::new, () -> null)
                .get();

        Assertions.assertThrows(NullPointerException.class, () -> listMultimap.put("key", 1));
        Assertions.assertThrows(NullPointerException.class, () -> setMultimap.put("key", 1));
        Assertions.assertThrows(NullPointerException.class, () -> multimap.put("key", 1));
    }

    @Test
    public void testCustomBackingSuppliersAreInvokedExactlyOnceAndProduceIndependentResults() {
        final AtomicInteger mapCalls = new AtomicInteger();
        final AtomicInteger valueCalls = new AtomicInteger();
        final Supplier<ListMultimap<String, Integer>> supplier = Suppliers.ofListMultimap(() -> {
            mapCalls.incrementAndGet();
            return new HashMap<>();
        }, () -> {
            valueCalls.incrementAndGet();
            return new ArrayList<>();
        });

        final ListMultimap<String, Integer> first = supplier.get();
        final ListMultimap<String, Integer> second = supplier.get();
        Assertions.assertNotSame(first, second);
        Assertions.assertEquals(2, mapCalls.get());
        Assertions.assertEquals(0, valueCalls.get());

        first.put("first", 1);
        second.put("second", 2);
        Assertions.assertEquals(2, valueCalls.get());
        Assertions.assertNull(first.get("second"));
        Assertions.assertNull(second.get("first"));
    }

    @Test
    public void testDynamicFactoriesDoNotProbeConstructorsAndCreateExactlyOneFreshInstancePerGet() {
        ConstructorCountingList.constructorCalls.set(0);
        ConstructorCountingMap.constructorCalls.set(0);

        final Supplier<? extends Collection<String>> collectionSupplier = Suppliers.ofCollection(ConstructorCountingList.class);
        final Supplier<? extends Map<String, Integer>> mapSupplier = Suppliers.ofMap(ConstructorCountingMap.class);
        Assertions.assertEquals(0, ConstructorCountingList.constructorCalls.get());
        Assertions.assertEquals(0, ConstructorCountingMap.constructorCalls.get());

        final Collection<String> firstCollection = collectionSupplier.get();
        final Collection<String> secondCollection = collectionSupplier.get();
        final Map<String, Integer> firstMap = mapSupplier.get();
        final Map<String, Integer> secondMap = mapSupplier.get();
        Assertions.assertNotSame(firstCollection, secondCollection);
        Assertions.assertNotSame(firstMap, secondMap);
        Assertions.assertEquals(ConstructorCountingList.class, firstCollection.getClass());
        Assertions.assertEquals(ConstructorCountingMap.class, firstMap.getClass());
        Assertions.assertEquals(2, ConstructorCountingList.constructorCalls.get());
        Assertions.assertEquals(2, ConstructorCountingMap.constructorCalls.get());
    }

    @Test
    public void testConstructorFailuresAreDeferredWithoutDiscardedProbeInstances() {
        ThrowingList.constructorCalls.set(0);
        ThrowingMap.constructorCalls.set(0);

        final Supplier<? extends Collection<String>> collectionSupplier = Suppliers.ofCollection(ThrowingList.class);
        final Supplier<? extends Map<String, Integer>> mapSupplier = Suppliers.ofMap(ThrowingMap.class);
        Assertions.assertEquals(0, ThrowingList.constructorCalls.get());
        Assertions.assertEquals(0, ThrowingMap.constructorCalls.get());

        Assertions.assertThrows(RuntimeException.class, collectionSupplier::get);
        Assertions.assertThrows(RuntimeException.class, mapSupplier::get);
        Assertions.assertEquals(1, ThrowingList.constructorCalls.get());
        Assertions.assertEquals(1, ThrowingMap.constructorCalls.get());
    }

    @Test
    public void testInvalidDynamicAndRegistrationClassesAreRejectedWithoutPoolPoisoning() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofCollection(NoDefaultConstructorList.class));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofMap(NoDefaultConstructorMap.class));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofListMultimap(HashMap.class, NoDefaultConstructorList.class));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofMultiset(NoDefaultConstructorMap.class));

        Assertions.assertThrows(IllegalArgumentException.class,
                () -> Suppliers.registerForCollection((Class) NotACollection.class, (java.util.function.Supplier) NotACollection::new));
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> Suppliers.registerForMap((Class) NotAMap.class, (java.util.function.Supplier) NotAMap::new));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofCollection((Class) NotACollection.class));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofMap((Class) NotAMap.class));
    }

    @Test
    @SuppressWarnings({ "deprecation", "rawtypes", "unchecked" })
    public void testRegisteredSuppliersRejectNullResults() {
        final Class<? extends Collection> collectionType = (Class) Proxy.getProxyClass(getClass().getClassLoader(), Collection.class, Cloneable.class);
        final Class<? extends Map> mapType = (Class) Proxy.getProxyClass(getClass().getClassLoader(), Map.class, Cloneable.class);

        Assertions.assertTrue(Suppliers.registerForCollection((Class) collectionType, () -> null));
        Assertions.assertTrue(Suppliers.registerForMap((Class) mapType, () -> null));
        Assertions.assertThrows(NullPointerException.class, () -> Suppliers.ofCollection(collectionType).get());
        Assertions.assertThrows(NullPointerException.class, () -> Suppliers.ofMap(mapType).get());
    }

    @Test
    @SuppressWarnings({ "deprecation", "rawtypes", "unchecked" })
    public void testConcurrentRegistrationHasOneVisibleWinner() throws Exception {
        final ClassLoader classLoader = getClass().getClassLoader();
        final Class<? extends Collection> targetType = (Class) Proxy.getProxyClass(classLoader, List.class, Cloneable.class);
        final ExecutorService executor = Executors.newFixedThreadPool(2);
        final CountDownLatch ready = new CountDownLatch(2);
        final CountDownLatch start = new CountDownLatch(1);

        try {
            final Future<Boolean> first = executor.submit(() -> {
                ready.countDown();
                start.await();
                return Suppliers.registerForCollection((Class) targetType,
                        () -> (Collection) Proxy.newProxyInstance(classLoader, new Class<?>[] { List.class, Cloneable.class }, new MarkerInvocationHandler(1)));
            });
            final Future<Boolean> second = executor.submit(() -> {
                ready.countDown();
                start.await();
                return Suppliers.registerForCollection((Class) targetType,
                        () -> (Collection) Proxy.newProxyInstance(classLoader, new Class<?>[] { List.class, Cloneable.class }, new MarkerInvocationHandler(2)));
            });

            Assertions.assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            final boolean firstWon = first.get(5, TimeUnit.SECONDS);
            final boolean secondWon = second.get(5, TimeUnit.SECONDS);
            Assertions.assertNotEquals(firstWon, secondWon);

            final Object result = Suppliers.ofCollection(targetType).get();
            final MarkerInvocationHandler handler = (MarkerInvocationHandler) Proxy.getInvocationHandler(result);
            Assertions.assertEquals(firstWon ? 1 : 2, handler.source);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @SuppressWarnings({ "deprecation", "rawtypes", "unchecked" })
    public void testConcurrentMapRegistrationHasOneVisibleWinner() throws Exception {
        final ClassLoader classLoader = getClass().getClassLoader();
        final Class<? extends Map> targetType = (Class) Proxy.getProxyClass(classLoader, Map.class, java.io.Serializable.class);
        final ExecutorService executor = Executors.newFixedThreadPool(2);
        final CountDownLatch ready = new CountDownLatch(2);
        final CountDownLatch start = new CountDownLatch(1);

        try {
            final Future<Boolean> first = executor.submit(() -> {
                ready.countDown();
                start.await();
                return Suppliers.registerForMap((Class) targetType, () -> (Map) Proxy.newProxyInstance(classLoader,
                        new Class<?>[] { Map.class, java.io.Serializable.class }, new MarkerInvocationHandler(1)));
            });
            final Future<Boolean> second = executor.submit(() -> {
                ready.countDown();
                start.await();
                return Suppliers.registerForMap((Class) targetType, () -> (Map) Proxy.newProxyInstance(classLoader,
                        new Class<?>[] { Map.class, java.io.Serializable.class }, new MarkerInvocationHandler(2)));
            });

            Assertions.assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            final boolean firstWon = first.get(5, TimeUnit.SECONDS);
            final boolean secondWon = second.get(5, TimeUnit.SECONDS);
            Assertions.assertNotEquals(firstWon, secondWon);

            final Object result = Suppliers.ofMap(targetType).get();
            final MarkerInvocationHandler handler = (MarkerInvocationHandler) Proxy.getInvocationHandler(result);
            Assertions.assertEquals(firstWon ? 1 : 2, handler.source);
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    public void testImmutableTypeFallbacksAreMutableFreshContainers() {
        final Collection<String> firstList = Suppliers.<String> ofCollection(ImmutableList.class).get();
        final Collection<String> secondList = Suppliers.<String> ofCollection(ImmutableList.class).get();
        final Collection<String> firstSet = Suppliers.<String> ofCollection(ImmutableSet.class).get();
        final Map<String, Integer> firstMap = Suppliers.<String, Integer> ofMap(ImmutableMap.class).get();

        firstList.add("value");
        firstSet.add("value");
        firstMap.put("key", 1);
        Assertions.assertEquals(List.of("value"), firstList);
        Assertions.assertEquals(Set.of("value"), firstSet);
        Assertions.assertEquals(Map.of("key", 1), firstMap);
        Assertions.assertTrue(secondList.isEmpty());
        Assertions.assertNotSame(firstList, secondList);
    }

    @Test
    public void testOfMapIsAnUncachedSharedConstant() {
        // Doc pin: the no-arg ofMap() has no target class and no supplier cache, so the "Cached factories
        // have the target class lifetime" note belongs only on ofMap(Class)/registerForMap.
        final Supplier<Map<String, Integer>> first = Suppliers.ofMap();
        final Supplier<Map<String, Integer>> second = Suppliers.ofMap();
        Assertions.assertSame(first, second);

        final Map<String, Integer> a = first.get();
        final Map<String, Integer> b = first.get();
        Assertions.assertNotSame(a, b);
        Assertions.assertEquals(HashMap.class, a.getClass());
        Assertions.assertTrue(a.isEmpty());
    }

    @Test
    public void testUnsupportedImmutableFactoriesHaveActionableMessages() {
        Assertions.assertTrue(Assertions.assertThrows(UnsupportedOperationException.class, Suppliers::ofImmutableList).getMessage().contains("ImmutableList"));
        Assertions.assertTrue(Assertions.assertThrows(UnsupportedOperationException.class, Suppliers::ofImmutableSet).getMessage().contains("ImmutableSet"));
        Assertions.assertTrue(Assertions.assertThrows(UnsupportedOperationException.class, Suppliers::ofImmutableMap).getMessage().contains("ImmutableMap"));
    }

    @Test
    public void testOfMultisetNullValueMapTypeMessageNamesValueMapType() {
        final IllegalArgumentException e = Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofMultiset((Class<? extends Map>) null));
        Assertions.assertEquals("'valueMapType' cannot be null", e.getMessage());
    }

    @Test
    public void testOfListMultimapNullMapTypeMessageNamesMapType() {
        IllegalArgumentException e = Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofListMultimap((Class<? extends Map>) null));
        Assertions.assertEquals("'mapType' cannot be null", e.getMessage());

        e = Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofListMultimap((Class<? extends Map>) null, ArrayList.class));
        Assertions.assertEquals("'mapType' cannot be null", e.getMessage());

        e = Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofListMultimap((Class<? extends Map>) null, (Class<? extends List>) null));
        Assertions.assertEquals("'mapType' cannot be null", e.getMessage());
    }

    @Test
    public void testOfSetMultimapNullMapTypeMessageNamesMapType() {
        IllegalArgumentException e = Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofSetMultimap((Class<? extends Map>) null));
        Assertions.assertEquals("'mapType' cannot be null", e.getMessage());

        e = Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofSetMultimap((Class<? extends Map>) null, HashSet.class));
        Assertions.assertEquals("'mapType' cannot be null", e.getMessage());

        e = Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofSetMultimap((Class<? extends Map>) null, (Class<? extends Set>) null));
        Assertions.assertEquals("'mapType' cannot be null", e.getMessage());
    }

    @Test
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public void testOfCollectionRejectsUnlistedImmutableCollectionAndSequencedCollection() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofCollection(ImmutableCollection.class));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofCollection(java.util.SequencedCollection.class));
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> Suppliers.registerForCollection((Class) ImmutableCollection.class, (java.util.function.Supplier) ArrayList::new));
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> Suppliers.registerForCollection((Class) java.util.SequencedCollection.class, (java.util.function.Supplier) ArrayList::new));
        // Still rejected after the failed registration attempts: nothing was cached.
        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofCollection(ImmutableCollection.class));
    }

    @Test
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public void testOfMapRejectsImmutableBiMapAndSequencedMap() {
        Assertions.assertFalse(ImmutableMap.class.isAssignableFrom(ImmutableBiMap.class));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofMap(ImmutableBiMap.class));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofMap(java.util.SequencedMap.class));
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> Suppliers.registerForMap((Class) ImmutableBiMap.class, (java.util.function.Supplier) HashMap::new));
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> Suppliers.registerForMap((Class) java.util.SequencedMap.class, (java.util.function.Supplier) HashMap::new));
        Assertions.assertEquals(HashMap.class, Suppliers.ofMap(ImmutableMap.class).get().getClass());
    }

    // ---- deep review 2026-09-25 G076 begin ----
    // G076-01: ofMultiset(Class) must reject a BiMap value-map type eagerly, like new Multiset(Class), instead of
    // returning a supplier whose every get() throws.
    @Test
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public void testOfMultiset_biMapValueMapType_rejectedEagerly() {
        final IllegalArgumentException e = Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofMultiset((Class) BiMap.class));
        Assertions.assertTrue(e.getMessage().contains("BiMap"), e.getMessage());
        Assertions.assertThrows(IllegalArgumentException.class, () -> new Multiset<>((Class) BiMap.class));
        // Non-BiMap types are unaffected.
        Assertions.assertEquals(0, Suppliers.<String> ofMultiset(LinkedHashMap.class).get().size());
    }
    // ---- deep review 2026-09-25 G076 end ----

    // ---- perf review 2026-09-26 G076 begin ----
    // G076-01: the null-result message of the checked backing suppliers is built once; pin the exact messages and the happy path.
    @Test
    public void testOfMultimapFamily_nullResultMessagesAndReuse() {
        Assertions.assertEquals("'mapSupplier' returned null",
                Assertions.assertThrows(NullPointerException.class, () -> Suppliers.<Object> ofMultiset(() -> null).get()).getMessage());
        Assertions.assertEquals("'mapSupplier' returned null",
                Assertions.assertThrows(NullPointerException.class, () -> Suppliers.<String, Integer> ofListMultimap(() -> null, ArrayList::new).get())
                        .getMessage());
        Assertions.assertEquals("'mapSupplier' returned null",
                Assertions.assertThrows(NullPointerException.class, () -> Suppliers.<String, Integer> ofSetMultimap(() -> null, HashSet::new).get())
                        .getMessage());
        Assertions.assertEquals("'mapSupplier' returned null",
                Assertions
                        .assertThrows(NullPointerException.class,
                                () -> Suppliers.<String, Integer, Collection<Integer>> ofMultimap(() -> null, ArrayList::new).get())
                        .getMessage());

        final AtomicInteger valueCalls = new AtomicInteger();
        final ListMultimap<String, Integer> listMultimap = Suppliers.<String, Integer> ofListMultimap(HashMap::new, () -> {
            final int call = valueCalls.incrementAndGet();
            return call <= 2 ? new ArrayList<>() : null;
        }).get();

        listMultimap.put("a", 1);
        listMultimap.put("a", 2);
        listMultimap.put("b", 3);
        Assertions.assertEquals(2, valueCalls.get());
        Assertions.assertEquals(List.of(1, 2), listMultimap.get("a"));
        Assertions.assertEquals(List.of(3), listMultimap.get("b"));

        // The same checked supplier instance keeps reporting the same message on every failing call.
        for (int i = 0; i < 2; i++) {
            final String key = "c" + i;
            Assertions.assertEquals("'valueSupplier' returned null",
                    Assertions.assertThrows(NullPointerException.class, () -> listMultimap.put(key, 4)).getMessage());
        }

        Assertions.assertEquals("'valueSupplier' returned null",
                Assertions.assertThrows(NullPointerException.class, () -> Suppliers.<String, Integer> ofSetMultimap(HashMap::new, () -> null).get().put("k", 1))
                        .getMessage());
        Assertions.assertEquals("'valueSupplier' returned null",
                Assertions
                        .assertThrows(NullPointerException.class,
                                () -> Suppliers.<String, Integer, Collection<Integer>> ofMultimap(HashMap::new, () -> null).get().put("k", 1))
                        .getMessage());

        final com.landawn.abacus.util.function.Supplier<Multiset<String>> multisetSupplier = Suppliers.ofMultiset(LinkedHashMap::new);
        final Multiset<String> first = multisetSupplier.get();
        final Multiset<String> second = multisetSupplier.get();
        Assertions.assertNotSame(first, second);
        first.add("x");
        Assertions.assertEquals(1, first.count("x"));
        Assertions.assertEquals(0, second.count("x"));
    }
    // ---- perf review 2026-09-26 G076 end ----

    // ---- bug review 2026-09-30 G144 begin ----
    static final java.util.Map<String, Integer> G144_BACKING_MAP = new java.util.LinkedHashMap<>(java.util.Map.of("a", 1, "b", 2));

    /** A named view over shared data: every instance reads and writes G144_BACKING_MAP. */
    static class G144SharedView extends java.util.AbstractMap<String, Integer> {
        @Override
        public java.util.Set<java.util.Map.Entry<String, Integer>> entrySet() {
            return G144_BACKING_MAP.entrySet();
        }

        @Override
        public Integer put(final String key, final Integer value) {
            return G144_BACKING_MAP.put(key, value);
        }
    }

    static final java.util.Map<String, Integer> G144_ANONYMOUS_VIEW = new java.util.AbstractMap<>() {
        @Override
        public java.util.Set<java.util.Map.Entry<String, Integer>> entrySet() {
            return G144_BACKING_MAP.entrySet();
        }
    };

    static final java.util.Map<String, Integer> G144_ANONYMOUS_SUBCLASS_OF_NAMED_VIEW = new G144SharedView() {
    };

    // G144: after the rollback of the anonymous-class changes (owner decision), no factory, reader or Maps result writes into
    // or empties the shared data of an anonymous view: the review found that clearing a "recreated" anonymous instance wiped
    // the backing map of a view (including an anonymous subclass of a named, concrete view class).
    @Test
    public void testFactories_anonymousViewOverSharedDataIsNeverEmptied() {
        for (final java.util.Map<String, Integer> view : java.util.List.of(G144_ANONYMOUS_VIEW, G144_ANONYMOUS_SUBCLASS_OF_NAMED_VIEW)) {
            @SuppressWarnings("rawtypes")
            final Class<? extends java.util.Map> viewClass = view.getClass();

            final java.util.Map<String, Integer> filtered = Maps.filter(view, (k, v) -> "a".equals(k));
            org.junit.jupiter.api.Assertions.assertEquals(java.util.LinkedHashMap.class, filtered.getClass());
            org.junit.jupiter.api.Assertions.assertEquals(java.util.Map.of("a", 1), filtered);

            org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> CommonUtil.newMap(viewClass));
            org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> CommonUtil.newMap(viewClass, 4));
            org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofMap(viewClass).get());
            org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> N.fromJson("{\"c\": 3}", viewClass));

            org.junit.jupiter.api.Assertions.assertEquals(java.util.Map.of("a", 1, "b", 2), G144_BACKING_MAP);
        }
    }
    // ---- bug review 2026-09-30 G144 end ----

    @Test
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public void testRegisteredSupplierRejectsWrongRuntimeType() {
        // Fresh proxy types, not shared library classes (HashBag/LRUMap stayed registered with a wrong supplier for the
        // rest of the JVM, and a re-run failed on the first assertTrue).
        final Class<? extends Collection> collectionType = (Class) freshProxyType(List.class);
        final Class<? extends Map> mapType = (Class) freshProxyType(Map.class);

        Assertions.assertTrue(Suppliers.registerForCollection((Class) collectionType, ArrayList::new));
        Assertions.assertFalse(Suppliers.registerForCollection((Class) collectionType, ArrayList::new));
        Assertions.assertTrue(Suppliers.registerForMap((Class) mapType, HashMap::new));
        Assertions.assertFalse(Suppliers.registerForMap((Class) mapType, HashMap::new));

        Assertions.assertThrows(ClassCastException.class, () -> Suppliers.ofCollection(collectionType).get());
        Assertions.assertThrows(ClassCastException.class, () -> Suppliers.ofMap(mapType).get());
    }

    /**
     * Returns a proxy class implementing {@code type}, defined by a new class loader on every call. A registration on it
     * is invisible to every other test and dies with the loader, so the JVM-global supplier pools are left untouched and
     * the test can be re-run in the same JVM.
     */
    @SuppressWarnings("deprecation")
    private static Class<?> freshProxyType(final Class<?> type) {
        return java.lang.reflect.Proxy.getProxyClass(new ClassLoader(SuppliersTest.class.getClassLoader()) {
        }, type);
    }

    @Test
    public void testOfCollectionAndOfMapReuseBuiltInSingletons() {
        Assertions.assertSame(Suppliers.ofTreeSet(), Suppliers.ofCollection(TreeSet.class));
        Assertions.assertSame(Suppliers.ofArrayDeque(), Suppliers.ofCollection(ArrayDeque.class));
        Assertions.assertSame(Suppliers.ofMultiset(), Suppliers.ofCollection(Multiset.class));
        Assertions.assertSame(Suppliers.ofDeque(), Suppliers.ofCollection(Queue.class));
        Assertions.assertSame(Suppliers.ofDeque(), Suppliers.ofCollection(Deque.class));
        Assertions.assertSame(Suppliers.ofDeque(), Suppliers.ofCollection(java.util.AbstractQueue.class));
        Assertions.assertSame(Suppliers.ofLinkedBlockingQueue(), Suppliers.ofCollection(java.util.concurrent.BlockingQueue.class));
        Assertions.assertSame(Suppliers.ofLinkedBlockingQueue(), Suppliers.ofCollection(LinkedBlockingQueue.class));
        Assertions.assertSame(Suppliers.ofLinkedBlockingDeque(), Suppliers.ofCollection(java.util.concurrent.BlockingDeque.class));
        Assertions.assertSame(Suppliers.ofLinkedBlockingDeque(), Suppliers.ofCollection(LinkedBlockingDeque.class));
        Assertions.assertSame(Suppliers.ofConcurrentLinkedQueue(), Suppliers.ofCollection(ConcurrentLinkedQueue.class));
        Assertions.assertSame(Suppliers.ofPriorityQueue(), Suppliers.ofCollection(PriorityQueue.class));
        Assertions.assertSame(Suppliers.ofCollection(java.util.concurrent.ConcurrentSkipListSet.class),
                Suppliers.ofCollection(java.util.concurrent.ConcurrentSkipListSet.class));
        Assertions.assertEquals(java.util.concurrent.ConcurrentSkipListSet.class,
                Suppliers.ofCollection(java.util.concurrent.ConcurrentSkipListSet.class).get().getClass());
        Assertions.assertEquals(Multiset.class, Suppliers.ofCollection(Multiset.class).get().getClass());

        Assertions.assertSame(Suppliers.ofTreeMap(), Suppliers.ofMap(TreeMap.class));
        Assertions.assertSame(Suppliers.ofConcurrentNavigableMap(), Suppliers.ofMap(ConcurrentSkipListMap.class));
        Assertions.assertSame(Suppliers.ofMap(ConcurrentNavigableMap.class), Suppliers.ofMap(ConcurrentSkipListMap.class));
    }

    @Test
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public void testOfMultimapValidatesValueTypeBeforeCachingMapType() {
        final Class<? extends Map> listMapType = (Class) freshProxyType(Map.class);
        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofListMultimap(listMapType, null));
        Assertions.assertTrue(Suppliers.registerForMap((Class) listMapType, HashMap::new));

        final Class<? extends Map> setMapType = (Class) freshProxyType(Map.class);
        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofSetMultimap(setMapType, null));
        Assertions.assertTrue(Suppliers.registerForMap((Class) setMapType, HashMap::new));
    }

    static final class NoNoArgCollection extends java.util.AbstractCollection<String> {
        NoNoArgCollection(final String requiredTag) {
            N.requireNonNull(requiredTag);
        }

        @Override
        public java.util.Iterator<String> iterator() {
            return java.util.Collections.emptyIterator();
        }

        @Override
        public int size() {
            return 0;
        }
    }

    static final class NoNoArgMap extends java.util.AbstractMap<String, Integer> {
        NoNoArgMap(final String requiredTag) {
            N.requireNonNull(requiredTag);
        }

        @Override
        public Set<Entry<String, Integer>> entrySet() {
            return java.util.Collections.emptySet();
        }
    }

    @Test
    public void testOfCollectionAndOfMapRejectUninstantiableConcreteSubtypes() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofCollection(NoNoArgCollection.class));
        Assertions.assertThrows(IllegalArgumentException.class, () -> Suppliers.ofMap(NoNoArgMap.class));
    }

}
