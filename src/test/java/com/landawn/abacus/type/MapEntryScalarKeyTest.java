package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.AbstractMap.SimpleEntry;
import java.util.AbstractMap.SimpleImmutableEntry;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.annotation.JsonXmlCreator;
import com.landawn.abacus.annotation.JsonXmlField;
import com.landawn.abacus.annotation.JsonXmlValue;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.parser.JsonParser;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.parser.ParserFactory;
import com.landawn.abacus.parser.ParserUtil;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.DateTimeFormat;
import com.landawn.abacus.util.Objectory;
import com.landawn.abacus.util.TypeReference;

class MapEntryScalarKeyTest extends TestBase {

    @Test
    void entryTextUsesTheDeclaredKeyAndValueHandlers() {
        final byte[] bytes = { 1, 2 };

        for (final String name : List.of("Map.Entry", "Map.ImmutableEntry")) {
            final Type<Map.Entry<Boolean, byte[]>> type = Type.of(name + "<BooleanChar, Base64Encoded>");
            final String text = type.stringOf(new SimpleImmutableEntry<>(true, bytes));
            assertEquals("{\"Y\": \"AQI=\"}", text);
            assertEquals(Boolean.TRUE, type.valueOf(text).getKey());
            assertArrayEquals(bytes, type.valueOf(text).getValue());
            assertNull(type.stringOf(null));

            final Type<Map.Entry<Boolean, Boolean>> flags = Type.of(name + "<BooleanInt, BooleanChar>");
            final Map.Entry<Boolean, Boolean> entry = new SimpleImmutableEntry<>(true, false);
            assertEquals("{\"1\": \"N\"}", flags.stringOf(entry));
            assertEquals(entry, flags.valueOf(flags.stringOf(entry)));
        }
    }

    @Test
    void entryTextReleasesCycleGuardsAndBuffersAfterFailure() {
        final Type<Map.Entry<String, Object>> type = Type.of("Map.Entry<String, Object>");
        final SimpleEntry<String, Object> entry = new SimpleEntry<>("loop", null);
        entry.setValue(entry);
        assertThrows(ParsingException.class, () -> type.stringOf(entry));
        entry.setValue(Map.of("ok", 1));
        assertEquals("{\"loop\": {\"ok\": 1}}", type.stringOf(entry));

        final Type<SimpleImmutableEntry<String, Object>> immutable = Type.of("Map.ImmutableEntry<String, Object>");
        final Map<String, Object> inner = new LinkedHashMap<>();
        final SimpleImmutableEntry<String, Object> nested = new SimpleImmutableEntry<>("loop", inner);
        inner.put("ref", nested);
        assertThrows(ParsingException.class, () -> immutable.stringOf(nested));
        inner.put("ref", 2);
        assertEquals("{\"loop\": {\"ref\": 2}}", immutable.stringOf(nested));
    }

    @Test
    void defaultDateKeysKeepMillisecondsAndTimestampNanos() {
        final JsonParser parser = ParserFactory.createJsonParser();
        final Map<Date, Integer> dates = Map.of(new Date(0), 0, new Date(1), 1, new Date(2), 2, new Date(-1), -1);
        final Map<Timestamp, Integer> timestamps = Map.of(new Timestamp(0), 0, Timestamp.from(Instant.EPOCH.plusNanos(1)), 1,
                Timestamp.from(Instant.EPOCH.plusNanos(2)), 2, Timestamp.from(Instant.EPOCH.minusNanos(1)), -1);
        assertEquals(dates, parser.deserialize(parser.serialize(dates), Type.of("Map<JUDate, Integer>")));
        assertEquals(timestamps, parser.deserialize(parser.serialize(timestamps), Type.of("Map<Timestamp, Integer>")));

        for (final String name : List.of("Map.Entry", "Map.ImmutableEntry")) {
            final Type<Map.Entry<Timestamp, Integer>> type = Type.of(name + "<Timestamp, Integer>");

            for (final Map.Entry<Timestamp, Integer> entry : timestamps.entrySet()) {
                final String text = type.stringOf(new SimpleImmutableEntry<>(entry));
                assertEquals(parser.serialize(Map.of(entry.getKey(), entry.getValue())), text);
                assertEquals(entry, type.valueOf(text));
            }
        }
    }

