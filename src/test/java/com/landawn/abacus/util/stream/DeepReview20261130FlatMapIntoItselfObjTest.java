package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.AbstractMap.SimpleImmutableEntry;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Deep review 2026-11-30, round 8, F-1: flatMap into itself (the stream that flatMap returned) or into its own upstream,
 * object streams. Round 5 (S-1) fixed Stream.flatMap of IteratorStream / ArrayStream, as Seq.flatMap; this round covers
 * their flatMapToXxx variants, flatMapToEntry and EntryStream.flatMap (both run through Stream.flatMap), and every
 * flatMap variant of ParallelArrayStream and ParallelIteratorStream. Each offending mapped stream fails the traversal with
 * IllegalStateException "Cannot flatMap a stream into itself", before it is read.
 * Was: StackOverflowError (sequential flatMapToXxx); in parallel, into the returned stream a hang or [] (timing-dependent;
 * flatMapToXxx, flatMapToEntry and EntryStream.flatMap hung), into the upstream lost elements (iterator-backed) or "This
 * stream is already terminated" (array-backed).
 */
public class DeepReview20261130FlatMapIntoItselfObjTest extends TestBase {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final String MESSAGE = "Cannot flatMap a stream into itself";

    /** The object stream implementations a flatMap runs on. */
    private enum Kind {
        ITERATOR, ARRAY, PARALLEL_ITERATOR, PARALLEL_ARRAY_ITERATOR_SPLIT, PARALLEL_ARRAY_ARRAY_SPLIT;

        boolean isParallel() {
            return ordinal() >= PARALLEL_ITERATOR.ordinal();
        }
    }

    private static final Kind[] PARALLEL_KINDS = { Kind.PARALLEL_ITERATOR, Kind.PARALLEL_ARRAY_ITERATOR_SPLIT, Kind.PARALLEL_ARRAY_ARRAY_SPLIT };

    private final List<ExecutorService> pools = new ArrayList<>();

    @AfterEach
    public void shutDownPools() {
        pools.forEach(ExecutorService::shutdownNow);
        pools.clear();
    }

    // Every parallel stream gets a pool of its own: a worker of one scenario can never delay another one, and
    // testParallel_aFailureStopsTheOtherWorkers can wait for the termination of exactly its workers.
    private ExecutorService newPool() {
        final ExecutorService pool = Executors.newCachedThreadPool(r -> {
            final Thread t = new Thread(r, "round8-f1-worker");
            t.setDaemon(true);
            return t;
        });

        pools.add(pool);
        return pool;
    }

    @SafeVarargs
    private <T> Stream<T> source(final Kind kind, final int threads, final T... a) {
        final Stream<T> s;

        switch (kind) {
            case ITERATOR:
                return Stream.of(new ArrayList<>(Arrays.asList(a)).iterator());
            case ARRAY:
                return Stream.of(a);
            case PARALLEL_ITERATOR:
                s = Stream.of(new ArrayList<>(Arrays.asList(a)).iterator()).parallel(new ParallelSettings(threads, null, newPool()));
                assertTrue(s instanceof ParallelIteratorStream, kind.name());
                return s;
            case PARALLEL_ARRAY_ITERATOR_SPLIT:
                s = Stream.of(a).parallel(new ParallelSettings(threads, SplitStrategy.ITERATOR, newPool()));
                assertTrue(s instanceof ParallelArrayStream, kind.name());
                return s;
            case PARALLEL_ARRAY_ARRAY_SPLIT:
                s = Stream.of(a).parallel(new ParallelSettings(threads, SplitStrategy.ARRAY, newPool()));
                assertTrue(s instanceof ParallelArrayStream, kind.name());
                return s;
            default:
                throw new AssertionError(kind);
        }
    }

    private Stream<Integer> ints(final Kind kind, final int threads, final AtomicInteger closed) {
        return source(kind, threads, 1, 2, 3, 4, 5, 6).onClose(closed::incrementAndGet);
    }

    @SuppressWarnings("unchecked")
    private Stream<Map.Entry<Integer, Integer>> entries(final Kind kind, final int threads, final AtomicInteger closed) {
        return this.<Map.Entry<Integer, Integer>> source(kind, threads, new SimpleImmutableEntry<>(1, 10), new SimpleImmutableEntry<>(2, 20),
                new SimpleImmutableEntry<>(3, 30), new SimpleImmutableEntry<>(4, 40)).onClose(closed::incrementAndGet);
    }

