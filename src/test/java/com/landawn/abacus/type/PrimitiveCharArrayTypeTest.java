package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.StringWriter;
import java.sql.Clob;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

import javax.sql.rowset.serial.SerialClob;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.exception.UncheckedSQLException;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;

public class PrimitiveCharArrayTypeTest extends TestBase {

    private final PrimitiveCharArrayType type = new PrimitiveCharArrayType();

    @Test
    public void test_clazz() {
        assertEquals(char[].class, type.javaType());
    }

    @Test
    public void testGetElementType() {
        Type<Character> elementType = type.elementType();
        assertNotNull(elementType);
    }

    @Test
    public void test_stringOf() {
        char[] arr = new char[] { 'A', 'B' };
        String result = type.stringOf(arr);
        assertNotNull(result);

        assertNull(type.stringOf(null));
    }

    @Test
    public void testStringOfEmptyArray() {
        char[] empty = new char[0];
        assertEquals("[]", type.stringOf(empty));
    }

    @Test
    public void testStringOfNonEmptyArray() {
        char[] array = { 'a', 'b', 'c' };
        assertEquals("['a', 'b', 'c']", type.stringOf(array));
    }

    @Test
    public void testStringOfSingleElement() {
        char[] array = { 'x' };
        assertEquals("['x']", type.stringOf(array));
    }

    @Test
    public void testCanonicalStringRoundTripsSpecialCharacters() {
        char[] array = { '\'', '"', '\\', '\n', '\t', '\r', '\b', '\f', ',', '[', ']', '\u0000', '\u2028' };

        String str = type.stringOf(array);

        assertEquals("['\\\'', '\\\"', '\\\\', '\\n', '\\t', '\\r', '\\b', '\\f', ',', '[', ']', '\\u0000', '\\u2028']", str);
        assertArrayEquals(array, type.valueOf(str));
    }

    @Test
    public void testValueOfObjectOther() {
        String input = "['a', 'b', 'c']";
        char[] result = type.valueOf((Object) input);
        assertArrayEquals(new char[] { 'a', 'b', 'c' }, result);
    }

    @Test
    public void test_valueOf_String() {
        char[] result = type.valueOf("[A, B]");
        assertNotNull(result);

        assertNull(type.valueOf((String) null));
    }

    @Test
    public void testValueOfEmptyString() {
        char[] result = type.valueOf("");
        assertNull(result);
    }

    @Test
    public void testValueOfEmptyArray() {
        char[] result = type.valueOf("[]");
        assertNotNull(result);
        assertEquals(0, result.length);
    }

    @Test
    public void testValueOfQuotedChars() {
        char[] result = type.valueOf("['a', 'b', 'c']");
        assertNotNull(result);
        assertArrayEquals(new char[] { 'a', 'b', 'c' }, result);
    }

    @Test
    public void testValueOfUnquotedChars() {
        char[] result = type.valueOf("[a, b, c]");
        assertNotNull(result);
        assertArrayEquals(new char[] { 'a', 'b', 'c' }, result);
    }

    @Test
    public void testValueOfDoubleQuotedChars() {
        char[] result = type.valueOf("[\"a\", \"b\", \"c\"]");
        assertNotNull(result);
        assertArrayEquals(new char[] { 'a', 'b', 'c' }, result);
    }

    @Test
    public void testValueOfMixedQuotedChars() {
        // regression: quoting was decided once from the first element, so a mixed input like "[a, 'b']"
        // tried to parse 'b' (with quotes) as a char and threw. Detection is now per-element,
        // matching CharacterArrayType (boxed).
        assertArrayEquals(new char[] { 'a', 'b' }, type.valueOf("[a, 'b']"));
        assertArrayEquals(new char[] { 'a', 'b' }, type.valueOf("['a', b]"));
        assertArrayEquals(new char[] { 'a', 'b', 'c' }, type.valueOf("[a, \"b\", c]"));
    }

    // Covers valueOf(String) - quoted single-char edge cases
    @Test
    public void testValueOfQuotedSingleChar() {
        char[] result = type.valueOf("['a']");
        assertNotNull(result);
        assertEquals(1, result.length);
        assertEquals('a', result[0]);
    }

