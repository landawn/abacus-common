package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.IntConsumer;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.stream.Stream;

/**
 * Tests for round 13 of the deep review 2026-11-30, item F4: {@code Seq.ifEmpty(action)} (and {@code throwIfEmpty}
 * built on it), {@code Seq.appendIfEmpty(Collection)}, {@code appendIfEmpty(T...)} and {@code defaultIfEmpty(T)} stop a
 * traversal under way when the returned sequence is closed - an iterator obtained before {@code close()} reports no
 * further element after it - as the iterator-backed {@code Stream} stages do. Round 9's checks (a traversal that first
 * looks at the source after {@code close()} delivers nothing and runs no action) are kept.
 */
public class DeepReview20261130SeqIfEmptyCloseTest extends TestBase {

    /** 0 .. size - 1; counts the elements read and runs {@code onRead} (if set) with the index of each, after counting it. */
    private static final class Source implements Iterator<Integer> {
        private final int size;
        private int next = 0;
        int reads = 0;
        int hasNextCalls = 0;
        IntConsumer onRead;

        Source(final int size) {
            this.size = size;
        }

        @Override
        public boolean hasNext() {
            hasNextCalls++;
            return next < size;
        }

        @Override
        public Integer next() {
            if (next >= size) {
                throw new NoSuchElementException();
            }

            final int i = next++;
            reads++;

            if (onRead != null) {
                onRead.accept(i);
            }

            return i;
        }
    }

    private static void assertStopped(final Throwables.Iterator<Integer, RuntimeException> it, final String op) {
        assertFalse(it.hasNext(), op);
        assertThrows(NoSuchElementException.class, it::next, op);
        assertFalse(it.hasNext(), op);
    }

    /** Takes one element, closes {@code toClose} and checks that the iterator then reports no further element. */
    private static void checkStopsUnderWay(final String op, final int size,
            final Function<Seq<Integer, RuntimeException>, Seq<Integer, RuntimeException>> stage, final Integer expectedFirst, final int expectedReads) {
        final Source src = new Source(size);
        final Seq<Integer, RuntimeException> s = stage.apply(Seq.of(src));
        final Throwables.Iterator<Integer, RuntimeException> it = s.iteratorEx();

        assertTrue(it.hasNext(), op);
        assertEquals(expectedFirst, it.next(), op);

        s.close();

        assertStopped(it, op); // used to keep returning the remaining elements
        assertEquals(expectedReads, src.reads, op);
    }

    @Test
    public void testF4_ifEmpty_iteratorUnderWay_stopsAtClose() {
        final List<String> log = new ArrayList<>();
        checkStopsUnderWay("ifEmpty", 5, s -> s.ifEmpty(() -> log.add("action")), 0, 1);
        checkStopsUnderWay("throwIfEmpty", 5, Seq::throwIfEmpty, 0, 1);
        checkStopsUnderWay("throwIfEmpty(supplier)", 5, s -> s.throwIfEmpty(() -> new IllegalStateException("empty")), 0, 1);
        assertEquals(Collections.emptyList(), log);
    }

    @Test
    public void testF4_appendIfEmpty_iteratorUnderWay_stopsAtClose() {
        final List<Integer> fallback = Arrays.asList(8, 9);

        // the source's elements
        checkStopsUnderWay("appendIfEmpty(Collection), non-empty source", 5, s -> s.appendIfEmpty(fallback), 0, 1);
        checkStopsUnderWay("appendIfEmpty(T...), non-empty source", 5, s -> s.appendIfEmpty(8, 9), 0, 1);
        checkStopsUnderWay("defaultIfEmpty(T), non-empty source", 5, s -> s.defaultIfEmpty(8), 0, 1);

        // the fallback elements
        checkStopsUnderWay("appendIfEmpty(Collection), empty source", 0, s -> s.appendIfEmpty(fallback), 8, 0);
        checkStopsUnderWay("appendIfEmpty(T...), empty source", 0, s -> s.appendIfEmpty(8, 9), 8, 0);
    }

    /** A close of a sequence derived from the returned one closes it too, and stops its iterator. */
    @Test
    public void testF4_closingADerivedSequence_stopsTheStage() {
        final Source src = new Source(5);
        final Seq<Integer, RuntimeException> s = Seq.<Integer, RuntimeException> of(src).ifEmpty(() -> {
        });
        final Throwables.Iterator<Integer, RuntimeException> it = s.iteratorEx();
        final Seq<Integer, RuntimeException> derived = s.map(x -> x * 10);

        assertEquals(0, it.next());
        derived.close();

        assertStopped(it, "ifEmpty");
        assertEquals(1, src.reads);

        final Seq<Integer, RuntimeException> a = Seq.<Integer, RuntimeException> of(new Source(0)).appendIfEmpty(Arrays.asList(8, 9));
        final Throwables.Iterator<Integer, RuntimeException> it2 = a.iteratorEx();
        final Seq<Integer, RuntimeException> derived2 = a.filter(x -> true);
        assertEquals(8, it2.next());
        derived2.close();
        assertStopped(it2, "appendIfEmpty(Collection)");
    }

