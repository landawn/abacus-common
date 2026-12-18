package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.MergeResult;

class ParallelStreamReviewTest extends TestBase {

    @Test
    @Timeout(10)
    void parallelMergePreservesUnpairedSuffixAndClosesOriginalSources() {
        for (final int size : new int[] { 4, 5, 6, 9, 17, 31 }) {
            final List<Stream<Integer>> streams = new ArrayList<>();
            final List<Iterator<Integer>> iterators = new ArrayList<>();
            final List<Integer> expected = new ArrayList<>();
            final AtomicInteger closed = new AtomicInteger();

            for (int i = 0; i < size; i++) {
                final List<Integer> run = List.of(i, i + size);
                streams.add(Stream.of(run).onClose(closed::incrementAndGet));
                iterators.add(run.iterator());
                expected.addAll(run);
            }

            // All keys tie. The order must survive every round, including an odd final source.
            assertEquals(expected, Stream.parallelMerge(streams, (a, b) -> MergeResult.TAKE_FIRST, 4).toList());
            assertEquals(size, closed.get());
            assertEquals(expected, Stream.parallelMergeIterators(iterators, (a, b) -> MergeResult.TAKE_FIRST, 4).toList());
        }
    }

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> void throwUnchecked(final Throwable failure) throws E {
        throw (E) failure;
    }

    @Test
    @Timeout(10)
    void earlyRejectionWithHugeThreadLimitClosesIteratorSource() {
        final RejectedExecutionException rejected = new RejectedExecutionException();
        final AtomicInteger closed = new AtomicInteger();
        final Executor executor = task -> {
            throw rejected;
        };
        final Stream<Integer> stream = source().parallel(Integer.MAX_VALUE, executor).onClose(closed::incrementAndGet);

        assertSame(rejected, assertThrows(RejectedExecutionException.class, () -> stream.anyMatch(x -> true)));
        assertEquals(1, closed.get());
    }

    @Test
    void hugeCustomLimitAllowsBufferedStagesToReachTheExecutorAndCloseOnRejection() {
        final RejectedExecutionException rejected = new RejectedExecutionException();
        final AtomicInteger attempts = new AtomicInteger();
        final AtomicInteger closed = new AtomicInteger();
        final Executor executor = task -> {
            attempts.incrementAndGet();
            throw rejected;
        };

        final Stream<Integer> objects = source().parallel(Integer.MAX_VALUE, executor).onClose(closed::incrementAndGet);
        assertSame(rejected, assertThrows(RejectedExecutionException.class, () -> objects.filter(x -> true).anyMatch(x -> true)));
        assertEquals(1, attempts.get());
        assertEquals(1, closed.get());

        final IntStream ints = source().mapToInt(Integer::intValue).parallel(Integer.MAX_VALUE, executor).onClose(closed::incrementAndGet);
        assertSame(rejected, assertThrows(RejectedExecutionException.class, () -> ints.map(x -> x + 1).anyMatch(x -> true)));
        assertEquals(2, attempts.get());
        assertEquals(2, closed.get());
    }

    @Test
    void collectPreservesCheckedCombinerFailureAndClosesSource() {
        final IOException failure = new IOException("combine");
        final RuntimeException close = new RuntimeException("close");
        final Stream<Integer> stream = Stream.of(1, 2).parallel(2, Runnable::run).onClose(() -> {
            throw close;
        });

        assertSame(failure, assertThrows(IOException.class, () -> stream.collect(StringBuilder::new, (s, i) -> s.append(i),
                (a, b) -> ParallelStreamReviewTest.<RuntimeException> throwUnchecked(failure))));
        assertArrayEquals(new Throwable[] { close }, failure.getSuppressed());
    }

    @Test
    void closeReportsEachFailureInstanceOnlyOnceAcrossStages() {
        final RuntimeException first = new RuntimeException("first");
        final RuntimeException later = new RuntimeException("later");
        final AtomicInteger invocations = new AtomicInteger();
        final Runnable repeated = () -> {
            invocations.incrementAndGet();
            throw later;
        };
        final Stream<Integer> stream = Stream.of(1).onClose(() -> {
            throw first;
        }).onClose(repeated).map(i -> i).onClose(repeated);

        assertSame(first, assertThrows(RuntimeException.class, stream::close));
        assertArrayEquals(new Throwable[] { later }, first.getSuppressed());
        assertEquals(2, invocations.get());
    }

    private static Stream<Integer> source() {
        return Stream.of(new Iterator<Integer>() {
            private int value;
            private boolean exhausted;

            @Override
            public boolean hasNext() {
                assertFalse(exhausted, "Worker probed the source after the first end-of-input signal");
                exhausted = value == 3;
                return !exhausted;
            }

            @Override
            public Integer next() {
                return ++value;
            }
        });
    }

    @Test
    void objectWorkersShareTheEndOfInputIncludingLookahead() {
        assertEquals(List.of(1, 2, -3), source().parallel(4, Runnable::run).mapLastOrElse(x -> -x, x -> x).toList());
        assertEquals(List.of(1, 3), source().parallel(4, Runnable::run).filter(x -> x != 2).toList());
        assertEquals(0, source().parallel(4, Runnable::run).dropWhile(x -> true).count());
        assertEquals(6, source().parallel(4, Runnable::run).reduce(Integer::sum).get());
        assertFalse(source().parallel(4, Runnable::run).anyMatch(x -> x < 0));
    }

