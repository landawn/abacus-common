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
import java.util.function.Supplier;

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
 * Round 18 of the deep review 2026-11-30: a SEQUENTIAL {@code flatMap*} read on another thread (here by the reading
 * thread of a downstream {@code buffered(..)}) closes a mapped stream it has drained before it lets go of it
 * ({@code SequentialMappedStreamHolder.release()}, {@code SequentialFlatMapObjIterator.release()}). A {@code close()} of
 * the pipeline from the consumer's thread that comes meanwhile waits for that close: it returns after the mapped
 * stream's onClose handlers and runs the upstream onClose handlers after them (child first). r170: the reader let go of
 * the mapped stream first, so the pipeline's close found nothing to close, ran the upstream handlers and returned while
 * the mapped stream's handlers were still running on the reader. (The parallel {@code flatMap*}: round 17,
 * {@code DeepReview20261130FlatMapWorkerCloseTest}.)
 *
 * <p>Every {@code flatMap*} of the 8 stream types (40 methods), over an iterator-backed and an array-backed source: the
 * source has one element, its mapped stream one element whose onClose handler takes 50 ms.
 */
public class DeepReview20261130SequentialFlatMapCloseTest extends TestBase {

    /** Builds the flatMap stage: {@code upstream} is the source's onClose handler, {@code mapped} the mapped stream's. */
    private interface Case {
        BaseStream<?, ?, ?, ?, ?, ?, ?, ?> build(Runnable upstream, Runnable mapped);
    }

    /** The sources of one kind (iterator-backed or array-backed), each with the single element 1. */
    private static final class Sources {
        final Supplier<Stream<Integer>> objects;
        final Supplier<IntStream> ints;
        final Supplier<LongStream> longs;
        final Supplier<DoubleStream> doubles;
        final Supplier<FloatStream> floats;
        final Supplier<CharStream> chars;
        final Supplier<ByteStream> bytes;
        final Supplier<ShortStream> shorts;

        Sources(final boolean iteratorBacked) {
            if (iteratorBacked) {
                objects = () -> Stream.of(List.of(1).iterator());
                ints = () -> IntStream.of(IntIterator.of(1));
                longs = () -> LongStream.of(LongIterator.of(1L));
                doubles = () -> DoubleStream.of(DoubleIterator.of(1d));
                floats = () -> FloatStream.of(FloatIterator.of(1f));
                chars = () -> CharStream.of(CharIterator.of('a'));
                bytes = () -> ByteStream.of(ByteIterator.of((byte) 1));
                shorts = () -> ShortStream.of(ShortIterator.of((short) 1));
            } else {
                objects = () -> Stream.of(new Integer[] { 1 });
                ints = () -> IntStream.of(1);
                longs = () -> LongStream.of(1L);
                doubles = () -> DoubleStream.of(1d);
                floats = () -> FloatStream.of(1f);
                chars = () -> CharStream.of('a');
                bytes = () -> ByteStream.of((byte) 1);
                shorts = () -> ShortStream.of((short) 1);
            }
        }
    }

