package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.lang.ref.Reference;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.ConcurrentModificationException;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

/**
 * Regression tests for the 2026-12-06 re-check of an external review of the working copy on r177.
 */
public class Recheck20261206UtilTest extends TestBase {

    /**
     * Issue 1: on Windows a lone element made only of spaces, or of dots and spaces (" ", ". "), does not exist, but the
     * trailing-self-reference peeling mapped it to "." - the working directory, whose files were then visited (and, with
     * the filterless overload, deleted). The filter here rejects everything, so a regression deletes nothing.
     */
    @Test
    public void testDeleteFilesFromDirectoryNeverVisitsWorkingDirectoryForNonexistentBlankName() {
        for (final String name : new String[] { " ", "  ", ". ", " . " }) {
            final File dir = new File(name);

            if (dir.exists()) {
                continue; // not this platform's case
            }

            final List<File> visited = new ArrayList<>();

            assertFalse(IOUtil.deleteFilesFromDirectory(dir, (parent, file) -> {
                visited.add(file);
                return false;
            }), "'" + name + "'");
            assertTrue(visited.isEmpty(), "'" + name + "' visited " + visited);
        }
    }

    /**
     * Issue 3: a custom iterator that overrides advance(long) inherits an advanceReportingEnd that never reports the
     * end, so a huge gap between grouped windows was skipped 1,024 elements at a time over an exhausted source.
     */
    @Test
    public void testGroupedGapSkipStopsOnceCustomSourceIsExhausted() {
        final AtomicInteger advanceCalls = new AtomicInteger();
        final Throwables.Iterator<Integer, RuntimeException> source = new Throwables.Iterator<>() {
            private int idx = 0;

            @Override
            public boolean hasNext() {
                return idx < 6;
            }

            @Override
            public Integer next() {
                if (idx >= 6) {
                    throw new NoSuchElementException();
                }
                return idx++;
            }

            @Override
            public void advance(final long n) {
                advanceCalls.incrementAndGet();
                idx = (int) Math.min(6, idx + Math.max(0, n));
            }
        };

        final List<String> pairs = new ArrayList<>();
        Seq.of(source).split(2).forEachPair(1_000_002, (a, b) -> pairs.add(a + "|" + b));

        assertEquals(List.of("[0, 1]|[2, 3]"), pairs);
        assertTrue(advanceCalls.get() <= 2, "advance calls: " + advanceCalls.get());
    }

    /**
     * Issue 8: the row sub-list compared only the column count, so removing column a and adding d made index 0 of
     * getRow(0).subList(0, 1) silently read b.
     */
    @Test
    public void testRowSubListDetectsSameCountColumnReplacement() {
        final Dataset ds = Dataset.rows(List.of("a", "b", "c"), new Object[][] { { 1, 2, 3 } });
        final List<Object> sub = ds.getRow(0).subList(0, 1);
        final List<Object> wide = ds.getRow(0).subList(0, 3);
        assertEquals(List.of(1), sub);

        ds.removeColumn("a");
        ds.addColumn("d", List.of(4));

        assertEquals(1, sub.size());
        assertThrows(ConcurrentModificationException.class, () -> sub.get(0));
        assertThrows(ConcurrentModificationException.class, () -> new ArrayList<>(sub));
        assertThrows(ConcurrentModificationException.class, () -> wide.subList(0, 1));

        // A swap keeps the count and every column, but moves them.
        final Dataset swapped = Dataset.rows(List.of("a", "b", "c"), new Object[][] { { 1, 2, 3 } });
        final List<Object> middle = swapped.getRow(0).subList(1, 3);
        swapped.swapColumns("b", "c");
        assertThrows(ConcurrentModificationException.class, () -> middle.get(0));

        // An untouched column schema still reads through, and a fresh sub-list follows the new columns.
        final List<Object> fresh = ds.getRow(0).subList(0, 3);
        assertEquals(List.of(2, 3, 4), fresh);
        ds.set(0, 0, 20);
        assertEquals(List.of(20, 3, 4), fresh);
    }

    private static final class Marker {
    }

