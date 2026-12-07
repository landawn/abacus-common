package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Hashtable;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.type.Type;

public class MapsTest extends MapsTestSupport {

    // containsEntry

    @Test
    public void testContains_entry() {
        Map<String, Integer> map = Map.of("a", 1, "b", 2);
        map = new HashMap<>(map);
        map.put("c", null);
        assertTrue(Maps.containsEntry(map, CommonUtil.newEntry("a", 1)));
        assertFalse(Maps.containsEntry(map, CommonUtil.newEntry("a", 2)));
        assertTrue(Maps.containsEntry(map, CommonUtil.newEntry("c", null)));
        assertFalse(Maps.containsEntry(map, CommonUtil.newEntry("d", null)));
    }

    @Test
    public void testContains_keyValue() {
        Map<String, Integer> map = Map.of("a", 1, "b", 2);
        map = new HashMap<>(map);
        map.put("c", null);
        assertTrue(Maps.containsEntry(map, "a", 1));
        assertFalse(Maps.containsEntry(map, "a", 2));
        assertTrue(Maps.containsEntry(map, "c", null));
        assertFalse(Maps.containsEntry(map, "d", null));
    }

    @Test
    public void testContainsEntry() {
        Map.Entry<String, String> entry = CommonUtil.newEntry("key1", "value1");
        assertTrue(Maps.containsEntry(testMap, entry));

        Map.Entry<String, String> wrongValue = CommonUtil.newEntry("key1", "wrongValue");
        assertFalse(Maps.containsEntry(testMap, wrongValue));

        Map.Entry<String, String> missing = CommonUtil.newEntry("missing", "value");
        assertFalse(Maps.containsEntry(testMap, missing));
    }

    @Test
    public void testContainsEntry_emptyMap() {
        assertFalse(Maps.containsEntry(new HashMap<>(), CommonUtil.newEntry("a", "b")));
    }

    @Test
    public void testContainsEntry_nullMap() {
        assertFalse(Maps.containsEntry((Map<String, String>) null, CommonUtil.newEntry("a", "b")));
    }

    @Test
    public void testContainsEntry_WithMapEntry() {
        Map<String, Integer> map = new HashMap<>();
        map.put("a", 1);

        Map.Entry<String, Integer> entry = Maps.newEntry("a", 1);
        assertTrue(Maps.containsEntry(map, entry));

        Map.Entry<String, Integer> wrongEntry = Maps.newEntry("a", 2);
        assertFalse(Maps.containsEntry(map, wrongEntry));
    }

    @Test
    public void testContainsKeyValue() {
        assertTrue(Maps.containsEntry(testMap, "key1", "value1"));
        assertFalse(Maps.containsEntry(testMap, "key1", "wrongValue"));
        assertFalse(Maps.containsEntry(testMap, "missing", "value1"));

        testMap.put("nullKey", null);
        assertTrue(Maps.containsEntry(testMap, "nullKey", null));

        assertFalse(Maps.containsEntry(new HashMap<>(), "key", "value"));
        assertFalse(Maps.containsEntry(null, "key", "value"));
    }

    @Test
    public void testEntrySet() {
        Set<Map.Entry<String, String>> entries = Maps.entrySet(testMap);
        assertEquals(3, entries.size());

        assertTrue(Maps.entrySet(null).isEmpty());
        assertTrue(Maps.entrySet(new HashMap<>()).isEmpty());
        assertNotNull(Maps.entrySet(null));
    }

    @Test
    public void testKeys() {
        Set<String> keys = Maps.keySet(testMap);
        assertEquals(3, keys.size());
        assertTrue(keys.contains("key1"));
        assertTrue(keys.contains("key2"));
        assertTrue(keys.contains("key3"));

        assertTrue(Maps.keySet(null).isEmpty());
        assertTrue(Maps.keySet(new HashMap<>()).isEmpty());
        assertNotNull(Maps.keySet(null));
    }

