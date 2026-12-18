package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.AbstractCollection;
import java.util.AbstractList;
import java.util.AbstractMap.SimpleImmutableEntry;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collector;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Fn;
import com.landawn.abacus.util.Tuple.Tuple2;
import com.landawn.abacus.util.Tuple.Tuple3;
import com.landawn.abacus.util.stream.Collectors.MoreCollectors;

/**
 * Regression and coverage tests for Batch W6B ({@link EntryStream} and {@link Collectors} findings
 * #58, #141, #142, #164, #398, #399, #400).
 */
public class CollectorsEntryWave6BFixTest extends TestBase {

    private static final String SELF_FLATMAP_MESSAGE = "Cannot flatMap a stream into itself";

    // ---------------------------------------------------------------- #58

    @Test
    public void test58_arrayBackedFlatMapKeyAndValueRejectParallelAndChainedViews() {
        final AtomicInteger closes = new AtomicInteger();

        // Single-element array-backed source returning its own parallel view via flatMapKey
        final EntryStream<String, Integer> singleKey = EntryStream.of("a", 1).onClose(closes::incrementAndGet);
        final EntryStream<Object, Integer> singleKeyRes = singleKey.flatMapKey(k -> singleKey.entries().parallel(2));
        final IllegalStateException singleKeyEx = assertThrows(IllegalStateException.class, singleKeyRes::toList);
        assertEquals(SELF_FLATMAP_MESSAGE, singleKeyEx.getMessage());
        assertEquals(1, closes.get());

        // Single-element array-backed source returning its own parallel view via flatMapValue
        final EntryStream<String, Integer> singleVal = EntryStream.of("a", 1).onClose(closes::incrementAndGet);
        final EntryStream<String, Object> singleValRes = singleVal.flatMapValue(v -> singleVal.entries().parallel(2));
        final IllegalStateException singleValEx = assertThrows(IllegalStateException.class, singleValRes::toList);
        assertEquals(SELF_FLATMAP_MESSAGE, singleValEx.getMessage());
        assertEquals(2, closes.get());

        // Multi-element array-backed source returning parallel view via BiFunction flatMapKey
        final EntryStream<String, Integer> multiKey = EntryStream.of("a", 1, "b", 2).onClose(closes::incrementAndGet);
        final EntryStream<Object, Integer> multiKeyRes = multiKey.flatMapKey((k, v) -> multiKey.entries().parallel(2));
        final IllegalStateException multiKeyEx = assertThrows(IllegalStateException.class, multiKeyRes::count);
        assertEquals(SELF_FLATMAP_MESSAGE, multiKeyEx.getMessage());
        assertEquals(3, closes.get());

        // Chained parallel -> sequential view on an array-backed source
        final EntryStream<String, Integer> chained = EntryStream.of("a", 1, "b", 2).onClose(closes::incrementAndGet);
        final EntryStream<String, Object> chainedRes = chained.flatMapValue((k, v) -> chained.entries().parallel(2).sequential());
        final IllegalStateException chainedEx = assertThrows(IllegalStateException.class, chainedRes::toList);
        assertEquals(SELF_FLATMAP_MESSAGE, chainedEx.getMessage());
        assertEquals(4, closes.get());

        // Parallel view with an extra onClose handler attached
        final EntryStream<String, Integer> withClose = EntryStream.of("a", 1, "b", 2).onClose(closes::incrementAndGet);
        final EntryStream<Object, Integer> withCloseRes = withClose.flatMapKey(k -> withClose.entries().parallel(2).onClose(() -> {
        }));
        final IllegalStateException withCloseEx = assertThrows(IllegalStateException.class, withCloseRes::toList);
        assertEquals(SELF_FLATMAP_MESSAGE, withCloseEx.getMessage());
        assertEquals(5, closes.get());
    }

