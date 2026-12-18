package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractCollection;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Vector;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.function.BiConsumer;
import com.landawn.abacus.util.function.BiFunction;
import com.landawn.abacus.util.function.TriConsumer;
import com.landawn.abacus.util.function.TriFunction;
import com.landawn.abacus.util.stream.LongStream;
import com.landawn.abacus.util.stream.Stream;

public class IteratorsConcatTest extends IteratorsTestSupport {

    @Test
    void repeatedFixedWidthSourcesSkipWholeRoundsAndStillObserveListWrites() {
        final List<Integer> pair = Arrays.asList(1, 2);
        final long total = 2L * Integer.MAX_VALUE;
        final Collection<List<Integer>> rounds = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, pair));
        final ObjIterator<Integer> joined = Iterators.concatIterables(rounds);
        assertEquals(total, joined.remainingForCopy());
        assertThrows(ArithmeticException.class, joined::toList);
        assertEquals(total - 3, Iterators.advance(joined, total - 3));
        pair.set(0, 10);
        assertEquals(List.of(2, 10, 2), joined.toList());

        final Collection<String> copies = ImmutableCollection.wrap(Collections.nCopies(Integer.MAX_VALUE, "x"));
        final ObjIterator<String> product = Iterators.concatIterables(Collections.nCopies(Integer.MAX_VALUE, copies));
        assertEquals((long) Integer.MAX_VALUE * Integer.MAX_VALUE, product.remainingForCopy());
        assertEquals((long) Integer.MAX_VALUE * Integer.MAX_VALUE, product.count());
        assertFalse(product.hasNext());
        assertFalse(Iterators.concatIterables(Collections.<Iterable<Integer>> nCopies(4, null)).hasNext());

        // Each custom iterable must still be opened separately and only when reached.
        final AtomicInteger opened = new AtomicInteger();
        final Iterable<Integer> changing = () -> List.of(opened.incrementAndGet()).iterator();
        final ObjIterator<Integer> live = Iterators.concatIterables(Collections.nCopies(3, changing));
        assertEquals(0, opened.get());
        assertEquals(List.of(1, 2, 3), live.toList());
    }

    @Test
    void arrayConcatenationsReleaseTheirSnapshotsAndTheFinalSourceImmediately() throws ReflectiveOperationException {
        // Reusing one array makes the retained reference table much larger than its payload.
        final int[][] numbers = new int[50_000][];
        final String[][] names = new String[numbers.length][];
        Arrays.fill(numbers, new int[] { 7 });
        Arrays.fill(names, new String[] { "seven" });

        final IntIterator ints = Iterators.concat(numbers);
        assertEquals(numbers.length - 1, Iterators.advance(ints, numbers.length - 1));
        assertEquals(7, ints.nextInt());
        assertNoArraysHeld(ints);

        final ObjIterator<String> strings = Iterators.concat(names);
        assertEquals(names.length, strings.count());
        assertNoArraysHeld(strings);
        assertEquals(7, numbers[0][0]);
        assertEquals("seven", names[0][0]);
    }

    private static void assertNoArraysHeld(final Object cursor) throws ReflectiveOperationException {
        // Inspect the cursor's private state directly so this test does not depend on a GC cycle.
        for (final java.lang.reflect.Field field : cursor.getClass().getDeclaredFields()) {
            if (java.lang.reflect.Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) {
                continue;
            }
            field.setAccessible(true);
            final Object value = field.get(cursor);
            if (value != null) {
                assertFalse(value.getClass().isArray(), field::toString);
                if (value.getClass().getEnclosingClass() == Iterators.class) {
                    assertNoArraysHeld(value);
                }
            }
        }
    }

    @Test
    void partiallyConsumedArrayJoinsCanRetryAFailedTypedCopyAndReuseOutput() throws Exception {
        final Object[] first = { "a", "b" };
        final Object[] second = { "c", 4 };
        final Object[] third = { "e" };
        final Object[][] input = { null, first, {}, second, third, null };
        final ObjIterator<Object> joined = Iterators.concat(input);
        input[1] = new Object[] { 0 };
        assertEquals("a", joined.next());
        first[1] = "updated";
        final String[] output = { "0", "1", "2", "3", "4", "5" };
        assertThrows(ArrayStoreException.class, () -> joined.toArray(output));
        Assertions.assertArrayEquals(new String[] { "updated", "c", "2", "3", "4", "5" }, output);
        second[1] = null;
        Assertions.assertSame(output, joined.toArray(output));
        Assertions.assertArrayEquals(new String[] { "updated", "c", null, "e", null, "5" }, output);
        assertNoArraysHeld(joined);
        Assertions.assertSame(output, joined.toArray(output));
        Assertions.assertNull(output[0]);
        assertEquals("c", output[1]);
        assertTrue(joined.toList().isEmpty());
        assertEquals(0, joined.toArray().length);
        assertThrows(NoSuchElementException.class, joined::next);
        final ObjIterator<Object> untyped = Iterators.concat(first, null, second, third);
        assertEquals("a", untyped.next());
        final Object[] all = untyped.toArray();
        Assertions.assertArrayEquals(new Object[] { "updated", "c", null, "e" }, all);
        Assertions.assertSame(Object[].class, all.getClass());
        assertNoArraysHeld(untyped);
    }

    @Test
    void aRejectedArrayCopyCannotOverwriteTheRestOfItsOwnInput() throws ReflectiveOperationException {
        for (final boolean last : new boolean[] { false, true }) {
            final String[] destination = { "a", "b", "c", "d", "e", "f" };
            final Object[] invalid = { "g", 8 };
            final Object[] valid = { "h" };
            final ObjIterator<Object> joined = Iterators.concat(new Object[][] { {}, destination, null, last ? valid : invalid, last ? invalid : valid });
            assertEquals(3, Iterators.advance(joined, 3));
            assertThrows(ArrayStoreException.class, () -> joined.toArray(destination));
            Assertions.assertArrayEquals(new String[] { "a", "b", "c", "d", "e", "f" }, destination);

            invalid[1] = "i";
            destination[4] = "updated";
            Assertions.assertSame(destination, joined.toArray(destination));
            Assertions.assertArrayEquals(last ? new String[] { "d", "updated", "f", "h", "g", "i" } : new String[] { "d", "updated", "f", "g", "i", "h" },
                    destination);
            assertNoArraysHeld(joined);
        }
    }

    @Test
    void checkedDrainsCommitEachArrayElementBeforeCallingTheConsumer() throws Exception {
        final String[][] rows = { {}, { "a", "b" }, null, { "c" }, { "d", "e" }, {} };
        final ObjIterator<String> strings = Iterators.concat(rows);
        final List<String> seen = new ArrayList<>();
        final Exception failure = new Exception("action");
        Assertions.assertSame(failure, assertThrows(Exception.class, () -> strings.foreachRemaining(value -> {
            seen.add(value);
            if ("a".equals(value)) {
                assertEquals("b", strings.next());
            } else {
                throw failure;
            }
        })));
        assertEquals(List.of("a", "c"), seen);
        assertEquals(List.of("d", "e"), strings.toList());
        assertNoArraysHeld(strings);

        final LongIterator numbers = Iterators.concat(new long[] { 1, 2 }, null, new long[] { 3 }, new long[] { 4, 5 });
        final List<Long> consumed = new ArrayList<>();
        numbers.foreachRemaining(value -> {
            consumed.add(value);
            if (value == 1) {
                assertEquals(2, Iterators.advance(numbers, 2));
            }
        });
        assertEquals(List.of(1L, 4L, 5L), consumed);
        assertNoArraysHeld(numbers);
    }

    @Test
    void concatenationKeepsALongSizeAfterRejectedMaterialization() {
        final int[][] rows = new int[32_768][];
        Arrays.fill(rows, new int[65_536]);
        final IntIterator joined = Iterators.concat(rows);
        final long total = 1L << 31;
        assertThrows(ArithmeticException.class, joined::toArray);
        assertThrows(ArithmeticException.class, joined::toList);
        assertThrows(ArithmeticException.class, joined::toImmutableList);
        assertThrows(ArithmeticException.class, joined.limit(Long.MAX_VALUE)::toList);
        assertThrows(ArithmeticException.class, () -> N.toList(joined));
        assertThrows(ArithmeticException.class, () -> joined.toCollection(ArrayList::new));
        assertEquals(total - 3, Iterators.advance(joined, total - 3));
        Assertions.assertArrayEquals(new int[3], joined.toArray());

        final Object[][] objects = new Object[rows.length][];
        Arrays.fill(objects, new Object[65_536]);
        final ObjIterator<Object> values = Iterators.concat(objects);
        assertThrows(ArithmeticException.class, values::toList);
        assertThrows(ArithmeticException.class, values::toArray);
        assertThrows(ArithmeticException.class, () -> values.toArray(new String[2]));
        assertThrows(ArithmeticException.class, values::toImmutableList);
        assertThrows(ArithmeticException.class, ObjIterator.of(values).limit(Integer.MAX_VALUE)::toList);
        assertThrows(ArithmeticException.class, () -> N.toList(values));
        final ObjIterator<Object> withPrefix = Iterators.concat(ObjIterator.just("prefix"), values);
        assertThrows(ArithmeticException.class, withPrefix::toList);
        assertEquals(total, values.count());
    }

    @Test
    void oversizedArrayListsRejectTheCopyBeforeSelectingTheFirstSource() {
        // Only one real row is required to exceed the result size limit.
        final ArrayList<Integer> row = new ArrayList<>(Collections.nCopies(65_536, 9));
        @SuppressWarnings("unchecked")
        final Iterable<Integer>[] rows = (Iterable<Integer>[]) new Iterable<?>[32_768];
        Arrays.fill(rows, row);
        final ObjIterator<Integer> joined = Iterators.concat(rows);
        assertThrows(ArithmeticException.class, joined::toList);
        assertEquals(9, joined.next());
        assertEquals(List.of(9, 9), joined.limit(2).toList());
    }

    @Test
    void sparseArraySnapshotsKeepEveryLiveRowAndReadItsValuesLazily() throws ReflectiveOperationException {
        final String[][] rows = new String[20_100][];
        rows[0] = new String[] { "a" };
        rows[1] = new String[] { "b", "c" };
        rows[2] = new String[0];
        rows[10_001] = new String[] { "d" };
        rows[20_000] = new String[] { "e" };
        rows[20_001] = new String[] { "f" };
        final ObjIterator<String> joined = Iterators.concat(rows);
        final ObjIterator<String> copy = Iterators.concat(rows);
        rows[10_001][0] = "updated";
        Arrays.fill(rows, null);
        assertEquals(2, Iterators.advance(joined, 2));
        assertEquals(4, joined.remainingForCopy());
        Assertions.assertArrayEquals(new String[] { "c", "updated", "e", "f" }, joined.toArray(new String[0]));
        assertNoArraysHeld(joined);
        assertEquals(List.of("a", "b", "c", "updated", "e", "f"), copy.toImmutableList());
        assertNoArraysHeld(copy);
    }

    @Test
    void primitiveArrayBoundariesSurviveNestedReadsAndDrains() throws Exception {
        final List<Object> seen = new ArrayList<>();
        final BooleanIterator flags = Iterators.concat(new boolean[][] { { true }, { false }, null, {}, { true, true }, { false } });
        flags.foreachRemaining(value -> {
            seen.add(value);
            if (seen.size() == 1) {
                Assertions.assertArrayEquals(new boolean[] { false, true, true, false }, flags.toArray());
            }
        });
        assertEquals(List.of(true), seen);
        assertNoArraysHeld(flags);

        final CharIterator letters = Iterators.concat(new char[][] { { 'a', 'b' }, { 'c' }, {}, { 'd' }, { 'e' } });
        letters.foreachRemaining(value -> {
            seen.add(value);
            if (value == 'a') {
                assertEquals(3, Iterators.advance(letters, 3));
            }
        });
        assertEquals(List.of(true, 'a', 'e'), seen);
        assertNoArraysHeld(letters);

        final ByteIterator bytes = Iterators.concat(new byte[][] { {}, { 1, 2 }, null, { 3 }, {}, { 4 }, { 5 } });
        bytes.foreachRemaining(value -> {
            seen.add(value);
            assertEquals(4, bytes.count());
        });
        assertNoArraysHeld(bytes);
        final ShortIterator shorts = Iterators.concat(new short[][] { { 2 }, { 3 }, {}, null, { 4 }, { 5 } });
        shorts.foreachRemaining(value -> {
            seen.add(value);
            if (value == 2) {
                assertEquals(3, shorts.nextShort());
            }
        });
        assertNoArraysHeld(shorts);
        assertEquals(List.of(true, 'a', 'e', (byte) 1, (short) 2, (short) 4, (short) 5), seen);

        final FloatIterator floats = Iterators.concat(new float[][] { { 1, 2 }, { 3 }, {}, { 4 }, { 5 } });
        final Exception failure = new Exception("final row");
        Assertions.assertSame(failure, assertThrows(Exception.class, () -> floats.foreachRemaining(value -> {
            if (value == 5) {
                throw failure;
            }
        })));
        assertNoArraysHeld(floats);
        assertThrows(NoSuchElementException.class, floats::nextFloat);

        final DoubleIterator doubles = Iterators.concat(new double[][] { { 0, 1 }, {}, { -0d }, { 2 }, { Double.NaN, 4 } });
        doubles.foreachRemaining(value -> {
            assertEquals(0d, value);
            Assertions.assertArrayEquals(new double[] { 1, -0d, 2, Double.NaN, 4 }, doubles.toList().toArray());
        });
        assertNoArraysHeld(doubles);
    }

    @Test
    void nestedLimitsAndLazySkipsKeepEachIntermediatePosition() {
        final ObjIterator<Integer> source = ObjIterator.of(1, 2, 3, 4);
        final ObjIterator<Integer> first = Iterators.concat(source).limit(3);
        ObjIterator<Integer> current = first;
        for (int i = 0; i < 10_000; i++) {
            final ObjIterator<Integer> previous = current;
            current = Iterators.concat(ObjIterator.just(0), ObjIterator.defer(() -> previous)).skip(1).limit(3);
        }

        assertTrue(current.hasNext());
        assertEquals(1, first.next());
        assertEquals(List.of(2, 3), current.toList());
        assertFalse(first.hasNext());
        assertEquals(4, source.next());
    }

    @Test
    void deeplyLimitedPrimitiveAndTupleJoinsShareTheirInputsWithoutRecursion() {
        final IntIterator numbers = IntIterator.of(1, 2, 3, 4);
        final Integer[] a = { 1, 2, 3, 4 };
        final BiIterator<Integer, Integer> pairs = BiIterator.zip(a, a);
        final TriIterator<Integer, Integer, Integer> triples = TriIterator.zip(a, a, a);
        IntIterator ints = numbers;
        BiIterator<Integer, Integer> two = pairs;
        TriIterator<Integer, Integer, Integer> three = triples;
        for (int i = 0; i < 10_000; i++) {
            final IntIterator input = ints;
            ints = Iterators.concat(IntIterator.defer(() -> input.limit(3)));
            two = Iterators.concat(two.limit(3));
            three = Iterators.concat(three.limit(3));
        }

        assertEquals(1, ints.nextInt());
        assertEquals(2, ints.count());
        assertEquals(4, numbers.nextInt());
        assertEquals(List.of(1, 2, 3), two.map((x, y) -> x).toList());
        assertEquals(Pair.of(4, 4), pairs.next());
        final List<Integer> seen = new ArrayList<>();
        three.forEachRemaining((x, y, z) -> seen.add(z));
        assertEquals(List.of(1, 2, 3), seen);
        assertEquals(Triple.of(4, 4, 4), triples.next());
    }

    @Test
    void genericAndPrimitiveLimitsChargeTheirOwnReadsAndKeepTheSuffix() {
        final IntIterator numbers = Iterators.concat(IntIterator.of(1, 2), IntIterator.of(3, 4, 5, 6));
        final IntIterator four = numbers.limit(4);
        final ObjIterator<Integer> two = Iterators.limit(four, 2);
        final ObjIterator<Integer> outer = Iterators.concat(ObjIterator.of(two), ObjIterator.just(7));
        assertTrue(outer.hasNext());
        assertEquals(1, four.nextInt());
        assertEquals(2, outer.next());
        assertEquals(3, two.next());
        assertEquals(List.of(7), outer.toList());
        assertEquals(4, four.nextInt());
        assertFalse(four.hasNext());
        Assertions.assertArrayEquals(new int[] { 5, 6 }, numbers.toArray());
    }

    @Test
    void primitiveBulkSelectionDoesNotSpendAReservedPositionTwice() {
        for (final boolean count : new boolean[] { true, false }) {
            final CallbackLeaf first = new CallbackLeaf();
            first.available = false;
            final IntIterator numbers = Iterators.concat(first, IntIterator.of(1, 2, 3));
            final IntIterator view = numbers.limit(2);
            final List<Integer> nested = new ArrayList<>();
            first.callback = () -> {
                if (view.hasNext()) {
                    nested.add(view.nextInt());
                }
            };
            final long read = count ? view.count() : Iterators.advance(view, 2);
            assertEquals(2, read + nested.size());
            assertFalse(view.hasNext());
            assertEquals(3, numbers.nextInt());
        }
    }

    @Test
    void nestedSkipsResumeTheUnfinishedPrefixAfterASourceFailure() {
        final IllegalStateException failure = new IllegalStateException("read");
        final IntIterator leaf = new IntIterator() {
            private int next = 1;
            private boolean fail = true;

            @Override
            public boolean hasNext() {
                return next <= 6;
            }

            @Override
            public int nextInt() {
                if (next == 2 && fail) {
                    fail = false;
                    throw failure;
                }
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                return next++;
            }
        };
        final IntIterator five = Iterators.concat(leaf).limit(5);
        final IntIterator afterSkip = Iterators.concat(five.skip(3), IntIterator.of(9));
        final IntIterator result = Iterators.concat(afterSkip.limit(1), IntIterator.of(8));
        Assertions.assertSame(failure, assertThrows(IllegalStateException.class, result::count));
        Assertions.assertArrayEquals(new int[] { 4, 8 }, result.toArray());
        Assertions.assertArrayEquals(new int[] { 5, 9 }, afterSkip.toArray());
        assertEquals(6, leaf.nextInt());
    }

    @Test
    void exhaustedLiveInputCanRefillOnlyUpToItsRemainingLimit() {
        final ArrayDeque<Integer> pending = new ArrayDeque<>();
        final ObjIterator<Integer> tail = new ObjIterator<>() {
            @Override
            public boolean hasNext() {
                return !pending.isEmpty();
            }

            @Override
            public Integer next() {
                return pending.removeFirst();
            }
        };
        final ObjIterator<Integer> inner = Iterators.concat(ObjIterator.just(1), tail);
        final ObjIterator<Integer> outer = Iterators.concat(Iterators.concat(inner.limit(3)));
        assertEquals(List.of(1), outer.toList());
        assertFalse(outer.hasNext());
        pending.addAll(List.of(2, 3, 4));
        assertEquals(List.of(2, 3), outer.toList());
        assertFalse(outer.hasNext());
        pending.add(5);
        assertFalse(outer.hasNext());
        assertEquals(List.of(4, 5), inner.toList());
    }

    @Test
    void countingThroughALimitRechecksAProbeThatSpentTheLastPosition() {
        final AtomicReference<ObjIterator<Integer>> active = new AtomicReference<>();
        final List<Integer> nested = new ArrayList<>();
        final ObjIterator<Integer> leaf = new ObjIterator<>() {
            private int value = 1;

            @Override
            public boolean hasNext() {
                final boolean available = value <= 4;
                if (value == 3 && active.get() != null) {
                    nested.add(active.getAndSet(null).next());
                }
                return available;
            }

            @Override
            public Integer next() {
                if (value > 4) {
                    throw new NoSuchElementException();
                }
                return value++;
            }
        };
        final ObjIterator<Integer> first = Iterators.concat(leaf);
        final ObjIterator<Integer> outer = Iterators.concat(first.limit(3), ObjIterator.just(9));
        active.set(outer);
        assertEquals(3, outer.count());
        assertEquals(List.of(3), nested);
        assertFalse(outer.hasNext());
        assertEquals(4, first.next());
    }

    @Test
    void aBoundedTupleIsCommittedBeforeAFailingActionOrMapper() {
        final Integer[] values = { 1, 2, 3 };
        final IllegalStateException failure = new IllegalStateException("action");
        final BiIterator<Integer, Integer> pairs = Iterators.concat(BiIterator.zip(values, values));
        final BiIterator<Integer, Integer> first = pairs.limit(2);
        final BiIterator<Integer, Integer> joined = Iterators.concat(first, BiIterator.zip(new Integer[] { 7 }, new Integer[] { 8 }));
        Assertions.assertSame(failure, assertThrows(IllegalStateException.class, () -> joined.next((a, b) -> {
            assertEquals(Pair.of(2, 2), first.next());
            throw failure;
        })));
        assertEquals(List.of(Pair.of(7, 8)), joined.toList());
        assertEquals(Pair.of(3, 3), pairs.next());

        final TriIterator<Integer, Integer, Integer> triples = Iterators.concat(TriIterator.zip(values, values, values));
        final TriIterator<Integer, Integer, Integer> two = triples.limit(2);
        final ObjIterator<Integer> result = Iterators.concat(two).map((x, y, z) -> {
            if (x == 1) {
                throw failure;
            }
            return x;
        });
        Assertions.assertSame(failure, assertThrows(IllegalStateException.class, result::next));
        assertEquals(List.of(2), result.toList());
        assertFalse(two.hasNext());
        assertEquals(Triple.of(3, 3, 3), triples.next());
    }

    @Test
    void boundedBulkTraversalStopsAtTheSelectedRunEvenForVeryLargeInputs() {
        try (var stream = LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE)) {
            final LongIterator range = stream.iterator();
            final LongIterator limited = Iterators.concat(range).limit(Long.MAX_VALUE);
            assertEquals(Long.MAX_VALUE, Iterators.concat(limited).count());
            assertEquals(-1, range.nextLong());
            assertEquals(Long.MAX_VALUE, Iterators.advance(Iterators.concat(range), Long.MAX_VALUE));
            assertEquals(Long.MAX_VALUE, range.nextLong());
        }

        final ObjIterator<Integer> copies = Iterators.repeat(1, Long.MAX_VALUE);
        final ObjIterator<Integer> source = Iterators.concat(copies, ObjIterator.just(9));
        final ObjIterator<Integer> outer = Iterators.concat(Iterators.skipAndLimit(source, Long.MAX_VALUE - 2, 3), ObjIterator.just(10));
        assertEquals(List.of(1, 1, 9, 10), outer.toList());
        assertFalse(source.hasNext());
    }

    @Test
    void countingAfterSkipSubtractsThePrefixBeforeCheckingRangeOverflow() {
        try (var stream = LongStream.rangeClosed(Long.MIN_VALUE, 0).boxed()) {
            final ObjIterator<Long> range = Stream.iteratorWithoutCloseWarning(stream);
            final ObjIterator<Long> values = Iterators.concat(ObjIterator.just(1L), range);
            // The first element and the range total Long.MAX_VALUE + 3.
            assertEquals(Long.MAX_VALUE, Stream.of(values).skip(3).count());
            assertFalse(range.hasNext());
            assertFalse(values.hasNext());
        }

        try (var stream = LongStream.rangeClosed(Long.MIN_VALUE, 0).boxed()) {
            final ObjIterator<Long> range = Stream.iteratorWithoutCloseWarning(stream);
            final ObjIterator<Long> values = Iterators.concat(ObjIterator.just(1L), range);
            assertThrows(ArithmeticException.class, () -> Stream.of(values).skip(2).count());
            // The skip is committed. The overflowing count itself leaves the range unread.
            assertEquals(Long.MIN_VALUE + 1, range.next());
        }
    }

    @Test
    void aCappedTailCountDrainsTheFullUnsignedRangeAndFollowingAliases() {
        try (var stream = LongStream.rangeClosed(Long.MIN_VALUE, Long.MAX_VALUE)) {
            final LongIterator range = stream.iterator();
            final ObjIterator<Long> tail = ObjIterator.just(9L);
            final ObjIterator<Long> values = Iterators.concat(ObjIterator.of(range), range, tail);
            assertEquals(3, Stream.of(values).skip(1).takeLast(3).count());
            assertFalse(range.hasNext());
            assertFalse(tail.hasNext());
            assertFalse(values.hasNext());
        }

        try (var first = LongStream.range(1, 5);
             var second = LongStream.range(7, 12)) {
            final ObjIterator<Long> values = Iterators.concat(ObjIterator.of(first.iterator()), second.iterator());
            assertEquals(2, Stream.of(values).skip(7).count());
            assertFalse(values.hasNext());
        }
    }

    @Test
    void nestedLimitsPreserveArrayCopySizeChecksAndTheUnconsumedTail() {
        final Object[][] rows = new Object[32_768][];
        Arrays.fill(rows, new Object[65_536]);
        final ObjIterator<Object> source = Iterators.concat(rows);
        final ObjIterator<Object> joined = Iterators.concat(Iterators.concat(source).limit(1L << 31), ObjIterator.just("last"));
        assertThrows(ArithmeticException.class, joined::toList);
        assertEquals((1L << 31) - 1, Iterators.advance(joined, (1L << 31) - 1));
        assertEquals(Arrays.asList(null, "last"), joined.toList());
    }

    @Test
    void boundedCyclesSkipWholeRoundsWithoutConsumingTheFollowingValue() {
        final List<Integer> values = List.of(1, 2, 3);
        for (final Collection<Integer> input : List.of(values, new ArrayList<>(values), new ArrayDeque<>(values))) {
            for (final ObjIterator<Integer> cycle : List.of(Iterators.cycle(input, Long.MAX_VALUE), Iterators.cycleToSize(input, Long.MAX_VALUE))) {
                final ObjIterator<Integer> limited = Iterators.concat(cycle).limit(Long.MAX_VALUE - 4);
                final ObjIterator<Integer> outer = Iterators.concat(limited, ObjIterator.just(8));
                assertEquals(Long.MAX_VALUE - 5, Iterators.advance(outer, Long.MAX_VALUE - 5));
                assertEquals(List.of(3, 8), outer.toList());
                assertEquals(1, cycle.next());
            }
        }
    }

    @Test
    void anEnclosingLimitCanSpendTheLastValueDuringTheChildsOwnProbe() {
        final CallbackLeaf leaf = new CallbackLeaf();
        final IntIterator child = Iterators.concat(leaf, IntIterator.of(8));
        final IntIterator parent = Iterators.concat(child.limit(1));
        assertTrue(parent.hasNext());
        leaf.callback = () -> assertEquals(1, parent.count());
        assertEquals(8, child.nextInt());
        assertFalse(child.hasNext());
        assertFalse(parent.hasNext());
    }

    @Test
    void pairCountRechecksTheLastSourceAfterANestedDrain() {
        final CallbackLeaf leaf = new CallbackLeaf();
        final BiIterator<Integer, Integer> input = new BiIterator<>() {
            @Override
            public boolean hasNext() {
                return leaf.hasNext();
            }

            @Override
            public Pair<Integer, Integer> next() {
                return Pair.of(leaf.nextInt(), 2);
            }

            @Override
            protected <E extends Exception> void next(final Throwables.BiConsumer<? super Integer, ? super Integer, E> action) throws E {
                action.accept(leaf.nextInt(), 2);
            }
        };
        final BiIterator<Integer, Integer> child = Iterators.concat(input);
        final BiIterator<Integer, Integer> parent = Iterators.concat(child.limit(1), BiIterator.empty());
        assertTrue(child.hasNext());
        leaf.callback = () -> assertEquals(1, parent.count());
        assertEquals(0, child.count());
        assertFalse(child.hasNext());
    }

    @Test
    void mappedViewsRecheckTheLimitEvenWhenSeveralInputsShareOneZip() {
        final Integer[] a = { 1, 2, 3, 4, 5, 6 };
        final BiIterator<Integer, Integer> zip = BiIterator.zip(a, a);
        final BiIterator<Integer, Integer> first = zip.limit(2);
        final BiIterator<Integer, Integer> joined = Iterators.concat(first, Iterators.concat(zip).limit(2), first, zip.limit(1));
        final ObjIterator<Integer> left = joined.map((x, y) -> x);
        final ObjIterator<Integer> right = joined.map((x, y) -> y);
        assertTrue(left.hasNext());
        assertEquals(1, right.next());
        assertEquals(Pair.of(2, 2), first.next());
        assertEquals(3, left.next());
        assertTrue(right.hasNext());
        assertEquals(Pair.of(4, 4), joined.next());
        assertEquals(List.of(5), right.toList());
        assertFalse(left.hasNext());
        assertEquals(Pair.of(6, 6), zip.next());
    }

    @Test
    void rewindingAnExhaustedListDoesNotRestoreASpentConcatAllowance() {
        for (final boolean wrapped : new boolean[] { false, true }) {
            final ObjListIterator<Integer> source = ObjListIterator.of(1, 2);
            final Iterator<Integer> input = wrapped ? ObjIterator.of(source) : source;
            final ObjIterator<Integer> limited = Iterators.concat(input).limit(3);
            final ObjIterator<Integer> joined = Iterators.concat(limited);
            assertEquals(List.of(1, 2), joined.toList());
            assertFalse(joined.hasNext());

            assertEquals(2, source.previous());
            assertEquals(1, source.previous());
            assertEquals(List.of(1), joined.toList());
            assertFalse(limited.hasNext());
            assertEquals(2, source.next());
        }
    }

    @Test
    void rejectingARecursiveReadWhileSelectingKeepsTheOuterSuffix() {
        for (final boolean propagate : new boolean[] { false, true }) {
            final AtomicReference<Runnable> callback = new AtomicReference<>();
            final ObjIterator<Integer> inner = Iterators.concat(probeAtEnd(ObjIterator.just(1), callback));
            final ObjIterator<Integer> middle = Iterators.concat(inner.limit(3));
            final ObjIterator<Integer> outer = Iterators.concat(middle, ObjIterator.of(2, 3));
            assertEquals(1, outer.next());
            if (propagate) {
                callback.set(middle::hasNext);
                assertThrows(IllegalStateException.class, outer::hasNext);
            } else {
                callback.set(() -> assertThrows(IllegalStateException.class, middle::hasNext));
            }
            assertTrue(outer.hasNext());
            assertEquals(List.of(2, 3), outer.toList());
            Assertions.assertNull(callback.get());

            final Enumeration<Integer> child = Enumerations.concat(probeAtEnd(Enumerations.just(1), callback));
            final Enumeration<Integer> parent = Enumerations.concat(child, Enumerations.of(2, 3));
            assertEquals(1, parent.nextElement());
            if (propagate) {
                callback.set(child::hasMoreElements);
                assertThrows(IllegalStateException.class, parent::hasMoreElements);
            } else {
                callback.set(() -> assertThrows(IllegalStateException.class, child::hasMoreElements));
            }
            assertEquals(List.of(2, 3), Collections.list(parent));
            Assertions.assertNull(callback.get());
        }
    }

    private static <T> Collection<T> probeAtEnd(final T item, final AtomicReference<Runnable> callback) {
        return new AbstractCollection<>() {
            @Override
            public Iterator<T> iterator() {
                return new Iterator<>() {
                    private final Iterator<T> input = List.of(item).iterator();

                    @Override
                    public boolean hasNext() {
                        if (input.hasNext()) {
                            return true;
                        }
                        final Runnable action = callback.getAndSet(null);
                        if (action != null) {
                            action.run();
                        }
                        return false;
                    }

                    @Override
                    public T next() {
                        return input.next();
                    }
                };
            }

            @Override
            public int size() {
                return 1;
            }
        };
    }

    private static final class CallbackLeaf extends IntIterator {
        private Runnable callback;
        private boolean available = true;

        @Override
        public boolean hasNext() {
            final boolean result = available;
            if (callback != null) {
                final Runnable action = callback;
                callback = null;
                action.run();
            }
            return result;
        }

        @Override
        public int nextInt() {
            if (!available) {
                throw new NoSuchElementException();
            }
            available = false;
            return 1;
        }
    }

    @Test
    void aNestedReadCanExhaustTheCurrentInputWithoutChangingItsIdentity() {
        for (final boolean primitive : new boolean[] { true, false }) {
            for (final boolean nested : new boolean[] { true, false }) {
                for (final boolean tail : new boolean[] { true, false }) {
                    final CallbackLeaf first = new CallbackLeaf();
                    final IntIterator second = tail ? IntIterator.of(2, 3) : IntIterator.empty();
                    final Iterator<Integer> inner = primitive ? Iterators.concat(first, second) : Iterators.concat((Iterator<Integer>) first, second);
                    final Iterator<Integer> joined = nested ? Iterators.concat(inner) : inner;
                    first.callback = () -> assertEquals(1, joined.next());

                    if (tail) {
                        assertEquals(2, joined.next());
                        assertEquals(3, joined.next());
                    }
                    assertFalse(joined.hasNext());
                    assertThrows(NoSuchElementException.class, joined::next);
                }
            }
        }
    }

    @Test
    void aNestedBulkReadCanConsumeTheLiveTailDuringAProbe() {
        for (final boolean nested : new boolean[] { true, false }) {
            for (final boolean count : new boolean[] { true, false }) {
                final CallbackLeaf leaf = new CallbackLeaf();
                final IntIterator ints = Iterators.concat(leaf);
                final ImmutableIterator<Integer> joined = nested ? Iterators.concat(ints, ObjIterator.empty()) : ints;
                assertTrue(joined.hasNext());
                leaf.callback = () -> {
                    if (count) {
                        assertEquals(1, joined.count());
                    } else {
                        final List<Integer> consumed = new ArrayList<>();
                        joined.forEachRemaining(consumed::add);
                        assertEquals(List.of(1), consumed);
                    }
                };
                assertFalse(joined.hasNext());
                assertFalse(ints.hasNext());
            }
        }
    }

    @Test
    void aReadOnlyOrFailedNestedProbeDoesNotConsumeOrRetryTheOriginalInput() {
        final AtomicReference<Iterator<Integer>> active = new AtomicReference<>();
        final AtomicInteger calls = new AtomicInteger();
        final Iterator<Integer> leaf = new Iterator<>() {
            @Override
            public boolean hasNext() {
                return switch (calls.incrementAndGet()) {
                    case 1 -> {
                        assertTrue(active.get().hasNext());
                        assertThrows(IllegalStateException.class, active.get()::hasNext);
                        yield true;
                    }
                    case 2 -> true;
                    case 3 -> throw new IllegalStateException();
                    default -> throw new AssertionError("unexpected extra probe");
                };
            }

            @Override
            public Integer next() {
                return 42;
            }
        };

        active.set(Iterators.concat(leaf, ObjIterator.empty()));
        assertEquals(42, active.get().next());
        assertEquals(3, calls.get());
    }

    private enum TupleRead {
        DIRECT, FAILING_MAPPER, FAILING_ACTION
    }

    @Test
    void mappedPairsAndTriplesFollowAReadThroughTheOriginalConcatenation() {
        for (final TupleRead op : TupleRead.values()) {
            verifyMappedTupleReads(op);
        }
    }

    private static void verifyMappedTupleReads(final TupleRead operation) {
        final IllegalStateException failure = new IllegalStateException("after the read");
        final CallbackLeaf left = new CallbackLeaf();
        final BiIterator<Integer, Integer> pair = new BiIterator<>() {
            @Override
            public boolean hasNext() {
                return left.hasNext();
            }

            @Override
            public Pair<Integer, Integer> next() {
                return Pair.of(left.nextInt(), 2);
            }

            @Override
            protected <E extends Exception> void next(final Throwables.BiConsumer<? super Integer, ? super Integer, E> action) throws E {
                action.accept(left.nextInt(), 2);
            }
        };
        final BiIterator<Integer, Integer> pairs = Iterators.concat(pair);
        final ObjIterator<Integer> sums = pairs.map(Integer::sum);
        assertTrue(sums.hasNext());
        left.callback = () -> {
            if (operation == TupleRead.DIRECT) {
                assertEquals(Pair.of(1, 2), pairs.next());
            } else if (operation == TupleRead.FAILING_MAPPER) {
                final ObjIterator<Integer> failing = pairs.map((a, b) -> {
                    throw failure;
                });
                Assertions.assertSame(failure, assertThrows(IllegalStateException.class, failing::next));
            } else {
                Assertions.assertSame(failure, assertThrows(IllegalStateException.class, () -> pairs.forEachRemaining((a, b) -> {
                    throw failure;
                })));
            }
        };
        assertFalse(sums.hasNext());
        assertThrows(NoSuchElementException.class, sums::next);

        final CallbackLeaf right = new CallbackLeaf();
        final TriIterator<Integer, Integer, Integer> triple = new TriIterator<>() {
            @Override
            public boolean hasNext() {
                return right.hasNext();
            }

            @Override
            public Triple<Integer, Integer, Integer> next() {
                return Triple.of(right.nextInt(), 2, 3);
            }

            @Override
            protected <E extends Exception> void next(final Throwables.TriConsumer<? super Integer, ? super Integer, ? super Integer, E> action) throws E {
                action.accept(right.nextInt(), 2, 3);
            }
        };
        final TriIterator<Integer, Integer, Integer> triples = Iterators.concat(Iterators.concat(triple));
        final ObjIterator<Integer> totals = triples.map((a, b, c) -> a + b + c);
        assertTrue(totals.hasNext());
        right.callback = () -> {
            if (operation == TupleRead.DIRECT) {
                assertEquals(Triple.of(1, 2, 3), triples.next());
            } else if (operation == TupleRead.FAILING_MAPPER) {
                final ObjIterator<Integer> failing = triples.map((a, b, c) -> {
                    throw failure;
                });
                Assertions.assertSame(failure, assertThrows(IllegalStateException.class, failing::next));
            } else {
                Assertions.assertSame(failure, assertThrows(IllegalStateException.class, () -> triples.foreachRemaining((a, b, c) -> {
                    throw failure;
                })));
            }
        };
        assertFalse(totals.hasNext());
        assertThrows(NoSuchElementException.class, totals::next);
    }

    private enum BulkRead {
        COUNT, LIST, DRAIN, ARRAY
    }

    @Test
    void anInnerReadAtTheEndOfAScalarBatchLeavesTheSuffixForTheOuterOperation() {
        for (final boolean wrapped : new boolean[] { false, true }) {
            for (final boolean nested : new boolean[] { false, true }) {
                for (final BulkRead op : BulkRead.values()) {
                    final AtomicReference<ObjIterator<Integer>> active = new AtomicReference<>();
                    final ObjIterator<Integer> leaf = new ObjIterator<>() {
                        private int index;
                        private boolean fired;

                        @Override
                        public boolean hasNext() {
                            final boolean available = index < 3;
                            if (!fired && index == 2) {
                                fired = true;
                                assertEquals(2, active.get().next());
                            }
                            return available;
                        }

                        @Override
                        public Integer next() {
                            if (index >= 3) {
                                throw new NoSuchElementException();
                            }
                            return index++;
                        }
                    };
                    final ObjIterator<Integer> first = Iterators.concat(wrapped ? ObjIterator.of(leaf) : leaf, ObjIterator.of(3, 4));
                    final ObjIterator<Integer> joined = nested ? Iterators.concat(first) : first;
                    active.set(joined);
                    final List<Integer> expected = List.of(0, 1, 3, 4);
                    switch (op) {
                        case COUNT -> assertEquals(expected.size(), joined.count());
                        case LIST -> assertEquals(expected, joined.toList());
                        case DRAIN -> {
                            final List<Integer> drained = new ArrayList<>();
                            joined.foreachRemaining(drained::add);
                            assertEquals(expected, drained);
                        }
                        case ARRAY -> Assertions.assertArrayEquals(expected.toArray(), joined.toArray());
                    }
                    assertFalse(first.hasNext());
                    assertFalse(joined.hasNext());
                }
            }
        }
    }

    @Test
    void aLiveNestedTailCanReportExhaustionInsideItsOwnProbeAndRefillLater() {
        final AtomicReference<ObjIterator<Integer>> active = new AtomicReference<>();
        final List<Integer> values = new ArrayList<>();
        final Iterator<Integer> tail = new Iterator<>() {
            private boolean checking;
            private int calls;

            @Override
            public boolean hasNext() {
                if (++calls > 16) {
                    throw new AssertionError("an exhausted input was reopened during the same probe");
                }
                if (values.isEmpty() && !checking) {
                    checking = true;
                    try {
                        assertFalse(active.get().hasNext());
                    } finally {
                        checking = false;
                    }
                }
                return !values.isEmpty();
            }

            @Override
            public Integer next() {
                return values.removeFirst();
            }
        };
        final ObjIterator<Integer> child = Iterators.concat(List.of(tail));
        final ObjIterator<Integer> joined = Iterators.concat(child);
        active.set(joined);
        assertFalse(joined.hasNext());
        values.add(7);
        assertEquals(7, joined.next());
        assertFalse(joined.hasNext());
    }

    @Test
    void primitiveDeferralsDoNotHideDeepConcatenationsOrOpenTheTailEarly() {
        final AtomicInteger opened = new AtomicInteger();
        IntIterator values = IntIterator.of(1, 2);
        final int depth = 20_000;
        for (int i = 0; i < depth; i++) {
            final IntIterator previous = values;
            final int tail = i + 3;
            values = Iterators.concat(IntIterator.defer(() -> previous), IntIterator.defer(() -> {
                opened.incrementAndGet();
                return IntIterator.of(tail);
            }));
        }

        assertEquals(1, values.nextInt());
        assertEquals(0, opened.get());
        assertEquals(2, values.nextInt());
        assertEquals(3, values.nextInt());
        assertEquals(1, opened.get());
        assertEquals(depth - 1, values.count());
        assertEquals(depth, opened.get());
        assertFalse(values.hasNext());
    }

    @Test
    void primitiveCyclesAreRejectedEvenBehindALimitAndOnRetry() {
        for (final boolean bounded : new boolean[] { false, true }) {
            final AtomicReference<LongIterator> active = new AtomicReference<>();
            final LongIterator source = LongIterator.defer(active::get);
            final LongIterator child = Iterators.concat(bounded ? source.limit(3) : source);
            final LongIterator joined = Iterators.concat(LongIterator.of(1L), LongIterator.defer(() -> child));
            active.set(joined);
            assertEquals(1, joined.nextLong());
            assertThrows(IllegalStateException.class, joined::hasNext);
            assertThrows(IllegalStateException.class, joined::nextLong);
            assertThrows(IllegalStateException.class, joined::count);
        }
    }

    @Test
    void scalarCountsCanSeeAReadInsideADeferredOrLimitedInput() {
        for (final boolean deferred : new boolean[] { true, false }) {
            for (final boolean bounded : new boolean[] { true, false }) {
                final CallbackLeaf leaf = new CallbackLeaf();
                final IntIterator input = deferred ? IntIterator.defer(() -> leaf) : leaf;
                final IntIterator joined = Iterators.concat(bounded ? input.limit(3) : input, IntIterator.of(2, 3));
                assertTrue(joined.hasNext());
                leaf.callback = () -> assertEquals(1, joined.nextInt());
                assertEquals(2, joined.count());
                assertFalse(joined.hasNext());
            }
        }
    }

    @Test
    void customCountsStayLazyEvenWhenAReadOnlyViewHidesTheSource() {
        final ObjIterator<Long> compact = new ObjIterator<>() {
            private boolean available = true;

            @Override
            public boolean hasNext() {
                return available;
            }

            @Override
            public Long next() {
                throw new AssertionError("the custom count must handle this range");
            }

            @Override
            public long count() {
                if (!available) {
                    return 0;
                }
                available = false;
                return Long.MAX_VALUE - 1;
            }
        };
        final ObjIterator<Long> combined = Iterators.concat(ObjIterator.just(0L), Iterators.concat(ObjIterator.of(compact)));
        assertEquals(Long.MAX_VALUE, combined.count());
        assertFalse(compact.hasNext());
        assertEquals(0, combined.count());
    }

    @Test
    public void recursiveFactoryReadDoesNotDiscardLaterInputs() {
        for (final boolean collection : new boolean[] { false, true }) {
            for (final boolean nested : new boolean[] { false, true }) {
                for (final boolean caught : new boolean[] { false, true }) {
                    final AtomicReference<ObjIterator<Integer>> active = new AtomicReference<>();
                    final Vector<Integer> live = new Vector<>();
                    final Iterator<Integer> prefix = live.elements().asIterator();
                    final Iterable<Integer> source = () -> {
                        live.add(77);
                        if (caught) {
                            assertThrows(IllegalStateException.class, active.get()::toList);
                        } else {
                            active.get().next();
                        }
                        return List.of(1).iterator();
                    };
                    final List<Integer> tail = new ArrayList<>(List.of(2, 3));
                    final ObjIterator<Integer> first = collection ? Iterators.concatIterables(List.of(() -> prefix, source, tail))
                            : Iterators.concat(() -> prefix, source, tail);
                    final ObjIterator<Integer> joined = nested ? Iterators.concat(first, ObjIterator.empty()) : first;
                    active.set(joined);

                    if (caught) {
                        assertTrue(joined.hasNext());
                    } else {
                        assertThrows(IllegalStateException.class, joined::hasNext);
                    }
                    assertEquals(77, prefix.next());
                    assertEquals(caught ? List.of(1, 2, 3) : tail, joined.toList());
                    assertFalse(joined.hasNext());
                }
            }
        }
    }

    @Test
    public void sourceProbeCanAdvanceIntoAnotherInputWithoutSkippingItsSuffix() {
        for (final boolean primitive : new boolean[] { false, true }) {
            for (final boolean nested : new boolean[] { false, true }) {
                final AtomicReference<Iterator<Integer>> active = new AtomicReference<>();
                final IntIterator probe = new IntIterator() {
                    private boolean entered;

                    @Override
                    public boolean hasNext() {
                        if (!entered) {
                            entered = true;
                            assertEquals(2, active.get().next());
                        }
                        return false;
                    }

                    @Override
                    public int nextInt() {
                        throw new NoSuchElementException();
                    }
                };
                final Iterator<Integer> first = primitive ? Iterators.concat(probe, IntIterator.of(2, 3, 4), IntIterator.of(5))
                        : Iterators.concat(probe, Iterators.concat(ObjIterator.of(2, 3, 4)), ObjIterator.just(5));
                final Iterator<Integer> joined = nested ? Iterators.concat(first, ObjIterator.empty()) : first;
                active.set(joined);
                final List<Integer> values = new ArrayList<>();
                while (joined.hasNext()) {
                    values.add(joined.next());
                }
                assertEquals(List.of(3, 4, 5), values);
            }
        }
    }

    @Test
    void generatedPrimitiveInputsSupportDirectAndNestedBulkReads() {
        checkGeneratedConcat(i -> Iterators.concat(BooleanIterator.generate(() -> i.get() < 3, () -> i.incrementAndGet() == 2)),
                (it, action) -> it.foreachRemaining(action::accept), List.of(false, true, false));
        checkGeneratedConcat(i -> Iterators.concat(CharIterator.generate(() -> i.get() < 3, () -> (char) ('a' + i.getAndIncrement()))),
                (it, action) -> it.foreachRemaining(action::accept), List.of('a', 'b', 'c'));
        checkGeneratedConcat(i -> Iterators.concat(ByteIterator.generate(() -> i.get() < 3, () -> (byte) i.incrementAndGet())),
                (it, action) -> it.foreachRemaining(action::accept), List.of((byte) 1, (byte) 2, (byte) 3));
        checkGeneratedConcat(i -> Iterators.concat(ShortIterator.generate(() -> i.get() < 3, () -> (short) i.incrementAndGet())),
                (it, action) -> it.foreachRemaining(action::accept), List.of((short) 1, (short) 2, (short) 3));
        checkGeneratedConcat(i -> Iterators.concat(IntIterator.generate(() -> i.get() < 3, i::incrementAndGet)),
                (it, action) -> it.foreachRemaining(action::accept), List.of(1, 2, 3));
        checkGeneratedConcat(i -> Iterators.concat(LongIterator.generate(() -> i.get() < 3, i::incrementAndGet)),
                (it, action) -> it.foreachRemaining(action::accept), List.of(1L, 2L, 3L));
        checkGeneratedConcat(i -> Iterators.concat(FloatIterator.generate(() -> i.get() < 3, i::incrementAndGet)),
                (it, action) -> it.foreachRemaining(action::accept), List.of(1F, 2F, 3F));
        checkGeneratedConcat(i -> Iterators.concat(DoubleIterator.generate(() -> i.get() < 3, i::incrementAndGet)),
                (it, action) -> it.foreachRemaining(action::accept), List.of(1D, 2D, 3D));
    }

    private static <T, I extends ImmutableIterator<T>> void checkGeneratedConcat(final java.util.function.Function<AtomicInteger, I> factory,
            final BiConsumer<I, Consumer<T>> drain, final List<T> expected) {
        checkPrimitiveConcat(() -> factory.apply(new AtomicInteger()), drain, expected);
        checkPrimitiveConcat(() -> Iterators.concat(factory.apply(new AtomicInteger())), (it, action) -> it.foreachRemaining(action::accept), expected);
    }

    @Test
    void sparsePrimitiveRowsReleaseSkippedAndReadInputs() throws ReflectiveOperationException {
        final ByteIterator bytes = Iterators.concat(new byte[][] { { 1 }, null, { 2 }, {}, { 3 }, {}, { 4 }, null });
        assertEquals(2, Iterators.advance(bytes, 2));
        assertEquals(3, bytes.nextByte());
        assertEquals(4, bytes.nextByte());
        assertThrows(NoSuchElementException.class, bytes::nextByte);
        assertNoArraysHeld(bytes);

        final DoubleIterator doubles = Iterators.concat(new double[][] { { 0 }, {}, { -0d }, null, { 5d }, { Double.NaN }, {} });
        assertEquals(0d, doubles.nextDouble());
        assertEquals(-0d, doubles.nextDouble());
        assertEquals(5d, doubles.nextDouble());
        assertEquals(Double.NaN, doubles.nextDouble());
        assertThrows(NoSuchElementException.class, doubles::nextDouble);
        assertNoArraysHeld(doubles);
    }

    @Test
    public void primitiveConcatsDrainDirectAndNestedInputsOnce() {
        checkPrimitiveConcat(() -> Iterators.concat(BooleanIterator.of(false), null, Iterators.concat(BooleanIterator.of(true, false))),
                (it, action) -> it.foreachRemaining(action::accept), List.of(false, true, false));
        checkPrimitiveConcat(() -> Iterators.concat(CharIterator.of('a'), null, Iterators.concat(CharIterator.of('b', 'c'))),
                (it, action) -> it.foreachRemaining(action::accept), List.of('a', 'b', 'c'));
        checkPrimitiveConcat(() -> Iterators.concat(ByteIterator.of((byte) 1), null, Iterators.concat(ByteIterator.of((byte) 2, (byte) 3))),
                (it, action) -> it.foreachRemaining(action::accept), List.of((byte) 1, (byte) 2, (byte) 3));
        checkPrimitiveConcat(() -> Iterators.concat(ShortIterator.of((short) 1), null, Iterators.concat(ShortIterator.of((short) 2, (short) 3))),
                (it, action) -> it.foreachRemaining(action::accept), List.of((short) 1, (short) 2, (short) 3));
        checkPrimitiveConcat(() -> Iterators.concat(IntIterator.of(1), null, Iterators.concat(IntIterator.of(2, 3))),
                (it, action) -> it.foreachRemaining(action::accept), List.of(1, 2, 3));
        checkPrimitiveConcat(() -> Iterators.concat(LongIterator.of(1L), null, Iterators.concat(LongIterator.of(2L, 3L))),
                (it, action) -> it.foreachRemaining(action::accept), List.of(1L, 2L, 3L));
        checkPrimitiveConcat(() -> Iterators.concat(FloatIterator.of(1F), null, Iterators.concat(FloatIterator.of(2F, 3F))),
                (it, action) -> it.foreachRemaining(action::accept), List.of(1F, 2F, 3F));
        checkPrimitiveConcat(() -> Iterators.concat(DoubleIterator.of(1D), null, Iterators.concat(DoubleIterator.of(2D, 3D))),
                (it, action) -> it.foreachRemaining(action::accept), List.of(1D, 2D, 3D));
    }

    private static <T, I extends ImmutableIterator<T>> void checkPrimitiveConcat(final Supplier<I> factory, final BiConsumer<I, Consumer<T>> drain,
            final List<T> expected) {
        final I input = factory.get();
        final List<T> seen = new ArrayList<>();
        drain.accept(input, seen::add);
        assertEquals(expected, seen);
        assertFalse(input.hasNext());

        final I counted = factory.get();
        assertEquals(expected.size(), counted.count());
        assertEquals(0, counted.count());

        final I partial = factory.get();
        assertEquals(expected.getFirst(), partial.next());
        assertEquals(expected.get(1), partial.next());
        assertEquals(1, partial.count());
    }

    @Test
    public void nestedConcatsAdvanceEachLeafOnceAndResumeAfterCallbackFailure() {
        final AtomicInteger polls = new AtomicInteger();
        ObjIterator<Integer> result = Iterators.concat(new Iterator<Integer>() {
            private int index;

            @Override
            public boolean hasNext() {
                polls.incrementAndGet();
                return index == 0;
            }

            @Override
            public Integer next() {
                if (index != 0) {
                    throw new NoSuchElementException();
                }
                return index++;
            }
        });

        final int depth = 20_000;
        for (int i = 1; i <= depth; i++) {
            final ObjIterator<Integer> previous = result;
            final Iterable<Integer> input = () -> previous;
            result = switch (i % 4) {
                case 0 -> Iterators.concat(previous, ObjIterator.just(i));
                case 1 -> Iterators.concat(List.of(previous, ObjIterator.just(i)));
                case 2 -> Iterators.concat(input, List.of(i));
                default -> Iterators.concatIterables(List.of(input, List.of(i)));
            };
        }

        final ObjIterator<Integer> joined = result;
        assertEquals(0, joined.next());
        assertEquals(1, polls.get());

        final List<Integer> seen = new ArrayList<>();
        assertThrows(IllegalStateException.class, () -> joined.forEachRemaining(value -> {
            seen.add(value);
            if (value == 3) {
                throw new IllegalStateException();
            }
        }));
        assertEquals(List.of(1, 2, 3), seen);
        assertEquals(4, joined.next());
        assertEquals(depth - 4, joined.count());
        assertFalse(joined.hasNext());
        assertThrows(NoSuchElementException.class, joined::next);
    }

    @Test
    public void reentrantBulkReadAcrossSourcesKeepsTheUnreadSuffix() {
        for (final boolean nested : new boolean[] { false, true }) {
            final ObjIterator<Integer> head = ObjIterator.just(1);
            final ObjIterator<Integer> joined = Iterators.concat(nested ? Iterators.concat(head) : head, ObjIterator.of(2, 3), ObjIterator.of(4, 5));
            final List<Integer> seen = new ArrayList<>();
            joined.forEachRemaining(value -> {
                seen.add(value);
                if (value == 1 || value == 3) {
                    seen.add(joined.next());
                }
            });
            assertEquals(List.of(1, 2, 3, 4, 5), seen);
            assertFalse(joined.hasNext());

            final IntIterator first = IntIterator.of(1);
            final IntIterator ints = Iterators.concat(nested ? Iterators.concat(first) : first, IntIterator.of(2, 3), IntIterator.of(4, 5));
            seen.clear();
            ints.foreachRemaining(value -> {
                seen.add(value);
                if (value == 1 || value == 3) {
                    seen.add(ints.nextInt());
                }
            });
            assertEquals(List.of(1, 2, 3, 4, 5), seen);
            assertFalse(ints.hasNext());

            final AtomicReference<ObjIterator<Integer>> cursor = new AtomicReference<>();
            final ObjIterator<Integer> mapped = Iterators.map(ObjIterator.just(1), value -> {
                assertEquals(2, cursor.get().next());
                return value;
            });
            cursor.set(Iterators.concat(nested ? Iterators.concat(mapped) : mapped, ObjIterator.of(2, 3), ObjIterator.of(4, 5)));
            assertEquals(4, cursor.get().count());
            assertFalse(cursor.get().hasNext());
        }
    }

    @Test
    public void nestedSpecializedConcatsSupportBulkAndMappedTraversal() {
        IntIterator ints = IntIterator.of(-1);
        BiIterator<String, Integer> pairs = BiIterator.of(Map.of("a", 1));
        TriIterator<String, Integer, Boolean> triples = TriIterator.zip(new String[] { "b" }, new Integer[] { 2 }, new Boolean[] { true });
        final int depth = 20_000;
        for (int i = 0; i < depth; i++) {
            ints = Iterators.concat(ints, IntIterator.of(i));
            pairs = Iterators.concat(pairs, BiIterator.empty());
            triples = Iterators.concat(TriIterator.empty(), triples);
        }

        assertEquals(-1, ints.nextInt());
        final AtomicInteger next = new AtomicInteger();
        ints.foreachRemaining(value -> assertEquals(next.getAndIncrement(), value));
        assertEquals(depth, next.get());
        assertEquals(List.of("a1"), pairs.map((key, value) -> key + value).toList());
        assertEquals(List.of("b2true"), triples.map((key, value, flag) -> key + value + flag).toList());
        assertEquals(0, pairs.count());
        assertEquals(0, triples.count());
    }

    @Test
    public void advancingAnInnerConcatDoesNotResurrectItsPreviousLiveInput() {
        final List<Integer> added = new ArrayList<>(List.of(1));
        final Iterator<Integer> live = new Iterator<>() {
            private int index;

            @Override
            public boolean hasNext() {
                return index < added.size();
            }

            @Override
            public Integer next() {
                return added.get(index++);
            }
        };

        final ObjIterator<Integer> first = Iterators.concat(live);
        final ObjIterator<Integer> inner = Iterators.concat(first, ObjIterator.of(2, 3));
        final ObjIterator<Integer> outer = Iterators.concat(inner, ObjIterator.just(4));
        assertEquals(1, outer.next());
        assertEquals(2, inner.next());
        added.add(9);
        // The independent traversal already advanced past "first". The outer iterator
        // must resume on the current input, even though "first" is live again.
        assertEquals(List.of(3, 4), outer.toList());
        assertEquals(9, first.next());
        assertFalse(inner.hasNext());
    }

    @Test
    public void recursiveIterableConcatFailsWithoutLooping() {
        final AtomicReference<ObjIterator<Integer>> self = new AtomicReference<>();
        final Iterable<Integer> recursive = self::get;
        final ObjIterator<Integer> joined = Iterators.concat(recursive, List.of(1));
        self.set(joined);
        assertThrows(IllegalStateException.class, joined::hasNext);
    }

    @Test
    public void nestedCountStopsAtOverflowBeforeOpeningTheFollowingSource() {
        final ObjIterator<Integer> maximum = Iterators.repeat(1, Long.MAX_VALUE);
        final ObjIterator<Integer> oneMore = Iterators.concat(ObjIterator.just(2));
        final ObjIterator<Integer> result = Iterators.concat(maximum, oneMore, ObjIterator.just(3));
        assertThrows(ArithmeticException.class, result::count);
        assertEquals(3, result.next());
        assertFalse(result.hasNext());
    }

    @Test
    public void nestingPartiallyConsumedIteratorsPreservesTheirExactPosition() {
        final IntIterator ints = Iterators.concat(IntIterator.of(0, 1), IntIterator.of(2, 3));
        assertEquals(0, ints.nextInt());
        final IntIterator nested = Iterators.concat(IntIterator.empty(), ints);
        assertEquals(1, nested.nextInt());
        final ObjIterator<Integer> objects = Iterators.concat(nested, ObjIterator.just(4));
        assertTrue(objects.hasNext());
        assertEquals(2, ints.nextInt());
        assertEquals(List.of(3, 4), objects.toList());
        assertFalse(ints.hasNext());
        assertFalse(nested.hasNext());
    }

    @Test
    public void nestedCollectionCanSupplyAnotherSourceAfterAnEmptyCheck() {
        final ArrayDeque<Iterator<Integer>> inputs = new ArrayDeque<>(List.of(List.of(1).iterator()));
        final Collection<Iterator<Integer>> live = new AbstractCollection<>() {
            @Override
            public Iterator<Iterator<Integer>> iterator() {
                return new Iterator<>() {
                    @Override
                    public boolean hasNext() {
                        return !inputs.isEmpty();
                    }

                    @Override
                    public Iterator<Integer> next() {
                        return inputs.removeFirst();
                    }
                };
            }

            @Override
            public int size() {
                return inputs.size();
            }
        };

        final ObjIterator<Integer> nested = Iterators.concat(Iterators.concat(Iterators.concat(live)));
        assertEquals(1, nested.next());
        assertFalse(nested.hasNext());
        inputs.add(List.of(2, 3).iterator());
        assertEquals(List.of(2, 3), nested.toList());
    }

    // concat

    @Test
    public void concatResumesAfterFailedActionInEachSource() {
        final List<Integer> first = new ArrayList<>(List.of(1, 2, 3));
        final List<Integer> second = new ArrayList<>(List.of(4, 5));

        for (final ObjIterator<Integer> iter : List.of(Iterators.concat(first, second), Iterators.concat(first.iterator(), second.iterator()),
                Iterators.concatIterables(List.of(first, second)), Iterators.concat(List.of(first.iterator(), second.iterator())))) {
            assertEquals(1, iter.next());
            final List<Integer> seen = new ArrayList<>();
            for (final int stop : new int[] { 2, 4 }) {
                assertThrows(IllegalStateException.class, () -> iter.forEachRemaining(value -> {
                    seen.add(value);
                    if (value == stop) {
                        throw new IllegalStateException();
                    }
                }));
            }
            assertEquals(List.of(2, 3, 4), seen);
            assertEquals(List.of(5), iter.toList());
            assertFalse(iter.hasNext());
        }
    }

    @Test
    public void testConcat_AllNulls() {
        @SuppressWarnings("unchecked")
        Iterator<Integer>[] all = new Iterator[] { null, null };
        ObjIterator<Integer> r = Iterators.concat(all);
        assertFalse(r.hasNext());
    }

    @Test
    public void testConcat_EmptyVarargs() {
        @SuppressWarnings("unchecked")
        Iterator<String>[] empty = new Iterator[0];
        ObjIterator<String> r = Iterators.concat(empty);
        assertFalse(r.hasNext());
    }

    @Test
    public void testConcat_LazyDoesNotConsumeFirstUntilNeeded() {
        AtomicBoolean firstAdvanced = new AtomicBoolean(false);
        Iterator<Integer> first = new Iterator<>() {
            final Iterator<Integer> inner = Arrays.asList(1, 2).iterator();

            @Override
            public boolean hasNext() {
                return inner.hasNext();
            }

            @Override
            public Integer next() {
                firstAdvanced.set(true);
                return inner.next();
            }
        };
        Iterators.concat(first, Arrays.asList(3).iterator());
        // Concat should not have advanced the source iterator at construction time.
        assertFalse(firstAdvanced.get());
    }

    @Test
    public void testConcat_NullIteratorEntriesHandled() {
        Iterator<Integer> a = Arrays.asList(1, 2).iterator();
        Iterator<Integer> b = null;
        Iterator<Integer> c = Arrays.asList(3).iterator();
        // Null iterators in the array should be skipped, not produce NPE.
        ObjIterator<Integer> r = Iterators.concat(a, b, c);
        assertEquals(Arrays.asList(1, 2, 3), r.toList());
    }

    /** D6: concat copies its varargs array, so a later write to it cannot change what the iterator yields. */
    @Test
    public void testConcat_varargsArrayIsCopied() {
        @SuppressWarnings("unchecked")
        final Iterator<String>[] iterators = new Iterator[] { Arrays.asList("x").iterator(), Arrays.asList("y").iterator() };
        final ObjIterator<String> objIter = Iterators.concat(iterators);
        iterators[1] = Arrays.asList("MUTATED").iterator();
        assertEquals(Arrays.asList("x", "y"), drainToList(objIter));

        final int[][] arrays = { { 1 }, { 2 } };
        final IntIterator intIter = Iterators.concat(arrays);
        arrays[1] = new int[] { 99 };
        Assertions.assertArrayEquals(new int[] { 1, 2 }, intIter.toArray());

        final IntIterator[] intIterators = { IntIterator.of(1), IntIterator.of(2) };
        final IntIterator concatenated = Iterators.concat(intIterators);
        intIterators[1] = IntIterator.of(99);
        Assertions.assertArrayEquals(new int[] { 1, 2 }, concatenated.toArray());

        @SuppressWarnings("unchecked")
        final Iterable<String>[] iterables = new Iterable[] { Arrays.asList("x"), Arrays.asList("y") };
        final ObjIterator<String> fromIterables = Iterators.concat(iterables);
        iterables[1] = Arrays.asList("MUTATED");
        assertEquals(Arrays.asList("x", "y"), drainToList(fromIterables));
    }

    @Test
    public void testConcatArrays() {
        boolean[] arr1 = { true, false };
        boolean[] arr2 = { true };
        BooleanIterator iter = Iterators.concat(arr1, arr2);

        assertTrue(iter.nextBoolean());
        assertFalse(iter.nextBoolean());
        assertTrue(iter.nextBoolean());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testConcatBiAndTriIteratorsValidateCallbacksUpFront() {
        final BiIterator<String, Integer> bi = Iterators.concat(BiIterator.empty());
        assertThrows(IllegalArgumentException.class, () -> bi.map(null));
        assertThrows(IllegalArgumentException.class, () -> bi.forEachRemaining((BiConsumer<String, Integer>) null));
        assertThrows(IllegalArgumentException.class, () -> bi.foreachRemaining((Throwables.BiConsumer<String, Integer, RuntimeException>) null));

        final TriIterator<String, Integer, Double> tri = Iterators.concat(TriIterator.empty());
        assertThrows(IllegalArgumentException.class, () -> tri.map(null));
        assertThrows(IllegalArgumentException.class, () -> tri.forEachRemaining((TriConsumer<String, Integer, Double>) null));
        assertThrows(IllegalArgumentException.class, () -> tri.foreachRemaining((Throwables.TriConsumer<String, Integer, Double, RuntimeException>) null));
    }

    @Test
    public void testConcatBiIterator_AllEmptyIterators() {
        BiIterator<String, Integer> empty1 = BiIterator.empty();
        BiIterator<String, Integer> empty2 = BiIterator.empty();
        BiIterator<String, Integer> empty3 = BiIterator.empty();

        BiIterator<String, Integer> result = Iterators.concat(empty1, empty2, empty3);

        assertFalse(result.hasNext());
        assertThrows(NoSuchElementException.class, () -> result.next());
    }

    @Test
    public void testConcatBiIterator_EmptyArray() {
        BiIterator<String, Integer> result = Iterators.concat(new BiIterator[0]);
        assertFalse(result.hasNext());
        assertThrows(NoSuchElementException.class, () -> result.next());
    }

    @Test
    public void testConcatBiIterator_ForEachRemaining() {
        List<Pair<String, Integer>> pairs1 = new ArrayList<>();
        pairs1.add(Pair.of("a", 1));
        pairs1.add(Pair.of("b", 2));

        List<Pair<String, Integer>> pairs2 = new ArrayList<>();
        pairs2.add(Pair.of("c", 3));

        BiIterator<String, Integer> iter1 = createBiIterator(pairs1);
        BiIterator<String, Integer> iter2 = createBiIterator(pairs2);
        BiIterator<String, Integer> result = Iterators.concat(iter1, iter2);

        List<String> keys = new ArrayList<>();
        List<Integer> values = new ArrayList<>();

        BiConsumer<String, Integer> action = (k, v) -> {
            keys.add(k);
            values.add(v);
        };

        result.forEachRemaining(action);

        assertEquals(3, keys.size());
        assertEquals(List.of("a", "b", "c"), keys);
        assertEquals(List.of(1, 2, 3), values);
    }

    @Test
    public void testConcatBiIterator_HasNextMultipleCalls() {
        List<Pair<String, Integer>> pairs = new ArrayList<>();
        pairs.add(Pair.of("a", 1));

        BiIterator<String, Integer> iter = createBiIterator(pairs);
        BiIterator<String, Integer> result = Iterators.concat(iter);

        assertTrue(result.hasNext());
        assertTrue(result.hasNext());
        assertTrue(result.hasNext());

        assertEquals(Pair.of("a", 1), result.next());
        assertFalse(result.hasNext());
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatBiIterator_Map() {
        List<Pair<String, Integer>> pairs1 = new ArrayList<>();
        pairs1.add(Pair.of("a", 1));
        pairs1.add(Pair.of("b", 2));

        List<Pair<String, Integer>> pairs2 = new ArrayList<>();
        pairs2.add(Pair.of("c", 3));

        BiIterator<String, Integer> iter1 = createBiIterator(pairs1);
        BiIterator<String, Integer> iter2 = createBiIterator(pairs2);
        BiIterator<String, Integer> result = Iterators.concat(iter1, iter2);

        BiFunction<String, Integer, String> mapper = (k, v) -> k + v;
        ObjIterator<String> mapped = result.map(mapper);

        assertTrue(mapped.hasNext());
        assertEquals("a1", mapped.next());
        assertEquals("b2", mapped.next());
        assertEquals("c3", mapped.next());
        assertFalse(mapped.hasNext());
    }

    @Test
    public void testConcatBiIterator_MapWithEmptyIterators() {
        List<Pair<String, Integer>> pairs = new ArrayList<>();
        pairs.add(Pair.of("a", 1));

        List<Pair<String, Integer>> emptyPairs = new ArrayList<>();

        BiIterator<String, Integer> iter1 = createBiIterator(pairs);
        BiIterator<String, Integer> emptyIter = createBiIterator(emptyPairs);
        BiIterator<String, Integer> result = Iterators.concat(iter1, emptyIter);

        BiFunction<String, Integer, String> mapper = (k, v) -> k + v;
        ObjIterator<String> mapped = result.map(mapper);

        assertTrue(mapped.hasNext());
        assertEquals("a1", mapped.next());
        assertFalse(mapped.hasNext());
        assertThrows(NoSuchElementException.class, () -> mapped.next());
    }

    @Test
    public void testConcatBiIterator_MultipleIterators() {
        List<Pair<String, Integer>> pairs1 = new ArrayList<>();
        pairs1.add(Pair.of("a", 1));
        pairs1.add(Pair.of("b", 2));

        List<Pair<String, Integer>> pairs2 = new ArrayList<>();
        pairs2.add(Pair.of("c", 3));
        pairs2.add(Pair.of("d", 4));

        BiIterator<String, Integer> iter1 = createBiIterator(pairs1);
        BiIterator<String, Integer> iter2 = createBiIterator(pairs2);
        BiIterator<String, Integer> result = Iterators.concat(iter1, iter2);

        assertTrue(result.hasNext());
        assertEquals(Pair.of("a", 1), result.next());
        assertEquals(Pair.of("b", 2), result.next());
        assertEquals(Pair.of("c", 3), result.next());
        assertEquals(Pair.of("d", 4), result.next());
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatBiIterator_NextWithAction() {
        List<Pair<String, Integer>> pairs = new ArrayList<>();
        pairs.add(Pair.of("a", 1));
        pairs.add(Pair.of("b", 2));

        BiIterator<String, Integer> iter = createBiIterator(pairs);
        BiIterator<String, Integer> result = Iterators.concat(iter);

        List<String> keys = new ArrayList<>();
        List<Integer> values = new ArrayList<>();

        result.next((k, v) -> {
            keys.add(k);
            values.add(v);
        });

        assertEquals(1, keys.size());
        assertEquals("a", keys.get(0));
        assertEquals(1, values.get(0));
    }

    @Test
    public void testConcatBiIterator_SingleIterator() {
        List<Pair<String, Integer>> pairs = new ArrayList<>();
        pairs.add(Pair.of("a", 1));
        pairs.add(Pair.of("b", 2));

        BiIterator<String, Integer> iter1 = createBiIterator(pairs);
        BiIterator<String, Integer> result = Iterators.concat(iter1);

        assertTrue(result.hasNext());
        assertEquals(Pair.of("a", 1), result.next());
        assertTrue(result.hasNext());
        assertEquals(Pair.of("b", 2), result.next());
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatBiIterator_WithEmptyIterators() {
        List<Pair<String, Integer>> pairs1 = new ArrayList<>();
        pairs1.add(Pair.of("a", 1));

        List<Pair<String, Integer>> emptyPairs = new ArrayList<>();

        List<Pair<String, Integer>> pairs2 = new ArrayList<>();
        pairs2.add(Pair.of("b", 2));

        BiIterator<String, Integer> iter1 = createBiIterator(pairs1);
        BiIterator<String, Integer> emptyIter = createBiIterator(emptyPairs);
        BiIterator<String, Integer> iter2 = createBiIterator(pairs2);
        BiIterator<String, Integer> result = Iterators.concat(iter1, emptyIter, iter2);

        assertTrue(result.hasNext());
        assertEquals(Pair.of("a", 1), result.next());
        assertTrue(result.hasNext());
        assertEquals(Pair.of("b", 2), result.next());
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatBiIterators() {
        BiIterator<String, Integer> iter1 = createBiIterator(Arrays.asList(Pair.of("a", 1), Pair.of("b", 2)));
        BiIterator<String, Integer> iter2 = createBiIterator(Arrays.asList(Pair.of("c", 3)));

        BiIterator<String, Integer> result = Iterators.concat(iter1, iter2);
        List<Pair<String, Integer>> list = new ArrayList<>();
        result.forEachRemaining((l, r) -> list.add(Pair.of(l, r)));

        assertEquals(3, list.size());
        assertEquals("a", list.get(0).left());
        assertEquals(1, list.get(0).right());

        result = Iterators.concat((BiIterator<String, Integer>[]) null);
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatBooleanArrays() {
        BooleanIterator iter = Iterators.concat(new boolean[] { true, false }, new boolean[] { true }, new boolean[] { false, false });
        List<Boolean> result = new ArrayList<>();
        while (iter.hasNext()) {
            result.add(iter.nextBoolean());
        }
        assertEquals(Arrays.asList(true, false, true, false, false), result);

        iter = Iterators.concat(new boolean[0], new boolean[0]);
        assertFalse(iter.hasNext());

        iter = Iterators.concat((boolean[][]) null);
        assertFalse(iter.hasNext());
    }

    @Test
    public void testConcatBooleanArrays_Empty() {
        BooleanIterator result = Iterators.concat(new boolean[0], new boolean[0]);
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatBooleanIterators() {
        BooleanIterator iter1 = BooleanIterator.of(true, false);
        BooleanIterator iter2 = BooleanIterator.of(true);
        BooleanIterator result = Iterators.concat(iter1, iter2);

        List<Boolean> list = new ArrayList<>();
        while (result.hasNext()) {
            list.add(result.nextBoolean());
        }
        assertEquals(Arrays.asList(true, false, true), list);

        result = Iterators.concat((BooleanIterator[]) null);
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatBooleanIterators_Empty() {
        BooleanIterator result = Iterators.concat(BooleanIterator.empty(), BooleanIterator.empty());
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatByteArrays() {
        ByteIterator iter = Iterators.concat(new byte[] { 1, 2 }, new byte[] { 3, 4 });
        List<Byte> result = new ArrayList<>();
        while (iter.hasNext()) {
            result.add(iter.nextByte());
        }
        assertEquals(Arrays.asList((byte) 1, (byte) 2, (byte) 3, (byte) 4), result);

        iter = Iterators.concat((byte[][]) null);
        assertFalse(iter.hasNext());
    }

    @Test
    public void testConcatByteArrays_Empty() {
        ByteIterator result = Iterators.concat(new byte[0], new byte[0]);
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatByteIterators() {
        ByteIterator iter1 = ByteIterator.of((byte) 1, (byte) 2);
        ByteIterator iter2 = ByteIterator.of((byte) 3);
        ByteIterator result = Iterators.concat(iter1, iter2);

        List<Byte> list = new ArrayList<>();
        while (result.hasNext()) {
            list.add(result.nextByte());
        }
        assertEquals(Arrays.asList((byte) 1, (byte) 2, (byte) 3), list);

        result = Iterators.concat((ByteIterator[]) null);
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatByteIterators_Empty() {
        ByteIterator result = Iterators.concat(ByteIterator.empty(), ByteIterator.empty());
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatCharArrays() {
        CharIterator iter = Iterators.concat(new char[] { 'a', 'b' }, new char[] { 'c' });
        List<Character> result = new ArrayList<>();
        while (iter.hasNext()) {
            result.add(iter.nextChar());
        }
        assertEquals(Arrays.asList('a', 'b', 'c'), result);

        iter = Iterators.concat((char[][]) null);
        assertFalse(iter.hasNext());
    }

    @Test
    public void testConcatCharArrays_Empty() {
        CharIterator result = Iterators.concat(new char[0], new char[0]);
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatCharIterators() {
        CharIterator iter1 = CharIterator.of('a', 'b');
        CharIterator iter2 = CharIterator.of('c');
        CharIterator result = Iterators.concat(iter1, iter2);

        List<Character> list = new ArrayList<>();
        while (result.hasNext()) {
            list.add(result.nextChar());
        }
        assertEquals(Arrays.asList('a', 'b', 'c'), list);

        result = Iterators.concat((CharIterator[]) null);
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatCharIterators_Empty() {
        CharIterator result = Iterators.concat(CharIterator.empty(), CharIterator.empty());
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatCollection() {
        List<Iterator<String>> iterators = Arrays.asList(Arrays.asList("a", "b").iterator(), Arrays.asList("c", "d").iterator());

        ObjIterator<String> result = Iterators.concat(iterators);

        assertEquals("a", result.next());
        assertEquals("b", result.next());
        assertEquals("c", result.next());
        assertEquals("d", result.next());
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatCollection_EmptyCollection() {
        ObjIterator<String> iter = Iterators.concat(Collections.<Iterator<String>> emptyList());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testConcatCollectionOfIterators() {
        Collection<Iterator<String>> collection = Arrays.asList(Arrays.asList("a", "b").iterator(), Arrays.asList("c").iterator());
        ObjIterator<String> iter = Iterators.concat(collection);
        assertEquals(Arrays.asList("a", "b", "c"), iter.toList());

        iter = Iterators.concat((Collection<Iterator<String>>) null);
        assertFalse(iter.hasNext());
    }

    @Test
    public void testConcatDoubleArrays() {
        DoubleIterator iter = Iterators.concat(new double[] { 1.0, 2.0 }, new double[] { 3.0, 4.0 });
        List<Double> result = new ArrayList<>();
        while (iter.hasNext()) {
            result.add(iter.nextDouble());
        }
        assertEquals(Arrays.asList(1.0, 2.0, 3.0, 4.0), result);

        iter = Iterators.concat((double[][]) null);
        assertFalse(iter.hasNext());
    }

    @Test
    public void testConcatDoubleArrays_Empty() {
        DoubleIterator result = Iterators.concat(new double[0], new double[0]);
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatDoubleIterators() {
        DoubleIterator iter1 = DoubleIterator.of(1.0, 2.0);
        DoubleIterator iter2 = DoubleIterator.of(3.0);
        DoubleIterator result = Iterators.concat(iter1, iter2);

        List<Double> list = new ArrayList<>();
        while (result.hasNext()) {
            list.add(result.nextDouble());
        }
        assertEquals(Arrays.asList(1.0, 2.0, 3.0), list);

        result = Iterators.concat((DoubleIterator[]) null);
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatDoubleIterators_Empty() {
        DoubleIterator result = Iterators.concat(DoubleIterator.empty(), DoubleIterator.empty());
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatFloatArrays() {
        FloatIterator iter = Iterators.concat(new float[] { 1.0f, 2.0f }, new float[] { 3.0f });
        List<Float> result = new ArrayList<>();
        while (iter.hasNext()) {
            result.add(iter.nextFloat());
        }
        assertEquals(Arrays.asList(1.0f, 2.0f, 3.0f), result);

        iter = Iterators.concat((float[][]) null);
        assertFalse(iter.hasNext());
    }

    @Test
    public void testConcatFloatArrays_Empty() {
        FloatIterator result = Iterators.concat(new float[0], new float[0]);
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatFloatIterators() {
        FloatIterator iter1 = FloatIterator.of(1.0f, 2.0f);
        FloatIterator iter2 = FloatIterator.of(3.0f);
        FloatIterator result = Iterators.concat(iter1, iter2);

        List<Float> list = new ArrayList<>();
        while (result.hasNext()) {
            list.add(result.nextFloat());
        }
        assertEquals(Arrays.asList(1.0f, 2.0f, 3.0f), list);

        result = Iterators.concat((FloatIterator[]) null);
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatFloatIterators_Empty() {
        FloatIterator result = Iterators.concat(FloatIterator.empty(), FloatIterator.empty());
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatIntArrays() {
        IntIterator iter = Iterators.concat(new int[] { 1, 2 }, new int[] { 3, 4, 5 });
        List<Integer> result = new ArrayList<>();
        while (iter.hasNext()) {
            result.add(iter.nextInt());
        }
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), result);

        iter = Iterators.concat((int[][]) null);
        assertFalse(iter.hasNext());
    }

    @Test
    public void testConcatIntArrays_Empty() {
        IntIterator result = Iterators.concat(new int[0], new int[0]);
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatIntIterators() {
        IntIterator iter1 = IntIterator.of(1, 2);
        IntIterator iter2 = IntIterator.of(3, 4);
        IntIterator result = Iterators.concat(iter1, iter2);

        List<Integer> list = new ArrayList<>();
        while (result.hasNext()) {
            list.add(result.nextInt());
        }
        assertEquals(Arrays.asList(1, 2, 3, 4), list);

        result = Iterators.concat((IntIterator[]) null);
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatIntIterators_Empty() {
        IntIterator result = Iterators.concat(IntIterator.empty(), IntIterator.empty());
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatIterables() {
        ObjIterator<String> iter = Iterators.concat(Arrays.asList("a", "b"), Arrays.asList("c"), Collections.emptyList());
        assertEquals(Arrays.asList("a", "b", "c"), iter.toList());

        iter = Iterators.concat((Iterable<String>[]) null);
        assertFalse(iter.hasNext());
    }

    @Test
    public void testConcatIterables_EmptyIterables() {
        @SuppressWarnings("unchecked")
        ObjIterator<String> iter = Iterators.concat(Collections.<String> emptyList(), Collections.<String> emptyList());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testConcatIterableVarargsObtainsIteratorsLazily() {
        final AtomicInteger firstIteratorCalls = new AtomicInteger();
        final AtomicInteger secondIteratorCalls = new AtomicInteger();
        final Iterable<Integer> first = () -> {
            firstIteratorCalls.incrementAndGet();
            return Collections.singleton(1).iterator();
        };
        final Iterable<Integer> second = () -> {
            secondIteratorCalls.incrementAndGet();
            return Collections.singleton(2).iterator();
        };

        final ObjIterator<Integer> concatenated = Iterators.concat(first, second);
        assertEquals(0, firstIteratorCalls.get());
        assertEquals(0, secondIteratorCalls.get());

        assertTrue(concatenated.hasNext());
        assertEquals(1, firstIteratorCalls.get());
        assertEquals(0, secondIteratorCalls.get());
        assertEquals(Integer.valueOf(1), concatenated.next());

        assertTrue(concatenated.hasNext());
        assertEquals(1, secondIteratorCalls.get());
        assertEquals(Integer.valueOf(2), concatenated.next());
    }

    @Test
    public void testConcatIteratorCollection() {
        List<Iterator<String>> iterators = Arrays.asList(Arrays.asList("a", "b").iterator(), Arrays.asList("c").iterator(), Arrays.asList("d", "e").iterator());

        ObjIterator<String> result = Iterators.concat(iterators);

        List<String> collected = new ArrayList<>();
        while (result.hasNext()) {
            collected.add(result.next());
        }
        assertEquals(Arrays.asList("a", "b", "c", "d", "e"), collected);
    }

    @Test
    public void testConcatIterators() {
        ObjIterator<Integer> iter = Iterators.concat(Arrays.asList(1, 2).iterator(), Arrays.asList(3, 4).iterator(), Arrays.asList(5).iterator());
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), iter.toList());

        iter = Iterators.concat((Iterator<Integer>[]) null);
        assertFalse(iter.hasNext());
    }

    @Test
    public void testConcatIterators_EmptyIterators() {
        @SuppressWarnings("unchecked")
        ObjIterator<Integer> iter = Iterators.concat(Collections.<Integer> emptyIterator(), Collections.<Integer> emptyIterator());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testConcatIterators_SingleIterator() {
        @SuppressWarnings("unchecked")
        ObjIterator<Integer> iter = Iterators.concat(Arrays.asList(1, 2, 3).iterator());
        assertEquals(Arrays.asList(1, 2, 3), iter.toList());
    }

    @Test
    public void testConcatLongArrays() {
        LongIterator iter = Iterators.concat(new long[] { 1L, 2L }, new long[] { 3L });
        List<Long> result = new ArrayList<>();
        while (iter.hasNext()) {
            result.add(iter.nextLong());
        }
        assertEquals(Arrays.asList(1L, 2L, 3L), result);

        iter = Iterators.concat((long[][]) null);
        assertFalse(iter.hasNext());
    }

    @Test
    public void testConcatLongArrays_Empty() {
        LongIterator result = Iterators.concat(new long[0], new long[0]);
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatLongIterators() {
        LongIterator iter1 = LongIterator.of(1L, 2L);
        LongIterator iter2 = LongIterator.of(3L);
        LongIterator result = Iterators.concat(iter1, iter2);

        List<Long> list = new ArrayList<>();
        while (result.hasNext()) {
            list.add(result.nextLong());
        }
        assertEquals(Arrays.asList(1L, 2L, 3L), list);

        result = Iterators.concat((LongIterator[]) null);
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatLongIterators_Empty() {
        LongIterator result = Iterators.concat(LongIterator.empty(), LongIterator.empty());
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatMaps() {
        Map<String, Integer> map1 = new HashMap<>();
        map1.put("a", 1);
        map1.put("b", 2);

        Map<String, Integer> map2 = new HashMap<>();
        map2.put("c", 3);

        ObjIterator<Map.Entry<String, Integer>> iter = Iterators.concat(map1, map2);
        assertEquals(3, iter.toList().size());

        iter = Iterators.concat((Map<String, Integer>[]) null);
        assertFalse(iter.hasNext());
    }

    @Test
    public void testConcatMaps_Dedicated() {
        Map<String, Integer> m1 = new HashMap<>();
        m1.put("a", 1);
        Map<String, Integer> m2 = new HashMap<>();
        m2.put("b", 2);

        @SuppressWarnings("unchecked")
        ObjIterator<Map.Entry<String, Integer>> iter = Iterators.concat(m1, m2);
        List<Map.Entry<String, Integer>> result = iter.toList();
        assertEquals(2, result.size());
    }

    @Test
    public void testConcatMaps_EmptyMapArrayCoverage() {
        @SuppressWarnings("unchecked")
        ObjIterator<Map.Entry<String, Integer>> result = Iterators.concat(new Map[0]);
        assertFalse(result.hasNext());
    }

    /**
     * D3: {@code concat(Map...)} grabbed every {@code entrySet().iterator()} up front, so modifying any of the maps
     * afterwards threw {@code ConcurrentModificationException} on the first {@code next()} - even for a map whose
     * turn had not come yet. Its siblings {@code concat(Iterable...)} / {@code concatIterables} are lazy.
     */
    @Test
    public void testConcatMaps_entrySetsAreIteratedLazily() {
        final Map<String, Integer> first = new java.util.LinkedHashMap<>();
        first.put("a", 1);
        final Map<String, Integer> second = new java.util.LinkedHashMap<>();
        second.put("b", 2);

        final ObjIterator<Map.Entry<String, Integer>> iter = Iterators.concat(first, second);
        second.put("c", 3); // second's turn has not come yet

        final List<String> keys = new ArrayList<>();

        while (iter.hasNext()) {
            keys.add(iter.next().getKey());
        }

        assertEquals(Arrays.asList("a", "b", "c"), keys);

        // A map that is empty when concat() is called but filled before its turn still contributes.
        final Map<String, Integer> filledLater = new java.util.LinkedHashMap<>();
        final ObjIterator<Map.Entry<String, Integer>> lazy = Iterators.concat(Collections.singletonMap("x", 1), filledLater);
        filledLater.put("y", 2);
        assertEquals(Arrays.asList("x", "y"), Iterators.map(lazy, Map.Entry::getKey).toList());

        // null maps are still skipped, and an all-null input is still empty.
        @SuppressWarnings("unchecked")
        final Map<String, Integer>[] withNull = new Map[] { Collections.singletonMap("k", 1), null, Collections.emptyMap() };
        assertEquals(Arrays.asList("k"), Iterators.map(Iterators.concat(withNull), Map.Entry::getKey).toList());

        @SuppressWarnings("unchecked")
        final Map<String, Integer>[] allNull = new Map[] { null };
        assertFalse(Iterators.concat(allNull).hasNext());
    }

    @Test
    public void testConcatMaps_MultipleMapsCoverage() {
        Map<String, Integer> map1 = new HashMap<>();
        map1.put("a", 1);
        map1.put("b", 2);
        Map<String, Integer> map2 = new HashMap<>();
        map2.put("c", 3);

        @SuppressWarnings("unchecked")
        ObjIterator<Map.Entry<String, Integer>> result = Iterators.concat(map1, map2);
        List<Map.Entry<String, Integer>> entries = new ArrayList<>();
        result.forEachRemaining(entries::add);
        assertEquals(3, entries.size());
    }

    @Test
    public void testConcatMaps_SingleMap() {
        Map<String, Integer> map = new HashMap<>();
        map.put("x", 10);

        @SuppressWarnings("unchecked")
        ObjIterator<Map.Entry<String, Integer>> result = Iterators.concat(map);
        List<Map.Entry<String, Integer>> entries = new ArrayList<>();
        result.forEachRemaining(entries::add);
        assertEquals(1, entries.size());
        assertEquals("x", entries.get(0).getKey());
        assertEquals(10, entries.get(0).getValue());
    }

    @Test
    public void testConcatObjectArrays() {
        ObjIterator<String> iter = Iterators.concat(new String[] { "a", "b" }, new String[] { "c" }, new String[] { "d", "e" });
        assertEquals(Arrays.asList("a", "b", "c", "d", "e"), iter.toList());

        iter = Iterators.concat((String[][]) null);
        assertFalse(iter.hasNext());
    }

    @Test
    public void testConcatObjectArrays_EmptyArrays() {
        ObjIterator<String> iter = Iterators.concat(new String[0], new String[0]);
        assertFalse(iter.hasNext());
    }

    @Test
    public void testConcatObjectArrays_SingleArray() {
        ObjIterator<String> iter = Iterators.concat(new String[] { "a", "b" });
        assertEquals(Arrays.asList("a", "b"), iter.toList());
    }

    @Test
    public void testConcatPrimitiveArrays() {
        char[] charArr1 = { 'a', 'b' };
        char[] charArr2 = { 'c', 'd' };
        CharIterator charIter = Iterators.concat(charArr1, charArr2);
        assertEquals('a', charIter.nextChar());
        assertEquals('b', charIter.nextChar());
        assertEquals('c', charIter.nextChar());
        assertEquals('d', charIter.nextChar());
        assertFalse(charIter.hasNext());

        byte[] byteArr1 = { 1, 2 };
        byte[] byteArr2 = { 3, 4 };
        ByteIterator byteIter = Iterators.concat(byteArr1, byteArr2);
        assertEquals((byte) 1, byteIter.nextByte());
        assertEquals((byte) 2, byteIter.nextByte());
        assertEquals((byte) 3, byteIter.nextByte());
        assertEquals((byte) 4, byteIter.nextByte());
        assertFalse(byteIter.hasNext());

        short[] shortArr1 = { 10, 20 };
        short[] shortArr2 = { 30, 40 };
        ShortIterator shortIter = Iterators.concat(shortArr1, shortArr2);
        assertEquals((short) 10, shortIter.nextShort());
        assertEquals((short) 20, shortIter.nextShort());
        assertEquals((short) 30, shortIter.nextShort());
        assertEquals((short) 40, shortIter.nextShort());
        assertFalse(shortIter.hasNext());

        long[] longArr1 = { 100L, 200L };
        long[] longArr2 = { 300L, 400L };
        LongIterator longIter = Iterators.concat(longArr1, longArr2);
        assertEquals(100L, longIter.nextLong());
        assertEquals(200L, longIter.nextLong());
        assertEquals(300L, longIter.nextLong());
        assertEquals(400L, longIter.nextLong());
        assertFalse(longIter.hasNext());

        float[] floatArr1 = { 1.1f, 2.2f };
        float[] floatArr2 = { 3.3f, 4.4f };
        FloatIterator floatIter = Iterators.concat(floatArr1, floatArr2);
        assertEquals(1.1f, floatIter.nextFloat(), 0.001f);
        assertEquals(2.2f, floatIter.nextFloat(), 0.001f);
        assertEquals(3.3f, floatIter.nextFloat(), 0.001f);
        assertEquals(4.4f, floatIter.nextFloat(), 0.001f);
        assertFalse(floatIter.hasNext());

        double[] doubleArr1 = { 1.11, 2.22 };
        double[] doubleArr2 = { 3.33, 4.44 };
        DoubleIterator doubleIter = Iterators.concat(doubleArr1, doubleArr2);
        assertEquals(1.11, doubleIter.nextDouble(), 0.001);
        assertEquals(2.22, doubleIter.nextDouble(), 0.001);
        assertEquals(3.33, doubleIter.nextDouble(), 0.001);
        assertEquals(4.44, doubleIter.nextDouble(), 0.001);
        assertFalse(doubleIter.hasNext());
    }

    /**
     * J1: the javadoc claimed "The array is copied, so writing to it afterwards does not change what the returned
     * iterator yields". Only the <i>varargs</i> array is cloned - the supplied arrays are read lazily and are not
     * copied, so writing into one is visible.
     */
    @Test
    public void testConcatPrimitiveArrays_varargsArrayIsCopiedButSuppliedArraysAreLive() {
        final int[] first = { 1, 2 };
        final int[] second = { 3 };

        final IntIterator live = Iterators.concat(first, second);
        first[0] = 99;
        assertEquals(Arrays.asList(99, 2, 3), drainInts(live), "the supplied arrays are not copied");

        final int[][] varargs = { { 1, 2 }, { 3 } };
        final IntIterator fromVarargs = Iterators.concat(varargs);
        varargs[0] = new int[] { 7, 7 };
        assertEquals(Arrays.asList(1, 2, 3), drainInts(fromVarargs), "the varargs array itself is copied");

        // The same split holds for the object overload, whose javadoc now says so too.
        final String[] words = { "a", "b" };
        final ObjIterator<String> objLive = Iterators.concat(words, new String[] { "z" });
        words[0] = "MUTATED";
        assertEquals(Arrays.asList("MUTATED", "b", "z"), drainToList(objLive));
    }

    @Test
    public void testConcatPrimitiveIterators() {
        IntIterator intIter1 = IntIterator.of(1, 2);
        IntIterator intIter2 = IntIterator.of(3, 4);
        IntIterator concatenated = Iterators.concat(intIter1, intIter2);
        assertEquals(1, concatenated.nextInt());
        assertEquals(2, concatenated.nextInt());
        assertEquals(3, concatenated.nextInt());
        assertEquals(4, concatenated.nextInt());
        assertFalse(concatenated.hasNext());

        IntIterator empty = IntIterator.empty();
        IntIterator nonEmpty = IntIterator.of(5, 6);
        concatenated = Iterators.concat(empty, nonEmpty);
        assertEquals(5, concatenated.nextInt());
        assertEquals(6, concatenated.nextInt());
        assertFalse(concatenated.hasNext());
    }

    @Test
    public void testConcatShortArrays() {
        ShortIterator iter = Iterators.concat(new short[] { 1, 2 }, new short[] { 3 });
        List<Short> result = new ArrayList<>();
        while (iter.hasNext()) {
            result.add(iter.nextShort());
        }
        assertEquals(Arrays.asList((short) 1, (short) 2, (short) 3), result);

        iter = Iterators.concat((short[][]) null);
        assertFalse(iter.hasNext());
    }

    @Test
    public void testConcatShortArrays_Empty() {
        ShortIterator result = Iterators.concat(new short[0], new short[0]);
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatShortIterators() {
        ShortIterator iter1 = ShortIterator.of((short) 1, (short) 2);
        ShortIterator iter2 = ShortIterator.of((short) 3);
        ShortIterator result = Iterators.concat(iter1, iter2);

        List<Short> list = new ArrayList<>();
        while (result.hasNext()) {
            list.add(result.nextShort());
        }
        assertEquals(Arrays.asList((short) 1, (short) 2, (short) 3), list);

        result = Iterators.concat((ShortIterator[]) null);
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatShortIterators_Empty() {
        ShortIterator result = Iterators.concat(ShortIterator.empty(), ShortIterator.empty());
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatTriIterator_AllEmptyIterators() {
        TriIterator<String, Integer, Double> empty1 = TriIterator.empty();
        TriIterator<String, Integer, Double> empty2 = TriIterator.empty();
        TriIterator<String, Integer, Double> empty3 = TriIterator.empty();

        TriIterator<String, Integer, Double> result = Iterators.concat(empty1, empty2, empty3);

        assertFalse(result.hasNext());
        assertThrows(NoSuchElementException.class, () -> result.next());
    }

    @Test
    public void testConcatTriIterator_EmptyArray() {
        TriIterator<String, Integer, Double> result = Iterators.concat(new TriIterator[0]);
        assertFalse(result.hasNext());
        assertThrows(NoSuchElementException.class, () -> result.next());
    }

    @Test
    public void testConcatTriIterator_ForEachRemaining() {
        List<Triple<String, Integer, Double>> triples1 = new ArrayList<>();
        triples1.add(Triple.of("a", 1, 1.1));
        triples1.add(Triple.of("b", 2, 2.2));

        List<Triple<String, Integer, Double>> triples2 = new ArrayList<>();
        triples2.add(Triple.of("c", 3, 3.3));

        TriIterator<String, Integer, Double> iter1 = createTriIterator(triples1);
        TriIterator<String, Integer, Double> iter2 = createTriIterator(triples2);
        TriIterator<String, Integer, Double> result = Iterators.concat(iter1, iter2);

        List<String> first = new ArrayList<>();
        List<Integer> second = new ArrayList<>();
        List<Double> third = new ArrayList<>();

        TriConsumer<String, Integer, Double> action = (a, b, c) -> {
            first.add(a);
            second.add(b);
            third.add(c);
        };

        result.forEachRemaining(action);

        assertEquals(3, first.size());
        assertEquals(List.of("a", "b", "c"), first);
        assertEquals(List.of(1, 2, 3), second);
        assertEquals(List.of(1.1, 2.2, 3.3), third);
    }

    @Test
    public void testConcatTriIterator_HasNextMultipleCalls() {
        List<Triple<String, Integer, Double>> triples = new ArrayList<>();
        triples.add(Triple.of("a", 1, 1.1));

        TriIterator<String, Integer, Double> iter = createTriIterator(triples);
        TriIterator<String, Integer, Double> result = Iterators.concat(iter);

        assertTrue(result.hasNext());
        assertTrue(result.hasNext());
        assertTrue(result.hasNext());

        assertEquals(Triple.of("a", 1, 1.1), result.next());
        assertFalse(result.hasNext());
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatTriIterator_Map() {
        List<Triple<String, Integer, Double>> triples1 = new ArrayList<>();
        triples1.add(Triple.of("a", 1, 1.1));
        triples1.add(Triple.of("b", 2, 2.2));

        List<Triple<String, Integer, Double>> triples2 = new ArrayList<>();
        triples2.add(Triple.of("c", 3, 3.3));

        TriIterator<String, Integer, Double> iter1 = createTriIterator(triples1);
        TriIterator<String, Integer, Double> iter2 = createTriIterator(triples2);
        TriIterator<String, Integer, Double> result = Iterators.concat(iter1, iter2);

        TriFunction<String, Integer, Double, String> mapper = (a, b, c) -> a + b + c;
        ObjIterator<String> mapped = result.map(mapper);

        assertTrue(mapped.hasNext());
        assertEquals("a11.1", mapped.next());
        assertEquals("b22.2", mapped.next());
        assertEquals("c33.3", mapped.next());
        assertFalse(mapped.hasNext());
    }

    @Test
    public void testConcatTriIterator_MapWithEmptyIterators() {
        List<Triple<String, Integer, Double>> triples = new ArrayList<>();
        triples.add(Triple.of("a", 1, 1.1));

        List<Triple<String, Integer, Double>> emptyTriples = new ArrayList<>();

        TriIterator<String, Integer, Double> iter1 = createTriIterator(triples);
        TriIterator<String, Integer, Double> emptyIter = createTriIterator(emptyTriples);
        TriIterator<String, Integer, Double> result = Iterators.concat(iter1, emptyIter);

        TriFunction<String, Integer, Double, String> mapper = (a, b, c) -> a + b + c;
        ObjIterator<String> mapped = result.map(mapper);

        assertTrue(mapped.hasNext());
        assertEquals("a11.1", mapped.next());
        assertFalse(mapped.hasNext());
        assertThrows(NoSuchElementException.class, () -> mapped.next());
    }

    @Test
    public void testConcatTriIterator_MultipleIterators() {
        List<Triple<String, Integer, Double>> triples1 = new ArrayList<>();
        triples1.add(Triple.of("a", 1, 1.1));
        triples1.add(Triple.of("b", 2, 2.2));

        List<Triple<String, Integer, Double>> triples2 = new ArrayList<>();
        triples2.add(Triple.of("c", 3, 3.3));
        triples2.add(Triple.of("d", 4, 4.4));

        TriIterator<String, Integer, Double> iter1 = createTriIterator(triples1);
        TriIterator<String, Integer, Double> iter2 = createTriIterator(triples2);
        TriIterator<String, Integer, Double> result = Iterators.concat(iter1, iter2);

        assertTrue(result.hasNext());
        assertEquals(Triple.of("a", 1, 1.1), result.next());
        assertEquals(Triple.of("b", 2, 2.2), result.next());
        assertEquals(Triple.of("c", 3, 3.3), result.next());
        assertEquals(Triple.of("d", 4, 4.4), result.next());
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatTriIterator_NextWithAction() {
        List<Triple<String, Integer, Double>> triples = new ArrayList<>();
        triples.add(Triple.of("a", 1, 1.1));
        triples.add(Triple.of("b", 2, 2.2));

        TriIterator<String, Integer, Double> iter = createTriIterator(triples);
        TriIterator<String, Integer, Double> result = Iterators.concat(iter);

        List<String> first = new ArrayList<>();
        List<Integer> second = new ArrayList<>();
        List<Double> third = new ArrayList<>();

        result.next((a, b, c) -> {
            first.add(a);
            second.add(b);
            third.add(c);
        });

        assertEquals(1, first.size());
        assertEquals("a", first.get(0));
        assertEquals(1, second.get(0));
        assertEquals(1.1, third.get(0));
    }

    @Test
    public void testConcatTriIterator_SingleIterator() {
        List<Triple<String, Integer, Double>> triples = new ArrayList<>();
        triples.add(Triple.of("a", 1, 1.1));
        triples.add(Triple.of("b", 2, 2.2));

        TriIterator<String, Integer, Double> iter1 = createTriIterator(triples);
        TriIterator<String, Integer, Double> result = Iterators.concat(iter1);

        assertTrue(result.hasNext());
        assertEquals(Triple.of("a", 1, 1.1), result.next());
        assertTrue(result.hasNext());
        assertEquals(Triple.of("b", 2, 2.2), result.next());
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatTriIterator_WithEmptyIterators() {
        List<Triple<String, Integer, Double>> triples1 = new ArrayList<>();
        triples1.add(Triple.of("a", 1, 1.1));

        List<Triple<String, Integer, Double>> emptyTriples = new ArrayList<>();

        List<Triple<String, Integer, Double>> triples2 = new ArrayList<>();
        triples2.add(Triple.of("b", 2, 2.2));

        TriIterator<String, Integer, Double> iter1 = createTriIterator(triples1);
        TriIterator<String, Integer, Double> emptyIter = createTriIterator(emptyTriples);
        TriIterator<String, Integer, Double> iter2 = createTriIterator(triples2);
        TriIterator<String, Integer, Double> result = Iterators.concat(iter1, emptyIter, iter2);

        assertTrue(result.hasNext());
        assertEquals(Triple.of("a", 1, 1.1), result.next());
        assertTrue(result.hasNext());
        assertEquals(Triple.of("b", 2, 2.2), result.next());
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatTriIterators() {
        TriIterator<String, Integer, Boolean> iter1 = createTriIterator(Arrays.asList(Triple.of("a", 1, true), Triple.of("b", 2, false)));
        TriIterator<String, Integer, Boolean> iter2 = createTriIterator(Arrays.asList(Triple.of("c", 3, true)));

        TriIterator<String, Integer, Boolean> result = Iterators.concat(iter1, iter2);
        List<Triple<String, Integer, Boolean>> list = new ArrayList<>();
        result.forEachRemaining((l, m, r) -> list.add(Triple.of(l, m, r)));

        assertEquals(3, list.size());
        assertEquals("a", list.get(0).left());

        result = Iterators.concat((TriIterator<String, Integer, Boolean>[]) null);
        assertFalse(result.hasNext());
    }

    // concatIterables

    @Test
    public void testConcatIterables_02() {
        List<Iterable<String>> iterables = Arrays.asList(Arrays.asList("a", "b"), Arrays.asList("c", "d"));

        ObjIterator<String> result = Iterators.concatIterables(iterables);

        assertEquals("a", result.next());
        assertEquals("b", result.next());
        assertEquals("c", result.next());
        assertEquals("d", result.next());
        assertFalse(result.hasNext());
    }

    @Test
    public void testConcatIterablesCollection() {
        Collection<Iterable<Integer>> collection = Arrays.asList(Arrays.asList(1, 2), Arrays.asList(3, 4));
        ObjIterator<Integer> iter = Iterators.concatIterables(collection);
        assertEquals(Arrays.asList(1, 2, 3, 4), iter.toList());

        iter = Iterators.concatIterables(null);
        assertFalse(iter.hasNext());
    }

    @Test
    public void testConcatIterablesCollection_EmptyCollection() {
        ObjIterator<String> iter = Iterators.concatIterables(Collections.<Iterable<String>> emptyList());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testConcatIterablesEdgeCases() {
        List<Iterable<String>> withNull = new ArrayList<>();
        withNull.add(Arrays.asList("a", "b"));
        withNull.add(null);
        withNull.add(Arrays.asList("c", "d"));

        ObjIterator<String> result = Iterators.concatIterables(withNull);
        List<String> collected = new ArrayList<>();
        while (result.hasNext()) {
            collected.add(result.next());
        }
        assertEquals(Arrays.asList("a", "b", "c", "d"), collected);
    }

}
