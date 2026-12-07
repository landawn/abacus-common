/*
 * ====================================================================
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 * ====================================================================
 *
 * This software consists of voluntary contributions made by many
 * individuals on behalf of the Apache Software Foundation.  For more
 * information on the Apache Software Foundation, please see
 * <a href="http://www.apache.org/">http://www.apache.org/</a>.
 */
package com.landawn.abacus.util;

import java.io.IOException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CodingErrorAction;
import java.util.AbstractMap;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.parser.ParserUtil;
import com.landawn.abacus.parser.ParserUtil.BeanInfo;
import com.landawn.abacus.parser.ParserUtil.PropInfo;

/**
 * Utility methods for URL encoding and decoding
 * operations, including query parameter encoding, form data processing, and URL component manipulation.
 * This class combines the robustness of Apache HttpComponents with enhanced functionality for modern Java
 * applications, offering component-specific percent encoding and convenient object-to-query-string conversions.
 *
 * <p>This utility addresses common challenges in web development by providing null-safe operations, flexible
 * charset handling, customizable naming policies, and seamless integration with Java objects. It supports
 * both simple string-based operations and complex object serialization to URL-encoded format, making it
 * suitable for REST API clients, web form processing, and HTTP parameter manipulation.</p>
 *
 * <p><b>Key Features:</b></p>
 * <ul>
 *   <li><b>Encoding modes:</b> HTML form encoding plus URI-component safe sets derived from RFC 2396</li>
 *   <li><b>Object Serialization:</b> Automatic conversion of Java objects to URL-encoded query strings</li>
 *   <li><b>Flexible Parsing:</b> Support for both Map-based and object-based parameter decoding</li>
 *   <li><b>Charset Support:</b> Configurable, lossless character encoding; malformed UTF-16 and characters not
 *       representable in the selected charset are rejected rather than replaced</li>
 *   <li><b>Naming Policies:</b> Customizable field naming strategies for object serialization</li>
 *   <li><b>Stateless operation:</b> Separate calls share no mutable encoding state</li>
 *   <li><b>Performance Optimized:</b> BitSet-based encoding tables and efficient string processing</li>
 *   <li><b>Null Safety:</b> Comprehensive {@code null} handling with predictable behavior</li>
 * </ul>
 *
 * <p><b>Design Philosophy:</b></p>
 * <ul>
 *   <li><b>Explicit rules:</b> Form data and URI components use distinct documented safe-character sets</li>
 *   <li><b>Developer Productivity:</b> Simplified API that handles complex encoding scenarios</li>
 *   <li><b>Performance First:</b> Optimized algorithms and pre-computed lookup tables</li>
 *   <li><b>Flexibility:</b> Support for various input types and output formats</li>
 *   <li><b>Apache Heritage:</b> Built on proven Apache HttpComponents foundations</li>
 * </ul>
 *
 * <p><b>Encoding Constants and Separators:</b></p>
 * <ul>
 *   <li><b>{@link #QP_SEP_A}:</b> Ampersand ('&amp;') separator for query parameters</li>
 *   <li><b>{@link #QP_SEP_S}:</b> Semicolon (';') separator for alternative parameter formatting</li>
 *   <li><b>{@link #NAME_VALUE_SEPARATOR}:</b> Equals ('=') separator for name-value pairs</li>
 *   <li><b>URL_ENCODER BitSet:</b> Pre-computed safe character table for URL encoding</li>
 * </ul>
 *
 * <p><b>Supported Character Sets:</b></p>
 * <ul>
 *   <li><b>Default (UTF-8):</b> Used when no charset is specified. This library always defaults to UTF-8 ({@code IOUtil.DEFAULT_CHARSET}), <b>not</b> the JVM's {@link Charset#defaultCharset()}, for cross-platform consistency</li>
 *   <li><b>UTF-8:</b> Recommended charset for modern web applications</li>
 *   <li><b>ISO-8859-1:</b> Legacy charset support for older systems</li>
 *   <li><b>Custom Charsets:</b> Any {@link Charset} supported by the JVM for decoding, and any charset with {@link Charset#canEncode()} for percent-encoding</li>
 * </ul>
 *
 * <p><b>Common Usage Patterns:</b></p>
 * <pre>{@code
 * // SearchCriteria and Person below are conventional JavaBeans with public no-arg constructors
 * // and standard property accessors.
 * // Basic object to query string encoding
 * SearchCriteria criteria = new SearchCriteria("java", "programming", 10);
 * String queryString = URLEncodedUtil.encode(criteria);
 * // Result: "query=java&category=programming&limit=10"
 *
 * // URL construction with parameters
 * String url = URLEncodedUtil.encode("/api/search", criteria);
 * // Result: "/api/search?query=java&category=programming&limit=10"
 *
 * // Custom charset and naming policy
 * String encoded = URLEncodedUtil.encode(criteria, StandardCharsets.UTF_8, NamingPolicy.SNAKE_CASE);
 * // Result: "query=java&category=programming&limit=10"
 *
 * // Decoding query strings to Maps
 * Map<String, String> params = URLEncodedUtil.decode("name=John&age=30");
 * // Result: {"name": "John", "age": "30"}
 *
 * // Decoding directly to objects
 * Person person = URLEncodedUtil.decode("name=John&age=30", Person.class);
 * // Result: Person object with name="John" and age=30
 * }</pre>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Bean property values are encoded as strings; nested objects are not flattened into paths
 * UserPreferences prefs = new UserPreferences();
 * prefs.setTheme("dark");
 * prefs.setLanguage("en");
 * prefs.getNotifications().setEmail(true);
 *
 * String encoded = URLEncodedUtil.encode(prefs, StandardCharsets.UTF_8, NamingPolicy.CAMEL_CASE);
 * // The notifications property is represented by its normal string form
 *
 * // Multimap decoding for duplicate parameter names
 * ListMultimap<String, String> params = URLEncodedUtil.decodeToMultimap("tag=java&tag=web&tag=api");
 * // Result: {"tag": ["java", "web", "api"]}
 *
 * // Custom Map supplier for specific Map implementations
 * TreeMap<String, String> sortedParams = URLEncodedUtil.decode(
 *     "c=3&a=1&b=2", StandardCharsets.UTF_8, TreeMap::new);
 * // Result: Sorted map with natural key ordering
 *
 * // Servlet-style parameter processing
 * Map<String, String[]> requestParameters = getRequestParameters();
 * UserProfile profile = URLEncodedUtil.convertToBean(
 *     requestParameters, UserProfile.class);
 * }</pre>
 *
 * <p><b>Method Categories:</b></p>
 * <ul>
 *   <li><b>Encoding Methods:</b> Convert objects and parameters to URL-encoded strings</li>
 *   <li><b>URL Construction:</b> Combine base URLs with encoded parameter strings</li>
 *   <li><b>Decoding Methods:</b> Parse URL-encoded strings into Maps or objects</li>
 *   <li><b>Specialized Encoding:</b> Component-specific encoding (user info, path, query)</li>
 *   <li><b>Stream Processing:</b> Methods accepting Appendable for memory-efficient output</li>
 * </ul>
 *
 * <p><b>Object Serialization Support:</b></p>
 * <ul>
 *   <li><b>Bean Properties:</b> Automatic discovery and encoding of JavaBean properties</li>
 *   <li><b>Bean Access:</b> Properties are discovered through the library's JavaBean metadata</li>
 *   <li><b>Value Handling:</b> Map values, array-pair values, and bean property values are converted with their normal string representation</li>
 *   <li><b>Null Values:</b> Null bean properties are omitted; explicit null Map/array values are encoded as valueless tokens (the name only, matching how decode parses a token without {@code '='})</li>
 *   <li><b>Type Conversion:</b> Automatic conversion of primitive and wrapper types</li>
 * </ul>
 *
 * <p><b>Naming Policy Integration:</b> the supported policies are the values of the
 * {@link NamingPolicy} enum:</p>
 * <ul>
 *   <li><b>CAMEL_CASE:</b> Convert Map keys and {@code Object[]} names to camelCase format; bean property names are kept
 *       verbatim, as {@link Beans} does for this policy</li>
 *   <li><b>UPPER_CAMEL_CASE:</b> Convert to UpperCamelCase (Pascal case) format</li>
 *   <li><b>SNAKE_CASE:</b> Convert to snake_case format</li>
 *   <li><b>SCREAMING_SNAKE_CASE:</b> Convert to SCREAMING_SNAKE_CASE format</li>
 *   <li><b>KEBAB_CASE:</b> Convert to kebab-case format</li>
 *   <li><b>NO_CHANGE:</b> Preserve original property names</li>
 * </ul>
 *
 * <p><b>URL Component Encoding:</b></p>
 * <ul>
 *   <li><b>Query Parameters:</b> Standard form field encoding with '+' for spaces</li>
 *   <li><b>Path Components:</b> Path-specific encoding preserving directory structure</li>
 *   <li><b>User Info:</b> Encoding for username:password components in URLs</li>
 *   <li><b>Generic URI:</b> Component encoding using the documented RFC 2396-era safe sets</li>
 * </ul>
 *
 * <p><b>Performance Characteristics:</b></p>
 * <ul>
 *   <li><b>BitSet Optimization:</b> O(1) character safety lookup using pre-computed tables</li>
 *   <li><b>StringBuilder Usage:</b> Efficient string building for large parameter sets</li>
 *   <li><b>Streaming Support:</b> Memory-efficient processing via Appendable interface</li>
 *   <li><b>Reflection Caching:</b> Cached BeanInfo objects for repeated object processing</li>
 *   <li><b>Charset Efficiency:</b> Optimized byte-to-character conversions</li>
 * </ul>
 *
 * <p><b>Thread Safety and Concurrency:</b></p>
 * <ul>
 *   <li><b>Internal State:</b> Encoding tables are initialized once and are not mutated afterward</li>
 *   <li><b>Caller State:</b> A caller must not concurrently mutate an input Map/bean or a supplied Appendable</li>
 * </ul>
 *
 * <p><b>Error Handling:</b></p>
 * <ul>
 *   <li><b>UncheckedIOException:</b> Wraps IOException from Appendable operations</li>
 *   <li><b>IllegalArgumentException:</b> Thrown for invalid argument shapes or unsupported target types</li>
 *   <li><b>UnsupportedOperationException:</b> Thrown when percent-encoding requires a decode-only charset</li>
 *   <li><b>NullPointerException:</b> A destination map rejects a decoded {@code null} value</li>
 *   <li><b>Charset Fallback:</b> A {@code null} charset is handled gracefully with a fallback to UTF-8</li>
 * </ul>
 *
 * <p><b>Encoding Standards:</b></p>
 * <ul>
 *   <li><b>URI components:</b> Percent encoding with safe sets inherited from Apache HttpComponents and RFC 2396</li>
 *   <li><b>HTML Forms:</b> application/x-www-form-urlencoded format support</li>
 *   <li><b>Query Parameters:</b> Standard web form parameter encoding/decoding</li>
 *   <li><b>Character Encoding:</b> Proper Unicode support with configurable charsets</li>
 * </ul>
 *
 * <p><b>Integration with Web Frameworks:</b></p>
 * <ul>
 *   <li><b>Servlet API:</b> Conversion from the {@code Map<String, String[]>} shape returned by servlet requests</li>
 *   <li><b>Spring Framework:</b> Compatible with Spring's parameter binding mechanisms</li>
 *   <li><b>JAX-RS:</b> Suitable for REST client parameter encoding</li>
 *   <li><b>HTTP Clients:</b> Integration with Apache HttpClient, OkHttp, and others</li>
 * </ul>
 *
 * <p><b>Best Practices:</b></p>
 * <ul>
 *   <li>Always specify charset explicitly for cross-platform compatibility</li>
 *   <li>Use UTF-8 encoding for modern web applications to ensure Unicode support</li>
 *   <li>Use Map or flat JavaBean inputs for structured parameter sets</li>
 *   <li>Use appropriate naming policies to match API expectations</li>
 *   <li>Bean metadata is cached internally for repeated processing of the same type</li>
 *   <li>Use streaming methods (Appendable) for very large parameter sets</li>
 *   <li>Validate decoded objects to ensure data integrity and security</li>
 * </ul>
 *
 * <p><b>Common Anti-Patterns to Avoid:</b></p>
 * <ul>
 *   <li>Manual string concatenation for query parameter building</li>
 *   <li>Ignoring character encoding issues in international applications</li>
 *   <li>Using platform default charset instead of explicitly specifying UTF-8</li>
 *   <li>Assuming all query parameters have single values (use multimap when appropriate)</li>
 *   <li>Not validating decoded object properties for security vulnerabilities</li>
 *   <li>Repeatedly encoding the same object types without utilizing caching mechanisms</li>
 * </ul>
 *
 * <p><b>Security Considerations:</b></p>
 * <ul>
 *   <li><b>Input Validation:</b> Always validate decoded parameters before use</li>
 *   <li><b>Context:</b> Percent encoding is not a substitute for validating schemes, hosts, paths, or redirect targets</li>
 *   <li><b>Character Sets:</b> Use the same explicit charset at both ends to avoid ambiguous decoding</li>
 *   <li><b>Length Limits:</b> Consider implementing parameter length limits for DoS prevention</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * Map<String, Object> parameters = new LinkedHashMap<>();
 * parameters.put("searchTerm", "Java & XML");
 * parameters.put("page", 2);
 *
 * String url = URLEncodedUtil.encode("https://api.example.com/search", parameters,
 *         StandardCharsets.UTF_8, NamingPolicy.SNAKE_CASE);
 * // url: "https://api.example.com/search?search_term=Java+%26+XML&page=2"
 * }</pre>
 *
 * <p><b>Comparison with Alternative Approaches:</b></p>
 * <ul>
 *   <li><b>vs. URLEncoder/URLDecoder:</b> More features and object support vs. basic string encoding</li>
 *   <li><b>vs. Spring UriComponentsBuilder:</b> Lightweight and focused vs. comprehensive URI building</li>
 *   <li><b>vs. Apache HttpClient:</b> Specialized for URL encoding vs. full HTTP client functionality</li>
 *   <li><b>vs. Manual String Building:</b> Centralized percent-encoding instead of ad hoc concatenation</li>
 * </ul>
 *
 * <p><b>Attribution:</b>
 * This class includes code adapted from Apache HttpComponents under the Apache License 2.0.
 * Methods from these libraries may have been modified for consistency, performance optimization, and null-safety enhancement.</p>
 *
 * @see java.net.URLEncoder
 * @see java.net.URLDecoder
 * @see java.nio.charset.Charset
 * @see java.nio.charset.StandardCharsets
 * @see com.landawn.abacus.util.NamingPolicy
 * @see com.landawn.abacus.util.ListMultimap
 * @see com.landawn.abacus.util.Splitter
 * @see <a href="https://tools.ietf.org/html/rfc3986">RFC 3986: Uniform Resource Identifier (URI): Generic Syntax</a>
 * @see <a href="https://www.w3.org/TR/html401/interact/forms.html#h-17.13.4.1">HTML 4.01 Form Content Types</a>
 * @see <a href="https://hc.apache.org/">Apache HttpComponents</a>
 */
