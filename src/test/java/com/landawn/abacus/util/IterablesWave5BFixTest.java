package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.sql.Timestamp;
import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.Date;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.Spliterator;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.u.Nullable;
import com.landawn.abacus.util.u.OptionalInt;

public class IterablesWave5BFixTest extends TestBase {

    // =========================================================================
    // #27 & #212: RandomAccessReverseList.forEach null checks, index-readable
    // fixed-size/immutable lists, and ArrayList fail-fast CME
    // =========================================================================

    @Test
    void randomAccessReverseListForEachRejectsNullAction() {
        assertThrows(NullPointerException.class, () -> Iterables.asReversed(new ArrayList<>(List.of(1, 2, 3))).forEach(null));
        assertThrows(NullPointerException.class, () -> Iterables.asReversed(new ArrayList<Integer>()).forEach(null));
        assertThrows(NullPointerException.class, () -> Iterables.asReversed(Arrays.asList(1, 2)).forEach(null));
        assertThrows(NullPointerException.class, () -> Iterables.asReversed(Arrays.<Integer> asList()).forEach(null));
        assertThrows(NullPointerException.class, () -> Iterables.asReversed(List.<Integer> of()).forEach(null));
        assertThrows(NullPointerException.class, () -> Iterables.asReversed(List.of(1)).forEach(null));
        assertThrows(NullPointerException.class, () -> Iterables.asReversed(List.of(1, 2)).forEach(null));
        assertThrows(NullPointerException.class, () -> Iterables.asReversed(List.of(1, 2, 3, 4)).forEach(null));
    }

    @Test
    void randomAccessReverseListForEachCoversIndexReadableFixedAndImmutableLists() {
        final List<String> arraysList = Arrays.asList("a", null, "b", "c");
        final List<String> seenArrays = new ArrayList<>();
        Iterables.asReversed(arraysList).forEach(seenArrays::add);
        assertEquals(Arrays.asList("c", "b", null, "a"), seenArrays);

        final List<String> emptyArrays = Arrays.asList();
        final List<String> seenEmptyArrays = new ArrayList<>();
        Iterables.asReversed(emptyArrays).forEach(seenEmptyArrays::add);
        assertTrue(seenEmptyArrays.isEmpty());

        // Exercise every List.of shape (0, 1, 2, 3+ elements) routed to InternalUtil.isIndexReadable
        final List<List<String>> immutableShapes = List.of(List.<String> of(), List.of("only"), List.of("a", "b"), List.of("a", "b", "c", "d"));
        final List<List<String>> expectedReversed = List.of(List.<String> of(), List.of("only"), List.of("b", "a"), List.of("d", "c", "b", "a"));

        for (int i = 0; i < immutableShapes.size(); i++) {
            final List<String> seen = new ArrayList<>();
            Iterables.asReversed(immutableShapes.get(i)).forEach(seen::add);
            assertEquals(expectedReversed.get(i), seen);
        }

        // Non-structural set on Arrays.asList is allowed during iteration
        final List<String> mutableFixed = Arrays.asList("x", "y", "z");
        final List<String> seenFixed = new ArrayList<>();
        Iterables.asReversed(mutableFixed).forEach(v -> {
            seenFixed.add(v);
            if ("z".equals(v)) {
                mutableFixed.set(0, "X");
            }
        });
        assertEquals(List.of("z", "y", "X"), seenFixed);
    }

    @Test
    void randomAccessReverseListForEachPreservesArrayListFailFastCme() {
        // 1. Shrinking via clear() must throw CME, not IndexOutOfBoundsException
        final List<String> clearList = new ArrayList<>(List.of("a", "b", "c"));
        final List<String> clearRev = Iterables.asReversed(clearList);
        assertThrows(ConcurrentModificationException.class, () -> clearRev.forEach(v -> clearList.clear()));

        // 2. Shrinking via remove(0) must throw CME
        final List<String> removeHeadList = new ArrayList<>(List.of("a", "b", "c"));
        final List<String> removeHeadRev = Iterables.asReversed(removeHeadList);
        assertThrows(ConcurrentModificationException.class, () -> removeHeadRev.forEach(v -> removeHeadList.remove(0)));

        // 3. Removing tail element via backing list or reversed view must throw CME
        final List<String> removeTailList = new ArrayList<>(List.of("a", "b", "c"));
        final List<String> removeTailRev = Iterables.asReversed(removeTailList);
        assertThrows(ConcurrentModificationException.class, () -> removeTailRev.forEach(v -> removeTailRev.remove(0)));

        // 4. Growing via add(...) must throw CME
        final List<String> addTailList = new ArrayList<>(List.of("a", "b", "c"));
        final List<String> addTailRev = Iterables.asReversed(addTailList);
        assertThrows(ConcurrentModificationException.class, () -> addTailRev.forEach(v -> addTailList.add("d")));

        // 5. Inserting at index 0 shifts elements right while descending and must throw CME
        final List<String> insertHeadList = new ArrayList<>(List.of("a", "b", "c"));
        final List<String> insertHeadRev = Iterables.asReversed(insertHeadList);
        assertThrows(ConcurrentModificationException.class, () -> insertHeadRev.forEach(v -> insertHeadList.add(0, "x")));
    }

