package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Seq;

/**
 * Deep review 2026-11-30, round 5 (one-sided defects found by the Seq / Stream comparison), group s2:
 * S-1 (flatMap into itself or into its own upstream) and
 * S-9 (forEachPair / forEachTriple after a partial last window, and the gap between two windows).
 * The target behaviour of each item is the one Seq already had.
 */
public class DeepReview20261130StreamDefectsBTest extends TestBase {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @SafeVarargs
    private static <T> Iterator<T> it(final T... a) {
        return new ArrayList<>(Arrays.asList(a)).iterator();
    }

    private static Iterator<Integer> range(final int n) {
        return new CountingIter(n);
    }

    /**
     * 1..n. The failAt-th call (1-based) fails once: of hasNext() for kind 'h', of next() for kind 'n' (throws before
     * the element is consumed) and for kind 'c' (the element is consumed, then the call throws).
     */
    private static Iterator<Integer> failing(final int n, final char kind, final int failAt) {
        return new Iterator<>() {
            private int cursor = 0;
            private int hasNextCalls = 0;
            private int nextCalls = 0;

            @Override
            public boolean hasNext() {
                if (kind == 'h' && ++hasNextCalls == failAt) {
                    throw new IllegalStateException("hasNext#" + failAt);
                }

                return cursor < n;
            }

            @Override
            public Integer next() {
                if (cursor >= n) {
                    throw new NoSuchElementException();
                }

                if (kind == 'n' && ++nextCalls == failAt) {
                    throw new IllegalStateException("next#" + failAt);
                }

                if (kind == 'c' && ++nextCalls == failAt) {
                    cursor++;
                    throw new IllegalStateException("next#" + failAt);
                }

                return ++cursor;
            }
        };
    }

    /** Iterates by hand, as a caller that catches a failure and carries on: "N=<element>" per element, "X" per failure. */
    private static String walk(final Iterator<Integer> iter, final boolean viaHasNext) {
        final StringBuilder sb = new StringBuilder();
        int failures = 0;

        for (int i = 0; i < 40; i++) {
            try {
                if (viaHasNext && !iter.hasNext()) {
                    break;
                }

                final Integer next = iter.next();
                sb.append("N=").append(next).append(' ');
            } catch (final NoSuchElementException e) {
                break;
            } catch (final RuntimeException e) {
                sb.append("X ");

                if (++failures > 3) {
                    break;
                }
            }
        }

        return sb.toString().trim();
    }

    /** 0..n-1, counting the calls it receives. */
    private static final class CountingIter implements Iterator<Integer> {
        private final int n;
        private int cursor = 0;
        private int hasNextCalls = 0;
        private int nextCalls = 0;
        private int hasNextAfterFalse = 0;
        private boolean saidFalse = false;

        CountingIter(final int n) {
            this.n = n;
        }

        @Override
        public boolean hasNext() {
            hasNextCalls++;

            if (saidFalse) {
                hasNextAfterFalse++;
            }

            final boolean ret = cursor < n;

            if (!ret) {
                saidFalse = true;
            }

            return ret;
        }

        @Override
        public Integer next() {
            nextCalls++;

            if (cursor >= n) {
                throw new NoSuchElementException("source exhausted");
            }

            return cursor++;
        }

        String stats() {
            return "hasNext=" + hasNextCalls + " next=" + nextCalls + " hasNextAfterFalse=" + hasNextAfterFalse;
        }
    }

    /** 0..total-1; reports the end once when {@code pauseAfter} elements were delivered, then delivers the rest. */
    private static Iterator<Integer> resumable(final int pauseAfter, final int total) {
        return new Iterator<>() {
            private int cursor = 0;
            private boolean paused = false;

            @Override
            public boolean hasNext() {
                if (cursor == pauseAfter && !paused) {
                    paused = true;
                    return false;
                }

                return cursor < total;
            }

            @Override
            public Integer next() {
                if (cursor >= total) {
                    throw new NoSuchElementException();
                }

                return cursor++;
            }
        };
    }

