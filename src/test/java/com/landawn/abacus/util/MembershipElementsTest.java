package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

class MembershipElementsTest extends TestBase {
    @Test
    void largeListViewsAvoidPairwiseMembershipScans() {
        final AtomicInteger comparisons = new AtomicInteger();
        record Key(int id, AtomicInteger comparisons) {
            @Override
            public int hashCode() {
                return id;
            }

            @Override
            public boolean equals(final Object other) {
                comparisons.incrementAndGet();
                return other instanceof Key key && id == key.id;
            }
        }

        final List<Key> keys = new ArrayList<>();
        final List<Key> probes = new ArrayList<>();
        for (int i = 0; i < 128; i++) {
            keys.add(new Key(i, comparisons));
            probes.add(new Key(i + 128, comparisons));
        }
        final List<Key> cow = new CopyOnWriteArrayList<>(keys);
        for (final List<Key> view : List.of(keys.subList(1, 128), cow.subList(1, 128), Collections.checkedList(keys, Key.class),
                Collections.synchronizedList(keys), Collections.checkedList(cow, Key.class), Collections.synchronizedList(cow.subList(1, 128)))) {
            final List<Key> values = probes.subList(0, 100);
            comparisons.set(0);
            assertFalse(N.containsAny(view, values));
            assertTrue(N.containsNone(values, view));
            assertTrue(N.disjoint(view, values));
            assertTrue(comparisons.get() < 1000, view.getClass()::getName);
            values.set(99, new Key(127, comparisons));
            assertTrue(N.containsAny(view, values));
            assertFalse(N.containsNone(values, view));
            assertFalse(N.disjoint(view, values));
            values.set(99, new Key(227, comparisons));
        }
    }

    @Test
    void repeatedProbesRespectMembershipThroughWrappers() {
        final List<String> insensitive = new ArrayList<>(Collections.nCopies(32, "key")) {
            @Override
            public boolean contains(final Object value) {
                return value instanceof String text && super.contains(text.toLowerCase(java.util.Locale.ROOT));
            }
        };
        final List<String> probes = Collections.nCopies(24, "KEY");
        for (final List<String> view : List.of(Collections.checkedList(insensitive, String.class), Collections.synchronizedList(insensitive))) {
            assertTrue(N.containsAny(view, probes));
            assertFalse(N.containsNone(view, probes));
            assertFalse(N.disjoint(view, probes));
        }
    }

    @Test
    void membershipWorkDependsOnDistinctKeys() throws Exception {
        final AtomicInteger hashes = new AtomicInteger();
        final Object key = new Object() {
            @Override
            public int hashCode() {
                hashes.incrementAndGet();
                return 31;
            }
        };
        final Multiset<Object> requested = new Multiset<>(LinkedHashMap.class);
        requested.add(key, 10_000);
        requested.add(null, 100);
        final List<Object> values = Arrays.asList(key, null);
        final Set<Object> absent = Collections.singleton(new Object());
        final Set<Object> other = N.newHashSet(absent);
        final Iterable<Object> iterable = values::iterator;

        assertEquals(values, new ArrayList<>(N.newLinkedHashSet(requested)));
        assertEquals(N.newHashSet(values), N.newHashSet(requested));
        assertTrue(N.containsAll(values.iterator(), requested));
        assertTrue(N.containsAll(iterable, requested));
        assertTrue(N.containsAll(N.newHashSet(values), requested));
        assertTrue(N.containsNone(other, requested));
        assertFalse(N.containsAny((Iterable<?>) requested, other));
        assertTrue(N.disjoint(other, requested));
        assertTrue(N.disjoint(requested, other));
        assertEquals(values, N.excludeAll(values, absent));
        assertTrue(N.excludeAll(values, requested).isEmpty());
        assertEquals(N.newHashSet(values), N.excludeAllToSet(requested, List.of("x", "y")));
        assertTrue(N.excludeAllToSet(values, requested).isEmpty());
        assertTrue(Seq.of(key, null).containsAll(requested));
        assertTrue(Seq.of(key).containsAny(requested));
        assertTrue(Seq.of(new Object()).containsNone(requested));
        assertEquals(10_100, requested.size());
        assertTrue(hashes.get() < 100, "Repeated occurrences were hashed separately");
    }

    @Test
    void repeatedBuiltInKeysUseTheReceiversMembershipRule() {
        final List<String> many = Collections.nCopies(Integer.MAX_VALUE, "key");
        final List<String> reversed = ImmutableList.wrap(many).reversed();
        for (final List<String> copies : List.of(many, reversed)) {
            for (final Collection<String> receiver : List.of(new ArrayList<>(List.of("key")), Arrays.asList(null, "key"), Collections.singletonList("key"),
                    List.of("key"), List.of("a", "key", "b"), new HashSet<>(Set.of("key")), Set.of("a", "key"), Set.of("a", "b", "key"), many)) {
                assertTrue(N.containsAll(receiver, copies));
                assertTrue(N.containsAll((Iterable<?>) receiver, copies));
                assertTrue(N.containsAny(receiver, copies));
                assertFalse(N.disjoint(receiver, copies));
            }

            for (final Set<String> absent : List.of(Set.of("absent"), Set.of("one", "two"), new HashSet<>(Set.of("other")))) {
                assertTrue(N.containsNone(absent, copies));
                assertFalse(N.containsAny(copies, absent));
                assertTrue(N.containsNone((Iterable<?>) copies, absent));
                assertTrue(N.disjoint(copies, absent));
                assertTrue(N.disjoint(absent, copies));
            }
        }

        final List<String> nulls = Collections.nCopies(Integer.MAX_VALUE, null);
        final Set<String> noNulls = Set.of("a", "b");
        assertTrue(N.containsAll(Arrays.asList("key", null), nulls));
        assertFalse(N.containsAll(noNulls, nulls));
        assertTrue(N.containsNone(noNulls, nulls));
        assertThrows(NullPointerException.class, () -> N.disjoint(noNulls, nulls));
    }

