package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.stream.Stream;

/**
 * Tests for round 5 of the deep review 2026-11-30 (one-sided defects found by comparing {@code Seq} with the
 * iterator-backed {@code Stream}), Seq side:
 * <ul>
 * <li>Q-6: {@code Seq.ofLines(..)} closes its reader quietly, so a failing {@code close()} no longer replaces the result
 * of a terminal operation with an {@code UncheckedIOException};</li>
 * <li>Q-8: a {@code cycled()} / {@code cycled(rounds)} iterator that is first pulled after {@code close()} fails with
 * {@code IllegalStateException} instead of reading the closed source;</li>
 * <li>Q-10: {@code ifEmpty} does not ask a source again that has reported its end;</li>
 * <li>Q-13: {@code Seq.defer} remembers a failure of its supplier and forwards the bulk calls to the supplied
 * sequence.</li>
 * </ul>
 */
public class DeepReview20261130SeqDefectsTest extends TestBase {

    @SafeVarargs
    private static <T> Iterator<T> it(final T... a) {
        return new ArrayList<>(Arrays.asList(a)).iterator();
    }

    @SuppressWarnings("unchecked")
    private static <X extends Throwable> RuntimeException sneakyThrow(final Throwable e) throws X {
        throw (X) e;
    }

    // ------------------------------------------------------------------------------------------------------
    // Q-13 defer
    // ------------------------------------------------------------------------------------------------------

    /** An iterator over 0 .. size-1 that records which of its methods the deferred iterator called. */
    private static final class Recording extends Throwables.Iterator<Integer, RuntimeException> {
        private final int size;
        private final boolean failureAtomicAdvance;
        private int cursor = 0;
        int hasNextCalls;
        int nextCalls;
        int advanceCalls;
        int countCalls;
        int toListCalls;
        int toArrayCalls;
        int closeCalls;

        Recording(final int size, final boolean failureAtomicAdvance) {
            this.size = size;
            this.failureAtomicAdvance = failureAtomicAdvance;
        }

        @Override
        boolean supportsFailureAtomicAdvance() {
            return failureAtomicAdvance;
        }

        @Override
        public boolean hasNext() {
            hasNextCalls++;
            return cursor < size;
        }

        @Override
        public Integer next() {
            nextCalls++;

            if (cursor >= size) {
                throw new NoSuchElementException();
            }

            return cursor++;
        }

        @Override
        public void advance(final long n) {
            advanceCalls++;
            cursor = (int) Math.min(size, cursor + Math.max(0, n));
        }

        @Override
        public long count() {
            countCalls++;
            final int ret = size - cursor;
            cursor = size;
            return ret;
        }

        @Override
        public List<Integer> toList() {
            toListCalls++;
            final List<Integer> ret = new ArrayList<>();

            while (cursor < size) {
                ret.add(cursor++);
            }

            return ret;
        }

        @Override
        public Object[] toArray() {
            toArrayCalls++;
            final Object[] ret = new Object[size - cursor];

            for (int i = 0; i < ret.length; i++) {
                ret[i] = cursor++;
            }

            return ret;
        }

        @Override
        protected void closeResourceInternal() {
            closeCalls++;
        }
    }

    @Test
    public void testDefer_supplierFailureIsRememberedAndRethrownOnRetry() {
        final AtomicInteger calls = new AtomicInteger();
        final Seq<Integer, RuntimeException> seq = Seq.defer(() -> {
            throw new IllegalStateException("boom" + calls.incrementAndGet());
        });
        final Throwables.Iterator<Integer, RuntimeException> iter = seq.iteratorEx();

        final IllegalStateException first = assertThrows(IllegalStateException.class, iter::hasNext);
        assertEquals("boom1", first.getMessage());

        // The audit scenario: the retry used to answer false, so the failed sequence looked like an empty one.
        assertSame(first, assertThrows(IllegalStateException.class, iter::hasNext));
        assertSame(first, assertThrows(IllegalStateException.class, iter::next));
        assertSame(first, assertThrows(IllegalStateException.class, iter::count));
        assertSame(first, assertThrows(IllegalStateException.class, () -> iter.advance(1)));
        assertSame(first, assertThrows(IllegalStateException.class, iter::toList));
        assertSame(first, assertThrows(IllegalStateException.class, iter::toArray));
        assertSame(first, assertThrows(IllegalStateException.class, iter::supportsFailureAtomicAdvance));
        iter.advance(0); // a non-positive advance stays a no-op
        assertEquals(1, calls.get());

        // Closed: an iterator obtained before the close reports no further elements (and no failure), as before.
        seq.close();
        assertFalse(iter.hasNext());
        assertEquals(0, iter.count());
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(1, calls.get());
    }

