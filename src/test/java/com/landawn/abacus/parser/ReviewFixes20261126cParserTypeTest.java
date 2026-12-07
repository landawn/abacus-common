package com.landawn.abacus.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.time.Instant;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.DateTimeFormat;
import com.landawn.abacus.util.MapEntity;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Objectory;

// Review fixes 2026-11-26 (c):
// - With circularReferenceSupported, a circular map value / bean property is written by both XML parsers as the null
//   element of a null value / property, so it reads back as null (it was an empty element that read back as "").
// - AbstractType.toString no longer overflows the stack for a self-referencing Object[] value.
// - AbstractDateType/AbstractCalendarType.serializeTo format a quoted value before writing the opening quotation, so a
//   value the format cannot represent leaves the writer untouched (a stray quote was left behind).
public class ReviewFixes20261126cParserTypeTest extends TestBase {

    public static class SelfBean {
        private String name;
        private Object any;

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }

        public Object getAny() {
            return any;
        }

        public void setAny(final Object any) {
            this.any = any;
        }
    }

    public static class TwoRefBean {
        private Object first;
        private Object second;

        public Object getFirst() {
            return first;
        }

        public void setFirst(final Object first) {
            this.first = first;
        }

        public Object getSecond() {
            return second;
        }

        public void setSecond(final Object second) {
            this.second = second;
        }
    }

    private static XmlParser[] parsers() {
        return new XmlParser[] { new XmlParserImpl(XmlParserType.StAX), new XmlParserImpl(XmlParserType.DOM), new AbacusXmlParserImpl(XmlParserType.StAX),
                new AbacusXmlParserImpl(XmlParserType.SAX) };
    }

    private static String label(final XmlParser parser, final boolean pretty) {
        return parser.getClass().getSimpleName() + (pretty ? " pretty" : "");
    }

    private static XmlSerConfig circularConfig(final boolean pretty) {
        return XmlSerConfig.create().setCircularReferenceSupported(true).setPrettyFormat(pretty);
    }

    // ---- #10 circular map value / bean property ----

    @Test
    public void testCircularMapValueReadsBackAsNull() {
        for (final boolean pretty : new boolean[] { false, true }) {
            for (final XmlParser parser : parsers()) {
                final Map<String, Object> m = new LinkedHashMap<>();
                m.put("a", 1);
                m.put("self", m);

                final String xml = parser.serialize(m, circularConfig(pretty));
                final Map<?, ?> back = parser.deserialize(xml, Map.class);

                assertEquals("1", String.valueOf(back.get("a")), label(parser, pretty) + ": " + xml);
                assertTrue(back.containsKey("self"), label(parser, pretty) + ": " + xml);
                assertNull(back.get("self"), label(parser, pretty) + ": " + xml);
                assertTrue(xml.contains("isNull=\"true\""), label(parser, pretty) + ": " + xml);
            }
        }
    }

    @Test
    public void testCircularBeanPropertyReadsBackAsNull() {
        for (final boolean pretty : new boolean[] { false, true }) {
            for (final Exclusion exclusion : new Exclusion[] { Exclusion.NULL, Exclusion.NONE }) {
                for (final XmlParser parser : parsers()) {
                    final SelfBean bean = new SelfBean();
                    bean.setName("b");
                    bean.setAny(bean);

                    final String xml = parser.serialize(bean, circularConfig(pretty).setExclusion(exclusion));
                    final SelfBean back = parser.deserialize(xml, SelfBean.class);
                    final String msg = label(parser, pretty) + " " + exclusion + ": " + xml;

                    assertEquals("b", back.getName(), msg);
                    assertNull(back.getAny(), msg);
                    // Written as the null property element (like JSON's "any": null), even under Exclusion.NULL.
                    assertTrue(xml.contains("<any isNull=\"true\" />"), msg);
                }
            }
        }
    }

    @Test
    public void testCircularMapEntityValueWrittenAsNull() {
        final MapEntity entity = new MapEntity("ent");
        entity.set("a", "1");
        entity.set("self", entity);

        final String xml = new XmlParserImpl(XmlParserType.StAX).serialize(entity, circularConfig(false));

        assertTrue(xml.contains("<self isNull=\"true\" />"), xml);
        assertFalse(xml.contains("<self></self>"), xml);
    }

    @Test
    public void testSharedNonCircularValuesStillWrittenTwice() {
        for (final boolean pretty : new boolean[] { false, true }) {
            for (final XmlParser parser : parsers()) {
                final Map<String, Object> shared = new LinkedHashMap<>();
                shared.put("x", 2);

                final Map<String, Object> dag = new LinkedHashMap<>();
                dag.put("p", shared);
                dag.put("q", shared);

                final String xml = parser.serialize(dag, circularConfig(pretty));
                final Map<?, ?> back = parser.deserialize(xml, Map.class);
                final String msg = label(parser, pretty) + ": " + xml;

                assertFalse(xml.contains("isNull"), msg);
                assertEquals("2", String.valueOf(((Map<?, ?>) back.get("p")).get("x")), msg);
                assertEquals("2", String.valueOf(((Map<?, ?>) back.get("q")).get("x")), msg);

                final TwoRefBean bean = new TwoRefBean();
                bean.setFirst(shared);
                bean.setSecond(shared);

                final String beanXml = parser.serialize(bean, circularConfig(pretty));
                final TwoRefBean beanBack = parser.deserialize(beanXml, TwoRefBean.class);
                final String beanMsg = label(parser, pretty) + ": " + beanXml;

                assertFalse(beanXml.contains("isNull"), beanMsg);
                assertEquals("2", String.valueOf(((Map<?, ?>) beanBack.getFirst()).get("x")), beanMsg);
                assertEquals("2", String.valueOf(((Map<?, ?>) beanBack.getSecond()).get("x")), beanMsg);
            }
        }
    }

    // ---- #11 AbstractType.toString(Object[]) cycle safety ----

    @Test
    public void testToStringOfSelfReferencingObjectArray() {
        final Object[] a = new Object[2];
        a[0] = "x";
        a[1] = a;

        // AbstractType.toString is inherited by the handlers that do not render arrays themselves, e.g. the Object
        // handler (ObjectArrayType has its own toString, documented as not cycle-safe).
        final Type<Object> objectType = Type.of(Object.class);

        assertEquals("[x, [...]]", objectType.toString(a));

        // indirect cycle through another array
        final Object[] outer = new Object[1];
        final Object[] inner = new Object[] { "i", outer };
        outer[0] = inner;

        assertEquals("[[i, [...]]]", objectType.toString(outer));
    }

    @Test
    public void testToStringOfNonCyclicArraysUnchanged() {
        final Object[] shared = { "s" };
        final Object[][] values = { {}, { null }, { "a", null, 1, 2.5, 'c', true }, { new int[] { 1, 2 }, new String[] { "x", null }, new Object[0] },
                { new Object[] { "a", new Object[] { "b", new long[] { 3L } } }, Arrays.asList(new int[] { 4 }, "l") },
                { shared, shared, new Object[] { shared } }, { new Date(0L), Instant.EPOCH, new StringBuilder("sb") } };

        final Type<Object> objectType = Type.of(Object.class);

        for (final Object[] value : values) {
            assertEquals(N.toString(value), objectType.toString(value));
        }

        final List<Object> list = Arrays.asList("a", new Object[] { "b" });
        assertEquals(N.toString(list), objectType.toString(list));
        assertEquals("null", objectType.toString(null));
    }

    // ---- #12 date/calendar serializeTo leaves no stray quote ----

    private static final long YEAR_12000_MILLIS = Instant.parse("+12000-01-01T00:00:00Z").toEpochMilli();
    private static final long SAMPLE_MILLIS = 1736937045123L; // 2025-01-15T10:30:45.123Z

    @Test
    public void testDateSerializeToFailureLeavesWriterEmpty() {
        final Type<Date> type = Type.of(Date.class);

        for (final DateTimeFormat format : new DateTimeFormat[] { DateTimeFormat.ISO_8601_TIMESTAMP, DateTimeFormat.ISO_8601_DATE_TIME, null }) {
            final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();

            try {
                final JsonSerConfig config = JsonSerConfig.create().setDateTimeFormat(format);
                assertThrows(IllegalArgumentException.class, () -> type.serializeTo(writer, new Date(YEAR_12000_MILLIS), config));
                assertEquals("", writer.toString(), String.valueOf(format));
            } finally {
                Objectory.recycle(writer);
            }
        }
    }

    @Test
    public void testCalendarSerializeToFailureLeavesWriterEmpty() {
        final Type<Calendar> type = Type.of(Calendar.class);
        final Calendar calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        calendar.setTimeInMillis(YEAR_12000_MILLIS);

        for (final DateTimeFormat format : new DateTimeFormat[] { DateTimeFormat.ISO_8601_TIMESTAMP, DateTimeFormat.ISO_8601_DATE_TIME, null }) {
            final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();

            try {
                final JsonSerConfig config = JsonSerConfig.create().setDateTimeFormat(format);
                assertThrows(IllegalArgumentException.class, () -> type.serializeTo(writer, calendar, config));
                assertEquals("", writer.toString(), String.valueOf(format));
            } finally {
                Objectory.recycle(writer);
            }
        }
    }

    private static <T> String serialize(final Type<T> type, final T value, final JsonSerConfig config) throws IOException {
        final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();

        try {
            type.serializeTo(writer, value, config);
            return writer.toString();
        } finally {
            Objectory.recycle(writer);
        }
    }

    @Test
    public void testDateAndCalendarSerializeToNormalValuesUnchanged() throws IOException {
        final Type<Date> dateType = Type.of(Date.class);
        final Date date = new Date(SAMPLE_MILLIS);

        assertEquals("\"2025-01-15T10:30:45.123Z\"", serialize(dateType, date, JsonSerConfig.create().setDateTimeFormat(DateTimeFormat.ISO_8601_TIMESTAMP)));
        assertEquals("\"2025-01-15T10:30:45Z\"", serialize(dateType, date, JsonSerConfig.create().setDateTimeFormat(DateTimeFormat.ISO_8601_DATE_TIME)));
        assertEquals("\"2025-01-15T10:30:45Z\"", serialize(dateType, date, JsonSerConfig.create().setDateTimeFormat(null)));
        assertEquals("'2025-01-15T10:30:45Z'",
                serialize(dateType, date, JsonSerConfig.create().setDateTimeFormat(DateTimeFormat.ISO_8601_DATE_TIME).setStringQuotation('\'')));
        assertEquals(String.valueOf(SAMPLE_MILLIS), serialize(dateType, date, JsonSerConfig.create().setDateTimeFormat(DateTimeFormat.LONG)));
        assertEquals("2025-01-15T10:30:45.123Z",
                serialize(dateType, date, JsonSerConfig.create().setDateTimeFormat(DateTimeFormat.ISO_8601_TIMESTAMP).setStringQuotation((char) 0)));
        assertEquals("2025-01-15T10:30:45Z", serialize(dateType, date, null));
        assertEquals("null", serialize(dateType, null, JsonSerConfig.create()));

        final Type<java.sql.Timestamp> timestampType = Type.of(java.sql.Timestamp.class);
        assertEquals("\"2025-01-15T10:30:45.123Z\"",
                serialize(timestampType, new java.sql.Timestamp(SAMPLE_MILLIS), JsonSerConfig.create().setDateTimeFormat(null)));

        final Type<Calendar> calendarType = Type.of(Calendar.class);
        final Calendar calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        calendar.setTimeInMillis(SAMPLE_MILLIS);

        assertEquals("\"2025-01-15T10:30:45.123Z\"",
                serialize(calendarType, calendar, JsonSerConfig.create().setDateTimeFormat(DateTimeFormat.ISO_8601_TIMESTAMP)));
        assertEquals("\"2025-01-15T10:30:45Z\"",
                serialize(calendarType, calendar, JsonSerConfig.create().setDateTimeFormat(DateTimeFormat.ISO_8601_DATE_TIME)));
        assertEquals(calendarType.stringOf(calendar), serialize(calendarType, calendar, null));
        assertEquals("\"" + calendarType.stringOf(calendar) + "\"", serialize(calendarType, calendar, JsonSerConfig.create().setDateTimeFormat(null)));
        assertEquals(String.valueOf(SAMPLE_MILLIS), serialize(calendarType, calendar, JsonSerConfig.create().setDateTimeFormat(DateTimeFormat.LONG)));
    }
}