    @Test
    public void testKeySetValuesEntrySet_alwaysUnmodifiable() {
        final Map<String, Integer> map = new LinkedHashMap<>();
        map.put("a", 1);
        map.put("b", 2);

        final Set<String> keys = Maps.keySet(map);
        final Collection<Integer> values = Maps.values(map);
        final Set<Map.Entry<String, Integer>> entries = Maps.entrySet(map);

        assertThrows(UnsupportedOperationException.class, () -> keys.remove("a"));
        assertThrows(UnsupportedOperationException.class, values::clear);
        assertThrows(UnsupportedOperationException.class, entries::clear);

        // empty/null inputs also return unmodifiable (empty) views
        assertThrows(UnsupportedOperationException.class, () -> Maps.keySet(null).add("x"));
        assertThrows(UnsupportedOperationException.class, () -> Maps.values(new HashMap<String, Integer>()).add(1));
        assertThrows(UnsupportedOperationException.class, () -> Maps.entrySet(new HashMap<String, Integer>()).clear());

        // the non-empty result is a live read-through view of the backing map
        map.put("c", 3);
        assertTrue(keys.contains("c"));
        assertEquals(3, keys.size());
        assertEquals(3, values.size());
        assertEquals(3, entries.size());
    }

    @Test
    public void testNewEntry() {
        Map.Entry<String, Integer> entry = Maps.newEntry("key", 100);
        assertEquals("key", entry.getKey());
        assertEquals(Integer.valueOf(100), entry.getValue());

        entry.setValue(200);
        assertEquals(Integer.valueOf(200), entry.getValue());
    }

    @Test
    public void testNewEntry_values() {
        Map.Entry<String, Integer> entry = Maps.newEntry("key", 123);
        assertEquals("key", entry.getKey());
        assertEquals(123, entry.getValue().intValue());

        Map.Entry<String, String> nullEntry = Maps.newEntry(null, null);
        assertNull(nullEntry.getKey());
        assertNull(nullEntry.getValue());
    }

    @Test
    public void testNewImmutableEntry() {
        ImmutableEntry<String, Integer> entry = Maps.newImmutableEntry("key", 100);
        assertEquals("key", entry.getKey());
        assertEquals(Integer.valueOf(100), entry.getValue());

        assertThrows(UnsupportedOperationException.class, () -> entry.setValue(200));
    }

    @Test
    public void testNewImmutableEntry_values() {
        ImmutableEntry<String, Integer> entry = Maps.newImmutableEntry("key", 123);
        assertEquals("key", entry.getKey());
        assertEquals(123, entry.getValue().intValue());
    }

    @Test
    public void testValues() {
        Collection<String> values = Maps.values(testMap);
        assertEquals(3, values.size());
        assertTrue(values.contains("value1"));
        assertTrue(values.contains("value2"));
        assertTrue(values.contains("value3"));

        assertTrue(Maps.values(null).isEmpty());
        assertTrue(Maps.values(new HashMap<>()).isEmpty());
        assertNotNull(Maps.values(null));
    }

    @Test
    public void testNewOrderingMapNull() {
        final Map<?, ?> m = Maps.newOrderingMap(null);
        assertTrue(m instanceof HashMap);
        assertTrue(m.isEmpty());
    }

    @Test
    public void testGetByPathThroughEmptyIntermediateMap() {
        final Map<String, Object> map = new HashMap<>();
        map.put("a", new HashMap<String, Object>());
        assertNull(Maps.getByPath(map, "a.b.c"));
        assertFalse(Maps.getByPathIfExists(map, "a.b.c").isPresent());
    }

    @Test
    public void testGetOrDefaultIfAbsentEmptyMap() {
        assertEquals("d", Maps.getOrDefaultIfAbsent(new HashMap<String, String>(), "k", "d"));
    }

    @Test
    public void testGetAsTypeMissingKey() {
        final Map<String, Object> map = new HashMap<>();
        map.put("x", 1);
        assertFalse(Maps.getAs(map, "missing", Type.<Integer> of(Integer.class)).isPresent());
        assertEquals(Integer.valueOf(1), Maps.getAs(map, "x", Type.<Integer> of(Integer.class)).get());
    }

    @Test
    public void testInvertBiMapUsesBiMapResult() {
        final BiMap<String, Integer> bimap = new BiMap<>();
        bimap.put("a", 1);
        bimap.put("b", 2);
        final Map<Integer, String> inverted = Maps.invert(bimap, (x, y) -> x + y);
        assertTrue(inverted instanceof BiMap);
        assertEquals("a", inverted.get(1));
        assertEquals("b", inverted.get(2));
    }