public final class URLEncodedUtil {
    /**
     * The constant representing the ampersand character ('&amp;') used as a separator in URL query parameters.
     */
    public static final char QP_SEP_A = '&';

    /**
     * The constant representing the semicolon character (';') used as a separator in URL query parameters.
     */
    public static final char QP_SEP_S = ';';

    /**
     * The constant representing the equals character ('=') used as a name-value separator in URL query parameters.
     */
    public static final String NAME_VALUE_SEPARATOR = "=";

    /**
     * Unreserved characters, i.e., alphanumeric, plus: {@code _ - ! . ~ ' ( ) *}
     *
     * <p>This list is the same as the {@code unreserved} list in <a href="http://www.ietf.org/rfc/rfc2396.txt">RFC
     * 2396</a>.</p>
     */
    private static final BitSet UNRESERVED = new BitSet(256);

    /**
     * Punctuation characters: , ; : $ &amp; + =
     *
     * <p>These are the additional characters allowed by userinfo.</p>
     */
    private static final BitSet PUNCT = new BitSet(256);

    /**
     * Characters which are safe to use in userinfo, i.e., {@link #UNRESERVED} plus {@link #PUNCT}
     */
    private static final BitSet USERINFO = new BitSet(256);

    /**
     * Characters which are safe to use in a path, i.e., {@link #UNRESERVED} plus {@link #PUNCT} plus / @
     */
    private static final BitSet PATH_SAFE = new BitSet(256);

    /**
     * Characters which are safe to use in a urlQuery or a fragment, i.e., {@link #RESERVED} plus {@link #UNRESERVED}
     */
    private static final BitSet URIC = new BitSet(256);

    /**
     * Reserved characters, i.e., {@code ;/?:@&=+$,[]}
     *
     * <p>This list is the same as the {@code reserved} list in <a href="http://www.ietf.org/rfc/rfc2396.txt">RFC 2396</a>
     * as augmented by <a href="http://www.ietf.org/rfc/rfc2732.txt">RFC 2732</a>.</p>
     */
    private static final BitSet RESERVED = new BitSet(256);

    /**
     * Safe characters for x-www-form-urlencoded data, as per java.net.URLEncoder and browser behaviour, i.e.
     * alphanumeric plus {@code "-", "_", ".", "*"}
     */
    private static final BitSet URL_ENCODER = new BitSet(256);

    static {
        // unreserved chars
        // alpha characters
        for (int i = 'a'; i <= 'z'; i++) {
            UNRESERVED.set(i);
        }

        for (int i = 'A'; i <= 'Z'; i++) {
            UNRESERVED.set(i);
        }

        // numeric characters
        for (int i = '0'; i <= '9'; i++) {
            UNRESERVED.set(i);
        }

        UNRESERVED.set('_'); // these are the characters of the "mark" list
        UNRESERVED.set('-');
        UNRESERVED.set('.');
        UNRESERVED.set('*');
        URL_ENCODER.or(UNRESERVED); // skip remaining unreserved characters
        UNRESERVED.set('!');
        UNRESERVED.set('~');
        UNRESERVED.set('\'');
        UNRESERVED.set('(');
        UNRESERVED.set(')');
        // punct chars
        PUNCT.set(',');
        PUNCT.set(';');
        PUNCT.set(':');
        PUNCT.set('$');
        PUNCT.set('&');
        PUNCT.set('+');
        PUNCT.set('=');
        // Safe for userinfo
        USERINFO.or(UNRESERVED);
        USERINFO.or(PUNCT);

        // URL path safe
        PATH_SAFE.or(UNRESERVED);
        PATH_SAFE.set('/'); // segment separator
        PATH_SAFE.set(';'); // param separator
        PATH_SAFE.set(':'); // rest as per list in 2396, i.e., : @ & = + $ ,
        PATH_SAFE.set('@');
        PATH_SAFE.set('&');
        PATH_SAFE.set('=');
        PATH_SAFE.set('+');
        PATH_SAFE.set('$');
        PATH_SAFE.set(',');

        RESERVED.set(';');
        RESERVED.set('/');
        RESERVED.set('?');
        RESERVED.set(':');
        RESERVED.set('@');
        RESERVED.set('&');
        RESERVED.set('=');
        RESERVED.set('+');
        RESERVED.set('$');
        RESERVED.set(',');
        RESERVED.set('['); // added by RFC 2732
        RESERVED.set(']'); // added by RFC 2732

        URIC.or(RESERVED);
        URIC.or(UNRESERVED);
    }

    private static final int RADIX = 16;

    private static final char[] UPPER_HEX_DIGITS = "0123456789ABCDEF".toCharArray();

    private URLEncodedUtil() {
        // Utility class - prevent instantiation
    }

    /**
     * Encodes the provided parameters into a URL-encoded query string using UTF-8.
     *
     * <p>This method accepts various parameter formats:</p>
     * <ul>
     * <li>{@code Map<String, ?>}: non-null String keys and their values are encoded as name=value pairs</li>
     * <li>JavaBean: Bean properties are encoded with their original names ({@link NamingPolicy#NO_CHANGE})</li>
     * <li>{@code Object[]}: pairs of non-null String names and arbitrary values (must have even length)</li>
     * <li>{@code CharSequence}: if it contains {@code '='} it is taken to be an ALREADY-ENCODED query string and is
     *     appended verbatim (nothing is escaped, and duplicate names are preserved); otherwise it is encoded as a
     *     single form field. See the {@code parameters} note below.</li>
     * <li>Any other value - including a primitive array (an {@code int[]} is not an {@code Object[]}), a
     *     {@code Collection} and a bare scalar - is converted with {@link N#stringOf(Object)} and encoded as a
     *     single valueless form field (the text only, with no {@code '='} and no value); it is NOT split into
     *     name/value pairs.</li>
     * </ul>
     * <p>Characters are percent-encoded according to application/x-www-form-urlencoded rules, where spaces become '+'.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> params = new LinkedHashMap<>();
     * params.put("name", "John Doe");
     * params.put("age", 30);
     * String query = URLEncodedUtil.encode(params);
     * // query: "name=John+Doe&age=30"
     * }</pre>
     *
     * <p><b>Note:</b> This overload applies {@link NamingPolicy#NO_CHANGE} as the naming policy, so Map keys,
     * {@code Object[]} names, and bean property names are emitted verbatim ({@code first_name} stays
     * {@code first_name}). To rewrite names, use
     * {@link #encode(Object, Charset, NamingPolicy)} with another policy such as {@link NamingPolicy#CAMEL_CASE}.</p>
     *
     * @param parameters the parameters to encode (Map, bean, Object array pairs, String, or any other value); may be
     *        {@code null}. A {@code CharSequence} containing {@code '='} is treated as an already URL-encoded
     *        query string and appended verbatim; one without {@code '='} is encoded as a single form field.
     *        Any other value - including a primitive array and a {@code Collection} - is converted with
     *        {@link N#stringOf(Object)} and encoded as a single valueless form field; it is NOT split into
     *        name/value pairs.
     * @return a URL-encoded query string (e.g., "name=John+Doe&amp;age=30"); returns empty string if {@code parameters} is {@code null}.
     * @throws IllegalArgumentException if a Map key or {@code Object[]} name element is {@code null}, an
     *         {@code Object[]} has odd length, an effective name is empty and its value is null, or text to encode
     *         contains malformed UTF-16
     * @throws ClassCastException if a non-null Map key or {@code Object[]} name element is not a String
     * @see #encode(Object, Charset)
     * @see #encode(Object, Charset, NamingPolicy)
     * @see URLEncoder#encode(String, Charset)
     */
    public static String encode(final Object parameters) throws IllegalArgumentException, ClassCastException {
        return encode(parameters, IOUtil.DEFAULT_CHARSET);
    }

    /**
     * Encodes the provided parameters into a URL-encoded query string using the specified charset.
     *
     * <p>This method accepts various parameter formats:</p>
     * <ul>
     * <li>{@code Map<String, ?>}: non-null String keys and their values are encoded as name=value pairs</li>
     * <li>JavaBean: Bean properties are encoded with their original names ({@link NamingPolicy#NO_CHANGE})</li>
     * <li>{@code Object[]}: pairs of non-null String names and arbitrary values (must have even length)</li>
     * <li>{@code CharSequence}: if it contains {@code '='} it is taken to be an ALREADY-ENCODED query string and is
     *     appended verbatim (nothing is escaped, and duplicate names are preserved); otherwise it is encoded as a
     *     single form field. See the {@code parameters} note below.</li>
     * <li>Any other value - including a primitive array (an {@code int[]} is not an {@code Object[]}), a
     *     {@code Collection} and a bare scalar - is converted with {@link N#stringOf(Object)} and encoded as a
     *     single valueless form field (the text only, with no {@code '='} and no value); it is NOT split into
     *     name/value pairs.</li>
     * </ul>
     * <p>Characters are percent-encoded using the specified charset according to application/x-www-form-urlencoded rules.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> params = Map.of("name", "中文");
     * String query = URLEncodedUtil.encode(params, StandardCharsets.UTF_8);
     * // query: "name=%E4%B8%AD%E6%96%87"
     * }</pre>
     *
     * <p><b>Note:</b> This overload applies {@link NamingPolicy#NO_CHANGE} as the naming policy, so Map keys,
     * {@code Object[]} names, and bean property names are emitted verbatim ({@code first_name} stays
     * {@code first_name}). To rewrite names, use
     * {@link #encode(Object, Charset, NamingPolicy)} with another policy such as {@link NamingPolicy#CAMEL_CASE}.</p>
     *
     * @param parameters the parameters to encode (Map, bean, Object array pairs, String, or any other value); may be
     *        {@code null}. A {@code CharSequence} containing {@code '='} is treated as an already URL-encoded
     *        query string and appended verbatim; one without {@code '='} is encoded as a single form field.
     *        Any other value - including a primitive array and a {@code Collection} - is converted with
     *        {@link N#stringOf(Object)} and encoded as a single valueless form field; it is NOT split into
     *        name/value pairs.
     * @param charset the charset to use for percent-encoding; if {@code null}, defaults to UTF-8.
     * @return a URL-encoded query string; returns empty string if {@code parameters} is {@code null}.
     * @throws IllegalArgumentException if a Map key or {@code Object[]} name element is {@code null}, an
     *         {@code Object[]} has odd length, an effective name is empty and its value is null, or text to encode contains malformed UTF-16 or a character that
     *         {@code charset} cannot represent
     * @throws ClassCastException if a non-null Map key or {@code Object[]} name element is not a String
     * @throws UnsupportedOperationException if a character requires percent-encoding and {@code charset} cannot encode
     *         ({@link Charset#canEncode()} is {@code false}, as for {@code ISO-2022-CN})
     * @see #encode(Object)
     * @see #encode(Object, Charset, NamingPolicy)
     * @see URLEncoder#encode(String, Charset)
     */
    public static String encode(final Object parameters, final Charset charset)
            throws IllegalArgumentException, ClassCastException, UnsupportedOperationException {
        return encode(parameters, charset, NamingPolicy.NO_CHANGE);
    }