    private static Map<String, Case> cases(final Sources src) {
        final Map<String, Case> ret = new LinkedHashMap<>();

        ret.put("Stream.flatMap", (u, m) -> src.objects.get().onClose(u).flatMap(x -> Stream.of(x).onClose(m)));
        ret.put("Stream.flatMapToChar", (u, m) -> src.objects.get().onClose(u).flatMapToChar(x -> CharStream.of('a').onClose(m)));
        ret.put("Stream.flatMapToByte", (u, m) -> src.objects.get().onClose(u).flatMapToByte(x -> ByteStream.of((byte) 1).onClose(m)));
        ret.put("Stream.flatMapToShort", (u, m) -> src.objects.get().onClose(u).flatMapToShort(x -> ShortStream.of((short) 1).onClose(m)));
        ret.put("Stream.flatMapToInt", (u, m) -> src.objects.get().onClose(u).flatMapToInt(x -> IntStream.of(1).onClose(m)));
        ret.put("Stream.flatMapToLong", (u, m) -> src.objects.get().onClose(u).flatMapToLong(x -> LongStream.of(1L).onClose(m)));
        ret.put("Stream.flatMapToFloat", (u, m) -> src.objects.get().onClose(u).flatMapToFloat(x -> FloatStream.of(1f).onClose(m)));
        ret.put("Stream.flatMapToDouble", (u, m) -> src.objects.get().onClose(u).flatMapToDouble(x -> DoubleStream.of(1d).onClose(m)));

        ret.put("IntStream.flatMap", (u, m) -> src.ints.get().onClose(u).flatMap(x -> IntStream.of(x).onClose(m)));
        ret.put("IntStream.flatMapToChar", (u, m) -> src.ints.get().onClose(u).flatMapToChar(x -> CharStream.of('a').onClose(m)));
        ret.put("IntStream.flatMapToByte", (u, m) -> src.ints.get().onClose(u).flatMapToByte(x -> ByteStream.of((byte) 1).onClose(m)));
        ret.put("IntStream.flatMapToShort", (u, m) -> src.ints.get().onClose(u).flatMapToShort(x -> ShortStream.of((short) 1).onClose(m)));
        ret.put("IntStream.flatMapToLong", (u, m) -> src.ints.get().onClose(u).flatMapToLong(x -> LongStream.of(1L).onClose(m)));
        ret.put("IntStream.flatMapToFloat", (u, m) -> src.ints.get().onClose(u).flatMapToFloat(x -> FloatStream.of(1f).onClose(m)));
        ret.put("IntStream.flatMapToDouble", (u, m) -> src.ints.get().onClose(u).flatMapToDouble(x -> DoubleStream.of(1d).onClose(m)));
        ret.put("IntStream.flatMapToObj", (u, m) -> src.ints.get().onClose(u).flatMapToObj(x -> Stream.of(x).onClose(m)));

        ret.put("LongStream.flatMap", (u, m) -> src.longs.get().onClose(u).flatMap(x -> LongStream.of(x).onClose(m)));
        ret.put("LongStream.flatMapToInt", (u, m) -> src.longs.get().onClose(u).flatMapToInt(x -> IntStream.of(1).onClose(m)));
        ret.put("LongStream.flatMapToFloat", (u, m) -> src.longs.get().onClose(u).flatMapToFloat(x -> FloatStream.of(1f).onClose(m)));
        ret.put("LongStream.flatMapToDouble", (u, m) -> src.longs.get().onClose(u).flatMapToDouble(x -> DoubleStream.of(1d).onClose(m)));
        ret.put("LongStream.flatMapToObj", (u, m) -> src.longs.get().onClose(u).flatMapToObj(x -> Stream.of(x).onClose(m)));

        ret.put("DoubleStream.flatMap", (u, m) -> src.doubles.get().onClose(u).flatMap(x -> DoubleStream.of(x).onClose(m)));
        ret.put("DoubleStream.flatMapToInt", (u, m) -> src.doubles.get().onClose(u).flatMapToInt(x -> IntStream.of(1).onClose(m)));
        ret.put("DoubleStream.flatMapToLong", (u, m) -> src.doubles.get().onClose(u).flatMapToLong(x -> LongStream.of(1L).onClose(m)));
        ret.put("DoubleStream.flatMapToFloat", (u, m) -> src.doubles.get().onClose(u).flatMapToFloat(x -> FloatStream.of(1f).onClose(m)));
        ret.put("DoubleStream.flatMapToObj", (u, m) -> src.doubles.get().onClose(u).flatMapToObj(x -> Stream.of(x).onClose(m)));

        ret.put("FloatStream.flatMap", (u, m) -> src.floats.get().onClose(u).flatMap(x -> FloatStream.of(x).onClose(m)));
        ret.put("FloatStream.flatMapToInt", (u, m) -> src.floats.get().onClose(u).flatMapToInt(x -> IntStream.of(1).onClose(m)));
        ret.put("FloatStream.flatMapToLong", (u, m) -> src.floats.get().onClose(u).flatMapToLong(x -> LongStream.of(1L).onClose(m)));
        ret.put("FloatStream.flatMapToDouble", (u, m) -> src.floats.get().onClose(u).flatMapToDouble(x -> DoubleStream.of(1d).onClose(m)));
        ret.put("FloatStream.flatMapToObj", (u, m) -> src.floats.get().onClose(u).flatMapToObj(x -> Stream.of(x).onClose(m)));

        ret.put("CharStream.flatMap", (u, m) -> src.chars.get().onClose(u).flatMap(x -> CharStream.of(x).onClose(m)));
        ret.put("CharStream.flatMapToInt", (u, m) -> src.chars.get().onClose(u).flatMapToInt(x -> IntStream.of(1).onClose(m)));
        ret.put("CharStream.flatMapToObj", (u, m) -> src.chars.get().onClose(u).flatMapToObj(x -> Stream.of(x).onClose(m)));

        ret.put("ByteStream.flatMap", (u, m) -> src.bytes.get().onClose(u).flatMap(x -> ByteStream.of(x).onClose(m)));
        ret.put("ByteStream.flatMapToInt", (u, m) -> src.bytes.get().onClose(u).flatMapToInt(x -> IntStream.of(1).onClose(m)));
        ret.put("ByteStream.flatMapToObj", (u, m) -> src.bytes.get().onClose(u).flatMapToObj(x -> Stream.of(x).onClose(m)));

        ret.put("ShortStream.flatMap", (u, m) -> src.shorts.get().onClose(u).flatMap(x -> ShortStream.of(x).onClose(m)));
        ret.put("ShortStream.flatMapToInt", (u, m) -> src.shorts.get().onClose(u).flatMapToInt(x -> IntStream.of(1).onClose(m)));
        ret.put("ShortStream.flatMapToObj", (u, m) -> src.shorts.get().onClose(u).flatMapToObj(x -> Stream.of(x).onClose(m)));

        return ret;
    }

