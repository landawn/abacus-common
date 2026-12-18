package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.stream.Collector;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.Duration;
import com.landawn.abacus.util.ListMultimap;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Seq;

@Tag("unit")
class CollectionDestinationContractTest {
    private static <T> void reject(final BaseStream<T, ?, ?, ?, ?, ?, ?, ?> stream, final T existing) {
        final List<T> destination = new ArrayList<>(List.of(existing));
        final AtomicInteger calls = new AtomicInteger();
        assertThrows(IllegalArgumentException.class, () -> stream.toCollection(() -> {
            calls.incrementAndGet();
            return destination;
        }));
        assertEquals(1, calls.get());
        assertEquals(List.of(existing), destination);
        assertThrows(IllegalStateException.class, stream::count);
    }

    @Test
    void arrayAndIteratorStreamsRejectPopulatedCollectionsAndClose() {
        reject(Stream.of(1, 2), 0);
        reject(Stream.of(List.of(1, 2).iterator()), 0);
        reject(Stream.<String> empty(), "untouched");
        reject(EntryStream.of("key", 1), Map.entry("prior", 0));
        reject(ByteStream.of((byte) 1), (byte) 0);
        reject(ByteStream.iterate((byte) 1, i -> (byte) (i + 1)).limit(1), (byte) 0);
        reject(CharStream.of('a'), 'b');
        reject(CharStream.iterate('a', i -> (char) (i + 1)).limit(1), 'b');
        reject(ShortStream.of((short) 1), (short) 0);
        reject(ShortStream.iterate((short) 1, i -> (short) (i + 1)).limit(1), (short) 0);
        reject(IntStream.of(1), 0);
        reject(IntStream.iterate(1, i -> i + 1).limit(1), 0);
        reject(LongStream.of(1L), 0L);
        reject(LongStream.iterate(1L, i -> i + 1).limit(1), 0L);
        reject(FloatStream.of(1f), 0f);
        reject(FloatStream.iterate(1f, i -> i + 1).limit(1), 0f);
        reject(DoubleStream.of(1d), 0d);
        reject(DoubleStream.iterate(1d, i -> i + 1).limit(1), 0d);
    }

    @Test
    void invalidDestinationPrecedesTraversalAndSuppressesCloseFailure() {
        final AtomicBoolean touched = new AtomicBoolean();
        final IllegalStateException close = new IllegalStateException("close");
        final Supplier<List<Integer>> populated = () -> new ArrayList<>(List.of(9));
        final var stream = Stream.of(1).parallel(2).peek(i -> touched.set(true)).onClose(() -> {
            throw close;
        });
        final IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, () -> stream.toCollection(populated));
        assertSame(close, failure.getSuppressed()[0]);
        assertFalse(touched.get());

