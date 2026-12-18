package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.parser.XmlSerConfig;
import com.landawn.abacus.util.BufferedCsvWriter;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.BufferedXmlWriter;
import com.landawn.abacus.util.CharacterWriter;
import com.landawn.abacus.util.Objectory;

public class LongArrayTypeTest extends TestBase {

    private LongArrayType longArrayType;
    private CharacterWriter characterWriter;

    @BeforeEach
    public void setUp() {
        longArrayType = (LongArrayType) createType("Long[]");
        characterWriter = createCharacterWriter();
    }

    @Test
    public void testStringOf_Null() {
        assertNull(longArrayType.stringOf(null));
    }

    @Test
    public void testStringOf_EmptyArray() {
        Long[] arr = new Long[0];
        assertEquals("[]", longArrayType.stringOf(arr));
    }

    @Test
    public void testStringOf_SingleElement() {
        Long[] arr = { 42L };
        assertEquals("[42]", longArrayType.stringOf(arr));
    }

    @Test
    public void testStringOf_MultipleElements() {
        Long[] arr = { 1L, 2L, 3L };
        assertEquals("[1, 2, 3]", longArrayType.stringOf(arr));
    }

    @Test
    public void testStringOf_WithNullElements() {
        Long[] arr = { 1L, null, 3L };
        assertEquals("[1, null, 3]", longArrayType.stringOf(arr));
    }

    @Test
    public void testStringOf_AllNullElements() {
        Long[] arr = { null, null, null };
        assertEquals("[null, null, null]", longArrayType.stringOf(arr));
    }

    @Test
    public void testValueOf_Null() {
        assertNull(longArrayType.valueOf(null));
    }

    @Test
    public void testValueOf_EmptyString() {
        Long[] result = longArrayType.valueOf("");
        assertNull(result);
    }

    @Test
    public void testValueOf_EmptyArray() {
        Long[] result = longArrayType.valueOf("[]");
        assertNotNull(result);
        assertEquals(0, result.length);
    }

    @Test
    public void testValueOf_SingleElement() {
        Long[] result = longArrayType.valueOf("[42]");
        assertNotNull(result);
        assertEquals(1, result.length);
        assertEquals(42L, result[0]);
    }

    @Test
    public void testValueOf_MultipleElements() {
        Long[] result = longArrayType.valueOf("[1,2,3]");
        assertNotNull(result);
        assertEquals(3, result.length);
        assertEquals(1L, result[0]);
        assertEquals(2L, result[1]);
        assertEquals(3L, result[2]);
    }

    @Test
    public void testValueOf_WithNullElements() {
        Long[] result = longArrayType.valueOf("[1,null,3]");
        assertNotNull(result);
        assertEquals(3, result.length);
        assertEquals(1L, result[0]);
        assertNull(result[1]);
        assertEquals(3L, result[2]);
    }

    @Test
    public void testValueOf_NegativeNumbers() {
        Long[] result = longArrayType.valueOf("[-1,-2,-3]");
        assertNotNull(result);
        assertEquals(3, result.length);
        assertEquals(-1L, result[0]);
        assertEquals(-2L, result[1]);
        assertEquals(-3L, result[2]);
    }

    @Test
    public void testAppendTo_Null() throws IOException {
        StringBuilder sb = new StringBuilder();
        longArrayType.appendTo(sb, null);
        assertEquals("null", sb.toString());
    }

    @Test
    public void testAppendTo_EmptyArray() throws IOException {
        StringBuilder sb = new StringBuilder();
        Long[] arr = new Long[0];
        longArrayType.appendTo(sb, arr);
        assertEquals("[]", sb.toString());
    }

    @Test
    public void testAppendTo_SingleElement() throws IOException {
        StringBuilder sb = new StringBuilder();
        Long[] arr = { 42L };
        longArrayType.appendTo(sb, arr);
        assertEquals("[42]", sb.toString());
    }

    @Test
    public void testAppendTo_MultipleElements() throws IOException {
        StringBuilder sb = new StringBuilder();
        Long[] arr = { 1L, 2L, 3L };
        longArrayType.appendTo(sb, arr);
        assertEquals("[1, 2, 3]", sb.toString());
    }

    @Test
    public void testAppendTo_WithNullElements() throws IOException {
        StringBuilder sb = new StringBuilder();
        Long[] arr = { 1L, null, 3L };
        longArrayType.appendTo(sb, arr);
        assertEquals("[1, null, 3]", sb.toString());
    }

    @Test
    public void testSerializeTo_Null() throws IOException {
        longArrayType.serializeTo(characterWriter, null, null);
        verify(characterWriter).write(any(char[].class));
    }

    @Test
    public void testSerializeTo_EmptyArray() throws IOException {
        Long[] arr = new Long[0];
        longArrayType.serializeTo(characterWriter, arr, null);
        verify(characterWriter).write('[');
        verify(characterWriter).write(']');
    }

