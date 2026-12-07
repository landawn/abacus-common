package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessMode;
import java.nio.file.CopyOption;
import java.nio.file.DirectoryStream;
import java.nio.file.FileStore;
import java.nio.file.FileSystem;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.WatchService;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.FileAttributeView;
import java.nio.file.attribute.UserPrincipalLookupService;
import java.nio.file.spi.FileSystemProvider;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.stream.Stream;

/**
 * Tests for round 12 of the deep review 2026-11-30 (the owner's decisions on the remaining differences between
 * {@code Seq} and {@code Stream}), Seq side:
 * <ul>
 * <li>D2: {@code append}/{@code prepend} with nothing to add ({@code null} or empty varargs, a {@code null} or empty
 * collection, an empty {@code u.Optional}) return this sequence itself, as {@code Stream} does;</li>
 * <li>D3: {@code transform}, {@code transformViaStream} (both forms) and {@code sps} (three forms) reject a
 * {@code null} result of their function with {@code NullPointerException} ({@code "transfer returned null"} /
 * {@code "operation returned null"}), closing this sequence first; they used to return an empty sequence;</li>
 * <li>D4b: {@code ofLines(File | Path [, Charset])} close the file when a traversal reaches its end, as
 * {@code Stream.ofLines} does (a failing close is logged, not thrown); the {@code Reader} forms are unchanged;</li>
 * <li>D5: the array overloads of {@code zip} (two and three arrays, with and without default values) advance before
 * applying the zip function, so a pair the function failed on is dropped and a retried {@code next()} continues with
 * the next pair, as the iterator zips and {@code Stream}'s zips do.</li>
 * </ul>
 */
public class DeepReview20261130OwnerDecisionsSeqTest extends TestBase {

    @TempDir
    File tempDir;

    /** A sequence over 1, 2 whose close handler counts its runs. */
    private static Seq<Integer, RuntimeException> counted(final AtomicInteger closeCount) {
        return Seq.<Integer, RuntimeException> of(1, 2).onClose(closeCount::incrementAndGet);
    }

    // ------------------------------------------------------------------------------------------------------
    // D2 append / prepend with nothing to add
    // ------------------------------------------------------------------------------------------------------

    @Test
    public void testD2_appendAndPrependWithNothingToAddReturnThisSequence() {
        final List<Function<Seq<Integer, RuntimeException>, Seq<Integer, RuntimeException>>> calls = Arrays.asList( //
                s -> s.append(), //
                s -> s.append((Integer[]) null), //
                s -> s.append(Collections.<Integer> emptyList()), //
                s -> s.append((Collection<Integer>) null), //
                s -> s.append(u.Optional.<Integer> empty()), //
                s -> s.prepend(), //
                s -> s.prepend((Integer[]) null), //
                s -> s.prepend(Collections.<Integer> emptyList()), //
                s -> s.prepend((Collection<Integer>) null), //
                s -> s.prepend(u.Optional.<Integer> empty()));

        for (int i = 0; i < calls.size(); i++) {
            final AtomicInteger closeCount = new AtomicInteger();
            final Seq<Integer, RuntimeException> seq = counted(closeCount);
            final Seq<Integer, RuntimeException> result = calls.get(i).apply(seq);

            assertSame(seq, result, "call #" + i);
            assertEquals(0, closeCount.get(), "call #" + i);
            assertEquals(Arrays.asList(1, 2), result.toList(), "call #" + i);
            assertEquals(1, closeCount.get(), "call #" + i);
        }
    }

    @Test
    public void testD2_aSortedSequenceStaysTheSameObject() {
        final Seq<Integer, RuntimeException> sorted = Seq.<Integer, RuntimeException> of(3, 1, 2).sorted();

        assertSame(sorted, sorted.append(Collections.<Integer> emptyList()));
        assertSame(sorted, sorted.prepend(u.Optional.<Integer> empty()));
        assertEquals(Arrays.asList(1, 2, 3), sorted.toList());
    }

