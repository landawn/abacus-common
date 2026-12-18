package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.StringWriter;
import java.io.Writer;

import org.apache.commons.lang3.StringEscapeUtils;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;
import com.landawn.abacus.util.EscapeUtil.CharSequenceTranslator;

public class EscapeUtilTest extends TestBase {

    @Test
    public void lookupMatchesOnlyCompleteCodePoints() {
        final String pair = "\ud83d\ude00";
        final CharSequenceTranslator single = new EscapeUtil.LookupTranslator(new String[] { "\ud83d", "high" });
        assertEquals(pair + "!", single.translate(pair + "!"));
        assertEquals("high!", single.translate("\ud83d!"));

        final CharSequenceTranslator mixed = new EscapeUtil.LookupTranslator(new String[] { "x\ud83d", "split" }, new String[] { "x", "X" },
                new String[] { "x" + pair + "!", "whole" });
        assertEquals("X" + pair, mixed.translate(new StringBuilder("x" + pair)));
        assertEquals("split?", mixed.translate("x\ud83d?"));
        assertEquals("whole", mixed.translate("x" + pair + "!"));
    }

    @Test
    public void overflowingEntityDoesNotMaterializeTheDigitSequence() throws IOException {
        final CharSequence digits = new CharSequence() {
            @Override
            public int length() {
                return 100_000;
            }

            @Override
            public char charAt(final int index) {
                return switch (index) {
                    case 0 -> '&';
                    case 1 -> '#';
                    case 99_999 -> ';';
                    default -> '9';
                };
            }

            @Override
            public CharSequence subSequence(final int start, final int end) {
                throw new AssertionError("The digit sequence must be scanned in place");
            }
        };

        final StringWriter out = new StringWriter();
        final EscapeUtil.NumericEntityUnescaper numeric = new EscapeUtil.NumericEntityUnescaper();
        assertEquals(0, numeric.translate(digits, 0, out));
        assertEquals("", out.toString());
        assertEquals("A", numeric.translate("&#" + "0".repeat(1000) + "65;"));
        assertEquals("&#2147483648;", numeric.translate("&#2147483648;"));
        assertEquals("&#x80000000;", numeric.translate("&#x80000000;"));
        assertThrows(IllegalArgumentException.class, () -> numeric.translate("&#2147483647;"));
        assertThrows(IllegalArgumentException.class, () -> numeric.translate("&#x7fffffff;"));

        final CharSequenceTranslator strict = new EscapeUtil.NumericEntityUnescaper(EscapeUtil.NumericEntityUnescaper.OPTION.errorIfNoSemiColon);
        assertThrows(IllegalArgumentException.class, () -> strict.translate("&#999999999999"));
    }

    @Test
    public void deepTranslatorChainsKeepOrderAndShortCircuitSharedInputs() throws IOException {
        final CharSequenceTranslator miss = new EscapeUtil.LookupTranslator(new String[] { "x", "X" });
        CharSequenceTranslator chain = miss;
        for (int i = 0; i < 20_000; i++) {
            chain = chain.with(miss);
        }

        chain = chain.with(EscapeUtil.ESCAPE_JAVA);
        assertEquals("X\\nY", chain.translate("x\nY"));

        // There are exponentially many paths. Only the leftmost path should be visited.
        for (int i = 0; i < 500; i++) {
            chain = chain.with(chain);
        }

        final StringWriter out = new StringWriter();
        assertEquals(1, chain.translate("x", 0, out));
        assertEquals("X", out.toString());
        assertEquals("XX", chain.translate("xx"));
    }

    @Test
    public void deepTranslatorChainsVisitSharedNodesInOrderAndHonorOverrides() {
        final CharSequenceTranslator shared = new EscapeUtil.AggregateTranslator() {
            private int calls;

            @Override
            public int translate(final CharSequence input, final int index, final Writer out) throws IOException {
                if (++calls % 2 != 0) {
                    return 0;
                }
                out.write("matched");
                return 1;
            }
        };

        final CharSequenceTranslator miss = new EscapeUtil.LookupTranslator();
        final CharSequenceTranslator repeated = miss.with(shared);
        CharSequenceTranslator chain = repeated.with(miss, repeated, null);
        for (int i = 0; i < 500; i++) {
            chain = miss.with(chain);
        }
        assertEquals("matchedmatched", chain.translate("ab"));
    }

    @Test
    public void directStringEscapesMatchTheWriterForAllUtf16Units() throws IOException {
        final StringBuilder text = new StringBuilder("prefix".repeat(8192));
        for (int i = 0; i <= Character.MAX_VALUE; i++) {
            text.append((char) i);
        }

        text.append("\ud83d\ude00\ud800'\u007f/\u0080\udfff").append("\ud83d\ude06".repeat(8192));
        final String input = text.toString();
        final StringWriter expected = new StringWriter();
        EscapeUtil.ESCAPE_JAVA.translate(input, expected);
        assertEquals(expected.toString(), EscapeUtil.escapeJava(input));

        expected.getBuffer().setLength(0);
        EscapeUtil.ESCAPE_ECMASCRIPT.translate(input, expected);
        assertEquals(expected.toString(), EscapeUtil.escapeEcmaScript(input));

        expected.getBuffer().setLength(0);
        EscapeUtil.ESCAPE_JSON.translate(input, expected);
        assertEquals(expected.toString(), EscapeUtil.escapeJson(input));
    }

    @Test
    public void testEscapeJavaWithSurrogatePairs() {
        String emoji = "Hello 😀 World";
        String escaped = EscapeUtil.escapeJava(emoji);
        assertEquals("Hello \\uD83D\\uDE00 World", escaped);
        assertEquals(emoji, EscapeUtil.unescapeJava(escaped));
    }

    @Test
    public void testUnicodeHandling() {
        String unicode = "Hello 世界 🌍";

        String javaEscaped = EscapeUtil.escapeJava(unicode);
        assertEquals(unicode, EscapeUtil.unescapeJava(javaEscaped));

        String jsonEscaped = EscapeUtil.escapeJson(unicode);
        assertEquals(unicode, EscapeUtil.unescapeJson(jsonEscaped));

        String htmlEscaped = EscapeUtil.escapeHtml4(unicode);
        assertEquals(unicode, EscapeUtil.unescapeHtml4(htmlEscaped));
    }

    @Test
    public void testEscapeJava() {
        assertNull(EscapeUtil.escapeJava(null), "Escaping null should return null");
        assertEquals("", EscapeUtil.escapeJava(""), "Escaping an empty string should return an empty string");
        assertEquals("hello", EscapeUtil.escapeJava("hello"), "String without special characters should remain unchanged");
        assertEquals("Hello World", EscapeUtil.escapeJava("Hello World"));
        assertEquals("\\u4E16\\u754C", EscapeUtil.escapeJava("\u4E16\u754C"));
        assertEquals("He didn't say, \\\"Stop!\\\"", EscapeUtil.escapeJava("He didn't say, \"Stop!\""), "Double quotes should be escaped");
        assertEquals("C:\\\\path\\\\to\\\\file", EscapeUtil.escapeJava("C:\\path\\to\\file"), "Backslashes should be escaped");
        assertEquals("\\n\\t\\b\\r\\f", EscapeUtil.escapeJava("\n\t\b\r\f"), "Control characters should be escaped");
        assertEquals("\\u00E9", EscapeUtil.escapeJava("\u00E9"), "Non-ASCII characters should be Unicode escaped");
        assertEquals("\\u0101", EscapeUtil.escapeJava("\u0101"), "Non-ASCII characters should be Unicode escaped");
    }

    @Test
    public void testEscapeEcmaScript() {
        assertNull(EscapeUtil.escapeEcmaScript(null));
        assertEquals("", EscapeUtil.escapeEcmaScript(""));
        assertEquals("He didn\\'t say, \\\"Stop!\\\"", EscapeUtil.escapeEcmaScript("He didn't say, \"Stop!\""), "Single and double quotes should be escaped");
        assertEquals("<\\/script>", EscapeUtil.escapeEcmaScript("</script>"), "Forward slash should be escaped");
    }

    @Test
    public void testEscapeJson() {
        assertNull(EscapeUtil.escapeJson(null));
        assertEquals("", EscapeUtil.escapeJson(""));
        assertEquals("He didn't say, \\\"Stop!\\\"", EscapeUtil.escapeJson("He didn't say, \"Stop!\""), "Double quotes should be escaped");
        assertEquals("He didn't say", EscapeUtil.escapeJson("He didn't say"), "Single quotes should not be escaped in JSON");
        assertEquals("<\\/script>", EscapeUtil.escapeJson("</script>"), "Forward slash should be escaped in JSON");
        assertEquals("\\b\\f\\n\\r\\t", EscapeUtil.escapeJson("\b\f\n\r\t"), "JSON control characters should be escaped");
    }

    // --- Round-trip tests ---

    @Test
    public void testEscapeUnescapeJava_RoundTrip() {
        String original = "Hello\nWorld\t\"quoted\" \\ \u00E9 \u4E16\u754C";
        assertEquals(original, EscapeUtil.unescapeJava(EscapeUtil.escapeJava(original)));
    }

    @Test
    public void testUnescapeJava() {
        assertNull(EscapeUtil.unescapeJava(null), "Unescaping null should return null");
        assertEquals("", EscapeUtil.unescapeJava(""), "Unescaping an empty string should return an empty string");
        assertEquals("hello", EscapeUtil.unescapeJava("hello"), "String without escapes should remain unchanged");
        assertEquals("He didn't say, \"Stop!\"", EscapeUtil.unescapeJava("He didn't say, \\\"Stop!\\\""), "Escaped double quotes should be unescaped");
        assertEquals("C:\\path\\to\\file", EscapeUtil.unescapeJava("C:\\\\path\\\\to\\\\file"), "Escaped backslashes should be unescaped");
        assertEquals("\n\t\b\r\f", EscapeUtil.unescapeJava("\\n\\t\\b\\r\\f"), "Escaped control characters should be unescaped");
        assertEquals("\u00E9", EscapeUtil.unescapeJava("\\u00E9"), "Unicode escapes should be unescaped");
        assertEquals("'", EscapeUtil.unescapeJava("\\'"), "Escaped single quote should be unescaped");
        assertEquals("\u0025", EscapeUtil.unescapeJava("\\45"), "Octal escapes should be unescaped");
        assertEquals("test", EscapeUtil.unescapeJava("test\\"), "A single trailing backslash should be removed");
        assertThrows(IllegalArgumentException.class, () -> EscapeUtil.unescapeJava("\\u123G"),
                "Invalid hex character in Unicode escape should throw exception");
        assertThrows(IllegalArgumentException.class, () -> EscapeUtil.unescapeJava("\\u123"), "Incomplete Unicode escape should throw exception");
    }

    @Test
    public void testInvalidUnicodeEscape() {
        assertThrows(IllegalArgumentException.class, () -> EscapeUtil.unescapeJava("\\uXXXX"));
    }

    @Test
    public void testIncompleteUnicodeEscape() {
        assertThrows(IllegalArgumentException.class, () -> EscapeUtil.unescapeJava("\\u123"));
    }

    @Test
    public void testEscapeUnescapeEcmaScript_RoundTrip() {
        String original = "Don't stop / \"go\" \\ \n\t";
        assertEquals(original, EscapeUtil.unescapeEcmaScript(EscapeUtil.escapeEcmaScript(original)));
    }

    @Test
    public void testUnescapeEcmaScript() {
        assertNull(EscapeUtil.unescapeEcmaScript(null));
        assertEquals("", EscapeUtil.unescapeEcmaScript(""));
        assertEquals("He didn't say, \"Stop!\"", EscapeUtil.unescapeEcmaScript("He didn\\'t say, \\\"Stop!\\\""));
        assertEquals("</script>", EscapeUtil.unescapeEcmaScript("<\\/script>"));
    }

    @Test
    public void testUnescapeJson() {
        assertNull(EscapeUtil.unescapeJson(null));
        assertEquals("", EscapeUtil.unescapeJson(""));
        assertEquals("He didn't say, \"Stop!\"", EscapeUtil.unescapeJson("He didn't say, \\\"Stop!\\\""));
        assertEquals("</script>", EscapeUtil.unescapeJson("<\\/script>"));
    }

    @Test
    public void testEscapeHtml4() {
        assertNull(EscapeUtil.escapeHtml4(null));
        assertEquals("", EscapeUtil.escapeHtml4(""));
        assertEquals("hello", EscapeUtil.escapeHtml4("hello"));
        assertEquals("&lt;tag&gt;", EscapeUtil.escapeHtml4("<tag>"));
        assertEquals("&quot;bread&quot; &amp; &quot;butter&quot;", EscapeUtil.escapeHtml4("\"bread\" & \"butter\""));
        assertEquals("'", EscapeUtil.escapeHtml4("'"), "Apostrophe is not escaped in HTML4");
        assertEquals("&copy;", EscapeUtil.escapeHtml4("©"), "ISO-8859-1 characters should be escaped");
        assertEquals("&euro;", EscapeUtil.escapeHtml4("€"), "HTML4 extended entities should be escaped");
    }

