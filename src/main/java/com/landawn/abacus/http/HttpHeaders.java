/*
 * Copyright (C) 2016 HaiYang Li
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions and limitations under
 * the License.
 */

package com.landawn.abacus.http;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collection;
import java.util.ConcurrentModificationException;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SortedMap;
import java.util.function.BiConsumer;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.http.HttpUtil.HttpDate;
import com.landawn.abacus.util.Charsets;
import com.landawn.abacus.util.N;
import com.landawn.abacus.util.Strings;
import com.landawn.abacus.util.cs;

/**
 * A mutable container for HTTP headers with a fluent API for setting and retrieving header values.
 * This class provides convenient methods for working with common HTTP headers and exposes
 * constants for standard HTTP header field names (in {@link Names}) and common header values
 * (in {@link Values}/{@link ReferrerPolicyValues}) as defined in various RFCs.
 *
 * <p>Note: The {@link Names}, {@link Values}, and {@link ReferrerPolicyValues} constants were
 * adapted from Google Guava under Apache License 2.0 and may be modified.</p>
 *
 * <p>Headers can be set individually or in bulk, and the class converts header values to their
 * string representations on demand via {@link #valueOf(Object)}, with special handling for
 * {@link java.util.Collection}, {@link java.util.Date}, and {@link java.time.Instant} values.
 * Header-name lookup, replacement, and removal are case-insensitive, as required by HTTP.</p>
 *
 * <p><b>Thread Safety:</b> Instances are <i>not</i> thread-safe. Configure a {@code HttpHeaders}
 * instance from a single thread before sharing it with concurrent readers, or guard mutations
 * externally.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * HttpHeaders headers = HttpHeaders.create()
 *     .setContentType("application/json")
 *     .setAuthorization("Bearer token123")
 *     .setAcceptEncoding("gzip, br")
 *     .set("X-Custom-Header", "value");
 *
 * // Or create with initial values
 * HttpHeaders headers2 = HttpHeaders.of("Content-Type", "application/json",
 *                                       "Accept", "application/json");
 * }</pre>
 *
 * @see HttpClient
 * @see HttpRequest
 * @see HttpSettings
 */
public final class HttpHeaders {

    // RFC 7231 IMF-fixdate formatter with fixed English text tables (immune to CLDR locale variations and zero-padded day-of-month).
    private static final DateTimeFormatter HTTP_DATE_FORMATTER = new DateTimeFormatterBuilder()
            .appendText(ChronoField.DAY_OF_WEEK, Map.of(1L, "Mon", 2L, "Tue", 3L, "Wed", 4L, "Thu", 5L, "Fri", 6L, "Sat", 7L, "Sun"))
            .appendLiteral(", ")
            .appendValue(ChronoField.DAY_OF_MONTH, 2)
            .appendLiteral(' ')
            .appendText(ChronoField.MONTH_OF_YEAR,
                    Map.ofEntries(Map.entry(1L, "Jan"), Map.entry(2L, "Feb"), Map.entry(3L, "Mar"), Map.entry(4L, "Apr"), Map.entry(5L, "May"),
                            Map.entry(6L, "Jun"), Map.entry(7L, "Jul"), Map.entry(8L, "Aug"), Map.entry(9L, "Sep"), Map.entry(10L, "Oct"),
                            Map.entry(11L, "Nov"), Map.entry(12L, "Dec")))
            .appendLiteral(' ')
            .appendValue(ChronoField.YEAR, 4)
            .appendLiteral(' ')
            .appendValue(ChronoField.HOUR_OF_DAY, 2)
            .appendLiteral(':')
            .appendValue(ChronoField.MINUTE_OF_HOUR, 2)
            .appendLiteral(':')
            .appendValue(ChronoField.SECOND_OF_MINUTE, 2)
            .appendLiteral(" GMT")
            .toFormatter(Locale.US)
            .withZone(ZoneOffset.UTC);

    /**
     * Standard HTTP header field names as defined in various RFCs.
     * This class contains constants for all standard HTTP request and response headers.
     *
     * <p>Note: It's copied from Google Guava under Apache License 2.0 and may be modified.</p>
     *
     * <p>The constants are organized into categories:</p>
     * <ul>
     *   <li>Common headers used in both requests and responses</li>
     *   <li>Request-specific headers</li>
     *   <li>Response-specific headers</li>
     *   <li>Common non-standard headers</li>
     * </ul>
     */
    public static final class Names {

        /**
         * Private constructor to prevent instantiation of this constants class.
         */
        private Names() {
            // Utility class - prevent instantiation
        }

        // HTTP Request and Response header fields

        /** The HTTP {@code Cache-Control} header field name. */
        public static final String CACHE_CONTROL = "Cache-Control";
        /** The HTTP {@code Content-Length} header field name. */
        public static final String CONTENT_LENGTH = "Content-Length";
        /** The HTTP {@code Content-Type} header field name. */
        public static final String CONTENT_TYPE = "Content-Type";

        /** The HTTP {@code Content-Encoding} header field name. */
        public static final String CONTENT_ENCODING = "Content-Encoding";
        /** The HTTP {@code Content-Type} header field name in lowercase. */
        static final String L_CONTENT_TYPE = "content-type";
        /** The HTTP {@code Content-Encoding} header field name in lowercase. */
        static final String L_CONTENT_ENCODING = "content-encoding";

        /** The HTTP {@code Date} header field name. */
        public static final String DATE = "Date";
        /** The HTTP {@code Pragma} header field name. */
        public static final String PRAGMA = "Pragma";
        /** The HTTP {@code Via} header field name. */
        public static final String VIA = "Via";
        /** The HTTP {@code Warning} header field name. */
        public static final String WARNING = "Warning";

        // HTTP Request header fields

        /** The HTTP {@code Accept} header field name. */
        public static final String ACCEPT = "Accept";
        /** The HTTP {@code Accept} header field name in lowercase. */
        static final String L_ACCEPT = "accept";
        /** The HTTP {@code Accept-Encoding} header field name. */
        public static final String ACCEPT_ENCODING = "Accept-Encoding";
        /** The HTTP {@code Accept-Encoding} header field name in lowercase. */
        static final String L_ACCEPT_ENCODING = "accept-encoding";
        /** The HTTP {@code Accept-Charset} header field name. */
        public static final String ACCEPT_CHARSET = "Accept-Charset";
        /** The HTTP {@code Accept-Charset} header field name in lowercase. */
        static final String L_ACCEPT_CHARSET = "accept-charset";
        /** The HTTP {@code Accept-Language} header field name. */
        public static final String ACCEPT_LANGUAGE = "Accept-Language";
        /** The HTTP {@code Access-Control-Request-Headers} header field name. */
        public static final String ACCESS_CONTROL_REQUEST_HEADERS = "Access-Control-Request-Headers";
        /** The HTTP {@code Access-Control-Request-Method} header field name. */
        public static final String ACCESS_CONTROL_REQUEST_METHOD = "Access-Control-Request-Method";
        /** The HTTP {@code Authorization} header field name. */
        public static final String AUTHORIZATION = "Authorization";
        /** The HTTP {@code Connection} header field name. */
        public static final String CONNECTION = "Connection";
        /** The HTTP {@code Cookie} header field name. */
        public static final String COOKIE = "Cookie";
        /**
         * The HTTP <a href="https://tools.ietf.org/html/rfc8470">{@code Early-Data}</a> header field
         * name.
         */
        public static final String EARLY_DATA = "Early-Data";
        /** The HTTP {@code Expect} header field name. */
        public static final String EXPECT = "Expect";
        /** The HTTP {@code From} header field name. */
        public static final String FROM = "From";
        /**
         * The HTTP <a href="https://tools.ietf.org/html/rfc7239">{@code Forwarded}</a> header field name.
         */
        public static final String FORWARDED = "Forwarded";
        /**
         * The HTTP {@code Follow-Only-When-Prerender-Shown} header field name.
         */
        @Beta
        public static final String FOLLOW_ONLY_WHEN_PRERENDER_SHOWN = "Follow-Only-When-Prerender-Shown";
        /** The HTTP {@code Host} header field name. */
        public static final String HOST = "Host";
        /**
         * The HTTP <a href="https://tools.ietf.org/html/rfc7540#section-3.2.1">{@code HTTP2-Settings}
         * </a> header field name.
         */
        public static final String HTTP2_SETTINGS = "HTTP2-Settings";
        /** The HTTP {@code If-Match} header field name. */
        public static final String IF_MATCH = "If-Match";
        /** The HTTP {@code If-Modified-Since} header field name. */
        public static final String IF_MODIFIED_SINCE = "If-Modified-Since";
        /** The HTTP {@code If-None-Match} header field name. */
        public static final String IF_NONE_MATCH = "If-None-Match";
        /** The HTTP {@code If-Range} header field name. */
        public static final String IF_RANGE = "If-Range";
        /** The HTTP {@code If-Unmodified-Since} header field name. */
        public static final String IF_UNMODIFIED_SINCE = "If-Unmodified-Since";
        /** The HTTP {@code Last-Event-ID} header field name. */
        public static final String LAST_EVENT_ID = "Last-Event-ID";
        /** The HTTP {@code Max-Forwards} header field name. */
        public static final String MAX_FORWARDS = "Max-Forwards";
        /** The HTTP {@code Origin} header field name. */
        public static final String ORIGIN = "Origin";
        /** The HTTP {@code Proxy-Authorization} header field name. */
        public static final String PROXY_AUTHORIZATION = "Proxy-Authorization";
        /** The HTTP {@code Range} header field name. */
        public static final String RANGE = "Range";
        /** The HTTP {@code Referer} header field name. */
        public static final String REFERER = "Referer";
        /**
         * The HTTP <a href="https://www.w3.org/TR/referrer-policy/">{@code Referrer-Policy}</a> header
         * field name.
         */
        public static final String REFERRER_POLICY = "Referrer-Policy";