    @Test
    public void testFlattenAndUnflattenRejectNullKeys() {
        final Map<String, Object> map = new HashMap<>();
        map.put(null, 1);
        assertThrows(IllegalArgumentException.class, () -> Maps.flatten(map));
        assertThrows(IllegalArgumentException.class, () -> Maps.unflatten(map, ".", n -> new LinkedHashMap<>()));
    }

    @Test
    public void testGetByPath_concurrentListShrinkReturnsAbsentInsteadOfThrowing() {
        final List<String> shrinkingList = new AbstractList<>() {
            private boolean shrunk = false;

            @Override
            public String get(final int index) {
                if (index == 0) {
                    return "first";
                }
                throw new IndexOutOfBoundsException("Concurrent shrink at index " + index);
            }

            @Override
            public int size() {
                if (!shrunk) {
                    shrunk = true;
                    return 2;
                }
                return 1;
            }
        };

        final Map<String, Object> map = new HashMap<>();
        map.put("items", shrinkingList);

        assertNull(Maps.getByPath(map, "items[1]"));
        assertFalse(Maps.getByPathIfExists(new HashMap<>(Map.of("items", new AbstractList<String>() {
            @Override
            public String get(final int index) {
                throw new IndexOutOfBoundsException("Shrunk");
            }

            @Override
            public int size() {
                return 2;
            }
        })), "items[1]").isPresent());
        assertEquals("first", Maps.getByPath(map, "items[0]"));
    }

    @Test
    public void testNewTargetMapAndOrderingMap_directFastPaths() {
        final WeakHashMap<String, Integer> weak = new WeakHashMap<>();
        final String strongKey = new String("weakKey");
        weak.put(strongKey, 1);
        final Map<String, Integer> filteredWeak = Maps.filter(weak, (k, v) -> v > 0);
        assertInstanceOf(WeakHashMap.class, filteredWeak);
        assertEquals(1, filteredWeak.get(strongKey));
        assertInstanceOf(WeakHashMap.class, Maps.newTargetMap(new WeakHashMap<>(), 0));

        final Hashtable<String, Integer> hashtable = new Hashtable<>();
        hashtable.put("a", 1);
        hashtable.put("b", 2);
        final Map<String, Integer> filteredTable = Maps.filterByValue(hashtable, v -> v == 2);
        assertInstanceOf(Hashtable.class, filteredTable);
        assertEquals(Map.of("b", 2), filteredTable);
        assertInstanceOf(Hashtable.class, Maps.newTargetMap(new Hashtable<>(), 0));

        assertInstanceOf(IdentityHashMap.class, Maps.newTargetMap(new IdentityHashMap<>(), 4));
        assertInstanceOf(ConcurrentHashMap.class, Maps.newTargetMap(new ConcurrentHashMap<>(), 4));
        assertInstanceOf(BiMap.class, Maps.newTargetMap(new BiMap<>(), 4));

        final HashMap<String, Integer> hashMap = new HashMap<>(Map.of("k", 10));
        final Map<Integer, String> invertedHash = Maps.invert(hashMap);
        assertEquals(HashMap.class, invertedHash.getClass());
        assertEquals("k", invertedHash.get(10));
    }

