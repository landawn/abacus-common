package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntConsumer;
import java.util.function.IntPredicate;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Tests for round 3 of the deep review 2026-11-30 (after close): the iterators of {@code Seq.split(Predicate, ..)},
 * {@code Seq.splitAt(..)} and {@code Seq.slidingMap(..)} stop once the sequence is closed, as
 * {@code Seq.split(int, ..)} and {@code Seq.sliding(..)} do. Of {@code splitAt(..)} only the iterator of the returned
 * two-part sequence stops; its second part (the rest of the source as a sequence) is not stopped.
 */
public class DeepReview20261130SeqPredicateSplitCloseTest extends TestBase {

    /** A source that counts every call and can run a hook before hasNext() / next() (the argument is the next index). */
    private static final class Source implements Iterator<Integer> {
        private final int size;
        private int cursor = 0;
        private int calls = 0;
        private IntConsumer beforeHasNext = null;
        private IntConsumer beforeNext = null;

        Source(final int size) {
            this.size = size;
        }

        @Override
        public boolean hasNext() {
            calls++;

            if (beforeHasNext != null) {
                beforeHasNext.accept(cursor);
            }

            return cursor < size;
        }

        @Override
        public Integer next() {
            calls++;

            if (beforeNext != null) {
                beforeNext.accept(cursor);
            }

            if (cursor >= size) {
                throw new NoSuchElementException();
            }

            return cursor++;
        }
    }

    private interface Stage {
        Seq<?, RuntimeException> apply(Seq<Integer, RuntimeException> seq);
    }

    private static Seq<Integer, RuntimeException> seqOf(final Iterator<Integer> source) {
        return Seq.<Integer, RuntimeException> of(source);
    }

    /** split(Predicate, ..) with groups of two elements and slidingMap(..) with every kind of increment. */
    private static Map<String, Stage> chunkingStages() {
        final Map<String, Stage> stages = new LinkedHashMap<>();

        stages.put("split(Predicate)", s -> s.split(x -> x % 4 < 2));
        stages.put("split(Predicate, Supplier)", s -> s.split(x -> x % 4 < 2, () -> new ArrayList<Integer>()));
        stages.put("split(Predicate, Collector)", s -> s.split(x -> x % 4 < 2, Collectors.toList()));

        for (final int increment : new int[] { 1, 2, 3, 5 }) {
            for (final boolean ignoreNotPaired : new boolean[] { false, true }) {
                stages.put("slidingMap(" + increment + ", " + ignoreNotPaired + ", BiFunction)",
                        s -> s.slidingMap(increment, ignoreNotPaired, (a, b) -> a + ":" + b));
                stages.put("slidingMap(" + increment + ", " + ignoreNotPaired + ", TriFunction)",
                        s -> s.slidingMap(increment, ignoreNotPaired, (a, b, c) -> a + ":" + b + ":" + c));
            }
        }

        return stages;
    }

    private static Map<String, Stage> allStages() {
        final Map<String, Stage> stages = chunkingStages();

        stages.put("splitAt(int)", s -> s.splitAt(3));
        stages.put("splitAt(Predicate)", s -> s.splitAt(x -> x == 3));

        return stages;
    }

    /**
     * The iterator reports the end, and none of its methods asks the source again.
     *
     * @param nextChecksHasNext {@code false} for an iterator whose next() does not start with a hasNext() check
     */
    private static void assertStopped(final String name, final Throwables.Iterator<?, RuntimeException> iter, final Source src,
            final boolean nextChecksHasNext) {
        final int calls = src.calls;
        final int cursor = src.cursor;

        assertFalse(iter.hasNext(), name);

        if (nextChecksHasNext) {
            assertThrows(NoSuchElementException.class, iter::next, name);
        }

        assertEquals(0, iter.count(), name);
        iter.advance(3);
        assertFalse(iter.hasNext(), name);
        assertEquals(calls, src.calls, name + ": the closed source must not be asked again");
        assertEquals(cursor, src.cursor, name);
    }

    @Test
    public void testIteratorObtainedBeforeCloseReportsNoFurtherElement() {
        for (final Map.Entry<String, Stage> e : allStages().entrySet()) {
            final Source src = new Source(100);
            final Seq<?, RuntimeException> seq = e.getValue().apply(seqOf(src));
            final Throwables.Iterator<?, RuntimeException> iter = seq.iteratorEx();

            assertTrue(iter.hasNext(), e.getKey());
            iter.next();
            // Answered before the close (slidingMap with ignoreNotPaired has then read the first elements of the next
            // window): not honoured afterwards.
            assertTrue(iter.hasNext(), e.getKey());

            seq.close();

            assertStopped(e.getKey(), iter, src, true);
        }
    }

