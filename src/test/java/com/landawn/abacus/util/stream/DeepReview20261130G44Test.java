package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.util.ByteIterator;
import com.landawn.abacus.util.ByteList;

/**
 * Deep review 2026-11-30, group G44 (ByteStream.java).
 */
public class DeepReview20261130G44Test extends TestBase {

    private static byte[] bytes(final int... values) {
        final byte[] result = new byte[values.length];

        for (int i = 0; i < values.length; i++) {
            result[i] = (byte) values[i];
        }

        return result;
    }

    private static byte[] pattern(final int length) {
        final byte[] result = new byte[length];

        for (int i = 0; i < length; i++) {
            result[i] = (byte) (i * 31 + (i >>> 8));
        }

        return result;
    }

    // ---- G44-1: concat(streams)/append/prepend: count() and toArray()/toByteList() take array-backed inputs in one step ----
    // (performance change; the results, the order in which the inputs are closed and the close-from-a-callback behaviour
    // are the element-wise ones, so these tests pass on the base too)

    private static ByteStream mixedConcat(final List<String> closeLog) {
        return ByteStream.concat(ByteStream.of(bytes(1, 2, 3)).onClose(() -> closeLog.add("array")), null,
                ByteStream.of(new byte[0]).onClose(() -> closeLog.add("empty")), ByteStream.range((byte) 4, (byte) 6).onClose(() -> closeLog.add("range")),
                ByteStream.of(bytes(6, 7)).map(b -> b).onClose(() -> closeLog.add("mapped")), ByteStream.of((byte) 8).onClose(() -> closeLog.add("last")));
    }

    @Test
    public void concatOfStreamsBulkTerminalsReturnTheElementWiseResult() {
        final byte[] expected = bytes(1, 2, 3, 4, 5, 6, 7, 8);
        final List<String> expectedCloseOrder = Arrays.asList("array", "empty", "range", "mapped", "last");

        for (int terminal = 0; terminal < 5; terminal++) {
            final List<String> closeLog = new ArrayList<>();
            final ByteStream concat = mixedConcat(closeLog);

            switch (terminal) {
                case 0:
                    assertArrayEquals(expected, concat.toArray());
                    break;
                case 1:
                    assertEquals(ByteList.of(expected), concat.toByteList());
                    break;
                case 2:
                    assertEquals(8, concat.count());
                    break;
                case 3:
                    assertEquals(Arrays.asList((byte) 1, (byte) 2, (byte) 3, (byte) 4, (byte) 5, (byte) 6, (byte) 7, (byte) 8), concat.boxed().toList()); // element-wise reference
                    break;
                default:
                    assertEquals(36, concat.sum());
                    break;
            }

            assertEquals(expectedCloseOrder, closeLog, "terminal " + terminal);
        }

        // after nextByte() calls (and a pending hasNext()), the bulk call returns exactly the remainder
        for (int consumed = 0; consumed <= expected.length; consumed++) {
            final byte[] rest = Arrays.copyOfRange(expected, consumed, expected.length);

            for (int mode = 0; mode < 6; mode++) {
                final List<String> closeLog = new ArrayList<>();
                final ByteStream concat = mixedConcat(closeLog);
                final ByteIteratorEx iter = concat.iteratorEx();

                for (int k = 0; k < consumed; k++) {
                    assertEquals(expected[k], iter.nextByte());
                }

                if (mode >= 3) {
                    assertEquals(consumed < expected.length, iter.hasNext());
                }

                switch (mode % 3) {
                    case 0:
                        assertArrayEquals(rest, iter.toArray(), "consumed " + consumed);
                        break;
                    case 1:
                        assertEquals(ByteList.of(rest), iter.toList(), "consumed " + consumed);
                        break;
                    default:
                        assertEquals(rest.length, iter.count(), "consumed " + consumed);
                        break;
                }

                assertFalse(iter.hasNext());
                assertEquals(0, iter.count());
                assertEquals(0, iter.toArray().length);
                assertTrue(iter.toList().isEmpty());
                assertThrows(NoSuchElementException.class, iter::nextByte);
                // every input was closed when it was exhausted, the last one included (round 12, D4a; the last one used to be
                // closed with the result)
                assertEquals(expectedCloseOrder, closeLog);
                concat.close();
                assertEquals(expectedCloseOrder, closeLog);
            }
        }

        assertEquals(0, ByteStream.concat(ByteStream.empty(), null, ByteStream.of(new byte[0])).count());
        assertEquals(0, ByteStream.concat(ByteStream.empty(), ByteStream.empty()).toArray().length);
        assertTrue(ByteStream.concat(Arrays.asList(ByteStream.empty(), ByteStream.range((byte) 0, (byte) 0))).toByteList().isEmpty());
    }

