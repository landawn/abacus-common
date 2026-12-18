package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

public class MultimapReplaceTest extends MultimapTestSupport {

    @Test
    void failedInsertionAfterASuccessfulHashProbeKeepsTheStoredReference() {
        final class Member {
            final String name;
            private int probes;

            Member(final String name) {
                this.name = name;
            }

            @Override
            public int hashCode() {
                if (++probes == 2) {
                    throw new IllegalArgumentException("insertion rejected");
                }
                return name.hashCode();
            }

            @Override
            public boolean equals(final Object other) {
                return other instanceof Member member && name.equals(member.name);
            }
        }

        for (final String replacement : List.of("new", "stored")) {
            final Member stored = new Member("stored");
            final Member lookup = new Member("stored");
            final Member candidate = new Member(replacement);
            // Only the replacement refuses insertion after its initial duplicate check.
            stored.probes = lookup.probes = 2;
            final SetMultimap<String, Member> values = N.newLinkedSetMultimap();
            values.put("key", stored);
            values.put("key", new Member("second"));

            final IllegalStateException failure = assertThrows(IllegalStateException.class, () -> values.replaceEntry("key", lookup, candidate));
            assertTrue(failure.getCause() instanceof IllegalArgumentException);
            final List<Member> actual = new ArrayList<>(values.get("key"));
            assertEquals(2, actual.size());
            assertSame(stored, actual.get(actual.indexOf(lookup)));
            if ("new".equals(replacement)) {
                assertSame(stored, actual.getFirst());
            }
        }
    }

    @Test
    public void countOverflowRestoresTheStoredRepresentativeAndItsCount() {
        final Multimap<String, String, Multiset<String>> map = N.newMultimap(LinkedHashMap::new, () -> N.newMultiset(LinkedHashMap::new));
        final String stored = new String("old");
        map.put("k", stored);
        final Multiset<String> values = map.get("k");
        values.add("full", Integer.MAX_VALUE);

        for (int expectedCount = 1; expectedCount <= 2; expectedCount++) {
            final IllegalStateException failure = assertThrows(IllegalStateException.class, () -> map.replaceEntry("k", new String("old"), "full"));
            assertTrue(failure.getCause() instanceof IllegalArgumentException);
            assertSame(values, map.get("k"));
            assertEquals(expectedCount, values.getCount(stored));
            assertEquals(Integer.MAX_VALUE, values.getCount("full"));
            assertSame(stored, values.elementSet().stream().filter("old"::equals).findFirst().orElseThrow());
            values.add(stored);
        }
    }

    @Test
    public void failedBulkReplacementReportsBothRestorationAndCleanupFailures() {
        final IllegalArgumentException refusal = new IllegalArgumentException("refused");
        final UnsupportedOperationException restore = new UnsupportedOperationException("cannot restore");
        final UnsupportedOperationException remove = new UnsupportedOperationException("cannot remove");
        final List<Integer> values = new ArrayList<>(List.of(1)) {
            @Override
            public boolean addAll(final Collection<? extends Integer> c) {
                throw c.contains(1) ? restore : refusal;
            }
        };
        final HashMap<String, List<Integer>> backing = new HashMap<>() {
            @Override
            public List<Integer> remove(final Object key) {
                throw remove;
            }
        };
        backing.put("k", values);
        final ListMultimap<String, Integer> map = ListMultimap.wrap(backing);
        final IllegalStateException failure = assertThrows(IllegalStateException.class, () -> map.replaceValues("k", List.of(2)));
        assertSame(refusal, failure.getCause());
        assertEquals(List.of(restore, remove), Arrays.asList(failure.getSuppressed()));
        assertSame(values, map.get("k"));
        assertTrue(values.isEmpty());
    }

    @Test
    public void rejectedSingleValueAndRefusedRollbackRemoveEmptyKey() {
        final LinkedHashSet<Integer> values = new LinkedHashSet<>() {
            @Override
            public boolean add(final Integer value) {
                return false;
            }
        };
        values.addLast(1);
        final java.util.Map<String, Set<Integer>> backing = new LinkedHashMap<>();
        backing.put("k", values);
        final SetMultimap<String, Integer> map = SetMultimap.wrap(backing);
        final IllegalStateException failure = assertThrows(IllegalStateException.class, () -> map.replaceEntry("k", 1, 2));
        assertEquals(1, failure.getSuppressed().length);
        assertTrue(failure.getSuppressed()[0] instanceof IllegalStateException);
        assertFalse(map.containsKey("k"));
    }

    @Test
    public void failedReplacementRestoresTheStoredMemberEvenIfTheLookupUsesDifferentSpelling() {
        for (final Supplier<Set<String>> supplier : List.<Supplier<Set<String>>> of(() -> new TreeSet<>(String.CASE_INSENSITIVE_ORDER),
                MultimapReplaceTest::caseInsensitiveSet)) {
            final SetMultimap<String, String> values = SetMultimap.wrap(new HashMap<>(), supplier);
            final String stored = new String("Red");
            values.put("key", stored);
            values.put("key", "blue");

            // Null is not accepted by the comparator, even after a successful case-insensitive removal.
            final IllegalStateException ex = assertThrows(IllegalStateException.class, () -> values.replaceEntry("key", "RED", null));
            assertTrue(ex.getCause() instanceof NullPointerException);
            assertSame(stored, new ArrayList<>(values.get("key")).get(1));

            assertThrows(IllegalStateException.class, () -> values.replaceEntriesIf(key -> true, "RED", "BLUE"));
            assertSame(stored, new ArrayList<>(values.get("key")).get(1));
        }
    }

    @Test
    public void failedHashLookupMustPreserveBothOrderAndStoredIdentity() {
        final SetMultimap<String, Object> values = N.newLinkedSetMultimap();
        final String stored = new String("old");
        values.put("key", stored);
        values.put("key", "second");

        final RuntimeException rejection = new IllegalArgumentException("unsupported hash");
        final Object invalid = new Object() {
            @Override
            public int hashCode() {
                throw rejection;
            }
        };

        assertFalse(values.replaceEntry("key", "absent", invalid));
        final IllegalStateException failure = assertThrows(IllegalStateException.class, () -> values.replaceEntry("key", new String(stored), invalid));
        assertSame(rejection, failure.getCause());
        assertEquals(List.of("old", "second"), new ArrayList<>(values.get("key")));
        assertSame(stored, values.get("key").iterator().next());
    }

