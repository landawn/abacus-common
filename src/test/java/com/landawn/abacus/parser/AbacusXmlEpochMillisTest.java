package com.landawn.abacus.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import javax.xml.datatype.DatatypeFactory;
import javax.xml.datatype.XMLGregorianCalendar;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.annotation.JsonXmlField;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.util.DateTimeFormat;
import com.landawn.abacus.util.Dates;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.Pair;

@Tag("unit")
class AbacusXmlEpochMillisTest {
    public static class Times {
        @JsonXmlField(type = "MillisDate")
        public java.sql.Date date;
        @JsonXmlField(type = "MillisTime")
        public java.sql.Time time;
        @JsonXmlField(type = "MillisTimestamp")
        public Timestamp timestamp;
        @JsonXmlField(type = "MillisCalendar")
        public Calendar calendar;
        public Instant instant;
        public XMLGregorianCalendar xmlCalendar;
    }

    @Test
    void holdersRetainNestedTypeFormattingAndCycleChecks() {
        final WrappedTimes data = new WrappedTimes();
        data.instant = Holder.of(Instant.ofEpochMilli(-1));
        data.optional = Holder.of(Optional.of(Instant.EPOCH));
        data.outer = Optional.of(Holder.of(Instant.ofEpochMilli(99)));
        data.pair = Holder.of(Pair.of("X, Y", "A<B"));
        final Holder<Object> cycle = new Holder<>();
        cycle.setValue(Optional.of(cycle));
        for (final XmlParser parser : readers()) {
            final WrappedTimes copy = parser.deserialize(parser.serialize(data), WrappedTimes.class);
            assertEquals(data.instant, copy.instant);
            assertEquals(data.optional, copy.optional);
            assertEquals(data.outer, copy.outer);
            assertEquals(data.pair, copy.pair);
            assertThrows(ParsingException.class, () -> parser.serialize(Map.of("cycle", cycle)));
        }
    }

    public static class WrappedTimes {
        public Holder<Instant> instant;
        public Holder<Optional<Instant>> optional;
        public Optional<Holder<Instant>> outer;
        public Holder<Pair<String, String>> pair;
    }

    public static class ObjectTime {
        public Object value;
    }

    @Test
    void runtimeTemporalValuesInUntypedPropertiesUseElementFormatting() {
        final ObjectTime data = new ObjectTime();
        final XmlDeserConfig input = XmlDeserConfig.create().setValueType("value", Instant.class);
        for (final XmlParser parser : readers()) {
            for (final long millis : new long[] { -1, 0, 1234 }) {
                data.value = Instant.ofEpochMilli(millis);
                final String xml = parser.serialize(data, XmlSerConfig.create().setPrettyFormat(true));
                assertEquals(data.value, parser.deserialize(xml, input, ObjectTime.class).value, xml);
            }
        }
    }

    private static List<XmlParser> readers() {
        return List.of(new XmlParserImpl(XmlParserType.DOM), new XmlParserImpl(XmlParserType.StAX), new AbacusXmlParserImpl(XmlParserType.DOM),
                new AbacusXmlParserImpl(XmlParserType.StAX), new AbacusXmlParserImpl(XmlParserType.SAX));
    }

    @Test
    void bothXmlDialectsRoundTripMapValuesAndTypedProperties() {
        final Times data = new Times();
        data.date = new java.sql.Date(-1);
        data.time = new java.sql.Time(2);
        data.timestamp = new Timestamp(1234);
        data.calendar = Dates.createCalendar(0L);
        data.instant = Instant.EPOCH;
        data.xmlCalendar = Dates.createXMLGregorianCalendar(1234L);
        final Map<String, Instant> map = Map.of("time", Instant.ofEpochMilli(-12));
        final Type<Map<String, Instant>> target = Type.ofMap(String.class, Instant.class);
        for (final XmlParser parser : readers()) {
            assertEquals(map, parser.deserialize(parser.serialize(map), target));
            final Times copy = parser.deserialize(parser.serialize(data), Times.class);
            assertEquals(data.date, copy.date);
            assertEquals(data.time, copy.time);
            assertEquals(data.timestamp, copy.timestamp);
            assertEquals(data.calendar.getTimeInMillis(), copy.calendar.getTimeInMillis());
            assertEquals(data.instant, copy.instant);
            assertEquals(data.xmlCalendar, copy.xmlCalendar);
        }
    }