        /**
         * The HTTP <a href="https://www.w3.org/TR/service-workers/#update-algorithm">{@code
         * Service-Worker}</a> header field name.
         */
        public static final String SERVICE_WORKER = "Service-Worker";
        /** The HTTP {@code TE} header field name. */
        public static final String TE = "TE";
        /** The HTTP {@code Upgrade} header field name. */
        public static final String UPGRADE = "Upgrade";
        /** The HTTP {@code User-Agent} header field name. */
        public static final String USER_AGENT = "User-Agent";

        // HTTP Response header fields

        /** The HTTP {@code Accept-Ranges} header field name. */
        public static final String ACCEPT_RANGES = "Accept-Ranges";
        /** The HTTP {@code Access-Control-Allow-Headers} header field name. */
        public static final String ACCESS_CONTROL_ALLOW_HEADERS = "Access-Control-Allow-Headers";
        /** The HTTP {@code Access-Control-Allow-Methods} header field name. */
        public static final String ACCESS_CONTROL_ALLOW_METHODS = "Access-Control-Allow-Methods";
        /** The HTTP {@code Access-Control-Allow-Origin} header field name. */
        public static final String ACCESS_CONTROL_ALLOW_ORIGIN = "Access-Control-Allow-Origin";
        /** The HTTP {@code Access-Control-Allow-Credentials} header field name. */
        public static final String ACCESS_CONTROL_ALLOW_CREDENTIALS = "Access-Control-Allow-Credentials";
        /** The HTTP {@code Access-Control-Expose-Headers} header field name. */
        public static final String ACCESS_CONTROL_EXPOSE_HEADERS = "Access-Control-Expose-Headers";
        /** The HTTP {@code Access-Control-Max-Age} header field name. */
        public static final String ACCESS_CONTROL_MAX_AGE = "Access-Control-Max-Age";
        /** The HTTP {@code Age} header field name. */
        public static final String AGE = "Age";
        /** The HTTP {@code Allow} header field name. */
        public static final String ALLOW = "Allow";
        /** The HTTP {@code Content-Disposition} header field name. */
        public static final String CONTENT_DISPOSITION = "Content-Disposition";
        /** The HTTP {@code Content-Language} header field name. */
        public static final String CONTENT_LANGUAGE = "Content-Language";
        /** The HTTP {@code Content-Location} header field name. */
        public static final String CONTENT_LOCATION = "Content-Location";
        /** The HTTP {@code Content-MD5} header field name. */
        public static final String CONTENT_MD5 = "Content-MD5";
        /** The HTTP {@code Content-Range} header field name. */
        public static final String CONTENT_RANGE = "Content-Range";
        /**
         * The HTTP <a href="http://w3.org/TR/CSP/#content-security-policy-header-field">{@code
         * Content-Security-Policy}</a> header field name.
         */
        public static final String CONTENT_SECURITY_POLICY = "Content-Security-Policy";
        /**
         * The HTTP <a href="http://w3.org/TR/CSP/#content-security-policy-report-only-header-field">
         * {@code Content-Security-Policy-Report-Only}</a> header field name.
         */
        public static final String CONTENT_SECURITY_POLICY_REPORT_ONLY = "Content-Security-Policy-Report-Only";
        /**
         * The HTTP nonstandard {@code X-Content-Security-Policy} header field name. It was introduced in
         * <a href="https://www.w3.org/TR/2011/WD-CSP-20111129/">CSP v.1</a> and used by the Firefox until
         * version 23 and the Internet Explorer version 10. Please, use {@link #CONTENT_SECURITY_POLICY}
         * to pass the CSP.
         */
        public static final String X_CONTENT_SECURITY_POLICY = "X-Content-Security-Policy";
        /**
         * The HTTP nonstandard {@code X-Content-Security-Policy-Report-Only} header field name. It was
         * introduced in <a href="https://www.w3.org/TR/2011/WD-CSP-20111129/">CSP v.1</a> and used by the
         * Firefox until version 23 and the Internet Explorer version 10. Please, use {@link
         * #CONTENT_SECURITY_POLICY_REPORT_ONLY} to pass the CSP.
         */
        public static final String X_CONTENT_SECURITY_POLICY_REPORT_ONLY = "X-Content-Security-Policy-Report-Only";
        /**
         * The HTTP nonstandard {@code X-WebKit-CSP} header field name. It was introduced in <a
         * href="https://www.w3.org/TR/2011/WD-CSP-20111129/">CSP v.1</a> and used by the Chrome until
         * version 25. Please, use {@link #CONTENT_SECURITY_POLICY} to pass the CSP.
         */
        public static final String X_WEBKIT_CSP = "X-WebKit-CSP";
        /**
         * The HTTP nonstandard {@code X-WebKit-CSP-Report-Only} header field name. It was introduced in
         * <a href="https://www.w3.org/TR/2011/WD-CSP-20111129/">CSP v.1</a> and used by the Chrome until
         * version 25. Please, use {@link #CONTENT_SECURITY_POLICY_REPORT_ONLY} to pass the CSP.
         */
        public static final String X_WEBKIT_CSP_REPORT_ONLY = "X-WebKit-CSP-Report-Only";
        /** The HTTP {@code ETag} header field name. */
        public static final String ETAG = "ETag";
        /** The HTTP {@code Expires} header field name. */
        public static final String EXPIRES = "Expires";
        /** The HTTP {@code Last-Modified} header field name. */
        public static final String LAST_MODIFIED = "Last-Modified";
        /** The HTTP {@code Link} header field name. */
        public static final String LINK = "Link";
        /** The HTTP {@code Location} header field name. */
        public static final String LOCATION = "Location";
        /** The HTTP {@code P3P} header field name. Limited browser support. */
        public static final String P3P = "P3P";
        /** The HTTP {@code Proxy-Authenticate} header field name. */
        public static final String PROXY_AUTHENTICATE = "Proxy-Authenticate";
        /** The HTTP {@code Refresh} header field name. Non-standard header supported by most browsers. */
        public static final String REFRESH = "Refresh";
        /** The HTTP {@code Retry-After} header field name. */
        public static final String RETRY_AFTER = "Retry-After";
        /** The HTTP {@code Server} header field name. */
        public static final String SERVER = "Server";
        /**
         * The HTTP <a href="https://www.w3.org/TR/server-timing/">{@code Server-Timing}</a> header field
         * name.
         */
        public static final String SERVER_TIMING = "Server-Timing";
        /**
         * The HTTP <a href="https://www.w3.org/TR/service-workers/#update-algorithm">{@code
         * Service-Worker-Allowed}</a> header field name.
         */
        public static final String SERVICE_WORKER_ALLOWED = "Service-Worker-Allowed";
        /** The HTTP {@code Set-Cookie} header field name. */
        public static final String SET_COOKIE = "Set-Cookie";
        /** The HTTP {@code Set-Cookie2} header field name. */
        public static final String SET_COOKIE2 = "Set-Cookie2";
        /**
         * The HTTP <a href="http://tools.ietf.org/html/rfc6797#section-6.1">{@code
         * Strict-Transport-Security}</a> header field name.
         */
        public static final String STRICT_TRANSPORT_SECURITY = "Strict-Transport-Security";
        /**
         * The HTTP <a href="http://www.w3.org/TR/resource-timing/#cross-origin-resources">{@code
         * Timing-Allow-Origin}</a> header field name.
         */
        public static final String TIMING_ALLOW_ORIGIN = "Timing-Allow-Origin";
        /** The HTTP {@code Trailer} header field name. */
        public static final String TRAILER = "Trailer";
        /** The HTTP {@code Transfer-Encoding} header field name. */
        public static final String TRANSFER_ENCODING = "Transfer-Encoding";
        /** The HTTP {@code Vary} header field name. */
        public static final String VARY = "Vary";
        /** The HTTP {@code WWW-Authenticate} header field name. */
        public static final String WWW_AUTHENTICATE = "WWW-Authenticate";