    @Test
    public void appendAndPrependChainsOfArrayBackedStreams() {
        final byte[] a = pattern(1000);
        final byte[] b = pattern(2000);
        final byte[] all = new byte[1000 + 2000 + 5];
        all[0] = -2;
        all[1] = -1;
        System.arraycopy(a, 0, all, 2, 1000);
        System.arraycopy(b, 0, all, 1002, 2000);
        all[3002] = 100;
        all[3003] = 101;
        all[3004] = 102;

        assertArrayEquals(all,
                ByteStream.of(a).append(b).append((byte) 100, (byte) 101).prepend((byte) -2, (byte) -1).append(ByteStream.of((byte) 102)).toArray());
        assertEquals(ByteList.of(all),
                ByteStream.of(a).append(b).append((byte) 100, (byte) 101).prepend((byte) -2, (byte) -1).append(ByteStream.of((byte) 102)).toByteList());
        assertEquals(all.length,
                ByteStream.of(a).append(b).append((byte) 100, (byte) 101).prepend((byte) -2, (byte) -1).append(ByteStream.of((byte) 102)).count());
        assertArrayEquals(Arrays.copyOfRange(all, 1500, all.length),
                ByteStream.of(a).append(b).append((byte) 100, (byte) 101).prepend((byte) -2, (byte) -1).append(ByteStream.of((byte) 102)).skip(1500).toArray());
        assertEquals(all.length - 2999,
                ByteStream.of(a).append(b).append((byte) 100, (byte) 101).prepend((byte) -2, (byte) -1).append(ByteStream.of((byte) 102)).skip(2999).count());
        assertArrayEquals(Arrays.copyOfRange(all, 0, 7), ByteStream.of(a).append(b).prepend((byte) -2, (byte) -1).limit(7).toArray());

        // a nested concat with a stage behind it, an iterator-backed input and a parallel receiver
        assertArrayEquals(bytes(2, 3, 4, 5, 6),
                ByteStream.of(bytes(1, 2)).append((byte) 3).map(x -> (byte) (x + 1)).append(ByteStream.range((byte) 5, (byte) 7)).toArray());
        assertEquals(5, ByteStream.of(bytes(1, 2)).append((byte) 3).map(x -> (byte) (x + 1)).append(ByteStream.range((byte) 5, (byte) 7)).count());
        assertArrayEquals(bytes(1, 2, 3, 4, 5), ByteStream.of(bytes(3, 1)).parallel(2).append((byte) 5, (byte) 2).append((byte) 4).sorted().toArray());
        assertEquals(5, ByteStream.of(bytes(3, 1)).parallel(2).append((byte) 5, (byte) 2).append((byte) 4).count());

        // the result never shares the array of an input
        final byte[] source = bytes(1, 2, 3);
        final byte[] array = ByteStream.concat(ByteStream.of(source)).toArray();
        array[0] = 99;
        final ByteList list = ByteStream.of(source).append(ByteStream.empty()).toByteList();
        list.set(1, (byte) 98);
        list.add((byte) 4);
        final ByteList nested = ByteStream.of(source).append(ByteStream.empty()).prepend(ByteStream.empty()).toByteList();
        nested.set(2, (byte) 97);
        assertArrayEquals(bytes(1, 2, 3), source);
        assertArrayEquals(bytes(99, 2, 3), array);
        assertEquals(ByteList.of(bytes(1, 98, 3, 4)), list);
        assertEquals(ByteList.of(bytes(1, 2, 97)), nested);

        // callbacks of the inputs still run for count() (only array-backed inputs are counted without a traversal)
        final int[] calls = { 0 };
        assertEquals(5,
                ByteStream.of(bytes(1, 2)).onEach(x -> calls[0]++).append((byte) 3, (byte) 4).append(ByteStream.of((byte) 5).onEach(x -> calls[0]++)).count());
        assertEquals(3, calls[0]);
    }