    @Test
    public void testD2_somethingToAddStillBuildsANewSequence() {
        final Seq<Integer, RuntimeException> seq = Seq.of(1, 2);
        final Seq<Integer, RuntimeException> appended = seq.append(3);

        assertNotSame(seq, appended);
        assertEquals(Arrays.asList(1, 2, 3), appended.toList());

        final Seq<Integer, RuntimeException> seq2 = Seq.of(1, 2);
        final Seq<Integer, RuntimeException> prepended = seq2.prepend(u.Optional.of(0));
        assertNotSame(seq2, prepended);
        assertEquals(Arrays.asList(0, 1, 2), prepended.toList());

        // A null sequence argument goes through concat as before: a new sequence.
        final Seq<Integer, RuntimeException> seq3 = Seq.of(1, 2);
        final Seq<Integer, RuntimeException> appendedNull = seq3.append((Seq<Integer, RuntimeException>) null);
        assertNotSame(seq3, appendedNull);
        assertEquals(Arrays.asList(1, 2), appendedNull.toList());
    }

    @Test
    public void testD2_aClosedSequenceIsStillRejected() {
        final Seq<Integer, RuntimeException> seq = Seq.of(1, 2);
        seq.close();

        assertThrows(IllegalStateException.class, () -> seq.append(Collections.<Integer> emptyList()));
        assertThrows(IllegalStateException.class, () -> seq.prepend());
        assertThrows(IllegalStateException.class, () -> seq.append(u.Optional.<Integer> empty()));
    }

    // ------------------------------------------------------------------------------------------------------
    // D3 transform / transformViaStream / sps: a null result is a NullPointerException
    // ------------------------------------------------------------------------------------------------------

    @Test
    public void testD3_nullResultIsANullPointerExceptionAndTheSequenceIsClosedFirst() {
        final ExecutorService executor = Executors.newFixedThreadPool(2);

        try {
            final List<Function<Seq<Integer, RuntimeException>, Object>> transferCalls = Arrays.asList( //
                    s -> s.<Integer> transform(t -> null), //
                    s -> s.<Integer> transformViaStream(t -> null), //
                    s -> s.<Integer> transformViaStream(t -> null, false));

            for (int i = 0; i < transferCalls.size(); i++) {
                final Function<Seq<Integer, RuntimeException>, Object> call = transferCalls.get(i);
                final AtomicInteger closeCount = new AtomicInteger();
                final Seq<Integer, RuntimeException> seq = counted(closeCount);

                final NullPointerException e = assertThrows(NullPointerException.class, () -> call.apply(seq), "call #" + i);
                assertEquals("transfer returned null", e.getMessage(), "call #" + i);
                assertEquals(1, closeCount.get(), "call #" + i);
            }

            final List<Function<Seq<Integer, RuntimeException>, Object>> operationCalls = Arrays.asList( //
                    s -> s.<Integer> sps(t -> null), //
                    s -> s.<Integer> sps(2, t -> null), //
                    s -> s.<Integer> sps(2, executor, t -> null));

            for (int i = 0; i < operationCalls.size(); i++) {
                final Function<Seq<Integer, RuntimeException>, Object> call = operationCalls.get(i);
                final AtomicInteger closeCount = new AtomicInteger();
                final Seq<Integer, RuntimeException> seq = counted(closeCount);

                final NullPointerException e = assertThrows(NullPointerException.class, () -> call.apply(seq), "sps #" + i);
                assertEquals("operation returned null", e.getMessage(), "sps #" + i);
                assertEquals(1, closeCount.get(), "sps #" + i);
            }
        } finally {
            executor.shutdown();
        }
    }

    @Test
    public void testD3_deferredTransformViaStreamFailsOnFirstTraversal() {
        final AtomicInteger closeCount = new AtomicInteger();
        final AtomicInteger calls = new AtomicInteger();
        final Seq<Integer, RuntimeException> result = counted(closeCount).<Integer> transformViaStream(t -> {
            calls.incrementAndGet();
            return null;
        }, true);

        // Nothing is invoked or closed before the first traversal.
        assertEquals(0, calls.get());
        assertEquals(0, closeCount.get());

        final Throwables.Iterator<Integer, RuntimeException> iter = result.iteratorEx();
        final NullPointerException e = assertThrows(NullPointerException.class, iter::hasNext);
        assertEquals("transfer returned null", e.getMessage());
        assertEquals(1, calls.get());
        // As on any failure of transfer: this sequence is closed by the time the exception arrives.
        assertEquals(1, closeCount.get());

        result.close();
        assertEquals(1, closeCount.get());

        final AtomicInteger closeCount2 = new AtomicInteger();
        final NullPointerException e2 = assertThrows(NullPointerException.class,
                () -> counted(closeCount2).<Integer> transformViaStream(t -> null, true).toList());
        assertEquals("transfer returned null", e2.getMessage());
        assertEquals(1, closeCount2.get());
    }