    // 1 thread runs the sequential code of the parallel streams (canBeSequential); 2 and 3 the workers.
    private static int[] threadCounts(final Kind kind) {
        return kind.isParallel() ? new int[] { 1, 2, 3 } : new int[] { 0 };
    }

    // The terminal operation fails with the check's IllegalStateException (no StackOverflowError, no hang, no result) and
    // closes the pipeline once.
    private static void assertIntoItself(final String label, final Supplier<?> terminal, final AtomicInteger closed) {
        final IllegalStateException e = assertTimeoutPreemptively(TIMEOUT, () -> assertThrows(IllegalStateException.class, terminal::get, label), label);

        assertEquals(MESSAGE, e.getMessage(), label);
        assertEquals(1, closed.get(), label);
    }

    // ================================================================================================================
    // Stream.flatMapToXxx into the returned stream itself (the upstream itself has another type)
    // ================================================================================================================

    @Test
    public void testFlatMapToPrimitive_intoItsOwnResult() {
        for (final Kind kind : Kind.values()) {
            for (final int threads : threadCounts(kind)) {
                final String label = kind + "/" + threads + " threads/";
                AtomicInteger closed = new AtomicInteger();

                final CharStream[] c = new CharStream[1];
                c[0] = ints(kind, threads, closed).flatMapToChar(x -> c[0]); // lazy: nothing fails here
                assertIntoItself(label + "flatMapToChar", () -> c[0].toArray(), closed);

                closed = new AtomicInteger();
                final ByteStream[] b = new ByteStream[1];
                b[0] = ints(kind, threads, closed).flatMapToByte(x -> b[0]);
                assertIntoItself(label + "flatMapToByte", () -> b[0].toArray(), closed);

                closed = new AtomicInteger();
                final ShortStream[] s = new ShortStream[1];
                s[0] = ints(kind, threads, closed).flatMapToShort(x -> s[0]);
                assertIntoItself(label + "flatMapToShort", () -> s[0].toArray(), closed);

                closed = new AtomicInteger();
                final IntStream[] i = new IntStream[1];
                i[0] = ints(kind, threads, closed).flatMapToInt(x -> i[0]);
                assertIntoItself(label + "flatMapToInt", () -> i[0].toArray(), closed);

                closed = new AtomicInteger();
                final LongStream[] l = new LongStream[1];
                l[0] = ints(kind, threads, closed).flatMapToLong(x -> l[0]);
                assertIntoItself(label + "flatMapToLong", () -> l[0].toArray(), closed);

                closed = new AtomicInteger();
                final FloatStream[] f = new FloatStream[1];
                f[0] = ints(kind, threads, closed).flatMapToFloat(x -> f[0]);
                assertIntoItself(label + "flatMapToFloat", () -> f[0].toArray(), closed);

                closed = new AtomicInteger();
                final DoubleStream[] d = new DoubleStream[1];
                d[0] = ints(kind, threads, closed).flatMapToDouble(x -> d[0]);
                assertIntoItself(label + "flatMapToDouble", () -> d[0].toArray(), closed);
            }
        }
    }

    // As round 5's testFlatMap_intoItself_manualIteration: the check runs when a mapped stream is opened, so each offending
    // mapper result fails its own hasNext()/next() call, the source element is consumed, the traversal can go on, and the
    // failed check does not close the stream it is part of.
    @Test
    public void testFlatMapToPrimitive_intoItsOwnResult_manualIteration() {
        for (final Kind kind : new Kind[] { Kind.ITERATOR, Kind.ARRAY }) {
            final AtomicInteger mapperCalls = new AtomicInteger();
            final AtomicInteger closed = new AtomicInteger();
            final IntStream[] i = new IntStream[1];

            i[0] = source(kind, 0, 1, 2, 3).onClose(closed::incrementAndGet).flatMapToInt(x -> {
                mapperCalls.incrementAndGet();
                return x == 2 ? IntStream.of(20, 21) : i[0];
            });

            final IntIterator iter = i[0].iterator();

            assertTimeoutPreemptively(TIMEOUT, () -> {
                assertEquals(MESSAGE, assertThrows(IllegalStateException.class, iter::hasNext).getMessage()); // 1 -> the result itself
                assertEquals(1, mapperCalls.get());
                assertTrue(iter.hasNext()); // 2 -> an ordinary stream
                assertEquals(20, iter.nextInt());
                assertEquals(21, iter.nextInt());
                assertEquals(MESSAGE, assertThrows(IllegalStateException.class, iter::nextInt).getMessage()); // 3 -> the result itself
                assertEquals(3, mapperCalls.get());
                assertFalse(iter.hasNext());
                assertThrows(NoSuchElementException.class, iter::nextInt);
            }, kind.name());

            assertEquals(0, closed.get(), kind.name());
            i[0].close();
            assertEquals(1, closed.get(), kind.name());
        }
    }

