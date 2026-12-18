package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.util.NoCachingNoUpdating.DisposableArray;
import com.landawn.abacus.util.stream.Stream;

public class CsvUtilTest extends CsvUtilTestSupport {

    @Test
    public void testConverter() {
        CsvUtil.CsvConverter conv1 = CsvUtil.converter();
        CsvUtil.CsvConverter conv2 = CsvUtil.converter();
        assertNotNull(conv1);
        assertTrue(conv1 != conv2);
        assertThrows(IllegalArgumentException.class, () -> CsvUtil.converter().offset(-1));
        assertThrows(IllegalArgumentException.class, () -> CsvUtil.converter().count(-1));
    }

    @Test
    public void testCsvHeaderParser() {
        assertEquals(List.of("a", "b", "c"), List.of(CsvUtil.CSV_HEADER_PARSER.apply("a,b,c")));
        assertEquals(List.of("a", "b,c", "d"), List.of(CsvUtil.CSV_HEADER_PARSER.apply("\"a\",\"b,c\",\"d\"")));
        assertNotNull(CsvUtil.CSV_HEADER_PARSER.apply(""));
        assertEquals(List.of("name"), List.of(CsvUtil.CSV_HEADER_PARSER.apply("name")));
    }

    @Test
    public void testCsvHeaderParserBySplitter() {
        assertEquals(List.of("a", "b", "c"), List.of(CsvUtil.CSV_HEADER_PARSER_BY_SPLITTER.apply("a,b,c")));
        assertEquals(List.of("name", "age", "city"), List.of(CsvUtil.CSV_HEADER_PARSER_BY_SPLITTER.apply("\"name\",\"age\",\"city\"")));
        assertEquals(List.of("name"), List.of(CsvUtil.CSV_HEADER_PARSER_BY_SPLITTER.apply("name")));
    }

    @Test
    public void testCsvHeaderParserInJson() {
        assertEquals(List.of("Name", "Age", "City"), List.of(CsvUtil.CSV_HEADER_PARSER_IN_JSON.apply("[\"Name\",\"Age\",\"City\"]")));
        assertEquals(List.of("Name"), List.of(CsvUtil.CSV_HEADER_PARSER_IN_JSON.apply("[\"Name\"]")));
        String[] line = new String[3];
        CsvUtil.CSV_LINE_PARSER_IN_JSON.accept("[\"John\",\"30\",\"NYC\"]", line);
        assertEquals(List.of("John", "30", "NYC"), List.of(line));
        String[] single = new String[1];
        CsvUtil.CSV_LINE_PARSER_IN_JSON.accept("[\"value\"]", single);
        assertEquals("value", single[0]);
    }

    @Test
    public void testCsvLineParser() {
        String[] simple = new String[3];
        CsvUtil.CSV_LINE_PARSER.accept("John,30,NYC", simple);
        assertEquals(List.of("John", "30", "NYC"), List.of(simple));
        String[] quoted = new String[3];
        CsvUtil.CSV_LINE_PARSER.accept("\"John Doe\",30,\"New York, NY\"", quoted);
        assertEquals("John Doe", quoted[0]);
        assertEquals("New York, NY", quoted[2]);
        String[] empty = new String[3];
        CsvUtil.CSV_LINE_PARSER.accept("John,,NYC", empty);
        assertEquals("", empty[1]);
        String[] trailing = new String[4];
        CsvUtil.CSV_LINE_PARSER.accept("a,b,c,", trailing);
        assertEquals("", trailing[3]);
    }

    @Test
    public void testCsvLineParserBySplitter() {
        String[] simple = new String[3];
        CsvUtil.CSV_LINE_PARSER_BY_SPLITTER.accept("John,30,NYC", simple);
        assertEquals(List.of("John", "30", "NYC"), List.of(simple));
        String[] quoted = new String[3];
        CsvUtil.CSV_LINE_PARSER_BY_SPLITTER.accept("\"John\",\"30\",\"NYC\"", quoted);
        assertEquals(List.of("John", "30", "NYC"), List.of(quoted));
        String[] empty = new String[3];
        CsvUtil.CSV_LINE_PARSER_BY_SPLITTER.accept("John,,NYC", empty);
        assertEquals("NYC", empty[2]);

        String[] tooShort = { "P", "Q" };
        CsvUtil.CSV_LINE_PARSER_BY_SPLITTER.accept("1,2,3", tooShort);
        assertEquals(List.of("1", "2"), List.of(tooShort));
        String[] tooLong = { "P", "Q", "R" };
        CsvUtil.CSV_LINE_PARSER_BY_SPLITTER.accept("1,2", tooLong);
        assertEquals(List.of("1", "2", "R"), List.of(tooLong));

        CsvUtil.setLineParser(CsvUtil.CSV_LINE_PARSER_BY_SPLITTER);
        Dataset viaSplitter = CsvUtil.load(new StringReader("a,b\n1,2,3\n"));
        assertEquals(1, viaSplitter.size());
        assertEquals("1", viaSplitter.get(0, 0));
        assertEquals("2", viaSplitter.get(0, 1));
        CsvUtil.resetLineParser();
        ParsingException ex = assertThrows(ParsingException.class, () -> CsvUtil.load(new StringReader("a,b\n1,2,3\n")));
        assertTrue(ex.getMessage().contains("more fields than the expected 2 column(s)"));
    }

    @Test
    public void testEscapeCharForWrite() {
        assertFalse(CsvUtil.isBackSlashEscapeCharForWrite());
        CsvUtil.setEscapeCharToBackSlashForWrite();
        assertTrue(CsvUtil.isBackSlashEscapeCharForWrite());
        CsvUtil.resetEscapeCharForWrite();
        assertFalse(CsvUtil.isBackSlashEscapeCharForWrite());
    }

    @Test
    public void testJsonParser() {
        assertNotNull(CsvUtil.jsonParser);
        Map<String, Object> result = CsvUtil.jsonParser.parse("{\"name\":\"John\",\"age\":30}", Map.class);
        assertEquals("John", result.get("name"));
        assertEquals(30, result.get("age"));
    }

    // jsonToCsv

    @Test
    public void testJsonToCsv() throws IOException {
        File jsonFile = tempDir.resolve("input.json").toFile();
        CsvUtil.csvToJson(testCsvFile, jsonFile);

        File csvFile = tempDir.resolve("output.csv").toFile();
        assertEquals(5, CsvUtil.jsonToCsv(jsonFile, csvFile));
        assertTrue(csvFile.exists());
        String content = Files.readString(csvFile.toPath());
        assertTrue(content.contains("John"));
        assertTrue(content.contains("name"));

        File selected = tempDir.resolve("selected.csv").toFile();
        assertEquals(5, CsvUtil.jsonToCsv(jsonFile, List.of("name", "age"), selected));
        String selectedContent = Files.readString(selected.toPath());
        assertTrue(selectedContent.contains("name"));
        assertTrue(selectedContent.contains("age"));

        StringWriter writer = new StringWriter();
        try (Reader reader = IOUtil.newFileReader(jsonFile)) {
            assertEquals(5, CsvUtil.jsonToCsv(reader, null, writer));
            assertTrue(writer.toString().contains("name"));
        }

        StringWriter selectedWriter = new StringWriter();
        try (Reader reader = IOUtil.newFileReader(jsonFile)) {
            assertTrue(CsvUtil.jsonToCsv(reader, List.of("id", "name"), selectedWriter) > 0);
            assertTrue(selectedWriter.toString().contains("name"));
        }

        StringWriter basic = new StringWriter();
        CsvUtil.jsonToCsv(new StringReader("[{\"id\":\"1\",\"name\":\"John\",\"age\":25},{\"id\":\"2\",\"name\":\"Jane\",\"age\":30}]"),
                List.of("id", "name", "age"), basic);
        assertTrue(basic.toString().contains("John"));
    }