    @Test
    void randomAccessReverseListForEachHandlesArrayListNormalAndCopyOnWrite() {
        final List<String> arrayList = new ArrayList<>(Arrays.asList("first", null, "last"));
        final List<String> seen = new ArrayList<>();
        Iterables.asReversed(arrayList).forEach(seen::add);
        assertEquals(Arrays.asList("last", null, "first"), seen);

        // Non-structural set on ArrayList does not increment modCount
        final List<String> updated = new ArrayList<>();
        Iterables.asReversed(arrayList).forEach(v -> {
            updated.add(v);
            if ("last".equals(v)) {
                arrayList.set(0, "FIRST");
            }
        });
        assertEquals(Arrays.asList("last", null, "FIRST"), updated);

        // CopyOnWriteArrayList falls through to snapshot iterator
        final CopyOnWriteArrayList<Integer> cow = new CopyOnWriteArrayList<>(List.of(10, 20, 30));
        final List<Integer> cowSeen = new ArrayList<>();
        Iterables.asReversed(cow).forEach(v -> {
            cowSeen.add(v);
            cow.clear();
        });
        assertEquals(List.of(30, 20, 10), cowSeen);
    }

    // =========================================================================
    // #28: symmetricDifference forEach & spliterator().forEachRemaining must
    // not acquire opposite lock orders (AB-BA deadlock) on synchronized sets
    // =========================================================================

    @Test
    void symmetricDifferenceForEachAndSpliteratorNeverNestOppositeSetLocks() {
        final AtomicBoolean set1Locked = new AtomicBoolean();
        final AtomicBoolean set2Locked = new AtomicBoolean();

        final Set<Integer> set1 = new LinkedHashSet<>(Arrays.asList(1, 2, null, 3)) {
            private static final long serialVersionUID = 1L;

            @Override
            public void forEach(final Consumer<? super Integer> action) {
                set1Locked.set(true);
                try {
                    super.forEach(action);
                } finally {
                    set1Locked.set(false);
                }
            }

            @Override
            public boolean contains(final Object o) {
                assertFalse(set2Locked.get(), "Must not hold set2's forEach lock while calling set1.contains");
                return super.contains(o);
            }
        };

        final Set<Integer> set2 = new LinkedHashSet<>(Arrays.asList(2, 3, 4, 5)) {
            private static final long serialVersionUID = 1L;

            @Override
            public void forEach(final Consumer<? super Integer> action) {
                set2Locked.set(true);
                try {
                    super.forEach(action);
                } finally {
                    set2Locked.set(false);
                }
            }

            @Override
            public boolean contains(final Object o) {
                assertFalse(set1Locked.get(), "Must not hold set1's forEach lock while calling set2.contains");
                return super.contains(o);
            }
        };

        final Iterables.SetView<Integer> view = Iterables.symmetricDifference(set1, set2);
        final List<Integer> expected = Arrays.asList(1, null, 4, 5);

        final List<Integer> viaForEach = new ArrayList<>();
        view.forEach(viaForEach::add);
        assertEquals(expected, viaForEach);

        final List<Integer> viaSpliterator = new ArrayList<>();
        final Spliterator<Integer> spBulk = view.spliterator();
        spBulk.forEachRemaining(viaSpliterator::add);
        assertEquals(expected, viaSpliterator);

        final List<Integer> viaSplitMixed = new ArrayList<>();
        final Spliterator<Integer> spMixed = view.spliterator();
        assertTrue(spMixed.tryAdvance(viaSplitMixed::add));
        spMixed.forEachRemaining(viaSplitMixed::add);
        assertEquals(expected, viaSplitMixed);

        assertEquals(expected, view.stream().toList());
        assertEquals(4L, view.stream().count());
    }

