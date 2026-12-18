package com.landawn.abacus.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.landawn.abacus.TestBase;

public class HttpHeadersTest extends TestBase {

    @Test
    void setAllFromAccessOrderedBackingView() {
        final LinkedHashMap<String, Object> source = new LinkedHashMap<>(4, 0.75f, true);
        source.put("A", "one");
        source.put("B", "two");
        final HttpHeaders headers = HttpHeaders.wrap(source);
        headers.setAll(Collections.unmodifiableMap(source));
        assertEquals(Arrays.asList("A", "B"), new ArrayList<>(headers.headerNames()));
        assertEquals("one", headers.get("a"));
        assertEquals("two", headers.get("b"));
    }

    @Test
    void setAllThroughAccessOrderedTargetViews() {
        final LinkedHashMap<String, Object> source = new LinkedHashMap<>(4, 0.75f, true);
        source.put("A", "one");
        source.put("B", null);
        source.put("C", "three");
        final Map<String, Object> original = new LinkedHashMap<>(source);

        for (final Map<String, Object> target : List.of(source.reversed(), Collections.synchronizedMap(source),
                Collections.checkedMap(source, String.class, Object.class))) {
            HttpHeaders.wrap(target).setAll(source);
            assertEquals(List.of("A", "B", "C"), new ArrayList<>(source.keySet()));
            assertEquals(original, new LinkedHashMap<>(source));
        }

        // Both sides can be views. The source's encounter order determines the final access order.
        HttpHeaders.wrap(Collections.synchronizedMap(source)).setAll(source.reversed());
        assertEquals(List.of("C", "B", "A"), new ArrayList<>(source.keySet()));
        assertEquals(original, new LinkedHashMap<>(source));
    }

    @Test
    void setAllValidatesNamesFirstAndKeepsAcceptedValuesIfALaterValueIsRejected() {
        final Map<String, String> target = Collections.checkedMap(new LinkedHashMap<>(), String.class, String.class);
        final HttpHeaders headers = HttpHeaders.wrap(target);
        final Map<String, Object> supplied = new LinkedHashMap<>();
        supplied.put("A", "first");
        supplied.put("a", "replacement");
        supplied.put("B", 1);
        supplied.put(null, "bad name");

        assertThrows(IllegalArgumentException.class, () -> headers.setAll(supplied));
        assertTrue(target.isEmpty());

        supplied.remove(null);
        assertThrows(ClassCastException.class, () -> headers.setAll(supplied));
        assertEquals(Map.of("A", "replacement"), target);

        supplied.put("B", null);
        final Map<String, Object> noNulls = new ConcurrentHashMap<>();
        assertThrows(NullPointerException.class, () -> HttpHeaders.wrap(noNulls).setAll(supplied));
        assertEquals(Map.of("A", "replacement"), noNulls);
    }

    // --- create ---

    @Test
    public void testCreate() {
        HttpHeaders headers = HttpHeaders.create();
        assertNotNull(headers);
        assertTrue(headers.isEmpty());
    }

    @Test
    public void testOfSingleHeader() {
        HttpHeaders headers = HttpHeaders.of("Content-Type", "application/json");
        assertNotNull(headers);
        assertEquals("application/json", headers.get("Content-Type"));
    }

    // --- of(String, Object, String, Object) ---

    @Test
    public void testOfTwoHeaders() {
        HttpHeaders headers = HttpHeaders.of("Content-Type", "application/json", "Accept", "text/plain");
        assertNotNull(headers);
        assertEquals("application/json", headers.get("Content-Type"));
        assertEquals("text/plain", headers.get("Accept"));
    }

    // --- of(String, Object, String, Object, String, Object) ---

    @Test
    public void testOfThreeHeaders() {
        HttpHeaders headers = HttpHeaders.of("Header1", "value1", "Header2", "value2", "Header3", "value3");
        assertNotNull(headers);
        assertEquals("value1", headers.get("Header1"));
        assertEquals("value2", headers.get("Header2"));
        assertEquals("value3", headers.get("Header3"));
    }

    // --- of(Map) ---

    @Test
    public void testOfMap() {
        Map<String, String> map = new HashMap<>();
        map.put("Content-Type", "application/json");
        map.put("Accept", "text/plain");

        HttpHeaders headers = HttpHeaders.wrap(map);
        assertNotNull(headers);
        assertEquals("application/json", headers.get("Content-Type"));
        assertEquals("text/plain", headers.get("Accept"));
    }

