package com.landawn.abacus.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collection;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.apache.avro.AvroRuntimeException;
import org.apache.avro.Schema;
import org.apache.avro.file.DataFileStream;
import org.apache.avro.file.DataFileWriter.AppendWriteException;
import org.apache.avro.generic.GenericData;
import org.apache.avro.generic.GenericDatumReader;
import org.apache.avro.generic.GenericRecord;
import org.apache.avro.util.Utf8;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.parser.entity.User;
import com.landawn.abacus.util.ExceptionUtil;

public class ParserAvroSchemaWriteTest extends TestBase {
    private final AvroParser parser = new AvroParser();

    private static Schema recordSchema(String name) {
        return new Schema.Parser().parse("{\"type\":\"record\",\"name\":\"" + name + "\",\"fields\":[{\"name\":\"name\",\"type\":\"string\"}]}");
    }

    private byte[] write(Object value, Schema schema) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        parser.serialize(value, AvroSerConfig.create().setSchema(schema), output);
        return output.toByteArray();
    }

    private FileContents read(byte[] bytes) throws Exception {
        try (DataFileStream<Object> input = new DataFileStream<>(new ByteArrayInputStream(bytes), new GenericDatumReader<>())) {
            List<Object> values = new ArrayList<>();
            while (input.hasNext()) {
                values.add(input.next());
            }
            return new FileContents(input.getSchema(), values);
        }
    }

    @Test
    void recordsWithReorderedSchemasPreserveFieldNamesAtEveryDepth() throws Exception {
        final Schema source = new Schema.Parser().parse("""
                {"type":"record","name":"Pair","fields":[{"name":"left","type":"string"},{"name":"right","type":"string"}]}
                """);
        final Schema target = new Schema.Parser().parse("""
                {"type":"record","name":"Pair","fields":[{"name":"right","type":"string"},{"name":"left","type":"string"}]}
                """);
        final GenericRecord pair = new GenericData.Record(source);
        pair.put("left", "L");
        pair.put("right", "R");
        final GenericRecord root = (GenericRecord) read(write(pair, target)).values().getFirst();
        assertEquals("L", root.get("left").toString());
        assertEquals("R", root.get("right").toString());

        final Schema wrapper = Schema.createRecord("Wrapper", null, null, false, List.of(new Schema.Field("pair", target)));
        final GenericRecord record = new GenericData.Record(wrapper);
        record.put("pair", pair);
        final GenericRecord outer = (GenericRecord) read(write(record, wrapper)).values().getFirst();
        final GenericRecord nested = (GenericRecord) outer.get("pair");
        assertEquals("L", nested.get("left").toString());
        assertEquals("R", nested.get("right").toString());
    }

    @Test
    void recordBatchUsesOneSchemaAndFieldPolicy() throws Exception {
        final Schema schema = recordSchema("Snapshot");
        final AvroSerConfig config = new AvroSerConfig() {
            private boolean schemaRead;
            private boolean policyRead;

            @Override
            public Schema getSchema() {
                final Schema value = schemaRead ? null : schema;
                schemaRead = true;
                return value;
            }

            @Override
            public boolean isIgnoreUnknownFields() {
                final boolean value = !policyRead;
                policyRead = true;
                return value;
            }
        };

        final ByteArrayOutputStream output = new ByteArrayOutputStream();
        parser.serialize(List.of(Map.of("name", "first", "extra", "x"), Map.of("name", "second", "extra", "y")), config, output);
        final FileContents result = read(output.toByteArray());
        assertEquals(schema, result.schema());
        assertEquals(List.of("first", "second"), result.values().stream().map(row -> ((GenericRecord) row).get("name").toString()).toList());
    }

    @Test
    void avroRejectsOverreportedBulkReadBeforeTrackingTheBlock() {
        final Schema schema = recordSchema("ReadCount");
        final AvroDeserConfig config = AvroDeserConfig.create().setSchema(schema).setElementType(GenericRecord.class);
        final ByteArrayInputStream input = new ByteArrayInputStream(write(List.of(Map.of("name", "first")), schema)) {
            @Override
            public int read(final byte[] bytes, final int offset, final int length) {
                final int count = super.read(bytes, offset, length);
                return count > 0 ? length + 1 : count;
            }
        };

        final UncheckedIOException error = assertThrows(UncheckedIOException.class, () -> parser.deserialize(input, config, List.class));
        // Avro wraps an I/O failure during the initial four bytes in its own invalid-file exception.
        assertTrue(ExceptionUtil.getRootCause(error).getMessage().contains("Read reported"));
    }

    @Test
    void truncatedAvroContainerCannotConsumeTheNextInput() {
        final Schema schema = recordSchema("EndOfContainer");
        final AvroDeserConfig config = AvroDeserConfig.create().setSchema(schema).setElementType(GenericRecord.class);
        final byte[] bytes = write(List.of(Map.of("name", "first")), schema);
        final ByteArrayInputStream input = new ByteArrayInputStream(bytes, 0, bytes.length - 1) {
            // The next input happens to start with the missing byte of the sync marker.
            private int exposeTailAfterEof(final int result) {
                if (result < 0) {
                    count = bytes.length;
                }
                return result;
            }

            @Override
            public int read(final byte[] buffer, final int offset, final int length) {
                return exposeTailAfterEof(super.read(buffer, offset, length));
            }

            @Override
            public int read() {
                return exposeTailAfterEof(super.read());
            }
        };

        assertThrows(UncheckedIOException.class, () -> parser.deserialize(input, config, List.class));
        assertEquals(bytes[bytes.length - 1] & 0xff, input.read());
    }

    @Test
    void zeroLengthBulkReadsStillAdvanceAndDetectTruncation() {
        final Schema schema = recordSchema("ShortReads");
        final byte[] data = write(List.of(Map.of("name", "first"), Map.of("name", "last")), schema);
        final AvroDeserConfig config = AvroDeserConfig.create().setSchema(schema).setElementType(GenericRecord.class);

        class SingleByteSource extends ByteArrayInputStream {
            boolean bulkRetried;
            boolean closed;

            SingleByteSource(byte[] bytes) {
                super(bytes);
            }

            @Override
            public int read(byte[] b, int off, int len) {
                if (len != 0) {
                    assertFalse(bulkRetried, "empty bulk reads must make progress");
                    bulkRetried = true;
                }
                return 0;
            }

            @Override
            public int read() {
                bulkRetried = false;
                return super.read();
            }

            @Override
            public void close() {
                closed = true;
            }
        }

        final SingleByteSource source = new SingleByteSource(data);
        final List<?> records = parser.deserialize(source, config, List.class);
        assertEquals(List.of("first", "last"), records.stream().map(row -> ((GenericRecord) row).get("name").toString()).toList());
        assertFalse(source.closed);

        final SingleByteSource truncated = new SingleByteSource(Arrays.copyOf(data, data.length - 1));
        assertThrows(UncheckedIOException.class, () -> parser.deserialize(truncated, config, List.class));
        assertFalse(truncated.closed);
    }

    @Test
    public void recordSchemaWritesZeroOrManyDatums() throws Exception {
        Schema schema = recordSchema("Rows");
        FileContents empty = read(write(List.of(), schema));
        assertEquals(schema, empty.schema());
        assertEquals(List.of(), empty.values());
        FileContents rows = read(write(List.of(Map.of("name", ""), Map.of("name", "\u96ea\ud83d\ude00")), schema));
        assertEquals(2, rows.values().size());
        assertEquals("", ((GenericRecord) rows.values().get(0)).get("name").toString());
        assertEquals("\u96ea\ud83d\ude00", ((GenericRecord) rows.values().get(1)).get("name").toString());
    }

    @Test
    public void recordArrayWritesOneDatumForEmptyMapsBeansAndRecords() throws Exception {
        Schema record = recordSchema("Items");
        Schema schema = Schema.createArray(record);
        FileContents empty = read(write(List.of(), schema));
        assertEquals(schema, empty.schema());
        assertEquals(List.of(List.of()), empty.values());
        Named bean = new Named();
        bean.name = "bean";
        GenericRecord generic = new GenericData.Record(record);
        generic.put("name", "generic");
        FileContents file = read(write(List.of(Map.of("name", "map"), bean, generic), schema));
        assertEquals(schema, file.schema());
        assertEquals(1, file.values().size());
        List<?> values = (List<?>) file.values().get(0);
        assertEquals(List.of("map", "bean", "generic"), values.stream().map(x -> ((GenericRecord) x).get("name").toString()).toList());
    }

    @Test
    public void nullableArrayItemsUseTheirElementSchema() throws Exception {
        Schema record = recordSchema("NullableItem");
        Schema schema = Schema.createArray(Schema.createUnion(Schema.create(Schema.Type.NULL), record));
        FileContents file = read(write(Arrays.asList(null, Map.of("name", "tail"), null), schema));
        assertEquals(1, file.values().size());
        List<?> values = (List<?>) file.values().get(0);
        assertNull(values.get(0));
        assertEquals("tail", ((GenericRecord) values.get(1)).get("name").toString());
        assertNull(values.get(2));
        assertThrows(AppendWriteException.class, () -> write(Arrays.asList((Object) null), Schema.createArray(record)));
    }

    @Test
    public void nestedRecordFieldsArraysAndMapValuesAreConvertedRecursively() throws Exception {
        Schema schema = new Schema.Parser().parse("{\"type\":\"record\",\"name\":\"OuterWrite\",\"fields\":["
                + "{\"name\":\"child\",\"type\":[\"null\",{\"type\":\"record\",\"name\":\"ChildWrite\",\"fields\":[{\"name\":\"name\",\"type\":\"string\"}]}]},"
                + "{\"name\":\"rows\",\"type\":{\"type\":\"array\",\"items\":\"ChildWrite\"}},"
                + "{\"name\":\"byName\",\"type\":{\"type\":\"map\",\"values\":[\"null\",\"ChildWrite\"]}}]}");
        Named child = new Named();
        child.name = "\u96ea";
        Map<String, Object> byName = new LinkedHashMap<>();
        byName.put("\u96ea", Map.of("name", "mapped"));
        byName.put("missing", null);
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("child", child);
        source.put("rows", List.of(Map.of("name", "row")));
        source.put("byName", byName);
        GenericRecord result = (GenericRecord) read(write(source, schema)).values().get(0);
        assertEquals("\u96ea", ((GenericRecord) result.get("child")).get("name").toString());
        assertEquals("row", ((GenericRecord) ((List<?>) result.get("rows")).get(0)).get("name").toString());
        Map<?, ?> map = (Map<?, ?>) result.get("byName");
        assertEquals(2, map.size());
        assertTrue(map.values().contains(null));
        assertTrue(map.values().stream().anyMatch(x -> x instanceof GenericRecord r && r.get("name").toString().equals("mapped")));
        source.put("child", null);
        assertNull(((GenericRecord) read(write(source, schema)).values().get(0)).get("child"));
    }

    @Test
    public void mapSchemasRemainMapsAtRootAndInsideArrays() throws Exception {
        Schema mapSchema = Schema.createMap(Schema.createArray(Schema.create(Schema.Type.STRING)));
        Map<String, Object> source = Map.of("\u96ea", List.of("", "\ud83d\ude00"));
        FileContents root = read(write(source, mapSchema));
        assertEquals(mapSchema, root.schema());
        assertEquals(1, ((Map<?, ?>) root.values().get(0)).size());
        Schema arrays = Schema.createArray(mapSchema);
        List<?> values = (List<?>) read(write(List.of(source, Map.of()), arrays)).values().get(0);
        assertEquals(2, values.size());
        assertTrue(((Map<?, ?>) values.get(1)).isEmpty());
        Collection<?> strings = (Collection<?>) ((Map<?, ?>) values.get(0)).values().iterator().next();
        assertEquals(List.of("", "\ud83d\ude00"), strings.stream().map(Object::toString).toList());
    }

    @Test
    void mapKeysFollowAvroTextEvenWhenJavaKeysCompareEqual() throws Exception {
        final Schema schema = Schema.createMap(Schema.create(Schema.Type.LONG));
        final java.sql.Date date = new java.sql.Date(0);
        final java.sql.Time time = new java.sql.Time(0);
        assertEquals(date, time);
        final Map<Utf8, Long> expected = Map.of(new Utf8(date.toString()), 1L, new Utf8(time.toString()), 2L);
        final List<Map<Object, Long>> sources = List.of(new IdentityHashMap<>(), new TreeMap<>(Comparator.comparing(Object::toString)));

        for (final Map<Object, Long> source : sources) {
            source.put(date, 1L);
            source.put(time, 2L);
            assertEquals(List.of(expected), read(write(source, schema)).values());
            assertEquals(List.of(List.of(expected)), read(write(List.of(source), Schema.createArray(schema))).values());
            assertEquals(2, source.size());
        }
    }

    @Test
    void mapDatumUsesLastValueForDuplicateTextAndRejectsNullKeys() throws Exception {
        final Schema schema = Schema.createMap(Schema.create(Schema.Type.LONG));
        final Map<Object, Long> source = new LinkedHashMap<>();
        source.put(1, 1L);
        source.put("1", 2L);
        source.put(new Utf8("1"), 3L);
        source.put("null", 4L);
        assertEquals(List.of(Map.of(new Utf8("1"), 3L, new Utf8("null"), 4L)), read(write(source, schema)).values());

        source.put(null, 5L);
        assertThrows(AppendWriteException.class, () -> write(source, schema));
    }

    @Test
    public void specificRecordsKeepInferenceAndHonorExplicitArrays() throws Exception {
        User user = new User("\u96ea", 7, "blue");
        byte[] inferred = Base64.getDecoder().decode(parser.serialize(List.of(user), (AvroSerConfig) null));
        FileContents sequence = read(inferred);
        assertEquals(user.getSchema(), sequence.schema());
        assertEquals(1, sequence.values().size());
        Schema array = Schema.createArray(user.getSchema());
        FileContents file = read(write(List.of(user), array));
        assertEquals(array, file.schema());
        assertEquals(1, file.values().size());
        assertEquals("\u96ea", ((GenericRecord) ((List<?>) file.values().get(0)).get(0)).get("name").toString());
        assertEquals(List.of(List.of()), read(write(List.of(), array)).values());
        Schema nullable = Schema.createArray(Schema.createUnion(Schema.create(Schema.Type.NULL), user.getSchema()));
        assertEquals(2, ((List<?>) read(write(Arrays.asList(user, null), nullable)).values().get(0)).size());
        assertThrows(IllegalArgumentException.class, () -> parser.serialize(Arrays.asList(user, null), (AvroSerConfig) null));
    }

    @Test
    public void unionResolutionDoesNotGuessAmongRecordBranches() throws Exception {
        Schema scalars = Schema
                .createArray(Schema.createUnion(Schema.create(Schema.Type.NULL), Schema.create(Schema.Type.INT), Schema.create(Schema.Type.STRING)));
        List<?> values = (List<?>) read(write(Arrays.asList(null, 1, "\u96ea"), scalars)).values().get(0);
        assertNull(values.get(0));
        assertEquals(1, values.get(1));
        assertEquals("\u96ea", values.get(2).toString());
        Schema ambiguous = Schema.createArray(Schema.createUnion(recordSchema("ChoiceA"), recordSchema("ChoiceB")));
        assertThrows(AvroRuntimeException.class, () -> write(List.of(Map.of("name", "x")), ambiguous));
        GenericRecord selected = new GenericData.Record(ambiguous.getElementType().getTypes().get(1));
        selected.put("name", "selected");
        GenericRecord decoded = (GenericRecord) ((List<?>) read(write(List.of(selected), ambiguous)).values().get(0)).get(0);
        assertEquals("ChoiceB", decoded.getSchema().getName());
    }

    @Test
    public void scalarArraysKeepBoundariesAndNestedEmptyArrays() throws Exception {
        Schema longs = Schema.createArray(Schema.create(Schema.Type.LONG));
        List<Long> values = List.of(Long.MIN_VALUE, -1L, 0L, 1L, Long.MAX_VALUE);
        assertEquals(List.of(values), read(write(values, longs)).values());
        Schema nested = Schema.createArray(longs);
        assertEquals(List.of(List.of(List.of(), values)), read(write(List.of(List.of(), values), nested)).values());
    }

    @Test
    public void stringFileAndStreamsPreserveOwnershipAndEarlyValidation() throws Exception {
        Schema schema = Schema.createArray(recordSchema("OutputItem"));
        List<?> value = List.of(Map.of("name", "\u96ea"));
        assertEquals(schema, read(Base64.getDecoder().decode(parser.serialize(value, AvroSerConfig.create().setSchema(schema)))).schema());
        class TrackedOutput extends ByteArrayOutputStream {
            boolean closed;

            @Override
            public void close() {
                closed = true;
            }
        }
        TrackedOutput output = new TrackedOutput();
        parser.serialize(value, AvroSerConfig.create().setSchema(schema), output);
        assertFalse(output.closed);
        assertEquals(schema, read(output.toByteArray()).schema());
        TrackedOutput invalid = new TrackedOutput();
        assertThrows(AppendWriteException.class, () -> parser.serialize(Arrays.asList((Object) null), AvroSerConfig.create().setSchema(schema), invalid));
        assertFalse(invalid.closed);
        TrackedOutput none = new TrackedOutput();
        parser.serialize(null, null, none);
        assertEquals(0, none.size());
        assertFalse(none.closed);
        Path file = Files.createTempFile("parser-avro-schema-", ".avro");
        try {
            parser.serialize(value, AvroSerConfig.create().setSchema(schema), file.toFile());
            assertEquals(schema, read(Files.readAllBytes(file)).schema());
            Files.writeString(file, "preserve", StandardCharsets.UTF_8);
            assertThrows(IllegalArgumentException.class, () -> parser.serialize(value, null, file.toFile()));
            assertEquals("preserve", Files.readString(file));
            assertThrows(IllegalArgumentException.class, () -> parser.serialize(Arrays.asList(new User("x", 1, "b"), null), null, file.toFile()));
            assertEquals("preserve", Files.readString(file));
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private record FileContents(Schema schema, List<Object> values) {
    }

    public static class Named {
        public String name;
    }
}
