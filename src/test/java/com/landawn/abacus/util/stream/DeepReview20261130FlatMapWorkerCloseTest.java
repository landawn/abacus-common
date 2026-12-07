package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.CharIterator;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.ShortIterator;

/**
 * Round 17 of the deep review 2026-11-30: a worker of a parallel {@code flatMap*} that is done with its mapped stream
 * closes it while still holding it ({@code MappedStreamHolder.close(false)}). A {@code close()} of the pipeline from
 * another thread that comes meanwhile waits for that close: it returns after the mapped stream's onClose handlers, and
 * runs the upstream onClose handlers after them (child first). r169: the worker let go of the mapped stream first, so the
 * pipeline's close found nothing to close, ran the upstream handlers and returned while the mapped stream's handlers
 * were still running on the worker (the cause of the flaky
 * {@code ReviewFixes20261126gChildFirstCloseTest#testParallelIteratorFlatMap}).
 *
 * <p>Every {@code flatMap*} of the 8 iterator-backed parallel stream classes (40 methods): the source has one element,
 * its mapped stream one element whose onClose handler takes 100 ms. The test reads that element, waits until the worker,
 * having drained the mapped stream, is running its handler, and closes the pipeline.
 */
public class DeepReview20261130FlatMapWorkerCloseTest extends TestBase {

    /** Builds the pipeline: {@code upstream} is the source's onClose handler, {@code mapped} the mapped stream's. */
    private interface Case {
        BaseStream<?, ?, ?, ?, ?, ?, ?, ?> build(Runnable upstream, Runnable mapped);
    }

    private static Stream<Integer> objects() {
        return Stream.of(List.of(1).iterator()).parallel(2);
    }

    private static IntStream ints() {
        return IntStream.of(IntIterator.of(1)).parallel(2);
    }

    private static LongStream longs() {
        return LongStream.of(LongIterator.of(1L)).parallel(2);
    }

    private static DoubleStream doubles() {
        return DoubleStream.of(DoubleIterator.of(1d)).parallel(2);
    }

    private static FloatStream floats() {
        return FloatStream.of(FloatIterator.of(1f)).parallel(2);
    }

    private static CharStream chars() {
        return CharStream.of(CharIterator.of('a')).parallel(2);
    }

    private static ByteStream bytes() {
        return ByteStream.of(ByteIterator.of((byte) 1)).parallel(2);
    }

    private static ShortStream shorts() {
        return ShortStream.of(ShortIterator.of((short) 1)).parallel(2);
    }

