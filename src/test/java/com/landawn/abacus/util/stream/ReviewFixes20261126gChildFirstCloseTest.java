package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.Seq;

/**
 * Review 2026-11-26: flatMap* closes the mapped stream still open when the pipeline closes BEFORE the upstream onClose
 * handlers (child first, as java.util.stream does), in the sequential, parallel-iterator and parallel-array families
 * and in Seq (r153: sequential and parallel-iterator ran the upstream onClose first; parallel-array was already child
 * first).
 */
public class ReviewFixes20261126gChildFirstCloseTest extends TestBase {

    private static final int LONG = 10_000; // long mapped streams, so they are still open when the pipeline closes

    private static Integer[] boxed(final int n, final int value) {
        final Integer[] a = new Integer[n];

        for (int i = 0; i < n; i++) {
            a[i] = value;
        }

        return a;
    }

    private static int[] ints(final int n, final int value) {
        final int[] a = new int[n];

        for (int i = 0; i < n; i++) {
            a[i] = value;
        }

        return a;
    }

    private static List<Integer> upstreamValues() {
        return List.of(1, 2);
    }

    // ---------------------------------------------------------------- sequential Stream

    @Test
    public void testSequentialObjectFlatMap() {
        for (final boolean iteratorSource : new boolean[] { true, false }) {
            final List<String> log = Collections.synchronizedList(new ArrayList<>());
            final Stream<Integer> up = iteratorSource ? Stream.of(upstreamValues().iterator()) : Stream.of(1, 2);
            final Integer first = up.onClose(() -> log.add("upstream")).flatMap(x -> Stream.of(boxed(3, x)).onClose(() -> log.add("mapped" + x))).first().get();
            assertEquals(1, first);
            assertEquals(List.of("mapped1", "upstream"), log, "iteratorSource=" + iteratorSource); // r153: [upstream, mapped1]
        }
    }

    @Test
    public void testSequentialObjectFlatMapToPrimitive() {
        final List<Function<Stream<Integer>, Object>> ops = List.of( //
                s -> s.flatMapToInt(x -> IntStream.of(ints(3, x)).onClose(() -> CLOSE_LOG.get().add("mapped" + x))).first().getAsInt(),
                s -> s.flatMapToLong(x -> LongStream.of(x, x).onClose(() -> CLOSE_LOG.get().add("mapped" + x))).first().getAsLong(),
                s -> s.flatMapToDouble(x -> DoubleStream.of(x, x).onClose(() -> CLOSE_LOG.get().add("mapped" + x))).first().getAsDouble(),
                s -> s.flatMapToChar(x -> CharStream.of('a', 'b').onClose(() -> CLOSE_LOG.get().add("mapped" + x))).first().get(),
                s -> s.flatMapToByte(x -> ByteStream.of((byte) 1, (byte) 2).onClose(() -> CLOSE_LOG.get().add("mapped" + x))).first().get(),
                s -> s.flatMapToShort(x -> ShortStream.of((short) 1, (short) 2).onClose(() -> CLOSE_LOG.get().add("mapped" + x))).first().get(),
                s -> s.flatMapToFloat(x -> FloatStream.of(1f, 2f).onClose(() -> CLOSE_LOG.get().add("mapped" + x))).first().get());

        for (final boolean iteratorSource : new boolean[] { true, false }) {
            for (int k = 0; k < ops.size(); k++) {
                final List<String> log = new ArrayList<>();
                CLOSE_LOG.set(log);
                final Stream<Integer> up = iteratorSource ? Stream.of(upstreamValues().iterator()) : Stream.of(1, 2);
                ops.get(k).apply(up.onClose(() -> log.add("upstream")));
                assertEquals(List.of("mapped1", "upstream"), log, "op " + k + ", iteratorSource=" + iteratorSource);
            }
        }
    }

    private static final ThreadLocal<List<String>> CLOSE_LOG = new ThreadLocal<>();

    // ---------------------------------------------------------------- sequential primitive

