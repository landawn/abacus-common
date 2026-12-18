package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.ref.Reference;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.time.Duration;
import java.util.AbstractSequentialList;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.ConcurrentModificationException;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.Stack;
import java.util.TreeMap;
import java.util.Vector;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.UncheckedInterruptedException;

class NWave3BFixTest extends TestBase {

    private static final class CountedKey {
        private int hashCalls;

        @Override
        public int hashCode() {
            if (++hashCalls > 100) {
                throw new AssertionError("Occurrence operation scanned individual elements instead of using compact counts");
            }
            return 37;
        }
    }

    private static final class SingleHashKey implements Comparable<SingleHashKey> {
        private final int id;
        private final AtomicInteger hashCalls = new AtomicInteger();
        private Runnable onHash;

        private SingleHashKey(final int id) {
            this.id = id;
        }

        @Override
        public int hashCode() {
            if (hashCalls.incrementAndGet() > 1) {
                throw new AssertionError("hashCode() must not be invoked more than once");
            }
            final Runnable action = onHash;
            if (action != null) {
                onHash = null;
                action.run();
            }
            return 41;
        }

        @Override
        public boolean equals(final Object obj) {
            return obj instanceof SingleHashKey other && id == other.id;
        }

        @Override
        public int compareTo(final SingleHashKey other) {
            return Integer.compare(id, other.id);
        }
    }

    // Inherits Vector.removeIf (does not override it) so supportsOrderedRemoval accepts it; counts indexed remove(int)
    // calls to confirm single-pass bulk removal ran instead of indexed removal.
    private static final class CountingStack<E> extends Stack<E> {
        private int indexedRemoveCalls;

        @Override
        public synchronized E remove(final int index) {
            indexedRemoveCalls++;
            return super.remove(index);
        }

        void resetCounters() {
            indexedRemoveCalls = 0;
        }
    }

    // Vector subclass that overrides removeIf to evaluate predicates in reverse order; must NOT be treated as forward-ordered.
    private static final class ReverseRemoveIfVector<E> extends Vector<E> {
        private int reverseRemoveIfCalls;

        @Override
        public synchronized boolean removeIf(final Predicate<? super E> filter) {
            reverseRemoveIfCalls++;
            boolean removed = false;
            for (int i = size() - 1; i >= 0; i--) {
                if (filter.test(get(i))) {
                    super.remove(i);
                    removed = true;
                }
            }
            return removed;
        }
    }

    private static <E> boolean removeBackwards(final List<E> list, final Predicate<? super E> filter) {
        final int before = list.size();
        for (int i = before - 1; i >= 0; i--) {
            if (filter.test(list.get(i))) {
                list.remove(i);
            }
        }
        return list.size() != before;
    }

    private record AbandonmentState(WeakReference<Object> queueRef, WeakReference<Object> payloadRef, Runnable pendingTask) {
    }

