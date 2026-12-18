package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.StringWriter;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.BufferedCsvWriter;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.CsvUtil;
import com.landawn.abacus.util.Objectory;

public class CharacterArrayTypeTest extends TestBase {

    private final CharacterArrayType type = new CharacterArrayType();

    @Test
    public void testEscapeAndContentUseTheSameArrayElement() throws IOException {
        final BufferedJsonWriter writer = mock(BufferedJsonWriter.class);
        final JsonSerConfig config = JsonSerConfig.create().setCharQuotation('\'');
        final Character[] boxed = { '\'' };
        final char[] primitive = { '\'' };
        doAnswer(call -> {
            boxed[0] = null;
            primitive[0] = 'q';
            return null;
        }).when(writer).write('\\');

        type.serializeTo(writer, boxed, config);
        primitive[0] = '\'';
        new PrimitiveCharArrayType().serializeTo(writer, primitive, config);

        verify(writer, times(2)).writeCharacter('\'');
    }

    @Test
    public void testStringOf_SpecialCharacters() {
        Character[] array = new Character[] { '\'', '"', '\n', '\t' };
        String result = type.stringOf(array);
        assertEquals("['\\\'', '\\\"', '\\n', '\\t']", result);
        assertArrayEquals(array, type.valueOf(result));
    }

    @Test
    public void testCanonicalStringRoundTripsAllEscapedCharacterKinds() {
        Character[] array = { '\\', '\r', '\b', '\f', ',', '[', ']', '\u0000', '\u2028', null };

        String str = type.stringOf(array);

        assertEquals("['\\\\', '\\r', '\\b', '\\f', ',', '[', ']', '\\u0000', '\\u2028', null]", str);
        assertArrayEquals(array, type.valueOf(str));
    }

    @Test
    public void test_stringOf() {
        Character[] arr = new Character[] { 'A', 'B' };
        String result = type.stringOf(arr);
        assertNotNull(result);

        assertNull(type.stringOf(null));
    }

    @Test
    public void testStringOf_Empty() {
        Character[] array = new Character[0];
        String result = type.stringOf(array);
        assertEquals("[]", result);
    }

    @Test
    public void testStringOf_SingleElement() {
        Character[] array = new Character[] { 'a' };
        String result = type.stringOf(array);
        assertEquals("['a']", result);
    }

    @Test
    public void testStringOf_MultipleElements() {
        Character[] array = new Character[] { 'x', 'y', null, 'z' };
        String result = type.stringOf(array);
        assertEquals("['x', 'y', null, 'z']", result);
    }

    @Test
    public void test_valueOf_String() {
        Character[] result = type.valueOf("[A, B]");
        assertNotNull(result);

        assertNull(type.valueOf((String) null));
    }

    @Test
    public void testValueOf_Null() {
        Character[] result = type.valueOf(null);
        Assertions.assertNull(result);
    }

    @Test
    public void testValueOf_EmptyString() {
        Character[] result = type.valueOf("");
        Assertions.assertNull(result);
    }

    @Test
    public void testValueOf_EmptyArray() {
        Character[] result = type.valueOf("[]");
        Assertions.assertNotNull(result);
        assertEquals(0, result.length);
    }

    @Test
    public void testValueOf_SingleElement_Quoted() {
        Character[] result = type.valueOf("['a']");
        Assertions.assertNotNull(result);
        assertEquals(1, result.length);
        assertEquals(Character.valueOf('a'), result[0]);
    }

    @Test
    public void testValueOf_SingleElement_Unquoted() {
        Character[] result = type.valueOf("[a]");
        Assertions.assertNotNull(result);
        assertEquals(1, result.length);
        assertEquals(Character.valueOf('a'), result[0]);
    }

    @Test
    public void testValueOf_MultipleElements_Quoted() {
        Character[] result = type.valueOf("['x', 'y', null, 'z']");
        Assertions.assertNotNull(result);
        assertEquals(4, result.length);
        assertEquals(Character.valueOf('x'), result[0]);
        assertEquals(Character.valueOf('y'), result[1]);
        Assertions.assertNull(result[2]);
        assertEquals(Character.valueOf('z'), result[3]);
    }

    @Test
    public void testValueOf_MultipleElements_Unquoted() {
        Character[] result = type.valueOf("[a, b, null, c]");
        Assertions.assertNotNull(result);
        assertEquals(4, result.length);
        assertEquals(Character.valueOf('a'), result[0]);
        assertEquals(Character.valueOf('b'), result[1]);
        Assertions.assertNull(result[2]);
        assertEquals(Character.valueOf('c'), result[3]);
    }