    @Test
    public void testOf_NullNames() {
        assertThrows(IllegalArgumentException.class, () -> HttpHeaders.of(null, "value"));
        assertThrows(IllegalArgumentException.class, () -> HttpHeaders.of(null, "value1", "name2", "value2"));
        assertThrows(IllegalArgumentException.class, () -> HttpHeaders.of("name1", "value1", null, "value2"));
        assertThrows(IllegalArgumentException.class, () -> HttpHeaders.of(null, "value1", "name2", "value2", "name3", "value3"));
        assertThrows(IllegalArgumentException.class, () -> HttpHeaders.of("name1", "value1", null, "value2", "name3", "value3"));
        assertThrows(IllegalArgumentException.class, () -> HttpHeaders.of("name1", "value1", "name2", "value2", null, "value3"));
        assertThrows(IllegalArgumentException.class, () -> HttpHeaders.wrap((Map<String, ?>) null));
    }

    // --- copyOf ---

    @Test
    public void testCopyOf() {
        Map<String, String> map = new HashMap<>();
        map.put("Content-Type", "application/json");
        map.put("Accept", "text/plain");

        HttpHeaders headers = HttpHeaders.copyOf(map);
        assertNotNull(headers);
        assertEquals("application/json", headers.get("Content-Type"));
        assertEquals("text/plain", headers.get("Accept"));

        // Verify it's a copy by modifying original map
        map.put("Content-Type", "text/xml");
        assertEquals("application/json", headers.get("Content-Type"));
    }

    @Test
    public void testCopyOfImmutableMap() {
        HttpHeaders headers = HttpHeaders.copyOf(Map.of("Accept", "application/json"));

        assertEquals("application/json", headers.get("Accept"));
        headers.set("User-Agent", "test");
        assertEquals("test", headers.get("User-Agent"));
    }

    @Test
    public void testCopyOf_Null() {
        assertThrows(IllegalArgumentException.class, () -> HttpHeaders.copyOf(null));
    }

    @Test
    public void testValueOf() {
        assertEquals("test", HttpHeaders.valueOf("test"));
        assertEquals("42", HttpHeaders.valueOf(42));
        assertEquals("", HttpHeaders.valueOf(null));
    }

    @Test
    public void testValueOfCollection() {
        // RFC 7230 §3.2.2 — multi-value HTTP headers are joined by comma, not semicolon.
        String value = HttpHeaders.valueOf(Arrays.asList("gzip", "deflate"));
        assertEquals("gzip, deflate", value);
    }

    @Test
    public void testValueOfDate() {
        Date date = new Date(0);
        String value = HttpHeaders.valueOf(date);
        assertNotNull(value);
        assertTrue(value.contains("1970"));
    }

    @Test
    public void testValueOfInstant() {
        Instant instant = Instant.ofEpochMilli(0);
        String value = HttpHeaders.valueOf(instant);
        assertNotNull(value);
        assertTrue(value.contains("1970"));
    }

    // --- setContentType ---

    @Test
    public void testSetContentType() {
        HttpHeaders headers = HttpHeaders.create();
        headers.setContentType("application/json");
        assertEquals("application/json", headers.get(HttpHeaders.Names.CONTENT_TYPE));
    }

    // --- setContentEncoding ---

    @Test
    public void testSetContentEncoding() {
        HttpHeaders headers = HttpHeaders.create();
        headers.setContentEncoding("gzip");
        assertEquals("gzip", headers.get(HttpHeaders.Names.CONTENT_ENCODING));
    }

    // --- setContentLanguage ---

    @Test
    public void testSetContentLanguage() {
        HttpHeaders headers = HttpHeaders.create();
        headers.setContentLanguage("en-US");
        assertEquals("en-US", headers.get(HttpHeaders.Names.CONTENT_LANGUAGE));
    }

    // --- setContentLength ---

    @Test
    public void testSetContentLength() {
        HttpHeaders headers = HttpHeaders.create();
        headers.setContentLength(1024L);
        assertEquals(1024L, headers.get(HttpHeaders.Names.CONTENT_LENGTH));
    }

    // --- setUserAgent ---

    @Test
    public void testSetUserAgent() {
        HttpHeaders headers = HttpHeaders.create();
        headers.setUserAgent("MyApp/1.0");
        assertEquals("MyApp/1.0", headers.get(HttpHeaders.Names.USER_AGENT));
    }

    // --- setCookie ---

