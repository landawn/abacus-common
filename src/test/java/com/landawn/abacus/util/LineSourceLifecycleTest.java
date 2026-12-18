package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.util.stream.Stream;

@Tag("unit")
@Timeout(20)
class LineSourceLifecycleTest {
    private static final class Lines extends BufferedReader {
        final List<String> events = new ArrayList<>();
        final String line = "first";
        Runnable whileReading;
        Throwable closeFailure;
        IOException readFailure;
        int reads;

        Lines() {
            super(new StringReader(""));
        }

        @Override
        public String readLine() throws IOException {
            events.add("read");
            if (whileReading != null) {
                whileReading.run();
            }
            if (readFailure != null) {
                throw readFailure;
            }
            return reads++ == 0 ? line : null;
        }

        @Override
        public void close() throws IOException {
            events.add("reader");
            super.close();
            if (closeFailure instanceof IOException checked) {
                throw checked;
            } else if (closeFailure instanceof Error error) {
                throw error;
            }
        }
    }

    @Test
    void rawAndBufferedReadersCanCloseTheirLineCursorWhileFilling() throws Exception {
        for (int wrapper = 0; wrapper < 6; wrapper++) {
            for (int kind = 0; kind < 4; kind++) {
                final AtomicReference<Runnable> close = new AtomicReference<>();
                final AtomicInteger closes = new AtomicInteger();
                final Reader source = new StringReader("late\n") {
                    @Override
                    public int read(final char[] data, final int off, final int len) throws IOException {
                        final int n = super.read(data, off, len);
                        close.get().run();
                        return n;
                    }

                    @Override
                    public void close() {
                        closes.incrementAndGet();
                        super.close();
                    }
                };
                final Reader reader = switch (wrapper) {
                    case 0 -> source;
                    case 1 -> new BufferedReader(source);
                    case 2 -> Objectory.createBufferedReader(source);
                    case 3 -> new BufferedReader(source) {
                        // Inherit the JDK readLine() implementation.
                    };
                    case 4 -> new com.landawn.abacus.util.BufferedReader(new BufferedReader(source));
                    default -> new java.io.FilterReader(new BufferedReader(source)) {
                        // Even an unbuffered outer reader may close an inner buffer during a read.
                    };
                };

                switch (kind) {
                    case 0 -> {
                        final LineIterator iterator = LineIterator.of(reader);
                        close.set(iterator::close);
                        assertFalse(iterator.hasNext());
                        assertThrows(NoSuchElementException.class, iterator::next);
                    }
                    case 1 -> {
                        final var iterator = Throwables.Iterator.ofLines(reader);
                        close.set(iterator::closeResource);
                        assertFalse(iterator.hasNext());
                        assertThrows(NoSuchElementException.class, iterator::next);
                    }
                    case 2 -> {
                        final var seq = Seq.ofLines(reader, true);
                        close.set(seq::close);
                        assertFalse(seq.iteratorEx().hasNext());
                    }
                    default -> {
                        final var stream = Stream.ofLines(reader, true);
                        close.set(stream::close);
                        assertFalse(stream.iterator().hasNext());
                    }
                }
                close.get().run();
                assertEquals(1, closes.get());
            }
        }
    }

    @Test
    void deferredCloseCannotMaskAReadFailure() throws IOException {
        checkDeferredFailure(false);
        checkDeferredFailure(true);
    }

    private static void checkDeferredFailure(final boolean nested) throws IOException {
        final IOException readFailure = new IOException("reading");
        final IOException closeFailure = new IOException("closing");
        final AtomicReference<Runnable> close = new AtomicReference<>();
        final Reader source = new Reader() {
            @Override
            public int read(final char[] data, final int off, final int len) throws IOException {
                close.get().run();
                throw readFailure;
            }

            @Override
            public void close() throws IOException {
                throw closeFailure;
            }
        };
        final BufferedReader reader = new BufferedReader(source);
        final var iterator = Throwables.Iterator.ofLines(nested ? new com.landawn.abacus.util.BufferedReader(reader) : reader);
        close.set(iterator::closeResource);
        assertSame(readFailure, assertThrows(IOException.class, iterator::hasNext));
        assertEquals(List.of(closeFailure), List.of(readFailure.getSuppressed()));
        assertFalse(iterator.hasNext());
        iterator.closeResource();
    }

