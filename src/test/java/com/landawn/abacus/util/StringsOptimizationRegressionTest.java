package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.lang.management.ManagementFactory;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Behavior contracts for performance and allocation changes. */
@Tag("unit")
public class StringsOptimizationRegressionTest {

    @Test
    void accentRemovalLeavesEastAsianTextIntactAndChecksTheRemainingCodePoints() {
        final StringBuilder text = new StringBuilder("prefix");
        for (final int[] range : new int[][] { { 0x3041, 0x3096 }, { 0x309B, 0x30FF }, { 0x3400, 0x9FFF }, { 0xAC00, 0xD7A3 }, { 0xFF01, 0xFF5E } }) {
            for (int codePoint = range[0]; codePoint <= range[1]; codePoint++) {
                text.appendCodePoint(codePoint);
            }
        }

        final String wide = text.toString();
        assertSame(wide, Strings.stripAccents(wide));
        final String tail = "\u3099\u309A\u00C9\u0142\u0301\uD800";
        final String clean = "\u3099\u309AEl\uD800";
        assertEquals(wide + clean, Strings.stripAccents(wide + tail));
        assertEquals(clean + wide + clean, Strings.stripAccents(tail + wide + tail));

        // U+105C9 and U+105E4 have canonical decompositions only on newer JDKs.
        final String supplementary = Character.toString(0x105C9) + Character.toString(0x105E4);
        assertEquals(wide + StringsWhitespaceTest.stripAccentsReference(supplementary), Strings.stripAccents(wide + supplementary));

        // Exhaust the small per-call cache, then end on a plain ASCII span.
        final StringBuilder symbols = new StringBuilder();
        for (int codePoint = 0x2500; codePoint < 0x2940; codePoint++) {
            symbols.appendCodePoint(codePoint);
        }

        final String unchanged = symbols.append("tail").toString();
        assertSame(unchanged, Strings.stripAccents(unchanged));
        assertEquals(unchanged, Strings.stripAccents("\u0344" + unchanged));
    }

    @Test
    void mixedCaseConversionPreservesDigitsAndUnicodeWordBoundaries() {
        final String text = "\u00DC__XML.id-22beta_1!a-\u00DF_O\u03A3";
        assertEquals("\u00FCXml.id22Beta1!ASsO\u03C2", Strings.toCamelCase(text));
        assertEquals("\u00DCXml.id22Beta1!ASsO\u03C2", Strings.toUpperCamelCase(text));
        assertEquals("\u00FC_xml.id_22beta_1!a_\u00DF_o\u03C2", Strings.toSnakeCase(text));
        assertEquals("\u00FC-xml.id-22beta-1!a-\u00DF-o\u03C2", Strings.toKebabCase(text));
        assertEquals("\u00DC_XML.ID_22BETA_1!A_SS_O\u03A3", Strings.toScreamingSnakeCase(text));

        final String uncased = "123\u4E16\u754C\uD83D\uDE00".repeat(512);
        assertSame(uncased, Strings.swapCase(uncased));
        assertEquals(uncased + "aB", Strings.swapCase(uncased + "Ab"));
        assertEquals(uncased + "a\u03C2", Strings.swapCase(uncased + "A\u03A3"));
        assertEquals(uncased + "\uD801\uDC28", Strings.swapCase(uncased + "\uD801\uDC00"));
    }

    @Test
    void asciiSwapPreservesNonlettersAndAUnicodeSuffixStillUsesFullMappings() {
        final StringBuilder text = new StringBuilder();
        final StringBuilder expected = new StringBuilder();
        for (char ch = 0; ch < 128; ch++) {
            text.append(ch);
            expected.append(Strings.swapCase(ch));
        }

        final String input = text.toString().repeat(8);
        final String swapped = expected.toString().repeat(8);
        for (final int length : new int[] { 127, 128, 129, input.length() }) {
            assertEquals(swapped.substring(0, length), Strings.swapCase(input.substring(0, length)));
        }
        assertEquals(swapped + "SS", Strings.swapCase(input + "\u00DF"));
        assertEquals('\u01C6', Strings.swapCase('\u01C5'));
    }

    @Test
    void longStripSetsRespectUnicodePageBoundariesAndUnpairedSurrogates() {
        final String members = "?@\u0FFF\u1000\uFFFF" + Character.toString(0x10000) + Character.toString(0x10FFFF) + "\uD801!\uDC01";
        final String chars = ".".repeat(4096) + "xyz" + members;
        final String padding = "xyz".repeat(128);
        final String edge = padding + members + padding;

        // These include halves of a paired member and a pair made from two unpaired members.
        for (final String middle : List.of("\uD800#\uDC00", "\uD801\uDC01", Character.toString(0x10FFFE), "\u1001", "\uE001")) {
            final String input = edge + middle + edge;
            assertEquals(middle, Strings.strip(input, chars));
            assertEquals(middle + edge, Strings.stripStart(input, chars));
            assertEquals(edge + middle, Strings.stripEnd(input, chars));
            assertSame(middle, Strings.strip(middle, chars));
        }

        assertEquals("", Strings.strip(edge, chars));
    }

    @Test
    void arrayStrippingSharesMembershipWithoutSharingBoundaries() {
        final String max = Character.toString(Character.MAX_CODE_POINT);
        final String chars = ".".repeat(2048) + "xyz" + max + "\uD801!\uDC01";
        final String[] tokens = { "x", "y", "z", max, "\uD801", "\uDC01" };
        final String[] inputs = new String[512];
        final String[] expected = new String[inputs.length];
        final String[] leading = new String[inputs.length];
        final String[] trailing = new String[inputs.length];

        for (int i = 1; i < inputs.length; i++) {
            final String token = tokens[i % tokens.length];
            final String text = i % 2 == 0 ? "keep" : "\uD801\uDC01";
            inputs[i] = token + text + token;
            expected[i] = text;
            leading[i] = text + token;
            trailing[i] = token + text;
        }

        final String[] starts = inputs.clone();
        final String[] ends = inputs.clone();
        Strings.stripEach(inputs, chars);
        Strings.stripStartEach(starts, chars);
        Strings.stripEndEach(ends, chars);

        assertArrayEquals(expected, inputs);
        assertArrayEquals(leading, starts);
        assertArrayEquals(trailing, ends);
    }

