package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.lang.management.ManagementFactory;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.function.Function;

// Review 2026-11-26 nits B5 (N.lowerMedian range walk), I5d (N.frequencyMap(Iterable, Supplier) Multiset fast path)
// and E3 (Fn.memoize(Function) depth-1 fast path): results must be exactly the same as before.
public class ReviewFixes20261126fNFnTest extends TestBase {

    // ---------------------------------------------------------------- B5: lowerMedian(Collection, from, to, cmp)

    /** Compares equal by value, but each instance is distinct, so the identity of the returned element is visible. */
    private static final class Box {
        final int v;

        Box(final int v) {
            this.v = v;
        }

        @Override
        public String toString() {
            return "Box" + v + "@" + System.identityHashCode(this);
        }
    }

    private static final Comparator<Box> BOX_CMP = Comparator.nullsFirst(Comparator.comparingInt(b -> b.v));

    /** Reference: the unchanged RandomAccess path over an ArrayList copy in the same iteration order. */
    private static <T> Object expectedLowerMedian(final Collection<T> c, final int from, final int to, final Comparator<? super T> cmp) {
        try {
            return N.lowerMedian(new ArrayList<>(c), from, to, cmp);
        } catch (final RuntimeException e) {
            return e.getClass();
        }
    }

    private static <T> Object actualLowerMedian(final Collection<T> c, final int from, final int to, final Comparator<? super T> cmp) {
        try {
            return N.lowerMedian(c, from, to, cmp);
        } catch (final RuntimeException e) {
            return e.getClass();
        }
    }

    private static List<Collection<Box>> collectionsOf(final List<Box> src, final boolean hasNull) {
        final List<Collection<Box>> result = new ArrayList<>();
        result.add(new LinkedList<>(src));
        result.add(Collections.unmodifiableCollection(new LinkedList<>(src)));
        result.add(new LinkedHashSet<>(src)); // all instances distinct, so nothing is deduplicated

        if (!hasNull) {
            result.add(new ArrayDeque<>(src));
            result.add(new ConcurrentLinkedQueue<>(src));
        }

        return result;
    }

    @Test
    public void testB5_lowerMedianRange_sameResultAsRandomAccessPath_allRanges() {
        final Random rnd = new Random(20261126);

        for (int n = 0; n <= 9; n++) {
            for (int round = 0; round < 6; round++) {
                final boolean withNull = round % 2 == 1 && n > 0;
                final List<Box> src = new ArrayList<>();

                for (int i = 0; i < n; i++) {
                    src.add(withNull && rnd.nextInt(4) == 0 ? null : new Box(rnd.nextInt(4))); // many ties
                }

                for (final Collection<Box> c : collectionsOf(src, src.contains(null))) {
                    for (int from = -1; from <= n + 1; from++) {
                        for (int to = from - 1; to <= n + 1; to++) {
                            final Object expected = expectedLowerMedian(c, from, to, BOX_CMP);
                            final Object actual = actualLowerMedian(c, from, to, BOX_CMP);
                            assertSame(expected, actual, () -> c.getClass().getSimpleName() + " " + src);
                        }
                    }

                    if (!c.isEmpty()) {
                        // comparator null -> IAE (after the range checks), unchanged; a LinkedHashSet may have merged nulls
                        assertSame(expectedLowerMedian(c, 0, c.size(), null), actualLowerMedian(c, 0, c.size(), null));
                        assertSame(IllegalArgumentException.class, actualLowerMedian(c, 0, c.size(), null));
                    }
                }
            }
        }
    }

