package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.ref.WeakReference;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.IntConsumer;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.stream.Stream;

/**
 * Tests for round 9 of the deep review 2026-11-30 (audit group 2, the after-close behaviour of {@code Seq} aligned with
 * the iterator-backed {@code Stream}):
 * <ul>
 * <li>B1: an iterator of {@code top(..)}, {@code takeLast(..)}/{@code last(..)} or {@code skipLast(..)} obtained before
 * {@code close()} reports no further element and reads the source no more; a fill in progress stops (at once on the
 * reading thread, within 1024 pulls for a close from another thread); the buffer is released.</li>
 * <li>B2: a traversal that first looks at the source after {@code close()} runs no {@code ifEmpty(..)} action, delivers
 * no {@code appendIfEmpty(..)} fallback (the supplier is not invoked) and no element of a non-empty source;
 * {@code appendIfEmpty(Supplier)} also stops a traversal under way.</li>
 * <li>B4: {@code top(..)}/{@code takeLast(..)} resume a fill that failed on a source failure (they used to report an
 * empty result on the retry).</li>
 * </ul>
 */
public class DeepReview20261130SeqAfterCloseTest extends TestBase {

    /**
     * A source of {@code 0 .. size - 1} that counts its calls and runs {@code onRead} (if set) with the index of each
     * element it delivers, after counting it.
     */
    private static final class Source implements Iterator<Integer> {
        private final long size;
        private long next = 0;
        final AtomicLong reads = new AtomicLong();
        final AtomicInteger hasNextCalls = new AtomicInteger();
        IntConsumer onRead;

        Source(final long size) {
            this.size = size;
        }

        @Override
        public boolean hasNext() {
            hasNextCalls.incrementAndGet();
            return next < size;
        }

        @Override
        public Integer next() {
            if (next >= size) {
                throw new NoSuchElementException();
            }

            final int i = (int) next++;
            reads.incrementAndGet();

            if (onRead != null) {
                onRead.accept(i);
            }

            return i;
        }
    }

    /**
     * Yields 1, 2, 3, ...; the {@code failAtCall}-th next() throws once (consuming nothing). After that failure the
     * source ends once {@code endAfterFailure} more elements were returned. (As g099FailingNext of IteratorStreamTest.)
     */
    private static Iterator<Integer> failingNext(final int failAtCall, final int endAfterFailure) {
        return new Iterator<>() {
            private int value = 1;
            private int calls = 0;
            private int afterFailure = -1;

            @Override
            public boolean hasNext() {
                return afterFailure < 0 || afterFailure < endAfterFailure;
            }

            @Override
            public Integer next() {
                if (++calls == failAtCall) {
                    afterFailure = 0;
                    throw new IllegalStateException("read failed");
                }

                if (afterFailure >= 0) {
                    afterFailure++;
                }

                return value++;
            }
        };
    }

    /** The values 0 .. size - 1 in a scrambled order; the {@code failAt}-th call of next() (or of hasNext()) throws once. */
    private static Iterator<Integer> failingOnce(final int size, final int failAt, final boolean inHasNext) {
        return new Iterator<>() {
            private int i = 0;
            private int calls = 0;
            private boolean failed = false;

            @Override
            public boolean hasNext() {
                if (inHasNext && !failed && ++calls == failAt) {
                    failed = true;
                    throw new IllegalStateException("source failure");
                }

                return i < size;
            }

            @Override
            public Integer next() {
                if (i >= size) {
                    throw new NoSuchElementException();
                }

                if (!inHasNext && !failed && ++calls == failAt) {
                    failed = true;
                    throw new IllegalStateException("source failure");
                }

                return (int) ((i++ * 7919L) % size);
            }
        };
    }

    private static <T> List<T> drain(final Throwables.Iterator<T, RuntimeException> it) {
        final List<T> result = new ArrayList<>();

        while (it.hasNext()) {
            result.add(it.next());
        }

        return result;
    }

    private static <T> List<T> drainWithRetries(final Throwables.Iterator<T, RuntimeException> it, final int maxFailures) {
        final List<T> result = new ArrayList<>();
        int failures = 0;

        while (true) {
            try {
                if (!it.hasNext()) {
                    return result;
                }

                result.add(it.next());
            } catch (final IllegalStateException e) {
                if (++failures > maxFailures) {
                    throw e;
                }
            }
        }
    }