    @Test
    public void testValueOf_MixedQuotes() {
        Character[] result = type.valueOf("[\"a\", \"b\", null, \"c\"]");
        Assertions.assertNotNull(result);
        assertEquals(4, result.length);
        assertEquals(Character.valueOf('a'), result[0]);
        assertEquals(Character.valueOf('b'), result[1]);
        Assertions.assertNull(result[2]);
        assertEquals(Character.valueOf('c'), result[3]);
    }

    @Test
    public void test_appendTo() throws IOException {
        StringWriter sw = new StringWriter();

        Character[] arr = new Character[] { 'A', 'B' };
        type.appendTo(sw, arr);
        assertNotNull(sw.toString());

        sw = new StringWriter();
        type.appendTo(sw, null);
        assertEquals("null", sw.toString());
    }

    @Test
    public void testAppendTo_Empty() throws IOException {
        StringWriter sw = new StringWriter();
        Character[] array = new Character[0];
        type.appendTo(sw, array);
        assertEquals("[]", sw.toString());
    }

    @Test
    public void testAppendTo_SingleElement() throws IOException {
        StringWriter sw = new StringWriter();
        Character[] array = new Character[] { 'X' };
        type.appendTo(sw, array);
        assertEquals("[X]", sw.toString());
    }

    @Test
    public void testAppendTo_MultipleElements() throws IOException {
        StringWriter sw = new StringWriter();
        Character[] array = new Character[] { '1', null, '3' };
        type.appendTo(sw, array);
        assertEquals("[1, null, 3]", sw.toString());
    }

    @Test
    public void test_serializeTo() throws IOException {
        CharacterWriter writer = mock(BufferedJsonWriter.class);
        JsonXmlSerConfig<?> config = mock(JsonXmlSerConfig.class);

        Character[] arr = new Character[] { 'A', 'B' };
        type.serializeTo(writer, arr, config);
        verify(writer, atLeastOnce()).write(any(String.class));

        reset(writer);
        type.serializeTo(writer, null, config);
        verify(writer).write(NULL_CHAR_ARRAY);
    }

    @Test
    public void testSerializeTo_Empty() throws IOException {
        CharacterWriter mockWriter = createCharacterWriter();
        Character[] array = new Character[0];
        type.serializeTo(mockWriter, array, null);
        verify(mockWriter).write('[');
        verify(mockWriter).write(']');
    }

    @Test
    public void testSerializeTo_NoQuotation() throws IOException {
        CharacterWriter mockWriter = createCharacterWriter();
        Character[] array = new Character[] { 'a', null, 'b' };
        JsonXmlSerConfig<?> config = mock(JsonXmlSerConfig.class);
        when(config.getCharQuotation()).thenReturn((char) 0);

        type.serializeTo(mockWriter, array, config);

        verify(mockWriter).write('[');
        verify(mockWriter).writeCharacter('a');
        verify(mockWriter, times(2)).write(", ");
        verify(mockWriter).write("null".toCharArray());
        verify(mockWriter).writeCharacter('b');
        verify(mockWriter).write(']');
    }

    @Test
    public void testSerializeTo_WithSingleQuote() throws IOException {
        CharacterWriter mockWriter = createCharacterWriter();
        Character[] array = new Character[] { 'x' };
        JsonXmlSerConfig<?> config = mock(JsonXmlSerConfig.class);
        when(config.getCharQuotation()).thenReturn('\'');

        type.serializeTo(mockWriter, array, config);

        verify(mockWriter).write('[');
        verify(mockWriter, times(2)).write('\'');
        verify(mockWriter).writeCharacter('x');
        verify(mockWriter).write(']');
    }

    @Test
    public void testSerializeTo_EscapeSingleQuote() throws IOException {
        CharacterWriter mockWriter = createCharacterWriter();
        Character[] array = new Character[] { '\'' };
        JsonXmlSerConfig<?> config = mock(JsonXmlSerConfig.class);
        when(config.getCharQuotation()).thenReturn('\'');

        type.serializeTo(mockWriter, array, config);

        verify(mockWriter).write('[');
        verify(mockWriter, times(2)).write('\'');
        verify(mockWriter).write('\\');
        verify(mockWriter).writeCharacter('\'');
        verify(mockWriter).write(']');
    }

    @Test
    public void testToString_Null() {
        String result = type.toString(null);
        Assertions.assertNull(result);
    }