    @Test
    public void testB5_lowerMedianRange_matchesMedianOf_andTieBreakIdentity() {
        final Box a = new Box(1);
        final Box b = new Box(1);
        final Box c = new Box(1);
        final Box d = new Box(0);
        final Box e = new Box(2);
        final List<Box> src = List.of(e, a, b, d, c);

        for (final Collection<Box> coll : collectionsOf(src, false)) {
            for (int from = 0; from < src.size(); from++) {
                for (int to = from + 1; to <= src.size(); to++) {
                    final Box actual = N.lowerMedian(coll, from, to, BOX_CMP);
                    assertSame(N.lowerMedian(new ArrayList<>(coll), from, to, BOX_CMP), actual);
                    assertEquals(Median.of(coll, from, to, BOX_CMP).left().v, actual.v);
                }
            }

            // one element at both ends
            assertSame(e, N.lowerMedian(coll, 0, 1, BOX_CMP));
            assertSame(c, N.lowerMedian(coll, 4, 5, BOX_CMP));
            // tail range [2,5) = {b, d, c}: lower median is a value-1 box
            assertEquals(1, N.lowerMedian(coll, 2, 5, BOX_CMP).v);
        }

        final LinkedList<Box> withNull = new LinkedList<>(List.of(e, a));
        withNull.add(null);
        withNull.add(d);
        assertNull(N.lowerMedian(withNull, 2, 3, BOX_CMP));
        assertNull(N.lowerMedian(withNull, 2, 4, BOX_CMP)); // null ranks first
        assertSame(expectedLowerMedian(withNull, 1, 4, BOX_CMP), N.lowerMedian(withNull, 1, 4, BOX_CMP));
    }