    @Test
    public void testValueOfObjectClob() throws SQLException {
        Clob clob = mock(Clob.class);
        when(clob.length()).thenReturn(3L);
        when(clob.getSubString(1, 3)).thenReturn("abc");

        char[] result = type.valueOf(clob);
        assertArrayEquals(new char[] { 'a', 'b', 'c' }, result);
        verify(clob).free();
    }

    @Test
    public void testValueOfObjectClobThrowsException() throws SQLException {
        Clob clob = mock(Clob.class);
        when(clob.length()).thenThrow(new SQLException("Test exception"));

        assertThrows(Exception.class, () -> type.valueOf(clob));
    }

    @Test
    public void testValueOfObjectClobPreservesPrimaryErrorWhenFreeFails() throws SQLException {
        Clob clob = mock(Clob.class);
        AssertionError primaryFailure = new AssertionError();
        RuntimeException cleanupFailure = new IllegalStateException();
        when(clob.length()).thenThrow(primaryFailure);
        org.mockito.Mockito.doThrow(cleanupFailure).when(clob).free();

        AssertionError thrown = assertThrows(AssertionError.class, () -> type.valueOf(clob));

        assertSame(primaryFailure, thrown);
        assertEquals(1, thrown.getSuppressed().length);
        assertSame(cleanupFailure, thrown.getSuppressed()[0]);
    }

    // Covers valueOf(Object) with Reader input
    @Test
    public void testValueOfObjectReader() throws IOException {
        java.io.StringReader reader = new java.io.StringReader("abc");
        char[] result = type.valueOf(reader);
        assertNotNull(result);
        assertArrayEquals(new char[] { 'a', 'b', 'c' }, result);
    }

    @Test
    public void test_appendTo() throws IOException {
        StringWriter sw = new StringWriter();

        char[] arr = new char[] { 'A', 'B' };
        type.appendTo(sw, arr);
        assertNotNull(sw.toString());

        sw = new StringWriter();
        type.appendTo(sw, null);
        assertEquals("null", sw.toString());
    }

    @Test
    public void testAppendToEmptyArray() throws IOException {
        StringBuilder sb = new StringBuilder();
        type.appendTo(sb, new char[0]);
        assertEquals("[]", sb.toString());
    }

    @Test
    public void testAppendToNonEmptyArray() throws IOException {
        StringBuilder sb = new StringBuilder();
        type.appendTo(sb, new char[] { 'a', 'b', 'c' });
        assertEquals("[a, b, c]", sb.toString());
    }

    @Test
    public void test_serializeTo() throws IOException {
        CharacterWriter writer = mock(BufferedJsonWriter.class);
        JsonXmlSerConfig<?> config = mock(JsonXmlSerConfig.class);

        char[] arr = new char[] { 'A', 'B' };
        type.serializeTo(writer, arr, config);
        verify(writer, atLeastOnce()).write(any(String.class));

        reset(writer);
        type.serializeTo(writer, null, config);
        verify(writer).write(NULL_CHAR_ARRAY);
    }

    @Test
    public void testSerializeToEmptyArray() throws IOException {
        CharacterWriter writer = createCharacterWriter();
        type.serializeTo(writer, new char[0], null);
        verify(writer).write('[');
        verify(writer).write(']');
    }

    @Test
    public void testSerializeToNonEmptyArrayNoQuotation() throws IOException {
        CharacterWriter writer = createCharacterWriter();
        type.serializeTo(writer, new char[] { 'a', 'b' }, null);
        verify(writer).write('[');
        verify(writer).writeCharacter('a');
        verify(writer).write(", ");
        verify(writer).writeCharacter('b');
        verify(writer).write(']');
    }

    @Test
    public void testSerializeToWithQuotation() throws IOException {
        CharacterWriter writer = createCharacterWriter();
        JsonXmlSerConfig<?> config = mock(JsonXmlSerConfig.class);
        when(config.getCharQuotation()).thenReturn('\'');

        type.serializeTo(writer, new char[] { 'a', 'b' }, config);
        verify(writer).write('[');
        verify(writer, times(4)).write('\'');
        verify(writer).writeCharacter('a');
        verify(writer).write(", ");
        verify(writer).writeCharacter('b');
        verify(writer).write(']');
    }