        // Common, non-standard HTTP header fields

        /** The HTTP {@code DNT} header field name. */
        public static final String DNT = "DNT";
        /** The HTTP {@code X-Content-Type-Options} header field name. */
        public static final String X_CONTENT_TYPE_OPTIONS = "X-Content-Type-Options";
        /** The HTTP {@code X-Do-Not-Track} header field name. */
        public static final String X_DO_NOT_TRACK = "X-Do-Not-Track";
        /** The HTTP {@code X-Forwarded-For} header field name (superseded by {@code Forwarded}). */
        public static final String X_FORWARDED_FOR = "X-Forwarded-For";
        /** The HTTP {@code X-Forwarded-Proto} header field name. */
        public static final String X_FORWARDED_PROTO = "X-Forwarded-Proto";
        /**
         * The HTTP <a href="http://goo.gl/lQirAH">{@code X-Forwarded-Host}</a> header field name.
         */
        public static final String X_FORWARDED_HOST = "X-Forwarded-Host";
        /**
         * The HTTP <a href="http://goo.gl/YtV2at">{@code X-Forwarded-Port}</a> header field name.
         */
        public static final String X_FORWARDED_PORT = "X-Forwarded-Port";
        /** The HTTP {@code X-Frame-Options} header field name. */
        public static final String X_FRAME_OPTIONS = "X-Frame-Options";
        /** The HTTP {@code X-Powered-By} header field name. */
        public static final String X_POWERED_BY = "X-Powered-By";
        /**
         * The HTTP <a href="http://tools.ietf.org/html/draft-evans-palmer-key-pinning">{@code
         * Public-Key-Pins}</a> header field name.
         */
        @Beta
        public static final String PUBLIC_KEY_PINS = "Public-Key-Pins";
        /**
         * The HTTP <a href="http://tools.ietf.org/html/draft-evans-palmer-key-pinning">{@code
         * Public-Key-Pins-Report-Only}</a> header field name.
         */
        @Beta
        public static final String PUBLIC_KEY_PINS_REPORT_ONLY = "Public-Key-Pins-Report-Only";
        /** The HTTP {@code X-Requested-With} header field name. */
        public static final String X_REQUESTED_WITH = "X-Requested-With";
        /** The HTTP {@code X-User-IP} header field name. */
        public static final String X_USER_IP = "X-User-IP";
        /**
         * The HTTP <a href="https://goo.gl/VKpXxa">{@code X-Download-Options}</a> header field name.
         *
         * <p>When the new X-Download-Options header is present with the value {@code noopen}, the user is
         * prevented from opening a file download directly; instead, they must first save the file
         * locally.
         */
        @Beta
        public static final String X_DOWNLOAD_OPTIONS = "X-Download-Options";
        /** The HTTP {@code X-XSS-Protection} header field name. */
        public static final String X_XSS_PROTECTION = "X-XSS-Protection";
        /**
         * The HTTP <a
         * href="https://developer.mozilla.org/en-US/docs/Web/HTTP/Headers/X-DNS-Prefetch-Control">{@code
         * X-DNS-Prefetch-Control}</a> header controls DNS prefetch behavior. Value can be "on" or "off".
         * By default, DNS prefetching is "on" for HTTP pages and "off" for HTTPS pages.
         */
        public static final String X_DNS_PREFETCH_CONTROL = "X-DNS-Prefetch-Control";
        /**
         * The HTTP <a href="http://html.spec.whatwg.org/multipage/semantics.html#hyperlink-auditing">
         * {@code Ping-From}</a> header field name.
         */
        public static final String PING_FROM = "Ping-From";
        /**
         * The HTTP <a href="http://html.spec.whatwg.org/multipage/semantics.html#hyperlink-auditing">
         * {@code Ping-To}</a> header field name.
         */
        public static final String PING_TO = "Ping-To";

        /**
         * The HTTP <a href="https://github.com/mikewest/sec-metadata">{@code Sec-Metadata}</a> header
         * field name.
         */
        public static final String SEC_METADATA = "Sec-Metadata";
        /**
         * The HTTP <a href="https://tools.ietf.org/html/draft-ietf-tokbind-https">{@code
         * Sec-Token-Binding}</a> header field name.
         */
        public static final String SEC_TOKEN_BINDING = "Sec-Token-Binding";
        /**
         * The HTTP <a href="https://tools.ietf.org/html/draft-ietf-tokbind-ttrp">{@code
         * Sec-Provided-Token-Binding-ID}</a> header field name.
         */
        public static final String SEC_PROVIDED_TOKEN_BINDING_ID = "Sec-Provided-Token-Binding-ID";
        /**
         * The HTTP <a href="https://tools.ietf.org/html/draft-ietf-tokbind-ttrp">{@code
         * Sec-Referred-Token-Binding-ID}</a> header field name.
         */
        public static final String SEC_REFERRED_TOKEN_BINDING_ID = "Sec-Referred-Token-Binding-ID";

    }

    /**
     * Common HTTP header values for Content-Type and other headers.
     *
     * <p>Note: It's copied from Google Guava under Apache License 2.0 and may be modified.</p>
     */
    public static final class Values {

        /**
         * Private constructor to prevent instantiation of this constants class.
         */
        private Values() {
            // Utility class - prevent instantiation
        }

        // application/content type.
        /**
         * The default HTML form content type: {@code application/x-www-form-urlencoded}.
         */
        public static final String APPLICATION_URL_ENCODED = "application/x-www-form-urlencoded";

        /** The XML content type: {@code application/xml}. */
        public static final String APPLICATION_XML = "application/xml";

        /** The JSON content type: {@code application/json}. */
        public static final String APPLICATION_JSON = "application/json";

        /** The Kryo serialization content type: {@code application/kryo}. */
        public static final String APPLICATION_KRYO = "application/kryo";

        /** The arbitrary binary content type: {@code application/octet-stream}. */
        public static final String APPLICATION_OCTET_STREAM = "application/octet-stream";

        /** The plain text content type: {@code text/plain}. */
        public static final String TEXT_PLAIN = "text/plain";

        /** The HTML content type: {@code text/html}. */
        public static final String TEXT_HTML = "text/html";

        /** The JSON text content type: {@code text/json}. */
        public static final String TEXT_JSON = "text/json";

        /** The XML text content type: {@code text/xml}. */
        public static final String TEXT_XML = "text/xml";

        /** The GIF image content type: {@code image/gif}. */
        public static final String IMAGE_GIF = "image/gif";

        /**
         * The JPEG image content type: {@code image/jpg}.
         * Note: the IANA-registered type for JPEG is {@code image/jpeg}; this constant keeps the
         * widely-tolerated legacy alias for compatibility.
         */
        public static final String IMAGE_JPG = "image/jpg";

        /** The UTF-8 character encoding: {@code utf-8}. */
        public static final String UTF_8 = "utf-8";

    }

    /**
     * Values for the <a href="https://www.w3.org/TR/referrer-policy/">{@code Referrer-Policy}</a>
     * header.
     *
     * <p>Note: It's copied from Google Guava under Apache License 2.0 and may be modified.</p>
     */
    public static final class ReferrerPolicyValues {

        /**
         * Private constructor to prevent instantiation of this constants class.
         */
        private ReferrerPolicyValues() {
            // Utility class - prevent instantiation
        }

        /** No referrer information is sent. */
        public static final String NO_REFERRER = "no-referrer";

        /** The full URL is sent as referrer, except when navigating from HTTPS to HTTP. */
        public static final String NO_REFERRER_WHEN_DOWNGRADE = "no-referrer-when-downgrade";

        /** Send the full referrer for same-origin requests; send no referrer for cross-origin requests. */
        public static final String SAME_ORIGIN = "same-origin";