    /**
     * Encodes the provided parameters into a URL-encoded query string using the specified charset and naming policy.
     *
     * <p>This method accepts various parameter formats:</p>
     * <ul>
     * <li>{@code Map<String, ?>}: non-null String keys and arbitrary values are encoded as name=value pairs (keys transformed by naming policy)</li>
     * <li>JavaBean: Bean properties are encoded with names transformed according to the naming policy</li>
     * <li>{@code Object[]}: pairs of non-null String names and arbitrary values (must have even length; names transformed by naming policy)</li>
     * <li>{@code CharSequence}: if it contains {@code '='} it is taken to be an ALREADY-ENCODED query string and is
     *     appended verbatim (nothing is escaped, and duplicate names are preserved); otherwise it is encoded as a
     *     single form field. See the {@code parameters} note below.</li>
     * <li>Any other value - including a primitive array (an {@code int[]} is not an {@code Object[]}), a
     *     {@code Collection} and a bare scalar - is converted with {@link N#stringOf(Object)} and encoded as a
     *     single valueless form field (the text only, with no {@code '='} and no value); it is NOT split into
     *     name/value pairs.</li>
     * </ul>
     * <p>Characters are percent-encoded using the specified charset according to application/x-www-form-urlencoded rules.
     * A {@code null} Map value or {@code Object[]} value element is encoded as a valueless token (the name only,
     * without {@code '='}), matching how {@link #decode(String)} parses such a token, so a decode&rarr;encode round trip
     * preserves {@code null}. An empty effective name with a null value is rejected because its empty token would disappear on decoding. A String value of {@code "null"} is encoded as {@code name=null}. Null JavaBean
     * properties are omitted.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> user = new LinkedHashMap<>();
     * user.put("firstName", "John");
     * user.put("userAge", 30);
     * String query = URLEncodedUtil.encode(user, StandardCharsets.UTF_8, NamingPolicy.SNAKE_CASE);
     * // query: "first_name=John&user_age=30"
     * }</pre>
     *
     * @param parameters the parameters to encode (Map, bean, Object array pairs, String, or any other value); may be
     *        {@code null}. A {@code CharSequence} containing {@code '='} is treated as an already URL-encoded
     *        query string and appended verbatim; one without {@code '='} is encoded as a single form field.
     *        Any other value - including a primitive array and a {@code Collection} - is converted with
     *        {@link N#stringOf(Object)} and encoded as a single valueless form field; it is NOT split into
     *        name/value pairs.
     * @param charset the charset to use for percent-encoding; if {@code null}, defaults to UTF-8.
     * @param namingPolicy the naming policy to transform property/key names (e.g., CAMEL_CASE, SCREAMING_SNAKE_CASE);
     *                     if {@code null} or NO_CHANGE, names are not transformed. Bean property names are also kept
     *                     verbatim under CAMEL_CASE (the {@link Beans} convention); it converts only Map keys and
     *                     {@code Object[]} names.
     * @return a URL-encoded query string; returns empty string if {@code parameters} is {@code null}.
     * @throws IllegalArgumentException if a Map key or {@code Object[]} name element is {@code null}, an
     *         {@code Object[]} has odd length, an effective name is empty and its value is null, or text to encode contains malformed UTF-16 or a character that
     *         {@code charset} cannot represent
     * @throws ClassCastException if a non-null Map key or {@code Object[]} name element is not a String
     * @throws UnsupportedOperationException if a character requires percent-encoding and {@code charset} cannot encode
     *         ({@link Charset#canEncode()} is {@code false}, as for {@code ISO-2022-CN})
     * @see #encode(Object, Charset)
     */
    public static String encode(final Object parameters, final Charset charset, final NamingPolicy namingPolicy)
            throws IllegalArgumentException, ClassCastException, UnsupportedOperationException {
        if (parameters == null) {
            return Strings.EMPTY;
        }

        final StringBuilder sb = Objectory.createStringBuilder();

        try {
            encode(parameters, charset, namingPolicy, sb);

            return sb.toString();
        } finally {
            Objectory.recycle(sb);
        }
    }

    /**
     * Encodes parameters and appends them to a URL as a query string using UTF-8.
     * <p>
     * This method takes a base URL and parameters, encodes the parameters according to
     * application/x-www-form-urlencoded rules, and appends them to the URL with a '?' separator.
     * If the URL already contains a '?' the encoded parameters are joined with <i>&amp;</i>. Any fragment
     * identifier ({@code #...}) in the URL is preserved and placed after the encoded parameters.
     * If {@code parameters} is a {@code CharSequence} containing {@code '='}, it is treated as an
     * already URL-encoded query string and appended verbatim (duplicate parameter names are preserved).
     * If {@code parameters} is {@code null}, an empty Map, an empty CharSequence, an empty Object array, or an
     * object whose encodable fields are all omitted (for example, an all-null bean), the original URL is returned
     * unchanged.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> params = new LinkedHashMap<>();
     * params.put("q", "java url encoding");
     * params.put("page", 1);
     * String fullUrl = URLEncodedUtil.encode("http://search.example.com", params);
     * // fullUrl: "http://search.example.com?q=java+url+encoding&page=1"
     * }</pre>
     *
     * <p><b>Note:</b> This overload applies {@link NamingPolicy#NO_CHANGE} as the naming policy, so Map keys,
     * {@code Object[]} names, and bean property names are emitted verbatim ({@code first_name} stays
     * {@code first_name}). To rewrite names, use
     * {@link #encode(String, Object, Charset, NamingPolicy)} with another policy such as {@link NamingPolicy#CAMEL_CASE}.</p>
     *
     * @param url the base URL to which the query string will be appended (e.g., "http://example.com/path").
     * @param parameters the parameters to encode and append (Map, bean, Object array pairs, String, or any other
     *        value); may be {@code null}. Any other value - including a primitive array and a {@code Collection} -
     *        is converted with {@link N#stringOf(Object)} and encoded as a single valueless form field; it is NOT
     *        split into name/value pairs. An empty {@code Collection} or empty primitive array is therefore
     *        <b>not</b> one of the empty cases below - it encodes as the text {@code []}.
     * @return the URL with the encoded query string appended (e.g., "http://example.com/path?name=value");
     *         returns the original URL if {@code parameters} is {@code null}, an empty {@code Map},
     *         an empty {@code CharSequence}, an empty {@code Object[]}, or otherwise produces no encoded fields.
     * @throws IllegalArgumentException if {@code url}, a Map key, or an {@code Object[]} name element is
     *         {@code null}; if an {@code Object[]} has odd length; if an effective name is empty and its value
     *         is {@code null}; or if text to encode contains malformed UTF-16.
     * @throws ClassCastException if a non-null Map key or {@code Object[]} name element is not a String
     * @see #encode(String, Object, Charset)
     * @see #encode(Object)
     */
    public static String encode(final String url, final Object parameters) throws IllegalArgumentException, ClassCastException {
        return encode(url, parameters, IOUtil.DEFAULT_CHARSET);
    }

    /**
     * Encodes parameters and appends them to a URL as a query string using the specified charset.
     * <p>
     * This method takes a base URL and parameters, encodes the parameters using the specified charset
     * according to application/x-www-form-urlencoded rules, and appends them to the URL with a '?'
     * separator. If the URL already contains a '?' the encoded parameters are joined with <i>&amp;</i>. Any
     * fragment identifier ({@code #...}) in the URL is preserved and placed after the encoded parameters.
     * If {@code parameters} is a {@code CharSequence} containing {@code '='}, it is treated as an
     * already URL-encoded query string and appended verbatim (duplicate parameter names are preserved).
     * If {@code parameters} is {@code null}, an empty Map, an empty CharSequence, an empty Object array, or an
     * object whose encodable fields are all omitted (for example, an all-null bean), the original URL is returned
     * unchanged.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> params = Map.of("name", "中文");
     * String fullUrl = URLEncodedUtil.encode("http://example.com", params, StandardCharsets.UTF_8);
     * // fullUrl: "http://example.com?name=%E4%B8%AD%E6%96%87"
     * }</pre>
     *
     * <p><b>Note:</b> This overload applies {@link NamingPolicy#NO_CHANGE} as the naming policy, so Map keys,
     * {@code Object[]} names, and bean property names are emitted verbatim ({@code first_name} stays
     * {@code first_name}). To rewrite names, use
     * {@link #encode(String, Object, Charset, NamingPolicy)} with another policy such as {@link NamingPolicy#CAMEL_CASE}.</p>
     *
     * @param url the base URL to which the query string will be appended.
     * @param parameters the parameters to encode and append (Map, bean, Object array pairs, String, or any other
     *        value); may be {@code null}. Any other value - including a primitive array and a {@code Collection} -
     *        is converted with {@link N#stringOf(Object)} and encoded as a single valueless form field; it is NOT
     *        split into name/value pairs. An empty {@code Collection} or empty primitive array is therefore
     *        <b>not</b> one of the empty cases below - it encodes as the text {@code []}.
     * @param charset the charset to use for percent-encoding; if {@code null}, defaults to UTF-8.
     * @return the URL with the encoded query string appended;
     *         returns the original URL if {@code parameters} is {@code null}, an empty {@code Map},
     *         an empty {@code CharSequence}, an empty {@code Object[]}, or otherwise produces no encoded fields.
     * @throws IllegalArgumentException if {@code url}, a Map key, or an {@code Object[]} name element is
     *         {@code null}; if an {@code Object[]} has odd length; if an effective name is empty and its value
     *         is {@code null}; or if text to encode contains malformed UTF-16 or a character that {@code charset}
     *         cannot represent.
     * @throws ClassCastException if a non-null Map key or {@code Object[]} name element is not a String
     * @throws UnsupportedOperationException if a character requires percent-encoding and {@code charset} cannot encode
     *         ({@link Charset#canEncode()} is {@code false}, as for {@code ISO-2022-CN})
     * @see #encode(String, Object)
     * @see #encode(String, Object, Charset, NamingPolicy)
     */
    public static String encode(final String url, final Object parameters, final Charset charset)
            throws IllegalArgumentException, ClassCastException, UnsupportedOperationException {
        return encode(url, parameters, charset, NamingPolicy.NO_CHANGE);
    }

    /**
     * Encodes parameters and appends them to a URL as a query string using the specified charset and naming policy.
     * <p>
     * This method takes a base URL and parameters, encodes the parameters using the specified charset and
     * naming policy according to application/x-www-form-urlencoded rules, and appends them to the URL with
     * a '?' separator. If the URL already contains a '?' the encoded parameters are joined with <i>&amp;</i>.
     * Any fragment identifier ({@code #...}) present in the URL is preserved and appended after the parameters.
     * Property/key names are transformed according to the naming policy before encoding.
     * If {@code parameters} is a {@code CharSequence} containing {@code '='}, it is treated as an
     * already URL-encoded query string and appended verbatim (duplicate parameter names are preserved;
     * the naming policy is not applied).
     * If {@code parameters} is {@code null}, an empty Map, an empty CharSequence, an empty Object array, or an
     * object whose encodable fields are all omitted (for example, an all-null bean), the original URL is returned
     * unchanged.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> user = new LinkedHashMap<>();
     * user.put("firstName", "John");
     * String url = URLEncodedUtil.encode("http://api.com/users", user,
     *                                     StandardCharsets.UTF_8, NamingPolicy.SNAKE_CASE);
     * // url: "http://api.com/users?first_name=John"
     * }</pre>
     *
     * @param url the base URL to which the query string will be appended.
     * @param parameters the parameters to encode and append (Map, bean, Object array pairs, String, or any other
     *        value); may be {@code null}. Any other value - including a primitive array and a {@code Collection} -
     *        is converted with {@link N#stringOf(Object)} and encoded as a single valueless form field; it is NOT
     *        split into name/value pairs. An empty {@code Collection} or empty primitive array is therefore
     *        <b>not</b> one of the empty cases below - it encodes as the text {@code []}.
     * @param charset the charset to use for percent-encoding; if {@code null}, defaults to UTF-8.
     * @param namingPolicy the naming policy to transform property/key names (e.g., CAMEL_CASE, SCREAMING_SNAKE_CASE);
     *                     if {@code null} or NO_CHANGE, names are not transformed. Bean property names are also kept
     *                     verbatim under CAMEL_CASE (the {@link Beans} convention); it converts only Map keys and
     *                     {@code Object[]} names.
     * @return the URL with the encoded query string appended;
     *         returns the original URL if {@code parameters} is {@code null}, an empty {@code Map},
     *         an empty {@code CharSequence}, an empty {@code Object[]}, or otherwise produces no encoded fields.
     * @throws IllegalArgumentException if {@code url} is {@code null}, or if a Map key or {@code Object[]} name element is {@code null}, an
     *         {@code Object[]} has odd length, an effective name is empty and its value is null, or text to encode contains malformed UTF-16 or a character that
     *         {@code charset} cannot represent
     * @throws ClassCastException if a non-null Map key or {@code Object[]} name element is not a String
     * @throws UnsupportedOperationException if a character requires percent-encoding and {@code charset} cannot encode
     *         ({@link Charset#canEncode()} is {@code false}, as for {@code ISO-2022-CN})
     * @see #encode(String, Object, Charset)
     */
    @SuppressWarnings("rawtypes")
    public static String encode(final String url, final Object parameters, final Charset charset, final NamingPolicy namingPolicy)
            throws IllegalArgumentException, ClassCastException, UnsupportedOperationException {
        N.checkArgNotNull(url, cs.url);

        if (parameters == null || (parameters instanceof Map && ((Map) parameters).isEmpty()) || (parameters instanceof CharSequence seq && seq.isEmpty())
                || (parameters instanceof Object[] a && a.length == 0)) {
            return url;
        }

        final StringBuilder sb = Objectory.createStringBuilder();

        try {
            final int fragmentIndex = url.indexOf('#');
            final int baseEnd = fragmentIndex < 0 ? url.length() : fragmentIndex;

            sb.append(url, 0, baseEnd);

            if (url.indexOf('?', 0, baseEnd) >= 0) {
                final char lastBaseChar = url.charAt(baseEnd - 1);

                if (lastBaseChar != '?' && lastBaseChar != '&') {
                    sb.append('&');
                }
            } else {
                sb.append('?');
            }

            final int parameterStart = sb.length();

            encode(parameters, charset, namingPolicy, sb);

            if (sb.length() == parameterStart) {
                return url;
            }

            if (fragmentIndex >= 0) {
                sb.append(url, fragmentIndex, url.length());
            }

            return sb.toString();
        } finally {
            Objectory.recycle(sb);
        }
    }