    /**
     * 0..n-1 with a bulk advance; records the next() calls and every advance(n). It reports a failure-atomic advance
     * once {@code atomicFrom} elements were consumed, and its advance fails once (consuming nothing) if asked to.
     */
    private static final class TrackingIter extends ObjIteratorEx<Integer> {
        private final int n;
        private final int atomicFrom;
        private int cursor = 0;
        private int nextCalls = 0;
        private boolean failNextAdvance = false;
        private final List<Long> advances = new ArrayList<>();

        TrackingIter(final int n, final int atomicFrom) {
            this.n = n;
            this.atomicFrom = atomicFrom;
        }

        @Override
        public boolean hasNext() {
            return cursor < n;
        }

        @Override
        public Integer next() {
            if (cursor >= n) {
                throw new NoSuchElementException();
            }

            nextCalls++;
            return cursor++;
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            return cursor >= atomicFrom;
        }

        @Override
        public void advance(final long count) {
            if (failNextAdvance) {
                failNextAdvance = false;
                throw new IllegalStateException("advance failed");
            }

            advances.add(count);
            cursor = count < n - cursor ? cursor + (int) count : n;
        }
    }

    private static String pairs(final Stream<Integer> stream, final int increment) {
        final StringBuilder sb = new StringBuilder();
        stream.forEachPair(increment, (a, b) -> sb.append('(').append(a).append(',').append(b).append(')'));
        return sb.toString();
    }

    private static String triples(final Stream<Integer> stream, final int increment) {
        final StringBuilder sb = new StringBuilder();
        stream.forEachTriple(increment, (a, b, c) -> sb.append('(').append(a).append(',').append(b).append(',').append(c).append(')'));
        return sb.toString();
    }

    private static String seqPairs(final Iterator<Integer> source, final int increment) {
        final StringBuilder sb = new StringBuilder();
        Seq.<Integer, RuntimeException> of(source).forEachPair(increment, (a, b) -> sb.append('(').append(a).append(',').append(b).append(')'));
        return sb.toString();
    }

    private static String seqTriples(final Iterator<Integer> source, final int increment) {
        final StringBuilder sb = new StringBuilder();
        Seq.<Integer, RuntimeException> of(source)
                .forEachTriple(increment, (a, b, c) -> sb.append('(').append(a).append(',').append(b).append(',').append(c).append(')'));
        return sb.toString();
    }

    /** The windows of sliding(windowSize, increment), each padded with null to windowSize, in the forEachPair/Triple format. */
    private static String slidingWindows(final int size, final int windowSize, final int increment) {
        final StringBuilder sb = new StringBuilder();

        for (final List<Integer> window : Stream.of(range(size)).sliding(windowSize, increment).toList()) {
            sb.append('(');

            for (int i = 0; i < windowSize; i++) {
                sb.append(i == 0 ? "" : ",").append(i < window.size() ? window.get(i) : null);
            }

            sb.append(')');
        }

        return sb.toString();
    }

    // ================================================================================================================
    // S-1: flatMap into itself / into its own upstream -> IllegalStateException, as Seq.flatMap
    // ================================================================================================================

    // Was: StackOverflowError (the mapped stream's iterator is the flatMap iterator itself, so cur.hasNext() recursed).
    @Test
    @SuppressWarnings("unchecked")
    public void testFlatMap_intoItsOwnResult_iteratorBacked() {
        final AtomicInteger closed = new AtomicInteger();
        final Stream<Integer>[] holder = new Stream[1];
        holder[0] = Stream.of(it(1, 2)).onClose(closed::incrementAndGet).flatMap(x -> holder[0]); // lazy: nothing fails here

        final IllegalStateException e = assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(IllegalStateException.class, () -> holder[0].toList()));