    @Test
    public void testSetCookie() {
        HttpHeaders headers = HttpHeaders.create();
        headers.setCookie("sessionId=abc123");
        assertEquals("sessionId=abc123", headers.get(HttpHeaders.Names.COOKIE));
    }

    // --- setAuthorization ---

    @Test
    public void testSetAuthorization() {
        HttpHeaders headers = HttpHeaders.create();
        headers.setAuthorization("Bearer token123");
        assertEquals("Bearer token123", headers.get(HttpHeaders.Names.AUTHORIZATION));
    }

    // --- setBasicAuthentication ---

    @Test
    public void testSetBasicAuthentication() {
        HttpHeaders headers = HttpHeaders.create();
        headers.setBasicAuthentication("user", "password");
        String auth = (String) headers.get(HttpHeaders.Names.AUTHORIZATION);
        assertNotNull(auth);
        assertTrue(auth.startsWith("Basic "));
    }

    // --- setProxyAuthorization ---

    @Test
    public void testSetProxyAuthorization() {
        HttpHeaders headers = HttpHeaders.create();
        headers.setProxyAuthorization("Basic xyz789");
        assertEquals("Basic xyz789", headers.get(HttpHeaders.Names.PROXY_AUTHORIZATION));
    }

    // --- setCacheControl ---

    @Test
    public void testSetCacheControl() {
        HttpHeaders headers = HttpHeaders.create();
        headers.setCacheControl("no-cache");
        assertEquals("no-cache", headers.get(HttpHeaders.Names.CACHE_CONTROL));
    }

    // --- setConnection ---

    @Test
    public void testSetConnection() {
        HttpHeaders headers = HttpHeaders.create();
        headers.setConnection("keep-alive");
        assertEquals("keep-alive", headers.get(HttpHeaders.Names.CONNECTION));
    }

    // --- setHost ---

    @Test
    public void testSetHost() {
        HttpHeaders headers = HttpHeaders.create();
        headers.setHost("example.com");
        assertEquals("example.com", headers.get(HttpHeaders.Names.HOST));
    }

    // --- setFrom ---

    @Test
    public void testSetFrom() {
        HttpHeaders headers = HttpHeaders.create();
        headers.setFrom("user@example.com");
        assertEquals("user@example.com", headers.get(HttpHeaders.Names.FROM));
    }

    // --- setAccept ---

    @Test
    public void testSetAccept() {
        HttpHeaders headers = HttpHeaders.create();
        headers.setAccept("application/json");
        assertEquals("application/json", headers.get(HttpHeaders.Names.ACCEPT));
    }

    // --- setAcceptEncoding ---

    @Test
    public void testSetAcceptEncoding() {
        HttpHeaders headers = HttpHeaders.create();
        headers.setAcceptEncoding("gzip, deflate");
        assertEquals("gzip, deflate", headers.get(HttpHeaders.Names.ACCEPT_ENCODING));
    }

    // --- setAcceptCharset ---

    @Test
    public void testSetAcceptCharset() {
        HttpHeaders headers = HttpHeaders.create();
        headers.setAcceptCharset("utf-8");
        assertEquals("utf-8", headers.get(HttpHeaders.Names.ACCEPT_CHARSET));
    }

    // --- setAcceptLanguage ---

    @Test
    public void testSetAcceptLanguage() {
        HttpHeaders headers = HttpHeaders.create();
        headers.setAcceptLanguage("en-US");
        assertEquals("en-US", headers.get(HttpHeaders.Names.ACCEPT_LANGUAGE));
    }

    // --- setAcceptRanges ---

    @Test
    public void testSetAcceptRanges() {
        HttpHeaders headers = HttpHeaders.create();
        headers.setAcceptRanges("bytes");
        assertEquals("bytes", headers.get(HttpHeaders.Names.ACCEPT_RANGES));
    }

    // --- set ---

    @Test
    public void testSet() {
        HttpHeaders headers = HttpHeaders.create();
        headers.set("X-Custom-Header", "custom-value");
        assertEquals("custom-value", headers.get("X-Custom-Header"));
    }

    @Test
    public void testSetWithDifferentTypes() {
        HttpHeaders headers = HttpHeaders.create();
        headers.set("String-Header", "value");
        headers.set("Integer-Header", 42);
        headers.set("Long-Header", 100L);

        assertEquals("value", headers.get("String-Header"));
        assertEquals(42, headers.get("Integer-Header"));
        assertEquals(100L, headers.get("Long-Header"));
    }

    // --- setAll ---

