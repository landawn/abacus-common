package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.parser.ParserFactory;
import com.landawn.abacus.util.HBaseColumn;
import com.landawn.abacus.util.Holder;
import com.landawn.abacus.util.u.Optional;

public class HBaseColumnTypeTest extends TestBase {

    private HBaseColumnType<String> hbaseColumnType;

    @BeforeEach
    public void setUp() {
        hbaseColumnType = (HBaseColumnType<String>) createType("HBaseColumn<String>");
    }

    @Test
    public void testDeclaringName() {
        String declaringName = hbaseColumnType.declaringName();
        assertNotNull(declaringName);
        assertTrue(declaringName.contains("HBaseColumn"));
        assertTrue(declaringName.contains("String"));
    }

    @Test
    public void testClazz() {
        assertEquals(HBaseColumn.class, hbaseColumnType.javaType());
    }

    @Test
    public void testGetElementType() {
        Type<?> elementType = hbaseColumnType.elementType();
        assertNotNull(elementType);
    }

    @Test
    public void testGetParameterTypes() {
        List<Type<?>> paramTypes = hbaseColumnType.parameterTypes();
        assertNotNull(paramTypes);
        assertEquals(1, paramTypes.size());
    }

    @Test
    public void testIsGenericType() {
        assertTrue(hbaseColumnType.isParameterizedType());
    }

    @Test
    public void testStringOf() {
        assertNull(hbaseColumnType.stringOf(null));

        HBaseColumn<String> column = new HBaseColumn<>("value", 12345L);
        String result = hbaseColumnType.stringOf(column);
        assertNotNull(result);
        assertTrue(result.contains("12345"));
        assertTrue(result.contains(":"));
    }

    @Test
    public void testValueOf() {
        assertNull(hbaseColumnType.valueOf(null));
        assertNull(hbaseColumnType.valueOf(""));

        String input = "12345:testValue";
        HBaseColumn<String> result = hbaseColumnType.valueOf(input);
        assertNotNull(result);
        assertEquals(12345L, result.version());
    }

    @Test
    public void testRoundTripNullAndReservedStringValues() {
        assertRoundTrip(null, 1L);
        assertRoundTrip("null", 2L);
        assertRoundTrip("\\null", 3L);
        assertRoundTrip("\\value", 4L);
        assertRoundTrip("\\~abacus-hbase-column:v1~N", 5L);
    }

    @Test
    public void reservedPayloadsOnlyMatchCompleteNullMarkersAndEscapeOnce() {
        final String prefix = "\\~abacus-hbase-column:v1~";
        assertNull(hbaseColumnType.valueOf("0:" + prefix + "N").value());
        assertNull(hbaseColumnType.valueOf("0:" + prefix + "R").value());
        assertEquals(prefix + "Ntail", hbaseColumnType.valueOf("0:" + prefix + "Ntail").value());
        assertEquals(prefix + "Rtail", hbaseColumnType.valueOf("0:" + prefix + "Rtail").value());
        assertEquals("", hbaseColumnType.valueOf("0:" + prefix + "V").value());
        final String escaped = prefix + "V" + "a:\ud83d\ude00".repeat(4_000);
        assertEquals("9:" + prefix + "V" + escaped, hbaseColumnType.stringOf(new HBaseColumn<>(escaped, 9)));
        assertRoundTrip(escaped, 9L);
    }

    @Test
    public void longVersionPaddingSurvivesBoundedDiagnostics() {
        final String padding = "\u0660".repeat(10_000);
        assertEquals(Long.MIN_VALUE, hbaseColumnType.valueOf("-" + padding + "9223372036854775808:value").version());
        assertEquals(Long.MAX_VALUE, hbaseColumnType.valueOf("+" + padding + "9223372036854775807:value").version());
        assertEquals(0, hbaseColumnType.valueOf(padding + ":value").version());
        assertThrows(NumberFormatException.class, () -> hbaseColumnType.valueOf(padding + "-1:value"));
        assertThrows(NumberFormatException.class, () -> hbaseColumnType.valueOf(padding + "9223372036854775808:value"));

        final String invalid = "x".repeat(10_000);
        assertTrue(assertThrows(NumberFormatException.class, () -> hbaseColumnType.valueOf(invalid + ":value")).getMessage().length() < 200);
        assertTrue(assertThrows(IllegalArgumentException.class, () -> hbaseColumnType.valueOf(invalid)).getMessage().length() < 200);
    }

