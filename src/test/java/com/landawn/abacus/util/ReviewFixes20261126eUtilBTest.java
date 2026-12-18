package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.ReadableByteChannel;
import java.nio.channels.WritableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Review 2026-11-26 (e, util B): IOUtil.seekRegularFile rollback failure (B12), Futures.compose cancel with duplicate
 * handles (B13), chained Observer.throttleFirst and a throwing onError (B14) and IOUtil.copyURLToFile onto a Windows
 * alternate data stream, and Iterators.concat polling each source once per hasNext() (I5a).
 */
public class ReviewFixes20261126eUtilBTest extends TestBase {

    // ---------------------------------------------------------------- B12

    /** Delegating channel whose second (and later) position(long) call fails: the seek succeeds, the rollback does not. */
    static final class RollbackRefusingChannel extends FileChannel {
        final FileChannel delegate;
        int positionSetCalls = 0;

        RollbackRefusingChannel(final FileChannel delegate) {
            this.delegate = delegate;
        }

        @Override
        public int read(final ByteBuffer dst) throws IOException {
            return delegate.read(dst);
        }

        @Override
        public long read(final ByteBuffer[] dsts, final int offset, final int length) throws IOException {
            return delegate.read(dsts, offset, length);
        }

        @Override
        public int write(final ByteBuffer src) throws IOException {
            return delegate.write(src);
        }

        @Override
        public long write(final ByteBuffer[] srcs, final int offset, final int length) throws IOException {
            return delegate.write(srcs, offset, length);
        }

        @Override
        public long position() throws IOException {
            return delegate.position();
        }

        @Override
        public FileChannel position(final long newPosition) throws IOException {
            if (++positionSetCalls >= 2) {
                throw new IOException("rollback refused");
            }

            delegate.position(newPosition);
            return this;
        }

        @Override
        public long size() throws IOException {
            return delegate.size();
        }

        @Override
        public FileChannel truncate(final long size) throws IOException {
            delegate.truncate(size);
            return this;
        }

        @Override
        public void force(final boolean metaData) throws IOException {
            delegate.force(metaData);
        }

        @Override
        public long transferTo(final long position, final long count, final WritableByteChannel target) throws IOException {
            return delegate.transferTo(position, count, target);
        }

        @Override
        public long transferFrom(final ReadableByteChannel src, final long position, final long count) throws IOException {
            return delegate.transferFrom(src, position, count);
        }

        @Override
        public int read(final ByteBuffer dst, final long position) throws IOException {
            return delegate.read(dst, position);
        }

        @Override
        public int write(final ByteBuffer src, final long position) throws IOException {
            return delegate.write(src, position);
        }

        @Override
        public MappedByteBuffer map(final MapMode mode, final long position, final long size) throws IOException {
            return delegate.map(mode, position, size);
        }

        @Override
        public FileLock lock(final long position, final long size, final boolean shared) throws IOException {
            return delegate.lock(position, size, shared);
        }

        @Override
        public FileLock tryLock(final long position, final long size, final boolean shared) throws IOException {
            return delegate.tryLock(position, size, shared);
        }

        @Override
        protected void implCloseChannel() throws IOException {
            delegate.close();
        }
    }

    @Test
    public void testSkip_FailedAvailableAndFailedRollbackIsReportedInsteadOfSkippingTwice() throws IOException {
        final File file = Files.createTempFile("b12", ".bin").toFile();

        try {
            final byte[] data = new byte[100];

            for (int i = 0; i < data.length; i++) {
                data[i] = (byte) i;
            }

            Files.write(file.toPath(), data);

            try (FileInputStream in = new FileInputStream(file) {
                private RollbackRefusingChannel channel;

                @Override
                public synchronized FileChannel getChannel() {
                    if (channel == null) {
                        channel = new RollbackRefusingChannel(super.getChannel());
                    }

                    return channel;
                }

                @Override
                public int available() throws IOException {
                    throw new IOException("available failed");
                }
            }) {
                // This subclass simulates a channel failure in the otherwise plain-file seek path.
                // r151: returned 10 with the channel left at 10, so the read-and-discard fallback skipped 10 more
                // and the next byte read was 20.
                final IOException e = assertThrows(IOException.class, () -> IOUtil.skipBytes(in, 10, true));

                assertEquals("available failed", e.getMessage());
                assertEquals(1, e.getSuppressed().length);
                assertEquals("rollback refused", e.getSuppressed()[0].getMessage());
            }
        } finally {
            file.delete();
        }
    }