    @Test
    public void testSetAll() {
        Map<String, String> newHeaders = new HashMap<>();
        newHeaders.put("Header1", "value1");
        newHeaders.put("Header2", "value2");

        HttpHeaders headers = HttpHeaders.create();
        headers.setAll(newHeaders);

        assertEquals("value1", headers.get("Header1"));
        assertEquals("value2", headers.get("Header2"));
    }

    @Test
    public void testSetAll_Chaining() {
        Map<String, String> newHeaders = new HashMap<>();
        newHeaders.put("Header1", "value1");

        HttpHeaders headers = HttpHeaders.create();
        HttpHeaders result = headers.setAll(newHeaders);
        assertEquals(headers, result);
        assertEquals("value1", result.get("Header1"));
    }

    // --- setIfAbsent (M8) ---

    @Test
    public void testSetIfAbsent() {
        HttpHeaders headers = HttpHeaders.create();

        HttpHeaders result = headers.setIfAbsent("User-Agent", "MyApp/1.0");
        assertEquals(headers, result);
        assertEquals("MyApp/1.0", headers.get("User-Agent"));

        // Does nothing when already present.
        headers.setIfAbsent("User-Agent", "Other/2.0");
        assertEquals("MyApp/1.0", headers.get("User-Agent"));
    }

    @Test
    public void testSetIfAbsentNullName() {
        HttpHeaders headers = HttpHeaders.create();
        assertThrows(IllegalArgumentException.class, () -> headers.setIfAbsent(null, "value"));
    }

    // --- containsHeader (M8) ---

    @Test
    public void testContainsHeader() {
        HttpHeaders headers = HttpHeaders.create();
        assertFalse(headers.containsHeader("Content-Type"));

        headers.setContentType("application/json");
        assertTrue(headers.containsHeader("Content-Type"));
        assertFalse(headers.containsHeader("Accept"));
    }

    @Test
    public void testHeaderNamesAreCaseInsensitive() {
        final HttpHeaders headers = HttpHeaders.create().set("Content-Type", "text/plain");

        assertEquals("text/plain", headers.get("content-type"));
        assertEquals("text/plain", headers.getAsString("CONTENT-TYPE"));
        assertTrue(headers.containsHeader("cOnTeNt-TyPe"));

        headers.setIfAbsent("CONTENT-TYPE", "application/xml");
        assertEquals("text/plain", headers.get("Content-Type"));

        headers.set("content-type", "application/json");
        assertEquals(1, headers.toMap().size());
        assertEquals("application/json", headers.remove("CONTENT-type"));
        assertTrue(headers.isEmpty());
    }

    // --- getFirst (M8) ---

    @Test
    public void testGetFirst() {
        HttpHeaders headers = HttpHeaders.create();
        assertNull(headers.getAsString("Accept-Encoding"));

        headers.set("Accept-Encoding", Arrays.asList("gzip", "deflate"));
        assertEquals("gzip, deflate", headers.getAsString("Accept-Encoding"));

        headers.set("X-Num", 42);
        assertEquals("42", headers.getAsString("X-Num"));
    }

    // --- get ---

    @Test
    public void testGet() {
        HttpHeaders headers = HttpHeaders.create();
        headers.set("Test-Header", "test-value");
        assertEquals("test-value", headers.get("Test-Header"));
    }

    @Test
    public void testGetNonExistent() {
        HttpHeaders headers = HttpHeaders.create();
        assertNull(headers.get("Non-Existent"));
    }

    // --- remove ---

    @Test
    public void testRemove() {
        HttpHeaders headers = HttpHeaders.create();
        headers.set("Test-Header", "test-value");
        Object removed = headers.remove("Test-Header");
        assertEquals("test-value", removed);
        assertNull(headers.get("Test-Header"));
    }

    @Test
    public void testRemoveNonExistent() {
        HttpHeaders headers = HttpHeaders.create();
        Object removed = headers.remove("Non-Existent");
        assertNull(removed);
    }

    // --- headerNames ---

    @Test
    public void testHeaderNameSet() {
        HttpHeaders headers = HttpHeaders.create();
        headers.set("Header1", "value1");
        headers.set("Header2", "value2");

        Set<String> names = headers.headerNames();
        assertNotNull(names);
        assertEquals(2, names.size());
        assertTrue(names.contains("Header1"));
        assertTrue(names.contains("Header2"));
    }

    // --- forEach ---

