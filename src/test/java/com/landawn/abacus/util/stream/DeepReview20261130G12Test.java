package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Deep review 2026-11-30 G12 (AbstractStream.java, lines 1-4946): the sequential {@code mapMulti*} stages (close seen
 * after an upstream callback, close from the consumer of a {@code buffered()} pipeline while the producer scans or
 * emits), the deferred {@code groupBy}/{@code partitionBy} iterator, and the bulk {@code advance}/{@code count} of the
 * {@code splitAt(Predicate)} tail and of {@code skipRange}.
 */
public class DeepReview20261130G12Test extends TestBase {

    // ---- mapMulti / mapMultiToInt / mapMultiToLong / mapMultiToDouble: an upstream callback closes the stream ------

    @Test
    @SuppressWarnings("unchecked")
    public void testMapMultiReadsNothingAfterUpstreamHasNextClosedTheStream() {
        final Stream<Integer>[] holder = new Stream[1];
        final List<Integer> read = new ArrayList<>();
        final List<Integer> mapped = new ArrayList<>();

        holder[0] = Stream.of(1, 2, 3).filter(x -> {
            if (x == 2) {
                holder[0].close();
            }

            return true;
        }).peek(read::add).mapMulti((x, c) -> {
            mapped.add(x);
            c.accept(x);
        });

        final Iterator<Integer> iter = holder[0].iteratorEx();

        assertEquals(1, iter.next());
        assertFalse(iter.hasNext());
        assertEquals(Arrays.asList(1), mapped, "the mapper must not run for an element pulled after the close");
        assertEquals(Arrays.asList(1), read, "nothing more is read from the source after the close");
        assertThrows(NoSuchElementException.class, iter::next);
    }

    @Test
    public void testMapMultiToIntReadsNothingAfterUpstreamHasNextClosedTheStream() {
        final IntStream[] holder = new IntStream[1];
        final List<Integer> mapped = new ArrayList<>();

        holder[0] = closingAtTwo(() -> holder[0].close()).mapMultiToInt((x, c) -> {
            mapped.add(x);
            c.accept(x);
        });

        final IntIteratorEx iter = holder[0].iteratorEx();

        assertEquals(1, iter.nextInt());
        assertFalse(iter.hasNext());
        assertEquals(Arrays.asList(1), mapped);
        assertThrows(NoSuchElementException.class, iter::nextInt);
    }

    @Test
    public void testMapMultiToLongReadsNothingAfterUpstreamHasNextClosedTheStream() {
        final LongStream[] holder = new LongStream[1];
        final List<Integer> mapped = new ArrayList<>();

        holder[0] = closingAtTwo(() -> holder[0].close()).mapMultiToLong((x, c) -> {
            mapped.add(x);
            c.accept(x);
        });

        final LongIteratorEx iter = holder[0].iteratorEx();

        assertEquals(1L, iter.nextLong());
        assertFalse(iter.hasNext());
        assertEquals(Arrays.asList(1), mapped);
        assertThrows(NoSuchElementException.class, iter::nextLong);
    }

    @Test
    public void testMapMultiToDoubleReadsNothingAfterUpstreamHasNextClosedTheStream() {
        final DoubleStream[] holder = new DoubleStream[1];
        final List<Integer> mapped = new ArrayList<>();

        holder[0] = closingAtTwo(() -> holder[0].close()).mapMultiToDouble((x, c) -> {
            mapped.add(x);
            c.accept(x);
        });

        final DoubleIteratorEx iter = holder[0].iteratorEx();

        assertEquals(1d, iter.nextDouble());
        assertFalse(iter.hasNext());
        assertEquals(Arrays.asList(1), mapped);
        assertThrows(NoSuchElementException.class, iter::nextDouble);
    }

    private static Stream<Integer> closingAtTwo(final Runnable closer) {
        return Stream.of(1, 2, 3).filter(x -> {
            if (x == 2) {
                closer.run();
            }

            return true;
        });
    }

    // ---- mapMulti*: results of the rewritten buffer handling ---------------------------------------------------------

