package com.landawn.abacus.util;

import static com.landawn.abacus.util.Strings.base64Encode;
import static com.landawn.abacus.util.Strings.base64EncodeString;
import static com.landawn.abacus.util.Strings.join;
import static com.landawn.abacus.util.Strings.reverse;
import static com.landawn.abacus.util.Strings.rotate;
import static com.landawn.abacus.util.Strings.shuffle;
import static com.landawn.abacus.util.Strings.sort;
import static com.landawn.abacus.util.Strings.substring;
import static com.landawn.abacus.util.Strings.substringAfter;
import static com.landawn.abacus.util.Strings.substringBefore;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.commons.lang3.StringUtils;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.util.Strings.StrUtil;
import com.landawn.abacus.util.u.Optional;

/** Strings general contracts, including regression cases. */
public class StringsTest extends StringsTestSupport {

    // B2 : decode-only charsets

    /** A charset with no encoder, or {@code null} if this JDK ships none. JDK 25 ships ISO-2022-CN and x-JISAutoDetect. */
    private static Charset decodeOnlyCharset() {
        for (final Charset cs : Charset.availableCharsets().values()) {
            if (!cs.canEncode()) {
                return cs;
            }
        }

        return null;
    }

    private static byte[] g072ReportingUtf8Encode(final String str) throws java.nio.charset.CharacterCodingException {
        final java.nio.ByteBuffer encoded = StandardCharsets.UTF_8.newEncoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                .encode(java.nio.CharBuffer.wrap(str));
        final byte[] result = new byte[encoded.remaining()];
        encoded.get(result);
        return result;
    }

    @Test
    public void testAppendIfMissing() {
        assertEquals("abc.txt", Strings.appendIfMissing("abc", ".txt"));
        assertEquals("abc.txt", Strings.appendIfMissing("abc.txt", ".txt"));
        assertNull(Strings.appendIfMissing(null, ".txt"));
    }

    @Test
    public void testAppendIfMissing_EmptySuffix() {
        assertThrows(IllegalArgumentException.class, () -> Strings.appendIfMissing("abc", ""));
    }

    // center

    @Test
    public void testCenter() {
        assertEquals("  abc  ", Strings.center("abc", 7));
        assertEquals(" abc  ", Strings.center("abc", 6));
        assertEquals("abc", Strings.center("abc", 3));
        assertEquals("abc", Strings.center("abc", 2));
        assertEquals("   ", Strings.center(null, 3));
    }

    @Test
    public void testCenter_PaddingDistribution() {
        assertEquals(" ab ", Strings.center("ab", 4));
        // Odd extra: extra goes on the right.
        assertEquals(" a  ", Strings.center("a", 4));
        assertEquals("    ", Strings.center("", 4));
        assertEquals("    ", Strings.center((String) null, 4));
        assertEquals("abcd", Strings.center("abcd", 2));
        assertThrows(IllegalArgumentException.class, () -> Strings.center("a", -1));
    }

    @Test
    public void testCenter_WithChar() {
        assertEquals("**abc**", Strings.center("abc", 7, '*'));
        assertEquals("*abc**", Strings.center("abc", 6, '*'));
        assertEquals("abc", Strings.center("abc", 3, '*'));
    }

    @Test
    public void testCenter_WithString() {
        assertEquals("--abc--", Strings.center("abc", 7, "--"));
        assertEquals("-abc--", Strings.center("abc", 6, "-"));
        assertEquals("abc", Strings.center("abc", 3, "-"));
        assertEquals("-----", Strings.center(null, 5, "-"));
    }

    @Test
    public void testCenterSize() {
        assertEquals("    ", Strings.center(null, 4));
        assertEquals("    ", Strings.center("", 4));
        assertEquals(" ab ", Strings.center("ab", 4));
        assertEquals("abcd", Strings.center("abcd", 2));
        assertEquals(" a  ", Strings.center("a", 4));
    }

    @Test
    public void testCenterSizeChar() {
        assertEquals("yyyy", Strings.center(null, 4, 'y'));
        assertEquals("yayy", Strings.center("a", 4, 'y'));
    }

    @Test
    public void testCenterSizeStr() {
        assertEquals("yzayz", Strings.center("a", 5, "yz"));
        assertEquals("  abc  ", Strings.center("abc", 7, ""));
        assertEquals("ab", Strings.center("ab", 1, "yz"));
    }

    @Test
    public void testCenterWithChar() {
        assertEquals("xxabxx", Strings.center("ab", 6, 'x'));
        assertEquals("xabxx", Strings.center("ab", 5, 'x'));
    }

    @Test
    public void testCenterWithString() {
        assertEquals("--ab--", Strings.center("ab", 6, "--"));
        assertEquals("-ab--", Strings.center("ab", 5, "-"));
    }

    @Test
    public void testC507_padAndCenterSurfaceOutOfMemoryErrorLikeRepeat() {
        assertThrows(OutOfMemoryError.class, () -> Strings.padStart("a", Integer.MAX_VALUE, "xy"));
        assertThrows(OutOfMemoryError.class, () -> Strings.padEnd("a", Integer.MAX_VALUE, "xy"));
        assertThrows(OutOfMemoryError.class, () -> Strings.center("a", Integer.MAX_VALUE, "xy"));
        assertThrows(OutOfMemoryError.class, () -> Strings.repeat("xy", Integer.MAX_VALUE));
    }

    // chomp

    @Test
    public void testChomp() {
        assertEquals("abc", Strings.chomp("abc\n"));
        assertEquals("abc", Strings.chomp("abc\r\n"));
        assertEquals("abc", Strings.chomp("abc\r"));
        assertEquals("abc", Strings.chomp("abc"));
        assertNull(Strings.chomp(null));
    }

    @Test
    public void testChomp_EdgeCases() {
        assertNull(Strings.chomp(null));
        assertEquals("", Strings.chomp(""));
        assertEquals("abc", Strings.chomp("abc\r"));
        assertEquals("abc", Strings.chomp("abc\n"));
        assertEquals("abc", Strings.chomp("abc\r\n"));
        assertEquals("abc\r\n", Strings.chomp("abc\r\n\r\n"));
        assertEquals("abc", Strings.chomp("abc"));
    }

    @Test
    public void testChomp_FullCoverage() {
        // null
        assertNull(Strings.chomp(null));

        // empty
        assertEquals("", Strings.chomp(""));

        // single char \r
        assertEquals("", Strings.chomp("\r"));

        // single char \n
        assertEquals("", Strings.chomp("\n"));

        // single char non-newline
        assertEquals("a", Strings.chomp("a"));

        // ends with \r\n
        assertEquals("abc", Strings.chomp("abc\r\n"));

        // ends with \n
        assertEquals("abc", Strings.chomp("abc\n"));

        // ends with \r
        assertEquals("abc", Strings.chomp("abc\r"));

        // ends with non-newline (lastIdx++)
        assertEquals("abc", Strings.chomp("abc"));

        // \r\n\r\n - only removes last pair
        assertEquals("abc\r\n", Strings.chomp("abc\r\n\r\n"));

        // \n\r - removes only \r (last char)
        assertEquals("abc\n", Strings.chomp("abc\n\r"));
    }

    @Test
    public void testChompEach() {
        String[] array = { "a\n", "b\r\n", "c" };
        Strings.chompEach(array);
        assertArrayEquals(new String[] { "a", "b", "c" }, array);
    }

    @Test
    public void testChompEach_EdgeCases() {
        String[] array = { "abc\n", "def\r\n", "ghi" };
        Strings.chompEach(array);
        assertEquals("abc", array[0]);
        assertEquals("def", array[1]);
        assertEquals("ghi", array[2]);
    }

    // chop

    @Test
    public void testChop() {
        assertEquals("ab", Strings.chop("abc"));
        assertEquals("abc", Strings.chop("abc\r\n"));
        assertEquals("", Strings.chop("a"));
        assertEquals("", Strings.chop(""));
        assertNull(Strings.chop(null));
    }

    @Test
    public void testChop_EdgeCases() {
        assertNull(Strings.chop(null));
        assertEquals("", Strings.chop(""));
        assertEquals("ab", Strings.chop("abc"));
        assertEquals("abc", Strings.chop("abc\r\n"));
        assertEquals("abc\n", Strings.chop("abc\n\r"));
        assertEquals("", Strings.chop("a"));
    }

    @Test
    public void testChop_PreservesSurrogatePairs() {
        final String emoji = "\uD83D\uDE00";

        assertEquals("", Strings.chop(emoji));
        assertEquals("a", Strings.chop("a" + emoji));
    }

    @Test
    public void testC556_chopOfASingleCodePointIsEmpty() {
        assertEquals("", Strings.chop(SMILE));
        assertEquals("", Strings.chop("a"));
        assertEquals("", Strings.chop("\r\n"));
        assertEquals("", Strings.chop(""));
        assertNull(Strings.chop(null));
        assertEquals(SMILE, Strings.chop(SMILE + GRIN));
        assertEquals("\r", Strings.chop("\r\r\n"));
    }

    @Test
    public void testChopEach() {
        String[] array = { "abc", "xy", "z" };
        Strings.chopEach(array);
        assertArrayEquals(new String[] { "ab", "x", "" }, array);
    }

    @Test
    public void testChopEach_EdgeCases() {
        String[] array = { "abc", "de", "f" };
        Strings.chopEach(array);
        assertEquals("ab", array[0]);
        assertEquals("d", array[1]);
        assertEquals("", array[2]);
    }

    // commonPrefix

    @Test
    public void testCommonPrefix() {
        assertEquals("abc", Strings.commonPrefix("abcdef", "abcxyz"));
        assertEquals("", Strings.commonPrefix("abc", "xyz"));
        assertNull(Strings.commonPrefix(null, "abc"));
    }

    @Test
    public void testCommonPrefix_EdgeCases() {
        assertNull(Strings.commonPrefix(null, null));
        assertNull(Strings.commonPrefix(null, "abc"));
        assertNull(Strings.commonPrefix("abc", null));
        assertEquals("abc", Strings.commonPrefix("abc", "abcdef"));
        assertEquals("", Strings.commonPrefix("abc", "xyz"));
        assertEquals("ab", Strings.commonPrefix("abc", "abx"));
    }

    @Test
    public void testCommonPrefix_Multiple() {
        assertEquals("abc", Strings.commonPrefix("abcdef", "abcxyz", "abc123"));
        assertEquals("", Strings.commonPrefix("abc", "xyz", "123"));
    }

    @Test
    public void testCommonPrefix_VarArgs_EdgeCases() {
        assertEquals("ab", Strings.commonPrefix("abc", "abd", "abe"));
        assertEquals("", Strings.commonPrefix("abc", "xyz"));
        assertNull(Strings.commonPrefix((CharSequence[]) null));
    }

    @Test
    public void testCommonPrefix_VarArgs_FullCoverage() {
        // empty array
        assertNull(Strings.commonPrefix(new CharSequence[0]));

        // single element
        assertEquals("prefix", Strings.commonPrefix(new CharSequence[] { "prefix" }));
        assertEquals("", Strings.commonPrefix(new CharSequence[] { "" }));
        assertNull(Strings.commonPrefix(new CharSequence[] { null }));

        // any empty
        assertEquals("", Strings.commonPrefix(new CharSequence[] { "hello", "", "help" }));

        // three elements with common prefix
        assertEquals("fl", Strings.commonPrefix(new CharSequence[] { "flower", "flow", "flight" }));

        // no common prefix among 3
        assertEquals("", Strings.commonPrefix(new CharSequence[] { "dog", "racecar", "car" }));

        // two elements
        assertEquals("ab", Strings.commonPrefix(new CharSequence[] { "abc", "ab" }));
    }

    @Test
    public void testCommonPrefixTwoArgs() {
        assertNull(Strings.commonPrefix(null, null));
        assertEquals("", Strings.commonPrefix("", "abc"));
        assertEquals("", Strings.commonPrefix("abc", ""));
        assertEquals("abc", Strings.commonPrefix("abc", "abc"));
        assertEquals("ab", Strings.commonPrefix("abc", "abxyz"));
        assertEquals("", Strings.commonPrefix("abc", "xyz"));
    }

    @Test
    public void testCommonPrefixVarArgs() {
        assertNull(Strings.commonPrefix());
        assertNull(Strings.commonPrefix((CharSequence[]) null));
        assertEquals("abc", Strings.commonPrefix("abc"));
        assertEquals("a", Strings.commonPrefix("abc", "axy", "aijk"));
        assertEquals("", Strings.commonPrefix("abc", "xyz", "123"));
    }

    // commonSuffix

    @Test
    public void testCommonSuffix() {
        assertEquals("xyz", Strings.commonSuffix("abcxyz", "defxyz"));
        assertEquals("", Strings.commonSuffix("abc", "xyz"));
        assertNull(Strings.commonSuffix(null, "abc"));
    }

    @Test
    public void testCommonSuffix_EdgeCases() {
        assertNull(Strings.commonSuffix(null, null));
        assertNull(Strings.commonSuffix(null, "abc"));
        assertNull(Strings.commonSuffix("abc", null));
        assertEquals("abc", Strings.commonSuffix("abc", "xyzabc"));
        assertEquals("", Strings.commonSuffix("abc", "xyz"));
        assertEquals("bc", Strings.commonSuffix("abc", "xbc"));
    }

    @Test
    public void testCommonSuffix_Multiple() {
        assertEquals("xyz", Strings.commonSuffix("abcxyz", "defxyz", "123xyz"));
        assertEquals("", Strings.commonSuffix("abc", "xyz", "123"));
    }

    @Test
    public void testCommonSuffix_VarArgs_EdgeCases() {
        assertEquals("bc", Strings.commonSuffix("abc", "xbc", "ybc"));
        assertEquals("", Strings.commonSuffix("abc", "xyz"));
        assertNull(Strings.commonSuffix((CharSequence[]) null));
    }

    @Test
    public void testCommonSuffix_VarArgs_FullCoverage() {
        // empty array
        assertNull(Strings.commonSuffix(new CharSequence[0]));

        // single element
        assertEquals("suffix", Strings.commonSuffix(new CharSequence[] { "suffix" }));
        assertEquals("", Strings.commonSuffix(new CharSequence[] { "" }));
        assertNull(Strings.commonSuffix(new CharSequence[] { null }));

        // any empty
        assertEquals("", Strings.commonSuffix(new CharSequence[] { "testing", "", "eating" }));

        // three elements with common suffix
        assertEquals("ting", Strings.commonSuffix(new CharSequence[] { "testing", "eating", "meeting" }));

        // no common suffix among 3
        assertEquals("", Strings.commonSuffix(new CharSequence[] { "abc", "xyz", "123" }));

        // two elements
        assertEquals("bc", Strings.commonSuffix(new CharSequence[] { "abc", "bc" }));
    }

    @Test
    public void testCommonSuffixTwoArgs() {
        assertNull(Strings.commonSuffix(null, null));
        assertEquals("", Strings.commonSuffix("", "abc"));
        assertEquals("", Strings.commonSuffix("abc", ""));
        assertEquals("abc", Strings.commonSuffix("abc", "abc"));
        assertEquals("bc", Strings.commonSuffix("abc", "xbc"));
        assertEquals("", Strings.commonSuffix("abc", "xyz"));
    }

    @Test
    public void testCommonSuffixVarArgs() {
        assertNull(Strings.commonSuffix());
        assertNull(Strings.commonSuffix((CharSequence[]) null));
        assertEquals("abc", Strings.commonSuffix("abc"));
        assertEquals("c", Strings.commonSuffix("abc", "xyc", "ijkc"));
        assertEquals("", Strings.commonSuffix("abc", "xyz", "123"));
    }