    /**
     * Issue 9: the tail of splitAt(Predicate) captured the boundary element in a local, which javac keeps in a final
     * synthetic field (val$boundary) for the iterator's lifetime; after the tail has delivered it, nothing reachable
     * from the tail (or from the split iterator) may still hold it. Checked by walking the library objects' fields, so
     * the result does not depend on the garbage collector.
     */
    @Test
    public void testSplitAtTailReleasesDeliveredBoundary() throws Exception {
        final Object[] produced = new Object[1];
        final Throwables.Iterator<Object, RuntimeException> source = new Throwables.Iterator<>() {
            private int idx = 0;

            @Override
            public boolean hasNext() {
                return idx < 3;
            }

            @Override
            public Object next() {
                if (idx >= 3) {
                    throw new NoSuchElementException();
                }

                if (idx++ == 1) {
                    final Object marker = new Marker();
                    produced[0] = marker;
                    return marker;
                }

                return "x" + idx;
            }
        };

        final Throwables.Iterator<Seq<Object, RuntimeException>, RuntimeException> parts = Seq.of(source).splitAt(x -> x instanceof Marker).iteratorEx();
        assertEquals(List.of("x1"), parts.next().toList());
        final Throwables.Iterator<Object, RuntimeException> tail = parts.next().iteratorEx();

        final Object boundary = tail.next();
        assertTrue(boundary instanceof Marker);
        assertTrue(boundary == produced[0]);
        produced[0] = null;

        assertNull(findPathTo(boundary, tail, parts), "the delivered boundary element is still reachable from the tail");

        assertTrue(tail.hasNext());
        assertEquals("x3", tail.next());
    }

    /**
     * Breadth-first search, through the instance fields of com.landawn.abacus objects (not into JDK objects or
     * arrays, which the iterators here do not use to hold the element), for {@code target}; returns the field path
     * that reaches it, or {@code null}.
     */
    private static String findPathTo(final Object target, final Object... roots) throws IllegalAccessException {
        final java.util.IdentityHashMap<Object, String> seen = new java.util.IdentityHashMap<>();
        final java.util.ArrayDeque<Object> queue = new java.util.ArrayDeque<>();

        for (final Object root : roots) {
            seen.put(root, root.getClass().getName());
            queue.add(root);
        }

        while (!queue.isEmpty()) {
            final Object current = queue.poll();

            for (Class<?> cls = current.getClass(); cls != null && cls.getName().startsWith("com.landawn.abacus."); cls = cls.getSuperclass()) {
                for (final java.lang.reflect.Field field : cls.getDeclaredFields()) {
                    if (java.lang.reflect.Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) {
                        continue;
                    }

                    field.setAccessible(true);
                    final Object value = field.get(current);

                    if (value == target) {
                        return seen.get(current) + "." + field.getName();
                    }

                    if (value != null && value.getClass().getName().startsWith("com.landawn.abacus.") && !seen.containsKey(value)) {
                        seen.put(value, seen.get(current) + "." + field.getName());
                        queue.add(value);
                    }
                }
            }
        }

        return null;
    }

    private static boolean isExplicitGcDisabled() {
        return java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments().contains("-XX:+DisableExplicitGC");
    }

    /**
     * Second re-check of issue 8: the sub-list's column snapshot must not keep a removed column's values alive.
     */
    @Test
    public void testRowSubListDoesNotRetainRemovedColumn() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse(isExplicitGcDisabled(), "System.gc() is a no-op");

        final Dataset ds = Dataset.rows(List.of("a", "b"), new Object[][] { { 1, "x" }, { new Marker(), "y" } });
        final WeakReference<Object> marker = new WeakReference<>(ds.get(1, 0));
        final List<Object> sub = ds.getRow(0).subList(0, 1);
        assertEquals(List.of(1), sub);

        ds.removeColumn("a");

        for (int i = 0; i < 50 && marker.get() != null; i++) {
            System.gc();
            Thread.sleep(20);
        }