    @Test
    void compactJoinsHandleMoreThanIntegerMaxOccurrencesAndTrimmedRuns() {
        final int max = Integer.MAX_VALUE;
        final Multiset<String> words = new Multiset<>(LinkedHashMap.class);
        words.add(" ", max);
        words.add("\t", max);
        words.add(" tail ");

        assertEquals("[tail]", Strings.join(words, "", "[", "]", true));
        assertEquals("[]", Strings.join(words, 0, max, "", "[", "]", true));
        assertEquals("", Strings.join(Collections.nCopies(max, ""), null));
        assertEquals("[]", Strings.join(ImmutableList.wrap(Collections.nCopies(max, " ")).reversed(), 3, max, null, "[", "]", true));

        final Multiset<Object> values = new Multiset<>(LinkedHashMap.class);
        values.add('\n', max);
        values.add('\t', max);
        values.add(-0d, 2);

        assertEquals("[-0.0-0.0]", Strings.join(values, "", "[", "]", true));
        assertEquals("[]", Strings.join(Collections.nCopies(max, ' '), 3, max, null, "[", "]", true));

        final Multiset<String> oversized = new Multiset<>(LinkedHashMap.class);
        oversized.add("first");
        oversized.add("next", max);
        assertThrows(OutOfMemoryError.class, () -> Strings.join(oversized, ""));
        assertThrows(OutOfMemoryError.class, () -> Strings.join(Collections.nCopies(max, null), ","));
    }

    @Test
    void compactJoinsKeepVisibleSeparatorsAndEveryCustomConversion() {
        final int[] conversions = { 0 };
        final Object changing = new Object() {
            @Override
            public String toString() {
                return ++conversions[0] % 2 == 0 ? null : " x ";
            }
        };

        final Multiset<Object> entries = new Multiset<>(LinkedHashMap.class);
        entries.add(" ", 7);
        entries.add(changing, 20);
        entries.add(null, 3);
        entries.add("\uD800", 6);

        final String rendered = "x/null/".repeat(10);
        assertEquals("[///" + rendered + "null/null/null/\uD800/\uD800]", Strings.join(entries, 4, 32, "/", "[", "]", true));
        assertEquals(20, conversions[0]);
        assertEquals(rendered + "x", Strings.join(Collections.nCopies(21, changing), "/", null, null, true));
        assertEquals(41, conversions[0]);
        assertEquals("[" + "null/x/".repeat(7) + "null/x]", Strings.join(Collections.nCopies(40, changing), 19, 35, "/", "[", "]", true));
        assertEquals(57, conversions[0]);
    }

    @Test
    void joinedCompactRunsRetainTheirDelimitersAtBothRangeBoundaries() {
        final Multiset<String> entries = new Multiset<>(LinkedHashMap.class);
        entries.add(" x ", 22);

        assertEquals("[x" + "/x".repeat(21) + "]", Strings.join(entries, "/", "[", "]", true));
        assertEquals(" x " + ": x ".repeat(15), Strings.join(entries, 4, 20, ":"));
        assertEquals("x/x/x", Strings.join(Collections.nCopies(3, " x "), "/", null, null, true));

        entries.add("y", 10);
        assertEquals("x" + "/x".repeat(14) + "/y", Strings.join(entries, 7, 23, "/", null, null, true));
    }

    @Test
    void repeatedEnumAndNumberConversionsCanVaryOnEachOccurrence() {
        enum Label {
            VALUE;

            private int index;

            @Override
            public String toString() {
                return Integer.toString(++index);
            }
        }

        final java.util.concurrent.atomic.AtomicInteger number = new java.util.concurrent.atomic.AtomicInteger() {
            @Override
            public String toString() {
                return Integer.toString(incrementAndGet());
            }
        };
        Label.VALUE.index = 0;

        for (final Object element : List.of(Label.VALUE, number)) {
            final Multiset<Object> values = new Multiset<>(LinkedHashMap.class);
            values.add(element, 16);

            assertEquals("1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16", Strings.join(values, ","));
            assertEquals("[17, 18, 19]", N.toString(Collections.nCopies(3, element)));
            assertEquals("20,21,22,23,24,25,26,27,28,29,30,31,32,33,34,35", Strings.join(Collections.nCopies(16, element), ","));
            assertEquals("[36, 37, 38, 39, 40, 41, 42, 43, 44, 45, 46, 47, 48, 49, 50, 51]", N.toString(values));
        }
    }

    @Test
    void compactRangeRejectsEarlyExhaustionAfterRenderingChangesALaterCount() {
        final Multiset<Object> entries = new Multiset<>(LinkedHashMap.class);
        entries.add(new Object() {
            @Override
            public String toString() {
                // Mutate a later occurrence count without changing the set of distinct keys.
                entries.setCount("last", 1);
                return "first";
            }
        });
        entries.add("last", 31);

        assertThrows(java.util.NoSuchElementException.class, () -> Strings.join(entries, 0, 32, ","));
    }

    @Test
    void fullMapJoinsConsumeTheIteratorEvenWhenTheSizeHintIsStale() {
        final Map<String, Integer> entries = new LinkedHashMap<>();
        entries.put("a", 1);
        entries.put("b", 2);

        for (final int estimate : new int[] { 0, 1, 3 }) {
            final Map<String, Integer> map = new java.util.AbstractMap<>() {
                @Override
                public int size() {
                    return estimate;
                }

                @Override
                public java.util.Set<Entry<String, Integer>> entrySet() {
                    return entries.entrySet();
                }
            };

            assertEquals("a=1, b=2", Strings.joinEntries(map));
            assertEquals("a=1/b=2", Strings.joinEntries(map, "/"));
            assertEquals("a:1/b:2", Strings.joinEntries(map, "/", ":"));
            assertEquals("[a:1/b:2]", Strings.joinEntries(map, "/", ":", "[", "]"));
            assertEquals("[a:1/b:2]", Strings.joinEntries(map, "/", ":", "[", "]", true));
        }

        assertEquals("a=1", Strings.joinEntries(entries, 0, 1, ","));
        assertThrows(IndexOutOfBoundsException.class, () -> Strings.joinEntries(entries, 0, 3, ","));
    }

    @Test
    void emptyMapJoinsValidateTheRangeBeforeReturningTheAffixes() {
        for (final Map<?, ?> entries : Arrays.asList(null, Collections.emptyMap())) {
            assertEquals("", Strings.joinEntries(entries, 0, 0, ","));
            assertEquals("[]", Strings.joinEntries(entries, 0, 0, ",", "=", "[", "]", true));
            assertThrows(IndexOutOfBoundsException.class, () -> Strings.joinEntries(entries, 0, 1, ","));
            assertThrows(IndexOutOfBoundsException.class, () -> Strings.joinEntries(entries, 1, 1, ",", "=", "[", "]"));
            assertThrows(IndexOutOfBoundsException.class, () -> Strings.joinEntries(entries, -1, 0, ",", "=", "[", "]", false));
        }
    }