    @Test
    public void testForEach() {
        HttpHeaders headers = HttpHeaders.create();
        headers.set("Header1", "value1");
        headers.set("Header2", "value2");

        AtomicInteger count = new AtomicInteger(0);
        headers.forEach((name, value) -> count.incrementAndGet());
        assertEquals(2, count.get());
    }

    // --- clear ---

    @Test
    public void testClear() {
        HttpHeaders headers = HttpHeaders.create();
        headers.set("Header1", "value1");
        headers.set("Header2", "value2");

        headers.clear();
        assertTrue(headers.isEmpty());
    }

    // --- isEmpty ---

    @Test
    public void testIsEmpty() {
        HttpHeaders headers = HttpHeaders.create();
        assertTrue(headers.isEmpty());

        headers.set("Header1", "value1");
        assertFalse(headers.isEmpty());
    }

    // --- toMap ---

    @Test
    public void testToMap() {
        HttpHeaders headers = HttpHeaders.create();
        headers.set("Header1", "value1");
        headers.set("Header2", "value2");

        Map<String, Object> map = headers.toMap();
        assertNotNull(map);
        assertEquals(2, map.size());
        assertEquals("value1", map.get("Header1"));
        assertEquals("value2", map.get("Header2"));
    }

    // --- copy ---

    @Test
    public void testCopy() {
        HttpHeaders original = HttpHeaders.create();
        original.set("Header1", "value1");
        original.set("Header2", "value2");

        HttpHeaders copy = original.copy();
        assertNotNull(copy);
        assertEquals("value1", copy.get("Header1"));
        assertEquals("value2", copy.get("Header2"));

        // Verify it's a true copy
        copy.set("Header1", "modified");
        assertEquals("value1", original.get("Header1"));
        assertEquals("modified", copy.get("Header1"));
    }

    @Test
    public void testCopyWrappedImmutableMap() {
        HttpHeaders original = HttpHeaders.wrap(Map.of("Accept", "application/json"));

        HttpHeaders copy = original.copy();

        assertEquals("application/json", copy.get("Accept"));
        copy.set("User-Agent", "test");
        assertEquals("test", copy.get("User-Agent"));
        assertNull(original.get("User-Agent"));
    }

    // --- hashCode ---

    @Test
    public void testHashCode() {
        HttpHeaders headers1 = HttpHeaders.create();
        headers1.set("Header1", "value1");

        HttpHeaders headers2 = HttpHeaders.create();
        headers2.set("Header1", "value1");

        assertEquals(headers1.hashCode(), headers2.hashCode());
    }

    @Test
    public void testEqualsAndHashCodeIgnoreHeaderNameCase() {
        final HttpHeaders lowerCase = HttpHeaders.of("content-type", "application/json", "x-request-id", "123");
        final HttpHeaders mixedCase = HttpHeaders.of("Content-Type", "application/json", "X-Request-ID", "123");

        assertEquals(lowerCase, mixedCase);
        assertEquals(mixedCase, lowerCase);
        assertEquals(lowerCase.hashCode(), mixedCase.hashCode());

        assertFalse(HttpHeaders.of("a", null).equals(HttpHeaders.of("b", null)));
    }

    @Test
    public void testEqualsCountsWrappedCaseDuplicateEntries() {
        final HttpHeaders duplicatedX = HttpHeaders.wrap(Map.of("X", 1, "x", 1, "Y", 2));
        final HttpHeaders duplicatedY = HttpHeaders.wrap(Map.of("X", 1, "Y", 2, "y", 2));

        assertFalse(duplicatedX.equals(duplicatedY));
        assertFalse(duplicatedY.equals(duplicatedX));

        final HttpHeaders first = HttpHeaders.wrap(Map.of("Accept", 1, "accept", 2));
        final HttpHeaders sameEntries = HttpHeaders.wrap(Map.of("ACCEPT", 2, "aCCEPT", 1));
        assertEquals(first, sameEntries);
        assertEquals(sameEntries, first);
        assertEquals(first.hashCode(), sameEntries.hashCode());
    }

    @Test
    public void testEqualsAndHashCodeIgnoreUnicodeHeaderNameCase() {
        final HttpHeaders dottedCapitalI = HttpHeaders.of("\u0130", "value");
        final HttpHeaders asciiLowerI = HttpHeaders.of("i", "value");

        assertTrue("\u0130".equalsIgnoreCase("i"));
        assertEquals(dottedCapitalI, asciiLowerI);
        assertEquals(asciiLowerI, dottedCapitalI);
        assertEquals(dottedCapitalI.hashCode(), asciiLowerI.hashCode());
    }