    @Test
    public void testSerializeTo_SingleElement() throws IOException {
        Long[] arr = { 42L };
        longArrayType.serializeTo(characterWriter, arr, null);
        verify(characterWriter).write('[');
        verify(characterWriter).write(42L);
        verify(characterWriter).write(']');
    }

    @Test
    public void testSerializeTo_MultipleElements() throws IOException {
        Long[] arr = { 1L, 2L, 3L };
        longArrayType.serializeTo(characterWriter, arr, null);
        verify(characterWriter).write('[');
        verify(characterWriter).write(1L);
        verify(characterWriter, times(2)).write(", ");
        verify(characterWriter).write(2L);
        verify(characterWriter).write(3L);
        verify(characterWriter).write(']');
    }

    @Test
    public void testSerializeTo_WithNullElements() throws IOException {
        Long[] arr = { 1L, null, 3L };
        longArrayType.serializeTo(characterWriter, arr, null);
        verify(characterWriter).write('[');
        verify(characterWriter).write(1L);
        verify(characterWriter, times(2)).write(", ");
        verify(characterWriter).write(any(char[].class));
        verify(characterWriter).write(3L);
        verify(characterWriter).write(']');
    }

    @Test
    public void testSerializeTo_WithConfig() throws IOException {
        Long[] arr = { 1L, 2L, 3L };
        JsonXmlSerConfig<?> config = mock(JsonXmlSerConfig.class);

        longArrayType.serializeTo(characterWriter, arr, config);
        verify(characterWriter).write('[');
        verify(characterWriter).write(1L);
        verify(characterWriter, times(2)).write(", ");
        verify(characterWriter).write(2L);
        verify(characterWriter).write(3L);
        verify(characterWriter).write(']');
    }

    @Test
    public void testSerializeToHonorsWriteLongAsString() throws IOException {
        BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();

        try {
            longArrayType.serializeTo(writer, new Long[] { 9007199254740993L }, JsonSerConfig.create().setWriteLongAsString(true));
            assertEquals("[\"9007199254740993\"]", writer.toString());
        } finally {
            Objectory.recycle(writer);
        }
    }

    @Test
    public void reviewFixes20260906_valueOfExceptionTypesForOverflowEmptyAndInvalidElements() {
        assertArrayEquals(new Long[] { Long.MAX_VALUE, null, Long.MIN_VALUE }, longArrayType.valueOf("[9223372036854775807, null, -9223372036854775808]"));

        // one past the range is ArithmeticException (not NumberFormatException, which is what the javadoc used to claim)
        assertThrows(ArithmeticException.class, () -> longArrayType.valueOf("[9223372036854775808]"));
        assertThrows(ArithmeticException.class, () -> longArrayType.valueOf("[-9223372036854775809]"));
        assertThrows(ArithmeticException.class, () -> longArrayType.valueOf("[null, 9223372036854775808]"));

        // an empty / whitespace-only element is IllegalArgumentException from split (exact class, not a subclass)
        assertEquals(IllegalArgumentException.class, assertThrows(IllegalArgumentException.class, () -> longArrayType.valueOf("[1,,2]")).getClass());
        assertEquals(IllegalArgumentException.class, assertThrows(IllegalArgumentException.class, () -> longArrayType.valueOf("[1, ]")).getClass());

        assertThrows(NumberFormatException.class, () -> longArrayType.valueOf("[x]"));
        assertThrows(NumberFormatException.class, () -> longArrayType.valueOf("[NULL]"));
    }

    // ---- deep review 2026-09-25 G014 begin ----

    // G014-04: valueOf rejected the quoted elements its own serializeTo writes under writeLongAsString.
    @Test
    public void testValueOf_quotedElementsFromWriteLongAsString() throws IOException {
        final Long[] array = { 9007199254740993L, null, -3L };
        final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();
        String text = null;

        try {
            longArrayType.serializeTo(writer, array, JsonSerConfig.create().setWriteLongAsString(true));
            text = writer.toString();
        } finally {
            Objectory.recycle(writer);
        }

        assertEquals("[\"9007199254740993\", null, \"-3\"]", text);
        assertArrayEquals(array, longArrayType.valueOf(text));
        assertArrayEquals(new Long[] { 1L, null }, longArrayType.valueOf("[\"1\", null]"));
        assertArrayEquals(new Long[] { 1L, 2L }, longArrayType.valueOf("['1', 2]"));

        // null handling is unchanged: only the bare literal is a null element; empty or quoted null still fail
        assertThrows(NumberFormatException.class, () -> longArrayType.valueOf("[\"\"]"));
        assertThrows(NumberFormatException.class, () -> longArrayType.valueOf("[\"null\"]"));
        assertThrows(NumberFormatException.class, () -> longArrayType.valueOf("[\"1']"));
    }