    @Test
    void checkedLineCursorClosesTheReaderWithoutWaitingForItsPrivateBuffer() throws Exception {
        final CountDownLatch reading = new CountDownLatch(1);
        final CountDownLatch released = new CountDownLatch(1);
        final Reader source = new Reader() {
            @Override
            public int read(final char[] data, final int off, final int len) throws IOException {
                reading.countDown();
                try {
                    assertTrue(released.await(10, TimeUnit.SECONDS));
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException(e);
                }
                return -1;
            }

            @Override
            public void close() {
                released.countDown();
            }
        };
        final var lines = Throwables.Iterator.ofLines(source);
        try (var pool = Executors.newFixedThreadPool(2)) {
            final var pending = pool.submit(lines::hasNext);
            try {
                assertTrue(reading.await(5, TimeUnit.SECONDS));
                pool.submit(lines::closeResource).get(5, TimeUnit.SECONDS);
                assertFalse(pending.get(5, TimeUnit.SECONDS));
            } finally {
                released.countDown();
            }
        }
    }

    @Test
    void sharedLineReadKeepsItsBorrowedArrayUntilTheSourceReturns() throws Exception {
        final CountDownLatch reading = new CountDownLatch(1);
        final CountDownLatch closed = new CountDownLatch(1);
        final CountDownLatch finish = new CountDownLatch(1);
        final AtomicReference<char[]> buffer = new AtomicReference<>();
        final Reader source = new Reader() {
            @Override
            public int read(final char[] data, final int off, final int len) throws IOException {
                buffer.set(data);
                reading.countDown();
                try {
                    assertTrue(finish.await(10, TimeUnit.SECONDS));
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException(e);
                }
                data[off] = 'x';
                data[off + 1] = '\n';
                return 2;
            }

            @Override
            public void close() {
                closed.countDown();
            }
        };

        final var reader = new com.landawn.abacus.util.BufferedReader(source);
        final var lines = Throwables.Iterator.ofLines(reader);
        try (var pool = Executors.newFixedThreadPool(2)) {
            final var pending = pool.submit(lines::hasNext);
            try {
                assertTrue(reading.await(5, TimeUnit.SECONDS));
                pool.submit(lines::closeResource).get(5, TimeUnit.SECONDS);
                assertEquals(0, closed.getCount());
                assertTrue(buffer.get() == reader._cbuf);
                // A caller can wait for the producer while still holding the source's monitor.
                // Releasing the borrowed buffer must not require that same monitor.
                synchronized (source) {
                    finish.countDown();
                    assertFalse(pending.get(5, TimeUnit.SECONDS));
                }
            } finally {
                finish.countDown();
            }
            assertNull(reader._cbuf);
            assertNull(reader.in);
            assertFalse(lines.hasNext());
        }
    }

    @Test
    void sameFailureDuringReadAndDeferredCloseCannotSuppressItself() {
        final IOException failure = new IOException("read and close");
        final AtomicReference<Runnable> close = new AtomicReference<>();
        final var iterator = Throwables.Iterator.ofLines(new BufferedReader(new Reader() {
            @Override
            public int read(final char[] data, final int off, final int len) throws IOException {
                close.get().run();
                throw failure;
            }

            @Override
            public void close() throws IOException {
                throw failure;
            }
        }));
        close.set(iterator::closeResource);
        assertSame(failure, assertThrows(IOException.class, iterator::hasNext));
        assertEquals(0, failure.getSuppressed().length);
        iterator.closeResource();
    }

    @Test
    void readingCannotPublishALineAfterAReentrantClose() throws Exception {
        for (boolean owned : new boolean[] { false, true }) {
            // The cursor is closed immediately. A reader still executing readLine() closes on return,
            // after the pipeline's remaining handlers have run.
            final List<String> expected = owned ? List.of("read", "pipeline", "reader") : List.of("read", "pipeline");
            final Lines checked = new Lines();
            try (Seq<String, IOException> seq = Seq.ofLines(checked, owned).onClose(() -> checked.events.add("pipeline"))) {
                checked.whileReading = seq::close;
                final var it = seq.iteratorEx();
                assertFalse(it.hasNext());
                assertThrows(NoSuchElementException.class, it::next);
                assertEquals(expected, checked.events);
            }
            final Lines unchecked = new Lines();
            try (Stream<String> stream = Stream.ofLines(unchecked, owned).onClose(() -> unchecked.events.add("pipeline"))) {
                unchecked.whileReading = stream::close;
                final var it = stream.iterator();
                assertFalse(it.hasNext());
                assertThrows(NoSuchElementException.class, it::next);
                assertEquals(expected, unchecked.events);
            }
            if (!owned) {
                checked.close();
                unchecked.close();
            }
        }
    }