    /**
     * Encodes the provided parameters into a URL-encoded query string and appends the result to an {@code Appendable} using UTF-8.
     * <p>
     * This method appends the query directly without first materializing the complete encoded query as a String.
     * The parameters are encoded according to application/x-www-form-urlencoded rules and directly appended
     * to the provided output.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * StringBuilder sb = new StringBuilder("http://example.com?");
     * URLEncodedUtil.encode(Map.of("key", "value"), sb);
     * // sb: "http://example.com?key=value"
     * }</pre>
     *
     * <p><b>Note:</b> This overload applies {@link NamingPolicy#NO_CHANGE} as the naming policy, so Map keys,
     * {@code Object[]} names, and bean property names are emitted verbatim ({@code first_name} stays
     * {@code first_name}). To rewrite names, use
     * {@link #encode(Object, Charset, NamingPolicy, Appendable)} with another policy such as {@link NamingPolicy#CAMEL_CASE}.</p>
     *
     * @param parameters the parameters to encode (Map, bean, Object array pairs, String, or any other value); may be
     *        {@code null}. A {@code CharSequence} containing {@code '='} is treated as an already URL-encoded
     *        query string and appended verbatim; one without {@code '='} is encoded as a single form field.
     *        Any other value - including a primitive array and a {@code Collection} - is converted with
     *        {@link N#stringOf(Object)} and encoded as a single valueless form field; it is NOT split into
     *        name/value pairs.
     * @param output the {@code Appendable} (e.g., {@code StringBuilder}, {@code Writer}) to which the encoded query string will be appended.
     * @throws IllegalArgumentException if {@code output}, a Map key, or an {@code Object[]} name element is
     *         {@code null}; if an {@code Object[]} has odd length; if an effective name is empty and its value
     *         is {@code null}; or if text to encode contains malformed UTF-16.
     * @throws ClassCastException if a non-null Map key or {@code Object[]} name element is not a String
     * @throws UncheckedIOException if appending percent-encoded names, values, or separators to {@code output} fails
     * @see #encode(Object, Charset, Appendable)
     */
    public static void encode(final Object parameters, final Appendable output) throws IllegalArgumentException, ClassCastException, UncheckedIOException {
        encode(parameters, IOUtil.DEFAULT_CHARSET, output);
    }

    /**
     * Encodes the provided parameters into a URL-encoded query string and appends the result to an {@code Appendable} using the specified charset.
     * <p>
     * This method appends the query directly without first materializing the complete encoded query as a String.
     * The parameters are encoded using the specified charset according to application/x-www-form-urlencoded rules
     * and directly appended to the provided output.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Writer writer = new FileWriter("query.txt")) {
     *     URLEncodedUtil.encode(Map.of("name", "中文"), StandardCharsets.UTF_8, writer);
     * }
     * // query.txt contains: "name=%E4%B8%AD%E6%96%87"
     * }</pre>
     *
     * <p><b>Note:</b> This overload applies {@link NamingPolicy#NO_CHANGE} as the naming policy, so Map keys,
     * {@code Object[]} names, and bean property names are emitted verbatim ({@code first_name} stays
     * {@code first_name}). To rewrite names, use
     * {@link #encode(Object, Charset, NamingPolicy, Appendable)} with another policy such as {@link NamingPolicy#CAMEL_CASE}.</p>
     *
     * @param parameters the parameters to encode (Map, bean, Object array pairs, String, or any other value); may be
     *        {@code null}. A {@code CharSequence} containing {@code '='} is treated as an already URL-encoded
     *        query string and appended verbatim; one without {@code '='} is encoded as a single form field.
     *        Any other value - including a primitive array and a {@code Collection} - is converted with
     *        {@link N#stringOf(Object)} and encoded as a single valueless form field; it is NOT split into
     *        name/value pairs.
     * @param charset the charset to use for percent-encoding; if {@code null}, defaults to UTF-8.
     * @param output the {@code Appendable} to which the encoded query string will be appended.
     * @throws IllegalArgumentException if {@code output}, a Map key, or an {@code Object[]} name element is
     *         {@code null}; if an {@code Object[]} has odd length; if an effective name is empty and its value
     *         is {@code null}; or if text to encode contains malformed UTF-16 or a character that {@code charset}
     *         cannot represent.
     * @throws ClassCastException if a non-null Map key or {@code Object[]} name element is not a String
     * @throws UnsupportedOperationException if a character requires percent-encoding and {@code charset} cannot encode
     *         ({@link Charset#canEncode()} is {@code false}, as for {@code ISO-2022-CN})
     * @throws UncheckedIOException if appending percent-encoded names, values, or separators to {@code output} fails
     * @see #encode(Object, Charset, NamingPolicy, Appendable)
     */
    public static void encode(final Object parameters, final Charset charset, final Appendable output)
            throws IllegalArgumentException, ClassCastException, UnsupportedOperationException, UncheckedIOException {
        encode(parameters, charset, NamingPolicy.NO_CHANGE, output);
    }

