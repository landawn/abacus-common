package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractCollection;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.SequencedMap;
import java.util.Set;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class CollectionsWave3CFixTest extends TestBase {

    private enum Color {
        RED, GREEN, BLUE
    }

    private static final class CountingTreeMap<K, V> extends TreeMap<K, V> {
        private static final long serialVersionUID = 1L;
        int entrySetCalls;
        int keySetCalls;

        CountingTreeMap(final Comparator<? super K> comparator) {
            super(comparator);
        }

        @Override
        public Set<Map.Entry<K, V>> entrySet() {
            entrySetCalls++;
            return super.entrySet();
        }

        @Override
        public Set<K> keySet() {
            keySetCalls++;
            return super.keySet();
        }
    }

    private static final class SequencedMapWithUnorderedViews<K, V> extends AbstractMap<K, V> implements SequencedMap<K, V> {
        private final LinkedHashMap<K, V> delegate;

        SequencedMapWithUnorderedViews(final LinkedHashMap<K, V> delegate) {
            this.delegate = delegate;
        }

        @Override
        public Set<Entry<K, V>> entrySet() {
            return new AbstractSet<>() {
                @Override
                public Iterator<Entry<K, V>> iterator() {
                    return delegate.entrySet().iterator();
                }

                @Override
                public int size() {
                    return delegate.size();
                }
            };
        }

        @Override
        public Set<K> keySet() {
            return new AbstractSet<>() {
                @Override
                public Iterator<K> iterator() {
                    return delegate.keySet().iterator();
                }

                @Override
                public int size() {
                    return delegate.size();
                }
            };
        }

        @Override
        public V put(final K key, final V value) {
            return delegate.put(key, value);
        }

        @Override
        public SequencedMap<K, V> reversed() {
            return delegate.reversed();
        }
    }

    private static final class OrderedEntrySetUnorderedKeySetMap<K, V> extends AbstractMap<K, V> {
        private final LinkedHashMap<K, V> delegate;

        OrderedEntrySetUnorderedKeySetMap(final LinkedHashMap<K, V> delegate) {
            this.delegate = delegate;
        }

        @Override
        public Set<Entry<K, V>> entrySet() {
            return delegate.entrySet();
        }

        @Override
        public Set<K> keySet() {
            return new AbstractSet<>() {
                @Override
                public Iterator<K> iterator() {
                    return delegate.keySet().iterator();
                }

                @Override
                public int size() {
                    return delegate.size();
                }
            };
        }

        @Override
        public V put(final K key, final V value) {
            return delegate.put(key, value);
        }
    }

    // #33: ListMultimap#copyIntoImmutableMap preserves reversed order of owning ReverseImmutableList on prefilled opaque target maps.
    @Test
    public void testListMultimapCopyIntoImmutableMapPreservesReverseImmutableListOrder() {
        final ImmutableList<Integer> reversed = ImmutableList.of(1, 2, 3).reversed();
        final Map<String, List<Integer>> backing = new LinkedHashMap<>();
        backing.put("a", reversed);
        backing.put("b", ImmutableList.of(4, 5));
        backing.put("c", reversed);

        final ListMultimap<String, Integer> mm = ListMultimap.wrap(backing);
        final Map<String, ImmutableList<Integer>> target = Collections.synchronizedMap(new LinkedHashMap<>());
        target.put("a", ImmutableList.empty());
        target.put("b", ImmutableList.empty());
        target.put("c", ImmutableList.empty());

        final ImmutableMap<String, ImmutableList<Integer>> result = mm.toImmutableMap(n -> target);
        assertEquals(List.of(3, 2, 1), result.get("a"));
        assertEquals(List.of(1, 2, 3), result.get("a").reversed());
        assertNotSame(reversed, result.get("a"));
        assertEquals(List.of(4, 5), result.get("b"));
        assertEquals(List.of(3, 2, 1), result.get("c"));
        assertNotSame(result.get("a"), result.get("c"));

        // Prefilled opaque comparator map must still reject merging keys mapped to ReverseImmutableList.
        final Map<String, List<Integer>> collidingBacking = new LinkedHashMap<>();
        collidingBacking.put("a", ImmutableList.of(1, 2).reversed());
        collidingBacking.put("A", ImmutableList.of(3, 4).reversed());
        final ListMultimap<String, Integer> colliding = ListMultimap.wrap(collidingBacking);
        final Map<String, ImmutableList<Integer>> opaqueCaseInsensitive = Collections
                .synchronizedMap(new TreeMap<String, ImmutableList<Integer>>(String.CASE_INSENSITIVE_ORDER));
        opaqueCaseInsensitive.put("a", ImmutableList.empty());
        opaqueCaseInsensitive.put("other", ImmutableList.empty());

        assertThrows(IllegalArgumentException.class, () -> colliding.toImmutableMap(n -> opaqueCaseInsensitive));
    }

    // #81: Multimap.snapshot unwraps ImmutableCollection.wrap(...) around nCopies and saturated Multiset.
    @Test
    public void testMultimapReplaceValuesUnwrapsImmutableWrappedCompactCollections() {
        final Multiset<String> saturated = new Multiset<>();
        saturated.add("a", Integer.MAX_VALUE);
        saturated.add("b", 1);

        final ImmutableCollection<String> wrappedCopies = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, "x"));
        final ImmutableCollection<String> wrappedMultiset = ImmutableCollection.wrap(saturated);

        final SetMultimap<String, String> setMap = N.newSetMultimap();
        setMap.put("k1", "old1");
        setMap.put("k2", "old2");

        assertTrue(setMap.replaceValues("k1", wrappedCopies));
        assertEquals(Set.of("x"), setMap.get("k1"));

        assertTrue(setMap.replaceValuesIf(k -> true, wrappedMultiset));
        assertEquals(Set.of("a", "b"), setMap.get("k1"));
        assertEquals(Set.of("a", "b"), setMap.get("k2"));

        assertTrue(setMap.replaceValuesIf(k -> "k2".equals(k), wrappedCopies));
        assertEquals(Set.of("x"), setMap.get("k2"));

        // List targets must report ArithmeticException (not OOM / IllegalStateException from toArray) and roll back.
        final ListMultimap<String, String> listMap = N.newListMultimap();
        listMap.put("k", "orig");

        final IllegalStateException copiesFailure = assertThrows(IllegalStateException.class, () -> listMap.replaceValues("k", wrappedCopies));
        assertTrue(copiesFailure.getCause() instanceof ArithmeticException);
        assertEquals(List.of("orig"), listMap.get("k"));

        final IllegalStateException multisetFailure = assertThrows(IllegalStateException.class, () -> listMap.replaceValues("k", wrappedMultiset));
        assertTrue(multisetFailure.getCause() instanceof ArithmeticException);
        assertEquals(List.of("orig"), listMap.get("k"));

        // Multiset targets preserve full counts in O(distinct).
        final Multimap<String, String, Multiset<String>> bagMap = N.newMultimap(HashMap::new, Multiset::new);
        bagMap.put("k", "orig");

        assertTrue(bagMap.replaceValues("k", wrappedMultiset));
        assertEquals(Integer.MAX_VALUE, bagMap.get("k").getCount("a"));
        assertEquals(1, bagMap.get("k").getCount("b"));

        assertTrue(bagMap.replaceValues("k", wrappedCopies));
        assertEquals(Integer.MAX_VALUE, bagMap.get("k").getCount("x"));
        assertEquals(1, bagMap.get("k").countOfDistinctElements());
    }

    // #123: replacementFailure removes an emptied key before calling Strings.lenientFormat (user toString()).
    @Test
    public void testReplacementFailureEvictsEmptiedKeyBeforeFormattingError() {
        final AssertionError toStringError = new AssertionError("boom toString");
        final Object badKey = new Object() {
            @Override
            public String toString() {
                throw toStringError;
            }
        };

        final IllegalArgumentException rejected = new IllegalArgumentException("rejected");
        final UnsupportedOperationException rollback = new UnsupportedOperationException("rollback");
        final Set<String> rejectingSet = new LinkedHashSet<>() {
            private static final long serialVersionUID = 1L;
            private boolean failed;

            @Override
            public boolean add(final String element) {
                if ("bad".equals(element)) {
                    failed = true;
                    throw rejected;
                }
                if (failed) {
                    throw rollback;
                }
                return super.add(element);
            }
        };
        rejectingSet.add("old");

        final Map<Object, Set<String>> backing = new HashMap<>();
        backing.put(badKey, rejectingSet);
        final SetMultimap<Object, String> mm = SetMultimap.wrap(backing);

        final AssertionError thrown = assertThrows(AssertionError.class, () -> mm.replaceEntry(badKey, "old", "bad"));
        assertSame(toStringError, thrown);
        assertFalse(mm.containsKey(badKey));
        assertTrue(mm.isEmpty());
        assertEquals(List.of(rejected, rollback), Arrays.asList(thrown.getSuppressed()));

        // Also test via replaceValues / replaceFromSnapshot when cleanup itself throws while toString() throws Error.
        final AssertionError toStringError2 = new AssertionError("boom toString 2");
        final Object badKey2 = new Object() {
            @Override
            public String toString() {
                throw toStringError2;
            }
        };
        final IllegalArgumentException rejected2 = new IllegalArgumentException("rejected2");
        final IllegalStateException rollback2 = new IllegalStateException("rollback2");
        final UnsupportedOperationException cleanup2 = new UnsupportedOperationException("cleanup2");
        final List<String> brokenList = new ArrayList<>() {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean addAll(final Collection<? extends String> c) {
                if (c.contains("bad")) {
                    throw rejected2;
                }
                throw rollback2;
            }
        };
        brokenList.add("old");
        final Map<Object, List<String>> brokenBacking = new HashMap<>() {
            private static final long serialVersionUID = 1L;

            @Override
            public List<String> remove(final Object key) {
                throw cleanup2;
            }
        };
        brokenBacking.put(badKey2, brokenList);
        final ListMultimap<Object, String> listMm = ListMultimap.wrap(brokenBacking);

        final AssertionError thrown2 = assertThrows(AssertionError.class, () -> listMm.replaceValues(badKey2, List.of("bad")));
        assertSame(toStringError2, thrown2);
        assertEquals(List.of(rejected2, rollback2, cleanup2), Arrays.asList(thrown2.getSuppressed()));
    }

    // #151: BooleanList.batchRemove and containsAll use O(1) elementData identity instead of O(n) prefixMatches scan.
    @Test
    public void testBooleanListContainsAllAndBatchRemoveWithSharedAndDistinctArrays() {
        final int n = 100_000;
        final boolean[] raw = new boolean[n];
        for (int i = 0; i < n; i++) {
            raw[i] = (i & 1) == 0;
        }

        final BooleanList mixed = BooleanList.of(raw.clone());
        final BooleanList mixedCopy = mixed.copy();

        assertTrue(mixed.containsAll(mixed));
        assertTrue(mixed.containsAll(mixedCopy));
        assertFalse(mixed.retainAll(mixedCopy));
        assertEquals(n, mixed.size());

        // Shared backing array views (different sizes)
        final boolean[] shared = { true, false, true, true, false };
        final BooleanList longer = BooleanList.of(shared, 5);
        final BooleanList shorter = BooleanList.of(shared, 3);
        assertTrue(longer.containsAll(shorter));
        assertTrue(shorter.containsAll(longer));

        final boolean[] allTrueShared = { true, true, true, true };
        final BooleanList prefixTrue = BooleanList.of(allTrueShared, 2);
        final BooleanList fullTrue = BooleanList.of(allTrueShared, 4);
        assertTrue(fullTrue.containsAll(prefixTrue));
        assertFalse(prefixTrue.retainAll(fullTrue));
        assertEquals(2, prefixTrue.size());
        assertTrue(prefixTrue.removeAll(fullTrue));
        assertTrue(prefixTrue.isEmpty());

        // Shared backing array where size > c.size and c is uniform
        final boolean[] sharedMixed = { true, true, false, true };
        final BooleanList viewAll = BooleanList.of(sharedMixed, 4);
        final BooleanList viewTrueOnly = BooleanList.of(sharedMixed, 2);
        assertTrue(viewAll.retainAll(viewTrueOnly));
        assertEquals(BooleanList.of(true, true, true), viewAll);

        // Distinct uniform vs mixed
        final BooleanList onlyTrue = BooleanList.of(true, true, true);
        final BooleanList onlyFalse = BooleanList.of(false, false);
        assertFalse(onlyTrue.containsAll(onlyFalse));
        assertTrue(mixedCopy.containsAll(onlyTrue));
        assertTrue(mixedCopy.containsAll(onlyFalse));

        assertTrue(mixedCopy.removeAll(mixed.copy()));
        assertTrue(mixedCopy.isEmpty());

        // intersection / difference / symmetricDifference still work with prefixMatches
        final BooleanList a = BooleanList.of(true, false, true, false);
        final BooleanList b = BooleanList.of(true, false);
        assertEquals(BooleanList.of(true, false), a.intersection(b));
        assertEquals(BooleanList.of(true, false), a.difference(b));
        assertEquals(BooleanList.of(true, false), a.symmetricDifference(b));
    }

    // #153: Multimap.replaceNonListEntry avoids O(n) Multiset.elementSet() copy on count-1 entries.
    @Test
    public void testReplaceEntryOnMultisetRestoresStoredKeyWithoutCopyingElementSet() {
        // 1. NavigableMap (TreeMap): O(log n) via ceilingKey, zero entrySet/keySet calls.
        final CountingTreeMap<String, MutableInt> countingTree = new CountingTreeMap<>(String.CASE_INSENSITIVE_ORDER);
        final Multiset<String> treeBag = new Multiset<>(() -> countingTree);
        final String storedRed = new String("Red");
        treeBag.add(storedRed);
        treeBag.add("Blue", Integer.MAX_VALUE);
        for (int i = 0; i < 50; i++) {
            treeBag.add("Item" + i);
        }

        final Map<String, Multiset<String>> treeBacking = new HashMap<>();
        treeBacking.put("k", treeBag);
        final Multimap<String, String, Multiset<String>> treeMm = new Multimap<>(treeBacking,
                () -> new Multiset<String>(() -> new TreeMap<String, MutableInt>(String.CASE_INSENSITIVE_ORDER)));

        countingTree.entrySetCalls = 0;
        countingTree.keySetCalls = 0;
        final IllegalStateException treeOverflow = assertThrows(IllegalStateException.class, () -> treeMm.replaceEntry("k", "RED", "blue"));
        assertTrue(treeOverflow.getCause() instanceof IllegalArgumentException);
        assertEquals(0, countingTree.entrySetCalls);
        assertEquals(0, countingTree.keySetCalls);
        assertSame(storedRed, countingTree.ceilingKey("RED"));

        assertTrue(treeMm.replaceEntry("k", "RED", "Green"));
        assertEquals(0, countingTree.entrySetCalls);
        assertEquals(0, countingTree.keySetCalls);
        assertEquals(0, treeBag.getCount("Red"));
        assertEquals(1, treeBag.getCount("Green"));

        // 2. LinkedHashMap: overflow preserves both stored representative and insertion order.
        final Multimap<String, String, Multiset<String>> linkedMm = N.newMultimap(HashMap::new,
                () -> new Multiset<String>(() -> new LinkedHashMap<String, MutableInt>()));
        final String storedOld = new String("old");
        linkedMm.put("k", storedOld);
        linkedMm.put("k", "mid");
        linkedMm.get("k").add("full", Integer.MAX_VALUE);

        final IllegalStateException linkedOverflow = assertThrows(IllegalStateException.class, () -> linkedMm.replaceEntry("k", new String("old"), "full"));
        assertTrue(linkedOverflow.getCause() instanceof IllegalArgumentException);
        assertEquals(List.of("old", "mid", "full"), new ArrayList<>(linkedMm.get("k").elementSet()));
        assertSame(storedOld, linkedMm.get("k").elementSet().iterator().next());

        // Equal key replacement replaces stored representative on count 1.
        final String replacementEqual = new String("old");
        assertTrue(linkedMm.replaceEntry("k", new String("old"), replacementEqual));
        assertSame(replacementEqual, linkedMm.get("k").elementSet().stream().filter("old"::equals).findFirst().orElseThrow());

        // 3. ConcurrentHashMap: null newValue rejected without losing stored key.
        final Multimap<String, String, Multiset<String>> chmMm = N.newMultimap(HashMap::new,
                () -> new Multiset<String>(() -> new ConcurrentHashMap<String, MutableInt>()));
        final String storedChm = new String("only");
        chmMm.put("k", storedChm);
        final IllegalStateException chmNpe = assertThrows(IllegalStateException.class, () -> chmMm.replaceEntry("k", new String("only"), null));
        assertTrue(chmNpe.getCause() instanceof NullPointerException);
        assertSame(storedChm, chmMm.get("k").elementSet().iterator().next());

        // 4. IdentityHashMap: preserves exact reference on failure and ignores non-identical equal lookup.
        final Multimap<String, String, Multiset<String>> idMm = N.newMultimap(HashMap::new,
                () -> new Multiset<String>(() -> new IdentityHashMap<String, MutableInt>()));
        final String idStored = new String("same");
        final String idFull = new String("same");
        idMm.put("k", idStored);
        idMm.get("k").add(idFull, Integer.MAX_VALUE);
        assertFalse(idMm.replaceEntry("k", new String("same"), "other"));
        assertThrows(IllegalStateException.class, () -> idMm.replaceEntry("k", idStored, idFull));
        assertEquals(1, idMm.get("k").getCount(idStored));

        // 5. EnumMap: null newValue throws and restores enum constant.
        final Multimap<String, Color, Multiset<Color>> enumMm = N.newMultimap(HashMap::new,
                () -> new Multiset<Color>(() -> new EnumMap<Color, MutableInt>(Color.class)));
        enumMm.put("k", Color.RED);
        final IllegalStateException enumNpe = assertThrows(IllegalStateException.class, () -> enumMm.replaceEntry("k", Color.RED, null));
        assertTrue(enumNpe.getCause() instanceof NullPointerException);
        assertEquals(1, enumMm.get("k").getCount(Color.RED));

        // 6. Opaque wrapped comparator map still restores stored representative via fallback.
        final Multimap<String, String, Multiset<String>> opaqueMm = N.newMultimap(HashMap::new,
                () -> new Multiset<String>(() -> Collections.synchronizedMap(new TreeMap<String, MutableInt>(String.CASE_INSENSITIVE_ORDER))));
        final String storedOpaque = new String("Alpha");
        opaqueMm.put("k", storedOpaque);
        opaqueMm.get("k").add("Beta", Integer.MAX_VALUE);
        assertThrows(IllegalStateException.class, () -> opaqueMm.replaceEntry("k", "ALPHA", "beta"));
        assertSame(storedOpaque, opaqueMm.get("k").elementSet().stream().filter("Alpha"::equalsIgnoreCase).findFirst().orElseThrow());

        // 7. HashMap bulk replacement of count-1 entries stays fast (O(1) per call).
        final Multimap<String, Integer, Multiset<Integer>> hashMm = N.newMultimap(HashMap::new, Multiset::new);
        final int count = 3_000;
        for (int i = 0; i < count; i++) {
            hashMm.put("k", i);
        }
        for (int i = 0; i < count; i++) {
            assertTrue(hashMm.replaceEntry("k", i, i + count));
        }
        assertEquals(count, hashMm.get("k").countOfDistinctElements());
        assertEquals(0, hashMm.get("k").getCount(0));
        assertEquals(1, hashMm.get("k").getCount(count));
    }

    // #154: snapshot Multiset replay batches CopyOnWriteArrayList, CopyOnWriteArraySet, and pre-sizes ArrayList.
    @Test
    public void testSnapshotMultisetReplayForCopyOnWriteAndStandardTargets() {
        final Multiset<String> source = new Multiset<>(Suppliers.ofLinkedHashMap());
        final int distinct = 100;
        final int copiesPerKey = 10;
        final List<String> expectedExpanded = new ArrayList<>(distinct * copiesPerKey);
        final List<String> expectedDistinct = new ArrayList<>(distinct);
        for (int i = 0; i < distinct; i++) {
            final String key = "k" + i;
            source.add(key, copiesPerKey);
            expectedDistinct.add(key);
            for (int j = 0; j < copiesPerKey; j++) {
                expectedExpanded.add(key);
            }
        }

        // CopyOnWriteArrayList target
        final Multimap<String, String, CopyOnWriteArrayList<String>> cowListMap = N.newMultimap(HashMap::new, CopyOnWriteArrayList::new);
        cowListMap.put("a", "init");
        assertTrue(cowListMap.replaceValues("a", source));
        assertEquals(expectedExpanded, cowListMap.get("a"));

        // CopyOnWriteArraySet target
        final Multimap<String, String, CopyOnWriteArraySet<String>> cowSetMap = N.newMultimap(HashMap::new, CopyOnWriteArraySet::new);
        cowSetMap.put("a", "init");
        assertTrue(cowSetMap.replaceValues("a", source));
        assertEquals(expectedDistinct, new ArrayList<>(cowSetMap.get("a")));

        // ArrayList target
        final ListMultimap<String, String> arrayListMap = N.newListMultimap();
        arrayListMap.put("a", "init");
        assertTrue(arrayListMap.replaceValues("a", source));
        assertEquals(expectedExpanded, arrayListMap.get("a"));

        // LinkedList target
        final Multimap<String, String, LinkedList<String>> linkedListMap = N.newMultimap(HashMap::new, LinkedList::new);
        linkedListMap.put("a", "init");
        assertTrue(linkedListMap.replaceValues("a", source));
        assertEquals(expectedExpanded, linkedListMap.get("a"));

        // Known-equality Set targets (LinkedHashSet, TreeSet, ConcurrentSkipListSet)
        final SetMultimap<String, String> linkedSetMap = N.newLinkedSetMultimap();
        linkedSetMap.put("a", "init");
        assertTrue(linkedSetMap.replaceValues("a", source));
        assertEquals(expectedDistinct, new ArrayList<>(linkedSetMap.get("a")));

        final Multimap<String, String, TreeSet<String>> treeSetMap = N.newMultimap(HashMap::new, TreeSet::new);
        treeSetMap.put("a", "init");
        assertTrue(treeSetMap.replaceValues("a", source));
        assertEquals(new TreeSet<>(expectedDistinct), treeSetMap.get("a"));

        final Multimap<String, String, ConcurrentSkipListSet<String>> skipSetMap = N.newMultimap(HashMap::new, ConcurrentSkipListSet::new);
        skipSetMap.put("a", "init");
        assertTrue(skipSetMap.replaceValues("a", source));
        assertEquals(new TreeSet<>(expectedDistinct), skipSetMap.get("a"));

        // Saturated Multiset into CopyOnWriteArraySet succeeds; into CopyOnWriteArrayList overflows cleanly with rollback.
        final Multiset<String> saturated = new Multiset<>(Suppliers.ofLinkedHashMap());
        saturated.add("x", Integer.MAX_VALUE);
        saturated.add("y", 1);

        assertTrue(cowSetMap.replaceValues("a", saturated));
        assertEquals(List.of("x", "y"), new ArrayList<>(cowSetMap.get("a")));

        cowListMap.replaceValues("a", List.of("keep"));
        final IllegalStateException cowOverflow = assertThrows(IllegalStateException.class, () -> cowListMap.replaceValues("a", saturated));
        assertTrue(cowOverflow.getCause() instanceof ArithmeticException);
        assertEquals(List.of("keep"), cowListMap.get("a"));
    }

    // #155: Multiset#hasEntry skips identity-wrapper linear scan for access-ordered LinkedHashMap.
    @Test
    public void testAccessOrderedLinkedHashMapHasEntryAvoidsLinearScanAndPreservesOrder() {
        final LinkedHashMap<String, MutableInt> backing = new LinkedHashMap<>(16, 0.75f, true);
        final Multiset<String> ms = new Multiset<>(() -> backing);
        final int n = 1_500;
        final List<String> expectedOrder = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            final String key = "k" + i;
            ms.add(key, 2);
            expectedOrder.add(key);
        }

        // Mismatched-count probes should all return false in O(1) without reordering backing.
        for (int i = 0; i < n; i++) {
            final Multiset.Entry<String> wrongCount = Multiset.of("k" + i).entrySet().iterator().next();
            assertFalse(ms.entrySet().contains(wrongCount));
        }
        assertEquals(expectedOrder, new ArrayList<>(backing.keySet()));

        // Matching probe returns true and preserves order.
        final Multiset.Entry<String> rightCount = Multiset.of("k0", "k0").entrySet().iterator().next();
        assertTrue(ms.entrySet().contains(rightCount));
        assertEquals(expectedOrder, new ArrayList<>(backing.keySet()));

        // equals with mismatched count returns false without reordering.
        final Multiset<String> other = new Multiset<>(Suppliers.ofLinkedHashMap());
        for (int i = 0; i < n; i++) {
            other.add("k" + i, i == n - 1 ? 3 : 2);
        }
        assertFalse(ms.equals(other));
        assertEquals(expectedOrder, new ArrayList<>(backing.keySet()));

        // Synchronized IdentityHashMap wrapper still uses the fallback scan and compares counts by value.
        final Map<String, MutableInt> syncIdMap = Collections.synchronizedMap(new IdentityHashMap<>());
        final Multiset<String> idBag = new Multiset<>(() -> syncIdMap);
        final String k1 = new String("dup");
        final String k2 = new String("dup");
        idBag.add(k1, 2);
        idBag.add(k2, 3);
        final Multiset.Entry<String> k1Match = Multiset.of(k1, k1).entrySet().iterator().next();
        final Multiset.Entry<String> k1Wrong = Multiset.of(k1).entrySet().iterator().next();
        assertTrue(idBag.entrySet().contains(k1Match));
        assertFalse(idBag.entrySet().contains(k1Wrong));
    }

    // #180: Multimap.appendValues (List branch) and copyValueCollection unwrap ImmutableCollection.wrap(...).
    @Test
    public void testAppendValuesAndCopyValueCollectionUnwrapImmutableWrappedCompactCollections() {
        final Multiset<String> saturated = new Multiset<>();
        saturated.add("a", Integer.MAX_VALUE);
        saturated.add("b", 1);

        final ImmutableCollection<String> wrappedHugeCopies = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, "x"));
        final ImmutableCollection<String> wrappedSaturated = ImmutableCollection.wrap(saturated);
        final ImmutableCollection<String> wrappedSmallCopies = ImmutableCollection.wrap(Collections.nCopies(4, "x"));
        final Multiset<String> repeated = new Multiset<>(Suppliers.ofLinkedHashMap());
        repeated.add("p", 10);
        repeated.add("q", 10);
        final ImmutableCollection<String> wrappedRepeated = ImmutableCollection.wrap(repeated);

        // appendValues via putValues on ArrayList, LinkedList, CopyOnWriteArrayList
        final ListMultimap<String, String> arrayListMm = N.newListMultimap();
        assertThrows(ArithmeticException.class, () -> arrayListMm.putValues("k", wrappedHugeCopies));
        assertThrows(ArithmeticException.class, () -> arrayListMm.putValues("k", wrappedSaturated));
        assertTrue(arrayListMm.putValues("k", wrappedSmallCopies));
        assertEquals(List.of("x", "x", "x", "x"), arrayListMm.get("k"));
        assertTrue(arrayListMm.putValues("r", wrappedRepeated));
        assertEquals(20, arrayListMm.get("r").size());

        final Multimap<String, String, LinkedList<String>> linkedListMm = N.newMultimap(HashMap::new, LinkedList::new);
        assertThrows(ArithmeticException.class, () -> linkedListMm.putValues("k", wrappedHugeCopies));
        assertThrows(ArithmeticException.class, () -> linkedListMm.putValues("k", wrappedSaturated));

        final Multimap<String, String, CopyOnWriteArrayList<String>> cowListMm = N.newMultimap(HashMap::new, CopyOnWriteArrayList::new);
        assertThrows(ArithmeticException.class, () -> cowListMm.putValues("k", wrappedHugeCopies));
        assertThrows(ArithmeticException.class, () -> cowListMm.putValues("k", wrappedSaturated));

        // copyValueCollection (Suppliers.ofList()) via Multimap.copy()
        final Map<String, Collection<String>> hugeCopiesBacking = new HashMap<>();
        hugeCopiesBacking.put("k", wrappedHugeCopies);
        final Multimap<String, String, Collection<String>> hugeCopiesMm = new Multimap<>(hugeCopiesBacking, Suppliers.<String> ofList());
        assertThrows(ArithmeticException.class, hugeCopiesMm::copy);

        final Map<String, Collection<String>> saturatedBacking = new HashMap<>();
        saturatedBacking.put("k", wrappedSaturated);
        final Multimap<String, String, Collection<String>> saturatedMm = new Multimap<>(saturatedBacking, Suppliers.<String> ofList());
        assertThrows(ArithmeticException.class, saturatedMm::copy);

        final Map<String, Collection<String>> smallBacking = new HashMap<>();
        smallBacking.put("copies", wrappedSmallCopies);
        smallBacking.put("bag", wrappedRepeated);
        final Multimap<String, String, Collection<String>> smallMm = new Multimap<>(smallBacking, Suppliers.<String> ofList());
        final Multimap<String, String, Collection<String>> copied = smallMm.copy();
        assertEquals(List.of("x", "x", "x", "x"), copied.get("copies"));
        assertEquals(20, copied.get("bag").size());
    }

    // #181: Multiset#copyCountsInto rejects SequencedMap.reversed() and NavigableMap.descendingMap() views.
    @Test
    @SuppressWarnings("unchecked")
    public void testMultisetCopyCountsIntoRejectsReversedAndDescendingViews() {
        // 1. LinkedHashMap backing, supplier returns storage.reversed() (both empty and populated)
        final LinkedHashMap<String, MutableInt> linked = new LinkedHashMap<>();
        final Multiset<String> linkedBag = new Multiset<>(() -> linked);
        final Map<String, Integer> linkedReversed = (Map<String, Integer>) (Map<?, ?>) linked.reversed();

        assertThrows(IllegalArgumentException.class, () -> linkedBag.toMap(size -> linkedReversed));
        assertThrows(IllegalArgumentException.class, () -> linkedBag.toImmutableMap(size -> linkedReversed));

        linkedBag.add("a", 2);
        assertThrows(IllegalArgumentException.class, () -> linkedBag.toMap(size -> linkedReversed));
        assertThrows(IllegalArgumentException.class, () -> linkedBag.toImmutableMap(size -> linkedReversed));
        assertEquals(2, linkedBag.getCount("a"));
        assertSame(MutableInt.class, ((Object) linked.get("a")).getClass());

        // 2. Backing is storage.reversed(), supplier returns storage or another storage.reversed()
        final LinkedHashMap<String, MutableInt> base = new LinkedHashMap<>();
        final Multiset<String> reversedBackingBag = new Multiset<>(() -> base.reversed());
        final Map<String, Integer> baseAsTarget = (Map<String, Integer>) (Map<?, ?>) base;
        final Map<String, Integer> secondReversed = (Map<String, Integer>) (Map<?, ?>) base.reversed();

        assertThrows(IllegalArgumentException.class, () -> reversedBackingBag.toMap(size -> baseAsTarget));
        assertThrows(IllegalArgumentException.class, () -> reversedBackingBag.toMap(size -> secondReversed));
        reversedBackingBag.add("x", 3);
        assertThrows(IllegalArgumentException.class, () -> reversedBackingBag.toMap(size -> baseAsTarget));
        assertThrows(IllegalArgumentException.class, () -> reversedBackingBag.toImmutableMap(size -> secondReversed));
        assertEquals(3, reversedBackingBag.getCount("x"));

        // 3. TreeMap backing, supplier returns descendingMap() / reversed()
        final TreeMap<String, MutableInt> tree = new TreeMap<>();
        final Multiset<String> treeBag = new Multiset<>(() -> tree);
        final Map<String, Integer> treeDesc = (Map<String, Integer>) (Map<?, ?>) tree.descendingMap();

        assertThrows(IllegalArgumentException.class, () -> treeBag.toMap(size -> treeDesc));
        treeBag.add("m", 4);
        assertThrows(IllegalArgumentException.class, () -> treeBag.toMap(size -> treeDesc));
        assertThrows(IllegalArgumentException.class, () -> treeBag.toImmutableMap(size -> treeDesc));
        assertEquals(4, treeBag.getCount("m"));

        // 4. TreeMap.descendingMap() backing, supplier returns tree
        final TreeMap<String, MutableInt> tree2 = new TreeMap<>();
        final Multiset<String> descBag = new Multiset<>(() -> tree2.descendingMap());
        final Map<String, Integer> tree2Target = (Map<String, Integer>) (Map<?, ?>) tree2;
        descBag.add("z", 5);
        assertThrows(IllegalArgumentException.class, () -> descBag.toMap(size -> tree2Target));
        assertEquals(5, descBag.getCount("z"));

        // 5. ConcurrentSkipListMap backing, supplier returns descendingMap()
        final ConcurrentSkipListMap<String, MutableInt> skip = new ConcurrentSkipListMap<>();
        final Multiset<String> skipBag = new Multiset<>(() -> skip);
        final Map<String, Integer> skipDesc = (Map<String, Integer>) (Map<?, ?>) skip.descendingMap();
        skipBag.add("p", 1);
        assertThrows(IllegalArgumentException.class, () -> skipBag.toMap(size -> skipDesc));
        assertEquals(1, skipBag.getCount("p"));

        // Independent map still works
        assertEquals(Map.of("a", 2), linkedBag.toMap(size -> new LinkedHashMap<>()));
        assertEquals(Map.of("m", 4), treeBag.toMap(size -> new TreeMap<>()));
    }

    // #234: ImmutableSet.fromCopy returns empty() singleton when a large-hint collection yields zero elements.
    @Test
    public void testImmutableSetCopyOfLargeHintEmptyCollectionReturnsEmptySingleton() {
        final Collection<String> largeHintEmpty = new AbstractCollection<>() {
            @Override
            public Iterator<String> iterator() {
                return Collections.emptyIterator();
            }

            @Override
            public int size() {
                return N.SET_COPY_THRESHOLD + 100;
            }
        };

        final Collection<String> maxIntHintEmpty = new AbstractCollection<>() {
            @Override
            public Iterator<String> iterator() {
                return Collections.emptyIterator();
            }

            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }
        };

        assertSame(ImmutableSet.empty(), ImmutableSet.copyOf(largeHintEmpty));
        assertSame(ImmutableSet.empty(), ImmutableSet.copyOf(maxIntHintEmpty));
    }

    // #247: Multiset.SuppliedElements.spliterator() reports ORDERED consistently with Multiset and EntrySet via encounterOrder(backingMap).
    @Test
    public void testSuppliedElementsSpliteratorMatchesEncounterOrder() {
        // Case A: SequencedMap whose keySet() and entrySet() both inherit AbstractSet.spliterator() (unordered).
        final SequencedMapWithUnorderedViews<String, MutableInt> seqMap = new SequencedMapWithUnorderedViews<>(new LinkedHashMap<>());
        assertFalse(seqMap.keySet().spliterator().hasCharacteristics(Spliterator.ORDERED));
        assertFalse(seqMap.entrySet().spliterator().hasCharacteristics(Spliterator.ORDERED));

        final Multiset<String> seqBag = new Multiset<>(() -> seqMap);
        seqBag.add("first", 2);
        seqBag.add("second", 1);

        assertTrue(seqBag.spliterator().hasCharacteristics(Spliterator.ORDERED));
        assertTrue(seqBag.entrySet().spliterator().hasCharacteristics(Spliterator.ORDERED));
        assertTrue(seqBag.elementSet().spliterator().hasCharacteristics(Spliterator.ORDERED | Spliterator.DISTINCT));

        // Case B: Plain Map (not SequencedMap) with ordered entrySet() and unordered keySet().
        final OrderedEntrySetUnorderedKeySetMap<String, MutableInt> orderedEntriesMap = new OrderedEntrySetUnorderedKeySetMap<>(new LinkedHashMap<>());
        assertFalse(orderedEntriesMap.keySet().spliterator().hasCharacteristics(Spliterator.ORDERED));
        assertTrue(orderedEntriesMap.entrySet().spliterator().hasCharacteristics(Spliterator.ORDERED));

        final Multiset<String> orderedEntriesBag = new Multiset<>(() -> orderedEntriesMap);
        orderedEntriesBag.add("a");
        orderedEntriesBag.add("b");

        assertTrue(orderedEntriesBag.spliterator().hasCharacteristics(Spliterator.ORDERED));
        assertTrue(orderedEntriesBag.entrySet().spliterator().hasCharacteristics(Spliterator.ORDERED));
        assertTrue(orderedEntriesBag.elementSet().spliterator().hasCharacteristics(Spliterator.ORDERED | Spliterator.DISTINCT));

        // Case C: Unordered HashMap remains unordered; ConcurrentHashMap retains NONNULL.
        final Multiset<String> hashBag = new Multiset<>(() -> new HashMap<String, MutableInt>());
        hashBag.add("x");
        assertFalse(hashBag.elementSet().spliterator().hasCharacteristics(Spliterator.ORDERED));

        final Multiset<String> chmBag = new Multiset<>(() -> new ConcurrentHashMap<String, MutableInt>());
        chmBag.add("x");
        assertFalse(chmBag.elementSet().spliterator().hasCharacteristics(Spliterator.ORDERED));
        assertTrue(chmBag.elementSet().spliterator().hasCharacteristics(Spliterator.DISTINCT | Spliterator.NONNULL));
    }

    // #290: BiMap.copyOf(Map) and BiMap.builder(Map) reject BiMap and ImmutableBiMap whose key map supplier merges keys.
    @Test
    public void testBiMapCopyOfAndBuilderRejectKeyMergingSupplier() {
        final AtomicInteger calls = new AtomicInteger();
        final BiMap<String, Integer> biMap = new BiMap<>(
                () -> calls.getAndIncrement() == 0 ? new LinkedHashMap<String, Integer>() : new TreeMap<String, Integer>(String.CASE_INSENSITIVE_ORDER),
                LinkedHashMap::new);
        biMap.put("a", 1);
        biMap.put("A", 2);

        assertThrows(IllegalArgumentException.class, () -> BiMap.copyOf(biMap));
        assertThrows(IllegalArgumentException.class, () -> BiMap.copyOf(ImmutableBiMap.wrap(biMap)));
        assertThrows(IllegalArgumentException.class, () -> BiMap.builder(biMap));
        assertThrows(IllegalArgumentException.class, () -> BiMap.builder(ImmutableBiMap.wrap(biMap)));
    }

    // #303: Multiset.create(Iterator), new Multiset<>(Iterable), and addAll(Collection, int) repeat/nCopies/wrap behavior.
    @Test
    public void testMultisetCreateAndAddAllRepeatAndCopiesBehavior() {
        final Multiset<String> fromIter = Multiset.create(Iterators.repeat("x", 10L));
        assertEquals(10, fromIter.getCount("x"));

        final Multiset<String> fromIterable = new Multiset<>((Iterable<String>) () -> Iterators.repeat("y", 7L));
        assertEquals(7, fromIterable.getCount("y"));

        final Multiset<String> target = new Multiset<>();
        assertTrue(target.addAll(Collections.nCopies(5, "z"), 3));
        assertEquals(15, target.getCount("z"));
    }

    // #372: ImmutableSet.copyOf(E[]) with elements.length > N.SET_COPY_THRESHOLD (> 8192).
    @Test
    public void testImmutableSetCopyOfLargeArrayAboveThreshold() {
        final int length = N.SET_COPY_THRESHOLD + 1;

        // 1. Single-value duplicates (> 8192) collapse to size 1 via fromCopy and retain the first instance.
        final String first = new String("only");
        final String[] allSame = new String[length];
        Arrays.fill(allSame, new String("only"));
        allSame[0] = first;

        final ImmutableSet<String> single = ImmutableSet.copyOf(allSame);
        Arrays.fill(allSame, "mutated");
        assertEquals(1, single.size());
        assertSame(first, single.iterator().next());
        assertEquals(Set.of("only"), single);

        // 2. Low-diversity duplicates with null preserve encounter order and first instance.
        final String firstA = new String("a");
        final String[] lowDiversity = new String[length];
        for (int i = 0; i < length; i++) {
            final int mod = i % 3;
            lowDiversity[i] = mod == 0 ? new String("a") : (mod == 1 ? null : "b");
        }
        lowDiversity[0] = firstA;

        final ImmutableSet<String> few = ImmutableSet.copyOf(lowDiversity);
        assertEquals(Arrays.asList("a", null, "b"), new ArrayList<>(few));
        assertSame(firstA, few.iterator().next());

        // 3. High-diversity array (> 8192) with null preserves encounter order and every distinct element.
        final String[] highDiversity = new String[length];
        for (int i = 0; i < length - 1; i++) {
            highDiversity[i] = "v" + i;
        }
        highDiversity[length - 1] = null;

        final ImmutableSet<String> many = ImmutableSet.copyOf(highDiversity);
        assertEquals(length, many.size());
        assertTrue(many.contains(null));
        assertTrue(many.contains("v0"));
        assertTrue(many.contains("v" + (length - 2)));
        final List<String> iterated = new ArrayList<>(many);
        assertEquals("v0", iterated.getFirst());
        assertNull(iterated.getLast());
    }

    // #377: Error recovery in replaceFromSnapshot and self-suppression guards in replacementFailure.
    @Test
    public void testReplaceFromSnapshotErrorRecoveryAndSelfSuppressionGuards() {
        // Case A: Error thrown during replacement, rollback succeeds and restores previous values.
        final AssertionError addError = new AssertionError("add failed");
        final List<String> recoverable = new ArrayList<>() {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean addAll(final Collection<? extends String> c) {
                if (c.contains("bad")) {
                    throw addError;
                }
                return super.addAll(c);
            }
        };
        recoverable.add("old");
        final Map<String, List<String>> recoverableBacking = new HashMap<>();
        recoverableBacking.put("k", recoverable);
        final ListMultimap<String, String> recoverableMm = ListMultimap.wrap(recoverableBacking);

        assertSame(addError, assertThrows(AssertionError.class, () -> recoverableMm.replaceValues("k", List.of("bad"))));
        assertEquals(0, addError.getSuppressed().length);
        assertEquals(List.of("old"), recoverableMm.get("k"));

        // Case B: Same Error instance thrown by add, rollback, AND cleanup (exercises both self-suppression guards).
        final AssertionError sameError = new AssertionError("shared error");
        final List<String> sameErrorList = new ArrayList<>() {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean addAll(final Collection<? extends String> c) {
                throw sameError;
            }
        };
        sameErrorList.add("old");
        final Map<String, List<String>> sameErrorBacking = new HashMap<>() {
            private static final long serialVersionUID = 1L;

            @Override
            public List<String> remove(final Object key) {
                throw sameError;
            }
        };
        sameErrorBacking.put("k", sameErrorList);
        final ListMultimap<String, String> sameErrorMm = ListMultimap.wrap(sameErrorBacking);

        assertSame(sameError, assertThrows(AssertionError.class, () -> sameErrorMm.replaceValues("k", List.of("new"))));
        assertEquals(0, sameError.getSuppressed().length);

        // Case C: Distinct Error, rollback failure, and cleanup failure are all preserved.
        final AssertionError distinctError = new AssertionError("add");
        final IllegalStateException rollbackFailure = new IllegalStateException("rollback");
        final UnsupportedOperationException cleanupFailure = new UnsupportedOperationException("cleanup");
        final List<String> distinctList = new ArrayList<>() {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean addAll(final Collection<? extends String> c) {
                if (c.contains("bad")) {
                    throw distinctError;
                }
                throw rollbackFailure;
            }
        };
        distinctList.add("old");
        final Map<String, List<String>> distinctBacking = new HashMap<>() {
            private static final long serialVersionUID = 1L;

            @Override
            public List<String> remove(final Object key) {
                throw cleanupFailure;
            }
        };
        distinctBacking.put("k", distinctList);
        final ListMultimap<String, String> distinctMm = ListMultimap.wrap(distinctBacking);

        assertSame(distinctError, assertThrows(AssertionError.class, () -> distinctMm.replaceValues("k", List.of("bad"))));
        assertEquals(List.of(rollbackFailure, cleanupFailure), Arrays.asList(distinctError.getSuppressed()));
    }

    // #378: Multimap.valueCount preserves exact > Integer.MAX_VALUE counts on wrapped saturated collections and handles unsized (-1) spliterators.
    @Test
    public void testMultimapValueCountHandlesWrappedSaturatedAndUnsizedCollections() {
        final Multiset<Integer> saturated = new Multiset<>();
        saturated.add(1, Integer.MAX_VALUE);
        saturated.add(2, 1);
        final long exactTotal = 1L + Integer.MAX_VALUE;

        for (final Collection<Integer> wrapped : List.of(Collections.unmodifiableCollection(saturated), ImmutableCollection.wrap(saturated))) {
            final Map<String, Collection<Integer>> backing = new HashMap<>();
            backing.put("k", wrapped);
            final Multimap<String, Integer, Collection<Integer>> mm = new Multimap<>(backing, ArrayList::new);

            assertEquals(Integer.MAX_VALUE, wrapped.size());
            assertEquals(exactTotal, wrapped.spliterator().getExactSizeIfKnown());
            assertThrows(ArithmeticException.class, mm::totalValueCount);
            assertThrows(IllegalArgumentException.class, mm::toMultiset);
            assertEquals(exactTotal, mm.valueSpliterator().estimateSize());
            assertEquals(exactTotal, mm.valueSpliterator().getExactSizeIfKnown());
        }

        // Unsized spliterator (getExactSizeIfKnown() == -1) with size() == Integer.MAX_VALUE falls back to Integer.MAX_VALUE.
        final Collection<Integer> unsizedMax = new AbstractCollection<>() {
            @Override
            public Iterator<Integer> iterator() {
                return Collections.emptyIterator();
            }

            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }

            @Override
            public Spliterator<Integer> spliterator() {
                return Spliterators.spliteratorUnknownSize(Collections.emptyIterator(), 0);
            }
        };
        assertEquals(-1L, unsizedMax.spliterator().getExactSizeIfKnown());

        final Map<String, Collection<Integer>> unsizedBacking = new HashMap<>();
        unsizedBacking.put("k", unsizedMax);
        final Multimap<String, Integer, Collection<Integer>> unsizedMm = new Multimap<>(unsizedBacking, ArrayList::new);

        assertEquals(Integer.MAX_VALUE, unsizedMm.totalValueCount());
        assertEquals(Integer.MAX_VALUE, unsizedMm.toMultiset().getCount("k"));
        assertEquals(Integer.MAX_VALUE, unsizedMm.valueSpliterator().estimateSize());
    }

    // #379: Multiset#addAll(backingMap.keySet(), ...) handles null, zero, negative, positive counters, access order, and overflow.
    @Test
    public void testMultisetAddAllBackingMapKeySetWithNullNonpositiveAndOverflow() {
        final LinkedHashMap<String, MutableInt> backing = new LinkedHashMap<>(16, 0.75f, true);
        final Multiset<String> bag = new Multiset<>(() -> backing);
        backing.put("nullCounter", null);
        backing.put("zeroCounter", MutableInt.of(0));
        backing.put("negCounter", MutableInt.of(-7));
        backing.put("posCounter", MutableInt.of(2));

        assertTrue(bag.addAll(backing.keySet(), 3));
        assertEquals(3, bag.getCount("nullCounter"));
        assertEquals(3, bag.getCount("zeroCounter"));
        assertEquals(3, bag.getCount("negCounter"));
        assertEquals(5, bag.getCount("posCounter"));
        assertEquals(List.of("nullCounter", "zeroCounter", "negCounter", "posCounter"), new ArrayList<>(backing.keySet()));

        // Only null counter present: elementSet() skips it (returns false), while backing.keySet() updates it.
        final LinkedHashMap<String, MutableInt> onlyNullBacking = new LinkedHashMap<>();
        final Multiset<String> onlyNullBag = new Multiset<>(() -> onlyNullBacking);
        onlyNullBacking.put("onlyNull", null);

        assertFalse(onlyNullBag.addAll(onlyNullBag.elementSet(), 2));
        assertEquals(0, onlyNullBag.getCount("onlyNull"));
        assertTrue(onlyNullBag.addAll(onlyNullBacking.keySet(), 2));
        assertEquals(2, onlyNullBag.getCount("onlyNull"));

        // Overflow on backing.keySet() preserves earlier null/negative updates and leaves the overflowing key unchanged.
        final LinkedHashMap<String, MutableInt> overflowBacking = new LinkedHashMap<>();
        final Multiset<String> overflowBag = new Multiset<>(() -> overflowBacking);
        overflowBacking.put("nullKey", null);
        overflowBacking.put("negKey", MutableInt.of(-4));
        overflowBacking.put("nearMax", MutableInt.of(Integer.MAX_VALUE - 1));

        assertThrows(IllegalArgumentException.class, () -> overflowBag.addAll(overflowBacking.keySet(), 2));
        assertEquals(2, overflowBag.getCount("nullKey"));
        assertEquals(2, overflowBag.getCount("negKey"));
        assertEquals(Integer.MAX_VALUE - 1, overflowBag.getCount("nearMax"));
    }

    @Test
    void equalMultisetReplacementRestoresStoredMemberWhenSecondHashFails() {
        final IllegalStateException rejected = new IllegalStateException("hash during insertion");
        final class Member {
            private int hashes;
            private final boolean fail;

            Member(final boolean fail) {
                this.fail = fail;
            }

            @Override
            public int hashCode() {
                if (fail && ++hashes == 2) {
                    throw rejected;
                }
                return 1;
            }

            @Override
            public boolean equals(final Object other) {
                return other instanceof Member;
            }
        }
        final Multimap<String, Member, Multiset<Member>> map = N.newMultimap(HashMap::new, Multiset::new);
        final Member stored = new Member(false);
        map.put("key", stored);
        final IllegalStateException error = assertThrows(IllegalStateException.class, () -> map.replaceEntry("key", new Member(false), new Member(true)));
        assertSame(rejected, error.getCause());
        assertEquals(1, map.get("key").getCount(stored));
        assertSame(stored, map.get("key").elementSet().iterator().next());
    }

    @Test
    public void testMultimapMultisetReplaceRollsBackNewValueWhenRemoveOldThrows() {
        // Case 1: Original value's hashCode() throws during counts.remove(oldValue) after counts.add(newValue) succeeds.
        final class FlakyHashValue {
            private final String label;
            private int hashCalls;
            private int throwOnCall;

            FlakyHashValue(final String label, final int throwOnCall) {
                this.label = label;
                this.throwOnCall = throwOnCall;
            }

            @Override
            public int hashCode() {
                if (++hashCalls == throwOnCall) {
                    throw new IllegalStateException("hashCode failed on removal lookup");
                }
                return label.hashCode();
            }

            @Override
            public boolean equals(final Object obj) {
                return obj instanceof FlakyHashValue other && label.equals(other.label);
            }
        }

        // put("k", oldVal) calls hashCode once (call 1), replaceEntry's getCount(oldVal) calls hashCode once (call 2),
        // then counts.remove(oldVal) after counts.add(newVal) triggers call 3 and throws.
        final FlakyHashValue oldVal = new FlakyHashValue("old", 3);
        final FlakyHashValue newVal = new FlakyHashValue("new", -1);
        final Multimap<String, FlakyHashValue, Multiset<FlakyHashValue>> mm = N.newMultimap(HashMap::new, Multiset::new);
        mm.put("k", oldVal);

        final IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> mm.replaceEntry("k", oldVal, newVal));
        assertEquals("hashCode failed on removal lookup", thrown.getMessage());

        final Multiset<FlakyHashValue> bag = mm.get("k");
        assertEquals(1, bag.size(), "newValue must be rolled back when removing oldValue throws");
        assertEquals(0, bag.getCount(newVal), "newValue must not remain behind after failed removal");
        assertEquals(1, bag.getCount(oldVal), "original value must remain intact");

        // Case 2: If rollback removal also throws a distinct exception, it is attached as suppressed while original propagates.
        final IllegalStateException removeBoom = new IllegalStateException("remove old failed");
        final RuntimeException rollbackBoom = new RuntimeException("rollback new failed");
        final class PairFailingHashValue {
            private final String label;
            private final RuntimeException failure;
            private int hashCalls;

            PairFailingHashValue(final String label, final RuntimeException failure) {
                this.label = label;
                this.failure = failure;
            }

            @Override
            public int hashCode() {
                if (++hashCalls == 3) {
                    throw failure;
                }
                return label.hashCode();
            }

            @Override
            public boolean equals(final Object obj) {
                return obj instanceof PairFailingHashValue other && label.equals(other.label);
            }
        }
        final PairFailingHashValue failOld = new PairFailingHashValue("old", removeBoom);
        final PairFailingHashValue failNew = new PairFailingHashValue("new", rollbackBoom);
        final Multimap<String, PairFailingHashValue, Multiset<PairFailingHashValue>> mm2 = N.newMultimap(HashMap::new, Multiset::new);
        mm2.put("k", failOld);

        // put(failOld): call 1; getCount(failOld): call 2; counts.add(failNew): calls 1 & 2 (get + put);
        // counts.remove(failOld): call 3 -> removeBoom; rollback counts.remove(failNew): call 3 -> rollbackBoom.
        final IllegalStateException ex = assertThrows(IllegalStateException.class, () -> mm2.replaceEntry("k", failOld, failNew));
        assertSame(removeBoom, ex);
        assertEquals(1, ex.getSuppressed().length);
        assertSame(rollbackBoom, ex.getSuppressed()[0]);
    }
}
