package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.FilterWriter;
import java.io.IOException;
import java.io.StringWriter;
import java.io.Writer;
import java.util.AbstractMap;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.DateTimeFormat;
import com.landawn.abacus.util.Objectory;

@SuppressWarnings({ "rawtypes", "unchecked" })
public class MapEntryTypeTest extends TestBase {

    private MapEntryType<String, Integer> mapEntryType;
    private CharacterWriter characterWriter;

    @BeforeEach
    public void setUp() {
        mapEntryType = (MapEntryType<String, Integer>) createType("Map.Entry<String, Integer>");
        characterWriter = createCharacterWriter();
    }

    @Test
    public void testDeclaringName() {
        String declaringName = mapEntryType.declaringName();
        Assertions.assertNotNull(declaringName);
        Assertions.assertTrue(declaringName.contains("Map.Entry"));
    }

    @Test
    public void testClazz() {
        Class<Map.Entry<String, Integer>> clazz = mapEntryType.javaType();
        Assertions.assertNotNull(clazz);
        assertEquals(Map.Entry.class, clazz);
    }

    @Test
    public void testGetParameterTypes() {
        List<Type<?>> paramTypes = mapEntryType.parameterTypes();
        Assertions.assertNotNull(paramTypes);
        assertEquals(2, paramTypes.size());
    }

    @Test
    public void testIsGenericType() {
        boolean isGeneric = mapEntryType.isParameterizedType();
        Assertions.assertTrue(isGeneric);
    }

    @Test
    public void testStringOfNull() {
        String result = mapEntryType.stringOf(null);
        Assertions.assertNull(result);
    }

    @Test
    public void testStringOfNonNull() {
        Map.Entry<String, Integer> entry = new AbstractMap.SimpleEntry<>("key", 123);
        String result = mapEntryType.stringOf(entry);
        Assertions.assertNotNull(result);
        Assertions.assertTrue(result.contains("key"));
        Assertions.assertTrue(result.contains("123"));
    }

    @Test
    public void testValueOfNull() {
        Map.Entry<String, Integer> result = mapEntryType.valueOf(null);
        Assertions.assertNull(result);
    }

    @Test
    public void testValueOfEmptyString() {
        Map.Entry<String, Integer> result = mapEntryType.valueOf("");
        Assertions.assertNull(result);
    }

    @Test
    public void testValueOfEmptyObject() {
        Map.Entry<String, Integer> result = mapEntryType.valueOf("{}");
        Assertions.assertNull(result);
    }

    @Test
    public void testValueOfValidJson() {
        Map.Entry<String, Integer> result = mapEntryType.valueOf("{\"key\":123}");
        Assertions.assertNotNull(result);
        assertEquals("key", result.getKey());
        assertEquals(123, result.getValue());
    }