    @Test
    void entryJoiningProbesOncePerElementAndOnceAtEnd() {
        final int[] probes = { 0 };
        final Iterable<String> entries = () -> new Iterator<>() {
            final Iterator<String> values = List.of("a", "b").iterator();

            @Override
            public boolean hasNext() {
                probes[0]++;
                return values.hasNext();
            }

            @Override
            public String next() {
                return values.next();
            }
        };
        assertEquals("a=1,b=1", Strings.joinEntries(entries, ",", "=", s -> s, String::length));
        assertEquals(3, probes[0]);
    }

    @Test
    void nestedDelimitersRespectOverlapsAndUnclosedParentsAtTheLimit() {
        final String text = "<<a<<b>><<c>><<d>>>>";
        final Strings.DelimiterMatchMode mode = Strings.DelimiterMatchMode.OUTERMOST_ONLY;
        assertEquals(List.of("b", "c"), Strings.substringsBetween(text, 0, text.length() - 1, "<<", ">>", mode, 2));
        assertEquals(List.of("a<<b>><<c>><<d>>"), Strings.substringsBetween(text, 0, text.length(), "<<", ">>", mode, 2));
        assertEquals(List.of("a", "z"), Strings.substringsBetween("ababcabzbc", "ab", "bc", mode));
    }

    @Test
    public void suffixArrayTiesUseEarliestMatchAcrossRepeatedRanks() {
        for (final String symbol : new String[] { "a", Character.toString(0x1F601) }) {
            final String first = symbol.repeat(2048);
            final String second = "b".repeat(2048);
            assertEquals(first, Strings.longestCommonSubstring(first + "-" + second, second + "/" + first));
            assertEquals(second, Strings.longestCommonSubstring(second + "/" + first, first + "-" + second));
        }
    }

    @Test
    public void membershipScanTracksOnlyTheFirstHitInEachDirection() {
        final String text = "z".repeat(1024) + "a" + "z".repeat(1024);
        final char[] candidates = { 'x', 'y', 'a', 'a', 'z', 'z', (char) 65535, (char) 0 };
        assertEquals(1024, Strings.maxIndexOfAll(text, candidates));
        assertEquals(1024, Strings.minLastIndexOfAll(text, candidates));
    }

    @Test
    void tokenSearchPreservesLocalBoundariesAndBounds() {
        final Random random = new Random(20261019);

        for (int test = 0; test < 500; test++) {
            final String delimiter = test % 3 == 0 ? "a".repeat(16 + random.nextInt(64)) + "b" : randomText(random, 1 + random.nextInt(24));
            final String token = test % 5 == 0 ? "" : test % 3 == 0 ? "a".repeat(1 + random.nextInt(24)) : randomText(random, random.nextInt(24));
            final String text = test % 3 == 0 ? "a".repeat(2048) + delimiter + token + delimiter + "a".repeat(64)
                    : randomText(random, 256) + delimiter + token + delimiter + randomText(random, 64);
            final int bound = random.nextInt(text.length() + 20) - 10;

            assertEquals(referenceToken(text, token, delimiter, bound, false), Strings.StrUtil.indexOfTokenIgnoreCase(text, token, delimiter, bound));
            assertEquals(referenceToken(text, token, delimiter, bound, true), Strings.StrUtil.lastIndexOfTokenIgnoreCase(text, token, delimiter, bound));
        }

        assertEquals(3, Strings.StrUtil.indexOfTokenIgnoreCase("BaBaBaB", "A", "BAB"));
        assertEquals(3, Strings.StrUtil.lastIndexOfTokenIgnoreCase("BaBaBaB", "A", "BAB"));
        final String text = "a".repeat(16384);
        final String delimiter = "a".repeat(4096) + "b";
        assertEquals(-1, Strings.StrUtil.indexOfTokenIgnoreCase(text, "a", delimiter));
        assertEquals(-1, Strings.StrUtil.lastIndexOfTokenIgnoreCase(text, "a".repeat(16), delimiter));

        // Supplementary case pairs must still use code-point-aware region matching.
        final String upper = "\uD801\uDC00";
        final String lower = "\uD801\uDC28";
        assertEquals(upper.length(), Strings.StrUtil.indexOfTokenIgnoreCase(upper + "x" + upper, "X", lower));
        assertEquals(1, Strings.StrUtil.lastIndexOfTokenIgnoreCase("|" + upper.repeat(16) + "|", lower.repeat(16), "|"));
    }