    @Test
    public void replacementFailureCannotLoseValuesWhileFormattingTheKey() {
        final Object key = new Object() {
            @Override
            public String toString() {
                throw new IllegalArgumentException("key cannot be printed");
            }
        };

        final SetMultimap<Object, Integer> values = SetMultimap.wrap(new HashMap<>(), TreeSet::new);
        values.put(key, 1);
        final Set<Integer> live = values.get(key);

        final IllegalStateException single = assertThrows(IllegalStateException.class, () -> values.replaceEntry(key, 1, null));
        assertTrue(single.getCause() instanceof NullPointerException);
        assertSame(live, values.get(key));
        assertEquals(Set.of(1), live);

        final IllegalStateException many = assertThrows(IllegalStateException.class, () -> values.replaceValues(key, Arrays.asList(3, null)));
        assertTrue(many.getCause() instanceof NullPointerException);
        assertSame(live, values.get(key));
        assertEquals(Set.of(1), live);
    }

    @Test
    public void failedQueueReplacementRestoresTheOriginalReference() {
        final Multimap<String, String, java.util.ArrayDeque<String>> values = CommonUtil.newMultimap(HashMap::new, java.util.ArrayDeque::new);
        final String stored = new String("original");
        values.put("key", stored);

        assertThrows(IllegalStateException.class, () -> values.replaceEntry("key", new String(stored), null));
        assertSame(stored, values.get("key").getFirst());
    }

    @Test
    public void multisetReplacementsRetainExactCountsAndIdentityGroups() {
        final Multimap<String, String, Multiset<String>> values = CommonUtil.newMultimap(LinkedHashMap::new,
                () -> new Multiset<>(java.util.IdentityHashMap.class));
        final String first = new String("a");
        final String second = new String("a");
        values.put("original", first);
        values.put("other", "b");
        final Multiset<String> source = values.get("original");
        source.add(second, Integer.MAX_VALUE);

        assertTrue(values.replaceValuesIf(key -> true, source));
        assertSame(source, values.get("original"));
        assertEquals(1, values.get("other").getCount(first));
        assertEquals(Integer.MAX_VALUE, values.get("other").getCount(second));

        // A failure after a partial refill must restore the live collection without expanding any counts.
        final Multimap<String, String, Multiset<String>> ordinary = CommonUtil.newMultimap(HashMap::new, Multiset::new);
        ordinary.put("key", "old");
        final Multiset<String> live = ordinary.get("key");
        live.add("huge", Integer.MAX_VALUE);
        final IllegalStateException failure = assertThrows(IllegalStateException.class, () -> ordinary.replaceValues("key", source));
        assertTrue(failure.getCause() instanceof IllegalArgumentException);
        assertSame(live, ordinary.get("key"));
        assertEquals(1, live.getCount("old"));
        assertEquals(Integer.MAX_VALUE, live.getCount("huge"));
        assertEquals(2, live.countOfDistinctElements());
        ordinary.compute("key", (key, current) -> Multiset.of("new", "new"));
        assertEquals(Multiset.of("new", "new"), live);
    }

    @Test
    public void replacementRethrowsAnErrorAndSuppressesSeparateRecoveryFailures() {
        final AssertionError original = new AssertionError("add");
        final IllegalStateException rollback = new IllegalStateException("restore");
        final Set<String> rejecting = new LinkedHashSet<>() {
            private boolean failed;

            @Override
            public boolean add(final String member) {
                if (member.equals("bad")) {
                    failed = true;
                    throw original;
                }
                if (failed) {
                    throw rollback;
                }
                return super.add(member);
            }
        };
        rejecting.add("old");
        final HashMap<String, Set<String>> backing = new HashMap<>();
        backing.put("a", rejecting);
        final SetMultimap<String, String> values = SetMultimap.wrap(backing);

        assertSame(original, assertThrows(AssertionError.class, () -> values.replaceEntry("a", "old", "bad")));
        assertEquals(List.of(rollback), Arrays.asList(original.getSuppressed()));
        assertFalse(values.containsKey("a"));
    }

    private enum Color {
        RED, GREEN, BLUE
    }

    private static Set<String> caseInsensitiveSet() {
        return Collections.newSetFromMap(new TreeMap<>(String.CASE_INSENSITIVE_ORDER));
    }

    @Test
    public void testU2201_knownEqualsOrIdentitySetsStillRefuseBeforeAnythingIsRemoved() {
        // LinkedHashSet: the C-353 case - refused, order untouched
        final SetMultimap<String, Integer> linked = CommonUtil.newLinkedSetMultimap();
        linked.putValues("k", List.of(1, 2, 3));
        assertThrows(IllegalStateException.class, () -> linked.replaceEntry("k", 1, 3));
        assertEquals(List.of(1, 2, 3), new ArrayList<>(linked.get("k")));
        assertThrows(IllegalStateException.class, () -> linked.replaceEntriesIf(k -> true, 1, 2));
        assertEquals(List.of(1, 2, 3), new ArrayList<>(linked.get("k")));
        assertTrue(linked.replaceEntry("k", 1, 9));
        assertEquals(List.of(2, 3, 9), new ArrayList<>(linked.get("k")));

        // HashSet
        final SetMultimap<String, Integer> hash = CommonUtil.newSetMultimap();
        hash.putValues("k", List.of(1, 2, 3));
        assertThrows(IllegalStateException.class, () -> hash.replaceEntry("k", 1, 3));
        assertEquals(Set.of(1, 2, 3), hash.get("k"));

        // EnumSet
        final Supplier<Set<Color>> enumSets = () -> EnumSet.noneOf(Color.class);
        final Multimap<String, Color, Set<Color>> enums = CommonUtil.newMultimap(HashMap::new, enumSets);
        enums.putValues("k", List.of(Color.RED, Color.GREEN));
        assertThrows(IllegalStateException.class, () -> enums.replaceEntry("k", Color.RED, Color.GREEN));
        assertEquals(EnumSet.of(Color.RED, Color.GREEN), enums.get("k"));
        assertTrue(enums.replaceEntry("k", Color.RED, Color.BLUE));
        assertEquals(EnumSet.of(Color.GREEN, Color.BLUE), enums.get("k"));

        // CopyOnWriteArraySet
        final Supplier<Set<Integer>> cowSets = CopyOnWriteArraySet::new;
        final Multimap<String, Integer, Set<Integer>> cow = CommonUtil.newMultimap(HashMap::new, cowSets);
        cow.putValues("k", List.of(1, 2, 3));
        assertThrows(IllegalStateException.class, () -> cow.replaceEntry("k", 1, 3));
        assertEquals(List.of(1, 2, 3), new ArrayList<>(cow.get("k")));
        assertTrue(cow.replaceEntry("k", 1, 9));
        assertEquals(List.of(2, 3, 9), new ArrayList<>(cow.get("k")));

        // IdentityHashSet: a member that is not equals to oldValue is a distinct member (refused); an
        // equal-but-distinct new value is handed to remove-then-add, which succeeds under identity
        final Supplier<Set<String>> identitySets = IdentityHashSet::new;
        final Multimap<String, String, Set<String>> identity = CommonUtil.newMultimap(HashMap::new, identitySets);
        final String a = new String("a");
        final String b = new String("b");
        identity.putValues("k", List.of(a, b));
        assertThrows(IllegalStateException.class, () -> identity.replaceEntry("k", a, b));
        assertEquals(2, identity.get("k").size());
        assertTrue(identity.get("k").contains(a));
        assertTrue(identity.replaceEntry("k", a, new String("b")));
        assertEquals(2, identity.get("k").size());
        assertFalse(identity.get("k").contains(a));
    }

