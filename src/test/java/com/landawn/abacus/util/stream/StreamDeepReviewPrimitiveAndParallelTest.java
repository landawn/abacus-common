package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.DoubleIterator;
import com.landawn.abacus.util.FloatIterator;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.LongIterator;
import com.landawn.abacus.util.Multiset;
import com.landawn.abacus.util.ShortIterator;
import com.landawn.abacus.util.stream.BaseStream.ParallelSettings;
import com.landawn.abacus.util.stream.BaseStream.SplitStrategy;
import com.landawn.abacus.util.u.OptionalInt;

public class StreamDeepReviewPrimitiveAndParallelTest extends TestBase {

    @Test
    public void testPrimitiveRangeOfIndicesZipDefaultsFromJdkConcatRepeatAndOptionalParity() {
        // LongStream.range / rangeClosed boundary skips & steps
        assertArrayEquals(new long[] { 9L }, LongStream.range(0, 10).skip(9).toArray());
        assertArrayEquals(new long[] { 0L, 2L }, LongStream.rangeClosed(0, 2).step(2).toArray());

        // CharStream.range / rangeClosed with an Integer.MIN_VALUE step (regression check: r156 gave the same counts)
        assertArrayEquals(new char[] { 'z' }, CharStream.range('z', 'a', Integer.MIN_VALUE).toArray());
        assertArrayEquals(new char[] { 'z' }, CharStream.rangeClosed('z', 'a', Integer.MIN_VALUE).toArray());
        assertArrayEquals(new char[0], CharStream.range('a', 'z', Integer.MIN_VALUE).toArray());

        // IntStream.ofIndices with a PrimitiveList (IntList) source stops at size() (r156: the index function was asked for
        // indices past the end, so an unguarded function produced an unbounded stream)
        final IntList intList = IntList.of(10, 20, 30, 40);
        assertArrayEquals(new int[] { 0, 1, 2, 3 }, IntStream.ofIndices(intList, (list, i) -> i).limit(10).toArray());
        assertArrayEquals(new int[] { 1, 3 }, IntStream.ofIndices(intList, 1, 2, (list, i) -> i).limit(10).toArray());

        // zip with defaults drops the tuple whose callback failed, as every other zip (deep review 2026-12-04; it used to retry
        // the failed index, also pinned by the owner tests testZipAndMergeArrays_failingCallbackKeepsIteratorState)
        final AtomicBoolean failOnce = new AtomicBoolean(true);
        final IntIterator zip2It = IntStream.zip(new int[] { 1, 2 }, new int[] { 10, 20, 30 }, 0, 0, (a, b) -> {
            if (a == 2 && failOnce.getAndSet(false)) {
                throw new IllegalStateException("transient");
            }
            return a + b;
        }).iterator();
        assertEquals(11, zip2It.nextInt());
        assertThrows(IllegalStateException.class, zip2It::nextInt);
        assertEquals(30, zip2It.nextInt());
        assertFalse(zip2It.hasNext());

        // IntStream.from / LongStream.from / DoubleStream.from pre-materialization skip and parallel preservation
        assertArrayEquals(new int[] { 3, 4 }, IntStream.from(java.util.stream.IntStream.of(1, 2, 3, 4)).skip(2).toArray());
        assertTrue(LongStream.from(java.util.stream.LongStream.of(1L, 2L, 3L).parallel()).isParallel());
        assertArrayEquals(new double[] { 3.0 }, DoubleStream.from(java.util.stream.DoubleStream.of(1.0, 2.0, 3.0)).skip(2).toArray());

        // Deeply nested concat(IntIterator...) (the concatIterators path with the cached hasNext) stays correct
        IntIterator nested = IntIterator.of(1, 2);
        for (int d = 0; d < 300; d++) {
            nested = IntStream.concat(nested, IntIterator.of(d + 3)).iterator();
        }
        assertEquals(302L, IntStream.of(nested).count());

        // repeat(0, n), repeat(-0.0, n) sign preservation, and exhausted repeat.toArray()
        assertArrayEquals(new int[15], IntStream.repeat(0, 15).toArray());
        assertEquals(0, IntStream.repeat(5, 15).skip(15).toArray().length);
        final double[] negZeros = DoubleStream.repeat(-0.0d, 12).toArray();
        assertEquals(12, negZeros.length);
        assertEquals(Double.doubleToRawLongBits(-0.0d), Double.doubleToRawLongBits(negZeros[0]));
        final float[] negFloatZeros = FloatStream.repeat(-0.0f, 12).toArray();
        assertEquals(Float.floatToRawIntBits(-0.0f), Float.floatToRawIntBits(negFloatZeros[0]));
    }