    // --- equals ---

    @Test
    public void testEquals() {
        HttpHeaders headers1 = HttpHeaders.create();
        headers1.set("Header1", "value1");

        HttpHeaders headers2 = HttpHeaders.create();
        headers2.set("Header1", "value1");

        HttpHeaders headers3 = HttpHeaders.create();
        headers3.set("Header1", "different");

        assertTrue(headers1.equals(headers2));
        assertFalse(headers1.equals(headers3));
        assertFalse(headers1.equals(null));
        assertFalse(headers1.equals("string"));
    }

    @Test
    public void testEquals_Self() {
        HttpHeaders headers = HttpHeaders.create();
        headers.set("Header1", "value1");

        assertTrue(headers.equals(headers));
    }

    // --- toString ---

    @Test
    public void testToString() {
        HttpHeaders headers = HttpHeaders.create();
        headers.set("Header1", "value1");

        String str = headers.toString();
        assertNotNull(str);
        assertTrue(str.contains("Header1"));
        assertTrue(str.contains("value1"));
    }

    // --- integration / chaining tests ---

    @Test
    public void testMethodChaining() {
        HttpHeaders headers = HttpHeaders.create()
                .setContentType("application/json")
                .setAccept("application/json")
                .setUserAgent("MyApp/1.0")
                .set("X-Custom", "value");

        assertEquals("application/json", headers.get(HttpHeaders.Names.CONTENT_TYPE));
        assertEquals("application/json", headers.get(HttpHeaders.Names.ACCEPT));
        assertEquals("MyApp/1.0", headers.get(HttpHeaders.Names.USER_AGENT));
        assertEquals("value", headers.get("X-Custom"));
    }

    // --- constant tests ---

    @Test
    public void testNamesConstants() {
        assertEquals("Cache-Control", HttpHeaders.Names.CACHE_CONTROL);
        assertEquals("Content-Type", HttpHeaders.Names.CONTENT_TYPE);
        assertEquals("Content-Length", HttpHeaders.Names.CONTENT_LENGTH);
        assertEquals("Accept", HttpHeaders.Names.ACCEPT);
        assertEquals("Authorization", HttpHeaders.Names.AUTHORIZATION);
        assertEquals("User-Agent", HttpHeaders.Names.USER_AGENT);
    }

    @Test
    public void testValuesConstants() {
        assertEquals("application/x-www-form-urlencoded", HttpHeaders.Values.APPLICATION_URL_ENCODED);
        assertEquals("application/xml", HttpHeaders.Values.APPLICATION_XML);
        assertEquals("application/json", HttpHeaders.Values.APPLICATION_JSON);
        assertEquals("application/kryo", HttpHeaders.Values.APPLICATION_KRYO);
        assertEquals("text/html", HttpHeaders.Values.TEXT_HTML);
        assertEquals("text/json", HttpHeaders.Values.TEXT_JSON);
        assertEquals("text/xml", HttpHeaders.Values.TEXT_XML);
        assertEquals("image/gif", HttpHeaders.Values.IMAGE_GIF);
        assertEquals("image/jpg", HttpHeaders.Values.IMAGE_JPG);
        assertEquals("utf-8", HttpHeaders.Values.UTF_8);
    }

    @Test
    public void testReferrerPolicyValuesConstants() {
        assertEquals("no-referrer", HttpHeaders.ReferrerPolicyValues.NO_REFERRER);
        assertEquals("no-referrer-when-downgrade", HttpHeaders.ReferrerPolicyValues.NO_REFERRER_WHEN_DOWNGRADE);
        assertEquals("same-origin", HttpHeaders.ReferrerPolicyValues.SAME_ORIGIN);
        assertEquals("origin", HttpHeaders.ReferrerPolicyValues.ORIGIN);
        assertEquals("strict-origin", HttpHeaders.ReferrerPolicyValues.STRICT_ORIGIN);
        assertEquals("origin-when-cross-origin", HttpHeaders.ReferrerPolicyValues.ORIGIN_WHEN_CROSS_ORIGIN);
        assertEquals("strict-origin-when-cross-origin", HttpHeaders.ReferrerPolicyValues.STRICT_ORIGIN_WHEN_CROSS_ORIGIN);
        assertEquals("unsafe-url", HttpHeaders.ReferrerPolicyValues.UNSAFE_URL);
    }

    // --- a07 F-6: pin the documented rendering of arrays, null elements and null-valued headers ---