    @Test
    public void testGetAsAndGetByPathAs_primitiveBooleanAndCharFastPaths() {
        final Boolean storedBool = Boolean.TRUE;
        final Character storedChar = Character.valueOf('Z');
        final Map<String, Object> nested = new HashMap<>();
        nested.put("flag", storedBool);
        nested.put("ch", storedChar);
        nested.put("empty", "");
        nested.put("nil", null);
        final Map<String, Object> root = Map.of("cfg", nested);

        assertSame(storedBool, Maps.getAs(nested, "flag", boolean.class).get());
        assertSame(storedChar, Maps.getAs(nested, "ch", char.class).get());
        assertSame(storedBool, Maps.getAs(nested, "flag", Type.of(boolean.class)).get());
        assertSame(storedChar, Maps.getAs(nested, "ch", Type.of(char.class)).get());
        assertSame(storedBool, Maps.getAsOrDefaultIfAbsent(nested, "flag", Boolean.FALSE, boolean.class));
        assertSame(storedChar, Maps.getAsOrDefaultIfAbsent(nested, "ch", 'A', char.class));
        assertSame(storedBool, Maps.getByPathAs(root, "cfg.flag", boolean.class).get());
        assertSame(storedChar, Maps.getByPathAs(root, "cfg.ch", char.class).get());
        assertSame(storedBool, Maps.getByPathAsOrDefaultIfAbsent(root, "cfg.flag", Boolean.FALSE, boolean.class));
        assertSame(storedChar, Maps.getByPathAsOrDefaultIfAbsent(root, "cfg.ch", 'A', char.class));

        assertEquals(Boolean.FALSE, Maps.getAs(nested, "empty", boolean.class).get());
        assertEquals(Character.valueOf('\0'), Maps.getAs(nested, "empty", char.class).get());
        assertFalse(Maps.getAs(nested, "nil", boolean.class).isPresent());
        assertFalse(Maps.getAs(nested, "nil", Type.of(char.class)).isPresent());
        assertEquals(Boolean.TRUE, Maps.getAsOrDefaultIfAbsent(nested, "nil", Boolean.TRUE, boolean.class));
        assertEquals(Character.valueOf('X'), Maps.getByPathAsOrDefaultIfAbsent(root, "cfg.nil", 'X', char.class));
    }

    @Test
    public void testZipWithMerger_nullValueThrowsNpe() {
        assertThrows(NullPointerException.class, () -> Maps.zip(Arrays.asList("a", "b"), Arrays.asList(1, null), Integer::sum, LinkedHashMap::new));
    }

    @Test
    public void testRemoveEntriesAndRemoveKeys_liveViewsAndArrayValues() {
        final Map<String, int[]> arrayMap = new LinkedHashMap<>();
        arrayMap.put("a", new int[] { 1, 2 });
        arrayMap.put("b", new int[] { 3, 4 });
        arrayMap.put("c", null);

        final Map<String, int[]> toRemove = new LinkedHashMap<>();
        toRemove.put("a", new int[] { 1, 2 });
        toRemove.put("b", new int[] { 3, 5 });
        toRemove.put("c", null);

        assertTrue(Maps.removeEntries(arrayMap, toRemove));
        assertEquals(1, arrayMap.size());
        assertTrue(arrayMap.containsKey("b"));

        assertTrue(Maps.removeEntries(arrayMap, arrayMap));
        assertTrue(arrayMap.isEmpty());

        final Map<String, Integer> map = new LinkedHashMap<>(Map.of("x", 1, "y", 2));
        assertTrue(Maps.removeKeys(map, map.keySet()));
        assertTrue(map.isEmpty());
    }

    @Test
    public void testTranspose_allEmptyOrNullCollectionsReturnsMutableEmptyList() {
        final Map<String, List<Integer>> map = new LinkedHashMap<>();
        map.put("a", Collections.emptyList());
        map.put("b", null);

        final List<Map<String, Integer>> transposed = Maps.transpose(map);
        assertTrue(transposed.isEmpty());
        transposed.add(new HashMap<>());
        assertEquals(1, transposed.size());
    }