    @Test
    public void testSequentialPrimitiveJdkCloseReentrantToArraySymmetricDiffTopHeapAndSumAverage() {
        // Array & Iterator Int/Long/Double toJdkStream() unconditionally closes stream and runs sequential().onClose
        final AtomicInteger closedCount = new AtomicInteger();
        final IntStream arrInt = IntStream.of(1, 2, 3);
        arrInt.toJdkStream().close();
        assertTrue(arrInt.isClosed());

        final LongStream iterLong = LongStream.of(LongIterator.of(1L, 2L)).parallel(2).sequential();
        iterLong.onClose(closedCount::incrementAndGet);
        iterLong.toJdkStream().close();
        assertTrue(iterLong.isClosed());
        assertEquals(1, closedCount.get());

        final DoubleStream iterDouble = DoubleStream.of(DoubleIterator.of(1.0, 2.0));
        iterDouble.toJdkStream().close();
        assertTrue(iterDouble.isClosed());

        // Re-entrant ArrayIntStream.map(...).toArray() never reads past slice toIndex
        final int[] raw = { 999, 1, 2, 3, 888 };
        final AtomicReference<IntIterator> reentRef = new AtomicReference<>();
        final IntStream mappedSlice = IntStream.of(raw, 1, 4).map(v -> {
            if (v == 1 && reentRef.get() != null && reentRef.get().hasNext()) {
                reentRef.get().nextInt();
            }
            return v * 10;
        });
        reentRef.set(mappedSlice.iterator());
        for (final int v : mappedSlice.toArray()) {
            assertTrue(v != 8880);
        }

        // symmetricDifference with Multiset on ByteStream, CharStream, IntStream
        final Multiset<Character> charMultiset = Multiset.of('a', 'a', 'b', '\u03B1', '\u03B1');
        assertArrayEquals(new char[] { 'c', 'a', '\u03B1' }, CharStream.of('a', 'b', 'c', '\u03B1').symmetricDifference(charMultiset).toArray());

        final Multiset<Integer> intMultiset = Multiset.of(1, 2, 2, 5);
        assertArrayEquals(new int[] { 3, 2, 5 }, IntStream.of(1, 2, 3).symmetricDifference(intMultiset).toArray());

        // Sorted & duplicate-heavy Array*Stream.toSet()
        final int[] dupSorted = new int[5000];
        Arrays.fill(dupSorted, 0, 2500, 1);
        Arrays.fill(dupSorted, 2500, 5000, 2);
        assertEquals(Set.of(1, 2), IntStream.of(dupSorted).sorted().toSet());

        // toSet() of a large slice with few distinct values starts from a HashSet sized for at most 1024 elements (owner
        // decision 2026-11-27: keep the cap; the iteration order of the returned HashSet is not part of the contract)
        final int[] fewDistinct = new int[2000];
        for (int i = 0; i < fewDistinct.length; i++) {
            fewDistinct[i] = i % 2 == 0 ? 2050 : 2;
        }
        assertEquals(Set.of(2, 2050), IntStream.of(fewDistinct).toSet());
        assertEquals(Set.of(2L, 2050L), LongStream.of(java.util.Arrays.stream(fewDistinct).asLongStream().toArray()).toSet());

        // Zero-boxing primitive min-heap in Iterator{Short,Int,Long,Float,Double}Stream.top(n): same elements, and the same
        // (unsorted) order as the PriorityQueue the r156 implementation used
        final int[] topSource = { 10, 99, 3, 97, 50, 98, 1, 97, 100, 2 };
        for (int n = 1; n <= topSource.length + 1; n++) {
            assertArrayEquals(priorityQueueTop(topSource, n), IntStream.of(IntIterator.of(topSource)).top(n).toArray(), "n=" + n);
        }
        assertArrayEquals(new short[] { 8, 9 }, ShortStream.of(ShortIterator.of((short) 5, (short) 9, (short) 1, (short) 8)).top(2).sorted().toArray());
        assertArrayEquals(new int[] { 97, 98, 99 }, IntStream.of(IntIterator.of(10, 99, 3, 97, 50, 98, 1)).top(3).sorted().toArray());
        assertArrayEquals(new long[] { 80L, 90L }, LongStream.of(LongIterator.of(20L, 90L, 10L, 80L)).top(2).sorted().toArray());

        // Float & Double top(n) preserve -0.0 < +0.0 < value < NaN total ordering
        final float[] topFloats = FloatStream.of(FloatIterator.of(-0.0f, Float.NaN, -1.0f, +0.0f)).top(3).sorted().toArray();
        assertEquals(Float.floatToRawIntBits(-0.0f), Float.floatToRawIntBits(topFloats[0]));
        assertEquals(Float.floatToRawIntBits(+0.0f), Float.floatToRawIntBits(topFloats[1]));
        assertTrue(Float.isNaN(topFloats[2]));

        final double[] topDoubles = DoubleStream.of(DoubleIterator.of(-0.0d, Double.NaN, -1.0d, +0.0d)).top(3).sorted().toArray();
        assertEquals(Double.doubleToRawLongBits(-0.0d), Double.doubleToRawLongBits(topDoubles[0]));
        assertEquals(Double.doubleToRawLongBits(+0.0d), Double.doubleToRawLongBits(topDoubles[1]));
        assertTrue(Double.isNaN(topDoubles[2]));

        // ArrayFloatStream & ArrayDoubleStream sum() / average() precision & special values
        assertEquals(3.0, DoubleStream.of(1.0, 1e100, 2.0, -1e100).sum(), 0.0);

        // Array-backed and iterator-backed DoubleStreams give bit-identical sums, also past the 2^960 exact-total threshold
        // (review 2026-11-27: the array path briefly used a different algorithm and returned 1.0E-20 here)
        final double[] pastThreshold = { 1e16, 1.0, 1e-20, 0x1p960, -0x1p960, -1e16, -1.0 };
        assertEquals(Double.doubleToRawLongBits(DoubleStream.of(DoubleIterator.of(pastThreshold)).sum()),
                Double.doubleToRawLongBits(DoubleStream.of(pastThreshold).sum()));
        assertEquals(DoubleStream.of(DoubleIterator.of(pastThreshold)).average(), DoubleStream.of(pastThreshold).average());
        assertTrue(Double.isNaN(FloatStream.of(1.0f, Float.NaN).sum()));
        assertEquals(2.0, FloatStream.of(1.0f, 3.0f).average().orElseThrow(), 1e-9);
    }