    /**
     * Encodes the provided parameters into a URL-encoded query string and appends the result to an {@code Appendable}
     * using the specified charset and naming policy.
     * <p>
     * This method appends the query directly without first materializing the complete encoded query as a String.
     * Property/key names are transformed according to the naming policy before being percent-encoded using the
     * specified charset according to application/x-www-form-urlencoded rules.
     * </p>
     * <p>The method accepts various parameter formats:</p>
     * <ul>
     * <li>{@code Map<String, ?>}: non-null String keys and their values are encoded as name=value pairs</li>
     * <li>JavaBean: Bean properties are encoded with names transformed by the naming policy</li>
     * <li>{@code Object[]}: pairs of non-null String names and arbitrary values (must have even length)</li>
     * <li>{@code CharSequence}: if it contains {@code '='} it is taken to be an ALREADY-ENCODED query string and is
     *     appended verbatim (nothing is escaped, and duplicate names are preserved); otherwise it is encoded as a
     *     single form field. See the {@code parameters} note below.</li>
     * <li>Any other value - including a primitive array (an {@code int[]} is not an {@code Object[]}), a
     *     {@code Collection} and a bare scalar - is converted with {@link N#stringOf(Object)} and encoded as a
     *     single valueless form field (the text only, with no {@code '='} and no value); it is NOT split into
     *     name/value pairs.</li>
     * </ul>
     * <p>A {@code null} Map value or {@code Object[]} value element is encoded as a valueless token (the name only,
     * without {@code '='}), matching how {@link #decode(String)} parses such a token, so a decode&rarr;encode round trip
     * preserves {@code null}. An empty effective name with a null value is rejected because its empty token would disappear on decoding. A String value of {@code "null"} is encoded as {@code name=null}. Null JavaBean
     * properties are omitted.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Object> user = new LinkedHashMap<>();
     * user.put("firstName", "John");
     * user.put("age", 30);
     * StringBuilder sb = new StringBuilder();
     * URLEncodedUtil.encode(user, StandardCharsets.UTF_8, NamingPolicy.SNAKE_CASE, sb);
     * // sb: "first_name=John&age=30"
     * }</pre>
     *
     * @param parameters the parameters to encode (Map, bean, Object array pairs, String, or any other value); may be
     *        {@code null}. A {@code CharSequence} containing {@code '='} is treated as an already URL-encoded
     *        query string and appended verbatim; one without {@code '='} is encoded as a single form field.
     *        Any other value - including a primitive array and a {@code Collection} - is converted with
     *        {@link N#stringOf(Object)} and encoded as a single valueless form field; it is NOT split into
     *        name/value pairs.
     * @param charset the charset to use for percent-encoding; if {@code null}, defaults to UTF-8.
     * @param namingPolicy the naming policy to transform property/key names (e.g., CAMEL_CASE, SCREAMING_SNAKE_CASE);
     *                     if {@code null} or NO_CHANGE, names are not transformed. Bean property names are also kept
     *                     verbatim under CAMEL_CASE (the {@link Beans} convention); it converts only Map keys and
     *                     {@code Object[]} names.
     * @param output the {@code Appendable} to which the encoded query string will be appended.
     * @throws IllegalArgumentException if {@code output} is {@code null}, or if a Map key or {@code Object[]} name element is {@code null}, an
     *         {@code Object[]} has odd length, an effective name is empty and its value is null, or text to encode contains malformed UTF-16 or a character that
     *         {@code charset} cannot represent
     * @throws ClassCastException if a non-null Map key or {@code Object[]} name element is not a String
     * @throws UnsupportedOperationException if a character requires percent-encoding and {@code charset} cannot encode
     *         ({@link Charset#canEncode()} is {@code false}, as for {@code ISO-2022-CN})
     * @throws UncheckedIOException if appending percent-encoded names, values, or separators to {@code output} fails
     * @see #encode(Object, Charset, Appendable)
     */
    @SuppressWarnings("rawtypes")
    public static void encode(final Object parameters, final Charset charset, final NamingPolicy namingPolicy, final Appendable output)
            throws IllegalArgumentException, ClassCastException, UnsupportedOperationException, UncheckedIOException {
        N.checkArgNotNull(output, cs.output);

        if (parameters == null || (parameters instanceof Map && ((Map) parameters).isEmpty())) {
            return;
        }

        final boolean isNoChange = namingPolicy == null || namingPolicy == NamingPolicy.NO_CHANGE;

        try {
            if (parameters instanceof Map) {
                final Map<String, Object> map = (Map<String, Object>) parameters;
                int i = 0;
                for (final Map.Entry<String, Object> entry : map.entrySet()) {
                    final String rawName = requireParameterName(entry.getKey());
                    final String parameterName = isNoChange ? rawName : namingPolicy.convert(rawName);
                    if (parameterName.isEmpty() && entry.getValue() == null) {
                        throw new IllegalArgumentException("An empty parameter name requires a non-null value");
                    }

                    if (i++ > 0) {
                        output.append(QP_SEP_A);
                    }

                    encodeFormFields(parameterName, charset, output);

                    // A null value is a valueless token ("flag"), matching decode: emit the name only so
                    // decode(encode(map)) preserves null instead of turning it into the literal string "null".
                    if (entry.getValue() != null) {
                        output.append(NAME_VALUE_SEPARATOR);

                        encodeFormFields(N.stringOf(entry.getValue()), charset, output);
                    }
                }
            } else if (Beans.isBeanClass(parameters.getClass())) {
                encode(Beans.beanToMap(parameters, true, null, namingPolicy), charset, NamingPolicy.NO_CHANGE, output);
            } else if (parameters instanceof Object[] a) {
                if (0 != (a.length % 2)) {
                    throw new IllegalArgumentException(
                            "The parameters must be the pairs of property name and value, or Map, or a bean class with getter/setter methods.");
                }

                for (int i = 0, len = a.length; i < len; i += 2) {
                    final String rawName = requireParameterName(a[i]);
                    final String parameterName = isNoChange ? rawName : namingPolicy.convert(rawName);
                    if (parameterName.isEmpty() && a[i + 1] == null) {
                        throw new IllegalArgumentException("An empty parameter name requires a non-null value");
                    }

                    if (i > 0) {
                        output.append(QP_SEP_A);
                    }

                    encodeFormFields(parameterName, charset, output);

                    // Same valueless-token rule as the Map path above: a null value emits the name only.
                    if (a[i + 1] != null) {
                        output.append(NAME_VALUE_SEPARATOR);

                        encodeFormFields(N.stringOf(a[i + 1]), charset, output);
                    }
                }
            } else if (parameters instanceof CharSequence source) {
                final String str = source.toString();

                if (str.contains(NAME_VALUE_SEPARATOR)) {
                    // A CharSequence that already reads as a query string ("a=1&b=2") is a pre-built,
                    // already-encoded query and is appended verbatim - the same rule
                    // encode(String, Object, Charset, NamingPolicy) applies. Re-splitting it into
                    // name/value pairs and re-encoding them escaped the existing escapes a second time
                    // ("q=a%20b" -> "q=a%2520b"), so the two overloads disagreed on the same input.
                    output.append(str);
                } else {
                    encodeFormFields(str, charset, output);
                }
            } else {
                encodeFormFields(N.stringOf(parameters), charset, output);
            }
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // Renders a caller-supplied query token for an exception message: bounded to 64 UTF-16 code units, with
    // every ISO control character, U+2028/U+2029 and unpaired surrogate replaced by a backslash-u hex escape.
    // Mirrors Numbers.escapeForErrorMessage, which exists for the same reason and is private to its own class.
    private static String forErrorMessage(final String token) {
        final String bounded = Strings.abbreviate(token, 64);

        if (Strings.isEmpty(bounded)) {
            return bounded;
        }

        StringBuilder sb = null;

        for (int i = 0, len = bounded.length(); i < len; i++) {
            final char ch = bounded.charAt(i);

            // a well-formed surrogate pair (an emoji, say) is printable: pass it through together
            if (Character.isHighSurrogate(ch) && i + 1 < len && Character.isLowSurrogate(bounded.charAt(i + 1))) {
                if (sb != null) {
                    sb.append(ch).append(bounded.charAt(i + 1));
                }

                i++;
            } else if (Character.isISOControl(ch) || ch == 0x2028 || ch == 0x2029 || Character.isSurrogate(ch)) {
                if (sb == null) {
                    sb = new StringBuilder(len + 16).append(bounded, 0, i);
                }

                sb.append("\\u")
                        .append(Character.toUpperCase(Character.forDigit((ch >> 12) & 0xF, RADIX)))
                        .append(Character.toUpperCase(Character.forDigit((ch >> 8) & 0xF, RADIX)))
                        .append(Character.toUpperCase(Character.forDigit((ch >> 4) & 0xF, RADIX)))
                        .append(Character.toUpperCase(Character.forDigit(ch & 0xF, RADIX)));
            } else if (sb != null) {
                sb.append(ch);
            }
        }

        return sb == null ? bounded : sb.toString();
    }

    /**
     * Requires a non-null string parameter name.
     *
     * @throws IllegalArgumentException if {@code name} is {@code null}
     * @throws ClassCastException if {@code name} is not a {@link String}
     */
    private static String requireParameterName(final Object name) throws IllegalArgumentException, ClassCastException {
        if (name == null) {
            throw new IllegalArgumentException("Parameter name must not be null");
        }

        return (String) name;
    }

    /**
     * Encodes a single field value using {@code application/x-www-form-urlencoded} rules.
     * Alphanumeric characters and the characters {@code -}, {@code _}, {@code .}, and {@code *}
     * are passed through unchanged; space is converted to {@code '+'}, and all other bytes
     * are percent-encoded as {@code %XX} using the given charset. Malformed UTF-16 and characters that the charset
     * cannot represent are rejected rather than replaced.
     *
     * @param content the string to encode; {@code null} is written as the literal text {@code "null"}.
     * @param charset the charset used to convert characters to bytes before percent-encoding;
     *                if {@code null}, defaults to UTF-8.
     * @param output the {@code Appendable} to which the encoded content is appended.
     * @throws IllegalArgumentException if {@code content} contains malformed UTF-16 or a character that the selected
     *         charset cannot represent
     * @throws IOException if appending percent-encoded names, values, or separators to {@code output} fails
     */
    private static void encodeFormFields(final String content, final Charset charset, final Appendable output) throws IllegalArgumentException, IOException {
        urlEncode(content, (charset != null) ? charset : IOUtil.DEFAULT_CHARSET, URL_ENCODER, true, output);
    }

    /**
     * @throws IllegalArgumentException if {@code charset} or {@code output} is null, or {@code content} contains malformed UTF-16
     *         or characters that {@code charset} cannot represent
     * @throws UnsupportedOperationException if a character requires percent-encoding and {@code charset} cannot encode
     * @throws IOException if appending the encoded characters to {@code output} fails
     */
    private static void urlEncode(final String content, final Charset charset, final BitSet safeChars, final boolean blankAsPlus, final Appendable output)
            throws IllegalArgumentException, UnsupportedOperationException, IOException {
        N.checkArgNotNull(charset, cs.charset);
        N.checkArgNotNull(output, cs.output);

        if (content == null) {
            output.append(Strings.NULL);

            return;
        }

        // Safe characters are ASCII and therefore identical in any ASCII-superset charset, so they pass
        // through literally. Every byte of a run of non-safe characters is percent-escaped, so the decoder
        // always sees a contiguous %XX run holding the characters' complete encoded byte sequence. Emitting
        // individual safe-valued bytes from a multi-byte encoding (e.g. the 0x61 in UTF-16's 00 61) would
        // split a character across the literal/escape boundary and make the run undecodable.
        final boolean isAsciiSingleByte = Charsets.UTF_8.equals(charset) || Charsets.ISO_8859_1.equals(charset) || Charsets.US_ASCII.equals(charset);
        CharsetEncoder encoder = null;

        for (int i = 0, len = content.length(); i < len;) {
            final char ch = content.charAt(i);

            if (ch < 128 && safeChars.get(ch)) {
                output.append(ch);
                i++;
            } else if (blankAsPlus && ch == ' ') {
                output.append('+');
                i++;
            } else {
                int runEnd = i + 1;
                boolean isAsciiRun = ch < 128;

                while (runEnd < len) {
                    final char next = content.charAt(runEnd);

                    if (next < 128) {
                        if (safeChars.get(next) || (blankAsPlus && next == ' ')) {
                            break;
                        }
                    } else {
                        isAsciiRun = false;
                    }

                    runEnd++;
                }

                if (isAsciiRun && isAsciiSingleByte) {
                    // Each ASCII character encodes to the single byte of the same value in this charset.
                    for (int j = i; j < runEnd; j++) {
                        appendPercentEscape(content.charAt(j), output);
                    }
                } else if (charset != Charsets.UTF_8 || !appendUtf8PercentEscapes(content, i, runEnd, output)) {
                    // Every other charset, and a UTF-8 run holding an unpaired surrogate, goes through the reporting encoder.
                    // CharsetEncoder.encode(CharBuffer) resets the encoder before each run, so one instance serves all runs.
                    if (encoder == null) {
                        encoder = charset.newEncoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT);
                    }

                    final ByteBuffer bb;

                    try {
                        bb = encoder.encode(CharBuffer.wrap(content, i, runEnd));
                    } catch (final CharacterCodingException e) {
                        throw new IllegalArgumentException(
                                "Input contains malformed UTF-16 or a character not representable in " + charset.name() + " in the run beginning at index " + i,
                                e);
                    }

                    while (bb.hasRemaining()) {
                        appendPercentEscape(bb.get() & 0xff, output);
                    }
                }

                i = runEnd;
            }
        }
    }

    /**
     * Percent-escapes {@code content[start, end)} as the UTF-8 bytes that the UTF-8 encoder produces for it, without
     * creating an encoder or any buffer, and with the same {@code output} calls as escaping the encoder's bytes. A run
     * holding an unpaired surrogate is left untouched (nothing is appended) and {@code false} is returned, so the
     * caller's reporting encoder rejects it with the usual exception.
     *
     * @return {@code true} if the run was escaped, {@code false} if it is malformed UTF-16
     * @throws IOException if appending to {@code output} fails
     */
    private static boolean appendUtf8PercentEscapes(final String content, final int start, final int end, final Appendable output) throws IOException {
        for (int i = start; i < end; i++) {
            final char ch = content.charAt(i);

            // A high surrogate must be followed by a low one inside the run (the pair is then skipped); a lone low one is malformed.
            if (Character.isSurrogate(ch) && (!Character.isHighSurrogate(ch) || ++i == end || !Character.isLowSurrogate(content.charAt(i)))) {
                return false;
            }
        }

        for (int i = start; i < end; i++) {
            final char ch = content.charAt(i);

            if (ch < 0x80) {
                appendPercentEscape(ch, output);
            } else if (ch < 0x800) {
                appendPercentEscape(0xC0 | (ch >> 6), output);
                appendPercentEscape(0x80 | (ch & 0x3F), output);
            } else if (!Character.isHighSurrogate(ch)) {
                appendPercentEscape(0xE0 | (ch >> 12), output);
                appendPercentEscape(0x80 | ((ch >> 6) & 0x3F), output);
                appendPercentEscape(0x80 | (ch & 0x3F), output);
            } else {
                final int codePoint = Character.toCodePoint(ch, content.charAt(++i));
                appendPercentEscape(0xF0 | (codePoint >> 18), output);
                appendPercentEscape(0x80 | ((codePoint >> 12) & 0x3F), output);
                appendPercentEscape(0x80 | ((codePoint >> 6) & 0x3F), output);
                appendPercentEscape(0x80 | (codePoint & 0x3F), output);
            }
        }

        return true;
    }

    /**
     * Appends {@code %XX} for the given byte value (0-255), using upper-case hexadecimal digits.
     */
    private static void appendPercentEscape(final int byteValue, final Appendable output) throws IOException {
        output.append('%');
        output.append(UPPER_HEX_DIGITS[byteValue >> 4]);
        output.append(UPPER_HEX_DIGITS[byteValue & 0xF]);
    }

    /**
     * Encodes a string using the {@link #USERINFO} safe-character set (unreserved characters plus
     * punctuation: {@code , ; : $ & + =}). Spaces are percent-encoded rather than converted to
     * {@code '+'}, as required for the {@code userinfo} component of a URI.
     *
     * <p>Used internally to encode the {@code userinfo} segment of a URI (the
     * {@code username:password} portion before the {@code @} in the authority).</p>
     *
     * @param content the string to encode; {@code null} is written as the literal text {@code "null"}.
     * @param charset the charset used to convert characters to bytes before percent-encoding;
     *                must not be {@code null}.
     * @param output the {@code Appendable} to which the encoded content is appended; must not be {@code null}.
     * @throws IllegalArgumentException if {@code charset} or {@code output} is {@code null}, or if {@code content} contains malformed
     *         UTF-16 or a character that the selected charset cannot represent
     * @throws UnsupportedOperationException if a character requires percent-encoding and {@code charset} cannot encode
     * @throws IOException if appending percent-encoded names, values, or separators to {@code output} fails
     */
    static void encUserInfo(final String content, final Charset charset, final Appendable output)
            throws IllegalArgumentException, UnsupportedOperationException, IOException {
        urlEncode(content, charset, USERINFO, false, output);
    }

    /**
     * Encodes a string using the {@link #URIC} safe-character set (the union of
     * {@link #RESERVED} and {@link #UNRESERVED} characters as defined in RFC 2396).
     * Spaces are percent-encoded rather than converted to {@code '+'}.
     *
     * <p>Used internally to encode the query and fragment segments of a URI.</p>
     *
     * @param content the string to encode; {@code null} is written as the literal text {@code "null"}.
     * @param charset the charset used to convert characters to bytes before percent-encoding;
     *                must not be {@code null}.
     * @param output the {@code Appendable} to which the encoded content is appended; must not be {@code null}.
     * @throws IllegalArgumentException if {@code charset} or {@code output} is {@code null}, or if {@code content} contains malformed
     *         UTF-16 or a character that the selected charset cannot represent
     * @throws UnsupportedOperationException if a character requires percent-encoding and {@code charset} cannot encode
     * @throws IOException if appending percent-encoded names, values, or separators to {@code output} fails
     */
    static void encUric(final String content, final Charset charset, final Appendable output)
            throws IllegalArgumentException, UnsupportedOperationException, IOException {
        urlEncode(content, charset, URIC, false, output);
    }

    /**
     * Encodes a string using the {@link #PATH_SAFE} safe-character set (unreserved characters
     * plus {@code / ; : @ & = + $ ,}). Spaces are percent-encoded rather than converted to
     * {@code '+'}, preserving valid path separator and parameter syntax.
     *
     * <p>Used internally to encode a URI path while preserving path separators.</p>
     *
     * @param content the string to encode; {@code null} is written as the literal text {@code "null"}.
     * @param charset the charset used to convert characters to bytes before percent-encoding;
     *                must not be {@code null}.
     * @param output the {@code Appendable} to which the encoded content is appended; must not be {@code null}.
     * @throws IllegalArgumentException if {@code charset} or {@code output} is {@code null}, or if {@code content} contains malformed
     *         UTF-16 or a character that the selected charset cannot represent
     * @throws UnsupportedOperationException if a character requires percent-encoding and {@code charset} cannot encode
     * @throws IOException if appending percent-encoded names, values, or separators to {@code output} fails
     */
    static void encPath(final String content, final Charset charset, final Appendable output)
            throws IllegalArgumentException, UnsupportedOperationException, IOException {
        urlEncode(content, charset, PATH_SAFE, false, output);
    }

    /**
     * Decodes a URL-encoded query string into a {@code Map<String, String>} using UTF-8.
     * <p>
     * This method parses a URL query string (e.g., "name=value&amp;foo=bar") and converts it into a map
     * where keys are parameter names and values are parameter values. Both '+' characters and <i>%XX</i> sequences
     * are decoded. Leading and trailing whitespace in parameter names and values is preserved. If a parameter appears multiple times,
     * only the last occurrence is retained (use {@link #decodeToMultimap(String)} to preserve all values).
     * </p>
     * <p>
     * Supports both <i>&amp;</i> and ';' as parameter separators (the semicolon separator follows
     * the W3C HTML 4.01 recommendation, Appendix B.2.2).
     * </p>
     * <p>Decoding is strict: a percent escape must contain two ASCII hexadecimal digits, and each
     * contiguous run of encoded bytes must be valid UTF-8. Use {@link #decodeLenient(String)} to
     * preserve malformed escapes and replace malformed byte sequences.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, String> params = URLEncodedUtil.decode("name=John+Doe&age=30");
     * // params: {name=John Doe, age=30}
     * }</pre>
     *
     * @param urlQuery the URL query string to decode (e.g., "key1=value1&amp;key2=value2"), may be {@code null} or empty.
     * @return a {@code LinkedHashMap} containing parameter names as keys and decoded parameter values as values;
     *         returns an empty map if {@code urlQuery} is {@code null} or empty. A token without
     *         {@code '='} is stored with a {@code null} value.
     * @throws IllegalArgumentException if a percent escape or its UTF-8 byte sequence is malformed
     * @see #decode(String, Charset)
     * @see #decodeToMultimap(String)
     * @see URLDecoder#decode(String, String)
     */
    public static Map<String, String> decode(final String urlQuery) throws IllegalArgumentException {
        return decode(urlQuery, IOUtil.DEFAULT_CHARSET);
    }

    /**
     * Decodes a URL-encoded query string into a {@code Map<String, String>} using the specified charset.
     * <p>
     * This method parses a URL query string and converts it into a map where keys are parameter names
     * and values are parameter values. Both '+' characters and <i>%XX</i> sequences are decoded using the
     * specified charset. Leading and trailing whitespace in parameter names and values is preserved. If a parameter appears
     * multiple times, only the last occurrence is retained.
     * </p>
     * <p>
     * Supports both <i>&amp;</i> and ';' as parameter separators (the semicolon separator follows
     * the W3C HTML 4.01 recommendation, Appendix B.2.2).
     * </p>
     * <p>Decoding is strict: percent escapes accept ASCII hexadecimal digits only, and encoded bytes
     * must be valid in the selected charset. Use {@link #decodeLenient(String, Charset)} for explicit
     * replacement/preservation behavior.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, String> params = URLEncodedUtil.decode("name=%E4%B8%AD%E6%96%87", StandardCharsets.UTF_8);
     * // params: {name=中文}
     * }</pre>
     *
     * @param urlQuery the URL query string to decode, may be {@code null} or empty.
     * @param charset the charset to use for decoding percent-encoded characters; if {@code null}, defaults to UTF-8.
     * @return a {@code LinkedHashMap} containing parameter names as keys and decoded parameter values as values;
     *         returns an empty map if {@code urlQuery} is {@code null} or empty. A token without
     *         {@code '='} is stored with a {@code null} value.
     * @throws IllegalArgumentException if a percent escape or its encoded byte sequence is malformed
     * @see #decode(String)
     * @see #decode(String, Charset, Supplier)
     * @see URLDecoder#decode(String, Charset)
     */
    public static Map<String, String> decode(final String urlQuery, final Charset charset) throws IllegalArgumentException {
        return decode(urlQuery, charset, Suppliers.ofLinkedHashMap());
    }

    /**
     * Leniently decodes a URL-encoded query string into a {@code Map<String, String>} using UTF-8.
     * Invalid or incomplete percent escapes are retained literally, and malformed encoded byte
     * sequences are replaced according to the charset decoder's replacement policy. Only ASCII
     * hexadecimal digits are recognized in percent escapes.
     *
     * @param urlQuery the URL query string to decode, may be {@code null} or empty
     * @return a {@code LinkedHashMap} containing the decoded parameters
     * @see #decode(String)
     * @see #decodeLenient(String, Charset)
     */
    public static Map<String, String> decodeLenient(final String urlQuery) {
        return decodeLenient(urlQuery, IOUtil.DEFAULT_CHARSET);
    }

    /**
     * Leniently decodes a URL-encoded query string into a {@code Map<String, String>}.
     * Invalid or incomplete percent escapes are retained literally, and malformed encoded byte
     * sequences are replaced. Only ASCII hexadecimal digits are recognized in percent escapes.
     *
     * @param urlQuery the URL query string to decode, may be {@code null} or empty
     * @param charset the charset used to decode percent-encoded bytes; {@code null} selects UTF-8
     * @return a {@code LinkedHashMap} containing the decoded parameters
     * @see #decode(String, Charset)
     */
    public static Map<String, String> decodeLenient(final String urlQuery, final Charset charset) {
        return decodeLenient(urlQuery, charset, Suppliers.ofLinkedHashMap());
    }

    /**
     * Decodes a URL-encoded query string into a custom {@code Map} implementation using the specified charset and map supplier.
     * <p>
     * This method provides flexibility in choosing the Map implementation (e.g., {@code TreeMap}, {@code HashMap}, etc.)
     * by accepting a custom supplier. Both '+' characters and <i>%XX</i> sequences are decoded using the specified charset.
     * Leading and trailing whitespace in parameter names and values is preserved. If a parameter appears multiple times, only the last
     * occurrence is retained.
     * </p>
     * <p>
     * Supports both <i>&amp;</i> and ';' as parameter separators (the semicolon separator follows
     * the W3C HTML 4.01 recommendation, Appendix B.2.2).
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * TreeMap<String, String> params = URLEncodedUtil.decode("b=2&a=1", StandardCharsets.UTF_8, TreeMap::new);
     * // params: {a=1, b=2} (sorted by key)
     * }</pre>
     *
     * @param <M> the type of the Map to return, must extend {@code Map<String, String>}.
     * @param urlQuery the URL query string to decode, may be {@code null} or empty.
     * @param charset the charset to use for decoding percent-encoded characters; if {@code null}, defaults to UTF-8.
     * @param mapSupplier a supplier that provides an instance of the desired Map implementation; must not be
     *         {@code null} and must not return {@code null}.
     * @return a Map of type M containing parameter names as keys and decoded parameter values as values;
     *         returns an empty map (from supplier) if {@code urlQuery} is {@code null} or empty. A token
     *         without {@code '='} is stored with a {@code null} value, so the supplied {@code Map} must
     *         tolerate {@code null} values.
     * @throws IllegalArgumentException if {@code mapSupplier} is {@code null},
     *         or if a percent escape or its encoded byte sequence is malformed
     * @throws NullPointerException if {@code mapSupplier} returns {@code null}, or if the {@code Map} returned by {@code mapSupplier} does not permit
     *         {@code null} values (for example {@code Hashtable} or {@code ConcurrentHashMap}) and
     *         {@code urlQuery} contains a token without {@code '='}; use a {@code null}-tolerant
     *         {@code Map} or {@link #decodeToMultimap(String)} instead
     * @see #decode(String, Charset)
     */
    public static <M extends Map<String, String>> M decode(final String urlQuery, final Charset charset, final Supplier<? extends M> mapSupplier)
            throws IllegalArgumentException, NullPointerException {
        return decode(urlQuery, charset, mapSupplier, true);
    }

    /**
     * Lenient counterpart to {@link #decode(String, Charset, Supplier)}.
     * Invalid or incomplete percent escapes are retained literally, and malformed encoded byte
     * sequences are replaced. Only ASCII hexadecimal digits are recognized in percent escapes.
     *
     * @param <M> the map type
     * @param urlQuery the URL query string to decode, may be {@code null} or empty
     * @param charset the charset used to decode percent-encoded bytes; {@code null} selects UTF-8
     * @param mapSupplier supplier for the result map; must not be {@code null} and must not return {@code null}
     * @return the supplied map populated with decoded parameters; a token without {@code '='} is stored
     *         with a {@code null} value, so the supplied {@code Map} must tolerate {@code null} values
     * @throws IllegalArgumentException if {@code mapSupplier} is {@code null}
     * @throws NullPointerException if {@code mapSupplier} returns {@code null}, or if the {@code Map} returned by {@code mapSupplier} does not permit
     *         {@code null} values (for example {@code Hashtable} or {@code ConcurrentHashMap}) and
     *         {@code urlQuery} contains a token without {@code '='}; use a {@code null}-tolerant
     *         {@code Map} or {@link #decodeToMultimap(String)} instead
     */
    public static <M extends Map<String, String>> M decodeLenient(final String urlQuery, final Charset charset, final Supplier<? extends M> mapSupplier)
            throws IllegalArgumentException, NullPointerException {
        return decode(urlQuery, charset, mapSupplier, false);
    }

    /**
     * @throws IllegalArgumentException if {@code mapSupplier} is null, or strict decoding rejects malformed input
     * @throws NullPointerException if {@code mapSupplier} returns null, or a valueless query parameter is inserted into a map that does not permit null values
     */
    private static <M extends Map<String, String>> M decode(final String urlQuery, final Charset charset, final Supplier<? extends M> mapSupplier,
            final boolean strict) throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(mapSupplier, cs.mapSupplier);

        final M result = N.requireNonNull(mapSupplier.get(), "mapSupplier result");

        return decodeIntoMap(urlQuery, charset, result, strict);
    }

