package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Tests for the code review of the deep review 2026-11-30: {@code Seq.split(int, Collector)} stops once the sequence
 * is closed, as {@code Seq.split(int, IntFunction)} and {@code Stream.split(int, Collector)} do.
 */
public class DeepReview20261130SeqSplitCollectorCloseTest extends TestBase {

    private static Iterator<Integer> countingSource(final int n, final AtomicInteger reads) {
        return new Iterator<>() {
            private int next = 0;

            @Override
            public boolean hasNext() {
                return next < n;
            }

            @Override
            public Integer next() {
                reads.incrementAndGet();
                return next++;
            }
        };
    }

    @Test
    public void testIteratorObtainedBeforeCloseReportsNoFurtherChunk() {
        final AtomicInteger reads = new AtomicInteger();
        final Seq<List<Integer>, RuntimeException> seq = Seq.<Integer, RuntimeException> of(countingSource(100, reads)).split(3, Collectors.toList());
        final Throwables.Iterator<List<Integer>, RuntimeException> iter = seq.iteratorEx();

        assertTrue(iter.hasNext());
        assertEquals(Arrays.asList(0, 1, 2), iter.next());

        seq.close();

        final int readsAtClose = reads.get();

        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(0, iter.count());
        iter.advance(2);
        assertFalse(iter.hasNext());
        assertEquals(readsAtClose, reads.get());
    }

    @Test
    public void testBehavesLikeTheCollectionSupplierOverloadAfterClose() {
        final AtomicInteger reads = new AtomicInteger();
        final Seq<java.util.ArrayList<Integer>, RuntimeException> seq = Seq.<Integer, RuntimeException> of(countingSource(100, reads))
                .split(3, java.util.ArrayList::new);
        final Throwables.Iterator<java.util.ArrayList<Integer>, RuntimeException> iter = seq.iteratorEx();

        assertEquals(Arrays.asList(0, 1, 2), iter.next());
        seq.close();
        assertFalse(iter.hasNext());
        assertEquals(0, iter.count());
        assertEquals(3, reads.get());
    }

    @Test
    public void testUntouchedIteratorAfterClose() {
        final AtomicInteger reads = new AtomicInteger();
        final Seq<List<Integer>, RuntimeException> seq = Seq.<Integer, RuntimeException> of(countingSource(10, reads)).split(4, Collectors.toList());
        final Throwables.Iterator<List<Integer>, RuntimeException> iter = seq.iteratorEx();

        seq.close();

        assertFalse(iter.hasNext());
        assertEquals(0, iter.count());
        assertEquals(0, reads.get());
    }

    @Test
    public void testCloseFromTheSourceEndsTheIteration() {
        final Seq<?, RuntimeException>[] holder = new Seq[1];
        final Iterator<Integer> source = new Iterator<>() {
            private int next = 0;

            @Override
            public boolean hasNext() {
                if (next == 3) {
                    holder[0].close(); // the source closes the sequence while the stage asks it for the second chunk
                }

                return next < 9;
            }

            @Override
            public Integer next() {
                return next++;
            }
        };

        final Seq<List<Integer>, RuntimeException> seq = Seq.<Integer, RuntimeException> of(source).split(3, Collectors.toList());
        holder[0] = seq;
        final Throwables.Iterator<List<Integer>, RuntimeException> iter = seq.iteratorEx();

        assertEquals(Arrays.asList(0, 1, 2), iter.next());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testResultsAreUnchangedWithoutAnEarlyClose() {
        assertEquals(Arrays.asList(Arrays.asList(1, 2, 3), Arrays.asList(4, 5, 6), Arrays.asList(7)),
                Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5, 6, 7).split(3, Collectors.toList()).toList());
        assertEquals(Arrays.asList(Arrays.asList(1, 2), Arrays.asList(3, 4)),
                Seq.<Integer, RuntimeException> of(1, 2, 3, 4).split(2, Collectors.toList()).toList());
        assertEquals(Collections.emptyList(), Seq.<Integer, RuntimeException> empty().split(2, Collectors.toList()).toList());
        assertEquals(3, Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5, 6, 7).split(3, Collectors.toList()).count());
        assertEquals(Arrays.asList(Arrays.asList(4, 5, 6), Arrays.asList(7)),
                Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5, 6, 7).split(3, Collectors.toList()).skip(1).toList());
        assertEquals(Arrays.asList(6, 15, 7), Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5, 6, 7).split(3, Collectors.summingInt(x -> x)).toList());
    }

    @Test
    public void testCloseHandlersRunExactlyOnce() {
        final AtomicInteger upstreamClosed = new AtomicInteger();
        final AtomicInteger downstreamClosed = new AtomicInteger();
        final Seq<List<Integer>, RuntimeException> seq = Seq.<Integer, RuntimeException> of(1, 2, 3, 4, 5)
                .onClose(upstreamClosed::incrementAndGet)
                .split(2, Collectors.toList())
                .onClose(downstreamClosed::incrementAndGet);

        assertEquals(3, seq.toList().size());
        seq.close();

        assertEquals(1, upstreamClosed.get());
        assertEquals(1, downstreamClosed.get());
    }
}
