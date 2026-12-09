package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collector;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.MergeResult;

/**
 * Tests for the owner decisions applied after the deep review 2026-11-30 of com.landawn.abacus.util.stream (round 2):
 * array keys of the merging distinct operations, the thread cap of parallelMerge/parallelConcat, the pause of the
 * terminal persist, the raw rethrow of the parallel collect, the early stop of ByteStream.distinct and the chunk size
 * of the array-backed parallel terminal operations.
 */
public class DeepReview20261130DecisionsTest extends TestBase {

    @SuppressWarnings("unchecked")
    private static <E extends Throwable> void sneakyThrow(final Throwable e) throws E {
        throw (E) e;
    }

    // ----------------------------------------------------------------------------------------------------------------
    // The merging distinct operations group arrays by reference.

    @Test
    public void testDistinctMergeComparesArrayElementsByIdentity() {
        final int[] a1 = { 1, 2 };
        final int[] a2 = { 1, 2 };
        final int[] b = { 3 };

        final List<int[]> result = Stream.of(a1, b, a2, a1).distinct((x, y) -> x).toList();

        assertEquals(3, result.size());
        assertSame(a1, result.get(0));
        assertSame(b, result.get(1));
        assertSame(a2, result.get(2));

        // Only the repeated reference invokes the merger. A null result removes that group.
        assertEquals(2, Stream.of(a1, b, a2, a1).distinct((x, y) -> null).count());
        assertEquals(2, Stream.of(new int[][] { { 1 }, { 2 } }, new int[][] { { 1 }, { 2 } }).distinct((x, y) -> y).count());
        assertEquals(Stream.of(a1, b, a2).distinct().count(), Stream.of(a1, b, a2).distinct((x, y) -> x).count());
    }

    @Test
    public void testDistinctByMergeComparesArrayKeysByIdentity() {
        final List<String> merged = Stream.of("a1", "b1", "a2", "a3").distinctBy(s -> new char[] { s.charAt(0) }, (x, y) -> x + y).toList();

        assertEquals(Arrays.asList("a1", "b1", "a2", "a3"), merged);

        final List<String> byObjectArray = Stream.of("a1", "b1", "a2").distinctBy(s -> new Object[] { s.substring(0, 1), 7 }, (x, y) -> y).toList();

        assertEquals(Arrays.asList("a1", "b1", "a2"), byObjectArray);
    }

    @Test
    public void testDistinctByMergeKeepsOrdinaryAndNullKeys() {
        assertEquals(Arrays.asList("a1a2", "b1"), Stream.of("a1", "b1", "a2").distinctBy(s -> s.charAt(0), (x, y) -> x + y).toList());
        assertEquals(Arrays.asList("xz", "y"), Stream.of("x", "y", "z").distinctBy(s -> "y".equals(s) ? "k" : null, (x, y) -> x + y).toList());
        assertEquals(Arrays.asList(1, null), Stream.of(null, 1, null, null).distinct((x, y) -> x).toList());
    }

    @Test
    public void testNullKeysInSequentialAndParallelDistinctOperations() {
        final String[] values = { null, "x", null };
        final Function<String, String> nullableKey = s -> "x".equals(s) ? "x" : null;
        assertEquals(Arrays.asList(null, "x"), Stream.of(values).distinctBy(nullableKey).toList());
        assertEquals(2, Stream.of(values).parallel(2).distinct().count());
        assertEquals(2, Stream.of(Arrays.asList(values).iterator()).parallel(2).distinct().count());
        assertEquals(1, Stream.of("x", "y").parallel(2).distinctBy(s -> null, (x, y) -> x).count());
        assertEquals(2, Stream.of(values).parallel(2).distinctBy(s -> s == null ? "" : s).count());

        final List<String> byArrayKey = Stream.of(values).parallel(2).distinctBy(nullableKey).toList();
        assertEquals(2, byArrayKey.size());
        assertTrue(byArrayKey.contains(null));
        assertTrue(byArrayKey.contains("x"));
        assertEquals(2, Stream.of(Arrays.asList(values).iterator()).parallel(2).distinctBy(nullableKey).count());
    }