    @Test
    public void testUntouchedIteratorAfterClose() {
        for (final Map.Entry<String, Stage> e : allStages().entrySet()) {
            final Source src = new Source(100);
            final Seq<?, RuntimeException> seq = e.getValue().apply(seqOf(src));
            final Throwables.Iterator<?, RuntimeException> iter = seq.iteratorEx();

            seq.close();

            assertStopped(e.getKey(), iter, src, true);
            assertEquals(0, src.calls, e.getKey());
        }
    }

    @Test
    public void testClosedByATerminalOperationOfAnotherHolder() {
        for (final Map.Entry<String, Stage> e : allStages().entrySet()) {
            final Source src = new Source(100);
            final Seq<?, RuntimeException> seq = e.getValue().apply(seqOf(src));
            final Throwables.Iterator<?, RuntimeException> iter = seq.iteratorEx();

            assertTrue(seq.first().isPresent(), e.getKey()); // reads one group / window / part and closes the sequence

            assertStopped(e.getKey(), iter, src, true);
        }
    }

    @Test
    public void testClosedThroughADownstreamSequence() {
        for (final Map.Entry<String, Stage> e : allStages().entrySet()) {
            final Source src = new Source(100);
            final Seq<?, RuntimeException> seq = e.getValue().apply(seqOf(src));
            final Throwables.Iterator<?, RuntimeException> iter = seq.iteratorEx();

            iter.next();
            seq.filter(x -> true).close();

            assertStopped(e.getKey(), iter, src, true);
        }
    }

    @Test
    public void testCloseFromTheSourceHasNextEndsTheIteration() {
        for (final Map.Entry<String, Stage> e : chunkingStages().entrySet()) {
            final Seq<?, RuntimeException>[] holder = new Seq[1];
            final Source src = new Source(100);
            src.beforeHasNext = cursor -> {
                if (cursor == 10) {
                    holder[0].close();
                }
            };

            final Seq<?, RuntimeException> seq = e.getValue().apply(seqOf(src));
            holder[0] = seq;
            final Throwables.Iterator<?, RuntimeException> iter = seq.iteratorEx();

            while (iter.hasNext()) {
                iter.next();
            }

            // Closed while the stage asked for element 10: at most the group / window that next() was reading then is
            // completed (two more elements for a window of three).
            assertTrue(src.cursor >= 10 && src.cursor <= 12, e.getKey() + ": read " + src.cursor);
            assertStopped(e.getKey(), iter, src, true);
        }
    }

    @Test
    public void testCloseFromTheSourceNextEndsTheIteration() {
        for (final Map.Entry<String, Stage> e : chunkingStages().entrySet()) {
            final Seq<?, RuntimeException>[] holder = new Seq[1];
            final Source src = new Source(100);
            src.beforeNext = cursor -> {
                if (cursor == 10) {
                    holder[0].close();
                }
            };

            final Seq<?, RuntimeException> seq = e.getValue().apply(seqOf(src));
            holder[0] = seq;
            final Throwables.Iterator<?, RuntimeException> iter = seq.iteratorEx();

            while (iter.hasNext()) {
                iter.next();
            }

            // Element 10 itself is delivered by the source; see testCloseFromTheSourceHasNextEndsTheIteration.
            assertTrue(src.cursor >= 11 && src.cursor <= 13, e.getKey() + ": read " + src.cursor);
            assertStopped(e.getKey(), iter, src, true);
        }
    }

    @Test
    public void testSplitByPredicateWithPendingBoundaryElement() {
        for (final String name : Arrays.asList("split(Predicate)", "split(Predicate, Supplier)", "split(Predicate, Collector)")) {
            final Source src = new Source(100);
            final Seq<?, RuntimeException> seq = chunkingStages().get(name).apply(seqOf(src));
            final Throwables.Iterator<?, RuntimeException> iter = seq.iteratorEx();

            assertEquals(Arrays.asList(0, 1), iter.next(), name);
            assertEquals(3, src.cursor, name); // element 2, the first one of the next group, has been read and is kept

            seq.close();

            assertStopped(name, iter, src, true);
        }
    }