    @Test
    void wildcardEntryKeysUseThePrecisionOfTheirDeclaredBound() {
        final Type<Map.Entry<? extends Date, Integer>> dates = Type.of(new TypeReference<Map.Entry<? extends Date, Integer>>() {
        });
        final Type<Map.Entry<? extends Timestamp, Integer>> timestamps = Type.of(new TypeReference<Map.Entry<? extends Timestamp, Integer>>() {
        });
        final Map.Entry<Date, Integer> date = Map.entry(new Date(123), 1);
        final Map.Entry<Timestamp, Integer> timestamp = Map.entry(Timestamp.from(Instant.EPOCH.minusNanos(1)), 2);
        assertEquals(date, dates.valueOf(dates.stringOf(date)));
        assertEquals(timestamp, timestamps.valueOf(timestamps.stringOf(timestamp)));
    }

    @Test
    void fractionsKeepDistinctTemporalNamesAndRespectExplicitPrecision() {
        final JsonParser parser = ParserFactory.createJsonParser();
        final Instant instant = Instant.EPOCH.minusNanos(1);
        final Map<Object, Integer> mixed = new LinkedHashMap<>();
        mixed.put(new Date(-1), 1);
        mixed.put(Instant.ofEpochMilli(-1), 2);
        mixed.put(Timestamp.from(instant), 3);
        mixed.put(instant, 4);
        final String text = parser.serialize(mixed);
        assertEquals("{\"1969-12-31T23:59:59.999+00:00\": 1, \"1969-12-31T23:59:59.999Z\": 2, "
                + "\"1969-12-31T23:59:59.999999999+00:00\": 3, \"1969-12-31T23:59:59.999999999Z\": 4}", text);
        assertEquals(4, parser.deserialize(text, Map.class).size());

        assertEquals("{\"1970-01-01T00:00:00Z\": 0}", parser.serialize(Map.of(new Date(0), 0)));
        assertEquals("{\"1970-01-01T00:00:00.001Z\": 1}", parser.serialize(Map.of(new Timestamp(1), 1)));
        assertEquals("{\"1969-12-31T23:59:59.999999+00:00\": 1}", parser.serialize(Map.of(Timestamp.from(Instant.EPOCH.minusNanos(1000)), 1)));
        final Map<Timestamp, Integer> precise = Map.of(Timestamp.from(instant), 1);
        assertEquals("{\"1969-12-31T23:59:59.999Z\": 1}",
                parser.serialize(precise, JsonSerConfig.create().setDateTimeFormat(DateTimeFormat.ISO_8601_TIMESTAMP)));
        assertEquals("{\"1969-12-31T23:59:59Z\": 1}", parser.serialize(precise, JsonSerConfig.create().setDateTimeFormat(DateTimeFormat.ISO_8601_DATE_TIME)));

        for (final Instant outside : List.of(Instant.parse("0000-12-31T23:59:59.999999999Z"), Instant.parse("+10000-01-01T00:00:00.001000001Z"))) {
            assertThrows(IllegalArgumentException.class, () -> parser.serialize(Map.of(Date.from(outside), 1)));
            assertThrows(IllegalArgumentException.class, () -> parser.serialize(Map.of(Timestamp.from(outside), 1)));
        }
    }

    @Test
    void distinguishesBooleanAndNumberLiteralsFromTextThatNeedsQuoting() {
        for (final String literal : new String[] { "true", "false", "0", "-0", "10", "-10", "0.0", "-0.001", "12.34", "0E+12", "2e-10", "9e0" }) {
            assertTrue(MapEntryType.isJsonScalarLiteral(literal), literal);
            assertEquals(!"true".equals(literal) && !"false".equals(literal), ParserUtil.isJsonNumber(literal), literal);
        }
        for (final String text : new String[] { null, "", "True", "null", "-", "+2", ".1", "00", "-01", "2.", "3..1", "1.a", "1./", "1e", "1E+", "1e-", "1e.a",
                "1ea", "2e0x", " 0", "0 ", "NaN", "Infinity", "1_000", "０" }) {
            assertFalse(MapEntryType.isJsonScalarLiteral(text), String.valueOf(text));
            assertFalse(ParserUtil.isJsonNumber(text), String.valueOf(text));
        }
    }

