package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.stream.Stream;

/**
 * Tests for round 10 of the deep review 2026-11-30 (audit group 4, speed and memory gaps between {@code Seq} and the
 * iterator-backed {@code Stream}; the {@code Seq} stages of group qb):
 * <ul>
 * <li>P6: {@code ifEmpty}/{@code appendIfEmpty} forward {@code toArray()}/{@code toList()} to the chosen iterator.</li>
 * <li>P7: {@code skip(n)} forwards {@code toArray()}/{@code toList()} and folds its prefix into the upstream's count for
 * the terminal {@code count()}; {@code reversed}/{@code rotated}/{@code top} copy their buffer in bulk.</li>
 * <li>P8: the second part of {@code splitAt(Predicate)} advances failure-atomically, the source first.</li>
 * <li>P9: no per-element volatile reads in {@code flatmap}/{@code flatMapArray}/{@code mapMulti}; a non-emitting scan
 * still sees a close from another thread.</li>
 * <li>P10: {@code slidingMap} tests one {@code slow} flag on its common path.</li>
 * <li>P11: the close-handler bookkeeping of {@code StreamBase} (G18).</li>
 * </ul>
 * Results, callbacks and source calls are pinned against the behaviour of the base (r169 plus rounds 1-9).
 */
public class DeepReview20261130SeqPerfStagesTest extends TestBase {

    private static final int[] SIZES = { 0, 1, 2, 3, 1025, 100_000 };

    /**
     * A source of {@code 0 .. size - 1} that records its calls. With {@code bulk} its {@code count()}, {@code toList()} and
     * {@code toArray()} are its own (as an array-backed source's: no {@code next()} call), else the inherited ones (a walk
     * through {@code hasNext()}/{@code next()}). The read with the 1-based number {@code failAt} (counting {@code next()}
     * calls) fails once.
     */
    private static final class Src extends Throwables.Iterator<Integer, RuntimeException> {
        private final int size;
        private final boolean bulk;
        private final boolean failureAtomicAdvance;
        private int cursor = 0;
        int failAt = 0;
        int failAdvanceOnce = 0;
        final AtomicLong hasNextCalls = new AtomicLong();
        final AtomicLong nextCalls = new AtomicLong();
        int advanceCalls;
        int countCalls;
        int toListCalls;
        int toArrayCalls;

        Src(final int size, final boolean bulk, final boolean failureAtomicAdvance) {
            this.size = size;
            this.bulk = bulk;
            this.failureAtomicAdvance = failureAtomicAdvance;
        }

        static Src walk(final int size) {
            return new Src(size, false, false);
        }

        static Src bulk(final int size) {
            return new Src(size, true, false);
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            return failureAtomicAdvance;
        }

        @Override
        public boolean hasNext() {
            hasNextCalls.incrementAndGet();
            return cursor < size;
        }

        @Override
        public Integer next() {
            final long call = nextCalls.incrementAndGet();

            if (call == failAt) {
                throw new IllegalStateException("read " + call + " failed");
            }

            if (cursor >= size) {
                throw new NoSuchElementException();
            }

            return cursor++;
        }

        @Override
        public void advance(final long n) {
            advanceCalls++;

            if (failAdvanceOnce > 0) {
                failAdvanceOnce--;
                throw new IllegalStateException("advance failed");
            }

            if (failureAtomicAdvance || bulk) {
                cursor = (int) Math.min(size, cursor + Math.max(0, n));
            } else {
                super.advance(n);
            }
        }

        @Override
        public long count() {
            countCalls++;

            if (!bulk) {
                return super.count();
            }

            final int ret = size - cursor;
            cursor = size;
            return ret;
        }

        @Override
        public List<Integer> toList() {
            toListCalls++;

            if (!bulk) {
                return super.toList();
            }

            final List<Integer> ret = new ArrayList<>();

            while (cursor < size) {
                ret.add(cursor++);
            }

            return ret;
        }

        @Override
        public Object[] toArray() {
            toArrayCalls++;

            if (!bulk) {
                return super.toArray();
            }

            final Object[] ret = new Object[size - cursor];

            for (int i = 0; i < ret.length; i++) {
                ret[i] = cursor++;
            }

            return ret;
        }
    }

    private static Seq<Integer, RuntimeException> seq(final Src src) {
        return Seq.<Integer, RuntimeException> of(src);
    }

    private static List<Integer> range(final int from, final int to) {
        final List<Integer> l = new ArrayList<>();

        for (int i = from; i < to; i++) {
            l.add(i);
        }

        return l;
    }

    private static Integer[] array(final int n) {
        return range(0, n).toArray(new Integer[0]);
    }

    /** What the inherited (element by element) path delivers: the oracle for the bulk paths. */
    private static <T> List<T> iterated(final Seq<T, RuntimeException> s) {
        final List<T> l = new ArrayList<>();
        final Throwables.Iterator<T, RuntimeException> it = s.iteratorEx();

        while (it.hasNext()) {
            l.add(it.next());
        }

        s.close();
        return l;
    }

    /**
     * Asserts that the terminals served by the bulk paths ({@code toList()}, {@code toArray()},
     * {@code toArray(IntFunction)}, and an iteration) give {@code expected} for every fresh sequence {@code s} builds.
     */
    private static <T> void assertTerminals(final List<T> expected, final java.util.function.Supplier<Seq<T, RuntimeException>> s, final String name) {
        assertEquals(expected, s.get().toList(), name + " toList");
        final Object[] array = s.get().toArray();
        assertEquals(Object[].class, array.getClass(), name + " toArray type");
        assertEquals(expected, Arrays.asList(array), name + " toArray");
        assertEquals(expected, Arrays.asList(s.get().toArray(Object[]::new)), name + " toArray(generator)");
        assertEquals(expected, iterated(s.get()), name + " iteration");
        assertEquals(expected.size(), s.get().count(), name + " count");
    }

