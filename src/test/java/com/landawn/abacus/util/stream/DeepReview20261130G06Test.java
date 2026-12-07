package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.MergeResult;

/**
 * Deep review 2026-11-30, group G06: {@code Stream.java} from the long {@code zip} factories for streams to the end of the
 * file (float/double/object zips, parallel zips, merges, parallel merges, {@code WindowHandler}).
 */
public class DeepReview20261130G06Test extends TestBase {

    private static final String SIZE_MESSAGE = "The size of 'valuesForNone' must match the size of the input collection";

    private static MergeResult minFirst(final Integer a, final Integer b) {
        return a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND;
    }

    private static <T extends Comparable<? super T>> List<T> sorted(final List<T> list) {
        final List<T> copy = new ArrayList<>(list);
        Collections.sort(copy);
        return copy;
    }

    /** An iterable that counts how often its iterator is requested. */
    private static final class CountingIterable<T> implements Iterable<T> {
        private final List<T> list;
        private final AtomicInteger iteratorCalls = new AtomicInteger();

        CountingIterable(final List<T> list) {
            this.list = list;
        }

        @Override
        public Iterator<T> iterator() {
            iteratorCalls.incrementAndGet();
            return list.iterator();
        }
    }

    /** An iterator over {@code 0 .. n-1} that counts the elements read from it. */
    private static Iterator<Integer> countingRange(final int n, final AtomicInteger reads) {
        return new Iterator<>() {
            private int next = 0;

            @Override
            public boolean hasNext() {
                return next < n;
            }

            @Override
            public Integer next() {
                reads.incrementAndGet();
                return next++;
            }
        };
    }

    // ---------------------------------------------------------------------------------------------------------------
    // G06-1: zipIterables / parallelZipIterables (padded) validate in the order of their four sibling factories
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testZipIterables_sizeMismatchIsReportedBeforeANullZipFunction() {
        final List<List<String>> iterables = Arrays.asList(Arrays.asList("a"));
        final List<String> noDefaults = new ArrayList<>();
        final Function<List<String>, Object> nullFunction = null;

        // fixed: reported "'zipFunction' cannot be null" before
        assertEquals(SIZE_MESSAGE, assertThrows(IllegalArgumentException.class, () -> Stream.zipIterables(iterables, noDefaults, nullFunction)).getMessage());

        // the siblings always did
        assertEquals(SIZE_MESSAGE,
                assertThrows(IllegalArgumentException.class, () -> Stream.zipIterators(Arrays.asList(Arrays.asList("a").iterator()), noDefaults, nullFunction))
                        .getMessage());

        final Stream<String> source = Stream.of("a");
        assertEquals(SIZE_MESSAGE,
                assertThrows(IllegalArgumentException.class, () -> Stream.zip(Arrays.asList(source), noDefaults, nullFunction)).getMessage());
        assertEquals(Arrays.asList("a"), source.toList()); // argument validation does not close the inputs
    }

    @Test
    public void testParallelZipIterables_sizeMismatchIsReportedBeforeTheOtherArguments() {
        final List<List<String>> iterables = Arrays.asList(Arrays.asList("a"));
        final List<String> noDefaults = new ArrayList<>();
        final Function<List<String>, Object> nullFunction = null;

        // fixed: reported "'zipFunction' cannot be null" / the thread number before
        assertEquals(SIZE_MESSAGE,
                assertThrows(IllegalArgumentException.class, () -> Stream.parallelZipIterables(iterables, noDefaults, nullFunction, 2)).getMessage());
        assertEquals(SIZE_MESSAGE,
                assertThrows(IllegalArgumentException.class, () -> Stream.parallelZipIterables(iterables, noDefaults, list -> list, 0)).getMessage());

        // the siblings always did
        assertEquals(SIZE_MESSAGE, assertThrows(IllegalArgumentException.class,
                () -> Stream.parallelZipIterators(Arrays.asList(Arrays.asList("a").iterator()), noDefaults, nullFunction, 2)).getMessage());
        assertEquals(SIZE_MESSAGE, assertThrows(IllegalArgumentException.class,
                () -> Stream.parallelZipIterators(Arrays.asList(Arrays.asList("a").iterator()), noDefaults, list -> list, 0)).getMessage());
        assertEquals(SIZE_MESSAGE,
                assertThrows(IllegalArgumentException.class, () -> Stream.parallelZip(Arrays.asList(Stream.of("a")), noDefaults, nullFunction, 2))
                        .getMessage());
    }