    @Test
    void symmetricDifferenceConcurrentReadOnlyTraversalsOnSynchronizedSetsDoNotDeadlock() throws Exception {
        final Set<Integer> raw1 = new LinkedHashSet<>();
        final Set<Integer> raw2 = new LinkedHashSet<>();
        for (int i = 0; i < 64; i++) {
            raw1.add(i);
            raw2.add(i + 32);
        }

        final Set<Integer> sync1 = Collections.synchronizedSet(raw1);
        final Set<Integer> sync2 = Collections.synchronizedSet(raw2);
        final Iterables.SetView<Integer> view = Iterables.symmetricDifference(sync1, sync2);
        final int expectedSize = 64;

        final int threadCount = 4;
        final CountDownLatch ready = new CountDownLatch(threadCount);
        final CountDownLatch start = new CountDownLatch(1);
        final AtomicReference<Throwable> failure = new AtomicReference<>();
        final Thread[] threads = new Thread[threadCount];

        for (int t = 0; t < threadCount; t++) {
            final int id = t;
            threads[t] = new Thread(() -> {
                ready.countDown();
                try {
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                    for (int iter = 0; iter < 150; iter++) {
                        if ((id & 1) == 0) {
                            final List<Integer> out = new ArrayList<>(expectedSize);
                            view.forEach(out::add);
                            assertEquals(expectedSize, out.size());
                        } else {
                            final List<Integer> out = view.stream().toList();
                            assertEquals(expectedSize, out.size());
                        }
                    }
                } catch (final Throwable ex) {
                    failure.compareAndSet(null, ex);
                }
            }, "symDiff-reader-" + t);
            threads[t].setDaemon(true);
            threads[t].start();
        }

        assertTrue(ready.await(5, TimeUnit.SECONDS));
        start.countDown();

        for (final Thread thread : threads) {
            thread.join(TimeUnit.SECONDS.toMillis(10));
            assertFalse(thread.isAlive(), "Concurrent symmetricDifference read-only traversal deadlocked or stalled");
        }

        if (failure.get() != null) {
            fail("Concurrent symmetricDifference traversal failed", failure.get());
        }
    }

    @Test
    void symmetricDifferenceForEachPreservesNullChecksAndEdgeCases() {
        final Set<String> s1 = new LinkedHashSet<>(Arrays.asList("a", "b"));
        final Set<String> s2 = new LinkedHashSet<>(Arrays.asList("b", "c"));
        final Iterables.SetView<String> view = Iterables.symmetricDifference(s1, s2);

        assertThrows(NullPointerException.class, () -> view.forEach(null));
        assertThrows(NullPointerException.class, () -> Iterables.symmetricDifference(new LinkedHashSet<String>(), new LinkedHashSet<String>()).forEach(null));

        final List<String> seen = new ArrayList<>();
        view.forEach(seen::add);
        assertEquals(List.of("a", "c"), seen);

        // Identical sets yield empty forEach
        final List<String> identicalSeen = new ArrayList<>();
        Iterables.symmetricDifference(s1, new LinkedHashSet<>(s1)).forEach(identicalSeen::add);
        assertTrue(identicalSeen.isEmpty());
    }

    // =========================================================================
    // #76: findFirstAndLast(Collection, Predicate) preserves Multiset reverse
    // entry-snapshot fast path
    // =========================================================================

    @Test
    void findFirstAndLastPreservesMultisetReverseEntrySnapshotFastPath() {
        final Multiset<String> counts = new Multiset<>(LinkedHashMap.class);
        counts.add("first", Integer.MAX_VALUE);
        counts.add("middle");
        counts.add(null, Integer.MAX_VALUE);

        final AtomicInteger predicateCalls = new AtomicInteger();
        final Pair<Nullable<String>, Nullable<String>> allMatch = Iterables.findFirstAndLast(counts, v -> {
            predicateCalls.incrementAndGet();
            return true;
        });

        assertEquals(Nullable.of("first"), allMatch.left());
        assertEquals(Nullable.of(null), allMatch.right());
        assertEquals(2, predicateCalls.get(), "Expected O(1) first + O(distinct) reverse entry-snapshot last");

        counts.removeAllOccurrencesOf((String) null);
        predicateCalls.set(0);
        final Pair<Nullable<String>, Nullable<String>> firstOnly = Iterables.findFirstAndLast(counts, v -> {
            predicateCalls.incrementAndGet();
            return "first".equals(v);
        });
        assertEquals(Nullable.of("first"), firstOnly.left());
        assertEquals(Nullable.of("first"), firstOnly.right());
        // Forward: "first" (match -> 1 call); reverse: "middle" (miss -> 1 call), "first" (match -> 1 call)
        assertEquals(3, predicateCalls.get());

        // Low-multiplicity Multiset, single match, no match, and empty Multiset
        final Multiset<String> small = new Multiset<>(LinkedHashMap.class);
        small.add("a", 2);
        small.add("b", 1);
        small.add("c", 2);
        assertEquals(Pair.of(Nullable.of("a"), Nullable.of("c")), Iterables.findFirstAndLast(small, v -> !"b".equals(v)));
        assertEquals(Pair.of(Nullable.of("b"), Nullable.of("b")), Iterables.findFirstAndLast(small, "b"::equals));
        assertEquals(Pair.of(Nullable.empty(), Nullable.empty()), Iterables.findFirstAndLast(small, "z"::equals));
        assertEquals(Pair.of(Nullable.empty(), Nullable.empty()), Iterables.findFirstAndLast(new Multiset<String>(), v -> true));
    }

