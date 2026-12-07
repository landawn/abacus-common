package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.function.BytePredicate;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;

/**
 * Deep review 2026-11-30, group G46: ParallelArrayByteStream / ParallelIteratorByteStream.
 *
 * <p>This round changed Javadoc (class note on takeWhile/dropWhile, onEach read-ahead, zipWith output order) and moved the
 * worker-count expressions of the padded {@code zipWith} overloads into locals. The tests pin the documented behaviour
 * with latches (no reliance on thread scheduling for an assertion) and check the touched zip paths against the
 * sequential stream.
 */
public class DeepReview20261130G46Test extends TestBase {

    private static final int ARRAY_SLICED = 0;
    private static final int ARRAY_SHARED_CURSOR = 1;
    private static final int ITERATOR_BACKED = 2;
    private static final int[] SOURCES = { ARRAY_SLICED, ARRAY_SHARED_CURSOR, ITERATOR_BACKED };

    private static ByteStream parallel(final int source, final byte[] a, final int maxThreadNum) {
        switch (source) {
            case ARRAY_SLICED:
                return ByteStream.of(a).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ARRAY).maxThreadNum(maxThreadNum).build());
            case ARRAY_SHARED_CURSOR:
                return ByteStream.of(a).parallel(ParallelSettings.builder().splitStrategy(SplitStrategy.ITERATOR).maxThreadNum(maxThreadNum).build());
            default:
                return ByteStream.of(ByteIterator.of(a)).parallel(maxThreadNum);
        }
    }

    private static byte[] sequence(final int size) {
        final byte[] a = new byte[size];

        for (int i = 0; i < size; i++) {
            a[i] = (byte) (i * 7 + 3);
        }

        return a;
    }

    private static byte[] sorted(final byte[] a) {
        final byte[] copy = a.clone();
        Arrays.sort(copy);
        return copy;
    }

    private static int[] histogram(final byte[] a) {
        final int[] counts = new int[256];

        for (final byte b : a) {
            counts[b & 0xFF]++;
        }

        return counts;
    }

    private static void await(final CountDownLatch latch) {
        try {
            if (!latch.await(20, TimeUnit.SECONDS)) {
                throw new IllegalStateException("latch timed out");
            }
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    // Class Javadoc of ParallelArrayByteStream: takeWhile claims each index once (lock-free) and tests every claimed
    // index, so the result always contains the whole sequential prefix and nothing but matching elements; dropWhile drops
    // the prefix under its lock, so it keeps exactly the sequential elements.
    @Test
    public void testTakeWhileKeepsTheSequentialPrefixAndDropWhileTheSequentialRest() {
        final Random rnd = new Random(20261130);

        for (int round = 0; round < 150; round++) {
            final byte[] a = new byte[2 + rnd.nextInt(60)];
            rnd.nextBytes(a);
            final int maxThreadNum = 2 + rnd.nextInt(6);
            final byte bound = (byte) (rnd.nextInt(256) - 128);
            final BytePredicate predicate = b -> b < bound;

            for (final int source : SOURCES) {
                final int[] prefix = histogram(ByteStream.of(a).takeWhile(predicate).toArray());
                final int[] matching = histogram(ByteStream.of(a).filter(predicate).toArray());
                final int[] taken = histogram(parallel(source, a, maxThreadNum).takeWhile(predicate).toArray());

                for (int i = 0; i < 256; i++) {
                    assertTrue(taken[i] >= prefix[i], "takeWhile lost a prefix element, source " + source + ": " + Arrays.toString(a) + " < " + bound);
                    assertTrue(taken[i] <= matching[i], "takeWhile kept a non-matching element, source " + source + ": " + Arrays.toString(a) + " < " + bound);
                }

                assertArrayEquals(sorted(ByteStream.of(a).dropWhile(predicate).toArray()),
                        sorted(parallel(source, a, maxThreadNum).dropWhile(predicate).toArray()),
                        "dropWhile, source " + source + ": " + Arrays.toString(a) + " < " + bound);
            }
        }
    }

    // onEach Javadoc: on the parallel path the workers apply the action when they take an element, ahead of the consumer.
    @Test
    public void testOnEachRunsAheadOfTheConsumerOnWorkerThreads() {
        for (final int source : SOURCES) {
            final AtomicInteger calls = new AtomicInteger();
            final CountDownLatch manyCalls = new CountDownLatch(10);

            try (ByteStream stream = parallel(source, sequence(100), 4).onEach(b -> {
                calls.incrementAndGet();
                manyCalls.countDown();
            })) {
                final ByteIterator iter = stream.iterator();

                assertTrue(iter.hasNext());
                iter.nextByte();

                // The consumer took one element and takes no more; the workers still apply the action to further elements.
                await(manyCalls);
                assertTrue(calls.get() >= 10, "source " + source);
            }
        }
    }

    // onEach Javadoc: on the sequential path (one thread) the action is applied only to the elements pulled downstream.
    @Test
    public void testOnEachOnTheSequentialPathFollowsTheConsumer() {
        for (final int source : SOURCES) {
            final AtomicInteger calls = new AtomicInteger();

            assertArrayEquals(new byte[] { 3 }, parallel(source, sequence(100), 1).onEach(b -> calls.incrementAndGet()).limit(1).toArray(), "source " + source);
            assertEquals(1, calls.get(), "source " + source);
        }

        final AtomicInteger calls = new AtomicInteger();

        assertArrayEquals(new byte[] { 3 }, ByteStream.of(sequence(1)).parallel(4).onEach(b -> calls.incrementAndGet()).toArray());
        assertEquals(1, calls.get());
    }

    // zipWith Javadoc: the tuples are formed in encounter order, the results are published concurrently. With two workers,
    // the worker zipping the first tuple waits until the other one is zipping the third tuple, i.e. has already published
    // the second result: the first result cannot come first.
    @Test
    public void testZipWithOutputOrderIsNotGuaranteedOnWorkerThreads() {
        final byte[] a = { 1, 2, 3, 4 };
        final byte[] b = { 10, 20, 30, 40 };

        for (final int source : new int[] { ARRAY_SLICED, ITERATOR_BACKED }) {
            for (int overload = 0; overload < 4; overload++) {
                final CountDownLatch thirdTupleStarted = new CountDownLatch(1);
                final ByteStream stream = parallel(source, a, 2);
                final ByteStream zipped;

                if (overload == 0) {
                    zipped = stream.zipWith(ByteStream.of(b), (x, y) -> zipSlowFirst(thirdTupleStarted, x, y));
                } else if (overload == 1) {
                    zipped = stream.zipWith(ByteStream.of(b), (byte) 0, (byte) 0, (x, y) -> zipSlowFirst(thirdTupleStarted, x, y));
                } else if (overload == 2) {
                    zipped = stream.zipWith(ByteStream.of(b), ByteStream.of(new byte[4]), (x, y, z) -> zipSlowFirst(thirdTupleStarted, x, y));
                } else {
                    zipped = stream.zipWith(ByteStream.of(b), ByteStream.of(new byte[4]), (byte) 0, (byte) 0, (byte) 0,
                            (x, y, z) -> zipSlowFirst(thirdTupleStarted, x, y));
                }

                assertTrue(zipped.isParallel());

                final byte[] result = zipped.toArray();
                final String message = "source " + source + ", overload " + overload + ": " + Arrays.toString(result);

                assertArrayEquals(new byte[] { 11, 22, 33, 44 }, sorted(result), message);
                assertFalse(result[0] == 11, message);
            }
        }
    }

    private static byte zipSlowFirst(final CountDownLatch thirdTupleStarted, final byte x, final byte y) {
        if (x == 1) {
            await(thirdTupleStarted);
        } else if (x == 3) {
            thirdTupleStarted.countDown();
        }

        return (byte) (x + y);
    }

    // The padded zipWith overloads of ParallelArrayByteStream now compute their worker count before opening the sources
    // (no more workers than tuples when every input is array-backed, 0 for empty inputs): same results as sequentially.
    @Test
    public void testPaddedZipWithKeepsItsResultsForEveryInputShape() {
        for (int sizeA = 0; sizeA <= 5; sizeA++) {
            for (int sizeB = 0; sizeB <= 5; sizeB++) {
                for (int partnerShape = 0; partnerShape < 3; partnerShape++) {
                    final byte[] a = sequence(sizeA);
                    final byte[] b = sequence(sizeB);
                    final byte[] c = sequence((sizeA + sizeB) / 2);
                    final int shape = partnerShape;
                    final String message = "sizes " + sizeA + "/" + sizeB + ", partner shape " + shape;

                    for (final int source : SOURCES) {
                        assertArrayEquals(sorted(ByteStream.zip(a, b, (byte) 50, (byte) 60, (x, y) -> (byte) (x - y)).toArray()),
                                sorted(parallel(source, a, 3).zipWith(partner(shape, b), (byte) 50, (byte) 60, (x, y) -> (byte) (x - y)).toArray()), message);

                        assertArrayEquals(sorted(ByteStream.zip(a, b, c, (byte) 50, (byte) 60, (byte) 70, (x, y, z) -> (byte) (x - y + 2 * z)).toArray()),
                                sorted(parallel(source, a, 3)
                                        .zipWith(partner(shape, b), partner(2 - shape, c), (byte) 50, (byte) 60, (byte) 70, (x, y, z) -> (byte) (x - y + 2 * z))
                                        .toArray()),
                                message);

                        assertArrayEquals(sorted(ByteStream.zip(a, b, (x, y) -> (byte) (x - y)).toArray()),
                                sorted(parallel(source, a, 3).zipWith(partner(shape, b), (x, y) -> (byte) (x - y)).toArray()), message);

                        assertArrayEquals(sorted(ByteStream.zip(a, b, c, (x, y, z) -> (byte) (x - y + 2 * z)).toArray()),
                                sorted(parallel(source, a, 3).zipWith(partner(shape, b), partner(2 - shape, c), (x, y, z) -> (byte) (x - y + 2 * z)).toArray()),
                                message);
                    }
                }
            }
        }
    }

    private static ByteStream partner(final int shape, final byte[] a) {
        switch (shape) {
            case 0:
                return ByteStream.of(a);
            case 1:
                return ByteStream.of(ByteIterator.of(a));
            default:
                return ByteStream.of(a).parallel(2);
        }
    }

    // A padded zip closes every input with the result, also when the worker count is 0 (all inputs empty and array-backed).
    @Test
    public void testPaddedZipWithOfEmptyArrayInputsClosesEveryInputOnce() {
        final AtomicInteger closedA = new AtomicInteger();
        final AtomicInteger closedB = new AtomicInteger();
        final AtomicInteger closedC = new AtomicInteger();

        assertEquals(0,
                ByteStream.empty()
                        .onClose(closedA::incrementAndGet)
                        .parallel(4)
                        .zipWith(ByteStream.empty().onClose(closedB::incrementAndGet), (byte) 1, (byte) 2, (x, y) -> (byte) (x + y))
                        .count());
        assertEquals(1, closedA.get());
        assertEquals(1, closedB.get());

        closedA.set(0);
        closedB.set(0);

        assertEquals(0,
                ByteStream.empty()
                        .onClose(closedA::incrementAndGet)
                        .parallel(4)
                        .zipWith(ByteStream.empty().onClose(closedB::incrementAndGet), ByteStream.empty().onClose(closedC::incrementAndGet), (byte) 1, (byte) 2,
                                (byte) 3, (x, y, z) -> (byte) (x + y + z))
                        .count());
        assertEquals(1, closedA.get());
        assertEquals(1, closedB.get());
        assertEquals(1, closedC.get());
    }
}