    @Test
    public void testSequentialPrimitiveFlatMap() {
        for (final boolean iteratorSource : new boolean[] { true, false }) {
            final List<String> log = new ArrayList<>();
            final IntStream up = iteratorSource ? IntStream.of(IntIterator.of(1, 2)) : IntStream.of(1, 2);
            assertEquals(1,
                    up.onClose(() -> log.add("upstream")).flatMap(x -> IntStream.of(ints(3, x)).onClose(() -> log.add("mapped" + x))).first().getAsInt());
            assertEquals(List.of("mapped1", "upstream"), log, "IntStream.flatMap, iteratorSource=" + iteratorSource);

            final List<String> log2 = new ArrayList<>();
            final IntStream up2 = iteratorSource ? IntStream.of(IntIterator.of(1, 2)) : IntStream.of(1, 2);
            assertEquals(1,
                    up2.onClose(() -> log2.add("upstream")).flatMapToObj(x -> Stream.of(boxed(3, x)).onClose(() -> log2.add("mapped" + x))).first().get());
            assertEquals(List.of("mapped1", "upstream"), log2, "IntStream.flatMapToObj, iteratorSource=" + iteratorSource);

            final List<String> log3 = new ArrayList<>();
            final IntStream up3 = iteratorSource ? IntStream.of(IntIterator.of(1, 2)) : IntStream.of(1, 2);
            assertEquals(1L,
                    up3.onClose(() -> log3.add("upstream")).flatMapToLong(x -> LongStream.of(x, x).onClose(() -> log3.add("mapped" + x))).first().getAsLong());
            assertEquals(List.of("mapped1", "upstream"), log3, "IntStream.flatMapToLong, iteratorSource=" + iteratorSource);
        }

        final List<String> log = new ArrayList<>();
        assertEquals(1L,
                LongStream.of(1, 2)
                        .onClose(() -> log.add("upstream"))
                        .flatMap(x -> LongStream.of(x, x).onClose(() -> log.add("mapped" + x)))
                        .first()
                        .getAsLong());
        assertEquals(List.of("mapped1", "upstream"), log, "LongStream.flatMap");

        final List<String> logC = new ArrayList<>();
        CharStream.of('a', 'b')
                .onClose(() -> logC.add("upstream"))
                .flatMap(c -> CharStream.of(c, c).onClose(() -> logC.add("mapped" + (c == 'a' ? 1 : 2))))
                .first();
        assertEquals(List.of("mapped1", "upstream"), logC, "CharStream.flatMap");

        final List<String> logD = new ArrayList<>();
        DoubleStream.of(1, 2).onClose(() -> logD.add("upstream")).flatMap(d -> DoubleStream.of(d, d).onClose(() -> logD.add("mapped" + (int) d))).first();
        assertEquals(List.of("mapped1", "upstream"), logD, "DoubleStream.flatMap");
    }

    // ---------------------------------------------------------------- parallel

    @Test
    public void testParallelIteratorFlatMap() throws InterruptedException {
        for (int rep = 0; rep < 20; rep++) {
            final List<String> log = Collections.synchronizedList(new ArrayList<>());
            final java.util.Set<Integer> opened = java.util.concurrent.ConcurrentHashMap.newKeySet();
            final Stream<Integer> s = Stream.of(upstreamValues().iterator()).parallel(2).onClose(() -> log.add("upstream")).flatMap(x -> {
                return Stream.of(boxed(LONG, x)).peek(e -> started(opened, x)).onClose(() -> log.add("mapped" + x));
            });
            awaitAndClose(s.iterator(), opened, s::close);
            assertChildFirstAll(log, "ParallelIteratorStream.flatMap"); // r153: upstream ran before the open mapped streams closed

            final List<String> logI = Collections.synchronizedList(new ArrayList<>());
            final java.util.Set<Integer> openedI = java.util.concurrent.ConcurrentHashMap.newKeySet();
            final IntStream si = IntStream.of(IntIterator.of(1, 2)).parallel(2).onClose(() -> logI.add("upstream")).flatMap(x -> {
                return IntStream.of(ints(LONG, x)).peek(e -> started(openedI, x)).onClose(() -> logI.add("mapped" + x));
            });
            awaitAndClose(si.iterator(), openedI, si::close);
            assertChildFirstAll(logI, "ParallelIteratorIntStream.flatMap");

            final List<String> logO = Collections.synchronizedList(new ArrayList<>());
            final java.util.Set<Integer> openedO = java.util.concurrent.ConcurrentHashMap.newKeySet();
            final Stream<Integer> so = IntStream.of(IntIterator.of(1, 2)).parallel(2).onClose(() -> logO.add("upstream")).flatMapToObj(x -> {
                return Stream.of(boxed(LONG, x)).peek(e -> started(openedO, x)).onClose(() -> logO.add("mapped" + x));
            });
            awaitAndClose(so.iterator(), openedO, so::close);
            assertChildFirstAll(logO, "ParallelIteratorIntStream.flatMapToObj");
        }
    }