    private static Map<String, Case> cases() {
        final Map<String, Case> ret = new LinkedHashMap<>();

        ret.put("Stream.flatMap", (u, m) -> objects().onClose(u).flatMap(x -> Stream.of(x).onClose(m)));
        ret.put("Stream.flatMapToChar", (u, m) -> objects().onClose(u).flatMapToChar(x -> CharStream.of('a').onClose(m)));
        ret.put("Stream.flatMapToByte", (u, m) -> objects().onClose(u).flatMapToByte(x -> ByteStream.of((byte) 1).onClose(m)));
        ret.put("Stream.flatMapToShort", (u, m) -> objects().onClose(u).flatMapToShort(x -> ShortStream.of((short) 1).onClose(m)));
        ret.put("Stream.flatMapToInt", (u, m) -> objects().onClose(u).flatMapToInt(x -> IntStream.of(1).onClose(m)));
        ret.put("Stream.flatMapToLong", (u, m) -> objects().onClose(u).flatMapToLong(x -> LongStream.of(1L).onClose(m)));
        ret.put("Stream.flatMapToFloat", (u, m) -> objects().onClose(u).flatMapToFloat(x -> FloatStream.of(1f).onClose(m)));
        ret.put("Stream.flatMapToDouble", (u, m) -> objects().onClose(u).flatMapToDouble(x -> DoubleStream.of(1d).onClose(m)));

        ret.put("IntStream.flatMap", (u, m) -> ints().onClose(u).flatMap(x -> IntStream.of(x).onClose(m)));
        ret.put("IntStream.flatMapToChar", (u, m) -> ints().onClose(u).flatMapToChar(x -> CharStream.of('a').onClose(m)));
        ret.put("IntStream.flatMapToByte", (u, m) -> ints().onClose(u).flatMapToByte(x -> ByteStream.of((byte) 1).onClose(m)));
        ret.put("IntStream.flatMapToShort", (u, m) -> ints().onClose(u).flatMapToShort(x -> ShortStream.of((short) 1).onClose(m)));
        ret.put("IntStream.flatMapToLong", (u, m) -> ints().onClose(u).flatMapToLong(x -> LongStream.of(1L).onClose(m)));
        ret.put("IntStream.flatMapToFloat", (u, m) -> ints().onClose(u).flatMapToFloat(x -> FloatStream.of(1f).onClose(m)));
        ret.put("IntStream.flatMapToDouble", (u, m) -> ints().onClose(u).flatMapToDouble(x -> DoubleStream.of(1d).onClose(m)));
        ret.put("IntStream.flatMapToObj", (u, m) -> ints().onClose(u).flatMapToObj(x -> Stream.of(x).onClose(m)));

        ret.put("LongStream.flatMap", (u, m) -> longs().onClose(u).flatMap(x -> LongStream.of(x).onClose(m)));
        ret.put("LongStream.flatMapToInt", (u, m) -> longs().onClose(u).flatMapToInt(x -> IntStream.of(1).onClose(m)));
        ret.put("LongStream.flatMapToFloat", (u, m) -> longs().onClose(u).flatMapToFloat(x -> FloatStream.of(1f).onClose(m)));
        ret.put("LongStream.flatMapToDouble", (u, m) -> longs().onClose(u).flatMapToDouble(x -> DoubleStream.of(1d).onClose(m)));
        ret.put("LongStream.flatMapToObj", (u, m) -> longs().onClose(u).flatMapToObj(x -> Stream.of(x).onClose(m)));

        ret.put("DoubleStream.flatMap", (u, m) -> doubles().onClose(u).flatMap(x -> DoubleStream.of(x).onClose(m)));
        ret.put("DoubleStream.flatMapToInt", (u, m) -> doubles().onClose(u).flatMapToInt(x -> IntStream.of(1).onClose(m)));
        ret.put("DoubleStream.flatMapToLong", (u, m) -> doubles().onClose(u).flatMapToLong(x -> LongStream.of(1L).onClose(m)));
        ret.put("DoubleStream.flatMapToFloat", (u, m) -> doubles().onClose(u).flatMapToFloat(x -> FloatStream.of(1f).onClose(m)));
        ret.put("DoubleStream.flatMapToObj", (u, m) -> doubles().onClose(u).flatMapToObj(x -> Stream.of(x).onClose(m)));

        ret.put("FloatStream.flatMap", (u, m) -> floats().onClose(u).flatMap(x -> FloatStream.of(x).onClose(m)));
        ret.put("FloatStream.flatMapToInt", (u, m) -> floats().onClose(u).flatMapToInt(x -> IntStream.of(1).onClose(m)));
        ret.put("FloatStream.flatMapToLong", (u, m) -> floats().onClose(u).flatMapToLong(x -> LongStream.of(1L).onClose(m)));
        ret.put("FloatStream.flatMapToDouble", (u, m) -> floats().onClose(u).flatMapToDouble(x -> DoubleStream.of(1d).onClose(m)));
        ret.put("FloatStream.flatMapToObj", (u, m) -> floats().onClose(u).flatMapToObj(x -> Stream.of(x).onClose(m)));

        ret.put("CharStream.flatMap", (u, m) -> chars().onClose(u).flatMap(x -> CharStream.of(x).onClose(m)));
        ret.put("CharStream.flatMapToInt", (u, m) -> chars().onClose(u).flatMapToInt(x -> IntStream.of(1).onClose(m)));
        ret.put("CharStream.flatMapToObj", (u, m) -> chars().onClose(u).flatMapToObj(x -> Stream.of(x).onClose(m)));

        ret.put("ByteStream.flatMap", (u, m) -> bytes().onClose(u).flatMap(x -> ByteStream.of(x).onClose(m)));
        ret.put("ByteStream.flatMapToInt", (u, m) -> bytes().onClose(u).flatMapToInt(x -> IntStream.of(1).onClose(m)));
        ret.put("ByteStream.flatMapToObj", (u, m) -> bytes().onClose(u).flatMapToObj(x -> Stream.of(x).onClose(m)));

        ret.put("ShortStream.flatMap", (u, m) -> shorts().onClose(u).flatMap(x -> ShortStream.of(x).onClose(m)));
        ret.put("ShortStream.flatMapToInt", (u, m) -> shorts().onClose(u).flatMapToInt(x -> IntStream.of(1).onClose(m)));
        ret.put("ShortStream.flatMapToObj", (u, m) -> shorts().onClose(u).flatMapToObj(x -> Stream.of(x).onClose(m)));

        return ret;
    }

