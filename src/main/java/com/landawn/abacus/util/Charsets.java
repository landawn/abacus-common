/*
 * Copyright (C) 2015 HaiYang Li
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

package com.landawn.abacus.util;

import java.nio.charset.Charset;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnsupportedCharsetException;
import java.util.Locale;
import java.util.Map;

/**
 * A utility class providing convenient access to commonly used character encodings
 * and charset management functionality.
 *
 * <p>This class provides static constants for standard charsets and a caching
 * mechanism for charset lookup by name. All standard charset constants are
 * guaranteed to be available on every implementation of the Java platform.</p>
 *
 * <p>The class maintains an internal cache of charset instances to avoid the
 * overhead of repeated charset lookups. The cache is pre-populated with all
 * standard charsets and grows as new charsets are requested.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Using predefined constants
 * byte[] utf8Bytes = "Hello".getBytes(Charsets.UTF_8);
 * String text = new String(utf8Bytes, Charsets.UTF_8);
 *
 * // Getting charset by name (cached)
 * Charset gbk = Charsets.get("GBK");
 * byte[] gbkBytes = "你好".getBytes(gbk);
 * }</pre>
 *
 * @see java.nio.charset.Charset
 * @see java.nio.charset.StandardCharsets
 */
public final class Charsets {

    /**
     * Seven-bit ASCII, also known as ISO646-US, also known as the
     * Basic Latin block of the Unicode character set.
     *
     * <p>This charset is guaranteed to be available on all Java platforms.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] asciiBytes = "Hello".getBytes(Charsets.US_ASCII);
     * }</pre>
     *
     */
    public static final Charset US_ASCII = StandardCharsets.US_ASCII;

    /**
     * ISO Latin Alphabet No. 1, also known as ISO-LATIN-1.
     *
     * <p>This charset is guaranteed to be available on all Java platforms.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] latinBytes = "Café".getBytes(Charsets.ISO_8859_1);
     * }</pre>
     *
     */
    public static final Charset ISO_8859_1 = StandardCharsets.ISO_8859_1;

    /**
     * Eight-bit UCS Transformation Format.
     *
     * <p>UTF-8 is the most widely used character encoding on the web and
     * is recommended for new applications. This charset is guaranteed to
     * be available on all Java platforms.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] utf8Bytes = "Hello 世界".getBytes(Charsets.UTF_8);
     * String text = new String(utf8Bytes, Charsets.UTF_8);
     * }</pre>
     *
     */
    public static final Charset UTF_8 = StandardCharsets.UTF_8;

    /**
     * Sixteen-bit UCS Transformation Format, byte order identified by an
     * optional byte-order mark.
     *
     * <p>This charset is guaranteed to be available on all Java platforms.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] utf16Bytes = "Hello".getBytes(Charsets.UTF_16);
     * }</pre>
     *
     */
    public static final Charset UTF_16 = StandardCharsets.UTF_16;

    /**
     * Sixteen-bit UCS Transformation Format, big-endian byte order.
     *
     * <p>This charset is guaranteed to be available on all Java platforms.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] utf16beBytes = "Hello".getBytes(Charsets.UTF_16BE);
     * }</pre>
     *
     */
    public static final Charset UTF_16BE = StandardCharsets.UTF_16BE;

    /**
     * Sixteen-bit UCS Transformation Format, little-endian byte order.
     *
     * <p>This charset is guaranteed to be available on all Java platforms.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] utf16leBytes = "Hello".getBytes(Charsets.UTF_16LE);
     * }</pre>
     *
     */
    public static final Charset UTF_16LE = StandardCharsets.UTF_16LE;

