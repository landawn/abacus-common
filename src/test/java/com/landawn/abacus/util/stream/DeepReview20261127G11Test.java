package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.u.Optional;
import com.landawn.abacus.util.u.OptionalDouble;
import com.landawn.abacus.util.u.OptionalInt;
import com.landawn.abacus.util.u.OptionalLong;

/**
 * Deep review 2026-11-27 G11: {@code AbstractStream} lines 1-4505.
 */
public class DeepReview20261127G11Test extends TestBase {

    /**
     * An iterator over {@code 0..size-1} that opts in to failure-atomic bulk advance and counts how it is consumed.
     * {@code failuresBeforeAdvance} makes the first advance calls throw without moving.
     */
    static final class CountingAtomicIterator extends ObjIteratorEx<Integer> {
        private final int size;
        private int cursor = 0;
        int nextCalls = 0;
        int advanceCalls = 0;
        int failuresBeforeAdvance = 0;

        CountingAtomicIterator(final int size) {
            this.size = size;
        }

        @Override
        public boolean hasNext() {
            return cursor < size;
        }

        @Override
        public Integer next() {
            if (cursor >= size) {
                throw new NoSuchElementException();
            }

            nextCalls++;
            return cursor++;
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            return true;
        }

        @Override
        public void advance(final long n) {
            advanceCalls++;

            if (failuresBeforeAdvance > 0) {
                failuresBeforeAdvance--;
                throw new IllegalStateException("advance failure");
            }

            if (n > 0) {
                cursor = (int) Math.min(size, cursor + n);
            }
        }
    }

    // skipRange skips the range of a failure-atomic source with one bulk advance instead of reading every skipped element.
    @Test
    public void testSkipRangeUsesBulkAdvanceOnFailureAtomicSource() {
        final CountingAtomicIterator iter = new CountingAtomicIterator(1_000_005);

        assertEquals(Arrays.asList(0, 1_000_001, 1_000_002, 1_000_003, 1_000_004), Stream.of(iter).skipRange(1, 1_000_001).toList());
        assertEquals(1, iter.advanceCalls);
        assertEquals(5, iter.nextCalls); // base: 1,000,005 (every skipped element was read)
    }

    // The documented retry contract still holds on the bulk path: a failed (atomic) advance consumes nothing, so a retry
    // skips the whole range.
    @Test
    public void testSkipRangeRetryAfterFailedBulkAdvanceSkipsWholeRange() {
        final CountingAtomicIterator iter = new CountingAtomicIterator(10);
        iter.failuresBeforeAdvance = 1;

        try (Stream<Integer> s = Stream.of(iter).skipRange(2, 5)) {
            final ObjIteratorEx<Integer> it = s.iteratorEx();

            assertEquals(0, it.next());
            assertEquals(1, it.next());
            assertThrows(IllegalStateException.class, it::hasNext);

            final List<Integer> rest = new ArrayList<>();
            it.forEachRemaining(rest::add);

            assertEquals(Arrays.asList(5, 6, 7, 8, 9), rest);
        }
    }

    // Results of skipRange on array-backed (atomic), iterator-backed (element by element) and mapped (non-atomic) sources.
    @Test
    public void testSkipRangeResults() {
        final List<Integer> expected = Arrays.asList(0, 1, 5, 6);

        assertEquals(expected, Stream.of(0, 1, 2, 3, 4, 5, 6).skipRange(2, 5).toList());
        assertEquals(expected, Stream.of(Arrays.asList(0, 1, 2, 3, 4, 5, 6).iterator()).skipRange(2, 5).toList());
        assertEquals(expected, Stream.of(0, 1, 2, 3, 4, 5, 6).map(Function.identity()).skipRange(2, 5).toList());
        assertEquals(Arrays.asList(3, 4, 5, 6), Stream.of(0, 1, 2, 3, 4, 5, 6).skipRange(0, 3).toList());
        assertEquals(Arrays.asList(0, 1), Stream.of(0, 1, 2, 3, 4, 5, 6).skipRange(2, 100).toList());
        assertEquals(Arrays.asList(0, 1, 2), Stream.of(0, 1, 2).skipRange(5, 7).toList());
        assertEquals(Arrays.asList(0, 1, 2), Stream.of(0, 1, 2).skipRange(1, 1).toList());
        assertEquals(Arrays.asList(1, 5, 6), Stream.of(0, 1, 2, 3, 4, 5, 6).skip(1).skipRange(1, 4).toList());
        assertEquals(4, Stream.of(0, 1, 2, 3, 4, 5, 6).skipRange(2, 5).count());
        assertEquals(Arrays.asList(0, 1, 5, 6), Stream.of(0, 1, 2, 3, 4, 5, 6).parallel(2).skipRange(2, 5).sequential().toList());
        assertTrue(((StreamBase<?, ?, ?, ?, ?, ?, ?, ?>) Stream.of(1, 2, 3, 4).sorted().skipRange(1, 2)).isSorted());
    }