    @Test
    public void testDefer_supplierFailureThroughTheStreamBridgeAndParityWithStream() {
        final AtomicInteger calls = new AtomicInteger();
        final Iterator<Integer> seqIter = Seq.<Integer, RuntimeException> defer(() -> {
            throw new IllegalStateException("boom" + calls.incrementAndGet());
        }).stream().iterator();
        final AtomicInteger streamCalls = new AtomicInteger();
        final Iterator<Integer> streamIter = Stream.<Integer> defer(() -> {
            throw new IllegalStateException("boom" + streamCalls.incrementAndGet());
        }).iterator();

        for (final Iterator<Integer> iter : Arrays.asList(seqIter, streamIter)) {
            final IllegalStateException first = assertThrows(IllegalStateException.class, iter::hasNext);
            assertEquals("boom1", first.getMessage());
            assertSame(first, assertThrows(IllegalStateException.class, iter::hasNext));
            assertSame(first, assertThrows(IllegalStateException.class, iter::next));
        }

        assertEquals(1, calls.get());
        assertEquals(1, streamCalls.get());
    }

    @Test
    public void testDefer_terminalOperationThrowsTheSupplierFailureAndClosesTheSequence() {
        final AtomicInteger calls = new AtomicInteger();
        final Seq<Integer, RuntimeException> seq = Seq.defer(() -> {
            throw new IllegalArgumentException("boom" + calls.incrementAndGet());
        });

        assertEquals("boom1", assertThrows(IllegalArgumentException.class, seq::toList).getMessage());
        // The failed terminal operation closed the sequence: a second one is rejected for that reason.
        assertTrue(assertThrows(IllegalStateException.class, seq::count).getMessage().contains("closed"));
        assertEquals(1, calls.get());
    }

    @Test
    public void testDefer_sneakyCheckedSupplierFailureIsRethrownAsItIs() {
        final IOException failure = new IOException("io");
        final AtomicInteger calls = new AtomicInteger();
        final Seq<Integer, IOException> seq = Seq.defer(() -> {
            calls.incrementAndGet();
            throw DeepReview20261130SeqDefectsTest.<RuntimeException> sneakyThrow(failure);
        });
        final Throwables.Iterator<Integer, IOException> iter = seq.iteratorEx();

        assertSame(failure, assertThrows(IOException.class, iter::hasNext));
        assertSame(failure, assertThrows(IOException.class, iter::hasNext));
        assertSame(failure, assertThrows(IOException.class, iter::next));
        assertEquals(1, calls.get());
        seq.close();
    }

    @Test
    public void testDefer_alreadyClosedSuppliedSequenceIsRejectedOnEveryTraversalCall() {
        final Seq<Integer, RuntimeException> closed = Seq.of(1, 2);
        closed.close();

        final AtomicInteger calls = new AtomicInteger();
        final Seq<Integer, RuntimeException> seq = Seq.defer(() -> {
            calls.incrementAndGet();
            return closed;
        });
        final Throwables.Iterator<Integer, RuntimeException> iter = seq.iteratorEx();

        final IllegalStateException first = assertThrows(IllegalStateException.class, iter::hasNext);
        assertTrue(first.getMessage().contains("closed"), first.getMessage());
        assertSame(first, assertThrows(IllegalStateException.class, iter::hasNext));
        assertEquals(1, calls.get());
        seq.close();
        assertFalse(iter.hasNext());

        assertThrows(IllegalStateException.class, () -> Seq.<Integer, RuntimeException> defer(() -> closed).toList());
    }

    @Test
    public void testDefer_countIsForwardedToTheSuppliedSequence() {
        final Recording source = new Recording(1000, false);

        assertEquals(1000, Seq.<Integer, RuntimeException> defer(() -> Seq.of(source)).count());
        assertEquals(1, source.countCalls);
        assertEquals(0, source.nextCalls); // it used to be walked element by element
        assertEquals(1, source.closeCalls);

        // The audit scenario: 2e8 (here far more) elements counted without walking them.
        assertEquals(4_000_000_000_000L,
                assertTimeoutPreemptively(Duration.ofSeconds(20), () -> Seq.<String, RuntimeException> defer(() -> Seq.repeat("a", 4_000_000_000_000L)).count())
                        .longValue());
    }

    @Test
    public void testDefer_skipIsForwardedAsOneAdvanceOverAFailureAtomicSource() {
        final Recording source = new Recording(1000, true);

        assertEquals(Arrays.asList(997, 998, 999), Seq.<Integer, RuntimeException> defer(() -> Seq.of(source)).skip(997).toList());
        assertEquals(1, source.advanceCalls);
        // deep review 2026-11-30 (round 10, P7): the three elements behind the skipped prefix are read through the
        // source's own toList() (skip(n).toList() forwards it). Was 3 next() calls.
        assertEquals(0, source.nextCalls);

        assertEquals(Arrays.asList("a"), assertTimeoutPreemptively(Duration.ofSeconds(20),
                () -> Seq.<String, RuntimeException> defer(() -> Seq.repeat("a", 4_000_000_000_000L)).skip(3_999_999_999_999L).toList()));
    }

