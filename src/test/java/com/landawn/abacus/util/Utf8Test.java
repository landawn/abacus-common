package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class Utf8Test extends TestBase {

    private static final class RepeatedCharSequence implements CharSequence {
        private final char ch;
        private final int len;

        RepeatedCharSequence(final char ch, final int len) {
            this.ch = ch;
            this.len = len;
        }

        @Override
        public int length() {
            return len;
        }

        @Override
        public char charAt(final int index) {
            return ch;
        }

        @Override
        public CharSequence subSequence(final int start, final int end) {
            return new RepeatedCharSequence(ch, end - start);
        }
    }

    @Test
    public void testEncodedLengthBoundariesAndCharSequenceTypes() {
        assertEquals(0, Utf8.encodedLength(""));
        assertEquals(1, Utf8.encodedLength("\u0000"));
        assertEquals(1, Utf8.encodedLength("\u007F"));
        assertEquals(2, Utf8.encodedLength("\u0080"));
        assertEquals(2, Utf8.encodedLength("\u07FF"));
        assertEquals(3, Utf8.encodedLength("\u0800"));
        assertEquals(3, Utf8.encodedLength("\uD7FF"));
        assertEquals(3, Utf8.encodedLength("\uE000"));
        assertEquals(3, Utf8.encodedLength("\uFFFF"));
        assertEquals(4, Utf8.encodedLength("\uD800\uDC00"));
        assertEquals(4, Utf8.encodedLength("\uDBFF\uDFFF"));

        final String mixed = "ascii-\u00E9-\u4E2D-\uD83D\uDE00-tail\u00DF";
        assertEquals(mixed.getBytes(StandardCharsets.UTF_8).length, Utf8.encodedLength(mixed));
        assertEquals(mixed.getBytes(StandardCharsets.UTF_8).length, Utf8.encodedLength(new StringBuilder(mixed)));
        assertEquals(mixed.getBytes(StandardCharsets.UTF_8).length, Utf8.encodedLength(CharBuffer.wrap(mixed)));
    }

    @Test
    public void testEncodedLengthRejectsNullAndUnpairedSurrogatesWithExactIndex() {
        assertThrows(IllegalArgumentException.class, () -> Utf8.encodedLength(null));

        assertEquals("Unpaired surrogate at index 0", assertThrows(IllegalArgumentException.class, () -> Utf8.encodedLength("\uD800")).getMessage());
        assertEquals("Unpaired surrogate at index 0", assertThrows(IllegalArgumentException.class, () -> Utf8.encodedLength("\uDC00")).getMessage());
        assertEquals("Unpaired surrogate at index 3", assertThrows(IllegalArgumentException.class, () -> Utf8.encodedLength("abc\uDBFF")).getMessage());
        assertEquals("Unpaired surrogate at index 2", assertThrows(IllegalArgumentException.class, () -> Utf8.encodedLength("a\u00E9\uD800x")).getMessage());
        assertEquals("Unpaired surrogate at index 2",
                assertThrows(IllegalArgumentException.class, () -> Utf8.encodedLength("\uD83D\uDE00\uDC00")).getMessage());
        assertEquals("Unpaired surrogate at index 0", assertThrows(IllegalArgumentException.class, () -> Utf8.encodedLength("\uDC00\uD800")).getMessage());
        assertEquals("Unpaired surrogate at index 0",
                assertThrows(IllegalArgumentException.class, () -> Utf8.encodedLength("\uD800\uD800\uDC00")).getMessage());
    }

    @Test
    public void testEncodedLengthOverflowNearIntMaxValue() {
        // 715_827_883 * 3 = 2_147_483_649 = Integer.MAX_VALUE + 2
        final int overflowingCount = (Integer.MAX_VALUE / 3) + 1;
        final IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> Utf8.encodedLength(new RepeatedCharSequence('\u4E2D', overflowingCount)));
        assertEquals("UTF-8 length does not fit in int: " + (overflowingCount * 3L), ex.getMessage());
    }

    @Test
    public void testIsWellFormedValidAndInvalidSequences() {
        assertTrue(Utf8.isWellFormed(new byte[0]));
        assertTrue(Utf8.isWellFormed("Hello \u00E9 \u4E2D \uD83D\uDE00!".getBytes(StandardCharsets.UTF_8)));

        // 2-byte boundary and invalid cases
        assertTrue(Utf8.isWellFormed(new byte[] { (byte) 0xC2, (byte) 0x80 }));
        assertTrue(Utf8.isWellFormed(new byte[] { (byte) 0xDF, (byte) 0xBF }));
        assertFalse(Utf8.isWellFormed(new byte[] { (byte) 0x80 }));
        assertFalse(Utf8.isWellFormed(new byte[] { (byte) 0xBF }));
        assertFalse(Utf8.isWellFormed(new byte[] { (byte) 0xC0, (byte) 0xAF }));
        assertFalse(Utf8.isWellFormed(new byte[] { (byte) 0xC1, (byte) 0xBF }));
        assertFalse(Utf8.isWellFormed(new byte[] { (byte) 0xC2 }));
        assertFalse(Utf8.isWellFormed(new byte[] { (byte) 0xC2, (byte) 0x7F }));
        assertFalse(Utf8.isWellFormed(new byte[] { (byte) 0xC2, (byte) 0xC0 }));

        // 3-byte boundary, overlong, surrogate, and truncated cases
        assertFalse(Utf8.isWellFormed(new byte[] { (byte) 0xE0, (byte) 0x80, (byte) 0x80 }));
        assertFalse(Utf8.isWellFormed(new byte[] { (byte) 0xE0, (byte) 0x9F, (byte) 0xBF }));
        assertTrue(Utf8.isWellFormed(new byte[] { (byte) 0xE0, (byte) 0xA0, (byte) 0x80 }));
        assertTrue(Utf8.isWellFormed(new byte[] { (byte) 0xED, (byte) 0x9F, (byte) 0xBF }));
        assertFalse(Utf8.isWellFormed(new byte[] { (byte) 0xED, (byte) 0xA0, (byte) 0x80 }));
        assertFalse(Utf8.isWellFormed(new byte[] { (byte) 0xED, (byte) 0xBF, (byte) 0xBF }));
        assertTrue(Utf8.isWellFormed(new byte[] { (byte) 0xEE, (byte) 0x80, (byte) 0x80 }));
        assertTrue(Utf8.isWellFormed(new byte[] { (byte) 0xEF, (byte) 0xBF, (byte) 0xBF }));
        assertFalse(Utf8.isWellFormed(new byte[] { (byte) 0xE2 }));
        assertFalse(Utf8.isWellFormed(new byte[] { (byte) 0xE2, (byte) 0x82 }));
        assertFalse(Utf8.isWellFormed(new byte[] { (byte) 0xE2, (byte) 0x28, (byte) 0xA1 }));
        assertFalse(Utf8.isWellFormed(new byte[] { (byte) 0xE2, (byte) 0x82, (byte) 0x28 }));

        // 4-byte boundary, overlong, > U+10FFFF, and truncated cases
        assertFalse(Utf8.isWellFormed(new byte[] { (byte) 0xF0, (byte) 0x80, (byte) 0x80, (byte) 0x80 }));
        assertFalse(Utf8.isWellFormed(new byte[] { (byte) 0xF0, (byte) 0x8F, (byte) 0xBF, (byte) 0xBF }));
        assertTrue(Utf8.isWellFormed(new byte[] { (byte) 0xF0, (byte) 0x90, (byte) 0x80, (byte) 0x80 }));
        assertTrue(Utf8.isWellFormed(new byte[] { (byte) 0xF4, (byte) 0x8F, (byte) 0xBF, (byte) 0xBF }));
        assertFalse(Utf8.isWellFormed(new byte[] { (byte) 0xF4, (byte) 0x90, (byte) 0x80, (byte) 0x80 }));
        assertFalse(Utf8.isWellFormed(new byte[] { (byte) 0xF5, (byte) 0x80, (byte) 0x80, (byte) 0x80 }));
        assertFalse(Utf8.isWellFormed(new byte[] { (byte) 0xFF }));
        assertFalse(Utf8.isWellFormed(new byte[] { (byte) 0xF0 }));
        assertFalse(Utf8.isWellFormed(new byte[] { (byte) 0xF0, (byte) 0x90 }));
        assertFalse(Utf8.isWellFormed(new byte[] { (byte) 0xF0, (byte) 0x90, (byte) 0x80 }));
        assertFalse(Utf8.isWellFormed(new byte[] { (byte) 0xF0, (byte) 0x28, (byte) 0x80, (byte) 0x80 }));
        assertFalse(Utf8.isWellFormed(new byte[] { (byte) 0xF0, (byte) 0x90, (byte) 0x28, (byte) 0x80 }));
        assertFalse(Utf8.isWellFormed(new byte[] { (byte) 0xF0, (byte) 0x90, (byte) 0x80, (byte) 0x28 }));

        // Interior ASCII run between non-ASCII sequences
        final byte[] withInteriorAscii = "a\u00E9hello world\u4E2Dz".getBytes(StandardCharsets.UTF_8);
        assertTrue(Utf8.isWellFormed(withInteriorAscii));
    }

    @Test
    public void testIsWellFormedSliceAndBoundsValidation() {
        final byte[] bytes = "ab\u4E2Dcd".getBytes(StandardCharsets.UTF_8); // a(0), b(1), E4(2), B8(3), AD(4), c(5), d(6)
        assertTrue(Utf8.isWellFormed(bytes, 0, bytes.length));
        assertTrue(Utf8.isWellFormed(bytes, 2, 3));
        assertTrue(Utf8.isWellFormed(bytes, 5, 2));
        assertTrue(Utf8.isWellFormed(bytes, 7, 0));
        assertFalse(Utf8.isWellFormed(bytes, 2, 2)); // splits 3-byte char
        assertFalse(Utf8.isWellFormed(bytes, 3, 2)); // starts on continuation byte

        assertThrows(IllegalArgumentException.class, () -> Utf8.isWellFormed(null));
        assertThrows(IllegalArgumentException.class, () -> Utf8.isWellFormed(null, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> Utf8.isWellFormed(bytes, 0, -1));
        assertThrows(IndexOutOfBoundsException.class, () -> Utf8.isWellFormed(bytes, -1, 1));
        assertThrows(IndexOutOfBoundsException.class, () -> Utf8.isWellFormed(bytes, 1, bytes.length));
        assertThrows(IndexOutOfBoundsException.class, () -> Utf8.isWellFormed(bytes, 1, Integer.MAX_VALUE));
    }
}