        /** Only send the origin of the document as the referrer. */
        public static final String ORIGIN = "origin";

        /** Send origin as referrer, but only when the protocol security level stays the same. */
        public static final String STRICT_ORIGIN = "strict-origin";

        /** Send full URL for same-origin, only origin for cross-origin requests. */
        public static final String ORIGIN_WHEN_CROSS_ORIGIN = "origin-when-cross-origin";

        /** Send full URL for same-origin, only origin for cross-origin with same or higher security. */
        public static final String STRICT_ORIGIN_WHEN_CROSS_ORIGIN = "strict-origin-when-cross-origin";

        /** Always send the full URL as referrer. */
        public static final String UNSAFE_URL = "unsafe-url";
    }

    final Map<String, Object> map;

    /**
     * Constructs an empty {@code HttpHeaders} backed by a new {@link HashMap}.
     * This constructor is package-private; use {@link #create()} to obtain an empty instance.
     */
    HttpHeaders() {
        map = new HashMap<>();
    }

    /**
     * Constructs an {@code HttpHeaders} backed directly by the supplied map, without copying it.
     * Subsequent changes to either the map or this instance are visible to the other.
     * This constructor is package-private; use {@link #wrap(Map)} to share a map or
     * {@link #copyOf(Map)} to take an independent snapshot.
     *
     * @param headers the map to use as the backing store; must not be {@code null}
     */
    @SuppressWarnings("rawtypes")
    HttpHeaders(final Map<String, ?> headers) {
        map = (Map) headers;
    }

    /**
     * Creates a new empty {@code HttpHeaders} instance.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpHeaders headers = HttpHeaders.create();
     * }</pre>
     *
     * @return a new empty {@code HttpHeaders} instance
     */
    public static HttpHeaders create() {
        return new HttpHeaders();
    }

    /**
     * Creates a new {@code HttpHeaders} instance with a single header.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpHeaders headers = HttpHeaders.of("Content-Type", "application/json");
     * }</pre>
     *
     * @param name the header name
     * @param value the header value (can be a {@code String}, {@code Collection}, {@code Date}, {@code Instant}, or any object)
     * @return a new {@code HttpHeaders} instance containing the specified header
     * @throws IllegalArgumentException if {@code name} is {@code null}.
     */
    public static HttpHeaders of(final String name, final Object value) throws IllegalArgumentException {
        N.checkArgNotNull(name, cs.name);

        return create().set(name, value);
    }

    /**
     * Creates a new {@code HttpHeaders} instance with two headers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpHeaders headers = HttpHeaders.of("Content-Type", "application/json",
     *                                      "Accept", "application/json");
     * }</pre>
     *
     * @param name1 the first header name
     * @param value1 the first header value
     * @param name2 the second header name
     * @param value2 the second header value
     * @return a new {@code HttpHeaders} instance containing the specified headers
     * @throws IllegalArgumentException if {@code name1} or {@code name2} is {@code null}.
     */
    public static HttpHeaders of(final String name1, final Object value1, final String name2, final Object value2) throws IllegalArgumentException {
        N.checkArgNotNull(name1, cs.name1);
        N.checkArgNotNull(name2, cs.name2);

        return create().set(name1, value1).set(name2, value2);
    }

    /**
     * Creates a new {@code HttpHeaders} instance with three headers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpHeaders headers = HttpHeaders.of("Content-Type", "application/json",
     *                                      "Accept", "application/json",
     *                                      "Authorization", "Bearer token123");
     * }</pre>
     *
     * @param name1 the first header name
     * @param value1 the first header value
     * @param name2 the second header name
     * @param value2 the second header value
     * @param name3 the third header name
     * @param value3 the third header value
     * @return a new {@code HttpHeaders} instance containing the specified headers
     * @throws IllegalArgumentException if {@code name1}, {@code name2}, or {@code name3} is {@code null}.
     */
    public static HttpHeaders of(final String name1, final Object value1, final String name2, final Object value2, final String name3, final Object value3)
            throws IllegalArgumentException {
        N.checkArgNotNull(name1, cs.name1);
        N.checkArgNotNull(name2, cs.name2);
        N.checkArgNotNull(name3, cs.name3);

        return create().set(name1, value1).set(name2, value2).set(name3, value3);
    }

    /**
     * Creates a new {@code HttpHeaders} instance backed by (wrapping) the supplied map.
     * The original map is used directly, not copied; subsequent modifications to either the map
     * or the returned {@code HttpHeaders} are visible to the other. Use {@link #copyOf(Map)} when
     * an independent snapshot is desired. Note that the supplied map must therefore be mutable
     * if you intend to call any setter or {@link #remove(String)} on the returned instance.
     *
     * <p>This method is named {@code wrap} (rather than {@code of}) to signal that it shares the
     * caller's map by reference; {@link #copyOf(Map)} is the defensive-copy counterpart.</p>
     *
     * <p>The supplied map is used as-is, without the case-insensitive name normalization that
     * {@link #set(String, Object)} performs. Header names in the map should therefore be unique
     * case-insensitively; if the map contains case-duplicate names (e.g. both {@code "Accept"}
     * and {@code "accept"}), lookup results for those names are unspecified.</p>
     *
     * <p><b>Note:</b> Setters that store non-{@code String} values (such as {@link #setContentLength(long)}
     * or {@link #set(String, Object)} with a {@code List} or numeric value) write those {@code Object} values
     * directly into the wrapped map. If you intend to mutate the returned {@code HttpHeaders} with non-{@code String}
     * values, pass a {@code Map<String, Object>} (or use {@link #copyOf(Map)}) to avoid heap pollution or
     * {@link ClassCastException}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, String> map = new HashMap<>();
     * map.put("Content-Type", "application/json");
     * HttpHeaders headers = HttpHeaders.wrap(map);
     * }</pre>
     *
     * @param headers the map of header names to values
     * @return a new {@code HttpHeaders} instance backed by the provided map
     * @throws IllegalArgumentException if {@code headers} is {@code null}.
     */
    public static HttpHeaders wrap(final Map<String, ?> headers) throws IllegalArgumentException {
        N.checkArgNotNull(headers, cs.headers);

        return new HttpHeaders(headers);
    }

    /**
     * Creates a new {@code HttpHeaders} instance with a copy of the provided headers map.
     * The headers are copied into a new mutable map; the value objects themselves are shared.
     * Unlike {@link #wrap(Map)}, this method creates a copy rather than using the original map.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, String> originalMap = new HashMap<>();
     * originalMap.put("Content-Type", "application/json");
     * HttpHeaders headers = HttpHeaders.copyOf(originalMap);
     * // Modifications to originalMap won't affect headers
     * originalMap.put("Accept", "text/plain");  // headers is unaffected
     * }</pre>
     *
     * @param headers the map of header names to values to copy
     * @return a new {@code HttpHeaders} instance with a copy of the headers
     * @throws IllegalArgumentException if {@code headers} is null or contains a null header name.
     */
    public static HttpHeaders copyOf(final Map<String, ?> headers) throws IllegalArgumentException {
        N.checkArgNotNull(headers, cs.headers);

        final Map<String, Object> copyMap = newMutableCopyMap(headers);

        return new HttpHeaders(copyMap).setAll(headers);
    }

    /**
     * Converts a header value to its string representation.
     * Handles special cases for {@link Collection} (joined with {@code ", "}), {@link Date}
     * and {@link Instant} (formatted as HTTP dates).
     * A {@code null} value is converted to an empty string. {@link String} values are returned as-is;
     * any other type is converted via {@link N#stringOf(Object) N.stringOf}.
     *
     * <p>Only {@link Collection}s are joined. An <i>array</i> is not a {@code Collection} and is
     * rendered by {@code N.stringOf} as a JSON array literal - {@code new String[] {"a", "b"}} becomes
     * {@code ["a", "b"]}, which is what would go on the wire - so pass a {@code Collection} (for
     * example {@code Arrays.asList(array)}) when a comma-joined value is intended. A {@code null}
     * element inside a {@code Collection} renders as the literal token {@code null}
     * ({@code Arrays.asList("a", null, "b")} becomes {@code a, null, b}).</p>
     *
     * <p>This overload is field-agnostic and therefore always uses the {@code ", "} separator. Not every
     * multiply-valued header field is comma-separated: use {@link #valueOf(String, Object)} when the header
     * name is known, so that a field with its own list grammar (such as {@code Cookie}) is rendered with the
     * separator its grammar requires.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String value = HttpHeaders.valueOf(Arrays.asList("gzip", "br"));  // "gzip, br"
     * String date = HttpHeaders.valueOf(new Date());                    // date is formatted as an HTTP date
     * }</pre>
     *
     * @param headerValue the header value to convert
     * @return the string representation of the header value, or an empty string if
     *         {@code headerValue} is {@code null}
     * @throws ArithmeticException if {@code headerValue} is an {@link Instant} whose epoch-millisecond value overflows a {@code long}.
     * @see #valueOf(String, Object)
     */
    public static String valueOf(final Object headerValue) throws ArithmeticException {
        if (headerValue == null) {
            return Strings.EMPTY;
        } else if (headerValue instanceof String) {
            return (String) headerValue;
        } else if (headerValue instanceof Collection) {
            return Strings.join((Collection<?>) headerValue, ", ");
        } else if (headerValue instanceof Date) {
            return HttpDate.format((Date) headerValue);
        } else if (headerValue instanceof Instant instant) {
            final long epochMilli = instant.toEpochMilli();
            return epochMilli >= 0 && epochMilli <= HttpDate.MAX_DATE ? HTTP_DATE_FORMATTER.format(instant) : HttpDate.format(new Date(epochMilli)); // NOSONAR
        } else {
            return N.stringOf(headerValue);
        }
    }

