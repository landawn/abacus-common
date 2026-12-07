package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.ShortIterator;

/**
 * Deep review 2026-11-30, round 9 (after-close behaviour of Seq and the iterator-backed Stream, audit group 2), the
 * Stream side:
 * <ul>
 * <li>B3: {@code top(n[, comparator])} and {@code takeLast(n)} close the stream they are called on once they have read
 * it, before the first element is returned, as {@code sorted()} does and as {@code Seq.top/takeLast} do; each close
 * handler still runs exactly once. The same for {@code top(n[, comparator])} of the five iterator-backed primitive
 * streams that have it (Int, Long, Short, Float, Double), as their own {@code sorted()} does.</li>
 * <li>B5: {@code flatmap} and {@code flatMapArray} do not call the mapper for an element during whose read an upstream
 * callback closed the stream, as {@code Seq} and the primitive flatmap stages.</li>
 * </ul>
 */
public class DeepReview20261130StreamAfterCloseTest extends TestBase {

    private static final List<Integer> DATA = Arrays.asList(5, 1, 4, 2, 3);

    private static Iterator<Integer> iter(final List<Integer> list) {
        return new ArrayList<>(list).iterator();
    }

    /** An iterator over {@code list} whose {@code failAt}-th next() call (1-based) throws once, before reading. */
    private static Iterator<Integer> failingOnce(final List<Integer> list, final int failAt) {
        return new Iterator<>() {
            private int i = 0;
            private int calls = 0;

            @Override
            public boolean hasNext() {
                return i < list.size();
            }

            @Override
            public Integer next() {
                if (i >= list.size()) {
                    throw new NoSuchElementException();
                }

                if (++calls == failAt) {
                    throw new IllegalStateException("source failure");
                }

                return list.get(i++);
            }
        };
    }

    private static int occurrences(final List<String> log, final String s) {
        return Collections.frequency(log, s);
    }

    private static List<Integer> sortedCopy(final List<Integer> list) {
        final List<Integer> copy = new ArrayList<>(list);
        Collections.sort(copy);
        return copy;
    }

    // The three iterator-backed stages of B3 (and the deprecated last(n), which is takeLast(n)), each with the elements it
    // must emit for DATA, in ascending order (top's order is unspecified).
    private static List<Object[]> stages() {
        final List<Object[]> stages = new ArrayList<>();
        stages.add(new Object[] { "top(2)", (Function<Stream<Integer>, Stream<Integer>>) s -> s.top(2), Arrays.asList(4, 5) });
        stages.add(new Object[] { "top(2, reverseOrder)", (Function<Stream<Integer>, Stream<Integer>>) s -> s.top(2, Comparator.reverseOrder()),
                Arrays.asList(1, 2) });
        stages.add(new Object[] { "takeLast(2)", (Function<Stream<Integer>, Stream<Integer>>) s -> s.takeLast(2), Arrays.asList(2, 3) });
        stages.add(new Object[] { "takeLast(100)", (Function<Stream<Integer>, Stream<Integer>>) s -> s.takeLast(100), sortedCopy(DATA) });
        stages.add(new Object[] { "last(2)", (Function<Stream<Integer>, Stream<Integer>>) s -> s.last(2), Arrays.asList(2, 3) });
        return stages;
    }

    @SuppressWarnings("unchecked")
    private static Function<Stream<Integer>, Stream<Integer>> op(final Object[] stage) {
        return (Function<Stream<Integer>, Stream<Integer>>) stage[1];
    }

    @SuppressWarnings("unchecked")
    private static List<Integer> expected(final Object[] stage) {
        return (List<Integer>) stage[2];
    }

    // B3: the source is closed once it has been read, before the first element is returned - not when the result is
    // closed - and closing the result afterwards does not run its handler again.
    @Test
    public void testSourceClosedOnceReadBeforeFirstElement() {
        for (final Object[] stage : stages()) {
            final List<String> log = new ArrayList<>();
            final Stream<Integer> s = op(stage).apply(Stream.of(iter(DATA)).onClose(() -> log.add("CLOSED")));
            final Iterator<Integer> it = s.iterator();
            final List<Integer> out = new ArrayList<>();

            assertTrue(it.hasNext(), stage[0].toString());
            assertEquals(Arrays.asList("CLOSED"), log, stage[0] + ": closed once read, before the first element");

            while (it.hasNext()) {
                out.add(it.next());
            }

            s.close();

            assertEquals(expected(stage), sortedCopy(out), stage[0].toString());
            assertEquals(Arrays.asList("CLOSED"), log, stage[0] + ": the handler runs exactly once");
        }
    }

    // B3: the same when the first call is next(), without a hasNext() before it.
    @Test
    public void testSourceClosedOnceReadByFirstNext() {
        for (final Object[] stage : stages()) {
            final List<String> log = new ArrayList<>();
            final Stream<Integer> s = op(stage).apply(Stream.of(iter(DATA)).onClose(() -> log.add("CLOSED")));
            final Iterator<Integer> it = s.iterator();

            final Integer first = it.next();
            log.add("N=" + first);

            assertEquals(Arrays.asList("CLOSED", "N=" + first), log, stage[0].toString());
            s.close();
            assertEquals(1, occurrences(log, "CLOSED"), stage[0].toString());
        }
    }