    @Test
    void unicodeTokenSearchPreservesSupplementaryOffsetsOverlapsAndMalformedCompatibility() {
        final String upper = "\uD801\uDC00";
        final String lower = "\uD801\uDC28";
        final String[] tokens = { "", "a", lower.repeat(16), lower + "a".repeat(31), "\uD801", "\uDC00", "\uD801\uD801\uDC00" + "a".repeat(32) };
        final String[] delimiters = { "|", upper, "a".repeat(32) + upper, upper + "a".repeat(32), "\uDC00", "\uD801" };

        for (final String token : tokens) {
            for (final String delimiter : delimiters) {
                final String text = "x".repeat(256) + delimiter + token.toUpperCase(Locale.ROOT) + delimiter + delimiter + token + delimiter;
                for (final int bound : new int[] { Integer.MIN_VALUE, -1, 0, 1, 255, 256, 257, text.length() - token.length(), text.length(),
                        Integer.MAX_VALUE }) {
                    assertEquals(referenceToken(text, token, delimiter, bound, false), Strings.StrUtil.indexOfTokenIgnoreCase(text, token, delimiter, bound));
                    assertEquals(referenceToken(text, token, delimiter, bound, true),
                            Strings.StrUtil.lastIndexOfTokenIgnoreCase(text, token, delimiter, bound));
                }
            }
        }

        // Preserve the JDK's comparison even when malformed sequences do not align as Unicode code points.
        final String paired = upper + "a".repeat(33);
        final String malformed = "\uD801" + upper + "a".repeat(32);
        for (final String[] pair : new String[][] { { paired, malformed }, { malformed, paired } }) {
            final String text = "z".repeat(512) + "|" + pair[0] + "|";
            assertEquals(513, Strings.StrUtil.indexOfTokenIgnoreCase(text, pair[1], "|"));
            assertEquals(513, Strings.StrUtil.lastIndexOfTokenIgnoreCase(text, pair[1], "|"));
        }

        // Dense rejected candidates, followed by a real match after switching to the streaming cursors.
        final String delimiter = "a".repeat(1024) + upper;
        final String text = "a".repeat(8192) + delimiter + "A" + delimiter;
        assertEquals(8192 + delimiter.length(), Strings.StrUtil.indexOfTokenIgnoreCase(text, "a", delimiter));
        assertEquals(8192 + delimiter.length(), Strings.StrUtil.lastIndexOfTokenIgnoreCase(text, "a", delimiter));
        assertEquals(-1, Strings.StrUtil.indexOfTokenIgnoreCase(upper.repeat(4096), lower.repeat(32) + "x", "|"));
        assertEquals(-1, Strings.StrUtil.lastIndexOfTokenIgnoreCase(upper.repeat(4096), "x" + lower.repeat(32), "|"));

        final String boundary = upper + ":";
        final String field = upper.repeat(16);
        final String needle = lower.repeat(16);
        final String beforeWindow = "\uD801" + "z".repeat(4096) + boundary + field + boundary + "z".repeat(512);
        assertEquals(4097 + boundary.length(), Strings.StrUtil.indexOfTokenIgnoreCase(beforeWindow, needle, boundary, 4098));
        final String afterWindow = boundary + field + boundary + "z".repeat(4096) + "\uD801";
        assertEquals(boundary.length(), Strings.StrUtil.lastIndexOfTokenIgnoreCase(afterWindow, needle, boundary, 4));

        final String longBoundary = "x".repeat(32) + upper;
        assertEquals(longBoundary.length(), Strings.StrUtil.indexOfTokenIgnoreCase(longBoundary + field, needle, longBoundary));
        assertEquals(0, Strings.StrUtil.lastIndexOfTokenIgnoreCase(field + longBoundary, needle, longBoundary, 10));
        assertEquals(-1, Strings.StrUtil.indexOfTokenIgnoreCase(field + longBoundary, needle, longBoundary, 1));
        assertEquals(-1, Strings.StrUtil.lastIndexOfTokenIgnoreCase(longBoundary + field, needle, longBoundary, longBoundary.length() - 1));

        // With no pairs inside either region, surrogate code units stay literal even if a pair forms across the seam.
        final String unpairedDelimiter = "b".repeat(16) + "\uD801";
        final String unpairedToken = "\uDC00" + "a".repeat(16);
        final String acrossPair = "x".repeat(256) + unpairedDelimiter + unpairedToken + unpairedDelimiter;
        assertEquals(273, Strings.StrUtil.indexOfTokenIgnoreCase(acrossPair, unpairedToken, unpairedDelimiter));
        assertEquals(273, Strings.StrUtil.lastIndexOfTokenIgnoreCase(acrossPair, unpairedToken, unpairedDelimiter));
        assertEquals(-1, Strings.StrUtil.indexOfTokenIgnoreCase(acrossPair, "\uDC28" + "a".repeat(16), unpairedDelimiter));
        assertEquals(-1, Strings.StrUtil.lastIndexOfTokenIgnoreCase(acrossPair, "\uDC28" + "a".repeat(16), unpairedDelimiter));
        assertEquals(-1, Strings.StrUtil.indexOfTokenIgnoreCase("a".repeat(8192), "a", "a".repeat(512) + "\uD801"));
        assertEquals(-1, Strings.StrUtil.lastIndexOfTokenIgnoreCase("a".repeat(8192), "a", "a".repeat(512) + "\uD801"));
        assertEquals(-1, Strings.StrUtil.indexOfTokenIgnoreCase("a".repeat(8192), "a".repeat(16), "a".repeat(512) + "\uD801\uD801\uDC00"));
        assertEquals(-1, Strings.StrUtil.lastIndexOfTokenIgnoreCase("a".repeat(8192), "a".repeat(16), "a".repeat(512) + "\uD801\uD801\uDC00"));
    }

    @Test
    void unicodeTokenSearchRestartsBeforeMalformedTokensAndDelimiterBoundaries() {
        final String upper = "\uD801\uDC00";
        final String lower = "\uD801\uDC28";
        final String paired = upper + "a".repeat(33);
        final String malformed = "\uD801" + upper + "a".repeat(32);
        final String padding = "z".repeat(512);
        final String asciiToken = "b".repeat(16);

        // Each malformed region compares equal under the JDK's regionMatches despite its different alignment.
        // The search must include candidates that start before the unpaired surrogate detected by a cursor.
        for (final String[] fixture : new String[][] { { padding + "|" + malformed + "|" + padding + "|" + paired + "|", paired, "|" },
                { padding + "|" + paired + "|" + padding + "|" + malformed + "|", paired, "|" },
                { padding + malformed + asciiToken + paired + padding, asciiToken, paired },
                { padding + paired + asciiToken + malformed + padding, asciiToken, paired }, { padding + malformed + malformed + padding, "", paired },
                { upper + "|" + lower.repeat(16) + "|" + padding, upper.repeat(16), "|" } }) {
            final String text = fixture[0];
            for (final int bound : new int[] { 0, 1, 2, 511, 512, 513, text.length() / 2, text.length() - 1, text.length() }) {
                assertEquals(referenceToken(text, fixture[1], fixture[2], bound, false),
                        Strings.StrUtil.indexOfTokenIgnoreCase(text, fixture[1], fixture[2], bound));
                assertEquals(referenceToken(text, fixture[1], fixture[2], bound, true),
                        Strings.StrUtil.lastIndexOfTokenIgnoreCase(text, fixture[1], fixture[2], bound));
            }
        }
    }

    @Test
    void unicodeTokenSearchFindsNearbyMatchesWithMalformedTextFartherAway() {
        final String upper = "\uD801\uDC00";
        final String lower = "\uD801\uDC28";
        final String field = upper.repeat(16);
        final String needle = lower.repeat(16);
        final String padding = "z".repeat(16384);
        final String forward = "x|" + field + "|" + padding + "\uD801";
        final String reverse = "\uDC00" + padding + "|" + field + "|x";
        assertEquals(2, Strings.StrUtil.indexOfTokenIgnoreCase(forward, needle, "|"));
        assertEquals(reverse.length() - field.length() - 2, Strings.StrUtil.lastIndexOfTokenIgnoreCase(reverse, needle, "|"));

        final String delimiter = upper + ":";
        final String bmpToken = "abcdefghijklmnop";
        assertEquals(1 + delimiter.length(),
                Strings.StrUtil.indexOfTokenIgnoreCase("x" + delimiter + bmpToken + delimiter + padding + "\uD801", bmpToken, delimiter));
        final String reverseDelimiter = "\uDC00" + padding + delimiter + bmpToken + delimiter + "x";
        assertEquals(reverseDelimiter.length() - bmpToken.length() - delimiter.length() - 1,
                Strings.StrUtil.lastIndexOfTokenIgnoreCase(reverseDelimiter, bmpToken, delimiter));
    }

