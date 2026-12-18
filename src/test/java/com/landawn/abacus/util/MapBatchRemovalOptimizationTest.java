package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

class MapBatchRemovalOptimizationTest extends TestBase {
    @Test
    void disjointMapsRetainDeepEqualityNullHandlingAndAccessOrder() {
        final Map<String, Object> target = new LinkedHashMap<>(8, 0.75f, true);
        target.put("array", new int[] { 1, 2 });
        target.put("null", null);
        target.put("mismatch", 1);
        target.put("untouched", 2);
        final Map<String, Object> candidates = new LinkedHashMap<>();
        candidates.put("array", new int[] { 1, 2 });
        candidates.put("absent", null);
        candidates.put("mismatch", 3);
        candidates.put("null", null);

        assertTrue(Maps.removeEntries(target, candidates));
        assertEquals(List.of("untouched", "mismatch"), new ArrayList<>(target.keySet()));
        assertFalse(Maps.removeEntries(target, candidates));
        assertEquals(4, candidates.size());
    }

    @Test
    void independentBatchesRespectIdentityAndStillProcessKeysAfterAHit() {
        final Map<String, Integer> target = new IdentityHashMap<>();
        final String original = new String("key");
        final String duplicate = new String("key");
        target.put(original, null);
        target.put(duplicate, 1);
        target.put(null, 2);

        assertFalse(Maps.removeEntries(target, Map.of(new String("key"), 1)));
        assertFalse(Maps.removeKeys(target, List.of(new String("key"))));
        assertTrue(Maps.removeKeys(target, Arrays.asList(original, null, original)));
        assertEquals(1, target.size());
        assertEquals(1, target.get(duplicate));
    }

    @Test
    void immutableListSlicesRespectTheirBoundsAndNullableValues() {
        final Map<String, Integer> target = new HashMap<>();
        target.put("before", 1);
        target.put("first", null);
        target.put("second", 3);
        target.put("after", 4);
        final List<String> keys = List.of("before", "missing", "first", "first", "second", "after").subList(1, 5);

        assertTrue(Maps.removeKeys(target, keys));
        assertEquals(Map.of("before", 1, "after", 4), target);
        assertFalse(Maps.removeKeys(target, keys));
    }

    @Test
    void keyCallbacksCannotReplaceTheRemainderOfAListBatch() {
        for (final List<Object> keys : List.of(new ArrayList<>(Arrays.<Object> asList("first", null, "next")), Arrays.<Object> asList("first", null, "next"))) {
            final Object key = new Object() {
                @Override
                public int hashCode() {
                    keys.set(2, "other");
                    return 13;
                }
            };
            final Map<Object, Integer> target = new HashMap<>();
            target.put("first", 1);
            target.put(key, 2);
            target.put("next", 3);
            target.put("other", 4);
            keys.set(1, key);
            keys.set(2, "next");

            assertTrue(Maps.removeKeys(target, keys));
            assertEquals("other", keys.get(2));
            assertEquals(Map.of("other", 4), target);
        }
    }

    @Test
    void entryKeyCallbacksCannotInvalidateTheCandidateIterator() {
        final Map<Object, Integer> candidates = new LinkedHashMap<>();
        final Object key = new Object() {
            @Override
            public int hashCode() {
                candidates.remove("next");
                return 13;
            }
        };
        final Map<Object, Integer> target = new HashMap<>();
        target.put(key, 1);
        target.put("next", 2);
        candidates.put(key, 1);
        candidates.put("next", 2);

        assertTrue(Maps.removeEntries(target, candidates));
        assertEquals(1, candidates.size());
        assertTrue(target.isEmpty());
    }

    @Test
    void valueCallbacksCannotReplaceTheRemainderOfAnEntryBatch() {
        final Map<String, Object> candidates = new LinkedHashMap<>();
        final Object current = new Object() {
            @Override
            public boolean equals(final Object other) {
                candidates.put("next", 10);
                return other != null && other.getClass() == getClass();
            }

            @Override
            public int hashCode() {
                return 13;
            }
        };
        final Map<String, Object> target = new LinkedHashMap<>();
        target.put("first", 1);
        target.put("lookup", current);
        target.put("next", 3);
        candidates.put("first", 1);
        candidates.put("lookup", 7);
        candidates.put("next", 3);

        assertTrue(Maps.removeEntries(target, candidates));
        assertEquals(10, candidates.get("next"));
        assertEquals(List.of("lookup"), new ArrayList<>(target.keySet()));
    }

    @Test
    void nestedMapComparisonMayReorderTheCandidateMap() {
        final Map<String, Object> candidates = new LinkedHashMap<>(8, 0.75f, true);
        candidates.put("nested", candidates);
        candidates.put("other", 2);
        final Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("nested", 1);
        nested.put("other", 2);
        final Map<String, Object> target = new LinkedHashMap<>();
        target.put("nested", nested);
        target.put("other", 2);

        // Comparing the two inner maps accesses the first mapping of the access-ordered candidates.
        assertTrue(Maps.removeEntries(target, candidates));
        assertEquals(Map.of("nested", nested), target);
        assertEquals(List.of("other", "nested"), new ArrayList<>(candidates.keySet()));
    }

    @Test
    void liveReversedViewsAreSnapshottedBeforeRemoval() {
        final LinkedHashMap<Integer, Integer> target = new LinkedHashMap<>(8, 0.75f, true);
        target.put(1, 2);
        target.put(2, 3);
        target.put(3, 1);
        assertTrue(Maps.removeKeys(target, target.reversed().values()));
        assertTrue(target.isEmpty());

        target.put(1, 2);
        target.put(2, null);
        target.put(3, 1);
        assertTrue(Maps.removeEntries(target, Collections.unmodifiableMap(target.reversed())));
        assertTrue(target.isEmpty());
    }
}
