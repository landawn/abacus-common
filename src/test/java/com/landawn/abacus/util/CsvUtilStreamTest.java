package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.NoCachingNoUpdating.DisposableArray;
import com.landawn.abacus.util.stream.Stream;

public class CsvUtilStreamTest extends CsvUtilTestSupport {

    // stream

    @Test
    public void testStream_BeanClass() {
        try (Stream<Person> stream = CsvUtil.stream(testCsvFile, Person.class)) {
            List<Person> persons = stream.toList();
            assertEquals(5, persons.size());
            assertEquals("John", persons.get(0).getName());
        }
        try (Stream<Person> stream = CsvUtil.stream(testCsvFile, List.of("id", "name", "age"), Person.class)) {
            assertEquals(5, stream.toList().size());
        }
        try (Stream<Person> stream = CsvUtil.stream(new StringReader(testCsvContent), Person.class, true)) {
            assertEquals(5, stream.toList().size());
        }
        try (Stream<Person> stream = CsvUtil.stream(new StringReader(testCsvContent), List.of("id", "name"), Person.class, true)) {
            assertEquals(5, stream.toList().size());
        }
        try (Stream<Person> stream = CsvUtil.stream(testCsvFile, null, 0, Long.MAX_VALUE, Fn.alwaysTrue(), Person.class)) {
            assertEquals(5, stream.toList().size());
        }
        try (Stream<Person> stream = CsvUtil.stream(testCsvFile, List.of("id", "name", "age"), 0, 2, Fn.alwaysTrue(), Person.class)) {
            assertEquals(2, stream.toList().size());
        }
        try (Stream<Person> stream = CsvUtil.stream(new StringReader(testCsvContent), List.of("id", "name"), 1, 2, Fn.alwaysTrue(), Person.class, true)) {
            assertEquals(2, stream.toList().size());
        }
    }

    @Test
    public void testStream_BeanTargetRejectsUnknownPropertyInWholeHeaderSelection() {
        // Partial explicit selection naming a column the bean has no property for is rejected ...
        try (Stream<CsvUtilTestSupport.Person> partial = CsvUtil.stream(new StringReader("id,unknownColumn,name\n1,x,John\n"), List.of("id", "unknownColumn"),
                CsvUtilTestSupport.Person.class, true)) {
            assertThrows(IllegalArgumentException.class, partial::toList);
        }

        // ... and so is an explicit selection that happens to name every header column.
        try (Stream<CsvUtilTestSupport.Person> whole = CsvUtil.stream(new StringReader("id,unknownColumn\n1,x\n"), List.of("unknownColumn", "id"),
                CsvUtilTestSupport.Person.class, true)) {
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, whole::toList);
            assertTrue(ex.getMessage().contains("unknownColumn"));
        }

