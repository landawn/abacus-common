/*
 * Copyright (c) 2015, Haiyang Li.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.landawn.abacus.util;

import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.NavigableSet;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Predicate;

import com.landawn.abacus.annotation.MayReturnNull;
import com.landawn.abacus.annotation.SuppressFBWarnings;
import com.landawn.abacus.exception.ParsingException;
import com.landawn.abacus.exception.UncheckedIOException;
import com.landawn.abacus.parser.JsonDeserConfig;
import com.landawn.abacus.parser.JsonParser;
import com.landawn.abacus.parser.JsonSerConfig;
import com.landawn.abacus.parser.ParserFactory;
import com.landawn.abacus.parser.ParserUtil;
import com.landawn.abacus.parser.ParserUtil.BeanInfo;
import com.landawn.abacus.parser.ParserUtil.PropInfo;
import com.landawn.abacus.type.Type;
import com.landawn.abacus.util.function.Callable;
import com.landawn.abacus.util.function.TriConsumer;
import com.landawn.abacus.util.stream.ObjIteratorEx;
import com.landawn.abacus.util.stream.Stream;

/**
 * Utilities for loading CSV records into a {@link Dataset}, mapping them lazily into a stream, and
 * converting between CSV and JSON arrays of objects. Overloads support column selection, raw-row
 * filtering, pagination, and optional type inference from a bean or an explicit type map.
 *
 * <p>The built-in {@link #CSV_HEADER_PARSER} and {@link #CSV_LINE_PARSER} read logical CSV records,
 * preserving CR, LF and CRLF inside quoted fields exactly. An unclosed quoted field at end of input,
 * or a data row with more fields than the header has columns, raises {@link ParsingException}. A data row
 * with fewer fields than the header has columns is accepted; the missing values are {@code null}.
 * Offsets and counts refer to data records, not their physical lines.
 * Header and row framing are selected independently: other parser callbacks (including wrappers around
 * the built-ins, explicit legacy dialects, splitter and JSON callbacks) continue to receive one physical
 * line at a time. Field parsing otherwise follows {@link CsvParser}'s documented dialect.</p>
 *
 * <p><b>Resource ownership:</b> overloads accepting a {@link Reader} or {@link Writer} do not close
 * that caller-owned object. Reader-backed stream overloads expose an explicit close flag; file-backed
 * streams own their reader and close it when the stream is closed. Input is read in blocks, so an operation
 * that stops before the end of the input (an {@code offset}/{@code count} limit, an exception, or a stream
 * that is not fully consumed) may have read the caller's reader past the last record it returned.</p>
 *
 * <p><b>Column-selection convention:</b> a {@code null} {@code selectColumnNames}/{@code selectCsvHeaders} means &quot;not specified&quot; and selects ALL columns; an empty collection is an explicit selection of NO columns (a zero-column result). See the library null/empty selection convention.</p>
 *
 * <p><b>Input mutability:</b> input collections and maps passed to {@code CsvUtil} methods (such as
 * {@code selectColumnNames}, {@code selectCsvHeaders}, or column type maps, including in lazy
 * {@code stream} overloads) are not defensively snapshotted against caller mutation and should not be
 * modified during the method call or while a returned stream is being traversed; otherwise, unexpected
 * behavior or results may occur.</p>
 *
 * <p><b>Selected columns keep the CSV header's order,</b> not the order of {@code selectColumnNames}: selecting
 * {@code ["c", "a"]} from the header {@code a,b,c} yields the columns {@code a, c} - in a loaded {@link Dataset},
 * in stream elements (arrays, collections and maps), in {@code csvToJson} objects, and in the column-name list and
 * row data passed to a row mapper or row extractor. {@code jsonToCsv} is different: it writes the
 * {@code selectCsvHeaders} columns in the order given.</p>
 *
 * <p><b>Row filters see the whole raw row:</b> the {@code String[]} passed to a {@code rowFilter} holds every
 * header column, in header order, as unconverted text - column selection and type conversion are applied only
 * to the rows the filter accepts. With the header {@code id,name,age} and the selection {@code ["name", "age"]},
 * {@code row[2]} is {@code age} and {@code row[0]} is the unselected {@code id}. {@code offset} is applied before
 * the filter and {@code count} limits the rows it accepts.</p>
 *
 * <p><b>Byte-order mark:</b> a UTF-8 BOM at the start of the input is stripped from the header line before it is
 * parsed, so the first column is named {@code "id"} rather than {@code "<U+FEFF>id"}. A UTF-8 CSV file
 * may begin with this BOM; without stripping it, selecting that column by name fails. Data rows are not scanned for a
 * BOM, since one can only legitimately appear at the very start of a stream.</p>
 *
 * <p><b>{@code null} fields:</b> CSV has no null token.
 * {@link #writeField(BufferedCsvWriter, Type, Object)} writes a {@code null} value as the unquoted
 * four-character literal {@code null}, so a JSON {@code null} converted by {@code jsonToCsv} comes back from
 * {@code csvToJson} as the four-character {@code String} {@code "null"}, not as {@code null}; it is also
 * indistinguishable from a genuine {@code String} value {@code "null"}, which is written quoted and whose
 * quotes the parser strips. {@code null} values therefore do not survive a {@code jsonToCsv}/{@code csvToJson}
 * round trip.</p>
 *
 * <p><b>File destinations are replaced, never truncated in place.</b> Every {@code File} sink of
 * {@code csvToJson}/{@code jsonToCsv} (including the {@code CsvConverter} builder) writes to a sibling
 * temporary file and moves it onto the destination only after writing and closing the new content succeeds.
 * Failures before replacement leave the previous file intact. Atomic replacement is attempted first;
 * if unsupported, replacement uses a non-atomic move whose failure may affect the destination.
 * This needs write access to the destination's directory and transiently uses space for both
 * copies; and because the destination is replaced rather than rewritten, an existing destination's
 * permissions, hard links and (on POSIX) ownership are not carried over, and a destination that is a
 * symbolic link is replaced by a regular file. The {@code Writer} overloads are unaffected: they write
 * straight to the caller's sink, which this class neither owns nor closes.</p>
 *
 * @see Dataset
 * @see CsvParser
 * @see com.landawn.abacus.util.stream.Stream
 * @see com.landawn.abacus.parser.JsonParser
 * @see com.landawn.abacus.annotation.Column
 * @see <a href="https://tools.ietf.org/html/rfc4180">RFC 4180: CSV Format Specification</a>
 */
public final class CsvUtil {
    private CsvUtil() {
        // Utility class
    }

    /** JSON parser used for parsing JSON data within CSV operations. */
    static final JsonParser jsonParser = ParserFactory.createJsonParser();

    /** JSON deserialization configuration for deserializing String element types. */
    static final JsonDeserConfig jdc = JsonDeserConfig.create().setElementType(String.class);

    /** Comma splitter with trimmed results, backing the {@code *_BY_SPLITTER} parsers. */
    static final Splitter lineSplitter = Splitter.with(',').trimResults();

    /** Shared stateless parser backing {@link #CSV_HEADER_PARSER} and {@link #CSV_LINE_PARSER}. */
    static final CsvParser csvParser = new CsvParser();

    /** Number of written rows between intermediate writer flushes. */
    static final int BATCH_SIZE_FOR_FLUSH = 1000;

    /**
     * Default CSV header parser function that uses the internal CsvParser.
     * This parser handles quoted fields and escape characters according to CSV standards.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] headers = CSV_HEADER_PARSER.apply("Name,Age,\"Address, City\"");
     * // Result: ["Name", "Age", "Address, City"]
     * }</pre>
     *
     */
    public static final Function<String, String[]> CSV_HEADER_PARSER = csvParser::parseLineToArray;

    /**
     * Default CSV line parser that parses a line into an existing array.
     * This parser handles quoted fields and escape characters according to CSV standards.
     * A row with more fields than the array has slots throws {@link ArrayIndexOutOfBoundsException} (the loaders
     * in this class report it as {@link ParsingException}); slots beyond the field count keep whatever the array
     * already held, so clear a reused array first (the loaders in this class do so before every record).
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] row = new String[3];
     * CSV_LINE_PARSER.accept("John,30,\"New York, NY\"", row);
     * // row contains: ["John", "30", "New York, NY"]
     * }</pre>
     *
     */
    public static final BiConsumer<String, String[]> CSV_LINE_PARSER = csvParser::parseLineInto;

    /**
     * CSV header parser that uses a simple splitter approach.
     * This parser splits by comma and removes surrounding quotes from fields.
     * It's faster but less robust than the default parser for standard CSV files.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] headers = CSV_HEADER_PARSER_BY_SPLITTER.apply("\"Name\",\"Age\",\"City\"");
     * // Result: ["Name", "Age", "City"]
     * }</pre>
     *
     */
    public static final Function<String, String[]> CSV_HEADER_PARSER_BY_SPLITTER = it -> {
        final String[] strs = lineSplitter.splitToArray(it);
        int subStrLen = 0;

        for (int i = 0, len = strs.length; i < len; i++) {
            subStrLen = N.len(strs[i]);

            if (subStrLen > 1 && strs[i].charAt(0) == '"' && strs[i].charAt(subStrLen - 1) == '"') {
                strs[i] = strs[i].substring(1, subStrLen - 1);
            }
        }

        return strs;
    };

    /**
     * CSV line parser that uses a simple splitter approach.
     * This parser splits by comma and removes surrounding quotes from fields.
     * It's faster but less robust than the default parser for standard CSV files.
     *
     * <p><b>A row with more fields than {@code output} has slots is truncated, not rejected.</b> Like
     * {@link Splitter#splitInto(CharSequence, String[])}, this parser stores only the
     * first {@code output.length} results, so the overflow fields of a ragged row are dropped with no exception
     * and no log. {@link #CSV_LINE_PARSER} throws {@link ArrayIndexOutOfBoundsException} when called directly
     * (which {@code CsvUtil} loaders, streams, and {@link CsvRecordReader} report as {@link ParsingException},
     * {@code "CSV data row has more fields than the expected N column(s)"}) for the same row, so installing this parser with
     * {@link #setLineParser(BiConsumer)} trades that ragged-row check for speed. Slots beyond the field count
     * keep whatever the array already held; the loaders in this class clear the row buffer before every record.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] row = new String[3];
     * CSV_LINE_PARSER_BY_SPLITTER.accept("\"John\",\"30\",\"NYC\"", row);
     * // row contains: ["John", "30", "NYC"]
     *
     * String[] tooShort = new String[2];
     * CSV_LINE_PARSER_BY_SPLITTER.accept("1,2,3", tooShort);
     * // tooShort contains: ["1", "2"] - the third field is discarded silently
     * }</pre>
     *
     */
    public static final BiConsumer<String, String[]> CSV_LINE_PARSER_BY_SPLITTER = (it, output) -> {
        N.checkArgNotNull(output, cs.output);

        final ObjIterator<String> iter = lineSplitter.iterate(it);

        for (int i = 0, len = output.length; i < len && iter.hasNext(); i++) {
            final String subStr = iter.next();
            final int subStrLen = N.len(subStr);

            if (subStrLen > 1 && subStr.charAt(0) == '"' && subStr.charAt(subStrLen - 1) == '"') {
                output[i] = subStr.substring(1, subStrLen - 1);
            } else {
                output[i] = subStr;
            }
        }
    };

    /**
     * CSV header parser that expects JSON array format.
     * This parser treats each line as a JSON array of strings.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] headers = CSV_HEADER_PARSER_IN_JSON.apply("[\"Name\",\"Age\",\"City\"]");
     * // Result: ["Name", "Age", "City"]
     * }</pre>
     *
     */
    public static final Function<String, String[]> CSV_HEADER_PARSER_IN_JSON = line -> jsonParser.parse(line, jdc, String[].class);

    /**
     * CSV line parser that expects JSON array format.
     * This parser treats each line as a JSON array of strings.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String[] row = new String[3];
     * CSV_LINE_PARSER_IN_JSON.accept("[\"John\",\"30\",\"NYC\"]", row);
     * // row contains: ["John", "30", "NYC"]
     * }</pre>
     *
     */
    public static final BiConsumer<String, String[]> CSV_LINE_PARSER_IN_JSON = (line, output) -> jsonParser.parseInto(line, jdc, output);

    private static final Function<String, String[]> defaultCsvHeaderParser = CSV_HEADER_PARSER;

    private static final BiConsumer<String, String[]> defaultCsvLineParser = CSV_LINE_PARSER;

    private static final ThreadLocal<Function<String, String[]>> csvHeaderParser_TL = new ThreadLocal<>();
    private static final ThreadLocal<BiConsumer<String, String[]>> csvLineParser_TL = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> isBackSlashEscapeCharForWrite_TL = new ThreadLocal<>();

    /**
     * Sets the CSV header parser for the current thread.
     * This allows customization of how CSV headers are parsed on a per-thread basis.
     * The parser will remain active for the current thread until reset.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Use JSON format for headers in current thread
     * CsvUtil.setHeaderParser(CsvUtil.CSV_HEADER_PARSER_IN_JSON);
     * try {
     *     Dataset ds = CsvUtil.load(file);   // will use JSON parser
     * } finally {
     *     CsvUtil.resetHeaderParser();          // Reset to default
     * }
     * }</pre>
     *
     * @param parser the Function to set as the CSV header parser
     * @throws IllegalArgumentException if {@code parser} is {@code null}.
     * @see #resetHeaderParser()
     * @see #getCurrentHeaderParser()
     * @see #setLineParser(BiConsumer)
     */
    public static void setHeaderParser(final Function<String, String[]> parser) throws IllegalArgumentException {
        N.checkArgNotNull(parser, cs.parser);

        if (parser == defaultCsvHeaderParser) {
            csvHeaderParser_TL.remove();
        } else {
            csvHeaderParser_TL.set(parser);
        }
    }

    /**
     * Sets the CSV line parser for the current thread.
     * This allows customization of how CSV data lines are parsed on a per-thread basis.
     * The parser will remain active for the current thread until reset.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Use splitter for simple CSV files in current thread
     * CsvUtil.setLineParser(CsvUtil.CSV_LINE_PARSER_BY_SPLITTER);
     * try {
     *     Dataset ds = CsvUtil.load(file);   // will use splitter parser
     * } finally {
     *     CsvUtil.resetLineParser();            // Reset to default
     * }
     * }</pre>
     *
     * @param parser the BiConsumer to set as the CSV line parser
     * @throws IllegalArgumentException if {@code parser} is {@code null}.
     * @see #resetLineParser()
     * @see #getCurrentLineParser()
     * @see #setHeaderParser(Function)
     */
    public static void setLineParser(final BiConsumer<String, String[]> parser) throws IllegalArgumentException {
        N.checkArgNotNull(parser, cs.parser);

        if (parser == defaultCsvLineParser) {
            csvLineParser_TL.remove();
        } else {
            csvLineParser_TL.set(parser);
        }
    }

    /**
     * Resets the CSV header parser to the default parser for the current thread.
     * After calling this method, the thread will use the standard CSV header parser.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Use JSON format for headers in current thread
     * CsvUtil.setHeaderParser(CsvUtil.CSV_HEADER_PARSER_IN_JSON);
     * try {
     *     Dataset ds = CsvUtil.load(file);   // will use JSON parser
     * } finally {
     *     CsvUtil.resetHeaderParser();          // Reset to default
     * }
     * }</pre>
     *
     * @see #setHeaderParser(Function)
     * @see #getCurrentHeaderParser()
     * @see #resetLineParser()
     */
    public static void resetHeaderParser() {
        csvHeaderParser_TL.remove();
    }

    /**
     * Resets the CSV line parser to the default parser for the current thread.
     * After calling this method, the thread will use the standard CSV line parser.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Use splitter for simple CSV files in current thread
     * CsvUtil.setLineParser(CsvUtil.CSV_LINE_PARSER_BY_SPLITTER);
     * try {
     *     Dataset ds = CsvUtil.load(file);   // will use splitter parser
     * } finally {
     *     CsvUtil.resetLineParser();            // Reset to default
     * }
     * }</pre>
     *
     * @see #setLineParser(BiConsumer)
     * @see #getCurrentLineParser()
     * @see #resetHeaderParser()
     */
    public static void resetLineParser() {
        csvLineParser_TL.remove();
    }

    /**
     * Returns the CSV header parser currently active in the current thread.
     * This will be either a custom parser set via setHeaderParser() or the default parser.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Function<String, String[]> currentParser = CsvUtil.getCurrentHeaderParser();
     * String[] headers = currentParser.apply("Name,Age,City");
     * }</pre>
     *
     * @return the current CSV header parser as a Function that takes a String and returns a String array
     * @see #setHeaderParser(Function)
     * @see #resetHeaderParser()
     * @see #getCurrentLineParser()
     */
    public static Function<String, String[]> getCurrentHeaderParser() {
        final Function<String, String[]> parser = csvHeaderParser_TL.get();
        return parser != null ? parser : defaultCsvHeaderParser;
    }

    /**
     * Returns the CSV line parser currently active in the current thread.
     * This will be either a custom parser set via setLineParser() or the default parser.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BiConsumer<String, String[]> currentParser = CsvUtil.getCurrentLineParser();
     * String[] row = new String[3];
     * currentParser.accept("John,30,NYC", row);
     * }</pre>
     *
     * @return the current CSV line parser as a BiConsumer that takes a String and a String array
     * @see #setLineParser(BiConsumer)
     * @see #resetLineParser()
     * @see #getCurrentHeaderParser()
     */
    public static BiConsumer<String, String[]> getCurrentLineParser() {
        final BiConsumer<String, String[]> parser = csvLineParser_TL.get();
        return parser != null ? parser : defaultCsvLineParser;
    }

    /**
     * Parses a single CSV data line into {@code output} using the given line parser, translating a
     * ragged-row overflow (a data row with more fields than the header/output array) from a raw
     * {@link IndexOutOfBoundsException} into a {@link ParsingException} that names the offending line and
     * the expected column count. All other parser exceptions propagate unchanged.
     *
     * @param lineParser splits {@code line} into {@code output}
     * @param line the raw CSV data line, used in the exception message
     * @param output the per-row buffer to fill; its length is the expected column count
     * @throws ParsingException if the row parser reports an out-of-bounds field index, including a row with more fields than {@code output} can hold.
     * @throws RuntimeException if {@code lineParser} throws another unchecked exception.
     */
    private static void parseRow(final BiConsumer<String, String[]> lineParser, final String line, final String[] output)
            throws ParsingException, RuntimeException {
        try {
            lineParser.accept(line, output);
        } catch (final IndexOutOfBoundsException e) {
            throw new ParsingException("CSV data row has more fields than the expected " + output.length + " column(s): " + line, e);
        }
    }

    /**
     * Decides whether a column selection can be ignored because it already names the whole header, letting the
     * callers skip the per-column selection bookkeeping - and the name validation that goes with it.
     *
     * <p>The comparison is on <i>distinct</i> names. A header with a repeated name has fewer distinct names than
     * columns, so a same-sized selection can contain every title and still name a column the header does not
     * have - {@code ["a", "zzz"]} against the header {@code a,a}. A {@code containsAll} test took the shortcut
     * for that selection and skipped the name validation; the load still failed, but on the <i>duplicated
     * header</i> further in ("Duplicated column names found in: [a, a]") rather than on the name the caller got
     * wrong. Comparing distinct sets reports {@code zzz} instead.</p>
     *
     * @param selectColumnNames the requested columns; {@code null} means "not specified", i.e. every column
     * @param titles the parsed CSV header
     * @return {@code true} if every column is selected and no selected name needs to be validated against the header
     *         (a caller that also validates names against something else, such as a bean's properties, must still
     *         tell an explicit whole-header selection from a {@code null} one)
     */
    private static boolean selectsWholeHeader(final Collection<String> selectColumnNames, final String[] titles) {
        if (selectColumnNames == null) {
            return true;
        }
        if (selectColumnNames.size() != titles.length) {
            return false;
        }
        final Set<String> selectSet = N.newHashSet(selectColumnNames);
        if (selectSet.size() == titles.length) {
            for (final String title : titles) {
                if (!selectSet.remove(title)) {
                    return false;
                }
            }
            return true;
        }
        // When either side contains duplicate names, require matching multiplicities so ("a,b,b", ["a","a","b"])
        // is not misclassified as selecting the whole header.
        return N.newMultiset(selectColumnNames).equals(N.newMultiset(Arrays.asList(titles)));
    }

    /**
     * Returns the per-column mask for {@link CsvRecordReader#parseRecordInto(BiConsumer, String[], boolean[])}: the selected
     * columns when {@code rowFilter} is the always-true filter, since then nothing reads an unselected field and it need not
     * be built; otherwise {@code null} (build every field: a row filter sees the whole raw row).
     *
     * @param rowFilter the caller's row filter
     * @param isColumnSelected the selected columns, or {@code null} if every column is used
     * @return {@code isColumnSelected} or {@code null}
     */
    private static boolean[] neededColumns(final Predicate<? super String[]> rowFilter, final boolean[] isColumnSelected) {
        return isColumnSelected != null && (N.equals(rowFilter, Fn.alwaysTrue()) || N.equals(rowFilter, Fnn.alwaysTrue())) ? isColumnSelected : null;
    }

    /**
     * Builds the exception for a column selection that names columns the CSV header does not contain.
     *
     * @param missingColumnNames the names that were NOT matched against the header - not the whole selection
     * @param titles the parsed CSV header
     * @return the exception to throw, naming the missing columns and the header that was searched
     */
    private static IllegalArgumentException columnsNotFoundInHeader(final Collection<String> missingColumnNames, final String[] titles) {
        return new IllegalArgumentException("Column(s) " + missingColumnNames + " not found in CSV header: " + N.toString(titles));
    }

    /**
     * Validates selected dataset column names immediately after header parsing so invalid headers (null, empty, or
     * duplicated column names) fail before reading/converting rows or looking up column metadata on null-hostile maps.
     */
    private static void validateDatasetColumnNames(final List<String> columnNameList) throws IllegalArgumentException {
        N.checkArgument(!N.anyEmpty(columnNameList), "Empty column name found in: {}", columnNameList);
        N.checkArgument(!N.containsDuplicates(columnNameList), "Duplicated column names found in: {}", columnNameList);
    }

    /**
     * Removes a leading UTF-8 byte-order mark from the header line.
     *
     * <p>A BOM is a byte-order signal, not data, but a {@code Reader} over a UTF-8 stream surfaces it as a
     * leading {@code U+FEFF} character. Left in place it becomes part of the first column's name, so
     * {@code load(file, List.of("id", ...))} rejected every Excel-produced CSV with
     * {@code Column(s) [id] not found in CSV header: [<U+FEFF>id, ...]}. Only the header line needs this: a
     * BOM can appear only at the start of the stream.</p>
     *
     * @param headerLine the first line read from the CSV source; may be {@code null} or empty
     * @return {@code headerLine} without a leading {@code U+FEFF}, or {@code headerLine} unchanged
     */
    private static String stripByteOrderMark(final String headerLine) {
        return Strings.isNotEmpty(headerLine) && headerLine.charAt(0) == '\uFEFF' ? headerLine.substring(1) : headerLine;
    }

    /**
     * Configures CSV write operations in the current thread to use backslash ({@code \}) as the
     * escape character instead of the default RFC 4180 doubling of the quote character.
     * This setting is thread-local and remains active until {@link #resetEscapeCharForWrite()} is called.
     * It changes writing only. To read this dialect, configure both header and line parsers with
     * a {@code new CsvParser(',', '"', '\\')} instance via {@link #setHeaderParser(Function)} and
     * {@link #setLineParser(BiConsumer)}; the default readers treat backslashes literally.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CsvUtil.setEscapeCharToBackSlashForWrite();
     * try {
     *     // Write CSV with backslash escaping
     * } finally {
     *     CsvUtil.resetEscapeCharForWrite();   // Reset to default
     * }
     * }</pre>
     *
     * @see #resetEscapeCharForWrite()
     */
    public static void setEscapeCharToBackSlashForWrite() {
        isBackSlashEscapeCharForWrite_TL.set(true);
    }

    /**
     * Resets the escape character for CSV writing in the current thread back to the default
     * (RFC 4180 quote-doubling). This is the inverse of {@link #setEscapeCharToBackSlashForWrite()}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * CsvUtil.setEscapeCharToBackSlashForWrite();
     * try {
     *     CsvUtil.jsonToCsv(new File("data.json"), new File("data.csv"));
     * } finally {
     *     CsvUtil.resetEscapeCharForWrite();   // Back to default
     * }
     * }</pre>
     *
     * @see #setEscapeCharToBackSlashForWrite()
     */
    public static void resetEscapeCharForWrite() {
        isBackSlashEscapeCharForWrite_TL.remove();
    }

    /**
     * Returns whether CSV writing in the current thread escapes with a backslash instead of the
     * default RFC 4180 quote-doubling.
     *
     * @return {@code true} if {@link #setEscapeCharToBackSlashForWrite()} is in effect for this thread
     */
    static boolean isBackSlashEscapeCharForWrite() {
        return Boolean.TRUE.equals(isBackSlashEscapeCharForWrite_TL.get());
    }

    /** Serialization settings shared by all field writes: ISO-8601 timestamps and double-quoted strings. */
    @SuppressWarnings("deprecation")
    static final JsonSerConfig config = JsonSerConfig.create().setDateTimeFormat(DateTimeFormat.ISO_8601_TIMESTAMP).setStringQuotation(SK._DOUBLE_QUOTE);

    /** Cached {@code String} type handle, used as the default/fallback column type. */
    static final Type<String> strType = Type.of(String.class);

    /** Cached {@code Map<String, Object>} type handle used for streaming JSON object rows in {@code jsonToCsv}. */
    static final Type<Map<String, Object>> strObjMapType = Type.ofMap(String.class, Object.class);

    /**
     * Writes a single field value to a CSV writer with appropriate formatting and escaping.
     * This method handles {@code null} values, quotable types, and proper character escaping.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * BufferedCsvWriter writer = Objectory.createBufferedCsvWriter(outputWriter);
     * try {
     *     CsvUtil.writeField(writer, Type.of(String.class), "Hello, World");
     *     CsvUtil.writeField(writer, Type.of(Integer.class), 42);
     *     CsvUtil.writeField(writer, null, null);   // Writes the literal text "null"
     *     writer.flush();
     * } finally {
     *     Objectory.recycle(writer);
     * }
     * }</pre>
     *
     * @param writer the BufferedCsvWriter to write to
     * @param type the Type of the value, may be {@code null} (the type is then inferred from the value's runtime class,
     *        or {@link String} if the value is also {@code null})
     * @param value the value to write, may be {@code null} (written as the four-character literal {@code null})
     * @throws IllegalArgumentException if {@code writer} is {@code null}.
     * @throws IOException if writing the field to the underlying writer fails.
     * @throws RuntimeException if the value is incompatible with the selected type, or the type handler fails to convert or serialize the value.
     */
    public static void writeField(final BufferedCsvWriter writer, final Type<?> type, final Object value)
            throws IllegalArgumentException, IOException, RuntimeException {
        N.checkArgNotNull(writer, cs.writer);

        if (value == null) {
            writer.write(Strings.NULL_CHAR_ARRAY);
            return;
        }

        @SuppressWarnings("rawtypes")
        final Type<Object> valType = type != null ? (Type<Object>) type : Type.of((Class) value.getClass());

        if (valType.isCsvQuoteRequired()) {
            strType.serializeTo(writer, valType.stringOf(value), config);
        } else {
            valType.serializeTo(writer, value, config);
        }
    }