    @Test
    public void testValueOfArrayIsNotJoinedButRenderedAsJsonArray() {
        // Only Collections are joined; an array falls through to N.stringOf and renders as a JSON literal.
        assertEquals("[\"a\", \"b\"]", HttpHeaders.valueOf(new String[] { "a", "b" }));
        assertEquals("a, b", HttpHeaders.valueOf(Arrays.asList("a", "b")));
        assertEquals("a, b", HttpUtil.readHttpHeaderValue(Arrays.asList("a", "b")));
        assertEquals("[\"a\", \"b\"]", HttpUtil.readHttpHeaderValue(new String[] { "a", "b" }));
    }

    @Test
    public void testValueOfCollectionWithNullElementRendersLiteralNull() {
        assertEquals("a, null, b", HttpHeaders.valueOf(Arrays.asList("a", null, "b")));
        assertEquals("a, null, b", HttpUtil.readHttpHeaderValue(Arrays.asList("a", null, "b")));
        assertEquals("", HttpHeaders.valueOf(null));
        assertNull(HttpUtil.readHttpHeaderValue(null));
    }

    @Test
    public void testGetAsStringOfNullValuedHeaderIsNullWhileHeaderIsPresent() {
        final HttpHeaders headers = HttpHeaders.create().set("X-Null", (Object) null);

        assertTrue(headers.containsHeader("X-Null"));
        assertNull(headers.get("X-Null"));
        assertNull(headers.getAsString("X-Null"));

        assertFalse(headers.containsHeader("X-Missing"));
        assertNull(headers.getAsString("X-Missing"));
    }

    // ---- F99 review fix 2026-09-08: copy() must not fold case-duplicate names together ----

    @Test
    public void reviewFixes20260908_copyKeepsWrappedCaseDuplicateEntries() {
        // copy() rebuilt through setAll(..)/set(..), which folds a name onto the case-variant already
        // stored, so a wrapped map holding both "Accept" and "accept" collapsed to a single entry - and
        // equals(Object), which compares size() first and matches case-duplicates one-to-one, said false.
        final Map<String, Object> wrapped = new LinkedHashMap<>();
        wrapped.put("Accept", "a1");
        wrapped.put("accept", "a2");
        wrapped.put("X-Trace", "t");
        final HttpHeaders original = HttpHeaders.wrap(wrapped);

        final HttpHeaders copy = original.copy();

        assertEquals(3, copy.headerNames().size());
        assertEquals(original, copy);
        assertEquals(copy, original);
        assertEquals(original.hashCode(), copy.hashCode());
        assertEquals(wrapped, copy.toMap());
        // iteration order of a LinkedHashMap-backed instance is preserved
        assertEquals(Arrays.asList("Accept", "accept", "X-Trace"), new ArrayList<>(copy.headerNames()));

        // it is still an independent map (shallow: the values are the same references)
        copy.set("X-Trace", "other");
        assertEquals("t", original.get("X-Trace"));
        assertEquals("other", copy.get("X-Trace"));
        assertEquals(3, original.headerNames().size());
    }

    @Test
    public void reviewFixes20260908_copyOfStillNormalizesForeignInput() {
        // copyOf(Map) builds from foreign input and keeps folding case-duplicates through set(..).
        final Map<String, Object> foreign = new LinkedHashMap<>();
        foreign.put("Accept", "a1");
        foreign.put("accept", "a2");

        final HttpHeaders normalized = HttpHeaders.copyOf(foreign);

        assertEquals(1, normalized.headerNames().size());
        assertEquals("a2", normalized.get("Accept"));
    }

    // ---- F46 (carried over from G12) 2026-09-08: Cookie is not a comma-separated list field ----

    @Test
    public void reviewFixes20260908_cookieCollectionIsJoinedWithSemicolons() {
        // RFC 6265 5.4 puts all cookie-pairs of a request on ONE Cookie line separated by "; ";
        // the field-agnostic valueOf(Object) would comma-join them into a malformed cookie string.
        assertEquals("a=1; b=2", HttpHeaders.valueOf("Cookie", Arrays.asList("a=1", "b=2")));
        assertEquals("a=1; b=2", HttpHeaders.valueOf("cookie", Arrays.asList("a=1", "b=2")));
        assertEquals("a=1; b=2", HttpHeaders.valueOf(HttpHeaders.Names.COOKIE, Arrays.asList("a=1", "b=2")));

        // every other field keeps the comma-separated list grammar
        assertEquals("gzip, br", HttpHeaders.valueOf("Accept-Encoding", Arrays.asList("gzip", "br")));
        assertEquals("gzip, br", HttpHeaders.valueOf(null, Arrays.asList("gzip", "br")));
        assertEquals("gzip, br", HttpHeaders.valueOf("Set-Cookie", Arrays.asList("gzip", "br")));

        // non-Collection values are unaffected, whatever the field is
        assertEquals("a=1", HttpHeaders.valueOf("Cookie", "a=1"));
        assertEquals("", HttpHeaders.valueOf("Cookie", null));
        assertEquals("42", HttpHeaders.valueOf("Cookie", 42));
        assertEquals(HttpHeaders.valueOf(new Date(0)), HttpHeaders.valueOf("Cookie", new Date(0)));
    }