    @Test
    public void testNullKeysInEntryStreamDistinctOperations() {
        assertEquals(2, EntryStream.of((String) null, 1, "x", 2, null, 3).distinctBy(Map.Entry::getKey).count());
        assertEquals(2, EntryStream.of((String) null, 1, "x", 2, null, 3).parallel(2).distinctByKey().count());
        assertEquals(2, EntryStream.of("x", (Integer) null, "y", 2, "z", null).parallel(2).distinctByValue().count());
        assertEquals(2, EntryStream.of((String) null, 1, "x", 2, null, 3).parallel(2).distinctBy(Map.Entry::getKey, (x, y) -> x).count());

        final List<Map.Entry<String, Integer>> entries = Arrays.asList(null, Map.entry("x", 1), null);
        assertEquals(2, EntryStream.of(entries).parallel(2).distinct().count());
        final List<String> keys = EntryStream.of((String) null, 1, "x", 2, null, 3).parallel(2).distinctBy(Map.Entry::getKey).keys().toList();
        assertEquals(2, keys.size());
        assertTrue(keys.contains(null));
        assertTrue(keys.contains("x"));
    }

    @Test
    public void testDistinctByMergeComparesArrayKeysByIdentityOnAParallelStream() {
        final List<Integer> source = new ArrayList<>();

        for (int i = 0; i < 2_000; i++) {
            source.add(i);
        }

        // The keys have identical contents. Reusing each reference groups just its own bucket.
        final int[][] keys = new int[10][1];
        final List<Integer> sums = Stream.of(source).parallel(4).distinctBy(i -> keys[i % keys.length], Integer::sum).sequential().sorted().toList();

        final List<Integer> expected = new ArrayList<>();

        for (int k = 0; k < 10; k++) {
            int sum = 0;

            for (int i = k; i < 2_000; i += 10) {
                sum += i;
            }

            expected.add(sum);
        }

        Collections.sort(expected);

        assertEquals(expected, sums);
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Decision 3: parallelMerge* / parallelConcat* cap the thread count at the per-operation maximum.

    @Test
    public void testParallelMergeCapsTheThreadCountAndStillMergesEverything() {
        final int streamCount = 4 * StreamBase.MAX_THREAD_NUM_PER_OPERATION + 6;
        final List<Stream<Integer>> streams = new ArrayList<>();
        final List<Integer> expected = new ArrayList<>();

        for (int i = 0; i < streamCount; i++) {
            streams.add(Stream.of(i, i + streamCount, i + 2 * streamCount));
            expected.add(i);
            expected.add(i + streamCount);
            expected.add(i + 2 * streamCount);
        }

        Collections.sort(expected);

        final Set<Thread> threads = ConcurrentHashMap.newKeySet();
        final Thread caller = Thread.currentThread();

        final List<Integer> merged = assertTimeoutPreemptively(Duration.ofSeconds(60), () -> Stream.parallelMerge(streams, (a, b) -> {
            // The first selector call of every worker thread takes a while, so that the workers of the first round
            // overlap: without the cap there is one thread per pair of streams (more than twice the maximum here),
            // and thread reuse cannot hide it.
            if (threads.add(Thread.currentThread()) && Thread.currentThread() != caller) {
                try {
                    Thread.sleep(100);
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }

            return a <= b ? MergeResult.TAKE_FIRST : MergeResult.TAKE_SECOND;
        }, Integer.MAX_VALUE).toList());

        threads.remove(caller);

        assertEquals(expected, merged);
        // The workers, plus the thread that buffers the first of the two final merges, plus some slack for a pool thread
        // that was replaced meanwhile. Without the cap there are more than twice as many.
        assertTrue(threads.size() <= StreamBase.MAX_THREAD_NUM_PER_OPERATION + 8, "worker threads: " + threads.size());
    }

    @Test
    public void testParallelConcatCapsTheThreadCountAndStillReadsEverything() {
        final int sourceCount = 4 * StreamBase.MAX_THREAD_NUM_PER_OPERATION + 6;
        final Set<Thread> readers = ConcurrentHashMap.newKeySet();
        final List<Stream<Integer>> streams = new ArrayList<>();
        final List<Iterator<Integer>> iterators = new ArrayList<>();
        final List<Integer> expected = new ArrayList<>();

        for (int i = 0; i < sourceCount; i++) {
            streams.add(Stream.of(recordingIterator(i, readers)));
            iterators.add(recordingIterator(i, readers));
            expected.add(i);
            expected.add(i + 1_000_000);
        }

        Collections.sort(expected);

        final List<Integer> fromStreams = assertTimeoutPreemptively(Duration.ofSeconds(60),
                () -> Stream.parallelConcat(streams, Integer.MAX_VALUE).sorted().toList());

        assertEquals(expected, fromStreams);
        assertTrue(readers.size() <= StreamBase.MAX_THREAD_NUM_PER_OPERATION + 1, "reader threads: " + readers.size());

        readers.clear();

        final List<Integer> fromIterators = assertTimeoutPreemptively(Duration.ofSeconds(60),
                () -> Stream.parallelConcatIterators(iterators, Integer.MAX_VALUE).sorted().toList());

        assertEquals(expected, fromIterators);
        assertTrue(readers.size() <= StreamBase.MAX_THREAD_NUM_PER_OPERATION + 1, "reader threads: " + readers.size());

        final List<Iterator<Integer>> more = new ArrayList<>();

        for (int i = 0; i < sourceCount; i++) {
            more.add(recordingIterator(i, readers));
        }

        readers.clear();

        final List<Integer> withBufferSize = assertTimeoutPreemptively(Duration.ofSeconds(60),
                () -> Stream.parallelConcatIterators(more, 100_000, 64).sorted().toList());

        assertEquals(expected, withBufferSize);
        assertTrue(readers.size() <= StreamBase.MAX_THREAD_NUM_PER_OPERATION + 1, "reader threads: " + readers.size());
    }

    private static Iterator<Integer> recordingIterator(final int value, final Set<Thread> readers) {
        return new Iterator<>() {
            private int emitted = 0;

            @Override
            public boolean hasNext() {
                return emitted < 2;
            }

            @Override
            public Integer next() {
                readers.add(Thread.currentThread());
                return emitted++ == 0 ? value : value + 1_000_000;
            }
        };
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Decision 4: the terminal persist(.., batchSize, batchIntervalInMillis, ..) does not pause after the last batch.

    private static PreparedStatement countingStatement(final AtomicInteger addBatchCalls, final AtomicInteger executeBatchCalls) {
        return (PreparedStatement) Proxy.newProxyInstance(DeepReview20261130DecisionsTest.class.getClassLoader(), new Class<?>[] { PreparedStatement.class },
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "addBatch":
                            addBatchCalls.incrementAndGet();
                            return null;
                        case "executeBatch":
                            executeBatchCalls.incrementAndGet();
                            return new int[0];
                        case "executeLargeBatch":
                            executeBatchCalls.incrementAndGet();
                            return new long[0];
                        default:
                            final Class<?> returnType = method.getReturnType();

                            if (returnType == boolean.class) {
                                return false;
                            } else if (returnType == int.class) {
                                return 0;
                            } else if (returnType == long.class) {
                                return 0L;
                            } else {
                                return null;
                            }
                    }
                });
    }

    @Test
    public void testPersistDoesNotPauseAfterTheLastFullBatch() {
        final AtomicInteger addBatchCalls = new AtomicInteger();
        final AtomicInteger executeBatchCalls = new AtomicInteger();
        final PreparedStatement statement = countingStatement(addBatchCalls, executeBatchCalls);

        // One full batch and nothing behind it: the 30 s interval must not be slept (it was, before round 2).
        final long count = assertTimeoutPreemptively(Duration.ofSeconds(20), () -> Stream.of("a", "b").persist(statement, 2, 30_000, (e, stmt) -> {
            // nothing to set on the proxy
        }));

        assertEquals(2, count);
        assertEquals(2, addBatchCalls.get());
        assertEquals(1, executeBatchCalls.get());
    }

    @Test
    public void testPersistStillPausesBetweenFullBatches() throws Exception {
        final AtomicInteger addBatchCalls = new AtomicInteger();
        final AtomicInteger executeBatchCalls = new AtomicInteger();
        final PreparedStatement statement = countingStatement(addBatchCalls, executeBatchCalls);
        final long interval = 150;

        final long start = System.nanoTime();
        final long count = Stream.of(1, 2, 3, 4, 5).persist(statement, 2, interval, (e, stmt) -> {
            // nothing to set on the proxy
        });
        final long elapsedMillis = (System.nanoTime() - start) / 1_000_000;

        assertEquals(5, count);
        assertEquals(5, addBatchCalls.get());
        // Two full batches, each followed by further elements, and the partial last one.
        assertEquals(3, executeBatchCalls.get());
        assertTrue(elapsedMillis >= 2 * interval - 20, "elapsed: " + elapsedMillis);
    }

    @Test
    public void testPersistCountsTheWaitForTheNextElementAsPartOfThePause() throws Exception {
        final AtomicInteger addBatchCalls = new AtomicInteger();
        final AtomicInteger executeBatchCalls = new AtomicInteger();
        final PreparedStatement statement = countingStatement(addBatchCalls, executeBatchCalls);
        final long interval = 1_500;

        // A source that is slow to deliver the first element of the second batch, as an upstream that produces
        // asynchronously is: the pause must not be added on top of that wait (code review of round 2).
        final Iterator<Integer> source = new Iterator<>() {
            private int emitted = 0;
            private boolean waited = false;

            @Override
            public boolean hasNext() {
                if (emitted == 2 && !waited) {
                    waited = true;

                    try {
                        Thread.sleep(interval);
                    } catch (final InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }

                return emitted < 4;
            }

            @Override
            public Integer next() {
                return emitted++;
            }
        };

        // Not timed: the first persist call of a JVM loads the JDBC helper classes, which takes about a second.
        Stream.of(1, 2).persist(countingStatement(new AtomicInteger(), new AtomicInteger()), 2, 0, (e, stmt) -> {
            // nothing to set on the proxy
        });

        final long start = System.nanoTime();
        final long count = Stream.of(source).persist(statement, 2, interval, (e, stmt) -> {
            // nothing to set on the proxy
        });
        final long elapsedMillis = (System.nanoTime() - start) / 1_000_000;

        assertEquals(4, count);
        assertEquals(2, executeBatchCalls.get());
        assertTrue(elapsedMillis >= interval - 20, "elapsed: " + elapsedMillis);
        // Wait and pause one after the other would take 2 * interval.
        assertTrue(elapsedMillis < 2 * interval - 300, "elapsed: " + elapsedMillis);
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Decision 7: the parallel collect rethrows an undeclared checked exception as it is.

    private static Integer[] boxedRange(final int n) {
        final Integer[] a = new Integer[n];

        for (int i = 0; i < n; i++) {
            a[i] = i;
        }

        return a;
    }

    @Test
    public void testParallelCollectRethrowsAnUndeclaredCheckedExceptionAsItIs() {
        final IOException failure = new IOException("sneaky");
        final Integer[] source = boxedRange(2_000);

        // Sequential reference: the exception arrives as it is.
        assertSame(failure, assertThrows(IOException.class, () -> Stream.of(source).collect(ArrayList::new, (list, e) -> sneakyThrow(failure), List::addAll)));

        // Array-backed parallel stream, both split strategies.
        assertSame(failure,
                assertThrows(IOException.class, () -> Stream.of(source).parallel(4).collect(ArrayList::new, (list, e) -> sneakyThrow(failure), List::addAll)));
        assertSame(failure,
                assertThrows(IOException.class,
                        () -> Stream.of(source)
                                .parallel(new BaseStream.ParallelSettings(4, BaseStream.SplitStrategy.ARRAY, null))
                                .collect(ArrayList::new, (list, e) -> sneakyThrow(failure), List::addAll)));

        // Iterator-backed parallel stream.
        assertSame(failure, assertThrows(IOException.class,
                () -> Stream.of(Arrays.asList(source).iterator()).parallel(4).collect(ArrayList::new, (list, e) -> sneakyThrow(failure), List::addAll)));

        // Collector form.
        final Collector<Integer, List<Integer>, List<Integer>> failing = Collector.of(ArrayList::new, (list, e) -> sneakyThrow(failure), (a, b) -> {
            a.addAll(b);
            return a;
        });

        assertSame(failure, assertThrows(IOException.class, () -> Stream.of(source).parallel(4).collect(failing)));

        // Primitive array-backed parallel stream.
        final int[] ints = new int[2_000];

        assertSame(failure,
                assertThrows(IOException.class, () -> IntStream.of(ints).parallel(4).collect(ArrayList::new, (list, e) -> sneakyThrow(failure), List::addAll)));
    }

    @Test
    public void testParallelCollectStillRethrowsRuntimeExceptionsAndErrorsAsTheyAre() {
        final IllegalStateException failure = new IllegalStateException("plain");
        final Integer[] source = boxedRange(2_000);

        assertSame(failure, assertThrows(IllegalStateException.class, () -> Stream.of(source).parallel(4).collect(ArrayList::new, (list, e) -> {
            throw failure;
        }, List::addAll)));

        final AssertionError error = new AssertionError("error");

        assertSame(error, assertThrows(AssertionError.class, () -> Stream.of(source).parallel(4).collect(ArrayList::new, (list, e) -> {
            throw error;
        }, List::addAll)));

        final List<Integer> all = Stream.of(source).parallel(4).collect(ArrayList::new, List::add, List::addAll);

        assertEquals(2_000, all.size());
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Decision 8: ByteStream.distinct() on an iterator source stops reading once all 256 values have been emitted.

    private static class CyclingBytes extends ByteIterator {
        private final long limit;
        final AtomicInteger reads = new AtomicInteger();
        final AtomicInteger hasNextCalls = new AtomicInteger();

        CyclingBytes(final long limit) {
            this.limit = limit;
        }

        @Override
        public boolean hasNext() {
            hasNextCalls.incrementAndGet();
            return reads.get() < limit;
        }

        @Override
        public byte nextByte() {
            return (byte) reads.getAndIncrement();
        }
    }

    @Test
    public void testByteDistinctStopsReadingAnEndlessSourceAfterAll256Values() {
        final CyclingBytes source = new CyclingBytes(Long.MAX_VALUE);

        final byte[] distinct = assertTimeoutPreemptively(Duration.ofSeconds(20), () -> ByteStream.of(source).distinct().toArray());

        assertEquals(256, distinct.length);

        for (int i = 0; i < 256; i++) {
            assertEquals((byte) i, distinct[i]);
        }

        assertEquals(256, source.reads.get());
    }

    @Test
    public void testByteDistinctIteratorReportsTheEndWithoutTouchingTheSourceAgain() {
        final CyclingBytes source = new CyclingBytes(100_000);
        final ByteIterator iter = ByteStream.of(source).distinct().iterator();
        int n = 0;

        while (iter.hasNext()) {
            assertEquals((byte) n, iter.nextByte());
            n++;
        }

        assertEquals(256, n);
        assertEquals(256, source.reads.get());

        final int hasNextCalls = source.hasNextCalls.get();

        assertFalse(iter.hasNext());
        assertFalse(iter.hasNext());
        assertEquals(hasNextCalls, source.hasNextCalls.get());
        assertEquals(256, source.reads.get());
    }

    @Test
    public void testByteDistinctResultsAreUnchangedForFewerThan256Values() {
        final byte[] values = { 5, 5, -1, 0, 5, -1, 127, -128, 0 };

        assertArrayEquals(new byte[] { 5, -1, 0, 127, -128 }, ByteStream.of(ByteIterator.of(values)).distinct().toArray());
        assertArrayEquals(new byte[0], ByteStream.of(ByteIterator.of(new byte[0])).distinct().toArray());

        // 255 distinct values followed by repetitions: the source is read to its end.
        final CyclingBytes source = new CyclingBytes(255 * 3) {
            @Override
            public byte nextByte() {
                return (byte) (reads.getAndIncrement() % 255);
            }
        };

        assertEquals(255, ByteStream.of(source).distinct().count());
        assertEquals(255 * 3, source.reads.get());
    }

    // ----------------------------------------------------------------------------------------------------------------
    // Decision 1: the chunk size of the array-backed parallel terminal operations under SplitStrategy.ITERATOR.

    @Test
    public void testIteratorSplitChunkSize() {
        // One by one while a thread's share is below 128 elements.
        assertEquals(1, StreamBase.iteratorSplitChunkSize(2, 2));
        assertEquals(1, StreamBase.iteratorSplitChunkSize(8 * 128 - 1, 8));
        assertEquals(1, StreamBase.iteratorSplitChunkSize(8 * 128, 8));
        assertEquals(1, StreamBase.iteratorSplitChunkSize(8 * 128 * 2 - 1, 8));
        // Then 1/128 of a thread's share ...
        assertEquals(2, StreamBase.iteratorSplitChunkSize(8 * 128 * 2, 8));
        assertEquals(97, StreamBase.iteratorSplitChunkSize(100_000, 8));
        assertEquals(390, StreamBase.iteratorSplitChunkSize(100_000, 2));
        // ... and never more than 1024.
        assertEquals(1024, StreamBase.iteratorSplitChunkSize(2_000_000, 8));
        assertEquals(1024, StreamBase.iteratorSplitChunkSize(Integer.MAX_VALUE, 1));
        assertEquals(1024, StreamBase.iteratorSplitChunkSize(Integer.MAX_VALUE, 64));
    }
}