    @Test
    public void testD3_aResultDerivedFromTheInputOrTheInputItselfKeepsWorking() {
        final AtomicInteger closeCount = new AtomicInteger();
        assertEquals(Arrays.asList(1, 2), counted(closeCount).transform(s -> s).toList());
        assertEquals(1, closeCount.get());

        closeCount.set(0);
        assertEquals(Arrays.asList(10, 20), counted(closeCount).transform(s -> s.map(x -> x * 10)).toList());
        assertEquals(1, closeCount.get());

        closeCount.set(0);
        assertEquals(Arrays.asList(1, 2), counted(closeCount).<Integer> transformViaStream(st -> st).toList());
        assertEquals(1, closeCount.get());

        closeCount.set(0);
        assertEquals(Arrays.asList(2, 4), counted(closeCount).<Integer> transformViaStream(st -> st.map(x -> x * 2), true).toList());
        assertEquals(1, closeCount.get());

        closeCount.set(0);
        assertEquals(Arrays.asList(3, 6), counted(closeCount).<Integer> sps(st -> st.map(x -> x * 3)).sorted().toList());
        assertEquals(1, closeCount.get());

        // A result that ignores the input still closes it when it is closed (unchanged).
        closeCount.set(0);
        assertEquals(Arrays.asList(7), counted(closeCount).transform(s -> Seq.<Integer, RuntimeException> of(7)).toList());
        assertEquals(1, closeCount.get());
    }

    @Test
    public void testD3_aClosedResultIsStillAnIllegalStateException() {
        final AtomicInteger closeCount = new AtomicInteger();
        final Seq<Integer, RuntimeException> closedOther = Seq.of(5);
        closedOther.close();

        assertThrows(IllegalStateException.class, () -> counted(closeCount).transform(s -> closedOther));
        assertEquals(1, closeCount.get());
    }

    // ------------------------------------------------------------------------------------------------------
    // D4b ofLines(File | Path): release at end
    // ------------------------------------------------------------------------------------------------------

    @Test
    public void testD4b_fileFormClosesTheFileWhenTheTraversalReachesTheEnd() throws Exception {
        final File file = new File(tempDir, "lines.txt");
        Files.write(file.toPath(), "x\ny\n".getBytes(StandardCharsets.UTF_8));

        final Seq<String, IOException> seq = Seq.ofLines(file);
        final Throwables.Iterator<String, IOException> iter = seq.iteratorEx();
        final List<String> lines = new ArrayList<>();

        while (iter.hasNext()) {
            lines.add(iter.next());
        }

        assertEquals(Arrays.asList("x", "y"), lines);
        // The file is no longer held open (on Windows an open file cannot be deleted).
        assertTrue(file.delete());
        assertFalse(iter.hasNext());
        assertThrows(NoSuchElementException.class, iter::next);

        seq.close();
    }

    @Test
    public void testD4b_pathFormClosesAtTheEndOnlyOnceAndNotBefore() throws Exception {
        for (final boolean withCharset : new boolean[] { false, true }) {
            final OneFile oneFile = new OneFile("a\nb\nc\n", false);
            final Seq<String, IOException> seq = withCharset ? Seq.ofLines(oneFile.path, StandardCharsets.UTF_8) : Seq.ofLines(oneFile.path);
            final Throwables.Iterator<String, IOException> iter = seq.iteratorEx();

            assertEquals("a", iter.next());
            assertEquals("b", iter.next());
            // Not at the end yet: still open.
            assertEquals(0, oneFile.closeCount.get(), "withCharset=" + withCharset);

            assertEquals("c", iter.next());
            assertFalse(iter.hasNext());
            // deep review 2026-11-30 (round 12, D4b): closed by reaching the end, before the sequence is closed.
            assertEquals(1, oneFile.closeCount.get(), "withCharset=" + withCharset);

            seq.close();
            assertEquals(1, oneFile.closeCount.get(), "withCharset=" + withCharset);
        }
    }

