package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Review 2026-11-26: Seq.concat (and append/prepend(Seq)) closed during traversal - e.g. by an onEach/filter callback
 * of one of its inputs - reports no further elements, as Stream.concat does (r153: IllegalStateException when traversal
 * activated the next, already closed, input).
 */
public class ReviewFixes20261126gSeqConcatTest extends TestBase {

    @Test
    @SuppressWarnings("unchecked")
    public void testConcatClosedByAnInputCallbackStops() throws Exception {
        final Seq<Integer, Exception>[] combined = new Seq[1];
        final Seq<Integer, Exception> first = Seq.<Integer, Exception> of(1, 2).onEach(x -> {
            if (x == 1) {
                combined[0].close();
            }
        });
        combined[0] = Seq.concat(List.of(first, Seq.<Integer, Exception> of(3)));
        assertEquals(Arrays.asList(1), combined[0].toList()); // r153: IllegalStateException

        final Seq<Integer, Exception>[] c2 = new Seq[1];
        c2[0] = Seq.concat(Seq.<Integer, Exception> of(1).onEach(x -> c2[0].close()), Seq.<Integer, Exception> of(2));
        assertEquals(1, c2[0].count());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void testConcatClosedInHasNextAndViaAppend() throws Exception {
        final Seq<Integer, Exception>[] combined = new Seq[1];
        combined[0] = Seq.<Integer, Exception> of(1, 2, 3).filter(x -> {
            if (x == 2) {
                combined[0].close();
            }
            return true;
        }).append(Seq.<Integer, Exception> of(4));
        assertEquals(Arrays.asList(1), combined[0].toList());

        // closed by the last element of an input: the next input is not activated, but it is closed
        final Seq<Integer, Exception>[] c2 = new Seq[1];
        final AtomicInteger closes = new AtomicInteger();
        c2[0] = Seq.<Integer, Exception> of(1).onEach(x -> c2[0].close()).append(Seq.<Integer, Exception> of(2).onClose(closes::incrementAndGet));
        assertEquals(Arrays.asList(1), c2[0].toList());
        assertEquals(1, closes.get());

        final Seq<Integer, Exception>[] c3 = new Seq[1];
        c3[0] = Seq.<Integer, Exception> of(9).prepend(Seq.<Integer, Exception> of(1).onEach(x -> c3[0].close()));
        assertEquals(Arrays.asList(1), c3[0].toList());
    }

    @Test
    public void testConcatOfAnInputClosedBeforehandStillFails() {
        final Seq<Integer, Exception> closedEarly = Seq.<Integer, Exception> of(9);
        closedEarly.close();
        assertThrows(IllegalStateException.class, () -> Seq.concat(List.of(Seq.<Integer, Exception> of(1), closedEarly)).toList());
    }

    @Test
    public void testConcatUnchanged() throws Exception {
        assertEquals(Arrays.asList(1, 2, 3), Seq.concat(List.of(Seq.<Integer, Exception> of(1, 2), Seq.<Integer, Exception> of(3))).toList());
        assertEquals(Arrays.asList(1, 3), Seq.concat(Arrays.asList(Seq.<Integer, Exception> of(1), null, Seq.<Integer, Exception> of(3))).toList());
        assertEquals(0, Seq.concat(List.<Seq<Integer, Exception>> of()).count());

        final AtomicInteger closes = new AtomicInteger();
        try (Seq<Integer, Exception> s = Seq.concat(
                List.of(Seq.<Integer, Exception> of(1).onClose(closes::incrementAndGet), Seq.<Integer, Exception> of(2).onClose(closes::incrementAndGet)))) {
            assertEquals(1, s.first().orElseThrow());
        }
        assertEquals(2, closes.get());
    }
}
