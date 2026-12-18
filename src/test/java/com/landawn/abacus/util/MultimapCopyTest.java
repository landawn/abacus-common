package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

public class MultimapCopyTest extends MultimapTestSupport {

    @Test
    public void compactListCopiesCheckCapacityBeforeMaterializing() {
        final List<Integer> repeated = Collections.nCopies(Integer.MAX_VALUE, 7);
        final Map<String, List<Integer>> map = new LinkedHashMap<>();
        map.put("large", repeated);
        final ListMultimap<String, Integer> wrapped = ListMultimap.wrap(map);

        assertThrows(ArithmeticException.class, wrapped::copy);
        assertThrows(ArithmeticException.class, wrapped::toMap);
        assertThrows(ArithmeticException.class, () -> wrapped.toMap(HashMap::new));
        assertThrows(ArithmeticException.class, () -> ListMultimap.wrap(map, ArrayList::new).copy());
        assertThrows(ArithmeticException.class, () -> ListMultimap.wrap(map, java.util.LinkedList::new).copy());

        // The immutable snapshot can retain this compact representation.
        assertEquals(Integer.MAX_VALUE, wrapped.toImmutableMap().get("large").size());
        assertEquals(7, wrapped.toImmutableMap().get("large").getLast());
        assertSame(repeated, map.get("large"));
    }

    @Test
    public void compactInputsGuardArrayExpansionAndPreserveLiveLists() {
        final List<Integer> repeated = Collections.nCopies(Integer.MAX_VALUE, 7);
        final ListMultimap<String, Integer> lists = ListMultimap.of("old", 1);
        final List<Integer> live = lists.get("old");
        assertThrows(ArithmeticException.class, () -> lists.putValues("old", repeated));
        assertThrows(ArithmeticException.class, () -> lists.putValuesIfKeyAbsent("new", repeated));
        assertThrows(ArithmeticException.class, () -> lists.computeIfAbsent("new", k -> repeated));
        final IllegalStateException failure = assertThrows(IllegalStateException.class, () -> lists.replaceValues("old", repeated));
        assertTrue(failure.getCause() instanceof ArithmeticException);
        assertSame(live, lists.get("old"));
        assertEquals(List.of(1), live);
        assertFalse(lists.containsKey("new"));

        final Multiset<Integer> counts = Multiset.of(2);
        counts.add(1, Integer.MAX_VALUE);
        assertThrows(ArithmeticException.class, () -> lists.putValues("old", counts));
        assertEquals(List.of(1), live);

        final SetMultimap<String, Integer> sets = N.newSetMultimap();
        assertTrue(sets.putValues("many", counts));
        assertTrue(sets.putValues("many", repeated));
        assertEquals(Set.of(1, 2, 7), sets.get("many"));
    }

    @Test
    public void compactValuesKeepOrderAndMutationIndependence() {
        final Multiset<String> counts = N.newMultiset(LinkedHashMap::new);
        counts.add("a", 128);
        counts.add(null, 40);
        counts.add("b", 1);
        final ListMultimap<String, String> lists = ListMultimap.of("a", "start");
        assertTrue(lists.putValues("a", counts));
        assertTrue(lists.putValues("a", Collections.nCopies(15, null)));
        final List<String> expected = new ArrayList<>();
        expected.add("start");
        expected.addAll(counts);
        expected.addAll(Collections.nCopies(15, null));
        assertEquals(expected, lists.get("a"));

        final Map<String, List<String>> map = new LinkedHashMap<>();
        map.put("copies", Collections.nCopies(4, "x"));
        final ListMultimap<String, String> original = ListMultimap.wrap(map);
        final ListMultimap<String, String> copy = original.copy();
        copy.get("copies").set(2, "y");
        assertEquals(List.of("x", "x", "y", "x"), copy.get("copies"));
        assertEquals(Collections.nCopies(4, "x"), original.get("copies"));
    }