    @Test
    public void testUnflatten_rejectsCollidingLeafKeysSymmetrically() {
        final Map<String, Object> nestedLeafCollision = new LinkedHashMap<>();
        nestedLeafCollision.put("a.b", "v1");
        nestedLeafCollision.put("a.B", "v2");
        assertThrows(IllegalArgumentException.class, () -> Maps.unflatten(nestedLeafCollision, ".", n -> new TreeMap<>(String.CASE_INSENSITIVE_ORDER)));

        final Map<String, Object> topLevelLeafCollision = new LinkedHashMap<>();
        topLevelLeafCollision.put("a", "v1");
        topLevelLeafCollision.put("A", "v2");
        assertThrows(IllegalArgumentException.class, () -> Maps.unflatten(topLevelLeafCollision, ".", n -> new TreeMap<>(String.CASE_INSENSITIVE_ORDER)));

        final Map<String, Object> mapLeafFirst = new LinkedHashMap<>();
        mapLeafFirst.put("a", Map.of("x", 1));
        mapLeafFirst.put("A", "Bob");
        assertThrows(IllegalArgumentException.class, () -> Maps.unflatten(mapLeafFirst, ".", n -> new TreeMap<>(String.CASE_INSENSITIVE_ORDER)));

        final Map<String, Object> scalarLeafFirst = new LinkedHashMap<>();
        scalarLeafFirst.put("A", "Bob");
        scalarLeafFirst.put("a", Map.of("x", 1));
        assertThrows(IllegalArgumentException.class, () -> Maps.unflatten(scalarLeafFirst, ".", n -> new TreeMap<>(String.CASE_INSENSITIVE_ORDER)));

        final Map<String, Object> identityFlat = new IdentityHashMap<>();
        identityFlat.put(new String("user.name"), "Alice");
        identityFlat.put(new String("user.name"), "Bob");
        assertThrows(IllegalArgumentException.class, () -> Maps.unflatten(identityFlat, ".", LinkedHashMap::new));

        final Map<String, Object> customDelim = new LinkedHashMap<>();
        customDelim.put("db_host", "localhost");
        customDelim.put("port", 5432);
        final Map<String, Object> unflattened = Maps.unflatten(customDelim, "_", LinkedHashMap::new);
        assertEquals(Map.of("db", Map.of("host", "localhost"), "port", 5432), unflattened);
    }

    @Test
    public void testReplaceKeys_unclearableMapFindsCertainSameReferenceDuplicateAfterEqualsOnlyPair() {
        final String shared = "same";
        final IdentityHashMap<String, Integer> backing1 = new IdentityHashMap<>();
        final String kA = "a";
        final String kB = "b";
        final String kC = "c";
        backing1.put(kA, 1);
        backing1.put(kB, 2);
        backing1.put(kC, 3);
        final Map<String, Integer> unmod1 = Collections.unmodifiableMap(backing1);

        // Even if kB produces a distinct new String("same") that collides under equals, kA and kC produce the exact same reference `shared`.
        final IllegalStateException ex1 = assertThrows(IllegalStateException.class, () -> Maps.replaceKeys(unmod1, k -> k == kB ? new String("same") : shared));
        assertInstanceOf(UnsupportedOperationException.class, ex1.getCause());
        assertTrue(ex1.getMessage().contains("'a'") && ex1.getMessage().contains("'c'"), ex1.getMessage());

        // Distinct equals-only key first, followed by two keys converting to the same reference `shared`.
        final Map<String, Integer> orderedUnmod = Collections.unmodifiableMap(ordered("a", "b", "c"));
        final IllegalStateException ex2 = assertThrows(IllegalStateException.class,
                () -> Maps.replaceKeys(orderedUnmod, k -> "a".equals(k) ? new String("same") : shared));
        assertEquals("Duplicate new key: same - produced by both 'b' and 'c'", ex2.getMessage());
        assertInstanceOf(UnsupportedOperationException.class, ex2.getCause());

        // Multiple nulls after an equals-only pair are also a certain duplicate.
        final Map<String, Integer> orderedUnmod4 = Collections.unmodifiableMap(ordered("a", "b", "c", "d"));
        final IllegalStateException exNull = assertThrows(IllegalStateException.class,
                () -> Maps.replaceKeys(orderedUnmod4, k -> "a".equals(k) || "b".equals(k) ? new String("eq") : null));
        assertEquals("Duplicate new key: null - produced by both 'c' and 'd'", exNull.getMessage());
        assertInstanceOf(UnsupportedOperationException.class, exNull.getCause());
    }