    // replaceAll

    @Test
    public void testReplaceAll() {
        listMultimap.put("key1", 10);
        listMultimap.put("key1", 20);
        listMultimap.put("key2", 30);

        BiFunction<String, List<Integer>, List<Integer>> function = (key, values) -> {
            if (key.equals("key1")) {
                List<Integer> newValues = new ArrayList<>();
                newValues.add(99);
                return newValues;
            }
            return values;
        };

        listMultimap.replaceAll(function);

        List<Integer> values1 = listMultimap.get("key1");
        assertEquals(1, values1.size());
        assertTrue(values1.contains(99));
        assertTrue(listMultimap.containsEntry("key2", 30));
    }

    @Test
    public void testReplaceAll_biFunction() {
        Multimap<String, Integer, List<Integer>> mm = getTestMultimap();
        mm.putValues("a", Arrays.asList(1, 2));
        mm.putValues("b", Arrays.asList(3, 4, 5));

        mm.replaceAll((key, values) -> {
            if (key.equals("a")) {
                return new ArrayList<>(Arrays.asList(values.get(0) * 10, values.get(1) * 10));
            }
            if (key.equals("b")) {
                return null;
            }
            return values;
        });

        assertEquals(Arrays.asList(10, 20), mm.get("a"));
        assertFalse(mm.containsKey("b"));

        mm.putValues("c", Arrays.asList(1, 2));
        mm.replaceAll((k, v) -> k.equals("c") ? new ArrayList<>() : v);
        assertFalse(mm.containsKey("c"));
    }

    @Test
    public void testReplaceAll_EmptyMultimap() {
        listMultimap.replaceAll((k, v) -> {
            List<Integer> newList = new ArrayList<>();
            newList.add(99);
            return newList;
        });
        assertTrue(listMultimap.isEmpty());
    }

    @Test
    public void testC354_replaceAll_laterFailure_keepsEarlierNullRemoval() {
        final Multimap<String, Integer, TreeSet<Integer>> mm = CommonUtil.newMultimap(LinkedHashMap::new, TreeSet::new);
        mm.putValues("a", List.of(1, 2));
        mm.put("b", 3);

        assertThrows(IllegalStateException.class, () -> mm.replaceAll((k, v) -> {
            if ("a".equals(k)) {
                return null;
            }

            final TreeSet<Integer> bad = new TreeSet<>(Comparator.nullsFirst(Comparator.naturalOrder()));
            bad.add(null);
            return bad;
        }));

        assertFalse(mm.containsKey("a"));
        assertEquals(List.of(3), new ArrayList<>(mm.get("b")));
    }

    @Test
    public void testC354_replaceAll_laterFailure_keepsEarlierRemoval_inPlaceEmptied() {
        final Multimap<String, Integer, TreeSet<Integer>> mm = CommonUtil.newMultimap(LinkedHashMap::new, TreeSet::new);
        mm.putValues("a", List.of(1, 2));
        mm.put("b", 3);

        assertThrows(IllegalStateException.class, () -> mm.replaceAll((k, v) -> {
            if ("a".equals(k)) {
                v.clear();
                return v;
            }

            final TreeSet<Integer> bad = new TreeSet<>(Comparator.nullsFirst(Comparator.naturalOrder()));
            bad.add(null);
            return bad;
        }));

        assertFalse(mm.containsKey("a"), "the key emptied in place must be removed even though a later key failed");
        assertNull(mm.get("a"));
        assertEquals(List.of(3), new ArrayList<>(mm.get("b")));
        assertEquals(1, mm.keyCount());
        assertEquals(1, mm.totalValueCount());
    }

    @Test
    public void testC354_replaceAll_normalPaths() {
        final ListMultimap<String, Integer> mm = listOf("a", 1, "b", 2, "c", 3);
        final List<Integer> bLive = mm.get("b");

        mm.replaceAll((k, v) -> "a".equals(k) ? Collections.emptyList() : "b".equals(k) ? List.of(20, 21) : v);

        assertFalse(mm.containsKey("a"));
        assertSame(bLive, mm.get("b"));
        assertEquals(List.of(20, 21), mm.get("b"));
        assertEquals(List.of(3), mm.get("c"));

        final ListMultimap<String, Integer> empty = CommonUtil.newListMultimap();
        empty.replaceAll((k, v) -> null);
        assertTrue(empty.isEmpty());

        mm.replaceAll((k, v) -> null);
        assertTrue(mm.isEmpty());
    }

    @Test
    public void testReplaceAll_nullFunction_throwsIAE() {
        final BiFunction<String, List<Integer>, List<Integer>> nullFn = null;

        assertThrows(IllegalArgumentException.class, () -> listMultimap.replaceAll(nullFn));

        listMultimap.put("k", 1);
        assertThrows(IllegalArgumentException.class, () -> listMultimap.replaceAll(nullFn));
    }

    @Test
    public void testReplaceAll_WithFunction() {
        listMultimap.put("key1", 10);
        listMultimap.put("key2", 20);

        listMultimap.replaceAll((k, v) -> {
            List<Integer> newList = new ArrayList<>();
            newList.add(99);
            return newList;
        });

        assertEquals(Integer.valueOf(99), listMultimap.get("key1").get(0));
        assertEquals(Integer.valueOf(99), listMultimap.get("key2").get(0));
    }

    @Test
    public void testReplaceAll_WithNullResults() {
        listMultimap.put("key1", 10);
        listMultimap.put("key2", 20);
        listMultimap.replaceAll((k, v) -> null);
        assertTrue(listMultimap.isEmpty());
    }