    @Test
    public void testHtmlEntityEdgeCases() {
        assertEquals("&lt;&lt;&gt;&gt;", EscapeUtil.escapeHtml4("<<>>"));
        assertEquals("<<>>", EscapeUtil.unescapeHtml4("&lt;&lt;&gt;&gt;"));

        String mixed = "Normal & <b>bold</b> text";
        String escaped = EscapeUtil.escapeHtml4(mixed);
        assertEquals("Normal &amp; &lt;b&gt;bold&lt;/b&gt; text", escaped);
        assertEquals(mixed, EscapeUtil.unescapeHtml4(escaped));
    }

    @Test
    public void testEscapeHtml3() {
        assertNull(EscapeUtil.escapeHtml3(null));
        assertEquals("", EscapeUtil.escapeHtml3(""));
        assertEquals("&lt;tag&gt;", EscapeUtil.escapeHtml3("<tag>"));
        assertEquals("&copy;", EscapeUtil.escapeHtml3("©"), "ISO-8859-1 characters should be escaped");
        assertEquals("€", EscapeUtil.escapeHtml3("€"), "HTML4 extended entities should not be escaped in HTML3");
    }

    @Test
    public void testUnescapeHtml4_WithNumericEntity() {
        Assertions.assertEquals("A", EscapeUtil.unescapeHtml4("&#65;"));
    }

    @Test
    public void testUnescapeHtml4_WithHexEntity() {
        Assertions.assertEquals("A", EscapeUtil.unescapeHtml4("&#x41;"));
    }

    @Test
    public void testUnescapeHtml4_WithExtendedEntity() {
        Assertions.assertEquals("©", EscapeUtil.unescapeHtml4("&copy;"));
    }

    @Test
    public void testUnescapeHtml4_UnrecognizedEntity() {
        Assertions.assertEquals("&unknown;", EscapeUtil.unescapeHtml4("&unknown;"));
    }

    @Test
    public void testUnescapeHtml4_DecimalEntity_NoHexDigits() {
        Assertions.assertEquals("&#65", EscapeUtil.unescapeHtml4("&#65"));
    }

    // --- unescapeHtml4: ISO-8859-1 entities round-trip ---

    @Test
    public void testUnescapeHtml4_ISO8859_1_RoundTrip() {
        assertEquals("\u00A9", EscapeUtil.unescapeHtml4("&copy;"));
        assertEquals("\u00AE", EscapeUtil.unescapeHtml4("&reg;"));
        assertEquals("\u00A0", EscapeUtil.unescapeHtml4("&nbsp;"));
    }

    @Test
    public void testEscapeUnescapeHtml4_RoundTrip() {
        String original = "<div class=\"test\">A & B</div>";
        assertEquals(original, EscapeUtil.unescapeHtml4(EscapeUtil.escapeHtml4(original)));
    }

    @Test
    public void testUnescapeHtml4_EmptyEntity() {
        Assertions.assertEquals("&#;", EscapeUtil.unescapeHtml4("&#;"));
    }

    @Test
    public void testUnescapeHtml4_EmptyHexEntity() {
        Assertions.assertEquals("&#x;", EscapeUtil.unescapeHtml4("&#x;"));
    }

    @Test
    public void testUnescapeHtml4() {
        assertNull(EscapeUtil.unescapeHtml4(null));
        assertEquals("", EscapeUtil.unescapeHtml4(""));
        assertEquals("<tag>", EscapeUtil.unescapeHtml4("&lt;tag&gt;"));
        assertEquals("\"bread\" & \"butter\"", EscapeUtil.unescapeHtml4("&quot;bread&quot; &amp; &quot;butter&quot;"));
        assertEquals("©", EscapeUtil.unescapeHtml4("&copy;"));
        assertEquals("€", EscapeUtil.unescapeHtml4("&euro;"));
        assertEquals("<", EscapeUtil.unescapeHtml4("&#60;"), "Decimal numeric entities should be unescaped");
        assertEquals("€", EscapeUtil.unescapeHtml4("&#x20AC;"), "Hexadecimal numeric entities should be unescaped");
        assertEquals("&zzzz;", EscapeUtil.unescapeHtml4("&zzzz;"), "Unrecognized entities should be left alone");
        assertEquals("&#60", EscapeUtil.unescapeHtml4("&#60"), "Numeric entities without a semicolon should not be unescaped by default");
    }

    @Test
    public void testUnescapeHtml3() {
        assertNull(EscapeUtil.unescapeHtml3(null));
        assertEquals("", EscapeUtil.unescapeHtml3(""));
        assertEquals("<tag>", EscapeUtil.unescapeHtml3("&lt;tag&gt;"));
        assertEquals("©", EscapeUtil.unescapeHtml3("&copy;"));
        assertEquals("&euro;", EscapeUtil.unescapeHtml3("&euro;"), "HTML4 extended entities should not be unescaped in HTML3");
    }

    @Test
    public void testEscapeXml10_RemovesUnpairedSurrogates() {
        char highSurrogate = '\uD800';
        String input = "test" + highSurrogate + "end";
        String result = EscapeUtil.escapeXml10(input);
        Assertions.assertFalse(result.contains(String.valueOf(highSurrogate)));
    }

    @Test
    public void testXmlControlCharacterHandling() {
        String withControls = "Text\u0000\u0001\u0002\u0003\u0004";
        String escaped10 = EscapeUtil.escapeXml10(withControls);
        assertEquals("Text", escaped10);

        String escaped11 = EscapeUtil.escapeXml11(withControls);
        assertTrue(escaped11.startsWith("Text"));
    }

    // --- escapeXml10: numeric escaping for control chars in range 0x7f-0x84 and 0x86-0x9f ---

    @Test
    public void testEscapeXml10_NumericEscapeControlRange() {
        // Characters in 0x7f-0x84 and 0x86-0x9f should be numeric-escaped
        String result = EscapeUtil.escapeXml10("\u007F");
        assertTrue(result.contains("&#"));
    }

    @Test
    public void testEscapeXml10_WithInvalidControlChars() {
        String result = EscapeUtil.escapeXml10("Hello\u0000World");
        Assertions.assertFalse(result.contains("\u0000"));
    }

    @Test
    public void testEscapeXml10() {
        assertNull(EscapeUtil.escapeXml10(null));
        assertEquals("", EscapeUtil.escapeXml10(""));
        assertEquals("&lt;test&gt;", EscapeUtil.escapeXml10("<test>"));
        assertEquals("&quot;bread&quot; &amp; &apos;butter&apos;", EscapeUtil.escapeXml10("\"bread\" & 'butter'"));
        assertEquals("", EscapeUtil.escapeXml10("\u0000\u0001\u0008"), "Invalid XML 1.0 characters should be removed");
        assertEquals("\u0085", EscapeUtil.escapeXml10("\u0085"), "Certain control characters should be escaped as numeric entities");
        assertEquals("\t\n\r", EscapeUtil.escapeXml10("\t\n\r"), "Valid XML 1.0 control characters should pass through");
        assertEquals("", EscapeUtil.escapeXml10("\uD800"), "Unpaired high surrogate should be removed");
        assertEquals("a", EscapeUtil.escapeXml10("\uD800a"), "Unpaired high surrogate should be removed, leaving following character");
    }

    // --- escapeXml11: control chars are numeric-escaped ---

    @Test
    public void testEscapeXml11_ControlCharsNumericEscaped() {
        // Characters 0x1-0x8 should be numeric-escaped in XML 1.1
        assertEquals("&#2;", EscapeUtil.escapeXml11("\u0002"));
        assertEquals("&#8;", EscapeUtil.escapeXml11("\u0008"));
    }

    @Test
    public void testEscapeXml11_WithNullByte() {
        String result = EscapeUtil.escapeXml11("Hello\u0000World");
        Assertions.assertFalse(result.contains("\u0000"));
    }

    @Test
    public void testEscapeXml11() {
        assertNull(EscapeUtil.escapeXml11(null));
        assertEquals("", EscapeUtil.escapeXml11(""));
        assertEquals("&lt;test&gt;", EscapeUtil.escapeXml11("<test>"));
        assertEquals("", EscapeUtil.escapeXml11("\u0000"), "Null character should be removed");
        assertEquals("&#1;", EscapeUtil.escapeXml11("\u0001"), "Control characters invalid in XML 1.0 but valid in 1.1 should be escaped");
        assertEquals("&#11;", EscapeUtil.escapeXml11("\u000b"), "Control characters should be escaped");
        assertEquals("\t", EscapeUtil.escapeXml11("\t"), "Valid control characters should pass through");
    }

    // --- escapeXml11: 0xFFFE and 0xFFFF should be removed ---

    @Test
    public void testEscapeXml11_RemovesInvalidChars() {
        assertEquals("", EscapeUtil.escapeXml11("\uFFFE"));
        assertEquals("", EscapeUtil.escapeXml11("\uFFFF"));
    }

    @Test
    public void testEscapeUnescapeXml10_RoundTrip() {
        String original = "<root attr=\"val\">'text' & more</root>";
        assertEquals(original, EscapeUtil.unescapeXml(EscapeUtil.escapeXml10(original)));
    }

    @Test
    public void testUnescapeXml() {
        assertNull(EscapeUtil.unescapeXml(null));
        assertEquals("", EscapeUtil.unescapeXml(""));
        assertEquals("<test>", EscapeUtil.unescapeXml("&lt;test&gt;"));
        assertEquals("\"bread\" & 'butter'", EscapeUtil.unescapeXml("&quot;bread&quot; &amp; &apos;butter&apos;"), "Basic 5 XML entities should be unescaped");
        assertEquals("<", EscapeUtil.unescapeXml("&#60;"), "Numeric entities should be unescaped");
        assertEquals("&nbsp;", EscapeUtil.unescapeXml("&nbsp;"), "Non-basic XML entities should not be unescaped");
    }

    // --- escapeCsv: string with only a quote ---

    @Test
    public void testEscapeCsv_OnlyQuote() {
        assertEquals("\"\"\"\"", EscapeUtil.escapeCsv("\""));
    }

    @Test
    public void testEscapeCsv_MultipleQuotes() {
        String input = "He said \"Hello\" and \"Goodbye\"";
        String result = EscapeUtil.escapeCsv(input);
        Assertions.assertTrue(result.contains("\"\""));
    }

    @Test
    public void testEscapeCsv() {
        assertNull(EscapeUtil.escapeCsv(null));
        assertEquals("", EscapeUtil.escapeCsv(""));
        assertEquals("abc", EscapeUtil.escapeCsv("abc"), "String without special CSV chars should be unchanged");
        assertEquals("\"a,b\"", EscapeUtil.escapeCsv("a,b"), "String with comma should be quoted");
        assertEquals("\"a\"\"b\"", EscapeUtil.escapeCsv("a\"b"), "String with double quote should be quoted and the quote escaped");
        assertEquals("\"a\nb\"", EscapeUtil.escapeCsv("a\nb"), "String with newline should be quoted");
        assertEquals("\"a\rb\"", EscapeUtil.escapeCsv("a\rb"), "String with carriage return should be quoted");
        assertEquals("\"a,\"\"b\n\"", EscapeUtil.escapeCsv("a,\"b\n"), "String with multiple special chars should be correctly escaped");
        assertEquals("\"\"\"abc\"\"\"", EscapeUtil.escapeCsv("\"abc\""), "String containing quotes should have them escaped and be quoted");
    }

    @Test
    public void testCsvComplexCases() {
        assertEquals("", EscapeUtil.escapeCsv(""));

        String complex = "Line 1\nLine 2\rLine 3,\"quoted\"";
        String escaped = EscapeUtil.escapeCsv(complex);
        assertEquals("\"Line 1\nLine 2\rLine 3,\"\"quoted\"\"\"", escaped);
        assertEquals(complex, EscapeUtil.unescapeCsv(escaped));
    }

    @Test
    public void testUnescapeCsv_NotQuoted() {
        Assertions.assertEquals("normal text", EscapeUtil.unescapeCsv("normal text"));
    }

    @Test
    public void testUnescapeCsv_QuotedWithoutSpecialChars() {
        Assertions.assertEquals("\"simple\"", StringEscapeUtils.unescapeCsv("\"simple\""));
        Assertions.assertEquals("simple", EscapeUtil.unescapeCsv("\"simple\""));
    }

    // --- unescapeCsv: malformed (starts with quote, no end quote) ---

    @Test
    public void testUnescapeCsv_MalformedStartsWithQuote() {
        // Starts and doesn't end with quote - should be returned unchanged
        assertEquals("\"abc", EscapeUtil.unescapeCsv("\"abc"));
    }

    // --- unescapeCsv: malformed (ends with quote, no start quote) ---

    @Test
    public void testUnescapeCsv_MalformedEndsWithQuote() {
        assertEquals("abc\"", EscapeUtil.unescapeCsv("abc\""));
    }

    @Test
    public void testEscapeUnescapeCsv_RoundTrip() {
        String original = "field with, comma and \"quotes\"";
        assertEquals(original, EscapeUtil.unescapeCsv(EscapeUtil.escapeCsv(original)));
    }