    @Test
    public void testJsonToCsv_EdgeCase() {
        String json = "[{\"id\":\"1\",\"name\":\"John\"},{\"id\":\"2\",\"name\":\"Jane\"}]";
        StringWriter all = new StringWriter();
        assertEquals(2, CsvUtil.jsonToCsv(new StringReader(json), null, all));
        assertTrue(all.toString().contains("id"));
        assertTrue(all.toString().contains("name"));

        StringWriter empty = new StringWriter();
        assertEquals(1, CsvUtil.jsonToCsv(new StringReader("[{\"id\":\"1\",\"name\":\"John\"}]"), List.of(), empty));
        assertEquals("", empty.toString());

        TrackingReader reader = new TrackingReader(new StringReader("[{\"name\":\"John\",\"age\":30},{\"name\":\"Jane\",\"age\":25}]"));
        TrackingWriter writer = new TrackingWriter(new StringWriter());
        assertTrue(CsvUtil.jsonToCsv(reader, null, writer) >= 1);
        assertFalse(reader.closed);
        assertFalse(writer.closed);
        assertTrue(writer.delegate.toString().length() > 0);
    }

    @Test
    public void testJsonToCsv_FileDestinationCreatesParentDirectory() throws Exception {
        File root = new File(System.getProperty("java.io.tmpdir"), "abacus-csv-parent-" + System.nanoTime());
        try {
            IOUtil.mkdirsIfNotExists(root);
            File src = new File(root, "in.csv");
            IOUtil.write("a,b\n1,2\n", src);

            File jsonOut = new File(new File(root, "json-out"), "out.json");
            assertFalse(jsonOut.getParentFile().exists());
            CsvUtil.csvToJson(src, jsonOut);
            assertTrue(jsonOut.exists());
            assertTrue(IOUtil.readAllToString(jsonOut).contains("\"a\""));

            File csvOut = new File(new File(root, "csv-out"), "out.csv");
            assertFalse(csvOut.getParentFile().exists());
            CsvUtil.jsonToCsv(jsonOut, csvOut);
            assertTrue(csvOut.exists());
            CsvUtil.csvToJson(src, jsonOut);
            assertTrue(jsonOut.exists());
        } finally {
            IOUtil.deleteIfExists(root);
        }
    }

    @Test
    public void testJsonToCsv_JsonNullDoesNotSurviveRoundTrip() {
        StringWriter csv = new StringWriter();
        CsvUtil.jsonToCsv(new StringReader("[{\"a\":null,\"b\":\"x\",\"c\":\"null\"}]"), null, csv);
        String[] lines = csv.toString().split("\\R");
        assertEquals(2, lines.length, csv.toString());
        assertEquals("\"a\",\"b\",\"c\"", lines[0]);
        assertEquals("null,\"x\",\"null\"", lines[1]);

        StringWriter json = new StringWriter();
        CsvUtil.csvToJson(new StringReader(csv.toString()), null, json, null);
        assertEquals("[{\"a\":\"null\",\"b\":\"x\",\"c\":\"null\"}]", json.toString().replaceAll("\\s", ""));

        Dataset both = CsvUtil.load(new StringReader("a,b\nnull,\"null\"\n"));
        assertEquals("null", both.get(0, 0));
        assertEquals("null", both.get(0, 1));
    }

    @Test
    public void testLoad_SelectionAgainstDuplicatedHeader() {
        assertEquals("Column(s) [zzz] not found in CSV header: [a, a]",
                assertThrows(IllegalArgumentException.class, () -> CsvUtil.load(new StringReader("a,a\n1,2\n"), (List<String>) CommonUtil.asList("a", "zzz")))
                        .getMessage());
        assertEquals("Duplicated column names found in: [a, a]",
                assertThrows(IllegalArgumentException.class, () -> CsvUtil.load(new StringReader("a,a\n1,2\n"), (List<String>) CommonUtil.asList("a", "a")))
                        .getMessage());
        assertThrows(IllegalArgumentException.class, () -> CsvUtil.load(new StringReader("a,b\n1,2\n"), (List<String>) CommonUtil.asList("a", "zzz")));
        assertEquals(CommonUtil.asList("a", "b"), CsvUtil.load(new StringReader("a,b\n1,2\n"), (List<String>) CommonUtil.asList("b", "a")).columnNames());
        assertEquals(CommonUtil.asList("a", "b"), CsvUtil.load(new StringReader("a,b\n1,2\n")).columnNames());
        assertEquals(CommonUtil.asList("a"), CsvUtil.load(new StringReader("a,b\n1,2\n"), (List<String>) CommonUtil.asList("a")).columnNames());
    }

    @Test
    public void testLoad_UnterminatedQuoteMessageIsBounded() {
        StringBuilder huge = new StringBuilder("h\n\"");
        for (int i = 0; i < 5_000; i++) {
            huge.append("xxxxxxxxxx");
        }
        Throwable big = assertThrows(Throwable.class, () -> CsvUtil.load(new StringReader(huge.toString())));
        assertTrue(big.getMessage().length() < 1_000, "message length was " + big.getMessage().length());
        assertTrue(big.getMessage().contains("Un-terminated quoted field"));
        assertTrue(big.getMessage().endsWith("..."));
        Throwable small = assertThrows(Throwable.class, () -> CsvUtil.load(new StringReader("h\n\"abc")));
        assertTrue(small.getMessage().endsWith("\"abc"), small.getMessage());
    }

    // loader

    @Test
    public void testLoader() {
        CsvUtil.CsvLoader loader1 = CsvUtil.loader();
        CsvUtil.CsvLoader loader2 = CsvUtil.loader();
        assertNotNull(loader1);
        assertTrue(loader1 != loader2);

        Dataset ds = CsvUtil.loader()
                .source(testCsvFile)
                .selectColumns(List.of("name", "age"))
                .offset(1)
                .count(2)
                .beanClassForColumnTypeInference(Person.class)
                .load();
        assertEquals(2, ds.columnCount());
        assertEquals(2, ds.size());

        Dataset emptySelect = CsvUtil.loader().source(testCsvFile).selectColumns(List.of()).load();
        assertEquals(0, emptySelect.columnCount());

        assertThrows(IllegalArgumentException.class, () -> CsvUtil.loader().offset(-1));
        assertThrows(IllegalArgumentException.class, () -> CsvUtil.loader().count(-1));
    }

    @Test
    public void testLoader_CustomParser() throws IOException {
        File customFile = tempDir.resolve("custom.csv").toFile();
        Files.writeString(customFile.toPath(), "id;name;age;active\n1;John;25;true\n2;Jane;30;false");
        Function<String, String[]> customHeaderParser = line -> line.split(";");
        BiConsumer<String, String[]> customLineParser = (line, output) -> {
            String[] parts = line.split(";");
            System.arraycopy(parts, 0, output, 0, Math.min(parts.length, output.length));
        };
        Dataset ds = CsvUtil.loader()
                .source(customFile)
                .setHeaderParser(customHeaderParser)
                .setLineParser(customLineParser)
                .beanClassForColumnTypeInference(Person.class)
                .load();
        assertEquals(4, ds.columnCount());
        assertEquals(2, ds.size());
    }