    @Test
    public void testReplaceAllEmptiedSameInstanceRemovesMapping() {
        // regression: replaceAll checked the same-instance fast path BEFORE the documented
        // "null or empty result removes the mapping" rule (unlike its already-fixed siblings
        // compute/computeIfPresent/merge), so a function that emptied the live collection in
        // place and returned it left an empty value collection in the backing map
        final ListMultimap<String, Integer> mm = CommonUtil.newListMultimap();
        mm.putValues("a", Arrays.asList(1, 2));
        mm.put("b", 3);

        mm.replaceAll((k, v) -> {
            if (k.equals("a")) {
                v.clear(); // emptied in place, same instance returned
            }
            return v;
        });

        assertFalse(mm.containsKey("a"));
        assertNull(mm.get("a"));
        assertEquals(Arrays.asList(3), mm.get("b")); // untouched same-instance entry left unchanged
        assertEquals(1, mm.totalValueCount());
        assertFalse(mm.isEmpty());
    }

    @Test
    public void testReplaceAllWithAliasedCollection() {
        multimap.putValues("key", Arrays.asList(1, 2, 3));

        multimap.replaceAll((k, v) -> v.subList(1, v.size()));
        assertEquals(Arrays.asList(2, 3), multimap.get("key"));
    }

    @Test
    public void testReplaceAllWithOne() {
        listMultimap.put("key1", 10);
        listMultimap.put("key1", 20);
        listMultimap.put("key2", 30);

        assertTrue(listMultimap.replaceValues("key1", CommonUtil.toList(99)));
        List<Integer> values = listMultimap.get("key1");
        assertEquals(1, values.size());
        assertTrue(values.contains(99));
        assertTrue(listMultimap.containsEntry("key2", 30));
    }

    @Test
    public void testReplaceAllWithOne_ExistingKey() {
        listMultimap.putValues("key1", Arrays.asList(10, 20, 30, 40));

        assertTrue(listMultimap.replaceValues("key1", CommonUtil.toList(99)));
        assertEquals(1, listMultimap.get("key1").size());
        assertEquals(Integer.valueOf(99), listMultimap.get("key1").get(0));
    }

    @Test
    public void testReplaceAllWithOne_NonExistentKey() {
        assertFalse(listMultimap.replaceValues("key1", CommonUtil.toList(99)));
    }

    @Test
    public void testReplaceEdgeCases() {
        assertFalse(multimap.replaceEntry("key", 1, 2));
        assertFalse(multimap.replaceValues("key", CommonUtil.toList(1)));

        multimap.put("key", 1);
        assertTrue(multimap.replaceEntry("key", 1, 1));

        multimap.clear();
        multimap.putValues("key", Arrays.asList(1, 2, 1, 3, 1));
        assertTrue(multimap.replaceEntry("key", 1, 99));
        List<Integer> values = multimap.get("key");
        assertEquals(Integer.valueOf(99), values.get(0));
        assertEquals(Integer.valueOf(1), values.get(2));
    }

    // replaceEntriesIf

    @Test
    public void testReplaceEntriesIf() {
        listMultimap.put("a", 1);
        listMultimap.put("b", 1);
        listMultimap.put("c", 1);

        assertTrue(listMultimap.replaceEntriesIf(key -> key.compareTo("b") <= 0, 1, 99));
        assertEquals(Integer.valueOf(99), listMultimap.get("a").get(0));
        assertEquals(Integer.valueOf(99), listMultimap.get("b").get(0));
        assertEquals(Integer.valueOf(1), listMultimap.get("c").get(0));
    }

    @Test
    public void testReplaceEntriesIf_BiPredicate() {
        listMultimap.putValues("a", Arrays.asList(1, 2));
        listMultimap.putValues("b", Arrays.asList(1, 2, 3, 4));

        assertTrue(listMultimap.replaceEntriesIf((k, v) -> v.size() > 3, 1, 99));
        assertEquals(Integer.valueOf(1), listMultimap.get("a").get(0));
        assertEquals(Integer.valueOf(99), listMultimap.get("b").get(0));
    }

    @Test
    public void testReplaceEntriesIf_BiPredicate_EmptyMultimap() {
        assertFalse(listMultimap.replaceEntriesIf((BiPredicate<? super String, ? super List<Integer>>) (k, v) -> true, 1, 2));
    }

    @Test
    public void testReplaceEntriesIf_KeyPredicate_EmptyMultimap() {
        assertFalse(listMultimap.replaceEntriesIf(k -> true, 1, 2));
    }

    // replaceEntry

    @Test
    public void testReplaceEntry() {
        listMultimap.putValues("key", Arrays.asList(1, 2, 3));

        assertTrue(listMultimap.replaceEntry("key", 2, 99));
        assertEquals(Arrays.asList(1, 99, 3), listMultimap.get("key"));

        assertFalse(listMultimap.replaceEntry("key", 100, 200));
        assertFalse(listMultimap.replaceEntry("nonexistent", 1, 2));
    }

    @Test
    public void testC353_replaceEntry_absentOldValue_presentNewValue_returnsFalse() {
        final SetMultimap<String, Integer> mm = CommonUtil.newLinkedSetMultimap();
        mm.putValues("k", List.of(1, 2, 3));

        assertFalse(mm.replaceEntry("k", 7, 3));
        assertFalse(mm.replaceEntry("missing", 1, 2));
        assertEquals(List.of(1, 2, 3), new ArrayList<>(mm.get("k")));
    }

    // U22-01: a set whose membership rule is unknown decides a replacement under its own rule (as r9620)
    @Test
    public void testU2201_replaceEntry_caseInsensitiveNewSetFromMap_replacesUnderTheSetsOwnRule() {
        final Multimap<String, String, Set<String>> mm = CommonUtil.newMultimap(HashMap::new, MultimapReplaceTest::caseInsensitiveSet);
        mm.putValues("k", List.of("a", "b"));

        // "A" is 'contained' only as "a" itself: the replacement r9620 performed, refused with ISE before the fix
        assertTrue(mm.replaceEntry("k", "a", "A"));
        assertEquals(List.of("A", "b"), new ArrayList<>(mm.get("k")));

        // replaceEntriesIf goes through the same helper
        assertTrue(mm.replaceEntriesIf(k -> true, "b", "B"));
        assertEquals(List.of("A", "B"), new ArrayList<>(mm.get("k")));

        // a genuine duplicate under the set's rule is still refused, on the remove-then-add-then-restore path
        final IllegalStateException ex = assertThrows(IllegalStateException.class, () -> mm.replaceEntry("k", "A", "b"));
        assertTrue(ex.getMessage().startsWith("Failed to add the new value: b for key: k"), ex.getMessage());
        assertEquals(List.of("A", "B"), new ArrayList<>(mm.get("k")));
        assertThrows(IllegalStateException.class, () -> mm.replaceEntriesIf(k -> true, "A", "b"));
        assertEquals(List.of("A", "B"), new ArrayList<>(mm.get("k")));

        // absent old value: false, untouched; same value: allowed
        assertFalse(mm.replaceEntry("k", "zzz", "A"));
        assertTrue(mm.replaceEntry("k", "a", "a"));
        assertEquals(List.of("a", "B"), new ArrayList<>(mm.get("k")));
    }

