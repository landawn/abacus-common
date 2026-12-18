package com.landawn.abacus.type;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.Writer;
import java.util.Arrays;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.parser.XmlSerConfig;
import com.landawn.abacus.util.BufferedCsvWriter;
import com.landawn.abacus.util.BufferedJsonWriter;
import com.landawn.abacus.util.BufferedXmlWriter;
import com.landawn.abacus.util.CharList;
import com.landawn.abacus.util.CsvUtil;
import com.landawn.abacus.util.IntList;
import com.landawn.abacus.util.Objectory;

public class AbstractPrimitiveListTypeTest extends TestBase {

    private Type<IntList> intListType;

    @BeforeEach
    public void setUp() {
        intListType = createType("IntList");
    }

    @Test
    public void testIsPrimitiveList() {
        assertTrue(intListType.isPrimitiveList());
    }

    @Test
    public void characterArraysAndListsPreserveEscapesAcrossOutputBuffers() throws IOException {
        final char[] symbols = { '\'', '"', '/', '\\', '<', '&', '>', '\n', '\t', 'a', ',', ']', 0, 0x7f, 0x80, 0xd800, 0xdfff, 0xffff };

        for (final int length : new int[] { 0, 1, 2, 3, 12, 127, 128, 129, 4097 }) {
            final char[] values = new char[length];
            final Character[] boxed = new Character[length];

            for (int i = 0; i < length; i++) {
                values[i] = symbols[i % symbols.length];
                boxed[i] = i % 11 == 0 ? null : values[i];
            }

            final char[] backing = Arrays.copyOf(values, length + 1);
            backing[length] = '!';
            assertEscapedText(Type.of(char[].class), values);
            assertEscapedText(Type.of(Character[].class), boxed);
            assertEscapedText(Type.of(CharList.class), CharList.of(backing, length));
        }
    }

    private static <T> void assertEscapedText(final Type<T> type, final T value) throws IOException {
        final String text = type.stringOf(value);
        final BufferedCsvWriter csv = Objectory.createBufferedCsvWriter();
        final BufferedCsvWriter expectedCsv = Objectory.createBufferedCsvWriter();
        final BufferedXmlWriter xml = Objectory.createBufferedXmlWriter();
        final BufferedXmlWriter expectedXml = Objectory.createBufferedXmlWriter();

        try {
            expectedCsv.writeCharacter(text);
            expectedXml.writeCharacter(text);
            type.serializeTo(csv, value, null);
            type.serializeTo(xml, value, XmlSerConfig.create().setCharQuotation('"'));
            assertEquals(expectedCsv.toString(), csv.toString());
            assertEquals(expectedXml.toString(), xml.toString());
        } finally {
            Objectory.recycle(csv);
            Objectory.recycle(expectedCsv);
            Objectory.recycle(xml);
            Objectory.recycle(expectedXml);
        }
    }