    // ---------------------------------------------------------------------------------------------------------------
    // P6
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testP6_resultsAndCallbacksUnchanged() {
        for (final int n : SIZES) {
            final List<Integer> expected = n == 0 ? Arrays.asList(-1, -2) : range(0, n);
            final AtomicInteger calls = new AtomicInteger();

            assertTerminals(n == 0 ? Collections.emptyList() : expected, () -> seq(Src.walk(n)).ifEmpty(calls::incrementAndGet), "ifEmpty n=" + n);
            assertEquals(n == 0 ? 5 : 0, calls.getAndSet(0));
            assertTerminals(expected, () -> seq(Src.walk(n)).appendIfEmpty(Arrays.asList(-1, -2)), "appendIfEmpty(Collection) n=" + n);
            assertTerminals(expected, () -> seq(Src.walk(n)).appendIfEmpty(() -> {
                calls.incrementAndGet();
                return Seq.of(-1, -2);
            }), "appendIfEmpty(Supplier) n=" + n);
            assertEquals(n == 0 ? 5 : 0, calls.getAndSet(0));

            // the source calls of a walking source: as before (n reads; n + 2 hasNext() calls, 1 for an empty source)
            for (final Function<Seq<Integer, RuntimeException>, Seq<Integer, RuntimeException>> stage : List
                    .<Function<Seq<Integer, RuntimeException>, Seq<Integer, RuntimeException>>> of(s -> s.ifEmpty(() -> {
                    }), s -> s.appendIfEmpty(Arrays.asList(-1)), s -> s.appendIfEmpty(() -> Seq.of(-1)))) {
                final Src src = Src.walk(n);
                stage.apply(seq(src)).toList();
                assertEquals(n, src.nextCalls.get());
                assertEquals(n == 0 ? 1 : n + 2, src.hasNextCalls.get());

                final Src src2 = Src.walk(n);
                stage.apply(seq(src2)).toArray();
                assertEquals(n, src2.nextCalls.get());
                assertEquals(n == 0 ? 1 : n + 2, src2.hasNextCalls.get());
            }
        }

        // an upstream callback runs once per element, as before
        final AtomicInteger mapped = new AtomicInteger();
        assertEquals(range(0, 100), seq(Src.walk(100)).map(x -> {
            mapped.incrementAndGet();
            return x;
        }).ifEmpty(() -> {
        }).toList());
        assertEquals(100, mapped.get());
    }

    @Test
    public void testP6_bulkPathOfTheChosenIteratorIsTaken() {
        // A source with its own toList()/toArray() is asked for them (it used to be read element by element).
        for (final int n : new int[] { 1, 2, 1025 }) {
            Src src = Src.bulk(n);
            assertEquals(range(0, n), seq(src).ifEmpty(() -> {
            }).toList());
            assertEquals(1, src.toListCalls);
            assertEquals(0, src.nextCalls.get());

            src = Src.bulk(n);
            assertEquals(range(0, n), Arrays.asList(seq(src).ifEmpty(() -> {
            }).toArray()));
            assertEquals(1, src.toArrayCalls);
            assertEquals(0, src.nextCalls.get());

            src = Src.bulk(n);
            assertEquals(range(0, n), seq(src).appendIfEmpty(Arrays.asList(-1)).toList());
            assertEquals(1, src.toListCalls);
            assertEquals(0, src.nextCalls.get());

            src = Src.bulk(n);
            assertEquals(range(0, n), Arrays.asList(seq(src).appendIfEmpty(() -> Seq.of(-1)).toArray()));
            assertEquals(1, src.toArrayCalls);
            assertEquals(0, src.nextCalls.get());
        }

        // the fallback supplied for an empty source is read in bulk too
        final Src fallback = Src.bulk(3);
        assertEquals(range(0, 3), seq(Src.bulk(0)).appendIfEmpty(() -> seq(fallback)).toList());
        assertEquals(1, fallback.toListCalls);
        assertEquals(0, fallback.nextCalls.get());
    }