    @Test
    public void testB5_lowerMedianRange_exceptionsUnchanged() {
        final LinkedList<Integer> list = new LinkedList<>(List.of(3, 1, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> N.lowerMedian(list, -1, 2, Comparator.naturalOrder()));
        assertThrows(IndexOutOfBoundsException.class, () -> N.lowerMedian(list, 0, 4, Comparator.naturalOrder()));
        assertThrows(IndexOutOfBoundsException.class, () -> N.lowerMedian(list, 2, 1, Comparator.naturalOrder()));
        assertThrows(IllegalArgumentException.class, () -> N.lowerMedian(list, 3, 3, Comparator.naturalOrder()));
        assertThrows(IllegalArgumentException.class, () -> N.lowerMedian(new LinkedList<Integer>(), 0, 0, Comparator.naturalOrder()));
        assertThrows(IllegalArgumentException.class, () -> N.lowerMedian((Collection<Integer>) null, 0, 0, Comparator.naturalOrder()));
        assertThrows(IllegalArgumentException.class, () -> N.lowerMedian(list, 0, 3, null));
        assertEquals(2, N.lowerMedian(list, 0, 3, Comparator.naturalOrder()));
        assertEquals(2, N.lowerMedian(list, 2, 3, Comparator.naturalOrder()));
        assertEquals(1, N.lowerMedian(list, 1, 3, Comparator.naturalOrder()));
    }

    @Tag("slow-test")
    @Test
    public void testB5_lowerMedianTailRangeOfLinkedList_timing() {
        final int n = 2_000_000;
        final LinkedList<Integer> list = new LinkedList<>();

        for (int i = 0; i < n; i++) {
            list.add(i);
        }

        for (int i = 0; i < 3; i++) {
            N.lowerMedian(list, n - 5, n, Comparator.naturalOrder()); // warm-up
        }

        final long start = System.nanoTime();
        int sink = 0;

        for (int i = 0; i < 20; i++) {
            sink += N.lowerMedian(list, n - 5, n, Comparator.<Integer> naturalOrder());
        }

        final long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        assertEquals(20 * (n - 3), sink);
        System.out.println("[B5] LinkedList(2M) lowerMedian [n-5,n) x20: " + elapsedMs + " ms");
    }

    // ---------------------------------------------------------------- I5d: frequencyMap(Iterable, Supplier) on a Multiset

    /** Reference: the unchanged per-occurrence path, fed exactly the sequence Multiset.iterator() yields. */
    private static <T> Object expectedFrequencyMap(final Multiset<T> multiset, final Supplier<Map<T, Integer>> supplier) {
        final List<T> occurrences = new ArrayList<>();

        for (final T e : multiset) {
            occurrences.add(e);
        }

        try {
            return entries(N.frequencyMap(occurrences, supplier::get));
        } catch (final RuntimeException e) {
            return e.getClass() + ": " + e.getMessage();
        }
    }

    private static <T> Object actualFrequencyMap(final Multiset<T> multiset, final Supplier<Map<T, Integer>> supplier) {
        try {
            final Map<T, Integer> map = N.frequencyMap(multiset, supplier::get);
            return entries(map);
        } catch (final RuntimeException e) {
            return e.getClass() + ": " + e.getMessage();
        }
    }

    /** Entries in iteration order, with key identity (so a different key instance is a mismatch). */
    private static <T> List<List<Object>> entries(final Map<T, Integer> map) {
        final List<List<Object>> result = new ArrayList<>();

        for (final Map.Entry<T, Integer> entry : map.entrySet()) {
            final List<Object> row = new ArrayList<>();
            row.add(entry.getKey() == null ? "<null>" : System.identityHashCode(entry.getKey()) + ":" + entry.getKey());
            row.add(entry.getValue());
            result.add(row);
        }

        return result;
    }

    private static List<Supplier<Map<String, Integer>>> targetSuppliers() {
        final List<Supplier<Map<String, Integer>>> result = new ArrayList<>();
        result.add(LinkedHashMap::new);
        result.add(HashMap::new);
        result.add(IdentityHashMap::new);
        result.add(() -> new TreeMap<>(Comparator.nullsFirst(Comparator.naturalOrder())));
        result.add(() -> new TreeMap<>(Comparator.nullsFirst(String.CASE_INSENSITIVE_ORDER)));
        result.add(() -> {
            final Map<String, Integer> prefilled = new LinkedHashMap<>();
            prefilled.put("b", 10);
            prefilled.put("zz", 1);
            return prefilled;
        });
        result.add(() -> {
            final Map<String, Integer> nearOverflow = new LinkedHashMap<>();
            nearOverflow.put("a", Integer.MAX_VALUE - 1);
            return nearOverflow;
        });
        return result;
    }

    private static List<Multiset<String>> sourceMultisets(final List<String> elements) {
        final List<Supplier<Map<String, Object>>> backings = new ArrayList<>();
        backings.add(HashMap::new);
        backings.add(LinkedHashMap::new);
        backings.add(IdentityHashMap::new);
        backings.add(() -> new TreeMap<>(Comparator.nullsFirst(Comparator.naturalOrder())));
        backings.add(() -> new TreeMap<>(Comparator.nullsFirst(String.CASE_INSENSITIVE_ORDER)));

        final List<Multiset<String>> result = new ArrayList<>();

        for (final Supplier<Map<String, Object>> backing : backings) {
            final Multiset<String> multiset = new Multiset<>(backing);

            for (final String e : elements) {
                multiset.add(e);
            }

            result.add(multiset);
        }

        return result;
    }

    @Test
    public void testI5d_frequencyMapOfMultiset_sameEntriesOrderAndKeys() {
        // equal-but-distinct instances ("b" twice as new String) exercise the IdentityHashMap source/target merge
        final String b1 = new String("b");
        final String b2 = new String("b");
        final List<List<String>> inputs = new ArrayList<>();
        inputs.add(List.of("x"));
        inputs.add(List.of("c", "a", "b", "a", "c", "c"));
        inputs.add(List.of("a", "A", "b", "B", "a", "zz"));
        inputs.add(new ArrayList<>(List.of("q", b1, "a", b2, b1, "Q", "a")));
        final List<String> withNull = new ArrayList<>(List.of("c", "a"));
        withNull.add(null);
        withNull.add("a");
        withNull.add(null);
        inputs.add(withNull);

        int checked = 0;

        for (final List<String> input : inputs) {
            for (final Multiset<String> multiset : sourceMultisets(input)) { // every backing/target here accepts null
                for (final Supplier<Map<String, Integer>> supplier : targetSuppliers()) {
                    assertEquals(expectedFrequencyMap(multiset, supplier), actualFrequencyMap(multiset, supplier), () -> input + " / " + multiset);
                    checked++;
                }
            }
        }

        assertTrue(checked > 100, "checked " + checked);
    }

    @Test
    public void testI5d_frequencyMapOfMultiset_nonPositiveCountEntriesSkippedAsByTheIterator() {
        // A caller-supplied backing map can hold a count <= 0 (the iterator skips such entries); the fast path must too.
        final Map<String, MutableInt> backing = new LinkedHashMap<>();
        backing.put("a", MutableInt.of(2));
        backing.put("zero", MutableInt.of(0));
        backing.put("neg", MutableInt.of(-3));
        backing.put("b", MutableInt.of(1));
        final Multiset<String> multiset = new Multiset<>(backing);

        for (final Supplier<Map<String, Integer>> supplier : targetSuppliers()) {
            assertEquals(expectedFrequencyMap(multiset, supplier), actualFrequencyMap(multiset, supplier));
        }

        assertEquals(List.of("a", "b"), new ArrayList<>(N.frequencyMap(multiset, LinkedHashMap::new).keySet()));
    }

    @Test
    public void testI5d_frequencyMapOfMultiset_emptyAndSupplierFailuresUnchanged() {
        final Multiset<String> empty = new Multiset<>();
        final Map<String, Integer> target = new LinkedHashMap<>();
        assertSame(target, N.frequencyMap(empty, () -> target));
        assertTrue(target.isEmpty());

        final Multiset<String> one = Multiset.of("a", "a");
        assertThrows(IllegalArgumentException.class, () -> N.frequencyMap(one, null));
        assertThrows(NullPointerException.class, () -> N.frequencyMap(one, () -> null));
        assertEquals(Map.of("a", 2), N.frequencyMap(one, HashMap::new));

        // ArithmeticException from the target map's accumulated count, as before
        final Map<String, Integer> full = new HashMap<>();
        full.put("a", Integer.MAX_VALUE - 1);
        assertThrows(ArithmeticException.class, () -> N.frequencyMap(one, () -> full));
    }

    @Test
    public void testI5d_frequencyMapOfMultiset_largeCountsAreNotExpanded() {
        // a count near Integer.MAX_VALUE: the result is produced without iterating every occurrence
        final Multiset<String> multiset = new Multiset<>(LinkedHashMap.class);
        multiset.add("big", Integer.MAX_VALUE);
        multiset.add("small", 3);
        final Map<String, Integer> result = N.frequencyMap(multiset, LinkedHashMap::new);
        assertEquals(List.of("big", "small"), new ArrayList<>(result.keySet()));
        assertEquals(Integer.MAX_VALUE, result.get("big"));
        assertEquals(3, result.get("small"));
    }

    @Tag("slow-test")
    @Test
    public void testI5d_identityBackedOverflow_sameExceptionAsPerOccurrenceLoop() {
        // Two equal-but-distinct keys in an IdentityHashMap-backed source whose merged count passes Integer.MAX_VALUE:
        // the fast path falls back to the per-occurrence loop, which throws its usual IllegalArgumentException.
        // (Slow: the loop walks ~2^31 occurrences, before and after the change.)
        final Multiset<String> multiset = new Multiset<>(IdentityHashMap.class);
        multiset.add(new String("k"), Integer.MAX_VALUE);
        multiset.add(new String("k"), 1);

        final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> N.frequencyMap(multiset, LinkedHashMap::new));
        assertEquals("The total count for element 'k' is out of the bound of int (current=2147483647, occurrencesToAdd=1)", e.getMessage());
    }