    // ================================================================================================================
    // Stream.flatMap of the parallel streams: into the returned stream itself and into the upstream itself
    // ================================================================================================================

    // Was: a hang (a worker read the returned stream, whose consumer waited for that worker) or [], depending on the timing,
    // for both parallel streams.
    @Test
    @SuppressWarnings("unchecked")
    public void testParallelFlatMap_intoItsOwnResult() {
        for (final Kind kind : PARALLEL_KINDS) {
            for (final int threads : threadCounts(kind)) {
                final AtomicInteger closed = new AtomicInteger();
                final Stream<Integer>[] h = new Stream[1];
                h[0] = ints(kind, threads, closed).flatMap(x -> h[0]);

                assertIntoItself(kind + "/" + threads, () -> h[0].toList(), closed);
            }
        }
    }

    // Was: lost elements for the iterator-backed stream ([2, 4] for [1, 2, 3, 4]: the upstream became a mapped stream, was
    // read by that worker beside the others and closed), "This stream is already terminated" for the array-backed one.
    @Test
    public void testParallelFlatMap_intoItsUpstream() {
        for (final Kind kind : PARALLEL_KINDS) {
            for (final int threads : threadCounts(kind)) {
                final AtomicInteger closed = new AtomicInteger();
                final Stream<Integer> upstream = ints(kind, threads, closed);
                final Stream<Integer> stream = upstream.flatMap(x -> upstream);

                assertIntoItself(kind + "/" + threads, stream::toList, closed);
            }
        }
    }

    // An executor that runs the workers on the calling thread (Runnable::run): the consumer then pulls from the workers
    // itself, and the check fails the traversal the same way.
    @Test
    @SuppressWarnings("unchecked")
    public void testParallelFlatMap_intoItself_inlineExecutor() {
        for (final Kind kind : PARALLEL_KINDS) {
            final ParallelSettings inline = new ParallelSettings(2, kind == Kind.PARALLEL_ARRAY_ARRAY_SPLIT ? SplitStrategy.ARRAY : SplitStrategy.ITERATOR,
                    Runnable::run);
            final Supplier<Stream<Integer>> source = () -> kind == Kind.PARALLEL_ITERATOR
                    ? Stream.of(new ArrayList<>(Arrays.asList(1, 2, 3, 4, 5, 6)).iterator()).parallel(inline)
                    : Stream.of(1, 2, 3, 4, 5, 6).parallel(inline);

            AtomicInteger closed = new AtomicInteger();
            final Stream<Integer>[] h = new Stream[1];
            h[0] = source.get().onClose(closed::incrementAndGet).flatMap(x -> h[0]);
            assertIntoItself(kind + "/flatMap result", () -> h[0].toList(), closed);

            closed = new AtomicInteger();
            final Stream<Integer> upstream = source.get().onClose(closed::incrementAndGet);
            final Stream<Integer> stream = upstream.flatMap(x -> upstream);
            assertIntoItself(kind + "/flatMap upstream", stream::toList, closed);

            closed = new AtomicInteger();
            final IntStream[] i = new IntStream[1];
            i[0] = source.get().onClose(closed::incrementAndGet).flatMapToInt(x -> i[0]);
            assertIntoItself(kind + "/flatMapToInt result", () -> i[0].toArray(), closed);
        }
    }

