/*
 Copyright 2005 Bytecode Pty Ltd.

 Licensed under the Apache License, Version 2.0 (the "License");
 you may not use this file except in compliance with the License.
 You may obtain a copy of the License at

 https://www.apache.org/licenses/LICENSE-2.0

 Unless required by applicable law or agreed to in writing, software
 distributed under the License is distributed on an "AS IS" BASIS,
 WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 See the License for the specific language governing permissions and
 limitations under the License.
 */

package com.landawn.abacus.util;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import com.landawn.abacus.exception.ParsingException;

/**
 * Parses one CSV record into fields using configurable separator, quote and escape characters.
 * The parser keeps the state for each record local to the parsing call.
 *
 * <p>Key features:</p>
 * <ul>
 * <li>Customizable separator, quote, and escape characters</li>
 * <li>Handles quoted fields with embedded delimiters</li>
 * <li>Supports escaped characters within quoted fields</li>
 * <li>Options for strict quote handling and whitespace trimming</li>
 * <li>Can disable quoted-region semantics for simple parsing</li>
 * </ul>
 *
 * <p><b>Divergences from RFC 4180 (opencsv-style dialect):</b></p>
 * <ul>
 * <li>Inside quoted fields, quote-doubling ({@code ""}) is recognized. Backslashes are literal by default;
 *     an explicitly configured escape character enables the additional escape syntax</li>
 * <li>With the default settings, surrounding whitespace of unquoted fields is stripped and
 *     characters outside the quotes are kept as part of the field (RFC 4180 preserves whitespace
 *     and does not define text outside quotes)</li>
 * <li>This parser operates on a single line; multi-line records (quoted fields containing
 *     literal line breaks) must be joined by the caller before parsing</li>
 * </ul>
 *
 * <p><b>Usage Examples:</b></p>
 * <pre>{@code
 * // Basic usage with default settings (comma separator, doubled quotes, literal backslashes)
 * CsvParser parser = new CsvParser();
 * List<String> fields = parser.parseLine("John,Doe,30,\"New York, NY\"");
 * // Result: ["John", "Doe", "30", "New York, NY"]
 *
 * // Custom separator
 * CsvParser tabParser = new CsvParser('\t');
 * String[] tabFields = tabParser.parseLineToArray("John\tDoe\t30");
 * // Result: ["John", "Doe", "30"]
 *
 * // Parse with strict quotes (ignores characters outside quotes)
 * CsvParser strictParser = new CsvParser(',', '"', '\\', true);
 * List<String> result = strictParser.parseLine("\"clean\"dirty,\"text\"");
 * // Result: ["clean", "text"] - the unquoted "dirty" outside the quotes is ignored
 * }</pre>
 *
 * @author Glen Smith
 * @author Rainer Pruy
 * @see com.landawn.abacus.util.CsvUtil
 */
public class CsvParser {

    /**
     * The default separator character (comma).
     * Used if no separator is specified in the constructor.
     */
    public static final char DEFAULT_SEPARATOR = ',';

    /**
     * Suggested initial read size for string builders (inherited from opencsv).
     * Not used by this implementation; retained for API compatibility.
     */
    public static final int INITIAL_READ_SIZE = 1024;

    /**
     * Suggested extra buffer size when the exact line size is known (inherited from opencsv).
     * Not used by this implementation; retained for API compatibility.
     */
    public static final int READ_BUFFER_SIZE = 128;

    /**
     * The default quote character (double quote).
     * Used to enclose fields containing special characters.
     */
    public static final char DEFAULT_QUOTE_CHARACTER = '"';

    /**
     * The default escape setting: disabled, so backslashes are literal and quotes use quote doubling.
     * To read legacy backslash-escaped CSV, explicitly pass backslash to an escape-accepting constructor.
     */
    public static final char DEFAULT_ESCAPE_CHARACTER = '\0';

    /**
     * The default strict quotes behavior.
     * When {@code false}, characters outside quotes are included in the field value.
     */
    public static final boolean DEFAULT_STRICT_QUOTES = false;

    /**
     * The default leading whitespace behavior ({@code true}).
     * When {@code true}, whitespace surrounding unquoted fields is stripped (leading and trailing)
     * and any whitespace characters immediately following a separator are skipped before the next field.
     */
    public static final boolean DEFAULT_IGNORE_LEADING_WHITESPACE = true;