    @Test
    public void test58_parallelArrayBackedFlatMapKeyAndValueRejectSequentialAndParallelViews() {
        final AtomicInteger closes = new AtomicInteger();

        // ParallelArrayStream returning its cached sequential() view via flatMapKey
        final EntryStream<String, Integer> parKey = EntryStream.of("a", 1, "b", 2).parallel(2).onClose(closes::incrementAndGet);
        final EntryStream<Object, Integer> parKeyRes = parKey.flatMapKey(k -> parKey.entries().sequential());
        final IllegalStateException parKeyEx = assertThrows(IllegalStateException.class, parKeyRes::toList);
        assertEquals(SELF_FLATMAP_MESSAGE, parKeyEx.getMessage());
        assertEquals(1, closes.get());

        // ParallelArrayStream returning its cached sequential() view via flatMapValue
        final EntryStream<String, Integer> parVal = EntryStream.of("a", 1, "b", 2).parallel(2).onClose(closes::incrementAndGet);
        final EntryStream<String, Object> parValRes = parVal.flatMapValue(v -> parVal.entries().sequential());
        final IllegalStateException parValEx = assertThrows(IllegalStateException.class, parValRes::toList);
        assertEquals(SELF_FLATMAP_MESSAGE, parValEx.getMessage());
        assertEquals(2, closes.get());

        // ParallelArrayStream returning a re-configured parallel view
        final EntryStream<String, Integer> rePar = EntryStream.of("a", 1, "b", 2).parallel(2).onClose(closes::incrementAndGet);
        final EntryStream<Object, Integer> reParRes = rePar.flatMapKey(k -> rePar.entries().parallel(4));
        final IllegalStateException reParEx = assertThrows(IllegalStateException.class, reParRes::toList);
        assertEquals(SELF_FLATMAP_MESSAGE, reParEx.getMessage());
        assertEquals(3, closes.get());

        // ParallelArrayStream returning sequential().parallel(2)
        final EntryStream<String, Integer> roundTrip = EntryStream.of("a", 1, "b", 2).parallel(2).onClose(closes::incrementAndGet);
        final EntryStream<String, Object> roundTripRes = roundTrip.flatMapValue(v -> roundTrip.entries().sequential().parallel(2));
        final IllegalStateException roundTripEx = assertThrows(IllegalStateException.class, roundTripRes::toList);
        assertEquals(SELF_FLATMAP_MESSAGE, roundTripEx.getMessage());
        assertEquals(4, closes.get());

        // Reverse direction: cached sequential view expanded with its parallel parent
        final EntryStream<String, Integer> parentPar = EntryStream.of("a", 1, "b", 2).parallel(2).onClose(closes::incrementAndGet);
        final EntryStream<String, Integer> childSeq = parentPar.sequential();
        final EntryStream<Object, Integer> revSeqRes = childSeq.flatMapKey(k -> parentPar.entries());
        final IllegalStateException revSeqEx = assertThrows(IllegalStateException.class, revSeqRes::toList);
        assertEquals(SELF_FLATMAP_MESSAGE, revSeqEx.getMessage());
        assertEquals(5, closes.get());

        // Reverse direction: parallel view expanded with its original sequential source
        final EntryStream<String, Integer> origSeq = EntryStream.of("a", 1, "b", 2).onClose(closes::incrementAndGet);
        final EntryStream<String, Integer> derivedPar = origSeq.parallel(2);
        final EntryStream<String, Object> revParRes = derivedPar.flatMapValue(v -> origSeq.entries());
        final IllegalStateException revParEx = assertThrows(IllegalStateException.class, revParRes::toList);
        assertEquals(SELF_FLATMAP_MESSAGE, revParEx.getMessage());
        assertEquals(6, closes.get());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void test58_independentArrayStreamOverSameBackingArrayIsAllowed() {
        final Map.Entry<String, Integer>[] arr = new Map.Entry[] { new SimpleImmutableEntry<>("a", 1), new SimpleImmutableEntry<>("b", 2) };
        final EntryStream<String, Integer> es = Stream.of(arr).mapToEntry(Fn.identity());
        final List<Map.Entry<Map.Entry<String, Integer>, Integer>> result = es.flatMapKey(k -> Stream.of(arr)).toList();

        assertEquals(4, result.size());
        assertEquals(new SimpleImmutableEntry<>(arr[0], 1), result.get(0));
        assertEquals(new SimpleImmutableEntry<>(arr[1], 1), result.get(1));
        assertEquals(new SimpleImmutableEntry<>(arr[0], 2), result.get(2));
        assertEquals(new SimpleImmutableEntry<>(arr[1], 2), result.get(3));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void testS8_1_sameInputUsesParentChainForIndependentAndChainedArrayStreams() {
        final Map.Entry<String, Integer>[] arr = new Map.Entry[] { new SimpleImmutableEntry<>("a", 1), new SimpleImmutableEntry<>("b", 2) };
        final List<Map.Entry<Map.Entry<String, Integer>, Integer>> expected = List.<Map.Entry<Map.Entry<String, Integer>, Integer>> of(
                new SimpleImmutableEntry<>(arr[0], 1), new SimpleImmutableEntry<>(arr[1], 1), new SimpleImmutableEntry<>(arr[0], 2),
                new SimpleImmutableEntry<>(arr[1], 2));

        // 1. Independent inner ArrayStream with onClose handler must succeed.
        final AtomicInteger innerCloses = new AtomicInteger();
        final List<Map.Entry<Map.Entry<String, Integer>, Integer>> withOnClose = Stream.of(arr)
                .mapToEntry(Fn.identity())
                .flatMapKey(k -> Stream.of(arr).onClose(innerCloses::incrementAndGet))
                .toList();
        assertEquals(expected, withOnClose);
        assertEquals(2, innerCloses.get());

        // 2. Parallel outer ArrayStream with independent sequential inner ArrayStream must succeed.
        final List<Map.Entry<Map.Entry<String, Integer>, Integer>> parallelOuter = Stream.of(arr)
                .parallel(2)
                .mapToEntry(Fn.identity())
                .flatMapKey(k -> Stream.of(arr))
                .toList();
        assertEquals(4, parallelOuter.size());
        assertEquals(new HashSet<>(expected), new HashSet<>(parallelOuter));

        // 3. Sequential outer ArrayStream with independent parallel inner ArrayStream must succeed.
        final List<Map.Entry<Map.Entry<String, Integer>, Integer>> parallelInner = Stream.of(arr)
                .mapToEntry(Fn.identity())
                .flatMapKey(k -> Stream.of(arr).parallel(2))
                .toList();
        assertEquals(expected, parallelInner);

        // 4. Derived orig -> parallel(2) -> sequential() expanded with orig.entries() must be rejected as self-flatMap.
        final AtomicInteger origCloses = new AtomicInteger();
        final EntryStream<String, Integer> orig = EntryStream.of("a", 1, "b", 2).onClose(origCloses::incrementAndGet);
        final EntryStream<String, Integer> seq = orig.parallel(2).sequential();
        final EntryStream<Object, Integer> selfExpanded = seq.flatMapKey(k -> orig.entries());
        final IllegalStateException selfEx = assertThrows(IllegalStateException.class, selfExpanded::toList);
        assertEquals(SELF_FLATMAP_MESSAGE, selfEx.getMessage());
        assertEquals(1, origCloses.get());

        // Sibling parallel branches derived from the same root must also be rejected.
        final AtomicInteger branchCloses = new AtomicInteger();
        final EntryStream<String, Integer> root = EntryStream.of("a", 1, "b", 2).onClose(branchCloses::incrementAndGet);
        final EntryStream<String, Integer> branchA = root.parallel(2);
        final EntryStream<String, Integer> branchB = root.parallel(4);
        final EntryStream<Object, Integer> branchExpanded = branchA.flatMapKey(k -> branchB.entries());
        final IllegalStateException branchEx = assertThrows(IllegalStateException.class, branchExpanded::toList);
        assertEquals(SELF_FLATMAP_MESSAGE, branchEx.getMessage());
        assertEquals(1, branchCloses.get());
    }

    // ---------------------------------------------------------------- #141

    private static <T, A, R> R selfCombine(final Collector<T, A, R> collector, final int doublings, final List<T> elements) {
        A acc = collector.supplier().get();
        for (final T e : elements) {
            collector.accumulator().accept(acc, e);
        }
        for (int i = 0; i < doublings; i++) {
            acc = collector.combiner().apply(acc, acc);
        }
        return collector.finisher().apply(acc);
    }

    @Test
    public void test141_combineAveragesSelfCombinationDoesNotDoubleCountOverflowCarry() {
        final Collector<Long, ?, Double> avgLong = Collectors.averagingLong(Long::longValue);

        // Positive signed-long overflow on self-combination: {1, Long.MAX_VALUE, 0} -> {2, -2, 1}
        assertEquals((double) Long.MAX_VALUE, selfCombine(avgLong, 1, List.of(Long.MAX_VALUE)).doubleValue());

        // Negative signed-long overflow on self-combination: {1, Long.MIN_VALUE, 0} -> {2, 0, -1}
        assertEquals((double) Long.MIN_VALUE, selfCombine(avgLong, 1, List.of(Long.MIN_VALUE)).doubleValue());

        // Existing non-zero wrap count plus new overflow carry on self-combination
        assertEquals((double) Long.MAX_VALUE, selfCombine(avgLong, 1, List.of(Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE)).doubleValue());
        assertEquals((double) Long.MIN_VALUE, selfCombine(avgLong, 1, List.of(Long.MIN_VALUE, Long.MIN_VALUE, Long.MIN_VALUE)).doubleValue());

        // Repeated self-combinations
        assertEquals((double) Long.MAX_VALUE, selfCombine(avgLong, 3, List.of(Long.MAX_VALUE)).doubleValue());
        assertEquals((double) Long.MIN_VALUE, selfCombine(avgLong, 3, List.of(Long.MIN_VALUE)).doubleValue());

        // Two-column and three-column integral averaging collectors share combineAverages
        final Collector<long[], ?, Tuple2<Double, Double>> avg2 = MoreCollectors.averagingLong(a -> a[0], a -> a[1]);
        final Tuple2<Double, Double> t2 = selfCombine(avg2, 1, Collections.singletonList(new long[] { Long.MAX_VALUE, Long.MIN_VALUE }));
        assertEquals((double) Long.MAX_VALUE, t2._1.doubleValue());
        assertEquals((double) Long.MIN_VALUE, t2._2.doubleValue());

        final Collector<long[], ?, Tuple3<Double, Double, Double>> avg3 = MoreCollectors.averagingLong(a -> a[0], a -> a[1], a -> a[2]);
        final Tuple3<Double, Double, Double> t3 = selfCombine(avg3, 1, Collections.singletonList(new long[] { Long.MAX_VALUE, Long.MIN_VALUE, 42L }));
        assertEquals((double) Long.MAX_VALUE, t3._1.doubleValue());
        assertEquals((double) Long.MIN_VALUE, t3._2.doubleValue());
        assertEquals(42.0d, t3._3.doubleValue());
    }

    // ---------------------------------------------------------------- #142

    @Test
    public void test142_sameMapKeyHandlesMissingNullKeyInNaturalOrderSortedMap() {
        final UnsupportedOperationException uoe = new UnsupportedOperationException("no setValue");
        final AtomicInteger puts = new AtomicInteger();
        final Map<BigDecimal, Integer> map = new TreeMap<BigDecimal, Integer>() {
            private static final long serialVersionUID = 1L;

            @Override
            public void replaceAll(final BiFunction<? super BigDecimal, ? super Integer, ? extends Integer> fn) {
                // Report a null first key that is not present in the map's entrySet() snapshot.
                fn.apply(null, 1);
                throw uoe;
            }

            @Override
            public Integer put(final BigDecimal key, final Integer value) {
                puts.incrementAndGet();
                return super.put(key, value);
            }
        };
        map.put(BigDecimal.ONE, 10);
        puts.set(0);

        final AtomicInteger calls = new AtomicInteger();
        final UnsupportedOperationException thrown = assertThrows(UnsupportedOperationException.class, () -> Collectors.replaceAll(map, (k, v) -> {
            calls.incrementAndGet();
            return v + 1;
        }));

        assertSame(uoe, thrown);
        assertEquals(1, calls.get());
        assertEquals(0, puts.get());
        assertEquals(10, map.get(BigDecimal.ONE));
    }

    @Test
    public void test142_sameMapKeySkipsLeadingNullEntryAndMatchesRecreatedComparableKey() {
        final Map<BigDecimal, Integer> backing = new LinkedHashMap<>();
        backing.put(null, 10);
        final BigDecimal storedKey = new BigDecimal("1.0");
        backing.put(storedKey, 20);

        final Map<BigDecimal, Integer> naturalSortedWithNull = new TreeMap<BigDecimal, Integer>() {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean isEmpty() {
                return backing.isEmpty();
            }

            @Override
            public int size() {
                return backing.size();
            }

            @Override
            public Set<Map.Entry<BigDecimal, Integer>> entrySet() {
                return backing.entrySet();
            }

            @Override
            public Integer put(final BigDecimal key, final Integer value) {
                return backing.put(key, value);
            }

            @Override
            public void replaceAll(final BiFunction<? super BigDecimal, ? super Integer, ? extends Integer> fn) {
                // Present a distinct BigDecimal instance with equivalent natural order (compareTo == 0)
                // while entrySet() starts with a null key entry ahead of storedKey.
                fn.apply(new BigDecimal("1.00"), 20);
                throw new UnsupportedOperationException("no setValue");
            }
        };

        final AtomicInteger calls = new AtomicInteger();
        Collectors.replaceAll(naturalSortedWithNull, (k, v) -> {
            calls.incrementAndGet();
            return v + 1;
        });

        assertEquals(2, calls.get());
        assertEquals(11, backing.get(null));
        assertEquals(21, backing.get(storedKey));
    }

    // ---------------------------------------------------------------- #164

    private static <T, A, R> A accumulate(final Collector<T, A, R> collector, final List<T> input) {
        final A acc = collector.supplier().get();
        for (final T item : input) {
            collector.accumulator().accept(acc, item);
        }
        return acc;
    }

    private static <T, A, R> R mergeThree(final Collector<T, A, R> collector, final List<T> a, final List<T> b, final List<T> c) {
        final A left = accumulate(collector, a);
        final A right = collector.combiner().apply(accumulate(collector, b), accumulate(collector, c));
        return collector.finisher().apply(collector.combiner().apply(left, right));
    }

    @Test
    public void test164_toCollectionBoundedCombinerFastPathsAndEdgeCases() {
        final List<Integer> input = Arrays.asList(1, 2, 1, 3, 4, 2, 5, 6);

        for (final int limit : new int[] { 0, 1, 2, 3, 4, 6, 10 }) {
            final List<Integer> expectedList = input.subList(0, Math.min(limit, input.size()));
            final List<Integer> expectedDistinct = input.stream().distinct().limit(limit).toList();

            final var arrayListCollector = Collectors.<Integer, ArrayList<Integer>> toCollection(limit, ArrayList::new);
            final var linkedListCollector = Collectors.<Integer, LinkedList<Integer>> toCollection(limit, LinkedList::new);
            final var linkedSetCollector = Collectors.<Integer, LinkedHashSet<Integer>> toCollection(limit, LinkedHashSet::new);
            final var hashSetCollector = Collectors.<Integer, HashSet<Integer>> toCollection(limit, HashSet::new);
            final var treeSetCollector = Collectors.<Integer, TreeSet<Integer>> toCollection(limit, TreeSet::new);

            for (int i = 0; i <= input.size(); i++) {
                for (int j = i; j <= input.size(); j++) {
                    final List<Integer> p1 = input.subList(0, i);
                    final List<Integer> p2 = input.subList(i, j);
                    final List<Integer> p3 = input.subList(j, input.size());

                    assertEquals(expectedList, mergeThree(arrayListCollector, p1, p2, p3));
                    assertEquals(expectedList, mergeThree(linkedListCollector, p1, p2, p3));
                    assertEquals(expectedDistinct, new ArrayList<>(mergeThree(linkedSetCollector, p1, p2, p3)));
                    assertEquals(new HashSet<>(expectedDistinct), mergeThree(hashSetCollector, p1, p2, p3));
                    assertEquals(new TreeSet<>(expectedDistinct), mergeThree(treeSetCollector, p1, p2, p3));
                }
            }
        }

        // LinkedHashSet when later.size() > remaining AND leading elements in later are duplicates of earlier
        final var linkedSetLimit3 = Collectors.<Integer, LinkedHashSet<Integer>> toCollection(3, LinkedHashSet::new);
        assertEquals(List.of(1, 2, 3), new ArrayList<>(mergeThree(linkedSetLimit3, List.of(1, 2), List.of(1, 2, 3, 4), List.of(5))));

        // Self-combination safety for exact ArrayList, LinkedList, LinkedHashSet, and custom Collection
        assertEquals(List.of(1, 2, 1), selfCombine(Collectors.<Integer, ArrayList<Integer>> toCollection(3, ArrayList::new), 1, List.of(1, 2)));
        assertEquals(List.of(1, 2, 1), selfCombine(Collectors.<Integer, LinkedList<Integer>> toCollection(3, LinkedList::new), 1, List.of(1, 2)));
        assertEquals(List.of(1, 2),
                new ArrayList<>(selfCombine(Collectors.<Integer, LinkedHashSet<Integer>> toCollection(3, LinkedHashSet::new), 1, List.of(1, 2))));
        assertEquals(List.of(1, 2, 1), selfCombine(Collectors.<Integer, ArrayList<Integer>> toCollection(3, () -> new ArrayList<Integer>() {
            private static final long serialVersionUID = 1L;
        }), 1, List.of(1, 2)));

        // Heterogeneous factory combinations (exercising non-List later.accepted with both ArrayList and HashSet targets)
        final AtomicInteger mixIndex1 = new AtomicInteger();
        final var listThenLinkedSet = Collectors.<Integer, Collection<Integer>> toCollection(3,
                () -> mixIndex1.getAndIncrement() == 0 ? new ArrayList<Integer>() : new LinkedHashSet<Integer>());
        assertEquals(List.of(1, 2, 3), mergeThree(listThenLinkedSet, List.of(1), List.of(2, 3, 4), List.of(5)));

        final AtomicInteger mixIndex2 = new AtomicInteger();
        final var hashSetThenLinkedSet = Collectors.<Integer, Collection<Integer>> toCollection(3,
                () -> mixIndex2.getAndIncrement() == 0 ? new HashSet<Integer>() : new LinkedHashSet<Integer>());
        assertEquals(Set.of(1, 2, 3), mergeThree(hashSetThenLinkedSet, List.of(1), List.of(1, 2, 3, 4), List.of(5)));

        // Parallel stream reduction into ArrayList, LinkedList, and LinkedHashSet preserves encounter prefix
        final List<Integer> numbers = new ArrayList<>(256);
        for (int i = 0; i < 256; i++) {
            numbers.add(i);
        }
        final List<Integer> first25 = numbers.subList(0, 25);
        assertEquals(first25, numbers.parallelStream().collect(Collectors.toCollection(25, ArrayList::new)));
        assertEquals(first25, numbers.parallelStream().collect(Collectors.toCollection(25, LinkedList::new)));
        assertEquals(first25, new ArrayList<>(numbers.parallelStream().collect(Collectors.toCollection(25, LinkedHashSet::new))));
    }

    @Test
    public void test164_toCollectionCombinerDoesNotMutateOrAddWhenAlreadyFullOrLimitZero() {
        final var zeroCollector = Collectors.<Integer, ArrayList<Integer>> toCollection(0, () -> new ArrayList<Integer>() {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean add(final Integer value) {
                throw new AssertionError("add must not be called when atMostSize is 0");
            }

            @Override
            public Iterator<Integer> iterator() {
                throw new AssertionError("iterator must not be called when atMostSize is 0");
            }
        });
        assertTrue(mergeThree(zeroCollector, List.of(1, 2), List.of(3, 4), List.of(5)).isEmpty());

        final var fullLeftCollector = Collectors.<Integer, ArrayList<Integer>> toCollection(2, () -> new ArrayList<Integer>() {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean add(final Integer value) {
                if (size() >= 2) {
                    throw new AssertionError("add must not be called after reaching capacity");
                }
                return super.add(value);
            }
        });
        assertEquals(List.of(1, 2), mergeThree(fullLeftCollector, List.of(1, 2), List.of(3, 4), List.of(5, 6)));
    }

    // ---------------------------------------------------------------- #398

    @Test
    public void test398_groupingByNullContainerDownstreamInParallelAndReuse() {
        final AtomicInteger supplierCalls = new AtomicInteger();
        final ConcurrentHashMap<Integer, AtomicInteger> seenCounts = new ConcurrentHashMap<>();

        final Collector<Integer, Void, String> nullContainerCollector = Collector.of(() -> {
            supplierCalls.incrementAndGet();
            return null;
        }, (container, value) -> {
            assertNull(container);
            seenCounts.computeIfAbsent(value % 4, k -> new AtomicInteger()).incrementAndGet();
        }, (a, b) -> {
            assertNull(a);
            assertNull(b);
            return null;
        }, a -> {
            assertNull(a);
            return "finished";
        });

        final Collector<Integer, ?, Map<Integer, String>> grouping = Collectors.groupingBy(i -> i % 4, nullContainerCollector, HashMap::new);

        final List<Integer> input = new ArrayList<>(200);
        for (int i = 0; i < 200; i++) {
            input.add(i);
        }

        // JDK parallelStream invokes both accumulator and combiner across partitions
        final Map<Integer, String> jdkParallelResult = input.parallelStream().collect(grouping);
        assertEquals(4, jdkParallelResult.size());
        for (int k = 0; k < 4; k++) {
            assertEquals("finished", jdkParallelResult.get(k));
            assertEquals(50, seenCounts.get(k).get());
        }

        // Abacus parallel Stream reduction reusing the same collector
        seenCounts.clear();
        final Map<Integer, String> abacusParallelResult = Stream.of(input).parallel(4).collect(grouping);
        assertEquals(4, abacusParallelResult.size());
        for (int k = 0; k < 4; k++) {
            assertEquals("finished", abacusParallelResult.get(k));
            assertEquals(50, seenCounts.get(k).get());
        }

        // Subsequent sequential reduction reusing the same collector must call supplier exactly once per distinct key
        seenCounts.clear();
        supplierCalls.set(0);
        final Map<Integer, String> sequentialReuse = Stream.of(input).collect(grouping);
        assertEquals(4, sequentialReuse.size());
        assertEquals(4, supplierCalls.get());
        for (int k = 0; k < 4; k++) {
            assertEquals("finished", sequentialReuse.get(k));
            assertEquals(50, seenCounts.get(k).get());
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    public void test398_groupingByCombinerLatchesMayContainNullInBothBranches() {
        // Branch 1: m1 does not contain key and m2 maps key -> null (Collectors.java lines 8524-8529)
        final AtomicInteger supplierCalls1 = new AtomicInteger();
        final Collector<String, String, String> downstream1 = Collector.of(() -> {
            supplierCalls1.incrementAndGet();
            return "non-null";
        }, (c, v) -> {
        }, (a, b) -> a, Function.identity(), Collector.Characteristics.IDENTITY_FINISH);

        final Collector<String, ?, Map<String, String>> grouping1Wildcard = Collectors
                .<String, String, String, String, Map<String, String>> groupingBy(Function.identity(), downstream1, HashMap::new);
        final Collector<String, Map<String, String>, Map<String, String>> grouping1 = (Collector<String, Map<String, String>, Map<String, String>>) grouping1Wildcard;

        final Map<String, String> m1 = grouping1.supplier().get();
        final Map<String, String> m2 = grouping1.supplier().get();
        m2.put("k", null);

        final Map<String, String> merged1 = grouping1.combiner().apply(m1, m2);
        assertTrue(merged1.containsKey("k"));
        assertNull(merged1.get("k"));

        // Because the combiner latched mayContainNull = true, accumulating more elements for "k" must NOT call supplier
        grouping1.accumulator().accept(merged1, "k");
        grouping1.accumulator().accept(merged1, "k");
        assertEquals(0, supplierCalls1.get());
        assertTrue(merged1.containsKey("k"));
        assertNull(merged1.get("k"));

        // Branch 2: m1 and m2 both contain key with non-null containers and downstreamCombiner returns null (lines 8530-8538)
        final AtomicInteger supplierCalls2 = new AtomicInteger();
        final Collector<String, String, String> downstream2 = Collector.of(() -> {
            supplierCalls2.incrementAndGet();
            return "non-null";
        }, (c, v) -> {
        }, (a, b) -> null, Function.identity(), Collector.Characteristics.IDENTITY_FINISH);

        final Collector<String, ?, Map<String, String>> grouping2Wildcard = Collectors
                .<String, String, String, String, Map<String, String>> groupingBy(Function.identity(), downstream2, HashMap::new);
        final Collector<String, Map<String, String>, Map<String, String>> grouping2 = (Collector<String, Map<String, String>, Map<String, String>>) grouping2Wildcard;

        final Map<String, String> left = grouping2.supplier().get();
        final Map<String, String> right = grouping2.supplier().get();
        grouping2.accumulator().accept(left, "k");
        grouping2.accumulator().accept(right, "k");
        assertEquals(2, supplierCalls2.get());

        final Map<String, String> merged2 = grouping2.combiner().apply(left, right);
        assertTrue(merged2.containsKey("k"));
        assertNull(merged2.get("k"));

        // Because the combiner latched mayContainNull = true, further accumulation for "k" must NOT re-invoke supplier
        grouping2.accumulator().accept(merged2, "k");
        grouping2.accumulator().accept(merged2, "k");
        assertEquals(2, supplierCalls2.get());
        assertTrue(merged2.containsKey("k"));
        assertNull(merged2.get("k"));
    }

    // ---------------------------------------------------------------- #399

    @Test
    public void test399_replaceAllRethrowsOriginalUoeWhenFirstKeyDisappears() {
        // Case 1: another entry still exists in entrySet(), but progress.lastKey has disappeared
        final UnsupportedOperationException uoe1 = new UnsupportedOperationException("entry setValue unsupported");
        final AtomicInteger puts1 = new AtomicInteger();
        final Map<String, Integer> map1 = new LinkedHashMap<String, Integer>() {
            private static final long serialVersionUID = 1L;

            @Override
            public void replaceAll(final BiFunction<? super String, ? super Integer, ? extends Integer> fn) {
                fn.apply("a", get("a"));
                remove("a");
                throw uoe1;
            }

            @Override
            public Integer put(final String key, final Integer value) {
                puts1.incrementAndGet();
                return super.put(key, value);
            }
        };
        map1.put("a", 1);
        map1.put("b", 2);
        puts1.set(0);

        final AtomicInteger calls1 = new AtomicInteger();
        final UnsupportedOperationException thrown1 = assertThrows(UnsupportedOperationException.class, () -> Collectors.replaceAll(map1, (k, v) -> {
            calls1.incrementAndGet();
            return v * 10;
        }));
        assertSame(uoe1, thrown1);
        assertEquals(1, calls1.get());
        assertEquals(0, puts1.get());
        assertEquals(2, map1.get("b"));

        // Case 2: entrySet() becomes empty after the first callback
        final UnsupportedOperationException uoe2 = new UnsupportedOperationException("entry setValue unsupported");
        final AtomicInteger puts2 = new AtomicInteger();
        final Map<String, Integer> map2 = new LinkedHashMap<String, Integer>() {
            private static final long serialVersionUID = 1L;

            @Override
            public void replaceAll(final BiFunction<? super String, ? super Integer, ? extends Integer> fn) {
                fn.apply("only", get("only"));
                clear();
                throw uoe2;
            }

            @Override
            public Integer put(final String key, final Integer value) {
                puts2.incrementAndGet();
                return super.put(key, value);
            }
        };
        map2.put("only", 7);
        puts2.set(0);

        final AtomicInteger calls2 = new AtomicInteger();
        final UnsupportedOperationException thrown2 = assertThrows(UnsupportedOperationException.class, () -> Collectors.replaceAll(map2, (k, v) -> {
            calls2.incrementAndGet();
            return v + 1;
        }));
        assertSame(uoe2, thrown2);
        assertEquals(1, calls2.get());
        assertEquals(0, puts2.get());
    }

    // ---------------------------------------------------------------- #400

    @Test
    public void test400_moreCollectorsCombineHandlesOversizedNullAndShrinkingDownstreams() {
        // Huge virtual collection starting with null must fail fast with IllegalArgumentException (no OOM)
        final List<Collector<Integer, ?, ?>> hugeAllNull = Collections.<Collector<Integer, ?, ?>> nCopies(Integer.MAX_VALUE, null);
        final IllegalArgumentException nullFirstEx = assertThrows(IllegalArgumentException.class,
                () -> MoreCollectors.<Integer, Object[]> combine(hugeAllNull, arr -> arr));
        assertTrue(nullFirstEx.getMessage().contains("downstreams[0]"), "unexpected message: " + nullFirstEx.getMessage());

        // Huge virtual collection with a valid first element and null at index 1 must also fail fast without OOM
        final List<Collector<Integer, ?, ?>> hugeSecondNull = new AbstractList<Collector<Integer, ?, ?>>() {
            @Override
            public Collector<Integer, ?, ?> get(final int index) {
                return index == 0 ? Collectors.<Integer> toList() : null;
            }

            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }
        };
        final IllegalArgumentException nullSecondEx = assertThrows(IllegalArgumentException.class,
                () -> MoreCollectors.<Integer, Object[]> combine(hugeSecondNull, arr -> arr));
        assertTrue(nullSecondEx.getMessage().contains("downstreams[1]"), "unexpected message: " + nullSecondEx.getMessage());

        // Concurrently shrinking collection: reports non-empty size() but yields no elements on iteration
        final Collection<Collector<Integer, ?, ?>> shrinkingToEmpty = new AbstractCollection<Collector<Integer, ?, ?>>() {
            @Override
            public Iterator<Collector<Integer, ?, ?>> iterator() {
                return Collections.emptyIterator();
            }

            @Override
            public int size() {
                return 3;
            }

            @Override
            public boolean isEmpty() {
                return false;
            }
        };
        final IllegalArgumentException emptyAfterSnapshotEx = assertThrows(IllegalArgumentException.class,
                () -> MoreCollectors.<Integer, Object[]> combine(shrinkingToEmpty, arr -> arr));
        assertEquals("The specified 'downstreams' cannot be null or empty", emptyAfterSnapshotEx.getMessage());

        // Valid collection with more than 16 downstreams grows past initial capacity cap of 16 cleanly
        final List<Collector<Integer, ?, ?>> twentyCollectors = new ArrayList<>(20);
        for (int i = 0; i < 20; i++) {
            final int threshold = i;
            twentyCollectors.add(Collectors.filtering((Integer v) -> v >= threshold, Collectors.counting()));
        }
        final List<Long> counts = Stream.of(0, 5, 10, 15, 19).collect(MoreCollectors.<Integer, List<Long>> combine(twentyCollectors, arr -> {
            final List<Long> out = new ArrayList<>(arr.length);
            for (final Object o : arr) {
                out.add((Long) o);
            }
            return out;
        }));
        assertEquals(20, counts.size());
        assertEquals(5L, counts.get(0));
        assertEquals(4L, counts.get(5));
        assertEquals(3L, counts.get(10));
        assertEquals(2L, counts.get(15));
        assertEquals(1L, counts.get(19));
    }
}