    @Test
    public void concatClosedByAnInputCallbackStopsForBulkTerminalsToo() {
        for (int shape = 0; shape < 2; shape++) {
            for (int terminal = 0; terminal < 3; terminal++) {
                final ByteStream[] combined = new ByteStream[1];
                final List<String> closeLog = new ArrayList<>();
                final ByteStream closing = ByteStream.of(bytes(3, 4, 5)).onEach(x -> {
                    if (x == 4) {
                        combined[0].close();
                    }
                }).onClose(() -> closeLog.add("closing"));
                final ByteStream last = ByteStream.of((byte) 6).onClose(() -> closeLog.add("last"));

                combined[0] = shape == 0 ? ByteStream.concat(ByteStream.of(bytes(1, 2)), closing, last)
                        : ByteStream.of(bytes(1, 2)).append(closing).append(last);

                // the element whose callback closed the stream is the last one reported; the next input is not opened
                if (terminal == 0) {
                    assertArrayEquals(bytes(1, 2, 3, 4), combined[0].toArray(), "shape " + shape);
                } else if (terminal == 1) {
                    assertEquals(ByteList.of(bytes(1, 2, 3, 4)), combined[0].toByteList(), "shape " + shape);
                } else {
                    assertEquals(4, combined[0].count(), "shape " + shape);
                }

                assertEquals(Arrays.asList("closing", "last"), closeLog, "shape " + shape);
            }

            // closed by a callback that runs inside the input's hasNext() (filter): the element is not reported
            final ByteStream[] filtered = new ByteStream[1];
            final ByteStream closingFilter = ByteStream.of(bytes(3, 4, 5)).filter(x -> {
                if (x == 4) {
                    filtered[0].close();
                }

                return true;
            });
            filtered[0] = shape == 0 ? ByteStream.concat(ByteStream.of(bytes(1, 2)), closingFilter, ByteStream.of((byte) 6))
                    : ByteStream.of(bytes(1, 2)).append(closingFilter).append((byte) 6);
            assertArrayEquals(bytes(1, 2, 3), filtered[0].toArray(), "shape " + shape);
        }
    }

    // ---- G44-2: of(InputStream): toArray()/toByteList() collect blocks and copy once (memory change; same results and reads) ----

    /** An input that returns at most {@code chunk} bytes per read call and records the length of every buffer it is given. */
    private static final class ChunkedInput extends InputStream {
        private final byte[] data;
        private final int chunk;
        private int pos = 0;
        final List<Integer> reads = new ArrayList<>();
        int failOnRead = -1;
        boolean closed = false;

        ChunkedInput(final byte[] data, final int chunk) {
            this.data = data;
            this.chunk = chunk;
        }

        @Override
        public int read() {
            return pos < data.length ? data[pos++] & 0xFF : -1;
        }