    private static <T> void assertStopped(final Throwables.Iterator<T, RuntimeException> it, final String name) {
        assertFalse(it.hasNext(), name);
        assertThrows(NoSuchElementException.class, it::next, name);
        assertFalse(it.hasNext(), name);
        assertEquals(0, it.count(), name);
    }

    /** The stages of B1: they buffer elements and stop after close(). */
    private static Map<String, Function<Seq<Integer, RuntimeException>, Seq<Integer, RuntimeException>>> bufferingStages() {
        final Map<String, Function<Seq<Integer, RuntimeException>, Seq<Integer, RuntimeException>>> m = new LinkedHashMap<>();
        m.put("top(2)", s -> s.top(2));
        m.put("top(2, reverseOrder)", s -> s.top(2, Comparator.reverseOrder()));
        m.put("takeLast(2)", s -> s.takeLast(2));
        m.put("last(2)", s -> s.last(2));
        m.put("skipLast(2)", s -> s.skipLast(2));
        return m;
    }

    private static Seq<Integer, RuntimeException> sortedSeq(final Iterator<Integer> source, final Comparator<Integer> cmp) {
        // A sequence flagged as sorted by cmp, so that top(n, cmp) takes the sorted-tail path (a ring buffer).
        return new Seq<>(Throwables.Iterator.<Integer, RuntimeException> of(source), true, cmp, null);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // B1
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testB1_iteratorObtainedBeforeClose_firstAskedAfterClose_readsNothing() {
        for (final Map.Entry<String, Function<Seq<Integer, RuntimeException>, Seq<Integer, RuntimeException>>> e : bufferingStages().entrySet()) {
            final Source src = new Source(10);
            final AtomicInteger upstreamClosed = new AtomicInteger();
            final Seq<Integer, RuntimeException> s = e.getValue().apply(Seq.<Integer, RuntimeException> of(src).onClose(upstreamClosed::incrementAndGet));
            final Throwables.Iterator<Integer, RuntimeException> it = s.iteratorEx();

            s.close();

            assertStopped(it, e.getKey());
            assertEquals(0, src.reads.get(), e.getKey());
            assertEquals(0, src.hasNextCalls.get(), e.getKey());
            assertEquals(1, upstreamClosed.get(), e.getKey());
        }

        // the sorted-tail path of top(n, comparator)
        final Comparator<Integer> cmp = Comparator.naturalOrder();
        final Source src = new Source(10);
        final Seq<Integer, RuntimeException> s = sortedSeq(src, cmp).top(2, cmp);
        final Throwables.Iterator<Integer, RuntimeException> it = s.iteratorEx();
        s.close();
        assertStopped(it, "sorted top");
        assertEquals(0, src.reads.get());
    }

    @Test
    public void testB1_closeAfterTheFirstElement_reportsNoFurtherElement() {
        for (final Map.Entry<String, Function<Seq<Integer, RuntimeException>, Seq<Integer, RuntimeException>>> e : bufferingStages().entrySet()) {
            final Source src = new Source(10);
            final Seq<Integer, RuntimeException> s = e.getValue().apply(Seq.<Integer, RuntimeException> of(src));
            final Throwables.Iterator<Integer, RuntimeException> it = s.iteratorEx();

            assertTrue(it.hasNext(), e.getKey());
            it.next();
            final long readsBeforeClose = src.reads.get();

            s.close();

            assertStopped(it, e.getKey());
            assertEquals(readsBeforeClose, src.reads.get(), e.getKey());
        }
    }

    @Test
    public void testB1_closeFromAnUpstreamCallback_stopsTheFillAtOnce() {
        for (final Map.Entry<String, Function<Seq<Integer, RuntimeException>, Seq<Integer, RuntimeException>>> e : bufferingStages().entrySet()) {
            final Source src = new Source(100);
            final AtomicReference<Seq<Integer, RuntimeException>> holder = new AtomicReference<>();
            final AtomicInteger upstreamClosed = new AtomicInteger();
            final Seq<Integer, RuntimeException> s = e.getValue()
                    .apply(Seq.<Integer, RuntimeException> of(src).onClose(upstreamClosed::incrementAndGet).onEach(x -> {
                        if (x == 5) {
                            holder.get().close();
                        }
                    }));
            holder.set(s);
            final Throwables.Iterator<Integer, RuntimeException> it = s.iteratorEx();

            final List<Integer> emitted = drain(it);

            // The element whose callback closed the sequence is the last one read: the fill stops before the next.
            assertEquals(6, src.reads.get(), e.getKey());
            assertEquals(1, upstreamClosed.get(), e.getKey());

            if (e.getKey().startsWith("skipLast")) {
                // per element: the next() in progress when the close came completes, then nothing more is emitted
                assertEquals(Arrays.asList(0, 1, 2, 3), emitted, e.getKey());
            } else {
                assertEquals(Collections.emptyList(), emitted, e.getKey());
            }

            assertStopped(it, e.getKey());
            assertEquals(6, src.reads.get(), e.getKey());
        }

        // the sorted-tail path of top(n, comparator)
        final Comparator<Integer> cmp = Comparator.naturalOrder();
        final Source src = new Source(100);
        final AtomicReference<Seq<Integer, RuntimeException>> holder = new AtomicReference<>();
        src.onRead = i -> {
            if (i == 5) {
                holder.get().close();
            }
        };
        final Seq<Integer, RuntimeException> s = sortedSeq(src, cmp).top(2, cmp);
        holder.set(s);
        assertEquals(Collections.emptyList(), drain(s.iteratorEx()));
        assertEquals(6, src.reads.get());
    }

    @Test
    public void testB1_closeFromUpstreamHasNext_skipLastReportsTheEnd() {
        // The source's own hasNext() closes the pipeline (once the buffer is filled) and reports another element.
        final AtomicReference<Seq<Integer, RuntimeException>> holder = new AtomicReference<>();
        final AtomicInteger reads = new AtomicInteger();
        final Iterator<Integer> src = new Iterator<>() {
            private int i = 0;

            @Override
            public boolean hasNext() {
                if (i == 4) {
                    holder.get().close();
                }

                return i < 100;
            }

            @Override
            public Integer next() {
                reads.incrementAndGet();
                return i++;
            }
        };

        final Seq<Integer, RuntimeException> s = Seq.<Integer, RuntimeException> of(src).skipLast(2);
        holder.set(s);
        final Throwables.Iterator<Integer, RuntimeException> it = s.iteratorEx();

        assertEquals(Arrays.asList(0, 1), drain(it));
        assertEquals(4, reads.get());
        assertStopped(it, "skipLast");
        assertEquals(4, reads.get());
    }

    /**
     * The fill of top/takeLast (and skipLast's first n elements) reads without emitting: a close() from another
     * thread has to stop it within FILL_CLOSED_CHECK_INTERVAL (1024) further pulls. No happens-before edge between the
     * closer and the reading thread is created here, other than through the stage's own flag.
     */
    @Test
    public void testB1_closeFromAnotherThread_stopsTheFillWithinTheCheckInterval() throws Exception {
        final Map<String, Function<Seq<Integer, RuntimeException>, Seq<Integer, RuntimeException>>> stages = new LinkedHashMap<>();
        stages.put("top(3)", s -> s.top(3));
        stages.put("top(3, reverseOrder)", s -> s.top(3, Comparator.reverseOrder()));
        stages.put("takeLast(3)", s -> s.takeLast(3));
        stages.put("skipLast(1_000_000)", s -> s.skipLast(1_000_000));

        for (final Map.Entry<String, Function<Seq<Integer, RuntimeException>, Seq<Integer, RuntimeException>>> e : stages.entrySet()) {
            // Large enough that the closer comes long before the end, bounded so that a fill that ignores the close ends.
            final Source src = new Source(50_000_000L);
            final CountDownLatch reached = new CountDownLatch(1);
            final CountDownLatch closerRunning = new CountDownLatch(1);
            src.onRead = i -> {
                if (i == 5000) {
                    reached.countDown();

                    // Waits until the closer runs (it closes right after), so that a loaded machine cannot let the
                    // whole source be read first. The close itself is not synchronized with this thread.
                    try {
                        closerRunning.await(60, TimeUnit.SECONDS);
                    } catch (final InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    }
                }
            };

            final Seq<Integer, RuntimeException> s = e.getValue().apply(Seq.<Integer, RuntimeException> of(src));
            final Throwables.Iterator<Integer, RuntimeException> it = s.iteratorEx();
            final AtomicLong readsAtClose = new AtomicLong(-1);

            final Thread closer = new Thread(() -> {
                try {
                    if (reached.await(60, TimeUnit.SECONDS)) {
                        closerRunning.countDown();
                        s.close();
                        readsAtClose.set(src.reads.get());
                    }
                } catch (final InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            });
            closer.setDaemon(true);
            closer.start();

            final boolean hasNext = assertTimeoutPreemptively(Duration.ofSeconds(60), it::hasNext, e.getKey());
            closer.join(60_000);

            assertFalse(hasNext, e.getKey());
            assertTrue(readsAtClose.get() >= 5001, e.getKey() + ": " + readsAtClose.get());
            final long readsAfterClose = src.reads.get() - readsAtClose.get();
            assertTrue(readsAfterClose <= 2 * 1024 + 2, e.getKey() + ": " + readsAfterClose + " reads after close()");
        }
    }

    /** close() releases the buffered elements, also while the iterator obtained before is still held. */
    @Tag("slow-test")
    @Test
    public void testB1_closeReleasesTheBuffer() throws Exception {
        final Map<String, Function<Seq<Object, RuntimeException>, Seq<Object, RuntimeException>>> stages = new LinkedHashMap<>();
        stages.put("top(3)", s -> s.top(3, Comparator.comparingInt(Object::hashCode)));
        stages.put("takeLast(3)", s -> s.takeLast(3));
        stages.put("skipLast(3)", s -> s.skipLast(3));

        for (final Map.Entry<String, Function<Seq<Object, RuntimeException>, Seq<Object, RuntimeException>>> e : stages.entrySet()) {
            final List<WeakReference<Object>> refs = new ArrayList<>();
            final Iterator<Object> src = new Iterator<>() {
                private int i = 0;

                @Override
                public boolean hasNext() {
                    return i < 10;
                }

                @Override
                public Object next() {
                    i++;
                    final Object o = new long[1 << 16];
                    refs.add(new WeakReference<>(o));
                    return o;
                }
            };

            final Seq<Object, RuntimeException> s = e.getValue().apply(Seq.<Object, RuntimeException> of(src));
            final Throwables.Iterator<Object, RuntimeException> it = s.iteratorEx();
            assertTrue(it.hasNext());
            assertTrue(it.next() != null);

            s.close();

            for (int k = 0; k < 20 && refs.stream().anyMatch(r -> r.get() != null); k++) {
                System.gc();
                Thread.sleep(20);
            }

            assertEquals(0, refs.stream().filter(r -> r.get() != null).count(), e.getKey());
            assertFalse(it.hasNext(), e.getKey()); // keeps the iterator reachable up to here
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // B4
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testB4_takeLast_failedReadThenResume_asStream() {
        // the scenarios of IteratorStreamTest.testTakeLast_failedReadWhenFullThenResume (G099-01)
        final int[][] cases = { { 4, 0, 2 }, { 4, 2, 2 }, { 4, 1, 2 }, { 4, 0, 5 }, { 8, 2, 3 }, { 8, 0, 3 } };
        // An unsuccessful read leaves the entire tail intact, even when the next probe reports EOF.
        final List<List<Integer>> expected = Arrays.asList(Arrays.asList(2, 3), Arrays.asList(4, 5), Arrays.asList(3, 4), Arrays.asList(1, 2, 3),
                Arrays.asList(7, 8, 9), Arrays.asList(5, 6, 7));

        for (int k = 0; k < cases.length; k++) {
            final int[] c = cases[k];
            final Throwables.Iterator<Integer, RuntimeException> it = Seq.<Integer, RuntimeException> of(failingNext(c[0], c[1])).takeLast(c[2]).iteratorEx();
            assertThrows(IllegalStateException.class, it::hasNext);
            final List<Integer> seqResult = drain(it);

            final Iterator<Integer> it2 = Stream.of(failingNext(c[0], c[1])).takeLast(c[2]).iterator();
            assertThrows(IllegalStateException.class, it2::hasNext);
            final List<Integer> streamResult = new ArrayList<>();
            it2.forEachRemaining(streamResult::add);

            assertEquals(expected.get(k), seqResult, Arrays.toString(c));
            assertEquals(streamResult, seqResult, Arrays.toString(c));
        }
    }

    @Test
    public void testB4_topAndTakeLast_resumeAfterASourceFailure_noElementLostOrDuplicated() {
        final Comparator<Integer> rev = Comparator.reverseOrder();

        for (final int size : new int[] { 3, 7, 10, 2500 }) {
            final List<Integer> all = new ArrayList<>();
            failingOnce(size, Integer.MAX_VALUE, false).forEachRemaining(all::add);

            final List<Integer> sortedAll = new ArrayList<>(all);
            Collections.sort(sortedAll);

            for (int failAt = 1; failAt <= size + 2; failAt += size > 100 ? 997 : 1) {
                for (final boolean inHasNext : new boolean[] { false, true }) {
                    final String where = "size=" + size + " failAt=" + failAt + " inHasNext=" + inHasNext;

                    // top(2): the two largest
                    List<Integer> r = drainWithRetries(Seq.<Integer, RuntimeException> of(failingOnce(size, failAt, inHasNext)).top(2).iteratorEx(), 1);
                    Collections.sort(r);
                    assertEquals(sortedAll.subList(size - 2, size), r, "top " + where);

                    // top(2, reverseOrder): the two smallest
                    r = drainWithRetries(Seq.<Integer, RuntimeException> of(failingOnce(size, failAt, inHasNext)).top(2, rev).iteratorEx(), 1);
                    Collections.sort(r);
                    assertEquals(sortedAll.subList(0, 2), r, "top(rev) " + where);

                    // takeLast(3): the last three in encounter order
                    r = drainWithRetries(Seq.<Integer, RuntimeException> of(failingOnce(size, failAt, inHasNext)).takeLast(3).iteratorEx(), 1);
                    assertEquals(all.subList(Math.max(0, size - 3), size), r, "takeLast " + where);

                    // the sorted-tail path of top(n, comparator): the last two of a sorted source
                    final Iterator<Integer> failingSource = failingOnce(size, failAt, inHasNext);
                    final Iterator<Integer> sortedSource = new Iterator<>() {
                        private final Iterator<Integer> failing = failingSource;
                        private int i = 0;

                        @Override
                        public boolean hasNext() {
                            return failing.hasNext();
                        }

                        @Override
                        public Integer next() {
                            failing.next();
                            return i++;
                        }
                    };
                    final Comparator<Integer> cmp = Comparator.naturalOrder();
                    r = drainWithRetries(sortedSeq(sortedSource, cmp).top(2, cmp).iteratorEx(), 1);
                    assertEquals(Arrays.asList(size - 2, size - 1), r, "sorted top " + where);
                }
            }
        }
    }

    @Test
    public void testB4_countAfterAFailedFill_countsTheElementsAlreadyRead() {
        Throwables.Iterator<Integer, RuntimeException> it = Seq.<Integer, RuntimeException> of(failingOnce(10, 5, false)).takeLast(3).iteratorEx();
        assertThrows(IllegalStateException.class, it::hasNext);
        assertEquals(3, it.count());

        it = Seq.<Integer, RuntimeException> of(failingOnce(10, 5, false)).top(3).iteratorEx();
        assertThrows(IllegalStateException.class, it::hasNext);
        assertEquals(3, it.count());

        it = Seq.<Integer, RuntimeException> of(failingOnce(2, 2, false)).takeLast(3).iteratorEx();
        assertThrows(IllegalStateException.class, it::hasNext);
        assertEquals(2, it.count());
    }

    @Test
    public void testB4_upstreamIsClosedOnceTheFillCompletes_orWhenTheResultIsClosed() {
        for (final String op : new String[] { "top", "takeLast" }) {
            final AtomicInteger upstreamClosed = new AtomicInteger();
            final Seq<Integer, RuntimeException> upstream = Seq.<Integer, RuntimeException> of(failingOnce(10, 5, false))
                    .onClose(upstreamClosed::incrementAndGet);
            Seq<Integer, RuntimeException> s = op.equals("top") ? upstream.top(3) : upstream.takeLast(3);
            Throwables.Iterator<Integer, RuntimeException> it = s.iteratorEx();

            // a failed fill leaves the upstream open, so that the retry can read on
            assertThrows(IllegalStateException.class, it::hasNext);
            assertEquals(0, upstreamClosed.get(), op);
            assertTrue(it.hasNext(), op);
            assertEquals(1, upstreamClosed.get(), op); // released as soon as it has been read
            assertEquals(3, drain(it).size(), op);
            s.close();
            assertEquals(1, upstreamClosed.get(), op);

            // a result closed after a failed fill closes the upstream exactly once and reads nothing more
            final AtomicInteger upstreamClosed2 = new AtomicInteger();
            final Seq<Integer, RuntimeException> upstream2 = Seq.<Integer, RuntimeException> of(failingOnce(10, 5, false))
                    .onClose(upstreamClosed2::incrementAndGet);
            s = op.equals("top") ? upstream2.top(3) : upstream2.takeLast(3);
            it = s.iteratorEx();
            assertThrows(IllegalStateException.class, it::hasNext);
            s.close();
            assertEquals(1, upstreamClosed2.get(), op);
            assertStopped(it, op);
            s.close();
            assertEquals(1, upstreamClosed2.get(), op);
        }
    }

    @Test
    public void testB4_terminalOperation_stillClosesThePipelineOnASourceFailure() {
        for (final String op : new String[] { "top", "takeLast" }) {
            final AtomicInteger upstreamClosed = new AtomicInteger();
            final Seq<Integer, RuntimeException> upstream = Seq.<Integer, RuntimeException> of(failingOnce(10, 5, false))
                    .onClose(upstreamClosed::incrementAndGet);
            final Seq<Integer, RuntimeException> s = op.equals("top") ? upstream.top(3) : upstream.takeLast(3);

            final IllegalStateException e = assertThrows(IllegalStateException.class, s::toList, op);
            assertEquals("source failure", e.getMessage(), op);
            assertEquals(1, upstreamClosed.get(), op);

            // a failing upstream close handler is suppressed into the source failure
            final RuntimeException closeFailure = new RuntimeException("close failed");
            final Seq<Integer, RuntimeException> upstream2 = Seq.<Integer, RuntimeException> of(failingOnce(10, 5, false)).onClose(() -> {
                throw closeFailure;
            });
            final Seq<Integer, RuntimeException> s2 = op.equals("top") ? upstream2.top(3) : upstream2.takeLast(3);
            final IllegalStateException e2 = assertThrows(IllegalStateException.class, s2::toList, op);
            assertEquals("source failure", e2.getMessage(), op);
            assertSame(closeFailure, e2.getSuppressed()[0], op);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // B2
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testB2_ifEmpty_iteratorObtainedBeforeClose_firstAskedAfterClose() {
        final Source src = new Source(0);
        final List<String> log = new ArrayList<>();
        final Seq<Integer, RuntimeException> s = Seq.<Integer, RuntimeException> of(src).ifEmpty(() -> log.add("action ran"));
        final Throwables.Iterator<Integer, RuntimeException> it = s.iteratorEx();

        s.close();

        assertStopped(it, "ifEmpty");
        assertEquals(Collections.emptyList(), log);
        assertEquals(0, src.hasNextCalls.get());

        // throwIfEmpty is built on ifEmpty: no exception after close
        final Seq<Integer, RuntimeException> t = Seq.<Integer, RuntimeException> of(new Source(0)).throwIfEmpty();
        final Throwables.Iterator<Integer, RuntimeException> it2 = t.iteratorEx();
        t.close();
        assertFalse(it2.hasNext());
    }

    @Test
    public void testB2_ifEmpty_sourceClosesThePipelineInHasNext_noAction() {
        final List<String> log = new ArrayList<>();
        final AtomicReference<Seq<Integer, RuntimeException>> holder = new AtomicReference<>();
        final Iterator<Integer> closingSrc = new Iterator<>() {
            @Override
            public boolean hasNext() {
                holder.get().close();
                return false;
            }

            @Override
            public Integer next() {
                throw new NoSuchElementException();
            }
        };

        holder.set(Seq.<Integer, RuntimeException> of(closingSrc).ifEmpty(() -> log.add("action ran")));
        final Throwables.Iterator<Integer, RuntimeException> it = holder.get().iteratorEx();

        assertFalse(it.hasNext());
        assertEquals(Collections.emptyList(), log);
        assertStopped(it, "ifEmpty");
    }

    /**
     * ifEmpty and appendIfEmpty(Collection) check the closed state when a traversal starts: an iterator first asked
     * after close() delivers nothing. (Since deep review 2026-11-30 round 13, F4, a close also stops a traversal under
     * way: see DeepReview20261130SeqIfEmptyCloseTest.)
     */
    @Test
    public void testB2_ifEmpty_nonEmptySource_firstAskedAfterClose() {
        final Source src = new Source(5);
        final List<String> log = new ArrayList<>();
        final Seq<Integer, RuntimeException> s = Seq.<Integer, RuntimeException> of(src).ifEmpty(() -> log.add("action ran"));
        final Throwables.Iterator<Integer, RuntimeException> it = s.iteratorEx();

        s.close();

        assertStopped(it, "ifEmpty");
        assertEquals(0, src.hasNextCalls.get());
        assertEquals(0, src.reads.get());
        assertEquals(Collections.emptyList(), log);
    }

    @Test
    public void testB2_appendIfEmptyCollection_afterClose() {
        // empty source, iterator obtained before close(): no fallback element
        Source src = new Source(0);
        Seq<Integer, RuntimeException> s = Seq.<Integer, RuntimeException> of(src).appendIfEmpty(Arrays.asList(8, 9));
        Throwables.Iterator<Integer, RuntimeException> it = s.iteratorEx();
        s.close();
        assertStopped(it, "appendIfEmpty(Collection), empty source");
        assertEquals(0, src.hasNextCalls.get());

        // non-empty source, iterator first asked after close(): no element (checked once per traversal, see above)
        src = new Source(5);
        s = Seq.<Integer, RuntimeException> of(src).appendIfEmpty(Arrays.asList(8, 9));
        it = s.iteratorEx();
        s.close();
        assertStopped(it, "appendIfEmpty(Collection), non-empty source");
        assertEquals(0, src.hasNextCalls.get());
        assertEquals(0, src.reads.get());

        // the source's hasNext() closes the pipeline and reports the end: no fallback element
        final AtomicReference<Seq<Integer, RuntimeException>> holder = new AtomicReference<>();
        final Iterator<Integer> closingSrc = new Iterator<>() {
            @Override
            public boolean hasNext() {
                holder.get().close();
                return false;
            }

            @Override
            public Integer next() {
                throw new NoSuchElementException();
            }
        };
        holder.set(Seq.<Integer, RuntimeException> of(closingSrc).appendIfEmpty(Arrays.asList(8, 9)));
        it = holder.get().iteratorEx();
        assertStopped(it, "appendIfEmpty(Collection), closed by the source");
    }

    @Test
    public void testB2_appendIfEmptySupplier_afterClose_supplierNotInvoked() {
        // empty source, iterator obtained before close()
        final Source src = new Source(0);
        final AtomicInteger supplierCalls = new AtomicInteger();
        Seq<Integer, RuntimeException> s = Seq.<Integer, RuntimeException> of(src).appendIfEmpty(() -> {
            supplierCalls.incrementAndGet();
            return Seq.of(8, 9);
        });
        Throwables.Iterator<Integer, RuntimeException> it = s.iteratorEx();
        s.close();
        assertStopped(it, "appendIfEmpty(Supplier), empty source");
        assertEquals(0, supplierCalls.get());
        assertEquals(0, src.hasNextCalls.get());

        // the source's hasNext() closes the pipeline and reports the end
        final AtomicReference<Seq<Integer, RuntimeException>> holder = new AtomicReference<>();
        final Iterator<Integer> closingSrc = new Iterator<>() {
            @Override
            public boolean hasNext() {
                holder.get().close();
                return false;
            }

            @Override
            public Integer next() {
                throw new NoSuchElementException();
            }
        };
        holder.set(Seq.<Integer, RuntimeException> of(closingSrc).appendIfEmpty(() -> {
            supplierCalls.incrementAndGet();
            return Seq.of(8, 9);
        }));
        it = holder.get().iteratorEx();
        assertStopped(it, "appendIfEmpty(Supplier), closed by the source");
        assertEquals(0, supplierCalls.get());

        // non-empty source
        final Source src2 = new Source(5);
        s = Seq.<Integer, RuntimeException> of(src2).appendIfEmpty(() -> Seq.of(9));
        it = s.iteratorEx();
        assertEquals(0, it.next());
        s.close();
        assertStopped(it, "appendIfEmpty(Supplier), non-empty source");
        assertEquals(1, src2.reads.get());
    }

    @Test
    public void testB2_appendIfEmptySupplier_closeWhileTheFallbackIsRead() {
        final AtomicInteger fallbackClosed = new AtomicInteger();
        final Source fallbackSource = new Source(5);
        final Seq<Integer, RuntimeException> s = Seq.<Integer, RuntimeException> of(new Source(0))
                .appendIfEmpty(() -> Seq.<Integer, RuntimeException> of(fallbackSource).onClose(fallbackClosed::incrementAndGet));
        final Throwables.Iterator<Integer, RuntimeException> it = s.iteratorEx();
        assertEquals(0, it.next());

        s.close();

        assertEquals(1, fallbackClosed.get());
        assertStopped(it, "appendIfEmpty(Supplier), fallback");
        assertEquals(1, fallbackSource.reads.get());
        s.close();
        assertEquals(1, fallbackClosed.get());
    }

    /**
     * A buffered reader can finish the supplier after a short-circuiting consumer closed the pipeline (simulated by a
     * supplier that closes the returned sequence before it returns): the late fallback is closed at once and contributes
     * nothing. (SeqFallbackCleanupReview20261009Test covered this by closing before the first traversal, where the
     * supplier is now not invoked at all.)
     */
    @Test
    public void testB2_appendIfEmptySupplier_fallbackSuppliedAfterCloseIsClosedAtOnce() {
        final AtomicInteger childCloses = new AtomicInteger();
        final AtomicReference<Seq<Integer, RuntimeException>> holder = new AtomicReference<>();
        holder.set(Seq.<Integer, RuntimeException> empty().appendIfEmpty(() -> {
            holder.get().close();
            return Seq.<Integer, RuntimeException> of(2).onClose(childCloses::incrementAndGet);
        }));
        final Throwables.Iterator<Integer, RuntimeException> it = holder.get().iteratorEx();

        assertFalse(it.hasNext());
        assertEquals(1, childCloses.get());
        holder.get().close();
        assertEquals(1, childCloses.get());
        assertStopped(it, "appendIfEmpty(Supplier), late fallback");
    }

    @Test
    public void testB2_appendIfEmptySupplier_cachedSupplierFailureIsNotRethrownAfterClose() {
        final RuntimeException failure = new RuntimeException("supplier failed");
        final Seq<Integer, RuntimeException> s = Seq.<Integer, RuntimeException> of(new Source(0)).appendIfEmpty(() -> {
            throw failure;
        });
        final Throwables.Iterator<Integer, RuntimeException> it = s.iteratorEx();
        assertSame(failure, assertThrows(RuntimeException.class, it::hasNext));
        assertSame(failure, assertThrows(RuntimeException.class, it::hasNext)); // cached until close()

        s.close();

        assertStopped(it, "appendIfEmpty(Supplier), failed supplier");
    }

    @Test
    public void testB2_resultsWithoutClose_unchanged() {
        final List<String> log = new ArrayList<>();
        assertEquals(Arrays.asList(1, 2), Seq.<Integer, RuntimeException> of(1, 2).ifEmpty(() -> log.add("x")).toList());
        assertEquals(Collections.emptyList(), log);
        assertEquals(Collections.emptyList(), Seq.<Integer, RuntimeException> empty().ifEmpty(() -> log.add("x")).toList());
        assertEquals(Arrays.asList("x"), log);
        assertEquals(Arrays.asList(8, 9), Seq.<Integer, RuntimeException> empty().appendIfEmpty(Arrays.asList(8, 9)).toList());
        assertEquals(Arrays.asList(1), Seq.<Integer, RuntimeException> of(1).appendIfEmpty(Arrays.asList(8, 9)).toList());
        assertEquals(Arrays.asList(8, 9), Seq.<Integer, RuntimeException> empty().appendIfEmpty(() -> Seq.of(8, 9)).toList());
        assertEquals(Arrays.asList(1), Seq.<Integer, RuntimeException> of(1).appendIfEmpty(() -> Seq.of(8, 9)).toList());
        assertEquals(2, Seq.<Integer, RuntimeException> empty().appendIfEmpty(() -> Seq.of(8, 9)).count());
        assertEquals(3, Seq.<Integer, RuntimeException> of(1, 2, 3).ifEmpty(() -> log.add("y")).count());
        assertThrows(NoSuchElementException.class, () -> Seq.<Integer, RuntimeException> empty().throwIfEmpty().toList());
    }
}
