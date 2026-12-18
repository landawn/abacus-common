package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.UncheckedIOException;

class ExportDestinationTest extends TestBase {
    private static final class CountingStream extends ByteArrayOutputStream {
        int flushes;
        boolean closed;

        @Override
        public void flush() {
            flushes++;
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    private static final class FailingStream extends OutputStream {
        @Override
        public void write(final int value) throws IOException {
            throw new IOException("write rejected");
        }

        @Override
        public void close() {
            throw new AssertionError("caller owns the stream");
        }
    }

    private static final class FailingWriter extends Writer {
        @Override
        public void write(final char[] chars, final int offset, final int length) {
            // The error is visible only on flush.
        }

        @Override
        public void flush() throws IOException {
            throw new IOException("flush rejected");
        }

        @Override
        public void close() {
            throw new AssertionError("caller owns the writer");
        }
    }

    private static void checkFlush(final String expected, final Consumer<OutputStream> export) {
        final CountingStream target = new CountingStream();
        export.accept(target);
        assertEquals(expected, target.toString(StandardCharsets.UTF_8));
        assertFalse(target.closed);
        assertEquals(1, target.flushes);

        final CountingStream bytes = new CountingStream();
        final PrintStream stream = new PrintStream(bytes, false, StandardCharsets.UTF_8);
        export.accept(stream);
        assertEquals(expected, bytes.toString(StandardCharsets.UTF_8));
        assertFalse(bytes.closed);
        assertEquals(1, bytes.flushes);
        stream.print("tail");
        stream.flush();
        assertTrue(bytes.toString(StandardCharsets.UTF_8).endsWith("tail"));
    }

    private static void checkWriter(final Consumer<PrintWriter> export) {
        final PrintWriter target = new PrintWriter(new FailingWriter());
        assertThrows(UncheckedIOException.class, () -> export.accept(target));
        assertTrue(target.checkError());
    }

    private static void checkStream(final Consumer<PrintStream> export) {
        final PrintStream target = new PrintStream(new FailingStream(), false, StandardCharsets.UTF_8);
        assertThrows(UncheckedIOException.class, () -> export.accept(target));
        assertTrue(target.checkError());
    }

    @Test
    void printingPreservesColumnBoundariesAcrossGraphemesAndLongPadding() {
        final String width = "a".repeat(300);
        final String[] cells = { "中", "e\u0301", "👩‍💻", "\u0600", width };
        final Object[][] rows = new Object[cells.length][1];
        for (int row = 0; row < cells.length; row++) {
            rows[row][0] = cells[row];
        }

        final Dataset data = Dataset.rows(List.of("a"), rows);
        final StringBuilder output = new StringBuilder();
        data.println(0, data.size(), data.columnNames(), "# ", output);
        final List<String> lines = output.toString().lines().toList();
        assertEquals("# +" + "-".repeat(302) + "+", lines.getFirst());
        for (int row = 0; row < cells.length; row++) {
            final String line = lines.get(row + 3);
            assertEquals("# | " + Strings.padEndToDisplayWidth(cells[row], 300) + " |", line);
            assertEquals(306, Strings.displayWidth(line));
        }
    }

    @Test
    void rowLabelsWithoutColumnsKeepTheirBlankCellAndPrefix() {
        final Sheet<String, String, Integer> sheet = new Sheet<>(List.of("r"), List.of("c"));
        final StringBuilder output = new StringBuilder();
        sheet.println(List.of("r"), List.of(), "# ", output);
        assertEquals("#     +---+\n#     |   |\n# +---+   +\n# | r |   |\n# +---+---+\n", output.toString());
    }

    @Test
    void formattingFailureDoesNotWriteThePrefix() {
        final Object value = new Object() {
            @Override
            public String toString() {
                throw new IllegalStateException("conversion failed");
            }
        };

        final Dataset data = Dataset.rows(List.of("c"), new Object[][] { { 1 }, { value } });
        final Sheet<String, String, Object> sheet = Sheet.rows(List.of("r"), List.of("c"), new Object[][] { { value } });
        final StringBuilder output = new StringBuilder();
        assertThrows(IllegalStateException.class, () -> data.println(0, 2, data.columnNames(), "prefix", output));
        assertThrows(IllegalStateException.class, () -> sheet.println(sheet.rowKeySet(), sheet.columnKeySet(), "prefix", output));
        assertTrue(output.isEmpty());
    }

    @Test
    void successfulPrintWritersAreFlushedOnceAndRemainUsable() {
        final Dataset data = Dataset.rows(List.of("label"), new Object[][] { { 1 } });
        final Properties<String, String> properties = new Properties<>();
        properties.put("name", "value");
        for (final Consumer<PrintWriter> write : List.<Consumer<PrintWriter>> of(data::toJson, data::toXml, data::toCsv, data::println,
                output -> PropertiesUtil.store(properties, "header", output), output -> PropertiesUtil.storeToXml(properties, "items", false, output),
                output -> data.toCsv(0, data.size(), List.of(), output))) {
            final CountingStream destination = new CountingStream();
            final PrintWriter writer = new PrintWriter(destination, false, StandardCharsets.UTF_8);
            write.accept(writer);
            assertEquals(1, destination.flushes);
            assertFalse(destination.closed);
            writer.print("tail");
            writer.flush();
            assertTrue(destination.toString(StandardCharsets.UTF_8).endsWith("tail"));
        }
    }

    @Test
    void propertyStoresFlushPrintStreamsOnce() {
        final Properties<String, String> properties = new Properties<>();
        properties.put("first", "one");
        for (final Consumer<PrintStream> store : List.<Consumer<PrintStream>> of(stream -> PropertiesUtil.store(properties, null, stream),
                stream -> PropertiesUtil.storeToXml(properties, "items", false, stream))) {
            final CountingStream destination = new CountingStream();
            final PrintStream stream = new PrintStream(destination, false, StandardCharsets.UTF_8);
            store.accept(stream);
            assertTrue(destination.toString(StandardCharsets.UTF_8).contains("first"));
            assertEquals(1, destination.flushes);
            assertFalse(destination.closed);
        }
    }

    @Test
    void anEmptyCsvExportReportsFlushFailuresWithoutWritingOrClosing() {
        final Dataset data = Dataset.empty();
        checkWriter(data::toCsv);
        assertThrows(UncheckedIOException.class, () -> data.toCsv(new FailingWriter()));

        final OutputStream sink = new OutputStream() {
            @Override
            public void write(final int value) {
                throw new AssertionError("The selection has no columns");
            }

            @Override
            public void flush() throws IOException {
                throw new IOException("flush rejected");
            }

            @Override
            public void close() {
                throw new AssertionError("caller owns the stream");
            }
        };

        assertThrows(UncheckedIOException.class, () -> data.toCsv(sink));
        final PrintStream stream = new PrintStream(sink, false, StandardCharsets.UTF_8);
        assertThrows(UncheckedIOException.class, () -> data.toCsv(stream));
        assertTrue(stream.checkError());
    }

    @Test
    void evenAnEmptyExportDetectsEarlierSuppressedFailures() {
        final Dataset empty = Dataset.empty();
        final PrintStream stream = new PrintStream(new FailingStream(), false, StandardCharsets.UTF_8);
        stream.print("previous");
        assertThrows(UncheckedIOException.class, () -> empty.toCsv(stream));
    }

    @Test
    void propertyStoresFlushAnOrdinaryStreamOnce() {
        final CountingStream destination = new CountingStream();
        final Properties<String, String> properties = new Properties<>();
        properties.put("name", "value");
        PropertiesUtil.store(properties, null, destination);
        assertTrue(destination.toString(StandardCharsets.ISO_8859_1).contains("name=value"));
        assertEquals(1, destination.flushes);
        assertFalse(destination.closed);
    }

    @Test
    void byteExportsFlushOnceAndLeaveTheDestinationOpen() {
        final Dataset data = Dataset.rows(List.of("label"), new Object[][] { { "中文" } });
        for (final List<String> columns : List.of(data.columnNames(), List.<String> of())) {
            for (int rowCount = 0; rowCount <= 1; rowCount++) {
                final int end = rowCount;
                checkFlush(data.toJson(0, end, columns), target -> data.toJson(0, end, columns, target));
                checkFlush(data.toXml(0, end, columns), target -> data.toXml(0, end, columns, target));
                checkFlush(data.toCsv(0, end, columns), target -> data.toCsv(0, end, columns, target));
            }
        }
    }

    @Test
    void exportsDetectErrorsSuppressedByPrintWriter() {
        final Dataset data = Dataset.rows(List.of("id"), new Object[][] { { 1 } });
        checkWriter(data::toJson);
        checkWriter(data::toXml);
        checkWriter(data::toCsv);
        checkWriter(target -> data.toJson(0, 1, List.of(), target));
        checkWriter(target -> data.toXml(0, 1, List.of(), target));
    }

    @Test
    void exportsDetectErrorsSuppressedByPrintStream() {
        final Dataset data = Dataset.rows(List.of("id"), new Object[][] { { 1 } });
        checkStream(data::toJson);
        checkStream(data::toXml);
        checkStream(data::toCsv);
        checkStream(target -> data.toJson(0, 1, List.of(), target));
        checkStream(target -> data.toXml(0, 1, List.of(), target));
    }

    @Test
    void printingReportsSuppressedErrorsEvenForAnEmptyBox() {
        final Dataset data = Dataset.empty();
        final Sheet<String, String, Integer> sheet = new Sheet<>(List.of("row"), List.of("id"));
        checkWriter(data::println);
        checkStream(data::println);
        checkWriter(sheet::println);
        checkStream(sheet::println);
    }

    @Test
    void propertyStoresReportSuppressedErrors() {
        final Properties<String, String> properties = new Properties<>();
        properties.put("first", "one");
        checkWriter(target -> PropertiesUtil.store(properties, null, target));
        checkStream(target -> PropertiesUtil.store(properties, null, target));
        checkWriter(target -> PropertiesUtil.storeToXml(properties, "items", false, target));
        checkStream(target -> PropertiesUtil.storeToXml(properties, "items", false, target));
    }
}