    // =========================================================================
    // #77: findFirstAndLastIndex(Collection, Predicate) preserves Multiset fast
    // path and findFirstAndLastIndexSinglePass fails fast on index overflow
    // =========================================================================

    @Test
    void findFirstAndLastIndexPreservesMultisetReverseEntrySnapshotFastPath() {
        final Multiset<String> counts = new Multiset<>(LinkedHashMap.class);
        counts.add("first", Integer.MAX_VALUE);
        counts.add("last");
        counts.add(null, Integer.MAX_VALUE);

        final AtomicInteger predicateCalls = new AtomicInteger();
        assertThrows(ArithmeticException.class, () -> Iterables.findFirstAndLastIndex(counts, v -> {
            predicateCalls.incrementAndGet();
            return true;
        }));
        // 1 call in N.findFirstIndex ("first" at 0) + 1 call in N.findLastIndex (null at 2 * Integer.MAX_VALUE -> overflow)
        assertEquals(2, predicateCalls.get());

        counts.removeAllOccurrencesOf((String) null);

        predicateCalls.set(0);
        final Pair<OptionalInt, OptionalInt> fullSpan = Iterables.findFirstAndLastIndex(counts, v -> {
            predicateCalls.incrementAndGet();
            return true;
        });
        assertEquals(Pair.of(OptionalInt.of(0), OptionalInt.of(Integer.MAX_VALUE)), fullSpan);
        assertEquals(2, predicateCalls.get());

        predicateCalls.set(0);
        final Pair<OptionalInt, OptionalInt> firstSpan = Iterables.findFirstAndLastIndex(counts, v -> {
            predicateCalls.incrementAndGet();
            return "first".equals(v);
        });
        assertEquals(Pair.of(OptionalInt.of(0), OptionalInt.of(Integer.MAX_VALUE - 1)), firstSpan);
        // Forward: "first" (match -> 1 call); reverse: "last" (miss -> 1 call), "first" (match -> 1 call)
        assertEquals(3, predicateCalls.get());

        // Low-multiplicity Multiset edge cases
        final Multiset<String> small = new Multiset<>(LinkedHashMap.class);
        small.add("a", 2);
        small.add("b", 1);
        small.add("c", 2);
        assertEquals(Pair.of(OptionalInt.of(0), OptionalInt.of(4)), Iterables.findFirstAndLastIndex(small, v -> !"b".equals(v)));
        assertEquals(Pair.of(OptionalInt.of(2), OptionalInt.of(2)), Iterables.findFirstAndLastIndex(small, "b"::equals));
        assertEquals(Pair.of(OptionalInt.empty(), OptionalInt.empty()), Iterables.findFirstAndLastIndex(small, "z"::equals));
        assertEquals(Pair.of(OptionalInt.empty(), OptionalInt.empty()), Iterables.findFirstAndLastIndex(new Multiset<String>(), v -> true));
    }

