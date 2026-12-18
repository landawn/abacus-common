/*
 * Copyright (C) 2019 HaiYang Li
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

import java.io.Closeable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.parser.ParserUtil;
import com.landawn.abacus.parser.ParserUtil.BeanInfo;
import com.landawn.abacus.parser.ParserUtil.PropInfo;
import com.landawn.abacus.util.u.Optional;

/**
 * A fluent string joining utility that concatenates elements into a single string with configurable
 * separators, prefixes, and suffixes. This final class provides a builder-pattern API for efficiently
 * constructing formatted strings from various data types including primitives, arrays, collections,
 * maps, and Java beans with extensive customization options for output formatting.
 *
 * <p>Joiner excels at creating formatted strings for logging, output generation, delimited text, and
 * any scenario requiring controlled string concatenation. It supports automatic {@code null} handling,
 * whitespace trimming, conditional appending, and efficient buffer management for high-performance
 * string building operations with minimal memory allocation overhead.</p>
 *
 * <p><b>Escaping:</b> This class only inserts delimiters; it does not quote or escape CSV fields,
 * HTML/XML, or SQL. Use a format-aware encoder, and use parameterized statements for SQL, whenever
 * input may contain delimiters, markup, or untrusted data.</p>
 *
 * <p><b>Key Features:</b></p>
 * <ul>
 *   <li><b>Fluent Interface:</b> Method chaining for readable and concise string building</li>
 *   <li><b>Flexible Separators:</b> Custom delimiters between elements and key-value pairs</li>
 *   <li><b>Prefix/Suffix Support:</b> Automatic wrapping with configurable prefix and suffix</li>
 *   <li><b>Null Handling:</b> Skip nulls or replace with custom text</li>
 *   <li><b>Whitespace Control:</b> Automatic trimming before appending elements</li>
 *   <li><b>Type Diversity:</b> Support for primitives, objects, arrays, collections, maps, and beans</li>
 *   <li><b>Buffer Reuse:</b> Optional buffer caching for reduced memory allocation</li>
 *   <li><b>Resource Management:</b> Implements {@link Closeable} for proper resource cleanup</li>
 * </ul>
 *
 * <p><b>IMPORTANT - Final Class &amp; Resource Management:</b></p>
 * <ul>
 *   <li>This is a <b>final class</b> that cannot be extended for API stability</li>
 *   <li>Implements {@link Closeable} - should be closed when buffer reuse is enabled</li>
 *   <li>Not thread-safe - each thread should use separate instances</li>
 *   <li>Internal buffer is recycled after {@link #toString()} when reuse is enabled</li>
 * </ul>
 *
 * <p><b>Common Use Cases:</b></p>
 * <ul>
 *   <li><b>Logging &amp; Debug Output:</b> Formatted object representation for debugging</li>
 *   <li><b>Delimited Text:</b> Joining fields that are already quoted or escaped by a format-aware encoder</li>
 *   <li><b>SQL Fragments:</b> Joining fixed identifiers or {@code ?} placeholders &mdash; never SQL values</li>
 *   <li><b>Markup Fragments:</b> Joining already-encoded HTML/XML fragments</li>
 *   <li><b>Configuration Display:</b> Formatted key-value pair output</li>
 *   <li><b>Report Generation:</b> Structured text output with custom formatting</li>
 * </ul>
 *
 * <p>Each of those uses assumes the individual elements were encoded elsewhere; see <b>Escaping</b> above.</p>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Basic element joining
 * String result = Joiner.with(", ").append("apple").append("banana").append("cherry").toString();
 * // Result: "apple, banana, cherry"
 *
 * // Collection joining with prefix/suffix
 * List<String> names = Arrays.asList("Alice", "Bob", "Charlie");
 * String formatted = Joiner.with(", ", "[", "]").appendAll(names).toString();
 * // Result: "[Alice, Bob, Charlie]"
 *
 * // Map entries with custom key-value separator
 * Map<String, Integer> scores = new LinkedHashMap<>();
 * scores.put("Alice", 95);
 * scores.put("Bob", 87);
 * scores.put("Charlie", 92);
 * String report = Joiner.with(", ", "=", "Scores: {", "}")
 *                       .appendEntries(scores)
 *                       .toString();
 * // Result: "Scores: {Alice=95, Bob=87, Charlie=92}"
 *
 * // Null handling and trimming
 * String missing = null;
 * String clean = Joiner.with(" | ")
 *                      .skipNulls()
 *                      .trimBeforeAppend()
 *                      .append("  hello  ")
 *                      .append(missing)
 *                      .append("  world  ")
 *                      .toString();
 * // Result: "hello | world"
 *
 * // Bean property joining
 * record Person(String name, int age, String title) {}
 * Person person = new Person("John", 30, "Engineer");
 * String info = Joiner.with(", ")
 *                     .appendBean(person)
 *                     .toString();
 * // Result: "name=John, age=30, title=Engineer"
 *
 * // High-performance with buffer reuse
 * try (Joiner joiner = Joiner.with(",").reuseBuffer()) {
 *     for (int i = 0; i < 1000; i++) {
 *         joiner.append(i);
 *     }
 *     String numbers = joiner.toString();
 * }
 * }</pre>
 *
 * <p><b>Factory Methods:</b></p>
 * <ul>
 *   <li>{@link #withDefault()} - Default configuration with comma separator</li>
 *   <li>{@link #with(CharSequence)} - Simple separator configuration</li>
 *   <li>{@link #with(CharSequence, CharSequence)} - Separator and key-value delimiter</li>
 *   <li>{@link #with(CharSequence, CharSequence, CharSequence)} - Separator with prefix/suffix</li>
 *   <li>{@link #with(CharSequence, CharSequence, CharSequence, CharSequence)} - Full configuration</li>
 * </ul>
 *
 * <p><b>Configuration Methods:</b></p>
 * <ul>
 *   <li>{@link #setEmptyValue(CharSequence)} - Value returned when no elements are appended</li>
 *   <li>{@link #trimBeforeAppend()} - Remove leading and trailing characters handled by {@link String#trim()}</li>
 *   <li>{@link #stripBeforeAppend()} - Remove leading and trailing Unicode whitespace</li>
 *   <li>{@link #skipNulls()} - Skip {@code null} elements instead of converting to text</li>
 *   <li>{@link #useForNull(String)} - Custom text for {@code null} values (default: "null")</li>
 *   <li>{@link #reuseBuffer()} - Enable buffer reuse for performance optimization</li>
 * </ul>
 *
 * <p><b>Append Operations:</b></p>
 * <ul>
 *   <li><b>Primitives:</b> {@code append(boolean/char/int/long/float/double)}</li>
 *   <li><b>Objects:</b> {@code append(Object)}, {@code appendIfNotNull(Object)}</li>
 *   <li><b>Arrays:</b> {@code appendAll(type[])} for all primitive and object arrays</li>
 *   <li><b>Collections:</b> {@code appendAll(Collection/Iterable/Iterator)} with optional filtering</li>
 *   <li><b>Key-Value Pairs:</b> {@code appendEntry(key, value)}, {@code appendEntries(Map)}</li>
 *   <li><b>Java Beans:</b> {@code appendBean(Object)} with property filtering options</li>
 * </ul>
 *
 * <p><b>Performance Characteristics:</b></p>
 * <ul>
 *   <li>Element appending: amortized time proportional to the appended text and separator lengths, plus rendering costs</li>
 *   <li>Collection appending: O(n + L), plus rendering costs, for n elements and L appended characters</li>
 *   <li>Memory usage: O(total content length) with optional buffer reuse</li>
 *   <li>Buffer management: Efficient reuse reduces garbage collection pressure</li>
 * </ul>
 *
 * <p><b>Thread Safety:</b>
 * Joiner instances are <b>not thread-safe</b>:</p>
 * <ul>
 *   <li>Each thread should use separate Joiner instances</li>
 *   <li>Concurrent access requires external synchronization</li>
 *   <li>{@link #close()} and {@link #toString()} are synchronized so that racing them cannot return the pooled
 *       buffer to the shared pool twice and corrupt unrelated code; appending is not synchronized and stays unsafe</li>
 *   <li>{@link #reuseBuffer()} returns builders to an internal pool after {@link #toString()} or {@link #close()}, but does not make instances thread-safe</li>
 * </ul>
 *
 * <p><b>Memory Management:</b></p>
 * <ul>
 *   <li>Use {@link #reuseBuffer()} for high-frequency operations</li>
 *   <li>Call {@link #close()} or use try-with-resources when buffer reuse is enabled</li>
 *   <li>When buffer reuse is enabled, the internal buffer is recycled after {@link #toString()}</li>
 *   <li>Consider buffer reuse for operations with many small strings</li>
 * </ul>
 *
 * <p><b>Integration Points:</b></p>
 * <ul>
 *   <li><b>{@link Splitter}:</b> Complementary class for string splitting operations</li>
 *   <li><b>{@link com.landawn.abacus.util.stream.Stream}:</b> Works with stream collectors and terminal operations</li>
 *   <li><b>{@link N}:</b> Utility class provides additional string manipulation methods</li>
 *   <li><b>Collections Framework:</b> Full compatibility with all collection types</li>
 * </ul>
 *
 * <p><b>Best Practices:</b></p>
 * <ul>
 *   <li>Use try-with-resources when enabling buffer reuse for automatic cleanup</li>
 *   <li>Configure {@code null} handling and trimming before appending elements</li>
 *   <li>Use appropriate factory methods to minimize configuration code</li>
 *   <li>Consider using {@link #mapIfNotEmpty(Function)} for conditional processing</li>
 *   <li>Create a fresh instance for each result; a Joiner is a mutable accumulator, not a reusable configuration template</li>
 * </ul>
 *
 * <p><b>Advanced Features:</b></p>
 * <ul>
 *   <li><b>Conditional Appending:</b> {@code appendIf(boolean, Supplier)} for dynamic content</li>
 *   <li><b>String Repetition:</b> {@code repeat(String, int)} for pattern generation</li>
 *   <li><b>Joiner Merging:</b> {@code merge(Joiner)} for combining multiple joiners</li>
 *   <li><b>Functional Mapping:</b> {@code map(Function)} and {@code mapIfNotEmpty(Function)}</li>
 *   <li><b>Bean Filtering:</b> Property selection and filtering for bean serialization</li>
 * </ul>
 *
 * <p><b>Error Handling:</b></p>
 * <ul>
 *   <li>Throws {@link IllegalArgumentException} for {@code null} factory method parameters</li>
 *   <li>Throws {@link IllegalStateException} when an append or configuration operation is called after the Joiner is closed</li>
 *   <li>Throws {@link IndexOutOfBoundsException} for invalid range operations</li>
 *   <li>Propagates {@link IOException} from {@link #appendTo(Appendable)} operations</li>
 * </ul>
 *
 * <p><b>Constants:</b></p>
 * <ul>
 *   <li>{@link #DEFAULT_DELIMITER} - Default element separator (", ")</li>
 *   <li>{@link #DEFAULT_KEY_VALUE_DELIMITER} - Default key-value separator ("=")</li>
 * </ul>
 *
 * @see Splitter
 * @see StringBuilder
 * @see Closeable
 * @see com.landawn.abacus.util.stream.Stream
 * @see java.util.stream.Collectors#joining()
 * @see String#join(CharSequence, CharSequence...)
 */
public final class Joiner implements Closeable {

    /**
     * The default delimiter used to separate elements when joining.
     */
    public static final String DEFAULT_DELIMITER = Strings.ELEMENT_SEPARATOR;

    /**
     * The default delimiter used to separate keys and values in key-value pairs.
     */
    public static final String DEFAULT_KEY_VALUE_DELIMITER = "=";

    private final String prefix;

    private final String separator;

    private final String keyValueDelimiter;

    private final String suffix;

    private final boolean isEmptySeparator;

    private final boolean isEmptyKeyValueDelimiter;

    private boolean trimBeforeAppend = false;

    private boolean stripBeforeAppend = false;

    private boolean skipNulls = false;

    private boolean reuseBuffer = false;

    private String nullText = Strings.NULL;

    private StringBuilder buffer;

    private String emptyValue;

    private String latestToStringValue;

    private volatile boolean isClosed;

    /**
     * Constructs a new {@code Joiner} with the specified element separator.
     * Uses {@link #DEFAULT_KEY_VALUE_DELIMITER} as the key-value delimiter, and empty strings for prefix and suffix.
     *
     * @param separator the delimiter inserted between joined elements; must not be {@code null}
     * @throws IllegalArgumentException if {@code separator} is {@code null}
     */
    Joiner(final CharSequence separator) throws IllegalArgumentException {
        this(separator, DEFAULT_KEY_VALUE_DELIMITER);
    }

    /**
     * Constructs a new {@code Joiner} with the specified element separator and key-value delimiter.
     * Uses empty strings for prefix and suffix.
     *
     * @param separator the delimiter inserted between joined elements; must not be {@code null}
     * @param keyValueDelimiter the delimiter inserted between keys and values in key-value pairs; must not be {@code null}
     * @throws IllegalArgumentException if {@code separator} or {@code keyValueDelimiter} is {@code null}
     */
    Joiner(final CharSequence separator, final CharSequence keyValueDelimiter) throws IllegalArgumentException {
        this(separator, keyValueDelimiter, Strings.EMPTY, Strings.EMPTY);
    }

    /**
     * Constructs a new {@code Joiner} with the specified element separator, prefix, and suffix.
     * Uses {@link #DEFAULT_KEY_VALUE_DELIMITER} as the key-value delimiter.
     *
     * @param separator the delimiter inserted between joined elements; must not be {@code null}
     * @param prefix the string prepended to the result; must not be {@code null}
     * @param suffix the string appended to the result; must not be {@code null}
     * @throws IllegalArgumentException if {@code separator}, {@code prefix}, or {@code suffix} is {@code null}
     */
    Joiner(final CharSequence separator, final CharSequence prefix, final CharSequence suffix) throws IllegalArgumentException {
        this(separator, DEFAULT_KEY_VALUE_DELIMITER, prefix, suffix);
    }

    /**
     * Constructs a new {@code Joiner} with full configuration: element separator, key-value delimiter,
     * prefix, and suffix. This is the primary constructor; all other constructors delegate to this one.
     *
     * @param separator the delimiter inserted between joined elements; must not be {@code null}
     * @param keyValueDelimiter the delimiter inserted between keys and values in key-value pairs; must not be {@code null}
     * @param prefix the string prepended to the result; must not be {@code null}
     * @param suffix the string appended to the result; must not be {@code null}
     * @throws IllegalArgumentException if any of {@code separator}, {@code keyValueDelimiter}, {@code prefix}, or
     *         {@code suffix} is {@code null}.
     */
    Joiner(final CharSequence separator, final CharSequence keyValueDelimiter, final CharSequence prefix, final CharSequence suffix)
            throws IllegalArgumentException {
        N.checkArgNotNull(separator, "The separator must not be null");
        N.checkArgNotNull(keyValueDelimiter, "The keyValueDelimiter must not be null");
        N.checkArgNotNull(prefix, "The prefix must not be null");
        N.checkArgNotNull(suffix, "The suffix must not be null");

        // make defensive copies of arguments
        this.prefix = prefix.toString();
        this.separator = separator.toString();
        this.keyValueDelimiter = keyValueDelimiter.toString();
        this.suffix = suffix.toString();
        emptyValue = this.prefix.isEmpty() ? this.suffix : (this.suffix.isEmpty() ? this.prefix : this.prefix.concat(this.suffix));
        // Derive from the snapshotted fields, not from the caller's (possibly mutable) CharSequence arguments,
        // so these flags can never disagree with the strings this Joiner actually uses.
        isEmptySeparator = this.separator.isEmpty();
        isEmptyKeyValueDelimiter = this.keyValueDelimiter.isEmpty();
    }

