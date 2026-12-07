package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.SortedMap;
import java.util.TreeMap;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class ImmutableSortedMapTest extends TestBase {

    @Test
    public void testEmpty() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.empty();
        assertNotNull(map);
        assertEquals(0, map.size());
        assertTrue(map.isEmpty());
    }

    @Test
    public void testEmpty_sameInstance() {
        ImmutableSortedMap<String, Integer> map1 = ImmutableSortedMap.empty();
        ImmutableSortedMap<String, Integer> map2 = ImmutableSortedMap.empty();
        assertSame(map1, map2);
    }

    @Test
    public void testSize() {
        ImmutableSortedMap<String, Integer> empty = ImmutableSortedMap.empty();
        assertEquals(0, empty.size());

        ImmutableSortedMap<String, Integer> one = ImmutableSortedMap.of("a", 1);
        assertEquals(1, one.size());

        ImmutableSortedMap<String, Integer> three = ImmutableSortedMap.of("a", 1, "b", 2, "c", 3);
        assertEquals(3, three.size());
    }

    @Test
    public void testIsEmpty() {
        ImmutableSortedMap<String, Integer> empty = ImmutableSortedMap.empty();
        assertTrue(empty.isEmpty());

        ImmutableSortedMap<String, Integer> notEmpty = ImmutableSortedMap.of("a", 1);
        assertFalse(notEmpty.isEmpty());
    }

    @Test
    public void testOf_oneEntry() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("count", 42);
        assertEquals(1, map.size());
        assertEquals(42, map.get("count"));
        assertEquals("count", map.firstKey());
        assertEquals("count", map.lastKey());
    }

    @Test
    public void testOf_twoEntries() {
        ImmutableSortedMap<Integer, String> map = ImmutableSortedMap.of(2, "two", 1, "one");
        assertEquals(2, map.size());
        assertEquals("one", map.get(1));
        assertEquals("two", map.get(2));
        assertEquals(1, map.firstKey());
        assertEquals(2, map.lastKey());
    }

    @Test
    public void testOf_twoEntries_sorted() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("b", 2, "a", 1);
        assertEquals(2, map.size());
        assertEquals("a", map.firstKey());
        assertEquals("b", map.lastKey());
    }

    @Test
    public void testOf_threeEntries() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("c", 3, "a", 1, "b", 2);
        assertEquals(3, map.size());
        assertEquals(1, map.get("a"));
        assertEquals(2, map.get("b"));
        assertEquals(3, map.get("c"));
        assertEquals("a", map.firstKey());
        assertEquals("c", map.lastKey());
    }

    @Test
    public void testOf_fourEntries() {
        ImmutableSortedMap<Integer, String> map = ImmutableSortedMap.of(4, "four", 1, "one", 3, "three", 2, "two");
        assertEquals(4, map.size());
        assertEquals("one", map.get(1));
        assertEquals("two", map.get(2));
        assertEquals("three", map.get(3));
        assertEquals("four", map.get(4));
        assertEquals(1, map.firstKey());
        assertEquals(4, map.lastKey());
    }

    @Test
    public void testOf_fiveEntries() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("e", 5, "c", 3, "a", 1, "d", 4, "b", 2);
        assertEquals(5, map.size());
        assertEquals(1, map.get("a"));
        assertEquals(5, map.get("e"));
        assertEquals("a", map.firstKey());
        assertEquals("e", map.lastKey());
    }

    @Test
    public void testOf_sixEntries() {
        ImmutableSortedMap<Integer, String> map = ImmutableSortedMap.of(6, "six", 3, "three", 1, "one", 5, "five", 2, "two", 4, "four");
        assertEquals(6, map.size());
        assertEquals("one", map.get(1));
        assertEquals("six", map.get(6));
        assertEquals(1, map.firstKey());
        assertEquals(6, map.lastKey());
    }

    @Test
    public void testOf_sevenEntries() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("g", 7, "d", 4, "a", 1, "f", 6, "c", 3, "e", 5, "b", 2);
        assertEquals(7, map.size());
        assertEquals(1, map.get("a"));
        assertEquals(7, map.get("g"));
        assertEquals("a", map.firstKey());
        assertEquals("g", map.lastKey());
    }

    @Test
    public void testOf_eightEntries() {
        ImmutableSortedMap<Integer, String> map = ImmutableSortedMap.of(8, "eight", 4, "four", 1, "one", 6, "six", 3, "three", 7, "seven", 2, "two", 5, "five");
        assertEquals(8, map.size());
        assertEquals("one", map.get(1));
        assertEquals("eight", map.get(8));
        assertEquals(1, map.firstKey());
        assertEquals(8, map.lastKey());
    }

    @Test
    public void testOf_nineEntries() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("i", 9, "e", 5, "a", 1, "h", 8, "d", 4, "g", 7, "c", 3, "f", 6, "b", 2);
        assertEquals(9, map.size());
        assertEquals(1, map.get("a"));
        assertEquals(9, map.get("i"));
        assertEquals("a", map.firstKey());
        assertEquals("i", map.lastKey());
    }

    @Test
    public void testOf_tenEntries() {
        ImmutableSortedMap<Integer, String> map = ImmutableSortedMap.of(10, "ten", 5, "five", 1, "one", 8, "eight", 3, "three", 7, "seven", 2, "two", 9, "nine",
                4, "four", 6, "six");
        assertEquals(10, map.size());
        assertEquals("one", map.get(1));
        assertEquals("ten", map.get(10));
        assertEquals(1, map.firstKey());
        assertEquals(10, map.lastKey());
    }

    @Test
    public void testOf_duplicateKeys() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("a", 1, "a", 2);
        assertEquals(1, map.size());
        assertEquals(2, map.get("a"));
    }

    @Test
    public void testSorting_naturalOrder() {
        ImmutableSortedMap<Integer, String> map = ImmutableSortedMap.of(5, "five", 2, "two", 8, "eight", 1, "one", 3, "three");

        Integer[] expectedKeys = { 1, 2, 3, 5, 8 };
        int index = 0;
        for (Integer key : map.keySet()) {
            assertEquals(expectedKeys[index++], key);
        }
    }

    @Test
    public void testSorting_stringNaturalOrder() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("zebra", 1, "apple", 2, "mango", 3, "banana", 4);

        String[] expectedKeys = { "apple", "banana", "mango", "zebra" };
        int index = 0;
        for (String key : map.keySet()) {
            assertEquals(expectedKeys[index++], key);
        }
    }

    @Test
    public void testEntrySet() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("a", 1, "b", 2, "c", 3);
        assertEquals(3, map.entrySet().size());

        String[] expectedKeys = { "a", "b", "c" };
        int index = 0;
        for (Map.Entry<String, Integer> entry : map.entrySet()) {
            assertEquals(expectedKeys[index++], entry.getKey());
        }
    }

    @Test
    public void testKeySet() {
        ImmutableSortedMap<Integer, String> map = ImmutableSortedMap.of(3, "three", 1, "one", 2, "two");
        assertEquals(3, map.keySet().size());
        assertTrue(map.keySet().contains(1));
        assertTrue(map.keySet().contains(2));
        assertTrue(map.keySet().contains(3));
    }

    @Test
    public void testValues() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("a", 1, "b", 2, "c", 3);
        assertEquals(3, map.values().size());
        assertTrue(map.values().contains(1));
        assertTrue(map.values().contains(2));
        assertTrue(map.values().contains(3));
    }

    @Test
    public void testContainsKey() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("a", 1, "b", 2);
        assertTrue(map.containsKey("a"));
        assertTrue(map.containsKey("b"));
        assertFalse(map.containsKey("c"));
    }

    @Test
    public void testContainsValue() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("a", 1, "b", 2);
        assertTrue(map.containsValue(1));
        assertTrue(map.containsValue(2));
        assertFalse(map.containsValue(3));
    }

    @Test
    public void testOf_TwoEntries() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("beta", 2, "alpha", 1);
        Assertions.assertEquals(2, map.size());
        Assertions.assertEquals("alpha", map.firstKey());
        Assertions.assertEquals("beta", map.lastKey());
        Assertions.assertEquals(1, map.get("alpha"));
        Assertions.assertEquals(2, map.get("beta"));
    }

    @Test
    public void testOf_ThreeEntries() {
        ImmutableSortedMap<Integer, String> map = ImmutableSortedMap.of(3, "three", 1, "one", 2, "two");
        Assertions.assertEquals(3, map.size());
        Iterator<Integer> keys = map.keySet().iterator();
        Assertions.assertEquals(1, keys.next());
        Assertions.assertEquals(2, keys.next());
        Assertions.assertEquals(3, keys.next());
    }

    @Test
    public void testOf_FourEntries() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("d", 4, "b", 2, "c", 3, "a", 1);
        Assertions.assertEquals(4, map.size());
        Assertions.assertEquals("a", map.firstKey());
        Assertions.assertEquals("d", map.lastKey());
    }

    @Test
    public void testOf_FiveEntries() {
        ImmutableSortedMap<Integer, String> map = ImmutableSortedMap.of(5, "five", 3, "three", 1, "one", 4, "four", 2, "two");
        Assertions.assertEquals(5, map.size());
        Assertions.assertEquals(1, map.firstKey());
        Assertions.assertEquals(5, map.lastKey());
    }

    @Test
    public void testOf_SixEntries() {
        ImmutableSortedMap<Integer, String> map = ImmutableSortedMap.of(6, "6", 5, "5", 4, "4", 3, "3", 2, "2", 1, "1");
        Assertions.assertEquals(6, map.size());
    }

    @Test
    public void testOf_SevenEntries() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("g", 7, "f", 6, "e", 5, "d", 4, "c", 3, "b", 2, "a", 1);
        Assertions.assertEquals(7, map.size());
        Assertions.assertEquals("a", map.firstKey());
        Assertions.assertEquals("g", map.lastKey());
    }

    @Test
    public void testOf_EightEntries() {
        ImmutableSortedMap<Integer, String> map = ImmutableSortedMap.of(8, "8", 7, "7", 6, "6", 5, "5", 4, "4", 3, "3", 2, "2", 1, "1");
        Assertions.assertEquals(8, map.size());
    }

    @Test
    public void testOf_NineEntries() {
        ImmutableSortedMap<Integer, String> map = ImmutableSortedMap.of(9, "9", 8, "8", 7, "7", 6, "6", 5, "5", 4, "4", 3, "3", 2, "2", 1, "1");
        Assertions.assertEquals(9, map.size());
    }

    @Test
    public void testOf_TenEntries() {
        ImmutableSortedMap<Integer, String> map = ImmutableSortedMap.of(10, "10", 9, "9", 8, "8", 7, "7", 6, "6", 5, "5", 4, "4", 3, "3", 2, "2", 1, "1");
        Assertions.assertEquals(10, map.size());
        Assertions.assertEquals(1, map.firstKey());
        Assertions.assertEquals(10, map.lastKey());
    }

    @Test
    public void testIteratorOrder() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("dog", 4, "cat", 3, "bird", 2, "ant", 1);
        Iterator<Map.Entry<String, Integer>> iter = map.entrySet().iterator();

        Map.Entry<String, Integer> entry = iter.next();
        Assertions.assertEquals("ant", entry.getKey());
        Assertions.assertEquals(1, entry.getValue());

        entry = iter.next();
        Assertions.assertEquals("bird", entry.getKey());

        entry = iter.next();
        Assertions.assertEquals("cat", entry.getKey());

        entry = iter.next();
        Assertions.assertEquals("dog", entry.getKey());

        Assertions.assertFalse(iter.hasNext());
    }

    @Test
    public void testWithNullValues() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("a", null, "b", 2);
        assertEquals(2, map.size());
        assertNull(map.get("a"));
        assertEquals(2, map.get("b"));
    }

    @Test
    public void testGet() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("key", 42);
        assertEquals(42, map.get("key"));
        assertNull(map.get("nonexistent"));
    }

    @Test
    public void testToString() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("a", 1, "b", 2);
        String str = map.toString();
        assertNotNull(str);
        assertTrue(str.contains("a"));
        assertTrue(str.contains("1"));
    }

    @Test
    public void testOf_SingleEntry() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("one", 1);
        Assertions.assertEquals(1, map.size());
        Assertions.assertEquals(1, map.get("one"));
        Assertions.assertEquals("one", map.firstKey());
        Assertions.assertEquals("one", map.lastKey());
    }

    @Test
    public void testImmutability_put() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("a", 1, "b", 2);
        assertThrows(UnsupportedOperationException.class, () -> {
            map.put("c", 3);
        });
    }

    @Test
    public void testImmutability_remove() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("a", 1, "b", 2);
        assertThrows(UnsupportedOperationException.class, () -> {
            map.remove("a");
        });
    }

    @Test
    public void testImmutability_clear() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("a", 1, "b", 2);
        assertThrows(UnsupportedOperationException.class, () -> {
            map.clear();
        });
    }

    @Test
    public void testImmutability_putAll() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("a", 1);
        Map<String, Integer> other = new HashMap<>();
        other.put("b", 2);

        assertThrows(UnsupportedOperationException.class, () -> {
            map.putAll(other);
        });
    }

    @Test
    public void testMutationMethods_ThrowUnsupported() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("a", 1, "b", 2);

        Assertions.assertThrows(UnsupportedOperationException.class, () -> map.put("c", 3));
        Assertions.assertThrows(UnsupportedOperationException.class, () -> map.remove("a"));
        Assertions.assertThrows(UnsupportedOperationException.class, () -> map.clear());
        Assertions.assertThrows(UnsupportedOperationException.class, () -> map.putAll(CommonUtil.asMap("d", 4)));
    }

    @Test
    public void testCopyOf_fromHashMap() {
        Map<String, Integer> mutable = new HashMap<>();
        mutable.put("b", 2);
        mutable.put("a", 1);
        mutable.put("c", 3);

        ImmutableSortedMap<String, Integer> immutable = ImmutableSortedMap.copyOf(mutable);
        assertEquals(3, immutable.size());
        assertEquals(1, immutable.get("a"));
        assertEquals(2, immutable.get("b"));
        assertEquals(3, immutable.get("c"));
        assertEquals("a", immutable.firstKey());
        assertEquals("c", immutable.lastKey());

        mutable.put("d", 4);
        assertEquals(3, immutable.size());
        assertFalse(immutable.containsKey("d"));
    }

    @Test
    public void testCopyOf_fromSortedMap() {
        SortedMap<String, Integer> sortedMap = new TreeMap<>();
        sortedMap.put("z", 26);
        sortedMap.put("a", 1);
        sortedMap.put("m", 13);

        ImmutableSortedMap<String, Integer> immutable = ImmutableSortedMap.copyOf(sortedMap);
        assertEquals(3, immutable.size());
        assertEquals("a", immutable.firstKey());
        assertEquals("z", immutable.lastKey());

        sortedMap.put("b", 2);
        assertEquals(3, immutable.size());
        assertFalse(immutable.containsKey("b"));
    }

    @Test
    public void testCopyOf() {
        SortedMap<String, Integer> source = new TreeMap<>();
        source.put("charlie", 3);
        source.put("alpha", 1);
        source.put("beta", 2);

        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.copyOf(source);
        Assertions.assertEquals(3, map.size());
        Iterator<String> keys = map.keySet().iterator();
        Assertions.assertEquals("alpha", keys.next());
        Assertions.assertEquals("beta", keys.next());
        Assertions.assertEquals("charlie", keys.next());
    }

    @Test
    public void testCopyOf_fromImmutableSortedMap() {
        ImmutableSortedMap<String, Integer> original = ImmutableSortedMap.of("a", 1, "b", 2);
        ImmutableSortedMap<String, Integer> copy = ImmutableSortedMap.copyOf(original);
        assertSame(original, copy);
    }

    @Test
    public void testCopyOf_fromNull() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.copyOf(null);
        assertNotNull(map);
        assertTrue(map.isEmpty());
    }

    @Test
    public void testCopyOf_fromEmptyMap() {
        Map<String, Integer> emptyMap = new HashMap<>();
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.copyOf(emptyMap);
        assertNotNull(map);
        assertTrue(map.isEmpty());
    }

    @Test
    public void testCopyOf_fromSortedMapWithComparator() {
        SortedMap<String, Integer> sortedMap = new TreeMap<>(Comparator.reverseOrder());
        sortedMap.put("a", 1);
        sortedMap.put("b", 2);
        sortedMap.put("c", 3);

        ImmutableSortedMap<String, Integer> immutable = ImmutableSortedMap.copyOf(sortedMap);
        assertEquals(3, immutable.size());
        assertNotNull(immutable.comparator());
        assertEquals("c", immutable.firstKey());
        assertEquals("a", immutable.lastKey());
    }

    @Test
    public void testCopyOf_emptySortedMapRetainsComparator() {
        Comparator<String> comparator = Comparator.reverseOrder();
        SortedMap<String, Integer> sortedMap = new TreeMap<>(comparator);

        assertSame(comparator, ImmutableSortedMap.copyOf(sortedMap).comparator());
    }

    @Test
    public void testCopyOf_Empty() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.copyOf(new TreeMap<>());
        Assertions.assertTrue(map.isEmpty());
    }

    @Test
    public void testCopyOf_Null() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.copyOf(null);
        Assertions.assertTrue(map.isEmpty());
    }

    @Test
    public void testWrap_fromSortedMap() {
        SortedMap<Integer, String> mutable = new TreeMap<>();
        mutable.put(1, "one");
        mutable.put(2, "two");

        ImmutableSortedMap<Integer, String> wrapped = ImmutableSortedMap.wrap(mutable);
        assertEquals(2, wrapped.size());

        mutable.put(3, "three");
        assertEquals(3, wrapped.size());
        assertTrue(wrapped.containsKey(3));
    }

    @Test
    public void testWrap() {
        SortedMap<String, Integer> mutable = new TreeMap<>();
        mutable.put("b", 2);
        mutable.put("a", 1);

        ImmutableSortedMap<String, Integer> wrapped = ImmutableSortedMap.wrap(mutable);
        Assertions.assertEquals(2, wrapped.size());

        mutable.put("c", 3);
        Assertions.assertEquals(3, wrapped.size());
        Assertions.assertTrue(wrapped.containsKey("c"));
        Assertions.assertEquals("c", wrapped.lastKey());
    }

    @Test
    public void testWrap_fromImmutableSortedMap() {
        ImmutableSortedMap<String, Integer> original = ImmutableSortedMap.of("a", 1);
        ImmutableSortedMap<String, Integer> wrapped = ImmutableSortedMap.wrap(original);
        assertSame(original, wrapped);
    }

    @Test
    public void testWrap_fromNull() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.wrap((SortedMap<String, Integer>) null);
        assertNotNull(map);
        assertTrue(map.isEmpty());
    }

    @Test
    public void testWrap_Null() {
        ImmutableSortedMap<String, Integer> wrapped = ImmutableSortedMap.wrap(null);
        Assertions.assertTrue(wrapped.isEmpty());
    }

    @Test
    public void testWrap_mapThrowsException() {
        Map<String, Integer> regularMap = new HashMap<>();
        assertThrows(UnsupportedOperationException.class, () -> {
            ImmutableSortedMap.wrap(regularMap);
        });
    }

    @Test
    public void testWrap_Map_Deprecated() {
        Assertions.assertThrows(UnsupportedOperationException.class, () -> {
            ImmutableSortedMap.wrap(new HashMap<String, Integer>());
        });
    }

    @Test
    public void testComparator_naturalOrder() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("a", 1, "b", 2);
        assertNull(map.comparator());
    }

    @Test
    public void testComparator_customOrder() {
        Comparator<String> reverseOrder = Comparator.reverseOrder();
        SortedMap<String, Integer> customMap = new TreeMap<>(reverseOrder);
        customMap.put("a", 1);
        customMap.put("b", 2);

        ImmutableSortedMap<String, Integer> immutable = ImmutableSortedMap.wrap(customMap);
        assertNotNull(immutable.comparator());
        assertSame(reverseOrder, immutable.comparator());
    }

    @Test
    public void testComparator() {
        ImmutableSortedMap<String, Integer> naturalOrder = ImmutableSortedMap.of("a", 1, "b", 2);
        Assertions.assertNull(naturalOrder.comparator());

        SortedMap<String, Integer> customOrder = new TreeMap<>(Comparator.reverseOrder());
        customOrder.put("a", 1);
        customOrder.put("b", 2);
        ImmutableSortedMap<String, Integer> withComparator = ImmutableSortedMap.wrap(customOrder);
        Assertions.assertNotNull(withComparator.comparator());
    }

    @Test
    public void testSubMap() {
        ImmutableSortedMap<Integer, String> map = ImmutableSortedMap.of(1, "one", 2, "two", 3, "three", 4, "four", 5, "five");

        ImmutableSortedMap<Integer, String> subMap = map.subMap(2, 4);
        assertEquals(2, subMap.size());
        assertTrue(subMap.containsKey(2));
        assertTrue(subMap.containsKey(3));
        assertFalse(subMap.containsKey(1));
        assertFalse(subMap.containsKey(4));
        assertEquals("two", subMap.get(2));
        assertEquals("three", subMap.get(3));
    }

    @Test
    public void testSubMap_emptyRange() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("a", 1, "b", 2, "c", 3);
        ImmutableSortedMap<String, Integer> subMap = map.subMap("b", "b");
        assertTrue(subMap.isEmpty());
    }

    @Test
    public void testSubMap_Empty() {
        ImmutableSortedMap<Integer, String> map = ImmutableSortedMap.of(1, "one", 2, "two", 3, "three");
        ImmutableSortedMap<Integer, String> sub = map.subMap(2, 2);
        Assertions.assertTrue(sub.isEmpty());
    }

    @Test
    public void testSubMap_invalidRange() {
        ImmutableSortedMap<Integer, String> map = ImmutableSortedMap.of(1, "one", 2, "two", 3, "three");
        assertThrows(IllegalArgumentException.class, () -> {
            map.subMap(3, 1);
        });
    }

    @Test
    public void testSubMap_isImmutable() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("a", 1, "b", 2, "c", 3, "d", 4);
        ImmutableSortedMap<String, Integer> subMap = map.subMap("b", "d");

        assertThrows(UnsupportedOperationException.class, () -> {
            subMap.put("x", 99);
        });
    }

    @Test
    public void testSubMap_IllegalArgument() {
        ImmutableSortedMap<Integer, String> map = ImmutableSortedMap.of(1, "one", 2, "two");
        Assertions.assertThrows(IllegalArgumentException.class, () -> map.subMap(2, 1));
    }

    @Test
    public void testHeadMap() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("a", 1, "b", 2, "c", 3, "d", 4);

        ImmutableSortedMap<String, Integer> headMap = map.headMap("c");
        assertEquals(2, headMap.size());
        assertTrue(headMap.containsKey("a"));
        assertTrue(headMap.containsKey("b"));
        assertFalse(headMap.containsKey("c"));
        assertFalse(headMap.containsKey("d"));
        assertEquals(1, headMap.get("a"));
        assertEquals(2, headMap.get("b"));
    }

    @Test
    public void testHeadMap_empty() {
        ImmutableSortedMap<Integer, String> map = ImmutableSortedMap.of(5, "five", 10, "ten", 15, "fifteen");
        ImmutableSortedMap<Integer, String> headMap = map.headMap(1);
        assertTrue(headMap.isEmpty());
    }

    @Test
    public void testHeadMap_Empty() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("b", 2, "c", 3, "d", 4);
        ImmutableSortedMap<String, Integer> head = map.headMap("a");
        Assertions.assertTrue(head.isEmpty());
    }

    @Test
    public void testHeadMap_isImmutable() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("a", 1, "b", 2, "c", 3);
        ImmutableSortedMap<String, Integer> headMap = map.headMap("c");

        assertThrows(UnsupportedOperationException.class, () -> {
            headMap.put("x", 99);
        });
    }

    @Test
    public void testTailMap() {
        ImmutableSortedMap<Integer, String> map = ImmutableSortedMap.of(10, "ten", 20, "twenty", 30, "thirty", 40, "forty");

        ImmutableSortedMap<Integer, String> tailMap = map.tailMap(25);
        assertEquals(2, tailMap.size());
        assertTrue(tailMap.containsKey(30));
        assertTrue(tailMap.containsKey(40));
        assertFalse(tailMap.containsKey(10));
        assertFalse(tailMap.containsKey(20));
        assertEquals("thirty", tailMap.get(30));
        assertEquals("forty", tailMap.get(40));
    }

    @Test
    public void testTailMap_fromFirstKey() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("a", 1, "b", 2, "c", 3);
        ImmutableSortedMap<String, Integer> tailMap = map.tailMap("a");
        assertEquals(3, tailMap.size());
        assertEquals(map.size(), tailMap.size());
    }

    @Test
    public void testTailMap_All() {
        ImmutableSortedMap<Integer, String> map = ImmutableSortedMap.of(10, "ten", 20, "twenty", 30, "thirty");
        ImmutableSortedMap<Integer, String> tail = map.tailMap(5);
        Assertions.assertEquals(3, tail.size());
    }

    @Test
    public void testTailMap_empty() {
        ImmutableSortedMap<Integer, String> map = ImmutableSortedMap.of(1, "one", 2, "two", 3, "three");
        ImmutableSortedMap<Integer, String> tailMap = map.tailMap(100);
        assertTrue(tailMap.isEmpty());
    }

    @Test
    public void testTailMap_isImmutable() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("a", 1, "b", 2, "c", 3);
        ImmutableSortedMap<String, Integer> tailMap = map.tailMap("b");

        assertThrows(UnsupportedOperationException.class, () -> {
            tailMap.put("x", 99);
        });
    }

    @Test
    public void testFirstKey() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("banana", 2, "apple", 1, "cherry", 3);
        assertEquals("apple", map.firstKey());
    }

    @Test
    public void testFirstKey_singleElement() {
        ImmutableSortedMap<Integer, String> map = ImmutableSortedMap.of(42, "answer");
        assertEquals(42, map.firstKey());
    }

    @Test
    public void testFirstKey_emptyMap() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.empty();
        assertThrows(NoSuchElementException.class, () -> {
            map.firstKey();
        });
    }

    @Test
    public void testEquals() {
        ImmutableSortedMap<String, Integer> map1 = ImmutableSortedMap.of("a", 1, "b", 2);
        ImmutableSortedMap<String, Integer> map2 = ImmutableSortedMap.of("a", 1, "b", 2);
        ImmutableSortedMap<String, Integer> map3 = ImmutableSortedMap.of("a", 1, "c", 3);

        assertEquals(map1, map2);
        assertNotSame(map1, map2);
        assertFalse(map1.equals(map3));
    }

    @Test
    public void testHashCode() {
        ImmutableSortedMap<String, Integer> map1 = ImmutableSortedMap.of("a", 1, "b", 2);
        ImmutableSortedMap<String, Integer> map2 = ImmutableSortedMap.of("a", 1, "b", 2);

        assertEquals(map1.hashCode(), map2.hashCode());
    }

    @Test
    public void testLastKey() {
        ImmutableSortedMap<Integer, String> map = ImmutableSortedMap.of(3, "three", 1, "one", 4, "four", 1, "uno", 5, "five");
        assertEquals(5, map.lastKey());
    }

    @Test
    public void testLastKey_singleElement() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.of("only", 1);
        assertEquals("only", map.lastKey());
    }

    @Test
    public void testLastKey_emptyMap() {
        ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.empty();
        assertThrows(NoSuchElementException.class, () -> {
            map.lastKey();
        });
    }

    /** A key type that is deliberately NOT Comparable. */
    private static final class NotComparable {
        private final String s;

        NotComparable(final String s) {
            this.s = s;
        }

        @Override
        public String toString() {
            return s;
        }
    }

    @Test
    public void testOf_nonComparableKeySelectsInheritedUnsortedFactory() {
        // of(...) requires K extends Comparable. A non-Comparable key is not applicable to
        // ImmutableSortedMap.of, so the call binds to ImmutableMap.of and returns an unsorted map.
        // The hierarchy is unchanged, so this fallback remains; a result demanded as
        // ImmutableSortedMap<NotComparable, Integer> would not compile.
        final ImmutableMap<NotComparable, Integer> one = ImmutableMap.of(new NotComparable("z"), 1);
        final ImmutableMap<NotComparable, Integer> two = ImmutableMap.of(new NotComparable("z"), 1, new NotComparable("a"), 2);
        assertFalse(one instanceof SortedMap);
        assertFalse(two instanceof SortedMap);
        assertEquals(1, one.size());
        assertEquals(2, two.size());
    }

    @Test
    public void testOf_isStillSortedForComparableKeys() {
        final ImmutableSortedMap<String, Integer> m = ImmutableSortedMap.of("b", 2, "a", 1, "c", 3);

        assertEquals(java.util.Arrays.asList("a", "b", "c"), new java.util.ArrayList<>(m.keySet()));
        assertEquals("a", m.firstKey());
        assertEquals("c", m.lastKey());
        assertNull(m.comparator());
        assertThrows(NullPointerException.class, () -> ImmutableSortedMap.of((String) null, 1));
    }

    @Test
    public void testBuilderIsBlocked() {
        // ImmutableMap.builder() is inherited through this class's name and would silently build an
        // unsorted ImmutableMap in insertion order.
        assertThrows(UnsupportedOperationException.class, ImmutableSortedMap::builder);
        assertThrows(UnsupportedOperationException.class, () -> ImmutableSortedMap.builder(new TreeMap<String, Integer>()));
    }

    @Test
    public void testCopyOf_copiesAWrappedView() {
        final SortedMap<String, Integer> live = new TreeMap<>();
        live.put("a", 1);

        final ImmutableSortedMap<String, Integer> view = ImmutableSortedMap.wrap(live);
        final ImmutableSortedMap<String, Integer> copy = ImmutableSortedMap.copyOf(view);

        assertNotSame(view, copy);

        live.put("b", 2);

        assertEquals(2, view.size());
        assertEquals(1, copy.size());
        assertFalse(copy.containsKey("b"));
    }

    @Test
    public void testCopyOf_returnsSameInstanceForAnOwningMap() {
        final ImmutableSortedMap<String, Integer> owned = ImmutableSortedMap.of("a", 1);
        assertSame(owned, ImmutableSortedMap.copyOf(owned));

        final ImmutableSortedMap<String, Integer> copied = ImmutableSortedMap.copyOf(new TreeMap<>(Map.of("a", 1)));
        assertSame(copied, ImmutableSortedMap.copyOf(copied));
    }

    @Test
    public void testRangeViewsInheritOwnership() {
        final ImmutableSortedMap<String, Integer> owned = ImmutableSortedMap.of("a", 1, "b", 2, "c", 3);
        final ImmutableSortedMap<String, Integer> ownedSub = owned.subMap("a", "c");
        final ImmutableSortedMap<String, Integer> ownedHead = owned.headMap("c");
        final ImmutableSortedMap<String, Integer> ownedTail = owned.tailMap("b");
        assertSame(ownedSub, ImmutableSortedMap.copyOf(ownedSub));
        assertSame(ownedHead, ImmutableSortedMap.copyOf(ownedHead));
        assertSame(ownedTail, ImmutableSortedMap.copyOf(ownedTail));

        final SortedMap<String, Integer> live = new TreeMap<>(Map.of("a", 1, "c", 3));
        final ImmutableSortedMap<String, Integer> viewSub = ImmutableSortedMap.wrap(live).subMap("a", "d");
        final ImmutableSortedMap<String, Integer> copy = ImmutableSortedMap.copyOf(viewSub);
        assertNotSame(viewSub, copy);

        live.put("b", 2);
        assertEquals(3, viewSub.size());
        assertEquals(2, copy.size());

        // the range views stay read-only
        assertThrows(UnsupportedOperationException.class, () -> viewSub.put("z", 9));
        assertThrows(UnsupportedOperationException.class, () -> ownedSub.put("z", 9));
    }

    @Test
    public void testCopyOfRetainsComparatorAndCopyIsIndependent() {
        final SortedMap<String, Integer> src = new TreeMap<>(Comparator.reverseOrder());
        src.put("a", 1);
        src.put("b", 2);

        final ImmutableSortedMap<String, Integer> copy = ImmutableSortedMap.copyOf(src);
        src.put("c", 3);

        assertEquals(2, copy.size());
        assertEquals(java.util.Arrays.asList("b", "a"), new java.util.ArrayList<>(copy.keySet()));
        // the source's comparator is carried into the copy, not merely "some" comparator
        assertSame(Comparator.reverseOrder(), copy.comparator());
        assertEquals("b", copy.firstKey());
    }

    @Test
    public void testPollFirstEntryAndPollLastEntryThrowEvenOnAnEmptyMap() {
        // The inherited SortedMap defaults only reject the call because entrySet().iterator().remove()
        // does: on an EMPTY map they never reach the removal and silently return null. The overrides
        // must reject it for both shapes - the empty one is the case the overrides exist for.
        final ImmutableSortedMap<String, Integer> empty = ImmutableSortedMap.empty();
        assertTrue(empty.isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> empty.pollFirstEntry());
        assertThrows(UnsupportedOperationException.class, () -> empty.pollLastEntry());

        final ImmutableSortedMap<String, Integer> filled = ImmutableSortedMap.of("a", 1, "b", 2);
        assertThrows(UnsupportedOperationException.class, () -> filled.pollFirstEntry());
        assertThrows(UnsupportedOperationException.class, () -> filled.pollLastEntry());

        // a range view is an ImmutableSortedMap as well, and an empty range is the easiest way to land
        // on the silent no-op by accident
        final ImmutableSortedMap<String, Integer> emptyRange = filled.subMap("c", "d");
        assertTrue(emptyRange.isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> emptyRange.pollFirstEntry());
        assertThrows(UnsupportedOperationException.class, () -> emptyRange.pollLastEntry());
    }

    @Test
    public void test_reversed_isNarrowedToAnImmutableSortedMap() {
        // Called through the SortedMap interface so the assertion is about the runtime answer, not the
        // compiled descriptor: the SortedMap.reversed() default hands back a java.util.ReverseOrderSortedMapView,
        // which is neither an ImmutableSortedMap nor an Immutable.
        final SortedMap<String, Integer> source = ImmutableSortedMap.of("a", 1, "b", 2, "c", 3);
        final SortedMap<String, Integer> reversed = source.reversed();

        assertTrue(reversed instanceof ImmutableSortedMap, "reversed() returned " + reversed.getClass().getName());
        assertTrue(reversed instanceof Immutable, "reversed() returned " + reversed.getClass().getName());
        assertEquals("{c=3, b=2, a=1}", reversed.toString());
        assertEquals("c", reversed.firstKey());
        assertEquals("a", reversed.lastKey());

        final ImmutableSortedMap<String, Integer> narrowed = ImmutableSortedMap.of("a", 1, "b", 2).reversed();
        assertEquals("{b=2, a=1}", narrowed.toString());
        assertThrows(UnsupportedOperationException.class, () -> narrowed.put("c", 3));
    }

    @Test
    public void test_reversed_propagatesOwnershipAndIsEqualAfterDoubleReverse() {
        final ImmutableSortedMap<String, Integer> owning = ImmutableSortedMap.of("a", 1, "b", 2);
        final ImmutableSortedMap<String, Integer> reversed = owning.reversed();

        // an owning parent yields an owning view, exactly like headMap/tailMap/subMap
        assertSame(reversed, ImmutableSortedMap.copyOf(reversed));

        // reversed().reversed() is equal but NOT the same instance - the rule descendingMap() already follows
        assertEquals(owning, reversed.reversed());
        assertNotSame(owning, reversed.reversed());

        final TreeMap<String, Integer> live = new TreeMap<>();
        live.put("a", 1);
        final ImmutableSortedMap<String, Integer> wrapped = ImmutableSortedMap.wrap(live).reversed();
        live.put("b", 2);
        assertEquals("{b=2, a=1}", wrapped.toString());
        assertNotSame(wrapped, ImmutableSortedMap.copyOf(wrapped));
    }

    @Test
    public void testImmutableSortedMapBackingConstructor() {
        final TreeMap<String, Integer> backing = new TreeMap<>();
        backing.put("b", 2);
        final ImmutableSortedMap<String, Integer> view = new ImmutableSortedMap<>(backing);
        backing.put("a", 1);
        assertEquals("a", view.firstKey());
        assertEquals(2, view.size());
        assertThrows(UnsupportedOperationException.class, () -> view.put("c", 3));
    }

    @Test
    public void testFirstEntryAndLastEntryReturnImmutableEntryAndBlockMutationLeak() {
        assertNull(ImmutableSortedMap.empty().firstEntry());
        assertNull(ImmutableSortedMap.empty().lastEntry());

        final TreeMap<String, Integer> withNullValue = new TreeMap<>();
        withNullValue.put("a", null);
        withNullValue.put("b", 2);
        final ImmutableSortedMap<String, Integer> map = ImmutableSortedMap.copyOf(withNullValue);

        final ImmutableEntry<String, Integer> first = map.firstEntry();
        final ImmutableEntry<String, Integer> last = map.lastEntry();
        assertEquals("a", first.getKey());
        assertNull(first.getValue());
        assertEquals("b", last.getKey());
        assertEquals(Integer.valueOf(2), last.getValue());
        assertThrows(UnsupportedOperationException.class, () -> first.setValue(99));
        assertThrows(UnsupportedOperationException.class, () -> last.setValue(99));

        assertEquals("b", map.reversed().firstEntry().getKey());
        assertEquals("a", map.reversed().lastEntry().getKey());
        assertNull(map.subMap("a", "a").firstEntry());
        assertNull(map.subMap("a", "a").lastEntry());

        // Custom SortedMap whose firstEntry()/lastEntry() return live mutable entries
        final TreeMap<String, Integer> live = new TreeMap<>();
        live.put("a", 1);
        live.put("b", 2);
        final class LiveEntrySortedMap extends java.util.AbstractMap<String, Integer> implements SortedMap<String, Integer> {
            @Override
            public java.util.Set<Entry<String, Integer>> entrySet() {
                return live.entrySet();
            }

            @Override
            public Comparator<? super String> comparator() {
                return live.comparator();
            }

            @Override
            public SortedMap<String, Integer> subMap(final String fromKey, final String toKey) {
                return live.subMap(fromKey, toKey);
            }

            @Override
            public SortedMap<String, Integer> headMap(final String toKey) {
                return live.headMap(toKey);
            }

            @Override
            public SortedMap<String, Integer> tailMap(final String fromKey) {
                return live.tailMap(fromKey);
            }

            @Override
            public String firstKey() {
                return live.firstKey();
            }

            @Override
            public String lastKey() {
                return live.lastKey();
            }

            @Override
            public Entry<String, Integer> firstEntry() {
                return live.entrySet().iterator().next();
            }

            @Override
            public Entry<String, Integer> lastEntry() {
                return live.descendingMap().entrySet().iterator().next();
            }
        }
        final SortedMap<String, Integer> customLiveSorted = new LiveEntrySortedMap();

        final ImmutableSortedMap<String, Integer> wrappedCustom = ImmutableSortedMap.wrap(customLiveSorted);
        assertThrows(UnsupportedOperationException.class, () -> wrappedCustom.firstEntry().setValue(100));
        assertThrows(UnsupportedOperationException.class, () -> wrappedCustom.lastEntry().setValue(200));
        assertEquals(Integer.valueOf(1), live.get("a"));
        assertEquals(Integer.valueOf(2), live.get("b"));
    }

    @Test
    public void testPutFirstAndPutLastAlwaysThrowUnsupportedOperation() {
        final ImmutableSortedMap<String, Integer> empty = ImmutableSortedMap.empty();
        assertThrows(UnsupportedOperationException.class, () -> empty.putFirst("a", 1));
        assertThrows(UnsupportedOperationException.class, () -> empty.putLast("a", 1));

        final ImmutableSortedMap<String, Integer> filled = ImmutableSortedMap.of("a", 1, "b", 2);
        assertThrows(UnsupportedOperationException.class, () -> filled.putFirst("a", 10));
        assertThrows(UnsupportedOperationException.class, () -> filled.putLast("c", 3));
        assertThrows(UnsupportedOperationException.class, () -> filled.reversed().putFirst("c", 3));
        assertThrows(UnsupportedOperationException.class, () -> filled.reversed().putLast("a", 10));
    }
}
