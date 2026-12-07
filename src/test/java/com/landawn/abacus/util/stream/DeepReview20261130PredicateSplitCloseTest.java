package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.Predicate;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Suppliers;

/**
 * Deep review 2026-11-30 (round 3, after close): the iterators of the iterator-backed
 * {@code Stream.split(Predicate[, Supplier | Collector])}, {@code Stream.splitAt(int | Predicate[, Collector])} and of the
 * sequential {@code Stream.slidingMap(..)} (pair and triple form) end when the stream is closed, as the ones of
 * {@code split(int, ..)} and {@code sliding(..)} do since round 2: an iterator obtained before {@code close()} reports no
 * further element - also when a boundary element, an open group or the elements of a failed read are pending -, reads
 * nothing more from the source, {@code count()} is 0 and {@code advance(n)} does nothing. Before, such an iterator kept
 * reading the closed source and emitting. For {@code splitAt} this is the two-part iterator of the returned stream; the
 * second part itself is the rest of the source as a stream and, like every iterator-backed stream, is not stopped by a
 * close. The array-backed streams are unchanged.
 */
public class DeepReview20261130PredicateSplitCloseTest extends TestBase {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    /** One chunking stage with the results it gives for the source 0, 1, .., len - 1. */
    private static final class Kind {
        final String name;
        final Function<Stream<Integer>, Stream<?>> stage;
        final IntFunction<List<Object>> expected;
        /** The most source elements one emitted element stands for (group size, window size or increment). */
        final int span;
        /** The gap the stage skips between two windows without a close check per element (0 for split). */
        final int gap;
        /** The thread number of the parallel variant: 1 for slidingMap, whose parallel implementation is another one. */
        final int threads;

        Kind(final String name, final Function<Stream<Integer>, Stream<?>> stage, final IntFunction<List<Object>> expected, final int span, final int gap,
                final int threads) {
            this.name = name;
            this.stage = stage;
            this.expected = expected;
            this.span = span;
            this.gap = gap;
            this.threads = threads;
        }

        Stream<?> on(final Iterator<Integer> source, final boolean parallel) {
            return stage.apply(parallel ? Stream.of(source).parallel(threads) : Stream.of(source));
        }

        @Override
        public String toString() {
            return name;
        }
    }

    /** split(Predicate, ..) with groups of {@code g} consecutive elements. */
    private static List<Kind> splitKinds(final int g) {
        final Predicate<Integer> p = x -> (x / g) % 2 == 0;
        final IntFunction<List<Object>> expected = len -> chunks(len, g);
        final List<Kind> ret = new ArrayList<>();
        ret.add(new Kind("split(pred/" + g + ")", s -> s.split(p), expected, g, 0, 2));
        ret.add(new Kind("split(pred/" + g + ", ofLinkedList)", s -> s.split(p, Suppliers.<Integer> ofLinkedList()), expected, g, 0, 2));
        ret.add(new Kind("split(pred/" + g + ", Collector)", s -> s.split(p, Collectors.<Integer> toList()), expected, g, 0, 2));
        return ret;
    }

    private static List<Kind> slidingMapKinds(final int increment) {
        final List<Kind> ret = new ArrayList<>();

        for (final boolean ignoreNotPaired : new boolean[] { false, true }) {
            final String args = "(" + increment + ", " + ignoreNotPaired + ")";
            ret.add(new Kind("slidingMap2" + args, s -> s.slidingMap(increment, ignoreNotPaired, (a, b) -> a + "," + b),
                    len -> windows(len, 2, increment, ignoreNotPaired), Math.max(2, increment), Math.max(0, increment - 2), 1));
            ret.add(new Kind("slidingMap3" + args, s -> s.slidingMap(increment, ignoreNotPaired, (a, b, c) -> a + "," + b + "," + c),
                    len -> windows(len, 3, increment, ignoreNotPaired), Math.max(3, increment), Math.max(0, increment - 3), 1));
        }

        return ret;
    }

    /** split(Predicate, ..), and slidingMap with an increment below, at and above the window size (short and long gap). */
    private static List<Kind> closeKinds() {
        final List<Kind> ret = new ArrayList<>();
        ret.addAll(splitKinds(3));
        ret.addAll(slidingMapKinds(1));
        ret.addAll(slidingMapKinds(2));
        ret.addAll(slidingMapKinds(3));
        ret.addAll(slidingMapKinds(6));
        ret.addAll(slidingMapKinds(3000));
        return ret;
    }

    /**
     * A source of 0, 1, 2, ... (len elements) that counts its reads and can run a hook before a read (which may throw:
     * the element is then not consumed) or in hasNext().
     */
    private static final class Source implements Iterator<Integer> {
        final AtomicInteger reads = new AtomicInteger();
        private final int len;
        private int next = 0;
        IntConsumer beforeRead = null;
        IntConsumer onHasNext = null;

        Source(final int len) {
            this.len = len;
        }

        @Override
        public boolean hasNext() {
            if (onHasNext != null) {
                onHasNext.accept(next);
            }

            return next < len;
        }

        @Override
        public Integer next() {
            if (next >= len) {
                throw new NoSuchElementException();
            }

            if (beforeRead != null) {
                beforeRead.accept(next);
            }

            reads.incrementAndGet();
            return next++;
        }

        /** Makes the read of element {@code index} fail once. */
        void failOnceAt(final int index) {
            final boolean[] failed = { false };

            beforeRead = i -> {
                if (i == index && !failed[0]) {
                    failed[0] = true;
                    throw new IllegalStateException("boom at " + index);
                }
            };
        }

        /** Runs {@code action} in the next call of hasNext(), once. */
        void onNextHasNext(final Runnable action) {
            final boolean[] fired = { false };

            onHasNext = i -> {
                if (!fired[0]) {
                    fired[0] = true;
                    action.run();
                }
            };
        }
    }

    private static List<Integer> range(final int from, final int to) {
        final List<Integer> ret = new ArrayList<>(Math.max(0, to - from));

        for (int i = from; i < to; i++) {
            ret.add(i);
        }

        return ret;
    }

    private static List<Object> chunks(final int len, final int size) {
        final List<Object> ret = new ArrayList<>();

        for (int from = 0; from < len; from += size) {
            ret.add(range(from, Math.min(len, from + size)));
        }

        return ret;
    }