        assertEquals("Cannot flatMap a stream into itself", e.getMessage());
        assertEquals(1, closed.get()); // the terminal operation closed the pipeline, once
    }

    // Was: [2] - the upstream became its own mapped stream, was drained from where it stood and then closed.
    @Test
    public void testFlatMap_intoItsUpstream_iteratorBacked() {
        final AtomicInteger closed = new AtomicInteger();
        final Stream<Integer> upstream = Stream.of(it(1, 2)).onClose(closed::incrementAndGet);
        final Stream<Integer> stream = upstream.flatMap(x -> upstream);

        final IllegalStateException e = assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(IllegalStateException.class, stream::toList));

        assertEquals("Cannot flatMap a stream into itself", e.getMessage());
        assertEquals(1, closed.get());
    }

    // The array-backed flatMap has the same shape: StackOverflowError before.
    @Test
    @SuppressWarnings("unchecked")
    public void testFlatMap_intoItsOwnResult_arrayBacked() {
        final Stream<Integer>[] holder = new Stream[1];
        holder[0] = Stream.of(1, 2).flatMap(x -> holder[0]);

        final IllegalStateException e = assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(IllegalStateException.class, () -> holder[0].toList()));

        assertEquals("Cannot flatMap a stream into itself", e.getMessage());
    }

    @Test
    public void testFlatMap_intoItsUpstream_arrayBacked() {
        final AtomicInteger closed = new AtomicInteger();
        final Stream<Integer> upstream = Stream.of(1, 2).onClose(closed::incrementAndGet);
        final Stream<Integer> stream = upstream.flatMap(x -> upstream);

        final IllegalStateException e = assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(IllegalStateException.class, stream::toList));

        assertEquals("Cannot flatMap a stream into itself", e.getMessage());
        assertEquals(1, closed.get());
    }

    // The same two calls on Seq: the behaviour that was ported (only the noun of the message differs).
    @Test
    @SuppressWarnings("unchecked")
    public void testFlatMap_intoItself_seqParity() {
        final Seq<Integer, RuntimeException>[] holder = new Seq[1];
        holder[0] = Seq.<Integer, RuntimeException> of(it(1, 2)).flatMap(x -> holder[0]);
        assertEquals("Cannot flatMap a sequence into itself", assertThrows(IllegalStateException.class, () -> holder[0].toList()).getMessage());

        final Seq<Integer, RuntimeException> upstream = Seq.<Integer, RuntimeException> of(it(1, 2));
        assertEquals("Cannot flatMap a sequence into itself",
                assertThrows(IllegalStateException.class, () -> upstream.flatMap(x -> upstream).toList()).getMessage());
    }

    // The check runs when a mapped stream is opened: each offending mapper result fails its own hasNext()/next() call,
    // the source element is consumed, and the traversal can go on to the next element.
    @Test
    @SuppressWarnings("unchecked")
    public void testFlatMap_intoItself_manualIteration() {
        for (final boolean arrayBacked : new boolean[] { false, true }) {
            final AtomicInteger mapperCalls = new AtomicInteger();
            final AtomicInteger closed = new AtomicInteger();
            final Stream<Integer>[] holder = new Stream[1];
            final Stream<Integer> source = (arrayBacked ? Stream.of(1, 2, 3) : Stream.of(it(1, 2, 3))).onClose(closed::incrementAndGet);

            holder[0] = source.flatMap(x -> {
                mapperCalls.incrementAndGet();
                return x == 2 ? Stream.of(20, 21) : holder[0];
            });

            final Iterator<Integer> iter = holder[0].iterator();

            assertTimeoutPreemptively(TIMEOUT, () -> {
                assertThrows(IllegalStateException.class, iter::hasNext); // element 1 -> the result itself
                assertEquals(1, mapperCalls.get());
                assertTrue(iter.hasNext()); // element 2 -> an ordinary stream
                assertEquals(20, iter.next().intValue());
                assertEquals(21, iter.next().intValue());
                assertThrows(IllegalStateException.class, iter::next); // element 3 -> the result itself; next() reports it too
                assertEquals(3, mapperCalls.get());
                assertFalse(iter.hasNext());
                assertThrows(NoSuchElementException.class, iter::next);
            });

            assertEquals(0, closed.get()); // the failed check did not close the stream it is part of
            holder[0].close();
            assertEquals(1, closed.get());
        }
    }

    // Neighbouring cases that must not change.
    @Test
    public void testFlatMap_ordinaryMappedStreamsUnchanged() {
        assertEquals(Arrays.asList(1, 10, 2, 20, 3, 30), Stream.of(it(1, 2, 3)).flatMap(x -> Stream.of(x, x * 10)).toList());
        assertEquals(Arrays.asList(1, 10, 2, 20, 3, 30), Stream.of(1, 2, 3).flatMap(x -> Stream.of(x, x * 10)).toList());

        // a null mapped stream is treated as empty
        assertEquals(Arrays.asList(2, 2), Stream.of(it(1, 2, 3)).flatMap(x -> x == 2 ? Stream.of(it(2, 2)) : null).toList());
        assertEquals(Arrays.asList(2, 2), Stream.of(1, 2, 3).flatMap(x -> x == 2 ? Stream.of(it(2, 2)) : null).toList());

        // a mapped stream that is itself the result of another flatMap (an IteratorStream over a flatMap iterator) is fine
        assertEquals(Arrays.asList(1, 1, 2, 2), Stream.of(it(1, 2)).flatMap(x -> Stream.of(it(x, x)).flatMap(y -> Stream.of(y))).toList());
        assertEquals(Arrays.asList(1, 1, 2, 2), Stream.of(1, 2).flatMap(x -> Stream.of(x, x).flatMap(y -> Stream.of(it(y)))).toList());

        // every mapped stream is closed exactly once, the last one too
        final AtomicInteger mappedClosed = new AtomicInteger();
        assertEquals(Arrays.asList(1, 2, 3), Stream.of(it(1, 2, 3)).flatMap(x -> Stream.of(x).onClose(mappedClosed::incrementAndGet)).toList());
        assertEquals(3, mappedClosed.get());
        mappedClosed.set(0);
        assertEquals(Arrays.asList(1, 2, 3), Stream.of(1, 2, 3).flatMap(x -> Stream.of(it(x)).onClose(mappedClosed::incrementAndGet)).toList());
        assertEquals(3, mappedClosed.get());

        // parallel flatMap (not changed)
        assertEquals(Arrays.asList(1, 2, 3, 4, 10, 20, 30, 40),
                Stream.of(it(1, 2, 3, 4)).parallel(2).flatMap(x -> Stream.of(x, x * 10)).sequential().sorted().toList());
    }

    // ================================================================================================================
    // S-9: forEachPair / forEachTriple end after a partial window and skip the gap by advance(), as Seq
    // ================================================================================================================

    // The audit scenario: a source that reports the end once and then delivers more.
    // Was: (0,null)(null,1)(1,2)(2,3)(3,4)(4,5) for forEachPair(1) - pairs that are not windows of sliding(2, 1).
    @Test
    public void testForEachPair_endsAfterAPartialWindow() {
        assertEquals("(0,null)", pairs(Stream.of(resumable(1, 6)), 1));
        assertEquals("(0,null)", pairs(Stream.of(resumable(1, 6)), 2));
        assertEquals("(0,1)(2,null)", pairs(Stream.of(resumable(3, 6)), 2));
        assertEquals("(0,null)", pairs(Stream.of(resumable(1, 6)), 5));

        for (final int pauseAfter : new int[] { 1, 2, 3, 4, 5 }) {
            for (int increment = 1; increment <= 5; increment++) {
                final String label = "pauseAfter=" + pauseAfter + " increment=" + increment;
                assertEquals(seqPairs(resumable(pauseAfter, 6), increment), pairs(Stream.of(resumable(pauseAfter, 6)), increment), label);
            }
        }
    }

    // Was: (0,null,null)(null,null,1)(null,1,2).. for forEachTriple(1); (0,1,null) was followed by more triples.
    @Test
    public void testForEachTriple_endsAfterAPartialWindow() {
        assertEquals("(0,null,null)", triples(Stream.of(resumable(1, 6)), 1));
        assertEquals("(0,1,null)", triples(Stream.of(resumable(2, 6)), 1));
        assertEquals("(0,null,null)", triples(Stream.of(resumable(1, 6)), 2));
        assertEquals("(0,1,2)(2,3,null)", triples(Stream.of(resumable(4, 6)), 2));
        assertEquals("(0,1,2)(3,null,null)", triples(Stream.of(resumable(4, 6)), 3));
        assertEquals("(0,1,null)", triples(Stream.of(resumable(2, 6)), 4));

        for (final int pauseAfter : new int[] { 1, 2, 3, 4, 5 }) {
            for (int increment = 1; increment <= 5; increment++) {
                final String label = "pauseAfter=" + pauseAfter + " increment=" + increment;
                assertEquals(seqTriples(resumable(pauseAfter, 6), increment), triples(Stream.of(resumable(pauseAfter, 6)), increment), label);
            }
        }
    }

    // A source that has reported its end is not asked again after a partial last window (was: 52 of these 156 cases
    // called hasNext() again), and the calls on the source are exactly Seq's.
    @Test
    public void testForEachPairAndTriple_sourceCallsSameAsSeq() {
        for (int size = 0; size <= 12; size++) {
            for (int increment = 1; increment <= 6; increment++) {
                final String label = "size=" + size + " increment=" + increment;

                final CountingIter seqSource = new CountingIter(size);
                final CountingIter streamSource = new CountingIter(size);
                assertEquals(seqPairs(seqSource, increment), pairs(Stream.of(streamSource), increment), label);
                assertEquals(seqSource.stats(), streamSource.stats(), "forEachPair " + label);

                if (increment <= 2) {
                    assertEquals(0, streamSource.hasNextAfterFalse, "forEachPair " + label);
                }

                final CountingIter seqSource3 = new CountingIter(size);
                final CountingIter streamSource3 = new CountingIter(size);
                assertEquals(seqTriples(seqSource3, increment), triples(Stream.of(streamSource3), increment), label);
                assertEquals(seqSource3.stats(), streamSource3.stats(), "forEachTriple " + label);

                if (increment <= 3) {
                    assertEquals(0, streamSource3.hasNextAfterFalse, "forEachTriple " + label);
                }
            }
        }
    }

    // The results over an ordinary source did not change: they are the windows of sliding(windowSize, increment), padded
    // with null, and the same as the array-backed stream's.
    @Test
    public void testForEachPairAndTriple_resultsUnchanged() {
        assertEquals("(0,1)(1,2)(2,3)", pairs(Stream.of(range(4)), 1));
        assertEquals("(0,1)(2,3)(4,null)", pairs(Stream.of(range(5)), 2));
        assertEquals("(0,1)(3,4)(6,null)", pairs(Stream.of(range(7)), 3));
        assertEquals("(0,1,2)(1,2,3)", triples(Stream.of(range(4)), 1));
        assertEquals("(0,1,2)(2,3,4)(4,5,null)", triples(Stream.of(range(6)), 2));
        assertEquals("(0,1,2)(5,6,null)", triples(Stream.of(range(7)), 5));
        assertEquals("", pairs(Stream.of(range(0)), 1));
        assertEquals("(0,null)", pairs(Stream.of(range(1)), 1));
        assertEquals("(0,null,null)", triples(Stream.of(range(1)), 1));
        assertEquals("(0,1,null)", triples(Stream.of(range(2)), 1));

        for (int size = 0; size <= 14; size++) {
            final Integer[] array = Stream.of(range(size)).toArray(Integer[]::new);

            for (int increment = 1; increment <= 7; increment++) {
                final String label = "size=" + size + " increment=" + increment;

                assertEquals(slidingWindows(size, 2, increment), pairs(Stream.of(range(size)), increment), label);
                assertEquals(pairs(Stream.of(array), increment), pairs(Stream.of(range(size)), increment), label);
                assertEquals(slidingWindows(size, 3, increment), triples(Stream.of(range(size)), increment), label);
                assertEquals(triples(Stream.of(array), increment), triples(Stream.of(range(size)), increment), label);
                // a parallel stream that runs sequentially (one thread) uses the same code
                assertEquals(pairs(Stream.of(array), increment), pairs(Stream.of(range(size)).parallel(1), increment), label);
            }
        }

        // null elements are passed through
        assertEquals("(null,1)(1,null)(null,null)", pairs(Stream.of(it(null, 1, null, null)), 1));
    }

    // The gap between two windows is one advance(increment - windowSize) on the upstream (was: read element by
    // element), so an upstream with a bulk advance does not produce the skipped elements.
    @Test
    public void testForEachPairAndTriple_gapSkippedByAdvance() {
        final TrackingIter source = new TrackingIter(20, 0);
        assertEquals("(0,1)(5,6)(10,11)(15,16)", pairs(Stream.of(source), 5));
        assertEquals(Arrays.asList(3L, 3L, 3L, 3L), source.advances);
        assertEquals(8, source.nextCalls);

        final TrackingIter source3 = new TrackingIter(20, 0);
        assertEquals("(0,1,2)(5,6,7)(10,11,12)(15,16,17)", triples(Stream.of(source3), 5));
        assertEquals(Arrays.asList(2L, 2L, 2L, 2L), source3.advances);
        assertEquals(12, source3.nextCalls);

        // no gap, no advance
        final TrackingIter source2 = new TrackingIter(7, 0);
        assertEquals("(0,1)(2,3)(4,5)(6,null)", pairs(Stream.of(source2), 2));
        assertTrue(source2.advances.isEmpty());

        // a stage without a bulk advance still reads what it skips: map() is applied to the skipped elements as before
        final AtomicInteger mapped = new AtomicInteger();
        assertEquals("(0,1)(5,6)(10,11)", pairs(Stream.of(range(12)).map(x -> {
            mapped.incrementAndGet();
            return x;
        }), 5));
        assertEquals(12, mapped.get());
    }

    // Argument checks, failure handling and closing did not change.
    @Test
    public void testForEachPairAndTriple_argumentsAndClose() {
        assertThrows(IllegalArgumentException.class, () -> Stream.of(range(3)).forEachPair(0, (a, b) -> {
        }));
        assertThrows(IllegalArgumentException.class, () -> Stream.of(range(3)).forEachPair(1, null));
        assertThrows(IllegalArgumentException.class, () -> Stream.of(range(3)).forEachTriple(0, (a, b, c) -> {
        }));
        assertThrows(IllegalArgumentException.class, () -> Stream.of(range(3)).forEachTriple(1, null));

        final AtomicInteger closed = new AtomicInteger();
        pairs(Stream.of(range(1)).onClose(closed::incrementAndGet), 1); // ends through the new break
        assertEquals(1, closed.get());
        triples(Stream.of(range(2)).onClose(closed::incrementAndGet), 3);
        assertEquals(2, closed.get());

        final Stream<Integer> failingStream = Stream.of(range(5)).onClose(closed::incrementAndGet);
        assertThrows(IllegalStateException.class, () -> failingStream.forEachPair(1, (a, b) -> {
            if (a == 2) {
                throw new IllegalStateException("action failed");
            }
        }));
        assertEquals(3, closed.get());
        assertThrows(IllegalStateException.class, () -> failingStream.forEachPair(1, (a, b) -> {
        })); // already closed
    }
}