        // A null (unspecified) selection still skips header columns the bean does not have.
        try (Stream<CsvUtilTestSupport.Person> all = CsvUtil.stream(new StringReader("id,unknownColumn\n1,x\n"), null, CsvUtilTestSupport.Person.class, true)) {
            List<CsvUtilTestSupport.Person> persons = all.toList();
            assertEquals(1, persons.size());
            assertEquals("1", persons.get(0).getId());
        }
    }

    @Test
    public void testStream_EdgeCase() throws IOException {
        try (Stream<Person> stream = CsvUtil.stream(testCsvFile, null, 0, 0, Fn.alwaysTrue(), Person.class)) {
            assertEquals(0, stream.toList().size());
        }
        try (Stream<Person> stream = CsvUtil.stream(testCsvFile, null, 100, Long.MAX_VALUE, Fn.alwaysTrue(), Person.class)) {
            assertEquals(0, stream.toList().size());
        }
        try (Stream<Person> stream = CsvUtil.stream(new StringReader(""), Person.class, true)) {
            assertEquals(0, stream.toList().size());
        }
        try (Stream<String> stream = CsvUtil.stream(new StringReader(""), (columns, row) -> row.get(0), true)) {
            assertEquals(0, stream.toList().size());
        }
        File emptyFile = tempDir.resolve("empty.csv").toFile();
        Files.writeString(emptyFile.toPath(), "");
        try (Stream<Map> stream = CsvUtil.stream(emptyFile, Map.class)) {
            assertEquals(0, stream.toList().size());
        }
        File headerOnly = tempDir.resolve("header_only.csv").toFile();
        Files.writeString(headerOnly.toPath(), "id,name,age\n");
        try (Stream<Map> stream = CsvUtil.stream(headerOnly, Map.class)) {
            assertEquals(0, stream.toList().size());
        }

        assertThrows(IllegalArgumentException.class, () -> CsvUtil.stream(testCsvFile, null, -1, 10, Fn.alwaysTrue(), Person.class));
        assertThrows(IllegalArgumentException.class, () -> CsvUtil.stream(testCsvFile, null, 0, -1, Fn.alwaysTrue(), Person.class));
        assertThrows(IllegalArgumentException.class, () -> CsvUtil.stream(testCsvFile, null, -1, 10, Fn.alwaysTrue(),
                (BiFunction<List<String>, DisposableArray<String>, String>) (c, r) -> r.get(0)));
        assertThrows(IllegalArgumentException.class,
                () -> CsvUtil.stream(new StringReader("id\n1\n"), (BiFunction<List<String>, DisposableArray<String>, String>) null, false));

        try (Stream<Person> stream = CsvUtil.stream(new StringReader("id,name,unknownColumn\n1,John,val"), List.of("unknownColumn"), Person.class, false)) {
            assertThrows(IllegalArgumentException.class, stream::toList);
        }
        try (Stream<Person> stream = CsvUtil.stream(new StringReader("id,name,age\n1,John,25"), List.of("nonexistent"), Person.class, false)) {
            assertThrows(IllegalArgumentException.class, stream::toList);
        }
        try (Stream<String> stream = CsvUtil.stream(new StringReader("id,name\n1,John"), List.of("id", "name"), 0, Long.MAX_VALUE, Fn.alwaysTrue(),
                String.class, false)) {
            assertThrows(IllegalArgumentException.class, stream::toList);
        }
    }

    @Test
    public void testStream_EmptySelectColumns() {
        try (Stream<Person> stream = CsvUtil.stream(testCsvFile, List.of(), Person.class)) {
            assertNotNull(stream.toList());
        }
        try (Stream<Person> stream = CsvUtil.stream(new StringReader(testCsvContent), List.of(), Person.class, true)) {
            assertNotNull(stream.toList());
        }
        try (Stream<String> stream = CsvUtil.stream(testCsvFile, List.of(), (columns, row) -> columns.toString())) {
            assertNotNull(stream.toList());
        }
    }

    @Test
    public void testStream_EmptySourceRecyclesBorrowedBufferedReader() {
        List<java.io.BufferedReader> drainedReaders = new ArrayList<>();
        java.io.BufferedReader markerReader = null;
        java.io.BufferedReader nextReader = null;
        try {
            for (int i = 0; i < 64; i++) {
                drainedReaders.add(Objectory.createBufferedReader("drain-" + i));
            }
            markerReader = Objectory.createBufferedReader("marker");
            Objectory.recycle(markerReader);
            try (Stream<String> stream = CsvUtil.stream(new StringReader(""), null, 0, Long.MAX_VALUE, Fn.alwaysTrue(), (columns, row) -> row.get(0), false)) {
                assertTrue(stream.toList().isEmpty());
            }
            nextReader = Objectory.createBufferedReader("next");
            assertSame(markerReader, nextReader);
        } finally {
            if (nextReader != null && nextReader != markerReader) {
                Objectory.recycle(nextReader);
            }
            if (markerReader != null) {
                Objectory.recycle(markerReader);
            }
            for (java.io.BufferedReader reader : drainedReaders) {
                Objectory.recycle(reader);
            }
        }
    }

    @Test
    public void testStream_ParserCaptureAndClose() {
        CsvUtil.setHeaderParser(CsvUtil.CSV_HEADER_PARSER_IN_JSON);
        CsvUtil.setLineParser(CsvUtil.CSV_LINE_PARSER_IN_JSON);
        Stream<String> stream = CsvUtil.stream(new StringReader("[\"id\",\"name\"]\n[\"1\",\"Ada\"]\n"), (columns, row) -> row.get(1), false);
        CsvUtil.resetHeaderParser();
        CsvUtil.resetLineParser();
        try (stream) {
            assertEquals(List.of("Ada"), stream.toList());
        }

        TrackingReader closed = new TrackingReader(new StringReader("id,name\n1,John\n2,Jane\n"));
        try (Stream<Object[]> s = CsvUtil.stream(closed, Object[].class, true)) {
            s.toList();
        }
        assertTrue(closed.closed);

        TrackingReader kept = new TrackingReader(new StringReader("id,name\n1,John\n"));
        try (Stream<Object[]> s = CsvUtil.stream(kept, Object[].class, false)) {
            s.toList();
        }
        assertFalse(kept.closed);

        TrackingReader failed = new TrackingReader(new StringReader("id,name\n1,John\n"));
        Stream<Object[]> failing = CsvUtil.stream(failed, List.of("missing"), Object[].class, true);
        try {
            assertThrows(IllegalArgumentException.class, failing::toList);
            assertTrue(failed.closed);
        } finally {
            failing.close();
        }
    }

    @Test
    public void testStream_RowMapper() throws IOException {
        BiFunction<List<String>, DisposableArray<String>, Person> personMapper = (columns, row) -> new Person(row.get(0), row.get(1),
                Integer.parseInt(row.get(2)), Boolean.parseBoolean(row.get(3)));
        try (Stream<Person> stream = CsvUtil.stream(testCsvFile, personMapper)) {
            List<Person> persons = stream.toList();
            assertEquals(5, persons.size());
            assertEquals("John", persons.get(0).getName());
        }
        try (Stream<Person> stream = CsvUtil.stream(testCsvFile, List.of("id", "name", "age"), (columns, row) -> {
            Person p = new Person();
            p.setId(row.get(0));
            p.setName(row.get(1));
            p.setAge(Integer.parseInt(row.get(2)));
            return p;
        })) {
            assertEquals(5, stream.toList().size());
        }
        try (Stream<String> stream = CsvUtil.stream(new StringReader(testCsvContent), (columns, row) -> row.get(1), true)) {
            assertEquals(5, stream.toList().size());
        }
        try (Stream<String> stream = CsvUtil.stream(new StringReader(testCsvContent), List.of("name", "age"), (columns, row) -> row.get(0) + ":" + row.get(1),
                true)) {
            List<String> results = stream.toList();
            assertEquals(5, results.size());
            assertEquals("John:25", results.get(0));
        }
        try (Stream<String> stream = CsvUtil.stream(testCsvFile, (columns, row) -> row.get(1))) {
            assertEquals("John", stream.toList().get(0));
        }
        try (Stream<String> stream = CsvUtil.stream(testCsvFile, List.of("name"), (columns, row) -> row.get(0))) {
            assertEquals(5, stream.toList().size());
        }
        try (Stream<String> stream = CsvUtil.stream(testCsvFile, null, 0, Long.MAX_VALUE, Fn.alwaysTrue(), (columns, row) -> row.get(0) + ":" + row.get(1))) {
            assertEquals("1:John", stream.toList().get(0));
        }
        try (Stream<String> stream = CsvUtil.stream(testCsvFile, null, 1, 2, Fn.alwaysTrue(), (columns, row) -> row.get(1))) {
            assertEquals(2, stream.toList().size());
        }
        try (Reader reader = new StringReader(testCsvContent)) {
            List<String> result = CsvUtil.stream(reader, null, 0, Long.MAX_VALUE, row -> !"false".equals(row[3]), (columns, row) -> row.get(1), false).toList();
            assertEquals(3, result.size());
        }
        try (Stream<String> stream = CsvUtil.stream(new StringReader(testCsvContent), List.of("name", "age"), 0, Long.MAX_VALUE, Fn.alwaysTrue(),
                (columns, row) -> row.get(0), true)) {
            assertEquals(5, stream.toList().size());
        }
    }

    @Test
    public void testStream_ScalarTargetTypeReportsSelectedColumnCount() {
        Stream<String> zeroColumns = CsvUtil.stream(new StringReader("a,b\n1,2\n"), List.of(), String.class, true);
        try {
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, zeroColumns::toList);
            assertTrue(ex.getMessage().contains("only supported when exactly one column is selected"));
            assertTrue(ex.getMessage().contains("0 column(s) are selected"));
        } finally {
            zeroColumns.close();
        }

        Stream<String> twoColumns = CsvUtil.stream(new StringReader("a,b\n1,2\n"), null, String.class, true);
        try {
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, twoColumns::toList);
            assertTrue(ex.getMessage().contains("java.lang.String"));
            assertTrue(ex.getMessage().contains("2 column(s) are selected"));
        } finally {
            twoColumns.close();
        }

        try (Stream<String> oneColumn = CsvUtil.stream(new StringReader("a,b\n1,2\n"), List.of("b"), String.class, true)) {
            assertEquals(List.of("2"), oneColumn.toList());
        }
    }

    @Test
    public void testStream_SingleValueTargetThatLooksLikeBeanIsConvertedAsOneValue() {
        try (Stream<java.util.GregorianCalendar> stream = CsvUtil.stream(new StringReader("d,x\n2020-01-01T00:00:00Z,1\n"), List.of("d"),
                java.util.GregorianCalendar.class, true)) {
            List<java.util.GregorianCalendar> result = stream.toList();
            assertEquals(1, result.size());
            assertEquals(1577836800000L, result.get(0).getTimeInMillis());
        }
    }

    @Test
    public void testStream_TargetTypes() {
        try (Stream<Map> stream = CsvUtil.stream(testCsvFile, Map.class)) {
            List<Map> maps = stream.toList();
            assertEquals(5, maps.size());
            assertTrue(maps.get(0).containsKey("name"));
        }
        try (Stream<List> stream = CsvUtil.stream(testCsvFile, List.class)) {
            List<List> lists = stream.toList();
            assertEquals(5, lists.size());
            assertEquals(4, lists.get(0).size());
        }
        try (Stream<Object[]> stream = CsvUtil.stream(testCsvFile, Object[].class)) {
            List<Object[]> arrays = stream.toList();
            assertEquals(5, arrays.size());
            assertEquals(4, arrays.get(0).length);
        }
        try (Stream<Integer[]> stream = CsvUtil.stream(new StringReader("a,b\n1,2\n3,4\n"), Integer[].class, true)) {
            List<Integer[]> rows = stream.toList();
            assertEquals(2, rows.size());
            assertEquals(Integer.valueOf(1), rows.get(0)[0]);
            assertEquals(Integer.valueOf(4), rows.get(1)[1]);
        }
        try (Stream<String> stream = CsvUtil.stream(new StringReader("name\nJohn\nJane\n"), String.class, true)) {
            assertEquals(List.of("John", "Jane"), stream.toList());
        }
        try (Stream<Integer> stream = CsvUtil.stream(new StringReader("age\n25\n30\n"), Integer.class, true)) {
            assertEquals(List.of(25, 30), stream.toList());
        }
    }

    // ---- deep review 2026-10-27 G137 begin ----

    /** Counts the read calls and characters delivered by the caller's reader. */
    private static final class CountingReader extends Reader {
        private final StringReader in;
        private int reads;
        private long chars;
        private boolean closed;

        CountingReader(final String text) {
            in = new StringReader(text);
        }

        @Override
        public int read(final char[] cbuf, final int off, final int len) throws IOException {
            reads++;
            final int n = in.read(cbuf, off, len);

            if (n > 0) {
                chars += n;
            }

            return n;
        }

        @Override
        public void close() {
            closed = true;
            in.close();
        }
    }

    private static String csvWithManyRows() {
        final StringBuilder sb = new StringBuilder("a,b\n");

        for (int i = 0; i < 20000; i++) {
            sb.append(i).append(',').append(i * 2).append('\n');
        }

        return sb.toString();
    }

    // G035-02: the stream(Reader, ...) engines wrap their work in Stream.defer. When the deferred supplier failed (here: a
    // missing selected column), closing the stream - which the terminal operation does - ran the supplier again: it read
    // another block from the caller's reader, parsed a data fragment as the header and attached that second failure
    // ("... not found in CSV header: [3608]") as a suppressed exception.
    @Test
    public void testStreamWithMissingColumnDoesNotReadCallerReaderAgainOnClose() {
        final String csv = csvWithManyRows();
        final BiFunction<List<String>, DisposableArray<String>, String> rowMapper = (columns, row) -> row.get(0);

        for (final boolean closeReader : new boolean[] { false, true }) {
            for (final boolean useRowMapper : new boolean[] { false, true }) {
                final String what = "closeReader=" + closeReader + ", rowMapper=" + useRowMapper;

                // A failed traversal through the iterator, then an explicit close: close reads nothing and throws nothing.
                final CountingReader reader = new CountingReader(csv);
                final Stream<?> stream = useRowMapper ? CsvUtil.stream(reader, List.of("zzz"), rowMapper, closeReader)
                        : CsvUtil.stream(reader, List.of("zzz"), Clazz.<String, Object> ofMap(), closeReader);
                final IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, () -> stream.iterator().hasNext(), what);
                assertTrue(failure.getMessage().contains("[zzz]") && failure.getMessage().contains("[a, b]"), failure.getMessage());
                final int readsAtFailure = reader.reads;
                final long charsAtFailure = reader.chars;
                stream.close();
                assertEquals(readsAtFailure, reader.reads, what);
                assertEquals(charsAtFailure, reader.chars, what);
                assertEquals(closeReader, reader.closed, what);

                // A terminal operation: the same reads, and no suppressed exception.
                final CountingReader reader2 = new CountingReader(csv);
                final IllegalArgumentException failure2 = assertThrows(IllegalArgumentException.class,
                        () -> (useRowMapper ? CsvUtil.stream(reader2, List.of("zzz"), rowMapper, closeReader)
                                : CsvUtil.stream(reader2, List.of("zzz"), Clazz.<String, Object> ofMap(), closeReader)).count(),
                        what);
                assertEquals(failure.getMessage(), failure2.getMessage(), what);
                assertEquals(0, failure2.getSuppressed().length, what);
                assertEquals(readsAtFailure, reader2.reads, what);
                assertEquals(charsAtFailure, reader2.chars, what);
                assertEquals(closeReader, reader2.closed, what);
            }
        }

        // Unchanged: a selection that exists streams every row once.
        final CountingReader ok = new CountingReader(csv);
        assertEquals(20000, CsvUtil.stream(ok, List.of("b"), Clazz.<String, Object> ofMap(), false).count());
        assertFalse(ok.closed);
    }

    // ---- deep review 2026-10-27 G137 end ----

    @Test
    public void testStream_ClosingUnconsumedStreamDoesNotReadOrValidateSource() {
        final CountingReader r1 = new CountingReader("a,b\n1,2\n");
        CsvUtil.stream(r1, List.of("missingCol"), Person.class, false).close();
        assertEquals(0, r1.reads);
        assertFalse(r1.closed);
        assertEquals("a,b\n1,2\n", IOUtil.readAllToString(r1));

        final CountingReader r2 = new CountingReader("a,b\n1,2\n");
        CsvUtil.stream(r2, List.of("missingCol"), (cols, row) -> row.get(0), false).close();
        assertEquals(0, r2.reads);
        assertFalse(r2.closed);
        assertEquals("a,b\n1,2\n", IOUtil.readAllToString(r2));

        final CountingReader r3 = new CountingReader("\"unterminated");
        CsvUtil.stream(r3, Person.class, true).close();
        assertEquals(0, r3.reads);
        assertTrue(r3.closed);

        final CountingReader r4 = new CountingReader("\"unterminated");
        CsvUtil.stream(r4, (cols, row) -> row.get(0), true).close();
        assertEquals(0, r4.reads);
        assertTrue(r4.closed);
    }

    @Test
    public void testStream_RowMapperAllowsNullHeaderColumnName() {
        CsvUtil.setHeaderParser(CsvUtil.CSV_HEADER_PARSER_IN_JSON);
        CsvUtil.setLineParser(CsvUtil.CSV_LINE_PARSER_IN_JSON);
        try {
            final String jsonCsv = "[\"id\",null]\n[\"1\",\"x\"]\n";

            try (Stream<String> s1 = CsvUtil.stream(new StringReader(jsonCsv), (cols, row) -> cols.get(0) + ":" + cols.get(1) + ":" + row.get(1), true)) {
                assertEquals(List.of("id:null:x"), s1.toList());
            }

            try (Stream<String> s2 = CsvUtil.stream(new StringReader(jsonCsv), Arrays.asList(null, "id"),
                    (cols, row) -> cols.get(0) + ":" + cols.get(1) + ":" + row.get(0) + ":" + row.get(1), true)) {
                assertEquals(List.of("id:null:1:x"), s2.toList());
            }

            try (Stream<String> s2OnlyNull = CsvUtil.stream(new StringReader(jsonCsv), Arrays.asList((String) null),
                    (cols, row) -> cols.get(0) + ":" + row.get(0), true)) {
                assertEquals(List.of("null:x"), s2OnlyNull.toList());
            }

            try (Stream<Person> s3 = CsvUtil.stream(new StringReader(jsonCsv), null, Person.class, true)) {
                final List<Person> persons = s3.toList();
                assertEquals(1, persons.size());
                assertEquals("1", persons.get(0).getId());
            }
        } finally {
            CsvUtil.resetHeaderParser();
            CsvUtil.resetLineParser();
        }
    }

}
