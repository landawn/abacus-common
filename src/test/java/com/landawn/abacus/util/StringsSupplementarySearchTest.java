package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.Strings.StrUtil;

@Tag("unit")
class StringsSupplementarySearchTest {
    private static final String DESERET = "\uD801\uDC00";
    private static final String LOWER = "\uD801\uDC28";

    @Test
    void caseInsensitiveSearchCountsAndReplacesNonOverlappingSupplementaryMatches() {
        final String target = DESERET.repeat(127) + "X";
        final String match = LOWER.repeat(127) + "x";
        final String miss = LOWER.repeat(2048);
        final String text = miss + match + "/" + match + miss;
        final int first = miss.length();
        final int last = first + target.length() + 1;

        assertEquals(first, Strings.indexOfIgnoreCase(text, target));
        assertEquals(last, Strings.indexOfIgnoreCase(text, target, first + 1));
        assertEquals(last, Strings.lastIndexOfIgnoreCase(text, target));
        assertEquals(first, Strings.lastIndexOfIgnoreCase(text, target, last - 1));
        assertArrayEquals(new int[] { first, last }, Strings.indicesOfIgnoreCase(text, target).toArray());
        assertArrayEquals(new int[] { last }, Strings.indicesOfIgnoreCase(text, target, first + 1).toArray());
        assertEquals(2, Strings.countMatchesIgnoreCase(text, target));
        assertEquals(miss + "!/!" + miss, Strings.replaceAllIgnoreCase(text, target, "!"));
        assertEquals(miss + match + "/" + miss, Strings.replaceIgnoreCase(text, first + 1, target, "", 1));
        assertEquals(-1, Strings.indexOfIgnoreCase(miss, target));
        assertEquals(-1, Strings.lastIndexOfIgnoreCase(miss, target));

        final String repeated = LOWER.repeat(35);
        final String overlapping = DESERET.repeat(10);
        assertArrayEquals(new int[] { 0, 20, 40 }, Strings.indicesOfIgnoreCase(repeated, overlapping).toArray());
        assertEquals(50, Strings.lastIndexOfIgnoreCase(repeated, overlapping));
    }

    @Test
    void searchAtPartialPairsAndMalformedTextAgreesWithRegionMatches() {
        final String target = "A" + DESERET.repeat(12) + "Z";
        final String match = target.toLowerCase(Locale.ROOT);

        for (final String unpaired : List.of("", "\uDC00", "\uD801", "\uDC00\uD801")) {
            final String text = DESERET.repeat(32) + unpaired + match + DESERET.repeat(128) + match + unpaired + DESERET.repeat(32);
            final List<Integer> matches = new ArrayList<>();
            for (int i = 0; i <= text.length() - target.length(); i++) {
                if (text.regionMatches(true, i, target, 0, target.length())) {
                    matches.add(i);
                }
            }

            for (final int bound : new int[] { 0, 1, 63, 64, 65, 66, text.length() - 65, text.length() - 1, text.length() }) {
                final int first = matches.stream().filter(index -> index >= bound).mapToInt(Integer::intValue).min().orElse(-1);
                final int last = matches.stream().filter(index -> index <= bound).mapToInt(Integer::intValue).max().orElse(-1);
                assertEquals(first, Strings.indexOfIgnoreCase(text, target, bound));
                assertEquals(last, Strings.lastIndexOfIgnoreCase(text, target, bound));
            }
        }
    }

    @Test
    void delimiterContainingSupplementaryLettersSharesTheSameCaseRules() {
        final String delimiter = DESERET.repeat(12);
        final String lowerDelimiter = LOWER.repeat(12);
        final String prefix = "x".repeat(300);
        final String token = prefix + delimiter + "inner";
        assertEquals(-1, StrUtil.indexOfTokenIgnoreCase(token, token, lowerDelimiter));
        assertEquals(-1, StrUtil.lastIndexOfTokenIgnoreCase(token, token, lowerDelimiter));

        final String value = "Word" + DESERET.repeat(10) + "end";
        final String text = prefix + lowerDelimiter + value.toLowerCase(Locale.ROOT) + lowerDelimiter + "rest";
        assertEquals(prefix.length() + delimiter.length(), StrUtil.indexOfTokenIgnoreCase(text, value, delimiter));
        assertEquals(prefix.length() + delimiter.length(), StrUtil.lastIndexOfTokenIgnoreCase(text, value, delimiter));
    }

    @Test
    void aLongSupplementaryTokenCanMatchAtTheOnlyOppositeBoundary() {
        final String token = DESERET.repeat(32);
        final String lower = LOWER.repeat(32);
        final String delimiter = "x".repeat(17);
        final String first = "left" + delimiter + lower;
        final String last = lower + delimiter + "right";

        assertEquals(first.length() - lower.length(), StrUtil.indexOfTokenIgnoreCase(first, token, delimiter));
        assertEquals(0, StrUtil.lastIndexOfTokenIgnoreCase(last, token, delimiter));
        assertEquals(-1, StrUtil.indexOfTokenIgnoreCase(first + "!", token, delimiter));
        assertEquals(-1, StrUtil.lastIndexOfTokenIgnoreCase("!" + last, token, delimiter));

        // A delimiter with a lone surrogate still disqualifies a token containing it.
        final String unpaired = "x".repeat(16) + "\uD801";
        final String invalid = "a".repeat(300) + unpaired.toUpperCase(Locale.ROOT);
        assertEquals(-1, StrUtil.indexOfTokenIgnoreCase(invalid, invalid, unpaired));
        assertEquals(-1, StrUtil.lastIndexOfTokenIgnoreCase(invalid, invalid, unpaired));
    }

    @Test
    void asciiPredicatesVisitEachCharacterOnceEvenWithoutASign() {
        final List<Predicate<CharSequence>> checks = List.of(Strings::isAsciiInteger, Strings::isAsciiNumeric, Strings::isAsciiPrintable,
                Strings::isAsciiAlphanumeric, Strings::isAsciiAlphanumericSpace, Strings::isNumeric, Strings::isNumericSpace, Strings::isAlphanumeric,
                Strings::isAlphanumericSpace);

        for (final Predicate<CharSequence> check : checks) {
            final int[] reads = new int[4];
            final CharSequence digits = new CharSequence() {
                @Override
                public int length() {
                    reads[3]++;
                    return 3;
                }

                @Override
                public char charAt(final int index) {
                    reads[index]++;
                    return "123".charAt(index);
                }

                @Override
                public CharSequence subSequence(final int start, final int end) {
                    throw new AssertionError("No substring required");
                }
            };
            assertTrue(check.test(digits));
            assertArrayEquals(new int[] { 1, 1, 1, 1 }, reads);
        }
    }
}
