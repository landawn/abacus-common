package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.landawn.abacus.TestBase;

/**
 * Round 20 of the deep review 2026-11-30 (owner: "make Seq.splitAt work the same as Stream.splitAt"): the second part
 * of {@code Seq.splitAt(int)} and {@code Seq.splitAt(Predicate)} takes over the close of the sequence that splitAt was
 * called on - and with it the source's close handlers - when it is pulled, as the second part of the iterator-backed
 * {@code Stream.splitAt} does (see {@code DeepReview20261127G01Test#testSplitAtSecondPartOwnsSourceCloseHandlers}). The
 * close of the returned sequence then leaves the source open for that part. Before, it closed the source in any case,
 * so {@code Seq.ofLines(file).splitAt(2).toList().get(1).toList()} returned an empty list.
 */
public class DeepReview20261130SplitAtHandOverSeqTest extends TestBase {

    @TempDir
    File tempDir;

    private static Iterator<Integer> it(final Integer... a) {
        return Arrays.asList(a).iterator();
    }

    // Both kinds of source: an iterator and an array.
    private static List<Function<AtomicInteger, Seq<Integer, RuntimeException>>> sources(final Integer... a) {
        return Arrays.asList(closed -> Seq.<Integer, RuntimeException> of(it(a)).onClose(closed::incrementAndGet),
                closed -> Seq.<Integer, RuntimeException> of(a).onClose(closed::incrementAndGet));
    }

    @Test
    public void splitAtIntSecondPartOwnsTheSourceCloseHandlers() {
        for (final Function<AtomicInteger, Seq<Integer, RuntimeException>> source : sources(0, 1, 2, 3, 4)) {
            final AtomicInteger closed = new AtomicInteger();
            final List<Seq<Integer, RuntimeException>> parts = source.apply(closed).splitAt(2).toList();
            assertEquals(0, closed.get()); // the returned sequence is closed, but the pulled second part owns the source
            assertEquals(Arrays.asList(0, 1), parts.get(0).toList());
            assertEquals(0, closed.get());
            assertEquals(Arrays.asList(2, 3, 4), parts.get(1).toList());
            assertEquals(1, closed.get());
            parts.get(1).close();
            assertEquals(1, closed.get());
        }
    }

    @Test
    public void splitAtPredicateSecondPartOwnsTheSourceCloseHandlers() {
        for (final Function<AtomicInteger, Seq<Integer, RuntimeException>> source : sources(0, 1, 2, 3, 4)) {
            final AtomicInteger closed = new AtomicInteger();
            final List<Seq<Integer, RuntimeException>> parts = source.apply(closed).splitAt(x -> x == 3).toList();
            assertEquals(0, closed.get());
            assertEquals(Arrays.asList(0, 1, 2), parts.get(0).toList());
            assertEquals(0, closed.get());
            assertEquals(Arrays.asList(3, 4), parts.get(1).toList());
            assertEquals(1, closed.get());
        }
    }

    // As Stream.splitAt(int) over an iterator: the second part takes the handlers over even when it is empty.
    @Test
    public void splitAtIntEmptySecondPartStillOwnsTheSourceCloseHandlers() {
        for (final Function<AtomicInteger, Seq<Integer, RuntimeException>> source : sources(0, 1)) {
            final AtomicInteger closed = new AtomicInteger();
            final List<Seq<Integer, RuntimeException>> parts = source.apply(closed).splitAt(5).toList();
            assertEquals(0, closed.get());
            assertEquals(Arrays.asList(0, 1), parts.get(0).toList());
            assertEquals(Collections.emptyList(), parts.get(1).toList());
            assertEquals(1, closed.get());
        }
    }

    // As Stream.splitAt(Predicate) (StreamDeepReviewCoverageTest#testSplitAtPredicateEmptyTailKeepsHandlersOnTheOuterStream):
    // when where never matches, the empty second part does not take the handlers; the returned sequence keeps them.
    @Test
    public void splitAtPredicateWithoutMatchKeepsTheHandlersOnTheReturnedSequence() {
        for (final Function<AtomicInteger, Seq<Integer, RuntimeException>> source : sources(1, 2, 3)) {
            final AtomicInteger closed = new AtomicInteger();
            final List<Seq<Integer, RuntimeException>> parts = source.apply(closed).splitAt(x -> x > 5).toList();
            assertEquals(1, closed.get()); // closed by the terminal operation on the returned sequence
            assertEquals(Arrays.asList(1, 2, 3), parts.get(0).toList());
            assertEquals(Collections.emptyList(), parts.get(1).toList());
            assertEquals(1, closed.get());
        }
    }