    private static Optional<String> evenToString(final Integer i) {
        return i % 2 == 0 ? Optional.of("v" + i) : Optional.empty();
    }

    // The fused sequential mapPartial* stages give the same results as before on array- and iterator-backed sources.
    @Test
    public void testMapPartialFamilyResults() {
        final Integer[] a = { 1, 2, 3, 4, 5, 6 };

        for (final boolean arrayBacked : new boolean[] { true, false }) {
            final java.util.function.Supplier<Stream<Integer>> src = () -> arrayBacked ? Stream.of(a) : Stream.of(Arrays.asList(a).iterator());

            assertEquals(Arrays.asList("v2", "v4", "v6"), src.get().mapPartial(DeepReview20261127G11Test::evenToString).toList());
            assertArrayEquals(new int[] { 20, 40, 60 }, src.get().mapPartialToInt(i -> i % 2 == 0 ? OptionalInt.of(i * 10) : OptionalInt.empty()).toArray());
            assertArrayEquals(new long[] { 1L, 3L, 5L }, src.get().mapPartialToLong(i -> i % 2 == 1 ? OptionalLong.of(i) : OptionalLong.empty()).toArray());
            assertArrayEquals(new double[] { 1.5, 3.5 },
                    src.get().mapPartialToDouble(i -> i < 4 && i % 2 == 1 ? OptionalDouble.of(i + 0.5) : OptionalDouble.empty()).toArray(), 0.0);
            assertEquals(Arrays.asList("j2", "j4", "j6"),
                    src.get().mapPartialJdk(i -> i % 2 == 0 ? java.util.Optional.of("j" + i) : java.util.Optional.<String> empty()).toList());
            assertArrayEquals(new int[] { 2, 4, 6 },
                    src.get().mapPartialToIntJdk(i -> i % 2 == 0 ? java.util.OptionalInt.of(i) : java.util.OptionalInt.empty()).toArray());
            assertArrayEquals(new long[] { 6L },
                    src.get().mapPartialToLongJdk(i -> i == 6 ? java.util.OptionalLong.of(i) : java.util.OptionalLong.empty()).toArray());
            assertArrayEquals(new double[] {}, src.get().mapPartialToDoubleJdk(i -> java.util.OptionalDouble.empty()).toArray(), 0.0);

            // Parallel path (unchanged) still gives the same elements.
            assertEquals(Arrays.asList("v2", "v4", "v6"), src.get().parallel(2).mapPartial(DeepReview20261127G11Test::evenToString).sorted().toList());
        }

        assertEquals(0, Stream.<Integer> empty().mapPartial(DeepReview20261127G11Test::evenToString).count());
        assertEquals(3, Stream.of(a).mapPartial(DeepReview20261127G11Test::evenToString).count());
        assertEquals(Arrays.asList("v4", "v6"), Stream.of(a).mapPartial(DeepReview20261127G11Test::evenToString).skip(1).toList());
    }