    @Test
    public void testDefer_skipWalksASourceWhoseAdvanceIsNotFailureAtomic() {
        // Unchanged rule of skip(n): the bulk advance is only used when the source says a failed advance loses nothing.
        final Recording source = new Recording(10, false);

        assertEquals(Arrays.asList(7, 8, 9), Seq.<Integer, RuntimeException> defer(() -> Seq.of(source)).skip(7).toList());
        assertEquals(0, source.advanceCalls);
        // deep review 2026-11-30 (round 10, P7): the prefix is still read element by element, the rest through the
        // source's own toList() (skip(n).toList() forwards it). Was 10.
        assertEquals(7, source.nextCalls);
    }

    @Test
    public void testDefer_toListAndToArrayAreForwarded() {
        final Recording forList = new Recording(5, false);
        assertEquals(Arrays.asList(0, 1, 2, 3, 4), Seq.<Integer, RuntimeException> defer(() -> Seq.of(forList)).toList());
        assertEquals(1, forList.toListCalls);
        assertEquals(0, forList.nextCalls);

        final Recording forArray = new Recording(5, false);
        assertArrayEquals(new Object[] { 0, 1, 2, 3, 4 }, Seq.<Integer, RuntimeException> defer(() -> Seq.of(forArray)).toArray());
        assertEquals(1, forArray.toArrayCalls);
        assertEquals(0, forArray.nextCalls);

        assertArrayEquals(new Integer[] { 0, 1, 2 }, Seq.<Integer, RuntimeException> defer(() -> Seq.of(new Recording(3, false))).toArray(Integer[]::new));

        final Throwables.Iterator<Integer, RuntimeException> iter = Seq.<Integer, RuntimeException> defer(() -> Seq.of(1, 2)).iteratorEx();
        final Integer[] big = { 9, 9, 9, 9 };
        assertSame(big, iter.toArray(big));
        assertArrayEquals(new Integer[] { 1, 2, null, 9 }, big);
        assertThrows(IllegalArgumentException.class, () -> iter.toArray((Integer[]) null));
    }

    @Test
    public void testDefer_supplierIsCalledLazilyAndOnlyOnce() {
        final AtomicInteger calls = new AtomicInteger();
        final Seq<Integer, RuntimeException> seq = Seq.defer(() -> {
            calls.incrementAndGet();
            return Seq.of(it(1, 2, 3));
        });
        final Seq<Integer, RuntimeException> mapped = seq.map(i -> i * 10).filter(i -> i > 10);
        assertEquals(0, calls.get());

        final Throwables.Iterator<Integer, RuntimeException> iter = mapped.iteratorEx();
        assertEquals(0, calls.get());
        assertTrue(iter.hasNext());
        assertEquals(1, calls.get());
        assertEquals(20, iter.next().intValue());
        assertEquals(30, iter.next().intValue());
        assertFalse(iter.hasNext());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(1, calls.get());
        mapped.close();

        // next() without hasNext() initializes too.
        final Throwables.Iterator<Integer, RuntimeException> nextOnly = Seq.<Integer, RuntimeException> defer(() -> Seq.of(it(1, 2))).iteratorEx();
        assertEquals(1, nextOnly.next().intValue());
        assertEquals(2, nextOnly.next().intValue());
        assertThrows(NoSuchElementException.class, nextOnly::next);

        assertEquals(Arrays.asList(1, 2, 3), Seq.<Integer, RuntimeException> defer(() -> Seq.of(1, 2, 3)).toList());
        assertEquals(6, Seq.<Integer, RuntimeException> defer(() -> Seq.of(1, 2, 3)).reduce(0, Integer::sum).intValue());
        assertEquals(Collections.emptyList(), Seq.<Integer, RuntimeException> defer(() -> null).toList());
        assertEquals(0, Seq.<Integer, RuntimeException> defer(() -> null).count());
        assertEquals(Collections.emptyList(), Seq.<Integer, RuntimeException> defer(() -> Seq.<Integer, RuntimeException> empty()).toList());
        assertThrows(IllegalArgumentException.class, () -> Seq.defer(null));
    }

    @Test
    public void testDefer_closeWithoutTraversalNeverCallsTheSupplier() {
        final List<String> log = new ArrayList<>();
        final Seq<Integer, RuntimeException> seq = Seq.defer(() -> {
            log.add("supplier");
            return Seq.<Integer, RuntimeException> of(1).onClose(() -> log.add("inner closed"));
        });
        final Throwables.Iterator<Integer, RuntimeException> iter = seq.iteratorEx();

        seq.close();
        seq.close();
        assertEquals(Collections.emptyList(), log);

        // First asked after close: no elements, no exception, and still no supplier call.
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(0, iter.count());
        iter.advance(3);
        assertEquals(Collections.emptyList(), iter.toList());
        assertEquals(0, iter.toArray().length);
        assertFalse(iter.supportsFailureAtomicAdvance());
        assertEquals(Collections.emptyList(), log);

        assertEquals(Collections.emptyList(), Seq.<Integer, RuntimeException> defer(() -> {
            log.add("supplier");
            return Seq.of(1);
        }).limit(0).toList());
        assertEquals(Collections.emptyList(), log);
    }