    @Test
    public void testSerializeToWithQuotationAndEscape() throws IOException {
        CharacterWriter writer = createCharacterWriter();
        JsonXmlSerConfig<?> config = mock(JsonXmlSerConfig.class);
        when(config.getCharQuotation()).thenReturn('\'');

        type.serializeTo(writer, new char[] { '\'' }, config);
        verify(writer).write('[');
        verify(writer, times(2)).write('\'');
        verify(writer).write('\\');
        verify(writer).writeCharacter('\'');
        verify(writer).write(']');
    }

    @Test
    public void testCollection2ArrayEmpty() {
        Collection<Character> collection = new ArrayList<>();
        char[] result = type.collectionToArray(collection);
        assertNotNull(result);
        assertEquals(0, result.length);
    }

    @Test
    public void testCollection2ArrayNonEmpty() {
        Collection<Character> collection = Arrays.asList('a', 'b', 'c');
        char[] result = type.collectionToArray(collection);
        assertArrayEquals(new char[] { 'a', 'b', 'c' }, result);
    }

    // Covers collectionToArray(null) - null path
    @Test
    public void testCollectionToArray_Null() {
        char[] result = type.collectionToArray(null);
        assertNull(result);
    }

    @Test
    public void testArray2CollectionNull() {
        List<Character> output = new ArrayList<>();
        type.arrayToCollection(null, output);
        assertTrue(output.isEmpty());
    }

    @Test
    public void testArray2CollectionEmpty() {
        List<Character> output = new ArrayList<>();
        type.arrayToCollection(new char[0], output);
        assertTrue(output.isEmpty());
    }

    @Test
    public void testArray2CollectionNonEmpty() {
        List<Character> output = new ArrayList<>();
        type.arrayToCollection(new char[] { 'a', 'b', 'c' }, output);
        assertEquals(3, output.size());
        assertEquals(Character.valueOf('a'), output.get(0));
        assertEquals(Character.valueOf('b'), output.get(1));
        assertEquals(Character.valueOf('c'), output.get(2));
    }

    @Test
    public void testHashCode() {
        char[] array1 = { 'a', 'b', 'c' };
        char[] array2 = { 'a', 'b', 'c' };
        assertEquals(type.hashCode(array1), type.hashCode(array2));
    }

    @Test
    public void testHashCodeDifferent() {
        char[] array1 = { 'a', 'b', 'c' };
        char[] array2 = { 'a', 'b', 'd' };
        assertNotEquals(type.hashCode(array1), type.hashCode(array2));
    }

    @Test
    public void testEqualsEqual() {
        char[] array1 = { 'a', 'b', 'c' };
        char[] array2 = { 'a', 'b', 'c' };
        assertTrue(type.equals(array1, array2));
    }

    @Test
    public void testEqualsDifferentLength() {
        char[] array1 = { 'a', 'b', 'c' };
        char[] array2 = { 'a', 'b' };
        assertFalse(type.equals(array1, array2));
    }

    @Test
    public void testEqualsDifferentContent() {
        char[] array1 = { 'a', 'b', 'c' };
        char[] array2 = { 'a', 'b', 'd' };
        assertFalse(type.equals(array1, array2));
    }

    @Test
    public void testEqualsOneNull() {
        assertFalse(type.equals(new char[] { 'a' }, null));
        assertFalse(type.equals(null, new char[] { 'a' }));
    }

    @Test
    public void testEqualsSame() {
        char[] array = { 'a', 'b', 'c' };
        assertTrue(type.equals(array, array));
    }

    @Test
    public void testToString() {
        char[] array = { 'a', 'b', 'c' };
        assertEquals("[a, b, c]", type.toString(array));
    }

    @Test
    public void testToStringNull() {
        assertEquals("null", type.toString(null));
    }

    @Test
    public void testToStringEmpty() {
        assertEquals("[]", type.toString(new char[0]));
    }

    @Test
    public void test_isPrimitiveArray() {
        assertTrue(type.isPrimitiveArray());
    }

    @Test
    public void testValueOfQuotedCommaElement() {
        final char[] chars = new char[] { ',' };

        assertArrayEquals(chars, type.valueOf(type.stringOf(chars)));
    }