    @Test
    public void testZipIterables_invalidArgumentsDoNotOpenTheIterables() {
        final CountingIterable<String> first = new CountingIterable<>(Arrays.asList("a", "b"));
        final CountingIterable<String> second = new CountingIterable<>(Arrays.asList("1"));
        final List<CountingIterable<String>> iterables = Arrays.asList(first, second);
        final Function<List<String>, Object> nullFunction = null;

        assertThrows(IllegalArgumentException.class, () -> Stream.zipIterables(iterables, Arrays.asList("x"), list -> list));
        assertThrows(IllegalArgumentException.class, () -> Stream.zipIterables(iterables, Arrays.asList("x", "y"), nullFunction));
        assertThrows(IllegalArgumentException.class, () -> Stream.parallelZipIterables(iterables, Arrays.asList("x"), list -> list, 2));
        assertThrows(IllegalArgumentException.class, () -> Stream.parallelZipIterables(iterables, Arrays.asList("x", "y"), nullFunction, 2));
        assertThrows(IllegalArgumentException.class, () -> Stream.parallelZipIterables(iterables, Arrays.asList("x", "y"), list -> list, 0));
        assertThrows(IllegalArgumentException.class, () -> Stream.parallelZipIterables(iterables, Arrays.asList("x", "y"), list -> list, -1));

        assertEquals(0, first.iteratorCalls.get());
        assertEquals(0, second.iteratorCalls.get());

        // and valid calls behave as before
        assertEquals(Arrays.asList("a1", "by"), Stream.zipIterables(iterables, Arrays.asList("x", "y"), list -> String.join("", list)).toList());
        assertEquals(Arrays.asList("a1", "by"),
                sorted(Stream.parallelZipIterables(iterables, Arrays.asList("x", "y"), list -> String.join("", list), 3).toList()));
        assertEquals(Arrays.asList("a1", "by"), Stream.parallelZipIterables(iterables, Arrays.asList("x", "y"), list -> String.join("", list), 1).toList());
        assertEquals(3, first.iteratorCalls.get());
        assertEquals(3, second.iteratorCalls.get());

        // null collection and null defaults are both "empty"
        assertTrue(Stream.zipIterables((Collection<List<String>>) null, null, list -> list).toList().isEmpty());
        assertTrue(Stream.parallelZipIterables((Collection<List<String>>) null, null, list -> list, 2).toList().isEmpty());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // G06-2 (Javadoc): the float/double iterator zips need an explicitly typed lambda, like the other primitive types
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testFloatAndDoubleIteratorZips_explicitlyTypedLambdas() {
        assertEquals(Arrays.asList(5.0f, 7.0f),
                Stream.zip(FloatIterator.of(1.0f, 2.0f, 3.0f), FloatIterator.of(4.0f, 5.0f), (float x, float y) -> x + y).toList());
        assertEquals(Arrays.asList(10.0f, 13.0f), Stream
                .zip(FloatIterator.of(1.0f, 2.0f), FloatIterator.of(3.0f, 4.0f, 5.0f), FloatIterator.of(6.0f, 7.0f), (float x, float y, float z) -> x + y + z)
                .toList());
        assertEquals(Arrays.asList(5.0, 7.0),
                Stream.zip(DoubleIterator.of(1.0, 2.0, 3.0), DoubleIterator.of(4.0, 5.0), (double x, double y) -> x + y).toList());
        assertEquals(Arrays.asList(10.0, 13.0), Stream
                .zip(DoubleIterator.of(1.0, 2.0), DoubleIterator.of(3.0, 4.0, 5.0), DoubleIterator.of(6.0, 7.0), (double x, double y, double z) -> x + y + z)
                .toList());

        // The padded overloads are not ambiguous: the primitive defaults select them.
        assertEquals(Arrays.asList(5.0f, 7.0f, 3.0f),
                Stream.zip(FloatIterator.of(1.0f, 2.0f, 3.0f), FloatIterator.of(4.0f, 5.0f), 0.0f, 0.0f, (x, y) -> x + y).toList());
        assertEquals(Arrays.asList(5.0, 7.0, 3.0),
                Stream.zip(DoubleIterator.of(1.0, 2.0, 3.0), DoubleIterator.of(4.0, 5.0), 0.0, 0.0, (x, y) -> x + y).toList());
        assertEquals(Arrays.asList(5L, 7L, 3L), Stream.zip(LongIterator.of(1L, 2L, 3L), LongIterator.of(4L, 5L), 0L, 0L, (x, y) -> x + y).toList());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Pins for documented behaviour of the owned range that had no test
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testPrimitiveZips_nullSourcesAreEmpty() {
        final long[] noLongs = null;
        final float[] noFloats = null;
        final double[] noDoubles = null;

        assertEquals(Arrays.asList("9:1", "9:2"), Stream.zip(noLongs, new long[] { 1, 2 }, 9L, 8L, (x, y) -> x + ":" + y).toList());
        assertEquals(Arrays.asList("9:1:7", "9:2:7"),
                Stream.zip(noLongs, new long[] { 1, 2 }, noLongs, 9L, 8L, 7L, (x, y, z) -> x + ":" + y + ":" + z).toList());
        assertEquals(Arrays.asList("9:1", "9:2"), Stream.zip((LongIterator) null, LongIterator.of(1, 2), 9L, 8L, (x, y) -> x + ":" + y).toList());
        assertEquals(Arrays.asList("9:1", "9:2"), Stream.zip((LongStream) null, LongStream.of(1, 2), 9L, 8L, (x, y) -> x + ":" + y).toList());
        assertEquals(Arrays.asList("[1, 6]", "[2, 6]"),
                Stream.zip(Arrays.asList(LongStream.of(1, 2), null), new long[] { 5, 6 }, args -> Arrays.toString(args)).toList());
        assertTrue(Stream.zip((Collection<LongStream>) null, (long[]) null, args -> Arrays.toString(args)).toList().isEmpty());
        assertTrue(Stream.zip(Arrays.asList(LongStream.of(1, 2), null), args -> Arrays.toString(args)).toList().isEmpty());

        assertTrue(Stream.zip(noFloats, new float[] { 1, 2 }, (x, y) -> x + ":" + y).toList().isEmpty());
        assertEquals(Arrays.asList("9.0:1.0", "9.0:2.0"), Stream.zip(noFloats, new float[] { 1, 2 }, 9f, 8f, (x, y) -> x + ":" + y).toList());
        assertTrue(Stream.zip((FloatIterator) null, FloatIterator.of(1, 2), (float x, float y) -> x + ":" + y).toList().isEmpty());
        assertEquals(Arrays.asList("1.0:8.0", "2.0:8.0"), Stream.zip(FloatStream.of(1, 2), (FloatStream) null, 9f, 8f, (x, y) -> x + ":" + y).toList());
        assertTrue(Stream.zip(Arrays.asList(FloatStream.of(1, 2), null), args -> Arrays.toString(args)).toList().isEmpty());
        assertEquals(Arrays.asList("[1.0, 6.0]", "[2.0, 6.0]"),
                Stream.zip(Arrays.asList(FloatStream.of(1, 2), null), new float[] { 5, 6 }, args -> Arrays.toString(args)).toList());

        assertTrue(Stream.zip(noDoubles, new double[] { 1, 2 }, noDoubles, (x, y, z) -> x + ":" + y).toList().isEmpty());
        assertTrue(Stream.zip(noDoubles, noDoubles, 9d, 8d, (x, y) -> x + ":" + y).toList().isEmpty());
        assertEquals(Arrays.asList("9.0:1.0", "9.0:2.0"), Stream.zip((DoubleStream) null, DoubleStream.of(1, 2), 9d, 8d, (x, y) -> x + ":" + y).toList());
        assertEquals(Arrays.asList("[1.0, 6.0]", "[2.0, 6.0]"),
                Stream.zip(Arrays.asList(DoubleStream.of(1, 2), null), new double[] { 5, 6 }, args -> Arrays.toString(args)).toList());
    }

    @Test
    public void testPrimitiveCollectionZips_sizeMismatchLeavesTheStreamsOpen() {
        final LongStream longs = LongStream.of(1, 2);
        assertEquals(SIZE_MESSAGE,
                assertThrows(IllegalArgumentException.class, () -> Stream.zip(Arrays.asList(longs), new long[0], args -> args[0])).getMessage());
        assertEquals(SIZE_MESSAGE, assertThrows(IllegalArgumentException.class, () -> Stream.zip(Arrays.asList(longs), new long[0], null)).getMessage());
        assertEquals(2, longs.count());

        final FloatStream floats = FloatStream.of(1, 2);
        assertEquals(SIZE_MESSAGE,
                assertThrows(IllegalArgumentException.class, () -> Stream.zip(Arrays.asList(floats), new float[2], args -> args[0])).getMessage());
        assertEquals(2, floats.count());

        final DoubleStream doubles = DoubleStream.of(1, 2);
        assertEquals(SIZE_MESSAGE,
                assertThrows(IllegalArgumentException.class, () -> Stream.zip(Arrays.asList(doubles), (double[]) null, args -> args[0])).getMessage());
        assertEquals(2, doubles.count());

        // the defaults are copied when the stream is created
        final double[] defaults = { 7, 8 };
        final Stream<String> zipped = Stream.zip(Arrays.asList(DoubleStream.of(1), DoubleStream.of(2, 3)), defaults, args -> Arrays.toString(args));
        defaults[0] = -1;
        assertEquals(Arrays.asList("[1.0, 2.0]", "[7.0, 3.0]"), zipped.toList());
    }

    /** Builds a result from three input streams (of the kind the test passes in). */
    private interface Factory3<S> {
        Object create(S a, S b, S c);
    }

    /**
     * Closes the input at each position in turn before calling {@code factory}, and checks what the Javadoc of the
     * stream-based zip/merge factories now says: the call fails with {@code IllegalStateException}, the inputs before
     * the closed one are closed, the ones after it stay open.
     */
    private static <S extends BaseStream<?, ?, ?, ?, ?, ?, ?, S>> void assertClosedInputClosesOnlyThePrecedingInputs(final String name,
            final Function<Runnable, S> newInput, final Factory3<S> factory) {
        for (int closedIndex = 0; closedIndex < 3; closedIndex++) {
            final AtomicInteger[] closed = { new AtomicInteger(), new AtomicInteger(), new AtomicInteger() };
            final List<S> inputs = new ArrayList<>();

            for (final AtomicInteger counter : closed) {
                inputs.add(newInput.apply(counter::incrementAndGet));
            }

            inputs.get(closedIndex).close();

            assertThrows(IllegalStateException.class, () -> factory.create(inputs.get(0), inputs.get(1), inputs.get(2)), name);

            for (int i = 0; i < 3; i++) {
                assertEquals(i <= closedIndex ? 1 : 0, closed[i].get(), name + ": input " + i + " with input " + closedIndex + " closed");
            }

            for (int i = closedIndex + 1; i < 3; i++) {
                inputs.get(i).close();
                assertEquals(1, closed[i].get(), name);
            }
        }
    }

    @Test
    public void testZipAndMerge_closedInputClosesOnlyThePrecedingInputs() {
        final Function<Runnable, LongStream> longs = handler -> LongStream.of(1, 2).onClose(handler);
        final Function<Runnable, FloatStream> floats = handler -> FloatStream.of(1, 2).onClose(handler);
        final Function<Runnable, DoubleStream> doubles = handler -> DoubleStream.of(1, 2).onClose(handler);
        final Function<Runnable, Stream<Integer>> objects = handler -> Stream.of(1, 2).onClose(handler);

        assertClosedInputClosesOnlyThePrecedingInputs("long zip", longs, (a, b, c) -> Stream.zip(a, b, c, (x, y, z) -> x + y + z));
        assertClosedInputClosesOnlyThePrecedingInputs("long padded zip", longs, (a, b, c) -> Stream.zip(a, b, c, 0L, 0L, 0L, (x, y, z) -> x + y + z));
        assertClosedInputClosesOnlyThePrecedingInputs("long collection zip", longs, (a, b, c) -> Stream.zip(Arrays.asList(a, b, c), args -> args.length));
        assertClosedInputClosesOnlyThePrecedingInputs("long padded collection zip", longs,
                (a, b, c) -> Stream.zip(Arrays.asList(a, b, c), new long[3], args -> args.length));

        assertClosedInputClosesOnlyThePrecedingInputs("float zip", floats, (a, b, c) -> Stream.zip(a, b, c, (x, y, z) -> x + y + z));
        assertClosedInputClosesOnlyThePrecedingInputs("float padded zip", floats, (a, b, c) -> Stream.zip(a, b, c, 0f, 0f, 0f, (x, y, z) -> x + y + z));
        assertClosedInputClosesOnlyThePrecedingInputs("float collection zip", floats, (a, b, c) -> Stream.zip(Arrays.asList(a, b, c), args -> args.length));
        assertClosedInputClosesOnlyThePrecedingInputs("float padded collection zip", floats,
                (a, b, c) -> Stream.zip(Arrays.asList(a, b, c), new float[3], args -> args.length));

        assertClosedInputClosesOnlyThePrecedingInputs("double zip", doubles, (a, b, c) -> Stream.zip(a, b, c, (x, y, z) -> x + y + z));
        assertClosedInputClosesOnlyThePrecedingInputs("double padded zip", doubles, (a, b, c) -> Stream.zip(a, b, c, 0d, 0d, 0d, (x, y, z) -> x + y + z));
        assertClosedInputClosesOnlyThePrecedingInputs("double collection zip", doubles, (a, b, c) -> Stream.zip(Arrays.asList(a, b, c), args -> args.length));
        assertClosedInputClosesOnlyThePrecedingInputs("double padded collection zip", doubles,
                (a, b, c) -> Stream.zip(Arrays.asList(a, b, c), new double[3], args -> args.length));

        assertClosedInputClosesOnlyThePrecedingInputs("zip", objects, (a, b, c) -> Stream.zip(a, b, c, (x, y, z) -> x + y + z));
        assertClosedInputClosesOnlyThePrecedingInputs("padded zip", objects, (a, b, c) -> Stream.zip(a, b, c, 0, 0, 0, (x, y, z) -> x + y + z));
        assertClosedInputClosesOnlyThePrecedingInputs("collection zip", objects,
                (a, b, c) -> Stream.zip(Arrays.asList(a, b, c), (final List<Integer> list) -> list.size()));
        assertClosedInputClosesOnlyThePrecedingInputs("padded collection zip", objects,
                (a, b, c) -> Stream.zip(Arrays.asList(a, b, c), Arrays.asList(0, 0, 0), (final List<Integer> list) -> list.size()));

        assertClosedInputClosesOnlyThePrecedingInputs("parallelZip", objects, (a, b, c) -> Stream.parallelZip(a, b, c, (x, y, z) -> x + y + z, 3));
        assertClosedInputClosesOnlyThePrecedingInputs("padded parallelZip", objects,
                (a, b, c) -> Stream.parallelZip(a, b, c, 0, 0, 0, (x, y, z) -> x + y + z, 3));
        assertClosedInputClosesOnlyThePrecedingInputs("collection parallelZip", objects,
                (a, b, c) -> Stream.parallelZip(Arrays.asList(a, b, c), (final List<Integer> list) -> list.size(), 3));
        assertClosedInputClosesOnlyThePrecedingInputs("padded collection parallelZip", objects,
                (a, b, c) -> Stream.parallelZip(Arrays.asList(a, b, c), Arrays.asList(0, 0, 0), (final List<Integer> list) -> list.size(), 3));

        assertClosedInputClosesOnlyThePrecedingInputs("merge", objects, (a, b, c) -> Stream.merge(a, b, c, DeepReview20261130G06Test::minFirst));
        assertClosedInputClosesOnlyThePrecedingInputs("collection merge", objects,
                (a, b, c) -> Stream.merge(Arrays.asList(a, b, c), DeepReview20261130G06Test::minFirst));
        assertClosedInputClosesOnlyThePrecedingInputs("collection parallelMerge", objects,
                (a, b, c) -> Stream.parallelMerge(Arrays.asList(a, b, c), DeepReview20261130G06Test::minFirst, 3));
    }

    @Test
    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    public void testParallelZip_incompleteTupleDoesNotAdvanceTheLongerSource() {
        final AtomicInteger readsA = new AtomicInteger();
        final AtomicInteger readsB = new AtomicInteger();

        assertEquals(Arrays.asList(0, 2, 4), sorted(Stream.parallelZip(countingRange(5, readsA), countingRange(3, readsB), (a, b) -> a + b, 4).toList()));
        assertEquals(3, readsA.get());
        assertEquals(3, readsB.get());

        readsA.set(0);
        readsB.set(0);
        final AtomicInteger readsC = new AtomicInteger();
        assertEquals(Arrays.asList(0, 3),
                sorted(Stream.parallelZip(countingRange(2, readsA), countingRange(5, readsB), countingRange(4, readsC), (a, b, c) -> a + b + c, 4).toList()));
        assertEquals(2, readsA.get());
        assertEquals(2, readsB.get());
        assertEquals(2, readsC.get());

        readsA.set(0);
        readsB.set(0);
        assertEquals(Arrays.asList(0, 2, 4), sorted(
                Stream.parallelZipIterators(Arrays.asList(countingRange(3, readsA), countingRange(6, readsB)), list -> list.get(0) + list.get(1), 4).toList()));
        assertEquals(3, readsA.get());
        assertEquals(3, readsB.get());

        // the padded variants read everything
        readsA.set(0);
        readsB.set(0);
        assertEquals(Arrays.asList(-7, -6, 0, 2, 4),
                sorted(Stream.parallelZip(countingRange(5, readsA), countingRange(3, readsB), -10, -10, (a, b) -> a + b, 4).toList()));
        assertEquals(5, readsA.get());
        assertEquals(3, readsB.get());
    }

    @Test
    public void testMergeCollection_closedInputBehindACarriedOddTailClosesEveryPrecedingStream() {
        final AtomicInteger[] closed = new AtomicInteger[7];
        final List<Stream<Integer>> streams = new ArrayList<>();

        for (int i = 0; i < closed.length; i++) {
            final AtomicInteger counter = closed[i] = new AtomicInteger();
            streams.add(Stream.of(i, i + 10).onClose(counter::incrementAndGet));
        }

        // The seventh stream has no partner in the first two rounds: it is only opened by the root merge.
        streams.get(6).close();
        assertEquals(1, closed[6].get());

        assertThrows(IllegalStateException.class, () -> Stream.merge(streams, DeepReview20261130G06Test::minFirst));

        for (int i = 0; i < 6; i++) {
            assertEquals(1, closed[i].get(), "stream " + i);
        }
        assertEquals(1, closed[6].get());
    }

    @Test
    public void testMergeCollection_closedInputInTheMiddleLeavesTheFollowingStreamsUsable() {
        final AtomicInteger[] closed = new AtomicInteger[6];
        final List<Stream<Integer>> streams = new ArrayList<>();

        for (int i = 0; i < closed.length; i++) {
            final AtomicInteger counter = closed[i] = new AtomicInteger();
            streams.add(Stream.of(i, i + 10).onClose(counter::incrementAndGet));
        }

        streams.get(3).close();

        assertThrows(IllegalStateException.class, () -> Stream.merge(streams, DeepReview20261130G06Test::minFirst));

        assertEquals(1, closed[0].get());
        assertEquals(1, closed[1].get());
        assertEquals(1, closed[2].get()); // opened as the partner of the closed stream
        assertEquals(0, closed[4].get());
        assertEquals(0, closed[5].get());
        assertEquals(Arrays.asList(4, 14), streams.get(4).toList());
        assertEquals(Arrays.asList(5, 15), streams.get(5).toList());
    }

    @Test
    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    public void testMergeAndParallelMerge_manySourcesWithNullsAndOddCounts() {
        for (final int sourceCount : new int[] { 1, 2, 3, 4, 5, 6, 7, 8, 9, 13, 16, 17, 31 }) {
            final List<Integer> expected = new ArrayList<>();
            final List<List<Integer>> lists = new ArrayList<>();

            for (int i = 0; i < sourceCount; i++) {
                if (i % 4 == 2) {
                    lists.add(null);
                    continue;
                }

                final List<Integer> list = new ArrayList<>();
                for (int j = 0; j < 5 + i % 3; j++) {
                    list.add(j * sourceCount + i);
                }
                lists.add(list);
                expected.addAll(list);
            }

            Collections.sort(expected);

            final AtomicInteger closed = new AtomicInteger();
            final List<Stream<Integer>> streams = new ArrayList<>();
            final List<Iterator<Integer>> iterators = new ArrayList<>();
            int nonNull = 0;

            for (final List<Integer> list : lists) {
                streams.add(list == null ? null : Stream.of(list).onClose(closed::incrementAndGet));
                iterators.add(list == null ? null : list.iterator());
                nonNull += list == null ? 0 : 1;
            }

            assertEquals(expected, Stream.merge(streams, DeepReview20261130G06Test::minFirst).toList(), "merge of " + sourceCount);
            assertEquals(nonNull, closed.get(), "merge of " + sourceCount);
            assertEquals(expected, Stream.mergeIterators(iterators, DeepReview20261130G06Test::minFirst).toList(), "mergeIterators of " + sourceCount);
            assertEquals(expected, Stream.mergeIterables(lists, DeepReview20261130G06Test::minFirst).toList(), "mergeIterables of " + sourceCount);

            closed.set(0);
            streams.clear();
            iterators.clear();

            for (final List<Integer> list : lists) {
                streams.add(list == null ? null : Stream.of(list).onClose(closed::incrementAndGet));
                iterators.add(list == null ? null : list.iterator());
            }

            assertEquals(expected, Stream.parallelMerge(streams, DeepReview20261130G06Test::minFirst, 3).toList(), "parallelMerge of " + sourceCount);
            assertEquals(nonNull, closed.get(), "parallelMerge of " + sourceCount);
            assertEquals(expected, Stream.parallelMergeIterators(iterators, DeepReview20261130G06Test::minFirst, 3).toList(),
                    "parallelMergeIterators of " + sourceCount);
            assertEquals(expected, Stream.parallelMergeIterables(lists, DeepReview20261130G06Test::minFirst, 3).toList(),
                    "parallelMergeIterables of " + sourceCount);
        }
    }

    @Test
    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    public void testParallelMerge_closedBeforeTraversalClosesEveryInputWithoutReadingIt() {
        final AtomicInteger closed = new AtomicInteger();
        final AtomicInteger read = new AtomicInteger();
        final List<Stream<Integer>> streams = new ArrayList<>();

        for (int i = 0; i < 9; i++) {
            streams.add(Stream.of(i, i + 10).peek(e -> read.incrementAndGet()).onClose(closed::incrementAndGet));
        }

        final Stream<Integer> merged = Stream.parallelMerge(streams, DeepReview20261130G06Test::minFirst, 4);
        assertEquals(0, closed.get());
        merged.close();

        assertEquals(9, closed.get());
        assertEquals(0, read.get());
        assertFalse(streams.isEmpty()); // the caller's collection is not modified
        assertEquals(9, streams.size());
    }
}