    @Test
    void unicodeTokenSearchPreservesPairsAcrossValidationWindows() {
        final String upper = "\uD801\uDC00";
        final String lower = "\uD801\uDC28";
        final String token = lower.repeat(16);
        for (final int offset : new int[] { 63, 64, 191, 192, 447, 448, 8191, 8192 }) {
            final String padding = "z".repeat(offset - 1);
            final String text = padding + "|" + upper.repeat(16) + "|" + padding;
            assertEquals(offset, Strings.StrUtil.indexOfTokenIgnoreCase(text, token, "|"));
            assertEquals(offset, Strings.StrUtil.lastIndexOfTokenIgnoreCase(text, token, "|"));
            assertEquals(-1, Strings.StrUtil.indexOfTokenIgnoreCase(text, token, "|", offset + 1));
            assertEquals(-1, Strings.StrUtil.lastIndexOfTokenIgnoreCase(text, token, "|", offset - 1));

            final String malformed = padding + "|\uD801" + upper + "a".repeat(32) + "|" + padding;
            final String compatible = upper + "a".repeat(33);
            assertEquals(offset, Strings.StrUtil.indexOfTokenIgnoreCase(malformed, compatible, "|"));
            assertEquals(offset, Strings.StrUtil.lastIndexOfTokenIgnoreCase(malformed, compatible, "|"));
        }
    }

    @Test
    void characterMembershipKeepsArgumentPriorityAndDuplicateSemantics() {
        final String text = "b" + "x".repeat(4096) + "a\uD800\uDC00";
        final char[] candidates = { 'a', 'b', 'c', 'd', 'e', 'f', 'g', 'h' };
        assertEquals(4097, Strings.indexOfAny(text, candidates));
        assertEquals(4097, Strings.lastIndexOfAny(text, candidates));
        assertEquals(0, Strings.lastIndexOfAny(text, 4096, candidates));
        assertEquals(-1, Strings.indexOfAny(text, Integer.MAX_VALUE, candidates));
        assertEquals(-1, Strings.lastIndexOfAny(text, Integer.MIN_VALUE, candidates));

        final char[] duplicates = new char[32];
        Arrays.fill(duplicates, 'b');
        duplicates[3] = '\uD800';
        duplicates[7] = '\uDC00';
        assertTrue(Strings.containsAll(text, duplicates));
        duplicates[7] = '\uFFFF';
        assertFalse(Strings.containsAll(text, duplicates));
    }

    @Test
    void extractionHonorsWindowForEveryModeAndReturnsMutableLists() {
        final String text = "prefix [[a][b]] [c] [" + "z".repeat(4096) + "]";

        for (final Strings.DelimiterMatchMode mode : Strings.DelimiterMatchMode.values()) {
            for (int end = 7; end <= 20; end++) {
                for (int max = 0; max <= 4; max++) {
                    final List<IndexRange> ranges = Strings.substringIndicesBetween(text, 7, end, "[", "]", mode, max);
                    assertEquals(Strings.substringIndicesBetween(text.substring(0, end), 7, end, "[", "]", mode, max), ranges);
                    final List<String> expected = new ArrayList<>();
                    for (final IndexRange range : ranges) {
                        expected.add(text.substring(range.start(), range.end()));
                    }
                    assertEquals(expected, Strings.substringsBetween(text, 7, end, "[", "]", mode, max));
                }
            }
        }

        final List<String> empty = Strings.substringsBetween(null, 0, 0, "[", "]", Strings.DelimiterMatchMode.SEQUENTIAL, 1);
        empty.add("mutable");
        assertEquals(List.of("mutable"), empty);
        assertThrows(IndexOutOfBoundsException.class, () -> Strings.substringsBetween(null, 0, 1, "[", "]", Strings.DelimiterMatchMode.SEQUENTIAL, 1));
        assertThrows(IllegalArgumentException.class, () -> Strings.substringsBetween("", 0, 0, "[", "]", null, 0));
        assertNull(Strings.substringAfter(text, "zzz", 20));
        assertEquals("prefix ", Strings.substringBetween(text, "", 7));
    }

    @Test
    void splitLimitsKeepRawEmptyAndTrimCreatedEmptyTokensDistinct() {
        assertArrayEquals(new String[] { "a,,b," }, Strings.split(",,a,,b,", ',', 1));
        assertArrayEquals(new String[] { "a", "b,,c," }, Strings.split(",a,,b,,c,", ',', 2));
        assertArrayEquals(new String[] { "", "a,,b," }, Strings.splitPreserveAllTokens(",a,,b,", ',', 2));
        assertArrayEquals(new String[] { "a::b::" }, Strings.split("::::a::b::", "::", 1));
        assertArrayEquals(new String[] { "a", "b::::c::" }, Strings.split("::a::::b::::c::", "::", 2));
        assertArrayEquals(new String[] { "" }, Strings.split("::  ::", "::", 2, true));
        assertArrayEquals(new String[] { "a", "b \t c " }, Strings.splitOnWhitespace(" a \t b \t c ", 2));
        assertArrayEquals(new String[] { "", "a \t b " }, Strings.splitOnWhitespacePreserveAllTokens(" a \t b ", 2));
        assertArrayEquals(new String[] { "a\uD83D\uDE00b" }, Strings.split("\uD83D\uDE00a\uD83D\uDE00b", "\uD83D\uDE00", 1));
        assertNotSame(Strings.split("a", ',', 1), Strings.split("a", ',', 1));
    }

    @Test
    void wholeStringMatchesReuseLongInputsWithoutSplittingSurrogatePairs() {
        final String text = "abcdefghijklmnop\uD83D\uDE00".repeat(256);
        final String pad = "x".repeat(128);
        for (final String containing : List.of(text + pad, pad + text, pad + text + pad, "(" + text + ")")) {
            assertSame(text, Strings.longestCommonSubstring(containing, text));
            assertSame(text, Strings.longestCommonSubstring(text, containing));
        }

        // A matching prefix is insufficient, and a literal match may start or end inside a pair.
        final String prefix = "abcdefghijklmnop";
        assertEquals(prefix, Strings.longestCommonSubstring(pad + prefix + "Y" + pad, prefix + "Z"));
        assertEquals(prefix, Strings.longestCommonSubstring(prefix + "\uD83D", prefix + "\uD83D\uDE00"));
        assertEquals(prefix, Strings.longestCommonSubstring("\uD83D\uDE00" + prefix, "\uDE00" + prefix));
    }

