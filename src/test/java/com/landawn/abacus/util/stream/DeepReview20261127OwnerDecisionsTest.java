package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.Iterators;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.Seq;
import com.landawn.abacus.util.ShortIterator;

/**
 * Owner decisions on the open questions of the 2026-11-27 deep review of util.stream: a merge selector returning
 * {@code null} throws NullPointerException, Collectors.minMaxBy orders {@code null} keys as minBy/maxBy do,
 * cycled(rounds).toArray() over the array limit throws IllegalStateException, plus pins for the cleanups (dead
 * Abstract*Stream overrides removed, IntStream sized toList(), CommonUtil.toList(T...) single copy, Seq.minBy/maxBy,
 * documented splitAt(..).count() behaviour).
 */
public class DeepReview20261127OwnerDecisionsTest extends TestBase {

    private static final String NULL_SELECTOR = "nextSelector returned null";
    private static final String ARRAY_LIMIT = "Cannot create array larger than MAX_ARRAY_SIZE: ";

    /** The call throws (possibly wrapped by a parallel stage) the NullPointerException for a null merge result. */
    private static void assertNullSelectorNpe(final Executable call) {
        Throwable t = assertThrows(Throwable.class, call);

        while (t != null && !(t instanceof NullPointerException)) {
            t = t.getCause();
        }

        assertNotNull(t, "no NullPointerException in the cause chain");
        assertEquals(NULL_SELECTOR, t.getMessage());
    }

