package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Round 21 of the deep review 2026-11-30: a window of {@code sliding(..)} or a chunk of {@code split(int, ..)} cut short
 * by the end of the source is the last one - the end is latched, as an end inside a gap is since round 14 (H5), so the
 * source is not asked again. Before, {@code hasNext()} asked it once more, so a source that reports its end once and
 * then delivers more went on after the short window or chunk.
 */
public class DeepReview20261130ShortWindowEndTest extends TestBase {

    /** 0 .. size - 1, but {@code hasNext()} reports the end once at {@code endAt}. */
    static Iterator<Integer> reportsEndOnceAt(final int size, final int endAt) {
        return new Iterator<>() {
            int c = 0;
            boolean reported = false;

            @Override
            public boolean hasNext() {
                if (c == endAt && !reported) {
                    reported = true;
                    return false;
                }

                return c < size;
            }

            @Override
            public Integer next() {
                if (c >= size) {
                    throw new NoSuchElementException();
                }

                return c++;
            }
        };
    }

    /** 0 .. size - 1, counting the hasNext() calls made after it first reported its end. */
    static Iterator<Integer> counting(final int size, final AtomicInteger callsAfterEnd) {
        return new Iterator<>() {
            int c = 0;
            boolean ended = false;

            @Override
            public boolean hasNext() {
                if (ended) {
                    callsAfterEnd.incrementAndGet();
                }

                if (c >= size) {
                    ended = true;
                }

                return c < size;
            }

            @Override
            public Integer next() {
                if (c >= size) {
                    throw new NoSuchElementException();
                }

                return c++;
            }
        };
    }

    @Test
    public void testShortWindowOrChunkEndsTheStream() {
        final List<List<Integer>> expected = List.of(List.of(0, 1, 2), List.of(3));

        assertEquals(expected, Stream.of(reportsEndOnceAt(10, 4)).sliding(3, 3).toList()); // r174: [4, 5, 6], [7, 8, 9] too
        assertEquals(expected, Stream.of(reportsEndOnceAt(10, 4)).sliding(3, 3, Collectors.toList()).toList());
        assertEquals(expected, Stream.of(reportsEndOnceAt(10, 4)).split(3).toList());
        assertEquals(expected, Stream.of(reportsEndOnceAt(10, 4)).split(3, Collectors.toList()).toList());
        assertEquals(List.of(List.of(0, 1, 2, 3), List.of(2, 3, 4)), Stream.of(reportsEndOnceAt(10, 5)).sliding(4, 2).toList());
        assertEquals(List.of(List.of(0, 1), List.of(4)), Stream.of(reportsEndOnceAt(10, 5)).sliding(2, 4).toList());

        assertEquals(2, Stream.of(reportsEndOnceAt(10, 4)).split(3).count());
        assertEquals(2, Stream.of(reportsEndOnceAt(10, 4)).sliding(3, 3).count());
    }

    @Test
    public void testIteratorAfterTheShortWindowReportsTheEnd() {
        final Iterator<List<Integer>> it = Stream.of(reportsEndOnceAt(10, 4)).sliding(3, 3).iterator();
        assertEquals(List.of(0, 1, 2), it.next());
        assertEquals(List.of(3), it.next());
        assertFalse(it.hasNext());
        assertFalse(it.hasNext());

        final Iterator<List<Integer>> chunks = Stream.of(reportsEndOnceAt(10, 4)).split(3).iterator();
        chunks.next();
        assertEquals(List.of(3), chunks.next());
        assertFalse(chunks.hasNext());
    }

    // An ordinary source: the same windows and chunks; the source is no longer asked again after a short last one.
    @Test
    public void testOrdinarySourcesUnchanged() {
        for (final int size : new int[] { 0, 1, 2, 3, 4, 7, 8, 9, 10, 25 }) {
            for (final int window : new int[] { 1, 2, 3, 4, 5 }) {
                for (final int increment : new int[] { 1, 2, 3, 4, 6 }) {
                    final List<List<Integer>> expected = expectedSliding(size, window, increment);
                    assertEquals(expected, Stream.of(range(size).iterator()).sliding(window, increment).toList(), size + "/" + window + "/" + increment);
                    assertEquals(expected, Stream.of(range(size).iterator()).sliding(window, increment, Collectors.toList()).toList());
                    assertEquals(expected.size(), Stream.of(range(size).iterator()).sliding(window, increment).count());
                }

                final List<List<Integer>> chunks = expectedSliding(size, window, window);
                assertEquals(chunks, Stream.of(range(size).iterator()).split(window).toList(), size + "/" + window);
                assertEquals(chunks, Stream.of(range(size).iterator()).split(window, Collectors.toList()).toList());
                assertEquals(chunks.size(), Stream.of(range(size).iterator()).split(window).count());
            }
        }

        AtomicInteger after = new AtomicInteger();
        assertEquals(3, Stream.of(counting(10, after)).sliding(4, 4).toList().size());
        assertEquals(0, after.get()); // r174: 1

        after = new AtomicInteger();
        assertEquals(3, Stream.of(counting(10, after)).split(4).toList().size());
        assertEquals(0, after.get()); // r174: 1
    }

    static List<List<Integer>> expectedSliding(final int size, final int window, final int increment) {
        final List<List<Integer>> result = new ArrayList<>();

        for (int start = 0; start < size; start += increment) {
            final List<Integer> w = new ArrayList<>();

            for (int i = start; i < Math.min(size, start + window); i++) {
                w.add(i);
            }

            result.add(w);

            if (start + window >= size) {
                break;
            }
        }

        return result;
    }

    static List<Integer> range(final int n) {
        final List<Integer> list = new ArrayList<>(n);

        for (int i = 0; i < n; i++) {
            list.add(i);
        }

        return list;
    }
}