    /**
     * The default quotation-handling behavior ({@code false}).
     * When {@code false}, quote characters are processed normally as field delimiters.
     */
    public static final boolean DEFAULT_IGNORE_QUOTATIONS = false;

    /**
     * The {@code null} character constant.
     * Used to indicate that a character parameter should be ignored.
     */
    public static final char NULL_CHARACTER = '\0';

    static final int MAX_PREVIEW_LENGTH = 256;

    // A malformed quoted record may include the rest of the input. Avoid making
    // another full copy of it just to construct the diagnostic.
    static String recordPreview(final CharSequence record) {
        return record.length() > MAX_PREVIEW_LENGTH ? record.subSequence(0, MAX_PREVIEW_LENGTH) + "..." : record.toString();
    }

    /**
     * This is the character that the CsvParser will treat as the separator.
     */
    private final char separator;
    /**
     * This is the character that the CsvParser will treat as the quotation character.
     */
    private final char quoteChar;
    /**
     * This is the character that the CsvParser will treat as the escape character.
     */
    private final char escape;
    /**
     * Whether characters outside quoted regions are ignored.
     */
    private final boolean strictQuotes;
    /**
     * Whether to strip surrounding whitespace from unquoted fields and skip whitespace after separators.
     */
    private final boolean ignoreLeadingWhitespace;
    /**
     * Whether quotation characters are prevented from establishing quoted regions.
     */
    private final boolean ignoreQuotations;

    /**
     * Constructs a CsvParser using default settings.
     * Uses comma as separator and doubled double-quotes for escaping; backslashes are literal.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CsvParser parser = new CsvParser();
     * List<String> fields = parser.parseLine("a,b,c");
     * }</pre>
     *
     */
    public CsvParser() {
        this(DEFAULT_SEPARATOR, DEFAULT_QUOTE_CHARACTER, DEFAULT_ESCAPE_CHARACTER);
    }

    /**
     * Constructs a CsvParser with a custom separator.
     * Uses the default quote (") and disables the additional escape character.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CsvParser parser = new CsvParser('|');
     * List<String> fields = parser.parseLine("a|b|c");
     * }</pre>
     *
     * @param separator the delimiter to use for separating entries
     * @throws UnsupportedOperationException if {@code separator} is {@link #NULL_CHARACTER} or {@link #DEFAULT_QUOTE_CHARACTER}
     */
    public CsvParser(final char separator) throws UnsupportedOperationException {
        this(separator, DEFAULT_QUOTE_CHARACTER, DEFAULT_ESCAPE_CHARACTER);
    }

    /**
     * Constructs a CsvParser with custom separator and quote characters.
     * Disables the additional escape character; doubled quotes are still recognized.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CsvParser parser = new CsvParser(',', '\'');
     * List<String> fields = parser.parseLine("a,'b,c',d");
     * // Result: ["a", "b,c", "d"]
     * }</pre>
     *
     * @param separator the delimiter to use for separating entries
     * @param quoteChar the character to use for quoted elements (including whitespace characters), or {@link #NULL_CHARACTER} to disable quoting
     * @throws UnsupportedOperationException if {@code separator} is {@link #NULL_CHARACTER} or equal to {@code quoteChar}
     */
    public CsvParser(final char separator, final char quoteChar) throws UnsupportedOperationException {
        this(separator, quoteChar, DEFAULT_ESCAPE_CHARACTER);
    }

    /**
     * Constructs a CsvParser with custom separator, quote, and escape characters.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CsvParser parser = new CsvParser(',', '"', '\\');
     * List<String> fields = parser.parseLine("a,\"b\\\"c\",d");
     * // Result: ["a", "b\"c", "d"]
     * }</pre>
     *
     * @param separator the delimiter to use for separating entries
     * @param quoteChar the character to use for quoted elements (including whitespace characters), or {@link #NULL_CHARACTER} to disable quoting
     * @param escape the character that escapes a quote or itself inside quoted regions, or {@link #NULL_CHARACTER} to disable escaping; other escapes remain literal
     * @throws UnsupportedOperationException if the separator is {@link #NULL_CHARACTER}, or any two enabled separator, quote, and escape characters are equal
     */
    public CsvParser(final char separator, final char quoteChar, final char escape) throws UnsupportedOperationException {
        this(separator, quoteChar, escape, DEFAULT_STRICT_QUOTES);
    }

