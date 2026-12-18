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

package com.landawn.abacus.util;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import com.landawn.abacus.annotation.Beta;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.util.stream.EntryStream;
import com.landawn.abacus.util.stream.ObjIteratorEx;
import com.landawn.abacus.util.stream.Stream;

/**
 * Splits a character sequence on a literal delimiter or a regular expression.
 * A null source produces no results. Empty fields, including trailing ones, are retained
 * unless {@link #omitEmptyStrings()} is enabled. Trimming or stripping runs before
 * empty-field filtering, and {@link #limit(int)} counts the retained fields.
 *
 * <p>Configuration methods change this instance and return {@code this}. Each new
 * iterator or stream captures the settings in effect at creation. Keep a mutable
 * source unchanged until traversal ends.</p>
 * <pre>{@code
 * Splitter base = Splitter.with(',');
 * Splitter trimmed = base.trimResults();
 * // trimmed == base and both references now use trimming.
 * }</pre>
 *
 * <p>Use a dedicated parser for formats with quoting or escaping rules such as CSV.</p>
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Basic string splitting
 * List<String> parts = Splitter.with(",").split("apple,banana,cherry");
 * // Result: ["apple", "banana", "cherry"]
 *
 * // Advanced configuration with preprocessing
 * List<String> cleaned = Splitter.with(",")
 *     .trimResults()
 *     .omitEmptyStrings()
 *     .split("  apple,  , banana , cherry  ");
 * // Result: ["apple", "banana", "cherry"]
 *
 * // Limited splitting with pattern delimiter
 * List<String> limited = Splitter.pattern("\\s+")
 *     .limit(3)
 *     .split("one two three four five");
 * // Result: ["one", "two", "three four five"]
 *
 * // Type conversion with target classes
 * List<Integer> numbers = Splitter.with(";")
 *     .split("1;2;3;4", Integer.class);
 * // Result: [1, 2, 3, 4]
 *
 * // Stream processing (the same pipeline also scales to large inputs)
 * String text = "INFO ready\nERROR failed";
 * long count = Splitter.with("\n")
 *     .splitToStream(text)
 *     .filter(line -> !line.isEmpty())
 *     .map(String::trim)
 *     .filter(line -> line.startsWith("ERROR"))
 *     .count();
 *
 * // Map parsing with key-value pairs
 * Map<String, Integer> config = Splitter.MapSplitter
 *     .with(";", "=")
 *     .trimResults()
 *     .split("timeout=30; retries=3; buffer=1024", String.class, Integer.class);
 * // Result: {timeout=30, retries=3, buffer=1024}
 * }</pre>
 *
 * <p><b>Factory Methods:</b></p>
 * <ul>
 *   <li>{@link #withDefault()} - Default comma-and-space splitting using {@link #DEFAULT_DELIMITER}</li>
 *   <li>{@link #forLines()} - Line-based splitting for text processing</li>
 *   <li>{@link #with(char)} - Single character delimiter</li>
 *   <li>{@link #with(CharSequence)} - Multi-character string delimiter</li>
 *   <li>{@link #with(Pattern)} - Regular expression pattern delimiter</li>
 *   <li>{@link #pattern(CharSequence)} - Create pattern from regex string</li>
 * </ul>
 *
 * <p>Literal splitting takes linear time in the input length for strings. Long
 * delimiters use a shared Knuth-Morris-Pratt failure table. The cost of a regular
 * expression depends on the supplied {@link Pattern}. Use {@link #splitToStream(CharSequence)}
 * to read fields on demand and {@link MapSplitter} to parse key-value pairs.</p>
 *
 * <p>After configuration, a safely published splitter can be shared for read-only use.
 * Each operation owns its scan position and matcher. Do not reconfigure a shared splitter.</p>
 *
 * <p>{@link #trimResults()} removes only the space character {@code U+0020}.
 * {@link #stripResults()} uses {@link Character#isWhitespace(char)}. To split on
 * Unicode whitespace, pass {@link #WHITE_SPACE_PATTERN} to {@link #with(Pattern)}.</p>
 *
 * @see Joiner
 * @see MapSplitter
 * @see Pattern
 * @see Stream
 * @see Type
 * @see String#split(String)
 * @see java.util.StringTokenizer
 */
@SuppressWarnings("java:S1192")
public final class Splitter {

    /**
     * The default delimiter ({@code ", "}) used to split delimited text when {@link #withDefault()} is used.
     * @see Joiner#DEFAULT_DELIMITER
     */
    public static final String DEFAULT_DELIMITER = Joiner.DEFAULT_DELIMITER;

    /**
     * The default delimiter ({@code "="}) used to separate keys and values in key-value pairs
     * when {@link MapSplitter#withDefault()} is used.
     * @see Joiner#DEFAULT_KEY_VALUE_DELIMITER
     */
    public static final String DEFAULT_KEY_VALUE_DELIMITER = Joiner.DEFAULT_KEY_VALUE_DELIMITER;

