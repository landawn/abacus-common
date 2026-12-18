package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Locale;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
public class StringsPerformanceRegressionTest {

    @Test
    void shortSplitsKeepEmptyFieldsSeparateFromMissingFields() {
        assertArrayEquals(new String[] { "", "" }, Strings.splitPreserveAllTokens("::", "::"));
        assertArrayEquals(new String[] { "", "" }, Strings.split(" , ", ',', true));
        assertArrayEquals(new String[] { "a" }, Strings.split(",,a,,", ','));
        assertArrayEquals(new String[] { "a", "b,c," }, Strings.split(",a,,b,c,", ',', 2));
        assertArrayEquals(new String[] { "", "a::" }, Strings.splitPreserveAllTokens("::a::", "::", 2));
        assertArrayEquals(new String[] { "a", "b c" }, Strings.splitOnWhitespace("  a  b c  ", 2, true));
        assertArrayEquals(new String[] { "", "", "" }, Strings.splitOnWhitespacePreserveAllTokens(" \t"));
        assertArrayEquals(new String[] { "", "" }, Strings.splitToLines("\r\n"));
        assertArrayEquals(new String[] { "a", "b" }, Strings.splitToLines(" \r\n a \n \u2028 b ", true, true));
        assertArrayEquals(new String[] { "a", "b", "" }, Strings.splitToLines("a\r\nb\r\n"));
        assertArrayEquals(new String[0], Strings.splitToLines("\n  \r\n", true, true));
    }

    @Test
    void stringArrayJoinRetainsNullRenderingTrimAndSliceContracts() {
        final String[] values = { "", " a ", null, "\u4E2D", "\uD800", "\uDC00", "" };
        for (final String delimiter : new String[] { null, "", ", ", "\u00A0", "\uD83D\uDE00" }) {
            final String expected = String.join(delimiter == null ? "" : delimiter, values);
            assertEquals(expected, Strings.join(values, delimiter));
            assertEquals(expected, Strings.join(values, 0, values.length, delimiter, null, "", false));
            assertEquals("[" + expected + "]", Strings.join(values, delimiter, "[", "]"));
        }

        assertEquals("a,null,\u4E2D", Strings.join(values, 1, 4, ",", true));
        assertEquals(" a ,null,\u4E2D", Strings.join(values, 1, 4, ","));
        assertThrows(IndexOutOfBoundsException.class, () -> Strings.join(values, 0, values.length + 1, ","));
        final String[] many = new String[65_537];
        Arrays.fill(many, "");
        many[many.length - 1] = "last";
        assertEquals("last", Strings.join(many, ""));
    }

    @Test
    void centerRestartsThePatternAndAccountsForRoundedSurrogateBoundaries() {
        for (final String pattern : new String[] { null, "", "*", "\uD800", "xy", "\uD83D\uDE00", "a\uD83D\uDE00", "\uD83D\uDE00b" }) {
            for (final String input : new String[] { null, "", "abc", "\uD83D\uDE00" }) {
                final String text = input == null ? "" : input;
                for (int width = 0; width <= 40; width++) {
                    final String withLeft = Strings.padStart(text, text.length() + Math.max(0, width - text.length()) / 2, pattern);
                    assertEquals(Strings.padEnd(withLeft, width, pattern), Strings.center(input, width, pattern));
                }
            }
        }
    }

    @Test
    void uncapitalizeUsesRootMappingAndPreservesUnchangedStrings() {
        for (int i = 0; i <= 0xFF; i++) {
            final String first = String.valueOf((char) i);
            final String lower = first.toLowerCase(Locale.ROOT);
            final String input = first + "\u0130Ab\uD83D\uDE00";
            assertEquals(lower, Strings.uncapitalize(first));
            assertEquals(lower + input.substring(1), Strings.uncapitalize(input));
            if (first.equals(lower)) {
                assertSame(input, Strings.uncapitalize(input));
            }
        }

        assertEquals("i\u0307stanbul", Strings.uncapitalize("\u0130stanbul"));
        assertEquals("\uD801\uDC28Name", Strings.uncapitalize("\uD801\uDC00Name"));
    }

    @Test
    void ordinalBoundsUseNonOverlappingMatchesAndRetainZeroWidthBoundaries() {
        assertEquals(2, Strings.ordinalIndexOf("aaaa", "aa", 2));
        assertEquals(0, Strings.lastOrdinalIndexOf("aaaa", "aa", 2));
        assertEquals(-1, Strings.ordinalIndexOf("aaaa", "aa", 3));
        assertEquals(-1, Strings.lastOrdinalIndexOf("aaaa", "aa", Integer.MAX_VALUE));
        assertEquals(2, Strings.ordinalIndexOf("ab", "", 3));
        assertEquals(0, Strings.lastOrdinalIndexOf("ab", "", 3));
        assertThrows(IllegalArgumentException.class, () -> Strings.ordinalIndexOf(null, null, 0));
        assertTrue(Strings.containsNone("a".repeat(1000), 'b'));
        assertFalse(Strings.containsNone("a".repeat(1000) + "\uD83D\uDE00", '\uDE00'));
    }

    @Test
    void fileUrlValidationOnlyRequiresAnExistingRawPathAndNoUserInfo() {
        assertTrue(Strings.isValidUrl("file:///a%20b/%F0%9F%98%80"));
        assertTrue(Strings.isValidUrl("file://host/%00"));
        assertFalse(Strings.isValidUrl("file://host?query=%20"));
        assertFalse(Strings.isValidUrl("file://a%20b@host/file.txt"));
        assertFalse(Strings.isValidUrl("file:///bad%xx"));
    }
}
