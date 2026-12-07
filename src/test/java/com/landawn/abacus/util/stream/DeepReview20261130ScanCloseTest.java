package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.u;

/**
 * Round 19 of the deep review 2026-11-30: the stages that can read their source without bound while emitting nothing -
 * {@code filter} (and {@code skipNulls}, {@code intersection}, built on it), {@code dropWhile} (and {@code skipUntil}),
 * the sequential {@code mapPartial*}, {@code symmetricDifference} - stop once their stream is closed, checking once per
 * 1,024 elements in a row. A reader thread of a downstream {@code buffered()} (or parallel) stage that is inside such a
 * scan over an endless source used to keep reading for ever after the pipeline was closed on the consumer's thread.
 *
 * <p>Each case: {@code concat(one element, stage(endless source that never yields an element through the stage))
 * .buffered(4)}; the consumer reads the one element and closes the pipeline; the source must then come to rest.
 */
public class DeepReview20261130ScanCloseTest extends TestBase {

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

        m.put("Stream.filter", r -> Stream.concat(Stream.of(-1), endless(r).filter(x -> x == 1)));
        m.put("Stream.filter(p, onDrop)", r -> Stream.concat(Stream.of(-1), endless(r).filter(x -> x == 1, x -> {
        })));
        m.put("Stream.dropWhile", r -> Stream.concat(Stream.of(-1), endless(r).dropWhile(x -> true)));
        m.put("Stream.skipUntil", r -> Stream.concat(Stream.of(-1), endless(r).skipUntil(x -> false)));
        m.put("Stream.skipNulls", r -> Stream.concat(Stream.of(-1), endless(r).map(x -> (Integer) null).skipNulls()));
        m.put("Stream.intersection", r -> Stream.concat(Stream.of(-1), endless(r).intersection(List.of())));
        m.put("Stream.mapPartial", r -> Stream.concat(Stream.of(-1), endless(r).mapPartial(x -> u.Optional.<Integer> empty())));
        m.put("Stream.mapPartialToInt", r -> Stream.concat(Stream.of(-1), endless(r).mapPartialToInt(x -> u.OptionalInt.empty()).boxed()));
        m.put("Stream.mapPartialToLong", r -> Stream.concat(Stream.of(-1), endless(r).mapPartialToLong(x -> u.OptionalLong.empty()).boxed()));
        m.put("Stream.mapPartialToDouble", r -> Stream.concat(Stream.of(-1), endless(r).mapPartialToDouble(x -> u.OptionalDouble.empty()).boxed()));

        m.put("IntStream.filter", r -> Stream.concat(Stream.of(-1), endless(r).mapToInt(x -> x).filter(x -> x == 1).boxed()));
        m.put("IntStream.dropWhile", r -> Stream.concat(Stream.of(-1), endless(r).mapToInt(x -> x).dropWhile(x -> true).boxed()));
        m.put("IntStream.skipUntil", r -> Stream.concat(Stream.of(-1), endless(r).mapToInt(x -> x).skipUntil(x -> false).boxed()));
        m.put("IntStream.mapPartial", r -> Stream.concat(Stream.of(-1), endless(r).mapToInt(x -> x).mapPartial(x -> u.OptionalInt.empty()).boxed()));
        m.put("LongStream.filter", r -> Stream.concat(Stream.of(-1), endless(r).mapToLong(x -> x).filter(x -> x == 1).boxed()));
        m.put("LongStream.dropWhile", r -> Stream.concat(Stream.of(-1), endless(r).mapToLong(x -> x).dropWhile(x -> true).boxed()));
        m.put("LongStream.mapPartial", r -> Stream.concat(Stream.of(-1), endless(r).mapToLong(x -> x).mapPartial(x -> u.OptionalLong.empty()).boxed()));
        m.put("DoubleStream.filter", r -> Stream.concat(Stream.of(-1), endless(r).mapToDouble(x -> x).filter(x -> x == 1).boxed()));
        m.put("DoubleStream.dropWhile", r -> Stream.concat(Stream.of(-1), endless(r).mapToDouble(x -> x).dropWhile(x -> true).boxed()));
        m.put("DoubleStream.mapPartial", r -> Stream.concat(Stream.of(-1), endless(r).mapToDouble(x -> x).mapPartial(x -> u.OptionalDouble.empty()).boxed()));
        m.put("FloatStream.filter", r -> Stream.concat(Stream.of(-1), endless(r).mapToFloat(x -> x).filter(x -> x == 1).boxed()));
        m.put("FloatStream.dropWhile", r -> Stream.concat(Stream.of(-1), endless(r).mapToFloat(x -> x).dropWhile(x -> true).boxed()));
        m.put("CharStream.filter", r -> Stream.concat(Stream.of(-1), endless(r).mapToChar(x -> 'b').filter(x -> x == 'a').boxed()));
        m.put("CharStream.dropWhile", r -> Stream.concat(Stream.of(-1), endless(r).mapToChar(x -> 'b').dropWhile(x -> true).boxed()));
        m.put("ByteStream.filter", r -> Stream.concat(Stream.of(-1), endless(r).mapToByte(x -> (byte) 2).filter(x -> x == 1).boxed()));
        m.put("ByteStream.dropWhile", r -> Stream.concat(Stream.of(-1), endless(r).mapToByte(x -> (byte) 2).dropWhile(x -> true).boxed()));
        m.put("ShortStream.filter", r -> Stream.concat(Stream.of(-1), endless(r).mapToShort(x -> (short) 2).filter(x -> x == 1).boxed()));
        m.put("ShortStream.dropWhile", r -> Stream.concat(Stream.of(-1), endless(r).mapToShort(x -> (short) 2).dropWhile(x -> true).boxed()));

