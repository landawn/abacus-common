package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.StringWriter;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;

public class IntegerArrayTypeTest extends TestBase {

    private final IntegerArrayType type = new IntegerArrayType();
    private final IntegerArrayType integerArrayType = type;
    private CharacterWriter characterWriter;

    @BeforeEach
    public void setUp() {
        characterWriter = mock(BufferedJsonWriter.class);
    }

    @Test
    public void test_stringOf() {
        Integer[] arr = new Integer[] { 1, 2, 3 };
        String result = type.stringOf(arr);
        assertNotNull(result);

        assertNull(type.stringOf(null));
    }

    @Test
    public void testStringOf_EmptyArray() {
        Integer[] arr = new Integer[0];
        assertEquals("[]", integerArrayType.stringOf(arr));
    }

    @Test
    public void testStringOf_SingleElement() {
        Integer[] arr = { 42 };
        assertEquals("[42]", integerArrayType.stringOf(arr));
    }

    @Test
    public void testStringOf_MultipleElements() {
        Integer[] arr = { 1, 2, 3 };
        assertEquals("[1, 2, 3]", integerArrayType.stringOf(arr));
    }

    @Test
    public void testStringOf_WithNullElements() {
        Integer[] arr = { 1, null, 3 };
        assertEquals("[1, null, 3]", integerArrayType.stringOf(arr));
    }

    @Test
    public void testStringOf_AllNullElements() {
        Integer[] arr = { null, null, null };
        assertEquals("[null, null, null]", integerArrayType.stringOf(arr));
    }

    @Test
    public void test_valueOf_String() {
        Integer[] result = type.valueOf("[1, 2, 3]");
        assertNotNull(result);

        assertNull(type.valueOf((String) null));
    }

    @Test
    public void testValueOf_Null() {
        assertNull(integerArrayType.valueOf(null));
    }

    @Test
    public void testValueOf_EmptyString() {
        Integer[] result = integerArrayType.valueOf("");
        assertNull(result);
    }

    @Test
    public void testValueOf_EmptyArray() {
        Integer[] result = integerArrayType.valueOf("[]");
        assertNotNull(result);
        assertEquals(0, result.length);
    }

    @Test
    public void testValueOf_SingleElement() {
        Integer[] result = integerArrayType.valueOf("[42]");
        assertNotNull(result);
        assertEquals(1, result.length);
        assertEquals(42, result[0]);
    }

    @Test
    public void testValueOf_MultipleElements() {
        Integer[] result = integerArrayType.valueOf("[1, 2, 3]");
        assertNotNull(result);
        assertEquals(3, result.length);
        assertEquals(1, result[0]);
        assertEquals(2, result[1]);
        assertEquals(3, result[2]);
    }

    @Test
    public void testValueOf_WithNullElements() {
        Integer[] result = integerArrayType.valueOf("[1, null, 3]");
        assertNotNull(result);
        assertEquals(3, result.length);
        assertEquals(1, result[0]);
        assertNull(result[1]);
        assertEquals(3, result[2]);
    }

    @Test
    public void testValueOf_NegativeNumbers() {
        Integer[] result = integerArrayType.valueOf("[-1,-2,-3]");
        assertNotNull(result);
        assertEquals(3, result.length);
        assertEquals(-1, result[0]);
        assertEquals(-2, result[1]);
        assertEquals(-3, result[2]);
    }

    @Test
    public void test_appendTo() throws IOException {
        StringWriter sw = new StringWriter();

        Integer[] arr = new Integer[] { 1, 2, 3 };
        type.appendTo(sw, arr);
        assertNotNull(sw.toString());

        sw = new StringWriter();
        type.appendTo(sw, null);
        assertEquals("null", sw.toString());
    }

    @Test
    public void testAppendTo_Null() throws IOException {
        StringBuilder sb = new StringBuilder();
        integerArrayType.appendTo(sb, null);
        assertEquals("null", sb.toString());
    }

    @Test
    public void testAppendTo_EmptyArray() throws IOException {
        StringBuilder sb = new StringBuilder();
        Integer[] arr = new Integer[0];
        integerArrayType.appendTo(sb, arr);
        assertEquals("[]", sb.toString());
    }

    @Test
    public void testAppendTo_SingleElement() throws IOException {
        StringBuilder sb = new StringBuilder();
        Integer[] arr = { 42 };
        integerArrayType.appendTo(sb, arr);
        assertEquals("[42]", sb.toString());
    }