    @Test
    void longFormatDistinguishesEpochMillisFromYearTextAcrossReaders() {
        final List<Instant> times = List.of(-1000L, -999L, -1L, 0L, 1L, 1234L, 9999L, 10000L).stream().map(Instant::ofEpochMilli).toList();
        final Type<List<Instant>> target = Type.of("List<Instant>");
        for (final XmlParserType backend : XmlParserType.values()) {
            final XmlParser parser = new AbacusXmlParserImpl(backend);
            final String xml = parser.serialize(new ArrayList<>(times));
            assertEquals("<list><e>-1000</e><e>-0999</e><e>-0001</e><e>00000</e><e>00001</e><e>01234</e><e>09999</e><e>10000</e></list>", xml);
            assertEquals(times, parser.deserialize(xml, target));
        }
    }

    @Test
    void xmlGregorianCalendarUsesTheSameEpochPaddingAsCalendar() {
        final List<XMLGregorianCalendar> times = List.of(-1000L, -999L, -1L, 0L, 1L, 1234L, 9999L, 10000L)
                .stream()
                .map(Dates::createXMLGregorianCalendar)
                .toList();
        final Type<List<XMLGregorianCalendar>> target = Type.ofList(XMLGregorianCalendar.class);
        for (final XmlParserType backend : XmlParserType.values()) {
            final XmlParser parser = new AbacusXmlParserImpl(backend);
            final String xml = parser.serialize(times);
            assertEquals("<list><e>-1000</e><e>-0999</e><e>-0001</e><e>00000</e><e>00001</e><e>01234</e><e>09999</e><e>10000</e></list>", xml);
            assertEquals(times, parser.deserialize(xml, target));
        }
    }

    @Test
    void defaultMapKeysDoNotMergeNanosOffsetsOrZoneIds() {
        for (final XmlParserType backend : XmlParserType.values()) {
            final XmlParser parser = new AbacusXmlParserImpl(backend);
            for (final boolean typed : List.of(false, true)) {
                final XmlSerConfig config = XmlSerConfig.create().setWriteTypeInfo(typed);
                for (final long second : List.of(-1L, 0L, 1_700_000_000L)) {
                    final Instant start = Instant.ofEpochSecond(second, 999_999_949);
                    final Instant next = start.plusNanos(1);
                    assertKeyRoundTrip(parser, config, start, next, Type.ofMap(Instant.class, String.class));
                    assertKeyRoundTrip(parser, config, Timestamp.from(start), Timestamp.from(next), Type.ofMap(Timestamp.class, String.class));
                    assertKeyRoundTrip(parser, config, Holder.of(Timestamp.from(start)), Holder.of(Timestamp.from(next)),
                            Type.of("Map<Holder<Timestamp>,String>"));
                    assertKeyRoundTrip(parser, config, Optional.of(start), Optional.of(next), Type.of("Map<JdkOptional<Instant>,String>"));
                    assertKeyRoundTrip(parser, config, start.atOffset(ZoneOffset.UTC), start.atOffset(ZoneOffset.ofHours(2)),
                            Type.ofMap(OffsetDateTime.class, String.class));
                    assertKeyRoundTrip(parser, config, start.atZone(ZoneId.of("UTC")), start.atZone(ZoneId.of("Etc/UTC")),
                            Type.ofMap(ZonedDateTime.class, String.class));
                }
            }
        }
    }