    @Test
    public void testValueOfWithMultipleEntriesThrowsException() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> mapEntryType.valueOf("{\"a\":1,\"b\":2}"));
    }

    @Test
    public void testAppendToWithNull() throws IOException {
        StringWriter writer = new StringWriter();
        mapEntryType.appendTo(writer, null);
        assertEquals("null", writer.toString());
    }

    @Test
    public void testAppendToWithNonNull() throws IOException {
        StringWriter writer = new StringWriter();
        Map.Entry<String, Integer> entry = new AbstractMap.SimpleEntry<>("key", 123);
        mapEntryType.appendTo(writer, entry);
        String result = writer.toString();
        Assertions.assertNotNull(result);
        Assertions.assertTrue(result.contains("key"));
        Assertions.assertTrue(result.contains("123"));
    }

    @Test
    public void testAppendToWithStringBuilder() throws IOException {
        StringBuilder sb = new StringBuilder();
        Map.Entry<String, Integer> entry = new AbstractMap.SimpleEntry<>("key", 123);
        mapEntryType.appendTo(sb, entry);
        String result = sb.toString();
        Assertions.assertNotNull(result);
        Assertions.assertTrue(result.contains("key"));
        Assertions.assertTrue(result.contains("123"));
    }

    @Test
    public void testAppendToPropagatesWriterIOException() {
        Writer writer = newFailingWriter(new IOException("boom"));
        Map.Entry<String, Integer> entry = new AbstractMap.SimpleEntry<>("key", 123);
        assertThrows(IOException.class, () -> mapEntryType.appendTo(writer, entry));
    }

    @Test
    public void testAppendToDoesNotMaskRuntimeFailureDuringCleanup() {
        final RuntimeException valueFailure = new IllegalStateException("value failure");
        final IOException cleanupFailure = new IOException("cleanup failure");
        final Writer writer = newFailingWriter(cleanupFailure);
        final Map.Entry<String, Integer> entry = new AbstractMap.SimpleEntry<>("key", 123) {
            @Override
            public Integer getValue() {
                // Fail with a prefix still buffered so the cleanup has independent work to do.
                throw valueFailure;
            }
        };

        final RuntimeException thrown = assertThrows(RuntimeException.class, () -> mapEntryType.appendTo(writer, entry));

        assertSame(valueFailure, thrown);
        assertEquals(1, thrown.getSuppressed().length);
        assertSame(cleanupFailure, thrown.getSuppressed()[0]);
    }

    @Test
    public void testAppendToDoesNotReplayPartialOutputDuringCleanup() {
        final RuntimeException writeFailure = new IllegalStateException("write failure");
        final StringBuilder output = new StringBuilder();
        final Writer writer = new FilterWriter(Writer.nullWriter()) {
            @Override
            public void write(final char[] cbuf, final int off, final int len) {
                output.append(cbuf[off]);
                throw writeFailure;
            }
        };

        final RuntimeException thrown = assertThrows(RuntimeException.class, () -> mapEntryType.appendTo(writer, Map.entry("key", 123)));

        assertSame(writeFailure, thrown);
        assertEquals("{", output.toString());
        assertEquals(0, thrown.getSuppressed().length);
    }

    @Test
    public void testSerializeToWithNull() throws IOException {
        assertDoesNotThrow(() -> {
            mapEntryType.serializeTo(characterWriter, null, null);
        });
    }

    @Test
    public void testSerializeToWithNonNull() throws IOException {
        assertDoesNotThrow(() -> {
            Map.Entry<String, Integer> entry = new AbstractMap.SimpleEntry<>("key", 123);
            JsonXmlSerConfig<?> config = null;
            mapEntryType.serializeTo(characterWriter, entry, config);
        });
    }

    @Test
    public void testSerializeToQuotesNumericMapKeyByDefault() throws IOException {
        MapEntryType<Integer, String> type = (MapEntryType<Integer, String>) createType("Map.Entry<Integer, String>");
        BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();

        try {
            type.serializeTo(writer, new AbstractMap.SimpleEntry<>(1, "a"), JsonSerConfig.create());
            assertEquals("{\"1\":\"a\"}", writer.toString());
        } finally {
            Objectory.recycle(writer);
        }
    }

    // --- review fixes 2026-09-06 (T10-06 pin, T10-08) ---

    private static String serialize(final MapEntryType<String, Object> type, final Object value, final JsonSerConfig config) throws IOException {
        final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();

        try {
            type.serializeTo(writer, new AbstractMap.SimpleEntry<>("k", value), config);
            return writer.toString();
        } finally {
            Objectory.recycle(writer);
        }
    }

    @Test
    public void reviewFixes20260906_T1006_objectSlotDispatchesOnRuntimeType() throws IOException {
        // pins the documented contract: an Object-typed value keeps its JSON shape and honours the config, so
        // serializeTo agrees with stringOf and with a Map<String, Object> holding the same value
        final MapEntryType<String, Object> type = (MapEntryType<String, Object>) createType("Map.Entry<String, Object>");
        final JsonSerConfig dflt = JsonSerConfig.create();
        final JsonSerConfig isoTs = JsonSerConfig.create().setDateTimeFormat(DateTimeFormat.ISO_8601_TIMESTAMP);

        assertEquals("{\"k\":1}", serialize(type, 1, dflt));
        assertEquals("{\"k\":true}", serialize(type, true, dflt));
        assertEquals("{\"k\":\"s\"}", serialize(type, "s", dflt));
        assertEquals("{\"k\":null}", serialize(type, null, dflt));
        assertEquals("{\"k\":0}", serialize(type, new Date(0), dflt));
        assertEquals("{\"k\":\"1970-01-01T00:00:00.000Z\"}", serialize(type, new Date(0), isoTs));

        assertEquals("{\"k\": 1}", type.stringOf(new AbstractMap.SimpleEntry<>("k", 1)));
        assertEquals(Integer.valueOf(1), type.valueOf(serialize(type, 1, dflt)).getValue());
        assertEquals(Boolean.TRUE, type.valueOf(serialize(type, true, dflt)).getValue());
        Assertions.assertNull(type.valueOf(serialize(type, null, dflt)).getValue());
    }

    @Test
    public void reviewFixes20260906_T1008_malformedInputExceptionsAsDocumented() {
        // blank -> null (documented alongside null/empty/"{}")
        Assertions.assertNull(mapEntryType.valueOf(" "));
        Assertions.assertNull(mapEntryType.valueOf("{}"));
        Assertions.assertNull(mapEntryType.valueOf(""));

        // not a JSON object / not convertible: the documented RuntimeException kinds
        // P2-12: a structural mismatch is reported as ParsingException (it used to escape as a raw ClassCastException).
        assertThrows(ParsingException.class, () -> mapEntryType.valueOf("[1,2]"));
        assertThrows(ParsingException.class, () -> mapEntryType.valueOf("\"a\""));
        assertThrows(ParsingException.class, () -> mapEntryType.valueOf("{\"a\":1}}"));
        assertThrows(NumberFormatException.class, () -> mapEntryType.valueOf("{\"a\":\"x\"}"));

        // duplicate key: last value wins (documented)
        assertEquals(Integer.valueOf(2), mapEntryType.valueOf("{\"a\":1,\"a\":2}").getValue());
    }

    private static Writer newFailingWriter(final IOException failure) {
        return new Writer() {
            @Override
            public void write(final char[] cbuf, final int off, final int len) throws IOException {
                throw failure;
            }

            @Override
            public void flush() throws IOException {
                throw new IOException("boom");
            }

            @Override
            public void close() throws IOException {
                throw new IOException("boom");
            }
        };
    }

    @Test
    public void reviewFixes20260907_declaredContainerValueSlotIsStructuralLikeItsSiblings() throws IOException {
        // The javadoc promises serializeTo agrees with stringOf and with a Map<K, V> holding the same value. That was
        // true only for an Object slot: a DECLARED container value type is not serializable, so its handler quoted its
        // whole JSON rendering as one string ({"k":"{\"x\": 1}"}), unlike Pair/Triple/Tuple/Optional after T6-01.
        final MapEntryType<String, Map<String, Integer>> type = (MapEntryType<String, Map<String, Integer>>) createType(
                "Map.Entry<String, Map<String, Integer>>");
        final Map<String, Integer> inner = new LinkedHashMap<>();
        inner.put("x", 1);
        final Map.Entry<String, Map<String, Integer>> entry = new AbstractMap.SimpleEntry<>("k", inner);

        final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();

        try {
            type.serializeTo(writer, entry, JsonSerConfig.create());
            assertEquals("{\"k\":{\"x\": 1}}", writer.toString());
        } finally {
            Objectory.recycle(writer);
        }

        // agrees with stringOf, with the Pair sibling, and reads back as a Map (not as a String)
        assertEquals("{\"k\": {\"x\": 1}}", type.stringOf(entry));
        assertEquals(inner, type.valueOf(type.stringOf(entry)).getValue());

        // an empty map, a null value and a nested empty structure keep working
        final BufferedJsonWriter w2 = Objectory.createBufferedJsonWriter();

        try {
            type.serializeTo(w2, new AbstractMap.SimpleEntry<>("k", new LinkedHashMap<>()), JsonSerConfig.create());
            assertEquals("{\"k\":{}}", w2.toString());
        } finally {
            Objectory.recycle(w2);
        }

        final BufferedJsonWriter w3 = Objectory.createBufferedJsonWriter();

        try {
            type.serializeTo(w3, new AbstractMap.SimpleEntry<>("k", null), JsonSerConfig.create());
            assertEquals("{\"k\":null}", w3.toString());
        } finally {
            Objectory.recycle(w3);
        }

        // a Unicode key and value survive the embedded write
        final Map<String, Integer> uni = new LinkedHashMap<>();
        uni.put("é中", 2);
        final MapEntryType<String, Map<String, Integer>> t2 = type;
        assertEquals("{\"é\": {\"é中\": 2}}", t2.stringOf(new AbstractMap.SimpleEntry<>("é", uni)));
    }

    // R05-2 sibling (2026-09-08): serializeTo writes the value through AbstractTupleType.serializeSlot, which
    // dispatches on the runtime class for a declared Object slot; appendTo went straight to the declared handler,
    // so a Map.Entry<String, Object> holding a map appended ObjectType's JSON stringOf form ({"k": 1}) where the
    // bare map, and this type's own serializeTo, use the toString()-style form ({k:1}).
    @SuppressWarnings({ "rawtypes", "unchecked" })
    @Test
    public void reviewFixes20260908_appendToObjectValueSlotUsesRuntimeType() throws IOException {
        final Map<String, Object> map = new LinkedHashMap<>();
        map.put("k", 1);
        map.put("s", "v");

        final Type objectSlot = Type.of("Map.Entry<String, Object>");
        final Map.Entry<String, Object> entry = new AbstractMap.SimpleEntry<>("v", map);

        assertEquals("{v:{k:1, s:v}}", appendToStringR052(objectSlot, entry));
        assertEquals("{v:{k:1, s:v}}", appendToWriterR052(objectSlot, entry));

        // an Object value slot appends exactly what the bare value's own handler appends
        for (final Object value : new Object[] { map, List.of(1, "a"), 7, 1.5d, true, "q" }) {
            assertEquals("{v:" + appendToStringR052(Type.of(value.getClass()), value) + "}",
                    appendToStringR052(objectSlot, new AbstractMap.SimpleEntry<>("v", value)), String.valueOf(value));
        }

        // a declared (non-Object) value type keeps its own handler, and a null value still writes the literal
        assertEquals("{v:{k:1, s:v}}", appendToStringR052(Type.of("Map.Entry<String, Map<String, Object>>"), entry));
        assertEquals("{v:null}", appendToStringR052(objectSlot, new AbstractMap.SimpleEntry<>("v", null)));
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static String appendToStringR052(final Type type, final Object value) throws IOException {
        final StringBuilder sb = new StringBuilder();
        type.appendTo(sb, value);
        return sb.toString();
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static String appendToWriterR052(final Type type, final Object value) throws IOException {
        final StringWriter sw = new StringWriter();
        type.appendTo(sw, value);
        return sw.toString();
    }

    // ---- deep review 2026-09-25 G014 begin ----

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static String serializeEntryG014(final Type type, final Object key, final JsonSerConfig config) throws IOException {
        final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();

        try {
            type.serializeTo(writer, new AbstractMap.SimpleEntry<>(key, "x"), config);
            return writer.toString();
        } finally {
            Objectory.recycle(writer);
        }
    }

    // G014-01: serializeTo wrote a config-sensitive key (date/time, long, BigDecimal) with stringOf, ignoring the
    // dateTimeFormat / writeLongAsString / writeBigDecimalAsPlain options the JSON map writer applies to the same key.
    @SuppressWarnings({ "rawtypes", "unchecked" })
    @Test
    public void testSerializeTo_configSensitiveKeyMatchesMapWriter() throws IOException {
        final Date key = new Date(1600000000123L);
        final Type dateKeyType = createType("Map.Entry<JUDate, String>");
        final JsonSerConfig isoTs = JsonSerConfig.create().setDateTimeFormat(DateTimeFormat.ISO_8601_TIMESTAMP);

        final String json = serializeEntryG014(dateKeyType, key, isoTs);
        assertEquals("{\"2020-09-13T12:26:40.123Z\":\"x\"}", json);
        Assertions.assertTrue(com.landawn.abacus.util.N.toJson(com.landawn.abacus.util.N.asMap(key, "x"), isoTs).contains("\"2020-09-13T12:26:40.123Z\""));
        assertEquals(key.getTime(), ((Map.Entry<Date, String>) dateKeyType.valueOf(json)).getKey().getTime());

        // The default map-key text includes fractional seconds when omitting them would change the key.
        final String defaultJson = serializeEntryG014(dateKeyType, key, JsonSerConfig.create());
        assertEquals("{\"2020-09-13T12:26:40.123+00:00\":\"x\"}", defaultJson);
        assertEquals(key, ((Map.Entry<Date, String>) dateKeyType.valueOf(defaultJson)).getKey());

        // writeLongAsString keeps a long key quoted even when quoteMapKey is off, like the map writer
        final Type longKeyType = createType("Map.Entry<Long, String>");
        final JsonSerConfig longAsString = JsonSerConfig.create().setWriteLongAsString(true).setQuoteMapKey(false);
        assertEquals("{\"5\":\"x\"}", serializeEntryG014(longKeyType, 5L, longAsString));
        assertEquals("{5:\"x\"}", serializeEntryG014(longKeyType, 5L, JsonSerConfig.create().setQuoteMapKey(false)));

        // writeBigDecimalAsPlain applies to a BigDecimal key
        final Type bigDecimalKeyType = createType("Map.Entry<BigDecimal, String>");
        assertEquals("{\"1000\":\"x\"}",
                serializeEntryG014(bigDecimalKeyType, new java.math.BigDecimal("1E+3"), JsonSerConfig.create().setWriteBigDecimalAsPlain(true)));
    }

    // ---- deep review 2026-09-25 G014 end ----

    // ---- bug review 2026-09-27 G114 begin ----

    // G114-01: with stringQuotation '\'' a config-sensitive key the type already quoted ('5', an ISO date) was wrapped
    // in another pair of double quotes ("'5'"), so the entry no longer read back.
    @SuppressWarnings({ "rawtypes", "unchecked" })
    @Test
    public void testSerializeTo_singleQuotedConfigSensitiveKeyNotDoubleQuoted() throws IOException {
        final Type longKeyType = createType("Map.Entry<Long, String>");
        final JsonSerConfig longAsString = JsonSerConfig.create().setStringQuotation('\'').setWriteLongAsString(true);
        final String json = serializeEntryG014(longKeyType, 5L, longAsString);
        assertEquals("{'5':'x'}", json);
        assertEquals(5L, ((Map.Entry<Long, String>) longKeyType.valueOf(json)).getKey());

        final Date key = new Date(1600000000123L);
        final Type dateKeyType = createType("Map.Entry<JUDate, String>");
        final JsonSerConfig isoTs = JsonSerConfig.create().setStringQuotation('\'').setDateTimeFormat(DateTimeFormat.ISO_8601_TIMESTAMP);
        final String dateJson = serializeEntryG014(dateKeyType, key, isoTs);
        assertEquals("{'2020-09-13T12:26:40.123Z':'x'}", dateJson);
        assertEquals(key.getTime(), ((Map.Entry<Date, String>) dateKeyType.valueOf(dateJson)).getKey().getTime());
    }

    // ---- bug review 2026-09-27 G114 end ----

    // ---- bug review 2026-09-27 verify G117 begin ----
    // Entry key under each stringQuotation: '\'' keeps the type's own quotes, '"' and none are unchanged, and a String key
    // whose text is wrapped in quotes is still written as a quoted String.
    @SuppressWarnings({ "rawtypes", "unchecked" })
    @Test
    public void testSerializeTo_configSensitiveKeyUnderEachStringQuotation() throws IOException {
        final Type longKeyType = createType("Map.Entry<Long, String>");
        assertEquals("{'5':'x'}",
                serializeEntryG014(longKeyType, 5L, JsonSerConfig.create().setStringQuotation('\'').setWriteLongAsString(true).setQuoteMapKey(false)));
        assertEquals("{\"5\":\"x\"}", serializeEntryG014(longKeyType, 5L, JsonSerConfig.create().setStringQuotation('"').setWriteLongAsString(true)));
        assertEquals("{\"5\":x}", serializeEntryG014(longKeyType, 5L, JsonSerConfig.create().setStringQuotation((char) 0).setWriteLongAsString(true)));
        assertEquals("{5:x}",
                serializeEntryG014(longKeyType, 5L, JsonSerConfig.create().setStringQuotation((char) 0).setWriteLongAsString(true).setQuoteMapKey(false)));

        final Type atomicLongKeyType = createType("Map.Entry<AtomicLong, String>");
        assertEquals("{'7':'x'}", serializeEntryG014(atomicLongKeyType, new java.util.concurrent.atomic.AtomicLong(7),
                JsonSerConfig.create().setStringQuotation('\'').setWriteLongAsString(true)));

        final Type stringKeyType = createType("Map.Entry<String, String>");
        final String json = serializeEntryG014(stringKeyType, "'k'", JsonSerConfig.create().setStringQuotation('\'').setWriteLongAsString(true));
        assertEquals("{\"'k'\":'x'}", json);
        assertEquals("'k'", ((Map.Entry<String, String>) stringKeyType.valueOf(json)).getKey());
    }
    // ---- bug review 2026-09-27 verify G117 end ----

    // ---- bug review 2026-10-02 G114 begin ----

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static String serializeRawEntryG114(final Type type, final Object key, final Object value, final JsonSerConfig config) throws IOException {
        final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();

        try {
            type.serializeTo(writer, new AbstractMap.SimpleEntry<>(key, value), config);
            return writer.toString();
        } finally {
            Objectory.recycle(writer);
        }
    }

    // G114-03: a key declared as Object (a raw Map.Entry property) was written by the value writer of its runtime handler, so the
    // map-key quoting rule was skipped: {5:"x"} under the default config (invalid JSON), {a b:1} under a null config.
    // It is now quoted by the rule of its runtime class, as the JSON map writer quotes the same key of a Map<Object, ..>.
    @SuppressWarnings({ "rawtypes", "unchecked" })
    @Test
    public void testSerializeTo_objectKeyFollowsMapKeyQuoting() throws IOException {
        final Type objectKeyType = createType("Map.Entry<Object, Object>");
        final JsonSerConfig defaultConfig = JsonSerConfig.create();

        assertEquals("{\"5\":\"x\"}", serializeRawEntryG114(objectKeyType, 5, "x", defaultConfig));
        assertEquals("{\"true\":1}", serializeRawEntryG114(objectKeyType, true, 1, defaultConfig));
        assertEquals("{\"2020-09-13T12:26:40.123+00:00\":\"y\"}", serializeRawEntryG114(objectKeyType, new Date(1600000000123L), "y", defaultConfig));
        // the same text as a declared key type gives
        assertEquals(serializeRawEntryG114(createType("Map.Entry<Integer, Object>"), 5, "x", defaultConfig),
                serializeRawEntryG114(objectKeyType, 5, "x", defaultConfig));
        // an entry held in an Object slot (list element) goes through the same handler
        assertEquals("[{\"5\":\"x\"}]", com.landawn.abacus.util.N.toJson(List.of(new AbstractMap.SimpleEntry<>(5, "x"))));

        // a String key stays quoted under a null config, so the text reads back
        final String json = serializeRawEntryG114(objectKeyType, "a b", 1, null);
        assertEquals("{\"a b\":1}", json);
        assertEquals("a b", ((Map.Entry<Object, Object>) objectKeyType.valueOf(json)).getKey());

        // quoteMapKey=false still leaves a number bare; a config-sensitive key keeps its configured text
        assertEquals("{5:\"x\"}", serializeRawEntryG114(objectKeyType, 5, "x", JsonSerConfig.create().setQuoteMapKey(false)));
        assertEquals("{\"5\":\"x\"}", serializeRawEntryG114(objectKeyType, 5L, "x", JsonSerConfig.create().setWriteLongAsString(true).setQuoteMapKey(false)));
        // a null key and an enum key are unchanged
        assertEquals("{\"null\":\"x\"}", serializeRawEntryG114(objectKeyType, null, "x", defaultConfig));
        assertEquals("{\"MONDAY\":\"x\"}", serializeRawEntryG114(objectKeyType, java.time.DayOfWeek.MONDAY, "x", defaultConfig));
    }

    // ---- bug review 2026-10-02 G114 end ----

    // ---- bug review 2026-10-02 verify G121 begin ----

    public static class G121RawEntryBean {
        @SuppressWarnings("rawtypes")
        private Map.Entry entry;

        @SuppressWarnings("rawtypes")
        public Map.Entry getEntry() {
            return entry;
        }

        @SuppressWarnings("rawtypes")
        public void setEntry(final Map.Entry entry) {
            this.entry = entry;
        }
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static String serializeEntryG121(final Type type, final Object entry, final JsonXmlSerConfig<?> config) throws IOException {
        if (config instanceof com.landawn.abacus.parser.XmlSerConfig) {
            final com.landawn.abacus.util.BufferedXmlWriter writer = Objectory.createBufferedXmlWriter();

            try {
                type.serializeTo(writer, entry, config);
                return writer.toString();
            } finally {
                Objectory.recycle(writer);
            }
        }

        final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();

        try {
            type.serializeTo(writer, entry, config);
            return writer.toString();
        } finally {
            Objectory.recycle(writer);
        }
    }

    // G114-03: an Object-typed scalar key is written exactly as the same key under its own declared key type, for every config
    // (null, default, quoteMapKey=false, writeLongAsString, single quotes, XML); a collection key keeps its structural form.
    @SuppressWarnings({ "rawtypes" })
    @Test
    public void testSerializeTo_objectKeyMatchesDeclaredKeyType() throws IOException {
        final Type objectKeyType = createType("Map.Entry<Object, Object>");
        final Object[] keys = { 5, 5L, 1.5d, true, 'c', "a b", new java.math.BigDecimal("1E+3"), java.time.LocalDate.of(2020, 1, 2) };
        final List<JsonXmlSerConfig<?>> configs = java.util.Arrays.asList(null, JsonSerConfig.create(), JsonSerConfig.create().setQuoteMapKey(false),
                JsonSerConfig.create().setWriteLongAsString(true), JsonSerConfig.create().setStringQuotation('\'').setCharQuotation('\''),
                com.landawn.abacus.parser.XmlSerConfig.create());

        for (final Object key : keys) {
            final Type declaredKeyType = createType("Map.Entry<" + Type.of(key.getClass()).name() + ", Object>");

            for (final JsonXmlSerConfig<?> config : configs) {
                assertEquals(serializeEntryG121(declaredKeyType, new AbstractMap.SimpleEntry<>(key, "x"), config),
                        serializeEntryG121(objectKeyType, new AbstractMap.SimpleEntry<>(key, "x"), config), key + " / " + config);
            }
        }

        assertEquals("{\"5\":x}", serializeEntryG121(objectKeyType, new AbstractMap.SimpleEntry<>(5, "x"), com.landawn.abacus.parser.XmlSerConfig.create()));
        // unchanged: a collection key is still written by the generic object handler
        assertEquals("{[1, 2]:\"x\"}", serializeEntryG121(objectKeyType, new AbstractMap.SimpleEntry<>(List.of(1, 2), "x"), JsonSerConfig.create()));
    }

    // G114-03: the original failing input - a raw Map.Entry bean property was written as {"entry": {5:"x"}} (invalid JSON). The key now
    // reads back as the String "5", as a Map<Object, ..> key does; text written by the old code is still read as before.
    @Test
    public void testToJson_rawEntryPropertyKeyIsQuoted() {
        final G121RawEntryBean bean = new G121RawEntryBean();
        bean.setEntry(new AbstractMap.SimpleEntry<>(5, "x"));

        final String json = com.landawn.abacus.util.N.toJson(bean);
        assertEquals("{\"entry\": {\"5\":\"x\"}}", json);
        assertEquals("5", com.landawn.abacus.util.N.fromJson(json, G121RawEntryBean.class).getEntry().getKey());
        assertEquals("{\"entry\": {5:\"x\"}}", com.landawn.abacus.util.N.toJson(bean, JsonSerConfig.create().setQuoteMapKey(false)));

        assertEquals(5, com.landawn.abacus.util.N.fromJson("{\"entry\": {5:\"x\"}}", G121RawEntryBean.class).getEntry().getKey());
    }

    // ---- bug review 2026-10-02 verify G121 end ----

    // ---- bug review 2026-10-02 final G128 begin ----

    // G114-03 also covers a declared key type served by the generic object handler (Serializable, Comparable): its scalar key
    // is quoted by the rule of its runtime class, exactly as an Object-typed key; a key type with its own handler is unchanged.
    @SuppressWarnings({ "rawtypes" })
    @Test
    public void testSerializeTo_genericObjectHandlerKeyFollowsMapKeyQuoting() throws IOException {
        final JsonSerConfig defaultConfig = JsonSerConfig.create();
        final Type objectKeyType = createType("Map.Entry<Object, Object>");

        for (final String keyTypeName : new String[] { "java.io.Serializable", "Comparable" }) {
            final Type keyType = createType("Map.Entry<" + keyTypeName + ", Object>");

            assertEquals("{\"5\":\"x\"}", serializeRawEntryG114(keyType, 5, "x", defaultConfig), keyTypeName);
            assertEquals(serializeRawEntryG114(objectKeyType, true, 1, defaultConfig), serializeRawEntryG114(keyType, true, 1, defaultConfig), keyTypeName);
            assertEquals("{5:\"x\"}", serializeRawEntryG114(keyType, 5, "x", JsonSerConfig.create().setQuoteMapKey(false)), keyTypeName);
            assertEquals("{\"a b\":1}", serializeRawEntryG114(keyType, "a b", 1, null), keyTypeName);
        }

        // a declared Number key keeps its own handler (unchanged): the same quoted text as before
        assertEquals("{\"5\":\"x\"}", serializeRawEntryG114(createType("Map.Entry<Number, Object>"), 5, "x", defaultConfig));
    }

    // ---- bug review 2026-10-02 final G128 end ----

    // ---- deep review 2026-10-27 G136 begin ----

    // G009-06: valueOf returns an AbstractMap.SimpleEntry, so the value fits a slot declared as AbstractMap.SimpleEntry, which
    // TypeFactory maps to this handler too. It returned the parsed HashMap's own node (java.util.HashMap$Node).
    @Test
    public void testValueOf_returnsSimpleEntryForMapEntryAndSimpleEntryTypes() {
        final Map.Entry<String, Integer> entry = mapEntryType.valueOf("{\"key\":123}");
        assertEquals(AbstractMap.SimpleEntry.class, entry.getClass());
        assertEquals(new AbstractMap.SimpleEntry<>("key", 123), entry);
        entry.setValue(124);
        assertEquals(124, entry.getValue());

        final Type<AbstractMap.SimpleEntry<String, Integer>> simpleEntryType = Type
                .of(new com.landawn.abacus.util.TypeReference<AbstractMap.SimpleEntry<String, Integer>>() {
                });
        final AbstractMap.SimpleEntry<String, Integer> simpleEntry = simpleEntryType.valueOf("{\"k\":1}");
        assertEquals(new AbstractMap.SimpleEntry<>("k", 1), simpleEntry);
        assertEquals(AbstractMap.SimpleEntry.class, simpleEntry.getClass());
        assertEquals(simpleEntry, simpleEntryType.valueOf(simpleEntryType.stringOf(simpleEntry)));

        // Unchanged: an empty object is null, more than one entry is rejected, a repeated key keeps its last value.
        Assertions.assertNull(simpleEntryType.valueOf("{}"));
        assertEquals("Map.Entry JSON must contain exactly one entry, but got: 2",
                assertThrows(IllegalArgumentException.class, () -> simpleEntryType.valueOf("{\"a\":1,\"b\":2}")).getMessage());
        assertEquals(new AbstractMap.SimpleEntry<>("a", 2), mapEntryType.valueOf("{\"a\":1,\"a\":2}"));
    }

    // ---- deep review 2026-10-27 G136 end ----

    // ---- deep review 2026-10-27 verify G142 begin ----

    // G009-06 neighbours: valueOf(Object) and a null value also give an AbstractMap.SimpleEntry, equal (and of equal hash) to the
    // JDK entries and java.io.Serializable (the former HashMap node was not); null, blank and "{}" still give null.
    @Test
    public void testValueOf_simpleEntryForObjectAndNullValueIsSerializableG142() throws Exception {
        final Map.Entry<String, Integer> nullValue = mapEntryType.valueOf("{\"a\":null}");
        assertEquals(AbstractMap.SimpleEntry.class, nullValue.getClass());
        assertEquals(new AbstractMap.SimpleEntry<>("a", null), nullValue);
        assertEquals("a=null", nullValue.toString());

        final Map.Entry<String, Integer> converted = mapEntryType.valueOf((Object) Map.entry("k", 2));
        assertEquals(AbstractMap.SimpleEntry.class, converted.getClass());
        assertEquals(Map.entry("k", 2), converted);
        assertEquals(Map.entry("k", 2).hashCode(), converted.hashCode());
        assertEquals(new AbstractMap.SimpleImmutableEntry<>("k", 2), converted);

        final java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (java.io.ObjectOutputStream os = new java.io.ObjectOutputStream(bytes)) {
            os.writeObject(converted);
        }
        try (java.io.ObjectInputStream is = new java.io.ObjectInputStream(new java.io.ByteArrayInputStream(bytes.toByteArray()))) {
            assertEquals(converted, is.readObject());
        }

        Assertions.assertNull(mapEntryType.valueOf((String) null));
        Assertions.assertNull(mapEntryType.valueOf(" "));
        Assertions.assertNull(mapEntryType.valueOf("{}"));
    }

    // ---- deep review 2026-10-27 verify G142 end ----

    private static String serialize2(final Type type, final Object value) throws Exception {
        final BufferedJsonWriter w = Objectory.createBufferedJsonWriter();
        try {
            type.serializeTo(w, value, null);
            return w.toString();
        } finally {
            Objectory.recycle(w);
        }
    }

    @Test
    public void testMapEntryEmptyObjectAndNullKeySerialization() throws Exception {
        final Type<Map.Entry<String, Integer>> type = Type.of("Map.Entry<String, Integer>");
        assertNull(type.valueOf("{ }"));
        assertEquals("{null:1}", serialize2(type, new AbstractMap.SimpleEntry<>(null, 1)));
    }

    public static class StructuredKeyBean {
        private String name;
        private int id;

        public StructuredKeyBean() {
        }

        public StructuredKeyBean(final String name, final int id) {
            this.name = name;
            this.id = id;
        }

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }

        public int getId() {
            return id;
        }

        public void setId(final int id) {
            this.id = id;
        }
    }

    @Test
    public void testSerializeTo_declaredNonSerializableStructuredKeyUsesSerializeSlot() throws IOException {
        // Declared Map key: embedded structural JSON under JsonSerConfig, XML-escaped JSON under XmlSerConfig
        final Type<Map.Entry<Map<String, Integer>, Integer>> mapKeyType = Type.of("Map.Entry<Map<String, Integer>, Integer>");
        final Map<String, Integer> mapKey = new LinkedHashMap<>();
        mapKey.put("a", 1);
        final Map.Entry<Map<String, Integer>, Integer> mapEntry = new AbstractMap.SimpleEntry<>(mapKey, 2);

        assertEquals("{{\"a\": 1}:2}", serializeEntryG121(mapKeyType, mapEntry, JsonSerConfig.create()));
        assertEquals("{{\"a\": 1}:2}", serializeEntryG121(mapKeyType, mapEntry, JsonSerConfig.create().setPrettyFormat(true)));
        assertEquals("{{&quot;a&quot;: 1}:2}", serializeEntryG121(mapKeyType, mapEntry, com.landawn.abacus.parser.XmlSerConfig.create()));

        // Declared Bean key
        final Type<Map.Entry<StructuredKeyBean, Integer>> beanKeyType = Type.of("Map.Entry<" + StructuredKeyBean.class.getCanonicalName() + ", Integer>");
        final Map.Entry<StructuredKeyBean, Integer> beanEntry = new AbstractMap.SimpleEntry<>(new StructuredKeyBean("k", 7), 3);

        assertEquals("{{\"name\": \"k\", \"id\": 7}:3}", serializeEntryG121(beanKeyType, beanEntry, JsonSerConfig.create()));
        assertEquals("{{&quot;name&quot;: &quot;k&quot;, &quot;id&quot;: 7}:3}",
                serializeEntryG121(beanKeyType, beanEntry, com.landawn.abacus.parser.XmlSerConfig.create()));

        // Declared non-serializable List<Object> key
        final Type<Map.Entry<List<Object>, Integer>> listKeyType = Type.of("Map.Entry<List<Object>, Integer>");
        final Map.Entry<List<Object>, Integer> listEntry = new AbstractMap.SimpleEntry<>(List.of("x", 1), 4);

        assertEquals("{[\"x\", 1]:4}", serializeEntryG121(listKeyType, listEntry, JsonSerConfig.create()));
        assertEquals("{[&quot;x&quot;, 1]:4}", serializeEntryG121(listKeyType, listEntry, com.landawn.abacus.parser.XmlSerConfig.create()));

        // XML present-null rejection propagates into structured keys via AbstractTupleType.serializeSlot
        final Type<Map.Entry<Map<String, com.landawn.abacus.util.u.Nullable<Integer>>, Integer>> nullableMapKeyType = Type
                .of("Map.Entry<Map<String, Nullable<Integer>>, Integer>");
        final Map<String, com.landawn.abacus.util.u.Nullable<Integer>> presentNullKey = new LinkedHashMap<>();
        presentNullKey.put("p", com.landawn.abacus.util.u.Nullable.of((Integer) null));
        assertThrows(ParsingException.class, () -> serializeEntryG121(nullableMapKeyType, new AbstractMap.SimpleEntry<>(presentNullKey, 5),
                com.landawn.abacus.parser.XmlSerConfig.create()));
    }

    @Test
    public void testStringOfAndEnumKeyAndXmlQuoteEscaping() throws IOException {
        // A declared alias controls the string form too. Raw mismatches below keep runtime dispatch.
        final Type<Map.Entry<String, Boolean>> boolIntEntryType = Type.of("Map.Entry<String, BooleanInt>");
        final Map.Entry<String, Boolean> flag = new AbstractMap.SimpleEntry<>("flag", Boolean.TRUE);
        assertEquals("{\"flag\": \"1\"}", boolIntEntryType.stringOf(flag));
        assertEquals(flag, boolIntEntryType.valueOf(boolIntEntryType.stringOf(flag)));

        @SuppressWarnings({ "rawtypes", "unchecked" })
        final Type<Map.Entry> stringStringEntryType = (Type) Type.of("Map.Entry<String, String>");
        assertEquals("{\"k\": 1}", stringStringEntryType.stringOf(new AbstractMap.SimpleEntry<>("k", 1)));

        // Enum keys follow JSON map-key quoting rules under null, XmlSerConfig, and EnumType.ORDINAL
        final Type<Map.Entry<java.time.DayOfWeek, Integer>> enumEntryType = Type.of("Map.Entry<java.time.DayOfWeek, Integer>");
        assertEquals("{\"MONDAY\":1}", serializeEntryG121(enumEntryType, new AbstractMap.SimpleEntry<>(java.time.DayOfWeek.MONDAY, 1), null));
        assertEquals("{\"MONDAY\":1}", serializeEntryG121(enumEntryType, new AbstractMap.SimpleEntry<>(java.time.DayOfWeek.MONDAY, 1),
                com.landawn.abacus.parser.XmlSerConfig.create()));

        final Type<Map.Entry<java.time.DayOfWeek, Integer>> ordinalEnumEntryType = Type.of("Map.Entry<java.time.DayOfWeek(ORDINAL), Integer>");
        assertEquals("{\"0\":5}",
                serializeEntryG121(ordinalEnumEntryType, new AbstractMap.SimpleEntry<>(java.time.DayOfWeek.MONDAY, 5), JsonSerConfig.create()));
        assertEquals("{0:5}", serializeEntryG121(ordinalEnumEntryType, new AbstractMap.SimpleEntry<>(java.time.DayOfWeek.MONDAY, 5),
                JsonSerConfig.create().setQuoteMapKey(false)));

        // Key containing '"' on BufferedXmlWriter escapes interior quote for JSON so XML-decoded text remains valid JSON
        assertEquals("{\"a\\&quot;b\":1}",
                serializeEntryG121(mapEntryType, new AbstractMap.SimpleEntry<>("a\"b", 1), com.landawn.abacus.parser.XmlSerConfig.create()));
    }

    public enum BackslashNamedKey {
        @com.landawn.abacus.annotation.JsonXmlField(name = "a\\b")
        A, B
    }

    @Test
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public void testEnumKeyIsEscapedOnceAndQuotedUnderEveryConfig() throws IOException {
        for (final String typeName : new String[] { "Map.Entry", "Map.ImmutableEntry" }) {
            // noStringQuotation(): the key text is JSON-escaped once (its JSON name is a\b) and still quoted as a map key.
            final Type entryType = Type.of(typeName + "<" + BackslashNamedKey.class.getCanonicalName() + ", Integer>");
            final Object entry = typeName.equals("Map.Entry") ? new AbstractMap.SimpleEntry<>(BackslashNamedKey.A, 5)
                    : new AbstractMap.SimpleImmutableEntry<>(BackslashNamedKey.A, 5);
            final String json = serializeEntryG121(entryType, entry, JsonSerConfig.create().noStringQuotation());
            assertEquals("{\"a\\\\b\":5}", json, typeName);
            assertEquals(BackslashNamedKey.A, ((Map.Entry) entryType.valueOf(json)).getKey(), typeName);

            // A null config quotes an ORDINAL enum key as documented ({"2":5}), like the default JsonSerConfig.
            final Type ordinalType = Type.of(typeName + "<java.time.DayOfWeek(ORDINAL), Integer>");
            final Object ordinalEntry = typeName.equals("Map.Entry") ? new AbstractMap.SimpleEntry<>(java.time.DayOfWeek.WEDNESDAY, 5)
                    : new AbstractMap.SimpleImmutableEntry<>(java.time.DayOfWeek.WEDNESDAY, 5);
            final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();

            try {
                ordinalType.serializeTo(writer, ordinalEntry, null);
                assertEquals("{\"2\":5}", writer.toString(), typeName);
            } finally {
                Objectory.recycle(writer);
            }

            assertEquals("{2:5}", serializeEntryG121(ordinalType, ordinalEntry, JsonSerConfig.create().setQuoteMapKey(false)), typeName);
        }
    }

    @Test
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public void testOrdinalEnumKeyRoundTripsThroughSerializeToAndValueOf() throws IOException {
        // An ORDINAL enum key is written as a quoted ordinal ({"0":5}) and reads back as the same constant.
        final Type<Map.Entry<java.time.DayOfWeek, Integer>> ordinalEnumEntryType = Type.of("Map.Entry<java.time.DayOfWeek(ORDINAL), Integer>");
        final String json = serializeEntryG121(ordinalEnumEntryType, new AbstractMap.SimpleEntry<>(java.time.DayOfWeek.WEDNESDAY, 5), JsonSerConfig.create());
        assertEquals("{\"2\":5}", json);

        final Map.Entry<java.time.DayOfWeek, Integer> back = ordinalEnumEntryType.valueOf(json);
        assertEquals(java.time.DayOfWeek.WEDNESDAY, back.getKey());
        assertEquals(Integer.valueOf(5), back.getValue());
    }

    @Test
    public void testAppendToDispatchesObjectKeyOnRuntimeClass() throws IOException {
        final Type<Map.Entry<Object, Object>> entryType = Type.of("Map.Entry<Object, Object>");
        final Map.Entry<Object, Object> mapKeyEntry = new AbstractMap.SimpleEntry<>(Map.of("k", 1), Map.of("v", 2));
        final StringBuilder sb = new StringBuilder();
        entryType.appendTo(sb, mapKeyEntry);
        assertEquals("{{k:1}:{v:2}}", sb.toString());

        final java.io.StringWriter sw = new java.io.StringWriter();
        entryType.appendTo(sw, mapKeyEntry);
        assertEquals("{{k:1}:{v:2}}", sw.toString());

        final Type<AbstractMap.SimpleImmutableEntry<Object, Object>> immEntryType = Type.of("Map.ImmutableEntry<Object, Object>");
        final AbstractMap.SimpleImmutableEntry<Object, Object> listKeyEntry = new AbstractMap.SimpleImmutableEntry<>(List.of("a", "b"), List.of("c", "d"));
        final StringBuilder sbImm = new StringBuilder();
        immEntryType.appendTo(sbImm, listKeyEntry);
        assertEquals("{[a, b]:[c, d]}", sbImm.toString());
    }
}