    /**
     * Converts a header value to the text of a single header line for the named field.
     * This is the field-aware form of {@link #valueOf(Object)}: it joins a {@link Collection} value with the
     * separator the field's own grammar requires, and behaves exactly like {@link #valueOf(Object)} for every
     * other value and field.
     *
     * <p>{@code Cookie} is the field whose grammar differs: RFC 6265 &sect;5.4 puts all cookie-pairs of a
     * request on a single {@code Cookie} line separated by {@code "; "}, so a comma-joined value would be a
     * malformed cookie string. All other multiply-valued fields handled here use the {@code ", "} of the
     * comma-separated list grammar (RFC 9110 &sect;5.6.1). This method does not validate whether an
     * arbitrary field permits a list; callers must supply values appropriate for that field.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpHeaders.valueOf("Accept-Encoding", Arrays.asList("gzip", "br"));  // "gzip, br"
     * HttpHeaders.valueOf("Cookie", Arrays.asList("a=1", "b=2"));           // "a=1; b=2"
     * }</pre>
     *
     * @param headerName the header field name; a {@code null} name is treated as an ordinary field
     * @param headerValue the header value to convert
     * @return the text to put on the header line, or an empty string if {@code headerValue} is {@code null}
     * @throws ArithmeticException if {@code headerValue} is an {@link Instant} whose epoch-millisecond value overflows a {@code long}.
     * @see #valueOf(Object)
     */
    public static String valueOf(final String headerName, final Object headerValue) throws ArithmeticException {
        if (headerValue instanceof Collection && Names.COOKIE.equalsIgnoreCase(headerName)) {
            return Strings.join((Collection<?>) headerValue, "; ");
        }

        return valueOf(headerValue);
    }

    /**
     * Sets the Content-Type header.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * headers.setContentType("application/json");
     * }</pre>
     *
     * @param contentType The content type value (e.g., "application/json")
     * @return This HttpHeaders instance for method chaining
     * @throws UnsupportedOperationException if the backing map does not support the requested modification.
     * @throws NullPointerException if the supplied header value is {@code null} and the backing map does not permit null values.
     */
    public HttpHeaders setContentType(final String contentType) throws UnsupportedOperationException, NullPointerException {
        set(Names.CONTENT_TYPE, contentType);

        return this;
    }

    /**
     * Sets the Content-Encoding header.
     * This header indicates what encodings have been applied to the representation,
     * typically used for compression.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * headers.setContentEncoding("gzip");
     * }</pre>
     *
     * <p>Only {@code gzip}, {@code br}, {@code snappy} and {@code lz4} are decoded by this library;
     * see {@link HttpUtil#getContentFormat(String, String)}.</p>
     *
     * @param contentEncoding The content encoding value (e.g., "gzip", "br")
     * @return This HttpHeaders instance for method chaining
     * @throws UnsupportedOperationException if the backing map does not support the requested modification.
     * @throws NullPointerException if the supplied header value is {@code null} and the backing map does not permit null values.
     */
    public HttpHeaders setContentEncoding(final String contentEncoding) throws UnsupportedOperationException, NullPointerException {
        set(Names.CONTENT_ENCODING, contentEncoding);

        return this;
    }

    /**
     * Sets the Content-Language header.
     * This header indicates the natural language(s) of the intended audience
     * for the representation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * headers.setContentLanguage("en-US");
     * headers.setContentLanguage("en-US, en-GB");
     * }</pre>
     *
     * @param contentLanguage The content language value (e.g., "en-US", "fr-FR")
     * @return This HttpHeaders instance for method chaining
     * @throws UnsupportedOperationException if the backing map does not support the requested modification.
     * @throws NullPointerException if the supplied header value is {@code null} and the backing map does not permit null values.
     */
    public HttpHeaders setContentLanguage(final String contentLanguage) throws UnsupportedOperationException, NullPointerException {
        set(Names.CONTENT_LANGUAGE, contentLanguage);

        return this;
    }

    /**
     * Sets the Content-Length header.
     * This header indicates the size of the representation in bytes (decimal number).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * headers.setContentLength(1024);
     * }</pre>
     *
     * @param contentLength The content length in bytes
     * @return This HttpHeaders instance for method chaining
     * @throws UnsupportedOperationException if the backing map does not support the requested modification.
     */
    public HttpHeaders setContentLength(final long contentLength) throws UnsupportedOperationException {
        set(Names.CONTENT_LENGTH, contentLength);

        return this;
    }

    /**
     * Sets the User-Agent header.
     * The User-Agent header identifies the client software making the request,
     * typically including application name, version, and platform information.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * headers.setUserAgent("MyApp/1.0");
     * headers.setUserAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64)");
     * }</pre>
     *
     * @param userAgent The user agent string
     * @return This HttpHeaders instance for method chaining
     * @throws UnsupportedOperationException if the backing map does not support the requested modification.
     * @throws NullPointerException if the supplied header value is {@code null} and the backing map does not permit null values.
     */
    public HttpHeaders setUserAgent(final String userAgent) throws UnsupportedOperationException, NullPointerException {
        set(Names.USER_AGENT, userAgent);

        return this;
    }

    /**
     * Sets the Cookie header.
     * The Cookie header contains stored HTTP cookies previously sent by the server.
     * Multiple name-value pairs are separated by semicolons.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * headers.setCookie("sessionId=abc123; userId=456");
     * headers.setCookie("token=xyz789");
     * }</pre>
     *
     * @param cookie The cookie string in the format "name=value; name2=value2"
     * @return This HttpHeaders instance for method chaining
     * @throws UnsupportedOperationException if the backing map does not support the requested modification.
     * @throws NullPointerException if the supplied header value is {@code null} and the backing map does not permit null values.
     */
    public HttpHeaders setCookie(final String cookie) throws UnsupportedOperationException, NullPointerException {
        set(Names.COOKIE, cookie);

        return this;
    }

    /**
     * Sets the Authorization header.
     * This header contains credentials for authenticating the client with the server.
     * Common authentication schemes include Basic (base64-encoded username:password),
     * Bearer (token-based authentication), and Digest.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * headers.setAuthorization("Bearer eyJhbGciOiJIUzI1NiIs...");
     * headers.setAuthorization("Basic dXNlcjpwYXNz");
     * }</pre>
     *
     * @param value The authorization value (e.g., "Bearer token123", "Basic credentials")
     * @return This HttpHeaders instance for method chaining
     * @throws UnsupportedOperationException if the backing map does not support the requested modification.
     * @throws NullPointerException if the supplied header value is {@code null} and the backing map does not permit null values.
     */
    public HttpHeaders setAuthorization(final String value) throws UnsupportedOperationException, NullPointerException {
        set(Names.AUTHORIZATION, value);

        return this;
    }

    /**
     * Sets the Authorization header with Basic authentication.
     * The username and password are joined with {@code ':'} and Base64-encoded using UTF-8 as per the Basic
     * authentication scheme (a {@code null} {@code username} or {@code password} is rendered literally as
     * {@code "null"} in {@code username + ":" + password}).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * headers.setBasicAuthentication("user", "pass123");
     * // Results in: Authorization: Basic dXNlcjpwYXNzMTIz
     * }</pre>
     *
     * @param username The username
     * @param password The password
     * @return This HttpHeaders instance for method chaining
     * @throws UnsupportedOperationException if the backing map does not support the requested modification.
     */
    public HttpHeaders setBasicAuthentication(final String username, final String password) throws UnsupportedOperationException {
        set(Names.AUTHORIZATION, "Basic " + Strings.base64Encode((username + ":" + password).getBytes(Charsets.UTF_8)));

        return this;
    }