    /** The flatMap stage read by the reading thread of a {@code buffered(4)}. */
    private static Stream<?> readOnAnotherThread(final BaseStream<?, ?, ?, ?, ?, ?, ?, ?> s) {
        if (s instanceof final Stream<?> st) {
            return st.buffered(4);
        } else if (s instanceof final IntStream st) {
            return st.boxed().buffered(4);
        } else if (s instanceof final LongStream st) {
            return st.boxed().buffered(4);
        } else if (s instanceof final DoubleStream st) {
            return st.boxed().buffered(4);
        } else if (s instanceof final FloatStream st) {
            return st.boxed().buffered(4);
        } else if (s instanceof final CharStream st) {
            return st.boxed().buffered(4);
        } else if (s instanceof final ByteStream st) {
            return st.boxed().buffered(4);
        } else {
            return ((ShortStream) s).boxed().buffered(4);
        }
    }

    private static List<String> failures(final boolean iteratorBacked) throws InterruptedException {
        final Map<String, Case> cases = cases(new Sources(iteratorBacked));
        assertEquals(40, cases.size());
        final List<String> failures = new ArrayList<>();

        for (final Map.Entry<String, Case> e : cases.entrySet()) {
            final String what = e.getKey() + (iteratorBacked ? " (iterator source)" : " (array source)");
            final List<String> log = Collections.synchronizedList(new ArrayList<>());
            final CountDownLatch readerCloses = new CountDownLatch(1);
            final Runnable mappedClose = () -> {
                readerCloses.countDown();

                try {
                    Thread.sleep(50);
                } catch (final InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    log.add("interrupted");
                }

                log.add("mapped");
            };

            final Stream<?> s = readOnAnotherThread(e.getValue().build(() -> log.add("upstream"), mappedClose));
            final Iterator<?> it = s.iterator();
            it.next();

            // the reading thread has drained the mapped stream and is running its handler
            assertTrue(readerCloses.await(10, TimeUnit.SECONDS), what);

            s.close();
            final List<String> atReturn = new ArrayList<>(log);

            if (!atReturn.equals(List.of("mapped", "upstream"))) {
                failures.add(what + ": " + atReturn); // r170: [upstream]; mapped came later
            }
        }

        return failures;
    }

    @Test
    public void testCloseWaitsForTheReadersCloseOfADrainedMappedStream_IteratorSource() throws InterruptedException {
        assertEquals(List.of(), failures(true));
    }

    @Test
    public void testCloseWaitsForTheReadersCloseOfADrainedMappedStream_ArraySource() throws InterruptedException {
        assertEquals(List.of(), failures(false));
    }

    // Unchanged: on one thread, a drained mapped stream is closed before the next one is read, each once, and the
    // upstream handler runs last.
    @Test
    public void testSingleThreadUnchanged() {
        final List<String> log = new ArrayList<>();
        assertEquals(List.of(1, 1, 2, 2),
                Stream.of(List.of(1, 2).iterator())
                        .onClose(() -> log.add("upstream"))
                        .flatMap(x -> Stream.of(x, x).onClose(() -> log.add("mapped" + x)))
                        .toList());
        assertEquals(List.of("mapped1", "mapped2", "upstream"), log);

        final List<String> logI = new ArrayList<>();
        assertEquals(6, IntStream.of(1, 2).onClose(() -> logI.add("upstream")).flatMap(x -> IntStream.of(x, x).onClose(() -> logI.add("mapped" + x))).sum());
        assertEquals(List.of("mapped1", "mapped2", "upstream"), logI);

        // closed part-way: the open mapped stream first, then the upstream
        final List<String> logP = new ArrayList<>();
        assertEquals(1,
                Stream.of(List.of(1, 2).iterator())
                        .onClose(() -> logP.add("upstream"))
                        .flatMap(x -> Stream.of(x, x).onClose(() -> logP.add("mapped" + x)))
                        .first()
                        .get());
        assertEquals(List.of("mapped1", "upstream"), logP);
    }

    // A failure of a mapped stream's close handler still reaches the caller once, with the upstream's suppressed.
    @Test
    public void testMappedCloseFailureUnchanged() {
        final IllegalStateException child = new IllegalStateException("child");
        final List<String> log = new ArrayList<>();
        final Stream<Integer> s = Stream.of(List.of(1, 2).iterator()).onClose(() -> log.add("upstream")).flatMap(x -> Stream.of(x).onClose(() -> {
            log.add("mapped" + x);
            throw child;
        }));
        final Iterator<Integer> it = s.iterator();
        assertEquals(1, it.next());

        // drains mapped stream 1: its failing close is thrown, and it is not closed again
        final IllegalStateException e = org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, it::hasNext);
        assertTrue(e == child, e.toString());

        s.close();
        assertEquals(List.of("mapped1", "upstream"), log);
    }
}