    @Test
    public void testDefer_suppliedSequenceIsClosedOnceWithTheDeferredOne() {
        final List<String> log = new ArrayList<>();
        final Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> defer(() -> {
            log.add("supplier");
            return Seq.<Integer, RuntimeException> of(it(1, 2, 3)).onClose(() -> log.add("inner closed"));
        }).onClose(() -> log.add("outer closed"));

        assertEquals(Arrays.asList(1, 2, 3), seq.toList());
        seq.close();
        assertEquals(Arrays.asList("supplier", "inner closed", "outer closed"), log);
    }

    @Test
    public void testDefer_suppliedSequenceIsClosedByTheCloseNotByReachingItsEnd() {
        // It was closed as soon as traversal had reached its end, a side effect of the former flatMap; now it is closed
        // with the deferred sequence, as documented and as in Stream.defer.
        final AtomicInteger innerClosed = new AtomicInteger();
        final Seq<Integer, RuntimeException> seq = Seq.defer(() -> Seq.<Integer, RuntimeException> of(it(1)).onClose(innerClosed::incrementAndGet));
        final Throwables.Iterator<Integer, RuntimeException> iter = seq.iteratorEx();

        assertEquals(1, iter.next().intValue());
        assertFalse(iter.hasNext());
        assertEquals(0, innerClosed.get());
        seq.close();
        assertEquals(1, innerClosed.get());
        assertFalse(iter.hasNext());

        final AtomicInteger streamInnerClosed = new AtomicInteger();
        final Stream<Integer> stream = Stream.defer(() -> Stream.of(it(1)).onClose(streamInnerClosed::incrementAndGet));
        final Iterator<Integer> streamIter = stream.iterator();

        assertEquals(1, streamIter.next().intValue());
        assertFalse(streamIter.hasNext());
        assertEquals(0, streamInnerClosed.get());
        stream.close();
        assertEquals(1, streamInnerClosed.get());
    }

    @Test
    public void testDefer_iteratorObtainedBeforeCloseIsStoppedByClose() {
        final AtomicInteger reads = new AtomicInteger();
        final Iterator<Integer> source = new Iterator<>() {
            @Override
            public boolean hasNext() {
                return true;
            }

            @Override
            public Integer next() {
                return reads.incrementAndGet();
            }
        };
        final Seq<Integer, RuntimeException> seq = Seq.defer(() -> Seq.of(source));
        final Throwables.Iterator<Integer, RuntimeException> iter = seq.iteratorEx();

        assertEquals(1, iter.next().intValue());
        assertTrue(iter.hasNext());
        seq.close();

        assertFalse(iter.hasNext());
        assertEquals(0, iter.count());
        iter.advance(5);
        assertEquals(Collections.emptyList(), iter.toList());
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(1, reads.get());
    }

    @Test
    public void testDefer_selfReturningSupplierFailsAndTheFailureIsRemembered() {
        @SuppressWarnings("unchecked")
        final Seq<Integer, RuntimeException>[] self = new Seq[1];
        final AtomicInteger calls = new AtomicInteger();
        self[0] = Seq.defer(() -> {
            calls.incrementAndGet();
            return self[0];
        });
        final Throwables.Iterator<Integer, RuntimeException> iter = self[0].iteratorEx();

        final IllegalStateException first = assertThrows(IllegalStateException.class, iter::hasNext);
        assertTrue(first.getMessage().contains("deferred sequence itself"), first.getMessage());
        assertSame(first, assertThrows(IllegalStateException.class, iter::hasNext));
        assertEquals(1, calls.get());
        self[0].close();
    }

    @Test
    public void testDefer_supplierThatTraversesTheDeferredSequenceFindsItEmpty() {
        // Documented and unchanged: re-entrant initialization is not detected; the inner traversal sees an empty sequence.
        @SuppressWarnings("unchecked")
        final Seq<Integer, RuntimeException>[] self = new Seq[1];
        final List<Object> inner = new ArrayList<>();
        self[0] = Seq.defer(() -> {
            final Throwables.Iterator<Integer, RuntimeException> iter = self[0].iteratorEx();
            inner.add(iter.hasNext());
            inner.add(iter.count());
            inner.add(iter.toList());
            iter.advance(2);
            inner.add(assertThrows(NoSuchElementException.class, iter::next).getClass().getSimpleName());
            return Seq.of(1, 2);
        });

        assertEquals(Arrays.asList(1, 2), self[0].toList());
        assertEquals(Arrays.asList(false, 0L, Collections.emptyList(), "NoSuchElementException"), inner);
    }