    @Test
    public void testCloseWaitsForTheWorkersCloseOfItsDrainedMappedStream() throws InterruptedException {
        final Map<String, Case> cases = cases();
        assertEquals(40, cases.size());
        final List<String> failures = new ArrayList<>();

        for (final Map.Entry<String, Case> e : cases.entrySet()) {
            final String what = e.getKey();
            final List<String> log = Collections.synchronizedList(new ArrayList<>());
            final CountDownLatch workerCloses = new CountDownLatch(1);
            final Runnable mappedClose = () -> {
                workerCloses.countDown();

                try {
                    Thread.sleep(100);
                } catch (final InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    log.add("interrupted");
                }

                log.add("mapped");
            };

            final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s = e.getValue().build(() -> log.add("upstream"), mappedClose);
            final Iterator<?> it = (Iterator<?>) s.iterator();
            it.next();

            // the worker has drained the mapped stream and is running its handler
            assertTrue(workerCloses.await(10, TimeUnit.SECONDS), what);

            s.close();
            final List<String> atReturn = new ArrayList<>(log);

            if (!atReturn.equals(List.of("mapped", "upstream"))) {
                failures.add(what + ": " + atReturn); // r169: [upstream]; mapped came later
            }
        }

        assertEquals(List.of(), failures);
    }

    // Unchanged: the mapped streams of a drained pipeline are each closed once, before the upstream handler.
    @Test
    public void testDrainedPipelineUnchanged() {
        final List<String> log = Collections.synchronizedList(new ArrayList<>());
        final List<Integer> all = new ArrayList<>(Stream.of(List.of(1, 2, 3).iterator())
                .parallel(2)
                .onClose(() -> log.add("upstream"))
                .flatMap(x -> Stream.of(x, x).onClose(() -> log.add("mapped" + x)))
                .toList());
        Collections.sort(all);

        assertEquals(List.of(1, 1, 2, 2, 3, 3), all);
        assertEquals(4, log.size(), log.toString());
        assertEquals("upstream", log.get(3), log.toString());
        assertTrue(log.containsAll(List.of("mapped1", "mapped2", "mapped3")), log.toString());

        final List<String> logI = Collections.synchronizedList(new ArrayList<>());
        assertEquals(12, IntStream.of(IntIterator.of(1, 2, 3)).parallel(2).onClose(() -> logI.add("upstream")).flatMap(x -> {
            final int v = x;
            return IntStream.of(v, v).onClose(() -> logI.add("mapped" + v));
        }).sum());
        assertEquals(4, logI.size(), logI.toString());
        assertEquals("upstream", logI.get(3), logI.toString());
    }
}