    @Test
    public void testP6_bulkCallAfterCloseDeliversNothing() {
        final AtomicInteger calls = new AtomicInteger();
        final Src src = Src.bulk(5);
        Seq<Integer, RuntimeException> s = seq(src).ifEmpty(calls::incrementAndGet);
        Throwables.Iterator<Integer, RuntimeException> it = s.iteratorEx();
        s.close();
        assertEquals(Collections.emptyList(), it.toList());
        assertEquals(0, it.toArray().length);
        assertEquals(0, src.hasNextCalls.get() + src.toListCalls + src.toArrayCalls);

        final Src empty = Src.bulk(0);
        s = seq(empty).appendIfEmpty(() -> {
            calls.incrementAndGet();
            return Seq.of(1);
        });
        it = s.iteratorEx();
        s.close();
        assertEquals(Collections.emptyList(), it.toList());
        assertEquals(0, empty.hasNextCalls.get());
        assertEquals(0, calls.get());

        s = seq(Src.bulk(5)).appendIfEmpty(Arrays.asList(8, 9));
        it = s.iteratorEx();
        s.close();
        assertEquals(0, it.toArray().length);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // P7
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testP7_skipResultsUnchanged() {
        for (final int n : SIZES) {
            for (final long k : new long[] { 1, 2, 1023, 1024, 1025, n, n + 1L, Long.MAX_VALUE }) {
                if (k == 0) {
                    continue;
                }

                final List<Integer> expected = range((int) Math.min(k, n), n);
                assertTerminals(expected, () -> seq(Src.walk(n)).skip(k), "skip(" + k + ") walk n=" + n);
                assertTerminals(expected, () -> seq(Src.bulk(n)).skip(k), "skip(" + k + ") bulk n=" + n);
                assertTerminals(expected, () -> Seq.<Integer, RuntimeException> of(array(n)).skip(k), "skip(" + k + ") array n=" + n);
                assertTerminals(expected, () -> seq(Src.walk(n)).map(x -> x).skip(k), "map.skip(" + k + ") n=" + n);
                assertTerminals(expected.isEmpty() ? expected : expected.subList(Math.min(1, expected.size()), expected.size()),
                        () -> seq(Src.walk(n)).skip(k).skip(1), "skip(" + k + ").skip(1) n=" + n);
            }
        }
    }

    @Test
    public void testP7_skipForwardsToListAndToArrayAfterThePrefix() {
        // a source that is not failure-atomic: the prefix is read element by element as before, the rest in bulk
        Src src = Src.bulk(100);
        assertEquals(range(7, 100), seq(src).skip(7).toList());
        assertEquals(7, src.nextCalls.get());
        assertEquals(1, src.toListCalls);

        src = Src.bulk(100);
        assertEquals(range(7, 100), Arrays.asList(seq(src).skip(7).toArray()));
        assertEquals(7, src.nextCalls.get());
        assertEquals(1, src.toArrayCalls);

        // a failure-atomic source: one advance, then the bulk call
        src = new Src(100, true, true);
        assertEquals(range(97, 100), seq(src).skip(97).toList());
        assertEquals(1, src.advanceCalls);
        assertEquals(0, src.nextCalls.get());
        assertEquals(1, src.toListCalls);
    }

    /**
     * Copy of DeepReview20261130SeqDefectsTest#testDefer_skipIsForwardedAsOneAdvanceOverAFailureAtomicSource with its
     * pinned read count changed (round 10, P7): the three elements behind the skipped prefix are now read through the
     * source's own toList() instead of three next() calls.
     */
    @Test
    public void testP7_deferSkipIsForwardedAsOneAdvanceOverAFailureAtomicSource() {
        final Src source = new Src(1000, true, true);

        assertEquals(Arrays.asList(997, 998, 999), Seq.<Integer, RuntimeException> defer(() -> seq(source)).skip(997).toList());
        assertEquals(1, source.advanceCalls);
        assertEquals(0, source.nextCalls.get()); // (round 10, P7) was 3: only the three elements behind the skipped prefix
        assertEquals(1, source.toListCalls);

        assertEquals(Arrays.asList("a"), assertTimeoutPreemptively(Duration.ofSeconds(20),
                () -> Seq.<String, RuntimeException> defer(() -> Seq.repeat("a", 4_000_000_000_000L)).skip(3_999_999_999_999L).toList()));
    }

    /**
     * Copy of DeepReview20261130SeqDefectsTest#testDefer_skipWalksASourceWhoseAdvanceIsNotFailureAtomic with its pinned
     * read count changed (round 10, P7): the prefix is still read element by element (the rule of skip(n) is unchanged),
     * the rest through the source's own toList().
     */
    @Test
    public void testP7_deferSkipWalksASourceWhoseAdvanceIsNotFailureAtomic() {
        final Src source = new Src(10, true, false);

        assertEquals(Arrays.asList(7, 8, 9), Seq.<Integer, RuntimeException> defer(() -> seq(source)).skip(7).toList());
        assertEquals(0, source.advanceCalls);
        assertEquals(7, source.nextCalls.get()); // (round 10, P7) was 10
        assertEquals(1, source.toListCalls);
    }

    @Test
    public void testP7_terminalCountFoldsThePrefixIntoTheUpstreamCount() {
        // the upstream's own count() counts the prefix too: no element is read through next()
        Src src = Src.bulk(1000);
        assertEquals(990, seq(src).skip(10).count());
        assertEquals(1, src.countCalls);
        assertEquals(0, src.nextCalls.get());

        src = Src.bulk(1000);
        assertEquals(0, seq(src).skip(5000).count());
        assertEquals(0, src.nextCalls.get());

        // adjacent skips are folded together
        src = Src.bulk(1000);
        assertEquals(970, seq(src).skip(10).skip(20).count());
        assertEquals(1, src.countCalls);
        assertEquals(0, src.nextCalls.get());

        src = Src.bulk(10);
        assertEquals(0, seq(src).skip(Long.MAX_VALUE).skip(Long.MAX_VALUE).count());

        // the named difference: split(..)'s count does not build chunks, now for the skipped prefix too
        final AtomicInteger chunks = new AtomicInteger();
        assertEquals(50, seq(Src.walk(300)).split(3, size -> {
            chunks.incrementAndGet();
            return new ArrayList<Integer>();
        }).skip(50).count());
        assertEquals(0, chunks.get());
        assertEquals(100, seq(Src.walk(300)).split(3).count());
        assertEquals(0, seq(Src.walk(300)).split(3).skip(100).count());
        assertEquals(1, seq(Src.walk(301)).split(3).skip(100).count());

        // a walking source: the same reads as before (the upstream's count walks the prefix and the rest)
        src = Src.walk(1000);
        assertEquals(990, seq(src).map(x -> x).skip(10).count());
        assertEquals(1000, src.nextCalls.get());
        assertEquals(1001, src.hasNextCalls.get());
    }

    @Test
    public void testP7_iteratorCountKeepsTheSkipProgressOfAFailedRead() {
        // count() of the iterator (not the terminal) still reads the prefix element by element, so that a retry after
        // a failed read resumes the skip (SeqSkipTest.testSkip_PreservesProgressAfterSourceFailure)
        // (the second read fails once: the source delivers 0, fails, then 1, 2, 3, 4)
        final Src src = Src.walk(5);
        src.failAt = 2;
        final Seq<Integer, RuntimeException> s = seq(src).skip(2);
        final Throwables.Iterator<Integer, RuntimeException> it = s.iteratorEx();
        assertThrows(IllegalStateException.class, it::count);
        assertEquals(Arrays.asList(2, 3, 4), it.toList());
        s.close();

        // the terminal count() closes the sequence also when it fails
        final Src src2 = Src.walk(5);
        src2.failAt = 3;
        final Seq<Integer, RuntimeException> s2 = seq(src2).skip(2);
        assertThrows(IllegalStateException.class, s2::count);
        assertThrows(IllegalStateException.class, s2::count);
    }

    @Test
    public void testP7_reversedRotatedTopResultsUnchanged() {
        for (final int n : SIZES) {
            final List<Integer> reversed = range(0, n);
            Collections.reverse(reversed);
            assertTerminals(reversed, () -> seq(Src.walk(n)).reversed(), "reversed n=" + n);
            assertTerminals(reversed, () -> Seq.<Integer, RuntimeException> of(array(n)).reversed(), "array reversed n=" + n);

            for (final int d : new int[] { 1, -1, 2, 3, -7, n, -n, n + 1, 1025, Integer.MAX_VALUE, Integer.MIN_VALUE }) {
                final List<Integer> rotated = range(0, n);
                Collections.rotate(rotated, d);
                assertTerminals(rotated, () -> seq(Src.walk(n)).rotated(d), "rotated(" + d + ") n=" + n);
            }

            for (final int t : new int[] { 1, 2, 3, 1025, 200_000 }) {
                // the order of top(..) is the one of its iteration (heap order for an unsorted input)
                final List<Integer> top = iterated(seq(Src.walk(n)).top(t));
                assertEquals(Math.min(n, t), top.size());
                assertTerminals(top, () -> seq(Src.walk(n)).top(t), "top(" + t + ") n=" + n);
                final List<Integer> topRev = iterated(seq(Src.walk(n)).top(t, Comparator.reverseOrder()));
                assertTerminals(topRev, () -> seq(Src.walk(n)).top(t, Comparator.reverseOrder()), "top(" + t + ", reverse) n=" + n);
                assertTerminals(range(Math.max(0, n - t), n), () -> seq(Src.walk(n)).sorted().top(t), "sorted.top(" + t + ") n=" + n);
            }
        }
    }

    @Test
    public void testP7_bulkCopiesOfAPartlyConsumedIterator() {
        // reversed/rotated/top: toList()/toArray() after a few next() calls deliver the rest
        for (final int n : new int[] { 3, 10, 1025 }) {
            Throwables.Iterator<Integer, RuntimeException> it = seq(Src.walk(n)).reversed().iteratorEx();
            it.next();
            it.next();
            List<Integer> expected = range(0, n - 2);
            Collections.reverse(expected);
            assertEquals(expected, it.toList());
            assertFalse(it.hasNext());
            assertEquals(0, it.toArray().length);

            for (final int d : new int[] { 1, 2, -1, n, n - 1 }) {
                final List<Integer> rotated = range(0, n);
                Collections.rotate(rotated, d);
                it = seq(Src.walk(n)).rotated(d).iteratorEx();
                it.next();
                it.advance(1);
                assertEquals(rotated.subList(2, n), Arrays.asList(it.toArray()), "rotated(" + d + ") n=" + n);
                assertFalse(it.hasNext());
                assertEquals(Collections.emptyList(), it.toList());
            }

            it = seq(Src.walk(n)).sorted().top(n).iteratorEx();
            it.next();
            expected = range(1, n);
            assertEquals(expected, it.toList());
            assertFalse(it.hasNext());
        }

        // closed before the first look: nothing is read, nothing delivered (top's close() releases its candidates)
        final Src src = Src.walk(10);
        final Seq<Integer, RuntimeException> s = seq(src).top(3);
        final Throwables.Iterator<Integer, RuntimeException> it = s.iteratorEx();
        s.close();
        assertEquals(0, it.toArray().length);
        assertEquals(Collections.emptyList(), it.toList());
        assertEquals(0, src.nextCalls.get());
    }

    /**
     * The bulk paths build the result list at its final size; the inherited loop grew an ArrayList from 10 slots (1025
     * elements end in 1234 slots). The capacity shows which path was taken.
     */
    @Test
    public void testP6P7_bulkToListIsSizedExactly() throws Exception {
        final int n = 1025;
        final Integer[] a = array(n);
        final List<Function<Seq<Integer, RuntimeException>, Seq<Integer, RuntimeException>>> stages = List.of(s -> s.ifEmpty(() -> {
        }), s -> s.appendIfEmpty(Arrays.asList(-1)), s -> s.appendIfEmpty(() -> Seq.of(-1)), s -> s.skip(1), Seq::reversed, s -> s.rotated(3),
                s -> s.rotated(-1000), s -> s.sorted().top(n), s -> s.top(n));

        for (int i = 0; i < stages.size(); i++) {
            final List<Integer> l = stages.get(i).apply(Seq.of(a)).toList();
            assertEquals(i == 3 ? n - 1 : n, l.size(), "stage " + i);
            assertEquals(l.size(), capacity(l), "stage " + i);
        }
    }

    private static int capacity(final List<?> list) throws Exception {
        final java.lang.reflect.Field f = ArrayList.class.getDeclaredField("elementData");
        f.setAccessible(true);
        return ((Object[]) f.get(list)).length;
    }

    private static long allocated() {
        return ((com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean()).getCurrentThreadAllocatedBytes();
    }

    // ---------------------------------------------------------------------------------------------------------------
    // P8
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testP8_secondPartSkipsAFailureAtomicSourceInOneAdvance() {
        final Src src = new Src(1000, true, true);
        final List<Object> out = new ArrayList<>();
        seq(src).splitAt(x -> x >= 5).forEach(part -> out.add(part.skip(990).toList()));
        assertEquals(Arrays.asList(Collections.emptyList(), range(995, 1000)), out);
        assertEquals(1, src.advanceCalls);
        // the first part and the boundary element (6), and the 5 elements behind the skipped ones: the 989 skipped
        // elements of the source were read one by one before (1000 reads)
        assertEquals(11, src.nextCalls.get());

        final Src src2 = new Src(1000, true, true);
        final List<Object> counts = new ArrayList<>();
        seq(src2).splitAt(x -> x >= 5).forEach(part -> counts.add(part.skip(990).count()));
        assertEquals(Arrays.asList(0L, 5L), counts);
        assertEquals(6, src2.nextCalls.get());
    }

    @Test
    public void testP8_aFailedAdvanceKeepsTheBufferedElement() {
        final Src src = new Src(20, true, true);
        src.failAdvanceOnce = 1;
        final List<Object> out = new ArrayList<>();

        seq(src).splitAt(x -> x >= 5).forEach(part -> {
            final Throwables.Iterator<Integer, RuntimeException> it = part.iteratorEx();

            if (out.isEmpty()) {
                out.add(it.toList());
                return;
            }

            assertThrows(IllegalStateException.class, () -> it.advance(3));
            assertEquals(5, it.next()); // it was dropped before the source was asked
            it.advance(3);
            out.add(it.toList());
        });

        assertEquals(Arrays.asList(range(0, 5), range(9, 20)), out);
    }

    @Test
    public void testP8_resultsUnchanged() {
        for (final int n : SIZES) {
            for (final long k : new long[] { 0, 1, 2, 3, 1024, 1025, 200_000 }) {
                final List<List<Integer>> expected = Arrays.asList(range(0, Math.min(n, 5)), range(Math.min(n, (int) Math.min(5 + k, n)), n));

                for (final boolean failureAtomic : new boolean[] { false, true }) {
                    final List<List<Integer>> out = new ArrayList<>();
                    final List<Long> counts = new ArrayList<>();
                    seq(new Src(n, failureAtomic, failureAtomic)).splitAt(x -> x >= 5).forEach(part -> out.add(part.skip(k).toList()));
                    seq(new Src(n, failureAtomic, failureAtomic)).splitAt(x -> x >= 5).forEach(part -> counts.add(part.skip(k).count()));

                    // the first part is not skipped past its 5 elements in the expectation: compute it here
                    final List<Integer> first = range(0, Math.min(n, 5));
                    assertEquals(first.subList((int) Math.min(k, first.size()), first.size()), out.get(0), "n=" + n + " k=" + k);
                    assertEquals(expected.get(1), out.get(1), "n=" + n + " k=" + k);
                    assertEquals(out.get(0).size(), counts.get(0).intValue());
                    assertEquals(out.get(1).size(), counts.get(1).intValue());

                    final List<List<Integer>> stepped = new ArrayList<>();
                    seq(new Src(n, failureAtomic, failureAtomic)).splitAt(x -> x >= 5).forEach(part -> stepped.add(part.limit(k).step(2).toList()));
                    final List<Integer> second = range(Math.min(n, 5), n);
                    final List<Integer> expectedStepped = new ArrayList<>();

                    for (int i = 0; i < Math.min(k, second.size()); i += 2) {
                        expectedStepped.add(second.get(i));
                    }

                    assertEquals(expectedStepped, stepped.get(1), "limit/step n=" + n + " k=" + k);
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // P9
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testP9_resultsAndCallbacksUnchanged() {
        for (final int n : SIZES) {
            final List<Integer> expectedFlat = new ArrayList<>();
            final List<Integer> expectedMulti = new ArrayList<>();

            for (int i = 0; i < n; i++) {
                if (i % 3 != 0) {
                    expectedFlat.add(i);
                    expectedFlat.add(-i);
                }

                for (int j = 0; j < i % 4; j++) {
                    expectedMulti.add(j == 1 ? null : i);
                }
            }

            final AtomicInteger mapped = new AtomicInteger();
            final Src src = Src.walk(n);
            assertEquals(expectedFlat, seq(src).flatmap(i -> {
                mapped.incrementAndGet();
                return i % 3 == 0 ? (i % 2 == 0 ? null : Collections.<Integer> emptyList()) : List.of(i, -i);
            }).toList());
            assertEquals(n, mapped.getAndSet(0));
            assertEquals(n, src.nextCalls.get());
            assertEquals(n + 1, src.hasNextCalls.get());

            final Src src2 = Src.walk(n);
            assertEquals(expectedFlat, seq(src2).flatMapArray(i -> {
                mapped.incrementAndGet();
                return i % 3 == 0 ? (i % 2 == 0 ? null : new Integer[0]) : new Integer[] { i, -i };
            }).toList());
            assertEquals(n, mapped.getAndSet(0));
            assertEquals(n, src2.nextCalls.get());
            assertEquals(n + 1, src2.hasNextCalls.get());

            final Src src3 = Src.walk(n);
            assertEquals(expectedMulti, seq(src3).<Integer> mapMulti((i, c) -> {
                mapped.incrementAndGet();

                for (int j = 0; j < i % 4; j++) {
                    c.accept(j == 1 ? null : i);
                }
            }).toList());
            assertEquals(n, mapped.getAndSet(0));
            assertEquals(n, src3.nextCalls.get());
            assertEquals(n + 1, src3.hasNextCalls.get());

            assertEquals(expectedMulti.size(), seq(Src.walk(n)).<Integer> mapMulti((i, c) -> {
                for (int j = 0; j < i % 4; j++) {
                    c.accept(i);
                }
            }).count());
        }
    }

    @Test
    public void testP9_closeOnTheTraversingThreadStopsAtOnce() {
        // mapMulti: the emissions after the close are dropped, also those of a consumer the mapper kept
        final List<Seq<?, ?>> holder = new ArrayList<>();
        final List<java.util.function.Consumer<Integer>> saved = new ArrayList<>();
        final Seq<Integer, RuntimeException> multi = seq(Src.walk(5)).<Integer> mapMulti((x, c) -> {
            saved.add(c);
            c.accept(x);

            if (x == 1) {
                holder.get(0).close();
            }

            c.accept(x * 10);
        });
        holder.add(multi);
        final Throwables.Iterator<Integer, RuntimeException> it = multi.iteratorEx();
        assertEquals(0, it.next());
        assertEquals(0, it.next());
        assertFalse(it.hasNext());
        saved.get(0).accept(99);
        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::next);

        // flatMapArray / flatmap closed by the mapper: no further element, the source is not read on
        for (int stage = 0; stage < 2; stage++) {
            holder.clear();
            final Src src = Src.walk(10);
            final Seq<Integer, RuntimeException> s = stage == 0 ? seq(src).flatMapArray(x -> {
                if (x == 2) {
                    holder.get(0).close();
                }

                return new Integer[] { x, x };
            }) : seq(src).flatmap(x -> {
                if (x == 2) {
                    holder.get(0).close();
                }

                return List.of(x, x);
            });
            holder.add(s);
            assertEquals(Arrays.asList(0, 0, 1, 1), iterated(s));
            assertEquals(3, src.nextCalls.get());
        }
    }

    /**
     * The round-1 stop-flag standard: a scan that emits nothing (an endless source the mapper maps to nothing) sees a
     * close() from another thread within 1024 pulls. The closed flag is a plain field now; the scan reads a volatile one
     * after every element it mapped to nothing.
     */
    @Test
    public void testP9_nonEmittingScanSeesACloseFromAnotherThread() throws Exception {
        for (int stage = 0; stage < 3; stage++) {
            final AtomicLong pulls = new AtomicLong();
            final CountDownLatch scanning = new CountDownLatch(1);
            final Throwables.Iterator<Integer, RuntimeException> endless = new Throwables.Iterator<>() {
                @Override
                public boolean hasNext() {
                    return true;
                }

                @Override
                public Integer next() {
                    if (pulls.incrementAndGet() == 10_000) {
                        scanning.countDown();
                    }

                    return 1;
                }
            };

            final Seq<Integer, RuntimeException> s = switch (stage) {
                case 0 -> Seq.<Integer, RuntimeException> of(endless).flatmap(x -> List.of());
                case 1 -> Seq.<Integer, RuntimeException> of(endless).flatMapArray(x -> new Integer[0]);
                default -> Seq.<Integer, RuntimeException> of(endless).<Integer> mapMulti((x, c) -> {
                });
            };

            final AtomicReference<Boolean> result = new AtomicReference<>();
            final Thread scanner = new Thread(() -> result.set(s.iteratorEx().hasNext()));
            scanner.setDaemon(true);
            scanner.start();

            assertTrue(scanning.await(10, TimeUnit.SECONDS));
            s.close();
            final long atClose = pulls.get();
            scanner.join(TimeUnit.SECONDS.toMillis(10));

            assertFalse(scanner.isAlive(), "stage " + stage + " did not stop");
            assertEquals(Boolean.FALSE, result.get());
            assertTrue(pulls.get() - atClose <= 1024, "pulls after close: " + (pulls.get() - atClose));
        }
    }

    /**
     * Copy of SeqStreamAlignment20261129Test#activeMapMultiEmitterDropsValuesAfterBufferedClose with its pinned assertion
     * changed (round 10, P9): close() now clears the buffer (as Stream.mapMulti) instead of detaching it, so the list that
     * was the buffer is empty afterwards instead of still holding the value emitted before the close. The value emitted
     * after the close is still dropped.
     */
    @Test
    public void testP9_activeMapMultiEmitterDropsValuesAfterBufferedClose() throws Exception {
        final CountDownLatch emitting = new CountDownLatch(1);
        final CountDownLatch resume = new CountDownLatch(1);
        final CountDownLatch finished = new CountDownLatch(1);
        final Seq<Integer, InterruptedException> mapped = Seq.<Integer, InterruptedException> of(0, 1).mapMulti((x, emit) -> {
            emit.accept(x);
            if (x == 1) {
                emitting.countDown();
                if (resume.await(10, TimeUnit.SECONDS)) {
                    emit.accept(2);
                    finished.countDown();
                }
            }
        });
        final List<?> original = (List<?>) readField(mapped.iteratorEx(), "buffer");
        try (Seq<Integer, InterruptedException> buffered = mapped.buffered()) {
            assertEquals(Integer.valueOf(0), buffered.iteratorEx().next());
            assertTrue(emitting.await(5, TimeUnit.SECONDS));
            buffered.close();
            resume.countDown();
            assertTrue(finished.await(5, TimeUnit.SECONDS));
            assertEquals(List.of(), original); // (round 10, P9) was List.of(1): the buffer used to be detached, not cleared
        } finally {
            resume.countDown();
        }
    }

    private static Object readField(final Object target, final String name) throws Exception {
        final java.lang.reflect.Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // P10
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testP10_resultsMatchStreamAndTheIteration() {
        final int[] sizes = { 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 1025, 5000 };

        for (final int n : sizes) {
            final List<Integer> l = range(0, n);

            for (final int inc : new int[] { 1, 2, 3, 4, 6, 3000 }) {
                for (final boolean inp : new boolean[] { false, true }) {
                    final String name = "n=" + n + " inc=" + inc + " inp=" + inp;
                    final List<String> pair = Stream.of(l).slidingMap(inc, inp, (a, b) -> a + "," + b).toList();
                    assertTerminals(pair, () -> seq(Src.walk(n)).slidingMap(inc, inp, (a, b) -> a + "," + b), "pair " + name);
                    final List<String> triple = Stream.of(l).slidingMap(inc, inp, (a, b, c) -> a + "," + b + "," + c).toList();
                    assertTerminals(triple, () -> seq(Src.walk(n)).slidingMap(inc, inp, (a, b, c) -> a + "," + b + "," + c), "triple " + name);
                }
            }
        }
    }

    @Test
    public void testP10_sourceIsNotAskedAgainAfterItsEnd() {
        for (final int inc : new int[] { 1, 2, 3, 6 }) {
            for (final boolean inp : new boolean[] { false, true }) {
                for (final int n : new int[] { 0, 1, 2, 3, 7 }) {
                    for (int form = 0; form < 2; form++) {
                        final Src src = Src.walk(n);
                        final Throwables.Iterator<String, RuntimeException> it = form == 0 ? seq(src).slidingMap(inc, inp, (a, b) -> a + "," + b).iteratorEx()
                                : seq(src).slidingMap(inc, inp, (a, b, c) -> a + "," + b + "," + c).iteratorEx();

                        while (it.hasNext()) {
                            it.next();
                        }

                        final long asked = src.hasNextCalls.get();
                        assertFalse(it.hasNext());
                        assertFalse(it.hasNext());
                        assertThrows(NoSuchElementException.class, it::next);
                        assertEquals(asked, src.hasNextCalls.get(), "inc=" + inc + " inp=" + inp + " n=" + n + " form=" + form);
                        assertEquals(n, src.nextCalls.get());
                    }
                }
            }
        }
    }

    @Test
    public void testP10_retryAfterAFailedReadDeliversTheSameWindows() {
        for (final int inc : new int[] { 1, 2, 3, 4, 6 }) {
            for (final boolean inp : new boolean[] { false, true }) {
                for (int form = 0; form < 2; form++) {
                    final List<String> expected = form == 0 ? Stream.of(range(0, 9)).slidingMap(inc, inp, (a, b) -> a + "," + b).toList()
                            : Stream.of(range(0, 9)).slidingMap(inc, inp, (a, b, c) -> a + "," + b + "," + c).toList();

                    for (int failAt = 1; failAt <= 9; failAt++) {
                        final Src src = Src.walk(9);
                        src.failAt = failAt;
                        final Throwables.Iterator<String, RuntimeException> it = form == 0 ? seq(src).slidingMap(inc, inp, (a, b) -> a + "," + b).iteratorEx()
                                : seq(src).slidingMap(inc, inp, (a, b, c) -> a + "," + b + "," + c).iteratorEx();
                        final List<String> out = new ArrayList<>();
                        int failures = 0;

                        for (int guard = 0; guard < 100; guard++) {
                            try {
                                if (!it.hasNext()) {
                                    break;
                                }

                                out.add(it.next());
                            } catch (final IllegalStateException e) {
                                failures++;
                            }
                        }

                        final String name = "inc=" + inc + " inp=" + inp + " form=" + form + " failAt=" + failAt;
                        assertEquals(expected, out, name);
                        assertTrue(failures <= 1, name);
                    }
                }
            }
        }
    }

    @Test
    public void testP10_closeEndsTheIterationAlsoWithAWindowKeptForARetry() {
        for (int form = 0; form < 2; form++) {
            final Src src = Src.walk(10);
            src.failAt = 2;
            final Seq<String, RuntimeException> s = form == 0 ? seq(src).slidingMap((a, b) -> a + "," + b)
                    : seq(src).slidingMap((a, b, c) -> a + "," + b + "," + c);
            final Throwables.Iterator<String, RuntimeException> it = s.iteratorEx();
            assertThrows(IllegalStateException.class, it::next); // the first element is kept for the retry
            s.close();
            assertFalse(it.hasNext());
            assertThrows(NoSuchElementException.class, it::next);
            assertEquals(2, src.nextCalls.get());

            // a gap pending when the sequence is closed is not skipped
            final Src src2 = Src.walk(100);
            final Seq<String, RuntimeException> s2 = seq(src2).slidingMap(10, false, (a, b) -> a + "," + b);
            final Throwables.Iterator<String, RuntimeException> it2 = s2.iteratorEx();
            assertEquals("0,1", it2.next());
            s2.close();
            assertFalse(it2.hasNext());
            assertEquals(2, src2.nextCalls.get());
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // P11
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testP11_closeOrderAndFailuresUnchanged() {
        final List<String> log = new ArrayList<>();
        final Seq<Integer, RuntimeException> s = Seq.<Integer, RuntimeException> of(1, 2, 3)
                .onClose(() -> log.add("src"))
                .map(x -> x)
                .onClose(() -> log.add("map"))
                .slidingMap((a, b) -> a)
                .onClose(() -> log.add("sliding"))
                .flatmap(x -> List.of(x))
                .onClose(() -> log.add("flatmap"))
                .skip(1)
                .onClose(() -> log.add("skip"))
                .top(1)
                .onClose(() -> log.add("top"));
        assertEquals(List.of(2), s.toList());
        assertEquals(List.of("src", "map", "sliding", "flatmap", "skip", "top"), log);
        s.close();
        assertEquals(6, log.size());

        log.clear();
        final RuntimeException a = new RuntimeException("a");
        final RuntimeException b = new RuntimeException("b");
        final RuntimeException c = new RuntimeException("c");
        final Seq<Integer, RuntimeException> failing = Seq.<Integer, RuntimeException> of(1).onClose(() -> {
            log.add("a");
            throw a;
        }).map(x -> x).onClose(() -> {
            log.add("b");
            throw b;
        }).slidingMap((x, y) -> x).onClose(() -> {
            log.add("c");
            throw c;
        });
        final RuntimeException thrown = assertThrows(RuntimeException.class, failing::close);
        assertSame(a, thrown);
        assertEquals(Arrays.asList(b, c), Arrays.asList(thrown.getSuppressed()));
        assertEquals(List.of("a", "b", "c"), log);
        failing.close();
        assertEquals(3, log.size());
    }

    @Test
    public void testP11_derivedCloseClosesEveryAncestorOnce() {
        final AtomicInteger closes = new AtomicInteger();
        final Seq<Integer, RuntimeException> source = Seq.<Integer, RuntimeException> of(1, 2, 3).onClose(closes::incrementAndGet);
        final Seq<Integer, RuntimeException> mapped = source.map(x -> x);
        final Seq<Integer, RuntimeException> sliding = mapped.slidingMap((x, y) -> x);
        final Seq<Integer, RuntimeException> skipped = sliding.skip(1);
        skipped.close();
        assertEquals(1, closes.get());
        assertThrows(IllegalStateException.class, source::count);
        assertThrows(IllegalStateException.class, mapped::count);
        assertThrows(IllegalStateException.class, sliding::count);
        source.close();
        mapped.close();
        assertEquals(1, closes.get());
    }

    @Test
    public void testP11_deepPipelineClosesIterativelyInOrder() {
        assertTimeoutPreemptively(Duration.ofSeconds(30), () -> {
            final List<Integer> log = new ArrayList<>();
            Seq<Integer, RuntimeException> s = Seq.<Integer, RuntimeException> of(1, 2, 3).onClose(() -> log.add(-1));

            for (int i = 0; i < 20_000; i++) {
                s = i % 3 == 0 ? s.map(x -> x) : i % 3 == 1 ? s.slidingMap((x, y) -> x) : s.skip(0);

                if (i % 1000 == 999) {
                    final int stage = i;
                    s = s.onClose(() -> log.add(stage));
                }
            }

            s.close();
            final List<Integer> expected = new ArrayList<>();
            expected.add(-1);

            for (int i = 999; i < 20_000; i += 1000) {
                expected.add(i);
            }

            assertEquals(expected, log);
        });
    }

    @Test
    public void testP11_concurrentClosesRunTheHandlersOnce() throws Exception {
        for (int round = 0; round < 200; round++) {
            final AtomicInteger runs = new AtomicInteger();
            final Seq<Integer, RuntimeException> s = Seq.<Integer, RuntimeException> of(1).onClose(runs::incrementAndGet).map(x -> x).skip(1);
            final CountDownLatch go = new CountDownLatch(1);
            final AtomicBoolean failed = new AtomicBoolean();
            final Thread[] threads = new Thread[4];

            for (int t = 0; t < threads.length; t++) {
                threads[t] = new Thread(() -> {
                    try {
                        go.await();
                        s.close();
                    } catch (final Throwable e) {
                        failed.set(true);
                    }
                });
                threads[t].start();
            }

            go.countDown();

            for (final Thread t : threads) {
                t.join(10_000);
            }

            assertFalse(failed.get());
            assertEquals(1, runs.get());
        }
    }

    @Test
    @Tag("slow-test")
    public void testP11_bytesPerDerivedStage() {
        // Seq.of(3 elements).map(..)^k.count(): the bytes of 7 more map stages, divided by 7. The base measured 288 (round
        // 10, P11: 256 now - one ParentCloseHandler instead of a method reference, an AtomicReference and a wrapper lambda
        // per stage).
        final Integer[] three = { 3, 1, 2 };
        final int reps = 20_000;
        double perStage = 0;

        for (int round = 0; round < 3; round++) {
            final long[] perPipeline = new long[9];

            for (final int k : new int[] { 1, 8 }) {
                long sum = 0;
                final long before = allocated();

                for (int i = 0; i < reps; i++) {
                    Seq<Integer, RuntimeException> q = Seq.<Integer, RuntimeException> of(three);

                    for (int j = 0; j < k; j++) {
                        q = q.map(x -> x);
                    }

                    sum += q.count();
                }

                perPipeline[k] = (allocated() - before) / reps;
                assertEquals(3L * reps, sum);
            }

            perStage = (perPipeline[8] - perPipeline[1]) / 7.0;
        }

        assertTrue(perStage < 272, "bytes per stage: " + perStage);
    }
}