    @Test
    void repeatedMembershipDoesNotSkipObservableProbes() {
        final List<String> copies = Collections.nCopies(131, "key");
        final AtomicInteger calls = new AtomicInteger();
        final Set<String> caller = new HashSet<>() {
            @Override
            public boolean containsAll(final Collection<?> values) {
                assertSame(copies, values);
                return super.containsAll(values);
            }

            @Override
            public boolean contains(final Object value) {
                calls.incrementAndGet();
                return super.contains(value);
            }
        };

        caller.add("key");
        assertTrue(N.containsAll(caller, copies));
        assertEquals(copies.size(), calls.getAndSet(0));
        caller.clear();
        caller.add("other");
        assertTrue(N.disjoint(copies, caller));
        assertEquals(copies.size(), calls.getAndSet(0));

        final Set<String> insensitive = new TreeSet<>((a, b) -> {
            calls.incrementAndGet();
            return a.compareToIgnoreCase(b);
        });
        insensitive.add("KEY");
        calls.set(0);
        assertTrue(N.containsAll(insensitive, copies));
        assertEquals(copies.size(), calls.getAndSet(0));

        final Object resident = new Object() {
            @Override
            public int hashCode() {
                return System.identityHashCode(this);
            }

            @Override
            public boolean equals(final Object other) {
                calls.incrementAndGet();
                return this == other;
            }
        };
        final Set<Object> pair = Set.of(new Object(), resident);
        calls.set(0);
        for (final String key : copies) {
            assertFalse(pair.contains(key));
        }
        final int expected = calls.getAndSet(0);
        assertTrue(N.containsNone(pair, copies));
        assertEquals(expected, calls.getAndSet(0));

        final Object key = new Object() {
            @Override
            public int hashCode() {
                calls.incrementAndGet();
                return 17;
            }
        };
        final Set<Object> present = new HashSet<>(Set.of(key));
        calls.set(0);
        assertTrue(N.containsAll(present, Collections.nCopies(copies.size(), key)));
        assertEquals(copies.size(), calls.get());
    }

    @Test
    void listExclusionsExpandOnlyRetainedKeys() {
        final Multiset<String> values = new Multiset<>(LinkedHashMap.class);
        values.add("first", 2);
        values.add("skip", Integer.MAX_VALUE);
        values.add(null, 2);
        values.add("last");
        final List<String> expected = Arrays.asList("first", "first", null, null, "last");
        assertEquals(expected, N.exclude(values, "skip"));
        assertEquals(expected, N.excludeAll(values, List.of("skip")));
        assertEquals(expected, N.excludeAll(values, List.of("skip", "absent")));
        final Set<String> excluded = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        excluded.add("SKIP");
        assertEquals(expected, N.excludeAll(values, excluded));
        assertEquals(Integer.MAX_VALUE, values.size());
    }

    @Test
    void sortedAndConcurrentCopiesVisitEachKeyOnce() {
        final AtomicInteger calls = new AtomicInteger();
        record Key(int id, AtomicInteger calls) implements Comparable<Key> {
            @Override
            public int compareTo(final Key other) {
                calls.incrementAndGet();
                return Integer.compare(id, other.id);
            }

            @Override
            public int hashCode() {
                calls.incrementAndGet();
                return id;
            }
        }

        final Key key = new Key(1, calls);
        final Multiset<Key> values = new Multiset<>();
        values.add(key, 10_000);
        assertEquals(Set.of(key), N.newTreeSet(values));
        assertEquals(Set.of(key), N.newConcurrentHashSet(values));
        assertTrue(calls.get() < 20);
    }

    @Test
    void keepReceiverEqualityAndCopyInEncounterOrder() {
        final String first = new String("key");
        final String second = new String("key");
        final Multiset<String> requested = new Multiset<>(IdentityHashMap.class);
        requested.add(first, 40);
        requested.add(second, 10);
        final Set<String> identity = Collections.newSetFromMap(new IdentityHashMap<>());
        identity.add(first);
        assertFalse(N.containsAll(identity, requested));
        assertEquals(1, N.newHashSet(requested).size());
        final Collection<String> insensitive = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        insensitive.add("KEY");
        assertTrue(N.containsAll(insensitive, requested));
        assertTrue(N.containsAny(insensitive, requested));
        assertFalse(N.disjoint(insensitive, requested));
        N.newLinkedHashSet(requested).clear();
        assertEquals(50, requested.size());
    }
}