    @Test
    public void testD4b_aPartialTraversalKeepsTheFileOpenUntilTheSequenceIsClosed() throws Exception {
        final OneFile oneFile = new OneFile("a\nb\n", false);
        final Seq<String, IOException> seq = Seq.ofLines(oneFile.path);

        assertEquals(Arrays.asList("a"), seq.limit(1).toList());
        // limit(1).toList() closed the sequence, which closed the file (it never reached the end).
        assertEquals(1, oneFile.closeCount.get());

        final OneFile other = new OneFile("a\nb\n", false);
        final Seq<String, IOException> seq2 = Seq.ofLines(other.path);
        final Throwables.Iterator<String, IOException> iter = seq2.iteratorEx();
        assertEquals("a", iter.next());
        assertEquals(0, other.closeCount.get());
        seq2.close();
        assertEquals(1, other.closeCount.get());
    }

    @Test
    public void testD4b_aFailingCloseAtTheEndIsLoggedAndTheTraversalEndsNormally() throws Exception {
        final OneFile oneFile = new OneFile("x\ny\n", true);
        final Seq<String, IOException> seq = Seq.ofLines(oneFile.path);
        final Throwables.Iterator<String, IOException> iter = seq.iteratorEx();

        assertEquals("x", iter.next());
        assertEquals("y", iter.next());
        // The close at the end fails: not thrown, the traversal just ends - as in Stream.ofLines.
        assertFalse(iter.hasNext());
        assertEquals(1, oneFile.closeCount.get());
        assertFalse(iter.hasNext());

        seq.close();

        final OneFile oneFile2 = new OneFile("x\ny\n", true);
        assertEquals(Arrays.asList("x", "y"), Seq.ofLines(oneFile2.path).toList());
        assertEquals(1, oneFile2.closeCount.get());

        // Stream.ofLines(Path) behaves the same way.
        final OneFile oneFile3 = new OneFile("x\ny\n", true);
        assertEquals(Arrays.asList("x", "y"), Stream.ofLines(oneFile3.path).toList());
        assertEquals(1, oneFile3.closeCount.get());
    }

    @Test
    public void testD4b_readerFormsAreUnchanged() throws Exception {
        final AtomicInteger readerCloses = new AtomicInteger();
        final StringReader reader = new StringReader("p\nq\n") {
            @Override
            public void close() {
                readerCloses.incrementAndGet();
                super.close();
            }
        };

        final Seq<String, IOException> seq = Seq.ofLines(reader, true);
        final Throwables.Iterator<String, IOException> iter = seq.iteratorEx();

        while (iter.hasNext()) {
            iter.next();
        }

        // The end of a caller-supplied Reader does not close it; closing the sequence does (closeReader = true).
        assertEquals(0, readerCloses.get());
        seq.close();
        assertEquals(1, readerCloses.get());

        final AtomicInteger readerCloses2 = new AtomicInteger();
        final StringReader reader2 = new StringReader("p\nq\n") {
            @Override
            public void close() {
                readerCloses2.incrementAndGet();
                super.close();
            }
        };

        assertEquals(Arrays.asList("p", "q"), Seq.ofLines(reader2).toList());
        assertEquals(0, readerCloses2.get());
    }

    // ------------------------------------------------------------------------------------------------------
    // D5 array zips: a failed pair is dropped
    // ------------------------------------------------------------------------------------------------------

    /** Fails once, on the second call. */
    private static Throwables.BiFunction<Integer, Integer, Integer, RuntimeException> failingSecondCall2() {
        final int[] calls = { 0 };

        return (x, y) -> {
            if (++calls[0] == 2) {
                throw new IllegalStateException("zip failed");
            }

            return x + y;
        };
    }

    private static Throwables.TriFunction<Integer, Integer, Integer, Integer, RuntimeException> failingSecondCall3() {
        final int[] calls = { 0 };

        return (x, y, z) -> {
            if (++calls[0] == 2) {
                throw new IllegalStateException("zip failed");
            }

            return x + y + z;
        };
    }

