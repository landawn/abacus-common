package com.landawn.abacus.parser;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import javax.xml.datatype.DatatypeFactory;
import javax.xml.datatype.XMLGregorianCalendar;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.util.Dataset;
import com.landawn.abacus.util.FastJson;
import com.landawn.abacus.util.Fn;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.IOUtil;
import com.landawn.abacus.util.MapEntity;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Pair;
import com.landawn.abacus.util.RowDataset;
import com.landawn.abacus.util.Seid;
import com.landawn.abacus.util.Sheet;
import com.landawn.abacus.util.Triple;
import com.landawn.abacus.util.Tuple.Tuple3;
import com.landawn.abacus.util.Tuple.Tuple4;
import com.landawn.abacus.util.Tuple.Tuple5;
import com.landawn.abacus.util.Tuple.Tuple6;
import com.landawn.abacus.util.Tuple.Tuple7;
import com.landawn.abacus.util.Tuple.Tuple8;
import com.landawn.abacus.util.Tuple.Tuple9;
import com.landawn.abacus.util.TypeReference;
import com.landawn.abacus.util.stream.Stream;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

public class JsonParserImplTest extends TestBase {

    @com.landawn.abacus.annotation.AccessFieldByMethod
    public static class DelimiterBean {
        private final JsonSerConfig config = JsonSerConfig.create();
        private String value = "ok";

        public String getValue() {
            config.setBracketRootValue(false).setWrapRootValue(false);
            return value;
        }

        public void setValue(final String value) {
            this.value = value;
        }
    }

    @Test
    public void testGetterChangesCannotUnbalanceAnOpenJsonContainer() {
        final DelimiterBean bean = new DelimiterBean();
        final JsonSerConfig config = bean.config;
        final String wrapped = "{\"DelimiterBean\": {\"value\": \"ok\"}}";
        assertEquals(wrapped, parser.serialize(bean, config.setWrapRootValue(true)));
        assertFalse(config.isWrapRootValue());
        assertEquals("[" + wrapped + "]", parser.serialize(new Object[] { bean }, config.setBracketRootValue(true).setWrapRootValue(true)));
        assertEquals("[" + wrapped + "]", parser.serialize(List.of(bean), config.setBracketRootValue(true).setWrapRootValue(true)));
        assertEquals("{\"a\": " + wrapped + "}", parser.serialize(Map.of("a", bean), config.setBracketRootValue(true).setWrapRootValue(true)));
    }

    private enum SheetLabel {
        @com.landawn.abacus.annotation.JsonXmlField(name = "wire-name")
        LABEL;

        @Override
        public String toString() {
            return "display name";
        }
    }

    @Test
    public void testSheetUsesEnumWireNameForColumnData() {
        final Sheet<String, SheetLabel, Integer> sheet = Sheet.rows(List.of("row"), List.of(SheetLabel.LABEL), List.of(List.of(42)));
        final String json = parser.serialize(sheet, JsonSerConfig.create().setWriteRowColumnKeyType(true));
        assertTrue(json.contains("\"wire-name\": [42]"), json);
        assertEquals(sheet, parser.deserialize(json, new TypeReference<Sheet<String, SheetLabel, Integer>>() {
        }.type()));
    }

    @Test
    public void testArrayParsingAndParseIntoShareElementBoundaries() {
        final String input = "[,1,{},[2],\"3\",,4,]";
        final Object[] expected = { "", 1, Map.of(), List.of(2), "3", "", 4, "" };
        final Object[] output = new Object[expected.length];
        parser.parseInto(input, null, output);
        assertArrayEquals(expected, output);
        assertArrayEquals(expected, parser.deserialize(input, Object[].class));
        assertArrayEquals(new int[] { 1, 2, 3 }, parser.deserialize("1,2,3", int[].class));
        assertThrows(ParsingException.class, () -> parser.parseInto("[{} 2]", null, output));
        assertThrows(ParsingException.class, () -> parser.deserialize("[{} 2]", Object[].class));
    }

    @Test
    public void testSparseDatasetRowsPadOnlyMissingCells() {
        final Dataset ds = parser.deserialize("[{\"a\":1},{},{\"b\":2},{\"a\":3,\"a\":4},{}]", Dataset.class);
        assertEquals(Arrays.asList(1, null, null, 4, null), ds.getColumn("a"));
        assertEquals(Arrays.asList(null, null, 2, null, null), ds.getColumn("b"));
    }

    @Test
    public void testCircularReference_WritesNullPlaceholder() {
        // regression: the cycle skip emitted '"name": ' with no value -> malformed JSON
        final java.util.Map<String, Object> m = new java.util.HashMap<>();
        m.put("name", "x");
        m.put("self", m);

        final String json = parser.serialize(m, new JsonSerConfig().setCircularReferenceSupported(true));

        Assertions.assertTrue(json.contains("null"), json);
        Assertions.assertFalse(json.matches(".*:\\s*[,}].*"), json); // every name has a value
    }

    @Test
    public void testComplexBean() {
        TestBean bean = new TestBean();
        bean.setName("Test");
        bean.setValue(42);
        bean.setActive(true);
        bean.setTags(Arrays.asList("tag1", "tag2"));

        Map<String, Object> metadata = new HashMap<>();
        metadata.put("created", "2024-01-01");
        bean.setMetadata(metadata);

        String json = parser.serialize(bean);
        TestBean deserialized = parser.deserialize(json, null, TestBean.class);

        Assertions.assertEquals(bean.getName(), deserialized.getName());
        Assertions.assertEquals(bean.getValue(), deserialized.getValue());
        Assertions.assertEquals(bean.isActive(), deserialized.isActive());
        Assertions.assertEquals(bean.getTags(), deserialized.getTags());
        Assertions.assertEquals(bean.getMetadata(), deserialized.getMetadata());
    }

    @Test
    public void testConfiguration_IgnoredProperties() {
        JsonDeserConfig config = JsonDeserConfig.create().setIgnoreUnmatchedProperty(true).setIgnoredPropNames(Map.class, N.toSet("ignored"));

        String json = "{\"ignored\":\"value1\",\"kept\":\"value2\",\"unknown\":\"value3\"}";
        Map<String, Object> result = parser.deserialize(json, config, Map.class);

        Assertions.assertFalse(result.containsKey("ignored"));
        Assertions.assertTrue(result.containsKey("kept"));
        Assertions.assertEquals("value2", result.get("kept"));
    }

    @Test
    public void testConfiguration_PrettyFormat() {
        JsonSerConfig config = JsonSerConfig.create().setPrettyFormat(true).setIndentation("    ");

        Map<String, Object> data = new HashMap<>();
        data.put("field1", "value1");
        data.put("field2", Arrays.asList("a", "b"));

        String result = parser.serialize(data, config);

        Assertions.assertTrue(result.contains("\n"));
        Assertions.assertTrue(result.contains("    "));
    }

    @Test
    public void testConfiguration_QuoteOptions() {
        JsonSerConfig config1 = JsonSerConfig.create().setQuotePropName(false);
        JsonSerConfig config2 = JsonSerConfig.create().setQuoteMapKey(false);

        Map<String, Object> map = new HashMap<>();
        map.put("key", "value");

        String result1 = parser.serialize(map, config1);
        Assertions.assertTrue(result1.contains("key"));

        Map<Integer, String> intKeyMap = new HashMap<>();
        intKeyMap.put(123, "value");

        String result2 = parser.serialize(intKeyMap, config2);
        Assertions.assertTrue(result2.contains("123"));
    }

    @Test
    public void test_constructor_default() {
        JsonParser parser = new JsonParserImpl();
        assertNotNull(parser);
    }

    @Test
    public void test_constructor_withConfig() {
        JsonSerConfig jsc = new JsonSerConfig();
        JsonDeserConfig jdc = new JsonDeserConfig();
        JsonParser parser = new JsonParserImpl(jsc, jdc);
        assertNotNull(parser);
    }

    @Test
    public void testConstructors() {
        JsonParserImpl parser1 = new JsonParserImpl();
        Assertions.assertNotNull(parser1);

        JsonSerConfig jsc = JsonSerConfig.create();
        JsonDeserConfig jdc = JsonDeserConfig.create();
        JsonParserImpl parser2 = new JsonParserImpl(jsc, jdc);
        Assertions.assertNotNull(parser2);
    }

    @Test
    public void testContainerCheckedConstructorFailureIsWrapped(@TempDir final Path directory) throws IOException {
        for (final Class<?> type : new Class<?>[] { CheckedFailureMap.class, CheckedFailureList.class, OtherCheckedFailureMap.class,
                OtherCheckedFailureList.class }) {
            final boolean ioFailure = type == CheckedFailureMap.class || type == CheckedFailureList.class;
            final Class<? extends RuntimeException> failureType = ioFailure ? UncheckedIOException.class
                    : com.landawn.abacus.exception.UncheckedException.class;
            final String json = Map.class.isAssignableFrom(type) ? "{}" : "[]";
            final Path file = directory.resolve(type.getSimpleName() + ".json");
            Files.writeString(file, json);

            // Reflection unwraps InvocationTargetException, then converts the checked cause to a runtime exception.
            final List<org.junit.jupiter.api.function.Executable> reads = List.of(() -> parser.parse(json, null, type), () -> parser.deserialize(json, type),
                    () -> parser.deserialize(new StringReader(json), type),
                    () -> parser.deserialize(new ByteArrayInputStream(json.getBytes(java.nio.charset.StandardCharsets.UTF_8)), type),
                    () -> parser.deserialize(file.toFile(), type), () -> parser.stream("[" + json + "]", Type.of(type)).toList());

            for (final org.junit.jupiter.api.function.Executable read : reads) {
                final RuntimeException failure = Assertions.assertThrows(failureType, read, type.getName());
                Assertions.assertSame(ioFailure ? CONSTRUCTOR_IO_FAILURE : CONSTRUCTOR_CHECKED_FAILURE, failure.getCause());
            }
        }
    }

    @Test
    public void testDeserializationConfig() {
        String json = "{\"name\": \"Test\",\"unknownField\": \"value\"}";

        JsonDeserConfig config = JsonDeserConfig.create().setIgnoreUnmatchedProperty(true);

        Person person = parser.deserialize(json, config, Person.class);
        assertEquals("Test", person.getName());
    }

    // deserialize

    @Test
    public void test_deserialize_boolean() {
        JsonParser parser = new JsonParserImpl();
        Boolean result = parser.deserialize("true", Boolean.class);
        assertEquals(true, result);
    }

    // G007-03: 'columnTypes' shorter than the column list is an invalid document, not an IndexOutOfBoundsException
    @Test
    public void testDeserialize_datasetAndSheetColumnTypesTooShort() {
        final ParsingException dsError = Assertions.assertThrows(ParsingException.class,
                () -> parser.deserialize("{\"columnNames\":[\"a\",\"b\"],\"columnTypes\":[\"String\"],\"columns\":{\"a\":[\"x\"],\"b\":[1]}}", Dataset.class));
        assertTrue(dsError.getMessage().contains("columnTypes"), dsError.getMessage());

        final ParsingException sheetError = Assertions.assertThrows(ParsingException.class,
                () -> parser.deserialize(
                        "{\"rowKeySet\":[\"r\"],\"columnKeySet\":[\"a\",\"b\"],\"columnTypes\":[\"String\"],\"columns\":{\"a\":[\"x\"],\"b\":[1]}}",
                        Sheet.class));
        assertTrue(sheetError.getMessage().contains("columnTypes"), sheetError.getMessage());

        // a complete columnTypes list still applies
        final Dataset ds = parser.deserialize("{\"columnNames\":[\"a\",\"b\"],\"columnTypes\":[\"String\",\"Long\"],\"columns\":{\"a\":[\"x\"],\"b\":[1]}}",
                Dataset.class);
        assertEquals(Arrays.asList(1L), ds.getColumn("b"));
    }

    @Test
    public void testDeserialize_EmptyStreamingSources_ReturnEmptyArrayOrCollection() throws IOException {
        assertArrayEquals(new Object[0], parser.deserialize(new StringReader(""), null, Object[].class));
        Assertions.assertTrue(parser.deserialize(new StringReader(""), null, List.class).isEmpty());

        assertArrayEquals(new Object[0], parser.deserialize(new ByteArrayInputStream(new byte[0]), null, Object[].class));
        Assertions.assertTrue(parser.deserialize(new ByteArrayInputStream(new byte[0]), null, List.class).isEmpty());

        File file = tempDir.resolve("empty.json").toFile();
        Files.write(file.toPath(), new byte[0]);

        assertArrayEquals(new Object[0], parser.deserialize(file, null, Object[].class));
        Assertions.assertTrue(parser.deserialize(file, null, List.class).isEmpty());
    }

    @Test
    public void testDeserialize_FromFile() throws IOException {
        File file = tempDir.resolve("input.json").toFile();
        Files.write(file.toPath(), "{\"test\":\"value\"}".getBytes());

        Map<String, String> result = parser.deserialize(file, null, Map.class);
        Assertions.assertEquals("value", result.get("test"));
    }

    @Test
    public void testDeserialize_FromInputStream() throws IOException {
        String json = "[1,2,3,4,5]";
        ByteArrayInputStream bais = new ByteArrayInputStream(json.getBytes());

        List<Integer> result = parser.deserialize(bais, null, List.class);
        Assertions.assertEquals(5, result.size());
        Assertions.assertEquals(1, result.get(0));
        Assertions.assertEquals(5, result.get(4));
    }

    @Test
    public void testDeserialize_FromReader() throws IOException {
        String json = "{\"nested\":{\"array\":[true,false]}}";
        StringReader reader = new StringReader(json);

        Map<String, Object> result = parser.deserialize(reader, null, Map.class);
        Map<String, Object> nested = (Map<String, Object>) result.get("nested");
        List<Boolean> array = (List<Boolean>) nested.get("array");
        Assertions.assertEquals(2, array.size());
        Assertions.assertTrue(array.get(0));
        Assertions.assertFalse(array.get(1));
    }

    @Test
    public void testDeserialize_FromString() {
        String result1 = parser.deserialize("hello", null, String.class);
        Assertions.assertEquals("hello", result1);

        Integer result2 = parser.deserialize("42", null, Integer.class);
        Assertions.assertEquals(42, result2);

        Map<String, Object> result3 = parser.deserialize("{\"a\":1}", null, Map.class);
        Assertions.assertEquals(1, result3.get("a"));

        List<String> result4 = parser.deserialize("[\"x\",\"y\"]", null, List.class);
        Assertions.assertEquals(2, result4.size());

        String result5 = parser.deserialize((String) null, null, String.class);
        Assertions.assertNull(result5);

        JsonDeserConfig config = JsonDeserConfig.create().setReadNullToEmpty(true);
        String result6 = parser.deserialize("", config, String.class);
        Assertions.assertEquals("", result6);
    }

    @Test
    public void testDeserialize_FromStringWithIndices() {
        String json = "{\"start\":true,\"middle\":123,\"end\":false}";

        Map<String, Object> result1 = parser.deserialize(json, 0, json.length(), null, Map.class);
        Assertions.assertEquals(3, result1.size());

        int start = json.indexOf("123");
        int end = start + 3;
        Integer result2 = parser.deserialize(json, start, end, null, Integer.class);
        Assertions.assertEquals(123, result2);

        String result3 = parser.deserialize(json, 5, 5, null, String.class);
        Assertions.assertEquals("", result3);

        JsonDeserConfig config = JsonDeserConfig.create().setReadNullToEmpty(true);
        List<String> result4 = parser.deserialize(json, 5, 5, config, List.class);
        Assertions.assertNotNull(result4);
        Assertions.assertTrue(result4.isEmpty());
    }

    // G007-01: an ignored property must stay ignored when the JSON key reaches it through another spelling
    @Test
    public void testDeserialize_ignoredPropNames_nameVariants() {
        final JsonDeserConfig config = new JsonDeserConfig().setIgnoredPropNames(G007Bean.class, N.asSet("firstName"));

        for (final String json : new String[] { "{\"firstName\":\"x\",\"age\":1}", "{\"first_name\":\"x\",\"age\":1}", "{\"firstname\":\"x\",\"age\":1}",
                "{firstName:\"x\",age:1}", "{first_name:\"x\",age:1}", "{firstname:\"x\",age:1}" }) {
            final G007Bean bean = parser.deserialize(json, config, G007Bean.class);
            Assertions.assertNull(bean.getFirstName(), json);
            assertEquals(1, bean.getAge(), json);
        }

        // without the ignore list every spelling still binds
        final G007Bean bean = parser.deserialize("{firstname:\"x\",age:1}", null, G007Bean.class);
        assertEquals("x", bean.getFirstName());
    }

    @Test
    public void test_deserialize_integer() {
        JsonParser parser = new JsonParserImpl();
        Integer result = parser.deserialize("123", Integer.class);
        assertEquals(123, result);
    }

    @Test
    public void testDeserialize_InvalidColonInArray() {
        // A colon inside an array (not allowed) should trigger a ParsingException.
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("[1:2]", null, List.class));
    }

    @Test
    public void testDeserialize_InvalidCommaAsPropNameInBean() {
        // Leading comma where a property name is expected in a bean.
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("{,\"name\":\"x\"}", null, Person.class));
    }

    @Test
    public void testDeserialize_IOExceptionFromReader() {
        final Reader failingReader = new Reader() {
            @Override
            public int read(final char[] cbuf, final int off, final int len) throws IOException {
                throw new IOException("read failed");
            }

            @Override
            public void close() throws IOException {
                throw new IOException("close failed");
            }
        };

        final UncheckedIOException ex = Assertions.assertThrows(UncheckedIOException.class,
                () -> parser.deserialize(failingReader, JsonDeserConfig.create(), Map.class));

        Assertions.assertTrue(ex.getCause() instanceof IOException);
    }

    @Test
    public void testDeserialize_MapEntry() {
        Type<Map.Entry<String, Integer>> type = Type.of(new TypeReference<Map.Entry<String, Integer>>() {
        }.javaType());

        Map.Entry<String, Integer> result = parser.deserialize("{\"key\":42}", null, type);
        assertEquals("key", result.getKey());
        assertEquals(Integer.valueOf(42), result.getValue());
    }

    // G125: a blank quoted Indexed index inside a bean property or a list element was read as index 0, although IndexedType.valueOf
    // (the root path) rejects it; only a JSON null index means 0. String and Reader sources; null / quoted / bare integers unchanged.
    @Test
    public void testDeserialize_nestedIndexedBlankQuotedIndexRejected() {
        final Type<List<com.landawn.abacus.util.Indexed<String>>> listType = Type.of("List<Indexed<String>>");

        for (final String slot : new String[] { "\"\"", "''" }) {
            final String array = "[" + slot + ", \"a\"]";
            Assertions.assertThrows(NumberFormatException.class, () -> parser.deserialize("{\"idx\": " + array + "}", G125IndexedBean.class), slot);
            Assertions.assertThrows(NumberFormatException.class, () -> parser.deserialize("[" + array + "]", listType), slot);
            Assertions.assertThrows(NumberFormatException.class, () -> parser.deserialize(new StringReader("[" + array + "]"), null, listType), slot);
            Assertions.assertThrows(NumberFormatException.class, () -> parser.deserialize(array, Type.of("Indexed<String>")), slot);
        }

        assertEquals(com.landawn.abacus.util.Indexed.of("a", 0), parser.deserialize("{\"idx\": [null, \"a\"]}", G125IndexedBean.class).getIdx());
        assertEquals(com.landawn.abacus.util.Indexed.of("a", 3), parser.deserialize("{\"idx\": [\"3\", \"a\"]}", G125IndexedBean.class).getIdx());
        assertEquals(List.of(com.landawn.abacus.util.Indexed.of("a", 3)), parser.deserialize("[[3, \"a\"]]", listType));
        assertEquals(List.of(com.landawn.abacus.util.Indexed.of("a", 0)), parser.deserialize(new StringReader("[[null, \"a\"]]"), null, listType));
    }

    @Test
    public void testDeserialize_NestingDepthExceeded() {
        // Build deeply nested arrays exceeding the 256-step nested parsing budget.
        int depth = 1100;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < depth; i++) {
            sb.append('[');
        }
        for (int i = 0; i < depth; i++) {
            sb.append(']');
        }

        ParsingException exception = Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(sb.toString(), null, List.class));
        assertTrue(exception.getMessage().contains("nesting depth exceeded"));
    }

    @Test
    public void testDeserialize_NestingDepthExceeded_Braces() {
        int depth = 1100;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < depth; i++) {
            sb.append("{\"a\":");
        }
        sb.append("1");
        for (int i = 0; i < depth; i++) {
            sb.append('}');
        }

        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(sb.toString(), null, Map.class));
    }

    @Test
    public void testDeserialize_ObjectClass_BracketRoot() {
        Object listResult = parser.deserialize("[1, 2, 3]", null, Object.class);
        assertTrue(listResult instanceof List);
        assertEquals(Arrays.asList(1, 2, 3), listResult);
    }

    @Test
    public void testDeserialize_Pair() {
        Type<com.landawn.abacus.util.Pair<String, Integer>> type = Type.of(new TypeReference<com.landawn.abacus.util.Pair<String, Integer>>() {
        }.javaType());

        com.landawn.abacus.util.Pair<String, Integer> result = parser.deserialize("[\"a\", 1]", null, type);
        assertEquals("a", result.left());
        assertEquals(Integer.valueOf(1), result.right());
    }

    @Test
    public void testDeserialize_ReadNullToEmpty_VariousTypes() {
        JsonDeserConfig config = JsonDeserConfig.create().setReadNullToEmpty(true);

        int[] arr = parser.deserialize((String) null, config, int[].class);
        assertNotNull(arr);
        assertEquals(0, arr.length);

        Set<String> set = parser.deserialize((String) null, config, Set.class);
        assertNotNull(set);
        assertTrue(set.isEmpty());
    }

    @Test
    public void testDeserialize_SimpleEntry() {
        // A Map.Entry target is read by MapEntryType.valueOf, which returns an AbstractMap.SimpleEntry
        // (so AbstractMap.SimpleEntry targets, which share that handler, are satisfied too).
        Type<Map.Entry<String, Integer>> type = Type.of(new TypeReference<Map.Entry<String, Integer>>() {
        }.javaType());

        Map.Entry<String, Integer> result = parser.deserialize("{\"m\":9}", null, type);
        assertTrue(result instanceof Map.Entry);
        assertEquals("m", result.getKey());
        assertEquals(Integer.valueOf(9), result.getValue());
    }

    @Test
    public void testDeserialize_SimpleImmutableEntry() {
        Type<java.util.AbstractMap.SimpleImmutableEntry<String, Integer>> type = Type
                .of(new TypeReference<java.util.AbstractMap.SimpleImmutableEntry<String, Integer>>() {
                }.javaType());

        java.util.AbstractMap.SimpleImmutableEntry<String, Integer> result = parser.deserialize("{\"k\":7}", null, type);
        assertEquals("k", result.getKey());
        assertEquals(Integer.valueOf(7), result.getValue());
    }

    @Test
    public void test_deserialize_string() {
        JsonParser parser = new JsonParserImpl();
        String result = parser.deserialize("\"test\"", String.class);
        assertEquals("\"test\"", result);
    }

    // G139: a blank quoted Timed timestamp (root, bean property, list element; String and Reader sources) is rejected like an
    // Indexed index - it was read as timestamp 0; null / quoted / bare integers unchanged.
    @Test
    public void testDeserialize_timedBlankQuotedTimestampRejected() {
        final Type<List<com.landawn.abacus.util.Timed<String>>> listType = Type.of("List<Timed<String>>");

        for (final String slot : new String[] { "\"\"", "''", "\" \"" }) {
            final String array = "[" + slot + ", \"a\"]";
            org.junit.jupiter.api.Assertions.assertThrows(NumberFormatException.class,
                    () -> parser.deserialize("{\"timed\": " + array + "}", G139TimedBean.class), slot);
            org.junit.jupiter.api.Assertions.assertThrows(NumberFormatException.class, () -> parser.deserialize("[" + array + "]", listType), slot);
            org.junit.jupiter.api.Assertions.assertThrows(NumberFormatException.class,
                    () -> parser.deserialize(new StringReader("[" + array + "]"), null, listType), slot);
            org.junit.jupiter.api.Assertions.assertThrows(NumberFormatException.class, () -> parser.deserialize(array, Type.of("Timed<String>")), slot);
        }

        org.junit.jupiter.api.Assertions.assertEquals(com.landawn.abacus.util.Timed.of("a", 0),
                parser.deserialize("{\"timed\": [null, \"a\"]}", G139TimedBean.class).getTimed());
        org.junit.jupiter.api.Assertions.assertEquals(com.landawn.abacus.util.Timed.of("a", 3),
                parser.deserialize("{\"timed\": [\"3\", \"a\"]}", G139TimedBean.class).getTimed());
        org.junit.jupiter.api.Assertions.assertEquals(List.of(com.landawn.abacus.util.Timed.of("a", 7)), parser.deserialize("[[7, \"a\"]]", listType));
        org.junit.jupiter.api.Assertions.assertEquals(List.of(com.landawn.abacus.util.Timed.of("a", 0)),
                parser.deserialize(new StringReader("[[null, \"a\"]]"), null, listType));
    }

    @Test
    public void testDeserialize_Triple() {
        Type<com.landawn.abacus.util.Triple<String, Integer, Boolean>> type = Type
                .of(new TypeReference<com.landawn.abacus.util.Triple<String, Integer, Boolean>>() {
                }.javaType());

        com.landawn.abacus.util.Triple<String, Integer, Boolean> result = parser.deserialize("[\"a\", 1, true]", null, type);
        assertEquals("a", result.left());
        assertEquals(Integer.valueOf(1), result.middle());
        assertEquals(Boolean.TRUE, result.right());
    }

    @Test
    public void testDeserialize_Tuple1() {
        Type<com.landawn.abacus.util.Tuple.Tuple1<String>> type = Type.of(new TypeReference<com.landawn.abacus.util.Tuple.Tuple1<String>>() {
        }.javaType());

        com.landawn.abacus.util.Tuple.Tuple1<String> result = parser.deserialize("[\"only\"]", null, type);
        assertEquals("only", result._1);
    }

    @Test
    public void testDeserialize_Tuple2() {
        Type<com.landawn.abacus.util.Tuple.Tuple2<String, Integer>> type = Type.of(new TypeReference<com.landawn.abacus.util.Tuple.Tuple2<String, Integer>>() {
        }.javaType());

        com.landawn.abacus.util.Tuple.Tuple2<String, Integer> result = parser.deserialize("[\"x\", 5]", null, type);
        assertEquals("x", result._1);
        assertEquals(Integer.valueOf(5), result._2);
    }

    @Test
    public void testDeserialize_Tuple3() {
        Type<com.landawn.abacus.util.Tuple.Tuple3<String, Integer, Boolean>> type = Type
                .of(new TypeReference<com.landawn.abacus.util.Tuple.Tuple3<String, Integer, Boolean>>() {
                }.javaType());

        com.landawn.abacus.util.Tuple.Tuple3<String, Integer, Boolean> result = parser.deserialize("[\"x\", 5, false]", null, type);
        assertEquals("x", result._1);
        assertEquals(Integer.valueOf(5), result._2);
        assertEquals(Boolean.FALSE, result._3);
    }

    @Test
    public void testDeserialize_Tuple4() {
        Type<com.landawn.abacus.util.Tuple.Tuple4<Integer, Integer, Integer, Integer>> type = Type
                .of(new TypeReference<com.landawn.abacus.util.Tuple.Tuple4<Integer, Integer, Integer, Integer>>() {
                }.javaType());

        com.landawn.abacus.util.Tuple.Tuple4<Integer, Integer, Integer, Integer> result = parser.deserialize("[1, 2, 3, 4]", null, type);
        assertEquals(Integer.valueOf(1), result._1);
        assertEquals(Integer.valueOf(2), result._2);
        assertEquals(Integer.valueOf(3), result._3);
        assertEquals(Integer.valueOf(4), result._4);
    }

    @Test
    public void testDeserialize_Tuple5() {
        Type<com.landawn.abacus.util.Tuple.Tuple5<Integer, Integer, Integer, Integer, Integer>> type = Type
                .of(new TypeReference<com.landawn.abacus.util.Tuple.Tuple5<Integer, Integer, Integer, Integer, Integer>>() {
                }.javaType());

        com.landawn.abacus.util.Tuple.Tuple5<Integer, Integer, Integer, Integer, Integer> result = parser.deserialize("[1, 2, 3, 4, 5]", null, type);
        assertEquals(Integer.valueOf(5), result._5);
    }

    @Test
    public void testDeserialize_Tuple6() {
        Type<com.landawn.abacus.util.Tuple.Tuple6<Integer, Integer, Integer, Integer, Integer, Integer>> type = Type
                .of(new TypeReference<com.landawn.abacus.util.Tuple.Tuple6<Integer, Integer, Integer, Integer, Integer, Integer>>() {
                }.javaType());

        com.landawn.abacus.util.Tuple.Tuple6<Integer, Integer, Integer, Integer, Integer, Integer> result = parser.deserialize("[1, 2, 3, 4, 5, 6]", null,
                type);
        assertEquals(Integer.valueOf(6), result._6);
    }

    @Test
    public void testDeserialize_Tuple7() {
        Type<com.landawn.abacus.util.Tuple.Tuple7<Integer, Integer, Integer, Integer, Integer, Integer, Integer>> type = Type
                .of(new TypeReference<com.landawn.abacus.util.Tuple.Tuple7<Integer, Integer, Integer, Integer, Integer, Integer, Integer>>() {
                }.javaType());

        com.landawn.abacus.util.Tuple.Tuple7<Integer, Integer, Integer, Integer, Integer, Integer, Integer> result = parser.deserialize("[1, 2, 3, 4, 5, 6, 7]",
                null, type);
        assertEquals(Integer.valueOf(7), result._7);
    }

    @Test
    public void testDeserialize_Tuple8() {
        Type<com.landawn.abacus.util.Tuple.Tuple8<Integer, Integer, Integer, Integer, Integer, Integer, Integer, Integer>> type = Type
                .of(new TypeReference<com.landawn.abacus.util.Tuple.Tuple8<Integer, Integer, Integer, Integer, Integer, Integer, Integer, Integer>>() {
                }.javaType());

        com.landawn.abacus.util.Tuple.Tuple8<Integer, Integer, Integer, Integer, Integer, Integer, Integer, Integer> result = parser
                .deserialize("[1, 2, 3, 4, 5, 6, 7, 8]", null, type);
        assertEquals(Integer.valueOf(8), result._8);
    }

    @Test
    public void testDeserialize_Tuple9() {
        Type<com.landawn.abacus.util.Tuple.Tuple9<Integer, Integer, Integer, Integer, Integer, Integer, Integer, Integer, Integer>> type = Type
                .of(new TypeReference<com.landawn.abacus.util.Tuple.Tuple9<Integer, Integer, Integer, Integer, Integer, Integer, Integer, Integer, Integer>>() {
                }.javaType());

        com.landawn.abacus.util.Tuple.Tuple9<Integer, Integer, Integer, Integer, Integer, Integer, Integer, Integer, Integer> result = parser
                .deserialize("[1, 2, 3, 4, 5, 6, 7, 8, 9]", null, type);
        assertEquals(Integer.valueOf(9), result._9);
    }

    @Test
    public void testDeserialize_UnknownPropertyInBean_Throws() {
        // ignoreUnmatchedProperty defaults to true; disable it so unmatched props throw "Unknown property".
        JsonDeserConfig config = JsonDeserConfig.create().setIgnoreUnmatchedProperty(false);
        ParsingException exception = Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("{\"nope\":1}", config, Person.class));
        assertTrue(exception.getMessage().contains("Unknown property"));
    }

    @Test
    public void testDeserialize_UnwrappedArrayMismatch_Throws() {
        // Object expected to be wrapped but text ends with bracket mismatch.
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("[1,2}", null, List.class));
    }

    @Test
    public void testDeserializeBean_ScalarInput() {
        ParsingException exception = Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("1", TestBean.class));
        assertTrue(exception.getMessage().contains("Can't parse"));
    }

    @Test
    public void testDeserializeDataset_invalidJsonText_throws() {
        // Regression: malformed row JSON (bare unquoted text) must be rejected by readDataset,
        // mirroring readMap's validation (#6).
        Assertions.assertThrows(com.landawn.abacus.exception.ParsingException.class, () -> parser.deserialize("[{abc}]", Dataset.class));
    }

    @Test
    public void testDeserializeDataset_NullAndScalarInput() {
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("null", Dataset.class));
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("1", Dataset.class));
    }

    @Test
    public void testDeserializeDatasetRejectsTruncatedArrayAtEof() {
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("[", Dataset.class));
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("[{\"a\":1}", Dataset.class));
    }

    @Test
    public void testDeserializeEntityId() {
        Seid entityId = Seid.of("TestId");
        entityId.set("id", 123);
        entityId.set("type", "test");

        String json = parser.serialize(entityId);
        assertTrue(json.contains("TestId"));
        assertTrue(json.contains("\"id\": 123"));

        Seid entityId2 = parser.deserialize(json, Seid.class);
        assertEquals(entityId, entityId2);
    }

    @Test
    public void testDeserializeFromFile() throws IOException {
        String json = "{\"name\": \"Frank\",\"age\":50}";
        File file = tempDir.resolve("test.json").toFile();
        IOUtil.write(json, file);

        Person person = parser.deserialize(file, null, Person.class);

        assertEquals("Frank", person.getName());
        assertEquals(50, person.getAge());
    }

    @Test
    public void testDeserializeFromInputStream() throws IOException {
        String json = "{\"name\": \"Grace\",\"age\":33}";
        ByteArrayInputStream bais = new ByteArrayInputStream(json.getBytes());

        Person person = parser.deserialize(bais, null, Person.class);

        assertEquals("Grace", person.getName());
        assertEquals(33, person.getAge());
    }

    @Test
    public void testDeserializeFromReader() throws IOException {
        String json = "{\"name\": \"Henry\",\"age\":27}";
        StringReader reader = new StringReader(json);

        Person person = parser.deserialize(reader, null, Person.class);

        assertEquals("Henry", person.getName());
        assertEquals(27, person.getAge());
    }

    @Test
    public void testDeserializeFromString() {
        String json = "{\"name\": \"David\",\"age\":45}";
        Person person = parser.deserialize(json, null, Person.class);

        assertEquals("David", person.getName());
        assertEquals(45, person.getAge());
    }

    @Test
    public void testDeserializeFromSubstring() {
        String json = "prefix{\"name\": \"Eve\",\"age\":22}suffix";
        Person person = parser.deserialize(json, 6, json.length() - 6, null, Person.class);

        assertEquals("Eve", person.getName());
        assertEquals(22, person.getAge());
    }

    @Test
    public void testDeserializeIgnoreNullOrEmptyKeepsEmptyKeyWithNonEmptyValue() {
        JsonDeserConfig config = JsonDeserConfig.create().setIgnoreNullOrEmpty(true).setMapValueType(String.class);
        Map<String, Object> result = parser.deserialize("{\"\":\"kept\",\"blank\":\"\"}", config, Map.class);

        assertEquals("kept", result.get(""));
        assertTrue(result.containsKey(""));
        assertTrue(!result.containsKey("blank"));
    }

    @Test
    public void testDeserializeMapClassHonorsConfiguredMapInstanceType() {
        JsonDeserConfig config = JsonDeserConfig.create().setMapInstanceType(LinkedHashMap.class);
        Map<String, Object> result = parser.deserialize("{\"b\":1,\"a\":2}", config, Map.class);

        assertTrue(result instanceof LinkedHashMap);
        java.util.Iterator<String> iter = result.keySet().iterator();
        assertEquals("b", iter.next());
        assertEquals("a", iter.next());
    }

    @Test
    public void testDeserializeMapEntity() {
        MapEntity entity = new MapEntity("TestEntity");
        entity.set("prop1", "value1");
        entity.set("prop2", 123);

        String json = parser.serialize(entity);
        assertTrue(json.contains("TestEntity"));
        assertTrue(json.contains("prop1"));
        assertTrue(json.contains("value1"));

        MapEntity entity2 = parser.deserialize(json, MapEntity.class);
        assertEquals(entity, entity2);
    }

    @Test
    public void testDeserializeObjectClass_DispatchesContainers() {
        Object mapResult = parser.deserialize("{\"a\":1}", null, Object.class);
        Object listResult = parser.deserialize("[1,2]", null, Object.class);

        assertTrue(mapResult instanceof Map);
        assertEquals(1, ((Map<?, ?>) mapResult).get("a"));
        assertTrue(listResult instanceof List);
        assertEquals(Arrays.asList(1, 2), listResult);
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("1", null, Appendable.class));
    }

    @Test
    public void testDeserializeRejectsContentAfterStructuredRoot() {
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("{\"a\":1} trailing", null, Map.class));
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("[1][2]", null, List.class));
        assertEquals(1, parser.deserialize("{\"a\":1}   ", null, Map.class).size());
    }

    @Test
    public void testDeserializeRejectsMalformedObjectSeparators() {
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("{\"a\":{} \"b\"}", null, Map.class));
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("{\"a\" \"b\":1}", null, Map.class));
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("{:1}", null, Map.class));
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("{\"a\":1,}", null, Map.class));
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("{\"unknown\":{} \"junk\"}", null, TestBean.class));
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("{\"unknown\":{},}", null, TestBean.class));

        assertEquals(2, parser.deserialize("{\"a\":{}, \"b\":1}", null, Map.class).size());
        assertEquals(1, parser.deserialize("{\"\":1}", null, Map.class).size());
    }

    @Test
    public void testDeserializeRejectsMissingArraySeparators() {
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("[{} {}]", null, List.class));
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("[[] []]", null, List.class));
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("[{} 1]", null, List.class));
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("[\"a\" \"b\"]", null, List.class));
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("[{} {}]", null, Object[].class));
        Assertions.assertThrows(ParsingException.class, () -> parser.parseInto("[{} {}]", null, new Object[2]));

        assertEquals(2, parser.deserialize("[{}, {}]", null, List.class).size());
        assertArrayEquals(new Object[] { "a", "b" }, parser.deserialize("[\"a\", \"b\"]", null, Object[].class));
    }

    @Test
    public void testDeserializeRejectsWhitespaceInsideUnquotedValue() {
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("[1 2]", null, List.class));
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(new StringReader("[fal se]"), null, List.class));
        assertEquals(Arrays.asList(1, 2), parser.deserialize("[ 1 , 2 ]", null, List.class));
    }

    @Test
    public void testDeserializeRowOrientedDatasetRejectsMissingCommaOrColonInRow() {
        final JsonParser jsonParser = ParserFactory.createJsonParser();

        // Each row object is malformed exactly as a Map target rejects it; the row-oriented Dataset reader used
        // to accept it and silently rebind the cell (e.g. [{"a":"x" "y"}] read a = "y").
        for (final String json : new String[] { "[{\"a\":\"x\" \"y\"}]", "[{\"a\" \"b\":1}]", "[{\"a\":\"x\" 5}]", "[{\"a\":\"x\" 5,\"b\":1}]",
                "[{\"a\":1 {\"b\":2}}]", "[{\"a\":\"x\" [1]}]", "[{\"a\":1,:2}]", "[{:1}]", "[{\"a\":{\"b\":2} \"c\"}]", "[{\"a\":[1] 3}]" }) {
            Assertions.assertThrows(ParsingException.class, () -> jsonParser.deserialize(json, Type.of("List<Map<String, Object>>")), json);
            Assertions.assertThrows(ParsingException.class, () -> jsonParser.deserialize(json, Dataset.class), json);
        }

        // well-formed rows are unaffected
        final Dataset ds = jsonParser.deserialize("[{\"a\":1, \"b\":\"x\", \"c\":{\"d\":1}, \"e\":[1,2]}, {a:2, b:y}]", Dataset.class);
        assertEquals(Arrays.asList("a", "b", "c", "e"), ds.columnNames());
        assertEquals(Arrays.asList(1, 2), ds.getColumn("a"));
        assertEquals(Arrays.asList("x", "y"), ds.getColumn("b"));
        assertEquals(Arrays.asList(N.asMap("d", 1), null), ds.getColumn("c"));
        assertEquals(Arrays.asList(Arrays.asList(1, 2), null), ds.getColumn("e"));
    }

    @Test
    public void testDeserializeSheet_InvalidColumnKeyType() {
        String json = "{\"rowKeyType\":\"String\",\"columnKeyType\":\"Integer\",\"rowKeySet\":[\"R1\"],\"columnKeySet\":[1],\"columnTypes\":[\"Integer\"],\"columns\":{\"bad\":[1]}}";

        ParsingException exception = Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(json, Sheet.class));
        assertTrue(exception.getMessage().contains("can't be parsed as type"));
    }

    @Test
    public void testDeserializeSheet_NullAndScalarInput() {
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("null", Sheet.class));
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("1", Sheet.class));
    }

    @Test
    public void testDeserializeSheet_UnknownColumnKey() {
        String json = "{\"rowKeyType\":\"String\",\"columnKeyType\":\"Integer\",\"rowKeySet\":[\"R1\"],\"columnKeySet\":[1],\"columnTypes\":[\"Integer\"],\"columns\":{\"2\":[1]}}";

        ParsingException exception = Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(json, Sheet.class));
        assertTrue(exception.getMessage().contains("is not found column list"));
    }

    @Test
    public void testEdgeCases_EmptyCollections() {
        List<String> emptyList = new ArrayList<>();
        String listJson = parser.serialize(emptyList);
        List<String> deserializedList = parser.deserialize(listJson, null, List.class);
        Assertions.assertTrue(deserializedList.isEmpty());

        Map<String, Object> emptyMap = new HashMap<>();
        String mapJson = parser.serialize(emptyMap);
        Map<String, Object> deserializedMap = parser.deserialize(mapJson, null, Map.class);
        Assertions.assertTrue(deserializedMap.isEmpty());

        Object[] emptyArray = new Object[0];
        String arrayJson = parser.serialize(emptyArray);
        Object[] deserializedArray = parser.deserialize(arrayJson, null, Object[].class);
        Assertions.assertEquals(0, deserializedArray.length);
    }

    @Test
    public void testEdgeCases_NullValues() {
        List<String> listWithNulls = Arrays.asList("a", null, "c");
        String listJson = parser.serialize(listWithNulls);
        List<String> deserializedList = parser.deserialize(listJson, null, List.class);
        Assertions.assertEquals(3, deserializedList.size());
        Assertions.assertNull(deserializedList.get(1));

        Map<String, String> mapWithNulls = new HashMap<>();
        mapWithNulls.put("key1", "value1");
        mapWithNulls.put("key2", null);
        String mapJson = parser.serialize(mapWithNulls);
        Map<String, String> deserializedMap = parser.deserialize(mapJson, null, Map.class);
        Assertions.assertEquals("value1", deserializedMap.get("key1"));
        Assertions.assertNull(deserializedMap.get("key2"));
    }

    @Test
    public void testEmptyJson() {
        assertEquals(new HashMap<>(), parser.deserialize("{}", null, Map.class));
        assertEquals(new ArrayList<>(), parser.deserialize("[]", null, List.class));
    }

    @Test
    public void entityNamesRequireExactlyOneColonBeforeTheirPropertyMap() {
        for (final Class<?> target : new Class<?>[] { MapEntity.class, com.landawn.abacus.util.EntityId.class, Seid.class }) {
            final Type<?> listType = Type.of("List<" + target.getName() + ">");
            for (final String json : new String[] { "{\"E\" {\"id\":1}}", "{\"E\"::{\"id\":1}}", "{\"E\":{\"id\":1}:}", "{\"E\":ignored{\"id\":1}}",
                    "{ignored\"E\":{\"id\":1}}", "\"E\" {\"id\":1}", "E::{id:1}" }) {
                Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(json, target), target + ": " + json);
                Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(new StringReader(json), target), target + ": " + json);
                Assertions.assertThrows(ParsingException.class, () -> parser.parse(json, null, target), target + ": " + json);
                if (json.startsWith("{")) {
                    // Nested entities enter the readers after their opening brace has already been consumed.
                    final String nested = "[" + json + "]";
                    Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(nested, listType), target + ": " + nested);
                    Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(new StringReader(nested), listType), target + ": " + nested);
                }
            }

            for (final String json : new String[] { "{\"E\":{\"id\":1}}", "{'E':{'id':1}}", "{E:{id:1}}", "E:{id:1}" }) {
                final Object expected = target == MapEntity.class ? new MapEntity("E").set("id", 1) : Seid.of("E").set("id", 1);
                assertEquals(expected, parser.deserialize(json, target), json);
                assertEquals(expected, parser.deserialize(new StringReader(json), target), json);
                assertEquals(expected, parser.parse(json, null, target), json);
                if (json.startsWith("{")) {
                    assertEquals(List.of(expected), parser.deserialize("[" + json + "]", listType), json);
                    assertEquals(List.of(expected), parser.deserialize(new StringReader("[" + json + "]"), listType), json);
                }
            }
        }
    }

    @Test
    public void testEscapedCharacters() {
        String json = "{\"text\":\"Line1\\nLine2\\tTabbed\\\"Quoted\\\"\"}";
        Map<String, String> map = parser.deserialize(json, null, Map.class);

        assertEquals("Line1\nLine2\tTabbed\"Quoted\"", map.get("text"));
    }

    // G08-53: writeLongAsString is honoured by AbstractLongType, AtomicLongType and MutableLongType, but the
    // map-key predicate only tested Type.isLong(). A MutableLong key (whose handler does report isNumber())
    // was therefore written unquoted through stringOf while the identical value was written as "1".
    @Test
    public void fixG08_F53_longCarryingMapKeysFollowWriteLongAsString() {
        final JsonSerConfig config = JsonSerConfig.create().setWriteLongAsString(true).setQuoteMapKey(false);

        assertEquals("{\"1\": \"1\"}",
                parser.serialize(N.asMap(com.landawn.abacus.util.MutableLong.of(1L), com.landawn.abacus.util.MutableLong.of(1L)), config));
        assertEquals("{\"1\": \"1\"}",
                parser.serialize(N.asMap(new java.util.concurrent.atomic.AtomicLong(1L), new java.util.concurrent.atomic.AtomicLong(1L)), config));
        assertEquals("{\"1\": \"1\"}", parser.serialize(N.asMap(1L, 1L), config));

        // with the flag off the key keeps its plain unquoted number text
        final JsonSerConfig plain = JsonSerConfig.create().setQuoteMapKey(false);
        assertEquals("{1: 1}", parser.serialize(N.asMap(com.landawn.abacus.util.MutableLong.of(1L), com.landawn.abacus.util.MutableLong.of(1L)), plain));
        assertEquals("{1: 1}", parser.serialize(N.asMap(1L, 1L), plain));
    }

    // G08-105: both @JsonXmlField(isJsonRawValue=true) capture loops treated EOF as a normal terminator and
    // counted only their own delimiter, so a mismatched payload was stored as malformed "raw JSON" and an
    // unterminated one was reported with the unrelated "should be wrapped or unwrapped" message.
    @Test
    public void fixG08_F105_rawJsonCaptureRejectsUnterminatedAndMismatchedValues() {
        for (final String json : new String[] { "{\"raw\":{\"a\":1", "{\"raw\":[1,2", "{\"raw\":{", "{\"raw\":[" }) {
            final ParsingException e = Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(json, RawJsonBean.class), json);
            assertTrue(e.getMessage().contains("Unterminated raw JSON value for property: raw"), e.getMessage());
        }

        for (final String json : new String[] { "{\"raw\":{\"a\":[1}}", "{\"raw\":[{\"b\":1]}" }) {
            final ParsingException e = Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(json, RawJsonBean.class), json);
            assertTrue(e.getMessage().contains("Mismatched delimiters in raw JSON value for property: raw"), e.getMessage());
        }

        // well-formed payloads are unchanged, including delimiters inside quoted strings
        assertEquals("{\"a\": 1}", parser.deserialize("{\"raw\":{\"a\":1}}", RawJsonBean.class).getRaw());
        assertEquals("[1, {\"b\": 3}]", parser.deserialize("{\"raw\":[1,{\"b\":3}]}", RawJsonBean.class).getRaw());
        assertEquals("{}", parser.deserialize("{\"raw\":{}}", RawJsonBean.class).getRaw());
        assertEquals("[]", parser.deserialize("{\"raw\":[]}", RawJsonBean.class).getRaw());
        assertEquals("{\"a\": \"}\"}", parser.deserialize("{\"raw\":{\"a\":\"}\"},\"n\":7}", RawJsonBean.class).getRaw());
        assertEquals(7, parser.deserialize("{\"raw\":{\"a\":\"}\"},\"n\":7}", RawJsonBean.class).getN());
        assertEquals("[\"]\", \"[\"]", parser.deserialize("{\"raw\":[\"]\",\"[\"]}", RawJsonBean.class).getRaw());
    }

    @Test
    void nestedParsingBudgetIncludesTypedWrapperDispatch() {
        final String[] elementTypes = { "java.lang.Object", "com.landawn.abacus.util.Holder<java.lang.Object>",
                "com.landawn.abacus.util.u.Optional<com.landawn.abacus.util.Holder<java.lang.Object>>" };
        for (int wrappers = 0; wrappers < elementTypes.length; wrappers++) {
            final Type<List<?>> type = Type.of("java.util.List<" + elementTypes[wrappers] + ">");
            final int allowedMaps = 256 - wrappers;
            final String rejected = "[" + nestedBudgetJson(0, allowedMaps + 1, "null") + "]";
            final String accepted = "[" + nestedBudgetJson(0, allowedMaps, "null") + "]";
            for (final boolean useReader : new boolean[] { false, true }) {
                Assertions.assertThrows(ParsingException.class, () -> {
                    if (useReader) {
                        parser.deserialize(new StringReader(rejected), null, type);
                    } else {
                        parser.deserialize(rejected, null, type);
                    }
                });
                final List<?> values = useReader ? parser.deserialize(new StringReader(accepted), null, type) : parser.deserialize(accepted, null, type);
                assertEquals(1, values.size());
                Object value = values.get(0);
                if (value instanceof com.landawn.abacus.util.u.Optional<?> optional) {
                    value = optional.get();
                }
                if (value instanceof com.landawn.abacus.util.Holder<?> holder) {
                    value = holder.value();
                }
                for (int level = 0; level < allowedMaps; level++) {
                    value = ((Map<?, ?>) value).get("a");
                }
                assertNull(value);
            }
        }
    }

    @Test
    void nestedParsingBudgetRejectsBeforeExhaustingTheDefaultStackAndRecovers() {
        // Repeat rejection and boundary parsing so both cold and compiled recursive paths are exercised.
        for (int round = 0; round < 20; round++) {
            final String leaf = round % 3 == 0 ? "null" : round % 3 == 1 ? "\"\"" : "\"\u00e9\ud83d\ude42\"";
            final Object expectedLeaf = round % 3 == 0 ? null : round % 3 == 1 ? "" : "\u00e9\ud83d\ude42";
            for (int shape = 0; shape < 3; shape++) {
                final Class<?> rootClass = shape == 1 ? List.class : Map.class;
                for (final int depth : new int[] { 1100, 258, 257, 256, 1 }) {
                    final String json = nestedBudgetJson(shape, depth, leaf);
                    for (final boolean useReader : new boolean[] { false, true }) {
                        if (depth > 257) {
                            final ParsingException failure = Assertions.assertThrows(ParsingException.class, () -> {
                                if (useReader) {
                                    parser.deserialize(new StringReader(json), null, rootClass);
                                } else {
                                    parser.deserialize(json, null, rootClass);
                                }
                            });
                            assertTrue(failure.getMessage().contains("nesting depth exceeded 256"));
                        } else {
                            Object value = useReader ? parser.deserialize(new StringReader(json), null, rootClass) : parser.deserialize(json, null, rootClass);
                            // Inspect iteratively: recursive equality would itself depend on the test thread's stack.
                            for (int level = 0; level < depth; level++) {
                                value = value instanceof Map<?, ?> map ? map.get("a") : ((List<?>) value).get(0);
                            }
                            assertEquals(expectedLeaf, value);
                        }
                    }
                }
            }
        }
        assertEquals(Map.of(), parser.deserialize("{}", Map.class));
        assertEquals(List.of(), parser.deserialize("[]", List.class));
    }

    @Test
    public void testInvalidJson() {
        Assertions.assertThrows(Exception.class, () -> {
            parser.deserialize("{invalid json}", null, Map.class);
        });

        Assertions.assertThrows(Exception.class, () -> {
            parser.deserialize("[1,2,", null, List.class);
        });

        Assertions.assertThrows(Exception.class, () -> {
            parser.deserialize("{'single quotes'}", null, Map.class);
        });
    }

    @Test
    public void testLargeData() {
        List<Map<String, Object>> largeList = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            Map<String, Object> item = new HashMap<>();
            item.put("id", i);
            item.put("name", "Item " + i);
            item.put("value", Math.random() * 1000);
            largeList.add(item);
        }

        String json = parser.serialize(largeList);
        List<Map<String, Object>> deserialized = parser.deserialize(json, null, List.class);

        Assertions.assertEquals(1000, deserialized.size());
        Assertions.assertEquals(0, deserialized.get(0).get("id"));
        Assertions.assertEquals(999, deserialized.get(999).get("id"));
    }

    @Test
    public void testNumbers() {
        String json = "{\"int\":123,\"long\":123456789012345,\"float\":123.45,\"double\":123.456789}";
        Map<String, Object> map = parser.deserialize(json, null, Map.class);

        assertTrue(map.get("int") instanceof Integer);
        assertTrue(map.get("long") instanceof Long);
        assertTrue(map.get("double") instanceof Double);
    }

    @Test
    public void test_ParameterizedBean() throws Exception {

        ParameterizedBean<Integer, String, Double, Byte, Short> bean = new ParameterizedBean<>();
        bean.setA(100);
        bean.setB(new String[] { "one", "two", "three" });
        bean.setCList(N.toList(11.11, 22.22, 33.33));
        bean.setMapList(N.toList(N.asMap((byte) 1, (short) 10), N.asMap((byte) 2, (short) 20)));
        bean.setName("ParameterizedBean");
        bean.setBb(new String[][] { { "aa", "bb" }, { "cc", "dd" } });
        bean.setMap2(N.asMap(N.asSingletonList(new Byte[] { 1, 2 }), N.asSingletonList(new String[][] { { "v11", "v12" }, { "v21", "v22" } })));
        bean.setMap3(N.asMap(N.asSingletonList(new String[] { "s1", "s2" }), new String[][] { { "m31", "m32" }, { "m41", "m42" } }));
        bean.setMap4(N.asMap(N.asSingletonList(new String[][] { { "x1", "x2" }, { "y1", "y2" } }), (byte) 100));

        String json = N.toJson(bean);
        assertTrue(json.contains("ParameterizedBean"));

        ParameterizedBean<Integer, String, Double, Byte, Short> fromFastJson = FastJson.fromJson(json,
                new TypeReference<ParameterizedBean<Integer, String, Double, Byte, Short>>() {
                }.javaType());
        assertParameterizedBeanTypes(json, fromFastJson);

        Type<ParameterizedBean<Integer, String, Double, Byte, Short>> type = Type
                .of(new TypeReference<ParameterizedBean<Integer, String, Double, Byte, Short>>() {
                }.javaType());
        assertTrue(type.name().contains("ParameterizedBean"));
        assertNotNull(type.javaType());

        ParameterizedBean<Integer, String, Double, Byte, Short> fromN = N.fromJson(json, type);
        assertParameterizedBeanTypes(json, fromN);
    }

    // parse

    // G08-54: parse(String, JsonDeserConfig, Type) dereferenced a null targetType (NPE in emptyOrDefault for an
    // empty source, in targetType.serializationType() otherwise) while every deserialize sibling reports
    // IllegalArgumentException naming the argument. The failure must not depend on the source content either.
    @Test
    public void fixG08_F54_parseRejectsNullTargetType() {
        final Type<Object> nullType = null;

        for (final String source : new String[] { "{\"a\":1}", "", "   ", "[]", null }) {
            final IllegalArgumentException e = Assertions.assertThrows(IllegalArgumentException.class, () -> parser.parse(source, null, nullType),
                    String.valueOf(source));
            assertTrue(e.getMessage().contains("targetType"), e.getMessage());
        }

        // a real target type is still accepted
        assertEquals(1, parser.parse("{\"a\":1}", null, Type.of(Map.class)).size());
    }

    @Test
    public void testparse_Array() {
        int[] intArray = parser.parse("[1,2,3]", null, int[].class);
        Assertions.assertArrayEquals(new int[] { 1, 2, 3 }, intArray);

        String[] strArray = parser.parse("[\"a\",\"b\",\"c\"]", null, String[].class);
        Assertions.assertArrayEquals(new String[] { "a", "b", "c" }, strArray);

        Object[] objArray = parser.parse("[1,\"two\",true]", null, Object[].class);
        Assertions.assertEquals(3, objArray.length);
    }

    @Test
    public void testparse_ComplexTypes() {
        Map<String, Object> result1 = parser.parse("{\"key\":\"value\"}", null, Map.class);
        Assertions.assertEquals("value", result1.get("key"));

        List<String> result2 = parser.parse("[\"a\",\"b\",\"c\"]", null, List.class);
        Assertions.assertEquals(3, result2.size());
        Assertions.assertEquals("a", result2.get(0));

        String json = "{\"list\":[1,2,3],\"map\":{\"nested\":\"value\"}}";
        Map<String, Object> result3 = parser.parse(json, null, Map.class);
        Assertions.assertTrue(result3.get("list") instanceof List);
        Assertions.assertTrue(result3.get("map") instanceof Map);
    }

    @Test
    public void testParse_DatasetRoundTrip() {
        Dataset dataset = new RowDataset(Arrays.asList("name", "age"), Arrays.asList(Arrays.asList("Tom", "Jerry"), Arrays.asList(10, 12)));
        String json = parser.serialize(dataset);

        Dataset parsed = parser.parse(json, null, Dataset.class);

        assertNotNull(parsed);
        assertEquals(dataset, parsed);
    }

    @Test
    public void testParse_SheetAndTypedMapWithArrayValues() {
        Sheet<String, Integer, Integer> sheet = new Sheet<>(Arrays.asList("R1", "R2"), Arrays.asList(1, 2), new Integer[][] { { 10, 20 }, { 30, 40 } });
        String sheetJson = parser.serialize(sheet, JsonSerConfig.create().setWriteColumnType(true).setWriteRowColumnKeyType(true).setQuotePropName(true));

        Sheet<String, Integer, Integer> parsedSheet = parser.parse(sheetJson, null, Sheet.class);
        assertEquals(sheet, parsedSheet);

        String mapJson = "{\"first\":[1,2],\"second\":[3,4,5]}";
        Type<Map<String, int[]>> mapType = Type.of(new TypeReference<Map<String, int[]>>() {
        }.javaType());
        Map<String, int[]> parsedMap = parser.parse(mapJson, null, mapType);

        assertEquals(2, parsedMap.size());
        assertArrayEquals(new int[] { 1, 2 }, parsedMap.get("first"));
        assertArrayEquals(new int[] { 3, 4, 5 }, parsedMap.get("second"));
    }

    @Test
    public void testparse_SimpleTypes() {
        String result1 = parser.parse("\"hello\"", null, String.class);
        Assertions.assertEquals("\"hello\"", result1);

        Integer result2 = parser.parse("123", null, Integer.class);
        Assertions.assertEquals(123, result2);

        Boolean result3 = parser.parse("true", null, Boolean.class);
        Assertions.assertTrue(result3);

        String result4 = parser.parse(null, null, String.class);
        Assertions.assertNull(result4);

        String result5 = parser.parse("", null, String.class);
        Assertions.assertEquals("", result5);
    }

    @Test
    public void testparse_WithConfig() {
        JsonDeserConfig config = JsonDeserConfig.create().setReadNullToEmpty(true);

        String result1 = parser.parse(null, config, String.class);
        Assertions.assertEquals("", result1);

        List<String> result2 = parser.parse(null, config, List.class);
        Assertions.assertNotNull(result2);
        Assertions.assertTrue(result2.isEmpty());

        Map<String, Object> result3 = parser.parse(null, config, Map.class);
        Assertions.assertNotNull(result3);
        Assertions.assertTrue(result3.isEmpty());
    }

    @Test
    public void testparseToObject() {
        String json = "{\"name\": \"John\",\"age\":30}";
        Person person = parser.parse(json, null, Person.class);

        assertEquals("John", person.getName());
        assertEquals(30, person.getAge());
    }

    @Test
    public void testParseWithConfigNullTargetClassMessageNamesTargetClass() {
        final JsonParserImpl impl = new JsonParserImpl();
        final IllegalArgumentException e = Assertions.assertThrows(IllegalArgumentException.class,
                () -> impl.parse("{}", new JsonDeserConfig(), (Class<Map>) null));
        assertTrue(e.getMessage().contains("targetClass"), e.getMessage());
    }

    @Test
    public void testParse_EmptySourceIntoCollectionIsNoOp() {
        // regression: parse("", collection) fabricated a spurious "" element
        final java.util.List<String> out = new java.util.ArrayList<>();
        parser.parseInto("", null, out);
        Assertions.assertTrue(out.isEmpty());
    }

    @Test
    public void testparse_OutputArray() {
        Object[] output = new Object[3];
        parser.parseInto("[\"a\",\"b\",\"c\"]", null, output);
        Assertions.assertEquals("a", output[0]);
        Assertions.assertEquals("b", output[1]);
        Assertions.assertEquals("c", output[2]);

        Object[] output2 = new Object[3];
        parser.parseInto(null, null, output2);
        Assertions.assertNull(output2[0]);
    }

    @Test
    public void testparse_OutputCollection() {
        List<String> output = new ArrayList<>();
        parser.parseInto("[\"x\",\"y\",\"z\"]", null, output);
        Assertions.assertEquals(3, output.size());
        Assertions.assertEquals("x", output.get(0));

        Set<Integer> outputSet = new HashSet<>();
        parser.parseInto("[1,2,3]", null, outputSet);
        Assertions.assertEquals(3, outputSet.size());
        Assertions.assertTrue(outputSet.contains(1));

        List<String> output2 = new ArrayList<>();
        parser.parseInto(null, null, output2);
        Assertions.assertTrue(output2.isEmpty());
    }

    @Test
    public void testparse_OutputMap() {
        Map<String, Object> output = new HashMap<>();
        parser.parseInto("{\"a\":1,\"b\":2}", null, output);
        Assertions.assertEquals(2, output.size());
        Assertions.assertEquals(1, output.get("a"));
        Assertions.assertEquals(2, output.get("b"));

        Map<String, Object> output2 = new HashMap<>();
        parser.parseInto("", null, output2);
        Assertions.assertTrue(output2.isEmpty());
    }

    @Test
    public void testParseIntoNonEmptyCollectionKeepsLeadingEmptyElement() {
        final JsonParser jsonParser = ParserFactory.createJsonParser();

        for (final String json : new String[] { "[,1]", "[ ,1]", "[,]" }) {
            final List<Object> fresh = new ArrayList<>();
            jsonParser.parseInto(json, null, fresh);

            final List<Object> prePopulated = new ArrayList<>(Arrays.asList("x"));
            jsonParser.parseInto(json, null, prePopulated);

            // the elements appended to a non-empty target are the same as those read into an empty one
            assertEquals(fresh, prePopulated.subList(1, prePopulated.size()), json);
            assertEquals(jsonParser.deserialize(json, List.class), fresh, json);
        }

        final List<Object> prePopulated = new ArrayList<>(Arrays.asList("x"));
        jsonParser.parseInto("[,1]", null, prePopulated);
        assertEquals(Arrays.asList("x", "", 1), prePopulated);
    }

    @Test
    public void testParseIntoRejectsInsufficientArrayCapacityForWrappedAndUnwrappedValues() {
        for (final String source : List.of("1", "[1]", "\"one\"", "[\"one\"]", "true", "null", "[null]")) {
            // The caller owns this array; allocating a replacement would silently discard the parsed value.
            Assertions.assertThrows(IndexOutOfBoundsException.class, () -> parser.parseInto(source, new Object[0]), source);
            Assertions.assertThrows(IndexOutOfBoundsException.class, () -> parser.parseInto(source, JsonDeserConfig.create(), new Object[0]), source);
        }

        final Object[] output = { "old", "tail" };
        parser.parseInto("1", output);
        assertArrayEquals(new Object[] { 1, "tail" }, output);
        parser.parseInto("", output);
        parser.parseInto((String) null, output);
        parser.parseInto("[]", output);
        assertArrayEquals(new Object[] { 1, "tail" }, output);
        parser.parseInto("[]", new Object[0]);
        parser.parseInto("", new Object[0]);
        parser.parseInto((String) null, new Object[0]);
        parser.parseInto("null", JsonDeserConfig.create().setIgnoreNullOrEmpty(true), new Object[0]);
        parser.parseInto("[null]", JsonDeserConfig.create().setIgnoreNullOrEmpty(true), new Object[0]);
    }

    @Test
    public void testparseToArray() {
        String json = "[1,2,3,4,5]";
        Integer[] array = new Integer[5];
        parser.parseInto(json, null, array);

        assertArrayEquals(new Integer[] { 1, 2, 3, 4, 5 }, array);
    }

    @Test
    public void testparseToCollection() {
        String json = "[\"a\",\"b\",\"c\"]";
        List<String> list = new ArrayList<>();
        parser.parseInto(json, null, list);

        assertEquals(Arrays.asList("a", "b", "c"), list);
    }

    @Test
    public void testparseToMap() {
        String json = "{\"key1\": \"value1\",\"key2\": \"value2\"}";
        Map<String, String> map = new HashMap<>();
        parser.parseInto(json, null, map);

        assertEquals("value1", map.get("key1"));
        assertEquals("value2", map.get("key2"));
    }

    @Test
    public void testPrimitiveArrays() {
        int[] intArray = { 1, 2, 3 };
        String intResult = parser.serialize(intArray);
        int[] intDeserialized = parser.deserialize(intResult, null, int[].class);
        Assertions.assertArrayEquals(intArray, intDeserialized);

        double[] doubleArray = { 1.1, 2.2, 3.3 };
        String doubleResult = parser.serialize(doubleArray);
        double[] doubleDeserialized = parser.deserialize(doubleResult, null, double[].class);
        Assertions.assertArrayEquals(doubleArray, doubleDeserialized);

        boolean[] boolArray = { true, false, true };
        String boolResult = parser.serialize(boolArray);
        boolean[] boolDeserialized = parser.deserialize(boolResult, null, boolean[].class);
        Assertions.assertArrayEquals(boolArray, boolDeserialized);
    }

    @Test
    public void testPrimitiveListBlankInputRemainsNullWithReadNullToEmpty(@TempDir final Path directory) throws IOException {
        final Class<?>[] types = { com.landawn.abacus.util.BooleanList.class, com.landawn.abacus.util.ByteList.class, com.landawn.abacus.util.ShortList.class,
                com.landawn.abacus.util.CharList.class, com.landawn.abacus.util.IntList.class, com.landawn.abacus.util.LongList.class,
                com.landawn.abacus.util.FloatList.class, com.landawn.abacus.util.DoubleList.class };

        for (final Class<?> type : types) {
            for (final boolean readNullToEmpty : new boolean[] { false, true }) {
                final JsonDeserConfig config = JsonDeserConfig.create().setReadNullToEmpty(readNullToEmpty);
                final String message = type.getSimpleName() + ": readNullToEmpty=" + readNullToEmpty;

                // Primitive lists retain their existing null/blank semantics; [] explicitly represents an empty list.
                for (final String json : new String[] { null, "", " ", "\t\r\n" }) {
                    Assertions.assertNull(parser.parse(json, config, type), message);
                    Assertions.assertNull(parser.deserialize(json, config, type), message);
                    if (json != null) {
                        assertPrimitiveListOutcome(json, type, null, null, config, directory);
                    }
                }

                final Object empty = parser.deserialize("[]", config, type);
                assertEquals(type, empty.getClass(), message);
                assertEquals(0, ((com.landawn.abacus.util.PrimitiveList<?, ?, ?>) empty).size(), message);
                assertPrimitiveListOutcome("[]", type, empty, null, config, directory);
            }
        }
    }

    // Explicit values pin compatibility. Comparing only with primitive arrays hid CharList/BooleanList value changes.
    @Test
    public void testPrimitiveListConversionsMatchAtRootAndNested(@TempDir final Path directory) throws IOException {
        final Object[][] cases = { { com.landawn.abacus.util.CharList.class, "[1,2]", com.landawn.abacus.util.CharList.of('1', '2') },
                { com.landawn.abacus.util.CharList.class, "[97]", com.landawn.abacus.util.CharList.of('a') },
                { com.landawn.abacus.util.CharList.class, "[\"1\",\"2\"]", com.landawn.abacus.util.CharList.of('1', '2') },
                { com.landawn.abacus.util.CharList.class, "['a',\"\\\"\"]", com.landawn.abacus.util.CharList.of('a', '"') },
                // Boolean text, quoted or not: 1, Y and true are true; 0, -1, n and false are false (code review 2026-10-05).
                { com.landawn.abacus.util.BooleanList.class, "[1,0]", com.landawn.abacus.util.BooleanList.of(true, false) },
                { com.landawn.abacus.util.BooleanList.class, "[true,-1]", com.landawn.abacus.util.BooleanList.of(true, false) },
                { com.landawn.abacus.util.BooleanList.class, "[\"Y\",\"n\"]", com.landawn.abacus.util.BooleanList.of(true, false) },
                { com.landawn.abacus.util.BooleanList.class, "[\"1\",\"0\"]", com.landawn.abacus.util.BooleanList.of(true, false) },
                { com.landawn.abacus.util.BooleanList.class, "[0,-1,\"-1\"]", com.landawn.abacus.util.BooleanList.of(false, false, false) },
                { com.landawn.abacus.util.BooleanList.class, "[1,null]", com.landawn.abacus.util.BooleanList.of(true, false) },
                { com.landawn.abacus.util.ByteList.class, "[1,2]", com.landawn.abacus.util.ByteList.of((byte) 1, (byte) 2) },
                { com.landawn.abacus.util.ShortList.class, "[1,2]", com.landawn.abacus.util.ShortList.of((short) 1, (short) 2) },
                { com.landawn.abacus.util.IntList.class, "[1,2]", com.landawn.abacus.util.IntList.of(1, 2) },
                { com.landawn.abacus.util.LongList.class, "[1,9223372036854775807]", com.landawn.abacus.util.LongList.of(1, Long.MAX_VALUE) },
                { com.landawn.abacus.util.FloatList.class, "[1.5,-0.0]", com.landawn.abacus.util.FloatList.of(1.5f, -0.0f) },
                { com.landawn.abacus.util.DoubleList.class, "[1.5,-0.0]", com.landawn.abacus.util.DoubleList.of(1.5, -0.0) } };
        for (final Object[] testCase : cases) {
            // These settings affect surrounding containers, not a primitive list's own element conversions.
            for (final boolean readNullToEmpty : new boolean[] { false, true }) {
                for (final boolean ignoreNullOrEmpty : new boolean[] { false, true }) {
                    for (final boolean elementHint : new boolean[] { false, true }) {
                        final JsonDeserConfig config = JsonDeserConfig.create().setReadNullToEmpty(readNullToEmpty).setIgnoreNullOrEmpty(ignoreNullOrEmpty);
                        if (elementHint) {
                            config.setElementType(String.class);
                        }
                        assertPrimitiveListOutcome((String) testCase[1], (Class<?>) testCase[0], testCase[2], null, config, directory);
                    }
                }
            }
        }

        assertPrimitiveListOutcome("[1.5]", com.landawn.abacus.util.IntList.class, null, NumberFormatException.class, JsonDeserConfig.create(), directory);
        // 2026-10-05: the array codecs read a quoted element by its decoded content and an unquoted null as the element default;
        // an unbracketed null root is a one-element list, as a null root reads into int[] as {0}.
        assertPrimitiveListOutcome("null", com.landawn.abacus.util.IntList.class, com.landawn.abacus.util.IntList.of(0), null, JsonDeserConfig.create(),
                directory);
        assertPrimitiveListOutcome("[1,null]", com.landawn.abacus.util.IntList.class, com.landawn.abacus.util.IntList.of(1, 0), null, JsonDeserConfig.create(),
                directory);
        assertPrimitiveListOutcome("[\"1\",\"2\"]", com.landawn.abacus.util.IntList.class, com.landawn.abacus.util.IntList.of(1, 2), null,
                JsonDeserConfig.create(), directory);
        assertPrimitiveListOutcome("[1,null]", com.landawn.abacus.util.CharList.class, com.landawn.abacus.util.CharList.of('1', '\0'), null,
                JsonDeserConfig.create(), directory);
        // Any other text, quoted or not, is not a boolean value; text is never parsed as a number.
        for (final String json : new String[] { "[1,2]", "[1.5]", "[1.0]", "[97]", "[\"1\",\"2\"]", "[0,-1,\"-2\"]", "[\"yes\"]" }) {
            assertPrimitiveListOutcome(json, com.landawn.abacus.util.BooleanList.class, null, IllegalArgumentException.class, JsonDeserConfig.create(),
                    directory);
        }
        assertPrimitiveListOutcome("null", com.landawn.abacus.util.BooleanList.class, com.landawn.abacus.util.BooleanList.of(false), null,
                JsonDeserConfig.create(), directory);
    }

    @Test
    public void testPrimitiveListStructureAndUnbracketedRoots(@TempDir final Path directory) throws IOException {
        for (final Class<?> type : new Class<?>[] { com.landawn.abacus.util.CharList.class, com.landawn.abacus.util.BooleanList.class,
                com.landawn.abacus.util.ByteList.class, com.landawn.abacus.util.ShortList.class, com.landawn.abacus.util.IntList.class,
                com.landawn.abacus.util.LongList.class, com.landawn.abacus.util.FloatList.class, com.landawn.abacus.util.DoubleList.class }) {
            // The elements are 1 and 0, valid for every element type (a boolean rejects 2), so only the structure is wrong.
            for (final String bad : new String[] { "[1,0] x", "[1,0]]", "[1,0] [1]", "x[1]", "[1,0", "[[1]]", "[{}]", "[\"1\" \"0\"]" }) {
                assertPrimitiveListOutcome(bad, type, null, ParsingException.class, JsonDeserConfig.create(), directory);
            }
        }
        assertPrimitiveListOutcome("\uFEFF[1,2]", com.landawn.abacus.util.CharList.class, com.landawn.abacus.util.CharList.of('1', '2'), null,
                JsonDeserConfig.create(), directory);
        assertPrimitiveListOutcome("1,2", com.landawn.abacus.util.IntList.class, com.landawn.abacus.util.IntList.of(1, 2), null, JsonDeserConfig.create(),
                directory);
        assertPrimitiveListOutcome("1,0", com.landawn.abacus.util.BooleanList.class, com.landawn.abacus.util.BooleanList.of(true, false), null,
                JsonDeserConfig.create(), directory);
        assertPrimitiveListOutcome("1,2", com.landawn.abacus.util.BooleanList.class, null, IllegalArgumentException.class, JsonDeserConfig.create(), directory);

        for (final Object list : new Object[] { com.landawn.abacus.util.LongList.of(1, Long.MAX_VALUE), com.landawn.abacus.util.CharList.of('a', '"'),
                com.landawn.abacus.util.BooleanList.of(true, false), com.landawn.abacus.util.DoubleList.of(1.5, -0.0) }) {
            for (final boolean bracket : new boolean[] { true, false }) {
                final String json = parser.serialize(list, JsonSerConfig.create().setBracketRootValue(bracket));
                assertPrimitiveListOutcome(json, list.getClass(), list, null, JsonDeserConfig.create(), directory);
            }
        }
    }

    // G03-02: readBracketedValue returns the untyped collection directly (the tuple-converter lookup after the tuple dispatch
    // could never match); untyped nested arrays stay fresh ArrayLists and tuple/wrapper targets are still converted.
    @Test
    public void testReadBracketedValue_untypedNestedArrays_pins() {
        final Map<String, Object> map = parser.deserialize("{\"a\": [1, [2, 3], {\"b\": [4, []]}], \"c\": [], \"d\": [[]]}", Type.of("Map<String, Object>"));
        assertEquals(List.of(1, List.of(2, 3), Map.of("b", List.of(4, List.of()))), map.get("a"));
        assertEquals(java.util.ArrayList.class, map.get("a").getClass());
        assertEquals(List.of(), map.get("c"));
        assertEquals(List.of(List.of()), map.get("d"));

        final Type<List<Object>> listType = Type.of("List<Object>");
        final List<Object> fromString = parser.deserialize("[[1, 2], [[3]], [], [null]]", listType);
        final List<Object> fromReader = parser.deserialize(new StringReader("[[1, 2], [[3]], [], [null]]"), null, listType);

        for (final List<Object> list : List.of(fromString, fromReader)) {
            assertEquals(4, list.size());
            assertEquals(List.of(1, 2), list.get(0));
            assertEquals(List.of(List.of(3)), list.get(1));
            assertEquals(List.of(), list.get(2));
            assertEquals(java.util.Collections.singletonList(null), list.get(3));
            assertEquals(java.util.ArrayList.class, list.get(0).getClass());
        }

        assertEquals(List.of(List.of(1, 2), 3), parser.deserialize("[[1, 2], 3]", Type.of("Object")));

        final List<com.landawn.abacus.util.Pair<Object, Object>> pairs = parser.deserialize("[[[1, 2], [3]]]", Type.of("List<Pair<Object, Object>>"));
        assertEquals(com.landawn.abacus.util.Pair.of(List.of(1, 2), List.of(3)), pairs.get(0));

        final List<com.landawn.abacus.util.Tuple.Tuple3<Long, List<Integer>, Map<String, Integer>>> tuples = parser.deserialize("[[1, [2], {\"k\": 3}]]",
                Type.of("List<Tuple3<Long, List<Integer>, Map<String, Integer>>>"));
        assertEquals(com.landawn.abacus.util.Tuple.of(1L, List.of(2), Map.of("k", 3)), tuples.get(0));

        final List<?> optionals = parser.deserialize("[[1, 2], null]", Type.of("List<Optional<List<Integer>>>"));
        assertEquals("[Optional[[1, 2]], Optional.empty]", String.valueOf(optionals));
        assertEquals(optionals.get(0).getClass(), optionals.get(1).getClass());
    }

    @Test
    public void testReadDataset_EmptyRowsArePositionIndependent() {
        // regression: a stale key from the previous row made empty {} rows throw position-dependently
        final com.landawn.abacus.util.Dataset ds1 = parser.deserialize("[{\"a\":1},{}]", com.landawn.abacus.util.Dataset.class);
        Assertions.assertEquals(2, ds1.size());

        final com.landawn.abacus.util.Dataset ds2 = parser.deserialize("[{\"a\":1},{},{\"a\":2}]", com.landawn.abacus.util.Dataset.class);
        Assertions.assertEquals(3, ds2.size());
        Assertions.assertEquals(java.util.Arrays.asList(1, null, 2), ds2.getColumn("a"));
    }

    // G02-01: maps with boxed-primitive keys read the same values (scalar, braced and bracketed entries, unquoted and
    // null keys, String and Reader sources) whether or not the per-entry key name is materialized.
    @Test
    public void testReadMap_boxedPrimitiveKeys_resultsPinned() {
        assertEquals(N.asMap(1, 10, 2, 20), parser.deserialize("{\"1\": 10, \"2\": 20}", Type.of("Map<Integer, Integer>")));
        assertEquals(N.asMap(1L, "a", 2L, "b"), parser.deserialize("{\"1\": \"a\", \"2\": \"b\"}", Type.of("Map<Long, String>")));
        assertEquals(N.asMap(1.5d, 1, -0.0d, 2), parser.deserialize("{\"1.5\": 1, \"-0.0\": 2}", Type.of("Map<Double, Integer>")));
        assertEquals(N.asMap(1.5f, 1), parser.deserialize("{\"1.5\": 1}", Type.of("Map<Float, Integer>")));
        assertEquals(N.asMap((short) 7, 1), parser.deserialize("{\"7\": 1}", Type.of("Map<Short, Integer>")));
        assertEquals(N.asMap((byte) 7, 1), parser.deserialize("{\"7\": 1}", Type.of("Map<Byte, Integer>")));
        assertEquals(N.asMap(true, 1, false, 2), parser.deserialize("{\"true\": 1, \"false\": 2}", Type.of("Map<Boolean, Integer>")));
        assertEquals(N.asMap('a', 1), parser.deserialize("{\"a\": 1}", Type.of("Map<Character, Integer>")));

        // Unquoted keys, nested values under boxed keys, a null key, and the Reader source.
        assertEquals(N.asMap(1, N.asList(1, 2), 2, N.asList(3)), parser.deserialize("{1: [1, 2], 2: [3]}", Type.of("Map<Integer, List<Integer>>")));
        assertEquals(N.asMap(1, N.asMap("a", 1)), parser.deserialize("{\"1\": {\"a\": 1}}", Type.of("Map<Integer, Map<String, Integer>>")));
        assertEquals(N.asMap(1, N.asMap(2, N.asList(3L))), parser.deserialize("{\"1\": {\"2\": [3]}}", Type.of("Map<Integer, Map<Integer, List<Long>>>")));
        final Map<Integer, Integer> withNullKey = new HashMap<>();
        withNullKey.put(null, 1);
        withNullKey.put(2, 2);
        assertEquals(withNullKey, parser.deserialize("{null: 1, \"2\": 2}", Type.of("Map<Integer, Integer>")));
        assertEquals(N.asMap(1, 10, 2, 20),
                parser.deserialize(new StringReader("{\"1\": 10, \"2\": 20}"), (JsonDeserConfig) null, Type.of("Map<Integer, Integer>")));
        assertEquals(new HashMap<>(), parser.deserialize("{}", Type.of("Map<Integer, Integer>")));

        // An Integer key that is not a number still fails the same way.
        Assertions.assertThrows(NumberFormatException.class, () -> parser.deserialize("{\"x\": 1}", Type.of("Map<Integer, Integer>")));
    }

    // G02-01: per-key value types and ignored names still see the key name of a boxed-primitive key.
    @Test
    public void testReadMap_boxedPrimitiveKeys_valueTypesAndIgnoredNamesStillApply() {
        final JsonDeserConfig valueTypes = JsonDeserConfig.create().setValueType("1", Type.of(Long.class)).setValueType("3", Type.of("List<Long>"));
        final Map<Integer, Object> typed = parser.deserialize("{\"1\": 5, \"2\": 6, \"3\": [7], \"4\": [8]}", valueTypes, Type.of("Map<Integer, Object>"));
        assertEquals(Long.valueOf(5), typed.get(1));
        assertEquals(Integer.valueOf(6), typed.get(2));
        assertEquals(N.asList(7L), typed.get(3));
        assertEquals(N.asList(8), typed.get(4));

        final JsonDeserConfig ignored = JsonDeserConfig.create().setIgnoredPropNames(Map.class, N.asSet("1"));
        assertEquals(N.asMap(2, 2), parser.deserialize("{\"1\": 1, \"2\": 2}", ignored, Type.of("Map<Integer, Integer>")));
        assertEquals(N.asMap(2, N.asMap("b", 2)),
                parser.deserialize("{\"1\": {\"a\": 1}, \"2\": {\"b\": 2}}", ignored, Type.of("Map<Integer, Map<String, Integer>>")));
        assertEquals(N.asMap(2, N.asList(2)), parser.deserialize("{\"1\": [1], \"2\": [2]}", ignored, Type.of("Map<Integer, List<Integer>>")));
        assertEquals(N.asMap(2L, 2), parser.deserialize("{\"1\": 1, \"2\": 2}", ignored, Type.of("Map<Long, Integer>")));
    }

    @Test
    public void testReadNumber_17DigitDoubleRoundTripAndNegativeZero() {
        // regression: the decimal fast path divided an inexact (double) long, mis-parsing ~15% of
        // 17-significant-digit doubles by 1 ulp; "-0.0" lost its sign; bare "-" parsed as 0
        final double d = 1913.4547307115454d;
        Assertions.assertEquals(d, (Double) parser.deserialize(parser.serialize(java.util.List.of(d)), java.util.List.class).get(0));

        final java.util.List<Object> nz = parser.deserialize("[-0.0]", java.util.List.class);
        Assertions.assertEquals(Double.doubleToLongBits(-0.0d), Double.doubleToLongBits(((Number) nz.get(0)).doubleValue()));
    }

    // G007-01: the arity error message is now built lazily; pin the exact message on every failing branch
    @Test
    public void testReadTupleValue_arityErrorMessages() {
        // A root-level Pair is read as a scalar; the tuple reader is used for nested tuples.
        final Type<List<com.landawn.abacus.util.Pair<String, Integer>>> type = Type.of("List<Pair<String, Integer>>");
        final String expected = "Invalid Pair<String, Integer> format: expected exactly 2 elements";

        for (final String json : new String[] { "[[\"a\", 1, 2]]", "[[\"a\"]]", "[[\"a\", 1, [3]]]", "[[\"a\", 1, {}]]", "[[\"a\", 1, \"b\"]]", "[[\"a\" 1]]",
                "[[,]]", "[[]]", "[[\"a\" \"b\"]]", "[[\"a\", 1], [1, 2, 3]]" }) {
            final ParsingException e = Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(json, null, type), json);
            assertEquals(expected, e.getMessage(), json);
        }

        final Type<List<com.landawn.abacus.util.Tuple.Tuple3<String, Integer, Long>>> listType = Type.of("List<Tuple3<String, Integer, Long>>");
        final ParsingException e = Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("[[\"a\", 1, 2], [\"b\", 2]]", null, listType));
        assertEquals("Invalid Tuple3<String, Integer, Long> format: expected exactly 3 elements", e.getMessage());
    }

    // G007-01: an enclosing element-type hint must still not leak into a nested tuple slot (slot config built on demand)
    @Test
    public void testReadTupleValue_elementHintDoesNotLeakIntoNestedSlot() {
        final com.landawn.abacus.util.Pair<List<Object>, String> result = parser.deserialize("[[1, 2], \"x\"]",
                JsonDeserConfig.create().setElementType(String.class), Type.of("Pair<List, String>"));

        assertEquals(2, result.left().size());
        assertFalse(result.left().get(0) instanceof String);
        assertEquals("x", result.right());

        final com.landawn.abacus.util.Triple<String, Integer, Boolean> triple = parser.deserialize("[\"a\", 1, true]",
                JsonDeserConfig.create().setElementType(String.class), Type.of("Triple<String, Integer, Boolean>"));
        assertEquals("a", triple.left());
        assertEquals(Integer.valueOf(1), triple.middle());
        assertEquals(Boolean.TRUE, triple.right());
    }

    // G03-01: readTupleValue reads the Indexed/Timed metadata slot's token text once; every outcome of that slot (unquoted,
    // quoted, null, suffixed, extreme, blank-quoted, non-integer, overflow) and the value-slot shapes are pinned on the String
    // and Reader paths.
    @Test
    public void testReadTupleValue_metadataSlotReadOnce_pins() {
        final Type<List<com.landawn.abacus.util.Indexed<Integer>>> indexedType = Type.of("List<Indexed<Integer>>");
        final String indexedJson = "[[0, 1], [5, null], [null, 7], [\"12\", 3], ['13', 4], [9223372036854775807, 5], [12L, 8]]";
        final List<com.landawn.abacus.util.Indexed<Integer>> expectedIndexed = List.of(com.landawn.abacus.util.Indexed.of(1, 0),
                com.landawn.abacus.util.Indexed.of((Integer) null, 5), com.landawn.abacus.util.Indexed.of(7, 0), com.landawn.abacus.util.Indexed.of(3, 12),
                com.landawn.abacus.util.Indexed.of(4, 13), com.landawn.abacus.util.Indexed.of(5, Long.MAX_VALUE), com.landawn.abacus.util.Indexed.of(8, 12));

        assertEquals(expectedIndexed, parser.deserialize(indexedJson, indexedType));
        assertEquals(expectedIndexed, parser.deserialize(new StringReader(indexedJson), null, indexedType));

        final Type<List<com.landawn.abacus.util.Timed<String>>> timedType = Type.of("List<Timed<String>>");
        final String timedJson = "[[1700000000000, \"a\"], [\"7\", null], [null, \"b\"]]";
        final List<com.landawn.abacus.util.Timed<String>> expectedTimed = List.of(com.landawn.abacus.util.Timed.of("a", 1700000000000L),
                com.landawn.abacus.util.Timed.of((String) null, 7), com.landawn.abacus.util.Timed.of("b", 0));

        assertEquals(expectedTimed, parser.deserialize(timedJson, timedType));
        assertEquals(expectedTimed, parser.deserialize(new StringReader(timedJson), null, timedType));

        // structured value slots after the metadata slot
        final List<com.landawn.abacus.util.Indexed<List<Integer>>> lists = parser.deserialize("[[2, [1, 2]], [3, []], [4, null]]",
                Type.of("List<Indexed<List<Integer>>>"));
        assertEquals(List.of(com.landawn.abacus.util.Indexed.of(List.of(1, 2), 2), com.landawn.abacus.util.Indexed.of(List.of(), 3),
                com.landawn.abacus.util.Indexed.of((List<Integer>) null, 4)), lists);

        final List<com.landawn.abacus.util.Indexed<Map<String, Integer>>> maps = parser.deserialize("[[4, {\"a\": 1}], [5, {}]]",
                Type.of("List<Indexed<Map<String, Integer>>>"));
        assertEquals(List.of(com.landawn.abacus.util.Indexed.of(Map.of("a", 1), 4), com.landawn.abacus.util.Indexed.of(Map.of(), 5)), maps);

        // a non-integer, blank or overflowing metadata slot still fails with the same exception and message on both paths
        final Type<List<com.landawn.abacus.util.Indexed<String>>> indexedStringType = Type.of("List<Indexed<String>>");

        for (final String json : new String[] { "[[1.5, \"a\"]]", "[[\"x1\", \"a\"]]", "[[\" \", \"a\"]]", "[['', \"a\"]]" }) {
            final NumberFormatException fromString = Assertions.assertThrows(NumberFormatException.class, () -> parser.deserialize(json, indexedStringType),
                    json);
            final NumberFormatException fromReader = Assertions.assertThrows(NumberFormatException.class,
                    () -> parser.deserialize(new StringReader(json), null, indexedStringType), json);
            assertEquals(fromString.getMessage(), fromReader.getMessage(), json);
        }

        assertEquals("1.5 is not a valid Long.",
                Assertions.assertThrows(NumberFormatException.class, () -> parser.deserialize("[[1.5, \"a\"]]", indexedStringType)).getMessage());
        assertEquals("Index of com.landawn.abacus.util.Indexed<String> must be an integer, but was: \" \"",
                Assertions.assertThrows(NumberFormatException.class, () -> parser.deserialize("[[\" \", \"a\"]]", indexedStringType)).getMessage());
        assertEquals("Timestamp of com.landawn.abacus.util.Timed<String> must be an integer, but was: \"\\t\"",
                Assertions.assertThrows(NumberFormatException.class, () -> parser.deserialize("[[\"\\t\", \"a\"]]", timedType)).getMessage());
        Assertions.assertThrows(ArithmeticException.class, () -> parser.deserialize("[[9223372036854775808, \"a\"]]", indexedStringType));
    }

    // G007-01: the tuple slot config is now created only for nested slots; nested slots must still read with their declared types
    @Test
    public void testReadTupleValue_nestedSlotsKeepDeclaredTypes() {
        final Type<List<com.landawn.abacus.util.Pair<List<Integer>, Map<String, Long>>>> type = Type.of("List<Pair<List<Integer>, Map<String, Long>>>");
        final List<com.landawn.abacus.util.Pair<List<Integer>, Map<String, Long>>> result = parser
                .deserialize("[[[1, 2], {\"a\": 3}], [[], {}], [null, null], [[7], {\"b\": null}]]", null, type);

        assertEquals(4, result.size());
        assertEquals(Arrays.asList(1, 2), result.get(0).left());
        assertEquals(Integer.class, result.get(0).left().get(0).getClass());
        assertEquals(Long.valueOf(3), result.get(0).right().get("a"));
        assertEquals(Long.class, result.get(0).right().get("a").getClass());
        assertTrue(result.get(1).left().isEmpty());
        assertTrue(result.get(1).right().isEmpty());
        assertNull(result.get(2).left());
        assertNull(result.get(2).right());
        assertEquals(Arrays.asList(7), result.get(3).left());
        assertTrue(result.get(3).right().containsKey("b"));
        assertNull(result.get(3).right().get("b"));
    }

    @Test
    public void testRawWrappersKeepCurrentPath() {
        final RawWrapperBean bean = new RawWrapperBean();
        final JsonSerConfig config = JsonSerConfig.create().setCircularReferenceSupported(true);
        bean.raw = Holder.of(java.util.Optional.of(List.of(bean)));
        assertEquals("{\"raw\": [null]}", parser.serialize(bean, config));
        assertThrows(ParsingException.class, () -> parser.serialize(bean));

        bean.raw = com.landawn.abacus.util.u.Nullable.of(Pair.of("k", bean));
        assertEquals("{\"raw\": [\"k\", null]}", parser.serialize(bean, config));

        bean.raw = new java.util.AbstractMap.SimpleImmutableEntry<>("key", List.of(bean));
        final StringWriter out = new StringWriter();
        parser.serialize(bean, config, out);
        assertEquals("{\"raw\": {\"key\": [null]}}", out.toString());

        final Holder<Object> holder = Holder.of(null);
        holder.setValue(holder);
        bean.raw = holder;
        assertEquals("{\"raw\": null}", parser.serialize(bean, config));
        holder.setValue(List.of(bean));
        assertEquals("{\"raw\": [null]}", parser.serialize(bean, config));
    }

    @Test
    public void testRawValueAccessorAndMapViewsKeepCurrentPath() {
        final RawWrapperBean bean = new RawWrapperBean();
        final JsonSerConfig config = JsonSerConfig.create().setCircularReferenceSupported(true);
        bean.raw = RawValues.of(List.of(bean));
        assertEquals("{\"raw\": [null]}", parser.serialize(bean, config));

        bean.raw = com.landawn.abacus.util.ListMultimap.of("k", bean);
        assertEquals("{\"raw\": {\"k\": [null]}}", parser.serialize(bean, config));
        final com.google.common.collect.Multimap<String, Object> guava = com.google.common.collect.ArrayListMultimap.create();
        guava.put("k", bean);
        bean.raw = Holder.of(guava);
        assertEquals("{\"raw\": {\"k\": [null]}}", parser.serialize(bean, config));

        // A multiset uses the same structured key representation as its map of counts.
        bean.raw = Map.of(bean, 2);
        final String counts = parser.serialize(bean, config);
        bean.raw = com.landawn.abacus.util.Multiset.of(bean, bean);
        assertEquals(counts, parser.serialize(bean, config));
        bean.raw = com.google.common.collect.LinkedHashMultiset.create(List.of(bean, bean));
        assertEquals(counts, parser.serialize(bean, config));
    }

    @Test
    public void testQuotedMapViewsShareThePathWithoutLosingTheirTextForm() {
        final JsonSerConfig config = JsonSerConfig.create().setCircularReferenceSupported(true);
        final List<Object> parent = new ArrayList<>();
        final com.landawn.abacus.util.ListMultimap<String, Object> values = N.newLinkedListMultimap();
        values.put("owner", parent);
        parent.add(values);
        parent.add(values);
        assertThrows(ParsingException.class, () -> parser.serialize(parent));
        assertEquals("[\"{\\\"owner\\\": [null]}\", \"{\\\"owner\\\": [null]}\"]", parser.serialize(parent, config));

        values.clear();
        values.put("self", values);
        assertEquals("[\"{\\\"self\\\": [null]}\", \"{\\\"self\\\": [null]}\"]", parser.serialize(parent, config));

        values.clear();
        values.put("name", "v");
        assertEquals(parser.serialize(parent), parser.serialize(parent, config));
    }

    @Test
    public void testRawWrappersKeepStringFormAndSiblings() {
        final RawWrapperBean bean = new RawWrapperBean();
        final JsonSerConfig config = JsonSerConfig.create().setCircularReferenceSupported(true).setWriteLongAsString(true);
        final List<Long> child = List.of(17L);
        bean.raw = Holder.of(List.of(child, child));
        assertEquals("{\"raw\": [[17], [17]]}", parser.serialize(bean, config));
        bean.raw = Holder.of("{\"unquoted\":true}");
        assertEquals("{\"raw\": {\"unquoted\":true}}", parser.serialize(bean, config));
        bean.raw = com.landawn.abacus.util.u.Nullable.of(null);
        assertEquals("{\"raw\": null}", parser.serialize(bean, config));

        com.landawn.abacus.type.TypeFactory.registerType(RawCustomValue.class, value -> {
            if (value.failure != null) {
                throw value.failure;
            }
            return "{\"custom\":" + ++value.hits + "}";
        }, value -> new RawCustomValue());
        final RawCustomValue custom = new RawCustomValue();
        bean.raw = custom;
        assertEquals("{\"raw\": {\"custom\":1}}", parser.serialize(bean, config));
        bean.raw = Holder.of(custom);
        custom.failure = new IllegalStateException("raw handler failed");
        Assertions.assertSame(custom.failure, assertThrows(IllegalStateException.class, () -> parser.serialize(bean, config)));
        custom.failure = null;
        assertEquals("{\"raw\": {\"custom\":2}}", parser.serialize(bean, config));
        assertEquals(2, custom.hits);
    }

    @Test
    public void reviewFixes20260906_P1_01_rawValuePropertySharesCircularReferenceTracking() {
        final ReviewFixes20260906_RawBean rb = new ReviewFixes20260906_RawBean();
        rb.getMeta().put("self", rb);
        rb.getMeta().put("q", "v\"q \u2028");

        // support on: the raw Map is written through the shared path and sees the bean already on the path
        assertEquals("{\"name\": \"n\", \"meta\": {\"self\": null, \"q\": \"v\\\"q \\u2028\"}}",
                parser.serialize(rb, JsonSerConfig.create().setCircularReferenceSupported(true)));

        // support off (default): the documented ParsingException, no StackOverflowError
        final ParsingException ex = Assertions.assertThrows(ParsingException.class, () -> parser.serialize(rb));
        assertTrue(ex.getMessage().contains("circular"), ex.getMessage());

        // raw scalars keep the unquoted stringOf text; raw String verbatim (escapes untouched)
        final ReviewFixes20260906_RawScalars rs = new ReviewFixes20260906_RawScalars();
        assertEquals("{\"json\": {\"k\":\"v\\\"q\\n\"}, \"i\": 42, \"d\": 1970-01-01T00:00:00Z, \"nums\": [1, 2]}", parser.serialize(rs));

        // raw List under bracketRootValue=false used to be written as `"nums": 1, 2` (invalid JSON)
        assertEquals("\"json\": {\"k\":\"v\\\"q\\n\"}, \"i\": 42, \"d\": 1970-01-01T00:00:00Z, \"nums\": [1, 2]",
                parser.serialize(rs, JsonSerConfig.create().setBracketRootValue(false)));

        // raw Map with characters that need escaping, and the round trip
        final ReviewFixes20260906_RawBean rb2 = new ReviewFixes20260906_RawBean();
        rb2.getMeta().put("k", "v\"q\\");
        rb2.getMeta().put("n", N.asList(1, 2));
        final String json = parser.serialize(rb2);
        assertEquals("{\"name\": \"n\", \"meta\": {\"k\": \"v\\\"q\\\\\", \"n\": [1, 2]}}", json);
        final ReviewFixes20260906_RawBean back = parser.deserialize(json, ReviewFixes20260906_RawBean.class);
        assertEquals("v\"q\\", back.getMeta().get("k"));
        assertEquals(N.asList(1, 2), back.getMeta().get("n"));

        // an empty raw map / a null raw value are unchanged
        rb2.getMeta().clear();
        assertEquals("{\"name\": \"n\", \"meta\": {}}", parser.serialize(rb2));
        rb2.setMeta(null);
        assertEquals("{\"name\": \"n\"}", parser.serialize(rb2));
    }

    @Test
    public void reviewFixes20260906_P1_03_writeNullFlagsApplyToBeanProperties() {
        final ReviewFixes20260906_NullBean bean = new ReviewFixes20260906_NullBean();
        final JsonSerConfig all = JsonSerConfig.create()
                .setExclusion(Exclusion.NONE)
                .setWriteNullStringAsEmpty(true)
                .setWriteNullNumberAsZero(true)
                .setWriteNullBooleanAsFalse(true);

        assertEquals("{\"num\": 0, \"lng\": 0, \"dbl\": 0.0, \"bd\": 0, \"str\": \"\", \"flag\": false, \"date\": null, \"list\": null, \"chars\": null}",
                parser.serialize(bean, all));

        assertEquals(
                "{\"num\": null, \"lng\": null, \"dbl\": null, \"bd\": null, \"str\": \"\", \"flag\": null, \"date\": null, \"list\": null, \"chars\": null}",
                parser.serialize(bean, JsonSerConfig.create().setExclusion(Exclusion.NONE).setWriteNullStringAsEmpty(true)));
        assertEquals("{\"num\": 0, \"lng\": 0, \"dbl\": 0.0, \"bd\": 0, \"str\": null, \"flag\": null, \"date\": null, \"list\": null, \"chars\": null}",
                parser.serialize(bean, JsonSerConfig.create().setExclusion(Exclusion.NONE).setWriteNullNumberAsZero(true)));
        assertEquals(
                "{\"num\": null, \"lng\": null, \"dbl\": null, \"bd\": null, \"str\": null, \"flag\": false, \"date\": null, \"list\": null, \"chars\": null}",
                parser.serialize(bean, JsonSerConfig.create().setExclusion(Exclusion.NONE).setWriteNullBooleanAsFalse(true)));

        // writeNullToEmpty keeps precedence for the types that have an empty form; the others still take the flags
        assertEquals("{\"num\": 0, \"lng\": 0, \"dbl\": 0.0, \"bd\": 0, \"str\": \"\", \"flag\": false, \"date\": null, \"list\": [], \"chars\": []}",
                parser.serialize(bean, all.copy().setWriteNullToEmpty(true)));
        assertEquals("{\"num\": null, \"lng\": null, \"dbl\": null, \"bd\": null, \"str\": \"\", \"flag\": null, \"date\": null, \"list\": [], \"chars\": []}",
                parser.serialize(bean, JsonSerConfig.create().setExclusion(Exclusion.NONE).setWriteNullToEmpty(true)));

        // default Exclusion.NULL: null properties are omitted regardless of the flags
        assertEquals("{}", parser.serialize(bean, JsonSerConfig.create().setWriteNullNumberAsZero(true).setWriteNullStringAsEmpty(true)));

        // unquoted names + pretty format
        final String pretty = parser.serialize(bean, all.copy().setQuotePropName(false).setPrettyFormat(true));
        assertTrue(pretty.contains("\n    num: 0,\n"), pretty);
        assertTrue(pretty.contains("\n    str: \"\",\n"), pretty);
        assertTrue(pretty.contains("\n    flag: false,\n"), pretty);

        // a non-null value is untouched by the flags
        bean.setNum(5);
        bean.setStr("s");
        bean.setFlag(true);
        assertTrue(parser.serialize(bean, all).startsWith("{\"num\": 5, \"lng\": 0, \"dbl\": 0.0, \"bd\": 0, \"str\": \"s\", \"flag\": true,"));

        // untyped Map values stay null (value type unknown) -- see testSerializeWithNullHandling
        assertEquals("{\"k\": null}", parser.serialize(N.asMap("k", null), all));
    }

    @Test
    public void reviewFixes20260906_P1_04_failOnEmptyBeanFalseCoversAllIgnoredBean() {
        final ReviewFixes20260906_AllIgnored bean = new ReviewFixes20260906_AllIgnored();

        final ParsingException ex = Assertions.assertThrows(ParsingException.class, () -> parser.serialize(bean));
        assertTrue(ex.getMessage().startsWith("No serializable property is found in class"), ex.getMessage());
        Assertions.assertThrows(ParsingException.class, () -> parser.serialize(bean, JsonSerConfig.create().setFailOnEmptyBean(true)));

        final JsonSerConfig lenient = JsonSerConfig.create().setFailOnEmptyBean(false);
        assertEquals("{}", parser.serialize(bean, lenient));
        assertEquals("[{}]", parser.serialize(N.asList(bean), lenient));
        assertEquals("{\"a\": {}}", parser.serialize(N.asMap("a", bean), lenient));
        assertEquals("{}", parser.serialize(bean, lenient.copy().setPrettyFormat(true)));
        assertEquals("{\"ReviewFixes20260906_AllIgnored\": {}}", parser.serialize(bean, lenient.copy().setWrapRootValue(true)));

        // pins: an all-transient bean already printed {} under the DEFAULT config and must keep doing so
        assertEquals("{}", parser.serialize(new ReviewFixes20260906_AllTransient()));
        assertEquals("{\"x\": \"1\"}", parser.serialize(new ReviewFixes20260906_AllTransient(), JsonSerConfig.create().setSkipTransientField(false)));

        assertEquals("1", parser.deserialize("{}", ReviewFixes20260906_AllIgnored.class).getX());
    }

    @Test
    public void reviewFixes20260906_P1_05_mapKeysHonourSerializationConfig() {
        final Map<Long, Long> longs = N.asMap(123L, 456L);
        assertEquals("{\"123\": \"456\"}", parser.serialize(longs, JsonSerConfig.create().setWriteLongAsString(true)));
        assertEquals("{\"123\": \"456\"}", parser.serialize(longs, JsonSerConfig.create().setWriteLongAsString(true).setQuoteMapKey(false)));
        assertEquals("{123: 456}", parser.serialize(longs, JsonSerConfig.create().setQuoteMapKey(false)));
        assertEquals("{\"123\": 456}", parser.serialize(longs));
        assertEquals(N.asMap(123L, 456L), parser.deserialize(parser.serialize(longs, JsonSerConfig.create().setWriteLongAsString(true)),
                JsonDeserConfig.create().setMapKeyType(Long.class).setMapValueType(Long.class), Map.class));

        final Map<java.util.Date, java.util.Date> dates = N.asMap(new java.util.Date(0), new java.util.Date(0));
        // The DEFAULT DateTimeFormat.LONG is NOT applied to keys: bare epoch millis cannot be read back in a key
        // position ("Ambiguous numeric date/time text") and would collide distinct temporal keys of one instant
        // into a single duplicate JSON name. Keys keep the type's own text; only an explicit format is applied.
        assertEquals("{\"1970-01-01T00:00:00Z\": 0}", parser.serialize(dates));
        assertEquals("{\"1970-01-01T00:00:00Z\": 0}",
                parser.serialize(dates, JsonSerConfig.create().setDateTimeFormat(com.landawn.abacus.util.DateTimeFormat.LONG)));
        final String iso = parser.serialize(dates, JsonSerConfig.create().setDateTimeFormat(com.landawn.abacus.util.DateTimeFormat.ISO_8601_DATE_TIME));
        assertEquals("{\"1970-01-01T00:00:00Z\": \"1970-01-01T00:00:00Z\"}", iso);
        assertEquals("{\"1970-01-01T00:00:00.000Z\": \"1970-01-01T00:00:00.000Z\"}",
                parser.serialize(dates, JsonSerConfig.create().setDateTimeFormat(com.landawn.abacus.util.DateTimeFormat.ISO_8601_TIMESTAMP)));
        final Map<java.util.Date, java.util.Date> back = parser.deserialize(iso,
                JsonDeserConfig.create().setMapKeyType(java.util.Date.class).setMapValueType(java.util.Date.class), Map.class);
        assertEquals(new java.util.Date(0), back.keySet().iterator().next());

        // regression pin (R1): the default-config key round trip must keep working for every temporal key type.
        // Applying DateTimeFormat.LONG here turned each of these into the key "0", which cannot be parsed back.
        for (final Object key : new Object[] { new java.util.Date(0), new java.sql.Timestamp(0), java.time.Instant.ofEpochMilli(0),
                java.time.LocalDate.of(2020, 1, 2), com.landawn.abacus.util.Dates.createCalendar(0L) }) {
            final String json = parser.serialize(N.asMap(key, 1));
            assertFalse(json.startsWith("{\"0\":"), key.getClass() + " -> " + json);
            final Map<Object, Integer> restored = parser.deserialize(json,
                    JsonDeserConfig.create().setMapKeyType(key.getClass()).setMapValueType(Integer.class), Map.class);
            assertEquals(1, restored.size(), key.getClass().getName());
            assertEquals(key.getClass(), restored.keySet().iterator().next().getClass(), key.getClass().getName());
        }

        final Map<java.math.BigDecimal, java.math.BigDecimal> decimals = N.asMap(new java.math.BigDecimal("1E+3"), new java.math.BigDecimal("1E+3"));
        assertEquals("{1000: 1000}", parser.serialize(decimals, JsonSerConfig.create().setWriteBigDecimalAsPlain(true).setQuoteMapKey(false)));
        assertEquals("{\"1000\": 1000}", parser.serialize(decimals, JsonSerConfig.create().setWriteBigDecimalAsPlain(true)));
        assertEquals("{\"1E+3\": 1E+3}", parser.serialize(decimals));

        // unaffected key types keep the old rendering
        assertEquals("{\"a\": 1, \"2\": 2, \"true\": 3}",
                parser.serialize(reviewFixes20260906_lhm("a", 1, 2, 2, true, 3), JsonSerConfig.create().setWriteLongAsString(true)));
        assertEquals("{\"a\": 1, 2: 2, true: 3}",
                parser.serialize(reviewFixes20260906_lhm("a", 1, 2, 2, true, 3), JsonSerConfig.create().setQuoteMapKey(false)));
    }

    @Test
    public void reviewFixes20260906_P1_07_unpairedSurrogatesEscapedOnEveryPath() throws IOException {
        final String[][] cases = { { "\uD800x", "[\"\\ud800x\"]" }, { "x\uDC00", "[\"x\\udc00\"]" }, { "a\uD83D", "[\"a\\ud83d\"]" },
                { "\uDE00b", "[\"\\ude00b\"]" }, { "\uD83D\uDE00", "[\"\uD83D\uDE00\"]" }, { "\uDE00\uD83D", "[\"\\ude00\\ud83d\"]" },
                { "\uD800", "[\"\\ud800\"]" }, { "", "[\"\"]" } };

        for (final String[] c : cases) {
            final List<String> value = N.asList(c[0]);
            final String viaString = parser.serialize(value);
            final StringWriter sw = new StringWriter();
            parser.serialize(value, sw);
            final ByteArrayOutputStream bos = new ByteArrayOutputStream();
            parser.serialize(value, bos);
            final String viaStream = new String(bos.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);

            assertEquals(c[1], viaString, c[0]);
            assertEquals(c[1], sw.toString(), c[0]);
            assertEquals(c[1], viaStream, c[0]);
            assertEquals(c[0], parser.deserialize(viaString, List.class).get(0), c[0]);
        }

        assertEquals("[\"\\ud800\"]", parser.serialize(N.asList('\uD800')));
        assertEquals("{\"\\ud800\": 1}", parser.serialize(N.asMap("\uD800", 1)));
        assertEquals("{\"s\": \"a\\udc00\"}", parser.serialize(N.asMap("s", "a\uDC00")));
    }

    @Test
    public void reviewFixes20260906_P1_08_prettyFormatOfMapWithAllEntriesIgnored() {
        final JsonSerConfig config = JsonSerConfig.create().setPrettyFormat(true).setIgnoredPropNames(Map.class, N.asSet("a"));
        assertEquals("{}", parser.serialize(N.asMap("a", 1), config));
        assertEquals("{\n    \"b\": 2\n}", parser.serialize(reviewFixes20260906_lhm("a", 1, "b", 2), config));
        assertEquals("{}", parser.serialize(new HashMap<>(), config));
    }

    @Test
    public void reviewFixes20260906_P1_09_rawValuePropertyPrettyIndentation() {
        final ReviewFixes20260906_RawBean rb = new ReviewFixes20260906_RawBean();
        rb.getMeta().put("k", "v\"q");
        rb.getMeta().put("n", N.asList(1, 2));

        final String expected = "{\n  \"name\": \"n\",\n  \"meta\": {\n    \"k\": \"v\\\"q\",\n    \"n\": [\n      1,\n      2\n    ]\n  }\n}";
        assertEquals(expected, parser.serialize(rb, JsonSerConfig.create().setPrettyFormat(true).setIndentation("  ")));

        final String expectedWrapped = "{\n  \"ReviewFixes20260906_RawBean\": {\n    \"name\": \"n\",\n    \"meta\": {\n      \"k\": \"v\\\"q\",\n      \"n\": [\n        1,\n        2\n      ]\n    }\n  }\n}";
        assertEquals(expectedWrapped, parser.serialize(rb, JsonSerConfig.create().setPrettyFormat(true).setIndentation("  ").setWrapRootValue(true)));
    }

    // P7-01 negatives: real content after the root is still rejected through a Reader.
    @Test
    public void reviewFixes20260906_P7_01_contentAfterRootStillRejectedThroughReader() {
        for (final String bad : new String[] { "[1] x", "[1]\n[2]", "{\"a\":1}abc", "{\"a\":1}\n{\"b\":2}", "[1] 2" }) {
            Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(reviewFixes20260906_P7_reader(bad), List.class), bad);
            Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(reviewFixes20260906_P7_reader(bad), Object.class), bad);
        }

        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(reviewFixes20260906_P7_reader("{\"a\":1} trailing"), Map.class));
        Assertions.assertThrows(ParsingException.class, () -> parser.stream(reviewFixes20260906_P7_reader("[{}] x"), true, Type.of(Map.class)).toList());
    }

    // P7-01: the pooled 16 KB buffer boundary - documents of length 16382..16386 plus a tail, through a Reader.
    @Test
    public void reviewFixes20260906_P7_01_pooledBufferBoundaryWithTrailingNewline() {
        for (final int docLength : new int[] { 8190, 8192, 8194, 16382, 16383, 16384, 16385, 16386, 32768 }) {
            // "[" + "1," x k + "1" x m + "]" with 1 + 2k + m + 1 == docLength (m is 2 or 3)
            final int k = (docLength - 2) / 2 - 1;
            final int m = docLength - 2 - 2 * k;
            final String doc = "[" + "1,".repeat(k) + "1".repeat(m) + "]";
            assertEquals(docLength, doc.length());
            final Integer last = Integer.valueOf("1".repeat(m));
            assertEquals(k + 1, parser.deserialize(doc, List.class).size());

            for (final String tail : new String[] { "\n", "\r\n", " " }) {
                final List<?> list = parser.deserialize(reviewFixes20260906_P7_reader(doc + tail), List.class);
                assertEquals(k + 1, list.size(), "docLength=" + docLength + " tail=" + (int) tail.charAt(0));
                assertEquals(last, list.get(list.size() - 1));
                assertEquals(k + 1, parser.stream(reviewFixes20260906_P7_reader("[" + doc + "]" + tail), true, Type.of(List.class)).first().get().size());
            }
        }
    }

    // P7-01: a whitespace-only Reader/InputStream yields the empty value, like the String overload (it used to
    // fabricate a single " " element from the phantom text).
    @Test
    public void reviewFixes20260906_P7_01_whitespaceOnlyReaderYieldsEmptyValue() {
        for (final String ws : new String[] { " ", "   ", "\n\n\t ", "\r\n" }) {
            assertEquals(List.of(), parser.deserialize(ws, List.class));
            assertEquals(List.of(), parser.deserialize(reviewFixes20260906_P7_reader(ws), List.class));
            assertEquals(List.of(), parser.deserialize(reviewFixes20260906_P7_inputStream(ws), List.class));
            assertArrayEquals(new Object[0], parser.deserialize(reviewFixes20260906_P7_reader(ws), Object[].class));
            assertEquals(Map.of(), parser.deserialize(reviewFixes20260906_P7_reader(ws), Map.class));
        }
    }

    // P7-02/P7-03: a near-miss literal used to swallow the structural char after it ("[tru,1]" -> ONE element
    // "tru,1"; "[t]" through a Reader -> ParsingException). Both overloads now agree with "[abc,1]".
    @Test
    public void reviewFixes20260906_P7_02_nearMissLiteralDoesNotFuseWithNeighbour() {
        for (final String json : new String[] { "[tru,1]", "[nul,1]", "[fals,1]", "[t,1]", "[f,1]", "[n,1]" }) {
            final String prefix = json.substring(1, json.indexOf(','));

            final List<?> fromString = parser.deserialize(json, List.class);
            assertEquals(2, fromString.size(), json);
            assertEquals(Arrays.asList(prefix, 1), fromString, json);
            assertEquals(Arrays.asList(prefix, 1), parser.deserialize(reviewFixes20260906_P7_reader(json), List.class), json);
            assertArrayEquals(new String[] { prefix, "1" }, parser.parse(json, String[].class), json);
        }

        assertEquals(Map.of("a", "tru", "b", 1), parser.deserialize("{\"a\":tru,\"b\":1}", Map.class));
        assertEquals(Map.of("a", "tru", "b", 1), parser.deserialize(reviewFixes20260906_P7_reader("{\"a\":tru,\"b\":1}"), Map.class));
        assertEquals(Map.of("a", "t", "b", 1), parser.deserialize("{\"a\":t,\"b\":1}", Map.class));
        assertEquals(Map.of("a", "t"), parser.deserialize(reviewFixes20260906_P7_reader("{\"a\":t}"), Map.class));

        for (final String json : new String[] { "[t]", "[n]", "[f]", "[tr]", "[fal]", "[tru]", "[nul]" }) {
            final String expected = json.substring(1, json.length() - 1);
            assertEquals(List.of(expected), parser.deserialize(json, List.class), json);
            assertEquals(List.of(expected), parser.deserialize(reviewFixes20260906_P7_reader(json), List.class), json);
        }

        // CSV-row dialect: a one-letter t/f/n field followed by a longer field
        assertArrayEquals(new String[] { "t", "12", "3" }, parser.parse("[t,12,3]", String[].class));
        assertArrayEquals(new String[] { "t", "f", "n" }, parser.parse("[t,f,n]", String[].class));
        assertEquals(Arrays.asList("a", "t", "b"), parser.deserialize(reviewFixes20260906_P7_reader("[a,t,b]"), List.class));

        // real literals and literal-prefixed words are unchanged; whitespace inside a literal is still rejected
        assertEquals(Arrays.asList(true, false, null), parser.deserialize("[true,false,null]", List.class));
        assertEquals(Arrays.asList(true, false, null), parser.deserialize(reviewFixes20260906_P7_reader("[true,false,null]"), List.class));
        assertEquals(Arrays.asList("truex", "falsehood", "nullx"), parser.deserialize("[truex,falsehood,nullx]", List.class));
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("[fal se]", List.class));
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(reviewFixes20260906_P7_reader("[t rue]"), List.class));
    }

    // P7-04: an unquoted number read into a String target keeps its spelling ("1.50" used to become "1.5",
    // "007" -> "7", "+5" -> "5", "123L" -> "123" - only when the 18-digit fast path had accepted the token).
    @Test
    public void reviewFixes20260906_P7_04_unquotedNumberIntoStringKeepsSpelling() {
        final String json = "[1.50, 007, +5, 123L, 1.5f, 42, -0, 1e5, 00, 12345678901234567890]";
        final List<String> expected = Arrays.asList("1.50", "007", "+5", "123L", "1.5f", "42", "-0", "1e5", "00", "12345678901234567890");

        assertEquals(expected, parser.deserialize(json, Type.of("List<String>")));
        assertEquals(expected, parser.deserialize(reviewFixes20260906_P7_reader(json), Type.of("List<String>")));
        assertEquals(expected, parser.deserialize(json, new TypeReference<List<String>>() {
        }.type()));
        assertArrayEquals(expected.toArray(new String[0]), parser.deserialize(json, String[].class));
        assertArrayEquals(expected.toArray(new String[0]), parser.parse(json, String[].class));

        final Person person = parser.deserialize("{\"name\":1.50,\"age\":007}", Person.class);
        assertEquals("1.50", person.getName());
        assertEquals(7, person.getAge());
        assertEquals(Map.of("a", "+5", "b", "007"), parser.deserialize("{\"a\":+5,\"b\":007}", Type.of("Map<String, String>")));

        // Object / numeric targets are unchanged
        assertEquals(Map.of("a", 1.5, "b", 7), parser.deserialize("{\"a\":1.50,\"b\":007}", Map.class));
        assertEquals(Arrays.asList(1.5, 7, 5, 123L), parser.deserialize("[1.50, 007, +5, 123L]", List.class));
        assertEquals(List.of(7), parser.deserialize("[007]", Type.of("List<Integer>")));
        // G08-1: an unquoted decimal token converts to an integral target by truncating toward zero
        assertEquals(List.of(1), parser.deserialize("[1.50]", Type.of("List<Integer>")));
        assertEquals(List.of("1.50"), parser.deserialize("[\"1.50\"]", Type.of("List<String>")));
    }

    @Test
    public void reviewFixes20260906_P7_05_leadingTextBeforeRootIsRejected() {
        for (final String src : new String[] { "abc[1]", "123[1]", "true[1]", "-[1]", "abc[{\"a\":1}]" }) {
            final ParsingException ex = Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(src, List.class), src);
            assertTrue(ex.getMessage().startsWith("Unexpected content before the root JSON value: "), ex.getMessage());
            Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(src, Object.class), src);
            Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(src, Object[].class), src);
            Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(new StringReader(src), List.class), src);
            Assertions.assertThrows(ParsingException.class,
                    () -> parser.deserialize(new ByteArrayInputStream(src.getBytes(java.nio.charset.StandardCharsets.UTF_8)), List.class), src);
        }

        for (final String src : new String[] { "xyz{\"a\":1}", "123{\"a\":1}", "null{\"a\":1}" }) {
            Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(src, Map.class), src);
            Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(src, Object.class), src);
            Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(new StringReader(src), Map.class), src);
        }

        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("abc{\"id\":\"v\"}", ReviewFixes20260906_Node.class));
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("abc{\"Person\":{\"a\":1}}", MapEntity.class));
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("abc[{\"a\":1}]", Dataset.class));
        Assertions.assertThrows(ParsingException.class, () -> parser.stream("abc[{\"a\":1}]", Type.of(Map.class)).toList());
        Assertions.assertThrows(ParsingException.class, () -> parser.stream(new StringReader("abc[{\"a\":1}]"), true, Type.of(Map.class)).toList());

        // exactly one leading BOM is tolerated on every overload
        assertEquals(N.asMap("a", 1), parser.deserialize("\uFEFF{\"a\":1}", Map.class));
        assertEquals(N.asList(1), parser.deserialize("\uFEFF[1]", List.class));
        assertEquals("v", parser.deserialize("\uFEFF{\"id\":\"v\"}", ReviewFixes20260906_Node.class).getId());
        assertEquals(N.asList(1), parser.deserialize(new StringReader("\uFEFF[1]"), List.class));
        assertEquals(N.asList(1), parser.deserialize(new ByteArrayInputStream("\uFEFF[1]".getBytes(java.nio.charset.StandardCharsets.UTF_8)), List.class));
        assertEquals(N.asList(N.asMap("a", 1)), parser.stream("\uFEFF[{\"a\":1}]", Type.of(Map.class)).toList());
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("\uFEFF\uFEFF[1]", List.class));

        // leading whitespace, the CSV-row dialect, the range overload and trailing junk are unchanged
        assertEquals(N.asList(1), parser.deserialize("  [1]", List.class));
        assertEquals(N.asMap("a", 1), parser.deserialize("\n\t{\"a\":1}", Map.class));
        assertArrayEquals(new String[] { "a", "b", "c" }, parser.deserialize("a,b,c", String[].class));
        assertEquals(N.asList("a", "b", "c"), parser.deserialize("a,b,c", List.class));
        assertEquals(N.asList(1), parser.deserialize("abc[1]xyz", 3, 6, List.class));
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("[1]abc", List.class));
    }

    @Test
    public void reviewFixes20260906_P8_03_ignoreNullOrEmptyAppliesToUntypedValues() {
        final JsonDeserConfig config = JsonDeserConfig.create().setIgnoreNullOrEmpty(true);

        final Map<String, Object> map = parser.deserialize("{\"a\":null,\"b\":\"\",\"c\":[],\"d\":{},\"e\":\"v\",\"f\":0,\"g\":false,\"h\":\" \"}", config,
                Map.class);
        assertEquals(N.asMap("e", "v", "f", 0, "g", false, "h", " "), map);

        final List<Object> list = parser.deserialize("[null,\"\",[],{},\"v\",0,false,\" \"]", config, List.class);
        assertEquals(N.asList("v", 0, false, " "), list);

        // the check cascades through untyped containers
        assertEquals(N.asMap("z", 1), parser.deserialize("{\"x\":{\"y\":\"\"},\"z\":1}", config, Map.class));
        assertEquals(N.asList(N.asList(1)), parser.deserialize("[[],[1],[[]]]", config, List.class));

        // readNullToEmpty turns null into "" first, which is then skipped as well
        assertEquals(new HashMap<>(), parser.deserialize("{\"a\":null}", config.copy().setReadNullToEmpty(true), Map.class));

        // Object-typed bean property
        assertEquals("odef", parser.deserialize("{\"o\":\"\"}", config, ReviewFixes20260906_Prim.class).getO());
        assertEquals("odef", parser.deserialize("{\"o\":{}}", config, ReviewFixes20260906_Prim.class).getO());
        assertEquals("x", parser.deserialize("{\"o\":\"x\"}", config, ReviewFixes20260906_Prim.class).getO());

        // an empty KEY with a non-empty value is kept (existing contract), and the flag off keeps everything
        assertEquals(N.asMap("", "kept"), parser.deserialize("{\"\":\"kept\",\"blank\":\"\"}", config.copy().setMapValueType(String.class), Map.class));
        assertEquals(N.asMap("", "kept"), parser.deserialize("{\"\":\"kept\",\"blank\":\"\"}", config, Map.class));
        assertEquals(4, parser.deserialize("{\"a\":null,\"b\":\"\",\"c\":[],\"d\":{}}", Map.class).size());
    }

    @Test
    public void reviewFixes20260906_R_P01_cyclicGraphThrowsParsingExceptionWithoutCircularSupport() {
        final ReviewFixes20260906_Node x = reviewFixes20260906_node("x");
        x.setNext(x);
        final List<Object> list = new ArrayList<>();
        list.add("a");
        list.add(list);
        final Map<String, Object> map = new HashMap<>();
        map.put("a", 1);
        map.put("c", map);
        final Object[] array = new Object[1];
        array[0] = array;
        final ReviewFixes20260906_Node k = reviewFixes20260906_node("k");
        k.setKids(N.asList(k)); // typed List<Node> property: the cycle runs through a nested serialize() call

        for (final Object cyclic : new Object[] { x, list, map, array, k }) {
            final ParsingException ex = Assertions.assertThrows(ParsingException.class, () -> parser.serialize(cyclic), cyclic.getClass().getName());
            assertTrue(ex.getMessage().contains("circular"), ex.getMessage());
            Assertions.assertThrows(ParsingException.class, () -> parser.serialize(cyclic, JsonSerConfig.create().setCircularReferenceSupported(false)));
            Assertions.assertThrows(ParsingException.class, () -> parser.serialize(cyclic, JsonSerConfig.create(), new StringWriter()));
            Assertions.assertThrows(ParsingException.class, () -> parser.serialize(cyclic, JsonSerConfig.create(), new ByteArrayOutputStream()));
        }

        // support on: null placeholder, unchanged
        assertEquals("{\"id\": \"x\", \"next\": null}", parser.serialize(x, JsonSerConfig.create().setCircularReferenceSupported(true)));
        assertEquals("[\"a\", null]", parser.serialize(list, JsonSerConfig.create().setCircularReferenceSupported(true)));

        // the parser is fully usable after the rejection (thread-local depth released)
        assertEquals("[1, 2]", parser.serialize(N.asList(1, 2)));

        // a legitimately deep acyclic chain (250 < 256) still serializes, a DAG is not misreported
        final ReviewFixes20260906_Node head = reviewFixes20260906_node("0");
        ReviewFixes20260906_Node cur = head;
        for (int i = 1; i < 250; i++) {
            cur.setNext(reviewFixes20260906_node(String.valueOf(i)));
            cur = cur.getNext();
        }
        assertTrue(parser.serialize(head).contains("\"id\": \"249\""));
        final ReviewFixes20260906_Node shared = reviewFixes20260906_node("s");
        assertEquals("[{\"id\": \"s\"}, {\"id\": \"s\"}]", parser.serialize(N.asList(shared, shared)));

        // deeper than the bound is rejected even without a cycle (documented heuristic)
        for (int i = 250; i < 300; i++) {
            cur.setNext(reviewFixes20260906_node(String.valueOf(i)));
            cur = cur.getNext();
        }
        Assertions.assertThrows(ParsingException.class, () -> parser.serialize(head));
        assertEquals("[1, 2]", parser.serialize(N.asList(1, 2)));
    }

    @Test
    public void reviewFixes20260906_R_P03_ignoreNullOrEmptyKeepsPrimitiveDefaults() {
        final JsonDeserConfig config = JsonDeserConfig.create().setIgnoreNullOrEmpty(true);

        ReviewFixes20260906_Prim p = parser.deserialize("{\"i\":null,\"b\":null,\"l\":null,\"s\":null,\"o\":null}", config, ReviewFixes20260906_Prim.class);
        assertEquals(7, p.getI());
        assertTrue(p.isB());
        assertEquals(9L, p.getL());
        assertEquals("def", p.getS());
        assertEquals("odef", p.getO());

        p = parser.deserialize("{\"i\":3,\"b\":false,\"l\":0}", config, ReviewFixes20260906_Prim.class);
        assertEquals(3, p.getI());
        assertTrue(!p.isB());
        assertEquals(0L, p.getL());

        p = parser.deserialize("{\"i\":null,\"b\":null}", config.copy().setReadNullToEmpty(true), ReviewFixes20260906_Prim.class);
        assertEquals(7, p.getI());
        assertTrue(p.isB());

        // without the option a JSON null still resets a primitive to its zero value (unchanged)
        p = parser.deserialize("{\"i\":null,\"b\":null}", ReviewFixes20260906_Prim.class);
        assertEquals(0, p.getI());
        assertTrue(!p.isB());
    }

    // P2-02 / P2-11 (+ R1): a member after "columns" was rejected outright; a key type after its key set was
    // silently ignored, and so were columnNames/columnTypes after "columns".
    @Test
    public void reviewFixes20260907_R1_P2_02_11_datasetAndSheetMemberOrder() {
        assertEquals("[a]|[1][2]|frozen=true",
                reviewFixes20260907_ds(parser.deserialize("{\"columnNames\":[\"a\"],\"columns\":{\"a\":[1,2]},\"isFrozen\":true}", Dataset.class)));
        assertEquals("[a]|[1]|frozen=false",
                reviewFixes20260907_ds(parser.deserialize("{\"columnNames\":[\"a\"],\"columns\":{\"a\":[1]},\"isFrozen\":false}", Dataset.class)));
        assertEquals("v",
                parser.deserialize("{\"columnNames\":[\"a\"],\"columns\":{\"a\":[1]},\"properties\":{\"k\":\"v\"}}", Dataset.class).getProperties().get("k"));
        assertEquals("[]||frozen=true", reviewFixes20260907_ds(parser.deserialize("{\"columnNames\":[],\"columns\":{},\"isFrozen\":true}", Dataset.class)));
        // nested in a map value, "columns" not last
        final Map<String, Dataset> nested = parser.deserialize("{\"d\":{\"columnNames\":[\"a\"],\"columns\":{\"a\":[1]},\"isFrozen\":true}}",
                Type.of("Map<String, Dataset>"));
        assertEquals("[a]|[1]|frozen=true", reviewFixes20260907_ds(nested.get("d")));
        // an unknown member is still rejected, wherever it sits
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("{\"columnNames\":[\"a\"],\"columns\":{\"a\":[1]},\"zz\":1}", Dataset.class));
        // R1: columnNames/columnTypes are consumed while "columns" is read, so a later one could only be
        // ignored -- it is rejected instead of silently producing the wrong column type
        assertEquals(Integer.valueOf(1),
                parser.deserialize("{\"columnNames\":[\"a\"],\"columnTypes\":[\"Integer\"],\"columns\":{\"a\":[\"1\"]}}", Dataset.class)
                        .getRow(0, Object[].class)[0]);
        final ParsingException lateTypes = Assertions.assertThrows(ParsingException.class,
                () -> parser.deserialize("{\"columnNames\":[\"a\"],\"columns\":{\"a\":[\"1\"]},\"columnTypes\":[\"Integer\"]}", Dataset.class));
        assertTrue(lateTypes.getMessage().contains("'columnTypes' must appear before 'columns'"), lateTypes.getMessage());
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("{\"columns\":{\"a\":[1]},\"columnNames\":[\"a\"]}", Dataset.class));

        final Type<Sheet<String, String, Integer>> sheetType = Type.of("Sheet<String, String, Integer>");
        final Sheet<String, String, Integer> sheet = parser
                .deserialize("{\"rowKeySet\":[\"r\"],\"columnKeySet\":[\"c\"],\"columns\":{\"c\":[7]},\"isFrozen\":true}", sheetType);
        assertTrue(sheet.isFrozen());
        assertEquals(Integer.valueOf(7), sheet.get("r", "c"));
        final Sheet<Integer, String, Integer> intKeyed = parser.deserialize(
                "{\"rowKeyType\":\"Integer\",\"rowKeySet\":[1],\"columnKeySet\":[\"c\"],\"columns\":{\"c\":[7]}}", Type.of("Sheet<Integer, String, Integer>"));
        assertEquals(Integer.valueOf(1), intKeyed.rowKeySet().iterator().next());
        final ParsingException lateRowKeyType = Assertions.assertThrows(ParsingException.class,
                () -> parser.deserialize("{\"rowKeySet\":[1],\"rowKeyType\":\"Integer\",\"columnKeySet\":[\"c\"],\"columns\":{\"c\":[7]}}",
                        Type.of("Sheet<Integer, String, Integer>")));
        assertTrue(lateRowKeyType.getMessage().contains("'rowKeyType' must appear before 'rowKeySet'"), lateRowKeyType.getMessage());
        Assertions.assertThrows(ParsingException.class,
                () -> parser.deserialize("{\"rowKeySet\":[\"r\"],\"columnKeySet\":[1],\"columnKeyType\":\"Integer\",\"columns\":{\"c\":[7]}}",
                        Type.of("Sheet<String, Integer, Integer>")));

        // the parser's own output keeps round-tripping in both shapes
        final Dataset ds = Dataset.rows(N.asList("a", "b"), N.asList(N.asList(1, 2), N.asList(3, 4)));
        ds.freeze();
        assertEquals(reviewFixes20260907_ds(ds), reviewFixes20260907_ds(parser.deserialize(parser.serialize(ds), Dataset.class)));
        final Sheet<String, String, Integer> sh = Sheet.rows(N.asList("r1"), N.asList("c1"), new Integer[][] { { 7 } });
        sh.freeze();
        assertEquals(sh.toString(), parser.deserialize(parser.serialize(sh), sheetType).toString());
    }

    // P2-03 (+ R1): the abstract java.lang.Number target could not be deserialized at all.
    @Test
    public void reviewFixes20260907_R1_P2_03_abstractNumberTarget() {
        assertEquals(Integer.valueOf(1), parser.deserialize("{\"n\":1}", ReviewFixes20260907_NumberBean.class).getN());
        assertEquals(Double.valueOf(2.5), parser.deserialize("{\"n\":2.5}", ReviewFixes20260907_NumberBean.class).getN());
        assertEquals(Integer.valueOf(3), parser.deserialize("{\"n\":\"3\"}", ReviewFixes20260907_NumberBean.class).getN());
        assertNull(parser.deserialize("{\"n\":null}", ReviewFixes20260907_NumberBean.class).getN());

        assertEquals(N.asList(1, 2.5, 3.0E10), parser.deserialize("[1, 2.5, 3e10]", Type.of("List<Number>")));
        assertEquals(N.asMap("a", 1, "b", 2.5), parser.deserialize("{\"a\":1,\"b\":2.5}", Type.of("Map<String, Number>")));
        assertArrayEquals(new Number[] { 1, 2.5 }, parser.deserialize("[1,2.5]", Number[].class));
        assertEquals(Integer.valueOf(42), parser.deserialize("42", Number.class));
        assertNull(parser.deserialize("null", Number.class));

        // the promotion is the untyped (Object) one, so both slots agree element by element
        final List<Object> asObject = parser.deserialize("[1, 2.5, 3e10, 1.5f, 9999999999999999999999]", Type.of("List<Object>"));
        final List<Number> asNumber = parser.deserialize("[1, 2.5, 3e10, 1.5f, 9999999999999999999999]", Type.of("List<Number>"));
        assertEquals(asObject, asNumber);

        // R1: a structural value in a Number slot must fail the way every other numeric slot fails
        // (NumberType.valueOf answers UnsupportedOperationException, which is not a parse error)
        for (final String json : new String[] { "{\"n\":[1]}", "{\"n\":{\"a\":1}}" }) {
            Assertions.assertThrows(NumberFormatException.class, () -> parser.deserialize(json, ReviewFixes20260907_NumberBean.class), json);
        }
        Assertions.assertThrows(NumberFormatException.class, () -> parser.deserialize("[[1]]", Type.of("List<Number>")));
        Assertions.assertThrows(NumberFormatException.class, () -> parser.deserialize("[1]", Number.class));
        Assertions.assertThrows(NumberFormatException.class, () -> parser.deserialize("abc", Number.class));
    }

    // P2-04 / P2-05 / P2-16: the row-oriented Dataset dialect.
    @Test
    public void reviewFixes20260907_R1_P2_04_05_16_rowOrientedDatasetDialect() {
        // P2-04: a key repeated inside one row overwrites the cell instead of appending a phantom row
        assertEquals("[a]|[2]|frozen=false", reviewFixes20260907_ds(parser.deserialize("[{\"a\":1,\"a\":2}]", Dataset.class)));
        assertEquals("[a]|[2][3]|frozen=false", reviewFixes20260907_ds(parser.deserialize("[{\"a\":1,\"a\":2},{\"a\":3}]", Dataset.class)));
        assertEquals("[a, b]|[3, 2]|frozen=false", reviewFixes20260907_ds(parser.deserialize("[{\"a\":1,\"b\":2,\"a\":3}]", Dataset.class)));
        assertEquals("[a, b]|[1, null][null, 2]|frozen=false", reviewFixes20260907_ds(parser.deserialize("[{\"a\":1},{\"b\":2}]", Dataset.class)));

        // P2-05: a missing value after the colon is rejected, as it is for Map/bean targets
        for (final String json : new String[] { "[{\"a\":}]", "[{\"a\":,\"b\":1}]", "[{\"a\":1},{\"b\":}]" }) {
            Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(json, Dataset.class), json);
            Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(json, Type.of("List<Map<String, Object>>")), json);
        }

        // P2-16: rows must be comma-separated; the empty-element comma dialect stays tolerated
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("[{\"a\":1}{\"a\":2}]", Dataset.class));
        assertEquals("[a]|[1]|frozen=false", reviewFixes20260907_ds(parser.deserialize("[{\"a\":1},]", Dataset.class)));
        assertEquals("[a]|[1]|frozen=false", reviewFixes20260907_ds(parser.deserialize("[,{\"a\":1}]", Dataset.class)));
        assertEquals("[a]|[1][2]|frozen=false", reviewFixes20260907_ds(parser.deserialize("[{\"a\":1},,{\"a\":2}]", Dataset.class)));
        assertEquals("[a]|[null][1]|frozen=false", reviewFixes20260907_ds(parser.deserialize("[{},{\"a\":1}]", Dataset.class)));
        assertEquals("[]||frozen=false", reviewFixes20260907_ds(parser.deserialize("[]", Dataset.class)));
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("[{\"a\":1},2]", Dataset.class));
    }

    // P2-06: a structurally inconsistent document reached the caller as an IllegalArgumentException from the
    // Dataset/Sheet constructor; it is now a ParsingException like every other malformed input.
    @Test
    public void reviewFixes20260907_R1_P2_06_invalidDatasetOrSheetIsParsingException() {
        for (final String json : new String[] { "{\"columnNames\":[\"a\",\"b\"],\"columns\":{\"a\":[1,2],\"b\":[3]}}",
                "{\"columnNames\":[\"a\",\"a\"],\"columns\":{\"a\":[1]}}", "{\"columnNames\":[\"a\",\"b\"],\"columns\":{\"a\":[1]}}" }) {
            final ParsingException ex = Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(json, Dataset.class), json);
            assertTrue(ex.getMessage().startsWith("Invalid Dataset JSON: "), ex.getMessage());
            assertTrue(ex.getCause() instanceof IllegalArgumentException, String.valueOf(ex.getCause()));
        }

        final Type<Object> sheetType = Type.of("Sheet<String, String, Integer>");
        for (final String json : new String[] { "{\"rowKeySet\":[\"r1\",\"r2\"],\"columnKeySet\":[\"c\"],\"columns\":{\"c\":[7]}}",
                "{\"rowKeySet\":[\"r\"],\"columnKeySet\":[\"c\",\"d\"],\"columns\":{\"c\":[7]}}" }) {
            final ParsingException ex = Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(json, sheetType), json);
            assertTrue(ex.getMessage().startsWith("Invalid Sheet JSON: "), ex.getMessage());
        }

        // the row-oriented reader back-fills, so its own columns are always consistent and the same guard
        // around the RowDataset constructor is defensive only
        assertEquals("[a, b]|[1, null][3, 4]|frozen=false", reviewFixes20260907_ds(parser.deserialize("[{\"a\":1},{\"a\":2,\"a\":3,\"b\":4}]", Dataset.class)));
    }

    // P2-07: an unquoted scalar root returned an EMPTY map and discarded the text; the empty/blank source must
    // still give the empty map, and the JSON null literal must fail the way it already does for every other
    // structured target.
    @Test
    public void reviewFixes20260907_R1_P2_07_scalarRootIsRejectedByReadMap() {
        assertEquals(new HashMap<>(), parser.deserialize("", Map.class));
        assertEquals(new HashMap<>(), parser.deserialize("   ", Map.class));
        assertEquals(new HashMap<>(), parser.deserialize("\n\t ", Map.class));
        assertEquals(new HashMap<>(), parser.deserialize(new StringReader("  "), Map.class));
        assertNull(parser.deserialize((String) null, Map.class));

        for (final String json : new String[] { "abc", "123", "true", "null" }) {
            final ParsingException ex = Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(json, Map.class), json);
            assertEquals("Can't parse: " + json, ex.getMessage());
            Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(json, Type.of("Map<String, Integer>")), json);
            Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(new StringReader(json), Map.class), json);
            Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(json, java.util.Properties.class), json);

            // the same text is rejected by every other structured reader, with the same message
            for (final Class<?> target : new Class<?>[] { Person.class, Dataset.class, MapEntity.class, com.landawn.abacus.util.EntityId.class }) {
                final ParsingException sibling = Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(json, target),
                        json + " -> " + target);
                assertEquals("Can't parse: " + json, sibling.getMessage(), json + " -> " + target);
            }
            Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(json, Type.of("Sheet<String, String, Integer>")), json);

            // a Collection root keeps its documented un-bracketed single-value dialect
            assertEquals(N.asList("null".equals(json) ? null : json), parser.deserialize(json, Type.of("List<String>")), json);
        }
    }

    // P2-12: a structural value in a scalar/wrapper slot polluted the generics (ClassCastException at the USE
    // site) or produced a raw JVM exception; it now fails exactly like the un-wrapped scalar slot.
    @Test
    public void reviewFixes20260907_R1_P2_12_structuralMismatchFailsLikeTheScalarSibling() {
        Assertions.assertThrows(NumberFormatException.class, () -> parser.deserialize("{\"optI\":[1]}", ReviewFixes20260907_WrapperBean.class));
        Assertions.assertThrows(NumberFormatException.class, () -> parser.deserialize("{\"optI\":{\"a\":1}}", ReviewFixes20260907_WrapperBean.class));
        Assertions.assertThrows(NumberFormatException.class, () -> parser.deserialize("{\"iarr\":[[1]]}", ReviewFixes20260907_WrapperBean.class));
        Assertions.assertThrows(NumberFormatException.class, () -> parser.deserialize("[[1]]", Integer[].class));
        Assertions.assertThrows(NumberFormatException.class, () -> parser.deserialize("[[1]]", Type.of("List<Optional<Integer>>")));
        Assertions.assertThrows(NumberFormatException.class, () -> parser.deserialize("[{\"b\":1}]", Type.of("List<Integer>")));

        // a String slot legitimately accepts the raw text of any JSON value
        assertEquals("[1]", parser.deserialize("{\"optS\":[1]}", ReviewFixes20260907_WrapperBean.class).getOptS().get());
        assertEquals(N.asList("{\"a\": 1}"), parser.deserialize("[{\"a\":1}]", Type.of("List<String>")));

        // positive controls: the wrapper / tuple / list / array branches still run BEFORE the guard
        assertEquals("[1, 2]", parser.deserialize("{\"il\":[1,2]}", ReviewFixes20260907_WrapperBean.class).getIl().toString());
        assertEquals(N.asList(com.landawn.abacus.util.IntList.of(1, 2)), parser.deserialize("[[1,2]]", Type.of("List<IntList>")));
        assertEquals("[(a, 1)]", parser.deserialize("[[\"a\",1]]", Type.of("List<Pair<String, Integer>>")).toString());
        assertEquals(com.landawn.abacus.util.u.Optional.of(N.asList(1)), parser.deserialize("[1]", Type.of("Optional<List<Integer>>")));
        assertEquals(com.landawn.abacus.util.u.Optional.of(N.asMap("a", 1)), parser.deserialize("{\"a\":1}", Type.of("Optional<Map<String, Integer>>")));
        assertEquals(N.asList(N.asList(1), N.asMap("a", 1)), parser.deserialize("[[1],{\"a\":1}]", Type.of("List<Object>")));
    }

    // P2-13: an EnumMap-typed target failed with "No default constructor found in class: java.util.EnumMap".
    @Test
    public void reviewFixes20260907_R1_P2_13_enumMapTarget() {
        final ReviewFixes20260907_EnumMapBean bean = new ReviewFixes20260907_EnumMapBean();
        final java.util.EnumMap<ReviewFixes20260907_Color, Integer> value = new java.util.EnumMap<>(ReviewFixes20260907_Color.class);
        value.put(ReviewFixes20260907_Color.RED, 1);
        bean.setM(value);

        final String json = parser.serialize(bean);
        assertEquals("{\"m\": {\"RED\": 1}}", json);
        final ReviewFixes20260907_EnumMapBean back = parser.deserialize(json, ReviewFixes20260907_EnumMapBean.class);
        assertEquals(java.util.EnumMap.class, back.getM().getClass());
        assertEquals(value, back.getM());
        assertEquals(ReviewFixes20260907_Color.RED, back.getM().keySet().iterator().next());

        final String enumMapType = "java.util.EnumMap<com.landawn.abacus.parser.JsonParserImplTest$ReviewFixes20260907_Color, Integer>";
        assertEquals(value, parser.deserialize("{\"RED\":1}", Type.of(enumMapType)));
        assertEquals(java.util.EnumMap.class, parser.deserialize("{\"RED\":1}", Type.of(enumMapType)).getClass());
        assertEquals(new java.util.EnumMap<>(ReviewFixes20260907_Color.class), parser.deserialize("{}", Type.of(enumMapType)));
        assertEquals(value, parser.deserialize("{\"RED\":1}",
                JsonDeserConfig.create().setMapKeyType(ReviewFixes20260907_Color.class).setMapValueType(Integer.class), java.util.EnumMap.class));

        // a raw EnumMap has no key type: reject it instead of handing back the documented HashMap of N.newMap
        final ParsingException ex = Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("{\"RED\":1}", java.util.EnumMap.class));
        assertTrue(ex.getMessage().startsWith("EnumMap requires an enum key type"), ex.getMessage());

        // the Map<Color,Integer> sibling is unchanged (a plain HashMap)
        assertEquals(HashMap.class,
                parser.deserialize("{\"RED\":1}", Type.of("Map<com.landawn.abacus.parser.JsonParserImplTest$ReviewFixes20260907_Color, Integer>")).getClass());
    }

    // P2-14 / T2-09: MapEntity and EntityId accepted a scalar after the entity name, and could not read back the
    // empty entity name their own factories produce.
    @Test
    public void reviewFixes20260907_R1_P2_14_T2_09_mapEntityAndEntityIdNames() {
        final com.landawn.abacus.util.EntityId id = com.landawn.abacus.util.EntityId.of("id", 1);
        final String idJson = parser.serialize(id);
        assertEquals("{\"\": {\"id\": 1}}", idJson);
        assertEquals(id, parser.deserialize(idJson, com.landawn.abacus.util.EntityId.class));
        assertEquals(com.landawn.abacus.util.EntityId.create(N.asMap("id", 1)),
                parser.deserialize(parser.serialize(com.landawn.abacus.util.EntityId.create(N.asMap("id", 1))), com.landawn.abacus.util.EntityId.class));
        assertEquals(com.landawn.abacus.util.EntityId.of("Account", "id", 1),
                parser.deserialize(parser.serialize(com.landawn.abacus.util.EntityId.of("Account", "id", 1)), com.landawn.abacus.util.EntityId.class));

        final MapEntity empty = new MapEntity("");
        empty.set("id", 1);
        final MapEntity emptyBack = parser.deserialize(parser.serialize(empty), MapEntity.class);
        assertEquals("", emptyBack.entityName());
        assertEquals(1, (int) emptyBack.get("id"));
        final MapEntity named = new MapEntity("Person");
        named.set("id", 1);
        assertEquals("Person", parser.deserialize(parser.serialize(named), MapEntity.class).entityName());

        // the entity value must be a JSON object, and there must be exactly one
        for (final String json : new String[] { "{\"E\":1}", "{\"E\"}", "{\"E\":\"x\"}", "{\"E\":{\"id\":1},\"F\":{\"id\":2}}" }) {
            Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(json, MapEntity.class), json);
            Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(json, com.landawn.abacus.util.EntityId.class), json);
        }
        assertNull(parser.deserialize("{}", MapEntity.class));
        assertNull(parser.deserialize("{}", com.landawn.abacus.util.EntityId.class));
    }

    // P2-15: the Type overloads answered NullPointerException where the Class siblings answer IllegalArgumentException.
    @Test
    public void reviewFixes20260907_R1_P2_15_nullTargetTypeIsIllegalArgument() {
        final Type<Object> nullType = null;
        Assertions.assertThrows(IllegalArgumentException.class, () -> parser.deserialize("1", null, nullType));
        Assertions.assertThrows(IllegalArgumentException.class, () -> parser.deserialize("1", 0, 1, null, nullType));
        Assertions.assertThrows(IllegalArgumentException.class, () -> parser.deserialize(new StringReader("1"), null, nullType));
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> parser.deserialize(new ByteArrayInputStream("1".getBytes(java.nio.charset.StandardCharsets.UTF_8)), null, nullType));
        Assertions.assertThrows(IllegalArgumentException.class, () -> parser.deserialize(new File("no-such-file.json"), null, nullType));
        // The range parameters precede targetType and are validated first when both are invalid.
        Assertions.assertThrows(IndexOutOfBoundsException.class, () -> parser.deserialize("1", 5, 1, null, nullType));
    }

    /**
     * R02-8: an <b>unquoted</b> decimal token read into an integral slot truncates toward zero. This is the
     * contract of every release up to and including the one before the exact-token read was introduced -
     * {@code [1.50] -> List<Integer>} has yielded {@code [1]} since r9204 - and the intervening
     * {@code NumberFormatException} was collateral of that precision fix, not a decision. Pinned across the whole
     * family so a future precision change cannot silently flip one member: the quoted form is deliberately
     * <i>not</i> lenient, a range violation is still rejected, and the exact-token gains for
     * {@code BigDecimal}/{@code String} targets stay.
     */
    @Test
    public void reviewFixes20260908_R02_8_unquotedDecimalTruncatesIntoEveryIntegralSlot() {
        // every integral element type
        assertEquals(List.of(1), parser.deserialize("[1.50]", Type.of("List<Integer>")));
        assertEquals(List.of(1L), parser.deserialize("[1.50]", Type.of("List<Long>")));
        assertEquals(List.of((short) 1), parser.deserialize("[1.50]", Type.of("List<Short>")));
        assertEquals(List.of((byte) 1), parser.deserialize("[1.50]", Type.of("List<Byte>")));
        assertEquals(List.of(java.math.BigInteger.ONE), parser.deserialize("[1.50]", Type.of("List<BigInteger>")));

        // toward zero, not floor and not round-half-up
        assertEquals(List.of(1), parser.deserialize("[1.9]", Type.of("List<Integer>")));
        assertEquals(List.of(-1), parser.deserialize("[-1.9]", Type.of("List<Integer>")));

        // arrays and bean properties take the same route
        assertArrayEquals(new int[] { 1 }, parser.deserialize("[1.50]", int[].class));
        assertArrayEquals(new Integer[] { 1 }, parser.deserialize("[1.50]", Integer[].class));

        final ReviewFixes20260908_IntegralSlots bean = parser.deserialize("{\"b\":1.9,\"s\":2.9,\"i\":3.9,\"l\":4.9,\"bi\":5.9,\"boxed\":6.9}",
                ReviewFixes20260908_IntegralSlots.class);
        assertEquals((byte) 1, bean.getB());
        assertEquals((short) 2, bean.getS());
        assertEquals(3, bean.getI());
        assertEquals(4L, bean.getL());
        assertEquals(java.math.BigInteger.valueOf(5), bean.getBi());
        assertEquals(Integer.valueOf(6), bean.getBoxed());

        // a QUOTED decimal is handed to the target type's own valueOf(String) and is still rejected
        Assertions.assertThrows(NumberFormatException.class, () -> parser.deserialize("[\"1.50\"]", Type.of("List<Integer>")));
        Assertions.assertThrows(NumberFormatException.class, () -> parser.deserialize("[\"1.50\"]", int[].class));
        Assertions.assertThrows(NumberFormatException.class, () -> parser.deserialize("{\"i\":\"1.50\"}", ReviewFixes20260908_IntegralSlots.class));

        // a value the target cannot hold is still rejected - truncation is not saturation
        Assertions.assertThrows(ArithmeticException.class, () -> parser.deserialize("[3000000000.5]", Type.of("List<Integer>")));
        Assertions.assertThrows(NumberFormatException.class, () -> parser.deserialize("[1e100]", Type.of("List<Integer>")));

        // the exact-token read that introduced the intervening error is still in force where it matters
        assertEquals(List.of(new java.math.BigDecimal("1.50")), parser.deserialize("[1.50]", Type.of("List<BigDecimal>")));
        assertEquals(List.of("1.50"), parser.deserialize("[1.50]", Type.of("List<String>")));
        assertEquals(List.of(1.5d), parser.deserialize("[1.50]", Type.of("List<Double>")));

        // ... and the Indexed/Timed metadata slot keeps integer notation on purpose
        assertEquals(com.landawn.abacus.util.Pair.of(1L, "a"), parser.deserialize("[1.5, \"a\"]", Type.of("Pair<Long, String>")));
        Assertions.assertThrows(NumberFormatException.class, () -> parser.deserialize("[1.5, \"a\"]", Type.of("Indexed<String>")));
    }

    @Test
    public void testSerializationConfig() {
        Person person = new Person("Test", 100);

        JsonSerConfig config = JsonSerConfig.create().setPrettyFormat(true).setIndentation("  ");

        String json = parser.serialize(person, config);
        assertTrue(json.contains("\n"));
        assertTrue(json.contains("  "));
    }

    // serialize

    @Test
    public void testReadSheet_UsesDeclaredGenericTypesWithoutSerializedTypeMetadata() {
        final Type<Sheet<String, Integer, Long>> sheetType = Type.of(new TypeReference<Sheet<String, Integer, Long>>() {
        });
        final Sheet<String, Integer, Long> source = Sheet.rows(List.of("row"), List.of(7), new Long[][] { { 9L } });
        final String json = parser.serialize(source);

        final Sheet<String, Integer, Long> parsed = parser.deserialize(json, null, sheetType);

        assertEquals(String.class, parsed.rowKeySet().iterator().next().getClass());
        assertEquals(Integer.class, parsed.columnKeySet().iterator().next().getClass());
        assertEquals(Long.class, parsed.get("row", 7).getClass());
        assertEquals(9L, parsed.get("row", 7));
    }

    @Test
    public void test_serialize_boolean() {
        JsonParser parser = new JsonParserImpl();
        String json = parser.serialize(true);
        assertEquals("true", json);
    }

    @Test
    public void testSerialize_BracketRootValueFalse_Collection() {
        JsonSerConfig config = JsonSerConfig.create().setBracketRootValue(false);

        List<Integer> list = Arrays.asList(1, 2, 3);
        String json = parser.serialize(list, config);

        // Without the enclosing brackets the elements are written inline.
        assertEquals("1, 2, 3", json);
    }

    @Test
    public void testSerialize_BracketRootValueFalse_ObjectArray() {
        JsonSerConfig config = JsonSerConfig.create().setBracketRootValue(false);

        String[] array = { "a", "b" };
        String json = parser.serialize(array, config);

        assertEquals("\"a\", \"b\"", json);
    }

    @Test
    public void testSerialize_BracketRootValueFalse_PrimitiveArray() {
        JsonSerConfig config = JsonSerConfig.create().setBracketRootValue(false);

        int[] array = { 1, 2, 3 };
        String json = parser.serialize(array, config);

        assertEquals("1, 2, 3", json);
    }

    @Test
    public void testSerialize_ComplexTypes() {
        Map<String, Object> map = new HashMap<>();
        map.put("key", "value");
        String result1 = parser.serialize(map);
        Assertions.assertTrue(result1.contains("\"key\""));
        Assertions.assertTrue(result1.contains("\"value\""));

        List<String> list = Arrays.asList("a", "b", "c");
        String result2 = parser.serialize(list);
        Assertions.assertTrue(result2.startsWith("["));
        Assertions.assertTrue(result2.endsWith("]"));

        int[] array = { 1, 2, 3 };
        String result3 = parser.serialize(array);
        Assertions.assertEquals("[1, 2, 3]", result3);
    }

    // Config-sensitive map keys under each stringQuotation: '\'' keeps the type's own quotes ({'5': 1}), '"' and none are
    // unchanged, and a String key whose text is wrapped in quotes is still quoted as a String (not taken as type-quoted).
    @Test
    public void testSerialize_configSensitiveMapKeyUnderEachStringQuotation() {
        final JsonSerConfig single = JsonSerConfig.create().setStringQuotation('\'').setWriteLongAsString(true);
        assertEquals("{'5': 1}", parser.serialize(N.asMap(5L, 1), single));
        assertEquals("{'7': 1}", parser.serialize(N.asMap(new java.util.concurrent.atomic.AtomicLong(7), 1), single));
        assertEquals("{'5': 1}",
                parser.serialize(N.asMap(5L, 1), JsonSerConfig.create().setStringQuotation('\'').setWriteLongAsString(true).setQuoteMapKey(false)));

        assertEquals("{\"5\": 1}", parser.serialize(N.asMap(5L, 1), JsonSerConfig.create().setStringQuotation('"').setWriteLongAsString(true)));
        assertEquals("{\"5\": 1}", parser.serialize(N.asMap(5L, 1), JsonSerConfig.create().setStringQuotation((char) 0).setWriteLongAsString(true)));
        assertEquals("{5: 1}",
                parser.serialize(N.asMap(5L, 1), JsonSerConfig.create().setStringQuotation((char) 0).setWriteLongAsString(true).setQuoteMapKey(false)));

        // a String key is never config-sensitive: its quote-wrapped text stays a quoted String
        assertEquals("{\"'x'\": 1}", parser.serialize(N.asMap("'x'", 1), single));
        assertEquals(N.asMap("'x'", 1), parser.deserialize(parser.serialize(N.asMap("'x'", 1), single), Type.of("Map<String, Integer>")));

        final java.time.LocalDateTime ldt = java.time.LocalDateTime.of(2020, 9, 13, 12, 26, 40, 123000000);
        final JsonSerConfig singleIso = JsonSerConfig.create()
                .setStringQuotation('\'')
                .setDateTimeFormat(com.landawn.abacus.util.DateTimeFormat.ISO_8601_TIMESTAMP);
        final String ldtJson = parser.serialize(N.asMap(ldt, 1), singleIso);
        assertEquals("{'2020-09-13T12:26:40.123': 1}", ldtJson);
        assertEquals(N.asMap(ldt, 1), parser.deserialize(ldtJson, Type.of("Map<LocalDateTime, Integer>")));
    }

    @Test
    public void test_serialize_integer() {
        JsonParser parser = new JsonParserImpl();
        String json = parser.serialize(123);
        assertEquals("123", json);
    }

    @Test
    public void testSerialize_IOExceptionFromWriter() {
        final Writer failingWriter = new Writer() {
            @Override
            public void write(final char[] cbuf, final int off, final int len) throws IOException {
                throw new IOException("write failed");
            }

            @Override
            public void flush() throws IOException {
                throw new IOException("flush failed");
            }

            @Override
            public void close() throws IOException {
                throw new IOException("close failed");
            }
        };

        final UncheckedIOException ex = Assertions.assertThrows(UncheckedIOException.class,
                () -> parser.serialize(N.asMap("name", "json"), JsonSerConfig.create(), failingWriter));

        Assertions.assertTrue(ex.getCause() instanceof IOException);
    }

    @Test
    public void testSerialize_MapNullKey_NoQuoteMapKey() {
        JsonSerConfig config = JsonSerConfig.create().setQuoteMapKey(false);

        Map<String, Object> map = new HashMap<>();
        map.put(null, "value");

        String json = parser.serialize(map, config);
        assertTrue(json.contains("null"));
        assertTrue(json.contains("value"));
    }

    @Test
    public void test_serialize_null() {
        JsonParser parser = new JsonParserImpl();
        String json = parser.serialize(null);
        assertEquals("", json);
    }

    // G125: a raw-value (isJsonRawValue) primitive list property is written like a top-level one (JSON writer, configuration applied);
    // it was written as its stringOf text (CharList single-quoted, writeLongAsString ignored). A raw String / array value is unchanged.
    @Test
    public void testSerialize_rawValuePrimitiveListPropertyWrittenAsJson() {
        final G125RawBean bean = new G125RawBean();
        bean.setChars(com.landawn.abacus.util.CharList.of('a', '"', '\''));
        bean.setRaw(com.landawn.abacus.util.LongList.of(1L, 2L));

        assertEquals("{\"raw\": [1, 2], \"chars\": [\"a\", \"\\\"\", \"'\"]}", parser.serialize(bean));
        assertEquals("{\"raw\": [\"1\", \"2\"], \"chars\": [\"a\", \"\\\"\", \"'\"]}",
                parser.serialize(bean, JsonSerConfig.create().setWriteLongAsString(true)));
        assertEquals(com.landawn.abacus.util.CharList.of('a', '"', '\''), parser.deserialize(parser.serialize(bean), G125RawBean.class).getChars());

        // unchanged neighbours: a raw String is written verbatim, a raw array through the JSON writer
        bean.setChars(null);
        bean.setRaw("{\"k\": 1}");
        assertEquals("{\"raw\": {\"k\": 1}}", parser.serialize(bean));
        bean.setRaw(new long[] { 1L });
        assertEquals("{\"raw\": [\"1\"]}", parser.serialize(bean, JsonSerConfig.create().setWriteLongAsString(true)));
    }

    @Test
    public void testSerialize_SimpleStringValue_ToFile() throws IOException {
        File file = tempDir.resolve("simpleStr.json").toFile();
        parser.serialize("hello", null, file);

        Assertions.assertTrue(file.exists());
        assertEquals("hello", new String(Files.readAllBytes(file.toPath())));
    }

    @Test
    public void testSerialize_SimpleTypes() {
        String result1 = parser.serialize("test");
        Assertions.assertEquals("test", result1);

        String result2 = parser.serialize(123);
        Assertions.assertEquals("123", result2);

        String result3 = parser.serialize(true);
        Assertions.assertEquals("true", result3);

        String result4 = parser.serialize(null);
        Assertions.assertEquals("", result4);
    }

    @Test
    public void testSerialize_SimpleValue_ToFile() throws IOException {
        File file = tempDir.resolve("simple.json").toFile();
        parser.serialize(Integer.valueOf(123), null, file);

        Assertions.assertTrue(file.exists());
        assertEquals("123", new String(Files.readAllBytes(file.toPath())));
    }

    @Test
    public void testSerialize_SimpleValue_ToOutputStream() throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        parser.serialize(Integer.valueOf(456), null, baos);

        assertEquals("456", baos.toString());
    }

    // G007-02: with a single-quote stringQuotation, a config-sensitive map key (writeLongAsString / textual dateTimeFormat)
    // quoted by its type was wrapped in a second pair of quotes ("'5'") and no longer read back as the key.
    @Test
    public void testSerialize_singleQuotedConfigSensitiveMapKeyRoundTrips() {
        final JsonSerConfig longAsString = JsonSerConfig.create().setStringQuotation('\'').setWriteLongAsString(true);

        final String json = parser.serialize(N.asMap(5L, 1), longAsString);
        assertFalse(json.contains("\"'"), json);
        assertEquals(N.asMap(5L, 1), parser.deserialize(json, Type.of("Map<Long, Integer>")));
        assertEquals(N.asMap("5", 1), parser.deserialize(json, Type.of("Map<String, Integer>")));

        final String mutableLongJson = parser.serialize(N.asMap(com.landawn.abacus.util.MutableLong.of(7), 1), longAsString);
        assertFalse(mutableLongJson.contains("\"'"), mutableLongJson);
        assertEquals(N.asMap("7", 1), parser.deserialize(mutableLongJson, Type.of("Map<String, Integer>")));

        final java.util.Date date = new java.util.Date(0);
        final JsonSerConfig isoDates = JsonSerConfig.create()
                .setStringQuotation('\'')
                .setDateTimeFormat(com.landawn.abacus.util.DateTimeFormat.ISO_8601_DATE_TIME);
        final String dateJson = parser.serialize(N.asMap(date, 1), isoDates);
        assertFalse(dateJson.contains("\"'"), dateJson);
        assertEquals(N.asMap(date, 1), parser.deserialize(dateJson, Type.of("Map<Date, Integer>")));

        // the default double quotation is unchanged
        assertEquals("{\"5\": 1}", parser.serialize(N.asMap(5L, 1), JsonSerConfig.create().setWriteLongAsString(true)));
    }

    @Test
    public void test_serialize_string() {
        JsonParser parser = new JsonParserImpl();
        String json = parser.serialize("test");
        assertNotNull(json);
    }

    @Test
    public void testSerialize_ToFile() throws IOException {
        File file = tempDir.resolve("test.json").toFile();

        Map<String, Object> data = new HashMap<>();
        data.put("name", "test");
        data.put("value", 123);

        parser.serialize(data, null, file);

        Assertions.assertTrue(file.exists());
        String content = new String(Files.readAllBytes(file.toPath()));
        Assertions.assertTrue(content.contains("\"name\""));
        Assertions.assertTrue(content.contains("\"test\""));

        File file2 = tempDir.resolve("test2.json").toFile();
        parser.serialize(null, null, file2);
        Assertions.assertTrue(file2.exists());
        Assertions.assertEquals("", new String(Files.readAllBytes(file2.toPath())));
    }

    @Test
    public void testSerialize_ToOutputStream() throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();

        List<Integer> list = Arrays.asList(1, 2, 3);
        parser.serialize(list, null, baos);

        String result = baos.toString();
        Assertions.assertEquals("[1, 2, 3]", result);

        ByteArrayOutputStream baos2 = new ByteArrayOutputStream();
        parser.serialize(null, null, baos2);
        Assertions.assertEquals("", baos2.toString());
    }

    // G122 neighbours: a top-level CharList follows the configured char quotation exactly as char[] does, and a top-level value written
    // by its own type handler (Pair, Multiset) or an enum is unchanged (raw text without configuration, enum as a JSON string).
    @Test
    public void testSerialize_topLevelPrimitiveListCharQuotationAndOtherValueTypesUnchanged() {
        final JsonSerConfig singleQuoted = JsonSerConfig.create().setCharQuotation('\'');
        assertEquals(parser.serialize(new char[] { 'a', '\'' }, singleQuoted), parser.serialize(com.landawn.abacus.util.CharList.of('a', '\''), singleQuoted));
        assertEquals("['a', '\\'']", parser.serialize(com.landawn.abacus.util.CharList.of('a', '\''), singleQuoted));

        final JsonSerConfig prettyLong = JsonSerConfig.create().setPrettyFormat(true).setWriteLongAsString(true);
        assertEquals("[1, \"a\"]", parser.serialize(com.landawn.abacus.util.Pair.of(1L, "a"), prettyLong));
        final com.landawn.abacus.util.Multiset<String> multiset = new com.landawn.abacus.util.Multiset<>();
        multiset.add("x");
        multiset.add("x");
        assertEquals("{\"x\": 2}", parser.serialize(multiset, prettyLong));
        assertEquals("\"RED\"", parser.serialize(G125Color.RED, prettyLong));
    }

    // G122: a top-level primitive list is written through the JSON writer like the matching primitive array (it was written
    // as its raw stringOf text: configuration ignored, CharList single-quoted).
    @Test
    public void testSerialize_topLevelPrimitiveListMatchesPrimitiveArray() throws IOException {
        final Object[][] listAndArray = { //
                { com.landawn.abacus.util.BooleanList.of(true, false), new boolean[] { true, false } },
                { com.landawn.abacus.util.CharList.of('a', '"', '\''), new char[] { 'a', '"', '\'' } },
                { com.landawn.abacus.util.ByteList.of((byte) 1, (byte) -2), new byte[] { 1, -2 } },
                { com.landawn.abacus.util.ShortList.of((short) 1, (short) -2), new short[] { 1, -2 } },
                { com.landawn.abacus.util.IntList.of(1, -2), new int[] { 1, -2 } },
                { com.landawn.abacus.util.LongList.of(1L, Long.MIN_VALUE), new long[] { 1L, Long.MIN_VALUE } },
                { com.landawn.abacus.util.FloatList.of(1.5f, -0.0f), new float[] { 1.5f, -0.0f } },
                { com.landawn.abacus.util.DoubleList.of(1.5d, -2d), new double[] { 1.5d, -2d } } };
        final JsonSerConfig[] configs = { JsonSerConfig.create(), JsonSerConfig.create().setWriteLongAsString(true),
                JsonSerConfig.create().setPrettyFormat(true) };

        for (final Object[] pair : listAndArray) {
            for (final JsonSerConfig config : configs) {
                final String expected = parser.serialize(pair[1], config);
                assertEquals(expected, parser.serialize(pair[0], config), pair[0].getClass().getSimpleName());

                final StringWriter writer = new StringWriter();
                parser.serialize(pair[0], config, writer);
                assertEquals(expected, writer.toString());

                final ByteArrayOutputStream os = new ByteArrayOutputStream();
                parser.serialize(pair[0], config, os);
                assertEquals(expected, os.toString(java.nio.charset.StandardCharsets.UTF_8));

                final File file = tempDir.resolve("g122.json").toFile();
                parser.serialize(pair[0], config, file);
                assertEquals(expected, Files.readString(file.toPath()));
            }

            // reads back
            assertEquals(pair[0], parser.deserialize(parser.serialize(pair[0]), pair[0].getClass()));
        }

        assertEquals("[\"1\", \"2\"]", N.toJson(com.landawn.abacus.util.LongList.of(1, 2), JsonSerConfig.create().setWriteLongAsString(true)));
        assertEquals("[\"a\", \"\\\"\", \"'\"]", N.toJson(com.landawn.abacus.util.CharList.of('a', '"', '\'')));
    }

    // G136: with bracketRootValue=false a top-level primitive list drops its brackets like the matching primitive array
    // (LongList + writeLongAsString gave ["1", "2"] while long[] gave "1", "2").
    @Test
    public void testSerialize_topLevelPrimitiveListWithoutRootBrackets() throws IOException {
        final Object[][] listAndArray = { //
                { com.landawn.abacus.util.BooleanList.of(true, false), new boolean[] { true, false } },
                { com.landawn.abacus.util.CharList.of('a', '"'), new char[] { 'a', '"' } },
                { com.landawn.abacus.util.ByteList.of((byte) 1, (byte) -2), new byte[] { 1, -2 } },
                { com.landawn.abacus.util.ShortList.of((short) 1, (short) -2), new short[] { 1, -2 } },
                { com.landawn.abacus.util.IntList.of(1, -2), new int[] { 1, -2 } }, { com.landawn.abacus.util.LongList.of(1L, 2L), new long[] { 1L, 2L } },
                { com.landawn.abacus.util.FloatList.of(1.5f), new float[] { 1.5f } }, { com.landawn.abacus.util.DoubleList.of(), new double[0] } };
        final JsonSerConfig[] configs = { JsonSerConfig.create().setBracketRootValue(false),
                JsonSerConfig.create().setBracketRootValue(false).setWriteLongAsString(true),
                JsonSerConfig.create().setBracketRootValue(false).setPrettyFormat(true) };

        for (final Object[] pair : listAndArray) {
            for (final JsonSerConfig config : configs) {
                final String expected = parser.serialize(pair[1], config);
                org.junit.jupiter.api.Assertions.assertEquals(expected, parser.serialize(pair[0], config), pair[0].getClass().getSimpleName());

                final StringWriter writer = new StringWriter();
                parser.serialize(pair[0], config, writer);
                org.junit.jupiter.api.Assertions.assertEquals(expected, writer.toString());
            }
        }

        org.junit.jupiter.api.Assertions.assertEquals("\"1\", \"2\"",
                N.toJson(com.landawn.abacus.util.LongList.of(1, 2), JsonSerConfig.create().setBracketRootValue(false).setWriteLongAsString(true)));
    }

    // G144: the OutputStream overload writes a top-level primitive list without root brackets like the matching array (the
    // flush after the primitive-list branch).
    @Test
    public void testSerialize_topLevelPrimitiveListWithoutRootBracketsToOutputStream() {
        final JsonSerConfig config = JsonSerConfig.create().setBracketRootValue(false).setWriteLongAsString(true);
        final Object[][] listAndArray = { { com.landawn.abacus.util.LongList.of(1L, 2L), new long[] { 1L, 2L } },
                { com.landawn.abacus.util.CharList.of('a'), new char[] { 'a' } }, { com.landawn.abacus.util.IntList.of(), new int[0] } };

        for (final Object[] pair : listAndArray) {
            final java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            parser.serialize(pair[0], config, out);
            org.junit.jupiter.api.Assertions.assertEquals(parser.serialize(pair[1], config), out.toString(java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    @Test
    public void testSerialize_ToWriter() throws IOException {
        StringWriter writer = new StringWriter();

        Map<String, String> map = new HashMap<>();
        map.put("foo", "bar");

        parser.serialize(map, null, writer);

        String result = writer.toString();
        Assertions.assertTrue(result.contains("\"foo\""));
        Assertions.assertTrue(result.contains("\"bar\""));

        StringWriter writer2 = new StringWriter();
        parser.serialize(null, null, writer2);
        Assertions.assertEquals("", writer2.toString());
    }

    @Test
    public void testSerialize_WithConfig() {
        JsonSerConfig config = JsonSerConfig.create().setPrettyFormat(true);

        Map<String, Object> map = new HashMap<>();
        map.put("key1", "value1");
        map.put("key2", "value2");

        String result = parser.serialize(map, config);
        Assertions.assertTrue(result.contains("\n"));
        Assertions.assertTrue(result.contains("  "));
    }

    @Test
    public void testSerialize_WrapRootValue() {
        JsonSerConfig config = JsonSerConfig.create().setWrapRootValue(true).setQuotePropName(true);

        Person person = new Person("Wrapped", 1);
        String json = parser.serialize(person, config);

        assertTrue(json.contains("\"Person\""));
        assertTrue(json.contains("\"name\""));
        assertTrue(json.contains("\"Wrapped\""));
    }

    @Test
    public void testSerialize_WrapRootValue_NoQuotePropName() {
        JsonSerConfig config = JsonSerConfig.create().setWrapRootValue(true).setQuotePropName(false);

        Person person = new Person("NoQuote", 3);
        String json = parser.serialize(person, config);

        assertTrue(json.contains("Person"));
        assertTrue(json.contains("NoQuote"));
    }

    @Test
    public void testSerialize_WrapRootValue_PrettyFormat() {
        JsonSerConfig config = JsonSerConfig.create().setWrapRootValue(true).setPrettyFormat(true).setQuotePropName(true);

        Person person = new Person("WrappedPretty", 2);
        String json = parser.serialize(person, config);

        assertTrue(json.contains("\n"));
        assertTrue(json.contains("\"Person\""));
        assertTrue(json.contains("\"WrappedPretty\""));
    }

    @Test
    public void testSerialize_WriteDatasetAsRows() {
        List<String> columnNames = Arrays.asList("col1", "col2");
        List<List<Object>> columnList = new ArrayList<>();
        columnList.add(Arrays.asList("a", "b"));
        columnList.add(Arrays.asList(1, 2));

        Dataset ds = N.newDataset(columnNames, columnList);
        JsonSerConfig config = JsonSerConfig.create().setWriteDatasetAsRows(true);

        String json = parser.serialize(ds, config);
        assertNotNull(json);

        Dataset ds2 = parser.deserialize(json, null, Dataset.class);
        assertEquals(ds, ds2);
    }

    // writeNullToEmpty covers collection/map/charSequence/other null-value rendering
    @Test
    public void testSerialize_WriteNullToEmpty_BeanProperties() {
        // Exclusion.NONE keeps null properties so the writeNullToEmpty branch is exercised.
        JsonSerConfig config = JsonSerConfig.create().setWriteNullToEmpty(true).setExclusion(Exclusion.NONE);

        TestBean bean = new TestBean();
        bean.setName(null);
        bean.setTags(null);
        bean.setMetadata(null);

        String json = parser.serialize(bean, config);

        // null String -> "", null collection -> [], null map -> {}
        assertTrue(json.contains("\"name\": \"\""));
        assertTrue(json.contains("\"tags\": []"));
        assertTrue(json.contains("\"metadata\": {}"));
    }

    @Test
    public void testSerializeArray() {
        int[] array = { 1, 2, 3 };
        String json = parser.serialize(array);

        assertEquals("[1, 2, 3]", json);
    }

    @Test
    public void testSerializeArrayToOutputStream_bracketRootValueFalse() {
        // regression: serializable arrays/collections with bracketRootValue=false were written to the
        // BufferedJsonWriter's internal OutputStreamWriter but never flushed to the underlying
        // OutputStream -> total silent data loss. The String overload (source of truth) always worked.
        final JsonSerConfig config = new JsonSerConfig().setBracketRootValue(false);

        final String[] strArray = { "a", "b" };
        final String expectedStr = parser.serialize(strArray, config);
        final ByteArrayOutputStream os1 = new ByteArrayOutputStream();
        parser.serialize(strArray, config, os1);
        assertEquals(expectedStr, new String(os1.toByteArray()));
        assertTrue(os1.size() > 0);

        final int[] intArray = { 1, 2, 3 };
        final String expectedInt = parser.serialize(intArray, config);
        final ByteArrayOutputStream os2 = new ByteArrayOutputStream();
        parser.serialize(intArray, config, os2);
        assertEquals(expectedInt, new String(os2.toByteArray()));
        assertTrue(os2.size() > 0);
    }

    @Test
    public void testSerializeCollection() {
        List<Integer> list = Arrays.asList(1, 2, 3, 4, 5);
        String json = parser.serialize(list);

        assertEquals("[1, 2, 3, 4, 5]", json);
    }

    @Test
    public void testSerializeDataset() {
        List<String> columnNames = Arrays.asList("col1", "col2", "col3");
        List<List<Object>> columnList = new ArrayList<>();
        columnList.add(Arrays.asList("a", "b", "c"));
        columnList.add(Arrays.asList(1, 2, 3));

        Dataset ds = N.newDataset(columnNames, columnList);
        String json = parser.serialize(ds);

        assertTrue(json.contains("columnNames"));
        assertTrue(json.contains("columns"));

        Dataset ds2 = parser.deserialize(json, Dataset.class);
        assertEquals(ds, ds2);
    }

    @Test
    public void testSerializeDataset_2() {
        List<String> columnNames = Arrays.asList("col1", "col2", "col3");
        List<List<Object>> columnList = new ArrayList<>();
        columnList.add(Arrays.asList("a", "b", "c"));
        columnList.add(Arrays.asList(1, 2, 3));

        Dataset ds = N.newDataset(columnNames, columnList);
        ds.freeze();
        String json = parser.serialize(ds, JsonSerConfig.create().setWriteColumnType(true).setPrettyFormat(true).setQuotePropName(true));

        assertTrue(json.contains("columnNames"));
        assertTrue(json.contains("columns"));

        Dataset ds2 = parser.deserialize(json, Dataset.class);
        assertEquals(ds, ds2);
    }

    @Test
    public void testSerializeEntityId() {
        Seid entityId = Seid.of("TestId");
        entityId.set("id", 123);
        entityId.set("type", "test");

        String json = parser.serialize(entityId);
        assertTrue(json.contains("TestId"));
        assertTrue(json.contains("\"id\": 123"));
    }

    @Test
    public void testSerializeEntityIdWithNullValue() {
        Seid entityId = Seid.of("TestId");
        entityId.set("id", 123);
        entityId.set("type", null);

        String json = parser.serialize(entityId);
        assertTrue(json.contains("TestId"));
        assertTrue(json.contains("\"type\": null"), json);
    }

    @Test
    public void testSerializeMap() {
        Map<String, Integer> map = new LinkedHashMap<>();
        map.put("one", 1);
        map.put("two", 2);

        String json = parser.serialize(map);
        assertEquals("{\"one\": 1, \"two\": 2}", json);
    }

    @Test
    public void testSerializeMapEntity() {
        MapEntity entity = new MapEntity("TestEntity");
        entity.set("prop1", "value1");
        entity.set("prop2", 123);

        String json = parser.serialize(entity);
        assertTrue(json.contains("TestEntity"));
        assertTrue(json.contains("prop1"));
        assertTrue(json.contains("value1"));
    }

    @Test
    public void testSerializeMapEntity_NestedCollections() {
        MapEntity entity = new MapEntity("NestedEntity");
        entity.set("values", Arrays.asList("a", "b"));
        entity.set("config", N.asMap("enabled", true, "level", 2));

        String json = parser.serialize(entity);
        MapEntity parsed = parser.deserialize(json, MapEntity.class);

        assertTrue(json.contains("\"values\""));
        assertEquals(entity, parsed);
    }

    @Test
    public void testSerializeMapEntityWithNullValue() {
        MapEntity entity = new MapEntity("TestEntity");
        entity.set("prop1", "value1");
        entity.set("prop2", null);

        String json = parser.serialize(entity);
        assertTrue(json.contains("TestEntity"));
        assertTrue(json.contains("value1"));
        assertTrue(json.contains("\"prop2\": null"), json);
    }

    @Test
    public void testSerializeNull() {
        String result = parser.serialize(null);
        assertEquals("", result);
    }

    @Test
    public void testSerializeObject() {
        Person person = new Person("Jane", 25);
        String json = parser.serialize(person);

        assertTrue(json.contains("\"name\": \"Jane\""));
        assertTrue(json.contains("\"age\": 25"));
    }

    @Test
    public void testSerializeSheet() {
        List<String> rowKeys = Arrays.asList("R1", "R2", "R3");
        List<String> columnKeys = Arrays.asList("C1", "C2", "C3");
        Integer[][] data = { { 1, 2, 3 }, { 4, 5, 6 }, { 7, 8, 9 } };
        Sheet<String, String, Integer> sheet = new Sheet<>(rowKeys, columnKeys, data);

        sheet.println();

        sheet.freeze();
        String json = parser.serialize(sheet,
                JsonSerConfig.create().setWriteColumnType(true).setWriteRowColumnKeyType(true).setPrettyFormat(true).setQuotePropName(true));

        Sheet<String, String, Integer> sheet2 = parser.deserialize(json, Sheet.class);
        assertEquals(sheet, sheet2);
        assertTrue(sheet2.isFrozen());
    }

    @Test
    public void testSerializeSheetWithNumericColumnKeys() {
        List<String> rowKeys = Arrays.asList("R1", "R2");
        List<Integer> columnKeys = Arrays.asList(1, 2);
        Integer[][] data = { { 10, 20 }, { 30, 40 } };
        Sheet<String, Integer, Integer> sheet = new Sheet<>(rowKeys, columnKeys, data);

        sheet.freeze();
        String json = parser.serialize(sheet, JsonSerConfig.create().setWriteColumnType(true).setWriteRowColumnKeyType(true).setQuotePropName(true));

        assertTrue(json.contains("\"columnKeyType\""));

        Sheet<String, Integer, Integer> sheet2 = parser.deserialize(json, Sheet.class);
        assertEquals(sheet, sheet2);
        assertTrue(sheet2.isFrozen());
    }

    @Test
    public void testSerializeToFile() throws IOException {
        Person person = new Person("Bob", 35);
        File file = tempDir.resolve("person.json").toFile();

        parser.serialize(person, null, file);

        assertTrue(file.exists());
        String content = IOUtil.readAllToString(file);
        assertTrue(content.contains("\"name\": \"Bob\""));
    }

    @Test
    public void testSerializeToOutputStream() throws IOException {
        Person person = new Person("Alice", 28);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();

        parser.serialize(person, null, baos);

        String json = baos.toString();
        assertTrue(json.contains("\"name\": \"Alice\""));
    }

    @Test
    public void testSerializeToWriter() throws IOException {
        Person person = new Person("Charlie", 40);
        StringWriter writer = new StringWriter();

        parser.serialize(person, null, writer);

        String json = writer.toString();
        assertTrue(json.contains("\"name\": \"Charlie\""));
    }

    @Test
    public void testSerializeToWriter_IOException() {
        Writer writer = new Writer() {
            @Override
            public void write(char[] cbuf, int off, int len) throws IOException {
                throw new IOException("boom");
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };

        UncheckedIOException exception = Assertions.assertThrows(UncheckedIOException.class, () -> parser.serialize(Map.of("a", 1), null, writer));

        assertEquals("boom", exception.getCause().getMessage());
    }

    @Test
    public void testSerializeWithNullHandling() {
        Map<String, Object> map = new HashMap<>();
        map.put("string", null);
        map.put("number", null);
        map.put("boolean", null);

        JsonSerConfig config = JsonSerConfig.create().setWriteNullStringAsEmpty(true).setWriteNullNumberAsZero(true).setWriteNullBooleanAsFalse(true);

        String json = parser.serialize(map, config);
        assertTrue(json.contains("\"string\": null"));
        assertTrue(json.contains("\"number\": null"));
        assertTrue(json.contains("\"boolean\": null"));
    }

    // G122: unchanged - a top-level scalar is still written as its raw text and the configuration does not apply to it.
    @Test
    public void testSerialize_topLevelScalarStillRawText() {
        assertEquals("abc", N.toJson("abc"));
        assertEquals("a\"b", N.toJson("a\"b"));
        assertEquals("1", N.toJson(1L, JsonSerConfig.create().setWriteLongAsString(true)));
        assertEquals("\"", N.toJson(com.landawn.abacus.util.u.OptionalChar.of('"')));
    }

    @Test
    @SuppressWarnings("deprecation")
    public void testSingleQuotedStreamEscapingAcrossBufferBoundaries() throws IOException {
        final JsonParser parser = ParserFactory.createJsonParser();
        final String text = "'\\\n\"".repeat(10000) + "'";
        final JsonSerConfig config = JsonSerConfig.create().setStringQuotation('\'');

        for (final String typeName : new String[] { "Reader", "InputStream", "AsciiStream", "ClobAsciiStream" }) {
            final Type<Object> type = Type.of(typeName);
            final Object value = typeName.equals("Reader") ? new StringReader(text)
                    : new ByteArrayInputStream(text.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            final StringWriter output = new StringWriter();
            final com.landawn.abacus.util.BufferedJsonWriter writer = com.landawn.abacus.util.Objectory.createBufferedJsonWriter(output);
            try {
                type.serializeTo(writer, value, config);
                writer.flush();
                assertArrayEquals(new String[] { text }, parser.deserialize("[" + output + "]", String[].class), typeName);
            } finally {
                com.landawn.abacus.util.Objectory.recycle(writer);
            }
        }
    }

    @Test
    @SuppressWarnings("deprecation")
    public void testSingleQuotedStringsEscapeApostrophes() throws IOException {
        final JsonParser parser = ParserFactory.createJsonParser();
        final JsonSerConfig config = JsonSerConfig.create().setStringQuotation('\'');
        final String text = "'can't'\\\n\"''";

        for (final Object value : new Object[] { text, new StringBuilder(text), new StringBuffer(text) }) {
            final String encoded = parser.serialize(List.of(value), config);
            assertArrayEquals(new String[] { text }, parser.deserialize(encoded, String[].class));
        }

        final String encodedMap = parser.serialize(Map.of("message", text), config);
        assertEquals(text, parser.deserialize(encodedMap, Map.class).get("message"));

        for (final String typeName : new String[] { "Reader", "InputStream", "AsciiStream", "ClobAsciiStream" }) {
            final Type<Object> type = Type.of(typeName);
            final Object value = typeName.equals("Reader") ? new StringReader(text)
                    : new ByteArrayInputStream(text.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            final StringWriter output = new StringWriter();
            final com.landawn.abacus.util.BufferedJsonWriter writer = com.landawn.abacus.util.Objectory.createBufferedJsonWriter(output);

            try {
                type.serializeTo(writer, value, config);
                writer.flush();
                assertArrayEquals(new String[] { text }, parser.deserialize("[" + output + "]", String[].class), typeName);
            } finally {
                com.landawn.abacus.util.Objectory.recycle(writer);
            }
        }
    }

    @Test
    public void testSpecialCases_CircularReference() {
        JsonSerConfig config = JsonSerConfig.create().setCircularReferenceSupported(true);

        Map<String, Object> map = new HashMap<>();
        map.put("self", map);

        String result = parser.serialize(map, config);
        Assertions.assertNotNull(result);
        Assertions.assertTrue(result.contains("\"self\": "));
    }

    @Test
    public void testSpecialCases_Dataset() {
        List<String> columnNames = Arrays.asList("col1", "col2");
        List<List<Object>> columns = new ArrayList<>();
        columns.add(Arrays.asList("a", "b", "c"));
        columns.add(Arrays.asList(1, 2, 3));

        Dataset dataset = new RowDataset(columnNames, columns);

        String serialized = parser.serialize(dataset);
        Assertions.assertNotNull(serialized);
        Assertions.assertTrue(serialized.contains("columnNames"));
        Assertions.assertTrue(serialized.contains("columns"));

        Dataset deserialized = parser.deserialize(serialized, null, Dataset.class);
        Assertions.assertNotNull(deserialized);
        Assertions.assertEquals(2, deserialized.columnNames().size());
        Assertions.assertEquals(3, deserialized.size());
    }

    @Test
    public void testSpecialCases_EmptyAndNull() {
        JsonDeserConfig readConfig = JsonDeserConfig.create().setReadNullToEmpty(true);
        JsonSerConfig writeConfig = JsonSerConfig.create().setWriteNullToEmpty(true);

        List<String> list1 = parser.deserialize("", readConfig, List.class);
        Assertions.assertNotNull(list1);
        Assertions.assertTrue(list1.isEmpty());

        Map<String, Object> map1 = parser.deserialize((String) null, readConfig, Map.class);
        Assertions.assertNotNull(map1);
        Assertions.assertTrue(map1.isEmpty());

        Map<String, Object> mapWithNull = new HashMap<>();
        mapWithNull.put("nullValue", null);
        mapWithNull.put("normalValue", "test");

        String serialized = parser.serialize(mapWithNull, writeConfig);
        Assertions.assertNotNull(serialized);
    }

    @Test
    public void testSpecialCases_NestedStructures() {
        Map<String, Object> root = new HashMap<>();
        Map<String, Object> level1 = new HashMap<>();
        List<Map<String, Object>> level2 = new ArrayList<>();
        Map<String, Object> level3 = new HashMap<>();

        level3.put("deep", "value");
        level2.add(level3);
        level1.put("list", level2);
        root.put("nested", level1);

        String serialized = parser.serialize(root);
        Map<String, Object> deserialized = parser.deserialize(serialized, null, Map.class);

        Map<String, Object> nested = (Map<String, Object>) deserialized.get("nested");
        List<Map<String, Object>> list = (List<Map<String, Object>>) nested.get("list");
        Map<String, Object> item = list.get(0);

        Assertions.assertEquals("value", item.get("deep"));
    }

    @Test
    public void testSpecialValues() {
        String json = "{\"nullValue\":null,\"trueValue\":true,\"falseValue\":false}";
        Map<String, Object> map = parser.deserialize(json, null, Map.class);

        assertNull(map.get("nullValue"));
        assertEquals(true, map.get("trueValue"));
        assertEquals(false, map.get("falseValue"));
    }

    // stream

    // P7-01 (blocker): a document that ends with whitespace (every JSON file on disk ends with a newline) was
    // rejected with "Unexpected content after the root JSON value" on the Reader/InputStream/File overloads
    // and by stream(Reader/InputStream/File), because JsonStreamReader reported the stale buffer tail as text.
    @Test
    public void reviewFixes20260906_P7_01_readerInputStreamFileWithTrailingWhitespace() throws IOException {
        final String[] tails = { "\n", "\r\n", "   ", " \t\n", "\n\n" };

        for (final String tail : tails) {
            final String label = "tail=" + tail.replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");

            assertEquals(Map.of("a", 1), parser.deserialize(reviewFixes20260906_P7_reader("{\"a\":1}" + tail), Map.class), label);
            assertEquals(Map.of("a", 1), parser.deserialize(reviewFixes20260906_P7_inputStream("{\"a\":1}" + tail), Map.class), label);
            assertEquals(Map.of("a", 1), parser.deserialize(reviewFixes20260906_P7_file("p701_map.json", "{\"a\":1}" + tail), Map.class), label);

            assertEquals(Arrays.asList(1, 2), parser.deserialize(reviewFixes20260906_P7_reader("[1,2]" + tail), List.class), label);
            assertEquals(Arrays.asList(1, 2), parser.deserialize(reviewFixes20260906_P7_inputStream("[1,2]" + tail), List.class), label);
            assertEquals(Arrays.asList(1, 2), parser.deserialize(reviewFixes20260906_P7_file("p701_list.json", "[1,2]" + tail), List.class), label);
            assertArrayEquals(new int[] { 1, 2 }, parser.deserialize(reviewFixes20260906_P7_reader("[1,2]" + tail), int[].class), label);
            assertEquals(Arrays.asList(1, 2), parser.deserialize(reviewFixes20260906_P7_reader("[1,2]" + tail), Object.class), label);

            final Person person = parser.deserialize(reviewFixes20260906_P7_file("p701_person.json", "{\"name\":\"x\",\"age\":3}" + tail), Person.class);
            assertEquals(new Person("x", 3), person, label);
            assertEquals(new Person("x", 3), parser.deserialize(reviewFixes20260906_P7_reader("{\"name\":\"x\",\"age\":3}" + tail), Person.class), label);

            assertEquals(List.of(Map.of("a", 1)), parser.stream(reviewFixes20260906_P7_reader("[{\"a\":1}]" + tail), true, Type.of(Map.class)).toList(), label);
            assertEquals(List.of(Map.of("a", 1)), parser.stream(reviewFixes20260906_P7_inputStream("[{\"a\":1}]" + tail), true, Type.of(Map.class)).toList(),
                    label);
            assertEquals(List.of(Map.of("a", 1)),
                    parser.stream(reviewFixes20260906_P7_file("p701_stream.json", "[{\"a\":1}]" + tail), Type.of(Map.class)).toList(), label);
            assertEquals(List.of(), parser.deserialize(reviewFixes20260906_P7_reader("[]" + tail), List.class), label);
            assertEquals(Map.of(), parser.deserialize(reviewFixes20260906_P7_reader("{}" + tail), Map.class), label);
        }

        // the document without a trailing newline was never affected
        assertEquals(Map.of("a", 1), parser.deserialize(reviewFixes20260906_P7_file("p701_nonl.json", "{\"a\":1}"), Map.class));
    }

    // P2-01: stream() dropped the LAST element when it was an unquoted scalar or null, and silently accepted a
    // missing comma before it. Every case is asserted against deserialize() of the same document.
    @Test
    public void reviewFixes20260907_R1_P2_01_streamKeepsTheTrailingScalarElement() {
        final Type<Object> mapType = Type.of(Map.class);
        final Type<List<Object>> listOfMap = Type.of("List<Map<String, Object>>");

        for (final String json : new String[] { "[null]", "[null,null]", "[{\"a\":1},null]", "[null,{\"a\":1}]", "[{\"a\":1},null,{\"b\":2}]", "[ null ]",
                "[{\"a\":1},null,null]", "[]", "[{\"a\":1}]" }) {
            final List<Object> expected = parser.deserialize(json, listOfMap);
            assertEquals(expected, parser.stream(json, mapType).toList(), json);
            assertEquals(expected, parser.stream(new StringReader(json), true, mapType).toList(), json);
        }

        final Type<Object> listType = Type.of(List.class);
        for (final String json : new String[] { "[[1],null]", "[null,[1]]", "[[1],null,[2]]" }) {
            final List<Object> expected = parser.deserialize(json, Type.of("List<List<Object>>"));
            assertEquals(expected, parser.stream(json, listType).toList(), json);
            assertEquals(expected, parser.stream(new StringReader(json), true, listType).toList(), json);
        }

        // a missing comma before the trailing scalar is now rejected, exactly as deserialize rejects it
        for (final String json : new String[] { "[{\"a\":1} null]", "[{\"a\":1} {\"b\":2}]" }) {
            Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(json, listOfMap), json);
            Assertions.assertThrows(ParsingException.class, () -> parser.stream(json, mapType).toList(), json);
            Assertions.assertThrows(ParsingException.class, () -> parser.stream(new StringReader(json), true, mapType).toList(), json);
        }

        // trailing junk after a trailing scalar element still fails, and only once
        Assertions.assertThrows(ParsingException.class, () -> parser.stream("[{\"a\":1},null] x", mapType).toList());
        assertEquals(N.asList((Object) null), parser.stream("[null]\n", mapType).toList());

        // an exhausted stream stays exhausted
        try (Stream<Object> stream = parser.stream("[{\"a\":1},null]", mapType)) {
            final java.util.Iterator<Object> iter = stream.iterator();
            assertEquals(N.asMap("a", 1), iter.next());
            assertNull(iter.next());
            assertFalse(iter.hasNext());
            assertFalse(iter.hasNext());
        }
    }

    // P2-09 / P2-10: stream() ignored ignoreNullOrEmpty / readNullToEmpty for scalar and null elements, and
    // leaked the caller's source when the element type was rejected.
    @Test
    public void reviewFixes20260907_R1_P2_09_10_streamHonoursNullOptionsAndClosesOnRejectedType() {
        final Type<Object> mapType = Type.of(Map.class);
        final Type<List<Object>> listOfMap = Type.of("List<Map<String, Object>>");
        final JsonDeserConfig skipEmpty = JsonDeserConfig.create().setIgnoreNullOrEmpty(true);
        final JsonDeserConfig nullToEmpty = JsonDeserConfig.create().setReadNullToEmpty(true);

        for (final String json : new String[] { "[{\"a\":1},null]", "[null,{\"a\":1}]", "[null,null]", "[{},{\"a\":1}]", "[{},{}]",
                "[{\"a\":1},null,{\"b\":2}]" }) {
            assertEquals(parser.deserialize(json, skipEmpty, listOfMap), parser.stream(json, skipEmpty, mapType).toList(), json);
            assertEquals(parser.deserialize(json, nullToEmpty, listOfMap), parser.stream(json, nullToEmpty, mapType).toList(), json);
        }
        assertEquals(N.asList(N.asMap("a", 1)), parser.stream("[{\"a\":1},null]", skipEmpty, mapType).toList());
        assertEquals(N.asList(N.asMap("a", 1), new HashMap<>()), parser.stream("[{\"a\":1},null]", nullToEmpty, mapType).toList());

        final AtomicInteger closed = new AtomicInteger();
        final Reader reader = new StringReader("[1]") {
            @Override
            public void close() {
                closed.incrementAndGet();
                super.close();
            }
        };
        Assertions.assertThrows(IllegalArgumentException.class, () -> parser.stream(reader, true, Type.of(Integer.class)));
        assertEquals(1, closed.get());

        final AtomicInteger notClosed = new AtomicInteger();
        final Reader kept = new StringReader("[1]") {
            @Override
            public void close() {
                notClosed.incrementAndGet();
                super.close();
            }
        };
        Assertions.assertThrows(IllegalArgumentException.class, () -> parser.stream(kept, false, Type.of(Integer.class)));
        assertEquals(0, notClosed.get());
    }

    @Test
    public void testStream_CloseHandling() throws IOException {
        String json = "[[1,2],[3,4],[5,6]]";
        ByteArrayInputStream bais = new ByteArrayInputStream(json.getBytes());

        Stream<List<Integer>> stream = parser.stream(bais, true, null, Type.ofList(Integer.class));
        stream.toList();

        Assertions.assertTrue(bais.available() >= 0);

        StringReader reader = new StringReader("[[1,2],[3,4],[5,6]]");
        Stream<List<Integer>> stream2 = parser.stream(reader, false, null, Type.ofList(Integer.class));
        List<List<Integer>> result = stream2.toList();
        Assertions.assertEquals(3, result.size());
    }

    @Test
    public void testStream_ComplexTypes() {
        String json = "[{\"id\":1},{\"id\":2},{\"id\":3}]";

        Stream<Map<String, Integer>> stream = parser.stream(json, null, Type.ofMap(String.class, Integer.class));
        List<Map<String, Integer>> result = stream.toList();

        Assertions.assertEquals(3, result.size());
        Assertions.assertEquals(1, result.get(0).get("id"));
        Assertions.assertEquals(2, result.get(1).get("id"));
        Assertions.assertEquals(3, result.get(2).get("id"));
    }

    @Test
    public void testStream_FromFile() throws IOException {
        File file = tempDir.resolve("stream.json").toFile();
        Files.write(file.toPath(), "[[1,2],,[3,4],[5,6]]".getBytes());

        Stream<List<Integer>> stream = parser.stream(file, null, Type.ofList(Integer.class));
        int sum = stream.flatmap(Fn.identity()).reduce(0, Integer::sum);

        Assertions.assertEquals(21, sum);
    }

    @Test
    public void testStream_FromInputStream() throws IOException {
        String json = "[{\"name\":\"A\"},{\"name\":\"B\"}]";
        ByteArrayInputStream bais = new ByteArrayInputStream(json.getBytes());

        Stream<Map<String, String>> stream = parser.stream(bais, true, null, Type.ofMap(String.class, String.class));

        AtomicInteger count = new AtomicInteger(0);
        stream.forEach(m -> {
            count.incrementAndGet();
            Assertions.assertTrue(m.containsKey("name"));
        });

        Assertions.assertEquals(2, count.get());
    }

    @Test
    public void testStream_FromReader() throws IOException {
        String json = "[[1,2],[3,4],[5,6]]";
        StringReader reader = new StringReader(json);

        Stream<List<Integer>> stream = parser.stream(reader, true, null, Type.ofList(Integer.class));

        List<List<Integer>> result = stream.toList();
        Assertions.assertEquals(3, result.size());
        Assertions.assertEquals(2, result.get(0).size());
        Assertions.assertEquals(1, result.get(0).get(0));
        Assertions.assertEquals(6, result.get(2).get(1));
    }

    @Test
    public void testStream_FromString() {
        String json = "[[1,2],[3,4],[5,6]]";

        Stream<List<Integer>> stream = parser.stream(json, null, Type.ofList(Integer.class));
        List<List<Integer>> result = stream.toList();

        Assertions.assertEquals(3, result.size());
        Assertions.assertEquals(2, result.get(0).size());
        Assertions.assertEquals(1, result.get(0).get(0));
        Assertions.assertEquals(6, result.get(2).get(1));

        Stream<List<String>> stream2 = parser.stream("[]", null, Type.ofList(String.class));
        Assertions.assertEquals(0, stream2.count());

        Stream<List<String>> stream3 = parser.stream("", null, Type.ofList(String.class));
        Assertions.assertEquals(0, stream3.count());
    }

    // G007-01: a quoted element in stream() was handed to the Collection/array reader as if it were '[', which then swallowed the
    // following elements and the root's closing bracket: stream("[\"a\",\"b\"]", List<String>).first() -> [a, b] (one element), and
    // limit(2) of [["x"],"a","b"] -> [[x], [a, b]] silently. deserialize reads each quoted element as a scalar: [[a], [b]].
    @Test
    public void testStream_quotedElementIsReadAsScalarLikeDeserialize() {
        final Type<Object> listType = Type.of("List<String>");
        final Type<List<Object>> listOfList = Type.of("List<List<String>>");

        assertEquals(Arrays.asList("a"), parser.stream("[\"a\",\"b\"]", listType).first().get());
        assertEquals(Arrays.asList(Arrays.asList("x"), Arrays.asList("a")), parser.stream("[[\"x\"],\"a\",\"b\"]", listType).limit(2).toList());

        for (final String json : new String[] { "[\"a\",\"b\"]", "[[\"x\"],\"a\",\"b\"]", "['a','b']", "[\"a\",null]", "[null,\"a\"]", "[\"a\",[1]]",
                "[ \"x\" ]", "[\"a\",,\"b\"]" }) {
            final List<Object> expected = parser.deserialize(json, listOfList);
            assertEquals(expected, parser.stream(json, listType).toList(), json);
            assertEquals(expected, parser.stream(new StringReader(json), true, listType).toList(), json);
            assertEquals(expected, parser.stream(new ByteArrayInputStream(json.getBytes(java.nio.charset.StandardCharsets.UTF_8)), true, listType).toList(),
                    json);
        }

        // a quoted element for a Map element type is converted exactly as deserialize converts it
        assertEquals(parser.deserialize("[\"{\\\"a\\\":1}\"]", Type.of("List<Map<String, Object>>")),
                parser.stream("[\"{\\\"a\\\":1}\"]", Type.of("Map<String, Object>")).toList());

        // malformed documents around a quoted element are still rejected
        for (final String json : new String[] { "[\"a\"]]", "[\"a\" \"b\"]", "[\"a\" x]", "[x \"a\"]", "[\"a\"", "[\"a", "[\"a\"] x", "[\"a\":1]" }) {
            Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(json, listOfList), json);
            Assertions.assertThrows(ParsingException.class, () -> parser.stream(json, listType).toList(), json);
            Assertions.assertThrows(ParsingException.class, () -> parser.stream(new StringReader(json), true, listType).toList(), json);
        }
    }

    // G007-01: quoted elements under ARRAY and Set element types, and quoted empty elements under ignoreNullOrEmpty/readNullToEmpty,
    // stream exactly as deserialize reads them (before the fix each quoted element swallowed the rest of the array).
    @Test
    public void testStream_quotedElementUnderArraySetAndNullOrEmptyConfigs() {
        final JsonDeserConfig[] configs = { JsonDeserConfig.create(), JsonDeserConfig.create().setIgnoreNullOrEmpty(true),
                JsonDeserConfig.create().setReadNullToEmpty(true) };
        final String[][] typeNames = { { "String[]", "List<String[]>" }, { "Object[]", "List<Object[]>" }, { "Set<String>", "List<Set<String>>" } };

        for (final String[] typeName : typeNames) {
            final Type<Object> elementType = Type.of(typeName[0]);
            final Type<List<Object>> listType = Type.of(typeName[1]);

            for (final JsonDeserConfig config : configs) {
                for (final String json : new String[] { "[\"a\",\"b\"]", "[\"\",null,\"\"]", "['x', \"{\\\"k\\\":1}\"]" }) {
                    final String expected = g115Deep(parser.deserialize(json, config, listType));
                    final String message = typeName[0] + " " + json;

                    assertEquals(expected, g115Deep(parser.stream(json, config, elementType).toList()), message);
                    assertEquals(expected, g115Deep(parser.stream(new StringReader(json), true, config, elementType).toList()), message);
                }
            }
        }

        assertEquals("[a]", Arrays.toString((Object[]) parser.stream("[\"a\",\"b\"]", Type.of("String[]")).first().get()));
        assertEquals("[[a], [b]]", g115Deep(parser.stream("[\"a\",\"b\"]", Type.of("String[]")).toList()));
    }

    // G007-01: a quoted JSON object under a bean element type is converted as deserialize converts it; a quoted empty element
    // is null, and dropped with ignoreNullOrEmpty (before the fix both streams threw ParsingException).
    @Test
    public void testStream_quotedElementUnderBeanElementType() {
        final String json = "[\"{\\\"name\\\":\\\"x\\\",\\\"age\\\":2}\",\"\"]";
        final Type<Person> personType = Type.of(Person.class);

        assertEquals(parser.deserialize(json, Type.of(new TypeReference<List<Person>>() {
        })), parser.stream(json, personType).toList());
        assertEquals(Arrays.asList(new Person("x", 2), null), parser.stream(json, personType).toList());
        assertEquals(Arrays.asList(new Person("x", 2)), parser.stream(json, JsonDeserConfig.create().setIgnoreNullOrEmpty(true), personType).toList());
    }

    @Test
    public void testStream_SingleScalarAndEmptyInnerArrays_NoSpuriousNulls() {
        // regression: after an element consuming exactly one token ([1] or []), the stream
        // iterator reused jr.lastToken() as its sentinel and injected spurious null elements
        Assertions.assertEquals(java.util.List.of(java.util.List.of(1), java.util.List.of(2)),
                parser.stream("[[1],[2]]", null, Type.of(java.util.List.class)).toList());
        Assertions.assertEquals(java.util.List.of(java.util.List.of(), java.util.List.of(1)),
                parser.stream("[[],[1]]", null, Type.of(java.util.List.class)).toList());
    }

    // Text after an EMPTY structured element and before the comma ([{} 1,{}], [{} null,{}]) is rejected by every stream
    // source like deserialize, instead of being dropped ([{}, {}]).
    @Test
    public void testStream_textAfterEmptyObjectBeforeCommaIsRejected() {
        final Type<Object> mapType = Type.of(Map.class);
        final Type<List<Object>> listOfMap = Type.of("List<Map<String, Object>>");

        for (final String json : new String[] { "[{} 1,{}]", "[{} null,{}]", "[[] 1,[]]" }) {
            Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(json, List.class), json);
            final Type<Object> elementType = json.startsWith("[[") ? Type.of(List.class) : mapType;
            Assertions.assertThrows(ParsingException.class, () -> parser.stream(json, elementType).toList(), json);
            Assertions.assertThrows(ParsingException.class, () -> parser.stream(new StringReader(json), true, elementType).toList(), json);
            Assertions.assertThrows(ParsingException.class,
                    () -> parser.stream(new ByteArrayInputStream(json.getBytes(java.nio.charset.StandardCharsets.UTF_8)), true, elementType).toList(), json);
        }

        assertEquals(parser.deserialize("[{} ,{}]", listOfMap), parser.stream("[{} ,{}]", mapType).toList());
        assertEquals(parser.deserialize("[{},{}]", listOfMap), parser.stream(new StringReader("[{},{}]"), true, mapType).toList());
    }

    // stream() rejects text between a structured element and the following comma ([{"a":1} x, {"b":2}]) like deserialize,
    // for the String, Reader and InputStream sources and with ignoreNullOrEmpty; well-formed separators stream as before.
    @Test
    public void testStream_textAfterStructuredElementBeforeCommaIsRejected() {
        final Type<Object> mapType = Type.of(Map.class);
        final Type<List<Object>> listOfMap = Type.of("List<Map<String, Object>>");
        final JsonDeserConfig ignoreNull = JsonDeserConfig.create().setIgnoreNullOrEmpty(true);

        for (final String json : new String[] { "[{\"a\":1} x, {\"b\":2}]", "[{\"a\":1} null, {\"b\":2}]", "[{\"a\":1} 2 ,{\"b\":2}]" }) {
            Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(json, listOfMap), json);
            Assertions.assertThrows(ParsingException.class, () -> parser.stream(json, mapType).toList(), json);
            Assertions.assertThrows(ParsingException.class, () -> parser.stream(json, ignoreNull, mapType).toList(), json);
            Assertions.assertThrows(ParsingException.class, () -> parser.stream(new StringReader(json), true, mapType).toList(), json);
            Assertions.assertThrows(ParsingException.class,
                    () -> parser.stream(new ByteArrayInputStream(json.getBytes(java.nio.charset.StandardCharsets.UTF_8)), true, mapType).toList(), json);
        }

        Assertions.assertThrows(ParsingException.class, () -> parser.stream("[[1] 2, [3]]", Type.of(List.class)).toList());

        for (final String json : new String[] { "[{\"a\":1} , {\"b\":2}]", "[{\"a\":1}\n,\t{\"b\":2}]", "[{\"a\":1},null,{\"b\":2}]",
                "[{\"a\":1},,{\"b\":2}]" }) {
            assertEquals(parser.deserialize(json, listOfMap), parser.stream(json, mapType).toList(), json);
            assertEquals(parser.deserialize(json, listOfMap), parser.stream(new StringReader(json), true, mapType).toList(), json);
            assertEquals(parser.deserialize(json, ignoreNull, listOfMap), parser.stream(json, ignoreNull, mapType).toList(), json);
        }

        assertEquals(Arrays.asList(Arrays.asList(1), Arrays.asList(3)), parser.stream("[[1] ,[3]]", Type.of("List<Integer>")).toList());
    }

    // G007-01: stream() silently dropped unquoted text directly before a structured element ([1 {"a":1}] -> [{a=1}])
    // while deserialize() of the same document rejects the missing comma.
    @Test
    public void testStream_textBeforeStructuredElementIsRejected() {
        final Type<Object> mapType = Type.of(Map.class);
        final Type<List<Object>> listOfMap = Type.of("List<Map<String, Object>>");

        for (final String json : new String[] { "[1 {\"a\":1}]", "[{\"a\":1}, 2 {\"b\":2}]", "[x {\"a\":1}]", "[null {\"a\":1}]" }) {
            Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(json, listOfMap), json);
            Assertions.assertThrows(ParsingException.class, () -> parser.stream(json, mapType).toList(), json);
            Assertions.assertThrows(ParsingException.class, () -> parser.stream(new StringReader(json), true, mapType).toList(), json);
        }

        Assertions.assertThrows(ParsingException.class, () -> parser.stream("[x [1]]", Type.of(List.class)).toList());

        // well-formed documents are unaffected, including whitespace before an element
        for (final String json : new String[] { "[ {\"a\":1} , {\"b\":2} ]", "[null, {\"a\":1}]", "[{\"a\":1},null,{\"b\":2}]", "[,{\"a\":1}]" }) {
            assertEquals(parser.deserialize(json, listOfMap), parser.stream(json, mapType).toList(), json);
            assertEquals(parser.deserialize(json, listOfMap), parser.stream(new StringReader(json), true, mapType).toList(), json);
        }
    }

    // G145 (documented): stream(..) returns before any element is read, so an element class that cannot be instantiated fails
    // when the stream is consumed, and an empty array never does.
    @Test
    public void testStream_uninstantiableElementClassFailsOnConsumption() {
        final java.util.stream.Stream<?> stream = parser.stream("[[1, 2]]", null, Type.of(G145NoDefaultList.class)).toJdkStream();
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, stream::toList);
        org.junit.jupiter.api.Assertions.assertEquals(0, parser.stream("[]", null, Type.of(G145NoDefaultList.class)).count());
    }

    @Test
    public void testStream_UnsupportedNonArray_Throws() {
        // A bean-typed stream over object JSON: only Collection/Array JSON supported by stream methods.
        Assertions.assertThrows(Exception.class, () -> parser.stream("{\"a\":1}", null, Type.of(StringBuilder.class)).toList());
    }

    @Test
    public void testStreamFromFile() throws IOException {
        String json = "[{\"name\": \"X\",\"age\":10},{\"name\": \"Y\",\"age\":20}]";
        File file = tempDir.resolve("stream.json").toFile();
        IOUtil.write(json, file);

        List<Person> people = parser.stream(file, null, Type.of(Person.class)).toList();

        assertEquals(2, people.size());
        assertEquals("X", people.get(0).getName());
        assertEquals("Y", people.get(1).getName());
    }

    @Test
    public void testStreamFromInputStream() throws IOException {
        String json = "[{\"name\": \"M\",\"age\":15},{\"name\": \"N\",\"age\":25}]";
        ByteArrayInputStream bais = new ByteArrayInputStream(json.getBytes());

        List<Person> people = parser.stream(bais, true, null, Type.of(Person.class)).toList();

        assertEquals(2, people.size());
        assertEquals("M", people.get(0).getName());
        assertEquals("N", people.get(1).getName());
    }

    @Test
    public void testStreamFromReader() throws IOException {
        String json = "[{\"name\": \"P\",\"age\":30},{\"name\": \"Q\",\"age\":40}]";
        StringReader reader = new StringReader(json);

        List<Person> people = parser.stream(reader, true, null, Type.of(Person.class)).toList();

        assertEquals(2, people.size());
        assertEquals("P", people.get(0).getName());
        assertEquals("Q", people.get(1).getName());
    }

    @Test
    public void testStreamFromString() {
        String json = "[{\"name\": \"A\",\"age\":1},{\"name\": \"B\",\"age\":2},{\"name\": \"C\",\"age\":3}]";

        List<Person> people = parser.stream(json, null, Type.of(Person.class)).toList();

        assertEquals(3, people.size());
        assertEquals("A", people.get(0).getName());
        assertEquals("B", people.get(1).getName());
        assertEquals("C", people.get(2).getName());
    }

    @Test
    public void testStreamNullFileSourceMessageNamesSource() {
        final JsonParserImpl impl = new JsonParserImpl();
        final IllegalArgumentException e = Assertions.assertThrows(IllegalArgumentException.class, () -> impl.stream((File) null, null, Type.of(Map.class)));
        assertTrue(e.getMessage().contains("source"), e.getMessage());
    }

    @Test
    public void testStreamNullInputStreamSourceMessageNamesSource() {
        final JsonParserImpl impl = new JsonParserImpl();
        final IllegalArgumentException e = Assertions.assertThrows(IllegalArgumentException.class,
                () -> impl.stream((InputStream) null, true, null, Type.of(Map.class)));
        assertTrue(e.getMessage().contains("source"), e.getMessage());
    }

    @Test
    public void testStreamRejectsNullElementType() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> parser.stream("[]", null, (Type<Object>) null));
    }

    @Test
    public void testStreamRejectsUnquotedScalarRootWithParsingExceptionAndObjectOrQuotedRootWithUnsupportedOperation() {
        final JsonParser jsonParser = ParserFactory.createJsonParser();
        final Type<Map<String, Object>> elementType = Type.of("Map<String, Object>");

        for (final String json : new String[] { "123", "null", "abc" }) {
            Assertions.assertThrows(ParsingException.class, () -> jsonParser.stream(json, null, elementType), json);
            Assertions.assertThrows(ParsingException.class, () -> jsonParser.stream(new StringReader(json), true, null, elementType), json);
        }

        for (final String json : new String[] { "{\"a\":1}", "\"abc\"" }) {
            Assertions.assertThrows(UnsupportedOperationException.class, () -> jsonParser.stream(json, null, elementType), json);
            Assertions.assertThrows(UnsupportedOperationException.class, () -> jsonParser.stream(new StringReader(json), true, null, elementType), json);
        }
    }

    @Test
    public void testStreamRequiresSeparatorsClosingBracketAndEndOfInput() {
        Assertions.assertThrows(ParsingException.class, () -> parser.stream("garbage", null, Type.of(java.util.List.class)).toList());
        Assertions.assertThrows(ParsingException.class, () -> parser.stream("[[1]] trailing", null, Type.of(java.util.List.class)).toList());
        Assertions.assertThrows(ParsingException.class, () -> parser.stream("[[1]", null, Type.of(java.util.List.class)).toList());
        Assertions.assertThrows(ParsingException.class, () -> parser.stream("[[1] [2]]", null, Type.of(java.util.List.class)).toList());
    }

    // G122: N.toJson of a primitive list equals N.toJson of its toArray() - default, pretty and writeLongAsString configs.
    @Test
    public void testToJson_primitiveListEqualsToArray() {
        final com.landawn.abacus.util.PrimitiveList<?, ?, ?>[] lists = { com.landawn.abacus.util.BooleanList.of(true, false),
                com.landawn.abacus.util.CharList.of('a', '"', '\'', '\\'), com.landawn.abacus.util.ByteList.of((byte) 1, (byte) -2),
                com.landawn.abacus.util.ShortList.of((short) 1, (short) -2), com.landawn.abacus.util.IntList.of(1, -2, Integer.MIN_VALUE),
                com.landawn.abacus.util.LongList.of(1L, Long.MIN_VALUE), com.landawn.abacus.util.FloatList.of(1.5f, -0.0f, Float.NaN),
                com.landawn.abacus.util.DoubleList.of(1.5d, -2d, Double.POSITIVE_INFINITY), com.landawn.abacus.util.IntList.of() };
        final JsonSerConfig longAsString = JsonSerConfig.create().setWriteLongAsString(true);

        for (final com.landawn.abacus.util.PrimitiveList<?, ?, ?> list : lists) {
            final Object array = list.toArray();
            final String name = list.getClass().getSimpleName();
            assertEquals(N.toJson(array), N.toJson(list), name);
            assertEquals(N.toJson(array, true), N.toJson(list, true), name);
            assertEquals(N.toJson(array, longAsString), N.toJson(list, longAsString), name);
        }
    }

    @Test
    public void testUnsupportedTypes() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            parser.stream("[1,2,3]", null, Type.of(StringBuilder.class));
        });
    }

    // G03-03: readValue tests the null literal of wrapper and single-value slots with the shared Object type (no per-token
    // type lookup); the null literal, values and the Reader path are pinned for every wrapper kind.
    @Test
    public void testReadValue_nullLiteralInWrapperSlots_pins() {
        final Type<List<?>> optionalType = Type.of("List<Optional<Integer>>");
        final List<?> fromString = parser.deserialize("[null, 1, null, 2]", optionalType);
        final List<?> fromReader = parser.deserialize(new StringReader("[null, 1, null, 2]"), null, optionalType);

        for (final List<?> list : List.of(fromString, fromReader)) {
            assertEquals("[Optional.empty, Optional[1], Optional.empty, Optional[2]]", String.valueOf(list));
            assertEquals(list.get(0).getClass(), list.get(1).getClass());
        }

        assertEquals(List.of(java.util.Optional.empty(), java.util.Optional.of(3L)),
                parser.deserialize("[null, 3]", Type.of("List<java.util.Optional<Long>>")));
        assertEquals("[Nullable.empty, Nullable[4]]", String.valueOf((Object) parser.deserialize("[null, 4]", Type.of("List<Nullable<Integer>>"))));

        final List<com.landawn.abacus.util.Holder<Integer>> holders = parser.deserialize("[null, 5]", Type.of("List<Holder<Integer>>"));
        assertEquals(2, holders.size());
        Assertions.assertNull(holders.get(0));
        assertEquals(Integer.valueOf(5), holders.get(1).value());

        final Map<String, ?> map = parser.deserialize("{\"a\": null, \"b\": 6}", Type.of("Map<String, Optional<Integer>>"));
        assertEquals("Optional.empty", String.valueOf(map.get("a")));
        assertEquals("Optional[6]", String.valueOf(map.get("b")));

        // a single-value slot (a class without a dedicated Type) keeps the null literal as null on both paths
        assertEquals(java.util.Arrays.asList(null, null), parser.deserialize("[null, null]", Type.of("List<Runnable>")));
        assertEquals(java.util.Arrays.asList(null, null), parser.deserialize(new StringReader("[null, null]"), null, Type.of("List<Runnable>")));

        // readNullToEmpty leaves a wrapper slot's null literal as the empty wrapper
        assertEquals("[Optional.empty, Optional[7]]",
                String.valueOf((Object) parser.deserialize("[null, 7]", JsonDeserConfig.create().setReadNullToEmpty(true), optionalType)));
    }

    @Test
    public void testWriteDataset_ColumnNameWithQuoteIsEscaped() {
        // regression: Dataset/Sheet/MapEntity/EntityId names were written unescaped -> invalid JSON
        final com.landawn.abacus.util.Dataset ds = com.landawn.abacus.util.Dataset.rows(java.util.List.of("a\"b"), new Object[][] { { 1 }, { 2 } });
        final String json = parser.serialize(ds);

        Assertions.assertTrue(json.contains("\"a\\\"b\": [1, 2]"), json);
        Assertions.assertEquals(ds, parser.deserialize(json, com.landawn.abacus.util.Dataset.class));
    }

    private JsonParserImpl parser;

    @TempDir
    Path tempDir;

    @BeforeEach
    public void setUp() {
        parser = new JsonParserImpl();
    }

    @Data
    public static class Person {
        private String name;
        private int age;

        public Person() {
        }

        public Person(String name, int age) {
            this.name = name;
            this.age = age;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public int getAge() {
            return age;
        }

        public void setAge(int age) {
            this.age = age;
        }
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class TestBean {
        private String name;
        private int value;
        private boolean active;
        private List<String> tags;
        private Map<String, Object> metadata;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public int getValue() {
            return value;
        }

        public void setValue(int value) {
            this.value = value;
        }

        public boolean isActive() {
            return active;
        }

        public void setActive(boolean active) {
            this.active = active;
        }

        public List<String> getTags() {
            return tags;
        }

        public void setTags(List<String> tags) {
            this.tags = tags;
        }

        public Map<String, Object> getMetadata() {
            return metadata;
        }

        public void setMetadata(Map<String, Object> metadata) {
            this.metadata = metadata;
        }
    }

    public static class ParameterizedBean<A, B, C, K, V> {
        private A a;
        private B[] b;
        private List<C> cList;
        private List<Map<K, V>> mapList;
        private String name;
        private B[][] bb;
        private Map<List<K[]>, List<B[][]>> map2;
        private Map<List<String[]>, B[][]> map3;
        private Map<List<B[][]>, Byte> map4;

        public A getA() {
            return a;
        }

        public void setA(A a) {
            this.a = a;
        }

        public B[] getB() {
            return b;
        }

        public void setB(B[] b) {
            this.b = b;
        }

        public List<C> getCList() {
            return cList;
        }

        public void setCList(List<C> cList) {
            this.cList = cList;
        }

        public List<Map<K, V>> getMapList() {
            return mapList;
        }

        public void setMapList(List<Map<K, V>> mapList) {
            this.mapList = mapList;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public B[][] getBb() {
            return bb;
        }

        public void setBb(B[][] bb) {
            this.bb = bb;
        }

        public Map<List<K[]>, List<B[][]>> getMap2() {
            return map2;
        }

        public void setMap2(Map<List<K[]>, List<B[][]>> map2) {
            this.map2 = map2;
        }

        public Map<List<String[]>, B[][]> getMap3() {
            return map3;
        }

        public void setMap3(Map<List<String[]>, B[][]> map3) {
            this.map3 = map3;
        }

        public Map<List<B[][]>, Byte> getMap4() {
            return map4;
        }

        public void setMap4(Map<List<B[][]>, Byte> map4) {
            this.map4 = map4;
        }
    }

    private static void assertParameterizedBeanTypes(String json, ParameterizedBean<Integer, String, Double, Byte, Short> ret) {
        assertEquals(json, N.toJson(ret));
        assertEquals(ParameterizedBean.class, ret.getClass());
        assertEquals(Integer.class, ret.getA().getClass());
        assertEquals(String[].class, ret.getB().getClass());
        assertEquals(Double.class, ret.getCList().get(0).getClass());
        assertEquals(Byte.class, ret.getMapList().get(0).entrySet().iterator().next().getKey().getClass());
        assertEquals(Short.class, ret.getMapList().get(0).entrySet().iterator().next().getValue().getClass());
        assertEquals(String[][].class, ret.getBb().getClass());
        assertEquals(Byte[].class, ret.getMap2().entrySet().iterator().next().getKey().get(0).getClass());
        assertEquals(String[][].class, ret.getMap2().entrySet().iterator().next().getValue().get(0).getClass());
        assertEquals(String[].class, ret.getMap3().entrySet().iterator().next().getKey().get(0).getClass());
        assertEquals(String[][].class, ret.getMap3().entrySet().iterator().next().getValue().getClass());
        assertEquals(String[][].class, ret.getMap4().entrySet().iterator().next().getKey().get(0).getClass());
        assertEquals(Byte.class, ret.getMap4().entrySet().iterator().next().getValue().getClass());
    }

    private static String nestedBudgetJson(final int shape, final int depth, final String leaf) {
        final StringBuilder json = new StringBuilder();
        for (int level = 0; level < depth; level++) {
            json.append(shape == 0 || shape == 2 && level % 2 == 0 ? "{\"a\":" : "[");
        }
        json.append(leaf);
        for (int level = depth - 1; level >= 0; level--) {
            json.append(shape == 0 || shape == 2 && level % 2 == 0 ? '}' : ']');
        }
        return json.toString();
    }

    // Review fixes 2026-09-06, P7 (JsonStreamReader/JsonStringReader): end-to-end cases.
    private static Reader reviewFixes20260906_P7_reader(final String json) {
        return new StringReader(json);
    }

    private static java.io.InputStream reviewFixes20260906_P7_inputStream(final String json) {
        return new ByteArrayInputStream(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private File reviewFixes20260906_P7_file(final String name, final String content) throws IOException {
        final File file = tempDir.resolve(name).toFile();
        Files.write(file.toPath(), content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return file;
    }

    public static class RawWrapperBean {
        @com.landawn.abacus.annotation.JsonXmlField(isJsonRawValue = true)
        public Object raw;
    }

    public static final class RawValues {
        @com.landawn.abacus.annotation.JsonXmlValue
        private final List<Object> payload;

        private RawValues(final List<Object> payload) {
            this.payload = payload;
        }

        @com.landawn.abacus.annotation.JsonXmlCreator
        public static RawValues of(final List<Object> payload) {
            return new RawValues(payload);
        }
    }

    private static final class RawCustomValue {
        private int hits;
        private IllegalStateException failure;
    }

    @Data
    public static class ReviewFixes20260906_RawBean {
        private String name = "n";
        @com.landawn.abacus.annotation.JsonXmlField(isJsonRawValue = true)
        private Map<String, Object> meta = new LinkedHashMap<>();
    }

    @Data
    public static class ReviewFixes20260906_RawScalars {
        @com.landawn.abacus.annotation.JsonXmlField(isJsonRawValue = true)
        private String json = "{\"k\":\"v\\\"q\\n\"}";
        @com.landawn.abacus.annotation.JsonXmlField(isJsonRawValue = true)
        private Integer i = 42;
        @com.landawn.abacus.annotation.JsonXmlField(isJsonRawValue = true)
        private java.util.Date d = new java.util.Date(0);
        @com.landawn.abacus.annotation.JsonXmlField(isJsonRawValue = true)
        private List<Integer> nums = N.asList(1, 2);
    }

    @Data
    public static class ReviewFixes20260906_NullBean {
        private Integer num;
        private Long lng;
        private Double dbl;
        private java.math.BigDecimal bd;
        private String str;
        private Boolean flag;
        private java.util.Date date;
        private List<String> list;
        private char[] chars;
    }

    @Data
    public static class ReviewFixes20260906_AllIgnored {
        @com.landawn.abacus.annotation.JsonXmlField(ignore = true)
        private String x = "1";
    }

    @Data
    public static class ReviewFixes20260906_AllTransient {
        @com.landawn.abacus.annotation.Transient
        private String x = "1";
    }

    @Data
    public static class ReviewFixes20260906_Node {
        private String id;
        private ReviewFixes20260906_Node next;
        private List<ReviewFixes20260906_Node> kids;
    }

    @Data
    public static class ReviewFixes20260906_Prim {
        private int i = 7;
        private boolean b = true;
        private long l = 9L;
        private String s = "def";
        private Object o = "odef";
    }

    private static Map<Object, Object> reviewFixes20260906_lhm(final Object... kv) {
        final Map<Object, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    private static ReviewFixes20260906_Node reviewFixes20260906_node(final String id) {
        final ReviewFixes20260906_Node n = new ReviewFixes20260906_Node();
        n.setId(id);
        return n;
    }

    // deserialization-side findings P2-01..P2-16 / T2-09 landed in r9486 with no test of their own.
    public enum ReviewFixes20260907_Color {
        RED, GREEN
    }

    @Data
    public static class ReviewFixes20260907_EnumMapBean {
        private java.util.EnumMap<ReviewFixes20260907_Color, Integer> m;
    }

    @Data
    public static class ReviewFixes20260907_NumberBean {
        private Number n;
    }

    @Data
    public static class ReviewFixes20260907_WrapperBean {
        private com.landawn.abacus.util.u.Optional<Integer> optI;
        private com.landawn.abacus.util.u.Optional<String> optS;
        private Integer[] iarr;
        private com.landawn.abacus.util.IntList il;
    }

    private static String reviewFixes20260907_ds(final Dataset d) {
        final StringBuilder sb = new StringBuilder(d.columnNames().toString()).append('|');
        for (int i = 0; i < d.size(); i++) {
            sb.append(Arrays.toString(d.getRow(i, Object[].class)));
        }
        return sb.append("|frozen=").append(d.isFrozen()).toString();
    }

    public static class RawJsonBean {
        @com.landawn.abacus.annotation.JsonXmlField(isJsonRawValue = true)
        private String raw;
        private int n;

        public String getRaw() {
            return raw;
        }

        public void setRaw(final String raw) {
            this.raw = raw;
        }

        public int getN() {
            return n;
        }

        public void setN(final int n) {
            this.n = n;
        }
    }

    @Data
    public static class ReviewFixes20260908_IntegralSlots {
        private byte b;
        private short s;
        private int i;
        private long l;
        private java.math.BigInteger bi;
        private Integer boxed;
    }

    public static class G007Bean {
        private String firstName;
        private int age;

        public String getFirstName() {
            return firstName;
        }

        public void setFirstName(final String firstName) {
            this.firstName = firstName;
        }

        public int getAge() {
            return age;
        }

        public void setAge(final int age) {
            this.age = age;
        }
    }

    private static String g115Deep(final List<?> list) {
        final List<String> result = new ArrayList<>();

        for (final Object e : list) {
            result.add(e instanceof Object[] ? Arrays.deepToString((Object[]) e) : String.valueOf(e));
        }

        return result.toString();
    }

    public static class G125RawBean {
        @com.landawn.abacus.annotation.JsonXmlField(isJsonRawValue = true)
        private Object raw;
        @com.landawn.abacus.annotation.JsonXmlField(isJsonRawValue = true)
        private com.landawn.abacus.util.CharList chars;

        public Object getRaw() {
            return raw;
        }

        public void setRaw(final Object raw) {
            this.raw = raw;
        }

        public com.landawn.abacus.util.CharList getChars() {
            return chars;
        }

        public void setChars(final com.landawn.abacus.util.CharList chars) {
            this.chars = chars;
        }
    }

    public enum G125Color {
        RED
    }

    public static class G125IndexedBean {
        private com.landawn.abacus.util.Indexed<String> idx;

        public com.landawn.abacus.util.Indexed<String> getIdx() {
            return idx;
        }

        public void setIdx(final com.landawn.abacus.util.Indexed<String> idx) {
            this.idx = idx;
        }
    }

    public static class G139TimedBean {
        private com.landawn.abacus.util.Timed<String> timed;

        public com.landawn.abacus.util.Timed<String> getTimed() {
            return timed;
        }

        public void setTimed(final com.landawn.abacus.util.Timed<String> timed) {
            this.timed = timed;
        }
    }

    public static class G145NoDefaultList extends java.util.ArrayList<Object> {
        private static final long serialVersionUID = 1L;

        public G145NoDefaultList(final String unused) {
        }
    }

    public static class PrimitiveListValueHolder {
        public Object value;
    }

    private void assertPrimitiveListOutcome(final String json, final Class<?> type, final Object expected, final Class<? extends RuntimeException> failureType,
            final JsonDeserConfig config, final Path directory) throws IOException {
        final Path file = directory.resolve("primitive-list.json");
        Files.writeString(file, json);
        final List<java.util.function.Supplier<Object>> reads = new ArrayList<>(List.of(() -> parser.parse(json, config, type),
                () -> parser.deserialize(json, config, type), () -> parser.deserialize("x" + json + "y", 1, json.length() + 1, config, type),
                () -> parser.deserialize(new StringReader(json), config, type),
                () -> parser.deserialize(new ByteArrayInputStream(json.getBytes(java.nio.charset.StandardCharsets.UTF_8)), config, type),
                () -> parser.deserialize(file.toFile(), config, type)));

        if (json.startsWith("[") && (failureType == null || failureType == NumberFormatException.class)) {
            final JsonDeserConfig nestedConfig = config.copy().setValueType("value", type);
            final Class<?> arrayType = java.lang.reflect.Array.newInstance(type, 0).getClass();
            reads.add(() -> parser.deserialize("{\"value\":" + json + "}", nestedConfig, PrimitiveListValueHolder.class).value);
            reads.add(() -> parser.deserialize("{\"value\":" + json + "}", nestedConfig, Map.class).get("value"));
            reads.add(() -> ((Object[]) parser.deserialize("[" + json + "]", config, arrayType))[0]);
            // Streams accept structured item types; exercise the primitive list inside a supported bean item.
            reads.add(() -> parser.stream("[{\"value\":" + json + "}]", nestedConfig, Type.of(PrimitiveListValueHolder.class)).toList().get(0).value);
        }

        for (int source = 0; source < reads.size(); source++) {
            final java.util.function.Supplier<Object> read = reads.get(source);
            final String message = type.getSimpleName() + " " + json + " source " + source;
            if (failureType == null) {
                assertEquals(expected, read.get(), message);
            } else {
                Assertions.assertThrows(failureType, read::get, message);
            }
        }
    }

    private static final IOException CONSTRUCTOR_IO_FAILURE = new IOException("container constructor");

    private static final ReflectiveOperationException CONSTRUCTOR_CHECKED_FAILURE = new ReflectiveOperationException("container constructor");

    public static class CheckedFailureMap extends HashMap<String, Object> {
        private static final long serialVersionUID = 1L;

        public CheckedFailureMap() throws IOException {
            throw CONSTRUCTOR_IO_FAILURE;
        }
    }

    public static class CheckedFailureList extends ArrayList<Object> {
        private static final long serialVersionUID = 1L;

        public CheckedFailureList() throws IOException {
            throw CONSTRUCTOR_IO_FAILURE;
        }
    }

    public static class OtherCheckedFailureMap extends HashMap<String, Object> {
        private static final long serialVersionUID = 1L;

        public OtherCheckedFailureMap() throws ReflectiveOperationException {
            throw CONSTRUCTOR_CHECKED_FAILURE;
        }
    }

    public static class OtherCheckedFailureList extends ArrayList<Object> {
        private static final long serialVersionUID = 1L;

        public OtherCheckedFailureList() throws ReflectiveOperationException {
            throw CONSTRUCTOR_CHECKED_FAILURE;
        }
    }

    // ---- perf review 2026-10-07 G03 end ----

    // ---- deep review 2026-10-16 G131 begin ----

    // G131-01: an empty Reader / InputStream / File read into Object.class threw ParsingException ("Unsupported class"),
    // while deserialize("", Object.class) returns null.
    @Test
    public void testDeserialize_EmptyReaderObjectRootReturnsNull(@TempDir final Path directory) throws IOException {
        final File emptyFile = directory.resolve("empty.json").toFile();
        Files.write(emptyFile.toPath(), new byte[0]);
        final JsonDeserConfig readNullToEmpty = new JsonDeserConfig().setReadNullToEmpty(true);

        assertNull(parser.deserialize("", null, Object.class));
        assertNull(parser.deserialize(new StringReader(""), null, Object.class));
        assertNull(parser.deserialize(new StringReader(""), null, Type.of(Object.class)));
        assertNull(parser.deserialize(new StringReader(""), readNullToEmpty, Object.class));
        assertNull(parser.deserialize(new ByteArrayInputStream(new byte[0]), null, Object.class));
        assertNull(parser.deserialize(new ByteArrayInputStream(new byte[0]), null, Type.of(Object.class)));
        assertNull(parser.deserialize(emptyFile, null, Object.class));
        assertNull(parser.deserialize(emptyFile, null, Type.of(Object.class)));
        assertNull(parser.deserialize(new StringReader(""), null, CharSequence.class));

        // a Reader that reports one 0-char read before end of input is empty too (the stream reader retries once)
        final Reader zeroThenEnd = new Reader() {
            private boolean zeroReturned;

            @Override
            public int read(final char[] buffer, final int offset, final int length) {
                if (!zeroReturned) {
                    zeroReturned = true;
                    return 0;
                }

                return -1;
            }

            @Override
            public void close() {
            }
        };

        assertNull(parser.deserialize(zeroThenEnd, null, Object.class));
    }

    // G131-01: for every target kind, an empty Reader reads exactly like the empty String.
    @Test
    public void testDeserialize_EmptyReaderMatchesEmptyStringForAllTargets() {
        final List<Type<?>> targetTypes = Arrays.asList(Type.of(Object.class), Type.of(CharSequence.class), Type.of(String.class), Type.of(int.class),
                Type.of(Integer.class), Type.of(boolean.class), Type.of(char.class), Type.of(List.class), Type.of(Map.class), Type.of(String[].class),
                Type.of(int[].class), Type.of(com.landawn.abacus.util.IntList.class), Type.of(TestBean.class), Type.of(MapEntity.class), Type.of(Dataset.class),
                Type.of(Sheet.class), Type.of("List<String>"), Type.of("Map<String, Integer>"));

        for (final JsonDeserConfig config : Arrays.asList(null, new JsonDeserConfig().setReadNullToEmpty(true))) {
            for (final Type<?> targetType : targetTypes) {
                final Object fromString = parser.deserialize("", config, targetType);
                final Object fromReader = parser.deserialize(new StringReader(""), config, targetType);
                final Object fromStream = parser.deserialize(new ByteArrayInputStream(new byte[0]), config, targetType);

                assertTrue(java.util.Objects.deepEquals(fromString, fromReader), targetType.name() + ": " + fromString + " vs " + fromReader);
                assertTrue(java.util.Objects.deepEquals(fromString, fromStream), targetType.name() + ": " + fromString + " vs " + fromStream);
                assertEquals(fromString == null ? null : fromString.getClass(), fromReader == null ? null : fromReader.getClass(), targetType.name());
            }
        }
    }

    // G131-01: neighbours that must not change - blank (whitespace-only) input still throws for an Object root on both
    // paths, and non-empty Object roots, including ones read through a 1-char Reader, read as before.
    @Test
    public void testDeserialize_BlankOrNonEmptyReaderObjectRootUnchanged() {
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("   ", null, Object.class));
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(new StringReader("   "), null, Object.class));
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(new StringReader("\n"), null, Object.class));

        assertEquals(Arrays.asList(1, 2), parser.deserialize(new StringReader("[1,2]"), null, Object.class));
        assertEquals(N.asMap("a", 1), parser.deserialize(new StringReader("{\"a\":1}"), null, Object.class));
        assertEquals(new ArrayList<>(), parser.deserialize(new StringReader(""), null, List.class));

        final String json = "{\"a\":[1,{\"b\":\"x\"}],\"c\":null}";
        final Reader oneCharReader = new Reader() {
            private int position;

            @Override
            public int read(final char[] buffer, final int offset, final int length) {
                if (position >= json.length()) {
                    return -1;
                }

                buffer[offset] = json.charAt(position++);
                return 1;
            }

            @Override
            public void close() {
            }
        };

        assertEquals((Object) parser.deserialize(json, null, Object.class), parser.deserialize(oneCharReader, null, Object.class));
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(new StringReader("[1]x"), null, Object.class));
    }

    // G131-02: a raw Optional / Nullable root read from an empty Reader held the empty text (Optional[""], Nullable[""]),
    // while the empty String gives Optional.empty() / Nullable.empty().
    @Test
    public void testDeserialize_EmptyReaderRawOptionalRootIsEmpty() {
        assertEquals(java.util.Optional.empty(), parser.deserialize("", null, java.util.Optional.class));
        assertEquals(java.util.Optional.empty(), parser.deserialize(new StringReader(""), null, java.util.Optional.class));
        assertEquals(java.util.Optional.empty(), parser.deserialize(new ByteArrayInputStream(new byte[0]), null, java.util.Optional.class));
        assertFalse(parser.deserialize(new StringReader(""), null, com.landawn.abacus.util.u.Nullable.class).isPresent());

        // non-empty input is unchanged
        assertEquals(java.util.Optional.of("x"), parser.deserialize(new StringReader("x"), null, java.util.Optional.class));
        assertEquals("  ", parser.deserialize(new StringReader("  "), null, com.landawn.abacus.util.u.Nullable.class).get());
    }

    // ---- deep review 2026-10-16 G131 end ----

    // ---- deep review 2026-10-16 verify G136 begin ----

    /** A Reader that hands out at most {@code chunk} chars per read, returns 0 once before the data reads listed in
     *  {@code zeroBeforeRead} (1-based data-read numbers), and counts every read call. */
    private static final class CountingChunkReader extends Reader {
        private final String text;
        private final int chunk;
        private final Set<Integer> zeroBeforeRead;
        private int position;
        private int dataReads;
        private boolean zeroPending = true;
        int reads;

        CountingChunkReader(final String text, final int chunk, final Integer... zeroBeforeRead) {
            this.text = text;
            this.chunk = chunk;
            this.zeroBeforeRead = new HashSet<>(Arrays.asList(zeroBeforeRead));
        }

        @Override
        public int read(final char[] buffer, final int offset, final int length) {
            reads++;

            if (zeroPending && zeroBeforeRead.contains(dataReads + 1)) {
                zeroPending = false;
                return 0;
            }

            zeroPending = true;

            if (position >= text.length()) {
                return -1;
            }

            final int count = Math.min(Math.min(chunk, length), text.length() - position);
            text.getChars(position, position + count, buffer, offset);
            position += count;
            dataReads++;
            return count;
        }

        @Override
        public void close() {
        }
    }

    // G131 neighbour: the first chunk is now read by read(Reader, ...) itself; a single 0-char read before the first chunk or
    // in the middle of the input is retried exactly as before, so no data is lost for any root kind.
    @Test
    public void testDeserialize_ReaderSingleZeroReadsKeepAllData() {
        final String json = "{\"name\":\"n\",\"value\":3,\"tags\":[\"a\",\"b\"]}";

        for (final int chunk : new int[] { 1, 3, 8192 }) {
            assertEquals(N.asMap("name", "n", "value", 3, "tags", Arrays.asList("a", "b")),
                    parser.deserialize(new CountingChunkReader(json, chunk, 1, 2, 5), null, Object.class));
            assertEquals(parser.deserialize(json, null, TestBean.class), parser.deserialize(new CountingChunkReader(json, chunk, 1, 3), null, TestBean.class));
            assertEquals(Arrays.asList(1, 2), parser.deserialize(new CountingChunkReader("[1,2]", chunk, 1, 2), null, List.class));
            assertEquals("[1,2]", parser.deserialize(new CountingChunkReader("[1,2]", chunk, 1, 2), null, String.class));
        }
    }

    // G131 efficiency guard: a non-empty structured root costs exactly the same read calls as before (no extra read, no
    // whole-input buffering); an empty source is now detected by the first read.
    @Test
    public void testDeserialize_ReaderReadCallsUnchangedForNonEmptyInput() {
        CountingChunkReader reader = new CountingChunkReader("[1,2]", 8192);
        assertEquals(Arrays.asList(1, 2), parser.deserialize(reader, null, List.class));
        assertEquals(2, reader.reads);

        reader = new CountingChunkReader("[1,2]", 1);
        assertEquals(Arrays.asList(1, 2), parser.deserialize(reader, null, Object.class));
        assertEquals(6, reader.reads);

        reader = new CountingChunkReader("[1,2]", 8192, 1);
        assertEquals(Arrays.asList(1, 2), parser.deserialize(reader, null, List.class));
        assertEquals(3, reader.reads);

        reader = new CountingChunkReader("", 8192);
        assertEquals(new ArrayList<>(), parser.deserialize(reader, null, List.class));
        assertEquals(1, reader.reads);
    }

    // G131 neighbour: an IOException from the (moved) first read is still reported as UncheckedIOException.
    @Test
    public void testDeserialize_ReaderFirstReadFailureStillUnchecked() {
        for (final Class<?> targetClass : Arrays.asList(Object.class, List.class, TestBean.class, String.class)) {
            final Reader failing = new Reader() {
                @Override
                public int read(final char[] buffer, final int offset, final int length) throws IOException {
                    throw new IOException("boom");
                }

                @Override
                public void close() {
                }
            };

            Assertions.assertThrows(UncheckedIOException.class, () -> parser.deserialize(failing, null, targetClass), targetClass.getName());
        }
    }

    // G131 neighbour: a UTF-8 BOM alone is one character (U+FEFF), not an empty source: the InputStream path still reads it
    // exactly like the String "\uFEFF" (it throws for an Object root and keeps the character for String / List roots).
    @Test
    public void testDeserialize_BomOnlyStreamIsNotEmpty() {
        final byte[] bomOnly = { (byte) 0xEF, (byte) 0xBB, (byte) 0xBF };

        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("\uFEFF", null, Object.class));
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize(new ByteArrayInputStream(bomOnly), null, Object.class));
        assertEquals("\uFEFF", parser.deserialize(new ByteArrayInputStream(bomOnly), null, String.class));
        assertEquals((Object) parser.deserialize("\uFEFF", null, List.class), parser.deserialize(new ByteArrayInputStream(bomOnly), null, List.class));
    }

    // G131-01 on the subclass (streaming scalar-capable) path: CompactJsonParser also reads an empty Reader into an
    // Object / CharSequence root as null and into a List as an empty list; non-empty roots are unchanged.
    @Test
    public void testDeserialize_EmptyReaderSubclassParser() {
        final JsonParser compact = new AbstractXmlParser.CompactJsonParser();

        assertNull(compact.deserialize(new StringReader(""), null, Object.class));
        assertNull(compact.deserialize(new StringReader(""), null, CharSequence.class));
        assertEquals(new ArrayList<>(), compact.deserialize(new StringReader(""), null, List.class));
        assertEquals(Arrays.asList(1), compact.deserialize(new StringReader("[1]"), null, Object.class));
        Assertions.assertThrows(ParsingException.class, () -> compact.deserialize(new StringReader("  "), null, Object.class));
    }

    // ---- deep review 2026-10-16 verify G136 end ----

    // ---- deep review 2026-10-16 G140 begin ----

    /** A Reader that violates the Reader contract: returns 0 for the first {@code zeros} reads, then the text, then -1. */
    private static final class ZeroReadsThenTextReader extends Reader {
        private final String text;
        private int zeros;
        private int position;

        ZeroReadsThenTextReader(final int zeros, final String text) {
            this.zeros = zeros;
            this.text = text;
        }

        @Override
        public int read(final char[] buffer, final int offset, final int length) {
            if (zeros > 0) {
                zeros--;
                return 0;
            }

            if (position >= text.length()) {
                return -1;
            }

            final int count = Math.min(length, text.length() - position);
            text.getChars(position, position + count, buffer, offset);
            position += count;
            return count;
        }

        @Override
        public void close() {
        }
    }

    // G140 (G136-02): a Reader that returns 0 characters twice in a row before any data is rejected with a ParsingException
    // for a structured root (as before the empty-Reader change), instead of being read as empty input.
    @Test
    public void testDeserialize_ReaderReturningZeroTwiceIsRejected() {
        for (final int zeros : new int[] { 2, 3 }) {
            org.junit.jupiter.api.Assertions.assertThrows(ParsingException.class,
                    () -> parser.deserialize(new ZeroReadsThenTextReader(zeros, "[1,2]"), null, List.class));
            org.junit.jupiter.api.Assertions.assertThrows(ParsingException.class,
                    () -> parser.deserialize(new ZeroReadsThenTextReader(zeros, "{\"a\":1}"), null, Map.class));
            org.junit.jupiter.api.Assertions.assertThrows(ParsingException.class,
                    () -> parser.deserialize(new ZeroReadsThenTextReader(zeros, "{\"a\":1}"), null, Object.class));
            org.junit.jupiter.api.Assertions.assertThrows(ParsingException.class,
                    () -> parser.deserialize(new ZeroReadsThenTextReader(zeros, "{\"name\":\"n\"}"), null, TestBean.class));
            org.junit.jupiter.api.Assertions.assertThrows(ParsingException.class,
                    () -> parser.deserialize(new ZeroReadsThenTextReader(zeros, ""), null, Object.class));
        }
    }

    // G140 neighbours: a real end of input still reads like the empty String, and a single 0-char read is still retried.
    @Test
    public void testDeserialize_ReaderEndOfInputAndSingleZeroReadUnchanged() {
        assertNull(parser.deserialize(new ZeroReadsThenTextReader(0, ""), null, Object.class));
        assertEquals(parser.deserialize("", null, List.class), parser.deserialize(new ZeroReadsThenTextReader(0, ""), null, List.class));
        assertEquals(Arrays.asList(1, 2), parser.deserialize(new ZeroReadsThenTextReader(1, "[1,2]"), null, List.class));
        assertEquals(N.asMap("a", 1), parser.deserialize(new ZeroReadsThenTextReader(1, "{\"a\":1}"), null, Object.class));
        assertEquals(Arrays.asList(1, 2), parser.deserialize(new ZeroReadsThenTextReader(0, "[1,2]"), null, List.class));
    }

    // ---- deep review 2026-10-16 G140 end ----

    // ---- deep review 2026-10-16 G152 begin ----

    // G152 (G131 coverage): an empty File / InputStream / Reader reads exactly like the empty String through every
    // Type and Class overload, with and without readNullToEmpty, for scalar (primitive, Optional, Nullable, number,
    // date), container (Set, immutable list, arrays, Multiset) and bean roots.
    @Test
    public void testDeserialize_EmptyFileMatchesEmptyStringForMoreTargets(@TempDir final Path directory) throws IOException {
        final File emptyFile = directory.resolve("g152-empty.json").toFile();
        Files.write(emptyFile.toPath(), new byte[0]);
        final List<Type<?>> targetTypes = Arrays.asList(Type.of(Object.class), Type.of(CharSequence.class), Type.of(long.class), Type.of(double.class),
                Type.of(java.util.Optional.class), Type.of("Optional<String>"), Type.of("Optional<Integer>"), Type.of(java.util.OptionalInt.class),
                Type.of(com.landawn.abacus.util.u.Nullable.class), Type.of(java.math.BigDecimal.class), Type.of(java.util.Date.class), Type.of(Set.class),
                Type.of("ImmutableList<String>"), Type.of(Object[].class), Type.of(char[].class), Type.of("Multiset<String>"), Type.of(TestBean.class));

        for (final JsonDeserConfig config : Arrays.asList(null, new JsonDeserConfig().setReadNullToEmpty(true))) {
            for (final Type<?> targetType : targetTypes) {
                final Object expected = parser.deserialize("", config, targetType);
                final List<Object> actuals = new ArrayList<>();
                actuals.add(parser.deserialize(emptyFile, config, targetType));
                actuals.add(parser.deserialize(emptyFile, config, targetType.javaType()));
                actuals.add(parser.deserialize(new ByteArrayInputStream(new byte[0]), config, targetType.javaType()));
                actuals.add(parser.deserialize(new StringReader(""), config, targetType.javaType()));

                for (final Object actual : actuals) {
                    final String message = targetType.name() + " (" + (config == null ? "default" : "readNullToEmpty") + "): " + expected + " vs " + actual;
                    assertTrue(java.util.Objects.deepEquals(expected, actual), message);
                    assertEquals(expected == null ? null : expected.getClass(), actual == null ? null : actual.getClass(), message);
                }
            }
        }
    }

    // ---- deep review 2026-10-16 G152 end ----

    // ---- deep review 2026-10-16 G157 begin ----

    // G157 (G152-08): the "0 characters twice before any data" rejection also applies to a scalar root (String, int, Integer, Optional,
    // BigDecimal) read from a Reader; r89 silently read such a Reader as empty input ("" / 0 / null / Optional[""]).
    @Test
    public void testDeserialize_ReaderReturningZeroTwiceIsRejectedForScalarRoots() {
        for (final int zeros : new int[] { 2, 3 }) {
            org.junit.jupiter.api.Assertions.assertThrows(ParsingException.class,
                    () -> parser.deserialize(new ZeroReadsThenTextReader(zeros, "\"abc\""), null, String.class));
            org.junit.jupiter.api.Assertions.assertThrows(ParsingException.class,
                    () -> parser.deserialize(new ZeroReadsThenTextReader(zeros, "1"), null, int.class));
            org.junit.jupiter.api.Assertions.assertThrows(ParsingException.class,
                    () -> parser.deserialize(new ZeroReadsThenTextReader(zeros, "1"), null, Integer.class));
            org.junit.jupiter.api.Assertions.assertThrows(ParsingException.class,
                    () -> parser.deserialize(new ZeroReadsThenTextReader(zeros, "\"x\""), null, java.util.Optional.class));
            org.junit.jupiter.api.Assertions.assertThrows(ParsingException.class,
                    () -> parser.deserialize(new ZeroReadsThenTextReader(zeros, "1.5"), null, java.math.BigDecimal.class));
            org.junit.jupiter.api.Assertions.assertThrows(ParsingException.class,
                    () -> parser.deserialize(new ZeroReadsThenTextReader(zeros, ""), null, String.class));
        }
    }

    // G157 neighbours: a real end of input and a single 0-char read read a scalar root exactly like the String source; long text is read whole.
    @Test
    public void testDeserialize_ScalarRootFromReaderEndOfInputSingleZeroReadAndLongTextUnchanged() {
        assertEquals(parser.deserialize("", null, String.class), parser.deserialize(new ZeroReadsThenTextReader(0, ""), null, String.class));
        assertEquals(0, (int) parser.deserialize(new ZeroReadsThenTextReader(0, ""), null, int.class));
        assertNull(parser.deserialize(new ZeroReadsThenTextReader(0, ""), null, Integer.class));
        assertEquals(parser.deserialize("\"abc\"", null, String.class), parser.deserialize(new ZeroReadsThenTextReader(1, "\"abc\""), null, String.class));
        assertEquals(42, (int) parser.deserialize(new ZeroReadsThenTextReader(1, "42"), null, int.class));
        assertEquals(new java.math.BigDecimal("1.5"), parser.deserialize(new ZeroReadsThenTextReader(0, "1.5"), null, java.math.BigDecimal.class));

        final String longText = com.landawn.abacus.util.Strings.repeat('x', 20000);
        assertEquals(longText, parser.deserialize(new ZeroReadsThenTextReader(0, longText), null, String.class));
        assertEquals(longText, parser.deserialize(new ZeroReadsThenTextReader(1, longText), null, String.class));
    }

    // ---- deep review 2026-10-16 G157 end ----

    // ---- deep review 2026-10-26 G009 begin ----

    // G009-01: a JSON object read into a Pair slot nested in a collection, a map value, a tuple slot or a wrapper is rejected by Pair's
    // own handler, like the root and bean-property reads. Pair implements Map.Entry, so the slot received a HashMap$Node instead
    // (ClassCastException only when the caller later read the "Pair").
    @Test
    public void testDeserialize_jsonObjectInNestedPairSlotIsRejectedLikeRoot() {
        final Type<List<com.landawn.abacus.util.Pair<String, Integer>>> listType = Type.of("List<Pair<String, Integer>>");

        Assertions.assertThrows(IllegalArgumentException.class, () -> parser.deserialize("{\"a\": 1}", Type.of("Pair<String, Integer>")));
        Assertions.assertThrows(IllegalArgumentException.class, () -> parser.deserialize("[{\"a\": 1}]", listType));
        Assertions.assertThrows(IllegalArgumentException.class, () -> parser.deserialize("{\"x\": {\"a\": 1}}", Type.of("Map<String, Pair<String, Integer>>")));
        Assertions.assertThrows(IllegalArgumentException.class,
                () -> parser.deserialize("[{\"a\": 1}, \"x\"]", Type.of("Pair<Pair<String, Integer>, String>")));
        Assertions.assertThrows(IllegalArgumentException.class, () -> parser.deserialize("[{\"a\": 1}]", Type.of("List<Optional<Pair<String, Integer>>>")));

        // The array form of a Pair, and a Map.Entry slot read from an object, are unchanged.
        final List<com.landawn.abacus.util.Pair<String, Integer>> pairs = parser.deserialize("[[\"a\", 1]]", listType);
        assertEquals(com.landawn.abacus.util.Pair.of("a", 1), pairs.get(0));

        final List<Map.Entry<String, Integer>> entries = parser.deserialize("[{\"a\": 1}]", Type.of("List<Map.Entry<String, Integer>>"));
        assertEquals("a", entries.get(0).getKey());
        assertEquals(Integer.valueOf(1), entries.get(0).getValue());
    }

    public static class G009ImmutableEntryBean {
        private com.landawn.abacus.util.ImmutableEntry<String, Integer> entry;
        private List<com.landawn.abacus.util.ImmutableEntry<String, Integer>> entries;

        public com.landawn.abacus.util.ImmutableEntry<String, Integer> getEntry() {
            return entry;
        }

        public void setEntry(final com.landawn.abacus.util.ImmutableEntry<String, Integer> entry) {
            this.entry = entry;
        }

        public List<com.landawn.abacus.util.ImmutableEntry<String, Integer>> getEntries() {
            return entries;
        }

        public void setEntries(final List<com.landawn.abacus.util.ImmutableEntry<String, Integer>> entries) {
            this.entries = entries;
        }
    }

    // G009-02: an ImmutableEntry bean property or List<ImmutableEntry> element read from {"k": v} is an ImmutableEntry, as
    // ImmutableMapEntryType.valueOf returns at the root. It was a plain SimpleImmutableEntry, so the bean could not be read back
    // (IllegalArgumentException "Can not set ... ImmutableEntry field ... to java.util.AbstractMap$SimpleImmutableEntry").
    @Test
    public void testDeserialize_immutableEntryPropertyAndElementRoundTrip() {
        final G009ImmutableEntryBean bean = new G009ImmutableEntryBean();
        bean.setEntry(com.landawn.abacus.util.ImmutableEntry.of("x", 1));
        bean.setEntries(new ArrayList<>(List.of(com.landawn.abacus.util.ImmutableEntry.of("y", 2))));

        final String json = parser.serialize(bean);
        final G009ImmutableEntryBean back = parser.deserialize(json, G009ImmutableEntryBean.class);

        assertEquals(bean.getEntry(), back.getEntry());
        assertEquals(com.landawn.abacus.util.ImmutableEntry.class, back.getEntry().getClass());
        assertEquals(bean.getEntries(), back.getEntries());
        assertEquals(com.landawn.abacus.util.ImmutableEntry.class, ((Object) back.getEntries().get(0)).getClass());

        // A SimpleImmutableEntry slot still receives an equal SimpleImmutableEntry (ImmutableEntry is one).
        final List<java.util.AbstractMap.SimpleImmutableEntry<String, Integer>> list = parser.deserialize("[{\"k\": 7}]",
                Type.of(new TypeReference<List<java.util.AbstractMap.SimpleImmutableEntry<String, Integer>>>() {
                }));
        assertEquals(new java.util.AbstractMap.SimpleImmutableEntry<>("k", 7), list.get(0));
    }

    // ---- deep review 2026-10-26 G009 end ----

    // ---- deep review 2026-10-26 verify G119 begin ----

    // G009-01: a Reader source, an empty object and a Pair map key are rejected like the String source; the array form (and a null
    // element), a Triple slot fed an object and a Map.Entry slot fed {} keep their former results.
    @Test
    public void testDeserialize_jsonObjectInNestedPairSlotFromReaderEmptyObjectAndMapKey() {
        final Type<List<com.landawn.abacus.util.Pair<String, Integer>>> listType = Type.of("List<Pair<String, Integer>>");

        Assertions.assertThrows(IllegalArgumentException.class, () -> parser.deserialize(new StringReader("[{\"a\": 1}]"), listType));
        Assertions.assertThrows(IllegalArgumentException.class, () -> parser.deserialize("[{}]", listType));
        Assertions.assertThrows(IllegalArgumentException.class, () -> parser.deserialize(new StringReader("[{}]"), listType));
        Assertions.assertThrows(IllegalArgumentException.class, () -> parser.deserialize("{{\"a\": 1}: \"x\"}", Type.of("Map<Pair<String, Integer>, String>")));

        final List<com.landawn.abacus.util.Pair<String, Integer>> pairs = parser.deserialize(new StringReader("[[\"a\", 1], null]"), listType);
        assertEquals(com.landawn.abacus.util.Pair.of("a", 1), pairs.get(0));
        assertNull(pairs.get(1));

        Assertions.assertThrows(IllegalArgumentException.class, () -> parser.deserialize("[{\"a\": 1}]", Type.of("List<Triple<String, Integer, Long>>")));

        final List<Map.Entry<String, Integer>> entries = parser.deserialize("[{}]", Type.of("List<Map.Entry<String, Integer>>"));
        assertNull(entries.get(0));
    }

    // G009-02: an ImmutableEntry map value read from a Reader, and a List<ImmutableEntry> element read by the XML parser (its list
    // elements are compact JSON read by this parser), are ImmutableEntry instances, as the bean property already was in XML.
    @Test
    public void testDeserialize_immutableEntryMapValueFromReaderAndXmlListElement() {
        final Map<String, com.landawn.abacus.util.ImmutableEntry<String, Integer>> map = parser.deserialize(new StringReader("{\"x\": {\"k\": 7}}"),
                Type.of(new TypeReference<Map<String, com.landawn.abacus.util.ImmutableEntry<String, Integer>>>() {
                }));
        assertEquals(com.landawn.abacus.util.ImmutableEntry.class, ((Object) map.get("x")).getClass());
        assertEquals(com.landawn.abacus.util.ImmutableEntry.of("k", 7), map.get("x"));

        final G009ImmutableEntryBean bean = new G009ImmutableEntryBean();
        bean.setEntry(com.landawn.abacus.util.ImmutableEntry.of("x", 1));
        bean.setEntries(new ArrayList<>(List.of(com.landawn.abacus.util.ImmutableEntry.of("y", 2))));
        final XmlParser xmlParser = ParserFactory.createXmlParser();
        final G009ImmutableEntryBean back = xmlParser.deserialize(xmlParser.serialize(bean), G009ImmutableEntryBean.class);
        assertEquals(com.landawn.abacus.util.ImmutableEntry.class, ((Object) back.getEntry()).getClass());
        assertEquals(bean.getEntries(), back.getEntries());
        assertEquals(com.landawn.abacus.util.ImmutableEntry.class, ((Object) back.getEntries().get(0)).getClass());
    }

    // ---- deep review 2026-10-26 verify G119 end ----

    // ---- deep review 2026-10-27 G136 begin ----

    public static class G136Inner {
        private int a;

        public int getA() {
            return a;
        }

        public void setA(final int a) {
            this.a = a;
        }
    }

    public static class G136SlotBean {
        private Map<String, Integer> m;
        private List<Map<String, Integer>> lm;
        private G136Inner in;
        private List<G136Inner> lin;
        private Map.Entry<String, Integer> e;
        private List<Map.Entry<String, Integer>> le;

        public Map<String, Integer> getM() {
            return m;
        }

        public void setM(final Map<String, Integer> m) {
            this.m = m;
        }

        public List<Map<String, Integer>> getLm() {
            return lm;
        }

        public void setLm(final List<Map<String, Integer>> lm) {
            this.lm = lm;
        }

        public G136Inner getIn() {
            return in;
        }

        public void setIn(final G136Inner in) {
            this.in = in;
        }

        public List<G136Inner> getLin() {
            return lin;
        }

        public void setLin(final List<G136Inner> lin) {
            this.lin = lin;
        }

        public Map.Entry<String, Integer> getE() {
            return e;
        }

        public void setE(final Map.Entry<String, Integer> e) {
            this.e = e;
        }

        public List<Map.Entry<String, Integer>> getLe() {
            return le;
        }

        public void setLe(final List<Map.Entry<String, Integer>> le) {
            this.le = le;
        }
    }

    private static void assertSameFailureG136(final Throwable expected, final org.junit.jupiter.api.function.Executable read) {
        final Throwable actual = Assertions.assertThrows(Throwable.class, read);
        assertEquals(expected.getClass(), actual.getClass());
        assertEquals(expected.getMessage(), actual.getMessage());
    }

    // G009-04: a map, bean or Sheet slot nested in a list, a map value, an array, a tuple slot or two levels deep that is fed a JSON
    // array fails with the exception and message of the same text read at the top level (and in a bean property). It used to keep
    // the ArrayList the generic fallback built, so a List<Map<String, Integer>> held a List.
    @Test
    public void testDeserialize_jsonArrayInNestedMapOrBeanSlotFailsLikeRoot() {
        final Throwable mapRoot = Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("[1, 2]", Type.of("Map<String, Integer>")));
        final String mapType = "Map<String, Integer>";

        assertSameFailureG136(mapRoot, () -> parser.deserialize("[[1, 2]]", Type.of("List<" + mapType + ">")));
        assertSameFailureG136(mapRoot, () -> parser.deserialize(new StringReader("[[1, 2]]"), Type.of("List<" + mapType + ">")));
        assertSameFailureG136(mapRoot, () -> parser.deserialize("{\"x\": [1, 2]}", Type.of("Map<String, " + mapType + ">")));
        assertSameFailureG136(mapRoot, () -> parser.deserialize(new StringReader("{\"x\": [1, 2]}"), Type.of("Map<String, " + mapType + ">")));
        assertSameFailureG136(mapRoot, () -> parser.deserialize("[[1, 2]]", Type.of(mapType + "[]")));
        assertSameFailureG136(mapRoot, () -> parser.deserialize("[[[1, 2]]]", Type.of("List<List<" + mapType + ">>")));
        assertSameFailureG136(mapRoot, () -> parser.deserialize("{\"x\": [[1, 2]]}", Type.of("Map<String, List<" + mapType + ">>")));
        assertSameFailureG136(mapRoot, () -> parser.deserialize("[[1, 2], \"s\"]", Type.of("Pair<" + mapType + ", String>")));
        assertSameFailureG136(mapRoot, () -> parser.deserialize("{\"m\": [1, 2]}", G136SlotBean.class));
        assertSameFailureG136(mapRoot, () -> parser.deserialize("{\"lm\": [[1, 2]]}", G136SlotBean.class));
        assertSameFailureG136(mapRoot,
                () -> parser.deserialize(new StringReader("[{\"lm\": [[1, 2]]}]"), Type.of("List<" + G136SlotBean.class.getName() + ">")));

        final String innerType = G136Inner.class.getName();
        final Throwable beanRoot = Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("[1]", G136Inner.class));
        assertSameFailureG136(beanRoot, () -> parser.deserialize("[[1]]", Type.of("List<" + innerType + ">")));
        assertSameFailureG136(beanRoot, () -> parser.deserialize("{\"x\": [1]}", Type.of("Map<String, " + innerType + ">")));
        assertSameFailureG136(beanRoot, () -> parser.deserialize("[[[1]]]", Type.of("List<List<" + innerType + ">>")));
        assertSameFailureG136(beanRoot, () -> parser.deserialize("{\"in\": [1]}", G136SlotBean.class));
        assertSameFailureG136(beanRoot, () -> parser.deserialize("{\"lin\": [[1]]}", G136SlotBean.class));

        final String sheetType = "Sheet<String, String, Integer>";
        final Throwable sheetRoot = Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("[1]", Type.of(sheetType)));
        assertSameFailureG136(sheetRoot, () -> parser.deserialize("[[1]]", Type.of("List<" + sheetType + ">")));

        // Well-formed documents and the slots that do accept a JSON array keep their results.
        final List<Map<String, Integer>> maps = parser.deserialize("[{\"a\": 1}, {}, null]", Type.of("List<" + mapType + ">"));
        assertEquals(Arrays.asList(Map.of("a", 1), Map.of(), null), maps);
        assertEquals(List.of(List.of(1, 2)), parser.deserialize("[[1, 2]]", Type.of("List<List<Integer>>")));
        assertEquals(List.of(List.of(1, 2)), parser.deserialize("[[1, 2]]", Type.of("List<Object>")));
        assertEquals(Map.of("x", List.of(1)), parser.deserialize("{\"x\": [1]}", Type.of("Map<String, Object>")));
        final List<Dataset> datasets = parser.deserialize("[[{\"c\": 1}]]", Type.of("List<Dataset>"));
        assertEquals(List.of("c"), datasets.get(0).columnNames());
        final G136SlotBean bean = parser.deserialize("{\"lm\": [{\"a\": 1}], \"lin\": [{\"a\": 2}]}", G136SlotBean.class);
        assertEquals(List.of(Map.of("a", 1)), bean.getLm());
        assertEquals(2, bean.getLin().get(0).getA());
    }

    // G009-05: a Map.Entry slot nested in a list, a map value, an array, a bean property or two levels deep that is fed an object
    // with more than one entry fails like the top-level read (IllegalArgumentException "... must contain exactly one entry ...").
    // It silently kept the first entry.
    @Test
    public void testDeserialize_multiEntryObjectInNestedMapEntrySlotFailsLikeRoot() {
        final String entryType = "Map.Entry<String, Integer>";
        final String twoEntries = "{\"a\": 1, \"b\": 2}";
        final Throwable entryRoot = Assertions.assertThrows(IllegalArgumentException.class, () -> parser.deserialize(twoEntries, Type.of(entryType)));
        assertEquals("Map.Entry JSON must contain exactly one entry, but got: 2", entryRoot.getMessage());

        assertSameFailureG136(entryRoot, () -> parser.deserialize("[" + twoEntries + "]", Type.of("List<" + entryType + ">")));
        assertSameFailureG136(entryRoot, () -> parser.deserialize(new StringReader("[" + twoEntries + "]"), Type.of("List<" + entryType + ">")));
        assertSameFailureG136(entryRoot, () -> parser.deserialize("{\"x\": " + twoEntries + "}", Type.of("Map<String, " + entryType + ">")));
        assertSameFailureG136(entryRoot, () -> parser.deserialize("[" + twoEntries + "]", Type.of(entryType + "[]")));
        assertSameFailureG136(entryRoot, () -> parser.deserialize("[[" + twoEntries + "]]", Type.of("List<List<" + entryType + ">>")));
        assertSameFailureG136(entryRoot, () -> parser.deserialize("{\"e\": " + twoEntries + "}", G136SlotBean.class));
        assertSameFailureG136(entryRoot, () -> parser.deserialize(new StringReader("{\"le\": [" + twoEntries + "]}"), G136SlotBean.class));

        final Type<com.landawn.abacus.util.ImmutableEntry<String, Integer>> immutableType = Type
                .of(new TypeReference<com.landawn.abacus.util.ImmutableEntry<String, Integer>>() {
                });
        final Throwable immutableRoot = Assertions.assertThrows(IllegalArgumentException.class, () -> parser.deserialize(twoEntries, immutableType));
        assertSameFailureG136(immutableRoot, () -> parser.deserialize("[" + twoEntries + "]", Type.of("List<" + immutableType.name() + ">")));

        // One entry, an empty object and a repeated key keep the root's results (the last value of a repeated key wins).
        final List<Map.Entry<String, Integer>> entries = parser.deserialize("[{\"a\": 1}, {}, {\"k\": 1, \"k\": 2}]", Type.of("List<" + entryType + ">"));
        assertEquals(new java.util.AbstractMap.SimpleEntry<>("a", 1), entries.get(0));
        assertNull(entries.get(1));
        assertEquals(new java.util.AbstractMap.SimpleEntry<>("k", 2), entries.get(2));
        assertEquals(parser.deserialize("{\"k\": 1, \"k\": 2}", Type.of(entryType)), entries.get(2));
    }

    public static class G136SimpleEntryBean {
        private java.util.AbstractMap.SimpleEntry<String, Integer> entry;
        private List<java.util.AbstractMap.SimpleEntry<String, Integer>> entries;
        private Map<String, java.util.AbstractMap.SimpleEntry<String, Integer>> entryMap;
        @SuppressWarnings("rawtypes")
        private java.util.AbstractMap.SimpleEntry[] rawEntries;
        private java.util.AbstractMap.SimpleImmutableEntry<String, Integer> immutableEntry;

        public java.util.AbstractMap.SimpleEntry<String, Integer> getEntry() {
            return entry;
        }

        public void setEntry(final java.util.AbstractMap.SimpleEntry<String, Integer> entry) {
            this.entry = entry;
        }

        public List<java.util.AbstractMap.SimpleEntry<String, Integer>> getEntries() {
            return entries;
        }

        public void setEntries(final List<java.util.AbstractMap.SimpleEntry<String, Integer>> entries) {
            this.entries = entries;
        }

        public Map<String, java.util.AbstractMap.SimpleEntry<String, Integer>> getEntryMap() {
            return entryMap;
        }

        public void setEntryMap(final Map<String, java.util.AbstractMap.SimpleEntry<String, Integer>> entryMap) {
            this.entryMap = entryMap;
        }

        @SuppressWarnings("rawtypes")
        public java.util.AbstractMap.SimpleEntry[] getRawEntries() {
            return rawEntries;
        }

        @SuppressWarnings("rawtypes")
        public void setRawEntries(final java.util.AbstractMap.SimpleEntry[] rawEntries) {
            this.rawEntries = rawEntries;
        }

        public java.util.AbstractMap.SimpleImmutableEntry<String, Integer> getImmutableEntry() {
            return immutableEntry;
        }

        public void setImmutableEntry(final java.util.AbstractMap.SimpleImmutableEntry<String, Integer> immutableEntry) {
            this.immutableEntry = immutableEntry;
        }
    }

    // G009-06: AbstractMap.SimpleEntry slots (a bean property, a list element, a map value, a raw SimpleEntry[] element and the root)
    // receive an AbstractMap.SimpleEntry. They received the parsed HashMap's own node, so such a bean could not be read back
    // (IllegalArgumentException "Can not set java.util.AbstractMap$SimpleEntry field ... to java.util.HashMap$Node").
    @Test
    public void testDeserialize_simpleEntryPropertyElementMapValueAndRootRoundTrip() {
        final G136SimpleEntryBean bean = new G136SimpleEntryBean();
        bean.setEntry(new java.util.AbstractMap.SimpleEntry<>("a", 1));
        bean.setEntries(new ArrayList<>(List.of(new java.util.AbstractMap.SimpleEntry<>("b", 2))));
        bean.setEntryMap(new LinkedHashMap<>(Map.of("k", new java.util.AbstractMap.SimpleEntry<>("c", 3))));
        bean.setRawEntries(new java.util.AbstractMap.SimpleEntry[] { new java.util.AbstractMap.SimpleEntry<>("d", 4) });
        bean.setImmutableEntry(new java.util.AbstractMap.SimpleImmutableEntry<>("e", 5));

        final String json = parser.serialize(bean);

        for (final G136SimpleEntryBean back : List.of(parser.deserialize(json, G136SimpleEntryBean.class),
                parser.deserialize(new StringReader(json), G136SimpleEntryBean.class))) {
            assertEquals(bean.getEntry(), back.getEntry());
            assertEquals(java.util.AbstractMap.SimpleEntry.class, back.getEntry().getClass());
            assertEquals(bean.getEntries(), back.getEntries());
            assertEquals(java.util.AbstractMap.SimpleEntry.class, ((Object) back.getEntries().get(0)).getClass());
            assertEquals(bean.getEntryMap(), back.getEntryMap());
            assertEquals(java.util.AbstractMap.SimpleEntry.class, ((Object) back.getEntryMap().get("k")).getClass());
            assertArrayEquals(bean.getRawEntries(), back.getRawEntries());
            assertEquals(bean.getImmutableEntry(), back.getImmutableEntry());
        }

        final java.util.AbstractMap.SimpleEntry<?, ?> root = parser.deserialize("{\"a\": 1}", java.util.AbstractMap.SimpleEntry.class);
        assertEquals(new java.util.AbstractMap.SimpleEntry<>("a", 1), root);
        assertEquals(java.util.AbstractMap.SimpleEntry.class, root.getClass());
        assertEquals(java.util.AbstractMap.SimpleEntry.class,
                parser.deserialize(new StringReader("{\"a\": 1}"), java.util.AbstractMap.SimpleEntry.class).getClass());

        // A Map.Entry slot receives an equal (mutable) entry, as before.
        final Map.Entry<String, Integer> entry = parser.deserialize("{\"a\": 1}", Type.of("Map.Entry<String, Integer>"));
        assertEquals(Map.entry("a", 1), entry);
        entry.setValue(2);
        assertEquals(Integer.valueOf(2), entry.getValue());
    }

    // ---- deep review 2026-10-27 G136 end ----

    // ---- deep review 2026-10-27 verify G142 begin ----

    // G009-04 slots G136 did not pin: MapEntity, EntityId, ImmutableMap and Map<Integer, String> slots, an EMPTY array, Nullable,
    // Triple and Indexed slots and a map-key slot fail with the exception and message of the same text read at the top level.
    @Test
    public void testDeserialize_jsonArrayInNestedMapEntityEntityIdWrapperTupleAndKeySlotsFailsLikeRootG142() {
        final Throwable mapEntityRoot = Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("[1]", MapEntity.class));
        assertSameFailureG136(mapEntityRoot, () -> parser.deserialize("[[1]]", Type.of("List<MapEntity>")));
        assertSameFailureG136(mapEntityRoot, () -> parser.deserialize(new StringReader("{\"k\": [1]}"), Type.of("Map<String, MapEntity>")));

        final Throwable entityIdRoot = Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("[1]", Type.of("EntityId")));
        assertSameFailureG136(entityIdRoot, () -> parser.deserialize("[[1]]", Type.of("List<EntityId>")));
        assertSameFailureG136(entityIdRoot, () -> parser.deserialize("{\"k\": [1]}", Type.of("Map<String, EntityId>")));

        final Throwable immutableMapRoot = Assertions.assertThrows(ParsingException.class,
                () -> parser.deserialize("[1]", Type.of("ImmutableMap<String, Integer>")));
        assertSameFailureG136(immutableMapRoot, () -> parser.deserialize("[[1]]", Type.of("List<ImmutableMap<String, Integer>>")));

        // A non-String key type reports the key conversion, as the top-level read does.
        final Throwable intKeyRoot = Assertions.assertThrows(NumberFormatException.class, () -> parser.deserialize("[1]", Type.of("Map<Integer, String>")));
        assertEquals("[1] is not a valid Integer.", intKeyRoot.getMessage());
        assertSameFailureG136(intKeyRoot, () -> parser.deserialize("[[1]]", Type.of("List<Map<Integer, String>>")));
        assertSameFailureG136(intKeyRoot, () -> parser.deserialize(new StringReader("{\"k\": [1]}"), Type.of("Map<String, Map<Integer, String>>")));

        final String mapType = "Map<String, Integer>";
        final Throwable emptyRoot = Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("[]", Type.of(mapType)));
        assertSameFailureG136(emptyRoot, () -> parser.deserialize("[[]]", Type.of("List<" + mapType + ">")));
        assertSameFailureG136(emptyRoot,
                () -> parser.deserialize("{\"k\": []}", JsonDeserConfig.create().setIgnoreNullOrEmpty(true), Type.of("Map<String, " + mapType + ">")));

        final Throwable mapRoot = Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("[1]", Type.of(mapType)));
        assertSameFailureG136(mapRoot, () -> parser.deserialize("[[1]]", Type.of("List<Nullable<" + mapType + ">>")));
        assertSameFailureG136(mapRoot, () -> parser.deserialize("[[1], \"s\", 1]", Type.of("Triple<" + mapType + ", String, Integer>")));
        assertSameFailureG136(mapRoot, () -> parser.deserialize("[3, [1]]", Type.of("Indexed<" + mapType + ">")));
        assertSameFailureG136(mapRoot, () -> parser.deserialize("{[1]: \"a\"}", Type.of("Map<" + mapType + ", String>")));

        // The same slots read their well-formed values as before.
        final List<MapEntity> entities = parser.deserialize("[{\"Acct\": {\"id\": 7}}]", Type.of("List<MapEntity>"));
        assertEquals("Acct", entities.get(0).entityName());
        assertEquals(Integer.valueOf(7), entities.get(0).get("id"));
        final com.landawn.abacus.util.Triple<Map<String, Integer>, String, Integer> triple = parser.deserialize("[{\"a\": 1}, \"s\", 1]",
                Type.of("Triple<" + mapType + ", String, Integer>"));
        assertEquals(Map.of("a", 1), triple.left());
        final com.landawn.abacus.util.Indexed<Map<String, Integer>> indexed = parser.deserialize("[3, {\"a\": 1}]", Type.of("Indexed<" + mapType + ">"));
        assertEquals(3, indexed.index());
        assertEquals(Map.of("a", 1), indexed.value());
        final List<com.landawn.abacus.util.u.Nullable<Map<String, Integer>>> nullables = parser.deserialize("[{\"a\": 1}]",
                Type.of("List<Nullable<" + mapType + ">>"));
        assertEquals(Map.of("a", 1), nullables.get(0).get());
        assertEquals(Map.of(Map.of("k", 1), "a"), parser.deserialize("{{\"k\": 1}: \"a\"}", Type.of("Map<" + mapType + ", String>")));
    }

    // G009-04 for slot types that come from the configuration (elementType, mapValueType, a per-key value type, a Dataset
    // cell's value type) and for a slot nested in a stream() element: a JSON array there fails like the top-level read.
    // The same configurations keep reading JSON objects into those slots, and untyped cells keep their lists.
    @Test
    public void testDeserialize_jsonArrayInConfigTypedOrStreamedMapSlotFailsLikeRootG142() {
        final Throwable rawMapRoot = Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("[1]", Map.class));
        assertSameFailureG136(rawMapRoot, () -> parser.deserialize("[{\"a\": 1}, [1]]", JsonDeserConfig.create().setElementType(Map.class), List.class));
        assertSameFailureG136(rawMapRoot, () -> parser.deserialize("{\"a\": [1]}", JsonDeserConfig.create().setMapValueType(Map.class), Map.class));
        assertSameFailureG136(rawMapRoot,
                () -> parser.deserialize(new StringReader("{\"a\": [1]}"), JsonDeserConfig.create().setValueType("a", Map.class), Map.class));
        assertSameFailureG136(rawMapRoot, () -> parser.deserialize("[{\"c\": [1]}]", JsonDeserConfig.create().setValueType("c", Map.class), Dataset.class));

        final Throwable mapRoot = Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("[1]", Type.of("Map<String, Integer>")));
        assertSameFailureG136(mapRoot,
                () -> parser.stream("[{\"k\": {\"a\": 1}}, {\"k\": [1]}]", JsonDeserConfig.create(), Type.of("Map<String, Map<String, Integer>>")).toList());
        assertSameFailureG136(mapRoot,
                () -> parser.stream(new StringReader("[[{\"a\": 1}], [[1]]]"), true, JsonDeserConfig.create(), Type.of("List<Map<String, Integer>>")).toList());

        assertEquals(List.of(Map.of("a", 1), Map.of("b", List.of(1))),
                parser.deserialize("[{\"a\": 1}, {\"b\": [1]}]", JsonDeserConfig.create().setElementType(Map.class), List.class));
        assertEquals(Map.of("a", Map.of("x", 1), "b", List.of(2)),
                parser.deserialize("{\"a\": {\"x\": 1}, \"b\": [2]}", JsonDeserConfig.create().setValueType("a", Map.class), Map.class));
        final Dataset typedCells = parser.deserialize("[{\"c\": {\"x\": 1}}]", JsonDeserConfig.create().setValueType("c", Map.class), Dataset.class);
        assertEquals(Map.of("x", 1), typedCells.getColumn("c").get(0));
        final Dataset untypedCells = parser.deserialize("[{\"c\": [1]}]", Dataset.class);
        assertEquals(List.of(1), untypedCells.getColumn("c").get(0));
        assertEquals(List.of(List.of(Map.of("a", 1)), List.of()),
                parser.stream("[[{\"a\": 1}], []]", JsonDeserConfig.create(), Type.of("List<Map<String, Integer>>")).toList());
    }

    // Neighbours of G009-04 that must stay unchanged: untyped (Object, raw, Map<String, Object>, Object[]) slots keep JSON arrays
    // as lists, a Dataset slot reads its row form, a multimap of maps, a Holder of a map and a Sheet of maps read as before, and a
    // serializable Map.Entry or ListMultimap slot fed an array still fails through its own valueOf.
    @Test
    public void testDeserialize_untypedAndArrayFormNestedSlotsUnchangedG142() {
        assertEquals(List.of(List.of(1, List.of(2)), Map.of("a", List.of(3))), parser.deserialize("[[1, [2]], {\"a\": [3]}]", Type.of("List<Object>")));
        assertEquals(List.of(List.of(1), Map.of("a", 1)), parser.deserialize(new StringReader("[[1], {\"a\": 1}]"), List.class));
        assertEquals(Map.of("a", List.of(List.of(1)), "b", List.of()), parser.deserialize("{\"a\": [[1]], \"b\": []}", Type.of("Map<String, Object>")));
        assertArrayEquals(new Object[] { List.of(1), Map.of("a", List.of(2)) }, parser.deserialize("[[1], {\"a\": [2]}]", Object[].class));
        assertEquals(List.of(List.of(1)), parser.deserialize("[[1]]", Object.class));

        final List<Dataset> datasets = parser.deserialize("[[{\"c\": [1]}]]", Type.of("List<Dataset>"));
        assertEquals(List.of(1), datasets.get(0).getColumn("c").get(0));
        final com.landawn.abacus.util.ListMultimap<String, Map<String, Integer>> multimap = parser.deserialize("{\"k\": [{\"a\": 1}, {\"b\": 2}]}",
                Type.of("ListMultimap<String, Map<String, Integer>>"));
        assertEquals(List.of(Map.of("a", 1), Map.of("b", 2)), multimap.get("k"));
        final List<com.landawn.abacus.util.Holder<Map<String, Integer>>> holders = parser.deserialize("[{\"a\": 1}]",
                Type.of("List<Holder<Map<String, Integer>>>"));
        assertEquals(Map.of("a", 1), holders.get(0).value());
        final Sheet<String, String, Map<String, Integer>> sheet = parser.deserialize(
                "{\"rowKeySet\": [\"r1\"], \"columnKeySet\": [\"c1\"], \"columns\": {\"c1\": [{\"a\": 1}]}}",
                Type.of("Sheet<String, String, Map<String, Integer>>"));
        assertEquals(Map.of("a", 1), sheet.get("r1", "c1"));

        assertEquals("Unknown error on event : EOF with ",
                Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("[[1]]", Type.of("List<Map.Entry<String, Integer>>"))).getMessage());
        assertEquals("Unknown error on event : EOF with ",
                Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("[[1]]", Type.of("List<ListMultimap<String, Integer>>")))
                        .getMessage());
    }

    // G009-05 for the slots G136 did not pin: SimpleImmutableEntry (map value, Pair slot), Optional and Pair slots of a Map.Entry,
    // an AbstractMap.SimpleEntry list, a stream() element and three entries all fail with the top-level message; one entry and an
    // empty object keep their results (the immutable types read an ImmutableEntry, the others an AbstractMap.SimpleEntry).
    @Test
    public void testDeserialize_multiEntryObjectInImmutableSimpleOptionalPairAndStreamedEntrySlotsFailsLikeRootG142() {
        final String twoEntries = "{\"a\": 1, \"b\": 2}";
        final Type<java.util.AbstractMap.SimpleImmutableEntry<String, Integer>> immutableType = Type
                .of(new TypeReference<java.util.AbstractMap.SimpleImmutableEntry<String, Integer>>() {
                });
        final Throwable immutableRoot = Assertions.assertThrows(IllegalArgumentException.class, () -> parser.deserialize(twoEntries, immutableType));
        assertEquals("Map.ImmutableEntry JSON must contain exactly one entry, but got: 2", immutableRoot.getMessage());
        assertSameFailureG136(immutableRoot, () -> parser.deserialize("{\"k\": " + twoEntries + "}", Type.of("Map<String, " + immutableType.name() + ">")));
        assertSameFailureG136(immutableRoot,
                () -> parser.deserialize(new StringReader("[" + twoEntries + ", 1]"), Type.of("Pair<" + immutableType.name() + ", Integer>")));

        final String entryType = "Map.Entry<String, Integer>";
        final Throwable entryRoot = Assertions.assertThrows(IllegalArgumentException.class, () -> parser.deserialize(twoEntries, Type.of(entryType)));
        assertSameFailureG136(entryRoot, () -> parser.deserialize("[" + twoEntries + "]", Type.of("List<Optional<" + entryType + ">>")));
        assertSameFailureG136(entryRoot, () -> parser.deserialize("[" + twoEntries + ", 1]", Type.of("Pair<" + entryType + ", Integer>")));
        assertSameFailureG136(entryRoot,
                () -> parser.deserialize("[" + twoEntries + "]", Type.of(new TypeReference<List<java.util.AbstractMap.SimpleEntry<String, Integer>>>() {
                })));
        assertSameFailureG136(entryRoot, () -> parser.stream("[[" + twoEntries + "]]", JsonDeserConfig.create(), Type.of("List<" + entryType + ">")).toList());

        final String threeEntries = "{\"a\": 1, \"b\": 2, \"c\": 3}";
        final Throwable threeRoot = Assertions.assertThrows(IllegalArgumentException.class, () -> parser.deserialize(threeEntries, Type.of(entryType)));
        assertEquals("Map.Entry JSON must contain exactly one entry, but got: 3", threeRoot.getMessage());
        assertSameFailureG136(threeRoot, () -> parser.deserialize("[" + threeEntries + "]", Type.of("List<" + entryType + ">")));

        final Map<String, java.util.AbstractMap.SimpleImmutableEntry<String, Integer>> immutables = parser.deserialize("{\"k\": {\"a\": 1}, \"e\": {}}",
                Type.of("Map<String, " + immutableType.name() + ">"));
        assertEquals(com.landawn.abacus.util.ImmutableEntry.class, immutables.get("k").getClass());
        assertEquals(new java.util.AbstractMap.SimpleImmutableEntry<>("a", 1), immutables.get("k"));
        assertNull(immutables.get("e"));
        final com.landawn.abacus.util.Pair<Map.Entry<String, Integer>, Integer> pair = parser.deserialize("[{\"a\": 1}, 1]",
                Type.of("Pair<" + entryType + ", Integer>"));
        assertEquals(java.util.AbstractMap.SimpleEntry.class, pair.left().getClass());
        assertEquals(new java.util.AbstractMap.SimpleEntry<>("a", 1), pair.left());
        final com.landawn.abacus.util.Pair<Map.Entry<String, Integer>, Integer> emptyPair = parser.deserialize("[{}, 1]",
                Type.of("Pair<" + entryType + ", Integer>"));
        assertNull(emptyPair.left());
        final List<com.landawn.abacus.util.u.Optional<Map.Entry<String, Integer>>> optionals = parser.deserialize("[{\"a\": 1}, {}]",
                Type.of("List<Optional<" + entryType + ">>"));
        assertEquals(new java.util.AbstractMap.SimpleEntry<>("a", 1), optionals.get(0).get());
        assertFalse(optionals.get(1).isPresent());

        // Documented residual: the caller's ignoreNullOrEmpty filters a nested entry object before the single-entry check.
        assertEquals(List.of(new java.util.AbstractMap.SimpleEntry<>("b", 2)),
                parser.deserialize("[{\"a\": null, \"b\": 2}]", JsonDeserConfig.create().setIgnoreNullOrEmpty(true), Type.of("List<" + entryType + ">")));
    }

    // G009-06: a Map.Entry read from JSON is an AbstractMap.SimpleEntry at the root, in a list, a map value, an Optional and a
    // stream() element's list; equals, hashCode, toString, setValue, a null value and the JSON written back are those of the former
    // HashMap node, and the entry is now java.io.Serializable (the node was not).
    @Test
    public void testDeserialize_mapEntryValueIsSerializableSimpleEntryWithUnchangedSemanticsG142() throws Exception {
        final String entryType = "Map.Entry<String, Integer>";
        final List<Map.Entry<String, Integer>> entries = parser.deserialize("[{\"a\": 1}, {\"b\": null}]", Type.of("List<" + entryType + ">"));
        final List<Object> read = new ArrayList<>(entries);
        read.add(parser.deserialize("{\"a\": 1}", Type.of(entryType)));
        read.add(parser.deserialize(new StringReader("{\"a\": 1}"), Type.of(entryType)));
        read.add(((Map<?, ?>) parser.deserialize("{\"k\": {\"a\": 1}}", Type.of("Map<String, " + entryType + ">"))).get("k"));
        read.add(((com.landawn.abacus.util.u.Optional<?>) parser.deserialize("{\"a\": 1}", Type.of("Optional<" + entryType + ">"))).get());
        read.addAll(parser.<List<Object>> stream("[[{\"a\": 1}]]", JsonDeserConfig.create(), Type.of("List<" + entryType + ">")).toList().get(0));

        for (final Object value : read) {
            assertEquals(java.util.AbstractMap.SimpleEntry.class, value.getClass());
        }

        final Map.Entry<String, Integer> entry = entries.get(0);
        assertEquals(Map.entry("a", 1), entry);
        assertEquals(entry, Map.entry("a", 1));
        assertEquals(new java.util.AbstractMap.SimpleImmutableEntry<>("a", 1), entry);
        assertEquals(Map.entry("a", 1).hashCode(), entry.hashCode());
        assertEquals("a=1", entry.toString());
        assertEquals(new java.util.AbstractMap.SimpleEntry<>("b", null), entries.get(1));
        assertEquals("b=null", entries.get(1).toString());
        assertEquals(Integer.valueOf(1), entry.setValue(5));
        assertEquals(Integer.valueOf(5), entry.getValue());
        assertEquals("[{\"a\":5}, {\"b\":null}]", parser.serialize(entries));
        assertEquals("{\"a\": 5}", parser.serialize(entry));

        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (java.io.ObjectOutputStream os = new java.io.ObjectOutputStream(bytes)) {
            os.writeObject(entry);
        }
        try (java.io.ObjectInputStream is = new java.io.ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            assertEquals(entry, is.readObject());
        }
    }

    // ---- deep review 2026-10-27 verify G142 end ----

    // ---- deep review 2026-11-02b G009 begin ----

    // G009-01 (perf pin): a String source of at most 256 chars starts with an empty token buffer that the reader grows on
    // demand (escapes, whitespace after an unquoted value); every String entry point reads such tokens as with the pooled one.
    @Test
    public void testStringSourceEntryPoints_shortSourceEscapesAndWhitespace_r116() {
        final String json = "{\"\\u0061\\\"b\": \"\\n\\t\\u00E9x\\\\\", \"n\": 12 , \"l\": [ 1 , \"\\/\" , true ] , \"e\": \"\"}";
        assertTrue(json.length() <= 256);

        final Map<String, Object> expected = new LinkedHashMap<>();
        expected.put("a\"b", "\n\t" + (char) 0xE9 + "x\\");
        expected.put("n", 12);
        expected.put("l", Arrays.asList(1, "/", true));
        expected.put("e", "");

        assertEquals(expected, parser.deserialize(json, Map.class));
        assertEquals(expected, parser.deserialize(json, JsonDeserConfig.create(), Type.of(Map.class)));
        assertEquals(expected, parser.parse(json, Map.class));
        assertEquals(expected, parser.deserialize("[[" + json + "]]", 2, 2 + json.length(), null, Map.class));

        final Map<Object, Object> map = new LinkedHashMap<>();
        parser.parseInto(json, null, map);
        assertEquals(expected, map);

        parser.validate(json);
        assertEquals(List.of(expected, expected), parser.stream("[" + json + ", " + json + "]", null, Type.of(Map.class)).toList());

        final String elements = "[\"\\u0041\", 2 , \"c\\\"\", \"\" ]";
        final List<Object> list = new ArrayList<>();
        parser.parseInto(elements, null, list);
        assertEquals(Arrays.asList("A", 2, "c\"", ""), list);

        final Object[] array = new Object[4];
        parser.parseInto(elements, null, array);
        assertArrayEquals(new Object[] { "A", 2, "c\"", "" }, array);

        assertEquals(List.of(7), parser.deserialize(" [ 7   ] ", List.class));
        assertEquals(Integer.valueOf(1), parser.deserialize("{\"a\": 1   }", Map.class).get("a"));
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("[\"\\nabc", List.class));
        Assertions.assertThrows(ParsingException.class, () -> parser.deserialize("[\"\\u12\"]", List.class));
        Assertions.assertThrows(ParsingException.class, () -> parser.validate("{\"a\\n\": 1 2}"));
    }

    // G009-01 (perf pin): one escaped token filling the whole source on both sides of the 256-char switch between the
    // empty token buffer (grown from nothing) and the pooled buffer, through each String entry point.
    @Test
    public void testStringSourceEntryPoints_escapedTokenAroundEmptyTokenBufferLimit_r116() {
        for (int length = 248; length <= 264; length++) {
            final StringBuilder json = new StringBuilder("[\"\\n");
            final StringBuilder content = new StringBuilder("\n");

            while (json.length() < length - 2) {
                if (json.length() % 5 == 0 && json.length() + 2 <= length - 2) {
                    json.append("\\t");
                    content.append('\t');
                } else {
                    json.append('x');
                    content.append('x');
                }
            }

            json.append("\"]");
            assertEquals(length, json.length());

            final String source = json.toString();
            final List<String> expected = List.of(content.toString());

            assertEquals(expected, parser.deserialize(source, List.class), source);
            assertArrayEquals(new String[] { content.toString() }, parser.deserialize(source, String[].class), source);
            assertEquals(expected, parser.parse(source, null, Type.of(List.class)), source);
            assertEquals(expected, parser.deserialize("#" + source + "#", 1, 1 + source.length(), null, List.class), source);

            final List<Object> into = new ArrayList<>();
            parser.parseInto(source, null, into);
            assertEquals(expected, into, source);

            parser.validate(source);

            // An unquoted value followed by whitespace up to the same lengths.
            final String padded = "[123" + " ".repeat(length - 5) + "]";
            assertEquals(length, padded.length());
            assertEquals(List.of(123), parser.deserialize(padded, List.class), padded);
        }
    }

    // ---- deep review 2026-11-02b G009 end ----

    private final JsonParserImpl parser3 = new JsonParserImpl();

    public static class GapBean {
        private String a;
        private int n;
        private List<String> list;

        public String getA() {
            return a;
        }

        public void setA(final String a) {
            this.a = a;
        }

        public int getN() {
            return n;
        }

        public void setN(final int n) {
            this.n = n;
        }

        public List<String> getList() {
            return list;
        }

        public void setList(final List<String> list) {
            this.list = list;
        }
    }

    public static class Holder2 {
        private GapBean inner;

        public GapBean getInner() {
            return inner;
        }

        public void setInner(final GapBean inner) {
            this.inner = inner;
        }
    }

    private void fails(final String json, final Class<?> cls) {
        assertThrows(ParsingException.class, () -> parser3.deserialize(json, cls), json);
    }

    private void fails(final String json, final JsonDeserConfig config, final Class<?> cls) {
        assertThrows(ParsingException.class, () -> parser3.deserialize(json, config, cls), json);
    }

    // ---------------------------------------------------------------- bean reader errors

    @Test
    public void testBeanStructuralErrors() {
        fails("{\"a\" \"b\":1}", GapBean.class);
        fails("{\"a\" x : \"1\"}", GapBean.class);
        fails("{:\"1\"}", GapBean.class);
        fails("{\"a\":\"1\":\"2\"}", GapBean.class);
        fails("{\"a\":\"x\" y, \"n\":1}", GapBean.class);
        fails("{{\"a\":1}}", GapBean.class);
        fails("{\"a\":1 {}}", GapBean.class);
        fails("{\"list\":[\"x\"] [\"y\"]}", GapBean.class);
        fails("{\"list\" [\"x\"]}", GapBean.class);
        fails("{\"a\":\"x\" y}", GapBean.class);
        fails("{\"a\":\"x\"]", GapBean.class);
        fails("{\"list\":[\"x\"] {}}", GapBean.class);
    }

    @Test
    public void testBeanUnknownUnquotedProperty() {
        final JsonDeserConfig config = JsonDeserConfig.create().setIgnoreUnmatchedProperty(false);
        fails("{zzz:1}", config, GapBean.class);
        fails("{\"zzz\":1}", config, GapBean.class);

        final GapBean bean = parser3.deserialize("{a:x, n:3}", GapBean.class);
        assertEquals("x", bean.getA());
        assertEquals(3, bean.getN());
    }

    @Test
    public void testBeanWhitespaceRootIsNull() {
        assertNull(parser3.deserialize("   ", GapBean.class));
    }

    // ---------------------------------------------------------------- map reader errors

    @Test
    public void testMapStructuralErrors() {
        fails("{\"a\" x:1}", Map.class);
        fails("{\"a\":1:2}", Map.class);
        fails("{,\"a\":1}", Map.class);
        fails("{\"a\"{\"b\":1}:1}", Map.class);
        fails("{\"a\"[1]:1}", Map.class);
        fails("{\"a\":1]", Map.class);
    }

    @Test
    public void testMapStructuralErrorsDuringValidate() {
        assertThrows(ParsingException.class, () -> parser3.validate("{\"a\":1:2}"));
        assertThrows(ParsingException.class, () -> parser3.validate("{\"a\":1]"));
    }

    // ---------------------------------------------------------------- array / collection errors

    @Test
    public void testArrayStructuralErrors() {
        fails("[\"a\" \"b\"]", String[].class);
        fails("[\"a\" x, \"b\"]", String[].class);
        fails("[\"a\" {}]", Object[].class);
        fails("[\"a\" []]", Object[].class);
        fails("[\"a\" x]", String[].class);
        fails("[1, 2", String[].class);
        fails("[1, :]", String[].class);
    }

    @Test
    public void testArrayIntoOutputStructuralErrors() {
        final Object[] out = new Object[4];
        assertThrows(ParsingException.class, () -> parser3.parseInto("[\"a\" \"b\"]", out));
        assertThrows(ParsingException.class, () -> parser3.parseInto("[\"a\" x, \"b\"]", out));
        assertThrows(ParsingException.class, () -> parser3.parseInto("[\"a\" {}]", out));
        assertThrows(ParsingException.class, () -> parser3.parseInto("[\"a\" []]", out));
        assertThrows(ParsingException.class, () -> parser3.parseInto("[\"a\" x]", out));
        assertThrows(ParsingException.class, () -> parser3.parseInto("[1, 2", out));
        assertThrows(ParsingException.class, () -> parser3.parseInto("[1, :]", out));
    }

    @Test
    public void testArrayIntoOutputNestedArray() {
        final Object[] out = new Object[3];
        parser3.parseInto("[[1, 2], {\"k\":\"v\"}, \"s\"]", out);
        assertEquals(Arrays.asList(1, 2), out[0]);
        assertEquals(N.asMap("k", "v"), out[1]);
        assertEquals("s", out[2]);
    }

    @Test
    public void testArrayIntoOutputNestedArrayIgnoreNullOrEmpty() {
        final Object[] out = new Object[3];
        parser3.parseInto("[[], [3], \"s\"]", JsonDeserConfig.create().setIgnoreNullOrEmpty(true), out);
        assertEquals(Arrays.asList(3), out[0]);
        assertEquals("s", out[1]);
        assertNull(out[2]);
    }

    @Test
    public void testCollectionStructuralErrors() {
        fails("[\"a\" \"b\"]", List.class);
        fails("[\"a\" x, \"b\"]", List.class);
        fails("[\"a\" {}]", List.class);
        fails("[\"a\" []]", List.class);
        fails("[\"a\" x]", List.class);
        fails("[1, 2", List.class);
        fails("[1, :]", List.class);
    }

    @Test
    public void testPrimitiveListCommaAfterQuotedText() {
        assertThrows(ParsingException.class, () -> parser3.deserialize("[\"1\" x, 2]", com.landawn.abacus.util.IntList.class));
    }

    // ---------------------------------------------------------------- MapEntity / EntityId

    @Test
    public void testMapEntityErrors() {
        fails("{\"E\" x: {}}", MapEntity.class);
        fails("{: {}}", MapEntity.class);
        fails("{\"E\": {}", MapEntity.class);
        fails("{\"E\"\"F\": {}}", MapEntity.class);
        assertNull(parser3.deserialize("  ", MapEntity.class));
    }

    @Test
    public void testSeidErrors() {
        fails("{\"E\" x: {}}", Seid.class);
        fails("{: {}}", Seid.class);
        fails("{\"E\": {}", Seid.class);
        fails("{\"E\"\"F\": {}}", Seid.class);
    }

    // ---------------------------------------------------------------- Dataset

    @Test
    public void testRowDatasetErrors() {
        fails("[,1]", Dataset.class);
        fails("[{\"a\" x:1}]", Dataset.class);
        fails("[{\"a\":1:2}]", Dataset.class);
        fails("[{{\"a\":1}}]", Dataset.class);
        fails("[{[1]}]", Dataset.class);
        fails("[{\"a\":1}}", Dataset.class);
        fails("[[1]]", Dataset.class);
        fails("[{\"a\":1}", Dataset.class);
        fails("[1]", Dataset.class);
        assertNull(parser3.deserialize("  ", Dataset.class));
    }

    @Test
    public void testRowDatasetIgnoredNestedValues() {
        final JsonDeserConfig config = JsonDeserConfig.create().setIgnoredPropNames(Map.class, N.toSet("m", "l"));
        final Dataset ds = parser3.deserialize("[{\"a\":1, \"m\":{\"x\":1}, \"l\":[1,2]}]", config, Dataset.class);
        assertEquals(Arrays.asList("a"), ds.columnNames());
        assertEquals(1, ds.size());
    }

    @Test
    public void testColumnDatasetErrors() {
        fails("{\"zzz\":\"v\"}", Dataset.class);
        fails("{\"columnNames\":\"v\"}", Dataset.class);
        fails("{\"columnNames\":[\"a\"], \"columns\":{\"a\"::[1]}}", Dataset.class);
        fails("{\"columnNames\":[\"a\"], \"columns\":{,\"a\":[1]}}", Dataset.class);
        fails("{\"columnNames\":[\"a\"], \"columns\":{\"a\":[1]}", Dataset.class);
        fails("{\"columnNames\":[\"a\"], \"columns\":{\"a\":[1]}]", Dataset.class);
    }

    // ---------------------------------------------------------------- Sheet

    @Test
    public void testSheetUnquotedKeyTypes() {
        final Sheet<?, ?, ?> sheet = parser3.deserialize(
                "{\"rowKeyType\": String, \"columnKeyType\": String, \"rowKeySet\":[\"r\"], \"columnKeySet\":[\"c\"], \"columns\":{\"c\":[1]}}", Sheet.class);
        assertEquals(1, sheet.rowCount());
        assertEquals(1, sheet.columnCount());
    }

    @Test
    public void testSheetUnquotedKeyTypesAtEnd() {
        final Sheet<?, ?, ?> s1 = parser3.deserialize("{\"columnKeySet\":[], \"rowKeyType\": String}", Sheet.class);
        assertEquals(0, s1.rowCount());
        final Sheet<?, ?, ?> s2 = parser3.deserialize("{\"rowKeySet\":[], \"columnKeyType\": String}", Sheet.class);
        assertEquals(0, s2.columnCount());
    }

    @Test
    public void testSheetKeyTypeOrderErrors() {
        fails("{\"rowKeySet\":[\"r\"], \"rowKeyType\": String, \"columnKeySet\":[]}", Sheet.class);
        fails("{\"columnKeySet\":[\"c\"], \"columnKeyType\": String, \"rowKeySet\":[]}", Sheet.class);
        fails("{\"rowKeySet\":[\"r\"], \"rowKeyType\": String}", Sheet.class);
        fails("{\"columnKeySet\":[\"c\"], \"columnKeyType\": String}", Sheet.class);
        fails("{\"rowKeySet\":[], \"zzz\": 1}", Sheet.class);
        fails("{\"rowKeySet\":[], \"columnKeySet\": 1}", Sheet.class);
        fails("{\"rowKeySet\":[], \"columnKeySet\":[]", Sheet.class);
        fails("{\"rowKeySet\":[], \"columnKeySet\":[]]", Sheet.class);
        fails("{\"rowKeySet\":[], \"columns\":{\"c\":[1]}}", Sheet.class);
        fails("{\"columnKeySet\":[\"c\"], \"columns\":{\"c\"::[1]}}", Sheet.class);
        fails("{\"columnKeySet\":[\"c\"], \"columns\":{,\"c\":[1]}}", Sheet.class);
        fails("{\"columnKeySet\":[\"c\"], \"columns\":{\"c\":[1] x, \"d\":[2]}}", Sheet.class);
    }

    // ---------------------------------------------------------------- tuples

    @Test
    public void testTuplesInList() {
        final List<Triple<Integer, String, Long>> triples = parser3.deserialize("[[1, \"a\", 2]]", Type.of("List<Triple<Integer, String, Long>>"));
        assertEquals(Triple.of(1, "a", 2L), triples.get(0));

        final List<Tuple3<Integer, Integer, Integer>> t3 = parser3.deserialize("[[1,2,3]]", Type.of("List<Tuple3<Integer, Integer, Integer>>"));
        assertEquals(3, t3.get(0)._3);
        final List<Tuple4<Integer, Integer, Integer, Integer>> t4 = parser3.deserialize("[[1,2,3,4]]",
                Type.of("List<Tuple4<Integer, Integer, Integer, Integer>>"));
        assertEquals(4, t4.get(0)._4);
        final List<Tuple5<Integer, Integer, Integer, Integer, Integer>> t5 = parser3.deserialize("[[1,2,3,4,5]]",
                Type.of("List<Tuple5<Integer, Integer, Integer, Integer, Integer>>"));
        assertEquals(5, t5.get(0)._5);
        final List<Tuple6<Integer, Integer, Integer, Integer, Integer, Integer>> t6 = parser3.deserialize("[[1,2,3,4,5,6]]",
                Type.of("List<Tuple6<Integer, Integer, Integer, Integer, Integer, Integer>>"));
        assertEquals(6, t6.get(0)._6);
        final List<Tuple7<Integer, Integer, Integer, Integer, Integer, Integer, Integer>> t7 = parser3.deserialize("[[1,2,3,4,5,6,7]]",
                Type.of("List<Tuple7<Integer, Integer, Integer, Integer, Integer, Integer, Integer>>"));
        assertEquals(7, t7.get(0)._7);
        final List<Tuple8<Integer, Integer, Integer, Integer, Integer, Integer, Integer, Integer>> t8 = parser3.deserialize("[[1,2,3,4,5,6,7,8]]",
                Type.of("List<Tuple8<Integer, Integer, Integer, Integer, Integer, Integer, Integer, Integer>>"));
        assertEquals(8, t8.get(0)._8);
        final List<Tuple9<Integer, Integer, Integer, Integer, Integer, Integer, Integer, Integer, Integer>> t9 = parser3.deserialize("[[1,2,3,4,5,6,7,8,9]]",
                Type.of("List<Tuple9<Integer, Integer, Integer, Integer, Integer, Integer, Integer, Integer, Integer>>"));
        assertEquals(9, t9.get(0)._9);
    }

    @Test
    public void testTupleArityErrors() {
        assertThrows(ParsingException.class, () -> parser3.deserialize("[[1, \"a\", 2, \"x\"]]", Type.of("List<Triple<Integer, String, Long>>")));
        assertThrows(ParsingException.class, () -> parser3.deserialize("[[1, \"a\", 2, 3]]", Type.of("List<Triple<Integer, String, Long>>")));
        assertThrows(ParsingException.class, () -> parser3.deserialize("[[1, \"a\" : 2]]", Type.of("List<Triple<Integer, String, Long>>")));
    }

    // ---------------------------------------------------------------- stream

    @Test
    public void testStreamWhitespaceReaderIsEmpty() {
        try (Stream<Map<String, Object>> s = parser3.stream(new StringReader("   "), true, Type.of("Map<String, Object>"))) {
            assertEquals(0, s.count());
        }
    }

    @Test
    public void testStreamStructuredElementMissingClosingBracket() {
        assertThrows(ParsingException.class, () -> {
            try (Stream<Map<String, Object>> s = parser3.stream("[{\"a\":1}", Type.of("Map<String, Object>"))) {
                s.toList();
            }
        });
    }

    @Test
    public void testStreamTrailingNullAfterStructured() {
        try (Stream<Map<String, Object>> s = parser3.stream("[{\"a\":1},null]", Type.of("Map<String, Object>"))) {
            final List<Map<String, Object>> list = s.toList();
            assertEquals(2, list.size());
            assertEquals(N.asMap("a", 1), list.get(0));
            assertNull(list.get(1));
        }
    }

    // ---------------------------------------------------------------- serialization

    @Test
    public void testSerializeUnbracketedCollectionRoot() {
        final JsonSerConfig config = JsonSerConfig.create().setBracketRootValue(false);
        assertEquals("1, 2", parser3.serialize(Arrays.asList(1, 2), config));
        assertEquals("s", parser3.serialize("s", config));
    }

    @Test
    public void testSerializeUnbracketedCollectionRootToWriter() {
        final JsonSerConfig config = JsonSerConfig.create().setBracketRootValue(false);
        final java.io.StringWriter sw = new java.io.StringWriter();
        parser3.serialize(Arrays.asList(1, 2), config, sw);
        assertEquals("1, 2", sw.toString());

        final java.io.StringWriter sw2 = new java.io.StringWriter();
        parser3.serialize(N.asMap("k", 1), config, sw2);
        assertEquals("\"k\": 1", sw2.toString());
    }

    @Test
    public void testSerializeCharArrayWithSingleQuote() {
        final JsonSerConfig config = JsonSerConfig.create().setCharQuotation('\'');
        assertEquals("['a', '\\'']", parser3.serialize(new char[] { 'a', '\'' }, config));
    }

    @Test
    public void testSerializeBeanExclusionDefault() {
        final GapBean bean = new GapBean();
        bean.setA("x");
        final JsonSerConfig config = JsonSerConfig.create().setExclusion(Exclusion.DEFAULT);
        assertEquals("{\"a\": \"x\"}", parser3.serialize(bean, config));
        bean.setN(5);
        assertEquals("{\"a\": \"x\", \"n\": 5}", parser3.serialize(bean, config));
    }

    @Test
    public void testSerializeBeanUnquotedNullProps() {
        final GapBean bean = new GapBean();
        final JsonSerConfig c1 = JsonSerConfig.create().setQuotePropName(false).setExclusion(Exclusion.NONE);
        assertEquals("{a: null, n: 0, list: null}", parser3.serialize(bean, c1));
        final JsonSerConfig c2 = JsonSerConfig.create().setQuotePropName(false).setExclusion(Exclusion.NONE).setWriteNullToEmpty(true);
        assertEquals("{a: \"\", n: 0, list: []}", parser3.serialize(bean, c2));
    }

    @Test
    public void testSerializeNestedBeanWrapRootPretty() {
        final Holder2 h = new Holder2();
        final GapBean bean = new GapBean();
        bean.setA("x");
        h.setInner(bean);
        final List<Holder2> list = new ArrayList<>();
        list.add(h);
        final JsonSerConfig config = JsonSerConfig.create().setWrapRootValue(true).setPrettyFormat(true);
        final String json = parser3.serialize(list, config);
        assertTrue(json.contains("GapBean"), json);
        assertTrue(json.contains("Holder"), json);
    }

    @Test
    public void testSerializeSheetMixedKeyTypes() {
        final Sheet<Object, Object, Object> sheet = Sheet.rows(N.asList((Object) "r", 1), N.asList((Object) "c", 2), new Object[][] { { 1, 2 }, { 3, 4 } });
        final String json = parser3.serialize(sheet, JsonSerConfig.create().setWriteRowColumnKeyType(true));
        assertTrue(json.contains("\"rowKeyType\": null"), json);
        assertTrue(json.contains("\"columnKeyType\": null"), json);
        assertFalse(json.isEmpty());
    }

    @Test
    public void testDeserializeObjectRootFromReader() {
        final Object map = parser3.deserialize(new StringReader("{\"a\":1}"), Object.class);
        assertEquals(N.asMap("a", 1), map);
        final Object list = parser3.deserialize(new StringReader("[1,2]"), Object.class);
        assertEquals(Arrays.asList(1, 2), list);
        final Map<String, Object> lm = new LinkedHashMap<>();
        lm.put("a", 1);
        assertEquals(lm, parser3.parse("{\"a\":1}", Object.class));
    }

    // ---------------------------------------------------------------- batch 2

    public static class MapHolder {
        private Map<String, Object> m;

        public Map<String, Object> getM() {
            return m;
        }

        public void setM(final Map<String, Object> m) {
            this.m = m;
        }
    }

    private static final class FailingOutputStream extends java.io.OutputStream {
        @Override
        public void write(final int b) throws java.io.IOException {
            throw new java.io.IOException("boom");
        }

        @Override
        public void write(final byte[] b, final int off, final int len) throws java.io.IOException {
            throw new java.io.IOException("boom");
        }

        @Override
        public void flush() throws java.io.IOException {
            throw new java.io.IOException("boom");
        }
    }

    private static final class FailingWriter extends java.io.Writer {
        @Override
        public void write(final char[] cbuf, final int off, final int len) throws java.io.IOException {
            throw new java.io.IOException("boom");
        }

        @Override
        public void write(final String str) throws java.io.IOException {
            throw new java.io.IOException("boom");
        }

        @Override
        public void flush() throws java.io.IOException {
            throw new java.io.IOException("boom");
        }

        @Override
        public void close() {
        }
    }

    @Test
    public void testParseSerializableCollectionAndObjectRoots() {
        final List<String> list = parser3.parse("[\"a\", \"b\"]", Type.of("List<String>"));
        assertEquals(Arrays.asList("a", "b"), list);
        assertEquals(Arrays.asList(1, 2), parser3.parse("[1, 2]", Object.class));
    }

    @Test
    public void testValidateEmptyAndScalar() {
        parser3.validate("");
        assertThrows(ParsingException.class, () -> parser3.parse("\"x\"", Object.class));
        parser3.validate("[1, {\"a\": [2]}]");
        assertThrows(ParsingException.class, () -> parser3.validate("[1] 2"));
    }

    @Test
    public void testRowDatasetMoreErrors() {
        fails("[{\"a\":\"1\":2}]", Dataset.class);
        fails("[{\"a\":1]", Dataset.class);
        fails("[{,\"a\":1}]", Dataset.class);
    }

    @Test
    public void testMapEntitySingleQuotedSecondName() {
        fails("{'E' 'F': {}}", MapEntity.class);
    }

    @Test
    public void testBeanSlotFedArray() {
        assertThrows(RuntimeException.class, () -> parser3.deserialize("{\"inner\":[1]}", Holder2.class));
    }

    @Test
    public void testStreamMissingClosingBracketAfterComma() {
        assertThrows(ParsingException.class, () -> {
            try (Stream<Map<String, Object>> s = parser3.stream("[{\"a\":1},", Type.of("Map<String, Object>"))) {
                s.toList();
            }
        });
        assertThrows(ParsingException.class, () -> {
            try (Stream<Map<String, Object>> s = parser3.stream("[", Type.of("Map<String, Object>"))) {
                s.toList();
            }
        });
    }

    @Test
    public void testSheetWhitespaceIsNull() {
        assertNull(parser3.deserialize("   ", Sheet.class));
    }

    @Test
    public void testSerializeEnumAndArraysUnbracketed() {
        final JsonSerConfig config = JsonSerConfig.create().setBracketRootValue(false);
        assertEquals("\"SECONDS\"", parser3.serialize(java.util.concurrent.TimeUnit.SECONDS, config));
        assertEquals("'a', '\\''", parser3.serialize(new char[] { 'a', '\'' }, JsonSerConfig.create().setBracketRootValue(false).setCharQuotation('\'')));
        assertEquals("\"x\", \"y\"", parser3.serialize(new String[] { "x", "y" }, config));
    }

    @Test
    public void testSerializeToFailingOutputs(@org.junit.jupiter.api.io.TempDir final java.nio.file.Path dir) throws Exception {
        final java.io.File blocker = dir.resolve("blocker.txt").toFile();
        java.nio.file.Files.writeString(blocker.toPath(), "x");
        // the parent "directory" is a regular file, so the output cannot be created
        final java.io.File d = new java.io.File(blocker, "child.json");
        assertThrows(com.landawn.abacus.exception.UncheckedIOException.class, () -> parser3.serialize(null, null, new FailingOutputStream()));
        assertThrows(com.landawn.abacus.exception.UncheckedIOException.class, () -> parser3.serialize(null, null, new FailingWriter()));
        assertThrows(com.landawn.abacus.exception.UncheckedIOException.class, () -> parser3.serialize(null, null, d));
        assertThrows(com.landawn.abacus.exception.UncheckedIOException.class, () -> parser3.serialize("s", null, d));
        assertThrows(com.landawn.abacus.exception.UncheckedIOException.class, () -> parser3.serialize(Arrays.asList(1), null, d));

        assertThrows(com.landawn.abacus.exception.UncheckedIOException.class, () -> parser3.serialize("s", null, new FailingOutputStream()));
        assertThrows(com.landawn.abacus.exception.UncheckedIOException.class, () -> parser3.serialize(Arrays.asList(1), null, new FailingOutputStream()));
        assertThrows(com.landawn.abacus.exception.UncheckedIOException.class, () -> parser3.serialize("s", null, new FailingWriter()));
        assertThrows(com.landawn.abacus.exception.UncheckedIOException.class, () -> parser3.serialize(Arrays.asList(1), null, new FailingWriter()));
    }

    @Test
    public void testStreamHasNextTwice() {
        try (Stream<Map<String, Object>> s = parser3.stream("[{\"a\":1}]", Type.of("Map<String, Object>"))) {
            final java.util.Iterator<Map<String, Object>> it = s.iterator();
            assertTrue(it.hasNext());
            assertTrue(it.hasNext());
            assertEquals(N.asMap("a", 1), it.next());
            assertFalse(it.hasNext());
        }
    }

    @Test
    public void testStreamFileWithObjectRootClosesReader(@org.junit.jupiter.api.io.TempDir final java.nio.file.Path dir) throws Exception {
        final java.io.File f = dir.resolve("obj.json").toFile();
        java.nio.file.Files.writeString(f.toPath(), "{\"a\":1}");
        assertThrows(UnsupportedOperationException.class, () -> parser3.stream(f, null, Type.of("Map<String, Object>")));
    }

    @Test
    public void testStreamReaderNumberFollowedByNonAsciiText() {
        final List<?> list = parser3.deserialize(new StringReader("[1é, 2]"), List.class);
        assertEquals(Arrays.asList("1é", 2), list);
        assertThrows(ParsingException.class, () -> parser3.deserialize(new StringReader("[1x"), List.class));
    }

    @Test
    public void testSubclassParserReadsScalarRoots() {
        final JsonParserImpl sub = new JsonParserImpl() {
        };
        assertEquals("abc", sub.parse("abc", String.class));
        assertEquals(Integer.valueOf(12), sub.deserialize("12", Integer.class));
        assertEquals(Integer.valueOf(7), sub.deserialize(new StringReader("7"), Integer.class));
        assertEquals("[1, 2]", sub.serialize(new int[] { 1, 2 }));
        assertEquals("[1, 2]", sub.serialize(com.landawn.abacus.util.IntList.of(1, 2)));
    }

    @Test
    public void testDeserializeRangeWithType() {
        final JsonParser parser = ParserFactory.createJsonParser();
        final String src = "xx[1,2,3]yy";
        final List<Integer> r1 = parser.deserialize(src, 2, 9, Type.ofList(Integer.class));
        assertEquals(List.of(1, 2, 3), r1);

        final List<Integer> r2 = parser.deserialize(src, 2, 9, new JsonDeserConfig(), Type.ofList(Integer.class));
        assertEquals(List.of(1, 2, 3), r2);
    }

    private static PrimitiveJsonBuffer buffer2(final Class<?> arrayClass) {
        final Type<?> arrayType = Type.of(arrayClass);
        final PrimitiveJsonBuffer b = PrimitiveJsonBuffer.create(arrayType, arrayType.elementType());
        assertNotNull(b);
        return b;
    }

    @Test
    public void testCreateRejectsMismatches() {
        assertNull(PrimitiveJsonBuffer.create(null, Type.of(int.class)));
        assertNull(PrimitiveJsonBuffer.create(Type.of(int[].class), null));
        assertNull(PrimitiveJsonBuffer.create(Type.of(int[].class), Type.of(long.class)));
        assertNull(PrimitiveJsonBuffer.createList(Type.of(List.class)));
    }

    @Test
    public void testGetForEveryPrimitive() {
        final Object[][] cases = { { boolean[].class, true }, { char[].class, 'c' }, { byte[].class, (byte) 3 }, { short[].class, (short) 4 },
                { int[].class, 5 }, { long[].class, 6L }, { float[].class, 7f }, { double[].class, 8d } };
        for (final Object[] c : cases) {
            final PrimitiveJsonBuffer b = buffer2((Class<?>) c[0]);
            b.add(c[1]);
            assertEquals(1, b.size());
            assertEquals(c[1], b.get(0));
            assertNotNull(b.array());
            assertNotNull(b.primitiveList());
        }
        final PrimitiveJsonBuffer ints = buffer2(int[].class);
        ints.add(1);
        ints.add(2);
        assertArrayEquals(new int[] { 1, 2 }, (int[]) ints.array());
    }

    public static class FormattedLongPropBean {
        @com.landawn.abacus.annotation.JsonXmlField(numberFormat = "#,##0")
        private long amount;

        @com.landawn.abacus.annotation.JsonXmlField(dateFormat = "long")
        private long epochMillis;

        public long getAmount() {
            return amount;
        }

        public void setAmount(final long amount) {
            this.amount = amount;
        }

        public long getEpochMillis() {
            return epochMillis;
        }

        public void setEpochMillis(final long epochMillis) {
            this.epochMillis = epochMillis;
        }
    }

    public static class RawJsonPayloadBean {
        @com.landawn.abacus.annotation.JsonXmlField(isJsonRawValue = true)
        private String raw;

        public String getRaw() {
            return raw;
        }

        public void setRaw(final String raw) {
            this.raw = raw;
        }
    }

    private static Object invokeReadFormattedValue(final JsonParserImpl impl, final String jsonToken, final boolean nullToEmpty,
            final ParserUtil.PropInfo propInfo, final Type<?> valueType) {
        final JsonReader jr = JsonStringReader.parse(jsonToken, new char[64]);
        try {
            final int token = jr.nextToken(Type.of(String.class));
            if (token == JsonReader.START_DOUBLE_QUOTE || token == JsonReader.START_SINGLE_QUOTE) {
                jr.nextToken(Type.of(String.class));
            }
            return impl.readValue(jr, nullToEmpty, propInfo, valueType);
        } finally {
            jr.close();
        }
    }

    @Test
    public void testReadValue_formattedLongDateVsNumberFormatAndNullToEmpty() {
        final JsonDeserConfig overrideToBoxedLong = JsonDeserConfig.create().setValueType("amount", Long.class);

        // numberFormat on primitive long must NOT treat "" or "null" text as absent even when valueType is non-primitive
        assertThrows(ParsingException.class, () -> parser.deserialize("{\"amount\":\"\"}", overrideToBoxedLong, FormattedLongPropBean.class));
        assertThrows(ParsingException.class, () -> parser.deserialize("{\"amount\":\"null\"}", overrideToBoxedLong, FormattedLongPropBean.class));
        assertEquals(1234L, parser.deserialize("{\"amount\":\"1,234\"}", overrideToBoxedLong, FormattedLongPropBean.class).getAmount());
        assertEquals(0L, parser.deserialize("{\"amount\":null}", overrideToBoxedLong, FormattedLongPropBean.class).getAmount());

        final JsonParserImpl impl = new JsonParserImpl() {
        };
        final ParserUtil.BeanInfo beanInfo = ParserUtil.getBeanInfo(FormattedLongPropBean.class);
        final ParserUtil.PropInfo amountProp = beanInfo.getPropInfo("amount");
        final ParserUtil.PropInfo dateProp = beanInfo.getPropInfo("epochMillis");

        assertThrows(ParsingException.class, () -> invokeReadFormattedValue(impl, "\"\"", false, amountProp, Type.of(Long.class)));
        assertThrows(ParsingException.class, () -> invokeReadFormattedValue(impl, "\"null\"", false, amountProp, Type.of(Long.class)));
        assertNull(invokeReadFormattedValue(impl, "null", false, amountProp, Type.of(Long.class)));
        assertEquals("", invokeReadFormattedValue(impl, "null", true, amountProp, Type.of(String.class)));

        // dateFormat on primitive long with non-primitive valueType avoids coercing absent markers to 0L and honors nullToEmpty
        for (final String marker : new String[] { "null", "\"\"", "\"null\"", "\"NULL\"" }) {
            assertNull(invokeReadFormattedValue(impl, marker, false, dateProp, Type.of(Long.class)), marker);
            assertEquals("", invokeReadFormattedValue(impl, marker, true, dateProp, Type.of(String.class)), marker);
        }
        assertEquals(1704067200000L, invokeReadFormattedValue(impl, "\"1704067200000\"", false, dateProp, Type.of(Long.class)));
    }

    @Test
    public void testReadSheet_emptyColumnsAndTrailingKeyTypeProperties() {
        // Empty columns: {} must be rejected when columnKeySet is non-empty
        final ParsingException emptyColsEx = assertThrows(ParsingException.class,
                () -> parser.deserialize("{\"rowKeySet\":[\"r1\"],\"columnKeySet\":[\"c1\"],\"columns\":{}}", Sheet.class));
        assertTrue(emptyColsEx.getMessage().contains("columns"), emptyColsEx.getMessage());

        // rowKeyType / columnKeyType as the last property before '}' (unquoted and quoted)
        final Sheet<?, ?, ?> rowTypeOnlyUnquoted = parser.deserialize("{\"rowKeyType\": Integer}", Sheet.class);
        assertTrue(rowTypeOnlyUnquoted.isEmpty());
        final Sheet<?, ?, ?> colTypeOnlyUnquoted = parser.deserialize("{\"columnKeyType\": Long}", Sheet.class);
        assertTrue(colTypeOnlyUnquoted.isEmpty());
        final Sheet<?, ?, ?> rowTypeOnlyQuoted = parser.deserialize("{\"rowKeyType\": \"Integer\"}", Sheet.class);
        assertTrue(rowTypeOnlyQuoted.isEmpty());
        final Sheet<?, ?, ?> colTypeOnlyQuoted = parser.deserialize("{\"columnKeyType\": \"Long\"}", Sheet.class);
        assertTrue(colTypeOnlyQuoted.isEmpty());

        // Ordering violation when rowKeyType / columnKeyType appears last (unquoted) after its keySet
        assertThrows(ParsingException.class, () -> parser.deserialize("{\"rowKeySet\":[\"r1\"],\"rowKeyType\": Integer}", Sheet.class));
        assertThrows(ParsingException.class, () -> parser.deserialize("{\"columnKeySet\":[\"c1\"],\"columnKeyType\": Long}", Sheet.class));
    }

    @Test
    public void testWriteUnbracketedRootCollectionAndArray_circularRefAndMaxDepth() {
        final JsonSerConfig unbracketedStrict = JsonSerConfig.create().setBracketRootValue(false);
        final JsonSerConfig unbracketedCircular = JsonSerConfig.create().setBracketRootValue(false).setCircularReferenceSupported(true);

        // Self-referencing root Object[]
        final Object[] cyclicArray = new Object[2];
        cyclicArray[0] = "ok";
        cyclicArray[1] = cyclicArray;
        assertThrows(ParsingException.class, () -> parser.serialize(cyclicArray, unbracketedStrict));
        assertEquals("\"ok\", null", parser.serialize(cyclicArray, unbracketedCircular));

        // Self-referencing root Collection
        final List<Object> cyclicList = new ArrayList<>();
        cyclicList.add("ok");
        cyclicList.add(cyclicList);
        assertThrows(ParsingException.class, () -> parser.serialize(cyclicList, unbracketedStrict));
        assertEquals("\"ok\", null", parser.serialize(cyclicList, unbracketedCircular));

        // Non-cyclic deeply nested Object[] exceeding MAX_SERIALIZATION_DEPTH
        Object[] deepArray = new Object[] { "leaf" };
        for (int i = 0; i < JsonParserImpl.MAX_SERIALIZATION_DEPTH + 5; i++) {
            deepArray = new Object[] { deepArray };
        }
        final Object[] rootDeepArray = deepArray;
        assertThrows(ParsingException.class, () -> parser.serialize(rootDeepArray, unbracketedStrict));

        // Non-cyclic deeply nested Collection exceeding MAX_SERIALIZATION_DEPTH
        List<Object> deepList = new ArrayList<>();
        deepList.add("leaf");
        for (int i = 0; i < JsonParserImpl.MAX_SERIALIZATION_DEPTH + 5; i++) {
            final List<Object> wrapper = new ArrayList<>(1);
            wrapper.add(deepList);
            deepList = wrapper;
        }
        final List<Object> rootDeepList = deepList;
        assertThrows(ParsingException.class, () -> parser.serialize(rootDeepList, unbracketedStrict));

        // Thread-local depth counter is cleanly restored after failure
        assertEquals("\"a\", \"b\"", parser.serialize(new Object[] { "a", "b" }, unbracketedStrict));
        assertEquals("\"a\", \"b\"", parser.serialize(List.of("a", "b"), unbracketedStrict));
    }

    @Test
    public void testReadRawJsonValue_enforcesMaxNestingDepth() {
        final String atLimit = "[".repeat(256) + "]".repeat(256);
        assertEquals(atLimit, parser.deserialize("{\"raw\":" + atLimit + "}", RawJsonPayloadBean.class).getRaw());
        assertThrows(ParsingException.class, () -> parser.deserialize("{\"raw\":[" + atLimit + "]}", RawJsonPayloadBean.class));

        final int excessDepth = 300;
        final String deepArraysJson = "{\"raw\":" + "[".repeat(excessDepth) + "]".repeat(excessDepth) + "}";
        final ParsingException arrayDepthEx = assertThrows(ParsingException.class, () -> parser.deserialize(deepArraysJson, RawJsonPayloadBean.class));
        assertTrue(arrayDepthEx.getMessage().contains("nesting depth"), arrayDepthEx.getMessage());

        final String deepObjectsJson = "{\"raw\":" + "{\"a\":".repeat(excessDepth) + "1" + "}".repeat(excessDepth) + "}";
        final ParsingException objDepthEx = assertThrows(ParsingException.class, () -> parser.deserialize(deepObjectsJson, RawJsonPayloadBean.class));
        assertTrue(objDepthEx.getMessage().contains("nesting depth"), objDepthEx.getMessage());

        // Shallow raw JSON still deserializes cleanly
        final RawJsonPayloadBean shallow = parser.deserialize("{\"raw\":[1,{\"a\":2}]}", RawJsonPayloadBean.class);
        assertEquals("[1, {\"a\": 2}]", shallow.getRaw());
    }

    public static final class MapAndSiblingBean {
        private Map<Integer, Long> typedMap;
        private Object openProp;

        public Map<Integer, Long> getTypedMap() {
            return typedMap;
        }

        public void setTypedMap(final Map<Integer, Long> typedMap) {
            this.typedMap = typedMap;
        }

        public Object getOpenProp() {
            return openProp;
        }

        public void setOpenProp(final Object openProp) {
            this.openProp = openProp;
        }
    }

    @Test
    public void testIgnoredNestedContainerEnforcesNestingDepth() {
        // A discarded container counts its own nesting level exactly like a read one: 256 nested levels below the
        // root are accepted and 257 are rejected (MAX_NESTING_DEPTH = 256) on both paths. A far deeper input would
        // be rejected even when the discarded container's own level went uncounted, so test the exact boundary.
        final JsonDeserConfig cfg = JsonDeserConfig.create().setIgnoreUnmatchedProperty(true);
        final JsonDeserConfig ignoreKeyCfg = JsonDeserConfig.create().setIgnoredPropNames(Map.class, Set.of("skip"));

        for (final int depth : new int[] { 256, 257 }) {
            final String arrays = "[".repeat(depth) + "]".repeat(depth);
            final String objects = "{\"a\":".repeat(depth) + "1" + "}".repeat(depth);
            final List<String> beanInputs = List.of("{\"unknown\":" + arrays + ",\"openProp\":\"ok\"}", "{\"unknown\":" + objects + ",\"openProp\":\"ok\"}",
                    "{\"openProp\":" + arrays + "}", "{\"openProp\":" + objects + "}");
            final List<String> mapInputs = List.of("{\"skip\":" + objects + ",\"keep\":1}", "{\"skip\":" + arrays + ",\"keep\":1}",
                    "{\"keep\":" + objects + "}", "{\"keep\":" + arrays + "}");

            for (final String json : beanInputs) {
                if (depth == 256) {
                    assertNotNull(parser.deserialize(json, cfg, MapAndSiblingBean.class));
                } else {
                    final ParsingException ex = assertThrows(ParsingException.class, () -> parser.deserialize(json, cfg, MapAndSiblingBean.class));
                    assertTrue(ex.getMessage().contains("nesting depth"), ex.getMessage());
                }
            }

            for (final String json : mapInputs) {
                if (depth == 256) {
                    assertNotNull(parser.deserialize(json, ignoreKeyCfg, Map.class));
                } else {
                    final ParsingException ex = assertThrows(ParsingException.class, () -> parser.deserialize(json, ignoreKeyCfg, Map.class));
                    assertTrue(ex.getMessage().contains("nesting depth"), ex.getMessage());
                }
            }
        }
    }

    public static final class MapAndSiblingHolder {
        private Map<Integer, MapAndSiblingBean> beans;

        public Map<Integer, MapAndSiblingBean> getBeans() {
            return beans;
        }

        public void setBeans(final Map<Integer, MapAndSiblingBean> beans) {
            this.beans = beans;
        }
    }

    @Test
    public void testSynthesizedMapTypesDoNotLeakToSiblingOpenProperty() {
        final String json = "{\"typedMap\":{\"1\":10},\"openProp\":{\"k\":\"v\"}}";
        final MapAndSiblingBean bean = parser.deserialize(json, MapAndSiblingBean.class);

        assertEquals(Map.of(1, 10L), bean.getTypedMap());
        assertTrue(bean.getOpenProp() instanceof Map);
        @SuppressWarnings("unchecked")
        final Map<Object, Object> openMap = (Map<Object, Object>) bean.getOpenProp();
        assertEquals("v", openMap.get("k"));

        // The plain JSON parser never applies the global map types to an Object slot, so the leak is observable
        // only through the compact (XML-embedded) JSON parser, whose global map types fill open slots at any level.
        // The Integer/MapAndSiblingBean types synthesized for the typed holder map must not reach the bean's open
        // property: its map keeps String keys and String values (they used to be read as Integer and bean).
        final JsonParser compact = new AbstractXmlParser.CompactJsonParser();
        final MapAndSiblingHolder holder = compact.deserialize("{\"beans\":{\"7\":{\"typedMap\":{\"1\":10},\"openProp\":{\"2\":\"v\"}}}}",
                MapAndSiblingHolder.class);
        final MapAndSiblingBean nested = holder.getBeans().get(7);
        assertEquals(Map.of(1, 10L), nested.getTypedMap());
        assertEquals(Map.of("2", "v"), nested.getOpenProp());
    }

    @Test
    public void testReadBracedValueBodyRejectsObjectForCollectionAndArray() {
        assertThrows(ParsingException.class,
                () -> parser.deserialize("{\"k\":{\"a\":1}}", new com.landawn.abacus.util.TypeReference<Map<String, List<String>>>() {
                }.type()));
        assertThrows(ParsingException.class, () -> parser.deserialize("{\"k\":{\"a\":1}}", new com.landawn.abacus.util.TypeReference<Map<String, String[]>>() {
        }.type()));
    }

    @Test
    public void testParseIntoMapAndCopyOnWriteCollectionPopulatesInPlace() {
        final Map<String, Integer> mapTarget = new LinkedHashMap<>();
        parser.parseInto("{\"a\":1,\"b\":2}", JsonDeserConfig.create().setMapValueType(Integer.class), mapTarget);
        assertEquals(Map.of("a", 1, "b", 2), mapTarget);

        // Behaviour guards (they also pass on r148): a copy-on-write output is filled in place, never replaced
        // by a bulk-built copy.
        final List<String> cowList = new java.util.concurrent.CopyOnWriteArrayList<>();
        parser.parseInto("[\"x\",\"y\"]", JsonDeserConfig.create().setElementType(String.class), cowList);
        assertEquals(List.of("x", "y"), cowList);

        final Set<String> cowSet = new java.util.concurrent.CopyOnWriteArraySet<>();
        parser.parseInto("[\"x\",\"y\",\"x\"]", JsonDeserConfig.create().setElementType(String.class), cowSet);
        assertEquals(Set.of("x", "y"), cowSet);

        // A map output is read as a plain Map target and returned as is: the creator/converter pair of the output's
        // class is not consulted. A list-valued output used to get the compact parser's guarded pair, whose
        // converter then cast the caller's map to the guard wrapper (ClassCastException).
        final org.springframework.util.LinkedMultiValueMap<String, Object> multiValueTarget = new org.springframework.util.LinkedMultiValueMap<>();
        new AbstractXmlParser.CompactJsonParser().parseInto("{\"a\":[1,2],\"b\":[\"x\"]}", JsonDeserConfig.create(), multiValueTarget);
        assertEquals(List.of(1, 2), multiValueTarget.get("a"));
        assertEquals(List.of("x"), multiValueTarget.get("b"));
    }

    @Test
    public void testReadDatasetColumnAndRowOriented() {
        final Dataset rowDs = parser.deserialize("[{\"id\":1,\"name\":\"a\"},{\"id\":2,\"name\":\"b\"}]", Dataset.class);
        assertEquals(2, rowDs.size());
        assertEquals(List.of("id", "name"), rowDs.columnNames());

        final Dataset colDs = parser.deserialize("{\"columnNames\":[\"id\",\"name\"],\"columns\":{\"id\":[1,2],\"name\":[\"a\",\"b\"]}}", Dataset.class);
        assertEquals(2, colDs.size());
        assertEquals(List.of("id", "name"), colDs.columnNames());
        assertEquals("b", colDs.get(1, 1));
    }

    @Test
    public void testParseIntoEmptyOrNullAndReadMapUnquotedNullKeyWithConfig() {
        final String[] zeroArr = new String[0];
        parser.parseInto((String) null, JsonDeserConfig.create(), zeroArr);
        parser.parseInto("", JsonDeserConfig.create(), zeroArr);
        assertEquals(0, zeroArr.length);

        final Object[] objArr = new Object[] { "keep" };
        parser.parseInto((String) null, JsonDeserConfig.create(), objArr);
        parser.parseInto("", JsonDeserConfig.create(), objArr);
        assertEquals("keep", objArr[0]);

        final List<String> col = new java.util.ArrayList<>();
        parser.parseInto((String) null, JsonDeserConfig.create(), col);
        parser.parseInto("", JsonDeserConfig.create(), col);
        assertTrue(col.isEmpty());

        // Unquoted null key in readMap with null-hostile Set.of(...) in ignoredPropNames and valueType config
        final JsonDeserConfig cfg = JsonDeserConfig.create().setIgnoredPropNames(Map.class, Set.of("skip")).setValueType("v", Type.of(Long.class));
        final Map<String, Object> strKeyMap = parser.deserialize("{null: 1, \"skip\": 2, \"v\": 3}", cfg,
                new com.landawn.abacus.util.TypeReference<Map<String, Object>>() {
                }.type());
        assertTrue(strKeyMap.containsKey(null));
        assertEquals(1, strKeyMap.get(null));
        assertFalse(strKeyMap.containsKey("skip"));
        assertEquals(3L, strKeyMap.get("v"));

        final Map<Integer, Object> intKeyMap = parser.deserialize("{null: 10, 5: 20}", cfg, new com.landawn.abacus.util.TypeReference<Map<Integer, Object>>() {
        }.type());
        assertTrue(intKeyMap.containsKey(null));
        assertEquals(10, intKeyMap.get(null));
        assertEquals(20, intKeyMap.get(5));
    }

    public static class WriteNullToEmptyTypeOverrideBean {
        @com.landawn.abacus.annotation.JsonXmlField(type = "String")
        private Object textProp;

        public Object getTextProp() {
            return textProp;
        }

        public void setTextProp(final Object textProp) {
            this.textProp = textProp;
        }
    }

    @Test
    public void testWriteBeanWriteNullToEmptyUsesJsonXmlType() {
        final WriteNullToEmptyTypeOverrideBean bean = new WriteNullToEmptyTypeOverrideBean();
        final String json = parser.serialize(bean, JsonSerConfig.create().setExclusion(Exclusion.NONE).setWriteNullToEmpty(true));
        assertEquals("{\"textProp\": \"\"}", json);
    }

    @Test
    public void testWriteNullToEmptyUsesJsonXmlTypeWhenTypeAnnotationDisagrees() {
        // @Type says String but @JsonXmlField(type) says BigDecimal / List<String>: writeNullToEmpty follows the jsonXmlType
        // (no empty value for a number, [] for a list), where r162 followed the String @Type and wrote "" for both.
        final String json = parser.serialize(new ParserUtilTest.TypeAndJsonXmlTypeDisagreeBean(),
                JsonSerConfig.create().setExclusion(Exclusion.NONE).setWriteNullToEmpty(true));
        assertEquals("{\"amount\": null, \"names\": []}", json);
    }

    // Review 2026-11-28: a failing flush in Objectory.recycle(bw) must not mask the failure that aborted serialization.
    @Test
    public void testSerializeToStreamOrWriter_recycleFlushFailureIsSuppressedIntoPrimaryFailure() {
        final Map<String, Object> map = new LinkedHashMap<>();
        map.put("ok", "1");
        map.put("bad", new java.util.AbstractList<Object>() {
            @Override
            public Object get(final int index) {
                throw new IllegalStateException("primary");
            }

            @Override
            public int size() {
                return 1;
            }
        });

        final java.io.OutputStream failingOut = new java.io.OutputStream() {
            @Override
            public void write(final int b) throws IOException {
                throw new IOException("stream closed");
            }
        };
        final Writer failingWriter = new Writer() {
            @Override
            public void write(final char[] cbuf, final int off, final int len) throws IOException {
                throw new IOException("writer closed");
            }

            @Override
            public void flush() throws IOException {
                throw new IOException("writer closed");
            }

            @Override
            public void close() {
            }
        };

        final IllegalStateException fromStream = assertThrows(IllegalStateException.class, () -> parser.serialize(map, null, failingOut));
        assertEquals("primary", fromStream.getMessage());
        assertEquals(1, fromStream.getSuppressed().length);
        Assertions.assertInstanceOf(UncheckedIOException.class, fromStream.getSuppressed()[0]);

        final IllegalStateException fromWriter = assertThrows(IllegalStateException.class, () -> parser.serialize(map, null, failingWriter));
        assertEquals("primary", fromWriter.getMessage());
        assertEquals(1, fromWriter.getSuppressed().length);
        Assertions.assertInstanceOf(UncheckedIOException.class, fromWriter.getSuppressed()[0]);

        // Without a primary failure the flush failure itself still propagates.
        assertThrows(UncheckedIOException.class, () -> parser.serialize(Map.of("a", "1"), null, failingOut));
        assertThrows(UncheckedIOException.class, () -> parser.serialize(Map.of("a", "1"), null, failingWriter));
    }

    /**
     * A direct {@link AbstractJsonParser} subclass that implements only its abstract methods (delegating to a
     * {@link JsonParserImpl} and recording each delegated call), so the base class's own parse/deserialize overloads run -
     * {@code JsonParserImpl} overrides {@code parse(String, JsonDeserConfig, Class)} and
     * {@code deserialize(String, int, int, JsonDeserConfig, Class)}, so its tests never reach them.
     */
    static final class BaseOnlyJsonParser extends AbstractJsonParser {
        private final JsonParserImpl impl = new JsonParserImpl();
        final List<String> calls = new ArrayList<>();

        @Override
        public <T> T parse(final String source, final JsonDeserConfig config, final Type<? extends T> targetType) {
            calls.add("parse(String,config,Type) " + source);
            return impl.parse(source, config, targetType);
        }

        @Override
        public <T> T deserialize(final String source, final JsonDeserConfig config, final Type<? extends T> targetType) {
            calls.add("deserialize(String,config,Type) " + source);
            return impl.deserialize(source, config, targetType);
        }

        @Override
        public <T> T deserialize(final String source, final JsonDeserConfig config, final Class<? extends T> targetType) {
            calls.add("deserialize(String,config,Class) " + source);
            return impl.deserialize(source, config, targetType);
        }

        @Override
        public <T> T deserialize(final File source, final JsonDeserConfig config, final Type<? extends T> targetType) {
            return impl.deserialize(source, config, targetType);
        }

        @Override
        public <T> T deserialize(final File source, final JsonDeserConfig config, final Class<? extends T> targetType) {
            return impl.deserialize(source, config, targetType);
        }

        @Override
        public <T> T deserialize(final InputStream source, final JsonDeserConfig config, final Type<? extends T> targetType) {
            return impl.deserialize(source, config, targetType);
        }

        @Override
        public <T> T deserialize(final InputStream source, final JsonDeserConfig config, final Class<? extends T> targetType) {
            return impl.deserialize(source, config, targetType);
        }

        @Override
        public <T> T deserialize(final Reader source, final JsonDeserConfig config, final Type<? extends T> targetType) {
            return impl.deserialize(source, config, targetType);
        }

        @Override
        public <T> T deserialize(final Reader source, final JsonDeserConfig config, final Class<? extends T> targetType) {
            return impl.deserialize(source, config, targetType);
        }

        @Override
        public <T> Stream<T> stream(final File source, final JsonDeserConfig config, final Type<? extends T> elementType) {
            return impl.stream(source, config, elementType);
        }

        @Override
        public <T> Stream<T> stream(final InputStream source, final boolean closeInputStreamWhenStreamIsClosed, final JsonDeserConfig config,
                final Type<? extends T> elementType) {
            return impl.stream(source, closeInputStreamWhenStreamIsClosed, config, elementType);
        }

        @Override
        public <T> Stream<T> stream(final Reader source, final boolean closeReaderWhenStreamIsClosed, final JsonDeserConfig config,
                final Type<? extends T> elementType) {
            return impl.stream(source, closeReaderWhenStreamIsClosed, config, elementType);
        }

        @Override
        public <T> Stream<T> stream(final String source, final JsonDeserConfig config, final Type<? extends T> elementType) {
            return impl.stream(source, config, elementType);
        }

        @Override
        public String serialize(final Object obj, final JsonSerConfig config) {
            return impl.serialize(obj, config);
        }

        @Override
        public void serialize(final Object obj, final JsonSerConfig config, final File output) {
            impl.serialize(obj, config, output);
        }

        @Override
        public void serialize(final Object obj, final JsonSerConfig config, final java.io.OutputStream output) {
            impl.serialize(obj, config, output);
        }

        @Override
        public void serialize(final Object obj, final JsonSerConfig config, final Writer output) {
            impl.serialize(obj, config, output);
        }
    }

    // Review 2026-11-28: AbstractJsonParser's own parse(String, config, Class) and range-deserialize overloads (JsonParserImpl
    // overrides two of them, so the other parser tests never run the base implementations).
    @Test
    public void testAbstractJsonParserBaseParseAndRangeDeserializeOverloads() {
        final BaseOnlyJsonParser base = new BaseOnlyJsonParser();
        final JsonDeserConfig config = JsonDeserConfig.create();

        // parse(String, Class) and parse(String, config, Class) resolve the class and delegate to parse(String, config, Type).
        final Map<?, ?> parsed = base.parse("{\"name\":\"alice\"}", Map.class);
        assertEquals("alice", parsed.get("name"));
        assertEquals(List.of("parse(String,config,Type) {\"name\":\"alice\"}"), base.calls);
        assertEquals(List.of(1, 2), base.parse("[1, 2]", config, List.class));
        assertThrows(IllegalArgumentException.class, () -> base.parse("[1]", config, (Class<List<?>>) null));
        assertThrows(IllegalArgumentException.class, () -> base.parse("[1]", (Class<List<?>>) null));
        assertEquals(2, base.calls.size(), "a null target class is rejected before anything is delegated");

        // Range overloads validate the range against N.len(source), then the target, then deserialize the substring.
        base.calls.clear();
        assertEquals(List.of(1, 2), base.deserialize("xx[1, 2]yy", 2, 8, List.class));
        assertEquals(List.of(3), base.deserialize("xx[3]yy", 2, 5, config, List.class));
        assertEquals(List.of(4L), base.deserialize("xx[4]yy", 2, 5, Type.of("List<Long>")));
        assertEquals(List.of(5L), base.deserialize("xx[5]yy", 2, 5, config, Type.of("List<Long>")));
        assertEquals(List.of("deserialize(String,config,Class) [1, 2]", "deserialize(String,config,Class) [3]", "deserialize(String,config,Type) [4]",
                "deserialize(String,config,Type) [5]"), base.calls);

        // A null source is an empty range: (0, 0) delegates null, anything else is out of range.
        base.calls.clear();
        assertNull(base.deserialize(null, 0, 0, String.class));
        assertEquals(0, base.deserialize(null, 0, 0, config, int.class));
        assertNull(base.deserialize(null, 0, 0, Type.of(String.class)));
        assertEquals(List.of("deserialize(String,config,Class) null", "deserialize(String,config,Class) null", "deserialize(String,config,Type) null"),
                base.calls);
        assertThrows(IndexOutOfBoundsException.class, () -> base.deserialize(null, 0, 1, String.class));
        assertThrows(IndexOutOfBoundsException.class, () -> base.deserialize("[1]", 2, 1, config, List.class));
        assertThrows(IndexOutOfBoundsException.class, () -> base.deserialize("[1]", 0, 4, config, Type.of(List.class)));
        assertThrows(IllegalArgumentException.class, () -> base.deserialize("[1]", 0, 3, (Class<List<?>>) null));
        assertThrows(IllegalArgumentException.class, () -> base.deserialize("[1]", 0, 3, config, (Type<List<?>>) null));
        // The range is checked before the target type.
        assertThrows(IndexOutOfBoundsException.class, () -> base.deserialize(null, 0, 1, (Class<String>) null));
        assertEquals(3, base.calls.size(), "rejected calls delegate nothing");
    }

    public enum SpecializedOpEnum {
        PLUS {
            @Override
            public int eval(final int a, final int b) {
                return a + b;
            }
        },
        MINUS {
            @Override
            public int eval(final int a, final int b) {
                return a - b;
            }
        };

        public abstract int eval(int a, int b);
    }

    @Test
    public void testCompleteXmlCalendarKeyTextSurvivesMapAndEntryReads() {
        final DatatypeFactory factory = DatatypeFactory.newDefaultInstance();
        final String firstText = "1969-12-31T23:59:59.999999999001Z";
        final String secondText = "1969-12-31T23:59:59.999999999002Z";
        final XMLGregorianCalendar first = factory.newXMLGregorianCalendar(firstText);
        final XMLGregorianCalendar second = factory.newXMLGregorianCalendar(secondText);
        final Type<Map<XMLGregorianCalendar, String>> keys = Type.ofMap(XMLGregorianCalendar.class, String.class);
        final Map<XMLGregorianCalendar, String> entries = Map.of(first, "a", second, "b");
        final String json = parser.serialize(entries);

        assertEquals(Map.of(firstText, "a", secondText, "b"), parser.deserialize(json, Map.class));
        assertEquals(entries, parser.deserialize(json, keys));
        assertEquals(entries, parser.deserialize(new StringReader(json), JsonDeserConfig.create().setMapKeyType(XMLGregorianCalendar.class), Map.class));
        final Type<Map<Holder<XMLGregorianCalendar>, String>> wrapped = Type.of("Map<Holder<? extends XMLGregorianCalendar>, String>");
        assertEquals(Map.of(Holder.of(first), "a", Holder.of(second), "b"), parser.deserialize(json, wrapped));

        for (final String entryClass : List.of("Map.Entry", "Map.ImmutableEntry")) {
            final Type<Map.Entry<XMLGregorianCalendar, String>> type = Type.of(entryClass + "<XMLGregorianCalendar, String>");
            final XMLGregorianCalendar padded = factory.newXMLGregorianCalendar("2000-02-29T12:00:00.123456000000+01:30");
            for (final XMLGregorianCalendar key : List.of(first, padded)) {
                final Map.Entry<XMLGregorianCalendar, String> entry = new java.util.AbstractMap.SimpleImmutableEntry<>(key, "a");
                final String text = type.stringOf(entry);
                assertTrue(text.contains(key.toXMLFormat()));
                assertEquals(entry, type.valueOf(text));
                assertEquals(entry, parser.deserialize(text, type));
            }
        }

        final JsonParser custom = new JsonParserImpl() {
            @Override
            protected Object readValue(final JsonReader reader, final boolean nullToEmpty, final Type<?> type) {
                return type.javaType() == XMLGregorianCalendar.class ? second : super.readValue(reader, nullToEmpty, type);
            }
        };
        assertEquals(Map.of(second, "a"), custom.deserialize(parser.serialize(Map.of(first, "a")), keys));

        final Type<Map<String, XMLGregorianCalendar>> values = Type.ofMap(String.class, XMLGregorianCalendar.class);
        assertThrows(IllegalArgumentException.class, () -> parser.deserialize("{\"k\":\"" + firstText + "\"}", values));
        assertThrows(IllegalArgumentException.class, () -> parser.deserialize("{\"1969-12-31T23:59:59.999999999e0Z\":\"v\"}", keys));
    }

    @Test
    public void testSheetShortEpochKeysXmlGregorianCalendarKeysAndConstantBodyEnumColumns() throws Exception {
        // S07-01: Sheet with short epoch-millis column keys in [-999, 9999] round-trips under default DateTimeFormat.LONG.
        final com.landawn.abacus.util.Sheet<String, java.time.Instant, Integer> instantSheet = com.landawn.abacus.util.Sheet.rows(List.of("r1"),
                List.of(java.time.Instant.EPOCH, java.time.Instant.ofEpochMilli(-500L), java.time.Instant.ofEpochMilli(9999L)), List.of(List.of(10, 20, 30)));

        final String sheetJson = parser.serialize(instantSheet);
        final com.landawn.abacus.util.Sheet<String, java.time.Instant, Integer> restoredInstantSheet = parser.deserialize(sheetJson,
                new com.landawn.abacus.util.TypeReference<com.landawn.abacus.util.Sheet<String, java.time.Instant, Integer>>() {
                }.type());
        assertEquals(instantSheet, restoredInstantSheet);

        // S07-02: XMLGregorianCalendar keys in Sheet and Map honor DateTimeFormat consistently.
        final javax.xml.datatype.XMLGregorianCalendar xgc = javax.xml.datatype.DatatypeFactory.newInstance()
                .newXMLGregorianCalendar("2024-01-02T05:04:05.123+02:00");
        final com.landawn.abacus.util.Sheet<String, javax.xml.datatype.XMLGregorianCalendar, String> xgcSheet = com.landawn.abacus.util.Sheet
                .rows(List.of("r1"), List.of(xgc), List.of(List.of("ok")));

        for (final com.landawn.abacus.util.DateTimeFormat dtf : new com.landawn.abacus.util.DateTimeFormat[] { com.landawn.abacus.util.DateTimeFormat.LONG,
                com.landawn.abacus.util.DateTimeFormat.ISO_8601_TIMESTAMP }) {
            final String xgcSheetJson = parser.serialize(xgcSheet, JsonSerConfig.create().setDateTimeFormat(dtf));
            final com.landawn.abacus.util.Sheet<String, javax.xml.datatype.XMLGregorianCalendar, String> xgcRestored = parser.deserialize(xgcSheetJson,
                    new com.landawn.abacus.util.TypeReference<com.landawn.abacus.util.Sheet<String, javax.xml.datatype.XMLGregorianCalendar, String>>() {
                    }.type());
            assertEquals(List.of("ok"), xgcRestored.columnValues(xgcRestored.columnKeySet().iterator().next()));
        }

        final String xgcMapJson = parser.serialize(Map.of(xgc, xgc),
                JsonSerConfig.create().setDateTimeFormat(com.landawn.abacus.util.DateTimeFormat.ISO_8601_DATE_TIME));
        assertEquals("{\"2024-01-02T03:04:05Z\": \"2024-01-02T03:04:05Z\"}", xgcMapJson);

        // S07-03: Enum constants with constant-specific class bodies resolve to their declaring enum class in Dataset/Sheet metadata.
        final com.landawn.abacus.util.Dataset enumDs = N.newDataset(List.of("op"), List.of(List.of(SpecializedOpEnum.PLUS), List.of(SpecializedOpEnum.MINUS)));
        final String dsJson = parser.serialize(enumDs, JsonSerConfig.create().setWriteColumnType(true));
        final com.landawn.abacus.util.Dataset restoredDs = parser.deserialize(dsJson, com.landawn.abacus.util.Dataset.class);
        assertEquals(List.of(SpecializedOpEnum.PLUS, SpecializedOpEnum.MINUS), restoredDs.getColumn("op"));
    }
}