    // ---- deep review 2026-09-25 G014 end ----

    @Test
    public void escapesEachValueWithTheSameQuotation() throws IOException {
        final JsonXmlSerConfig<?> config = mock(JsonXmlSerConfig.class);
        when(config.isWriteLongAsString()).thenReturn(true);
        when(config.getStringQuotation()).thenReturn('"', (char) 0);

        final BufferedXmlWriter xml = Objectory.createBufferedXmlWriter();
        try {
            longArrayType.serializeTo(xml, new Long[] { 17L, null, -42L }, config);
            assertEquals("[&quot;17&quot;, null, &quot;-42&quot;]", xml.toString());
        } finally {
            Objectory.recycle(xml);
        }
    }

    @Test
    public void testSerializeTo_escapeQuotationOnNonJsonWriters() throws IOException {
        final Long[] arrayWithNull = { 123L, null, -456L };

        // XML writer with double-quote stringQuotation and writeLongAsString=true
        final BufferedXmlWriter xmlDoubleQuote = Objectory.createBufferedXmlWriter();
        try {
            longArrayType.serializeTo(xmlDoubleQuote, arrayWithNull, XmlSerConfig.create().setWriteLongAsString(true).setStringQuotation('"'));
            assertEquals("[&quot;123&quot;, null, &quot;-456&quot;]", xmlDoubleQuote.toString());
        } finally {
            Objectory.recycle(xmlDoubleQuote);
        }

        // XML writer with single-quote stringQuotation and writeNullNumberAsZero=true
        final BufferedXmlWriter xmlSingleQuoteZero = Objectory.createBufferedXmlWriter();
        try {
            longArrayType.serializeTo(xmlSingleQuoteZero, arrayWithNull,
                    XmlSerConfig.create().setWriteLongAsString(true).setStringQuotation('\'').setWriteNullNumberAsZero(true));
            assertEquals("[&apos;123&apos;, &apos;0&apos;, &apos;-456&apos;]", xmlSingleQuoteZero.toString());
        } finally {
            Objectory.recycle(xmlSingleQuoteZero);
        }

        // XML writer with default stringQuotation=0 does not enter escapeQuotation branch
        final BufferedXmlWriter xmlNoQuote = Objectory.createBufferedXmlWriter();
        try {
            longArrayType.serializeTo(xmlNoQuote, arrayWithNull, XmlSerConfig.create().setWriteLongAsString(true));
            assertEquals("[123, null, -456]", xmlNoQuote.toString());
        } finally {
            Objectory.recycle(xmlNoQuote);
        }

        // CSV writer with writeLongAsString=true and double-quote escapes quotes as ""
        final BufferedCsvWriter csvWriter = Objectory.createBufferedCsvWriter();
        try {
            longArrayType.serializeTo(csvWriter, arrayWithNull, JsonSerConfig.create().setWriteLongAsString(true).setStringQuotation('"'));
            assertEquals("[\"\"123\"\", null, \"\"-456\"\"]", csvWriter.toString());
        } finally {
            Objectory.recycle(csvWriter);
        }

        // CSV writer with writeNullNumberAsZero=true
        final BufferedCsvWriter csvZeroWriter = Objectory.createBufferedCsvWriter();
        try {
            longArrayType.serializeTo(csvZeroWriter, arrayWithNull,
                    JsonSerConfig.create().setWriteLongAsString(true).setStringQuotation('"').setWriteNullNumberAsZero(true));
            assertEquals("[\"\"123\"\", \"\"0\"\", \"\"-456\"\"]", csvZeroWriter.toString());
        } finally {
            Objectory.recycle(csvZeroWriter);
        }

        // JSON writer keeps raw unescaped quotes (does not enter escapeQuotation branch)
        final BufferedJsonWriter jsonWriter = Objectory.createBufferedJsonWriter();
        try {
            longArrayType.serializeTo(jsonWriter, arrayWithNull, JsonSerConfig.create().setWriteLongAsString(true).setWriteNullNumberAsZero(true));
            assertEquals("[\"123\", \"0\", \"-456\"]", jsonWriter.toString());
        } finally {
            Objectory.recycle(jsonWriter);
        }

        final StringBuilder sb = new StringBuilder();
        longArrayType.appendTo(sb, arrayWithNull);
        assertEquals("[123, null, -456]", sb.toString());

        final StringBuffer sbuf = new StringBuffer();
        longArrayType.appendTo(sbuf, arrayWithNull);
        assertEquals("[123, null, -456]", sbuf.toString());

        final BufferedJsonWriter appendJsonWriter = Objectory.createBufferedJsonWriter();
        try {
            longArrayType.appendTo(appendJsonWriter, arrayWithNull);
            assertEquals("[123, null, -456]", appendJsonWriter.toString());
        } finally {
            Objectory.recycle(appendJsonWriter);
        }
    }
}