    @Test
    void mapsAndEntriesQuoteEnumValuesUsingTheSameRules() throws IOException {
        final JsonParser parser = ParserFactory.createJsonParser();
        final Type<Map<NumericKey, Integer>> mapType = Type.of(new TypeReference<Map<NumericKey, Integer>>() {
        });
        final Map<NumericKey, Integer> map = Map.of(NumericKey.VALUE, 7);
        final String json = parser.serialize(map);
        assertEquals("{\"4\": 7}", json);
        assertEquals(map, parser.deserialize(json, mapType));
        assertEquals("{4: 7}", parser.serialize(map, JsonSerConfig.create().setQuoteMapKey(false)));

        final Type<Map<StructuredKey, Integer>> structuredType = Type.of(new TypeReference<Map<StructuredKey, Integer>>() {
        });
        final Map<StructuredKey, Integer> structured = Map.of(StructuredKey.VALUE, 7);
        final String structuredJson = parser.serialize(structured);
        assertEquals(Map.of(parser.serialize(StructuredKey.VALUE), 7), parser.deserialize(structuredJson, Map.class));
        assertEquals(structured, parser.deserialize(structuredJson, structuredType));
        final Type<Map.Entry<StructuredKey, Integer>> entryType = Type.of(new TypeReference<Map.Entry<StructuredKey, Integer>>() {
        });
        final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();
        try {
            entryType.serializeTo(writer, Map.entry(StructuredKey.VALUE, 7), JsonSerConfig.create());
            assertEquals(structuredJson.replace(": 7}", ":7}"), writer.toString());
        } finally {
            Objectory.recycle(writer);
        }
    }

    public enum NumericKey {
        VALUE;

        @JsonXmlValue
        public int code() {
            return 4;
        }

        @JsonXmlCreator
        public static NumericKey of(final int code) {
            return code == 4 ? VALUE : null;
        }
    }

    public enum StructuredKey {
        VALUE;

        @JsonXmlValue
        public String[] parts() {
            return new String[] { "a\"b", "c\\d" };
        }

        @JsonXmlCreator
        public static StructuredKey of(final String[] parts) {
            return Arrays.equals(VALUE.parts(), parts) ? VALUE : null;
        }
    }

    @Test
    @SuppressWarnings("deprecation") // Exercise the explicitly supported unquoted-key mode.
    void unquotedEnumKeyModeStillQuotesMalformedNumbers() throws IOException {
        final Type<Map.Entry<ScalarKey, Integer>> type = Type.of(new TypeReference<Map.Entry<ScalarKey, Integer>>() {
        });
        final JsonSerConfig config = JsonSerConfig.create().noStringQuotation().setQuoteMapKey(false);
        assertSerializedEntry(type, config, ScalarKey.SCIENTIFIC, "{1.25e-3:7}");
        assertSerializedEntry(type, config, ScalarKey.BOOLEAN, "{false:7}");
        assertSerializedEntry(type, config, ScalarKey.LEADING_ZERO, "{\"01\":7}");
        assertSerializedEntry(type, config, ScalarKey.INCOMPLETE_EXPONENT, "{\"1e+\":7}");
        assertEquals("{\"01\": 7}", ParserFactory.createJsonParser().serialize(Map.of(ScalarKey.LEADING_ZERO, 7), config));
    }

    private static void assertSerializedEntry(final Type<Map.Entry<ScalarKey, Integer>> type, final JsonSerConfig config, final ScalarKey key,
            final String expected) throws IOException {
        final Map.Entry<ScalarKey, Integer> entry = Map.entry(key, 7);
        final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();
        try {
            type.serializeTo(writer, entry, config);
            assertEquals(expected, writer.toString());
            assertEquals(entry, type.valueOf(writer.toString()));
        } finally {
            Objectory.recycle(writer);
        }
    }

    public enum ScalarKey {
        @JsonXmlField(name = "1.25e-3")
        SCIENTIFIC, @JsonXmlField(name = "false")
        BOOLEAN, @JsonXmlField(name = "01")
        LEADING_ZERO, @JsonXmlField(name = "1e+")
        INCOMPLETE_EXPONENT
    }
}