    @Test
    void findFirstAndLastIndexSinglePassFailsFastOnIndexOverflow() {
        // Guarded collection that fails the test if iteration continues past the overflowing match
        final class GuardedCollection extends AbstractCollection<String> {
            private final List<String> elements;
            private final int failAtReadIndex;
            int reads;

            GuardedCollection(final List<String> elements, final int failAtReadIndex) {
                this.elements = elements;
                this.failAtReadIndex = failAtReadIndex;
            }

            @Override
            public Iterator<String> iterator() {
                return new Iterator<>() {
                    private int pos;

                    @Override
                    public boolean hasNext() {
                        return pos < elements.size();
                    }

                    @Override
                    public String next() {
                        if (pos >= failAtReadIndex) {
                            fail("Should have failed fast with ArithmeticException before reading index " + pos);
                        }
                        reads++;
                        return elements.get(pos++);
                    }
                };
            }

            @Override
            public int size() {
                return elements.size();
            }
        }

        // Case 1: First match occurs at Integer.MAX_VALUE + 1 -> must fail immediately without reading sentinel
        final GuardedCollection firstOverflow = new GuardedCollection(List.of("skip", "match", "sentinel"), 2);
        assertThrows(ArithmeticException.class, () -> Iterables.findFirstAndLastIndexSinglePass(firstOverflow, "match"::equals, Integer.MAX_VALUE));
        assertEquals(2, firstOverflow.reads);

        // Case 2: First match fits in int, later match occurs at Integer.MAX_VALUE + 1 -> must fail immediately
        final GuardedCollection laterOverflow = new GuardedCollection(List.of("match", "skip", "match", "sentinel"), 3);
        assertThrows(ArithmeticException.class, () -> Iterables.findFirstAndLastIndexSinglePass(laterOverflow, "match"::equals, Integer.MAX_VALUE - 1L));
        assertEquals(3, laterOverflow.reads);

        // Case 3: Match at exact Integer.MAX_VALUE followed by non-matching elements past Integer.MAX_VALUE succeeds
        final Collection<String> boundaryMatch = List.of("match", "skip1", "skip2");
        final Pair<OptionalInt, OptionalInt> atMax = Iterables.findFirstAndLastIndexSinglePass(boundaryMatch, "match"::equals, Integer.MAX_VALUE);
        assertEquals(Pair.of(OptionalInt.of(Integer.MAX_VALUE), OptionalInt.of(Integer.MAX_VALUE)), atMax);
        assertSame(atMax.left(), atMax.right());

        // Case 4: No matches past Integer.MAX_VALUE returns empty without throwing
        final Pair<OptionalInt, OptionalInt> noMatch = Iterables.findFirstAndLastIndexSinglePass(List.of("skip1", "skip2"), "match"::equals,
                Integer.MAX_VALUE + 1L);
        assertEquals(Pair.of(OptionalInt.empty(), OptionalInt.empty()), noMatch);

        // Normal HashSet still exercises the single-pass path cleanly
        final Set<Integer> hashSet = new HashSet<>(Arrays.asList(10, 20, 30));
        final Pair<OptionalInt, OptionalInt> hashPair = Iterables.findFirstAndLastIndex(hashSet, v -> v >= 10);
        assertEquals(OptionalInt.of(0), hashPair.left());
        assertEquals(OptionalInt.of(2), hashPair.right());
    }

    // =========================================================================
    // #116: Slice.forEach on ArrayList-backed full slices preserves fail-fast
    // CME and bounds
    // =========================================================================

    @Test
    void sliceForEachPreservesFailFastCmeOnFullArrayListSlices() {
        // 1. Shrinking via clear() throws CME (not IndexOutOfBoundsException)
        final List<String> clearList = new ArrayList<>(List.of("a", "b", "c"));
        final Iterables.Slice<String> clearSlice = new Iterables.Slice<>(clearList, 0, clearList.size());
        assertThrows(ConcurrentModificationException.class, () -> clearSlice.forEach(e -> clearList.clear()));

        // 2. Shrinking via remove(0) on 3-element and 2-element ArrayList throws CME
        final List<String> remove3 = new ArrayList<>(List.of("a", "b", "c"));
        final Iterables.Slice<String> slice3 = new Iterables.Slice<>(remove3, 0, remove3.size());
        assertThrows(ConcurrentModificationException.class, () -> slice3.forEach(e -> remove3.remove(0)));

        final List<String> remove2 = new ArrayList<>(List.of("a", "b"));
        final Iterables.Slice<String> slice2 = new Iterables.Slice<>(remove2, 0, remove2.size());
        assertThrows(ConcurrentModificationException.class, () -> slice2.forEach(e -> remove2.remove(0)));

        // 3. Growing via add(...) throws CME
        final List<String> growList = new ArrayList<>(List.of("a", "b", "c"));
        final Iterables.Slice<String> growSlice = new Iterables.Slice<>(growList, 0, growList.size());
        assertThrows(ConcurrentModificationException.class, () -> growSlice.forEach(e -> growList.add("d")));

        // 4. Null action check
        assertThrows(NullPointerException.class, () -> slice3.forEach(null));
    }