    // #34: N.merge must check cumulative element count across multi-run Multiset sources before expanding members.
    @Test
    void mergeRejectsOverflowingMultiRunMultisetBeforeExpandingSources() {
        final Multiset<Iterable<Integer>> sources = new Multiset<>(LinkedHashMap.class);
        sources.add(List.of(1, 2, 3), 500_000_000);
        sources.add(List.of(4, 5, 6), 500_000_000);

        assertThrows(ArithmeticException.class, () -> N.merge(sources, (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND));
        assertThrows(ArithmeticException.class,
                () -> N.merge(sources, (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND, ArrayList<Integer>::new));
        assertThrows(ArithmeticException.class,
                () -> N.merge(ImmutableCollection.wrap(sources), (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND));

        // Even with a large null run pushing Multiset.size() above MAX_ARRAY_SIZE, cumulative elements must still fail fast.
        final Multiset<Iterable<Integer>> withNullRun = new Multiset<>(LinkedHashMap.class);
        withNullRun.add(null, 1_500_000_000);
        withNullRun.add(List.of(1, 2, 3), 500_000_000);
        withNullRun.add(List.of(4, 5, 6), 500_000_000);
        assertThrows(ArithmeticException.class,
                () -> N.merge(withNullRun, (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND, ArrayList<Integer>::new));

        // Combined retained source count exceeding MAX_ARRAY_SIZE must also fail fast without expanding earlier runs.
        final Multiset<Iterable<Integer>> overflowingSources = new Multiset<>(LinkedHashMap.class);
        overflowingSources.add(List.of(1), 1_500_000_000);
        overflowingSources.add(List.of(2), 1_000_000_000);
        assertThrows(ArithmeticException.class, () -> N.merge(overflowingSources, (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND));

        // Normal multi-run Multiset merge with large skipped empty/null runs works accurately.
        final Multiset<Iterable<Integer>> normal = new Multiset<>(LinkedHashMap.class);
        normal.add(null, 1_000_000);
        normal.add(List.of(), 1_000_000);
        normal.add(List.of(1, 4), 2);
        normal.add(List.of(2, 3), 2);
        assertEquals(List.of(1, 1, 2, 2, 3, 3, 4, 4), N.merge(normal, (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND));
        assertEquals(List.of(),
                N.merge(Collections.nCopies(Integer.MAX_VALUE, List.<Integer> of()), (a, b) -> a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND));
    }

    // #35: Shrinking Multiset in reverse forEach / forEachIndexed must clamp to observed occurrences rather than fabricating phantoms.
    @Test
    void multisetReverseRangeDoesNotFabricateElementsWhenShrunk() {
        final class ShrinkingBackingMap extends LinkedHashMap<String, Object> {
            private Runnable onEntrySet;

            @Override
            public Set<Map.Entry<String, Object>> entrySet() {
                final Runnable action = onEntrySet;
                if (action != null) {
                    onEntrySet = null;
                    action.run();
                }
                return super.entrySet();
            }
        }

        final ShrinkingBackingMap backing = new ShrinkingBackingMap();
        final Supplier<Map<String, Object>> supplier = () -> backing;
        final Multiset<String> ms = new Multiset<>(supplier);
        ms.add("x", 1);
        ms.add("y", 1);
        ms.add("z", 3);

        // Shrink from 5 elements to [("x", 1), ("y", 1)] between size(c) and entrySet().
        backing.onEntrySet = () -> backing.remove("z");
        final List<String> values = new ArrayList<>();
        N.forEach(ms, 4, -1, values::add);
        assertEquals(List.of("y", "x"), values);

        ms.add("z", 3);
        backing.onEntrySet = () -> backing.remove("z");
        final List<String> indexed = new ArrayList<>();
        N.forEachIndexed(ms, 4, -1, (i, v) -> indexed.add(i + ":" + v));
        assertEquals(List.of("1:y", "0:x"), indexed);

        // Shrink to 3 elements [("x", 1), ("y", 2)] for reverse range (4, 0) -> only indices 2, 1.
        ms.clear();
        ms.add("x", 1);
        ms.add("y", 2);
        ms.add("z", 2);
        backing.onEntrySet = () -> backing.remove("z");
        final List<String> partialIndexed = new ArrayList<>();
        N.forEachIndexed(ms, 4, 0, (i, v) -> partialIndexed.add(i + ":" + v));
        assertEquals(List.of("2:y", "1:y"), partialIndexed);

        // Shrink completely to empty before entrySet().
        ms.add("z", 2);
        backing.onEntrySet = backing::clear;
        final List<String> emptyIndexed = new ArrayList<>();
        N.forEachIndexed(ms, 4, -1, (i, v) -> emptyIndexed.add(i + ":" + v));
        assertTrue(emptyIndexed.isEmpty());

        // Shrink below toIndex + 1.
        ms.add("x", 1);
        ms.add("y", 1);
        ms.add("z", 3);
        backing.onEntrySet = () -> backing.remove("z");
        final List<String> belowRange = new ArrayList<>();
        N.forEachIndexed(ms, 4, 2, (i, v) -> belowRange.add(i + ":" + v));
        assertTrue(belowRange.isEmpty());
    }

    // #214: Shrinking / non-reprobable descendingIterator in reverse forEach / forEachIndexed stops immediately during skip.
    @Test
    void descendingIteratorReverseRangeStopsWithoutReprobingWhenExhaustedDuringSkip() {
        final class ShrinkingDeque extends ArrayDeque<String> {
            private final List<String> actual;
            private final int reportedSize;
            private final AtomicInteger probesAfterExhaustion = new AtomicInteger();

            ShrinkingDeque(final List<String> actual, final int reportedSize) {
                super(actual);
                this.actual = actual;
                this.reportedSize = reportedSize;
            }

            @Override
            public int size() {
                return reportedSize;
            }

            @Override
            public Iterator<String> descendingIterator() {
                final Iterator<String> delegate = new ArrayDeque<>(actual).descendingIterator();
                return new Iterator<>() {
                    private boolean exhausted;

                    @Override
                    public boolean hasNext() {
                        if (exhausted) {
                            probesAfterExhaustion.incrementAndGet();
                            throw new AssertionError("descendingIterator.hasNext() probed again after exhaustion");
                        }
                        if (!delegate.hasNext()) {
                            exhausted = true;
                            return false;
                        }
                        return true;
                    }

                    @Override
                    public String next() {
                        if (exhausted) {
                            throw new NoSuchElementException();
                        }
                        return delegate.next();
                    }
                };
            }
        }

        // Reported size 5, actual 1 element: skip loop (idx 4 -> 3 -> 2) exhausts before reaching fromIndex=2.
        final ShrinkingDeque partialSkip = new ShrinkingDeque(List.of("only"), 5);
        final List<String> out1 = new ArrayList<>();
        N.forEach(partialSkip, 2, -1, out1::add);
        assertTrue(out1.isEmpty());
        assertEquals(0, partialSkip.probesAfterExhaustion.get());

        final List<String> idxOut1 = new ArrayList<>();
        N.forEachIndexed(partialSkip, 2, -1, (i, v) -> idxOut1.add(i + ":" + v));
        assertTrue(idxOut1.isEmpty());
        assertEquals(0, partialSkip.probesAfterExhaustion.get());

        // Reported size 5, actual 0 elements: exhausts on the very first skip check.
        final ShrinkingDeque emptySkip = new ShrinkingDeque(List.of(), 5);
        final List<String> out2 = new ArrayList<>();
        N.forEach(emptySkip, 2, -1, out2::add);
        assertTrue(out2.isEmpty());
        assertEquals(0, emptySkip.probesAfterExhaustion.get());

        final List<String> idxOut2 = new ArrayList<>();
        N.forEachIndexed(emptySkip, 2, -1, (i, v) -> idxOut2.add(i + ":" + v));
        assertTrue(idxOut2.isEmpty());
        assertEquals(0, emptySkip.probesAfterExhaustion.get());
    }

    // #82: matchesAnyProbe and canProbeOnce unwrap ImmutableCollection-wrapped nCopies for O(1) probing.
    @Test
    void wrappedNCopiesUseSingleProbeFastPathInMembershipQueries() {
        final ImmutableCollection<String> wrappedX = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, "x"));
        final ImmutableCollection<String> wrappedA = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, "a"));
        final ImmutableCollection<String> wrappedNull = ImmutableCollection.wrap(Collections.<String> nCopies(Integer.MAX_VALUE, null));
        final List<String> fiftyAs = new ArrayList<>(Collections.nCopies(50, "a"));

        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            assertFalse(N.containsAny(Set.of("a"), wrappedX));
            assertTrue(N.containsAny(Set.of("x"), wrappedX));
            assertFalse(N.containsAny((Iterable<String>) wrappedX, Set.of("a")));
            assertTrue(N.containsAny((Iterable<String>) wrappedX, Set.of("x")));

            assertTrue(N.containsNone(Set.of("a"), wrappedX));
            assertFalse(N.containsNone(Set.of("x"), wrappedX));

            assertTrue(N.disjoint(Set.of("a"), wrappedX));
            assertFalse(N.disjoint(Set.of("x"), wrappedX));
            assertTrue(N.disjoint(fiftyAs, ImmutableCollection.wrap(Collections.nCopies(40, "x"))));

            // Wrapped nCopies as receiver (tests canProbeOnce unwrapping receiver via occurrenceSource).
            assertFalse(N.containsAll(wrappedA, wrappedX));
            assertTrue(N.containsAll(wrappedX, wrappedX));
            assertFalse(N.containsAny(wrappedA, wrappedX));
            assertTrue(N.containsAny(wrappedX, wrappedX));
            assertTrue(N.disjoint(wrappedA, wrappedX));

            // Set.of still rejects null probes under disjoint in O(1) (List.of returns false for null).
            assertTrue(N.disjoint(List.of("a", "b"), wrappedNull));
            assertThrows(NullPointerException.class, () -> N.disjoint(Set.of("a", "b"), wrappedNull));
        });
    }