    // Until the second part is pulled, the returned sequence closes the source, as before.
    @Test
    public void secondPartNotPulledLeavesTheHandlersOnTheReturnedSequence() {
        for (final Function<AtomicInteger, Seq<Integer, RuntimeException>> source : sources(0, 1, 2, 3, 4)) {
            AtomicInteger closed = new AtomicInteger();
            assertEquals(Arrays.asList(0, 1), source.apply(closed).splitAt(2).first().get().toList());
            assertEquals(1, closed.get());

            closed = new AtomicInteger();
            assertEquals(2, source.apply(closed).splitAt(2).count());
            assertEquals(1, closed.get());

            closed = new AtomicInteger();
            assertEquals(0, source.apply(closed).splitAt(x -> x == 3).skip(2).count());
            assertEquals(1, closed.get());

            closed = new AtomicInteger();
            final Seq<Seq<Integer, RuntimeException>, RuntimeException> notTraversed = source.apply(closed).splitAt(2);
            notTraversed.close();
            assertEquals(1, closed.get());
        }
    }

    // The safe pattern of the old Javadoc still closes the source exactly once: the second part closes it inside
    // forEach, and the close of the returned sequence then leaves it alone.
    @Test
    public void consumingThePartsInPlaceClosesTheSourceOnce() {
        for (final Function<AtomicInteger, Seq<Integer, RuntimeException>> source : sources(0, 1, 2, 3, 4)) {
            final AtomicInteger closed = new AtomicInteger();
            final List<List<Integer>> collected = new ArrayList<>();
            source.apply(closed).splitAt(2).forEach(part -> collected.add(part.toList()));
            assertEquals(Arrays.asList(Arrays.asList(0, 1), Arrays.asList(2, 3, 4)), collected);
            assertEquals(1, closed.get());
        }
    }

    // A downstream stage of the returned sequence closes it through its parent handler: the pulled second part still
    // owns the source.
    @Test
    public void downstreamStageOfTheReturnedSequence() {
        for (final Function<AtomicInteger, Seq<Integer, RuntimeException>> source : sources(0, 1, 2, 3, 4)) {
            final AtomicInteger closed = new AtomicInteger();
            final List<Seq<Integer, RuntimeException>> parts = source.apply(closed).splitAt(2).filter(s -> true).toList();
            assertEquals(0, closed.get());
            assertEquals(Arrays.asList(2, 3, 4), parts.get(1).toList());
            assertEquals(1, closed.get());
        }
    }

    // Closing the second part closes the sequence that splitAt was called on (a ParentCloseHandler, as every derived
    // sequence has), and with it the source.
    @Test
    public void closingTheSecondPartClosesTheSequenceSplitAtWasCalledOn() {
        final AtomicInteger closed = new AtomicInteger();
        final Seq<Integer, RuntimeException> source = Seq.<Integer, RuntimeException> of(it(0, 1, 2, 3)).onClose(closed::incrementAndGet);
        final List<Seq<Integer, RuntimeException>> parts = source.splitAt(1).toList();
        parts.get(1).close();
        assertEquals(1, closed.get());
        assertThrows(IllegalStateException.class, source::toList);
    }

    @Test
    public void secondPartReadsThePulledSourceAfterTheReturnedSequenceIsClosed() throws IOException {
        final File file = new File(tempDir, "lines.txt");
        Files.write(file.toPath(), Arrays.asList("a", "b", "c", "d", "e"), StandardCharsets.UTF_8);

        final AtomicInteger closed = new AtomicInteger();
        final List<Seq<String, IOException>> parts = Seq.ofLines(file).onClose(closed::incrementAndGet).splitAt(2).toList();
        assertEquals(0, closed.get());
        assertEquals(Arrays.asList("a", "b"), parts.get(0).toList());
        assertEquals(Arrays.asList("c", "d", "e"), parts.get(1).toList()); // was [] before round 20
        assertEquals(1, closed.get());

        final AtomicInteger closed2 = new AtomicInteger();
        final List<Seq<String, IOException>> parts2 = Seq.ofLines(file).onClose(closed2::incrementAndGet).splitAt(s -> s.equals("d")).toList();
        assertEquals(Arrays.asList("a", "b", "c"), parts2.get(0).toList());
        assertEquals(Arrays.asList("d", "e"), parts2.get(1).toList());
        assertEquals(1, closed2.get());
    }
}