    @Test
    public void nestedCharacterSerializationAndWriteFailureDoNotCorruptTheNextBuffer() throws IOException {
        final Type<char[]> type = Type.of(char[].class);
        final char[] values = new char[32_768];
        Arrays.fill(values, (char) 0xffff);
        final IOException failure = new IOException("destination");

        class Destination extends Writer {
            private final StringBuilder result = new StringBuilder();
            private boolean invoked;
            private boolean fail;

            @Override
            public void write(final char[] buffer, final int offset, final int length) throws IOException {
                if (!invoked) {
                    invoked = true;
                    assertEscapedText(type, new char[257]);

                    if (fail) {
                        throw failure;
                    }
                }

                result.append(buffer, offset, length);
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        }

        for (final boolean fail : new boolean[] { true, false }) {
            final Destination sink = new Destination();
            sink.fail = fail;
            final BufferedCsvWriter writer = Objectory.createBufferedCsvWriter(sink);
            try {
                if (fail) {
                    assertSame(failure, assertThrows(IOException.class, () -> type.serializeTo(writer, values, null)));
                } else {
                    type.serializeTo(writer, values, null);
                    assertTrue(sink.invoked);
                    writer.flush();
                    assertEquals(type.stringOf(values), sink.result.toString());
                }
            } finally {
                Objectory.recycle(writer);
            }
        }
    }

    // ---- perf review 2026-09-26 G012 begin ----
    // G012-01: the char-list stringOf fast path must match EscapeUtil.escapeEcmaScript for every char value
    @Test
    public void testStringOfCharArray_everyCharMatchesEscapeEcmaScript() {
        final char[] all = new char[0x10000];

        for (int c = 0; c < all.length; c++) {
            all[c] = (char) c;
        }

        final StringBuilder expected = new StringBuilder("[");

        for (int c = 0; c < all.length; c++) {
            if (c > 0) {
                expected.append(AbstractType.ELEMENT_SEPARATOR);
            }

            expected.append('\'').append(com.landawn.abacus.util.EscapeUtil.escapeEcmaScript(String.valueOf(all[c]))).append('\'');
        }

        expected.append(']');

        org.junit.jupiter.api.Assertions.assertEquals(expected.toString(), AbstractPrimitiveListType.stringOf(all, all.length));
    }

    // G012-01: edge cases of the char-list stringOf path (null, empty, logical length shorter than the array, specials)
    @Test
    public void testStringOfCharArray_edgeCases() {
        org.junit.jupiter.api.Assertions.assertNull(AbstractPrimitiveListType.stringOf((char[]) null, 0));
        org.junit.jupiter.api.Assertions.assertEquals("[]", AbstractPrimitiveListType.stringOf(new char[] { 'a' }, 0));
        org.junit.jupiter.api.Assertions.assertEquals("['a']", AbstractPrimitiveListType.stringOf(new char[] { 'a', 'b' }, 1));
        org.junit.jupiter.api.Assertions.assertEquals("['\\'', '\\\"', '\\\\', '\\/', ' ', '~', '\u007f', '\\u0080', '\\n', '\\u0000']",
                AbstractPrimitiveListType.stringOf(new char[] { '\'', '"', '\\', '/', ' ', '~', '\u007f', '\u0080', '\n', '\u0000' }, 10));

        final Type<com.landawn.abacus.util.CharList> charListType = createType("CharList");
        final com.landawn.abacus.util.CharList list = com.landawn.abacus.util.CharList.of('a', '\'', 'Z', '\u00e9', '/');
        org.junit.jupiter.api.Assertions.assertEquals("['a', '\\'', 'Z', '\\u00E9', '\\/']", charListType.stringOf(list));
        org.junit.jupiter.api.Assertions.assertEquals(list, charListType.valueOf(charListType.stringOf(list)));
    }
    // ---- perf review 2026-09-26 G012 end ----

    // ---- deep review 2026-11-02b G015 begin ----
    // G015-01: pin for the direct escape of chars above U+007F in the CharList stringOf path: hex-digit boundaries, surrogate
    // halves on their own, U+007F kept verbatim, and a backing array longer than the list's logical size.
    @Test
    public void testStringOfCharList_charsAboveAsciiUseUpperCaseUnicodeEscape_r116() {
        final char[] chars = { (char) 0x80, (char) 0xFF, (char) 0x100, (char) 0x7FF, (char) 0x800, (char) 0x9999, (char) 0xABCD, (char) 0xD83D, (char) 0xDE00,
                (char) 0xDBFF, (char) 0xDC00, (char) 0xFFFE, (char) 0xFFFF, (char) 0x7F, 'a', '/' };
        final String bs = "\\";
        final String expected = "['" + bs + "u0080', '" + bs + "u00FF', '" + bs + "u0100', '" + bs + "u07FF', '" + bs + "u0800', '" + bs + "u9999', '" + bs
                + "uABCD', '" + bs + "uD83D', '" + bs + "uDE00', '" + bs + "uDBFF', '" + bs + "uDC00', '" + bs + "uFFFE', '" + bs + "uFFFF', '" + (char) 0x7F
                + "', 'a', '" + bs + "/']";

        org.junit.jupiter.api.Assertions.assertEquals(expected, AbstractPrimitiveListType.stringOf(chars, chars.length));
        org.junit.jupiter.api.Assertions.assertEquals("['" + bs + "u0080']", AbstractPrimitiveListType.stringOf(new char[] { (char) 0x80, (char) 0xFFFF }, 1));

        for (final char ch : chars) {
            if (ch > 0x7F) {
                org.junit.jupiter.api.Assertions.assertEquals(com.landawn.abacus.util.EscapeUtil.escapeEcmaScript(String.valueOf(ch)),
                        bs + "u" + String.format("%04X", (int) ch));
            }
        }

        final Type<com.landawn.abacus.util.CharList> charListType = createType("CharList");
        final com.landawn.abacus.util.CharList list = new com.landawn.abacus.util.CharList(64);
        list.addAll(chars);

        org.junit.jupiter.api.Assertions.assertEquals(expected, charListType.stringOf(list));
        org.junit.jupiter.api.Assertions.assertEquals(list, charListType.valueOf(charListType.stringOf(list)));
    }
    // ---- deep review 2026-11-02b G015 end ----

    @FunctionalInterface
    interface WriterAction {
        void run(BufferedJsonWriter writer) throws Exception;
    }

    private static String write(final WriterAction action) throws Exception {
        final BufferedJsonWriter writer = Objectory.createBufferedJsonWriter();
        try {
            action.run(writer);
            return writer.toString();
        } finally {
            Objectory.recycle(writer);
        }
    }

    @Test
    public void testNullArraysStringOf() {
        assertNull(AbstractPrimitiveListType.stringOf((boolean[]) null, 0));
        assertNull(AbstractPrimitiveListType.stringOf((byte[]) null, 0));
        assertNull(AbstractPrimitiveListType.stringOf((short[]) null, 0));
        assertNull(AbstractPrimitiveListType.stringOf((int[]) null, 0));
        assertNull(AbstractPrimitiveListType.stringOf((long[]) null, 0));
        assertNull(AbstractPrimitiveListType.stringOf((float[]) null, 0));
        assertNull(AbstractPrimitiveListType.stringOf((double[]) null, 0));
    }

    @Test
    public void testNullArraysAppendTo() throws Exception {
        final StringBuilder sb = new StringBuilder();
        AbstractPrimitiveListType.appendTo(sb, (char[]) null, 0);
        AbstractPrimitiveListType.appendTo(sb, (boolean[]) null, 0);
        AbstractPrimitiveListType.appendTo(sb, (byte[]) null, 0);
        AbstractPrimitiveListType.appendTo(sb, (short[]) null, 0);
        AbstractPrimitiveListType.appendTo(sb, (int[]) null, 0);
        AbstractPrimitiveListType.appendTo(sb, (long[]) null, 0);
        AbstractPrimitiveListType.appendTo(sb, (float[]) null, 0);
        AbstractPrimitiveListType.appendTo(sb, (double[]) null, 0);
        assertEquals("null".repeat(8), sb.toString());
    }

    @Test
    public void testNullArraysSerializeTo() throws Exception {
        assertEquals("null", write(w -> AbstractPrimitiveListType.serializeTo(w, (char[]) null, 0, null)));
        assertEquals("null", write(w -> AbstractPrimitiveListType.serializeTo(w, (boolean[]) null, 0)));
        assertEquals("null", write(w -> AbstractPrimitiveListType.serializeTo(w, (byte[]) null, 0)));
        assertEquals("null", write(w -> AbstractPrimitiveListType.serializeTo(w, (short[]) null, 0)));
        assertEquals("null", write(w -> AbstractPrimitiveListType.serializeTo(w, (int[]) null, 0)));
        assertEquals("null", write(w -> AbstractPrimitiveListType.serializeTo(w, (long[]) null, 0, null)));
        assertEquals("null", write(w -> AbstractPrimitiveListType.serializeTo(w, (float[]) null, 0)));
        assertEquals("null", write(w -> AbstractPrimitiveListType.serializeTo(w, (double[]) null, 0)));
    }

    @Test
    public void testDefaultArrayTypeIsNull() {
        final AbstractPrimitiveListType<IntList> custom = new AbstractPrimitiveListType<>("CustomIntList") {
            @Override
            public Class<IntList> javaType() {
                return IntList.class;
            }

            @Override
            public String stringOf(final IntList x) {
                return x == null ? null : x.toString();
            }

            @Override
            public IntList valueOf(final String str) {
                return IntList.of(1);
            }
        };
        assertNull(custom.arrayType());
        assertTrue(custom.isPrimitiveList());
    }

    @Test
    public void testSerializeTo_LongArray_NonJsonWritersWithWriteLongAsString() throws Exception {
        final long[] values = new long[] { 1L, 2L, 99L };

        // XML writer escapes string quotation characters via writeCharacter(quotation)
        final BufferedXmlWriter xmlWriter = Objectory.createBufferedXmlWriter();
        try {
            final XmlSerConfig doubleQuoteConfig = XmlSerConfig.create().setWriteLongAsString(true).setStringQuotation('"');
            AbstractPrimitiveListType.serializeTo(xmlWriter, values, 2, doubleQuoteConfig);
            assertEquals("[&quot;1&quot;, &quot;2&quot;]", xmlWriter.toString());
        } finally {
            Objectory.recycle(xmlWriter);
        }

        final BufferedXmlWriter xmlSingleQuoteWriter = Objectory.createBufferedXmlWriter();
        try {
            final XmlSerConfig singleQuoteConfig = XmlSerConfig.create().setWriteLongAsString(true).setStringQuotation('\'');
            AbstractPrimitiveListType.serializeTo(xmlSingleQuoteWriter, values, 2, singleQuoteConfig);
            assertEquals("[&apos;1&apos;, &apos;2&apos;]", xmlSingleQuoteWriter.toString());
        } finally {
            Objectory.recycle(xmlSingleQuoteWriter);
        }

        // CSV writer also escapes quotation characters via writeCharacter(quotation)
        CsvUtil.resetEscapeCharForWrite();
        final BufferedCsvWriter csvWriter = Objectory.createBufferedCsvWriter();
        try {
            final JsonSerConfig quoteConfig = JsonSerConfig.create().setWriteLongAsString(true).setStringQuotation('"');
            AbstractPrimitiveListType.serializeTo(csvWriter, values, 2, quoteConfig);
            assertEquals("[\"\"1\"\", \"\"2\"\"]", csvWriter.toString());
        } finally {
            Objectory.recycle(csvWriter);
        }

        // JSON writer emits raw quotation characters
        assertEquals("[\"1\", \"2\"]",
                write(w -> AbstractPrimitiveListType.serializeTo(w, values, 2, JsonSerConfig.create().setWriteLongAsString(true).setStringQuotation('"'))));
    }

    @Test
    public void testSerializeTo_CharArray_CsvWriter() throws Exception {
        CsvUtil.resetEscapeCharForWrite();
        final BufferedCsvWriter csvWriter = Objectory.createBufferedCsvWriter();
        try {
            AbstractPrimitiveListType.serializeTo(csvWriter, new char[] { 'a', ',', 'b' }, 3, null);
            assertEquals("['a', ',', 'b']", csvWriter.toString());
        } finally {
            Objectory.recycle(csvWriter);
        }

        final BufferedCsvWriter csvQuoteWriter = Objectory.createBufferedCsvWriter();
        try {
            AbstractPrimitiveListType.serializeTo(csvQuoteWriter, new char[] { 'a', '"' }, 2, null);
            assertEquals("['a', '\\\"\"']", csvQuoteWriter.toString());
        } finally {
            Objectory.recycle(csvQuoteWriter);
        }
    }

    @Test
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public void testAppendToEveryAppendableKindMatchesStringOfForByteFloatDoubleLists() throws java.io.IOException {
        // The StringBuilder, StringBuffer and CharacterWriter fast paths render exactly what the generic Appendable path
        // and stringOf render.
        final Object[][] cases = { { "ByteList", com.landawn.abacus.util.ByteList.of((byte) -1, (byte) 0, (byte) 127) },
                { "FloatList", com.landawn.abacus.util.FloatList.of(-0.0f, 1.5f, Float.NaN) },
                { "DoubleList", com.landawn.abacus.util.DoubleList.of(-0.0d, 2.25d, Double.POSITIVE_INFINITY) } };

        for (final Object[] c : cases) {
            final Type type = Type.of((String) c[0]);
            final Object list = c[1];
            final String expected = type.stringOf(list);

            final StringBuilder sb = new StringBuilder();
            type.appendTo(sb, list);
            org.junit.jupiter.api.Assertions.assertEquals(expected, sb.toString(), (String) c[0]);

            final StringBuffer sbuf = new StringBuffer();
            type.appendTo(sbuf, list);
            org.junit.jupiter.api.Assertions.assertEquals(expected, sbuf.toString(), (String) c[0]);

            final java.io.StringWriter plain = new java.io.StringWriter();
            type.appendTo(plain, list);
            org.junit.jupiter.api.Assertions.assertEquals(expected, plain.toString(), (String) c[0]);

            final com.landawn.abacus.util.BufferedJsonWriter writer = com.landawn.abacus.util.Objectory.createBufferedJsonWriter();

            try {
                type.appendTo(writer, list);
                org.junit.jupiter.api.Assertions.assertEquals(expected, writer.toString(), (String) c[0]);
            } finally {
                com.landawn.abacus.util.Objectory.recycle(writer);
            }
        }
    }
}
