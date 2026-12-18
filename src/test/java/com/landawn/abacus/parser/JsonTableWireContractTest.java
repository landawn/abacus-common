package com.landawn.abacus.parser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.StringReader;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;

import javax.xml.datatype.DatatypeFactory;
import javax.xml.datatype.XMLGregorianCalendar;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.util.Dataset;
import com.landawn.abacus.util.DateTimeFormat;
import com.landawn.abacus.util.MapEntity;
import com.landawn.abacus.util.Seid;
import com.landawn.abacus.util.Sheet;

/** Exercise the table wire formats at the parser boundary, including nested values and malformed metadata. */
class JsonTableWireContractTest extends TestBase {
    private final JsonParser parser = ParserFactory.createJsonParser();

    static java.util.stream.Stream<Arguments> formats() {
        return java.util.stream.IntStream.range(0, 16).mapToObj(bits -> Arguments.of((bits & 1) != 0, (bits & 2) != 0, (bits & 4) != 0, (bits & 8) != 0));
    }

    @ParameterizedTest(name = "pretty={0}, quoted={1}, types={2}, nested={3}")
    @MethodSource("formats")
    void datasetRoundTripPreservesColumnsPropertiesAndFrozenState(boolean pretty, boolean quoted, boolean types, boolean nested) {
        Dataset expected = Dataset.rows(List.of("id", "name"), new Object[][] { { 1, "alpha" }, { 2, "beta" } });
        expected.setProperties(Map.of("owner", "team", "revision", 3));
        expected.freeze();
        JsonSerConfig config = config(pretty, quoted, types);
        String json = parser.serialize(nested ? Map.of("table", expected) : expected, config);
        Dataset actual = nested ? parser.deserialize(new StringReader(json), Type.<Map<String, Dataset>> of("Map<String, Dataset>")).get("table")
                : parser.deserialize(new StringReader(json), Dataset.class);
        assertEquals(expected, actual);
        assertEquals(expected.getProperties(), actual.getProperties());
        assertTrue(actual.isFrozen());
        assertThrows(IllegalStateException.class, () -> actual.set(0, 0, 99));
    }

    @ParameterizedTest(name = "pretty={0}, quoted={1}, types={2}, nested={3}")
    @MethodSource("formats")
    void sheetRoundTripPreservesKeysCellsAndFrozenState(boolean pretty, boolean quoted, boolean types, boolean nested) {
        Sheet<String, String, Integer> expected = Sheet.rows(List.of("r1", "r2"), List.of("a", "b"), new Integer[][] { { 1, 2 }, { 3, 4 } });
        expected.freeze();
        JsonSerConfig config = config(pretty, quoted, types).setWriteRowColumnKeyType(types);
        String json = parser.serialize(nested ? Map.of("table", expected) : expected, config);
        Sheet<String, String, Integer> actual = nested
                ? parser.deserialize(new StringReader(json),
                        Type.<Map<String, Sheet<String, String, Integer>>> of("Map<String, Sheet<String, String, Integer>>")).get("table")
                : parser.deserialize(new StringReader(json), Type.of("Sheet<String, String, Integer>"));
        assertEquals(expected, actual);
        assertTrue(actual.isFrozen());
        assertEquals(4, actual.get("r2", "b"));
    }

    @ParameterizedTest(name = "pretty={0}, quoted={1}, types={2}, nested={3}")
    @MethodSource("formats")
    void entityRoundTripPreservesNamedProperties(boolean pretty, boolean quoted, boolean types, boolean nested) {
        MapEntity entity = new MapEntity("Record").set("id", 7).set("name", "alpha");
        Seid id = Seid.of("Record").set("id", 7).set("region", "west");
        JsonSerConfig config = config(pretty, quoted, types);
        String entityJson = parser.serialize(nested ? Map.of("entity", entity) : entity, config);
        MapEntity actualEntity = nested
                ? parser.deserialize(new StringReader(entityJson), Type.<Map<String, MapEntity>> of("Map<String, MapEntity>")).get("entity")
                : parser.deserialize(new StringReader(entityJson), MapEntity.class);
        assertEquals(entity, actualEntity);
        String idJson = parser.serialize(nested ? Map.of("id", id) : id, config);
        Seid actualId = nested
                ? parser.deserialize(new StringReader(idJson), Type.<Map<String, Seid>> of("Map<String, com.landawn.abacus.util.Seid>")).get("id")
                : parser.deserialize(new StringReader(idJson), Seid.class);
        assertEquals(id, actualId);
    }

