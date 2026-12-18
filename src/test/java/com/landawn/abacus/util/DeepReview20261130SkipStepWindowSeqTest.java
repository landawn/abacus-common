package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Round 21 of the deep review 2026-11-30, Seq side: {@code skip(n)} and {@code step(n)} stop once the sequence is closed
 * while they read a long run of skipped elements (checked at their 1024-element re-check point), and a window of
 * {@code sliding(..)} or a chunk of {@code split(int, ..)} cut short by the end of the source ends the sequence without
 * asking the source again.
 */
public class DeepReview20261130SkipStepWindowSeqTest extends TestBase {

    private static Seq<Integer, RuntimeException> endless(final AtomicLong reads) {
        return Seq.of(new Iterator<Integer>() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public Integer next() {
                reads.incrementAndGet();
                return 2;
            }
        });
    }

    private static Iterator<Integer> reportsEndOnceAt(final int size, final int endAt) {
        return new Iterator<>() {
            int c = 0;
            boolean reported = false;

            @Override
            public boolean hasNext() {
                if (c == endAt && !reported) {
                    reported = true;
                    return false;
                }

                return c < size;
            }

            @Override
            public Integer next() {
                if (c >= size) {
                    throw new NoSuchElementException();
                }

                return c++;
            }
        };
    }

    private static Iterator<Integer> counting(final int size, final AtomicInteger callsAfterEnd) {
        return new Iterator<>() {
            int c = 0;
            boolean ended = false;

            @Override
            public boolean hasNext() {
                if (ended) {
                    callsAfterEnd.incrementAndGet();
                }

                if (c >= size) {
                    ended = true;
                }

                return c < size;
            }

            @Override
            public Integer next() {
                if (c >= size) {
                    throw new NoSuchElementException();
                }

                return c++;
            }
        };
    }

    @SuppressWarnings("unchecked")
    @Test
    public void testBufferedReaderStopsInsideALongSkipOrStepWhenClosed() throws InterruptedException {
        final Map<String, Function<AtomicLong, Seq<?, RuntimeException>>> cases = new LinkedHashMap<>();
        cases.put("skip", r -> endless(r).skip(Long.MAX_VALUE));
        cases.put("step", r -> endless(r).step(Long.MAX_VALUE).skip(1));
        cases.put("map.skip", r -> endless(r).map(x -> x).skip(Long.MAX_VALUE));
        cases.put("map.step", r -> endless(r).map(x -> x).step(Long.MAX_VALUE).skip(1));
        final List<String> spinning = new ArrayList<>();

        for (final Map.Entry<String, Function<AtomicLong, Seq<?, RuntimeException>>> e : cases.entrySet()) {
            final AtomicLong reads = new AtomicLong();
            final Seq<Object, RuntimeException> s = Seq.<Object, RuntimeException> of(-1)
                    .append((Seq<Object, RuntimeException>) e.getValue().apply(reads))
                    .buffered(4);
            final Throwables.Iterator<Object, RuntimeException> it = s.iteratorEx();
            it.next();
            s.close();
            Thread.sleep(200);
            final long a = reads.get();
            Thread.sleep(300);
            final long after = reads.get() - a;

            if (after != 0) {
                spinning.add(e.getKey() + " (+" + after + " reads)"); // r174: the reader read on for ever
            }
        }

        assertEquals(List.of(), spinning);
    }

    // An iterator obtained before close(): a skip or a gap of more than 1,024 elements that it then reads ends there.
    @Test
    public void testIteratorObtainedBeforeCloseStopsInALongSkipOrGap() {
        final Seq<Integer, RuntimeException> skipped = Seq.<Integer, RuntimeException> of(range(10_000).iterator()).skip(5_000);
        final Throwables.Iterator<Integer, RuntimeException> it1 = skipped.iteratorEx();
        skipped.close();
        assertFalse(it1.hasNext()); // r174: 5000

        final Seq<Integer, RuntimeException> stepped = Seq.<Integer, RuntimeException> of(range(10_000).iterator()).step(5_000);
        final Throwables.Iterator<Integer, RuntimeException> it2 = stepped.iteratorEx();
        assertEquals(0, it2.next());
        stepped.close();
        assertFalse(it2.hasNext()); // r174: 5000
    }

    @Test
    public void closingFromASkippedValueStopsBeforeTheNextSelection() {
        for (final int step : new int[] { 2, 3, 1024, 1025, 1026 }) {
            final AtomicReference<Seq<Integer, RuntimeException>> owner = new AtomicReference<>();
            final AtomicInteger reads = new AtomicInteger();
            final Seq<Integer, RuntimeException> source = Seq.<Integer, RuntimeException> of(range(3 * step).iterator()).peek(value -> {
                if (reads.incrementAndGet() == step) {
                    owner.get().close();
                }
            });
            try (Seq<Integer, RuntimeException> stepped = source.step(step)) {
                owner.set(stepped);
                final var it = stepped.iteratorEx();
                assertEquals(0, it.next());
                assertFalse(it.hasNext());
                assertThrows(NoSuchElementException.class, it::next);
                assertEquals(step, reads.get());
            }
        }
    }

    @Test
    public void closingUpstreamFromASkippedValueStopsBeforeTheNextSelection() {
        for (final boolean probeFirst : new boolean[] { true, false }) {
            final AtomicReference<Seq<Integer, RuntimeException>> upstream = new AtomicReference<>();
            final List<Integer> reads = new ArrayList<>();
            final Seq<Integer, RuntimeException> source = Seq.<Integer, RuntimeException> of(List.of(0, 1, 2).iterator()).peek(value -> {
                reads.add(value);
                if (value == 1) {
                    // Closing the source directly bypasses the stepped sequence's close handlers.
                    upstream.get().close();
                }
            });
            upstream.set(source);

            try (Seq<Integer, RuntimeException> stepped = source.step(2)) {
                final var it = stepped.iteratorEx();
                assertEquals(0, it.next());
                if (probeFirst) {
                    assertFalse(it.hasNext());
                }
                assertThrows(NoSuchElementException.class, it::next);
                assertFalse(it.hasNext());
                assertEquals(List.of(0, 1), reads);
            }
        }
    }

    @Test
    public void repeatedShortGapsObserveCloseFromAnotherThread() throws Exception {
        final CountDownLatch started = new CountDownLatch(1);
        final AtomicLong reads = new AtomicLong();
        try (Seq<Integer, RuntimeException> stepped = endless(reads).step(2)) {
            final var it = stepped.iteratorEx();
            final FutureTask<Void> reader = new FutureTask<>(() -> {
                it.next();
                started.countDown();
                while (!Thread.currentThread().isInterrupted() && it.hasNext()) {
                    it.next();
                }
                return null;
            });
            Thread.ofPlatform().daemon().start(reader);
            try {
                assertTrue(started.await(10, TimeUnit.SECONDS));
                stepped.close();
                final long afterClose = reads.get();
                reader.get(10, TimeUnit.SECONDS);
                // A probe in progress can finish one selection and read the next single-element gap.
                assertTrue(reads.get() - afterClose <= 2);
            } finally {
                reader.cancel(true);
            }
        }
    }

    @Test
    public void aFailedReadInAShortGapResumesOnlyTheUnfinishedSkip() {
        final Iterator<Integer> input = new Iterator<>() {
            int next;
            boolean failed;

            @Override
            public boolean hasNext() {
                return next < 7;
            }

            @Override
            public Integer next() {
                if (next == 2 && !failed) {
                    failed = true;
                    throw new IllegalStateException("retry");
                }
                return next++;
            }
        };
        try (Seq<Integer, RuntimeException> stepped = Seq.<Integer, RuntimeException> of(input).step(3)) {
            final var it = stepped.iteratorEx();
            assertEquals(0, it.next());
            assertThrows(IllegalStateException.class, it::hasNext);
            assertEquals(3, it.next());
            assertEquals(6, it.next());
            assertFalse(it.hasNext());
        }
    }

    @Test
    public void testLongSkipsAndGapsUnchanged() {
        final List<Integer> list = range(12_000);

        for (final int step : new int[] { 1_025, 2_048, 3_000, 5_000, 12_000, 50_000 }) {
            final List<Integer> expected = new ArrayList<>();

            for (int i = 0; i < 12_000; i += step) {
                expected.add(i);
            }

            assertEquals(expected, Seq.<Integer, RuntimeException> of(list.iterator()).step(step).toList(), "iterator " + step);
            assertEquals(expected, Seq.<Integer, RuntimeException> of(list).step(step).toList(), "collection " + step);
            assertEquals(expected, Seq.<Integer, RuntimeException> of(list.iterator()).map(x -> x).step(step).toList(), "map " + step);
            assertEquals(expected.size(), Seq.<Integer, RuntimeException> of(list.iterator()).step(step).count(), "count " + step);
        }

        for (final long n : new long[] { 1_023, 1_024, 1_025, 5_000, 12_000, Long.MAX_VALUE }) {
            final List<Integer> expected = n >= 12_000 ? List.of() : list.subList((int) n, 12_000);
            assertEquals(expected, Seq.<Integer, RuntimeException> of(list.iterator()).skip(n).toList(), "skip " + n);
            assertEquals(expected.size(), Seq.<Integer, RuntimeException> of(list.iterator()).skip(n).count(), "skip count " + n);
        }
    }

    @Test
    public void testShortWindowOrChunkEndsTheSequence() {
        final List<List<Integer>> expected = List.of(List.of(0, 1, 2), List.of(3));

        assertEquals(expected, Seq.<Integer, RuntimeException> of(reportsEndOnceAt(10, 4)).sliding(3, 3).toList()); // r174: went on
        assertEquals(expected, Seq.<Integer, RuntimeException> of(reportsEndOnceAt(10, 4)).sliding(3, 3, Collectors.toList()).toList());
        assertEquals(expected, Seq.<Integer, RuntimeException> of(reportsEndOnceAt(10, 4)).split(3).toList());
        assertEquals(expected, Seq.<Integer, RuntimeException> of(reportsEndOnceAt(10, 4)).split(3, Collectors.toList()).toList());
        assertEquals(List.of(List.of(0, 1, 2, 3), List.of(2, 3, 4)), Seq.<Integer, RuntimeException> of(reportsEndOnceAt(10, 5)).sliding(4, 2).toList());
        assertEquals(2, Seq.<Integer, RuntimeException> of(reportsEndOnceAt(10, 4)).split(3).count());

        AtomicInteger after = new AtomicInteger();
        assertEquals(3, Seq.<Integer, RuntimeException> of(counting(10, after)).sliding(4, 4).toList().size());
        assertEquals(0, after.get()); // r174: 1

        after = new AtomicInteger();
        assertEquals(3, Seq.<Integer, RuntimeException> of(counting(10, after)).split(4).toList().size());
        assertEquals(0, after.get()); // r174: 1
    }

    @Test
    public void testOrdinarySlidingAndSplitUnchanged() {
        for (final int size : new int[] { 0, 1, 2, 3, 4, 7, 8, 9, 10, 25 }) {
            for (final int window : new int[] { 1, 2, 3, 4, 5 }) {
                for (final int increment : new int[] { 1, 2, 3, 4, 6 }) {
                    final List<List<Integer>> expected = expectedSliding(size, window, increment);
                    assertEquals(expected, Seq.<Integer, RuntimeException> of(range(size).iterator()).sliding(window, increment).toList(),
                            size + "/" + window + "/" + increment);
                    assertEquals(expected, Seq.<Integer, RuntimeException> of(range(size).iterator()).sliding(window, increment, Collectors.toList()).toList());
                    assertEquals(expected.size(), Seq.<Integer, RuntimeException> of(range(size).iterator()).sliding(window, increment).count());
                }

                final List<List<Integer>> chunks = expectedSliding(size, window, window);
                assertEquals(chunks, Seq.<Integer, RuntimeException> of(range(size).iterator()).split(window).toList(), size + "/" + window);
                assertEquals(chunks, Seq.<Integer, RuntimeException> of(range(size).iterator()).split(window, Collectors.toList()).toList());
            }
        }
    }

    private static List<List<Integer>> expectedSliding(final int size, final int window, final int increment) {
        final List<List<Integer>> result = new ArrayList<>();

        for (int start = 0; start < size; start += increment) {
            final List<Integer> w = new ArrayList<>();

            for (int i = start; i < Math.min(size, start + window); i++) {
                w.add(i);
            }

            result.add(w);

            if (start + window >= size) {
                break;
            }
        }

        return result;
    }

    private static List<Integer> range(final int n) {
        final List<Integer> list = new ArrayList<>(n);

        for (int i = 0; i < n; i++) {
            list.add(i);
        }

        return list;
    }
}