    /**
     * Sets the Proxy-Authorization header.
     * This header contains credentials for authenticating the client with a proxy server.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * headers.setProxyAuthorization("Basic dXNlcjpwYXNz");
     * }</pre>
     *
     * @param value The proxy authorization value (e.g., "Basic base64credentials")
     * @return This HttpHeaders instance for method chaining
     * @throws UnsupportedOperationException if the backing map does not support the requested modification.
     * @throws NullPointerException if the supplied header value is {@code null} and the backing map does not permit null values.
     */
    public HttpHeaders setProxyAuthorization(final String value) throws UnsupportedOperationException, NullPointerException {
        set(Names.PROXY_AUTHORIZATION, value);

        return this;
    }

    /**
     * Sets the Cache-Control header.
     * This header specifies directives for caching mechanisms in both requests and responses.
     * It controls how, and for how long, the response should be cached by browsers and intermediary caches.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * headers.setCacheControl("no-cache, no-store");
     * headers.setCacheControl("max-age=3600");
     * headers.setCacheControl("public, max-age=86400");
     * }</pre>
     *
     * @param value The cache control directives (e.g., "no-cache", "max-age=3600")
     * @return This HttpHeaders instance for method chaining
     * @throws UnsupportedOperationException if the backing map does not support the requested modification.
     * @throws NullPointerException if the supplied header value is {@code null} and the backing map does not permit null values.
     */
    public HttpHeaders setCacheControl(final String value) throws UnsupportedOperationException, NullPointerException {
        set(Names.CACHE_CONTROL, value);

        return this;
    }

    /**
     * Sets the Connection header.
     * This header controls whether the network connection stays open after the current transaction.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * headers.setConnection("keep-alive");
     * headers.setConnection("close");
     * }</pre>
     *
     * @param value The connection value (e.g., "keep-alive", "close")
     * @return This HttpHeaders instance for method chaining
     * @throws UnsupportedOperationException if the backing map does not support the requested modification.
     * @throws NullPointerException if the supplied header value is {@code null} and the backing map does not permit null values.
     */
    public HttpHeaders setConnection(final String value) throws UnsupportedOperationException, NullPointerException {
        set(Names.CONNECTION, value);

        return this;
    }

    /**
     * Sets the Host header.
     * This header specifies the domain name of the server and optionally the TCP port number.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * headers.setHost("example.com");
     * headers.setHost("example.com:8080");
     * }</pre>
     *
     * @param value The host value (e.g., "example.com", "example.com:8080")
     * @return This HttpHeaders instance for method chaining
     * @throws UnsupportedOperationException if the backing map does not support the requested modification.
     * @throws NullPointerException if the supplied header value is {@code null} and the backing map does not permit null values.
     */
    public HttpHeaders setHost(final String value) throws UnsupportedOperationException, NullPointerException {
        set(Names.HOST, value);

        return this;
    }

    /**
     * Sets the From header.
     * This header contains the email address of the user making the request,
     * typically used for robot/spider identification.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * headers.setFrom("bot@example.com");
     * }</pre>
     *
     * @param value The email address of the user making the request
     * @return This HttpHeaders instance for method chaining
     * @throws UnsupportedOperationException if the backing map does not support the requested modification.
     * @throws NullPointerException if the supplied header value is {@code null} and the backing map does not permit null values.
     */
    public HttpHeaders setFrom(final String value) throws UnsupportedOperationException, NullPointerException {
        set(Names.FROM, value);

        return this;
    }

    /**
     * Sets the Accept header.
     * This header informs the server about the types of media the client can process and accept.
     * It's used for content negotiation, allowing the server to select an appropriate representation.
     * Quality values (q-factors) can be used to indicate preference order.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * headers.setAccept("application/json, text/plain");
     * headers.setAccept("application/json;q=0.9, text/plain;q=0.8");
     * }</pre>
     *
     * @param value The media types the client can accept (e.g., "application/json")
     * @return This HttpHeaders instance for method chaining
     * @throws UnsupportedOperationException if the backing map does not support the requested modification.
     * @throws NullPointerException if the supplied header value is {@code null} and the backing map does not permit null values.
     */
    public HttpHeaders setAccept(final String value) throws UnsupportedOperationException, NullPointerException {
        set(Names.ACCEPT, value);

        return this;
    }

    /**
     * Sets the Accept-Encoding header.
     * This header indicates which content encodings (typically compression algorithms)
     * the client can understand. The server can use this to compress the response,
     * reducing bandwidth and improving performance.
     *
     * <p>Advertise only codings this library can decode - {@code gzip}, {@code br}, {@code snappy},
     * {@code lz4} - when the response is to be deserialized by it. A server honouring an advertised
     * {@code deflate} (or {@code compress}, {@code zstd}) would send bytes that
     * {@link HttpUtil#wrapInputStream(java.io.InputStream, ContentFormat)} passes through undecoded.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * headers.setAcceptEncoding("gzip, br");
     * headers.setAcceptEncoding("gzip");
     * // Avoid "*" when relying on this library to decode the response.
     * }</pre>
     *
     * @param acceptEncoding The acceptable encodings (e.g., "gzip, br", "br")
     * @return This HttpHeaders instance for method chaining
     * @throws UnsupportedOperationException if the backing map does not support the requested modification.
     * @throws NullPointerException if the supplied header value is {@code null} and the backing map does not permit null values.
     */
    public HttpHeaders setAcceptEncoding(final String acceptEncoding) throws UnsupportedOperationException, NullPointerException {
        set(Names.ACCEPT_ENCODING, acceptEncoding);

        return this;
    }

    /**
     * Sets the Accept-Charset header.
     * This header indicates which character sets are acceptable in the response.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * headers.setAcceptCharset("utf-8, iso-8859-1");
     * headers.setAcceptCharset("utf-8");
     * }</pre>
     *
     * @param acceptCharset The acceptable character sets (e.g., "utf-8, iso-8859-1")
     * @return This HttpHeaders instance for method chaining
     * @throws UnsupportedOperationException if the backing map does not support the requested modification.
     * @throws NullPointerException if the supplied header value is {@code null} and the backing map does not permit null values.
     */
    public HttpHeaders setAcceptCharset(final String acceptCharset) throws UnsupportedOperationException, NullPointerException {
        set(Names.ACCEPT_CHARSET, acceptCharset);

        return this;
    }

    /**
     * Sets the Accept-Language header.
     * This header indicates which natural languages are preferred in the response.
     * Quality values (q-factors) can be used to specify preference order.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * headers.setAcceptLanguage("en-US,en;q=0.9");
     * headers.setAcceptLanguage("fr-FR");
     * }</pre>
     *
     * @param acceptLanguage The acceptable languages (e.g., "en-US,en;q=0.9", "fr-FR,fr;q=0.8,en;q=0.5")
     * @return This HttpHeaders instance for method chaining
     * @throws UnsupportedOperationException if the backing map does not support the requested modification.
     * @throws NullPointerException if the supplied header value is {@code null} and the backing map does not permit null values.
     */
    public HttpHeaders setAcceptLanguage(final String acceptLanguage) throws UnsupportedOperationException, NullPointerException {
        set(Names.ACCEPT_LANGUAGE, acceptLanguage);

        return this;
    }

    /**
     * Sets the Accept-Ranges header.
     * This header indicates whether the server accepts range requests for a resource.
     * Typically used in responses to advertise partial content support.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * headers.setAcceptRanges("bytes");
     * headers.setAcceptRanges("none");
     * }</pre>
     *
     * @param acceptRanges The acceptable range units (e.g., "bytes", "none")
     * @return This HttpHeaders instance for method chaining
     * @throws UnsupportedOperationException if the backing map does not support the requested modification.
     * @throws NullPointerException if the supplied header value is {@code null} and the backing map does not permit null values.
     */
    public HttpHeaders setAcceptRanges(final String acceptRanges) throws UnsupportedOperationException, NullPointerException {
        set(Names.ACCEPT_RANGES, acceptRanges);

        return this;
    }

