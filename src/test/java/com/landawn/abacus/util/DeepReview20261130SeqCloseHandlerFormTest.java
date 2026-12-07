package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Tests for round 14 of the deep review 2026-11-30, item H6: the stages of {@code Seq} that registered their iterator's
 * {@code closeResource} as a wrapped close handler ({@code iter::closeResource} through {@code LocalRunnable.wrap(..)})
 * now register the iterator itself (a {@code SelfClosingIterator}, as round 13 did for ifEmpty/appendIfEmpty(Collection)).
 * This class pins, for every converted stage, what must not change: the order of the close handlers (the stage first,
 * then the upstream handlers, then the handlers added downstream), that each runs once however often and through
 * however many sequences the pipeline is closed, the failure suppression (the first failure is thrown, later ones are
 * suppressed on it, every handler still runs) and the behaviour after the close (an iterator obtained before it reports
 * no further element, operations fail with {@code IllegalStateException}, a second close does nothing). The same on the
 * base, before the change.
 */
public class DeepReview20261130SeqCloseHandlerFormTest extends TestBase {

    /**
     * 0 .. size - 1. Ignores {@code closeResource()} for its elements (it keeps delivering, so a stage that is not stopped
     * would still report elements); its close handler (the one {@code Seq.of(Throwables.Iterator)} registers) records in
     * the trace whether the iterator of the stage under test had already been stopped then.
     */
    private static final class Source extends Throwables.Iterator<Integer, RuntimeException> {
        private final int size;
        private final List<String> trace;
        private int next = 0;
        Throwables.Iterator<?, RuntimeException> stageIter;

        Source(final int size, final List<String> trace) {
            this.size = size;
            this.trace = trace;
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

            return next++;
        }

        @Override
        protected void closeResourceInternal() {
            trace.add("source(stage " + state(stageIter) + ")");
        }
    }

    private static String state(final Throwables.Iterator<?, RuntimeException> it) {
        return it == null ? "not started" : it.hasNext() ? "live" : "stopped";
    }

    /** Builds the stage under test on {@code s}; a stage with a close effect of its own records it as {@code effect}. */
    private interface StageFactory {
        Seq<?, RuntimeException> apply(Seq<Integer, RuntimeException> s, List<String> trace, boolean failEffect);
    }

    private static final class Case {
        final String name;
        final int sourceSize;
        final StageFactory stage;
        /** The marker the stage's own close handler leaves in the trace (an inner sequence it closes), or null. */
        final String effect;
        /** takeLast(n), top(n): close the upstream as soon as they have loaded their elements, i.e. in the first next(). */
        final boolean closesUpstreamOnLoad;

        Case(final String name, final int sourceSize, final StageFactory stage, final String effect) {
            this(name, sourceSize, stage, effect, false);
        }

        Case(final String name, final int sourceSize, final StageFactory stage, final String effect, final boolean closesUpstreamOnLoad) {
            this.name = name;
            this.sourceSize = sourceSize;
            this.stage = stage;
            this.effect = effect;
            this.closesUpstreamOnLoad = closesUpstreamOnLoad;
        }
    }

    private static void effect(final List<String> trace, final String marker, final boolean fail) {
        trace.add(marker);

        if (fail) {
            throw new IllegalStateException("effect " + marker);
        }
    }

