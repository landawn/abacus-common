package com.landawn.abacus.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import com.landawn.abacus.AbstractTest;

import lombok.Data;
import testfixtures.entity.extendDirty.basic.Account;
import testfixtures.entity.extendDirty.basic.AccountContact;

public class URLEncodedUtilTest extends AbstractTest {

    public record QueryText(String text) implements CharSequence {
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
            return text.subSequence(start, end);
        }

        @Override
        public String toString() {
            return text;
        }
    }

    @Test
    public void textTakesPrecedenceOverBeanPropertiesForEveryDestination() {
        for (final String text : List.of("fooBar=a%2Fb&fooBar=b+c", "two words/", "")) {
            final QueryText query = new QueryText(text);
            final String expected = text.contains("=") ? text : java.net.URLEncoder.encode(text, StandardCharsets.UTF_8);
            assertEquals(expected, URLEncodedUtil.encode(query));
            assertEquals(expected, Strings.encodeUrlQuery(query, StandardCharsets.UTF_8));
            assertEquals(expected, URLEncodedUtil.encode(query, StandardCharsets.UTF_8, NamingPolicy.SNAKE_CASE));

            final StringBuilder out = new StringBuilder("prefix");
            URLEncodedUtil.encode(query, StandardCharsets.UTF_8, NamingPolicy.SNAKE_CASE, out);
            assertEquals("prefix" + expected, out.toString());
            assertEquals("/p?a=1" + (expected.isEmpty() ? "" : "&" + expected) + "#top", URLEncodedUtil.encode("/p?a=1#top", query));
        }
    }

    @Test
    public void suppliedMapRetainsUnrelatedEntriesAndCompletedParameters() {
        final Map<String, String> existing = new LinkedHashMap<>();
        existing.put("original", "keep");
        existing.put("name", "old");
        assertSame(existing, URLEncodedUtil.decode(null, StandardCharsets.UTF_8, () -> existing));
        assertEquals("old", existing.get("name"));
        assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.decode("name=new&x=%FF", StandardCharsets.UTF_8, () -> existing));
        assertEquals(Map.of("original", "keep", "name", "new"), existing);
        assertSame(existing, URLEncodedUtil.decodeLenient("name=newer&x=%", null, () -> existing));
        assertEquals(Map.of("original", "keep", "name", "newer", "x", "%"), existing);
    }

    @Test
    public void componentEncodersKeepTheirDistinctAsciiPunctuation() throws IOException {
        for (int i = 0; i < 128; i++) {
            final char ch = (char) i;
            final String raw = String.valueOf(ch);
            final String escaped = String.format(java.util.Locale.ROOT, "%%%02X", i);
            final boolean userInfo = Character.isLetterOrDigit(ch) || "-_.!~*'(),;:$&+=".indexOf(ch) >= 0;
            final boolean path = userInfo || "/@".indexOf(ch) >= 0;
            final boolean query = path || "?[]".indexOf(ch) >= 0;
            final StringBuilder out = new StringBuilder();
            URLEncodedUtil.encUserInfo(raw, StandardCharsets.UTF_8, out);
            assertEquals(userInfo ? raw : escaped, out.toString());
            out.setLength(0);
            URLEncodedUtil.encPath(raw, StandardCharsets.UTF_8, out);
            assertEquals(path ? raw : escaped, out.toString());
            out.setLength(0);
            URLEncodedUtil.encUric(raw, StandardCharsets.UTF_8, out);
            assertEquals(query ? raw : escaped, out.toString());
            assertEquals("k=" + java.net.URLEncoder.encode(raw, StandardCharsets.UTF_8), URLEncodedUtil.encode(Map.of("k", raw)));
        }
    }

    @Test
    public void escapedAsciiUsesTheSuppliedEncoderEvenWhenItsNameMatchesAStandardCharset() {
        final Charset decodeOnly = new Charset(StandardCharsets.UTF_8.name(), null) {
            @Override
            public boolean contains(final Charset other) {
                return StandardCharsets.UTF_8.contains(other);
            }

            @Override
            public java.nio.charset.CharsetDecoder newDecoder() {
                return StandardCharsets.UTF_8.newDecoder();
            }

            @Override
            public java.nio.charset.CharsetEncoder newEncoder() {
                throw new UnsupportedOperationException("decode only");
            }

            @Override
            public boolean canEncode() {
                return false;
            }
        };
        assertEquals("k=two+words", URLEncodedUtil.encode(new Object[] { "k", "two words" }, decodeOnly));
        assertThrows(UnsupportedOperationException.class, () -> URLEncodedUtil.encode(new Object[] { "k", "/" }, decodeOnly));
    }

    @Test
    public void decodingPreservesFieldBoundariesAndRelativeFailureIndexes() {
        final String prefix = "earlier=ok&n%3Dame=";
        final IllegalArgumentException malformed = assertThrows(IllegalArgumentException.class,
                () -> URLEncodedUtil.decode(prefix + "x+%41%42%F0%9F%98%80%C3%zz&later=z"));
        assertEquals("Invalid percent-encoded byte sequence at index 2 for charset UTF-8", malformed.getMessage());
        assertTrue(malformed.getCause() instanceof java.nio.charset.MalformedInputException);
        assertEquals("x AB\ud83d\ude00\ufffd%zz", URLEncodedUtil.decodeLenient(prefix + "x+%41%42%F0%9F%98%80%C3%zz&later=z").get("n=ame"));
        final IllegalArgumentException syntax = assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.decode("k=ok;bad%4=x&n=7"));
        assertTrue(syntax.getMessage().startsWith("Invalid percent escape at index 3"));
        assertEquals("==+ ", URLEncodedUtil.decode("x=1&&=%3d=%2B+;flag").get(""));
        assertEquals(List.of(" ", "x", "="), URLEncodedUtil.decodeToMultimap("n=+&%6E=x;n==").get("n"));
    }

    @Test
    public void largeUtf8FieldsAvoidRepeatedBufferGrowthAndPreservePartialOutputOnFailure() {
        final String value = "Ab* +/é日本\ud83d\ude00".repeat(8192);
        final StringBuilder output = new StringBuilder("base?");
        URLEncodedUtil.encode(new Object[] { "k", value }, StandardCharsets.UTF_8, output);
        assertEquals("base?k=" + java.net.URLEncoder.encode(value, StandardCharsets.UTF_8), output.toString());
        assertTrue(output.capacity() < output.length() * 1.1, () -> "capacity " + output.capacity() + " for " + output.length());

        output.setLength(0);
        final String prefix = "key +".repeat(1024) + "end";
        final String malformed = prefix + "é\ud800";
        assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.encode(new Object[] { "k", malformed }, StandardCharsets.UTF_8, output));
        assertEquals("k=" + java.net.URLEncoder.encode(prefix, StandardCharsets.UTF_8), output.toString());
    }

    @Test
    public void safeFormTextCanBeReusedAndUnsafeTextIsStillEscaped() {
        final String plain = "A-z.*_012".repeat(2048);
        assertSame(plain, URLEncodedUtil.encode(plain));
        assertSame(plain, URLEncodedUtil.encode((Object) plain, StandardCharsets.UTF_16));
        assertEquals(plain + "%2B%25+%7E", URLEncodedUtil.encode(plain + "+% ~"));
        assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.encode(plain + "\ud800"));
    }

    @Test
    public void latin1EncodesEveryByteWithoutWritingAPartialInvalidRun() {
        final StringBuilder input = new StringBuilder();
        for (int i = 0; i < 256; i++) {
            input.append((char) i);
        }
        final Charset latin1 = StandardCharsets.ISO_8859_1;
        final String value = input.toString();
        final String query = URLEncodedUtil.encode(new Object[] { "q", value }, latin1);
        assertEquals("q=" + java.net.URLEncoder.encode(value, latin1), query);
        assertEquals(value, URLEncodedUtil.decode(query, latin1).get("q"));

        final StringBuilder prefix = new StringBuilder();
        final IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> URLEncodedUtil.encode(new Object[] { "q", "x\u00e9/\u0100" }, latin1, prefix));
        assertTrue(failure.getCause() instanceof java.nio.charset.UnmappableCharacterException);
        assertEquals("q=x", prefix.toString());
    }

    @Test
    public void alternatingLatin1RunsDoNotAllocateABufferPerCharacter() {
        if (!(java.lang.management.ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean allocations)
                || !allocations.isThreadAllocatedMemorySupported() || !allocations.isThreadAllocatedMemoryEnabled()) {
            return;
        }

        final int count = 32 * 1024;
        final Object[] params = { "q", "x\u00e9".repeat(count) };
        final StringBuilder destination = new StringBuilder(2 + 4 * count);
        URLEncodedUtil.encode(params, StandardCharsets.ISO_8859_1, destination);
        destination.setLength(0);
        final long start = allocations.getCurrentThreadAllocatedBytes();
        URLEncodedUtil.encode(params, StandardCharsets.ISO_8859_1, destination);
        final long bytes = allocations.getCurrentThreadAllocatedBytes() - start;
        assertEquals("q=" + "x%E9".repeat(count), destination.toString());
        assertTrue(bytes < 4L * count, () -> "Escaping " + count + " single-byte runs allocated " + bytes + " bytes");
    }

    @Test
    public void latin1EscapesDecodeAsSingleBytesAndPlusAlwaysRepresentsASpace() {
        final StringBuilder query = new StringBuilder("q=+");
        final StringBuilder expected = new StringBuilder(" ");
        for (int i = 0; i < 256; i++) {
            query.append('%').append(Character.forDigit(i >>> 4, 16)).append(Character.forDigit(i & 15, 16));
            expected.append((char) i);
        }
        assertEquals(expected.toString(), URLEncodedUtil.decode(query.toString(), StandardCharsets.ISO_8859_1).get("q"));
        assertEquals(expected.toString(), URLEncodedUtil.decodeLenient(query.toString(), StandardCharsets.ISO_8859_1).get("q"));
        assertEquals(" A+ ", URLEncodedUtil.decode("q=+%00%41%00%2B+", StandardCharsets.UTF_16BE).get("q"));
    }

    @Test
    public void longEscapedValuesDoNotRequireACopyOfTheEncodedField() {
        final java.lang.management.ThreadMXBean bean = java.lang.management.ManagementFactory.getThreadMXBean();
        if (!(bean instanceof com.sun.management.ThreadMXBean allocations) || !allocations.isThreadAllocatedMemorySupported()
                || !allocations.isThreadAllocatedMemoryEnabled()) {
            return;
        }

        final int count = 256 * 1024;
        final String query = "q=" + "%41".repeat(count);
        URLEncodedUtil.decode(query);
        final long start = allocations.getCurrentThreadAllocatedBytes();
        final String result = URLEncodedUtil.decode(query).get("q");
        final long bytes = allocations.getCurrentThreadAllocatedBytes() - start;
        assertEquals("A".repeat(count), result);
        // Even with compact strings disabled, a builder and decoded result fit within this bound.
        assertTrue(bytes < 5L * count, () -> "Decoding " + count + " escaped ASCII characters allocated " + bytes + " bytes");
    }

    @Test
    public void appendAfterQuestionMarkInsideQueryValue() {
        assertEquals("/search?q=?&page=2#top", URLEncodedUtil.encode("/search?q=?#top", Map.of("page", 2)));
        assertEquals("/search?page=2#top", URLEncodedUtil.encode("/search?#top", Map.of("page", 2)));
        assertEquals("/search?q=1&page=2", URLEncodedUtil.encode("/search?q=1&", Map.of("page", 2)));
    }

    @Data
    public static class User {
        private String name;
        private int age;
        private String email;

    }

    @Data
    public static class Product {
        private String productName;
        private double price;
    }

    @Data
    public static class TestBean {
        private String name;
        private int age;
        private boolean active;
        private String[] tags;
    }

    @Data
    public static class NullableBean {
        private String value;
    }

    @Test
    public void testEncode_stringWithoutEquals() {
        String result = URLEncodedUtil.encode("test");
        assertEquals("test", result);
    }

    @Test
    public void testEncodeUrl_withExistingQueryAndFragment() {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("page", 2);

        String result = URLEncodedUtil.encode("http://search.example.com?q=java#section", params);
        assertEquals("http://search.example.com?q=java&page=2#section", result);
    }

    @Test
    public void testEncodeUrlDoesNotAppendSeparatorForBeanWithNoEncodedProperties() {
        final NullableBean bean = new NullableBean();

        assertEquals("https://example.test/path#fragment", URLEncodedUtil.encode("https://example.test/path#fragment", bean));
        assertEquals("https://example.test/path?a=1#fragment", URLEncodedUtil.encode("https://example.test/path?a=1#fragment", bean));
        assertEquals("https://example.test/path?", URLEncodedUtil.encode("https://example.test/path?", bean));
        assertEquals("https://example.test/path?a=1&", URLEncodedUtil.encode("https://example.test/path?a=1&", bean));
    }

    @Test
    public void testEncode_rejectsInvalidParameterNames() {
        final Map<Object, Object> nonStringKey = new LinkedHashMap<>();
        nonStringKey.put(1, "value");
        assertThrows(ClassCastException.class, () -> URLEncodedUtil.encode(nonStringKey));
        assertThrows(ClassCastException.class, () -> URLEncodedUtil.encode(new Object[] { 1, "value" }));

        final Map<Object, Object> nullKey = new LinkedHashMap<>();
        nullKey.put(null, "value");
        assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.encode(nullKey));
        assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.encode(new Object[] { null, "value" }));
    }

    @Test
    public void testEncodeWithSpecificCharset() {
        Map<String, Object> params = new HashMap<>();
        params.put("name", "中文");

        String result = URLEncodedUtil.encode(params, StandardCharsets.UTF_8);
        Assertions.assertEquals("name=%E4%B8%AD%E6%96%87", result);

        params.clear();
        params.put("name", "café");
        result = URLEncodedUtil.encode(params, StandardCharsets.ISO_8859_1);
        Assertions.assertTrue(result.startsWith("name="));
    }

    @Test
    public void testEncodeWithUrlAndCharset() {
        Map<String, Object> params = new HashMap<>();
        params.put("name", "中文");

        String result = URLEncodedUtil.encode("http://example.com", params, StandardCharsets.UTF_8);
        Assertions.assertEquals("http://example.com?name=%E4%B8%AD%E6%96%87", result);
    }

    @Test
    public void testFormat() {
        Account account = createAccount(Account.class);
        AccountContact contact = createAccountContact(AccountContact.class);
        account.setContact(contact);

        String query = URLEncodedUtil.encode(account);
        assertFalse(query.isEmpty());

        Account account2 = URLEncodedUtil.decode(query, Account.class);
        assertNotNull(account2);

        query = URLEncodedUtil.encode(Beans.beanToMap(account));
        assertFalse(query.isEmpty());

        account2 = URLEncodedUtil.decode(query, Account.class);
        assertNotNull(account2);
    }

    @Test
    public void testEncodeObject_nullWithCharset() {
        String result = URLEncodedUtil.encode((Map) null, StandardCharsets.UTF_8);
        assertEquals("", result);
    }

    @Test
    public void testEncodeObject_nullCharset() {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("name", "test");

        String result = URLEncodedUtil.encode(params, (Charset) null);
        assertTrue(result.contains("name=test"));
    }

    @Test
    public void testEncodeObject_namingPolicyNoChange() {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("firstName", "John");

        String result = URLEncodedUtil.encode(params, StandardCharsets.UTF_8, NamingPolicy.NO_CHANGE);
        assertTrue(result.contains("firstName=John"));
    }

    @Test
    public void testEncodeObject_nullNamingPolicy() {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("name", "test");

        String result = URLEncodedUtil.encode(params, StandardCharsets.UTF_8, (NamingPolicy) null);
        assertTrue(result.contains("name=test"));
    }

    @Test
    public void testEncodeUrl_nullParamsWithNamingPolicy() {
        String result = URLEncodedUtil.encode("http://example.com", null, StandardCharsets.UTF_8, NamingPolicy.CAMEL_CASE);
        assertEquals("http://example.com", result);
    }

    @Test
    public void testEncode_emptyValue() {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("key", "");

        String result = URLEncodedUtil.encode(params);
        assertEquals("key=", result);
    }

    @Test
    public void testEncodeBean_nullProperties() {
        User user = new User();
        String result = URLEncodedUtil.encode(user);
        assertNotNull(result);
    }

    @Test
    public void testEncodeWithDefaultCharset() {
        String result = URLEncodedUtil.encode(null);
        Assertions.assertEquals("", result);

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("key1", "value1");
        params.put("key2", "value2");
        result = URLEncodedUtil.encode(params);
        Assertions.assertEquals("key1=value1&key2=value2", result);

        params.clear();
        params.put("name", "hello world");
        result = URLEncodedUtil.encode(params);
        Assertions.assertEquals("name=hello+world", result);

        params.clear();
        params.put("first_name", "Ada");
        result = URLEncodedUtil.encode(params);
        Assertions.assertEquals("first_name=Ada", result);
        Assertions.assertEquals("first_name=Ada", URLEncodedUtil.encode(params, StandardCharsets.UTF_8));

        params.clear();
        params.put("special", "!@#$%");
        result = URLEncodedUtil.encode(params);
        Assertions.assertEquals("special=%21%40%23%24%25", result);

        TestBean bean = new TestBean();
        bean.setName("John");
        bean.setAge(30);
        bean.setActive(true);
        result = URLEncodedUtil.encode(bean);
        Assertions.assertTrue(result.contains("name=John"));
        Assertions.assertTrue(result.contains("age=30"));
        Assertions.assertTrue(result.contains("active=true"));

        Object[] arrayParams = new Object[] { "key1", "value1", "key2", "value2" };
        result = URLEncodedUtil.encode(arrayParams);
        Assertions.assertEquals("key1=value1&key2=value2", result);

        result = URLEncodedUtil.encode("key1=value1&key2=value2");
        Assertions.assertEquals("key1=value1&key2=value2", result);

        result = URLEncodedUtil.encode("simpletext");
        Assertions.assertEquals("simpletext", result);

        result = URLEncodedUtil.encode(12345);
        Assertions.assertEquals("12345", result);
    }

    @Test
    public void testEncodeWithNamingPolicy() {
        TestBean bean = new TestBean();
        bean.setName("John");
        bean.setAge(30);

        String result = URLEncodedUtil.encode(bean, StandardCharsets.UTF_8, NamingPolicy.CAMEL_CASE);
        Assertions.assertTrue(result.contains("name=John"));

        result = URLEncodedUtil.encode(bean, StandardCharsets.UTF_8, NamingPolicy.NO_CHANGE);
        Assertions.assertTrue(result.contains("name=John"));
    }

    @Test
    public void testEncodeWithUrl() {
        String result = URLEncodedUtil.encode("http://example.com", (Object) null);
        Assertions.assertEquals("http://example.com", result);

        result = URLEncodedUtil.encode("http://example.com", new HashMap<>());
        Assertions.assertEquals("http://example.com", result);

        Map<String, Object> params = new HashMap<>();
        params.put("key", "value");
        result = URLEncodedUtil.encode("http://example.com", params);
        Assertions.assertEquals("http://example.com?key=value", result);

        Map<String, Object> ordered = new LinkedHashMap<>();
        ordered.put("q", "java url encoding");
        ordered.put("page", 1);
        Assertions.assertEquals("http://search.example.com?q=java+url+encoding&page=1", URLEncodedUtil.encode("http://search.example.com", ordered));

        params.put("key2", "value2");
        result = URLEncodedUtil.encode("http://example.com", params);
        Assertions.assertTrue(result.startsWith("http://example.com?"));
        Assertions.assertTrue(result.contains("key=value"));
        Assertions.assertTrue(result.contains("key2=value2"));
    }

    @Test
    public void testEncodeWithUrlCharsetAndNamingPolicy() {
        TestBean bean = new TestBean();
        bean.setName("John");

        String result = URLEncodedUtil.encode("http://example.com", bean, StandardCharsets.UTF_8, NamingPolicy.CAMEL_CASE);
        Assertions.assertTrue(result.startsWith("http://example.com?"));
        Assertions.assertTrue(result.contains("name=John"));
    }

    @Test
    public void testSpecialCases() {
        Map<String, Object> params = new HashMap<>();
        params.put("key1", null);
        params.put("key2", "value2");
        String result = URLEncodedUtil.encode(params);
        Assertions.assertFalse(result.contains("key1="));
        Assertions.assertTrue(result.contains("key1"));
        Assertions.assertTrue(result.contains("key2=value2"));

        // A null value round-trips as a valueless token, not the literal string "null".
        final Map<String, String> decodedParams = URLEncodedUtil.decode(result);
        Assertions.assertTrue(decodedParams.containsKey("key1"));
        Assertions.assertNull(decodedParams.get("key1"));

        Assertions.assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.decode("key=%2"));
        Assertions.assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.decode("key=%ZZ"));
        Assertions.assertEquals("%2", URLEncodedUtil.decodeLenient("key=%2").get("key"));
        Assertions.assertEquals("%ZZ", URLEncodedUtil.decodeLenient("key=%ZZ").get("key"));

        Map<String, String> decoded = URLEncodedUtil.decode("a=1&b=2;c=3&d=4");
        Assertions.assertEquals(4, decoded.size());

        decoded = URLEncodedUtil.decode("  key  =  value  ");
        Assertions.assertEquals("  value  ", decoded.get("  key  "));

        final ListMultimap<String, String> decodedMultimap = URLEncodedUtil.decodeToMultimap("  key  =  value  &  key  = second ");
        Assertions.assertEquals(Arrays.asList("  value  ", " second "), decodedMultimap.get("  key  "));

        final NullableBean decodedBean = URLEncodedUtil.decode("value=  text  ", NullableBean.class);
        Assertions.assertEquals("  text  ", decodedBean.getValue());
    }

    @Test
    public void testEncodeDecodeRoundTrip_MultiByteCharsets() {
        // Every byte of a non-safe character must be percent-escaped so decode(encode(v, cs), cs)
        // round-trips for multi-byte and stateful charsets (UTF-16, ISO-2022-JP, ...).
        for (final String charsetName : new String[] { "UTF-16", "ISO-2022-JP", "UTF-8" }) {
            final Charset charset = Charset.forName(charsetName);
            final Map<String, Object> params = new LinkedHashMap<>();
            params.put("k", "abc");
            params.put("text", "a b&c");

            if (charsetName.equals("ISO-2022-JP")) {
                params.put("stateful", "日本a語");
            }

            final String encoded = URLEncodedUtil.encode(params, charset);
            final Map<String, String> decoded = URLEncodedUtil.decode(encoded, charset);

            Assertions.assertEquals("abc", decoded.get("k"), charsetName);
            Assertions.assertEquals("a b&c", decoded.get("text"), charsetName);

            if (charsetName.equals("ISO-2022-JP")) {
                Assertions.assertEquals("日本a語", decoded.get("stateful"), charsetName);
            }
        }

        // UTF-16 specifically used to split a character's bytes across the literal/escape boundary.
        final Map<String, Object> params = new LinkedHashMap<>();
        params.put("k", "abc");
        Assertions.assertEquals("abc", URLEncodedUtil.decode(URLEncodedUtil.encode(params, StandardCharsets.UTF_16), StandardCharsets.UTF_16).get("k"));
    }

    @Test
    public void testEncodeRejectsLossyCharsetConversion() {
        final Map<String, Object> params = new LinkedHashMap<>();
        params.put("value", "é");

        final IllegalArgumentException unmappable = assertThrows(IllegalArgumentException.class,
                () -> URLEncodedUtil.encode(params, StandardCharsets.US_ASCII));
        assertTrue(unmappable.getMessage().contains("US-ASCII"));

        params.put("value", "\uD800");
        final IllegalArgumentException malformed = assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.encode(params, StandardCharsets.UTF_8));
        assertTrue(malformed.getMessage().contains("UTF-8"));
    }

    @Test
    public void testEncodeUrlWithParameters_WithNamingPolicy() {
        Map<String, Object> params = new java.util.LinkedHashMap<>();
        params.put("name", "Alice");
        params.put("age", 25);
        String result = URLEncodedUtil.encode("http://example.com", params, StandardCharsets.UTF_8, NamingPolicy.NO_CHANGE);
        Assertions.assertTrue(result.startsWith("http://example.com?"));
        Assertions.assertTrue(result.contains("name=Alice"));
        Assertions.assertTrue(result.contains("age=25"));
    }

    @Test
    public void testEncodeUrlWithParameters_NullParams() {
        String url = "http://example.com";
        String result = URLEncodedUtil.encode(url, null, StandardCharsets.UTF_8, NamingPolicy.NO_CHANGE);
        Assertions.assertEquals(url, result);
    }

    @Test
    public void testEncodeUrlWithParameters_EmptyMap() {
        String url = "http://example.com";
        Map<String, Object> params = new HashMap<>();
        String result = URLEncodedUtil.encode(url, params, StandardCharsets.UTF_8, NamingPolicy.NO_CHANGE);
        Assertions.assertEquals(url, result);
    }

    @Test
    public void testEncodeUrlWithFragment() {
        Map<String, Object> params = new java.util.LinkedHashMap<>();
        params.put("key", "val");
        String result = URLEncodedUtil.encode("http://example.com/page#section", params, StandardCharsets.UTF_8, NamingPolicy.NO_CHANGE);
        Assertions.assertTrue(result.contains("key=val"));
        Assertions.assertTrue(result.endsWith("#section"));
    }

    @Test
    public void testEncodeUrlWithExistingQueryString() {
        Map<String, Object> params = new java.util.LinkedHashMap<>();
        params.put("b", "2");
        String result = URLEncodedUtil.encode("http://example.com?a=1", params, StandardCharsets.UTF_8, NamingPolicy.NO_CHANGE);
        Assertions.assertTrue(result.contains("a=1"));
        Assertions.assertTrue(result.contains("b=2"));
    }

    @Test
    public void testEncodeToAppendable_writer() throws IOException {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("name", "test");

        StringWriter writer = new StringWriter();
        URLEncodedUtil.encode(params, writer);

        assertEquals("name=test", writer.toString());
    }

    @Test
    public void testEncodeToAppendableWithCharset_null() throws IOException {
        StringBuilder sb = new StringBuilder();
        URLEncodedUtil.encode(null, StandardCharsets.UTF_8, sb);
        assertEquals("", sb.toString());
    }

    @Test
    public void testEncodeToAppendableWithCharsetAndNamingPolicy_null() throws IOException {
        StringBuilder sb = new StringBuilder();
        URLEncodedUtil.encode(null, StandardCharsets.UTF_8, NamingPolicy.CAMEL_CASE, sb);
        assertEquals("", sb.toString());
    }

    @Test
    public void testEncodeToAppendableWithCharsetAndNamingPolicy_emptyMap() throws IOException {
        StringBuilder sb = new StringBuilder();
        URLEncodedUtil.encode(new HashMap<>(), StandardCharsets.UTF_8, NamingPolicy.CAMEL_CASE, sb);
        assertEquals("", sb.toString());
    }

    @Test
    public void testRequiredEncodingTargetsAreValidatedForEmptyInput() {
        assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.encode(null, StandardCharsets.UTF_8, NamingPolicy.NO_CHANGE, null));
        assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.encode((String) null, null, StandardCharsets.UTF_8, NamingPolicy.NO_CHANGE));
    }

    @Test
    public void testEncodeToAppendable() throws IOException {
        StringBuilder sb = new StringBuilder();
        Map<String, Object> params = new HashMap<>();
        params.put("key", "value");

        URLEncodedUtil.encode(params, sb);
        Assertions.assertEquals("key=value", sb.toString());

        sb = new StringBuilder();
        URLEncodedUtil.encode((Object) null, sb);
        Assertions.assertEquals("", sb.toString());
    }

    @Test
    public void testEncodeToAppendableWithCharset() throws IOException {
        StringBuilder sb = new StringBuilder();
        Map<String, Object> params = new HashMap<>();
        params.put("name", "中文");

        URLEncodedUtil.encode(params, StandardCharsets.UTF_8, sb);
        Assertions.assertEquals("name=%E4%B8%AD%E6%96%87", sb.toString());
    }

    @Test
    public void testEncodeToAppendableWithCharsetAndNamingPolicy() throws IOException {
        StringBuilder sb = new StringBuilder();
        TestBean bean = new TestBean();
        bean.setName("John");
        bean.setAge(30);

        URLEncodedUtil.encode(bean, StandardCharsets.UTF_8, NamingPolicy.CAMEL_CASE, sb);
        String result = sb.toString();
        Assertions.assertTrue(result.contains("name=John"));
        Assertions.assertTrue(result.contains("age=30"));

        sb = new StringBuilder();
        URLEncodedUtil.encode(bean, StandardCharsets.UTF_8, null, sb);
        result = sb.toString();
        Assertions.assertTrue(result.contains("name=John"));

        StringBuilder sb2 = new StringBuilder();
        Object[] oddArray = new Object[] { "key1", "value1", "key2" };
        Assertions.assertThrows(IllegalArgumentException.class, () -> {
            URLEncodedUtil.encode(oddArray, StandardCharsets.UTF_8, NamingPolicy.NO_CHANGE, sb2);
        });
    }

    @Test
    public void testEncodeObjectWithNamingPolicyToAppendable() throws IOException {
        StringBuilder sb = new StringBuilder();
        User user = new User();
        user.setName("Bob");
        user.setAge(30);
        URLEncodedUtil.encode(user, StandardCharsets.UTF_8, NamingPolicy.CAMEL_CASE, sb);
        String result = sb.toString();
        Assertions.assertTrue(result.contains("name=Bob"));
        Assertions.assertTrue(result.contains("age=30"));
    }

    @Test
    public void testEncUserInfo() throws IOException {
        StringBuilder sb = new StringBuilder();
        URLEncodedUtil.encUserInfo("user:pass@host", StandardCharsets.UTF_8, sb);
        String encoded = sb.toString();
        Assertions.assertNotNull(encoded);
        Assertions.assertFalse(encoded.contains("@"));
    }

    @Test
    public void testEncUserInfo_SpecialChars() throws IOException {
        StringBuilder sb = new StringBuilder();
        URLEncodedUtil.encUserInfo("hello world", StandardCharsets.UTF_8, sb);
        Assertions.assertFalse(sb.toString().contains(" "));
    }

    @Test
    public void testEncUric() throws IOException {
        StringBuilder sb = new StringBuilder();
        URLEncodedUtil.encUric("path?query=val&other=1", StandardCharsets.UTF_8, sb);
        String encoded = sb.toString();
        Assertions.assertNotNull(encoded);
    }

    @Test
    public void testEncPath() throws IOException {
        StringBuilder sb = new StringBuilder();
        URLEncodedUtil.encPath("/path/to/resource", StandardCharsets.UTF_8, sb);
        String encoded = sb.toString();
        Assertions.assertNotNull(encoded);
        Assertions.assertTrue(encoded.contains("path"));
    }

    @Test
    public void testComponentEncodersRejectNullCharset() {
        assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.encUserInfo("", null, new StringBuilder()));
        assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.encUric("safe", null, new StringBuilder()));
        assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.encPath(null, null, new StringBuilder()));
    }

    @Test
    public void testConvertToBean_account() {
        Account account = createAccount(Account.class);
        Map<String, Object> props = Beans.beanToMap(account);
        Map<String, String[]> parameters = new HashMap<>();

        for (String propName : props.keySet()) {
            parameters.put(propName, CommonUtil.asArray(CommonUtil.stringOf(props.get(propName))));
        }

        Account account2 = URLEncodedUtil.convertToBean(parameters, Account.class);

        assertEquals(account, account2);
    }

    @Test
    public void testDecode_duplicateKeysKeepLast() {
        Map<String, String> result = URLEncodedUtil.decode("color=red&color=blue");
        assertEquals("blue", result.get("color"));
    }

    @Test
    public void testDecodeToProduct_withCharset() {
        Product product = URLEncodedUtil.decode("productName=%E4%B8%AD%E6%96%87&price=100", StandardCharsets.UTF_8, Product.class);
        assertEquals("中文", product.getProductName());
        assertEquals(100.0, product.getPrice(), 0.001);

        product = URLEncodedUtil.decode("productName=Laptop&price=999.99", StandardCharsets.UTF_8, Product.class);
        assertEquals("Laptop", product.getProductName());
        assertEquals(999.99, product.getPrice(), 0.001);
    }

    @Test
    public void testDecodeWithSpecificCharset() {
        Charset utf8 = StandardCharsets.UTF_8;

        Map<String, String> result = URLEncodedUtil.decode("key=value", utf8);
        Assertions.assertEquals("value", result.get("key"));

        result = URLEncodedUtil.decode("name=%E4%B8%AD%E6%96%87", utf8);
        Assertions.assertEquals("中文", result.get("name"));

        Charset iso = StandardCharsets.ISO_8859_1;
        result = URLEncodedUtil.decode("key=caf%E9", iso);
        Assertions.assertEquals("café", result.get("key"));
    }

    @Test
    public void testDecodeWithMapSupplier() {
        Supplier<HashMap<String, String>> hashMapSupplier = HashMap::new;

        HashMap<String, String> result = URLEncodedUtil.decode("key1=value1&key2=value2", StandardCharsets.UTF_8, hashMapSupplier);

        Assertions.assertTrue(result instanceof HashMap);
        Assertions.assertEquals(2, result.size());
        Assertions.assertEquals("value1", result.get("key1"));
        Assertions.assertEquals("value2", result.get("key2"));

        Supplier<LinkedHashMap<String, String>> linkedMapSupplier = LinkedHashMap::new;
        LinkedHashMap<String, String> linkedResult = URLEncodedUtil.decode("a=1&b=2&c=3", StandardCharsets.UTF_8, linkedMapSupplier);

        Assertions.assertTrue(linkedResult instanceof LinkedHashMap);
        Assertions.assertEquals(3, linkedResult.size());
    }

    @Test
    public void testDecodeMapSupplierValidationIsEager() {
        assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.decode(null, StandardCharsets.UTF_8, (Supplier<Map<String, String>>) null));
        assertThrows(NullPointerException.class, () -> URLEncodedUtil.decode(null, StandardCharsets.UTF_8, () -> null));
    }

    @Test
    public void testDecodeToBeanWithSpecificCharset() {
        TestBean bean = URLEncodedUtil.decode("name=%E4%B8%AD%E6%96%87&age=25", StandardCharsets.UTF_8, TestBean.class);

        Assertions.assertEquals("中文", bean.getName());
        Assertions.assertEquals(25, bean.getAge());
    }

    @Test
    public void testDecodeToMap() {
        Map<String, String> map = URLEncodedUtil.decode("key1=value1&key2=value2", StandardCharsets.UTF_8, Map.class);

        Assertions.assertEquals(2, map.size());
        Assertions.assertEquals("value1", map.get("key1"));
        Assertions.assertEquals("value2", map.get("key2"));
    }

    @Test
    public void testDecodeToMap_WithCharset() {
        Map<String, String> result = URLEncodedUtil.decode("key=hello+world", StandardCharsets.UTF_8, java.util.LinkedHashMap.class);
        Assertions.assertEquals("hello world", result.get("key"));
    }

    @Test
    public void testDecode_emptyValue() {
        Map<String, String> result = URLEncodedUtil.decode("name=John&age=");
        assertEquals("John", result.get("name"));
        assertEquals("", result.get("age"));
    }

    @Test
    public void testDecode_nullWithCharset() {
        Map<String, String> result = URLEncodedUtil.decode(null, StandardCharsets.UTF_8);
        assertNotNull(result);
        assertTrue(result.isEmpty());
    }

    @Test
    public void testDecode_nullCharset() {
        Charset nullCharset = null;
        Map<String, String> result = URLEncodedUtil.decode("name=test", nullCharset);
        assertEquals("test", result.get("name"));
    }

    @Test
    public void testDecodeWithMapSupplier_treeMap() {
        TreeMap<String, String> result = URLEncodedUtil.decode("b=2&a=1", StandardCharsets.UTF_8, TreeMap::new);
        assertNotNull(result);
        assertTrue(result instanceof TreeMap);
        assertEquals("1", result.get("a"));
        assertEquals("2", result.get("b"));
        assertEquals("a", result.firstKey());
    }

    @Test
    public void testDecodeWithMapSupplier_empty() {
        HashMap<String, String> result = URLEncodedUtil.decode("", StandardCharsets.UTF_8, HashMap::new);
        assertNotNull(result);
        assertTrue(result.isEmpty());
    }

    @Test
    public void testDecodeToUser_nullQuery() {
        User user = URLEncodedUtil.decode(null, User.class);
        assertNotNull(user);
    }

    @Test
    public void testDecodeToClass_nullTargetType() {
        assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.decode("name=John", (Class<User>) null));
    }

    @Test
    public void testDecodeToMap_withoutCharset() {
        @SuppressWarnings("unchecked")
        Map<String, String> result = URLEncodedUtil.decode("name=John&age=30", LinkedHashMap.class);
        assertNotNull(result);
        assertEquals("John", result.get("name"));
        assertEquals("30", result.get("age"));
    }

    @Test
    public void testDecodeToUser_nullQueryWithCharset() {
        User user = URLEncodedUtil.decode(null, StandardCharsets.UTF_8, User.class);
        assertNotNull(user);
    }

    @Test
    public void testConvertToBean_multipleValues() {
        Map<String, String[]> params = new HashMap<>();
        params.put("name", new String[] { "Bob", "Bobby" });
        params.put("age", new String[] { "30" });

        User user = URLEncodedUtil.convertToBean(params, User.class);
        assertNotNull(user);
        assertEquals("Bob, Bobby", user.getName());
        assertEquals(30, user.getAge());
    }

    @Test
    public void testConvertToBean_nullTargetType() {
        assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.convertToBean(new HashMap<>(), null));
    }

    @Test
    public void testDecodeWithDefaultCharset() {
        Map<String, String> result = URLEncodedUtil.decode("");
        Assertions.assertTrue(result.isEmpty());

        result = URLEncodedUtil.decode(null);
        Assertions.assertTrue(result.isEmpty());

        result = URLEncodedUtil.decode("key=value");
        Assertions.assertEquals(1, result.size());
        Assertions.assertEquals("value", result.get("key"));

        result = URLEncodedUtil.decode("key1=value1&key2=value2");
        Assertions.assertEquals(2, result.size());
        Assertions.assertEquals("value1", result.get("key1"));
        Assertions.assertEquals("value2", result.get("key2"));

        result = URLEncodedUtil.decode("key1=value1;key2=value2");
        Assertions.assertEquals(2, result.size());
        Assertions.assertEquals("value1", result.get("key1"));
        Assertions.assertEquals("value2", result.get("key2"));

        result = URLEncodedUtil.decode("key1&key2=value2");
        Assertions.assertEquals(2, result.size());
        Assertions.assertNull(result.get("key1"));
        Assertions.assertEquals("value2", result.get("key2"));

        result = URLEncodedUtil.decode("key=hello+world");
        Assertions.assertEquals("hello world", result.get("key"));

        result = URLEncodedUtil.decode("key=hello%20world");
        Assertions.assertEquals("hello world", result.get("key"));

        result = URLEncodedUtil.decode("key=%21%40%23%24%25");
        Assertions.assertEquals("!@#$%", result.get("key"));

        result = URLEncodedUtil.decode("name=John+Doe&age=30");
        Assertions.assertEquals("John Doe", result.get("name"));
        Assertions.assertEquals("30", result.get("age"));

        result = URLEncodedUtil.decode("name=John%20Doe&email=john%40example.com");
        Assertions.assertEquals("John Doe", result.get("name"));
        Assertions.assertEquals("john@example.com", result.get("email"));

        result = URLEncodedUtil.decode("key=%21%40%23%24%25%5E%26*");
        Assertions.assertEquals("!@#$%^&*", result.get("key"));

        result = URLEncodedUtil.decode("a=+x+&b=%20x%20&c= x ");
        Assertions.assertEquals(" x ", result.get("a"));
        Assertions.assertEquals(" x ", result.get("b"));
        Assertions.assertEquals(" x ", result.get("c"));
    }

    @Test
    public void testDecodeToBeanWithDefaultCharset() {
        TestBean bean = URLEncodedUtil.decode("name=John&age=30&active=true", TestBean.class);

        Assertions.assertEquals("John", bean.getName());
        Assertions.assertEquals(30, bean.getAge());
        Assertions.assertTrue(bean.isActive());

        bean = URLEncodedUtil.decode("", TestBean.class);
        Assertions.assertNotNull(bean);

        bean = URLEncodedUtil.decode("name=Jane&age=", TestBean.class);
        Assertions.assertEquals("Jane", bean.getName());
        Assertions.assertEquals(0, bean.getAge());
    }

    @Test
    public void testDecodeToBean_WithCharset() {
        User user = URLEncodedUtil.decode("name=Alice&age=30&email=a%40b.com", StandardCharsets.UTF_8, User.class);
        Assertions.assertNotNull(user);
        Assertions.assertEquals("Alice", user.getName());
        Assertions.assertEquals(30, user.getAge());
        Assertions.assertEquals("a@b.com", user.getEmail());
    }

    @Test
    public void testDecodeToBean_EmptyQuery() {
        User user = URLEncodedUtil.decode("", StandardCharsets.UTF_8, User.class);
        Assertions.assertNotNull(user);
    }

    @Test
    public void testDecodeToMultimapWithSpecificCharset() {
        ListMultimap<String, String> result = URLEncodedUtil.decodeToMultimap("name=%E4%B8%AD%E6%96%87&name=test", StandardCharsets.UTF_8);

        Assertions.assertEquals(2, result.get("name").size());
        Assertions.assertEquals("中文", result.get("name").get(0));
        Assertions.assertEquals("test", result.get("name").get(1));
    }

    @Test
    public void testDecodeToMultimapWithDefaultCharset() {
        ListMultimap<String, String> result = URLEncodedUtil.decodeToMultimap("");
        Assertions.assertTrue(result.isEmpty());

        result = URLEncodedUtil.decodeToMultimap(null);
        Assertions.assertTrue(result.isEmpty());

        result = URLEncodedUtil.decodeToMultimap("key=value");
        Assertions.assertEquals(1, result.totalValueCount());
        Assertions.assertEquals("value", result.get("key").get(0));

        result = URLEncodedUtil.decodeToMultimap("key=value1&key=value2&key=value3");
        Assertions.assertEquals(3, result.get("key").size());
        Assertions.assertEquals("value1", result.get("key").get(0));
        Assertions.assertEquals("value2", result.get("key").get(1));
        Assertions.assertEquals("value3", result.get("key").get(2));

        result = URLEncodedUtil.decodeToMultimap("a=1&b=2&a=3");
        Assertions.assertEquals(2, result.get("a").size());
        Assertions.assertEquals(1, result.get("b").size());

        result = URLEncodedUtil.decodeToMultimap("color=red&color=blue&size=L");
        Assertions.assertEquals(2, result.get("color").size());
        Assertions.assertTrue(result.get("color").contains("red"));
        Assertions.assertTrue(result.get("color").contains("blue"));
        Assertions.assertEquals(1, result.get("size").size());
        Assertions.assertEquals("L", result.get("size").get(0));
    }

    @Test
    public void testDecodeToMultimap_WithDuplicateKeys() {
        ListMultimap<String, String> result = URLEncodedUtil.decodeToMultimap("tag=java&tag=url", StandardCharsets.UTF_8);
        Assertions.assertNotNull(result);
        Assertions.assertEquals(2, result.get("tag").size());
        Assertions.assertTrue(result.get("tag").contains("java"));
        Assertions.assertTrue(result.get("tag").contains("url"));
    }

    @Test
    public void testDecodeToMultimap_Empty() {
        ListMultimap<String, String> result = URLEncodedUtil.decodeToMultimap("", StandardCharsets.UTF_8);
        Assertions.assertNotNull(result);
        Assertions.assertTrue(result.isEmpty());
    }

    @Test
    public void testDecodeToMultimap_NullQuery() {
        ListMultimap<String, String> result = URLEncodedUtil.decodeToMultimap(null, StandardCharsets.UTF_8);
        Assertions.assertNotNull(result);
        Assertions.assertTrue(result.isEmpty());
    }

    @Test
    public void testParameters2Bean() {
        Map<String, String[]> parameters = new HashMap<>();
        parameters.put("name", new String[] { "John" });
        parameters.put("age", new String[] { "30" });
        parameters.put("active", new String[] { "true" });

        TestBean bean = URLEncodedUtil.convertToBean(parameters, TestBean.class);

        Assertions.assertEquals("John", bean.getName());
        Assertions.assertEquals(30, bean.getAge());
        Assertions.assertTrue(bean.isActive());

        parameters.put("tags", new String[] { "reading", "swimming", "coding" });
        bean = URLEncodedUtil.convertToBean(parameters, TestBean.class);
        Assertions.assertNotNull(bean);

        bean = URLEncodedUtil.convertToBean(new HashMap<>(), TestBean.class);
        Assertions.assertNotNull(bean);

        bean = URLEncodedUtil.convertToBean(null, TestBean.class);
        Assertions.assertNotNull(bean);

        parameters.clear();
        parameters.put("name", new String[] { "" });
        bean = URLEncodedUtil.convertToBean(parameters, TestBean.class);
        Assertions.assertNull(bean.getName());

        parameters.clear();
        parameters.put("tags", new String[] { "tag1", "tag2", "tag3" });
        bean = URLEncodedUtil.convertToBean(parameters, TestBean.class);
        Assertions.assertArrayEquals(new String[] { "tag1", "tag2", "tag3" }, bean.getTags());
    }

    @Test
    public void testConvertToBean_WithParameters() {
        Map<String, String[]> params = new HashMap<>();
        params.put("name", new String[] { "Charlie" });
        params.put("age", new String[] { "25" });
        User user = URLEncodedUtil.convertToBean(params, User.class);
        Assertions.assertNotNull(user);
        Assertions.assertEquals("Charlie", user.getName());
        Assertions.assertEquals(25, user.getAge());
    }

    @Test
    public void testConvertToBean_EmptyParams() {
        User user = URLEncodedUtil.convertToBean(null, User.class);
        Assertions.assertNotNull(user);
    }

    @Test
    public void testConvertToBean_EmptyStringValues() {
        Map<String, String[]> params = new HashMap<>();
        params.put("name", new String[] { "" });
        User user = URLEncodedUtil.convertToBean(params, User.class);
        Assertions.assertNotNull(user);
        Assertions.assertNull(user.getName()); // empty string -> default value
    }

    @Test
    public void testConstants() {
        Assertions.assertEquals('&', URLEncodedUtil.QP_SEP_A);
        Assertions.assertEquals(';', URLEncodedUtil.QP_SEP_S);
        Assertions.assertEquals("=", URLEncodedUtil.NAME_VALUE_SEPARATOR);
    }

    @Test
    public void testDecodeWithSurrogatePairAfterAsciiPrefix() {
        // Regression: in urlDecode the surrogate-pair peek used cb.charAt(cb.position())
        // which is RELATIVE on CharBuffer (= absolute index 2*position) and so missed the
        // low surrogate when the high surrogate was not at position 0. The non-ASCII chars
        // were then encoded as two lone surrogates, producing replacement bytes after
        // round-tripping through the charset.
        // Use 'q' as the parameter name so the value (with the emoji) is decoded literally.
        String emoji = new String(Character.toChars(0x1F600)); // grinning face: surrogate pair
        String value = "ab" + emoji + "cd";
        Map<String, String> decoded = URLEncodedUtil.decode("q=" + value);
        assertEquals(value, decoded.get("q"));
    }

    @Test
    public void testDecodeWithCharsetWhoseEncoderCanEmitMoreThanFourBytesPerCharacter() {
        Charset charset = Charset.forName("ISO-2022-JP");

        // The previous content.length() * 4 byte buffer overflows once several literal
        // characters are each encoded with ISO-2022-JP's shift sequences.
        assertEquals("あいうえお", URLEncodedUtil.decode("q=あいうえお", charset).get("q"));
    }

    @Test
    public void testDecodeRejectsMalformedPercentEscapeAndLenientModePreservesIt() {
        assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.decode("q=%雪x"));
        assertEquals("%雪x", URLEncodedUtil.decodeLenient("q=%雪x").get("q"));
    }

    @Test
    public void testDecodeUsesAsciiHexAndReportsMalformedEncodedBytes() {
        assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.decode("q=%１２"));
        assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.decode("q=%١٢"));
        assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.decode("q=%C3"));
        assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.decode("q=%ZZ"));
        assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.decode("q=%A"));

        assertEquals("%１２", URLEncodedUtil.decodeLenient("q=%１２").get("q"));
        assertEquals("%١٢", URLEncodedUtil.decodeLenient("q=%١٢").get("q"));
        assertEquals("�", URLEncodedUtil.decodeLenient("q=%C3").get("q"));
        assertEquals("%ZZ", URLEncodedUtil.decodeLenient("q=%ZZ").get("q"));
        assertEquals("%A", URLEncodedUtil.decodeLenient("q=%A").get("q"));
        assertEquals("ÿ", URLEncodedUtil.decode("q=%FF", StandardCharsets.ISO_8859_1).get("q"));
    }

    @Test
    public void testDecodeToMultimapStrictAndLenientPolicies() {
        assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.decodeToMultimap("q=%C3&q=ok"));

        final ListMultimap<String, String> result = URLEncodedUtil.decodeToMultimapLenient("q=%C3&q=ok");
        assertEquals(List.of("�", "ok"), result.get("q"));
    }

    // --- regression tests for 2026-06-10 deep-review fixes ---

    @Test
    public void testDecodeSkipsEmptyTokensBetweenSeparators() {
        // regression: consecutive separators produced an empty token that was decoded into a
        // bogus empty-string parameter name
        Map<String, String> decoded = URLEncodedUtil.decode("a=1&&b=2");

        assertEquals(2, decoded.size());
        assertEquals("1", decoded.get("a"));
        assertEquals("2", decoded.get("b"));
        org.junit.jupiter.api.Assertions.assertFalse(decoded.containsKey(""));

        // Only truly empty tokens are skipped. Whitespace is significant query data and remains a valueless name.
        decoded = URLEncodedUtil.decode("&a=1;; &;b=2&");
        assertEquals(3, decoded.size());
        assertEquals("1", decoded.get("a"));
        assertTrue(decoded.containsKey(" "));
        assertNull(decoded.get(" "));
        assertEquals("2", decoded.get("b"));

        final ListMultimap<String, String> decodedMultimap = URLEncodedUtil.decodeToMultimap("&a=1;; &;b=2&");
        assertEquals(Arrays.asList((String) null), decodedMultimap.get(" "));
        assertEquals(3, decodedMultimap.totalValueCount());
    }

    @Test
    public void testEncodeUrlWithPreEncodedQueryStringAppendsVerbatim() {
        // regression: a pre-built query string (documented as already URL-encoded) was split via
        // a map-based splitter (silently dropping duplicate names: a=1&a=2 -> a=2) and re-percent-
        // encoded (q=a%20b -> q=a%2520b)
        assertEquals("http://h/search?a=1&a=2", URLEncodedUtil.encode("http://h/search", "a=1&a=2"));
        assertEquals("http://h/s?q=a%20b", URLEncodedUtil.encode("http://h/s", "q=a%20b"));
        assertEquals("http://h/s?q=a+b", URLEncodedUtil.encode("http://h/s", "q=a+b"));
        assertEquals("http://h/s?x=1&q=2", URLEncodedUtil.encode("http://h/s?x=1", "q=2")); // existing query joined with &
    }

    @Test
    public void testEncodeStandaloneParameterStringAppendsVerbatim() {
        // A CharSequence containing '=' is a pre-built, already-encoded query string and is appended
        // verbatim - the same rule encode(String url, Object) applies. It used to be re-split into
        // name/value pairs and re-encoded here only, so the two overloads disagreed: encode("q=a%20b")
        // produced "q=a%2520b" while encode(url, "q=a%20b") produced "...?q=a%20b".
        assertEquals("q=a%20b", URLEncodedUtil.encode("q=a%20b"));
        assertEquals("a=1&a=2", URLEncodedUtil.encode("a=1&a=2"));
        assertEquals(" a = 1 & a = 2 & q = hello world ", URLEncodedUtil.encode(" a = 1 & a = 2 & q = hello world "));

        // The two overloads must agree on the same input.
        assertEquals("http://h/s?" + URLEncodedUtil.encode("q=a%20b"), URLEncodedUtil.encode("http://h/s", "q=a%20b"));

        // A CharSequence WITHOUT '=' is not a query string: it is encoded as a single form field.
        assertEquals("hello+world", URLEncodedUtil.encode("hello world"));

        final StringBuilder output = new StringBuilder();
        URLEncodedUtil.encode("a=1&a=2", StandardCharsets.UTF_8, NamingPolicy.NO_CHANGE, output);
        assertEquals("a=1&a=2", output.toString());
    }

    @Test
    public void testDecodeRejectsMapTargetTypesThatCannotBeInstantiated() {
        // Suppliers.ofMap silently substitutes a HashMap/TreeMap for these four, and the unchecked cast in
        // decode erases, so the caller used to get a bare ClassCastException thrown in its own frame.
        for (final Class<?> targetType : new Class<?>[] { ImmutableMap.class, ImmutableSortedMap.class, ImmutableNavigableMap.class,
                java.util.EnumMap.class }) {
            final String expected = "Cannot decode into " + targetType.getName() + ": no mutable instance of that type can be created";

            assertEquals(expected, assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.decode("a=1&b=2", targetType)).getMessage());
            assertEquals(expected, assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.decode("", targetType)).getMessage());
            assertEquals(expected,
                    assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.decode("a=1", StandardCharsets.UTF_8, targetType)).getMessage());
            assertEquals(expected, assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.decodeLenient("a=1", targetType)).getMessage());
            assertEquals(expected,
                    assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.decodeLenient("a=1", StandardCharsets.UTF_8, targetType)).getMessage());
        }

        // Map targets whose substitution still satisfies the request are untouched.
        assertEquals(LinkedHashMap.class, URLEncodedUtil.decode("a=1", Map.class).getClass());
        assertEquals(LinkedHashMap.class, URLEncodedUtil.decode("a=1", java.util.AbstractMap.class).getClass());
        assertEquals(LinkedHashMap.class, URLEncodedUtil.decode("a=1", LinkedHashMap.class).getClass());
        assertEquals(HashMap.class, URLEncodedUtil.decode("a=1", HashMap.class).getClass());
        assertEquals(TreeMap.class, URLEncodedUtil.decode("a=1", TreeMap.class).getClass());
        assertEquals(TreeMap.class, URLEncodedUtil.decode("a=1", java.util.SortedMap.class).getClass());
        assertEquals(TreeMap.class, URLEncodedUtil.decode("a=1", java.util.NavigableMap.class).getClass());
        assertEquals(java.util.concurrent.ConcurrentHashMap.class, URLEncodedUtil.decode("a=1", java.util.concurrent.ConcurrentMap.class).getClass());
        assertEquals(BiMap.class, URLEncodedUtil.decode("a=1", BiMap.class).getClass());
        assertEquals("1", URLEncodedUtil.decode("a=1", BiMap.class).get("a"));
    }

    @Test
    public void testDecodeValuelessTokenIntoNullHostileMapNamesTheCulprit() {
        // A token without '=' is documented to be stored with a null value; a null-hostile Map rejects that
        // with a message-less NPE, although the class contract promises descriptive NPE messages.
        assertEquals(
                "The Map created for this call (java.util.concurrent.ConcurrentHashMap) does not permit null values, but the query contains"
                        + " the valueless token \"flag\". Use a null-tolerant Map or decodeToMultimap(..).",
                assertThrows(NullPointerException.class, () -> URLEncodedUtil.decode("flag", java.util.concurrent.ConcurrentMap.class)).getMessage());

        assertEquals(
                "The Map created for this call (java.util.Hashtable) does not permit null values, but the query contains"
                        + " the valueless token \"debug\". Use a null-tolerant Map or decodeToMultimap(..).",
                assertThrows(NullPointerException.class, () -> URLEncodedUtil.decode("debug", java.util.Hashtable.class)).getMessage());

        assertEquals(
                "The Map created for this call (java.util.concurrent.ConcurrentSkipListMap) does not permit null values, but the query contains"
                        + " the valueless token \"verbose\". Use a null-tolerant Map or decodeToMultimap(..).",
                assertThrows(NullPointerException.class, () -> URLEncodedUtil.decode("a=1&verbose&b=2", java.util.concurrent.ConcurrentNavigableMap.class))
                        .getMessage());

        // the Supplier entry points and both lenient families reach the same guard
        assertNotNull(
                assertThrows(NullPointerException.class, () -> URLEncodedUtil.decode("flag", StandardCharsets.UTF_8, java.util.Hashtable::new)).getMessage());
        assertNotNull(assertThrows(NullPointerException.class,
                () -> URLEncodedUtil.decodeLenient("flag", StandardCharsets.UTF_8, java.util.concurrent.ConcurrentHashMap::new)).getMessage());
        assertNotNull(assertThrows(NullPointerException.class, () -> URLEncodedUtil.decodeLenient("flag", java.util.Hashtable.class)).getMessage());
        assertNotNull(assertThrows(NullPointerException.class, () -> URLEncodedUtil.decode("flag", java.util.Properties.class)).getMessage());

        // The token is interpolated from the query, so it is bounded and its control characters escaped: a
        // crafted token must not be able to forge a line in a log that records this message, and a huge one
        // must not allocate a message as large as the query.
        final String crafted = assertThrows(NullPointerException.class, () -> URLEncodedUtil.decode("%0A%0DFAKE%20LOG%20LINE", java.util.Hashtable.class))
                .getMessage();
        assertFalse(crafted.contains("\n"), crafted);
        assertFalse(crafted.contains("\r"), crafted);
        assertTrue(crafted.contains("\\u000A\\u000DFAKE LOG LINE"), crafted);

        final String huge = assertThrows(NullPointerException.class, () -> URLEncodedUtil.decode("x".repeat(200_000), java.util.Hashtable.class)).getMessage();
        assertTrue(huge.length() < 300, "message length " + huge.length() + " grows with the token");
        assertTrue(huge.contains("\"" + "x".repeat(61) + "...\""), huge);

        // a well-formed surrogate pair is printable and passes through whole
        assertTrue(assertThrows(NullPointerException.class, () -> URLEncodedUtil.decode("%F0%9F%98%80ok", java.util.Hashtable.class)).getMessage()
                .contains(Character.toString(0x1F600) + "ok"));

        // the documented null is unchanged wherever the Map tolerates it
        final Map<String, String> tolerant = URLEncodedUtil.decode("flag", TreeMap.class);
        assertTrue(tolerant.containsKey("flag"));
        assertNull(tolerant.get("flag"));
        assertEquals("1", URLEncodedUtil.decode("flag=1", java.util.Hashtable.class).get("flag"));
    }

    @Test
    public void testEncodeStringifiesAnyOtherParameterShape() {
        // documented catch-all: a value that is not a Map, bean, Object[] or CharSequence is converted with
        // N.stringOf(..) into ONE valueless form field instead of being split into name/value pairs
        assertEquals("%5B1%2C+2%5D", URLEncodedUtil.encode(new int[] { 1, 2 }));
        assertEquals("a=1", URLEncodedUtil.encode(new String[] { "a", "1" }));
        assertEquals("%5B%22a%22%2C+%22b%22%5D", URLEncodedUtil.encode((Object) List.of("a", "b")));
        assertEquals("42", URLEncodedUtil.encode(42));
        assertEquals("http://x/p?%5B1%2C+2%5D", URLEncodedUtil.encode("http://x/p", new int[] { 1, 2 }));

        final Map<String, String> roundTripped = URLEncodedUtil.decode(URLEncodedUtil.encode(new int[] { 1, 2 }));
        assertTrue(roundTripped.containsKey("[1, 2]"));
        assertNull(roundTripped.get("[1, 2]"));

        // ... so an EMPTY Collection or empty primitive array is not one of the @return empty cases: it still
        // encodes, as the text "[]". Only an empty Map/CharSequence/Object[] (and null) leave the URL untouched.
        assertEquals("http://x/p?%5B%5D", URLEncodedUtil.encode("http://x/p", (Object) new java.util.ArrayList<>()));
        assertEquals("http://x/p?%5B%5D", URLEncodedUtil.encode("http://x/p", new int[0]));
        assertEquals("http://x/p?%5B%5D", URLEncodedUtil.encode("http://x/p", new java.util.ArrayList<>(), StandardCharsets.UTF_8));
        assertEquals("http://x/p?%5B%5D", URLEncodedUtil.encode("http://x/p", new int[0], StandardCharsets.UTF_8, NamingPolicy.NO_CHANGE));
        assertEquals("http://x/p", URLEncodedUtil.encode("http://x/p", new Object[0]));
        assertEquals("http://x/p", URLEncodedUtil.encode("http://x/p", ""));
        assertEquals("http://x/p", URLEncodedUtil.encode("http://x/p", (Object) new LinkedHashMap<>()));
        assertEquals("http://x/p", URLEncodedUtil.encode("http://x/p", (Object) null));
    }

    @Test
    public void testEncodeRejectsEmptyNameWithNullValueOnUtf8Overloads() {
        final Map<String, Object> emptyNameNullValue = new LinkedHashMap<>();
        emptyNameNullValue.put("", null);
        final String message = "An empty parameter name requires a non-null value";

        assertEquals(message, assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.encode(emptyNameNullValue)).getMessage());
        assertEquals(message, assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.encode("http://x", emptyNameNullValue)).getMessage());
        assertEquals(message, assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.encode(emptyNameNullValue, new StringBuilder())).getMessage());
        assertEquals(message, assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.encode(new Object[] { "", null })).getMessage());

        // the @throws sentence now stands on every encode overload, so all nine are covered here
        assertEquals(message,
                assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.encode(emptyNameNullValue, StandardCharsets.UTF_8)).getMessage());
        assertEquals(message,
                assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.encode(emptyNameNullValue, StandardCharsets.UTF_8, NamingPolicy.NO_CHANGE))
                        .getMessage());
        assertEquals(message,
                assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.encode("http://x", emptyNameNullValue, StandardCharsets.UTF_8)).getMessage());
        assertEquals(message, assertThrows(IllegalArgumentException.class,
                () -> URLEncodedUtil.encode("http://x", emptyNameNullValue, StandardCharsets.UTF_8, NamingPolicy.NO_CHANGE)).getMessage());
        assertEquals(message,
                assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.encode(emptyNameNullValue, StandardCharsets.UTF_8, new StringBuilder()))
                        .getMessage());
        assertEquals(message, assertThrows(IllegalArgumentException.class,
                () -> URLEncodedUtil.encode(emptyNameNullValue, StandardCharsets.UTF_8, NamingPolicy.NO_CHANGE, new StringBuilder())).getMessage());
    }

    @Test
    public void testConvertToBeanJoinsNullElementOfMultiValueArrayAsText() {
        final Map<String, String[]> parameters = new HashMap<>();

        parameters.put("name", new String[] { null, "x" });
        assertEquals("null, x", URLEncodedUtil.convertToBean(parameters, User.class).getName());

        // a lone null element counts as empty, so the property falls back to its default value
        parameters.put("name", new String[] { null });
        assertNull(URLEncodedUtil.convertToBean(parameters, User.class).getName());

        // the consequence of the documented join on a TYPED property: "null, 5" is not a number, and the
        // conversion failure reaches the caller as a raw NumberFormatException
        final Map<String, String[]> typed = new HashMap<>();
        typed.put("age", new String[] { null, "5" });
        assertThrows(NumberFormatException.class, () -> URLEncodedUtil.convertToBean(typed, User.class));

        // ... while a lone null on the same typed property still falls back to the type default
        typed.put("age", new String[] { null });
        assertEquals(0, URLEncodedUtil.convertToBean(typed, User.class).getAge());
    }

    // ---- perf review 2026-09-26 G079 begin ----
    // G079-01: pins urlEncode output (ASCII-run fast path + reused encoder) against java.net.URLEncoder, which shares the form-encoding safe set and run splitting
    @Test
    public void testEncode_differentialAgainstUrlEncoder_perfReview() throws Exception {
        final String asciiAlphabet = "aZ09 -_.*~!'()/?:@&=+$,;#%[]\"<>{}|^`\t\n\u0000\u007f";
        final String latin1Alphabet = asciiAlphabet + "\u00e9\u00ff\u0080\u00a0";
        final String unicodeAlphabet = latin1Alphabet + "\u4e2d\u6587\u20ac\ud83d\ude00";
        final Object[][] cases = { { StandardCharsets.UTF_8, unicodeAlphabet }, { StandardCharsets.ISO_8859_1, latin1Alphabet },
                { StandardCharsets.US_ASCII, asciiAlphabet }, { StandardCharsets.UTF_16, unicodeAlphabet }, { StandardCharsets.UTF_16LE, latin1Alphabet } };
        final java.util.Random random = new java.util.Random(79);

        for (final Object[] testCase : cases) {
            final Charset charset = (Charset) testCase[0];
            final String alphabet = (String) testCase[1];

            for (int round = 0; round < 1500; round++) {
                final StringBuilder sb = new StringBuilder();
                final int length = random.nextInt(24);

                while (sb.length() < length) {
                    final char ch = alphabet.charAt(random.nextInt(alphabet.length()));

                    if (Character.isHighSurrogate(ch)) {
                        sb.append("\ud83d\ude00");
                    } else if (!Character.isLowSurrogate(ch)) {
                        sb.append(ch);
                    }
                }

                final String value = sb.toString();
                final String expected = "k=" + java.net.URLEncoder.encode(value, charset);

                assertEquals(expected, URLEncodedUtil.encode(new Object[] { "k", value }, charset), charset + " / " + value);
                assertEquals(value, URLEncodedUtil.decode(expected, charset).get("k"), charset + " / " + value);
            }
        }
    }

    // G079-01: non-form encoders keep spaces inside the escaped run; ASCII and mixed runs; hex digits are upper-case
    @Test
    public void testEncodeComponents_asciiAndMixedRuns_perfReview() throws IOException {
        StringBuilder sb = new StringBuilder();
        URLEncodedUtil.encPath("a b/c d%\u00e9 x", StandardCharsets.UTF_8, sb);
        assertEquals("a%20b/c%20d%25%C3%A9%20x", sb.toString());

        sb = new StringBuilder();
        URLEncodedUtil.encUserInfo("u s\u00e9r:p\"w", StandardCharsets.ISO_8859_1, sb);
        assertEquals("u%20s%E9r:p%22w", sb.toString());

        sb = new StringBuilder();
        URLEncodedUtil.encUric("\u0000\u001f\u007f{|}", StandardCharsets.US_ASCII, sb);
        assertEquals("%00%1F%7F%7B%7C%7D", sb.toString());

        sb = new StringBuilder();
        URLEncodedUtil.encUric("a b", StandardCharsets.UTF_16BE, sb);
        assertEquals("a%00%20b", sb.toString());

        assertEquals("k=%2F%3A%E4%B8%AD%3F+%26", URLEncodedUtil.encode(new Object[] { "k", "/:\u4e2d? &" }, StandardCharsets.UTF_8));
        assertEquals("k=%FE%FF%00%2F+%FE%FF%00%3A", URLEncodedUtil.encode(new Object[] { "k", "/ :" }, StandardCharsets.UTF_16));
    }

    // G079-01: a run mixing ASCII punctuation with a lone surrogate still reports the start index of the whole run
    @Test
    public void testEncode_malformedMixedRunReportsRunStart_perfReview() {
        final IllegalArgumentException malformed = assertThrows(IllegalArgumentException.class,
                () -> URLEncodedUtil.encode(new Object[] { "k", "ab/:\ud800c" }, StandardCharsets.UTF_8));
        assertTrue(malformed.getMessage().contains("in the run beginning at index 2"), malformed.getMessage());

        final IllegalArgumentException unmappable = assertThrows(IllegalArgumentException.class,
                () -> URLEncodedUtil.encode(new Object[] { "k", "a/?\u00e9" }, StandardCharsets.US_ASCII));
        assertTrue(unmappable.getMessage().contains("US-ASCII in the run beginning at index 1"), unmappable.getMessage());

        final StringBuilder sb = new StringBuilder();
        assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.encode(new Object[] { "a/b", "x", "k", "\udc00" }, StandardCharsets.UTF_8, sb));
        assertEquals("a%2Fb=x&k=", sb.toString());
    }

    // G079-02: urlDecode returns tokens without '%' or '+' unchanged; tokens with them are still decoded
    @Test
    public void testDecode_tokensWithoutEscapes_perfReview() {
        final String query = "plain=value&empty=&flag&sp=a+b&pct=%41b&both=x+%2B+y&=v&u=\u4e2d\u00e9;k.1=*-_~";
        final Map<String, String> decoded = URLEncodedUtil.decode(query);
        final Map<String, String> expected = new LinkedHashMap<>();
        expected.put("plain", "value");
        expected.put("empty", "");
        expected.put("flag", null);
        expected.put("sp", "a b");
        expected.put("pct", "Ab");
        expected.put("both", "x + y");
        expected.put("", "v");
        expected.put("u", "\u4e2d\u00e9");
        expected.put("k.1", "*-_~");
        assertEquals(expected, decoded);
        assertEquals(new java.util.ArrayList<>(expected.keySet()), new java.util.ArrayList<>(decoded.keySet()));

        assertEquals(expected, URLEncodedUtil.decodeLenient(query));
        assertEquals("%zz a", URLEncodedUtil.decodeLenient("k=%zz+a").get("k"));
        assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.decode("k=%zz+a"));
        assertEquals(Arrays.asList("1", "2 3", "4"), URLEncodedUtil.decodeToMultimap("a=1&a=2+3&a=4").get("a"));

        final java.util.Random random = new java.util.Random(792);
        final String alphabet = "abcXYZ019 +-_.*~!'()/?:@$,[]\u00e9\u4e2d";

        for (int round = 0; round < 3000; round++) {
            final StringBuilder sb = new StringBuilder();
            final int length = random.nextInt(16);

            for (int i = 0; i < length; i++) {
                sb.append(alphabet.charAt(random.nextInt(alphabet.length())));
            }

            final String raw = sb.toString();
            assertEquals(java.net.URLDecoder.decode(raw, StandardCharsets.UTF_8), URLEncodedUtil.decode("k=" + raw).get("k"), raw);
        }
    }

    // G079-03: several escape runs per token share one byte buffer (sized len / 3) and one strict decoder; results and error indexes unchanged
    @Test
    public void testDecode_multipleEscapeRunsPerToken_perfReview() {
        assertEquals("ABC", URLEncodedUtil.decode("k=%41%42%43").get("k"));
        assertEquals("A", URLEncodedUtil.decode("k=%41").get("k"));
        assertEquals("aAb\u4e2dc d/e", URLEncodedUtil.decode("k=a%41b%E4%B8%ADc+d%2fe").get("k"));
        assertEquals("%41%42", URLEncodedUtil.decode("%2541%2542").keySet().iterator().next());
        assertEquals("\u4e2d\u6587", URLEncodedUtil.decode("k=%4E%2D%65%87", StandardCharsets.UTF_16BE).get("k"));
        assertEquals("x\u00e9y\u00ff", URLEncodedUtil.decode("k=x%E9y%FF", StandardCharsets.ISO_8859_1).get("k"));

        final IllegalArgumentException invalid = assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.decode("k=a%41b%FFc%42"));
        assertTrue(invalid.getMessage().startsWith("Invalid percent-encoded byte sequence at index 5 for charset UTF-8"), invalid.getMessage());
        assertEquals("aAb\ufffdcB", URLEncodedUtil.decodeLenient("k=a%41b%FFc%42").get("k"));
        assertEquals("\ufffd%4x%", URLEncodedUtil.decodeLenient("k=%C3%4x%").get("k"));
        assertEquals("\u4e2d\ufffd", URLEncodedUtil.decodeLenient("k=%E4%B8%AD%E4%B8").get("k"));
    }
    // ---- perf review 2026-09-26 G079 end ----

    @Test
    public void testValuelessTokenInNullHostileMapEscapesControlCharsButKeepsPairs() {
        final NullPointerException e = assertThrows(NullPointerException.class,
                () -> URLEncodedUtil.decode("a%01%F0%9F%98%80", StandardCharsets.UTF_8, ConcurrentHashMap::new));
        assertTrue(e.getMessage().contains("a\\u0001😀"), e.getMessage());
    }

    @Test
    public void testEncodeNullValueAndUrlWithEmptyArray() {
        final Map<String, Object> m = new LinkedHashMap<>();
        m.put("a", null);
        m.put("b", "x y");
        assertEquals("a&b=x+y", URLEncodedUtil.encode(m));
        assertEquals("http://h/p", URLEncodedUtil.encode("http://h/p", new Object[0], StandardCharsets.UTF_8, NamingPolicy.NO_CHANGE));
    }

    @com.landawn.abacus.annotation.Entity
    public static class ReadOnlyComputedBean {
        private String name;
        private int count;

        public String getName() {
            return name;
        }

        public void setName(final String name) {
            this.name = name;
        }

        public int getCount() {
            return count;
        }

        public void setCount(final int count) {
            this.count = count;
        }

        public int getDoubleCount() {
            return count * 2;
        }

        public Runnable getCallback() {
            return () -> {
            };
        }
    }

    @Data
    @com.landawn.abacus.annotation.Entity
    public static class NestedDetailBean {
        private int count;
        private String[] tags;

        public int getReadOnlyValue() {
            return count + 1;
        }
    }

    @Data
    public static class ParentWithNestedBean {
        private String title;
        private NestedDetailBean detail;
    }

    @Test
    public void testDecodeAndConvertToBeanSkipReadOnlyComputedProperties() {
        final ReadOnlyComputedBean source = new ReadOnlyComputedBean();
        source.setName("widget");
        source.setCount(5);

        final String encoded = URLEncodedUtil.encode(source);
        assertTrue(encoded.contains("name=widget"));
        assertTrue(encoded.contains("count=5"));
        assertTrue(encoded.contains("doubleCount=10"));
        assertTrue(encoded.contains("callback="));

        // Round-trip must skip read-only getters (including unparsable Runnable and computed int) without failing
        final ReadOnlyComputedBean decoded = URLEncodedUtil.decode(encoded, ReadOnlyComputedBean.class);
        assertEquals("widget", decoded.getName());
        assertEquals(5, decoded.getCount());

        final ReadOnlyComputedBean decodedWithInvalidReadOnly = URLEncodedUtil.decode("name=item&count=3&doubleCount=notAnInt", ReadOnlyComputedBean.class);
        assertEquals("item", decodedWithInvalidReadOnly.getName());
        assertEquals(3, decodedWithInvalidReadOnly.getCount());

        final Map<String, String[]> params = new LinkedHashMap<>();
        params.put("name", new String[] { "fromMap" });
        params.put("count", new String[] { "4" });
        params.put("doubleCount", new String[] { "notAnInt" });
        params.put("callback", new String[] { "unparsable" });
        final ReadOnlyComputedBean converted = URLEncodedUtil.convertToBean(params, ReadOnlyComputedBean.class);
        assertEquals("fromMap", converted.getName());
        assertEquals(4, converted.getCount());
    }

    @Test
    public void testDecodeAndConvertToBeanSupportDottedNestedPathsAndCloneArrays() {
        final ParentWithNestedBean decoded = URLEncodedUtil.decode("title=main&detail.count=7&detail.readOnlyValue=notAnInt", ParentWithNestedBean.class);
        assertEquals("main", decoded.getTitle());
        assertNotNull(decoded.getDetail());
        assertEquals(7, decoded.getDetail().getCount());

        final String[] inputTags = { "alpha", "beta" };
        final Map<String, String[]> params = new LinkedHashMap<>();
        params.put("title", new String[] { "nested" });
        params.put("detail.count", new String[] { "9" });
        params.put("detail.tags", inputTags);
        params.put("detail.readOnlyValue", new String[] { "notAnInt" });
        params.put("unmatchedKey", new String[] { "ignored" });

        final ParentWithNestedBean converted = URLEncodedUtil.convertToBean(params, ParentWithNestedBean.class);
        assertEquals("nested", converted.getTitle());
        assertNotNull(converted.getDetail());
        assertEquals(9, converted.getDetail().getCount());
        Assertions.assertArrayEquals(new String[] { "alpha", "beta" }, converted.getDetail().getTags());

        // Mutating the caller's array after convertToBean must not mutate the bean's array
        inputTags[0] = "mutated";
        Assertions.assertArrayEquals(new String[] { "alpha", "beta" }, converted.getDetail().getTags());
    }

    @Data
    public static class NestedLeafBean {
        private int count;
        private String[] tags;
        private List<String> names;
    }

    @Data
    public static class ParentWithNestedLeafBean {
        private String[] tags;
        private List<String> names;
        private NestedLeafBean detail;
    }

    @Test
    public void testDecodeConvertsDottedNestedArrayAndListLeavesLikeTopLevelProperties() {
        // r141 stored the whole text as the single element of a nested String[] / List<String> leaf.
        ParentWithNestedLeafBean decoded = URLEncodedUtil.decode("detail.tags=a,b&tags=a,b", ParentWithNestedLeafBean.class);
        Assertions.assertArrayEquals(new String[] { "a", "b" }, decoded.getTags());
        Assertions.assertArrayEquals(new String[] { "a", "b" }, decoded.getDetail().getTags());

        decoded = URLEncodedUtil.decode("detail.tags=%5Ba%2C+b%5D", ParentWithNestedLeafBean.class);
        Assertions.assertArrayEquals(new String[] { "a", "b" }, decoded.getDetail().getTags());

        decoded = URLEncodedUtil.decode("detail.names=a,b&names=a,b", ParentWithNestedLeafBean.class);
        assertEquals(Arrays.asList("a", "b"), decoded.getNames());
        assertEquals(Arrays.asList("a", "b"), decoded.getDetail().getNames());

        // percent-encoded JSON array text ["a","b"] is parsed (r141: one element holding that text)
        decoded = URLEncodedUtil.decode("detail.names=%5B%22a%22%2C%22b%22%5D&names=%5B%22a%22%2C%22b%22%5D", ParentWithNestedLeafBean.class);
        assertEquals(Arrays.asList("a", "b"), decoded.getNames());
        assertEquals(Arrays.asList("a", "b"), decoded.getDetail().getNames());

        // an empty value leaves the leaf null, as at the top level (r141: {""} and [""])
        decoded = URLEncodedUtil.decode("detail.tags=&detail.names=&tags=&names=&detail.count=3", ParentWithNestedLeafBean.class);
        assertNull(decoded.getTags());
        assertNull(decoded.getNames());
        assertNotNull(decoded.getDetail());
        assertEquals(3, decoded.getDetail().getCount());
        assertNull(decoded.getDetail().getTags());
        assertNull(decoded.getDetail().getNames());

        // a single plain value is unchanged from r141
        decoded = URLEncodedUtil.decode("detail.tags=a&detail.names=b", ParentWithNestedLeafBean.class);
        Assertions.assertArrayEquals(new String[] { "a" }, decoded.getDetail().getTags());
        assertEquals(Arrays.asList("b"), decoded.getDetail().getNames());
    }

    @Test
    public void testComponentEncodersRejectNullOutput() {
        assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.encUserInfo("", StandardCharsets.UTF_8, null));
        assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.encUserInfo("user", StandardCharsets.UTF_8, null));
        assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.encUserInfo(null, StandardCharsets.UTF_8, null));
        assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.encUric("", StandardCharsets.UTF_8, null));
        assertThrows(IllegalArgumentException.class, () -> URLEncodedUtil.encPath("", StandardCharsets.UTF_8, null));
    }

    @Test
    public void testDecodeOnlyCharsetBehavior() {
        if (!Charset.isSupported("ISO-2022-CN")) {
            return;
        }

        final Charset decodeOnly = Charset.forName("ISO-2022-CN");
        assertFalse(decodeOnly.canEncode());

        // Safe ASCII and space-as-plus do not invoke CharsetEncoder, matching java.net.URLEncoder
        assertEquals("a=b+c", URLEncodedUtil.encode(new Object[] { "a", "b c" }, decodeOnly));
        // Requiring percent-encoding throws UnsupportedOperationException
        assertThrows(UnsupportedOperationException.class, () -> URLEncodedUtil.encode(new Object[] { "a", "b/c" }, decodeOnly));
        assertEquals("hello", URLEncodedUtil.decode("a=hello", decodeOnly).get("a"));
    }

    @Test
    public void testEncodeUrlPreservesFragmentWithCharSequenceParameters() {
        assertEquals("https://example.test/api?hello+world#sec",
                URLEncodedUtil.encode("https://example.test/api#sec", (Object) new StringBuilder("hello world")));
        assertEquals("https://example.test/api?a=1&a=2#sec", URLEncodedUtil.encode("https://example.test/api#sec", (Object) new StringBuilder("a=1&a=2")));
        assertEquals("https://example.test/api?x=1#sec", URLEncodedUtil.encode("https://example.test/api?#sec", (Object) new StringBuilder("x=1")));
        assertEquals("https://example.test/api?a=1&x=2#sec", URLEncodedUtil.encode("https://example.test/api?a=1&#sec", (Object) new StringBuilder("x=2")));
    }

    public record ComputedRecord(String name, int count) {
        public Runnable getCallback() {
            return () -> {
            };
        }

        public int getDoubleCount() {
            return count * 2;
        }
    }

    public record ImmutableAddress(String city) {
    }

    public static class OuterWithImmutableAddress {
        private ImmutableAddress address;

        public ImmutableAddress getAddress() {
            return address;
        }

        public void setAddress(final ImmutableAddress address) {
            this.address = address;
        }
    }

    @Test
    public void testDecodeAndConvertToBeanSkipComputedRecordPropsRejectImmutableDottedPathAndAcceptCovariantSupplier() {
        final ComputedRecord src = new ComputedRecord("alpha", 5);
        final ComputedRecord roundTripped = URLEncodedUtil.decode(URLEncodedUtil.encode(src), ComputedRecord.class);
        assertEquals(src, roundTripped);

        final ComputedRecord decoded = URLEncodedUtil.decode("name=beta&count=3&doubleCount=notAnInt", ComputedRecord.class);
        assertEquals(new ComputedRecord("beta", 3), decoded);

        final Map<String, String[]> rawParams = Map.of("name", new String[] { "gamma" }, "count", new String[] { "4" }, "doubleCount",
                new String[] { "notAnInt" });
        assertEquals(new ComputedRecord("gamma", 4), URLEncodedUtil.convertToBean(rawParams, ComputedRecord.class));

        assertThrows(UnsupportedOperationException.class, () -> URLEncodedUtil.decode("address.city=NYC", OuterWithImmutableAddress.class));
        assertThrows(UnsupportedOperationException.class,
                () -> URLEncodedUtil.convertToBean(Map.of("address.city", new String[] { "NYC" }), OuterWithImmutableAddress.class));

        final java.util.function.Supplier<java.util.LinkedHashMap<String, String>> subSup = java.util.LinkedHashMap::new;
        final Map<String, String> m1 = URLEncodedUtil.decode("a=1", StandardCharsets.UTF_8, subSup);
        final Map<String, String> m2 = URLEncodedUtil.decodeLenient("b=2", StandardCharsets.UTF_8, subSup);
        assertEquals(Map.of("a", "1"), m1);
        assertEquals(Map.of("b", "2"), m2);
    }
}