    @Test
    public void testSplitByPredicateWithAnOpenGroupAfterAFailedCall() {
        for (final boolean closeAfterTheFailure : new boolean[] { false, true }) {
            for (final String name : Arrays.asList("split(Predicate, Supplier)", "split(Predicate, Collector)")) {
                final boolean[] failed = { false };
                final Source src = new Source(100);
                src.beforeNext = cursor -> {
                    if (cursor == 5 && !failed[0]) {
                        failed[0] = true;
                        throw new IllegalStateException("boom");
                    }
                };

                final Seq<List<Integer>, RuntimeException> seq = name.endsWith("Collector)") ? seqOf(src).split(x -> x / 4 % 2 == 0, Collectors.toList())
                        : seqOf(src).<List<Integer>> split(x -> x / 4 % 2 == 0, () -> new ArrayList<Integer>());
                final Throwables.Iterator<List<Integer>, RuntimeException> iter = seq.iteratorEx();

                assertEquals(Arrays.asList(0, 1, 2, 3), iter.next(), name);
                assertThrows(IllegalStateException.class, iter::next, name); // element 4 is in the open group now
                assertTrue(iter.hasNext(), name);

                if (closeAfterTheFailure) {
                    seq.close();
                    assertStopped(name, iter, src, true);
                } else {
                    // The retry of round 1 still continues the same group.
                    assertEquals(Arrays.asList(4, 5, 6, 7), iter.next(), name);
                    assertEquals(Arrays.asList(8, 9, 10, 11), iter.next(), name);
                }
            }
        }
    }

    @Test
    public void testSlidingMapWithWindowElementsKeptAfterAFailedCall() {
        for (final boolean closeAfterTheFailure : new boolean[] { false, true }) {
            for (final int windowSize : new int[] { 2, 3 }) {
                for (final int increment : new int[] { 1, 2, 4 }) {
                    final String name = "window " + windowSize + ", increment " + increment;
                    final boolean[] failed = { false };
                    final Source src = new Source(100);
                    src.beforeNext = cursor -> {
                        if (cursor == windowSize - 1 && !failed[0]) { // the last element of the first window
                            failed[0] = true;
                            throw new IllegalStateException("boom");
                        }
                    };

                    final Seq<String, RuntimeException> seq = windowSize == 2 ? seqOf(src).slidingMap(increment, false, (a, b) -> a + ":" + b)
                            : seqOf(src).slidingMap(increment, false, (a, b, c) -> a + ":" + b + ":" + c);
                    final Throwables.Iterator<String, RuntimeException> iter = seq.iteratorEx();

                    assertThrows(IllegalStateException.class, iter::next, name);
                    assertTrue(iter.hasNext(), name); // the elements read so far are kept for the retry

                    if (closeAfterTheFailure) {
                        seq.close();
                        assertStopped(name, iter, src, true);
                    } else {
                        // The retry of round 1 still returns the complete first window.
                        assertEquals(windowSize == 2 ? "0:1" : "0:1:2", iter.next(), name);
                        assertTrue(iter.hasNext(), name);
                        final String second = iter.next();
                        assertTrue(second.startsWith(increment + ":"), name + ": " + second);
                    }
                }
            }
        }
    }

    @Test
    public void testAGroupOrWindowBeingReadWhenTheSequenceIsClosedIsCompleted() {
        {
            final Seq<?, RuntimeException>[] holder = new Seq[1];
            final Source src = new Source(100);
            final Seq<List<Integer>, RuntimeException> seq = seqOf(src).split(x -> {
                if (x == 1) {
                    holder[0].close();
                }

                return x % 4 < 2;
            });
            holder[0] = seq;
            final Throwables.Iterator<List<Integer>, RuntimeException> iter = seq.iteratorEx();

            assertEquals(Arrays.asList(0, 1), iter.next());
            assertStopped("split(Predicate)", iter, src, true);
        }

        {
            final Seq<?, RuntimeException>[] holder = new Seq[1];
            final Source src = new Source(100);
            final Seq<List<Integer>, RuntimeException> seq = seqOf(src).split(x -> {
                if (x == 1) {
                    holder[0].close();
                }

                return x % 4 < 2;
            }, Collectors.toList());
            holder[0] = seq;
            final Throwables.Iterator<List<Integer>, RuntimeException> iter = seq.iteratorEx();

            assertEquals(Arrays.asList(0, 1), iter.next());
            assertStopped("split(Predicate, Collector)", iter, src, true);
        }

        for (final boolean ignoreNotPaired : new boolean[] { false, true }) {
            final Seq<?, RuntimeException>[] holder = new Seq[1];
            final Source src = new Source(100);
            final Seq<String, RuntimeException> seq = seqOf(src).slidingMap(1, ignoreNotPaired, (a, b) -> {
                holder[0].close();
                return a + ":" + b;
            });
            holder[0] = seq;
            final Throwables.Iterator<String, RuntimeException> iter = seq.iteratorEx();

            assertEquals("0:1", iter.next());
            assertStopped("slidingMap(BiFunction)", iter, src, true);
        }

        for (final boolean ignoreNotPaired : new boolean[] { false, true }) {
            final Seq<?, RuntimeException>[] holder = new Seq[1];
            final Source src = new Source(100);
            final Seq<String, RuntimeException> seq = seqOf(src).slidingMap(1, ignoreNotPaired, (a, b, c) -> {
                holder[0].close();
                return a + ":" + b + ":" + c;
            });
            holder[0] = seq;
            final Throwables.Iterator<String, RuntimeException> iter = seq.iteratorEx();

            assertEquals("0:1:2", iter.next());
            assertStopped("slidingMap(TriFunction)", iter, src, true);
        }
    }