    @Test
    public void testMapMultiResultsNullsEmptyExpansionsAndBufferReuse() {
        // Expansion sizes around MAX_BUFFERED_SIZE (10240): a large buffer is released, smaller ones are reused.
        final int[] counts = { 3, 0, 0, 12_000, 1, 0, 20_000, 2, 0 };
        final List<Integer> expected = new ArrayList<>();
        final List<Integer> source = new ArrayList<>();

        for (int v = 0; v < counts.length; v++) {
            source.add(v);

            for (int i = 0; i < counts[v]; i++) {
                expected.add(i % 7 == 3 ? null : v * 100_000 + i);
            }
        }

        final List<Integer> actual = Stream.of(source.iterator()).<Integer> mapMulti((v, c) -> {
            for (int i = 0; i < counts[v]; i++) {
                c.accept(i % 7 == 3 ? null : v * 100_000 + i);
            }
        }).toList();

        assertEquals(expected, actual);

        final int[] expectedInts = expected.stream().mapToInt(e -> e == null ? -1 : e).toArray();

        assertArrayEquals(expectedInts, Stream.of(source).mapMultiToInt((v, c) -> {
            for (int i = 0; i < counts[v]; i++) {
                c.accept(i % 7 == 3 ? -1 : v * 100_000 + i);
            }
        }).toArray());
        assertArrayEquals(Arrays.stream(expectedInts).asLongStream().toArray(), Stream.of(source).mapMultiToLong((v, c) -> {
            for (int i = 0; i < counts[v]; i++) {
                c.accept(i % 7 == 3 ? -1 : v * 100_000 + i);
            }
        }).toArray());
        assertArrayEquals(Arrays.stream(expectedInts).asDoubleStream().toArray(), Stream.of(source).mapMultiToDouble((v, c) -> {
            for (int i = 0; i < counts[v]; i++) {
                c.accept(i % 7 == 3 ? -1 : v * 100_000 + i);
            }
        }).toArray());

        // next() without hasNext(), and exhaustion
        final Iterator<Integer> iter = Stream.of(1, 2, 3).<Integer> mapMulti((v, c) -> {
            if (v != 2) {
                c.accept(v);
                c.accept(-v);
            }
        }).iteratorEx();

        assertEquals(1, iter.next());
        assertEquals(-1, iter.next());
        assertEquals(3, iter.next());
        assertTrue(iter.hasNext());
        assertEquals(-3, iter.next());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
    }

    @Test
    public void testMapMultiFailedMapperDiscardsItsOutputAndIterationContinues() {
        final Iterator<Integer> iter = Stream.of(1, 2, 3).<Integer> mapMulti((v, c) -> {
            c.accept(v);

            if (v == 2) {
                throw new IllegalStateException("boom");
            }

            c.accept(v * 10);
        }).iteratorEx();

        assertEquals(1, iter.next());
        assertEquals(10, iter.next());
        assertThrows(IllegalStateException.class, iter::hasNext);
        assertEquals(3, iter.next(), "the 2 emitted by the failed call is not exposed");
        assertEquals(30, iter.next());
        assertFalse(iter.hasNext());

        final IntIteratorEx ints = Stream.of(1, 2, 3).mapMultiToInt((v, c) -> {
            c.accept(v);

            if (v == 2) {
                throw new IllegalStateException("boom");
            }

            c.accept(v * 10);
        }).iteratorEx();

        assertEquals(1, ints.nextInt());
        assertEquals(10, ints.nextInt());
        assertThrows(IllegalStateException.class, ints::hasNext);
        assertEquals(3, ints.nextInt());
        assertEquals(30, ints.nextInt());
        assertFalse(ints.hasNext());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void testMapMultiCloseInsideTheMapperDropsItsOutputAndStops() {
        final Stream<Integer>[] objs = new Stream[1];
        objs[0] = Stream.of(1, 2, 3).mapMulti((v, c) -> {
            c.accept(v);

            if (v == 2) {
                objs[0].close();

                for (int i = 0; i < 50; i++) {
                    c.accept(i); // emitted after the close: dropped, and must not fail
                }
            }
        });

        final Iterator<Integer> iter = objs[0].iteratorEx();

        assertEquals(1, iter.next());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);

        final IntStream[] ints = new IntStream[1];
        ints[0] = Stream.of(1, 2, 3).mapMultiToInt((v, c) -> {
            for (int i = 0; i < 20; i++) {
                c.accept(v);
            }

            if (v == 2) {
                ints[0].close();

                for (int i = 0; i < 50; i++) {
                    c.accept(i); // the buffer was released by the close while 20 values were pending
                }
            }
        });

        final IntIteratorEx intIter = ints[0].iteratorEx();

        for (int i = 0; i < 20; i++) {
            assertEquals(1, intIter.nextInt());
        }

        assertFalse(intIter.hasNext());
        assertThrows(NoSuchElementException.class, intIter::nextInt);

        final LongStream[] longs = new LongStream[1];
        longs[0] = Stream.of(1, 2, 3).mapMultiToLong((v, c) -> {
            for (int i = 0; i < 20; i++) {
                c.accept(v);
            }

            if (v == 2) {
                longs[0].close();

                for (int i = 0; i < 50; i++) {
                    c.accept(i);
                }
            }
        });

        final LongIteratorEx longIter = longs[0].iteratorEx();

        for (int i = 0; i < 20; i++) {
            assertEquals(1L, longIter.nextLong());
        }

        assertFalse(longIter.hasNext());

        final DoubleStream[] doubles = new DoubleStream[1];
        doubles[0] = Stream.of(1, 2, 3).mapMultiToDouble((v, c) -> {
            for (int i = 0; i < 20; i++) {
                c.accept(v);
            }

            if (v == 2) {
                doubles[0].close();

                for (int i = 0; i < 50; i++) {
                    c.accept(i);
                }
            }
        });

        final DoubleIteratorEx doubleIter = doubles[0].iteratorEx();

        for (int i = 0; i < 20; i++) {
            assertEquals(1d, doubleIter.nextDouble());
        }

        assertFalse(doubleIter.hasNext());
    }