    /**
     * Runs {@code writeAction} against a sibling temporary file and moves it onto {@code target} only once the
     * whole conversion has completed.
     *
     * <p>{@link IOUtil#newFileWriter(File)} truncates the destination the instant it is opened, so any failure
     * during the conversion used to destroy the caller's existing file. That is not limited to malformed input:
     * a mistyped entry in {@code selectColumnNames} is only detected after the header has been read, by which
     * point the destination is already empty. The engines also flush every {@value #BATCH_SIZE_FOR_FLUSH}
     * records, so a failure on a large source leaves a truncated fragment on disk rather than an empty file -
     * and a truncated CSV still parses, which makes the loss silent.</p>
     *
     * <p>Writing out of place preserves the previous destination until replacement begins. Atomic replacement
     * is attempted first; if unsupported, a non-atomic replacement is used, and a failure during that move may
     * affect the destination. The cost is that the destination is <i>replaced</i> rather than
     * rewritten: its permissions, hard links and (on POSIX) ownership are not carried over, and a destination
     * that is a symbolic link is replaced by a regular file instead of being written through.</p>
     *
     * <p>{@code target}'s missing parent directories are created first, matching
     * {@link IOUtil#newFileWriter(File)}.</p>
     *
     * @param <T> the value produced by the conversion, returned unchanged on success
     * @param target the destination file; replaced only after {@code writeAction} completes normally
     * @param writeAction the conversion, invoked with a {@link Writer} over the temporary file
     * @return whatever {@code writeAction} returned
     * @throws IOException if creating or writing the temporary file, closing its writer, or replacing {@code target} fails.
     * @throws UncheckedIOException if opening the temporary writer throws an {@link IOException}.
     * @throws RuntimeException if {@code writeAction} throws another unchecked exception.
     */
    private static <T> T writeToFileAtomically(final File target, final Throwables.Function<Writer, T, IOException> writeAction)
            throws IOException, UncheckedIOException, RuntimeException {
        final File parent = target.getAbsoluteFile().getParentFile();

        // IOUtil.newFileWriter(File) creates the destination's missing parent directories, and the direct
        // write this method replaced inherited that. File.createTempFile does not, so without this every
        // File-destination conversion into a not-yet-existing directory - including this class's own javadoc
        // example, csvToJson(new File("data/x.csv"), new File("output/x.json")) - failed with
        // "The system cannot find the path specified".
        if (parent != null) {
            IOUtil.mkdirsIfNotExists(parent);
        }

        // Created as a SIBLING so the move stays within one file store (an atomic move across stores is not
        // possible). Cap the prefix length so long valid filenames (near the 255-byte component limit) do not
        // overflow once createTempFile appends random digits and ".tmp", while padding short names to 3 chars.
        final String targetName = target.getName();
        final int maxPrefixLen = Math.min(targetName.length(), 32);
        final int safePrefixEnd = maxPrefixLen > 0 && maxPrefixLen < targetName.length() && Character.isHighSurrogate(targetName.charAt(maxPrefixLen - 1))
                ? maxPrefixLen - 1
                : maxPrefixLen;
        final File tempFile = File.createTempFile(Strings.padEnd(targetName.substring(0, safePrefixEnd) + ".", 3, '_'), ".tmp", parent);
        boolean written = false;

        try {
            final T result;

            try (Writer writer = IOUtil.newFileWriter(tempFile)) {
                result = writeAction.apply(writer);
            }

            try {
                Files.move(tempFile.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (final AtomicMoveNotSupportedException e) {
                // Not every file store supports an atomic replace; a plain replace still beats truncating the
                // destination before any of the new content exists.
                Files.move(tempFile.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }

            written = true;

            return result;
        } finally {
            if (!written) {
                IOUtil.deleteQuietly(tempFile);
            }
        }
    }

    /**
     * Incrementally reads and parses CSV records from a caller-owned {@link Reader}.
     * This class is not thread-safe. Neither this reader nor streams returned by it close the source;
     * the caller is responsible for closing it. Do not interleave stream consumption with other reads
     * from this instance or read directly from the underlying source.
     * After an I/O failure, the source position is unspecified; discard this instance rather than retrying the read.
     *
     * <p>Characters are read from the source in blocks of up to 8192 characters, so the
     * source is read ahead of the records returned so far: after an early stop ({@code offset}/{@code count}, a
     * filter, an exception, or a stream that is not fully consumed) the source may have been read up to one buffer
     * beyond the last record, and a caller-supplied reader is not left positioned just after that record.</p>
     *
     * <pre>{@code
     * try (Reader source = new StringReader("a,b\nc,d")) {
     *     CsvUtil.CsvRecordReader records = new CsvUtil.CsvRecordReader(source);
     *     String[] header = records.readHeader(CsvUtil.CSV_HEADER_PARSER);   // ["a", "b"], or null for empty input
     *     String[] row = new String[header == null ? 0 : header.length];
     *     while (records.nextRecord(CsvUtil.CSV_LINE_PARSER)) {
     *         records.parseRecordInto(row);   // ["c", "d"]
     *         // Consume row here, or clone it before retaining it.
     *     }
     * }
     * }</pre>
     */
    public static final class CsvRecordReader {
        /** The most characters read from {@link #reader} per call. */
        private static final int BUFFER_SIZE = 8192;

        /**
         * The first buffer's size. The buffer doubles on each refill that filled it, up to {@link #BUFFER_SIZE}, so
         * a small input does not pay for zeroing a full-size buffer.
         */
        private static final int INITIAL_BUFFER_SIZE = 256;

        /**
         * The largest {@link #recordBuilder} or {@link #fieldBuilder} capacity, or {@link #spannedRecord} length, kept for reuse. A larger
         * one is dropped once its content is no longer needed, so one huge record or field does not keep its
         * buffers alive for the rest of the operation (for a stream, for as long as it stays open).
         */
        private static final int MAX_RETAINED_RECORD_CAPACITY = 64 * 1024;

        private final Reader reader;
        private char[] buffer = new char[INITIAL_BUFFER_SIZE];
        private int position;
        private int limit;

        /** A record ended with {@code '\r'}: a {@code '\n'} read next belongs to the same terminator and is skipped. */
        private boolean skipLF;

        /** Reused across records; only needed when a record spans a buffer refill. */
        private StringBuilder recordBuilder;

        /** Whether the latest read successfully framed a record. */
        private boolean hasCurrentRecord;

        /** The record framed last is {@code recordChars[recordFrom, recordTo)}: a range of {@link #buffer} or of {@link #spannedRecord}. */
        private char[] recordChars;
        private int recordFrom;
        private int recordTo;

        /** Holds a record that spans buffer refills, so it can be parsed like one inside the buffer. */
        private char[] spannedRecord;

        /** Builds a quoted field that has doubled quotes or text after its closing quote. */
        private StringBuilder fieldBuilder;

        /**
         * Creates a record reader over a caller-owned source.
         *
         * @param reader the source reader
         * @throws IllegalArgumentException if the source is null
         */
        public CsvRecordReader(final Reader reader) {
            N.checkArgNotNull(reader, cs.reader);
            this.reader = reader;
        }

        private void setRecord(final char[] chars, final int from, final int to) {
            hasCurrentRecord = true;
            recordChars = chars;
            recordFrom = from;
            recordTo = to;
        }

        /** Makes the record accumulated in {@code chars} current, copying it into the reusable {@link #spannedRecord} array. */
        private void setRecordFromBuilder(final StringBuilder chars) {
            final int length = chars.length();

            if (spannedRecord == null || spannedRecord.length < length) {
                spannedRecord = new char[length];
            }

            chars.getChars(0, length, spannedRecord, 0);
            setRecord(spannedRecord, 0, length);

            if (chars == recordBuilder && recordBuilder.capacity() > MAX_RETAINED_RECORD_CAPACITY) {
                recordBuilder = null; // copied; do not hold a second copy of a large record until the next refill
            }
        }

        /**
         * Drops the oversized buffers the previous record left behind. That record is no longer needed once the next
         * one is being framed.
         */
        private void releaseOversizedBuffers() {
            if (spannedRecord != null && spannedRecord.length > MAX_RETAINED_RECORD_CAPACITY) {
                if (recordChars == spannedRecord) {
                    recordChars = null;
                }

                spannedRecord = null;
            }

            if (recordBuilder != null && recordBuilder.capacity() > MAX_RETAINED_RECORD_CAPACITY) {
                recordBuilder = null;
            }

            releaseOversizedField();
        }

        /** Drops the quoted-field builder once a field made it oversized; call after taking the field's value. */
        private void releaseOversizedField() {
            if (fieldBuilder != null && fieldBuilder.capacity() > MAX_RETAINED_RECORD_CAPACITY) {
                fieldBuilder = null;
            }
        }

        /** The record framed last, as the line text a line parser receives. */
        private String currentRecordText() {
            return new String(recordChars, recordFrom, recordTo - recordFrom);
        }

        /** Returns the reusable quoted-field builder, cleared. */
        private StringBuilder clearedFieldBuilder() {
            if (fieldBuilder == null) {
                fieldBuilder = new StringBuilder();
            } else {
                fieldBuilder.setLength(0);
            }

            return fieldBuilder;
        }

        /**
         * Refills {@link #buffer} once it is fully consumed.
         *
         * @return {@code false} at end of input
         * @throws IOException if reading from the source fails.
         */
        private boolean refillBuffer() throws IOException {
            if (limit == buffer.length && buffer.length < BUFFER_SIZE) {
                buffer = new char[Math.min(buffer.length * 2, BUFFER_SIZE)];
            }

            int n;

            do {
                n = reader.read(buffer, 0, buffer.length);
            } while (n == 0);

            position = 0;
            limit = Math.max(n, 0);

            return n > 0;
        }

        /** Returns the reusable record builder, cleared. */
        private StringBuilder clearedRecordBuilder() {
            if (recordBuilder == null) {
                recordBuilder = new StringBuilder();
            } else {
                recordBuilder.setLength(0);
            }

            return recordBuilder;
        }

        /**
         * Reads the next record as the header and parses it with {@code headerParser}. The record is framed as a
         * logical CSV record (line breaks inside quoted fields kept) when {@code headerParser} is
         * {@link #CSV_HEADER_PARSER}, compared by identity, and as one physical line for any other parser, as the
         * loaders in {@code CsvUtil} do. A UTF-8 byte-order mark at the start of the record is removed before
         * parsing, and is not treated as content when deciding whether the first field is quoted.
         *
         * <p>The header record becomes the current record with its original text, including any leading BOM.
         * BOM removal applies only to the text passed to {@code headerParser}.
         * {@link #parseRecordInto(BiConsumer, String[])} parses the original text without removing the BOM, so
         * reparsing may produce different values or fail: a BOM before an opening quote prevents the default
         * data parser from recognizing the quoted field, and commas inside it become separators. Use the array
         * returned by this method for the parsed header. EOF or a read failure invalidates the current record.</p>
         *
         * @param headerParser the non-null parser that splits the header text into column names
         * @return the parsed header, or {@code null} at end of input (never {@code null} for a header that was read)
         * @throws IllegalArgumentException if {@code headerParser} is null
         * @throws NullPointerException if {@code headerParser} returns {@code null}
         * @throws IOException if reading characters from the input reader fails.
         * @throws ParsingException if the header is a logical CSV record and the input ends inside a quoted field.
         * @throws RuntimeException if {@code headerParser} fails, as thrown by it
         */
        @MayReturnNull
        public String[] readHeader(final Function<String, String[]> headerParser)
                throws IllegalArgumentException, NullPointerException, IOException, ParsingException, RuntimeException {
            N.checkArgNotNull(headerParser, cs.headerParser);

            if (!frameNextRecord(headerParser == CSV_HEADER_PARSER, true)) {
                return null;
            }

            // A null result must not be mistaken for end of input (the loaders would return an empty result for a
            // non-empty source); before readHeader existed they failed with a NullPointerException on titles.length.
            return N.requireNonNull(headerParser.apply(stripByteOrderMark(currentRecordText())), "headerParser returned null");
        }

        /**
         * Advances to the next record, framed for {@code lineParser} as {@link #nextRecord(BiConsumer)} frames it, and
         * returns its text without the terminating CR, LF or CRLF. A logical CSV record keeps the line breaks inside
         * its quoted fields. The record also becomes the current record for {@link #parseRecordInto(BiConsumer, String[])}.
         *
         * @param lineParser the non-null parser determining the framing mode
         * @return the record text, {@code ""} for an empty line, or {@code null} at end of input
         * @throws IllegalArgumentException if {@code lineParser} is null
         * @throws IOException if reading characters from the input reader fails.
         * @throws ParsingException if the input ends inside a quoted field of a logical CSV record.
         */
        @MayReturnNull
        public String nextRecordText(final BiConsumer<String, String[]> lineParser) throws IOException, ParsingException {
            return nextRecord(lineParser) ? currentRecordText() : null;
        }

        /**
         * Frames the next record: the characters up to the next {@code '\r'}, {@code '\n'} or {@code "\r\n"} (not
         * included), or, when {@code logicalCsv} is true, up to the next such terminator outside a quoted field. The
         * record is left in this instance as a character range, valid until the next read attempt.
         *
         * @return {@code false} at end of input
         * @throws IOException if reading characters from the input reader fails.
         * @throws ParsingException if {@code logicalCsv} is true and the input ends inside a quoted field.
         */
        private boolean frameNextRecord(final boolean logicalCsv, final boolean header) throws IOException, ParsingException {
            // Invalidate before refilling: EOF or an exception must not leave the previous record available for parsing.
            hasCurrentRecord = false;
            this.releaseOversizedBuffers();

            StringBuilder record = null; // characters of this record from earlier buffer fills, if any
            boolean inQuotes = false;
            boolean afterQuote = false;
            boolean fieldHasContent = false;
            boolean leadingWhitespace = true;

            while (true) {
                if (this.position >= this.limit && !this.refillBuffer()) {
                    this.skipLF = false;
                    break;
                }

                final char[] buffer = this.buffer; // refillBuffer() may have replaced it
                int pos = this.position;
                final int limit = this.limit;

                if (this.skipLF) {
                    this.skipLF = false;

                    if (buffer[pos] == '\n') {
                        this.position = pos + 1;
                        continue;
                    }
                }

                final int start = pos;

                for (; pos < limit; pos++) {
                    final char ch = buffer[pos];

                    if ((!logicalCsv || !inQuotes) && (ch == '\r' || ch == '\n')) {
                        // Consume an optional LF with the next character read.
                        this.skipLF = ch == '\r';
                        this.position = pos + 1;

                        if (record == null) {
                            this.setRecord(buffer, start, pos);
                        } else {
                            this.setRecordFromBuilder(record.append(buffer, start, pos - start));
                        }

                        return true;
                    }

                    if (!logicalCsv) {
                        continue;
                    }

                    if (header && ch == '\uFEFF' && pos == start && (record == null || record.isEmpty())) {
                        continue; // The header parser strips this prefix before deciding whether its first field is quoted.
                    }

                    // Mirror the default parser's quoted-region rules, including quotes embedded in unquoted text.
                    // A doubled quote is recognized on the character after it, which may be in the next buffer fill.
                    if (ch == '"') {
                        leadingWhitespace = false;
                        if (afterQuote) {
                            inQuotes = true;
                            fieldHasContent = true;
                            afterQuote = false;
                        } else if (inQuotes) {
                            inQuotes = false;
                            afterQuote = true;
                        } else if (!fieldHasContent) {
                            inQuotes = true;
                        }
                    } else if (!inQuotes && ch == ',') {
                        fieldHasContent = false;
                        leadingWhitespace = true;
                    } else if (inQuotes || !leadingWhitespace || !Character.isWhitespace(ch)) {
                        fieldHasContent = true;
                        leadingWhitespace = false;
                    }
                    if (ch != '"') {
                        afterQuote = false;
                    }
                }

                // The record continues past this buffer fill.
                if (record == null) {
                    record = this.clearedRecordBuilder();
                }

                record.append(buffer, start, limit - start);
                this.position = limit;
            }

            if (inQuotes) {
                // An unclosed quote absorbs the rest of the stream, so `record` can be the entire source. Echo only a
                // bounded prefix of it: concatenating a multi-hundred-MB record would need another full copy of the
                // file in the heap before the exception could even be constructed.
                final int maxEchoedLength = 256;
                final String echoed = record.length() > maxEchoedLength ? record.substring(0, maxEchoedLength) + "..." : record.toString();
                this.releaseOversizedBuffers();

                throw new ParsingException("Un-terminated quoted field at end of CSV input: " + echoed);
            }

            if (record == null || record.isEmpty()) {
                return false;
            }

            this.setRecordFromBuilder(record);
            return true;
        }

        /**
         * Frames the next data record for {@code lineParser}: a logical CSV record for {@link #CSV_LINE_PARSER}, one
         * physical line for any other parser.
         *
         * <p>The parser is compared by identity: even a wrapper around {@code CSV_LINE_PARSER} uses physical lines.
         * This method advances without parsing; parse the record with {@link #parseRecordInto(BiConsumer, String[])},
         * normally with the same parser. EOF or a read failure invalidates the current record.</p>
         *
         * @param lineParser the non-null parser determining the framing mode
         * @return {@code false} at end of input
         * @throws IllegalArgumentException if the parser is null
         * @throws IOException if reading characters from the input reader fails.
         * @throws ParsingException if the input ends inside a quoted field of a logical CSV record.
         */
        public boolean nextRecord(final BiConsumer<String, String[]> lineParser) throws IOException, ParsingException {
            N.checkArgNotNull(lineParser, cs.lineParser);
            return frameNextRecord(lineParser == CSV_LINE_PARSER, false);
        }

        /**
         * Clears {@code output} and parses the current record into it: the record the latest
         * {@link #nextRecord(BiConsumer)}, {@link #nextRecordText(BiConsumer)} or {@link #readHeader(Function)} framed.
         * {@link #CSV_LINE_PARSER} is applied directly to the framed characters; any other parser receives the record text.
         * A leading BOM retained by {@code readHeader} is included; its header-only BOM removal is not repeated here.
         *
         * <p>The record's extent was fixed when it was read: a logical CSV record if that read used
         * {@code CSV_LINE_PARSER} ({@code CSV_HEADER_PARSER} for {@code readHeader}), otherwise one physical line.
         * Parsing does not re-frame it, so a parser of the other kind sees the record as it was read.</p>
         *
         * <p>Does not advance the reader. The current record may be parsed repeatedly, including after a parsing
         * failure with a larger destination or a different parser. A parsing failure may leave the destination
         * partially populated. Custom-parser exceptions propagate unchanged, except that an
         * {@link IndexOutOfBoundsException} is wrapped in {@link ParsingException}.</p>
         *
         * @param lineParser the non-null parser to apply
         * @param output the non-null destination; unused slots are set to null
         * @throws IllegalStateException if no record has been read successfully, or the latest read reached EOF or failed
         * @throws IllegalArgumentException if the parser or destination is null
         * @throws ParsingException if the record is malformed, or has more fields than {@code output} has slots.
         * @throws RuntimeException if a custom parser fails, except that an {@code IndexOutOfBoundsException} is wrapped in {@code ParsingException}
         */
        public void parseRecordInto(final BiConsumer<String, String[]> lineParser, final String[] output) throws ParsingException, RuntimeException {
            parseRecordInto(lineParser, output, null);
        }

        /**
         * {@link #parseRecordInto(BiConsumer, String[])} for the engines in {@code CsvUtil}. With {@link #CSV_LINE_PARSER}, a field
         * whose {@code neededColumns} slot is {@code false} is framed and validated exactly as usual but its value is not built,
         * so its slot of {@code output} stays {@code null}. Pass a mask only when nothing reads the unselected fields of
         * {@code output} (no row filter); {@code null} builds every field.
         */
        private void parseRecordInto(final BiConsumer<String, String[]> lineParser, final String[] output, final boolean[] neededColumns)
                throws ParsingException, RuntimeException {
            N.checkArgNotNull(lineParser, cs.lineParser);
            N.checkArgNotNull(output, cs.output);

            if (!hasCurrentRecord) {
                throw new IllegalStateException("No current CSV record");
            }

            N.fill(output, null);

            if (lineParser == CSV_LINE_PARSER) {
                parseDefaultCsvRecord(output, neededColumns);
            } else {
                parseRow(lineParser, this.currentRecordText(), output);
            }
        }

        /**
         * Clears the destination and parses the current record with {@link #CSV_LINE_PARSER}, without advancing.
         * Unquoted fields are stripped of surrounding whitespace; quoted fields preserve their contents and
         * decode doubled quotes. See {@link #parseRecordInto(BiConsumer, String[])} for record-state and failure behavior.
         *
         * @param output the non-null destination; unused slots are set to null
         * @throws IllegalStateException if no current record is available
         * @throws IllegalArgumentException if the destination is null
         * @throws ParsingException if the record is malformed or has more fields than the destination has slots
         */
        public void parseRecordInto(final String[] output) throws ParsingException {
            parseRecordInto(CSV_LINE_PARSER, output);
        }

        /**
         * Splits the framed record into {@code row} exactly as {@link #CSV_LINE_PARSER} (a default {@link CsvParser}:
         * {@code ','} separator, {@code '"'} quote, no escape character, not strict, leading whitespace ignored) splits
         * the same text, and fails the same way, but reads the characters in place instead of from a line {@code String}.
         * An unquoted field is its text with surrounding whitespace removed. A quoted field is its content with each
         * doubled quote reduced to one, followed by any text between the closing quote and the next separator,
         * unless that text is only whitespace. A quote inside an unquoted field, or after a closing quote, is text.
         *
         * <p>A field whose {@code neededColumns} slot is {@code false} is scanned and validated the same way, but its
         * value is not built (its slot stays {@code null}); a {@code null} mask builds every field.</p>
         *
         * @throws ParsingException if a quoted field is not closed, or the record has more fields than {@code row} has slots.
         */
        private void parseDefaultCsvRecord(final String[] row, final boolean[] neededColumns) throws ParsingException {
            final char[] chars = this.recordChars;
            final int to = this.recordTo;
            int i = this.recordFrom;
            int index = 0;

            while (true) {
                // Leading whitespace of a field is skipped (a separator or quote is never whitespace).
                while (i < to && Character.isWhitespace(chars[i])) {
                    i++;
                }

                // An unneeded field is still scanned to its end (an unclosed quote or an extra field must fail exactly as
                // before); only the String is not built. Past the mask's end the overflow check below throws anyway.
                final boolean skipValue = neededColumns != null && index < neededColumns.length && !neededColumns[index];
                final String value;

                if (i < to && chars[i] == '"') {
                    StringBuilder builder = null;
                    int runStart = ++i;

                    while (true) {
                        if (i >= to) {
                            this.releaseOversizedField();
                            throw new ParsingException("Un-terminated quoted field at end of CSV line: " + this.currentRecordText());
                        }

                        if (chars[i] == '"') {
                            if (i + 1 < to && chars[i + 1] == '"') {
                                // A doubled quote is one quote of content. An unneeded field is not copied: its builder
                                // stays null and its value null, while the scan and its failures are unchanged.
                                if (!skipValue) {
                                    builder = (builder == null ? this.clearedFieldBuilder() : builder).append(chars, runStart, i + 1 - runStart);
                                }

                                i += 2;
                                runStart = i;
                                continue;
                            }

                            break;
                        }

                        i++;
                    }

                    final int closingQuote = i;
                    int j = closingQuote + 1;

                    while (j < to && chars[j] != '"' && Character.isWhitespace(chars[j])) {
                        j++;
                    }

                    final int suffixStart = closingQuote + 1;

                    if (j >= to || chars[j] == ',') {
                        // Only whitespace between the closing quote and the separator or the end: dropped.
                        i = j;
                    } else {
                        // Other text after the closing quote belongs to the field, verbatim.
                        i = suffixStart;

                        while (i < to && chars[i] != ',') {
                            i++;
                        }

                        if (!skipValue) {
                            builder = (builder == null ? this.clearedFieldBuilder() : builder).append(chars, runStart, closingQuote - runStart);
                            builder.append(chars, suffixStart, i - suffixStart);
                            runStart = closingQuote; // content already appended
                        }
                    }

                    if (builder == null) {
                        value = skipValue ? null : new String(chars, runStart, closingQuote - runStart);
                    } else {
                        if (runStart < closingQuote) {
                            builder.append(chars, runStart, closingQuote - runStart);
                        }

                        value = skipValue ? null : builder.toString();
                        this.releaseOversizedField();
                    }
                } else {
                    final int fieldStart = i;

                    while (i < to && chars[i] != ',') {
                        i++;
                    }

                    if (skipValue) {
                        value = null;
                    } else {
                        int fieldEnd = i;

                        while (fieldEnd > fieldStart && Character.isWhitespace(chars[fieldEnd - 1])) {
                            fieldEnd--;
                        }

                        value = new String(chars, fieldStart, fieldEnd - fieldStart);
                    }
                }

                if (index >= row.length) {
                    // The message and cause parseRow gives the same failure of CSV_LINE_PARSER. The cause is built here
                    // rather than caught, so its message does not depend on the JIT (a hot implicit exception loses it).
                    throw new ParsingException("CSV data row has more fields than the expected " + row.length + " column(s): " + this.currentRecordText(),
                            new ArrayIndexOutOfBoundsException("Index " + index + " out of bounds for length " + row.length));
                }

                row[index++] = value;

                if (i >= to) {
                    return;
                }

                i++; // the separator
            }
        }

        /**
         * Streams the data records after skipping {@code offset} of them, each parsed into {@code output} (cleared
         * first); every element is that same array. A skipped record is framed but not parsed.
         *
         * <p>Reading is deferred until stream consumption; reader failures then raise {@link UncheckedIOException},
         * unterminated quoted fields or data records with more fields than {@code output} has slots raise
         * {@link ParsingException}, and other unchecked exceptions from a custom {@code lineParser} propagate unchanged.</p>
         * <p>Starts with the next unread record, excluding any current record. Closing the stream does not close
         * the source. Copy each array before retaining it, for example with {@code map(it -> it.clone())}.
         * Consume this stream sequentially: its elements share a mutable array. Do not interleave consumption
         * with other operations on this reader.</p>
         *
         * @param lineParser the non-null parser; only {@link #CSV_LINE_PARSER} by identity uses logical CSV framing
         * @param offset the non-negative number of unread records to skip
         * @param output the non-null destination reused for every element
         * @return a lazy stream sharing this reader's position and the supplied array
         * @throws IllegalArgumentException if the parser or destination is null, or the offset is negative
         */
        public Stream<String[]> stream(final BiConsumer<String, String[]> lineParser, final long offset, final String[] output) {
            return stream(lineParser, offset, output, null);
        }

        /**
         * {@link #stream(BiConsumer, long, String[])} parsing each record with
         * {@link #parseRecordInto(BiConsumer, String[], boolean[])}: unneeded fields stay {@code null}.
         */
        private Stream<String[]> stream(final BiConsumer<String, String[]> lineParser, final long offset, final String[] output,
                final boolean[] neededColumns) {
            N.checkArgNotNull(lineParser, cs.lineParser);
            N.checkArgNotNull(output, cs.output);
            N.checkArgNotNegative(offset, cs.offset);
            final long[] recordsToSkip = { offset };

            return Stream.generate(() -> {
                try {
                    for (; recordsToSkip[0] > 0; recordsToSkip[0]--) {
                        if (!nextRecord(lineParser)) {
                            return null;
                        }
                    }

                    if (!nextRecord(lineParser)) {
                        return null;
                    }

                    parseRecordInto(lineParser, output, neededColumns);
                    return output;
                } catch (final IOException e) {
                    throw new UncheckedIOException(e);
                }
            }).takeWhile(it -> it != null);
        }

    }

    /**
     * Loads CSV data from a file into a Dataset with all columns included.
     * The first line of the file is treated as column headers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Dataset ds = CsvUtil.load(new File("data.csv"));
     * System.out.println("Columns: " + ds.columnNames());
     * System.out.println("Row count: " + ds.size());
     * }</pre>
     *
     * @param source the File containing CSV data, must not be {@code null}
     * @return a Dataset containing the loaded CSV data
     * @throws IllegalArgumentException if {@code source} is null, or a failed file open identifies it as a directory, or the selected output header
     *         contains a null, empty, or duplicate column name.
     * @throws UncheckedIOException if opening or reading the source, or closing an owned file reader, throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than the
     *         header.
     * @throws RuntimeException if a configured header or row parser throws another unchecked exception.
     * @see #load(File, Collection)
     * @see #load(File, Collection, long, long)
     * @see #load(File, Collection, long, long, Predicate)
     * @see #load(File, Class)
     */
    public static Dataset load(final File source) throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        return load(source, (Collection<String>) null);
    }

    /**
     * Loads CSV data from a file with specified column selection.
     * Only the specified columns will be included in the resulting Dataset.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * List<String> columns = Arrays.asList("Name", "Age", "City");
     * Dataset ds = CsvUtil.load(new File("data.csv"), columns);
     * // Only Name, Age, and City columns will be loaded
     * }</pre>
     *
     * @param source the File containing CSV data, must not be {@code null}
     * @param selectColumnNames a Collection of column names to select; {@code null} (unspecified) includes all columns; an empty collection selects no columns (an empty/zero-column result)
     * @return a Dataset containing the loaded CSV data with selected columns
     * @throws IllegalArgumentException if {@code source} is null, or a failed file open identifies it as a directory, or a selected column is missing from
     *         the header, or the selected output header contains a null, empty, or duplicate column name.
     * @throws UncheckedIOException if opening or reading the source, or closing an owned file reader, throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than the
     *         header.
     * @throws RuntimeException if a configured header or row parser throws another unchecked exception.
     * @see #load(File)
     * @see #load(File, Collection, long, long)
     * @see #load(File, Collection, long, long, Predicate)
     * @see #load(File, Collection, Class)
     */
    public static Dataset load(final File source, final Collection<String> selectColumnNames)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        return load(source, selectColumnNames, 0, Long.MAX_VALUE);
    }

    /**
     * Loads CSV data from a file with specified column selection, offset, and row limit.
     * This method allows for pagination and partial loading of large CSV files.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Skip first 100 rows, load next 50 rows
     * Dataset ds = CsvUtil.load(new File("large.csv"), null, 100, 50);
     * }</pre>
     *
     * @param source the File containing CSV data
     * @param selectColumnNames a Collection of column names to select; {@code null} (unspecified) includes all columns; an empty collection selects no columns (an empty/zero-column result)
     * @param offset the number of data rows to skip from the beginning (after header)
     * @param count the maximum number of rows to load
     * @return a Dataset containing the loaded CSV data
     * @throws IllegalArgumentException if {@code source} is null, or a failed file open identifies it as a directory, or {@code offset} or {@code count}
     *         is negative, or a selected column is missing from the header, or the selected output header contains a null, empty, or duplicate column
     *         name.
     * @throws UncheckedIOException if opening or reading the source, or closing an owned file reader, throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than the
     *         header.
     * @throws RuntimeException if a configured header or row parser throws another unchecked exception.
     * @see #load(File)
     * @see #load(File, Collection)
     * @see #load(File, Collection, long, long, Predicate)
     * @see #load(File, Collection, long, long, Class)
     */
    public static Dataset load(final File source, final Collection<String> selectColumnNames, final long offset, final long count)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        return load(source, selectColumnNames, offset, count, Fn.alwaysTrue());
    }

    /**
     * Loads CSV data from a file with full control over column selection, pagination, and row filtering.
     * This is the most flexible method for loading CSV data from files.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Load only adults (age > 18) from specific columns
     * Predicate<String[]> adultFilter = row -> Integer.parseInt(row[1]) > 18;
     * Dataset ds = CsvUtil.load(
     *     new File("people.csv"),
     *     Arrays.asList("Name", "Age"),
     *     0, 1000,
     *     adultFilter
     * );
     * }</pre>
     *
     * @param source the File containing CSV data, must not be {@code null}
     * @param selectColumnNames a Collection of column names to select; {@code null} (unspecified) includes all columns; an empty collection selects no columns (an empty/zero-column result)
     * @param offset the number of data rows to skip from the beginning (after header)
     * @param count the maximum number of matching rows to load
     * @param rowFilter predicate applied to each data row (as a {@code String[]} of field values); return {@code true} to include the row; must not be {@code null}
     * @return a Dataset containing the filtered CSV data
     * @throws IllegalArgumentException if {@code source} is null, or a failed file open identifies it as a directory, or {@code offset} or {@code count}
     *         is negative, or {@code rowFilter} is null, or a selected column is missing from the header, or the selected output header contains a null,
     *         empty, or duplicate column name.
     * @throws UncheckedIOException if opening or reading the source, or closing an owned file reader, throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than the
     *         header.
     * @throws RuntimeException if a configured header or row parser throws another unchecked exception, or the row filter throws an unchecked exception.
     * @see #load(File)
     * @see #load(File, Collection)
     * @see #load(File, Collection, long, long)
     * @see #load(Reader, Collection, long, long, Predicate)
     * @see #load(File, Collection, long, long, Predicate, Class)
     */
    public static Dataset load(final File source, final Collection<String> selectColumnNames, final long offset, final long count,
            final Predicate<? super String[]> rowFilter) throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgument(offset >= 0 && count >= 0, "'offset'=%s and 'count'=%s cannot be negative", offset, count);
        N.checkArgNotNull(rowFilter, cs.rowFilter);