    // #83: containsSameOccurrences unwraps ImmutableCollection views so non-scalar keys avoid O(n) scan.
    @Test
    void containsSameElementsUnwrapsWrappedCompactCollectionsForNonScalarKeys() {
        final CountedKey k1 = new CountedKey();
        final CountedKey k2 = new CountedKey();
        final Multiset<CountedKey> ms = new Multiset<>(LinkedHashMap.class);
        ms.add(k1, Integer.MAX_VALUE);
        ms.add(k2, 2);

        final Multiset<CountedKey> msOnlyK1 = new Multiset<>(LinkedHashMap.class);
        msOnlyK1.add(k1, Integer.MAX_VALUE);

        final ImmutableCollection<CountedKey> view1 = ImmutableCollection.wrap(ms);
        final ImmutableCollection<CountedKey> view2 = ImmutableCollection.wrap(ms);
        final ImmutableCollection<CountedKey> copies1 = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, k1));
        final ImmutableCollection<CountedKey> copies2 = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, k1));

        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            assertTrue(N.containsSameElements(view1, view2));
            assertTrue(N.containsSameElements(ms, view1));
            assertTrue(N.containsSameElements(view1, ms));
            assertTrue(N.containsSameElements(copies1, copies2));
            assertTrue(N.containsSameElements(msOnlyK1, copies1));
            assertTrue(N.containsSameElements(copies1, msOnlyK1));
            assertFalse(N.containsSameElements(view1, copies1));
            assertFalse(N.containsSameElements(copies1, view1));
        });
    }

    // #124: removeInEncounterOrder throws ConcurrentModificationException when a concurrent clear leaves zero removeIf callbacks.
    @Test
    void removeInEncounterOrderRejectsConcurrentClearWithNoBulkCallbacks() {
        final List<Integer> root = new CopyOnWriteArrayList<>(List.of(1, 2, 3));
        final List<Integer> reversed = root.reversed();

        // In reversed order [3, 2, 1]: select 3, then clear root on the final element 1 before removeIf runs.
        assertThrows(ConcurrentModificationException.class, () -> N.removeInEncounterOrder(reversed, value -> {
            if (Integer.valueOf(1).equals(value)) {
                root.clear();
            }
            return Integer.valueOf(3).equals(value);
        }));
        assertTrue(root.isEmpty());

        // Same check on synchronized reversed CopyOnWriteArrayList view.
        final List<Integer> syncRoot = new CopyOnWriteArrayList<>(List.of(1, 2, 3));
        final List<Integer> syncReversed = Collections.synchronizedList(syncRoot.reversed());
        assertThrows(ConcurrentModificationException.class, () -> N.removeInEncounterOrder(syncReversed, value -> {
            if (Integer.valueOf(1).equals(value)) {
                syncRoot.clear();
            }
            return Integer.valueOf(3).equals(value);
        }));
        assertTrue(syncRoot.isEmpty());

        // Also via public N.removeDuplicates on a reversed CopyOnWriteArrayList when the last key's hashCode clears root.
        final List<Object> dupRoot = new CopyOnWriteArrayList<>();
        final Object clearOnHash = new Object() {
            @Override
            public int hashCode() {
                dupRoot.clear();
                return 999;
            }
        };
        dupRoot.add(clearOnHash);
        dupRoot.add("dup");
        dupRoot.add("dup");
        assertThrows(ConcurrentModificationException.class, () -> N.removeDuplicates(dupRoot.reversed()));
        assertTrue(dupRoot.isEmpty());

        // Normal removal without concurrent clear still returns true and removes in encounter order.
        final List<Integer> okRoot = new CopyOnWriteArrayList<>(List.of(1, 2, 3, 2));
        assertTrue(N.removeDuplicates(okRoot.reversed()));
        assertEquals(List.of(1, 3, 2), okRoot);
    }

    // #156: Vector, Stack, and subclasses inheriting Vector.removeIf use O(n) single-lock removeIf via supportsOrderedRemoval,
    // while Vector subclasses overriding removeIf (e.g., reverse-order evaluation) fall back to ordered indexed removal.
    @Test
    void stackUsesOrderedBulkRemoveIfInsteadOfIndexedRemovalLoop() {
        final CountingStack<Integer> stack = new CountingStack<>();
        stack.addAll(List.of(1, 2, 3, 4, 5, 6, 7, 8));

        stack.resetCounters();
        assertTrue(N.removeAt(stack, 1, 3, 5));
        assertEquals(List.of(1, 3, 5, 7, 8), stack);
        assertEquals(0, stack.indexedRemoveCalls);

        stack.clear();
        stack.addAll(List.of(1, 2, 1, 3, 2, 4, 1, 5));
        stack.resetCounters();
        assertTrue(N.removeDuplicates(stack));
        assertEquals(List.of(1, 2, 3, 4, 5), stack);
        assertEquals(0, stack.indexedRemoveCalls);

        stack.clear();
        stack.addAll(List.of(0, 1, 2, 3, 4, 5, 6, 7));
        stack.resetCounters();
        assertTrue(N.removeRange(stack, 1, 6));
        assertEquals(List.of(0, 6, 7), stack);
        assertEquals(0, stack.indexedRemoveCalls);

        stack.clear();
        stack.addAll(List.of(1, 2, 3, 4, 5, 6));
        stack.resetCounters();
        assertTrue(N.removeAll(stack, Set.of(2, 4, 6)));
        assertEquals(List.of(1, 3, 5), stack);
        assertEquals(0, stack.indexedRemoveCalls);

        // Reversed Stack view also uses single bulk removeIf pass.
        stack.clear();
        stack.addAll(List.of(1, 2, 1, 3));
        stack.resetCounters();
        assertTrue(N.removeDuplicates(stack.reversed()));
        assertEquals(List.of(2, 1, 3), stack);
        assertEquals(0, stack.indexedRemoveCalls);

        // Direct Stack and Vector instances work accurately.
        final Stack<String> plainStack = new Stack<>();
        plainStack.addAll(List.of("A", "B", "C", "D"));
        assertTrue(N.removeAt(plainStack, 0, 1));
        assertEquals(List.of("C", "D"), plainStack);
    }

    @Test
    void adjacentDuplicatesKeepTheCorrectOccurrenceWithCustomRemoveIf() {
        final List<String> forward = new ArrayList<>() {
            @Override
            public boolean removeIf(final Predicate<? super String> filter) {
                return super.removeIf(filter);
            }
        };
        final List<String> backward = new CopyOnWriteArrayList<>() {
            @Override
            public boolean removeIf(final Predicate<? super String> filter) {
                return removeBackwards(this, filter);
            }
        };
        final String first = new String("same");
        final String other = new String("same");
        for (final List<String> list : List.of(forward, backward)) {
            // The first occurrence of other is removed, but the later run must keep it.
            list.addAll(List.of(first, other, "middle", other));
            assertTrue(N.removeDuplicates(list, true));
            assertEquals(List.of(first, "middle", other), list);
            assertSame(first, list.getFirst());
            assertSame(other, list.getLast());

            list.clear();
            list.addAll(List.of(other, "middle", first, other));
            assertTrue(N.removeDuplicates(list, true));
            assertEquals(List.of(other, "middle", first), list);
            assertSame(other, list.getFirst());
            assertSame(first, list.getLast());
        }
    }

    @Test
    void arrayListOverridesCannotReorderPositionalRemoval() {
        final List<String> array = new ArrayList<>() {
            @Override
            public boolean removeIf(final Predicate<? super String> filter) {
                return removeBackwards(this, filter);
            }
        };
        final List<String> copyOnWrite = new CopyOnWriteArrayList<>() {
            @Override
            public boolean removeIf(final Predicate<? super String> filter) {
                return removeBackwards(this, filter);
            }
        };

        for (final List<String> list : List.of(array, copyOnWrite)) {
            list.addAll(List.of("A", "B", "C", "D"));
            assertTrue(N.removeAt(list, 0, 1));
            assertEquals(List.of("C", "D"), list);
            list.addAll(List.of("E", "F"));
            assertTrue(N.removeAt(list.reversed(), 1, 0, 1));
            assertEquals(List.of("C", "D"), list);

            final String kept = new String("same");
            list.clear();
            list.addAll(List.of(kept, "A", new String("same"), "B", "C", "D", "E", "F", "G"));
            assertTrue(N.removeRange(list, 1, 5));
            assertEquals(List.of(kept, "D", "E", "F", "G"), list);
            assertSame(kept, list.getFirst());

            // The same object occurs both inside and outside the removed range.
            list.clear();
            list.addAll(List.of("A", kept, "B", "C", "D", "E", kept));
            assertTrue(N.removeRange(list, 0, 5));
            assertEquals(List.of("E", kept), list);

            list.clear();
            list.addAll(List.of("A", "B", "A", "C", "B"));
            assertTrue(N.removeDuplicates(list));
            assertEquals(List.of("A", "B", "C"), list);
            final String first = new String("same");
            list.clear();
            list.addAll(List.of(first, "middle", new String("same")));
            assertTrue(N.removeDuplicates(list));
            assertSame(first, list.getFirst());
            assertEquals(List.of("same", "middle"), list);
        }
    }

    @Test
    void rangeRemovalHonorsSubclassRejectionBeforeRemovingSharedReferences() {
        final List<String> values = new ArrayList<>() {
            @Override
            public boolean removeIf(final Predicate<? super String> filter) {
                throw new UnsupportedOperationException();
            }
        };
        final List<String> original = List.of("A", "B", "C", "D", "A");
        values.addAll(original);

        assertThrows(UnsupportedOperationException.class, () -> N.removeRange(values, 0, 4));
        assertEquals(original, values);
    }

    @Test
    void vectorSubclassWithReverseRemoveIfStillRemovesCorrectElementsInEncounterOrder() {
        final ReverseRemoveIfVector<String> v = new ReverseRemoveIfVector<>();
        v.addAll(List.of("A", "B", "C", "D"));

        assertTrue(N.removeAt(v, 0, 1));
        assertEquals(List.of("C", "D"), v);
        assertEquals(0, v.reverseRemoveIfCalls, "overridden Vector.removeIf must not be trusted for stateful forward predicates");

        v.clear();
        v.addAll(List.of("A", "B", "A", "C", "B"));
        assertTrue(N.removeDuplicates(v));
        assertEquals(List.of("A", "B", "C"), v);
        assertEquals(0, v.reverseRemoveIfCalls);

        v.clear();
        v.addAll(List.of("A", "B", "C", "D"));
        assertTrue(N.removeRange(v, 0, 2));
        assertEquals(List.of("C", "D"), v);
        assertEquals(0, v.reverseRemoveIfCalls);

        final ReverseRemoveIfVector<Integer> rev = new ReverseRemoveIfVector<>();
        rev.addAll(List.of(1, 2, 1, 3));
        assertTrue(N.removeDuplicates(rev.reversed()));
        assertEquals(List.of(2, 1, 3), rev);
        assertEquals(0, rev.reverseRemoveIfCalls);
    }

    // #182: concat, flatten, split, and splitByChunkCount unwrap ImmutableCollection-wrapped compact collections.
    @Test
    void concatFlattenSplitAndSplitByChunkCountUnwrapImmutableCollectionViews() {
        final Multiset<Integer> saturated = new Multiset<>(LinkedHashMap.class);
        saturated.add(1, Integer.MAX_VALUE);
        saturated.add(2, Integer.MAX_VALUE);
        final ImmutableCollection<Integer> wrappedSaturated = ImmutableCollection.wrap(saturated);

        assertThrows(ArithmeticException.class, () -> N.concat(List.of(wrappedSaturated), (java.util.function.IntFunction<HashSet<Integer>>) HashSet::new));
        assertThrows(ArithmeticException.class, () -> N.concat(List.of(wrappedSaturated), sz -> new Multiset<Integer>()));
        assertThrows(ArithmeticException.class, () -> N.flatten(List.of(wrappedSaturated), HashSet<Integer>::new));

        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            final List<List<Integer>> emptyCopies = Collections.nCopies(1_000_000_000, List.<Integer> of());
            final ImmutableCollection<List<Integer>> wrappedEmptyCopies = ImmutableCollection.wrap(emptyCopies);
            assertEquals(List.of(), N.concat(wrappedEmptyCopies));
            assertEquals(List.of(), N.flatten(wrappedEmptyCopies));

            final Multiset<List<Integer>> emptyMs = new Multiset<>();
            emptyMs.add(List.of(), 1_000_000_000);
            final ImmutableCollection<List<Integer>> wrappedEmptyMs = ImmutableCollection.wrap(emptyMs);
            assertEquals(List.of(), N.concat(wrappedEmptyMs));
            assertEquals(List.of(), N.flatten(wrappedEmptyMs));
        });

        // sumOfOccurrences() == 2 * Integer.MAX_VALUE -> ceilDiv(total, 2) == Integer.MAX_VALUE > MAX_ARRAY_SIZE.
        assertThrows(ArithmeticException.class, () -> N.split(wrappedSaturated, 2));
        assertThrows(ArithmeticException.class, () -> N.splitByChunkCount(wrappedSaturated, 2));
        assertThrows(ArithmeticException.class, () -> N.splitByChunkCount(wrappedSaturated, 2, true));

        final ImmutableCollection<String> wrappedHugeCopies = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, "x"));
        assertThrows(ArithmeticException.class, () -> N.splitByChunkCount(wrappedHugeCopies, 1));
        assertThrows(ArithmeticException.class, () -> N.concat(List.of(wrappedHugeCopies)));

        final ImmutableCollection<String> smallWrappedCopies = ImmutableCollection.wrap(Collections.nCopies(7, "x"));
        assertEquals(List.of(List.of("x", "x", "x"), List.of("x", "x", "x"), List.of("x")), N.split(smallWrappedCopies, 3));
        assertEquals(List.of(List.of("x", "x"), List.of("x", "x")), N.split(smallWrappedCopies, 2, 6, 2));
        assertEquals(List.of(List.of("x", "x", "x"), List.of("x", "x"), List.of("x", "x")), N.splitByChunkCount(smallWrappedCopies, 3, false));
    }

    // #183: exclude and excludeAll unwrap ImmutableCollection-wrapped Multiset and nCopies views.
    @Test
    void excludeAndExcludeAllHandleWrappedCompactCollectionsWithoutExpansion() {
        final Multiset<String> ms = new Multiset<>(LinkedHashMap.class);
        ms.add("a", Integer.MAX_VALUE);
        ms.add("b", 2);
        final ImmutableCollection<String> wrappedMs = ImmutableCollection.wrap(ms);
        final ImmutableCollection<String> wrappedCopies = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, "a"));

        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            assertEquals(List.of("b", "b"), N.exclude(wrappedMs, "a"));
            assertThrows(ArithmeticException.class, () -> N.exclude(wrappedMs, "b"));

            assertEquals(List.of(), N.exclude(wrappedCopies, "a"));
            assertThrows(ArithmeticException.class, () -> N.exclude(wrappedCopies, "b"));

            assertEquals(List.of("b", "b"), N.excludeAll(wrappedMs, Set.of("a", "c")));
            assertThrows(ArithmeticException.class, () -> N.excludeAll(wrappedMs, Set.of("b", "c")));

            assertEquals(List.of(), N.excludeAll(wrappedCopies, Set.of("a", "c")));
            assertThrows(ArithmeticException.class, () -> N.excludeAll(wrappedCopies, Set.of("b", "c")));
        });
    }

    // #184: snapshotCommands unwraps ImmutableCollection views for runAsync, callAsync, runInParallel, callInParallel.
    @Test
    void asyncAndParallelCommandSnapshotsUnwrapWrappedCompactCollections() {
        final RejectedExecutionException rejection = new RejectedExecutionException("rejected");
        final Executor reject = task -> {
            throw rejection;
        };

        final Callable<Integer> callOne = () -> 1;
        final Throwables.Runnable<Exception> noopRun = () -> {
        };

        final ImmutableCollection<Callable<Integer>> hugeCalls = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, callOne));
        final ImmutableCollection<Throwables.Runnable<Exception>> hugeRuns = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, noopRun));

        assertThrows(ArithmeticException.class, () -> N.callAsync(hugeCalls, reject));
        assertThrows(ArithmeticException.class, () -> N.runAsync(hugeRuns, reject));
        assertThrows(ArithmeticException.class, () -> N.callInParallel(hugeCalls, reject));
        assertThrows(ArithmeticException.class, () -> N.runInParallel(hugeRuns, reject));

        final int validLarge = Integer.MAX_VALUE - 9;
        final ImmutableCollection<Callable<Integer>> largeCalls = ImmutableCollection.wrap(Collections.nCopies(validLarge, callOne));
        final ImmutableCollection<Throwables.Runnable<Exception>> largeRuns = ImmutableCollection.wrap(Collections.nCopies(validLarge, noopRun));

        assertSame(rejection, assertThrows(RejectedExecutionException.class, () -> N.callAsync(largeCalls, reject)));
        assertSame(rejection, assertThrows(RejectedExecutionException.class, () -> N.runAsync(largeRuns, reject)));
        assertSame(rejection, assertThrows(RejectedExecutionException.class, () -> N.callInParallel(largeCalls, reject)));
        assertSame(rejection, assertThrows(RejectedExecutionException.class, () -> N.runInParallel(largeRuns, reject)));

        final Multiset<Callable<Integer>> msCalls = new Multiset<>(LinkedHashMap.class);
        msCalls.add(() -> 1, validLarge - 2);
        msCalls.add(() -> 2, 2);
        final ImmutableCollection<Callable<Integer>> wrappedMsCalls = ImmutableCollection.wrap(msCalls);
        assertSame(rejection, assertThrows(RejectedExecutionException.class, () -> N.callAsync(wrappedMsCalls, reject)));
        assertSame(rejection, assertThrows(RejectedExecutionException.class, () -> N.callInParallel(wrappedMsCalls, reject)));

        msCalls.add(() -> 3, 20);
        assertThrows(ArithmeticException.class, () -> N.callAsync(wrappedMsCalls, reject));
        assertThrows(ArithmeticException.class, () -> N.callInParallel(wrappedMsCalls, reject));
    }

    // #185: callByBatch(Iterable) fails fast on batch-count overflow for sequential Lists and wrapped Multisets.
    @Test
    void callByBatchFailsFastOnOverflowForSequentialListsAndWrappedMultisets() {
        final List<String> hugeSequential = new AbstractSequentialList<>() {
            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }

            @Override
            public ListIterator<String> listIterator(final int index) {
                throw new AssertionError("Must fail fast with ArithmeticException before iterating");
            }
        };

        assertThrows(ArithmeticException.class, () -> N.callByBatch(hugeSequential, 1, List::size));

        // Collections.unmodifiableList(AbstractSequentialList) is neither RandomAccess nor AbstractList.
        final List<String> nonAbstractNonRandomList = Collections.unmodifiableList(hugeSequential);
        assertThrows(ArithmeticException.class, () -> N.callByBatch(nonAbstractNonRandomList, 1, List::size));

        // Wrapped Multiset whose individual runs fit under MAX_ARRAY_SIZE but combined occurrences exceed MAX_ARRAY_SIZE.
        final Multiset<String> ms = new Multiset<>(LinkedHashMap.class);
        ms.add("a", 1_500_000_000);
        ms.add("b", 1_500_000_000);
        final AtomicInteger callbacks = new AtomicInteger();
        assertThrows(ArithmeticException.class, () -> N.callByBatch(ImmutableCollection.wrap(ms), 1, batch -> callbacks.incrementAndGet()));
        assertEquals(0, callbacks.get());

        // Wrapped Multiset with batchSize=2 and sumOfOccurrences() == 2 * Integer.MAX_VALUE.
        final Multiset<String> ms2 = new Multiset<>(LinkedHashMap.class);
        ms2.add("a", Integer.MAX_VALUE);
        ms2.add("b", Integer.MAX_VALUE);
        assertThrows(ArithmeticException.class, () -> N.callByBatch(ImmutableCollection.wrap(ms2), 2, batch -> callbacks.incrementAndGet()));
        assertEquals(0, callbacks.get());
    }

    private static AbandonmentState abandonIteratorAfterFirstCompletion() throws Exception {
        final AtomicReference<WeakReference<Object>> payloadRef = new AtomicReference<>();
        final AtomicReference<Runnable> pendingRef = new AtomicReference<>();
        final AtomicInteger submitted = new AtomicInteger();
        final Executor executor = task -> {
            if (submitted.getAndIncrement() == 0) {
                task.run();
            } else {
                pendingRef.set(task);
            }
        };

        final ObjIterator<Object> iter = N.callAsync(Arrays.<Callable<Object>> asList(() -> {
            final Object marker = new Object();
            payloadRef.set(new WeakReference<>(marker));
            return marker;
        }, () -> "pending"), executor);

        final Field queueField = iter.getClass().getDeclaredField("queue");
        queueField.setAccessible(true);
        final WeakReference<Object> queueRef = new WeakReference<>(queueField.get(iter));
        return new AbandonmentState(queueRef, payloadRef.get(), pendingRef.get());
    }

    private static AbandonmentState rejectSubmissionAfterFirstCompletion() throws Exception {
        final AtomicReference<WeakReference<Object>> payloadRef = new AtomicReference<>();
        final AtomicReference<Runnable> pendingRef = new AtomicReference<>();
        final AtomicInteger submitted = new AtomicInteger();
        final Executor executor = task -> {
            final int idx = submitted.getAndIncrement();
            if (idx == 0) {
                task.run();
            } else if (idx == 1) {
                pendingRef.set(task);
            } else {
                throw new RejectedExecutionException("reject third");
            }
        };

        assertThrows(RejectedExecutionException.class, () -> N.callAsync(Arrays.<Callable<Object>> asList(() -> {
            final Object marker = new Object();
            payloadRef.set(new WeakReference<>(marker));
            return marker;
        }, () -> "pending", () -> "rejected"), executor));

        final Runnable pendingTask = pendingRef.get();
        final Field targetField = pendingTask.getClass().getDeclaredField("target");
        targetField.setAccessible(true);
        @SuppressWarnings("unchecked")
        final WeakReference<Object> queueRef = (WeakReference<Object>) targetField.get(pendingTask);
        return new AbandonmentState(queueRef, payloadRef.get(), pendingTask);
    }

    // #215: CompletionIterator releases its queue on exhaustion, allows GC via WeakReference on abandonment/rejection,
    // and preserves completions across interrupted hasNext() retries.
    @Test
    void completionIteratorReleasesQueueAndRetriesAfterInterrupt() throws Exception {
        // 1. Exhaustion nulls out CompletionIterator.queue even when the caller retains the iterator.
        final Callable<String> doneCall = () -> "done";
        final ObjIterator<String> exhausted = N.callAsync(List.of(doneCall), Runnable::run);
        assertTrue(exhausted.hasNext());
        assertEquals("done", exhausted.next());
        assertFalse(exhausted.hasNext());
        final Field queueField = exhausted.getClass().getDeclaredField("queue");
        queueField.setAccessible(true);
        assertNull(queueField.get(exhausted));

        // 2. Abandoning the iterator allows queue and completed payloads to be collected while a pending task remains alive.
        final AbandonmentState abandoned = abandonIteratorAfterFirstCompletion();
        for (int i = 0; i < 60 && (abandoned.queueRef().get() != null || abandoned.payloadRef().get() != null); i++) {
            System.gc();
            Thread.sleep(10);
        }
        assertNull(abandoned.queueRef().get());
        assertNull(abandoned.payloadRef().get());
        abandoned.pendingTask().run();
        Reference.reachabilityFence(abandoned.pendingTask());

        // 3. Submission rejection also allows queue and completed payloads to be collected while a pending task remains alive.
        final AbandonmentState rejected = rejectSubmissionAfterFirstCompletion();
        for (int i = 0; i < 60 && (rejected.queueRef().get() != null || rejected.payloadRef().get() != null); i++) {
            System.gc();
            Thread.sleep(10);
        }
        assertNull(rejected.queueRef().get());
        assertNull(rejected.payloadRef().get());
        rejected.pendingTask().run();
        Reference.reachabilityFence(rejected.pendingTask());

        // 4. Interrupted hasNext() restores interrupt status, throws UncheckedInterruptedException, and leaves the completion available.
        final List<Runnable> deferred = new ArrayList<>();
        final Callable<String> recoveredCall = () -> "recovered";
        final ObjIterator<String> callIter = N.callAsync(List.of(recoveredCall), deferred::add);
        Thread.currentThread().interrupt();
        try {
            assertThrows(UncheckedInterruptedException.class, callIter::hasNext);
            assertTrue(Thread.interrupted());
        } finally {
            Thread.interrupted();
        }
        deferred.getFirst().run();
        assertTrue(callIter.hasNext());
        assertEquals("recovered", callIter.next());
        assertFalse(callIter.hasNext());

        // Also test interrupting a blocked consumer thread in runAsync's hasNext().
        final List<Runnable> runDeferred = new ArrayList<>();
        final Throwables.Runnable<Exception> noopRun = () -> {
        };
        final ObjIterator<Void> runIter = N.runAsync(List.of(noopRun), runDeferred::add);
        final CountDownLatch started = new CountDownLatch(1);
        final AtomicReference<Throwable> caught = new AtomicReference<>();
        final AtomicReference<Boolean> interruptRestored = new AtomicReference<>();
        final Thread waiter = new Thread(() -> {
            started.countDown();
            try {
                runIter.hasNext();
            } catch (final Throwable t) {
                caught.set(t);
                interruptRestored.set(Thread.interrupted());
            }
        });
        waiter.start();
        assertTrue(started.await(5, TimeUnit.SECONDS));
        for (int i = 0; i < 200 && waiter.getState() != Thread.State.WAITING; i++) {
            Thread.sleep(5);
        }
        waiter.interrupt();
        waiter.join(5000);
        assertFalse(waiter.isAlive());
        assertTrue(caught.get() instanceof UncheckedInterruptedException);
        assertEquals(Boolean.TRUE, interruptRestored.get());

        runDeferred.getFirst().run();
        assertTrue(runIter.hasNext());
        assertNull(runIter.next());
        assertFalse(runIter.hasNext());
    }

    // #230: countOccurrences updates the sole entry in place without re-invoking element.hashCode().
    @Test
    void frequencyMapWithSupplierDoesNotRehashWhenHashCodeMovesRepeatedCursor() {
        final SingleHashKey drainedKey = new SingleHashKey(1);
        final ObjIterator<SingleHashKey> drainingIter = Iterators.repeat(drainedKey, 5);
        drainedKey.onHash = () -> {
            while (drainingIter.hasNext()) {
                drainingIter.next();
            }
        };
        final Map<SingleHashKey, Integer> idResult = N.frequencyMap(drainingIter, IdentityHashMap::new);
        assertEquals(1, idResult.get(drainedKey));
        assertEquals(1, drainedKey.hashCalls.get());

        final SingleHashKey stepKey = new SingleHashKey(2);
        final ObjIterator<SingleHashKey> stepIter = Iterators.repeat(stepKey, 5);
        stepKey.onHash = stepIter::next;
        final Map<SingleHashKey, Integer> treeResult = N.frequencyMap(stepIter, TreeMap::new);
        assertEquals(4, treeResult.get(stepKey));
        assertEquals(1, stepKey.hashCalls.get());

        final SingleHashKey iterableKey = new SingleHashKey(3);
        final ObjIterator<SingleHashKey> iterableCursor = Iterators.repeat(iterableKey, 5);
        iterableKey.onHash = () -> {
            while (iterableCursor.hasNext()) {
                iterableCursor.next();
            }
        };
        final Iterable<SingleHashKey> iterableSource = () -> iterableCursor;
        final Map<SingleHashKey, Integer> iterableResult = N.frequencyMap(iterableSource, IdentityHashMap::new);
        assertEquals(1, iterableResult.get(iterableKey));
        assertEquals(1, iterableKey.hashCalls.get());

        final SingleHashKey rewoundKey = new SingleHashKey(4);
        final ObjListIterator<SingleHashKey> rewoundCursor = ObjListIterator.of(Collections.nCopies(3, rewoundKey));
        rewoundKey.onHash = rewoundCursor::previous;
        final Map<SingleHashKey, Integer> rewoundResult = N.frequencyMap(rewoundCursor, TreeMap::new);
        assertEquals(4, rewoundResult.get(rewoundKey));
        assertEquals(1, rewoundKey.hashCalls.get());
    }

    // #346: Single-index removeAt(null, 0) throws IllegalArgumentException while varargs removeAt(null, int[]{0}) throws IndexOutOfBoundsException.
    @Test
    void removeAtNullArrayContractsRemainDistinctBetweenSingleIndexAndVarargs() {
        assertThrows(IllegalArgumentException.class, () -> N.removeAt((boolean[]) null, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> N.removeAt((boolean[]) null, new int[] { 0 }));
        assertThrows(IllegalArgumentException.class, () -> N.removeAt((char[]) null, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> N.removeAt((char[]) null, new int[] { 0 }));
        assertThrows(IllegalArgumentException.class, () -> N.removeAt((int[]) null, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> N.removeAt((int[]) null, new int[] { 0 }));
        assertThrows(IllegalArgumentException.class, () -> N.removeAt((String[]) null, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> N.removeAt((String[]) null, new int[] { 0 }));
        assertArrayEquals(new boolean[] { true, true }, N.removeAt(new boolean[] { true, false, true, false }, 3, 1, 3));
    }

    // #380: removeAll(customSet, oversizedRepeatedIterator / Iterable) throws ArithmeticException without modifying target.
    @Test
    void removeAllCustomSetWithOversizedRepeatedIteratorThrowsArithmeticExceptionAndLeavesTargetUnmodified() {
        final Set<String> customSet = new HashSet<>() {
        };
        customSet.add("a");
        customSet.add("b");

        assertThrows(ArithmeticException.class, () -> N.removeAll(customSet, Iterators.repeat("x", Long.MAX_VALUE)));
        assertEquals(Set.of("a", "b"), customSet);

        final Iterable<String> nonCollectionIterable = () -> Iterators.repeat("x", Long.MAX_VALUE);
        assertThrows(ArithmeticException.class, () -> N.removeAll(customSet, nonCollectionIterable));
        assertEquals(Set.of("a", "b"), customSet);
    }

    // #381: All four N.asyncExecute / N.asyncExecuteAll overloads cap initial ArrayList allocation for large compact batches.
    @Test
    void asyncExecuteAndAsyncExecuteAllCapInitialAllocationForLargeCompactBatches() {
        final RejectedExecutionException rejection = new RejectedExecutionException("reject");
        final Executor reject = task -> {
            throw rejection;
        };

        final Throwables.Runnable<Exception> noopRun = () -> {
        };
        final Callable<Integer> callOne = () -> 1;
        final List<Throwables.Runnable<Exception>> hugeRuns = Collections.nCopies(Integer.MAX_VALUE, noopRun);
        final List<Callable<Integer>> hugeCalls = Collections.nCopies(Integer.MAX_VALUE, callOne);
        final List<Throwables.Runnable<Exception>> hugeNullRuns = Collections.nCopies(Integer.MAX_VALUE, null);
        final List<Callable<Integer>> hugeNullCalls = Collections.nCopies(Integer.MAX_VALUE, null);

        // 1. N.asyncExecute(List, Executor)
        assertSame(rejection, assertThrows(RejectedExecutionException.class, () -> N.asyncExecute(hugeRuns, reject)));
        assertThrows(IllegalArgumentException.class, () -> N.asyncExecute(hugeNullRuns, reject));

        // 2. N.asyncExecuteAll(Collection)
        assertThrows(IllegalArgumentException.class, () -> N.asyncExecuteAll(hugeNullRuns));
        final Multiset<Throwables.Runnable<Exception>> nullMultiset = new Multiset<>();
        nullMultiset.add(null, Integer.MAX_VALUE);
        assertThrows(IllegalArgumentException.class, () -> N.asyncExecuteAll(nullMultiset));

        // 3. N.asyncExecuteAll(Collection, Executor)
        assertSame(rejection, assertThrows(RejectedExecutionException.class, () -> N.asyncExecuteAll(hugeRuns, reject)));
        assertThrows(IllegalArgumentException.class, () -> N.asyncExecuteAll(hugeNullRuns, reject));

        // 4. N.asyncExecute(Collection, Executor)
        assertSame(rejection, assertThrows(RejectedExecutionException.class, () -> N.asyncExecute(hugeCalls, reject)));
        assertThrows(IllegalArgumentException.class, () -> N.asyncExecute(hugeNullCalls, reject));
    }

    // #382: Bounded initial capacity in 4-arg callByBatch and single hasNext() probing per element in indexed batch methods.
    @Test
    void indexedBatchMethodsBoundInitialCapacityAndProbeHasNextOncePerElement() {
        final RuntimeException boom = new RuntimeException("stop early");
        assertSame(boom, assertThrows(RuntimeException.class, () -> N.callByBatch(Collections.nCopies(Integer.MAX_VALUE, "x"), 1, (idx, v) -> {
            throw boom;
        }, () -> 1)));

        final Multiset<String> hugeMultiset = new Multiset<>();
        hugeMultiset.add("x", Integer.MAX_VALUE);
        assertSame(boom, assertThrows(RuntimeException.class, () -> N.callByBatch(hugeMultiset, 1, (idx, v) -> {
            throw boom;
        }, () -> 1)));

        final class SingleProbeIterator implements Iterator<String> {
            private final Iterator<String> delegate;
            private int hasNextCalls;
            private int nextCalls;
            private int consecutiveHasNext;
            private int maxConsecutiveHasNext;

            SingleProbeIterator(final List<String> items) {
                this.delegate = items.iterator();
            }

            @Override
            public boolean hasNext() {
                hasNextCalls++;
                consecutiveHasNext++;
                if (consecutiveHasNext > maxConsecutiveHasNext) {
                    maxConsecutiveHasNext = consecutiveHasNext;
                }
                return delegate.hasNext();
            }

            @Override
            public String next() {
                consecutiveHasNext = 0;
                nextCalls++;
                return delegate.next();
            }
        }

        final SingleProbeIterator runIter = new SingleProbeIterator(List.of("a", "b", "c"));
        final List<String> seen = new ArrayList<>();
        final AtomicInteger runBatches = new AtomicInteger();
        N.runByBatch(runIter, 2, (idx, val) -> seen.add(idx + ":" + val), () -> runBatches.incrementAndGet());
        assertEquals(List.of("0:a", "1:b", "2:c"), seen);
        assertEquals(2, runBatches.get());
        assertEquals(4, runIter.hasNextCalls);
        assertEquals(3, runIter.nextCalls);
        assertEquals(1, runIter.maxConsecutiveHasNext);

        final SingleProbeIterator callIter = new SingleProbeIterator(List.of("a", "b", "c"));
        final List<String> callSeen = new ArrayList<>();
        final List<String> batchResults = N.callByBatch(callIter, 2, (idx, val) -> callSeen.add(idx + ":" + val), () -> "batch");
        assertEquals(List.of("0:a", "1:b", "2:c"), callSeen);
        assertEquals(List.of("batch", "batch"), batchResults);
        assertEquals(4, callIter.hasNextCalls);
        assertEquals(3, callIter.nextCalls);
        assertEquals(1, callIter.maxConsecutiveHasNext);

        // Empty iterator probes hasNext() exactly once.
        final SingleProbeIterator emptyRun = new SingleProbeIterator(List.of());
        N.runByBatch(emptyRun, 2, (idx, val) -> {
            throw new AssertionError("Should not run");
        }, () -> {
            throw new AssertionError("Should not run");
        });
        assertEquals(1, emptyRun.hasNextCalls);
        assertEquals(0, emptyRun.nextCalls);

        final SingleProbeIterator emptyCall = new SingleProbeIterator(List.of());
        assertEquals(List.of(), N.callByBatch(emptyCall, 2, (idx, val) -> {
            throw new AssertionError("Should not run");
        }, () -> {
            throw new AssertionError("Should not run");
        }));
        assertEquals(1, emptyCall.hasNextCalls);
        assertEquals(0, emptyCall.nextCalls);
    }

    // Pass-2 S3 #1: extremeCandidates retains self-comparison validation for repeated winning Multiset buckets after the first bucket.
    @Test
    @SuppressWarnings({ "rawtypes", "unchecked" })
    void extremeCandidatesValidatesSelfComparisonForRepeatedWinningMultisetBucketsAfterFirst() {
        final Object nonComparable = new Object();
        final Multiset<Object> nullThenNonComparable = new Multiset<>(LinkedHashMap.class);
        nullThenNonComparable.add(null, 1);
        nullThenNonComparable.add(nonComparable, 2);

        final Comparator<Object> naturalNullsLast = Comparator.nullsLast((Comparator) Comparator.naturalOrder());
        final Comparator<Object> naturalNullsFirst = Comparator.nullsFirst((Comparator) Comparator.naturalOrder());

        assertThrows(ClassCastException.class, () -> N.min(nullThenNonComparable, naturalNullsLast));
        assertThrows(ClassCastException.class, () -> N.max(nullThenNonComparable, naturalNullsFirst));
        assertThrows(ClassCastException.class, () -> N.minMax((Iterable) nullThenNonComparable));
        assertThrows(ClassCastException.class, () -> N.minMax(nullThenNonComparable, naturalNullsLast));
        assertThrows(ClassCastException.class, () -> N.minMax(nullThenNonComparable, naturalNullsFirst));
        assertThrows(ClassCastException.class, () -> N.min(nullThenNonComparable, 0, 3, naturalNullsLast));
        assertThrows(ClassCastException.class, () -> N.max(nullThenNonComparable, 0, 3, naturalNullsFirst));
        // Slice [0, 2) contains only one copy of nonComparable, so no self-comparison occurs.
        assertSame(nonComparable, N.min(nullThenNonComparable, 0, 2, naturalNullsLast));
        assertSame(nonComparable, N.max(nullThenNonComparable, 0, 2, naturalNullsFirst));

        final Multiset<Object> nullThenSingleNonComparable = new Multiset<>(LinkedHashMap.class);
        nullThenSingleNonComparable.add(null, 1);
        nullThenSingleNonComparable.add(nonComparable, 1);
        final Pair<?, ?> singleLastPair = N.minMax(nullThenSingleNonComparable, naturalNullsLast);
        assertSame(nonComparable, singleLastPair.left());
        assertNull(singleLastPair.right());
        final Pair<?, ?> singleFirstPair = N.minMax(nullThenSingleNonComparable, naturalNullsFirst);
        assertNull(singleFirstPair.left());
        assertSame(nonComparable, singleFirstPair.right());

        final Multiset<String> nullThenBad = new Multiset<>(LinkedHashMap.class);
        nullThenBad.add(null, 1);
        nullThenBad.add("bad", 2);
        final Comparator<String> rejectBad = (a, b) -> {
            if ("bad".equals(a) || "bad".equals(b)) {
                throw new IllegalStateException("bad");
            }
            return a.compareTo(b);
        };
        final Comparator<String> nullsLastRejectBad = Comparator.nullsLast(rejectBad);
        final Comparator<String> nullsFirstRejectBad = Comparator.nullsFirst(rejectBad);

        assertThrows(IllegalStateException.class, () -> N.min(nullThenBad, nullsLastRejectBad));
        assertThrows(IllegalStateException.class, () -> N.min(nullThenBad, 0, 3, nullsLastRejectBad));
        assertThrows(IllegalStateException.class, () -> N.minMax(nullThenBad, nullsLastRejectBad));

        assertThrows(IllegalStateException.class, () -> N.max(nullThenBad, nullsFirstRejectBad));
        assertThrows(IllegalStateException.class, () -> N.max(nullThenBad, 0, 3, nullsFirstRejectBad));
        assertThrows(IllegalStateException.class, () -> N.minMax(nullThenBad, nullsFirstRejectBad));

        // Compound thenComparing comparator: primary comparison with first bucket short-circuits;
        // repeated second winning bucket must reach secondary comparator.
        final Multiset<String> minThenComparingMs = new Multiset<>(LinkedHashMap.class);
        minThenComparingMs.add("long", 1);
        minThenComparingMs.add("a", 2);
        final AtomicInteger minSecondaryCalls = new AtomicInteger();
        final Comparator<String> byLenThenTrack = Comparator.comparingInt(String::length).thenComparing((a, b) -> {
            minSecondaryCalls.incrementAndGet();
            return a.compareTo(b);
        });

        assertEquals("a", N.min(minThenComparingMs, byLenThenTrack));
        assertTrue(minSecondaryCalls.get() > 0);

        minSecondaryCalls.set(0);
        assertEquals("a", N.min(minThenComparingMs, 0, 3, byLenThenTrack));
        assertTrue(minSecondaryCalls.get() > 0);

        minSecondaryCalls.set(0);
        assertEquals(Pair.of("a", "long"), N.minMax(minThenComparingMs, byLenThenTrack));
        assertTrue(minSecondaryCalls.get() > 0);

        final Multiset<String> maxThenComparingMs = new Multiset<>(LinkedHashMap.class);
        maxThenComparingMs.add("a", 1);
        maxThenComparingMs.add("long", 2);
        final AtomicInteger maxSecondaryCalls = new AtomicInteger();
        final Comparator<String> byLenThenTrackMax = Comparator.comparingInt(String::length).thenComparing((a, b) -> {
            maxSecondaryCalls.incrementAndGet();
            return a.compareTo(b);
        });

        assertEquals("long", N.max(maxThenComparingMs, byLenThenTrackMax));
        assertTrue(maxSecondaryCalls.get() > 0);

        maxSecondaryCalls.set(0);
        assertEquals("long", N.max(maxThenComparingMs, 0, 3, byLenThenTrackMax));
        assertTrue(maxSecondaryCalls.get() > 0);

        maxSecondaryCalls.set(0);
        assertEquals(Pair.of("a", "long"), N.minMax(maxThenComparingMs, byLenThenTrackMax));
        assertTrue(maxSecondaryCalls.get() > 0);
    }

    // Pass-2 S3 #4: N.min, N.max, N.extremeInRange, N.allExtreme, N.occurrenceCursor, N.minMax unwrap occurrenceSource.
    @Test
    void extremeOperationsUnwrapImmutableCollectionOverCompactSources() {
        final Collection<String> wrappedBillionCopies = ImmutableCollection.wrap(Collections.nCopies(1_000_000_000, "a"));
        final Collection<String> wrappedMaxCopies = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, "a"));
        final Collection<String> wrappedSmallCopies = ImmutableCollection.wrap(Collections.nCopies(3, "a"));

        final Multiset<String> multiset = new Multiset<>(LinkedHashMap.class);
        multiset.add("b", 1_000_000_000);
        multiset.add("a", 2);
        multiset.add("z", 3);
        final Collection<String> wrappedMultiset = ImmutableCollection.wrap(multiset);

        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            assertEquals("a", N.min(wrappedBillionCopies));
            assertEquals("a", N.min(wrappedBillionCopies, 0, 1_000_000_000));
            assertEquals("a", N.max(wrappedBillionCopies));
            assertEquals("a", N.max(wrappedBillionCopies, 0, 1_000_000_000));
            assertEquals(Pair.of("a", "a"), N.minMax(wrappedBillionCopies));
            assertEquals(Pair.of("a", "a"), N.minMax(wrappedBillionCopies, Comparator.naturalOrder()));

            assertEquals(List.of("a", "a", "a"), N.minAll(wrappedSmallCopies));
            assertEquals(List.of("a", "a", "a"), N.maxAll(wrappedSmallCopies));
            assertThrows(ArithmeticException.class, () -> N.minAll(wrappedMaxCopies));
            assertThrows(ArithmeticException.class, () -> N.maxAll(wrappedMaxCopies));

            assertEquals("a", N.min(wrappedMultiset));
            assertEquals("a", N.min(wrappedMultiset, 0, wrappedMultiset.size()));
            assertEquals("z", N.max(wrappedMultiset));
            assertEquals("z", N.max(wrappedMultiset, 0, wrappedMultiset.size()));
            assertEquals(List.of("a", "a"), N.minAll(wrappedMultiset));
            assertEquals(List.of("z", "z", "z"), N.maxAll(wrappedMultiset));
            assertEquals(Pair.of("a", "z"), N.minMax(wrappedMultiset));
            assertEquals(Pair.of("a", "z"), N.minMax(wrappedMultiset, Comparator.naturalOrder()));
        });
    }

    // Pass-2 S3 #5: N.appendChild unwraps ImmutableCollection-wrapped CopiesList for exact Multiset destinations.
    @Test
    void concatUnwrapsWrappedCopiesListIntoExactMultisetInConstantTime() {
        final Object element = new Object();
        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            final Multiset<Object> result = N.concat(List.of(ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, element))),
                    sz -> new Multiset<>());
            assertEquals(Integer.MAX_VALUE, result.count(element));
            assertEquals(1, result.countOfDistinctElements());
        });
    }
}