    // A worker that meets its own result fails as any worker failure does: the other workers stop (no further mapper
    // call) and the consumer rethrows the failure. The other worker is held inside the mapper until the consumer has seen
    // the failure; released, it must stop instead of mapping the rest of its elements (an infinite source for the
    // iterator-backed stream, the rest of a 10,000-element array otherwise), all of which map to empty streams.
    @Test
    @SuppressWarnings("unchecked")
    public void testParallel_aFailureStopsTheOtherWorkers() {
        final Integer[] array = new Integer[10_000];

        for (int k = 0; k < array.length; k++) {
            array[k] = k;
        }

        for (final Kind kind : PARALLEL_KINDS) {
            for (final boolean toInt : new boolean[] { false, true }) {
                final String label = kind + (toInt ? "/flatMapToInt" : "/flatMap");
                final ExecutorService pool = newPool();
                final Stream<Integer> src;

                if (kind == Kind.PARALLEL_ITERATOR) {
                    src = Stream.of(new Iterator<Integer>() {
                        private int next = 0;

                        @Override
                        public boolean hasNext() {
                            return true;
                        }

                        @Override
                        public Integer next() {
                            return next++;
                        }
                    }).parallel(new ParallelSettings(2, null, pool));
                } else {
                    src = Stream.of(array)
                            .parallel(new ParallelSettings(2, kind == Kind.PARALLEL_ARRAY_ARRAY_SPLIT ? SplitStrategy.ARRAY : SplitStrategy.ITERATOR, pool));
                }

                final CountDownLatch failureSeen = new CountDownLatch(1);
                final AtomicInteger mapperCalls = new AtomicInteger();
                final BaseStream<?, ?, ?, ?, ?, ?, ?, ?>[] h = new BaseStream[1];
                final Executable hasNext;

                if (toInt) {
                    h[0] = src.flatMapToInt(x -> {
                        mapperCalls.incrementAndGet();
                        return x == 0 ? (IntStream) h[0] : awaitThen(failureSeen, IntStream::empty);
                    });
                    hasNext = ((IntStream) h[0]).iterator()::hasNext;
                } else {
                    h[0] = src.flatMap(x -> {
                        mapperCalls.incrementAndGet();
                        return x == 0 ? (Stream<Integer>) h[0] : awaitThen(failureSeen, Stream::<Integer> empty);
                    });
                    hasNext = ((Stream<Integer>) h[0]).iterator()::hasNext;
                }

                assertTimeoutPreemptively(TIMEOUT, () -> {
                    assertEquals(MESSAGE, assertThrows(IllegalStateException.class, hasNext).getMessage());
                    failureSeen.countDown();
                    pool.shutdown();
                    assertTrue(pool.awaitTermination(20, TimeUnit.SECONDS), "the workers stopped"); // NOSONAR
                }, label);

                // element 0 (the failing call) and at most the one element the other worker was held on
                assertTrue(mapperCalls.get() <= 2, label + ": " + mapperCalls.get());
                h[0].close();
            }
        }
    }

