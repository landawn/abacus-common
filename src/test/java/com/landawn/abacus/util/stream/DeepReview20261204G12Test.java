package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Duration;
import com.landawn.abacus.util.ObjIterator;

/**
 * Deep review 2026-12-04, group G12: AbstractStream lines 1-5443.
 */
@SuppressWarnings({ "deprecation", "unchecked" })
public class DeepReview20261204G12Test extends TestBase {

    /** A source that reports its end once, at position {@code endAt}, and then delivers the rest up to {@code total}. */
    private static Iterator<Integer> endReportedOnceAt(final int endAt, final int total, final AtomicInteger hasNextCallsAfterEnd) {
        return new Iterator<>() {
            private int pos = 0;
            private boolean reported = false;

            @Override
            public boolean hasNext() {
                if (pos == endAt && !reported) {
                    reported = true;
                    return false;
                }

                if (reported) {
                    hasNextCallsAfterEnd.incrementAndGet();
                }

                return pos < total;
            }

            @Override
            public Integer next() {
                if (pos >= total) {
                    throw new NoSuchElementException();
                }

                return pos++;
            }
        };
    }

    /**
     * An endless source that closes {@code holder[0]} on its 10th read and fails on its 200,001st, so that a stage that
     * reads on after the close fails fast instead of running for a long time.
     */
    private static Iterator<Integer> closingEndlessSource(final Stream<?>[] holder, final AtomicLong reads) {
        return new Iterator<>() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public Integer next() {
                final long r = reads.incrementAndGet();

                if (r == 10) {
                    holder[0].close();
                }

                if (r > 200_000) {
                    throw new IllegalStateException("read on after close: " + r);
                }

                return (int) r;
            }
        };
    }

    // ---- skipRange: the walk over the range latches the end of the source and stops after close (as skip(n)) ----

    @Test
    public void testSkipRangeEndsWhereTheSourceEndsInsideTheRange() {
        final AtomicInteger callsAfterEnd = new AtomicInteger();

        // The source reports its end at 3 (inside the range [1, 10)): the stream ends there, the source is not asked again.
        assertEquals(Arrays.asList(0), Stream.of(endReportedOnceAt(3, 8, callsAfterEnd)).skipRange(1, 10).toList());
        assertEquals(0, callsAfterEnd.get());
    }

    @Test
    public void testSkipRangeIteratorStaysEndedAfterAnEndInsideTheRange() {
        final AtomicInteger callsAfterEnd = new AtomicInteger();
        final ObjIterator<Integer> iter = Stream.of(endReportedOnceAt(2, 8, callsAfterEnd)).skipRange(0, 5).iterator();

        assertFalse(iter.hasNext());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(0, ((ObjIteratorEx<Integer>) iter).count());
        assertEquals(0, callsAfterEnd.get());
    }

    @Test
    public void testSkipRangeWalkStopsAfterClose() {
        final Stream<?>[] holder = new Stream[1];
        final AtomicLong reads = new AtomicLong();
        final Stream<Integer> s = Stream.of(closingEndlessSource(holder, reads)).skipRange(0, Integer.MAX_VALUE);
        holder[0] = s;

        final ObjIterator<Integer> iter = s.iterator();

        assertFalse(iter.hasNext());
        assertTrue(reads.get() <= 10 + 1024, "reads: " + reads.get());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
    }

    @Test
    public void testSkipRangeWalkStopsAfterCloseBehindAMapStage() {
        final Stream<?>[] holder = new Stream[1];
        final AtomicLong reads = new AtomicLong();
        final Stream<Integer> s = Stream.of(closingEndlessSource(holder, reads)).map(x -> x * 2).skipRange(5, Integer.MAX_VALUE);
        holder[0] = s;

        final ObjIterator<Integer> iter = s.iterator();
        final List<Integer> taken = new ArrayList<>();

        while (iter.hasNext()) {
            taken.add(iter.next());
        }

        assertEquals(Arrays.asList(2, 4, 6, 8, 10), taken);
        assertTrue(reads.get() <= 10 + 1024, "reads: " + reads.get());
    }

    @Test
    public void testSkipRangeResultsUnchanged() {
        final List<Integer> list = Arrays.asList(0, 1, 2, 3, 4, 5, 6);

        assertEquals(Arrays.asList(0, 1, 5, 6), Stream.of(list.iterator()).skipRange(2, 5).toList());
        assertEquals(Arrays.asList(0, 1, 5, 6), Stream.of(list).skipRange(2, 5).toList());
        assertEquals(Arrays.asList(0, 1, 5, 6), Stream.of(list.toArray(new Integer[0])).skipRange(2, 5).toList());
        assertEquals(Arrays.asList(0, 1, 5, 6), Stream.of(list.iterator()).map(x -> x).skipRange(2, 5).toList());
        assertEquals(4, Stream.of(list.iterator()).map(x -> x).skipRange(2, 5).count());
        assertEquals(4, Stream.of(list).skipRange(2, 5).count());
        assertEquals(Arrays.asList(5, 6), Stream.of(list.iterator()).map(x -> x).skipRange(0, 5).toList());
        assertEquals(Arrays.asList(0, 1), Stream.of(list.iterator()).map(x -> x).skipRange(2, 100).toList());
        assertEquals(0, Stream.of(list.iterator()).map(x -> x).skipRange(0, 100).count());
        assertEquals(Arrays.asList(6), Stream.of(list.iterator()).map(x -> x).skipRange(2, 5).skip(3).toList());
        assertEquals(Arrays.asList(0, 6), Stream.of(list.iterator()).map(x -> x).skipRange(2, 5).step(3).toList());
        assertEquals(Arrays.asList(1, 6), Stream.of(list.iterator()).map(x -> x).skipRange(2, 5).skip(1).step(2).toList());

        // a range that ends exactly where the source ends: nothing left, not an early end
        assertEquals(Arrays.asList(0, 1), Stream.of(list.iterator()).map(x -> x).skipRange(2, 7).toList());
        assertEquals(Arrays.asList(0, 1), Stream.of(list.iterator()).map(x -> x).skipRange(2, 8).toList());
    }

    @Test
    public void testSkipRangeRetryAfterASourceFailureInsideTheRange() {
        final AtomicInteger reads = new AtomicInteger();
        final Iterator<Integer> source = new Iterator<>() {
            private int pos = 0;

            @Override
            public boolean hasNext() {
                return pos < 8;
            }

            @Override
            public Integer next() {
                if (reads.incrementAndGet() == 4) {
                    throw new IllegalStateException("transient");
                }

                return pos++;
            }
        };

        final ObjIterator<Integer> iter = Stream.of(source).skipRange(1, 5).iterator();

        assertEquals(0, iter.next());
        assertThrows(IllegalStateException.class, iter::hasNext);

        final List<Integer> rest = new ArrayList<>();

        while (iter.hasNext()) {
            rest.add(iter.next());
        }

        assertEquals(Arrays.asList(5, 6, 7), rest);
    }

    // ---- debounce (stop-after-close left OPEN, see the report): results pinned ----

    @Test
    public void testDebounceResults() {
        assertEquals(Arrays.asList(3), Stream.of(1, 2, 3).debounce(Duration.ofHours(1)).toList());
        assertEquals(Arrays.asList(3), Stream.of(Arrays.asList(1, 2, 3).iterator()).debounce(Duration.ofHours(1)).toList());
        assertEquals(0, Stream.<Integer> empty().debounce(Duration.ofHours(1)).count());

        final List<Integer> many = new ArrayList<>();

        for (int i = 0; i < 5000; i++) {
            many.add(i);
        }

        assertEquals(Arrays.asList(4999), Stream.of(many.iterator()).debounce(Duration.ofHours(1)).toList());
        assertEquals(Arrays.asList(4999), Stream.of(many).parallel(2).debounce(Duration.ofHours(1)).toList());
    }
}