    @Test
    public void testParallelTakeWhileDoesNotSwallowExceptionsAndPartnerStreamCleanup() {
        final RuntimeException boom = new RuntimeException("takeWhile predicate failed");

        // The failure of the first element is not masked by sibling workers' later matches, with a short-circuiting terminal
        // (first()) - the case where a published sibling match could hide it - on both parallel object streams
        // (ParallelIteratorStream for an iterator source, ParallelArrayStream in both split modes) and their Int variants.
        // The siblings' predicate returns true only after the failure (regression check; r156 also threw here).
        final java.util.function.IntPredicate failFirstSlowRest = x -> {
            if (x == 1) {
                throw boom;
            }

            try {
                Thread.sleep(50);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
            }

            return true;
        };
        final List<Integer> boxed = Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8);
        final int[] ints = { 1, 2, 3, 4, 5, 6, 7, 8 };

        for (int rep = 0; rep < 3; rep++) {
            assertSame(boom, assertThrows(RuntimeException.class, () -> Stream.of(boxed.iterator()).parallel(4).takeWhile(failFirstSlowRest::test).first()));
            assertSame(boom,
                    assertThrows(RuntimeException.class, () -> IntStream.of(IntIterator.of(ints)).parallel(4).takeWhile(failFirstSlowRest::test).first()));

            for (final SplitStrategy strategy : SplitStrategy.values()) {
                final ParallelSettings ps = ParallelSettings.builder().maxThreadNum(4).splitStrategy(strategy).build();
                assertSame(boom, assertThrows(RuntimeException.class,
                        () -> Stream.of(boxed.toArray(new Integer[0])).parallel(ps).takeWhile(failFirstSlowRest::test).first()));
                assertSame(boom, assertThrows(RuntimeException.class, () -> IntStream.of(ints).parallel(ps).takeWhile(failFirstSlowRest::test).first()));
            }
        }