    @Test
    public void testSlidingMapClosedInTheMiddleOfAGapSkip() {
        for (final int windowSize : new int[] { 2, 3 }) {
            // A gap of up to 1024 elements has no check per skipped element: it is finished, and the iteration then
            // ends without asking the source for the next window.
            {
                final Seq<?, RuntimeException>[] holder = new Seq[1];
                final Source src = new Source(1_000_000);
                src.beforeNext = cursor -> {
                    if (cursor == 100) {
                        holder[0].close();
                    }
                };

                final Seq<String, RuntimeException> seq = windowSize == 2 ? seqOf(src).slidingMap(500, (a, b) -> a + ":" + b)
                        : seqOf(src).slidingMap(500, (a, b, c) -> a + ":" + b + ":" + c);
                holder[0] = seq;
                final Throwables.Iterator<String, RuntimeException> iter = seq.iteratorEx();

                assertEquals(windowSize == 2 ? "0:1" : "0:1:2", iter.next());
                assertFalse(iter.hasNext());
                assertEquals(500, src.cursor);
                assertStopped("short gap, window " + windowSize, iter, src, true);
            }

            // A longer gap is left at the next check, at most 1024 elements later.
            {
                final Seq<?, RuntimeException>[] holder = new Seq[1];
                final Source src = new Source(1_000_000);
                src.beforeNext = cursor -> {
                    if (cursor == 1500) {
                        holder[0].close();
                    }
                };

                final Seq<String, RuntimeException> seq = windowSize == 2 ? seqOf(src).slidingMap(30_000, (a, b) -> a + ":" + b)
                        : seqOf(src).slidingMap(30_000, (a, b, c) -> a + ":" + b + ":" + c);
                holder[0] = seq;
                final Throwables.Iterator<String, RuntimeException> iter = seq.iteratorEx();

                assertEquals(windowSize == 2 ? "0:1" : "0:1:2", iter.next());
                assertFalse(iter.hasNext());
                assertTrue(src.cursor > 1500 && src.cursor <= 1501 + 1024, "read " + src.cursor);
                assertStopped("long gap, window " + windowSize, iter, src, true);
            }
        }
    }

    @Test
    public void testSlidingMapResumesAnUnfinishedGapAfterASourceFailure() {
        for (final int windowSize : new int[] { 2, 3 }) {
            for (final int increment : new int[] { 10, 5000 }) { // a short gap and one that is skipped in chunks
                final String name = "window " + windowSize + ", increment " + increment;
                final boolean[] failed = { false };
                final Source src = new Source(1_000_000);
                src.beforeNext = cursor -> {
                    if (cursor == increment - 3 && !failed[0]) {
                        failed[0] = true;
                        throw new IllegalStateException("boom");
                    }
                };

                final Seq<String, RuntimeException> seq = windowSize == 2 ? seqOf(src).slidingMap(increment, (a, b) -> a + ":" + b)
                        : seqOf(src).slidingMap(increment, (a, b, c) -> a + ":" + b + ":" + c);
                final Throwables.Iterator<String, RuntimeException> iter = seq.iteratorEx();

                assertEquals(windowSize == 2 ? "0:1" : "0:1:2", iter.next(), name);
                assertThrows(IllegalStateException.class, iter::hasNext, name);
                assertTrue(iter.hasNext(), name);
                assertEquals(increment, src.cursor, name);
                assertTrue(iter.next().startsWith(increment + ":" + (increment + 1)), name);
            }
        }
    }