    /** Natural order, except that the {@code k}-th call (1-based) returns {@code null}. */
    private static BiFunction<Integer, Integer, MergeResult> nullAtCall(final int k) {
        final int[] calls = { 0 };
        return (x, y) -> ++calls[0] == k ? null : x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Merge: a selector returning null throws NullPointerException (was: treated as TAKE_SECOND).
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testObjectMergesRejectNullSelectorResult() {
        final Integer[] a = { 1, 3, 5 };
        final Integer[] b = { 2, 4, 6 };

        // merging [1, 3, 5] and [2, 4, 6] makes 5 comparisons: a null at any of them throws
        for (int k = 1; k <= 5; k++) {
            final int call = k;
            assertNullSelectorNpe(() -> N.merge(a, b, nullAtCall(call)));
            assertNullSelectorNpe(() -> N.merge(Arrays.asList(a), Arrays.asList(b), nullAtCall(call)));
            assertNullSelectorNpe(() -> N.merge(Arrays.asList(Arrays.asList(a), Arrays.asList(b)), nullAtCall(call)));
            assertNullSelectorNpe(() -> N.merge(Arrays.asList(Arrays.asList(a), Arrays.asList(b)), nullAtCall(call), ArrayList::new));
            assertNullSelectorNpe(() -> Iterators.merge(Arrays.asList(a).iterator(), Arrays.asList(b).iterator(), nullAtCall(call)).toList());
            assertNullSelectorNpe(() -> Iterators.merge(Arrays.asList(a), Arrays.asList(b), nullAtCall(call)).toList());
            assertNullSelectorNpe(() -> Stream.merge(a, b, nullAtCall(call)).toList());
            assertNullSelectorNpe(() -> Stream.merge(Arrays.asList(a).iterator(), Arrays.asList(b).iterator(), nullAtCall(call)).toList());
            assertNullSelectorNpe(() -> Stream.of(a).mergeWith(Stream.of(b), nullAtCall(call)).toList());
            final BiFunction<Integer, Integer, MergeResult> seqSelector = nullAtCall(call);
            assertNullSelectorNpe(() -> Seq.<Integer, RuntimeException> merge(a, b, seqSelector::apply).toList());
            final BiFunction<Integer, Integer, MergeResult> seqIterSelector = nullAtCall(call);
            assertNullSelectorNpe(
                    () -> Seq.<Integer, RuntimeException> merge(Arrays.asList(a).iterator(), Arrays.asList(b).iterator(), seqIterSelector::apply).toList());
        }

        // parallelMerge of 4 streams: round 1 merges [1]+[2] and [3]+[4], round 2 (mergeArrays) compares 1 with 3
        final BiFunction<Integer, Integer, MergeResult> nullForFarApart = (x, y) -> Math.abs(x - y) >= 2 ? null
                : x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND;
        assertNullSelectorNpe(() -> Stream.parallelMerge(Arrays.asList(Stream.of(1), Stream.of(2), Stream.of(3), Stream.of(4)), nullForFarApart, 2).toList());

        // non-null results are unchanged
        assertEquals(Arrays.asList(1, 2, 3, 4, 5, 6), N.merge(a, b, MergeResult.minFirst()));
        assertEquals(Arrays.asList(1, 2, 3, 4, 5, 6), Stream.merge(a, b, MergeResult.minFirst()).toList());
        assertEquals(Arrays.asList(1, 2, 3, 4),
                Stream.parallelMerge(Arrays.asList(Stream.of(1), Stream.of(2), Stream.of(3), Stream.of(4)), MergeResult.<Integer> minFirst(), 2).toList());
    }

    @Test
    public void testPrimitiveMergesRejectNullSelectorResult() {
        assertNullSelectorNpe(() -> ByteStream.merge(new byte[] { 1, 3 }, new byte[] { 2 }, (x, y) -> null).toArray());
        assertNullSelectorNpe(() -> ByteStream.merge(ByteIterator.of((byte) 1, (byte) 3), ByteIterator.of((byte) 2), (x, y) -> null).toArray());
        assertNullSelectorNpe(() -> CharStream.merge(new char[] { 'a', 'c' }, new char[] { 'b' }, (x, y) -> null).toArray());
        assertNullSelectorNpe(() -> CharStream.merge(CharIterator.of('a', 'c'), CharIterator.of('b'), (x, y) -> null).toArray());
        assertNullSelectorNpe(() -> ShortStream.merge(new short[] { 1, 3 }, new short[] { 2 }, (x, y) -> null).toArray());
        assertNullSelectorNpe(() -> ShortStream.merge(ShortIterator.of((short) 1, (short) 3), ShortIterator.of((short) 2), (x, y) -> null).toArray());
        assertNullSelectorNpe(() -> IntStream.merge(new int[] { 1, 3 }, new int[] { 2 }, (x, y) -> null).toArray());
        assertNullSelectorNpe(() -> IntStream.merge(IntIterator.of(1, 3), IntIterator.of(2), (x, y) -> null).toArray());
        assertNullSelectorNpe(() -> IntStream.of(1, 3).mergeWith(IntStream.of(2), (x, y) -> null).toArray());
        assertNullSelectorNpe(() -> LongStream.merge(new long[] { 1, 3 }, new long[] { 2 }, (x, y) -> null).toArray());
        assertNullSelectorNpe(() -> LongStream.merge(LongIterator.of(1, 3), LongIterator.of(2), (x, y) -> null).toArray());
        assertNullSelectorNpe(() -> FloatStream.merge(new float[] { 1, 3 }, new float[] { 2 }, (x, y) -> null).toArray());
        assertNullSelectorNpe(() -> FloatStream.merge(FloatIterator.of(1, 3), FloatIterator.of(2), (x, y) -> null).toArray());
        assertNullSelectorNpe(() -> DoubleStream.merge(new double[] { 1, 3 }, new double[] { 2 }, (x, y) -> null).toArray());
        assertNullSelectorNpe(() -> DoubleStream.merge(DoubleIterator.of(1, 3), DoubleIterator.of(2), (x, y) -> null).toArray());

        // the selector is not called while one side is exhausted, so a null-returning selector is harmless there
        assertArrayEquals(new int[] { 1, 2 }, IntStream.merge(new int[] { 1, 2 }, new int[0], (x, y) -> null).toArray());
        assertArrayEquals(new int[] { 1, 2, 3 },
                IntStream.merge(new int[] { 1, 3 }, new int[] { 2 }, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND).toArray());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Collectors.minMaxBy orders null keys as minBy (last) and maxBy (first) do.
    // ---------------------------------------------------------------------------------------------------------------

    private static final class Item {
        final Integer key;
        final int id;

        Item(final Integer key, final int id) {
            this.key = key;
            this.id = id;
        }

        @Override
        public String toString() {
            return key + "#" + id;
        }
    }

    @Test
    public void testMinMaxBySelectsWhatMinByAndMaxBySelect() {
        final Random random = new Random(20261127L);
        final Function<Item, Integer> key = it -> it.key;

        for (int round = 0; round < 300; round++) {
            final int size = random.nextInt(30);
            final List<Item> items = new ArrayList<>(size);

            for (int i = 0; i < size; i++) {
                items.add(new Item(random.nextInt(4) == 0 ? null : random.nextInt(8), i));
            }

            final Item expectedMin = items.stream().collect(Collectors.minBy(key)).orElse(null);
            final Item expectedMax = items.stream().collect(Collectors.maxBy(key)).orElse(null);

            for (final boolean parallel : new boolean[] { false, true }) {
                final java.util.stream.Stream<Item> s = parallel ? items.parallelStream() : items.stream();
                final Pair<Item, Item> minMax = s.collect(Collectors.minMaxBy(key)).orElse(null);

                if (items.isEmpty()) {
                    assertEquals(null, minMax);
                } else {
                    assertSame(expectedMin, minMax.left(), items + " parallel=" + parallel);
                    assertSame(expectedMax, minMax.right(), items + " parallel=" + parallel);
                }
            }
        }
    }

    @Test
    public void testMinMaxByNullKeys() {
        final Function<String, Integer> keyOrNull = s -> "bb".equals(s) ? null : s.length();

        assertEquals(Pair.of("a", "ccc"), Stream.of("bb", "a", "ccc").collect(Collectors.minMaxBy(keyOrNull)).get());
        assertEquals("a-ccc", Stream.of("bb", "a", "ccc").collect(Collectors.minMaxBy(keyOrNull, (min, max) -> min + "-" + max)).get());

        // the first element's key is null and the second's is not: the second is both the minimum and the maximum
        final Item first = new Item(null, 1);
        final Item second = new Item(5, 2);
        final Pair<Item, Item> pair = Stream.of(first, second).collect(Collectors.minMaxBy(it -> it.key)).get();
        assertSame(second, pair.left());
        assertSame(second, pair.right());

        // all keys null: the first element
        final Item third = new Item(null, 3);
        final Pair<Item, Item> allNull = Stream.of(first, third).collect(Collectors.minMaxBy(it -> it.key)).get();
        assertSame(first, allNull.left());
        assertSame(first, allNull.right());

        // a single element: keyMapper is not called
        final AtomicInteger calls = new AtomicInteger();
        assertEquals(Pair.of("x", "x"), Stream.of("x").collect(Collectors.minMaxBy(s -> {
            calls.incrementAndGet();
            return s.length();
        })).get());
        assertEquals(0, calls.get());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Array<Primitive>Stream.cycled(rounds).toArray() above the array limit: IllegalStateException, before allocating.
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testCycledToArrayOverLimitThrowsIllegalStateException() {
        final List<Executable> overLimit = Arrays.asList( //
                () -> ByteStream.of((byte) 1, (byte) 2).cycled(Integer.MAX_VALUE).toArray(), //
                () -> CharStream.of('a', 'b').cycled(Integer.MAX_VALUE).toArray(), //
                () -> ShortStream.of((short) 1, (short) 2).cycled(Integer.MAX_VALUE).toArray(), //
                () -> IntStream.of(1, 2).cycled(Integer.MAX_VALUE).toArray(), //
                () -> LongStream.of(1, 2).cycled(Integer.MAX_VALUE).toArray(), //
                () -> FloatStream.of(1, 2).cycled(Integer.MAX_VALUE).toArray(), //
                () -> DoubleStream.of(1, 2).cycled(Integer.MAX_VALUE).toArray(), //
                () -> IntStream.of(1, 2).cycled(Integer.MAX_VALUE).iteratorEx().toArray());

        for (final Executable call : overLimit) {
            // 2 elements x Integer.MAX_VALUE rounds
            assertEquals(ARRAY_LIMIT + 4294967294L, assertThrows(IllegalStateException.class, call).getMessage());
        }

        final List<Executable> overflow = Arrays.asList( //
                () -> ByteStream.of((byte) 1, (byte) 2).cycled(Long.MAX_VALUE).toArray(), //
                () -> CharStream.of('a', 'b').cycled(Long.MAX_VALUE).toArray(), //
                () -> ShortStream.of((short) 1, (short) 2).cycled(Long.MAX_VALUE).toArray(), //
                () -> IntStream.of(1, 2).cycled(Long.MAX_VALUE).iteratorEx().toArray(), //
                () -> LongStream.of(1, 2).cycled(Long.MAX_VALUE).toArray(), //
                () -> FloatStream.of(1, 2).cycled(Long.MAX_VALUE).toArray(), //
                () -> DoubleStream.of(1, 2).cycled(Long.MAX_VALUE).toArray());

        for (final Executable call : overflow) {
            assertEquals(ARRAY_LIMIT + "the element count exceeds Long.MAX_VALUE", assertThrows(IllegalStateException.class, call).getMessage());
        }

        // within the limit nothing changes
        assertArrayEquals(new int[] { 1, 2, 1, 2, 1, 2 }, IntStream.of(1, 2).cycled(3).toArray());
        assertArrayEquals(new double[] { 1, 2, 1, 2 }, DoubleStream.of(1, 2).cycled(2).toArray(), 0d);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Cleanups without result change.
    // ---------------------------------------------------------------------------------------------------------------

    // The removed Abstract*Stream distinct/flatMapArray/flatmapToObj were shadowed in every concrete stream class.
    @Test
    public void testDistinctFlatMapArrayFlatmapToObjOnEveryStreamKind() {
        final int[] source = { 3, 1, 3, 2, 1 };
        final List<IntStream> kinds = new ArrayList<>();

        for (int i = 0; i < 4; i++) {
            final IntStream s = i % 2 == 0 ? IntStream.of(source) : IntStream.of(IntIterator.of(source));
            kinds.add(i < 2 ? s : s.parallel(2));
        }

        for (final IntStream s : kinds) {
            assertEquals(Arrays.asList(1, 2, 3), s.distinct().sorted().boxed().toList());
        }

        for (int i = 0; i < 4; i++) {
            final IntStream s = i % 2 == 0 ? IntStream.of(source) : IntStream.of(IntIterator.of(source));
            assertEquals(Arrays.asList(1, 1, 1, 1, 2, 2, 3, 3, 3, 3),
                    (i < 2 ? s : s.parallel(2)).flatMapArray(x -> new int[] { x, x }).sorted().boxed().toList());
        }

        for (int i = 0; i < 4; i++) {
            final IntStream s = i % 2 == 0 ? IntStream.of(source) : IntStream.of(IntIterator.of(source));
            assertEquals(Arrays.asList("1", "1", "2", "3", "3"),
                    (i < 2 ? s : s.parallel(2)).flatmapToObj(x -> Collections.singletonList(String.valueOf(x))).sorted().toList());
        }

        assertArrayEquals(new byte[] { 1, 2 }, ByteStream.of((byte) 2, (byte) 1, (byte) 2).distinct().sorted().toArray());
        assertArrayEquals(new byte[] { 1, 1, 2, 2 }, ByteStream.of((byte) 1, (byte) 2).parallel(2).flatMapArray(x -> new byte[] { x, x }).sorted().toArray());
    }

    // Sized IntStream iterators: toIntList() keeps wrapping the exact toArray(), which rejects an over-limit count first.
    @Test
    public void testIntStreamSizedToList() {
        assertEquals(IntList.of(0, 1, 2, 3, 4), IntStream.range(0, 5).toIntList());
        assertEquals(IntList.of(0, 2, 4), IntStream.range(0, 5, 2).toIntList());
        assertEquals(IntList.of(1, 2, 3), IntStream.rangeClosed(1, 3).toIntList());
        assertEquals(IntList.of(7, 7, 7), IntStream.repeat(7, 3).toIntList());
        assertTrue(IntStream.range(3, 3).toIntList().isEmpty());
        assertEquals(ARRAY_LIMIT + 4294967295L,
                assertThrows(IllegalStateException.class, () -> IntStream.range(Integer.MIN_VALUE, Integer.MAX_VALUE).toIntList()).getMessage());
    }

    // CommonUtil.toList(T...): a new modifiable ArrayList, independent of the array, with an Object[] backing array.
    @Test
    public void testCommonUtilToListCopiesOnce() {
        final String[] array = { "a", "b", "c" };
        final List<Object> list = N.<Object> toList((Object[]) array);

        assertEquals(ArrayList.class, list.getClass());
        assertEquals(Arrays.asList("a", "b", "c"), list);

        array[0] = "z";
        assertEquals("a", list.get(0));

        // a String[] argument must not become the list's backing array (that would make these throw ArrayStoreException)
        list.set(1, 42);
        list.add(Boolean.TRUE);
        assertEquals(Arrays.asList("a", 42, "c", Boolean.TRUE), list);

        assertTrue(N.toList((String[]) null).isEmpty());
        assertTrue(N.toList(new String[0]).isEmpty());
        final Integer[] numbers = new Integer[5000];

        for (int i = 0; i < numbers.length; i++) {
            numbers[i] = i;
        }

        final List<Integer> large = N.toList(numbers);
        assertEquals(5000, large.size());
        assertEquals(Integer.valueOf(4999), large.get(4999));
    }

    // Seq.minBy/maxBy (ECJ warning fix): null keys last for minBy and first for maxBy, unchanged.
    @Test
    public void testSeqMinByMaxByNullKeys() {
        final Function<String, Integer> keyOrNull = s -> "bb".equals(s) ? null : s.length();

        assertEquals("a", Seq.<String, RuntimeException> of("bb", "a", "ccc").minBy(keyOrNull).get());
        assertEquals("ccc", Seq.<String, RuntimeException> of("bb", "a", "ccc").maxBy(keyOrNull).get());
        assertEquals("bb", Seq.<String, RuntimeException> of("bb", "bb").minBy(keyOrNull).get());
        assertEquals("x", Seq.<String, RuntimeException> of("x").maxBy(keyOrNull).get());
    }

    // Documented: on an iterator-backed stream, count() of the splitAt(..) result reads the whole source.
    @Test
    public void testIteratorSplitAtCountReadsTheSource() {
        final AtomicInteger read = new AtomicInteger();
        assertEquals(2, Stream.of(Arrays.asList(1, 2, 3, 4, 5).iterator()).peek(x -> read.incrementAndGet()).splitAt(2).count());
        assertEquals(5, read.get());

        read.set(0);
        assertEquals(2, Stream.of(Arrays.asList(1, 2, 3, 4, 5).iterator()).peek(x -> read.incrementAndGet()).splitAt(x -> x == 3).count());
        assertEquals(5, read.get());

        // skipping only the first part reads that part
        read.set(0);
        assertEquals(Arrays.asList(3, 4, 5),
                Stream.of(Arrays.asList(1, 2, 3, 4, 5).iterator()).peek(x -> read.incrementAndGet()).splitAt(2).skip(1).first().get().toList());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // MoreCollectors.combine(..) rejects broken collectors when it is created, as teeing(..) does.
    // ---------------------------------------------------------------------------------------------------------------

    /** A collector whose {@code component} ("supplier", "accumulator", "combiner" or "finisher") is {@code null}. */
    private static java.util.stream.Collector<Object, Object, Object> broken(final String component, final boolean identityFinish) {
        return new java.util.stream.Collector<>() {
            @Override
            public java.util.function.Supplier<Object> supplier() {
                return "supplier".equals(component) ? null : Object::new;
            }

            @Override
            public java.util.function.BiConsumer<Object, Object> accumulator() {
                return "accumulator".equals(component) ? null : (a, t) -> {
                };
            }

            @Override
            public java.util.function.BinaryOperator<Object> combiner() {
                return "combiner".equals(component) ? null : (a, b) -> a;
            }

            @Override
            public Function<Object, Object> finisher() {
                return "finisher".equals(component) ? null : a -> a;
            }

            @Override
            public java.util.Set<Characteristics> characteristics() {
                return identityFinish ? java.util.EnumSet.of(Characteristics.IDENTITY_FINISH) : java.util.EnumSet.noneOf(Characteristics.class);
            }
        };
    }

    private static void assertNpe(final String message, final Executable call) {
        assertEquals(message, assertThrows(NullPointerException.class, call).getMessage());
    }

    @Test
    public void testCombineRejectsNullCollectorComponentsAtCreation() {
        final java.util.stream.Collector<Object, ?, java.util.List<Object>> ok = Collectors.toList();

        for (final String c : new String[] { "supplier", "accumulator", "combiner", "finisher" }) {
            final java.util.stream.Collector<Object, Object, Object> bad = broken(c, false);

            assertNpe("downstream1 " + c, () -> Collectors.MoreCollectors.combine(bad, ok));
            assertNpe("downstream2 " + c, () -> Collectors.MoreCollectors.combine(ok, bad, (x, y) -> x));
            assertNpe("downstream3 " + c, () -> Collectors.MoreCollectors.combine(ok, ok, bad));
            assertNpe("downstream3 " + c, () -> Collectors.MoreCollectors.combine(ok, ok, bad, (x, y, z) -> x));
            assertNpe("downstreams[3] " + c, () -> Collectors.MoreCollectors.combine(ok, ok, ok, bad));
            assertNpe("downstreams[0] " + c, () -> Collectors.MoreCollectors.combine(bad, ok, ok, ok, ok));
            assertNpe("downstreams[6] " + c, () -> Collectors.MoreCollectors.combine(ok, ok, ok, ok, ok, ok, bad));
            assertNpe("downstreams[1] " + c, () -> Collectors.MoreCollectors.combine(Arrays.asList(ok, bad), a -> a));
            // teeing: unchanged messages
            assertNpe("downstream2 " + c, () -> Collectors.teeing(ok, bad, (x, y) -> x));
        }

        // the finisher of an IDENTITY_FINISH collector is not consulted
        final java.util.stream.Collector<Object, Object, Object> identityNoFinisher = broken("finisher", true);
        assertEquals(Arrays.asList(1, 2), Stream.of(1, 2).collect(Collectors.MoreCollectors.combine(Collectors.toList(), identityNoFinisher))._1);
        assertEquals(Integer.valueOf(3), Stream.of(1, 2).collect(Collectors.teeing(Collectors.counting(), identityNoFinisher, (n, x) -> n.intValue() + 1)));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Pin (verified 2026-11-27, no change needed): when one parallel flatMap worker fails while its siblings are inside
    // infinite mapped streams, the failure is thrown and the siblings stop (the shared publisher stops every worker).
    // ---------------------------------------------------------------------------------------------------------------

    private static void pause(final long millis) {
        try {
            Thread.sleep(millis);
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    public void testParallelFlatMapFailureStopsSiblingsInsideInfiniteMappedStreams() {
        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(60), () -> {
            for (int kind = 0; kind < 4; kind++) {
                final AtomicInteger pulled = new AtomicInteger();
                final int k = kind;
                // 4 workers, 4 source elements: each worker takes one, so the failing element 3 is mapped while the other
                // three workers are emitting infinite mapped streams.
                final Executable run;

                if (k < 2) {
                    final Stream<Integer> s = k == 0 ? Stream.of(Arrays.asList(0, 1, 2, 3).iterator()).parallel(4) : Stream.of(0, 1, 2, 3).parallel(4);
                    run = () -> s.flatMap(x -> {
                        if (x == 3) {
                            pause(20);
                            throw new IllegalStateException("boom");
                        }
                        return Stream.iterate(0, i -> i + 1).peek(i -> pulled.incrementAndGet());
                    }).toList();
                } else {
                    final IntStream s = k == 2 ? IntStream.of(IntIterator.of(0, 1, 2, 3)).parallel(4) : IntStream.of(0, 1, 2, 3).parallel(4);
                    run = () -> s.flatMap(x -> {
                        if (x == 3) {
                            pause(20);
                            throw new IllegalStateException("boom");
                        }
                        return IntStream.iterate(0, i -> i + 1).peek(i -> pulled.incrementAndGet());
                    }).toArray();
                }

                assertEquals("boom", assertThrows(IllegalStateException.class, run).getMessage(), "kind " + k);

                // the siblings stop: the count settles
                final long deadline = System.currentTimeMillis() + 20_000;
                int before;
                int after = pulled.get();

                do {
                    before = after;
                    Thread.sleep(100);
                    after = pulled.get();
                } while (after != before && System.currentTimeMillis() < deadline);

                assertEquals(before, after, "kind " + k + ": workers still running");
            }
        });
    }
}
