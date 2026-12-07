package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.util.Seq;
import com.landawn.abacus.util.Throwables;

/**
 * Deep review 2026-11-30, round 5: the one-sided defects of Stream that the Seq / Stream comparison found, items S-2
 * (zip with default values), S-4 and S-5 (ofLines), S-11 and S-12 (defer). Each scenario is checked on Stream and,
 * where a test can see both classes, against Seq, whose behaviour was the target.
 */
public class DeepReview20261130StreamDefectsATest extends TestBase {

    @TempDir
    Path tempDir;

    // ---------------------------------------------------------------------------------------------------------------
    // helpers
    // ---------------------------------------------------------------------------------------------------------------

    /** Seq has no public raw iterator: its package-private iteratorEx() is the counterpart of Stream.iterator(). */
    @SuppressWarnings("unchecked")
    private static <T, E extends Exception> Throwables.Iterator<T, E> seqIterator(final Seq<T, E> seq) throws Exception {
        final Method method = Seq.class.getDeclaredMethod("iteratorEx");
        method.setAccessible(true);

        return (Throwables.Iterator<T, E>) method.invoke(seq);
    }

    @SafeVarargs
    private static <T> Iterator<T> it(final T... a) {
        return new ArrayList<>(Arrays.asList(a)).iterator();
    }

    /** An iterator over {@code list} that counts its hasNext() calls and whose {@code failAtCall}-th one (1-based) throws. */
    private static <T> Iterator<T> countingIterator(final List<T> list, final int failAtCall, final AtomicInteger calls) {
        final Iterator<T> iter = list.iterator();

        return new Iterator<>() {
            @Override
            public boolean hasNext() {
                if (calls.incrementAndGet() == failAtCall) {
                    throw new IllegalStateException("hasNext failed");
                }

                return iter.hasNext();
            }

            @Override
            public T next() {
                return iter.next();
            }
        };
    }

    private static <T> Iterable<T> failingIterable(final List<T> list, final int failAtCall) {
        final AtomicInteger calls = new AtomicInteger();

        return () -> countingIterator(list, failAtCall, calls);
    }

    private static <T> List<T> failingCollection(final List<T> list, final int failAtCall) {
        final AtomicInteger calls = new AtomicInteger();

        return new AbstractList<>() {
            @Override
            public T get(final int index) {
                return list.get(index);
            }

            @Override
            public int size() {
                return list.size();
            }

            @Override
            public Iterator<T> iterator() {
                return countingIterator(list, failAtCall, calls);
            }
        };
    }

    /** next, next (fails), next (retry), next, hasNext: the audit's scenario for an input whose hasNext() throws once. */
    private static String traceOfFour(final Iterator<String> iter) {
        final StringBuilder sb = new StringBuilder();
        sb.append(iter.next());
        assertThrows(IllegalStateException.class, iter::next);
        sb.append(" | failed | ").append(iter.next()).append(" | ").append(iter.next()).append(" | hasNext=").append(iter.hasNext());
        return sb.toString();
    }

    private static List<Integer> range(final int from, final int size) {
        final List<Integer> list = new ArrayList<>();

        for (int i = 0; i < size; i++) {
            list.add(from + i);
        }

        return list;
    }

    /** A reader whose lines are line1, (IOException), line3, end of input. */
    private static final class FailingLineReader extends BufferedReader {
        int readCalls;
        int closeCalls;

        FailingLineReader() {
            super(new StringReader(""));
        }

        @Override
        public String readLine() throws IOException {
            readCalls++;

            if (readCalls == 1) {
                return "line1";
            } else if (readCalls == 2) {
                throw new IOException("io failure");
            } else if (readCalls == 3) {
                return "line3";
            }

            return null;
        }

        @Override
        public void close() throws IOException {
            closeCalls++;
            super.close();
        }
    }

    /** A reader over the given text that counts readLine() and close() calls. */
    private static final class CountingReader extends BufferedReader {
        int readCalls;
        int closeCalls;

        CountingReader(final String text) {
            super(new StringReader(text));
        }

        @Override
        public String readLine() throws IOException {
            readCalls++;
            return super.readLine();
        }

