package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;

import java.io.IOException;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.parser.JsonXmlSerConfig;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.CharacterWriter;

public class PrimitiveLongArrayTypeTest extends TestBase {

    private final PrimitiveLongArrayType type = new PrimitiveLongArrayType();

    @Test
    public void test_clazz() {
        assertEquals(long[].class, type.javaType());
    }

    @Test
    public void testGetElementType() {
        Type<Long> elementType = type.elementType();
        assertNotNull(elementType);
    }

    @Test
    public void test_stringOf() {
        long[] arr = new long[] { 1L, 2L };
        String result = type.stringOf(arr);
        assertNotNull(result);

        assertNull(type.stringOf(null));
    }

    @Test
    public void testStringOfEmptyArray() {
        long[] empty = new long[0];
        assertEquals("[]", type.stringOf(empty));
    }

    @Test
    public void testStringOfNonEmptyArray() {
        long[] array = { 1L, 2L, 3L };
        assertEquals("[1, 2, 3]", type.stringOf(array));
    }

    @Test
    public void testStringOfSingleElement() {
        long[] array = { 42L };
        assertEquals("[42]", type.stringOf(array));
    }

    @Test
    public void test_valueOf_String() {
        long[] result = type.valueOf("[1, 2]");
        assertNotNull(result);

        assertNull(type.valueOf((String) null));
    }

    @Test
    public void testValueOfEmptyString() {
        long[] result = type.valueOf("");
        assertNull(result);
    }

    @Test
    public void testValueOfEmptyArray() {
        long[] result = type.valueOf("[]");
        assertNotNull(result);
        assertEquals(0, result.length);
    }

    @Test
    public void testValueOfNonEmptyArray() {
        long[] result = type.valueOf("[1, 2, 3]");
        assertNotNull(result);
        assertArrayEquals(new long[] { 1L, 2L, 3L }, result);
    }

    @Test
    public void testValueOfSingleElement() {
        long[] result = type.valueOf("[42]");
        assertNotNull(result);
        assertArrayEquals(new long[] { 42L }, result);
    }

    @Test
    public void test_appendTo() throws IOException {
        StringWriter sw = new StringWriter();

        long[] arr = new long[] { 1L, 2L };
        type.appendTo(sw, arr);
        assertNotNull(sw.toString());

        sw = new StringWriter();
        type.appendTo(sw, null);
        assertEquals("null", sw.toString());
    }

    @Test
    public void testAppendToEmptyArray() throws IOException {
        StringBuilder sb = new StringBuilder();
        type.appendTo(sb, new long[0]);
        assertEquals("[]", sb.toString());
    }

    @Test
    public void testAppendToNonEmptyArray() throws IOException {
        StringBuilder sb = new StringBuilder();
        type.appendTo(sb, new long[] { 1L, 2L, 3L });
        assertEquals("[1, 2, 3]", sb.toString());
    }

    @Test
    public void test_serializeTo() throws IOException {
        CharacterWriter writer = mock(BufferedJsonWriter.class);
        JsonXmlSerConfig<?> config = mock(JsonXmlSerConfig.class);

        long[] arr = new long[] { 1L, 2L };
        type.serializeTo(writer, arr, config);
        verify(writer).write(1L);
        verify(writer).write(2L);

        reset(writer);
        type.serializeTo(writer, null, config);
        verify(writer).write(NULL_CHAR_ARRAY);
    }

    @Test
    public void testSerializeToEmptyArray() throws IOException {
        CharacterWriter writer = createCharacterWriter();
        type.serializeTo(writer, new long[0], null);
        verify(writer).write('[');
        verify(writer).write(']');
    }

    @Test
    public void testSerializeToNonEmptyArray() throws IOException {
        CharacterWriter writer = createCharacterWriter();
        type.serializeTo(writer, new long[] { 1L, 2L }, null);
        verify(writer).write('[');
        verify(writer).write(1L);
        verify(writer).write(new char[] { ',', ' ' });
        verify(writer).write(2L);
        verify(writer).write(']');
    }

    @Test
    public void testSerializeToHonorsWriteLongAsString() throws IOException {
        BufferedJsonWriter writer = com.landawn.abacus.util.Objectory.createBufferedJsonWriter();

        try {
            type.serializeTo(writer, new long[] { 9007199254740993L }, com.landawn.abacus.parser.JsonSerConfig.create().setWriteLongAsString(true));
            assertEquals("[\"9007199254740993\"]", writer.toString());
        } finally {
            com.landawn.abacus.util.Objectory.recycle(writer);
        }
    }

    @Test
    public void testCollection2ArrayEmpty() {
        Collection<Long> collection = new ArrayList<>();
        long[] result = type.collectionToArray(collection);
        assertNotNull(result);
        assertEquals(0, result.length);
    }

    @Test
    public void testCollection2ArrayNonEmpty() {
        Collection<Long> collection = Arrays.asList(1L, 2L, 3L);
        long[] result = type.collectionToArray(collection);
        assertArrayEquals(new long[] { 1L, 2L, 3L }, result);
    }