        @Override
        public int read(final byte[] b, final int off, final int len) throws IOException {
            reads.add(len);

            if (reads.size() == failOnRead) {
                throw new IOException("read " + failOnRead + " fails");
            }

            if (pos >= data.length) {
                return -1;
            }

            final int n = Math.min(Math.min(len, chunk), data.length - pos);
            System.arraycopy(data, pos, b, off, n);
            pos += n;
            return n;
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    @Test
    public void inputStreamToArrayAndToByteListReturnEveryByteForAnyReadSize() {
        final int[] lengths = { 0, 1, 2, 4999, 8191, 8192, 8193, 16383, 16384, 16385, 20000, 40000 };
        final int[] chunks = { 1, 7, 1000, 4096, 5000, 8191, 8192, Integer.MAX_VALUE };

        for (final int length : lengths) {
            final byte[] data = pattern(length);

            for (final int chunk : chunks) {
                if (chunk == 1 && length > 9000) {
                    continue; // keep the test fast
                }

                final String msg = "length " + length + " chunk " + chunk;

                assertArrayEquals(data, ByteStream.of(new ChunkedInput(data, chunk)).toArray(), msg);
                assertEquals(ByteList.of(data.clone()), ByteStream.of(new ChunkedInput(data, chunk)).toByteList(), msg);
                assertEquals(length, ByteStream.of(new ChunkedInput(data, chunk)).count(), msg);

                // the bulk call issues the same read(buf) calls as element-wise iteration
                final ChunkedInput byElement = new ChunkedInput(data, chunk);
                final ByteList elementWise = new ByteList();
                ByteStream.of(byElement).forEach(elementWise::add);
                final ChunkedInput byBulk = new ChunkedInput(data, chunk);
                final byte[] bulk = ByteStream.of(byBulk).toArray();
                assertArrayEquals(elementWise.toArray(), bulk, msg);
                assertEquals(byElement.reads, byBulk.reads, msg);

                // after a part was consumed by nextByte()/advance(), the bulk call returns exactly the remainder
                for (final int consumed : new int[] { 1, 3, 8191, 8192, 8193, 12000 }) {
                    if (consumed > length) {
                        continue;
                    }

                    final byte[] rest = Arrays.copyOfRange(data, consumed, length);

                    final ByteIteratorEx byNext = ByteStream.of(new ChunkedInput(data, chunk)).iteratorEx();

                    for (int k = 0; k < Math.min(consumed, 3); k++) {
                        assertEquals(data[k], byNext.nextByte(), msg);
                    }

                    byNext.advance(consumed - Math.min(consumed, 3));
                    assertArrayEquals(rest, byNext.toArray(), msg + " consumed " + consumed);
                    assertFalse(byNext.hasNext(), msg);
                    assertEquals(0, byNext.toArray().length, msg);
                    assertTrue(byNext.toList().isEmpty(), msg);
                    assertEquals(0, byNext.count(), msg);
                    assertThrows(NoSuchElementException.class, byNext::nextByte, msg);

                    assertEquals(ByteList.of(rest.clone()), ByteStream.of(new ChunkedInput(data, chunk)).skip(consumed).toByteList(),
                            msg + " consumed " + consumed);
                }
            }
        }

        // the returned list is an ordinary, growable list
        final ByteList list = ByteStream.of(new ByteArrayInputStream(pattern(8192))).toByteList();
        list.add((byte) 1);
        assertEquals(8193, list.size());
        assertTrue(ByteStream.of(new ByteArrayInputStream(new byte[0])).toByteList().isEmpty());
        ByteStream.of(new ByteArrayInputStream(new byte[0])).toByteList().add((byte) 1);
    }

    @Test
    public void inputStreamToArrayWithReadsOfExactlyTheBufferSize() {
        // every read fills the 8K buffer, so every chunk fills one block of the collector exactly
        final byte[] data = pattern(8192 * 3);
        final ByteIteratorEx iter = ByteStream.of(new ChunkedInput(data, 8192)).iteratorEx();
        final byte[] first = iter.toArray();
        assertArrayEquals(data, first);
        assertFalse(iter.hasNext());

        // exactly one full buffer: the result is a private copy of it
        final byte[] single = pattern(8192);
        final ByteIteratorEx one = ByteStream.of(new ChunkedInput(single, 8192)).iteratorEx();
        final byte[] result = one.toArray();
        assertArrayEquals(single, result);
        assertNotSame(single, result);
        result[0]++;
        assertFalse(one.hasNext());
        assertEquals(0, one.toArray().length);
    }

    @Test
    public void inputStreamBulkCallFailsLikeIterationAndCanBeRetried() {
        final byte[] data = pattern(20000);
        final ChunkedInput input = new ChunkedInput(data, 8192);
        input.failOnRead = 2;
        final ByteIteratorEx iter = ByteStream.of(input).iteratorEx();

        assertThrows(UncheckedIOException.class, iter::toArray);
        // the bytes collected before the failure are consumed, as they were by the previous implementation;
        // the next call continues with the following read
        assertArrayEquals(Arrays.copyOfRange(data, 8192, data.length), iter.toArray());
        assertEquals(Arrays.asList(8192, 8192, 8192, 8192, 8192), input.reads);

        // the stream itself closes the input after a failed terminal operation when asked to
        final ChunkedInput closing = new ChunkedInput(data, 8192);
        closing.failOnRead = 2;
        assertThrows(UncheckedIOException.class, () -> ByteStream.of(closing, true).toByteList());
        assertTrue(closing.closed);
    }

    // ---- G44-3: concat(List<byte[]>): toArray()/toByteList() copy every array once into an exactly sized result ----

    @Test
    public void concatOfArrayListBulkTerminalsReturnTheElementWiseResult() {
        final byte[] a = pattern(100);
        final byte[] b = pattern(37);
        final List<byte[]> list = Arrays.asList(null, a, new byte[0], null, b, bytes(7), new byte[0]);
        final byte[] expected = new byte[138];
        System.arraycopy(a, 0, expected, 0, 100);
        System.arraycopy(b, 0, expected, 100, 37);
        expected[137] = 7;

        assertArrayEquals(expected, ByteStream.concat(list).toArray());
        assertEquals(ByteList.of(expected.clone()), ByteStream.concat(list).toByteList());
        assertEquals(138, ByteStream.concat(list).count());

        final ByteList elementWise = new ByteList();
        ByteStream.concat(list).forEach(elementWise::add);
        assertArrayEquals(expected, elementWise.toArray());

        for (final int consumed : new int[] { 0, 1, 99, 100, 101, 136, 137, 138 }) {
            final byte[] rest = Arrays.copyOfRange(expected, consumed, expected.length);

            for (int mode = 0; mode < 4; mode++) {
                final ByteIteratorEx iter = ByteStream.concat(list).iteratorEx();

                if (mode < 2) {
                    for (int k = 0; k < consumed; k++) {
                        assertEquals(expected[k], iter.nextByte());
                    }
                } else {
                    iter.advance(consumed);
                }

                if (mode % 2 == 0) {
                    assertArrayEquals(rest, iter.toArray(), "consumed " + consumed);
                } else {
                    assertEquals(ByteList.of(rest.clone()), iter.toList(), "consumed " + consumed);
                }

                assertFalse(iter.hasNext());
                assertEquals(0, iter.toArray().length);
                assertTrue(iter.toList().isEmpty());
                assertEquals(0, iter.count());
                assertThrows(NoSuchElementException.class, iter::nextByte);
            }
        }

        // the result never shares an input array, also when only one array has elements
        final byte[] source = bytes(1, 2, 3);
        final byte[] array = ByteStream.concat(Arrays.asList(null, source, new byte[0])).toArray();
        array[0] = 99;
        final ByteList asList = ByteStream.concat(Arrays.asList(source)).toByteList();
        asList.set(1, (byte) 98);
        asList.add((byte) 4);
        assertArrayEquals(bytes(1, 2, 3), source);
        assertEquals(ByteList.of(bytes(1, 98, 3, 4)), asList);

        assertEquals(0, ByteStream.concat(Arrays.asList(null, new byte[0])).toArray().length);
        assertTrue(ByteStream.concat(Arrays.asList(new byte[0], null)).toByteList().isEmpty());
        ByteStream.concat(Arrays.asList(new byte[0], null)).toByteList().add((byte) 1); // an ordinary, growable list
    }

    // ---- behaviour now stated in the Javadoc (passes on the base too) ----

    @Test
    public void concatDetectsAClosedInputWhenTheTraversalReachesIt() {
        final List<String> closed = new ArrayList<>();
        final ByteStream open = ByteStream.of(bytes(1, 2)).onClose(() -> closed.add("open"));
        final ByteStream alreadyClosed = ByteStream.of((byte) 3);
        alreadyClosed.close();

        final ByteStream concat = ByteStream.concat(open, alreadyClosed); // not rejected here (zip/merge would throw)
        final ByteIteratorEx iter = concat.iteratorEx();
        assertEquals(1, iter.nextByte());
        assertEquals(2, iter.nextByte());
        assertThrows(IllegalStateException.class, iter::hasNext);
        concat.close();
        assertEquals(Arrays.asList("open"), closed);

        final ByteStream open2 = ByteStream.of(bytes(1, 2));
        assertThrows(IllegalStateException.class, () -> ByteStream.concat(Arrays.asList(open2, alreadyClosed)).toArray());
        assertTrue(open2.isClosed());

        final ByteStream open3 = ByteStream.of(bytes(1, 2));
        assertThrows(IllegalStateException.class, () -> ByteStream.zip(open3, alreadyClosed, (x, y) -> x));
        assertTrue(open3.isClosed());

        // the result of concat is sequential, also for parallel inputs, and keeps the input order
        final ByteStream parallelInputs = ByteStream.concat(ByteStream.of(bytes(1, 2)).parallel(2), ByteStream.of((byte) 3).parallel(2));
        assertFalse(parallelInputs.isParallel());
        assertArrayEquals(bytes(1, 2, 3), parallelInputs.toArray());
    }

    @Test
    public void deferReturnsASequentialStreamAlsoForAParallelSuppliedStream() {
        final ByteStream deferred = ByteStream.defer(() -> ByteStream.of(bytes(3, 1, 2)).parallel(2));
        assertFalse(deferred.isParallel());
        assertArrayEquals(bytes(1, 2, 3), deferred.sorted().toArray());

        final Set<Thread> mapThreads = ConcurrentHashMap.newKeySet();
        final Set<Thread> outerThreads = ConcurrentHashMap.newKeySet();
        final byte[] source = pattern(2000);
        final byte[] expected = source.clone();
        Arrays.sort(expected);

        final byte[] result = ByteStream.defer(() -> ByteStream.of(source).parallel(4).map(b -> {
            mapThreads.add(Thread.currentThread());
            return b;
        })).map(b -> {
            outerThreads.add(Thread.currentThread());
            return b;
        }).sorted().toArray();

        assertArrayEquals(expected, result);
        // the stage added to the returned stream ran on the calling thread only; the supplied stream's map did not
        assertEquals(Set.of(Thread.currentThread()), outerThreads);
        assertFalse(mapThreads.contains(Thread.currentThread()));

        try (ByteStream parallel = ByteStream.defer(() -> ByteStream.of(bytes(1, 2, 3))).parallel(2)) {
            assertTrue(parallel.isParallel());
        }
    }

    @Test
    public void iterateWithPredicateStaysExhaustedAfterTheFirstFalse() {
        final int[] tests = { 0 };
        final int[] applies = { 0 };
        final ByteIteratorEx iter = ByteStream.iterate((byte) 1, x -> {
            tests[0]++;
            return x < 3;
        }, x -> {
            applies[0]++;
            return (byte) (x + 1);
        }).iteratorEx();

        assertEquals(1, iter.nextByte());
        assertEquals(2, iter.nextByte());
        assertFalse(iter.hasNext());
        assertEquals(3, tests[0]);
        assertEquals(2, applies[0]);
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::nextByte);
        assertEquals(3, tests[0]);
        assertEquals(2, applies[0]);
    }