    /**
     * The documented windows of 0 .. len-1 as "a,b[,c]": a window is emitted only if it holds an element no earlier
     * window held; a missing element is null, and with ignoreNotPaired a window that is not full is dropped.
     */
    private static List<Object> windows(final int len, final int windowSize, final int increment, final boolean ignoreNotPaired) {
        final List<Object> ret = new ArrayList<>();
        int consumed = 0;

        for (long start = 0; start < len; start += increment) {
            if ((start > 0 && increment < windowSize && consumed >= len) || (ignoreNotPaired && start + windowSize > len)) {
                break;
            }

            final StringBuilder sb = new StringBuilder();

            for (int i = 0; i < windowSize; i++) {
                sb.append(i == 0 ? "" : ",").append(start + i < len ? String.valueOf(start + i) : "null");
            }

            ret.add(sb.toString());
            consumed = (int) Math.min(len, start + windowSize);
        }

        return ret;
    }

    private static Object norm(final Object o) {
        return o instanceof Collection<?> c ? new ArrayList<>(c) : o;
    }

    private static List<Object> normAll(final Collection<?> c) {
        final List<Object> ret = new ArrayList<>(c.size());

        for (final Object o : c) {
            ret.add(norm(o));
        }

        return ret;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // split(Predicate, ..) and slidingMap: an iterator obtained before close()
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testIteratorObtainedBeforeCloseReportsNoFurtherElement() {
        for (final boolean parallel : new boolean[] { false, true }) {
            for (final boolean publicIterator : new boolean[] { false, true }) {
                for (final Kind kind : closeKinds()) {
                    final String msg = kind + ", parallel=" + parallel + ", iterator()=" + publicIterator;
                    final Source source = new Source(20_000);
                    final Stream<?> s = kind.on(source, parallel);
                    final Iterator<?> iter = publicIterator ? s.iterator() : s.iteratorEx();

                    assertTrue(iter.hasNext(), msg);
                    assertEquals(kind.expected.apply(20_000).get(0), norm(iter.next()), msg);
                    assertTrue(iter.hasNext(), msg);

                    final int readsBeforeClose = source.reads.get();
                    s.close();

                    assertFalse(iter.hasNext(), msg);
                    assertThrows(NoSuchElementException.class, iter::next, msg);
                    assertFalse(iter.hasNext(), msg);
                    assertEquals(readsBeforeClose, source.reads.get(), msg + ": the closed source was read");
                }
            }
        }
    }

    @Test
    public void testCountIsZeroAfterClose() {
        for (final boolean parallel : new boolean[] { false, true }) {
            for (final Kind kind : closeKinds()) {
                final String msg = kind + ", parallel=" + parallel;
                final Source source = new Source(20_000);
                final Stream<?> s = kind.on(source, parallel);
                final ObjIteratorEx<?> iter = s.iteratorEx();

                iter.next();
                final int readsBeforeClose = source.reads.get();
                s.close();

                assertEquals(0, iter.count(), msg);
                assertEquals(readsBeforeClose, source.reads.get(), msg + ": the closed source was read");
                assertFalse(iter.hasNext(), msg);
                assertEquals(0, iter.count(), msg);
            }
        }
    }

    @Test
    public void testAdvanceDoesNothingAfterClose() {
        for (final boolean parallel : new boolean[] { false, true }) {
            for (final Kind kind : closeKinds()) {
                final String msg = kind + ", parallel=" + parallel;
                final Source source = new Source(20_000);
                final Stream<?> s = kind.on(source, parallel);
                final ObjIteratorEx<?> iter = s.iteratorEx();

                iter.next();
                final int readsBeforeClose = source.reads.get();
                s.close();

                iter.advance(2);
                iter.advance(Long.MAX_VALUE);
                assertEquals(readsBeforeClose, source.reads.get(), msg + ": the closed source was read");
                assertFalse(iter.hasNext(), msg);
            }
        }
    }

    // An iterator that was never used before close() behaves the same (nothing is read at all).
    @Test
    public void testUntouchedIteratorAfterClose() {
        for (final Kind kind : closeKinds()) {
            final Source source = new Source(100);
            final Stream<?> s = kind.on(source, false);
            final ObjIteratorEx<?> iter = s.iteratorEx();
            s.close();

            assertFalse(iter.hasNext(), kind.name);
            assertEquals(0, iter.count(), kind.name);
            iter.advance(1);
            assertThrows(NoSuchElementException.class, iter::next, kind.name);
            assertEquals(0, source.reads.get(), kind.name);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // close() with pending state inside the stage
    // ---------------------------------------------------------------------------------------------------------------

    // split(Predicate): the element that ended the first group is kept for the second one, and it is the last element of
    // the source. The closed stage does not emit that pending group.
    @Test
    public void testSplitByPredicateWithAPendingBoundaryElement() {
        for (final Kind kind : splitKinds(3)) {
            final Source source = new Source(4);
            final Stream<?> s = kind.on(source, false);
            final ObjIteratorEx<?> iter = s.iteratorEx();

            assertEquals(range(0, 3), norm(iter.next()), kind.name);
            assertEquals(4, source.reads.get(), kind.name);
            assertTrue(iter.hasNext(), kind.name);

            s.close();

            assertFalse(iter.hasNext(), kind.name);
            assertEquals(0, iter.count(), kind.name);
            assertThrows(NoSuchElementException.class, iter::next, kind.name);
            assertEquals(4, source.reads.get(), kind.name);
        }
    }

    // split(Predicate): a failed next() leaves a group in progress, which a retry would continue (round 1). Once the
    // stream is closed there is no retry: the group is dropped.
    @Test
    public void testSplitByPredicateWithAnOpenGroupAfterAFailedCall() {
        for (final Kind kind : splitKinds(3)) {
            // the source fails
            final Source source = new Source(100);
            source.failOnceAt(2);
            final Stream<?> s = kind.on(source, false);
            final ObjIteratorEx<?> iter = s.iteratorEx();

            assertThrows(IllegalStateException.class, iter::next, kind.name);
            assertEquals(2, source.reads.get(), kind.name);
            assertTrue(iter.hasNext(), kind.name);

            s.close();

            assertFalse(iter.hasNext(), kind.name);
            assertThrows(NoSuchElementException.class, iter::next, kind.name);
            assertEquals(0, iter.count(), kind.name);
            assertEquals(2, source.reads.get(), kind.name);
        }

        // the predicate fails on the second element of the first group
        final boolean[] failed = { false };
        final Predicate<Integer> failing = x -> {
            if (x == 1 && !failed[0]) {
                failed[0] = true;
                throw new IllegalStateException("boom");
            }

            return x < 3;
        };

        final Source source = new Source(100);
        final Stream<List<Integer>> s = Stream.of(source).split(failing);
        final ObjIteratorEx<List<Integer>> iter = s.iteratorEx();

        assertThrows(IllegalStateException.class, iter::next);
        assertEquals(2, source.reads.get());
        assertTrue(iter.hasNext());
        s.close();
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(2, source.reads.get());
    }

    // slidingMap (without ignoreNotPaired): a next() whose read of the second/third element failed keeps the elements it
    // had read for its retry (round 1). Once the stream is closed there is no retry.
    @Test
    public void testSlidingMapWithKeptElementsAfterAFailedRead() {
        for (final int increment : new int[] { 1, 2, 3, 5 }) {
            for (int windowSize = 2; windowSize <= 3; windowSize++) {
                for (int failAt = 1; failAt < windowSize; failAt++) {
                    final String msg = "slidingMap" + windowSize + "(" + increment + ", false), failAt=" + failAt;
                    final Source source = new Source(100);
                    source.failOnceAt(failAt);
                    final Stream<String> s = windowSize == 2 ? Stream.of(source).slidingMap(increment, false, (a, b) -> a + "," + b)
                            : Stream.of(source).slidingMap(increment, false, (a, b, c) -> a + "," + b + "," + c);
                    final ObjIteratorEx<String> iter = s.iteratorEx();

                    assertThrows(IllegalStateException.class, iter::next, msg);
                    assertEquals(failAt, source.reads.get(), msg);
                    assertTrue(iter.hasNext(), msg);

                    s.close();

                    assertFalse(iter.hasNext(), msg);
                    assertThrows(NoSuchElementException.class, iter::next, msg);
                    assertEquals(0, iter.count(), msg);
                    iter.advance(1);
                    assertEquals(failAt, source.reads.get(), msg + ": the closed source was read");
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // close() while a group/window is being read
    // ---------------------------------------------------------------------------------------------------------------

    /** The number of source reads after the first and after the second next() of an iterator that is not closed. */
    private static int[] readsOfTheFirstTwo(final Kind kind) {
        final Source source = new Source(20_000);
        final Iterator<?> iter = kind.on(source, false).iteratorEx();
        iter.next();
        final int first = source.reads.get();
        iter.next();
        return new int[] { first, source.reads.get() };
    }

    // The stream is closed (by a callback of the source, on the pulling thread) while the second group/window is being
    // read: next() has no close check, so that group is completed and returned; nothing follows it.
    @Test
    public void testCloseWhileAGroupIsBeingRead() {
        for (final Kind kind : closeKinds()) {
            final int[] reads = readsOfTheFirstTwo(kind);
            final List<Object> expected = kind.expected.apply(20_000);
            final Source source = new Source(20_000);
            final Stream<?> s = kind.on(source, false);
            final ObjIteratorEx<?> iter = s.iteratorEx();

            // the last element that the second next() reads
            final int closeAt = reads[1] - 1;
            source.beforeRead = i -> {
                if (i == closeAt) {
                    s.close();
                }
            };

            assertEquals(expected.get(0), norm(iter.next()), kind.name);
            assertEquals(expected.get(1), norm(iter.next()), kind.name);
            assertEquals(reads[1], source.reads.get(), kind.name);

            assertFalse(iter.hasNext(), kind.name);
            assertEquals(0, iter.count(), kind.name);
            iter.advance(3);
            assertThrows(NoSuchElementException.class, iter::next, kind.name);
            assertEquals(reads[1], source.reads.get(), kind.name + ": the closed source was read");
        }
    }

    // The same, with close() called by another thread while the pulling thread is blocked in the source in the middle of
    // the second group/window (the latch makes the close visible to the pulling thread).
    @Test
    public void testCloseFromAnotherThreadWhileAGroupIsBeingRead() throws Exception {
        final ExecutorService executor = Executors.newSingleThreadExecutor();

        try {
            for (final Kind kind : closeKinds()) {
                final int[] reads = readsOfTheFirstTwo(kind);
                final List<Object> expected = kind.expected.apply(20_000);
                final Source source = new Source(20_000);
                final Stream<?> s = kind.on(source, false);
                final ObjIteratorEx<?> iter = s.iteratorEx();
                final CountDownLatch reached = new CountDownLatch(1);
                final CountDownLatch release = new CountDownLatch(1);
                final int blockAt = reads[1] - 1;

                source.beforeRead = i -> {
                    if (i == blockAt) {
                        reached.countDown();

                        try {
                            assertTrue(release.await(TIMEOUT.getSeconds(), TimeUnit.SECONDS));
                        } catch (final InterruptedException e) {
                            throw new IllegalStateException(e);
                        }
                    }
                };

                final Future<List<Object>> pulled = executor.submit(() -> {
                    final List<Object> ret = new ArrayList<>();
                    ret.add(norm(iter.next()));
                    ret.add(norm(iter.next())); // blocks in the source until the stream has been closed
                    ret.add(iter.hasNext());
                    ret.add(iter.count());
                    ret.add(source.reads.get());
                    return ret;
                });

                assertTrue(reached.await(TIMEOUT.getSeconds(), TimeUnit.SECONDS), kind.name);
                s.close();
                release.countDown();

                final List<Object> result = pulled.get(TIMEOUT.getSeconds(), TimeUnit.SECONDS);
                assertEquals(expected.get(0), result.get(0), kind.name);
                assertEquals(expected.get(1), result.get(1), kind.name);
                assertEquals(Boolean.FALSE, result.get(2), kind.name);
                assertEquals(0L, result.get(3), kind.name);
                assertEquals(reads[1], result.get(4), kind.name);
                assertEquals(reads[1], source.reads.get(), kind.name);
            }
        } finally {
            executor.shutdownNow();
        }
    }

    // The stream is closed by the source's hasNext() (an upstream callback) that the stage's own hasNext() calls: the
    // source says "more", the closed stage does not, and nothing is read (slidingMap with ignoreNotPaired used to read
    // the first element(s) of the window right there).
    @Test
    public void testCloseFromTheSourceHasNextOfAnUntouchedIterator() {
        for (final Kind kind : closeKinds()) {
            final Source source = new Source(20_000);
            final Stream<?> s = kind.on(source, false);
            final ObjIteratorEx<?> iter = s.iteratorEx();
            source.onNextHasNext(s::close);

            assertFalse(iter.hasNext(), kind.name);
            assertEquals(0, source.reads.get(), kind.name);
            assertEquals(0, iter.count(), kind.name);
            assertThrows(NoSuchElementException.class, iter::next, kind.name);
            assertEquals(0, source.reads.get(), kind.name);
        }
    }

    // The same after the first window of slidingMap. A short gap (increment > window size) is still skipped without a
    // check, a long one in steps of 1024 elements (round 1). (split(Predicate) does not ask the source there: the element
    // that ended the first group is pending.)
    @Test
    public void testCloseFromTheSourceHasNextAfterAWindow() {
        for (final Kind kind : closeKinds()) {
            if (!kind.name.startsWith("slidingMap")) {
                continue;
            }

            final Source source = new Source(20_000);
            final Stream<?> s = kind.on(source, false);
            final ObjIteratorEx<?> iter = s.iteratorEx();

            assertEquals(kind.expected.apply(20_000).get(0), iter.next(), kind.name);
            final int readsOfTheFirstWindow = source.reads.get();
            source.onNextHasNext(s::close);

            assertFalse(iter.hasNext(), kind.name);
            final int gapReads = source.reads.get() - readsOfTheFirstWindow;
            assertTrue(gapReads <= Math.min(kind.gap, 1024), kind.name + ": " + gapReads + " reads after close()");

            final int readsAfterClose = source.reads.get();
            assertEquals(0, iter.count(), kind.name);
            assertFalse(iter.hasNext(), kind.name);
            assertEquals(readsAfterClose, source.reads.get(), kind.name);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // a downstream stage that pulls the iterator on another thread
    // ---------------------------------------------------------------------------------------------------------------

    private static int awaitNoMoreReads(final AtomicInteger reads) throws InterruptedException {
        final long deadline = System.nanoTime() + TIMEOUT.toNanos();
        int last = reads.get();
        int stableFor = 0;

        while (stableFor < 10) {
            assertTrue(System.nanoTime() < deadline, "the source is still being read: " + last);
            Thread.sleep(20);
            final int now = reads.get();
            stableFor = now == last ? stableFor + 1 : 0;
            last = now;
        }

        return last;
    }

    private static Iterator<Integer> endless(final AtomicInteger reads) {
        return new Iterator<>() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public Integer next() {
                return reads.incrementAndGet();
            }
        };
    }

    // close() by the consumer of a downstream buffered() stops the producer thread: the endless source is read for the
    // elements consumed, the 4 buffered ones and the few in flight, and then no more.
    @Test
    public void testCloseFromTheConsumerOfABufferedStageStopsTheProducer() {
        final List<Kind> kinds = new ArrayList<>();
        kinds.addAll(splitKinds(8));
        kinds.addAll(slidingMapKinds(1));
        kinds.addAll(slidingMapKinds(3));
        kinds.addAll(slidingMapKinds(6));

        for (final Kind kind : kinds) {
            assertTimeoutPreemptively(TIMEOUT.multipliedBy(2), () -> {
                final AtomicInteger reads = new AtomicInteger();
                final Stream<?> s = kind.on(endless(reads), false).buffered(4);
                final Iterator<?> iter = s.iterator();

                for (int i = 0; i < 3; i++) {
                    iter.next();
                }

                s.close();

                final int total = awaitNoMoreReads(reads);
                // 3 consumed + 4 buffered + a few in flight, each at most kind.span source elements
                assertTrue(total <= 16 * kind.span, kind.name + ": " + total + " reads");
                assertFalse(iter.hasNext(), kind.name);
            }, kind.name);
        }
    }

    // The same with a parallel downstream stage, whose workers pull the iterator.
    @Test
    public void testCloseFromTheConsumerOfAParallelStageStopsTheWorkers() {
        final List<Kind> kinds = new ArrayList<>();
        kinds.addAll(splitKinds(8));
        kinds.addAll(slidingMapKinds(1));
        kinds.addAll(slidingMapKinds(6));

        for (final Kind kind : kinds) {
            assertTimeoutPreemptively(TIMEOUT.multipliedBy(2), () -> {
                final AtomicInteger reads = new AtomicInteger();
                final Stream<String> s = kind.on(endless(reads), false).parallel(2).map(String::valueOf);
                final Iterator<String> iter = s.iterator();

                for (int i = 0; i < 3; i++) {
                    iter.next();
                }

                s.close();

                // No bound is asserted here (how far the workers read ahead before close() depends on timing): the
                // endless source just has to come to rest, which awaitNoMoreReads fails on if it does not.
                assertTrue(awaitNoMoreReads(reads) >= 3, kind.name);
            }, kind.name);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // close handlers
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testCloseHandlersRunExactlyOnce() {
        for (final Kind kind : closeKinds()) {
            // mode 0: a terminal operation closes; 1: close() twice, nothing read; 2: iterator, close() twice, iterator again
            for (int mode = 0; mode < 3; mode++) {
                final String msg = kind + ", mode=" + mode;
                final AtomicInteger upstream = new AtomicInteger();
                final AtomicInteger downstream = new AtomicInteger();
                final List<String> order = new ArrayList<>();
                final Stream<Integer> src = Stream.of(new Source(50)).onClose(() -> {
                    upstream.incrementAndGet();
                    order.add("upstream");
                });
                final Stream<?> s = kind.stage.apply(src).onClose(() -> {
                    downstream.incrementAndGet();
                    order.add("downstream");
                });

                if (mode == 0) {
                    assertEquals(kind.expected.apply(50), normAll(s.toList()), msg);
                } else if (mode == 1) {
                    s.close();
                    s.close();
                } else {
                    final Iterator<?> iter = s.iterator();
                    iter.next();
                    s.close();
                    assertFalse(iter.hasNext(), msg);
                    s.close();
                    assertFalse(iter.hasNext(), msg);
                }

                assertEquals(1, upstream.get(), msg);
                assertEquals(1, downstream.get(), msg);
                assertEquals(2, order.size(), msg);
                assertThrows(IllegalStateException.class, src::count, msg);
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // a stream that is not closed early gives the results it gave
    // ---------------------------------------------------------------------------------------------------------------

    private static final int[] LENGTHS = { 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 16, 17, 24, 25 };

    private static void assertResults(final Kind kind, final int len) {
        final String msg = kind + ", len=" + len;
        final List<Object> expected = kind.expected.apply(len);
        final Integer[] a = range(0, len).toArray(new Integer[0]);

        // the reference agrees with the array-backed stream, whose code this round did not touch
        assertEquals(expected, normAll(kind.stage.apply(Stream.of(a)).toList()), msg);

        for (final boolean parallel : new boolean[] { false, true }) {
            final String m = msg + ", parallel=" + parallel;

            assertEquals(expected, normAll(kind.on(new Source(len), parallel).toList()), m);
            assertEquals(expected.size(), kind.on(new Source(len), parallel).count(), m);

            // hasNext()/next() by hand, with redundant hasNext() calls
            final Source source = new Source(len);
            final Stream<?> s = kind.on(source, parallel);
            final Iterator<?> iter = s.iterator();
            final List<Object> pulled = new ArrayList<>();

            while (iter.hasNext()) {
                assertTrue(iter.hasNext(), m);
                pulled.add(norm(iter.next()));
            }

            assertEquals(expected, pulled, m);
            assertEquals(len, source.reads.get(), m);
            assertThrows(NoSuchElementException.class, iter::next, m);
            s.close();
            assertFalse(iter.hasNext(), m);

            // skip (advance) and count after a partial read
            for (int skip = 1; skip <= 3; skip++) {
                final List<Object> rest = skip >= expected.size() ? new ArrayList<>() : expected.subList(skip, expected.size());
                assertEquals(rest, normAll(kind.on(new Source(len), parallel).skip(skip).toList()), m + ", skip=" + skip);
                assertEquals(rest.size(), kind.on(new Source(len), parallel).skip(skip).count(), m + ", skip=" + skip);

                final ObjIteratorEx<?> partial = kind.on(new Source(len), parallel).iteratorEx();
                int taken = 0;

                while (taken < skip && partial.hasNext()) {
                    partial.next();
                    taken++;
                }

                assertEquals(rest.size(), partial.count(), m + ", count after " + skip);
                assertFalse(partial.hasNext(), m);
            }
        }
    }

    @Test
    public void testSplitByPredicateResultsAreUnchanged() {
        for (final int groupSize : new int[] { 1, 2, 3, 4, 5, 8, 100 }) {
            for (final Kind kind : splitKinds(groupSize)) {
                for (final int len : LENGTHS) {
                    assertResults(kind, len);
                }
            }
        }

        assertTrue(Stream.of(new Source(5)).split(x -> x < 2, Suppliers.<Integer> ofLinkedList()).first().get() instanceof LinkedList);
        assertEquals(List.of("0,1", "2,3,4"),
                Stream.of(new Source(5)).split(x -> x < 2, Collectors.mapping((Integer i) -> String.valueOf(i), Collectors.joining(","))).toList());
    }

    @Test
    public void testSlidingMapResultsAreUnchanged() {
        for (int increment = 1; increment <= 7; increment++) {
            for (final Kind kind : slidingMapKinds(increment)) {
                for (final int len : LENGTHS) {
                    assertResults(kind, len);
                }
            }
        }

        // a gap longer than the interval of the close check of the gap skip
        for (final Kind kind : slidingMapKinds(1030)) {
            for (final int len : new int[] { 0, 1, 2, 3, 1029, 1030, 1031, 1032, 1033, 2060, 2061, 2062, 2063, 5000 }) {
                assertResults(kind, len);
            }
        }

        assertEquals(List.of("0,1", "1,2", "2,3"), Stream.of(new Source(4)).slidingMap((a, b) -> a + "," + b).toList());
        assertEquals(List.of("0,null"), Stream.of(new Source(1)).slidingMap((a, b) -> a + "," + b).toList());
        assertEquals(List.of("0,1,2", "1,2,3"), Stream.of(new Source(4)).slidingMap((a, b, c) -> a + "," + b + "," + c).toList());
        assertEquals(List.of("0,1,null"), Stream.of(new Source(2)).slidingMap((a, b, c) -> a + "," + b + "," + c).toList());
    }

    // Round 1: a failed next() (here the source fails once, at every position in turn) can be retried and continues the
    // same group/window; nothing is lost or duplicated.
    @Test
    public void testAFailedNextCanStillBeRetried() {
        final List<Kind> kinds = new ArrayList<>();
        kinds.addAll(splitKinds(1));
        kinds.addAll(splitKinds(3));

        for (int increment = 1; increment <= 5; increment++) {
            kinds.addAll(slidingMapKinds(increment));
        }

        for (final Kind kind : kinds) {
            for (final int len : new int[] { 1, 2, 3, 6, 7, 11 }) {
                final List<Object> expected = kind.expected.apply(len);

                for (int failAt = 0; failAt < len; failAt++) {
                    final String msg = kind + ", len=" + len + ", failAt=" + failAt;
                    final Source source = new Source(len);
                    source.failOnceAt(failAt);
                    final Iterator<?> iter = kind.on(source, false).iterator();
                    final List<Object> pulled = new ArrayList<>();
                    int failures = 0;

                    while (failures < 2) {
                        try {
                            if (!iter.hasNext()) {
                                break;
                            }

                            pulled.add(norm(iter.next()));
                        } catch (final IllegalStateException e) {
                            failures++;
                        }
                    }

                    assertEquals(1, failures, msg);
                    assertEquals(expected, pulled, msg);
                    assertEquals(len, source.reads.get(), msg);
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // splitAt
    // ---------------------------------------------------------------------------------------------------------------

    private interface SplitAt {
        Stream<Stream<Integer>> apply(Stream<Integer> s, int position);
    }

    private static final String[] SPLIT_AT_NAMES = { "splitAt(int)", "splitAt(Predicate)" };

    private static final SplitAt[] SPLIT_AT = { (s, position) -> s.splitAt(position), (s, position) -> s.splitAt(x -> x >= position) };

    /** The elements splitAt has read from the source once the first part (5 elements) has been emitted. */
    private static int readsOfTheHead(final int kind) {
        return kind == 0 ? 5 : 6; // splitAt(Predicate) has read the element that starts the second part
    }

    // The iterator of the returned (outer) stream, obtained before close(): no part is emitted after it, nothing is read.
    @Test
    public void testSplitAtOuterIteratorAfterClose() {
        for (int k = 0; k < SPLIT_AT.length; k++) {
            for (final boolean parallel : new boolean[] { false, true }) {
                final String msg = SPLIT_AT_NAMES[k] + ", parallel=" + parallel;

                // never used before close()
                final AtomicInteger closed = new AtomicInteger();
                Source source = new Source(100);
                Stream<Integer> src = (parallel ? Stream.of(source).parallel(2) : Stream.of(source)).onClose(closed::incrementAndGet);
                Stream<Stream<Integer>> s = SPLIT_AT[k].apply(src, 5);
                ObjIteratorEx<Stream<Integer>> iter = s.iteratorEx();
                s.close();

                assertEquals(1, closed.get(), msg);
                assertFalse(iter.hasNext(), msg);
                assertEquals(0, iter.count(), msg);
                iter.advance(1);
                iter.advance(2);
                assertThrows(NoSuchElementException.class, iter::next, msg);
                assertEquals(0, source.reads.get(), msg);

                // closed after the first part, which is a materialized array; the second part is not emitted (for
                // splitAt(Predicate) its first element is pending)
                closed.set(0);
                source = new Source(100);
                src = (parallel ? Stream.of(source).parallel(2) : Stream.of(source)).onClose(closed::incrementAndGet);
                s = SPLIT_AT[k].apply(src, 5);
                iter = s.iteratorEx();

                final Stream<Integer> head = iter.next();
                assertTrue(iter.hasNext(), msg);
                assertEquals(readsOfTheHead(k), source.reads.get(), msg);
                s.close();

                assertEquals(1, closed.get(), msg);
                assertFalse(iter.hasNext(), msg);
                assertEquals(0, iter.count(), msg);
                iter.advance(1);
                assertThrows(NoSuchElementException.class, iter::next, msg);
                assertEquals(readsOfTheHead(k), source.reads.get(), msg + ": the closed source was read");
                assertEquals(range(0, 5), head.sequential().toList(), msg);
                assertEquals(1, closed.get(), msg);
            }
        }
    }

    // The same through the Collector overloads, whose stream maps the two parts.
    @Test
    public void testSplitAtWithCollectorAfterClose() {
        for (int k = 0; k < 2; k++) {
            final Source source = new Source(100);
            final Stream<List<Integer>> s = k == 0 ? Stream.of(source).splitAt(5, Collectors.<Integer> toList())
                    : Stream.of(source).splitAt(x -> x >= 5, Collectors.<Integer> toList());
            final Iterator<List<Integer>> iter = s.iterator();

            assertEquals(range(0, 5), iter.next(), SPLIT_AT_NAMES[k]);
            assertTrue(iter.hasNext(), SPLIT_AT_NAMES[k]);
            s.close();

            assertFalse(iter.hasNext(), SPLIT_AT_NAMES[k]);
            assertThrows(NoSuchElementException.class, iter::next, SPLIT_AT_NAMES[k]);
            assertEquals(readsOfTheHead(k), source.reads.get(), SPLIT_AT_NAMES[k]);
        }
    }

    // Unchanged: the second part is the rest of the source as a stream. Like the iterator of every iterator-backed stream
    // (Stream.of(iterator) itself, map, filter, ..), an iterator of it obtained before its close keeps delivering the
    // source's elements afterwards; the close only runs the close handlers, once.
    @Test
    public void testSplitAtSecondPartIsNotStoppedByItsClose() {
        for (int k = 0; k < SPLIT_AT.length; k++) {
            for (final boolean parallel : new boolean[] { false, true }) {
                for (final boolean publicIterator : new boolean[] { false, true }) {
                    final String msg = SPLIT_AT_NAMES[k] + ", parallel=" + parallel + ", iterator()=" + publicIterator;
                    final AtomicInteger closed = new AtomicInteger();
                    final Source source = new Source(100);
                    final Stream<Integer> src = (parallel ? Stream.of(source).parallel(2) : Stream.of(source)).onClose(closed::incrementAndGet);
                    final Iterator<Stream<Integer>> parts = SPLIT_AT[k].apply(src, 5).iteratorEx();
                    parts.next();
                    final Stream<Integer> tail = parts.next();
                    final Iterator<Integer> iter = publicIterator ? tail.iterator() : tail.iteratorEx();

                    assertEquals(5, iter.next().intValue(), msg);
                    assertEquals(6, iter.next().intValue(), msg);
                    assertEquals(0, closed.get(), msg);

                    tail.close();
                    tail.close();

                    assertEquals(1, closed.get(), msg);
                    assertTrue(iter.hasNext(), msg);
                    final List<Integer> rest = new ArrayList<>();

                    while (iter.hasNext()) {
                        rest.add(iter.next());
                    }

                    assertEquals(range(7, 100), rest, msg);
                    assertEquals(100, source.reads.get(), msg);
                    assertEquals(1, closed.get(), msg);
                }
            }

            // an iterator that was not used before the close, and the bulk count
            final Source source = new Source(100);
            final Iterator<Stream<Integer>> parts = SPLIT_AT[k].apply(Stream.of(source), 5).iterator();
            parts.next();
            final Stream<Integer> tail = parts.next();
            final ObjIteratorEx<Integer> iter = tail.iteratorEx();
            tail.close();

            assertTrue(iter.hasNext(), SPLIT_AT_NAMES[k]);
            assertEquals(5, iter.next().intValue(), SPLIT_AT_NAMES[k]);
            assertEquals(94, iter.count(), SPLIT_AT_NAMES[k]);
            assertEquals(100, source.reads.get(), SPLIT_AT_NAMES[k]);
        }
    }

    // Unchanged as well: once the second part has been pulled it has taken the source's close handlers over, so closing
    // the outer stream (here by its terminal operation, then by close()) neither closes the source nor stops the second
    // part.
    @Test
    public void testSplitAtSecondPartIsNotStoppedByTheCloseOfTheOuterStream() {
        for (int k = 0; k < SPLIT_AT.length; k++) {
            for (final boolean parallel : new boolean[] { false, true }) {
                final String msg = SPLIT_AT_NAMES[k] + ", parallel=" + parallel;
                final AtomicInteger closed = new AtomicInteger();
                Source source = new Source(20);
                Stream<Integer> src = (parallel ? Stream.of(source).parallel(2) : Stream.of(source)).onClose(closed::incrementAndGet);
                final List<Stream<Integer>> list = SPLIT_AT[k].apply(src, 5).sequential().toList();

                assertEquals(2, list.size(), msg);
                assertEquals(0, closed.get(), msg);
                assertEquals(range(0, 5), list.get(0).sequential().toList(), msg);
                assertEquals(range(5, 20), list.get(1).sequential().toList(), msg);
                assertEquals(1, closed.get(), msg);

                closed.set(0);
                source = new Source(20);
                src = (parallel ? Stream.of(source).parallel(2) : Stream.of(source)).onClose(closed::incrementAndGet);
                final Stream<Stream<Integer>> s = SPLIT_AT[k].apply(src, 5);
                final Iterator<Stream<Integer>> parts = s.iterator();
                parts.next();
                final Stream<Integer> tail = parts.next();
                final Iterator<Integer> iter = tail.iterator();
                s.close();

                assertEquals(0, closed.get(), msg);
                assertFalse(parts.hasNext(), msg);
                assertTrue(iter.hasNext(), msg);
                assertEquals(5, iter.next().intValue(), msg);
                assertTrue(iter.hasNext(), msg);

                tail.close();
                assertEquals(1, closed.get(), msg);
                assertTrue(iter.hasNext(), msg);
                assertEquals(6, iter.next().intValue(), msg);
            }
        }
    }

    // The outer stream is closed by a callback of the source while the first part is being read: next() has no close
    // check, so the part is completed and returned; the second part is not emitted.
    @Test
    public void testSplitAtCloseWhileTheFirstPartIsBeingRead() {
        for (int k = 0; k < SPLIT_AT.length; k++) {
            final Source source = new Source(100);
            final Stream<Stream<Integer>> s = SPLIT_AT[k].apply(Stream.of(source), 5);
            final ObjIteratorEx<Stream<Integer>> iter = s.iteratorEx();
            source.beforeRead = i -> {
                if (i == 2) {
                    s.close();
                }
            };

            assertEquals(range(0, 5), iter.next().toList(), SPLIT_AT_NAMES[k]);
            assertEquals(readsOfTheHead(k), source.reads.get(), SPLIT_AT_NAMES[k]);
            assertFalse(iter.hasNext(), SPLIT_AT_NAMES[k]);
            assertEquals(0, iter.count(), SPLIT_AT_NAMES[k]);
            assertThrows(NoSuchElementException.class, iter::next, SPLIT_AT_NAMES[k]);
            assertEquals(readsOfTheHead(k), source.reads.get(), SPLIT_AT_NAMES[k]);
        }
    }

    @Test
    public void testSplitAtCloseHandlersRunExactlyOnce() {
        for (int k = 0; k < SPLIT_AT.length; k++) {
            // mode 0: the parts are consumed in place; 1: close() twice, nothing read; 2: only the first part is pulled;
            // 3: both parts pulled, second part closed first; 4: both parts pulled, outer stream closed first
            for (int mode = 0; mode < 5; mode++) {
                final String msg = SPLIT_AT_NAMES[k] + ", mode=" + mode;
                final AtomicInteger upstream = new AtomicInteger();
                final AtomicInteger downstream = new AtomicInteger();
                final Stream<Integer> src = Stream.of(new Source(50)).onClose(upstream::incrementAndGet);
                final Stream<Stream<Integer>> s = SPLIT_AT[k].apply(src, 5).onClose(downstream::incrementAndGet);

                if (mode == 0) {
                    final List<List<Integer>> parts = new ArrayList<>();
                    s.forEach(part -> parts.add(part.toList()));
                    assertEquals(List.of(range(0, 5), range(5, 50)), parts, msg);
                } else if (mode == 1) {
                    s.close();
                    s.close();
                } else if (mode == 2) {
                    final Iterator<Stream<Integer>> iter = s.iterator();
                    iter.next();
                    s.close();
                    assertFalse(iter.hasNext(), msg);
                    s.close();
                } else {
                    final Iterator<Stream<Integer>> iter = s.iterator();
                    iter.next();
                    final Stream<Integer> tail = iter.next();

                    if (mode == 3) {
                        tail.close();
                        assertEquals(1, upstream.get(), msg);
                        assertEquals(0, downstream.get(), msg);
                        s.close();
                    } else {
                        s.close();
                        assertEquals(0, upstream.get(), msg);
                        assertEquals(1, downstream.get(), msg);
                        tail.close();
                    }

                    tail.close();
                    s.close();
                }

                assertEquals(1, upstream.get(), msg);
                assertEquals(1, downstream.get(), msg);
                assertThrows(IllegalStateException.class, src::count, msg);
            }
        }
    }

    @Test
    public void testSplitAtResultsAreUnchanged() {
        for (int len = 0; len <= 12; len++) {
            final Integer[] a = range(0, len).toArray(new Integer[0]);

            for (int position = 0; position <= len + 2; position++) {
                final int n = len;
                final int at = Math.min(position, len);
                final int pos = position;
                final List<Integer> head = range(0, at);
                final List<Integer> tail = range(at, len);
                final List<List<Integer>> expected = List.of(head, tail);

                for (int k = 0; k < SPLIT_AT.length; k++) {
                    final SplitAt splitAt = SPLIT_AT[k];

                    // the array-backed stream, whose behaviour this round did not change
                    final List<List<Integer>> ofArray = new ArrayList<>();
                    splitAt.apply(Stream.of(a), pos).forEach(part -> ofArray.add(part.toList()));
                    assertEquals(expected, ofArray, SPLIT_AT_NAMES[k] + ", array, len=" + len + ", position=" + position);

                    for (final boolean parallel : new boolean[] { false, true }) {
                        final String msg = SPLIT_AT_NAMES[k] + ", len=" + len + ", position=" + position + ", parallel=" + parallel;
                        final Function<Source, Stream<Stream<Integer>>> stream = source -> splitAt
                                .apply(parallel ? Stream.of(source).parallel(2) : Stream.of(source), pos);

                        // both parts through the iterator, with redundant hasNext() calls
                        Source source = new Source(n);
                        Iterator<Stream<Integer>> parts = stream.apply(source).iterator();
                        assertTrue(parts.hasNext(), msg);
                        assertTrue(parts.hasNext(), msg);
                        assertEquals(head, parts.next().sequential().toList(), msg);
                        assertTrue(parts.hasNext(), msg);
                        final Iterator<Integer> tailIter = parts.next().iterator();
                        assertFalse(parts.hasNext(), msg);
                        assertThrows(NoSuchElementException.class, parts::next, msg);
                        final List<Integer> pulled = new ArrayList<>();

                        while (tailIter.hasNext()) {
                            assertTrue(tailIter.hasNext(), msg);
                            pulled.add(tailIter.next());
                        }

                        assertEquals(tail, pulled, msg);
                        assertEquals(n, source.reads.get(), msg);

                        // consumed in place, and the two-element count
                        final List<List<Integer>> inPlace = new ArrayList<>();
                        stream.apply(new Source(n)).sequential().forEach(part -> inPlace.add(part.sequential().toList()));
                        assertEquals(expected, inPlace, msg);

                        source = new Source(n);
                        assertEquals(2, stream.apply(source).count(), msg);
                        assertEquals(n, source.reads.get(), msg);

                        // the first part skipped
                        final ObjIteratorEx<Stream<Integer>> skipped = stream.apply(new Source(n)).iteratorEx();
                        skipped.advance(1);
                        assertEquals(tail, skipped.next().sequential().toList(), msg);
                        assertFalse(skipped.hasNext(), msg);

                        source = new Source(n);
                        final ObjIteratorEx<Stream<Integer>> skippedBoth = stream.apply(source).iteratorEx();
                        skippedBoth.advance(2);
                        assertFalse(skippedBoth.hasNext(), msg);
                        assertEquals(0, skippedBoth.count(), msg);
                        assertEquals(n, source.reads.get(), msg);

                        // bulk operations of the second part
                        parts = stream.apply(new Source(n)).iterator();
                        parts.next();
                        assertEquals(tail.size(), parts.next().count(), msg);

                        parts = stream.apply(new Source(n)).iterator();
                        parts.next();
                        assertEquals(tail.subList(Math.min(2, tail.size()), tail.size()), parts.next().sequential().skip(2).toList(), msg);

                        parts = stream.apply(new Source(n)).iterator();
                        parts.next();
                        assertEquals(Math.max(0, tail.size() - 2), parts.next().skip(2).count(), msg);

                        parts = stream.apply(new Source(n)).iterator();
                        parts.next();
                        assertArrayEquals(tail.toArray(), parts.next().sequential().toArray(), msg);

                        final ObjIteratorEx<Stream<Integer>> exParts = stream.apply(new Source(n)).iteratorEx();
                        exParts.next();
                        final ObjIteratorEx<Integer> exTail = exParts.next().iteratorEx();
                        exTail.advance(1);
                        assertEquals(Math.max(0, tail.size() - 1), exTail.count(), msg);
                        assertFalse(exTail.hasNext(), msg);

                        // the Collector overloads
                        final Stream<Integer> src = parallel ? Stream.of(new Source(n)).parallel(2) : Stream.of(new Source(n));
                        assertEquals(expected, k == 0 ? src.splitAt(pos, Collectors.<Integer> toList()).toList()
                                : src.splitAt(x -> x >= pos, Collectors.<Integer> toList()).toList(), msg);
                    }

                    // a collection source, whose iterator has bulk toList()/toArray()/count()
                    final String msg = SPLIT_AT_NAMES[k] + ", collection, len=" + len + ", position=" + position;
                    final List<List<Integer>> ofCollection = new ArrayList<>();
                    splitAt.apply(Stream.of(range(0, n)), pos).forEach(part -> ofCollection.add(part.toList()));
                    assertEquals(expected, ofCollection, msg);

                    Iterator<Stream<Integer>> parts = splitAt.apply(Stream.of(range(0, n)), pos).iterator();
                    parts.next();
                    assertArrayEquals(tail.toArray(), parts.next().toArray(), msg);

                    parts = splitAt.apply(Stream.of(range(0, n)), pos).iterator();
                    parts.next();
                    assertEquals(tail.size(), parts.next().count(), msg);
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // unchanged: the array-backed streams hold no resource and are not stopped by close()
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testArrayBackedStreamsAreNotStoppedByClose() {
        final Integer[] a = range(0, 20).toArray(new Integer[0]);

        final List<Kind> kinds = new ArrayList<>();
        kinds.addAll(splitKinds(3));
        kinds.addAll(slidingMapKinds(1));
        kinds.addAll(slidingMapKinds(2));
        kinds.addAll(slidingMapKinds(5));

        for (final Kind kind : kinds) {
            final List<Object> expected = kind.expected.apply(20);
            final Stream<?> s = kind.stage.apply(Stream.of(a));
            final Iterator<?> iter = s.iterator();
            final List<Object> pulled = new ArrayList<>();
            pulled.add(norm(iter.next()));
            s.close();

            while (iter.hasNext()) {
                pulled.add(norm(iter.next()));
            }

            assertEquals(expected, pulled, kind.name);
        }

        for (int k = 0; k < SPLIT_AT.length; k++) {
            // the outer iterator
            final AtomicInteger closed = new AtomicInteger();
            Stream<Stream<Integer>> s = SPLIT_AT[k].apply(Stream.of(a).onClose(closed::incrementAndGet), 5);
            Iterator<Stream<Integer>> parts = s.iterator();
            assertEquals(range(0, 5), parts.next().toList(), SPLIT_AT_NAMES[k]);
            s.close();
            assertEquals(1, closed.get(), SPLIT_AT_NAMES[k]);
            assertTrue(parts.hasNext(), SPLIT_AT_NAMES[k]);
            assertEquals(range(5, 20), parts.next().toList(), SPLIT_AT_NAMES[k]);
            assertFalse(parts.hasNext(), SPLIT_AT_NAMES[k]);

            // the iterator of the second part
            closed.set(0);
            s = SPLIT_AT[k].apply(Stream.of(a).onClose(closed::incrementAndGet), 5);
            parts = s.iterator();
            parts.next();
            final Stream<Integer> tail = parts.next();
            final Iterator<Integer> iter = tail.iterator();
            assertEquals(5, iter.next().intValue(), SPLIT_AT_NAMES[k]);
            tail.close();
            assertEquals(1, closed.get(), SPLIT_AT_NAMES[k]);

            final List<Integer> rest = new ArrayList<>();

            while (iter.hasNext()) {
                rest.add(iter.next());
            }

            assertEquals(range(6, 20), rest, SPLIT_AT_NAMES[k]);
        }
    }
}