    /** Every stage that registers its iterator as its close handler (round 14, H6), with a source it accepts. */
    private static List<Case> cases() {
        final List<Case> cases = new ArrayList<>();
        cases.add(new Case("distinct()", 6, (s, t, f) -> s.distinct(), null));
        cases.add(new Case("distinctBy(Function)", 6, (s, t, f) -> s.distinctBy(x -> x % 4), null));
        cases.add(new Case("flatMap(Function)", 6,
                (s, t, f) -> s.flatMap(x -> Seq.<Integer, RuntimeException> of(x, x).onClose(() -> effect(t, "inner" + x, f))), "inner0"));
        cases.add(new Case("flatmap(Function)", 6, (s, t, f) -> s.flatmap(x -> Arrays.asList(x, x)), null));
        cases.add(new Case("flatMapArray(Function)", 6, (s, t, f) -> s.flatMapArray(x -> new Integer[] { x, x }), null));
        cases.add(new Case("mapMulti(BiConsumer)", 6, (s, t, f) -> s.<Integer> mapMulti((x, c) -> {
            c.accept(x);
            c.accept(x);
        }), null));
        cases.add(new Case("slidingMap(BiFunction)", 6, (s, t, f) -> s.slidingMap((a, b) -> a), null));
        cases.add(new Case("slidingMap(2, true, BiFunction)", 6, (s, t, f) -> s.slidingMap(2, true, (a, b) -> a), null));
        cases.add(new Case("slidingMap(TriFunction)", 6, (s, t, f) -> s.slidingMap((a, b, c) -> a), null));
        cases.add(new Case("slidingMap(2, true, TriFunction)", 6, (s, t, f) -> s.slidingMap(2, true, (a, b, c) -> a), null));
        cases.add(new Case("split(int)", 6, (s, t, f) -> s.split(2), null));
        cases.add(new Case("split(int, Collector)", 6, (s, t, f) -> s.split(2, Collectors.toList()), null));
        cases.add(new Case("split(Predicate)", 6, (s, t, f) -> s.split(x -> x % 3 == 0), null));
        cases.add(new Case("split(Predicate, Collector)", 6, (s, t, f) -> s.split(x -> x % 3 == 0, Collectors.toList()), null));
        cases.add(new Case("splitAt(int)", 6, (s, t, f) -> s.splitAt(2), null));
        cases.add(new Case("splitAt(Predicate)", 6, (s, t, f) -> s.splitAt(x -> x == 2), null));
        cases.add(new Case("sliding(int)", 6, (s, t, f) -> s.sliding(2), null));
        cases.add(new Case("sliding(int, int)", 6, (s, t, f) -> s.sliding(2, 3), null));
        cases.add(new Case("sliding(int, Collector)", 6, (s, t, f) -> s.sliding(2, Collectors.toList()), null));
        cases.add(new Case("sliding(int, int, Collector)", 6, (s, t, f) -> s.sliding(2, 3, Collectors.toList()), null));
        cases.add(new Case("skipLast(int)", 6, (s, t, f) -> s.skipLast(1), null));
        cases.add(new Case("takeLast(int)", 6, (s, t, f) -> s.takeLast(3), null, true));
        cases.add(new Case("top(int)", 6, (s, t, f) -> s.top(3), null, true));
        cases.add(new Case("groupBy(Function)", 6, (s, t, f) -> s.groupBy(x -> x % 2), null));
        cases.add(new Case("countBy(Function)", 6, (s, t, f) -> s.countBy(x -> x % 2), null));
        cases.add(new Case("buffered()", 6, (s, t, f) -> s.buffered(), null));
        cases.add(new Case("appendIfEmpty(Supplier), empty source", 0,
                (s, t, f) -> s.appendIfEmpty(() -> Seq.<Integer, RuntimeException> of(7, 8).onClose(() -> effect(t, "fallback", f))), "fallback"));
        cases.add(new Case("appendIfEmpty(Supplier), non-empty source", 6,
                (s, t, f) -> s.appendIfEmpty(() -> Seq.<Integer, RuntimeException> of(7, 8).onClose(() -> effect(t, "fallback", f))), null));
        return cases;
    }

    /**
     * The trace of a close of the stage (directly or through a derived sequence): the stage's own handler (its effect,
     * and its iterator stopped when the upstream handlers run), then the upstream handlers, then the given later ones -
     * for takeLast and top the upstream handlers ran already, in the first next().
     */
    private static List<String> expected(final Case c, final List<String> upstream, final String... later) {
        final List<String> result = new ArrayList<>();

        if (c.closesUpstreamOnLoad) {
            result.add("source(stage live)");
        } else {
            if (c.effect != null) {
                result.add(c.effect);
            }

            result.add("source(stage stopped)");
        }

        result.addAll(upstream);
        result.addAll(Arrays.asList(later));
        return result;
    }

    private static void assertStopped(final Throwables.Iterator<?, RuntimeException> it, final String op) {
        assertFalse(it.hasNext(), op);
        assertThrows(NoSuchElementException.class, it::next, op);
        assertFalse(it.hasNext(), op);
    }

