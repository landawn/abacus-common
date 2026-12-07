package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class IOCaseTest extends TestBase {

    @Test
    public void testForName() {
        Assertions.assertEquals(IOCase.SENSITIVE, IOCase.forName("Sensitive"));
        Assertions.assertEquals(IOCase.INSENSITIVE, IOCase.forName("Insensitive"));
        Assertions.assertEquals(IOCase.SYSTEM, IOCase.forName("System"));

        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            IOCase.forName("Invalid");
        });
    }

    @Test
    public void testGetName() {
        Assertions.assertEquals("Sensitive", IOCase.SENSITIVE.getName());
        Assertions.assertEquals("Insensitive", IOCase.INSENSITIVE.getName());
        Assertions.assertEquals("System", IOCase.SYSTEM.getName());
    }

    @Test
    public void testIsCaseSensitive() {
        Assertions.assertTrue(IOCase.SENSITIVE.isCaseSensitive());
        Assertions.assertFalse(IOCase.INSENSITIVE.isCaseSensitive());
    }

    @Test
    public void testSystemCaseSensitivity() {
        // SYSTEM case sensitivity depends on the OS
        boolean isSensitive = IOCase.SYSTEM.isCaseSensitive();
        if (isSensitive) {
            // Unix-like: case-sensitive
            Assertions.assertFalse(IOCase.SYSTEM.checkEquals("File.txt", "file.txt"));
            Assertions.assertTrue(IOCase.SYSTEM.checkEquals("File.txt", "File.txt"));
        } else {
            // Windows: case-insensitive
            Assertions.assertTrue(IOCase.SYSTEM.checkEquals("File.txt", "file.txt"));
        }
        Assertions.assertTrue(IOCase.SYSTEM.checkEquals("test", "test"));
    }

    @Test
    public void testCheckCompareTo() {
        Assertions.assertTrue(IOCase.SENSITIVE.checkCompareTo("abc", "def") < 0);
        Assertions.assertTrue(IOCase.SENSITIVE.checkCompareTo("def", "abc") > 0);
        Assertions.assertEquals(0, IOCase.SENSITIVE.checkCompareTo("abc", "abc"));
        Assertions.assertTrue(IOCase.SENSITIVE.checkCompareTo("ABC", "abc") < 0);

        Assertions.assertEquals(0, IOCase.INSENSITIVE.checkCompareTo("ABC", "abc"));
        Assertions.assertTrue(IOCase.INSENSITIVE.checkCompareTo("abc", "DEF") < 0);
    }

    @Test
    public void testCheckCompareToNullStrings() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            IOCase.SENSITIVE.checkCompareTo(null, "test");
        });

        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            IOCase.SENSITIVE.checkCompareTo("test", null);
        });
    }

    @Test
    public void testCheckEquals() {
        Assertions.assertTrue(IOCase.SENSITIVE.checkEquals("abc", "abc"));
        Assertions.assertFalse(IOCase.SENSITIVE.checkEquals("abc", "ABC"));
        Assertions.assertFalse(IOCase.SENSITIVE.checkEquals("abc", "def"));

        Assertions.assertTrue(IOCase.INSENSITIVE.checkEquals("abc", "ABC"));
        Assertions.assertTrue(IOCase.INSENSITIVE.checkEquals("ABC", "abc"));
        Assertions.assertFalse(IOCase.INSENSITIVE.checkEquals("abc", "def"));
    }

    @Test
    public void testCheckEqualsNullStrings() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            IOCase.SENSITIVE.checkEquals(null, "test");
        });

        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            IOCase.SENSITIVE.checkEquals("test", null);
        });
    }

    @Test
    public void testCheckStartsWith() {
        Assertions.assertTrue(IOCase.SENSITIVE.checkStartsWith("abcdef", "abc"));
        Assertions.assertFalse(IOCase.SENSITIVE.checkStartsWith("abcdef", "ABC"));
        Assertions.assertFalse(IOCase.SENSITIVE.checkStartsWith("abcdef", "def"));

        Assertions.assertTrue(IOCase.INSENSITIVE.checkStartsWith("abcdef", "ABC"));
        Assertions.assertTrue(IOCase.INSENSITIVE.checkStartsWith("ABCDEF", "abc"));
        Assertions.assertFalse(IOCase.INSENSITIVE.checkStartsWith("abcdef", "def"));
    }

    @Test
    public void testCheckStartsWithNullStrings() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            IOCase.SENSITIVE.checkStartsWith(null, "test");
        });

        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            IOCase.SENSITIVE.checkStartsWith("test", null);
        });
    }

    @Test
    public void testCheckEndsWith() {
        Assertions.assertTrue(IOCase.SENSITIVE.checkEndsWith("abcdef", "def"));
        Assertions.assertFalse(IOCase.SENSITIVE.checkEndsWith("abcdef", "DEF"));
        Assertions.assertFalse(IOCase.SENSITIVE.checkEndsWith("abcdef", "abc"));

        Assertions.assertTrue(IOCase.INSENSITIVE.checkEndsWith("abcdef", "DEF"));
        Assertions.assertTrue(IOCase.INSENSITIVE.checkEndsWith("ABCDEF", "def"));
        Assertions.assertFalse(IOCase.INSENSITIVE.checkEndsWith("abcdef", "abc"));
    }

    @Test
    public void testCheckEndsWithNullStrings() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            IOCase.SENSITIVE.checkEndsWith(null, "test");
        });

        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            IOCase.SENSITIVE.checkEndsWith("test", null);
        });
    }

    @Test
    public void testCheckIndexOf_insensitive() {
        IOCase ioCase = IOCase.INSENSITIVE;
        assertEquals(7, ioCase.checkIndexOf("Find a file here", 0, "FILE"));
        assertEquals(7, ioCase.checkIndexOf("Find a FILE here", 0, "file"));
        assertEquals(0, ioCase.checkIndexOf("Hello", 0, "hello"));
    }

    @Test
    public void testCheckIndexOf() {
        Assertions.assertEquals(2, IOCase.SENSITIVE.checkIndexOf("abcdef", 0, "cd"));
        Assertions.assertEquals(-1, IOCase.SENSITIVE.checkIndexOf("abcdef", 0, "CD"));
        Assertions.assertEquals(3, IOCase.SENSITIVE.checkIndexOf("abcdef", 3, "def"));

        Assertions.assertEquals(2, IOCase.INSENSITIVE.checkIndexOf("abcdef", 0, "CD"));
        Assertions.assertEquals(2, IOCase.INSENSITIVE.checkIndexOf("ABCDEF", 0, "cd"));
    }

    @Test
    public void testCheckIndexOfWithNegativeStartIndex() {
        Assertions.assertEquals(2, IOCase.SENSITIVE.checkIndexOf("abcdef", -100, "cd"));
        Assertions.assertEquals(2, IOCase.INSENSITIVE.checkIndexOf("ABCDEF", -100, "cd"));
    }

    @Test
    public void testCheckIndexOf_withNull() {
        assertThrows(IllegalArgumentException.class, () -> IOCase.SENSITIVE.checkIndexOf(null, 0, "test"));
        assertThrows(IllegalArgumentException.class, () -> IOCase.SENSITIVE.checkIndexOf("test", 0, null));
    }

    @Test
    public void testCheckIndexOfNullStrings() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            IOCase.SENSITIVE.checkIndexOf(null, 0, "test");
        });

        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            IOCase.SENSITIVE.checkIndexOf("test", 0, null);
        });
    }

    @Test
    public void testCheckRegiocountMatchBetweenes_sensitive() {
        IOCase ioCase = IOCase.SENSITIVE;
        assertTrue(ioCase.checkRegionMatches("File.txt", 0, "File"));
        assertFalse(ioCase.checkRegionMatches("File.txt", 0, "file"));
        assertTrue(ioCase.checkRegionMatches("Hello World", 6, "World"));
        assertFalse(ioCase.checkRegionMatches("Hello World", 6, "world"));
    }

    @Test
    public void testCheckRegiocountMatchBetweenes_insensitive() {
        IOCase ioCase = IOCase.INSENSITIVE;
        assertTrue(ioCase.checkRegionMatches("File.txt", 0, "File"));
        assertTrue(ioCase.checkRegionMatches("File.txt", 0, "file"));
        assertTrue(ioCase.checkRegionMatches("Hello World", 6, "world"));
    }

    @Test
    public void testCheckRegiocountMatchBetweenes() {
        Assertions.assertTrue(IOCase.SENSITIVE.checkRegionMatches("abcdef", 2, "cd"));
        Assertions.assertFalse(IOCase.SENSITIVE.checkRegionMatches("abcdef", 2, "CD"));

        Assertions.assertTrue(IOCase.INSENSITIVE.checkRegionMatches("abcdef", 2, "CD"));
        Assertions.assertTrue(IOCase.INSENSITIVE.checkRegionMatches("ABCDEF", 2, "cd"));
    }

    @Test
    public void testCheckRegionMatches_atMiddleOfString() {
        assertTrue(IOCase.SENSITIVE.checkRegionMatches("abcdefgh", 3, "def"));
        assertFalse(IOCase.SENSITIVE.checkRegionMatches("abcdefgh", 3, "DEF"));
        assertTrue(IOCase.INSENSITIVE.checkRegionMatches("abcdefgh", 3, "DEF"));
    }

    @Test
    public void testCheckRegionMatches_emptySearch() {
        assertTrue(IOCase.SENSITIVE.checkRegionMatches("hello", 0, ""));
        assertTrue(IOCase.INSENSITIVE.checkRegionMatches("hello", 0, ""));
        assertTrue(IOCase.SENSITIVE.checkRegionMatches("hello", 3, ""));
    }

    @Test
    public void testCheckRegionMatches_fullString() {
        assertTrue(IOCase.SENSITIVE.checkRegionMatches("hello", 0, "hello"));
        assertFalse(IOCase.SENSITIVE.checkRegionMatches("hello", 0, "HELLO"));
        assertTrue(IOCase.INSENSITIVE.checkRegionMatches("hello", 0, "HELLO"));
    }

    @Test
    public void testCheckRegionMatches_startIndexBeyondLength() {
        assertFalse(IOCase.SENSITIVE.checkRegionMatches("hello", 10, "lo"));
        assertFalse(IOCase.INSENSITIVE.checkRegionMatches("hello", 10, "lo"));
    }

    @Test
    public void testCheckRegiocountMatchBetweenes_withNull() {
        assertThrows(IllegalArgumentException.class, () -> IOCase.SENSITIVE.checkRegionMatches(null, 0, "test"));
        assertThrows(IllegalArgumentException.class, () -> IOCase.SENSITIVE.checkRegionMatches("test", 0, null));
    }

    @Test
    public void testCheckRegiocountMatchBetweenesNullStrings() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            IOCase.SENSITIVE.checkRegionMatches(null, 0, "test");
        });

        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            IOCase.SENSITIVE.checkRegionMatches("test", 0, null);
        });
    }

    @Test
    public void testToString() {
        assertEquals("Sensitive", IOCase.SENSITIVE.toString());
        assertEquals("Insensitive", IOCase.INSENSITIVE.toString());
        assertEquals("System", IOCase.SYSTEM.toString());
    }

    @Test
    public void testValues() {
        IOCase[] values = IOCase.values();
        assertEquals(3, values.length);
        assertEquals(IOCase.SENSITIVE, values[0]);
        assertEquals(IOCase.INSENSITIVE, values[1]);
        assertEquals(IOCase.SYSTEM, values[2]);
    }

    @Test
    public void testValueOf_withStringName() {
        assertEquals(IOCase.SENSITIVE, IOCase.valueOf("SENSITIVE"));
        assertEquals(IOCase.INSENSITIVE, IOCase.valueOf("INSENSITIVE"));
        assertEquals(IOCase.SYSTEM, IOCase.valueOf("SYSTEM"));
    }

    // ---- perf review 2026-09-26 G042 begin ----
    // G042-01: pins the case-sensitive checkIndexOf edge cases (empty search, start past the end, overlap, surrogates)
    @Test
    public void testCheckIndexOf_sensitiveEdgeCases() {
        final IOCase sensitive = IOCase.SENSITIVE;

        assertEquals(0, sensitive.checkIndexOf("", 0, ""));
        assertEquals(0, sensitive.checkIndexOf("abc", -5, ""));
        assertEquals(2, sensitive.checkIndexOf("abc", 2, ""));
        assertEquals(3, sensitive.checkIndexOf("abc", 3, ""));
        assertEquals(-1, sensitive.checkIndexOf("abc", 4, ""));
        assertEquals(-1, sensitive.checkIndexOf("abc", Integer.MAX_VALUE, ""));
        assertEquals(-1, sensitive.checkIndexOf("", 0, "a"));
        assertEquals(-1, sensitive.checkIndexOf("ab", 0, "abc"));
        assertEquals(0, sensitive.checkIndexOf("abc", Integer.MIN_VALUE, "abc"));
        assertEquals(-1, sensitive.checkIndexOf("abc", 1, "abc"));
        assertEquals(1, sensitive.checkIndexOf("aaaa", 1, "aa"));
        assertEquals(2, sensitive.checkIndexOf("aaaa", 2, "aa"));
        assertEquals(-1, sensitive.checkIndexOf("aaaa", 3, "aa"));
        assertEquals(4, sensitive.checkIndexOf("abababx", 0, "abx"));
        assertEquals(-1, sensitive.checkIndexOf("abcABC", 0, "Abc"));
        assertEquals(3, sensitive.checkIndexOf("abcABC", 0, "ABC"));
        assertEquals(1, sensitive.checkIndexOf("x\uD83D\uDE00y", 0, "\uD83D\uDE00"));
        assertEquals(2, sensitive.checkIndexOf("x\uD83D\uDE00y", 0, "\uDE00y"));
        assertEquals(2, sensitive.checkIndexOf("\u00E9A\u0100", 0, "\u0100"));
        assertEquals(-1, sensitive.checkIndexOf("\u00E9A", 0, "\u00C9"));
        assertEquals(-1, sensitive.checkIndexOf("ab", 0, "\u0100"));
    }
    // ---- perf review 2026-09-26 G042 end ----

    @Test
    public void testForNameNullAndCaseMismatch() {
        assertThrows(IllegalArgumentException.class, () -> IOCase.forName(null));
        assertThrows(IllegalArgumentException.class, () -> IOCase.forName(""));
        assertThrows(IllegalArgumentException.class, () -> IOCase.forName("sensitive"));
        assertThrows(IllegalArgumentException.class, () -> IOCase.forName("insensitive"));
        assertThrows(IllegalArgumentException.class, () -> IOCase.forName("system"));
    }

    @Test
    public void testCheckIndexOf_insensitiveEdgeCases() {
        final IOCase insensitive = IOCase.INSENSITIVE;

        assertEquals(0, insensitive.checkIndexOf("", 0, ""));
        assertEquals(0, insensitive.checkIndexOf("abc", -5, ""));
        assertEquals(2, insensitive.checkIndexOf("abc", 2, ""));
        assertEquals(3, insensitive.checkIndexOf("abc", 3, ""));
        assertEquals(-1, insensitive.checkIndexOf("abc", 4, ""));
        assertEquals(-1, insensitive.checkIndexOf("abc", Integer.MAX_VALUE, ""));
        assertEquals(-1, insensitive.checkIndexOf("", 0, "a"));
        assertEquals(-1, insensitive.checkIndexOf("ab", 0, "abc"));
        assertEquals(0, insensitive.checkIndexOf("abc", Integer.MIN_VALUE, "ABC"));
        assertEquals(-1, insensitive.checkIndexOf("abc", 1, "ABC"));
        assertEquals(1, insensitive.checkIndexOf("aAaA", 1, "aa"));
        assertEquals(2, insensitive.checkIndexOf("aAaA", 2, "AA"));
        assertEquals(-1, insensitive.checkIndexOf("aAaA", 3, "aa"));
        assertEquals(4, insensitive.checkIndexOf("abAbABx", 0, "abX"));
        assertEquals(0, insensitive.checkIndexOf("\u00E9A", 0, "\u00C9"));
    }

    @Test
    public void testCheckStartsWithEndsWithAndRegionMatchesEdgeCases() {
        assertTrue(IOCase.SENSITIVE.checkStartsWith("abc", ""));
        assertTrue(IOCase.INSENSITIVE.checkStartsWith("abc", ""));
        assertTrue(IOCase.SENSITIVE.checkStartsWith("", ""));
        assertFalse(IOCase.SENSITIVE.checkStartsWith("ab", "abc"));
        assertFalse(IOCase.INSENSITIVE.checkStartsWith("ab", "ABC"));

        assertTrue(IOCase.SENSITIVE.checkEndsWith("abc", ""));
        assertTrue(IOCase.INSENSITIVE.checkEndsWith("abc", ""));
        assertTrue(IOCase.SENSITIVE.checkEndsWith("", ""));
        assertFalse(IOCase.SENSITIVE.checkEndsWith("ab", "abc"));
        assertFalse(IOCase.INSENSITIVE.checkEndsWith("ab", "ABC"));

        assertFalse(IOCase.SENSITIVE.checkRegionMatches("abc", -1, "a"));
        assertFalse(IOCase.INSENSITIVE.checkRegionMatches("abc", -1, "a"));
        assertFalse(IOCase.SENSITIVE.checkRegionMatches("abc", -1, ""));
        assertTrue(IOCase.SENSITIVE.checkRegionMatches("abc", 3, ""));
        assertFalse(IOCase.SENSITIVE.checkRegionMatches("abc", 4, ""));
    }

    @Test
    public void testSerializationRoundTrip() throws Exception {
        for (final IOCase ioCase : IOCase.values()) {
            final ByteArrayOutputStream baos = new ByteArrayOutputStream();
            try (ObjectOutputStream oos = new ObjectOutputStream(baos)) {
                oos.writeObject(ioCase);
            }
            try (ObjectInputStream ois = new ObjectInputStream(new ByteArrayInputStream(baos.toByteArray()))) {
                assertSame(ioCase, ois.readObject());
            }
        }
    }

}