    @Test
    public void testCsvUnescaper_EmptyString_NoCrash() {
        Assertions.assertEquals("", EscapeUtil.unescapeCsv(""));
    }

    @Test
    public void testCsvUnescaper_SingleChar() {
        Assertions.assertEquals("a", EscapeUtil.unescapeCsv("a"));
    }

    @Test
    public void testUnescapeCsv_QuotedEmptyString() {
        Assertions.assertEquals("", EscapeUtil.unescapeCsv("\"\""));
    }

    @Test
    public void testUnescapeCsv() {
        assertNull(EscapeUtil.unescapeCsv(null));
        assertEquals("", EscapeUtil.unescapeCsv(""));
        assertEquals("abc", EscapeUtil.unescapeCsv("abc"), "Unquoted string should be unchanged");
        assertEquals("abc", EscapeUtil.unescapeCsv("\"abc\""), "Optional quoting must also be decoded");
        assertEquals("a,b", EscapeUtil.unescapeCsv("\"a,b\""), "Quoted string with comma should have quotes removed");
        assertEquals("a\"b", EscapeUtil.unescapeCsv("\"a\"\"b\""), "Escaped double quotes should be unescaped");
        assertEquals("a\nb", EscapeUtil.unescapeCsv("\"a\nb\""), "Quoted string with newline should have quotes removed");
        assertEquals("\"abc", EscapeUtil.unescapeCsv("\"abc"), "Malformed CSV (only starting quote) should be unchanged");
        assertEquals("abc\"", EscapeUtil.unescapeCsv("abc\""), "Malformed CSV (only ending quote) should be unchanged");
    }

    @Test
    public void testCharSequenceTranslator_TranslateWrapsIOException() {
        CharSequenceTranslator translator = new CharSequenceTranslator() {
            @Override
            public int translate(CharSequence input, int index, Writer out) throws IOException {
                throw new IOException("forced");
            }
        };

        RuntimeException exception = assertThrows(RuntimeException.class, () -> translator.translate("boom"));

        assertTrue(exception.getCause() instanceof IOException);
    }

    @Test
    public void testUnicodeEscaper_ToUtf16Escape_BasicMultilingualPlane() {
        EscapeUtil.UnicodeEscaper escaper = new EscapeUtil.UnicodeEscaper();

        // Was "\\u41", which is not a valid Unicode escape and contradicted toUtf16Escape's own
        // documented "\\uXXXX" contract; the digits are now zero-padded to four.
        assertEquals("\\u0041", escaper.toUtf16Escape('A'));
        assertEquals("\\u000A", escaper.toUtf16Escape('\n'));
        assertEquals("\\u00FF", escaper.toUtf16Escape('\u00ff'));
        assertEquals("\\uFFFF", escaper.toUtf16Escape('\uffff'));
        assertEquals("\\uD83D\\uDE00", escaper.toUtf16Escape(0x1F600));
    }

    @Test
    public void testCharSequenceTranslator_Translate_String() {
        String result = EscapeUtil.ESCAPE_JAVA.translate("Hello\nWorld");
        Assertions.assertEquals("Hello\\nWorld", result);
    }

    @Test
    public void testCharSequenceTranslator_Translate_Null() {
        String result = EscapeUtil.ESCAPE_JAVA.translate(null);
        Assertions.assertNull(result);
    }

    @Test
    public void testCharSequenceTranslator_Translate_EmptyString() {
        String result = EscapeUtil.ESCAPE_JAVA.translate("");
        Assertions.assertEquals("", result);
    }

    @Test
    public void testCharSequenceTranslator_Translate_ToWriter() throws IOException {
        StringWriter writer = new StringWriter();
        EscapeUtil.ESCAPE_JAVA.translate("Hello\nWorld", writer);
        Assertions.assertEquals("Hello\\nWorld", writer.toString());
    }

    @Test
    public void testCharSequenceTranslator_Translate_ToWriter_Null() throws IOException {
        StringWriter writer = new StringWriter();
        EscapeUtil.ESCAPE_JAVA.translate(null, writer);
        Assertions.assertEquals("", writer.toString());
    }

