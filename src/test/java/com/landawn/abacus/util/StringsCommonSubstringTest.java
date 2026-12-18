package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class StringsCommonSubstringTest {
    private static final String FACE = "\uD83D\uDE00";
    private static final String MAX = "\uDBFF\uDFFF";

    @Test
    void aShortMatchDoesNotRequireEitherWholeInputAsAString() {
        final CharSequence longText = new SliceOnly(FACE.repeat(16_384) + "tail" + MAX);
        final CharSequence suffix = new SliceOnly("tail" + MAX);
        assertEquals("tail" + MAX, Strings.longestCommonSubstring(longText, suffix));
        assertEquals("tail" + MAX, Strings.longestCommonSubstring(suffix, longText));
        assertEquals("tail", Strings.longestCommonSubstring(new SliceOnly("prefix-tail"), new SliceOnly("tail")));
    }

    @Test
    void wholeSubstringMatchesNeverUseTheMiddleOfASurrogatePair() {
        final String text = "left" + FACE + "right";
        assertEquals("left", Strings.longestCommonSubstring(text, "left\uD83D"));
        assertEquals("right", Strings.longestCommonSubstring("\uDE00right", text));
        assertEquals("left\uD83D", Strings.longestCommonSubstring(text + "left\uD83D", "left\uD83D"));
        assertEquals(FACE + "right", Strings.longestCommonSubstring(FACE + "right", text));
    }

    @Test
    void suffixOrderingHandlesReservedValuesHighBitsAndTheLargestUnicodeSymbol() {
        final String common = ("\u0000\u0001\u07FD\u07FE\u0800\uFFFF" + MAX).repeat(100);
        final String a = "a".repeat(400) + common + "b".repeat(400);
        final String b = "c".repeat(400) + common + "d".repeat(400);
        assertEquals(common, Strings.longestCommonSubstring(new SliceOnly(a), new SliceOnly(b)));
        assertEquals(common, Strings.longestCommonSubstring(new StringBuilder(b), new StringBuffer(a)));
    }

    @Test
    void equalLengthTiesChooseTheFirstOccurrenceInTheFirstInputByCodePoint() {
        final String first = (MAX + FACE).repeat(300);
        final String second = "xy".repeat(300);
        final String a = first + "!" + second;
        final String b = second + "?" + first;

        assertEquals(first, Strings.longestCommonSubstring(a, b));
        assertEquals(second, Strings.longestCommonSubstring(b, a));
        assertEquals("", Strings.longestCommonSubstring("\uD83D", FACE));
        assertEquals("\uD83D", Strings.longestCommonSubstring("\uD83Dx", "y\uD83D"));
    }

    private record SliceOnly(String text) implements CharSequence {
        @Override
        public int length() {
            return text.length();
        }

        @Override
        public char charAt(final int index) {
            return text.charAt(index);
        }

        @Override
        public CharSequence subSequence(final int start, final int end) {
            return text.substring(start, end);
        }

        @Override
        public String toString() {
            throw new AssertionError("Only the matching slice should be materialized");
        }
    }
}