    @Test
    void primitiveWorkersShareTheEndOfInput() {
        assertEquals(3, source().mapToByte(Integer::byteValue).parallel(4, Runnable::run).map(x -> x).count());
        assertEquals(3, source().mapToChar(x -> (char) x.intValue()).parallel(4, Runnable::run).filter(x -> true).count());
        assertEquals(0, source().mapToShort(Integer::shortValue).parallel(4, Runnable::run).dropWhile(x -> true).count());
        assertEquals(6, source().mapToInt(Integer::intValue).parallel(4, Runnable::run).reduce(Integer::sum).get());
        assertFalse(source().mapToLong(Integer::longValue).parallel(4, Runnable::run).anyMatch(x -> x < 0));
        assertTrue(source().mapToFloat(Integer::floatValue).parallel(4, Runnable::run).allMatch(x -> x > 0));
        assertTrue(source().mapToDouble(Integer::doubleValue).parallel(4, Runnable::run).noneMatch(x -> x < 0));
    }

    @Test
    @Timeout(10)
    void flatMapCannotDrainAnAliasOfItsInputCursor() {
        for (final int workers : new int[] { 1, 3 }) {
            final AtomicInteger closes = new AtomicInteger();
            final Stream<Integer> input = source().parallel(workers, Runnable::run).onClose(closes::incrementAndGet);
            final Stream<Integer> view = input.sequential();
            assertEquals("Cannot flatMap a stream into itself",
                    assertThrows(IllegalStateException.class, () -> input.flatMap(x -> view).toList()).getMessage());
            assertEquals(1, closes.get());

            final IntStream ints = source().mapToInt(Integer::intValue).parallel(workers, Runnable::run).onClose(closes::incrementAndGet);
            final IntStream intView = ints.sequential();
            assertEquals("Cannot flatMap a stream into itself",
                    assertThrows(IllegalStateException.class, () -> ints.flatMap(x -> intView).toArray()).getMessage());
            assertEquals(2, closes.get());
        }
    }

    @Test
    @Timeout(10)
    void flatMapCannotReadItsOwnOutputThroughASequentialView() {
        for (final boolean iterator : new boolean[] { false, true }) {
            final AtomicInteger closes = new AtomicInteger();
            final AtomicReference<Stream<Integer>> view = new AtomicReference<>();
            final Stream<Integer> mapped = (iterator ? source() : Stream.of(1, 2, 3)).parallel(2, Runnable::run)
                    .onClose(closes::incrementAndGet)
                    .flatMap(x -> view.get());
            view.set(mapped.sequential());

            assertEquals("Cannot flatMap a stream into itself", assertThrows(IllegalStateException.class, mapped::toList).getMessage());
            assertEquals(1, closes.get());

            final AtomicReference<IntStream> intView = new AtomicReference<>();
            final IntStream ints = (iterator ? source() : Stream.of(1, 2, 3)).parallel(2, Runnable::run)
                    .onClose(closes::incrementAndGet)
                    .flatMapToInt(x -> intView.get());
            intView.set(ints.sequential());

            assertEquals("Cannot flatMap a stream into itself", assertThrows(IllegalStateException.class, ints::toArray).getMessage());
            assertEquals(2, closes.get());
        }
    }

    @Test
    void unpaddedZipBoundsWorkersByTheShortestArrayPartner() {
        final AtomicInteger submissions = new AtomicInteger();
        final Executor inline = task -> {
            submissions.incrementAndGet();
            task.run();
        };

        final Stream<Integer> pairs = source().parallel(16, inline).zipWith(Stream.of(new Integer[] { 0, 10, 20, 30 }, 1, 3), Integer::sum);
        assertEquals(16, pairs.maxThreadNum());
        assertEquals(List.of(11, 22), pairs.toList());
        assertTrue(submissions.get() <= 2);

        submissions.set(0);
        final IntStream triples = source().mapToInt(Integer::intValue)
                .parallel(16, inline)
                .zipWith(IntStream.of(10, 20, 30), IntStream.of(100), (x, y, z) -> x + y + z);
        assertEquals(16, triples.maxThreadNum());
        assertArrayEquals(new int[] { 111 }, triples.toArray());
        assertEquals(1, submissions.get());

        submissions.set(0);
        final AtomicInteger closes = new AtomicInteger();
        assertEquals(0,
                source().mapToInt(Integer::intValue)
                        .onClose(closes::incrementAndGet)
                        .parallel(16, inline)
                        .zipWith(IntStream.empty().onClose(closes::incrementAndGet), Integer::sum)
                        .count());
        assertEquals(0, submissions.get());
        assertEquals(2, closes.get());

        // A padded zip can still produce every element of the iterator.
        assertArrayEquals(new int[] { 11, 2, 3 },
                source().mapToInt(Integer::intValue).parallel(4, inline).zipWith(IntStream.of(10), 0, 0, Integer::sum).toArray());
    }

    @Test
    @Timeout(15)
    void exhaustionStillAllowsOtherWorkersToDrainMappedChildren() {
        final CountDownLatch exhausted = new CountDownLatch(1);
        final Iterator<Integer> iterator = new Iterator<>() {
            private boolean consumed;

            @Override
            public boolean hasNext() {
                if (consumed) {
                    assertEquals(1, exhausted.getCount());
                    exhausted.countDown();
                }

                return !consumed;
            }

            @Override
            public Integer next() {
                consumed = true;
                return 7;
            }
        };

        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            final int[] result = Stream.of(iterator).parallel(2, pool).flatMapToInt(x -> {
                try {
                    assertTrue(exhausted.await(5, TimeUnit.SECONDS));
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(e);
                }

                return IntStream.of(x, x + 1);
            }).toArray();

            assertArrayEquals(new int[] { 7, 8 }, result);
        }
    }
}