    /**
     * Constructs a CsvParser with custom settings including strict quotes mode.
     * In strict quotes mode, characters outside the quotes are ignored.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CsvParser parser = new CsvParser(',', '"', '\\', true);
     * List<String> fields = parser.parseLine("\"clean\"dirty,\"text\"");
     * // With strictQuotes=true: ["clean", "text"] - "dirty" outside the quotes is ignored
     * }</pre>
     *
     * @param separator the delimiter to use for separating entries
     * @param quoteChar the character to use for quoted elements (including whitespace characters), or {@link #NULL_CHARACTER} to disable quoting
     * @param escape the character that escapes a quote or itself inside quoted regions, or {@link #NULL_CHARACTER} to disable escaping; other escapes remain literal
     * @param strictQuotes if {@code true}, characters outside the quotes are ignored
     * @throws UnsupportedOperationException if the separator is {@link #NULL_CHARACTER}, or any two enabled separator, quote, and escape characters are equal
     */
    public CsvParser(final char separator, final char quoteChar, final char escape, final boolean strictQuotes) throws UnsupportedOperationException {
        this(separator, quoteChar, escape, strictQuotes, DEFAULT_IGNORE_LEADING_WHITESPACE);
    }

    /**
     * Constructs a CsvParser with custom settings including whitespace handling.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CsvParser parser = new CsvParser(',', '"', '\\', false, true);
     * List<String> fields = parser.parseLine("  a  ,  b  ,  c  ");
     * // With ignoreLeadingWhitespace=true: ["a", "b", "c"]
     * // With ignoreLeadingWhitespace=false: ["  a  ", "  b  ", "  c  "]
     * }</pre>
     *
     * @param separator the delimiter to use for separating entries
     * @param quoteChar the character to use for quoted elements (including whitespace characters), or {@link #NULL_CHARACTER} to disable quoting
     * @param escape the character that escapes a quote or itself inside quoted regions, or {@link #NULL_CHARACTER} to disable escaping; other escapes remain literal
     * @param strictQuotes if {@code true}, characters outside the quotes are ignored
     * @param ignoreLeadingWhitespace if {@code true}, surrounding whitespace is stripped from unquoted
     *        fields and whitespace immediately after a separator is skipped
     * @throws UnsupportedOperationException if the separator is {@link #NULL_CHARACTER}, or any two enabled separator, quote, and escape characters are equal
     */
    public CsvParser(final char separator, final char quoteChar, final char escape, final boolean strictQuotes, final boolean ignoreLeadingWhitespace)
            throws UnsupportedOperationException {
        this(separator, quoteChar, escape, strictQuotes, ignoreLeadingWhitespace, DEFAULT_IGNORE_QUOTATIONS);
    }

    /**
     * Constructs a CsvParser with full control over all parsing options.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Parser that removes quote characters but does not let quoted regions protect separators
     * CsvParser parser = new CsvParser(',', '"', '\\', false, true, true);
     * List<String> fields = parser.parseLine("\"a\",\"b\",\"c\"");
     * // Result: ["a", "b", "c"] - quote characters are still consumed, but the
     * // regions they delimit are not treated as quoted (e.g. embedded separators
     * // would not be protected)
     * }</pre>
     *
     * @param separator the delimiter to use for separating entries
     * @param quoteChar the character to use for quoted elements (including whitespace characters), or {@link #NULL_CHARACTER} to disable quoting
     * @param escape the character that escapes a quote or itself inside quoted regions, or {@link #NULL_CHARACTER} to disable escaping; other escapes remain literal
     * @param strictQuotes if {@code true}, characters outside the quotes are ignored
     * @param ignoreLeadingWhitespace if {@code true}, surrounding whitespace is stripped from unquoted
     *        fields and whitespace immediately after a separator is skipped
     * @param ignoreQuotations if {@code true}, quote characters do not establish quoted regions and
     *        therefore do not protect separators or escapes. Delimiting quote characters are omitted,
     *        while some quotes embedded in unquoted text are retained as literal data
     * @throws UnsupportedOperationException if the separator is {@link #NULL_CHARACTER}, or any two enabled separator, quote, and escape characters are equal
     */
    public CsvParser(final char separator, final char quoteChar, final char escape, final boolean strictQuotes, final boolean ignoreLeadingWhitespace,
            final boolean ignoreQuotations) throws UnsupportedOperationException {
        if (anyCharactersAreTheSame(separator, quoteChar, escape)) {
            throw new UnsupportedOperationException("The separator, quote, and escape characters must be different!");
        }

        if (separator == NULL_CHARACTER) {
            throw new UnsupportedOperationException("The separator character must be defined!");
        }

        this.separator = separator;
        this.quoteChar = quoteChar;
        this.escape = escape;
        this.strictQuotes = strictQuotes;
        this.ignoreLeadingWhitespace = ignoreLeadingWhitespace;
        this.ignoreQuotations = ignoreQuotations;
    }