    @Test
    public void testSlidingMapLongGapSkipIsEndedByACloseFromAnotherThread() {
        for (final int windowSize : new int[] { 2, 3 }) {
            final Seq<?, RuntimeException>[] holder = new Seq[1];
            final Source src = new Source(Integer.MAX_VALUE);
            src.beforeNext = cursor -> {
                if (cursor == 5000) {
                    final Thread closer = new Thread(() -> holder[0].close());
                    closer.start();

                    try {
                        closer.join();
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(e);
                    }
                }
            };

            final Seq<String, RuntimeException> seq = windowSize == 2 ? seqOf(src).slidingMap(50_000_000, (a, b) -> a + ":" + b)
                    : seqOf(src).slidingMap(50_000_000, (a, b, c) -> a + ":" + b + ":" + c);
            holder[0] = seq;
            final Throwables.Iterator<String, RuntimeException> iter = seq.iteratorEx();

            assertEquals(windowSize == 2 ? "0:1" : "0:1:2", iter.next());
            assertFalse(assertTimeoutPreemptively(Duration.ofSeconds(60), iter::hasNext));
            // The volatile flag is read at least once per 1024 skipped elements.
            assertTrue(src.cursor <= 5001 + 1024, "read " + src.cursor);
            assertStopped("window " + windowSize, iter, src, true);
        }
    }

    @Test
    public void testSplitAtStopsTheOuterIteratorButNotTheSecondPart() {
        final Source src = new Source(10);
        final Seq<Seq<Integer, RuntimeException>, RuntimeException> seq = seqOf(src).splitAt(3);
        final Throwables.Iterator<Seq<Integer, RuntimeException>, RuntimeException> outer = seq.iteratorEx();
        final Seq<Integer, RuntimeException> first = outer.next();
        final Seq<Integer, RuntimeException> second = outer.next();
        final Throwables.Iterator<Integer, RuntimeException> tail = second.iteratorEx();

        assertEquals(3, tail.next());

        seq.close();

        assertStopped("splitAt(int)", outer, src, true);

        // Only the iterator of the returned sequence stops. The second part is the rest of the source as a sequence,
        // as before: what it does after the close depends on the source alone (an in-memory source is still readable).
        assertTrue(tail.hasNext());
        assertEquals(4, tail.next());
        assertEquals(Arrays.asList(5, 6, 7, 8, 9), second.toList());
        assertEquals(Arrays.asList(0, 1, 2), first.toList());
    }

    @Test
    public void testSplitAtByPredicateStopsTheOuterIteratorButNotTheSecondPart() {
        // closed after the second part has been pulled, with the boundary element still buffered for it
        {
            final Source src = new Source(10);
            final Seq<Seq<Integer, RuntimeException>, RuntimeException> seq = seqOf(src).splitAt(x -> x == 3);
            final Throwables.Iterator<Seq<Integer, RuntimeException>, RuntimeException> outer = seq.iteratorEx();
            final Seq<Integer, RuntimeException> first = outer.next();
            final Seq<Integer, RuntimeException> second = outer.next();

            assertEquals(4, src.cursor);

            seq.close();

            assertStopped("splitAt(Predicate)", outer, src, true);
            assertEquals(Arrays.asList(3, 4, 5, 6, 7, 8, 9), second.toList()); // the boundary element is delivered
            assertEquals(Arrays.asList(0, 1, 2), first.toList());
        }

        // closed in the middle of the second part
        {
            final Source src = new Source(10);
            final Seq<Seq<Integer, RuntimeException>, RuntimeException> seq = seqOf(src).splitAt(x -> x == 3);
            final Throwables.Iterator<Seq<Integer, RuntimeException>, RuntimeException> outer = seq.iteratorEx();
            outer.next();
            final Throwables.Iterator<Integer, RuntimeException> tail = outer.next().iteratorEx();

            assertEquals(3, tail.next());
            assertEquals(4, tail.next());

            seq.close();

            assertTrue(tail.hasNext());
            assertEquals(5, tail.next());
            assertEquals(4, tail.count());
        }

        // closed before the second part has been pulled, with the boundary element buffered in the outer iterator:
        // the outer iterator ends (and releases that element), so the second part is never handed out
        {
            final Source src = new Source(10);
            final Seq<Seq<Integer, RuntimeException>, RuntimeException> seq = seqOf(src).splitAt(x -> x == 3);
            final Throwables.Iterator<Seq<Integer, RuntimeException>, RuntimeException> outer = seq.iteratorEx();
            final Seq<Integer, RuntimeException> first = outer.next();

            assertTrue(outer.hasNext());

            seq.close();

            assertStopped("splitAt(Predicate)", outer, src, true);
            assertEquals(Arrays.asList(0, 1, 2), first.toList());
        }

        // the same after advance(1) has skipped the first part and buffered the boundary element
        {
            final Source src = new Source(10);
            final Seq<Seq<Integer, RuntimeException>, RuntimeException> seq = seqOf(src).splitAt(x -> x == 3);
            final Throwables.Iterator<Seq<Integer, RuntimeException>, RuntimeException> outer = seq.iteratorEx();

            outer.advance(1);
            assertEquals(4, src.cursor);

            seq.close();

            assertStopped("splitAt(Predicate)", outer, src, true);
        }
    }