    /**
     * A compiled regular expression pattern that matches one or more whitespace characters.
     * Uses Unicode character class to properly handle all Unicode whitespace characters.
     */
    public static final Pattern WHITE_SPACE_PATTERN = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);

    private static final SubstringFunc defaultSubstringFunc = new SubstringFunc() {
        @Override
        public String substring(final CharSequence source, final int start, final int end) {
            return source instanceof String str ? str.substring(start, end) : source.subSequence(start, end).toString();
        }

        @Override
        public boolean isEmpty(final CharSequence source, final int start, final int end) {
            return start >= end;
        }
    };

    private static final SubstringFunc trimSubstringFunc = new SubstringFunc() {
        @Override
        public String substring(final CharSequence source, int start, int end) {
            while (start < end && source.charAt(start) == ' ') {
                start++;
            }

            while (end > start && source.charAt(end - 1) == ' ') {
                end--;
            }

            return start >= end ? Strings.EMPTY : (source instanceof String str ? str.substring(start, end) : source.subSequence(start, end).toString());
        }

        @Override
        public boolean isEmpty(final CharSequence source, int start, final int end) {
            while (start < end && source.charAt(start) == ' ') {
                start++;
            }

            return start >= end;
        }
    };

    private static final SubstringFunc stripSubstringFunc = new SubstringFunc() {
        @Override
        public String substring(final CharSequence source, int start, int end) {
            while (start < end && Character.isWhitespace(source.charAt(start))) {
                start++;
            }

            while (end > start && Character.isWhitespace(source.charAt(end - 1))) {
                end--;
            }

            return start >= end ? Strings.EMPTY : (source instanceof String str ? str.substring(start, end) : source.subSequence(start, end).toString());
        }

        @Override
        public boolean isEmpty(final CharSequence source, int start, final int end) {
            while (start < end && Character.isWhitespace(source.charAt(start))) {
                start++;
            }

            return start >= end;
        }
    };

    private static final Strategy DEFAULT_STRATEGY = createCharSequenceStrategy(DEFAULT_DELIMITER);

    private static final class ForLinesStrategyHolder {
        static final Strategy INSTANCE = (match, source, start, length) -> {
            if (!(source instanceof String str)) {
                return match.findPattern(RegExUtil.LINE_SEPARATOR);
            }

            // Match \R directly for strings. A CRLF pair occupies one separator.
            for (int i = start; i < length; i++) {
                final char ch = str.charAt(i);
                if (ch <= '\r' ? ch >= '\n' : ch == 0x85 || ch == 0x2028 || ch == 0x2029) {
                    return match.found(i, ch == '\r' && i + 1 < length && str.charAt(i + 1) == '\n' ? i + 2 : i + 1);
                }
            }

            return false;
        };
    }

    private final Strategy strategy;
    private boolean omitEmptyStrings;
    private SubstringFunc substringFunc = defaultSubstringFunc;
    private int limit = Integer.MAX_VALUE;

    private Splitter(final Strategy strategy) {
        this.strategy = strategy;
    }

    /**
     * Returns a new Splitter instance configured with the default delimiter: ", " (comma followed by space).
     * This delimiter is useful for simple comma-and-space-separated lists. It does not implement
     * CSV quoting or escaping rules.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> parts = Splitter.withDefault().split("apple, banana, cherry");
     * // Returns ["apple", "banana", "cherry"]
     * }</pre>
     *
     * @return a new Splitter instance configured with the default delimiter ", ".
     * @see #with(CharSequence)
     * @see #forLines()
     * @see Joiner#withDefault()
     */
    @Beta
    public static Splitter withDefault() {
        return new Splitter(DEFAULT_STRATEGY);
    }

    /**
     * Returns a new Splitter instance configured to split text by line separators.
     * It splits exactly where {@link RegExUtil#LINE_SEPARATOR}, that is the regex {@code \R}, matches, so it recognizes
     * every Unicode line terminator: {@code \n}, {@code \r}, {@code \r\n} (as a single separator), and also
     * the vertical tab {@code U+000B}, the form feed {@code U+000C}, the next-line character {@code U+0085},
     * the line separator {@code U+2028} and the paragraph separator {@code U+2029}.
     * Useful for splitting multi-line text into individual lines.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String multiLine = "line1\nline2\r\nline3\rline4";
     * List<String> lines = Splitter.forLines().split(multiLine);
     * // Returns ["line1", "line2", "line3", "line4"]
     * }</pre>
     *
     * @return a new Splitter instance configured to split by line separators.
     * @see #with(Pattern)
     * @see #withDefault()
     */
    @Beta
    public static Splitter forLines() {
        return new Splitter(ForLinesStrategyHolder.INSTANCE);
    }

    /**
     * Returns a new Splitter instance that uses the specified character as a delimiter.
     * This is the most efficient option when splitting by a single character.
     *
     * <p><b>The delimiter is one UTF-16 code unit, not one code point.</b> A supplementary character (such as
     * an emoji) is two {@code char}s and cannot be passed here; pass it to {@link #with(CharSequence)} instead,
     * which matches the pair. Passing a lone surrogate splits <i>inside</i> any surrogate pair that contains
     * it, leaving unpaired halves in the result.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> parts = Splitter.with(',').split("apple,banana,cherry");
     * // Returns ["apple", "banana", "cherry"]
     * }</pre>
     *
     * @param delimiter the character to use as a delimiter for splitting.
     * @return a new Splitter instance configured with the specified character delimiter.
     * @see #with(CharSequence)
     * @see #with(Pattern)
     */
    public static Splitter with(final char delimiter) {
        return new Splitter(createCharStrategy(delimiter));
    }

    private static Strategy createCharStrategy(final char delimiter) {
        return (match, source, start, length) -> {
            if (source instanceof String str) {
                final int index = str.indexOf(delimiter, start);
                return index >= 0 && match.found(index, index + 1);
            }

            for (int i = start; i < length; i++) {
                if (source.charAt(i) == delimiter) {
                    return match.found(i, i + 1);
                }
            }

            return false;
        };
    }

    /**
     * Returns a new Splitter instance that uses the specified character sequence as a delimiter.
     * The delimiter is treated as a literal string, not as a pattern.
     * Its contents are captured when this method is called, so subsequent mutations to a mutable
     * {@link CharSequence} do not change the configured delimiter.
     * If the delimiter is a single character, this method delegates to the more
     * efficient single-character version.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> parts = Splitter.with("::").split("a::b::c");
     * // Returns ["a", "b", "c"]
     *
     * List<String> words = Splitter.with(" AND ").split("red AND green AND blue");
     * // Returns ["red", "green", "blue"]
     * }</pre>
     *
     * @param delimiter the character sequence to use as a delimiter for splitting, not {@code null} or empty.
     * @return a new Splitter instance configured with the specified delimiter.
     * @throws IllegalArgumentException if the specified delimiter is {@code null} or empty.
     * @see #with(char)
     * @see #with(Pattern)
     * @see #pattern(CharSequence)
     */
    public static Splitter with(final CharSequence delimiter) throws IllegalArgumentException {
        N.checkArgNotEmpty(delimiter, cs.delimiter);

        return new Splitter(createCharSequenceStrategy(delimiter));
    }

    private static Strategy createCharSequenceStrategy(final CharSequence delimiter) {
        // Validate the snapshot too. A mutable delimiter may have changed after the
        // argument check, and a zero-length literal would never advance the scan.
        final String text = N.checkArgNotEmpty(delimiter.toString(), cs.delimiter);
        if (text.length() == 1) {
            return createCharStrategy(text.charAt(0));
        }

        final int size = text.length();
        if (size < 16) {
            return (match, source, start, length) -> {
                if (source instanceof String str) {
                    final int index = str.indexOf(text, start);
                    return index >= 0 && match.found(index, index + size);
                }

                for (int i = start, last = length - size; i <= last; i++) {
                    if (source.charAt(i) == text.charAt(0)) {
                        int j = 1;
                        while (j < size && source.charAt(i + j) == text.charAt(j)) {
                            j++;
                        }

                        if (j == size) {
                            return match.found(i, i + size);
                        }
                    }
                }

                return false;
            };
        }

        // KMP keeps the work linear for long delimiters with repeated prefixes.
        // The failure table belongs to the immutable delimiter and is shared by all scans.
        final char[] chars = text.toCharArray();
        final int[] failure = delimiterFailureTable(chars);
        return (match, source, start, length) -> {
            if (size > length - start) {
                return false;
            }

            for (int i = start, matched = 0; i < length; i++) {
                final char ch = source.charAt(i);
                while (matched > 0 && ch != chars[matched]) {
                    matched = failure[matched - 1];
                }
                if (ch == chars[matched] && ++matched == size) {
                    return match.found(i - size + 1, i + 1);
                }
            }

            return false;
        };
    }

    private static int[] delimiterFailureTable(final char[] delimiter) {
        final int[] failure = new int[delimiter.length];
        for (int i = 1, matched = 0; i < delimiter.length; i++) {
            while (matched > 0 && delimiter[i] != delimiter[matched]) {
                matched = failure[matched - 1];
            }
            if (delimiter[i] == delimiter[matched]) {
                failure[i] = ++matched;
            }
        }
        return failure;
    }

    /**
     * Returns a new Splitter instance that uses the specified regular expression pattern as a delimiter.
     * The pattern is applied using Java's regular expression engine. The pattern must not match
     * the empty input string.
     *
     * <p><b>Zero-length matches are permitted</b> and split at the position they match, which is only checked
     * against the <i>empty</i> input: a pattern such as {@code \b} or {@code (?=,)} matches no characters yet
     * does not match {@code ""}, so it is accepted. Such a pattern behaves unlike {@link String#split(String)},
     * which suppresses a zero-length match at index 0 &mdash; this class does not, so a leading empty element
     * appears:</p>
     * <pre>{@code
     * Splitter.with(Pattern.compile("\\b")).split("ab cd");  // returns ["", "ab", " ", "cd", ""]
     * Arrays.asList("ab cd".split("\\b", -1));               // returns ["ab", " ", "cd", ""]
     * }</pre>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Pattern comma = Pattern.compile(",");
     * List<String> parts = Splitter.with(comma).split("a,b,c");
     * // Returns ["a", "b", "c"]
     *
     * Pattern whitespace = Pattern.compile("\\s+");
     * List<String> words = Splitter.with(whitespace).split("one  two   three");
     * // Returns ["one", "two", "three"]
     * }</pre>
     *
     * @param delimiter the Pattern to use as a delimiter for splitting, not {@code null}.
     * @return a new Splitter instance configured with the specified pattern delimiter.
     * @throws IllegalArgumentException if the specified delimiter is {@code null}, or if the pattern matches the
     *         empty input string (a pattern that merely has zero-length <i>matches</i> on non-empty input, such
     *         as {@code \b}, is accepted &mdash; see above).
     * @see #pattern(CharSequence)
     * @see #with(CharSequence)
     */
    public static Splitter with(final Pattern delimiter) throws IllegalArgumentException {
        N.checkArgNotNull(delimiter, cs.delimiter);
        N.checkArgument(!delimiter.matcher("").matches(), "Delimiter pattern must not match the empty input string: %s", delimiter);

        return new Splitter(createPatternStrategy(delimiter));
    }

    private static Strategy createPatternStrategy(final Pattern delimiter) {
        return (match, source, start, length) -> match.findPattern(delimiter);
    }

    /**
     * Returns a new Splitter instance that uses the specified regular expression as a delimiter.
     * This is a convenience method that compiles the provided regular expression
     * string into a Pattern and then creates a Splitter with it.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> words = Splitter.pattern("\\s+").split("one  two   three");
     * // Returns ["one", "two", "three"]
     *
     * List<String> parts = Splitter.pattern("[,;]").split("a,b;c");
     * // Returns ["a", "b", "c"]
     * }</pre>
     *
     * @param delimiterRegex the regular expression to use as a delimiter for splitting, not {@code null} or empty.
     * @return a new Splitter instance configured with the compiled pattern delimiter.
     * @throws IllegalArgumentException if the specified delimiter regex is {@code null} or empty, or if the
     *         resulting pattern matches the empty input string (see {@link #with(Pattern)} for how zero-length
     *         matches on non-empty input are treated).
     * @throws PatternSyntaxException if {@code delimiterRegex} is not a valid regular expression
     * @see #with(Pattern)
     * @see #with(CharSequence)
     */
    public static Splitter pattern(final CharSequence delimiterRegex) throws IllegalArgumentException, PatternSyntaxException {
        N.checkArgNotEmpty(delimiterRegex, cs.delimiterRegex);

        return with(Pattern.compile(delimiterRegex.toString()));
    }

    /**
     * Configures this Splitter to omit empty strings from the results when the specified
     * parameter is {@code true}. Empty strings can occur when there are consecutive delimiters
     * or when delimiters appear at the beginning or end of the input.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Splitter.with(",").omitEmptyStrings(true).split("a,,b,");   // returns ["a", "b"]
     * Splitter.with(",").omitEmptyStrings(false).split("a,,b,");  // returns ["a", "", "b", ""]
     * }</pre>
     *
     * <p>{@link #omitEmptyStrings()} can only turn this on, so {@code omitEmptyStrings(false)} is the only way
     * to turn it back off.</p>
     *
     * @param omitEmptyStrings {@code true} to omit empty strings from results, {@code false} to include them.
     * @return this Splitter instance for method chaining.
     * @see #omitEmptyStrings()
     */
    public Splitter omitEmptyStrings(final boolean omitEmptyStrings) {
        this.omitEmptyStrings = omitEmptyStrings;

        return this;
    }

    /**
     * Configures this Splitter to omit empty strings from the results.
     * Empty strings can occur when there are consecutive delimiters or when
     * delimiters appear at the beginning or end of the input.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> result = Splitter.with(",")
     *     .omitEmptyStrings()
     *     .split("a,,b,");
     * // Returns ["a", "b"] instead of ["a", "", "b", ""]
     * }</pre>
     *
     * @return this Splitter instance for method chaining.
     * @see #trimResults()
     * @see #stripResults()
     */
    public Splitter omitEmptyStrings() {
        omitEmptyStrings = true;

        return this;
    }

    /**
     * Enables or disables trimming of the space character {@code U+0020} around each field.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Splitter.with(",").trim(true).split("a , b , c");   // returns ["a", "b", "c"]
     * Splitter.with(",").trim(false).split("a , b , c");  // returns ["a ", " b ", " c"]
     * }</pre>
     *
     * @param trim {@code true} selects trimming and disables stripping.
     *        {@code false} disables trimming and leaves the stripping setting unchanged.
     * @return this Splitter instance for method chaining.
     * @see #trimResults()
     * @see #stripResults()
     */
    public Splitter trim(final boolean trim) {
        if (trim) {
            substringFunc = trimSubstringFunc;
        } else if (substringFunc == trimSubstringFunc) {
            substringFunc = defaultSubstringFunc;
        }

        return this;
    }

    /**
     * Configures this Splitter to trim leading and trailing spaces from each
     * resulting substring. Only space characters (not all whitespace) are trimmed.
     * To recognize other leading and trailing whitespace characters, use {@link #stripResults()}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> result = Splitter.with(",")
     *     .trimResults()
     *     .split("a , b , c");
     * // Returns ["a", "b", "c"] instead of ["a ", " b ", " c"]
     * }</pre>
     *
     * <p>Tabs, carriage returns and line feeds are preserved.
     * Use {@link #stripResults()} to remove them as well.</p>
     * <pre>{@code
     * Splitter.with(',').trimResults().split("a\t, b");   // returns ["a\t", "b"] -- the tab survives
     * Splitter.with(',').stripResults().split("a\t, b");  // returns ["a", "b"]
     * }</pre>
     *
     * <p>Trimming and stripping are mutually exclusive: this method switches the splitter to trim mode,
     * turning {@link #stripResults() strip mode} off. The last of the two called wins, matching
     * {@link Joiner#trimBeforeAppend()} / {@link Joiner#stripBeforeAppend()}.</p>
     *
     * @return this Splitter instance for method chaining.
     * @see #stripResults()
     * @see #omitEmptyStrings()
     * @see Joiner#trimBeforeAppend()
     */
    public Splitter trimResults() {
        return trim(true);
    }

    /**
     * Configures this Splitter to remove leading and trailing whitespace characters
     * from each resulting substring when the specified parameter is {@code true}. Whitespace
     * is identified by {@link Character#isWhitespace(char)}, including spaces, tabs, and newlines.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Splitter.with(",").strip(true).split("a\t,\nb ,\tc");  // returns ["a", "b", "c"]
     * Splitter.with(",").strip(false).split("a\t, b ,c");    // returns ["a\t", " b ", "c"]
     * }</pre>
     *
     * @param strip {@code true} selects stripping and disables trimming.
     *        {@code false} disables stripping and leaves the trimming setting unchanged.
     * @return this Splitter instance for method chaining.
     * @see Character#isWhitespace(char)
     * @see #stripResults()
     * @see #trimResults()
     */
    public Splitter strip(final boolean strip) {
        if (strip) {
            substringFunc = stripSubstringFunc;
        } else if (substringFunc == stripSubstringFunc) {
            substringFunc = defaultSubstringFunc;
        }

        return this;
    }

    /**
     * Configures this Splitter to remove leading and trailing whitespace characters
     * from each resulting substring. Whitespace is identified by
     * {@link Character#isWhitespace(char)}, including spaces, tabs, and newlines.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> result = Splitter.with(",")
     *     .stripResults()
     *     .split("a\t,\nb\t,\tc");
     * // Returns ["a", "b", "c"] with surrounding whitespace removed
     * }</pre>
     *
     * <p>Note that {@link Character#isWhitespace(char)} does <i>not</i> treat the non-breaking space
     * {@code U+00A0} as whitespace, so a value wrapped in non-breaking spaces is left untouched. To
     * <i>split on</i> Unicode whitespace instead, pass {@link #WHITE_SPACE_PATTERN} to {@link #with(Pattern)}.</p>
     *
     * <p>Trimming and stripping are mutually exclusive: this method switches the splitter to strip mode,
     * turning {@link #trimResults() trim mode} off. The last of the two called wins, matching
     * {@link Joiner#stripBeforeAppend()} / {@link Joiner#trimBeforeAppend()}.</p>
     *
     * @return this Splitter instance for method chaining.
     * @see #trimResults()
     * @see #omitEmptyStrings()
     * @see Character#isWhitespace(char)
     * @see Joiner#stripBeforeAppend()
     */
    public Splitter stripResults() {
        return strip(true);
    }

    /**
     * Configures this Splitter to limit the maximum number of substrings to return when splitting.
     * If the limit is reached, the remainder of the input string will be included in the last
     * substring, without further splitting.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> result = Splitter.with(",")
     *     .limit(2)
     *     .split("a,b,c,d");
     * // Returns ["a", "b,c,d"]
     * }</pre>
     *
     * <p>With {@link #omitEmptyStrings()}, only fields that remain nonempty after trimming
     * or stripping count toward the limit. The last field starts at the next retained token
     * and includes all following delimiters and empty fields. The chosen whitespace policy
     * still applies to the outside of that field.</p>
     * <pre>{@code
     * Splitter.with(",").omitEmptyStrings().limit(2).split(",,a,b,c");  // returns ["a", "b,c"]
     * Splitter.with(",").omitEmptyStrings().limit(2).split("a,,,b,c");  // returns ["a", "b,c"]
     * Splitter.with(",").omitEmptyStrings().limit(2).split("a,b,,c");   // returns ["a", "b,,c"]
     * Splitter.with(",").omitEmptyStrings().limit(1).split(",");        // returns []
     * ",,a,b,c".split(",", 2);                                          // returns ["", ",a,b,c"]
     * }</pre>
     *
     * <p>By default even empty fields count toward the limit.</p>
     * <pre>{@code
     * Splitter.with(",").limit(2).split(",,a,b,c");                      // returns ["", ",a,b,c"]
     * }</pre>
     *
     * @param limit the maximum number of substrings to return; must be positive.
     * @return this Splitter instance for method chaining.
     * @throws IllegalArgumentException if the provided limit is not a positive integer.
     * @see #split(CharSequence)
     * @see #omitEmptyStrings()
     */
    public Splitter limit(final int limit) throws IllegalArgumentException {
        N.checkArgPositive(limit, cs.limit);

        this.limit = limit;

        return this;
    }

    /**
     * Returns the split fields in encounter order. A {@code null} source yields no fields.
     * An empty source yields one empty field unless {@link #omitEmptyStrings()} is enabled.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> parts = Splitter.with(",").split("a,b,c");
     * // Returns ["a", "b", "c"]
     *
     * Splitter.with(",").split((CharSequence) null);    // returns [] (size 0)
     * Splitter.with(",").split("");                     // returns [""] (size 1)
     * Splitter.with(",").omitEmptyStrings().split("");  // returns [] (size 0)
     * }</pre>
     *
     * @param source the CharSequence to split; may be {@code null}.
     * @return a new, mutable {@link ArrayList} containing the retained fields
     * @see #splitToCollection(CharSequence, Supplier)
     * @see #split(CharSequence, Function)
     * @see #split(CharSequence, Class)
     * @see #splitToArray(CharSequence)
     * @see #splitInto(CharSequence, Collection)
     * @see #splitToStream(CharSequence)
     */
    public List<String> split(final CharSequence source) {
        if (source == null) {
            return new ArrayList<>();
        }

        final List<String> result = new ArrayList<>();

        splitInto(source, result);

        return result;
    }

    /**
     * Splits the specified CharSequence using this Splitter's configuration and
     * converts each resulting substring to the specified target type using the
     * type system's valueOf method. This is useful for parsing strings into
     * primitive wrappers, enums, or other types with standard string conversion.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> numbers = Splitter.with(",").split("10,20,30", Integer.class);
     * // Returns [10, 20, 30]
     *
     * List<BigDecimal> amounts = Splitter.with(";").split("1.5;2.75;3.25", BigDecimal.class);
     * // Returns [1.5, 2.75, 3.25]
     * }</pre>
     *
     * <p><b>Empty tokens.</b> An empty token is converted by the selected target type's {@code valueOf} method.
     * String targets preserve {@code ""}; boxed numeric targets such as Integer yield {@code null}, while
     * primitive numeric targets yield zero. Other target types follow their own conversion rules. An empty {@code source} is
     * itself one empty token (see {@link #split(CharSequence)}), so splitting {@code ""} yields one element, not
     * none. Configure {@link #omitEmptyStrings()} to drop empty tokens instead of converting them:</p>
     * <pre>{@code
     * Splitter.with(",").split("1,,3", Integer.class);                     // returns [1, null, 3]
     * Splitter.with(",").split("", Integer.class);                         // returns [null]  (size 1)
     * Splitter.with(",").omitEmptyStrings().split("1,,3", Integer.class);  // returns [1, 3]
     * }</pre>
     *
     * @param <T> the target type for conversion.
     * @param source the CharSequence to split; may be {@code null}.
     * @param targetType the Class representing the type to convert each substring to, not {@code null}.
     * @return a new List containing the converted results.
     * @throws IllegalArgumentException if targetType is {@code null}.
     * @throws RuntimeException if resolving the requested conversion type or converting a split token fails
     * @see #split(CharSequence, Type)
     * @see #splitToCollection(CharSequence, Class, Supplier)
     * @see #splitToArray(CharSequence, Class)
     */
    public <T> List<T> split(final CharSequence source, final Class<? extends T> targetType) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(targetType, cs.targetType);

        final Type<T> type = Type.of(targetType);

        return split(source, type);
    }

    /**
     * Splits the specified CharSequence using this Splitter's configuration and
     * converts each resulting substring to the specified target type using the
     * provided Type instance for conversion. This method is useful when working
     * with the type system directly or when Class objects are insufficient (e.g.,
     * for generic types).
     *
     * <p>The Type instance provides more fine-grained control over the conversion
     * process compared to using Class objects.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Split and convert to List<Integer> using Type
     * Type<Integer> intType = N.typeOf(Integer.class);
     * List<Integer> numbers = Splitter.with(",").split("1,2,3", intType);
     * // Returns [1, 2, 3]
     * }</pre>
     *
     * <p><b>Empty tokens.</b> An empty token is converted by the selected target type's {@code valueOf} method.
     * String targets preserve {@code ""}; boxed numeric targets such as Integer yield {@code null}, while
     * primitive numeric targets yield zero. Other target types follow their own conversion rules. An empty {@code source} is
     * itself one empty token (see {@link #split(CharSequence)}), so splitting {@code ""} yields one element, not
     * none. Configure {@link #omitEmptyStrings()} to drop empty tokens instead of converting them:</p>
     * <pre>{@code
     * Type<Integer> intType = Type.of(Integer.class);
     * Splitter.with(",").split("1,,3", intType);                     // returns [1, null, 3]
     * Splitter.with(",").split("", intType);                         // returns [null]  (size 1)
     * Splitter.with(",").omitEmptyStrings().split("1,,3", intType);  // returns [1, 3]
     * }</pre>
     *
     * @param <T> the target type for conversion.
     * @param source the CharSequence to split; may be {@code null}.
     * @param targetType the Type instance used for converting strings to the target type.
     * @return a new List containing the converted results.
     * @throws IllegalArgumentException if targetType is {@code null}.
     * @throws RuntimeException if converting a split token fails
     * @see #split(CharSequence, Class)
     * @see #splitToCollection(CharSequence, Type, Supplier)
     */
    public <T> List<T> split(final CharSequence source, final Type<? extends T> targetType) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(targetType, cs.targetType);

        if (source == null) {
            return new ArrayList<>();
        }

        final List<T> result = new ArrayList<>();

        splitInto(source, targetType, result);

        return result;
    }

    /**
     * Splits the specified CharSequence using this Splitter's configuration and
     * applies the provided mapping function to each resulting substring. This allows
     * transformation of split strings into a different type in a single operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> numbers = Splitter.with(",").split("1,2,3", Integer::parseInt);
     * // Returns [1, 2, 3]
     * }</pre>
     *
     * @param <T> the type of elements in the result list.
     * @param source the CharSequence to split; may be {@code null}.
     * @param mapper a function to apply to each split string.
     * @return a new List containing the mapped results.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     * @see #split(CharSequence)
     * @see #split(CharSequence, Class)
     * @see #splitThenApply(CharSequence, Function)
     */
    public <T> List<T> split(final CharSequence source, final Function<? super String, ? extends T> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        final ObjIterator<String> iter = iterate(source);
        final List<T> result = new ArrayList<>();

        while (iter.hasNext()) {
            result.add(mapper.apply(iter.next()));
        }

        return result;
    }

    /**
     * Splits the specified CharSequence using this Splitter's configuration and
     * returns the results in a Collection created by the provided supplier. This
     * method allows control over the type of collection used to store the results.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * LinkedHashSet<String> uniqueParts = Splitter.with(",").splitToCollection("a,b,a,c", LinkedHashSet::new);
     * // Returns a LinkedHashSet containing ["a", "b", "c"]
     * }</pre>
     *
     * @param <C> the type of Collection to return.
     * @param source the CharSequence to split; may be {@code null}.
     * @param supplier a Supplier that creates a new Collection instance to hold the results.
     * @return the Collection created by the supplier, populated with the split results.
     * @throws IllegalArgumentException if {@code supplier} is {@code null}.
     * @throws NullPointerException if {@code supplier} returns {@code null}.
     * @throws UnsupportedOperationException if the supplied Collection rejects insertion and at least one
     *         element is produced.
     * @see #split(CharSequence)
     * @see #splitToCollection(CharSequence, Class, Supplier)
     */
    public <C extends Collection<String>> C splitToCollection(final CharSequence source, final Supplier<? extends C> supplier)
            throws IllegalArgumentException, NullPointerException, UnsupportedOperationException {
        N.checkArgNotNull(supplier, cs.supplier);

        final C result = N.requireNonNull(supplier.get(), "The Supplier must not return null");

        splitInto(source, result);

        return result;
    }

    /**
     * Splits the specified CharSequence using this Splitter's configuration,
     * converts each resulting substring to the specified target type, and returns
     * the results in a Collection created by the provided supplier. This provides
     * control over both the conversion type and the collection type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Set<Integer> uniqueNumbers = Splitter.with(",").splitToCollection("1,2,1,3", Integer.class, HashSet::new);
     * // Returns a HashSet containing {1, 2, 3}
     * }</pre>
     *
     * @param <T> the target type for conversion.
     * @param <C> the type of Collection to return.
     * @param source the CharSequence to split; may be {@code null}.
     * @param targetType the Class representing the type to convert each substring to.
     * @param supplier a Supplier that creates a new Collection instance to hold the results.
     * @return the Collection created by the supplier, populated with the converted results.
     * @throws IllegalArgumentException if targetType is {@code null}, or if {@code supplier} is {@code null}.
     * @throws RuntimeException if resolving the requested conversion type or converting a split token fails
     * @throws NullPointerException if {@code supplier} returns {@code null}, or a converted element is {@code null} and
     *         the destination rejects it
     * @throws ClassCastException if a converted element has a type that the destination cannot accept or compare
     * @throws UnsupportedOperationException if the supplied Collection rejects insertion and at least one
     *         element is produced.
     */
    public <T, C extends Collection<T>> C splitToCollection(final CharSequence source, final Class<? extends T> targetType,
            final Supplier<? extends C> supplier)
            throws IllegalArgumentException, RuntimeException, NullPointerException, ClassCastException, UnsupportedOperationException {
        N.checkArgNotNull(targetType, cs.targetType);
        N.checkArgNotNull(supplier, cs.supplier);

        final C result = N.requireNonNull(supplier.get(), "The Supplier must not return null");

        splitInto(source, targetType, result);

        return result;
    }

    /**
     * Splits the specified CharSequence using this Splitter's configuration,
     * converts each resulting substring to the specified target type using the
     * provided Type instance, and returns the results in a Collection created
     * by the provided supplier. This method provides maximum flexibility by
     * allowing control over both the Type-based conversion and the collection type.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Split into a TreeSet of Integers using Type
     * Type<Integer> intType = N.typeOf(Integer.class);
     * TreeSet<Integer> uniqueNumbers = Splitter.with(",").splitToCollection("3,1,2,1,3", intType, TreeSet::new);
     * // Returns sorted unique values: [1, 2, 3]
     * }</pre>
     *
     * @param <T> the target type for conversion.
     * @param <C> the type of Collection to return.
     * @param source the CharSequence to split; may be {@code null}.
     * @param targetType the Type instance used for converting strings to the target type.
     * @param supplier a Supplier that creates a new Collection instance to hold the results.
     * @return the Collection created by the supplier, populated with the converted results.
     * @throws IllegalArgumentException if targetType is {@code null}, or if {@code supplier} is {@code null}.
     * @throws RuntimeException if converting a split token fails
     * @throws NullPointerException if {@code supplier} returns {@code null}, or a converted element is {@code null} and
     *         the destination rejects it
     * @throws ClassCastException if a converted element has a type that the destination cannot accept or compare
     * @throws UnsupportedOperationException if the supplied Collection rejects insertion and at least one
     *         element is produced.
     */
    public <T, C extends Collection<T>> C splitToCollection(final CharSequence source, final Type<? extends T> targetType, final Supplier<? extends C> supplier)
            throws IllegalArgumentException, RuntimeException, NullPointerException, ClassCastException, UnsupportedOperationException {
        N.checkArgNotNull(targetType, cs.targetType);
        N.checkArgNotNull(supplier, cs.supplier);

        final C result = N.requireNonNull(supplier.get(), "The Supplier must not return null");

        splitInto(source, targetType, result);

        return result;
    }

    /**
     * Splits the specified CharSequence using this Splitter's configuration and
     * adds the resulting substrings to the provided output collection. This method
     * is useful when you want to append split results to an existing collection
     * rather than creating a new one.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> allParts = new ArrayList<>();
     * Splitter.with(",").splitInto("a,b", allParts);
     * Splitter.with(";").splitInto("c;d", allParts);
     * // allParts now contains ["a", "b", "c", "d"]
     * }</pre>
     *
     * @param source the CharSequence to split; may be {@code null}.
     * @param output the Collection to add the split results to, not {@code null}.
     * @throws IllegalArgumentException if output is {@code null}.
     * @throws UnsupportedOperationException if {@code output} rejects insertion (for example an immutable or
     *         fixed-size collection) and at least one element is produced.
     * @see #split(CharSequence)
     * @see #splitToCollection(CharSequence, Supplier)
     */
    public void splitInto(final CharSequence source, final Collection<String> output) throws IllegalArgumentException, UnsupportedOperationException {
        N.checkArgNotNull(output, cs.output);

        final ObjIterator<String> iter = iterate(source);

        while (iter.hasNext()) {
            output.add(iter.next());
        }
    }

    /**
     * Splits the specified CharSequence using this Splitter's configuration,
     * converts each resulting substring to the specified target type, and adds
     * the converted values to the provided output collection. This method is
     * useful for appending parsed values to an existing collection.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Integer> numbers = new ArrayList<>();
     * Splitter.with(",").splitInto("1,2,3", Integer.class, numbers);
     * Splitter.with(";").splitInto("4;5;6", Integer.class, numbers);
     * // numbers now contains [1, 2, 3, 4, 5, 6]
     * }</pre>
     *
     * @param <T> the target type for conversion.
     * @param source the CharSequence to split; may be {@code null}.
     * @param targetType the Class representing the type to convert each substring to.
     * @param output the Collection to add the converted results to.
     * @throws IllegalArgumentException if targetType or output is {@code null}.
     * @throws RuntimeException if resolving the requested conversion type or converting a split token fails
     * @throws NullPointerException if a converted element is {@code null} and the destination rejects it
     * @throws ClassCastException if a converted element has a type that the destination cannot accept or compare
     * @throws UnsupportedOperationException if {@code output} rejects insertion and at least one element is
     *         produced.
     */
    public <T> void splitInto(final CharSequence source, final Class<? extends T> targetType, final Collection<T> output)
            throws IllegalArgumentException, RuntimeException, NullPointerException, ClassCastException, UnsupportedOperationException {
        N.checkArgNotNull(targetType, cs.targetType);
        N.checkArgNotNull(output, cs.output);

        final Type<T> type = Type.of(targetType);

        splitInto(source, type, output);
    }

    /**
     * Splits the specified CharSequence using this Splitter's configuration,
     * converts each resulting substring to the specified target type using the
     * provided Type instance, and adds the converted values to the provided
     * output collection. This method provides Type-based conversion for appending
     * to existing collections.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<Double> results = new ArrayList<>();
     * Type<Double> doubleType = N.typeOf(Double.class);
     * Splitter.with(",").splitInto("1.5,2.7,3.9", doubleType, results);
     * // results now contains [1.5, 2.7, 3.9]
     * }</pre>
     *
     * @param <T> the target type for conversion.
     * @param source the CharSequence to split; may be {@code null}.
     * @param targetType the Type instance used for converting strings to the target type.
     * @param output the Collection to add the converted results to.
     * @throws IllegalArgumentException if targetType or output is {@code null}.
     * @throws RuntimeException if converting a split token fails
     * @throws NullPointerException if a converted element is {@code null} and the destination rejects it
     * @throws ClassCastException if a converted element has a type that the destination cannot accept or compare
     * @throws UnsupportedOperationException if {@code output} rejects insertion and at least one element is
     *         produced.
     */
    public <T> void splitInto(final CharSequence source, final Type<? extends T> targetType, final Collection<T> output)
            throws IllegalArgumentException, RuntimeException, NullPointerException, ClassCastException, UnsupportedOperationException {
        N.checkArgNotNull(targetType, cs.targetType);
        N.checkArgNotNull(output, cs.output);

        final ObjIterator<String> iter = iterate(source);

        while (iter.hasNext()) {
            output.add(targetType.valueOf(iter.next()));
        }
    }

    /**
     * Splits the specified CharSequence using this Splitter's configuration and
     * populates the provided String array with the results. If the array is larger
     * than the number of split results, remaining elements are left unchanged.
     * If the array is smaller than the number of split results, only the first
     * array.length results are stored. This method is useful when you want to
     * reuse an existing array or have pre-allocated storage.
     *
     * <p>An empty {@code output} array is accepted and stores nothing, which is the zero case of "store only
     * the first {@code output.length} results".</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] parts = new String[3];
     * Splitter.with(",").splitInto("a,b,c,d", parts);
     * // parts now contains ["a", "b", "c"] (4th element "d" is not stored)
     *
     * Splitter.with(",").splitInto("a,b", new String[0]);   // no-op
     * }</pre>
     *
     * <p><b>Slots beyond the result count keep their previous contents</b>, and this method reports no count,
     * so a reused array can leave stale elements in place. Clear the array first, or use
     * {@link #splitToArray(CharSequence)} when the number of results is not known in advance.</p>
     *
     * @param source the CharSequence to split; may be {@code null}.
     * @param output the String array to populate with split results, not {@code null}; an empty array is a no-op.
     * @throws IllegalArgumentException if output is {@code null}.
     * @see #splitToArray(CharSequence)
     * @see #splitInto(CharSequence, Collection)
     */
    public void splitInto(final CharSequence source, final String[] output) throws IllegalArgumentException {
        N.checkArgNotNull(output, cs.output);

        if (output.length == 0) {
            return;
        }

        final ObjIterator<String> iter = iterate(source);

        for (int i = 0, len = output.length; i < len && iter.hasNext(); i++) {
            output[i] = iter.next();
        }
    }

    /**
     * Splits the specified CharSequence using this Splitter's configuration and
     * returns the results as an ImmutableList. The returned list cannot be modified,
     * providing a safe, read-only view of the split results.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableList<String> parts = Splitter.with(",").splitToImmutableList("a,b,c");
     * // Returns an immutable list ["a", "b", "c"]
     * }</pre>
     *
     * @param source the CharSequence to split; may be {@code null}.
     * @return an ImmutableList containing the split results.
     * @see #split(CharSequence)
     * @see #splitToImmutableList(CharSequence, Class)
     */
    public ImmutableList<String> splitToImmutableList(final CharSequence source) {
        if (source == null) {
            return ImmutableList.empty();
        }

        return ImmutableList.wrap(split(source));
    }

    /**
     * Splits the specified CharSequence using this Splitter's configuration,
     * converts each resulting substring to the specified target type, and returns
     * the results as an ImmutableList. The returned list cannot be modified,
     * providing a safe, read-only view of the converted results.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * ImmutableList<Integer> numbers = Splitter.with(",")
     *     .splitToImmutableList("1,2,3", Integer.class);
     * // Returns an immutable list [1, 2, 3]
     * }</pre>
     *
     * @param <T> the target type for conversion.
     * @param source the CharSequence to split; may be {@code null}.
     * @param targetType the Class representing the type to convert each substring to, not {@code null}.
     * @return an ImmutableList containing the converted results.
     * @throws IllegalArgumentException if targetType is {@code null}.
     * @throws RuntimeException if resolving the requested conversion type or converting a split token fails
     * @see #splitToImmutableList(CharSequence)
     * @see #split(CharSequence, Class)
     */
    public <T> ImmutableList<T> splitToImmutableList(final CharSequence source, final Class<? extends T> targetType)
            throws IllegalArgumentException, RuntimeException {
        return ImmutableList.wrap(split(source, targetType));
    }

    /**
     * Splits the specified CharSequence using this Splitter's configuration and
     * returns the results as a String array. This is useful when an array is
     * preferred over a List.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] parts = Splitter.with(",").splitToArray("a,b,c");
     * // Returns ["a", "b", "c"]
     * }</pre>
     *
     * @param source the CharSequence to split; may be {@code null}.
     * @return a String array containing the split results; returns an empty array if source is {@code null}.
     * @see #split(CharSequence)
     * @see #splitToArray(CharSequence, Function)
     * @see #splitToArray(CharSequence, Class)
     * @see #splitInto(CharSequence, String[])
     */
    public String[] splitToArray(final CharSequence source) {
        return collectStrings(source, null);
    }

    /**
     * Splits the specified CharSequence using this Splitter's configuration,
     * applies the provided mapping function to each resulting substring, and
     * returns the results as a String array. This combines splitting, mapping,
     * and array conversion in a single operation.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] upper = Splitter.with(",")
     *     .splitToArray("a,b,c", String::toUpperCase);
     * // Returns ["A", "B", "C"]
     * }</pre>
     *
     * @param source the CharSequence to split; may be {@code null}.
     * @param mapper a function to apply to each split string.
     * @return a String array containing the mapped results.
     * @throws IllegalArgumentException if {@code mapper} is {@code null}.
     */
    public String[] splitToArray(final CharSequence source, final Function<? super String, ? extends String> mapper) throws IllegalArgumentException {
        N.checkArgNotNull(mapper, cs.mapper);

        return collectStrings(source, mapper);
    }

    private String[] collectStrings(final CharSequence source, final Function<? super String, ? extends String> mapper) {
        if (source == null) {
            return N.EMPTY_STRING_ARRAY;
        }

        // Delay allocating a work array for the common cases with at most three fields.
        // Test the raw token for exhaustion since the mapper itself can return null.
        final int max = limit;
        final SplitIterator fields = new SplitIterator(source, this);
        String token = fields.pollNext();
        if (token == null) {
            return N.EMPTY_STRING_ARRAY;
        }

        final String first = mapper == null ? token : mapper.apply(token);
        token = fields.pollNext();
        if (token == null) {
            return new String[] { first };
        }

        final String second = mapper == null ? token : mapper.apply(token);
        token = fields.pollNext();
        if (token == null) {
            return new String[] { first, second };
        }

        final String third = mapper == null ? token : mapper.apply(token);
        token = fields.pollNext();
        if (token == null) {
            return new String[] { first, second, third };
        }

        String[] result = new String[Math.min(max, 10)];
        result[0] = first;
        result[1] = second;
        result[2] = third;
        int size = 3;
        do {
            if (size == result.length) {
                result = Arrays.copyOf(result, (int) Math.min(max, (long) size + (size >> 1)));
            }

            result[size++] = mapper == null ? token : mapper.apply(token);
        } while ((token = fields.pollNext()) != null);

        return size == result.length ? result : Arrays.copyOf(result, size);
    }

    /**
     * Converts the fields to the component type of {@code arrayType}. For {@code String[]}
     * and {@code Object[]} the elements are the split strings. Other component types use
     * their registered {@link Type} conversion.
     *
     * <p>For these conversions a {@link String} can be scanned twice, first to size the
     * result and then to convert each field without holding every token in memory.
     * Other {@link CharSequence} implementations are split once before conversion.</p>
     *
     * <p>For a multidimensional array each field is converted independently to a nested array.
     * For example, {@code String[][].class} turns {@code "a,b"} into {@code [["a"], ["b"]]}.
     * A nested element type that rejects the token propagates its conversion failure.</p>
     *
     * <p>An empty numeric field converts to zero for a primitive component or {@code null}
     * for its boxed type. Enable {@link #omitEmptyStrings()} to skip empty fields.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Integer[] numbers = Splitter.with(",").splitToArray("1,2,3", Integer[].class);
     * // Returns [1, 2, 3]
     *
     * Splitter.with(",").splitToArray("a,b", String[][].class);   // returns [["a"], ["b"]]
     *
     * int[] primitives = Splitter.with(";").splitToArray("10;20;30", int[].class);
     * // Returns [10, 20, 30]
     *
     * Splitter.with(",").splitToArray("1,,3", int[].class);      // returns [1, 0, 3]
     * Splitter.with(",").splitToArray("1,,3", Integer[].class);  // returns [1, null, 3]
     * }</pre>
     *
     * @param <T> the array type.
     * @param source the CharSequence to split; may be {@code null}.
     * @param arrayType the Class object representing the desired array type.
     * @return an array of the specified type containing the split and converted results.
     * @throws IllegalArgumentException if arrayType is {@code null} or not an array type.
     * @throws RuntimeException if resolving the requested conversion type or converting a split token fails
     */
    @SuppressWarnings("unchecked")
    public <T> T splitToArray(final CharSequence source, final Class<T> arrayType) throws IllegalArgumentException, RuntimeException {
        N.checkArgNotNull(arrayType, cs.arrayType);

        final Class<?> eleCls = arrayType.getComponentType();

        N.checkArgument(eleCls != null, "'arrayType' must be an array type, but got: %s", arrayType);

        if (eleCls == String.class) {
            return (T) splitToArray(source);
        }

        if (eleCls == Object.class) {
            final List<String> fields = split(source);
            return (T) (fields.isEmpty() ? N.EMPTY_OBJECT_ARRAY : fields.toArray());
        }

        final int size;
        final Iterator<String> fields;
        if (source instanceof String text) {
            // The source is immutable, so the result can be sized without keeping a
            // second list of all the tokens alive throughout conversion.
            size = N.checkedResultSize(new SplitIterator(text, this).count());
            fields = new SplitIterator(text, this);
        } else {
            // A user-supplied CharSequence may have observable reads. Preserve a
            // single traversal and complete it before calling a custom Type.
            final List<String> values = split(source);
            size = values.size();
            fields = values.iterator();
        }

        final Type<?> eleType = Type.of(eleCls);
        final Object result = N.newArray(eleCls, size);
        if (eleCls.isPrimitive()) {
            fillPrimitiveArray(result, eleCls, eleType, size, fields);
        } else {
            final Object[] values = (Object[]) result;
            for (int i = 0; i < size; i++) {
                values[i] = eleType.valueOf(fields.next());
            }
        }

        return (T) result;
    }

    /**
     * Populates a primitive array by dispatching once on its component type outside the conversion loop,
     * falling back to {@link Array#set(Object, int, Object)} only if a custom {@link Type} returns an unexpected
     * or {@code null} value so widening and exception behavior remain unchanged.
     */
    private static void fillPrimitiveArray(final Object array, final Class<?> eleCls, final Type<?> eleType, final int len, final Iterator<String> fields) {
        if (eleCls == int.class) {
            final int[] ints = (int[]) array;
            for (int i = 0; i < len; i++) {
                final Object val = eleType.valueOf(fields.next());
                if (val instanceof final Integer v) {
                    ints[i] = v;
                } else {
                    Array.set(ints, i, val);
                }
            }
        } else if (eleCls == long.class) {
            final long[] longs = (long[]) array;
            for (int i = 0; i < len; i++) {
                final Object val = eleType.valueOf(fields.next());
                if (val instanceof final Long v) {
                    longs[i] = v;
                } else {
                    Array.set(longs, i, val);
                }
            }
        } else if (eleCls == double.class) {
            final double[] doubles = (double[]) array;
            for (int i = 0; i < len; i++) {
                final Object val = eleType.valueOf(fields.next());
                if (val instanceof final Double v) {
                    doubles[i] = v;
                } else {
                    Array.set(doubles, i, val);
                }
            }
        } else if (eleCls == boolean.class) {
            final boolean[] booleans = (boolean[]) array;
            for (int i = 0; i < len; i++) {
                final Object val = eleType.valueOf(fields.next());
                if (val instanceof final Boolean v) {
                    booleans[i] = v;
                } else {
                    Array.set(booleans, i, val);
                }
            }
        } else if (eleCls == float.class) {
            final float[] floats = (float[]) array;
            for (int i = 0; i < len; i++) {
                final Object val = eleType.valueOf(fields.next());
                if (val instanceof final Float v) {
                    floats[i] = v;
                } else {
                    Array.set(floats, i, val);
                }
            }
        } else if (eleCls == char.class) {
            final char[] chars = (char[]) array;
            for (int i = 0; i < len; i++) {
                final Object val = eleType.valueOf(fields.next());
                if (val instanceof final Character v) {
                    chars[i] = v;
                } else {
                    Array.set(chars, i, val);
                }
            }
        } else if (eleCls == byte.class) {
            final byte[] bytes = (byte[]) array;
            for (int i = 0; i < len; i++) {
                final Object val = eleType.valueOf(fields.next());
                if (val instanceof final Byte v) {
                    bytes[i] = v;
                } else {
                    Array.set(bytes, i, val);
                }
            }
        } else {
            final short[] shorts = (short[]) array;
            for (int i = 0; i < len; i++) {
                final Object val = eleType.valueOf(fields.next());
                if (val instanceof final Short v) {
                    shorts[i] = v;
                } else {
                    Array.set(shorts, i, val);
                }
            }
        }
    }

    /**
     * Produces fields on demand using the settings in effect when this method is called.
     * The stream releases its source when exhausted or closed. Keep a mutable source
     * unchanged during traversal. A source that tries to advance the same iterator while
     * a field is being read receives an {@link IllegalStateException}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * long count = Splitter.with(",")
     *     .splitToStream("a,b,c,d,e")
     *     .filter(s -> s.length() > 0)
     *     .count();
     * // Returns 5
     * }</pre>
     *
     * @param source the CharSequence to split; may be {@code null}.
     * @return a Stream containing the split results; returns an empty stream if source is {@code null}.
     * @see #split(CharSequence)
     * @see #splitThenForEach(CharSequence, Consumer)
     */
    public Stream<String> splitToStream(final CharSequence source) {
        if (source == null) {
            return Stream.empty();
        }

        final SplitIterator fields = new SplitIterator(source, this);
        return Stream.of(fields).onClose(fields::closeResource);
    }

    /**
     * Splits the specified CharSequence using this Splitter's configuration and
     * applies the provided function to the resulting list of strings. This is
     * useful for transforming or aggregating the split results in a single operation,
     * combining the split and transformation steps.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String joined = Splitter.with(",")
     *     .splitThenApply("a,b,c", list -> String.join("-", list));
     * // Returns "a-b-c"
     *
     * int sum = Splitter.with(";")
     *     .splitThenApply("1;2;3", list -> list.stream()
     *         .mapToInt(Integer::parseInt)
     *         .sum());
     * // Returns 6
     * }</pre>
     *
     * @param <R> the type of the result.
     * @param source the CharSequence to split; may be {@code null}.
     * @param converter a function that transforms the list of split strings into a result.
     * @return the result of applying the converter function to the split results.
     * @throws IllegalArgumentException if {@code converter} is {@code null}.
     * @see #split(CharSequence)
     * @see #splitThenAccept(CharSequence, Consumer)
     */
    public <R> R splitThenApply(final CharSequence source, final Function<? super List<String>, R> converter) throws IllegalArgumentException {
        N.checkArgNotNull(converter, cs.converter);

        return converter.apply(split(source));
    }

    /**
     * Splits the specified CharSequence using this Splitter's configuration and
     * passes the resulting list of strings to the provided consumer. This is
     * useful for performing side effects with the split results, such as logging
     * or validation operations.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Splitter.with(",").splitThenAccept("a,b,c", list -> {
     *     System.out.println("Split into " + list.size() + " parts");
     *     list.forEach(System.out::println);
     * });
     * }</pre>
     *
     * @param source the CharSequence to split; may be {@code null}.
     * @param consumer a consumer that processes the list of split strings.
     * @throws IllegalArgumentException if {@code consumer} is {@code null}.
     * @see #split(CharSequence)
     * @see #splitThenApply(CharSequence, Function)
     * @see #splitThenForEach(CharSequence, Consumer)
     */
    public void splitThenAccept(final CharSequence source, final Consumer<? super List<String>> consumer) throws IllegalArgumentException {
        N.checkArgNotNull(consumer, cs.consumer);

        consumer.accept(split(source));
    }

    /**
     * Splits the specified CharSequence using this Splitter's configuration and
     * applies the provided action to each resulting substring. This method processes
     * each substring as it is produced, without creating an intermediate collection,
     * making it memory-efficient for large inputs.
     *
     * <p>This call splits and processes the input before returning. The action is applied to each
     * substring as it is produced, without storing all results in memory.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Splitter.with(",").splitThenForEach("a,b,c", part -> {
     *     System.out.println("Processing: " + part);
     * });
     * // Prints each part as it's split
     * }</pre>
     *
     * @param source the CharSequence to split; may be {@code null}.
     * @param action the Consumer to apply to each resulting substring.
     * @throws IllegalArgumentException if {@code action} is {@code null}.
     * @see #splitToStream(CharSequence)
     * @see #splitThenAccept(CharSequence, Consumer)
     */
    @Beta
    public void splitThenForEach(final CharSequence source, final Consumer<? super String> action) throws IllegalArgumentException {
        N.checkArgNotNull(action, cs.action);

        iterate(source).forEachRemaining(action);
    }

    /** Uses the options in effect when the iterator is created. */
    ObjIterator<String> iterate(final CharSequence source) {
        return source == null ? ObjIterator.empty() : new SplitIterator(source, this);
    }

    /**
     * A specialized splitter for creating maps from strings. This class splits
     * strings into key-value pairs using two levels of delimiters: one for
     * separating entries and another for separating keys from values within
     * each entry.
     *
     * <p>The MapSplitter provides a fluent API for parsing delimited key-value
     * strings into Map objects, with support for various configuration options
     * such as trimming, stripping whitespace, and omitting empty entries.</p>
     *
     * <p>A new MapSplitter has the following defaults:</p>
     * <ul>
     *   <li>Empty entry strings are omitted &mdash; call {@link #omitEmptyStrings(boolean)
     *       omitEmptyStrings(false)} to keep them</li>
     *   <li>Each entry is split into at most two parts, so the <i>first</i> key-value delimiter
     *       separates the key from the value and any further occurrences stay inside the value</li>
     * </ul>
     *
     * <p>An entry that contains no key-value delimiter at all causes an
     * {@link IllegalArgumentException}. An entry whose key part is empty is accepted, producing an entry under
     * the empty-string key.</p>
     *
     * <p><b>Duplicate keys.</b> Every {@code split*} method that produces a {@code Map} inserts entries in
     * encounter order, so a later entry silently replaces an earlier one with an equal key &mdash;
     * last-one-wins. Two textually different keys can also collide once they are converted, because equality is
     * decided on the <i>converted</i> key. The {@code splitToStream}/{@code splitToEntryStream} methods do not
     * build a {@code Map} and therefore preserve every entry, duplicates included:</p>
     * <pre>{@code
     * MapSplitter.with(",", "=").split("a=1,a=2");                                // {a=2}
     * MapSplitter.with(",", "=").split("1=a,01=b", Integer.class, String.class);  // {1=b} -- keys collide
     * MapSplitter.with(",", "=").splitToStream("a=1,a=2").toList();               // [a=1, a=2]
     * MapSplitter.with(",", "=").split("=1");                                     // {""="1"}
     * }</pre>
     *
     * <p>A caller-supplied map controls key equality, ordering and acceptance of nulls.
     * {@link #splitInto(CharSequence, Map)} inserts each entry as it is parsed. If a later
     * entry fails, earlier insertions remain in the destination.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, String> map = MapSplitter.with(",", "=")
     *     .split("a=1,b=2,c=3");
     * // Returns {a=1, b=2, c=3}
     *
     * Map<Integer, String> typed = MapSplitter.with(";", ":")
     *     .trimResults()
     *     .split("1 : apple ; 2 : banana", Integer.class, String.class);
     * // Returns {1=apple, 2=banana}
     * }</pre>
     *
     */
    public static final class MapSplitter {

        private final Splitter entrySplitter;
        private final Strategy keyValueStrategy;

        private MapSplitter(final Splitter entrySplitter, final Splitter keyValueSplitter) {
            this.entrySplitter = entrySplitter.omitEmptyStrings();
            // Keys and values use the entry's whitespace policy. Only the first
            // key-value separator matters, so no second mutable configuration is needed.
            keyValueStrategy = keyValueSplitter.strategy;
        }

        /**
         * Returns a new MapSplitter instance configured with the default entry and key-value delimiters.
         * The default entry delimiter is ", " (comma followed by space) and the
         * default key-value delimiter is "=" (equals sign).
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Map<String, String> map = MapSplitter.withDefault().split("name=John, age=30, city=NYC");
         * // Returns {name=John, age=30, city=NYC}
         * }</pre>
         *
         * @return a new MapSplitter instance with default delimiters ", " and "=".
         * @see #with(CharSequence, CharSequence)
         * @see Joiner#withDefault()
         */
        @Beta
        public static MapSplitter withDefault() {
            return with(DEFAULT_DELIMITER, DEFAULT_KEY_VALUE_DELIMITER);
        }

        /**
         * Returns a new MapSplitter instance with the specified entry and key-value delimiters.
         * The entry delimiter separates different key-value pairs, while the
         * key-value delimiter separates keys from values within each pair.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Map<String, String> map = MapSplitter.with(",", "=").split("a=1,b=2,c=3");
         * // Returns {a=1, b=2, c=3}
         *
         * Map<String, String> config = MapSplitter.with(";", ":").split("host:localhost;port:8080");
         * // Returns {host=localhost, port=8080}
         * }</pre>
         *
         * @param entryDelimiter the delimiter that separates entries (key-value pairs), not {@code null} or empty.
         * @param keyValueDelimiter the delimiter that separates keys from values, not {@code null} or empty.
         * @return a new MapSplitter instance with the specified delimiters.
         * @throws IllegalArgumentException if either delimiter is {@code null} or empty.
         * @see #with(Pattern, Pattern)
         * @see #pattern(CharSequence, CharSequence)
         * @see Splitter#with(CharSequence)
         */
        public static MapSplitter with(final CharSequence entryDelimiter, final CharSequence keyValueDelimiter) throws IllegalArgumentException {
            // Validate in argument order so diagnostics identify the offending delimiter.
            return new MapSplitter(Splitter.with(N.checkArgNotEmpty(entryDelimiter, cs.entryDelimiter)),
                    Splitter.with(N.checkArgNotEmpty(keyValueDelimiter, cs.keyValueDelimiter)));
        }

        /**
         * Returns a new MapSplitter instance with the specified entry and key-value delimiter patterns.
         * The patterns are used as regular expressions for splitting.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Pattern comma = Pattern.compile("[,;]");
         * Pattern equals = Pattern.compile("[=:]");
         * Map<String, String> map = MapSplitter.with(comma, equals)
         *     .split("a=1,b:2;c=3");
         * // Returns {a=1, b=2, c=3}
         * }</pre>
         *
         * @param entryDelimiter the Pattern that separates entries (key-value pairs), not {@code null}.
         * @param keyValueDelimiter the Pattern that separates keys from values, not {@code null}.
         * @return a new MapSplitter instance with the specified pattern delimiters.
         * @throws IllegalArgumentException if either delimiter is {@code null}, or if either pattern matches the
         *         empty input string.
         * @see #with(CharSequence, CharSequence)
         * @see #pattern(CharSequence, CharSequence)
         * @see Splitter#with(Pattern)
         */
        public static MapSplitter with(final Pattern entryDelimiter, final Pattern keyValueDelimiter) throws IllegalArgumentException {
            return new MapSplitter(Splitter.with(N.checkArgNotNull(entryDelimiter, cs.entryDelimiter)),
                    Splitter.with(N.checkArgNotNull(keyValueDelimiter, cs.keyValueDelimiter)));
        }

        /**
         * Returns a new MapSplitter instance with the specified entry and key-value delimiter
         * regular expressions. The regular expressions are compiled into Patterns
         * and used for splitting.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Map<String, String> map = MapSplitter.pattern("[,;]", "[=:]")
         *     .split("a=1,b:2;c=3");
         * // Returns {a=1, b=2, c=3}
         * }</pre>
         *
         * @param entryDelimiterRegex the regular expression that separates entries, not {@code null} or empty.
         * @param keyValueDelimiterRegex the regular expression that separates keys from values, not {@code null} or empty.
         * @return a new MapSplitter instance with the compiled pattern delimiters.
         * @throws IllegalArgumentException if either regex is {@code null} or empty, or if either compiled pattern
         *         matches the empty input string.
         * @throws PatternSyntaxException if either delimiter regex is not a valid regular expression
         * @see #with(Pattern, Pattern)
         * @see #with(CharSequence, CharSequence)
         * @see Splitter#pattern(CharSequence)
         */
        public static MapSplitter pattern(final CharSequence entryDelimiterRegex, final CharSequence keyValueDelimiterRegex)
                throws IllegalArgumentException, PatternSyntaxException {
            return new MapSplitter(Splitter.pattern(N.checkArgNotEmpty(entryDelimiterRegex, cs.entryDelimiterRegex)),
                    Splitter.pattern(N.checkArgNotEmpty(keyValueDelimiterRegex, cs.keyValueDelimiterRegex)));
        }

        /**
         * Configures this MapSplitter to omit empty entry strings when the
         * specified parameter is {@code true}. This applies to the entry splitting phase.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * MapSplitter.with(",", "=").omitEmptyStrings(true).split("a=1,,b=2");  // returns {a=1, b=2}
         * }</pre>
         *
         * <p>Omitting empty entries is on by default for a {@code MapSplitter}, so
         * {@code omitEmptyStrings(false)} is the only way to turn it
         * off; {@link #omitEmptyStrings()} can only turn it back on.</p>
         *
         * @param omitEmptyStrings {@code true} to omit empty entry strings; {@code false} to keep them, in which
         *        case an empty entry — having no key-value delimiter — makes the split throw
         *        {@link IllegalArgumentException}.
         * @return this MapSplitter instance for method chaining.
         * @see #omitEmptyStrings()
         */
        public MapSplitter omitEmptyStrings(final boolean omitEmptyStrings) {
            entrySplitter.omitEmptyStrings(omitEmptyStrings);

            return this;
        }

        /**
         * Configures this MapSplitter to omit empty entry strings.
         * This applies to the entry splitting phase, filtering out entry
         * strings that are empty after splitting by the entry delimiter.
         *
         * <p>Omitting empty entries is already enabled when a MapSplitter is created, so calling
         * this method only restores the default after {@link #omitEmptyStrings(boolean)
         * omitEmptyStrings(false)} has turned it off.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Map<String, String> map = MapSplitter.with(",", "=")
         *     .omitEmptyStrings()
         *     .split("a=1,,b=2");
         * // Returns {a=1, b=2} (empty entry between commas is omitted)
         * }</pre>
         *
         * @return this MapSplitter instance for method chaining.
         * @see #trimResults()
         * @see #stripResults()
         */
        public MapSplitter omitEmptyStrings() {
            entrySplitter.omitEmptyStrings();

            return this;
        }

        /**
         * Configures this MapSplitter to trim spaces from both entries and
         * key-value pairs when the specified parameter is {@code true}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * MapSplitter.with(",", "=").trim(true).split("a = 1 , b = 2");  // returns {a=1, b=2}
         * }</pre>
         *
         * @param trim {@code true} selects trimming and disables stripping.
         *        {@code false} disables trimming and leaves the stripping setting unchanged.
         * @return this MapSplitter instance for method chaining.
         * @see #trimResults()
         * @see Splitter#trimResults()
         */
        public MapSplitter trim(final boolean trim) {
            entrySplitter.trim(trim);

            return this;
        }

        /**
         * Configures this MapSplitter to trim leading and trailing spaces from
         * both entries and key-value pairs. This ensures clean keys and values
         * without surrounding spaces. Only space characters are trimmed, not all
         * whitespace.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Map<String, String> map = MapSplitter.with(",", "=")
         *     .trimResults()
         *     .split("a = 1 , b = 2");
         * // Returns {a=1, b=2} (spaces around keys and values are removed)
         * }</pre>
         *
         * <p><b>This is not {@link String#trim()}.</b> Only the space character {@code U+0020} is removed from
         * keys and values; tabs, carriage returns and line feeds are kept. Use {@link #stripResults()} for
         * whitespace-aware trimming. Trimming and stripping are mutually exclusive &mdash; the last of the two
         * called wins. See {@link Splitter#trimResults()} for the full rationale.</p>
         *
         * @return this MapSplitter instance for method chaining.
         * @see #stripResults()
         * @see #omitEmptyStrings()
         * @see Splitter#trimResults()
         */
        public MapSplitter trimResults() {
            entrySplitter.trimResults();

            return this;
        }

        /**
         * Configures this MapSplitter to strip all leading and trailing whitespace
         * characters from both entries and key-value pairs when the specified
         * parameter is {@code true}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * MapSplitter.with(",", "=").strip(true).split("a\t=\n1\t, b = 2");  // returns {a=1, b=2}
         * }</pre>
         *
         * @param strip {@code true} selects stripping and disables trimming.
         *        {@code false} disables stripping and leaves the trimming setting unchanged.
         * @return this MapSplitter instance for method chaining.
         * @see Character#isWhitespace(char)
         * @see #stripResults()
         * @see Splitter#stripResults()
         */
        public MapSplitter strip(final boolean strip) {
            entrySplitter.strip(strip);

            return this;
        }

        /**
         * Configures this MapSplitter to strip all leading and trailing whitespace
         * characters from both entries and key-value pairs. This removes all forms
         * of whitespace as defined by {@link Character#isWhitespace(char)}, including
         * spaces, tabs, newlines, and other Unicode whitespace characters.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Map<String, String> map = MapSplitter.with(",", "=")
         *     .stripResults()
         *     .split("a\t=\n1\t,\tb\t=\t2");
         * // Returns {a=1, b=2} (all whitespace around keys and values is removed)
         * }</pre>
         *
         * <p>Trimming and stripping are mutually exclusive: this method switches the splitter to strip mode,
         * turning {@link #trimResults() trim mode} off. The last of the two called wins.</p>
         *
         * @return this MapSplitter instance for method chaining.
         * @see #trimResults()
         * @see #omitEmptyStrings()
         * @see Character#isWhitespace(char)
         * @see Splitter#stripResults()
         */
        public MapSplitter stripResults() {
            entrySplitter.stripResults();

            return this;
        }

        /**
         * Limits the number of entries parsed. Equal keys can reduce the size of the resulting map.
         * Empty entries are omitted before counting unless {@link #omitEmptyStrings(boolean)} disables this.
         *
         * <p>The final entry extends to the end of the input, including trailing delimiters.
         * It is split at its first key-value delimiter. With a limit of two, {@code "a=1,b=2,c=3"}
         * gives key {@code b} the value {@code "2,c=3"}, while {@code "a=1,b,c=2"} gives key
         * {@code "b,c"} the value {@code "2"}. A trailing comma in {@code "a=1,b=2,"} remains
         * part of the value {@code "2,"}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * MapSplitter splitter = MapSplitter.with(",", "=");
         *
         * // Input has more entries than limit
         * Map<String, String> firstTwo = splitter.limit(2).split("a=1,b=2,c=3,d=4");
         * // Returns: {a=1, b=2,c=3,d=4} - 2 entries; the last value absorbs the remaining input
         *
         * // Input has exactly limit entries
         * Map<String, String> exactlyTwo = splitter.limit(2).split("a=1,b=2");
         * // Returns: {a=1, b=2} - all 2 entries
         *
         * // Input has fewer entries than limit
         * Map<String, String> fewerThanFive = splitter.limit(5).split("a=1,b=2");
         * // Returns: {a=1, b=2} - all available entries (only 2)
         *
         * // Input is empty
         * Map<String, String> empty = splitter.limit(2).split("");
         * // Returns: {} - empty map
         *
         * // Combined with other options
         * Map<String, String> combined = splitter.limit(2).trimResults().omitEmptyStrings()
         *     .split(" a = 1 , , b = 2 , c = 3 ");
         * // Returns: {a=1, b="2 , c = 3"}. Empty entries are dropped before the limit is counted, so the
         * // final entry starts at the first non-empty entry and absorbs the remaining input from there.
         * }</pre>
         *
         * @param limit the maximum number of entries to parse, which must be positive
         * @return this MapSplitter for method chaining.
         * @throws IllegalArgumentException if {@code limit} &lt;= 0.
         * @see Splitter#limit(int)
         */
        public MapSplitter limit(final int limit) throws IllegalArgumentException {
            entrySplitter.limit(limit);

            return this;
        }

        /**
         * Splits the specified CharSequence into a map of string key-value pairs
         * using this MapSplitter's configuration. The order of entries is preserved
         * in the returned LinkedHashMap, maintaining insertion order.
         *
         * <p>This is the primary splitting method for creating maps from delimited
         * strings. Each entry is split by the entry delimiter, then each entry is
         * split by the key-value delimiter to produce key-value pairs.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Map<String, String> map = MapSplitter.with(",", "=")
         *     .split("name=John,age=30,city=NYC");
         * // Returns {name=John, age=30, city=NYC}
         * }</pre>
         *
         * @param source the CharSequence to split into a map; may be {@code null}.
         * @return a LinkedHashMap containing the parsed key-value pairs; returns an empty map if source is {@code null}.
         * @throws IllegalArgumentException if any entry string cannot be properly parsed into a key-value pair.
         * @see #splitToMap(CharSequence, Supplier)
         * @see #split(CharSequence, Class, Class)
         * @see #splitInto(CharSequence, Map)
         * @see #splitToImmutableMap(CharSequence)
         * @see #splitToStream(CharSequence)
         */
        public Map<String, String> split(final CharSequence source) throws IllegalArgumentException {
            if (source == null) {
                return new LinkedHashMap<>();
            }

            final LinkedHashMap<String, String> result = new LinkedHashMap<>();

            splitInto(source, result);

            return result;
        }

        /**
         * Splits the specified CharSequence into a map with keys and values converted
         * to the specified types using this MapSplitter's configuration. Each key and
         * value string is automatically converted to the target types using the type
         * system's valueOf method.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Map<Integer, Double> map = MapSplitter.with(",", ":")
         *     .split("1:1.5,2:2.5,3:3.5", Integer.class, Double.class);
         * // Returns {1=1.5, 2=2.5, 3=3.5}
         * }</pre>
         *
         * @param <K> the key type
         * @param <V> the value type
         * @param source the CharSequence to split into a map; may be {@code null}
         * @param keyType the Class representing the type to convert keys to, not {@code null}
         * @param valueType the Class representing the type to convert values to, not {@code null}
         * @return a LinkedHashMap containing the parsed and converted key-value pairs
         * @throws IllegalArgumentException if keyType or valueType is {@code null}, or if any entry string cannot be
         *         properly parsed into a key-value pair.
         * @throws RuntimeException if resolving a requested conversion type or converting a key or value fails
         * @see #split(CharSequence)
         * @see #split(CharSequence, Type, Type)
         * @see #splitToMap(CharSequence, Class, Class, Supplier)
         */
        public <K, V> Map<K, V> split(final CharSequence source, final Class<? extends K> keyType, final Class<? extends V> valueType)
                throws IllegalArgumentException, RuntimeException {
            N.checkArgNotNull(keyType, cs.keyType);
            N.checkArgNotNull(valueType, cs.valueType);

            final Type<? extends K> typeOfKey = Type.of(keyType);
            final Type<? extends V> typeOfValue = Type.of(valueType);

            return split(source, typeOfKey, typeOfValue);
        }

        /**
         * Splits the specified CharSequence into a map with keys and values converted
         * to the specified types using the provided Type instances for conversion.
         * This method is useful when working with the type system directly or when
         * Class objects are insufficient for conversion needs.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Type<String> strType = N.typeOf(String.class);
         * Type<Integer> intType = N.typeOf(Integer.class);
         * Map<String, Integer> config = MapSplitter.with(",", "=")
         *     .split("timeout=30,retry=3", strType, intType);
         * // Returns {"timeout"=30, "retry"=3}
         * }</pre>
         *
         * @param <K> the key type
         * @param <V> the value type
         * @param source the CharSequence to split into a map; may be {@code null}
         * @param keyType the Type instance used for converting strings to keys, not {@code null}
         * @param valueType the Type instance used for converting strings to values, not {@code null}
         * @return a LinkedHashMap containing the parsed and converted key-value pairs
         * @throws IllegalArgumentException if keyType or valueType is {@code null}, or if any entry string cannot be
         *         properly parsed into a key-value pair.
         * @throws RuntimeException if converting a key or value fails
         * @see #split(CharSequence, Class, Class)
         * @see #splitToMap(CharSequence, Type, Type, Supplier)
         */
        public <K, V> Map<K, V> split(final CharSequence source, final Type<? extends K> keyType, final Type<? extends V> valueType)
                throws IllegalArgumentException, RuntimeException {
            N.checkArgNotNull(keyType, cs.keyType);
            N.checkArgNotNull(valueType, cs.valueType);

            if (source == null) {
                return new LinkedHashMap<>();
            }

            final LinkedHashMap<K, V> result = new LinkedHashMap<>();

            splitInto(source, keyType, valueType, result);

            return result;
        }

        /**
         * Splits the specified CharSequence into a map of string key-value pairs
         * using this MapSplitter's configuration and returns the results in a Map
         * created by the provided supplier. This allows control over the Map
         * implementation used to store results.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * TreeMap<String, String> sorted = MapSplitter.with(",", "=").splitToMap("z=3,a=1,m=2", TreeMap::new);
         * // Returns a TreeMap with entries sorted by key
         * }</pre>
         *
         * @param <M> the type of Map to return
         * @param source the CharSequence to split into a map; may be {@code null}
         * @param supplier a Supplier that creates a new Map instance to hold the results
         * @return the Map created by the supplier, populated with the parsed key-value pairs
         * @throws IllegalArgumentException if {@code supplier} is {@code null}, or if any
         *         entry string cannot be properly parsed into a key-value pair.
         * @throws NullPointerException if {@code supplier} returns {@code null}.
         * @throws UnsupportedOperationException if the supplied Map rejects insertion and at least one entry is
         *         produced.
         */
        public <M extends Map<String, String>> M splitToMap(final CharSequence source, final Supplier<? extends M> supplier)
                throws IllegalArgumentException, NullPointerException, UnsupportedOperationException {
            N.checkArgNotNull(supplier, cs.supplier);

            final M result = N.requireNonNull(supplier.get(), "The Supplier must not return null");

            splitInto(source, result);

            return result;
        }

        /**
         * Splits the specified CharSequence into a map with keys and values converted
         * to the specified types, and returns the results in a Map created by the
         * provided supplier. This provides control over both the conversion types and
         * the Map implementation.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * TreeMap<String, Integer> sorted = MapSplitter.with(",", "=")
         *     .splitToMap("z=3,a=1,m=2", String.class, Integer.class, TreeMap::new);
         * // Returns a TreeMap with entries sorted by key
         * }</pre>
         *
         * @param <K> the key type
         * @param <V> the value type
         * @param <M> the type of Map to return
         * @param source the CharSequence to split into a map; may be {@code null}
         * @param keyType the Class representing the type to convert keys to
         * @param valueType the Class representing the type to convert values to
         * @param supplier a Supplier that creates a new Map instance to hold the results
         * @return the Map created by the supplier, populated with the converted key-value pairs
         * @throws IllegalArgumentException if {@code keyType} or {@code valueType} is {@code null}, if {@code supplier}
         *         is {@code null}, or if any entry string cannot be properly parsed into a
         *         key-value pair.
         * @throws RuntimeException if resolving a requested conversion type or converting a key or value fails
         * @throws NullPointerException if {@code supplier} returns {@code null}, or a converted key or value is {@code null}
         *         and the destination rejects it
         * @throws ClassCastException if a converted key or value has a type that the destination cannot accept or compare
         * @throws UnsupportedOperationException if the destination map rejects insertion and an entry is produced
         */
        public <K, V, M extends Map<K, V>> M splitToMap(final CharSequence source, final Class<? extends K> keyType, final Class<? extends V> valueType,
                final Supplier<? extends M> supplier)
                throws IllegalArgumentException, RuntimeException, NullPointerException, ClassCastException, UnsupportedOperationException {
            N.checkArgNotNull(keyType, cs.keyType);
            N.checkArgNotNull(valueType, cs.valueType);
            N.checkArgNotNull(supplier, cs.supplier);

            final M result = N.requireNonNull(supplier.get(), "The Supplier must not return null");

            splitInto(source, keyType, valueType, result);

            return result;
        }

        /**
         * Splits the specified CharSequence into a map with keys and values converted
         * using the provided Type instances, and returns the results in a Map created
         * by the provided supplier. This method provides maximum flexibility with
         * Type-based conversion and custom Map implementation.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Type<String> strType = N.typeOf(String.class);
         * Type<Integer> intType = N.typeOf(Integer.class);
         * TreeMap<String, Integer> sorted = MapSplitter.with(",", "=")
         *     .splitToMap("z=3,a=1,m=2", strType, intType, TreeMap::new);
         * // Returns a TreeMap sorted by keys: {a=1, m=2, z=3}
         * }</pre>
         *
         * @param <K> the key type
         * @param <V> the value type
         * @param <M> the type of Map to return
         * @param source the CharSequence to split into a map; may be {@code null}
         * @param keyType the Type instance used for converting strings to keys
         * @param valueType the Type instance used for converting strings to values
         * @param supplier a Supplier that creates a new Map instance to hold the results
         * @return the Map created by the supplier, populated with the converted key-value pairs
         * @throws IllegalArgumentException if {@code keyType} or {@code valueType} is {@code null}, if {@code supplier}
         *         is {@code null}, or if any entry string cannot be properly parsed into a
         *         key-value pair.
         * @throws RuntimeException if converting a key or value fails
         * @throws NullPointerException if {@code supplier} returns {@code null}, or a converted key or value is {@code null}
         *         and the destination rejects it
         * @throws ClassCastException if a converted key or value has a type that the destination cannot accept or compare
         * @throws UnsupportedOperationException if the destination map rejects insertion and an entry is produced
         */
        public <K, V, M extends Map<K, V>> M splitToMap(final CharSequence source, final Type<? extends K> keyType, final Type<? extends V> valueType,
                final Supplier<? extends M> supplier)
                throws IllegalArgumentException, RuntimeException, NullPointerException, ClassCastException, UnsupportedOperationException {
            N.checkArgNotNull(keyType, cs.keyType);
            N.checkArgNotNull(valueType, cs.valueType);
            N.checkArgNotNull(supplier, cs.supplier);

            final M result = N.requireNonNull(supplier.get(), "The Supplier must not return null");

            splitInto(source, keyType, valueType, result);

            return result;
        }

        /**
         * Splits the specified CharSequence into string key-value pairs and adds
         * them to the provided output map. This method is useful for appending
         * parsed entries to an existing map.
         *
         * <p>Each entry must contain at least one key-value delimiter; an entry with no
         * key-value delimiter causes an {@link IllegalArgumentException}. Because the
         * key-value splitting is limited to two parts, if an entry contains more than one
         * key-value delimiter, the first occurrence separates the key from the value and the
         * value retains the remaining text (including any further delimiters).</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Map<String, String> config = new HashMap<>();
         * MapSplitter.with(",", "=").splitInto("a=1,b=2", config);
         * MapSplitter.with(";", ":").splitInto("c:3;d:4", config);
         * // config now contains {a=1, b=2, c=3, d=4}
         * }</pre>
         *
         * @param source the CharSequence to split into a map; may be {@code null}
         * @param output the Map to add the parsed key-value pairs to
         * @throws IllegalArgumentException if output is {@code null}, or if any entry string cannot be properly
         *         parsed into a key-value pair.
         * @throws UnsupportedOperationException if {@code output} rejects insertion (for example an immutable
         *         map) and at least one entry is produced.
         */
        public void splitInto(final CharSequence source, final Map<String, String> output) throws IllegalArgumentException, UnsupportedOperationException {
            N.checkArgNotNull(output, cs.output);
            forEachPair(source, output::put);
        }

        private void forEachPair(final CharSequence source, final java.util.function.BiConsumer<String, String> action) {
            if (source == null) {
                return;
            }

            // Drive SplitIterator and SeparatorCursor directly to avoid per-pair ImmutableEntry and volatile overhead.
            final SplitIterator entries = new SplitIterator(source, entrySplitter);
            final SeparatorCursor<?> active = new SeparatorCursor<>(keyValueStrategy, "");
            try {
                for (String entry; (entry = entries.pollNext()) != null;) {
                    final String key;
                    final String value;
                    active.reset(entry);
                    try {
                        if (!active.find(0)) {
                            throw new IllegalArgumentException("Invalid map entry String: \"" + entry + "\". It does not contain the key-value delimiter");
                        }

                        key = entries.substringFunc.substring(entry, 0, active.start);
                        value = entries.substringFunc.substring(entry, active.end, entry.length());
                    } finally {
                        // A Matcher otherwise retains the last entry, even after a failed match.
                        active.reset("");
                    }

                    action.accept(key, value);
                }
            } finally {
                entries.closeResource();
            }
        }

        /**
         * Splits the specified CharSequence into key-value pairs, converts them to
         * the specified types, and adds them to the provided output map. This method
         * is useful for appending converted entries to an existing map.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Map<Integer, String> data = new HashMap<>();
         * MapSplitter.with(",", ":").splitInto("1:apple,2:banana", Integer.class, String.class, data);
         * // data now contains {1=apple, 2=banana}
         * }</pre>
         *
         * @param <K> the key type
         * @param <V> the value type
         * @param source the CharSequence to split into a map; may be {@code null}
         * @param keyType the Class representing the type to convert keys to
         * @param valueType the Class representing the type to convert values to
         * @param output the Map to add the converted key-value pairs to
         * @throws IllegalArgumentException if keyType, valueType, or output is {@code null}, or if any entry string
         *         cannot be properly parsed into a key-value pair.
         * @throws RuntimeException if resolving a requested conversion type or converting a key or value fails
         * @throws NullPointerException if a converted key or value is {@code null} and the destination rejects it
         * @throws ClassCastException if a converted key or value has a type that the destination cannot accept or compare
         * @throws UnsupportedOperationException if the destination map rejects insertion and an entry is produced
         */
        public <K, V> void splitInto(final CharSequence source, final Class<? extends K> keyType, final Class<? extends V> valueType, final Map<K, V> output)
                throws IllegalArgumentException, RuntimeException, NullPointerException, ClassCastException, UnsupportedOperationException {
            N.checkArgNotNull(keyType, cs.keyType);
            N.checkArgNotNull(valueType, cs.valueType);
            N.checkArgNotNull(output, cs.output);

            final Type<? extends K> typeOfKey = Type.of(keyType);
            final Type<? extends V> typeOfValue = Type.of(valueType);

            splitInto(source, typeOfKey, typeOfValue, output);
        }

        /**
         * Splits the specified CharSequence into key-value pairs, converts them using
         * the provided Type instances, and adds them to the provided output map. This
         * method provides Type-based conversion for appending to existing maps.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Map<String, Integer> config = new LinkedHashMap<>();
         * Type<String> strType = N.typeOf(String.class);
         * Type<Integer> intType = N.typeOf(Integer.class);
         *
         * MapSplitter.with(",", "=").splitInto("port=8080,timeout=30", strType, intType, config);
         * MapSplitter.with(";", ":").splitInto("retry:3;delay:500", strType, intType, config);
         * // config now contains {port=8080, timeout=30, retry=3, delay=500}
         * }</pre>
         *
         * @param <K> the key type
         * @param <V> the value type
         * @param source the CharSequence to split into a map; may be {@code null}
         * @param keyType the Type instance used for converting strings to keys
         * @param valueType the Type instance used for converting strings to values
         * @param output the Map to add the converted key-value pairs to
         * @throws IllegalArgumentException if keyType, valueType, or output is {@code null}, or if any entry string
         *         cannot be properly parsed into a key-value pair.
         * @throws RuntimeException if converting a key or value fails
         * @throws NullPointerException if a converted key or value is {@code null} and the destination rejects it
         * @throws ClassCastException if a converted key or value has a type that the destination cannot accept or compare
         * @throws UnsupportedOperationException if the destination map rejects insertion and an entry is produced
         */
        public <K, V> void splitInto(final CharSequence source, final Type<? extends K> keyType, final Type<? extends V> valueType, final Map<K, V> output)
                throws IllegalArgumentException, RuntimeException, NullPointerException, ClassCastException, UnsupportedOperationException {
            N.checkArgNotNull(keyType, cs.keyType);
            N.checkArgNotNull(valueType, cs.valueType);
            N.checkArgNotNull(output, cs.output);
            forEachPair(source, (key, value) -> output.put(keyType.valueOf(key), valueType.valueOf(value)));
        }

        /**
         * Splits the specified CharSequence into a map of string key-value pairs
         * and returns the results as an ImmutableMap. The returned map cannot be modified,
         * providing a safe, read-only view of the parsed entries.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ImmutableMap<String, String> config = MapSplitter.with(",", "=")
         *     .splitToImmutableMap("host=localhost,port=8080");
         * // Returns an immutable map {host=localhost, port=8080}
         * }</pre>
         *
         * @param source the CharSequence to split into a map; may be {@code null}
         * @return an ImmutableMap containing the parsed key-value pairs
         * @throws IllegalArgumentException if any entry string cannot be properly parsed into a key-value pair.
         * @see #split(CharSequence)
         * @see #splitToImmutableMap(CharSequence, Class, Class)
         */
        public ImmutableMap<String, String> splitToImmutableMap(final CharSequence source) throws IllegalArgumentException {
            if (source == null) {
                return ImmutableMap.empty();
            }

            return ImmutableMap.wrap(split(source));
        }

        /**
         * Splits the specified CharSequence into a map with keys and values converted
         * to the specified types, and returns the results as an ImmutableMap.
         * The returned map cannot be modified, providing a safe, read-only view
         * of the converted entries.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * ImmutableMap<Integer, String> data = MapSplitter.with(",", ":")
         *     .splitToImmutableMap("1:apple,2:banana", Integer.class, String.class);
         * // Returns an immutable map {1=apple, 2=banana}
         * }</pre>
         *
         * @param <K> the key type
         * @param <V> the value type
         * @param source the CharSequence to split into a map; may be {@code null}
         * @param keyType the Class representing the type to convert keys to, not {@code null}
         * @param valueType the Class representing the type to convert values to, not {@code null}
         * @return an ImmutableMap containing the parsed and converted key-value pairs
         * @throws IllegalArgumentException if keyType or valueType is {@code null}, or if any entry string cannot be
         *         properly parsed into a key-value pair.
         * @throws RuntimeException if resolving a requested conversion type or converting a key or value fails
         * @see #splitToImmutableMap(CharSequence)
         * @see #split(CharSequence, Class, Class)
         */
        public <K, V> ImmutableMap<K, V> splitToImmutableMap(final CharSequence source, final Class<? extends K> keyType, final Class<? extends V> valueType)
                throws IllegalArgumentException, RuntimeException {
            return ImmutableMap.wrap(split(source, keyType, valueType));
        }

        /**
         * Splits the specified CharSequence into a Stream of Map.Entry objects.
         * Each entry represents a parsed key-value pair. This allows for lazy
         * evaluation and further stream operations on the entries without creating
         * an intermediate map.
         *
         * <p>The stream captures the entry and key-value settings when created.
         * It reads the source on demand and releases it on exhaustion or close.
         * Keep a mutable source unchanged during traversal.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * long count = MapSplitter.with(",", "=")
         *     .splitToStream("a=1,b=2,c=3")
         *     .filter(e -> e.getValue().equals("2"))
         *     .count();
         * // Returns 1
         * }</pre>
         *
         * <p>During traversal, the returned stream throws {@link IllegalArgumentException} if an entry
         * does not yield both a key and a value under the configured key-value splitter.</p>
         *
         * @param source the CharSequence to split into entries; may be {@code null}
         * @return a Stream of Map.Entry objects containing the parsed key-value pairs; returns an empty stream if source is {@code null}
         * @see #split(CharSequence)
         * @see #splitToEntryStream(CharSequence)
         */
        public Stream<Map.Entry<String, String>> splitToStream(final CharSequence source) {
            if (source == null) {
                return Stream.empty();
            }

            final EntryIterator entries = new EntryIterator(new SplitIterator(source, entrySplitter), keyValueStrategy);
            return Stream.<Map.Entry<String, String>> of(entries).onClose(entries::closeResource);
        }

        /**
         * Splits the specified CharSequence into an EntryStream of string key-value
         * pairs. EntryStream provides specialized operations for working with
         * key-value pairs, such as filtering by keys or values, mapping entries,
         * and collecting to maps.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * Map<String, String> filtered = MapSplitter.with(",", "=")
         *     .splitToEntryStream("a=1,b=2,c=3")
         *     .filter(e -> !e.getKey().equals("b"))
         *     .toMap();
         * // Returns {a=1, c=3}
         * }</pre>
         *
         * <p>During traversal, the returned stream throws {@link IllegalArgumentException} if an entry
         * does not yield both a key and a value under the configured key-value splitter.</p>
         *
         * @param source the CharSequence to split into entries; may be {@code null}
         * @return an EntryStream containing the parsed key-value pairs; returns an empty EntryStream if source is {@code null}
         * @see #splitToStream(CharSequence)
         */
        public EntryStream<String, String> splitToEntryStream(final CharSequence source) {
            //noinspection resource
            return splitToStream(source).mapToEntry(Fn.identity());
        }

        /**
         * Splits the specified CharSequence into a map and applies the provided
         * function to transform the resulting map. This is useful for converting
         * or aggregating the map in a single operation, combining the split and
         * transformation steps.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * int valueSum = MapSplitter.with(",", "=")
         *     .splitThenApply("a=1,b=2,c=3", map ->
         *         map.values().stream()
         *             .mapToInt(Integer::parseInt)
         *             .sum());
         * // Returns 6
         * }</pre>
         *
         * @param <T> the type of the result
         * @param source the CharSequence to split into a map; may be {@code null}
         * @param converter a function that transforms the parsed map into a result.
         * @return the result of applying the converter function to the parsed map
         * @throws IllegalArgumentException if {@code converter} is {@code null}, or an entry does not yield both a key and a value
         * @see #split(CharSequence)
         * @see #splitThenAccept(CharSequence, Consumer)
         */
        public <T> T splitThenApply(final CharSequence source, final Function<? super Map<String, String>, T> converter) throws IllegalArgumentException {
            N.checkArgNotNull(converter, cs.converter);

            return converter.apply(split(source));
        }

        /**
         * Splits the specified CharSequence into a map and passes it to the provided
         * consumer. This is useful for performing side effects with the parsed map,
         * such as logging, validation, or populating external data structures.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * MapSplitter.with(",", "=").splitThenAccept("a=1,b=2", map -> {
         *     System.out.println("Parsed " + map.size() + " entries");
         *     map.forEach((k, v) -> System.out.println(k + " -> " + v));
         * });
         * }</pre>
         *
         * @param source the CharSequence to split into a map; may be {@code null}
         * @param consumer a consumer that processes the parsed map.
         * @throws IllegalArgumentException if {@code consumer} is {@code null}, or an entry does not yield both a key and a value
         * @see #split(CharSequence)
         * @see #splitThenApply(CharSequence, Function)
         */
        public void splitThenAccept(final CharSequence source, final Consumer<? super Map<String, String>> consumer) throws IllegalArgumentException {
            N.checkArgNotNull(consumer, cs.consumer);

            consumer.accept(split(source));
        }

        private static final class EntryIterator extends ObjIteratorEx<Map.Entry<String, String>> {
            private final SplitIterator entries;
            private volatile SeparatorCursor<Map.Entry<String, String>> cursor;

            EntryIterator(final SplitIterator entries, final Strategy strategy) {
                this.entries = entries;
                cursor = new SeparatorCursor<>(strategy, "");
            }

            @Override
            public boolean hasNext() {
                final SeparatorCursor<Map.Entry<String, String>> active = cursor;
                if (active == null) {
                    return false;
                }
                if (active.next != null) {
                    return true;
                }

                // Atomically pull the next entry token so a concurrent close cannot cause NoSuchElementException
                // to escape hasNext() between an entries.hasNext() check and entries.next().
                final String entry = entries.pollNext();
                if (entry == null) {
                    cursor = null;
                    return false;
                }

                final String key;
                final String value;
                active.reset(entry);
                try {
                    if (!active.find(0)) {
                        if (cursor == null) {
                            return false;
                        }
                        throw new IllegalArgumentException("Invalid map entry String: \"" + entry + "\". It does not contain the key-value delimiter");
                    }

                    key = entries.substringFunc.substring(entry, 0, active.start);
                    value = entries.substringFunc.substring(entry, active.end, entry.length());
                } finally {
                    // A Matcher otherwise retains the last entry, even after a failed match.
                    active.reset("");
                }

                active.next = new ImmutableEntry<>(key, value);
                return cursor != null;
            }

            @Override
            public Map.Entry<String, String> next() {
                final SeparatorCursor<Map.Entry<String, String>> active = cursor;
                if (active == null || (active.next == null && !hasNext())) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                final Map.Entry<String, String> result = active.next;
                active.next = null;
                if (cursor == null) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }
                return result;
            }

            @Override
            public void closeResource() {
                cursor = null;
                entries.closeResource();
            }
        }
    }

    /** A delimiter is immutable. The match position and any regex state belong to one traversal. */
    @FunctionalInterface
    private interface Strategy {
        boolean find(SeparatorCursor<?> match, CharSequence source, int start, int length);
    }

    // Only the traversal thread touches the pending value. A concurrent close detaches the
    // entire cursor, so even an in-flight search cannot publish a token back to the iterator.
    private static final class SeparatorCursor<T> {
        private final Strategy strategy;
        private T next;
        private CharSequence source;
        private int length;
        private int start;
        private int end;
        private Matcher matcher;

        SeparatorCursor(final Strategy strategy, final CharSequence source) {
            this.strategy = strategy;
            reset(source);
        }

        void reset(final CharSequence input) {
            source = input;
            length = input.length();
            if (matcher != null) {
                matcher.reset(input);
            }
        }

        boolean find(final int from) {
            return strategy.find(this, source, from, length);
        }

        boolean found(final int from, final int to) {
            start = from;
            end = to;
            return true;
        }

        boolean findPattern(final Pattern delimiter) {
            if (length == 0) {
                return false;
            }
            if (matcher == null) {
                matcher = delimiter.matcher(source);
            }

            // Keep the matcher's own position between tokens. After a zero-width
            // match it advances by one code unit even though the token start did not.
            return matcher.find() && found(matcher.start(), matcher.end());
        }
    }

    /** Trims and filters fields before counting them towards the result limit. */
    private static final class SplitIterator extends ObjIteratorEx<String> {
        private final SubstringFunc substringFunc;
        private final boolean omitEmptyStrings;
        private volatile SeparatorCursor<String> cursor;
        private int start;
        private int remaining;
        private boolean reading;

        SplitIterator(final CharSequence source, final Splitter splitter) {
            substringFunc = splitter.substringFunc;
            omitEmptyStrings = splitter.omitEmptyStrings;
            remaining = splitter.limit;
            cursor = new SeparatorCursor<>(splitter.strategy, source);
        }

        @Override
        public boolean hasNext() {
            final SeparatorCursor<String> active = cursor;
            if (active == null) {
                return false;
            }
            if (active.next != null) {
                return true;
            }

            // charAt and subSequence can run user code. A recursive request could
            // overwrite the pending match or publish the same token twice.
            if (reading) {
                throw new IllegalStateException("Recursive traversal of the same split iterator");
            }

            if (active.source == null) {
                return false;
            }

            reading = true;
            try {
                return findNext(active, true) && cursor != null;
            } finally {
                reading = false;
                if (active.source == null && active.next == null) {
                    cursor = null;
                }
            }
        }

        private boolean findNext(final SeparatorCursor<String> active, final boolean materialize) {
            final boolean last = remaining == 1;
            while (cursor != null) {
                final int from = start;
                // A retained final field spans the entire remainder. If empty fields
                // are omitted we must first locate the next nonempty field.
                final boolean found = (!last || omitEmptyStrings) && active.find(from);
                if (cursor == null) {
                    return false;
                }
                if (found) {
                    start = active.end;
                    if (last && substringFunc.isEmpty(active.source, from, active.start)) {
                        continue;
                    }
                }

                final CharSequence source = active.source;
                final int to = found && !last ? active.start : active.length;
                if (!found || last) {
                    // A prefetched last token may outlive the source and its regex matcher.
                    active.source = null;
                    active.matcher = null;
                    if (cursor == null) {
                        return false;
                    }
                }
                if (accept(active, source, from, to, materialize)) {
                    return true;
                }
                if (active.source == null) {
                    return false;
                }
            }
            return false;
        }

        private boolean accept(final SeparatorCursor<String> active, final CharSequence source, final int from, final int to, final boolean materialize) {
            if (!materialize) {
                return !omitEmptyStrings || !substringFunc.isEmpty(source, from, to);
            }

            final String value = substringFunc.substring(source, from, to);
            if (omitEmptyStrings && value.isEmpty()) {
                return false;
            }

            active.next = value;
            return true;
        }

        @Override
        public long count() {
            final SeparatorCursor<String> active = cursor;
            if (active == null) {
                return 0;
            }

            // Counting can skip substring creation only for immutable input. A custom
            // CharSequence may count calls, throw, or access this iterator from subSequence.
            if (reading || (active.source != null && !(active.source instanceof String))) {
                return super.count();
            }

            final int before = remaining;
            if (active.next != null) {
                active.next = null;
                if (cursor == null) {
                    return 0;
                }
                remaining--;
            }

            while (active.source != null && findNext(active, false) && cursor != null) {
                remaining--;
            }
            if (active.source == null) {
                cursor = null;
            }
            return before - remaining;
        }

        @Override
        protected boolean countFitsInLong() {
            return true;
        }

        @Override
        protected boolean preservesCallbacksOnCount() {
            return true;
        }

        /**
         * Consumes and returns the next split token, or {@code null} when exhausted or closed concurrently.
         *
         * @return the next split token, or {@code null} if no more tokens remain or the iterator was closed
         */
        private String pollNext() {
            final SeparatorCursor<String> active = cursor;
            if (active == null || (active.next == null && !hasNext())) {
                return null;
            }

            final String result = active.next;
            active.next = null;
            if (cursor == null) {
                return null;
            }
            if (active.source == null) {
                cursor = null;
            }
            remaining--;
            return result;
        }

        @Override
        public String next() {
            final String result = pollNext();
            if (result == null) {
                throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
            }

            return result;
        }

        @Override
        public void closeResource() {
            cursor = null;
        }
    }

    /** Extracts a field according to the active whitespace policy. */
    private interface SubstringFunc {

        /**
         * Extracts a substring from the specified source CharSequence, optionally
         * processing it (e.g., trimming or stripping whitespace) before returning.
         * The behavior depends on the specific implementation.
         *
         * @param source the source CharSequence to extract from
         * @param start the starting index (inclusive) of the substring
         * @param end the ending index (exclusive) of the substring
         * @return the extracted and optionally processed substring
         */
        String substring(CharSequence source, int start, int end);

        /**
         * Tests whether {@link #substring(CharSequence, int, int)} would produce an empty string
         * without allocating an intermediate {@link String}.
         *
         * @param source the source CharSequence to inspect
         * @param start the starting index (inclusive)
         * @param end the ending index (exclusive)
         * @return {@code true} if the extracted substring would be empty
         */
        boolean isEmpty(CharSequence source, int start, int end);
    }
}