    @Test
    void sliceForEachRespectsToIndexWhenBackingArrayListGrowsOrShrinks() {
        final List<String> list = new ArrayList<>(List.of("a", "b", "c"));
        final Iterables.Slice<String> fullSlice = new Iterables.Slice<>(list, 0, 3);

        // Normal full traversal
        final List<String> initial = new ArrayList<>();
        fullSlice.forEach(initial::add);
        assertEquals(List.of("a", "b", "c"), initial);

        // Backing grows after Slice creation: forEach must stay clamped to [0, 3) and still detect CME
        list.add("d");
        final List<String> clamped = new ArrayList<>();
        fullSlice.forEach(clamped::add);
        assertEquals(List.of("a", "b", "c"), clamped);
        assertThrows(ConcurrentModificationException.class, () -> fullSlice.forEach(e -> list.add("e")));

        // Backing shrinks below toIndex before forEach: visits only remaining elements
        list.clear();
        list.addAll(List.of("x", "y"));
        final List<String> shrunk = new ArrayList<>();
        fullSlice.forEach(shrunk::add);
        assertEquals(List.of("x", "y"), shrunk);
    }

    @Test
    void sliceForEachCoversFixedSizeImmutableAndPartialListSlices() {
        // Arrays$ArrayList and List.of full slices (non-resizable isIndexReadable branch)
        final Iterables.Slice<String> arraysSlice = new Iterables.Slice<>(Arrays.asList("a", null, "b"), 0, 3);
        final List<String> arraysSeen = new ArrayList<>();
        arraysSlice.forEach(arraysSeen::add);
        assertEquals(Arrays.asList("a", null, "b"), arraysSeen);
        assertThrows(NullPointerException.class, () -> arraysSlice.forEach(null));

        final Iterables.Slice<String> arrayCtorSlice = new Iterables.Slice<>(new String[] { "p", "q", "r" }, 0, 3);
        final List<String> arrayCtorSeen = new ArrayList<>();
        arrayCtorSlice.forEach(arrayCtorSeen::add);
        assertEquals(List.of("p", "q", "r"), arrayCtorSeen);

        final Iterables.Slice<String> listOfSlice = new Iterables.Slice<>(List.of("m", "n", "o"), 0, 3);
        final List<String> listOfSeen = new ArrayList<>();
        listOfSlice.forEach(listOfSeen::add);
        assertEquals(List.of("m", "n", "o"), listOfSeen);

        // Partial ArrayList slice (SubList backing)
        final List<String> partialBacking = new ArrayList<>(List.of("a", "b", "c", "d"));
        final Iterables.Slice<String> partialSlice = new Iterables.Slice<>(partialBacking, 1, 3);
        final List<String> partialSeen = new ArrayList<>();
        partialSlice.forEach(partialSeen::add);
        assertEquals(List.of("b", "c"), partialSeen);
        assertThrows(ConcurrentModificationException.class, () -> partialSlice.forEach(e -> partialBacking.add("z")));
    }

    // =========================================================================
    // #299, #300, #373: intersection and difference iterators throw
    // IllegalStateException on recursive selection reads
    // =========================================================================

    @Test
    void intersectionIteratorThrowsIllegalStateExceptionOnRecursiveSelectionAndRecovers() {
        final AtomicReference<ObjIterator<Integer>> cursor = new AtomicReference<>();
        final AtomicInteger recursiveChecks = new AtomicInteger();

        final Set<Integer> first = new LinkedHashSet<>(Arrays.asList(1, 2, null, 3, 4)) {
            private static final long serialVersionUID = 1L;

            @Override
            public Iterator<Integer> iterator() {
                final Iterator<Integer> delegate = super.iterator();
                return new Iterator<>() {
                    private boolean probed;

                    @Override
                    public boolean hasNext() {
                        return delegate.hasNext();
                    }

                    @Override
                    public Integer next() {
                        if (!probed) {
                            probed = true;
                            recursiveChecks.incrementAndGet();
                            assertThrows(IllegalStateException.class, cursor.get()::hasNext);
                            assertThrows(IllegalStateException.class, cursor.get()::next);
                            assertThrows(IllegalStateException.class, () -> cursor.get().forEachRemaining(v -> {
                            }));
                        }
                        return delegate.next();
                    }
                };
            }
        };

        final Set<Integer> second = new LinkedHashSet<>(Arrays.asList(2, null, 4, 5)) {
            private static final long serialVersionUID = 1L;
            private boolean probed;

            @Override
            public boolean contains(final Object candidate) {
                if (!probed) {
                    probed = true;
                    recursiveChecks.incrementAndGet();
                    assertThrows(IllegalStateException.class, cursor.get()::hasNext);
                    assertThrows(IllegalStateException.class, cursor.get()::next);
                    assertThrows(IllegalStateException.class, () -> cursor.get().forEachRemaining(v -> {
                    }));
                }
                return super.contains(candidate);
            }
        };

        final ObjIterator<Integer> iter = Iterables.intersection(first, second).iterator();
        cursor.set(iter);

        assertTrue(iter.hasNext());
        assertTrue(iter.hasNext());
        assertEquals(2, iter.next());
        assertTrue(iter.hasNext());
        assertNull(iter.next());
        assertEquals(4, iter.next());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(2, recursiveChecks.get());
    }