    @Test
    public void testReplaceKeysWithMerger_biMapHandlesTransientMergedValueCollisionAndRestoresOnFinalCollision() {
        // Intermediate merge of a1(4) + a2(6) = 10 transiently equals c1(10) before c1(10) + c2(20) merges to 30.
        final BiMap<String, Integer> biMap = new BiMap<>(LinkedHashMap::new, LinkedHashMap::new);
        biMap.put("c1", 10);
        biMap.put("a1", 4);
        biMap.put("a2", 6);
        biMap.put("c2", 20);

        Maps.replaceKeys(biMap, k -> k.substring(0, 1), Integer::sum);

        assertEquals(2, biMap.size());
        assertEquals(Integer.valueOf(30), biMap.get("c"));
        assertEquals(Integer.valueOf(10), biMap.get("a"));
        assertEquals("c", biMap.getByValue(30));
        assertEquals("a", biMap.getByValue(10));
        assertEquals(Map.of(30, "c", 10, "a"), biMap.inverse());

        // Genuine final value collision restores original BiMap and its inverse view.
        final BiMap<String, Integer> colliding = new BiMap<>(LinkedHashMap::new, LinkedHashMap::new);
        colliding.put("a1", 4);
        colliding.put("a2", 6);
        colliding.put("b1", 10);

        assertThrows(IllegalArgumentException.class, () -> Maps.replaceKeys(colliding, k -> k.substring(0, 1), Integer::sum));
        assertEquals(Map.of("a1", 4, "a2", 6, "b1", 10), colliding);
        assertEquals(Map.of(4, "a1", 6, "a2", 10, "b1"), colliding.inverse());

        // Null converted key on BiMap is rejected without mutating BiMap or calling mergeFunction.
        final AtomicInteger mergeCalls = new AtomicInteger();
        assertThrows(IllegalArgumentException.class, () -> Maps.replaceKeys(colliding, k -> null, (v1, v2) -> {
            mergeCalls.incrementAndGet();
            return v1 + v2;
        }));
        assertEquals(0, mergeCalls.get());
        assertEquals(Map.of("a1", 4, "a2", 6, "b1", 10), colliding);
    }

    // A key pre-populated by mapSupplier is a leaf-key collision too: r141 silently overwrote it with the input value.
    @Test
    public void testUnflatten_rejectsLeafKeyPrePopulatedByMapSupplier() {
        final java.util.function.IntFunction<Map<String, Object>> preFilled = n -> {
            final Map<String, Object> m = new LinkedHashMap<>();
            m.put("a", "pre");
            return m;
        };

        final Map<String, Object> topLevel = new LinkedHashMap<>();
        topLevel.put("a", 1);
        assertThrows(IllegalArgumentException.class, () -> Maps.unflatten(topLevel, ".", preFilled));
        assertThrows(IllegalArgumentException.class, () -> Maps.unflatten(topLevel, preFilled));

        final Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("x.a", 1);
        assertThrows(IllegalArgumentException.class, () -> Maps.unflatten(nested, ".", preFilled));

        // keys that do not collide with the pre-populated entry still unflatten next to it
        final Map<String, Object> noCollision = new LinkedHashMap<>();
        noCollision.put("b", 1);
        assertEquals(Map.of("a", "pre", "b", 1), Maps.unflatten(noCollision, ".", preFilled));
    }

    @Test
    public void testUnflatten_caseInsensitiveTargetMap_rejectsTopLevelLeafCollision() {
        final Map<String, Object> flat = new LinkedHashMap<>();
        flat.put("a", 1);
        flat.put("A", 2);
        // r141 returned {a=2}
        assertThrows(IllegalArgumentException.class, () -> Maps.unflatten(flat, n -> new TreeMap<>(String.CASE_INSENSITIVE_ORDER)));
    }