    // B3: the sorted-tail path of top (this stream is sorted by the same comparator) closes its source too.
    @Test
    public void testSortedTailTopClosesItsSourceOnceRead() {
        final List<String> log = new ArrayList<>();
        final Stream<Integer> s = Stream.of(iter(DATA)).onClose(() -> log.add("A")).sorted().onClose(() -> log.add("B")).top(2);
        final Iterator<Integer> it = s.iterator();

        assertTrue(it.hasNext());
        assertEquals(Arrays.asList("A", "B"), log);

        final List<Integer> out = new ArrayList<>();

        while (it.hasNext()) {
            out.add(it.next());
        }

        assertEquals(Arrays.asList(4, 5), out);

        s.close();
        assertEquals(Arrays.asList("A", "B"), log);
    }

    // B3: closed before it is traversed, the result runs every handler once and reads nothing; a later traversal reports
    // no element and does not run a handler again.
    @Test
    public void testResultClosedBeforeTraversalRunsHandlersOnce() {
        for (final Object[] stage : stages()) {
            final AtomicInteger reads = new AtomicInteger();
            final List<String> log = new ArrayList<>();
            final Stream<Integer> s = op(stage).apply(Stream.of(iter(DATA)).onEach(x -> reads.incrementAndGet()).onClose(() -> log.add("CLOSED")));
            final Iterator<Integer> it = s.iterator();

            s.close();
            assertEquals(Arrays.asList("CLOSED"), log, stage[0].toString());

            assertFalse(it.hasNext(), stage[0].toString());
            assertEquals(0, reads.get(), stage[0].toString());
            assertEquals(Arrays.asList("CLOSED"), log, stage[0].toString());
        }
    }

    // B3: after a failed read the source stays open (it is not closed then), a retried traversal resumes without losing or
    // repeating an element, and the source is closed once that read completes - exactly once.
    @Test
    public void testFailedReadLeavesSourceOpenAndRetryClosesItOnce() {
        for (final Object[] stage : stages()) {
            final List<String> log = new ArrayList<>();
            final Stream<Integer> s = op(stage).apply(Stream.of(failingOnce(DATA, 3)).onClose(() -> log.add("CLOSED")));
            final Iterator<Integer> it = s.iterator();

            assertThrows(IllegalStateException.class, it::hasNext, stage[0].toString());
            assertTrue(log.isEmpty(), stage[0] + ": not closed after a failed read");

            final List<Integer> out = new ArrayList<>();

            while (it.hasNext()) {
                out.add(it.next());
            }

            assertEquals(Arrays.asList("CLOSED"), log, stage[0] + ": closed once the retried read completed");
            assertEquals(expected(stage), sortedCopy(out), stage[0].toString());

            s.close();
            assertEquals(Arrays.asList("CLOSED"), log, stage[0].toString());
        }
    }

    // B3: a terminal operation whose read fails closes everything once (through the result's close handlers).
    @Test
    public void testTerminalOperationWithFailedReadRunsHandlersOnce() {
        for (final Object[] stage : stages()) {
            final List<String> log = new ArrayList<>();
            final Stream<Integer> s = op(stage).apply(Stream.of(failingOnce(DATA, 3)).onClose(() -> log.add("A"))).onClose(() -> log.add("B"));

            assertThrows(IllegalStateException.class, s::toList, stage[0].toString());
            assertEquals(Arrays.asList("A", "B"), log, stage[0].toString());
        }
    }

    // B3: through a derived stage - the source's handler runs once, when it has been read; the handlers of the derived
    // stage when that stage is closed.
    @Test
    public void testDerivedStageRunsEveryHandlerOnce() {
        for (final Object[] stage : stages()) {
            final List<String> log = new ArrayList<>();
            final Stream<Integer> s = op(stage).apply(Stream.of(iter(DATA)).onClose(() -> log.add("A"))).map(x -> x * 10).onClose(() -> log.add("B"));
            final Iterator<Integer> it = s.iterator();

            assertTrue(it.hasNext(), stage[0].toString());
            assertEquals(Arrays.asList("A"), log, stage[0].toString());

            while (it.hasNext()) {
                it.next();
            }

            s.close();
            assertEquals(Arrays.asList("A", "B"), log, stage[0].toString());

            final List<String> log2 = new ArrayList<>();
            final List<Integer> out = op(stage).apply(Stream.of(iter(DATA)).onClose(() -> log2.add("A")))
                    .map(x -> x * 10)
                    .onClose(() -> log2.add("B"))
                    .toList();

            assertEquals(Arrays.asList("A", "B"), log2, stage[0].toString());
            assertEquals(expected(stage).size(), out.size(), stage[0].toString());
        }
    }