    @Test
    public void flattenOfThreeDimensionalArraySkipsNullSubArrays() {
        assertEquals(0, ByteStream.flatten((byte[][][]) null).count());
        assertEquals(0, ByteStream.flatten(new byte[0][][]).count());
        assertArrayEquals(bytes(1, 2, 3), ByteStream.flatten(new byte[][][] { null, { null, { 1 }, {} }, {}, { { 2, 3 }, null } }).toArray());
    }

    @Test
    public void ofArrayIsALiveViewOfTheArray() {
        final byte[] source = bytes(1, 2, 3, 4);
        final ByteStream all = ByteStream.of(source);
        final ByteStream range = ByteStream.of(source, 1, 3);
        source[1] = 9;
        assertArrayEquals(bytes(1, 9, 3, 4), all.toArray());
        assertArrayEquals(bytes(9, 3), range.toArray());
    }

    @Test
    public void concatOfIteratorsStillReadsElementByElement() {
        // not changed by this review: user-supplied iterators are read through hasNext()/nextByte()
        assertArrayEquals(bytes(1, 2, 3), ByteStream.concat(ByteIterator.of(bytes(1)), null, ByteIterator.empty(), ByteIterator.of(bytes(2, 3))).toArray());
        assertEquals(3, ByteStream.concat(ByteIterator.of(bytes(1)), null, ByteIterator.empty(), ByteIterator.of(bytes(2, 3))).count());
    }