    @Test
    public void testLoaderStream_AlwaysClosesFileSource() throws IOException {
        File owned = tempDir.resolve("owned.csv").toFile();
        Files.writeString(owned.toPath(), "a,b\n1,2\n");
        BiFunction<List<String>, DisposableArray<String>, String> mapper = (columns, row) -> row.get(0);
        try (Stream<String> fileStream = CsvUtil.loader().source(owned).stream(mapper, false)) {
            assertEquals(CommonUtil.asList("1"), fileStream.toList());
        }
        assertTrue(owned.delete(), "the File source's own reader must be closed even when false is passed");

        TrackingReader kept = new TrackingReader(new StringReader("a,b\n1,2\n"));
        try (Stream<String> keptStream = CsvUtil.loader().source(kept).stream(mapper, false)) {
            keptStream.toList();
        }
        assertFalse(kept.closed);

        TrackingReader shut = new TrackingReader(new StringReader("a,b\n1,2\n"));
        try (Stream<String> shutStream = CsvUtil.loader().source(shut).stream(mapper, true)) {
            shutStream.toList();
        }
        assertTrue(shut.closed);
    }

    @Test
    public void testSetHeaderParser() {
        Function<String, String[]> defaultParser = CsvUtil.getCurrentHeaderParser();
        assertNotNull(defaultParser);
        Function<String, String[]> customParser = line -> line.split(";");
        CsvUtil.setHeaderParser(customParser);
        assertSame(customParser, CsvUtil.getCurrentHeaderParser());
        CsvUtil.resetHeaderParser();
        assertEquals(defaultParser, CsvUtil.getCurrentHeaderParser());
        assertThrows(IllegalArgumentException.class, () -> CsvUtil.setHeaderParser(null));
    }

    @Test
    public void testSetLineParser() {
        BiConsumer<String, String[]> defaultParser = CsvUtil.getCurrentLineParser();
        assertNotNull(defaultParser);
        BiConsumer<String, String[]> customParser = (line, output) -> {
            String[] parts = line.split(";");
            System.arraycopy(parts, 0, output, 0, Math.min(parts.length, output.length));
        };
        CsvUtil.setLineParser(customParser);
        assertSame(customParser, CsvUtil.getCurrentLineParser());
        CsvUtil.resetLineParser();
        assertEquals(defaultParser, CsvUtil.getCurrentLineParser());
        assertThrows(IllegalArgumentException.class, () -> CsvUtil.setLineParser(null));
    }

    @Test
    public void testWriteField() throws IOException {
        StringWriter sw = new StringWriter();
        BufferedCsvWriter writer = new BufferedCsvWriter(sw);
        CsvUtil.writeField(writer, Type.of(String.class), "test");
        writer.flush();
        assertTrue(sw.toString().contains("test"));

        sw = new StringWriter();
        writer = new BufferedCsvWriter(sw);
        CsvUtil.writeField(writer, Type.of(Integer.class), 42);
        CsvUtil.writeField(writer, Type.of(Long.class), 12345678901L);
        CsvUtil.writeField(writer, Type.of(Double.class), 3.14);
        CsvUtil.writeField(writer, Type.of(Boolean.class), true);
        CsvUtil.writeField(writer, Type.of(String.class), "hello,world");
        CsvUtil.writeField(writer, Type.of(String.class), null);
        CsvUtil.writeField(writer, null, null);
        CsvUtil.writeField(writer, null, "hello");
        writer.flush();
        String out = sw.toString();
        assertTrue(out.contains("42"));
        assertTrue(out.contains("12345678901"));
        assertTrue(out.contains("3.14"));
        assertTrue(out.contains("true"));
        assertTrue(out.contains("hello,world"));
        assertTrue(out.contains("null"));
        assertTrue(out.contains("hello"));
    }

    @Test
    public void testWriteField_BackSlashEscape() throws IOException {
        CsvUtil.setEscapeCharToBackSlashForWrite();
        try {
            StringWriter sw = new StringWriter();
            BufferedCsvWriter writer = new BufferedCsvWriter(sw);
            CsvUtil.writeField(writer, Type.of(String.class), "test\"value");
            writer.flush();
            assertTrue(sw.toString().length() > 0);
        } finally {
            CsvUtil.resetEscapeCharForWrite();
        }

        CsvUtil.setEscapeCharToBackSlashForWrite();
        Function<String, String[]> oldHeader = CsvUtil.getCurrentHeaderParser();
        BiConsumer<String, String[]> oldLine = CsvUtil.getCurrentLineParser();
        CsvParser parser = new CsvParser(',', '"', '\\');
        CsvUtil.setHeaderParser(parser::parseLineToArray);
        CsvUtil.setLineParser(parser::parseLineInto);
        try {
            String value = "c:\\temp\\\"x\".txt";
            StringWriter sw = new StringWriter();
            BufferedCsvWriter w = new BufferedCsvWriter(sw);
            CsvUtil.writeField(w, Type.of(String.class), "path");
            w.write(',');
            CsvUtil.writeField(w, Type.of(String.class), value);
            w.flush();
            Dataset ds = CsvUtil.load(new StringReader("name,value\n" + sw + "\n"));
            assertEquals(1, ds.size());
            assertEquals("path", ds.get(0, 0));
            assertEquals(value, ds.get(0, 1));
        } finally {
            CsvUtil.resetEscapeCharForWrite();
            CsvUtil.setHeaderParser(oldHeader);
            CsvUtil.setLineParser(oldLine);
        }
    }

    // ---- deep review 2026-11-02b G035 begin ----
    // Unselected fields hold doubled quotes, text after a closing quote, a quoted line break, padding and a short row.
    private static final String G035_TRICKY_CSV = "id,note,name,memo\r\n" //
            + "1,\"a \"\"q\"\" b\",John,\"multi\r\nline\"\n" //
            + "2,  \"x\" tail ,Jane,   spaced   \n" //
            + "3,,Bob,\"c, d\"  \n" //
            + "4,\"only\"\n";

    private static List<Object> g035Column(final Dataset ds, final String columnName) {
        return new java.util.ArrayList<>(ds.getColumn(columnName));
    }

    // G035-01 (pin): the load engines build only the selected fields when there is no row filter - same values as a full load
    @Test
    public void testLoadSelectedColumns_unselectedFieldsSkipped_r116() {
        final Dataset full = CsvUtil.load(new StringReader(G035_TRICKY_CSV));
        assertEquals(List.of("id", "note", "name", "memo"), full.columnNames());
        assertEquals("a \"q\" b", full.get(0, 1));
        assertEquals("multi\r\nline", full.get(0, 3));
        assertEquals("x tail ", full.get(1, 1));
        assertEquals("spaced", full.get(1, 3));
        assertEquals("c, d", full.get(2, 3));
        assertEquals(null, (Object) full.get(3, 2));

        final Dataset names = CsvUtil.load(new StringReader(G035_TRICKY_CSV), List.of("name"));
        assertEquals(List.of("name"), names.columnNames());
        assertEquals(java.util.Arrays.asList("John", "Jane", "Bob", null), g035Column(names, "name"));

        final Dataset memoId = CsvUtil.load(new StringReader(G035_TRICKY_CSV), List.of("memo", "id"));
        assertEquals(List.of("id", "memo"), memoId.columnNames());
        assertEquals(g035Column(full, "id"), g035Column(memoId, "id"));
        assertEquals(g035Column(full, "memo"), g035Column(memoId, "memo"));

        final Dataset explicitAlwaysTrue = CsvUtil.load(new StringReader(G035_TRICKY_CSV), List.of("memo", "id"), 0, Long.MAX_VALUE, Fn.alwaysTrue());
        assertEquals(g035Column(memoId, "memo"), g035Column(explicitAlwaysTrue, "memo"));

        final Map<String, Type<?>> typeMap = new java.util.HashMap<>();
        typeMap.put("id", Type.of(Integer.class));
        final Dataset typed = CsvUtil.load(new StringReader(G035_TRICKY_CSV), List.of("id", "note"), 1, 2, typeMap);
        assertEquals(List.of(2, 3), g035Column(typed, "id"));
        assertEquals(java.util.Arrays.asList("x tail ", ""), g035Column(typed, "note"));

        final Dataset beanTyped = CsvUtil.load(new StringReader(G035_TRICKY_CSV), List.of("name", "id"), Person.class);
        assertEquals(List.of("id", "name"), beanTyped.columnNames());
        assertEquals(g035Column(full, "name"), g035Column(beanTyped, "name"));

        final Dataset extracted = CsvUtil.load(new StringReader(G035_TRICKY_CSV), List.of("memo", "name"), (columns, row, output) -> {
            output[0] = columns.get(0) + "=" + row.get(0);
            output[1] = columns.get(1) + "=" + row.get(1);
        });
        assertEquals(List.of("name=John", "name=Jane", "name=Bob", "name=null"), g035Column(extracted, "name"));
        assertEquals(List.of("memo=multi\r\nline", "memo=spaced", "memo=c, d", "memo=null"), g035Column(extracted, "memo"));

        final Dataset loaded = CsvUtil.loader().source(new StringReader(G035_TRICKY_CSV)).selectColumns(List.of("note")).load();
        assertEquals(g035Column(full, "note"), g035Column(loaded, "note"));
    }