    @Test
    public void nestedColumnsShareTheContainerLimitAndReleaseItOnFailure() throws IOException {
        final Type<Object> type = Type.of("HBaseColumn<Object>");
        Object value = "x";
        for (int i = 0; i < 128; i++) {
            value = HBaseColumn.valueOf(Holder.of(value), 1);
        }

        final String expected = "1:".repeat(128) + "x";
        assertEquals(expected, type.stringOf(value));
        final HBaseColumn<Object> tooDeep = HBaseColumn.valueOf(value, 2);
        assertThrows(ParsingException.class, () -> type.stringOf(tooDeep));
        assertThrows(ParsingException.class, () -> type.appendTo(new StringBuilder(), tooDeep));
        assertThrows(ParsingException.class, () -> ParserFactory.createJsonParser().serialize(tooDeep));

        final Holder<Object> cycle = new Holder<>();
        cycle.setValue(cycle);
        assertThrows(ParsingException.class, () -> type.stringOf(HBaseColumn.valueOf(cycle, 3)));
        final StringBuilder text = new StringBuilder();
        type.appendTo(text, value);
        assertEquals(expected, text.toString());
    }

    @Test
    public void columnsCanBeSharedBySiblings() {
        final HBaseColumn<String> shared = HBaseColumn.valueOf("x", 5);
        final HBaseColumn<HBaseColumn<String>> nested = HBaseColumn.valueOf(shared, 4);
        assertEquals("4:5:x", Type.of("HBaseColumn<Object>").stringOf(nested));
        final Type<HBaseColumn<HBaseColumn<String>>> declared = Type.of("HBaseColumn<HBaseColumn<String>>");
        assertEquals(nested, declared.valueOf(declared.stringOf(nested)));

        final Type<List<HBaseColumn<String>>> type = Type.of("List<HBaseColumn<String>>");
        final List<HBaseColumn<String>> values = List.of(shared, shared);
        assertEquals(values, type.valueOf(type.stringOf(values)));
    }

    @Test
    public void testLegacyNullAndBackslashPayloadsRemainUnchanged() {
        assertEquals("null", hbaseColumnType.valueOf("6:null").value());
        assertEquals("\\value", hbaseColumnType.valueOf("7:\\value").value());
    }

    @Test
    public void testRoundTripNonNullValueWithNullStringRepresentation() {
        final HBaseColumnType<Optional<String>> type = (HBaseColumnType<Optional<String>>) createType("HBaseColumn<Optional<String>>");
        final HBaseColumn<Optional<String>> column = new HBaseColumn<>(Optional.empty(), 8L);

        final HBaseColumn<Optional<String>> roundTripped = type.valueOf(type.stringOf(column));

        assertNotNull(roundTripped.value());
        assertTrue(roundTripped.value().isEmpty());
    }

    private void assertRoundTrip(final String value, final long version) {
        final HBaseColumn<String> roundTripped = hbaseColumnType.valueOf(hbaseColumnType.stringOf(new HBaseColumn<>(value, version)));

        assertEquals(version, roundTripped.version());
        assertEquals(value, roundTripped.value());
    }

    @Test
    public void testGetTypeName() {
        String typeName = HBaseColumnType.getTypeName(HBaseColumn.class, "String", true);
        assertNotNull(typeName);
        assertTrue(typeName.contains("HBaseColumn"));
        assertTrue(typeName.contains("String"));

        typeName = HBaseColumnType.getTypeName(HBaseColumn.class, "String", false);
        assertNotNull(typeName);
        assertTrue(typeName.contains("HBaseColumn"));
        assertTrue(typeName.contains("String"));

        assertThrows(IllegalArgumentException.class, () -> new HBaseColumnType<>(null, "String"));
        assertThrows(IllegalArgumentException.class, () -> HBaseColumnType.getTypeName(null, "String", false));
    }
}