    @Test
    public void testParallelArrayFlatMapUnchanged() throws InterruptedException {
        for (int rep = 0; rep < 20; rep++) {
            for (final BaseStream.SplitStrategy split : BaseStream.SplitStrategy.values()) {
                final List<String> log = Collections.synchronizedList(new ArrayList<>());
                final java.util.Set<Integer> opened = java.util.concurrent.ConcurrentHashMap.newKeySet();
                final Stream<Integer> s = Stream.of(1, 2)
                        .parallel(new BaseStream.ParallelSettings(2, split, null))
                        .onClose(() -> log.add("upstream"))
                        .flatMap(x -> {
                            return Stream.of(boxed(LONG, x)).peek(e -> started(opened, x)).onClose(() -> log.add("mapped" + x));
                        });
                awaitAndClose(s.iterator(), opened, s::close);
                assertChildFirstAll(log, "ParallelArrayStream.flatMap " + split);
            }

            final List<String> logI = Collections.synchronizedList(new ArrayList<>());
            final java.util.Set<Integer> openedI = java.util.concurrent.ConcurrentHashMap.newKeySet();
            final IntStream si = IntStream.of(1, 2).parallel(2).onClose(() -> logI.add("upstream")).flatMap(x -> {
                return IntStream.of(ints(LONG, x)).peek(e -> started(openedI, x)).onClose(() -> logI.add("mapped" + x));
            });
            awaitAndClose(si.iterator(), openedI, si::close);
            assertChildFirstAll(logI, "ParallelArrayIntStream.flatMap");
        }
    }

    private static void started(final java.util.Set<Integer> started, final int x) {
        started.add(x);
    }

    /**
     * Reads one element, waits until both workers are reading their mapped stream (it has produced an element, so it was
     * adopted), then closes the pipeline. Waiting on adoption, not on the mapper call, keeps the check deterministic: a
     * mapped stream still being adopted when close() runs is closed by its worker, possibly after the upstream handler
     * (best-effort cross-thread close).
     */
    private static void awaitAndClose(final java.util.Iterator<?> it, final java.util.Set<Integer> started, final Runnable close) throws InterruptedException {
        it.next();
        final long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);

        while (started.size() < 2 && System.nanoTime() < deadline) {
            Thread.sleep(1);
        }

        assertEquals(2, started.size(), "both workers should be reading a mapped stream");
        close.run();
    }

    /** Both opened mapped streams are closed, each once, before the upstream onClose handler, which runs once and last. */
    private static void assertChildFirstAll(final List<String> log, final String what) {
        assertEquals(3, log.size(), what + ": " + log);
        assertEquals("upstream", log.get(2), what + ": " + log);
        assertTrue(log.contains("mapped1") && log.contains("mapped2"), what + ": " + log);
    }

    // ---------------------------------------------------------------- Seq

    @Test
    public void testSeqFlatMap() throws Exception {
        final List<String> log = new ArrayList<>();
        final Seq<Integer, Exception> seq = Seq.<Integer, Exception> of(upstreamValues().iterator()).onClose(() -> log.add("upstream"));
        assertEquals(1, seq.flatMap(x -> Seq.<Integer, Exception> of(boxed(3, x)).onClose(() -> log.add("mapped" + x))).first().get());
        assertEquals(List.of("mapped1", "upstream"), log); // r153: [upstream, mapped1]
    }

    // ---------------------------------------------------------------- failures

    // When both onClose handlers throw, the mapped stream's failure is now the primary one and the upstream's is suppressed.
    @Test
    public void testBothHandlersThrowChildFailureIsPrimary() {
        final IllegalStateException childFailure = new IllegalStateException("child");
        final IllegalStateException parentFailure = new IllegalStateException("parent");
        final Stream<Integer> s = Stream.of(upstreamValues().iterator()).onClose(() -> {
            throw parentFailure;
        }).flatMap(x -> Stream.of(boxed(3, x)).onClose(() -> {
            throw childFailure;
        }));
        s.iterator().next();

        final RuntimeException e = assertThrows(RuntimeException.class, s::close);
        assertSame(childFailure, e);
        assertEquals(1, e.getSuppressed().length);
        assertSame(parentFailure, e.getSuppressed()[0]);
    }

    // A pipeline closed after its mapped streams were all drained still runs the upstream onClose exactly once.
    @Test
    public void testFullyDrainedPipelineUnchanged() {
        final List<String> log = new ArrayList<>();
        final List<Integer> all = Stream.of(upstreamValues().iterator())
                .onClose(() -> log.add("upstream"))
                .flatMap(x -> Stream.of(x, x).onClose(() -> log.add("mapped" + x)))
                .toList();
        assertEquals(List.of(1, 1, 2, 2), all);
        assertEquals(List.of("mapped1", "mapped2", "upstream"), log);
    }
}