    @Test
    public void testCompare() {
        // normal
        assertEquals(0, Strings.compare("abc", "abc"));
        assertTrue(Strings.compare("abc", "def") < 0);
        assertTrue(Strings.compare("def", "abc") > 0);
        // case-sensitive: lowercase > uppercase
        assertTrue(Strings.compare("abc", "ABC") > 0);
        assertNotEquals(0, Strings.compare("abc", "ABC"));
        // null/empty edge
        assertEquals(-1, Strings.compare(null, "abc"));
        assertEquals(1, Strings.compare("abc", null));
        assertEquals(0, Strings.compare(null, null));
        assertTrue(Strings.compare("", "a") < 0);
        assertEquals(0, Strings.compare("", ""));
        // consistency with String.compareTo
        assertEquals("abc".compareTo("abd"), Strings.compare("abc", "abd"));
    }

    @Test
    public void testConstants() {
        assertEquals("null", Strings.NULL);
        assertEquals("", Strings.EMPTY);
        assertEquals(" ", Strings.SPACE);
        assertEquals("\n", Strings.LF);
        assertEquals("\r", Strings.CR);
        assertEquals("\r\n", Strings.CR_LF);
        assertEquals('\0', Strings.CHAR_ZERO);
        assertEquals(' ', Strings.CHAR_SPACE);
        assertEquals('\n', Strings.CHAR_LF);
        assertEquals('\r', Strings.CHAR_CR);
        assertEquals(", ", Strings.COMMA_SPACE);
        assertEquals(", ", Strings.ELEMENT_SEPARATOR);
    }

    @Test
    public void testCsOrdinalConstantMatchesItsName() {
        assertNotNull(cs.ordinal);
        assertEquals("ordinal", cs.ordinal);
    }

    @Test
    public void testDelimiterMethods() {
        assertTrue(StrUtil.containsToken("a,b,c", "b", ","));
        assertFalse(StrUtil.containsToken("abc", "b", ","));
        assertFalse(StrUtil.containsToken("x,a,b,y", "a,b", ","));
        assertEquals(-1, StrUtil.indexOfToken("x,a,b,y", "a,b", ","));
        assertEquals(-1, StrUtil.lastIndexOfToken("x,a,b,y", "a,b", ","));
        assertEquals(2, StrUtil.indexOfToken("a,b,c", "b", ","));
        assertEquals(-1, StrUtil.indexOfToken("abc", "b", ","));
    }

    @Test
    public void testEmptyElementsToNull_Array() {
        String[] array = { "", "abc", "", "xyz" };
        Strings.emptyElementsToNull(array);
        assertArrayEquals(new String[] { null, "abc", null, "xyz" }, array);
    }

    @Test
    public void testEmptyElementsToNullArray() {
        String[] arr = { null, "a", "", " " };
        Strings.emptyElementsToNull(arr);
        assertArrayEquals(new String[] { null, "a", null, " " }, arr);
        Strings.emptyElementsToNull((String[]) null);
    }

    @Test
    public void testEmptyStringHandling() {
        assertEquals("", substring("", 0));
        assertNull(substringAfter("", 'a'));
        assertEquals("", reverse(""));
        assertEquals("", sort(""));
        assertEquals("", rotate("", 5));
        assertEquals("", shuffle(""));
        assertEquals("", join(new Object[] {}));
        assertEquals("", base64Encode(new byte[] {}));
        assertEquals("", base64EncodeString(""));
    }

    @Test
    public void testEncoders_DecodeOnlyCharsetThrows() {
        final Charset cs = decodeOnlyCharset();
        assumeTrue(cs != null, "this JDK has no decode-only charset");

        // Non-strict and strict paths must fail the same way: the JDK's own String.getBytes(Charset) throws UOE.
        assertThrows(UnsupportedOperationException.class, () -> "a".getBytes(cs));
        assertThrows(UnsupportedOperationException.class, () -> Strings.getBytes("a", cs));
        assertThrows(UnsupportedOperationException.class, () -> Strings.getBytesStrict("a", cs));
        assertThrows(UnsupportedOperationException.class, () -> Strings.base64EncodeString("a", cs));
        assertThrows(UnsupportedOperationException.class, () -> Strings.base64EncodeStringStrict("a", cs));
        assertThrows(UnsupportedOperationException.class, () -> Strings.base64UrlEncodeString("a", cs));
        assertThrows(UnsupportedOperationException.class, () -> Strings.base64UrlEncodeStringStrict("a", cs));
        assertThrows(UnsupportedOperationException.class, () -> Strings.base64MimeEncodeString("a", cs));
        assertThrows(UnsupportedOperationException.class, () -> Strings.encodeUrlQuery(Collections.singletonMap("k", "é"), cs));

        // getBytes* consult the charset for an empty (non-null) string too, exactly like String.getBytes.
        assertThrows(UnsupportedOperationException.class, () -> "".getBytes(cs));
        assertThrows(UnsupportedOperationException.class, () -> Strings.getBytes("", cs));
        assertThrows(UnsupportedOperationException.class, () -> Strings.getBytesStrict("", cs));
    }

    @Test
    public void testEncoders_PrimaryFirstShortCircuitsDecodeOnlyCharset() {
        final Charset cs = decodeOnlyCharset();
        assumeTrue(cs != null, "this JDK has no decode-only charset");

        assertNull(Strings.getBytes(null, cs));
        assertNull(Strings.getBytesStrict(null, cs));

        for (final String s : new String[] { null, "" }) {
            assertEquals("", Strings.base64EncodeString(s, cs));
            assertEquals("", Strings.base64EncodeStringStrict(s, cs));
            assertEquals("", Strings.base64UrlEncodeString(s, cs));
            assertEquals("", Strings.base64UrlEncodeStringStrict(s, cs));
            assertEquals("", Strings.base64MimeEncodeString(s, cs));
        }
    }

    @Test
    public void testEncoders_UnmappableCharacters() {
        // The strict contract for a charset that CAN encode is unchanged: unmappable -> IAE, lenient -> replaced.
        assertThrows(IllegalArgumentException.class, () -> Strings.getBytesStrict("é", StandardCharsets.US_ASCII));
        assertArrayEquals(new byte[] { '?' }, Strings.getBytes("é", StandardCharsets.US_ASCII));
        assertEquals("Pw==", Strings.base64EncodeString("é", StandardCharsets.US_ASCII));
        assertThrows(IllegalArgumentException.class, () -> Strings.base64EncodeStringStrict("é", StandardCharsets.US_ASCII));
    }

    @Test
    public void testEquals() {
        assertTrue(Strings.equals("", ""));
        assertTrue(Strings.equals("test", "test"));
        assertTrue(Strings.equals("Hello World", "Hello World"));
        assertTrue(Strings.equals("abc", "abc"));
        assertTrue(Strings.equals(null, null));

        assertFalse(Strings.equals("test", "TEST"));
        assertFalse(Strings.equals("hello", "world"));
        assertFalse(Strings.equals("abc", "def"));
        assertFalse(Strings.equals("abc", "ABC"));
        assertFalse(Strings.equals("abc", "xyz"));
        assertFalse(Strings.equals("Hello", "hello"));
        assertFalse(Strings.equals("TEST", "test"));
        assertFalse(Strings.equals(null, "test"));
        assertFalse(Strings.equals("test", null));
        assertFalse(Strings.equals("abc", null));
        assertFalse(Strings.equals(null, "abc"));
    }

    @Test
    public void testEqualsAny() {
        assertTrue(Strings.equalsAny("abc", "abc", "xyz"));
        assertTrue(Strings.equalsAny("test", "hello", "test", "world"));
        assertTrue(Strings.equalsAny("abc", "abc"));
        assertTrue(Strings.equalsAny(null, "hello", null, "world"));
        assertTrue(Strings.equalsAny("test", "TEST", "test"));
        assertTrue(Strings.equalsAny("abc", "xyz", "abc", "def"));

        assertFalse(Strings.equalsAny("abc", "xyz", "123"));
        assertFalse(Strings.equalsAny(null, "abc", "xyz"));
        assertFalse(Strings.equalsAny("test"));
        assertFalse(Strings.equalsAny("test", (String[]) null));
        assertFalse(Strings.equalsAny("test", "hello", "world", "abc"));
        assertFalse(Strings.equalsAny("xyz", "a", "b", "c"));
        assertFalse(Strings.equalsAny("test", "TEST", "Hello"));
        assertFalse(Strings.equalsAny("abc", "xyz", "def"));
        assertFalse(Strings.equalsAny(null, "abc"));
        assertFalse(Strings.equalsAny("abc"));
    }

    // IDEOGRAPHIC SPACE (Java whitespace)

    /**
     * The three non-breaking Unicode space separators are exactly the code points where
     * {@code isSpaceChar} and {@code isWhitespace} disagree, so they are exactly the ones
     * {@code normalizeSpace} collapses and {@code strip} keeps.
     */
    @Test
    public void testExactlyThreeNonBreakingSpaceSeparatorsExist() {
        final StringBuilder divergent = new StringBuilder();
        for (int cp = 0; cp <= Character.MAX_CODE_POINT; cp++) {
            if (Character.isSpaceChar(cp) && !Character.isWhitespace(cp)) {
                divergent.append(String.format("U+%04X ", cp));
            }
        }
        assertEquals("U+00A0 U+2007 U+202F ", divergent.toString());
    }

    // firstNonEmpty

    @Test
    public void testFirstNonEmpty() {
        assertEquals("test", Strings.firstNonEmpty("", "test", "another"));
        assertEquals("first", Strings.firstNonEmpty("first", "second"));
        assertNull(Strings.firstNonEmpty("", "", null));
        assertNull(Strings.firstNonEmpty());
    }

    @Test
    public void testFirstNonEmpty_charSequence() {
        final StringBuilder empty = new StringBuilder();
        final StringBuilder hello = new StringBuilder("hello");
        final StringBuilder world = new StringBuilder("world");

        assertSame(hello, Strings.firstNonEmpty(hello, world));
        assertSame(world, Strings.firstNonEmpty(empty, world));
        assertSame(world, Strings.firstNonEmpty(null, world));
        assertNull(Strings.firstNonEmpty(empty, empty));
        assertNull(Strings.firstNonEmpty((StringBuilder) null, (StringBuilder) null));

        assertSame(hello, Strings.firstNonEmpty(hello, world, empty));
        assertSame(world, Strings.firstNonEmpty(empty, world, hello));
        assertSame(hello, Strings.firstNonEmpty(empty, null, hello));
        assertNull(Strings.firstNonEmpty(empty, null, empty));

        assertSame(world, Strings.firstNonEmpty(new StringBuilder[] { empty, null, world, hello }));
        assertNull(Strings.firstNonEmpty(new StringBuilder[] { empty, null }));
        assertNull(Strings.firstNonEmpty((StringBuilder[]) null));

        assertSame(world, Strings.firstNonEmpty(Arrays.asList(empty, null, world, hello)));
        assertNull(Strings.firstNonEmpty(Arrays.asList(empty, null)));
        assertNull(Strings.firstNonEmpty((Iterable<StringBuilder>) null));
        assertNull(Strings.firstNonEmpty(new ArrayList<StringBuilder>()));
    }

    @Test
    public void testFirstNonEmpty_Iterable() {
        assertNull(Strings.firstNonEmpty((Iterable<String>) null));
        assertNull(Strings.firstNonEmpty(new ArrayList<>()));
        assertEquals("hello", Strings.firstNonEmpty(Arrays.asList("", null, "hello")));
        assertNull(Strings.firstNonEmpty(Arrays.asList("", null, "")));
    }

    @Test
    public void testFirstNonEmpty_ThreeArgs() {
        assertEquals("hello", Strings.firstNonEmpty("hello", "world", "!"));
        assertEquals("world", Strings.firstNonEmpty("", "world", "!"));
        assertEquals("!", Strings.firstNonEmpty("", "", "!"));
        assertEquals("!", Strings.firstNonEmpty(null, null, "!"));
        assertNull(Strings.firstNonEmpty("", "", ""));
        assertNull(Strings.firstNonEmpty(null, null, null));
    }

    @Test
    public void testFirstNonEmpty_TwoArgs() {
        assertEquals("hello", Strings.firstNonEmpty("hello", "world"));
        assertEquals("world", Strings.firstNonEmpty("", "world"));
        assertEquals("world", Strings.firstNonEmpty(null, "world"));
        assertNull(Strings.firstNonEmpty("", ""));
        assertNull(Strings.firstNonEmpty(null, null));
    }

    @Test
    public void testFirstNonEmpty_VarArgs() {
        assertNull(Strings.firstNonEmpty());
        assertNull(Strings.firstNonEmpty((String[]) null));
        assertNull(Strings.firstNonEmpty(null, null, null));
        assertEquals(" ", Strings.firstNonEmpty(null, "", " "));
        assertEquals("abc", Strings.firstNonEmpty("abc"));
        assertEquals("xyz", Strings.firstNonEmpty(null, "xyz"));
        assertEquals("xyz", Strings.firstNonEmpty("", "xyz"));
        assertEquals("xyz", Strings.firstNonEmpty(null, "xyz", "abc"));
    }

    @Test
    public void testFirstNonEmpty_VarargsAllEmpty() {
        assertNull(Strings.firstNonEmpty(null, null, null, null));
        assertNull(Strings.firstNonEmpty("", null, "", null));
        assertEquals("x", Strings.firstNonEmpty(null, "", "x", "y"));
    }

    @Test
    public void testFirstNonEmptyBlank_agreeWithN() {
        final List<List<CharSequence>> inputs = new ArrayList<>();
        inputs.add(new ArrayList<>());
        inputs.add(Arrays.asList((CharSequence) null));
        inputs.add(Arrays.asList("", new StringBuilder()));
        inputs.add(Arrays.asList("", new StringBuilder("  "), "x"));
        inputs.add(Arrays.asList(new StringBuffer("  "), (CharSequence) null, new StringBuilder("y")));

        for (final List<CharSequence> input : inputs) {
            final CharSequence[] array = input.toArray(new CharSequence[0]);

            assertEquals(CommonUtil.firstNonEmpty(input).orElseNull(), Strings.firstNonEmpty(input), input.toString());
            assertEquals(CommonUtil.firstNonBlank(input).orElseNull(), Strings.firstNonBlank(input), input.toString());
            assertEquals(CommonUtil.firstNonEmpty(array).orElseNull(), Strings.firstNonEmpty(array), input.toString());
            assertEquals(CommonUtil.firstNonBlank(array).orElseNull(), Strings.firstNonBlank(array), input.toString());
        }
    }

    @Test
    public void testFirstNonEmptyBlank_heterogeneousCharSequences() {
        final CharSequence buffer = new StringBuffer("  ");
        final CharSequence builder = new StringBuilder("built");
        final List<CharSequence> mixed = Arrays.asList("", null, buffer, builder, "tail");

        assertSame(buffer, Strings.firstNonEmpty(mixed));
        assertSame(builder, Strings.firstNonBlank(mixed));

        assertSame(buffer, Strings.firstNonEmpty(mixed.toArray(new CharSequence[0])));
        assertSame(builder, Strings.firstNonBlank(mixed.toArray(new CharSequence[0])));

        // Mixing the argument types in a fixed-arity call is fine; the result is their common supertype.
        final CharSequence firstOfTwo = Strings.firstNonEmpty(new StringBuilder(), "second");
        assertEquals("second", firstOfTwo);

        // Iterable<? extends T> - a List of a subtype binds without an explicit witness.
        final List<StringBuilder> builders = Arrays.asList(new StringBuilder(), new StringBuilder("x"));
        final StringBuilder found = Strings.firstNonEmpty(builders);
        assertEquals("x", found.toString());
    }