    /**
     * Returns a default Joiner instance with default delimiter (", ") and default key-value delimiter ("=").
     * This is a convenience method equivalent to calling {@code with(DEFAULT_DELIMITER, DEFAULT_KEY_VALUE_DELIMITER)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner.withDefault().appendAll(new String[]{"a", "b", "c"}).toString();   // returns: "a, b, c"
     * }</pre>
     *
     * @return a new Joiner instance with default delimiters.
     * @see #with(CharSequence)
     * @see #with(CharSequence, CharSequence)
     * @see Splitter#withDefault()
     * @see Splitter.MapSplitter#withDefault()
     */
    @Beta
    public static Joiner withDefault() {
        return with(DEFAULT_DELIMITER, DEFAULT_KEY_VALUE_DELIMITER);
    }

    /**
     * Creates a new Joiner instance with the specified separator.
     * The key-value separator will be set to the default value ("=").
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner.with(", ").appendAll(new String[]{"a", "b", "c"}).toString();  // returns: "a, b, c"
     * Joiner.with("-").appendAll(new int[]{1, 2, 3}).toString();            // returns: "1-2-3"
     * }</pre>
     *
     * @param separator the delimiter to use between joined elements, must not be {@code null}.
     * @return a new Joiner instance with the specified separator.
     * @throws IllegalArgumentException if separator is {@code null}.
     */
    public static Joiner with(final CharSequence separator) throws IllegalArgumentException {
        return new Joiner(separator);
    }

    /**
     * Creates a new Joiner instance with the specified separator and key-value delimiter.
     * This is useful for joining map entries or key-value pairs.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner.with(", ", "=").appendEntry("key", "value").toString();   // returns: "key=value"
     * Map<String, Integer> map = new LinkedHashMap<>();
     * map.put("a", 1);
     * map.put("b", 2);
     * Joiner.with("; ", ": ").appendEntries(map).toString();           // returns: "a: 1; b: 2"
     * }</pre>
     *
     * @param separator the delimiter to use between joined elements, must not be {@code null}.
     * @param keyValueDelimiter the delimiter to use between keys and values, must not be {@code null}.
     * @return a new Joiner instance with the specified separators.
     * @throws IllegalArgumentException if separator or keyValueDelimiter is {@code null}.
     */
    public static Joiner with(final CharSequence separator, final CharSequence keyValueDelimiter) throws IllegalArgumentException {
        return new Joiner(separator, keyValueDelimiter);
    }

    /**
     * Creates a new Joiner instance with the specified separator, prefix, and suffix.
     * The prefix is prepended to the result and the suffix is appended to the result.
     *
     * <p><b>Note:</b> This 3-argument form takes {@code (separator, prefix, suffix)} &mdash; it does
     * <i>not</i> accept a key-value delimiter. The key-value delimiter defaults to {@code "="}
     * ({@link #DEFAULT_KEY_VALUE_DELIMITER}); use the 4-argument
     * {@link #with(CharSequence, CharSequence, CharSequence, CharSequence)} form to override it.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner.with(", ", "[", "]").appendAll(new String[]{"a", "b", "c"}).toString();  // returns: "[a, b, c]"
     * Joiner.with(" | ", "{", "}").appendAll(new int[]{1, 2, 3}).toString();          // returns: "{1 | 2 | 3}"
     * }</pre>
     *
     * @param separator the delimiter to use between joined elements, must not be {@code null}.
     * @param prefix the string to prepend to the result, must not be {@code null}.
     * @param suffix the string to append to the result, must not be {@code null}.
     * @return a new Joiner instance with the specified separator, prefix, and suffix.
     * @throws IllegalArgumentException if any parameter is {@code null}.
     */
    public static Joiner with(final CharSequence separator, final CharSequence prefix, final CharSequence suffix) throws IllegalArgumentException {
        return new Joiner(separator, prefix, suffix);
    }

    /**
     * Creates a new Joiner instance with the specified separator, key-value separator, prefix, and suffix.
     * This provides full control over all formatting aspects of the joiner.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner.with(", ", "=", "{", "}").appendEntry("a", 1).appendEntry("b", 2).toString();
     * // Returns: "{a=1, b=2}"
     * }</pre>
     *
     * @param separator the delimiter to use between joined elements, must not be {@code null}.
     * @param keyValueDelimiter the delimiter to use between keys and values, must not be {@code null}.
     * @param prefix the string to prepend to the result, must not be {@code null}.
     * @param suffix the string to append to the result, must not be {@code null}.
     * @return a new Joiner instance with all specified formatting options.
     * @throws IllegalArgumentException if any parameter is {@code null}.
     */
    public static Joiner with(final CharSequence separator, final CharSequence keyValueDelimiter, final CharSequence prefix, final CharSequence suffix)
            throws IllegalArgumentException {
        return new Joiner(separator, keyValueDelimiter, prefix, suffix);
    }

    /**
     * Sets the value to be returned when no elements have been added to the joiner.
     * By default, when no elements are added, the joiner returns prefix + suffix.
     * This method allows you to override that behavior.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner.with(", ").setEmptyValue("NONE").toString();                      // returns: "NONE"
     * Joiner.with(", ").setEmptyValue("[]").appendAll(new int[0]).toString();  // returns: "[]"
     * }</pre>
     *
     * @param emptyValue the value to return when no elements have been added, must not be {@code null}.
     * @return this Joiner instance for method chaining.
     * @throws IllegalStateException if this Joiner has been closed
     * @throws IllegalArgumentException if emptyValue is {@code null}.
     */
    public Joiner setEmptyValue(final CharSequence emptyValue) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        N.checkArgNotNull(emptyValue, "The empty value must not be null");

        this.emptyValue = emptyValue.toString();