    private static <T> void assertKeyRoundTrip(final XmlParser parser, final XmlSerConfig config, final T first, final T second,
            final Type<Map<T, String>> target) {
        final Map<T, String> input = new LinkedHashMap<>();
        input.put(first, "a");
        input.put(second, "b");
        final String xml = parser.serialize(input, config);
        assertEquals(input, parser.deserialize(xml, target), xml);
    }

    @Test
    void exactXmlCalendarKeyKeepsItsFractionAndNumericZone() {
        final XMLGregorianCalendar first = Dates.parseToXMLGregorianCalendar("2000-02-29T12:00:00.003004+01:30");
        final XMLGregorianCalendar next = Dates.parseToXMLGregorianCalendar("2000-02-29T12:00:00.003005+01:30");
        for (final XmlParserType backend : XmlParserType.values()) {
            final XmlParser parser = new AbacusXmlParserImpl(backend);
            for (final boolean typed : List.of(false, true)) {
                assertKeyRoundTrip(parser, XmlSerConfig.create().setWriteTypeInfo(typed), first, next, Type.ofMap(XMLGregorianCalendar.class, String.class));
            }
            assertEquals("<map><entry><key>2000-02-29T12:00:00.003004+01:30</key><value>951820200003</value></entry></map>",
                    parser.serialize(Map.of(first, first)));
        }
    }

    @Test
    void xmlCalendarKeyPaddingUsesTheExistingNanosecondGrammarWithoutChangingTheKey() {
        final DatatypeFactory factory = DatatypeFactory.newDefaultInstance();
        final String text = "2000-02-29T12:00:00.0030040000000+01:30";
        final XMLGregorianCalendar first = factory.newXMLGregorianCalendar(text);
        final XMLGregorianCalendar next = factory.newXMLGregorianCalendar("2000-02-29T12:00:00.0030050000000+01:30");
        final XMLGregorianCalendar aligned = factory.newXMLGregorianCalendar("2000-02-29T12:00:00.0030000000000+01:30");
        for (final XmlParserType backend : XmlParserType.values()) {
            final XmlParser parser = new AbacusXmlParserImpl(backend);
            for (final boolean typed : List.of(false, true)) {
                assertKeyRoundTrip(parser, XmlSerConfig.create().setWriteTypeInfo(typed), first, next, Type.ofMap(XMLGregorianCalendar.class, String.class));
            }
            assertEquals("<map><entry><key>2000-02-29T12:00:00.003004+01:30</key><value>951820200003</value></entry></map>",
                    parser.serialize(Map.of(first, first)));
            assertEquals("<map><entry><key>951820200003</key><value>v</value></entry></map>", parser.serialize(Map.of(aligned, "v")));
            assertEquals(text, first.toXMLFormat());
        }
    }

    @Test
    void finerXmlCalendarKeysPreserveAllDigitsIncludingInWrappedSlots() {
        final DatatypeFactory factory = DatatypeFactory.newDefaultInstance();
        final String text = "1969-12-31T23:59:59.999999999001Z";
        final XMLGregorianCalendar first = factory.newXMLGregorianCalendar(text);
        final XMLGregorianCalendar next = factory.newXMLGregorianCalendar("1969-12-31T23:59:59.999999999002Z");
        final Type<Map<XMLGregorianCalendar, String>> target = Type.ofMap(XMLGregorianCalendar.class, String.class);
        for (final XmlParserType backend : XmlParserType.values()) {
            final XmlParser parser = new AbacusXmlParserImpl(backend);
            for (final boolean typed : List.of(false, true)) {
                final XmlSerConfig config = XmlSerConfig.create().setWriteTypeInfo(typed);
                assertKeyRoundTrip(parser, config, first, next, target);
                assertKeyRoundTrip(parser, config, Holder.of(Optional.of(first)), Holder.of(Optional.of(next)),
                        Type.of("Map<Holder<JdkOptional<XMLGregorianCalendar>>, String>"));
                final Object key = typed ? first : text;
                assertEquals(Map.of(key, "v"), parser.deserialize(parser.serialize(Map.of(first, "v"), config), Map.class));
            }
            final String xml = "<map><entry><key>1969-12-31T23:59:59.999999999<![CDATA[001Z]]></key><value>v</value></entry></map>";
            assertEquals(Map.of(first, "v"), parser.deserialize(xml, target));
            assertEquals("<map><entry><key>" + text + "</key><value>-0001</value></entry></map>", parser.serialize(Map.of(first, first)));
            assertEquals("<map><entry><key>1969-12-31T23:59:59.999Z</key><value>v</value></entry></map>",
                    parser.serialize(Map.of(first, "v"), XmlSerConfig.create().setDateTimeFormat(DateTimeFormat.ISO_8601_TIMESTAMP)));
        }
    }