    /**
     * Checks to see if any two enabled characters are the same.
     * This is because in opencsv the separator, quote, and escape characters must be different.
     *
     * @param separator the defined separator character
     * @param quoteChar the defined quotation character
     * @param escape the defined escape character
     * @return {@code true} if any two non-{@link #NULL_CHARACTER} characters are the same, {@code false} otherwise
     */
    private static boolean anyCharactersAreTheSame(final char separator, final char quoteChar, final char escape) {
        return isSameCharacter(separator, quoteChar) || isSameCharacter(separator, escape) || isSameCharacter(quoteChar, escape);
    }

    /**
     * Checks that the two characters are the same and are not the defined {@code NULL_CHARACTER}.
     *
     * @param c1 the first character
     * @param c2 the second character
     * @return {@code true} if both characters are the same and are not the defined {@code NULL_CHARACTER}
     */
    private static boolean isSameCharacter(final char c1, final char c2) {
        return c1 != NULL_CHARACTER && c1 == c2;
    }

    /**
     * Returns the separator character used by this parser.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CsvParser parser = new CsvParser('|');
     * char sep = parser.getSeparator();   // returns '|'
     * }</pre>
     *
     * @return the separator character
     */
    public char getSeparator() {
        return separator;
    }

    /**
     * Returns the quotation character used by this parser.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CsvParser parser = new CsvParser(',', '\'');
     * char quote = parser.getQuoteChar();   // returns '\''
     * }</pre>
     *
     * @return the quotation character
     */
    public char getQuoteChar() {
        return quoteChar;
    }

    /**
     * Returns the escape character used by this parser.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CsvParser parser = new CsvParser();
     * char esc = parser.getEscape();   // returns '\0' (escaping disabled)
     * }</pre>
     *
     * @return the escape character
     */
    public char getEscape() {
        return escape;
    }

    /**
     * Returns whether this parser uses strict quotes mode.
     * In strict quotes mode, characters outside quotes are ignored.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CsvParser parser = new CsvParser(',', '"', '\\', true);
     * boolean strict = parser.isStrictQuotes();   // returns true
     * }</pre>
     *
     * @return {@code true} if strict quotes mode is enabled
     */
    public boolean isStrictQuotes() {
        return strictQuotes;
    }

    /**
     * Returns whether this parser ignores leading whitespace.
     * When {@code true}, surrounding whitespace is stripped from unquoted fields and whitespace
     * immediately after a separator is skipped.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CsvParser parser = new CsvParser(',', '"', '\\', false, true);
     * boolean ignoreWs = parser.isIgnoreLeadingWhitespace();   // returns true
     * }</pre>
     *
     * @return {@code true} if leading (and trailing) whitespace around unquoted fields is ignored
     */
    public boolean isIgnoreLeadingWhitespace() {
        return ignoreLeadingWhitespace;
    }

    /**
     * Returns whether this parser ignores quoted-region protection.
     * When {@code true}, delimiting quote characters are consumed and quoted regions do not protect
     * separators or escapes; some quotes embedded in unquoted text are retained as literal data.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CsvParser parser = new CsvParser(',', '"', '\\', false, true, true);
     * boolean ignoreQuotes = parser.isIgnoreQuotations();   // returns true
     * }</pre>
     *
     * @return {@code true} if quotation characters do not establish quoted regions
     */
    public boolean isIgnoreQuotations() {
        return ignoreQuotations;
    }

