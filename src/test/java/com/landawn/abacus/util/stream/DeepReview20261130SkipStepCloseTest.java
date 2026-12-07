package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.IntIterator;

/**
 * Round 21 of the deep review 2026-11-30: {@code skip(n)} and {@code step(n)} stop once their stream is closed while
 * they read a long run of skipped elements - {@code skip} checks at its 1024-element re-check point, {@code step} skips
 * a gap of more than 1,024 elements over an upstream that reads them in parts and checks between parts. A reader thread
 * of a downstream {@code buffered()} (or parallel) stage inside such a skip over an endless source used to keep reading
 * for ever after the pipeline was closed (round 19 left them: they are bounded by n, but n can be Long.MAX_VALUE). The
 * seven primitive skips also got Stream.skip's end latch (round 16).
 */
public class DeepReview20261130SkipStepCloseTest extends TestBase {

    private static Stream<Integer> endless(final AtomicLong reads) {
        return Stream.of(new Iterator<Integer>() {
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

    private static IntStream endlessInts(final AtomicLong reads) {
        return IntStream.of(new IntIterator() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public int nextInt() {
                reads.incrementAndGet();
                return 2;
            }
        });
    }

    /** Reads the one element, closes, and returns the reads made in 300 ms, 200 ms after the close. */
    private static long readsAfterClose(final AtomicLong reads, final Stream<?> s) throws InterruptedException {
        final Iterator<?> it = s.iterator();
        it.next();
        s.close();
        Thread.sleep(200);
        final long a = reads.get();
        Thread.sleep(300);
        return reads.get() - a;
    }

    private static Map<String, Function<AtomicLong, Stream<?>>> cases() {
        final Map<String, Function<AtomicLong, Stream<?>>> m = new LinkedHashMap<>();
        final long max = Long.MAX_VALUE;

        m.put("Stream.skip", r -> Stream.concat(Stream.of(-1), endless(r).skip(max)));
        m.put("Stream.step", r -> Stream.concat(Stream.of(-1), endless(r).step(max).skip(1)));
        m.put("Stream.map.skip", r -> Stream.concat(Stream.of(-1), endless(r).map(x -> x).skip(max)));
        m.put("Stream.map.step", r -> Stream.concat(Stream.of(-1), endless(r).map(x -> x).step(max).skip(1)));
        m.put("Stream.step(2^40)", r -> Stream.concat(Stream.of(-1), endless(r).step(1L << 40).skip(1)));

        m.put("IntStream.of(IntIterator).skip", r -> Stream.concat(Stream.of(-1), endlessInts(r).skip(max).boxed()));
        m.put("IntStream.of(IntIterator).step", r -> Stream.concat(Stream.of(-1), endlessInts(r).step(max).skip(1).boxed()));
        m.put("IntStream.skip", r -> Stream.concat(Stream.of(-1), endless(r).mapToInt(x -> x).skip(max).boxed()));
        m.put("IntStream.step", r -> Stream.concat(Stream.of(-1), endless(r).mapToInt(x -> x).step(max).skip(1).boxed()));
        m.put("LongStream.skip", r -> Stream.concat(Stream.of(-1), endless(r).mapToLong(x -> x).skip(max).boxed()));
        m.put("LongStream.step", r -> Stream.concat(Stream.of(-1), endless(r).mapToLong(x -> x).step(max).skip(1).boxed()));
        m.put("DoubleStream.skip", r -> Stream.concat(Stream.of(-1), endless(r).mapToDouble(x -> x).skip(max).boxed()));
        m.put("DoubleStream.step", r -> Stream.concat(Stream.of(-1), endless(r).mapToDouble(x -> x).step(max).skip(1).boxed()));
        m.put("FloatStream.skip", r -> Stream.concat(Stream.of(-1), endless(r).mapToFloat(x -> x).skip(max).boxed()));
        m.put("FloatStream.step", r -> Stream.concat(Stream.of(-1), endless(r).mapToFloat(x -> x).step(max).skip(1).boxed()));
        m.put("CharStream.skip", r -> Stream.concat(Stream.of(-1), endless(r).mapToChar(x -> 'b').skip(max).boxed()));
        m.put("CharStream.step", r -> Stream.concat(Stream.of(-1), endless(r).mapToChar(x -> 'b').step(max).skip(1).boxed()));
        m.put("ByteStream.skip", r -> Stream.concat(Stream.of(-1), endless(r).mapToByte(x -> (byte) 2).skip(max).boxed()));
        m.put("ByteStream.step", r -> Stream.concat(Stream.of(-1), endless(r).mapToByte(x -> (byte) 2).step(max).skip(1).boxed()));
        m.put("ShortStream.skip", r -> Stream.concat(Stream.of(-1), endless(r).mapToShort(x -> (short) 2).skip(max).boxed()));
        m.put("ShortStream.step", r -> Stream.concat(Stream.of(-1), endless(r).mapToShort(x -> (short) 2).step(max).skip(1).boxed()));

        return m;
    }

    @Test
    public void testBufferedReaderStopsInsideALongSkipOrStepWhenClosed() throws InterruptedException {
        final List<String> spinning = new ArrayList<>();

        for (final Map.Entry<String, Function<AtomicLong, Stream<?>>> e : cases().entrySet()) {
            final AtomicLong reads = new AtomicLong();
            final long after = readsAfterClose(reads, e.getValue().apply(reads).buffered(4));

            if (after != 0) {
                spinning.add(e.getKey() + " (+" + after + " reads)"); // r174: the reader read on for ever
            }
        }

        assertEquals(List.of(), spinning);
    }

    // The same through a parallel stage, whose workers read the skipping stage.
    @Test
    public void testParallelWorkersStopInsideALongSkipOrStepWhenClosed() throws InterruptedException {
        final AtomicLong reads = new AtomicLong();
        assertEquals(0, readsAfterClose(reads, Stream.concat(Stream.of(-1), endless(reads).skip(Long.MAX_VALUE)).parallel(2).map(x -> x)));

        final AtomicLong readsI = new AtomicLong();
        assertEquals(0, readsAfterClose(readsI,
                Stream.concat(Stream.of(-1), endless(readsI).mapToInt(x -> x).step(Long.MAX_VALUE).skip(1).boxed()).parallel(2).map(x -> x)));
    }

    // An iterator obtained before close(): a skip or a gap of more than 1,024 elements that it then reads ends there.
    @Test
    public void testIteratorObtainedBeforeCloseStopsInALongSkipOrGap() {
        final Stream<Integer> skipped = Stream.of(range(10_000).iterator()).skip(5_000);
        final Iterator<Integer> it1 = skipped.iterator();
        skipped.close();
        assertFalse(it1.hasNext()); // r174: 5000
        assertThrows(NoSuchElementException.class, it1::next);

        final Stream<Integer> stepped = Stream.of(range(10_000).iterator()).step(5_000);
        final Iterator<Integer> it2 = stepped.iterator();
        assertEquals(0, it2.next());
        stepped.close();
        assertFalse(it2.hasNext()); // r174: 5000
        assertThrows(NoSuchElementException.class, it2::next);

        final IntStream intSkipped = IntStream.of(IntIterator.of(ints(10_000))).skip(5_000);
        final IntIterator it3 = intSkipped.iterator();
        intSkipped.close();
        assertFalse(it3.hasNext());

        final IntStream intStepped = IntStream.of(IntIterator.of(ints(10_000))).map(x -> x).step(5_000);
        final IntIterator it4 = intStepped.iterator();
        assertEquals(0, it4.nextInt());
        intStepped.close();
        assertFalse(it4.hasNext());
    }

    // Unchanged while nothing is closed: long skips and gaps over every kind of upstream give the same results.
    @Test
    public void testLongSkipsAndGapsUnchanged() {
        final List<Integer> list = range(12_000);

        for (final int step : new int[] { 1_025, 2_048, 3_000, 5_000, 11_999, 12_000, 50_000 }) {
            final List<Integer> expected = new ArrayList<>();

            for (int i = 0; i < 12_000; i += step) {
                expected.add(i);
            }

            assertEquals(expected, Stream.of(list.iterator()).step(step).toList(), "iterator " + step);
            assertEquals(expected, Stream.of(list).step(step).toList(), "collection " + step);
            assertEquals(expected, Stream.of(list.toArray(new Integer[0])).step(step).toList(), "array " + step);
            assertEquals(expected, Stream.of(list.iterator()).map(x -> x).step(step).toList(), "map " + step);
            assertEquals(expected, Stream.of(list.iterator()).skip(0).filter(x -> true).step(step).toList(), "filter " + step);
            assertEquals(expected.size(), Stream.of(list.iterator()).step(step).count(), "count " + step);
            assertEquals(expected, Stream.of(list.iterator()).mapToInt(x -> x).step(step).boxed().toList(), "int " + step);
            assertEquals(expected, IntStream.of(IntIterator.of(ints(12_000))).step(step).boxed().toList(), "IntIterator " + step);
            assertEquals(expected, Stream.of(list.iterator()).mapToLong(x -> x).step(step).boxed().map(Long::intValue).toList(), "long " + step);
            assertEquals(expected, Stream.of(list.iterator()).step(step).limit(1_000).toList(), "limit " + step);
        }

        assertEquals(List.of(0), Stream.of(list.iterator()).step(Long.MAX_VALUE).toList());
        assertEquals(List.of(0), Stream.of(list.iterator()).map(x -> x).step(Long.MAX_VALUE).toList());
        assertEquals(List.of(0), Stream.of(list.iterator()).mapToInt(x -> x).step(Long.MAX_VALUE).boxed().toList());
        // An upstream with an advance(n) of its own (cycled) is still skipped by it in one call per gap.
        assertEquals(List.of(1, 2, 3), Stream.of(1, 2, 3).cycled().step(3_001).limit(3).toList());

        for (final long n : new long[] { 1_023, 1_024, 1_025, 5_000, 11_999, 12_000, 12_001, Long.MAX_VALUE }) {
            final List<Integer> expected = n >= 12_000 ? List.of() : list.subList((int) n, 12_000);
            assertEquals(expected, Stream.of(list.iterator()).skip(n).toList(), "skip " + n);
            assertEquals(expected.size(), Stream.of(list.iterator()).skip(n).count(), "skip count " + n);
            assertEquals(expected, Stream.of(list.iterator()).mapToInt(x -> x).skip(n).boxed().toList(), "int skip " + n);
            assertEquals(expected.size(), Stream.of(list.iterator()).mapToInt(x -> x).skip(n).count(), "int skip count " + n);
            assertEquals(expected.size(), Stream.of(list.iterator()).mapToInt(x -> x).skip(n).toArray().length, "int skip toArray " + n);
            assertEquals(expected.size(), Stream.of(list.iterator()).mapToDouble(x -> x).skip(n).toList().size(), "double skip toList " + n);
        }

        // A primitive skip followed by a step whose gap is skipped resumably through it.
        assertEquals(List.of(2_000, 5_000, 8_000, 11_000), Stream.of(list.iterator()).mapToInt(x -> x).skip(2_000).step(3_000).boxed().toList());
    }

    // A source failure inside a part of a long gap: the retried call skips the rest of the gap (the stride is kept).
    @Test
    public void testFailureInsideALongGapResumes() {
        final int[] calls = { 0 };
        final Iterator<Integer> failsOnce = new Iterator<>() {
            int c = 0;

            @Override
            public boolean hasNext() {
                return c < 7_000;
            }

            @Override
            public Integer next() {
                if (c == 1_500 && calls[0]++ == 0) {
                    throw new IllegalStateException("once");
                }

                return c++;
            }
        };

        final Iterator<Integer> it = Stream.of(failsOnce).step(3_000).iterator();
        assertEquals(0, it.next());
        assertThrows(IllegalStateException.class, it::hasNext);
        assertEquals(3_000, it.next());
        assertEquals(6_000, it.next());
        assertFalse(it.hasNext());
    }

    // The seven primitive skips latch an end inside the skip, as Stream.skip does since round 16: a source that reports
    // its end once and then delivers more is not read on after it.
    @Test
    public void testPrimitiveSkipLatchesTheEndInsideTheSkip() {
        final IntIterator reportsEndOnceAt3 = new IntIterator() {
            int c = 0;
            boolean reported = false;

            @Override
            public boolean hasNext() {
                if (c == 3 && !reported) {
                    reported = true;
                    return false;
                }

                return c < 10;
            }

            @Override
            public int nextInt() {
                if (c >= 10) {
                    throw new NoSuchElementException();
                }

                return c++;
            }
        };

        assertEquals(0, IntStream.of(reportsEndOnceAt3).skip(5).count()); // r174: 5 (elements 5..9)
    }

    private static List<Integer> range(final int n) {
        final List<Integer> list = new ArrayList<>(n);

        for (int i = 0; i < n; i++) {
            list.add(i);
        }

        return list;
    }

    private static int[] ints(final int n) {
        final int[] a = new int[n];

        for (int i = 0; i < n; i++) {
            a[i] = i;
        }

        return a;
    }
}