    @Test
    public void testSplitAtPartsStayReadableAfterTheTerminalOperationOfTheOuterSequence() {
        for (final boolean byPredicate : new boolean[] { false, true }) {
            final Source src = new Source(10);
            final List<Seq<Integer, RuntimeException>> parts = (byPredicate ? seqOf(src).splitAt(x -> x == 3) : seqOf(src).splitAt(3)).toList();

            assertEquals(2, parts.size());
            assertEquals(Arrays.asList(0, 1, 2), parts.get(0).toList());
            // Not stopped by the close that toList() made: an in-memory source is read on, as before (see also
            // SeqSplitTest#testSplitAt and SeqRegressionTest#testB1_splitAtStillYieldsAReadableSecondHalf).
            assertEquals(Arrays.asList(3, 4, 5, 6, 7, 8, 9), parts.get(1).toList());
        }

        assertEquals(Arrays.asList(3, 4), Seq.<Integer, RuntimeException> of(1, 2, 3, 4).splitAt(2).toList().get(1).toList());
        assertEquals(Arrays.asList(3, 4), Seq.<Integer, RuntimeException> of(1, 2, 3, 4).splitAt(x -> x == 3).toList().get(1).toList());
    }

    @Test
    public void testSplitAtSecondPartIsNotEndedByACloseFromTheSourceWhileItIsRead() {
        for (final boolean byPredicate : new boolean[] { false, true }) {
            final Seq<?, RuntimeException>[] holder = new Seq[1];
            final Source src = new Source(20);
            src.beforeHasNext = cursor -> {
                if (cursor == 10) {
                    holder[0].close();
                }
            };

            final Seq<Seq<Integer, RuntimeException>, RuntimeException> seq = byPredicate ? seqOf(src).splitAt(x -> x == 3) : seqOf(src).splitAt(3);
            holder[0] = seq;
            final Throwables.Iterator<Seq<Integer, RuntimeException>, RuntimeException> outer = seq.iteratorEx();

            assertEquals(Arrays.asList(0, 1, 2), outer.next().toList());
            assertEquals(range(20).subList(3, 20), outer.next().toList());
            assertFalse(outer.hasNext());
        }
    }

    @Test
    public void testSplitAtOuterIteratorClosedWhileTheFirstPartIsRead() {
        for (final boolean byPredicate : new boolean[] { false, true }) {
            final Seq<?, RuntimeException>[] holder = new Seq[1];
            final Source src = new Source(20);
            src.beforeNext = cursor -> {
                if (cursor == 1) {
                    holder[0].close();
                }
            };

            final Seq<Seq<Integer, RuntimeException>, RuntimeException> seq = byPredicate ? seqOf(src).splitAt(x -> x == 3) : seqOf(src).splitAt(3);
            holder[0] = seq;
            final Throwables.Iterator<Seq<Integer, RuntimeException>, RuntimeException> outer = seq.iteratorEx();

            // The part that next() is reading when the sequence is closed is completed and returned ...
            assertEquals(Arrays.asList(0, 1, 2), outer.next().toList());
            // ... and the second part is not handed out any more.
            assertStopped(byPredicate ? "splitAt(Predicate)" : "splitAt(int)", outer, src, true);
        }
    }