    @Test
    public void testCharSequenceTranslator_Translate_NullWriter() {
        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            EscapeUtil.ESCAPE_JAVA.translate("test", null);
        });
    }

    @Test
    public void testCharSequenceTranslator_Hex_Zero() {
        Assertions.assertEquals("0", EscapeUtil.CharSequenceTranslator.hex(0));
    }

    @Test
    public void testCharSequenceTranslator_Hex_Decimal() {
        Assertions.assertEquals("A", EscapeUtil.CharSequenceTranslator.hex(10));
    }

    @Test
    public void testCharSequenceTranslator_Hex_LargeValue() {
        Assertions.assertEquals("FF", EscapeUtil.CharSequenceTranslator.hex(255));
    }

    @Test
    public void testCharSequenceTranslator_Hex_UpperCase() {
        String result = EscapeUtil.CharSequenceTranslator.hex(0xABCD);
        Assertions.assertEquals("ABCD", result);
    }

    @Test
    public void testEntityArrays_ISO8859_1_ESCAPE_NotNull() {
        String[][] result = EscapeUtil.EntityArrays.iso8859_1Escape();
        Assertions.assertNotNull(result);
        Assertions.assertTrue(result.length > 0);
    }

    @Test
    public void testEntityArrays_ISO8859_1_UNESCAPE_NotNull() {
        String[][] result = EscapeUtil.EntityArrays.iso8859_1Unescape();
        Assertions.assertNotNull(result);
        Assertions.assertTrue(result.length > 0);
    }

    @Test
    public void testEntityArrays_HTML40_EXTENDED_ESCAPE_NotNull() {
        String[][] result = EscapeUtil.EntityArrays.html40ExtendedEscape();
        Assertions.assertNotNull(result);
        Assertions.assertTrue(result.length > 0);
    }

    @Test
    public void testEntityArrays_HTML40_EXTENDED_UNESCAPE_NotNull() {
        String[][] result = EscapeUtil.EntityArrays.html40ExtendedUnescape();
        Assertions.assertNotNull(result);
        Assertions.assertTrue(result.length > 0);
    }

    @Test
    public void testEntityArrays_BASIC_ESCAPE_NotNull() {
        String[][] result = EscapeUtil.EntityArrays.basicEscape();
        Assertions.assertNotNull(result);
        Assertions.assertEquals(4, result.length);
    }

    @Test
    public void testEntityArrays_BASIC_UNESCAPE_NotNull() {
        String[][] result = EscapeUtil.EntityArrays.basicUnescape();
        Assertions.assertNotNull(result);
        Assertions.assertEquals(4, result.length);
    }

    @Test
    public void testEntityArrays_APOS_ESCAPE_NotNull() {
        String[][] result = EscapeUtil.EntityArrays.aposEscape();
        Assertions.assertNotNull(result);
        Assertions.assertEquals(1, result.length);
    }

    @Test
    public void testEntityArrays_APOS_UNESCAPE_NotNull() {
        String[][] result = EscapeUtil.EntityArrays.aposUnescape();
        Assertions.assertNotNull(result);
        Assertions.assertEquals(1, result.length);
    }

    @Test
    public void testEntityArrays_JAVA_CTRL_CHARS_ESCAPE_NotNull() {
        String[][] result = EscapeUtil.EntityArrays.javaCtrlCharsEscape();
        Assertions.assertNotNull(result);
        Assertions.assertTrue(result.length > 0);
    }

    @Test
    public void testEntityArrays_JAVA_CTRL_CHARS_UNESCAPE_NotNull() {
        String[][] result = EscapeUtil.EntityArrays.javaCtrlCharsUnescape();
        Assertions.assertNotNull(result);
        Assertions.assertTrue(result.length > 0);
    }

    @Test
    public void testEntityArrays_Invert_BasicArray() {
        String[][] input = { { "a", "b" }, { "c", "d" } };
        String[][] result = EscapeUtil.EntityArrays.invert(input);
        Assertions.assertEquals("b", result[0][0]);
        Assertions.assertEquals("a", result[0][1]);
        Assertions.assertEquals("d", result[1][0]);
        Assertions.assertEquals("c", result[1][1]);
    }

    @Test
    public void testEntityArrays_Invert_EmptyArray() {
        String[][] input = {};
        String[][] result = EscapeUtil.EntityArrays.invert(input);
        Assertions.assertEquals(0, result.length);
    }

    // --- CharSequenceTranslator.with() ---

    @Test
    public void testCharSequenceTranslator_With() {
        CharSequenceTranslator combined = EscapeUtil.ESCAPE_JAVA.with(EscapeUtil.ESCAPE_HTML4);
        assertNotNull(combined);
        // Should still escape Java sequences
        String result = combined.translate("Hello\nWorld");
        assertNotNull(result);
    }

    @Test
    public void testCharSequenceTranslator_With_EmptyArray() {
        CharSequenceTranslator combined = EscapeUtil.ESCAPE_JAVA.with();
        assertNotNull(combined);
        String result = combined.translate("test");
        assertNotNull(result);
    }

    // --- AggregateTranslator ---

    @Test
    public void testAggregateTranslator_Constructor() {
        EscapeUtil.AggregateTranslator agg = new EscapeUtil.AggregateTranslator(EscapeUtil.ESCAPE_JAVA);
        assertNotNull(agg);
    }

    @Test
    public void testAggregateTranslator_Translate() throws IOException {
        EscapeUtil.AggregateTranslator agg = new EscapeUtil.AggregateTranslator(EscapeUtil.ESCAPE_JAVA);
        StringWriter writer = new StringWriter();
        int consumed = agg.translate("Hello\nWorld", 5, writer);
        assertTrue(consumed > 0);
        assertEquals("\\n", writer.toString());
    }

    @Test
    public void testAggregateTranslator_Translate_NoMatch() throws IOException {
        EscapeUtil.AggregateTranslator agg = new EscapeUtil.AggregateTranslator(new EscapeUtil.LookupTranslator(new String[][] { { "X", "Y" } }));
        StringWriter writer = new StringWriter();
        int consumed = agg.translate("Hello", 0, writer);
        assertEquals(0, consumed);
    }

    // --- JavaUnicodeEscaper ---

    @Test
    public void testJavaUnicodeEscaper_Above() {
        EscapeUtil.JavaUnicodeEscaper escaper = EscapeUtil.JavaUnicodeEscaper.above(127);
        assertNotNull(escaper);
        String result = escaper.translate("\u00E9");
        assertEquals("\\u00E9", result);
    }

    @Test
    public void testJavaUnicodeEscaper_Below() {
        EscapeUtil.JavaUnicodeEscaper escaper = EscapeUtil.JavaUnicodeEscaper.below(128);
        assertNotNull(escaper);
        String result = escaper.translate("A");
        assertEquals("\\u0041", result);
    }

    @Test
    public void testJavaUnicodeEscaper_Between() {
        EscapeUtil.JavaUnicodeEscaper escaper = EscapeUtil.JavaUnicodeEscaper.between(65, 90);
        assertNotNull(escaper);
        String result = escaper.translate("A");
        assertEquals("\\u0041", result);
        // 'a' (97) is outside the range
        result = escaper.translate("a");
        assertEquals("a", result);
    }

    @Test
    public void testJavaUnicodeEscaper_OutsideOf() {
        EscapeUtil.JavaUnicodeEscaper escaper = EscapeUtil.JavaUnicodeEscaper.outsideOf(65, 90);
        assertNotNull(escaper);
        // 'A' (65) is inside the range, should NOT be escaped
        String result = escaper.translate("A");
        assertEquals("A", result);
    }

    @Test
    public void testJavaUnicodeEscaper_Constructor() {
        EscapeUtil.JavaUnicodeEscaper escaper = new EscapeUtil.JavaUnicodeEscaper(0, 127, true);
        assertNotNull(escaper);
    }

    // --- NumericEntityEscaper ---

    @Test
    public void testNumericEntityEscaper_DefaultConstructor() {
        EscapeUtil.NumericEntityEscaper escaper = new EscapeUtil.NumericEntityEscaper();
        assertNotNull(escaper);
    }

    @Test
    public void testNumericEntityEscaper_Below() {
        EscapeUtil.NumericEntityEscaper escaper = EscapeUtil.NumericEntityEscaper.below(128);
        assertNotNull(escaper);
        String result = escaper.translate("A");
        assertEquals("&#65;", result);
    }

    @Test
    public void testNumericEntityEscaper_Above() {
        EscapeUtil.NumericEntityEscaper escaper = EscapeUtil.NumericEntityEscaper.above(127);
        assertNotNull(escaper);
        String result = escaper.translate("\u00E9");
        assertEquals("&#233;", result);
    }

    @Test
    public void testNumericEntityEscaper_Between() {
        EscapeUtil.NumericEntityEscaper escaper = EscapeUtil.NumericEntityEscaper.between(65, 90);
        assertNotNull(escaper);
        String result = escaper.translate("A");
        assertEquals("&#65;", result);
        // 'a' (97) is outside range - should NOT be escaped
        result = escaper.translate("a");
        assertEquals("a", result);
    }

    @Test
    public void testNumericEntityEscaper_OutsideOf() {
        EscapeUtil.NumericEntityEscaper escaper = EscapeUtil.NumericEntityEscaper.outsideOf(65, 90);
        assertNotNull(escaper);
        // 'A' is inside range - should NOT be escaped
        String result = escaper.translate("A");
        assertEquals("A", result);
    }

    @Test
    public void testNumericEntityEscaper_Translate() throws IOException {
        EscapeUtil.NumericEntityEscaper escaper = new EscapeUtil.NumericEntityEscaper();
        StringWriter writer = new StringWriter();
        boolean translated = escaper.translate(65, writer);
        assertTrue(translated);
        assertEquals("&#65;", writer.toString());
    }

    // --- UnicodeUnpairedSurrogateRemover ---

    @Test
    public void testUnicodeUnpairedSurrogateRemover_Translate_Surrogate() throws IOException {
        EscapeUtil.UnicodeUnpairedSurrogateRemover remover = new EscapeUtil.UnicodeUnpairedSurrogateRemover();
        StringWriter writer = new StringWriter();
        boolean result = remover.translate(Character.MIN_SURROGATE, writer);
        assertTrue(result);
        assertEquals("", writer.toString());
    }

    @Test
    public void testUnicodeUnpairedSurrogateRemover_Translate_NonSurrogate() throws IOException {
        EscapeUtil.UnicodeUnpairedSurrogateRemover remover = new EscapeUtil.UnicodeUnpairedSurrogateRemover();
        StringWriter writer = new StringWriter();
        boolean result = remover.translate(65, writer);
        assertFalse(result);
    }

    // --- UnicodeUnescaper ---

    @Test
    public void testUnicodeUnescaper_Translate() throws IOException {
        EscapeUtil.UnicodeUnescaper unescaper = new EscapeUtil.UnicodeUnescaper();
        StringWriter writer = new StringWriter();
        int consumed = unescaper.translate("\\u0041rest", 0, writer);
        assertTrue(consumed > 0);
        assertEquals("A", writer.toString());
    }

    @Test
    public void testUnicodeUnescaper_Translate_NoMatch() throws IOException {
        EscapeUtil.UnicodeUnescaper unescaper = new EscapeUtil.UnicodeUnescaper();
        StringWriter writer = new StringWriter();
        int consumed = unescaper.translate("Hello", 0, writer);
        assertEquals(0, consumed);
    }

    @Test
    public void testUnicodeUnescaper_Translate_InvalidHex() {
        EscapeUtil.UnicodeUnescaper unescaper = new EscapeUtil.UnicodeUnescaper();
        StringWriter writer = new StringWriter();
        assertThrows(IllegalArgumentException.class, () -> unescaper.translate("\\uZZZZ", 0, writer));
    }

    @Test
    public void testUnicodeUnescaper_Translate_TooShort() {
        EscapeUtil.UnicodeUnescaper unescaper = new EscapeUtil.UnicodeUnescaper();
        StringWriter writer = new StringWriter();
        assertThrows(IllegalArgumentException.class, () -> unescaper.translate("\\u12", 0, writer));
    }

    // --- UnicodeEscaper ---

    @Test
    public void testUnicodeEscaper_DefaultConstructor() {
        EscapeUtil.UnicodeEscaper escaper = new EscapeUtil.UnicodeEscaper();
        assertNotNull(escaper);
    }

    @Test
    public void testUnicodeEscaper_Below() {
        EscapeUtil.UnicodeEscaper escaper = EscapeUtil.UnicodeEscaper.below(128);
        assertNotNull(escaper);
        String result = escaper.translate("A");
        assertEquals("\\u0041", result);
    }

    @Test
    public void testUnicodeEscaper_Above() {
        EscapeUtil.UnicodeEscaper escaper = EscapeUtil.UnicodeEscaper.above(127);
        assertNotNull(escaper);
        String result = escaper.translate("\u00E9");
        assertEquals("\\u00E9", result);
    }

    @Test
    public void testUnicodeEscaper_OutsideOf() {
        EscapeUtil.UnicodeEscaper escaper = EscapeUtil.UnicodeEscaper.outsideOf(65, 90);
        assertNotNull(escaper);
        // 'A' (65) inside range - NOT escaped
        String result = escaper.translate("A");
        assertEquals("A", result);
    }

    @Test
    public void testUnicodeEscaper_Between() {
        EscapeUtil.UnicodeEscaper escaper = EscapeUtil.UnicodeEscaper.between(65, 90);
        assertNotNull(escaper);
        String result = escaper.translate("A");
        assertEquals("\\u0041", result);
        result = escaper.translate("a");
        assertEquals("a", result);
    }

    @Test
    public void testUnicodeEscaper_Translate() throws IOException {
        EscapeUtil.UnicodeEscaper escaper = new EscapeUtil.UnicodeEscaper();
        StringWriter writer = new StringWriter();
        boolean translated = escaper.translate(65, writer);
        assertTrue(translated);
        assertEquals("\\u0041", writer.toString());
    }

    // --- OctalUnescaper ---

    @Test
    public void testOctalUnescaper_Translate() throws IOException {
        EscapeUtil.OctalUnescaper unescaper = new EscapeUtil.OctalUnescaper();
        StringWriter writer = new StringWriter();
        int consumed = unescaper.translate("\\101rest", 0, writer);
        assertTrue(consumed > 0);
        assertEquals("A", writer.toString());
    }

    @Test
    public void testOctalUnescaper_Translate_NoMatch() throws IOException {
        EscapeUtil.OctalUnescaper unescaper = new EscapeUtil.OctalUnescaper();
        StringWriter writer = new StringWriter();
        int consumed = unescaper.translate("Hello", 0, writer);
        assertEquals(0, consumed);
    }

    @Test
    public void testOctalUnescaper_Translate_SingleDigit() throws IOException {
        EscapeUtil.OctalUnescaper unescaper = new EscapeUtil.OctalUnescaper();
        StringWriter writer = new StringWriter();
        int consumed = unescaper.translate("\\1", 0, writer);
        assertTrue(consumed > 0);
        assertEquals("\u0001", writer.toString());
    }

    @Test
    public void testOctalUnescaper_Translate_TwoDigits() throws IOException {
        EscapeUtil.OctalUnescaper unescaper = new EscapeUtil.OctalUnescaper();
        StringWriter writer = new StringWriter();
        int consumed = unescaper.translate("\\45rest", 0, writer);
        assertTrue(consumed > 0);
        assertEquals("%", writer.toString());
    }

    // --- NumericEntityUnescaper ---

    @Test
    public void testNumericEntityUnescaper_Constructor_Default() {
        EscapeUtil.NumericEntityUnescaper unescaper = new EscapeUtil.NumericEntityUnescaper();
        assertTrue(unescaper.isSet(EscapeUtil.NumericEntityUnescaper.OPTION.semiColonRequired));
    }

    @Test
    public void testNumericEntityUnescaper_Constructor_WithOption() {
        EscapeUtil.NumericEntityUnescaper unescaper = new EscapeUtil.NumericEntityUnescaper(EscapeUtil.NumericEntityUnescaper.OPTION.semiColonOptional);
        assertTrue(unescaper.isSet(EscapeUtil.NumericEntityUnescaper.OPTION.semiColonOptional));
        assertFalse(unescaper.isSet(EscapeUtil.NumericEntityUnescaper.OPTION.semiColonRequired));
    }

    @Test
    public void testNumericEntityUnescaper_IsSet() {
        EscapeUtil.NumericEntityUnescaper unescaper = new EscapeUtil.NumericEntityUnescaper(EscapeUtil.NumericEntityUnescaper.OPTION.errorIfNoSemiColon);
        assertTrue(unescaper.isSet(EscapeUtil.NumericEntityUnescaper.OPTION.errorIfNoSemiColon));
        assertFalse(unescaper.isSet(EscapeUtil.NumericEntityUnescaper.OPTION.semiColonOptional));
    }

    @Test
    public void testNumericEntityUnescaper_Translate_Decimal() throws IOException {
        EscapeUtil.NumericEntityUnescaper unescaper = new EscapeUtil.NumericEntityUnescaper();
        StringWriter writer = new StringWriter();
        int consumed = unescaper.translate("&#65;rest", 0, writer);
        assertTrue(consumed > 0);
        assertEquals("A", writer.toString());
    }

    @Test
    public void testNumericEntityUnescaper_Translate_Hex() throws IOException {
        EscapeUtil.NumericEntityUnescaper unescaper = new EscapeUtil.NumericEntityUnescaper();
        StringWriter writer = new StringWriter();
        int consumed = unescaper.translate("&#x41;rest", 0, writer);
        assertTrue(consumed > 0);
        assertEquals("A", writer.toString());
    }

    @Test
    public void testNumericEntityUnescaper_Translate_NoMatch() throws IOException {
        EscapeUtil.NumericEntityUnescaper unescaper = new EscapeUtil.NumericEntityUnescaper();
        StringWriter writer = new StringWriter();
        int consumed = unescaper.translate("Hello", 0, writer);
        assertEquals(0, consumed);
    }

    @Test
    public void testNumericEntityUnescaper_Translate_SemiColonRequired() throws IOException {
        EscapeUtil.NumericEntityUnescaper unescaper = new EscapeUtil.NumericEntityUnescaper(EscapeUtil.NumericEntityUnescaper.OPTION.semiColonRequired);
        StringWriter writer = new StringWriter();
        // No semicolon - should return 0
        int consumed = unescaper.translate("&#65rest", 0, writer);
        assertEquals(0, consumed);
    }

    @Test
    public void testNumericEntityUnescaper_Translate_ErrorIfNoSemiColon() {
        EscapeUtil.NumericEntityUnescaper unescaper = new EscapeUtil.NumericEntityUnescaper(EscapeUtil.NumericEntityUnescaper.OPTION.errorIfNoSemiColon);
        StringWriter writer = new StringWriter();
        assertThrows(IllegalArgumentException.class, () -> unescaper.translate("&#65rest", 0, writer));
    }

    @Test
    public void testNumericEntityUnescaper_Translate_SemiColonOptional() throws IOException {
        EscapeUtil.NumericEntityUnescaper unescaper = new EscapeUtil.NumericEntityUnescaper(EscapeUtil.NumericEntityUnescaper.OPTION.semiColonOptional);
        StringWriter writer = new StringWriter();
        int consumed = unescaper.translate("&#65rest", 0, writer);
        assertTrue(consumed > 0);
        assertEquals("A", writer.toString());
    }

    @Test
    public void testNumericEntityUnescaper_OptionalDecimalStopsBeforeHexLetter() {
        EscapeUtil.NumericEntityUnescaper unescaper = new EscapeUtil.NumericEntityUnescaper(EscapeUtil.NumericEntityUnescaper.OPTION.semiColonOptional);

        assertEquals("Afoo", unescaper.translate("&#65foo"));
    }

    @Test
    public void testNumericEntityUnescaper_OPTION_Values() {
        EscapeUtil.NumericEntityUnescaper.OPTION[] values = EscapeUtil.NumericEntityUnescaper.OPTION.values();
        assertEquals(3, values.length);
    }

    // --- LookupTranslator ---

    @Test
    public void testLookupTranslator_Constructor_And_Translate() throws IOException {
        EscapeUtil.LookupTranslator translator = new EscapeUtil.LookupTranslator(new String[][] { { "abc", "xyz" }, { "de", "FG" } });
        StringWriter writer = new StringWriter();
        int consumed = translator.translate("abcde", 0, writer);
        assertEquals(3, consumed);
        assertEquals("xyz", writer.toString());
    }

    @Test
    public void testLookupTranslator_Translate_NoMatch() throws IOException {
        EscapeUtil.LookupTranslator translator = new EscapeUtil.LookupTranslator(new String[][] { { "abc", "xyz" } });
        StringWriter writer = new StringWriter();
        int consumed = translator.translate("Hello", 0, writer);
        assertEquals(0, consumed);
    }

    @Test
    public void testLookupTranslator_Translate_MultipleEntries() throws IOException {
        EscapeUtil.LookupTranslator translator = new EscapeUtil.LookupTranslator(new String[][] { { "<", "&lt;" }, { ">", "&gt;" }, { "&", "&amp;" } });
        String result = translator.translate("<div>&</div>");
        assertEquals("&lt;div&gt;&amp;&lt;/div&gt;", result);
    }

    // --- CodePointTranslator ---

    @Test
    public void testCodePointTranslator_Translate() throws IOException {
        EscapeUtil.NumericEntityEscaper escaper = new EscapeUtil.NumericEntityEscaper();
        StringWriter writer = new StringWriter();
        // CodePointTranslator.translate(CharSequence, int, Writer) should delegate
        int consumed = escaper.translate("A", 0, writer);
        assertEquals(1, consumed);
        assertEquals("&#65;", writer.toString());
    }

    @Test
    public void testCodePointTranslator_Translate_NotConsumed() throws IOException {
        EscapeUtil.NumericEntityEscaper escaper = EscapeUtil.NumericEntityEscaper.between(200, 300);
        StringWriter writer = new StringWriter();
        int consumed = escaper.translate("A", 0, writer);
        assertEquals(0, consumed);
    }

    // --- CsvEscaper ---

    @Test
    public void testCsvEscaper_Translate_WithSpecialChars() throws IOException {
        EscapeUtil.CsvEscaper escaper = new EscapeUtil.CsvEscaper();
        StringWriter writer = new StringWriter();
        int consumed = escaper.translate("hello,world", 0, writer);
        assertTrue(consumed > 0);
        assertEquals("\"hello,world\"", writer.toString());
    }

    @Test
    public void testCsvEscaper_Translate_NoSpecialChars() throws IOException {
        EscapeUtil.CsvEscaper escaper = new EscapeUtil.CsvEscaper();
        StringWriter writer = new StringWriter();
        int consumed = escaper.translate("simple", 0, writer);
        assertTrue(consumed > 0);
        assertEquals("simple", writer.toString());
    }

    @Test
    public void testCsvEscaper_Translate_NonZeroIndex() {
        EscapeUtil.CsvEscaper escaper = new EscapeUtil.CsvEscaper();
        StringWriter writer = new StringWriter();
        assertThrows(IllegalStateException.class, () -> escaper.translate("test", 1, writer));
    }

    // --- CsvUnescaper ---

    @Test
    public void testCsvUnescaper_Translate_Quoted() throws IOException {
        EscapeUtil.CsvUnescaper unescaper = new EscapeUtil.CsvUnescaper();
        StringWriter writer = new StringWriter();
        int consumed = unescaper.translate("\"hello,world\"", 0, writer);
        assertTrue(consumed > 0);
        assertEquals("hello,world", writer.toString());
    }

    @Test
    public void testCsvUnescaper_Translate_Unquoted() throws IOException {
        EscapeUtil.CsvUnescaper unescaper = new EscapeUtil.CsvUnescaper();
        StringWriter writer = new StringWriter();
        int consumed = unescaper.translate("simple", 0, writer);
        assertTrue(consumed > 0);
        assertEquals("simple", writer.toString());
    }

    @Test
    public void testCsvUnescaper_Translate_NonZeroIndex() {
        EscapeUtil.CsvUnescaper unescaper = new EscapeUtil.CsvUnescaper();
        StringWriter writer = new StringWriter();
        assertThrows(IllegalStateException.class, () -> unescaper.translate("test", 1, writer));
    }

    @Test
    public void testCsvUnescaper_Translate_EscapedQuotes() throws IOException {
        EscapeUtil.CsvUnescaper unescaper = new EscapeUtil.CsvUnescaper();
        StringWriter writer = new StringWriter();
        int consumed = unescaper.translate("\"say \"\"hi\"\"\"", 0, writer);
        assertTrue(consumed > 0);
        assertEquals("say \"hi\"", writer.toString());
    }

    // --- CharSequenceTranslator.translate(CharSequence, Writer): surrogate pair handling ---

    @Test
    public void testCharSequenceTranslator_Translate_SurrogatePairWriter() throws IOException {
        // Test that the translate(CharSequence, Writer) correctly handles surrogate pairs
        StringWriter writer = new StringWriter();
        EscapeUtil.ESCAPE_HTML4.translate("Hello \uD83D\uDE00 World", writer);
        String result = writer.toString();
        assertNotNull(result);
        assertTrue(result.contains("\uD83D\uDE00")); // emoji should pass through HTML escaping
    }

    // --- CharSequenceTranslator.with: chaining multiple translators ---

    @Test
    public void testCharSequenceTranslator_With_MultipleTranslators() {
        CharSequenceTranslator combined = EscapeUtil.ESCAPE_JAVA.with(EscapeUtil.ESCAPE_HTML4, EscapeUtil.ESCAPE_CSV);
        assertNotNull(combined);
        String result = combined.translate("Hello\nWorld");
        assertEquals("\"Hello\nWorld\"", result);
    }

    // --- JavaUnicodeEscaper.toUtf16Escape: supplementary character ---

    @Test
    public void testJavaUnicodeEscaper_ToUtf16Escape_Supplementary() {
        EscapeUtil.JavaUnicodeEscaper escaper = EscapeUtil.JavaUnicodeEscaper.between(0, Integer.MAX_VALUE);
        // Supplementary character (emoji) should produce \\uXXXX\\uXXXX
        String result = escaper.translate("\uD83D\uDE00"); // U+1F600
        assertTrue(result.contains("\\uD83D"));
        assertTrue(result.contains("\\uDE00"));
    }

    // --- JavaUnicodeEscaper: translate ASCII within range ---

    @Test
    public void testJavaUnicodeEscaper_Between_AsciiInRange() {
        EscapeUtil.JavaUnicodeEscaper escaper = EscapeUtil.JavaUnicodeEscaper.between(48, 57); // digits 0-9
        assertEquals("\\u0030", escaper.translate("0"));
        assertEquals("a", escaper.translate("a")); // outside range
    }

    // --- NumericEntityEscaper: default constructor escapes all codepoints ---

    @Test
    public void testNumericEntityEscaper_DefaultConstructor_EscapesAll() throws IOException {
        EscapeUtil.NumericEntityEscaper escaper = new EscapeUtil.NumericEntityEscaper();
        StringWriter writer = new StringWriter();
        boolean translated = escaper.translate(90, writer); // 'Z'
        assertTrue(translated);
        assertEquals("&#90;", writer.toString());
    }

    // --- NumericEntityEscaper.translate: between=true, outside range returns false ---

    @Test
    public void testNumericEntityEscaper_Between_OutsideRange() throws IOException {
        EscapeUtil.NumericEntityEscaper escaper = EscapeUtil.NumericEntityEscaper.between(65, 90);
        StringWriter writer = new StringWriter();
        boolean translated = escaper.translate(50, writer); // '2' is outside 65-90
        assertFalse(translated);
        assertEquals("", writer.toString());
    }

    // --- NumericEntityEscaper.translate: between=false (outsideOf), inside range returns false ---

    @Test
    public void testNumericEntityEscaper_OutsideOf_InsideRange() throws IOException {
        EscapeUtil.NumericEntityEscaper escaper = EscapeUtil.NumericEntityEscaper.outsideOf(65, 90);
        StringWriter writer = new StringWriter();
        boolean translated = escaper.translate(65, writer); // 'A' is inside range
        assertFalse(translated);
        assertEquals("", writer.toString());
    }

    // --- NumericEntityEscaper.translate: between=false (outsideOf), outside range returns true ---

    @Test
    public void testNumericEntityEscaper_OutsideOf_OutsideRange() throws IOException {
        EscapeUtil.NumericEntityEscaper escaper = EscapeUtil.NumericEntityEscaper.outsideOf(65, 90);
        StringWriter writer = new StringWriter();
        boolean translated = escaper.translate(50, writer); // '2' is outside 65-90
        assertTrue(translated);
        assertEquals("&#50;", writer.toString());
    }

    // --- UnicodeUnpairedSurrogateRemover: max surrogate boundary ---

    @Test
    public void testUnicodeUnpairedSurrogateRemover_MaxSurrogate() throws IOException {
        EscapeUtil.UnicodeUnpairedSurrogateRemover remover = new EscapeUtil.UnicodeUnpairedSurrogateRemover();
        StringWriter writer = new StringWriter();
        boolean result = remover.translate(Character.MAX_SURROGATE, writer);
        assertTrue(result);
        assertEquals("", writer.toString());
    }

    // --- UnicodeUnpairedSurrogateRemover: just below surrogate range ---

    @Test
    public void testUnicodeUnpairedSurrogateRemover_BelowSurrogateRange() throws IOException {
        EscapeUtil.UnicodeUnpairedSurrogateRemover remover = new EscapeUtil.UnicodeUnpairedSurrogateRemover();
        StringWriter writer = new StringWriter();
        boolean result = remover.translate(Character.MIN_SURROGATE - 1, writer);
        assertFalse(result);
    }

    // --- UnicodeUnpairedSurrogateRemover: just above surrogate range ---

    @Test
    public void testUnicodeUnpairedSurrogateRemover_AboveSurrogateRange() throws IOException {
        EscapeUtil.UnicodeUnpairedSurrogateRemover remover = new EscapeUtil.UnicodeUnpairedSurrogateRemover();
        StringWriter writer = new StringWriter();
        boolean result = remover.translate(Character.MAX_SURROGATE + 1, writer);
        assertFalse(result);
    }

    // --- UnicodeUnescaper: multiple 'u' chars (\\uuXXXX) ---

    @Test
    public void testUnicodeUnescaper_MultipleU() throws IOException {
        EscapeUtil.UnicodeUnescaper unescaper = new EscapeUtil.UnicodeUnescaper();
        StringWriter writer = new StringWriter();
        int consumed = unescaper.translate("\\uu0041rest", 0, writer);
        assertTrue(consumed > 0);
        assertEquals("A", writer.toString());
    }

    // --- UnicodeUnescaper: with '+' sign (\\u+XXXX) ---

    @Test
    public void testUnicodeUnescaper_WithPlusSign() throws IOException {
        EscapeUtil.UnicodeUnescaper unescaper = new EscapeUtil.UnicodeUnescaper();
        StringWriter writer = new StringWriter();
        int consumed = unescaper.translate("\\u+0041rest", 0, writer);
        assertTrue(consumed > 0);
        assertEquals("A", writer.toString());
    }

    @Test
    public void testUnicodeUnescaperRejectsSignedDigits() {
        for (final String malformed : new String[] { "\\u-001", "\\u-000", "\\u+-001", "\\u++001", "\\uu-001" }) {
            assertThrows(IllegalArgumentException.class, () -> EscapeUtil.unescapeJava(malformed));
            assertThrows(IllegalArgumentException.class, () -> EscapeUtil.unescapeJson(malformed));
            assertThrows(IllegalArgumentException.class, () -> EscapeUtil.unescapeEcmaScript(malformed));
        }

        assertEquals("A", EscapeUtil.unescapeJava("\\u+0041"));
        assertEquals("A", EscapeUtil.unescapeJson("\\uu0041"));
        assertEquals("A", EscapeUtil.unescapeEcmaScript("\\uu+0041"));
    }

    @Test
    public void testUnicodeUnescaperRejectsNonAsciiHexDigits() {
        // Integer.parseInt(s, 16) reads every character through Character.digit, which accepts non-ASCII
        // digits, so these four-character windows all decoded to 'A'. Each digit must be ASCII hex.
        final String arabicIndic = "\\u" + new String(new char[] { 0x0660, 0x0660, 0x0664, 0x0661 });
        final String fullwidth = "\\u" + new String(new char[] { 0xFF10, 0xFF10, 0xFF14, 0xFF11 });
        final String devanagari = "\\u" + new String(new char[] { 0x0966, 0x0966, 0x096A, 0x0967 });
        final String fullwidthLetter = "\\u00" + new String(new char[] { 0xFF14, 0xFF21 });

        for (final String malformed : new String[] { arabicIndic, fullwidth, devanagari, fullwidthLetter }) {
            assertThrows(IllegalArgumentException.class, () -> EscapeUtil.unescapeJava(malformed));
            assertThrows(IllegalArgumentException.class, () -> EscapeUtil.unescapeJson(malformed));
            assertThrows(IllegalArgumentException.class, () -> EscapeUtil.unescapeEcmaScript(malformed));
        }

        // ASCII hex in either case is still accepted through every entry point.
        assertEquals("A", EscapeUtil.unescapeJava("\\u0041"));
        assertEquals("\u00ff", EscapeUtil.unescapeJava("\\u00FF"));
        assertEquals("\u00ff", EscapeUtil.unescapeJson("\\u00ff"));
        assertEquals("\u00ab", EscapeUtil.unescapeEcmaScript("\\u00Ab"));
        assertEquals("\u0000", EscapeUtil.unescapeJava("\\u0000"));
        assertEquals("\uffff", EscapeUtil.unescapeJava("\\uFFFF"));
    }

    // --- UnicodeUnescaper: backslash not followed by 'u' ---

    @Test
    public void testUnicodeUnescaper_BackslashNotU() throws IOException {
        EscapeUtil.UnicodeUnescaper unescaper = new EscapeUtil.UnicodeUnescaper();
        StringWriter writer = new StringWriter();
        int consumed = unescaper.translate("\\n", 0, writer);
        assertEquals(0, consumed);
    }

    // --- UnicodeEscaper: translate with codepoint > 0xFFFF ---

    @Test
    public void testUnicodeEscaper_Translate_SupplementaryCodepoint() throws IOException {
        EscapeUtil.UnicodeEscaper escaper = new EscapeUtil.UnicodeEscaper();
        StringWriter writer = new StringWriter();
        boolean translated = escaper.translate(0x1F600, writer); // smiley emoji
        assertTrue(translated);
        String result = writer.toString();
        // Should produce surrogate pair escape
        assertTrue(result.contains("\\u"));
    }

    // --- UnicodeEscaper: between=true, codepoint outside range ---

    @Test
    public void testUnicodeEscaper_Between_OutsideRange() throws IOException {
        EscapeUtil.UnicodeEscaper escaper = EscapeUtil.UnicodeEscaper.between(65, 90);
        StringWriter writer = new StringWriter();
        boolean translated = escaper.translate(50, writer);
        assertFalse(translated);
    }

    // --- UnicodeEscaper: between=false (outsideOf), codepoint inside range ---

    @Test
    public void testUnicodeEscaper_OutsideOf_InsideRange() throws IOException {
        EscapeUtil.UnicodeEscaper escaper = EscapeUtil.UnicodeEscaper.outsideOf(65, 90);
        StringWriter writer = new StringWriter();
        boolean translated = escaper.translate(65, writer);
        assertFalse(translated);
    }

    // --- UnicodeEscaper.toUtf16Escape: codepoint > 0xFFFF ---

    @Test
    public void testUnicodeEscaper_ToUtf16Escape_Supplementary() throws IOException {
        EscapeUtil.UnicodeEscaper escaper = new EscapeUtil.UnicodeEscaper();
        StringWriter writer = new StringWriter();
        // This will call toUtf16Escape for supplementary character
        boolean translated = escaper.translate(0x10000, writer);
        assertTrue(translated);
        assertTrue(writer.toString().startsWith("\\u"));
    }

    // --- UnicodeEscaper.toUtf16Escape: codepoint <= 0xFFFF ---

    @Test
    public void testUnicodeEscaper_ToUtf16Escape_BMP() throws IOException {
        EscapeUtil.UnicodeEscaper escaper = new EscapeUtil.UnicodeEscaper();
        StringWriter writer = new StringWriter();
        boolean translated = escaper.translate(0x41, writer); // 'A'
        assertTrue(translated);
        assertEquals("\\u0041", writer.toString());
    }

    // --- OctalUnescaper: three digits with leading 0-3 ---

    @Test
    public void testOctalUnescaper_ThreeDigits() throws IOException {
        EscapeUtil.OctalUnescaper unescaper = new EscapeUtil.OctalUnescaper();
        StringWriter writer = new StringWriter();
        // \377 = 255 = 0xFF
        int consumed = unescaper.translate("\\377rest", 0, writer);
        assertEquals(4, consumed); // backslash + 3 digits
        assertEquals("\u00FF", writer.toString());
    }

    // --- OctalUnescaper: two digits where first > 3 (cannot be three digits) ---

    @Test
    public void testOctalUnescaper_TwoDigitsFirstAboveThree() throws IOException {
        EscapeUtil.OctalUnescaper unescaper = new EscapeUtil.OctalUnescaper();
        StringWriter writer = new StringWriter();
        // \45 = 37 = '%' - first digit 4 > 3 so max 2 octal digits
        int consumed = unescaper.translate("\\450rest", 0, writer);
        assertEquals(3, consumed); // backslash + 2 digits (stops at '0' because 4 > 3)
        assertEquals("%", writer.toString());
    }

    // --- OctalUnescaper: backslash followed by non-octal digit ---

    @Test
    public void testOctalUnescaper_BackslashNonOctal() throws IOException {
        EscapeUtil.OctalUnescaper unescaper = new EscapeUtil.OctalUnescaper();
        StringWriter writer = new StringWriter();
        int consumed = unescaper.translate("\\9", 0, writer); // 9 is not octal
        assertEquals(0, consumed);
    }

    // --- NumericEntityUnescaper: hex with uppercase X ---

    @Test
    public void testNumericEntityUnescaper_Translate_HexUppercaseX() throws IOException {
        EscapeUtil.NumericEntityUnescaper unescaper = new EscapeUtil.NumericEntityUnescaper();
        StringWriter writer = new StringWriter();
        int consumed = unescaper.translate("&#X41;rest", 0, writer);
        assertTrue(consumed > 0);
        assertEquals("A", writer.toString());
    }

    // --- NumericEntityUnescaper: codepoint > 0xFFFF (supplementary) ---

    @Test
    public void testNumericEntityUnescaper_Translate_SupplementaryCodepoint() throws IOException {
        EscapeUtil.NumericEntityUnescaper unescaper = new EscapeUtil.NumericEntityUnescaper();
        StringWriter writer = new StringWriter();
        // &#x1F600; = smiley emoji
        int consumed = unescaper.translate("&#x1F600;rest", 0, writer);
        assertTrue(consumed > 0);
        assertEquals("\uD83D\uDE00", writer.toString());
    }

    // --- NumericEntityUnescaper: invalid number format (returns 0) ---

    @Test
    public void testNumericEntityUnescaper_Translate_EmptyDigits() throws IOException {
        EscapeUtil.NumericEntityUnescaper unescaper = new EscapeUtil.NumericEntityUnescaper();
        StringWriter writer = new StringWriter();
        // &#; has no digits between # and ;
        int consumed = unescaper.translate("&#;rest", 0, writer);
        assertEquals(0, consumed);
    }

    // --- NumericEntityUnescaper: &#x at end of string ---

    @Test
    public void testNumericEntityUnescaper_Translate_HexAtEndOfString() throws IOException {
        EscapeUtil.NumericEntityUnescaper unescaper = new EscapeUtil.NumericEntityUnescaper();
        StringWriter writer = new StringWriter();
        int consumed = unescaper.translate("&#x", 0, writer);
        assertEquals(0, consumed);
    }

    // --- NumericEntityUnescaper: constructor with multiple options ---

    @Test
    public void testNumericEntityUnescaper_Constructor_MultipleOptions() {
        EscapeUtil.NumericEntityUnescaper unescaper = new EscapeUtil.NumericEntityUnescaper(EscapeUtil.NumericEntityUnescaper.OPTION.semiColonOptional,
                EscapeUtil.NumericEntityUnescaper.OPTION.errorIfNoSemiColon);
        assertTrue(unescaper.isSet(EscapeUtil.NumericEntityUnescaper.OPTION.semiColonOptional));
        assertTrue(unescaper.isSet(EscapeUtil.NumericEntityUnescaper.OPTION.errorIfNoSemiColon));
    }

    // --- LookupTranslator: greedy matching (longest match first) ---

    @Test
    public void testLookupTranslator_GreedyMatch() throws IOException {
        EscapeUtil.LookupTranslator translator = new EscapeUtil.LookupTranslator(new String[][] { { "ab", "SHORT" }, { "abc", "LONG" } });
        StringWriter writer = new StringWriter();
        int consumed = translator.translate("abcdef", 0, writer);
        assertEquals(3, consumed); // Should match "abc" (longest)
        assertEquals("LONG", writer.toString());
    }

    // --- LookupTranslator: input shorter than longest key ---

    @Test
    public void testLookupTranslator_InputShorterThanLongestKey() throws IOException {
        EscapeUtil.LookupTranslator translator = new EscapeUtil.LookupTranslator(new String[][] { { "abcdef", "LONG" }, { "ab", "SHORT" } });
        StringWriter writer = new StringWriter();
        int consumed = translator.translate("ab", 0, writer);
        assertEquals(2, consumed);
        assertEquals("SHORT", writer.toString());
    }

    // --- LookupTranslator: match at non-zero index ---

    @Test
    public void testLookupTranslator_MatchAtNonZeroIndex() throws IOException {
        EscapeUtil.LookupTranslator translator = new EscapeUtil.LookupTranslator(new String[][] { { "<", "&lt;" } });
        StringWriter writer = new StringWriter();
        int consumed = translator.translate("a<b", 1, writer);
        assertEquals(1, consumed);
        assertEquals("&lt;", writer.toString());
    }

    // --- CodePointTranslator: translate with supplementary codepoint ---

    @Test
    public void testCodePointTranslator_SupplementaryCodepoint() throws IOException {
        EscapeUtil.NumericEntityEscaper escaper = new EscapeUtil.NumericEntityEscaper();
        StringWriter writer = new StringWriter();
        // Use a string with a supplementary character
        int consumed = escaper.translate("\uD83D\uDE00", 0, writer);
        assertEquals(1, consumed); // CodePointTranslator returns 1 for consumed codepoint
    }

    // --- CsvEscaper: string with all special chars combined ---

    @Test
    public void testCsvEscaper_AllSpecialChars() throws IOException {
        EscapeUtil.CsvEscaper escaper = new EscapeUtil.CsvEscaper();
        StringWriter writer = new StringWriter();
        int consumed = escaper.translate("a,b\"c\nd\re", 0, writer);
        assertTrue(consumed > 0);
        assertTrue(writer.toString().startsWith("\""));
        assertTrue(writer.toString().endsWith("\""));
    }

    // --- CsvUnescaper: quoted string with carriage return ---

    @Test
    public void testCsvUnescaper_QuotedWithCarriageReturn() throws IOException {
        EscapeUtil.CsvUnescaper unescaper = new EscapeUtil.CsvUnescaper();
        StringWriter writer = new StringWriter();
        int consumed = unescaper.translate("\"a\rb\"", 0, writer);
        assertTrue(consumed > 0);
        assertEquals("a\rb", writer.toString());
    }

    // --- EntityArrays: verify basicEscape content ---

    @Test
    public void testEntityArrays_BASIC_ESCAPE_Content() {
        String[][] result = EscapeUtil.EntityArrays.basicEscape();
        // Verify it contains the 4 basic entities: " & < >
        assertEquals("\"", result[0][0]);
        assertEquals("&quot;", result[0][1]);
        assertEquals("&", result[1][0]);
        assertEquals("&amp;", result[1][1]);
        assertEquals("<", result[2][0]);
        assertEquals("&lt;", result[2][1]);
        assertEquals(">", result[3][0]);
        assertEquals("&gt;", result[3][1]);
    }

    // --- EntityArrays: verify aposEscape content ---

    @Test
    public void testEntityArrays_APOS_ESCAPE_Content() {
        String[][] result = EscapeUtil.EntityArrays.aposEscape();
        assertEquals("'", result[0][0]);
        assertEquals("&apos;", result[0][1]);
    }

    // --- EntityArrays: verify javaCtrlCharsEscape content ---

    @Test
    public void testEntityArrays_JAVA_CTRL_CHARS_ESCAPE_Content() {
        String[][] result = EscapeUtil.EntityArrays.javaCtrlCharsEscape();
        assertEquals(5, result.length);
        // Should contain \b, \n, \t, \f, \r
        assertEquals("\b", result[0][0]);
        assertEquals("\\b", result[0][1]);
        assertEquals("\n", result[1][0]);
        assertEquals("\\n", result[1][1]);
    }

    // --- EntityArrays: invert preserves array dimensions ---

    @Test
    public void testEntityArrays_Invert_SingleElement() {
        String[][] input = { { "key", "value" } };
        String[][] result = EscapeUtil.EntityArrays.invert(input);
        assertEquals(1, result.length);
        assertEquals("value", result[0][0]);
        assertEquals("key", result[0][1]);
    }

    // --- EntityArrays: ISO8859_1 arrays are cloned (defensive copy) ---

    @Test
    public void testEntityArrays_ISO8859_1_ESCAPE_DefensiveCopy() {
        String[][] first = EscapeUtil.EntityArrays.iso8859_1Escape();
        String[][] second = EscapeUtil.EntityArrays.iso8859_1Escape();
        assertFalse(first == second); // different array instances
        assertEquals(first.length, second.length);
    }

    // --- EntityArrays: HTML40_EXTENDED arrays are cloned ---

    @Test
    public void testEntityArrays_HTML40_EXTENDED_ESCAPE_DefensiveCopy() {
        String[][] first = EscapeUtil.EntityArrays.html40ExtendedEscape();
        String[][] second = EscapeUtil.EntityArrays.html40ExtendedEscape();
        assertFalse(first == second);
        assertEquals(first.length, second.length);
    }

    // --- regression tests for 2026-06-10 deep-review fixes ---

    @Test
    public void testUnescapeCsvSingleQuoteChar() {
        // regression: a single '"' satisfied both first/last quote checks (same character) and
        // subSequence(1, 0) threw StringIndexOutOfBoundsException
        assertEquals("\"", EscapeUtil.unescapeCsv("\""));
    }

    @Test
    public void testCharSequenceTranslator_Translate_HugeInputDoesNotOverflowTheCapacityEstimate() {
        // The StringWriter used to be sized with input.length() * 2, which overflows to a negative capacity
        // for any CharSequence of 2^30 chars or more, so the call died with
        // "IllegalArgumentException: Negative buffer size" before a single character was translated.
        final CharSequence huge = new CharSequence() {
            @Override
            public int length() {
                return 1 << 30;
            }

            @Override
            public char charAt(final int index) {
                throw new IllegalStateException("translation-started");
            }

            @Override
            public CharSequence subSequence(final int start, final int end) {
                throw new IllegalStateException("translation-started");
            }

            @Override
            public String toString() {
                return "<huge>";
            }
        };

        assertEquals("translation-started", assertThrows(IllegalStateException.class, () -> EscapeUtil.ESCAPE_JAVA.translate(huge)).getMessage());
    }

    @Test
    public void customTranslatorMustReportAValidCodePointCount() {
        for (final int consumed : new int[] { -1, 2 }) {
            final CharSequenceTranslator invalid = new CharSequenceTranslator() {
                private boolean called;

                @Override
                public int translate(final CharSequence input, final int index, final Writer out) {
                    assertFalse(called, "Repeated translation without progress");
                    called = true;
                    return consumed;
                }
            };
            assertThrows(IllegalStateException.class, () -> invalid.translate("\uD83D\uDE00"));
        }
    }

    @Test
    public void testUnicodeUnescaperHandlesOffsetsNearIntegerMaxValue() throws IOException {
        for (final String suffix : new String[] { "\\u", "\\u0", "\\uu+0" }) {
            final StringWriter out = new StringWriter();
            assertThrows(IllegalArgumentException.class,
                    () -> EscapeUtil.UNESCAPE_JAVA.translate(sequenceEndingWith(suffix), Integer.MAX_VALUE - suffix.length(), out));
            assertEquals("", out.toString());
        }

        for (final String suffix : new String[] { "\\u0041", "\\uu+0041" }) {
            final StringWriter out = new StringWriter();
            assertEquals(suffix.length(), EscapeUtil.UNESCAPE_JAVA.translate(sequenceEndingWith(suffix), Integer.MAX_VALUE - suffix.length(), out));
            assertEquals("A", out.toString());
        }
    }

    @Test
    public void testLookupTranslatorHandlesOffsetsNearIntegerMaxValue() throws IOException {
        final StringWriter javaOut = new StringWriter();
        assertEquals(1, EscapeUtil.UNESCAPE_JAVA.translate(sequenceEndingWith("\\"), Integer.MAX_VALUE - 1, javaOut));
        assertEquals("", javaOut.toString());

        final StringWriter xmlOut = new StringWriter();
        assertEquals(0, EscapeUtil.UNESCAPE_XML.translate(sequenceEndingWith("&"), Integer.MAX_VALUE - 1, xmlOut));
        assertEquals("", xmlOut.toString());
        assertEquals(5, EscapeUtil.UNESCAPE_XML.translate(sequenceEndingWith("&amp;"), Integer.MAX_VALUE - 5, xmlOut));
        assertEquals("&", xmlOut.toString());
    }

    private static CharSequence sequenceEndingWith(final String suffix) {
        final int suffixStart = Integer.MAX_VALUE - suffix.length();
        return new CharSequence() {
            @Override
            public int length() {
                return Integer.MAX_VALUE;
            }

            @Override
            public char charAt(final int index) {
                java.util.Objects.checkIndex(index, length());
                return index < suffixStart ? 'a' : suffix.charAt(index - suffixStart);
            }

            @Override
            public CharSequence subSequence(final int start, final int end) {
                java.util.Objects.checkFromToIndex(start, end, length());
                final StringBuilder result = new StringBuilder(end - start);
                for (int index = start; index < end; index++) {
                    result.append(charAt(index));
                }
                return result;
            }
        };
    }

    @Test
    public void testEscapeJsonLeavesDelCharacterUnescaped() {
        // Only characters outside U+0020..U+007F are Unicode-escaped; DEL (U+007F) passes through.
        assertEquals("a\u007fb", EscapeUtil.escapeJson("a\u007fb"));
        assertEquals("\\u001F", EscapeUtil.escapeJson("\u001f"));
        assertEquals("\\u0080", EscapeUtil.escapeJson("\u0080"));
    }

    // ---- perf review 2026-09-26 G037 begin ----

    // G037-01/02: LookupTranslator prefix/suffix pre-filters must not change greedy longest-match results
    @Test
    public void testLookupTranslator_greedyLongestMatchWithSuffixFilter() {
        final EscapeUtil.LookupTranslator translator = new EscapeUtil.LookupTranslator(
                new String[][] { { "ab", "1" }, { "abc", "2" }, { "abxy", "3" }, { "b", "4" }, { "\u00e9", "E" }, { "\ud83d\ude00", "S" } });

        assertEquals("2", translator.translate("abc"));
        assertEquals("1x", translator.translate("abx"));
        assertEquals("3", translator.translate("abxy"));
        assertEquals("1q4", translator.translate("abqb"));
        assertEquals("a", translator.translate("a"));
        assertEquals("", translator.translate(""));
        assertEquals("E\u00e8E", translator.translate("\u00e9\u00e8\u00e9"));
        assertEquals("xSy\ud83d\ude01", translator.translate("x\ud83d\ude00y\ud83d\ude01"));
        assertEquals("21", translator.translate(new StringBuilder("abcab")));
        assertEquals("", new EscapeUtil.LookupTranslator((CharSequence[][]) null).translate(""));
        assertEquals("abc", new EscapeUtil.LookupTranslator().translate("abc"));
    }

    // G037-01/02: randomized differential against the plain longest-match reference algorithm
    @Test
    public void testLookupTranslator_matchesReferenceAlgorithm() {
        final String[][] table = { { "&a;", "A" }, { "&ab;", "B" }, { "&abc", "C" }, { "a", "x" }, { "b;", "y" }, { "&", "z" }, { "c;c", "w" } };
        final EscapeUtil.LookupTranslator translator = new EscapeUtil.LookupTranslator(table);
        final java.util.Map<String, String> map = new java.util.HashMap<>();

        for (final String[] row : table) {
            map.put(row[0], row[1]);
        }

        final char[] alphabet = { '&', 'a', 'b', 'c', ';', 'd' };
        final java.util.Random random = new java.util.Random(260926L);

        for (int trial = 0; trial < 3000; trial++) {
            final char[] chars = new char[random.nextInt(12)];

            for (int i = 0; i < chars.length; i++) {
                chars[i] = alphabet[random.nextInt(alphabet.length)];
            }

            final String input = new String(chars);
            final StringBuilder expected = new StringBuilder();
            int pos = 0;

            while (pos < input.length()) {
                String replacement = null;
                int matched = 0;

                for (int len = Math.min(4, input.length() - pos); len >= 1 && replacement == null; len--) {
                    replacement = map.get(input.substring(pos, pos + len));
                    matched = len;
                }

                if (replacement == null) {
                    expected.append(input.charAt(pos++));
                } else {
                    expected.append(replacement);
                    pos += matched;
                }
            }

            assertEquals(expected.toString(), translator.translate(input), input);
        }
    }

    // G037-01/02: every bundled HTML entity (incl. non-ASCII prefixes) still escapes and unescapes, adjacent and truncated
    @Test
    public void testHtmlEntityTables_roundTripAfterLookupPrefilters() {
        final StringBuilder raw = new StringBuilder();

        for (final String[][] table : new String[][][] { EscapeUtil.EntityArrays.basicEscape(), EscapeUtil.EntityArrays.iso8859_1Escape(),
                EscapeUtil.EntityArrays.html40ExtendedEscape() }) {
            for (final String[] row : table) {
                assertEquals(row[1], EscapeUtil.escapeHtml4(row[0]), row[0]);
                assertEquals(row[0], EscapeUtil.unescapeHtml4(row[1]), row[1]);
                assertEquals("x" + row[0] + "y", EscapeUtil.unescapeHtml4("x" + row[1] + "y"), row[1]);
                raw.append(row[0]);
            }
        }

        assertEquals(raw.toString(), EscapeUtil.unescapeHtml4(EscapeUtil.escapeHtml4(raw.toString())));
        assertEquals("&amp", EscapeUtil.unescapeHtml4("&amp"));
        assertEquals("&thetasym", EscapeUtil.unescapeHtml4("&thetasym"));
        assertEquals("&amp;", EscapeUtil.unescapeHtml4("&amp;amp;"));
        assertEquals("\u03d1\u039c&", EscapeUtil.unescapeHtml4("&thetasym;&Mu;&"));
        assertEquals("&nosuch;<", EscapeUtil.unescapeHtml4("&nosuch;&lt;"));
        assertEquals("'&\"<>", EscapeUtil.unescapeXml("&apos;&amp;&quot;&lt;&gt;"));
        assertEquals("&euro;&diams;&eacute;", EscapeUtil.escapeHtml4("\u20ac\u2666\u00e9"));
        assertEquals("&amp;euro;\u2666&eacute;", EscapeUtil.escapeHtml3("&euro;\u2666\u00e9"));
        assertEquals("&#127;a\u4f60", EscapeUtil.escapeXml10("\u007fa\u4f60\u0001\ufffe"));
    }

    // G037-03 (NOTED, not changed): pins octal unescaping edge cases (Octal/Unicode/Lookup chain order)
    @Test
    public void testUnescapeJava_octalEdgeCases() {
        assertEquals("\u0000", EscapeUtil.unescapeJava("\\0"));
        assertEquals("\u00ff", EscapeUtil.unescapeJava("\\377"));
        assertEquals(" 0", EscapeUtil.unescapeJava("\\400"));
        assertEquals("\u0007x", EscapeUtil.unescapeJava("\\7x"));
        assertEquals("?7", EscapeUtil.unescapeJava("\\0777"));
        assertEquals("8", EscapeUtil.unescapeJava("\\8"));
        assertEquals("a\u0001b\nc", EscapeUtil.unescapeJava("a\\1b\\nc"));
        assertEquals("", EscapeUtil.unescapeJava("\\"));
        assertEquals("plain text", EscapeUtil.unescapeJava("plain text"));
    }

    // G037-04: pins that the String-returning translate equals the Writer-based translate (guards any future writer swap)
    @Test
    public void testTranslate_toStringMatchesWriterOutput() throws IOException {
        final String input = "Tab\tQuote\" \u4f60\ud83d\ude00 & <x> \\ /";

        for (final CharSequenceTranslator translator : new CharSequenceTranslator[] { EscapeUtil.ESCAPE_JAVA, EscapeUtil.ESCAPE_JSON,
                EscapeUtil.ESCAPE_ECMASCRIPT, EscapeUtil.ESCAPE_HTML4, EscapeUtil.ESCAPE_XML10, EscapeUtil.ESCAPE_XML11, EscapeUtil.ESCAPE_CSV }) {
            final StringWriter writer = new StringWriter();
            translator.translate(input, writer);
            assertEquals(writer.toString(), translator.translate(input));
            assertEquals(writer.toString(), translator.translate(new StringBuilder(input)));
        }

        assertEquals("", EscapeUtil.ESCAPE_JAVA.translate(""));
        assertNull(EscapeUtil.ESCAPE_JAVA.translate(null));
        assertEquals("\\uD83D\\uDE00", EscapeUtil.escapeJava("\ud83d\ude00"));
    }
    // ---- perf review 2026-09-26 G037 end ----

    // ---- deep review 2026-11-02 G041 begin ----
    // G041-01: escapeJson/escapeEcmaScript skip the translator chain for input it would copy unchanged; pin that every
    // input still gives the translator's result, as a fresh String, for each single char and for mixed strings.
    @Test
    public void testEscapeJsonAndEcmaScript_matchTranslatorForEveryChar() {
        for (int c = 0; c <= Character.MAX_VALUE; c++) {
            final String single = String.valueOf((char) c);
            assertEquals(EscapeUtil.ESCAPE_JSON.translate(single), EscapeUtil.escapeJson(single), "json char " + c);
            assertEquals(EscapeUtil.ESCAPE_ECMASCRIPT.translate(single), EscapeUtil.escapeEcmaScript(single), "ecma char " + c);

            final String framed = "a" + single + "z";
            assertEquals(EscapeUtil.ESCAPE_JSON.translate(framed), EscapeUtil.escapeJson(framed), "json framed " + c);
            assertEquals(EscapeUtil.ESCAPE_ECMASCRIPT.translate(framed), EscapeUtil.escapeEcmaScript(framed), "ecma framed " + c);
        }
    }

    // G041-01: boundary chars of the pass-through range, special chars first/middle/last, surrogates, null and empty.
    @Test
    public void testEscapeJsonAndEcmaScript_passThroughEdgesAndFreshResult() {
        assertNull(EscapeUtil.escapeJson(null));
        assertNull(EscapeUtil.escapeEcmaScript(null));
        assertEquals("", EscapeUtil.escapeJson(""));
        assertEquals("", EscapeUtil.escapeEcmaScript(""));

        final char del = (char) 0x7F;
        final char unit1F = (char) 0x1F;
        final char unit80 = (char) 0x80;
        final char high = (char) 0xD83D;
        final char low = (char) 0xDE00;

        final String plain = " ~" + del + " plain ASCII 0123456789 {}[]:,.;!?#$%&*()+-=<>@^_`|";
        assertEquals(plain, EscapeUtil.escapeJson(plain));
        assertEquals(plain, EscapeUtil.escapeEcmaScript(plain));
        // the translator path always produced a new String for a non-empty input
        Assertions.assertNotSame(plain, EscapeUtil.escapeJson(plain));
        Assertions.assertNotSame(plain, EscapeUtil.escapeEcmaScript(plain));

        assertEquals("it's", EscapeUtil.escapeJson("it's"));
        assertEquals("it\\'s", EscapeUtil.escapeEcmaScript("it's"));
        assertEquals("\\/a", EscapeUtil.escapeJson("/a"));
        assertEquals("a\\\"b", EscapeUtil.escapeJson("a\"b"));
        assertEquals("ab\\\\", EscapeUtil.escapeJson("ab\\"));
        assertEquals("\\u001Fa", EscapeUtil.escapeJson(unit1F + "a"));
        assertEquals("a\\u0080", EscapeUtil.escapeEcmaScript("a" + unit80));
        assertEquals("x\\uD83D\\uDE00y", EscapeUtil.escapeJson("x" + high + low + "y"));
        assertEquals("x\\uD83Dy", EscapeUtil.escapeEcmaScript("x" + high + "y"));
        assertEquals("tab\\there", EscapeUtil.escapeJson("tab\there"));

        final java.util.Random random = new java.util.Random(20261102L);
        final char[] alphabet = { 'a', 'Z', '0', ' ', '~', del, unit80, unit1F, '"', '\'', '\\', '/', '\n', (char) 0xE9, (char) 0x4E2D, high, low };

        for (int trial = 0; trial < 5000; trial++) {
            final char[] chars = new char[random.nextInt(12)];

            for (int i = 0; i < chars.length; i++) {
                // mostly pass-through chars, so that many trials take the shortcut
                chars[i] = random.nextInt(4) == 0 ? alphabet[random.nextInt(alphabet.length)] : alphabet[random.nextInt(5)];
            }

            final String s = new String(chars);
            assertEquals(EscapeUtil.ESCAPE_JSON.translate(s), EscapeUtil.escapeJson(s), s);
            assertEquals(EscapeUtil.ESCAPE_ECMASCRIPT.translate(s), EscapeUtil.escapeEcmaScript(s), s);
        }
    }
    // ---- deep review 2026-11-02 G041 end ----

    // ---- deep review 2026-11-02b G041 begin ----
    // G041-01: unescapeJava/unescapeEcmaScript/unescapeJson skip the translator chain for input without a backslash;
    // pin that every single char, alone and framed, still gives the translator's result.
    @Test
    public void testUnescapeJavaStyle_matchTranslatorForEveryChar_r116() {
        for (int c = 0; c <= Character.MAX_VALUE; c++) {
            final String single = String.valueOf((char) c);
            final String framed = "a" + single + "z";

            for (final String s : new String[] { single, framed }) {
                final String expected = EscapeUtil.UNESCAPE_JAVA.translate(s);
                assertEquals(expected, EscapeUtil.unescapeJava(s), "java char " + c);
                assertEquals(expected, EscapeUtil.unescapeEcmaScript(s), "ecma char " + c);
                assertEquals(expected, EscapeUtil.unescapeJson(s), "json char " + c);
            }
        }
    }

    // G041-01: null, empty, fresh result, surrogates, escapes at the start/middle/end, malformed escapes still throwing,
    // and random strings mixing escape-forming chars with plain ones, all against the translator path.
    @Test
    public void testUnescapeJavaStyle_passThroughEdgesAndFreshResult_r116() {
        assertNull(EscapeUtil.unescapeJava(null));
        assertNull(EscapeUtil.unescapeEcmaScript(null));
        assertNull(EscapeUtil.unescapeJson(null));
        assertEquals("", EscapeUtil.unescapeJava(""));
        assertEquals("", EscapeUtil.unescapeEcmaScript(""));
        assertEquals("", EscapeUtil.unescapeJson(""));

        final char high = (char) 0xD83D;
        final char low = (char) 0xDE00;
        final String plain = "plain 'text' \"quoted\" / u0041 n t 0123 " + high + low + " lone " + low + high + " " + (char) 0x4E2D + (char) 0;
        assertEquals(plain, EscapeUtil.unescapeJava(plain));
        assertEquals(plain, EscapeUtil.unescapeEcmaScript(plain));
        assertEquals(plain, EscapeUtil.unescapeJson(plain));
        // the translator path always produced a new String for a non-empty input
        Assertions.assertNotSame(plain, EscapeUtil.unescapeJava(plain));
        Assertions.assertNotSame(plain, EscapeUtil.unescapeEcmaScript(plain));
        Assertions.assertNotSame(plain, EscapeUtil.unescapeJson(plain));

        assertEquals("\nabc", EscapeUtil.unescapeJava("\\nabc"));
        assertEquals("a\"b", EscapeUtil.unescapeJson("a\\\"b"));
        assertEquals("abc'", EscapeUtil.unescapeEcmaScript("abc\\'"));
        assertEquals("abc", EscapeUtil.unescapeJava("abc\\"));
        assertEquals("A%", EscapeUtil.unescapeJson("\\u0041\\45"));
        assertThrows(IllegalArgumentException.class, () -> EscapeUtil.unescapeJava("abc\\u12"));
        assertThrows(IllegalArgumentException.class, () -> EscapeUtil.unescapeEcmaScript("\\uXYZW"));
        assertThrows(IllegalArgumentException.class, () -> EscapeUtil.unescapeJson("x\\u"));

        final java.util.Random random = new java.util.Random(202611022L);
        final char[] alphabet = { 'a', 'Z', ' ', '"', '\'', '/', 'u', 'n', '0', '3', '7', '4', 'A', 'f', '+', (char) 0xE9, high, low, '\\' };

        for (int trial = 0; trial < 5000; trial++) {
            final char[] chars = new char[random.nextInt(12)];

            for (int i = 0; i < chars.length; i++) {
                // backslash-free in most trials, so that many trials take the shortcut
                chars[i] = alphabet[random.nextInt(trial % 2 == 0 ? alphabet.length - 1 : alphabet.length)];
            }

            final String s = new String(chars);
            String expected;

            try {
                expected = EscapeUtil.UNESCAPE_JAVA.translate(s);
            } catch (final IllegalArgumentException e) {
                expected = null;
            }

            if (expected == null) {
                assertThrows(IllegalArgumentException.class, () -> EscapeUtil.unescapeJava(s), s);
                assertThrows(IllegalArgumentException.class, () -> EscapeUtil.unescapeEcmaScript(s), s);
                assertThrows(IllegalArgumentException.class, () -> EscapeUtil.unescapeJson(s), s);
            } else {
                assertEquals(expected, EscapeUtil.unescapeJava(s), s);
                assertEquals(expected, EscapeUtil.unescapeEcmaScript(s), s);
                assertEquals(expected, EscapeUtil.unescapeJson(s), s);
            }
        }
    }
    // ---- deep review 2026-11-02b G041 end ----

    @Test
    public void testNumericEntityUnescaper_errorIfNoSemiColonIgnoresNonDigits() {
        final EscapeUtil.NumericEntityUnescaper strict = new EscapeUtil.NumericEntityUnescaper(EscapeUtil.NumericEntityUnescaper.OPTION.errorIfNoSemiColon);

        // Non-numeric sequences after &# or &#x are not numeric entities and must pass through unchanged
        assertEquals("&#foo", strict.translate("&#foo"));
        assertEquals("a &# b", strict.translate("a &# b"));
        assertEquals("&#xgoo", strict.translate("&#xgoo"));
        assertEquals("&#XGoo", strict.translate("&#XGoo"));
        assertEquals("&#;", strict.translate("&#;"));
        assertEquals("&#x;", strict.translate("&#x;"));
        assertEquals("&#", strict.translate("&#"));
        assertEquals("&#x", strict.translate("&#x"));

        // Actual numeric entities with digits and no trailing ';' must still throw IllegalArgumentException
        assertThrows(IllegalArgumentException.class, () -> strict.translate("&#65"));
        assertThrows(IllegalArgumentException.class, () -> strict.translate("&#65foo"));
        assertThrows(IllegalArgumentException.class, () -> strict.translate("&#x41"));
        assertThrows(IllegalArgumentException.class, () -> strict.translate("&#x41foo"));

        // Properly terminated numeric entities still unescape
        assertEquals("A", strict.translate("&#65;"));
        assertEquals("A", strict.translate("&#x41;"));
    }

    @Test
    public void testUnicodeEscaper_rejectsNegativeCodepoints() throws IOException {
        final EscapeUtil.UnicodeEscaper escaper = EscapeUtil.UnicodeEscaper.below(32);
        final StringWriter out = new StringWriter();
        assertThrows(IllegalArgumentException.class, () -> escaper.translate(-1, out));
        assertThrows(IllegalArgumentException.class, () -> escaper.translate(Integer.MIN_VALUE, out));
        assertEquals("", out.toString());

        assertTrue(escaper.translate(0, out));
        assertEquals("\\u0000", out.toString());
    }

    @Test
    public void testPassThroughFastPathsAndMergedTables_matchTranslators() {
        for (int c = 0; c <= Character.MAX_VALUE; c++) {
            final String single = String.valueOf((char) c);
            assertEquals(EscapeUtil.ESCAPE_JAVA.translate(single), EscapeUtil.escapeJava(single), "java " + c);
            assertEquals(EscapeUtil.ESCAPE_HTML3.translate(single), EscapeUtil.escapeHtml3(single), "html3 " + c);
            assertEquals(EscapeUtil.ESCAPE_HTML4.translate(single), EscapeUtil.escapeHtml4(single), "html4 " + c);
            assertEquals(EscapeUtil.ESCAPE_XML10.translate(single), EscapeUtil.escapeXml10(single), "xml10 " + c);
            assertEquals(EscapeUtil.ESCAPE_XML11.translate(single), EscapeUtil.escapeXml11(single), "xml11 " + c);
            assertEquals(EscapeUtil.ESCAPE_CSV.translate(single), EscapeUtil.escapeCsv(single), "csv " + c);
        }

        final String plainAscii = "Plain ASCII text 12345 []{}()+-=*/";
        assertEquals(plainAscii, EscapeUtil.escapeJava(plainAscii));
        Assertions.assertNotSame(plainAscii, EscapeUtil.escapeJava(plainAscii));
        assertEquals(plainAscii, EscapeUtil.escapeHtml3(plainAscii));
        Assertions.assertNotSame(plainAscii, EscapeUtil.escapeHtml3(plainAscii));
        assertEquals(plainAscii, EscapeUtil.escapeHtml4(plainAscii));
        Assertions.assertNotSame(plainAscii, EscapeUtil.escapeHtml4(plainAscii));
        assertEquals(plainAscii, EscapeUtil.escapeXml10(plainAscii));
        Assertions.assertNotSame(plainAscii, EscapeUtil.escapeXml10(plainAscii));
        assertEquals(plainAscii, EscapeUtil.escapeXml11(plainAscii));
        Assertions.assertNotSame(plainAscii, EscapeUtil.escapeXml11(plainAscii));

        final String noAmpersand = "<p>Plain text without entities</p>";
        assertEquals(noAmpersand, EscapeUtil.unescapeHtml3(noAmpersand));
        Assertions.assertNotSame(noAmpersand, EscapeUtil.unescapeHtml3(noAmpersand));
        assertEquals(noAmpersand, EscapeUtil.unescapeHtml4(noAmpersand));
        Assertions.assertNotSame(noAmpersand, EscapeUtil.unescapeHtml4(noAmpersand));
        assertEquals(noAmpersand, EscapeUtil.unescapeXml(noAmpersand));
        Assertions.assertNotSame(noAmpersand, EscapeUtil.unescapeXml(noAmpersand));

        final String plainCsv = "plain_csv_field";
        assertEquals(plainCsv, EscapeUtil.escapeCsv(plainCsv));
        Assertions.assertNotSame(plainCsv, EscapeUtil.escapeCsv(plainCsv));
        assertEquals(plainCsv, EscapeUtil.unescapeCsv(plainCsv));
        Assertions.assertNotSame(plainCsv, EscapeUtil.unescapeCsv(plainCsv));
        assertEquals("", EscapeUtil.escapeCsv(""));
        assertEquals("", EscapeUtil.unescapeCsv(""));
        assertEquals("", EscapeUtil.unescapeCsv("\"\""));
        assertEquals("\"", EscapeUtil.unescapeCsv("\""));
        assertEquals("a,\"b\"\nc", EscapeUtil.unescapeCsv(EscapeUtil.escapeCsv("a,\"b\"\nc")));
    }

    @Test
    public void testEscapeAndUnescapeMethodsHaveMayReturnNullAnnotation() throws Exception {
        final String[] methodNames = { "escapeJava", "escapeEcmaScript", "escapeJson", "unescapeJava", "unescapeEcmaScript", "unescapeJson", "escapeHtml4",
                "escapeHtml3", "unescapeHtml4", "unescapeHtml3", "escapeXml10", "escapeXml11", "unescapeXml", "escapeCsv", "unescapeCsv" };

        for (final String methodName : methodNames) {
            final java.lang.reflect.Method method = EscapeUtil.class.getMethod(methodName, String.class);
            assertTrue(method.isAnnotationPresent(com.landawn.abacus.annotation.MayReturnNull.class), () -> methodName + " missing @MayReturnNull");
        }
    }
}
