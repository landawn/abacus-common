package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.Duration;
import com.landawn.abacus.util.function.LongFunction;
import com.landawn.abacus.util.function.Supplier;

/**
 * Deep review 2026-11-30, group G05: {@code Stream} static factories from {@code flatten(Collection)} to the
 * {@code long} {@code zip} overloads (flatten, repeat, iterate, generate, ofLines, listFiles, interval, observe, concat,
 * parallelConcat, buffered and the char/byte/short/int/long zips).
 */
public class DeepReview20261130G05Test extends TestBase {

    @TempDir
    Path tempDir;

    private Path newLinesFile(final String name) throws Exception {
        final Path file = tempDir.resolve(name);
        Files.write(file, Arrays.asList("a", "b", "c"), StandardCharsets.UTF_8);
        return file;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // G05-1: ofLines(File/Path): a first read that arrives after the stream was closed must not open the file.
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testOfLinesFile_firstReadAfterCloseDoesNotOpenTheFile() throws Exception {
        final Path file = newLinesFile("late-file.txt");

        final Stream<String> lines = Stream.ofLines(file.toFile());
        // The iterator a buffered()/parallel worker thread reads; it has not been read when the stream is closed.
        final Iterator<String> iter = lines.iterator();
        lines.close();

        assertFalse(iter.hasNext(), "a closed ofLines stream must not open its file for a late first read");
        assertThrows(NoSuchElementException.class, iter::next);

        // Fails on Windows while a handle on the file is still open.
        Files.delete(file);
        assertFalse(Files.exists(file));
    }

    @Test
    public void testOfLinesPath_firstReadAfterCloseDoesNotOpenTheFile() throws Exception {
        final Path file = newLinesFile("late-path.txt");

        final Stream<String> lines = Stream.ofLines(file, StandardCharsets.UTF_8);
        final Iterator<String> iter = lines.iterator();
        lines.close();

        assertFalse(iter.hasNext(), "a closed ofLines stream must not open its file for a late first read");
        assertThrows(NoSuchElementException.class, iter::next);

        Files.delete(file);
        assertFalse(Files.exists(file));
    }

    @Test
    public void testOfLinesReader_firstReadAfterCloseReportsNoLines() {
        final AtomicInteger closes = new AtomicInteger();
        final Reader reader = new StringReader("x\ny\n") {
            @Override
            public void close() {
                closes.incrementAndGet();
                super.close();
            }
        };

        final Stream<String> lines = Stream.ofLines(reader, true);
        final Iterator<String> iter = lines.iterator();
        lines.close();

        assertEquals(1, closes.get());
        // Used to read the Reader that had just been closed: UncheckedIOException("Stream closed").
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(1, closes.get());
    }

    @Test
    public void testOfLines_readingAndClosingAreUnchanged() throws Exception {
        final Path file = newLinesFile("plain.txt");

        assertEquals(Arrays.asList("a", "b", "c"), Stream.ofLines(file.toFile()).toList());
        assertEquals(Arrays.asList("a", "b", "c"), Stream.ofLines(file, null).toList());
        assertEquals(Arrays.asList("a"), Stream.ofLines(file).limit(1).toList());
        assertEquals(2, Stream.ofLines(file.toFile(), StandardCharsets.UTF_8).skip(1).count());

        // A stream closed after a partial traversal: the iterator obtained before reports no further lines.
        final Stream<String> lines = Stream.ofLines(file);
        final Iterator<String> iter = lines.iterator();
        assertEquals("a", iter.next());
        lines.close();
        assertFalse(iter.hasNext());

        // An untraversed stream never opens the file: a missing one is not reported.
        Stream.ofLines(tempDir.resolve("missing.txt")).close();

        // The caller-owned reader stays open and usable.
        final AtomicInteger closes = new AtomicInteger();
        final Reader reader = new StringReader("x\ny\n") {
            @Override
            public void close() {
                closes.incrementAndGet();
                super.close();
            }
        };
        assertEquals(Arrays.asList("x", "y"), Stream.ofLines(reader).toList());
        assertEquals(0, closes.get());
        assertEquals(Arrays.asList("x", "y"), Stream.ofLines(new StringReader("x\ny"), true).toList());

        // Every handle is released: the file can be deleted.
        Files.delete(file);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // G05-2: observe(..): a thread waiting in the stream when another thread closes it stops waiting and takes no
    // further element from the queue.
    // ---------------------------------------------------------------------------------------------------------------

    private static <T> void assertWaiterStopsOnClose(final BlockingQueue<T> queue, final Stream<T> stream, final T later) throws Exception {
        // The iterator the reader thread of buffered() (or a parallel worker) reads while the consumer closes the stream.
        final Iterator<T> iter = stream.iterator();
        final CountDownLatch started = new CountDownLatch(1);
        final AtomicReference<Object> result = new AtomicReference<>();

        final Thread waiter = new Thread(() -> {
            started.countDown();

            try {
                result.set(iter.hasNext());
            } catch (final Throwable e) {
                result.set(e);
            }
        }, "G05-observe-waiter");
        waiter.setDaemon(true);
        waiter.start();

        try {
            assertTrue(started.await(10, TimeUnit.SECONDS));

            stream.close();

            waiter.join(5_000);
            assertFalse(waiter.isAlive(), "the waiting thread must leave the stream once it is closed");
            assertEquals(Boolean.FALSE, result.get());

            // An element produced after the close is left for other consumers of the queue.
            queue.add(later);
            assertFalse(iter.hasNext());
            assertEquals(1, queue.size());
        } finally {
            if (waiter.isAlive()) {
                waiter.interrupt(); // only without the fix: release the thread that is still waiting
            }
        }
    }

    @Test
    public void testObserveDuration_waitingThreadStopsWhenTheStreamIsClosed() throws Exception {
        final BlockingQueue<String> queue = new LinkedBlockingQueue<>();

        assertWaiterStopsOnClose(queue, Stream.observe(queue, Duration.ofSeconds(120)), "later");
    }

    @Test
    public void testObserveUnbounded_waitingThreadStopsWhenTheStreamIsClosed() throws Exception {
        final BlockingQueue<String> queue = new LinkedBlockingQueue<>();

        assertWaiterStopsOnClose(queue, Stream.observe(queue, Duration.ofMillis(Long.MAX_VALUE)), "later");
    }

    @Test
    public void testObserveHasMore_waitingThreadStopsWhenTheStreamIsClosed() throws Exception {
        final BlockingQueue<String> queue = new LinkedBlockingQueue<>();

        assertWaiterStopsOnClose(queue, Stream.observe(queue, () -> true, 20), "later");
    }

    @Test
    public void testObserve_sequentialResultsAreUnchanged() {
        final BlockingQueue<Integer> queue = new LinkedBlockingQueue<>(Arrays.asList(1, 2, 3));

        // Completion by hasMore: the queued elements are drained, in order.
        assertEquals(Arrays.asList(1, 2, 3), Stream.observe(queue, () -> false, 10).toList());
        assertTrue(queue.isEmpty());
        assertEquals(Collections.emptyList(), Stream.observe(queue, () -> false, 10).toList());

        // hasMore is consulted until it turns false.
        queue.addAll(Arrays.asList(4, 5));
        final AtomicInteger checks = new AtomicInteger();
        assertEquals(Arrays.asList(4, 5), Stream.observe(queue, () -> checks.incrementAndGet() < 3, 1).toList());
        assertTrue(checks.get() >= 3);

        // A bounded observation returns what is queued and ends at the deadline; limit(n) takes exactly n.
        queue.addAll(Arrays.asList(6, 7, 8));
        assertEquals(Arrays.asList(6, 7), Stream.observe(queue, Duration.ofSeconds(60)).limit(2).toList());
        assertEquals(Arrays.asList(8), new ArrayList<>(queue));
        assertEquals(Arrays.asList(8), Stream.observe(queue, Duration.ofMillis(30)).toList());
        assertEquals(Collections.emptyList(), Stream.observe(queue, Duration.ofMillis(1)).toList());

        // Unbounded: blocks only when the queue is empty.
        queue.addAll(Arrays.asList(9, 10));
        assertEquals(Arrays.asList(9, 10), Stream.observe(queue, Duration.ofMillis(Long.MAX_VALUE)).limit(2).toList());

        // Negative: nothing, the queue is not touched.
        queue.add(11);
        assertEquals(Collections.emptyList(), Stream.observe(queue, Duration.ofMillis(-1)).toList());
        assertEquals(1, queue.size());

        // An iterator used after the stream was closed takes nothing more from the queue.
        final Stream<Integer> stream = Stream.observe(queue, () -> true, 10);
        final Iterator<Integer> iter = stream.iterator();
        stream.close();
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(1, queue.size());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // G05-3: interval(delay, interval, unit, ..): the message for an interval below one millisecond.
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testInterval_subMillisecondIntervalMessage() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> Stream.interval(0, 1, TimeUnit.NANOSECONDS, () -> 1));
        assertEquals("'interval' converts to zero milliseconds: 1 NANOSECONDS", e.getMessage());

        e = assertThrows(IllegalArgumentException.class, () -> Stream.interval(0, 999, TimeUnit.MICROSECONDS, time -> time));
        assertEquals("'interval' converts to zero milliseconds: 999 MICROSECONDS", e.getMessage());

        // The other checks and their order are unchanged.
        assertTrue(assertThrows(IllegalArgumentException.class, () -> Stream.interval(-1, 0, TimeUnit.NANOSECONDS, (Supplier<Integer>) null)).getMessage()
                .contains("delay"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> Stream.interval(0, 0, TimeUnit.NANOSECONDS, (Supplier<Integer>) null)).getMessage()
                .contains("'interval' cannot be zero or negative"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> Stream.interval(0, 1, null, (LongFunction<Integer>) null)).getMessage().contains("unit"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> Stream.interval(0, 1, TimeUnit.NANOSECONDS, (Supplier<Integer>) null)).getMessage()
                .contains("milliseconds"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> Stream.interval(0, 1, TimeUnit.MILLISECONDS, (LongFunction<Integer>) null)).getMessage()
                .contains("'s'"));

        // One millisecond expressed in a finer unit is accepted.
        try (Stream<Integer> ticks = Stream.interval(0, 1000, TimeUnit.MICROSECONDS, () -> 7)) {
            assertEquals(Arrays.asList(7, 7), ticks.limit(2).toList());
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // parallelConcat(streams): no change in this round (see the report, OPEN item G05-O1); the reviewed contract - every
    // element once, each input in its own order, every input closed exactly once - is pinned here.
    // ---------------------------------------------------------------------------------------------------------------

    private static List<Stream<Integer>> sources(final int n, final int size, final AtomicInteger[] closes) {
        final List<Stream<Integer>> streams = new ArrayList<>();

        for (int i = 0; i < n; i++) {
            final int src = i;
            closes[i] = new AtomicInteger();
            streams.add(IntStream.range(0, size).mapToObj(x -> src * 1000 + x).onClose(closes[i]::incrementAndGet));
        }

        return streams;
    }

    private static void assertEachSourceInOrder(final List<Integer> elements) {
        final Map<Integer, Integer> next = new HashMap<>();

        for (final Integer e : elements) {
            final int src = e / 1000;
            assertEquals(next.getOrDefault(src, 0).intValue(), e % 1000, "encounter order of source " + src);
            next.merge(src, 1, Integer::sum);
        }
    }

    @Test
    public void testParallelConcatStreams_resultsAndClosing() {
        for (int threads = 1; threads <= 4; threads++) {
            final AtomicInteger[] closes = new AtomicInteger[5];
            final List<Integer> all = Stream.parallelConcat(sources(5, 50, closes), threads, 3).toList();

            assertEquals(250, all.size());
            assertEachSourceInOrder(all);

            for (final AtomicInteger c : closes) {
                assertEquals(1, c.get());
            }
        }

        // An early end closes every input, read or not.
        final AtomicInteger[] closes = new AtomicInteger[6];
        final List<Integer> some = Stream.parallelConcat(sources(6, 100, closes), 2, 4).limit(7).toList();
        assertEquals(7, some.size());
        assertEachSourceInOrder(some);

        for (final AtomicInteger c : closes) {
            assertEquals(1, c.get());
        }

        // null inputs are empty, null elements are kept, and the varargs form reads everything.
        final List<Integer> withNulls = Stream.parallelConcat(Stream.of(1, null), null, Stream.of(2)).toList();
        assertEquals(3, withNulls.size());
        assertTrue(withNulls.containsAll(Arrays.asList(1, 2, null)));

        // A failing input fails the traversal with its own exception, and the inputs are closed. One reading thread: the
        // two inputs before the failing one have been read to the end, and closed, by the time it fails.
        final AtomicInteger[] closes2 = new AtomicInteger[2];
        final List<Stream<Integer>> streams = sources(2, 10, closes2);
        final AtomicInteger failingClosed = new AtomicInteger();
        streams.add(Stream.of(1, 2, 3).map((Function<Integer, Integer>) x -> {
            throw new IllegalStateException("boom");
        }).onClose(failingClosed::incrementAndGet));

        assertEquals("boom", assertThrows(IllegalStateException.class, () -> Stream.parallelConcat(streams, 1, 2).toList()).getMessage());
        assertEquals(1, failingClosed.get());
        assertEquals(1, closes2[0].get());
        assertEquals(1, closes2[1].get());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // G05-5/6: the n-ary char/byte zips (statements aligned with the other primitive types) and the documented
    // null handling of the char/byte/short array and stream zips.
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testZipCollectionOfCharAndByteStreams_hasNextIsIdempotent() {
        final Iterator<String> chars = Stream.zip(Arrays.asList(CharStream.of('a', 'b'), CharStream.of('x', 'y', 'z')), String::new).iterator();

        assertTrue(chars.hasNext());
        assertTrue(chars.hasNext());
        assertEquals("ax", chars.next());
        assertEquals("by", chars.next());
        assertFalse(chars.hasNext());
        assertFalse(chars.hasNext());
        assertThrows(NoSuchElementException.class, chars::next);

        final Iterator<Integer> bytes = Stream.zip(Arrays.asList(ByteStream.of((byte) 1, (byte) 2), ByteStream.of((byte) 10)), b -> b[0] + b[1]).iterator();

        assertTrue(bytes.hasNext());
        assertTrue(bytes.hasNext());
        assertEquals(11, bytes.next().intValue());
        assertFalse(bytes.hasNext());
        assertFalse(bytes.hasNext());
        assertThrows(NoSuchElementException.class, bytes::next);

        // Padded n-ary char zip: an empty or null collection needs empty or null defaults.
        assertEquals(0, Stream.zip((List<CharStream>) null, (char[]) null, String::new).count());
        assertEquals(0, Stream.zip(new ArrayList<CharStream>(), new char[0], String::new).count());
        assertThrows(IllegalArgumentException.class, () -> Stream.zip(new ArrayList<CharStream>(), new char[] { '0' }, String::new));
        assertEquals(Arrays.asList("ax", "by", "0z"),
                Stream.zip(Arrays.asList(CharStream.of('a', 'b'), CharStream.of('x', 'y', 'z')), new char[] { '0', '1' }, String::new).toList());
    }

    @Test
    public void testZipOfCharByteShort_nullArraysAndStreamsAreEmpty() {
        final char[] chars = { 'a', 'b' };
        final byte[] bytes = { 1, 2 };
        final short[] shorts = { 1, 2 };

        assertEquals(0, Stream.zip((char[]) null, chars, (x, y) -> "" + x + y).count());
        assertEquals(0, Stream.zip(chars, chars, (char[]) null, (x, y, z) -> "" + x + y + z).count());
        assertEquals(Arrays.asList("0a", "0b"), Stream.zip((char[]) null, chars, '0', '1', (x, y) -> "" + x + y).toList());
        assertEquals(Arrays.asList("a12", "b12"), Stream.zip(chars, null, null, '0', '1', '2', (x, y, z) -> "" + x + y + z).toList());
        assertEquals(0, Stream.zip((CharStream) null, CharStream.of(chars), (x, y) -> "" + x + y).count());
        assertEquals(0, Stream.zip(CharStream.of(chars), CharStream.of(chars), (CharStream) null, (x, y, z) -> "" + x + y + z).count());
        assertEquals(Arrays.asList("a1", "b1"), Stream.zip(CharStream.of(chars), null, '0', '1', (x, y) -> "" + x + y).toList());
        assertEquals(Arrays.asList("0a2", "0b2"), Stream.zip(null, CharStream.of(chars), null, '0', '1', '2', (x, y, z) -> "" + x + y + z).toList());

        assertEquals(0, Stream.zip((byte[]) null, bytes, (x, y) -> x + y).count());
        assertEquals(0, Stream.zip(bytes, bytes, (byte[]) null, (x, y, z) -> x + y + z).count());
        assertEquals(Arrays.asList(8, 9), Stream.zip((byte[]) null, bytes, (byte) 7, (byte) 0, (x, y) -> x + y).toList());
        assertEquals(Arrays.asList(4, 5), Stream.zip(bytes, null, null, (byte) 0, (byte) 1, (byte) 2, (x, y, z) -> x + y + z).toList());
        assertEquals(0, Stream.zip((ByteStream) null, ByteStream.of(bytes), (x, y) -> x + y).count());
        assertEquals(0, Stream.zip(ByteStream.of(bytes), ByteStream.of(bytes), (ByteStream) null, (x, y, z) -> x + y + z).count());
        assertEquals(Arrays.asList(8, 9), Stream.zip((ByteStream) null, ByteStream.of(bytes), (byte) 7, (byte) 0, (x, y) -> x + y).toList());
        assertEquals(Arrays.asList(4, 5), Stream.zip(ByteStream.of(bytes), null, null, (byte) 0, (byte) 1, (byte) 2, (x, y, z) -> x + y + z).toList());

        assertEquals(0, Stream.zip((short[]) null, shorts, (x, y) -> x + y).count());
        assertEquals(0, Stream.zip(shorts, shorts, (short[]) null, (x, y, z) -> x + y + z).count());
        assertEquals(Arrays.asList(8, 9), Stream.zip((short[]) null, shorts, (short) 7, (short) 0, (x, y) -> x + y).toList());
        assertEquals(Arrays.asList(4, 5), Stream.zip(shorts, null, null, (short) 0, (short) 1, (short) 2, (x, y, z) -> x + y + z).toList());
        assertEquals(0, Stream.zip((ShortStream) null, ShortStream.of(shorts), (x, y) -> x + y).count());
        assertEquals(0, Stream.zip(ShortStream.of(shorts), ShortStream.of(shorts), (ShortStream) null, (x, y, z) -> x + y + z).count());
        assertEquals(Arrays.asList(8, 9), Stream.zip((ShortStream) null, ShortStream.of(shorts), (short) 7, (short) 0, (x, y) -> x + y).toList());
        assertEquals(Arrays.asList(4, 5), Stream.zip(ShortStream.of(shorts), null, null, (short) 0, (short) 1, (short) 2, (x, y, z) -> x + y + z).toList());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // G05-7: iterate(init, Predicate, f): documented - nothing is invoked again once the predicate has returned false.
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testIteratePredicate_nothingIsInvokedAfterThePredicateReturnedFalse() {
        final AtomicInteger tests = new AtomicInteger();
        final AtomicInteger applies = new AtomicInteger();

        final Iterator<Integer> iter = Stream.iterate(1, x -> {
            tests.incrementAndGet();
            return x < 3;
        }, x -> {
            applies.incrementAndGet();
            return x + 1;
        }).iterator();

        final List<Integer> elements = new ArrayList<>();

        while (iter.hasNext()) {
            elements.add(iter.next());
        }

        assertEquals(Arrays.asList(1, 2), elements);
        assertEquals(3, tests.get());
        assertEquals(2, applies.get());

        assertFalse(iter.hasNext());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(3, tests.get());
        assertEquals(2, applies.get());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // G05-8 (sibling hint S9): concat(streams)/append/prepend: count() and toList()/toArray() take array-backed inputs
    // in one step. A performance change: the results, the order in which the inputs are closed and the
    // close-from-a-callback behaviour are the element-wise ones, so these tests pass on the base too.
    // ---------------------------------------------------------------------------------------------------------------

    private static Stream<Integer> mixedConcat(final List<String> closeLog) {
        return Stream.concat(Stream.of(1, 2, 3).onClose(() -> closeLog.add("array")), null, Stream.of(new Integer[0]).onClose(() -> closeLog.add("empty")),
                Stream.of(Arrays.asList(4, 5)).onClose(() -> closeLog.add("collection")), Stream.of(6, 7).map(i -> i).onClose(() -> closeLog.add("mapped")),
                Stream.of(8).onClose(() -> closeLog.add("last")));
    }

    @Test
    public void testConcatOfStreams_bulkTerminalsReturnTheElementWiseResult() {
        final List<Integer> expected = Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8);
        final List<String> expectedCloseOrder = Arrays.asList("array", "empty", "collection", "mapped", "last");

        for (int terminal = 0; terminal < 6; terminal++) {
            final List<String> closeLog = new ArrayList<>();
            final Stream<Integer> concat = mixedConcat(closeLog);

            switch (terminal) {
                case 0:
                    assertEquals(expected, Arrays.asList(concat.toArray()));
                    break;
                case 1:
                    assertEquals(expected, concat.toList());
                    break;
                case 2:
                    assertEquals(8, concat.count());
                    break;
                case 3:
                    assertEquals(expected, Arrays.asList(concat.toArray(Integer[]::new)));
                    break;
                case 4: {
                    final List<Integer> elementWise = new ArrayList<>(); // the element-wise reference
                    concat.forEach(elementWise::add);
                    assertEquals(expected, elementWise);
                    break;
                }
                default:
                    assertEquals(36, concat.mapToInt(Integer::intValue).sum());
                    break;
            }

            assertEquals(expectedCloseOrder, closeLog, "terminal " + terminal);
        }

        // after next() calls (and a pending hasNext()), the bulk call returns exactly the remainder
        for (int consumed = 0; consumed <= expected.size(); consumed++) {
            final List<Integer> rest = expected.subList(consumed, expected.size());

            for (int mode = 0; mode < 8; mode++) {
                final List<String> closeLog = new ArrayList<>();
                final Stream<Integer> concat = mixedConcat(closeLog);
                final ObjIteratorEx<Integer> iter = concat.iteratorEx();

                for (int k = 0; k < consumed; k++) {
                    assertEquals(expected.get(k), iter.next());
                }

                if (mode >= 4) {
                    assertEquals(consumed < expected.size(), iter.hasNext());
                }

                switch (mode % 4) {
                    case 0:
                        assertEquals(rest, Arrays.asList(iter.toArray()), "consumed " + consumed);
                        break;
                    case 1:
                        assertEquals(rest, iter.toList(), "consumed " + consumed);
                        break;
                    case 2:
                        assertEquals(rest, Arrays.asList(iter.toArray(new Integer[0])), "consumed " + consumed);
                        break;
                    default:
                        assertEquals(rest.size(), iter.count(), "consumed " + consumed);
                        break;
                }

                assertFalse(iter.hasNext());
                assertEquals(0, iter.count());
                assertEquals(0, iter.toArray().length);
                assertTrue(iter.toList().isEmpty());
                assertThrows(NoSuchElementException.class, iter::next);
                // every input was closed when it was exhausted, the last one included (round 12, D4a; the last one used to be
                // closed with the result)
                assertEquals(expectedCloseOrder, closeLog);
                concat.close();
                assertEquals(expectedCloseOrder, closeLog);
            }
        }

        assertEquals(0, Stream.concat(Stream.<Integer> empty(), null, Stream.of(new Integer[0])).count());
        assertEquals(0, Stream.concat(Stream.<Integer> empty(), Stream.<Integer> empty()).toArray().length);
        assertTrue(Stream.concat(Arrays.asList(Stream.<Integer> empty(), Stream.of(new Integer[0]))).toList().isEmpty());
        // null elements of an array-backed input are kept
        assertEquals(Arrays.asList(1, null, null, 2), Stream.of(1, null).append(Stream.of(null, 2)).toList());
        assertEquals(4, Stream.of(1, null).append(Stream.of(null, 2)).count());
    }

    @Test
    public void testAppendAndPrependChainsOfArrayBackedStreams() {
        final Integer[] a = IntStream.range(0, 1000).boxed().toArray(Integer[]::new);
        final Integer[] b = IntStream.range(1000, 3000).boxed().toArray(Integer[]::new);
        final List<Integer> all = IntStream.range(-2, 3003).boxed().toList();

        assertEquals(all, Arrays.asList(Stream.of(a).append(Stream.of(b)).append(3000, 3001).prepend(-2, -1).append(Stream.of(3002)).toArray()));
        assertEquals(all, Stream.of(a).append(Stream.of(b)).append(3000, 3001).prepend(-2, -1).append(Stream.of(3002)).toList());
        assertEquals(all.size(), Stream.of(a).append(Stream.of(b)).append(3000, 3001).prepend(-2, -1).append(Stream.of(3002)).count());
        assertEquals(all.subList(1500, all.size()),
                Stream.of(a).append(Stream.of(b)).append(3000, 3001).prepend(-2, -1).append(Stream.of(3002)).skip(1500).toList());
        assertEquals(all.size() - 2999, Stream.of(a).append(Stream.of(b)).append(3000, 3001).prepend(-2, -1).append(Stream.of(3002)).skip(2999).count());
        assertEquals(all.subList(0, 7), Stream.of(a).append(Stream.of(b)).prepend(Stream.of(-2, -1)).limit(7).toList());
        assertEquals(all.subList(2, 3002), Stream.concat(Stream.of(a), Stream.of(b)).toList());
        assertEquals(3000, Stream.of(a).prepend(Stream.of(b)).count());

        // a nested concat with a stage behind it, an iterator-backed input and a parallel receiver
        assertEquals(Arrays.asList(2, 3, 4, 5, 6), Stream.of(1, 2).append(Stream.of(3)).map(i -> i + 1).append(Stream.of(Arrays.asList(5, 6))).toList());
        assertEquals(5, Stream.of(1, 2).append(Stream.of(3)).map(i -> i + 1).append(Stream.of(Arrays.asList(5, 6))).count());
        assertEquals(Arrays.asList(1, 2, 3, 4, 5), Stream.of(3, 1).parallel(2).append(Stream.of(5, 2)).append(Stream.of(4)).sorted().toList());
        assertEquals(5, Stream.of(3, 1).parallel(2).append(Stream.of(5, 2)).append(Stream.of(4)).count());

        // the result is a new, growable list / a new array that never shares the array of an input
        final Integer[] source = { 1, 2, 3 };
        final Object[] array = Stream.concat(Stream.of(source)).toArray();
        array[0] = 99;
        final List<Integer> list = Stream.of(source).append(Stream.<Integer> empty()).toList();
        list.set(1, 98);
        list.add(4);
        final List<Integer> nested = Stream.of(source).append(Stream.<Integer> empty()).prepend(Stream.<Integer> empty()).toList();
        nested.set(2, 97);
        nested.add(5);
        final List<Integer> two = Stream.of(source).append(Stream.of(source)).toList();
        two.set(0, 96);
        two.add(6);
        assertEquals(Arrays.asList(1, 2, 3), Arrays.asList(source));
        assertEquals(Arrays.asList(99, 2, 3), Arrays.asList(array));
        assertEquals(Arrays.asList(1, 98, 3, 4), list);
        assertEquals(Arrays.asList(1, 2, 97, 5), nested);
        assertEquals(Arrays.asList(96, 2, 3, 1, 2, 3, 6), two);

        // callbacks of the inputs still run for count() (only array-backed inputs are counted without a traversal)
        final int[] calls = { 0 };
        assertEquals(5, Stream.of(1, 2).onEach(i -> calls[0]++).append(3, 4).append(Stream.of(5).onEach(i -> calls[0]++)).count());
        assertEquals(3, calls[0]);
    }

    @Test
    @SuppressWarnings("unchecked")
    public void testConcatClosedByAnInputCallbackStopsForBulkTerminalsToo() {
        for (int shape = 0; shape < 2; shape++) {
            for (int terminal = 0; terminal < 3; terminal++) {
                final Stream<Integer>[] combined = new Stream[1];
                final List<String> closeLog = new ArrayList<>();
                final Stream<Integer> closing = Stream.of(3, 4, 5).onEach(x -> {
                    if (x == 4) {
                        combined[0].close();
                    }
                }).onClose(() -> closeLog.add("closing"));
                final Stream<Integer> last = Stream.of(6).onClose(() -> closeLog.add("last"));

                combined[0] = shape == 0 ? Stream.concat(Stream.of(1, 2), closing, last) : Stream.of(1, 2).append(closing).append(last);

                // the element whose callback closed the stream is the last one reported; the next input is not opened
                if (terminal == 0) {
                    assertEquals(Arrays.asList(1, 2, 3, 4), Arrays.asList(combined[0].toArray()), "shape " + shape);
                } else if (terminal == 1) {
                    assertEquals(Arrays.asList(1, 2, 3, 4), combined[0].toList(), "shape " + shape);
                } else {
                    assertEquals(4, combined[0].count(), "shape " + shape);
                }

                assertEquals(Arrays.asList("closing", "last"), closeLog, "shape " + shape);
            }

            // closed by a callback that runs inside the input's hasNext() (filter): the element is not reported
            final Stream<Integer>[] filtered = new Stream[1];
            final Stream<Integer> closingFilter = Stream.of(3, 4, 5).filter(x -> {
                if (x == 4) {
                    filtered[0].close();
                }

                return true;
            });
            filtered[0] = shape == 0 ? Stream.concat(Stream.of(1, 2), closingFilter, Stream.of(6)) : Stream.of(1, 2).append(closingFilter).append(Stream.of(6));
            assertEquals(Arrays.asList(1, 2, 3), filtered[0].toList(), "shape " + shape);

            // closed by the close handler of an array-backed input that has just been taken in one step
            final Stream<Integer>[] byHandler = new Stream[1];
            final Stream<Integer> first = Stream.of(1, 2).onClose(() -> byHandler[0].close());
            byHandler[0] = shape == 0 ? Stream.concat(first, Stream.of(3)) : first.append(Stream.of(3));
            assertEquals(Arrays.asList(1, 2), byHandler[0].toList(), "shape " + shape);
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // G05-9 (from g06): the zips of primitive streams document what happens to the other inputs when one of them is
    // already closed: the inputs before it have been opened and are closed, the ones after it are left untouched.
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testZipOfPrimitiveStreams_aClosedInputClosesOnlyTheInputsBeforeIt() {
        { // char, two streams: b closed -> a is closed as well; a closed -> b is untouched
            final List<String> log = new ArrayList<>();
            final CharStream a = CharStream.of('a').onClose(() -> log.add("a"));
            final CharStream b = CharStream.of('b').onClose(() -> log.add("b"));
            b.close();
            assertThrows(IllegalStateException.class, () -> Stream.zip(a, b, (x, y) -> "" + x + y));
            assertEquals(Arrays.asList("b", "a"), log);

            final CharStream a2 = CharStream.of('a').onClose(() -> log.add("a2"));
            final CharStream b2 = CharStream.of('b').onClose(() -> log.add("b2"));
            a2.close();
            assertThrows(IllegalStateException.class, () -> Stream.zip(a2, b2, '0', '1', (x, y) -> "" + x + y));
            assertEquals(Arrays.asList("b", "a", "a2"), log);
            assertEquals(1, b2.count());
        }

        { // byte, three streams with defaults: b closed -> a closed, c untouched
            final List<String> log = new ArrayList<>();
            final ByteStream a = ByteStream.of((byte) 1).onClose(() -> log.add("a"));
            final ByteStream b = ByteStream.of((byte) 2).onClose(() -> log.add("b"));
            final ByteStream c = ByteStream.of((byte) 3).onClose(() -> log.add("c"));
            b.close();
            assertThrows(IllegalStateException.class, () -> Stream.zip(a, b, c, (byte) 0, (byte) 0, (byte) 0, (x, y, z) -> x + y + z));
            assertEquals(Arrays.asList("b", "a"), log);
            assertEquals(1, c.count());
        }

        { // short, a collection: the stream before the closed one is closed, the one after it is untouched
            final List<String> log = new ArrayList<>();
            final ShortStream a = ShortStream.of((short) 1).onClose(() -> log.add("a"));
            final ShortStream b = ShortStream.of((short) 2).onClose(() -> log.add("b"));
            final ShortStream c = ShortStream.of((short) 3).onClose(() -> log.add("c"));
            b.close();
            assertThrows(IllegalStateException.class, () -> Stream.zip(Arrays.asList(a, b, c), s -> s[0] + s[1] + s[2]));
            assertEquals(Arrays.asList("b", "a"), log);
            assertEquals(1, c.count());
        }

        { // int, three streams and a collection with defaults
            final List<String> log = new ArrayList<>();
            final IntStream a = IntStream.of(1).onClose(() -> log.add("a"));
            final IntStream b = IntStream.of(2).onClose(() -> log.add("b"));
            final IntStream c = IntStream.of(3).onClose(() -> log.add("c"));
            c.close();
            assertThrows(IllegalStateException.class, () -> Stream.zip(a, b, c, (x, y, z) -> x + y + z));
            assertEquals(Arrays.asList("c", "a", "b"), log);

            final IntStream d = IntStream.of(1).onClose(() -> log.add("d"));
            final IntStream e = IntStream.of(2).onClose(() -> log.add("e"));
            final IntStream f = IntStream.of(3).onClose(() -> log.add("f"));
            e.close();
            assertThrows(IllegalStateException.class, () -> Stream.zip(Arrays.asList(d, e, f), new int[] { 0, 0, 0 }, s -> s[0] + s[1] + s[2]));
            assertEquals(Arrays.asList("c", "a", "b", "e", "d"), log);
            assertEquals(1, f.count());
        }

        { // long, two streams
            final List<String> log = new ArrayList<>();
            final LongStream a = LongStream.of(1L).onClose(() -> log.add("a"));
            final LongStream b = LongStream.of(2L).onClose(() -> log.add("b"));
            b.close();
            assertThrows(IllegalStateException.class, () -> Stream.zip(a, b, (x, y) -> x + y));
            assertEquals(Arrays.asList("b", "a"), log);

            final LongStream a2 = LongStream.of(1L).onClose(() -> log.add("a2"));
            final LongStream b2 = LongStream.of(2L).onClose(() -> log.add("b2"));
            a2.close();
            assertThrows(IllegalStateException.class, () -> Stream.zip(a2, b2, (x, y) -> x + y));
            assertEquals(Arrays.asList("b", "a", "a2"), log);
            assertEquals(1, b2.count());
        }
    }
}