    @Test
    public void testCloseHandlersRunExactlyOnce() {
        for (final Map.Entry<String, Stage> e : allStages().entrySet()) {
            for (final boolean traverse : new boolean[] { false, true }) {
                final AtomicInteger upstreamClosed = new AtomicInteger();
                final AtomicInteger downstreamClosed = new AtomicInteger();
                final Seq<?, RuntimeException> seq = e.getValue()
                        .apply(Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5, 6, 7).onClose(upstreamClosed::incrementAndGet))
                        .onClose(downstreamClosed::incrementAndGet);

                if (traverse) {
                    final List<?> elements = seq.toList();
                    assertFalse(elements.isEmpty(), e.getKey());

                    // Deep review 2026-11-30, round 20: a pulled second part of splitAt owns the upstream handlers (as in
                    // Stream.splitAt), so they run when it is closed: close every emitted sequence.
                    for (final Object element : elements) {
                        if (element instanceof Seq) {
                            ((Seq<?, ?>) element).close();
                        }
                    }
                }

                seq.close();
                seq.close();

                assertEquals(1, upstreamClosed.get(), e.getKey());
                assertEquals(1, downstreamClosed.get(), e.getKey());
            }
        }
    }

    private static List<Integer> range(final int n) {
        final List<Integer> list = new ArrayList<>(n);

        for (int i = 0; i < n; i++) {
            list.add(i);
        }

        return list;
    }

    private static List<List<Integer>> expectedGroups(final List<Integer> input, final IntPredicate predicate) {
        final List<List<Integer>> result = new ArrayList<>();
        List<Integer> group = null;
        boolean condition = false;

        for (final int x : input) {
            final boolean c = predicate.test(x);

            if (group == null || c != condition) {
                group = new ArrayList<>();
                result.add(group);
                condition = c;
            }

            group.add(x);
        }

        return result;
    }

    private static List<List<Integer>> expectedWindows(final List<Integer> input, final int windowSize, final int increment, final boolean ignoreNotPaired) {
        final int n = input.size();
        final List<List<Integer>> result = new ArrayList<>();
        int covered = 0; // exclusive end of the preceding window

        for (int start = 0; start < n; start += increment) {
            final int end = Math.min(start + windowSize, n);

            if (ignoreNotPaired ? start + windowSize <= n : (start == 0 || end > covered)) {
                final List<Integer> window = new ArrayList<>();

                for (int i = start; i < start + windowSize; i++) {
                    window.add(i < n ? input.get(i) : null);
                }

                result.add(window);
            }

            covered = Math.max(covered, end);
        }

        return result;
    }

    private static <T> List<T> tail(final List<T> list) {
        return list.isEmpty() ? list : list.subList(1, list.size());
    }

    @Test
    public void testSplitByPredicateResultsAreUnchangedWithoutAnEarlyClose() {
        for (int n = 0; n <= 9; n++) {
            for (final int groupSize : new int[] { 1, 2, 3, 20 }) {
                final List<Integer> input = range(n);
                final IntPredicate reference = x -> x / groupSize % 2 == 0;
                final List<List<Integer>> expected = expectedGroups(input, reference);
                final String name = "n=" + n + ", groups of " + groupSize;

                assertEquals(expected, Seq.<Integer, RuntimeException> of(input).split(x -> x / groupSize % 2 == 0).toList(), name);
                assertEquals(expected, seqOf(input.iterator()).split(x -> x / groupSize % 2 == 0, () -> new ArrayList<Integer>()).toList(), name);
                assertEquals(expected, seqOf(input.iterator()).split(x -> x / groupSize % 2 == 0, Collectors.toList()).toList(), name);
                assertEquals(expected.size(), seqOf(input.iterator()).split(x -> x / groupSize % 2 == 0).count(), name);
                assertEquals(expected.size(), seqOf(input.iterator()).split(x -> x / groupSize % 2 == 0, Collectors.toList()).count(), name);
                assertEquals(tail(expected), seqOf(input.iterator()).split(x -> x / groupSize % 2 == 0).skip(1).toList(), name);
                assertEquals(tail(expected), seqOf(input.iterator()).split(x -> x / groupSize % 2 == 0, Collectors.toList()).skip(1).toList(), name);
            }
        }

        assertEquals(Arrays.asList("1,3,5", "2,4,6", "7,9"),
                Seq.<Integer, RuntimeException> of(1, 3, 5, 2, 4, 6, 7, 9)
                        .split(x -> x % 2 == 0, Collectors.mapping((final Integer x) -> String.valueOf(x), Collectors.joining(",")))
                        .toList());
    }

    @Test
    public void testSlidingMapResultsAreUnchangedWithoutAnEarlyClose() {
        for (int n = 0; n <= 10; n++) {
            for (int inc = 1; inc <= 5; inc++) {
                for (final boolean ignoreNotPaired : new boolean[] { false, true }) {
                    final int increment = inc;
                    final List<Integer> input = range(n);
                    final List<List<Integer>> pairs = expectedWindows(input, 2, increment, ignoreNotPaired);
                    final List<List<Integer>> triples = expectedWindows(input, 3, increment, ignoreNotPaired);
                    final String name = "n=" + n + ", increment=" + increment + ", ignoreNotPaired=" + ignoreNotPaired;

                    assertEquals(pairs, seqOf(input.iterator()).slidingMap(increment, ignoreNotPaired, (a, b) -> Arrays.asList(a, b)).toList(), name);
                    assertEquals(triples, seqOf(input.iterator()).slidingMap(increment, ignoreNotPaired, (a, b, c) -> Arrays.asList(a, b, c)).toList(), name);
                    assertEquals(pairs.size(), seqOf(input.iterator()).slidingMap(increment, ignoreNotPaired, (a, b) -> Arrays.asList(a, b)).count(), name);
                    assertEquals(triples.size(), seqOf(input.iterator()).slidingMap(increment, ignoreNotPaired, (a, b, c) -> Arrays.asList(a, b, c)).count(),
                            name);
                    assertEquals(tail(pairs), seqOf(input.iterator()).slidingMap(increment, ignoreNotPaired, (a, b) -> Arrays.asList(a, b)).skip(1).toList(),
                            name);
                    assertEquals(tail(triples),
                            seqOf(input.iterator()).slidingMap(increment, ignoreNotPaired, (a, b, c) -> Arrays.asList(a, b, c)).skip(1).toList(), name);

                    if (!ignoreNotPaired) {
                        assertEquals(pairs, Seq.<Integer, RuntimeException> of(input).slidingMap(increment, (a, b) -> Arrays.asList(a, b)).toList(), name);
                        assertEquals(triples, Seq.<Integer, RuntimeException> of(input).slidingMap(increment, (a, b, c) -> Arrays.asList(a, b, c)).toList(),
                                name);
                    }
                }
            }
        }

        // A gap longer than the interval of the volatile check.
        final List<Integer> big = range(5000);
        assertEquals(expectedWindows(big, 2, 2100, false), seqOf(big.iterator()).slidingMap(2100, (a, b) -> Arrays.asList(a, b)).toList());
        assertEquals(expectedWindows(big, 3, 2100, true), seqOf(big.iterator()).slidingMap(2100, true, (a, b, c) -> Arrays.asList(a, b, c)).toList());
    }

    @Test
    public void testSplitAtResultsAreUnchangedWithoutAnEarlyClose() {
        for (int n = 0; n <= 6; n++) {
            for (int p = 0; p <= 7; p++) {
                final int position = p;
                final List<Integer> input = range(n);
                final int splitIndex = Math.min(position, n);
                final List<List<Integer>> expected = Arrays.asList(input.subList(0, splitIndex), input.subList(splitIndex, n));
                final String name = "n=" + n + ", position=" + position;

                // The second part is consumed in place, before the terminal operation of the outer sequence closes it.
                assertEquals(expected, seqOf(input.iterator()).splitAt(position).map(Seq::toList).toList(), name);
                assertEquals(expected, seqOf(input.iterator()).splitAt(x -> x == position).map(Seq::toList).toList(), name);
                assertEquals(expected, Seq.<Integer, RuntimeException> of(input).splitAt(position).map(Seq::toList).toList(), name);
                assertEquals(2, seqOf(input.iterator()).splitAt(position).count(), name);
                assertEquals(2, seqOf(input.iterator()).splitAt(x -> x == position).count(), name);
                assertEquals(expected.subList(1, 2), seqOf(input.iterator()).splitAt(position).skip(1).map(Seq::toList).toList(), name);
                assertEquals(expected.subList(1, 2), seqOf(input.iterator()).splitAt(x -> x == position).skip(1).map(Seq::toList).toList(), name);
                assertEquals(Collections.emptyList(), seqOf(input.iterator()).splitAt(position).skip(2).toList(), name);

                // count(), advance(n) and a manual traversal of the second part while the sequence is open
                try (Seq<Seq<Integer, RuntimeException>, RuntimeException> seq = seqOf(input.iterator()).splitAt(position)) {
                    final Throwables.Iterator<Seq<Integer, RuntimeException>, RuntimeException> outer = seq.iteratorEx();
                    outer.next();
                    final Throwables.Iterator<Integer, RuntimeException> tail = outer.next().iteratorEx();
                    tail.advance(1);
                    assertEquals(Math.max(0, n - splitIndex - 1), tail.count(), name);
                    assertFalse(tail.hasNext(), name);
                }

                try (Seq<Seq<Integer, RuntimeException>, RuntimeException> seq = seqOf(input.iterator()).splitAt(x -> x == position)) {
                    final Throwables.Iterator<Seq<Integer, RuntimeException>, RuntimeException> outer = seq.iteratorEx();
                    outer.next();
                    final Throwables.Iterator<Integer, RuntimeException> tail = outer.next().iteratorEx();
                    tail.advance(1);
                    assertEquals(Math.max(0, n - splitIndex - 1), tail.count(), name);
                    assertFalse(tail.hasNext(), name);
                }
            }
        }
    }
}