    @Test
    public void testArray2CollectionNull() {
        List<Long> output = new ArrayList<>();
        type.arrayToCollection(null, output);
        assertTrue(output.isEmpty());
    }

    @Test
    public void testArray2CollectionEmpty() {
        List<Long> output = new ArrayList<>();
        type.arrayToCollection(new long[0], output);
        assertTrue(output.isEmpty());
    }

    @Test
    public void testArray2CollectionNonEmpty() {
        List<Long> output = new ArrayList<>();
        type.arrayToCollection(new long[] { 1L, 2L, 3L }, output);
        assertEquals(3, output.size());
        assertEquals(Long.valueOf(1L), output.get(0));
        assertEquals(Long.valueOf(2L), output.get(1));
        assertEquals(Long.valueOf(3L), output.get(2));
    }

    @Test
    public void testHashCode() {
        long[] array1 = { 1L, 2L, 3L };
        long[] array2 = { 1L, 2L, 3L };
        assertEquals(type.hashCode(array1), type.hashCode(array2));
    }

    @Test
    public void testHashCodeDifferent() {
        long[] array1 = { 1L, 2L, 3L };
        long[] array2 = { 1L, 2L, 4L };
        assertNotEquals(type.hashCode(array1), type.hashCode(array2));
    }

    @Test
    public void testEqualsEqual() {
        long[] array1 = { 1L, 2L, 3L };
        long[] array2 = { 1L, 2L, 3L };
        assertTrue(type.equals(array1, array2));
    }

    @Test
    public void testEqualsDifferentLength() {
        long[] array1 = { 1L, 2L, 3L };
        long[] array2 = { 1L, 2L };
        assertFalse(type.equals(array1, array2));
    }

    @Test
    public void testEqualsDifferentContent() {
        long[] array1 = { 1L, 2L, 3L };
        long[] array2 = { 1L, 2L, 4L };
        assertFalse(type.equals(array1, array2));
    }

    @Test
    public void testEqualsOneNull() {
        assertFalse(type.equals(new long[] { 1L }, null));
        assertFalse(type.equals(null, new long[] { 1L }));
    }

    @Test
    public void testEqualsSame() {
        long[] array = { 1L, 2L, 3L };
        assertTrue(type.equals(array, array));
    }

    @Test
    public void test_isPrimitiveArray() {
        assertTrue(type.isPrimitiveArray());
    }

    @Test
    public void reviewFixes20260906_valueOfExceptionTypesForOverflowEmptyAndInvalidElements() {
        assertArrayEquals(new long[] { Long.MAX_VALUE, Long.MIN_VALUE, 0L }, type.valueOf("[9223372036854775807, -9223372036854775808, 0]"));

        // one past the range is ArithmeticException (not NumberFormatException, which is what the javadoc used to claim)
        assertThrows(ArithmeticException.class, () -> type.valueOf("[9223372036854775808]"));
        assertThrows(ArithmeticException.class, () -> type.valueOf("[-9223372036854775809]"));
        assertThrows(ArithmeticException.class, () -> type.valueOf("[1, 9223372036854775808]"));

        // an empty / whitespace-only element is IllegalArgumentException from split (exact class, not a subclass)
        assertEquals(IllegalArgumentException.class, assertThrows(IllegalArgumentException.class, () -> type.valueOf("[1,,2]")).getClass());
        assertEquals(IllegalArgumentException.class, assertThrows(IllegalArgumentException.class, () -> type.valueOf("[1, ]")).getClass());

        assertThrows(NumberFormatException.class, () -> type.valueOf("[x]"));
        // 2026-10-05: the unquoted literal null is the element default, as the JSON parser reads a primitive array
        assertArrayEquals(new long[] { 1L, 0L }, type.valueOf("[1, null]"));
    }

    // ---- deep review 2026-09-25 G016 begin ----
    // G016-01: valueOf must read back the quoted elements serializeTo writes under writeLongAsString.
    @Test
    public void testValueOf_quotedElementsFromWriteLongAsString() throws IOException {
        final com.landawn.abacus.parser.JsonSerConfig config = com.landawn.abacus.parser.JsonSerConfig.create().setWriteLongAsString(true);
        final BufferedJsonWriter writer = com.landawn.abacus.util.Objectory.createBufferedJsonWriter();
        final String serialized;

        try {
            type.serializeTo(writer, new long[] { 9007199254740993L, -2L }, config);
            serialized = writer.toString();
        } finally {
            com.landawn.abacus.util.Objectory.recycle(writer);
        }

        assertEquals("[\"9007199254740993\", \"-2\"]", serialized);
        assertArrayEquals(new long[] { 9007199254740993L, -2L }, type.valueOf(serialized));
        assertArrayEquals(new long[] { 1L, 2L, 3L }, type.valueOf("['1', \"2\", 3]"));
        // an empty quoted element is still malformed (it must not silently become 0)
        assertThrows(NumberFormatException.class, () -> type.valueOf("[\"\"]"));
        assertThrows(NumberFormatException.class, () -> type.valueOf("[\"x\"]"));
    }
    // ---- deep review 2026-09-25 G016 end ----