    @Test
    public void lateSetSupplierCannotReuseEarlierOrLaterCollections() {
        final Map<String, Set<Integer>> source = new LinkedHashMap<>();
        source.put("first", new LinkedHashSet<>(Set.of(1)));
        source.put("custom", Collections.singleton(2));
        source.put("last", new java.util.TreeSet<>(Set.of(3)));
        final Map<String, Set<Integer>> destination = new LinkedHashMap<>();
        final SetMultimap<String, Integer> aliased = SetMultimap.wrap(source, () -> destination.get("first"));
        source.get("first").clear();
        source.get("last").clear();
        assertThrows(IllegalArgumentException.class, () -> aliased.toMap(n -> destination));
        assertTrue(destination.get("first").isEmpty());

        source.get("first").add(1);
        source.get("last").add(3);
        final SetMultimap<String, Integer> returnsSource = SetMultimap.wrap(source, () -> source.get("last"));
        source.get("last").clear();
        assertThrows(IllegalArgumentException.class, returnsSource::copy);
        assertTrue(source.get("last").isEmpty());
    }

    @Test
    public void initialMapConversionsRejectHiddenKeyCollisions() {
        // The wrapper hides the key comparison rule. An ordinary map would lose one
        // of these keys before any subsequent map is merged.
        final String first = new String("key");
        final String second = new String("key");
        final Map<String, Integer> identity = new java.util.IdentityHashMap<>();
        identity.put(first, 1);
        identity.put(second, 1);
        final Map<String, Integer> hidden = Collections.unmodifiableMap(identity);

        assertThrows(IllegalArgumentException.class, () -> ListMultimap.fromMap(hidden));
        assertThrows(IllegalArgumentException.class, () -> SetMultimap.fromMap(hidden));
        assertThrows(IllegalArgumentException.class, () -> ListMultimap.merge(null, hidden, Map.of("b", 2)));
        assertThrows(IllegalArgumentException.class, () -> SetMultimap.merge(Arrays.asList(null, hidden, Map.of("b", 2))));
        assertEquals(2, identity.size());

        final ListMultimap<String, Integer> lists = ListMultimap.fromMap(identity);
        final SetMultimap<String, Integer> sets = SetMultimap.fromMap(identity);
        assertEquals(2, lists.keyCount());
        assertEquals(2, sets.keyCount());
        lists.get(first).add(2);
        sets.get(second).add(3);
        assertEquals(List.of(1), lists.get(second));
        assertEquals(Set.of(1), sets.get(first));
    }

    @Test
    public void laterMapsMergeUsingTheFirstMapsKeyPolicy() {
        final Map<String, Integer> sorted = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        sorted.put("first", null);
        final Map<String, Integer> more = new LinkedHashMap<>();
        more.put("FIRST", 2);
        more.put("First", 2);
        more.put("SECOND", 3);
        final ListMultimap<String, Integer> lists = ListMultimap.merge(sorted, more);
        final SetMultimap<String, Integer> sets = SetMultimap.merge(Arrays.asList(null, sorted, null, more));
        assertEquals(List.of("first", "SECOND"), new ArrayList<>(lists.keySet()));
        assertEquals(List.of("first", "SECOND"), new ArrayList<>(sets.keySet()));
        assertEquals(Arrays.asList(null, 2, 2), lists.get("fIrSt"));
        assertEquals(new LinkedHashSet<>(Arrays.asList(null, 2)), sets.get("fIrSt"));
        assertEquals(List.of(3), lists.get("second"));
        assertEquals(Set.of(3), sets.get("second"));
    }

    @Test
    public void wrappedSetFactoriesPreserveTheExpectedTypeForNewKeys() {
        final Map<String, Set<Integer>> map = new LinkedHashMap<>();
        map.put("old", new java.util.concurrent.ConcurrentSkipListSet<>(Set.of(3)));
        final SetMultimap<String, Integer> wrapped = SetMultimap.wrap(map);
        wrapped.put("new", 2);
        wrapped.put("new", 1);
        assertTrue(map.get("new") instanceof java.util.concurrent.ConcurrentSkipListSet<?>);
        assertEquals(List.of(1, 2), new ArrayList<>(wrapped.get("new")));
        final SetMultimap<String, Integer> copy = wrapped.copy();
        copy.get("new").clear();
        assertEquals(Set.of(1, 2), wrapped.get("new"));
        copy.put("later", 9);
        assertTrue(copy.get("later") instanceof java.util.concurrent.ConcurrentSkipListSet<?>);
    }