    /**
     * Parses a CSV line into a list of fields.
     * This method handles quoted fields, escaped characters, and separators according
     * to the parser's configuration.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CsvParser parser = new CsvParser();
     * List<String> fields = parser.parseLine("John,\"Doe, Jr.\",30,\"New York\"");
     * // Result: ["John", "Doe, Jr.", "30", "New York"]
     * }</pre>
     *
     * @param nextLine the CSV line to be parsed; may be {@code null}
     * @return a {@code List} of parsed field values; an empty list if {@code nextLine} is {@code null}
     * @throws ParsingException if the line contains an unterminated quoted field
     * @see #parseLineInto(String, Collection)
     */
    public List<String> parseLine(final String nextLine) throws ParsingException {
        return parseLine(nextLine, null);
    }

    /**
     * Parses a CSV line into an array of fields.
     * This is a convenience method equivalent to {@link #parseLine(String)} that returns an array
     * instead of a {@code List}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CsvParser parser = new CsvParser();
     * String[] fields = parser.parseLineToArray("a,b,c");
     * // Result: ["a", "b", "c"]
     * }</pre>
     *
     * @param nextLine the CSV line to be parsed; may be {@code null}
     * @return an array of parsed field values; an empty array if {@code nextLine} is {@code null}
     * @throws ParsingException if the line contains an unterminated quoted field
     * @see #parseLineInto(String, String[])
     */
    public String[] parseLineToArray(final String nextLine) throws ParsingException {
        if (nextLine == null) {
            return N.EMPTY_STRING_ARRAY;
        }

        final List<String> ret = parseLine(nextLine, null);

        return ret.toArray(N.EMPTY_STRING_ARRAY);
    }

    /**
     * Parses a CSV line into a pre-allocated array.
     * Parsed field values are written into {@code output} starting at index 0.
     * This variant avoids array allocation and is useful when parsing many lines
     * that have the same, known number of fields.
     *
     * <p><b>Slots beyond the parsed field count keep their previous contents</b>, and this method reports no
     * count, so a reused array can hold stale values from an earlier, longer line; clear it first when lines may
     * have fewer fields. Fields are stored as they are parsed: unlike {@link #parseLineInto(String, Collection)},
     * a line that fails with {@link ParsingException} or {@link ArrayIndexOutOfBoundsException} may already have
     * overwritten the leading slots.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CsvParser parser = new CsvParser();
     * String[] output = new String[4];
     * parser.parseLineInto("a,b,c,d", output);
     * // output now contains: ["a", "b", "c", "d"]
     * parser.parseLineInto("x,y", output);
     * // output now contains: ["x", "y", "c", "d"] - slots 2 and 3 are left over from the previous line
     * }</pre>
     *
     * @param nextLine the CSV line to be parsed; may be {@code null} (no values are written to {@code output})
     * @param output the pre-allocated array to receive parsed field values; must not be {@code null}
     * @throws IllegalArgumentException if {@code output} is {@code null}.
     * @throws ArrayIndexOutOfBoundsException if {@code output} is too small to hold all parsed fields
     * @throws ParsingException if the line contains an unterminated quoted field
     * @see #parseLineToArray(String)
     * @see #parseLineInto(String, Collection)
     */
    public void parseLineInto(final String nextLine, final String[] output) throws IllegalArgumentException, ArrayIndexOutOfBoundsException, ParsingException {
        N.checkArgNotNull(output, cs.output);

        parseLine(nextLine, output);
    }