    public static final class CalendarMap {
        @JsonXmlField(type = "Holder<Map<XMLGregorianCalendar, BooleanChar>>")
        public Holder<Map<XMLGregorianCalendar, Boolean>> labels;
        public Map.Entry<XMLGregorianCalendar, String> entry;
    }

    @Test
    void embeddedJsonReadsFineCalendarKeysInMapsAndEntries() {
        final DatatypeFactory factory = DatatypeFactory.newDefaultInstance();
        final XMLGregorianCalendar first = factory.newXMLGregorianCalendar("2000-02-29T12:00:00.1234567891+01:30");
        final XMLGregorianCalendar second = factory.newXMLGregorianCalendar("2000-02-29T12:00:00.1234567892+01:30");
        final CalendarMap source = new CalendarMap();
        source.labels = Holder.of(Map.of(first, true, second, false));
        source.entry = Map.entry(first, "a");

        // Both dialects use compact JSON for these properties. A normal XML element name cannot start with a date.
        for (final XmlParserType backend : XmlParserType.values()) {
            for (final boolean abacus : List.of(true, false)) {
                if (!abacus && backend == XmlParserType.SAX) {
                    continue;
                }
                final XmlParser parser = abacus ? new AbacusXmlParserImpl(backend) : new XmlParserImpl(backend);
                final String xml = parser.serialize(source);
                assertTrue(xml.contains(first.toXMLFormat()));
                final CalendarMap copy = parser.deserialize(xml, CalendarMap.class);
                assertEquals(source.labels, copy.labels);
                assertEquals(source.entry, copy.entry);
            }
        }
    }

    @Test
    void finerFractionsApplyOnlyToCompleteCalendarKeys() {
        final Type<Map<XMLGregorianCalendar, String>> keys = Type.ofMap(XMLGregorianCalendar.class, String.class);
        final Type<Map<String, XMLGregorianCalendar>> values = Type.ofMap(String.class, XMLGregorianCalendar.class);
        for (final XmlParserType backend : XmlParserType.values()) {
            final XmlParser parser = new AbacusXmlParserImpl(backend);
            final String valueXml = "<map><entry><key>k</key><value>2000-02-29T12:00:00.1234567891Z</value></entry></map>";
            assertThrows(IllegalArgumentException.class, () -> parser.deserialize(valueXml, values));
            for (final String text : List.of("2000-02-29T12:00:00.1234567891", "2000-02-29T12:00:00.123456789e0Z", "1999-02-29T12:00:00.1234567891Z",
                    "2000-02-29T12:00:00.1234567891+15:00")) {
                final String keyXml = "<map><entry><key>" + text + "</key><value>v</value></entry></map>";
                assertThrows(IllegalArgumentException.class, () -> parser.deserialize(keyXml, keys), text);
            }
        }
    }