    /** An upstream callback that closes the returned sequence during a terminal operation ends that traversal there. */
    @Test
    public void testF4_closedByAnUpstreamCallback_traversalEnds() {
        final AtomicReference<Seq<Integer, RuntimeException>> holder = new AtomicReference<>();
        final Source src = new Source(10);
        src.onRead = i -> {
            if (i == 2) {
                holder.get().close();
            }
        };

        holder.set(Seq.<Integer, RuntimeException> of(src).ifEmpty(() -> {
        }));
        final List<Integer> seen = new ArrayList<>();
        holder.get().forEach(seen::add);

        assertEquals(Arrays.asList(0, 1, 2), seen); // was 0 .. 9
        assertEquals(3, src.reads);

        final Source src2 = new Source(10);
        src2.onRead = i -> {
            if (i == 2) {
                holder.get().close();
            }
        };
        holder.set(Seq.<Integer, RuntimeException> of(src2).appendIfEmpty(Arrays.asList(8, 9)));
        final List<Integer> seen2 = new ArrayList<>();
        holder.get().forEach(seen2::add);

        assertEquals(Arrays.asList(0, 1, 2), seen2); // was 0 .. 9
        assertEquals(3, src2.reads);
    }

    /** Round 9: a traversal that first looks at the source after close() delivers nothing and runs no action (kept). */
    @Test
    public void testF4_round9_firstLookAfterClose_kept() {
        final List<String> log = new ArrayList<>();
        Source src = new Source(0);
        Seq<Integer, RuntimeException> s = Seq.<Integer, RuntimeException> of(src).ifEmpty(() -> log.add("action"));
        Throwables.Iterator<Integer, RuntimeException> it = s.iteratorEx();
        s.close();
        assertStopped(it, "ifEmpty");
        assertEquals(0, src.hasNextCalls);
        assertEquals(Collections.emptyList(), log);

        src = new Source(5);
        s = Seq.<Integer, RuntimeException> of(src).appendIfEmpty(Arrays.asList(8, 9));
        it = s.iteratorEx();
        s.close();
        assertStopped(it, "appendIfEmpty(Collection)");
        assertEquals(0, src.hasNextCalls);

        // a close of this sequence behind the returned one does not suppress the check (SeqReview20260924Test Q2-09)
        final Seq<Integer, RuntimeException> upstream = Seq.of(new Source(0));
        final Seq<Integer, RuntimeException> t = upstream.throwIfEmpty();
        final Throwables.Iterator<Integer, RuntimeException> it2 = t.iteratorEx();
        upstream.close();
        assertThrows(NoSuchElementException.class, it2::hasNext);
    }

    /** As documented: appending an empty collection returns a sequence over this sequence's elements (not stopped). */
    @Test
    public void testF4_appendIfEmptyEmptyCollection_unchanged() {
        final Source src = new Source(3);
        final Seq<Integer, RuntimeException> s = Seq.<Integer, RuntimeException> of(src).appendIfEmpty(new ArrayList<>());
        final Throwables.Iterator<Integer, RuntimeException> it = s.iteratorEx();
        assertEquals(0, it.next());
        s.close();
        assertTrue(it.hasNext());
        assertEquals(1, it.next());

        // the same in Stream
        final Stream<Integer> st = Stream.of(new Source(3)).appendIfEmpty(new ArrayList<>());
        final Iterator<Integer> sit = st.iterator();
        assertEquals(0, sit.next());
        st.close();
        assertTrue(sit.hasNext());
    }