    @Tag("slow-test")
    @Test
    public void testI5d_frequencyMapOfMultiset_timing() {
        final Multiset<Integer> multiset = new Multiset<>();

        for (int i = 0; i < 1000; i++) {
            multiset.add(i, 10_000);
        }

        for (int i = 0; i < 3; i++) {
            N.frequencyMap(multiset, LinkedHashMap::new); // warm-up
        }

        final long start = System.nanoTime();
        long sink = 0;

        for (int i = 0; i < 5; i++) {
            sink += N.frequencyMap(multiset, LinkedHashMap::new).size();
        }

        final long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        assertEquals(5000, sink);
        System.out.println("[I5d] frequencyMap(Multiset 1000 distinct x 10000, LinkedHashMap::new) x5: " + elapsedMs + " ms");
    }

    // ---------------------------------------------------------------- E3: Fn.memoize(Function)

    @Test
    public void testE3_memoize_topLevelMissesCacheAndReset() {
        final AtomicInteger calls = new AtomicInteger();
        final Function<String, Integer> memo = Fn.memoize(s -> {
            calls.incrementAndGet();
            return s == null ? null : s.length();
        });

        for (int round = 0; round < 3; round++) {
            assertEquals(1, memo.apply("a"));
            assertEquals(2, memo.apply("bb"));
            assertNull(memo.apply(null));
        }

        assertEquals(3, calls.get());
    }