    /**
     * Sets a header with the specified name and value.
     * If a header with this name already exists, it is replaced.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * headers.set("X-Custom-Header", "custom-value");
     * headers.set("X-Request-ID", UUID.randomUUID());
     * }</pre>
     *
     * @param name The header name
     * @param value The header value (can be a {@code String}, {@code Collection}, {@code Date}, {@code Instant}, or any object)
     * @return This HttpHeaders instance for method chaining
     * @throws IllegalArgumentException if {@code name} is {@code null}.
     * @throws UnsupportedOperationException if the backing map does not support the requested modification.
     * @throws NullPointerException if {@code value} is {@code null} and the backing map does not permit null values.
     */
    public HttpHeaders set(final String name, final Object value) throws IllegalArgumentException, UnsupportedOperationException, NullPointerException {
        N.checkArgNotNull(name, cs.name);

        final String storedName = findHeaderName(name);
        map.put(storedName == null ? name : storedName, value);

        return this;
    }

    /**
     * Sets a header only if it is not already present, following {@link Map#putIfAbsent} semantics.
     * The header is set when there is currently no mapping for the given name <i>or</i> when the name
     * is explicitly mapped to {@code null}; in both cases such a name is treated as absent and the new
     * value is stored. If the name is already mapped to a non-{@code null} value, this method does
     * nothing and that existing value is preserved. This is convenient for supplying defaults (e.g. a
     * default {@code User-Agent} or {@code Content-Type}) without overriding a caller-provided value.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * headers.setIfAbsent("User-Agent", "MyApp/1.0");   // set: no existing mapping
     * headers.set("X-Trace", (Object) null);
     * headers.setIfAbsent("X-Trace", "abc");           // set: previous value was null (treated as absent)
     * headers.setIfAbsent("User-Agent", "Other/2.0");  // no-op: already mapped to a non-null value
     * }</pre>
     *
     * @param name The header name
     * @param value The header value (can be a {@code String}, {@code Collection}, {@code Date}, {@code Instant}, or any object)
     * @return This HttpHeaders instance for method chaining
     * @throws IllegalArgumentException if {@code name} is {@code null}.
     * @throws UnsupportedOperationException if the backing map does not support the requested modification.
     * @throws NullPointerException if {@code value} is {@code null} and the backing map does not permit null values.
     */
    public HttpHeaders setIfAbsent(final String name, final Object value) throws IllegalArgumentException, UnsupportedOperationException, NullPointerException {
        N.checkArgNotNull(name, cs.name);

        final String storedName = findHeaderName(name);
        map.putIfAbsent(storedName == null ? name : storedName, value);

        return this;
    }

    /**
     * Sets headers in the supplied map's iteration order. Names are matched case-insensitively,
     * so the last value supplied for a name wins. Passing the backing map itself leaves it unchanged.
     *
     * <p>All names are checked for {@code null} before any header is changed. If the backing map
     * rejects a value, earlier updates remain in place. Updating an existing header counts as an
     * access in an access-ordered {@link LinkedHashMap}, even when the value is unchanged.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, String> extraHeaders = Map.of(
     *     "X-API-Key", "key123",
     *     "X-Request-ID", "req456"
     * );
     * headers.setAll(extraHeaders);
     * }</pre>
     *
     * @param m The map of header names to values; must not be {@code null}
     * @return This HttpHeaders instance for method chaining
     * @throws IllegalArgumentException if {@code m} or any key in {@code m} is {@code null}.
     * @throws UnsupportedOperationException if the backing map does not support the requested modification.
     * @throws NullPointerException if a null value is inserted into a backing map that does not permit null values.
     * @throws ClassCastException if the backing map rejects a value of the supplied type.
     */
    public HttpHeaders setAll(final Map<String, ?> m) throws IllegalArgumentException, UnsupportedOperationException, NullPointerException {
        N.checkArgNotNull(m, cs.m);

        for (final String key : m.keySet()) {
            N.checkArgNotNull(key, cs.name);
        }

        // A put into an access-ordered LinkedHashMap can invalidate the iterator even for an existing key.
        if (map == m) {
            return this;
        }

        // Either side can be a view of the same access-ordered LinkedHashMap. A plain HashMap
        // cannot reorder existing entries, and distinct direct hash maps cannot share storage.
        final Collection<? extends Map.Entry<String, ?>> entries;
        if (map.getClass() == HashMap.class
                || (map.getClass() == LinkedHashMap.class && (m.getClass() == LinkedHashMap.class || m.getClass() == HashMap.class))) {
            entries = m.entrySet();
        } else {
            // Map.Entry views can become invalid when the first put reorders the backing map.
            final List<Map.Entry<String, ?>> snapshot = new ArrayList<>(m.size());
            for (final Map.Entry<String, ?> entry : m.entrySet()) {
                snapshot.add(new AbstractMap.SimpleImmutableEntry<>(entry));
            }
            entries = snapshot;
        }

        for (final Map.Entry<String, ?> entry : entries) {
            set(entry.getKey(), entry.getValue());
        }

        return this;
    }

    /**
     * Gets the raw stored value of a header.
     * The name is matched case-insensitively, as required by HTTP. The value is returned exactly as
     * it was stored (it may be a {@code Collection}, {@code Date}, {@code Instant}, or any object);
     * use {@link #getAsString(String)} for the coerced {@code String} form.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Object contentType = headers.get("Content-Type");
     * Object same = headers.get("content-type");   // same value: lookup is case-insensitive
     * }</pre>
     *
     * @param headerName The name of the header to retrieve; a {@code null} name never matches
     * @return The header value, or {@code null} if not present (or if the header is stored with a {@code null} value)
     * @see #getAsString(String)
     */
    public Object get(final String headerName) {
        final String storedName = findHeaderName(headerName);
        return storedName == null ? null : map.get(storedName);
    }

    /**
     * Returns the value of a header coerced to its {@link String} form via {@link #valueOf(String, Object)}.
     * Unlike {@link #get(String)} (which returns the raw stored value), this applies the same
     * coercion used when writing the header to the wire: {@link Collection} values are joined with the
     * separator the named field's grammar requires ({@code "; "} for {@code Cookie}, {@code ", "} otherwise),
     * {@link Date}/{@link Instant} values are HTTP-date formatted, and a {@code null}
     * (absent) header yields {@code null}.
     *
     * <p>A header that is present but stored with a {@code null} value (for example after
     * {@code set("X", (Object) null)}) also yields {@code null} here, even though
     * {@link #containsHeader(String)} reports it as present; use {@link #containsHeader(String)} to tell
     * the two cases apart.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * headers.set("Accept-Encoding", Arrays.asList("gzip", "br"));
     * String value = headers.getAsString("Accept-Encoding");   // "gzip, br"
     *
     * headers.set("Cookie", Arrays.asList("a=1", "b=2"));
     * String cookie = headers.getAsString("Cookie");           // "a=1; b=2"
     * }</pre>
     *
     * @param headerName The name of the header to retrieve
     * @return The coerced header value, or {@code null} if the header is not present or is stored
     *         with a {@code null} value
     * @throws ArithmeticException if the header value is an {@link Instant} whose epoch-millisecond value overflows a {@code long}.
     * @see #valueOf(String, Object)
     */
    public String getAsString(final String headerName) throws ArithmeticException {
        final Object value = get(headerName);

        return value == null ? null : valueOf(headerName, value);
    }

    /**
     * Checks whether a header with the given name is present.
     * The name is matched case-insensitively, as required by HTTP. Returns {@code true} even if the
     * header is stored with a {@code null} value; a {@code null} {@code headerName} never matches
     * and returns {@code false}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * if (!headers.containsHeader("Content-Type")) {
     *     headers.setContentType("application/json");
     * }
     * }</pre>
     *
     * @param headerName The header name to check; a {@code null} name never matches
     * @return {@code true} if a header with the given name is present; {@code false} otherwise
     */
    public boolean containsHeader(final String headerName) {
        return findHeaderName(headerName) != null;
    }

    /**
     * Removes a header.
     * The name is matched case-insensitively, so the header is removed regardless of the casing it
     * was stored with. Removing an absent header is a no-op.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Object oldValue = headers.remove("X-Custom-Header");
     * }</pre>
     *
     * @param headerName The name of the header to remove; a {@code null} name never matches
     * @return The previous value associated with the header, or {@code null} if there was no mapping
     * @throws UnsupportedOperationException if the backing map does not support the requested modification.
     */
    public Object remove(final String headerName) throws UnsupportedOperationException {
        final String storedName = findHeaderName(headerName);
        return storedName == null ? null : map.remove(storedName);
    }