    // B3: a close handler of the source that closes the returned stream ends the traversal: hasNext() does not report an
    // element that next() would then refuse.
    @Test
    public void testSourceHandlerClosingTheResultEndsTheTraversal() {
        for (final Object[] stage : stages()) {
            final List<String> log = new ArrayList<>();
            @SuppressWarnings("unchecked")
            final Stream<Integer>[] holder = new Stream[1];
            final Stream<Integer> s = op(stage).apply(Stream.of(iter(DATA)).onClose(() -> {
                log.add("A");
                holder[0].close();
            })).onClose(() -> log.add("B"));
            holder[0] = s;
            final Iterator<Integer> it = s.iterator();

            assertFalse(it.hasNext(), stage[0].toString());
            assertThrows(NoSuchElementException.class, it::next, stage[0].toString());
            assertEquals(Arrays.asList("A", "B"), log, stage[0].toString());
        }
    }

    // B3: a failing close handler of the source fails the read that closes it, and runs only once.
    @Test
    public void testFailingSourceHandlerRunsOnce() {
        for (final Object[] stage : stages()) {
            final AtomicInteger runs = new AtomicInteger();
            final IllegalStateException failure = new IllegalStateException("handler failure");
            final Stream<Integer> s = op(stage).apply(Stream.of(iter(DATA)).onClose(() -> {
                runs.incrementAndGet();
                throw failure;
            }));
            final Iterator<Integer> it = s.iterator();

            assertSame(failure, assertThrows(IllegalStateException.class, it::hasNext), stage[0].toString());
            assertEquals(1, runs.get(), stage[0].toString());

            s.close();
            assertEquals(1, runs.get(), stage[0].toString());
        }

        for (final Object[] stage : stages()) {
            final AtomicInteger runs = new AtomicInteger();
            final IllegalStateException failure = new IllegalStateException("handler failure");
            final Stream<Integer> s = op(stage).apply(Stream.of(iter(DATA)).onClose(() -> {
                runs.incrementAndGet();
                throw failure;
            }));

            assertSame(failure, assertThrows(IllegalStateException.class, s::toList), stage[0].toString());
            assertEquals(1, runs.get(), stage[0].toString());
        }
    }

    // B3: the terminal count of takeLast(n) (which does not buffer the tail) also closes the source once it has read it,
    // and the handler runs once.
    @Test
    public void testTakeLastTerminalCountRunsHandlerOnce() {
        final List<String> log = new ArrayList<>();

        assertEquals(2, Stream.of(iter(DATA)).onClose(() -> log.add("A")).takeLast(2).onClose(() -> log.add("B")).count());
        assertEquals(Arrays.asList("A", "B"), log);
    }

    // Unchanged: top(0) and takeLast(0) do not read the source, so they do not close it either; the result's close does.
    @Test
    public void testZeroLimitDoesNotReadOrCloseTheSource() {
        for (final Function<Stream<Integer>, Stream<Integer>> f : Arrays.<Function<Stream<Integer>, Stream<Integer>>> asList(s -> s.top(0),
                s -> s.top(0, Comparator.reverseOrder()), s -> s.takeLast(0))) {
            final AtomicInteger reads = new AtomicInteger();
            final List<String> log = new ArrayList<>();
            final Stream<Integer> s = f.apply(Stream.of(iter(DATA)).onEach(x -> reads.incrementAndGet()).onClose(() -> log.add("CLOSED")));
            final Iterator<Integer> it = s.iterator();

            assertFalse(it.hasNext());
            assertTrue(log.isEmpty());
            assertEquals(0, reads.get());

            s.close();
            assertEquals(Arrays.asList("CLOSED"), log);
        }
    }

    // B3 on a parallel stream: the source is read (and closed) by whichever worker first pulls the result; every handler
    // still runs once and the elements are complete.
    @Test
    public void testParallelSourceClosedOnce() {
        assertTimeoutPreemptively(Duration.ofSeconds(30), () -> {
            final List<Integer> data = new ArrayList<>();

            for (int i = 0; i < 1000; i++) {
                data.add((i * 37) % 1000);
            }

            for (final Object[] stage : stages()) {
                final ConcurrentLinkedQueue<String> log = new ConcurrentLinkedQueue<>();
                final List<Integer> out = op(stage).apply(Stream.of(iter(data)).parallel(3).onClose(() -> log.add("A")))
                        .map(x -> x + 1)
                        .onClose(() -> log.add("B"))
                        .toList();

                assertEquals(Arrays.asList("A", "B"), new ArrayList<>(log), stage[0].toString());

                final List<Integer> expected = op(stage).apply(Stream.of(iter(data))).map(x -> x + 1).toList();
                assertEquals(sortedCopy(expected), sortedCopy(out), stage[0].toString());
            }
        });
    }