    /**
     * The default charset of this Java virtual machine.
     *
     * <p>The default charset is determined during virtual-machine startup. On JDK 18 and later it is
     * UTF-8 regardless of the platform locale (JEP 400); on JDK 17 and earlier - and on any JDK started
     * with {@code -Dfile.encoding=COMPAT} - it depends on the locale and charset of the underlying
     * operating system. Code that needs a stable encoding should name one explicitly rather than rely
     * on this constant.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Charset systemDefault = Charsets.DEFAULT;
     * System.out.println("System default charset: " + systemDefault.name());
     * }</pre>
     *
     */
    public static final Charset DEFAULT = Charset.defaultCharset();

    private static final Map<String, Charset> charsetPool = new ConcurrentCacheMap<>(128);

    static {
        // Keys are upper-cased to match the folding done by get(String).
        for (final Charset cs : new Charset[] { US_ASCII, ISO_8859_1, UTF_8, UTF_16BE, UTF_16LE, UTF_16 }) {
            charsetPool.put(cs.name().toUpperCase(Locale.ROOT), cs);
        }
    }

    private Charsets() {
        // Utility class - prevent instantiation
    }

    /**
     * Returns a charset object for the named charset.
     *
     * <p>Results for standard charsets ({@code US-ASCII}, {@code ISO-8859-1}, {@code UTF-8},
     * {@code UTF-16}, {@code UTF-16BE}, {@code UTF-16LE}) and previously resolved names are reused.
     * Unresolved names are looked up via {@link Charset#forName(String)} and then retained for later
     * calls. Lookup is case-insensitive, matching {@link Charset#forName(String)}, so names differing
     * only in case share one cache entry. Resolving an uncached name is atomic per case-folded name
     * (the cache delegates to {@link java.util.concurrent.ConcurrentHashMap#computeIfAbsent}), so
     * concurrent callers resolve it at most once and all receive the same cached instance.</p>
     *
     * <p>The cache never evicts. Because entries are keyed case-insensitively it is bounded by the set
     * of charset names and aliases the platform actually supports, whatever spellings callers use.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Get charset by canonical name
     * Charset gbk = Charsets.get("GBK");
     * byte[] bytes = "你好".getBytes(gbk);
     *
     * // Get charset by alias (resolved to its canonical charset)
     * Charset utf8 = Charsets.get("utf8");
     *
     * // Multiple calls return the same cached instance (reference equality)
     * Charset utf8_1 = Charsets.get("UTF-8");
     * Charset utf8_2 = Charsets.get("UTF-8");
     * assert utf8_1 == utf8_2;  // true - same cached instance
     * }</pre>
     *
     * @param charsetName the name of the requested charset; may be either a canonical name
     *                    (e.g., {@code "UTF-8"}) or an alias (e.g., {@code "utf8"}); must not be {@code null}
     * @return a charset object for the named charset, either from cache or newly created
     * @throws IllegalArgumentException if {@code charsetName} is {@code null}
     * @throws IllegalCharsetNameException if the given charset name is illegal (as defined by
     *         {@link Charset#forName(String)})
     * @throws UnsupportedCharsetException if no support for the named charset is available
     *         in this instance of the Java virtual machine
     * @see Charset#forName(String)
     * @see StandardCharsets
     */
    public static Charset get(final String charsetName) throws IllegalArgumentException, IllegalCharsetNameException, UnsupportedCharsetException {
        N.checkArgNotNull(charsetName, cs.charsetName);

        boolean hasLower = false;

        // Validate before Unicode uppercasing can turn an illegal name into a cached ASCII alias.
        for (int i = 0, len = charsetName.length(); i < len; i++) {
            final char ch = charsetName.charAt(i);
            if (ch > 0x7f) {
                throw new IllegalCharsetNameException(charsetName);
            }
            if (ch >= 'a' && ch <= 'z') {
                hasLower = true;
            }
        }

        // ASCII case folding shares cache entries without changing the original name's validity.
        final String key = hasLower ? charsetName.toUpperCase(Locale.ROOT) : charsetName;
        final Charset cached = charsetPool.get(key);
        if (cached != null) {
            return cached;
        }

        return charsetPool.computeIfAbsent(key, name -> Charset.forName(charsetName));
    }
}