    private static <M extends Map<String, String>> M decodeIntoMap(final String urlQuery, final Charset charset, final M result, final boolean strict)
            throws IllegalArgumentException, NullPointerException {
        if (Strings.isEmpty(urlQuery)) {
            return result;
        }

        forEachDecodedQueryParameter(urlQuery, charset, strict, (name, value) -> {
            if (value == null) {
                // A token without '=' is documented to be stored with a null value, but a null-hostile Map
                // (Hashtable/ConcurrentHashMap/ConcurrentSkipListMap - which ConcurrentMap.class and
                // ConcurrentNavigableMap.class also resolve to) rejects it with a message-less NPE, against
                // this class's promise of descriptive NPE messages. The type stays NullPointerException
                // because Map.put is required to throw it for a value the map rejects; only the message is
                // added. Gated on value == null so an unrelated NPE from the map is not misreported.
                try {
                    result.put(name, null);
                } catch (final NullPointerException e) {
                    // The token is a decoded piece of the query, i.e. caller- and in any server-side use
                    // attacker-controlled, so it is bounded and its control characters escaped before it is
                    // interpolated: a raw token could otherwise forge lines in a log that records this message,
                    // and a huge one would allocate a message as large as the query.
                    final NullPointerException npe = new NullPointerException(
                            "The Map created for this call (" + result.getClass().getName() + ") does not permit null values, but the query contains"
                                    + " the valueless token \"" + forErrorMessage(name) + "\". Use a null-tolerant Map or decodeToMultimap(..).");
                    npe.initCause(e);
                    throw npe;
                }
            } else {
                result.put(name, value);
            }
        });

        return result;
    }

    /**
     * Decodes a URL-encoded query string into a {@code ListMultimap<String, String>} using UTF-8.
     * <p>
     * This method parses a URL query string and converts it into a multimap where keys are parameter names
     * and values are lists of parameter values. Unlike {@link #decode(String)}, this method preserves all
     * values when a parameter appears multiple times in the query string. Both '+' characters and <i>%XX</i>
     * sequences are decoded. Leading and trailing whitespace in parameter names and values is preserved.
     * </p>
     * <p>
     * Supports both <i>&amp;</i> and ';' as parameter separators (the semicolon separator follows
     * the W3C HTML 4.01 recommendation, Appendix B.2.2).
     * </p>
     * <p>Percent escapes and UTF-8 byte sequences are validated strictly. Use
     * {@link #decodeToMultimapLenient(String)} for explicit lenient handling.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, String> params = URLEncodedUtil.decodeToMultimap("color=red&color=blue&size=L");
     * // params: {color=[red, blue], size=[L]}
     * }</pre>
     *
     * @param urlQuery the URL query string to decode (e.g., "color=red&amp;color=blue&amp;size=L"), may be {@code null} or empty.
     * @return a {@code ListMultimap} containing parameter names as keys and lists of decoded parameter values;
     *         returns an empty multimap if {@code urlQuery} is {@code null} or empty. A token without
     *         {@code '='} is stored with a {@code null} value.
     * @throws IllegalArgumentException if a percent escape or its UTF-8 byte sequence is malformed
     * @see #decodeToMultimap(String, Charset)
     * @see #decode(String)
     */
    public static ListMultimap<String, String> decodeToMultimap(final String urlQuery) throws IllegalArgumentException {
        return decodeToMultimap(urlQuery, IOUtil.DEFAULT_CHARSET);
    }

    /**
     * Decodes a URL-encoded query string into a {@code ListMultimap<String, String>} using the specified charset.
     * <p>
     * This method parses a URL query string and converts it into a multimap where keys are parameter names
     * and values are lists of parameter values. Unlike {@link #decode(String, Charset)}, this method preserves
     * all values when a parameter appears multiple times in the query string. Both '+' characters and <i>%XX</i>
     * sequences are decoded using the specified charset. Leading and trailing whitespace in parameter names and values is preserved.
     * </p>
     * <p>
     * Supports both <i>&amp;</i> and ';' as parameter separators (the semicolon separator follows
     * the W3C HTML 4.01 recommendation, Appendix B.2.2).
     * </p>
     * <p>Percent escapes accept ASCII hexadecimal digits only, and encoded byte sequences are
     * validated strictly in the selected charset.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ListMultimap<String, String> params = URLEncodedUtil.decodeToMultimap("tag=java&tag=url", StandardCharsets.UTF_8);
     * // params: {tag=[java, url]}
     * }</pre>
     *
     * @param urlQuery the URL query string to decode, may be {@code null} or empty.
     * @param charset the charset to use for decoding percent-encoded characters; if {@code null}, defaults to UTF-8.
     * @return a {@code ListMultimap} containing parameter names as keys and lists of decoded parameter values;
     *         returns an empty multimap if {@code urlQuery} is {@code null} or empty. A token without
     *         {@code '='} is stored with a {@code null} value.
     * @throws IllegalArgumentException if a percent escape or its encoded byte sequence is malformed
     * @see #decodeToMultimap(String)
     * @see #decode(String, Charset)
     */
    public static ListMultimap<String, String> decodeToMultimap(final String urlQuery, final Charset charset) throws IllegalArgumentException {
        return decodeToMultimap(urlQuery, charset, true);
    }

    /**
     * Leniently decodes a URL-encoded query string into a {@code ListMultimap<String, String>}
     * using UTF-8, preserving repeated parameters in encounter order.
     *
     * @param urlQuery the URL query string to decode, may be {@code null} or empty
     * @return a multimap containing all decoded parameter values
     * @see #decodeToMultimap(String)
     */
    public static ListMultimap<String, String> decodeToMultimapLenient(final String urlQuery) {
        return decodeToMultimapLenient(urlQuery, IOUtil.DEFAULT_CHARSET);
    }

    /**
     * Leniently decodes a URL-encoded query string into a {@code ListMultimap<String, String>},
     * preserving repeated parameters in encounter order. Invalid or incomplete percent escapes
     * are retained literally, and malformed encoded byte sequences are replaced.
     *
     * @param urlQuery the URL query string to decode, may be {@code null} or empty
     * @param charset the charset used to decode percent-encoded bytes; {@code null} selects UTF-8
     * @return a multimap containing all decoded parameter values
     * @see #decodeToMultimap(String, Charset)
     */
    public static ListMultimap<String, String> decodeToMultimapLenient(final String urlQuery, final Charset charset) {
        return decodeToMultimap(urlQuery, charset, false);
    }

    /**
     * @throws IllegalArgumentException if {@code strict} is {@code true} and a percent escape or its encoded byte sequence is malformed
     */
    private static ListMultimap<String, String> decodeToMultimap(final String urlQuery, final Charset charset, final boolean strict)
            throws IllegalArgumentException {
        final ListMultimap<String, String> result = N.newLinkedListMultimap();

        if (Strings.isEmpty(urlQuery)) {
            return result;
        }

        forEachDecodedQueryParameter(urlQuery, charset, strict, result::put);

        return result;
    }