    @Test
    public void hiddenKeyRulesCannotMergeCopiedEntriesIntoAPrefilledMap() {
        final ListMultimap<String, Integer> lists = ListMultimap.of("a", 1, "A", 2);
        final SetMultimap<String, Integer> sets = SetMultimap.of("a", 1, "A", 2);
        final Map<String, List<Integer>> target = Collections.synchronizedMap(new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER));
        target.put("unrelated", List.of(9));

        assertThrows(IllegalArgumentException.class, () -> lists.toMap(size -> target));

        // Both source keys already appear present under the destination's hidden key rules.
        final Map<String, ImmutableList<Integer>> listTarget = Collections.synchronizedMap(new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER));
        listTarget.put("a", ImmutableList.empty());
        listTarget.put("other", ImmutableList.of(3));
        lists.get("a").clear();
        lists.get("A").clear();
        assertThrows(IllegalArgumentException.class, () -> lists.toImmutableMap(size -> listTarget));

        final Map<String, ImmutableSet<Integer>> setTarget = Collections.synchronizedMap(new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER));
        setTarget.put("a", ImmutableSet.empty());
        setTarget.put("other", ImmutableSet.of(3));
        sets.get("a").clear();
        sets.get("A").clear();
        assertThrows(IllegalArgumentException.class, () -> sets.toImmutableMap(size -> setTarget));
    }

    @Test
    public void copiesPreserveUnrelatedPrefilledEntriesAndPermitExistingIdentityKeys() {
        final ListMultimap<String, Integer> lists = ListMultimap.of("a", 1, "b", 2);
        final Map<String, List<Integer>> limited = new LinkedHashMap<>() {
            @Override
            protected boolean removeEldestEntry(final Map.Entry<String, List<Integer>> eldest) {
                return size() > 2;
            }
        };
        limited.put("other", List.of(3));
        assertThrows(IllegalArgumentException.class, () -> lists.toMap(size -> limited));

        final String first = new String("x");
        final String second = new String("x");
        final ListMultimap<String, Integer> source = ListMultimap.wrap(new java.util.IdentityHashMap<>());
        source.put(first, 1);
        source.put(second, 2);
        source.get(first).clear();
        source.get(second).clear();
        final Map<String, ImmutableList<Integer>> target = Collections.synchronizedMap(new java.util.IdentityHashMap<>());
        target.put(first, ImmutableList.empty());
        target.put(second, ImmutableList.empty());
        assertEquals(2, source.toImmutableMap(size -> target).size());

        final Map<String, List<Integer>> mutable = Collections.synchronizedMap(new java.util.IdentityHashMap<>());
        mutable.put(first, null);
        mutable.put(second, null);
        assertEquals(2, source.toMap(size -> mutable).size());
        assertNotSame(mutable.get(first), mutable.get(second));
    }

    @Test
    public void copyRequiresADestinationThatKeepsDistinctKeys() {
        final AtomicInteger calls = new AtomicInteger();
        final Supplier<Map<String, List<Integer>>> supplier = () -> calls.getAndIncrement() == 0 ? new java.util.IdentityHashMap<>() : new HashMap<>();
        final ListMultimap<String, Integer> lists = new ListMultimap<>(supplier, ArrayList::new);
        final String first = new String("key");
        final String second = new String("key");
        lists.put(first, 1);
        lists.put(second, 2);

        assertThrows(IllegalArgumentException.class, lists::copy);
        assertThrows(IllegalArgumentException.class, () -> lists.toMap(HashMap::new));
        assertThrows(IllegalArgumentException.class, () -> lists.toImmutableMap(HashMap::new));
        assertEquals(2, lists.toMap().size());
        assertEquals(2, lists.toImmutableMap().size());
        assertEquals(List.of(1), lists.get(first));
        assertEquals(List.of(2), lists.get(second));

        final SetMultimap<String, Integer> sets = new SetMultimap<>();
        sets.put("a", 1);
        sets.put("A", 2);
        assertThrows(IllegalArgumentException.class, () -> sets.toImmutableMap(size -> new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER)));
        assertEquals(2, sets.keyCount());
    }

    @Test
    public void prefilledDestinationsCannotHideKeyCollisions() {
        final ListMultimap<String, Integer> input = ListMultimap.fromMap(Map.of("a", 1, "A", 2));
        final Map<String, List<Integer>> insensitive = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        insensitive.put("other", List.of(3));
        assertThrows(IllegalArgumentException.class, () -> input.toMap(size -> insensitive));
        assertEquals(Map.of("other", List.of(3)), insensitive);

        final Map<String, List<Integer>> compatible = new LinkedHashMap<>();
        compatible.put("a", null);
        compatible.put("other", List.of(3));
        assertEquals(Map.of("a", List.of(1), "A", List.of(2), "other", List.of(3)), input.toMap(size -> compatible));

        assertThrows(IllegalArgumentException.class, () -> input.toMap(size -> new LinkedHashMap<String, List<Integer>>() {
            @Override
            protected boolean removeEldestEntry(final Map.Entry<String, List<Integer>> eldest) {
                return size() > 1;
            }
        }));
    }

    @Test
    public void biMapIdentityKeysSurviveConversionCopyAndSnapshots() {
        final String first = new String("key");
        final String second = new String("key");
        final BiMap<String, Integer> input = new BiMap<>(java.util.IdentityHashMap::new, LinkedHashMap::new);
        input.put(first, 1);
        input.put(second, 2);
        assertEquals(2, ListMultimap.fromMap(input).keyCount());
        assertEquals(2, SetMultimap.fromMap(input).keyCount());

        final BiMap<String, List<Integer>> lists = new BiMap<>(java.util.IdentityHashMap::new, LinkedHashMap::new);
        lists.put(first, List.of(1, 2));
        lists.put(second, List.of(3));
        final ListMultimap<String, Integer> wrappedLists = ListMultimap.wrap(lists);
        assertEquals(2, wrappedLists.toMap().size());
        assertEquals(2, wrappedLists.copy().keyCount());
        assertEquals(List.of(3), wrappedLists.toImmutableMap().get(second));
        assertEquals(2, wrappedLists.toMultiset().count(first));

        final BiMap<String, Set<Integer>> sets = new BiMap<>(java.util.IdentityHashMap::new, LinkedHashMap::new);
        sets.put(first, Set.of(1));
        sets.put(second, Set.of(2));
        final SetMultimap<String, Integer> wrappedSets = SetMultimap.wrap(sets);
        assertEquals(2, wrappedSets.copy().keyCount());
        assertEquals(Set.of(1), wrappedSets.toImmutableMap().get(first));
        assertEquals(2, wrappedSets.toMultiset().countOfDistinctElements());
    }

    @Test
    public void copyRejectsASupplierThatMergesRepeatedValues() {
        final AtomicInteger calls = new AtomicInteger();
        final Supplier<Collection<Integer>> values = () -> calls.getAndIncrement() == 0 ? new ArrayList<>() : new LinkedHashSet<>();
        final Multimap<String, Integer, Collection<Integer>> map = N.newMultimap(LinkedHashMap::new, values);
        map.putValues("a", List.of(1, 2, 1));

        assertThrows(IllegalArgumentException.class, map::copy);
        assertThrows(IllegalArgumentException.class, map::toMap);
        assertThrows(IllegalArgumentException.class, () -> map.toMap(LinkedHashMap::new));
        assertEquals(List.of(1, 2, 1), map.get("a"));
    }

    @Test
    public void immutableListSnapshotRejectsTheLiveBackingMap() {
        final Map<String, ImmutableList<Integer>> source = new LinkedHashMap<>();
        source.put("a", ImmutableList.of(1, 2));
        final ListMultimap<String, Integer> map = ListMultimap.wrap(source, ImmutableList::empty);

        assertThrows(IllegalArgumentException.class, () -> map.toImmutableMap(size -> source));
        final Map<String, ImmutableList<Integer>> destination = new LinkedHashMap<>();
        destination.put("other", ImmutableList.of(3));
        final ImmutableMap<String, ImmutableList<Integer>> snapshot = map.toImmutableMap(size -> destination);
        source.clear();
        assertEquals(Map.of("a", List.of(1, 2), "other", List.of(3)), snapshot);
    }

    @Test
    public void immutableSetSnapshotRejectsTheLiveBackingMap() {
        final Map<String, ImmutableSet<Integer>> source = new LinkedHashMap<>();
        source.put("a", ImmutableSet.of(1, 2));
        final SetMultimap<String, Integer> map = SetMultimap.wrap(source, ImmutableSet::empty);

        assertThrows(IllegalArgumentException.class, () -> map.toImmutableMap(size -> source));
        final Map<String, ImmutableSet<Integer>> destination = new LinkedHashMap<>();
        destination.put("other", ImmutableSet.of(3));
        final ImmutableMap<String, ImmutableSet<Integer>> snapshot = map.toImmutableMap(size -> destination);
        source.clear();
        assertEquals(Map.of("a", Set.of(1, 2), "other", Set.of(3)), snapshot);
    }

    @Test
    public void testC355_baseCopy_nonEmptySupplierResult_IAE() {
        final AtomicInteger calls = new AtomicInteger();
        final Supplier<List<Integer>> supplier = () -> calls.incrementAndGet() == 1 ? new ArrayList<>() : new ArrayList<>(List.of(99));
        final Multimap<String, Integer, List<Integer>> mm = CommonUtil.newMultimap(LinkedHashMap::new, supplier);
        mm.put("a", 1);

        final IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, mm::copy);
        assertTrue(ex.getMessage().contains("non-empty"), ex.getMessage());
        assertEquals(List.of(1), mm.get("a"));
    }

    // copy

    @Test
    public void testCopy() {
        Multimap<String, Integer, List<Integer>> mm = getTestMultimap();
        mm.put("a", 1);
        mm.putValues("b", Arrays.asList(2, 3));

        Multimap<String, Integer, List<Integer>> copy = mm.copy();
        assertNotSame(mm, copy);
        assertEquals(mm, copy);

        assertNotSame(mm.get("a"), copy.get("a"));
        assertEquals(mm.get("a"), copy.get("a"));

        copy.put("a", 100);
        assertTrue(mm.get("a").contains(1));
        assertFalse(mm.get("a").contains(100));
    }

    @Test
    public void testCopy_EmptyMultimap() {
        Multimap<String, Integer, List<Integer>> copy = listMultimap.copy();
        assertNotNull(copy);
        assertTrue(copy.isEmpty());
    }

    @Test
    public void testCopy_Independence() {
        listMultimap.put("key1", 10);
        Multimap<String, Integer, List<Integer>> copy = listMultimap.copy();

        listMultimap.put("key1", 20);
        listMultimap.put("key2", 30);

        assertEquals(1, copy.get("key1").size());
        assertNull(copy.get("key2"));
    }

    @Test
    public void testCopy_ListMultimapSpecific() {
        listMultimap.put("a", 1);
        ListMultimap<String, Integer> copy = listMultimap.copy();
        assertNotSame(listMultimap, copy);
        assertEquals(listMultimap, copy);
        assertTrue(copy instanceof ListMultimap);
        assertEquals(Arrays.asList(1), copy.get("a"));

        assertNotSame(listMultimap.get("a"), copy.get("a"));
        assertEquals(listMultimap.get("a"), copy.get("a"));

        copy.get("a").add(2);
        assertEquals(Arrays.asList(1), listMultimap.get("a"));
    }

    // G053-02: pre-sized identity index in copyEntriesInto - copy/toMap of many keys incl. an emptied key
    @Test
    public void testCopy_manyKeysWithEmptiedKey() {
        final ListMultimap<Integer, Integer> mm = CommonUtil.newListMultimap();

        for (int i = 0; i < 1000; i++) {
            mm.put(i, i);
            mm.put(i, -i);
        }

        mm.get(7).clear();

        final ListMultimap<Integer, Integer> copy = mm.copy();
        assertEquals(mm, copy);
        assertEquals(1000, copy.keyCount());
        assertTrue(copy.get(7).isEmpty());

        for (int i = 0; i < 1000; i++) {
            assertTrue(copy.get(i) != mm.get(i));
        }

        final Map<Integer, List<Integer>> map = mm.toMap();
        assertEquals(1000, map.size());
        assertEquals(Arrays.asList(3, -3), map.get(3));
        assertTrue(map.get(3) != mm.get(3));
        assertTrue(CommonUtil.<Integer, Integer> newListMultimap().copy().isEmpty());
    }

    @Test
    public void testCopy_SetMultimap() {
        setMultimap.put("a", 1);
        setMultimap.put("a", 2);
        setMultimap.put("b", 3);

        Multimap copy = setMultimap.copy();
        assertEquals(setMultimap.totalValueCount(), copy.totalValueCount());
        assertEquals(setMultimap.keyCount(), copy.keyCount());
        // Modifications to copy should not affect original
        copy.put("c", 99);
        assertFalse(setMultimap.containsKey("c"));
    }

    @Test
    public void testCopy_SetMultimapSpecific() {
        setMultimap.put("a", 1);
        setMultimap.put("a", 1);
        SetMultimap<String, Integer> copy = setMultimap.copy();
        assertNotSame(setMultimap, copy);
        assertEquals(setMultimap, copy);
        assertTrue(copy instanceof SetMultimap);
        assertEquals(Collections.singleton(1), copy.get("a"));

        assertNotSame(setMultimap.get("a"), copy.get("a"));
        assertEquals(setMultimap.get("a"), copy.get("a"));

        copy.get("a").add(2);
        assertEquals(Collections.singleton(1), setMultimap.get("a"));
    }

    @Test
    public void testC355_copy_validSuppliers_emptyKey_equalsSource() {
        final ListMultimap<String, Integer> mm = listOf("a", 1, "b", 2);
        mm.get("b").clear();

        final ListMultimap<String, Integer> copy = mm.copy();
        assertEquals(mm, copy);
        assertTrue(copy.containsKey("b"));
        assertNotSame(mm.get("a"), copy.get("a"));

        assertTrue(CommonUtil.<String, Integer> newListMultimap().copy().isEmpty());
    }

    @Test
    public void testCopy_WithValues() {
        listMultimap.put("key1", 10);
        listMultimap.put("key1", 20);
        listMultimap.put("key2", 30);

        Multimap<String, Integer, List<Integer>> copy = listMultimap.copy();
        assertEquals(2, copy.keySet().size());
        assertEquals(2, copy.get("key1").size());
        assertEquals(1, copy.get("key2").size());

        copy.put("key1", 99);
        assertEquals(2, listMultimap.get("key1").size());
        assertEquals(3, copy.get("key1").size());
    }

    @Test
    public void testC355_copy_supplierReturnsLiveSourceCollection_IAE_sourceUntouched() {
        final List<Integer> live = new ArrayList<>(List.of(1));
        final Map<String, List<Integer>> backing = new LinkedHashMap<>();
        backing.put("a", live);
        backing.put("b", new ArrayList<>(List.of(2)));
        final ListMultimap<String, Integer> mm = ListMultimap.wrap(backing, () -> live);

        assertThrows(IllegalArgumentException.class, mm::copy);
        assertEquals(List.of(1), live);
        assertEquals(List.of(2), mm.get("b"));
    }

    @Test
    public void testC355_listCopy_sharedSupplierResult_IAE() {
        final List<Integer> shared = new ArrayList<>();
        final Map<String, List<Integer>> backing = new LinkedHashMap<>();
        backing.put("a", new ArrayList<>(List.of(1)));
        backing.put("b", new ArrayList<>(List.of(2)));
        final ListMultimap<String, Integer> mm = ListMultimap.wrap(backing, () -> shared);

        assertThrows(IllegalArgumentException.class, mm::copy);
        assertThrows(IllegalArgumentException.class, mm::toMap);
        assertThrows(IllegalArgumentException.class, () -> mm.toMap(HashMap::new));
        assertEquals(List.of(1), mm.get("a"));
        assertEquals(List.of(2), mm.get("b"));
        assertEquals(List.of(1), shared, "only the first copy was filled");
    }
}
