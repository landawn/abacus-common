package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Array;
import com.landawn.abacus.util.IntIterator;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.MergeResult;
import com.landawn.abacus.util.N;

/**
 * Deep review 2026-11-27, group G20 (IntStream.java): the static factories and default methods of {@link IntStream}.
 */
public class DeepReview20261127G20Test extends TestBase {

    // ---- G20-1: repeat(..).toArray() over the array limit uses the same message as its toIntList() ----

    @Test
    public void repeatToArrayOverArrayLimitUsesTheMaxArraySizeMessageOfToIntList() {
        final IllegalStateException toArray = assertThrows(IllegalStateException.class, () -> IntStream.repeat(1, Integer.MAX_VALUE).toArray());
        final IllegalStateException toIntList = assertThrows(IllegalStateException.class, () -> IntStream.repeat(1, Integer.MAX_VALUE).toIntList());

        assertEquals("Cannot create array larger than MAX_ARRAY_SIZE: 2147483647", toArray.getMessage());
        assertEquals(toIntList.getMessage(), toArray.getMessage());
        // the range iterators use the same message
        assertEquals(toArray.getMessage(), assertThrows(IllegalStateException.class, () -> IntStream.range(0, Integer.MAX_VALUE).toArray()).getMessage());
    }

    // ---- documented size behaviour of range/rangeClosed/repeat (Javadoc added by G20) ----