    @Test
    void longestCommonSubstringReusesEqualInputsAndKeepsSuffixArrayResults() {
        final String text = "ab\uD83D\uDE00".repeat(2048);
        assertSame(text, Strings.longestCommonSubstring(text, text));
        assertSame(text, Strings.longestCommonSubstring(text, new String(text)));
        assertEquals(text, Strings.longestCommonSubstring(new StringBuilder(text), new StringBuilder(text)));
        assertEquals(text, Strings.longestCommonSubstring("x" + text, "y" + text));
        assertEquals("a".repeat(4096), Strings.longestCommonSubstring("a".repeat(4096) + "x", "a".repeat(4096) + "y"));
        assertNull(Strings.longestCommonSubstring(null, text));
    }

    @Test
    void concatenationHandlesExactLargeLengthNullsAndUtf16() {
        final String[] parts = new String[12];
        Arrays.fill(parts, "x".repeat(131072));
        parts[1] = null;
        parts[3] = "\uD800";
        parts[4] = "\uDC00";
        final StringBuilder expected = new StringBuilder();
        for (final String part : parts) {
            if (part != null) {
                expected.append(part);
            }
        }
        assertEquals(expected.toString(), Strings.concatNullToEmpty(parts));
        assertEquals("", Strings.concatNullToEmpty(new String[12]));

        // Reuse the same segment. The logical result exceeds the maximum string size without a large input allocation.
        final String[] excessive = new String[1 << 16];
        Arrays.fill(excessive, "x".repeat(1 << 15));
        final OutOfMemoryError overflow = assertThrows(OutOfMemoryError.class, () -> Strings.concatNullToEmpty(excessive));
        assertTrue(overflow.getMessage().contains("Required string length"));
    }

    @Test
    void shrinkingOperationsPreservePrefixesLimitsAndWhitespaceDefinitions() {
        assertEquals("", Strings.removeAll("a".repeat(8192), 'a'));
        assertEquals("aa", Strings.removeAll("a".repeat(8192), 2, 'a'));
        assertEquals("bc", Strings.removeAll("aaaabaca", 'a'));
        assertEquals("aa", Strings.replace("aaaaaa", 2, "aa", "", -1));
        assertEquals("aaaa", Strings.replace("aaaaaa", 0, "aa", "", 1));
        assertEquals("b", Strings.replaceIgnoreCase("aAaAbAA", 0, "aa", null, -1));
        assertEquals("", Strings.removeWhitespace(" \t\n\u2003".repeat(2048)));
        assertEquals("\u00A0x\u00A0", Strings.removeWhitespace(" \t\u00A0x\u00A0\u2003"));
        assertEquals("prefixab\u00A0\uD801\uDC00", Strings.removeWhitespace("prefix \ta\u2003b\u00A0\uD801\uDC00" + " \t\u2003".repeat(2048)));
        assertEquals("prefixab", Strings.removeWhitespace("prefix \ta\u2003b"));
        assertEquals("prefix", Strings.removeWhitespace("prefix" + " \t\u2003".repeat(2048)));
        assertEquals("x y", Strings.normalizeSpace("\u00A0\u2003x\u00A0\u00A0y \t"));
        assertEquals("", Strings.normalizeSpace("\u00A0\u2003\t".repeat(2048)));
        assertEquals("\uD800 x \uDC00", Strings.normalizeSpace(" \uD800\t x \uDC00 "));
    }

    @Test
    void removingInteriorRunsRespectsOffsetsAndTheLastRetainedCharacter() {
        final String left = " x".repeat(512);
        final String right = "\uD83D\uDE00".repeat(4096);
        assertEquals(left + right, Strings.removeAll(left + " " + right + "  ", left.length(), ' '));
        assertEquals("x".repeat(512) + right, Strings.removeWhitespace(left + "\t" + right + "\n"));

        for (final int count : new int[] { 255, 256, 257, 258, 515, 516, 517, 4096 }) {
            final String fields = ("a" + " ".repeat(64)).repeat(count) + "b";
            final String expected = "a".repeat(count) + "b";
            assertEquals(expected, Strings.removeWhitespace(fields));
            assertEquals(left + expected, Strings.removeAll(left + fields, left.length(), ' '));
            assertEquals(expected + right, Strings.removeAll(fields + right, ' '));
            assertEquals(left + expected, Strings.removeAll(left + fields, left.length(), "  "));

            final String tokens = ("a" + "Ab".repeat(32)).repeat(count) + "b";
            assertEquals(expected, Strings.removeAllIgnoreCase(tokens, "aB"));
            assertEquals("a!".repeat(count) + "b", Strings.replaceAll(tokens, "Ab".repeat(32), "!"));
        }
    }

    @Test
    void characterExclusionChecksTheTailAfterTheSearchWindowsStopGrowing() {
        final String padded = ("a" + " ".repeat(512)).repeat(512);
        assertTrue(Strings.containsNone(padded, 'x', 'y'));
        assertFalse(Strings.containsNone(padded + "y", 'x', 'y'));
    }

    private static com.sun.management.ThreadMXBean allocationCounter() {
        final var bean = ManagementFactory.getThreadMXBean();
        assumeTrue(bean instanceof com.sun.management.ThreadMXBean);
        final com.sun.management.ThreadMXBean counter = (com.sun.management.ThreadMXBean) bean;
        assumeTrue(counter.isThreadAllocatedMemorySupported() && counter.isThreadAllocatedMemoryEnabled());
        return counter;
    }

    @Test
    @Tag("slow-test")
    void asciiWordsInMixedTextDoNotNeedIndividualCaseMappingBuffers() {
        final com.sun.management.ThreadMXBean counter = allocationCounter();
        final String text = "\u00DC_" + "XML-id__22NAME_fooBar_".repeat(4096);
        final String expected = "\u00FC" + "XmlId22NameFooBar".repeat(4096);
        assertEquals(expected, Strings.toCamelCase(text));
        final long before = counter.getCurrentThreadAllocatedBytes();
        final String actual = Strings.toCamelCase(text);
        final long bytes = counter.getCurrentThreadAllocatedBytes() - before;
        assertEquals(expected, actual);
        assertTrue(bytes < 6L * text.length(), "Mixed camel case allocated " + bytes + " bytes");
    }