    @Test
    public void testC353_replaceEntry_linkedSet_duplicateNewValue_keepsOrder() {
        final SetMultimap<String, Integer> mm = CommonUtil.newLinkedSetMultimap();
        mm.putValues("k", List.of(1, 2, 3));

        final IllegalStateException ex = assertThrows(IllegalStateException.class, () -> mm.replaceEntry("k", 1, 3));
        assertTrue(ex.getMessage().contains("Failed to add"), ex.getMessage());
        assertEquals(List.of(1, 2, 3), new ArrayList<>(mm.get("k")));

        final Multimap<String, Integer, Set<Integer>> base = CommonUtil.newMultimap(HashMap::new, LinkedHashSet::new);
        base.putValues("k", List.of(1, 2, 3));
        assertThrows(IllegalStateException.class, () -> base.replaceEntry("k", 2, 1));
        assertEquals(List.of(1, 2, 3), new ArrayList<>(base.get("k")));

        // replaceEntriesIf goes through the same helper
        assertThrows(IllegalStateException.class, () -> mm.replaceEntriesIf(k -> true, 1, 2));
        assertEquals(List.of(1, 2, 3), new ArrayList<>(mm.get("k")));
    }

    @Test
    public void testC353_replaceEntry_linkedSet_nullValues() {
        final SetMultimap<String, Integer> mm = CommonUtil.newLinkedSetMultimap();
        mm.putValues("k", Arrays.asList(null, 1, 2));

        assertThrows(IllegalStateException.class, () -> mm.replaceEntry("k", null, 2));
        assertEquals(Arrays.asList(null, 1, 2), new ArrayList<>(mm.get("k")));

        assertThrows(IllegalStateException.class, () -> mm.replaceEntry("k", 1, null));
        assertEquals(Arrays.asList(null, 1, 2), new ArrayList<>(mm.get("k")));

        assertTrue(mm.replaceEntry("k", null, 9));
        assertEquals(Arrays.asList(1, 2, 9), new ArrayList<>(mm.get("k")));
    }

    @Test
    public void testReplaceEntry_rejectedNewValueException_restoresOldValue() {
        final Multimap<String, Integer, java.util.NavigableSet<Integer>> mm = CommonUtil.newMultimap(HashMap::new, TreeSet::new);
        mm.put("k", 1);

        final IllegalStateException ex = assertThrows(IllegalStateException.class, () -> mm.replaceEntry("k", 1, null));

        assertTrue(ex.getCause() instanceof NullPointerException);
        assertEquals(Collections.singleton(1), mm.get("k"));
        assertEquals(1, mm.totalValueCount());
    }

    @Test
    public void testC353_replaceEntry_sameValueAndComparatorEquivalentValue_stillSucceed() {
        final SetMultimap<String, Integer> mm = CommonUtil.newLinkedSetMultimap();
        mm.putValues("k", List.of(1, 2));
        assertTrue(mm.replaceEntry("k", 1, 1));
        assertEquals(Set.of(1, 2), mm.get("k"));

        // "a" -> "A" under CASE_INSENSITIVE_ORDER: the new value is 'contained' only as the old value itself.
        final Multimap<String, String, TreeSet<String>> ci = CommonUtil.newMultimap(HashMap::new, () -> new TreeSet<>(String.CASE_INSENSITIVE_ORDER));
        ci.putValues("k", List.of("a", "é"));
        assertTrue(ci.replaceEntry("k", "a", "A"));
        assertTrue(ci.replaceEntry("k", "é", "É"));
        assertEquals(List.of("A", "É"), new ArrayList<>(ci.get("k")));

        // and a genuine duplicate under the comparator is refused without change
        ci.put("k", "b");
        assertThrows(IllegalStateException.class, () -> ci.replaceEntry("k", "A", "B"));
        assertEquals(List.of("A", "b", "É"), new ArrayList<>(ci.get("k")));
    }

    @Test
    public void testReplaceEntry_setMultimapDuplicateNewValue_restoresOldValue() {
        // regression: Set-backed replace removed oldValue before add(newValue); when newValue was
        // already present, add failed and the old value was permanently lost.
        final SetMultimap<String, Integer> mm = CommonUtil.newSetMultimap();
        mm.putValues("k", Arrays.asList(1, 2));

        final IllegalStateException ex = assertThrows(IllegalStateException.class, () -> mm.replaceEntry("k", 1, 2));
        assertTrue(ex.getMessage().contains("Failed to add"));

        assertTrue(mm.containsKey("k"));
        assertEquals(new HashSet<>(Arrays.asList(1, 2)), mm.get("k"));
    }

    @Test
    public void testC353_replaceEntry_treeSetNullNewValue_stillWrapsNpe() {
        final Multimap<String, Integer, TreeSet<Integer>> mm = CommonUtil.newMultimap(HashMap::new, TreeSet::new);
        mm.putValues("k", List.of(1, 2));

        final IllegalStateException ex = assertThrows(IllegalStateException.class, () -> mm.replaceEntry("k", 1, null));
        assertTrue(ex.getCause() instanceof NullPointerException);
        assertEquals(List.of(1, 2), new ArrayList<>(mm.get("k")));
    }

    @Test
    public void testReplaceManyWithOneIf() {
        listMultimap.put("replace_key", 10);
        listMultimap.put("replace_key", 20);
        listMultimap.put("keep_key", 10);

        Collection<Integer> oldValues = Arrays.asList(10, 20);
        Predicate<String> keyFilter = key -> key.startsWith("replace_");

        assertTrue(listMultimap.replaceValuesIf(keyFilter, CommonUtil.toList(99)));

        Collection<Integer> values = listMultimap.get("replace_key");
        assertEquals(1, values.size());
        assertTrue(values.contains(99));
        assertTrue(listMultimap.containsEntry("keep_key", 10));

        assertTrue(listMultimap.replaceValuesIf(keyFilter, CommonUtil.toList(99)));
    }