    @Test
    public void testValueOfSerializedSpecialCharacters() throws IOException {
        final char[] chars = new char[] { '\r', '\t', '"', '\'', ' ', ',', ' ', ',' };
        final StringBuilder sb = new StringBuilder();

        type.appendTo(sb, chars);

        assertArrayEquals(chars, type.valueOf(type.stringOf(chars)));
        assertThrows(IllegalArgumentException.class, () -> type.valueOf(sb.toString()));
    }

    @Test
    public void reviewFixes20260906_stringOfEscapesNonAsciiAndSlashButNotDel() {
        // T7-06: what the javadoc now says: a backslash-u escape for everything outside U+0020..U+007F, \/ for the slash, DEL as-is
        final char[] array = { '\u00E9', '\u4E2D', '/', '~', '\u007F', '\u0080', ' ', '\u2028' };

        final String str = type.stringOf(array);

        assertEquals("['\\u00E9', '\\u4E2D', '\\/', '~', '\u007F', '\\u0080', ' ', '\\u2028']", str);
        assertArrayEquals(array, type.valueOf(str));
    }

    @Test
    public void reviewFixes20260906_stringOfRoundTripsOnPooledAndUnpooledBuilders() {
        // T7-08 / R-T03: the pooled StringBuilder is now recycled in a finally block; behaviour must be byte-identical
        final char[] small = { 'a', '\'', 'b' };
        assertEquals("['a', '\\'', 'b']", type.stringOf(small));

        for (int i = 0; i < 5; i++) {
            assertArrayEquals(small, type.valueOf(type.stringOf(small)));
        }

        final char[] large = new char[4000];

        for (int i = 0; i < large.length; i++) {
            large[i] = (char) ('a' + i % 26);
        }

        final String str = type.stringOf(large);
        assertEquals(2 + 3 * large.length + 2 * (large.length - 1), str.length());
        assertArrayEquals(large, type.valueOf(str));
    }

    @Test
    public void reviewFixes20260906_valueOfZeroLengthClobReturnsEmptyArrayAndFrees() throws SQLException {
        final Clob clob = mock(Clob.class);
        when(clob.length()).thenReturn(0L);

        final char[] result = type.valueOf(clob);

        assertEquals(0, result.length);
        verify(clob, never()).getSubString(1L, 0);
        verify(clob).free();

        // SerialClob rejects getSubString(1, 0) on a zero-length lob; the guard returns the empty array instead
        assertEquals(0, type.valueOf(new SerialClob(new char[0])).length);
        assertArrayEquals(new char[] { 'a', 'b' }, type.valueOf(new SerialClob(new char[] { 'a', 'b' })));
    }

    // ---- perf review 2026-09-26 G015 begin ----
    // G015-01: every char, alone and inside one array, serializes exactly as the escapeEcmaScript-per-char reference form
    @Test
    public void testStringOf_everyCharMatchesEscapeEcmaScriptForm() {
        final char[] all = new char[65536];
        final StringBuilder expected = new StringBuilder("[");

        for (int c = 0; c < 65536; c++) {
            all[c] = (char) c;
            final String escaped = com.landawn.abacus.util.EscapeUtil.escapeEcmaScript(String.valueOf((char) c));

            assertEquals("['" + escaped + "']", type.stringOf(new char[] { (char) c }), "char " + c);

            if (c > 0) {
                expected.append(", ");
            }

            expected.append('\'').append(escaped).append('\'');
        }

        expected.append(']');

        assertEquals(expected.toString(), type.stringOf(all));
        assertEquals("['a', '\\'', '\\\\', '\\/', '\\\"', ' ', '~', '\\n', '\\u0080', '\\u001F']",
                type.stringOf(new char[] { 'a', '\'', '\\', '/', '"', ' ', '~', '\n', (char) 0x80, (char) 0x1F }));
    }

    // G015-01: stringOf/valueOf round-trip every char; quoted single-char elements (incl. quotes and backslash) parse as before
    @Test
    public void testValueOf_quotedSingleCharElements() {
        final char[] all = new char[65536];

        for (int c = 0; c < 65536; c++) {
            all[c] = (char) c;
        }

        assertArrayEquals(all, type.valueOf(type.stringOf(all)));

        assertArrayEquals(new char[] { 'a', 'b', ' ', '/', 'x', 'z' }, type.valueOf("['a', \"b\", ' ', '/', x, 'z']"));
        assertArrayEquals(new char[] { '\\', '\'', 'A', '\n', '"' }, type.valueOf("['\\\\', '\\'', '\\u0041', '\\n', '\\\"']"));
        assertArrayEquals(new char[] { 'A', (char) 0 }, type.valueOf("['65', '']"));
        assertThrows(NumberFormatException.class, () -> type.valueOf("['ab']"));
    }
    // ---- perf review 2026-09-26 G015 end ----

