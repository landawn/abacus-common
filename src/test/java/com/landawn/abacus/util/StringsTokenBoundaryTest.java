package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.List;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class StringsTokenBoundaryTest {
    @Test
    void splitLimitsSelectRawTokensBeforeTrimmingAndKeepTheRemainder() {
        final String text = ":: ::x::::y::";
        assertArrayEquals(new String[] { " ::x::::y::" }, Strings.split(text, "::", 1));
        assertArrayEquals(new String[] { "", "x::::y::" }, Strings.split(text, "::", 2, true));
        assertArrayEquals(new String[] { "", "x", "y::" }, Strings.split(text, "::", 3, true));
        assertArrayEquals(new String[] { "", "", "x::::y::" }, Strings.splitPreserveAllTokens(text, "::", 3, true));
        assertArrayEquals(new String[] { "", "x", "", "y", "" }, Strings.splitPreserveAllTokens(text.substring(2), "::", true));
        assertArrayEquals(new String[] { "x", "y::" }, Strings.split("x::::y::", ':', 2));
        assertArrayEquals(new String[] { "x", "y\t" }, Strings.splitOnWhitespace("\u2000x \ty\t", 2));
        assertArrayEquals(new String[] { "", "x", "\ty\t" }, Strings.splitOnWhitespacePreserveAllTokens("\u2000x \ty\t", 3));
    }

    @Test
    void literalCodeUnitSplitsAndRemovalIncludeSentinelsAndSurrogateHalves() {
        for (final char ch : new char[] { '\u0000', '\uFFFF', '\uD800', '\uDC00' }) {
            final String formatted = String.valueOf(ch) + "alpha beta" + ch + ch;
            assertArrayEquals(new String[] { "alpha beta" }, Strings.split(formatted, ch));
            assertArrayEquals(new String[] { "", "alpha beta", "", "" }, Strings.splitPreserveAllTokens(formatted, ch));
            assertEquals("alpha beta", Strings.removeAll(formatted, ch));
            assertEquals(ch + "alpha beta", Strings.removeAll(formatted, 1, ch));
        }

        assertArrayEquals(new String[] { "x", "\uDC00" }, Strings.split("x\uD800\uDC00", '\uD800'));
        assertArrayEquals(new String[] { "x", "" }, Strings.splitPreserveAllTokens("x\uD800\uDC00", "\uD800\uDC00"));
    }

    @Test
    void lineTerminatorsAreIndependentOfTrimAndOmissionOptions() {
        for (final String separator : List.of("\r", "\n", "\r\n", "\u000B", "\f", "\u0085", "\u2028", "\u2029")) {
            final String text = separator + " " + separator + " x " + separator;
            assertArrayEquals(new String[] { "", " ", " x ", "" }, Strings.splitToLines(text));
            assertArrayEquals(new String[] { " ", " x " }, Strings.splitToLines(text, false, true));
            assertArrayEquals(new String[] { "", "", "x", "" }, Strings.splitToLines(text, true, false));
            assertArrayEquals(new String[] { "x" }, Strings.splitToLines(text, true, true));
            assertArrayEquals(new String[0], Strings.splitToLines(separator + separator, false, true));
        }
    }

    @Test
    void longRunsAtEdgesAndInTheMiddlePreserveTheCorrectCharacterSet() {
        final String wide = "\u2003".repeat(8192);
        final String input = wide + "\u00A0a" + wide + "b\uD800" + wide;

        assertEquals("a b\uD800", Strings.normalizeSpace(input));
        assertEquals("\u00A0ab\uD800", Strings.removeWhitespace(input));
        assertEquals("\u00A0ab\uD800", Strings.removeAll(input, '\u2003'));
        assertEquals("aaab", Strings.removeAll("a".repeat(8192) + "baaaa", 3, 'a'));
        assertEquals("x", Strings.removeWhitespace(wide + "x" + wide));
        assertSame(input, Strings.removeAll(input, '\u0000'));
    }

    @Test
    void accentRemovalPreservesOriginalSpellingAcrossBlocksAndPrivateUseCharacters() {
        final StringBuilder distinct = new StringBuilder();
        for (int cp = 0x4E00; cp < 0x6500; cp++) {
            distinct.appendCodePoint(cp);
        }

        final String unchanged = "한\u2126≠\uE000\uF8FF\uD800\uD83D\uDE00\uDC00";
        final String prefix = "Ä\u0301";
        final String suffix = "\uE000ł\u0301≠é";
        assertSame(unchanged, Strings.stripAccents(unchanged));
        assertEquals("A" + distinct + unchanged + "\uE000l≠e", Strings.stripAccents(prefix + distinct + unchanged + suffix));

        // An accent and a supplementary character can straddle a scratch-buffer boundary.
        final String body = unchanged + "à\uE000\u0301";
        assertEquals(distinct + (unchanged + "a\uE000").repeat(512), Strings.stripAccents(distinct + body.repeat(512)));
    }

    @Test
    void incompleteAncestorsAllowOnlyTheirOutermostCompleteDescendants() {
        final Strings.DelimiterMatchMode mode = Strings.DelimiterMatchMode.OUTERMOST_ONLY;
        final String[] children = { "a", "b", "c", "d", "e", "f", "g", "[h][i]", "j" };
        final String contents = "[" + String.join("][", children) + "]";
        final String text = "[first][" + contents;
        final List<String> expected = List.of("first", "a", "b", "c", "d", "e", "f", "g", "[h][i]", "j");

        for (int limit = 0; limit <= expected.size(); limit++) {
            final List<IndexRange> indices = Strings.substringIndicesBetween(text, 0, text.length(), "[", "]", mode, limit);
            assertEquals(expected.subList(0, limit), indices.stream().map(r -> text.substring(r.start(), r.end())).toList());
            assertEquals(expected.subList(0, limit), Strings.substringsBetween(text, 0, text.length(), "[", "]", mode, limit));
        }

        final String closed = text + "]";
        assertEquals(List.of("first", contents), Strings.substringsBetween(closed, 0, closed.length(), "[", "]", mode, 2));
        assertEquals(List.of("first", "a", "b"), Strings.substringsBetween(closed, 0, closed.length(), "[", "]", Strings.DelimiterMatchMode.ALL_LEVELS, 3));
    }

    @Test
    void aDeepNestProducesOnlyTheSelectedMatch() {
        final String text = "[".repeat(4096) + "x" + "]".repeat(4096);
        assertEquals(List.of(text.substring(1, text.length() - 1)),
                Strings.substringsBetween(text, 0, text.length(), "[", "]", Strings.DelimiterMatchMode.OUTERMOST_ONLY, 1));
        assertEquals(List.of("x"), Strings.substringsBetween(text, 0, text.length(), "[", "]", Strings.DelimiterMatchMode.ALL_LEVELS, 1));
    }
}