    @Test
    public void testDefer_supplierThatClosesTheDeferredSequenceGetsItsResultClosed() {
        @SuppressWarnings("unchecked")
        final Seq<Integer, RuntimeException>[] self = new Seq[1];
        final AtomicInteger innerClosed = new AtomicInteger();
        final AtomicInteger outerClosed = new AtomicInteger();
        self[0] = Seq.<Integer, RuntimeException> defer(() -> {
            self[0].close();
            return Seq.<Integer, RuntimeException> of(1, 2).onClose(innerClosed::incrementAndGet);
        }).onClose(outerClosed::incrementAndGet);
        final Throwables.Iterator<Integer, RuntimeException> iter = self[0].iteratorEx();

        assertFalse(iter.hasNext());
        assertEquals(1, innerClosed.get());
        assertEquals(1, outerClosed.get());
        assertFalse(iter.hasNext());
        assertEquals(1, innerClosed.get());
    }

    @Test
    public void testDefer_bufferedPipelineStillDeliversAndClosesTheSuppliedSequence() throws Exception {
        final AtomicInteger innerClosed = new AtomicInteger();

        final List<Integer> result = assertTimeoutPreemptively(Duration.ofSeconds(30),
                () -> Seq.<Integer, Exception> defer(() -> Seq.<Exception> range(0, 10_000).onClose(innerClosed::incrementAndGet))
                        .buffered(64)
                        .filter(i -> i % 1000 == 0)
                        .toList());

        assertEquals(Arrays.asList(0, 1000, 2000, 3000, 4000, 5000, 6000, 7000, 8000, 9000), result);
        assertEquals(1, innerClosed.get());

        // A short-circuiting consumer closes the pipeline while the producer thread may still be in the supplier.
        for (int i = 0; i < 20; i++) {
            final AtomicInteger closed = new AtomicInteger();
            final AtomicInteger supplied = new AtomicInteger();

            assertTimeoutPreemptively(Duration.ofSeconds(30), () -> Seq.<Integer, Exception> defer(() -> {
                supplied.incrementAndGet();
                return Seq.<Exception> range(0, 1_000_000).onClose(closed::incrementAndGet);
            }).buffered(16).limit(1).toList());

            // Whatever the supplier handed out has been closed once the terminal operation returned or shortly after.
            final long deadline = System.currentTimeMillis() + 20_000;

            while (closed.get() != supplied.get() && System.currentTimeMillis() < deadline) {
                Thread.sleep(1);
            }

            assertEquals(supplied.get(), closed.get());
            assertTrue(supplied.get() <= 1);
        }
    }

    // ------------------------------------------------------------------------------------------------------
    // Q-6 ofLines: a failing close of the reader
    // ------------------------------------------------------------------------------------------------------

    private static final class FailingCloseReader extends BufferedReader {
        private final Exception failure;
        int closeCalls;

        FailingCloseReader(final String text, final Exception failure) {
            super(new StringReader(text));
            this.failure = failure;
        }

        @Override
        public void close() throws IOException {
            closeCalls++;
            super.close();

            if (failure instanceof IOException ioe) {
                throw ioe;
            } else if (failure != null) {
                throw (RuntimeException) failure;
            }
        }
    }

    @Test
    public void testOfLines_failingReaderCloseDoesNotReplaceTheResult() throws IOException {
        final FailingCloseReader reader = new FailingCloseReader("x\ny\nz", new IOException("close failed"));

        // The audit scenario: UncheckedIOException out of a Seq<String, IOException>, and the lines were lost.
        assertEquals(Arrays.asList("x", "y", "z"), Seq.ofLines(reader, true).toList());
        assertEquals(1, reader.closeCalls);

        final FailingCloseReader unchecked = new FailingCloseReader("x\ny", new IllegalStateException("close failed"));
        assertEquals(2, Seq.ofLines(unchecked, true).count());
        assertEquals(1, unchecked.closeCalls);

        // As Stream.ofLines(reader, true).
        final FailingCloseReader forStream = new FailingCloseReader("x\ny\nz", new IOException("close failed"));
        assertEquals(Arrays.asList("x", "y", "z"), Stream.ofLines(forStream, true).toList());
        assertEquals(1, forStream.closeCalls);
    }