    // A null optional from the mapper still fails with the named NullPointerException, on the element that produced it.
    @Test
    public void testMapPartialFamilyNullOptional() {
        final NullPointerException e1 = assertThrows(NullPointerException.class,
                () -> Stream.of(1, 2).mapPartial(i -> i == 2 ? null : Optional.of(i)).toList());
        assertEquals("mapper returned a null Optional; return Optional.empty() for no result", e1.getMessage());

        final NullPointerException e2 = assertThrows(NullPointerException.class, () -> Stream.of(1).mapPartialToInt(i -> null).toArray());
        assertEquals("mapper returned a null OptionalInt; return OptionalInt.empty() for no result", e2.getMessage());

        final NullPointerException e3 = assertThrows(NullPointerException.class,
                () -> Stream.of(Arrays.asList(1).iterator()).mapPartialToLongJdk(i -> null).toArray());
        assertEquals("mapper returned a null java.util.OptionalLong; return java.util.OptionalLong.empty() for no result", e3.getMessage());

        assertThrows(NullPointerException.class, () -> Stream.of(1).mapPartialToDouble(i -> null).toArray());
        assertThrows(NullPointerException.class, () -> Stream.of(1).mapPartialToDoubleJdk(i -> null).toArray());
        assertThrows(NullPointerException.class, () -> Stream.of(1).mapPartialJdk(i -> null).toList());
        assertThrows(NullPointerException.class, () -> Stream.of(1).mapPartialToLong(i -> null).toArray());
        assertThrows(NullPointerException.class, () -> Stream.of(1).mapPartialToIntJdk(i -> null).toArray());
    }

    // The fused stage stays lazy, reads only what it needs, and closing the result closes the source.
    @Test
    public void testMapPartialLazinessAndClose() {
        final AtomicInteger mapped = new AtomicInteger();
        final AtomicInteger closed = new AtomicInteger();

        final Stream<String> s = Stream.of(1, 2, 3, 4, 5, 6).onClose(closed::incrementAndGet).mapPartial(i -> {
            mapped.incrementAndGet();
            return evenToString(i);
        });

        assertEquals(0, mapped.get());
        assertEquals("v2", s.first().orElseThrow());
        assertEquals(2, mapped.get());
        assertEquals(1, closed.get());

        final IntStream is = Stream.of(1, 2, 3).onClose(closed::incrementAndGet).mapPartialToInt(i -> OptionalInt.of(i));
        is.close();
        assertEquals(2, closed.get());
        assertFalse(Stream.of(1, 2, 3).mapPartialToInt(i -> OptionalInt.of(i)).isParallel());
    }

    // rotated(distance != 0) returns an unsorted stream (the removed "distance == 0" conditions were dead code).
    @Test
    public void testRotatedResults() {
        assertEquals(Arrays.asList(4, 5, 1, 2, 3), Stream.of(1, 2, 3, 4, 5).sorted().rotated(2).toList());
        assertEquals(Arrays.asList(3, 4, 5, 1, 2), Stream.of(Arrays.asList(1, 2, 3, 4, 5).iterator()).rotated(-2).toList());
        assertFalse(((StreamBase<?, ?, ?, ?, ?, ?, ?, ?>) Stream.of(1, 2, 3).sorted().rotated(1)).isSorted());

        final Stream<Integer> s = Stream.of(1, 2, 3);
        assertSame(s, s.rotated(0));
        s.close();
    }

    @Tag("slow-test")
    @Test
    public void testMapPartialAndSkipRangeTiming() {
        final Integer[] a = new Integer[1_000_000];

        for (int i = 0; i < a.length; i++) {
            a[i] = i;
        }

        final List<Integer> list = Arrays.asList(a);
        long best = Long.MAX_VALUE;
        long sum = 0;

        for (int round = 0; round < 15; round++) {
            final long start = System.nanoTime();
            sum += Stream.of(list.iterator()).mapPartialToInt(i -> (i & 1) == 0 ? OptionalInt.of(i) : OptionalInt.empty()).count();
            sum += Stream.of(a).mapPartial(i -> (i & 1) == 0 ? Optional.of(i) : Optional.<Integer> empty()).count();
            best = Math.min(best, System.nanoTime() - start);
        }

        System.out.println("TIMING mapPartial best ms = " + best / 1_000_000.0 + " (" + sum + ")");

        best = Long.MAX_VALUE;

        for (int round = 0; round < 15; round++) {
            final long start = System.nanoTime();
            sum += Stream.of(a).skipRange(0, a.length - 1).count();
            best = Math.min(best, System.nanoTime() - start);
        }

        System.out.println("TIMING skipRange best ms = " + best / 1_000_000.0 + " (" + sum + ")");
    }
}