    @Test
    @Tag("slow-test")
    void tokenAtRequestedBoundDoesNotRequirePatternBuffers() {
        final com.sun.management.ThreadMXBean counter = allocationCounter();
        final String token = "abcd".repeat(8192);
        final String upper = token.toUpperCase(Locale.ROOT);
        final String text = "|" + token + "|" + token + "|";

        for (int i = 0; i < 2; i++) {
            final long before = counter.getCurrentThreadAllocatedBytes();
            final int first = Strings.StrUtil.indexOfToken(text, token, "|", 1);
            final int last = Strings.StrUtil.lastIndexOfToken(text, token, "|", 1);
            final int firstIgnoreCase = Strings.StrUtil.indexOfTokenIgnoreCase(text, upper, "|", 1);
            final int lastIgnoreCase = Strings.StrUtil.lastIndexOfTokenIgnoreCase(text, upper, "|", 1);
            final long bytes = counter.getCurrentThreadAllocatedBytes() - before;
            assertEquals(1, first);
            assertEquals(1, last);
            assertEquals(1, firstIgnoreCase);
            assertEquals(1, lastIgnoreCase);
            if (i > 0) {
                assertTrue(bytes < token.length(), "Exact bounds allocated " + bytes + " bytes");
            }
        }
    }

    @Test
    @Tag("slow-test")
    void removingRepeatedPaddingUsesSpaceForTheSmallResult() {
        final com.sun.management.ThreadMXBean counter = allocationCounter();

        final String input = ("x" + " ".repeat(512) + "y").repeat(12_000);
        final String expected = "xy".repeat(12_000);
        final String withHeader = "ab  ".repeat(256) + input;
        final String expectedWithHeader = "ab".repeat(256) + expected;
        final String group = " ".repeat(512);
        assertEquals(expected, Strings.removeWhitespace(input));
        assertEquals(expected, Strings.removeAll(input, group));
        assertEquals("x.y".repeat(12_000), Strings.replaceAllIgnoreCase(input, group, "."));
        assertEquals(expectedWithHeader, Strings.removeWhitespace(withHeader));

        final long before = counter.getCurrentThreadAllocatedBytes();
        final String out = Strings.removeWhitespace(input);
        final String deleted = Strings.removeAll(input, group);
        final String shorter = Strings.replaceAllIgnoreCase(input, group, ".");
        final String headerOut = Strings.removeWhitespace(withHeader);
        final long bytes = counter.getCurrentThreadAllocatedBytes() - before;
        assertEquals(expectedWithHeader, headerOut);
        assertEquals(expected, out);
        assertEquals(expected, deleted);
        assertEquals("x.y".repeat(12_000), shorter);
        // The unfiltered input would require a temporary char array of over eleven MiB.
        assertTrue(bytes < input.length(), "Removal allocated " + bytes + " bytes");
    }

    @Test
    void unchangedTransformsReuseStringsWithoutChangingIgnoreCaseReplacement() {
        final String text = new String("Hello World");
        assertSame(text, Strings.capitalizeWords(text));
        assertSame(text, Strings.capitalizeWordsFully(text));
        assertSame(text, Strings.capitalizeWords(text, " "));
        assertSame(text, Strings.capitalizeWordsFully(text, " "));
        assertSame(text, Strings.replaceAll(text, "World", "World"));
        assertSame(text, Strings.lenientFormat(text));
        final String lower = new String("helloWorld");
        assertSame(lower, Strings.uncapitalize(lower));
        assertEquals("aa", Strings.replaceAllIgnoreCase("AA", "a", "a"));
        assertEquals("i\u0307stanbul", Strings.uncapitalize("\u0130stanbul"));
        assertEquals("(Object[])null", Strings.lenientFormat("%s", (Object[]) null));
    }

    @Test
    void asciiCamelCaseReusesUnchangedNamesAndPreservesWordBoundaries() {
        for (final String name : List.of("id", "firstName", "aB2c", "2beta", "a.b", "version2Beta", "a".repeat(4096))) {
            assertSame(name, Strings.toCamelCase(name));
        }

        for (final String name : List.of("Id", "FirstName", "A2b", "2Beta", "Version2Beta")) {
            assertSame(name, Strings.toUpperCamelCase(name));
        }

        assertEquals("xmlParser", Strings.toCamelCase(" _XMLParser-"));
        assertEquals("x2.Beta", Strings.toCamelCase("x_\t-2.beta"));
        assertEquals("aB2c", Strings.toCamelCase("aB2C"));
        assertEquals("word", Strings.toCamelCase("word___"));
        assertEquals("", Strings.toUpperCamelCase(" -\t".repeat(1024)));
        assertEquals("aBcDe", Strings.toCamelCase("aBCDe"));
    }