    /**
     * Decodes a URL-encoded query string into a bean or Map of the specified type using UTF-8.
     * <p>
     * This method parses a URL query string and populates a JavaBean or Map instance with the decoded parameters.
     * Parameter names are matched to bean property names (exact match first, falling back to case-insensitive matching). Values are automatically converted
     * to the appropriate property types using the bean's property information. Both '+' characters and <i>%XX</i>
     * sequences are decoded. Leading and trailing whitespace in parameter names and values is preserved.
     * </p>
     * <p>
     * Supports both <i>&amp;</i> and ';' as parameter separators (the semicolon separator follows
     * the W3C HTML 4.01 recommendation, Appendix B.2.2).
     * </p>
     * <p>Percent escapes and UTF-8 byte sequences are validated strictly.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Given a public User JavaBean with a no-arg constructor and name/age accessors:
     * User user = URLEncodedUtil.decode("name=John&age=30", User.class);
     * // user.getName() returns "John" and user.getAge() returns 30
     * }</pre>
     *
     * @param <T> the type of the object to decode into (JavaBean or Map).
     * @param urlQuery the URL query string to decode, may be {@code null} or empty.
     * @param targetType the class of the bean or Map to create and populate; must not be {@code null}.
     * @return an instance of type T populated with the decoded parameter values;
     *         returns an empty instance if {@code urlQuery} is {@code null} or empty.
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, neither a {@code Map} type nor a
     *         supported bean class, a {@code Map} type for which no assignable mutable instance can be created
     *         (for example {@link ImmutableMap}, {@link ImmutableSortedMap}, {@link ImmutableNavigableMap} or
     *         {@link java.util.EnumMap}), a percent escape or its UTF-8 byte sequence is malformed, or conversion
     *         fails
     * @throws NullPointerException if the {@code Map} created for {@code targetType} does not permit
     *         {@code null} values (for example {@code Hashtable}, {@code ConcurrentHashMap} or
     *         {@code ConcurrentSkipListMap}, which {@code ConcurrentMap.class} and
     *         {@code ConcurrentNavigableMap.class} also resolve to) and {@code urlQuery} contains a token
     *         without {@code '='}; use a {@code null}-tolerant {@code Map} or
     *         {@link #decodeToMultimap(String)} instead
     * @throws RuntimeException if {@code targetType} is a bean type whose instance cannot be created or completed (for example
     *         its constructor or builder throws)
     * @see #decode(String, Charset, Class)
     */
    public static <T> T decode(final String urlQuery, final Class<? extends T> targetType)
            throws IllegalArgumentException, NullPointerException, RuntimeException {
        return decode(urlQuery, IOUtil.DEFAULT_CHARSET, targetType);
    }

    /**
     * Decodes a URL-encoded query string into a bean or Map of the specified type using the specified charset.
     * <p>
     * This method parses a URL query string and populates a JavaBean or Map instance with the decoded parameters.
     * Parameter names are matched to bean property names (exact match first, falling back to case-insensitive matching). Values are automatically converted
     * to the appropriate property types using the bean's property information. Both '+' characters and <i>%XX</i>
     * sequences are decoded using the specified charset. Leading and trailing whitespace in parameter names and values is preserved.
     * </p>
     * <p>
     * If {@code targetType} is a Map class, this method delegates to {@link #decode(String, Charset, Supplier)}.
     * Otherwise, it creates and populates a bean instance.
     * </p>
     * <p>
     * Supports both <i>&amp;</i> and ';' as parameter separators (the semicolon separator follows
     * the W3C HTML 4.01 recommendation, Appendix B.2.2).
     * </p>
     * <p>Percent escapes accept ASCII hexadecimal digits only, and encoded byte sequences are
     * validated strictly in the selected charset.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Given a public Product JavaBean with a no-arg constructor and name/price accessors:
     * Product p = URLEncodedUtil.decode("name=Laptop&price=999.99", StandardCharsets.UTF_8, Product.class);
     * // p.getName() returns "Laptop" and p.getPrice() returns 999.99
     * }</pre>
     *
     * @param <T> the type of the object to decode into (JavaBean or Map).
     * @param urlQuery the URL query string to decode, may be {@code null} or empty.
     * @param charset the charset to use for decoding percent-encoded characters; if {@code null}, defaults to UTF-8.
     * @param targetType the class of the bean or Map to create and populate; must not be {@code null}.
     * @return an instance of type T populated with the decoded parameter values;
     *         returns an empty instance if {@code urlQuery} is {@code null} or empty.
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, neither a {@code Map} type nor a
     *         supported bean class, a {@code Map} type for which no assignable mutable instance can be created
     *         (for example {@link ImmutableMap}, {@link ImmutableSortedMap}, {@link ImmutableNavigableMap} or
     *         {@link java.util.EnumMap}), a percent escape or its encoded byte sequence is malformed, or conversion
     *         fails
     * @throws NullPointerException if the {@code Map} created for {@code targetType} does not permit
     *         {@code null} values (for example {@code Hashtable}, {@code ConcurrentHashMap} or
     *         {@code ConcurrentSkipListMap}, which {@code ConcurrentMap.class} and
     *         {@code ConcurrentNavigableMap.class} also resolve to) and {@code urlQuery} contains a token
     *         without {@code '='}; use a {@code null}-tolerant {@code Map} or
     *         {@link #decodeToMultimap(String)} instead
     * @throws RuntimeException if {@code targetType} is a bean type whose instance cannot be created or completed (for example
     *         its constructor or builder throws)
     * @see #decode(String, Class)
     */
    public static <T> T decode(final String urlQuery, final Charset charset, final Class<? extends T> targetType)
            throws IllegalArgumentException, NullPointerException, RuntimeException {
        return decode(urlQuery, charset, targetType, true);
    }

    /**
     * Leniently decodes a URL-encoded query string into a bean or map using UTF-8.
     *
     * @param <T> the target type
     * @param urlQuery the URL query string to decode, may be {@code null} or empty
     * @param targetType the supported bean or map type; must not be {@code null}
     * @return a populated target instance
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, neither a {@code Map} type nor a supported
     *         bean class, or a {@code Map} type for which no assignable mutable instance can be created (such as
     *         {@link ImmutableMap} or {@link java.util.EnumMap}), or if a decoded value cannot be converted
     * @throws NullPointerException if the {@code Map} created for {@code targetType} does not permit
     *         {@code null} values (for example {@code Hashtable}, {@code ConcurrentHashMap} or
     *         {@code ConcurrentSkipListMap}, which {@code ConcurrentMap.class} and
     *         {@code ConcurrentNavigableMap.class} also resolve to) and {@code urlQuery} contains a token
     *         without {@code '='}; use a {@code null}-tolerant {@code Map} or
     *         {@link #decodeToMultimap(String)} instead
     * @throws RuntimeException if {@code targetType} is a bean type whose instance cannot be created or completed (for example
     *         its constructor or builder throws)
     * @see #decode(String, Class)
     */
    public static <T> T decodeLenient(final String urlQuery, final Class<? extends T> targetType)
            throws IllegalArgumentException, NullPointerException, RuntimeException {
        return decodeLenient(urlQuery, IOUtil.DEFAULT_CHARSET, targetType);
    }

    /**
     * Leniently decodes a URL-encoded query string into a bean or map. Invalid or incomplete
     * percent escapes are retained literally, and malformed encoded byte sequences are replaced.
     *
     * @param <T> the target type
     * @param urlQuery the URL query string to decode, may be {@code null} or empty
     * @param charset the charset used to decode percent-encoded bytes; {@code null} selects UTF-8
     * @param targetType the supported bean or map type; must not be {@code null}
     * @return a populated target instance
     * @throws IllegalArgumentException if {@code targetType} is {@code null}, neither a {@code Map} type nor a supported
     *         bean class, or a {@code Map} type for which no assignable mutable instance can be created (such as
     *         {@link ImmutableMap} or {@link java.util.EnumMap}), or if a decoded value cannot be converted
     * @throws NullPointerException if the {@code Map} created for {@code targetType} does not permit
     *         {@code null} values (for example {@code Hashtable}, {@code ConcurrentHashMap} or
     *         {@code ConcurrentSkipListMap}, which {@code ConcurrentMap.class} and
     *         {@code ConcurrentNavigableMap.class} also resolve to) and {@code urlQuery} contains a token
     *         without {@code '='}; use a {@code null}-tolerant {@code Map} or
     *         {@link #decodeToMultimap(String)} instead
     * @throws RuntimeException if {@code targetType} is a bean type whose instance cannot be created or completed (for example
     *         its constructor or builder throws)
     * @see #decode(String, Charset, Class)
     */
    public static <T> T decodeLenient(final String urlQuery, final Charset charset, final Class<? extends T> targetType)
            throws IllegalArgumentException, NullPointerException, RuntimeException {
        return decode(urlQuery, charset, targetType, false);
    }

    /**
     * @throws IllegalArgumentException if {@code targetType} is null, a mutable instance of the requested map type
     *         cannot be created, the target is not a map or bean type, or strict decoding rejects malformed input
     * @throws NullPointerException if a valueless query parameter is inserted into a map that does not permit null values
     * @throws RuntimeException if a bean target cannot be created or completed
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static <T> T decode(final String urlQuery, final Charset charset, final Class<? extends T> targetType, final boolean strict)
            throws IllegalArgumentException, NullPointerException, RuntimeException {
        N.checkArgNotNull(targetType, cs.targetType);

        if (Map.class.isAssignableFrom(targetType)) {
            // Suppliers.ofMap maps the bare Map/AbstractMap interfaces to HashMap, which would make
            // decode(q, charset, Map.class) lose the parameter order that every other decode overload
            // preserves. Only the unspecific types are redirected; a concrete request is honored, or rejected
            // just below if no assignable instance can be created for it.
            final Map<String, String> result = Map.class.equals(targetType) || AbstractMap.class.equals(targetType) ? new LinkedHashMap<>()
                    : (Map<String, String>) Suppliers.ofMap((Class) targetType).get();

            // Suppliers.ofMap substitutes a plain HashMap/TreeMap for the Map types it cannot build
            // (EnumMap, ImmutableMap, ImmutableSortedMap, ImmutableNavigableMap), and the unchecked cast
            // below erases, so the caller used to get a bare ClassCastException in its own frame. Reject
            // them here, the way Suppliers.ofMap already rejects the sibling ImmutableBiMap.
            if (!targetType.isInstance(result)) {
                throw new IllegalArgumentException("Cannot decode into " + targetType.getName() + ": no mutable instance of that type can be created");
            }

            return (T) decodeIntoMap(urlQuery, charset, result, strict);
        }

        return decodeToBean(urlQuery, charset, ParserUtil.getBeanInfo(targetType), strict);
    }

    static <T> T decodeToBean(final String urlQuery, final Charset charset, final java.lang.reflect.Type targetType, final boolean strict) {
        return decodeToBean(urlQuery, charset, ParserUtil.getBeanInfo(targetType), strict);
    }

    private static <T> T decodeToBean(final String urlQuery, final Charset charset, final BeanInfo beanInfo, final boolean strict) {
        final Object result = beanInfo.createBeanResult();

        if (Strings.isEmpty(urlQuery)) {
            return beanInfo.finishBeanResult(result);
        }

        forEachDecodedQueryParameter(urlQuery, charset, strict, (name, value) -> {
            final PropInfo propInfo = beanInfo.getPropInfo(name);

            if (propInfo != null) {
                // The read-only check must come before readPropValue(..): the text used to be converted first and
                // only the setter ignored a getter-only (computed) property, so an unconvertible value for a
                // property that is ignored anyway ("doubleCount=notAnInt") failed the whole decode.
                if (propInfo.isSkippedOnWrite()) {
                    return;
                }

                final Object propValue = value == null ? propInfo.type.defaultValue() : propInfo.readPropValue(value);
                propInfo.setPropValue(result, propValue);
                return;
            }

            // Dotted nested path ("detail.count"): convert through the LEAF PropInfo of the chain with
            // readPropValue(..), exactly as a top-level property is converted above.
            // Bug fix: r141 handed the raw String to beanInfo.setPropValue(..), which left the conversion to the
            // leaf's own PropInfo.setPropValue(..) fallback. For the int, Integer, char, Date and long[] leaves
            // compared against r141 the result is the same ("detail.count=7" set the int 7 then too). It differs
            // for a String[] and for a List<String> leaf, which r141 filled with the whole text as their single
            // element and which are now parsed like a top-level property of that type:
            //   "detail.tags=a,b"                 String[] {"a", "b"}  (r141: {"a,b"}); elements are trimmed
            //   "detail.names=a,b"                List ["a", "b"]      (r141: ["a,b"])
            //   "detail.names=%5B%22a%22%2C%22b%22%5D", i.e. the JSON array text ["a","b"]
            //                                     List ["a", "b"]      (r141: one element holding that text);
            //                                     likewise for a String[] leaf
            //   "detail.tags=", "detail.names="   null                 (r141: {""} / [""]); a blank value too
            // The leaf's read-only check precedes the conversion for the same reason as above; such a value was
            // skipped before too (beanInfo.setPropValue(..) ignores a read-only leaf), it just is no longer
            // converted first.
            final List<PropInfo> chain = beanInfo.getPropInfoChain(name);

            if (chain.isEmpty()) {
                return;
            }

            Beans.checkNewBeanDottedPathMutable(beanInfo, name, chain);

            final PropInfo leafPropInfo = chain.get(chain.size() - 1);

            if (leafPropInfo.isSkippedOnWrite()) {
                return;
            }

            final Object propValue = value == null ? leafPropInfo.type.defaultValue() : leafPropInfo.readPropValue(value);
            beanInfo.setPropValue(result, name, propValue, true);
        });

        return beanInfo.finishBeanResult(result);
    }

    /**
     * Visits the non-empty query tokens separated by {@code '&'} or {@code ';'} after form decoding.
     * Empty tokens caused by leading, trailing, or consecutive separators are skipped, while whitespace-only
     * tokens are deliberately preserved. A token without {@code '='} is reported with a {@code null} value.
     *
     * @param urlQuery the raw query string, without any leading {@code '?'}; must not be {@code null}
     * @param charset the charset used to decode percent escapes and {@code '+'}
     * @param strict {@code true} to reject a malformed percent escape with an
     *        {@link IllegalArgumentException}; {@code false} to pass it through unchanged
     * @param action receives each decoded name and its value, or {@code null} for a valueless token
     * @throws IllegalArgumentException if {@code strict} is {@code true} and a percent escape or its encoded byte sequence is malformed
     */
    private static void forEachDecodedQueryParameter(final String urlQuery, final Charset charset, final boolean strict,
            final BiConsumer<String, String> action) throws IllegalArgumentException {
        final int len = urlQuery.length();
        int tokenStart = 0;
        // The first '=' of the current token, tracked while the token is being scanned. Looking it up with
        // indexOf(..) instead searched to the END of the whole query and then discarded anything past the
        // token, so a query of valueless tokens ("a&b&c&...") re-scanned the tail once per token - quadratic
        // in the query length.
        int separatorIndex = -1;

        for (int tokenEnd = 0; tokenEnd <= len; tokenEnd++) {
            if (tokenEnd < len) {
                final char ch = urlQuery.charAt(tokenEnd);

                if (ch != QP_SEP_A && ch != QP_SEP_S) {
                    if (separatorIndex < tokenStart && ch == '=') {
                        separatorIndex = tokenEnd;
                    }

                    continue;
                }
            }

            if (tokenStart < tokenEnd) {
                final String name;
                final String value;

                if (separatorIndex < tokenStart) {
                    name = decodeFormFields(urlQuery.substring(tokenStart, tokenEnd), charset, strict);
                    value = null;
                } else {
                    name = decodeFormFields(urlQuery.substring(tokenStart, separatorIndex), charset, strict);
                    value = decodeFormFields(urlQuery.substring(separatorIndex + 1, tokenEnd), charset, strict);
                }

                action.accept(name, value);
            }

            tokenStart = tokenEnd + 1;
        }
    }