    @Test
    public void testWave9Regression_nullToStringGetAsStringCustomBiMapAndSubMapReplaceKeys() {
        final Object nullStringObj = new Object() {
            @Override
            public String toString() {
                return null;
            }
        };
        final Map<String, Object> m = new HashMap<>();
        m.put("k", nullStringObj);
        assertTrue(Maps.getAsString(m, "k").isEmpty());
        assertEquals("fallback", Maps.getAsStringOrDefaultIfAbsent(m, "k", "fallback"));
        assertTrue(Maps.getByPathAsString(m, "k").isEmpty());
        assertEquals("fallback", Maps.getByPathAsStringOrDefaultIfAbsent(m, "k", "fallback"));

        // BiMap backed by case-insensitive TreeMap keeps comparator semantics through filter().
        final BiMap<String, Integer> ciBiMap = new BiMap<>(() -> new TreeMap<>(String.CASE_INSENSITIVE_ORDER), HashMap::new);
        ciBiMap.put("Alpha", 1);
        ciBiMap.put("Beta", 2);
        final Map<String, Integer> filtered = Maps.filter(ciBiMap, (k, v) -> v == 1);
        assertEquals(1, filtered.get("alpha"));

        // replaceKeys on a bounded subMap must roll back rather than losing entries when a new key is out of range.
        final TreeMap<String, Integer> backing = new TreeMap<>();
        backing.put("b", 1);
        backing.put("c", 2);
        final java.util.NavigableMap<String, Integer> sub = backing.subMap("b", true, "d", false);
        assertThrows(IllegalArgumentException.class, () -> Maps.replaceKeys(sub, k -> "b".equals(k) ? "c" : "z"));
        assertEquals(Map.of("b", 1, "c", 2), sub);

        // Maps.difference with a BiMap template yields a LinkedHashMap (allowing duplicate Pair diff values)
        final BiMap<String, Integer> biLeft = new BiMap<>(LinkedHashMap::new, TreeMap::new);
        biLeft.put("k1", 10);
        biLeft.put("k2", 20);
        final Map<String, Integer> rightDupDiff = N.asMap("k1", 99, "k2", 99);
        final Map<String, Pair<Integer, com.landawn.abacus.util.u.Nullable<Integer>>> biDiff = Maps.difference(biLeft, rightDupDiff);
        assertEquals(LinkedHashMap.class, biDiff.getClass());
        assertEquals(2, biDiff.size());

        // getAsBoolean / getAsBooleanOrDefaultIfAbsent when non-null value converts to null via registered converter
        final Object proxyToken = java.lang.reflect.Proxy.newProxyInstance(new ClassLoader(MapsTest.class.getClassLoader()) {
        }, new Class<?>[] { Runnable.class }, (p, meth, a) -> null);
        @SuppressWarnings("unchecked")
        final Class<Object> proxyClass = (Class<Object>) proxyToken.getClass();
        N.registerConverter(proxyClass, (x, targetType) -> null);
        final Map<String, Object> nullConvBoolMap = Map.of("flag", proxyToken);
        assertFalse(Maps.getAsBoolean(nullConvBoolMap, "flag").isPresent());
        assertTrue(Maps.getAsBooleanOrDefaultIfAbsent(nullConvBoolMap, "flag", true));
        assertFalse(Maps.getAsBooleanOrDefaultIfAbsent(nullConvBoolMap, "flag", false));
    }

    @Test
    public void testGetAsCharNullToStringReplaceKeysBiMapNullCheckRemoveKeysUnmodifiableAndPutIfAbsentSubtypeSupplier() {
        final Object nullToStringObj = new Object() {
            @Override
            public String toString() {
                return null;
            }
        };
        final Map<String, Object> charMap = Map.of("nullStr", nullToStringObj, "emptyStr", "");
        assertFalse(Maps.getAsChar(charMap, "nullStr").isPresent());
        assertEquals('Z', Maps.getAsCharOrDefaultIfAbsent(charMap, "nullStr", 'Z'));
        assertEquals('\0', Maps.getAsChar(charMap, "emptyStr").orElse('Z'));

        final BiMap<String, Integer> treeBiMap = new BiMap<>(java.util.TreeMap::new, HashMap::new);
        treeBiMap.put("a", 1);
        treeBiMap.put("b", 2);
        assertThrows(IllegalArgumentException.class, () -> Maps.replaceKeys(treeBiMap, k -> null));
        assertThrows(IllegalArgumentException.class, () -> Maps.replaceKeys(treeBiMap, k -> null, Integer::sum));
        assertEquals(Map.of("a", 1, "b", 2), treeBiMap);

        assertFalse(Maps.removeKeys(Map.of("a", 1), List.of("missing1", "missing2")));
        assertThrows(UnsupportedOperationException.class, () -> Maps.removeKeys(Map.of("a", 1), List.of("a")));

        final Map<String, List<String>> subSupMap = new HashMap<>();
        final java.util.function.Supplier<java.util.ArrayList<String>> subSupplier = java.util.ArrayList::new;
        assertNull(Maps.putIfAbsent(subSupMap, "k", subSupplier));
        assertEquals(List.of(), subSupMap.get("k"));
    }
}