    /**
     * Closing the stage: its own handler first (its iterator is stopped, an inner sequence it holds is closed), then the
     * upstream handlers in their order, then a handler added to the stage. A second close, and a close of the upstream
     * sequence, run nothing again. Afterwards the iterator reports no element and both sequences reject operations.
     */
    @Test
    public void testH6_closeStage_order_runOnce_afterClose() {
        for (final Case c : cases()) {
            final List<String> trace = Collections.synchronizedList(new ArrayList<>());
            final Source src = new Source(c.sourceSize, trace);
            final Seq<Integer, RuntimeException> head = Seq.<Integer, RuntimeException> of(src).onClose(() -> trace.add("upstream"));
            final Seq<?, RuntimeException> stage = c.stage.apply(head, trace, false);
            final Throwables.Iterator<?, RuntimeException> it = stage.iteratorEx();
            src.stageIter = it;

            assertTrue(it.hasNext(), c.name);
            assertNotNull(it.next(), c.name);
            stage.onClose(() -> trace.add("downstream(stage " + state(it) + ")"));

            stage.close();
            final List<String> expected = expected(c, Arrays.asList("upstream"), "downstream(stage stopped)");
            assertEquals(expected, trace, c.name);

            stage.close();
            head.close();
            assertEquals(expected, trace, c.name + ": ran again");

            assertStopped(it, c.name);
            assertThrows(IllegalStateException.class, stage::toList, c.name);
            assertThrows(IllegalStateException.class, head::toList, c.name);
            assertEquals(expected, trace, c.name + ": after close");
        }
    }

    /**
     * Closing a sequence derived from the stage: the stage's handler runs first, as part of the inherited handlers, and
     * its effect happens once only. Without a handler added to the stage, the close of the stage that the derived
     * sequence then makes runs the stage's handler a second time (it is in the stage's own handler list), which does
     * nothing.
     */
    @Test
    public void testH6_closeDerived_order_runOnce_afterClose() {
        for (final boolean withStageOnClose : new boolean[] { false, true }) {
            for (final Case c : cases()) {
                final String name = c.name + (withStageOnClose ? " + onClose" : "");
                final List<String> trace = Collections.synchronizedList(new ArrayList<>());
                final Source src = new Source(c.sourceSize, trace);
                final Seq<Integer, RuntimeException> head = Seq.<Integer, RuntimeException> of(src).onClose(() -> trace.add("upstream"));
                final Seq<?, RuntimeException> stage = withStageOnClose ? c.stage.apply(head, trace, false).onClose(() -> trace.add("stage.onClose"))
                        : c.stage.apply(head, trace, false);
                final Throwables.Iterator<?, RuntimeException> it = stage.iteratorEx();
                src.stageIter = it;

                assertNotNull(it.next(), name);

                final Seq<?, RuntimeException> derived = stage.map(x -> x).onClose(() -> trace.add("downstream(stage " + state(it) + ")"));
                derived.close();

                final List<String> expected = withStageOnClose ? expected(c, Arrays.asList("upstream"), "stage.onClose", "downstream(stage stopped)")
                        : expected(c, Arrays.asList("upstream"), "downstream(stage stopped)");
                assertEquals(expected, trace, name);

                stage.close();
                head.close();
                derived.close();
                assertEquals(expected, trace, name + ": ran again");

                assertStopped(it, name);
                assertThrows(IllegalStateException.class, stage::toList, name);
                assertThrows(IllegalStateException.class, derived::toList, name);
            }
        }
    }

    /**
     * Closing the stage before its iterator was used: the same handlers in the same order, each once; the iterator then
     * delivers nothing.
     */
    @Test
    public void testH6_closeBeforeTraversal() {
        for (final Case c : cases()) {
            final List<String> trace = Collections.synchronizedList(new ArrayList<>());
            final Source src = new Source(c.sourceSize, trace);
            final Seq<Integer, RuntimeException> head = Seq.<Integer, RuntimeException> of(src).onClose(() -> trace.add("upstream"));
            final Seq<?, RuntimeException> stage = c.stage.apply(head, trace, false);
            final Throwables.Iterator<?, RuntimeException> it = stage.iteratorEx();
            stage.onClose(() -> trace.add("downstream(stage " + state(it) + ")"));

            stage.close();
            stage.close();
            // no inner sequence was created yet; the stage's handler ran before the upstream's
            assertEquals(Arrays.asList("source(stage not started)", "upstream", "downstream(stage stopped)"), trace, c.name);

            assertStopped(it, c.name);
            assertEquals(Arrays.asList("source(stage not started)", "upstream", "downstream(stage stopped)"), trace, c.name);
        }
    }