    private static <S> S awaitThen(final CountDownLatch latch, final Supplier<S> result) {
        try {
            latch.await(20, TimeUnit.SECONDS);
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        return result.get();
    }

    // ================================================================================================================
    // flatMapToEntry and EntryStream.flatMap run through Stream.flatMap: checked for every kind
    // ================================================================================================================

    @Test
    @SuppressWarnings({ "unchecked", "rawtypes" })
    public void testFlatMapToEntry_intoItself() {
        for (final Kind kind : Kind.values()) {
            for (final int threads : threadCounts(kind)) {
                final String label = kind + "/" + threads + " threads/";

                // the returned EntryStream's entries() are the returned stream of the inner flatMap itself
                final AtomicInteger closed = new AtomicInteger();
                final EntryStream[] h = new EntryStream[1];
                h[0] = ints(kind, threads, closed).flatMapToEntry(x -> h[0].entries());
                assertIntoItself(label + "result", () -> h[0].toList(), closed);

                final AtomicInteger upstreamClosed = new AtomicInteger();
                final Stream<Map.Entry<Integer, Integer>> upstream = entries(kind, threads, upstreamClosed);
                final EntryStream<Integer, Integer> stream = upstream.flatMapToEntry(x -> upstream);
                assertIntoItself(label + "upstream", stream::toList, upstreamClosed);
            }
        }
    }

    @Test
    @SuppressWarnings({ "unchecked", "rawtypes" })
    public void testEntryStreamFlatMap_intoItself() {
        for (final Kind kind : Kind.values()) {
            for (final int threads : threadCounts(kind)) {
                final String label = kind + "/" + threads + " threads/";

                AtomicInteger closed = new AtomicInteger();
                final EntryStream[] f = new EntryStream[1];
                f[0] = EntryStream.of(entries(kind, threads, closed)).flatMap((Function) x -> f[0]);
                assertIntoItself(label + "flatMap(Function) result", () -> f[0].toList(), closed);

                closed = new AtomicInteger();
                final EntryStream[] b = new EntryStream[1];
                b[0] = EntryStream.<Integer, Integer> of(entries(kind, threads, closed)).flatMap((k, v) -> b[0]);
                assertIntoItself(label + "flatMap(BiFunction) result", () -> b[0].toList(), closed);

                closed = new AtomicInteger();
                final EntryStream<Integer, Integer> upstream = EntryStream.of(entries(kind, threads, closed));
                final EntryStream<Integer, Integer> viaFunction = upstream.flatMap(x -> upstream);
                assertIntoItself(label + "flatMap(Function) upstream", viaFunction::toList, closed);

                closed = new AtomicInteger();
                final EntryStream<Integer, Integer> upstream2 = EntryStream.of(entries(kind, threads, closed));
                final EntryStream<Integer, Integer> viaBiFunction = upstream2.flatMap((k, v) -> upstream2);
                assertIntoItself(label + "flatMap(BiFunction) upstream", viaBiFunction::toList, closed);
            }
        }
    }

    // ================================================================================================================
    // Neighbouring cases that must not change
    // ================================================================================================================

    private static <T extends Comparable<? super T>> List<T> sorted(final List<T> list) {
        final List<T> copy = new ArrayList<>(list);
        Collections.sort(copy);
        return copy;
    }

    @Test
    public void testOrdinaryMappedStreamsUnchanged() {
        for (final Kind kind : Kind.values()) {
            for (final int threads : threadCounts(kind)) {
                final String label = kind + "/" + threads;
                final AtomicInteger closed = new AtomicInteger();
                final AtomicInteger mappedClosed = new AtomicInteger();

                assertEquals(Arrays.asList(1, 2, 3, 4, 5, 6, 10, 20, 30, 40, 50, 60),
                        sorted(ints(kind, threads, closed).flatMap(x -> Stream.of(x, x * 10).onClose(mappedClosed::incrementAndGet)).toList()), label);
                assertEquals(1, closed.get(), label);
                assertEquals(6, mappedClosed.get(), label);

                // a null mapped stream is treated as empty
                assertEquals(Arrays.asList(2, 2), ints(kind, threads, new AtomicInteger()).flatMap(x -> x == 2 ? Stream.of(2, 2) : null).toList(), label);
                assertEquals(Arrays.asList(2, 2),
                        ints(kind, threads, new AtomicInteger()).flatMapToInt(x -> x == 2 ? IntStream.of(2, 2) : null).boxed().toList(), label);

                // a mapped stream that is itself the result of another (parallel) flatMap is not the result of this one
                assertEquals(Arrays.asList(1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6),
                        sorted(ints(kind, threads, new AtomicInteger()).flatMap(x -> Stream.of(x, x).parallel(2).flatMap(y -> Stream.of(y))).toList()), label);
                assertEquals(Arrays.asList(1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6),
                        sorted(ints(kind, threads, new AtomicInteger()).flatMapToInt(x -> Stream.of(x, x).parallel(2).flatMapToInt(y -> IntStream.of(y)))
                                .boxed()
                                .toList()),
                        label);

                assertEquals(Arrays.asList(1L, 2L, 3L, 4L, 5L, 6L, 10L, 20L, 30L, 40L, 50L, 60L),
                        sorted(ints(kind, threads, new AtomicInteger()).flatMapToLong(x -> LongStream.of(x, x * 10L)).boxed().toList()), label);
                assertEquals(4, EntryStream.of(entries(kind, threads, new AtomicInteger())).flatMap((k, v) -> EntryStream.of(k, v)).toList().size(), label);
                assertEquals(4,
                        ints(kind, threads, new AtomicInteger()).limit(4).flatMapToEntry(x -> Stream.of(new SimpleImmutableEntry<>(x, x))).toList().size(),
                        label);
            }
        }
    }
}
