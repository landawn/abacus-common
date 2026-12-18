package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.Spliterator;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class MultisetBackingCountsTest {
    private final Map<String, MutableInt> counts = new LinkedHashMap<>();
    private final Multiset<String> bag = new Multiset<>(() -> counts);
    private final Set<String> keys = bag.elementSet();
    private final Set<Multiset.Entry<String>> entries = bag.entrySet();

    private void populate() {
        counts.put("missing", MutableInt.of(-2));
        bag.add("first", 3);
        counts.put(null, MutableInt.of(0));
        bag.add("last");
        counts.put("end", MutableInt.of(Integer.MIN_VALUE));
    }

    @Test
    void wrappedRepetitionsPreservePartialIncrementsAndCustomKeyLookups() {
        final ImmutableCollection<String> many = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, "x"));
        final Multiset<String> target = new Multiset<>(many);
        assertEquals(Integer.MAX_VALUE, target.getCount("x"));
        assertTrue(target.removeAllOccurrencesOf(many));
        assertThrows(IllegalArgumentException.class, () -> target.addAll(many, 2));
        assertEquals(Integer.MAX_VALUE - 1, target.getCount("x"));

        final AtomicInteger lookups = new AtomicInteger();
        final Object key = new Object() {
            @Override
            public int hashCode() {
                if (lookups.incrementAndGet() == 3) {
                    throw new IllegalStateException("third lookup");
                }
                return 11;
            }
        };
        final Multiset<Object> userKeys = new Multiset<>();
        userKeys.add(key);
        lookups.set(0);
        assertThrows(IllegalStateException.class, () -> userKeys.addAll(ImmutableCollection.wrap(Collections.nCopies(4, key)), 2));
        assertEquals(5, userKeys.getCount(key));
    }

    @Test
    void stringFormHandlesDirectSelfReferencesAndHiddenCounters() {
        final Multiset<Object> direct = new Multiset<>(IdentityHashMap.class);
        direct.add(direct, 2);
        assertEquals("{(this Collection)=2}", direct.toString());

        final IdentityHashMap<Object, MutableInt> backing = new IdentityHashMap<>();
        final Multiset<Object> shared = new Multiset<>(() -> backing);
        backing.put("hidden", MutableInt.of(-1));
        shared.add(shared);
        assertEquals("{(this Collection)=1}", shared.toString());
        shared.clear();
        shared.add(backing);
        assertEquals("{(this Map)=1}", shared.toString());
    }

    @Test
    void multisetFormatsItsOwnEntriesWhenTheBackingMapOverridesToString() {
        final Map<String, MutableInt> custom = new LinkedHashMap<>() {
            private static final long serialVersionUID = 1L;

            @Override
            public String toString() {
                return "custom map";
            }
        };
        final Multiset<String> values = new Multiset<>(() -> custom);
        values.add("a", 2);
        custom.put("absent", MutableInt.of(0));
        values.add("b");
        assertEquals("{a=2, b=1}", values.toString());
    }

    @Test
    void streamsDeduplicateEqualKeysAndEntriesWhenTheBackingMapSeparatesThem() {
        final String left = new String("same");
        final String right = new String("same");
        final Multiset<String> direct = new Multiset<>(IdentityHashMap.class);
        final Multiset<String> supplied = new Multiset<>(() -> new IdentityHashMap<>());
        final Multiset<String> wrapped = new Multiset<>(() -> Collections.synchronizedMap(new IdentityHashMap<>()));
        final Multiset<String> sorted = new Multiset<>(() -> new TreeMap<String, MutableInt>((a, b) -> Boolean.compare(a == left, b == left)));

        for (final Multiset<String> target : List.of(direct, supplied, wrapped, sorted)) {
            target.add(left);
            target.add(right);
            assertEquals(2, target.elementSet().size());
            assertEquals(2, target.entrySet().size());
            assertEquals(1, target.elementSet().stream().distinct().count());
            assertEquals(1, target.entrySet().parallelStream().distinct().count());
            target.add(right);
            assertEquals(2, target.entrySet().stream().distinct().count());
        }

        assertEquals(System.identityHashCode(left) + System.identityHashCode(right), direct.elementSet().hashCode());
        final Iterator<String> cursor = direct.elementSet().iterator();
        final String removed = cursor.next();
        cursor.remove();
        assertFalse(direct.contains(removed));
        assertTrue(direct.elementSet().removeAll(List.of("same")));
        assertTrue(direct.isEmpty());
    }

    @Test
    void addingALiveOccurrenceViewSnapshotsCountsBeforeAccessOrderChanges() {
        final Map<String, MutableInt> map = new LinkedHashMap<>(16, 0.75f, true);
        final Multiset<String> ordered = new Multiset<>(() -> map);
        ordered.add("one");
        ordered.add("two", 2);
        ordered.add("three", 3);
        final ImmutableCollection<String> view = ImmutableCollection.wrap(ordered);

        assertTrue(ordered.addAll(view, 2));
        assertEquals(List.of("one", "two", "three"), new ArrayList<>(ordered.elementSet()));
        assertEquals(List.of(3, 6, 9), map.values().stream().map(MutableInt::value).toList());
        assertTrue(N.addAll(ordered, view));
        assertEquals(List.of(6, 12, 18), map.values().stream().map(MutableInt::value).toList());
        assertEquals(36, view.size());
        assertFalse(ordered.retainAll(ordered));
        assertFalse(ordered.retainAll(ordered.elementSet()));
    }

    @Test
    void addingAnOccurrenceViewKeepsThePartialIncrementOnOverflow() {
        final Multiset<String> target = new Multiset<>();
        final ImmutableCollection<String> wrapped = ImmutableCollection.wrap(Multiset.of("key", "key", "key"));
        target.add("key", Integer.MAX_VALUE - 5);
        assertThrows(IllegalArgumentException.class, () -> target.addAll(wrapped, 2));
        assertEquals(Integer.MAX_VALUE - 1, target.getCount("key"));
        assertThrows(IllegalArgumentException.class, () -> N.addAll(target, wrapped));
        assertEquals(Integer.MAX_VALUE, target.getCount("key"));
    }

    @Test
    void removeOccurrencesReadsOnlyVisibleCountsThroughALiveView() {
        populate();
        final ImmutableCollection<String> view = ImmutableCollection.wrap(bag);
        bag.setCount("first", Integer.MAX_VALUE);
        final Multiset<String> destination = new Multiset<>();
        destination.add("first", Integer.MAX_VALUE);
        destination.add("last", 5);
        destination.add("missing");
        assertTrue(destination.removeOccurrences(view, Integer.MAX_VALUE));
        assertEquals(Multiset.of("missing"), destination);

        assertTrue(bag.removeOccurrences(view, 1));
        assertTrue(view.isEmpty());
        assertEquals(3, counts.size(), "Removing visible occurrences should leave invisible counters alone");
        assertFalse(bag.removeOccurrences(view, 7));
    }

    @Test
    void membershipAndRemovalDoNotExpandReadOnlyOccurrences() {
        final Multiset<String> many = new Multiset<>();
        final ImmutableCollection<String> view = ImmutableCollection.wrap(many);
        many.add("first", Integer.MAX_VALUE);
        many.add("last");
        final ImmutableCollection<String> copies = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, "first"));

        for (final ImmutableCollection<String> input : List.of(copies, view)) {
            bag.clear();
            bag.add("first", 3);
            bag.add("last", 2);
            assertTrue(bag.removeAllOccurrencesOf(input));
            assertEquals(input == copies ? 2 : 0, bag.size());
            assertFalse(bag.removeAllOccurrencesOf(input));
            assertFalse(bag.containsAll(input));
            bag.add("first");
            bag.add("last");
            assertTrue(bag.containsAll(input));
            assertTrue(bag.elementSet().containsAll(input));
            assertTrue(bag.removeOccurrences(input, 2));
            assertEquals(input == copies ? 3 : 0, bag.size());
        }
    }

    @Test
    void retainingFromLongListsUsesTheMembershipRuleOfTheList() {
        for (final List<Object> values : List.of(new ArrayList<>(), new java.util.LinkedList<>())) {
            values.addAll(Collections.nCopies(24, "other"));
            values.add("one");
            values.add(values); // contains("key") is well-defined, hashing the list itself recurses.
            final Multiset<String> words = Multiset.of("one", "two", "three", "one");
            for (int i = 0; i < 20; i++) {
                words.add("missing" + i);
            }
            assertTrue(words.retainAll(values));
            assertEquals(Multiset.of("one", "one"), words);
        }
    }

    @Test
    void retainingFromLongListsDoesNotHashComparatorKeys() {
        final class Key {
            private final int id;

            Key(final int id) {
                this.id = id;
            }

            @Override
            public int hashCode() {
                throw new AssertionError("List.contains and comparator keys do not use hashes");
            }
        }
        final Multiset<Key> sorted = new Multiset<>(() -> new TreeMap<Key, MutableInt>((left, right) -> Integer.compare(left.id, right.id)));
        final Key keep = new Key(1);
        sorted.add(keep, 3);
        sorted.add(new Key(2));
        for (int id = 3; id <= 20; id++) {
            sorted.add(new Key(id));
        }
        final List<Key> values = new ArrayList<>(Collections.nCopies(32, keep));
        values.add(new Key(3)); // The list compares by identity even when the receiver compares by id.
        assertTrue(sorted.retainAll(values));
        assertEquals(3, sorted.size());
        assertSame(keep, sorted.iterator().next());
    }

    @Test
    void retainingFromLongListsKeepsAllIdentityKeysAndRemovesEveryMiss() {
        final Multiset<String> distinct = new Multiset<>(IdentityHashMap.class);
        distinct.add(new String("one"));
        distinct.add(new String("one"), 2);
        distinct.add(new String("two"));
        distinct.add(new String("two"), 3);
        for (int i = 0; i < 10; i++) {
            distinct.add(new String("two"));
        }
        distinct.add(null, 4);
        final List<String> retained = new ArrayList<>(Collections.nCopies(4096, "one"));
        retained.add(null);
        assertTrue(distinct.retainAll(retained));
        assertEquals(3, distinct.countOfDistinctElements());
        assertEquals(7, distinct.size());
        assertFalse(distinct.retainAll(retained));
    }

    @Test
    void listRetentionTestsEqualityFromTheStoredKey() {
        final class Key {
            private final int id;

            Key(final int id) {
                this.id = id;
            }

            @Override
            public int hashCode() {
                return 17;
            }

            @Override
            public boolean equals(final Object obj) {
                return obj instanceof Key other && (id == -1 || id == other.id);
            }
        }
        // The probe can match any listed key, while listed keys only match themselves.
        final Multiset<Key> target = new Multiset<>(LinkedHashMap.class);
        final Key probe = new Key(-1);
        target.add(probe, 4);
        for (int i = 0; i < 12; i++) {
            target.add(new Key(i));
        }
        final List<Key> selected = new ArrayList<>(Collections.nCopies(256, new Key(2)));
        assertTrue(selected.contains(probe));
        assertTrue(target.retainAll(selected));
        assertEquals(5, target.size());
        assertSame(probe, target.iterator().next());
    }

    @Test
    void wrappedAdditionKeepsCustomMapCallbacksAndFreezesEachCount() {
        final AtomicInteger calls = new AtomicInteger();
        final Multiset<String> source = new Multiset<>(LinkedHashMap.class);
        source.add("a", 2);
        source.add("b", 4);
        final Multiset<String> dest = new Multiset<>(() -> new LinkedHashMap<String, MutableInt>() {
            private static final long serialVersionUID = 1L;

            @Override
            public MutableInt get(final Object key) {
                if (calls.incrementAndGet() == 1) {
                    source.clear();
                }
                return super.get(key);
            }
        });
        assertTrue(dest.addAll(ImmutableCollection.wrap(source), 3));
        assertTrue(source.isEmpty());
        assertEquals(6, calls.get());
        assertEquals(List.of(6, 12), dest.entrySet().stream().map(Multiset.Entry::count).toList());
    }

    @Test
    void viewsReflectOnlyPositiveCountsEvenWhenObtainedBeforeTheCountersChange() {
        populate();
        assertEquals(List.of("first", "last"), new ArrayList<>(keys));
        assertEquals(2, bag.countOfDistinctElements());
        assertEquals(2, entries.size());
        assertEquals(List.of(new Multiset.ImmutableEntry<>("first", 3), new Multiset.ImmutableEntry<>("last", 1)), new ArrayList<>(entries));
        assertEquals(0, bag.getCount("missing"));
        assertFalse(bag.contains("missing"));
        assertFalse(keys.contains(null));
        assertFalse(bag.containsAll(List.of("first", "end")));
        assertTrue(Multiset.of("first", "last").containsAll(bag));
        assertEquals(4, bag.size());
        assertEquals(4, bag.sumOfOccurrences());
        assertEquals(5, counts.size(), "Reading views must not remove entries from the supplied map");

        counts.get("first").setValue(0);
        counts.get("last").setValue(-1);
        assertTrue(keys.isEmpty());
        assertTrue(entries.isEmpty());
        assertTrue(bag.isEmpty());
        assertTrue(bag.minOccurrences().isEmpty());
        assertTrue(bag.maxOccurrences().isEmpty());
        assertTrue(bag.allMinOccurrences().isEmpty());
        assertTrue(bag.allMaxOccurrences().isEmpty());
        assertTrue(bag.applyIfNotEmpty(x -> 1).isEmpty());
        bag.acceptIfNotEmpty(x -> {
            throw new AssertionError("No positive counts");
        });
        assertEquals("{}", bag.toString());
        counts.get("end").setValue(1);
        assertEquals(Set.of("end"), keys);
        assertEquals(1, entries.size());
    }

    @Test
    void keyIteratorRemovesTheLastReturnedKeyAfterLookingPastAbsentEntries() {
        populate();
        final Iterator<String> it = keys.iterator();
        assertThrows(IllegalStateException.class, it::remove);
        assertEquals("first", it.next());
        assertTrue(it.hasNext());
        assertTrue(it.hasNext());
        it.remove();
        assertThrows(IllegalStateException.class, it::remove);
        assertFalse(counts.containsKey("first"));
        assertEquals("last", it.next());
        assertFalse(it.hasNext());
        it.remove();
        assertThrows(NoSuchElementException.class, it::next);
        assertTrue(bag.isEmpty());
        assertFalse(counts.containsKey("last"));
        assertThrows(UnsupportedOperationException.class, () -> keys.add("new"));
    }

    @Test
    void equalityConversionAndStatisticsIgnoreInvisibleCounters() {
        populate();
        final Multiset<String> expected = Multiset.of("first", "first", "first", "last");
        assertEquals(expected, bag);
        assertEquals(bag, expected);
        assertEquals(expected.hashCode(), bag.hashCode());
        assertEquals(expected.minOccurrences(), bag.minOccurrences());
        assertEquals(expected.maxOccurrences(), bag.maxOccurrences());
        assertEquals(expected.allMinOccurrences(), bag.allMinOccurrences());
        assertEquals(expected.allMaxOccurrences(), bag.allMaxOccurrences());
        assertEquals(expected.toMap(), bag.toMap());
        assertEquals(expected.toMap(), bag.toImmutableMap());
        assertEquals(expected.toMap(), bag.toMapSortedByOccurrences());
        assertEquals(expected.toMap(), bag.toMapSortedByKey(String::compareTo));
        assertEquals(expected.toMap(), bag.toMap(size -> {
            assertEquals(2, size);
            return new LinkedHashMap<>();
        }));
        assertEquals("{first=3, last=1}", bag.toString());
    }

    @Test
    void absentCountsBehaveLikeMissingKeysDuringUpdates() {
        populate();
        assertEquals(0, bag.add("end", 3));
        assertEquals(3, bag.getCount("end"));
        assertTrue(bag.setCount("missing", 0, 2));
        assertEquals(4, bag.computeIfAbsent(null, k -> 4));
        counts.get("end").setValue(-1);
        assertEquals(0, bag.computeIfPresent("end", (k, v) -> 5));
        assertEquals(2, bag.compute("end", (k, v) -> v + 2));
        counts.get("end").setValue(Integer.MIN_VALUE);
        assertEquals(3, bag.merge("end", 3, (x, y) -> 7));
        counts.get("end").setValue(Integer.MIN_VALUE);
        assertEquals(0, bag.removeAndGetCount("end", 1));
        assertEquals(0, bag.removeAllOccurrencesOf("end"));
        counts.put("end", MutableInt.of(-5));
        assertTrue(bag.addAll(Multiset.of("end", "end"), 3));
        assertEquals(6, bag.getCount("end"));
    }

    @Test
    void bulkMethodsAndCallbacksSeeOnlyTheIteratedElements() {
        populate();
        final List<String> seen = new ArrayList<>();
        bag.forEach((key, count) -> seen.add(key));
        assertEquals(List.of("first", "last"), seen);
        final AtomicInteger calls = new AtomicInteger();
        bag.updateAllOccurrences((key, count) -> {
            calls.incrementAndGet();
            assertTrue(count > 0);
            return count + 1;
        });
        assertEquals(2, calls.get());
        assertFalse(bag.removeAllOccurrencesIf((key, count) -> count <= 0));
        assertFalse(bag.removeIf(key -> key == null));
        assertFalse(bag.retainAll(List.of("first", "last")));
        assertFalse(bag.removeAllOccurrencesOf(List.of("missing")));
        final Multiset<String> target = Multiset.of("missing", "first", "end", "last");
        assertTrue(target.removeAllOccurrencesOf(bag));
        assertEquals(Set.of("missing", "end"), target.elementSet());
        assertTrue(bag.addAll(keys));
        assertEquals(Map.of("first", 5, "last", 3), bag.toMap());
    }

    public static final class AccessOrderCounts extends LinkedHashMap<String, MutableInt> {
        private static final long serialVersionUID = 1L;

        public AccessOrderCounts() {
            super(16, 0.75f, true);
        }
    }

    @Test
    void classConstructorAlsoProtectsAccessOrderedMaps() {
        final Multiset<String> ordered = new Multiset<>(AccessOrderCounts.class);
        ordered.add("a", 2);
        ordered.add("b");
        ordered.add("c", 3);
        final List<String> expected = List.of("a", "b", "c");
        final Iterator<Multiset.Entry<String>> entries = ordered.entrySet().iterator();
        assertTrue(ordered.entrySet().contains(entries.next()));
        assertEquals("b", entries.next().element());
        assertEquals(expected, new ArrayList<>(ordered.elementSet()));

        assertTrue(ordered.addAll(Collections.unmodifiableSet(ordered.elementSet())));
        assertEquals(expected, new ArrayList<>(ordered.elementSet()));
        assertEquals(Map.of("a", 3, "b", 2, "c", 4), ordered.toMap(size -> new LinkedHashMap<>()));
    }

    @Test
    void membershipChecksPreserveAccessOrderAndSelfAdditionThroughAWrappedView() {
        for (final boolean wrapped : new boolean[] { false, true }) {
            final Map<String, MutableInt> map = new LinkedHashMap<>(16, 0.75f, true);
            final Multiset<String> ordered = new Multiset<>(() -> wrapped ? Collections.synchronizedMap(map) : map);
            ordered.add("a", 2);
            map.put("absent", MutableInt.of(-3));
            ordered.add("b");
            ordered.add("c");
            final Set<String> view = Collections.unmodifiableSet(ordered.elementSet());

            assertTrue(ordered.contains(new String("a")));
            assertFalse(view.contains(new String("absent")));
            assertEquals(List.of("a", "absent", "b", "c"), new ArrayList<>(map.keySet()));
            assertTrue(ordered.containsAll(view));
            assertFalse(ordered.retainAll(view));
            for (final String key : ordered) {
                assertTrue(view.contains(key));
            }
            assertTrue(ordered.addAll(view));
            assertEquals(List.of("a", "b", "c"), new ArrayList<>(view));
            assertEquals(Map.of("a", 3, "b", 2, "c", 2), ordered.toMap());
        }
    }

    @Test
    void orderedViewsRemainOrderedAndBindAtFirstTraversal() {
        populate();
        final Spliterator<String> iterator = keys.spliterator();
        assertTrue(iterator.hasCharacteristics(Spliterator.DISTINCT | Spliterator.ORDERED));
        assertTrue(entries.spliterator().hasCharacteristics(Spliterator.DISTINCT | Spliterator.ORDERED));
        counts.put("missing", null);
        counts.put("end", MutableInt.of(2));
        final List<String> seen = new ArrayList<>();
        iterator.forEachRemaining(seen::add);
        assertEquals(List.of("first", "last", "end"), seen);
        seen.clear();
        keys.forEach(seen::add);
        assertEquals(List.of("first", "last", "end"), seen);
        assertEquals(6, bag.sumOfOccurrences());
        assertFalse(keys.contains("missing"));
        assertEquals(0, bag.add("missing", 1));
        assertEquals(1, bag.getCount("missing"));
    }

    @Test
    void entryMembershipAndEqualityDoNotReorderAnAccessOrderedMap() {
        final Map<String, MutableInt> map = new LinkedHashMap<>(16, 0.75f, true);
        final Multiset<String> ordered = new Multiset<>(() -> map);
        final Multiset<String> wrapped = new Multiset<>(() -> Collections.synchronizedMap(map));
        ordered.add("a");
        ordered.add("b", 2);
        ordered.add("c");
        for (final Multiset.Entry<String> entry : ordered.entrySet()) {
            assertTrue(ordered.entrySet().contains(entry));
            assertTrue(wrapped.entrySet().contains(new Multiset.ImmutableEntry<>(new String(entry.element()), entry.count())));
        }
        assertTrue(ordered.entrySet().containsAll(wrapped.entrySet()));
        assertEquals(ordered, wrapped);
        assertEquals(wrapped, ordered);
        assertEquals(List.of("a", "b", "c"), new ArrayList<>(map.keySet()));
        assertFalse(ordered.entrySet().contains(new Multiset.ImmutableEntry<>("b", 1)));
        assertEquals(List.of("a", "b", "c"), new ArrayList<>(map.keySet()));
    }

    @Test
    void addingThroughTwoViewsOfOneAccessOrderedMapDoesNotInvalidateTheSource() {
        final Map<String, MutableInt> map = new LinkedHashMap<>(16, 0.75f, true);
        final Multiset<String> ordered = new Multiset<>(() -> map);
        final Multiset<String> wrapped = new Multiset<>(() -> Collections.synchronizedMap(map));
        ordered.add("a");
        map.put("invisible", null);
        ordered.add("b", 2);
        ordered.add("c");
        assertTrue(ordered.addAll(wrapped));
        assertTrue(wrapped.addAll(ordered, 2));
        assertEquals(Map.of("a", 6, "b", 12, "c", 6), ordered.toMap());
    }

    @Test
    void suppliedViewsPreserveIdentityAndComparatorMembership() {
        final String a = new String("same");
        final String b = new String("same");
        final Map<String, MutableInt> identity = new IdentityHashMap<>();
        final Multiset<String> separate = new Multiset<>(identity);
        identity.put(a, MutableInt.of(0));
        identity.put(b, MutableInt.of(2));
        assertFalse(separate.elementSet().contains(a));
        assertSame(b, separate.elementSet().iterator().next());
        assertEquals(2, separate.getCount(b));
        assertFalse(separate.elementSet().remove(a));
        assertEquals(2, separate.getCount(b));

        final Map<String, MutableInt> sorted = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        final Multiset<String> folded = new Multiset<>(() -> sorted);
        sorted.put("A", MutableInt.of(-1));
        sorted.put("B", MutableInt.of(1));
        assertFalse(folded.contains("a"));
        assertTrue(folded.elementSet().contains("b"));
        assertTrue(folded.elementSet().remove("b"));
        assertTrue(folded.isEmpty());
    }

    @Test
    void checkedAccessOrderMapDoesNotMoveAKeyDuringMembershipChecks() {
        final Map<String, MutableInt> raw = new LinkedHashMap<>(16, 0.75f, true);
        final Map<String, MutableInt> checked = Collections.checkedMap(raw, String.class, MutableInt.class);
        final Multiset<String> ordered = new Multiset<>(() -> checked);
        final Multiset<String> alias = new Multiset<>(() -> raw);
        ordered.add("a", 2);
        ordered.add("b");
        ordered.add("c", 3);

        final Iterator<String> active = ordered.elementSet().iterator();
        assertEquals("a", active.next());
        assertTrue(ordered.contains(new String("a")));
        assertTrue(ordered.elementSet().containsAll(List.of("b", "a")));
        assertTrue(ordered.entrySet().contains(new Multiset.ImmutableEntry<>("b", 1)));
        assertEquals(alias, ordered);
        assertEquals(ordered, alias);
        assertEquals("b", active.next());
        assertEquals(List.of("a", "b", "c"), new ArrayList<>(raw.keySet()));
        assertTrue(ordered.elementSet().containsAll(ordered.elementSet()));
        assertTrue(ordered.elementSet().containsAll(Collections.emptyList()));
        assertTrue(ordered.spliterator().hasCharacteristics(Spliterator.ORDERED));
        assertTrue(ordered.elementSet().spliterator().hasCharacteristics(Spliterator.ORDERED));
        assertTrue(ordered.entrySet().spliterator().hasCharacteristics(Spliterator.ORDERED));

        // An explicit count lookup still performs a map access.
        assertEquals(2, ordered.getCount("a"));
        assertEquals(List.of("b", "c", "a"), new ArrayList<>(raw.keySet()));
    }

    @Test
    void checkedAndReversedViewsCanAddCountsToTheirBackingMap() {
        for (final boolean reversed : new boolean[] { false, true }) {
            final LinkedHashMap<String, MutableInt> raw = new LinkedHashMap<>(16, 0.75f, true);
            final Map<String, MutableInt> checked = Collections.checkedMap(reversed ? raw.reversed() : raw, String.class, MutableInt.class);
            final Multiset<String> ordered = new Multiset<>(() -> Collections.synchronizedMap(checked));
            final Multiset<String> alias = new Multiset<>(() -> raw);
            ordered.add("a");
            raw.put("absent", MutableInt.of(-3));
            ordered.add("b", 2);
            ordered.add("c");
            assertFalse(ordered.contains("missing"));
            assertFalse(ordered.contains(new String("absent")));
            assertTrue(ordered.addAll(Collections.unmodifiableSet(ordered.elementSet())));
            assertTrue(ordered.addAll(alias));
            assertTrue(alias.addAll(ordered));
            assertEquals(Map.of("a", 8, "b", 12, "c", 8), ordered.toMap());
        }
    }

    @Test
    void removingAnInvisibleKeyFromTheViewLeavesTheActiveCursorValid() {
        populate();
        final Iterator<String> active = keys.iterator();
        assertEquals("first", active.next());
        assertFalse(keys.remove("end"));
        assertEquals("last", active.next());
        active.remove();
        assertThrows(IllegalStateException.class, active::remove);
        assertFalse(active.hasNext());
        assertEquals(Set.of("first"), keys);
        keys.clear();
        assertTrue(bag.isEmpty());
        assertTrue(counts.isEmpty());
    }

    // The default spliterators of these abstract views make no order guarantee.
    // A lookup can still move an entry in the underlying map.
    private static Map<String, MutableInt> hideOrder(final Map<String, MutableInt> delegate) {
        return new AbstractMap<>() {
            @Override
            public MutableInt put(final String key, final MutableInt value) {
                return delegate.put(key, value);
            }

            @Override
            public boolean containsKey(final Object key) {
                return delegate.containsKey(key);
            }

            @Override
            public MutableInt get(final Object key) {
                return delegate.get(key);
            }

            @Override
            public Set<Entry<String, MutableInt>> entrySet() {
                return new AbstractSet<>() {
                    @Override
                    public int size() {
                        return delegate.size();
                    }

                    @Override
                    public Iterator<Entry<String, MutableInt>> iterator() {
                        return delegate.entrySet().iterator();
                    }

                    @Override
                    public boolean contains(final Object entry) {
                        return delegate.entrySet().contains(entry);
                    }
                };
            }
        };
    }

    @Test
    void aMapCanReorderOnLookupWithoutAdvertisingAnEncounterOrder() {
        final Map<String, MutableInt> raw = new LinkedHashMap<>(16, 0.75f, true);
        final Multiset<String> ordered = new Multiset<>(() -> hideOrder(raw));
        ordered.addAll(List.of("a", "b", "c"));

        final Iterator<String> active = ordered.elementSet().iterator();
        assertEquals("a", active.next());
        assertTrue(ordered.contains("a"));
        assertTrue(ordered.containsAll(List.of("a", "b")));
        assertEquals("b", active.next());
        assertTrue(ordered.addAll(Collections.unmodifiableSet(ordered.elementSet())));
        assertEquals(Map.of("a", 2, "b", 2, "c", 2), ordered.toMap(size -> new LinkedHashMap<>()));
    }

    @Test
    void wrappedIdentityMapsCompareKeysByIdentityAndCountersByValue() {
        final String left = new String("item");
        final String right = new String("item");
        final Multiset<String> first = new Multiset<>(() -> hideOrder(new IdentityHashMap<>()));
        final Multiset<String> second = new Multiset<>(() -> hideOrder(new IdentityHashMap<>()));
        first.add(left);
        first.add(right, 2);
        second.add(left);
        second.add(right, 2);

        assertEquals(first, second);
        assertEquals(first.entrySet(), second.entrySet());
        assertTrue(first.entrySet().contains(new Multiset.ImmutableEntry<>(left, 1)));
        assertFalse(first.entrySet().contains(new Multiset.ImmutableEntry<>(right, 1)));
        assertFalse(first.entrySet().contains(new Multiset.ImmutableEntry<>(new String("item"), 1)));
        second.add(left);
        assertNotEquals(first, second);
    }

    @Test
    void suppliedKeyViewsCheckEachCompactCandidateOnlyOnce() {
        final AtomicInteger probes = new AtomicInteger();
        final Object key = new Object() {
            @Override
            public int hashCode() {
                probes.incrementAndGet();
                return 13;
            }
        };
        final Multiset<Object> many = new Multiset<>();
        many.add(key, 1024);
        final Multiset<Object> target = new Multiset<>(() -> new LinkedHashMap<>(16, 0.75f, true));
        target.add(key, 1024);

        probes.set(0);
        assertTrue(target.elementSet().containsAll(target));
        assertTrue(target.elementSet().containsAll(many));
        assertTrue(target.elementSet().containsAll(Collections.nCopies(1024, key)));
        assertTrue(probes.get() < 10, "Checking repeated references must not expand every occurrence");
    }
}