    @Test
    public void testReplaceManyWithOneIfBiPredicate() {
        listMultimap.put("key1", 10);
        listMultimap.put("key1", 20);
        listMultimap.put("key2", 30);

        Collection<Integer> oldValues = Arrays.asList(10, 20);
        BiPredicate<String, Collection<Integer>> filter = (key, values) -> values.size() > 1;

        assertTrue(listMultimap.replaceValuesIf(filter, CommonUtil.toList(99)));

        List<Integer> values = listMultimap.get("key1");
        assertEquals(1, values.size());
        assertTrue(values.contains(99));
        assertTrue(listMultimap.containsEntry("key2", 30));

        assertFalse(listMultimap.replaceValuesIf(filter, CommonUtil.toList(99)));
    }

    @Test
    public void testReplaceManyWithOneIfBiPredicate_EmptyOldValues() {
        assertFalse(listMultimap.replaceValuesIf((k, v) -> true, CommonUtil.toList(99)));
    }

    @Test
    public void testReplaceManyWithOneIfBiPredicate_Matching() {
        listMultimap.putValues("key1", Arrays.asList(10, 20, 30, 40));
        listMultimap.putValues("key2", Arrays.asList(10, 20));

        assertTrue(listMultimap.replaceValuesIf((k, v) -> v.size() > 2, CommonUtil.toList(99)));
        assertEquals(1, listMultimap.get("key1").size());
        assertTrue(listMultimap.get("key1").contains(99));
        assertEquals(2, listMultimap.get("key2").size());
    }

    @Test
    public void testReplaceManyWithOneIfPredicate() {
        multimap.putValues("key1", Arrays.asList(1, 2, 3, 4));
        multimap.putValues("key2", Arrays.asList(2, 3, 4, 5));

        assertTrue(multimap.replaceValuesIf(k -> k.equals("key1"), CommonUtil.toList(99)));
        assertEquals(1, multimap.get("key1").size());
        assertTrue(multimap.get("key1").contains(99));
        assertFalse(multimap.get("key1").contains(2));
        assertFalse(multimap.get("key1").contains(3));
    }

    @Test
    public void testReplaceManyWithOneIfPredicate_EmptyOldValues() {
        assertFalse(listMultimap.replaceValuesIf(key -> true, CommonUtil.toList(99)));
    }

    @Test
    public void testReplaceManyWithOneIfPredicate_Matching() {
        listMultimap.putValues("key1", Arrays.asList(10, 20, 30));
        listMultimap.putValues("key2", Arrays.asList(10, 20, 40));

        assertTrue(listMultimap.replaceValuesIf(key -> key.equals("key1"), CommonUtil.toList(99)));
        assertEquals(1, listMultimap.get("key1").size());
        assertTrue(listMultimap.get("key1").contains(99));
        assertFalse(listMultimap.get("key1").contains(30));
        assertEquals(3, listMultimap.get("key2").size());
    }

    @Test
    public void testReplaceOne() {
        Multimap<String, Integer, List<Integer>> mm = getTestMultimap();
        mm.putValues("a", Arrays.asList(1, 2, 1, 3));

        assertTrue(mm.replaceEntry("a", 1, 10));
        assertEquals(Arrays.asList(10, 2, 1, 3), mm.get("a"));

        assertTrue(mm.replaceEntry("a", 1, 11));
        assertEquals(Arrays.asList(10, 2, 11, 3), mm.get("a"));

        assertFalse(mm.replaceEntry("a", 99, 100));
        assertFalse(mm.replaceEntry("b", 1, 10));

        Multimap<String, Integer, Set<Integer>> smm = getSetTestMultimap();
        smm.putValues("x", new HashSet<>(Arrays.asList(10, 20, 30)));
        assertTrue(smm.replaceEntry("x", 20, 200));
        assertTrue(smm.get("x").containsAll(Arrays.asList(10, 30, 200)));
        assertFalse(smm.get("x").contains(20));

    }

    @Test
    public void testReplaceOne_InList() {
        listMultimap.put("key1", 10);
        listMultimap.put("key1", 20);
        listMultimap.put("key1", 10);

        assertTrue(listMultimap.replaceEntry("key1", 10, 99));
        List<Integer> values = listMultimap.get("key1");
        assertEquals(3, values.size());
        assertEquals(Integer.valueOf(99), values.get(0));
        assertEquals(Integer.valueOf(10), values.get(2));
    }

    @Test
    public void testReplaceOne_InSet() {
        setMultimap.put("key1", 10);
        setMultimap.put("key1", 20);

        assertTrue(setMultimap.replaceEntry("key1", 10, 99));
        @SuppressWarnings("unchecked")
        Set<Integer> values = (Set<Integer>) setMultimap.get("key1");
        assertEquals(2, values.size());
        assertTrue(values.contains(99));
        assertFalse(values.contains(10));
    }

    @Test
    public void testReplaceOne_NonExistentKey() {
        assertFalse(listMultimap.replaceEntry("key1", 10, 20));
    }

    @Test
    public void testReplaceOne_NonExistentOldValue() {
        listMultimap.put("key1", 10);
        assertFalse(listMultimap.replaceEntry("key1", 20, 30));
    }

    @Test
    public void testReplaceOne_NullKey() {
        listMultimap.put(null, 10);
        assertTrue(listMultimap.replaceEntry(null, 10, 20));
        assertEquals(Integer.valueOf(20), listMultimap.get(null).get(0));
    }

    @Test
    public void testReplaceOne_WithNullOldValue() {
        listMultimap.put("key1", null);
        listMultimap.put("key1", 20);

        assertTrue(listMultimap.replaceEntry("key1", null, 99));
        assertEquals(Integer.valueOf(99), listMultimap.get("key1").get(0));
    }

    @Test
    public void testReplaceOneIf() {
        listMultimap.put("replace_key", 10);
        listMultimap.put("keep_key", 10);

        Predicate<String> keyFilter = key -> key.startsWith("replace_");
        assertTrue(listMultimap.replaceEntriesIf(keyFilter, 10, 99));

        assertTrue(listMultimap.containsEntry("replace_key", 99));
        assertFalse(listMultimap.containsEntry("replace_key", 10));
        assertTrue(listMultimap.containsEntry("keep_key", 10));

        assertFalse(listMultimap.replaceEntriesIf(keyFilter, 999, 100));
    }