        @Override
        public void close() throws IOException {
            closeCalls++;
            super.close();
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // S-2: zip with default values asks every input before it reads any
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testS2_zip2_failingHasNextOfSecondInputLosesNoElement() throws Exception {
        final Iterator<String> iter = Stream
                .<Integer, Integer, String> zip(it(1, 2, 3), countingIterator(Arrays.asList(10, 20, 30), 2, new AtomicInteger()), -1, -2, (a, b) -> a + ":" + b)
                .iterator();

        // was: 1:10 | failed | 3:20 | -1:30 (element 2 lost, every later pair shifted)
        assertEquals("1:10 | failed | 2:20 | 3:30 | hasNext=false", traceOfFour(iter));

        final Throwables.Iterator<String, Exception> seqIter = seqIterator(Seq.<Integer, Integer, String, Exception> zip(it(1, 2, 3),
                countingIterator(Arrays.asList(10, 20, 30), 2, new AtomicInteger()), -1, -2, (a, b) -> a + ":" + b));
        assertEquals("1:10", seqIter.next());
        assertThrows(IllegalStateException.class, seqIter::next);
        assertEquals("2:20", seqIter.next());
        assertEquals("3:30", seqIter.next());
        assertFalse(seqIter.hasNext());
    }

    @Test
    public void testS2_zip3_failingHasNextOfThirdInputLosesNoElement() throws Exception {
        final Iterator<String> iter = Stream
                .<Integer, Integer, Integer, String> zip(it(1, 2, 3), it(10, 20, 30), countingIterator(Arrays.asList(100, 200, 300), 2, new AtomicInteger()),
                        -1, -2, -3, (a, b, c) -> a + ":" + b + ":" + c)
                .iterator();

        // was: 1:10:100 | failed | 3:30:200 | -1:-2:300
        assertEquals("1:10:100 | failed | 2:20:200 | 3:30:300 | hasNext=false", traceOfFour(iter));

        final Throwables.Iterator<String, Exception> seqIter = seqIterator(Seq.<Integer, Integer, Integer, String, Exception> zip(it(1, 2, 3), it(10, 20, 30),
                countingIterator(Arrays.asList(100, 200, 300), 2, new AtomicInteger()), -1, -2, -3, (a, b, c) -> a + ":" + b + ":" + c));
        assertEquals("1:10:100", seqIter.next());
        assertThrows(IllegalStateException.class, seqIter::next);
        assertEquals("2:20:200", seqIter.next());
        assertEquals("3:30:300", seqIter.next());
        assertFalse(seqIter.hasNext());
    }

    @Test
    public void testS2_zip3_failingHasNextOfSecondInputLosesNoElement() {
        final Iterator<String> iter = Stream
                .<Integer, Integer, Integer, String> zip(it(1, 2, 3), countingIterator(Arrays.asList(10, 20, 30), 2, new AtomicInteger()), it(100, 200, 300),
                        -1, -2, -3, (a, b, c) -> a + ":" + b + ":" + c)
                .iterator();

        assertEquals("1:10:100 | failed | 2:20:200 | 3:30:300 | hasNext=false", traceOfFour(iter));
    }

    @Test
    public void testS2_everyDefaultValueOverloadDelegatesToTheFixedIterators() {
        // Iterable, Stream and the instance zipWith forms all end in the two iterator-based factories.
        assertEquals("1:10 | failed | 2:20 | 3:30 | hasNext=false",
                traceOfFour(Stream
                        .<Integer, Integer, String> zip(Arrays.asList(1, 2, 3), failingIterable(Arrays.asList(10, 20, 30), 2), -1, -2, (a, b) -> a + ":" + b)
                        .iterator()));

        assertEquals("1:10:100 | failed | 2:20:200 | 3:30:300 | hasNext=false", traceOfFour(Stream
                .<Integer, Integer, Integer, String> zip(Arrays.asList(1, 2, 3), Arrays.asList(10, 20, 30), failingIterable(Arrays.asList(100, 200, 300), 2),
                        -1, -2, -3, (a, b, c) -> a + ":" + b + ":" + c)
                .iterator()));

        try (Stream<String> s = Stream.<Integer, Integer, String> zip(Stream.of(it(1, 2, 3)),
                Stream.of(countingIterator(Arrays.asList(10, 20, 30), 2, new AtomicInteger())), -1, -2, (a, b) -> a + ":" + b)) {
            assertEquals("1:10 | failed | 2:20 | 3:30 | hasNext=false", traceOfFour(s.iterator()));
        }

        // an iterator-backed and an array-backed receiver
        try (Stream<String> s = Stream.of(it(1, 2, 3)).zipWith(failingCollection(Arrays.asList(10, 20, 30), 2), -1, -2, (a, b) -> a + ":" + b)) {
            assertEquals("1:10 | failed | 2:20 | 3:30 | hasNext=false", traceOfFour(s.iterator()));
        }

        try (Stream<String> s = Stream.of(1, 2, 3).zipWith(failingCollection(Arrays.asList(10, 20, 30), 2), -1, -2, (a, b) -> a + ":" + b)) {
            assertEquals("1:10 | failed | 2:20 | 3:30 | hasNext=false", traceOfFour(s.iterator()));
        }

        try (Stream<String> s = Stream.of(it(1, 2, 3))
                .zipWith(Stream.of(countingIterator(Arrays.asList(10, 20, 30), 2, new AtomicInteger())), -1, -2, (a, b) -> a + ":" + b)) {
            assertEquals("1:10 | failed | 2:20 | 3:30 | hasNext=false", traceOfFour(s.iterator()));
        }

        try (Stream<String> s = Stream.of(1, 2, 3)
                .zipWith(Arrays.asList(10, 20, 30), failingCollection(Arrays.asList(100, 200, 300), 2), -1, -2, -3, (a, b, c) -> a + ":" + b + ":" + c)) {
            assertEquals("1:10:100 | failed | 2:20:200 | 3:30:300 | hasNext=false", traceOfFour(s.iterator()));
        }
    }

    @Test
    public void testS2_zip2_resultsAndHasNextCallsAreUnchanged() throws Exception {
        for (int lenA = 0; lenA <= 3; lenA++) {
            for (int lenB = 0; lenB <= 3; lenB++) {
                final String label = "lenA=" + lenA + ", lenB=" + lenB;
                final List<String> expected = new ArrayList<>();

                for (int i = 0, n = Math.max(lenA, lenB); i < n; i++) {
                    expected.add((i < lenA ? String.valueOf(1 + i) : "-1") + ":" + (i < lenB ? String.valueOf(10 + i) : "-2"));
                }

                final AtomicInteger callsA = new AtomicInteger();
                final AtomicInteger callsB = new AtomicInteger();
                final Iterator<String> iter = Stream
                        .<Integer, Integer, String> zip(countingIterator(range(1, lenA), -1, callsA), countingIterator(range(10, lenB), -1, callsB), -1, -2,
                                (a, b) -> a + ":" + b)
                        .iterator();
                final List<String> actual = new ArrayList<>();

                while (iter.hasNext()) {
                    actual.add(iter.next());
                }

                assertEquals(expected, actual, label);
                assertThrows(NoSuchElementException.class, iter::next, label);

                final AtomicInteger seqCallsA = new AtomicInteger();
                final AtomicInteger seqCallsB = new AtomicInteger();
                final Throwables.Iterator<String, Exception> seqIter = seqIterator(Seq.<Integer, Integer, String, Exception> zip(
                        countingIterator(range(1, lenA), -1, seqCallsA), countingIterator(range(10, lenB), -1, seqCallsB), -1, -2, (a, b) -> a + ":" + b));
                final List<String> seqActual = new ArrayList<>();

                while (seqIter.hasNext()) {
                    seqActual.add(seqIter.next());
                }

                assertEquals(expected, seqActual, label);
                assertThrows(NoSuchElementException.class, seqIter::next, label);

                // one hasNext() per input and next(): the same number of calls as Seq, and as before the change
                assertEquals(seqCallsA.get(), callsA.get(), label);
                assertEquals(seqCallsB.get(), callsB.get(), label);
            }
        }
    }

    @Test
    public void testS2_zip3_resultsAndHasNextCallsAreUnchanged() throws Exception {
        for (int lenA = 0; lenA <= 2; lenA++) {
            for (int lenB = 0; lenB <= 2; lenB++) {
                for (int lenC = 0; lenC <= 2; lenC++) {
                    final String label = "lenA=" + lenA + ", lenB=" + lenB + ", lenC=" + lenC;
                    final List<String> expected = new ArrayList<>();

                    for (int i = 0, n = Math.max(lenA, Math.max(lenB, lenC)); i < n; i++) {
                        expected.add((i < lenA ? String.valueOf(1 + i) : "-1") + ":" + (i < lenB ? String.valueOf(10 + i) : "-2") + ":"
                                + (i < lenC ? String.valueOf(100 + i) : "-3"));
                    }

                    final AtomicInteger[] calls = { new AtomicInteger(), new AtomicInteger(), new AtomicInteger() };
                    final Iterator<String> iter = Stream
                            .<Integer, Integer, Integer, String> zip(countingIterator(range(1, lenA), -1, calls[0]),
                                    countingIterator(range(10, lenB), -1, calls[1]), countingIterator(range(100, lenC), -1, calls[2]), -1, -2, -3,
                                    (a, b, c) -> a + ":" + b + ":" + c)
                            .iterator();
                    final List<String> actual = new ArrayList<>();

                    while (iter.hasNext()) {
                        actual.add(iter.next());
                    }

                    assertEquals(expected, actual, label);
                    assertThrows(NoSuchElementException.class, iter::next, label);

                    final AtomicInteger[] seqCalls = { new AtomicInteger(), new AtomicInteger(), new AtomicInteger() };
                    final Throwables.Iterator<String, Exception> seqIter = seqIterator(Seq.<Integer, Integer, Integer, String, Exception> zip(
                            countingIterator(range(1, lenA), -1, seqCalls[0]), countingIterator(range(10, lenB), -1, seqCalls[1]),
                            countingIterator(range(100, lenC), -1, seqCalls[2]), -1, -2, -3, (a, b, c) -> a + ":" + b + ":" + c));
                    final List<String> seqActual = new ArrayList<>();

                    while (seqIter.hasNext()) {
                        seqActual.add(seqIter.next());
                    }

                    assertEquals(expected, seqActual, label);
                    assertThrows(NoSuchElementException.class, seqIter::next, label);

                    for (int i = 0; i < 3; i++) {
                        assertEquals(seqCalls[i].get(), calls[i].get(), label + ", input " + i);
                    }
                }
            }
        }
    }

    @Test
    public void testS2_zipDefaults_neighbours() {
        // null default values, null inputs and the argument check are as before
        assertEquals(Arrays.asList("1:a", "null:b"), Stream.<Integer, String, String> zip(it(1), it("a", "b"), null, null, (a, b) -> a + ":" + b).toList());
        assertEquals(Arrays.asList("-1:a"), Stream.<Integer, String, String> zip((Iterator<Integer>) null, it("a"), -1, "z", (a, b) -> a + ":" + b).toList());
        assertEquals(Arrays.asList("1:z"), Stream.<Integer, String, String> zip(it(1), (Iterator<String>) null, -1, "z", (a, b) -> a + ":" + b).toList());
        assertEquals(
                Arrays.asList("1:z:null", "-1:z:null"), Stream
                        .<Integer, String, String, String> zip(it(1), (Iterator<String>) null, it((String) null, (String) null), -1, "z", "c",
                                (a, b, c) -> a + ":" + b + ":" + c)
                        .toList());
        assertThrows(IllegalArgumentException.class,
                () -> Stream.<Integer, String, String> zip(it(1), it("a"), -1, "z", (java.util.function.BiFunction<Integer, String, String>) null));
        assertEquals(Arrays.asList("Alice: 95", "Bob: 87", "Unknown: 92"),
                Stream.zip(new String[] { "Alice", "Bob" }, new Integer[] { 95, 87, 92 }, "Unknown", 0, (name, score) -> name + ": " + score).toList());

        // a zip function that throws is not retried into a lost element either: both inputs were read (as before, and as Seq)
        final AtomicInteger n = new AtomicInteger();
        final Iterator<String> iter = Stream.<Integer, Integer, String> zip(it(1, 2, 3), it(10, 20, 30), -1, -2, (a, b) -> {
            if (n.incrementAndGet() == 2) {
                throw new IllegalStateException("zip failed");
            }

            return a + ":" + b;
        }).iterator();
        assertEquals("1:10", iter.next());
        assertThrows(IllegalStateException.class, iter::next);
        assertEquals("3:30", iter.next());
        assertFalse(iter.hasNext());
    }

    @Test
    public void testS2_sameIteratorForTwoArgumentsIsNotSupported() {
        // deep review 2026-11-30 (round 8, Z-1): Stream.zip reads in the r169 order again and completes an interrupted
        // pair on the next call instead of asking every input first, so a shared source is read alternately, as in r169.
        // Seq still asks every input before reading any and over-reads it.
        final Iterator<Integer> shared = it(1, 2, 3);
        assertEquals(Arrays.asList("1:2", "3:-2"), Stream.<Integer, Integer, String> zip(shared, shared, -1, -2, (a, b) -> a + ":" + b).toList());

        final Iterator<Integer> sharedForSeq = it(1, 2, 3);
        assertThrows(NoSuchElementException.class,
                () -> Seq.<Integer, Integer, String, Exception> zip(sharedForSeq, sharedForSeq, -1, -2, (a, b) -> a + ":" + b).toList());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // S-4: ofLines - a failed read is not the end of the input
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testS4_ofLines_retryAfterReadFailureReadsOn() throws Exception {
        final FailingLineReader reader = new FailingLineReader();
        final Stream<String> stream = Stream.ofLines(reader);
        final Iterator<String> iter = stream.iterator();

        assertEquals("line1", iter.next());

        final UncheckedIOException failure = assertThrows(UncheckedIOException.class, iter::hasNext);
        assertInstanceOf(IOException.class, failure.getCause());
        assertEquals("io failure", failure.getCause().getMessage());

        // was: false - a clean end of a silently truncated input
        assertTrue(iter.hasNext());
        assertEquals("line3", iter.next());
        assertFalse(iter.hasNext());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(4, reader.readCalls); // the end of the input is still latched: not asked again
        assertEquals(0, reader.closeCalls); // ofLines(reader): the caller owns the reader

        stream.close();
        assertEquals(0, reader.closeCalls);

        final Throwables.Iterator<String, IOException> seqIter = seqIterator(Seq.ofLines(new FailingLineReader()));
        assertEquals("line1", seqIter.next());
        assertThrows(IOException.class, seqIter::hasNext);
        assertTrue(seqIter.hasNext());
        assertEquals("line3", seqIter.next());
        assertFalse(seqIter.hasNext());
    }

    @Test
    public void testS4_ofLines_nextAfterReadFailureReadsOn() {
        final FailingLineReader reader = new FailingLineReader();

        try (Stream<String> stream = Stream.ofLines(reader, true)) {
            final Iterator<String> iter = stream.iterator();

            assertEquals("line1", iter.next());
            assertThrows(UncheckedIOException.class, iter::next);
            assertEquals(0, reader.closeCalls); // not closed by the failure ...
            assertEquals("line3", iter.next()); // was: NoSuchElementException
            assertFalse(iter.hasNext());
        }

        assertEquals(1, reader.closeCalls); // ... but by the stream's close handler
    }

    @Test
    public void testS4_ofLines_terminalOperationStillFailsAndClosesTheReader() {
        final FailingLineReader reader = new FailingLineReader();

        final UncheckedIOException failure = assertThrows(UncheckedIOException.class, () -> Stream.ofLines(reader, true).toList());
        assertEquals("io failure", failure.getCause().getMessage());
        assertEquals(2, reader.readCalls); // the terminal operation does not retry
        assertEquals(1, reader.closeCalls);

        final FailingLineReader callerOwned = new FailingLineReader();
        assertThrows(UncheckedIOException.class, () -> Stream.ofLines(callerOwned).count());
        assertEquals(0, callerOwned.closeCalls);
    }

    @Test
    public void testS4_ofLines_fileIsReleasedAtEndOfInputAndByClose() throws Exception {
        final File file = Files.write(tempDir.resolve("s4-lines.txt"), Arrays.asList("a", "b"), StandardCharsets.UTF_8).toFile().getAbsoluteFile();

        // at the end of the input, as before: nothing is left open even if the stream is never closed
        final Stream<String> stream = Stream.ofLines(file);
        final Iterator<String> iter = stream.iterator();
        final List<String> lines = new ArrayList<>();

        while (iter.hasNext()) {
            lines.add(iter.next());
        }

        assertEquals(Arrays.asList("a", "b"), lines);
        assertFalse(iter.hasNext());
        stream.close();
        assertFalse(iter.hasNext());

        // closed in the middle: the reader is closed by the close handler, and the iterator is stopped
        final Stream<String> partial = Stream.ofLines(file.toPath(), StandardCharsets.UTF_8);
        final Iterator<String> partialIter = partial.iterator();
        assertEquals("a", partialIter.next());
        partial.close();
        assertFalse(partialIter.hasNext());

        assertEquals(Arrays.asList("a", "b"), Stream.ofLines(file).toList());
        assertEquals(2, Stream.ofLines(file.toPath()).count());
        Files.delete(file.toPath()); // fails on Windows if one of the readers above were still open
        assertFalse(file.exists());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // S-5: ofLines(reader, false) - close() ends the traversal, the reader stays open
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testS5_ofLinesCallerOwnedReader_closeStopsAnIteratorObtainedBefore() throws Exception {
        for (final boolean explicitFalse : new boolean[] { true, false }) {
            final CountingReader reader = new CountingReader("x\ny\nz");
            final Stream<String> stream = explicitFalse ? Stream.ofLines(reader, false) : Stream.ofLines(reader);
            final Iterator<String> iter = stream.iterator();

            assertEquals("x", iter.next());
            stream.close();

            assertFalse(iter.hasNext()); // was: true
            assertThrows(NoSuchElementException.class, iter::next); // was: "y"
            assertEquals(1, reader.readCalls); // nothing was read after close()
            assertEquals(0, reader.closeCalls); // the caller's reader is NOT closed
            assertEquals("y", reader.readLine()); // ... and still usable
        }

        final Seq<String, IOException> seq = Seq.ofLines(new StringReader("x\ny\nz"), false);
        final Throwables.Iterator<String, IOException> seqIter = seqIterator(seq);
        assertEquals("x", seqIter.next());
        seq.close();
        assertFalse(seqIter.hasNext());
    }

    @Test
    public void testS5_ofLinesCallerOwnedReader_iteratorFirstAskedAfterCloseReadsNothing() throws Exception {
        final CountingReader reader = new CountingReader("x\ny\nz");
        final Stream<String> stream = Stream.ofLines(reader, false);
        final Iterator<String> iter = stream.iterator();

        stream.close();

        assertFalse(iter.hasNext()); // was: true
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(0, reader.readCalls);
        assertEquals(0, reader.closeCalls);

        final Seq<String, IOException> seq = Seq.ofLines(new StringReader("x\ny\nz"), false);
        final Throwables.Iterator<String, IOException> seqIter = seqIterator(seq);
        seq.close();
        assertFalse(seqIter.hasNext());
    }

    @Test
    public void testS5_ofLinesCallerOwnedReader_terminalOperationsLeaveTheReaderOpen() throws Exception {
        final CountingReader reader = new CountingReader("x\ny\nz");

        assertEquals(Arrays.asList("x"), Stream.ofLines(reader, false).limit(1).toList());
        assertEquals(0, reader.closeCalls);
        assertEquals("y", reader.readLine());

        final CountingReader untouched = new CountingReader("x\ny");
        Stream.ofLines(untouched).close();
        assertEquals(Arrays.asList(), Stream.ofLines(untouched).limit(0).toList());
        assertEquals(0, untouched.readCalls);
        assertEquals(0, untouched.closeCalls);
        assertEquals(Arrays.asList("x", "y"), Stream.ofLines(untouched).toList()); // a new stream over the same reader works
        assertEquals(0, untouched.closeCalls);

        // an onClose handler of the caller still runs, once
        final AtomicInteger closed = new AtomicInteger();
        assertEquals(2, Stream.ofLines(new StringReader("x\ny")).onClose(closed::incrementAndGet).count());
        assertEquals(1, closed.get());
    }

    @Test
    public void testS5_ofLinesStreamOwnedReader_isUnchanged() {
        final CountingReader reader = new CountingReader("x\ny\nz");
        final Stream<String> stream = Stream.ofLines(reader, true);
        final Iterator<String> iter = stream.iterator();

        assertEquals("x", iter.next());
        stream.close();
        stream.close();

        assertFalse(iter.hasNext());
        assertEquals(1, reader.closeCalls);

        final CountingReader untraversed = new CountingReader("x");
        Stream.ofLines(untraversed, true).close();
        assertEquals(0, untraversed.readCalls);
        assertEquals(1, untraversed.closeCalls);

        assertThrows(IllegalArgumentException.class, () -> Stream.ofLines((Reader) null, false));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // S-11: defer - closing an untraversed deferred stream does not call the supplier
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testS11_defer_closeWithoutTraversalDoesNotCallTheSupplier() throws Exception {
        final List<String> log = new ArrayList<>();
        final Stream<Integer> stream = Stream.defer(() -> {
            log.add("supplier called");
            return Stream.of(it(1, 2)).onClose(() -> log.add("supplied closed"));
        });

        stream.close();
        stream.close();

        assertEquals(Arrays.asList(), log); // was: [supplier called, supplied closed]
        assertThrows(IllegalStateException.class, stream::toList); // a closed stream, as any other

        final List<String> seqLog = new ArrayList<>();
        Seq.<Integer, Exception> defer(() -> {
            seqLog.add("supplier called");
            return Seq.<Integer, Exception> of(it(1, 2)).onClose(() -> seqLog.add("supplied closed"));
        }).close();
        assertEquals(Arrays.asList(), seqLog);
    }

    @Test
    public void testS11_defer_terminalOperationThatNeedsNoElementDoesNotCallTheSupplier() {
        final AtomicInteger calls = new AtomicInteger();
        final Supplier<Stream<Integer>> supplier = () -> {
            calls.incrementAndGet();
            return Stream.of(1, 2, 3);
        };

        assertEquals(Arrays.asList(), Stream.defer(supplier).limit(0).toList());
        assertEquals(0, calls.get()); // was: 1

        // derived stages, sequential and parallel, closed before any traversal
        Stream.defer(supplier).map(x -> x + 1).filter(x -> x > 0).close();
        Stream.defer(supplier).parallel().map(x -> x + 1).close();
        Stream.defer(supplier).onClose(() -> {
        }).close();
        assertEquals(0, calls.get());
    }

    @Test
    public void testS11_defer_failingSupplierCannotFailCloseOfAnUntraversedStream() {
        final AtomicInteger calls = new AtomicInteger();
        final AtomicInteger closed = new AtomicInteger();
        final Stream<Integer> stream = Stream.<Integer> defer(() -> {
            calls.incrementAndGet();
            throw new IllegalStateException("supplier failed");
        }).onClose(closed::incrementAndGet);

        stream.close(); // was: IllegalStateException(supplier failed)

        assertEquals(0, calls.get());
        assertEquals(1, closed.get());
    }

    @Test
    public void testS11_defer_traversedStreamIsUnchanged() {
        final List<String> log = new ArrayList<>();
        final Supplier<Stream<Integer>> supplier = () -> {
            log.add("supplier called");
            return Stream.of(it(1, 2, 3)).onClose(() -> log.add("supplied closed"));
        };

        assertEquals(Arrays.asList(1, 2, 3), Stream.defer(supplier).toList());
        assertEquals(Arrays.asList("supplier called", "supplied closed"), log);

        log.clear();
        assertEquals(3, Stream.defer(supplier).count());
        assertEquals(Arrays.asList(3), Stream.defer(supplier).skip(2).toList());
        assertEquals(Arrays.asList(2, 3, 4), Stream.defer(supplier).parallel().map(x -> x + 1).sorted().toList());
        assertEquals(Arrays.asList("supplier called", "supplied closed", "supplier called", "supplied closed", "supplier called", "supplied closed"), log);

        // a null result is an empty stream; a failure is final and is not retried by the close of the terminal operation
        assertEquals(Arrays.asList(), Stream.<Integer> defer(() -> null).toList());

        final AtomicInteger calls = new AtomicInteger();
        final IllegalStateException failure = assertThrows(IllegalStateException.class, () -> Stream.<Integer> defer(() -> {
            throw new IllegalStateException("boom" + calls.incrementAndGet());
        }).toList());
        assertEquals("boom1", failure.getMessage());
        assertEquals(0, failure.getSuppressed().length);
        assertEquals(1, calls.get());

        assertThrows(IllegalArgumentException.class, () -> Stream.defer(null));

        final Stream<Integer>[] self = new Stream[1];
        self[0] = Stream.defer(() -> self[0]);
        assertThrows(IllegalStateException.class, () -> self[0].toList());
    }

    @Test
    public void testS11_entryStreamDefer_isBuiltOnStreamDefer() {
        final AtomicInteger calls = new AtomicInteger();

        EntryStream.defer(() -> {
            calls.incrementAndGet();
            return EntryStream.of("a", 1);
        }).close();
        assertEquals(0, calls.get()); // was: 1

        assertEquals(1, EntryStream.defer(() -> {
            calls.incrementAndGet();
            return EntryStream.of("a", 1);
        }).count());
        assertEquals(1, calls.get());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // S-12: defer - an iterator obtained before close() is stopped by close()
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testS12_defer_closeStopsAPartlyTraversedIterator() throws Exception {
        final AtomicInteger suppliedClosed = new AtomicInteger();
        final Stream<Integer> stream = Stream.defer(() -> Stream.of(it(1, 2, 3)).onClose(suppliedClosed::incrementAndGet));
        final Iterator<Integer> iter = stream.iterator();

        assertEquals(1, iter.next());
        stream.close();

        assertEquals(1, suppliedClosed.get());
        assertFalse(iter.hasNext()); // was: true
        assertFalse(iter.hasNext());

        final Seq<Integer, Exception> seq = Seq.defer(() -> Seq.<Integer, Exception> of(it(1, 2, 3)));
        final Throwables.Iterator<Integer, Exception> seqIter = seqIterator(seq);
        assertEquals(1, seqIter.next());
        seq.close();
        assertFalse(seqIter.hasNext());
    }

    @Test
    public void testS12_defer_iteratorFirstAskedAfterCloseReportsNoElements() throws Exception {
        final AtomicInteger calls = new AtomicInteger();
        final Stream<Integer> stream = Stream.defer(() -> {
            calls.incrementAndGet();
            return Stream.of(it(1, 2, 3));
        });
        final Iterator<Integer> iter = stream.iterator();

        stream.close();

        assertFalse(iter.hasNext()); // was: IllegalStateException("This stream is already terminated.")
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(0, calls.get()); // was: 1

        final AtomicInteger seqCalls = new AtomicInteger();
        final Seq<Integer, Exception> seq = Seq.defer(() -> {
            seqCalls.incrementAndGet();
            return Seq.<Integer, Exception> of(it(1, 2, 3));
        });
        final Throwables.Iterator<Integer, Exception> seqIter = seqIterator(seq);
        seq.close();
        assertFalse(seqIter.hasNext());
        assertEquals(0, seqCalls.get());
    }

    @Test
    public void testS12_defer_bulkReadsOfAStoppedIteratorFindNothing() {
        final Stream<Integer> stream = Stream.defer(() -> Stream.of(it(1, 2, 3, 4)));
        final ObjIteratorEx<Integer> iter = stream.iteratorEx();

        assertEquals(1, iter.next());
        assertTrue(iter.hasNext());
        stream.close();

        // next() is deliberately not checked (no close check in next(), as in flatMap): the reported element is still returned
        assertEquals(2, iter.next());
        assertFalse(iter.hasNext());
        iter.advance(1);
        assertEquals(0, iter.count());
        assertEquals(Arrays.asList(), iter.toList());
        assertArrayEquals(new Object[0], iter.toArray());
        assertArrayEquals(new Integer[0], iter.toArray(new Integer[0]));
        assertEquals(3, iter.next()); // advance(1) was a no-op
    }

    @Test
    public void testS12_defer_cachedSupplierFailureIsRethrownUntilClose() {
        final AtomicInteger calls = new AtomicInteger();
        final Stream<Integer> stream = Stream.defer(() -> {
            throw new IllegalStateException("boom" + calls.incrementAndGet());
        });
        final Iterator<Integer> iter = stream.iterator();

        final IllegalStateException first = assertThrows(IllegalStateException.class, iter::hasNext);
        assertEquals("boom1", first.getMessage());
        assertSame(first, assertThrows(IllegalStateException.class, iter::hasNext)); // cached, not retried

        stream.close();

        assertFalse(iter.hasNext()); // was: IllegalStateException(boom1) again
        assertFalse(iter.hasNext());
        assertEquals(1, calls.get());

        // The same when a terminal operation ran (and failed) the supplier and closed the stream: the close wins over
        // the cached failure, as in Seq.defer.
        final Stream<Integer> failed = Stream.defer(() -> {
            throw new IllegalStateException("boom" + calls.incrementAndGet());
        });
        final Iterator<Integer> kept = failed.iterator();

        assertEquals("boom2", assertThrows(IllegalStateException.class, failed::count).getMessage());
        assertFalse(kept.hasNext());
        assertEquals(2, calls.get());
    }

    @Test
    public void testS12_deferredIterator_stop() {
        DeferredIteratorStop.check();
    }

    // In a class of its own: ObjIteratorEx.DeferredIterator is new in round 5, and with it in a method of the test class
    // itself the whole class could not be verified against a build that does not have it yet.
    private static final class DeferredIteratorStop {
        static void check() {
            // stopped before the first use: the supplier is never invoked by hasNext() or a bulk read
            final AtomicInteger calls = new AtomicInteger();
            final ObjIteratorEx.DeferredIterator<Integer> untouched = ObjIteratorEx.deferEx(() -> {
                calls.incrementAndGet();
                return it(1, 2, 3);
            });

            untouched.stop();
            untouched.stop();
            assertFalse(untouched.hasNext());
            untouched.advance(2);
            assertEquals(0, untouched.count());
            assertEquals(Arrays.asList(), untouched.toList());
            assertEquals(0, untouched.toArray().length);
            assertEquals(0, calls.get());

            // stopped in the middle: nothing is closed, next() is not affected
            final AtomicInteger closed = new AtomicInteger();
            final ObjIteratorEx<Integer> source = new ObjIteratorEx<>() {
                private int next = 1;

                @Override
                public boolean hasNext() {
                    return next <= 3;
                }

                @Override
                public Integer next() {
                    return next++;
                }

                @Override
                public void closeResource() {
                    closed.incrementAndGet();
                }
            };
            final ObjIteratorEx.DeferredIterator<Integer> iter = ObjIteratorEx.deferEx(() -> source);

            assertEquals(1, iter.next());
            iter.stop();
            assertFalse(iter.hasNext());
            assertEquals(0, closed.get());
            assertEquals(2, iter.next());
            iter.closeResource();
            assertEquals(1, closed.get());
        }
    }

    @Test
    public void testS12_publicObjIteratorExDefer_isUnchanged() {
        // Only its creator can stop a deferred iterator; closeResource() of the public factory's iterator still neither
        // invokes the supplier nor ends the traversal.
        final AtomicInteger calls = new AtomicInteger();
        final ObjIteratorEx<Integer> untouched = ObjIteratorEx.defer(() -> {
            calls.incrementAndGet();
            return it(1, 2, 3);
        });

        untouched.closeResource();
        assertEquals(0, calls.get());
        assertTrue(untouched.hasNext());
        assertEquals(1, calls.get());

        final ObjIteratorEx<Integer> iter = ObjIteratorEx.defer(() -> it(1, 2, 3));
        assertEquals(1, iter.next());
        iter.closeResource();
        assertTrue(iter.hasNext());
        assertEquals(Arrays.asList(2, 3), iter.toList());

        assertEquals(3, ObjIteratorEx.defer(() -> it(1, 2, 3)).count());
        assertThrows(IllegalArgumentException.class, () -> ObjIteratorEx.defer(null));
    }
}