    // 2026-10-05: the compact JSON text form. A bare null is the NUL default; quoted content is decoded exactly once.
    @Test
    public void compactJsonTextForm20261005() {
        assertArrayEquals(new char[] { '1', '\0', 'A', 'b', '3' }, type.valueOf("[\"1\", null, \"65\", 'b', \"\\u0033\"]"));
        assertArrayEquals(new char[] { '\0', '\0' }, type.valueOf("[null,null]"));
        assertThrows(NumberFormatException.class, () -> type.valueOf("[\"null\"]"));
    }

    // ---- deep review 2026-11-02b G018 begin ----
    // G018-01: pins stringOf for chars above U+007F (each char escaped alone, four upper-case hex digits) next to the
    // verbatim/escaped ASCII branches, and the round trip of the same arrays.
    @Test
    public void testStringOf_charsAboveAsciiUseUpperCaseUnicodeEscape_r116() {
        assertEquals("['\\u0080']", type.stringOf(new char[] { (char) 0x80 }));
        assertEquals("['\\u00E9', '\\u00FF', '\\u0100', '\\u0ABC', '\\u4E2D']",
                type.stringOf(new char[] { (char) 0xE9, (char) 0xFF, (char) 0x100, (char) 0xABC, (char) 0x4E2D }));
        // a surrogate pair is written as two separately escaped elements; lone halves and U+FFFF likewise
        assertEquals("['\\uD83D', '\\uDE00', '\\uDBFF', '\\uDC00', '\\uFFFF']",
                type.stringOf(new char[] { (char) 0xD83D, (char) 0xDE00, (char) 0xDBFF, (char) 0xDC00, (char) 0xFFFF }));

        final char del = (char) 0x7F;
        final char[] mixed = { del, 'a', '\'', '/', '\n', (char) 0x1F, (char) 0xE9, (char) 0x7FF, (char) 0x800, '"', '\\' };
        assertEquals("['" + del + "', 'a', '\\'', '\\/', '\\n', '\\u001F', '\\u00E9', '\\u07FF', '\\u0800', '\\\"', '\\\\']", type.stringOf(mixed));

        final StringBuilder reference = new StringBuilder("[");

        for (int i = 0; i < mixed.length; i++) {
            reference.append(i == 0 ? "'" : ", '").append(com.landawn.abacus.util.EscapeUtil.escapeEcmaScript(String.valueOf(mixed[i]))).append('\'');
        }

        assertEquals(reference.append(']').toString(), type.stringOf(mixed));
        assertArrayEquals(mixed, type.valueOf(type.stringOf(mixed)));

        final char[] cjk = new char[300];

        for (int i = 0; i < cjk.length; i++) {
            cjk[i] = (char) (0x4E00 + i * 97);
        }

        assertArrayEquals(cjk, type.valueOf(type.stringOf(cjk)));
        assertEquals(cjk.length * 10, type.stringOf(cjk).length());
    }
    // ---- deep review 2026-11-02b G018 end ----

    private final Type<char[]> charsType = Type.of(char[].class);

    @Test
    public void testClobTooLargeWithFreeSqlFailureSuppressed() throws Exception {
        final Clob clob = mock(Clob.class);
        when(clob.length()).thenReturn(Integer.MAX_VALUE + 1L);
        doThrow(new SQLException("free")).when(clob).free();
        final UnsupportedOperationException ex = assertThrows(UnsupportedOperationException.class, () -> charsType.valueOf(clob));
        assertEquals(1, ex.getSuppressed().length);
        assertTrue(ex.getSuppressed()[0] instanceof UncheckedSQLException);
    }

    @Test
    public void testClobFreeSqlFailureWithoutPrimary() throws Exception {
        final Clob clob = mock(Clob.class);
        when(clob.length()).thenReturn(0L);
        doThrow(new SQLException("free")).when(clob).free();
        assertThrows(UncheckedSQLException.class, () -> charsType.valueOf(clob));
    }

