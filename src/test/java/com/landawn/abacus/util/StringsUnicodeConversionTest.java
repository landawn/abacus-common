package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.AbstractCollection;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.function.Function;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class StringsUnicodeConversionTest {
    @Test
    void unpairedSurrogateCheckDistinguishesAdjacentPairsFromIsolatedCodeUnits() {
        assertFalse(Strings.containsUnpairedSurrogate(null));
        assertFalse(Strings.containsUnpairedSurrogate(""));
        assertFalse(Strings.containsUnpairedSurrogate("abc\uD800\uDC00\uDBFF\uDFFF"));

        for (final String malformed : List.of("\uD800", "\uDC00", "x\uD800y", "\uDC00\uD800", "\uD800\uDC00\uDC00", "\uD800\uD800\uDC00")) {
            assertTrue(Strings.containsUnpairedSurrogate(malformed));
            assertInstanceOf(CharacterCodingException.class,
                    assertThrows(IllegalArgumentException.class, () -> Strings.getBytesUtf8Strict(malformed)).getCause());
        }
    }

    @Test
    void strictDecoderAcceptsGenuineReplacementCharactersAndReportsMalformedInput() {
        final String text = "\uFFFD\uD83D\uDE00\uFFFD";
        final byte[] valid = text.getBytes(StandardCharsets.UTF_8);

        assertEquals(text, Strings.base64DecodeToStringStrict(Base64.getEncoder().encodeToString(valid)));
        assertEquals(text, Strings.base64UrlDecodeToStringStrict(Base64.getUrlEncoder().encodeToString(valid)));

        valid[valid.length - 1] = (byte) 0xFF;
        final String base64 = Base64.getEncoder().encodeToString(valid);
        final IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, () -> Strings.base64DecodeToStringStrict(base64));
        assertInstanceOf(CharacterCodingException.class, failure.getCause());
    }

    @Test
    void strictEncoderReturnsOnlyTheEncodedBytesAndDoesNotShareOutput() {
        for (final Charset charset : List.of(StandardCharsets.ISO_8859_1, StandardCharsets.UTF_16LE, StandardCharsets.UTF_16)) {
            for (final String text : List.of("", "é", "A\u0000Bé")) {
                final byte[] expected = text.getBytes(charset);
                final byte[] actual = Strings.getBytesStrict(text, charset);

                assertArrayEquals(expected, actual);
                if (actual.length != 0) {
                    actual[0] ^= 1;
                    assertArrayEquals(expected, Strings.getBytesStrict(text, charset));
                }
            }
        }
    }

    @Test
    void bulkCopiesReadOnlyCharBufferWindowWithoutDisturbingItsMark() {
        final CharBuffer buffer = CharBuffer.wrap("XXab\uD83D\uDE00cdYY").position(2).limit(8).slice().asReadOnlyBuffer();
        buffer.mark().position(1).limit(5);

        assertArrayEquals("b\uD83D\uDE00c".toCharArray(), Strings.toCharArray(buffer));
        assertEquals(1, buffer.position());
        assertEquals(5, buffer.limit());
        assertEquals(0, buffer.reset().position());
    }

    @Test
    void charAndCodePointCopiesPreservePairsAndUnpairedSurrogates() {
        for (final String text : List.of("", "Latin-1 é", "中文", "\uD800\uDC00\uDBFF\uDFFF", "x\uDC00\uD800y\uD83D\uDE00\uD800")) {
            for (final CharSequence sequence : List.of(text, new StringBuilder(text), new StringBuffer(text), CharBuffer.wrap(text))) {
                assertArrayEquals(text.toCharArray(), Strings.toCharArray(sequence));
                assertArrayEquals(text.codePoints().toArray(), Strings.toCodePoints(sequence));
            }
        }
    }

    @Test
    void unicodeWordsKeepCaseContextAndFullMappingsAtSeparatorAndCaseBoundaries() {
        assertEquals("οςÉcoleStraße", Strings.toCamelCase("ΟΣ.ÉCOLE---Straße", '.'));
        assertEquals("ος_école_straße", Strings.toSnakeCase("ΟΣ.ÉCOLE---Straße", '.'));
        assertEquals("ΟΣ_ÉCOLE_STRASSE", Strings.toScreamingSnakeCase("ΟΣ.ÉCOLE---Straße", '.'));
        assertEquals("abc-δelta-42", Strings.toKebabCase("abcΔelta/42", '/'));
        assertEquals("SsHallo", Strings.toUpperCamelCase("ß_hallo"));
        assertThrows(IllegalArgumentException.class, () -> Strings.toSnakeCase(null, '\uD800'));

        assertEquals("Sseta::the::::ΟΣ::", Strings.capitalizeWords("ßeta::the::::ΟΣ::", "::", Set.of("ßeta", "the")));
        assertEquals("The::the::::Ος::", Strings.capitalizeWordsFully("THE::THE::::ΟΣ::", "::", Set.of("the")));
        assertEquals("::the::", Strings.capitalizeWordsFully("::THE::", "::", Set.of("the")));
    }

    @Test
    void deletionRunsPreserveBothSidesOfTheSearchWindowAndRespectLimits() {
        final String prefix = "\u03B2ab";
        final String padding = "ab".repeat(32_768);
        final String input = prefix + padding;
        assertEquals(prefix, Strings.replace(input, prefix.length(), "ab", null, Integer.MIN_VALUE));
        assertEquals(prefix + "ab", Strings.replace(input, prefix.length(), "ab", "", 32_767));
        assertEquals(prefix + "xy", Strings.replace(input + "xabababy", prefix.length(), "ab", "", -1));
        assertEquals(prefix + "xAby", Strings.replaceIgnoreCase(input + "xAbaBAbAby", prefix.length(), "ab", "", 32_771));
        assertEquals(prefix + "xy", Strings.replaceIgnoreCase(input + "xAbaBAbAby", prefix.length(), "ab", "", -1));
        assertEquals(prefix + "x", Strings.replace(input + "x", prefix.length(), "ab", null, -1));
    }

    @Test
    void oneUnitCountingAndReplacementUseLiteralUtf16CodeUnits() {
        final String text = "\uD801\uDC00\uD801x".repeat(64);
        assertEquals(128, Strings.countMatches(text, "\uD801"));
        assertEquals("!\uDC00!x".repeat(64), Strings.replace(text, -1, "\uD801", "!", Integer.MIN_VALUE));
        assertEquals("\u03B2b\u03B2", Strings.replaceAll("aba", "a", "\u03B2"));
        assertSame(text, Strings.replaceAll(text, "a", "\u03B2"));
        assertEquals("aAa", Strings.replace("aaa", 1, "a", "A", 1));
    }

    @Test
    void fullyCapitalizedExclusionsScaleWithDistinctWordsAndPreserveRootLocaleMatching() {
        final Multiset<String> exclusions = new Multiset<>(LinkedHashMap.class);
        exclusions.add("THE", Integer.MAX_VALUE);
        exclusions.add(null);
        exclusions.add("end");
        assertEquals("The the end", Strings.capitalizeWordsFully("THE tHe End", " ", exclusions));
        assertEquals("The the End", Strings.capitalizeWordsFully("THE tHe End", " ", Collections.nCopies(Integer.MAX_VALUE, "THE")));

        final AbstractCollection<String> saturated = new AbstractCollection<>() {
            @Override
            public int size() {
                return Integer.MAX_VALUE;
            }

            @Override
            public Iterator<String> iterator() {
                return List.of("THE", "The", "\u039F\u03A3").iterator();
            }
        };

        assertEquals("The the \u03BF\u03C2 \u039F\u03C3", Strings.capitalizeWordsFully("THE tHe \u039F\u03A3 \u03BF\u03C3", " ", saturated));
    }

    @Test
    void mapperPreservesWhitespaceButVisitsEmptyLiteralTokensInOrder() {
        final List<String> visited = new ArrayList<>();
        final Function<String, String> mapper = word -> {
            visited.add(word);
            return "[" + word + "]";
        };

        final String sentence = "\u2000a \tβ  c\n";
        assertEquals("\u2000[a] \t[β]  [c]\n", Strings.mapWords(sentence, mapper));
        assertEquals(List.of("a", "β", "c"), visited);
        assertSame(sentence, Strings.mapWords(sentence, Function.identity()));

        visited.clear();
        final String tokens = "::a::::β::";
        assertEquals("[]::a::[]::[β]::[]", Strings.mapWords(tokens, "::", Set.of("a"), mapper));
        assertEquals(List.of("", "", "β", ""), visited);
        assertSame(tokens, Strings.mapWords(tokens, "::", Function.identity()));

        visited.clear();
        assertThrows(NullPointerException.class, () -> Strings.mapWords(tokens, "::", word -> {
            visited.add(word);
            return "a".equals(word) ? null : word;
        }));
        assertEquals(List.of("", "a"), visited);
    }

    @Test
    void sortAndSeededShuffleTreatPairsAndLoneUnitsAsCodePoints() {
        for (final String source : List.of("z\uD800a\uDC00", "\uD83D\uDE00Z\uD800x\uDC00", "\uDBFF\uDFFF")) {
            final int[] expected = source.codePoints().sorted().toArray();
            assertEquals(new String(expected, 0, expected.length), Strings.sort(source));

            final int[] shuffled = source.codePoints().toArray();
            N.shuffle(shuffled, new Random(1234));
            assertEquals(new String(shuffled, 0, shuffled.length), Strings.shuffle(source, new Random(1234)));
        }
    }

    @Test
    void indicConjunctLookbehindCoversEveryLinkerAndExtendInTheBundledTables() {
        // GB9c uses the preceding grapheme property to avoid looking up Indic
        // properties for ordinary neighbours. Guard that shortcut on data updates.
        for (int codePoint = 0; codePoint <= Character.MAX_CODE_POINT; codePoint++) {
            final byte indic = Unicode17Data.indicConjunctBreakProperty(codePoint);
            if (indic == Unicode17Data.INCB_EXTEND || indic == Unicode17Data.INCB_LINKER) {
                final byte grapheme = Unicode17Data.graphemeBreakProperty(codePoint);
                assertTrue(grapheme == Unicode17Data.GCB_EXTEND || grapheme == Unicode17Data.GCB_ZWJ, Integer.toHexString(codePoint));
            }
        }

        assertEquals(1, Strings.displayWidth("\u0915\u094D\u0937"));
        assertEquals(1, Strings.displayWidth("\u0915\u094D\u200D\u0937"));
        assertEquals(2, Strings.displayWidth("\u0915\u0937"));
        assertEquals(1, Strings.displayWidth("\u0D4E"));
        assertEquals(1, Strings.displayWidth("\u0D4E\u0D15"));
    }
}