    @Test
    public void testAppendTo_MultipleElements() throws IOException {
        StringBuilder sb = new StringBuilder();
        Integer[] arr = { 1, 2, 3 };
        integerArrayType.appendTo(sb, arr);
        assertEquals("[1, 2, 3]", sb.toString());
    }

    @Test
    public void testAppendTo_WithNullElements() throws IOException {
        StringBuilder sb = new StringBuilder();
        Integer[] arr = { 1, null, 3 };
        integerArrayType.appendTo(sb, arr);
        assertEquals("[1, null, 3]", sb.toString());
    }

    @Test
    public void test_serializeTo() throws IOException {
        CharacterWriter writer = mock(BufferedJsonWriter.class);
        JsonXmlSerConfig<?> config = mock(JsonXmlSerConfig.class);

        Integer[] arr = new Integer[] { 1, 2, 3 };
        type.serializeTo(writer, arr, config);
        verify(writer, atLeastOnce()).write(any(String.class));

        reset(writer);
        type.serializeTo(writer, null, config);
        verify(writer).write(NULL_CHAR_ARRAY);
    }

    @Test
    public void testSerializeTo_Null() throws IOException {
        integerArrayType.serializeTo(characterWriter, null, null);
        verify(characterWriter).write(any(char[].class));
    }

    @Test
    public void testSerializeTo_EmptyArray() throws IOException {
        Integer[] arr = new Integer[0];
        integerArrayType.serializeTo(characterWriter, arr, null);
        verify(characterWriter).write('[');
        verify(characterWriter).write(']');
    }

    @Test
    public void testSerializeTo_SingleElement() throws IOException {
        Integer[] arr = { 42 };
        integerArrayType.serializeTo(characterWriter, arr, null);
        verify(characterWriter).write('[');
        verify(characterWriter).writeInt(42);
        verify(characterWriter).write(']');
    }

    @Test
    public void testSerializeTo_MultipleElements() throws IOException {
        Integer[] arr = { 1, 2, 3 };
        integerArrayType.serializeTo(characterWriter, arr, null);
        verify(characterWriter).write('[');
        verify(characterWriter).writeInt(1);
        verify(characterWriter, times(2)).write(", ");
        verify(characterWriter).writeInt(2);
        verify(characterWriter).writeInt(3);
        verify(characterWriter).write(']');
    }

    @Test
    public void testSerializeTo_WithNullElements() throws IOException {
        Integer[] arr = { 1, null, 3 };
        integerArrayType.serializeTo(characterWriter, arr, null);
        verify(characterWriter).write('[');
        verify(characterWriter).writeInt(1);
        verify(characterWriter, times(2)).write(", ");
        verify(characterWriter).write(any(char[].class));
        verify(characterWriter).writeInt(3);
        verify(characterWriter).write(']');
    }

    @Test
    public void testSerializeTo_WithConfig() throws IOException {
        Integer[] arr = { 1, 2, 3 };
        JsonXmlSerConfig<?> config = mock(JsonXmlSerConfig.class);

        integerArrayType.serializeTo(characterWriter, arr, config);
        verify(characterWriter).write('[');
        verify(characterWriter).writeInt(1);
        verify(characterWriter, times(2)).write(", ");
        verify(characterWriter).writeInt(2);
        verify(characterWriter).writeInt(3);
        verify(characterWriter).write(']');
    }

    @Test
    public void testSerializeTo_NullElementHonorsWriteNullNumberAsZero() throws IOException {
        Integer[] arr = { null };
        JsonXmlSerConfig<?> config = mock(JsonXmlSerConfig.class);
        when(config.isWriteNullNumberAsZero()).thenReturn(true);

        integerArrayType.serializeTo(characterWriter, arr, config);

        verify(characterWriter).writeInt(0);
    }

    @Test
    public void test_clazz() {
        assertEquals(Integer[].class, type.javaType());
    }