        try (Reader reader = IOUtil.newFileReader(source)) {
            return load(reader, selectColumnNames, offset, count, rowFilter);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Loads CSV data from a Reader with all columns included.
     * The first line is treated as column headers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Reader reader = new FileReader("data.csv")) {
     *     Dataset ds = CsvUtil.load(reader);
     *     ds.println();   // Print the dataset
     * }
     * }</pre>
     *
     * @param source the Reader providing CSV data
     * @return a Dataset containing the loaded CSV data
     * @throws IllegalArgumentException if {@code source} is null, or the selected output header contains a null, empty, or duplicate column name.
     * @throws UncheckedIOException if reading the supplied source throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than the
     *         header.
     * @throws RuntimeException if a configured header or row parser throws another unchecked exception.
     * @see #load(Reader, Collection)
     * @see #load(Reader, Collection, long, long)
     * @see #load(Reader, Collection, long, long, Predicate)
     * @see #load(Reader, Class)
     */
    public static Dataset load(final Reader source) throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        return load(source, (Collection<String>) null);
    }

    /**
     * Loads CSV data from a Reader with specified column selection.
     * Only the specified columns will be included in the resulting Dataset.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Reader reader = new StringReader("Name,Age,City\nJohn,30,NYC\nJane,25,LA")) {
     *     Dataset ds = CsvUtil.load(reader, Arrays.asList("Name", "City"));
     *     // Only Name and City columns will be loaded
     * }
     * }</pre>
     *
     * @param source the Reader providing CSV data
     * @param selectColumnNames a Collection of column names to select; {@code null} (unspecified) includes all columns; an empty collection selects no columns (an empty/zero-column result)
     * @return a Dataset containing the selected columns
     *
     * @throws IllegalArgumentException if {@code source} is null, or a selected column is missing from the header, or the selected output header
     *
     *         contains a null, empty, or duplicate column name.
     * @throws UncheckedIOException if reading the supplied source throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than
     *
     *         the header.
     * @throws RuntimeException if a configured header or row parser throws another unchecked exception.
     * @see #load(Reader)
     * @see #load(Reader, Collection, long, long)
     * @see #load(Reader, Collection, long, long, Predicate)
     * @see #load(Reader, Collection, Class)
     */
    public static Dataset load(final Reader source, final Collection<String> selectColumnNames)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        return load(source, selectColumnNames, 0, Long.MAX_VALUE);
    }

    /**
     * Loads CSV data from a Reader with specified column selection, offset, and row limit.
     * This method allows for pagination and partial loading of CSV data.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Reader reader = new FileReader("large.csv")) {
     *     // Skip first 1000 rows, load next 100 rows
     *     Dataset ds = CsvUtil.load(reader, null, 1000, 100);
     * }
     * }</pre>
     *
     * @param source the Reader providing CSV data
     * @param selectColumnNames a Collection of column names to select; {@code null} (unspecified) includes all columns; an empty collection selects no columns (an empty/zero-column result)
     * @param offset the number of data rows to skip from the beginning (after header)
     * @param count the maximum number of rows to load
     * @return a Dataset containing the loaded CSV data
     *
     * @throws IllegalArgumentException if {@code source} is null, or {@code offset} or {@code count} is negative, or a selected column is missing
     *
     *         from the header, or the selected output header contains a null, empty, or duplicate column name.
     * @throws UncheckedIOException if reading the supplied source throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than
     *
     *         the header.
     * @throws RuntimeException if a configured header or row parser throws another unchecked exception.
     * @see #load(Reader)
     * @see #load(Reader, Collection)
     * @see #load(Reader, Collection, long, long, Predicate)
     * @see #load(Reader, Collection, long, long, Class)
     */
    public static Dataset load(final Reader source, final Collection<String> selectColumnNames, final long offset, final long count)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        return load(source, selectColumnNames, offset, count, Fn.alwaysTrue());
    }

    /**
     * Loads CSV data from a Reader with full control over column selection, pagination, and row filtering.
     * This is the most flexible method for loading CSV data from readers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Reader reader = new FileReader("sales.csv")) {
     *     // Load only high-value sales (amount > 1000)
     *     Predicate<String[]> highValueFilter = row -> Double.parseDouble(row[2]) > 1000;
     *     Dataset ds = CsvUtil.load(
     *         reader,
     *         Arrays.asList("Date", "Product", "Amount"),
     *         0, Long.MAX_VALUE,
     *         highValueFilter
     *     );
     * }
     * }</pre>
     *
     * @param source the Reader providing CSV data, must not be {@code null}
     * @param selectColumnNames a Collection of column names to select; {@code null} (unspecified) includes all columns; an empty collection selects no columns (an empty/zero-column result)
     * @param offset the number of data rows to skip from the beginning (after header)
     * @param count the maximum number of matching rows to load
     * @param rowFilter predicate applied to each data row (as a {@code String[]} of field values); return {@code true} to include the row; must not be {@code null}
     * @return a Dataset containing the filtered CSV data
     *
     * @throws IllegalArgumentException if {@code source} is null, or {@code offset} or {@code count} is negative, or {@code rowFilter} is null, or a
     *
     *         selected column is missing from the header, or the selected output header contains a null, empty, or duplicate column name.
     * @throws UncheckedIOException if reading the supplied source throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than
     *
     *         the header.
     * @throws RuntimeException if a configured header or row parser throws another unchecked exception, or the row filter throws an unchecked
     *
     *         exception.
     * @see #load(Reader)
     * @see #load(Reader, Collection)
     * @see #load(Reader, Collection, long, long)
     * @see #load(File, Collection, long, long, Predicate)
     * @see #load(Reader, Collection, long, long, Predicate, Class)
     */
    @SuppressFBWarnings("RV_DONT_JUST_NULL_CHECK_READLINE")
    public static Dataset load(final Reader source, final Collection<String> selectColumnNames, long offset, long count,
            final Predicate<? super String[]> rowFilter) throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgument(offset >= 0 && count >= 0, "'offset'=%s and 'count'=%s cannot be negative", offset, count);
        N.checkArgNotNull(rowFilter, cs.rowFilter); //NOSONAR

        final Function<String, String[]> headerParser = getCurrentHeaderParser();
        final BiConsumer<String, String[]> lineParser = getCurrentLineParser();
        final CsvRecordReader records = new CsvRecordReader(source);

        try {
            final String[] titles = records.readHeader(headerParser);

            if (titles == null) {
                return N.newEmptyDataset();
            }

            final int columnCount = titles.length;
            final boolean noSelectColumnNamesSpecified = selectsWholeHeader(selectColumnNames, titles);
            final Set<String> selectPropNameSet = noSelectColumnNamesSpecified ? null : N.newHashSet(selectColumnNames);
            final int selectColumnCount = noSelectColumnNamesSpecified ? columnCount : selectPropNameSet.size();
            final List<String> columnNameList = new ArrayList<>(selectColumnCount);
            final boolean[] isColumnSelected = noSelectColumnNamesSpecified ? null : new boolean[columnCount];
            final int[] selectedColumnIndexes = noSelectColumnNamesSpecified ? null : new int[selectColumnCount];

            if (noSelectColumnNamesSpecified) {
                columnNameList.addAll(Arrays.asList(titles));
            } else {
                for (int i = 0, idx = 0; i < columnCount; i++) {
                    if (selectPropNameSet.remove(titles[i])) {
                        columnNameList.add(titles[i]);
                        isColumnSelected[i] = true;
                        selectedColumnIndexes[idx++] = i;
                    }
                }

                if (N.notEmpty(selectPropNameSet)) {
                    throw columnsNotFoundInHeader(selectPropNameSet, titles);
                }
            }

            validateDatasetColumnNames(columnNameList);

            while (offset-- > 0 && records.nextRecord(lineParser)) { // NOSONAR
                // continue
            }

            @SuppressWarnings("unchecked")
            final List<Object>[] columns = new List[selectColumnCount];
            final List<List<Object>> columnList = new ArrayList<>(selectColumnCount);

            for (int i = 0; i < selectColumnCount; i++) {
                final List<Object> col = new ArrayList<>();
                columns[i] = col;
                columnList.add(col);
            }

            if (count > 0) {
                long resultCount = 0;
                final String[] row = new String[columnCount];
                final boolean[] neededColumns = neededColumns(rowFilter, isColumnSelected);

                while (records.nextRecord(lineParser)) {
                    records.parseRecordInto(lineParser, row, neededColumns);

                    if (!rowFilter.test(row)) {
                        continue;
                    }

                    if (noSelectColumnNamesSpecified) {
                        for (int i = 0; i < columnCount; i++) {
                            columns[i].add(row[i]);
                        }
                    } else {
                        for (int i = 0; i < selectColumnCount; i++) {
                            columns[i].add(row[selectedColumnIndexes[i]]);
                        }
                    }

                    if (++resultCount >= count) {
                        break;
                    }
                }
            }

            return new RowDataset(columnNameList, columnList, null, true);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Loads CSV data from a file with automatic type conversion based on a bean class.
     * Column values are converted to the appropriate types defined in the bean class properties.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * public class Person {
     *     private String name;
     *     private int age;
     *     private Date birthDate;
     *     public String getName() { return name; }
     *     public void setName(String name) { this.name = name; }
     *     public int getAge() { return age; }
     *     public void setAge(int age) { this.age = age; }
     *     public Date getBirthDate() { return birthDate; }
     *     public void setBirthDate(Date birthDate) { this.birthDate = birthDate; }
     * }
     *
     * Dataset ds = CsvUtil.load(new File("people.csv"), Person.class);
     * // Age will be parsed as int, birthDate as Date
     * }</pre>
     *
     * @param source the File containing CSV data, must not be {@code null}
     * @param beanClassForColumnType the bean class whose property types are used for column type conversion,
     *        must not be {@code null}. CSV columns with no matching property on the bean class are loaded as {@code String}
     * @return a Dataset with typed columns
     * @throws IllegalArgumentException if {@code source} is null, or a failed file open identifies it as a directory, or {@code beanClassForColumnType} is
     *         null, has no bean properties, or has conflicting or invalid property metadata, or the selected output header contains a null, empty, or
     *         duplicate column name.
     * @throws UncheckedIOException if opening or reading the source, or closing an owned file reader, throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than the
     *         header.
     * @throws RuntimeException if a configured header or row parser throws another unchecked exception, or a selected column value cannot be converted by
     *         its configured type.
     * @see #load(File)
     * @see #load(File, Collection, Class)
     * @see #load(File, Collection, long, long, Class)
     * @see #load(File, Collection, long, long, Predicate, Class)
     */
    public static Dataset load(final File source, final Class<?> beanClassForColumnType)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        return load(source, null, beanClassForColumnType);
    }

    /**
     * Loads CSV data from a file with column selection and type conversion based on a bean class.
     * Only selected columns are loaded and converted to their corresponding types.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Dataset ds = CsvUtil.load(
     *     new File("people.csv"),
     *     Arrays.asList("name", "age"),
     *     Person.class
     * );
     * // Only name and age columns will be loaded with proper types
     * }</pre>
     *
     * @param source the File containing CSV data, must not be {@code null}
     * @param selectColumnNames a Collection of column names to select; {@code null} (unspecified) includes all columns; an empty collection selects no columns (an empty/zero-column result)
     * @param beanClassForColumnType the bean class whose property types are used for column type conversion,
     *        must not be {@code null}. CSV columns with no matching property on the bean class are loaded as {@code String}
     * @return a Dataset with typed columns
     * @throws IllegalArgumentException if {@code source} is null, or a failed file open identifies it as a directory, or a selected column is missing from
     *         the header, or {@code beanClassForColumnType} is null, has no bean properties, or has conflicting or invalid property metadata, or the
     *         selected output header contains a null, empty, or duplicate column name.
     * @throws UncheckedIOException if opening or reading the source, or closing an owned file reader, throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than the
     *         header.
     * @throws RuntimeException if a configured header or row parser throws another unchecked exception, or a selected column value cannot be converted by
     *         its configured type.
     * @see #load(File, Class)
     * @see #load(File, Collection, long, long, Class)
     * @see #load(File, Collection, long, long, Predicate, Class)
     */
    public static Dataset load(final File source, final Collection<String> selectColumnNames, final Class<?> beanClassForColumnType)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        return load(source, selectColumnNames, 0, Long.MAX_VALUE, beanClassForColumnType);
    }

    /**
     * Loads CSV data from a file with column selection, pagination, and type conversion.
     * This method combines type conversion with offset and limit capabilities.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Load page 2 of data (items 100-199) with type conversion
     * Dataset ds = CsvUtil.load(
     *     new File("products.csv"),
     *     Arrays.asList("id", "name", "price"),
     *     100, 100,
     *     Product.class
     * );
     * }</pre>
     *
     * @param source the File containing CSV data, must not be {@code null}
     * @param selectColumnNames a Collection of column names to select; {@code null} (unspecified) includes all columns; an empty collection selects no columns (an empty/zero-column result)
     * @param offset the number of data rows to skip from the beginning (after header)
     * @param count the maximum number of rows to load
     * @param beanClassForColumnType the bean class whose property types are used for column type conversion,
     *        must not be {@code null}. CSV columns with no matching property on the bean class are loaded as {@code String}
     * @return a Dataset with typed columns
     * @throws IllegalArgumentException if {@code source} is null, or a failed file open identifies it as a directory, or {@code offset} or {@code count}
     *         is negative, or a selected column is missing from the header, or {@code beanClassForColumnType} is null, has no bean properties, or has
     *         conflicting or invalid property metadata, or the selected output header contains a null, empty, or duplicate column name.
     * @throws UncheckedIOException if opening or reading the source, or closing an owned file reader, throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than the
     *         header.
     * @throws RuntimeException if a configured header or row parser throws another unchecked exception, or a selected column value cannot be converted by
     *         its configured type.
     * @see #load(File, Class)
     * @see #load(File, Collection, Class)
     * @see #load(File, Collection, long, long, Predicate, Class)
     */
    public static Dataset load(final File source, final Collection<String> selectColumnNames, final long offset, final long count,
            final Class<?> beanClassForColumnType) throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        return load(source, selectColumnNames, offset, count, Fn.alwaysTrue(), beanClassForColumnType);
    }

    /**
     * Loads CSV data from a file with full control including type conversion and row filtering.
     * This method provides complete flexibility for loading typed CSV data.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Load expensive products (price > 100) with type conversion
     * Predicate<String[]> expensiveFilter = row -> Double.parseDouble(row[2]) > 100;
     * Dataset ds = CsvUtil.load(
     *     new File("products.csv"),
     *     Arrays.asList("id", "name", "price"),
     *     0, 1000,
     *     expensiveFilter,
     *     Product.class
     * );
     * }</pre>
     *
     * @param source the File containing CSV data, must not be {@code null}
     * @param selectColumnNames a Collection of column names to select; {@code null} (unspecified) includes all columns; an empty collection selects no columns (an empty/zero-column result)
     * @param offset the number of data rows to skip from the beginning (after header)
     * @param count the maximum number of matching rows to load
     * @param rowFilter predicate applied to each data row (as a {@code String[]} of field values); return {@code true} to include the row; must not be {@code null}
     * @param beanClassForColumnType the bean class whose property types are used for column type conversion,
     *        must not be {@code null}. CSV columns with no matching property on the bean class are loaded as {@code String}
     * @return a Dataset with typed and filtered data
     * @throws IllegalArgumentException if {@code source} is null, or a failed file open identifies it as a directory, or {@code offset} or {@code count}
     *         is negative, or {@code rowFilter} is null, or a selected column is missing from the header, or {@code beanClassForColumnType} is null, has
     *         no bean properties, or has conflicting or invalid property metadata, or the selected output header contains a null, empty, or duplicate
     *         column name.
     * @throws UncheckedIOException if opening or reading the source, or closing an owned file reader, throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than the
     *         header.
     * @throws RuntimeException if a configured header or row parser throws another unchecked exception, or the row filter throws an unchecked exception,
     *         or a selected column value cannot be converted by its configured type.
     * @see #load(File, Class)
     * @see #load(File, Collection, Class)
     * @see #load(File, Collection, long, long, Class)
     * @see #load(Reader, Collection, long, long, Predicate, Class)
     */
    public static Dataset load(final File source, final Collection<String> selectColumnNames, final long offset, final long count,
            final Predicate<? super String[]> rowFilter, final Class<?> beanClassForColumnType)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgument(offset >= 0 && count >= 0, "'offset'=%s and 'count'=%s cannot be negative", offset, count);
        N.checkArgNotNull(rowFilter, cs.rowFilter);
        N.checkArgNotNull(beanClassForColumnType, cs.beanClassForColumnType);

        try (Reader reader = IOUtil.newFileReader(source)) {
            return load(reader, selectColumnNames, offset, count, rowFilter, beanClassForColumnType);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Loads CSV data from a Reader with automatic type conversion based on a bean class.
     * Column values are converted to the appropriate types defined in the bean class properties.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Reader reader = new FileReader("data.csv")) {
     *     Dataset ds = CsvUtil.load(reader, Person.class);
     *     // Columns will be typed according to Person properties
     * }
     * }</pre>
     *
     * @param source the Reader providing CSV data, must not be {@code null}
     * @param beanClassForColumnType the bean class whose property types are used for column type conversion,
     *        must not be {@code null}. CSV columns with no matching property on the bean class are loaded as {@code String}
     * @return a Dataset with typed columns
     *
     * @throws IllegalArgumentException if {@code source} is null, or {@code beanClassForColumnType} is null, has no bean properties, or has
     *
     *         conflicting or invalid property metadata, or the selected output header contains a null, empty, or duplicate column name.
     * @throws UncheckedIOException if reading the supplied source throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than
     *
     *         the header.
     * @throws RuntimeException if a configured header or row parser throws another unchecked exception, or a selected column value cannot be
     *
     *         converted by its configured type.
     * @see #load(Reader)
     * @see #load(Reader, Collection, Class)
     * @see #load(Reader, Collection, long, long, Class)
     * @see #load(Reader, Collection, long, long, Predicate, Class)
     */
    public static Dataset load(final Reader source, final Class<?> beanClassForColumnType)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        return load(source, null, beanClassForColumnType);
    }

    /**
     * Loads CSV data from a Reader with column selection and type conversion based on a bean class.
     * Only selected columns are loaded and converted to their corresponding types.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Reader reader = new StringReader(csvData)) {
     *     Dataset ds = CsvUtil.load(
     *         reader,
     *         Arrays.asList("name", "age"),
     *         Person.class
     *     );
     * }
     * }</pre>
     *
     * @param source the Reader providing CSV data, must not be {@code null}
     * @param selectColumnNames a Collection of column names to select; {@code null} (unspecified) includes all columns; an empty collection selects no columns (an empty/zero-column result)
     * @param beanClassForColumnType the bean class whose property types are used for column type conversion,
     *        must not be {@code null}. CSV columns with no matching property on the bean class are loaded as {@code String}
     * @return a Dataset with typed columns
     *
     * @throws IllegalArgumentException if {@code source} is null, or a selected column is missing from the header, or {@code beanClassForColumnType}
     *
     *         is null, has no bean properties, or has conflicting or invalid property metadata, or the selected output header contains a null,
     *
     *         empty, or duplicate column name.
     * @throws UncheckedIOException if reading the supplied source throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than
     *
     *         the header.
     * @throws RuntimeException if a configured header or row parser throws another unchecked exception, or a selected column value cannot be
     *
     *         converted by its configured type.
     * @see #load(Reader, Class)
     * @see #load(Reader, Collection, long, long, Class)
     * @see #load(Reader, Collection, long, long, Predicate, Class)
     */
    public static Dataset load(final Reader source, final Collection<String> selectColumnNames, final Class<?> beanClassForColumnType)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        return load(source, selectColumnNames, 0, Long.MAX_VALUE, beanClassForColumnType);
    }

    /**
     * Loads CSV data from a Reader with column selection, pagination, and type conversion.
     * This method combines type conversion with offset and limit capabilities.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Reader reader = new FileReader("large.csv")) {
     *     // Load rows 500-599 with type conversion
     *     Dataset ds = CsvUtil.load(reader, null, 500, 100, Product.class);
     * }
     * }</pre>
     *
     * @param source the Reader providing CSV data, must not be {@code null}
     * @param selectColumnNames a Collection of column names to select; {@code null} (unspecified) includes all columns; an empty collection selects no columns (an empty/zero-column result)
     * @param offset the number of data rows to skip from the beginning (after header)
     * @param count the maximum number of rows to load
     * @param beanClassForColumnType the bean class whose property types are used for column type conversion,
     *        must not be {@code null}. CSV columns with no matching property on the bean class are loaded as {@code String}
     * @return a Dataset with typed columns
     *
     * @throws IllegalArgumentException if {@code source} is null, or {@code offset} or {@code count} is negative, or a selected column is missing
     *
     *         from the header, or {@code beanClassForColumnType} is null, has no bean properties, or has conflicting or invalid property metadata,
     *
     *         or the selected output header contains a null, empty, or duplicate column name.
     * @throws UncheckedIOException if reading the supplied source throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than
     *
     *         the header.
     * @throws RuntimeException if a configured header or row parser throws another unchecked exception, or a selected column value cannot be
     *
     *         converted by its configured type.
     * @see #load(Reader, Class)
     * @see #load(Reader, Collection, Class)
     * @see #load(Reader, Collection, long, long, Predicate, Class)
     */
    public static Dataset load(final Reader source, final Collection<String> selectColumnNames, final long offset, final long count,
            final Class<?> beanClassForColumnType) throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        return load(source, selectColumnNames, offset, count, Fn.alwaysTrue(), beanClassForColumnType);
    }

    /**
     * Loads CSV data from a Reader with full control including type conversion and row filtering.
     * This is the most comprehensive method for loading typed CSV data from readers.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Reader reader = new FileReader("employees.csv")) {
     *     // Load senior employees (age > 40) with type conversion
     *     Predicate<String[]> seniorFilter = row -> Integer.parseInt(row[2]) > 40;
     *     Dataset ds = CsvUtil.load(
     *         reader,
     *         Arrays.asList("id", "name", "age", "department"),
     *         0, Long.MAX_VALUE,
     *         seniorFilter,
     *         Employee.class
     *     );
     * }
     * }</pre>
     *
     * @param source the Reader providing CSV data, must not be {@code null}
     * @param selectColumnNames a Collection of column names to select; {@code null} (unspecified) includes all columns; an empty collection selects no columns (an empty/zero-column result)
     * @param offset the number of data rows to skip from the beginning (after header)
     * @param count the maximum number of matching rows to load
     * @param rowFilter predicate applied to each data row (as a {@code String[]} of field values); return {@code true} to include the row; must not be {@code null}
     * @param beanClassForColumnType the bean class whose property types are used for column type conversion,
     *        must not be {@code null}. CSV columns with no matching property on the bean class are loaded as {@code String}
     * @return a Dataset with typed and filtered data
     *
     * @throws IllegalArgumentException if {@code source} is null, or {@code offset} or {@code count} is negative, or {@code rowFilter} is null, or a
     *
     *         selected column is missing from the header, or {@code beanClassForColumnType} is null, has no bean properties, or has conflicting or
     *
     *         invalid property metadata, or the selected output header contains a null, empty, or duplicate column name.
     * @throws UncheckedIOException if reading the supplied source throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than
     *
     *         the header.
     * @throws RuntimeException if a configured header or row parser throws another unchecked exception, or the row filter throws an unchecked
     *
     *         exception, or a selected column value cannot be converted by its configured type.
     * @see #load(Reader, Class)
     * @see #load(Reader, Collection, Class)
     * @see #load(Reader, Collection, long, long, Class)
     * @see #load(File, Collection, long, long, Predicate, Class)
     */
    @SuppressFBWarnings("RV_DONT_JUST_NULL_CHECK_READLINE")
    public static Dataset load(final Reader source, final Collection<String> selectColumnNames, long offset, long count,
            final Predicate<? super String[]> rowFilter, final Class<?> beanClassForColumnType)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgument(offset >= 0 && count >= 0, "'offset'=%s and 'count'=%s cannot be negative", offset, count);
        N.checkArgNotNull(rowFilter, cs.rowFilter);
        N.checkArgNotNull(beanClassForColumnType, cs.beanClassForColumnType);

        final Function<String, String[]> headerParser = getCurrentHeaderParser();
        final BiConsumer<String, String[]> lineParser = getCurrentLineParser();
        final BeanInfo beanInfo = ParserUtil.getBeanInfo(beanClassForColumnType);
        final CsvRecordReader records = new CsvRecordReader(source);

        try {
            final String[] titles = records.readHeader(headerParser);

            if (titles == null) {
                return N.newEmptyDataset();
            }

            final int columnCount = titles.length;
            final boolean noSelectColumnNamesSpecified = selectsWholeHeader(selectColumnNames, titles);
            final Set<String> selectPropNameSet = noSelectColumnNamesSpecified ? null : N.newHashSet(selectColumnNames);
            final int selectColumnCount = noSelectColumnNamesSpecified ? columnCount : selectPropNameSet.size();
            final List<String> columnNameList = new ArrayList<>(selectColumnCount);
            final boolean[] isColumnSelected = noSelectColumnNamesSpecified ? null : new boolean[columnCount];
            final int[] selectedColumnIndexes = noSelectColumnNamesSpecified ? null : new int[selectColumnCount];

            if (noSelectColumnNamesSpecified) {
                columnNameList.addAll(Arrays.asList(titles));
            } else {
                for (int i = 0, idx = 0; i < columnCount; i++) {
                    if (selectPropNameSet.remove(titles[i])) {
                        columnNameList.add(titles[i]);
                        isColumnSelected[i] = true;
                        selectedColumnIndexes[idx++] = i;
                    }
                }

                if (N.notEmpty(selectPropNameSet)) {
                    throw columnsNotFoundInHeader(selectPropNameSet, titles);
                }
            }

            validateDatasetColumnNames(columnNameList);

            final PropInfo[] selectedPropInfos = new PropInfo[selectColumnCount];

            for (int i = 0; i < selectColumnCount; i++) {
                selectedPropInfos[i] = beanInfo.getPropInfo(columnNameList.get(i));
            }

            while (offset-- > 0 && records.nextRecord(lineParser)) { // NOSONAR
                // continue
            }

            @SuppressWarnings("unchecked")
            final List<Object>[] columns = new List[selectColumnCount];
            final List<List<Object>> columnList = new ArrayList<>(selectColumnCount);

            for (int i = 0; i < selectColumnCount; i++) {
                final List<Object> col = new ArrayList<>();
                columns[i] = col;
                columnList.add(col);
            }

            if (count > 0) {
                long resultCount = 0;
                final String[] row = new String[columnCount];
                final boolean[] neededColumns = neededColumns(rowFilter, isColumnSelected);

                while (records.nextRecord(lineParser)) {
                    records.parseRecordInto(lineParser, row, neededColumns);

                    if (!rowFilter.test(row)) {
                        continue;
                    }

                    if (noSelectColumnNamesSpecified) {
                        for (int i = 0; i < selectColumnCount; i++) {
                            final PropInfo propInfo = selectedPropInfos[i];
                            columns[i].add(propInfo == null ? row[i] : propInfo.readPropValue(row[i]));
                        }
                    } else {
                        for (int i = 0; i < selectColumnCount; i++) {
                            final PropInfo propInfo = selectedPropInfos[i];
                            final String val = row[selectedColumnIndexes[i]];
                            columns[i].add(propInfo == null ? val : propInfo.readPropValue(val));
                        }
                    }

                    if (++resultCount >= count) {
                        break;
                    }
                }
            }

            return new RowDataset(columnNameList, columnList, null, true);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Loads CSV data from a file with all columns included and provided column-to-type mapping.
     * Columns present in {@code columnTypeMap} will be parsed into the specified {@link Type};
     * all other columns default to {@link String}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Type<?>> typeMap = new HashMap<>();
     * typeMap.put("id", Type.of(Long.class));
     * // typeMap.put("name", Type.of(String.class)); // String is default
     * typeMap.put("price", Type.of(Double.class));
     * typeMap.put("active", Type.of(Boolean.class));
     *
     * Dataset ds = CsvUtil.load(new File("products.csv"), typeMap);
     * }</pre>
     *
     * @param source the File containing CSV data, must not be {@code null}
     * @param columnTypeMap a mapping of column names to their target {@link Type}s; must not be {@code null} or empty.
     *        Missing columns and entries mapped to {@code null} default to {@link String}
     * @return a Dataset with explicitly typed columns
     * @throws IllegalArgumentException if {@code source} is null, or a failed file open identifies it as a directory, or {@code columnTypeMap} is null or
     *         empty, or the selected output header contains a null, empty, or duplicate column name.
     * @throws UncheckedIOException if opening or reading the source, or closing an owned file reader, throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than the
     *         header.
     * @throws RuntimeException if a configured header or row parser throws another unchecked exception, or a selected column value cannot be converted by
     *         its configured type.
     * @see #load(File, Collection, long, long, Predicate, Map)
     */
    public static Dataset load(final File source, final Map<String, ? extends Type<?>> columnTypeMap)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        return load(source, null, 0, Long.MAX_VALUE, columnTypeMap);
    }

    /**
     * Loads CSV data from a file with specified column selection, pagination, and provided column-to-type mapping.
     * Columns present in {@code columnTypeMap} will be parsed into the specified {@link Type};
     * other columns default to {@link String}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Type<?>> typeMap = new HashMap<>();
     * typeMap.put("id", Type.of(Long.class));
     * // typeMap.put("name", Type.of(String.class)); // String is default
     * typeMap.put("price", Type.of(Double.class));
     * typeMap.put("active", Type.of(Boolean.class));
     *
     * Dataset ds = CsvUtil.load(new File("products.csv"), Arrays.asList("id", "name", "price", "active"), 1000, 1000, typeMap);
     * }</pre>
     *
     * @param source the File containing CSV data, must not be {@code null}
     * @param selectColumnNames a Collection of column names to select; {@code null} (unspecified) includes all columns; an empty collection selects no columns (an empty/zero-column result)
     * @param offset the number of data rows to skip from the beginning (after header)
     * @param count the maximum number of rows to load
     * @param columnTypeMap a mapping of column names to their target {@link Type}s; must not be {@code null} or empty.
     *        Missing columns and entries mapped to {@code null} default to {@link String}
     * @return a Dataset with typed columns
     * @throws IllegalArgumentException if {@code source} is null, or a failed file open identifies it as a directory, or {@code offset} or {@code count}
     *         is negative, or a selected column is missing from the header, or {@code columnTypeMap} is null or empty, or the selected output header
     *         contains a null, empty, or duplicate column name.
     * @throws UncheckedIOException if opening or reading the source, or closing an owned file reader, throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than the
     *         header.
     * @throws RuntimeException if a configured header or row parser throws another unchecked exception, or a selected column value cannot be converted by
     *         its configured type.
     * @see #load(File, Collection, long, long, Predicate, Map)
     */
    public static Dataset load(final File source, final Collection<String> selectColumnNames, final long offset, final long count,
            final Map<String, ? extends Type<?>> columnTypeMap) throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        return load(source, selectColumnNames, offset, count, Fn.alwaysTrue(), columnTypeMap);
    }

    /**
     * Loads CSV data from a file with specified column selection, pagination, row filtering and provided column-to-type mapping.
     * Columns present in {@code columnTypeMap} will be parsed into the specified {@link Type};
     * other columns default to {@link String}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Type<?>> typeMap = new HashMap<>();
     * typeMap.put("id", Type.of(Long.class));
     * // typeMap.put("name", Type.of(String.class)); // String is default
     * typeMap.put("price", Type.of(Double.class));
     * typeMap.put("active", Type.of(Boolean.class));
     *
     * // Load only products with active status
     * Predicate<String[]> activeFilter = row -> Boolean.parseBoolean(row[3]);
     * Dataset ds = CsvUtil.load(new File("products.csv"), Arrays.asList("id", "name", "price", "active"), 1000, 1000, activeFilter, typeMap);
     * }</pre>
     *
     * @param source the File containing CSV data, must not be {@code null}
     * @param selectColumnNames a Collection of column names to select; {@code null} (unspecified) includes all columns; an empty collection selects no columns (an empty/zero-column result)
     * @param offset the number of data rows to skip from the beginning (after header)
     * @param count the maximum number of matching rows to load
     * @param rowFilter predicate applied to each data row (as a {@code String[]} of field values); return {@code true} to include the row; must not be {@code null}
     * @param columnTypeMap a mapping of column names to their target {@link Type}s; must not be {@code null} or empty.
     *        Missing columns and entries mapped to {@code null} default to {@link String}
     * @return a Dataset with typed and filtered data
     * @throws IllegalArgumentException if {@code source} is null, or a failed file open identifies it as a directory, or {@code offset} or {@code count}
     *         is negative, or {@code rowFilter} is null, or a selected column is missing from the header, or {@code columnTypeMap} is null or empty, or
     *         the selected output header contains a null, empty, or duplicate column name.
     * @throws UncheckedIOException if opening or reading the source, or closing an owned file reader, throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than the
     *         header.
     * @throws RuntimeException if a configured header or row parser throws another unchecked exception, or the row filter throws an unchecked exception,
     *         or a selected column value cannot be converted by its configured type.
     */
    public static Dataset load(final File source, final Collection<String> selectColumnNames, final long offset, final long count,
            final Predicate<? super String[]> rowFilter, final Map<String, ? extends Type<?>> columnTypeMap)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgument(offset >= 0 && count >= 0, "'offset'=%s and 'count'=%s cannot be negative", offset, count);
        N.checkArgNotNull(rowFilter, cs.rowFilter);
        if (N.isEmpty(columnTypeMap)) {
            throw new IllegalArgumentException("columnTypeMap cannot be null or empty");
        }

        try (Reader reader = IOUtil.newFileReader(source)) {
            return load(reader, selectColumnNames, offset, count, rowFilter, columnTypeMap);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Loads CSV data from a Reader with all columns included and provided column-to-type mapping.
     * Columns present in {@code columnTypeMap} will be parsed into the specified {@link Type};
     * all other columns default to {@link String}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Type<?>> typeMap = new HashMap<>();
     * typeMap.put("id", Type.of(Long.class));
     * // typeMap.put("name", Type.of(String.class)); // String is default
     * typeMap.put("price", Type.of(Double.class));
     * typeMap.put("active", Type.of(Boolean.class));
     *
     * try (Reader reader = new FileReader("products.csv")) {
     *     // Load all products with explicitly typed columns
     *     Dataset ds = CsvUtil.load(reader, typeMap);
     * }
     * }</pre>
     *
     * @param source the Reader providing CSV data, must not be {@code null}
     * @param columnTypeMap a mapping of column names to their target {@link Type}s; must not be {@code null} or empty.
     *        Missing columns and entries mapped to {@code null} default to {@link String}
     * @return a Dataset with explicitly typed columns
     *
     * @throws IllegalArgumentException if {@code source} is null, or {@code columnTypeMap} is null or empty, or the selected output header contains
     *
     *         a null, empty, or duplicate column name.
     * @throws UncheckedIOException if reading the supplied source throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than
     *
     *         the header.
     * @throws RuntimeException if a configured header or row parser throws another unchecked exception, or a selected column value cannot be
     *
     *         converted by its configured type.
     * @see #load(Reader, Collection, long, long, Predicate, Map)
     */
    public static Dataset load(final Reader source, final Map<String, ? extends Type<?>> columnTypeMap)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        return load(source, null, 0, Long.MAX_VALUE, columnTypeMap);
    }

    /**
     * Loads CSV data from a Reader with specified column selection, pagination, and provided column-to-type mapping.
     * Columns present in {@code columnTypeMap} will be parsed into the specified {@link Type};
     * other columns default to {@link String}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Type<?>> typeMap = new HashMap<>();
     * typeMap.put("id", Type.of(Long.class));
     * // typeMap.put("name", Type.of(String.class)); // String is default
     * typeMap.put("price", Type.of(Double.class));
     * typeMap.put("active", Type.of(Boolean.class));
     *
     * try (Reader reader = new FileReader("products.csv")) {
     *     // Skip the first 1000 rows, then load up to the next 1000 products
     *     Dataset ds = CsvUtil.load(reader, Arrays.asList("id", "name", "price", "active"), 1000, 1000, typeMap);
     * }
     * }</pre>
     *
     * @param source the Reader providing CSV data, must not be {@code null}
     * @param selectColumnNames a Collection of column names to select; {@code null} (unspecified) includes all columns; an empty collection selects no columns (an empty/zero-column result)
     * @param offset the number of data rows to skip from the beginning (after header)
     * @param count the maximum number of rows to load
     * @param columnTypeMap a mapping of column names to their target {@link Type}s; must not be {@code null} or empty.
     *        Missing columns and entries mapped to {@code null} default to {@link String}
     * @return a Dataset with typed columns
     *
     * @throws IllegalArgumentException if {@code source} is null, or {@code offset} or {@code count} is negative, or a selected column is missing
     *
     *         from the header, or {@code columnTypeMap} is null or empty, or the selected output header contains a null, empty, or duplicate column
     *
     *         name.
     * @throws UncheckedIOException if reading the supplied source throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than
     *
     *         the header.
     * @throws RuntimeException if a configured header or row parser throws another unchecked exception, or a selected column value cannot be
     *
     *         converted by its configured type.
     * @see #load(Reader, Collection, long, long, Predicate, Map)
     */
    public static Dataset load(final Reader source, final Collection<String> selectColumnNames, final long offset, final long count,
            final Map<String, ? extends Type<?>> columnTypeMap) throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        return load(source, selectColumnNames, offset, count, Fn.alwaysTrue(), columnTypeMap);
    }

    /**
     * Loads CSV data from a Reader with specified column selection, pagination, row filtering and provided column-to-type mapping.
     * Columns present in {@code columnTypeMap} will be parsed into the specified {@link Type};
     * other columns default to {@link String}.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * Map<String, Type<?>> typeMap = new HashMap<>();
     * typeMap.put("id", Type.of(Long.class));
     * // typeMap.put("name", Type.of(String.class)); // String is default
     * typeMap.put("price", Type.of(Double.class));
     * typeMap.put("active", Type.of(Boolean.class));
     *
     * // Load only products with active status
     * Predicate<String[]> activeFilter = row -> Boolean.parseBoolean(row[3]);
     *
     * try (Reader reader = new FileReader("products.csv")) {
     *      Dataset ds = CsvUtil.load(reader, Arrays.asList("id", "name", "price", "active"), 1000, 1000, activeFilter, typeMap);
     * }
     * }</pre>
     *
     * @param source the Reader providing CSV data, must not be {@code null}
     * @param selectColumnNames a Collection of column names to select; {@code null} (unspecified) includes all columns; an empty collection selects no columns (an empty/zero-column result)
     * @param offset the number of data rows to skip from the beginning (after header)
     * @param count the maximum number of matching rows to load
     * @param rowFilter predicate applied to each data row (as a {@code String[]} of field values); return {@code true} to include the row; must not be {@code null}
     * @param columnTypeMap a mapping of column names to their target {@link Type}s; must not be {@code null} or empty.
     *        Missing columns and entries mapped to {@code null} default to {@link String}
     * @return a Dataset with typed and filtered data
     *
     * @throws IllegalArgumentException if {@code source} is null, or {@code offset} or {@code count} is negative, or {@code rowFilter} is null, or a
     *
     *         selected column is missing from the header, or {@code columnTypeMap} is null or empty, or the selected output header contains a null,
     *
     *         empty, or duplicate column name.
     * @throws UncheckedIOException if reading the supplied source throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than
     *
     *         the header.
     * @throws RuntimeException if a configured header or row parser throws another unchecked exception, or the row filter throws an unchecked
     *
     *         exception, or a selected column value cannot be converted by its configured type.
     */
    @SuppressFBWarnings("RV_DONT_JUST_NULL_CHECK_READLINE")
    public static Dataset load(final Reader source, final Collection<String> selectColumnNames, long offset, long count,
            final Predicate<? super String[]> rowFilter, final Map<String, ? extends Type<?>> columnTypeMap)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgument(offset >= 0 && count >= 0, "'offset'=%s and 'count'=%s cannot be negative", offset, count);
        N.checkArgNotNull(rowFilter, cs.rowFilter);

        if (N.isEmpty(columnTypeMap)) {
            throw new IllegalArgumentException("columnTypeMap cannot be null or empty");
        }

        final Function<String, String[]> headerParser = getCurrentHeaderParser();
        final BiConsumer<String, String[]> lineParser = getCurrentLineParser();
        final CsvRecordReader records = new CsvRecordReader(source);

        try {
            final String[] titles = records.readHeader(headerParser);

            if (titles == null) {
                return N.newEmptyDataset();
            }

            final int columnCount = titles.length;
            final boolean noSelectColumnNamesSpecified = selectsWholeHeader(selectColumnNames, titles);
            final Set<String> selectPropNameSet = noSelectColumnNamesSpecified ? null : N.newHashSet(selectColumnNames);
            final int selectColumnCount = noSelectColumnNamesSpecified ? columnCount : selectPropNameSet.size();

            final List<String> columnNameList = new ArrayList<>(selectColumnCount);
            final boolean[] isColumnSelected = noSelectColumnNamesSpecified ? null : new boolean[columnCount];
            final int[] selectedColumnIndexes = noSelectColumnNamesSpecified ? null : new int[selectColumnCount];

            if (noSelectColumnNamesSpecified) {
                columnNameList.addAll(Arrays.asList(titles));
            } else {
                for (int i = 0, idx = 0; i < columnCount; i++) {
                    if (selectPropNameSet.remove(titles[i])) {
                        columnNameList.add(titles[i]);
                        isColumnSelected[i] = true;
                        selectedColumnIndexes[idx++] = i;
                    }
                }

                if (N.notEmpty(selectPropNameSet)) {
                    throw columnsNotFoundInHeader(selectPropNameSet, titles);
                }
            }

            validateDatasetColumnNames(columnNameList);

            final Map<String, Type<?>> columnTypeMapToUse = (Map<String, Type<?>>) columnTypeMap;
            final Type<?>[] selectedColumnTypes = new Type<?>[selectColumnCount];
            @SuppressWarnings("unchecked")
            final List<Object>[] columns = new List[selectColumnCount];
            final List<List<Object>> columnList = new ArrayList<>(selectColumnCount);

            for (int i = 0; i < selectColumnCount; i++) {
                final Type<?> columnType = columnTypeMapToUse.get(columnNameList.get(i));
                selectedColumnTypes[i] = columnType == null ? strType : columnType;
                final List<Object> col = new ArrayList<>();
                columns[i] = col;
                columnList.add(col);
            }

            while (offset-- > 0 && records.nextRecord(lineParser)) { // NOSONAR
                // continue
            }

            if (count > 0) {
                long resultCount = 0;
                final String[] row = new String[columnCount];
                final boolean[] neededColumns = neededColumns(rowFilter, isColumnSelected);

                while (records.nextRecord(lineParser)) {
                    records.parseRecordInto(lineParser, row, neededColumns);

                    if (!rowFilter.test(row)) {
                        continue;
                    }

                    if (noSelectColumnNamesSpecified) {
                        for (int i = 0; i < selectColumnCount; i++) {
                            columns[i].add(selectedColumnTypes[i].valueOf(row[i]));
                        }
                    } else {
                        for (int i = 0; i < selectColumnCount; i++) {
                            columns[i].add(selectedColumnTypes[i].valueOf(row[selectedColumnIndexes[i]]));
                        }
                    }

                    if (++resultCount >= count) {
                        break;
                    }
                }
            }

            return new RowDataset(columnNameList, columnList, null, true);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Loads CSV data from a file with custom row extraction logic.
     * The row extractor receives column names and row data to produce typed output.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * TriConsumer<List<String>, DisposableArray<String>, Object[]> extractor =
     *     (columns, row, output) -> {
     *         output[0] = row.get(0);                    // name as String
     *         output[1] = Integer.parseInt(row.get(1));  // age as int
     *         output[2] = LocalDate.parse(row.get(2));   // date as LocalDate
     *     };
     *
     * Dataset ds = CsvUtil.load(new File("data.csv"), extractor);
     * }</pre>
     *
     * @param source the File containing CSV data, must not be {@code null}
     * @param rowExtractor custom logic to extract and convert row data;
     *        The first parameter is the column name list, the second is the disposable row data array,
     *        and the third is the output array to populate
     * @return a Dataset with custom extracted data
     * @throws IllegalArgumentException if {@code source} is null, or a failed file open identifies it as a directory, or {@code rowExtractor} is null, or
     *         the selected output header contains a null, empty, or duplicate column name.
     * @throws UncheckedIOException if opening or reading the source, or closing an owned file reader, throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than the
     *         header.
     * @throws RuntimeException if a configured header or row parser throws another unchecked exception, or {@code rowExtractor} throws an unchecked
     *         exception.
     */
    public static Dataset load(final File source,
            final TriConsumer<? super List<String>, ? super NoCachingNoUpdating.DisposableArray<String>, Object[]> rowExtractor)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        return load(source, null, rowExtractor);
    }

    /**
     * Loads CSV data from a file with column selection and custom row extraction.
     * Only selected columns are passed to the row extractor.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * TriConsumer<List<String>, DisposableArray<String>, Object[]> extractor =
     *     (columns, row, output) -> {
     *         // Process only selected columns
     *         output[0] = row.get(0).toUpperCase();
     *         output[1] = Double.parseDouble(row.get(1)) * 1.1;  // Add 10%
     *     };
     *
     * Dataset ds = CsvUtil.load(
     *     new File("prices.csv"),
     *     Arrays.asList("product", "price"),
     *     extractor
     * );
     * }</pre>
     *
     * @param source the File containing CSV data, must not be {@code null}
     * @param selectColumnNames a Collection of column names to select; {@code null} (unspecified) includes all columns; an empty collection selects no columns (an empty/zero-column result)
     * @param rowExtractor custom logic to extract and convert row data;
     *        The first parameter is the selected column name list, the second is the disposable row data array,
     *        and the third is the output array to populate
     * @return a Dataset with custom extracted data
     * @throws IllegalArgumentException if {@code source} is null, or a failed file open identifies it as a directory, or {@code rowExtractor} is null, or
     *         a selected column is missing from the header, or the selected output header contains a null, empty, or duplicate column name.
     * @throws UncheckedIOException if opening or reading the source, or closing an owned file reader, throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than the
     *         header.
     * @throws RuntimeException if a configured header or row parser throws another unchecked exception, or {@code rowExtractor} throws an unchecked
     *         exception.
     */
    public static Dataset load(final File source, final Collection<String> selectColumnNames,
            final TriConsumer<? super List<String>, ? super NoCachingNoUpdating.DisposableArray<String>, Object[]> rowExtractor)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        return load(source, selectColumnNames, 0, Long.MAX_VALUE, Fn.alwaysTrue(), rowExtractor);
    }

    /**
     * Loads CSV data from a file with pagination and custom row extraction.
     * Allows processing a subset of rows with custom logic.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * TriConsumer<List<String>, DisposableArray<String>, Object[]> extractor =
     *     (columns, row, output) -> {
     *         // Custom parsing logic
     *         output[0] = parseCustomFormat(row.get(0));
     *         output[1] = validateAndConvert(row.get(1));
     *     };
     *
     * // Process rows 100-199
     * Dataset ds = CsvUtil.load(new File("large.csv"), 100, 100, extractor);
     * }</pre>
     *
     * @param source the File containing CSV data, must not be {@code null}
     * @param offset the number of data rows to skip from the beginning (after header)
     * @param count the maximum number of rows to load
     * @param rowExtractor custom logic to extract and convert row data;
     *        The first parameter is the column name list, the second is the disposable row data array,
     *        and the third is the output array to populate
     * @return a Dataset with custom extracted data
     * @throws IllegalArgumentException if {@code source} is null, or a failed file open identifies it as a directory, or {@code offset} or {@code count}
     *         is negative, or {@code rowExtractor} is null, or the selected output header contains a null, empty, or duplicate column name.
     * @throws UncheckedIOException if opening or reading the source, or closing an owned file reader, throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than the
     *         header.
     * @throws RuntimeException if a configured header or row parser throws another unchecked exception, or {@code rowExtractor} throws an unchecked
     *         exception.
     */
    public static Dataset load(final File source, final long offset, final long count,
            final TriConsumer<? super List<String>, ? super NoCachingNoUpdating.DisposableArray<String>, Object[]> rowExtractor)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        return load(source, null, offset, count, Fn.alwaysTrue(), rowExtractor);
    }

    /**
     * Loads CSV data from a File source with full control over column selection, pagination, row filtering,
     * and custom row extraction.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * TriConsumer<List<String>, DisposableArray<String>, Object[]> extractor =
     *     (columns, row, output) -> {
     *         output[0] = row.get(0);                    // name
     *         output[1] = Integer.parseInt(row.get(1));  // age
     *     };
     *
     * // Load all rows matching the filter with custom extraction
     * Predicate<String[]> filter = row -> Integer.parseInt(row[1]) > 18;
     * Dataset ds = CsvUtil.load(new File("data.csv"), Arrays.asList("name", "age"), 0, 100, filter, extractor);
     *
     * // Load with no filtering (always-true filter)
     * Dataset ds2 = CsvUtil.load(new File("data.csv"), null, 50, 200, row -> true, extractor);
     *
     * // Load from empty file returns empty Dataset
     * Dataset ds3 = CsvUtil.load(new File("empty.csv"), null, 0, Long.MAX_VALUE, row -> true, extractor);
     *
     * // Load with all columns selected and zero offset
     * Dataset ds4 = CsvUtil.load(new File("small.csv"), null, 0, Long.MAX_VALUE, row -> true, extractor);
     * }</pre>
     *
     * @param source the File source to load CSV data from, must not be {@code null}
     * @param selectColumnNames a Collection of column names to select; {@code null} (unspecified) includes all columns; an empty collection selects no columns (an empty/zero-column result)
     * @param offset the number of data rows to skip from the beginning (after header)
     * @param count the maximum number of matching rows to load
     * @param rowFilter predicate applied to each data row (as a {@code String[]} of field values); return {@code true} to include the row; must not be {@code null}
     * @param rowExtractor a TriConsumer to extract row data into the output array;
     *        The first parameter is the selected column names, the second is the disposable row data array,
     *        and the third is the output array to populate
     * @return a Dataset containing the loaded CSV data
     * @throws IllegalArgumentException if {@code source} is null, or a failed file open identifies it as a directory, or {@code offset} or {@code count}
     *         is negative, or {@code rowFilter} is null, or {@code rowExtractor} is null, or a selected column is missing from the header, or the selected
     *         output header contains a null, empty, or duplicate column name.
     * @throws UncheckedIOException if opening or reading the source, or closing an owned file reader, throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than the
     *         header.
     * @throws RuntimeException if a configured header or row parser throws another unchecked exception, or the row filter throws an unchecked exception,
     *         or {@code rowExtractor} throws an unchecked exception.
     */
    public static Dataset load(final File source, final Collection<String> selectColumnNames, final long offset, final long count,
            final Predicate<? super String[]> rowFilter,
            final TriConsumer<? super List<String>, ? super NoCachingNoUpdating.DisposableArray<String>, Object[]> rowExtractor)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgument(offset >= 0 && count >= 0, "'offset'=%s and 'count'=%s cannot be negative", offset, count);
        N.checkArgNotNull(rowFilter, cs.rowFilter);
        N.checkArgNotNull(rowExtractor, cs.rowExtractor);

        try (Reader reader = IOUtil.newFileReader(source)) {
            return load(reader, selectColumnNames, offset, count, rowFilter, rowExtractor);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Loads CSV data from a Reader source using a custom row extractor function.
     *
     * <p>This method provides maximum flexibility for custom data extraction and transformation.
     * The row extractor function receives the column names, row data, and an output array,
     * allowing you to implement custom type conversion, data validation, or transformation logic.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Reader reader = new FileReader("data.csv")) {
     *     Dataset result = CsvUtil.load(reader, (columnNames, rowData, output) -> {
     *         // Custom extraction logic
     *         output[0] = Integer.parseInt(rowData.get(0));
     *         output[1] = rowData.get(1).toUpperCase();
     *     });
     * }
     * }</pre>
     *
     * @param source the Reader source to read CSV data from
     * @param rowExtractor a TriConsumer to extract the row data to the output array;
     *      the first parameter is the column names, the second is the row data, and the third is the output array
     * @return a Dataset containing the loaded CSV data
     *
     * @throws IllegalArgumentException if {@code source} is null, or {@code rowExtractor} is null, or the selected output header contains a null,
     *
     *         empty, or duplicate column name.
     * @throws UncheckedIOException if reading the supplied source throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than
     *
     *         the header.
     * @throws RuntimeException if a configured header or row parser throws another unchecked exception, or {@code rowExtractor} throws an unchecked
     *
     *         exception.
     * @see #load(Reader, Collection, TriConsumer)
     */
    public static Dataset load(final Reader source,
            final TriConsumer<? super List<String>, ? super NoCachingNoUpdating.DisposableArray<String>, Object[]> rowExtractor)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        return load(source, null, rowExtractor);
    }

    /**
     * Loads CSV data from a Reader source with column selection and a custom row extractor function.
     *
     * <p>This method allows you to select specific columns from the CSV file while using a custom
     * row extractor for flexible data processing. Only the selected columns will be included in
     * the resulting Dataset.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Reader reader = new FileReader("employees.csv")) {
     *     List<String> columns = Arrays.asList("name", "department", "salary");
     *     Dataset result = CsvUtil.load(reader, columns, (columnNames, rowData, output) -> {
     *         output[0] = rowData.get(0);                      // name
     *         output[1] = rowData.get(1);                      // department
     *         output[2] = Double.parseDouble(rowData.get(2));  // salary as double
     *     });
     * }
     * }</pre>
     *
     * @param source the Reader source to read CSV data from
     * @param selectColumnNames a Collection of column names to select; {@code null} (unspecified) includes all columns; an empty collection selects no columns (an empty/zero-column result)
     * @param rowExtractor a TriConsumer to extract the row data to the output array;
     *      the first parameter is the column names, the second is the row data, and the third is the output array
     * @return a Dataset containing the loaded CSV data with selected columns
     *
     * @throws IllegalArgumentException if {@code source} is null, or {@code rowExtractor} is null, or a selected column is missing from the header,
     *
     *         or the selected output header contains a null, empty, or duplicate column name.
     * @throws UncheckedIOException if reading the supplied source throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than
     *
     *         the header.
     * @throws RuntimeException if a configured header or row parser throws another unchecked exception, or {@code rowExtractor} throws an unchecked
     *
     *         exception.
     * @see #load(Reader, TriConsumer)
     * @see #load(Reader, Collection, long, long, Predicate, TriConsumer)
     */
    public static Dataset load(final Reader source, final Collection<String> selectColumnNames,
            final TriConsumer<? super List<String>, ? super NoCachingNoUpdating.DisposableArray<String>, Object[]> rowExtractor)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        return load(source, selectColumnNames, 0, Long.MAX_VALUE, Fn.alwaysTrue(), rowExtractor);
    }

    /**
     * Loads CSV data from a Reader source with pagination and a custom row extractor function.
     *
     * <p>This method supports pagination through the {@code offset} and {@code count} parameters,
     * allowing you to skip initial rows and limit the number of rows loaded. This is useful for
     * processing large CSV files in chunks or implementing pagination in data viewing applications.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Reader reader = new FileReader("large-dataset.csv")) {
     *     // Load rows 101-200 (skip first 100, load next 100)
     *     Dataset result = CsvUtil.load(reader, 100, 100, (columnNames, rowData, output) -> {
     *         // Custom extraction for each row
     *         for (int i = 0; i < rowData.length(); i++) {
     *             output[i] = rowData.get(i);
     *         }
     *     });
     * }
     * }</pre>
     *
     * @param source the Reader source to read CSV data from
     * @param offset the number of data rows to skip from the beginning (after header)
     * @param count the maximum number of rows to load
     * @param rowExtractor a TriConsumer to extract the row data to the output array;
     *      the first parameter is the column names, the second is the row data, and the third is the output array
     * @return a Dataset containing the loaded CSV data
     *
     * @throws IllegalArgumentException if {@code source} is null, or {@code offset} or {@code count} is negative, or {@code rowExtractor} is null,
     *
     *         or the selected output header contains a null, empty, or duplicate column name.
     * @throws UncheckedIOException if reading the supplied source throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than
     *
     *         the header.
     * @throws RuntimeException if a configured header or row parser throws another unchecked exception, or {@code rowExtractor} throws an unchecked
     *
     *         exception.
     * @see #load(Reader, TriConsumer)
     * @see #load(Reader, Collection, long, long, Predicate, TriConsumer)
     */
    public static Dataset load(final Reader source, final long offset, final long count,
            final TriConsumer<? super List<String>, ? super NoCachingNoUpdating.DisposableArray<String>, Object[]> rowExtractor)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        return load(source, null, offset, count, Fn.alwaysTrue(), rowExtractor);
    }

    /**
     * Loads CSV data from a Reader source with full control over column selection, pagination, row filtering,
     * and custom row extraction.
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * TriConsumer<List<String>, DisposableArray<String>, Object[]> extractor =
     *     (columns, row, output) -> {
     *         output[0] = row.get(0).toUpperCase();        // uppercase name
     *         output[1] = Double.parseDouble(row.get(1));  // price as double
     *     };
     *
     * // Load with filter and custom extraction from a Reader
     * try (Reader reader = new FileReader("data.csv")) {
     *     Predicate<String[]> filter = row -> !row[0].isEmpty();
     *     Dataset ds = CsvUtil.load(reader, Arrays.asList("name", "price"), 0, 500, filter, extractor);
     * }
     *
     * // Load with an always-true filter (all rows included)
     * try (Reader reader = new StringReader(csvContent)) {
     *     Dataset ds2 = CsvUtil.load(reader, null, 10, 50, row -> true, extractor);
     * }
     *
     * // Load from empty Reader returns empty Dataset
     * try (Reader reader = new StringReader("")) {
     *     Dataset ds3 = CsvUtil.load(reader, null, 0, Long.MAX_VALUE, row -> true, extractor);
     * }
     *
     * // Load with negative offset throws IllegalArgumentException
     * // CsvUtil.load(reader, null, -1, 10, null, extractor);
     * }</pre>
     *
     * @param source the Reader source to load CSV data from, must not be {@code null}
     * @param selectColumnNames a Collection of column names to select; {@code null} (unspecified) includes all columns; an empty collection selects no columns (an empty/zero-column result)
     * @param offset the number of data rows to skip from the beginning (after header)
     * @param count the maximum number of matching rows to load
     * @param rowFilter predicate applied to each data row (as a {@code String[]} of field values); return {@code true} to include the row; must not be {@code null}
     * @param rowExtractor a TriConsumer to extract row data into the output array;
     *        The first parameter is the selected column names, the second is the disposable row data array,
     *        and the third is the output array to populate
     * @return a Dataset containing the loaded CSV data
     *
     * @throws IllegalArgumentException if {@code source} is null, or {@code offset} or {@code count} is negative, or {@code rowFilter} is null, or
     *
     *         {@code rowExtractor} is null, or a selected column is missing from the header, or the selected output header contains a null, empty,
     *
     *         or duplicate column name.
     * @throws UncheckedIOException if reading the supplied source throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than
     *
     *         the header.
     * @throws RuntimeException if a configured header or row parser throws another unchecked exception, or the row filter throws an unchecked
     *
     *         exception, or {@code rowExtractor} throws an unchecked exception.
     */
    @SuppressFBWarnings("RV_DONT_JUST_NULL_CHECK_READLINE")
    public static Dataset load(final Reader source, final Collection<String> selectColumnNames, long offset, long count,
            final Predicate<? super String[]> rowFilter,
            final TriConsumer<? super List<String>, ? super NoCachingNoUpdating.DisposableArray<String>, Object[]> rowExtractor)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgument(offset >= 0 && count >= 0, "'offset'=%s and 'count'=%s cannot be negative", offset, count);
        N.checkArgNotNull(rowFilter, cs.rowFilter);
        N.checkArgNotNull(rowExtractor, cs.rowExtractor);

        final Function<String, String[]> headerParser = getCurrentHeaderParser();
        final BiConsumer<String, String[]> lineParser = getCurrentLineParser();
        final CsvRecordReader records = new CsvRecordReader(source);

        try {
            final String[] titles = records.readHeader(headerParser);

            if (titles == null) {
                return N.newEmptyDataset();
            }

            final int columnCount = titles.length;
            final boolean noSelectColumnNamesSpecified = selectsWholeHeader(selectColumnNames, titles);
            final Set<String> selectPropNameSet = noSelectColumnNamesSpecified ? null : N.newHashSet(selectColumnNames);
            final int selectColumnCount = noSelectColumnNamesSpecified ? columnCount : selectPropNameSet.size();
            final List<String> columnNameList = new ArrayList<>(selectColumnCount);
            final boolean[] isColumnSelected = noSelectColumnNamesSpecified ? null : new boolean[columnCount];
            final int[] selectedColumnIndexes = noSelectColumnNamesSpecified ? null : new int[selectColumnCount];

            if (noSelectColumnNamesSpecified) {
                columnNameList.addAll(Arrays.asList(titles));
            } else {
                for (int i = 0, idx = 0; i < columnCount; i++) {
                    if (selectPropNameSet.remove(titles[i])) {
                        isColumnSelected[i] = true;
                        selectedColumnIndexes[idx++] = i;
                        columnNameList.add(titles[i]);
                    }
                }

                if (N.notEmpty(selectPropNameSet)) {
                    throw columnsNotFoundInHeader(selectPropNameSet, titles);
                }
            }

            validateDatasetColumnNames(columnNameList);

            while (offset-- > 0 && records.nextRecord(lineParser)) { // NOSONAR
                // continue
            }

            @SuppressWarnings("unchecked")
            final List<Object>[] columns = new List[selectColumnCount];
            final List<List<Object>> columnList = new ArrayList<>(selectColumnCount);

            for (int i = 0; i < selectColumnCount; i++) {
                final List<Object> col = new ArrayList<>();
                columns[i] = col;
                columnList.add(col);
            }

            final List<String> immutableColumnNameList = ImmutableList.wrap(columnNameList);
            final String[] rowData = new String[columnCount];
            final String[] selectRowData = noSelectColumnNamesSpecified ? rowData : new String[selectColumnCount];
            final NoCachingNoUpdating.DisposableArray<String> disposableRowData = NoCachingNoUpdating.DisposableArray.wrap(selectRowData);
            final Object[] output = new Object[selectColumnCount];

            if (count > 0) {
                long resultCount = 0;
                final boolean[] neededColumns = neededColumns(rowFilter, isColumnSelected);

                while (records.nextRecord(lineParser)) {
                    records.parseRecordInto(lineParser, rowData, neededColumns);

                    if (!rowFilter.test(rowData)) {
                        continue;
                    }

                    if (!noSelectColumnNamesSpecified) {
                        for (int i = 0; i < selectColumnCount; i++) {
                            selectRowData[i] = rowData[selectedColumnIndexes[i]];
                        }
                    }

                    N.fill(output, null);

                    rowExtractor.accept(immutableColumnNameList, disposableRowData, output);

                    for (int i = 0; i < selectColumnCount; i++) {
                        columns[i].add(output[i]);
                    }

                    if (++resultCount >= count) {
                        break;
                    }
                }
            }

            // Columns are private; keep a separate header snapshot from any callback-visible header view.
            return new RowDataset(new ArrayList<>(columnNameList), columnList, null, true);
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Streams CSV data from a File source with the specified target type.
     * This method provides lazy evaluation of CSV data, reading rows on-demand rather than
     * loading the entire file into memory. The stream will automatically close the underlying
     * file reader when the stream is closed.
     *
     * <p>The target type can be:
     * <ul>
     *   <li>A bean class - rows are converted to bean instances</li>
     *   <li>Map - rows are converted to Map&lt;String, Object&gt;</li>
     *   <li>Collection - rows are converted to collections of column values</li>
     *   <li>A reference array - each selected field is converted to the array component type</li>
     *   <li>A single value type (e.g. String, Integer, LocalDate) - when only one column is selected</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Stream as bean objects
     * try (Stream<Person> stream = CsvUtil.stream(new File("people.csv"), Person.class)) {
     *     stream.filter(p -> p.getAge() > 18)
     *           .forEach(System.out::println);
     * }
     * }</pre>
     *
     * <p> CSV reading and header/selected-column validation occur when the returned stream is consumed. At that time, malformed CSV raises {@link
     *         ParsingException}, missing selected columns raise {@link IllegalArgumentException}, and reader failures raise {@link UncheckedIOException}.
     *         Unsupported target/column combinations, unmatched explicitly selected bean properties, and value-conversion failures are reported during
     *         consumption. Closing an owned reader can also raise {@code UncheckedIOException}.</p>
     * @param <T> the type of the elements in the stream
     * @param source the File source to load CSV data from
     * @param targetType the Class of the target type
     * @return a Stream of the specified target type containing the loaded CSV data
     * @throws IllegalArgumentException if {@code source} is null, or a failed file open identifies it as a directory, or {@code targetType} is null.
     * @throws UncheckedIOException if the file source cannot be opened for reading.
     * @see #stream(File, Collection, Class)
     * @see #stream(File, Collection, long, long, Predicate, Class)
     * @see #stream(Reader, Class, boolean)
     */
    public static <T> Stream<T> stream(final File source, final Class<? extends T> targetType) throws IllegalArgumentException, UncheckedIOException {
        return stream(source, null, targetType);
    }

    /**
     * Streams CSV data from a File source with specified column names and target type.
     * This method provides lazy evaluation with column selection - only specified columns
     * are included in the streamed objects.
     *
     * <p>The stream automatically closes the underlying file reader when closed.
     * For bean types, only properties matching the selected column names are populated.
     * Non-selected columns are ignored during processing.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Stream only name and age columns as Person beans
     * try (Stream<Person> stream = CsvUtil.stream(
     *         new File("people.csv"),
     *         Arrays.asList("name", "age"),
     *         Person.class)) {
     *     List<Person> adults = stream.filter(p -> p.getAge() >= 18)
     *                                 .collect(Collectors.toList());
     * }
     * }</pre>
     *
     * <p> CSV reading and header/selected-column validation occur when the returned stream is consumed. At that time, malformed CSV raises {@link
     *         ParsingException}, missing selected columns raise {@link IllegalArgumentException}, and reader failures raise {@link UncheckedIOException}.
     *         Unsupported target/column combinations, unmatched explicitly selected bean properties, and value-conversion failures are reported during
     *         consumption. Closing an owned reader can also raise {@code UncheckedIOException}.</p>
     * @param <T> the type of the elements in the stream
     * @param source the File source to load CSV data from
     * @param selectColumnNames a Collection of column names to select; {@code null} (unspecified) includes all columns; an empty collection selects no columns (an empty/zero-column result)
     * @param targetType the Class of the target type
     * @return a Stream of the specified target type containing the loaded CSV data
     * @throws IllegalArgumentException if {@code source} is null, or a failed file open identifies it as a directory, or {@code targetType} is null.
     * @throws UncheckedIOException if the file source cannot be opened for reading.
     * @see #stream(File, Class)
     * @see #stream(File, Collection, long, long, Predicate, Class)
     * @see #stream(Reader, Collection, Class, boolean)
     */
    public static <T> Stream<T> stream(final File source, final Collection<String> selectColumnNames, final Class<? extends T> targetType)
            throws IllegalArgumentException, UncheckedIOException {
        return stream(source, selectColumnNames, 0, Long.MAX_VALUE, Fn.alwaysTrue(), targetType);
    }

    /**
     * Streams CSV data from a File source with full control over column selection, pagination, and filtering.
     * This is the most comprehensive streaming method providing lazy evaluation with all configuration options.
     *
     * <p>The stream automatically closes the underlying file reader when closed. This method supports:
     * <ul>
     *   <li>Column selection - include only specified columns</li>
     *   <li>Pagination - skip initial rows and limit total rows processed</li>
     *   <li>Row filtering - include only rows matching the predicate</li>
     *   <li>Type conversion - convert to beans, maps, collections, arrays, or single-value types (when one column is selected)</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Stream active employees over 30, skip first 100, limit to 500
     * Predicate<String[]> activeFilter = row -> "ACTIVE".equals(row[3]);
     * try (Stream<Employee> stream = CsvUtil.stream(
     *         new File("employees.csv"),
     *         Arrays.asList("id", "name", "age", "status"),
     *         100, 500,
     *         activeFilter,
     *         Employee.class)) {
     *     stream.filter(e -> e.getAge() > 30)
     *           .forEach(System.out::println);
     * }
     * }</pre>
     *
     * <p> CSV reading and header/selected-column validation occur when the returned stream is consumed. At that time, malformed CSV raises {@link
     *         ParsingException}, missing selected columns raise {@link IllegalArgumentException}, and reader failures raise {@link UncheckedIOException}.
     *         Unsupported target/column combinations, unmatched explicitly selected bean properties, and value-conversion failures are reported during
     *         consumption. Closing an owned reader can also raise {@code UncheckedIOException}.</p>
     * @param <T> the type of the elements in the stream
     * @param source the File source to load CSV data from, must not be {@code null}
     * @param selectColumnNames a Collection of column names to select; {@code null} (unspecified) includes all columns; an empty collection selects no columns (an empty/zero-column result)
     * @param offset the number of data rows to skip from the beginning (after header)
     * @param count the maximum number of matching rows to stream
     * @param rowFilter predicate applied to each data row (as a {@code String[]} of field values); return {@code true} to include the row; must not be {@code null}
     * @param targetType the Class of the target type, must not be {@code null}
     * @return a Stream of the specified target type containing the loaded CSV data
     * @throws IllegalArgumentException if {@code source} is null, or a failed file open identifies it as a directory, or {@code offset} or {@code count}
     *         is negative, or {@code rowFilter} is null, or {@code targetType} is null.
     * @throws UncheckedIOException if the file source cannot be opened for reading.
     * @see #stream(File, Class)
     * @see #stream(File, Collection, Class)
     * @see #stream(Reader, Collection, long, long, Predicate, Class, boolean)
     */
    public static <T> Stream<T> stream(final File source, final Collection<String> selectColumnNames, final long offset, final long count,
            final Predicate<? super String[]> rowFilter, final Class<? extends T> targetType) throws IllegalArgumentException, UncheckedIOException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgument(offset >= 0 && count >= 0, "'offset'=%s and 'count'=%s cannot be negative", offset, count);
        N.checkArgNotNull(rowFilter, cs.rowFilter);
        N.checkArgNotNull(targetType, cs.targetType);

        FileReader reader = null;

        try {
            reader = IOUtil.newFileReader(source);

            return stream(reader, selectColumnNames, offset, count, rowFilter, targetType, true);
        } catch (final Exception e) {
            if (reader != null) {
                IOUtil.closeQuietly(reader);
            }

            throw ExceptionUtil.toRuntimeException(e, true);
        }
    }

    /**
     * Streams CSV data from a Reader source with the specified target type.
     * This method provides lazy evaluation of CSV data from a Reader, with control over
     * whether the reader should be closed when the stream terminates.
     *
     * <p>This method is useful when you have an existing Reader (e.g., from a network stream,
     * compressed file, or other source) and want to stream its CSV content. Set
     * {@code closeReaderWhenStreamIsClosed} to {@code true} if the stream should own the reader
     * lifecycle, or {@code false} if you'll manage the reader externally.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Stream from a StringReader
     * String csvData = "name,age\nJohn,30\nJane,25";
     * Reader reader = new StringReader(csvData);
     * try (Stream<Person> stream = CsvUtil.stream(reader, Person.class, true)) {
     *     stream.forEach(System.out::println);
     * }
     * }</pre>
     *
     * <p> CSV reading and header/selected-column validation occur when the returned stream is consumed. At that time, malformed CSV raises {@link
     *         ParsingException}, missing selected columns raise {@link IllegalArgumentException}, and reader failures raise {@link UncheckedIOException}.
     *         Unsupported target/column combinations, unmatched explicitly selected bean
     *         properties, and value-conversion failures are reported during consumption. Closing an owned reader can also raise {@code
     *         UncheckedIOException}.</p>
     * @param <T> the type of the elements in the stream
     * @param source the Reader source to load CSV data from, must not be {@code null}
     * @param targetType the Class of the target type
     * @param closeReaderWhenStreamIsClosed {@code true} to close the reader when the stream is closed, {@code false} otherwise
     * @return a Stream of the specified target type containing the loaded CSV data
     * @throws IllegalArgumentException if {@code source} or {@code targetType} is null.
     * @see #stream(Reader, Collection, Class, boolean)
     * @see #stream(Reader, Collection, long, long, Predicate, Class, boolean)
     * @see #stream(File, Class)
     */
    public static <T> Stream<T> stream(final Reader source, final Class<? extends T> targetType, final boolean closeReaderWhenStreamIsClosed)
            throws IllegalArgumentException {
        return stream(source, null, targetType, closeReaderWhenStreamIsClosed);
    }

    /**
     * Streams CSV data from a Reader source with specified column names and target type.
     * This method provides lazy evaluation with column selection from a Reader source.
     *
     * <p>Only the specified columns are included in the streamed objects. For bean types,
     * only properties matching the selected column names are populated. The reader lifecycle
     * can be controlled via the {@code closeReaderWhenStreamIsClosed} parameter.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Stream selected columns from a Reader as Map rows.
     * // Clazz.ofMap() supplies the parameterized Class token; the raw Map.class would not
     * // infer T = Map<String, Object>.
     * try (Reader reader = new FileReader("employees.csv");
     *      Stream<Map<String, Object>> stream = CsvUtil.stream(
     *          reader,
     *          Arrays.asList("name", "department"),
     *          Clazz.<String, Object> ofMap(),
     *          true)) {
     *     stream.limit(10).forEach(System.out::println);
     * }
     * }</pre>
     *
     * <p> CSV reading and header/selected-column validation occur when the returned stream is consumed. At that time, malformed CSV raises {@link
     *         ParsingException}, missing selected columns raise {@link IllegalArgumentException}, and reader failures raise {@link UncheckedIOException}.
     *         Unsupported target/column combinations, unmatched explicitly selected bean
     *         properties, and value-conversion failures are reported during consumption. Closing an owned reader can also raise {@code
     *         UncheckedIOException}.</p>
     * @param <T> the type of the elements in the stream
     * @param source the Reader source to load CSV data from, must not be {@code null}
     * @param selectColumnNames a Collection of column names to select; {@code null} (unspecified) includes all columns; an empty collection selects no columns (an empty/zero-column result)
     * @param targetType the Class of the target type
     * @param closeReaderWhenStreamIsClosed {@code true} to close the reader when the stream is closed, {@code false} otherwise
     * @return a Stream of the specified target type containing the loaded CSV data
     * @throws IllegalArgumentException if {@code source} or {@code targetType} is null.
     * @see #stream(Reader, Class, boolean)
     * @see #stream(Reader, Collection, long, long, Predicate, Class, boolean)
     * @see #stream(File, Collection, Class)
     */
    public static <T> Stream<T> stream(final Reader source, final Collection<String> selectColumnNames, final Class<? extends T> targetType,
            final boolean closeReaderWhenStreamIsClosed) throws IllegalArgumentException {
        return stream(source, selectColumnNames, 0, Long.MAX_VALUE, Fn.alwaysTrue(), targetType, closeReaderWhenStreamIsClosed);
    }

    /**
     * Streams CSV data from a Reader source with complete control over all streaming parameters.
     * This is the most comprehensive Reader-based streaming method providing lazy evaluation with
     * full configuration options including pagination, filtering, and column selection.
     *
     * <p>This method supports:
     * <ul>
     *   <li>Column selection - include only specified columns</li>
     *   <li>Pagination - skip initial rows and limit total rows processed</li>
     *   <li>Row filtering - include only rows matching the predicate</li>
     *   <li>Type conversion - convert to beans, maps, collections, arrays, or single-value types (when one column is selected)</li>
     *   <li>Reader lifecycle management - optionally close reader with stream</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Stream with all options
     * try (Reader reader = new FileReader("sales.csv")) {
     *     Predicate<String[]> highValueFilter = row -> Double.parseDouble(row[2]) > 1000;
     *     try (Stream<Sale> stream = CsvUtil.stream(
     *             reader,
     *             Arrays.asList("date", "product", "amount"),
     *             100, 500,
     *             highValueFilter,
     *             Sale.class,
     *             true)) {
     *         stream.forEach(System.out::println);
     *     }
     * }
     * }</pre>
     *
     * <p>The header and line parsers active in the calling thread are captured when this method is
     * invoked. Header parsing and row reading remain lazy.</p>
     *
     * <p> CSV reading and header/selected-column validation occur when the returned stream is consumed. At that time, malformed CSV raises {@link
     *         ParsingException}, missing selected columns raise {@link IllegalArgumentException}, and reader failures raise {@link UncheckedIOException}.
     *         Unsupported target/column combinations, unmatched explicitly selected bean
     *         properties, and value-conversion failures are reported during consumption. Closing an owned reader can also raise {@code
     *         UncheckedIOException}.</p>
     * @param <T> the type of the elements in the stream
     * @param source the Reader source to load CSV data from, must not be {@code null}
     * @param selectColumnNames a Collection of column names to select; {@code null} (unspecified) includes all columns; an empty collection selects no columns (an empty/zero-column result)
     * @param offset the number of data rows to skip from the beginning (after header)
     * @param count the maximum number of matching rows to stream
     * @param rowFilter predicate applied to each data row (as a {@code String[]} of field values); return {@code true} to include the row; must not be {@code null}
     * @param targetType the Class of the target type, must not be {@code null}
     * @param closeReaderWhenStreamIsClosed {@code true} to close the reader when the stream is closed,
     *        {@code false} otherwise
     * @return a Stream of the specified target type containing the loaded CSV data
     * @throws IllegalArgumentException if {@code source} is null, or {@code offset} or {@code count} is negative, or {@code rowFilter} is null, or
     *         {@code targetType} is null.
     * @see #stream(Reader, Class, boolean)
     * @see #stream(Reader, Collection, Class, boolean)
     * @see #stream(File, Collection, long, long, Predicate, Class)
     */
    public static <T> Stream<T> stream(final Reader source, final Collection<String> selectColumnNames, final long offset, final long count,
            final Predicate<? super String[]> rowFilter, final Class<? extends T> targetType, final boolean closeReaderWhenStreamIsClosed)
            throws IllegalArgumentException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgument(offset >= 0 && count >= 0, "'offset'=%s and 'count'=%s cannot be negative", offset, count);
        N.checkArgNotNull(rowFilter, cs.rowFilter);
        N.checkArgNotNull(targetType, cs.targetType);

        // Parser selection is part of this stream's configuration; capture the thread-local parsers active at creation.
        final Function<String, String[]> headerParser = getCurrentHeaderParser();
        final BiConsumer<String, String[]> lineParser = getCurrentLineParser();

        // ObjIteratorEx.defer (unlike Stream.defer) leaves the supplier uninvoked when the returned stream is closed
        // before traversal, so closing an unconsumed CSV stream never reads or validates the source.
        final Stream<T> stream = Stream.of(ObjIteratorEx.defer(() -> {
            final CsvRecordReader records = new CsvRecordReader(source);

            try {
                final String[] titles = records.readHeader(headerParser);

                if (titles == null) {
                    return ObjIterator.empty();
                }

                // Decided by the same Type that selects the row mapper below: Beans.isBeanClass is also true for
                // classes the type system handles as single values (GregorianCalendar, a class with a registered
                // Type), which then failed the bean-property check instead of being converted as one value.
                final Type<T> type = Type.of(targetType);
                final boolean isBean = type.isBean();
                final BeanInfo beanInfo = isBean ? ParserUtil.getBeanInfo(targetType) : null;

                final int columnCount = titles.length;
                final boolean noSelectColumnNamesSpecified = selectsWholeHeader(selectColumnNames, titles);
                final Set<String> selectPropNameSet = noSelectColumnNamesSpecified ? null : N.newHashSet(selectColumnNames);
                final int selectColumnCount = noSelectColumnNamesSpecified ? columnCount : selectPropNameSet.size();
                final boolean[] isColumnSelected = new boolean[columnCount];
                final int[] selectedColumnIndexes;
                final PropInfo[] selectedPropInfos;

                if (isBean) {
                    final int[] tempIndexes = new int[selectColumnCount];
                    final PropInfo[] tempPropInfos = new PropInfo[selectColumnCount];
                    int matchedCount = 0;

                    if (noSelectColumnNamesSpecified) {
                        for (int i = 0; i < columnCount; i++) {
                            final PropInfo propInfo = titles[i] == null ? null : beanInfo.getPropInfo(titles[i]);

                            // An explicit selection that happens to name every header column still names each
                            // column explicitly, so it gets the same property check as a partial selection;
                            // only a null (unspecified) selection skips columns the bean has no property for.
                            if (propInfo == null && selectColumnNames != null) {
                                throw new IllegalArgumentException("Property '" + titles[i] + "' is not found in " + targetType);
                            }

                            if (propInfo != null) {
                                isColumnSelected[i] = true;
                                tempIndexes[matchedCount] = i;
                                tempPropInfos[matchedCount] = propInfo;
                                matchedCount++;
                            }
                        }
                    } else {
                        for (int i = 0; i < columnCount; i++) {
                            if (selectPropNameSet.remove(titles[i])) {
                                final PropInfo propInfo = titles[i] == null ? null : beanInfo.getPropInfo(titles[i]);

                                if (propInfo == null) {
                                    throw new IllegalArgumentException("Property '" + titles[i] + "' is not found in " + targetType);
                                }

                                isColumnSelected[i] = true;
                                tempIndexes[matchedCount] = i;
                                tempPropInfos[matchedCount] = propInfo;
                                matchedCount++;
                            }
                        }

                        if (N.notEmpty(selectPropNameSet)) {
                            throw columnsNotFoundInHeader(selectPropNameSet, titles);
                        }
                    }

                    selectedColumnIndexes = matchedCount == tempIndexes.length ? tempIndexes : Arrays.copyOf(tempIndexes, matchedCount);
                    selectedPropInfos = matchedCount == tempPropInfos.length ? tempPropInfos : Arrays.copyOf(tempPropInfos, matchedCount);
                } else {
                    selectedPropInfos = null;
                    selectedColumnIndexes = new int[selectColumnCount];

                    if (noSelectColumnNamesSpecified) {
                        for (int i = 0; i < columnCount; i++) {
                            isColumnSelected[i] = true;
                            selectedColumnIndexes[i] = i;
                        }
                    } else {
                        for (int i = 0, idx = 0; i < columnCount; i++) {
                            if (selectPropNameSet.remove(titles[i])) {
                                isColumnSelected[i] = true;
                                selectedColumnIndexes[idx++] = i;
                            }
                        }

                        if (N.notEmpty(selectPropNameSet)) {
                            throw columnsNotFoundInHeader(selectPropNameSet, titles);
                        }
                    }
                }

                final Function<String[], T> mapper;

                if (type.isObjectArray()) {
                    final Class<?> componentClass = targetType.getComponentType();
                    final Type<?> componentType = Type.of(componentClass);

                    mapper = values -> {
                        final Object[] result = N.newArray(componentClass, selectColumnCount);

                        for (int i = 0; i < selectColumnCount; i++) {
                            result[i] = componentType.valueOf(values[selectedColumnIndexes[i]]);
                        }

                        return (T) result;
                    };

                } else if (type.isCollection()) {
                    @SuppressWarnings("rawtypes")
                    // IntFunctions.ofCollection has no creator for ImmutableCollection itself (it rejects it), so build its
                    // rows in an ArrayList, which resolveCollectionWrapper wraps as an ImmutableList, as for ImmutableList.
                    final IntFunction<? extends Collection> collectionCreator = targetType == ImmutableCollection.class ? IntFunctions.ofList()
                            : IntFunctions.ofCollection((Class<Collection>) targetType);
                    final Function<Collection<Object>, T> collectionWrapper = resolveCollectionWrapper(targetType, collectionCreator, selectColumnCount);
                    // review 2026-11-26: same capacity as the probe in resolveCollectionWrapper. An empty selection asked
                    // for capacity 0, which PriorityQueue and LinkedBlockingQueue reject with IllegalArgumentException.
                    final int collectionCapacity = Math.max(1, selectColumnCount);

                    mapper = values -> {
                        final Collection<Object> result = collectionCreator.apply(collectionCapacity);

                        for (int i = 0; i < selectColumnCount; i++) {
                            result.add(values[selectedColumnIndexes[i]]);
                        }

                        return collectionWrapper.apply(result);
                    };

                } else if (type.isMap()) {
                    @SuppressWarnings("rawtypes")
                    final IntFunction<? extends Map> mapCreator = targetType == ImmutableBiMap.class ? IntFunctions.ofBiMap()
                            : IntFunctions.ofMap((Class<Map>) targetType);
                    final Function<Map<String, Object>, T> mapWrapper = resolveMapWrapper(targetType, mapCreator, selectColumnCount);

                    mapper = values -> {
                        final Map<String, Object> result = mapCreator.apply(selectColumnCount);

                        for (int i = 0; i < selectColumnCount; i++) {
                            final int colIdx = selectedColumnIndexes[i];
                            result.put(titles[colIdx], values[colIdx]);
                        }

                        return mapWrapper.apply(result);
                    };

                } else if (type.isBean()) {
                    final int matchedPropCount = selectedPropInfos.length;

                    mapper = values -> {
                        @SuppressWarnings("DataFlowIssue")
                        final Object result = beanInfo.createBeanResult();

                        for (int i = 0; i < matchedPropCount; i++) {
                            final PropInfo propInfo = selectedPropInfos[i];
                            propInfo.setPropValue(result, propInfo.readPropValue(values[selectedColumnIndexes[i]]));
                        }

                        return beanInfo.finishBeanResult(result);
                    };

                } else if (selectColumnCount == 1) {
                    final int finalTargetColumnIndex = selectedColumnIndexes[0];

                    mapper = values -> type.valueOf(values[finalTargetColumnIndex]);
                } else {
                    throw new IllegalArgumentException("Target type " + targetType + " is only supported when exactly one column is selected, but "
                            + selectColumnCount + " column(s) are selected");
                }

                if (count == 0) {
                    return ObjIterator.empty();
                }

                final String[] rowData = new String[columnCount];
                final boolean acceptsEveryRow = rowFilter == null || N.equals(rowFilter, Fn.alwaysTrue()) || N.equals(rowFilter, Fnn.alwaysTrue());
                // Without a row filter the mapper reads only the selected columns, so the other fields are not built.
                final boolean[] neededColumns = acceptsEveryRow ? (!isBean && noSelectColumnNamesSpecified ? null : isColumnSelected) : null;

                return createParsedRowIterator(records, lineParser, offset, count, rowData, neededColumns, acceptsEveryRow, rowFilter, mapper);
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            }
        }));

        return closeReaderWhenStreamIsClosed ? stream.onClose(() -> IOUtil.close(source)) : stream;
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static <T> Function<Collection<Object>, T> resolveCollectionWrapper(final Class<? extends T> targetType,
            final IntFunction<? extends Collection> creator, final int selectColumnCount) {
        if (targetType == ImmutableCollection.class || targetType == ImmutableList.class) {
            return c -> (T) ImmutableList.wrap((List<?>) c);
        } else if (targetType == ImmutableSet.class) {
            return c -> (T) ImmutableSet.wrap((Set<?>) c);
        } else if (targetType == ImmutableSortedSet.class) {
            return c -> (T) ImmutableSortedSet.wrap((SortedSet<?>) c);
        } else if (targetType == ImmutableNavigableSet.class) {
            return c -> (T) ImmutableNavigableSet.wrap((NavigableSet<?>) c);
        }

        // Eagerly probe assignability so unsupported Collection targets (e.g. AbstractQueue) fail
        // with IllegalArgumentException even when count == 0 or the CSV has no data rows.
        final Collection<?> probe = creator.apply(Math.max(1, selectColumnCount));

        if (!targetType.isInstance(probe)) {
            throw new IllegalArgumentException("Target type " + targetType + " is not supported");
        }

        return c -> (T) c;
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static <T> Function<Map<String, Object>, T> resolveMapWrapper(final Class<? extends T> targetType, final IntFunction<? extends Map> creator,
            final int selectColumnCount) {
        if (targetType == ImmutableMap.class) {
            return m -> (T) ImmutableMap.wrap(m);
        } else if (targetType == ImmutableBiMap.class) {
            return m -> (T) ImmutableBiMap.wrap((BiMap<?, ?>) m);
        } else if (targetType == ImmutableSortedMap.class) {
            return m -> (T) ImmutableSortedMap.wrap((SortedMap<?, ?>) m);
        } else if (targetType == ImmutableNavigableMap.class) {
            return m -> (T) ImmutableNavigableMap.wrap((NavigableMap<?, ?>) m);
        }

        final Map<?, ?> probe = creator.apply(Math.max(1, selectColumnCount));

        if (!targetType.isInstance(probe)) {
            throw new IllegalArgumentException("Target type " + targetType + " is not supported");
        }

        return m -> (T) m;
    }

    private static <T> ObjIterator<T> createParsedRowIterator(final CsvRecordReader records, final BiConsumer<String, String[]> lineParser, final long offset,
            final long count, final String[] rowData, final boolean[] neededColumns, final boolean acceptsEveryRow, final Predicate<? super String[]> rowFilter,
            final Function<String[], T> mapper) {
        if (count <= 0) {
            return ObjIterator.empty();
        }

        return new ObjIterator<>() {
            private long remainingToSkip = offset;
            private long remainingCount = count;
            private boolean hasNext;

            @Override
            public boolean hasNext() {
                if (hasNext) {
                    return true;
                }

                if (remainingCount <= 0) {
                    return false;
                }

                try {
                    while (remainingToSkip > 0) {
                        remainingToSkip--;

                        if (!records.nextRecord(lineParser)) {
                            remainingCount = 0;
                            return false;
                        }
                    }

                    while (records.nextRecord(lineParser)) {
                        records.parseRecordInto(lineParser, rowData, neededColumns);

                        if (acceptsEveryRow || rowFilter.test(rowData)) {
                            hasNext = true;
                            return true;
                        }
                    }

                    remainingCount = 0;
                    return false;
                } catch (final IOException e) {
                    throw new UncheckedIOException(e);
                }
            }

            @Override
            public T next() {
                if (!hasNext && !hasNext()) {
                    throw new NoSuchElementException(InternalUtil.ERROR_MSG_FOR_NO_SUCH_EX);
                }

                hasNext = false;
                remainingCount--;
                return mapper.apply(rowData);
            }
        };
    }

    /**
     * Streams CSV data from a File source with custom row mapping logic.
     * This method provides lazy evaluation with a custom row mapper function that receives
     * column names and row data, allowing complete control over how rows are converted.
     *
     * <p>The row mapper receives:
     * <ul>
     *   <li>Column names as an immutable List&lt;String&gt;</li>
     *   <li>Row data as a DisposableArray&lt;String&gt; (reused for efficiency)</li>
     * </ul>
     *
     * <p>The stream automatically closes the underlying file reader when closed.
     * The DisposableArray is reused across rows for performance, so extract all needed
     * data within the mapper function.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Custom row mapping to create DTOs
     * try (Stream<PersonDTO> stream = CsvUtil.stream(
     *         new File("people.csv"),
     *         (columns, row) -> {
     *             PersonDTO dto = new PersonDTO();
     *             dto.setFullName(row.get(0) + " " + row.get(1));   // Combine first and last
     *             dto.setAge(Integer.parseInt(row.get(2)));
     *             return dto;
     *         })) {
     *     stream.forEach(System.out::println);
     * }
     * }</pre>
     *
     * <p> CSV reading and header/selected-column validation occur when the returned stream is consumed. At that time, malformed CSV raises {@link
     *         ParsingException}, missing selected columns raise {@link IllegalArgumentException}, and reader failures raise {@link UncheckedIOException}.
     *         Row-mapper exceptions propagate during consumption. Closing an owned reader can also raise {@code UncheckedIOException}.</p>
     * @param <T> the type of the elements in the stream
     * @param source the File source to load CSV data from
     * @param rowMapper converts the row data to the target type;
     *                  first parameter is the column names, second parameter is the row data
     * @return a Stream of the specified target type containing the loaded CSV data
     * @throws IllegalArgumentException if {@code source} is null, or a failed file open identifies it as a directory, or {@code rowMapper} is null.
     * @throws UncheckedIOException if the file source cannot be opened for reading.
     * @see #stream(File, Collection, BiFunction)
     * @see #stream(File, Collection, long, long, Predicate, BiFunction)
     * @see #stream(Reader, BiFunction, boolean)
     */
    public static <T> Stream<T> stream(final File source,
            final BiFunction<? super List<String>, ? super NoCachingNoUpdating.DisposableArray<String>, ? extends T> rowMapper)
            throws IllegalArgumentException, UncheckedIOException {
        return stream(source, null, rowMapper);
    }

    /**
     * Streams CSV data from a File source with column selection and custom row mapping.
     * This method provides lazy evaluation with both column filtering and custom conversion logic.
     *
     * <p>Only the specified columns are passed to the row mapper. The mapper receives:
     * <ul>
     *   <li>Selected column names as an immutable List&lt;String&gt;</li>
     *   <li>Selected column values as a DisposableArray&lt;String&gt; (reused for efficiency)</li>
     * </ul>
     *
     * <p>The stream automatically closes the underlying file reader when closed.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Map selected columns with custom logic
     * try (Stream<Summary> stream = CsvUtil.stream(
     *         new File("sales.csv"),
     *         Arrays.asList("product", "revenue", "quantity"),
     *         (columns, row) -> {
     *             Summary s = new Summary();
     *             s.setProduct(row.get(0));
     *             s.setRevenue(Double.parseDouble(row.get(1)));
     *             s.setQuantity(Integer.parseInt(row.get(2)));
     *             return s;
     *         })) {
     *     stream.forEach(System.out::println);
     * }
     * }</pre>
     *
     * <p> CSV reading and header/selected-column validation occur when the returned stream is consumed. At that time, malformed CSV raises {@link
     *         ParsingException}, missing selected columns raise {@link IllegalArgumentException}, and reader failures raise {@link UncheckedIOException}.
     *         Row-mapper exceptions propagate during consumption. Closing an owned reader can also raise {@code UncheckedIOException}.</p>
     * @param <T> the type of the elements in the stream
     * @param source the File source to load CSV data from
     * @param selectColumnNames a Collection of column names to select; {@code null} (unspecified) includes all columns; an empty collection selects no columns (an empty/zero-column result)
     * @param rowMapper converts the row data to the target type;
     *                  first parameter is the column names, second parameter is the row data
     * @return a Stream of the specified target type containing the loaded CSV data
     * @throws IllegalArgumentException if {@code source} is null, or a failed file open identifies it as a directory, or {@code rowMapper} is null.
     * @throws UncheckedIOException if the file source cannot be opened for reading.
     * @see #stream(File, BiFunction)
     * @see #stream(File, Collection, long, long, Predicate, BiFunction)
     * @see #stream(Reader, Collection, BiFunction, boolean)
     */
    public static <T> Stream<T> stream(final File source, final Collection<String> selectColumnNames,
            final BiFunction<? super List<String>, ? super NoCachingNoUpdating.DisposableArray<String>, ? extends T> rowMapper)
            throws IllegalArgumentException, UncheckedIOException {
        return stream(source, selectColumnNames, 0, Long.MAX_VALUE, Fn.alwaysTrue(), rowMapper);
    }

    /**
     * Streams CSV data from a File source with full control including custom row mapping.
     * This is the most comprehensive File-based streaming method with custom mapping, providing
     * lazy evaluation with pagination, filtering, column selection, and custom conversion logic.
     *
     * <p>This method supports:
     * <ul>
     *   <li>Column selection - include only specified columns</li>
     *   <li>Pagination - skip initial rows and limit total rows processed</li>
     *   <li>Row filtering - include only rows matching the predicate</li>
     *   <li>Custom mapping - complete control over row-to-object conversion</li>
     * </ul>
     *
     * <p>The stream automatically closes the underlying file reader when closed.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Stream with custom mapper, filtering, and pagination
     * Predicate<String[]> validFilter = row -> !row[0].isEmpty();
     * try (Stream<CustomDTO> stream = CsvUtil.stream(
     *         new File("data.csv"),
     *         Arrays.asList("id", "name", "value"),
     *         100, 500,
     *         validFilter,
     *         (columns, row) -> new CustomDTO(row.get(0), row.get(1), row.get(2)))) {
     *     stream.forEach(System.out::println);
     * }
     * }</pre>
     *
     * <p> CSV reading and header/selected-column validation occur when the returned stream is consumed. At that time, malformed CSV raises {@link
     *         ParsingException}, missing selected columns raise {@link IllegalArgumentException}, and reader failures raise {@link UncheckedIOException}.
     *         Row-filter and row-mapper exceptions propagate during consumption. Closing an owned reader can also raise {@code UncheckedIOException}.</p>
     * @param <T> the type of the elements in the stream
     * @param source the File source to load CSV data from, must not be {@code null}
     * @param selectColumnNames a Collection of column names to select; {@code null} (unspecified) includes all columns; an empty collection selects no columns (an empty/zero-column result)
     * @param offset the number of data rows to skip from the beginning (after header)
     * @param count the maximum number of matching rows to stream
     * @param rowFilter predicate applied to each data row (as a {@code String[]} of field values); return {@code true} to include the row; must not be {@code null}
     * @param rowMapper converts each row to the target type;
     *        the first argument is the selected column names, the second is the disposable row data array
     * @return a Stream of the specified target type containing the loaded CSV data
     * @throws IllegalArgumentException if {@code source} is null, or a failed file open identifies it as a directory, or {@code offset} or {@code count}
     *         is negative, or {@code rowFilter} is null, or {@code rowMapper} is null.
     * @throws UncheckedIOException if the file source cannot be opened for reading.
     * @see #stream(File, BiFunction)
     * @see #stream(File, Collection, BiFunction)
     * @see #stream(Reader, Collection, long, long, Predicate, BiFunction, boolean)
     */
    public static <T> Stream<T> stream(final File source, final Collection<String> selectColumnNames, final long offset, final long count,
            final Predicate<? super String[]> rowFilter,
            final BiFunction<? super List<String>, ? super NoCachingNoUpdating.DisposableArray<String>, ? extends T> rowMapper)
            throws IllegalArgumentException, UncheckedIOException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgument(offset >= 0 && count >= 0, "'offset'=%s and 'count'=%s cannot be negative", offset, count);
        N.checkArgNotNull(rowFilter, cs.rowFilter);
        N.checkArgNotNull(rowMapper, cs.rowMapper);

        FileReader reader = null;

        try {
            reader = IOUtil.newFileReader(source);

            return stream(reader, selectColumnNames, offset, count, rowFilter, rowMapper, true);
        } catch (final Exception e) {
            if (reader != null) {
                IOUtil.closeQuietly(reader);
            }

            throw ExceptionUtil.toRuntimeException(e, true);
        }
    }

    /**
     * Streams CSV data from a Reader source with custom row mapping logic.
     * This method provides lazy evaluation with a custom row mapper and control over
     * the reader lifecycle.
     *
     * <p>The row mapper receives:
     * <ul>
     *   <li>Column names as an immutable List&lt;String&gt;</li>
     *   <li>Row data as a DisposableArray&lt;String&gt; (reused for efficiency)</li>
     * </ul>
     *
     * <p>The DisposableArray is reused across rows for performance, so extract all needed
     * data within the mapper function.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * String csvData = "name,age,city\nJohn,30,NYC\nJane,25,LA";
     * try (Reader reader = new StringReader(csvData);
     *      Stream<Person> stream = CsvUtil.stream(
     *          reader,
     *          (columns, row) -> new Person(row.get(0), Integer.parseInt(row.get(1)), row.get(2)),
     *          true)) {
     *     stream.forEach(System.out::println);
     * }
     * }</pre>
     *
     * <p> CSV reading and header/selected-column validation occur when the returned stream is consumed. At that time, malformed CSV raises {@link
     *         ParsingException}, missing selected columns raise {@link IllegalArgumentException}, and reader failures raise {@link UncheckedIOException}.
     *         Row-mapper exceptions propagate during consumption. Closing an
     *         owned reader can also raise {@code UncheckedIOException}.</p>
     * @param <T> the type of the elements in the stream
     * @param source the Reader source to load CSV data from, must not be {@code null}
     * @param rowMapper converts the row data to the target type;
     *                  first parameter is the column names, second parameter is the row data
     * @param closeReaderWhenStreamIsClosed {@code true} to close the reader when the stream is closed, {@code false} otherwise
     * @return a Stream of the specified target type containing the loaded CSV data
     * @throws IllegalArgumentException if {@code source} or {@code rowMapper} is null.
     * @see #stream(Reader, Collection, BiFunction, boolean)
     * @see #stream(Reader, Collection, long, long, Predicate, BiFunction, boolean)
     * @see #stream(File, BiFunction)
     */
    public static <T> Stream<T> stream(final Reader source,
            final BiFunction<? super List<String>, ? super NoCachingNoUpdating.DisposableArray<String>, ? extends T> rowMapper,
            final boolean closeReaderWhenStreamIsClosed) throws IllegalArgumentException {
        return stream(source, null, rowMapper, closeReaderWhenStreamIsClosed);
    }

    /**
     * Streams CSV data from a Reader source with column selection and custom row mapping.
     * This method provides lazy evaluation with both column filtering and custom conversion logic
     * from a Reader source.
     *
     * <p>Only the specified columns are passed to the row mapper. The mapper receives:
     * <ul>
     *   <li>Selected column names as an immutable List&lt;String&gt;</li>
     *   <li>Selected column values as a DisposableArray&lt;String&gt; (reused for efficiency)</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Reader reader = new FileReader("products.csv");
     *      Stream<Product> stream = CsvUtil.stream(
     *          reader,
     *          Arrays.asList("id", "name", "price"),
     *          (columns, row) -> new Product(
     *              Long.parseLong(row.get(0)),
     *              row.get(1),
     *              new BigDecimal(row.get(2))),
     *          true)) {
     *     stream.forEach(System.out::println);
     * }
     * }</pre>
     *
     * <p> CSV reading and header/selected-column validation occur when the returned stream is consumed. At that time, malformed CSV raises {@link
     *         ParsingException}, missing selected columns raise {@link IllegalArgumentException}, and reader failures raise {@link UncheckedIOException}.
     *         Row-mapper exceptions propagate during consumption. Closing an
     *         owned reader can also raise {@code UncheckedIOException}.</p>
     * @param <T> the type of the elements in the stream
     * @param source the Reader source to load CSV data from, must not be {@code null}
     * @param selectColumnNames a Collection of column names to select; {@code null} (unspecified) includes all columns; an empty collection selects no columns (an empty/zero-column result)
     * @param rowMapper converts the row data to the target type;
     *                  first parameter is the column names, second parameter is the row data
     * @param closeReaderWhenStreamIsClosed {@code true} to close the reader when the stream is closed, {@code false} otherwise
     * @return a Stream of the specified target type containing the loaded CSV data
     * @throws IllegalArgumentException if {@code source} or {@code rowMapper} is null.
     * @see #stream(Reader, BiFunction, boolean)
     * @see #stream(Reader, Collection, long, long, Predicate, BiFunction, boolean)
     * @see #stream(File, Collection, BiFunction)
     */
    public static <T> Stream<T> stream(final Reader source, final Collection<String> selectColumnNames,
            final BiFunction<? super List<String>, ? super NoCachingNoUpdating.DisposableArray<String>, ? extends T> rowMapper,
            final boolean closeReaderWhenStreamIsClosed) throws IllegalArgumentException {
        return stream(source, selectColumnNames, 0, Long.MAX_VALUE, Fn.alwaysTrue(), rowMapper, closeReaderWhenStreamIsClosed);
    }

    /**
     * Streams CSV data from a Reader source with complete control including custom row mapping.
     * This is the most comprehensive Reader-based streaming method with custom mapping, providing
     * lazy evaluation with all configuration options: pagination, filtering, column selection,
     * custom conversion, and reader lifecycle management.
     *
     * <p>This method supports:
     * <ul>
     *   <li>Column selection - include only specified columns</li>
     *   <li>Pagination - skip initial rows and limit total rows processed</li>
     *   <li>Row filtering - include only rows matching the predicate</li>
     *   <li>Custom mapping - complete control over row-to-object conversion</li>
     *   <li>Reader lifecycle management - optionally close reader with stream</li>
     * </ul>
     *
     * <p>The DisposableArray is reused across rows for performance, so extract all needed
     * data within the mapper function.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Reader reader = new FileReader("transactions.csv")) {
     *     Predicate<String[]> validFilter = row -> row[0] != null && !row[0].isEmpty();
     *     try (Stream<Transaction> stream = CsvUtil.stream(
     *             reader,
     *             Arrays.asList("id", "amount", "date"),
     *             100, 1000,
     *             validFilter,
     *             (columns, row) -> new Transaction(
     *                 UUID.fromString(row.get(0)),
     *                 new BigDecimal(row.get(1)),
     *                 LocalDate.parse(row.get(2))),
     *             true)) {
     *         stream.forEach(System.out::println);
     *     }
     * }
     * }</pre>
     *
     * <p>The header and line parsers active in the calling thread are captured when this method is
     * invoked. Header parsing and row reading remain lazy.</p>
     *
     * <p> CSV reading and header/selected-column validation occur when the returned stream is consumed. At that time, malformed CSV raises {@link
     *         ParsingException}, missing selected columns raise {@link IllegalArgumentException}, and reader failures raise {@link UncheckedIOException}.
     *         Row-filter and row-mapper exceptions propagate during consumption. Closing an
     *         owned reader can also raise {@code UncheckedIOException}.</p>
     * @param <T> the type of the elements in the stream
     * @param source the Reader source to load CSV data from, must not be {@code null}
     * @param selectColumnNames a Collection of column names to select; {@code null} (unspecified) includes all columns; an empty collection selects no columns (an empty/zero-column result)
     * @param offset the number of data rows to skip from the beginning (after header)
     * @param count the maximum number of matching rows to stream
     * @param rowFilter predicate applied to each data row (as a {@code String[]} of field values); return {@code true} to include the row; must not be {@code null}
     * @param rowMapper converts each row to the target type;
     *        the first argument is the selected column names, the second is the disposable row data array
     * @param closeReaderWhenStreamIsClosed {@code true} to close the reader when the stream is closed,
     *        {@code false} otherwise
     * @return a Stream of the specified target type containing the loaded CSV data
     * @throws IllegalArgumentException if {@code source} is null, or {@code offset} or {@code count} is negative, or {@code rowFilter} is null, or
     *         {@code rowMapper} is null.
     * @see #stream(Reader, BiFunction, boolean)
     * @see #stream(Reader, Collection, BiFunction, boolean)
     * @see #stream(File, Collection, long, long, Predicate, BiFunction)
     */
    public static <T> Stream<T> stream(final Reader source, final Collection<String> selectColumnNames, final long offset, final long count,
            final Predicate<? super String[]> rowFilter,
            final BiFunction<? super List<String>, ? super NoCachingNoUpdating.DisposableArray<String>, ? extends T> rowMapper,
            final boolean closeReaderWhenStreamIsClosed) throws IllegalArgumentException {
        N.checkArgNotNull(source, cs.source);
        N.checkArgument(offset >= 0 && count >= 0, "'offset'=%s and 'count'=%s cannot be negative", offset, count);
        N.checkArgNotNull(rowFilter, cs.rowFilter);
        N.checkArgNotNull(rowMapper, cs.rowMapper);

        final Function<String, String[]> headerParser = getCurrentHeaderParser();
        final BiConsumer<String, String[]> lineParser = getCurrentLineParser();

        final Stream<T> stream = Stream.of(ObjIteratorEx.defer(() -> {
            final CsvRecordReader records = new CsvRecordReader(source);

            try {
                final String[] titles = records.readHeader(headerParser);

                if (titles == null) {
                    return ObjIterator.empty();
                }

                final int columnCount = titles.length;
                final boolean noSelectColumnNamesSpecified = selectsWholeHeader(selectColumnNames, titles);
                final Set<String> selectPropNameSet = noSelectColumnNamesSpecified ? null : N.newHashSet(selectColumnNames);
                final int selectColumnCount = noSelectColumnNamesSpecified ? columnCount : selectPropNameSet.size();
                final String[] selectColumnNameArray = noSelectColumnNamesSpecified ? titles : new String[selectColumnCount];
                final boolean[] isColumnSelected = noSelectColumnNamesSpecified ? null : new boolean[columnCount];
                final int[] selectedColumnIndexes = noSelectColumnNamesSpecified ? null : new int[selectColumnCount];

                if (!noSelectColumnNamesSpecified) {
                    for (int i = 0, j = 0; i < columnCount; i++) {
                        if (selectPropNameSet.remove(titles[i])) {
                            isColumnSelected[i] = true;
                            selectedColumnIndexes[j] = i;
                            selectColumnNameArray[j++] = titles[i];
                        }
                    }

                    if (N.notEmpty(selectPropNameSet)) {
                        throw columnsNotFoundInHeader(selectPropNameSet, titles);
                    }
                }

                final List<String> selectColumnNameList = ImmutableList.copyOf(selectColumnNameArray);

                if (count == 0) {
                    return ObjIterator.empty();
                }

                final String[] rowData = new String[columnCount];
                final String[] selectRowData = noSelectColumnNamesSpecified ? rowData : new String[selectColumnCount];
                final NoCachingNoUpdating.DisposableArray<String> disposableRowData = NoCachingNoUpdating.DisposableArray.wrap(selectRowData);

                final Function<String[], T> mapper = row -> {
                    if (!noSelectColumnNamesSpecified) {
                        for (int i = 0; i < selectColumnCount; i++) {
                            selectRowData[i] = row[selectedColumnIndexes[i]];
                        }
                    }

                    return rowMapper.apply(selectColumnNameList, disposableRowData);
                };

                final boolean acceptsEveryRow = rowFilter == null || N.equals(rowFilter, Fn.alwaysTrue()) || N.equals(rowFilter, Fnn.alwaysTrue());
                // Without a row filter the mapper copies only the selected columns, so the other fields are not built.
                final boolean[] neededColumns = acceptsEveryRow ? isColumnSelected : null;

                return createParsedRowIterator(records, lineParser, offset, count, rowData, neededColumns, acceptsEveryRow, rowFilter, mapper);
            } catch (final IOException e) {
                throw new UncheckedIOException(e);
            }
        }));

        return closeReaderWhenStreamIsClosed ? stream.onClose(() -> IOUtil.close(source)) : stream;
    }

    /**
     * Converts a CSV file to JSON format with all columns included.
     * This is a convenience method that converts the entire CSV file to JSON format
     * without column selection or type specification.
     *
     * <p>The CSV file's first line is treated as column headers, and all subsequent
     * lines are converted to JSON objects with string values. The output JSON will
     * be an array of objects where each object represents a CSV row.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert employees.csv to employees.json
     * CsvUtil.csvToJson(
     *     new File("data/employees.csv"),
     *     new File("output/employees.json")
     * );
     * }</pre>
     *
     * <p>Example CSV input:</p>
     * <pre>{@code
     * Name,Age,Department
     * John,30,Engineering
     * Jane,25,Marketing
     * }</pre>
     *
     * <p>Example JSON output (the writer emits a compact array with one object per line
     * and no indentation):</p>
     * <pre>{@code
     * [
     * {"Name":"John","Age":"30","Department":"Engineering"},
     * {"Name":"Jane","Age":"25","Department":"Marketing"}
     * ]
     * }</pre>
     *
     * @param csvFile the source CSV file to convert
     * @param jsonFile the destination JSON file; an existing file is replaced only after the conversion
     *        succeeds (see the class-level note on file destinations), never truncated up front
     * @return the number of rows written to the JSON file
     * @throws IllegalArgumentException if {@code csvFile} or {@code jsonFile} is null, or a failed source open identifies a directory.
     * @throws UncheckedIOException if reading the input or writing, flushing, opening, closing, or replacing a file used by the conversion throws an
     *         {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than the
     *         header.
     * @throws RuntimeException if a configured CSV parser throws another unchecked exception, or a selected value cannot be serialized.
     * @see #csvToJson(File, Collection, File)
     * @see #csvToJson(File, Collection, File, Class)
     */
    public static long csvToJson(final File csvFile, final File jsonFile)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        return csvToJson(csvFile, null, jsonFile);
    }

    /**
     * Converts a CSV file to JSON format with selected columns.
     * This method allows you to specify which columns from the CSV file should be
     * included in the JSON output. All values are treated as strings in the output.
     *
     * <p>The CSV file's first line is treated as column headers. Only the columns
     * specified in {@code selectColumnNames} will be included in the JSON output.
     * If {@code selectColumnNames} is {@code null}, all columns will be included.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert only specific columns from employees.csv to JSON
     * CsvUtil.csvToJson(
     *     new File("data/employees.csv"),
     *     Arrays.asList("Name", "Department"),
     *     new File("output/employees_filtered.json")
     * );
     * }</pre>
     *
     * <p>Example CSV input:</p>
     * <pre>{@code
     * Name,Age,Department,Salary
     * John,30,Engineering,75000
     * Jane,25,Marketing,65000
     * }</pre>
     *
     * <p>Example JSON output (with selected columns "Name", "Department"); the writer
     * emits a compact array with one object per line and no indentation:</p>
     * <pre>{@code
     * [
     * {"Name":"John","Department":"Engineering"},
     * {"Name":"Jane","Department":"Marketing"}
     * ]
     * }</pre>
     *
     * @param csvFile the source CSV file to convert
     * @param selectColumnNames the collection of column names to include in JSON output;
     *                         {@code null} to include all columns; an empty collection selects no columns
     * @param jsonFile the destination JSON file; an existing file is replaced only after the conversion
     *        succeeds (see the class-level note on file destinations), never truncated up front
     * @return the number of rows written to the JSON file
     * @throws IllegalArgumentException if {@code csvFile} or {@code jsonFile} is null, or a failed source open identifies a directory, or a selected
     *         column is missing from the CSV header.
     * @throws UncheckedIOException if reading the input or writing, flushing, opening, closing, or replacing a file used by the conversion throws an
     *         {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than the
     *         header.
     * @throws RuntimeException if a configured CSV parser throws another unchecked exception, or a selected value cannot be serialized.
     * @see #csvToJson(File, File)
     * @see #csvToJson(File, Collection, File, Class)
     */
    public static long csvToJson(final File csvFile, final Collection<String> selectColumnNames, final File jsonFile)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        return csvToJson(csvFile, selectColumnNames, jsonFile, null);
    }

    /**
     * Converts a CSV file to JSON format with selected columns and type conversion.
     * This method allows you to specify which columns to include and provides type conversion
     * based on a bean class definition. Values are converted from strings to their appropriate
     * types as defined by the bean class properties.
     *
     * <p>The CSV file's first line is treated as column headers. Only the columns
     * specified in {@code selectColumnNames} will be included in the JSON output.
     * The {@code beanClassForColumnTypeInference} parameter defines how each column should be
     * typed in the JSON output - properties of the bean class determine the target types.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * class Employee {
     *     private String name;
     *     private Integer age;
     *     private String department;
     *     public String getName() { return name; }
     *     public void setName(String name) { this.name = name; }
     *     public Integer getAge() { return age; }
     *     public void setAge(Integer age) { this.age = age; }
     *     public String getDepartment() { return department; }
     *     public void setDepartment(String department) { this.department = department; }
     * }
     *
     * // Convert with type conversion - age will be numeric in JSON
     * CsvUtil.csvToJson(
     *     new File("data/employees.csv"),
     *     Arrays.asList("name", "age", "department"),
     *     new File("output/employees_typed.json"),
     *     Employee.class
     * );
     * }</pre>
     *
     * <p>Example CSV input:</p>
     * <pre>{@code
     * name,age,department,salary
     * John,30,Engineering,75000
     * Jane,25,Marketing,65000
     * }</pre>
     *
     * <p>Example JSON output (with selected columns and type conversion); the writer
     * emits a compact array with one object per line and no indentation:</p>
     * <pre>{@code
     * [
     * {"name":"John","age":30,"department":"Engineering"},
     * {"name":"Jane","age":25,"department":"Marketing"}
     * ]
     * }</pre>
     *
     * @param csvFile the source CSV file to convert
     * @param selectColumnNames the collection of column names to include in JSON output;
     *                         {@code null} to include all columns; an empty collection selects no columns
     * @param jsonFile the destination JSON file; an existing file is replaced only after the conversion
     *        succeeds (see the class-level note on file destinations), never truncated up front
     * @param beanClassForColumnTypeInference the bean class defining property types for conversion,
     *                               {@code null} to treat all values as strings
     * @return the number of rows written to the JSON file
     * @throws IllegalArgumentException if {@code csvFile} or {@code jsonFile} is null, or a failed source open identifies a directory, or a selected
     *         column is missing from the CSV header, or {@code beanClassForColumnTypeInference} is not a bean class (checked before the source is
     *         opened or the destination created, so even an empty CSV file is rejected), or it has no bean properties or has conflicting or invalid
     *         property metadata.
     * @throws UncheckedIOException if reading the input or writing, flushing, opening, closing, or replacing a file used by the conversion throws an
     *         {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than the
     *         header.
     * @throws RuntimeException if a configured CSV parser throws another unchecked exception, or a selected value cannot be converted or serialized using
     *         its inferred type.
     * @see #csvToJson(File, File)
     * @see #csvToJson(File, Collection, File)
     */
    public static long csvToJson(final File csvFile, final Collection<String> selectColumnNames, final File jsonFile,
            final Class<?> beanClassForColumnTypeInference) throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        N.checkArgNotNull(csvFile, cs.csvFile);
        N.checkArgNotNull(jsonFile, cs.jsonFile);

        // Bug fix: the inference class is validated eagerly, before the source is opened or the destination created.
        // It used to be resolved only after a header line was read, so an empty CSV returned 0 (and wrote "[]") for a
        // non-bean class such as String.class; now that throws IllegalArgumentException.
        if (beanClassForColumnTypeInference != null) {
            ParserUtil.getBeanInfo(beanClassForColumnTypeInference);
        }

        try (Reader csvReader = IOUtil.newFileReader(csvFile)) {
            return writeToFileAtomically(jsonFile, jsonWriter -> csvToJson(csvReader, selectColumnNames, jsonWriter, beanClassForColumnTypeInference));
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Converts CSV data from a Reader to JSON format and writes it to a Writer.
     * This method provides streaming conversion of CSV data to JSON with optional
     * column selection and type conversion based on a bean class.
     *
     * <p>The CSV reader's first line is treated as column headers. If {@code selectColumnNames}
     * is provided, only those columns will be included in the JSON output. If
     * {@code beanClassForColumnTypeInference} is provided, values are converted to their
     * appropriate types as defined by the bean class properties.</p>
     *
     * <p>An empty input (no header line) writes the valid empty JSON array {@code []} and returns zero - provided
     * {@code beanClassForColumnTypeInference} is {@code null} or a bean class: the inference class is validated before
     * anything is read or written, so a non-bean class such as {@code String.class} is rejected with an
     * {@link IllegalArgumentException} even for an empty input.</p>
     *
     * <p>A CSV field holding the unquoted literal {@code null} - what {@code jsonToCsv} writes for a JSON
     * {@code null} - is read as the four-character {@code String} {@code "null"}, not as a JSON {@code null};
     * see the class-level note on {@code null} fields.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Reader csvReader = new FileReader("data.csv");
     *      Writer jsonWriter = new FileWriter("data.json")) {
     *     long rowCount = CsvUtil.csvToJson(
     *         csvReader,
     *         Arrays.asList("name", "age"),
     *         jsonWriter,
     *         Person.class
     *     );
     *     System.out.println("Converted " + rowCount + " rows");
     * }
     * }</pre>
     *
     * @param csvReader the Reader providing CSV data
     * @param selectColumnNames the collection of column names to include in JSON output;
     *                         {@code null} to include all columns; an empty collection selects no columns
     * @param jsonWriter the Writer to write JSON output to
     * @param beanClassForColumnTypeInference the bean class defining property types for conversion,
     *                               {@code null} to treat all values as strings
     * @return the number of rows written to the JSON output
     *
     * @throws IllegalArgumentException if {@code csvReader} or {@code jsonWriter} is null, or a selected column is missing from the CSV header, or
     *         {@code beanClassForColumnTypeInference} is not a bean class (checked before any input is read or output written, so even an
     *         empty input is rejected), or it has no bean properties or has conflicting or invalid property metadata.
     * @throws UncheckedIOException if reading the supplied input, writing the output, or flushing the output buffer throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than
     *         the header.
     * @throws RuntimeException if a configured CSV parser throws another unchecked exception, or a selected value cannot be converted or serialized
     *         using its inferred type.
     * @see #csvToJson(File, File)
     * @see #csvToJson(File, Collection, File)
     * @see #csvToJson(File, Collection, File, Class)
     */
    public static long csvToJson(final Reader csvReader, final Collection<String> selectColumnNames, final Writer jsonWriter,
            final Class<?> beanClassForColumnTypeInference) throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        return csvToJson(csvReader, selectColumnNames, 0, Long.MAX_VALUE, jsonWriter, beanClassForColumnTypeInference);
    }

    /**
     * @throws IllegalArgumentException if {@code csvReader} or {@code jsonWriter} is null, or a selected column is missing from the CSV header, or
     *         {@code beanClassForColumnTypeInference} is not a bean class (checked before any input is read or output written, so even an
     *         empty input is rejected), or it has no bean properties or has conflicting or invalid property metadata.
     * @throws UncheckedIOException if reading the supplied input, writing the output, or flushing the output buffer throws an {@link IOException}.
     * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields than the
     *         header.
     * @throws RuntimeException if a configured CSV parser throws another unchecked exception, or a selected value cannot be converted or serialized
     *         using its inferred type.
     */
    private static long csvToJson(final Reader csvReader, final Collection<String> selectColumnNames, long offset, long count, final Writer jsonWriter,
            final Class<?> beanClassForColumnTypeInference) throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
        N.checkArgNotNull(csvReader, "csvReader");
        N.checkArgNotNull(jsonWriter, "jsonWriter");

        // Bug fix: resolved (and so validated) before anything is read or written. It used to be resolved only after a
        // header line was read, so an empty input wrote "[]" and returned 0 for a non-bean class; now that throws.
        final BeanInfo beanInfo = beanClassForColumnTypeInference == null ? null : ParserUtil.getBeanInfo(beanClassForColumnTypeInference);

        // Note: We must NOT close the caller-provided csvReader / jsonWriter here. CsvRecordReader buffers
        // reads directly from csvReader without closing it; jsonWriter is wrapped in a pooled writer recycled in finally.
        BufferedJsonWriter bw = null;
        boolean completed = false;

        try {
            final CsvRecordReader records = new CsvRecordReader(csvReader);
            bw = Objectory.createBufferedJsonWriter(jsonWriter);

            final Function<String, String[]> headerParser = getCurrentHeaderParser();
            final BiConsumer<String, String[]> lineParser = getCurrentLineParser();

            final String[] titles = records.readHeader(headerParser);

            if (titles == null) {
                bw.write("[]");
                bw.flush();
                completed = true;
                return 0;
            }

            // Note: a locally-typed Type<Object> handle is needed here (rather than reusing the
            // class-level Type<String> strType field directly) so it can populate the Type<Object>[]
            // selectedColumnTypes array below; the variable is named objStrType to avoid shadowing the field.
            final Type<Object> objStrType = Type.of(String.class);

            final int columnCount = titles.length;
            final boolean noSelectColumnNamesSpecified = selectsWholeHeader(selectColumnNames, titles);
            final Set<String> selectPropNameSet = noSelectColumnNamesSpecified ? null : N.newHashSet(selectColumnNames);
            final boolean[] isColumnSelected = noSelectColumnNamesSpecified ? null : new boolean[columnCount];
            final int selectedCount;
            final int[] selectedColumnIndexes;

            if (noSelectColumnNamesSpecified) {
                selectedCount = columnCount;
                selectedColumnIndexes = new int[columnCount];

                for (int i = 0; i < columnCount; i++) {
                    selectedColumnIndexes[i] = i;
                }
            } else {
                int matched = 0;

                for (int i = 0; i < columnCount; i++) {
                    if (selectPropNameSet.remove(titles[i])) {
                        isColumnSelected[i] = true;
                        matched++;
                    }
                }

                if (N.notEmpty(selectPropNameSet)) {
                    throw columnsNotFoundInHeader(selectPropNameSet, titles);
                }

                selectedCount = matched;
                selectedColumnIndexes = new int[selectedCount];

                for (int i = 0, idx = 0; i < columnCount; i++) {
                    if (isColumnSelected[i]) {
                        selectedColumnIndexes[idx++] = i;
                    }
                }
            }

            final char[][] selectedKeyPrefixes = new char[selectedCount][];
            @SuppressWarnings("unchecked")
            final Type<Object>[] selectedColumnTypes = new Type[selectedCount];
            final boolean[] selectedColumnStructured = new boolean[selectedCount];
            final BufferedJsonWriter keyWriter = Objectory.createBufferedJsonWriter();

            try {
                for (int idx = 0; idx < selectedCount; idx++) {
                    final String title = titles[selectedColumnIndexes[idx]];
                    keyWriter.count = 0;

                    if (idx > 0) {
                        keyWriter.write(',');
                    }

                    keyWriter.write('"');
                    // writeCharacter (not write): a raw title containing '"' or '\' would
                    // produce invalid/corrupted JSON keys; values already go through the
                    // escaping serializer.
                    keyWriter.writeCharacter(title);
                    keyWriter.write("\":");
                    selectedKeyPrefixes[idx] = keyWriter.toString().toCharArray();

                    if (beanInfo == null) {
                        selectedColumnTypes[idx] = objStrType;
                    } else {
                        final PropInfo propInfo = title == null ? null : beanInfo.getPropInfo(title);
                        final Type<Object> colType = (propInfo == null || propInfo.type.equals(objStrType)) ? objStrType : propInfo.type;
                        selectedColumnTypes[idx] = colType;
                        selectedColumnStructured[idx] = !colType.isSerializable() && colType.serializationType() != Type.SerializationType.UNKNOWN;
                    }
                }
            } finally {
                Objectory.recycle(keyWriter);
            }

            while (offset-- > 0 && records.nextRecord(lineParser)) { // NOSONAR
                // continue
            }

            long cnt = 0;
            final String[] rowData = new String[columnCount];
            // Only the selected fields are written, so the others are not built.
            final boolean[] neededColumns = isColumnSelected;

            boolean firstRow = true;
            bw.write("[\n");

            while (count-- > 0 && records.nextRecord(lineParser)) {
                if (!firstRow) {
                    bw.write(",\n");
                } else {
                    firstRow = false;
                }

                records.parseRecordInto(lineParser, rowData, neededColumns);

                bw.write('{');

                for (int idx = 0; idx < selectedCount; idx++) {
                    final int colIdx = selectedColumnIndexes[idx];
                    final Type<Object> colType = selectedColumnTypes[idx];

                    bw.write(selectedKeyPrefixes[idx]);

                    if (colType == objStrType) {
                        colType.serializeTo(bw, rowData[colIdx], config);
                    } else if (selectedColumnStructured[idx]) {
                        final Object val = colType.valueOf(rowData[colIdx]);

                        if (val == null) {
                            bw.write(Strings.NULL_CHAR_ARRAY);
                        } else {
                            // Structured types (Bean, Map, Dataset, etc.) inherit AbstractType.serializeTo which
                            // quotes stringOf(val) as a JSON string; serialize them as embedded JSON structures.
                            bw.write(jsonParser.serialize(val, config));
                        }
                    } else {
                        colType.serializeTo(bw, colType.valueOf(rowData[colIdx]), config);
                    }
                }

                bw.write('}');

                if (++cnt % BATCH_SIZE_FOR_FLUSH == 0) {
                    bw.flush();
                }
            }

            bw.write("\n]");

            bw.flush();
            completed = true;

            return cnt;
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            // Bug fix: Objectory.recycle(bw) flushes the buffer before pooling the writer. It used to run unconditionally,
            // so after a failed conversion the buffered part of the failed row was still written to the caller's writer
            // and, if that flush failed too, its exception replaced the original one (e.g. a NumberFormatException was
            // lost). Now the buffered data is dropped when the conversion did not complete, as in XmlUtil.writeCharacters;
            // output already flushed (every BATCH_SIZE_FOR_FLUSH rows, or once the buffer filled) is not taken back.
            // The recycle call itself stays in finally so that the pooled writer/buffers are released on failure too.
            if (!completed && bw != null) {
                bw._reset();
            }

            Objectory.recycle(bw);
        }
    }

    /**
     * Converts a JSON file to CSV format with all columns included.
     * This is a convenience method that converts the entire JSON file to CSV format
     * without header selection.
     *
     * <p>The JSON file must contain an array of objects where each object represents a row.
     * The first object's properties will be used as CSV headers, so an empty array produces an empty
     * file (there is no record to infer the schema from). Pass the headers explicitly - see
     * {@link #jsonToCsv(File, Collection, File)} - to have the header row written even when the array
     * is empty.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert entire JSON file to CSV
     * long rowCount = CsvUtil.jsonToCsv(
     *     new File("data/employees.json"),
     *     new File("output/employees.csv")
     * );
     * System.out.println("Converted " + rowCount + " rows");
     *
     * // Convert from a simple JSON array of objects
     * // Input: [{"name":"John","age":30},{"name":"Jane","age":25}]
     * // Output: "name","age"\n"John",30\n"Jane",25
     * long count = CsvUtil.jsonToCsv(new File("input.json"), new File("output.csv"));
     *
     * // Null file throws IllegalArgumentException
     * // CsvUtil.jsonToCsv(null, new File("out.csv"));
     *
     * // Empty JSON array returns 0 rows
     * long zero = CsvUtil.jsonToCsv(new File("empty.json"), new File("empty.csv"));
     * }</pre>
     *
     * @param jsonFile the source JSON file to convert
     * @param csvFile the destination CSV file; an existing file is replaced only after the conversion
     *        succeeds (see the class-level note on file destinations), never truncated up front
     * @return the number of data rows converted (excluding the header row)
     * @throws IllegalArgumentException if {@code jsonFile} or {@code csvFile} is null, or a failed source open identifies a directory.
     * @throws UncheckedIOException if reading the input or writing, flushing, opening, closing, or replacing a file used by the conversion throws an
     *         {@link IOException}.
     * @throws ParsingException if the JSON syntax or an array element is invalid for a map row.
     * @throws UnsupportedOperationException if the JSON parser encounters an object or another non-array root token.
     * @throws NullPointerException if a consumed array element is null and its properties are needed to produce CSV headers or fields.
     * @throws RuntimeException if serializing a parsed field value using its selected type throws an unchecked exception.
     * @see #jsonToCsv(File, Collection, File)
     */
    public static long jsonToCsv(final File jsonFile, final File csvFile)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, UnsupportedOperationException, NullPointerException, RuntimeException {
        return jsonToCsv(jsonFile, null, csvFile);
    }

    /**
     * Converts a JSON file to CSV format with optional header selection.
     * This method reads a JSON file containing an array of objects and converts it to CSV format.
     * Each JSON object becomes a row in the CSV file, with object properties becoming columns.
     *
     * <p>The JSON file must contain an array of objects where each object represents a row.
     * If {@code selectCsvHeaders} is provided, only those properties will be included as columns
     * in the CSV output. If {@code selectCsvHeaders} is {@code null}, all properties from the
     * first JSON object will be used as headers; an empty collection selects no columns (empty output).</p>
     *
     * <p>An explicitly supplied, non-empty {@code selectCsvHeaders} is written as the header row even when
     * the JSON array holds no records, so an empty conversion still produces a loadable CSV that knows its
     * columns. A {@code null} selection has no schema to fall back on and produces an empty file.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert with specific headers
     * CsvUtil.jsonToCsv(
     *     new File("data/employees.json"),
     *     Arrays.asList("name", "age", "department"),
     *     new File("output/employees.csv")
     * );
     * }</pre>
     *
     * <p>Example JSON input:</p>
     * <pre>{@code
     * [
     *   {"name":"John","age":30,"department":"Engineering","salary":75000},
     *   {"name":"Jane","age":25,"department":"Marketing","salary":65000}
     * ]
     * }</pre>
     *
     * <p>Example CSV output (with selected headers "name", "age", "department"):</p>
     * <pre>{@code
     * "name","age","department"
     * "John",30,"Engineering"
     * "Jane",25,"Marketing"
     * }</pre>
     *
     * @param jsonFile the source JSON file to convert
     * @param selectCsvHeaders the collection of property names to include as CSV headers;
     *                        {@code null} to include all properties from the first object; an empty collection selects no columns (empty output)
     * @param csvFile the destination CSV file; an existing file is replaced only after the conversion
     *        succeeds (see the class-level note on file destinations), never truncated up front
     * @return the number of data rows converted (excluding the header row); with an explicitly
     *         empty column selection, rows are counted but nothing is written
     * @throws IllegalArgumentException if {@code jsonFile} or {@code csvFile} is null, or a failed source open identifies a directory.
     * @throws UncheckedIOException if reading the input or writing, flushing, opening, closing, or replacing a file used by the conversion throws an
     *         {@link IOException}.
     * @throws ParsingException if the JSON syntax or an array element is invalid for a map row.
     * @throws UnsupportedOperationException if the JSON parser encounters an object or another non-array root token.
     * @throws NullPointerException if a consumed array element is null and its properties are needed to produce CSV headers or fields.
     * @throws RuntimeException if serializing a parsed field value using its selected type throws an unchecked exception.
     * @see #jsonToCsv(File, File)
     */
    public static long jsonToCsv(final File jsonFile, final Collection<String> selectCsvHeaders, final File csvFile)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, UnsupportedOperationException, NullPointerException, RuntimeException {
        N.checkArgNotNull(jsonFile, cs.jsonFile);
        N.checkArgNotNull(csvFile, cs.csvFile);

        try (Reader jsonReader = IOUtil.newFileReader(jsonFile)) {
            return writeToFileAtomically(csvFile, csvWriter -> jsonToCsv(jsonReader, selectCsvHeaders, csvWriter));
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Converts JSON data from a Reader to CSV format and writes it to a Writer.
     * This method provides streaming conversion of JSON data to CSV with optional
     * header selection.
     *
     * <p>The JSON reader must provide an array of objects where each object represents a row.
     * If {@code selectCsvHeaders} is provided, only those properties will be included as columns
     * in the CSV output. If {@code selectCsvHeaders} is {@code null}, all properties from
     * the first JSON object will be used as headers; an empty collection selects no columns (empty output).</p>
     *
     * <p>An explicitly supplied, non-empty {@code selectCsvHeaders} is written as the header row even when
     * the JSON array holds no records, so an empty conversion still produces a loadable CSV that knows its
     * columns. A {@code null} selection has no schema to fall back on and produces an empty file.</p>
     *
     * <p>A JSON {@code null} is written as the unquoted literal {@code null}, which {@code csvToJson} reads back
     * as the four-character {@code String} {@code "null"}; see the class-level note on {@code null} fields.</p>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * try (Reader jsonReader = new FileReader("data.json");
     *      Writer csvWriter = new FileWriter("data.csv")) {
     *     long rowCount = CsvUtil.jsonToCsv(
     *         jsonReader,
     *         Arrays.asList("name", "age", "department"),
     *         csvWriter
     *     );
     *     System.out.println("Converted " + rowCount + " rows");
     * }
     * }</pre>
     *
     * @param jsonReader the Reader providing JSON data (must be an array of objects)
     * @param selectCsvHeaders the collection of property names to include as CSV headers;
     *                        {@code null} to include all properties from the first object; an empty collection selects no columns (empty output)
     * @param csvWriter the Writer to write CSV output to
     * @return the number of rows converted (excluding the header row); with an explicitly
     *         empty column selection, rows are counted but nothing is written
     * @throws IllegalArgumentException if {@code jsonReader} or {@code csvWriter} is null.
     * @throws UncheckedIOException if reading the supplied input, writing the output, or flushing the output buffer throws an {@link IOException}.
     * @throws ParsingException if the JSON syntax or an array element is invalid for a map row.
     * @throws UnsupportedOperationException if the JSON parser encounters an object or another non-array root token.
     * @throws NullPointerException if a consumed array element is null and its properties are needed to produce CSV headers or fields.
     * @throws RuntimeException if serializing a parsed field value using its selected type throws an unchecked exception.
     * @see #jsonToCsv(File, File)
     * @see #jsonToCsv(File, Collection, File)
     */
    public static long jsonToCsv(final Reader jsonReader, final Collection<String> selectCsvHeaders, final Writer csvWriter)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, UnsupportedOperationException, NullPointerException, RuntimeException {
        return jsonToCsv(jsonReader, selectCsvHeaders, 0, Long.MAX_VALUE, csvWriter);
    }

    /**
     * @throws IllegalArgumentException if {@code jsonReader} or {@code csvWriter} is null.
     * @throws UncheckedIOException if reading the supplied input, writing the output, or flushing the output buffer throws an {@link IOException}.
     * @throws ParsingException if the JSON syntax or an array element is invalid for a map row.
     * @throws UnsupportedOperationException if the JSON parser encounters an object or another non-array root token.
     * @throws NullPointerException if a consumed array element is null and its properties are needed to produce CSV headers or fields.
     * @throws RuntimeException if serializing a parsed field value using its selected type throws an unchecked exception.
     */
    private static long jsonToCsv(final Reader jsonReader, final Collection<String> selectCsvHeaders, long offset, long count, final Writer csvWriter)
            throws IllegalArgumentException, UncheckedIOException, ParsingException, UnsupportedOperationException, NullPointerException, RuntimeException {
        N.checkArgNotNull(jsonReader, "jsonReader");
        N.checkArgNotNull(csvWriter, "csvWriter");

        // Note: Do NOT close the caller-provided csvWriter here. BufferedCsvWriter#close() (inherited
        // from BufferedWriter) propagates close() to the underlying Writer. Use Objectory.recycle()
        // to release the pooled buffer without closing the user's writer.
        final BufferedCsvWriter bw = Objectory.createBufferedCsvWriter(csvWriter);
        boolean completed = false;

        try (final Stream<Map<String, Object>> stream = jsonParser.stream(jsonReader, false, strObjMapType)
                .skip(offset < 0 ? 0 : offset)
                .limit(count <= 0 ? 0 : count)) {
            // No copy of selectCsvHeaders: it is only read, and must not change during this call.
            Collection<String> headers = selectCsvHeaders;

            final char separator = SK._COMMA;
            Map<String, Object> row = null;
            long cnt = 0;

            @SuppressWarnings("deprecation")
            final Iterator<Map<String, Object>> iter = stream.iterator();

            if (selectCsvHeaders != null && selectCsvHeaders.isEmpty()) {
                while (iter.hasNext()) {
                    iter.next();
                    cnt++;
                }

                completed = true;
                return cnt;
            }

            final boolean hasRow = iter.hasNext();

            if (hasRow) {
                cnt++;
                row = iter.next();

                if (selectCsvHeaders == null) {
                    headers = row.keySet();
                }
            } else if (selectCsvHeaders == null) {
                // Nothing to convert and no schema to write: the header can only be inferred from a record.
                completed = true;
                return cnt;
            }

            // The caller supplied the headers explicitly, so they are known even when the source holds no
            // records; emitting them keeps an empty conversion a valid, loadable CSV instead of a zero-byte
            // file whose columns are gone.
            final String[] headerArray = headers.toArray(new String[0]);
            final int headSize = headerArray.length;

            if (headSize == 0) {
                while (iter.hasNext()) {
                    iter.next();
                    cnt++;
                }

                completed = true;
                return cnt;
            }

            for (int i = 0; i < headSize; i++) {
                if (i > 0) {
                    bw.write(separator);
                }

                writeField(bw, null, headerArray[i]);
            }

            if (hasRow) {
                bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                for (int i = 0; i < headSize; i++) {
                    if (i > 0) {
                        bw.write(separator);
                    }

                    writeField(bw, null, row.get(headerArray[i]));
                }

                while (iter.hasNext()) {
                    row = iter.next();

                    bw.write(IOUtil.LINE_SEPARATOR_UNIX);

                    for (int i = 0; i < headSize; i++) {
                        if (i > 0) {
                            bw.write(separator);
                        }

                        writeField(bw, null, row.get(headerArray[i]));
                    }

                    if (++cnt % BATCH_SIZE_FOR_FLUSH == 0) {
                        bw.flush();
                    }
                }
            }

            bw.flush();
            completed = true;

            return cnt;
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            // Bug fix: Objectory.recycle(bw) flushes the buffer before pooling the writer. It used to run unconditionally,
            // so after a failed conversion the buffered part of the failed row was still written to the caller's writer
            // and, if that flush failed too, its exception replaced the original one (e.g. a NumberFormatException was
            // lost). Now the buffered data is dropped when the conversion did not complete, as in XmlUtil.writeCharacters;
            // output already flushed (every BATCH_SIZE_FOR_FLUSH rows, or once the buffer filled) is not taken back.
            // The recycle call itself stays in finally so that the pooled writer/buffers are released on failure too.
            if (!completed) {
                bw._reset();
            }

            Objectory.recycle(bw);
        }
    }

    /**
     * Creates a new {@link CsvLoader} instance for fluent-style CSV loading operations.
     * The loader provides a builder pattern for configuring and executing CSV loading operations
     * with customizable parsing options, column selection, filtering, and type conversion.
     *
     * <p>The CsvLoader supports configuration of:
     * <ul>
     *   <li>Custom header and line parsers</li>
     *   <li>Source file or reader</li>
     *   <li>Column selection</li>
     *   <li>Offset and count for pagination</li>
     *   <li>Row filtering</li>
     *   <li>Type conversion via bean class or column type map</li>
     *   <li>Custom row extraction logic</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Load CSV with type conversion
     * Dataset ds = CsvUtil.loader()
     *     .source(new File("data.csv"))
     *     .selectColumns(Arrays.asList("name", "age", "salary"))
     *     .beanClassForColumnTypeInference(Employee.class)
     *     .rowFilter(row -> row[2] != null)
     *     .offset(100)
     *     .count(500)
     *     .load();
     * }</pre>
     *
     * @return a new CsvLoader instance for configuring and executing CSV load operations
     * @see CsvLoader
     * @see #converter()
     */
    public static CsvLoader loader() {
        return new CsvLoader();
    }

    /**
     * Creates a new {@link CsvConverter} instance for fluent-style CSV conversion operations.
     * The converter provides a builder pattern for configuring and executing conversions
     * between CSV and JSON formats with customizable options.
     *
     * <p>The CsvConverter supports configuration of:
     * <ul>
     *   <li>Custom header and line parsers</li>
     *   <li>Source file or reader</li>
     *   <li>Column selection</li>
     *   <li>Offset and count for pagination</li>
     *   <li>Type conversion via bean class for JSON output</li>
     *   <li>Escape character configuration for writing</li>
     * </ul>
     *
     * <p><b>Usage Examples:</b></p>
     * <pre>{@code
     * // Convert CSV to JSON with type conversion
     * long jsonRowCount = CsvUtil.converter()
     *     .source(new File("data.csv"))
     *     .selectColumns(Arrays.asList("name", "age"))
     *     .beanClassForColumnTypeInference(Person.class)
     *     .csvToJson(new File("output.json"));
     *
     * // Convert JSON to CSV
     * long csvRowCount = CsvUtil.converter()
     *     .source(new File("data.json"))
     *     .selectColumns(Arrays.asList("name", "department"))
     *     .jsonToCsv(new File("output.csv"));
     * }</pre>
     *
     * @return a new CsvConverter instance for configuring and executing format conversions
     * @see CsvConverter
     * @see #loader()
     */
    public static CsvConverter converter() {
        return new CsvConverter();
    }

    /**
     * Shared configuration state and setters for the fluent CSV builders {@link CsvLoader} and
     * {@link CsvConverter}. Setters return {@code This} so a concrete builder's own type is preserved
     * across chained calls.
     *
     * <p>Parser and escape-character settings recorded here are thread-local in {@link CsvUtil}; they
     * are installed only for the duration of a terminal operation by {@code apply(Callable)} and the
     * previous values are restored afterwards.</p>
     *
     * @param <This> the concrete builder type, for a self-returning fluent API
     * @see CsvLoader
     * @see CsvConverter
     */
    public static abstract sealed class CsvCommon<This extends CsvCommon<This>> permits CsvLoader, CsvConverter {
        /** Custom header-line parser to install for the terminal operation; {@code null} keeps the thread's current parser. */
        Function<String, String[]> headerParser;

        /** Custom data-line parser to install for the terminal operation; {@code null} keeps the thread's current parser. */
        BiConsumer<String, String[]> lineParser;

        /** {@code TRUE} to write with backslash escaping; {@code null} keeps the thread's current setting. */
        Boolean escapeCharToBackSlashForWrite;

        /** The file source; mutually exclusive with {@code sourceReader}. */
        File sourceFile;

        /** The reader source; mutually exclusive with {@code sourceFile}. */
        Reader sourceReader;

        /** Columns to select; {@code null} selects all, an empty collection selects none. */
        Collection<String> selectColumnNames;

        /** Number of data rows to skip (after the header). Defaults to 0. */
        long offset = 0;

        /** Maximum number of data rows to process. Defaults to {@link Long#MAX_VALUE}. */
        long count = Long.MAX_VALUE;

        /** Bean class whose property types drive column type inference; {@code null} keeps all values as {@code String}. */
        Class<?> beanClassForColumnTypeInference;

        CsvCommon() {
            // package-private constructor
        }

        /**
         * Sets a custom header parser function for parsing the CSV header line.
         *
         * <p>This setting applies only to CSV reading operations ({@code load}, {@code stream}, and
         * {@code csvToJson}); it has no effect on {@code jsonToCsv}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * CsvUtil.loader()
         *     .setHeaderParser(line -> line.split(";"))
         *     .source(new File("data.csv"))
         *     .load();
         *
         * // Use JSON format header parser
         * CsvUtil.converter()
         *     .setHeaderParser(CsvUtil.CSV_HEADER_PARSER_IN_JSON)
         *     .source(new File("data.csv"))
         *     .csvToJson(new File("output.json"));
         * }</pre>
         *
         * @param headerParser function that parses the header line into column names. Must not be {@code null}.
         * @return this instance for method chaining
         * @throws IllegalArgumentException if {@code headerParser} is {@code null}.
         */
        public This setHeaderParser(final Function<String, String[]> headerParser) throws IllegalArgumentException {
            N.checkArgNotNull(headerParser, cs.headerParser);

            this.headerParser = headerParser;

            return (This) this;
        }

        /**
         * Sets a custom line parser for parsing CSV data lines.
         *
         * <p>This setting applies only to CSV reading operations ({@code load}, {@code stream}, and
         * {@code csvToJson}); it has no effect on {@code jsonToCsv}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * BiConsumer<String, String[]> splitter = (line, output) -> {
         *     String[] parts = line.split(",");
         *     System.arraycopy(parts, 0, output, 0, parts.length);
         * };
         * CsvUtil.loader()
         *     .setLineParser(splitter)
         *     .source(new File("data.csv"))
         *     .load();
         *
         * // Use JSON format line parser
         * CsvUtil.converter()
         *     .setLineParser(CsvUtil.CSV_LINE_PARSER_IN_JSON)
         *     .source(new File("data.csv"))
         *     .csvToJson(new File("output.json"));
         *
         * // Method chaining with multiple configurations
         * CsvUtil.loader()
         *     .setHeaderParser(CsvUtil.CSV_HEADER_PARSER_IN_JSON)
         *     .setLineParser(CsvUtil.CSV_LINE_PARSER_IN_JSON)
         *     .source(new File("data.csv"))
         *     .load();
         * }</pre>
         *
         * @param lineParser consumer that parses a line and populates the output array. Must not be {@code null}.
         * @return this instance for method chaining
         * @throws IllegalArgumentException if {@code lineParser} is {@code null}.
         */
        public This setLineParser(final BiConsumer<String, String[]> lineParser) throws IllegalArgumentException {
            N.checkArgNotNull(lineParser, cs.lineParser);

            this.lineParser = lineParser;

            return (This) this;
        }

        /**
         * Configures the writer to use backslash as the escape character when writing CSV.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Enable backslash escaping for JSON-to-CSV conversion
         * CsvUtil.converter()
         *     .setEscapeCharToBackSlashForWrite()
         *     .source(new File("data.json"))
         *     .jsonToCsv(new File("output.csv"));
         *
         * // Note: this setting only affects CSV WRITING (e.g. jsonToCsv); it has no
         * // effect on how input is parsed by load().
         * CsvUtil.loader()
         *     .setEscapeCharToBackSlashForWrite()
         *     .source(new File("data.csv"))
         *     .load();
         *
         * // Chaining with other configurations
         * CsvUtil.converter()
         *     .setEscapeCharToBackSlashForWrite()
         *     .selectColumns(Arrays.asList("name", "age"))
         *     .source(new File("data.json"))
         *     .jsonToCsv(new File("output.csv"));
         *
         * // No direct error case; always succeeds
         * }</pre>
         *
         * @return this instance for method chaining
         */
        public This setEscapeCharToBackSlashForWrite() {
            this.escapeCharToBackSlashForWrite = true;

            return (This) this;
        }

        /**
         * Sets the source file for CSV/JSON operations.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Set file source for loading
         * Dataset ds = CsvUtil.loader()
         *     .source(new File("data.csv"))
         *     .load();
         *
         * // Set file source for CSV-to-JSON conversion
         * long rowCount = CsvUtil.converter()
         *     .source(new File("input.csv"))
         *     .csvToJson(new File("output.json"));
         *
         * // Null source throws IllegalArgumentException
         * // CsvUtil.loader().source((File) null);
         *
         * // Cannot set both File and Reader source
         * // CsvUtil.loader().source(new File("data.csv")).source(new StringReader(""));
         * }</pre>
         *
         * @param source the File to read CSV/JSON data from
         * @return this instance for method chaining
         * @throws IllegalArgumentException if source is {@code null} or if a Reader source is already set.
         */
        public This source(final File source) throws IllegalArgumentException {
            N.checkArgNotNull(source, cs.sourceFile);

            if (sourceReader != null) {
                throw new IllegalArgumentException("Can't set both 'sourceFile' and 'sourceReader'");
            }

            this.sourceFile = source;

            return (This) this;
        }

        /**
         * Sets the source reader for CSV/JSON operations.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Set reader source for loading
         * try (Reader reader = new FileReader("data.csv")) {
         *     Dataset ds = CsvUtil.loader()
         *         .source(reader)
         *         .load();
         * }
         *
         * // Set reader source for JSON-to-CSV conversion
         * try (Reader jsonReader = new FileReader("data.json")) {
         *     long count = CsvUtil.converter()
         *         .source(jsonReader)
         *         .jsonToCsv(new File("output.csv"));
         * }
         *
         * // Null reader throws IllegalArgumentException
         * // CsvUtil.loader().source((Reader) null);
         *
         * // Cannot set both File and Reader source
         * // CsvUtil.loader().source(new StringReader("csv")).source(new File("data.csv"));
         * }</pre>
         *
         * @param source the Reader to read CSV/JSON data from
         * @return this instance for method chaining
         * @throws IllegalArgumentException if source is {@code null} or if a File source is already set.
         */
        public This source(final Reader source) throws IllegalArgumentException {
            N.checkArgNotNull(source, cs.sourceReader);

            if (sourceFile != null) {
                throw new IllegalArgumentException("Can't set both 'sourceReader' and 'sourceFile'");
            }

            this.sourceReader = source;

            return (This) this;
        }

        /**
         * Specifies which columns to select from the CSV/JSON data.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Select specific columns for loading
         * Dataset ds = CsvUtil.loader()
         *     .selectColumns(Arrays.asList("name", "age"))
         *     .source(new File("data.csv"))
         *     .load();
         *
         * // Select columns for CSV-to-JSON conversion
         * long count = CsvUtil.converter()
         *     .selectColumns(Arrays.asList("id", "name", "price"))
         *     .source(new File("products.csv"))
         *     .csvToJson(new File("products.json"));
         *
         * // Pass null to include all columns
         * Dataset ds2 = CsvUtil.loader()
         *     .selectColumns(null)
         *     .source(new File("data.csv"))
         *     .load();
         *
         * // Non-existent column names will throw at load time
         * // CsvUtil.loader().selectColumns(Arrays.asList("badColumn")).source(file).load();
         * }</pre>
         *
         * @param selectColumnNames collection of column names to include; {@code null} for all columns;
         *            an empty collection selects no columns
         * @return this instance for method chaining
         */
        public This selectColumns(final Collection<String> selectColumnNames) {
            this.selectColumnNames = selectColumnNames;

            return (This) this;
        }

        /**
         * Sets the number of data rows to skip from the beginning (after header for CSV).
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Skip first 100 rows, process remaining
         * Dataset ds = CsvUtil.loader()
         *     .offset(100)
         *     .source(new File("large.csv"))
         *     .load();
         *
         * // Combine with count for pagination (rows 100-199)
         * Dataset page = CsvUtil.loader()
         *     .offset(100)
         *     .count(100)
         *     .source(new File("large.csv"))
         *     .load();
         *
         * // Zero offset (default) processes from the first row
         * Dataset ds2 = CsvUtil.loader()
         *     .offset(0)
         *     .source(new File("data.csv"))
         *     .load();
         *
         * // Negative offset throws IllegalArgumentException immediately
         * // CsvUtil.loader().offset(-1);
         * }</pre>
         *
         * @param offset the number of rows to skip
         * @return this instance for method chaining
         * @throws IllegalArgumentException if {@code offset} is negative.
         */
        public This offset(final long offset) throws IllegalArgumentException {
            N.checkArgNotNegative(offset, cs.offset);

            this.offset = offset;

            return (This) this;
        }

        /**
         * Sets the maximum number of rows to process.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Load only first 50 rows
         * Dataset ds = CsvUtil.loader()
         *     .count(50)
         *     .source(new File("large.csv"))
         *     .load();
         *
         * // Combine with offset for pagination (rows 200-299)
         * Dataset page = CsvUtil.loader()
         *     .offset(200)
         *     .count(100)
         *     .source(new File("large.csv"))
         *     .load();
         *
         * // Long.MAX_VALUE (default) processes all remaining rows
         * Dataset allRows = CsvUtil.loader()
         *     .count(Long.MAX_VALUE)
         *     .source(new File("data.csv"))
         *     .load();
         *
         * // Zero count loads no data rows
         * Dataset empty = CsvUtil.loader()
         *     .count(0)
         *     .source(new File("data.csv"))
         *     .load();
         *
         * // Negative count throws IllegalArgumentException immediately
         * // CsvUtil.loader().count(-10);
         * }</pre>
         *
         * @param count the maximum number of rows to process
         * @return this instance for method chaining
         * @throws IllegalArgumentException if {@code count} is negative.
         */
        public This count(final long count) throws IllegalArgumentException {
            N.checkArgNotNegative(count, cs.count);

            this.count = count;

            return (This) this;
        }

        /**
         * Sets the bean class for automatic type conversion during CSV reading.
         * Column types are inferred from the bean class properties.
         *
         * <p>On a {@link CsvConverter}, this setting applies only to {@code csvToJson} and has no effect on
         * {@code jsonToCsv}.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Use bean class for type conversion during CSV-to-JSON
         * long count = CsvUtil.converter()
         *     .beanClassForColumnTypeInference(Person.class)
         *     .source(new File("people.csv"))
         *     .csvToJson(new File("people.json"));
         *
         * // Use bean class for type conversion when loading
         * Dataset ds = CsvUtil.loader()
         *     .beanClassForColumnTypeInference(Employee.class)
         *     .source(new File("employees.csv"))
         *     .load();
         *
         * // Null class throws IllegalArgumentException
         * // CsvUtil.loader().beanClassForColumnTypeInference(null);
         *
         * // On a CsvLoader, cannot be used together with columnTypeMap; calling it again replaces the class
         * }</pre>
         *
         * @param beanClassForColumnTypeInference the bean class defining property types
         * @return this instance for method chaining
         * @throws IllegalArgumentException if beanClassForColumnTypeInference is {@code null}.
         */
        public This beanClassForColumnTypeInference(final Class<?> beanClassForColumnTypeInference) throws IllegalArgumentException {
            N.checkArgNotNull(beanClassForColumnTypeInference, cs.beanClassForColumnTypeInference);

            this.beanClassForColumnTypeInference = beanClassForColumnTypeInference;

            return (This) this;
        }

        /**
         * Runs a terminal builder operation with this builder's parser and escape-character settings
         * temporarily installed as the calling thread's {@link CsvUtil} configuration, restoring the
         * previous configuration before returning (also on failure). Settings left {@code null} on this
         * builder are not touched.
         *
         * @param <T> the result type of the action
         * @param action the terminal operation to run
         * @return the value returned by {@code action}
         * @throws RuntimeException if {@code action} throws an unchecked exception.
         */
        <T> T apply(Callable<T> action) throws RuntimeException {
            final Function<String, String[]> currentHeaderParser = headerParser != null ? CsvUtil.getCurrentHeaderParser() : null;
            final BiConsumer<String, String[]> currentLineParser = lineParser != null ? CsvUtil.getCurrentLineParser() : null;
            final Boolean currentBackSlashEscapeCharForWrite = escapeCharToBackSlashForWrite != null ? CsvUtil.isBackSlashEscapeCharForWrite() : null;

            try {
                if (headerParser != null) {
                    CsvUtil.setHeaderParser(headerParser);
                }

                if (lineParser != null) {
                    CsvUtil.setLineParser(lineParser);
                }

                if (escapeCharToBackSlashForWrite != null) {
                    if (escapeCharToBackSlashForWrite) {
                        CsvUtil.setEscapeCharToBackSlashForWrite();
                    } else {
                        CsvUtil.resetEscapeCharForWrite();
                    }
                }

                return action.call();
            } finally {
                if (headerParser != null) {
                    CsvUtil.setHeaderParser(currentHeaderParser);
                }

                if (lineParser != null) {
                    CsvUtil.setLineParser(currentLineParser);
                }

                if (escapeCharToBackSlashForWrite != null) {
                    if (Boolean.TRUE.equals(currentBackSlashEscapeCharForWrite)) {
                        CsvUtil.setEscapeCharToBackSlashForWrite();
                    } else {
                        CsvUtil.resetEscapeCharForWrite();
                    }
                }
            }
        }
    }

    /**
     * A fluent builder for loading CSV data with customizable parsing options.
     * Provides a convenient way to configure column selection, filtering, type conversion,
     * and custom row extraction logic.
     *
     * @see CsvUtil#loader()
     */
    public static final class CsvLoader extends CsvCommon<CsvLoader> {
        private Predicate<? super String[]> rowFilter = Fn.alwaysTrue();
        private Map<String, ? extends Type<?>> columnTypeMap;

        /**
         * Creates a new CsvLoader instance.
         * Use {@link CsvUtil#loader()} to obtain an instance.
         */
        CsvLoader() {
            // package-private constructor
        }

        /**
         * Sets the bean class for automatic type conversion during CSV reading.
         * Column types are inferred from the bean class properties.
         * Cannot be used together with {@code columnTypeMap}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Load CSV with type conversion using bean class
         * Dataset ds = CsvUtil.loader()
         *     .beanClassForColumnTypeInference(Person.class)
         *     .source(new File("people.csv"))
         *     .load();
         *
         * // Combine bean-based type inference with column selection
         * Dataset selected = CsvUtil.loader()
         *     .beanClassForColumnTypeInference(Employee.class)
         *     .selectColumns(Arrays.asList("name", "age"))
         *     .source(new File("employees.csv"))
         *     .load();
         *
         * // Null class throws IllegalArgumentException
         * // CsvUtil.loader().beanClassForColumnTypeInference(null);
         *
         * // Cannot be used together with columnTypeMap
         * // CsvUtil.loader().beanClassForColumnTypeInference(Person.class).columnTypeMap(typeMap);
         * }</pre>
         *
         * @param beanClassForColumnTypeInference the bean class defining property types
         * @return this instance for method chaining
         * @throws IllegalArgumentException if beanClassForColumnTypeInference is {@code null} or if columnTypeMap is
         *         already set.
         */
        @Override
        public CsvLoader beanClassForColumnTypeInference(final Class<?> beanClassForColumnTypeInference) throws IllegalArgumentException {
            N.checkArgNotNull(beanClassForColumnTypeInference, cs.beanClassForColumnTypeInference);

            if (columnTypeMap != null) {
                throw new IllegalArgumentException("Can't set both 'columnTypeMap' and 'beanClassForColumnTypeInference'");
            }

            this.beanClassForColumnTypeInference = beanClassForColumnTypeInference;

            return this;
        }

        /**
         * Sets the column type mapping for type conversion during CSV loading.
         * Cannot be used together with {@code beanClassForColumnTypeInference}.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Load CSV with explicit column type mapping
         * Map<String, Type<?>> typeMap = new HashMap<>();
         * typeMap.put("id", Type.of(Long.class));
         * typeMap.put("price", Type.of(Double.class));
         * Dataset ds = CsvUtil.loader()
         *     .columnTypeMap(typeMap)
         *     .source(new File("products.csv"))
         *     .load();
         *
         * // Use type map with column selection and filtering
         * Dataset ds2 = CsvUtil.loader()
         *     .columnTypeMap(typeMap)
         *     .selectColumns(Arrays.asList("id", "price"))
         *     .offset(100)
         *     .count(500)
         *     .source(new File("products.csv"))
         *     .load();
         *
         * // Null type map throws IllegalArgumentException
         * // CsvUtil.loader().columnTypeMap(null);
         *
         * // Cannot be used together with beanClassForColumnTypeInference
         * // CsvUtil.loader().columnTypeMap(typeMap).beanClassForColumnTypeInference(Person.class);
         * }</pre>
         *
         * @param columnTypeMap mapping of column names to their Types
         * @return this instance for method chaining
         * @throws IllegalArgumentException if columnTypeMap is {@code null} or if beanClassForColumnTypeInference is
         *         already set.
         */
        public CsvLoader columnTypeMap(final Map<String, ? extends Type<?>> columnTypeMap) throws IllegalArgumentException {
            N.checkArgNotNull(columnTypeMap, cs.columnTypeMap);

            if (beanClassForColumnTypeInference != null) {
                throw new IllegalArgumentException("Can't set both 'beanClassForColumnTypeInference' and 'columnTypeMap'");
            }

            this.columnTypeMap = columnTypeMap;
            return this;
        }

        /**
         * Sets a row filter predicate to include only matching rows.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Filter for active records only
         * Predicate<String[]> activeFilter = row -> "true".equals(row[3]);
         * Dataset ds = CsvUtil.loader()
         *     .rowFilter(activeFilter)
         *     .source(new File("data.csv"))
         *     .load();
         *
         * // Complex filter with multiple conditions
         * Predicate<String[]> complexFilter = row ->
         *     !row[0].isEmpty() && Integer.parseInt(row[2]) > 30;
         * Dataset ds2 = CsvUtil.loader()
         *     .rowFilter(complexFilter)
         *     .source(new File("employees.csv"))
         *     .load();
         *
         * // A null filter is rejected (throws IllegalArgumentException)
         * // CsvUtil.loader().rowFilter(null);
         *
         * // Combined with other builder methods
         * CsvUtil.loader()
         *     .rowFilter(row -> row.length >= 4)
         *     .offset(50)
         *     .count(100)
         *     .source(new File("large.csv"))
         *     .load();
         * }</pre>
         *
         * @param rowFilter predicate applied to each data row (as a {@code String[]} of field values); return {@code true} to include the row; must not be {@code null}
         * @return this instance for method chaining
         * @throws IllegalArgumentException if {@code rowFilter} is {@code null}.
         */
        public CsvLoader rowFilter(final Predicate<? super String[]> rowFilter) throws IllegalArgumentException {
            N.checkArgNotNull(rowFilter, cs.rowFilter);

            this.rowFilter = rowFilter;
            return this;
        }

        /**
         * Loads the CSV data into a Dataset using the configured options.
         * A source (file or reader) must be configured before calling this method.
         * Type configuration is optional; when omitted, all values are loaded as strings.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Load all data from file with type conversion
         * Dataset ds = CsvUtil.loader()
         *     .source(new File("data.csv"))
         *     .beanClassForColumnTypeInference(Person.class)
         *     .load();
         *
         * // Load with column selection, pagination, and filtering
         * Dataset ds2 = CsvUtil.loader()
         *     .source(new File("large.csv"))
         *     .selectColumns(Arrays.asList("name", "age"))
         *     .offset(100)
         *     .count(500)
         *     .rowFilter(row -> Integer.parseInt(row[1]) >= 18)
         *     .load();
         *
         * // Load from Reader with column type map
         * try (Reader reader = new FileReader("data.csv")) {
         *     Map<String, Type<?>> typeMap = new HashMap<>();
         *     typeMap.put("price", Type.of(Double.class));
         *     Dataset ds3 = CsvUtil.loader()
         *         .source(reader)
         *         .columnTypeMap(typeMap)
         *         .load();
         * }
         *
         * // Missing source throws IllegalArgumentException
         * // CsvUtil.loader().load();
         * }</pre>
         *
         * @return a Dataset containing the loaded CSV data
         *
         * @throws IllegalArgumentException if no source is configured, or the configured type map is empty or the inference class has no usable bean
         *
         *         metadata, or a selected column is missing from the header, or the selected output header contains a null, empty, or duplicate
         *
         *         column name; or opening a configured source file fails and identifies it as a directory.
         * @throws UncheckedIOException if opening or reading the source, or closing an owned file reader, throws an {@link IOException}.
         * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields
         *
         *         than the header.
         * @throws RuntimeException if a configured header or row parser throws another unchecked exception, or the row filter throws an unchecked
         *
         *         exception, or a selected column value cannot be converted by its configured type.
         * @see #load(TriConsumer)
         */
        public Dataset load() throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
            final Callable<Dataset> action = () -> {
                if (sourceFile != null) {
                    if (columnTypeMap != null) {
                        return CsvUtil.load(sourceFile, selectColumnNames, offset, count, rowFilter, columnTypeMap);
                    } else if (beanClassForColumnTypeInference != null) {
                        return CsvUtil.load(sourceFile, selectColumnNames, offset, count, rowFilter, beanClassForColumnTypeInference);
                    } else {
                        return CsvUtil.load(sourceFile, selectColumnNames, offset, count, rowFilter);
                    }
                } else if (sourceReader != null) {
                    if (columnTypeMap != null) {
                        return CsvUtil.load(sourceReader, selectColumnNames, offset, count, rowFilter, columnTypeMap);
                    } else if (beanClassForColumnTypeInference != null) {
                        return CsvUtil.load(sourceReader, selectColumnNames, offset, count, rowFilter, beanClassForColumnTypeInference);
                    } else {
                        return CsvUtil.load(sourceReader, selectColumnNames, offset, count, rowFilter);
                    }
                } else {
                    throw new IllegalArgumentException("Either 'sourceFile' or 'sourceReader' must be set before calling load().");
                }
            };

            return apply(action);
        }

        /**
         * Loads the CSV data into a Dataset using a custom row extractor function.
         * A source (file or reader) must be configured before calling this method.
         *
         * <p>A {@code rowExtractor} produces every column value itself, so it is mutually exclusive with
         * {@link #columnTypeMap(Map)} and {@link #beanClassForColumnTypeInference(Class)}; configuring
         * either of those and then calling this method is rejected rather than silently ignored.</p>
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Custom row extraction with type conversion
         * TriConsumer<List<String>, DisposableArray<String>, Object[]> extractor =
         *     (columns, row, output) -> {
         *         output[0] = row.get(0);                        // name as String
         *         output[1] = Integer.parseInt(row.get(1));      // age as int
         *         output[2] = Boolean.parseBoolean(row.get(2));  // active as boolean
         *     };
         * Dataset ds = CsvUtil.loader()
         *     .source(new File("data.csv"))
         *     .load(extractor);
         *
         * // Custom extraction with column selection and offset
         * Dataset ds2 = CsvUtil.loader()
         *     .source(new File("large.csv"))
         *     .selectColumns(Arrays.asList("name", "age", "active"))
         *     .offset(500)
         *     .count(100)
         *     .load(extractor);
         *
         * // Missing source throws IllegalArgumentException
         * // CsvUtil.loader().load(extractor);
         * }</pre>
         *
         * @param rowExtractor function to extract data from each row;
         *        the first parameter is the selected column names, the second is the disposable row data array,
         *        and the third is the output array to populate
         * @return a Dataset containing the loaded CSV data
         *
         * @throws IllegalArgumentException if no source is configured, or {@code rowExtractor} is null or type inference/type-map settings are also
         *
         *         configured, or a selected column is missing from the header, or the selected output header contains a null, empty, or duplicate
         *
         *         column name; or opening a configured source file fails and identifies it as a directory.
         * @throws UncheckedIOException if opening or reading the source, or closing an owned file reader, throws an {@link IOException}.
         * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields
         *
         *         than the header.
         * @throws RuntimeException if a configured header or row parser throws another unchecked exception, or the row filter throws an unchecked
         *
         *         exception, or {@code rowExtractor} throws an unchecked exception.
         * @see #load()
         */
        public Dataset load(final TriConsumer<? super List<String>, ? super NoCachingNoUpdating.DisposableArray<String>, Object[]> rowExtractor)
                throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
            N.checkArgNotNull(rowExtractor, cs.rowExtractor);

            // The rowExtractor decides every column's value, so a configured type map / bean inference
            // could never take effect. Rejecting the combination beats silently discarding it.
            if (columnTypeMap != null || beanClassForColumnTypeInference != null) {
                throw new IllegalArgumentException("Can't set both 'columnTypeMap'/'beanClassForColumnTypeInference' and 'rowExtractor'");
            }

            final Callable<Dataset> action = () -> {
                if (sourceFile != null) {
                    return CsvUtil.load(sourceFile, selectColumnNames, offset, count, rowFilter, rowExtractor);
                } else if (sourceReader != null) {
                    return CsvUtil.load(sourceReader, selectColumnNames, offset, count, rowFilter, rowExtractor);
                } else {
                    throw new IllegalArgumentException("Either 'sourceFile' or 'sourceReader' must be set before calling load().");
                }
            };

            return apply(action);
        }

        /**
         * Creates a Stream of elements using a custom row mapper function.
         * When the source is a {@link File}, the underlying file reader is closed automatically when
         * the stream is closed. When the source is a {@link Reader}, the reader is <em>not</em> closed
         * when the stream is closed; use {@link #stream(BiFunction, boolean)} with {@code true} for
         * automatic reader closing.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Stream rows as custom DTOs from a file
         * try (Stream<MyDTO> stream = CsvUtil.loader()
         *         .source(new File("data.csv"))
         *         .selectColumns(Arrays.asList("name", "value"))
         *         .<MyDTO>stream((columns, row) -> new MyDTO(row.get(0), Double.parseDouble(row.get(1))))) {
         *     stream.forEach(System.out::println);
         * }
         *
         * // Stream from Reader (reader NOT closed when stream closes)
         * try (Reader reader = new FileReader("data.csv")) {
         *     try (Stream<Object[]> stream = CsvUtil.loader()
         *             .source(reader)
         *             .<Object[]>stream((cols, row) -> new Object[] {row.get(0), row.get(1)})) {
         *         stream.limit(10).forEach(System.out::println);
         *     }
         *     // Reader can still be used after stream closes
         * }
         *
         * // Missing source throws IllegalArgumentException
         * // CsvUtil.loader().stream((cols, row) -> row.get(0));
         * }</pre>
         *
         *
         * <p> CSV reading and header/selected-column validation occur when the returned stream is consumed. At that time, malformed CSV raises {@link
         *         ParsingException}, missing selected columns raise {@link IllegalArgumentException}, and reader failures raise {@link
         *         UncheckedIOException}. Row-filter and row-mapper exceptions propagate during consumption. Closing an owned reader can also raise {@code
         *         UncheckedIOException}.</p>
         * @param <T> the type of elements in the stream
         * @param rowMapper function to convert each row to the target type;
         *        the first argument is the selected column names, the second is the disposable row data array
         * @return a Stream of mapped elements
         * @throws IllegalArgumentException if no source is configured, or {@code rowMapper} is null, or a type map or inference class is also
         *         configured; or opening a configured source file fails and identifies it as a directory.
         * @throws UncheckedIOException if the file source cannot be opened for reading.
         */
        public <T> Stream<T> stream(final BiFunction<? super List<String>, ? super NoCachingNoUpdating.DisposableArray<String>, ? extends T> rowMapper)
                throws IllegalArgumentException, UncheckedIOException {
            N.checkArgNotNull(rowMapper, cs.rowMapper);

            return stream(rowMapper, false);
        }

        /**
         * Creates a Stream of elements using a custom row mapper function with optional reader closing.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Stream from file (auto-closed)
         * try (Stream<CustomType> stream = CsvUtil.loader()
         *         .source(new File("data.csv"))
         *         .selectColumns(Arrays.asList("id", "name"))
         *         .<CustomType>stream((cols, row) -> new CustomType(row.get(0), row.get(1)), true)) {
         *     List<CustomType> results = stream.collect(Collectors.toList());
         * }
         *
         * // Stream from Reader with auto-close enabled
         * try (Reader reader = new FileReader("data.csv");
         *      Stream<Map<String, String>> stream = CsvUtil.loader()
         *          .source(reader)
         *          .<Map<String, String>>stream((cols, row) -> {
         *              Map<String, String> map = new HashMap<>();
         *              map.put(cols.get(0), row.get(0));
         *              return map;
         *          }, true)) {
         *     stream.limit(5).forEach(System.out::println);
         * }
         *
         * // Missing source throws IllegalArgumentException
         * // CsvUtil.loader().stream((cols, row) -> row, true);
         * }</pre>
         *
         *
         * <p> CSV reading and header/selected-column validation occur when the returned stream is consumed. At that time, malformed CSV raises {@link
         *         ParsingException}, missing selected columns raise {@link IllegalArgumentException}, and reader failures raise {@link
         *         UncheckedIOException}. Row-filter and row-mapper exceptions propagate during consumption. Closing an owned reader can also raise {@code
         *         UncheckedIOException}.</p>
         * @param <T> the type of elements in the stream
         * @param rowMapper function to convert each row to the target type;
         *        the first argument is the selected column names, the second is the disposable row data array
         * @param closeReaderWhenStreamIsClosed applies only to a {@link Reader} source: {@code true} to close it
         *        when the stream is closed, {@code false} to leave it open. Ignored for a {@link File} source,
         *        whose reader is opened and therefore owned by the stream and is always closed with it
         * @return a Stream of mapped elements
         * @throws IllegalArgumentException if no source is configured, or {@code rowMapper} is null, or a type map or inference class is also
         *         configured; or opening a configured source file fails and identifies it as a directory.
         * @throws UncheckedIOException if the file source cannot be opened for reading.
         */
        public <T> Stream<T> stream(BiFunction<? super List<String>, ? super NoCachingNoUpdating.DisposableArray<String>, ? extends T> rowMapper,
                final boolean closeReaderWhenStreamIsClosed) throws IllegalArgumentException, UncheckedIOException {
            N.checkArgNotNull(rowMapper, cs.rowMapper);

            // The rowMapper decides every element's value, so a configured type map / bean inference
            // could never take effect. Rejecting the combination beats silently discarding it.
            if (columnTypeMap != null || beanClassForColumnTypeInference != null) {
                throw new IllegalArgumentException("Can't set both 'columnTypeMap'/'beanClassForColumnTypeInference' and 'rowMapper'");
            }

            final Callable<Stream<T>> action = () -> {
                if (sourceFile != null) {
                    return CsvUtil.stream(sourceFile, selectColumnNames, offset, count, rowFilter, rowMapper);
                } else if (sourceReader != null) {
                    return CsvUtil.stream(sourceReader, selectColumnNames, offset, count, rowFilter, rowMapper, closeReaderWhenStreamIsClosed);
                } else {
                    throw new IllegalArgumentException("Either 'sourceFile' or 'sourceReader' must be set before calling stream().");
                }
            };

            // CsvUtil.stream captures the active parsers when it is created. Install the builder's
            // thread-local configuration only for that creation call, then restore it immediately.
            return apply(action);
        }
    }

    /**
     * A fluent builder for converting between CSV and JSON formats.
     * Provides a convenient way to configure column selection, pagination, and type conversion
     * for format conversion operations.
     *
     * @see CsvUtil#converter()
     */
    public static final class CsvConverter extends CsvCommon<CsvConverter> {

        /**
         * Creates a new CsvConverter instance.
         * Use {@link CsvUtil#converter()} to obtain an instance.
         */
        CsvConverter() {
            // package-private constructor
        }

        /**
         * Converts CSV data to JSON format and writes to the specified output file.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Convert CSV to JSON with all default settings
         * long rowCount = CsvUtil.converter()
         *     .source(new File("data.csv"))
         *     .csvToJson(new File("output.json"));
         *
         * // Convert with column selection and type inference
         * long count2 = CsvUtil.converter()
         *     .source(new File("employees.csv"))
         *     .selectColumns(Arrays.asList("name", "age"))
         *     .beanClassForColumnTypeInference(Employee.class)
         *     .csvToJson(new File("employees.json"));
         *
         * // Convert with offset and count for paginated conversion
         * long count3 = CsvUtil.converter()
         *     .source(new File("large.csv"))
         *     .offset(1000)
         *     .count(500)
         *     .csvToJson(new File("partial.json"));
         *
         * // Null output file throws IllegalArgumentException
         * // CsvUtil.converter().source(file).csvToJson((File) null);
         * }</pre>
         *
         * @param outputJsonFile the file to write JSON output to; an existing file is replaced only after the
         *        conversion succeeds (see the class-level note on file destinations), never truncated up front
         * @return the number of rows converted
         *
         * @throws IllegalArgumentException if no source is configured, or {@code outputJsonFile} is null, or a selected column is missing from the
         *         CSV header, or the configured {@code beanClassForColumnTypeInference} is not a bean class (checked before the source is opened
         *         or any output written, so even an empty source is rejected), or it has no bean properties or has conflicting or invalid property
         *         metadata; or opening a configured source file fails and identifies it as a directory.
         * @throws UncheckedIOException if reading the input or writing, flushing, opening, closing, or replacing a file used by the conversion
         *
         *         throws an {@link IOException}.
         * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields
         *
         *         than the header.
         * @throws RuntimeException if a configured CSV parser throws another unchecked exception, or a selected value cannot be converted or
         *
         *         serialized using its inferred type.
         */
        public long csvToJson(File outputJsonFile) throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
            N.checkArgNotNull(outputJsonFile, cs.outputJsonFile);

            // Validated before anything is opened, so a missing source still fails without creating the
            // destination (or a temporary file beside it) - locked by CsvUtilTest's "throws without source".
            if (sourceFile == null && sourceReader == null) {
                throw new IllegalArgumentException("Either 'sourceFile' or 'sourceReader' must be set before calling csvToJson().");
            }

            // Bug fix: validate the inference class eagerly (see CsvUtil.csvToJson(File, Collection, File, Class)); an empty
            // source used to yield 0 / "[]" for a non-bean class instead of IllegalArgumentException.
            if (beanClassForColumnTypeInference != null) {
                ParserUtil.getBeanInfo(beanClassForColumnTypeInference);
            }

            final Callable<Long> action = () -> {
                try {
                    if (sourceFile != null) {
                        try (Reader csvReader = IOUtil.newFileReader(sourceFile)) {
                            return writeToFileAtomically(outputJsonFile, outputJsonWriter -> CsvUtil.csvToJson(csvReader, selectColumnNames, offset, count,
                                    outputJsonWriter, beanClassForColumnTypeInference));
                        }
                    }

                    return writeToFileAtomically(outputJsonFile, outputJsonWriter -> CsvUtil.csvToJson(sourceReader, selectColumnNames, offset, count,
                            outputJsonWriter, beanClassForColumnTypeInference));
                } catch (final IOException e) {
                    throw new UncheckedIOException(e);
                }
            };

            return apply(action);
        }

        /**
         * Converts CSV data to JSON format and writes to the specified Writer.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Convert CSV to JSON writing to a StringWriter
         * StringWriter sw = new StringWriter();
         * long rowCount = CsvUtil.converter()
         *     .source(new File("data.csv"))
         *     .csvToJson(sw);
         * String jsonResult = sw.toString();
         *
         * // Convert with a FileWriter
         * try (Writer writer = new FileWriter("output.json")) {
         *     long count = CsvUtil.converter()
         *         .source(new File("data.csv"))
         *         .selectColumns(Arrays.asList("id", "name"))
         *         .csvToJson(writer);
         * }
         *
         * // Null Writer throws IllegalArgumentException
         * // CsvUtil.converter().source(file).csvToJson((Writer) null);
         *
         * // Missing source throws IllegalArgumentException
         * // CsvUtil.converter().csvToJson(new StringWriter());
         * }</pre>
         *
         * @param outputJsonWriter the Writer to write JSON output to
         * @return the number of rows converted
         *
         * @throws IllegalArgumentException if no source is configured, or {@code outputJsonWriter} is null, or a selected column is missing from the
         *         CSV header, or the configured {@code beanClassForColumnTypeInference} is not a bean class (checked before the source is opened
         *         or any output written, so even an empty source is rejected), or it has no bean properties or has conflicting or invalid property
         *         metadata; or opening a configured source file fails and identifies it as a directory.
         * @throws UncheckedIOException if reading the input, writing or flushing the output, or opening or closing a configured source file throws
         *
         *         an {@link IOException}.
         * @throws ParsingException if a configured parser rejects a record, a quoted CSV field is unterminated, or a data record has more fields
         *
         *         than the header.
         * @throws RuntimeException if a configured CSV parser throws another unchecked exception, or a selected value cannot be converted or
         *
         *         serialized using its inferred type.
         */
        public long csvToJson(Writer outputJsonWriter) throws IllegalArgumentException, UncheckedIOException, ParsingException, RuntimeException {
            N.checkArgNotNull(outputJsonWriter, cs.outputJsonWriter);

            if (sourceFile == null && sourceReader == null) {
                throw new IllegalArgumentException("Either 'sourceFile' or 'sourceReader' must be set before calling csvToJson().");
            }

            // Bug fix: validate the inference class eagerly (see CsvUtil.csvToJson(File, Collection, File, Class)); an empty
            // source used to yield 0 / "[]" for a non-bean class instead of IllegalArgumentException.
            if (beanClassForColumnTypeInference != null) {
                ParserUtil.getBeanInfo(beanClassForColumnTypeInference);
            }

            final Callable<Long> action = () -> {
                if (sourceFile != null) {
                    try (Reader csvReader = IOUtil.newFileReader(sourceFile)) {
                        return CsvUtil.csvToJson(csvReader, selectColumnNames, offset, count, outputJsonWriter, beanClassForColumnTypeInference);
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                } else {
                    return CsvUtil.csvToJson(sourceReader, selectColumnNames, offset, count, outputJsonWriter, beanClassForColumnTypeInference);
                }
            };

            return apply(action);
        }

        /**
         * Converts JSON data to CSV format and writes to the specified output file.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Convert JSON to CSV with all default settings
         * long rowCount = CsvUtil.converter()
         *     .source(new File("data.json"))
         *     .jsonToCsv(new File("output.csv"));
         *
         * // Convert with column selection and backslash escaping
         * long count2 = CsvUtil.converter()
         *     .source(new File("data.json"))
         *     .selectColumns(Arrays.asList("name", "department"))
         *     .setEscapeCharToBackSlashForWrite()
         *     .jsonToCsv(new File("output.csv"));
         *
         * // Convert from Reader source
         * try (Reader jsonReader = new FileReader("data.json")) {
         *     long count3 = CsvUtil.converter()
         *         .source(jsonReader)
         *         .jsonToCsv(new File("output.csv"));
         * }
         *
         * // Null file throws IllegalArgumentException
         * // CsvUtil.converter().source(file).jsonToCsv((File) null);
         * }</pre>
         *
         * @param outputCsvFile the file to write CSV output to; an existing file is replaced only after the
         *        conversion succeeds (see the class-level note on file destinations), never truncated up front
         * @return the number of rows converted
         *
         * @throws IllegalArgumentException if no source is configured, or {@code outputCsvFile} is null; or opening a configured source file fails
         *
         *         and identifies it as a directory.
         * @throws UncheckedIOException if reading the input or writing, flushing, opening, closing, or replacing a file used by the conversion
         *
         *         throws an {@link IOException}.
         * @throws ParsingException if the JSON syntax or an array element is invalid for a map row.
         * @throws UnsupportedOperationException if the JSON parser encounters an object or another non-array root token.
         * @throws NullPointerException if a consumed array element is null and its properties are needed to produce CSV headers or fields.
         * @throws RuntimeException if serializing a parsed field value using its selected type throws an unchecked exception.
         */
        public long jsonToCsv(File outputCsvFile)
                throws IllegalArgumentException, UncheckedIOException, ParsingException, UnsupportedOperationException, NullPointerException, RuntimeException {
            N.checkArgNotNull(outputCsvFile, cs.outputCsvFile);

            // Validated before anything is opened, so a missing source still fails without creating the
            // destination (or a temporary file beside it) - locked by CsvUtilTest's "throws without source".
            if (sourceFile == null && sourceReader == null) {
                throw new IllegalArgumentException("Either 'sourceFile' or 'sourceReader' must be set before calling jsonToCsv().");
            }

            final Callable<Long> action = () -> {
                try {
                    if (sourceFile != null) {
                        try (Reader jsonReader = IOUtil.newFileReader(sourceFile)) {
                            return writeToFileAtomically(outputCsvFile,
                                    outputCsvWriter -> CsvUtil.jsonToCsv(jsonReader, selectColumnNames, offset, count, outputCsvWriter));
                        }
                    }

                    return writeToFileAtomically(outputCsvFile,
                            outputCsvWriter -> CsvUtil.jsonToCsv(sourceReader, selectColumnNames, offset, count, outputCsvWriter));
                } catch (final IOException e) {
                    throw new UncheckedIOException(e);
                }
            };

            return apply(action);
        }

        /**
         * Converts JSON data to CSV format and writes to the specified Writer.
         *
         * <p><b>Usage Examples:</b></p>
         * <pre>{@code
         * // Convert JSON to CSV writing to a StringWriter
         * StringWriter sw = new StringWriter();
         * long rowCount = CsvUtil.converter()
         *     .source(new File("data.json"))
         *     .jsonToCsv(sw);
         * String csvResult = sw.toString();
         *
         * // Convert with a FileWriter and column selection
         * try (Writer writer = new FileWriter("output.csv")) {
         *     long count = CsvUtil.converter()
         *         .source(new File("data.json"))
         *         .selectColumns(Arrays.asList("id", "name"))
         *         .offset(100)
         *         .count(500)
         *         .jsonToCsv(writer);
         * }
         *
         * // Null Writer throws IllegalArgumentException
         * // CsvUtil.converter().source(file).jsonToCsv((Writer) null);
         *
         * // Missing source throws IllegalArgumentException
         * // CsvUtil.converter().jsonToCsv(new StringWriter());
         * }</pre>
         *
         * @param outputCsvWriter the Writer to write CSV output to
         * @return the number of rows converted
         *
         * @throws IllegalArgumentException if no source is configured, or {@code outputCsvWriter} is null; or opening a configured source file fails
         *
         *         and identifies it as a directory.
         * @throws UncheckedIOException if reading the input, writing or flushing the output, or opening or closing a configured source file throws
         *
         *         an {@link IOException}.
         * @throws ParsingException if the JSON syntax or an array element is invalid for a map row.
         * @throws UnsupportedOperationException if the JSON parser encounters an object or another non-array root token.
         * @throws NullPointerException if a consumed array element is null and its properties are needed to produce CSV headers or fields.
         * @throws RuntimeException if serializing a parsed field value using its selected type throws an unchecked exception.
         */
        public long jsonToCsv(Writer outputCsvWriter)
                throws IllegalArgumentException, UncheckedIOException, ParsingException, UnsupportedOperationException, NullPointerException, RuntimeException {
            N.checkArgNotNull(outputCsvWriter, cs.outputCsvWriter);

            if (sourceFile == null && sourceReader == null) {
                throw new IllegalArgumentException("Either 'sourceFile' or 'sourceReader' must be set before calling jsonToCsv().");
            }

            final Callable<Long> action = () -> {
                if (sourceFile != null) {
                    try (Reader jsonReader = IOUtil.newFileReader(sourceFile)) {
                        return CsvUtil.jsonToCsv(jsonReader, selectColumnNames, offset, count, outputCsvWriter);
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                } else {
                    return CsvUtil.jsonToCsv(sourceReader, selectColumnNames, offset, count, outputCsvWriter);
                }
            };

            return apply(action);
        }
    }

}
