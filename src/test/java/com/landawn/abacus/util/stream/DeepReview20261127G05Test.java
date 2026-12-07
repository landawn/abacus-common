package com.landawn.abacus.util.stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.util.N;

/**
 * Deep review 2026-11-27, group G05: {@code Stream.java} lines 23795-29706 (flatten, repeat, iterate, generate, ofLines,
 * listFiles, interval, observe, concat, parallelConcat, buffered, primitive zip factories).
 */
public class DeepReview20261127G05Test extends TestBase {

    private static Set<String> names(final List<File> files) {
        final Set<String> result = new TreeSet<>();

        for (final File f : files) {
            result.add(f.getName());
        }

        return result;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // listFiles: the non-recursive listing is taken on first traversal (it used to be taken at construction).
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testListFilesNonRecursiveListsOnFirstTraversal(@TempDir final Path tempDir) throws IOException {
        final File dir = tempDir.toFile();
        assertTrue(new File(dir, "a.txt").createNewFile());

        final Stream<File> oneArg = Stream.listFiles(dir);
        final Stream<File> twoArgs = Stream.listFiles(dir, false);
        final Stream<File> threeArgs = Stream.listFiles(dir, false, true);

        // Created after the streams were built, before they are traversed.
        assertTrue(new File(dir, "b.txt").createNewFile());
        assertTrue(new File(dir, "sub").mkdir());

        assertEquals(N.asSet("a.txt", "b.txt", "sub"), names(oneArg.toList()));
        assertEquals(N.asSet("a.txt", "b.txt", "sub"), names(twoArgs.toList()));
        assertEquals(N.asSet("a.txt", "b.txt"), names(threeArgs.toList()));
    }

    @Test
    public void testListFilesNonRecursiveDirectoryRemovedBeforeTraversalIsEmpty(@TempDir final Path tempDir) throws IOException {
        final File dir = new File(tempDir.toFile(), "gone");
        assertTrue(dir.mkdir());
        assertTrue(new File(dir, "a.txt").createNewFile());

        final Stream<File> s = Stream.listFiles(dir);

        Files.delete(new File(dir, "a.txt").toPath());
        Files.delete(dir.toPath());

        assertEquals(0, s.count());
    }

    @Test
    public void testListFilesNonDirectoryAndMissingAreEmpty(@TempDir final Path tempDir) throws IOException {
        final File file = new File(tempDir.toFile(), "plain.txt");
        assertTrue(file.createNewFile());

        assertEquals(0, Stream.listFiles(file).count());
        assertEquals(0, Stream.listFiles(file, false).count());
        assertEquals(0, Stream.listFiles(file, true).count());
        assertEquals(0, Stream.listFiles(new File(tempDir.toFile(), "missing")).count());
        assertThrows(IllegalArgumentException.class, () -> Stream.listFiles(null));
        assertThrows(IllegalArgumentException.class, () -> Stream.listFiles(null, false));
    }

    @Test
    public void testListFilesNonRecursiveCountSkipAndToArray(@TempDir final Path tempDir) throws IOException {
        final File dir = tempDir.toFile();

        for (int i = 0; i < 5; i++) {
            assertTrue(new File(dir, "f" + i).createNewFile());
        }

        assertEquals(5, Stream.listFiles(dir).count());
        assertEquals(3, Stream.listFiles(dir).skip(2).count());
        assertEquals(5, Stream.listFiles(dir).toArray(File[]::new).length);
        assertEquals(2, Stream.listFiles(dir).skip(3).toList().size());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // generate / interval accept Supplier<? extends T> (compile-time widening).
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testGenerateAndIntervalAcceptSubtypeSupplier() {
        final Supplier<Integer> sup = () -> 7;

        final Stream<Number> generated = Stream.generate(sup);
        assertEquals(N.asList(7, 7, 7), generated.limit(3).toList());

        final Stream<Number> ticks = Stream.interval(1, sup);
        assertEquals(N.asList(7, 7), ticks.limit(2).toList());

        final Stream<Number> delayed = Stream.interval(0, 1, sup);
        assertEquals(N.asList(7), delayed.limit(1).toList());

        final Stream<Number> withUnit = Stream.interval(0, 1, java.util.concurrent.TimeUnit.MILLISECONDS, sup);
        assertEquals(N.asList(7), withUnit.limit(1).toList());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // parallelConcat(Collection<Stream>, ...): pins the behaviour the reworded Javadoc now states - per-source order, null
    // sources and elements, each exhausted input closed once by its worker, and a failure from that close (or from a
    // read) reported only after the elements queued before it.
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testParallelConcatStreamsDeliversEverythingAndClosesEachInputOnce() {
        final int sourceCount = 7;
        final AtomicInteger[] closes = new AtomicInteger[sourceCount];
        final List<Stream<Integer>> sources = new ArrayList<>();

        for (int i = 0; i < sourceCount; i++) {
            final AtomicInteger counter = new AtomicInteger();
            closes[i] = counter;
            final int base = i * 1000;
            sources.add(IntStream.range(base, base + 200).boxed().onClose(counter::incrementAndGet));
        }

        sources.add(null); // a null source is an empty source

        final List<Integer> result;

        try (Stream<Integer> s = Stream.parallelConcat(sources, 3, 8)) {
            result = s.toList();
        }

        assertEquals(sourceCount * 200, result.size());

        // Each source's own encounter order is preserved.
        for (int i = 0; i < sourceCount; i++) {
            final int base = i * 1000;
            final List<Integer> fromSource = new ArrayList<>();

            for (final Integer e : result) {
                if (e >= base && e < base + 200) {
                    fromSource.add(e);
                }
            }

            final List<Integer> expected = new ArrayList<>();

            for (int k = base; k < base + 200; k++) {
                expected.add(k);
            }

            assertEquals(expected, fromSource);
            assertEquals(1, closes[i].get(), "source " + i + " closed once");
        }
    }

    @Test
    public void testParallelConcatStreamsNullElementsAndDefaultOverloads() {
        final List<Integer> result = Stream.parallelConcat(Stream.of(1, null, 3), Stream.of((Integer) null), Stream.<Integer> empty()).toList();
        final List<Integer> sorted = new ArrayList<>(result);
        Collections.sort(sorted, java.util.Comparator.nullsFirst(java.util.Comparator.naturalOrder()));
        assertEquals(N.asList(null, null, 1, 3), sorted);

        assertEquals(6, Stream.parallelConcat(N.asList(Stream.of(1, 2), Stream.of(3, 4), Stream.of(5, 6))).count());
        assertEquals(6, Stream.parallelConcat(N.asList(Stream.of(1, 2), Stream.of(3, 4), Stream.of(5, 6)), 2).count());
    }

    @Test
    public void testParallelConcatStreamsCloseFailureOfExhaustedInputEndsTraversal() {
        final Stream<Integer> failingClose = Stream.of(1, 2, 3).onClose(() -> {
            throw new IllegalStateException("boom-on-close");
        });

        final RuntimeException e = assertThrows(RuntimeException.class, () -> {
            try (Stream<Integer> s = Stream.parallelConcat(N.asList(failingClose), 1, 4)) {
                s.toList();
            }
        });

        boolean found = false;

        for (Throwable t = e; t != null; t = t.getCause()) {
            if ("boom-on-close".equals(t.getMessage())) {
                found = true;
                break;
            }
        }

        assertTrue(found, "close failure must be reported: " + e);
    }

    @Test
    public void testParallelConcatStreamsWorkerFailureDeliveredAfterQueuedPrefix() {
        final Stream<Integer> failing = Stream.of(1, 2, 3).map(x -> {
            if (x == 3) {
                throw new IllegalArgumentException("worker-failure");
            }

            return x;
        });

        final List<Integer> seen = new ArrayList<>();

        final RuntimeException e = assertThrows(RuntimeException.class, () -> Stream.parallelConcat(N.asList(failing), 1, 16).forEach(seen::add));

        boolean found = false;

        for (Throwable t = e; t != null; t = t.getCause()) {
            if ("worker-failure".equals(t.getMessage())) {
                found = true;
                break;
            }
        }

        assertTrue(found, "worker failure must be reported: " + e);
        assertEquals(N.asList(1, 2), seen);
    }

    // ---------------------------------------------------------------------------------------------------------------
    // ofLines: the line iterator is built by ObjIteratorEx.defer without its own synchronized cache.
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testOfLinesFileAndPath(@TempDir final Path tempDir) throws IOException {
        final File file = new File(tempDir.toFile(), "lines.txt");
        Files.write(file.toPath(), N.asList("a", "b", "c"), StandardCharsets.UTF_8);

        assertEquals(N.asList("a", "b", "c"), Stream.ofLines(file).toList());
        assertEquals(N.asList("b", "c"), Stream.ofLines(file.toPath()).skip(1).toList());
        assertEquals(3, Stream.ofLines(file, null).count());

        // Untraversed: the file is never opened, so closing a stream over a missing file does not fail.
        final File missing = new File(tempDir.toFile(), "missing.txt");
        Stream.ofLines(missing).close();

        // The missing file is reported on traversal, and again by a second traversal attempt of the same iterator.
        final Stream<String> s = Stream.ofLines(missing);
        final java.util.Iterator<String> iter = s.iterator();
        assertThrows(UncheckedIOException.class, iter::hasNext);
        assertThrows(UncheckedIOException.class, iter::hasNext);
        s.close();

        assertThrows(IllegalArgumentException.class, () -> Stream.ofLines(tempDir.toFile()).toList());
    }

    @Test
    public void testOfLinesReaderOwnership() {
        final AtomicInteger closes = new AtomicInteger();

        final Reader reader = new StringReader("x\ny\nz") {
            @Override
            public void close() {
                closes.incrementAndGet();
                super.close();
            }
        };

        // Not traversed: the caller asked for the Reader to be closed with the stream.
        Stream.ofLines(reader, true).close();
        assertEquals(1, closes.get());

        final AtomicInteger closes2 = new AtomicInteger();
        final Reader reader2 = new StringReader("x\ny\nz") {
            @Override
            public void close() {
                closes2.incrementAndGet();
                super.close();
            }
        };

        try (Stream<String> s = Stream.ofLines(reader2)) {
            assertEquals(N.asList("x", "y", "z"), s.toList());
        }

        assertEquals(0, closes2.get(), "a caller-owned Reader stays open");
    }

    // ---------------------------------------------------------------------------------------------------------------
    // flatten: randomized jagged input against a reference (exercises the active-row switch of the vertical iterator),
    // including partial traversal followed by count()/toList().
    // ---------------------------------------------------------------------------------------------------------------

    private static Integer[][] randomJagged(final Random rnd) {
        final int rows = rnd.nextInt(14);
        final Integer[][] a = new Integer[rows][];
        int value = 0;

        for (int r = 0; r < rows; r++) {
            final int kind = rnd.nextInt(10);

            if (kind == 0) {
                a[r] = null;
            } else {
                // Mostly short rows with an occasional long one: makes the vertical loop skip many rows per column.
                final int len = kind == 1 ? 20 + rnd.nextInt(30) : rnd.nextInt(4);
                a[r] = new Integer[len];

                for (int c = 0; c < len; c++) {
                    a[r][c] = value++;
                }
            }
        }

        return a;
    }

    private static List<Integer> referenceVertical(final Integer[][] a, final boolean aligned, final Integer pad) {
        final List<Integer> result = new ArrayList<>();
        int maxLen = 0;

        for (final Integer[] row : a) {
            maxLen = Math.max(maxLen, row == null ? 0 : row.length);
        }

        if (aligned && a.length == 1) {
            return a[0] == null ? result : N.asList(a[0]);
        }

        for (int c = 0; c < maxLen; c++) {
            for (final Integer[] row : a) {
                if (row != null && c < row.length) {
                    result.add(row[c]);
                } else if (aligned) {
                    result.add(pad);
                }
            }
        }

        return result;
    }

    private static List<Integer> referenceHorizontal(final Integer[][] a, final boolean aligned, final Integer pad) {
        final List<Integer> result = new ArrayList<>();
        int maxLen = 0;

        for (final Integer[] row : a) {
            maxLen = Math.max(maxLen, row == null ? 0 : row.length);
        }

        if (aligned && a.length == 1) {
            return a[0] == null ? result : N.asList(a[0]);
        }

        for (final Integer[] row : a) {
            final int len = row == null ? 0 : row.length;

            for (int c = 0; c < len; c++) {
                result.add(row[c]);
            }

            if (aligned && maxLen > 0) {
                for (int c = len; c < maxLen; c++) {
                    result.add(pad);
                }
            }
        }

        return result;
    }

    @Test
    public void testFlattenRandomizedAgainstReference() {
        final Random rnd = new Random(20261127L);
        final Integer pad = -1;

        for (int round = 0; round < 400; round++) {
            final Integer[][] a = randomJagged(rnd);

            final List<Integer> vertical = referenceVertical(a, false, null);
            final List<Integer> horizontal = referenceHorizontal(a, false, null);
            final List<Integer> alignedVertical = referenceVertical(a, true, pad);
            final List<Integer> alignedHorizontal = referenceHorizontal(a, true, pad);

            assertEquals(vertical, Stream.flatten(a, true).toList(), "vertical round " + round);
            assertEquals(horizontal, Stream.flatten(a, false).toList(), "horizontal round " + round);
            assertEquals(horizontal, Stream.flatten(a).toList(), "flatten(T[][]) round " + round);
            assertEquals(alignedVertical, Stream.flatten(a, pad, true).toList(), "aligned vertical round " + round);
            assertEquals(alignedHorizontal, Stream.flatten(a, pad, false).toList(), "aligned horizontal round " + round);

            // Partial traversal through next(), then the rest through toList()/count().
            final int k = vertical.isEmpty() ? 0 : rnd.nextInt(vertical.size() + 1);
            final ObjIteratorEx<Integer> it = (ObjIteratorEx<Integer>) Stream.flatten(a, true).iteratorEx();
            final List<Integer> head = new ArrayList<>();

            for (int i = 0; i < k; i++) {
                head.add(it.next());
            }

            assertEquals(vertical.subList(0, k), head, "vertical head round " + round);

            if (rnd.nextBoolean()) {
                assertEquals(vertical.subList(k, vertical.size()), it.toList(), "vertical tail round " + round);
            } else {
                assertEquals(vertical.size() - k, it.count(), "vertical tail count round " + round);
            }

            assertFalse(it.hasNext());

            final int ka = alignedHorizontal.isEmpty() ? 0 : rnd.nextInt(alignedHorizontal.size() + 1);
            assertEquals(alignedHorizontal.subList(ka, alignedHorizontal.size()), Stream.flatten(a, pad, false).skip(ka).toList(),
                    "aligned horizontal skip round " + round);
            assertEquals(alignedVertical.subList(Math.min(ka, alignedVertical.size()), alignedVertical.size()), Stream.flatten(a, pad, true).skip(ka).toList(),
                    "aligned vertical skip round " + round);
        }
    }

    @Test
    public void testFlattenDocumentedExamples() {
        final Integer[][] array2D = { { 1, 2, 3 }, { 4, 5 }, { 6 } };

        assertEquals(N.asList(1, 2, 3, 4, 5, 0, 6, 0, 0), Stream.flatten(array2D, 0, false).toList());
        assertEquals(N.asList(1, 4, 6, 2, 5, 0, 3, 0, 0), Stream.flatten(array2D, 0, true).toList());
        assertEquals(N.asList(1, 4, 6, 2, 5, 3), Stream.flatten(array2D, true).toList());

        assertEquals(0, Stream.flatten((Integer[][]) null, true).count());
        assertEquals(0, Stream.flatten(new Integer[][] { null, {} }, 0, true).count());
        assertEquals(N.asList(0, 0, 1, 2), Stream.flatten(new Integer[][] { null, { 1, 2 } }, 0, false).toList());
        assertEquals(N.asList(1, 2, 3), Stream.flatten(N.asList(N.asList(1), null, N.asList(2, 3))).toList());
        assertEquals(N.asList(1, 2, 3), Stream.flatten(new Integer[][][] { { { 1 }, null }, null, { { 2, 3 } } }).toList());
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Primitive zips: documented examples (including the implicitly typed lambdas that the Javadoc says compile).
    // ---------------------------------------------------------------------------------------------------------------

    @Test
    public void testPrimitiveZipDocumentedExamples() {
        assertEquals(N.asList("ax", "by", "c1"), Stream.zip(new char[] { 'a', 'b', 'c' }, new char[] { 'x', 'y' }, '0', '1', (x, y) -> "" + x + y).toList());
        assertEquals(N.asList(111, 122, 30),
                Stream.zip(new byte[] { 1, 12 }, new byte[] { 10, 20, 30 }, new byte[] { 100, 90 }, (byte) 0, (byte) 0, (byte) 0, (x, y, z) -> x + y + z)
                        .toList());
        assertEquals(N.asList(111, 24, 32),
                Stream.zip(com.landawn.abacus.util.ByteIterator.of((byte) 1, (byte) 2),
                        com.landawn.abacus.util.ByteIterator.of((byte) 10, (byte) 20, (byte) 30), com.landawn.abacus.util.ByteIterator.of((byte) 100), (byte) 0,
                        (byte) 1, (byte) 2, (x, y, z) -> x + y + z).toList());
        assertEquals(
                N.asList("[1, 10, 100]", "[2, 20, 2]", "[0, 30, 2]"), Stream
                        .zip(N.asList(ShortStream.of((short) 1, (short) 2), ShortStream.of((short) 10, (short) 20, (short) 30), ShortStream.of((short) 100)),
                                new short[] { 0, 1, 2 }, args -> java.util.Arrays.toString(args))
                        .toList());
        assertEquals(N.asList("1+10", "2+20"), Stream
                .zip(com.landawn.abacus.util.LongIterator.of(1L, 2L, 3L), com.landawn.abacus.util.LongIterator.of(10L, 20L), (long a, long b) -> a + "+" + b)
                .toList());
        assertEquals(N.asList("1+10+100", "2+20+0", "0+30+0"),
                Stream.zip(IntStream.of(1, 2), IntStream.of(10, 20, 30), IntStream.of(100), 0, 0, 0, (a, b, c) -> a + "+" + b + "+" + c).toList());
    }
}