    @Test
    public void testSkip_FailedAvailableWithASuccessfulRollbackStillReadsInstead() throws IOException {
        final File file = Files.createTempFile("b12b", ".bin").toFile();

        try {
            final byte[] data = new byte[100];

            for (int i = 0; i < data.length; i++) {
                data[i] = (byte) i;
            }

            Files.write(file.toPath(), data);

            try (FileInputStream in = new FileInputStream(file) {
                @Override
                public int available() throws IOException {
                    throw new IOException("available failed");
                }
            }) {
                assertEquals(10, IOUtil.skipBytes(in, 10, true));
                assertEquals(10, in.read());
            }
        } finally {
            file.delete();
        }
    }

    // ---------------------------------------------------------------- B13

    @Test
    public void testCompose_CancelWithADuplicateHandleCancelsTheComposite() throws Exception {
        final FutureTask<Integer> f = new FutureTask<>(() -> 1);
        final boolean[] zipRan = { false };
        final ContinuableFuture<String> composite = Futures.compose(Arrays.<Future<Integer>> asList(f, f), list -> {
            zipRan[0] = true;
            return "zip";
        });

        // r151: false, and the composite stayed uncancelled while f was cancelled; get() then ran the zip function.
        assertTrue(composite.cancel(true));
        assertTrue(f.isCancelled());
        assertTrue(composite.isCancelled());
        assertTrue(composite.isDone());
        assertThrows(CancellationException.class, composite::get);
        assertFalse(zipRan[0]);
    }

    @Test
    public void testCompose_TwoArgumentFormWithTheSameHandleTwice() {
        final FutureTask<Integer> f = new FutureTask<>(() -> 1);
        final ContinuableFuture<Integer> composite = Futures.compose(f, f, (a, b) -> a.get() + b.get());

        assertTrue(composite.cancel(false));
        assertTrue(composite.isCancelled());
    }

    @Test
    public void testCompose_CancelOfAnAlreadyCompletedInputStillAnswersFalse() {
        final FutureTask<Integer> done = new FutureTask<>(() -> 1);
        done.run();
        final FutureTask<Integer> pending = new FutureTask<>(() -> 2);
        final ContinuableFuture<Integer> composite = Futures.compose(Arrays.<Future<Integer>> asList(done, pending, done), list -> list.size());

        assertFalse(composite.cancel(false));
        assertFalse(composite.isCancelled());
        assertTrue(pending.isCancelled());
    }

    // ---------------------------------------------------------------- B14