    @Test
    public void reviewFixes20260908_getAsStringUsesTheFieldsOwnListGrammar() {
        final HttpHeaders headers = HttpHeaders.create()
                .set(HttpHeaders.Names.COOKIE, Arrays.asList("a=1", "b=2"))
                .set("Accept-Encoding", Arrays.asList("gzip", "br"));

        assertEquals("a=1; b=2", headers.getAsString("Cookie"));
        assertEquals("a=1; b=2", headers.getAsString("COOKIE"));
        assertEquals("gzip, br", headers.getAsString("Accept-Encoding"));

        // get(..) still returns the raw stored value
        assertEquals(Arrays.asList("a=1", "b=2"), headers.get("Cookie"));
    }

    @Test
    public void testValueOfInstantMatchesHttpDateAndRejectsOverflow() {
        final java.time.Instant epoch = java.time.Instant.EPOCH;
        assertEquals("Thu, 01 Jan 1970 00:00:00 GMT", HttpHeaders.valueOf(epoch));
        assertEquals(HttpHeaders.valueOf(new Date(1700000000000L)), HttpHeaders.valueOf(java.time.Instant.ofEpochMilli(1700000000000L)));
        assertEquals(HttpHeaders.valueOf(new Date(-1000L)), HttpHeaders.valueOf(java.time.Instant.ofEpochMilli(-1000L)));
        assertThrows(ArithmeticException.class, () -> HttpHeaders.valueOf(java.time.Instant.MAX));
    }

    @Test
    public void testSetAllRejectsNullKeyAtomically() {
        final HttpHeaders headers = HttpHeaders.create().set("Existing", "1");
        final Map<String, Object> invalid = new LinkedHashMap<>();
        invalid.put("Added", "2");
        invalid.put(null, "3");

        assertThrows(IllegalArgumentException.class, () -> headers.setAll(invalid));
        assertEquals("1", headers.get("Existing"));
        assertNull(headers.get("Added"));
    }

    @Test
    public void testEqualsFastPathsAndCaseVariantDuplicates() {
        assertEquals(HttpHeaders.create(), HttpHeaders.create());
        assertEquals(HttpHeaders.wrap(Map.of()), HttpHeaders.create());

        // Exact-key fast path (including null values)
        final HttpHeaders exactA = HttpHeaders.create().set("A", "1").set("B", null).set("C", "3");
        final HttpHeaders exactB = HttpHeaders.create().set("C", "3").set("B", null).set("A", "1");
        final HttpHeaders exactDiffVal = HttpHeaders.create().set("A", "1").set("B", "not-null").set("C", "3");
        assertEquals(exactA, exactB);
        assertFalse(exactA.equals(exactDiffVal));

        // Case-variant with multiple wrapped duplicate keys (exercises swap-with-last fallback)
        final Map<String, Object> m1 = new LinkedHashMap<>();
        m1.put("X-Dup", 1);
        m1.put("x-dup", 2);
        m1.put("X-DUP", 3);
        m1.put("Other", null);
        final Map<String, Object> m2 = new LinkedHashMap<>();
        m2.put("other", null);
        m2.put("x-DUP", 3);
        m2.put("X-dup", 1);
        m2.put("x-DuP", 2);
        assertEquals(HttpHeaders.wrap(m1), HttpHeaders.wrap(m2));
        assertEquals(HttpHeaders.wrap(m2), HttpHeaders.wrap(m1));
        assertEquals(HttpHeaders.wrap(m1).hashCode(), HttpHeaders.wrap(m2).hashCode());

        m2.put("x-DuP", 99);
        assertFalse(HttpHeaders.wrap(m1).equals(HttpHeaders.wrap(m2)));
    }

}