    @Test
    void sheetFallsBackToLosslessKeyTextOnlyWhenFormattingWouldMergeKeys() {
        final List<Instant> rows = List.of(Instant.EPOCH, Instant.ofEpochSecond(0, 42));
        final List<BigDecimal> columns = List.of(new BigDecimal("1E+2"), new BigDecimal("100"));
        final Sheet<Instant, BigDecimal, Integer> source = Sheet.rows(rows, columns, List.of(List.of(1, 2), List.of(3, 4)));
        final JsonSerConfig config = JsonSerConfig.create().setWriteRowColumnKeyType(true).setWriteBigDecimalAsPlain(true);
        final String json = parser.serialize(source, config);
        assertEquals(source, parser.deserialize(json, Sheet.class));
        assertEquals(source, parser.deserialize(new StringReader(json), Sheet.class));

        final Sheet<BigDecimal, Instant, Integer> transposed = Sheet.rows(columns, rows, List.of(List.of(1, 3), List.of(2, 4)));
        final String transposedJson = parser.serialize(transposed, config);
        assertEquals(transposed, parser.deserialize(transposedJson, Sheet.class));
        assertEquals(transposed, parser.deserialize(new StringReader(transposedJson), Sheet.class));
        assertEquals(DateTimeFormat.LONG, config.getDateTimeFormat());
        assertTrue(config.isWriteBigDecimalAsPlain());
    }

    @Test
    void sheetKeyFormattingDoesNotChangeCellFormattingOrTheOtherAxis() {
        final Sheet<Instant, Instant, Instant> source = Sheet.rows(List.of(Instant.EPOCH), List.of(Instant.EPOCH, Instant.ofEpochSecond(0, 42)),
                List.of(List.of(Instant.ofEpochMilli(11), Instant.ofEpochMilli(22))));
        final String json = parser.serialize(source);
        assertEquals("{\"rowKeySet\": [0], \"columnKeySet\": [\"1970-01-01T00:00:00Z\", \"1970-01-01T00:00:00.000000042Z\"], "
                + "\"columns\": {\"1970-01-01T00:00:00Z\": [11], \"1970-01-01T00:00:00.000000042Z\": [22]}}", json);
        assertEquals(source, parser.deserialize(json, Type.of("Sheet<Instant, Instant, Instant>")));
    }

    @Test
    void sheetCalendarKeyCollisionsReadExactLabelsAndLeaveCellsAtConfiguredPrecision() {
        final DatatypeFactory factory = DatatypeFactory.newDefaultInstance();
        final String text = "1969-12-31T23:59:59.999999999001Z";
        final XMLGregorianCalendar first = factory.newXMLGregorianCalendar(text);
        final XMLGregorianCalendar next = factory.newXMLGregorianCalendar("1969-12-31T23:59:59.999999999002Z");
        final List<XMLGregorianCalendar> keys = List.of(first, next);
        final Sheet<XMLGregorianCalendar, XMLGregorianCalendar, Integer> sheet = Sheet.rows(keys, keys, List.of(List.of(1, 2), List.of(3, 4)));
        for (final DateTimeFormat format : DateTimeFormat.values()) {
            final JsonSerConfig config = JsonSerConfig.create().setDateTimeFormat(format).setWriteRowColumnKeyType(true);
            final String json = parser.serialize(sheet, config);
            assertTrue(json.contains(text), json);
            assertEquals(sheet, parser.deserialize(new StringReader(json), Sheet.class));
            final String untyped = parser.serialize(sheet, config.setWriteRowColumnKeyType(false));
            assertEquals(sheet, parser.deserialize(untyped, Type.of("Sheet<XMLGregorianCalendar, XMLGregorianCalendar, Integer>")));
        }

        final Sheet<XMLGregorianCalendar, XMLGregorianCalendar, XMLGregorianCalendar> single = Sheet.rows(List.of(first), List.of(first),
                List.of(List.of(first)));
        assertEquals("{\"rowKeySet\": [-1], \"columnKeySet\": [-1], \"columns\": {\"-1\": [-1]}}", parser.serialize(single));
    }

    @Test
    void sheetKeyCollisionsPreserveMillisecondsAndNanosecondsAcrossTheEpoch() {
        final List<Date> rows = List.of(new Date(-2), new Date(-1), new Date(0), new Date(42));
        final List<Timestamp> columns = List.of(Timestamp.from(Instant.ofEpochSecond(-1, 999_999_998)), Timestamp.from(Instant.ofEpochSecond(-1, 999_999_999)),
                Timestamp.from(Instant.EPOCH), Timestamp.from(Instant.EPOCH.plusNanos(42)));
        final Sheet<Date, Timestamp, Integer> sheet = Sheet.rows(rows, columns,
                List.of(List.of(1, 2, 3, 4), List.of(5, 6, 7, 8), List.of(9, 10, 11, 12), List.of(13, 14, 15, 16)));

        final DateTimeFormat[] formats = { null, DateTimeFormat.LONG, DateTimeFormat.ISO_8601_DATE_TIME, DateTimeFormat.ISO_8601_TIMESTAMP };
        for (final DateTimeFormat format : formats) {
            final JsonSerConfig config = JsonSerConfig.create().setDateTimeFormat(format).setWriteRowColumnKeyType(true);
            final String json = parser.serialize(sheet, config);
            assertEquals(sheet, parser.deserialize(json, Sheet.class), json);
            assertEquals(sheet, parser.deserialize(new StringReader(json), Sheet.class), json);
            assertEquals(format, config.getDateTimeFormat());

            final String untyped = parser.serialize(sheet, config.setWriteRowColumnKeyType(false));
            assertEquals(sheet, parser.deserialize(untyped, Type.of("Sheet<JUDate, Timestamp, Integer>")), untyped);
        }
    }