    @Test
    public void testFirstNonEmptyBlank_stringInferenceUnchanged() {
        // Each of these compiles only while T infers to String rather than to CharSequence.
        final String twoArgs = Strings.firstNonEmpty("", "b");
        final String threeArgs = Strings.firstNonEmpty("", "", "c");
        final String varArgs = Strings.firstNonEmpty("", "", "", "d");
        final String iterable = Strings.firstNonEmpty(Arrays.asList("", "e"));
        assertEquals("b", twoArgs);
        assertEquals("c", threeArgs);
        assertEquals("d", varArgs);
        assertEquals("e", iterable);

        final String blankTwo = Strings.firstNonBlank(" ", "b");
        final String blankThree = Strings.firstNonBlank(" ", " ", "c");
        final String blankVar = Strings.firstNonBlank(" ", " ", " ", "d");
        final String blankIterable = Strings.firstNonBlank(Arrays.asList(" ", "e"));
        assertEquals("b", blankTwo);
        assertEquals("c", blankThree);
        assertEquals("d", blankVar);
        assertEquals("e", blankIterable);

        // String literals still reach the fixed-arity overloads; the varargs form still accepts zero arguments.
        assertNull(Strings.firstNonEmpty());
        assertNull(Strings.firstNonBlank());
        assertSame("only", Strings.firstNonEmpty("only"));
    }

    @Test
    public void testFirstNonEmptyIterable() {
        assertEquals("a", Strings.firstNonEmpty(list(null, "", "a", "b")));
        assertNull(Strings.firstNonEmpty(list(null, "")));
        assertNull(Strings.firstNonEmpty(new ArrayList<>()));
        assertNull(Strings.firstNonEmpty((Iterable<String>) null));
    }

    @Test
    public void testFirstNonEmptyVarArgs() {
        assertEquals("a", Strings.firstNonEmpty(null, "", "a", "b"));
        assertNull(Strings.firstNonEmpty(null, ""));
        assertNull(Strings.firstNonEmpty());
    }

    @Test
    public void testGetBytes_WithCharset() {
        final String source = "café世界";

        assertArrayEquals(source.getBytes(StandardCharsets.UTF_8), Strings.getBytes(source, StandardCharsets.UTF_8));
        assertNull(Strings.getBytes(null, StandardCharsets.UTF_8));
        assertNull(Strings.getBytes(null, null));
        assertThrows(NullPointerException.class, () -> Strings.getBytes("x", null));
        // empty source is non-null, so charset is still required (primary-first only for null source)
        assertThrows(NullPointerException.class, () -> Strings.getBytes("", null));
    }

    @Test
    public void testGetBytesUtf8() {
        final String source = "café世界";

        assertArrayEquals(source.getBytes(StandardCharsets.UTF_8), Strings.getBytesUtf8(source));
        assertArrayEquals(new byte[0], Strings.getBytesUtf8(""));
        assertNull(Strings.getBytesUtf8(null));
    }

    // G072-01: malformed UTF-16 still fails with the same exception, message and cause type
    @Test
    public void testGetBytesUtf8Strict_loneSurrogates() {
        final String[] inputs = { "\ud800", "\udc00", "a\ud83d", "\ude00\ud83d", "abc\udfffdef", "\uD83D\uDE00\ud83d", "?\ud800", "\udc00?" };

        for (final String input : inputs) {
            final IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> Strings.getBytesUtf8Strict(input));
            assertEquals("Input contains malformed UTF-16 or a character not representable in UTF-8", e.getMessage());
            assertTrue(e.getCause() instanceof java.nio.charset.MalformedInputException, input);
            assertThrows(IllegalArgumentException.class, () -> Strings.base64EncodeStringStrict(input));
            assertThrows(IllegalArgumentException.class, () -> Strings.base64UrlEncodeStringStrict(input));
        }

