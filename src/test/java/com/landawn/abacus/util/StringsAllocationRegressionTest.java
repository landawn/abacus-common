package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
public class StringsAllocationRegressionTest {

    @Test
    void allLatin1AccentsMatchCanonicalDecomposition() {
        final StringBuilder source = new StringBuilder();
        final StringBuilder expected = new StringBuilder();
        for (int cp = 0; cp <= 0xff; cp++) {
            final String value = Character.toString(cp);
            final String decomposed = Normalizer.normalize(value, Normalizer.Form.NFD);
            final String base = decomposed.replaceAll("\\p{M}", "");
            assertEquals(base, Strings.stripAccents(value), Integer.toHexString(cp));
            source.append(value);
            expected.append(base);
        }

        assertEquals(expected.toString(), Strings.stripAccents(source.toString()));
        assertEquals("A a E L l y Ø Æ ß", Strings.stripAccents("À ạ E\u0301 Ł ł ÿ Ø Æ ß"));
        assertEquals("cafe 東京\uD801\uDC28 Lodz!".repeat(20), Strings.stripAccents("café 東京\uD801\uDC28 Łódź!".repeat(20)));
        assertEquals("cafe\uD801e", Strings.stripAccents("café\uD801e\u0301"));
        final String unchanged = new String("Æ ß Ø × µ");
        assertSame(unchanged, Strings.stripAccents(unchanged));
        final String mixed = new String("Ø 東京 \uD801\uDC28");
        assertSame(mixed, Strings.stripAccents(mixed));
    }

    @Test
    void titlecaseRetainsDelimitersAndHandlesSplitSurrogatePairs() {
        final String supplementary = "\uD801\uDC28";
        final String words = "::élève\tøst  \u2003ßeta \n" + supplementary + "x::\uD801::\uDC28::";
        assertEquals(Strings.mapWords(words, Strings::capitalize), Strings.capitalizeWords(words));
        for (final String delimiter : List.of("::", "\t", " ", "\uDC28", "\uD801", supplementary, "missing")) {
            assertEquals(Strings.mapWords(words, delimiter, Strings::capitalize), Strings.capitalizeWords(words, delimiter));
        }
        assertEquals("Sseta::École::ßeta", Strings.capitalizeWords("ßeta::école::ßeta", "::", List.of("ßeta")));
        final String unchanged = new String("École  Øst\u2003東京");
        assertSame(unchanged, Strings.capitalizeWords(unchanged));
    }

    @Test
    void trimmedJoinsKeepNullRenderingAndCallbackOrder() {
        final Object nullRenderer = new Object() {
            @Override
            public String toString() {
                return null;
            }
        };
        final Object[] array = { "\t a \r", null, nullRenderer, "\u0000 ", "\u2003 wide \u2003", " \uD800 " };
        final List<Object> list = Arrays.asList(array);
        final String expected = "[a,null,null,,\u2003 wide \u2003,\uD800]";
        assertEquals(expected, Strings.join(array, ",", "[", "]", true));
        assertEquals(expected, Strings.join(list, ",", "[", "]", true));
        assertEquals(expected, Strings.join(list.iterator(), ",", "[", "]", true));
        assertEquals(expected, Strings.join(list, 0, list.size(), ",", "[", "]", true));

        final Map<String, Object> entries = new LinkedHashMap<>();
        entries.put(" a\t", nullRenderer);
        entries.put("\tb ", " z\n");
        assertEquals("[a=null,b=z]", Strings.joinEntries(entries, 0, 2, ",", "=", "[", "]", true));
        final List<String> calls = new ArrayList<>();
        assertEquals("[a=null,b=z]", Strings.joinEntries(entries.entrySet(), ",", "=", "[", "]", true, entry -> {
            calls.add("key");
            return entry.getKey();
        }, entry -> {
            calls.add("value");
            return entry.getValue();
        }));
        assertEquals(List.of("key", "value", "key", "value"), calls);
    }

    @Test
    void slicedAndWrappedJoinsIncludeEveryEmptyAndNullField() {
        final String[] fields = { "head", null, "", "Ø", "tail", "\uD800", " ", null, "家", "end", "" };
        for (final String delimiter : new String[] { "", "-", "\uD83D\uDE00" }) {
            assertEquals("[" + String.join(delimiter, fields) + "]", Strings.join(fields, delimiter, "[", "]"));
            final String slice = String.join(delimiter, Arrays.copyOfRange(fields, 1, 10));
            assertEquals(slice, Strings.join(fields, 1, 10, delimiter));
            assertEquals("<" + slice, Strings.join(fields, 1, 10, delimiter, "<", null));
        }
    }

    @Test
    void longCommonSubstringChecksBothDisjointAndCollidingAlphabets() {
        final String first = "abc".repeat(1000);
        final String second = "xyz".repeat(1000);
        assertEquals("", Strings.longestCommonSubstring(first, second));
        assertEquals("", Strings.longestCommonSubstring(first, "!\"#".repeat(1000)));
        assertEquals("abc", Strings.longestCommonSubstring(first, second + "abc"));
        assertEquals("\uD801\uDC28", Strings.longestCommonSubstring(first + "\uD801\uDC28", second + "\uD801\uDC28"));
        assertEquals("", Strings.longestCommonSubstring(first + "\uD801\uDC28", second + "\uD801\uDC29"));
    }

    @Test
    void validationKeepsCaseVariantsAndCustomSequences() {
        assertTrue(Strings.isValidUrl("FtP://host/path"));
        assertTrue(Strings.isValidHttpUrl("HTTPS://host/path"));
        assertFalse(Strings.isValidHttpUrl("file:///tmp/name"));
        assertFalse(Strings.isValidEmailAddress("ordinary text"));
        assertNull(Strings.findFirstEmailAddress("ordinary text"));
        assertTrue(Strings.findAllEmailAddresses("ordinary text").isEmpty());
        assertEquals("abc@example.com", Strings.findFirstEmailAddress(new StringBuilder("mail abc@example.com")));
        assertFalse(Strings.isWhitespace(""));
        assertTrue(Strings.isWhitespace(" \t\u2003\n"));
        assertFalse(Strings.isWhitespace("\u00a0"));
        assertTrue(Strings.isWhitespace(new StringBuilder(" \t\u2003\n")));
    }
}