    private String findHeaderName(final String headerName) {
        if (headerName == null) {
            return null;
        }

        if (map.containsKey(headerName)) {
            return headerName;
        }

        for (final String storedName : map.keySet()) {
            if (storedName != null && storedName.equalsIgnoreCase(headerName)) {
                return storedName;
            }
        }

        return null;
    }

    /**
     * Returns a set of all header names in this HttpHeaders.
     * The returned set is backed by the underlying map, so changes to this HttpHeaders
     * are reflected in the set. Removing entries through the returned set also updates
     * this HttpHeaders, but adding new elements to the set is not supported.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Set<String> names = headers.headerNames();
     * for (String name : names) {
     *     System.out.println(name + ": " + headers.get(name));
     * }
     * }</pre>
     *
     * @return a set view of the header names backed by the underlying map
     */
    public Set<String> headerNames() {
        return map.keySet();
    }

    /**
     * Performs the given action for each header in this HttpHeaders.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * headers.forEach((name, value) ->
     *     System.out.println(name + ": " + value));
     * }</pre>
     *
     * @param action The action to be performed for each header.
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @throws ConcurrentModificationException if the backing map detects structural modification while invoking the action.
     * @throws RuntimeException if the action throws while processing a header.
     */
    public void forEach(final BiConsumer<? super String, ? super Object> action)
            throws IllegalArgumentException, ConcurrentModificationException, RuntimeException {
        N.checkArgNotNull(action, cs.action);

        map.forEach(action);
    }

    /**
     * Removes all headers from this HttpHeaders.
     * After this call, the HttpHeaders instance will be empty.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * headers.clear();
     * }</pre>
     *
     * @throws UnsupportedOperationException if the backing map does not support the requested modification.
     */
    public void clear() throws UnsupportedOperationException {
        map.clear();
    }

    /**
     * Checks if this HttpHeaders is empty.
     * Returns {@code true} if this HttpHeaders contains no header entries.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * if (headers.isEmpty()) {
     *     // No headers present
     * }
     * }</pre>
     *
     * @return {@code true} if this HttpHeaders contains no headers; {@code false} otherwise
     */
    public boolean isEmpty() {
        return map.isEmpty();
    }

    /**
     * Returns a new map containing all headers.
     * The returned map is a snapshot: later changes to it do not affect this {@code HttpHeaders},
     * and vice versa. Values are shared references, so mutating a stored value remains visible in both.
     * If the backing map is a {@link LinkedHashMap} or a {@link SortedMap}, its
     * current iteration order is preserved in the returned {@code LinkedHashMap} (which is not
     * itself sorted, so later insertions are appended); for other backing map types a
     * {@link HashMap} with no order guarantee is returned.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> headerMap = headers.toMap();
     * // Modifications to headerMap won't affect the original HttpHeaders
     * }</pre>
     *
     * @return a new map containing all headers
     */
    public Map<String, Object> toMap() {
        return map instanceof LinkedHashMap || map instanceof SortedMap ? new LinkedHashMap<>(map) : new HashMap<>(map);
    }

    /**
     * Creates a copy of this HttpHeaders instance.
     * The copy contains the same headers but has its own backing map, so adding, replacing or
     * removing headers on either instance leaves the other unchanged. This is a shallow copy:
     * the header <i>values</i> are the same object references in both instances.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * HttpHeaders copy = headers.copy();
     * copy.set("X-Modified", "true");   // original is not affected
     * }</pre>
     *
     * @return a new HttpHeaders instance with a copy of all headers
     */
    public HttpHeaders copy() {
        final Map<String, Object> copyMap = newMutableCopyMap(map);

        // Copy the entries verbatim rather than replaying them through set(..): set(..) folds a name
        // onto the case-variant already stored, so a wrapped map holding both "Accept" and "accept"
        // would collapse into one entry and copy().equals(this) - which equals(Object) matches such
        // case-duplicates one-to-one - would be false.
        copyMap.putAll(map);

        return new HttpHeaders(copyMap);
    }

    private static Map<String, Object> newMutableCopyMap(final Map<String, ?> source) {
        return source instanceof LinkedHashMap || source instanceof SortedMap ? LinkedHashMap.newLinkedHashMap(source.size())
                : HashMap.newHashMap(source.size());
    }

    /**
     * Computes the hash code for these headers. Header names are normalized case-insensitively,
     * consistently with lookup and {@link #equals(Object)}.
     *
     * @return the hash code value for this object
     */
    @Override
    public int hashCode() {
        int hashCode = 0;

        for (final Map.Entry<String, Object> entry : map.entrySet()) {
            final String name = entry.getKey();
            hashCode += caseInsensitiveHashCode(name) ^ Objects.hashCode(entry.getValue());
        }

        return hashCode;
    }

    private static int caseInsensitiveHashCode(final String value) {
        if (value == null) {
            return 0;
        }

        int hashCode = 0;

        for (int i = 0, len = value.length(); i < len;) {
            final char ch = value.charAt(i);
            if (ch < 128) {
                hashCode = 31 * hashCode + (ch >= 'A' && ch <= 'Z' ? (ch | 0x20) : ch);
                i++;
            } else {
                // Preserve String.equalsIgnoreCase folding (e.g. '\u0130' -> 'i') for non-ASCII characters.
                final int codePoint = value.codePointAt(i);
                final int foldedCodePoint = Character.toLowerCase(Character.toUpperCase(codePoint));
                hashCode = 31 * hashCode + foldedCodePoint;
                i += Character.charCount(codePoint);
            }
        }

        return hashCode;
    }

    /**
     * Checks if this HttpHeaders is equal to another object.
     * Two {@code HttpHeaders} instances are equal if they contain the same header names and
     * values. Header names are compared case-insensitively, as required by HTTP.
     * If a wrapped map contains names differing only in case, each name/value occurrence
     * must have a distinct matching occurrence in the other instance.
     *
     * @param obj The object to compare with
     * @return {@code true} if the objects are equal, {@code false} otherwise
     */
    @Override
    public boolean equals(final Object obj) {
        if (this == obj) {
            return true;
        }

        if (!(obj instanceof HttpHeaders other) || map.size() != other.map.size()) {
            return false;
        }

        if (map.isEmpty()) {
            return true;
        }

        // Two wrappers of the same map: equal, without iterating the map while looking keys up in it.
        if (map == other.map) {
            return true;
        }

        // Fast path for standard hash maps with matching header-name casing (avoids copying the entry set). The map
        // that is looked up must be a plain HashMap: get() on an access-ordered LinkedHashMap reorders it (and, when the
        // other side iterates a view of that same map, throws ConcurrentModificationException). The other side is only
        // iterated, so a LinkedHashMap is fine there.
        final Map<String, Object> iterated;
        final Map<String, Object> lookedUp;

        if (other.map.getClass() == HashMap.class && (map.getClass() == HashMap.class || map.getClass() == LinkedHashMap.class)) {
            iterated = map;
            lookedUp = other.map;
        } else if (map.getClass() == HashMap.class && other.map.getClass() == LinkedHashMap.class) {
            iterated = other.map;
            lookedUp = map;
        } else {
            iterated = null;
            lookedUp = null;
        }

        if (iterated != null) {
            boolean exactMatch = true;

            for (final Map.Entry<String, Object> entry : iterated.entrySet()) {
                final String key = entry.getKey();
                final Object val = entry.getValue();
                final Object otherVal = lookedUp.get(key);

                if (otherVal == null ? (val != null || !lookedUp.containsKey(key)) : !otherVal.equals(val)) {
                    exactMatch = false;
                    break;
                }
            }

            if (exactMatch) {
                return true;
            }
        }

        final List<Map.Entry<String, Object>> unmatched = new ArrayList<>(other.map.entrySet());

        for (final Map.Entry<String, Object> entry : map.entrySet()) {
            boolean matched = false;

            for (int i = 0; i < unmatched.size(); i++) {
                final Map.Entry<String, Object> candidate = unmatched.get(i);

                if ((entry.getKey() == null ? candidate.getKey() == null : entry.getKey().equalsIgnoreCase(candidate.getKey()))
                        && Objects.equals(entry.getValue(), candidate.getValue())) {
                    final int last = unmatched.size() - 1;
                    if (i != last) {
                        unmatched.set(i, unmatched.get(last));
                    }
                    unmatched.remove(last);
                    matched = true;
                    break;
                }
            }

            if (!matched) {
                return false;
            }
        }

        return true;
    }

    /**
     * Returns a string representation of this HttpHeaders.
     *
     * @return a string representation of the headers map
     */
    @Override
    public String toString() {
        return map.toString();
    }
}