    /**
     * Parses a CSV line and appends the fields to the provided collection.
     * Existing elements in {@code output} are left in place. This is useful when
     * accumulating fields from several lines, or when a specific collection type is required.
     * Parsing completes before fields are appended, so malformed CSV leaves the collection unchanged.
     * If the collection rejects an insertion, earlier fields may already have been appended.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CsvParser parser = new CsvParser();
     * List<String> all = new ArrayList<>();
     * parser.parseLineInto("a,b", all);
     * parser.parseLineInto("c,d", all);
     * // all now contains: ["a", "b", "c", "d"]
     * }</pre>
     *
     * @param nextLine the CSV line to be parsed; may be {@code null} (no values are added to {@code output})
     * @param output the collection to receive parsed field values; must not be {@code null}
     * @throws IllegalArgumentException if {@code output} is {@code null}, or the collection rejects a field's value
     * @throws ParsingException if the line contains an unterminated quoted field
     * @throws UnsupportedOperationException if {@code output} rejects insertion (for example an immutable or
     *         fixed-size collection) and at least one field is produced.
     * @throws ClassCastException if the collection's element type restrictions reject a parsed field
     * @throws IllegalStateException if the collection cannot accept a field because of an insertion restriction such as capacity
     * @see #parseLine(String)
     * @see #parseLineInto(String, String[])
     */
    public void parseLineInto(final String nextLine, final Collection<String> output)
            throws IllegalArgumentException, ParsingException, UnsupportedOperationException, ClassCastException, IllegalStateException {
        N.checkArgNotNull(output, cs.output);

        if (nextLine == null) {
            return;
        }

        // Parse fully first so a ParsingException leaves output unchanged, then append.
        output.addAll(parseLine(nextLine));
    }

    /**
     * Parses a CSV line and returns the parsed fields, optionally writing them into a pre-allocated array.
     *
     * <p>If {@code output} is {@code null}, the parsed values are collected into a new {@code List} which
     * is returned. If {@code output} is not {@code null}, parsed values are written into it starting at
     * index 0 and {@code null} is returned. If {@code nextLine} is {@code null}, an empty list is returned
     * (and {@code output} is not written to).</p>
     *
     * @param nextLine the CSV line to parse; may be {@code null}
     * @param output an optional pre-allocated array to receive parsed values; may be {@code null}
     * @return the {@code List} of parsed field values when {@code output} is {@code null};
     *         {@code null} when {@code output} is provided; an empty list if {@code nextLine} is {@code null}
     * @throws ArrayIndexOutOfBoundsException if {@code output} is non-{@code null} and too small to hold all parsed fields
     * @throws ParsingException if the line contains an unterminated quoted field
     */
    protected List<String> parseLine(final String nextLine, final String[] output) throws ArrayIndexOutOfBoundsException, ParsingException {
        if (nextLine == null) {
            return N.emptyList();
        }

        final int len = nextLine.length();
        final List<String> tokensOnThisLine = output == null ? new ArrayList<>() : null;

        final boolean hasQuotes = quoteChar != NULL_CHARACTER && nextLine.indexOf(quoteChar) >= 0;
        StringBuilder buffer = null;

        try {
            int field = 0;
            int start = 0;

            while (true) {
                start = skipPadding(nextLine, start);
                final int delimiter;
                // In the default dialect a quote following unquoted data is itself data.
                // With ignoreQuotations enabled, delimiter quotes are still consumed.
                if (!hasQuotes || (!strictQuotes && !ignoreQuotations && (start == len || nextLine.charAt(start) != quoteChar))) {
                    final int next = nextLine.indexOf(separator, start);
                    delimiter = next < 0 ? len : next;
                    int end = delimiter;

                    if (ignoreLeadingWhitespace && !strictQuotes) {
                        while (end > start && Character.isWhitespace(nextLine.charAt(end - 1))) {
                            end--;
                        }
                    }

                    storeField(tokensOnThisLine, output, field, strictQuotes ? Strings.EMPTY : nextLine.substring(start, end));
                } else {
                    // An unescaped quoted field is a single slice even when it contains
                    // separators. A doubled quote, suffix or custom escape needs the full parser.
                    final boolean startsQuoted = !ignoreQuotations && start < len && nextLine.charAt(start) == quoteChar;
                    final int close = startsQuoted ? nextLine.indexOf(quoteChar, start + 1) : -1;
                    if (startsQuoted && close < 0) {
                        throw unterminatedField(nextLine);
                    }

                    final int after = close < 0 ? -1 : skipPadding(nextLine, close + 1);

                    if (close >= 0 && (after == len || nextLine.charAt(after) == separator)
                            && (escape == NULL_CHARACTER || nextLine.indexOf(escape, start + 1, close) < 0)) {
                        storeField(tokensOnThisLine, output, field, nextLine.substring(start + 1, close));
                        delimiter = after;
                    } else {
                        if (buffer == null) {
                            buffer = Objectory.createStringBuilder();
                        } else {
                            buffer.setLength(0);
                        }

                        delimiter = parseMixedField(nextLine, start, buffer, tokensOnThisLine, output, field);
                    }
                }

                if (delimiter == len) {
                    return tokensOnThisLine;
                }

                field++;
                start = delimiter + 1;
            }
        } finally {
            if (buffer != null) {
                Objectory.recycle(buffer);
            }
        }
    }