    // 2026-10-05: the compact JSON text form. Quoted content is decoded exactly once, a bare null is the element default,
    // and an empty or textual quoted element is still malformed.
    @Test
    public void compactJsonTextForm20261005() {
        assertArrayEquals(new long[] { 1L, -2L, 0L, 3L }, type.valueOf("[\"1\", '-2', null, \"\\u0033\"]"));
        assertArrayEquals(new long[] { 0L, 0L }, type.valueOf("[null,null]"));
        assertThrows(NumberFormatException.class, () -> type.valueOf("[\"\"]"));
        assertThrows(NumberFormatException.class, () -> type.valueOf("[\"null\"]"));
        assertThrows(NumberFormatException.class, () -> type.valueOf("[\"\\\\u0031\"]"));
        assertEquals(IllegalArgumentException.class, assertThrows(IllegalArgumentException.class, () -> type.valueOf("[1,,2]")).getClass());
    }

    @Test
    public void testValueOfObjectClonesLongArrayAndHandlesNullAndFallback() {
        assertNull(type.valueOf((Object) null));

        final long[] source = new long[] { 10L, 20L, 30L };
        final long[] cloned = type.valueOf((Object) source);
        assertArrayEquals(source, cloned);
        assertNotSame(source, cloned);

        source[0] = 999L;
        assertEquals(10L, cloned[0]);

        final long[] empty = new long[0];
        final long[] emptyClone = type.valueOf((Object) empty);
        assertArrayEquals(empty, emptyClone);
        assertNotSame(empty, emptyClone);

        assertArrayEquals(new long[] { 1L, 2L }, type.valueOf((Object) "[1, 2]"));
        assertArrayEquals(new long[] { 3L, 4L }, type.valueOf((Object) new Long[] { 3L, 4L }));
    }

    @Test
    public void testSerializeToNonJsonWritersEscapesQuotationWhenWriteLongAsString() throws IOException {
        final long[] values = new long[] { 9007199254740993L, -2L };
        final com.landawn.abacus.parser.JsonSerConfig doubleQuoteConfig = com.landawn.abacus.parser.JsonSerConfig.create().setWriteLongAsString(true);
        final com.landawn.abacus.parser.JsonSerConfig singleQuoteConfig = com.landawn.abacus.parser.JsonSerConfig.create()
                .setWriteLongAsString(true)
                .setStringQuotation('\'');

        final com.landawn.abacus.util.BufferedXmlWriter xmlDouble = com.landawn.abacus.util.Objectory.createBufferedXmlWriter();
        try {
            type.serializeTo(xmlDouble, values, doubleQuoteConfig);
            assertEquals("[&quot;9007199254740993&quot;, &quot;-2&quot;]", xmlDouble.toString());
        } finally {
            com.landawn.abacus.util.Objectory.recycle(xmlDouble);
        }

        final com.landawn.abacus.util.BufferedXmlWriter xmlSingle = com.landawn.abacus.util.Objectory.createBufferedXmlWriter();
        try {
            type.serializeTo(xmlSingle, values, singleQuoteConfig);
            assertEquals("[&apos;9007199254740993&apos;, &apos;-2&apos;]", xmlSingle.toString());
        } finally {
            com.landawn.abacus.util.Objectory.recycle(xmlSingle);
        }

        final com.landawn.abacus.util.BufferedXmlWriter xmlDefaultZero = com.landawn.abacus.util.Objectory.createBufferedXmlWriter();
        try {
            type.serializeTo(xmlDefaultZero, values, new com.landawn.abacus.parser.XmlSerConfig().setWriteLongAsString(true));
            assertEquals("[9007199254740993, -2]", xmlDefaultZero.toString());
        } finally {
            com.landawn.abacus.util.Objectory.recycle(xmlDefaultZero);
        }

        final com.landawn.abacus.util.BufferedCsvWriter csvDouble = com.landawn.abacus.util.Objectory.createBufferedCsvWriter();
        final com.landawn.abacus.util.BufferedCsvWriter csvQuoteProbe = com.landawn.abacus.util.Objectory.createBufferedCsvWriter();
        try {
            type.serializeTo(csvDouble, values, doubleQuoteConfig);
            csvQuoteProbe.writeCharacter('"');
            final String escapedQuote = csvQuoteProbe.toString();
            assertEquals("[" + escapedQuote + "9007199254740993" + escapedQuote + ", " + escapedQuote + "-2" + escapedQuote + "]", csvDouble.toString());
        } finally {
            com.landawn.abacus.util.Objectory.recycle(csvDouble);
            com.landawn.abacus.util.Objectory.recycle(csvQuoteProbe);
        }

        final com.landawn.abacus.util.BufferedCsvWriter csvSingle = com.landawn.abacus.util.Objectory.createBufferedCsvWriter();
        try {
            type.serializeTo(csvSingle, values, singleQuoteConfig);
            assertEquals("['9007199254740993', '-2']", csvSingle.toString());
        } finally {
            com.landawn.abacus.util.Objectory.recycle(csvSingle);
        }
    }
}