    private static List<Object> retryTrace(final Seq<Integer, RuntimeException> seq) {
        final Throwables.Iterator<Integer, RuntimeException> iter = seq.iteratorEx();
        final List<Object> trace = new ArrayList<>();

        for (int i = 0; i < 4; i++) {
            try {
                trace.add(iter.next());
            } catch (final RuntimeException e) {
                trace.add(e.getClass().getSimpleName());
            }
        }

        return trace;
    }

    @Test
    public void testD5_arrayZipsDropThePairTheZipFunctionFailedOn() {
        final Integer[] a = { 1, 2, 3 };
        final Integer[] b = { 10, 20, 30 };
        final Integer[] c = { 100, 200, 300 };

        final List<Object> expected2 = Arrays.asList(11, "IllegalStateException", 33, "NoSuchElementException");
        final List<Object> expected3 = Arrays.asList(111, "IllegalStateException", 333, "NoSuchElementException");

        assertEquals(expected2, retryTrace(Seq.zip(a, b, failingSecondCall2())));
        assertEquals(expected2, retryTrace(Seq.zip(a, b, 0, 0, failingSecondCall2())));
        assertEquals(expected3, retryTrace(Seq.zip(a, b, c, failingSecondCall3())));
        assertEquals(expected3, retryTrace(Seq.zip(a, b, c, 0, 0, 0, failingSecondCall3())));

        // The same as the iterator zips of Seq ...
        assertEquals(expected2, retryTrace(Seq.zip(Arrays.asList(a), Arrays.asList(b), failingSecondCall2())));
        assertEquals(expected3, retryTrace(Seq.zip(Arrays.asList(a), Arrays.asList(b), Arrays.asList(c), failingSecondCall3())));

        // ... and as Stream's array zip.
        final int[] calls = { 0 };
        final java.util.Iterator<Integer> streamIter = Stream.zip(a, b, (x, y) -> {
            if (++calls[0] == 2) {
                throw new IllegalStateException("zip failed");
            }

            return x + y;
        }).iterator();
        final List<Object> streamTrace = new ArrayList<>();

        for (int i = 0; i < 4; i++) {
            try {
                streamTrace.add(streamIter.next());
            } catch (final RuntimeException e) {
                streamTrace.add(e.getClass().getSimpleName());
            }
        }

        assertEquals(expected2, streamTrace);
    }

    @Test
    public void testD5_paddedArrayZipsDropTheFailedPairInThePaddedPartToo() {
        final Integer[] a = { 1 };
        final Integer[] b = { 10, 20, 30 };

        // pairs: (1, 10), (0, 20) fails, (0, 30)
        assertEquals(Arrays.asList(11, "IllegalStateException", 30, "NoSuchElementException"), retryTrace(Seq.zip(a, b, 0, 0, failingSecondCall2())));
    }

    @Test
    public void testD5_resultsWithoutFailureAreUnchanged() {
        final Integer[] a = { 1, 2, 3 };
        final Integer[] b = { 10, 20 };
        final Integer[] c = { 100 };

        assertEquals(Arrays.asList(11, 22), Seq.zip(a, b, (x, y) -> x + y).toList());
        assertEquals(Arrays.asList(111), Seq.zip(a, b, c, (x, y, z) -> x + y + z).toList());
        assertEquals(Arrays.asList(11, 22, 3), Seq.zip(a, b, 0, 0, (x, y) -> x + y).toList());
        assertEquals(Arrays.asList(111, 22, 3), Seq.zip(a, b, c, 0, 0, 0, (x, y, z) -> x + y + z).toList());
        assertEquals(Arrays.asList(), Seq.zip((Integer[]) null, b, (x, y) -> x + y).toList());

        // A failure in a terminal operation still propagates.
        assertThrows(IllegalStateException.class, () -> Seq.zip(a, b, failingSecondCall2()).toList());
    }

    // ------------------------------------------------------------------------------------------------------
    // A Path on a file system of its own, whose one file is read through an InputStream that counts (and can fail)
    // its close.
    // ------------------------------------------------------------------------------------------------------

    private static final class OneFile {
        final AtomicInteger closeCount = new AtomicInteger();
        final Path path;