        // An invalid argument of zipWith / mergeWith closes only the receiver and leaves the partner usable (as in r156 and
        // the join validation rule), for parallel and sequential receivers alike
        for (final boolean parallel : new boolean[] { true, false }) {
            final AtomicBoolean leftClosed = new AtomicBoolean();
            final AtomicBoolean rightClosed = new AtomicBoolean();
            final IntStream left = (parallel ? IntStream.of(1, 2).parallel(2) : IntStream.of(1, 2)).onClose(() -> leftClosed.set(true));
            final IntStream right = IntStream.of(3, 4).onClose(() -> rightClosed.set(true));
            assertThrows(IllegalArgumentException.class, () -> left.zipWith(right, null));
            assertTrue(leftClosed.get());
            assertFalse(rightClosed.get());

            final IntStream other = IntStream.of(5);
            assertThrows(IllegalArgumentException.class, () -> (parallel ? IntStream.of(1, 2).parallel(2) : IntStream.of(1, 2)).zipWith(right, other, null));
            assertThrows(IllegalArgumentException.class, () -> (parallel ? IntStream.of(1, 2).parallel(2) : IntStream.of(1, 2)).mergeWith(right, null));
            assertArrayEquals(new int[] { 3, 4 }, right.toArray());
            assertTrue(rightClosed.get());
            assertArrayEquals(new int[] { 5 }, other.toArray());
        }
    }

    @Test
    public void testParallelLazyMapFirstOrElseDropWhileOutsideSourceLockAndFindReduce() throws Exception {
        // An inline Runnable::run executor handles a multi-stage primitive pipeline without blocking. (Parallel terminal
        // operations submit all maxThreadNum workers to the executor, as in r156: a caller-supplied pool must be sized for the
        // whole pipeline - see the pool-sizing note of BaseStream.parallel(int, Executor).)
        assertArrayEquals(new int[] { 4, 6, 8 },
                IntStream.of(IntIterator.of(1, 2, 3, 4)).parallel(2, Runnable::run).map(x -> x * 2).filter(x -> x > 2).sorted().toArray());

        final ExecutorService singleThreadPool = Executors.newFixedThreadPool(1);
        try {
            // Single-stage lazy mapFirstOrElse completes on even a 1-thread fixed pool (used to deadlock when implemented as 2-stage map + prepend).
            final List<String> firstOrElse = new ArrayList<>(
                    Stream.of(Arrays.asList(10, 20, 30).iterator()).parallel(2, singleThreadPool).mapFirstOrElse(x -> "first:" + x, x -> "rest:" + x).toList());
            Collections.sort(firstOrElse);
            assertEquals(Arrays.asList("first:10", "rest:20", "rest:30"), firstOrElse);
        } finally {
            singleThreadPool.shutdownNow();
        }

        // ParallelIteratorIntStream.dropWhile must NOT hold synchronized(source) while evaluating user predicate. The source is an
        // IntIteratorEx, which IntStream.of(..) uses as it is, so the monitor checked below is the one the workers use (r156 held it).
        final IntIteratorEx rawIter = new IntIteratorEx() {
            private int i = 0;

            @Override
            public boolean hasNext() {
                return i < 6;
            }

            @Override
            public int nextInt() {
                return ++i;
            }
        };
        final CountDownLatch inPredicate = new CountDownLatch(1);
        final CountDownLatch lockAcquiredExternally = new CountDownLatch(1);
        final ExecutorService verifier = Executors.newSingleThreadExecutor();
        try {
            final Future<?> lockCheck = verifier.submit(() -> {
                if (inPredicate.await(5, TimeUnit.SECONDS)) {
                    // Must acquire synchronized(rawIter) immediately while predicate is paused!
                    synchronized (rawIter) {
                        lockAcquiredExternally.countDown();
                    }
                }
                return null;
            });

            final int[] kept = IntStream.of(rawIter).parallel(2).dropWhile(x -> {
                if (x == 1) {
                    inPredicate.countDown();
                    try {
                        assertTrue(lockAcquiredExternally.await(5, TimeUnit.SECONDS));
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                return x <= 2;
            }).sorted().toArray();
            lockCheck.get(5, TimeUnit.SECONDS);
            assertArrayEquals(new int[] { 3, 4, 5, 6 }, kept);
        } finally {
            verifier.shutdownNow();
        }

        // ParallelIteratorStream.slidingMap mid-window source exception propagates cleanly without corruption
        final RuntimeException iterBoom = new RuntimeException("mid-window boom");
        final RuntimeException caughtSliding = assertThrows(RuntimeException.class, () -> Stream.of(new Iterator<Integer>() {
            private int n = 0;

            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public Integer next() {
                if (++n == 3) {
                    throw iterBoom;
                }
                return n;
            }
        }).parallel(3).slidingMap((a, b) -> a + ":" + b).toList());
        assertSame(iterBoom, caughtSliding);

        // ParallelArrayIntStream (array source) & ParallelIteratorIntStream (rangeClosed) allocation-free reduce / findFirst /
        // findLast / findAny
        final int[] oneToTen = { 1, 2, 3, 4, 5, 6, 7, 8, 9, 10 };
        for (final SplitStrategy strategy : SplitStrategy.values()) {
            final ParallelSettings ps = ParallelSettings.builder().maxThreadNum(3).splitStrategy(strategy).build();

            for (final boolean arraySource : new boolean[] { true, false }) {
                final java.util.function.Supplier<IntStream> src = () -> (arraySource ? IntStream.of(oneToTen) : IntStream.rangeClosed(1, 10)).parallel(ps);
                assertEquals(55, src.get().reduce(0, Integer::sum));
                assertEquals(OptionalInt.of(55), src.get().reduce(Integer::sum));
                assertEquals(OptionalInt.of(4), src.get().findFirst(x -> x >= 4));
                assertEquals(OptionalInt.of(8), src.get().findLast(x -> x <= 8));
                assertTrue(src.get().findAny(x -> x == 7).isPresent());
            }
        }
    }

    // A parallel array stream that runs sequentially (here: a single element) maps each array directly again, as in r156, so
    // an iterator obtained before close() stops after close() instead of finishing the current mapped array (review 2026-11-27).
    @Test
    public void testParallelArrayFlatMapArraySequentialPathStopsAfterClose() {
        final IntStream s = IntStream.of(new int[] { 1 }).parallel(2).flatMapArray(x -> new int[] { x, x + 1, x + 2 });
        final IntIterator it = s.iterator();
        assertEquals(1, it.nextInt());
        s.close();
        assertFalse(it.hasNext());

        assertArrayEquals(new int[] { 1, 2, 3 }, IntStream.of(new int[] { 1 }).parallel(2).flatMapArray(x -> new int[] { x, x + 1, x + 2 }).toArray());
        assertArrayEquals(new long[] { 7L, 7L }, LongStream.of(new long[] { 7L }).parallel(2).flatMapArray(x -> new long[] { x, x }).toArray());
    }

    private static int[] priorityQueueTop(final int[] values, final int n) {
        final java.util.PriorityQueue<Integer> heap = new java.util.PriorityQueue<>(n);

        for (final int v : values) {
            if (heap.size() < n) {
                heap.offer(v);
            } else if (v > heap.peek()) {
                heap.poll();
                heap.offer(v);
            }
        }

        final Object[] a = heap.toArray();
        final int[] result = new int[a.length];

        for (int i = 0; i < a.length; i++) {
            result[i] = (Integer) a[i];
        }

        return result;
    }
}