    @Test
    void recursiveReadCannotStealAPendingLine() throws Exception {
        final Lines checked = new Lines();
        try (Seq<String, IOException> seq = Seq.ofLines(checked, true)) {
            final var it = seq.iteratorEx();
            checked.whileReading = () -> {
                checked.whileReading = null;
                assertThrows(IllegalStateException.class, it::hasNext);
                assertThrows(IllegalStateException.class, it::next);
            };
            assertTrue(it.hasNext());
            assertSame(checked.line, it.next());
            assertFalse(it.hasNext());
        }

        final Lines unchecked = new Lines();
        try (Stream<String> stream = Stream.ofLines(unchecked, true)) {
            final var it = stream.iterator();
            unchecked.whileReading = () -> {
                unchecked.whileReading = null;
                assertThrows(IllegalStateException.class, it::hasNext);
                assertThrows(IllegalStateException.class, it::next);
            };
            assertTrue(it.hasNext());
            assertSame(unchecked.line, it.next());
            assertFalse(it.hasNext());
        }
        assertEquals(List.of("read", "read", "reader"), checked.events);
        assertEquals(checked.events, unchecked.events);
    }

    @Test
    void checkedLineIteratorCanRetryAfterAReaderFailure() throws Exception {
        final Lines reader = new Lines();
        final var it = Throwables.Iterator.ofLines(reader);
        try {
            reader.whileReading = () -> {
                reader.whileReading = null;
                assertThrows(IllegalStateException.class, it::next);
            };
            reader.readFailure = new IOException("failed read");
            assertSame(reader.readFailure, assertThrows(IOException.class, it::hasNext));
            reader.readFailure = null;
            assertSame(reader.line, it.next());
            assertFalse(it.hasNext());
        } finally {
            it.closeResource();
        }
        assertEquals(List.of("read", "read", "read", "reader"), reader.events);
    }