    /**
     * A failing handler does not keep the others from running: the first failure is thrown and the later ones are
     * suppressed on it, in the order the handlers ran - also when the stage's own handler fails (an inner sequence whose
     * close fails), which runs first. A second close neither throws nor runs a handler again.
     */
    @Test
    public void testH6_failureSuppression() {
        for (final Case c : cases()) {
            final List<String> trace = Collections.synchronizedList(new ArrayList<>());
            final RuntimeException a = new RuntimeException("upstream A");
            final RuntimeException b = new UnsupportedOperationException("upstream B");
            final Source src = new Source(c.sourceSize, trace);
            final Seq<Integer, RuntimeException> head = Seq.<Integer, RuntimeException> of(src).onClose(() -> {
                trace.add("upstreamA");
                throw a;
            }).onClose(() -> {
                trace.add("upstreamB");
                throw b;
            });
            final Seq<?, RuntimeException> stage = c.stage.apply(head, trace, true);
            final Throwables.Iterator<?, RuntimeException> it = stage.iteratorEx();
            src.stageIter = it;

            if (c.closesUpstreamOnLoad) {
                // the close of the upstream when the window is loaded fails (as on the base)
                final RuntimeException thrown = assertThrows(RuntimeException.class, it::next, c.name);
                assertSame(a, thrown, c.name);
                assertArrayEquals(new Throwable[] { b }, thrown.getSuppressed(), c.name);
                stage.onClose(() -> trace.add("downstream(stage " + state(it) + ")"));
                stage.close(); // the failing handlers have run already
            } else {
                assertNotNull(it.next(), c.name);
                stage.onClose(() -> trace.add("downstream(stage " + state(it) + ")"));

                final RuntimeException thrown = assertThrows(RuntimeException.class, stage::close, c.name);

                if (c.effect == null) {
                    assertSame(a, thrown, c.name);
                    assertArrayEquals(new Throwable[] { b }, thrown.getSuppressed(), c.name);
                } else {
                    assertEquals(IllegalStateException.class, thrown.getClass(), c.name);
                    assertEquals("effect " + c.effect, thrown.getMessage(), c.name);
                    assertArrayEquals(new Throwable[] { a, b }, thrown.getSuppressed(), c.name);
                }
            }

            final List<String> expected = expected(c, Arrays.asList("upstreamA", "upstreamB"), "downstream(stage stopped)");
            assertEquals(expected, trace, c.name);

            stage.close(); // closed: nothing runs, nothing is thrown
            head.close();
            assertEquals(expected, trace, c.name + ": ran again");
            assertStopped(it, c.name);
        }
    }

    /**
     * Two threads close the stage and a sequence derived from it at the same moment: the inner sequence a stage closes
     * (flatMap's current child, appendIfEmpty's fallback) is closed exactly once, and both closes return.
     */
    @Test
    public void testH6_concurrentCloses_innerSequenceClosedOnce() throws Exception {
        for (final Case c : cases()) {
            if (c.effect == null) {
                continue;
            }

            for (int round = 0; round < 200; round++) {
                final List<String> trace = Collections.synchronizedList(new ArrayList<>());
                final Seq<Integer, RuntimeException> head = Seq.<Integer, RuntimeException> of(new Source(c.sourceSize, trace));
                final Seq<?, RuntimeException> stage = c.stage.apply(head, trace, false);
                final Throwables.Iterator<?, RuntimeException> it = stage.iteratorEx();
                assertNotNull(it.next(), c.name);
                final Seq<?, RuntimeException> derived = stage.map(x -> x);

                final CountDownLatch start = new CountDownLatch(1);
                final AtomicReference<Throwable> failure = new AtomicReference<>();
                final Thread other = new Thread(() -> {
                    try {
                        start.await();
                        stage.close();
                    } catch (final Throwable e) { // NOSONAR
                        failure.set(e);
                    }
                });
                other.start();
                start.countDown();
                derived.close();
                other.join(TimeUnit.SECONDS.toMillis(30));

                assertFalse(other.isAlive(), c.name);
                assertNull(failure.get(), c.name);
                assertEquals(1, Collections.frequency(trace, c.effect), c.name + ": " + trace);
                assertStopped(it, c.name);
            }
        }
    }
}