    // B5: an upstream callback that closes the stream while flatmap reads an element: the mapper is not called for that
    // element, and nothing more is emitted (as Seq.flatmap and the primitive flatmap stages).
    @Test
    public void testFlatmapMapperNotCalledForElementReadDuringClose() {
        final List<String> log = new ArrayList<>();
        @SuppressWarnings("unchecked")
        final Stream<Integer>[] holder = new Stream[1];
        final Stream<Integer> s = Stream.of(iter(Arrays.asList(1, 2, 3))).map(x -> {
            if (x == 2) {
                holder[0].close();
            }

            return x;
        }).flatmap(x -> {
            log.add("mapper(" + x + ")");
            return Collections.singletonList(x);
        });
        holder[0] = s;

        final Iterator<Integer> it = s.iterator();
        final List<Integer> out = new ArrayList<>();

        while (it.hasNext()) {
            out.add(it.next());
        }

        assertEquals(Arrays.asList(1), out);
        assertEquals(Arrays.asList("mapper(1)"), log);
    }

    // B5: the same for flatMapArray.
    @Test
    public void testFlatMapArrayMapperNotCalledForElementReadDuringClose() {
        final List<String> log = new ArrayList<>();
        @SuppressWarnings("unchecked")
        final Stream<Integer>[] holder = new Stream[1];
        final Stream<Integer> s = Stream.of(iter(Arrays.asList(1, 2, 3))).map(x -> {
            if (x == 2) {
                holder[0].close();
            }

            return x;
        }).flatMapArray(x -> {
            log.add("mapper(" + x + ")");
            return new Integer[] { x, x };
        });
        holder[0] = s;

        final Iterator<Integer> it = s.iterator();
        final List<Integer> out = new ArrayList<>();

        while (it.hasNext()) {
            out.add(it.next());
        }

        assertEquals(Arrays.asList(1, 1), out);
        assertEquals(Arrays.asList("mapper(1)"), log);
    }

    // B5: a close from an upstream onEach (the same read path), for both stages, with the close made at the first element:
    // the mapper is never called and nothing is emitted.
    @Test
    public void testCloseFromUpstreamOnEachAtFirstElement() {
        final List<String> log = new ArrayList<>();
        @SuppressWarnings("unchecked")
        final Stream<Integer>[] holder = new Stream[2];
        holder[0] = Stream.of(iter(Arrays.asList(1, 2, 3))).onEach(x -> holder[0].close()).flatmap(x -> {
            log.add("flatmap(" + x + ")");
            return Arrays.asList(x, x);
        });
        holder[1] = Stream.of(iter(Arrays.asList(1, 2, 3))).onEach(x -> holder[1].close()).flatMapArray(x -> {
            log.add("flatMapArray(" + x + ")");
            return new Integer[] { x };
        });

        for (final Stream<Integer> s : holder) {
            final Iterator<Integer> it = s.iterator();

            assertFalse(it.hasNext());
            assertThrows(NoSuchElementException.class, it::next);
        }

        assertTrue(log.isEmpty(), log.toString());
    }

    // B5: a close made by an upstream hasNext() (here a takeWhile predicate): flatmap already re-checked closed after
    // elements.hasNext(); flatMapArray did not, and called the mapper for the element that hasNext() had fetched.
    @Test
    public void testCloseFromUpstreamHasNext() {
        final List<String> log = new ArrayList<>();
        @SuppressWarnings("unchecked")
        final Stream<Integer>[] holder = new Stream[2];
        holder[0] = Stream.of(iter(Arrays.asList(1, 2, 3))).takeWhile(x -> {
            if (x == 2) {
                holder[0].close();
            }

            return true;
        }).flatmap(x -> {
            log.add("flatmap(" + x + ")");
            return Collections.singletonList(x);
        });
        holder[1] = Stream.of(iter(Arrays.asList(1, 2, 3))).takeWhile(x -> {
            if (x == 2) {
                holder[1].close();
            }

            return true;
        }).flatMapArray(x -> {
            log.add("flatMapArray(" + x + ")");
            return new Integer[] { x };
        });

        for (final Stream<Integer> s : holder) {
            final Iterator<Integer> it = s.iterator();
            final List<Integer> out = new ArrayList<>();

            while (it.hasNext()) {
                out.add(it.next());
            }

            assertEquals(Arrays.asList(1), out);
        }

        assertEquals(Arrays.asList("flatmap(1)", "flatMapArray(1)"), log);
    }

    // B5: without a close the mapper is called once per element and every mapped element is emitted, in order.
    @Test
    public void testFlatmapAndFlatMapArrayUnchangedWithoutClose() {
        final List<String> log = new ArrayList<>();

        assertEquals(Arrays.asList(1, 1, 2, 2, 3, 3), Stream.of(iter(Arrays.asList(1, 2, 3))).flatmap(x -> {
            log.add("m" + x);
            return Arrays.asList(x, x);
        }).toList());
        assertEquals(Arrays.asList(1, 2, 2, 3, 3, 3), Stream.of(iter(Arrays.asList(0, 1, 2, 3))).flatMapArray(x -> {
            log.add("a" + x);
            final Integer[] a = new Integer[x];
            Arrays.fill(a, x);
            return a;
        }).toList());
        assertEquals(Arrays.asList("m1", "m2", "m3", "a0", "a1", "a2", "a3"), log);
    }

    // ---- coordinator follow-up 2: skipLast(n).next() completes; a cross-thread close stops the fills ----