        assertNull(marker.get(), "the retained sub-list keeps the removed column alive");
        assertThrows(ConcurrentModificationException.class, () -> sub.get(0));
        Reference.reachabilityFence(sub);
    }

    /** A charset whose first newEncoder()/newDecoder() succeeds and every later one throws. */
    private static final class OnceCharset extends java.nio.charset.Charset {
        final AtomicInteger encoders = new AtomicInteger();
        final AtomicInteger decoders = new AtomicInteger();

        OnceCharset() {
            super("x-recheck-once", null);
        }

        @Override
        public boolean contains(final java.nio.charset.Charset cs) {
            return java.nio.charset.StandardCharsets.UTF_8.contains(cs);
        }

        @Override
        public java.nio.charset.CharsetEncoder newEncoder() {
            if (encoders.incrementAndGet() > 1) {
                throw new IllegalStateException("second encoder");
            }
            return java.nio.charset.StandardCharsets.UTF_8.newEncoder();
        }

        @Override
        public java.nio.charset.CharsetDecoder newDecoder() {
            if (decoders.incrementAndGet() > 1) {
                throw new IllegalStateException("second decoder");
            }
            return java.nio.charset.StandardCharsets.UTF_8.newDecoder();
        }
    }

    /**
     * Second re-check of issue 2: FileWriter/FileReader create their encoder/decoder after opening (and truncating) the
     * file, so a probe in advance did not protect against a charset that succeeds once and then throws. The encoder or
     * decoder is now created once, before the file is touched, and handed over.
     */
    @Test
    public void testCustomCharsetEncoderAndDecoderAreCreatedOnceBeforeOpen() throws Exception {
        final File dir = java.nio.file.Files.createTempDirectory("recheck20261206").toFile();

        try {
            final File file = new File(dir, "data.txt");
            java.nio.file.Files.writeString(file.toPath(), "keep");

            final OnceCharset writeCharset = new OnceCharset();

            try (java.io.Writer writer = IOUtil.newFileWriter(file, writeCharset)) {
                writer.write("h\u00e9llo");
            }

            assertEquals(1, writeCharset.encoders.get());
            assertEquals("h\u00e9llo", java.nio.file.Files.readString(file.toPath()));

            final OnceCharset appendCharset = new OnceCharset();

            try (java.io.Writer writer = IOUtil.newFileWriter(file, appendCharset, true)) {
                writer.write("!");
            }

            assertEquals(1, appendCharset.encoders.get());
            assertEquals("h\u00e9llo!", java.nio.file.Files.readString(file.toPath()));

            final OnceCharset readCharset = new OnceCharset();

            try (java.io.Reader reader = IOUtil.newFileReader(file, readCharset)) {
                assertEquals("h\u00e9llo!", IOUtil.readAllToString(reader));
            }

            assertEquals(1, readCharset.decoders.get());
            assertTrue(file.delete(), "the reader left the file open");

            // A JDK charset takes the unwrapped path and still works.
            final File other = new File(dir, "other.txt");

            try (java.io.FileWriter writer = IOUtil.newFileWriter(other, java.nio.charset.StandardCharsets.UTF_8)) {
                writer.write("\u00e9");
            }

            try (java.io.Reader reader = IOUtil.newFileReader(other, java.nio.charset.StandardCharsets.UTF_8)) {
                assertEquals("\u00e9", IOUtil.readAllToString(reader));
            }
        } finally {
            IOUtil.deleteRecursivelyIfExists(dir);
        }
    }

    /** A charset whose encoder (or decoder) throws from its onMalformedInput hook, every time. */
    private static final class FailingHookCharset extends java.nio.charset.Charset {
        private final boolean failEncoder;

        FailingHookCharset(final boolean failEncoder) {
            super(failEncoder ? "x-recheck-encoder-hook" : "x-recheck-decoder-hook", null);
            this.failEncoder = failEncoder;
        }

        @Override
        public boolean contains(final java.nio.charset.Charset cs) {
            return java.nio.charset.StandardCharsets.UTF_8.contains(cs);
        }

        @Override
        public java.nio.charset.CharsetEncoder newEncoder() {
            if (!failEncoder) {
                return java.nio.charset.StandardCharsets.UTF_8.newEncoder();
            }

            return new java.nio.charset.CharsetEncoder(this, 1.1f, 3.0f) {
                @Override
                protected java.nio.charset.CoderResult encodeLoop(final java.nio.CharBuffer in, final java.nio.ByteBuffer out) {
                    throw new UnsupportedOperationException();
                }

                @Override
                protected void implOnMalformedInput(final java.nio.charset.CodingErrorAction newAction) {
                    throw new IllegalStateException("encoder hook");
                }
            };
        }

        @Override
        public java.nio.charset.CharsetDecoder newDecoder() {
            if (failEncoder) {
                return java.nio.charset.StandardCharsets.UTF_8.newDecoder();
            }

            return new java.nio.charset.CharsetDecoder(this, 1.0f, 1.0f) {
                @Override
                protected java.nio.charset.CoderResult decodeLoop(final java.nio.ByteBuffer in, final java.nio.CharBuffer out) {
                    throw new UnsupportedOperationException();
                }

                @Override
                protected void implOnMalformedInput(final java.nio.charset.CodingErrorAction newAction) {
                    throw new IllegalStateException("decoder hook");
                }
            };
        }
    }

    /**
     * Third re-check of issue 2: the JDK configures the encoder/decoder (onMalformedInput/onUnmappableCharacter) after
     * the open, through overridable hooks; the prepared one is configured before the file is touched, so a hook that
     * always fails fails then - the file keeps its content and is not left open.
     */
    @Test
    public void testFailingEncoderOrDecoderHookFailsBeforeOpen() throws Exception {
        final File dir = java.nio.file.Files.createTempDirectory("recheck20261206").toFile();

        try {
            final File file = new File(dir, "data.txt");
            java.nio.file.Files.writeString(file.toPath(), "keep");

            assertEquals("encoder hook",
                    assertThrows(IllegalStateException.class, () -> IOUtil.newFileWriter(file, new FailingHookCharset(true))).getMessage());
            assertEquals("keep", java.nio.file.Files.readString(file.toPath()));

            assertEquals("decoder hook",
                    assertThrows(IllegalStateException.class, () -> IOUtil.newFileReader(file, new FailingHookCharset(false))).getMessage());
            assertTrue(file.delete(), "a failed reader left the file open");
        } finally {
            IOUtil.deleteRecursivelyIfExists(dir);
        }
    }
}