    @Test
    void differenceIteratorThrowsIllegalStateExceptionOnRecursiveSelectionAndRecovers() {
        final AtomicReference<ObjIterator<Integer>> cursor = new AtomicReference<>();
        final AtomicInteger recursiveChecks = new AtomicInteger();

        final Set<Integer> first = new LinkedHashSet<>(Arrays.asList(1, 2, null, 3, 4)) {
            private static final long serialVersionUID = 1L;

            @Override
            public Iterator<Integer> iterator() {
                final Iterator<Integer> delegate = super.iterator();
                return new Iterator<>() {
                    private boolean probed;

                    @Override
                    public boolean hasNext() {
                        return delegate.hasNext();
                    }

                    @Override
                    public Integer next() {
                        if (!probed) {
                            probed = true;
                            recursiveChecks.incrementAndGet();
                            assertThrows(IllegalStateException.class, cursor.get()::hasNext);
                            assertThrows(IllegalStateException.class, cursor.get()::next);
                            assertThrows(IllegalStateException.class, () -> cursor.get().forEachRemaining(v -> {
                            }));
                        }
                        return delegate.next();
                    }
                };
            }
        };

        final Set<Integer> second = new LinkedHashSet<>(Arrays.asList(1, 3)) {
            private static final long serialVersionUID = 1L;
            private boolean probed;

            @Override
            public boolean contains(final Object candidate) {
                if (!probed) {
                    probed = true;
                    recursiveChecks.incrementAndGet();
                    assertThrows(IllegalStateException.class, cursor.get()::hasNext);
                    assertThrows(IllegalStateException.class, cursor.get()::next);
                    assertThrows(IllegalStateException.class, () -> cursor.get().forEachRemaining(v -> {
                    }));
                }
                return super.contains(candidate);
            }
        };

        final ObjIterator<Integer> iter = Iterables.difference(first, second).iterator();
        cursor.set(iter);

        assertTrue(iter.hasNext());
        assertTrue(iter.hasNext());
        assertEquals(2, iter.next());
        assertTrue(iter.hasNext());
        assertNull(iter.next());
        assertEquals(4, iter.next());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(2, recursiveChecks.get());
    }

    // =========================================================================
    // #374: CartesianList.sameAxis unaligned cycle period branch (aligned == false)
    // =========================================================================

    @Test
    void cartesianProductSameAxisHandlesUnalignedCyclePeriods() {
        // Shape A: 2 x 3 x 4 = 24 -> axis 1 has step=4, cycle=12 (storedLeft=3 >= 2)
        // Shape B: 4 x 3 x 2 = 24 -> axis 1 has step=2, cycle=6  (storedRight=3 >= 2)
        // period = gcd(12, 6) = 6; period % leftStep (6 % 4 == 2 != 0) => aligned == false.
        // Reversing operand order tests period % rightStep != 0 as well.
        final List<List<Integer>> constA = Iterables.cartesianProduct(List.of(0, 0), List.of(1, 1, 1), List.of(2, 2, 2, 2));
        final List<List<Integer>> constB = Iterables.cartesianProduct(List.of(0, 0, 0, 0), List.of(1, 1, 1), List.of(2, 2));

        assertEquals(constA, constB);
        assertEquals(constB, constA);
        assertEquals(constA.hashCode(), constB.hashCode());
        assertEquals(new ArrayList<>(constA), new ArrayList<>(constB));

        // Constant null axes with aligned == false
        final List<List<Integer>> nullConstA = Iterables.cartesianProduct(List.of(0, 0), Arrays.asList((Integer) null, null, null), List.of(2, 2, 2, 2));
        final List<List<Integer>> nullConstB = Iterables.cartesianProduct(List.of(0, 0, 0, 0), Arrays.asList((Integer) null, null, null), List.of(2, 2));
        assertEquals(nullConstA, nullConstB);
        assertEquals(nullConstB, nullConstA);
        assertEquals(nullConstA.hashCode(), nullConstB.hashCode());

        // Unequal at index 0
        final List<List<Integer>> diffFirstB = Iterables.cartesianProduct(List.of(0, 0, 0, 0), List.of(9, 9, 9), List.of(2, 2));
        assertFalse(constA.equals(diffFirstB));
        assertFalse(diffFirstB.equals(constA));

        // Non-constant left axis (matches at index 0, diverges later)
        final List<List<Integer>> nonConstLeft = Iterables.cartesianProduct(List.of(0, 0), List.of(1, 1, 9), List.of(2, 2, 2, 2));
        assertFalse(nonConstLeft.equals(constB));
        assertFalse(constB.equals(nonConstLeft));

        // Non-constant right axis (matches at index 0, diverges later)
        final List<List<Integer>> nonConstRight = Iterables.cartesianProduct(List.of(0, 0, 0, 0), List.of(1, 1, 9), List.of(2, 2));
        assertFalse(constA.equals(nonConstRight));
        assertFalse(nonConstRight.equals(constA));

        // Identical non-constant axis elements [1, 2, 1] at unaligned strides produce different tuple sequences
        final List<List<Integer>> nonConstBothA = Iterables.cartesianProduct(List.of(0, 0), List.of(1, 2, 1), List.of(2, 2, 2, 2));
        final List<List<Integer>> nonConstBothB = Iterables.cartesianProduct(List.of(0, 0, 0, 0), List.of(1, 2, 1), List.of(2, 2));
        assertFalse(nonConstBothA.equals(nonConstBothB));
        assertFalse(nonConstBothB.equals(nonConstBothA));
        assertFalse(new ArrayList<>(nonConstBothA).equals(new ArrayList<>(nonConstBothB)));
    }

