package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.AbstractTest;

public class StringWriterTest extends AbstractTest {

    @Test
    public void testDefaultConstructor() {
        StringWriter writer = new StringWriter();
        assertNotNull(writer);
        assertEquals("", writer.toString());
    }

    @Test
    public void testConstructorWithInitialSize() {
        StringWriter writer = new StringWriter(100);
        assertNotNull(writer);
        assertEquals("", writer.toString());
    }

    @Test
    public void testConstructorWithStringBuilder() {
        StringBuilder sb = new StringBuilder("Existing content");
        StringWriter writer = new StringWriter(sb);
        assertNotNull(writer);
        assertEquals("Existing content", writer.toString());
        assertSame(sb, writer.stringBuilder());
    }

    @Test
    public void testEmptyWriter() {
        StringWriter writer = new StringWriter();
        assertEquals("", writer.toString());
        assertEquals(0, writer.toString().length());
    }

    @Test
    public void test_0() throws Exception {
        StringWriter writer = new StringWriter();
        writer.write('c');
        writer.write(new char[] { '1', 'a' });
        writer.write("abc");

        writer.write("abc", 2, 1);

        writer.append('c');
        writer.append("abc");
        N.println(writer.stringBuilder());

        writer.append("abc", 1, 2);

        N.println(writer.stringBuilder());

        assertEquals("c1aabcccabcb", writer.toString());

        StringWriter writer2 = new StringWriter(2);

        writer2.write("c1aabcccabcb");

        assertEquals(writer.toString(), writer2.toString());
    }

    @Test
    public void testStringBuilder() throws Exception {
        StringWriter writer = new StringWriter();
        writer.write("Hello");
        StringBuilder sb = writer.stringBuilder();
        assertNotNull(sb);
        assertEquals("Hello", sb.toString());

        // Modifying StringBuilder affects writer
        sb.append(" World");
        assertEquals("Hello World", writer.toString());
    }

    @Test
    public void testAppend_char() throws Exception {
        StringWriter writer = new StringWriter();
        writer.append('H').append('i').append('!');
        assertEquals("Hi!", writer.toString());
    }

    @Test
    public void testAppend_charSequence() throws Exception {
        StringWriter writer = new StringWriter();
        writer.append("Hello").append(" ").append("World");
        assertEquals("Hello World", writer.toString());
    }

    @Test
    public void testAppend_nullCharSequence() throws Exception {
        StringWriter writer = new StringWriter();
        writer.append((CharSequence) null);
        assertEquals("null", writer.toString());
    }

    @Test
    public void testAppend_charSequenceSubset() throws Exception {
        StringWriter writer = new StringWriter();
        writer.append("Hello World", 0, 5);
        assertEquals("Hello", writer.toString());
    }

    @Test
    public void testWrite_int() throws Exception {
        StringWriter writer = new StringWriter();
        writer.write(65); // 'A'
        writer.write(66); // 'B'
        assertEquals("AB", writer.toString());
    }

    @Test
    public void testWrite_charArray() throws Exception {
        StringWriter writer = new StringWriter();
        writer.write(new char[] { 'H', 'e', 'l', 'l', 'o' });
        assertEquals("Hello", writer.toString());
    }

    @Test
    public void testWrite_charArraySubset() throws Exception {
        StringWriter writer = new StringWriter();
        char[] chars = "Hello World".toCharArray();
        writer.write(chars, 6, 5);
        assertEquals("World", writer.toString());
    }

    @Test
    public void testWrite_string() throws Exception {
        StringWriter writer = new StringWriter();
        writer.write("Hello");
        writer.write(" ");
        writer.write("World");
        assertEquals("Hello World", writer.toString());
    }

    @Test
    public void testWrite_stringSubset() throws Exception {
        StringWriter writer = new StringWriter();
        writer.write("Hello World", 6, 5);
        assertEquals("World", writer.toString());
    }