    // skipLast: an upstream callback that closes the stream while next() reads the next source element - the call
    // completes with the element hasNext() promised (standing ruling 17, as Seq.skipLast), and the next hasNext() reports
    // no more (r169 and round 9 before this follow-up: NoSuchElementException).
    @Test
    public void testSkipLastNextCompletesWhenAnUpstreamCallbackClosesDuringTheRead() {
        for (final int closeAt : new int[] { 3, 5, 10 }) {
            final List<String> log = new ArrayList<>();
            @SuppressWarnings("unchecked")
            final Stream<Integer>[] holder = new Stream[1];
            final Stream<Integer> s = Stream.of(iter(Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8, 9, 10))).onEach(x -> {
                if (x == closeAt) {
                    holder[0].close();
                }
            }).onClose(() -> log.add("CLOSED")).skipLast(2);
            holder[0] = s;

            final Iterator<Integer> it = s.iterator();
            final List<Integer> out = new ArrayList<>();

            while (it.hasNext()) {
                out.add(it.next());
            }

            final List<Integer> expected = new ArrayList<>();

            for (int i = 1; i <= closeAt - 2; i++) {
                expected.add(i);
            }

            assertEquals(expected, out, "closeAt=" + closeAt);
            assertEquals(Arrays.asList("CLOSED"), log, "closeAt=" + closeAt);
            assertThrows(NoSuchElementException.class, it::next, "closeAt=" + closeAt);
        }
    }

    // skipLast: a source failure inside next() still loses nothing (the deque is polled only after the read succeeded),
    // and without a close the output is unchanged.
    @Test
    public void testSkipLastNextFailureIsAtomicAndOutputUnchanged() {
        final Iterator<Integer> it = Stream.of(failingOnce(Arrays.asList(1, 2, 3, 4, 5, 6), 4)).skipLast(2).iterator();
        final List<Integer> out = new ArrayList<>();
        int failures = 0;

        while (true) {
            try {
                if (!it.hasNext()) {
                    break;
                }

                out.add(it.next());
            } catch (final IllegalStateException e) {
                failures++;
            }
        }

        assertEquals(1, failures);
        assertEquals(Arrays.asList(1, 2, 3, 4), out);
        assertEquals(Arrays.asList(1, 2, 3), Stream.of(iter(Arrays.asList(1, 2, 3, 4, 5))).skipLast(2).toList());
        assertEquals(Arrays.asList(1, null, 3), Stream.of(iter(Arrays.asList(1, null, 3, null))).skipLast(1).toList());
    }

    /** A source of 0, 1, 2, ... (size elements) that counts its reads; onRead runs after each read. */
    private static final class CountingSource implements Iterator<Integer> {
        private final long size;
        private long next = 0;
        final java.util.concurrent.atomic.AtomicLong reads = new java.util.concurrent.atomic.AtomicLong();
        java.util.function.IntConsumer onRead;

        CountingSource(final long size) {
            this.size = size;
        }

        @Override
        public boolean hasNext() {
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

    // The fills of top/takeLast (and skipLast's first n elements) read without emitting: a close() from another thread
    // stops them within TOP_CLOSED_CHECK_INTERVAL (1024) further pulls (as q9's test for Seq). No happens-before edge
    // between the closer and the reading thread is created here other than through the stage's own flags.
    @Test
    public void testCloseFromAnotherThreadStopsTheFillWithinTheCheckInterval() throws Exception {
        final java.util.Map<String, Function<Stream<Integer>, Stream<Integer>>> stages = new java.util.LinkedHashMap<>();
        stages.put("top(3)", s -> s.top(3));
        stages.put("top(3, reverseOrder)", s -> s.top(3, Comparator.reverseOrder()));
        stages.put("takeLast(3)", s -> s.takeLast(3));
        stages.put("skipLast(1_000_000)", s -> s.skipLast(1_000_000));

        for (final java.util.Map.Entry<String, Function<Stream<Integer>, Stream<Integer>>> e : stages.entrySet()) {
            // Large enough that the closer comes long before the end, bounded so that a fill that ignores the close ends.
            final CountingSource src = new CountingSource(50_000_000L);
            final java.util.concurrent.CountDownLatch reached = new java.util.concurrent.CountDownLatch(1);
            final java.util.concurrent.CountDownLatch closerRunning = new java.util.concurrent.CountDownLatch(1);
            src.onRead = i -> {
                if (i == 5000) {
                    reached.countDown();

                    // Waits until the closer runs (it closes right after), so that a loaded machine cannot let the
                    // whole source be read first. The close itself is not synchronized with this thread.
                    try {
                        closerRunning.await(60, java.util.concurrent.TimeUnit.SECONDS);
                    } catch (final InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    }
                }
            };

            final Stream<Integer> s = e.getValue().apply(Stream.of(src));
            final Iterator<Integer> it = s.iterator();
            final java.util.concurrent.atomic.AtomicLong readsAtClose = new java.util.concurrent.atomic.AtomicLong(-1);

            final Thread closer = new Thread(() -> {
                try {
                    if (reached.await(60, java.util.concurrent.TimeUnit.SECONDS)) {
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

    // ---- B3 for top(n[, comparator]) of the five iterator-backed primitive streams (coordinator follow-up, CROSS-1) ----

    private static final int[] PRIM_DATA = { 5, 1, 4, 2, 3 };

    /** The values of a primitive source over PRIM_DATA; the failAt-th read (1-based, 0 = never) fails once, before reading. */
    private static final class Feed {
        private final int failAt;
        private final AtomicInteger reads = new AtomicInteger();
        private int i = 0;
        private int calls = 0;

        Feed(final int failAt) {
            this.failAt = failAt;
        }

        boolean hasNext() {
            return i < PRIM_DATA.length;
        }

        int take() {
            if (i >= PRIM_DATA.length) {
                throw new NoSuchElementException();
            }

            if (++calls == failAt) {
                throw new IllegalStateException("source failure");
            }

            reads.incrementAndGet();
            return PRIM_DATA[i++];
        }
    }

    /** One primitive stream type: an iterator-backed source over a Feed, its top(n) / top(n, reverseOrder) and an identity map. */
    @SuppressWarnings("rawtypes")
    private static final class Prim {
        final String name;
        final Function<Feed, BaseStream> source;
        final java.util.function.BiFunction<BaseStream, Integer, BaseStream> top;
        final java.util.function.BiFunction<BaseStream, Integer, BaseStream> topReverse;
        final Function<BaseStream, BaseStream> map;

        Prim(final String name, final Function<Feed, BaseStream> source, final java.util.function.BiFunction<BaseStream, Integer, BaseStream> top,
                final java.util.function.BiFunction<BaseStream, Integer, BaseStream> topReverse, final Function<BaseStream, BaseStream> map) {
            this.name = name;
            this.source = source;
            this.top = top;
            this.topReverse = topReverse;
            this.map = map;
        }
    }

    private static List<Prim> prims() {
        return Arrays.asList(new Prim("Int", f -> IntStream.of(new IntIterator() {
            @Override
            public boolean hasNext() {
                return f.hasNext();
            }

            @Override
            public int nextInt() {
                return f.take();
            }
        }), (s, n) -> ((IntStream) s).top(n), (s, n) -> ((IntStream) s).top(n, Comparator.reverseOrder()), s -> ((IntStream) s).map(x -> x)),
                new Prim("Long", f -> LongStream.of(new LongIterator() {
                    @Override
                    public boolean hasNext() {
                        return f.hasNext();
                    }

                    @Override
                    public long nextLong() {
                        return f.take();
                    }
                }), (s, n) -> ((LongStream) s).top(n), (s, n) -> ((LongStream) s).top(n, Comparator.reverseOrder()), s -> ((LongStream) s).map(x -> x)),
                new Prim("Short", f -> ShortStream.of(new ShortIterator() {
                    @Override
                    public boolean hasNext() {
                        return f.hasNext();
                    }

                    @Override
                    public short nextShort() {
                        return (short) f.take();
                    }
                }), (s, n) -> ((ShortStream) s).top(n), (s, n) -> ((ShortStream) s).top(n, Comparator.reverseOrder()), s -> ((ShortStream) s).map(x -> x)),
                new Prim("Float", f -> FloatStream.of(new FloatIterator() {
                    @Override
                    public boolean hasNext() {
                        return f.hasNext();
                    }

                    @Override
                    public float nextFloat() {
                        return f.take();
                    }
                }), (s, n) -> ((FloatStream) s).top(n), (s, n) -> ((FloatStream) s).top(n, Comparator.reverseOrder()), s -> ((FloatStream) s).map(x -> x)),
                new Prim("Double", f -> DoubleStream.of(new DoubleIterator() {
                    @Override
                    public boolean hasNext() {
                        return f.hasNext();
                    }

                    @Override
                    public double nextDouble() {
                        return f.take();
                    }
                }), (s, n) -> ((DoubleStream) s).top(n), (s, n) -> ((DoubleStream) s).top(n, Comparator.reverseOrder()), s -> ((DoubleStream) s).map(x -> x)));
    }

    // The three paths of the primitive top: the boxing-free natural heap (top(n)), the comparator heap
    // (top(n, reverseOrder)) and the sorted tail (sorted().top(n)).
    private static final String[] PRIM_PATHS = { "top(2)", "top(2, reverseOrder)", "sorted().top(2)" };

    private static List<Integer> primExpected(final String path) {
        return path.equals("top(2, reverseOrder)") ? Arrays.asList(1, 2) : Arrays.asList(4, 5);
    }

    /**
     * Builds source.onClose(A)[.sorted()].onClose(CLOSED).top..: A is a handler of the source, CLOSED one of the stream
     * top is called on (for the sorted tail: of the stream sorted() returns, which sorted() itself does not close).
     */
    @SuppressWarnings("rawtypes")
    private static BaseStream primTop(final Prim p, final String path, final Feed feed, final List<String> log, final int n) {
        BaseStream s = p.source.apply(feed).onClose(() -> log.add("A"));

        if (path.startsWith("sorted")) {
            s = s.sorted();
        }

        s = s.onClose(() -> log.add("CLOSED"));

        return path.contains("reverseOrder") ? p.topReverse.apply(s, n) : p.top.apply(s, n);
    }

    @SuppressWarnings("rawtypes")
    private static List<Integer> drain(final Iterator it) {
        final List<Integer> out = new ArrayList<>();

        while (it.hasNext()) {
            out.add(((Number) it.next()).intValue());
        }

        Collections.sort(out);
        return out;
    }

    @SuppressWarnings("rawtypes")
    private static List<Integer> ints(final List list) {
        final List<Integer> out = new ArrayList<>();

        for (final Object x : list) {
            out.add(((Number) x).intValue());
        }

        Collections.sort(out);
        return out;
    }

    // B3 (primitive): the stream top is called on is closed once it has been read, before the first element is returned,
    // and closing the result afterwards runs no handler again; the elements are unchanged.
    @SuppressWarnings("rawtypes")
    @Test
    public void testPrimitiveTopClosesSourceOnceRead() {
        for (final Prim p : prims()) {
            for (final String path : PRIM_PATHS) {
                final String cfg = p.name + " " + path;
                final List<String> log = new ArrayList<>();
                final BaseStream s = primTop(p, path, new Feed(0), log, 2);
                final Iterator it = s.iterator();

                assertTrue(it.hasNext(), cfg);
                assertEquals(Arrays.asList("A", "CLOSED"), log, cfg);
                assertEquals(primExpected(path), drain(it), cfg);

                s.close();
                assertEquals(Arrays.asList("A", "CLOSED"), log, cfg);
            }
        }
    }

    // B3 (primitive): closed before it is traversed, the result runs every handler once and reads nothing.
    @SuppressWarnings("rawtypes")
    @Test
    public void testPrimitiveTopClosedBeforeTraversal() {
        for (final Prim p : prims()) {
            for (final String path : PRIM_PATHS) {
                final String cfg = p.name + " " + path;
                final List<String> log = new ArrayList<>();
                final Feed feed = new Feed(0);
                final BaseStream s = primTop(p, path, feed, log, 2);
                final Iterator it = s.iterator();

                s.close();
                assertEquals(Arrays.asList("A", "CLOSED"), log, cfg);
                assertFalse(it.hasNext(), cfg);
                assertEquals(0, feed.reads.get(), cfg);
                assertEquals(Arrays.asList("A", "CLOSED"), log, cfg);
            }
        }
    }

    // B3 (primitive): a failed read does not close the source; the retried traversal resumes (no element lost or
    // repeated) and closes it once the read completes. Not for the sorted tail: sorted() itself closes its source when its
    // load fails, and a retry fails again (unchanged).
    @SuppressWarnings("rawtypes")
    @Test
    public void testPrimitiveTopFailedReadThenResume() {
        for (final Prim p : prims()) {
            for (final String path : new String[] { "top(2)", "top(2, reverseOrder)" }) {
                final String cfg = p.name + " " + path;
                final List<String> log = new ArrayList<>();
                final Feed feed = new Feed(3);
                final BaseStream s = primTop(p, path, feed, log, 2);
                final Iterator it = s.iterator();

                assertThrows(IllegalStateException.class, it::hasNext, cfg);
                assertTrue(log.isEmpty(), cfg + ": not closed after a failed read");

                assertEquals(primExpected(path), drain(it), cfg);
                assertEquals(Arrays.asList("A", "CLOSED"), log, cfg + ": closed once the retried read completed");
                assertEquals(PRIM_DATA.length, feed.reads.get(), cfg);

                s.close();
                assertEquals(Arrays.asList("A", "CLOSED"), log, cfg);
            }
        }
    }

    // B3 (primitive): terminal operations - successful, failing and count() - run every handler once, in order.
    @SuppressWarnings("rawtypes")
    @Test
    public void testPrimitiveTopTerminalOperationsRunHandlersOnce() {
        for (final Prim p : prims()) {
            for (final String path : PRIM_PATHS) {
                final String cfg = p.name + " " + path;
                final List<String> log = new ArrayList<>();

                assertEquals(primExpected(path), ints(primTop(p, path, new Feed(0), log, 2).onClose(() -> log.add("B")).toList()), cfg);
                assertEquals(Arrays.asList("A", "CLOSED", "B"), log, cfg);

                log.clear();
                assertEquals(2, primTop(p, path, new Feed(0), log, 2).onClose(() -> log.add("B")).count(), cfg);
                assertEquals(Arrays.asList("A", "CLOSED", "B"), log, cfg);

                log.clear();
                final BaseStream failing = primTop(p, path, new Feed(3), log, 2).onClose(() -> log.add("B"));
                assertThrows(IllegalStateException.class, failing::toList, cfg);
                assertEquals(Arrays.asList("A", "CLOSED", "B"), log, cfg);
            }
        }
    }

    // B3 (primitive): through a derived stage - the handlers of the stream top is called on run once it has been read;
    // the derived stage's handler when that stage is closed.
    @SuppressWarnings("rawtypes")
    @Test
    public void testPrimitiveTopDerivedStageRunsEveryHandlerOnce() {
        for (final Prim p : prims()) {
            for (final String path : PRIM_PATHS) {
                final String cfg = p.name + " " + path;
                final List<String> log = new ArrayList<>();
                final BaseStream s = p.map.apply(primTop(p, path, new Feed(0), log, 2)).onClose(() -> log.add("B"));
                final Iterator it = s.iterator();

                assertTrue(it.hasNext(), cfg);
                assertEquals(Arrays.asList("A", "CLOSED"), log, cfg);
                assertEquals(primExpected(path), drain(it), cfg);

                s.close();
                assertEquals(Arrays.asList("A", "CLOSED", "B"), log, cfg);
            }
        }
    }

    // B3 (primitive): a close handler of the stream top is called on that closes the returned stream ends the traversal
    // (hasNext() reports no element that next() would refuse), and a terminal count()/toList() then sees no element.
    @SuppressWarnings({ "rawtypes", "unchecked" })
    @Test
    public void testPrimitiveTopSourceHandlerClosingTheResult() {
        for (final Prim p : prims()) {
            for (final String path : PRIM_PATHS) {
                for (final String access : new String[] { "iterator", "count", "toList" }) {
                    final String cfg = p.name + " " + path + " " + access;
                    final List<String> log = new ArrayList<>();
                    final BaseStream[] holder = new BaseStream[1];
                    BaseStream src = p.source.apply(new Feed(0)).onClose(() -> log.add("A"));

                    if (path.startsWith("sorted")) {
                        src = src.sorted();
                    }

                    src = src.onClose(() -> {
                        log.add("CLOSED");
                        holder[0].close();
                    });

                    final BaseStream s = (path.contains("reverseOrder") ? p.topReverse.apply(src, 2) : p.top.apply(src, 2)).onClose(() -> log.add("B"));
                    holder[0] = s;

                    if (access.equals("iterator")) {
                        final Iterator it = s.iterator();
                        assertFalse(it.hasNext(), cfg);
                        assertThrows(NoSuchElementException.class, it::next, cfg);
                    } else if (access.equals("count")) {
                        assertEquals(0, s.count(), cfg);
                    } else {
                        assertTrue(s.toList().isEmpty(), cfg);
                    }

                    assertEquals(Arrays.asList("A", "CLOSED", "B"), log, cfg);
                }
            }
        }
    }

    // B3 (primitive): a failing close handler of the stream top is called on fails the read that closes it, and runs once.
    @SuppressWarnings("rawtypes")
    @Test
    public void testPrimitiveTopFailingSourceHandlerRunsOnce() {
        for (final Prim p : prims()) {
            final AtomicInteger runs = new AtomicInteger();
            final IllegalStateException failure = new IllegalStateException("handler failure");
            final BaseStream s = p.top.apply(p.source.apply(new Feed(0)).onClose(() -> {
                runs.incrementAndGet();
                throw failure;
            }), 2);
            final Iterator it = s.iterator();

            assertSame(failure, assertThrows(IllegalStateException.class, it::hasNext), p.name);
            assertEquals(1, runs.get(), p.name);

            s.close();
            assertEquals(1, runs.get(), p.name);
        }
    }

    // B3 (primitive), parallel: the handlers run once, in order, and the elements are complete.
    @SuppressWarnings("rawtypes")
    @Test
    public void testPrimitiveTopParallelRunsHandlersOnce() {
        assertTimeoutPreemptively(Duration.ofSeconds(30), () -> {
            for (final Prim p : prims()) {
                for (final boolean reverse : new boolean[] { false, true }) {
                    final String cfg = p.name + " reverse=" + reverse;
                    final ConcurrentLinkedQueue<String> log = new ConcurrentLinkedQueue<>();
                    final BaseStream src = p.source.apply(new Feed(0)).parallel().onClose(() -> log.add("A"));
                    final BaseStream top = reverse ? p.topReverse.apply(src, 2) : p.top.apply(src, 2);
                    final List out = p.map.apply(top).onClose(() -> log.add("B")).toList();

                    assertEquals(reverse ? Arrays.asList(1, 2) : Arrays.asList(4, 5), ints(out), cfg);
                    assertEquals(Arrays.asList("A", "B"), new ArrayList<>(log), cfg);
                }
            }
        });
    }

    // Unchanged (primitive): top(0) neither reads nor closes the source; the result's close does.
    @SuppressWarnings("rawtypes")
    @Test
    public void testPrimitiveTopZeroDoesNotReadOrCloseTheSource() {
        for (final Prim p : prims()) {
            for (final String path : new String[] { "top(2)", "top(2, reverseOrder)" }) {
                final String cfg = p.name + " " + path;
                final List<String> log = new ArrayList<>();
                final Feed feed = new Feed(0);
                final BaseStream s = primTop(p, path, feed, log, 0);

                assertFalse(s.iterator().hasNext(), cfg);
                assertTrue(log.isEmpty(), cfg);
                assertEquals(0, feed.reads.get(), cfg);

                s.close();
                assertEquals(Arrays.asList("A", "CLOSED"), log, cfg);
            }
        }
    }
}