    @Test
    void keyPrecisionDoesNotChangeValuesOrExplicitFormats() {
        final XmlParser parser = ParserFactory.createAbacusXmlParser();
        final Timestamp stamp = Timestamp.from(Instant.ofEpochSecond(-1, 999_999_949));
        final Map<Timestamp, Timestamp> data = Map.of(stamp, stamp);
        final String xml = parser.serialize(data);
        assertEquals("<map><entry><key>1969-12-31T23:59:59.999999949+00:00</key><value>-0001</value></entry></map>", xml);
        assertEquals(Map.of("1969-12-31T23:59:59.999999949+00:00", "-0001"), parser.deserialize(xml, Map.class));
        assertEquals("<map><entry><key>1969-12-31T23:59:59.999Z</key><value>1969-12-31T23:59:59.999Z</value></entry></map>",
                parser.serialize(data, XmlSerConfig.create().setDateTimeFormat(DateTimeFormat.ISO_8601_TIMESTAMP)));
        assertEquals("<map><entry><key>-0001</key><value>v</value></entry></map>", parser.serialize(Map.of(new Timestamp(-1), "v")));
        assertEquals("<map><entry><key>00000</key><value>v</value></entry></map>", parser.serialize(Map.of(Instant.EPOCH, "v")));
        final Timestamp outOfRange = Timestamp.from(Instant.parse("+10000-01-01T00:00:00.000000001Z"));
        assertThrows(IllegalArgumentException.class, () -> parser.serialize(Map.of(outOfRange, "v")));
    }

    @Test
    void oldKeysStayReadableAndMetadataDistinguishesEqualEpochText() {
        final String legacy = "<map><entry><key>-0001</key><value>v</value></entry></map>";
        final Instant instant = Instant.ofEpochMilli(-1);
        final Map<Object, String> input = new LinkedHashMap<>();
        // Date.equals(Timestamp) and Timestamp.equals(Date) are asymmetric. Keep insertion order.
        input.put(new Date(-1), "date");
        input.put(new Timestamp(-1), "stamp");
        input.put(instant, "instant");
        input.put(instant.atOffset(ZoneOffset.UTC), "offset");
        input.put(instant.atZone(ZoneId.of("UTC")), "zone");
        for (final XmlParserType backend : XmlParserType.values()) {
            final XmlParser parser = new AbacusXmlParserImpl(backend);
            assertEquals(Map.of("-0001", "v"), parser.deserialize(legacy, Map.class));
            for (final Class<?> type : List.of(Timestamp.class, Instant.class, OffsetDateTime.class, ZonedDateTime.class)) {
                assertEquals(Map.of(Type.of(type).valueOf("-0001"), "v"), parser.deserialize(legacy, Type.ofMap(type, String.class)));
            }

            final String xml = parser.serialize(input, XmlSerConfig.create().setWriteTypeInfo(true));
            assertEquals(input, parser.deserialize(xml, Map.class), xml);
        }
    }

    @Test
    void timestampKeysAndWrappedValuesRoundTrip() {
        final Map<Timestamp, Optional<Date>> data = Map.of(new Timestamp(12), Optional.of(new Date(-23)));
        final Type<Map<Timestamp, Optional<Date>>> target = Type.of("Map<Timestamp, JdkOptional<JUDate>>");
        for (final XmlParserType backend : XmlParserType.values()) {
            final XmlParser parser = new AbacusXmlParserImpl(backend);
            assertEquals(data, parser.deserialize(parser.serialize(data), target));
        }
    }

    @Test
    void onlyLongFormattedTemporalElementsReceivePadding() {
        final XmlParser parser = ParserFactory.createAbacusXmlParser();
        final ZonedDateTime zoned = Instant.EPOCH.atZone(ZoneId.systemDefault());
        final OffsetDateTime offset = zoned.toOffsetDateTime();
        assertEquals("<list><e>00000</e><e>00000</e><e>0</e><e>5</e><e>2</e></list>", parser.serialize(List.of(zoned, offset, 0L, "5", '2')));
        final String iso = parser.serialize(List.of(Instant.EPOCH), XmlSerConfig.create().setDateTimeFormat(DateTimeFormat.ISO_8601_TIMESTAMP));
        assertTrue(iso.contains("1970-01-01T00:00:00"));
        assertEquals("[0]", ParserFactory.createJsonParser().serialize(List.of(Instant.EPOCH)));
    }
}