    @Test
    public void testWrite_nullStringSubsetUsesNullSequence() {
        StringWriter writer = new StringWriter();
        writer.write((String) null, 1, 2);
        assertEquals("ul", writer.toString());
    }

    @Test
    public void testFlush() throws Exception {
        StringWriter writer = new StringWriter();
        writer.write("Test");
        writer.flush(); // Should not throw exception
        assertEquals("Test", writer.toString());
    }

    @Test
    public void testClose() throws Exception {
        StringWriter writer = new StringWriter();
        writer.write("Test");
        writer.close(); // Should not throw exception

        // Can still be used after close
        writer.write(" More");
        assertEquals("Test More", writer.toString());
    }

    @Test
    public void testToString() {
        StringWriter writer = new StringWriter();
        writer.write("Test Content");
        assertEquals("Test Content", writer.toString());
    }

    @Test
    public void testMethodChaining() throws Exception {
        StringWriter writer = new StringWriter();
        StringWriter result = writer.append("Hello").append(' ').append("World").append("!", 0, 1);
        assertSame(writer, result);
        assertEquals("Hello World!", writer.toString());
    }

    @Test
    public void testClose_StringWriterRelaxesAppendableWriterPostCloseContract() throws Exception {
        StringWriter writer = new StringWriter();
        assertTrue(writer instanceof AppendableWriter);

        writer.write("Test");
        writer.close();
        writer.close();

        writer.write(" more");
        writer.append('!');
        writer.append("?");
        writer.append("xyz", 0, 1);
        writer.write(new char[] { 'a', 'b' });
        writer.write(new char[] { 'c', 'd' }, 0, 1);
        writer.write("efg", 0, 2);
        writer.write(64);
        writer.flush();
        assertEquals("Test more!?xabcef@", writer.toString());

        // Contrast: the superclass itself does enforce the post-close contract.
        AppendableWriter plain = new AppendableWriter(new StringBuilder());
        plain.write("a");
        plain.close();
        assertThrows(IOException.class, () -> plain.write("b"));
        assertThrows(IOException.class, plain::flush);
    }

    @Test
    public void testConstructorValidation() {
        assertThrows(NegativeArraySizeException.class, () -> new StringWriter(-1));
        assertThrows(IllegalArgumentException.class, () -> new StringWriter(null));
    }

    @Test
    public void testAppendNullCharSequenceSliceAndBounds() {
        StringWriter writer = new StringWriter();
        writer.append((CharSequence) null, 1, 3);
        assertEquals("ul", writer.toString());

        assertThrows(IndexOutOfBoundsException.class, () -> writer.append((CharSequence) null, -1, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> writer.append((CharSequence) null, 3, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> writer.append((CharSequence) null, 0, 5));
        assertThrows(IndexOutOfBoundsException.class, () -> writer.append("abc", 0, 4));
        assertEquals("ul", writer.toString());
    }

    @Test
    public void testWriteBoundsAndOverflowProtection() {
        StringWriter writer = new StringWriter();
        char[] buf = { 'a', 'b', 'c', 'd', 'e' };

        assertThrows(NullPointerException.class, () -> writer.write((char[]) null));
        assertThrows(NullPointerException.class, () -> writer.write((char[]) null, 0, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> writer.write(buf, -1, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> writer.write(buf, 2, -1));
        assertThrows(IndexOutOfBoundsException.class, () -> writer.write(buf, 4, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> writer.write(buf, 2, Integer.MAX_VALUE));

        assertThrows(IndexOutOfBoundsException.class, () -> writer.write("hello", -1, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> writer.write("hello", 2, -1));
        assertThrows(IndexOutOfBoundsException.class, () -> writer.write("hello", 4, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> writer.write("hello", 2, Integer.MAX_VALUE));
        assertThrows(IndexOutOfBoundsException.class, () -> writer.write((String) null, 0, 5));
        assertThrows(IndexOutOfBoundsException.class, () -> writer.write((String) null, 2, Integer.MAX_VALUE));

        assertEquals("", writer.toString());
    }
}