    /**
     * Converts a parameter map (with String array values) into a bean of the specified type.
     * <p>
     * This method is typically used to convert HTTP servlet request parameters into a JavaBean.
     * The keys in the map should correspond to bean property names (exact match first, falling back to case-insensitive matching,
     * as well as dot-separated nested property paths). Values are String arrays,
     * where each array contains one or more values for the corresponding property. When the target property type is
     * {@code String[]}, a defensive copy of the non-empty parameter array is set directly. Otherwise, values are joined
     * with {@code ", "} and converted to the property type. Read-only and unmatched properties are ignored.
     * </p>
     * <p>
     * If a parameter value is {@code null}, empty, or contains only a single empty or {@code null} string, the
     * property is set to its default value (as determined by the property type). A {@code null} element inside a
     * multi-element array is joined as the text {@code "null"}.
     * </p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, String[]> params = new HashMap<>();
     * params.put("name", new String[] {"Alice"});
     * params.put("tags", new String[] {"java", "coding"});
     * User user = URLEncodedUtil.convertToBean(params, User.class);
     * // user: {name="Alice", tags="java, coding"}
     * }</pre>
     *
     * @param <T> the type of the bean to create.
     * @param parameters the map of parameters to convert, where keys are property names and values are String arrays;
     *                   may be {@code null} or empty.
     * @param targetType the class of the bean to create and populate; must not be {@code null}.
     * @return an instance of type T with properties populated from the parameter map;
     *         returns an empty instance if {@code parameters} is {@code null} or empty.
     * @throws IllegalArgumentException if {@code targetType} is {@code null} or not a supported bean type, a parameter name
     *         in {@code parameters} is {@code null}, or a parameter value cannot be converted to its property type.
     * @throws UnsupportedOperationException if a dotted parameter path targets a builder-based immutable bean or an immutable intermediate bean.
     * @throws RuntimeException if the bean instance cannot be created or completed (for example its constructor or builder throws)
     */
    public static <T> T convertToBean(final Map<String, String[]> parameters, final Class<? extends T> targetType)
            throws IllegalArgumentException, UnsupportedOperationException, RuntimeException {
        N.checkArgNotNull(targetType, cs.targetType);

        final BeanInfo beanInfo = ParserUtil.getBeanInfo(targetType);
        final Object result = beanInfo.createBeanResult();

        if (N.isEmpty(parameters)) {
            return beanInfo.finishBeanResult(result);
        }

        for (final Map.Entry<String, String[]> entry : parameters.entrySet()) { //NOSONAR
            final String name = entry.getKey();
            final PropInfo directPropInfo = beanInfo.getPropInfo(name);
            final PropInfo targetPropInfo;

            // Resolve the property that actually receives the value before converting anything: the direct
            // property, or the LEAF of the dotted nested path (a nested path used to get the joined text as a raw
            // String, converted only by the leaf's PropInfo.setPropValue(..) fallback). Read-only (getter-only) targets are skipped
            // here, ahead of readPropValue(..) below; converting first made an unconvertible value for an ignored
            // property fail the whole call. String[] values are cloned so the bean never aliases the caller's array.
            if (directPropInfo != null) {
                if (directPropInfo.isSkippedOnWrite()) {
                    continue;
                }

                targetPropInfo = directPropInfo;
            } else {
                final List<PropInfo> chain = beanInfo.getPropInfoChain(name);

                if (chain.isEmpty()) {
                    continue;
                }

                Beans.checkNewBeanDottedPathMutable(beanInfo, name, chain);

                targetPropInfo = chain.get(chain.size() - 1);

                if (targetPropInfo.isSkippedOnWrite()) {
                    continue;
                }
            }

            final String[] values = entry.getValue();
            final Object propValue;

            if (N.isEmpty(values) || (values.length == 1 && Strings.isEmpty(values[0]))) {
                propValue = targetPropInfo.type.defaultValue();
            } else if (targetPropInfo.type.javaType().equals(String[].class)) {
                propValue = values.clone();
            } else {
                propValue = targetPropInfo.readPropValue(Strings.join(values, ", "));
            }

            if (directPropInfo != null) {
                directPropInfo.setPropValue(result, propValue);
            } else {
                beanInfo.setPropValue(result, name, propValue, true);
            }
        }

        return beanInfo.finishBeanResult(result);
    }

    /**
     * @throws IllegalArgumentException if {@code strict} is {@code true} and a percent escape or its encoded byte sequence is malformed
     */
    private static String decodeFormFields(final String content, final Charset charset, final boolean strict) throws IllegalArgumentException {
        if (content == null) {
            return null;
        }

        return urlDecode(content, (charset != null) ? charset : IOUtil.DEFAULT_CHARSET, true, strict);
    }

    /**
     * Decodes a percent-encoded URL string back to its original text representation.
     * {@code %XX} sequences are interpreted as byte values and decoded using the given charset.
     * Characters that appear literally in the string (i.e., not encoded) are retained unchanged.
     *
     * @param content the string to decode; {@code null} returns {@code null}.
     * @param charset the charset used to decode percent-encoded byte sequences;
     *                must not be {@code null}.
     * @param plusAsBlank if {@code true}, {@code '+'} characters are converted to spaces
     *                    (required for {@code application/x-www-form-urlencoded} query strings);
     *                    if {@code false}, {@code '+'} is left as-is.
     * @param strict if {@code true}, malformed escapes and invalid encoded byte sequences are rejected;
     *               otherwise malformed escapes are retained and invalid byte sequences are replaced
     * @return the decoded string.
     * @throws IllegalArgumentException in strict mode if a percent escape or encoded byte sequence is malformed
     */
    private static String urlDecode(final String content, final Charset charset, final boolean plusAsBlank, final boolean strict)
            throws IllegalArgumentException {
        if (content == null) {
            return null;
        }

        // Nothing to decode: the loop below would copy every character unchanged.
        if (content.indexOf('%') < 0 && (!plusAsBlank || content.indexOf('+') < 0)) {
            return content;
        }

        // Decode each contiguous escape run as bytes. Literal characters must not be round-tripped
        // through the selected charset: URLDecoder semantics retain them as-is, and doing otherwise
        // both corrupts unrepresentable Unicode and requires unsafe fixed-size byte estimates for
        // stateful encoders such as ISO-2022-JP.
        final StringBuilder result = new StringBuilder(content.length());
        byte[] escapedBytes = null;
        CharsetDecoder decoder = null;

        for (int i = 0, len = content.length(); i < len;) {
            final char c = content.charAt(i);

            if (c == '%') {
                final int escapeStart = i;
                final int upperDigit = i + 1 < len ? asciiHexDigit(content.charAt(i + 1)) : -1;
                final int lowerDigit = i + 2 < len ? asciiHexDigit(content.charAt(i + 2)) : -1;

                if (upperDigit < 0 || lowerDigit < 0) {
                    if (strict) {
                        throw new IllegalArgumentException(
                                "Invalid percent escape at index " + escapeStart + ": '%' must be followed by two ASCII hexadecimal digits");
                    }

                    result.append(c);
                    i++;
                    continue;
                }

                // Start with a small capped buffer and grow on demand up to len / 3 so a single escape
                // in a multi-megabyte input does not allocate a len / 3 byte array.
                if (escapedBytes == null) {
                    escapedBytes = new byte[Math.min(len / 3, 64)];
                }

                escapedBytes[0] = (byte) ((upperDigit << 4) + lowerDigit);
                int byteCount = 1;
                i += 3;

                while (i + 2 < len && content.charAt(i) == '%') {
                    final int nextUpperDigit = asciiHexDigit(content.charAt(i + 1));
                    final int nextLowerDigit = asciiHexDigit(content.charAt(i + 2));

                    if (nextUpperDigit < 0 || nextLowerDigit < 0) {
                        break;
                    }

                    if (byteCount == escapedBytes.length) {
                        final int newLen = (int) Math.min(len / 3, (long) escapedBytes.length << 1);
                        escapedBytes = N.copyOf(escapedBytes, newLen);
                    }

                    escapedBytes[byteCount++] = (byte) ((nextUpperDigit << 4) + nextLowerDigit);
                    i += 3;
                }

                if (charset == Charsets.UTF_8 && appendWellFormedUtf8(escapedBytes, byteCount, result)) {
                    // Decoded directly; a malformed UTF-8 run is left to the decoder paths below, which reject or replace it.
                } else if (strict) {
                    // CharsetDecoder.decode(ByteBuffer) resets the decoder before each run, so one instance serves all runs.
                    if (decoder == null) {
                        decoder = charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT);
                    }

                    try {
                        result.append(decoder.decode(ByteBuffer.wrap(escapedBytes, 0, byteCount)));
                    } catch (final CharacterCodingException e) {
                        throw new IllegalArgumentException("Invalid percent-encoded byte sequence at index " + escapeStart + " for charset " + charset.name(),
                                e);
                    }
                } else {
                    result.append(new String(escapedBytes, 0, byteCount, charset));
                }
            } else if (plusAsBlank && c == '+') {
                result.append(' ');
                i++;
            } else {
                // Invalid/incomplete percent escapes are retained verbatim, one character at a
                // time, so Unicode following an invalid '%' is never narrowed to a byte.
                result.append(c);
                i++;
            }
        }

        return result.toString();
    }

    /**
     * Appends the characters of {@code bytes[0, count)} if they are well-formed UTF-8, decoded exactly as the UTF-8
     * decoder decodes them but without a decoder or any buffer, and returns {@code true}. For any malformed sequence
     * (bad lead or continuation byte, truncation, overlong form, encoded surrogate, value above U+10FFFF) the output is
     * restored and {@code false} is returned, so the caller's decoder path rejects or replaces the run as before.
     */
    private static boolean appendWellFormedUtf8(final byte[] bytes, final int count, final StringBuilder output) {
        final int mark = output.length();

        for (int i = 0; i < count;) {
            final int lead = bytes[i] & 0xFF;
            // Sequence length by lead byte: 1 for ASCII, 2 for C2..DF, 3 for E0..EF, 4 for F0..F4, 0 for any other lead.
            final int length = lead < 0x80 ? 1 : lead < 0xC2 ? 0 : lead < 0xE0 ? 2 : lead < 0xF0 ? 3 : lead < 0xF5 ? 4 : 0;
            int codePoint = length == 1 ? lead : lead & (0xFF >> (length + 1));
            boolean wellFormed = length > 0 && i + length <= count;

            for (int j = i + 1; wellFormed && j < i + length; j++) {
                wellFormed = (bytes[j] & 0xC0) == 0x80;
                codePoint = (codePoint << 6) | (bytes[j] & 0x3F);
            }

            if (!wellFormed || (length == 3 && (codePoint < 0x800 || Character.isSurrogate((char) codePoint)))
                    || (length == 4 && (codePoint < 0x10000 || codePoint > Character.MAX_CODE_POINT))) {
                output.setLength(mark);
                return false;
            }

            output.appendCodePoint(codePoint);
            i += length;
        }

        return true;
    }

    private static int asciiHexDigit(final char ch) {
        if (ch >= '0' && ch <= '9') {
            return ch - '0';
        } else if (ch >= 'A' && ch <= 'F') {
            return ch - 'A' + 10;
        } else if (ch >= 'a' && ch <= 'f') {
            return ch - 'a' + 10;
        }

        return -1;
    }
}