    // ---- measurements (kept out of the unit suite) ----

    @Test
    @Tag("slow-test")
    public void measureAllocationOfBulkTerminals() {
        final com.sun.management.ThreadMXBean threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        final long threadId = Thread.currentThread().getId();
        final byte[] a = pattern(1_000_000);
        final byte[] b = pattern(1_000_000);
        final byte[] big = pattern(8_000_000);
        final List<byte[]> list = Arrays.asList(a, b, a, b);
        long sink = 0;

        for (int i = 0; i < 20; i++) {
            sink += ByteStream.of(a).append(b).toArray().length;
            sink += ByteStream.of(new ByteArrayInputStream(big)).toArray().length;
            sink += ByteStream.concat(list).toArray().length;
        }

        long before = threads.getThreadAllocatedBytes(threadId);
        sink += ByteStream.of(a).append(b).toArray().length;
        final long append = threads.getThreadAllocatedBytes(threadId) - before;

        before = threads.getThreadAllocatedBytes(threadId);
        sink += ByteStream.of(new ByteArrayInputStream(big)).toArray().length;
        final long inputStream = threads.getThreadAllocatedBytes(threadId) - before;

        before = threads.getThreadAllocatedBytes(threadId);
        sink += ByteStream.concat(list).toArray().length;
        final long concatList = threads.getThreadAllocatedBytes(threadId) - before;

        System.out.println("G44 allocation: append(b).toArray 2x1M = " + append + ", of(InputStream).toArray 8M = " + inputStream
                + ", concat(List 4x1M).toArray = " + concatList + " (sink " + sink + ")");

        assertTrue(append < 5_000_000, "append(b).toArray() allocated " + append);
        assertTrue(inputStream < 20_000_000, "of(InputStream).toArray() allocated " + inputStream);
        assertTrue(concatList < 5_000_000, "concat(List).toArray() allocated " + concatList);
    }
}