    @Test
    void cartesianProductSameAxisUnalignedCycleHandlesAsymmetricDateTimestampEquality() {
        final Date date = new Date(1_000L);
        final Timestamp ts = new Timestamp(1_000L);
        // Sanity check asymmetry: Date.equals(Timestamp) is true, Timestamp.equals(Date) is false
        assertTrue(date.equals(ts));
        assertFalse(ts.equals(date));

        // Case 1: Mixed classes at index 0 (!sameType(left[0], right[0]) -> sameBlocks fallback)
        final List<List<Object>> allDatesA = Iterables.<Object> cartesianProduct(List.of(0, 0), List.<Date> of(date, date, date), List.of(2, 2, 2, 2));
        final List<List<Object>> allTimestampsB = Iterables.<Object> cartesianProduct(List.of(0, 0, 0, 0), List.<Date> of(ts, ts, ts), List.of(2, 2));
        assertEquals(new ArrayList<>(allDatesA).equals(new ArrayList<>(allTimestampsB)), allDatesA.equals(allTimestampsB));
        assertTrue(allDatesA.equals(allTimestampsB));
        assertFalse(allTimestampsB.equals(allDatesA));

        // Mixed left [date, ts, date] vs all-ts right -> every pair is (date, ts) or (ts, ts), all true
        final List<List<Object>> mixedLeftA = Iterables.<Object> cartesianProduct(List.of(0, 0), List.<Date> of(date, ts, date), List.of(2, 2, 2, 2));
        assertTrue(mixedLeftA.equals(allTimestampsB));
        assertEquals(new ArrayList<>(mixedLeftA).equals(new ArrayList<>(allTimestampsB)), mixedLeftA.equals(allTimestampsB));

        // Mixed [date, date, ts] (step=4) vs [ts, date, ts] (step=2): tuple 8 compares ts.equals(date) -> false
        final List<List<Object>> mixedConflictA = Iterables.<Object> cartesianProduct(List.of(0, 0), List.<Date> of(date, date, ts), List.of(2, 2, 2, 2));
        final List<List<Object>> mixedConflictB = Iterables.<Object> cartesianProduct(List.of(0, 0, 0, 0), List.<Date> of(ts, date, ts), List.of(2, 2));
        assertFalse(mixedConflictA.equals(mixedConflictB));
        assertEquals(new ArrayList<>(mixedConflictA).equals(new ArrayList<>(mixedConflictB)), mixedConflictA.equals(mixedConflictB));

        // Case 2: Same class at index 0, mixed class later (!repeatsTypes -> sameBlocks fallback)
        final List<List<Object>> mixedLaterB = Iterables.<Object> cartesianProduct(List.of(0, 0, 0, 0), List.<Date> of(date, ts, date), List.of(2, 2));
        assertTrue(allDatesA.equals(mixedLaterB));
        assertFalse(mixedLaterB.equals(allDatesA));
        assertEquals(new ArrayList<>(allDatesA).equals(new ArrayList<>(mixedLaterB)), allDatesA.equals(mixedLaterB));
        assertEquals(new ArrayList<>(mixedLaterB).equals(new ArrayList<>(allDatesA)), mixedLaterB.equals(allDatesA));
    }
}