    @Test
    public void testMapMultiPendingElementsAreNotReturnedAfterClose() {
        final Stream<Integer> objs = Stream.of(1, 2).mapMulti((v, c) -> {
            c.accept(v);
            c.accept(v);
            c.accept(v);
        });
        final Iterator<Integer> iter = objs.iteratorEx();

        assertEquals(1, iter.next());
        objs.close();
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);

        final IntStream ints = Stream.of(1, 2).mapMultiToInt((v, c) -> {
            c.accept(v);
            c.accept(v);
            c.accept(v);
        });
        final IntIteratorEx intIter = ints.iteratorEx();

        assertEquals(1, intIter.nextInt());
        ints.close();
        assertThrows(NoSuchElementException.class, intIter::nextInt);
        assertFalse(intIter.hasNext());
    }

    // ---- mapMulti* behind buffered(): the consumer closes while the producer thread is inside the mapper -----------

    /**
     * The consumer of a {@code buffered()} pipeline closes it while the producer thread is still emitting from one
     * mapper call. Closing used to clear the list (or reset the array and its size) under the emitting thread, which
     * made the mapper's {@code consumer.accept} fail with {@code ArrayIndexOutOfBoundsException}.
     */
    @Test
    public void testMapMultiCloseFromBufferedConsumerDoesNotBreakAnEmittingMapper() throws Exception {
        for (int round = 0; round < 12; round++) {
            assertNull(closeWhileEmitting(mapper -> Stream.of(1, 2, 3).<Integer> mapMulti((x, c) -> mapper.accept(c::accept))), "mapMulti");
            assertNull(closeWhileEmitting(mapper -> Stream.of(1, 2, 3).mapMultiToInt((x, c) -> mapper.accept(c::accept)).boxed()), "mapMultiToInt");
            assertNull(closeWhileEmitting(mapper -> Stream.of(1, 2, 3).mapMultiToLong((x, c) -> mapper.accept(c::accept)).boxed()), "mapMultiToLong");
            assertNull(closeWhileEmitting(mapper -> Stream.of(1, 2, 3).mapMultiToDouble((x, c) -> mapper.accept(c::accept)).boxed()), "mapMultiToDouble");
            assertNull(closeWhileEmitting(mapper -> IntStream.of(1).mapMulti((x, c) -> mapper.accept(c::accept)).boxed()), "IntStream.mapMulti");
            assertNull(closeWhileEmitting(mapper -> LongStream.of(1).mapMulti((x, c) -> mapper.accept(c::accept)).boxed()), "LongStream.mapMulti");
            assertNull(closeWhileEmitting(mapper -> DoubleStream.of(1).mapMulti((x, c) -> mapper.accept(c::accept)).boxed()), "DoubleStream.mapMulti");
        }
    }

    private interface IntSink {
        void accept(int value);
    }

    private interface Emitter {
        void accept(IntSink sink);
    }

    private static Throwable closeWhileEmitting(final Function<Emitter, Stream<?>> pipeline) throws InterruptedException {
        final AtomicReference<Throwable> failure = new AtomicReference<>();
        final CountDownLatch emitting = new CountDownLatch(1);
        final CountDownLatch released = new CountDownLatch(1);
        final CountDownLatch done = new CountDownLatch(1);

        final Emitter emitter = sink -> {
            try {
                for (int i = 0; i < 300_000; i++) {
                    sink.accept(i);

                    if (i == 2_000) {
                        emitting.countDown();
                    }
                }

                // Keep emitting until the close has happened, so that the close always overlaps this mapper call.
                released.await(10, TimeUnit.SECONDS);

                for (int i = 0; i < 100_000; i++) {
                    sink.accept(i);
                }
            } catch (final Throwable e) {
                failure.compareAndSet(null, e);
            } finally {
                done.countDown();
            }
        };

        final Stream<?> stream = pipeline.apply(emitter).buffered(4);
        final Thread consumer = new Thread(() -> {
            try {
                stream.iteratorEx().hasNext();
            } catch (final Throwable e) {
                // the stream is closed under this call: any outcome is acceptable here
            }
        });

        consumer.start();

        try {
            assertTrue(emitting.await(20, TimeUnit.SECONDS), "the producer never reached the mapper");
            stream.close();
        } finally {
            released.countDown();
        }

        assertTrue(done.await(20, TimeUnit.SECONDS), "the mapper call did not finish");
        consumer.join(20_000);

        return failure.get();
    }

    /**
     * The consumer of a {@code buffered()} pipeline closes it while the producer thread scans a source for which the
     * mapper emits nothing: the producer must stop reading the source.
     */
    @Test
    public void testMapMultiScanningBufferedProducerStopsAfterClose() throws Exception {
        assertProducerStopsScanning(src -> Stream.of(src).<Integer> mapMulti((x, c) -> {
            if (x == 0) {
                c.accept(x);
            }
        }));
        assertProducerStopsScanning(src -> Stream.of(src).mapMultiToInt((x, c) -> {
            if (x == 0) {
                c.accept(x);
            }
        }).boxed());
        assertProducerStopsScanning(src -> Stream.of(src).mapMultiToLong((x, c) -> {
            if (x == 0) {
                c.accept(x);
            }
        }).boxed());
        assertProducerStopsScanning(src -> Stream.of(src).mapMultiToDouble((x, c) -> {
            if (x == 0) {
                c.accept(x);
            }
        }).boxed());
    }

    private static void assertProducerStopsScanning(final Function<Iterator<Integer>, Stream<?>> pipeline) throws InterruptedException {
        final CountDownLatch scanning = new CountDownLatch(1);
        final CountDownLatch stillReading = new CountDownLatch(1);
        final boolean[] closedByTest = { false };

        // An endless source. Its counters are plain fields of the producer thread; closedByTest is written by the test
        // thread after close() returned and read here without synchronization on purpose (a volatile read in this loop
        // would act as a memory barrier for the stage under test).
        final Iterator<Integer> source = new Iterator<>() {
            private int next = 0;
            private long reads = 0;
            private long readsAfterClose = 0;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public Integer next() {
                if (++reads == 50_000) {
                    scanning.countDown();
                }

                if (closedByTest[0] && ++readsAfterClose == 5_000_000) {
                    stillReading.countDown();
                }

                return next++;
            }
        };

        final Stream<?> stream = pipeline.apply(source).buffered(4);

        assertEquals(0, ((Number) stream.iteratorEx().next()).intValue());
        assertTrue(scanning.await(20, TimeUnit.SECONDS), "the producer is not scanning");

        stream.close();
        closedByTest[0] = true;

        // Reading 5,000,000 more elements takes a scanning producer a few milliseconds; a stopped one never gets there.
        assertFalse(stillReading.await(700, TimeUnit.MILLISECONDS), "the producer kept reading the source after close()");
    }

    // ---- groupBy / partitionBy: the deferred entry iterator --------------------------------------------------------

    @Test
    @SuppressWarnings("unchecked")
    public void testGroupByHasNextIsFalseWhenTheEntryIteratorClosedTheStream() {
        final Stream<Map.Entry<Integer, List<Integer>>>[] holder = new Stream[1];
        final int[] hasNextCalls = { 0 };

        holder[0] = Stream.of(1, 2, 3).groupBy(x -> x, () -> new HookedMap<>(() -> {
            if (++hasNextCalls[0] == 1) {
                holder[0].close();
            }
        }));

        final Iterator<Map.Entry<Integer, List<Integer>>> iter = holder[0].iteratorEx();

        // The map's entry iterator closed the stream inside hasNext(): no element may be promised, since next() refuses it.
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
    }

    @Test
    public void testGroupByAndPartitionByResults() {
        final int[] hasNextCalls = { 0 };
        final Map<Integer, List<Integer>> grouped = Stream.of(1, 2, 3, 4, 5)
                .groupBy(x -> x % 2, () -> new HookedMap<>(() -> hasNextCalls[0]++))
                .toMap(Map.Entry::getKey, Map.Entry::getValue);

        assertEquals(Arrays.asList(1, 3, 5), grouped.get(1));
        assertEquals(Arrays.asList(2, 4), grouped.get(0));
        assertTrue(hasNextCalls[0] >= 3);

        assertEquals("[false=[1], true=[3, 2]]", Stream.of(3, 1, 2).partitionBy(x -> x > 1).toList().toString());
        assertEquals("[false=[], true=[]]", Stream.<Integer> empty().partitionBy(x -> x > 1).toList().toString());
        assertEquals(2, Stream.of(3, 1, 2).iterator().hasNext() ? Stream.of(3, 1, 2).groupBy(x -> x > 1).count() : -1);
    }

    /** A map whose entry iterator runs a hook at the start of every hasNext() call. */
    private static final class HookedMap<K, V> extends AbstractMap<K, V> {
        private final Map<K, V> map = new HashMap<>();
        private final Runnable hook;

        HookedMap(final Runnable hook) {
            this.hook = hook;
        }

        @Override
        public V put(final K key, final V value) {
            return map.put(key, value);
        }

        @Override
        public V get(final Object key) {
            return map.get(key);
        }

        @Override
        public Set<Entry<K, V>> entrySet() {
            final Set<Entry<K, V>> entries = map.entrySet();

            return new AbstractSet<>() {
                @Override
                public Iterator<Entry<K, V>> iterator() {
                    final Iterator<Entry<K, V>> iter = entries.iterator();

                    return new Iterator<>() {
                        @Override
                        public boolean hasNext() {
                            hook.run();
                            return iter.hasNext();
                        }

                        @Override
                        public Entry<K, V> next() {
                            return iter.next();
                        }
                    };
                }

                @Override
                public int size() {
                    return entries.size();
                }
            };
        }
    }

    // ---- splitAt(Predicate): the tail advances and counts through the source ---------------------------------------

    @Test
    public void testSplitAtPredicateTailCountsAndSkipsInBulk() {
        final Integer[] a = new Integer[1000];
        Arrays.setAll(a, i -> i);

        final int[] nextCalls = { 0 };
        final List<Long> counts = Stream.of(new BulkSource(a, nextCalls, -1)).splitAt(x -> x == 10).map(Stream::count).toList();

        assertEquals(Arrays.asList(10L, 990L), counts);
        assertEquals(11, nextCalls[0], "only the head and the boundary element are read one by one");

        nextCalls[0] = 0;
        final List<List<Integer>> skipped = Stream.of(new BulkSource(a, nextCalls, -1)).splitAt(x -> x == 10).map(s -> s.skip(985).toList()).toList();

        assertEquals(Arrays.asList(Arrays.asList(), Arrays.asList(995, 996, 997, 998, 999)), skipped);
        assertEquals(11 + 5, nextCalls[0], "the 985 skipped tail elements are not read one by one");
    }

    @Test
    public void testSplitAtPredicateTailSkipAndCountMatchElementByElementTraversal() {
        final List<Integer> all = Arrays.asList(0, 1, 2, 3, 4, 5, 6, 7);

        for (int boundary = 0; boundary <= 9; boundary++) {
            final int b = boundary;
            final int headSize = Math.min(b, all.size());
            final List<Integer> tail = all.subList(headSize, all.size());

            for (int n = 0; n <= 10; n++) {
                final int skip = n;
                final List<Integer> expected = tail.subList(Math.min(skip, tail.size()), tail.size());

                // array-backed (bulk) and iterator-backed (element by element) sources
                assertEquals(expected, Stream.of(all.toArray(new Integer[0])).splitAt(x -> x == b).skip(1).map(s -> s.skip(skip).toList()).first().get());
                assertEquals(expected, Stream.of(all.iterator()).splitAt(x -> x == b).skip(1).map(s -> s.skip(skip).toList()).first().get());
                assertEquals(expected.size(), Stream.of(all).splitAt(x -> x == b).skip(1).map(s -> s.skip(skip).count()).first().get());
                assertEquals(Math.max(0, tail.size() - skip),
                        Stream.of(all.iterator()).splitAt(x -> x == b).skip(1).map(s -> s.skip(skip).count()).first().get());
            }

            assertEquals(Arrays.asList(all.subList(0, headSize), tail), Stream.of(all).splitAt(x -> x == b).map(Stream::toList).toList());
        }
    }

    @Test
    public void testSplitAtPredicateTailKeepsBoundaryElementWhenTheSourceAdvanceFails() {
        final Integer[] a = { 0, 1, 2, 3, 4, 5 };
        final int[] nextCalls = { 0 };
        final ObjIteratorEx<Stream<Integer>> parts = Stream.of(new BulkSource(a, nextCalls, 1)).splitAt(x -> x == 2).iteratorEx();

        assertEquals(Arrays.asList(0, 1), parts.next().toList());

        final ObjIteratorEx<Integer> tail = parts.next().iteratorEx();

        assertTrue(tail.supportsFailureAtomicAdvance());
        assertThrows(IllegalStateException.class, () -> tail.advance(3)); // the source's advance fails once
        assertEquals(2, tail.next(), "the buffered boundary element survives the failed advance");
        tail.advance(2);
        assertEquals(5, tail.next());
        assertFalse(tail.hasNext());
    }

    // ---- skipRange: bulk count() and advance(n) ------------------------------------------------------------------

    @Test
    public void testSkipRangeCountsAndSkipsInBulk() {
        final Integer[] a = new Integer[1000];
        Arrays.setAll(a, i -> i);

        final int[] nextCalls = { 0 };

        assertEquals(990, Stream.of(new BulkSource(a, nextCalls, -1)).skipRange(10, 20).count());
        assertEquals(0, nextCalls[0]);

        assertEquals(Arrays.asList(995, 996, 997, 998, 999), Stream.of(new BulkSource(a, nextCalls, -1)).skipRange(10, 20).skip(985).toList());
        assertEquals(5, nextCalls[0]);

        nextCalls[0] = 0;
        assertEquals(Arrays.asList(5, 6, 7, 8, 9, 20, 21, 22), Stream.of(new BulkSource(a, nextCalls, -1)).skipRange(10, 20).skip(5).limit(8).toList());
        assertEquals(8, nextCalls[0]);

        nextCalls[0] = 0;
        assertEquals(985, Stream.of(new BulkSource(a, nextCalls, -1)).skipRange(10, 20).skip(5).count());
        assertEquals(0, nextCalls[0]);
    }

    @Test
    public void testSkipRangeAdvanceAndCountMatchElementByElementTraversal() {
        for (int len = 0; len <= 7; len++) {
            final List<Integer> all = new ArrayList<>();

            for (int i = 0; i < len; i++) {
                all.add(i);
            }

            for (int start = 0; start <= 8; start++) {
                for (int end = start + 1; end <= 9; end++) {
                    final List<Integer> kept = new ArrayList<>();

                    for (int i = 0; i < len; i++) {
                        if (i < start || i >= end) {
                            kept.add(i);
                        }
                    }

                    for (int read = 0; read <= kept.size(); read++) {
                        for (int n = 0; n <= 9; n++) {
                            final List<Integer> expected = kept.subList(Math.min(read + n, kept.size()), kept.size());
                            final String msg = "len=" + len + " skipRange(" + start + ", " + end + ") read=" + read + " advance=" + n;

                            // array-backed, collection-backed (both bulk) and plain iterator (element by element)
                            for (int kind = 0; kind < 3; kind++) {
                                assertEquals(expected, drain(advanced(source(all, kind).skipRange(start, end).iteratorEx(), read, n)), msg + " kind=" + kind);
                                assertEquals(expected.size(), advanced(source(all, kind).skipRange(start, end).iteratorEx(), read, n).count(),
                                        msg + " kind=" + kind);
                            }

                            assertEquals(expected, source(all, 0).skipRange(start, end).skip(read).skip(n).toList(), msg);
                        }
                    }

                    assertEquals(kept, source(all, 0).skipRange(start, end).toList());
                    assertEquals(kept.size(), source(all, 1).skipRange(start, end).count());
                    assertEquals(kept.size(), source(all, 2).skipRange(start, end).count());
                }
            }
        }

        assertEquals(Arrays.asList(1, 2, 3), Stream.of(1, 2, 3).skipRange(2, 2).toList());
        assertEquals(Arrays.asList(1), Stream.of(1, 2, 3).skipRange(1, Integer.MAX_VALUE).toList());
        assertEquals(1, Stream.of(1, 2, 3).skipRange(1, Integer.MAX_VALUE).count());
        assertEquals(0, Stream.of(1, 2, 3).skipRange(1, Integer.MAX_VALUE).skip(Long.MAX_VALUE).count());
        assertThrows(IllegalArgumentException.class, () -> Stream.of(1, 2, 3).skipRange(2, 1));
    }

    @Test
    public void testSkipRangeFailedBulkAdvanceConsumesNothing() {
        final Integer[] a = { 0, 1, 2, 3, 4, 5, 6, 7 };
        final int[] nextCalls = { 0 };
        final ObjIteratorEx<Integer> iter = Stream.of(new BulkSource(a, nextCalls, 1)).skipRange(2, 4).iteratorEx();

        assertTrue(iter.supportsFailureAtomicAdvance());
        assertThrows(IllegalStateException.class, () -> iter.advance(3)); // across the range; the source's advance fails once
        iter.advance(3); // the retry skips 0, 1 and 4, and drops 2 and 3
        assertEquals(Arrays.asList(5, 6, 7), drain(iter));
    }

    private static Stream<Integer> source(final List<Integer> all, final int kind) {
        return kind == 0 ? Stream.of(all.toArray(new Integer[0])) : (kind == 1 ? Stream.of(new ArrayList<>(all)) : Stream.of(all.iterator()));
    }

    private static <T> ObjIteratorEx<T> advanced(final ObjIteratorEx<T> iter, final int read, final long n) {
        for (int i = 0; i < read; i++) {
            iter.next();
        }

        iter.advance(n);

        return iter;
    }

    private static <T> List<T> drain(final Iterator<T> iter) {
        final List<T> result = new ArrayList<>();

        while (iter.hasNext()) {
            result.add(iter.next());
        }

        return result;
    }

    /** An array source with O(1), failure-atomic advance/count that counts its next() calls. */
    private static final class BulkSource extends ObjIteratorEx<Integer> {
        private final Integer[] a;
        private final int[] nextCalls;
        private int advanceFailures;
        private int cursor = 0;

        BulkSource(final Integer[] a, final int[] nextCalls, final int advanceFailures) {
            this.a = a;
            this.nextCalls = nextCalls;
            this.advanceFailures = advanceFailures;
        }

        @Override
        public boolean hasNext() {
            return cursor < a.length;
        }

        @Override
        public Integer next() {
            if (cursor >= a.length) {
                throw new NoSuchElementException();
            }

            nextCalls[0]++;
            return a[cursor++];
        }

        @Override
        public void advance(final long n) {
            if (n <= 0) {
                return;
            }

            if (advanceFailures > 0) {
                advanceFailures--;
                throw new IllegalStateException("advance failed");
            }

            cursor = n < a.length - cursor ? cursor + (int) n : a.length;
        }

        @Override
        public long count() {
            final int result = a.length - cursor;
            cursor = a.length;
            return result;
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            return true;
        }
    }
}