    private static List<String> runThrottleFirstStages(final int stages) throws InterruptedException {
        final List<String> seen = Collections.synchronizedList(new ArrayList<>());
        final CountDownLatch onErrorCalled = new CountDownLatch(1);
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, e) -> seen.add("uncaught:" + e.getMessage()));

        try {
            Observer<Integer> observer = Observer.of(Arrays.asList(1, 2, 3));

            for (int i = 0; i < stages; i++) {
                observer = observer.throttleFirst(10_000);
            }

            observer.observe(x -> {
                throw new RuntimeException("onNext-boom");
            }, e -> {
                seen.add("onError(" + e.getMessage() + ")");
                onErrorCalled.countDown();
                throw new RuntimeException("onError-boom");
            });

            assertTrue(onErrorCalled.await(10, TimeUnit.SECONDS));

            for (int i = 0; i < 100 && seen.size() < 2; i++) {
                Thread.sleep(50);
            }

            Thread.sleep(200);

            return new ArrayList<>(seen);
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previous);
        }
    }

    @Test
    public void testThrottleFirst_TwoStagesPropagateAThrowingOnErrorLikeOneStage() throws InterruptedException {
        assertEquals(Arrays.asList("onError(onNext-boom)", "uncaught:onError-boom"), runThrottleFirstStages(1));
        // r151: [onError(onNext-boom)] - the upstream stage routed the onError failure to onError again, where the
        // already terminated downstream stage dropped it.
        assertEquals(Arrays.asList("onError(onNext-boom)", "uncaught:onError-boom"), runThrottleFirstStages(2));
    }

    // ---------------------------------------------------------------- IOUtil ADS

    @Test
    public void testCopyURLToFile_OntoAWindowsAlternateDataStream() throws IOException {
        Assumptions.assumeTrue(IOUtil.IS_OS_WINDOWS, "alternate data streams exist on Windows only");

        final File dir = Files.createTempDirectory("ads").toFile();

        try {
            final File probe = new File(dir, "probe.txt:s");

            try (OutputStream out = new FileOutputStream(probe)) {
                out.write(1);
            } catch (final IOException e) {
                Assumptions.abort("the file system has no alternate data streams: " + e);
            }

            final File src = new File(dir, "src.txt");
            Files.write(src.toPath(), "hello".getBytes(StandardCharsets.UTF_8));

            // r151: InvalidPathException from File.toPath() in replaceWith (a new stream) or copyPosixPermissions
            // (an existing one), after the whole download had arrived.
            final File fresh = new File(dir, "d.txt:stream");
            IOUtil.copyURLToFile(src.toURI().toURL(), fresh);
            assertEquals("hello", new String(IOUtil.readAllBytes(fresh), StandardCharsets.UTF_8));

            final File existing = new File(dir, "w.txt:stream");
            IOUtil.write("abc".getBytes(StandardCharsets.UTF_8), existing);
            IOUtil.copyURLToFile(src.toURI().toURL(), existing);
            assertEquals("hello", new String(IOUtil.readAllBytes(existing), StandardCharsets.UTF_8));

            final List<String> names = Arrays.asList(dir.list());
            Collections.sort(names);
            assertEquals(Arrays.asList("d.txt", "probe.txt", "src.txt", "w.txt"), names);
        } finally {
            for (final File f : dir.listFiles()) {
                f.delete();
            }

            dir.delete();
        }
    }

    // ---------------------------------------------------------------- I5a

    private static final int DEPTH = 20;

    /** Leaf source that counts its hasNext() calls. */
    private static Iterator<Integer> countingLeaf(final AtomicInteger hasNextCalls, final Integer... values) {
        return new Iterator<>() {
            private int cursor;

            @Override
            public boolean hasNext() {
                hasNextCalls.incrementAndGet();
                return cursor < values.length;
            }

            @Override
            public Integer next() {
                if (cursor >= values.length) {
                    throw new NoSuchElementException();
                }

                return values[cursor++];
            }
        };
    }

    private static <T> List<T> drain(final Iterator<T> it) {
        final List<T> result = new ArrayList<>();

        while (it.hasNext()) {
            result.add(it.next());
        }

        assertFalse(it.hasNext());
        assertThrows(NoSuchElementException.class, it::next);
        return result;
    }

    // r151: every nesting level polled its current source twice per hasNext(), so DEPTH levels cost ~2^(DEPTH+1)
    // (2,097,152) leaf calls; now each level polls once and the cost is linear in DEPTH.
    @Test
    @SuppressWarnings("unchecked")
    public void testI5a_nestedVarargsConcatPollsLinearly() {
        final AtomicInteger calls = new AtomicInteger();
        Iterator<Integer> it = countingLeaf(calls, 1, 2, 3);

        for (int i = 0; i < DEPTH; i++) {
            it = Iterators.concat(it, Collections.<Integer> emptyIterator());
        }

        assertEquals(Arrays.asList(1, 2, 3), drain(it));
        assertTrue(calls.get() <= 4 * (DEPTH + 2), "leaf hasNext() calls: " + calls.get());
    }

    @Test
    public void testI5a_nestedCollectionConcatPollsLinearly() {
        final AtomicInteger calls = new AtomicInteger();
        Iterator<Integer> it = countingLeaf(calls, 1, 2, 3);

        for (int i = 0; i < DEPTH; i++) {
            final Collection<Iterator<Integer>> c = new ArrayList<>();
            c.add(null);
            c.add(it);
            it = Iterators.concat(c);
        }

        assertEquals(Arrays.asList(1, 2, 3), drain(it));
        assertTrue(calls.get() <= 4 * (DEPTH + 2), "leaf hasNext() calls: " + calls.get());
    }

    @Test
    @SuppressWarnings("unchecked")
    public void testI5a_nestedIterableConcatPollsLinearly() {
        final AtomicInteger calls = new AtomicInteger();
        Iterator<Integer> it = countingLeaf(calls, 1, 2, 3);

        for (int i = 0; i < DEPTH; i++) {
            final Iterator<Integer> inner = it;
            final Iterable<Integer> once = () -> inner;
            it = i % 2 == 0 ? Iterators.concat(Collections.<Integer> emptyList(), once) : Iterators.concatIterables(Arrays.asList(once, null));
        }

        assertEquals(Arrays.asList(1, 2, 3), drain(it));
        assertTrue(calls.get() <= 4 * (DEPTH + 2), "leaf hasNext() calls: " + calls.get());
    }

    @Test
    public void testI5a_nestedPrimitiveConcatPollsLinearly() {
        final AtomicInteger calls = new AtomicInteger();
        final int[] values = { 7, 8 };
        IntIterator it = new IntIterator() {
            private int cursor;

            @Override
            public boolean hasNext() {
                calls.incrementAndGet();
                return cursor < values.length;
            }

            @Override
            public int nextInt() {
                return values[cursor++];
            }
        };

        for (int i = 0; i < DEPTH; i++) {
            it = Iterators.concat(null, it, IntIterator.empty());
        }

        final IntList got = new IntList();

        while (it.hasNext()) {
            got.add(it.nextInt());
        }

        assertEquals(IntList.of(7, 8), got);
        assertThrows(NoSuchElementException.class, it::nextInt);
        assertTrue(calls.get() <= 4 * (DEPTH + 2), "leaf hasNext() calls: " + calls.get());
    }

    // BiIterator.of(Iterator) and this TriIterator delegate hasNext() without caching, so the leaf count is exact.
    @Test
    @SuppressWarnings("unchecked")
    public void testI5a_nestedBiAndTriConcatPollLinearly() {
        final AtomicInteger biCalls = new AtomicInteger();
        final Iterator<Map.Entry<String, Integer>> entries = new Iterator<>() {
            private int cursor;

            @Override
            public boolean hasNext() {
                biCalls.incrementAndGet();
                return cursor < 2;
            }

            @Override
            public Map.Entry<String, Integer> next() {
                return new AbstractMap.SimpleEntry<>("k" + cursor, cursor++);
            }
        };
        BiIterator<String, Integer> bi = BiIterator.of(entries);

        for (int i = 0; i < DEPTH; i++) {
            bi = Iterators.concat(bi, BiIterator.empty());
        }

        assertEquals(Arrays.asList(Pair.of("k0", 0), Pair.of("k1", 1)), drain(bi));
        assertTrue(biCalls.get() <= 4 * (DEPTH + 2), "leaf hasNext() calls: " + biCalls.get());

        final AtomicInteger triCalls = new AtomicInteger();
        TriIterator<String, Integer, Boolean> tri = new TriIterator<>() {
            private int cursor;

            @Override
            public boolean hasNext() {
                triCalls.incrementAndGet();
                return cursor < 2;
            }

            @Override
            public Triple<String, Integer, Boolean> next() {
                if (cursor >= 2) {
                    throw new NoSuchElementException();
                }

                final int i = cursor++;
                return Triple.of("k" + i, i, i == 0);
            }

            @Override
            protected <E extends Exception> void next(final Throwables.TriConsumer<? super String, ? super Integer, ? super Boolean, E> action) throws E {
                final Triple<String, Integer, Boolean> t = next();
                action.accept(t.left(), t.middle(), t.right());
            }
        };

        for (int i = 0; i < DEPTH; i++) {
            tri = Iterators.concat(TriIterator.empty(), tri);
        }

        assertEquals(Arrays.asList(Triple.of("k0", 0, true), Triple.of("k1", 1, false)), drain(tri));
        assertTrue(triCalls.get() <= 4 * (DEPTH + 2), "leaf hasNext() calls: " + triCalls.get());
    }

    // A source whose hasNext() throws stays current: the failure propagates, and the next call polls it again.
    @Test
    @SuppressWarnings("unchecked")
    public void testI5a_throwingSourceStaysCurrent() {
        final AtomicInteger calls = new AtomicInteger();
        final Iterator<Integer> flaky = new Iterator<>() {
            private int cursor;

            @Override
            public boolean hasNext() {
                if (calls.incrementAndGet() == 2) {
                    throw new IllegalStateException("flaky");
                }

                return cursor < 2;
            }

            @Override
            public Integer next() {
                return cursor++;
            }
        };

        final ObjIterator<Integer> it = Iterators.concat(flaky, Arrays.asList(9).iterator());

        assertTrue(it.hasNext()); // call 1
        assertThrows(IllegalStateException.class, it::next); // call 2 throws
        assertEquals(0, it.next().intValue()); // call 3 polls the same source again
        assertEquals(Arrays.asList(1, 9), drain(it));
    }
}