    @Test
    void closingDiscardsAnUnconsumedLineAndTheReader() throws Exception {
        for (boolean owned : new boolean[] { false, true }) {
            final Lines reader = new Lines();
            final Seq<String, IOException> seq = Seq.ofLines(reader, owned);
            final var iterator = seq.iteratorEx();
            assertTrue(iterator.hasNext());
            seq.close();
            for (final var field : iterator.getClass().getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers())) {
                    field.setAccessible(true);
                    assertNotSame(reader.line, field.get(iterator), field::getName);
                    assertNotSame(reader, field.get(iterator), field::getName);
                }
            }
            assertFalse(iterator.hasNext());
            assertEquals(owned ? List.of("read", "reader") : List.of("read"), reader.events);
            if (!owned) {
                reader.close();
            }
        }
    }

    @Test
    void eofDoesNotCloseASuppliedReaderBeforeThePipelineCloses() throws Exception {
        final List<String> read = List.of("read", "read");
        final List<String> closed = List.of("read", "read", "reader", "pipeline");
        for (boolean checked : new boolean[] { true, false }) {
            final Lines source = new Lines();
            if (checked) {
                try (Seq<String, IOException> seq = Seq.ofLines(source, true).onClose(() -> source.events.add("pipeline"))) {
                    final var iterator = seq.iteratorEx();
                    assertSame(source.line, iterator.next());
                    assertFalse(iterator.hasNext());
                    assertFalse(iterator.hasNext());
                    assertEquals(read, source.events);
                }
            } else {
                try (Stream<String> stream = Stream.ofLines(source, true).onClose(() -> source.events.add("pipeline"))) {
                    final var iterator = stream.iterator();
                    assertSame(source.line, iterator.next());
                    assertFalse(iterator.hasNext());
                    assertFalse(iterator.hasNext());
                    assertEquals(read, source.events);
                }
            }
            assertEquals(closed, source.events);
        }
    }

    @Test
    void readerErrorsPreserveReadFailuresAndDownstreamCleanupOrder() {
        for (boolean checked : new boolean[] { true, false }) {
            final Lines source = new Lines();
            source.readFailure = new IOException("read failed");
            source.closeFailure = new AssertionError("cleanup failed");
            final Throwable thrown;
            if (checked) {
                final Seq<String, IOException> seq = Seq.ofLines(source, true).onClose(() -> source.events.add("pipeline"));
                thrown = assertThrows(IOException.class, seq::count);
                assertSame(source.readFailure, thrown);
            } else {
                final Stream<String> stream = Stream.ofLines(source, true).onClose(() -> source.events.add("pipeline"));
                thrown = assertThrows(UncheckedIOException.class, stream::count);
                assertSame(source.readFailure, thrown.getCause());
            }
            assertEquals(List.of(source.closeFailure), List.of(thrown.getSuppressed()));
            assertEquals(List.of("read", "reader", "pipeline"), source.events);
        }
    }

    @Test
    void closingAnUnopenedReaderClosesTheOriginalOnlyWhenOwned() {
        for (boolean owned : new boolean[] { false, true }) {
            for (boolean checked : new boolean[] { true, false }) {
                final AtomicInteger closes = new AtomicInteger();
                final Reader reader = new StringReader("not read") {
                    @Override
                    public void close() {
                        closes.incrementAndGet();
                        super.close();
                    }
                };
                if (checked) {
                    Seq.ofLines(reader, owned).close();
                } else {
                    Stream.ofLines(reader, owned).close();
                }
                assertEquals(owned ? 1 : 0, closes.get());
            }
        }
    }

    @Test
    void checkedCloseFailuresAreLoggedWithoutReplacingAResult() throws Exception {
        for (boolean checked : new boolean[] { true, false }) {
            final Lines reader = new Lines();
            reader.closeFailure = new IOException("expected close failure");
            assertEquals(1, checked ? Seq.ofLines(reader, true).count() : Stream.ofLines(reader, true).count());
            assertEquals(List.of("read", "read", "reader"), reader.events);
        }
    }

    @Test
    void earlyCloseDiscardsALineThatCompletesLater() throws Exception {
        try (var pool = Executors.newSingleThreadExecutor()) {
            for (boolean checked : new boolean[] { true, false }) {
                for (boolean owned : new boolean[] { false, true }) {
                    final Lines reader = new Lines();
                    final CountDownLatch reading = new CountDownLatch(1);
                    final CountDownLatch release = new CountDownLatch(1);
                    reader.whileReading = () -> {
                        reading.countDown();
                        try {
                            assertTrue(release.await(5, TimeUnit.SECONDS));
                        } catch (final InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new AssertionError(e);
                        }
                    };
                    final Seq<String, IOException> seq = checked ? Seq.ofLines(reader, owned) : null;
                    final Stream<String> stream = checked ? null : Stream.ofLines(reader, owned);
                    final var active = pool.submit(() -> checked ? seq.iteratorEx().hasNext() : stream.iterator().hasNext());
                    try {
                        assertTrue(reading.await(5, TimeUnit.SECONDS));
                        if (checked) {
                            seq.close();
                        } else {
                            stream.close();
                        }
                    } finally {
                        release.countDown();
                    }
                    assertFalse(active.get(5, TimeUnit.SECONDS));
                    assertEquals(owned ? List.of("read", "reader") : List.of("read"), reader.events);
                    if (!owned) {
                        reader.close();
                    }
                }
            }
        }
    }

    @Test
    void fileReadersCloseOnceAtEofEvenWhenCloseFails() throws Exception {
        final Lines reader = new Lines();
        final InternalUtil.LineIterator lines = new InternalUtil.LineIterator(() -> reader);
        reader.closeFailure = new AssertionError("file cleanup failed");
        assertEquals(reader.line, lines.next());
        assertSame(reader.closeFailure, assertThrows(AssertionError.class, lines::hasNext));
        assertFalse(lines.hasNext());
        lines.closeResource();
        assertEquals(List.of("read", "read", "reader"), reader.events);
    }

    @Test
    void closingWhileOpeningReleasesTheLateFileReader() throws Exception {
        final Lines reader = new Lines();
        final AtomicReference<InternalUtil.LineIterator> holder = new AtomicReference<>();
        holder.set(new InternalUtil.LineIterator(() -> {
            assertThrows(IllegalStateException.class, holder.get()::open);
            holder.get().closeResource();
            return reader;
        }));
        assertFalse(holder.get().hasNext());
        assertFalse(holder.get().hasNext());
        assertEquals(List.of("reader"), reader.events);
    }

    @Test
    void sequenceOpenCanRetryWhileStreamRetainsTheInitializationFailure(@TempDir final Path dir) throws Exception {
        final Path file = dir.resolve("late.txt");
        try (Seq<String, IOException> seq = Seq.ofLines(file);
             Stream<String> stream = Stream.ofLines(file)) {
            final var checked = seq.iteratorEx();
            final var unchecked = stream.iterator();
            assertThrows(IOException.class, checked::hasNext);
            final UncheckedIOException failure = assertThrows(UncheckedIOException.class, unchecked::hasNext);
            Files.writeString(file, "hello");
            assertEquals("hello", checked.next());
            assertFalse(checked.hasNext());
            assertSame(failure, assertThrows(UncheckedIOException.class, unchecked::hasNext));
        }
    }
}