        final var seq = Seq.<Integer, Exception> of(1).peek(i -> touched.set(true)).onClose(() -> {
            throw close;
        });
        final IllegalArgumentException checked = assertThrows(IllegalArgumentException.class, () -> seq.toCollection(populated));
        assertSame(close, checked.getSuppressed()[0]);
        assertThrows(IllegalStateException.class, seq::count);
        assertFalse(touched.get());
        assertThrows(IllegalArgumentException.class, () -> Seq.<Integer, Exception> empty().toCollection(populated));
        assertThrows(IllegalArgumentException.class, () -> Stream.of(1).toCollectionThenAccept(populated, c -> touched.set(true)));
        assertThrows(IllegalArgumentException.class, () -> Seq.<Integer, Exception> of(1).toCollectionThenApply(populated, c -> touched.getAndSet(true)));
        assertFalse(touched.get());
    }

    @Test
    void collapseValidatesEachCollectionWhenItsGroupStarts() {
        final List<Integer> existing = new ArrayList<>(List.of(9));
        final AtomicInteger calls = new AtomicInteger();
        final Supplier<List<Integer>> populated = () -> {
            calls.incrementAndGet();
            return existing;
        };
        assertEquals(0, Stream.<Integer> empty().collapse(Integer::equals, populated).count());
        assertEquals(0, Stream.of(1, 2).collapse(Integer::equals, populated).limit(0).count());
        assertEquals(0, calls.get());

        final IllegalStateException close = new IllegalStateException("close");
        final var groups = Stream.of(1, 2).onClose(() -> {
            throw close;
        }).collapse(Integer::equals, populated);
        final var failure = assertThrows(IllegalArgumentException.class, groups::toList);
        assertSame(close, failure.getSuppressed()[0]);
        assertEquals(1, calls.get());
        assertEquals(List.of(9), existing);

        final AtomicInteger attempts = new AtomicInteger();
        final Supplier<List<Integer>> secondAttemptPopulated = () -> attempts.incrementAndGet() == 2 ? existing : new ArrayList<>();
        try (var triples = Stream.of(List.of(1, 1, 2, 2, 3).iterator()).collapse((first, previous, next) -> first.equals(next), secondAttemptPopulated)) {
            final var it = triples.iteratorEx();
            assertEquals(List.of(1, 1), it.next());
            assertThrows(IllegalArgumentException.class, it::next);
            assertEquals(List.of(2, 2), it.next());
            assertEquals(List.of(3), it.next());
            assertFalse(it.hasNext());
        }
        assertEquals(List.of(9), existing);
        assertEquals(List.of(12, 11), Stream.of(2, 1).collapse((a, b) -> false, 10, Integer::sum).toList());
    }

    @Test
    void multisetRejectsExistingCountsBeforeTraversalAndPreservesCloseFailures() {
        final AtomicBoolean touched = new AtomicBoolean();
        final IllegalStateException close = new IllegalStateException("close");
        final Multiset<Integer> existing = new Multiset<>(List.of(9));
        final Supplier<Multiset<Integer>> populated = () -> existing;
        final var stream = Stream.of(1).parallel(2).peek(i -> touched.set(true)).onClose(() -> {
            throw close;
        });
        final IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, () -> stream.toMultiset(populated));
        assertSame(close, failure.getSuppressed()[0]);
        assertThrows(IllegalStateException.class, stream::count);

        final var seq = Seq.<Integer, Exception> of(1).peek(i -> touched.set(true)).onClose(() -> {
            throw close;
        });
        final IllegalArgumentException checked = assertThrows(IllegalArgumentException.class, () -> seq.toMultiset(populated));
        assertSame(close, checked.getSuppressed()[0]);
        assertThrows(IllegalStateException.class, seq::count);
        assertThrows(IllegalArgumentException.class, () -> Stream.<Integer> empty().toMultiset(populated));
        assertThrows(IllegalArgumentException.class, () -> Seq.<Integer, Exception> empty().toMultiset(populated));
        assertThrows(IllegalArgumentException.class, () -> IntStream.of(2, 3).toMultiset(populated));
        assertThrows(IllegalArgumentException.class, () -> IntStream.range(0, 3).toMultiset(populated));
        assertThrows(IllegalArgumentException.class, () -> EntryStream.empty().toMultiset(() -> new Multiset<>(List.of(Map.entry("k", 0)))));
        assertThrows(IllegalArgumentException.class, () -> Stream.of(1).peek(i -> touched.set(true)).collect(Collectors.toMultiset(populated)));
        assertThrows(IllegalArgumentException.class, () -> java.util.stream.Stream.<Integer> empty().collect(Collectors.toMultiset(populated)));
        assertFalse(touched.get());
        assertEquals(List.of(9), List.copyOf(existing));
    }

    @Test
    void suppliedMultisetsRespectBackingMapOrderAndPerKeyCountLimits() {
        final Supplier<Multiset<Byte>> accessOrdered = () -> new Multiset<>(() -> new LinkedHashMap<>(16, 0.75f, true));
        final byte[] input = { 1, 2, 1 };
        assertEquals(List.of((byte) 2, (byte) 1, (byte) 1), List.copyOf(ByteStream.of(input).toMultiset(accessOrdered)));
        assertEquals(List.of((byte) 2, (byte) 1, (byte) 1), List.copyOf(Stream.of((byte) 1, (byte) 2, (byte) 1).toMultiset(accessOrdered)));

        final Supplier<Multiset<String>> insensitive = () -> new Multiset<>(() -> new TreeMap<>(String.CASE_INSENSITIVE_ORDER));
        final Multiset<String> counts = Stream.of("one", "two", "ONE").collect(Collectors.toMultiset(insensitive));
        assertEquals(2, counts.getCount("One"));
        verifyMultisetOverflow(Collectors.toMultiset(insensitive));
    }

    private static <A> void verifyMultisetOverflow(final Collector<String, A, Multiset<String>> collector) {
        final A left = collector.supplier().get();
        final A right = collector.supplier().get();
        final Multiset<String> counts = collector.finisher().apply(left);
        counts.add("one", Integer.MAX_VALUE);
        collector.accumulator().accept(right, "ONE");
        assertThrows(IllegalArgumentException.class, () -> collector.accumulator().accept(left, "ONE"));
        assertThrows(IllegalArgumentException.class, () -> collector.combiner().apply(left, right));
        assertEquals(Integer.MAX_VALUE, counts.getCount("One"));
    }

    @Test
    void groupingRejectsFinishedValuesBeforeAccumulatorCastsOrTraversal() throws Exception {
        // counting() accumulates in a mutable container and finishes to Long. Treating an
        // existing Long as a container used to fail in the accumulator or finisher.
        final Map<String, Long> original = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        original.put("X", 7L);
        final Supplier<Map<String, Long>> populated = () -> original;
        final AtomicBoolean touched = new AtomicBoolean();
        final IllegalStateException close = new IllegalStateException("close");
        final var stream = Stream.of("x").peek(x -> touched.set(true)).onClose(() -> {
            throw close;
        });
        final var error = assertThrows(IllegalArgumentException.class, () -> stream.groupTo(x -> x, Collectors.counting(), populated));
        assertSame(close, error.getSuppressed()[0]);
        assertThrows(IllegalStateException.class, stream::count);

        final var seq = Seq.<String, Exception> of("x").peek(x -> touched.set(true)).onClose(() -> {
            throw close;
        });
        final var checked = assertThrows(IllegalArgumentException.class, () -> seq.groupTo(x -> x, Collectors.counting(), populated));
        assertSame(close, checked.getSuppressed()[0]);
        assertThrows(IllegalStateException.class, seq::count);

        assertThrows(IllegalArgumentException.class, () -> Stream.of("x").flatGroupTo(List::of, Collectors.counting(), populated));
        assertThrows(IllegalArgumentException.class, () -> IntStream.of(1, 2).parallel(2).groupTo(i -> "x", Collectors.counting(), populated));
        assertThrows(IllegalArgumentException.class, () -> IntStream.range(0, 3).parallel(2).groupTo(i -> "x", Collectors.counting(), populated));
        assertThrows(IllegalArgumentException.class, () -> Stream.<String> empty().groupTo(x -> x, Collectors.counting(), populated));
        assertThrows(IllegalArgumentException.class, () -> Seq.<String, Exception> empty().groupTo(x -> x, Collectors.counting(), populated));
        assertFalse(touched.get());
        assertEquals(Map.of("X", 7L), original);

        final Supplier<Map<String, Long>> sorted = () -> new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        assertEquals(2L, Stream.of("x", "X").parallel(2).groupTo(x -> x, Collectors.counting(), sorted).get("x"));
        assertEquals(2L, Seq.<String, Exception> of("x", "X").groupTo(x -> x, Collectors.counting(), sorted).get("x"));
    }

    @Test
    void groupingChecksOnlyFactoriesThatAreActuallyInvoked() throws Exception {
        final AtomicInteger supplied = new AtomicInteger();
        final AtomicInteger closed = new AtomicInteger();
        final List<Integer> existing = new ArrayList<>(List.of(9));
        final Supplier<Map<String, List<Integer>>> populated = () -> {
            supplied.incrementAndGet();
            return new LinkedHashMap<>(Map.of("k", existing));
        };
        assertEquals(0, Stream.of(1).onClose(closed::incrementAndGet).groupBy(i -> "k", populated).limit(0).count());
        assertEquals(0, Seq.<Integer, Exception> of(1).onClose(closed::incrementAndGet).groupBy(i -> "k", Collectors.toList(), populated).limit(0).count());
        assertEquals(0, supplied.get());
        assertEquals(2, closed.get());
        assertThrows(IllegalArgumentException.class, () -> Stream.of(1).onClose(closed::incrementAndGet).limit(0).groupTo(i -> "k", populated));
        assertThrows(IllegalArgumentException.class,
                () -> Seq.<Integer, Exception> of(1).onClose(closed::incrementAndGet).limit(0).groupTo(i -> "k", Collectors.toList(), populated));
        assertEquals(2, supplied.get());
        assertEquals(4, closed.get());
        assertThrows(IllegalArgumentException.class, () -> Stream.of(1).groupByToEntry(i -> "k", populated).toList());
        assertThrows(IllegalArgumentException.class, () -> EntryStream.<String, Integer> empty().groupTo(populated));
        assertThrows(IllegalArgumentException.class, () -> EntryStream.of("k", 1).groupBy(populated).toList());
        assertEquals(List.of(9), existing);

        // Seq's list-only overload has no downstream collector or parallel partitions.
        assertSame(existing, Seq.<Integer, Exception> of(1).groupTo(i -> "k", populated).get("k"));
        assertEquals(List.of(9, 1), existing);
    }

    @Test
    void streamGroupingAllowsListedNullKeysWithoutTouchingExistingGroups() {
        final Map<String, List<Integer>> listed = new LinkedHashMap<>();
        listed.put("later", null);
        listed.put("first", null);
        final var result = Stream.of(1, 2).groupTo(i -> "first", () -> listed);
        assertEquals(List.of("later", "first"), List.copyOf(result.keySet()));
        assertEquals(List.of(1, 2), result.get("first"));

        final AtomicBoolean traversed = new AtomicBoolean();
        assertThrows(IllegalArgumentException.class, () -> Stream.of(3).peek(i -> traversed.set(true)).groupTo(i -> "first", () -> listed));
        assertFalse(traversed.get());
        assertEquals(List.of(1, 2), listed.get("first"));

        // Seq's downstream overload and the public collectors require genuinely empty maps.
        listed.put("first", null);
        assertThrows(IllegalArgumentException.class, () -> Seq.of(1).groupTo(i -> "first", Collectors.toList(), () -> listed));
        assertThrows(IllegalArgumentException.class, () -> Stream.of(1).collect(Collectors.groupingBy(i -> "first", () -> listed)));
    }

    @Test
    void groupingCollectorsRejectPopulatedPartialMapsIncludingEmptyReductions() {
        final Supplier<Map<String, Long>> counts = () -> new LinkedHashMap<>(Map.of("x", 1L));
        final Supplier<ConcurrentHashMap<String, Long>> concurrent = () -> new ConcurrentHashMap<>(counts.get());
        final Supplier<ConcurrentHashMap<String, List<String>>> lists = () -> new ConcurrentHashMap<>(Map.of("x", new ArrayList<>(List.of("seed"))));
        final var partial = Collectors.groupingBy((String x) -> x, Collectors.counting(), counts);
        assertThrows(IllegalArgumentException.class, () -> java.util.stream.Stream.<String> empty().collect(partial));
        assertThrows(IllegalArgumentException.class, () -> Stream.of("x").collect(partial));
        assertThrows(IllegalArgumentException.class, () -> Stream.of("x").collect(Collectors.groupingByConcurrent(x -> x, Collectors.counting(), concurrent)));
        assertThrows(IllegalArgumentException.class, () -> java.util.stream.Stream.<String> empty().collect(Collectors.groupingByConcurrent(x -> x, lists)));
        assertThrows(IllegalArgumentException.class, () -> Stream.of("x", "x").parallel(2).groupTo(x -> x, lists));
        assertThrows(IllegalArgumentException.class, () -> Stream.of(List.of("x", "x").iterator()).parallel(2).flatGroupTo(List::of, lists));
    }

    @Test
    void collectorValidatesEveryPartialResultBeforeAccumulation() {
        final AtomicBoolean touched = new AtomicBoolean();
        final List<Integer> existing = new ArrayList<>(List.of(9));
        final Supplier<List<Integer>> populated = () -> existing;
        final List<Collector<Integer, ?, List<Integer>>> collectors = List.of(Collectors.toCollection(populated), Collectors.toCollection(2, populated),
                Collectors.toCollection(populated, List::add), Collectors.toCollection(populated, List::add, (left, right) -> left));
        for (final var collector : collectors) {
            assertThrows(IllegalArgumentException.class, () -> java.util.stream.Stream.<Integer> empty().collect(collector));
            assertThrows(IllegalArgumentException.class, () -> Stream.of(1, 2).peek(i -> touched.set(true)).collect(collector));
            assertFalse(touched.get());
        }
        assertThrows(IllegalArgumentException.class, () -> Stream.of(1).collect(Collectors.distinctByToCollection(i -> i, populated)));
        assertEquals(List.of(9), existing);
    }

    @Test
    void multimapDestinationsRejectExistingKeysBeforeTraversal() {
        final AtomicInteger closed = new AtomicInteger();
        final AtomicInteger mapped = new AtomicInteger();
        final ListMultimap<Integer, Integer> existing = ListMultimap.of(null, 9);
        final Supplier<ListMultimap<Integer, Integer>> populated = () -> existing;
        final BaseStream.ParallelSettings slices = new BaseStream.ParallelSettings(3, BaseStream.SplitStrategy.ARRAY, Runnable::run);
        final BaseStream.ParallelSettings dynamic = new BaseStream.ParallelSettings(3, BaseStream.SplitStrategy.ITERATOR, Runnable::run);

        for (final Stream<Integer> stream : List.of(Stream.<Integer> empty(), Stream.of(1, 2), Stream.of(List.of(1, 2).iterator()),
                Stream.of(1, 2, 3, 4).parallel(slices), Stream.of(1, 2, 3, 4).parallel(dynamic), Stream.of(List.of(1, 2, 3, 4).iterator()).parallel(dynamic))) {
            final IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> stream.onClose(closed::incrementAndGet).toMultimap(i -> mapped.incrementAndGet(), populated));
            assertEquals("The supplier must return a new empty multimap", error.getMessage());
        }

        assertThrows(IllegalArgumentException.class, () -> EntryStream.of(1, 2).onClose(closed::incrementAndGet).toMultimap(populated));
        assertThrows(IllegalArgumentException.class,
                () -> Seq.<Integer, Exception> of(1).onClose(closed::incrementAndGet).toMultimap(i -> mapped.incrementAndGet(), populated));
        assertEquals(8, closed.get());
        assertEquals(0, mapped.get());
        assertEquals(1, existing.keyCount());
        assertEquals(List.of(9), existing.get(null));

        // Clearing the live value collection leaves the key present.
        existing.get(null).clear();
        final IllegalStateException close = new IllegalStateException("close");
        final IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, () -> Seq.<Integer, Exception> empty().onClose(() -> {
            throw close;
        }).toMultimap(i -> i, i -> i, populated));
        assertSame(close, failure.getSuppressed()[0]);
        assertThrows(IllegalArgumentException.class, () -> Stream.of(1).limit(0).toMultimap(i -> i, i -> i, populated));
        assertThrows(IllegalArgumentException.class, () -> EntryStream.<Integer, Integer> empty().toMultimap(populated));
        assertEquals(1, existing.keyCount());
    }

    @Test
    void multimapCollectorsValidateOnlyNewDestinations() {
        final ListMultimap<Integer, Integer> existing = ListMultimap.of(9, 9);
        final Supplier<ListMultimap<Integer, Integer>> populated = () -> existing;
        final List<Collector<Integer, ?, ListMultimap<Integer, Integer>>> invalid = List.of(Collectors.toMultimap(i -> i, populated),
                Collectors.toMultimap(i -> i, i -> i, populated), Collectors.flatMappingValueToMultimap(i -> i, Stream::just, populated),
                Collectors.flatmappingValueToMultimap(i -> i, List::of, populated), Collectors.flatMappingKeyToMultimap(Stream::just, i -> i, populated),
                Collectors.flatmappingKeyToMultimap(List::of, i -> i, populated));
        for (final var collector : invalid) {
            assertThrows(IllegalArgumentException.class, () -> Stream.<Integer> empty().collect(collector));
            assertThrows(IllegalArgumentException.class, () -> Stream.of(1).collect(collector));
        }
        assertThrows(IllegalArgumentException.class, () -> Stream.of(Map.entry(1, 2)).collect(Collectors.toMultimap(populated)));
        assertEquals(ListMultimap.of(9, 9), existing);

        // A combiner merges nonempty worker maps. Do not treat them as supplier results.
        final AtomicInteger created = new AtomicInteger();
        final Supplier<ListMultimap<Integer, Integer>> fresh = () -> {
            created.incrementAndGet();
            return N.newListMultimap();
        };
        final var settings = new BaseStream.ParallelSettings(3, BaseStream.SplitStrategy.ARRAY, Runnable::run);
        final var values = Stream.of(1, 2, 3, 4).parallel(settings).toMultimap(i -> (Integer) null, fresh);
        assertEquals(3, created.get());
        assertEquals(List.of(1, 2, 3, 4), values.get(null));
        final var collected = List.of(1, 2, 3, 4).parallelStream().collect(Collectors.toMultimap(i -> (Integer) null, fresh));
        assertEquals(values, collected);
    }

    @Test
    void splitAndSlidingTargetsCannotContainElementsFromAnEarlierResult() throws Exception {
        final List<Integer> existing = new ArrayList<>(List.of(9));
        assertThrows(IllegalArgumentException.class, () -> Stream.of(1).split(2, size -> existing).toList());
        assertThrows(IllegalArgumentException.class, () -> Stream.of(List.of(1).iterator()).split(2, size -> existing).toList());
        assertThrows(IllegalArgumentException.class, () -> Stream.of(1).split(i -> true, () -> existing).toList());
        assertThrows(IllegalArgumentException.class, () -> Stream.of(List.of(1).iterator()).split(i -> true, () -> existing).toList());
        assertThrows(IllegalArgumentException.class, () -> Stream.of(1).sliding(2, size -> existing).toList());
        assertThrows(IllegalArgumentException.class, () -> Stream.of(List.of(1).iterator()).sliding(2, size -> existing).toList());
        assertThrows(IllegalArgumentException.class, () -> Stream.of(1).window(Duration.ofSeconds(5), () -> existing).toList());
        assertThrows(IllegalArgumentException.class, () -> Seq.<Integer, Exception> of(1).split(2, size -> existing).toList());
        assertThrows(IllegalArgumentException.class, () -> Seq.<Integer, Exception> of(1).split(i -> true, () -> existing).toList());
        assertThrows(IllegalArgumentException.class, () -> Seq.<Integer, Exception> of(1).sliding(2, size -> existing).toList());
        assertEquals(List.of(9), existing);

        final List<Integer> reused = new ArrayList<>();
        try (var chunks = Stream.of(1, 2).split(1, size -> reused)) {
            final var iter = chunks.iterator();
            assertSame(reused, iter.next());
            assertThrows(IllegalArgumentException.class, iter::next);
            assertEquals(List.of(1), reused);
        }
    }
}