    @Test
    public void testToString_Empty() {
        Character[] array = new Character[0];
        String result = type.toString(array);
        assertEquals("[]", result);
    }

    @Test
    public void testToString_Elements() {
        Character[] array = new Character[] { 'A', 'B', null, 'D' };
        String result = type.toString(array);
        assertEquals("[A, B, null, D]", result);
    }

    @Test
    public void test_clazz() {
        assertEquals(Character[].class, type.javaType());
    }

    @Test
    public void testValueOfQuotedCommaElement() {
        Character[] chars = new Character[] { ',' };

        String str = type.stringOf(chars);

        Character[] chs = type.valueOf(str);

        assertArrayEquals(chars, chs);
    }

    @Test
    public void testValueOfSerializedSpecialCharacters() throws IOException {
        final Character[] chars = new Character[] { '\r', '\t', '"', '\'', ' ', ',', ' ', ',' };
        final StringBuilder sb = new StringBuilder();

        type.appendTo(sb, chars);

        assertArrayEquals(chars, type.valueOf(type.stringOf(chars)));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> type.valueOf(sb.toString()));
    }

    @Test
    public void reviewFixes20260906_stringOfEscapesNonAsciiAndSlashButNotDel() {
        // T7-06: what the javadoc now says: a backslash-u escape for everything outside U+0020..U+007F, \/ for the slash, DEL as-is
        final Character[] array = { '\u00E9', '\u4E2D', '/', '~', '\u007F', '\u0080', null };

        final String str = type.stringOf(array);

        assertEquals("['\\u00E9', '\\u4E2D', '\\/', '~', '\u007F', '\\u0080', null]", str);
        assertArrayEquals(array, type.valueOf(str));
    }

    @Test
    public void reviewFixes20260906_stringOfRoundTripsOnPooledAndUnpooledBuilders() {
        // T7-08 / R-T03: the pooled StringBuilder is now recycled in a finally block; behaviour must be byte-identical
        final Character[] small = { 'a', null, '\'' };
        assertEquals("['a', null, '\\'']", type.stringOf(small));

        for (int i = 0; i < 5; i++) {
            assertArrayEquals(small, type.valueOf(type.stringOf(small)));
        }

        final Character[] large = new Character[4000];

        for (int i = 0; i < large.length; i++) {
            large[i] = i % 7 == 0 ? null : (char) ('a' + i % 26);
        }

        final String str = type.stringOf(large);
        // index 3999: 3999 % 7 != 0 and 'a' + 3999 % 26 == 'v'
        Assertions.assertEquals("[null, 'b', 'c', 'd', 'e', 'f', 'g', null, 'i'", str.substring(0, 46));
        Assertions.assertTrue(str.endsWith(", 'u', 'v']"), str.substring(str.length() - 20));
        assertArrayEquals(large, type.valueOf(str));
    }

    // ---- perf review 2026-09-26 G013 begin ----
    // G013-01: the verbatim fast path of stringOf must match per-element escapeEcmaScript for every char value.
    @Test
    public void testStringOf_everyCharMatchesPerElementEscaping() {
        final Character[] all = new Character[0x10000 + 1];

        for (int i = 0; i < 0x10000; i++) {
            all[i] = (char) i;
        }

        all[0x10000] = null;

        final StringBuilder expected = new StringBuilder("[");

        for (int i = 0; i < all.length; i++) {
            if (i > 0) {
                expected.append(", ");
            }

            if (all[i] == null) {
                expected.append("null");
            } else {
                expected.append('\'').append(com.landawn.abacus.util.EscapeUtil.escapeEcmaScript(String.valueOf(all[i]))).append('\'');
            }
        }

        expected.append(']');

        final String str = type.stringOf(all);
        assertEquals(expected.toString(), str);
        assertArrayEquals(all, type.valueOf(str));

        final Character[] small = { 'a', '\'', '"', '\\', '/', ' ', '~', '\u007f', '\u0080', '\u001f', '\n', '\ud83d', '\ude00', null, 'Z' };
        assertEquals("['a', '\\'', '\\\"', '\\\\', '\\/', ' ', '~', '\u007f', '\\u0080', '\\u001F', '\\n', '\\uD83D', '\\uDE00', null, 'Z']",
                type.stringOf(small));
        assertArrayEquals(small, type.valueOf(type.stringOf(small)));
    }

    // G013-01: quoted elements without a backslash skip unescaping; results and failures must be unchanged.
    @Test
    public void testValueOf_quotedElementsWithAndWithoutBackslash() {
        assertArrayEquals(new Character[] { 'a', 'b', '\'', '"', '\\', '/', ' ', ',', '\u00e9', 'x' },
                type.valueOf("['a', \"b\", '\\'', \"\\\"\", '\\\\', '/', ' ', ',', '\\u00e9', 'x']"));
        assertArrayEquals(new Character[] { '\u00e9', '\u00e9', 'A' }, type.valueOf("['\u00e9', \"\u00e9\", '\\101']"));
        assertArrayEquals(new Character[] { 'A', 'A' }, type.valueOf("['65', '\\u0036\\u0035']"));
        Assertions.assertThrows(NumberFormatException.class, () -> type.valueOf("['ab']"));
        Assertions.assertThrows(NumberFormatException.class, () -> type.valueOf("['a\\nb']"));
        Assertions.assertThrows(IllegalArgumentException.class, () -> type.valueOf("['\\u00zz']"));
    }
    // ---- perf review 2026-09-26 G013 end ----

    // ---- deep review 2026-11-02b G015 begin ----
    // G015-01: pin for the direct escape of chars above U+007F in Character[] stringOf: hex-digit boundaries, surrogate halves
    // on their own, U+007F kept verbatim, null elements between escaped ones.
    @Test
    public void testStringOf_charsAboveAsciiUseUpperCaseUnicodeEscape_r116() {
        final Character[] chars = { (char) 0x80, (char) 0xFF, (char) 0x100, (char) 0x7FF, null, (char) 0x800, (char) 0x9999, (char) 0xABCD, (char) 0xD83D,
                (char) 0xDE00, (char) 0xDBFF, (char) 0xDC00, (char) 0xFFFE, (char) 0xFFFF, null, (char) 0x7F, 'a', '/' };
        final String bs = "\\";
        final String expected = "['" + bs + "u0080', '" + bs + "u00FF', '" + bs + "u0100', '" + bs + "u07FF', null, '" + bs + "u0800', '" + bs + "u9999', '"
                + bs + "uABCD', '" + bs + "uD83D', '" + bs + "uDE00', '" + bs + "uDBFF', '" + bs + "uDC00', '" + bs + "uFFFE', '" + bs + "uFFFF', null, '"
                + (char) 0x7F + "', 'a', '" + bs + "/']";

        final String str = type.stringOf(chars);
        assertEquals(expected, str);
        assertArrayEquals(chars, type.valueOf(str));
        assertEquals("['" + bs + "uFFFF']", type.stringOf(new Character[] { (char) 0xFFFF }));

        for (final Character ch : chars) {
            if (ch != null && ch > 0x7F) {
                assertEquals(com.landawn.abacus.util.EscapeUtil.escapeEcmaScript(String.valueOf(ch)), bs + "u" + String.format("%04X", (int) ch));
            }
        }
    }
    // ---- deep review 2026-11-02b G015 end ----

    @Test
    public void testSerializeTo_CsvWriter() throws IOException {
        final Character[] values = { 'a', null, ',', '\n' };

        // Non-JSON, non-XML writer (BufferedCsvWriter) must emit escaped stringOf(x) regardless of charQuotation
        CsvUtil.resetEscapeCharForWrite();
        final BufferedCsvWriter csvWriterNoConfig = Objectory.createBufferedCsvWriter();
        try {
            type.serializeTo(csvWriterNoConfig, values, null);
            assertEquals("['a', null, ',', '\\n']", csvWriterNoConfig.toString());
        } finally {
            Objectory.recycle(csvWriterNoConfig);
        }

        final BufferedCsvWriter csvWriterWithConfig = Objectory.createBufferedCsvWriter();
        try {
            type.serializeTo(csvWriterWithConfig, new Character[] { 'a', '"' }, JsonSerConfig.create().setCharQuotation('"'));
            assertEquals("['a', '\\\"\"']", csvWriterWithConfig.toString());
        } finally {
            Objectory.recycle(csvWriterWithConfig);
        }

        final BufferedCsvWriter csvNullWriter = Objectory.createBufferedCsvWriter();
        try {
            type.serializeTo(csvNullWriter, null, null);
            assertEquals("null", csvNullWriter.toString());
        } finally {
            Objectory.recycle(csvNullWriter);
        }

        final BufferedCsvWriter csvEmptyWriter = Objectory.createBufferedCsvWriter();
        try {
            type.serializeTo(csvEmptyWriter, new Character[0], null);
            assertEquals("[]", csvEmptyWriter.toString());
        } finally {
            Objectory.recycle(csvEmptyWriter);
        }
    }
}