    @Test
    public void testReplaceOneIf_biPredicate() {
        Multimap<String, Integer, List<Integer>> mm = getTestMultimap();
        mm.putValues("a", Arrays.asList(1, 2, 1));
        mm.putValues("b", Arrays.asList(1, 3));
        mm.put("c", 1);

        assertTrue(mm.replaceEntriesIf((k, v) -> k.equals("c") || v.contains(2), 1, 10));
        assertEquals(Arrays.asList(10, 2, 1), mm.get("a"));
        assertEquals(Arrays.asList(1, 3), mm.get("b"));
        assertEquals(Arrays.asList(10), mm.get("c"));
    }

    @Test
    public void testReplaceOneIf_keyPredicate() {
        Multimap<String, Integer, List<Integer>> mm = getTestMultimap();
        mm.putValues("apple", Arrays.asList(1, 2, 1));
        mm.putValues("apricot", Arrays.asList(1, 3));
        mm.put("banana", 1);

        assertTrue(mm.replaceEntriesIf(key -> key.startsWith("ap"), 1, 10));
        assertEquals(Arrays.asList(10, 2, 1), mm.get("apple"));
        assertEquals(Arrays.asList(10, 3), mm.get("apricot"));
        assertEquals(Arrays.asList(1), mm.get("banana"));

        assertFalse(mm.replaceEntriesIf(key -> true, 99, 100));
    }

    @Test
    public void testReplaceOneIfBiPredicate() {
        listMultimap.put("key1", 10);
        listMultimap.put("key1", 20);
        listMultimap.put("key2", 10);

        BiPredicate<String, Collection<Integer>> filter = (key, values) -> values.size() > 1;
        assertTrue(listMultimap.replaceEntriesIf(filter, 10, 99));

        assertTrue(listMultimap.containsEntry("key1", 99));
        assertFalse(listMultimap.containsEntry("key1", 10));
        assertTrue(listMultimap.containsEntry("key2", 10));

        assertFalse(listMultimap.replaceEntriesIf(filter, 999, 100));
    }

    @Test
    public void testReplaceOneIfBiPredicate_Matching() {
        listMultimap.putValues("key1", Arrays.asList(10, 20));
        listMultimap.putValues("key2", Arrays.asList(10, 20, 30));

        assertTrue(listMultimap.replaceEntriesIf((k, v) -> v.size() > 2, 10, 99));
        assertEquals(Integer.valueOf(10), listMultimap.get("key1").get(0));
        assertEquals(Integer.valueOf(99), listMultimap.get("key2").get(0));
    }

    @Test
    public void testReplaceOneIfBiPredicate_NoMatching() {
        listMultimap.put("key1", 10);
        assertFalse(listMultimap.replaceEntriesIf((k, v) -> v.size() > 5, 10, 99));
    }

    @Test
    public void testReplaceOneIfPredicate_Matching() {
        listMultimap.put("key1", 10);
        listMultimap.put("key2", 10);
        listMultimap.put("other", 10);

        assertTrue(listMultimap.replaceEntriesIf(key -> key.startsWith("key"), 10, 99));
        assertEquals(Integer.valueOf(99), listMultimap.get("key1").get(0));
        assertEquals(Integer.valueOf(99), listMultimap.get("key2").get(0));
        assertEquals(Integer.valueOf(10), listMultimap.get("other").get(0));
    }

    @Test
    public void testReplaceOneIfPredicate_NoMatching() {
        listMultimap.put("key1", 10);
        assertFalse(listMultimap.replaceEntriesIf(key -> key.equals("key2"), 10, 99));
    }

    // replaceValues

    @Test
    public void testReplaceValues() {
        multimap.putValues("key", Arrays.asList(1, 2, 3));

        assertTrue(multimap.replaceValues("key", CommonUtil.toList(99)));
        assertEquals(1, multimap.get("key").size());
    }

    @Test
    public void testReplaceValues_emptyNewValues_removesKey() {
        final SetMultimap<String, Integer> mm = CommonUtil.newSetMultimap();
        mm.put("k", 1);
        mm.put("k", 2);

        assertTrue(mm.replaceValues("k", Collections.emptyList()));
        assertFalse(mm.containsKey("k"));
        assertNull(mm.get("k"));
    }

    @Test
    public void testReplaceValues_EmptyNewValuesRemovesKey() {
        listMultimap.putValues("key1", Arrays.asList(1, 2, 3));
        assertTrue(listMultimap.replaceValues("key1", Collections.emptyList()));
        assertNull(listMultimap.get("key1"));
        assertFalse(listMultimap.containsKey("key1"));
    }

    @Test
    public void testReplaceValues_NonExistentKey() {
        assertFalse(listMultimap.replaceValues("nokey", Arrays.asList(1, 2)));
        assertTrue(listMultimap.isEmpty());
    }

    @Test
    public void testReplaceValues_noValuesAccepted_reportsFailureWithoutEmptyMapping() {
        // Value collection that accepts only the first add; after clear()+addAll in replaceValues
        // nothing is accepted. Restoration is impossible for this deliberately stateful collection,
        // so the method reports failure and at least preserves the no-empty-mapping invariant.
        final Multimap<String, Integer, Set<Integer>> rejecting = CommonUtil.newMultimap(HashMap::new, () -> new HashSet<Integer>() {
            private boolean allowOne = true;

            @Override
            public boolean add(final Integer e) {
                if (allowOne) {
                    allowOne = false;
                    return super.add(e);
                }
                return false;
            }

            @Override
            public boolean addAll(final Collection<? extends Integer> c) {
                boolean changed = false;
                for (final Integer e : c) {
                    changed |= add(e);
                }
                return changed;
            }
        });
        assertTrue(rejecting.put("k", 1)); // first add allowed
        assertThrows(IllegalStateException.class, () -> rejecting.replaceValues("k", Arrays.asList(2, 3)));
        assertFalse(rejecting.containsKey("k"));
        assertNull(rejecting.get("k"));
    }

    @Test
    public void testReplaceValues_NullNewValuesRemovesKey() {
        listMultimap.putValues("key1", Arrays.asList(1, 2, 3));
        assertTrue(listMultimap.replaceValues("key1", null));
        assertNull(listMultimap.get("key1"));
    }

    @Test
    public void testReplaceValues_partialFailureRestoresPreviousValues() {
        final Multimap<String, Integer, java.util.NavigableSet<Integer>> mm = CommonUtil.newMultimap(HashMap::new, TreeSet::new);
        mm.putValues("k", Arrays.asList(1, 2));

        final IllegalStateException ex = assertThrows(IllegalStateException.class, () -> mm.replaceValues("k", Arrays.asList(3, null)));

        assertTrue(ex.getCause() instanceof NullPointerException);
        assertEquals(new TreeSet<>(Arrays.asList(1, 2)), mm.get("k"));
    }