        OneFile(final String content, final boolean failOnClose) {
            final byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
            final OneFileProvider provider = new OneFileProvider(bytes, failOnClose, closeCount);
            final OneFileSystem fs = new OneFileSystem(provider);
            path = (Path) Proxy.newProxyInstance(Path.class.getClassLoader(), new Class<?>[] { Path.class }, (proxy, method, args) -> {
                switch (method.getName()) {
                    case "getFileSystem":
                        return fs;
                    case "toString":
                        return "one-file.txt";
                    case "hashCode":
                        return System.identityHashCode(proxy);
                    case "equals":
                        return proxy == args[0];
                    default:
                        throw new UnsupportedOperationException(method.getName());
                }
            });
        }
    }

    private static final class OneFileProvider extends FileSystemProvider {
        private final byte[] bytes;
        private final boolean failOnClose;
        private final AtomicInteger closeCount;

        OneFileProvider(final byte[] bytes, final boolean failOnClose, final AtomicInteger closeCount) {
            this.bytes = bytes;
            this.failOnClose = failOnClose;
            this.closeCount = closeCount;
        }

        @Override
        public InputStream newInputStream(final Path path, final OpenOption... options) {
            return new ByteArrayInputStream(bytes) {
                @Override
                public void close() throws IOException {
                    closeCount.incrementAndGet();

                    if (failOnClose) {
                        throw new IOException("close failed");
                    }
                }
            };
        }

        @Override
        public <A extends BasicFileAttributes> A readAttributes(final Path path, final Class<A> type, final LinkOption... options) throws IOException {
            throw new IOException("no attributes");
        }

        @Override
        public String getScheme() {
            return "onefile";
        }

        @Override
        public FileSystem newFileSystem(final URI uri, final Map<String, ?> env) {
            throw new UnsupportedOperationException();
        }

        @Override
        public FileSystem getFileSystem(final URI uri) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Path getPath(final URI uri) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SeekableByteChannel newByteChannel(final Path path, final Set<? extends OpenOption> options, final FileAttribute<?>... attrs) {
            throw new UnsupportedOperationException();
        }

        @Override
        public DirectoryStream<Path> newDirectoryStream(final Path dir, final DirectoryStream.Filter<? super Path> filter) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void createDirectory(final Path dir, final FileAttribute<?>... attrs) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void delete(final Path path) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void copy(final Path source, final Path target, final CopyOption... options) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void move(final Path source, final Path target, final CopyOption... options) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean isSameFile(final Path path, final Path path2) {
            return path == path2;
        }

        @Override
        public boolean isHidden(final Path path) {
            return false;
        }

        @Override
        public FileStore getFileStore(final Path path) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void checkAccess(final Path path, final AccessMode... modes) {
            // readable
        }

        @Override
        public <V extends FileAttributeView> V getFileAttributeView(final Path path, final Class<V> type, final LinkOption... options) {
            return null;
        }

        @Override
        public Map<String, Object> readAttributes(final Path path, final String attributes, final LinkOption... options) throws IOException {
            throw new IOException("no attributes");
        }

        @Override
        public void setAttribute(final Path path, final String attribute, final Object value, final LinkOption... options) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class OneFileSystem extends FileSystem {
        private final FileSystemProvider provider;

        OneFileSystem(final FileSystemProvider provider) {
            this.provider = provider;
        }

        @Override
        public FileSystemProvider provider() {
            return provider;
        }

        @Override
        public void close() {
            // nothing to release
        }

        @Override
        public boolean isOpen() {
            return true;
        }

        @Override
        public boolean isReadOnly() {
            return true;
        }

        @Override
        public String getSeparator() {
            return "/";
        }

        @Override
        public Iterable<Path> getRootDirectories() {
            return Collections.emptyList();
        }

        @Override
        public Iterable<FileStore> getFileStores() {
            return Collections.emptyList();
        }

        @Override
        public Set<String> supportedFileAttributeViews() {
            return Collections.emptySet();
        }

        @Override
        public Path getPath(final String first, final String... more) {
            throw new UnsupportedOperationException();
        }

        @Override
        public PathMatcher getPathMatcher(final String syntaxAndPattern) {
            throw new UnsupportedOperationException();
        }

        @Override
        public UserPrincipalLookupService getUserPrincipalLookupService() {
            throw new UnsupportedOperationException();
        }

        @Override
        public WatchService newWatchService() {
            throw new UnsupportedOperationException();
        }
    }
}