    @Test
    public void reviewFixes20260906_valueOfExceptionTypesForOverflowEmptyAndInvalidElements() {
        assertArrayEquals(new Integer[] { Integer.MAX_VALUE, null, Integer.MIN_VALUE }, type.valueOf("[2147483647, null, -2147483648]"));

        // one past the range is ArithmeticException (not NumberFormatException, which is what the javadoc used to claim)
        assertThrows(ArithmeticException.class, () -> type.valueOf("[2147483648]"));
        assertThrows(ArithmeticException.class, () -> type.valueOf("[-2147483649]"));
        assertThrows(ArithmeticException.class, () -> type.valueOf("[null, 2147483648]"));

        // an empty / whitespace-only element is IllegalArgumentException from split (exact class, not a subclass)
        assertEquals(IllegalArgumentException.class, assertThrows(IllegalArgumentException.class, () -> type.valueOf("[1,,2]")).getClass());
        assertEquals(IllegalArgumentException.class, assertThrows(IllegalArgumentException.class, () -> type.valueOf("[1, ]")).getClass());

        assertThrows(NumberFormatException.class, () -> type.valueOf("[x]"));
        assertThrows(NumberFormatException.class, () -> type.valueOf("[NULL]"));
    }

    // ---- deep review 2026-10-16 G151 begin ----

    // G151 (owner: consistency, reverses G143): quoted elements are read like unquoted ones, as Long[], the primitive arrays
    // and N.fromJson do; r89 threw NumberFormatException for ["1", 2].
    @Test
    public void testValueOf_quotedElementsReadLikeUnquoted() {
        final com.landawn.abacus.type.Type<Integer[]> type = com.landawn.abacus.type.TypeFactory.getType(Integer[].class);

        org.junit.jupiter.api.Assertions.assertArrayEquals(new Integer[] { 1, null, -3 }, type.valueOf("[\"1\", null, \"-3\"]"));
        org.junit.jupiter.api.Assertions.assertArrayEquals(new Integer[] { 1, 2 }, type.valueOf("['1', 2]"));
        org.junit.jupiter.api.Assertions.assertArrayEquals(new Integer[] { 1 }, type.valueOf("[\"\\u0031\"]")); // JSON escape
        org.junit.jupiter.api.Assertions.assertArrayEquals(com.landawn.abacus.util.N.fromJson("[\"1\", 2]", Integer[].class), type.valueOf("[\"1\", 2]"));

        // null handling is unchanged: only the bare literal is a null element; empty or quoted null still fail, as for Long[]
        org.junit.jupiter.api.Assertions.assertThrows(NumberFormatException.class, () -> type.valueOf("[\"\"]"));
        org.junit.jupiter.api.Assertions.assertThrows(NumberFormatException.class, () -> type.valueOf("[\"null\"]"));
        org.junit.jupiter.api.Assertions.assertThrows(NumberFormatException.class, () -> type.valueOf("[\"1']"));
    }

    // ---- deep review 2026-10-16 G151 end ----

    @Test
    public void testAppendToAllAppendableTargets() throws Exception {
        final Integer[] arr = { 10, null, -20 };
        final StringBuilder sb = new StringBuilder();
        type.appendTo(sb, arr);
        assertEquals("[10, null, -20]", sb.toString());

        final StringBuffer sbuf = new StringBuffer();
        type.appendTo(sbuf, arr);
        assertEquals("[10, null, -20]", sbuf.toString());

        final com.landawn.abacus.util.BufferedJsonWriter bw = com.landawn.abacus.util.Objectory.createBufferedJsonWriter();
        try {
            type.appendTo(bw, arr);
            assertEquals("[10, null, -20]", bw.toString());
        } finally {
            com.landawn.abacus.util.Objectory.recycle(bw);
        }
    }