    // A whitespace separator still marks an empty field. A whitespace quote is
    // syntax too, unless quote handling was explicitly disabled.
    private int skipPadding(final String line, int index) {
        if (ignoreLeadingWhitespace) {
            while (index < line.length()) {
                final char ch = line.charAt(index);
                if (ch == separator || (!ignoreQuotations && ch == quoteChar) || !Character.isWhitespace(ch)) {
                    break;
                }
                index++;
            }
        }

        return index;
    }

    // Parse one field that can contain several quoted regions, literal quotes or escapes.
    // Only publish completed fields so a failed array write preserves the earlier slots.
    private int parseMixedField(final String line, final int start, final StringBuilder buffer, final List<String> fields, final String[] output,
            final int field) {
        final int len = line.length();
        boolean inQuotes = false;
        boolean quoted = false;
        int i = start;

        for (; i < len; i++) {
            final char c = line.charAt(i);

            if (escape != NULL_CHARACTER && c == escape) {
                if (inQuotes && i + 1 < len && (line.charAt(i + 1) == quoteChar || line.charAt(i + 1) == escape)) {
                    buffer.append(line.charAt(++i));
                } else if (!strictQuotes || inQuotes) {
                    buffer.append(c);
                }
            } else if (c == quoteChar) {
                if (ignoreQuotations) {
                    // Keep a quote only after field data and before a non-separator character.
                    if (!strictQuotes && !buffer.isEmpty() && i + 1 < len && line.charAt(i + 1) != separator) {
                        buffer.append(c);
                    }
                } else if (inQuotes && i + 1 < len && line.charAt(i + 1) == quoteChar) {
                    buffer.append(line.charAt(++i));
                } else if (inQuotes) {
                    // A suffix such as the unquoted text in "clean"dirty does not keep the field open.
                    inQuotes = false;
                    final int next = skipPadding(line, i + 1);

                    if (next == len || line.charAt(next) == separator) {
                        i = next;
                        break;
                    }
                } else if (!strictQuotes && !buffer.isEmpty()) {
                    buffer.append(c);
                } else {
                    quoted = true;
                    inQuotes = true;
                }
            } else if (c == separator && !inQuotes) {
                break;
            } else if (!strictQuotes || inQuotes) {
                int end = i + 1;
                while (end < len) {
                    final char ch = line.charAt(end);
                    if ((escape != NULL_CHARACTER && ch == escape) || ch == quoteChar || (ch == separator && !inQuotes)) {
                        break;
                    }
                    end++;
                }

                buffer.append(line, i, end);
                i = end - 1;
            }
        }

        if (inQuotes) {
            throw unterminatedField(line);
        }

        storeField(fields, output, field, !quoted && ignoreLeadingWhitespace ? stripToString(buffer) : buffer.toString());
        return i;
    }

    private static ParsingException unterminatedField(final String line) {
        return new ParsingException("Un-terminated quoted field at end of CSV line: " + recordPreview(line));
    }

    /**
     * Returns the content of {@code sb} without leading and trailing whitespace (as defined by
     * {@link Character#isWhitespace(char)}), equal to {@code Strings.strip(sb.toString())}.
     *
     * <p>The stripped range is taken from the builder directly, so a field with surrounding
     * whitespace builds one {@code String} instead of a full copy followed by a trimmed one.</p>
     *
     * @param sb the builder holding the current field
     * @return the stripped field value
     */
    private static String stripToString(final StringBuilder sb) {
        final int len = sb.length();
        int start = 0;
        int end = len;

        while (start < end && Character.isWhitespace(sb.charAt(start))) {
            start++;
        }

        while (end > start && Character.isWhitespace(sb.charAt(end - 1))) {
            end--;
        }

        return start == 0 && end == len ? sb.toString() : sb.substring(start, end);
    }

    private static void storeField(final List<String> fields, final String[] output, final int index, final String value) {
        if (output == null) {
            fields.add(value);
        } else {
            output[index] = value;
        }
    }
}
