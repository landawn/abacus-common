package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.FilterWriter;
import java.io.IOException;
import java.io.StringWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class CharacterWriterTest extends TestBase {

    @Test
    public void testGetHexString() {
        assertEquals("&#x0;", CharacterWriter.getHexString(0x00));
        assertEquals("&#x1f;", CharacterWriter.getHexString(0x1F));
        assertEquals("&#xa9;", CharacterWriter.getHexString(0xA9));
        assertEquals("&#xffff;", CharacterWriter.getHexString(0xFFFF));
    }

    @Test
    public void testGetCharNum() {
        assertEquals("\\u0000", CharacterWriter.getCharNum('\u0000'));
        assertEquals("\\u0001", CharacterWriter.getCharNum('\u0001'));
        assertEquals("\\u001f", CharacterWriter.getCharNum('\u001f'));
        assertEquals("\\u00a9", CharacterWriter.getCharNum('\u00a9'));
        assertEquals("\\u2028", CharacterWriter.getCharNum('\u2028'));
        assertEquals("\\u2029", CharacterWriter.getCharNum('\u2029'));
        assertEquals("\\uffff", CharacterWriter.getCharNum('\uffff'));
    }

    @Test
    public void testWriteUnicodeEscape() throws IOException {
        final BufferedJsonWriter buffered = Objectory.createBufferedJsonWriter();
        try {
            buffered.writeUnicodeEscape('\u0000');
            buffered.writeUnicodeEscape('\u001f');
            buffered.writeUnicodeEscape('\u2028');
            buffered.writeUnicodeEscape('\uffff');
            assertEquals("\\u0000\\u001f\\u2028\\uffff", buffered.toString());
        } finally {
            Objectory.recycle(buffered);
        }

        final StringWriter sw = new StringWriter();
        final BufferedXmlWriter streaming = Objectory.createBufferedXmlWriter(sw);
        try {
            streaming.writeUnicodeEscape('\u00a9');
            streaming.flush();
            assertEquals("\\u00a9", sw.toString());
        } finally {
            Objectory.recycle(streaming);
        }

        final BufferedJsonWriter closed = new BufferedJsonWriter();
        closed.close();
        assertThrows(IOException.class, () -> closed.writeUnicodeEscape('A'));
    }

    @Test
    public void testWriteCharacterArrayAndSlice() throws IOException {
        final BufferedXmlWriter xmlWriter = Objectory.createBufferedXmlWriter();
        try {
            xmlWriter.writeCharacter("<tag attr=\"a&b\">".toCharArray());
            assertEquals("&lt;tag attr=&quot;a&amp;b&quot;&gt;", xmlWriter.toString());
        } finally {
            Objectory.recycle(xmlWriter);
        }

        final ByteArrayOutputStream baos = new ByteArrayOutputStream();
        final BufferedXmlWriter streamWriter = Objectory.createBufferedXmlWriter(baos);
        try {
            final char[] src = "xx<a>&'b'yy".toCharArray();
            streamWriter.writeCharacter(src, 2, 7);
            streamWriter.writeCharacter(src, 5, 0);
            streamWriter.writeCharacter(new char[0]);
            streamWriter.flush();
            assertEquals("&lt;a&gt;&amp;&apos;b&apos;", baos.toString(StandardCharsets.UTF_8));

            assertThrows(NullPointerException.class, () -> streamWriter.writeCharacter((char[]) null));
            assertThrows(NullPointerException.class, () -> streamWriter.writeCharacter((char[]) null, 0, 0));
            assertThrows(IndexOutOfBoundsException.class, () -> streamWriter.writeCharacter(src, -1, 1));
            assertThrows(IndexOutOfBoundsException.class, () -> streamWriter.writeCharacter(src, 0, -1));
            assertThrows(IndexOutOfBoundsException.class, () -> streamWriter.writeCharacter(src, 5, src.length));
        } finally {
            Objectory.recycle(streamWriter);
        }
    }

    @Test
    public void testWriteCharacterStringNullAndZeroLength() throws IOException {
        final BufferedXmlWriter writer = Objectory.createBufferedXmlWriter();
        try {
            writer.writeCharacter((String) null);
            writer.writeCharacter((String) null, 0, 4);
            writer.writeCharacter((String) null, 1, 2);
            writer.writeCharacter("<ignored>", 3, 0);
            assertEquals("nullnullul", writer.toString());

            assertThrows(IndexOutOfBoundsException.class, () -> writer.writeCharacter((String) null, 0, 5));
            assertThrows(IndexOutOfBoundsException.class, () -> writer.writeCharacter((String) null, -1, 1));
        } finally {
            Objectory.recycle(writer);
        }
    }

    @Test
    public void testIsWriteCallbackFree() throws IOException {
        try (BufferedJsonWriter internal = new BufferedJsonWriter();
             BufferedJsonWriter overStringWriter = new BufferedJsonWriter(new StringWriter());
             BufferedJsonWriter overNullWriter = new BufferedJsonWriter(Writer.nullWriter());
             BufferedJsonWriter overCustomWriter = new BufferedJsonWriter(new FilterWriter(new StringWriter()) {
             })) {
            assertTrue(internal.isWriteCallbackFree());
            assertTrue(overStringWriter.isWriteCallbackFree());
            assertTrue(overNullWriter.isWriteCallbackFree());
            assertFalse(overCustomWriter.isWriteCallbackFree());
        }
    }
}