    /** The same after-close results as the iterator-backed Stream stages. */
    @Test
    public void testF4_sameAsStream() {
        final List<Integer> fallback = Arrays.asList(8, 9);
        final List<Function<Seq<Integer, RuntimeException>, Seq<Integer, RuntimeException>>> seqStages = Arrays.asList(s -> s.ifEmpty(() -> {
        }), Seq::throwIfEmpty, s -> s.appendIfEmpty(fallback), s -> s.appendIfEmpty(8, 9), s -> s.defaultIfEmpty(8));
        final List<Function<Stream<Integer>, Stream<Integer>>> streamStages = Arrays.asList(s -> s.ifEmpty(() -> {
        }), Stream::throwIfEmpty, s -> s.appendIfEmpty(fallback), s -> s.appendIfEmpty(8, 9), s -> s.defaultIfEmpty(8));

        for (int i = 0; i < seqStages.size(); i++) {
            for (final int size : new int[] { 0, 1, 3 }) {
                if (size == 0 && i < 2) {
                    continue; // nothing to take before the close
                }

                final List<String> seqLog = new ArrayList<>();
                final Seq<Integer, RuntimeException> s = seqStages.get(i).apply(Seq.of(new Source(size)));
                final Throwables.Iterator<Integer, RuntimeException> it = s.iteratorEx();
                seqLog.add(String.valueOf(it.next()));
                s.close();
                seqLog.add(String.valueOf(it.hasNext()));

                final List<String> streamLog = new ArrayList<>();
                final Stream<Integer> st = streamStages.get(i).apply(Stream.of(new Source(size)));
                final Iterator<Integer> sit = st.iterator();
                streamLog.add(String.valueOf(sit.next()));
                st.close();
                streamLog.add(String.valueOf(sit.hasNext()));

                assertEquals(streamLog, seqLog, "stage " + i + " size " + size);
            }
        }
    }

    /** Results, actions and close handlers without a close in between: unchanged. */
    @Test
    public void testF4_resultsWithoutClose_unchanged() {
        final AtomicInteger actions = new AtomicInteger();
        assertEquals(Arrays.asList(1, 2), Seq.<Integer, RuntimeException> of(1, 2).ifEmpty(actions::incrementAndGet).toList());
        assertEquals(0, actions.get());
        assertEquals(Collections.emptyList(), Seq.<Integer, RuntimeException> empty().ifEmpty(actions::incrementAndGet).toList());
        assertEquals(1, actions.get());
        assertEquals(3, Seq.<Integer, RuntimeException> of(1, 2, 3).ifEmpty(actions::incrementAndGet).count());
        assertEquals(Arrays.asList(2, 4), Seq.<Integer, RuntimeException> of(1, 2).ifEmpty(actions::incrementAndGet).map(x -> x * 2).toList());
        assertEquals(1, actions.get());
        assertThrows(NoSuchElementException.class, () -> Seq.<Integer, RuntimeException> empty().throwIfEmpty().toList());

        assertEquals(Arrays.asList(8, 9), Seq.<Integer, RuntimeException> empty().appendIfEmpty(Arrays.asList(8, 9)).toList());
        assertEquals(Arrays.asList(1), Seq.<Integer, RuntimeException> of(1).appendIfEmpty(Arrays.asList(8, 9)).toList());
        assertEquals(Arrays.asList(8, 9), Seq.<Integer, RuntimeException> empty().appendIfEmpty(8, 9).toList());
        assertEquals(Arrays.asList(7), Seq.<Integer, RuntimeException> empty().defaultIfEmpty(7).toList());
        assertEquals(2, Seq.<Integer, RuntimeException> empty().appendIfEmpty(Arrays.asList(8, 9)).count());
        assertEquals(Arrays.asList(3, 1, 2), Seq.<Integer, RuntimeException> of(3, 1, 2).appendIfEmpty(Arrays.asList(8, 9)).toList());

        // the sort order known before ifEmpty is kept
        assertEquals(Arrays.asList(1, 2, 3), Seq.<Integer, RuntimeException> of(3, 1, 2).sorted().ifEmpty(actions::incrementAndGet).toList());

        // every close handler runs once, also when the returned sequence is closed twice
        final AtomicInteger upstreamCloses = new AtomicInteger();
        final AtomicInteger downstreamCloses = new AtomicInteger();
        final Seq<Integer, RuntimeException> s = Seq.<Integer, RuntimeException> of(1, 2)
                .onClose(upstreamCloses::incrementAndGet)
                .ifEmpty(actions::incrementAndGet)
                .onClose(downstreamCloses::incrementAndGet);
        assertEquals(Arrays.asList(1, 2), s.toList());
        s.close();
        assertEquals(1, upstreamCloses.get());
        assertEquals(1, downstreamCloses.get());

        final AtomicInteger closes = new AtomicInteger();
        final Seq<Integer, RuntimeException> a = Seq.<Integer, RuntimeException> of(1).onClose(closes::incrementAndGet).appendIfEmpty(Arrays.asList(8));
        a.close();
        a.close();
        assertEquals(1, closes.get());
    }
}