    @Test
    public void testE3_memoize_sameKeyRecursionThrows_rootAndNested_andRetries() {
        @SuppressWarnings("unchecked")
        final Function<Integer, Integer>[] holder = new Function[1];
        final AtomicInteger mode = new AtomicInteger(0);
        holder[0] = Fn.memoize(k -> {
            if (mode.get() == 0 && k == 5) {
                return holder[0].apply(5); // root recursion
            }

            if (mode.get() == 0 && k == 1) {
                return holder[0].apply(2) + 1;
            }

            if (mode.get() == 0 && k == 2) {
                return holder[0].apply(1); // nested recursion back to the root key
            }

            if (mode.get() == 0 && k == 7) {
                return holder[0].apply(8) + 1;
            }

            if (mode.get() == 0 && k == 8) {
                return holder[0].apply(9) + 1;
            }

            if (mode.get() == 0 && k == 9) {
                return holder[0].apply(8); // nested recursion to a nested (non-root) key
            }

            return k * 10;
        });

        assertThrows(IllegalStateException.class, () -> holder[0].apply(5));
        assertThrows(IllegalStateException.class, () -> holder[0].apply(1));
        assertThrows(IllegalStateException.class, () -> holder[0].apply(7));

        // nothing stays "in progress" after the failures
        mode.set(1);
        assertEquals(50, holder[0].apply(5));
        assertEquals(10, holder[0].apply(1));
        assertEquals(20, holder[0].apply(2));
        assertEquals(70, holder[0].apply(7));
        assertEquals(90, holder[0].apply(9));
    }

    @Test
    public void testE3_memoize_nullKeyRecursion() {
        @SuppressWarnings("unchecked")
        final Function<String, String>[] holder = new Function[1];
        final AtomicInteger mode = new AtomicInteger(0);
        holder[0] = Fn.memoize(s -> {
            if (mode.get() == 0 && s == null) {
                return holder[0].apply(null); // null root recursion
            }

            if (mode.get() == 0 && "n".equals(s)) {
                return holder[0].apply(null); // null nested under a non-null root: distinct key, allowed
            }

            return s == null ? "NULL" : s.toUpperCase();
        });

        assertThrows(IllegalStateException.class, () -> holder[0].apply(null));
        mode.set(2);
        assertEquals("NULL", holder[0].apply(null));

        @SuppressWarnings("unchecked")
        final Function<String, String>[] holder2 = new Function[1];
        holder2[0] = Fn.memoize(s -> {
            if ("n".equals(s)) {
                return "n:" + holder2[0].apply(null);
            }

            if (s == null) {
                return "null:" + holder2[0].apply("m");
            }

            return s;
        });

        assertEquals("n:null:m", holder2[0].apply("n"));
    }

    @Test
    public void testE3_memoize_swallowedRecursionAndExceptionsUnchanged() {
        @SuppressWarnings("unchecked")
        final Function<String, String>[] holder = new Function[1];
        final AtomicInteger calls = new AtomicInteger();
        holder[0] = Fn.memoize(s -> {
            calls.incrementAndGet();

            if ("A".equals(s)) {
                return "A" + holder[0].apply("B");
            }

            if ("B".equals(s)) {
                try {
                    holder[0].apply("A");
                } catch (final IllegalStateException e) {
                    // swallowed
                }

                return "B";
            }

            if ("boom".equals(s)) {
                throw new IllegalArgumentException("boom");
            }

            return s;
        });

        assertThrows(IllegalStateException.class, () -> holder[0].apply("A"));
        assertEquals("B", holder[0].apply("B")); // cached while A failed
        assertEquals("AB", holder[0].apply("A")); // retry succeeds
        assertThrows(IllegalArgumentException.class, () -> holder[0].apply("boom"));
        assertThrows(IllegalArgumentException.class, () -> holder[0].apply("boom")); // not cached, retried
        assertEquals("ok", holder[0].apply("ok")); // not poisoned by the failed root
    }