    @Test
    public void testWrapperAndPrimitiveArrayCloneAndAppendToFastPaths() throws Exception {
        // S13-04: Wrapper array valueOf(Object) returns detached clone preserving null, -0.0, NaN, and surrogates
        final Boolean[] bools = { true, null, false };
        final Boolean[] boolsClone = Type.of(Boolean[].class).valueOf((Object) bools);
        org.junit.jupiter.api.Assertions.assertArrayEquals(bools, boolsClone);
        org.junit.jupiter.api.Assertions.assertNotSame(bools, boolsClone);

        final Byte[] bytes = { 1, null, -2 };
        final Byte[] bytesClone = Type.of(Byte[].class).valueOf((Object) bytes);
        org.junit.jupiter.api.Assertions.assertArrayEquals(bytes, bytesClone);
        org.junit.jupiter.api.Assertions.assertNotSame(bytes, bytesClone);

        final Character[] chars = { 'a', null, '\uD800', '\'' };
        final Character[] charsClone = Type.of(Character[].class).valueOf((Object) chars);
        org.junit.jupiter.api.Assertions.assertArrayEquals(chars, charsClone);
        org.junit.jupiter.api.Assertions.assertNotSame(chars, charsClone);

        final Short[] shorts = { 300, null, -400 };
        final Short[] shortsClone = Type.of(Short[].class).valueOf((Object) shorts);
        org.junit.jupiter.api.Assertions.assertArrayEquals(shorts, shortsClone);
        org.junit.jupiter.api.Assertions.assertNotSame(shorts, shortsClone);

        final Integer[] ints = { 1, null, 2 };
        final Integer[] intsClone = Type.of(Integer[].class).valueOf((Object) ints);
        org.junit.jupiter.api.Assertions.assertArrayEquals(ints, intsClone);
        org.junit.jupiter.api.Assertions.assertNotSame(ints, intsClone);

        final Long[] longs = { 1L, null, -2L };
        final Long[] longsClone = Type.of(Long[].class).valueOf((Object) longs);
        org.junit.jupiter.api.Assertions.assertArrayEquals(longs, longsClone);
        org.junit.jupiter.api.Assertions.assertNotSame(longs, longsClone);

        final Float[] floats = { -0.0f, null, Float.NaN, Float.POSITIVE_INFINITY };
        final Float[] floatsClone = Type.of(Float[].class).valueOf((Object) floats);
        assertEquals(floats.length, floatsClone.length);
        assertEquals(Float.floatToRawIntBits(floats[0]), Float.floatToRawIntBits(floatsClone[0]));
        org.junit.jupiter.api.Assertions.assertNull(floatsClone[1]);
        org.junit.jupiter.api.Assertions.assertTrue(Float.isNaN(floatsClone[2]));
        org.junit.jupiter.api.Assertions.assertNotSame(floats, floatsClone);

        final Double[] doubles = { -0.0d, null, Double.NaN, Double.NEGATIVE_INFINITY };
        final Double[] doublesClone = Type.of(Double[].class).valueOf((Object) doubles);
        assertEquals(doubles.length, doublesClone.length);
        assertEquals(Double.doubleToRawLongBits(doubles[0]), Double.doubleToRawLongBits(doublesClone[0]));
        org.junit.jupiter.api.Assertions.assertNull(doublesClone[1]);
        org.junit.jupiter.api.Assertions.assertTrue(Double.isNaN(doublesClone[2]));
        org.junit.jupiter.api.Assertions.assertNotSame(doubles, doublesClone);

        // S13-05: appendTo across StringBuilder, StringBuffer, BufferedJsonWriter, and StringWriter
        assertAppendTargetsMatch(Type.of(Byte[].class), bytes);
        assertAppendTargetsMatch(Type.of(Short[].class), shorts);
        assertAppendTargetsMatch(Type.of(Float[].class), new Float[] { 1.5f, null, -0.0f, Float.NaN });
        assertAppendTargetsMatch(Type.of(Double[].class), new Double[] { 2.5d, null, -0.0d, Double.NaN });
        assertAppendTargetsMatch(Type.of(byte[].class), new byte[] { 1, -2, 127 });
        assertAppendTargetsMatch(Type.of(short[].class), new short[] { 300, -400 });
        assertAppendTargetsMatch(Type.of(int[].class), new int[] { 1000, -2000 });
        assertAppendTargetsMatch(Type.of(long[].class), new long[] { 100000L, -200000L });
        assertAppendTargetsMatch(Type.of(float[].class), new float[] { 1.5f, -0.0f, Float.NaN });
    }

    private static <A> void assertAppendTargetsMatch(final Type<A> arrType, final A value) throws IOException {
        final StringBuilder sb = new StringBuilder();
        arrType.appendTo(sb, value);
        final String expected = sb.toString();

        final StringBuffer sbuf = new StringBuffer();
        arrType.appendTo(sbuf, value);
        assertEquals(expected, sbuf.toString());

        final java.io.StringWriter sw = new java.io.StringWriter();
        arrType.appendTo(sw, value);
        assertEquals(expected, sw.toString());

        final com.landawn.abacus.util.BufferedJsonWriter bw = com.landawn.abacus.util.Objectory.createBufferedJsonWriter();
        try {
            arrType.appendTo(bw, value);
            assertEquals(expected, bw.toString());
        } finally {
            com.landawn.abacus.util.Objectory.recycle(bw);
        }
    }
}