    @Test
    public void replacingAnUnchangedLiveListKeepsItsIteratorUsable() {
        final ListMultimap<String, Integer> values = N.newListMultimap();
        values.putValues("key", List.of(1, 2, 3));
        final List<Integer> live = values.get("key");
        final java.util.Iterator<Integer> iterator = live.iterator();
        assertEquals(1, iterator.next());

        assertTrue(values.replaceValues("key", live));
        assertSame(live, values.get("key"));
        assertEquals(2, iterator.next());

        assertTrue(values.replaceValues("key", Collections.unmodifiableList(live.subList(1, 3))));
        assertSame(live, values.get("key"));
        assertEquals(List.of(2, 3), live);
    }

    @Test
    public void aSortedSetCanReplaceItsOnlyMemberWithAnIncomparableValue() {
        final SetMultimap<String, Object> values = SetMultimap.wrap(new HashMap<>(), TreeSet::new);
        values.put("key", 1);
        assertTrue(values.replaceEntry("key", 1, "new"));
        assertEquals(List.of("new"), new ArrayList<>(values.get("key")));
    }

    @Test
    public void testReplaceValuesWithSameCollectionInstance() {
        multimap.putValues("key", Arrays.asList(1, 2, 3));

        List<Integer> sameCollection = multimap.get("key");
        assertTrue(multimap.replaceValues("key", sameCollection));
        assertEquals(Arrays.asList(1, 2, 3), multimap.get("key"));
    }

    // replaceValuesIf

    @Test
    public void testReplaceValuesIf() {
        listMultimap.putValues("a", Arrays.asList(1, 2, 3));
        listMultimap.putValues("b", Arrays.asList(4, 5));

        assertTrue(listMultimap.replaceValuesIf(key -> key.equals("a"), Arrays.asList(99, 100)));
        assertEquals(Arrays.asList(99, 100), listMultimap.get("a"));
        assertEquals(Arrays.asList(4, 5), listMultimap.get("b"));
    }

    @Test
    public void testReplaceValuesIf_BiPredicate() {
        listMultimap.putValues("a", Arrays.asList(1, 2, 3));
        listMultimap.putValues("b", Arrays.asList(4));

        assertTrue(listMultimap.replaceValuesIf((k, v) -> v.size() > 2, Arrays.asList(99)));
        assertEquals(Arrays.asList(99), listMultimap.get("a"));
        assertEquals(Arrays.asList(4), listMultimap.get("b"));
    }

    @Test
    public void testReplaceValuesIf_BiPredicate_EmptyMultimap() {
        assertFalse(listMultimap.replaceValuesIf((BiPredicate<? super String, ? super List<Integer>>) (k, v) -> true, Arrays.asList(99)));
    }

    @Test
    public void testReplaceValuesIf_BiPredicate_EmptyNewValues() {
        listMultimap.putValues("a", Arrays.asList(1, 2, 3));
        listMultimap.putValues("b", Arrays.asList(4));

        assertTrue(listMultimap.replaceValuesIf((k, v) -> v.size() > 2, new ArrayList<>()));
        assertNull(listMultimap.get("a"));
        assertNotNull(listMultimap.get("b"));
    }

    @Test
    public void testReplaceValuesIf_EmptyNewValues() {
        listMultimap.putValues("a", Arrays.asList(1, 2));
        listMultimap.putValues("b", Arrays.asList(3));

        assertTrue(listMultimap.replaceValuesIf(key -> key.equals("a"), new ArrayList<>()));
        assertNull(listMultimap.get("a"));
        assertNotNull(listMultimap.get("b"));
    }

    @Test
    public void testReplaceValuesIf_KeyPredicate_EmptyMultimap() {
        assertFalse(listMultimap.replaceValuesIf(k -> true, Arrays.asList(99)));
    }

    @Test
    public void testReplaceValuesIfDefendsAgainstAliasedInput() {
        // regression: replaceValuesIf cleared the live value collection BEFORE copying from
        // newValues, so passing a live collection (or a view of it) emptied everything
        final ListMultimap<String, Integer> mm = CommonUtil.newListMultimap();
        mm.putValues("a", Arrays.asList(1, 2, 3));
        mm.replaceValuesIf(k -> k.equals("a"), mm.get("a"));
        assertEquals(Arrays.asList(1, 2, 3), mm.get("a"));

        final ListMultimap<String, Integer> mm2 = CommonUtil.newListMultimap();
        mm2.putValues("a", Arrays.asList(1, 2, 3));
        mm2.putValues("b", Arrays.asList(4, 5));
        mm2.replaceValuesIf((k, v) -> true, mm2.get("a"));
        assertEquals(Arrays.asList(1, 2, 3), mm2.get("a"));
        assertEquals(Arrays.asList(1, 2, 3), mm2.get("b"));
    }

    @Test
    public void testReplaceWithInvalidValue() {
        Multimap<String, Integer, Set<Integer>> customMap = CommonUtil.newMultimap(HashMap::new, () -> new HashSet<Integer>() {
            @Override
            public boolean add(Integer e) {
                if (e != null && e < 0) {
                    return false;
                }
                return super.add(e);
            }
        });

        customMap.put("key", 1);
        assertThrows(IllegalStateException.class, () -> customMap.replaceEntry("key", 1, -1));
    }

    @Test
    public void testU2201_subclassedSetDecidesByRemoveThenAdd() {
        // an anonymous HashSet subclass is not exactly a HashSet: the base path still refuses a duplicate
        final Supplier<Set<Integer>> subclassed = () -> new HashSet<>() {
            private static final long serialVersionUID = 1L;
        };
        final Multimap<String, Integer, Set<Integer>> sub = CommonUtil.newMultimap(HashMap::new, subclassed);
        sub.putValues("k", List.of(1, 2, 3));
        assertThrows(IllegalStateException.class, () -> sub.replaceEntry("k", 1, 3));
        assertEquals(Set.of(1, 2, 3), sub.get("k"));
        assertTrue(sub.replaceEntry("k", 1, 9));
        assertEquals(Set.of(2, 3, 9), sub.get("k"));

        // a sorted set is decided by its comparator, as before
        final Multimap<String, String, TreeSet<String>> ci = CommonUtil.newMultimap(HashMap::new, () -> new TreeSet<>(String.CASE_INSENSITIVE_ORDER));
        ci.putValues("k", List.of("a", "b"));
        assertTrue(ci.replaceEntry("k", "a", "A"));
        assertThrows(IllegalStateException.class, () -> ci.replaceEntry("k", "A", "B"));
        assertEquals(List.of("A", "b"), new ArrayList<>(ci.get("k")));
    }
}