        assertThrows(NullPointerException.class, () -> Strings.getBytesStrict("a", null));
    }

    // G072-01: UTF-8 strict encoding equals the reporting CharsetEncoder for well-formed input (incl. surrogate pairs)
    @Test
    public void testGetBytesUtf8Strict_matchesReportingEncoder() throws Exception {
        final String[] inputs = { "a", "?", "???", "\u0000", "abc 123 ~\u007F", "caf\u00E9", "\u00FF\u0100", "\u4E2D\u6587\u5B57", "\uD83D\uDE00",
                "x\uD83D\uDE00y\uD801\uDC00", "\uFFFD", "\uFFFF\uFFFE", "\u07FF\u0800", "The quick brown fox".repeat(500), "\u4E2D".repeat(3000) + "a",
                "a?\uD83D\uDE00", "?".repeat(50) + "\u00E9" };

        for (final String input : inputs) {
            final byte[] expected = g072ReportingUtf8Encode(input);
            assertArrayEquals(expected, Strings.getBytesUtf8Strict(input), input);
            assertArrayEquals(expected, Strings.getBytesStrict(input, StandardCharsets.UTF_8), input);
            assertArrayEquals(expected, Strings.getBytesStrict(input, Charsets.UTF_8), input);
            assertArrayEquals(expected, Strings.getBytesStrict(input, java.nio.charset.Charset.forName("UTF-8")), input);
            assertEquals(java.util.Base64.getEncoder().encodeToString(expected), Strings.base64EncodeStringStrict(input), input);
            assertEquals(java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(expected),
                    Strings.base64UrlEncodeStringStrict(input, StandardCharsets.UTF_8), input);
        }

        final byte[] empty = Strings.getBytesUtf8Strict("");
        assertEquals(0, empty.length);
        final byte[] first = Strings.getBytesUtf8Strict("abc");
        final byte[] second = Strings.getBytesUtf8Strict("abc");
        assertTrue(first != second);
        first[0] = 'z';
        assertArrayEquals("abc".getBytes(StandardCharsets.UTF_8), Strings.getBytesUtf8Strict("abc"));
        assertNull(Strings.getBytesUtf8Strict(null));
    }

    // lengthOfCommonPrefix

    @Test
    public void testLengthOfCommonPrefix() {
        assertEquals(3, Strings.lengthOfCommonPrefix("abcdef", "abcxyz"));
        assertEquals(0, Strings.lengthOfCommonPrefix("abc", "xyz"));
        assertEquals(0, Strings.lengthOfCommonPrefix(null, "abc"));
    }

    @Test
    public void testLengthOfCommonPrefix_DoesNotSplitSurrogatePair() {
        final String grinning = new String(Character.toChars(0x1F600));
        final String beaming = new String(Character.toChars(0x1F601));
        assertEquals(grinning.charAt(0), beaming.charAt(0));
        assertEquals(0, Strings.lengthOfCommonPrefix(grinning, beaming));
        assertEquals("", Strings.commonPrefix(grinning, beaming));
        assertEquals(1, Strings.lengthOfCommonPrefix("a" + grinning, "a" + beaming));
        assertEquals(3, Strings.lengthOfCommonPrefix("a" + grinning, "a" + grinning + "b"));
    }

    @Test
    public void testLengthOfCommonPrefix_EdgeCases() {
        assertEquals(0, Strings.lengthOfCommonPrefix(null, null));
        assertEquals(0, Strings.lengthOfCommonPrefix(null, "abc"));
        assertEquals(0, Strings.lengthOfCommonPrefix("abc", null));
        assertEquals(3, Strings.lengthOfCommonPrefix("abc", "abcdef"));
        assertEquals(0, Strings.lengthOfCommonPrefix("abc", "xyz"));
        assertEquals(2, Strings.lengthOfCommonPrefix("abc", "abx"));
    }

    // lengthOfCommonSuffix

    @Test
    public void testLengthOfCommonSuffix() {
        assertEquals(3, Strings.lengthOfCommonSuffix("abcxyz", "defxyz"));
        assertEquals(0, Strings.lengthOfCommonSuffix("abc", "xyz"));
        assertEquals(0, Strings.lengthOfCommonSuffix(null, "abc"));
    }

    @Test
    public void testLengthOfCommonSuffix_DoesNotSplitSurrogatePair() {
        final String grinning = new String(Character.toChars(0x1F600));
        final String other = new String(Character.toChars(0x1FA00));
        assertEquals(grinning.charAt(1), other.charAt(1));
        assertEquals(0, Strings.lengthOfCommonSuffix(grinning, other));
        assertEquals("", Strings.commonSuffix(grinning, other));
        assertEquals(1, Strings.lengthOfCommonSuffix(grinning + "z", other + "z"));
        assertEquals(3, Strings.lengthOfCommonSuffix(grinning + "z", "b" + grinning + "z"));
    }

    @Test
    public void testLengthOfCommonSuffix_EdgeCases() {
        assertEquals(0, Strings.lengthOfCommonSuffix(null, null));
        assertEquals(0, Strings.lengthOfCommonSuffix(null, "abc"));
        assertEquals(0, Strings.lengthOfCommonSuffix("abc", null));
        assertEquals(3, Strings.lengthOfCommonSuffix("abc", "xyzabc"));
        assertEquals(0, Strings.lengthOfCommonSuffix("abc", "xyz"));
        assertEquals(2, Strings.lengthOfCommonSuffix("abc", "xbc"));
    }

    @Test
    public void testLengthOfCommonSuffix_FullCoverage() {
        assertEquals(4, Strings.lengthOfCommonSuffix("testing", "eating"));
        assertEquals(0, Strings.lengthOfCommonSuffix("abc", "xyz"));
        assertEquals(0, Strings.lengthOfCommonSuffix("", "hello"));
        assertEquals(0, Strings.lengthOfCommonSuffix(null, "hello"));
        assertEquals(2, Strings.lengthOfCommonSuffix("hello", "lo"));
    }

    @Test
    public void testMoveRange() {
        assertEquals("cdeabfg", Strings.moveRange("abcdefg", 2, 5, 0));
        assertEquals("abfgcde", Strings.moveRange("abcdefg", 2, 5, 4));
        assertEquals("abcdefg", Strings.moveRange("abcdefg", 2, 5, 2));
        assertEquals("abcdefg", Strings.moveRange("abcdefg", 3, 3, 0));
        assertNull(Strings.moveRange(null, 0, 0, 0));
        assertEquals("", Strings.moveRange("", 0, 0, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> Strings.moveRange(null, 0, 0, 2));
        assertThrows(IndexOutOfBoundsException.class, () -> Strings.moveRange(null, 0, 1, 2));
    }

    @Test
    public void testNullElementsToEmpty_Array() {
        String[] array = { null, "abc", null, "xyz" };
        Strings.nullElementsToEmpty(array);
        assertArrayEquals(new String[] { "", "abc", "", "xyz" }, array);

        String[] emptyArray = {};
        Strings.nullElementsToEmpty(emptyArray);
        assertArrayEquals(new String[] {}, emptyArray);
    }

    @Test
    public void testNullElementsToEmptyArray() {
        String[] arr = { null, "a", null, "" };
        Strings.nullElementsToEmpty(arr);
        assertArrayEquals(new String[] { "", "a", "", "" }, arr);
        Strings.nullElementsToEmpty((String[]) null);
    }

    @Test
    public void testNullHandling() {
        assertNull(substring(null, 0));
        assertNull(substringAfter(null, 'a'));
        assertNull(substringBefore(null, 'a'));
        assertNull(reverse(null));
        assertNull(sort(null));
        assertNull(rotate(null, 5));
        assertNull(shuffle(null));
        assertEquals("", join((Object[]) null));
        assertEquals("", base64Encode(null));
        assertEquals("", base64EncodeString(null));
    }

    @Test
    public void testPrependIfMissing() {
        assertEquals("http://abc", Strings.prependIfMissing("abc", "http://"));
        assertEquals("http://abc", Strings.prependIfMissing("http://abc", "http://"));
        assertNull(Strings.prependIfMissing(null, "http://"));
    }

    @Test
    public void testQuoteEscaped() {
        assertEquals("\\\"hello\\\"", Strings.escapeQuotes("\"hello\""));
        assertEquals("abc", Strings.escapeQuotes("abc"));
        assertNull(Strings.escapeQuotes(null));
    }

    @Test
    public void testQuoteEscaped_FullCoverage() {
        // null/empty
        assertNull(Strings.escapeQuotes(null));
        assertEquals("", Strings.escapeQuotes(""));

        // no quotes
        assertEquals("Hello World", Strings.escapeQuotes("Hello World"));

        // single quote
        assertEquals("It\\'s a test", Strings.escapeQuotes("It's a test"));

        // double quote
        assertEquals("She said \\\"Hi\\\"", Strings.escapeQuotes("She said \"Hi\""));

        // already escaped (backslash before quote)
        assertEquals("Already \\'escaped\\'", Strings.escapeQuotes("Already \\'escaped\\'"));

        for (char quote : new char[] { '\'', '"' }) {
            for (int slashCount = 0; slashCount <= 4; slashCount++) {
                String input = "\\".repeat(slashCount) + quote;
                String expected = "\\".repeat(slashCount % 2 == 0 ? slashCount + 1 : slashCount) + quote;
                assertEquals(expected, Strings.escapeQuotes(input));
                assertEquals(expected, Strings.escapeQuotes(input, quote));
            }
        }

        // backslash at end of string (no next char to skip)
        assertEquals("test\\\\", Strings.escapeQuotes("test\\\\"));
    }

    @Test
    public void testQuoteEscaped_WithCustomChar() {
        String result = Strings.escapeQuotes("hello 'world'", '\'');
        assertNotNull(result);
    }

    @Test
    public void testQuoteEscaped_WithQuoteChar() {
        assertEquals("\\'hello\\'", Strings.escapeQuotes("'hello'", '\''));
        assertEquals("abc", Strings.escapeQuotes("abc", '\''));
        assertNull(Strings.escapeQuotes(null, '\''));
    }

    @Test
    public void testQuoteEscaped_WithQuoteChar_FullCoverage() {
        // null/empty
        assertNull(Strings.escapeQuotes(null, '"'));
        assertEquals("", Strings.escapeQuotes("", '"'));

        // escape double quote
        assertEquals("She said \\\"Hi\\\"", Strings.escapeQuotes("She said \"Hi\"", '"'));

        // escape single quote
        assertEquals("It\\'s ok", Strings.escapeQuotes("It's ok", '\''));

        // already escaped - backslash then quote
        assertEquals("Already \\\"escaped\\\"", Strings.escapeQuotes("Already \\\"escaped\\\"", '"'));

        // no matching quote
        assertEquals("No quotes here", Strings.escapeQuotes("No quotes here", '"'));

        // Backslash is a supported target: odd runs are completed and even runs are already escaped.
        assertEquals("a\\\\b\\\\", Strings.escapeQuotes("a\\b\\", '\\'));
        assertEquals("a\\\\b", Strings.escapeQuotes("a\\\\b", '\\'));
    }

    @Test
    public void testQuoteEscapedWithChar() {
        assertEquals("ab\\\"c", Strings.escapeQuotes("ab\"c", '"'));
        assertEquals("ab'c", Strings.escapeQuotes("ab'c", '"')); // ' not escaped
        assertNull(Strings.escapeQuotes(null, '"'));
    }

    @Test
    public void test_RegExUtil() {
        {
            String ret = "abc".replace("a", "");
            assertEquals("bc", ret);

            ret = RegExUtil.replaceFirst("any", ".", (String) null);
            assertEquals("ny", ret);

            ret = RegExUtil.replaceAll("abc", ".", (String) null);
            assertEquals("", ret);
        }

    }

    @Test
    public void testStrictCharsetConversions() {
        assertArrayEquals("café".getBytes(StandardCharsets.UTF_8), Strings.getBytesStrict("café", StandardCharsets.UTF_8));
        assertArrayEquals("café".getBytes(StandardCharsets.UTF_8), Strings.getBytesUtf8Strict("café"));
        assertNull(Strings.getBytesStrict(null, null));
        assertThrows(NullPointerException.class, () -> Strings.getBytesStrict("", null));

        // The JDK-compatible methods replace malformed/unmappable input; the strict counterparts report it.
        assertArrayEquals(new byte[] { '?' }, Strings.getBytes("é", StandardCharsets.US_ASCII));
        assertThrows(IllegalArgumentException.class, () -> Strings.getBytesStrict("é", StandardCharsets.US_ASCII));
        assertThrows(IllegalArgumentException.class, () -> Strings.getBytesUtf8Strict("\uD800"));

        assertEquals("Pw==", Strings.base64EncodeString("é", StandardCharsets.US_ASCII));
        assertThrows(IllegalArgumentException.class, () -> Strings.base64EncodeStringStrict("é", StandardCharsets.US_ASCII));
        assertThrows(IllegalArgumentException.class, () -> Strings.base64EncodeStringStrict("\uD800"));
        assertEquals("\uFFFD", Strings.base64DecodeToString("/w==", StandardCharsets.UTF_8));
        assertThrows(IllegalArgumentException.class, () -> Strings.base64DecodeToStringStrict("/w==", StandardCharsets.UTF_8));
        assertThrows(IllegalArgumentException.class, () -> Strings.base64DecodeToStringStrict("/w=="));

        assertEquals("Pw", Strings.base64UrlEncodeString("é", StandardCharsets.US_ASCII));
        assertThrows(IllegalArgumentException.class, () -> Strings.base64UrlEncodeStringStrict("é", StandardCharsets.US_ASCII));
        assertThrows(IllegalArgumentException.class, () -> Strings.base64UrlEncodeStringStrict("\uD800"));
        assertEquals("\uFFFD", Strings.base64UrlDecodeToString("_w", StandardCharsets.UTF_8));
        assertThrows(IllegalArgumentException.class, () -> Strings.base64UrlDecodeToStringStrict("_w", StandardCharsets.UTF_8));
        assertThrows(IllegalArgumentException.class, () -> Strings.base64UrlDecodeToStringStrict("_w"));

        assertEquals("", Strings.base64EncodeStringStrict(null, null));
        assertEquals("", Strings.base64DecodeToStringStrict("", null));
        assertEquals("", Strings.base64UrlEncodeStringStrict(null, null));
        assertEquals("", Strings.base64UrlDecodeToStringStrict("", null));
        assertThrows(IllegalArgumentException.class, () -> Strings.base64DecodeToStringStrict("!!!!", null));
        assertThrows(IllegalArgumentException.class, () -> Strings.base64UrlDecodeToStringStrict("!!!!", null));

        // Positive paths cover all strict overloads and distinguish the basic and URL-safe alphabets.
        assertEquals("Pz8/", Strings.base64EncodeStringStrict("???"));
        assertEquals("???", Strings.base64DecodeToStringStrict("Pz8/"));
        assertEquals("/v8AVABlAHMAdAAxADIAMw==", Strings.base64EncodeStringStrict("Test123", StandardCharsets.UTF_16));
        assertEquals("Test123", Strings.base64DecodeToStringStrict("/v8AVABlAHMAdAAxADIAMw==", StandardCharsets.UTF_16));
        assertEquals("Pz8_", Strings.base64UrlEncodeStringStrict("???"));
        assertEquals("???", Strings.base64UrlDecodeToStringStrict("Pz8_"));
        assertEquals("_v8AVABlAHMAdAAxADIAMw", Strings.base64UrlEncodeStringStrict("Test123", StandardCharsets.UTF_16));
        assertEquals("Test123", Strings.base64UrlDecodeToStringStrict("_v8AVABlAHMAdAAxADIAMw", StandardCharsets.UTF_16));

        // Structurally valid, non-empty input reaches the documented charset validation.
        assertThrows(NullPointerException.class, () -> Strings.base64EncodeStringStrict("a", null));
        assertThrows(NullPointerException.class, () -> Strings.base64DecodeToStringStrict("YQ==", null));
        assertThrows(NullPointerException.class, () -> Strings.base64UrlEncodeStringStrict("a", null));
        assertThrows(NullPointerException.class, () -> Strings.base64UrlDecodeToStringStrict("YQ", null));
    }

    @Test
    public void testStrUtil_OperatorMirrorsClamp() {
        assertEquals(Optional.of("lo"), StrUtil.substring("hello", end -> end - 2, 99));
        assertEquals("lo", StrUtil.substringOrElse("hello", end -> end - 2, 99, "default"));
        assertEquals("lo", StrUtil.substringOrElseItself("hello", end -> end - 2, 99));
        assertEquals("default", StrUtil.substringOrElse("hello", end -> end + 1, 99, "default"));
        assertSame("hello", StrUtil.substringOrElseItself("hello", end -> end + 1, 99));
        assertEquals(Optional.empty(), StrUtil.substring("hello", end -> end + 1, 99));
    }

    @Test
    public void testStrUtilOrElse_CharDelimiterOverloads() {
        assertEquals("world", StrUtil.substringAfterOrElse("hello.world", '.', "default"));
        assertEquals("default", StrUtil.substringAfterOrElse("hello", '.', "default"));
        assertEquals("", StrUtil.substringAfterOrElse("hello.", '.', "default"));
        assertEquals("default", StrUtil.substringAfterOrElse(null, '.', "default"));

        assertEquals("java", StrUtil.substringAfterLastOrElse("hello.world.java", '.', "default"));
        assertEquals("default", StrUtil.substringAfterLastOrElse("hello", '.', "default"));
        assertEquals("", StrUtil.substringAfterLastOrElse("hello.world.", '.', "default"));
        assertEquals("default", StrUtil.substringAfterLastOrElse(null, '.', "default"));

        assertEquals("hello", StrUtil.substringBeforeOrElse("hello.world", '.', "default"));
        assertEquals("default", StrUtil.substringBeforeOrElse("hello", '.', "default"));
        assertEquals("", StrUtil.substringBeforeOrElse(".world", '.', "default"));
        assertEquals("default", StrUtil.substringBeforeOrElse(null, '.', "default"));

        assertEquals("hello.world", StrUtil.substringBeforeLastOrElse("hello.world.java", '.', "default"));
        assertEquals("default", StrUtil.substringBeforeLastOrElse("hello", '.', "default"));
        assertEquals("", StrUtil.substringBeforeLastOrElse(".world", '.', "default"));
        assertEquals("default", StrUtil.substringBeforeLastOrElse(null, '.', "default"));

        // the char overload must agree with the String overload for a single-character delimiter
        assertEquals(StrUtil.substringAfterOrElse("a.b.c", ".", "x"), StrUtil.substringAfterOrElse("a.b.c", '.', "x"));
        assertEquals(StrUtil.substringBeforeLastOrElse("a.b.c", ".", "x"), StrUtil.substringBeforeLastOrElse("a.b.c", '.', "x"));
    }

    @Test
    public void suffixArrayBound_subtractsOffsetToAvoidIntOverflow() {
        final int index = 1 << 30;
        final int offset = 1 << 30;
        final int len = (1 << 30) + 1;
        assertTrue(index + offset < len);
        assertFalse(index < len - offset);
    }

    @Test
    public void test_surrogate() {
        assertTrue(Character.isLowSurrogate(Character.MIN_LOW_SURROGATE));
        assertTrue(Character.isLowSurrogate(Character.MAX_LOW_SURROGATE));
        assertTrue(Character.isHighSurrogate(Character.MIN_HIGH_SURROGATE));
        assertTrue(Character.isHighSurrogate(Character.MAX_HIGH_SURROGATE));
    }

    @Test
    public void testC573_tokenContainingTheDelimiterNeverMatches() {
        assertEquals(-1, StrUtil.indexOfToken("x,a,b,y", "a,b", ","));
        assertEquals(-1, StrUtil.indexOfToken("a,b", "a,b", ","));
        assertEquals(-1, StrUtil.lastIndexOfToken("x,a,b,y", "a,b", ","));
        assertEquals(-1, StrUtil.indexOfTokenIgnoreCase("x,A,B,y", "a,b", ","));
        assertEquals(-1, StrUtil.lastIndexOfTokenIgnoreCase("A,B", "a,b", ","));
        assertEquals(2, StrUtil.indexOfToken("x,a,b,y", "a", ","));
    }

    // truncate

    // C-021: documented surrogate / overlap rules that had no test
    @Test
    public void testC021_documentedSurrogateAndOverlapRules() {
        assertEquals("", Strings.truncate(EMOJI + "x", 1));
        assertEquals("x", Strings.truncate(EMOJI + "x", 1, 2));
        assertEquals("", Strings.truncate(EMOJI + "x", 0, 1));
        assertEquals(EMOJI, Strings.truncate(EMOJI + EMOJI, 1, 2));
        assertEquals("a", Strings.chop("a" + EMOJI));
        assertEquals("", Strings.chop(EMOJI));

        assertEquals("aaaaa", Strings.wrapIfMissing("a", "aa", "aa"));
        assertEquals("aaaa", Strings.wrapIfMissing("aa", "aa", "aa"));
        assertEquals("aaaaa", Strings.wrapIfMissing("aaa", "aa", "aa"));
        assertEquals("aaaa", Strings.wrapIfMissing("aaaa", "aa", "aa"));
        assertEquals("a", Strings.unwrap("aaaaa", "aa", "aa"));
        assertEquals("aa", Strings.unwrap("aa", "aa", "aa"));
        assertEquals("aaa", Strings.unwrap("aaa", "aa", "aa"));
        assertEquals("", Strings.unwrap("aaaa", "aa", "aa"));

        assertEquals(Strings.indexOf("abcabc", 'b', 0), Strings.indexOf("abcabc", 'b', -5));
        assertEquals(1, Strings.indexOf("abcabc", 'b', Integer.MIN_VALUE));
        assertEquals(-1, Strings.indexOf("abcabc", 'b', 6));
    }

    @Test
    public void testTruncate() {
        assertEquals("abc", Strings.truncate("abcdef", 3));
        assertEquals("abc", Strings.truncate("abc", 5));
        assertNull(Strings.truncate(null, 3));
    }

    @Test
    public void testTruncate_PreservesSurrogatePairs() {
        final String emoji = "\uD83D\uDE00";

        assertEquals("", Strings.truncate(emoji + "a", 1));
        assertEquals(emoji, Strings.truncate(emoji + "a", 2));
        assertEquals("ab", Strings.truncate(emoji + "abc", 1, 2));
    }

    @Test
    public void testTruncate_WithOffset() {
        assertEquals("cde", Strings.truncate("abcdef", 2, 3));
        assertEquals("abc", Strings.truncate("abc", 0, 5));
    }

    @Test
    public void testC516_truncateOffsetAndStripCharsContracts() {
        assertTrue(assertThrows(IllegalArgumentException.class, () -> Strings.truncate("abc", -1, 2)).getMessage().contains("offset"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> Strings.truncateEach(new String[] { "abc" }, -1, 2)).getMessage().contains("offset"));
        assertEquals("abc", Strings.stripStart("abc", ""));
        assertEquals("abc", Strings.stripEnd("abc", ""));
        assertEquals(" abc ", Strings.stripStart(" abc ", ""));
        assertEquals("abc ", Strings.stripStart(" abc ", null));
        assertEquals(" abc", Strings.stripEnd(" abc ", null));
    }

    @Test
    public void testTruncateWithOffset() {
        assertEquals("cde", Strings.truncate("abcdefg", 2, 3));
        assertEquals("", Strings.truncate("abc", 3, 2));
        assertThrows(IllegalArgumentException.class, () -> Strings.truncate("abc", -1, 2));
        assertThrows(IllegalArgumentException.class, () -> Strings.truncate("abc", 0, -1));
    }

    @Test
    public void testTruncateEach() {
        String[] array = { "abcdef", "xyz" };
        Strings.truncateEach(array, 3);
        assertArrayEquals(new String[] { "abc", "xyz" }, array);
    }

    @Test
    public void testTruncateEach_WithOffset() {
        String[] array = { "abcdef", "xyz" };
        Strings.truncateEach(array, 1, 3);
        assertArrayEquals(new String[] { "bcd", "yz" }, array);
    }

    // unwrap

    @Test
    public void test_unwrap() {
        // prefix and suffix overlap, so the string is not unwrapped
        assertEquals("ababa", Strings.unwrap("ababa", "aba"));
    }

    @Test
    public void testUnwrap() {
        assertEquals("abc", Strings.unwrap("'abc'", "'"));
        assertEquals("abc", Strings.unwrap("abc", "'"));
        assertNull(Strings.unwrap(null, "'"));
    }

    @Test
    public void testUnwrap_DifferentPrefixSuffix() {
        assertEquals("abc", Strings.unwrap("<abc>", "<", ">"));
        assertEquals("abc", Strings.unwrap("abc", "<", ">"));
        assertNull(Strings.unwrap(null, "<", ">"));
    }

    @Test
    public void testUnwrap_EdgeCases() {
        assertEquals("abc", Strings.unwrap("\"abc\"", "\""));
        assertEquals("abc", Strings.unwrap("[abc]", "[", "]"));
        assertEquals("abc", Strings.unwrap("abc", "\""));
        assertNull(Strings.unwrap(null, "\""));
    }

    @Test
    public void testValidSurrogatePairAt() {
        // Emoji uses surrogate pair in Java
        String emoji = "\uD83D\uDE00"; // 😀
        assertTrue(Strings.validSurrogatePairAt(emoji, 0));
        assertFalse(Strings.validSurrogatePairAt(emoji, 1));
        assertFalse(Strings.validSurrogatePairAt("hello", 0));
        assertFalse(Strings.validSurrogatePairAt("hello", -1));
    }

    @Test
    public void testValidSurrogatePairAtNullStringReturnsFalse() {
        assertFalse(Strings.validSurrogatePairAt(null, 0));
    }

    // wrap

    @Test
    public void testWrap() {
        assertEquals("'abc'", Strings.wrap("abc", "'"));
        assertEquals("''abc''", Strings.wrap("'abc'", "'"));
        assertNull(Strings.wrap(null, "'"));
    }

    @Test
    public void testWrap_DifferentPrefixSuffix() {
        assertEquals("<abc>", Strings.wrap("abc", "<", ">"));
        assertEquals("<<abc>>", Strings.wrap("<abc>", "<", ">"));
        assertNull(Strings.wrap(null, "<", ">"));
    }

    @Test
    public void testWrap_EdgeCases() {
        assertEquals("\"abc\"", Strings.wrap("abc", "\""));
        assertEquals("[abc]", Strings.wrap("abc", "[", "]"));
        assertNull(Strings.wrap(null, "\""));
        assertNull(Strings.wrap(null, "[", "]"));
    }

    // wrapIfMissing

    /**
     * Contract pin for the {@code @return} text of {@code appendIfMissing}, {@code appendIfMissingIgnoreCase},
     * {@code prependIfMissing}, {@code prependIfMissingIgnoreCase} and {@code wrapIfMissing(String,String,String)}:
     * a {@code null} input yields {@code null}, an affix already present yields the original string, and an empty
     * input yields the affix.
     */
    @Test
    public void testAppendPrependWrapIfMissing_NullInputAndAffixAlreadyPresent() {
        assertNull(Strings.appendIfMissing(null, ".txt"));
        assertEquals("file.txt", Strings.appendIfMissing("file", ".txt"));
        assertEquals("file.txt", Strings.appendIfMissing("file.txt", ".txt"));
        assertEquals(".txt", Strings.appendIfMissing("", ".txt"));

        assertNull(Strings.appendIfMissingIgnoreCase(null, ".TXT"));
        assertEquals("file.TXT", Strings.appendIfMissingIgnoreCase("file.TXT", ".txt"));
        assertEquals(".TXT", Strings.appendIfMissingIgnoreCase("", ".TXT"));

        assertNull(Strings.prependIfMissing(null, "http://"));
        assertEquals("http://ex.com", Strings.prependIfMissing("ex.com", "http://"));
        assertEquals("http://", Strings.prependIfMissing("", "http://"));

        assertNull(Strings.prependIfMissingIgnoreCase(null, "HTTP://"));
        assertEquals("HTTP://ex", Strings.prependIfMissingIgnoreCase("HTTP://ex", "http://"));
        assertEquals("HTTP://", Strings.prependIfMissingIgnoreCase("", "HTTP://"));

        assertNull(Strings.wrapIfMissing(null, "[", "]"));
        assertEquals("[ab]", Strings.wrapIfMissing("ab", "[", "]"));
        assertEquals("[ab]", Strings.wrapIfMissing("[ab]", "[", "]"));
        assertEquals("[]", Strings.wrapIfMissing("", "[", "]"));
    }

    @Test
    public void testC515_flaggedCommonsDivergences() {
        assertEquals("xx", Strings.wrap("", "x"));
        assertEquals("xx", Strings.wrapIfMissing("", "x"));
        assertEquals("[]", Strings.wrapIfMissing("", "[", "]"));
        assertEquals("", StringUtils.wrap("", "x"));
        assertEquals("", StringUtils.wrapIfMissing("", "x"));

        assertEquals("aaaa", Strings.wrapIfMissing("aa", "aa"));
        assertEquals("\"\"", Strings.wrapIfMissing("\"", "\""));
        assertEquals("aaaa", Strings.wrapIfMissing("aa", "aa", "aa"));
        assertEquals("aa", StringUtils.wrapIfMissing("aa", "aa"));
        assertEquals("\"", StringUtils.wrapIfMissing("\"", "\""));

        assertEquals("a", Strings.chop("a" + EMOJI));
        // Commons Lang 3.21.0 no longer splits the surrogate pair (up to 3.20.0 it left the lone high surrogate)
        assertEquals("a", StringUtils.chop("a" + EMOJI));

        assertTrue(Strings.isMixedCase("\u01C5a"));
        assertFalse(StringUtils.isMixedCase("\u01C5a"));

        assertEquals("\u0132", Strings.stripAccents("\u0132"));
        assertEquals("IJ", StringUtils.stripAccents("\u0132"));
    }

    @Test
    public void testWrapIfMissing() {
        assertEquals("'abc'", Strings.wrapIfMissing("abc", "'"));
        assertEquals("'abc'", Strings.wrapIfMissing("'abc'", "'"));
        assertNull(Strings.wrapIfMissing(null, "'"));
    }

    @Test
    public void testWrapIfMissing_DifferentPrefixSuffix() {
        assertEquals("<abc>", Strings.wrapIfMissing("abc", "<", ">"));
        assertEquals("<abc>", Strings.wrapIfMissing("<abc>", "<", ">"));
        assertNull(Strings.wrapIfMissing(null, "<", ">"));
    }

    @Test
    public void testWrapIfMissing_EdgeCases() {
        assertEquals("\"abc\"", Strings.wrapIfMissing("abc", "\""));
        assertEquals("\"abc\"", Strings.wrapIfMissing("\"abc\"", "\""));
        assertEquals("[abc]", Strings.wrapIfMissing("abc", "[", "]"));
        assertEquals("[abc]", Strings.wrapIfMissing("[abc]", "[", "]"));
        assertNull(Strings.wrapIfMissing(null, "\""));
        assertNull(Strings.wrapIfMissing(null, "[", "]"));
    }

    @Test
    public void testWrapIfMissing_WithPrefixSuffix() {
        // only starts with prefix, missing suffix -> add suffix
        assertEquals("[hello]", Strings.wrapIfMissing("[hello", "[", "]"));

        // already has both prefix and suffix -> return as-is
        assertEquals("[hello]", Strings.wrapIfMissing("[hello]", "[", "]"));

        // only ends with suffix, missing prefix -> add prefix
        assertEquals("[hello]", Strings.wrapIfMissing("hello]", "[", "]"));

        // neither prefix nor suffix -> add both
        assertEquals("[hello]", Strings.wrapIfMissing("hello", "[", "]"));

        // null/empty str
        assertNull(Strings.wrapIfMissing(null, "[", "]"));
        assertEquals("[]", Strings.wrapIfMissing("", "[", "]"));
    }

    // ---- deep review 2026-11-02 G079 begin ----

    // G079-01: pin for the nested-mode int[] content-start stack (was Deque<Integer>): growth past the initial
    // 8 slots, bottom-of-stack resume position, unclosed outer begin, maxCount, bounded range, overlapping delimiters.
    @Test
    public void testSubstringIndicesBetween_nestedModesStackPin() {
        final Strings.DelimiterMatchMode all = Strings.DelimiterMatchMode.ALL_LEVELS;
        final Strings.DelimiterMatchMode outer = Strings.DelimiterMatchMode.OUTERMOST_ONLY;
        final String deep = "(".repeat(20) + "x" + ")".repeat(20);

        assertEquals(
                "[[20, 21), [19, 22), [18, 23), [17, 24), [16, 25), [15, 26), [14, 27), [13, 28), [12, 29), [11, 30), [10, 31), [9, 32), "
                        + "[8, 33), [7, 34), [6, 35), [5, 36), [4, 37), [3, 38), [2, 39), [1, 40)]",
                Strings.substringIndicesBetween(deep, "(", ")", all).toString());
        assertEquals("[[1, 40)]", Strings.substringIndicesBetween(deep, "(", ")", outer).toString());
        assertEquals("[[20, 21), [19, 22), [18, 23)]", Strings.substringIndicesBetween(deep, 0, deep.length(), "(", ")", all, 3).toString());
        assertEquals("[[1, 40)]", Strings.substringIndicesBetween(deep, 0, deep.length(), "(", ")", outer, 1).toString());
        assertEquals("[[7, 34)]", Strings.substringIndicesBetween(deep, 5, 35, "(", ")", outer, Integer.MAX_VALUE).toString());
        assertEquals(Arrays.asList("x", "(x)"), Strings.substringsBetween(deep, 0, deep.length(), "(", ")", all, 2));

        assertEquals("[[2, 3), [5, 6)]", Strings.substringIndicesBetween("((a)(b)", "(", ")", outer).toString());
        assertEquals("[[2, 3), [5, 6)]", Strings.substringIndicesBetween("((a)(b)", "(", ")", all).toString());
        assertEquals("[[2, 3)]", Strings.substringIndicesBetween("ababcbc", "ab", "bc", all).toString());
        assertEquals("[[2, 3)]", Strings.substringIndicesBetween("ababcbc", "ab", "bc", outer).toString());
        assertEquals("[[3, 4), [2, 6)]", Strings.substringIndicesBetween("x[[a]b]y", 1, 7, "[", "]", all, Integer.MAX_VALUE).toString());
        assertEquals("[[3, 4)]", Strings.substringIndicesBetween("x[[a]b]y", 2, 7, "[", "]", outer, Integer.MAX_VALUE).toString());
        assertEquals("[]", Strings.substringIndicesBetween("(", "(", ")", all).toString());
        assertEquals("[[1, 1)]", Strings.substringIndicesBetween("()", "(", ")", outer).toString());
        assertEquals(Arrays.asList("a", "c"), Strings.substringsBetween("'a'b'c'", "'", "'", all));

        final StringBuilder sb = new StringBuilder();

        for (int i = 0; i < 12; i++) {
            sb.append('(').append(i);
        }

        final String numbered = sb.append(")".repeat(12)).toString();
        final List<String> allLevels = Strings.substringsBetween(numbered, "(", ")", all);

        assertEquals(12, allLevels.size());
        assertEquals("11", allLevels.get(0));
        assertEquals("10(11)", allLevels.get(1));
        assertEquals(numbered.substring(1, numbered.length() - 1), allLevels.get(11));
        assertEquals(Arrays.asList(numbered.substring(1, numbered.length() - 1)), Strings.substringsBetween(numbered, "(", ")", outer));
    }

    // ---- deep review 2026-11-02 G079 end ----

    // ---- deep review 2026-11-02b G079 begin ----

    // G079-01: pin for the char-delimiter overloads of substringsBetween / substringIndicesBetween, which now pass
    // N.stringOf(char) (cached String for ASCII, String.valueOf otherwise) instead of String.valueOf(char): ASCII,
    // the 127/128 cache boundary, Latin-1, CJK and lone-surrogate delimiters, equal delimiters, all modes, ranges,
    // null/empty input and the unchanged exception types.
    @Test
    public void testCharDelimiterOverloads_stringOfPin_r116() {
        final Strings.DelimiterMatchMode seq = Strings.DelimiterMatchMode.SEQUENTIAL;
        final Strings.DelimiterMatchMode all = Strings.DelimiterMatchMode.ALL_LEVELS;
        final Strings.DelimiterMatchMode outer = Strings.DelimiterMatchMode.OUTERMOST_ONLY;

        // substringsBetween(String, char, char) and (String, char, char, DelimiterMatchMode)
        assertEquals(Arrays.asList("a", "b"), Strings.substringsBetween("3[a]2[b]", '[', ']'));
        assertEquals(Arrays.asList("a", "c"), Strings.substringsBetween("'a'b'c'", '\'', '\''));
        assertEquals(Arrays.asList("a", "b"), Strings.substringsBetween("\u007fa\u0080\u007fb\u0080", '\u007f', '\u0080'));
        assertEquals(Arrays.asList("a", "b"), Strings.substringsBetween("x\u00aba\u00bby\u00abb\u00bb", '\u00ab', '\u00bb'));
        assertEquals(Arrays.asList(""), Strings.substringsBetween("\ud83d\ude00", '\ud83d', '\ude00'));
        assertEquals(new ArrayList<String>(), Strings.substringsBetween(null, '[', ']'));
        assertEquals(new ArrayList<String>(), Strings.substringsBetween("", '[', ']'));
        assertEquals(Arrays.asList("a2[c", "a"), Strings.substringsBetween("3[a2[c]]2[a]", '[', ']', seq));
        assertEquals(Arrays.asList("c", "a2[c]", "a"), Strings.substringsBetween("3[a2[c]]2[a]", '[', ']', all));
        assertEquals(Arrays.asList("a2[c]", "a"), Strings.substringsBetween("3[a2[c]]2[a]", '[', ']', outer));
        assertEquals(Arrays.asList("c", "a\u3010c\u3011"), Strings.substringsBetween("\u3010a\u3010c\u3011\u3011", '\u3010', '\u3011', all));
        assertEquals(Arrays.asList("a\u3010c\u3011"), Strings.substringsBetween("\u3010a\u3010c\u3011\u3011", '\u3010', '\u3011', outer));
        assertThrows(IllegalArgumentException.class, () -> Strings.substringsBetween(null, '[', ']', null));
        assertThrows(IllegalArgumentException.class, () -> Strings.substringsBetween("[a]", '[', ']', null));

        // substringsBetween(String, int, int, char, char)
        assertEquals(Arrays.asList("d"), Strings.substringsBetween("a[b]c[d]e[f]", 2, 8, '[', ']'));
        assertEquals(Arrays.asList("1", "2"), Strings.substringsBetween("(1)(2)(3)", 0, 6, '(', ')'));
        assertEquals(Arrays.asList("b"), Strings.substringsBetween("\u0080a\u0081\u0080b\u0081", 3, 6, '\u0080', '\u0081'));
        assertEquals(new ArrayList<String>(), Strings.substringsBetween(null, 0, 0, '[', ']'));
        assertThrows(IndexOutOfBoundsException.class, () -> Strings.substringsBetween(null, 0, 1, '[', ']'));
        assertThrows(IndexOutOfBoundsException.class, () -> Strings.substringsBetween("[a]", 2, 1, '[', ']'));

        // substringIndicesBetween(String, char, char) and (String, char, char, DelimiterMatchMode)
        assertEquals("[[2, 3), [6, 7)]", Strings.substringIndicesBetween("3[a]2[b]", '[', ']').toString());
        assertEquals("[[1, 2), [4, 5)]", Strings.substringIndicesBetween("\u007fa\u0080\u007fb\u0080", '\u007f', '\u0080').toString());
        assertEquals("[]", Strings.substringIndicesBetween(null, '[', ']').toString());
        assertEquals("[]", Strings.substringIndicesBetween("", '[', ']').toString());
        assertEquals("[[2, 6), [10, 11)]", Strings.substringIndicesBetween("3[a2[c]]2[a]", '[', ']', seq).toString());
        assertEquals("[[5, 6), [2, 7), [10, 11)]", Strings.substringIndicesBetween("3[a2[c]]2[a]", '[', ']', all).toString());
        assertEquals("[[2, 7), [10, 11)]", Strings.substringIndicesBetween("3[a2[c]]2[a]", '[', ']', outer).toString());
        assertEquals("[[3, 4), [1, 5)]", Strings.substringIndicesBetween("\u00aba\u00abc\u00bb\u00bb", '\u00ab', '\u00bb', all).toString());
        assertThrows(IllegalArgumentException.class, () -> Strings.substringIndicesBetween(null, '[', ']', null));
        assertThrows(IllegalArgumentException.class, () -> Strings.substringIndicesBetween("[a]", '[', ']', null));

        // substringIndicesBetween(String, int, int, char, char)
        assertEquals("[[6, 7)]", Strings.substringIndicesBetween("a[b]c[d]e[f]", 2, 8, '[', ']').toString());
        assertEquals("[[4, 5)]", Strings.substringIndicesBetween("\u3010a\u3011\u3010b\u3011", 2, 6, '\u3010', '\u3011').toString());
        assertEquals("[]", Strings.substringIndicesBetween("a[b]c", 4, 5, '[', ']').toString());
        assertEquals("[]", Strings.substringIndicesBetween(null, 0, 0, '[', ']').toString());
        assertThrows(IndexOutOfBoundsException.class, () -> Strings.substringIndicesBetween(null, 0, 1, '[', ']'));
        assertThrows(IndexOutOfBoundsException.class, () -> Strings.substringIndicesBetween("[a]", -1, 2, '[', ']'));

        // every char of the cached range and just above it behaves exactly like the equivalent String delimiters
        for (char c = 0; c < 300; c++) {
            final String s = "x" + c + "ab" + c + "y" + c + "c" + c;

            assertEquals(Strings.substringsBetween(s, String.valueOf(c), String.valueOf(c)), Strings.substringsBetween(s, c, c));
            assertEquals(Strings.substringIndicesBetween(s, String.valueOf(c), String.valueOf(c), all).toString(),
                    Strings.substringIndicesBetween(s, c, c, all).toString());
        }
    }

    // ---- deep review 2026-11-02b G079 end ----

    private static final String PAIR = "\uD83D\uDE00";

    private static String repeat2(final char ch, final int n) {
        final char[] a = new char[n];
        Arrays.fill(a, ch);
        return new String(a);
    }

    // ---- URL validation ----

    @Test
    public void testIsValidUrlFileAndServerAuthority() {
        assertTrue(Strings.isValidUrl("file://localhost/etc/hosts"));
        assertTrue(Strings.isValidUrl("file:///etc/hosts"));
        assertFalse(Strings.isValidUrl("file://localhost"));
        assertFalse(Strings.isValidUrl("file://C:/path"));
        assertFalse(Strings.isValidUrl("file://a_b/path"));
        assertFalse(Strings.isValidUrl("http://a_b/path"));
        assertTrue(Strings.isValidUrl("http://example.com:8080/x"));
    }

    // ---- case conversion ----

    @Test
    public void testDelimitedCaseUnicodeSeparatorRuns() {
        assertEquals("\u00E9_a", Strings.toSnakeCase("\u00E9__a"));
        assertEquals("\u00E9_a", Strings.toSnakeCase("_\u00E9_ -a_"));
        assertEquals("\u00C9_A", Strings.toScreamingSnakeCase("\u00E9-a"));
        assertEquals("\u00E9-a", Strings.toKebabCase("\u00E9 a"));
        assertEquals("\u00E9_a", Strings.toSnakeCase("\u00E9.a", '.'));
        assertEquals("\u00C9_A", Strings.toScreamingSnakeCase("\u00E9.a", '.'));
        assertEquals("\u00C9_A", Strings.toScreamingSnakeCase("\u00E9_a", '_'));
        assertEquals("\u00C9_A", Strings.toScreamingSnakeCase("\u00E9-a", '-'));
        assertEquals("\u00E9-a", Strings.toKebabCase("\u00E9.a", '.'));
    }

    @Test
    public void testCamelCaseUnicode() {
        assertEquals("\u00E9A", Strings.toCamelCase("\u00E9__a"));
        assertEquals("\u00E9A", Strings.toCamelCase("__\u00E9 a"));
        assertEquals("\u00C9A", Strings.toPascalCase("\u00E9-a"));
    }

    @Test
    public void testSwapCaseLongUnicodeUsesBoundedCache() {
        final StringBuilder sb = new StringBuilder();
        final StringBuilder expected = new StringBuilder();
        for (int i = 0; i < 300; i++) {
            final char upper = (char) ('\u0391' + (i % 17));
            sb.append(upper);
            expected.append(Character.toLowerCase(upper));
        }
        assertEquals(expected.toString(), Strings.swapCase(sb.toString()));
    }

    @Test
    public void testUncapitalizeNonAsciiAlreadyLower() {
        final String s = "\u00E9clair";
        assertSame(s, Strings.uncapitalize(s));
        assertEquals("\u00E9clair", Strings.uncapitalize("\u00C9clair"));
    }

    @Test
    public void testCapitalizeWordsFullyNonAsciiNoExclusions() {
        assertEquals("\u00C9lan Vital", Strings.capitalizeWordsFully("\u00E9LAN vITAL", " ", null));
        assertEquals("\u00C9lan of Vital", Strings.capitalizeWordsFully("\u00E9LAN OF vITAL", " ", Arrays.asList(null, "of")));
    }

    // ---- replace ----

    @Test
    public void testReplaceSameTargetAndReplacement() {
        final String s = "abcabc";
        assertSame(s, Strings.replaceAll(s, "b", "b"));
        assertEquals("aXcaXc", Strings.replaceAllIgnoreCase(s, "B", "X"));
    }

    // ---- split ----

    @Test
    public void testSplitEmptyAndNull() {
        assertArrayEquals(new String[0], Strings.split("", ',', 2, true));
        assertArrayEquals(new String[0], Strings.splitOnWhitespace("", true));
        assertArrayEquals(new String[0], Strings.splitOnWhitespacePreserveAllTokens(null, true));
        assertArrayEquals(new String[] { "" }, Strings.splitOnWhitespacePreserveAllTokens("", true));
        assertArrayEquals(new String[] { "" }, Strings.splitOnWhitespacePreserveAllTokens("", 2));
        assertArrayEquals(new String[0], Strings.splitOnWhitespacePreserveAllTokens(null, 2, true));
        assertArrayEquals(new String[0], Strings.splitPreserveAllTokens(null, ','));
        assertArrayEquals(new String[] { "" }, Strings.splitPreserveAllTokens("", ','));
        assertArrayEquals(new String[0], Strings.splitPreserveAllTokens(null, ",,"));
        assertArrayEquals(new String[] { "" }, Strings.splitPreserveAllTokens("", ",,"));
        assertArrayEquals(new String[0], Strings.split(null, ','));
        assertArrayEquals(new String[0], Strings.split("", ",,"));
    }

    @Test
    public void testSplitMaxOne() {
        assertArrayEquals(new String[0], Strings.split(",,", ',', 1));
        assertArrayEquals(new String[] { ",," }, Strings.splitPreserveAllTokens(",,", ',', 1, false));
        assertArrayEquals(new String[0], Strings.split("ab", "ab", 1));
        assertArrayEquals(new String[0], Strings.splitOnWhitespace("   ", 1));
        assertArrayEquals(new String[] { "   " }, Strings.splitOnWhitespacePreserveAllTokens("   ", 1));
    }

    @Test
    public void testSplitOnWhitespaceMax() {
        assertArrayEquals(new String[] { "a", "b  c" }, Strings.splitOnWhitespace("a   b  c", 2));
        assertArrayEquals(new String[] { "a" }, Strings.splitOnWhitespace("a   ", 2));
        assertArrayEquals(new String[] { "a", "" }, Strings.splitOnWhitespacePreserveAllTokens("a ", 2));
        assertArrayEquals(new String[] { "a", "" }, Strings.splitOnWhitespacePreserveAllTokens("a ", 3));
    }

    @Test
    public void testSplitToLines() {
        assertArrayEquals(new String[] { "" }, Strings.splitToLines("", true, false));
        assertArrayEquals(new String[0], Strings.splitToLines("", true, true));
        assertArrayEquals(new String[] { "a", "b", "c" }, Strings.splitToLines(" a \r\n b\r c ", true, false));
        assertArrayEquals(new String[] { "a", "" }, Strings.splitToLines("a\r", true, false));
    }

    // ---- *Each no-ops ----

    @Test
    public void testEachMethodsOnEmptyArrays() {
        final String[] empty = new String[0];
        Strings.trimEach(empty);
        Strings.stripEach(empty);
        Strings.stripAccentsEach(empty);
        Strings.chompEach(empty);
        Strings.chopEach(empty);
        Strings.truncateEach(empty, 2);
        Strings.truncateEach(empty, 1, 2);
        Strings.trimEach((String[]) null);
        assertEquals(0, empty.length);

        final String[] a = { " x ", "y\n" };
        Strings.trimEach(a);
        assertArrayEquals(new String[] { "x", "y" }, a);
    }

    // ---- chomp/chop/truncate/unwrap ----

    @Test
    public void testChompChopTruncate() {
        assertEquals("a", Strings.chomp("a\n"));
        assertEquals("ab", Strings.chomp("ab"));
        assertEquals("a", Strings.chop("ab"));
        assertEquals("a", Strings.chop("a\r\n"));
        assertEquals("", Strings.truncate("a" + PAIR, 2, 5));
        assertEquals("", Strings.truncate("abc", 1, 0));
        assertEquals("", Strings.truncate("abc", 3, 2));
    }

    @Test
    public void testUnwrap2() {
        assertEquals("", Strings.unwrap("", "[", "]"));
        assertEquals("b", Strings.unwrap("[b]", "[", "]"));
        assertEquals("[b", Strings.unwrap("[b", "[", "]"));
        assertEquals("[]", Strings.unwrap("[]", "[]", "]"));
    }

    @Test
    public void testIsAsciiControl() {
        assertTrue(Strings.isAsciiControl((char) 127));
        assertTrue(Strings.isAsciiControl('\t'));
        assertFalse(Strings.isAsciiControl('a'));
    }

    @SuppressWarnings("deprecation")
    @Test
    public void testIsIntegerDeprecated() {
        assertTrue(Strings.isInteger("-123"));
        assertFalse(Strings.isInteger("12a"));
    }

    // ---- indexOf family ----

    @Test
    public void testMaxIndexOfAllAndMinLastIndexOfAllHighChars() {
        final String s = "\u4E2D" + repeat2('x', 300) + "abcdefghijklmnopq" + "\u4E2D";
        final char[] values = "abcdefghijklmnopq".toCharArray();
        assertEquals(s.indexOf('q'), Strings.maxIndexOfAll(s, 0, values));
        assertEquals(s.lastIndexOf('a'), Strings.minLastIndexOfAll(s, s.length(), values));
    }

    @Test
    public void testContainsAllCharsEarlyExit() {
        final char[] values = "abcdefghijklmnopq".toCharArray();
        assertTrue(Strings.containsAll("qponmlkjihgfedcba" + repeat2('z', 300), values));
        assertFalse(Strings.containsAll("qponmlkjihgfedcb" + repeat2('z', 300), values));
    }

    @Test
    public void testContainsAllNoneIgnoreCaseEmptyValues() {
        assertTrue(Strings.containsAllIgnoreCase("abc"));
        assertTrue(Strings.containsAllIgnoreCase("abc", new String[0]));
        assertTrue(Strings.containsNoneIgnoreCase("abc"));
        assertTrue(Strings.containsNoneIgnoreCase(null, new String[0]));
    }

    @Test
    public void testCommonPrefixSuffixSurrogates() {
        assertEquals("", Strings.commonPrefix("\uD83D\uDE00", "\uD83D\uDE01"));
        assertEquals("", Strings.commonPrefix("\uD83D\uDE00", "\uD83D\uDE01", "\uD83D\uDE02"));
        assertEquals("a", Strings.commonPrefix("a\uD83D\uDE00", "a\uD83D\uDE01", "a\uD83D\uDE02"));
        assertEquals("a", Strings.commonPrefix("a\uD83D\uDE00", "a\uD83D\uDE01"));
        assertEquals("", Strings.commonSuffix("\uD83D\uDE00", "\uD83C\uDE00"));
        assertEquals("", Strings.commonSuffix("\uD83D\uDE00", "\uD83C\uDE00", "\uD83E\uDE00"));
        assertEquals("a", Strings.commonSuffix("\uD83D\uDE00a", "\uD83C\uDE00a", "\uD83E\uDE00a"));
        assertEquals("a", Strings.commonSuffix("\uD83D\uDE00a", "\uD83C\uDE00a"));
    }

    // ---- substrings ----

    @Test
    public void testSubstringIgnoreCaseEmptyDelimiters() {
        assertEquals("", Strings.substringAfterLastIgnoreCase("abc", ""));
        assertEquals("abc", Strings.substringBeforeLastIgnoreCase("abc", ""));
    }

    @Test
    public void testSubstringBetweenIndexForms() {
        assertNull(Strings.substringBetween("abcd", "bc", 2));
        assertEquals("", Strings.substringBetween("abcd", "bc", 3));
        assertNull(Strings.substringBetween("abcd", 2, i -> 1));
        assertNull(Strings.substringBetween("abcd", 2, i -> -1));
        assertEquals("c", Strings.substringBetween("abcd", 1, i -> i + 2));
        assertEquals("bc", StrUtil.substringBetween("abcd", 'a', 3).orElse(null));
        assertFalse(StrUtil.substringBetween("abcd", 'x', 3).isPresent());
        assertEquals("c", StrUtil.substringBetween("abcd", 1, i -> i + 2).orElse(null));
        assertFalse(StrUtil.substringBetween("abcd", 2, i -> 1).isPresent());
    }

    @Test
    public void testReplaceRange() {
        final String s = "abc";
        assertSame(s, Strings.replaceRange(s, 1, 1, ""));
        assertSame(s, Strings.replaceRange(s, 1, 1, null));
        assertEquals("", Strings.replaceRange("", 0, 0, null));
        assertEquals("x", Strings.replaceRange("", 0, 0, "x"));
    }

    // ---- join ----

    @Test
    public void testJoinPrimitiveArraysEmptyRangesAndEmptyDelimiter() {
        assertEquals("]", Strings.join(new char[] { 'a' }, 0, 0, ",", "", "]"));
        assertEquals("[", Strings.join(new char[] { 'a' }, 0, 0, ",", "[", ""));
        assertEquals("[]", Strings.join(new char[] { 'a' }, 0, 0, ",", "[", "]"));
        assertEquals("", Strings.join(new char[0], 0, 0, ",", "", ""));

        assertEquals("]", Strings.join(new byte[] { 1 }, 0, 0, ",", null, "]"));
        assertEquals("[", Strings.join(new byte[] { 1 }, 0, 0, ",", "[", null));
        assertEquals("", Strings.join(new byte[0], 0, 0, ",", null, null));

        assertEquals("]", Strings.join(new short[] { 1 }, 0, 0, ",", null, "]"));
        assertEquals("[", Strings.join(new short[] { 1 }, 0, 0, ",", "[", null));
        assertEquals("", Strings.join(new short[0], 0, 0, ",", null, null));
        assertEquals("[12]", Strings.join(new short[] { 1, 2 }, 0, 2, "", "[", "]"));

        assertEquals("[", Strings.join(new int[] { 1 }, 0, 0, ",", "[", null));
        assertEquals("]", Strings.join(new long[] { 1 }, 0, 0, ",", null, "]"));
        assertEquals("[", Strings.join(new long[] { 1 }, 0, 0, ",", "[", null));
        assertEquals("", Strings.join(new long[0], 0, 0, ",", null, null));

        assertEquals("[", Strings.join(new float[] { 1 }, 0, 0, ",", "[", null));
        assertEquals("[1.02.5]", Strings.join(new float[] { 1f, 2.5f }, 0, 2, "", "[", "]"));

        assertEquals("]", Strings.join(new double[] { 1 }, 0, 0, ",", null, "]"));
        assertEquals("", Strings.join(new double[0], 0, 0, ",", null, null));
        assertEquals("[1.02.5]", Strings.join(new double[] { 1d, 2.5d }, 0, 2, "", "[", "]"));

        assertEquals("7", Strings.join(new int[] { 7 }, 0, 1, ",", "", ""));
        assertEquals("[7]", Strings.join(new int[] { 7 }, 0, 1, ",", "[", "]"));
    }

    @Test
    public void testJoinEntriesEmpty() {
        assertEquals("", Strings.joinEntries(Collections.emptyMap(), ",", "="));
        final Map<String, Integer> m = new LinkedHashMap<>();
        m.put("a", 1);
        assertEquals("]", Strings.joinEntries(m, 0, 0, ",", "=", null, "]"));
        assertEquals("[", Strings.joinEntries(m, 0, 0, ",", "=", "[", null));
        assertEquals("", Strings.joinEntries(m, 0, 0, ",", "=", null, null));
        assertEquals("]", Strings.joinEntries(Collections.<String> emptyList(), ",", "=", null, "]", false, Fn.identity(), Fn.identity()));
        assertEquals("[", Strings.joinEntries(Collections.<String> emptyList(), ",", "=", "[", null, false, Fn.identity(), Fn.identity()));
        assertEquals("", Strings.joinEntries(Collections.<String> emptyList(), ",", "=", null, null, false, Fn.identity(), Fn.identity()));
    }

    // ---- base64 structure ----

    @Test
    public void testBase64Structure() {
        assertFalse(Strings.isBase64("QQ=A".getBytes(StandardCharsets.US_ASCII)));
        assertFalse(Strings.isBase64("QQ=A"));
        assertFalse(Strings.isBase64Mime("QQ= ="));
        assertFalse(Strings.isBase64Mime("QQ= =".getBytes(StandardCharsets.US_ASCII)));
        assertTrue(Strings.isBase64Mime("QUE= "));
        assertTrue(Strings.isBase64Mime("QUE= ".getBytes(StandardCharsets.US_ASCII)));
        assertFalse(Strings.isBase64("QQ==="));
        assertFalse(Strings.isBase64("QQ===".getBytes(StandardCharsets.US_ASCII)));
        assertFalse(Strings.isBase64("QQ="));
    }

    @Test
    public void testParseUrlQueryToMultimapWithCharset() {
        final ListMultimap<String, String> m = Strings.parseUrlQueryToMultimap("a=1&a=2&b=%C3%A9", StandardCharsets.UTF_8);
        assertEquals(Arrays.asList("1", "2"), m.get("a"));
        assertEquals(Collections.singletonList("\u00E9"), m.get("b"));
    }

    // ---- token search (ignore case) ----

    @Test
    public void testIndexOfTokenIgnoreCaseUnpairedSurrogateToken() {
        final String token = "ABCDEFGHIJKLMNO\uD800"; // 16 chars, unpaired surrogate, code point count == length
        final String str = repeat2('y', 300) + ",abcdefghijklmno\uD800,z";
        assertEquals(301, StrUtil.indexOfTokenIgnoreCase(str, token, ","));
        assertEquals(301, StrUtil.lastIndexOfTokenIgnoreCase(str, token, ","));
        assertEquals(-1, StrUtil.indexOfTokenIgnoreCase(repeat2('y', 300) + ",abcdefghijklmno\uD800z", token, ","));
    }

    @Test
    public void testIndexOfTokenIgnoreCaseMixedSurrogateTokenFallsBack() {
        final String token = "AABAABAAAC" + PAIR + "DEFG\uD800"; // pair + unpaired surrogate
        final String lowerToken = "aabaabaaac" + PAIR + "defg\uD800";
        final String str = repeat2('y', 300) + "," + lowerToken + ",z";
        assertEquals(301, StrUtil.indexOfTokenIgnoreCase(str, token, ","));
        assertEquals(301, StrUtil.lastIndexOfTokenIgnoreCase(str, token, ","));
        assertEquals(-1, StrUtil.indexOfTokenIgnoreCase(repeat2('y', 300) + "," + lowerToken + "z", token, ","));
        assertEquals(-1, StrUtil.lastIndexOfTokenIgnoreCase(repeat2('y', 300) + "," + lowerToken + "z", token, ","));
    }

    @Test
    public void testIndexOfTokenIgnoreCaseCharKmpFallback() {
        final String token = "ABABABABABABABA\uD800"; // 16 chars, unpaired surrogate only
        final String delimiter = PAIR; // a pair: disables the composite KMP path
        final String str = repeat2('y', 300) + "abababababababa\uD800x" + delimiter + "abababab" + delimiter + "abababababababa\uD800" + delimiter + "z";
        final int expected = 300 + 17 + 2 + 8 + 2;
        assertEquals(expected, StrUtil.indexOfTokenIgnoreCase(str, token, delimiter));
        assertEquals(expected, StrUtil.lastIndexOfTokenIgnoreCase(str, token, delimiter));
        final String noMatch = repeat2('y', 300) + "abababababababa\uD800x" + delimiter + "z";
        assertEquals(-1, StrUtil.indexOfTokenIgnoreCase(noMatch, token, delimiter));
        assertEquals(-1, StrUtil.lastIndexOfTokenIgnoreCase(noMatch, token, delimiter));
    }

    @Test
    public void testIndexOfTokenIgnoreCaseMalformedTextFromTokenCursor() {
        final String token = "AABAABAAACDEFGHI" + PAIR; // well-formed, contains a pair -> not composite KMP
        final String lowerToken = "aabaabaaacdefghi" + PAIR;
        final String str = "yy\uD800" + repeat2('y', 300) + "," + lowerToken + ",z";
        assertEquals(304, StrUtil.indexOfTokenIgnoreCase(str, token, ","));
    }

    @Test
    public void testIndexOfTokenIgnoreCaseMalformedTextFromRightDelimiterCursor() {
        final String token = "ABCDEFGHIJKLMNO" + PAIR; // 17 chars
        final String lower = "abcdefghijklmno" + PAIR;
        // token occurrence at 47..63 ends exactly at the first validated chunk (64), followed by a non-delimiter
        final String str = repeat2('y', 46) + "," + lower + "a\uD800" + repeat2('y', 100) + "," + lower + "," + repeat2('y', 100);
        final int expected = 46 + 1 + 17 + 2 + 100 + 1;
        assertEquals(expected, StrUtil.indexOfTokenIgnoreCase(str, token, ","));
    }

    @Test
    public void testLastIndexOfTokenIgnoreCaseMalformedTextFromLeftDelimiterCursor() {
        final String token = "ABCDEFGHIJKLMNO" + PAIR; // 17 chars
        final String lower = "abcdefghijklmno" + PAIR;
        // the last token occurrence starts inside the first validated reverse chunk (len - 64), with no delimiter
        // in that chunk to its left; an unpaired surrogate sits in the next chunk.
        final String head = repeat2('y', 50) + "," + lower + "," + repeat2('y', 50) + "\uD800" + repeat2('y', 100);
        final String tail = lower + repeat2('y', 64 - 17);
        final String str = head + tail;
        assertEquals(51, StrUtil.lastIndexOfTokenIgnoreCase(str, token, ","));
    }

    @Test
    public void testIndexOfTokenIgnoreCaseTokenAtEnd() {
        final String token = "ABCDEFGHIJKLMNO" + PAIR;
        final String lower = "abcdefghijklmno" + PAIR;
        final String str = repeat2('y', 300) + "," + lower;
        assertEquals(301, StrUtil.indexOfTokenIgnoreCase(str, token, ","));
    }

    @Test
    public void testTokenContainingLongSurrogateDelimiter() {
        final String delimiterWithPair = "abcdefghijklmno" + PAIR; // well-formed, has a pair
        final String tokenContaining = repeat2('x', 300) + "ABCDEFGHIJKLMNO" + PAIR + repeat2('x', 10);
        assertEquals(-1, StrUtil.indexOfTokenIgnoreCase(tokenContaining, tokenContaining, delimiterWithPair));
        final String tokenFree = repeat2('x', 320);
        assertEquals(0, StrUtil.indexOfTokenIgnoreCase(tokenFree, tokenFree, delimiterWithPair));

        final String delimiterUnpaired = "abcdefghijklmno\uD800"; // 16 chars, code point count == length
        final String tokenContaining2 = repeat2('x', 300) + "ABCDEFGHIJKLMNO\uD800" + repeat2('x', 10);
        assertEquals(-1, StrUtil.indexOfTokenIgnoreCase(tokenContaining2, tokenContaining2, delimiterUnpaired));
        assertEquals(0, StrUtil.indexOfTokenIgnoreCase(tokenFree, tokenFree, delimiterUnpaired));
    }

    @Test
    public void testTokenSearchBudgetSwitchesToKmp() {
        final String delimiter = PAIR + PAIR + PAIR;
        final String forward = repeat2('a', 100) + delimiter + "a";
        assertEquals(106, StrUtil.indexOfTokenIgnoreCase(forward, "A", delimiter));
        final String backward = "a" + delimiter + repeat2('a', 100);
        assertEquals(0, StrUtil.lastIndexOfTokenIgnoreCase(backward, "A", delimiter));
        assertEquals(-1, StrUtil.indexOfTokenIgnoreCase(repeat2('a', 10), "A", delimiter));
        assertEquals(-1, StrUtil.indexOfTokenIgnoreCase(repeat2('a', 11), "A", delimiter));
        assertEquals(-1, StrUtil.lastIndexOfTokenIgnoreCase("ab", "abc", ","));
    }

    @Test
    public void testIndexOfTokenIgnoreCaseLists() {
        final List<String> parts = Arrays.asList("x", "Y");
        assertEquals(2, StrUtil.indexOfTokenIgnoreCase(Strings.join(parts, ","), "y", ","));
    }

    @Test
    public void testIndexFamilyEdgeArguments() {
        assertEquals(-1, Strings.indexOf("", 'a', 0));
        assertEquals(-1, Strings.indexOf((String) null, 'a', 0));
        assertEquals(-1, Strings.indexOf("abc", (String) null, 0));
        assertEquals(-1, Strings.indexOfAny("abc", 0, (String[]) null));
        assertEquals(-1, Strings.indexOfAny((String) null, 0, "a"));
        assertEquals(-1, Strings.lastIndexOf("", 'a', 3));
        assertEquals(-1, Strings.lastIndexOf("abc", 'a', -1));
        assertEquals(-1, Strings.lastIndexOf("abc", (String) null));
        assertEquals(-1, Strings.lastIndexOf("ab", "abc"));
        assertEquals(-1, Strings.lastIndexOf("abc", "a", -1));
        assertEquals(-1, Strings.lastIndexOf("ab", "abc", 2));
        assertEquals(-1, Strings.lastIndexOf("abc", (String) null, 2));
        assertEquals(-1, Strings.lastIndexOfIgnoreCase("abc", (String) null));
        assertEquals(-1, Strings.lastIndexOfIgnoreCase("ab", "abc"));
        assertEquals(-1, Strings.lastIndexOfIgnoreCase("abc", "A", -1));
        assertEquals(-1, Strings.lastIndexOfIgnoreCase("ab", "ABC", 2));
        assertEquals(-1, Strings.lastIndexOfIgnoreCase("abc", (String) null, 2));
        assertEquals(-1, Strings.lastIndexOfAny("", new char[] { 'a' }));
        assertEquals(-1, Strings.lastIndexOfAny("abc", new char[0]));
        assertEquals(-1, Strings.lastIndexOfAny((String) null, "a"));
        assertEquals(-1, Strings.lastIndexOfAny("abc", (String[]) null));
        assertEquals(-1, Strings.lastIndexOfAny("abc", -1, "a"));
        assertEquals(-1, Strings.lastIndexOfAny("abc", 2, (String[]) null));
        assertEquals(-1, Strings.ordinalIndexOf("abc", (String) null, 1));
        assertEquals(-1, Strings.ordinalIndexOf("ab", "abc", 1));
        assertEquals(-1, Strings.lastOrdinalIndexOf("ab", "abc", 1));
        assertEquals(3, Strings.ordinalIndexOf("abc", "", 4));
        assertEquals(-1, Strings.ordinalIndexOf("abc", "", 5));
        assertEquals(-1, Strings.minIndexOfAll("abc", 4, "a"));
        assertEquals(-1, Strings.minIndexOfAll("abc", 0, (String[]) null));
        assertEquals(-1, Strings.minIndexOfAll("abc", 4, 'a'));
        assertEquals(-1, Strings.minIndexOfAll("abc", 0, new char[0]));
        assertEquals(0, Strings.minIndexOfAll("abc", 0, 'c', 'a', 'x'));
        assertEquals(-1, Strings.maxIndexOfAll("abc", 4, "a"));
        assertEquals(-1, Strings.maxIndexOfAll("abc", 0, (String[]) null));
        assertEquals(-1, Strings.maxIndexOfAll((String) null, 0, "a"));
        assertEquals(1, Strings.maxIndexOfAll("abc", 0, null, "b", "abcd"));
        assertEquals(-1, Strings.maxIndexOfAll("abc", 4, 'a'));
        assertEquals(-1, Strings.maxIndexOfAll((String) null, 0, 'a'));
        assertEquals(-1, Strings.maxIndexOfAll("abc", 0, new char[0]));
        assertEquals(-1, Strings.minLastIndexOfAll("abc", -1, "a"));
        assertEquals(-1, Strings.minLastIndexOfAll("abc", 2, (String[]) null));
        assertEquals(1, Strings.minLastIndexOfAll("abc", 2, null, "b", "abcd"));
        assertEquals(-1, Strings.maxLastIndexOfAll("abc", -1, "a"));
        assertEquals(-1, Strings.maxLastIndexOfAll("abc", 2, (String[]) null));
        assertEquals(1, Strings.maxLastIndexOfAll("abc", 2, null, "b", "abcd"));
        assertEquals(0, Strings.indicesOf("ab", "abc", 0).count());
        assertEquals(0, Strings.indicesOf("ab", (String) null, 0).count());
        assertEquals(0, Strings.indicesOfIgnoreCase("ab", "ABC", 0).count());
        assertEquals(0, Strings.indicesOfIgnoreCase("ab", (String) null, 0).count());
        assertEquals(0, Strings.indicesOfIgnoreCase((String) null, "a", 0).count());
        final String longText = repeat2('x', 300) + "ABCDEFGHIJKLMNO" + PAIR + repeat2('x', 5);
        assertEquals(1, Strings.indicesOfIgnoreCase(longText, "abcdefghijklmno" + PAIR, 0).count());
        assertFalse(Strings.containsIgnoreCase("abc", (String) null));
        assertFalse(Strings.containsIgnoreCase((String) null, "a"));
    }

    @Test
    public void testStartsEndsWithAnyEdge() {
        assertFalse(Strings.startsWithAnyIgnoreCase((String) null, "a"));
        assertFalse(Strings.startsWithAnyIgnoreCase("abc", (String[]) null));
        assertFalse(Strings.endsWithAny((String) null, "a"));
        assertFalse(Strings.endsWithAny("abc", (String[]) null));
        assertFalse(Strings.endsWithAnyIgnoreCase((String) null, "a"));
        assertFalse(Strings.endsWithAnyIgnoreCase("abc", (String[]) null));
    }

    @Test
    public void testLongestCommonSubstringEdge() {
        assertNull(Strings.longestCommonSubstring("abc", null));
        assertNull(Strings.longestCommonSubstring(null, "abc"));
        assertEquals("abc", Strings.longestCommonSubstring("abc", new StringBuilder("abc")));
        final StringBuilder sb = new StringBuilder("xyz");
        assertEquals("xyz", Strings.longestCommonSubstring(sb, sb));
    }

    @Test
    public void testSubstringEdgeArguments() {
        assertNull(Strings.substringAfter("abc", "b", 1));
        assertNull(Strings.substringAfter("abc", "x", 3));
        assertNull(Strings.substringAfterLast("abc", (String) null));
        assertNull(Strings.substringAfterLast((String) null, "a"));
        assertNull(Strings.substringAfterLastIgnoreCase("abc", (String) null));
        assertNull(Strings.substringBeforeLast("abc", (String) null));
        assertNull(Strings.substringBeforeLast((String) null, "a"));
        assertNull(Strings.substringBeforeLast("abc", 4, "c"));
        assertNull(Strings.substringBeforeLast("abc", -1, "c"));
        assertNull(Strings.substringBeforeLast("abc", 0, (String) null));
        assertNull(Strings.substringBeforeLastIgnoreCase("abc", (String) null));
        assertNull(Strings.substringBetween("abc", -2, 'c'));
        assertNull(Strings.substringBetween("abc", 3, 'c'));
        assertNull(Strings.substringBetween("abc", -2, "c"));
        assertNull(Strings.substringBetween("abc", 3, "c"));
        assertNull(Strings.substringBetween("abc", 0, (String) null));
        assertNull(Strings.substringBetween("abc", 'x', 3));
        assertNull(Strings.substringBetween("abc", 'b', 1));
        assertNull(Strings.substringBetweenIgnoreCase("abc", 4, "a", "c"));
        assertNull(Strings.substringBetweenIgnoreCase("abc", 0, "a", null));
        assertNull(Strings.substringBetween("abc", -2, i -> 2));
        assertNull(Strings.substringBetween("abc", 3, i -> 2));
        assertNull(Strings.substringBetween("abc", "a", i -> -1));
        assertNull(Strings.substringBetween("abc", "a", i -> 0));
        assertNull(Strings.substringBetween("abc", i -> 1, "abcd"));
        assertNull(Strings.substringBetween("abc", i -> -2, "c"));
        assertNull(Strings.substringBetween("abc", i -> 2, "c"));
        assertTrue(Strings.substringIndicesBetween("", 0, 0, '[', ']').isEmpty());
        assertTrue(Strings.substringIndicesBetween((String) null, 0, 0, '[', ']').isEmpty());
        assertTrue(Strings.substringIndicesBetween("[a]", 0, 3, "", "]", Strings.DelimiterMatchMode.ALL_LEVELS, 5).isEmpty());
        assertTrue(Strings.substringIndicesBetween("[a]", 0, 3, "[", "", Strings.DelimiterMatchMode.ALL_LEVELS, 5).isEmpty());
        assertTrue(Strings.substringIndicesBetween("[a]", 0, 3, "[", "]", Strings.DelimiterMatchMode.ALL_LEVELS, 0).isEmpty());
        assertEquals("d", StrUtil.substringOrElse("abcd", 3, i -> 4, "z"));
        assertEquals("z", StrUtil.substringOrElse("abcd", 3, i -> 2, "z"));
    }

    @Test
    public void testMiscPartialBranches() {
        assertEquals("a b", Strings.normalizeSpace("  a   b \u2003"));
        assertEquals("a", Strings.replaceBetween("a", "[", "]", "x"));
        assertNull(Strings.replaceBetween(null, "[", "]", "x"));
        assertEquals("[x]", Strings.replaceBetween("[y]", "[", "]", "x"));
        assertEquals("[y]", Strings.replaceBetween("[y]", "", "]", "x"));
        assertEquals("[y]", Strings.replaceBetween("[y]", "[", "", "x"));
        assertEquals("false", Strings.join(new boolean[] { false }, 0, 1, ",", "", ""));
        assertEquals("[false]", Strings.join(new boolean[] { false }, 0, 1, ",", "[", "]"));
        assertEquals("a", Strings.join(new char[] { 'a' }, 0, 1, ",", "", ""));
        assertEquals("[a]", Strings.join(new char[] { 'a' }, 0, 1, ",", "[", "]"));
        assertEquals("1", Strings.join(new byte[] { 1 }, 0, 1, ",", "", ""));
        assertEquals("[1]", Strings.join(new byte[] { 1 }, 0, 1, ",", "[", "]"));
        assertEquals("1", Strings.join(new short[] { 1 }, 0, 1, ",", "", ""));
        assertEquals("[1]", Strings.join(new short[] { 1 }, 0, 1, ",", "[", "]"));
        assertEquals("1", Strings.join(new long[] { 1 }, 0, 1, ",", "", ""));
        assertEquals("[1]", Strings.join(new long[] { 1 }, 0, 1, ",", "[", "]"));
        assertEquals("1.0", Strings.join(new float[] { 1 }, 0, 1, ",", "", ""));
        assertEquals("[1.0]", Strings.join(new float[] { 1 }, 0, 1, ",", "[", "]"));
        assertEquals("1.0", Strings.join(new double[] { 1 }, 0, 1, ",", "", ""));
        assertEquals("[1.0]", Strings.join(new double[] { 1 }, 0, 1, ",", "[", "]"));
        assertEquals("[]", Strings.join(new byte[] { 1 }, 0, 0, ",", "[", "]"));
        assertEquals("[]", Strings.join(new short[] { 1 }, 0, 0, ",", "[", "]"));
        assertEquals("[]", Strings.join(new long[] { 1 }, 0, 0, ",", "[", "]"));
        assertEquals("[]", Strings.join(new int[] { 1 }, 0, 0, ",", "[", "]"));
        assertEquals("[]", Strings.join(new float[] { 1 }, 0, 0, ",", "[", "]"));
        assertEquals("[]", Strings.join(new double[] { 1 }, 0, 0, ",", "[", "]"));
        assertEquals("[", Strings.join(new double[] { 1 }, 0, 0, ",", "[", ""));
        assertEquals("", Strings.join(new double[] { 1 }, 0, 0, ",", "", ""));
        assertEquals("[]", Strings.joinEntries(Collections.singletonMap("a", 1), 0, 0, ",", "=", "[", "]"));
        assertEquals("[]", Strings.joinEntries(Collections.<String> emptyList(), ",", "=", "[", "]", false, Fn.identity(), Fn.identity()));
        assertEquals("null", Strings.join(Arrays.asList((Object) null).iterator(), ","));
        assertEquals(2, Strings.displayWidth("\u0007ab"));
        assertEquals(2, Strings.displayWidth("a\u0085b"));
        assertEquals(-1, StrUtil.lastIndexOfToken("a,b", "b", ",", -1));
        assertEquals(-1, StrUtil.lastIndexOfToken("a,b", null, ",", 3));
        assertEquals(-1, StrUtil.lastIndexOfToken(null, "b", ",", 3));
    }

    @Test
    public void testToPascalCaseWithSplitCharAndOtherSeparators() {
        assertEquals("FirstName", Strings.toPascalCase("first-name", '.'));
        assertEquals("FirstNameLastName", Strings.toPascalCase("first_name.last name", '.'));
        assertNull(Strings.toPascalCase(null, '.'));
        assertEquals("", Strings.toPascalCase("", '.'));
    }

    @Test
    public void testCapitalizeWordsAndFullySingleWordWithExclusions() {
        assertEquals("The", Strings.capitalizeWords("the", "::", Set.of("the")));
        assertEquals("THE", Strings.capitalizeWords("tHE", "::", Set.of("tHE", "the")));
        assertEquals("École", Strings.capitalizeWords("école", "::", Set.of("école")));
        assertEquals("The", Strings.capitalizeWordsFully("THE", "::", Set.of("the")));
        assertEquals("Hello", Strings.capitalizeWordsFully("Hello", "::", Set.of("hello")));
        assertEquals("École", Strings.capitalizeWordsFully("ÉCOLE", "::", Set.of("école")));
        assertEquals("The:: the::End", Strings.capitalizeWordsFully("THE:: THE::END", "::", Set.of(" the")));
        assertEquals("The::the::End", Strings.capitalizeWordsFully("THE::THE::END", "::", Set.of("the")));
    }

    @Test
    public void testToUnicodeEscapeCharAndCodePointBoundaries() {
        assertEquals("\\u0000", Strings.toUnicodeEscape('\u0000'));
        assertEquals("\\u000f", Strings.toUnicodeEscape('\u000f'));
        assertEquals("\\u0010", Strings.toUnicodeEscape('\u0010'));
        assertEquals("\\u00ff", Strings.toUnicodeEscape('\u00ff'));
        assertEquals("\\u0100", Strings.toUnicodeEscape('\u0100'));
        assertEquals("\\u0fff", Strings.toUnicodeEscape('\u0fff'));
        assertEquals("\\u1000", Strings.toUnicodeEscape('\u1000'));
        assertEquals("\\uffff", Strings.toUnicodeEscape('\uffff'));

        assertEquals("\\u0000", Strings.toUnicodeEscape(0x0000));
        assertEquals("\\u0041", Strings.toUnicodeEscape(0x0041));
        assertEquals("\\ud800", Strings.toUnicodeEscape(0xD800));
        assertEquals("\\uffff", Strings.toUnicodeEscape(0xFFFF));
        assertEquals("\\ud800\\udc00", Strings.toUnicodeEscape(0x10000));
        assertEquals("\\ud83d\\ude00", Strings.toUnicodeEscape(0x1F600));
        assertEquals("\\udbff\\udfff", Strings.toUnicodeEscape(0x10FFFF));

        assertThrows(IllegalArgumentException.class, () -> Strings.toUnicodeEscape(-1));
        assertThrows(IllegalArgumentException.class, () -> Strings.toUnicodeEscape(0x110000));
    }

    @Test
    public void testStripEachWithEmptyNullAndSurrogateStripChars() {
        final String[] wsArr = { null, "", "  abc  ", "\tdef\n" };
        Strings.stripEach(wsArr);
        assertArrayEquals(new String[] { null, "", "abc", "def" }, wsArr);

        final String[] unchanged = { null, "", "  abc  " };
        Strings.stripEach(unchanged, "");
        Strings.stripStartEach(unchanged, "");
        Strings.stripEndEach(unchanged, "");
        assertArrayEquals(new String[] { null, "", "  abc  " }, unchanged);

        final String[] surrogateBoth = { null, "", SMILE + "abc" + SMILE, GRIN + "abc" + GRIN };
        Strings.stripEach(surrogateBoth, SMILE);
        assertArrayEquals(new String[] { null, "", "abc", GRIN + "abc" + GRIN }, surrogateBoth);

        final String[] surrogateStart = { null, "", SMILE + "abc" + SMILE, GRIN + "abc" };
        Strings.stripStartEach(surrogateStart, SMILE);
        assertArrayEquals(new String[] { null, "", "abc" + SMILE, GRIN + "abc" }, surrogateStart);

        final String[] surrogateEnd = { null, "", SMILE + "abc" + SMILE, "abc" + GRIN };
        Strings.stripEndEach(surrogateEnd, SMILE);
        assertArrayEquals(new String[] { null, "", SMILE + "abc", "abc" + GRIN }, surrogateEnd);
    }

    @Test
    public void testAffixIfMissingCollaboratorFirstValidation() {
        assertThrows(IllegalArgumentException.class, () -> Strings.appendIfMissing(null, null));
        assertThrows(IllegalArgumentException.class, () -> Strings.appendIfMissing(null, ""));
        assertThrows(IllegalArgumentException.class, () -> Strings.appendIfMissingIgnoreCase(null, null));
        assertThrows(IllegalArgumentException.class, () -> Strings.appendIfMissingIgnoreCase(null, ""));
        assertThrows(IllegalArgumentException.class, () -> Strings.prependIfMissing(null, null));
        assertThrows(IllegalArgumentException.class, () -> Strings.prependIfMissing(null, ""));
        assertThrows(IllegalArgumentException.class, () -> Strings.prependIfMissingIgnoreCase(null, null));
        assertThrows(IllegalArgumentException.class, () -> Strings.prependIfMissingIgnoreCase(null, ""));
        assertThrows(IllegalArgumentException.class, () -> Strings.wrap(null, null));
        assertThrows(IllegalArgumentException.class, () -> Strings.wrap(null, ""));
        assertThrows(IllegalArgumentException.class, () -> Strings.wrapIfMissing(null, null));
        assertThrows(IllegalArgumentException.class, () -> Strings.wrapIfMissing(null, ""));
        assertThrows(IllegalArgumentException.class, () -> Strings.unwrap(null, null));
        assertThrows(IllegalArgumentException.class, () -> Strings.unwrap(null, ""));
    }

    @Test
    public void testIndicesOfAndIgnoreCaseFastPathsAndBounds() {
        assertArrayEquals(new int[] { 0, 1, 2 }, Strings.indicesOf("abc", "", -5).toArray());
        assertArrayEquals(new int[] { 1, 2 }, Strings.indicesOf("abc", "", 1).toArray());
        assertArrayEquals(new int[0], Strings.indicesOf("abc", "", 3).toArray());
        assertArrayEquals(new int[0], Strings.indicesOf("abc", "", Integer.MAX_VALUE).toArray());
        assertArrayEquals(new int[0], Strings.indicesOf("", "", 0).toArray());
        assertArrayEquals(new int[0], Strings.indicesOf("abcdef", "defg", 3).toArray());
        assertArrayEquals(new int[] { 3 }, Strings.indicesOf("abcdef", "def", 3).toArray());
        assertArrayEquals(new int[0], Strings.indicesOf("abcdef", "def", 4).toArray());
        assertArrayEquals(new int[0], Strings.indicesOf("abcdef", "a", Integer.MAX_VALUE).toArray());

        assertArrayEquals(new int[] { 0, 1, 2 }, Strings.indicesOfIgnoreCase("aBc", "", -5).toArray());
        assertArrayEquals(new int[] { 1, 2 }, Strings.indicesOfIgnoreCase("aBc", "", 1).toArray());
        assertArrayEquals(new int[0], Strings.indicesOfIgnoreCase("aBc", "", 3).toArray());
        assertArrayEquals(new int[0], Strings.indicesOfIgnoreCase("aBc", "", Integer.MAX_VALUE).toArray());
        assertArrayEquals(new int[0], Strings.indicesOfIgnoreCase("", "", 0).toArray());
        assertArrayEquals(new int[0], Strings.indicesOfIgnoreCase("abcdef", "DEFG", 3).toArray());
        assertArrayEquals(new int[] { 3 }, Strings.indicesOfIgnoreCase("abcdef", "DEF", 3).toArray());
        assertArrayEquals(new int[0], Strings.indicesOfIgnoreCase("abcdef", "DEF", 4).toArray());
        assertArrayEquals(new int[0], Strings.indicesOfIgnoreCase("abcdef", "A", Integer.MAX_VALUE).toArray());
    }

    @Test
    public void testRangeOperationsBoundaryAndInteriorCases() {
        assertEquals("XYZ", Strings.replaceRange("abcdef", 0, 6, "XYZ"));
        assertEquals("XYZabcdef", Strings.replaceRange("abcdef", 0, 0, "XYZ"));
        assertEquals("abcdefXYZ", Strings.replaceRange("abcdef", 6, 6, "XYZ"));
        assertEquals("XYZdef", Strings.replaceRange("abcdef", 0, 3, "XYZ"));
        assertEquals("abcXYZ", Strings.replaceRange("abcdef", 3, 6, "XYZ"));
        assertEquals("abXYZef", Strings.replaceRange("abcdef", 2, 4, "XYZ"));
        assertEquals("def", Strings.replaceRange("abcdef", 0, 3, ""));
        assertEquals("abc", Strings.replaceRange("abcdef", 3, 6, null));
        assertEquals("", Strings.replaceRange("abcdef", 0, 6, ""));
        assertEquals("abcdef", Strings.replaceRange("abcdef", 2, 2, null));
        assertEquals("a" + SMILE + "b", Strings.replaceRange("axb", 1, 2, SMILE));

        assertEquals("CDEABFGH", Strings.moveRange("ABCDEFGH", 2, 5, 0));
        assertEquals("ABFGHCDE", Strings.moveRange("ABCDEFGH", 2, 5, 5));
        assertEquals(" WorldHello", Strings.moveRange("Hello World", 0, 5, 6));
        assertEquals(SMILE + "ab", Strings.moveRange("ab" + SMILE, 2, 4, 0));
        assertEquals("ab" + SMILE, Strings.moveRange(SMILE + "ab", 0, 2, 2));

        assertEquals("def", Strings.removeRange("abcdef", 0, 3));
        assertEquals("abc", Strings.removeRange("abcdef", 3, 6));
        assertEquals("abef", Strings.removeRange("abcdef", 2, 4));
        assertEquals("", Strings.removeRange("abcdef", 0, 6));
        assertEquals("abcdef", Strings.removeRange("abcdef", 3, 3));
        assertEquals("ab", Strings.removeRange("a" + SMILE + "b", 1, 3));
    }

    @Test
    public void testWave10_joinConcatNullToStringCountMatchesAndLcsSuffixArray() {
        final Object bad = new Object() {
            @Override
            public String toString() {
                return null;
            }
        };
        assertEquals("null", Strings.join(new Object[] { bad }));
        assertEquals("null", Strings.join(new Object[] { bad }, ","));
        assertEquals("null", Strings.join(Collections.singletonList(bad), 0, 1, ","));

        // concat keeps r148's rendering: a toString() returning null contributes "" (owner rolled back r149's "null", 2026-11-26).
        assertEquals("x", Strings.concat(bad, "x"));
        assertEquals("", Strings.concat(bad, bad));
        assertEquals("abc", Strings.concat(bad, "a", "b", "c"));
        assertEquals("nullx", Strings.concat((Object) null, "x")); // a null argument is still "null"

        // Needle longer than haystack must short-circuit without KMP preprocessing
        assertEquals(0, Strings.countMatchesIgnoreCase("a", "x".repeat(10_000)));

        // Large-input suffix-array path in longestCommonSubstring (both repeated and all-distinct inputs)
        final String common = "SHARED_SEGMENT_1234567890";
        final String left = "a".repeat(600) + common + "b".repeat(600);
        final String right = "c".repeat(600) + common + "d".repeat(600);
        assertEquals(common, Strings.longestCommonSubstring(left, right));

        final StringBuilder distinctA = new StringBuilder(1500);
        final StringBuilder distinctB = new StringBuilder(1500);
        for (int i = 0; i < 1500; i++) {
            distinctA.append((char) (0x4E00 + i));
            distinctB.append((char) (0x6000 + i));
        }
        assertEquals("", Strings.longestCommonSubstring(distinctA.toString(), distinctB.toString()));
    }
}