    @Test
    public void testClobFreeRuntimeFailureWithoutPrimary() throws Exception {
        final Clob clob = mock(Clob.class);
        when(clob.length()).thenReturn(2L);
        when(clob.getSubString(1, 2)).thenReturn("ab");
        final IllegalStateException freeFailure = new IllegalStateException("free");
        doThrow(freeFailure).when(clob).free();
        assertSame(freeFailure, assertThrows(IllegalStateException.class, () -> charsType.valueOf(clob)));
    }

    @Test
    public void testSerializeToNonJsonNonXmlWritersUsesStringOf() throws IOException {
        final char[] chars = new char[] { 'a', ',', '\'', '\n' };
        final com.landawn.abacus.parser.JsonSerConfig quotedConfig = com.landawn.abacus.parser.JsonSerConfig.create().setCharQuotation('"');

        final com.landawn.abacus.util.BufferedCsvWriter csvWriter = com.landawn.abacus.util.Objectory.createBufferedCsvWriter();
        try {
            type.serializeTo(csvWriter, chars, null);
            assertEquals("['a', ',', '\\'', '\\n']", csvWriter.toString());
        } finally {
            com.landawn.abacus.util.Objectory.recycle(csvWriter);
        }

        final com.landawn.abacus.util.BufferedCsvWriter csvWriterWithConfig = com.landawn.abacus.util.Objectory.createBufferedCsvWriter();
        try {
            // Non-JSON writers ignore charQuotation and write stringOf(x) through writeCharacter.
            type.serializeTo(csvWriterWithConfig, chars, quotedConfig);
            assertEquals("['a', ',', '\\'', '\\n']", csvWriterWithConfig.toString());
        } finally {
            com.landawn.abacus.util.Objectory.recycle(csvWriterWithConfig);
        }

        final char[] withDoubleQuote = new char[] { 'a', '"' };
        final com.landawn.abacus.util.BufferedCsvWriter actualCsv = com.landawn.abacus.util.Objectory.createBufferedCsvWriter();
        final com.landawn.abacus.util.BufferedCsvWriter expectedCsv = com.landawn.abacus.util.Objectory.createBufferedCsvWriter();
        try {
            type.serializeTo(actualCsv, withDoubleQuote, quotedConfig);
            expectedCsv.writeCharacter(type.stringOf(withDoubleQuote));
            assertEquals(expectedCsv.toString(), actualCsv.toString());
        } finally {
            com.landawn.abacus.util.Objectory.recycle(actualCsv);
            com.landawn.abacus.util.Objectory.recycle(expectedCsv);
        }

        final com.landawn.abacus.util.BufferedCsvWriter nullCsv = com.landawn.abacus.util.Objectory.createBufferedCsvWriter();
        try {
            type.serializeTo(nullCsv, null, quotedConfig);
            assertEquals("null", nullCsv.toString());
        } finally {
            com.landawn.abacus.util.Objectory.recycle(nullCsv);
        }

        final com.landawn.abacus.util.BufferedCsvWriter emptyCsv = com.landawn.abacus.util.Objectory.createBufferedCsvWriter();
        try {
            type.serializeTo(emptyCsv, new char[0], quotedConfig);
            assertEquals("[]", emptyCsv.toString());
        } finally {
            com.landawn.abacus.util.Objectory.recycle(emptyCsv);
        }
    }

    @Test
    public void testClobNegativeLengthAndStringOfEscapes() throws Exception {
        final Clob clob = mock(Clob.class);
        when(clob.length()).thenReturn(-3L);
        assertThrows(com.landawn.abacus.exception.UncheckedSQLException.class, () -> charsType.valueOf(clob));
        verify(clob).free();

        final char[] special = new char[] { '\0', '\b', '\t', '\n', '\f', '\r', '\'', '\\', '\u001f', 'a', '\u00e9' };
        final String encoded = type.stringOf(special);
        assertEquals("['\\u0000', '\\b', '\\t', '\\n', '\\f', '\\r', '\\'', '\\\\', '\\u001F', 'a', '\\u00E9']", encoded);
        assertArrayEquals(special, type.valueOf(encoded));
    }
}
