package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.exception.UncheckedIOException;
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

    public static final class PositiveCapacityMap extends LinkedHashMap<String, String> {
        private static final long serialVersionUID = 1L;
        private final int capacity;

        public PositiveCapacityMap(final int capacity) {
            super(capacity);
            if (capacity < 1) {
                throw new IllegalArgumentException("Expected a positive capacity");
            }
            this.capacity = capacity;
        }
    }

    @Test
    public void emptyMapSelectionUsesTheSamePositiveCapacityAsTheProbe() {
        final String csv = "a,b\n1,2\n3,4\n";
        final List<PositiveCapacityMap> empty = CsvUtil.stream(new StringReader(csv), List.of(), PositiveCapacityMap.class, true).toList();
        assertEquals(List.of(Map.of(), Map.of()), empty);
        assertNotSame(empty.getFirst(), empty.getLast());
        assertEquals(1, empty.getFirst().capacity);
        assertEquals(1, empty.getLast().capacity);

        final List<PositiveCapacityMap> full = CsvUtil.stream(new StringReader(csv), PositiveCapacityMap.class, true).toList();
        assertEquals(List.of(Map.of("a", "1", "b", "2"), Map.of("a", "3", "b", "4")), full);
        assertEquals(2, full.getFirst().capacity);
    }

    @Test
    public void immutableRowTargetsKeepTheRequestedTypeOrderingAndMutability() {
        final String csv = "z,a,b\nc,a,c\nd,e,b\n";
        for (final Class<?> target : List.of(ImmutableSet.class, ImmutableSortedSet.class, ImmutableNavigableSet.class)) {
            final List<?> rows = CsvUtil.stream(new StringReader(csv), target, true).toList();
            final Set<?> first = (Set<?>) target.cast(rows.getFirst());
            assertEquals(Set.of("a", "c"), first);
            assertEquals(Set.of("b", "d", "e"), target.cast(rows.getLast()));
            if (target != ImmutableSet.class) {
                assertEquals(List.of("a", "c"), new ArrayList<>(first));
            }
            assertThrows(UnsupportedOperationException.class, first::clear);
        }
        for (final Class<?> target : List.of(ImmutableSortedMap.class, ImmutableNavigableMap.class)) {
            final List<?> rows = CsvUtil.stream(new StringReader(csv), target, true).toList();
            final Map<?, ?> first = (Map<?, ?>) target.cast(rows.getFirst());
            assertEquals(Map.of("z", "c", "a", "a", "b", "c"), first);
            assertEquals(List.of("a", "b", "z"), new ArrayList<>(first.keySet()));
            assertEquals(Map.of("z", "d", "a", "e", "b", "b"), target.cast(rows.getLast()));
            assertThrows(UnsupportedOperationException.class, first::clear);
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
        private int closes;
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
            closes++;
            closed = true;
            in.close();
        }
    }

    @Test
    void closingOneRecordStreamLeavesTheBorrowedReaderAndItsBufferAvailable() throws IOException {
        final CountingReader source = new CountingReader("one\ntwo\n");
        final CsvUtil.CsvRecordReader records = new CsvUtil.CsvRecordReader(source);
        final String[] output = new String[1];
        final var first = records.stream(CsvUtil.CSV_LINE_PARSER, 0, output);
        final var rows = first.iterator();
        assertTrue(rows.hasNext());
        first.close();
        assertFalse(rows.hasNext());
        assertEquals("one", output[0]);
        assertEquals("two", records.nextRecordText(CsvUtil.CSV_LINE_PARSER));
        assertFalse(source.closed);
    }

    @Test
    void readerFailureStaysPrimaryEvenIfClosingThrowsTheSameException() {
        final RuntimeException marker = new IllegalStateException("read and close");
        final Reader source = new StringReader("") {
            @Override
            public int read(final char[] buffer, final int offset, final int length) {
                throw marker;
            }

            @Override
            public void close() {
                throw marker;
            }
        };
        final var stream = CsvUtil.stream(source, String.class, true);
        assertSame(marker, assertThrows(RuntimeException.class, stream::toList));
        assertEquals(0, marker.getSuppressed().length);
    }

    @Test
    void aBufferedReaderCanCloseItsOwningStreamDuringHeaderOrRowRefill() throws Exception {
        for (final boolean header : new boolean[] { true, false }) {
            for (int wrapper = 0; wrapper < 4; wrapper++) {
                final AtomicReference<Stream<?>> current = new AtomicReference<>();
                final class ClosingReader extends Reader {
                    int calls;
                    int closes;

                    @Override
                    public int read(final char[] data, final int off, final int len) {
                        if (++calls == (header ? 1 : 2)) {
                            current.get().close();
                        }
                        data[off] = 'v';
                        data[off + 1] = '\n';
                        return 2;
                    }

                    @Override
                    public void close() {
                        closes++;
                    }
                }

                final ClosingReader input = new ClosingReader();
                final Reader reader = switch (wrapper) {
                    case 0 -> input;
                    case 1 -> new java.io.BufferedReader(input);
                    case 2 -> new BufferedReader(input);
                    default -> new BufferedReader(new java.io.BufferedReader(input));
                };
                try (var stream = CsvUtil.stream(reader, String.class, true)) {
                    current.set(stream);
                    final var rows = stream.iterator();
                    assertFalse(rows.hasNext());
                    assertThrows(NoSuchElementException.class, rows::next);
                    assertDetached(rows, new IdentityHashMap<>());
                }
                assertEquals(header ? 1 : 2, input.calls);
                assertEquals(1, input.closes);
            }
        }
    }

    @Test
    void deferredBufferedCloseKeepsTheCsvReadFailurePrimary() {
        final AtomicReference<Stream<?>> current = new AtomicReference<>();
        final IOException reading = new IOException("reading");
        final IOException closing = new IOException("closing");
        final Reader source = new Reader() {
            @Override
            public int read(final char[] data, final int off, final int len) throws IOException {
                current.get().close();
                throw reading;
            }

            @Override
            public void close() throws IOException {
                throw closing;
            }
        };
        try (var stream = CsvUtil.stream(new java.io.BufferedReader(source), String.class, true)) {
            current.set(stream);
            final var rows = stream.iterator();
            assertSame(reading, assertThrows(UncheckedIOException.class, rows::hasNext).getCause());
            assertEquals(List.of(closing), List.of(reading.getSuppressed()));
            assertFalse(rows.hasNext());
        }
    }

    @Test
    void aReaderMayCloseTheStreamBetweenBlocksWithoutTriggeringAnotherRead() {
        for (final int headerLength : new int[] { 0, 2 }) {
            for (final int lastRead : new int[] { 0, 1 }) {
                final AtomicReference<Stream<?>> current = new AtomicReference<>();
                final Reader source = new StringReader("v\nvalue\n") {
                    private int reads;

                    @Override
                    public int read(final char[] buffer, final int offset, final int length) throws IOException {
                        if (headerLength != 0 && reads++ == 0) {
                            return super.read(buffer, offset, headerLength);
                        }
                        assertNotNull(current.get(), "A closed cursor tried to read another block");
                        current.getAndSet(null).close();
                        return super.read(buffer, offset, lastRead);
                    }
                };
                current.set(CsvUtil.stream(source, String.class, false));
                final var rows = current.get().iterator();
                assertFalse(rows.hasNext());
                assertThrows(NoSuchElementException.class, rows::next);
            }
        }
    }

    @Test
    void closingStopsTraversalAndReleasesTheSourceAndPrefetchedRow() throws IllegalAccessException {
        for (final boolean own : new boolean[] { false, true }) {
            for (int kind = 0; kind < (own ? 2 : 3); kind++) {
                for (int stage = 0; stage <= 2; stage++) {
                    final CountingReader source = new CountingReader((kind == 2 ? "" : "v\n") + "x".repeat(70_000) + "\nnext\n");
                    final Stream<?> stream = switch (kind) {
                        case 0 -> CsvUtil.stream(source, String.class, own);
                        case 1 -> CsvUtil.stream(source, (columns, row) -> row.get(0), own);
                        default -> new CsvUtil.CsvRecordReader(source).stream(CsvUtil.CSV_LINE_PARSER, 0, new String[1]);
                    };
                    final var rows = stream.iterator();
                    if (stage > 0) {
                        assertTrue(rows.hasNext());
                    }
                    if (stage == 2) {
                        rows.next();
                    }
                    final int reads = source.reads;
                    stream.close();
                    stream.close();
                    assertDetached(rows, new IdentityHashMap<>());
                    assertFalse(rows.hasNext());
                    assertThrows(NoSuchElementException.class, rows::next);
                    assertEquals(reads, source.reads);
                    assertEquals(own ? 1 : 0, source.closes);
                }
            }

            final CountingReader source = new CountingReader("\"unfinished");
            assertTrue(CsvUtil.stream(source, String.class, own).limit(0).toList().isEmpty());
            assertEquals(0, source.reads);
            assertEquals(own ? 1 : 0, source.closes);
        }
    }

    // Inspect library-owned references directly so this test is independent of GC timing.
    private static void assertDetached(final Object value, final IdentityHashMap<Object, Boolean> visited) throws IllegalAccessException {
        if (value == null || visited.put(value, Boolean.TRUE) != null) {
            return;
        }
        assertFalse(value instanceof Reader || value instanceof CsvUtil.CsvRecordReader || value instanceof char[] || value instanceof String[]
                || value instanceof DisposableArray || value instanceof Throwable, value.getClass().getName());
        if (value.getClass().getName().startsWith("com.landawn.abacus.")) {
            for (final Field field : value.getClass().getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers()) && !field.getType().isPrimitive()) {
                    field.setAccessible(true);
                    assertDetached(field.get(value), visited);
                }
            }
        }
    }

    @Test
    void closeDuringRowCallbacksDiscardsThePendingRow() {
        for (final boolean accept : new boolean[] { false, true }) {
            final AtomicReference<Stream<?>> current = new AtomicReference<>();
            final CountingReader source = new CountingReader("v\none\ntwo\n");
            current.set(CsvUtil.stream(source, null, 0, Long.MAX_VALUE, row -> {
                assertEquals("one", row[0]);
                current.get().close();
                return accept;
            }, String.class, false));
            final var rows = current.get().iterator();
            assertFalse(rows.hasNext());
            assertThrows(NoSuchElementException.class, rows::next);
            assertFalse(source.closed);
        }

        final AtomicReference<Stream<?>> current = new AtomicReference<>();
        final CountingReader source = new CountingReader("v\none\ntwo\n");
        current.set(CsvUtil.stream(source, (columns, row) -> {
            current.get().close();
            return row.get(0);
        }, true));
        final var rows = current.get().iterator();
        assertThrows(NoSuchElementException.class, rows::next);
        assertFalse(rows.hasNext());
        assertEquals(1, source.closes);
    }

    @Test
    void rowCallbacksCannotAdvanceTheSameIteratorAndOverwriteTheSharedArray() {
        final AtomicReference<Iterator<?>> current = new AtomicReference<>();
        try (var stream = CsvUtil.stream(new StringReader("v\none\ntwo\n"), null, 0, Long.MAX_VALUE, row -> {
            assertThrows(IllegalStateException.class, current.get()::hasNext);
            return true;
        }, (columns, row) -> {
            assertThrows(IllegalStateException.class, current.get()::next);
            return row.get(0);
        }, true)) {
            final var rows = stream.iterator();
            current.set(rows);
            assertEquals("one", rows.next());
            assertEquals("two", rows.next());
            assertFalse(rows.hasNext());
        }
    }

    @Test
    void failedReadBeforeASkippedRecordLeavesTheOffsetUnchanged() {
        final Reader input = new StringReader("v\nskip\nresult\n") {
            private int call;

            @Override
            public int read(final char[] buffer, final int offset, final int length) throws IOException {
                return switch (call++) {
                    case 0 -> super.read(buffer, offset, 2);
                    case 1 -> throw new IOException("before the first row");
                    default -> super.read(buffer, offset, length);
                };
            }
        };
        try (var stream = CsvUtil.stream(input, null, 1, 1, Fn.alwaysTrue(), String.class, true)) {
            final var rows = stream.iterator();
            assertThrows(UncheckedIOException.class, rows::hasNext);
            assertEquals("result", rows.next());
            assertFalse(rows.hasNext());
        }
    }

    @Test
    void closingDuringInitializationReleasesAnOwnedReaderWithoutWaitingForHeaderParsing() throws Exception {
        for (final boolean own : new boolean[] { false, true }) {
            final CountDownLatch entered = new CountDownLatch(1);
            final CountDownLatch release = new CountDownLatch(1);
            final Reader source = new StringReader("v\none\n") {
                @Override
                public int read(final char[] buffer, final int offset, final int length) throws IOException {
                    entered.countDown();
                    try {
                        assertTrue(release.await(10, TimeUnit.SECONDS));
                    } catch (final InterruptedException e) {
                        throw new AssertionError(e);
                    }
                    return super.read(buffer, offset, length);
                }

                @Override
                public void close() {
                    release.countDown();
                }
            };
            final var stream = CsvUtil.stream(source, String.class, own);
            final var rows = stream.iterator();
            final FutureTask<Boolean> pending = new FutureTask<>(rows::hasNext);
            Thread.ofVirtual().start(pending);
            try {
                assertTrue(entered.await(10, TimeUnit.SECONDS));
                stream.close();
                assertEquals(own ? 0 : 1, release.getCount());
            } finally {
                release.countDown();
            }
            assertFalse(pending.get(10, TimeUnit.SECONDS));
            assertFalse(rows.hasNext());
            assertDetached(rows, new IdentityHashMap<>());
        }
    }

    @Test
    void closeFailureLeavesTheIteratorDetached() throws IllegalAccessException {
        final RuntimeException failure = new IllegalStateException("close");
        final Reader source = new StringReader("v\none\n") {
            @Override
            public void close() {
                throw failure;
            }
        };
        final var stream = CsvUtil.stream(source, String.class, true);
        final var rows = stream.iterator();
        assertTrue(rows.hasNext());
        assertSame(failure, assertThrows(RuntimeException.class, stream::close));
        stream.close();
        assertDetached(rows, new IdentityHashMap<>());
        assertFalse(rows.hasNext());
        assertThrows(NoSuchElementException.class, rows::next);
    }

    private static String csvWithManyRows() {
        final StringBuilder sb = new StringBuilder("a,b\n");

        for (int i = 0; i < 20000; i++) {
            sb.append(i).append(',').append(i * 2).append('\n');
        }

        return sb.toString();
    }

    // G035-02: stream(Reader, ...) originally used Stream.defer. When the deferred supplier failed (here: a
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
                final var rows = stream.iterator();
                final IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, rows::hasNext, what);
                assertSame(failure, assertThrows(IllegalArgumentException.class, rows::next), what);
                assertTrue(failure.getMessage().contains("[zzz]") && failure.getMessage().contains("[a, b]"), failure.getMessage());
                final int readsAtFailure = reader.reads;
                final long charsAtFailure = reader.chars;
                stream.close();
                assertFalse(rows.hasNext());
                assertThrows(NoSuchElementException.class, rows::next);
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