    @Test
    void strictUtf8AcceptsPairedSurrogatesAndStillReportsMalformedInput() {
        for (final String text : new String[] { "", "?", "?\uD83D\uDE00?", "\uD800\uDC00?\uDBFF\uDFFF", "\uFFFD?", "hello? \uD83D\uDE00".repeat(1024) }) {
            assertArrayEquals(text.getBytes(StandardCharsets.UTF_8), Strings.getBytesUtf8Strict(text));
        }
        for (final String text : new String[] { "\uD800", "?\uDC00", "\uD800?", "\uD800\uD800\uDC00", "\uD800\uDC00\uDC00?" }) {
            final IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> Strings.getBytesUtf8Strict(text));
            assertTrue(error.getCause() instanceof CharacterCodingException);
        }
    }

    @Test
    void joinsPreserveConversionCountAndRawSurrogates() {
        final String text = new String("single");
        assertSame(text, Strings.join(List.of(text), ","));
        assertSame(text, Strings.join(List.of(text).iterator(), ","));
        final int[] conversions = { 0 };
        final Object value = new Object() {
            @Override
            public String toString() {
                conversions[0]++;
                return " value ";
            }
        };
        final Iterator<Object> iterator = Arrays.asList(value, value).iterator();
        assertEquals(" value , value ", Strings.join(iterator, ","));
        assertEquals(2, conversions[0]);
        final Object nullString = new Object() {
            @Override
            public String toString() {
                return null;
            }
        };
        assertEquals("null", Strings.join(List.of(nullString), ","));
        assertEquals("null", Strings.join(List.of(nullString).iterator(), ","));
        assertEquals("[null]", Strings.join(List.of(nullString), ",", "[", "]"));
        // trim of a null toString() yields "null" like the untrimmed form (B9, review 2026-11-26)
        assertEquals("null", Strings.join(List.of(nullString), ",", "", "", true));
        final char[] chars = { 'x', '\uD800', '\uDC00', '\uD800', 'y' };
        assertEquals(new String(chars, 1, 3), Strings.join(chars, 1, 4, null, null, ""));
        assertThrows(IndexOutOfBoundsException.class, () -> Strings.join(chars, 0, 6, ""));
    }

    @Test
    void commonAffixesMatchPairwiseContractsForCustomSequencesAndSurrogates() {
        final Random random = new Random(18891);
        for (int test = 0; test < 1000; test++) {
            final String shared = randomText(random, random.nextInt(12));
            final CharSequence[] prefixes = new CharSequence[3 + random.nextInt(6)];
            final CharSequence[] suffixes = new CharSequence[prefixes.length];
            for (int i = 0; i < prefixes.length; i++) {
                prefixes[i] = new StringBuilder(shared + randomText(random, random.nextInt(8)));
                suffixes[i] = new StringBuilder(randomText(random, random.nextInt(8)) + shared);
            }
            String prefix = prefixes[0].toString();
            String suffix = suffixes[0].toString();
            for (int i = 1; i < prefixes.length; i++) {
                prefix = Strings.commonPrefix(prefix, prefixes[i]);
                suffix = Strings.commonSuffix(suffix, suffixes[i]);
            }
            assertEquals(prefix, Strings.commonPrefix(prefixes));
            assertEquals(suffix, Strings.commonSuffix(suffixes));
        }
        assertNull(Strings.commonPrefix(new CharSequence[] { "", null }));
        assertNull(Strings.commonSuffix(new CharSequence[] { "", null }));
        assertEquals("", Strings.commonPrefix(new CharSequence[] { "\uD800x", "\uD800", "\uD800\uDC00" }));
        assertEquals("", Strings.commonSuffix(new CharSequence[] { "x\uDC00", "\uDC00", "\uD800\uDC00" }));
    }

    @Test
    void unicodeCaseCacheKeepsExpansionsAndContextualSigma() {
        final String input = "\u039F\u03A3|\u039F\u03A3\u0391|\u00DF|\u0130|\uFB03|\u00E9|\uD801\uDC28|";
        final String expected = "\u03BF\u03C2|\u03BF\u03C3\u03B1|SS|i\u0307|FFI|\u00C9|\uD801\uDC00|";
        assertEquals(expected.repeat(128), Strings.swapCase(input.repeat(128)));

        final StringBuilder varied = new StringBuilder();
        final StringBuilder mapped = new StringBuilder();
        for (int cp = 128; cp <= Character.MAX_CODE_POINT; cp++) {
            if (Character.isUpperCase(cp) || Character.isTitleCase(cp) || Character.isLowerCase(cp)) {
                final String single = new String(Character.toChars(cp));
                varied.append(single).append('|');
                mapped.append(Character.isLowerCase(cp) ? single.toUpperCase(Locale.ROOT) : single.toLowerCase(Locale.ROOT)).append('|');
            }
        }
        assertEquals(mapped.toString(), Strings.swapCase(varied.toString()));

        // Exercise two/three/four distinct mappings, expansions, and reuse across ASCII text.
        for (final String[] pair : new String[][] { { "\u00E9 abc \u00E8 ", "\u00C9 ABC \u00C8 " },
                { "\u00DF abc \u0130 \uFB03 \u00DF \uFB03 \u0130 ", "SS ABC i\u0307 FFI SS FFI i\u0307 " },
                { "\u00E9 \u00E8 \u00EA \u00EB \u00E9 \u00EB ", "\u00C9 \u00C8 \u00CA \u00CB \u00C9 \u00CB " } }) {
            assertEquals(pair[1].repeat(128), Strings.swapCase(pair[0].repeat(128)));
        }
    }

    @Test
    void trimmedLinesMatchRegexLineBoundariesAndStringTrim() {
        final String input = " \talpha \r\n\r \nbeta\u000B \u000Cgamma\u0085\u00A0delta\u2028\u2029 \t";
        final String[] trimmed = Arrays.stream(input.split("\\R", -1)).map(String::trim).toArray(String[]::new);
        assertArrayEquals(trimmed, Strings.splitToLines(input, true, false));
        assertArrayEquals(Arrays.stream(trimmed).filter(s -> !s.isEmpty()).toArray(String[]::new), Strings.splitToLines(input, true, true));
        assertArrayEquals(new String[] { "" }, Strings.splitToLines("", true, false));
        assertArrayEquals(new String[] { "tail" }, Strings.splitToLines("\n \r\n\t tail  ", true, true));
        assertArrayEquals(new String[0], Strings.splitToLines(" \t", true, true));
        assertArrayEquals(new String[0], Strings.splitToLines(null, true, false));
    }

    @Test
    void centeringKeepsOddPaddingAndLoneSurrogateChars() {
        for (final char padding : new char[] { ' ', '\u00E9', '\u4E2D', '\uD800', '\uDC00' }) {
            for (int width = 1; width < 24; width++) {
                final int left = (width - 1) / 2;
                assertEquals(String.valueOf(padding).repeat(left) + "x" + String.valueOf(padding).repeat(width - left - 1),
                        Strings.center("x", width, padding));
            }
        }
        assertEquals("xxx", Strings.center(null, 3, 'x'));
    }

    private static String randomText(final Random random, final int length) {
        final String alphabet = "aAbBkK\u212A\u0130\u0131\u017F[]| \uD800\uDC00";
        final StringBuilder result = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            result.append(alphabet.charAt(random.nextInt(alphabet.length())));
        }
        return result.toString();
    }

    private static int referenceToken(final String text, final String token, final String delimiter, final int bound, final boolean reverse) {
        for (int i = 0; i <= token.length() - delimiter.length(); i++) {
            if (token.regionMatches(true, i, delimiter, 0, delimiter.length())) {
                return -1;
            }
        }
        final int from = reverse ? Math.min(bound, text.length() - token.length())
                : token.isEmpty() ? Math.min(Math.max(bound, 0), text.length()) : Math.max(bound, 0);
        final int step = reverse ? -1 : 1;
        for (int i = from; i >= 0 && i <= text.length() - token.length(); i += step) {
            final int end = i + token.length();
            if (text.regionMatches(true, i, token, 0, token.length())
                    && (i == 0 || i >= delimiter.length() && text.regionMatches(true, i - delimiter.length(), delimiter, 0, delimiter.length()))
                    && (end == text.length() || text.regionMatches(true, end, delimiter, 0, delimiter.length()))) {
                return i;
            }
        }
        return -1;
    }
}