    @Test
    public void testOfLines_failingReaderCloseOnAnUntraversedOrPartlyReadSequence() throws IOException {
        final FailingCloseReader untraversed = new FailingCloseReader("x\ny", new IOException("close failed"));
        final Seq<String, IOException> seq = Seq.ofLines(untraversed, true);
        seq.close();
        seq.close();
        assertEquals(1, untraversed.closeCalls);

        final FailingCloseReader partly = new FailingCloseReader("x\ny\nz", new IOException("close failed"));

        try (Seq<String, IOException> lines = Seq.ofLines(partly, true)) {
            assertEquals("x", lines.first().orElseThrow());
        }

        assertEquals(1, partly.closeCalls);

        // A failing close does not hide the failure of the terminal operation either, and is not attached to it.
        final FailingCloseReader failing = new FailingCloseReader("x\ny", new IOException("close failed"));
        final IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class, () -> Seq.ofLines(failing, true).forEach(line -> {
            throw new IllegalArgumentException("consumer");
        }));
        assertEquals("consumer", thrown.getMessage());
        assertEquals(0, thrown.getSuppressed().length);
        assertEquals(1, failing.closeCalls);
    }

    @Test
    public void testOfLines_readerOwnershipIsUnchanged() throws IOException {
        final FailingCloseReader owned = new FailingCloseReader("x\ny", null);
        assertEquals(Arrays.asList("x", "y"), Seq.ofLines(owned, true).toList());
        assertEquals(1, owned.closeCalls);

        // closeReaderWhenStreamIsClosed == false: the caller still owns the reader, failing close or not.
        final FailingCloseReader callerOwned = new FailingCloseReader("x\ny", new IOException("close failed"));
        assertEquals(Arrays.asList("x", "y"), Seq.ofLines(callerOwned, false).toList());
        assertEquals(Arrays.asList("x"), Seq.ofLines((Reader) new FailingCloseReader("x", new IOException("close failed"))).toList());
        assertEquals(0, callerOwned.closeCalls);

        // An iterator obtained before close() reports no further line after it.
        final Seq<String, IOException> seq = Seq.ofLines(new FailingCloseReader("x\ny\nz", new IOException("close failed")), true);
        final Throwables.Iterator<String, IOException> iter = seq.iteratorEx();
        assertEquals("x", iter.next());
        seq.close();
        assertFalse(iter.hasNext());
    }

    @Test
    public void testOfLines_fileAndPathAreReadAndReleased(@TempDir final Path tempDir) throws IOException {
        final Path path = tempDir.resolve("lines.txt");
        Files.write(path, Arrays.asList("a", "b", "c"), StandardCharsets.UTF_8);
        final File file = path.toFile();

        assertEquals(Arrays.asList("a", "b", "c"), Seq.ofLines(file).toList());
        assertEquals(Arrays.asList("a", "b", "c"), Seq.ofLines(file, StandardCharsets.UTF_8).toList());
        assertEquals(Arrays.asList("a", "b", "c"), Seq.ofLines(path).toList());
        assertEquals(Arrays.asList("a"), Seq.ofLines(path, StandardCharsets.UTF_8).limit(1).toList());
        assertEquals(Arrays.asList("a", "b", "c"), Stream.ofLines(path).toList());

        final Seq<String, IOException> open = Seq.ofLines(file);
        final Throwables.Iterator<String, IOException> iter = open.iteratorEx();
        assertEquals("a", iter.next());
        open.close();
        assertFalse(iter.hasNext());

        Seq.ofLines(path).close(); // never opened: nothing to close

        // Every reader was closed: the file can be deleted (it cannot on Windows while a handle is open).
        Files.delete(path);
        assertFalse(Files.exists(path));
        assertThrows(IOException.class, () -> Seq.ofLines(path).toList());
    }

    // ------------------------------------------------------------------------------------------------------
    // Q-8 cycled() / cycled(rounds) first pulled after close
    // ------------------------------------------------------------------------------------------------------

    private static Iterator<Integer> countingSource(final int n, final AtomicInteger calls) {
        return new Iterator<>() {
            private int next = 0;

            @Override
            public boolean hasNext() {
                calls.incrementAndGet();
                return next < n;
            }

            @Override
            public Integer next() {
                calls.incrementAndGet();
                return next++;
            }
        };
    }

    @Test
    public void testCycled_firstPulledAfterCloseIsRejected() {
        final AtomicInteger calls = new AtomicInteger();
        final Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> of(countingSource(3, calls)).cycled();
        final Throwables.Iterator<Integer, RuntimeException> iter = seq.iteratorEx();
        seq.close();

        // The audit scenario: hasNext() answered true and the closed source was read and replayed for ever.
        final IllegalStateException first = assertThrows(IllegalStateException.class, iter::hasNext);
        assertTrue(first.getMessage().contains("closed"), first.getMessage());
        assertThrows(IllegalStateException.class, iter::hasNext); // retries keep failing
        assertThrows(IllegalStateException.class, iter::next);
        assertThrows(IllegalStateException.class, () -> iter.advance(2));
        iter.advance(0);
        assertEquals(0, calls.get());

        // As the iterator-backed Stream.
        final Stream<Integer> stream = Stream.of(it(1, 2, 3)).cycled();
        final Iterator<Integer> streamIter = stream.iterator();
        stream.close();
        assertThrows(IllegalStateException.class, streamIter::hasNext);
        assertThrows(IllegalStateException.class, streamIter::hasNext);
    }

    @Test
    public void testCycledRounds_firstPulledAfterCloseIsRejected() {
        for (final long rounds : new long[] { 2, 3, Long.MAX_VALUE }) {
            final AtomicInteger calls = new AtomicInteger();
            final Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> of(countingSource(3, calls)).cycled(rounds);
            final Throwables.Iterator<Integer, RuntimeException> iter = seq.iteratorEx();
            seq.close();

            assertTrue(assertThrows(IllegalStateException.class, iter::hasNext).getMessage().contains("closed"));
            assertThrows(IllegalStateException.class, iter::hasNext);
            assertThrows(IllegalStateException.class, iter::next);
            assertThrows(IllegalStateException.class, () -> iter.advance(2));
            assertThrows(IllegalStateException.class, iter::count);
            assertThrows(IllegalStateException.class, iter::toList);
            assertThrows(IllegalStateException.class, iter::toArray);
            assertEquals(0, calls.get());
        }

        final Stream<Integer> stream = Stream.of(it(1, 2, 3)).cycled(2);
        final Iterator<Integer> streamIter = stream.iterator();
        stream.close();
        assertThrows(IllegalStateException.class, streamIter::hasNext);
    }

    @Test
    public void testCycled_closeOfTheUpstreamAloneIsRejectedToo() {
        // The check is on the sequence cycled() was called on: closing only that one has the same effect.
        final Seq<Integer, RuntimeException> upstream = Seq.of(it(1, 2, 3));
        final Seq<Integer, RuntimeException> cycled = upstream.cycled(2);
        upstream.close();

        assertThrows(IllegalStateException.class, cycled::toList);
    }

    @Test
    public void testCycled_pulledBeforeCloseIsNotStoppedAndResultsAreUnchanged() {
        // Not stopped by close once it has started, in either class (a per-element stage).
        final Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> of(it(1, 2, 3)).cycled(2);
        final Throwables.Iterator<Integer, RuntimeException> iter = seq.iteratorEx();
        assertEquals(1, iter.next().intValue());
        seq.close();
        assertEquals(Arrays.asList(2, 3, 1, 2, 3), iter.toList());

        final Seq<Integer, RuntimeException> endless = Seq.<Integer, RuntimeException> of(it(1, 2, 3)).cycled();
        final Throwables.Iterator<Integer, RuntimeException> endlessIter = endless.iteratorEx();
        assertTrue(endlessIter.hasNext());
        endless.close();
        assertEquals(1, endlessIter.next().intValue());
        endlessIter.advance(3);
        assertEquals(2, endlessIter.next().intValue());

        assertEquals(Arrays.asList(1, 2, 3, 1, 2, 3), Seq.<Integer, RuntimeException> of(it(1, 2, 3)).cycled(2).toList());
        assertEquals(Arrays.asList(1, 2, 3, 1, 2, 3, 1), Seq.<Integer, RuntimeException> of(it(1, 2, 3)).cycled().limit(7).toList());
        assertEquals(9, Seq.<Integer, RuntimeException> of(it(1, 2, 3)).cycled(3).count());
        assertEquals(Arrays.asList(3, 1), Seq.<Integer, RuntimeException> of(it(1, 2, 3)).cycled().skip(2).limit(2).toList());
        assertEquals(Collections.emptyList(), Seq.<Integer, RuntimeException> of(DeepReview20261130SeqDefectsTest.<Integer> it()).cycled().toList());
        assertEquals(Collections.emptyList(), Seq.<Integer, RuntimeException> of(it(1, 2)).cycled(0).toList());
        assertEquals(Arrays.asList(1, 2), Seq.<Integer, RuntimeException> of(it(1, 2)).cycled(1).toList());

        // The parts of splitAt are read after the terminal operation has closed the pipeline: still possible, because
        // splitAt pulled the cycled iterator before that.
        final List<Seq<Integer, RuntimeException>> parts = Seq.<Integer, RuntimeException> of(it(1, 2, 3)).cycled(2).splitAt(1).toList();
        assertEquals(Arrays.asList(1), parts.get(0).toList());
        assertEquals(Arrays.asList(2, 3, 1, 2, 3), parts.get(1).toList());
    }

    // ------------------------------------------------------------------------------------------------------
    // Q-10 ifEmpty does not ask an exhausted source again
    // ------------------------------------------------------------------------------------------------------

    private static Iterator<Integer> queueSource(final ArrayDeque<Integer> queue, final AtomicInteger hasNextCalls) {
        return new Iterator<>() {
            @Override
            public boolean hasNext() {
                hasNextCalls.incrementAndGet();
                return !queue.isEmpty();
            }

            @Override
            public Integer next() {
                return queue.remove();
            }
        };
    }

    @Test
    public void testIfEmpty_actionThatRefillsTheSourceDoesNotChangeTheResult() {
        final ArrayDeque<Integer> queue = new ArrayDeque<>();
        final AtomicInteger hasNextCalls = new AtomicInteger();
        final AtomicInteger actionCalls = new AtomicInteger();

        // The audit scenario: [7] instead of [], because the source was asked again after the action.
        assertEquals(Collections.emptyList(), Seq.<Integer, RuntimeException> of(queueSource(queue, hasNextCalls)).ifEmpty(() -> {
            actionCalls.incrementAndGet();
            queue.add(7);
        }).toList());
        assertEquals(1, actionCalls.get());
        assertEquals(1, hasNextCalls.get());
        assertEquals(1, queue.size());

        // As the iterator-backed Stream.
        final ArrayDeque<Integer> streamQueue = new ArrayDeque<>();
        final AtomicInteger streamHasNextCalls = new AtomicInteger();
        assertEquals(Collections.emptyList(), Stream.of(queueSource(streamQueue, streamHasNextCalls)).ifEmpty(() -> streamQueue.add(7)).toList());
        assertEquals(1, streamHasNextCalls.get());
    }

    @Test
    public void testIfEmpty_exhaustedSourceIsAskedOnlyOnce() {
        final ArrayDeque<Integer> queue = new ArrayDeque<>();
        final AtomicInteger hasNextCalls = new AtomicInteger();
        final AtomicInteger actionCalls = new AtomicInteger();
        final Seq<Integer, RuntimeException> seq = Seq.<Integer, RuntimeException> of(queueSource(queue, hasNextCalls)).ifEmpty(actionCalls::incrementAndGet);
        final Throwables.Iterator<Integer, RuntimeException> iter = seq.iteratorEx();

        assertFalse(iter.hasNext());
        queue.add(1); // the source delivers again after it reported its end: the stage stays empty
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);
        assertEquals(0, iter.count());
        iter.advance(1);
        assertEquals(1, hasNextCalls.get());
        assertEquals(1, actionCalls.get());
        seq.close();

        assertEquals(0, Seq.<Integer, RuntimeException> of(DeepReview20261130SeqDefectsTest.<Integer> it()).ifEmpty(actionCalls::incrementAndGet).count());
        assertEquals(2, actionCalls.get());
    }

    @Test
    public void testIfEmpty_nonEmptySourceIsPassedThroughWithItsBulkCalls() {
        final AtomicInteger actionCalls = new AtomicInteger();

        assertEquals(Arrays.asList(1, 2, 3), Seq.<Integer, RuntimeException> of(it(1, 2, 3)).ifEmpty(actionCalls::incrementAndGet).toList());

        final Recording counted = new Recording(100, true);
        assertEquals(100, Seq.<Integer, RuntimeException> of(counted).ifEmpty(actionCalls::incrementAndGet).count());
        assertEquals(1, counted.countCalls);
        assertEquals(0, counted.nextCalls);

        final Recording skipped = new Recording(100, true);
        assertEquals(Arrays.asList(98, 99), Seq.<Integer, RuntimeException> of(skipped).ifEmpty(actionCalls::incrementAndGet).skip(98).toList());
        assertEquals(1, skipped.advanceCalls);
        assertEquals(0, actionCalls.get());

        // A queue-backed source that is not empty at the first call keeps being read live, as before.
        final ArrayDeque<Integer> queue = new ArrayDeque<>(Arrays.asList(1));
        final Throwables.Iterator<Integer, RuntimeException> iter = Seq.<Integer, RuntimeException> of(queueSource(queue, new AtomicInteger()))
                .ifEmpty(actionCalls::incrementAndGet)
                .iteratorEx();
        assertEquals(1, iter.next().intValue());
        queue.add(2);
        assertTrue(iter.hasNext());
        assertEquals(2, iter.next().intValue());
        assertEquals(0, actionCalls.get());
    }

    @Test
    public void testIfEmpty_failingActionAndFailingEmptinessCheck() {
        // Unchanged: the action is invoked at most once even if it throws; the stage is then an ordinary empty sequence.
        final AtomicInteger actionCalls = new AtomicInteger();
        final Throwables.Iterator<Integer, RuntimeException> iter = Seq.<Integer, RuntimeException> of(DeepReview20261130SeqDefectsTest.<Integer> it())
                .ifEmpty(() -> {
                    actionCalls.incrementAndGet();
                    throw new IllegalArgumentException("action");
                })
                .iteratorEx();
        assertThrows(IllegalArgumentException.class, iter::hasNext);
        assertFalse(iter.hasNext());
        assertEquals(1, actionCalls.get());

        final Throwables.Iterator<Integer, RuntimeException> thrown = Seq.<Integer, RuntimeException> of(DeepReview20261130SeqDefectsTest.<Integer> it())
                .throwIfEmpty()
                .iteratorEx();
        assertThrows(NoSuchElementException.class, thrown::hasNext);
        assertFalse(thrown.hasNext());

        // Unchanged: a failed emptiness check is retried; the action runs once emptiness is established.
        final AtomicInteger sourceCalls = new AtomicInteger();
        final Iterator<Integer> failingOnce = new Iterator<>() {
            @Override
            public boolean hasNext() {
                if (sourceCalls.incrementAndGet() == 1) {
                    throw new IllegalStateException("source");
                }

                return false;
            }

            @Override
            public Integer next() {
                throw new NoSuchElementException();
            }
        };
        final AtomicInteger calls = new AtomicInteger();
        final Throwables.Iterator<Integer, RuntimeException> retried = Seq.<Integer, RuntimeException> of(failingOnce)
                .ifEmpty(calls::incrementAndGet)
                .iteratorEx();
        assertThrows(IllegalStateException.class, retried::hasNext);
        assertEquals(0, calls.get());
        assertFalse(retried.hasNext());
        assertFalse(retried.hasNext());
        assertEquals(1, calls.get());
        assertEquals(2, sourceCalls.get());
    }
}