    @Test
    public void rangeBeyondIntMaxCountsExactlyAndRefusesArraysUpFront() {
        assertEquals(4294967295L, IntStream.range(Integer.MIN_VALUE, Integer.MAX_VALUE).count());
        assertEquals(4294967296L, IntStream.rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).count());
        assertEquals(Integer.MAX_VALUE, IntStream.rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).skip(4294967295L).first().getAsInt());
        assertEquals(3L, IntStream.range(Integer.MIN_VALUE, Integer.MAX_VALUE).limit(3).count());
        assertEquals(1L << 33, IntStream.repeat(5, 1L << 33).count());

        assertThrows(IllegalStateException.class, () -> IntStream.rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).toIntList());
        assertThrows(IllegalStateException.class, () -> IntStream.range(Integer.MIN_VALUE, Integer.MAX_VALUE, 1).toArray());
        assertThrows(IllegalStateException.class, () -> IntStream.rangeClosed(Integer.MAX_VALUE, Integer.MIN_VALUE, -1).toIntList());
        assertThrows(IllegalStateException.class, () -> IntStream.repeat(5, 1L << 33).toArray());
        // within the limit after skipping, the remainder is materialized
        assertArrayEquals(new int[] { Integer.MAX_VALUE - 1, Integer.MAX_VALUE },
                IntStream.rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE).skip(4294967294L).toArray());
    }

    @Test
    public void extremeStepRangesHaveTheRightElements() {
        assertArrayEquals(new int[] { Integer.MIN_VALUE, -1, Integer.MAX_VALUE - 1 },
                IntStream.range(Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE).toArray());
        assertArrayEquals(new int[] { Integer.MIN_VALUE, -1, Integer.MAX_VALUE - 1 },
                IntStream.rangeClosed(Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE).toArray());
        assertArrayEquals(new int[] { Integer.MAX_VALUE, -1 }, IntStream.range(Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE).toArray());
        assertArrayEquals(new int[] { Integer.MAX_VALUE, -1 }, IntStream.rangeClosed(Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE).toArray());
        assertArrayEquals(new int[] { Integer.MAX_VALUE - 1 }, IntStream.range(Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE).skip(2).toArray());
        assertArrayEquals(new int[] { 6, 3, 0 }, IntStream.rangeClosed(12, 0, -3).skip(2).toArray());
        assertArrayEquals(new int[] { 4, 2, 0 }, IntStream.ofIndices(5, -2).toArray());
        assertArrayEquals(new int[] {}, IntStream.ofIndices(0, -2).toArray());
    }

    // ---- null handling documented by G20 ----

    @Test
    public void nullArraysRowsAndSourcesAreTreatedAsEmpty() {
        assertArrayEquals(new int[] {}, IntStream.of((int[]) null).toArray());
        assertArrayEquals(new int[] { 1, 2, 3 }, IntStream.concat(new int[] { 1 }, null, new int[0], new int[] { 2, 3 }).toArray());
        assertArrayEquals(new int[] { 1, 2, 3 }, IntStream.concat(Arrays.asList(new int[] { 1 }, null, new int[] { 2, 3 })).toArray());
        assertArrayEquals(new int[] { 1, 2 }, IntStream.concat(IntIterator.of(1), null, IntIterator.of(2)).toArray());
        assertArrayEquals(new int[] { 1, 2 }, IntStream.concat(IntStream.of(1), null, IntStream.of(2)).toArray());
        assertArrayEquals(new int[] { 1, 2 }, IntStream.concatIterators(Arrays.asList(null, IntIterator.of(1), null, IntIterator.of(2))).toArray());

        final int[][] withNull = { { 1 }, null, { 2, 3 } };
        assertArrayEquals(new int[] { 1, 2, 3 }, IntStream.flatten(withNull).toArray());
        assertArrayEquals(new int[] { 1, 2, 3 }, IntStream.flatten(withNull, true).toArray());
        // a null row is padded entirely
        assertArrayEquals(new int[] { 1, 9, 9, 9, 2, 3 }, IntStream.flatten(withNull, 9, false).toArray());
        assertArrayEquals(new int[] { 1, 9, 2, 9, 9, 3 }, IntStream.flatten(withNull, 9, true).toArray());
        assertArrayEquals(new int[] { 1, 2 }, IntStream.flatten(new int[][][] { { { 1 }, null }, null, { null, { 2 } } }).toArray());

        assertArrayEquals(new int[] {}, IntStream.zip((int[]) null, new int[] { 1 }, Integer::sum).toArray());
        assertArrayEquals(new int[] {}, IntStream.zip(new int[] { 1 }, new int[] { 2 }, (int[]) null, (x, y, z) -> x + y + z).toArray());
        assertArrayEquals(new int[] { 11, 12 }, IntStream.zip((int[]) null, new int[] { 1, 2 }, 10, 0, Integer::sum).toArray());
        assertArrayEquals(new int[] { 111 }, IntStream.zip((int[]) null, new int[] { 1 }, (int[]) null, 10, 0, 100, (x, y, z) -> x + y + z).toArray());
        assertArrayEquals(new int[] { 1, 2 }, IntStream.merge((int[]) null, new int[] { 1, 2 }, (x, y) -> MergeResult.TAKE_FIRST).toArray());
        assertArrayEquals(new int[] { 1, 2, 3 },
                IntStream.merge(new int[] { 1, 3 }, new int[] { 2 }, (int[]) null, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
                        .toArray());

        final AtomicInteger calls = new AtomicInteger();
        assertArrayEquals(new int[] {}, IntStream.ofIndices((int[]) null, (x, from) -> {
            calls.incrementAndGet();
            return 0;
        }).toArray());
        assertArrayEquals(new int[] {}, IntStream.ofIndices((String) null, 0, -1, (x, from) -> {
            calls.incrementAndGet();
            return 0;
        }).toArray());
        assertEquals(0, calls.get());
    }

    // ---- transformViaJdkStream: the JDK pipeline is traversed sequentially (Javadoc added by G20) ----

    @Test
    public void transformViaJdkStreamOfParallelStreamTraversesTheJdkPipelineOneElementAtATime() {
        final AtomicInteger inJdkStage = new AtomicInteger();
        final AtomicInteger maxInJdkStage = new AtomicInteger();
        final Set<String> jdkThreads = ConcurrentHashMap.newKeySet();

        final int[] result = IntStream.range(0, 2000).parallel(4).transformViaJdkStream(s -> {
            assertTrue(s.isParallel()); // the function receives a JDK stream in this stream's mode
            return s.map(i -> {
                final int now = inJdkStage.incrementAndGet();
                maxInJdkStage.accumulateAndGet(now, Math::max);
                jdkThreads.add(Thread.currentThread().getName());
                inJdkStage.decrementAndGet();
                return i;
            });
        }).map(x -> x + 1).toArray();

        Arrays.sort(result);
        assertArrayEquals(Array.range(1, 2001), result);
        assertEquals(1, maxInJdkStage.get()); // never two elements in the JDK stage at once
        assertTrue(jdkThreads.stream().noneMatch(t -> t.startsWith("ForkJoinPool.commonPool")), jdkThreads::toString);
    }

    @Test
    public void transformViaJdkStreamResults() {
        assertArrayEquals(new int[] { 2, 4 }, IntStream.of(1, 2, 3, 4, 5).transformViaJdkStream(s -> s.filter(i -> i % 2 == 0)).toArray());
        assertArrayEquals(new int[] { 2, 4, 6 }, IntStream.of(1, 2, 3, 4, 5).transformViaJdkStream(s -> s.map(i -> i * 2), true).limit(3).toArray());
        // deep review 2026-11-30 (round 12, D3): a null result is a NullPointerException (it used to be an empty stream)
        assertThrows(NullPointerException.class, () -> IntStream.of(1, 2, 3).transformViaJdkStream(s -> null));
        assertThrows(NullPointerException.class, () -> IntStream.of(1, 2, 3).transformViaJdkStream(s -> null, true).toArray());
    }

    // ---- factory edge cases verified during the review (all pass on the base too) ----

    @Test
    public void fromJdkStreamSkipCountToListAndClose() {
        assertArrayEquals(new int[] { 3, 4, 5 }, IntStream.from(java.util.stream.IntStream.of(1, 2, 3, 4, 5)).skip(2).toArray());
        assertEquals(3, IntStream.from(java.util.stream.IntStream.of(1, 2, 3, 4, 5)).skip(2).count());
        assertEquals(IntList.of(3, 4, 5), IntStream.from(java.util.stream.IntStream.of(1, 2, 3, 4, 5)).skip(2).toIntList());

        final IntIterator iter = IntStream.from(java.util.stream.IntStream.of(1, 2, 3, 4)).iterator();
        assertEquals(1, iter.nextInt());
        assertArrayEquals(new int[] { 2, 3, 4 }, iter.toArray());
        assertFalse(iter.hasNext());

        final AtomicInteger closed = new AtomicInteger();
        IntStream.from(java.util.stream.IntStream.of(1, 2).onClose(closed::incrementAndGet)).toArray();
        assertEquals(1, closed.get());

        final IntStream parallel = IntStream.from(java.util.stream.IntStream.range(0, 100).parallel());
        assertTrue(parallel.isParallel());
        final int[] r = parallel.toArray();
        Arrays.sort(r);
        assertArrayEquals(Array.range(0, 100), r);
    }

    @Test
    public void ofIntBufferDirectAndReadOnlyBuffers() {
        final IntBuffer direct = ByteBuffer.allocateDirect(40).asIntBuffer();

        for (int i = 0; i < 10; i++) {
            direct.put(i, i * 10);
        }

        direct.position(1).limit(5);
        final IntStream s = IntStream.of(direct);
        direct.limit(2); // the window was fixed when the stream was created
        assertArrayEquals(new int[] { 10, 20, 30, 40 }, s.toArray());
        direct.limit(5);
        assertArrayEquals(new int[] { 30, 40 }, IntStream.of(direct).skip(2).toArray());
        assertEquals(2, IntStream.of(direct).skip(2).count());
        assertEquals(IntList.of(20, 30, 40), IntStream.of(direct).skip(1).toIntList());

        final IntBuffer readOnly = IntBuffer.wrap(new int[] { 1, 2, 3, 4 }).asReadOnlyBuffer();
        readOnly.position(1);
        assertArrayEquals(new int[] { 2, 3, 4 }, IntStream.of(readOnly).toArray());
        assertEquals(0, IntStream.of(ByteBuffer.allocateDirect(0).asIntBuffer()).count());
        assertArrayEquals(new int[] {}, IntStream.of(IntBuffer.allocate(0)).toArray());
    }

    @Test
    public void ofCodePointsSkipCountAndPartialToArray() {
        final String s = "a😀b\uD83Dc"; // a, U+1F600 (surrogate pair), b, lone high surrogate, c

        assertArrayEquals(s.codePoints().toArray(), IntStream.ofCodePoints(s).toArray());
        assertArrayEquals(s.codePoints().skip(1).toArray(), IntStream.ofCodePoints(s).skip(1).toArray());
        assertArrayEquals(s.codePoints().skip(2).toArray(), IntStream.ofCodePoints(s).skip(2).toArray());
        assertEquals(s.codePoints().skip(1).count(), IntStream.ofCodePoints(s).skip(1).count());
        assertEquals(0, IntStream.ofCodePoints(s).skip(100).count());

        final IntIterator iter = IntStream.ofCodePoints(s).iterator();
        assertEquals('a', iter.nextInt());
        assertArrayEquals(s.codePoints().skip(1).toArray(), iter.toArray());
        assertEquals(8, IntStream.ofCodePoints("programming").distinct().count());
    }

    @Test
    public void splitByChunkCountSkipAndCountDoNotCallTheMapperForSkippedChunks() {
        final List<Integer> calls = new ArrayList<>();
        final IntStream larger = IntStream.splitByChunkCount(10, 4, false, (f, t) -> {
            calls.add(f);
            return f * 100 + t;
        });
        assertArrayEquals(new int[] { 608, 810 }, larger.skip(2).toArray());
        assertEquals(List.of(6, 8), calls);

        assertArrayEquals(new int[] { 3, 306, 608, 810 }, IntStream.splitByChunkCount(10, 4, false, (f, t) -> f * 100 + t).toArray());
        assertArrayEquals(new int[] { 2, 204, 407, 710 }, IntStream.splitByChunkCount(10, 4, true, (f, t) -> f * 100 + t).toArray());
        assertArrayEquals(new int[] { 710 }, IntStream.splitByChunkCount(10, 4, true, (f, t) -> f * 100 + t).skip(3).toArray());
        assertArrayEquals(new int[] { 1, 1, 1 }, IntStream.splitByChunkCount(3, 5, (f, t) -> t - f).toArray());
        assertEquals(4, IntStream.splitByChunkCount(10, 4, true, (f, t) -> f * 100 + t).count());
    }

    @Test
    public void flattenVerticallyJaggedAndAlignedSkipAndPartialToArray() {
        final int[][] a = { { 1, 2, 3 }, { 4 }, { 5, 6 } };
        assertArrayEquals(new int[] { 1, 4, 5, 2, 6, 3 }, IntStream.flatten(a, true).toArray());
        assertArrayEquals(new int[] { 5, 2, 6, 3 }, IntStream.flatten(a, true).skip(2).toArray());

        // one long row among many short or null rows takes the jagged walk
        final int[][] jagged = new int[10][];
        jagged[0] = Array.range(0, 10);

        for (int i = 1; i < 10; i++) {
            jagged[i] = i % 3 == 0 ? null : new int[] { 100 + i };
        }

        final IntList expected = new IntList();

        for (int col = 0; col < 10; col++) {
            for (final int[] row : jagged) {
                if (row != null && col < row.length) {
                    expected.add(row[col]);
                }
            }
        }

        assertEquals(expected, IntStream.flatten(jagged, true).toIntList());
        assertEquals(expected.copy(3, expected.size()), IntStream.flatten(jagged, true).skip(3).toIntList());

        final int[][] m = { { 1, 2, 3 }, { 4, 5 }, { 6 } };
        assertArrayEquals(new int[] { 5, 0, 3, 0, 0 }, IntStream.flatten(m, 0, true).skip(4).toArray());

        final int[][] h = { { 1, 2 }, { 3 }, { 4, 5, 6 } };
        assertArrayEquals(new int[] { 0, 0, 4, 5, 6 }, IntStream.flatten(h, 0, false).skip(4).toArray());

        final IntIterator iter = IntStream.flatten(h, 7, false).iterator();
        iter.nextInt();
        iter.nextInt();
        iter.nextInt();
        assertArrayEquals(new int[] { 3, 7, 7, 4, 5, 6 }, iter.toArray());
    }

    @Test
    public void concatSkipCountAndPartialToList() {
        assertArrayEquals(new int[] { 3 }, IntStream.concat(new int[] { 1 }, null, new int[0], new int[] { 2, 3 }).skip(2).toArray());
        assertEquals(1, IntStream.concat(new int[] { 1 }, null, new int[0], new int[] { 2, 3 }).skip(2).count());

        final List<int[]> chunks = new ArrayList<>();
        chunks.add(Array.range(0, 20));
        chunks.add(null);
        chunks.add(Array.range(20, 40));

        final IntIterator iter = IntStream.concat(chunks).iterator();
        iter.nextInt();
        iter.nextInt();
        assertEquals(IntList.range(2, 40), iter.toList());
        assertEquals(37, IntStream.concat(chunks).skip(3).count());
        assertArrayEquals(Array.range(3, 40), IntStream.concat(chunks).skip(3).toArray());

        final AtomicInteger closed = new AtomicInteger();
        final List<IntStream> streams = new ArrayList<>();
        streams.add(IntStream.of(1, 2).onClose(closed::incrementAndGet));
        streams.add(null);
        streams.add(IntStream.of(3).onClose(closed::incrementAndGet));
        assertArrayEquals(new int[] { 1, 2, 3 }, IntStream.concat(streams).toArray());
        assertEquals(2, closed.get());
    }

    @Test
    public void iterateWithPredicateRetriesAFailedPredicateWithoutReapplyingTheFunction() {
        final int[] fCalls = { 0 };
        final int[] predicateCalls = { 0 };
        final IntIterator iter = IntStream.iterate(1, i -> {
            if (++predicateCalls[0] == 3) {
                throw new IllegalStateException("boom");
            }

            return i < 20;
        }, i -> {
            fCalls[0]++;
            return i * 2;
        }).iterator();

        assertEquals(1, iter.nextInt());
        assertEquals(2, iter.nextInt());
        assertThrows(IllegalStateException.class, iter::hasNext);
        assertEquals(2, fCalls[0]);
        assertEquals(4, iter.nextInt()); // the predicate is retried on the pending value 4
        assertEquals(2, fCalls[0]);
        assertArrayEquals(new int[] { 8, 16 }, iter.toArray());
    }

    @Test
    public void zipAndMergeFactories() {
        assertArrayEquals(new int[] { 5, 7, 13 }, IntStream.zip(IntIterator.of(1, 2, 3), IntIterator.of(4, 5), 0, 10, Integer::sum).toArray());

        final IntIterator zipped = IntStream.zip(new int[] { 1 }, new int[] { 2 }, Integer::sum).iterator();
        assertEquals(3, zipped.nextInt());
        assertThrows(NoSuchElementException.class, zipped::nextInt);

        final List<IntStream> streams = new ArrayList<>();

        for (int i = 0; i < 5; i++) {
            streams.add(IntStream.of(i, i + 5, i + 10));
        }

        assertArrayEquals(Array.range(0, 15), IntStream.merge(streams, (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND).toArray());
        assertArrayEquals(new int[] { 1, 2, 3, 4, 5, 6, 7, 8, 9 },
                IntStream
                        .merge(new int[] { 1, 4, 7 }, new int[] { 2, 5, 8 }, new int[] { 3, 6, 9 },
                                (x, y) -> x <= y ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND)
                        .toArray());
    }

    @Test
    public void ofIndicesStepsFromTheFoundIndexAndStopsAtTheSourceSize() {
        final int[] source = { 1, 2, 3, 1, 5, 1 };
        assertArrayEquals(new int[] { 0, 3, 5 }, IntStream.ofIndices(source, (x, from) -> N.indexOf(x, 1, from)).toArray());
        assertArrayEquals(new int[] { 0, 3, 5 }, IntStream.ofIndices(source, 0, 2, (x, from) -> N.indexOf(x, 1, from)).toArray());
        assertArrayEquals(new int[] { 5, 3, 0 }, IntStream.ofIndices(source, 5, -1, (x, from) -> N.lastIndexOf(x, 1, from)).toArray());

        final IntList list = IntList.of(1, 1, 1);
        final List<Integer> calls = new ArrayList<>();
        assertArrayEquals(new int[] { 0, 1, 2 }, IntStream.ofIndices(list, (x, from) -> {
            calls.add(from);
            return from < x.size() ? from : -1;
        }).toArray());
        assertEquals(List.of(0, 1, 2), calls);
    }
}
