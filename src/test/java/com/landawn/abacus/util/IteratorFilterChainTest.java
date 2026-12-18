package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class IteratorFilterChainTest {
    private static final int DEPTH = 30_000;

    @Test
    void bufferedSizesDescribeOnlyTheCurrentlyDiscardablePrefix() {
        final Iterator<Integer> ordinary = List.of(1, 2).iterator();
        assertEquals(0, InternalUtil.bufferedSize(null));
        assertEquals(0, InternalUtil.bufferedSize(ordinary));
        assertEquals(1, ordinary.next());

        final Multiset<Integer> counts = new Multiset<>();
        counts.add(1, 8);
        final ObjIterator<Integer> wrapped = ImmutableCollection.wrap(counts).iterator();
        assertEquals(0, InternalUtil.bufferedSize(wrapped));
        assertTrue(wrapped.hasNext());
        assertEquals(8, InternalUtil.bufferedSize(wrapped));
        assertEquals(3, InternalUtil.skipBuffered(wrapped, 3));
        assertEquals(5, InternalUtil.bufferedSize(wrapped));
        assertEquals(5, InternalUtil.skipBuffered(wrapped, 100));
        assertEquals(0, InternalUtil.bufferedSize(wrapped));
        assertFalse(wrapped.hasNext());

        final ObjIterator<Integer> repeats = Iterators.repeatElements(List.of(1, 2), Long.MAX_VALUE);
        assertEquals(0, InternalUtil.bufferedSize(repeats));
        assertEquals(1, repeats.next());
        assertEquals(Long.MAX_VALUE - 1, InternalUtil.bufferedSize(repeats));
        assertEquals(Long.MAX_VALUE - 1, InternalUtil.skipBuffered(repeats, Long.MAX_VALUE));
        assertEquals(0, InternalUtil.bufferedSize(repeats));
        assertEquals(2, repeats.next());
        assertEquals(Long.MAX_VALUE - 1, InternalUtil.bufferedSize(repeats));
    }

    @Test
    void boundedNullFiltersChargeOnlyThePositionsBelowEachLimit() {
        final ObjIterator<Integer> source = ObjIterator.of(1, 2, 3, 4, 5);
        final ObjIterator<Integer> inner = source.skipNulls();
        final ObjIterator<Integer> bounded = inner.limit(2);
        final ObjIterator<Integer> outer = bounded.skipNulls();
        assertTrue(outer.hasNext()); // 1, already charged
        assertTrue(inner.hasNext()); // 2, still to be charged
        assertEquals(2, outer.skipBuffered(10));
        assertFalse(bounded.hasNext());
        assertEquals(3, source.next());

        final ObjListIterator<Integer> copies = ObjListIterator.of(Collections.nCopies(11, 9));
        assertEquals(6, ObjIterator.of(copies.limit(6)).skipBufferedNonNulls(20));
        assertEquals(6, copies.nextIndex());
        assertEquals(9, copies.previous());
        final ObjListIterator<Integer> nulls = ObjListIterator.of(Collections.nCopies(11, null));
        assertEquals(0, ObjIterator.of(nulls).skipBufferedNonNulls(20));
        assertEquals(0, nulls.nextIndex());
    }

    @Test
    void discardingBufferedValuesDoesNotOpenFactoriesOrSkipAcrossNulls() {
        final AtomicReference<ObjIterator<Integer>> bound = new AtomicReference<>();
        final List<String> events = new ArrayList<>();
        final ObjIterator<Integer> source = ObjIterator.defer(() -> {
            events.add("open");
            assertEquals(0, bound.get().skipBufferedNonNulls(20));
            return Iterators.repeat(9, 24);
        });
        bound.set(source.skip(2).limit(7));
        assertEquals(0, bound.get().skipBufferedNonNulls(20));
        assertTrue(events.isEmpty());
        assertTrue(bound.get().hasNext());
        assertEquals(7, bound.get().skipBufferedNonNulls(20));
        assertFalse(bound.get().hasNext());
        assertEquals(15, source.count());
        assertEquals(List.of("open"), events);

        final Multiset<Integer> counts = new Multiset<>(LinkedHashMap.class);
        counts.add(1, 3);
        counts.add(null, 4);
        counts.add(2, 5);
        final ObjIterator<Integer> data = ImmutableCollection.wrap(counts).iterator();
        final ObjIterator<Integer> filter = data.limit(8).skipNulls();
        assertTrue(filter.hasNext());
        assertEquals(1, data.next());
        assertEquals(1, data.next());
        assertNull(data.next());
        assertEquals(1, filter.skipBuffered(20)); // only the pending 1
        assertNull(data.next());
        assertTrue(filter.hasNext());
        assertEquals(5, filter.skipBuffered(20));
        assertFalse(filter.hasNext());
        assertFalse(data.hasNext());
    }

    @Test
    void discardingAMultisetRunPreservesTheNextFailFastCheck() {
        final Multiset<Integer> counts = new Multiset<>(LinkedHashMap.class);
        counts.add(1, 4);
        counts.add(2, 5);
        final ObjIterator<Integer> bounded = ImmutableCollection.wrap(counts).iterator().limit(7);
        assertTrue(bounded.hasNext());
        counts.add(3);
        assertEquals(4, bounded.skipBufferedNonNulls(7));
        assertThrows(ConcurrentModificationException.class, bounded::hasNext);
    }

    @Test
    void deeplyBoundedNullFiltersCanDiscardARunWithoutRecursion() {
        final ObjIterator<Integer> input = Iterators.repeat(5, Long.MAX_VALUE);
        ObjIterator<Integer> filtered = input;
        for (int i = 0; i < DEPTH; i++) {
            filtered = filtered.limit(Long.MAX_VALUE).skipNulls();
        }
        assertEquals(Long.MAX_VALUE, filtered.skipBufferedNonNulls(Long.MAX_VALUE));
        assertFalse(filtered.hasNext());
        assertFalse(input.hasNext());
    }

    @Test
    void chainedNullFiltersDiscardIndependentLookaheadsInOrder() {
        final ObjIterator<Integer> source = ObjIterator.of(1, 2, null, 3, 4);
        final ObjIterator<Integer> inner = source.skipNulls();
        final ObjIterator<Integer> middle = Iterators.skipNulls(inner);
        final ObjIterator<Integer> outer = ObjIterator.of(middle).skipNulls();

        assertTrue(outer.hasNext()); // 1
        assertTrue(middle.hasNext()); // 2
        assertTrue(inner.hasNext()); // 3
        assertEquals(0, outer.skipBuffered(0));
        assertEquals(2, outer.skipBuffered(2));
        assertEquals(3, outer.next());
        assertEquals(4, source.next());
        assertFalse(outer.hasNext());
    }

    @Test
    void deepNullFiltersKeepCompactRunsAndRetainedCursors() {
        final long width = Long.MAX_VALUE / 2;
        final ObjIterator<Integer> input = Iterators.repeatElements(Array.asList(null, 1, 2), width);
        ObjIterator<Integer> filtered = input;
        for (int i = 0; i < DEPTH; i++) {
            filtered = switch (i % 3) {
                case 0 -> filtered.skipNulls();
                case 1 -> Iterators.skipNulls(filtered);
                default -> ObjIterator.of(filtered);
            };
        }

        assertTrue(filtered.hasNext());
        assertEquals(1, input.next());
        assertEquals(width - 1, Iterators.advance(filtered, width - 1));
        assertEquals(2, filtered.next());
        assertEquals(width - 1, filtered.count());
        assertFalse(input.hasNext());
        assertEquals(Long.MAX_VALUE, Iterators.repeat("x", Long.MAX_VALUE).skipNulls().skipNulls().skipNulls().count());
    }

    @Test
    void deepFiltersStillChargeLimitsWhenReadingThroughTheOuterView() {
        final ObjIterator<Integer> source = Iterators.repeat(3, Long.MAX_VALUE);
        ObjIterator<Integer> filtered = source;
        for (int i = 0; i < DEPTH; i++) {
            filtered = ObjIterator.of(filtered.limit(6)).skipNulls();
        }
        assertEquals(3, filtered.next());
        assertEquals(5, filtered.count());
        assertFalse(filtered.hasNext());
        assertEquals(Long.MAX_VALUE - 6, source.count());

        final IntIterator numbers = IntIterator.of(0, 1, 2, 3, 4);
        final IntIterator first = numbers.limit(3);
        IntIterator selected = first;
        for (int i = 0; i < DEPTH; i++) {
            selected = selected.limit(3).filter(i == DEPTH / 2 ? value -> value != 0 : value -> true);
        }
        assertTrue(selected.hasNext());
        assertEquals(2, first.nextInt()); // an independent read after both 0 and 1 consumed quota
        assertEquals(1, selected.nextInt());
        assertFalse(selected.hasNext());
        assertEquals(3, numbers.nextInt());
    }

    @Test
    void deepTupleFiltersRetryAtTheCurrentLimitAfterFailure() {
        final Integer[] values = { 1, 2, 3, 4 };
        final RuntimeException failure = new RuntimeException("predicate");
        final BiIterator<Integer, Integer> source = BiIterator.zip(values, values);
        BiIterator<Integer, Integer> result = source;
        for (int i = 0; i < DEPTH; i++) {
            result = result.limit(3).filter(i == DEPTH / 2 ? (a, b) -> {
                if (a == 1) {
                    throw failure;
                }
                return true;
            } : (a, b) -> true);
        }
        assertSame(failure, assertThrows(RuntimeException.class, result::hasNext));
        assertEquals(Pair.of(2, 2), result.next());
        assertEquals(Pair.of(3, 3), result.next());
        assertFalse(result.hasNext());
        assertEquals(Pair.of(4, 4), source.next());
    }

    @Test
    void chainedObjectFiltersRetainBufferedNullsAndPollInOrder() {
        final ObjIterator<Integer> source = ObjIterator.of(1, null, 2, 3);
        final ObjIterator<Integer> first = source.filter(value -> value == null || value > 1);
        assertTrue(first.hasNext());
        ObjIterator<Integer> result = first;
        for (int i = 0; i < DEPTH; i++) {
            result = (i & 1) == 0 ? result.filter(value -> value == null || value != 2) : Iterators.filter(result, value -> true);
        }

        assertTrue(result.hasNext());
        assertTrue(result.hasNext());
        assertNull(result.next());
        assertEquals(3, result.next());
        assertFalse(result.hasNext());
        assertThrows(NoSuchElementException.class, result::next);
        assertFalse(first.hasNext());
    }

    @Test
    void chainedPrimitiveFiltersLetEarlierViewsAdvanceIndependently() {
        final IntIterator source = IntIterator.of(1, 2, 3, 4, 5);
        final IntIterator odds = source.filter(i -> (i & 1) != 0);
        IntIterator result = odds;
        for (int i = 0; i < DEPTH; i++) {
            result = result.filter(value -> true);
        }
        assertTrue(result.hasNext());
        assertEquals(3, odds.nextInt());
        assertEquals(1, result.nextInt());
        assertEquals(5, result.nextInt());
        assertFalse(result.hasNext());
    }

    @Test
    void deepBiFilterRecoversFromAnExceptionInTheMiddle() {
        final Integer[] values = { 10, 20, 30 };
        final RuntimeException failure = new RuntimeException("predicate");
        BiIterator<Integer, Integer> result = BiIterator.zip(values, values);
        for (int i = 0; i < DEPTH; i++) {
            result = i == DEPTH / 2 ? result.filter((a, b) -> {
                if (a == 10) {
                    throw failure;
                }
                return a == 30;
            }) : result.filter((a, b) -> true);
        }

        assertSame(failure, assertThrows(RuntimeException.class, result::hasNext));
        assertEquals(Pair.of(30, 30), result.next());
        assertFalse(result.hasNext());
    }

    @Test
    void deepTriFilterCanUseMappedOrCheckedReads() throws Exception {
        final Integer[] values = { 1, 2, 3 };
        TriIterator<Integer, Integer, Integer> result = TriIterator.zip(values, values, values);
        for (int i = 0; i < DEPTH; i++) {
            result = result.filter((x, y, z) -> z != 1);
        }

        final List<Integer> seen = new ArrayList<>();
        result.next((x, y, z) -> seen.add(x + y + z));
        final ObjIterator<Integer> mapped = result.map((x, y, z) -> x * y * z);
        mapped.forEachRemaining(seen::add);
        assertEquals(List.of(6, 27), seen);
        assertFalse(result.hasNext());
    }

    @Test
    void selectingAnotherViewOfAnActiveFilterCannotTearDownTheOuterRead() {
        final AtomicReference<ObjIterator<Integer>> tail = new AtomicReference<>();
        final AtomicReference<ObjIterator<Integer>> sibling = new AtomicReference<>();
        final List<Integer> trace = new ArrayList<>();
        final ObjIterator<Integer> shared = ObjIterator.of(1, 2, 3).filter(value -> {
            trace.add(value);
            assertThrows(IllegalStateException.class, tail.get()::next);
            assertThrows(IllegalStateException.class, sibling.get()::hasNext);
            return true;
        });
        sibling.set(shared.filter(value -> true));
        tail.set(shared.filter(value -> true).filter(value -> true));

        assertEquals(1, tail.get().next());
        assertEquals(2, sibling.get().next());
        assertEquals(3, tail.get().next());
        assertEquals(List.of(1, 2, 3), trace);
    }

    @Test
    void refillableFiltersAndLatchedFiltersKeepTheirOwnExhaustionPolicy() {
        final List<Integer> values = new ArrayList<>();
        final Iterator<Integer> source = new Iterator<>() {
            private int cursor;

            @Override
            public boolean hasNext() {
                return cursor < values.size();
            }

            @Override
            public Integer next() {
                return values.get(cursor++);
            }
        };

        final ObjIterator<Integer> distinct = Iterators.distinct(Iterators.filter(source, value -> true));
        final ObjIterator<Integer> latched = distinct.filter(value -> true);
        values.add(1);
        assertEquals(1, latched.next());
        assertFalse(latched.hasNext());
        values.addAll(List.of(1, 2));
        assertFalse(latched.hasNext());
        assertEquals(2, distinct.next());
        assertFalse(distinct.hasNext());
    }

    @Test
    void anActiveDeepViewRejectsSiblingReadsAndClearsOnlyItsOwnStack() {
        final AtomicReference<ObjIterator<Integer>> outer = new AtomicReference<>();
        final AtomicReference<ObjIterator<Integer>> other = new AtomicReference<>();
        final List<Integer> seen = new ArrayList<>();
        final ObjIterator<Integer> first = chain(ObjIterator.of(1, 2, 3, 4), 129);
        final ObjIterator<Integer> shared = first.filter(x -> {
            seen.add(x);
            assertThrows(IllegalStateException.class, outer.get()::hasNext);
            assertThrows(IllegalStateException.class, other.get()::next);
            return true;
        });
        outer.set(chain(shared, 95));
        other.set(chain(shared, 95));

        assertEquals(1, outer.get().next());
        assertEquals(2, other.get().next());
        assertEquals(3, outer.get().next());
        assertEquals(4, other.get().next());
        assertFalse(outer.get().hasNext());
        assertFalse(other.get().hasNext());
        assertEquals(List.of(1, 2, 3, 4), seen);
    }

    @Test
    void latePredicateCanPrefetchAnEarlierViewWhenRejectingOrThrowing() {
        final ObjIterator<Integer> first = chain(ObjIterator.of(1, 2, 3, 4, 5), 100);
        final RuntimeException failure = new RuntimeException("predicate");
        final ObjIterator<Integer> result = chain(first.filter(x -> {
            if (x == 1 || x == 3) {
                assertTrue(first.hasNext());
                if (x == 3) {
                    throw failure;
                }
                return false;
            }
            return true;
        }), 100);

        assertEquals(2, result.next());
        assertSame(failure, assertThrows(RuntimeException.class, result::next));
        assertEquals(4, result.next());
        assertEquals(5, first.next());
        assertFalse(result.hasNext());
    }

    @Test
    void deepResumableFilterDoesNotLatchTemporaryExhaustion() {
        final List<Integer> values = new ArrayList<>(List.of(1, 2));
        final Iterator<Integer> input = new Iterator<>() {
            private int position;

            @Override
            public boolean hasNext() {
                return position < values.size();
            }

            @Override
            public Integer next() {
                return values.get(position++);
            }
        };

        ObjIterator<Integer> result = Iterators.distinct(input);
        for (int i = 0; i < 200; i++) {
            result = Iterators.filter(result, x -> true);
        }
        assertEquals(List.of(1, 2), result.toList());
        values.addAll(List.of(2, 3));
        assertEquals(List.of(3), result.toList());
        assertFalse(result.hasNext());
    }

    @Test
    void deepPrimitivePipelinesPreserveValuesThroughRejectionAndExhaustion() {
        BooleanIterator booleans = BooleanIterator.of(false, true, false);
        ByteIterator bytes = ByteIterator.of(Byte.MIN_VALUE, (byte) 0, Byte.MAX_VALUE);
        CharIterator chars = CharIterator.of(Character.MIN_VALUE, 'a', Character.MAX_VALUE);
        ShortIterator shorts = ShortIterator.of(Short.MIN_VALUE, (short) 0, Short.MAX_VALUE);
        LongIterator longs = LongIterator.of(Long.MIN_VALUE, 0L, Long.MAX_VALUE);
        FloatIterator floats = FloatIterator.of(-0f, +0f, Float.POSITIVE_INFINITY, Float.NaN);
        DoubleIterator doubles = DoubleIterator.of(-0d, +0d, Double.NEGATIVE_INFINITY, Double.NaN);
        for (int i = 0; i < DEPTH; i++) {
            booleans = booleans.filter(value -> !value);
            bytes = bytes.filter(value -> value != 0);
            chars = chars.filter(value -> value != 'a');
            shorts = shorts.filter(value -> value != 0);
            longs = longs.filter(value -> value != 0);
            floats = floats.filter(value -> !Float.isInfinite(value));
            doubles = doubles.filter(value -> !Double.isInfinite(value));
        }

        assertArrayEquals(new boolean[] { false, false }, booleans.toArray());
        assertArrayEquals(new byte[] { Byte.MIN_VALUE, Byte.MAX_VALUE }, bytes.toArray());
        assertArrayEquals(new char[] { Character.MIN_VALUE, Character.MAX_VALUE }, chars.toArray());
        assertArrayEquals(new short[] { Short.MIN_VALUE, Short.MAX_VALUE }, shorts.toArray());
        assertArrayEquals(new long[] { Long.MIN_VALUE, Long.MAX_VALUE }, longs.toArray());
        assertArrayEquals(new float[] { -0f, +0f, Float.NaN }, floats.toArray());
        assertArrayEquals(new double[] { -0d, +0d, Double.NaN }, doubles.toArray());
        assertThrows(NoSuchElementException.class, booleans::nextBoolean);
        assertThrows(NoSuchElementException.class, bytes::nextByte);
        assertThrows(NoSuchElementException.class, chars::nextChar);
        assertThrows(NoSuchElementException.class, shorts::nextShort);
        assertThrows(NoSuchElementException.class, longs::nextLong);
        assertThrows(NoSuchElementException.class, floats::nextFloat);
        assertThrows(NoSuchElementException.class, doubles::nextDouble);
    }

    @Test
    void deepFiltersReleaseAllPendingStagesIfPollingOrReadingFails() {
        final RuntimeException poll = new RuntimeException("hasNext");
        final RuntimeException read = new RuntimeException("next");
        final ObjIterator<Integer> input = new ObjIterator<>() {
            private int probes;
            private int reads;

            @Override
            public boolean hasNext() {
                if (++probes == 1) {
                    throw poll;
                }
                return reads < 3;
            }

            @Override
            public Integer next() {
                if (++reads == 1) {
                    throw read;
                }
                return reads;
            }
        };

        final ObjIterator<Integer> middle = chain(input, 200);
        final ObjIterator<Integer> result = chain(middle, 200);
        assertSame(poll, assertThrows(RuntimeException.class, result::hasNext));
        assertSame(read, assertThrows(RuntimeException.class, result::next));
        assertTrue(middle.hasNext());
        assertEquals(2, result.next());
        assertEquals(3, result.next());
        assertFalse(middle.hasNext());
        assertFalse(result.hasNext());
    }

    private static ObjIterator<Integer> chain(ObjIterator<Integer> input, final int depth) {
        for (int i = 0; i < depth; i++) {
            input = (i & 1) == 0 ? input.filter(value -> true) : Iterators.filter(input, value -> true);
        }
        return input;
    }
}