    @Test
    void sheetDateKeysRetainConfiguredFormattingWithoutCollisions() {
        final Sheet<Date, Timestamp, Integer> sheet = Sheet.rows(List.of(new Date(0), new Date(1000)),
                List.of(Timestamp.from(Instant.EPOCH), Timestamp.from(Instant.EPOCH.plusSeconds(2))), List.of(List.of(1, 2), List.of(3, 4)));
        assertEquals("{\"rowKeySet\": [0, 1000], \"columnKeySet\": [0, 2000], \"columns\": {\"0\": [1, 3], \"2000\": [2, 4]}}", parser.serialize(sheet));
    }

    @Test
    void entityAndTableNamesEscapeQuotesBackslashesAndControls() {
        final String name = "col\"\\\n";
        final MapEntity entity = new MapEntity(name).set(name, "value");
        final Seid id = Seid.of(name).set(name, "value");
        final Dataset dataset = Dataset.rows(List.of(name), new Object[][] { { 1 } });
        final Sheet<String, String, Integer> sheet = Sheet.rows(List.of("row"), List.of(name), List.of(List.of(1)));
        for (final Object source : List.of(entity, id, dataset, sheet)) {
            final String json = parser.serialize(source);
            assertTrue(json.contains("col\\\"\\\\\\n"), json);
            assertEquals(source, parser.deserialize(json, source.getClass()));
        }
    }

    private static JsonSerConfig config(boolean pretty, boolean quoted, boolean types) {
        return JsonSerConfig.create().setPrettyFormat(pretty).setIndentation("  ").setQuotePropName(quoted).setWriteColumnType(types);
    }

    static java.util.stream.Stream<Arguments> invalidDocuments() {
        java.util.stream.Stream<Arguments> datasets = java.util.stream.Stream
                .of("[1]", "[{},1]", "[{a:1", "[{a:{x:1} b:2}]", "[{a:[1] b:2}]", "{unknown:'x'}", "{unknown:1,isFrozen:false}", "{unknown:[]}", "{unknown:{}}",
                        "{columnNames:'a'}", "{columnNames:1,isFrozen:false}", "{isFrozen:[]}", "{properties:[]}", "{columnNames:['a'],columns:{a:'x'}}",
                        "{columnNames:['a'],columns:{a:1}}", "{columnNames:['a'],columns:{a:{}}}", "{columnNames:['a'],columns:{a:1,b:[2]}}",
                        "{columnNames:['a'],columns:{a:[1]},columnNames:['a']}", "{columnNames:['a','b'],columns:{a:[1],b:[2,3]}}")
                .map(json -> Arguments.of(Dataset.class, json));
        java.util.stream.Stream<Arguments> sheets = java.util.stream.Stream
                .of("{unknown:'x'}", "{unknown:1,isFrozen:false}", "{unknown:[]}", "{unknown:{}}", "{rowKeySet:'r'}", "{columnKeySet:'a'}",
                        "{rowKeySet:1,isFrozen:false}", "{isFrozen:[]}", "{rowKeySet:['r'],columnKeySet:['a'],columns:{a:'x'}}",
                        "{rowKeySet:['r'],columnKeySet:['a'],columns:{a:1}}", "{rowKeySet:['r'],columnKeySet:['a'],columns:{a:{}}}",
                        "{rowKeySet:['r'],columnKeySet:['a'],columns:{a:1,b:[2]}}",
                        "{rowKeySet:['r'],columnKeySet:['a'],columns:{a:[1]},columnTypes:['Integer']}",
                        "{rowKeySet:['r'],columnKeySet:['a'],columns:{a:[1]},columnKeySet:['a']}")
                .map(json -> Arguments.of(Sheet.class, json));
        return java.util.stream.Stream.concat(datasets, sheets);
    }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("invalidDocuments")
    void malformedTableMetadataIsRejectedForBothReaders(Class<?> target, String json) {
        assertThrows(ParsingException.class, () -> parser.deserialize(json, target));
        assertThrows(ParsingException.class, () -> parser.deserialize(new StringReader(json), target));
    }
}