        return this;
    }

    /**
     * Configures the joiner to remove leading and trailing characters handled by {@link String#trim()}
     * from each string element before appending. This affects String, CharSequence, and the string
     * representation of objects. Primitive values are not affected. Calling this method after
     * {@link #stripBeforeAppend()} switches the joiner back to trim mode.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner.with(", ").trimBeforeAppend().appendAll(new Object[]{"  a  ", " b ", "c  "}).toString();
     * // Returns: "a, b, c"
     * }</pre>
     *
     * @return this Joiner instance for method chaining.
     * @throws IllegalStateException if this Joiner has been closed
     * @see #stripBeforeAppend()
     */
    public Joiner trimBeforeAppend() throws IllegalStateException {
        assertNotClosed();

        trimBeforeAppend = true;
        stripBeforeAppend = false;

        return this;
    }

    /**
     * Configures the joiner to remove leading and trailing Unicode whitespace, as defined by
     * {@link Character#isWhitespace(char)}, from each string element before appending. This affects
     * String, CharSequence, and the string representation of objects. Primitive values are not
     * affected. Calling this method after {@link #trimBeforeAppend()} switches the joiner to strip mode.
     *
     * <p>Unlike {@link #trimBeforeAppend()}, this method removes Unicode whitespace such as the
     * em space ({@code U+2003}).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner.with(", ").stripBeforeAppend().append(" a ").append(" b ").toString();
     * // Returns: "a, b"
     * }</pre>
     *
     * @return this Joiner instance for method chaining.
     * @throws IllegalStateException if this Joiner has been closed
     * @see #trimBeforeAppend()
     * @see Strings#strip(String)
     */
    public Joiner stripBeforeAppend() throws IllegalStateException {
        assertNotClosed();

        stripBeforeAppend = true;
        trimBeforeAppend = false;

        return this;
    }

    /**
     * Configures the joiner to skip {@code null} elements instead of adding them to the result.
     * This applies to the single-element and unfiltered {@code appendAll} methods. Filtered
     * overloads let their predicate decide inclusion, and entry methods still render null keys
     * or values because each entry is one joined element.
     * By default, {@code null} values are converted to the string specified by {@link #useForNull(String)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner.with(", ").skipNulls().appendAll(new Object[]{"a", null, "b"}).toString();  // returns: "a, b"
     * Joiner.with(", ").appendAll(new Object[]{"a", null, "b"}).toString();              // returns: "a, null, b"
     * }</pre>
     *
     * @return this Joiner instance for method chaining.
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner skipNulls() throws IllegalStateException {
        assertNotClosed();

        skipNulls = true;

        return this;
    }

    /**
     * Sets the string representation to use for {@code null} values.
     * Operations that honor {@link #skipNulls()} do not use this text for skipped elements.
     * The default value is "null".
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner.with(", ").useForNull("N/A").appendAll(new Object[]{"a", null, "b"}).toString();
     * // Returns: "a, N/A, b"
     * }</pre>
     *
     * @param nullText the string to use for {@code null} values, if {@code null} is passed, "null" will be used.
     * @return this Joiner instance for method chaining.
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner useForNull(final String nullText) throws IllegalStateException {
        assertNotClosed();

        this.nullText = nullText == null ? Strings.NULL : nullText;

        return this;
    }

    /**
     * Enables the use of a cached StringBuilder from an object pool to improve performance.
     * When enabled, the internal buffer will be obtained from and returned to an object pool.
     *
     * <p><b>Important:</b> When using cached buffer, you must call one of the terminal operations
     * ({@link #toString()}, {@link #appendTo(Appendable)}, {@link #map(Function)}, {@link #mapIfNotEmpty(Function)})
     * or {@link #close()} to properly recycle the buffer.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner joiner = Joiner.with(", ").reuseBuffer();
     * try {
     *     String result = joiner.appendAll(new String[]{"a", "b", "c"}).toString();
     * } finally {
     *     joiner.close();   // Optional if toString() was called
     * }
     * }</pre>
     *
     * @return this Joiner instance for method chaining.
     * @throws IllegalStateException if this Joiner has been closed, or if the buffer has already been created.
     */
    @Beta
    public Joiner reuseBuffer() throws IllegalStateException {
        // A closed Joiner can never acquire another builder, so accepting the request would hand back a
        // Joiner that reports buffer reuse as enabled and then throws on the very next append.
        assertNotClosed();

        if (buffer != null) {
            throw new IllegalStateException("Can't enable buffer reuse because the buffer has already been created");
        }

        reuseBuffer = true;

        return this;
    }

    /**
     * Appends a boolean value to the joiner.
     * The boolean will be converted to "true" or "false" string representation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner.with(", ").append(true).append(false).toString();   // returns: "true, false"
     * }</pre>
     *
     * @param element the boolean value to append
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner append(final boolean element) throws IllegalStateException {
        prepareBuilder().append(element);
        return this;
    }

    /**
     * Appends a char value to the joiner.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner.with(", ").append('a').append('b').toString();   // returns: "a, b"
     * }</pre>
     *
     * @param element the char value to append
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner append(final char element) throws IllegalStateException {
        prepareBuilder().append(element);
        return this;
    }

    /**
     * Appends an int value to the joiner.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner.with(", ").append(1).append(2).append(3).toString();   // returns: "1, 2, 3"
     * }</pre>
     *
     * @param element the int value to append
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner append(final int element) throws IllegalStateException {
        prepareBuilder().append(element);
        return this;
    }

    /**
     * Appends a long value to the joiner.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner.with(", ").append(100L).append(200L).toString();   // returns: "100, 200"
     * }</pre>
     *
     * @param element the long value to append
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner append(final long element) throws IllegalStateException {
        prepareBuilder().append(element);
        return this;
    }

    /**
     * Appends a float value to the joiner.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner.with(", ").append(1.5f).append(2.5f).toString();   // returns: "1.5, 2.5"
     * }</pre>
     *
     * @param element the float value to append
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner append(final float element) throws IllegalStateException {
        prepareBuilder().append(element);
        return this;
    }

    /**
     * Appends a double value to the joiner.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner.with(", ").append(1.5).append(2.5).toString();   // returns: "1.5, 2.5"
     * }</pre>
     *
     * @param element the double value to append
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner append(final double element) throws IllegalStateException {
        prepareBuilder().append(element);
        return this;
    }

    /**
     * Appends a String to the joiner.
     * If the string is {@code null}, it will be handled according to the skipNulls and useForNull settings.
     * If trimBeforeAppend or stripBeforeAppend is enabled, the string will be processed before appending.
     *
     * <p><b>Note:</b> a bare {@code null} literal cannot be passed to {@code append(...)}: neither
     * {@link #append(String)} nor {@link #append(StringBuilder)} is more specific than the other, so the call is
     * ambiguous and does not compile. Pass a typed {@code null} instead &mdash; a {@code String} variable, or
     * {@code (String) null}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String missing = null;
     * Joiner.with(", ").append("hello").append("world").toString();                      // returns: "hello, world"
     * Joiner.with(", ").skipNulls().append("a").append(missing).append("b").toString();  // returns: "a, b"
     * }</pre>
     *
     * @param element the String to append, may be null
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner append(final String element) throws IllegalStateException {
        assertNotClosed();

        if (element != null || !skipNulls) {
            appendString(prepareBuilder(), element);
        }

        return this;
    }

    /**
     * Appends a CharSequence to the joiner.
     * If the CharSequence is {@code null}, it will be handled according to the skipNulls and useForNull settings.
     * The selected {@link #trimBeforeAppend()} or {@link #stripBeforeAppend()} mode applies to
     * the sequence's contents, including when it is a {@link StringBuilder}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharSequence cs = new StringBuilder("test");
     * Joiner.with(", ").append("hello").append(cs).toString();   // returns: "hello, test"
     * }</pre>
     *
     * @param element the CharSequence to append, may be null
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner append(final CharSequence element) throws IllegalStateException {
        if (element instanceof StringBuilder builder) {
            return append(builder);
        } else if (element instanceof String text) {
            return append(text);
        }

        assertNotClosed();

        if (element != null || !skipNulls) {
            // Render before prepareBuilder(): that call commits the element separator, and a foreign
            // CharSequence's toString() may throw, which would leave a dangling separator behind.
            final String rendered = element == null ? null : element.toString();
            appendString(prepareBuilder(), rendered);
        }

        return this;
    }

    /**
     * Appends a subsequence of the specified CharSequence to the joiner.
     * The joiner selects the range from {@code start} (inclusive) to {@code end} (exclusive)
     * before applying {@link #trimBeforeAppend()} or {@link #stripBeforeAppend()}, if enabled.
     * If the CharSequence is {@code null}, it will be handled according to the skipNulls and useForNull settings.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner.with(", ").append("hello", 0, 2).append("world", 1, 4).toString();
     * // Returns: "he, orl"
     * }</pre>
     *
     * <p><b>Deliberate divergence from {@link Appendable#append(CharSequence, int, int)} for a {@code null}
     * element.</b> {@code StringBuilder} substitutes the literal text {@code "null"} and then applies the range to
     * it, so {@code append(null, 0, 2)} yields {@code "nu"} and an out-of-range index throws. This method instead
     * appends the whole configured {@code null} text (see {@link #useForNull(String)}) and ignores {@code start}
     * and {@code end} entirely, so no bounds check happens for a {@code null} element.</p>
     *
     * @param element the CharSequence to append from, may be null
     * @param start the start index (inclusive); ignored when {@code element} is {@code null}
     * @param end the end index (exclusive); ignored when {@code element} is {@code null}
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed. Checked before range validation.
     * @throws IndexOutOfBoundsException if {@code element} is not {@code null} and {@code start < 0},
     *         {@code end < start}, or {@code end > element.length()}
     */
    public Joiner append(final CharSequence element, final int start, final int end) throws IllegalStateException, IndexOutOfBoundsException {
        assertNotClosed();

        if (element != null || !skipNulls) {
            if (element == null) {
                prepareBuilder().append(nullText);
            } else {
                // Validate before prepareBuilder() commits the element separator.
                N.checkFromToIndex(start, end, element.length());

                if (element instanceof String || element instanceof StringBuilder) {
                    appendRange(prepareBuilder(), element, start, end);
                } else {
                    // Materialize first. A foreign subSequence() or toString() can throw.
                    final CharSequence subSequence = element.subSequence(start, end);
                    final String rendered = trimBeforeAppend || stripBeforeAppend ? format(subSequence) : subSequence.toString();

                    prepareBuilder().append(rendered);
                }
            }
        }

        return this;
    }

    /**
     * Appends a StringBuilder to the joiner.
     * If the StringBuilder is {@code null}, it will be handled according to the skipNulls and useForNull settings.
     * If trimBeforeAppend or stripBeforeAppend is enabled, the contents are processed in the same way as
     * any other {@link CharSequence}; overload selection does not change formatting behavior.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * StringBuilder sb = new StringBuilder("world");
     * Joiner.with(", ").append("hello").append(sb).toString();   // returns: "hello, world"
     * }</pre>
     *
     * @param element the StringBuilder to append, may be null
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner append(final StringBuilder element) throws IllegalStateException {
        assertNotClosed();

        if (element != null || !skipNulls) {
            if (element == null) {
                prepareBuilder().append(nullText);
            } else {
                appendRange(prepareBuilder(), element, 0, element.length());
            }
        }

        return this;
    }

    /**
     * Appends an Object to the joiner.
     * The object is rendered with {@link N#toString(Object) N.toString}, which is <i>not</i> the same as calling
     * {@code toString()} on it: arrays are rendered element-wise ({@code new int[] {1, 2}} becomes
     * {@code "[1, 2]"} rather than {@code "[I@1b6d3586"}) and a {@link java.util.Collection} is rendered as
     * {@code "[a, b]"}. Every other type falls back to its own {@code toString()}.
     * If the object is {@code null}, it will be handled according to the skipNulls and useForNull settings.
     * If trimBeforeAppend or stripBeforeAppend is enabled, the string representation will be processed before appending.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner.with(", ").append(123).append("text").append(new Date()).toString();
     * // Returns something like: "123, text, Mon Jan 01 00:00:00 UTC 2024"
     *
     * Joiner.with(", ").append((Object) new int[] { 1, 2 }).toString();   // returns: "[1, 2]"
     * }</pre>
     *
     * @param element the Object to append, may be null
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     * @see N#toString(Object) N.toString(Object)
     */
    public Joiner append(final Object element) throws IllegalStateException { // Note: DO NOT remove/update this method because it also protects append(boolean/char/int/long/float/double) from NullPointerException.
        assertNotClosed();

        if (element != null || !skipNulls) {
            // Render before prepareBuilder(): that call commits the element separator, and the element's own
            // toString() may throw, which would leave a dangling separator behind.
            final String rendered = element == null || element instanceof String ? (String) element : N.toString(element);

            appendString(prepareBuilder(), rendered);
        }

        return this;
    }

    /**
     * Appends an object to the joiner only if it is not {@code null}.
     * This is a convenience method that ignores the skipNulls setting for this specific append operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner.with(", ").appendIfNotNull("a").appendIfNotNull(null).appendIfNotNull("b").toString();
     * // Returns: "a, b"
     * }</pre>
     *
     * @param element the object to append if not null
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendIfNotNull(final Object element) throws IllegalStateException {
        if (element != null) {
            return append(element);
        }

        assertNotClosed();
        return this;
    }

    /**
     * Conditionally appends a value provided by a supplier if the specified condition is {@code true}.
     * The supplier is only invoked if the condition is {@code true}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean includeDetails = true;
     * Joiner.with(", ").append("basic")
     *     .appendIf(includeDetails, () -> "detailed info")
     *     .toString();   // returns: "basic, detailed info"
     * }</pre>
     *
     * @param b the condition to check
     * @param supplier the supplier that provides the value to append when {@code b} is {@code true}. The supplied value is appended via
     *        {@link #append(Object)}, so it is subject to the {@code skipNulls} and {@code useForNull} settings.
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     */
    public Joiner appendIf(final boolean b, final Supplier<?> supplier) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        N.checkArgNotNull(supplier, cs.supplier);

        if (b) {
            //noinspection resource
            append(supplier.get());
        }

        return this;
    }

    /**
     * Appends all elements from a boolean array to the joiner.
     * Each boolean value is separated by the configured separator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean[] arr = {true, false, true};
     * Joiner.with(", ").appendAll(arr).toString();   // returns: "true, false, true"
     * }</pre>
     *
     * @param a the boolean array to append, may be {@code null} or empty
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendAll(final boolean[] a) throws IllegalStateException {
        return appendAll(a, 0, a == null ? 0 : a.length);
    }

    /**
     * Appends a range of elements from a boolean array to the joiner.
     * Elements from index fromIndex (inclusive) to toIndex (exclusive) are appended.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * boolean[] arr = {true, false, true, false};
     * Joiner.with(", ").appendAll(arr, 1, 3).toString();   // returns: "false, true"
     * }</pre>
     *
     * @param a the boolean array to append from
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < fromIndex}, or
     *         {@code toIndex} exceeds the input size (zero for a {@code null} input)
     */
    public Joiner appendAll(final boolean[] a, final int fromIndex, final int toIndex) throws IllegalStateException, IndexOutOfBoundsException {
        assertNotClosed();

        N.checkFromToIndex(fromIndex, toIndex, a == null ? 0 : a.length);

        if (fromIndex == toIndex) {
            return this;
        }

        // 5 is the width of "false", an upper bound: an all-true array reserves one unused char per value.
        final StringBuilder sb = prepareArrayBuilder(toIndex - fromIndex, 5);
        sb.append(a[fromIndex]);

        if (isEmptySeparator) {
            for (int i = fromIndex + 1; i < toIndex; i++) {
                sb.append(a[i]);
            }
        } else {
            for (int i = fromIndex + 1; i < toIndex; i++) {
                sb.append(separator).append(a[i]);
            }
        }

        return this;
    }

    /**
     * Appends all elements from a char array to the joiner.
     * Each char value is separated by the configured separator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] arr = {'a', 'b', 'c'};
     * Joiner.with(", ").appendAll(arr).toString();   // returns: "a, b, c"
     * }</pre>
     *
     * @param a the char array to append, may be {@code null} or empty
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendAll(final char[] a) throws IllegalStateException {
        return appendAll(a, 0, a == null ? 0 : a.length);
    }

    /**
     * Appends a range of elements from a char array to the joiner.
     * Elements from index fromIndex (inclusive) to toIndex (exclusive) are appended.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * char[] arr = {'a', 'b', 'c', 'd'};
     * Joiner.with("-").appendAll(arr, 1, 3).toString();   // returns: "b-c"
     * }</pre>
     *
     * @param a the char array to append from
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < fromIndex}, or
     *         {@code toIndex} exceeds the input size (zero for a {@code null} input)
     */
    public Joiner appendAll(final char[] a, final int fromIndex, final int toIndex) throws IllegalStateException, IndexOutOfBoundsException {
        assertNotClosed();

        N.checkFromToIndex(fromIndex, toIndex, a == null ? 0 : a.length);

        if (fromIndex == toIndex) {
            return this;
        }

        final StringBuilder sb = prepareArrayBuilder(toIndex - fromIndex, 1);

        if (isEmptySeparator) {
            sb.append(a, fromIndex, toIndex - fromIndex);
        } else {
            sb.append(a[fromIndex]);

            for (int i = fromIndex + 1; i < toIndex; i++) {
                sb.append(separator).append(a[i]);
            }
        }

        return this;
    }

    /**
     * Appends all elements from a byte array to the joiner.
     * Each byte value is separated by the configured separator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] arr = {1, 2, 3};
     * Joiner.with(", ").appendAll(arr).toString();   // returns: "1, 2, 3"
     * }</pre>
     *
     * @param a the byte array to append, may be {@code null} or empty
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendAll(final byte[] a) throws IllegalStateException {
        return appendAll(a, 0, a == null ? 0 : a.length);
    }

    /**
     * Appends a range of elements from a byte array to the joiner.
     * Elements from index fromIndex (inclusive) to toIndex (exclusive) are appended.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * byte[] arr = {1, 2, 3, 4};
     * Joiner.with("-").appendAll(arr, 1, 3).toString();   // returns: "2-3"
     * }</pre>
     *
     * @param a the byte array to append from
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < fromIndex}, or
     *         {@code toIndex} exceeds the input size (zero for a {@code null} input)
     */
    public Joiner appendAll(final byte[] a, final int fromIndex, final int toIndex) throws IllegalStateException, IndexOutOfBoundsException {
        assertNotClosed();

        N.checkFromToIndex(fromIndex, toIndex, a == null ? 0 : a.length);

        if (fromIndex == toIndex) {
            return this;
        }

        final StringBuilder sb = prepareArrayBuilder(toIndex - fromIndex, 1);
        sb.append(a[fromIndex]);

        if (isEmptySeparator) {
            for (int i = fromIndex + 1; i < toIndex; i++) {
                sb.append(a[i]);
            }
        } else {
            for (int i = fromIndex + 1; i < toIndex; i++) {
                sb.append(separator).append(a[i]);
            }
        }

        return this;
    }

    /**
     * Appends all elements from a short array to the joiner.
     * Each short value is separated by the configured separator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] arr = {10, 20, 30};
     * Joiner.with(", ").appendAll(arr).toString();   // returns: "10, 20, 30"
     * }</pre>
     *
     * @param a the short array to append, may be {@code null} or empty
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendAll(final short[] a) throws IllegalStateException {
        return appendAll(a, 0, a == null ? 0 : a.length);
    }

    /**
     * Appends a range of elements from a short array to the joiner.
     * Elements from index fromIndex (inclusive) to toIndex (exclusive) are appended.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * short[] arr = {10, 20, 30, 40};
     * Joiner.with(" | ").appendAll(arr, 1, 3).toString();   // returns: "20 | 30"
     * }</pre>
     *
     * @param a the short array to append from
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < fromIndex}, or
     *         {@code toIndex} exceeds the input size (zero for a {@code null} input)
     */
    public Joiner appendAll(final short[] a, final int fromIndex, final int toIndex) throws IllegalStateException, IndexOutOfBoundsException {
        assertNotClosed();

        N.checkFromToIndex(fromIndex, toIndex, a == null ? 0 : a.length);

        if (fromIndex == toIndex) {
            return this;
        }

        final StringBuilder sb = prepareArrayBuilder(toIndex - fromIndex, 1);
        sb.append(a[fromIndex]);

        if (isEmptySeparator) {
            for (int i = fromIndex + 1; i < toIndex; i++) {
                sb.append(a[i]);
            }
        } else {
            for (int i = fromIndex + 1; i < toIndex; i++) {
                sb.append(separator).append(a[i]);
            }
        }

        return this;
    }

    /**
     * Appends all elements from an int array to the joiner.
     * Each int value is separated by the configured separator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] arr = {1, 2, 3};
     * Joiner.with(", ").appendAll(arr).toString();   // returns: "1, 2, 3"
     * }</pre>
     *
     * @param a the int array to append, may be {@code null} or empty
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendAll(final int[] a) throws IllegalStateException {
        return appendAll(a, 0, a == null ? 0 : a.length);
    }

    /**
     * Appends a range of elements from an int array to the joiner.
     * Elements from index fromIndex (inclusive) to toIndex (exclusive) are appended.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int[] arr = {1, 2, 3, 4, 5};
     * Joiner.with("-").appendAll(arr, 1, 4).toString();   // returns: "2-3-4"
     * }</pre>
     *
     * @param a the int array to append from
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < fromIndex}, or
     *         {@code toIndex} exceeds the input size (zero for a {@code null} input)
     */
    public Joiner appendAll(final int[] a, final int fromIndex, final int toIndex) throws IllegalStateException, IndexOutOfBoundsException {
        assertNotClosed();

        N.checkFromToIndex(fromIndex, toIndex, a == null ? 0 : a.length);

        if (fromIndex == toIndex) {
            return this;
        }

        final StringBuilder sb = prepareArrayBuilder(toIndex - fromIndex, 1);
        sb.append(a[fromIndex]);

        if (isEmptySeparator) {
            for (int i = fromIndex + 1; i < toIndex; i++) {
                sb.append(a[i]);
            }
        } else {
            for (int i = fromIndex + 1; i < toIndex; i++) {
                sb.append(separator).append(a[i]);
            }
        }

        return this;
    }

    /**
     * Appends all elements from a long array to the joiner.
     * Each long value is separated by the configured separator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] arr = {100L, 200L, 300L};
     * Joiner.with(", ").appendAll(arr).toString();   // returns: "100, 200, 300"
     * }</pre>
     *
     * @param a the long array to append, may be {@code null} or empty
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendAll(final long[] a) throws IllegalStateException {
        return appendAll(a, 0, a == null ? 0 : a.length);
    }

    /**
     * Appends a range of elements from a long array to the joiner.
     * Elements from index fromIndex (inclusive) to toIndex (exclusive) are appended.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long[] arr = {100L, 200L, 300L, 400L};
     * Joiner.with(" - ").appendAll(arr, 1, 3).toString();   // returns: "200 - 300"
     * }</pre>
     *
     * @param a the long array to append from
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < fromIndex}, or
     *         {@code toIndex} exceeds the input size (zero for a {@code null} input)
     */
    public Joiner appendAll(final long[] a, final int fromIndex, final int toIndex) throws IllegalStateException, IndexOutOfBoundsException {
        assertNotClosed();

        N.checkFromToIndex(fromIndex, toIndex, a == null ? 0 : a.length);

        if (fromIndex == toIndex) {
            return this;
        }

        final StringBuilder sb = prepareArrayBuilder(toIndex - fromIndex, 1);
        sb.append(a[fromIndex]);

        if (isEmptySeparator) {
            for (int i = fromIndex + 1; i < toIndex; i++) {
                sb.append(a[i]);
            }
        } else {
            for (int i = fromIndex + 1; i < toIndex; i++) {
                sb.append(separator).append(a[i]);
            }
        }

        return this;
    }

    /**
     * Appends all elements from a float array to the joiner.
     * Each float value is separated by the configured separator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] arr = {1.5f, 2.5f, 3.5f};
     * Joiner.with(", ").appendAll(arr).toString();   // returns: "1.5, 2.5, 3.5"
     * }</pre>
     *
     * @param a the float array to append, may be {@code null} or empty
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendAll(final float[] a) throws IllegalStateException {
        return appendAll(a, 0, a == null ? 0 : a.length);
    }

    /**
     * Appends a range of elements from a float array to the joiner.
     * Elements from index fromIndex (inclusive) to toIndex (exclusive) are appended.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * float[] arr = {1.1f, 2.2f, 3.3f, 4.4f};
     * Joiner.with("; ").appendAll(arr, 1, 3).toString();   // returns: "2.2; 3.3"
     * }</pre>
     *
     * @param a the float array to append from
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < fromIndex}, or
     *         {@code toIndex} exceeds the input size (zero for a {@code null} input)
     */
    public Joiner appendAll(final float[] a, final int fromIndex, final int toIndex) throws IllegalStateException, IndexOutOfBoundsException {
        assertNotClosed();

        N.checkFromToIndex(fromIndex, toIndex, a == null ? 0 : a.length);

        if (fromIndex == toIndex) {
            return this;
        }

        final StringBuilder sb = prepareArrayBuilder(toIndex - fromIndex, 3);
        sb.append(a[fromIndex]);

        if (isEmptySeparator) {
            for (int i = fromIndex + 1; i < toIndex; i++) {
                sb.append(a[i]);
            }
        } else {
            for (int i = fromIndex + 1; i < toIndex; i++) {
                sb.append(separator).append(a[i]);
            }
        }

        return this;
    }

    /**
     * Appends all elements from a double array to the joiner.
     * Each double value is separated by the configured separator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] arr = {1.5, 2.5, 3.5};
     * Joiner.with(", ").appendAll(arr).toString();   // returns: "1.5, 2.5, 3.5"
     * }</pre>
     *
     * @param a the double array to append, may be {@code null} or empty
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendAll(final double[] a) throws IllegalStateException {
        return appendAll(a, 0, a == null ? 0 : a.length);
    }

    /**
     * Appends a range of elements from a double array to the joiner.
     * Elements from index fromIndex (inclusive) to toIndex (exclusive) are appended.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * double[] arr = {1.1, 2.2, 3.3, 4.4};
     * Joiner.with(" | ").appendAll(arr, 0, 2).toString();   // returns: "1.1 | 2.2"
     * }</pre>
     *
     * @param a the double array to append from
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < fromIndex}, or
     *         {@code toIndex} exceeds the input size (zero for a {@code null} input)
     */
    public Joiner appendAll(final double[] a, final int fromIndex, final int toIndex) throws IllegalStateException, IndexOutOfBoundsException {
        assertNotClosed();

        N.checkFromToIndex(fromIndex, toIndex, a == null ? 0 : a.length);

        if (fromIndex == toIndex) {
            return this;
        }

        final StringBuilder sb = prepareArrayBuilder(toIndex - fromIndex, 3);
        sb.append(a[fromIndex]);

        if (isEmptySeparator) {
            for (int i = fromIndex + 1; i < toIndex; i++) {
                sb.append(a[i]);
            }
        } else {
            for (int i = fromIndex + 1; i < toIndex; i++) {
                sb.append(separator).append(a[i]);
            }
        }

        return this;
    }

    /**
     * Appends all elements from an Object array to the joiner.
     * Each element is converted to string and separated by the configured separator.
     * Null elements are handled according to skipNulls and useForNull settings.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Object[] arr = {"a", 1, null, "b"};
     * Joiner.with(", ").skipNulls().appendAll(arr).toString();   // returns: "a, 1, b"
     * }</pre>
     *
     * @param a the Object array to append, may be {@code null} or empty
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendAll(final Object[] a) throws IllegalStateException {
        return appendAll(a, 0, a == null ? 0 : a.length);
    }

    /**
     * Appends a range of elements from an Object array to the joiner.
     * Elements from index fromIndex (inclusive) to toIndex (exclusive) are appended.
     * Null elements are handled according to skipNulls and useForNull settings.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] arr = {"a", "b", "c", "d"};
     * Joiner.with("-").appendAll(arr, 1, 3).toString();   // returns: "b-c"
     * }</pre>
     *
     * @param a the Object array to append from
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < fromIndex}, or
     *         {@code toIndex} exceeds the input size (zero for a {@code null} input)
     */
    public Joiner appendAll(final Object[] a, final int fromIndex, final int toIndex) throws IllegalStateException, IndexOutOfBoundsException {
        assertNotClosed();

        N.checkFromToIndex(fromIndex, toIndex, a == null ? 0 : a.length);

        if (fromIndex == toIndex) {
            return this;
        }

        StringBuilder sb = null;

        for (int i = fromIndex; i < toIndex; i++) {
            if (a[i] != null || !skipNulls) {
                sb = appendElement(sb, a[i]);
            }
        }

        return this;
    }

    /**
     * Appends all elements from a BooleanList to the joiner.
     * Each boolean value is separated by the configured separator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true);
     * Joiner.with(", ").appendAll(list).toString();   // returns: "true, false, true"
     * }</pre>
     *
     * @param c the BooleanList to append, may be {@code null} or empty
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendAll(final BooleanList c) throws IllegalStateException {
        return appendAll(c, 0, c == null ? 0 : c.size());
    }

    /**
     * Appends a range of elements from a BooleanList to the joiner.
     * Elements from index fromIndex (inclusive) to toIndex (exclusive) are appended.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BooleanList list = BooleanList.of(true, false, true, false);
     * Joiner.with("-").appendAll(list, 1, 3).toString();   // returns: "false-true"
     * }</pre>
     *
     * @param c the BooleanList to append from
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < fromIndex}, or
     *         {@code toIndex} exceeds the input size (zero for a {@code null} input)
     */
    @SuppressWarnings("deprecation")
    public Joiner appendAll(final BooleanList c, final int fromIndex, final int toIndex) throws IllegalStateException, IndexOutOfBoundsException {
        assertNotClosed();

        N.checkFromToIndex(fromIndex, toIndex, c == null ? 0 : c.size());

        return fromIndex == toIndex ? this : appendAll(c.internalArray(), fromIndex, toIndex);
    }

    /**
     * Appends all elements from a CharList to the joiner.
     * Each char value is separated by the configured separator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'c');
     * Joiner.with(", ").appendAll(list).toString();   // returns: "a, b, c"
     * }</pre>
     *
     * @param c the CharList to append, may be {@code null} or empty
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendAll(final CharList c) throws IllegalStateException {
        return appendAll(c, 0, c == null ? 0 : c.size());
    }

    /**
     * Appends a range of elements from a CharList to the joiner.
     * Elements from index fromIndex (inclusive) to toIndex (exclusive) are appended.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharList list = CharList.of('a', 'b', 'c', 'd');
     * Joiner.with("-").appendAll(list, 1, 3).toString();   // returns: "b-c"
     * }</pre>
     *
     * @param c the CharList to append from
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < fromIndex}, or
     *         {@code toIndex} exceeds the input size (zero for a {@code null} input)
     */
    @SuppressWarnings("deprecation")
    public Joiner appendAll(final CharList c, final int fromIndex, final int toIndex) throws IllegalStateException, IndexOutOfBoundsException {
        assertNotClosed();

        N.checkFromToIndex(fromIndex, toIndex, c == null ? 0 : c.size());

        return fromIndex == toIndex ? this : appendAll(c.internalArray(), fromIndex, toIndex);
    }

    /**
     * Appends all elements from a ByteList to the joiner.
     * Each byte value is separated by the configured separator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte)1, (byte)2, (byte)3);
     * Joiner.with(", ").appendAll(list).toString();   // returns: "1, 2, 3"
     * }</pre>
     *
     * @param c the ByteList to append, may be {@code null} or empty
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendAll(final ByteList c) throws IllegalStateException {
        return appendAll(c, 0, c == null ? 0 : c.size());
    }

    /**
     * Appends a range of elements from a ByteList to the joiner.
     * Elements from index fromIndex (inclusive) to toIndex (exclusive) are appended.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ByteList list = ByteList.of((byte)1, (byte)2, (byte)3, (byte)4);
     * Joiner.with("-").appendAll(list, 1, 3).toString();   // returns: "2-3"
     * }</pre>
     *
     * @param c the ByteList to append from
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < fromIndex}, or
     *         {@code toIndex} exceeds the input size (zero for a {@code null} input)
     */
    @SuppressWarnings("deprecation")
    public Joiner appendAll(final ByteList c, final int fromIndex, final int toIndex) throws IllegalStateException, IndexOutOfBoundsException {
        assertNotClosed();

        N.checkFromToIndex(fromIndex, toIndex, c == null ? 0 : c.size());

        return fromIndex == toIndex ? this : appendAll(c.internalArray(), fromIndex, toIndex);
    }

    /**
     * Appends all elements from a ShortList to the joiner.
     * Each short value is separated by the configured separator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short)10, (short)20, (short)30);
     * Joiner.with(", ").appendAll(list).toString();   // returns: "10, 20, 30"
     * }</pre>
     *
     * @param c the ShortList to append, may be {@code null} or empty
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendAll(final ShortList c) throws IllegalStateException {
        return appendAll(c, 0, c == null ? 0 : c.size());
    }

    /**
     * Appends a range of elements from a ShortList to the joiner.
     * Elements from index fromIndex (inclusive) to toIndex (exclusive) are appended.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ShortList list = ShortList.of((short)10, (short)20, (short)30, (short)40);
     * Joiner.with("-").appendAll(list, 1, 3).toString();   // returns: "20-30"
     * }</pre>
     *
     * @param c the ShortList to append from
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < fromIndex}, or
     *         {@code toIndex} exceeds the input size (zero for a {@code null} input)
     */
    @SuppressWarnings("deprecation")
    public Joiner appendAll(final ShortList c, final int fromIndex, final int toIndex) throws IllegalStateException, IndexOutOfBoundsException {
        assertNotClosed();

        N.checkFromToIndex(fromIndex, toIndex, c == null ? 0 : c.size());

        return fromIndex == toIndex ? this : appendAll(c.internalArray(), fromIndex, toIndex);
    }

    /**
     * Appends all elements from an IntList to the joiner.
     * Each int value is separated by the configured separator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 3);
     * Joiner.with(", ").appendAll(list).toString();   // returns: "1, 2, 3"
     * }</pre>
     *
     * @param c the IntList to append, may be {@code null} or empty
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendAll(final IntList c) throws IllegalStateException {
        return appendAll(c, 0, c == null ? 0 : c.size());
    }

    /**
     * Appends a range of elements from an IntList to the joiner.
     * Elements from index fromIndex (inclusive) to toIndex (exclusive) are appended.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * IntList list = IntList.of(1, 2, 3, 4);
     * Joiner.with("-").appendAll(list, 1, 3).toString();   // returns: "2-3"
     * }</pre>
     *
     * @param c the IntList to append from
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < fromIndex}, or
     *         {@code toIndex} exceeds the input size (zero for a {@code null} input)
     */
    @SuppressWarnings("deprecation")
    public Joiner appendAll(final IntList c, final int fromIndex, final int toIndex) throws IllegalStateException, IndexOutOfBoundsException {
        assertNotClosed();

        N.checkFromToIndex(fromIndex, toIndex, c == null ? 0 : c.size());

        return fromIndex == toIndex ? this : appendAll(c.internalArray(), fromIndex, toIndex);
    }

    /**
     * Appends all elements from a LongList to the joiner.
     * Each long value is separated by the configured separator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(100L, 200L, 300L);
     * Joiner.with(", ").appendAll(list).toString();   // returns: "100, 200, 300"
     * }</pre>
     *
     * @param c the LongList to append, may be {@code null} or empty
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendAll(final LongList c) throws IllegalStateException {
        return appendAll(c, 0, c == null ? 0 : c.size());
    }

    /**
     * Appends a range of elements from a LongList to the joiner.
     * Elements from index fromIndex (inclusive) to toIndex (exclusive) are appended.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LongList list = LongList.of(100L, 200L, 300L, 400L);
     * Joiner.with("-").appendAll(list, 1, 3).toString();   // returns: "200-300"
     * }</pre>
     *
     * @param c the LongList to append from
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < fromIndex}, or
     *         {@code toIndex} exceeds the input size (zero for a {@code null} input)
     */
    @SuppressWarnings("deprecation")
    public Joiner appendAll(final LongList c, final int fromIndex, final int toIndex) throws IllegalStateException, IndexOutOfBoundsException {
        assertNotClosed();

        N.checkFromToIndex(fromIndex, toIndex, c == null ? 0 : c.size());

        return fromIndex == toIndex ? this : appendAll(c.internalArray(), fromIndex, toIndex);
    }

    /**
     * Appends all elements from a FloatList to the joiner.
     * Each element is appended in sequence, separated by the configured separator.
     * Empty lists are ignored and the joiner remains unchanged.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1.5f, 2.5f, 3.5f);
     * Joiner.with(", ").appendAll(list).toString();   // returns: "1.5, 2.5, 3.5"
     * }</pre>
     *
     * @param c the FloatList to append; may be {@code null} or empty
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendAll(final FloatList c) throws IllegalStateException {
        return appendAll(c, 0, c == null ? 0 : c.size());
    }

    /**
     * Appends a range of elements from a FloatList to the joiner.
     * Elements from index fromIndex (inclusive) to toIndex (exclusive) are appended.
     * Each element is separated by the configured separator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * FloatList list = FloatList.of(1.5f, 2.5f, 3.5f, 4.5f);
     * Joiner.with(", ").appendAll(list, 1, 3).toString();   // returns: "2.5, 3.5"
     * }</pre>
     *
     * @param c the FloatList to append from
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < fromIndex}, or
     *         {@code toIndex} exceeds the input size (zero for a {@code null} input)
     */
    @SuppressWarnings("deprecation")
    public Joiner appendAll(final FloatList c, final int fromIndex, final int toIndex) throws IllegalStateException, IndexOutOfBoundsException {
        assertNotClosed();

        N.checkFromToIndex(fromIndex, toIndex, c == null ? 0 : c.size());

        return fromIndex == toIndex ? this : appendAll(c.internalArray(), fromIndex, toIndex);
    }

    /**
     * Appends all elements from a DoubleList to the joiner.
     * Each element is appended in sequence, separated by the configured separator.
     * Empty lists are ignored and the joiner remains unchanged.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.5, 2.5, 3.5);
     * Joiner.with(", ").appendAll(list).toString();   // returns: "1.5, 2.5, 3.5"
     * }</pre>
     *
     * @param c the DoubleList to append; may be {@code null} or empty
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendAll(final DoubleList c) throws IllegalStateException {
        return appendAll(c, 0, c == null ? 0 : c.size());
    }

    /**
     * Appends a range of elements from a DoubleList to the joiner.
     * Elements from index fromIndex (inclusive) to toIndex (exclusive) are appended.
     * Each element is separated by the configured separator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * DoubleList list = DoubleList.of(1.5, 2.5, 3.5, 4.5);
     * Joiner.with(", ").appendAll(list, 1, 3).toString();   // returns: "2.5, 3.5"
     * }</pre>
     *
     * @param c the DoubleList to append from
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < fromIndex}, or
     *         {@code toIndex} exceeds the input size (zero for a {@code null} input)
     */
    @SuppressWarnings("deprecation")
    public Joiner appendAll(final DoubleList c, final int fromIndex, final int toIndex) throws IllegalStateException, IndexOutOfBoundsException {
        assertNotClosed();

        N.checkFromToIndex(fromIndex, toIndex, c == null ? 0 : c.size());

        return fromIndex == toIndex ? this : appendAll(c.internalArray(), fromIndex, toIndex);
    }

    /**
     * Appends all elements from a Collection to the joiner.
     * Each element is appended in sequence, separated by the configured separator.
     * Null elements are handled according to skipNulls and useForNull settings.
     * Repeated strings, boxed primitives and nulls in a {@link Multiset} or a
     * {@link java.util.Collections#nCopies(int, Object)} list may be rendered in batches.
     * A custom {@code toString()} is called once per occurrence.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("apple", "banana", "cherry");
     * Joiner.with(", ").appendAll(list).toString();   // returns: "apple, banana, cherry"
     * }</pre>
     *
     * <p><b>Note:</b> a bare {@code null} literal cannot be passed to {@code appendAll(...)}, because several
     * unrelated overloads match it. Pass a typed {@code null} instead &mdash; for example
     * {@code (Collection<?>) null}.</p>
     *
     * @param c the Collection to append; may be {@code null} or empty
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendAll(final Collection<?> c) throws IllegalStateException {
        assertNotClosed();

        if (N.notEmpty(c)) {
            return appendAll((Iterable<?>) c);
        }

        return this;
    }

    /**
     * Appends a range of elements from a Collection to the joiner.
     * Elements from index fromIndex (inclusive) to toIndex (exclusive) are appended.
     * Null elements are handled according to skipNulls and useForNull settings.
     *
     * <p>The range is positional in the collection's <i>iteration order</i>, so for an unordered collection
     * such as a {@link java.util.HashSet} it selects whichever elements that instance happens to iterate
     * over in that window.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> list = Arrays.asList("a", "b", "c", "d");
     * Joiner.with("-").appendAll(list, 1, 3).toString();   // returns: "b-c"
     * }</pre>
     *
     * @param c the Collection to append from
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < fromIndex}, or
     *         {@code toIndex} exceeds the input size (zero for a {@code null} input)
     */
    public Joiner appendAll(final Collection<?> c, final int fromIndex, final int toIndex) throws IllegalStateException, IndexOutOfBoundsException {
        assertNotClosed();

        N.checkFromToIndex(fromIndex, toIndex, c == null ? 0 : c.size());

        if (fromIndex == toIndex) {
            return this;
        }

        final Collection<?> source = N.occurrenceSource(c);
        if (N.hasCompactOccurrences(source)) {
            return appendCompact(source, fromIndex, toIndex - fromIndex);
        }

        StringBuilder sb = null;

        if (c instanceof List<?> list && InternalUtil.isIndexReadable(c)) {
            for (int i = fromIndex; i < toIndex; i++) {
                final Object e = list.get(i);

                if (e != null || !skipNulls) {
                    sb = appendElement(sb, e);
                }
            }

            return this;
        }

        final Iterator<?> iter;

        if (c instanceof List<?> list) {
            // LinkedList walks from the nearer end.
            iter = list.listIterator(fromIndex);
        } else {
            // Skip whole runs when the iterator supports batch traversal.
            iter = c.iterator();
            if (Iterators.advance(iter, fromIndex) < fromIndex) {
                return this;
            }
        }

        // hasNext() is checked as well as the index: a weakly consistent iterator may yield fewer elements than
        // size() reported, and that must end the loop rather than throw, as the previous for-each shape did.
        for (int i = fromIndex; i < toIndex && iter.hasNext(); i++) {
            final Object e = iter.next();

            if (e != null || !skipNulls) {
                sb = appendElement(sb, e);
            }
        }

        return this;
    }

    /**
     * Appends all elements from an Iterable to the joiner.
     * Each element is appended in sequence, separated by the configured separator.
     * Null elements are handled according to skipNulls and useForNull settings.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterable<String> iterable = Arrays.asList("one", "two", "three");
     * Joiner.with(" | ").appendAll(iterable).toString();   // returns: "one | two | three"
     * }</pre>
     *
     * @param c the Iterable to append; may be {@code null}
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendAll(final Iterable<?> c) throws IllegalStateException {
        assertNotClosed();

        if (N.occurrenceSource(c) instanceof Collection<?> values && N.hasCompactOccurrences(values)) {
            // A multiset's size() saturates even when more occurrences follow.
            return appendCompact(values, 0, Long.MAX_VALUE);
        }

        // Index fast path only for the list classes InternalUtil.isIndexReadable allows (no iterator allocation);
        // every other Iterable, including other RandomAccess lists and ArrayList subclasses, is iterated without
        // calling size().
        if (c instanceof List<?> list && InternalUtil.isIndexReadable(c)) {
            StringBuilder sb = null;

            for (int i = 0, len = list.size(); i < len; i++) {
                final Object e = list.get(i);

                if (e != null || !skipNulls) {
                    sb = appendElement(sb, e);
                }
            }
        } else if (c != null) {
            StringBuilder sb = null;

            for (final Object e : c) {
                if (e != null || !skipNulls) {
                    sb = appendElement(sb, e);
                }
            }
        }

        return this;
    }

    private Joiner appendCompact(final Collection<?> source, final int fromIndex, long remaining) {
        final ObjIterator<?> iter = ObjIterator.of(source);
        if (fromIndex > 0) {
            Iterators.advance(iter, fromIndex);
        }

        while (remaining > 0 && iter.hasNext()) {
            // Read the count captured for this entry before next() advances the cursor.
            final long run = Math.min(remaining, iter.repeatedPrefixSize());
            final Object element = iter.next();
            if (run > 1 && (element == null || N.isStringOrBoxedPrimitive(element))) {
                iter.advanceBatch(run - 1);
                if (element != null || !skipNulls) {
                    // A single multiset entry or copies list has an int-sized count.
                    appendRepeated(toString(element), (int) run);
                }
                remaining -= run;
            } else {
                // A user-defined renderer can change the joiner or produce different text on each call.
                append(element);
                remaining--;
            }
        }

        return this;
    }

    /**
     * Appends elements from an Iterable that satisfy the given filter predicate.
     * Only elements that pass the filter test are appended to the joiner.
     * The skipNulls setting is ignored; only the filter determines inclusion.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> numbers = Arrays.asList(1, 2, 3, 4, 5);
     * Joiner.with(", ").appendAll(numbers, n -> n % 2 == 0).toString();   // returns: "2, 4"
     * }</pre>
     *
     * @param <T> the type of elements in the Iterable
     * @param c the Iterable to append from
     * @param filter the predicate to test elements; only elements that pass are appended
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed. Checked before argument validation.
     * @throws IllegalArgumentException if {@code filter} is {@code null}.
     */
    public <T> Joiner appendAll(final Iterable<? extends T> c, final Predicate<? super T> filter) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        N.checkArgNotNull(filter, cs.filter);

        if (c instanceof List<? extends T> list && InternalUtil.isIndexReadable(c)) {
            StringBuilder sb = null;

            for (int i = 0, len = list.size(); i < len; i++) {
                final T e = list.get(i);

                if (filter.test(e)) {
                    sb = appendElement(sb, e);
                }
            }
        } else if (c != null) {
            StringBuilder sb = null;

            for (final T e : c) {
                if (!filter.test(e)) {
                    continue;
                }

                sb = appendElement(sb, e);
            }
        }

        return this;
    }

    /**
     * Appends all elements from an Iterator to the joiner.
     * Each element is appended in sequence, separated by the configured separator.
     * Null elements are handled according to skipNulls and useForNull settings.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("x", "y", "z").iterator();
     * Joiner.with("->").appendAll(iter).toString();   // returns: "x->y->z"
     * }</pre>
     *
     * @param iterator the Iterator to append from; may be {@code null}
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendAll(final Iterator<?> iterator) throws IllegalStateException {
        assertNotClosed();

        if (iterator != null) {
            StringBuilder sb = null;
            while (iterator.hasNext()) {
                final Object e = iterator.next();

                if (e != null || !skipNulls) {
                    sb = appendElement(sb, e);
                }
            }
        }

        return this;
    }

    /**
     * Appends elements from an Iterator that satisfy the given filter predicate.
     * Only elements that pass the filter test are appended to the joiner.
     * The skipNulls setting is ignored; only the filter determines inclusion.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Iterator<String> iter = Arrays.asList("cat", "dog", "bird", "fish").iterator();
     * Joiner.with(", ").appendAll(iter, s -> s.length() > 3).toString();   // returns: "bird, fish"
     * }</pre>
     *
     * @param <T> the type of elements from the Iterator
     * @param iterator the Iterator to append from
     * @param filter the predicate to test elements; only elements that pass are appended
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed. Checked before argument validation.
     * @throws IllegalArgumentException if {@code filter} is {@code null}.
     */
    public <T> Joiner appendAll(final Iterator<? extends T> iterator, final Predicate<? super T> filter)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        N.checkArgNotNull(filter, cs.filter);

        if (iterator != null) {
            StringBuilder sb = null;
            while (iterator.hasNext()) {
                final T e = iterator.next();

                if (!filter.test(e)) {
                    continue;
                }

                sb = appendElement(sb, e);
            }
        }

        return this;
    }

    /**
     * Appends a key-value pair with a boolean value to the joiner.
     * The key and value are separated by the configured keyValueDelimiter.
     * The key is formatted according to the trimBeforeAppend and stripBeforeAppend settings. A {@code null} key is
     * rendered using the configured {@code null} text, never skipped.
     * If multiple entries are appended, they are separated by the configured separator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner.with(", ").appendEntry("enabled", true).toString();   // returns: "enabled=true"
     * }</pre>
     *
     * @param key the key to append
     * @param value the boolean value to append
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendEntry(final String key, final boolean value) throws IllegalStateException {
        appendStringKey(key).append(value);

        return this;
    }

    /**
     * Appends a key-value pair with a char value to the joiner.
     * The key and value are separated by the configured keyValueDelimiter.
     * The key is formatted according to the trimBeforeAppend and stripBeforeAppend settings. A {@code null} key is
     * rendered using the configured {@code null} text, never skipped.
     * If multiple entries are appended, they are separated by the configured separator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner.with(", ").appendEntry("grade", 'A').toString();   // returns: "grade=A"
     * }</pre>
     *
     * @param key the key to append
     * @param value the char value to append
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendEntry(final String key, final char value) throws IllegalStateException {
        appendStringKey(key).append(value);

        return this;
    }

    /**
     * Appends a key-value pair with an int value to the joiner.
     * The key and value are separated by the configured keyValueDelimiter.
     * The key is formatted according to the trimBeforeAppend and stripBeforeAppend settings. A {@code null} key is
     * rendered using the configured {@code null} text, never skipped.
     * If multiple entries are appended, they are separated by the configured separator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner.with(", ").appendEntry("count", 42).toString();   // returns: "count=42"
     * }</pre>
     *
     * @param key the key to append
     * @param value the int value to append
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendEntry(final String key, final int value) throws IllegalStateException {
        appendStringKey(key).append(value);

        return this;
    }

    /**
     * Appends a key-value pair with a long value to the joiner.
     * The key and value are separated by the configured keyValueDelimiter.
     * The key is formatted according to the trimBeforeAppend and stripBeforeAppend settings. A {@code null} key is
     * rendered using the configured {@code null} text, never skipped.
     * If multiple entries are appended, they are separated by the configured separator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner.with(", ").appendEntry("timestamp", 1234567890L).toString();   // returns: "timestamp=1234567890"
     * }</pre>
     *
     * @param key the key to append
     * @param value the long value to append
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendEntry(final String key, final long value) throws IllegalStateException {
        appendStringKey(key).append(value);

        return this;
    }

    /**
     * Appends a key-value pair with a float value to the joiner.
     * The key and value are separated by the configured keyValueDelimiter.
     * The key is formatted according to the trimBeforeAppend and stripBeforeAppend settings. A {@code null} key is
     * rendered using the configured {@code null} text, never skipped.
     * If multiple entries are appended, they are separated by the configured separator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner.with(", ").appendEntry("price", 19.99f).toString();   // returns: "price=19.99"
     * }</pre>
     *
     * @param key the key to append
     * @param value the float value to append
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendEntry(final String key, final float value) throws IllegalStateException {
        appendStringKey(key).append(value);

        return this;
    }

    /**
     * Appends a key-value pair with a double value to the joiner.
     * The key and value are separated by the configured keyValueDelimiter.
     * The key is formatted according to the trimBeforeAppend and stripBeforeAppend settings. A {@code null} key is
     * rendered using the configured {@code null} text, never skipped.
     * If multiple entries are appended, they are separated by the configured separator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner.with(", ").appendEntry("temperature", 98.6).toString();   // returns: "temperature=98.6"
     * }</pre>
     *
     * @param key the key to append
     * @param value the double value to append
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendEntry(final String key, final double value) throws IllegalStateException {
        appendStringKey(key).append(value);

        return this;
    }

    /**
     * Appends a key-value pair with a String value to the joiner.
     * The key and value are separated by the configured keyValueDelimiter.
     * Both key and value are formatted according to the trimBeforeAppend, stripBeforeAppend, and {@link #useForNull(String)} settings (never skipped).
     * If multiple entries are appended, they are separated by the configured separator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner.with(", ").appendEntry("name", "John").toString();   // returns: "name=John"
     * }</pre>
     *
     * <p><b>Note:</b> a bare {@code null} literal cannot be passed as the value: neither this overload nor
     * {@link #appendEntry(String, StringBuilder)} is more specific than the other, so the call is ambiguous
     * and does not compile. Pass a typed {@code null} instead &mdash; a {@code String} variable, or
     * {@code (String) null}.</p>
     *
     * @param key the key to append
     * @param value the String value to append
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendEntry(final String key, final String value) throws IllegalStateException {
        appendString(appendStringKey(key), value);

        return this;
    }

    /**
     * Appends a key-value pair with a CharSequence value to the joiner.
     * The key and value are separated by the configured keyValueDelimiter.
     * Both key and value are formatted according to the trimBeforeAppend, stripBeforeAppend, and {@link #useForNull(String)} settings (never skipped).
     * If multiple entries are appended, they are separated by the configured separator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CharSequence cs = "value";
     * Joiner.with(", ").appendEntry("key", cs).toString();   // returns: "key=value"
     * }</pre>
     *
     * @param key the key to append
     * @param value the CharSequence value to append
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendEntry(final String key, final CharSequence value) throws IllegalStateException {
        if (value instanceof StringBuilder builder) {
            return appendEntry(key, builder);
        } else if (value == null || value instanceof String) {
            return appendEntry(key, (String) value);
        }

        // Render both halves before prepareBuilder(): that call commits the element separator, and a foreign
        // CharSequence's toString() may throw, which would leave "<separator><key><keyValueDelimiter>" behind.
        assertNotClosed();
        final String renderedKey = format(key);
        final String renderedValue = value.toString();

        appendString(appendEntryPrefix(renderedKey), renderedValue);

        return this;
    }

    /**
     * Appends a key-value pair with a StringBuilder value to the joiner.
     * The key and value are separated by the configured keyValueDelimiter.
     * Both key and value are formatted according to the trimBeforeAppend, stripBeforeAppend, and {@link #useForNull(String)} settings (never skipped).
     * If multiple entries are appended, they are separated by the configured separator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * StringBuilder sb = new StringBuilder("dynamic content");
     * Joiner.with(", ").appendEntry("data", sb).toString();   // returns: "data=dynamic content"
     * }</pre>
     *
     * @param key the key to append
     * @param value the StringBuilder value to append (can be null)
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendEntry(final String key, final StringBuilder value) throws IllegalStateException {
        final StringBuilder target = appendStringKey(key);
        if (value == null) {
            target.append(nullText);
        } else {
            appendRange(target, value, 0, value.length());
        }

        return this;
    }

    /**
     * Appends a key-value pair with an Object value to the joiner.
     * The key and value are separated by the configured keyValueDelimiter.
     * The value is rendered with {@link N#toString(Object) N.toString} (arrays and collections are rendered element-wise,
     * not with {@code Object.toString()}); like the key, that rendering is then formatted according to the
     * trimBeforeAppend and stripBeforeAppend settings. A {@code null} key or value is rendered using the configured
     * {@code null} text, never skipped.
     * If multiple entries are appended, they are separated by the configured separator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Date date = new Date();
     * Joiner.with(", ").appendEntry("created", date).toString();   // returns: "created=<date string>"
     * }</pre>
     *
     * @param key the key to append
     * @param value the Object value to append; {@code null} is rendered using the configured {@code null} text
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendEntry(final String key, final Object value) throws IllegalStateException {
        if (value == null || value instanceof String) {
            return appendEntry(key, (String) value);
        }

        assertNotClosed();
        // A user renderer can change the formatting flags or throw. Format the key first
        // and obtain the value text before committing the separator.
        final String renderedKey = format(key);
        final String renderedValue = N.toString(value);

        appendString(appendEntryPrefix(renderedKey), renderedValue);

        return this;
    }

    /**
     * Appends a {@code Map.Entry} to the joiner.
     * The entry's key and value are separated by the configured key-value separator.
     * A {@code null} entry is appended as the configured {@code null} text (see {@link #useForNull(String)}), never skipped.
     * A {@code null} key or value is likewise rendered using the configured {@code null} text, never skipped.
     * If multiple entries are appended, they are separated by the configured separator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map.Entry<String, Integer> entry = new AbstractMap.SimpleEntry<>("score", 100);
     * Joiner.with(", ").appendEntry(entry).toString();   // returns: "score=100"
     * }</pre>
     *
     * @param entry the {@code Map.Entry} to append; may be {@code null}
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendEntry(final Map.Entry<?, ?> entry) throws IllegalStateException {
        assertNotClosed();

        if (entry == null) {
            prepareBuilder().append(nullText);
        } else {
            // Render both halves before prepareBuilder() - see appendEntry(String, CharSequence).
            final String renderedKey = toString(entry.getKey());
            final String renderedValue = toString(entry.getValue());

            appendEntryPrefix(renderedKey).append(renderedValue);
        }

        return this;
    }

    /**
     * Appends all entries from a given map to the Joiner.
     * Each entry is appended as a key-value pair.
     * Entries are separated by the configured separator.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new LinkedHashMap<>();
     * map.put("a", 1);
     * map.put("b", 2);
     * Joiner.with(", ").appendEntries(map).toString();   // returns: "a=1, b=2"
     * }</pre>
     *
     * @param m the map containing the entries to be appended; may be {@code null} or empty
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     */
    public Joiner appendEntries(final Map<?, ?> m) throws IllegalStateException {
        assertNotClosed();

        if (N.notEmpty(m)) {
            StringBuilder sb = null;

            for (final Map.Entry<?, ?> entry : m.entrySet()) {
                sb = appendRenderedEntry(sb, toString(entry.getKey()), toString(entry.getValue()));
            }
        }

        return this;
    }

    /**
     * Appends a range of entries from a Map to the joiner.
     * Entries from index fromIndex (inclusive) to toIndex (exclusive) are appended.
     * The iteration order depends on the Map implementation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new LinkedHashMap<>();
     * map.put("a", 1); map.put("b", 2); map.put("c", 3);
     * Joiner.with(", ").appendEntries(map, 1, 3).toString();   // returns: "b=2, c=3"
     * }</pre>
     *
     * @param m the Map to append entries from
     * @param fromIndex the starting index (inclusive)
     * @param toIndex the ending index (exclusive)
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed
     * @throws IndexOutOfBoundsException if {@code fromIndex < 0}, {@code toIndex < fromIndex}, or
     *         {@code toIndex} exceeds the input size (zero for a {@code null} input)
     */
    public Joiner appendEntries(final Map<?, ?> m, final int fromIndex, final int toIndex) throws IllegalStateException, IndexOutOfBoundsException {
        assertNotClosed();

        N.checkFromToIndex(fromIndex, toIndex, m == null ? 0 : m.size());

        if (fromIndex == toIndex) {
            return this;
        }

        StringBuilder sb = null;

        int i = 0;
        for (final Map.Entry<?, ?> entry : m.entrySet()) {
            if (i++ < fromIndex) {
                continue;
            }

            sb = appendRenderedEntry(sb, toString(entry.getKey()), toString(entry.getValue()));

            if (i >= toIndex) {
                break;
            }
        }

        return this;
    }

    /**
     * Appends entries from a Map that satisfy the given filter predicate.
     * Only entries that pass the filter test are appended to the joiner.
     * Each entry is formatted as key-value pair using the configured separators.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new LinkedHashMap<>();
     * map.put("a", 1); map.put("b", 2); map.put("c", 3);
     * Joiner.with(", ").appendEntries(map, e -> e.getValue() > 1).toString();   // returns: "b=2, c=3"
     * }</pre>
     *
     * @param <K> the type of keys in the map
     * @param <V> the type of values in the map
     * @param m the Map to append entries from
     * @param filter the predicate to test entries; only entries that pass are appended
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed. Checked before argument validation.
     * @throws IllegalArgumentException if {@code filter} is {@code null}.
     */
    public <K, V> Joiner appendEntries(final Map<K, V> m, final Predicate<? super Map.Entry<K, V>> filter)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        N.checkArgNotNull(filter, cs.filter);

        if (N.isEmpty(m)) {
            return this;
        }

        StringBuilder sb = null;

        for (final Map.Entry<K, V> entry : m.entrySet()) {
            if (!filter.test(entry)) {
                continue;
            }

            sb = appendRenderedEntry(sb, toString(entry.getKey()), toString(entry.getValue()));
        }

        return this;
    }

    /**
     * Appends entries from a Map that satisfy the given key-value filter predicate.
     * Only entries whose key and value pass the filter test are appended.
     * The joiner renders the same key and value passed to the predicate. Replacing a map value
     * in the predicate does not change which value is appended for that entry.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new LinkedHashMap<>();
     * map.put("apple", 5); map.put("banana", 3); map.put("cherry", 8);
     * Joiner.with(", ").appendEntries(map, (k, v) -> k.length() > 5 && v > 4).toString();   // returns: "cherry=8"
     * }</pre>
     *
     * @param <K> the type of keys in the map
     * @param <V> the type of values in the map
     * @param m the Map to append entries from
     * @param filter the bi-predicate to test keys and values; only entries that pass are appended
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed. Checked before argument validation.
     * @throws IllegalArgumentException if {@code filter} is {@code null}.
     */
    public <K, V> Joiner appendEntries(final Map<K, V> m, final BiPredicate<? super K, ? super V> filter)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        N.checkArgNotNull(filter, cs.filter);

        if (N.isEmpty(m)) {
            return this;
        }

        StringBuilder sb = null;

        for (final Map.Entry<K, V> entry : m.entrySet()) {
            final K key = entry.getKey();
            final V value = entry.getValue();

            if (filter.test(key, value)) {
                sb = appendRenderedEntry(sb, toString(key), toString(value));
            }
        }

        return this;
    }

    /**
     * Appends entries from a Map with transformed keys and values.
     * Each key and value is transformed using the provided extractors before appending.
     * Entries are formatted using the configured separators.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Integer> map = new LinkedHashMap<>();
     * map.put("item1", 100); map.put("item2", 200);
     * Joiner.with(", ").appendEntries(map,
     *     k -> k.toUpperCase(),
     *     v -> "$" + v).toString();   // returns: "ITEM1=$100, ITEM2=$200"
     * }</pre>
     *
     * @param <K> the type of keys in the map
     * @param <V> the type of values in the map
     * @param m the Map to append entries from
     * @param keyExtractor the function to transform keys before appending
     * @param valueExtractor the function to transform values before appending
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed. Checked before argument validation.
     * @throws IllegalArgumentException if any of {@code keyExtractor}, {@code valueExtractor} is {@code null}.
     */
    public <K, V> Joiner appendEntries(final Map<K, V> m, final Function<? super K, ?> keyExtractor, final Function<? super V, ?> valueExtractor)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        N.checkArgNotNull(keyExtractor, cs.keyExtractor);
        N.checkArgNotNull(valueExtractor, cs.valueExtractor);

        if (N.isEmpty(m)) {
            return this;
        }

        StringBuilder sb = null;

        for (final Map.Entry<K, V> entry : m.entrySet()) {
            // Both extractors run before appendRenderedEntry() commits the separator, so an extractor that
            // throws cannot leave a dangling separator (or a key without its value) in the buffer.
            final String renderedKey = toString(keyExtractor.apply(entry.getKey()));
            final String renderedValue = toString(valueExtractor.apply(entry.getValue()));

            sb = appendRenderedEntry(sb, renderedKey, renderedValue);
        }

        return this;
    }

    /**
     * Appends all properties of a bean object to the joiner.
     * Each property is appended as a key-value pair using the property name as the key
     * and the property value as the value, separated by the configured key-value separator.
     * Properties with {@code null} values are skipped.
     * If {@code bean} is {@code null}, this Joiner is returned unchanged.
     * The bean's class must be a valid bean class recognized by {@link Beans#isBeanClass(Class)}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class Person {
     *     String name = "John";
     *     int age = 30;
     *     public String getName() { return name; }
     *     public void setName(String name) { this.name = name; }
     *     public int getAge() { return age; }
     *     public void setAge(int age) { this.age = age; }
     * }
     * Person p = new Person();
     * Joiner.with(", ").appendBean(p).toString();   // returns: "name=John, age=30"
     * }</pre>
     *
     * @param bean the bean object whose properties to append; may be {@code null}
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed. Checked before argument validation.
     * @throws IllegalArgumentException if {@code bean} is not {@code null} and its class is not a valid bean class
     *         recognized by {@link Beans#isBeanClass(Class)}.
     * @see #appendBean(Object, Collection)
     * @see #appendBean(Object, boolean, Set)
     */
    public Joiner appendBean(final Object bean) throws IllegalStateException, IllegalArgumentException {
        return appendBean(bean, true, null);
    }

    /**
     * Appends selected properties of a bean object to the joiner.
     * <p>
     * This method extracts and appends only the properties whose names are included in the
     * {@code selectPropNames} collection. Each property is formatted as a key-value pair
     * using the configured separators. The bean's class must be a valid bean class recognized by
     * {@link Beans#isBeanClass(Class)}.
     * If {@code selectPropNames} is {@code null} or empty, no properties are appended.
     * </p>
     *
     * <p><b>Note:</b> this is an intentional exception to the library's general null/empty selection
     * convention (where a {@code null} selection means "all"). Here {@code null} and empty both mean
     * "nothing" (append no properties); to append every property, use {@link #appendBean(Object)} instead.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class Person {
     *     private String name = "John";
     *     private int age = 30;
     *     private String city = "NYC";
     *     public String getName() { return name; }
     *     public void setName(String name) { this.name = name; }
     *     public int getAge() { return age; }
     *     public void setAge(int age) { this.age = age; }
     *     public String getCity() { return city; }
     *     public void setCity(String city) { this.city = city; }
     * }
     *
     * Person person = new Person();
     * String result = Joiner.with(", ")
     *     .appendBean(person, Arrays.asList("name", "city"))
     *     .toString();   // returns: "name=John, city=NYC"
     *
     * // With custom separators
     * String result2 = Joiner.with(" | ", ":")
     *     .appendBean(person, Arrays.asList("name", "age"))
     *     .toString();   // returns: "name:John | age:30"
     * }</pre>
     *
     * <p><b>{@code null} property values are rendered, not skipped.</b> Unlike {@link #appendBean(Object)}, which
     * omits properties whose value is {@code null}, an explicitly selected property is always appended &mdash; a
     * {@code null} value becomes the configured {@code null} text (see {@link #useForNull(String)}). Selecting a
     * property is taken as a request to see it. To omit null properties, use
     * {@link #appendBean(Object, boolean, Set)} with {@code ignoreNullProperty = true}; that overload's
     * set lists properties to exclude, rather than properties to select:</p>
     * <pre>{@code
     * record Person(String name, Integer age, String city) {}
     * Person person = new Person("John", null, "NYC");
     * Joiner.with(", ").appendBean(person).toString();
     * // "name=John, city=NYC"                      -- null age skipped
     * Joiner.with(", ").appendBean(person, Arrays.asList("name", "age", "city")).toString();
     * // "name=John, age=null, city=NYC"            -- null age rendered
     * }</pre>
     *
     * @param bean the bean object whose selected properties to append; may be {@code null}
     * @param selectPropNames collection of property names to include; if {@code null} or empty, no properties are
     *            appended (an intentional "null = nothing" carve-out — see the note above). Every name must be a
     *            readable property of {@code bean}'s class. All names, including nested paths, are resolved before
     *            any property values are read or appended. Each occurrence of a selected name invokes
     *            its getter in encounter order, even when the selection stores only a repetition count.
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed. Checked before argument validation.
     * @throws IllegalArgumentException if {@code bean} is not {@code null} and its class is not a valid bean class
     *         recognized by {@link Beans#isBeanClass(Class)}, or if {@code selectPropNames} contains a name that
     *         is not a readable property of that class.
     * @see #appendBean(Object)
     * @see #appendBean(Object, boolean, Set)
     */
    public Joiner appendBean(final Object bean, final Collection<String> selectPropNames) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        if (bean == null) {
            return this;
        }

        final Class<?> cls = bean.getClass();

        N.checkArgument(Beans.isBeanClass(cls), "'bean' must be a valid bean class: %s", cls); //NOSONAR

        if (N.isEmpty(selectPropNames)) {
            return this;
        }

        final BeanInfo beanInfo = ParserUtil.getBeanInfo(cls);

        final Collection<String> names = N.occurrenceSource(selectPropNames);
        final boolean compact = N.hasCompactOccurrences(names);
        final int propCount = compact ? 1 : Math.min(names.size(), 256);
        final List<String> validatedPropNames = new ArrayList<>(propCount);
        final List<PropInfo> resolvedPropInfos = new ArrayList<>(propCount);
        final IntList counts = compact ? new IntList() : null;
        final Iterator<String> iter = compact ? ObjIterator.of(names) : names.iterator();

        while (iter.hasNext()) {
            final int count = compact ? (int) Iterators.repeatedPrefixSize(iter) : 1;
            final String propName = iter.next();
            final PropInfo propInfo = beanInfo.getPropInfo(propName);

            if (propInfo == null && beanInfo.getPropInfoChain(propName).isEmpty()) {
                throw new IllegalArgumentException("No getter method found with property name: " + propName + " in class: " + cls.getCanonicalName());
            }

            validatedPropNames.add(propName);
            resolvedPropInfos.add(propInfo);
            if (compact) {
                // Retain one lookup per entry, without merging equal names from an identity multiset.
                counts.add(count);
                Iterators.advance(iter, count - 1);
            }
        }

        StringBuilder sb = null;

        for (int i = 0, len = validatedPropNames.size(); i < len; i++) {
            final String propName = validatedPropNames.get(i);
            final PropInfo propInfo = resolvedPropInfos.get(i);
            final int count = compact ? counts.get(i) : 1;
            for (int j = 0; j < count; j++) {
                final Object propValue = propInfo != null ? propInfo.getPropValue(bean) : beanInfo.getPropValue(bean, propName);
                sb = appendRenderedEntry(sb, format(propName), toString(propValue));
            }
        }

        return this;
    }

    /**
     * Appends properties of a bean object with control over {@code null} handling and property exclusion.
     * Properties can be filtered based on {@code null} values and/or explicit exclusion list.
     * Each included property is formatted as a key-value pair.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class User {
     *     String id = "123";
     *     String name = "Alice";
     *     String email = null;
     *     String password = "secret";
     *     public String getId() { return id; }
     *     public void setId(String id) { this.id = id; }
     *     public String getName() { return name; }
     *     public void setName(String name) { this.name = name; }
     *     public String getEmail() { return email; }
     *     public void setEmail(String email) { this.email = email; }
     *     public String getPassword() { return password; }
     *     public void setPassword(String password) { this.password = password; }
     * }
     * User u = new User();
     * Set<String> ignored = new HashSet<>(Arrays.asList("password"));
     * Joiner.with(", ").appendBean(u, true, ignored).toString();   // returns: "id=123, name=Alice"
     * }</pre>
     *
     * <p>If {@code bean} is {@code null}, this Joiner is returned unchanged.</p>
     *
     * @param bean the bean object whose properties to append; may be {@code null}
     * @param ignoreNullProperty if {@code true}, properties with {@code null} values are skipped; if {@code false},
     *        {@code null} property values are rendered using the configured {@code null} text (see {@link #useForNull(String)})
     * @param ignoredPropNames set of property names to exclude from appending; may be {@code null} or empty
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed. Checked before argument validation.
     * @throws IllegalArgumentException if {@code bean} is not {@code null} and its class is not a valid bean class
     *         recognized by {@link Beans#isBeanClass(Class)}.
     * @see #appendBean(Object)
     * @see #appendBean(Object, Collection)
     */
    public Joiner appendBean(final Object bean, final boolean ignoreNullProperty, final Set<String> ignoredPropNames)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        if (bean == null) {
            return this;
        }

        final Class<?> cls = bean.getClass();

        N.checkArgument(Beans.isBeanClass(cls), "'bean' must be a valid bean class: %s", cls);

        final BeanInfo beanInfo = ParserUtil.getBeanInfo(cls);
        Set<String> canonicalIgnored = null;

        if (N.notEmpty(ignoredPropNames)) {
            canonicalIgnored = N.newHashSet(ignoredPropNames.size());

            for (final String name : ignoredPropNames) {
                if (name != null) {
                    final PropInfo pi = beanInfo.getPropInfo(name);
                    canonicalIgnored.add(pi != null ? pi.name : name);
                }
            }
        }

        StringBuilder sb = null;

        for (final PropInfo propInfo : beanInfo.propInfoList) {
            if (canonicalIgnored != null && canonicalIgnored.contains(propInfo.name)) {
                continue;
            }

            final Object propValue = propInfo.getPropValue(bean);

            if (propValue != null || !ignoreNullProperty) {
                sb = appendRenderedEntry(sb, propInfo.name, toString(propValue));
            }
        }

        return this;
    }

    /**
     * Appends properties of a bean object that satisfy the given filter predicate.
     * The filter receives property name and value; only properties that pass are appended.
     * Each property is formatted as a key-value pair.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class Product {
     *     String name = "Laptop";
     *     double price = 999.99;
     *     int stock = 0;
     *     public String getName() { return name; }
     *     public void setName(String name) { this.name = name; }
     *     public double getPrice() { return price; }
     *     public void setPrice(double price) { this.price = price; }
     *     public int getStock() { return stock; }
     *     public void setStock(int stock) { this.stock = stock; }
     * }
     * Product p = new Product();
     * Joiner.with(", ").appendBean(p, (prop, val) ->
     *     !prop.equals("stock") || (Integer)val > 0).toString();   // returns: "name=Laptop, price=999.99"
     * }</pre>
     *
     * <p>If {@code bean} is {@code null}, this Joiner is returned unchanged.</p>
     *
     * <p>Property values are supplied to the filter as {@code Object}; cast inside the filter as the example
     * above does. A lambda infers its value parameter as {@code Object} and needs no change.</p>
     *
     * @param bean the bean object whose properties to append; may be {@code null}
     * @param filter the bi-predicate to test property names and values; only properties that pass are appended
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed. Checked before argument validation.
     * @throws IllegalArgumentException if {@code bean} is not {@code null} and its class is not a valid bean class
     *         recognized by {@link Beans#isBeanClass(Class)}, or if {@code filter} is {@code null}.
     * @see #appendBean(Object)
     */
    public Joiner appendBean(final Object bean, final BiPredicate<? super String, ? super Object> filter)
            throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        if (bean != null) {
            N.checkArgument(Beans.isBeanClass(bean.getClass()), "'bean' must be a valid bean class: %s", bean.getClass());
        }

        N.checkArgNotNull(filter, cs.filter);

        if (bean == null) {
            return this;
        }

        final Class<?> cls = bean.getClass();

        final BeanInfo beanInfo = ParserUtil.getBeanInfo(cls);
        StringBuilder sb = null;

        for (final PropInfo propInfo : beanInfo.propInfoList) {
            final Object propValue = propInfo.getPropValue(bean);

            if (!filter.test(propInfo.name, propValue)) {
                continue;
            }

            sb = appendRenderedEntry(sb, propInfo.name, toString(propValue));
        }

        return this;
    }

    /**
     * Repeats the specified string n times and appends to the joiner.
     * Each repetition is separated by the configured separator.
     * If n is 0, nothing is appended.
     *
     * <p>The string is rendered exactly as {@link #append(String)} renders it, so the
     * {@link #trimBeforeAppend()} and {@link #stripBeforeAppend()} settings apply and are applied once, to
     * every repetition alike. This method does <b>not</b> honor {@link #skipNulls()}: a {@code null} string
     * is repeated as the configured {@code null} text (see {@link #useForNull(String)}).</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner.with(", ").repeat("Hello", 3).toString();              // returns: "Hello, Hello, Hello"
     * Joiner.with("-").trimBeforeAppend().repeat("  a  ", 3)
     *       .toString();                                            // returns: "a-a-a"
     * Joiner.with("-").useForNull("N/A").skipNulls()
     *       .repeat((String) null, 2).toString();                   // returns: "N/A-N/A"
     * }</pre>
     *
     * @param str the string to repeat; {@code null} is rendered as the configured {@code null} text
     * @param n the number of times to repeat; must be non-negative
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed. Checked before argument validation.
     * @throws IllegalArgumentException if {@code n} is negative.
     */
    public Joiner repeat(final String str, final int n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        N.checkArgNotNegative(n, cs.n);

        if (n > 0) {
            // Format once, as append(String) would, so a configured null token is preserved literally.
            appendRepeated(format(str), n);
        }

        return this;
    }

    /**
     * Repeats the specified object n times and appends to the joiner.
     * Each repetition is separated by the configured separator.
     * If n is 0, nothing is appended.
     *
     * <p>The object is rendered exactly as {@link #append(Object)} renders it &mdash; with
     * {@link N#toString(Object) N.toString}, <i>not</i> with a bare {@code Object.toString()} &mdash; so arrays and
     * collections are rendered element-wise, and the {@link #trimBeforeAppend()}, {@link #stripBeforeAppend()} and
     * {@link #useForNull(String)} settings apply. This method does <b>not</b> honor {@link #skipNulls()}: a
     * {@code null} object is repeated as the configured {@code null} text.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer num = 42;
     * Joiner.with("-").repeat(num, 3).toString();                    // returns: "42-42-42"
     * Joiner.with("-").repeat((Object) new int[] { 1, 2 }, 2)
     *       .toString();                                             // returns: "[1, 2]-[1, 2]"
     * Joiner.with("-").useForNull("N/A").repeat((Object) null, 2)
     *       .toString();                                             // returns: "N/A-N/A"
     * }</pre>
     *
     * @param obj the object to repeat; {@code null} is rendered as the configured {@code null} text
     * @param n the number of times to repeat; must be non-negative
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed. Checked before argument validation.
     * @throws IllegalArgumentException if {@code n} is negative.
     * @see #append(Object)
     * @see N#toString(Object) N.toString(Object)
     */
    public Joiner repeat(final Object obj, final int n) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        N.checkArgNotNegative(n, cs.n);

        if (n > 0) {
            // Render before prepareBuilder() - see append(Object).
            appendRepeated(toString(obj), n);
        }

        return this;
    }

    /**
     * Adds the contents from the specified Joiner {@code other} without prefix and suffix as the next element if it is non-empty.
     * If the specified {@code Joiner} is empty, the call has no effect.
     * Only the content between prefix and suffix from the other Joiner is merged.
     * If {@code other} is this Joiner, its content before the merge is appended once.
     *
     * <p><b>What "empty" means here:</b> {@code other} is empty only when <i>no element has ever been appended
     * to it</i>. A {@code Joiner} that was given an element which happens to render as the empty string is
     * <i>not</i> empty &mdash; that element is merged like any other, so the merge does contribute a separator.
     * This matches {@link java.util.StringJoiner#merge(java.util.StringJoiner)} exactly:</p>
     * <pre>{@code
     * Joiner.with(", ").append("a").merge(Joiner.with(", ")).toString();             // "a"    - other never appended to
     * Joiner.with(", ").append("a").merge(Joiner.with(", ").append("")).toString();  // "a, "  - other holds one empty element
     * }</pre>
     *
     * <p>Remember to close {@code other} Joiner if {@code reuseBuffer} is set to {@code true}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner j1 = Joiner.with(", ").append("a").append("b");
     * Joiner j2 = Joiner.with(", ").append("c").append("d");
     * j1.merge(j2).toString();   // returns: "a, b, c, d"
     * }</pre>
     *
     * <p>{@code other} may already be {@link #close() closed}; a closed {@code Joiner} stays readable and
     * still contributes its content. This Joiner, the receiver, must not be closed.</p>
     *
     * @param other the Joiner to merge content from
     * @return this Joiner instance for method chaining
     * @throws IllegalStateException if this Joiner has been closed. Checked before argument validation.
     * @throws IllegalArgumentException if the specified Joiner {@code other} is {@code null}.
     * @see java.util.StringJoiner#merge(java.util.StringJoiner)
     */
    public Joiner merge(final Joiner other) throws IllegalStateException, IllegalArgumentException {
        assertNotClosed();

        N.checkArgNotNull(other, cs.other);

        // A merge writes to this Joiner, so a closed receiver must reject it even when `other` turns out to
        // contribute nothing: prepareBuilder() is what normally performs that check, and neither branch below
        // reaches it for an `other` that was never appended to. Reading `other` is deliberately NOT gated on
        // `other` being open -- closing ends writing, not reading, and close() preserves the content.

        if (other.buffer != null) {
            // Save the old end before prepareBuilder() adds the separator during a self-merge.
            final int end = other.buffer.length();
            appendBuilderRange(prepareBuilder(), other.buffer, other.prefix.length(), end);
        } else if (other.latestToStringValue != null) {
            // Once the other Joiner's pooled builder has been released -- by a reuse-mode toString(), or by
            // close() -- its content lives on in latestToStringValue.
            // Self-merge rehydrates this same Joiner and clears its retained snapshot in prepareBuilder().
            final String snapshot = other.latestToStringValue;
            prepareBuilder().append(snapshot, other.prefix.length(), snapshot.length());
        }

        return this;
    }

    /**
     * Returns the current length of the joined content.
     * The length includes prefix, all appended elements with separators, and suffix.
     * If no elements have been appended, returns the length of the empty value
     * (which is {@code prefix + suffix} by default, or the value set via
     * {@link #setEmptyValue(CharSequence)}).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner j = Joiner.with(", ", "[", "]");
     * j.append("a").append("b");
     * j.length();   // returns: 6 (for "[a, b]")
     * }</pre>
     *
     * @return the length of the current joined content
     */
    public int length() {
        // Remember that we never actually append the suffix unless we return
        // the full (present) value or some substring or length of it, so that
        // we can add on more if we need to.
        if (buffer != null) {
            return buffer.length() + suffix.length();
        }

        // After a reuse-mode toString() the content lives on in latestToStringValue.
        return latestToStringValue != null ? latestToStringValue.length() + suffix.length() : emptyValue.length();
    }

    /**
     * Returns the current value, consisting of the {@code prefix}, the values
     * added so far separated by the {@code separator}, and the {@code suffix},
     * unless no elements have been added in which case, the
     * {@code prefix + suffix} or the {@code emptyValue} characters are returned.
     *
     * <p>The underlying {@code StringBuilder} is recycled after this method is called when
     * {@code reuseBuffer} is enabled. The materialized content is retained, so later calls remain
     * stable and additional elements can still be appended. Buffer reuse is one-shot; call
     * {@link #reuseBuffer()} again before a later append to pool that later builder as well.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Joiner j = Joiner.with(", ", "[", "]");
     * j.append("a").append("b").append("c");
     * j.toString();   // returns: "[a, b, c]"
     * }</pre>
     *
     * @return the joined string with prefix and suffix
     */
    @Override
    public synchronized String toString() {
        if (buffer == null) {
            // Once the pooled builder has been released -- by an earlier reuse-mode toString(), or by close() --
            // the content lives on in latestToStringValue (appending continues from it), so report that.
            if (latestToStringValue != null) {
                return suffix.isEmpty() ? latestToStringValue : latestToStringValue.concat(suffix);
            }

            return emptyValue;
        } else {
            try {
                // Snapshot the suffix-free content, then build the returned value from it. Appending the suffix
                // to the buffer and rewinding it (the previous shape) could grow the buffer past the pool's
                // size limit -- which silently stops it being recycled -- and briefly left the suffix inside a
                // buffer that appending is supposed to continue from.
                final String snapshot = buffer.toString();
                // Only recycled builders need a retained snapshot to resume appending.
                latestToStringValue = reuseBuffer ? snapshot : null;

                return suffix.isEmpty() ? snapshot : snapshot.concat(suffix);
            } finally {
                recycleBuffer();
            }
        }
    }

    /**
     * Appends the joined string to the specified {@code Appendable}.
     * The joined string includes the prefix, all elements with separators, and the suffix.
     * If no elements have been appended, the configured empty value (by default
     * {@code prefix + suffix}, or the value set via {@link #setEmptyValue(CharSequence)})
     * is appended when it is not empty; otherwise nothing is appended.
     *
     * <p>The underlying {@code StringBuilder} will be recycled after this method is called
     * if {@code reuseBuffer} is set to {@code true}.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * StringBuilder sb = new StringBuilder("Result: ");
     * Joiner.with(", ").append("a").append("b").appendTo(sb);
     * sb.toString();   // returns: "Result: a, b"
     * }</pre>
     *
     * @param <A> the type of the {@code Appendable}
     * @param appendable the {@code Appendable} to append the joined string to; must not be {@code null}.
     * @return the same {@code Appendable} instance for method chaining
     * @throws IllegalArgumentException if {@code appendable} is {@code null}.
     * @throws IOException if appending the joined text to {@code appendable} fails
     * @see #toString()
     */
    public <A extends Appendable> A appendTo(final A appendable) throws IllegalArgumentException, IOException {
        // Checked up front like every other collaborator this class takes (map/mapIfNotEmpty/merge/appendIf).
        // Without it a null appendable was rejected or accepted depending on the Joiner's own state: a fresh
        // Joiner with an empty emptyValue never touched it and quietly returned null.
        N.checkArgNotNull(appendable, cs.appendable);

        if (appendable instanceof StringBuilder target) {
            // Bulk-copy directly from buffer when reuseBuffer is off to avoid materializing intermediate Strings.
            synchronized (this) {
                if (buffer != null) {
                    try {
                        if (reuseBuffer) {
                            latestToStringValue = buffer.toString();
                            target.append(latestToStringValue);
                        } else {
                            target.append(buffer);
                            latestToStringValue = null;
                        }

                        if (!suffix.isEmpty()) {
                            target.append(suffix);
                        }
                    } finally {
                        recycleBuffer();
                    }
                } else if (latestToStringValue != null) {
                    target.append(latestToStringValue);

                    if (!suffix.isEmpty()) {
                        target.append(suffix);
                    }
                } else if (Strings.isNotEmpty(emptyValue)) {
                    target.append(emptyValue);
                }
            }

            return appendable;
        }

        // latestToStringValue carries the content after a reuse-mode toString(); route it through
        // toString() below instead of falling into the empty-value branch.
        if (buffer == null && latestToStringValue == null) {
            if (Strings.isNotEmpty(emptyValue)) {
                appendable.append(emptyValue);
            }

            return appendable;
        }

        appendable.append(toString());

        return appendable;
    }

    /**
     * Applies the given mapping function to the joined string and returns the result.
     * The underlying {@code StringBuilder} will be recycled after this method is called
     * if {@code reuseBuffer} is set to {@code true}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * int length = Joiner.with(", ").append("a").append("b").map(String::length);   // returns: 4
     * }</pre>
     *
     * @param <T> the type of the result
     * @param mapper the function to apply to the joined string
     * @return the result of applying the mapper function to the value returned by {@link #toString()}
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @see #toString()
     * @see #mapIfNotEmpty(Function)
     */
    @Beta
    public <T> T map(final Function<? super String, T> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        return mapper.apply(toString());
    }

    /**
     * Applies the given mapping function to the joined string only if at least one element has been appended.
     * Returns an empty Optional if no elements have been appended.
     * The underlying {@code StringBuilder} will be recycled after this method is called
     * if {@code reuseBuffer} is set to {@code true}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Optional<Integer> result1 = Joiner.with(", ").mapIfNotEmpty(String::length);                  // returns: Optional.empty()
     * Optional<Integer> result2 = Joiner.with(", ", "[", "]").mapIfNotEmpty(String::length);        // returns: Optional.empty()
     * Optional<Integer> result3 = Joiner.with(", ").append("hello").mapIfNotEmpty(String::length);  // returns: Optional.of(5)
     * }</pre>
     *
     * @param <T> the type of the result
     * @param mapper the function to apply to the joined string if not empty
     * @return an Optional containing the result, or empty if no elements were appended
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @throws NullPointerException if a {@code null} result is produced for a non-empty joiner
     */
    @Beta
    public <T> Optional<T> mapIfNotEmpty(final Function<? super String, T> mapper) throws IllegalArgumentException, NullPointerException {
        N.checkArgNotNull(mapper, cs.mapper);

        // latestToStringValue carries the content after a reuse-mode toString().
        return buffer == null && latestToStringValue == null ? Optional.empty() : Optional.of(mapper.apply(toString()));
    }

    /**
     * Closes this Joiner and releases any system resources associated with it.
     * If the Joiner is already closed then invoking this method has no effect.
     *
     * <p><b>Closing ends writing, not reading.</b> Operations that append content throw
     * {@link IllegalStateException} once this Joiner is closed, including empty inputs, skipped nulls,
     * and conditional no-ops. Configuration methods also reject a closed Joiner. The
     * content accumulated so far stays readable: {@link #toString()}, {@link #length()},
     * {@link #appendTo(Appendable)}, {@link #map(Function)} and {@link #mapIfNotEmpty(Function)} keep
     * reporting it, and another Joiner can still {@link #merge(Joiner) merge} this one. Closing therefore
     * never silently turns accumulated content into the empty value.</p>
     *
     * <p>Synchronization makes concurrent calls to {@code close()} idempotent, and makes the buffer release atomic
     * against a concurrent {@link #toString()} so the pooled builder cannot be handed back to the shared
     * {@code Objectory} pool twice. It does not make a {@code Joiner} safe to append to from multiple threads.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Joiner j = Joiner.with(", ").reuseBuffer()) {
     *     j.append("a").append("b");
     *     System.out.println(j.toString());
     * }
     *
     * Joiner j2 = Joiner.with(", ").reuseBuffer().append("a").append("b");
     * j2.close();
     * j2.toString();   // still "a, b"
     * }</pre>
     *
     */
    @Override
    public synchronized void close() {
        if (isClosed) {
            return;
        }

        isClosed = true;

        try {
            if (reuseBuffer && buffer != null) {
                latestToStringValue = buffer.toString();
            }
        } finally {
            recycleBuffer();
        }
    }

    private void appendRepeated(final String rendered, final int n) {
        assertNotClosed();

        if (rendered.isEmpty() && isEmptySeparator) {
            prepareBuilder();
            return;
        }

        final long addedLen = (long) rendered.length() * n + (long) separator.length() * (n - 1);
        // Include existing buffer/snapshot or prefix length plus the separator prepareBuilder() will append,
        // so an overflowing repeat fails fast, before this joiner is touched.
        final long baseLen = buffer != null ? (long) buffer.length() + separator.length()
                : (latestToStringValue != null ? (long) latestToStringValue.length() + separator.length() : prefix.length());
        final long requiredLen = baseLen + addedLen;

        // The suffix is appended only when materializing the result, but it must fit the same string.
        if (requiredLen + suffix.length() > N.MAX_ARRAY_SIZE) {
            throw new OutOfMemoryError("Required length exceeds implementation limit: " + (requiredLen + suffix.length()));
        }

        // A real allocation failure (legal length, heap exhausted) must leave this joiner as it was, like the
        // length overflow above. prepareBuilder() commits the separator (or the prefix of a joiner with no
        // element yet), so the capacity for separator + repeated content is reserved on an existing buffer
        // before prepareBuilder() runs: if that reservation fails, nothing has been written. A reservation
        // cannot rule out every later failure - a builder created by this call has to exist before it can be
        // sized, and a Latin-1 builder is re-allocated once more when the appended text is not Latin-1 - so the
        // catch block rolls back whatever was written: without it "ok" + failed repeat would read "ok,", and a
        // joiner with no element yet would hold the bare prefix (toString() giving prefix + suffix instead of
        // the emptyValue).
        final StringBuilder oldBuffer = buffer;
        final int oldLen = oldBuffer == null ? 0 : oldBuffer.length();
        final int oldCapacity = oldBuffer == null ? 0 : oldBuffer.capacity();
        final String oldSnapshot = latestToStringValue;

        try {
            if (oldBuffer != null && addedLen > 0) {
                oldBuffer.ensureCapacity((int) requiredLen);
            }

            final StringBuilder sb = prepareBuilder();

            if (oldBuffer == null && addedLen > 0) {
                sb.ensureCapacity((int) requiredLen);
            }

            if (isEmptySeparator) {
                sb.repeat(rendered, n);
            } else {
                sb.append(rendered);

                if (n > 1) {
                    if (rendered.isEmpty()) {
                        sb.repeat(separator, n - 1);
                    } else if (n >= 4 && (long) separator.length() + rendered.length() <= 1024) {
                        sb.repeat(separator.concat(rendered), n - 1);
                    } else {
                        for (int i = 1; i < n; i++) {
                            sb.append(separator).append(rendered);
                        }
                    }
                }
            }
        } catch (final OutOfMemoryError e) {
            if (oldBuffer != null) {
                oldBuffer.setLength(oldLen); // shrinking never allocates

                if (oldBuffer.capacity() > oldCapacity) {
                    // Give back the capacity reserved for the failed repeat as well: kept, it would pin that
                    // memory and make the next append that has to re-encode the builder fail in turn.
                    oldBuffer.trimToSize();
                }
            } else if (buffer != null) {
                // The builder was created by this call: drop it again (back to the pool in reuse mode).
                final StringBuilder newBuffer = buffer;
                buffer = null;

                if (reuseBuffer) {
                    Objectory.recycle(newBuffer);
                }
            }

            latestToStringValue = oldSnapshot;

            throw e;
        }
    }

    // Only for String and StringBuilder. Both are final, so the scan cannot invoke user
    // code after we commit a separator. Keep the configured null text out of this path.
    private void appendRange(final StringBuilder target, final CharSequence text, int start, int end) {
        if (trimBeforeAppend) {
            while (start < end && text.charAt(start) <= ' ') {
                start++;
            }
            while (start < end && text.charAt(end - 1) <= ' ') {
                end--;
            }
        } else if (stripBeforeAppend) {
            while (start < end && Character.isWhitespace(text.charAt(start))) {
                start++;
            }
            while (start < end && Character.isWhitespace(text.charAt(end - 1))) {
                end--;
            }
        }

        if (text instanceof StringBuilder builder) {
            appendBuilderRange(target, builder, start, end);
        } else {
            target.append(text, start, end);
        }
    }

    private static void appendBuilderRange(final StringBuilder target, final StringBuilder source, final int from, final int to) {
        final int length = to - from;
        final int omitted = source.length() - length;

        if (omitted == 0) {
            target.append(source);
        } else if (target == source || length < 64 || omitted > 32 || source.length() > N.MAX_ARRAY_SIZE - target.length()) {
            target.append(source, from, to);
        } else {
            // StringBuilder copies a range one character at a time. For a long value with
            // short padding, a bulk copy and a shift are faster. Never copy a wide character
            // from the discarded padding, as that would inflate an ASCII target to UTF-16.
            for (int i = 0; i < omitted; i++) {
                if (source.charAt(i < from ? i : i + length) > 0xff) {
                    target.append(source, from, to);
                    return;
                }
            }

            final int offset = target.length();
            target.append(source);
            target.setLength(offset + to);
            if (from > 0) {
                target.delete(offset, offset + from);
            }
        }
    }

    private void appendString(final StringBuilder target, final String text) {
        if (text == null) {
            target.append(nullText);
        } else if (trimBeforeAppend) {
            Strings.appendTrimmed(target, text);
        } else if (stripBeforeAppend) {
            appendRange(target, text, 0, text.length());
        } else {
            target.append(text);
        }
    }

    private String format(final String text) {
        return text == null ? nullText : (stripBeforeAppend ? Strings.strip(text) : (trimBeforeAppend ? text.trim() : text));
    }

    /**
     * Renders a foreign {@code CharSequence}. A closed Joiner is rejected first: {@code text.toString()} is
     * user code, and the bulk append/appendEntry paths render before they reach {@link #prepareBuilder()}, so
     * without this check a closed Joiner would run one round of it before refusing the write.
     * @throws IllegalStateException if this Joiner has been closed
     */
    private String format(final CharSequence text) throws IllegalStateException {
        assertNotClosed();

        return text == null ? nullText : format(text.toString());
    }

    /**
     * Renders an element or value for paths that need its formatted text before appending.
     * Reject a closed Joiner before invoking user code, as in {@link #format(CharSequence)}.
     * @throws IllegalStateException if this Joiner has been closed
     */
    private String toString(final Object obj) throws IllegalStateException {
        assertNotClosed();

        return obj == null ? nullText : format(N.toString(obj));
    }

    private StringBuilder appendElement(final StringBuilder sb, final Object element) {
        if (element instanceof String text) {
            final StringBuilder target = prepareElement(sb);
            appendString(target, text);
            return target;
        }

        return appendRendered(sb, toString(element));
    }

    /**
     * Appends one <i>already-rendered</i> element of a bulk operation, inserting the element separator when this is
     * not the first element that operation contributes.
     *
     * <p>The caller must render {@code rendered} <b>before</b> calling this method. {@link #prepareBuilder()} and
     * {@code sb.append(separator)} both commit the separator to the buffer, so evaluating a user-supplied
     * {@code toString()}/extractor afterwards would leave a dangling separator behind if it threw.</p>
     *
     * @param sb the builder returned by a previous call for this same bulk operation, or {@code null} if no element
     *        of this operation has been appended yet
     * @param rendered the fully rendered element text
     * @return the builder to pass to the next call
     * @throws IllegalStateException if this Joiner has been closed
     */
    private StringBuilder appendRendered(final StringBuilder sb, final String rendered) throws IllegalStateException {
        return prepareElement(sb).append(rendered);
    }

    private StringBuilder prepareElement(final StringBuilder sb) {
        assertNotClosed();
        // Rendering can call this joiner's toString(), returning the cached builder to the pool.
        // Only reuse it while this receiver still owns it; otherwise resume from its saved text.
        if (sb == null || sb != buffer) {
            return prepareBuilder();
        }

        return isEmptySeparator ? sb : sb.append(separator);
    }

    /**
     * Appends one <i>already-rendered</i> key/value pair of a bulk operation, inserting the element separator when
     * this is not the first pair that operation contributes. Both {@code key} and {@code value} must be rendered
     * before this call, for the reason given on {@link #appendRendered(StringBuilder, String)}.
     *
     * @param sb the builder returned by a previous call for this same bulk operation, or {@code null} if no entry of
     *        this operation has been appended yet
     * @param key the fully rendered key text
     * @param value the fully rendered value text
     * @return the builder to pass to the next call
     * @throws IllegalStateException if this Joiner has been closed
     */
    private StringBuilder appendRenderedEntry(final StringBuilder sb, final String key, final String value) throws IllegalStateException {
        return appendKeyValueDelimiter(appendRendered(sb, key)).append(value);
    }

    // Only for typed values that can be appended without calling user code.
    private StringBuilder appendStringKey(final String key) {
        final StringBuilder target = prepareBuilder();
        appendString(target, key);
        return appendKeyValueDelimiter(target);
    }

    /**
     * Starts an entry after rendering both parts. User code can change the joiner's formatting
     * or throw, so the key must be formatted before rendering a foreign value.
     *
     * @param renderedKey the fully rendered key text
     * @return the builder to append the value to
     * @throws IllegalStateException if this Joiner has been closed
     */
    private StringBuilder appendEntryPrefix(final String renderedKey) throws IllegalStateException {
        return appendKeyValueDelimiter(prepareBuilder().append(renderedKey));
    }

    private StringBuilder appendKeyValueDelimiter(final StringBuilder sb) {
        return isEmptyKeyValueDelimiter ? sb : sb.append(keyValueDelimiter);
    }

    // Reserve the separators and a width for each value. Numeric and char arrays pass the shortest
    // rendering (one char, or three for floating point, as even NaN needs three), so they never
    // over-reserve; boolean arrays pass 5 ("false"), so true values over-reserve by one char each.
    private StringBuilder prepareArrayBuilder(final int count, final int width) {
        final StringBuilder sb = prepareBuilder();
        final long length = sb.length() + (long) count * width + (long) (count - 1) * separator.length();
        if (length > sb.capacity() && length <= N.MAX_ARRAY_SIZE) {
            sb.ensureCapacity((int) length);
        }

        return sb;
    }

    /**
     * @throws IllegalStateException if this Joiner has been closed
     */
    private StringBuilder prepareBuilder() throws IllegalStateException {
        assertNotClosed();

        if (buffer != null) {
            if (!isEmptySeparator) {
                buffer.append(separator);
            }
        } else {
            buffer = (reuseBuffer ? Objectory.createStringBuilder() : new StringBuilder()).append(latestToStringValue == null ? prefix : latestToStringValue);

            if (!isEmptySeparator && latestToStringValue != null) {
                buffer.append(separator);
            }
        }

        latestToStringValue = null;

        return buffer;
    }

    // Synchronized on the same monitor as close() and toString(). The check-and-release below must be atomic:
    // otherwise a toString() racing a close() returns the SAME pooled StringBuilder to Objectory twice, and the
    // next two Objectory borrowers anywhere in the JVM share one builder. That double release is the whole of
    // what the monitor buys: append() is not synchronized, so an append() racing a close() can still hand the
    // shared pool a builder that the appending thread is still writing into. Joiner remains not thread-safe and
    // concurrent appending is still unsupported.
    private synchronized void recycleBuffer() {
        if (reuseBuffer) {
            final StringBuilder sb = buffer;
            buffer = null;
            reuseBuffer = false;
            Objectory.recycle(sb);
        }
    }

    /**
     * @throws IllegalStateException if this Joiner has been closed.
     */
    private void assertNotClosed() throws IllegalStateException {
        if (isClosed) {
            throw new IllegalStateException("Joiner has been closed");
        }
    }
}