        return m;
    }

    @Test
    public void testBufferedReaderStopsWhenTheScanningStageIsClosed() throws InterruptedException {
        final List<String> spinning = new ArrayList<>();

        for (final Map.Entry<String, Function<AtomicLong, Stream<?>>> e : cases().entrySet()) {
            final AtomicLong reads = new AtomicLong();
            final long after = readsAfterClose(reads, e.getValue().apply(reads).buffered(4));

            if (after != 0) {
                spinning.add(e.getKey() + " (+" + after + " reads)"); // r172: the reader read on for ever
            }
        }

        assertEquals(List.of(), spinning);
    }

    // The same through a parallel stage, whose workers read the scanning stage.
    @Test
    public void testParallelWorkersStopWhenTheScanningStageIsClosed() throws InterruptedException {
        final AtomicLong reads = new AtomicLong();
        assertEquals(0, readsAfterClose(reads, Stream.concat(Stream.of(-1), endless(reads).filter(x -> x == 1)).parallel(2).map(x -> x)));

        final AtomicLong readsI = new AtomicLong();
        assertEquals(0,
                readsAfterClose(readsI, Stream.concat(Stream.of(-1), endless(readsI).mapToInt(x -> x).dropWhile(x -> true).boxed()).parallel(2).map(x -> x)));
    }

    // Unchanged while nothing is closed: runs of more than 1,024 rejected elements are skipped, results are the same.
    @Test
    public void testLongRejectedRunsUnchanged() {
        final List<Integer> expected = List.of(0, 5000, 10000, 15000);

        assertEquals(expected, Stream.of(range(20_000).iterator()).filter(x -> x % 5000 == 0).toList());
        assertEquals(List.of(19_998, 19_999), Stream.of(range(20_000).iterator()).dropWhile(x -> x < 19_998).toList());
        assertEquals(List.of(19_999), Stream.of(range(20_000).iterator()).skipUntil(x -> x == 19_999).toList());
        assertEquals(expected, Stream.of(range(20_000).iterator()).mapPartial(x -> x % 5000 == 0 ? u.Optional.of(x) : u.Optional.<Integer> empty()).toList());
        assertEquals(4, Stream.of(range(20_000).iterator()).mapToInt(x -> x).filter(x -> x % 5000 == 0).count());
        assertEquals(1, Stream.of(range(20_000).iterator()).mapToLong(x -> x).dropWhile(x -> x < 19_999).count());
        assertEquals(List.of(19_999), Stream.of(range(20_000).iterator()).symmetricDifference(range(19_999)).toList());
    }

    // An iterator obtained before close(): an element that passes is still returned (the stage is not stopped on that
    // path), but a scan of more than 1,024 rejected elements in a row ends there.
    @Test
    public void testIteratorObtainedBeforeCloseStopsInALongRejectedRun() {
        final Stream<Integer> s = Stream.of(range(10_000).iterator()).filter(x -> x == 0 || x == 9_999);
        final Iterator<Integer> it = s.iterator();
        assertEquals(0, it.next());
        s.close();
        assertFalse(it.hasNext());
    }

    private static List<Integer> range(final int n) {
        final List<Integer> list = new ArrayList<>(n);

        for (int i = 0; i < n; i++) {
            list.add(i);
        }

        return list;
    }
}