    // G035-01 (pin): the stream engines and csvToJson build only the selected fields when there is no row filter
    @Test
    public void testStreamAndCsvToJsonSelectedColumns_unselectedFieldsSkipped_r116() {
        assertEquals(java.util.Arrays.asList("John", "Jane", "Bob", null),
                CsvUtil.stream(new StringReader(G035_TRICKY_CSV), List.of("name"), String.class, false).toList());

        final List<Object[]> idMemo = CsvUtil.stream(new StringReader(G035_TRICKY_CSV), List.of("memo", "id"), Object[].class, false).toList();
        assertEquals("[[1, multi\r\nline], [2, spaced], [3, c, d], [4, null]]", java.util.Arrays.deepToString(idMemo.toArray()));

        final List<Map<String, Object>> notes = CsvUtil.stream(new StringReader(G035_TRICKY_CSV), List.of("note"), Clazz.<String, Object> ofMap(), false)
                .toList();
        assertEquals("[{note=a \"q\" b}, {note=x tail }, {note=}, {note=only}]", notes.toString());

        // A null selection with a bean target reads only the columns that map to a property (id, name).
        assertEquals(List.of(new Person("1", "John", null, null), new Person("2", "Jane", null, null), new Person("3", "Bob", null, null),
                new Person("4", null, null, null)), CsvUtil.stream(new StringReader(G035_TRICKY_CSV), null, Person.class, false).toList());

        assertEquals(List.of("[name]=John", "[name]=Jane", "[name]=Bob", "[name]=null"),
                CsvUtil.stream(new StringReader(G035_TRICKY_CSV), List.of("name"), (columns, row) -> columns + "=" + row.get(0), false).toList());

        final StringWriter json = new StringWriter();
        assertEquals(4, CsvUtil.csvToJson(new StringReader(G035_TRICKY_CSV), List.of("memo", "id"), json, null));
        assertEquals("[\n{\"id\":\"1\",\"memo\":\"multi\\r\\nline\"},\n{\"id\":\"2\",\"memo\":\"spaced\"},\n{\"id\":\"3\",\"memo\":\"c, d\"},\n"
                + "{\"id\":\"4\",\"memo\":null}\n]", json.toString());
    }

    // G035-01 (pin): an unselected field is still validated - the same ParsingException as a full read
    @Test
    public void testSelectedColumns_unselectedFieldFailuresUnchanged_r116() {
        // An extra field after the last header column, holding a doubled quote.
        final String overflow = "a,b\n1,2\n3,4,\"x\"\"y\"\n";
        final ParsingException fullFailure = assertThrows(ParsingException.class, () -> CsvUtil.load(new StringReader(overflow)));
        assertEquals("CSV data row has more fields than the expected 2 column(s): 3,4,\"x\"\"y\"", fullFailure.getMessage());

        final ParsingException loadFailure = assertThrows(ParsingException.class, () -> CsvUtil.load(new StringReader(overflow), List.of("a")));
        assertEquals(fullFailure.getMessage(), loadFailure.getMessage());
        assertEquals(fullFailure.getCause().getMessage(), loadFailure.getCause().getMessage());

        final ParsingException streamFailure = assertThrows(ParsingException.class,
                () -> CsvUtil.stream(new StringReader(overflow), List.of("b"), Object[].class, false).toList());
        assertEquals(fullFailure.getMessage(), streamFailure.getMessage());

        final ParsingException jsonFailure = assertThrows(ParsingException.class,
                () -> CsvUtil.csvToJson(new StringReader(overflow), List.of("a"), new StringWriter(), null));
        assertEquals(fullFailure.getMessage(), jsonFailure.getMessage());

        // An unselected quoted field left open at the end of the input.
        final String unterminated = "a,b\n1,\"open\n";
        final ParsingException openFull = assertThrows(ParsingException.class, () -> CsvUtil.load(new StringReader(unterminated)));
        final ParsingException openSelected = assertThrows(ParsingException.class, () -> CsvUtil.load(new StringReader(unterminated), List.of("a")));
        assertEquals(openFull.getMessage(), openSelected.getMessage());

        // count stops before the bad record, with or without a selection.
        assertEquals(1, CsvUtil.load(new StringReader(overflow), List.of("a"), 0, 1).size());
    }