    /** equals() is always true but hashCode() differs per instance: HashSet.contains finds no match. */
    private static final class AlwaysEqualKey {
        final int depth;

        AlwaysEqualKey(final int depth) {
            this.depth = depth;
        }

        @Override
        public boolean equals(final Object obj) {
            return obj instanceof AlwaysEqualKey;
        }

        @Override
        public int hashCode() {
            return depth;
        }
    }

    /** Asymmetric equals: a.equals(b) only when a.depth >= b.depth (same hash for all). */
    private static final class AsymmetricKey {
        final int depth;

        AsymmetricKey(final int depth) {
            this.depth = depth;
        }

        @Override
        public boolean equals(final Object obj) {
            return obj instanceof AsymmetricKey other && depth >= other.depth;
        }

        @Override
        public int hashCode() {
            return 7;
        }
    }

    @Test
    public void testE3_memoize_recursionDetectionFollowsHashSetSemantics() {
        // Inconsistent equals/hashCode: the old HashSet did not see the nested key as in progress, so no ISE.
        @SuppressWarnings("unchecked")
        final Function<AlwaysEqualKey, Integer>[] holder = new Function[1];
        holder[0] = Fn.memoize(k -> k.depth >= 3 ? k.depth : holder[0].apply(new AlwaysEqualKey(k.depth + 1)));
        assertEquals(3, holder[0].apply(new AlwaysEqualKey(0)));

        // Asymmetric equals: HashSet.contains(key) calls key.equals(element). Deeper keys "equal" the root -> ISE.
        @SuppressWarnings("unchecked")
        final Function<AsymmetricKey, Integer>[] up = new Function[1];
        up[0] = Fn.memoize(k -> k.depth >= 3 ? k.depth : up[0].apply(new AsymmetricKey(k.depth + 1)));
        assertThrows(IllegalStateException.class, () -> up[0].apply(new AsymmetricKey(0)));

        // Shallower keys: key.equals(root) is false (root.equals(key) would be true) -> no ISE, as with the HashSet.
        @SuppressWarnings("unchecked")
        final Function<AsymmetricKey, Integer>[] down = new Function[1];
        down[0] = Fn.memoize(k -> k.depth <= 0 ? k.depth : down[0].apply(new AsymmetricKey(k.depth - 1)));

        try {
            // ConcurrentHashMap lookups also use equals, so the cache may answer for an "equal" key; only the
            // recursion check matters here: it must not throw.
            down[0].apply(new AsymmetricKey(3));
        } catch (final IllegalStateException e) {
            fail("recursion falsely detected: " + e);
        }
    }

    @Tag("slow-test")
    @Test
    public void testE3_memoize_topLevelMissAllocation() {
        final com.sun.management.ThreadMXBean bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        final long tid = Thread.currentThread().getId();
        final int misses = 200_000;
        final Integer[] keys = new Integer[misses];
        final Integer value = 1;

        for (int i = 0; i < misses; i++) {
            keys[i] = i + 1_000_000; // pre-boxed, outside the measurement
        }

        // warm-up on a separate instance
        final Function<Integer, Integer> warm = Fn.memoize(k -> value);

        for (int i = 0; i < misses; i++) {
            warm.apply(keys[i]);
        }

        final Function<Integer, Integer> memo = Fn.memoize(k -> value);
        final long before = bean.getThreadAllocatedBytes(tid);

        for (int i = 0; i < misses; i++) {
            memo.apply(keys[i]);
        }

        final long allocated = bean.getThreadAllocatedBytes(tid) - before;
        System.out.println("[E3] Fn.memoize(Function) " + misses + " top-level misses: " + allocated + " bytes, " + (allocated / misses) + " bytes/miss");
    }
}