    // G035-01 (pin): a row filter still sees every raw field, unselected ones included
    @Test
    public void testSelectedColumns_rowFilterSeesWholeRawRow_r116() {
        final String csv = "id,name,age\n1,John,25\n2,\"J\"\"ane\",30\n";
        final List<String> seen = new java.util.ArrayList<>();
        final java.util.function.Predicate<String[]> filter = row -> {
            seen.add(java.util.Arrays.toString(row));
            return !"1".equals(row[0]);
        };

        final Dataset ds = CsvUtil.load(new StringReader(csv), List.of("name"), 0, Long.MAX_VALUE, filter);
        assertEquals(List.of("[1, John, 25]", "[2, J\"ane, 30]"), seen);
        assertEquals(List.of("J\"ane"), g035Column(ds, "name"));

        seen.clear();
        assertEquals(List.of("J\"ane"), CsvUtil.stream(new StringReader(csv), List.of("name"), 0, Long.MAX_VALUE, filter, String.class, false).toList());
        assertEquals(List.of("[1, John, 25]", "[2, J\"ane, 30]"), seen);

        seen.clear();
        assertEquals(List.of("[J\"ane]"), CsvUtil
                .stream(new StringReader(csv), List.of("name"), 0, Long.MAX_VALUE, filter, (columns, row) -> java.util.Arrays.toString(row.copy()), false)
                .toList());
        assertEquals(List.of("[1, John, 25]", "[2, J\"ane, 30]"), seen);

        // The public CsvRecordReader API still parses every field.
        final CsvUtil.CsvRecordReader records = new CsvUtil.CsvRecordReader(new StringReader(csv));
        try {
            assertEquals(List.of("id", "name", "age"), List.of(records.readHeader(CsvUtil.CSV_HEADER_PARSER)));
            assertEquals(List.of("[1, John, 25]", "[2, J\"ane, 30]"),
                    records.stream(CsvUtil.CSV_LINE_PARSER, 0, new String[3]).map(java.util.Arrays::toString).toList());
        } catch (final IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
    // ---- deep review 2026-11-02b G035 end ----

    // ---- re-review 2026-11-03 R03 begin ----
    // R03 (pin): an unselected quoted field is scanned without copying its content into the shared field builder (a doubled
    // quote or text after the closing quote no longer appends), so a selected quoted field after it - in the same record or
    // a later one - must still get exactly its own content. Every column subset of a table that mixes doubled quotes, text
    // after the closing quote and plain quoted fields must match a full load, through the load and the stream engines.
    @Test
    public void testSelectedColumns_unselectedQuotedFieldsDoNotTouchFieldBuilder_r116() {
        final String csv = "a,b,c,d\n" //
                + "\"1\"\"x\",\"2\"\"y\"\"\",\"3\" tail,\"\"\"4\"\n" //
                + "\"p\" q,\"r\",\"s\"\"\"\"t\",u\n" //
                + "\"\",\"\"\"\",\"v\" w ,\"x\"\"\" y\n";
        final List<String> columns = List.of("a", "b", "c", "d");
        final Dataset full = CsvUtil.load(new StringReader(csv));

        assertEquals(columns, full.columnNames());
        assertEquals("1\"x", full.get(0, 0));
        assertEquals("2\"y\"", full.get(0, 1));
        assertEquals("3 tail", full.get(0, 2));
        assertEquals("\"4", full.get(0, 3));
        assertEquals("p q", full.get(1, 0));
        assertEquals("s\"\"t", full.get(1, 2));
        assertEquals("", full.get(2, 0));
        assertEquals("\"", full.get(2, 1));
        assertEquals("x\" y", full.get(2, 3));

        for (int mask = 1; mask < 16; mask++) {
            final List<String> selected = new java.util.ArrayList<>();

            for (int i = 0; i < columns.size(); i++) {
                if ((mask & (1 << i)) != 0) {
                    selected.add(columns.get(i));
                }
            }

            final Dataset loaded = CsvUtil.load(new StringReader(csv), selected);
            assertEquals(selected, loaded.columnNames());

            final List<Object[]> streamed = CsvUtil.stream(new StringReader(csv), selected, Object[].class, false).toList();
            assertEquals(full.size(), streamed.size());

            for (int j = 0; j < selected.size(); j++) {
                final String column = selected.get(j);
                final List<Object> expected = g035Column(full, column);
                assertEquals(expected, g035Column(loaded, column), column + " of " + selected);

                for (int row = 0; row < full.size(); row++) {
                    assertEquals(expected.get(row), streamed.get(row)[j], column + " of " + selected + ", row " + row);
                }
            }
        }
    }
    // ---- re-review 2026-11-03 R03 end ----

    @TempDir
    Path tempDir2;

    private static final Map<String, Type<?>> TYPES = N.asMap("a", Type.of(int.class));

    @Test
    public void testLoadWithColumnTypeMapEmptyInputAndMissingColumn() {
        final Dataset ds = CsvUtil.load(new StringReader(""), null, 0, Long.MAX_VALUE, Fn.alwaysTrue(), TYPES);
        assertEquals(0, ds.size());
        assertEquals(0, ds.columnCount());

        assertThrows(IllegalArgumentException.class,
                () -> CsvUtil.load(new StringReader("a,b\n1,2\n"), Arrays.asList("a", "zz"), 0, Long.MAX_VALUE, Fn.alwaysTrue(), TYPES));
    }

    @Test
    public void testLoadWithRowExtractorEmptyInputAndMissingColumn() {
        final Dataset ds = CsvUtil.load(new StringReader(""), null, 0, Long.MAX_VALUE, Fn.alwaysTrue(), (titles, row, output) -> {
        });
        assertEquals(0, ds.size());

        assertThrows(IllegalArgumentException.class,
                () -> CsvUtil.load(new StringReader("a,b\n1,2\n"), Arrays.asList("zz"), 0, Long.MAX_VALUE, Fn.alwaysTrue(), (titles, row, output) -> {
                }));
    }

    @Test
    public void testStreamFromMissingFileFails() {
        final File missing = tempDir2.resolve("missing.csv").toFile();
        assertThrows(RuntimeException.class, () -> CsvUtil.stream(missing, null, 0, Long.MAX_VALUE, Fn.alwaysTrue(), Map.class));
        assertThrows(RuntimeException.class, () -> CsvUtil.stream(missing, null, 0, Long.MAX_VALUE, Fn.alwaysTrue(), (titles, row) -> row.join(",")));
    }

    @Test
    public void testUnterminatedQuotedField() {
        assertThrows(ParsingException.class, () -> CsvUtil.load(new StringReader("a,b\n1,\"abc"), null, 0, Long.MAX_VALUE, Fn.alwaysTrue(), TYPES));
    }

    @Test
    public void testCsvToJsonAndJsonToCsvManyRowsFlushBatches() throws Exception {
        final StringBuilder csv = new StringBuilder("a,b\n");
        for (int i = 0; i < 1001; i++) {
            csv.append(i).append(",x").append(i).append('\n');
        }
        final File csvFile = tempDir2.resolve("in.csv").toFile();
        Files.write(csvFile.toPath(), csv.toString().getBytes(StandardCharsets.UTF_8));
        final File jsonFile = tempDir2.resolve("out.json").toFile();
        assertEquals(1001, CsvUtil.csvToJson(csvFile, jsonFile));

        final File csvOut = tempDir2.resolve("back.csv").toFile();
        assertEquals(1001, CsvUtil.jsonToCsv(jsonFile, csvOut));
        final List<String> lines = Files.readAllLines(csvOut.toPath(), StandardCharsets.UTF_8);
        assertEquals(1002, lines.size());
    }

    @Test
    public void testConverterWithReaderSourceToFileAndWriter() throws Exception {
        final File jsonOut = tempDir2.resolve("conv.json").toFile();
        assertEquals(2, CsvUtil.converter().source(new StringReader("a,b\n1,2\n3,4\n")).csvToJson(jsonOut));
        final String json = new String(Files.readAllBytes(jsonOut.toPath()), StandardCharsets.UTF_8);
        assertTrue(json.contains("\"a\""), json);

        final File csvOut = tempDir2.resolve("conv.csv").toFile();
        assertEquals(2, CsvUtil.converter().source(new StringReader(json)).jsonToCsv(csvOut));
        assertEquals(3, Files.readAllLines(csvOut.toPath(), StandardCharsets.UTF_8).size());

        final StringWriter sw = new StringWriter();
        assertEquals(2, CsvUtil.converter().source(new StringReader(json)).jsonToCsv(sw));
        assertTrue(sw.toString().startsWith("\"a\""), sw.toString());
    }

    @Test
    public void testConverterRestoresBackSlashEscapeSetting() {
        CsvUtil.setEscapeCharToBackSlashForWrite();
        try {
            final StringWriter sw = new StringWriter();
            assertEquals(1, CsvUtil.converter().setEscapeCharToBackSlashForWrite().source(new StringReader("a\n1\n")).csvToJson(sw));
            assertTrue(CsvUtil.isBackSlashEscapeCharForWrite());
        } finally {
            CsvUtil.resetEscapeCharForWrite();
        }
        assertFalse(CsvUtil.isBackSlashEscapeCharForWrite());
    }

    public static class Row {
        private int a;

        public int getA() {
            return a;
        }

        public void setA(final int a) {
            this.a = a;
        }
    }

    private static final class FailingReader extends Reader {
        @Override
        public int read(final char[] cbuf, final int off, final int len) throws IOException {
            throw new IOException("read failure");
        }

        @Override
        public void close() {
        }
    }

    @Test
    public void testReaderFailuresAreWrapped() {
        assertThrows(UncheckedIOException.class, () -> CsvUtil.load(new FailingReader(), null, 0, Long.MAX_VALUE, Fn.alwaysTrue(), Row.class));
        assertThrows(UncheckedIOException.class, () -> CsvUtil.load(new FailingReader(), null, 0, Long.MAX_VALUE, Fn.alwaysTrue(), TYPES));
        assertThrows(UncheckedIOException.class, () -> CsvUtil.load(new FailingReader(), null, 0, Long.MAX_VALUE, Fn.alwaysTrue(), (titles, row, output) -> {
        }));
        assertThrows(UncheckedIOException.class, () -> CsvUtil.stream(new FailingReader(), null, 0, Long.MAX_VALUE, Fn.alwaysTrue(), Map.class, true).count());
        assertThrows(UncheckedIOException.class,
                () -> CsvUtil.stream(new FailingReader(), null, 0, Long.MAX_VALUE, Fn.alwaysTrue(), (titles, row) -> row.join(","), true).count());
        assertThrows(UncheckedIOException.class, () -> CsvUtil.csvToJson(new FailingReader(), null, new StringWriter(), Row.class));
        assertThrows(RuntimeException.class, () -> CsvUtil.jsonToCsv(new FailingReader(), null, new StringWriter()));
    }

    @Test
    public void testOversizedRecordFollowedBySmallRecord() {
        final String big = Strings.repeat('x', 70_000);
        final Dataset ds = CsvUtil.load(new StringReader("a,b\n\"" + big + "\",1\n\"y\",2\n"), null, 0, Long.MAX_VALUE, Fn.alwaysTrue());
        assertEquals(2, ds.size());
        assertEquals(70_000, ((String) ds.get(0, 0)).length());
        assertEquals("y", ds.get(1, 0));
    }

    @Test
    public void testCsvLineParserBySplitter_PreservesUntouchedTrailingQuotedSlots() {
        final String[] buf = { "P", "Q", "\"R\"" };

        CsvUtil.CSV_LINE_PARSER_BY_SPLITTER.accept(null, buf);
        assertArrayEquals(new String[] { "P", "Q", "\"R\"" }, buf);

        CsvUtil.CSV_LINE_PARSER_BY_SPLITTER.accept("1,2", buf);
        assertArrayEquals(new String[] { "1", "2", "\"R\"" }, buf);

        CsvUtil.CSV_LINE_PARSER_BY_SPLITTER.accept("\"x\",y", buf);
        assertArrayEquals(new String[] { "x", "y", "\"R\"" }, buf);
    }

    @Test
    public void testCsvToJson_RejectsNonBeanInferenceClassBeforeReadingOrWriting() {
        final StringWriter emptyWriter = new StringWriter();
        assertThrows(IllegalArgumentException.class, () -> CsvUtil.csvToJson(new StringReader(""), null, emptyWriter, String.class));
        assertEquals("", emptyWriter.toString());

        final StringReader reader = new StringReader("a\n1\n");
        final StringWriter writer = new StringWriter();
        assertThrows(IllegalArgumentException.class, () -> CsvUtil.csvToJson(reader, null, writer, String.class));
        assertEquals("", writer.toString());
        assertEquals("a\n1\n", IOUtil.readAllToString(reader));

        final File nestedOut = tempDir.resolve("non_bean_dir/out.json").toFile();
        assertThrows(IllegalArgumentException.class, () -> CsvUtil.csvToJson(testCsvFile, null, nestedOut, String.class));
        assertFalse(nestedOut.getParentFile().exists());

        final File nestedConvOut = tempDir.resolve("non_bean_conv_dir/out.json").toFile();
        assertThrows(IllegalArgumentException.class,
                () -> CsvUtil.converter().source(testCsvFile).beanClassForColumnTypeInference(String.class).csvToJson(nestedConvOut));
        assertFalse(nestedConvOut.getParentFile().exists());
    }

    @Test
    public void testConverter_MissingSourceFileDoesNotCreateOutputParentDirectory() {
        final File missing = tempDir.resolve("does_not_exist.csv").toFile();

        final File nestedJsonOut = tempDir.resolve("missing_csv_out/sub/out.json").toFile();
        assertThrows(UncheckedIOException.class, () -> CsvUtil.converter().source(missing).csvToJson(nestedJsonOut));
        assertFalse(nestedJsonOut.getParentFile().exists());

        final File nestedCsvOut = tempDir.resolve("missing_json_out/sub/out.csv").toFile();
        assertThrows(UncheckedIOException.class, () -> CsvUtil.converter().source(missing).jsonToCsv(nestedCsvOut));
        assertFalse(nestedCsvOut.getParentFile().exists());
    }

    @Test
    public void testRowFiltersAreNeverComparedByValue() {
        final String source = "id,status\n1,no\n2,yes\n";
        final Predicate<String[]> filter = new Predicate<>() {
            @Override
            public boolean test(final String[] row) {
                return "yes".equals(row[1]);
            }

            @Override
            public boolean equals(final Object obj) {
                throw new AssertionError("Unexpected row filter equality check");
            }
        };

        final List<String> names = List.of("id");
        assertEquals(List.of("2"), CsvUtil.load(new StringReader(source), names, 0, 10, filter).getColumn("id"));
        try (Stream<String> rows = CsvUtil.stream(new StringReader(source), names, 0, 10, filter, String.class, true)) {
            assertEquals(List.of("2"), rows.toList());
        }
        try (Stream<String> rows = CsvUtil.stream(new StringReader(source), names, 0, 10, filter, (cols, row) -> row.get(0), true)) {
            assertEquals(List.of("2"), rows.toList());
        }
    }

    @Test
    public void testParserConfigurationIsRestoredWhenBuilderChangesDuringLoad() {
        final CsvUtil.CsvLoader loader = CsvUtil.loader().source(new StringReader("id\n1"));
        loader.rowFilter(row -> {
            loader.setHeaderParser(CsvUtil.CSV_HEADER_PARSER_BY_SPLITTER);
            loader.setLineParser(CsvUtil.CSV_LINE_PARSER_BY_SPLITTER);
            loader.setEscapeCharToBackSlashForWrite();
            return true;
        });
        final Function<String, String[]> header = CsvUtil.getCurrentHeaderParser();
        final BiConsumer<String, String[]> line = CsvUtil.getCurrentLineParser();
        final boolean escaped = CsvUtil.isBackSlashEscapeCharForWrite();
        assertEquals(1, loader.load().size());
        assertSame(header, CsvUtil.getCurrentHeaderParser());
        assertSame(line, CsvUtil.getCurrentLineParser());
        assertEquals(escaped, CsvUtil.isBackSlashEscapeCharForWrite());
    }

    @Test
    public void csvRejectsImpossibleCountsIncludingOnASingleCharacterRetry() {
        for (final boolean stall : new boolean[] { false, true }) {
            assertThrows(UncheckedIOException.class, () -> CsvUtil.load(overreportingReader(stall)));
            try (Stream<String> rows = CsvUtil.stream(overreportingReader(stall), String.class, true)) {
                assertThrows(UncheckedIOException.class, rows::toList);
            }
        }
    }

    private static Reader overreportingReader(final boolean stall) {
        return new StringReader("") {
            int calls;

            @Override
            public int read(final char[] chars, final int offset, final int length) {
                if (++calls == 1 && stall) {
                    return 0;
                }
                return calls == (stall ? 2 : 1) ? length + 1 : -1;
            }
        };
    }

    @Test
    public void testZeroReadAndOversizeRecordFailure() {
        final Reader transientZero = new StringReader("id\n1") {
            private boolean first = true;

            @Override
            public int read(final char[] dst, final int offset, final int len) throws IOException {
                if (first) {
                    first = false;
                    return 0;
                }
                return super.read(dst, offset, len);
            }
        };
        assertEquals(List.of("1"), CsvUtil.load(transientZero).getColumn("id"));

        final Reader stalled = new StringReader("") {
            private int calls;

            @Override
            public int read(final char[] dst, final int offset, final int len) {
                assertTrue(++calls <= 2, "Stalled reader should not be polled repeatedly");
                return 0;
            }
        };
        assertThrows(UncheckedIOException.class, () -> CsvUtil.load(stalled));
        final String input = "id\n1," + "x".repeat(100_000);
        final ParsingException failure = assertThrows(ParsingException.class, () -> CsvUtil.load(new StringReader(input)));
        assertTrue(failure.getMessage().contains("1,xxx"));
        assertTrue(failure.getMessage().length() < 512);
    }

    @Test
    public void testStream_RowFilterFailureDoesNotDoubleRecycleBufferedReader() {
        final Predicate<String[]> throwingFilter = row -> {
            throw new IllegalStateException("rowFilter.test boom");
        };

        // Drain the Objectory BufferedReader pool so only the reader recycled by the failing stream can be pooled.
        final List<BufferedReader> drained = new ArrayList<>();
        try {
            for (int i = 0; i < 64; i++) {
                drained.add(Objectory.createBufferedReader(new StringReader("")));
            }

            // 1) Class-typed stream overload
            try (Stream<String[]> stream = CsvUtil.stream(new StringReader("a,b\n1,2\n"), null, 0, Long.MAX_VALUE, throwingFilter, String[].class, true)) {
                assertThrows(IllegalStateException.class, stream::toList);
            }
            final BufferedReader br1 = Objectory.createBufferedReader(new StringReader("x"));
            final BufferedReader br2 = Objectory.createBufferedReader(new StringReader("y"));
            drained.add(br1);
            drained.add(br2);
            assertNotSame(br1, br2);

            // 2) BiFunction rowMapper stream overload
            try (Stream<String> stream = CsvUtil.stream(new StringReader("a,b\n1,2\n"), null, 0, Long.MAX_VALUE, throwingFilter, (cols, row) -> row.get(0),
                    true)) {
                assertThrows(IllegalStateException.class, stream::toList);
            }
            final BufferedReader br3 = Objectory.createBufferedReader(new StringReader("x"));
            final BufferedReader br4 = Objectory.createBufferedReader(new StringReader("y"));
            drained.add(br3);
            drained.add(br4);
            assertNotSame(br3, br4);
        } finally {
            for (final BufferedReader reader : drained) {
                Objectory.recycle(reader);
            }
        }
    }

    // The converter validates the inference class eagerly too: an empty source with a non-bean class is rejected
    // (r141 returned 0 and wrote "[]"), and nothing is written.
    @Test
    public void testConverterCsvToJson_EmptySourceWithNonBeanInferenceClass_Throws() {
        final StringWriter writer = new StringWriter();
        assertThrows(IllegalArgumentException.class,
                () -> CsvUtil.converter().source(new StringReader("")).beanClassForColumnTypeInference(String.class).csvToJson(writer));
        assertEquals("", writer.toString());

        // with no inference class the empty source is still the valid empty JSON array
        final StringWriter plain = new StringWriter();
        assertEquals(0, CsvUtil.converter().source(new StringReader("")).csvToJson(plain));
        assertEquals("[]", plain.toString());
    }

    public static class FailedConversionBean {
        public int id;
        public String name;
    }

    // A caller's writer that rejects every write, as a full disk or a closed socket would.
    private static final class RejectingWriter extends java.io.Writer {
        @Override
        public void write(final char[] cbuf, final int off, final int len) throws IOException {
            throw new IOException("target rejects writes");
        }

        @Override
        public void flush() {
        }

        @Override
        public void close() {
        }
    }

    @Test
    public void conversionsReportSuppressedPrintFailures() {
        assertThrows(UncheckedIOException.class, () -> CsvUtil.csvToJson(new StringReader("a\nb"), null, new PrintWriter(new RejectingWriter()), null));
        assertThrows(UncheckedIOException.class, () -> CsvUtil.csvToJson(new StringReader(""), null, new PrintWriter(new RejectingWriter()), null));
        assertThrows(UncheckedIOException.class, () -> CsvUtil.jsonToCsv(new StringReader("[{\"a\":1}]"), null, new PrintWriter(new RejectingWriter())));
    }

    @Test
    public void structuredValuesUseTheSameFlushScheduleAsOrdinaryFields() {
        final class CountingWriter extends StringWriter {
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

        final String row = "1,\"{\"\"k\"\":\"\"v\"\"}\"\n";
        final String csv = "id,meta\n" + row.repeat(1000) + "2\n";
        final CountingWriter destination = new CountingWriter();
        final PrintWriter writer = new PrintWriter(destination);
        assertEquals(1001, CsvUtil.csvToJson(new StringReader(csv), null, writer, StructuredCsvBean.class));
        final String[] lines = destination.toString().split("\n");
        assertEquals(1003, lines.length);
        assertEquals("[", lines[0]);
        for (int i = 1; i <= 1000; i++) {
            assertEquals("{\"id\":1,\"meta\":{\"k\": \"v\"}},", lines[i]);
        }
        assertEquals("{\"id\":2,\"meta\":null}", lines[1001]);
        assertEquals("]", lines[1002]);
        assertEquals(2, destination.flushes);
        assertFalse(destination.closed);

        final String header = "a\"\\".repeat(8000);
        final StringWriter json = new StringWriter();
        CsvUtil.csvToJson(new StringReader("\"" + header.replace("\"", "\"\"") + "\"\nvalue"), null, json, null);
        assertEquals("[\n{\"" + "a\\\"\\\\".repeat(8000) + "\":\"value\"}\n]", json.toString());

        assertEquals(0, CsvUtil.jsonToCsv(new StringReader("[]"), null, writer));
        assertEquals(2, destination.flushes);
        assertEquals(1, CsvUtil.jsonToCsv(new StringReader("[{\"x\":1}]"), null, writer));
        assertEquals(3, destination.flushes);
        assertFalse(destination.closed);
    }

    // The pooled writer used to be recycled (= flushed) unconditionally: after a failed conversion the buffered part of
    // the failed row still reached the caller's writer, and a failure of that flush replaced the original exception.
    @Test
    public void testCsvToJson_FailedConversion_DropsBufferedOutputAndKeepsOriginalException() {
        final String csv = "id,name\n1,a\nxx,b\n";

        final StringWriter partial = new StringWriter();
        assertThrows(NumberFormatException.class, () -> CsvUtil.csvToJson(new StringReader(csv), null, partial, FailedConversionBean.class));
        assertEquals("", partial.toString());

        // the flush of the buffered rows fails as well: the conversion failure must still be the one reported
        assertThrows(NumberFormatException.class, () -> CsvUtil.csvToJson(new StringReader(csv), null, new RejectingWriter(), FailedConversionBean.class));

        // a genuine write failure of a conversion that got to its end is still reported as before
        assertThrows(UncheckedIOException.class,
                () -> CsvUtil.csvToJson(new StringReader("id,name\n1,a\n"), null, new RejectingWriter(), FailedConversionBean.class));

        // success path unchanged, also right after the failed calls returned their writers to the pool
        final StringWriter ok = new StringWriter();
        assertEquals(2, CsvUtil.csvToJson(new StringReader("id,name\n1,a\n2,b\n"), null, ok, FailedConversionBean.class));
        assertEquals("[\n{\"id\":1,\"name\":\"a\"},\n{\"id\":2,\"name\":\"b\"}\n]", ok.toString());

        final StringWriter empty = new StringWriter();
        assertEquals(0, CsvUtil.csvToJson(new StringReader(""), null, empty, null));
        assertEquals("[]", empty.toString());
    }

    @Test
    public void testJsonToCsv_FailedConversion_DropsBufferedOutputAndKeepsOriginalException() {
        // the null element fails after the line separator of its row has been buffered
        final String json = "[{\"a\":1,\"b\":2},null]";

        final StringWriter partial = new StringWriter();
        assertThrows(NullPointerException.class, () -> CsvUtil.jsonToCsv(new StringReader(json), null, partial));
        assertEquals("", partial.toString());

        assertThrows(NullPointerException.class, () -> CsvUtil.jsonToCsv(new StringReader(json), null, new RejectingWriter()));

        assertThrows(UncheckedIOException.class, () -> CsvUtil.jsonToCsv(new StringReader("[{\"a\":1,\"b\":2}]"), null, new RejectingWriter()));

        final StringWriter ok = new StringWriter();
        assertEquals(2, CsvUtil.jsonToCsv(new StringReader("[{\"a\":1,\"b\":2},{\"a\":3,\"b\":4}]"), null, ok));
        assertEquals("\"a\",\"b\"\n1,2\n3,4", ok.toString());

        final StringWriter headerOnly = new StringWriter();
        assertEquals(0, CsvUtil.jsonToCsv(new StringReader("[]"), List.of("a", "b"), headerOnly));
        assertEquals("\"a\",\"b\"", headerOnly.toString());
    }

    public static class StructuredCsvBean {
        private int id;
        private Map<String, Object> meta;

        public int getId() {
            return id;
        }

        public void setId(final int id) {
            this.id = id;
        }

        public Map<String, Object> getMeta() {
            return meta;
        }

        public void setMeta(final Map<String, Object> meta) {
            this.meta = meta;
        }
    }

    @Test
    public void testWave9Regression_immutableRowTypesSelectSnapshotStructuredJsonEmptyObj() {
        final String csv = "a,b\n1,2\n";
        final List<ImmutableList> immLists = CsvUtil.stream(new StringReader(csv), ImmutableList.class, true).toList();
        assertEquals(1, immLists.size());
        assertTrue(immLists.get(0) instanceof ImmutableList);
        assertEquals(List.of("1", "2"), immLists.get(0));

        final List<ImmutableMap> immMaps = CsvUtil.stream(new StringReader(csv), ImmutableMap.class, true).toList();
        assertEquals(1, immMaps.size());
        assertTrue(immMaps.get(0) instanceof ImmutableMap);
        assertEquals(Map.of("a", "1", "b", "2"), immMaps.get(0));

        assertThrows(IllegalArgumentException.class, () -> CsvUtil.stream(new StringReader(csv), java.util.AbstractQueue.class, true).toList());
        assertThrows(IllegalArgumentException.class, () -> CsvUtil.stream(new StringReader(csv), java.util.EnumMap.class, true).toList());
        // Even with header-only CSV (no data rows), probing happens on stream consumption.
        assertThrows(IllegalArgumentException.class, () -> CsvUtil.stream(new StringReader("a,b\n"), java.util.AbstractQueue.class, true).toList());

        // Lazy stream selects the specified column names.
        final List<String> cols = List.of("a");
        final Stream<Map> stream = CsvUtil.stream(new StringReader(csv), cols, Map.class, true);
        assertEquals(List.of(Map.of("a", "1")), stream.toList());

        // csvToJson must serialize structured bean properties as JSON objects, not double-encoded strings.
        final StringWriter jsonOut = new StringWriter();
        CsvUtil.csvToJson(new StringReader("id,meta\n1,\"{\"\"k\"\":\"\"v\"\"}\"\n"), null, jsonOut, StructuredCsvBean.class);
        final String json = jsonOut.toString();
        assertFalse(json.contains("\\\"k\\\""), json);
        final List<StructuredCsvBean> parsed = N.fromJson(json, new TypeReference<List<StructuredCsvBean>>() {
        }.type());
        assertEquals(1, parsed.size());
        assertEquals(Map.of("k", "v"), parsed.get(0).getMeta());

        // jsonToCsv with null selectCsvHeaders and empty JSON object must emit empty output, not bare newline.
        final StringWriter emptyObjCsv = new StringWriter();
        assertEquals(1, CsvUtil.jsonToCsv(new StringReader("[{}]"), null, emptyObjCsv));
        assertEquals("", emptyObjCsv.toString());

        // stream(..., ImmutableBiMap.class) builds bijective row maps and rejects duplicate cell values
        final List<ImmutableBiMap> biRows = CsvUtil.stream(new StringReader("k1,k2\nv1,v2\n"), ImmutableBiMap.class, true).toList();
        assertEquals(1, biRows.size());
        assertEquals("k2", biRows.get(0).getByValue("v2"));
        assertThrows(IllegalArgumentException.class, () -> CsvUtil.stream(new StringReader("k1,k2\ndup,dup\n"), ImmutableBiMap.class, true).toList());

        // writeToFileAtomically to a long filename (>200 chars) with supplementary code point at index 31..32
        try {
            final java.nio.file.Path exportDir = java.nio.file.Files.createTempDirectory("csv-export-long-");
            try {
                final java.io.File srcJson = exportDir.resolve("in.json").toFile();
                java.nio.file.Files.writeString(srcJson.toPath(), "[{\"c1\":\"x\",\"c2\":\"y\"}]");
                final String longFileName = "a".repeat(31) + "\uD83D\uDE00" + "b".repeat(180) + ".csv";
                final java.io.File outCsv = exportDir.resolve(longFileName).toFile();
                CsvUtil.jsonToCsv(srcJson, outCsv);
                assertTrue(outCsv.isFile());
                assertEquals(2, exportDir.toFile().listFiles().length, "Only source and destination files should remain");
            } finally {
                IOUtil.deleteRecursivelyIfExists(exportDir.toFile());
            }
        } catch (final java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @Test
    public void testCsvCommonPublicSealedHierarchyAndRecordReaderMayReturnNullAnnotations() throws Exception {
        final int modifiers = CsvUtil.CsvCommon.class.getModifiers();
        assertTrue(java.lang.reflect.Modifier.isPublic(modifiers));
        assertTrue(java.lang.reflect.Modifier.isAbstract(modifiers));
        assertTrue(CsvUtil.CsvCommon.class.isSealed());
        assertEquals(java.util.Set.of(CsvUtil.CsvLoader.class, CsvUtil.CsvConverter.class), java.util.Set.of(CsvUtil.CsvCommon.class.getPermittedSubclasses()));

        final java.lang.reflect.Method offsetMethod = CsvUtil.CsvCommon.class.getMethod("offset", long.class);
        final CsvUtil.CsvLoader loader = CsvUtil.loader();
        assertSame(loader, offsetMethod.invoke(loader, 1L));

        assertTrue(
                CsvUtil.CsvRecordReader.class.getMethod("readHeader", Function.class).isAnnotationPresent(com.landawn.abacus.annotation.MayReturnNull.class));
        assertTrue(CsvUtil.CsvRecordReader.class.getMethod("nextRecordText", BiConsumer.class)
                .isAnnotationPresent(com.landawn.abacus.annotation.MayReturnNull.class));
    }

    @Test
    public void testDuplicateHeaderWithMismatchedDuplicateSelectionDoesNotTriggerWholeHeaderFastPath() {
        final String csv = "a,b,b\n1,2,3\n";
        final List<String> select = Arrays.asList("a", "a", "b");

        final Dataset ds = CsvUtil.load(new StringReader(csv), select);
        assertEquals(List.of("a", "b"), ds.columnNames());
        assertEquals("1", ds.get(0, 0));
        assertEquals("2", ds.get(0, 1));

        final List<List> rows = CsvUtil.stream(new StringReader(csv), select, List.class, true).toList();
        assertEquals(List.of(List.of("1", "2")), rows);

        final java.io.StringWriter jsonOut = new java.io.StringWriter();
        CsvUtil.csvToJson(new StringReader(csv), select, jsonOut, null);
        assertTrue(jsonOut.toString().contains("\"b\":\"2\""));
        assertFalse(jsonOut.toString().contains("\"b\":\"3\""));
    }
}
